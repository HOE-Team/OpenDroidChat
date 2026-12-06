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
 * 目前支持 DeepSeek 的导出格式（manifest 里 export_format_version = 3）：
 * - `chat_sessions/<sessionId>.json`：会话本体（messages + fragments）
 * - `chat_sessions/<sessionId>_files/`：会话里的附件（截图等）
 *
 * 解析结果直接映射成应用自己的 [Conversation] / [Message]：
 * 正文与思考内容进文本字段，搜索/风控片段丢弃，附件落盘到应用私有目录，
 * 之后和正常上传的附件共用同一套预览、发送逻辑。
 *
 * 要接入新的供应商，只需要再加一个 `parseXxx(input)`，在 [parse] 里按
 * manifest / 目录结构分派即可。
 */
object ChatImportService {

    private const val MANIFEST_ENTRY = "manifest.json"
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
    fun parse(context: Context, uri: android.net.Uri): List<Conversation> {
        val cacheDir = context.cacheDir.apply { mkdirs() }
        val cached = File(cacheDir, "import-" + UUID.randomUUID().toString() + ".zip")
        try {
            val opened = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选文件")
            opened.use { input ->
                cached.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            return parse(cached, File(context.filesDir, "attachments").apply { mkdirs() })
        } finally {
            runCatching { cached.delete() }
        }
    }

    /** 直接解析一个 zip 文件（随机访问，兼容性最好） */
    internal fun parse(zipFile: File, attachmentsDir: File): List<Conversation> {
        val collector = Collector(attachmentsDir)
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
    internal fun parse(input: InputStream, attachmentsDir: File): List<Conversation> {
        val collector = Collector(attachmentsDir)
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
    private class Collector(private val attachmentsDir: File) {
        private val extractedPaths = HashMap<String, String>()
        private val sessions = ArrayList<JsonObject>()
        private var formatVersion = 0

        init {
            attachmentsDir.mkdirs()
        }

        fun collect(name: String, input: InputStream) {
            when {
                name == MANIFEST_ENTRY -> {
                    formatVersion = runCatching {
                        JsonParser.parseString(input.readBytes().toString(Charsets.UTF_8))
                            .asJsonObject
                            .get("export_format_version")
                            ?.asInt
                    }.getOrNull() ?: 0
                }

                name.startsWith(SESSIONS_PREFIX) && name.endsWith(".json") -> {
                    runCatching {
                        JsonParser.parseString(input.readBytes().toString(Charsets.UTF_8))
                            .asJsonObject
                    }.getOrNull()
                        ?.takeIf { it.has("messages") }
                        ?.let { sessions.add(it) }
                }

                name.contains(FILES_SEGMENT) -> {
                    val target = File(attachmentsDir, uniqueAttachmentName(name))
                    if (copyEntryToFile(input, target)) {
                        extractedPaths[name] = target.absolutePath
                    }
                }
            }
        }

        fun finish(): List<Conversation> {
            if (sessions.isEmpty()) {
                throw IllegalStateException(
                    if (formatVersion > SUPPORTED_FORMAT_VERSION) {
                        "这个导出包来自更新版本的 DeepSeek，暂不支持（格式版本 " + formatVersion + "）"
                    } else {
                        "没有在导出包里找到可导入的对话，请确认选择的是 DeepSeek 导出的 .zip"
                    }
                )
            }
            return sessions.mapNotNull { sessionToConversation(it, extractedPaths) }
        }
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
}
