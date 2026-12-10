/*
OpenDroidChat Chat Import Service Test
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 用一个人造的 DeepSeek 导出包，验证解析器的几个关键约定：
 * 按 parent 链只取当前分支、附件能落盘并被消息引用、INCOMPLETE 映射成"用户手动停止"。
 */
class ChatImportServiceTest {

    private val sessionJson = """
        {
          "id": "s1",
          "title": "Test Chat",
          "current_message_id": 2,
          "inserted_at": "2026-12-02T10:00:00.000Z",
          "updated_at": "2026-12-02T10:05:00.000Z",
          "messages": [
            {
              "id": 1,
              "parent_id": null,
              "role": "USER",
              "status": "FINISHED",
              "inserted_at": "2026-12-02T10:00:01.000Z",
              "fragments": [
                {"type": "REQUEST", "content": "hello"},
                {"type": "FILE", "files": [
                  {
                    "id": "f1",
                    "file_name": "pic.png",
                    "is_image": true,
                    "export_path": "chat_sessions/s1_files/f1_pic.png"
                  }
                ]}
              ]
            },
            {
              "id": 2,
              "parent_id": 1,
              "role": "ASSISTANT",
              "status": "INCOMPLETE",
              "inserted_at": "2026-12-02T10:00:02.000Z",
              "fragments": [
                {"type": "TOOL_SEARCH", "queries": ["x"], "results": []},
                {"type": "RESPONSE", "content": "hi there"},
                {"type": "CONTENT_RISK", "content": "warning", "style": "WARNING"}
              ]
            },
            {
              "id": 3,
              "parent_id": 1,
              "role": "ASSISTANT",
              "status": "FINISHED",
              "inserted_at": "2026-12-02T10:00:03.000Z",
              "fragments": [
                {"type": "RESPONSE", "content": "other branch"}
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesSessionsAndAttachments() {
        val root = Files.createTempDirectory("odc-import").toFile()
        val attachmentsDir = File(root, "attachments")
        val zip = File(root, "deepseek.zip")

        ZipOutputStream(zip.outputStream()).use { zipStream ->
            fun writeEntry(name: String, bytes: ByteArray) {
                zipStream.putNextEntry(ZipEntry(name))
                zipStream.write(bytes)
                zipStream.closeEntry()
            }

            writeEntry("manifest.json", """{"export_format_version":3}""".toByteArray())
            writeEntry("chat_sessions/s1.json", sessionJson.toByteArray())
            // 故意放在会话 JSON 之后：解析器要先收集附件路径，最后再解析消息
            writeEntry("chat_sessions/s1_files/f1_pic.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        }

        val conversations = ChatImportService.parse(zip, attachmentsDir)

        assertEquals(1, conversations.size)
        val conversation = conversations.single()
        assertEquals("ds-s1", conversation.id)
        assertEquals("Test Chat", conversation.title)

        // 只保留 current_message_id 指向的这条链路，分叉回答不应出现
        assertEquals(2, conversation.messages.size)
        assertEquals(Sender.USER, conversation.messages[0].sender)
        assertEquals("hello", conversation.messages[0].text)
        assertEquals(Sender.LLM, conversation.messages[1].sender)
        assertEquals("hi there", conversation.messages[1].text)

        // INCOMPLETE 视为"当时被中断"，对应 UI 上的停止提示
        assertTrue(conversation.messages[1].stoppedByUser)

        val attachment = conversation.messages[0].attachments.single()
        assertEquals("pic.png", attachment.fileName)
        assertTrue(attachment.isImage)
        assertNotNull(attachment.localPath)
        assertTrue(File(attachment.localPath!!).exists())
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsArchiveWithoutSessions() {
        val root = Files.createTempDirectory("odc-import-empty").toFile()
        val zip = File(root, "empty.zip")
        ZipOutputStream(zip.outputStream()).use { zipStream ->
            zipStream.putNextEntry(ZipEntry("manifest.json"))
            zipStream.write("""{"export_format_version":3}""".toByteArray())
            zipStream.closeEntry()
        }

        ChatImportService.parse(zip, File(root, "attachments"))
    }
}
