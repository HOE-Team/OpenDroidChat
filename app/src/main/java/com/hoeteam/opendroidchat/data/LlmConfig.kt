/*
OpenDroidChat LLM Config Module
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.hoeteam.opendroidchat.data

import android.annotation.SuppressLint
import androidx.compose.runtime.Immutable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * LLM 提供商。
 *
 * 除 Claude 外，所有提供商都走统一的 OpenAI 兼容协议
 * （/chat/completions + Bearer 鉴权 + 标准 tool calling）。
 * Gemini 使用 Google 官方提供的 OpenAI 兼容端点。
 * Claude 的原生协议实现已被移除，保留枚举仅用于兼容旧配置并给出明确提示。
 */
enum class LlmProvider(val displayName: String, val selectable: Boolean = true) {
    OpenAI("OpenAI / Azure OpenAI"),
    Gemini("Google Gemini（OpenAI 兼容）"),
    DeepSeek("DeepSeek"),
    Dashscope("阿里云百炼(Dashscope)"),
    Claude("Claude（原生协议已移除）", selectable = false),
    Custom("自定义 OpenAI 兼容 API")
}

/** DeepSeek 当前可选的模型 ID（下拉框顺序） */
const val DEEPSEEK_MODEL_PRO = "deepseek-v4-pro"
const val DEEPSEEK_MODEL_FLASH = "deepseek-v4-flash"
val DEEPSEEK_MODEL_IDS = listOf(DEEPSEEK_MODEL_PRO, DEEPSEEK_MODEL_FLASH)

/** DeepSeek 当前唯一支持图像输入的模型 */
const val DEEPSEEK_VISION_MODEL_ID = DEEPSEEK_MODEL_FLASH

// 单个 LLM 模型的配置
@Immutable
data class LlmModel(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val provider: LlmProvider,
    val apiKey: String,
    val modelName: String,
    val systemPrompt: String, // 系统默认的提示词
    val customApiUrl: String? = null,
    val appId: String? = null,
    val useStream: Boolean = true, // 是否使用流式传输，默认为 true
    val enableThinking: Boolean = false, // 是否启用思考模式
    val reasoningEffort: String? = null, // 思考深度（OpenAI: low/medium/high, DeepSeek: low/high/max）
    val enableMcp: Boolean = false, // 是否允许该模型调用 MCP 服务器工具
    val allowImageUpload: Boolean = false // 非 DeepSeek 模型是否允许手动开启图像输入
)

/**
 * 该提供商是否支持「思考模式」。
 *
 * 只有明确验证过参数格式的提供商才会出现在这里：DeepSeek 用 thinking 字段，
 * OpenAI 用 reasoning_effort。其它兼容端点不发送未验证的私有字段。
 */
val LlmProvider.supportsThinking: Boolean
    get() = this == LlmProvider.DeepSeek || this == LlmProvider.OpenAI

/** 该提供商支持的思考强度选项 */
val LlmProvider.reasoningEffortOptions: List<String>
    get() = when (this) {
        LlmProvider.DeepSeek -> listOf("low", "high", "max")
        // OpenAI 的 reasoning_effort 因模型而异，这里列出协议允许的完整集合；
        // 具体模型不支持某个值时由服务端拒绝，UI 不做 provider 级过滤。
        LlmProvider.OpenAI -> listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")
        else -> emptyList()
    }

/** 开启思考但没有显式选择强度时的默认值，避免默认落到 "none"。 */
val LlmProvider.defaultReasoningEffort: String?
    get() = when (this) {
        LlmProvider.DeepSeek -> "high"
        LlmProvider.OpenAI -> "medium"
        else -> null
    }

/** 便捷属性：当前模型是否支持思考 */
val LlmModel.supportsThinking: Boolean get() = provider.supportsThinking

/**
 * 当前模型是否允许选择图片。
 *
 * DeepSeek 由模型 ID 决定（只有 v4-flash 支持）；其它 provider 由用户
 * 在模型编辑页手动开启 allowImageUpload。
 */
val LlmModel.supportsImageInput: Boolean
    get() = when (provider) {
        LlmProvider.DeepSeek -> modelName == DEEPSEEK_VISION_MODEL_ID
        else -> allowImageUpload
    }

/** 便捷属性：当前模型可选的思考强度 */
val LlmModel.reasoningEffortOptions: List<String> get() = provider.reasoningEffortOptions

/** 便捷属性：开启思考且未显式选择强度时的默认值 */
val LlmModel.defaultReasoningEffort: String? get() = provider.defaultReasoningEffort

