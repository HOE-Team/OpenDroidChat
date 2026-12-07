/*
OpenDroidChat Context Summarizer
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.network

import com.hoeteam.opendroidchat.data.ApiMessage
import com.hoeteam.opendroidchat.data.LlmModel
import com.hoeteam.opendroidchat.data.Message
import com.hoeteam.opendroidchat.data.Sender
import kotlinx.serialization.json.JsonPrimitive

/**
 * 对话压缩器：把"即将被上下文预算挤掉的老消息"归纳成一段摘要。
 *
 * 这是各家 Agent 产品通用的做法（Codex 的 auto-compact、Cline 的 condense）：
 * 与其硬丢历史，不如留一份结构化的"记忆"——目标/约束、已确认事实、
 * 已经做过的决定、还没完成的待办。摘要本身很短，且位置固定，
 * 不会破坏提示词前缀缓存。
 *
 * 摘要调用使用**当前会话的模型**：额度、代理、鉴权都和正常对话一致，
 * 不额外引入第三方服务。
 */
class ContextSummarizer(private val apiService: LlmApiService) {

    /** 单条消息进入摘要请求前的截断长度 */
    private val perMessageLimit = 1_200

    /** 整段对话进入摘要请求前的总长度上限 */
    private val transcriptLimit = 20_000

    /**
     * 生成（或滚动合并）摘要。
     *
     * @param model 当前会话的模型
     * @param previous 上一版摘要，没有则 null
     * @param messages 需要被归纳掉的消息（已被新摘要覆盖之前的那些）
     */
    suspend fun summarize(
        model: LlmModel,
        previous: String?,
        messages: List<Message>
    ): String {
        val transcript = buildTranscript(messages)
        val prompt = buildString {
            if (!previous.isNullOrBlank()) {
                append("【已有摘要】\n").append(previous.trim()).append("\n\n")
            }
            append("【本次需要合并的对话】\n").append(transcript)
        }

        val result = apiService.sendChat(
            messages = listOf(ApiMessage(role = "user", content = JsonPrimitive(prompt))),
            // 摘要不该继承用户的角色设定，也关掉思考：压缩任务是机械工作，
            // 开着思考只会白烧输出 token
            config = model.copy(
                systemPrompt = "",
                enableThinking = false,
                reasoningEffort = null
            ),
            extraSystemPrompt = INSTRUCTIONS
        )
        return result.content.trim().ifBlank {
            throw IllegalStateException("模型没有返回可用的摘要")
        }
    }

    /** 把消息压成"用户：… / 助手：…"的纯文本，逐条截断、整体限长 */
    private fun buildTranscript(messages: List<Message>): String {
        val builder = StringBuilder()
        for (message in messages) {
            val role = if (message.sender == Sender.USER) "用户" else "助手"
            val text = message.text.trim().ifBlank { continue }
            val clipped = if (text.length > perMessageLimit) {
                text.take(perMessageLimit) + "…"
            } else {
                text
            }
            val line = role + "：" + clipped + "\n\n"
            if (builder.length + line.length > transcriptLimit) break
            builder.append(line)
        }
        return builder.toString().trim()
    }

    private companion object {
        const val INSTRUCTIONS =
            "你是一个对话压缩器。把用户提供的「已有摘要」和「本次需要合并的对话」合并成一份新的摘要。\n" +
                "要求：\n" +
                "1. 只保留对后续对话有用的信息：用户的目标与约束、已经确认的事实、做出的决定、尚未完成的事项、涉及的名称/文件/链接；\n" +
                "2. 不要编造，不要加入对话里没有的内容；\n" +
                "3. 用简洁的中文分条列出，总长度不超过 600 字；\n" +
                "4. 直接输出摘要正文，不要任何前言或解释。"
    }
}
