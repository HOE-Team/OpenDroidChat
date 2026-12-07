/*
OpenDroidChat Conversation Repository Delete Test
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * 删除会话时必须连附件一起清理。
 *
 * 附件单独落在 files/attachments/ 里，只删会话 JSON 会让图片永久留在本地，
 * 用户只能靠「清除应用数据」才能回收空间——这就是这里要守住的契约。
 */
class ConversationRepositoryDeleteTest {

    private fun newRepository(): Pair<ConversationRepository, File> {
        val root = File(
            System.getProperty("java.io.tmpdir"),
            "odc-conversations-" + UUID.randomUUID()
        ).apply { mkdirs() }
        // 与 ConversationRepository 里的目录约定保持一致
        val directory = File(root, "conversations").apply { mkdirs() }
        return ConversationRepository(directory) to root
    }

    private fun conversationWithAttachment(
        id: String,
        attachment: File,
        text: String = "hello"
    ): Conversation {
        val file = SelectedFile(
            uri = "content://test/" + attachment.name,
            fileName = attachment.name,
            isCodeFile = false,
            isImage = true,
            mimeType = "image/png",
            localPath = attachment.absolutePath
        )
        return Conversation(
            id = id,
            title = id,
            createdAt = 1_000L,
            updatedAt = 1_000L,
            modelName = "Test",
            messages = listOf(
                Message(
                    id = 1L,
                    text = text,
                    sender = Sender.USER,
                    timestamp = 1_000L,
                    selectedFiles = listOf(file)
                )
            )
        )
    }

    @Test
    fun deleteRemovesConversationFileAndItsAttachments() = runBlocking {
        val (repository, root) = newRepository()
        val attachments = File(root, "attachments").apply { mkdirs() }
        val image = File(attachments, "image-" + UUID.randomUUID() + ".png")
            .apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        repository.save(conversationWithAttachment("conversation-1", image))
        assertTrue(image.exists())

        repository.delete("conversation-1")

        assertFalse(
            "会话 JSON 应该被删除",
            File(root, "conversations/conversation-1.json").exists()
        )
        assertFalse("附件也应该被删除", image.exists())
    }

    @Test
    fun deleteKeepsAttachmentsStillUsedByAnotherConversation() = runBlocking {
        val (repository, root) = newRepository()
        val attachments = File(root, "attachments").apply { mkdirs() }
        val shared = File(attachments, "shared-" + UUID.randomUUID() + ".png")
            .apply { writeBytes(byteArrayOf(9, 9)) }

        repository.save(conversationWithAttachment("conversation-a", shared))
        repository.save(conversationWithAttachment("conversation-b", shared))

        repository.delete("conversation-a")

        assertTrue("另一条会话还在引用，附件不能删", shared.exists())

        repository.delete("conversation-b")

        assertFalse("最后一条引用消失后附件应被清理", shared.exists())
    }

    @Test
    fun gcRemovesOrphanAttachmentsOnly() = runBlocking {
        val (repository, root) = newRepository()
        val attachments = File(root, "attachments").apply { mkdirs() }
        val kept = File(attachments, "kept.png").apply { writeBytes(byteArrayOf(1)) }
        val orphan = File(attachments, "orphan.png").apply { writeBytes(byteArrayOf(2)) }

        repository.save(conversationWithAttachment("conversation-gc", kept))

        repository.gcOrphanAttachments()

        assertTrue("仍被引用的附件必须保留", kept.exists())
        assertFalse("没有会话引用的附件应被回收", orphan.exists())
    }

    @Test
    fun deleteAllClearsConversationFilesAndAttachments() = runBlocking {
        val (repository, root) = newRepository()
        val attachments = File(root, "attachments").apply { mkdirs() }
        val first = File(attachments, "a.png").apply { writeBytes(byteArrayOf(1)) }
        val second = File(attachments, "b.png").apply { writeBytes(byteArrayOf(2)) }

        repository.save(conversationWithAttachment("conversation-x", first))
        repository.save(conversationWithAttachment("conversation-y", second))

        repository.deleteAll()

        val conversationsDir = File(root, "conversations")
        val leftovers = conversationsDir.listFiles()?.toList().orEmpty()
        assertTrue("会话文件应全部清空", leftovers.isEmpty())
        assertFalse(first.exists())
        assertFalse(second.exists())
    }
}