// 聊天消息 (用于 UI 展示)
@Immutable
data class Message(
    val id: Long = System.currentTimeMillis(),
    val text: String,
    val sender: Sender,
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val isThinkingStreaming: Boolean = false, // 思考内容是否仍在流式传输
    // 旧字段：单附件。只为读取历史 JSON 保留，新消息不再写入
    val selectedFile: SelectedFile? = null,
    // 新字段：一条消息可携带多个附件；null 表示没有（同时也是旧数据的形态）
    val selectedFiles: List<SelectedFile>? = null,
    val reasoningText: String? = null, // 思考内容（reasoning/reasoning_content）
    val segments: List<McpSegment> = emptyList(), // 思考块与 MCP 调用按发生顺序堆叠
    val isError: Boolean = false, // 是否是一条请求错误提示；UI/持久化用字段判断，不再依赖文案
    // 是否是用户主动点「停止」中断的回答：UI 会在这条消息下面留一行灰色说明。
    // 会随会话一起落盘，重新打开历史时仍然能看到"这条是我手动停的"
    val stoppedByUser: Boolean = false
)

/**
 * 消息实际携带的附件。
 *
 * 新数据读 [Message.selectedFiles]，旧数据回落到 [Message.selectedFile]，
 * 这样打开历史会话时老消息里的单个附件不会凭空消失。
 */
val Message.attachments: List<SelectedFile>
    get() = selectedFiles?.takeIf { it.isNotEmpty() } ?: listOfNotNull(selectedFile)

enum class Sender {
    USER,
    LLM
}

// 所选文件的数据模型
data class SelectedFile(
    val uri: String,
    val fileName: String,
    val isCodeFile: Boolean,
    val content: String = "", // 旧数据兼容；新数据只存 localPath，内容按需读取
    val isImage: Boolean = false,
    val mimeType: String? = null,
    val localPath: String? = null // 附件落盘路径，避免整份内容常驻历史消息
)

// ----------------- API 传输数据模型 (OpenAI 兼容协议) -----------------

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ChatRequest(
    val model: String,
    val messages: List<ApiMessage>,
    val stream: Boolean? = null,
    val thinking: JsonElement? = null,          // DeepSeek: {"type": "enabled"/"disabled"}
    val enable_thinking: Boolean? = null,       // Qwen: true/false
    val reasoning_effort: String? = null,       // DeepSeek / OpenAI reasoning effort
    // 当开启思考时，自动跳过 temperature、top_p 等采样参数
    val temperature: JsonElement? = null,       // 思考模式下置空
    val top_p: JsonElement? = null,             // 思考模式下置空
    val tools: List<ToolDefinition>? = null,    // OpenAI 标准工具定义
    val tool_choice: JsonElement? = null        // "auto" / "none" / 指定工具
)

// OpenAI 标准工具定义
@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ToolDefinition(
    @EncodeDefault
    val type: String = "function",
    val function: ToolFunctionDefinition
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ToolFunctionDefinition(
    val name: String,
    val description: String? = null,
    val parameters: JsonElement? = null
)

// 非流式 / 历史消息中的工具调用
@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ApiToolCall(
    @EncodeDefault
    val id: String = "",
    @EncodeDefault
    val type: String = "function",
    val function: ApiFunctionCall = ApiFunctionCall()
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ApiFunctionCall(
    @EncodeDefault
    val name: String = "",
    @EncodeDefault
    val arguments: String = ""
)

// 流式增量中的工具调用分片
@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ApiToolCallDelta(
    val index: Int = 0,
    val id: String? = null,
    val type: String? = null,
    val function: ApiFunctionCallDelta? = null
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ApiFunctionCallDelta(
    val name: String? = null,
    val arguments: String? = null
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ChatResponse(
    val id: String? = null,
    val choices: List<Choice> = emptyList()
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class Choice(
    val message: ApiMessage? = null,
    val delta: Delta? = null,
    val finish_reason: String? = null
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class Delta(
    val content: String? = null,
    val reasoning_content: String? = null, // DeepSeek/Qwen 思考内容字段
    val tool_calls: List<ApiToolCallDelta>? = null
)

@SuppressLint("UnsafeOptInUsageError")
@Serializable
data class ApiMessage(
    val role: String, // "system" / "user" / "assistant" / "tool"
    // 普通消息是 JsonPrimitive(string)；图像消息是 OpenAI 兼容的 content 数组
    val content: JsonElement? = null,
    val reasoning_content: String? = null, // 思考内容（非流式响应用）
    val tool_calls: List<ApiToolCall>? = null, // assistant 的工具调用
    val tool_call_id: String? = null, // tool 消息对应的调用 id
    val name: String? = null // 可选：工具名
)

/** 从字符串或多模态 content 数组中提取可展示/回传的纯文本。 */
fun ApiMessage.contentText(): String = when (val value = content) {
    is JsonPrimitive -> value.contentOrNull.orEmpty()
    is JsonArray -> value.mapNotNull { part ->
        val obj = part as? JsonObject ?: return@mapNotNull null
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        if (type == "text") {
            (obj["text"] as? JsonPrimitive)?.contentOrNull
        } else {
            null
        }
    }.joinToString("\n")
    else -> ""
}
