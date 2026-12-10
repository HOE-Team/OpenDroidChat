/*
OpenDroidChat MCP Client Module
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.network

import com.hoeteam.opendroidchat.data.McpServer
import com.hoeteam.opendroidchat.data.McpTool
import io.ktor.client.*
import io.ktor.client.engine.android.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.readUTF8Line
import kotlinx.serialization.json.*

/**
 * 一次模型希望执行的 MCP 工具调用（由模型输出中解析而来）。
 */
data class McpToolCall(
    val server: String,
    val tool: String,
    val arguments: Map<String, JsonElement>
)

/**
 * 一次 MCP 工具调用的执行结果。
 */
/** 「测试连接」的结果 */
data class McpProbeResult(
    val success: Boolean,
    val toolCount: Int,
    val elapsedMs: Int,
    val error: String?
)

data class McpToolResult(
    val text: String,
    val isError: Boolean = false
)

/**
 * MCP 客户端：按 MCP 规范的 **Streamable HTTP** 传输实现。
 *
 * 一个连接的生命周期：
 *
 * 1. `initialize`（带 protocolVersion / capabilities / clientInfo）
 * 2. 服务器可能在响应头里返回 `Mcp-Session-Id`
 * 3. 客户端发 `notifications/initialized`（通知，没有 id）
 * 4. 之后每个请求都带上 `Mcp-Session-Id` 与 `MCP-Protocol-Version` 头
 * 5. `tools/list`（支持 cursor 分页）/ `tools/call`
 *
 * 响应既可能是 `application/json`（单个 JSON-RPC 对象），
 * 也可能是 `text/event-stream`（SSE），两种都会解析；
 * 因此 `Accept` 同时声明这两种类型，否则严格的网关会直接拒绝请求。
 *
 * 对不支持握手的旧式端点做了兼容：`initialize` 失败时退回"直接调用"，
 * 只是不带会话头——这样老的极简 MCP 服务仍然能用。
 */
class McpClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = HttpClient(Android) {
        install(HttpTimeout) {
            requestTimeoutMillis = 60000
            connectTimeoutMillis = 15000
        }
        expectSuccess = false
    }

    /** 每个服务器一套会话；同一次对话里的 listTools / callTool 复用 */
    private val sessions = mutableMapOf<String, Session>()

    /**
     * 工具列表缓存。
     *
     * 之前每次发消息都会对所有启用的服务器重新 initialize + tools/list，
     * 开了 MCP 之后每条消息都要多等几轮握手。现在按服务器缓存，
     * 缓存键包含 id / url / apiKey，配置一改自然失效。
     */
    private val toolsCache = mutableMapOf<String, List<McpTool>>()
    private val toolsCacheLock = Any()

    private var nextRequestId = 1

    private data class Session(
        /** 服务器协商出的协议版本；空串表示这个端点不支持握手 */
        val protocolVersion: String,
        val sessionId: String?,
        val supportsInitialize: Boolean
    )

    private data class ExchangeResult(
        val body: JsonElement?,
        val sessionId: String?
    )

    /** HTTP 非 2xx：区分 404（会话过期）与其它错误 */
    private class McpHttpException(val status: Int, message: String) : Exception(message)

    // ------------------------- 对外接口 -------------------------

    /**
     * 获取服务器暴露的工具列表。失败时返回空列表（调用方据此跳过该服务器）。
     *
     * 按规范通过 `nextCursor` 翻页，避免只拿到第一页工具。
     */
    suspend fun listTools(server: McpServer, forceRefresh: Boolean = false): List<McpTool> {
        val key = cacheKey(server)
        if (!forceRefresh) {
            synchronized(toolsCacheLock) { toolsCache[key] }?.let { return it }
        }

        return runCatching {
            fetchTools(server)
        }.getOrElse {
            // 取工具失败时：有旧缓存就用旧的（会话过期、临时网络抖动都还能继续用），否则跳过该服务器
            synchronized(toolsCacheLock) { toolsCache[key] } ?: emptyList()
        }.also { tools ->
            if (tools.isNotEmpty()) {
                synchronized(toolsCacheLock) { toolsCache[key] = tools }
            }
        }
    }

    /** 这个服务器的工具是否已经在缓存里（命中时不需要再握手） */
    fun isCached(server: McpServer): Boolean =
        synchronized(toolsCacheLock) { toolsCache.containsKey(cacheKey(server)) }

    /** 清掉某个服务器的缓存（配置变更、删除、或手动重测时调用） */
    fun invalidateServer(serverId: String) {
        synchronized(toolsCacheLock) {
            toolsCache.keys.removeAll { it.startsWith(serverId + "|") }
        }
    }

    /** 测试一个服务器：强制重新握手并拉取工具列表 */
    suspend fun probe(server: McpServer): McpProbeResult {
        val startedAt = System.currentTimeMillis()
        // 强制走一次完整握手，避免命中旧会话/旧缓存得出“假成功”
        synchronized(sessions) { sessions.remove(server.url) }
        invalidateServer(server.id)

        val result = runCatching { fetchTools(server) }
        val elapsed = (System.currentTimeMillis() - startedAt).toInt()
        return result.fold(
            onSuccess = { tools ->
                if (tools.isNotEmpty()) {
                    synchronized(toolsCacheLock) { toolsCache[cacheKey(server)] = tools }
                    McpProbeResult(success = true, toolCount = tools.size, elapsedMs = elapsed, error = null)
                } else {
                    McpProbeResult(
                        success = false,
                        toolCount = 0,
                        elapsedMs = elapsed,
                        error = "服务器没有返回任何工具"
                    )
                }
            },
            onFailure = { error ->
                McpProbeResult(
                    success = false,
                    toolCount = 0,
                    elapsedMs = elapsed,
                    error = error.message ?: error.javaClass.simpleName
                )
            }
        )
    }

    private fun cacheKey(server: McpServer): String =
        server.id + "|" + server.url + "|" + server.apiKey.hashCode()

    private suspend fun fetchTools(server: McpServer): List<McpTool> {
        val session = ensureSession(server)

        val tools = mutableListOf<McpTool>()
        var cursor: String? = null
        var page = 0

        while (page < MAX_TOOL_PAGES) {
            page += 1
            val params = cursor?.takeIf { it.isNotBlank() }?.let { value ->
                buildJsonObject { put("cursor", value) }
            }
            // 第一页必须成功（失败要让 probe 拿到真实错误），翻页失败则保留已取到的部分
            val response = if (page == 1) {
                rpc(server, session, "tools/list", params)
            } else {
                runCatching { rpc(server, session, "tools/list", params) }.getOrNull() ?: break
            }
            val result = response["result"] as? JsonObject ?: break

            (result["tools"] as? JsonArray)?.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                tools += McpTool(
                    name = name,
                    description = obj["description"]?.jsonPrimitive?.contentOrNull ?: "",
                    inputSchema = obj["inputSchema"]?.toString()
                )
            }

            val next = result["nextCursor"]?.jsonPrimitive?.contentOrNull
            if (next.isNullOrBlank() || next == cursor) break
            cursor = next
        }

        return tools
    }

    /**
     * 调用服务器上的某个工具，返回结果（含成功/失败标记）。
     */
    suspend fun callTool(
        server: McpServer,
        toolName: String,
        arguments: Map<String, JsonElement>
    ): McpToolResult {
        val session = runCatching { ensureSession(server) }.getOrNull()
            ?: return McpToolResult(text = "调用工具失败：无法与 MCP 服务器建立会话", isError = true)

        val params = buildJsonObject {
            put("name", toolName)
            put("arguments", buildJsonObject {
                arguments.forEach { (key, value) -> put(key, value) }
            })
        }

        val response = try {
            rpc(server, session, "tools/call", params)
        } catch (e: Exception) {
            return McpToolResult(
                text = "调用工具失败：" + (e.message ?: e::class.simpleName.orEmpty()),
                isError = true
            )
        }

        val error = response["error"]
        if (error != null && error !is JsonNull) {
            val message = if (error is JsonObject) {
                error["message"]?.jsonPrimitive?.contentOrNull ?: error.toString()
            } else {
                error.toString()
            }
            return McpToolResult(text = "调用工具失败：$message", isError = true)
        }

        val result = response["result"] as? JsonObject
            ?: return McpToolResult(text = "调用工具失败：服务器没有返回 result", isError = true)

        val text = extractTextContent(result)
        if (result["isError"]?.jsonPrimitive?.booleanOrNull == true) {
            return McpToolResult(text = "调用工具失败：$text", isError = true)
        }
        return McpToolResult(text = text)
    }

    // ------------------------- JSON-RPC -------------------------

    /**
     * 建立（或复用）会话：先 `initialize`，成功后再补 `notifications/initialized`。
     *
     * `initialize` 失败时退化为"无状态端点"，后续请求不带会话头，
     * 保证老的极简 MCP 服务仍可用。
     */
    private suspend fun ensureSession(server: McpServer): Session {
        sessions[server.url]?.let { return it }

        val initializeBody = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", nextRequestId++)
            put("method", "initialize")
            put("params", buildJsonObject {
                put("protocolVersion", MCP_PROTOCOL_VERSION)
                put("capabilities", buildJsonObject {})
                put("clientInfo", buildJsonObject {
                    put("name", CLIENT_NAME)
                    put("version", CLIENT_VERSION)
                })
            })
        }

        val probe = runCatching {
            exchange(server, session = null, body = initializeBody, expectsResponse = true)
        }.getOrNull()
        val result = (probe?.body as? JsonObject)?.get("result") as? JsonObject

        if (result == null) {
            // 这个端点不支持握手（老式无状态 HTTP），退回直接调用
            val legacy = Session(
                protocolVersion = "",
                sessionId = probe?.sessionId,
                supportsInitialize = false
            )
            sessions[server.url] = legacy
            return legacy
        }

        val negotiated = result["protocolVersion"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: MCP_PROTOCOL_VERSION

        val session = Session(
            protocolVersion = negotiated,
            sessionId = probe?.sessionId,
            supportsInitialize = true
        )
        sessions[server.url] = session

        // 规范要求：initialize 之后必须通知服务器"我准备好了"（通知，没有 id）
        runCatching {
            exchange(
                server = server,
                session = session,
                body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", "notifications/initialized")
                },
                expectsResponse = false
            )
        }

        return session
    }

    /**
     * 发一个带 id 的请求，返回完整的 JSON-RPC 响应对象。
     *
     * 会话过期（服务器回 404）时重新握手并重试一次。
     */
    private suspend fun rpc(
        server: McpServer,
        session: Session,
        method: String,
        params: JsonObject? = null
    ): JsonObject {
        fun buildBody(): JsonObject = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", nextRequestId++)
            put("method", method)
            if (params != null) put("params", params)
        }

        val body = buildBody()
        val parsed: JsonElement? = try {
            exchange(server, session, body, expectsResponse = true).body
        } catch (e: McpHttpException) {
            if (e.status == 404 && session.sessionId != null) {
                // 会话被服务器忘掉了：重新 initialize 后再试一次
                sessions.remove(server.url)
                val renewed = ensureSession(server)
                exchange(server, renewed, buildBody(), expectsResponse = true).body
            } else {
                throw e
            }
        }

        val element = parsed ?: throw IllegalStateException("MCP 服务器没有返回可解析的响应")
        return element as? JsonObject
            ?: throw IllegalStateException("MCP 响应不是 JSON-RPC 对象")
    }

    /**
     * 一次 HTTP 交换。
     *
     * - `expectsResponse = false` 用于通知（服务器通常回 202，没有正文）；
     * - 普通响应的 Content-Type 可能是 JSON 也可能是 SSE，都支持。
     */
    private suspend fun exchange(
        server: McpServer,
        session: Session?,
        body: JsonObject,
        expectsResponse: Boolean
    ): ExchangeResult = client.preparePost(server.url) {
        contentType(ContentType.Application.Json)
        // 规范要求同时接受 JSON 与 SSE，否则严格的网关会拒绝
        header(HttpHeaders.Accept, ACCEPT_HEADER)
        if (server.apiKey.isNotBlank()) {
            header(HttpHeaders.Authorization, "Bearer " + server.apiKey.trim())
        }
        session?.sessionId?.let { header(SESSION_HEADER, it) }
        session?.protocolVersion?.takeIf { it.isNotBlank() }
            ?.let { header(PROTOCOL_VERSION_HEADER, it) }
        setBody(body.toString())
    }.execute { response ->
        val returnedSessionId = response.headers[SESSION_HEADER]
        if (returnedSessionId != null && session != null) {
            // 服务器可能刷新了会话 id，保存下来给后续请求用
            sessions[server.url] = session.copy(sessionId = returnedSessionId)
        }

        if (!expectsResponse) {
            return@execute ExchangeResult(body = null, sessionId = returnedSessionId)
        }

        if (!response.status.isSuccess()) {
            val detail = runCatching { response.bodyAsText() }.getOrDefault("").take(300)
            throw McpHttpException(
                status = response.status.value,
                message = "MCP 服务器返回 HTTP " + response.status.value +
                    if (detail.isBlank()) "" else "：" + detail
            )
        }

        val expectedId = (body["id"] as? JsonPrimitive)?.contentOrNull
        val isSse = response.contentType()?.match(ContentType.Text.EventStream) == true
        val parsed = if (isSse) {
            readSseMessage(response, expectedId)
        } else {
            runCatching { json.parseToJsonElement(response.bodyAsText()) }.getOrNull()
        }
        ExchangeResult(body = parsed, sessionId = returnedSessionId)
    }

    /**
     * 从 SSE 流里读出一条 JSON-RPC 响应。
     *
     * 服务器发完响应后可能不关连接（继续推送服务端通知），
     * 所以这里一拿到 id 匹配的消息就返回，不读到最后一行。
     */
    private suspend fun readSseMessage(response: HttpResponse, expectedId: String?): JsonElement? {
        val channel = response.bodyAsChannel()
        val data = StringBuilder()
        var message: JsonElement? = null

        while (true) {
            val line = channel.readUTF8Line() ?: break
            if (line.isBlank()) {
                if (data.isNotEmpty()) {
                    val parsed = runCatching { json.parseToJsonElement(data.toString()) }.getOrNull()
                    data.clear()
                    if (parsed != null && matchesId(parsed, expectedId)) {
                        message = parsed
                        break
                    }
                }
                continue
            }
            // 只关心 data: 行；event: / id: / retry: 对请求-响应模式没有用处
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").trimStart())
            }
        }

        if (message == null && data.isNotEmpty()) {
            val parsed = runCatching { json.parseToJsonElement(data.toString()) }.getOrNull()
            if (parsed != null && matchesId(parsed, expectedId)) message = parsed
        }
        return message
    }

    /** id 匹配即认为是本次请求的响应；通知（没有 id）直接忽略 */
    private fun matchesId(element: JsonElement, expectedId: String?): Boolean {
        val obj = element as? JsonObject ?: return false
        val actual = obj["id"]?.jsonPrimitive?.contentOrNull ?: return false
        return expectedId == null || actual == expectedId
    }

    /**
     * 从 MCP 响应中提取文本内容（兼容 result.content[].text 标准结构）。
     */
    private fun extractTextContent(result: JsonObject): String {
        val content = result["content"] as? JsonArray
            ?: return result["structuredContent"]?.toString() ?: result.toString()

        val sb = StringBuilder()
        content.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> obj["text"]?.jsonPrimitive?.contentOrNull?.let { sb.append(it) }
                else -> sb.append(element.toString())
            }
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    companion object {
        /** 我们支持的协议版本；服务器可以协商回更旧的版本 */
        private const val MCP_PROTOCOL_VERSION = "2025-06-18"
        private const val CLIENT_NAME = "OpenDroidChat"
        private const val CLIENT_VERSION = "1.0.0"

        private const val SESSION_HEADER = "Mcp-Session-Id"
        private const val PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version"
        private const val ACCEPT_HEADER = "application/json, text/event-stream"

        /** tools/list 最多翻多少页，防止服务器返回循环 cursor */
        private const val MAX_TOOL_PAGES = 10

        /** 见 [ToolCallMarkup]：这里保留原有入口，内部统一委托给标记解析器。 */
        fun extractMcpCallBlocks(text: String): List<String> =
            ToolCallMarkup.extractMcpCallBlocks(text)

        fun parseMcpCalls(text: String): List<McpToolCall> =
            ToolCallMarkup.parseMcpCalls(text)

        fun stripMcpCalls(text: String): String = ToolCallMarkup.stripMarkup(text)

        fun holdBackLength(text: String): Int = ToolCallMarkup.holdBackLength(text)
    }
}
