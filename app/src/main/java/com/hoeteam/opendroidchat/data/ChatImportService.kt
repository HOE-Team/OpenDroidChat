/*
OpenDroidChat Chat Import Service
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** 一次导入的统计结果 */
data class ImportResult(
    val imported: Int,
    val skipped: Int,
    val failed: Int,
    /** 因为超出会话上限而被清理掉的旧对话数量（导入前就存在的那部分） */
    val pruned: Int = 0
)

/**
 * 从各家的数据导出包里恢复对话。
 *
 * 目前支持两种导出包：
 *
 * DeepSeek（manifest 里 export_format_version = 3）：
 * - `chat_sessions/<sessionId>.json`：会话本体（messages + fragments）
 * - `chat_sessions/<sessionId>_files/`：会话里的附件（截图等）
 *
 * ChatGPT：
 * - `conversations.json`：所有会话的数组，每个会话用 mapping 组织消息树，
 *   当前分支由 `current_node` 沿 parent 链还原；附件（.dat）暂不导入
 *
 * 解析结果直接映射成应用自己的 [Conversation] / [Message]：
 * 正文与思考内容进文本字段，搜索/风控片段丢弃，附件落盘到应用私有目录，
 * 之后和正常上传的附件共用同一套预览、发送逻辑。
 *
 * 要接入新的供应商，只需要再加一个 `parseXxx(input)`，在 [parse] 里按
 * manifest / 目录结构分派即可。
 */
/** 导入来源：两套解析逻辑完全独立，避免把不同厂商的导出包混着解析 */
enum class ImportFormat { DEEPSEEK, CHATGPT }

object ChatImportService {

    private const val MANIFEST_ENTRY = "manifest.json"

    /** ChatGPT 导出包里的对话文件（根目录） */
    private const val CHATGPT_CONVERSATIONS_ENTRY = "conversations.json"

    /** ChatGPT 会话 id 前缀，和 DeepSeek 的 ds- 区分开，同时保证重复导入幂等 */
    private const val CHATGPT_ID_PREFIX = "gpt-"
    private const val SESSIONS_PREFIX = "chat_sessions/"
    private const val FILES_SEGMENT = "_files/"
    private const val SUPPORTED_FORMAT_VERSION = 3

    /** 这些片段承载的是"给人看的正文" */
    private val TEXT_FRAGMENTS = setOf("REQUEST", "RESPONSE", "TEMPLATE_RESPONSE")

    /** 会话 id 前缀：既避免和本应用自己的 UUID 撞车，也让导入行为幂等 */
    private const val IMPORTED_ID_PREFIX = "ds-"

