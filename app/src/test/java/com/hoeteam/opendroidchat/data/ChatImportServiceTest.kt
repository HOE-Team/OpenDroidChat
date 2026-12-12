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

        val conversations = ChatImportService.parse(zip, attachmentsDir, ImportFormat.DEEPSEEK)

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

    // ------------------- ChatGPT 导出 -------------------

    private val chatGptJson = """
        [
          {
            "id": "conv-1",
            "title": "ChatGPT 测试",
            "create_time": 1749306762.14,
            "update_time": 1749307654.82,
            "current_node": "a2",
            "mapping": {
              "root": {"id": "root", "parent": null, "children": ["u1"]},
              "u1": {
                "id": "u1", "parent": "root", "children": ["sys1"],
                "message": {
                  "author": {"role": "user"},
                  "create_time": 1749306762.86,
                  "content": {"content_type": "text", "parts": ["你好"]}
                }
              },
              "sys1": {
                "id": "sys1", "parent": "u1", "children": ["a1"],
                "message": {
                  "author": {"role": "system"},
                  "create_time": 1749306763.0,
                  "content": {"content_type": "text", "parts": ["system prompt"]}
                }
              },
              "a1": {
                "id": "a1", "parent": "sys1", "children": ["u2", "b1"],
                "message": {
                  "author": {"role": "assistant"},
                  "create_time": 1749306764.0,
                  "content": {"content_type": "multimodal_text", "parts": [
                    "这是回答",
                    {"content_type": "image_asset_pointer", "asset_pointer": "file-service://x"}
                  ]}
                }
              },
              "b1": {
                "id": "b1", "parent": "a1", "children": [],
                "message": {
                  "author": {"role": "assistant"},
                  "create_time": 1749306765.0,
                  "content": {"content_type": "text", "parts": ["被放弃的分支"]}
                }
              },
              "u2": {
                "id": "u2", "parent": "a1", "children": ["a2"],
                "message": {
                  "author": {"role": "user"},
                  "create_time": 1749306766.0,
                  "content": {"content_type": "text", "parts": ["继续"]}
                }
              },
              "a2": {
                "id": "a2", "parent": "u2", "children": [],
                "message": {
                  "author": {"role": "assistant"},
                  "create_time": 1749306767.0,
                  "content": {"content_type": "code", "text": "kotlin", "parts": ["fun main() {}"]}
                }
              }
            }
          }
        ]
    """.trimIndent()

    @Test
    fun parsesChatGptConversations() {
        val root = Files.createTempDirectory("odc-gpt").toFile()
        val zip = File(root, "chatgpt.zip")
        ZipOutputStream(zip.outputStream()).use { zipStream ->
            zipStream.putNextEntry(ZipEntry("conversations.json"))
            zipStream.write(chatGptJson.toByteArray())
            zipStream.closeEntry()
        }

        val conversations = ChatImportService.parse(zip, File(root, "attachments"), ImportFormat.CHATGPT)

        assertEquals(1, conversations.size)
        val conversation = conversations.single()
        assertEquals("gpt-conv-1", conversation.id)
        assertEquals("ChatGPT 测试", conversation.title)
        assertEquals("ChatGPT", conversation.modelName)

        // 系统消息被跳过；分叉 b1 不在 current_node 链上，也被跳过
        assertEquals(4, conversation.messages.size)
        assertEquals(Sender.USER, conversation.messages[0].sender)
        assertEquals("你好", conversation.messages[0].text)
        assertEquals(Sender.LLM, conversation.messages[1].sender)
        assertEquals("这是回答", conversation.messages[1].text)
        assertEquals(Sender.USER, conversation.messages[2].sender)
        assertEquals("继续", conversation.messages[2].text)
        assertTrue(conversation.messages[3].text.contains("fun main()"))
        assertTrue(conversation.messages[3].text.contains("\u0060\u0060\u0060kotlin"))

        // 秒级时间戳换算成毫秒
        assertEquals(1749306762140L, conversation.createdAt)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsChatGptArchiveWhenImportingDeepSeek() {
        val root = Files.createTempDirectory("odc-wrong-format-1").toFile()
        val zip = File(root, "chatgpt.zip")
        ZipOutputStream(zip.outputStream()).use { zipStream ->
            zipStream.putNextEntry(ZipEntry("conversations.json"))
            zipStream.write(chatGptJson.toByteArray())
            zipStream.closeEntry()
        }
        ChatImportService.parse(zip, File(root, "attachments"), ImportFormat.DEEPSEEK)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsDeepSeekArchiveWhenImportingChatGpt() {
        val root = Files.createTempDirectory("odc-wrong-format-2").toFile()
        val zip = File(root, "deepseek.zip")
        ZipOutputStream(zip.outputStream()).use { zipStream ->
            zipStream.putNextEntry(ZipEntry("manifest.json"))
            zipStream.write("""{"export_format_version":3}""".toByteArray())
            zipStream.closeEntry()
        }
        ChatImportService.parse(zip, File(root, "attachments"), ImportFormat.CHATGPT)
    }

    @Test
    fun chatGptSkipsThoughtsAndKeepsText() {
        val json = """
            [{
              "id": "conv-2",
              "title": "思考",
              "create_time": 1.0,
              "current_node": "a1",
              "mapping": {
                "u1": {"id": "u1", "parent": null, "children": ["t1"],
                  "message": {"author": {"role": "user"}, "create_time": 1.0,
                    "content": {"content_type": "text", "parts": ["问题"]}}},
                "t1": {"id": "t1", "parent": "u1", "children": ["a1"],
                  "message": {"author": {"role": "assistant"}, "create_time": 2.0,
                    "content": {"content_type": "thoughts", "parts": ["内部推理"]}}},
                "a1": {"id": "a1", "parent": "t1", "children": [],
                  "message": {"author": {"role": "assistant"}, "create_time": 3.0,
                    "content": {"content_type": "text", "parts": ["回答"]}}}
              }
            }]
        """.trimIndent()

        val root = Files.createTempDirectory("odc-gpt-thoughts").toFile()
        val zip = File(root, "chatgpt.zip")
        ZipOutputStream(zip.outputStream()).use { zipStream ->
            zipStream.putNextEntry(ZipEntry("conversations.json"))
            zipStream.write(json.toByteArray())
            zipStream.closeEntry()
        }

        val messages = ChatImportService.parse(zip, File(root, "attachments"), ImportFormat.CHATGPT).single().messages

        assertEquals(2, messages.size)
        assertEquals("问题", messages[0].text)
        assertEquals("回答", messages[1].text)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsArchiveWithoutSessionsOrChatGpt() {
        val root = Files.createTempDirectory("odc-import-none").toFile()
        val zip = File(root, "none.zip")
        ZipOutputStream(zip.outputStream()).use { zipStream ->
            zipStream.putNextEntry(ZipEntry("readme.txt"))
            zipStream.write("nothing".toByteArray())
            zipStream.closeEntry()
        }
        ChatImportService.parse(zip, File(root, "attachments"), ImportFormat.CHATGPT)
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

        ChatImportService.parse(zip, File(root, "attachments"), ImportFormat.CHATGPT)
    }
}
