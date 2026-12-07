/*
OpenDroidChat Context Window Test
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.viewmodel

import com.hoeteam.opendroidchat.data.Message
import com.hoeteam.opendroidchat.data.SelectedFile
import com.hoeteam.opendroidchat.data.Sender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * 历史裁剪是控 token 的核心逻辑：预算内不裁、超预算保留最近一段、
 * 附件按体积折算、裁剪后不留下无头无尾的助手回答。
 */
class ContextWindowTest {

    private fun message(text: String, sender: Sender, id: Long = text.hashCode().toLong()): Message =
        Message(id = id, text = text, sender = sender, timestamp = id)

    @Test
    fun keepsEverythingWithinBudget() {
        val messages = List(10) { index ->
            message("question " + index, if (index % 2 == 0) Sender.USER else Sender.LLM, index.toLong())
        }

        val trimmed = trimToContextBudget(messages, budget = 100_000, minMessages = 4)

        assertEquals(messages.size, trimmed.size)
        assertEquals(messages, trimmed)
    }

    @Test
    fun dropsOldMessagesBeyondBudget() {
        // 每条 1000 字符，预算 5000 → 只应保留最后 5 条左右
        val messages = List(20) { index ->
            message("x".repeat(1000) + index, if (index % 2 == 0) Sender.USER else Sender.LLM, index.toLong())
        }

        val trimmed = trimToContextBudget(messages, budget = 5_000, minMessages = 2)

        assertTrue("必须裁掉旧消息", trimmed.size < messages.size)
        assertTrue("保留的必须是最新一条", trimmed.last() === messages.last())
        // 裁剪后的总量不应超过预算太多（允许最后一条自身超预算）
        val total = trimmed.sumOf { it.text.length.toLong() }
        assertTrue("保留内容应接近预算", total <= 6_000)
    }

    @Test
    fun alwaysKeepsMinimumMessages() {
        // 单条就超过预算：仍然要保留 minMessages 条
        val messages = List(10) { index ->
            message("y".repeat(9_000), if (index % 2 == 0) Sender.USER else Sender.LLM, index.toLong())
        }

        val trimmed = trimToContextBudget(messages, budget = 1_000, minMessages = 4)

        assertEquals(4, trimmed.size)
    }

    @Test
    fun dropsLeadingAssistantReplyAfterTrim() {
        // 预算刚好卡在「保留 A1、Q2、A2」，此时窗口以助手回答开头，应该被丢掉
        val messages = listOf(
            message("old question", Sender.USER, 1),
            message("old answer", Sender.LLM, 2),
            message("new question", Sender.USER, 3),
            message("z".repeat(5_000), Sender.LLM, 4)
        )

        val trimmed = trimToContextBudget(messages, budget = 5_025, minMessages = 1)

        assertEquals("截断后不能以助手回答开头", Sender.USER, trimmed.first().sender)
        assertEquals("new question", trimmed.first().text)
        assertEquals(2, trimmed.size)
    }

    @Test
    fun attachmentSizeCountsTowardBudget() {
        val root = File(System.getProperty("java.io.tmpdir"), "odc-ctx-" + UUID.randomUUID()).apply { mkdirs() }
        val bigFile = File(root, "big.txt").apply { writeBytes(ByteArray(8_000) { 'a'.code.toByte() }) }
        val attachment = SelectedFile(
            uri = "file://test",
            fileName = "big.txt",
            isCodeFile = true,
            localPath = bigFile.absolutePath
        )

        val withAttachment = Message(
            id = 1L,
            text = "看看这个文件",
            sender = Sender.USER,
            selectedFiles = listOf(attachment)
        )
        val cost = messageCost(withAttachment)

        assertTrue("附件体积必须计入预算", cost >= 8_000L)
        root.deleteRecursively()
    }

    @Test
    fun longAttachmentTextIsTruncated() {
        val content = "a".repeat(20_000)

        val block = buildTextAttachmentBlock("demo.kt", content, limit = 1_000)

        assertTrue("应保留文件名", block.contains("demo.kt"))
        assertTrue("应注明被截断", block.contains("后续内容已截断"))
        assertTrue("截断后长度要明显变小", block.length < 1_200)
    }

    @Test
    fun shortAttachmentTextIsKeptWhole() {
        val content = "fun main() = Unit"

        val block = buildTextAttachmentBlock("demo.kt", content, limit = 1_000)

        assertTrue(block.contains(content))
        assertTrue("短文件不该出现截断提示", !block.contains("已截断"))
    }
}
