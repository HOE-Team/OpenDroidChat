/*
OpenDroidChat Conversation Repository
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.reflect.Type
import java.util.UUID

/**
 * 历史对话的本地存储。
 *
 * 存储结构（全部位于应用私有目录，不需要任何额外依赖）：
 *
 *     files/conversations/
 *         index.json          -> 列表页需要的轻量摘要（标题 / 时间 / 预览）
 *         <conversationId>.json -> 单个会话的完整消息
 *
 * 之所以「一个会话一个文件」，是为了让一次保存只追加/覆盖当前会话，
 * 而不是像 DataStore 单键那样每次都重写全部历史；索引单独存放则让
 * 列表页不必解析所有会话的消息体。
 */
class ConversationRepository private constructor(
    private val directory: File,
    /** 附件目录；会话被删除时，只被它引用的附件也要一起清掉 */
    private val attachmentsDirectory: File
) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, DIRECTORY_NAME),
        File(context.applicationContext.filesDir, ATTACHMENTS_DIRECTORY_NAME)
    )

    /** 仅供单元测试：用临时目录构造，附件目录取同级目录下的 attachments/ */
    internal constructor(directory: File) : this(
        directory,
        File(directory.parentFile ?: directory, ATTACHMENTS_DIRECTORY_NAME)
    )

    private val indexFile = File(directory, INDEX_FILE_NAME)

    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(McpSegment::class.java, McpSegmentTypeAdapter())
        .create()

    private val conversationType: Type = object : TypeToken<Conversation>() {}.type
    private val summaryListType: Type = object : TypeToken<List<ConversationSummary>>() {}.type

    private val _conversations = MutableStateFlow<List<ConversationSummary>>(emptyList())

    /** 按最近更新时间倒序排列的会话摘要，供历史列表直接订阅 */
    val conversations: StateFlow<List<ConversationSummary>> = _conversations.asStateFlow()

    // 所有磁盘读写串行化，避免并发保存互相覆盖索引
    private val mutex = Mutex()

    @Volatile
    private var indexLoaded = false

    /** 读取（或首次重建）索引，应用启动时调用一次即可 */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        mutex.withLock { loadIndexLocked() }
    }

    /** 读取某个会话的完整内容，不存在或损坏时返回 null */
    suspend fun load(conversationId: String): Conversation? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val loaded = readConversation(conversationFile(conversationId)) ?: return@withLock null
            val (migrated, changed) = externalizeAttachments(loaded)
            if (changed) {
                // 把旧 JSON 里的 Base64/文本清掉，避免下次打开重复迁移
                writeAtomically(conversationFile(conversationId), gson.toJson(migrated))
            }
            migrated
        }
    }

    /** 新建或更新一个会话（按 id 判断），并同步刷新列表摘要 */
    suspend fun save(conversation: Conversation) = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadIndexLocked()
            ensureDirectory()

            val summary = conversation.toSummary()
            // 先写正文，成功后再写索引：即使进程在两步之间被杀掉，
            // 索引里也不会出现指向残缺文件的条目
            writeAtomically(conversationFile(conversation.id), gson.toJson(conversation))

            val updated = (_conversations.value.filterNot { it.id == summary.id } + summary)
                .sortedWith(compareByDescending { it.updatedAt })
            writeIndexLocked(pruneLocked(updated))
        }
    }

    /**
     * 该 id 的会话是否已经存在。
     *
     * 导入用它做幂等：同一个导出包重复导入时，已存在的会话直接跳过，
     * 既不会产生重复条目，也不会覆盖用户后续的修改。
     */
    fun exists(conversationId: String): Boolean = conversationFile(conversationId).exists()

    /**
     * 删除单个会话。
     *
     * 除了会话正文，还要把它引用的附件一并删掉：附件是单独落在 files/attachments/ 里的，
     * 只删 JSON 会让图片/文件永久留在本地，用户只能靠「清除应用数据」回收空间。
     */
    suspend fun delete(conversationId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadIndexLocked()
            val file = conversationFile(conversationId)
            // 先读出内容拿到附件路径，再删文件；解析失败时退化成"只删 JSON"
            val removed = runCatching { readConversation(file) }.getOrNull()
            file.delete()
            if (removed != null) deleteAttachmentsLocked(listOf(removed))
            writeIndexLocked(_conversations.value.filterNot { it.id == conversationId })
        }
    }

    /** 清空全部历史对话（连同全部附件） */
    suspend fun deleteAll() = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureDirectory()
            directory.listFiles()?.forEach { it.delete() }
            // 会话全没了，附件也不再有引用方
            attachmentsDirectory.listFiles()?.forEach { it.delete() }
            indexLoaded = true
            publish(emptyList())
        }
    }

    // ------------------- 内部实现 -------------------

    private fun loadIndexLocked() {
        if (indexLoaded) return
        indexLoaded = true
        ensureDirectory()

        // 索引缺失（首次使用 / 被清理）时，扫描会话文件重建
        val cached = readIndex()
        if (cached != null) {
            publish(cached.sortedWith(compareByDescending { it.updatedAt }))
        } else {
            rebuildIndexLocked()
        }
    }

    private fun rebuildIndexLocked() {
        val summaries = directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(FILE_SUFFIX) && it.name != INDEX_FILE_NAME }
            ?.mapNotNull { file -> readConversation(file)?.toSummary() }
            ?.sortedWith(compareByDescending { it.updatedAt })
            .orEmpty()
        writeIndexLocked(summaries)
    }

    private fun readIndex(): List<ConversationSummary>? {
        if (!indexFile.exists()) return null
        return try {
            gson.fromJson<List<ConversationSummary>>(indexFile.readText(), summaryListType)
        } catch (_: Exception) {
            // 索引损坏时返回 null，交给重建逻辑兜底
            null
        }
    }

    /**
     * 兼容旧历史：旧版本的 SelectedFile 把文本/Base64 图片直接存在 JSON 里。
     * 加载时把它们搬到 attachments 文件，并把消息里的 content 清空，
     * 避免打开旧会话后整份附件继续常驻内存。
     */
    private fun externalizeAttachments(conversation: Conversation): Pair<Conversation, Boolean> {
        var changed = false
        val attachments = attachmentsDirectory.apply { mkdirs() }

        // 单条附件的外置逻辑；不需要迁移时返回 null
        fun externalize(selected: SelectedFile): SelectedFile? {
            if (!selected.localPath.isNullOrBlank() || selected.content.isEmpty()) return null

            val bytes = if (selected.isImage) {
                runCatching { Base64.decode(selected.content, Base64.NO_WRAP) }.getOrNull()
            } else {
                selected.content.toByteArray(Charsets.UTF_8)
            } ?: return null

            return runCatching {
                val extension = selected.fileName.substringAfterLast('.', "")
                    .takeIf { it.isNotBlank() }
                    ?.let { ".$it" }
                    .orEmpty()
                val target = File(attachments, UUID.randomUUID().toString() + extension)
                target.writeBytes(bytes)
                selected.copy(content = "", localPath = target.absolutePath)
            }.getOrNull()
        }

        val messages = conversation.messages.map { message ->
            val files = message.attachments
            if (files.isEmpty()) return@map message

            var changedHere = false
            val migrated = files.map { file ->
                val externalized = externalize(file)
                if (externalized == null) {
                    file
                } else {
                    changedHere = true
                    changed = true
                    externalized
                }
            }

            if (!changedHere) {
                message
            } else {
                // 统一收敛到新字段，旧字段置空，避免同一条消息存在两份附件
                message.copy(selectedFile = null, selectedFiles = migrated)
            }
        }

        val migrated = if (changed) conversation.copy(messages = messages) else conversation
        return migrated to changed
    }

    private fun readConversation(file: File): Conversation? {
        if (!file.exists()) return null
        return try {
            gson.fromJson<Conversation>(file.readText(), conversationType)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeIndexLocked(summaries: List<ConversationSummary>) {
        ensureDirectory()
        writeAtomically(indexFile, gson.toJson(summaries, summaryListType))
        publish(summaries)
    }

    private fun publish(summaries: List<ConversationSummary>) {
        _conversations.value = summaries
    }

    /** 超出上限时删除最旧的会话，避免历史记录无限增长 */
    private fun pruneLocked(summaries: List<ConversationSummary>): List<ConversationSummary> {
        if (summaries.size <= MAX_CONVERSATIONS) return summaries
        val dropped = summaries.drop(MAX_CONVERSATIONS)
        // 先把内容读出来：文件删掉之后就拿不到附件路径了
        val droppedConversations = dropped.mapNotNull { readConversation(conversationFile(it.id)) }
        dropped.forEach { conversationFile(it.id).delete() }
        if (droppedConversations.isNotEmpty()) deleteAttachmentsLocked(droppedConversations)
        return summaries.take(MAX_CONVERSATIONS)
    }

    /**
     * 清理孤儿附件：删掉 files/attachments/ 里没有任何会话引用的文件。
     *
     * 老版本删除会话时只删 JSON、不删附件，这些文件会一直占着空间；
     * 冷启动时跑一次即可回收，正常情况下几乎瞬间完成（没有孤儿时只做一次扫描）。
     */
    suspend fun gcOrphanAttachments() = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadIndexLocked()
            val files = attachmentsDirectory.listFiles() ?: return@withLock
            if (files.isEmpty()) return@withLock
            val referenced = collectReferencedAttachmentNamesLocked()
            files.forEach { file ->
                if (file.name !in referenced) runCatching { file.delete() }
            }
        }
    }

    /**
     * 删除这些会话引用、且已经没有任何会话再引用的附件文件。
     *
     * 调用时机：会话文件已经从磁盘上删掉之后（这样扫描"剩余引用"时不会把自己算进去）。
     */
    private fun deleteAttachmentsLocked(removed: List<Conversation>) {
        val candidates = removed
            .flatMap { it.messages }
            .flatMap { it.attachments }
            .mapNotNull { it.localPath?.takeIf(String::isNotBlank) }
            .toSet()
        if (candidates.isEmpty()) return

        val stillReferenced = collectReferencedAttachmentNamesLocked()
        candidates.forEach { path ->
            if (File(path).name !in stillReferenced) {
                runCatching { File(path).delete() }
            }
        }
    }

    /**
     * 扫描剩余会话文件，收集仍被引用的附件文件名。
     *
     * 用正则直接抓 JSON 里的 localPath，不做完整反序列化——删除是低频操作，
     * 但历史会话可能有上百个、每个几十 KB，解析成本没必要。
     */
    private fun collectReferencedAttachmentNamesLocked(): Set<String> {
        val names = HashSet<String>()
        directory.listFiles()?.forEach { file ->
            if (!file.name.endsWith(FILE_SUFFIX) || file.name == INDEX_FILE_NAME) return@forEach
            runCatching {
                LOCAL_PATH_REGEX.findAll(file.readText()).forEach { match ->
                    names += File(match.groupValues[1]).name
                }
            }
        }
        return names
    }

    private fun conversationFile(conversationId: String) = File(directory, conversationId + FILE_SUFFIX)

    private fun ensureDirectory() {
        if (!directory.exists()) directory.mkdirs()
    }

    /**
     * 先写临时文件再重命名，尽量避免「写了一半被系统杀掉」导致的半截 JSON。
     */
    private fun writeAtomically(target: File, content: String) {
        val temp = File(directory, target.name + TEMP_SUFFIX)
        temp.writeText(content)
        if (temp.renameTo(target)) return

        // 某些文件系统不允许覆盖式重命名，退化为「删除旧文件再重命名」
        target.delete()
        if (temp.renameTo(target)) return

        temp.copyTo(target, overwrite = true)
        temp.delete()
    }

    private companion object {
        const val DIRECTORY_NAME = "conversations"
        const val INDEX_FILE_NAME = "index.json"
        const val FILE_SUFFIX = ".json"
        const val TEMP_SUFFIX = ".tmp"

        /** 最多保留的会话数量，超出后自动淘汰最旧的 */
        const val MAX_CONVERSATIONS = 100

        /** 附件目录名：files/attachments/ */
        const val ATTACHMENTS_DIRECTORY_NAME = "attachments"

        /** 从会话 JSON 里直接抓附件路径 */
        private val LOCAL_PATH_REGEX = Regex("\"localPath\"\\s*:\\s*\"([^\"]+)\"")
    }
}
