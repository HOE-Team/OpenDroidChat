/*
OpenDroidChat Context Window
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.viewmodel

import com.hoeteam.opendroidchat.data.McpSegment
import com.hoeteam.opendroidchat.data.Message
import com.hoeteam.opendroidchat.data.Sender
import com.hoeteam.opendroidchat.data.attachments
import java.io.File

/** 单次请求携带的历史预算（字符粗略估算，中文约 1 字符/token） */
internal const val CONTEXT_CHAR_BUDGET = 24_000L

/** 至少保留最近多少条消息，避免上下文被裁得太薄 */
internal const val MIN_CONTEXT_MESSAGES = 8

/** 单个文本附件最多内联多少字符 */
internal const val MAX_ATTACHMENT_TEXT_CHARS = 12_000

/**
 * 估算一条消息会占用多少字符（≈ token）：正文、分段正文、附件体积。
 *
 * 图片按 base64 传输，体积约膨胀 1/3；文本附件按磁盘大小算，
 * 因为它们会被整段内联进用户消息。
 */
internal fun messageCost(message: Message): Long {
    var cost = message.text.length.toLong()
    message.segments.filterIsInstance<McpSegment.Text>().forEach { cost += it.text.length }
    message.attachments.forEach { file ->
        val size = file.localPath?.let { path -> File(path).length() } ?: 0L
        cost += if (file.isImage) {
            size * 4 / 3
        } else {
            if (size > 0) size else file.content.length.toLong()
        }
    }
    return cost
}

/**
 * 只取最近的一段历史，避免长对话把每一轮都撑成"全文重发"。
 *
 * 从最后一条往前累计，超过 [budget] 就停；但始终至少保留 [minMessages] 条，
 * 否则短对话被一条超长回答顶爆时会连上下文都留不下。
 * 裁剪后如果第一条是助手回答（对应提问已被裁掉），把它丢掉，
 * 避免模型看到无头无尾的回复。
 */
internal fun trimToContextBudget(
    messages: List<Message>,
    budget: Long = CONTEXT_CHAR_BUDGET,
    minMessages: Int = MIN_CONTEXT_MESSAGES
): List<Message> {
    if (messages.isEmpty()) return messages
    val minimum = minMessages.coerceAtLeast(1)

    var chars = 0L
    var keep = 0
    for (index in messages.indices.reversed()) {
        val cost = messageCost(messages[index])
        if (keep >= minimum && chars + cost > budget) break
        chars += cost
        keep++
    }
    if (keep >= messages.size) return messages

    val trimmed = messages.takeLast(keep).dropWhile { it.sender == Sender.LLM }
    return trimmed.ifEmpty { messages.takeLast(keep) }
}

/**
 * 把单个文本附件拼成提示词里的代码块。
 *
 * 超过 [limit] 字符只保留前面一段，并注明原始长度——
 * 附件正文会一直留在历史里，每一轮都要重新付一次 token。
 */
internal fun buildTextAttachmentBlock(
    fileName: String,
    content: String,
    limit: Int = MAX_ATTACHMENT_TEXT_CHARS
): String {
    val truncated = content.length > limit
    val body = if (truncated) content.take(limit) else content
    return buildString {
        append("以下文件内容：\n文件名：").append(fileName).append("\n```\n")
        append(body)
        if (truncated) {
            append("\n\n…（文件共 ").append(content.length).append(" 字符，后续内容已截断）")
        }
        append("\n```")
    }
}