    /**
     * 从系统文件选择器拿到的 content Uri 导入。
     *
     * 先把文件整份复制到缓存目录，再用 [java.util.zip.ZipFile] 随机访问：
     * DeepSeek 的导出包含有"STORED + data descriptor"的条目，
     * 这种包用 ZipInputStream 流式读取会直接抛
     * "only DEFLATED entries can have EXT descriptor"，只有走中央目录的
     * ZipFile 才能正确读到。缓存文件用完即删，不占长期空间。
     */
    fun parse(
        context: Context,
        uri: android.net.Uri,
        format: ImportFormat
    ): List<Conversation> {
        val cacheDir = context.cacheDir.apply { mkdirs() }
        val cached = File(cacheDir, "import-" + UUID.randomUUID().toString() + ".zip")
        try {
            val opened = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选文件")
            opened.use { input ->
                cached.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            return parse(
                cached,
                File(context.filesDir, "attachments").apply { mkdirs() },
                format
            )
        } finally {
            runCatching { cached.delete() }
        }
    }

    /** 直接解析一个 zip 文件（随机访问，兼容性最好） */
    internal fun parse(
        zipFile: File,
        attachmentsDir: File,
        format: ImportFormat
    ): List<Conversation> {
        val collector = Collector(attachmentsDir, format)
        ZipFile(zipFile).use { zip ->
            zip.entries().asSequence().forEach { entry ->
                if (!entry.isDirectory) {
                    zip.getInputStream(entry).use { collector.collect(entry.name, it) }
                }
            }
        }
        return collector.finish()
    }

    /**
     * 流式解析（不依赖 [Context] 的重载，方便单元测试直接喂一个 zip 流）。
     * 注意：只适用于不含"STORED + data descriptor"的标准 zip。
     */
    internal fun parse(
        input: InputStream,
        attachmentsDir: File,
        format: ImportFormat
    ): List<Conversation> {
        val collector = Collector(attachmentsDir, format)
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                collector.collect(entry.name, zip)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return collector.finish()
    }

    /**
     * 单遍收集：会话 JSON 进内存，附件边读边落盘。
     *
     * zip 内的路径 -> 落盘后的绝对路径；会话 JSON 可能在附件之前或之后出现，
     * 所以先收集，最后再统一解析消息里的 export_path。
     */
    private class Collector(
        private val attachmentsDir: File,
        private val format: ImportFormat
    ) {
        private val extractedPaths = HashMap<String, String>()
        private val sessions = ArrayList<JsonObject>()
        private val chatGptConversations = ArrayList<JsonObject>()
        private var formatVersion = 0

        init {
            attachmentsDir.mkdirs()
        }

        fun collect(name: String, input: InputStream) {
            when {
                format == ImportFormat.DEEPSEEK && name == MANIFEST_ENTRY -> {
                    formatVersion = runCatching {
                        JsonParser.parseString(input.readBytes().toString(Charsets.UTF_8))
                            .asJsonObject
                            .get("export_format_version")
                            ?.asInt
                    }.getOrNull() ?: 0
                }

                format == ImportFormat.CHATGPT && name == CHATGPT_CONVERSATIONS_ENTRY -> {
                    runCatching {
                        JsonParser.parseString(input.readBytes().toString(Charsets.UTF_8))
                            .asJsonArray
                    }.getOrNull()
                        ?.mapNotNull { it.asJsonObjectOrNull() }
                        ?.let { chatGptConversations.addAll(it) }
                }

                format == ImportFormat.DEEPSEEK &&
                    name.startsWith(SESSIONS_PREFIX) && name.endsWith(".json") -> {
                    runCatching {
                        JsonParser.parseString(input.readBytes().toString(Charsets.UTF_8))
                            .asJsonObject
                    }.getOrNull()
                        ?.takeIf { it.has("messages") }
                        ?.let { sessions.add(it) }
                }

                format == ImportFormat.DEEPSEEK && name.contains(FILES_SEGMENT) -> {
                    val target = File(attachmentsDir, uniqueAttachmentName(name))
                    if (copyEntryToFile(input, target)) {
                        extractedPaths[name] = target.absolutePath
                    }
                }
            }
        }

        fun finish(): List<Conversation> {
            if (format == ImportFormat.CHATGPT) {
                if (chatGptConversations.isEmpty()) {
                    throw IllegalStateException(
                        "没有在导出包里找到 conversations.json，请确认选择的是 ChatGPT 导出的 .zip"
                    )
                }
                return chatGptConversations.mapNotNull { chatGptToConversation(it) }
            }

            if (sessions.isEmpty()) {
                throw IllegalStateException(
                    if (formatVersion > SUPPORTED_FORMAT_VERSION) {
                        "这个导出包来自更新版本的 DeepSeek，暂不支持（格式版本 " + formatVersion + "）"
                    } else {
                        "没有在导出包里找到会话，请确认选择的是 DeepSeek 导出的 .zip"
                    }
                )
            }
            return sessions.mapNotNull { sessionToConversation(it, extractedPaths) }
        }
    }

    // ------------------- ChatGPT 转换 -------------------

    /**
     * ChatGPT 的会话是一棵树：每个节点带 parent/children，真正显示过的只有
     * 从 `current_node` 往上追溯到根的那条链。分支、工具调用、系统提示都在
     * 同一棵树里，所以必须沿 parent 链取，不能按数组顺序导。
     */
    private fun chatGptToConversation(root: JsonObject): Conversation? {
        val id = root.string("conversation_id")?.takeIf { it.isNotBlank() }
            ?: root.string("id")?.takeIf { it.isNotBlank() }
            ?: return null

        val mapping = root.objOrNull("mapping") ?: return null
        val currentNode = root.string("current_node")

        val chain = buildList {
            val visited = HashSet<String>()
            var cursor = currentNode
            while (!cursor.isNullOrBlank() && visited.add(cursor)) {
                val node = mapping.get(cursor)?.takeIf { it.isJsonObject }?.asJsonObject ?: break
                add(node)
                cursor = node.string("parent")
            }
        }.asReversed()

        if (chain.isEmpty()) return null

        val createdAt = secondsToMillis(root.get("create_time"))
        val updatedAt = secondsToMillis(root.get("update_time")).takeIf { it > 0 } ?: createdAt
        var nextId = if (createdAt > 0) createdAt else System.currentTimeMillis()

        val messages = chain.mapNotNull { node ->
            chatGptNodeToMessage(node) { nextId++ }
        }
        if (messages.isEmpty()) return null

        val title = root.string("title")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "ChatGPT 对话"

        return Conversation(
            id = CHATGPT_ID_PREFIX + id.filter { it.isLetterOrDigit() || it == '-' },
            title = title,
            createdAt = if (createdAt > 0) createdAt else System.currentTimeMillis(),
            updatedAt = updatedAt,
            modelId = null,
            modelName = "ChatGPT",
            messages = messages
        )
    }

    private fun chatGptNodeToMessage(node: JsonObject, nextId: () -> Long): Message? {
        val message = node.objOrNull("message") ?: return null
        val role = message.objOrNull("author")?.string("role") ?: return null
        val isUser = role == "user"
        // 系统提示、工具调用、函数结果都不进对话正文
        if (!isUser && role != "assistant") return null

        val content = message.objOrNull("content")
        // 思考过程 / 推理摘要不是对话正文，导进来只会变成一串莫名的助手消息
        val contentType = content?.string("content_type")
        if (contentType == "thoughts" || contentType == "reasoning_recap") return null

        val text = extractChatGptText(content)
        if (text.isBlank()) return null

        val timestamp = secondsToMillis(message.get("create_time"))
            .takeIf { it > 0 }
            ?: secondsToMillis(node.get("create_time")).takeIf { it > 0 }
            ?: System.currentTimeMillis()

        return Message(
            id = nextId(),
            text = text,
            sender = if (isUser) Sender.USER else Sender.LLM,
            timestamp = timestamp
        )
    }

    /**
     * 提取正文。
     *
     * ChatGPT 的 content_type 有 text / multimodal_text / code 等：
     * text 是字符串数组；multimodal_text 的 parts 里混着文本和图片指针，
     * 图片暂不导入（导出包里是 .dat 二进制），只保留文本；
     * code 用围栏包一层，便于 Markdown 渲染。
     */
    private fun extractChatGptText(content: JsonObject?): String {
        if (content == null) return ""
        val parts = content.get("parts")?.takeIf { it.isJsonArray }?.asJsonArray ?: return ""
        val contentType = content.string("content_type") ?: "text"

        val pieces = parts.mapNotNull { part ->
            when {
                part.isJsonPrimitive && part.asJsonPrimitive.isString -> part.asString
                part.isJsonObject -> part.asJsonObject.string("text")
                else -> null
            }
        }.filter { it.isNotBlank() }

        if (pieces.isEmpty()) {
            // 只有图片、没有文字的消息：留一个占位，否则这一轮会凭空消失，
            // 后面的回答看起来就像没有提问过
            val hasImage = parts.any { part ->
                part.isJsonObject && part.asJsonObject.string("content_type") == "image_asset_pointer"
            }
            return if (hasImage) "[图片]" else ""
        }

        val body = pieces.joinToString("\n")
        return if (contentType == "code") {
            val language = content.string("text")?.trim().orEmpty()
            "\u0060".repeat(3) + language + "\n" + body + "\n" + "\u0060".repeat(3)
        } else {
            body
        }.trim()
    }

    /** ChatGPT 的时间是 Unix 秒（double），转成毫秒 */
    private fun secondsToMillis(element: JsonElement?): Long {
        val seconds = element
            ?.takeIf { !it.isJsonNull }
            ?.let { runCatching { it.asDouble }.getOrNull() }
            ?: return 0L
        return (seconds * 1000).toLong()
    }

    // ------------------- 会话转换 -------------------

    private fun sessionToConversation(
        session: JsonObject,
        extractedPaths: Map<String, String>
    ): Conversation? {
        val sessionId = session.string("id")?.takeIf { it.isNotBlank() } ?: return null
        val rawMessages = session.getAsJsonArray("messages")
            ?.mapNotNull { it.asJsonObjectOrNull() }
            .orEmpty()

        if (rawMessages.isEmpty()) return null

        val createdAt = parseIsoTimestamp(session.string("inserted_at"))
        val updatedAt = parseIsoTimestamp(session.string("updated_at")).takeIf { it > 0 } ?: createdAt
        val ordered = orderByParentChain(rawMessages, session)

        // 消息 id 从创建时间起步、逐条递增：既能保证唯一，又和本应用的时间戳 id 风格一致
        var nextId = if (createdAt > 0) createdAt else System.currentTimeMillis()
        val messages = ordered.mapNotNull { raw -> convertMessage(raw, extractedPaths) { nextId++ } }
        if (messages.isEmpty()) return null

        val title = session.string("title")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "DeepSeek 对话"

        return Conversation(
            id = IMPORTED_ID_PREFIX + sessionId.filter { it.isLetterOrDigit() || it == '-' },
            title = title,
            createdAt = if (createdAt > 0) createdAt else System.currentTimeMillis(),
            updatedAt = updatedAt,
            modelId = null,
            modelName = "DeepSeek",
            messages = messages
        )
    }

    /**
     * 按 parent_id 链还原出当前分支。
     *
     * DeepSeek 的导出会把所有分叉都放在同一个数组里，
     * 直接按数组顺序导入会出现"两个回答连在一起"的错乱，
     * 所以从 current_message_id 往上追溯，拿到真正显示过的那一条链。
     */
    private fun orderByParentChain(
        messages: List<JsonObject>,
        session: JsonObject
    ): List<JsonObject> {
        val byId = HashMap<String, JsonObject>()
        messages.forEach { message ->
            message.string("id")?.let { byId[it] = message }
        }

        val currentId = session.string("current_message_id")
        if (currentId != null) {
            val chain = ArrayList<JsonObject>()
            val visited = HashSet<String>()
            var cursor: JsonObject? = byId[currentId]
            while (cursor != null) {
                val id = cursor.string("id") ?: break
                if (!visited.add(id)) break
                chain.add(cursor)
                cursor = cursor.string("parent_id")?.let { byId[it] }
            }
            if (chain.isNotEmpty()) return chain.asReversed()
        }

        // 链断了就退回数组顺序（至少内容完整，只是可能包含分叉）
        return messages
    }

    private fun convertMessage(
        raw: JsonObject,
        extractedPaths: Map<String, String>,
        nextId: () -> Long
    ): Message? {
        val role = raw.string("role").orEmpty()
        val status = raw.string("status").orEmpty()
        val fragments = raw.getAsJsonArray("fragments")
            ?.mapNotNull { it.asJsonObjectOrNull() }
            .orEmpty()

        val text = fragments
            .filter { it.string("type") in TEXT_FRAGMENTS }
            .mapNotNull { it.string("content")?.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

        val thinking = fragments
            .filter { it.string("type") == "THINKING" }
            .mapNotNull { it.string("content")?.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

        val files = fragments
            .filter { it.string("type") == "FILE" }
            .flatMap { fragment ->
                fragment.getAsJsonArray("files")
                    ?.mapNotNull { it.asJsonObjectOrNull() }
                    .orEmpty()
            }
            .mapNotNull { file -> toSelectedFile(file, extractedPaths) }

        if (text.isBlank() && thinking.isBlank() && files.isEmpty()) return null

        val isUser = role.equals("USER", ignoreCase = true)
        return Message(
            id = nextId(),
            text = text,
            sender = if (isUser) Sender.USER else Sender.LLM,
            timestamp = parseIsoTimestamp(raw.string("inserted_at"))
                .takeIf { it > 0 }
                ?: System.currentTimeMillis(),
            selectedFiles = files.ifEmpty { null },
            reasoningText = thinking.ifEmpty { null },
            // 导出里状态为 INCOMPLETE 的回答，语义上就是"当时被中断了"
            stoppedByUser = !isUser && status.equals("INCOMPLETE", ignoreCase = true)
        )
    }

    private fun toSelectedFile(
        file: JsonObject,
        extractedPaths: Map<String, String>
    ): SelectedFile? {
        val exportPath = file.string("export_path") ?: return null
        val localPath = extractedPaths[exportPath] ?: return null

        val fileName = file.string("file_name")
            ?.takeIf { it.isNotBlank() }
            ?: exportPath.substringAfterLast('/')
        val isImage = file.get("is_image")
            ?.takeIf { !it.isJsonNull }
            ?.let { runCatching { it.asBoolean }.getOrDefault(false) }
            ?: false

        return SelectedFile(
            uri = "file://" + localPath,
            fileName = fileName,
            isCodeFile = !isImage && isCodeFile(fileName),
            content = "",
            isImage = isImage,
            mimeType = if (isImage) mimeTypeFor(fileName) else null,
            localPath = localPath
        )
    }

    // ------------------- 小工具 -------------------

    /** 附件落盘时用随机名，避免 zip 里的文件名互相覆盖；扩展名保留，预览要靠它判断格式 */
    private fun uniqueAttachmentName(entryName: String): String {
        val original = entryName.substringAfterLast('/')
        val extension = original.substringAfterLast('.', "")
            .takeIf { it.isNotBlank() }
            ?.take(8)
            ?.let { ".$it" }
            .orEmpty()
        return UUID.randomUUID().toString() + extension
    }

    private fun copyEntryToFile(input: InputStream, target: File): Boolean {
        return runCatching {
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
            }
            true
        }.getOrElse {
            runCatching { target.delete() }
            false
        }
    }

    private fun mimeTypeFor(fileName: String): String? = when (
        fileName.substringAfterLast('.', "").lowercase(Locale.US)
    ) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        else -> "image/jpeg"
    }

    private val ISO_TIMESTAMP_FORMATS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'"
    )

    private fun parseIsoTimestamp(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        ISO_TIMESTAMP_FORMATS.forEach { pattern ->
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse(value)
            }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return 0L
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? =
        if (isJsonObject) asJsonObject else null

    /** 字段可能是 null、数组或字符串，直接 getAsJsonObject 会抛 ClassCastException */
    private fun JsonObject.objOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject
}
