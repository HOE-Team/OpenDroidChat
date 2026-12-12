/*
OpenDroidChat Chat View Model
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.viewmodel

import android.content.Context
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hoeteam.opendroidchat.data.*
import com.hoeteam.opendroidchat.network.ContextSummarizer
import com.hoeteam.opendroidchat.network.LlmApiService
import com.hoeteam.opendroidchat.network.ToolCallMarkup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * 一次聊天请求所处阶段。
 *
 * 以前用 isLoading / isResponding 两个布尔量，UI 和 ViewModel 各取一个，
 * 结果就是“按钮亮着但点了没反应”“流式还没结束就能编辑/重发”。
 * 现在所有并发保护、输入框、操作按钮都只读这一个状态。
 */
enum class ChatPhase {
    Idle,
    CheckingMcp, // 正在与 MCP 服务器握手 / 拉取工具列表（可能持续几秒）
    Preparing, // 已发出请求，还没收到第一个 chunk
    Thinking,  // 正在接收思考内容
    Streaming, // 正在接收正文
    Tooling    // 正在执行 MCP 工具
}

/** 当前模型配置的加载状态：区分“还没读到”和“确实没有配置模型” */
sealed interface ModelState {
    data object Loading : ModelState
    data object Missing : ModelState
    data class Ready(val model: LlmModel) : ModelState
}

/** 一次性 UI 事件。用 Channel 发送，不会阻塞请求协程。 */
sealed interface ChatEvent {
    data class Error(val message: String, val canRetry: Boolean) : ChatEvent

    /** 系统 TTS 不可用（没有引擎 / 初始化失败 / 朗读失败） */
    data object TtsUnavailable : ChatEvent

    /** 系统语音识别不可用（没有识别服务 / 无权限 / 识别失败） */
    data object SttUnavailable : ChatEvent
}

/** 导入对话的界面状态。导入跑在 ViewModel 里，离开设置页也不会被打断。 */
sealed interface ImportUiState {
    data object Idle : ImportUiState
    data object Running : ImportUiState
    data class Done(val result: ImportResult) : ImportUiState
    data class Failed(val message: String) : ImportUiState
}

/** 触发一次滚动摘要至少需要多少条"尚未归纳"的消息 */
private const val SUMMARY_MIN_NEW_MESSAGES = 6

class ChatViewModel(
    private val apiService: LlmApiService,
    private val settingsRepository: SettingsRepository,
    private val conversationRepository: ConversationRepository,
    /** 系统 TTS；null 表示当前环境没有（例如测试） */
    private val ttsController: TtsController? = null,
    /** 系统语音识别；null 表示当前环境没有（例如测试） */
    private val sttController: SttController? = null
) : ViewModel() {

    // ------------------- UI 状态 -------------------
    // 模型分成两层：
    // - 默认模型：设置页里选的那一个，新对话默认用它；
    // - 会话模型：某条对话单独指定的模型，跟着会话实体一起落盘。
    // chatModel 就是"当前这条对话实际在用的模型"：会话模型优先，没指定才落到默认模型。
    val allModels: StateFlow<List<LlmModel>> = settingsRepository.allModelsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    /** 设置页选的默认模型（模型管理页用它标出当前选择） */
    val currentModel: StateFlow<LlmModel?> = settingsRepository.currentModelFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    /** 当前会话单独指定的模型 id；null 表示跟随默认模型 */
    private val _conversationModelId = MutableStateFlow<String?>(null)

    /**
     * modelState 明确区分“DataStore 还没读完”和“确实没有配置模型”，
     * 这样 ChatScreen 冷启动时不会先闪一下空配置页。
     * WhileSubscribed：没有界面订阅时停止下游收集，避免设置写入牵连聊天页重组。
     */
    val modelState: StateFlow<ModelState> = combine(
        settingsRepository.currentModelFlow,
        allModels,
        _conversationModelId
    ) { defaultModel, models, conversationModelId ->
        val chosen = models.firstOrNull { it.id == conversationModelId } ?: defaultModel
        if (chosen == null) ModelState.Missing else ModelState.Ready(chosen)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ModelState.Loading
    )

    /** 当前会话实际使用的模型（会话指定 > 默认模型） */
    val chatModel: StateFlow<LlmModel?> = modelState
        .map { (it as? ModelState.Ready)?.model }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    val mcpServers: StateFlow<List<McpServer>> = settingsRepository.mcpServersFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    // 危险区域的两个开关：默认关闭。
    // 用 Eagerly 而不是 WhileSubscribed，是因为请求/选文件时要在没有界面订阅的情况下也能读到值。
    val allowInsecureHttp: StateFlow<Boolean> = settingsRepository.allowInsecureHttpFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val unlimitedUpload: StateFlow<Boolean> = settingsRepository.unlimitedUploadFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 聊天列表的惯性甩动速度上限（dp/s），设置页可调 */
    val scrollFlingSpeed: StateFlow<Int> = settingsRepository.scrollFlingSpeedFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SettingsRepository.DEFAULT_SCROLL_FLING_SPEED
        )

    // ------------------- 程序功能开关 -------------------

    /** 文本朗读是否启用（关闭后隐藏朗读入口） */
    val ttsEnabled: StateFlow<Boolean> = settingsRepository.ttsEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** 语音输入是否启用（关闭后隐藏麦克风） */
    val sttEnabled: StateFlow<Boolean> = settingsRepository.sttEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** 文件与图片是否启用（关闭后隐藏附件入口） */
    val attachmentsEnabled: StateFlow<Boolean> = settingsRepository.attachmentsEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** 单次请求的上下文字符预算 */
    val contextBudget: StateFlow<Int> = settingsRepository.contextBudgetFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SettingsRepository.DEFAULT_CONTEXT_BUDGET
        )

    /** 是否启用上下文预算（危险区域里关掉后全量发送历史，也不再生成摘要） */
    val contextBudgetEnabled: StateFlow<Boolean> = settingsRepository.contextBudgetEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** 危险区域：是否允许超过 2M 字符的预算 */
    val contextBudgetLarge: StateFlow<Boolean> = settingsRepository.contextBudgetLargeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** 较早对话的滚动摘要；null 表示还没触发归纳 */
    private val _contextSummary = MutableStateFlow<String?>(null)
    val contextSummary: StateFlow<String?> = _contextSummary.asStateFlow()

    /** 摘要提示条是否已被收起（收起后改由顶栏图标入口代表） */
    private val _summaryBannerCollapsed = MutableStateFlow(false)
    val summaryBannerCollapsed: StateFlow<Boolean> = _summaryBannerCollapsed.asStateFlow()

    /** 摘要已经覆盖到哪条消息 */
    private var summaryUpToMessageId: Long? = null

    private val summarizer = ContextSummarizer(apiService)
    private var summaryJob: Job? = null

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    /**
     * 当前请求阶段。所有“能不能发送 / 能不能编辑 / 能不能切会话”的判断
     * 都只读这一个值，避免两个布尔量不同步。
     */
    private val _phase = MutableStateFlow(ChatPhase.Idle)
    val phase: StateFlow<ChatPhase> = _phase.asStateFlow()

    private var generationJob: Job? = null

    private val isBusy: Boolean
        get() = _phase.value != ChatPhase.Idle

    /**
     * 同步解析"当前会话实际用的模型"。
     *
     * StateFlow 的 combine 有传播延迟：切换模型后立刻取 .value 可能还是旧模型，
     * 所以这里直接用 _conversationModelId + allModels 现算一遍，保证发送/落盘拿到的是新选择。
     */
    private val activeModel: LlmModel?
        get() {
            val conversationModel = _conversationModelId.value
                ?.let { id -> allModels.value.firstOrNull { it.id == id } }
            return conversationModel
                ?: (modelState.value as? ModelState.Ready)?.model
                ?: currentModel.value
        }

    // ------------------- 聊天内的思考 / MCP 快捷开关 -------------------

    /** 本次会话是否启用思考（在模型配置的基础上可在聊天页临时关闭） */
    private val _thinkingEnabled = MutableStateFlow(true)

    /** 思考强度覆盖值；null 表示沿用模型配置里保存的值 */
    private val _reasoningEffort = MutableStateFlow<String?>(null)

    /** 本次会话是否允许调用 MCP 工具 */
    private val _mcpEnabled = MutableStateFlow(true)

    /** 供 UI 读取的思考开关：模型不支持思考时恒为 false */
    val thinkingEnabled: StateFlow<Boolean> = combine(
        chatModel,
        _thinkingEnabled
    ) { model, enabled ->
        enabled && (model?.supportsThinking == true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val mcpEnabled: StateFlow<Boolean> = _mcpEnabled.asStateFlow()

    /** 实际生效的思考强度（用户覆盖 > 模型保存值 > provider 默认值） */
    val reasoningEffort: StateFlow<String?> = combine(
        chatModel,
        _reasoningEffort
    ) { model, override ->
        override ?: model?.reasoningEffort ?: model?.defaultReasoningEffort
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val reasoningEffortOptions: StateFlow<List<String>> = chatModel
        .map { it?.reasoningEffortOptions.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setThinkingEnabled(enabled: Boolean) {
        if (_thinkingEnabled.value == enabled) return
        _thinkingEnabled.value = enabled
        // 开启时如果没有覆盖值，用模型默认强度兜底
        if (enabled && _reasoningEffort.value == null) {
            _reasoningEffort.value = activeModel?.reasoningEffort
                ?: activeModel?.defaultReasoningEffort
                ?: activeModel?.reasoningEffortOptions?.firstOrNull()
        }
    }

    fun setReasoningEffort(effort: String) {
        _reasoningEffort.value = effort
    }

    fun setMcpEnabled(enabled: Boolean) {
        _mcpEnabled.value = enabled
    }

    /** 正在朗读的消息 id（null 表示没有在朗读） */
    val ttsSpeakingMessageId: StateFlow<Long?> = ttsController?.speakingMessageId
        ?: MutableStateFlow<Long?>(null)

    /** 是否正在语音输入 */
    private val _voiceListening = MutableStateFlow(false)
    val voiceListening: StateFlow<Boolean> = _voiceListening.asStateFlow()

    /** 开始语音输入：识别结果实时写进输入框，最终结果替换临时结果 */
    fun startVoiceInput() {
        val controller = sttController ?: run {
            _events.trySend(ChatEvent.SttUnavailable)
            return
        }
        if (_voiceListening.value) return

        val baseText = _inputText.value
        val started = controller.start(
            SttController.defaultLanguageTag(),
            object : SttController.Callback {
                override fun onReady() = Unit

                override fun onPartial(text: String) {
                    _inputText.value = mergeVoiceText(baseText, text)
                }

                override fun onFinal(text: String) {
                    _inputText.value = mergeVoiceText(baseText, text)
                    _voiceListening.value = false
                }

                override fun onError(message: String, fatal: Boolean) {
                    _voiceListening.value = false
                    if (fatal) {
                        _events.trySend(ChatEvent.SttUnavailable)
                    }
                }

                override fun onEnd() {
                    _voiceListening.value = false
                }
            }
        )

        if (started) {
            _voiceListening.value = true
        } else {
            _events.trySend(ChatEvent.SttUnavailable)
        }
    }

    /** 停止语音输入：让引擎给出最终结果 */
    fun stopVoiceInput() {
        _voiceListening.value = false
        sttController?.stop()
    }

    /** 拼接语音结果：中文之间不留空格，其它情况加一个空格 */
    private fun mergeVoiceText(base: String, spoken: String): String {
        val trimmed = base.trimEnd()
        if (trimmed.isEmpty()) return spoken
        val needsSpace = !isCjk(trimmed.last()) || !isCjk(spoken.firstOrNull() ?: ' ')
        return if (needsSpace) trimmed + " " + spoken else trimmed + spoken
    }

    private fun isCjk(ch: Char): Boolean =
        ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF

    /** 朗读指定消息（同一条再点一次由 UI 转成停止） */
    fun speakMessage(messageId: Long) {
        val controller = ttsController ?: run {
            _events.trySend(ChatEvent.TtsUnavailable)
            return
        }
        val message = _messages.value.firstOrNull { it.id == messageId } ?: return
        if (message.text.isBlank()) return
        controller.speak(messageId = messageId, markdown = message.text)
    }

    fun stopSpeaking() {
        ttsController?.stop()
    }

    // 一次性事件：用带缓冲的 Channel，发送端永远不会被 Snackbar 的显示时长阻塞。
    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    init {
        ttsController?.let { controller ->
            viewModelScope.launch {
                controller.unavailableEvents.collect {
                    _events.trySend(ChatEvent.TtsUnavailable)
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        sttController?.destroy()
        ttsController?.shutdown()
    }

    private fun postError(message: String, canRetry: Boolean) {
        _events.trySend(ChatEvent.Error(message = message, canRetry = canRetry))
    }

    // 一次请求开始时通知列表做一次“定位到最新”的滚动。
    // 覆盖发送、重试、重新生成、编辑后重发；整个聊天页只有这一处会触发
    // 程序化滚动。流式输出期间不再滚动：助手消息已经在 index 0，
    // reverseLayout 会让它随着内容增长保持贴底。
    private val _scrollToLatest = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val scrollToLatest: SharedFlow<Unit> = _scrollToLatest.asSharedFlow()

    // 附件选择状态：一次可以带多个文件/图片
    private val _attachments = MutableStateFlow<List<SelectedFile>>(emptyList())
    val attachments: StateFlow<List<SelectedFile>> = _attachments.asStateFlow()

    // 消息编辑状态
    private val _editingMessageId = MutableStateFlow<Long?>(null)
    val editingMessageId: StateFlow<Long?> = _editingMessageId.asStateFlow()

    private val _editingText = MutableStateFlow("")
    val editingText: StateFlow<String> = _editingText.asStateFlow()

    // ------------------- 历史对话状态 -------------------

    // 当前会话的持久化实体（内存中的最新快照，用于更新标题/时间）
    private var activeConversation: Conversation? = null

    // 会话保存与「清除当前会话 ID」都串行执行，保证落盘顺序
    private val persistenceMutex = Mutex()

    // 已使用过的最大消息 ID：同一毫秒内创建多条消息时也不会撞 id
    // （LazyColumn 以 id 作为 key，重复会导致崩溃）
    private var lastMessageId: Long = 0L

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _conversationTitle = MutableStateFlow<String?>(null)
    val conversationTitle: StateFlow<String?> = _conversationTitle.asStateFlow()

    /** 历史对话列表（按最近更新时间倒序） */
    val conversations: StateFlow<List<ConversationSummary>> = conversationRepository.conversations

    // ------------------- 导入对话 -------------------

    private val _importState = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    /**
     * 从供应商导出包导入对话。
     *
     * 解析在 IO 上做，落盘逐个串行；已经导入过的会话按 id 跳过，可以重复导入同一个包。
     * 运行在 viewModelScope 里，用户中途离开设置页也不会把导入打断。
     */
    fun startImport(
        context: Context,
        uri: android.net.Uri,
        format: com.hoeteam.opendroidchat.data.ImportFormat
    ) {
        if (_importState.value is ImportUiState.Running) return
        _importState.value = ImportUiState.Running

        viewModelScope.launch {
            _importState.value = try {
                val result = withContext(Dispatchers.IO) {
                    val conversations =
                        ChatImportService.parse(context.applicationContext, uri, format)

                    // 先记下导入前有哪些会话：仓库有 100 条上限，导入可能触发清理，
                    // 这里统计"被清理掉的旧会话"，好在结果里如实告诉用户
                    conversationRepository.refresh()
                    val beforeIds = conversationRepository.conversations.value.map { it.id }.toSet()

                    var imported = 0
                    var skipped = 0
                    var failed = 0
                    conversations.forEach { conversation ->
                        if (conversationRepository.exists(conversation.id)) {
                            skipped++
                        } else {
                            runCatching { conversationRepository.save(conversation) }
                                .onSuccess { imported++ }
                                .onFailure { failed++ }
                        }
                    }

                    conversationRepository.refresh()
                    val afterIds = conversationRepository.conversations.value.map { it.id }.toSet()
                    val pruned = beforeIds.count { it !in afterIds }

                    ImportResult(
                        imported = imported,
                        skipped = skipped,
                        failed = failed,
                        pruned = pruned
                    )
                }
                ImportUiState.Done(result)
            } catch (e: Exception) {
                ImportUiState.Failed(e.localizedMessage ?: e.message ?: "导入失败")
            }
        }
    }

    fun clearImportState() {
        _importState.value = ImportUiState.Idle
    }

    init {
        restoreLastConversation()
    }

    // ------------------- 聊天逻辑 -------------------

    fun updateInputText(newText: String) {
        _inputText.value = newText
    }

    /**
     * 追加附件。
     *
     * 按 localPath 去重：用户连续选两次同一个文件时不会出现两个一模一样的 Chip。
     */
    fun addAttachments(files: List<SelectedFile>) {
        if (files.isEmpty()) return
        _attachments.update { current ->
            val existing = current.mapNotNull { it.localPath }.toHashSet()
            current + files.filter { it.localPath == null || it.localPath !in existing }
        }
    }

    /** 移除单个附件，同时删掉它落盘的那份拷贝 */
    fun removeAttachment(file: SelectedFile) {
        _attachments.update { current ->
            current.filterNot { it.localPath == file.localPath && it.uri == file.uri }
        }
        deleteAttachment(file.localPath)
    }

    /**
     * 丢弃草稿附件。
     *
     * [deleteFiles] 为 true 表示这些附件从未被任何消息引用，可以连本地文件一起删；
     * 发送成功后调用时必须传 false —— 文件已经属于那条消息了。
     */
    private fun discardDraftAttachments(deleteFiles: Boolean) {
        if (deleteFiles) {
            _attachments.value.forEach { deleteAttachment(it.localPath) }
        }
        _attachments.value = emptyList()
    }

    // ------------------- 消息编辑 / 重新生成 -------------------

    /**
     * 开始编辑某条用户消息
     */
    fun startEditing(messageId: Long) {
        if (isBusy) return
        val msg = _messages.value.find { it.id == messageId } ?: return
        _editingMessageId.value = messageId
        _editingText.value = msg.text
    }

    fun updateEditingText(newText: String) {
        _editingText.value = newText
    }

    fun cancelEditing() {
        _editingMessageId.value = null
        _editingText.value = ""
    }

    /**
     * 保存用户消息的修改，并截断其后内容重新发送给大语言模型
     */
    fun saveEditedMessage(messageId: Long) {
        if (isBusy) return
        val model = activeModel ?: return
        val newText = _editingText.value.trim()
        if (newText.isBlank()) return

        val idx = _messages.value.indexOfFirst { it.id == messageId }
        if (idx < 0) return

        // 更新该用户消息的文本，并截断其后所有消息（重新生成后续内容）
        _messages.update { list ->
            val updated = list.toMutableList()
            updated[idx] = updated[idx].copy(text = newText)
            updated.subList(0, idx + 1)
        }

        _editingMessageId.value = null
        _editingText.value = ""
        // 截断后的对话已经是新的历史版本，先保存再请求
        persistActiveConversation()

        launchRequest(model)
    }

    /**
     * 让大语言模型重新生成指定 AI 消息（移除该消息及其后内容后重新请求）
     */
    fun regenerateMessage(messageId: Long) {
        if (isBusy) return
        val model = activeModel ?: return

        val idx = _messages.value.indexOfFirst { it.id == messageId }
        if (idx < 0) return

        // 移除该 AI 消息及其后所有消息，保留其前内容
        _messages.update { list -> list.subList(0, idx) }
        persistActiveConversation()

        launchRequest(model)
    }

    /**
     * 重试最后一次 API 调用
     */
    fun retryLastRequest() {
        if (isBusy) return
        val model = activeModel ?: return

        // 移除最后一条错误消息；错误用字段标记，不再靠文案判断
        _messages.update { list ->
            val last = list.lastOrNull()
            if (last != null && (last.isError || last.text.contains(Conversation.ERROR_MARKER))) {
                list.dropLast(1)
            } else {
                list
            }
        }

        // 不在内存里缓存整份附件/API 消息，重试时重新按需构建
        launchRequest(model)
    }

    fun sendMessage() {
        // 发送前收掉语音输入：否则识别结果会在发送后又写回输入框
        if (_voiceListening.value) stopVoiceInput()
        if (isBusy) return
        val model = activeModel
        val text = _inputText.value.trim()
        val files = _attachments.value

        if (model == null || model.apiKey.isBlank() || model.modelName.isBlank()) {
            postError("请先配置有效的 LLM API 实例！", canRetry = false)
            return
        }
        if (text.isBlank() && files.isEmpty()) return
        if (files.any { it.isImage } && !model.supportsImageInput) {
            postError("当前模型不支持图片上传，请更换模型或移除图片附件。", canRetry = false)
            return
        }

        // 用户消息只保存文本本身，不包含文件内容
        val userMessage = Message(
            id = nextMessageId(),
            text = text,
            sender = Sender.USER,
            selectedFiles = files.ifEmpty { null }
        )
        _messages.update { it + userMessage }
        _inputText.value = ""
        // 附件已经属于这条消息，本地文件不能删
        discardDraftAttachments(deleteFiles = false)
        // 立即落盘：即使随后请求失败或进程被杀，用户的输入也不会丢
        persistActiveConversation()

        launchRequest(model)
    }

    /**
     * 停止当前生成。
     *
     * 取消请求协程后，executeChatRequest 的 finally 会复位阶段并落盘；
     * 这里再主动收尾一次，保证：
     * - 不会留下一个永远停在"流式中"的占位气泡；
     * - 如果一个 token 都还没收到，就直接把空气泡删掉，而不是留一条空白消息。
     */
    fun stopGenerating() {
        val job = generationJob
        generationJob = null

        // 先定位"这次正在回答的那条消息"，再取消请求。
        // 取消后 executeChatRequest 的 finally 会立刻把 isStreaming 复位，
        // 那时再靠 isStreaming 去找就已经找不到人了。
        val targetId = _messages.value
            .lastOrNull()
            ?.takeIf { it.sender == Sender.LLM && !it.isError }
            ?.id

        job?.cancel()
        _phase.value = ChatPhase.Idle

        _messages.update { list ->
            list.map { message ->
                if (message.id == targetId) {
                    // 标记为"用户手动停止"：UI 会在这条回答下面显示一行灰色说明，
                    // 落盘后重新打开历史也保留这个标记。
                    // 注意即使一个 token 都没收到也要保留这条消息——
                    // 它是"我按了停止"这件事的唯一载体，删掉用户就什么反馈都看不到了。
                    message.copy(
                        isStreaming = false,
                        isThinkingStreaming = false,
                        stoppedByUser = true
                    )
                } else {
                    message
                }
            }
        }
        persistActiveConversation()
    }

    /**
     * 统一发起一次请求。
     *
     * API 消息不再常驻缓存：每次发送/重试都在 IO 上按需读取附件并构建，
     * 请求结束即随协程释放，避免图片 Base64/文本附件反复复制后 OOM。
     */
    private fun launchRequest(baseModel: LlmModel) {
        if (isBusy) return

        // 危险区域默认关闭：http:// 明文地址在未显式开启时直接拒绝，
        // 避免 API Key 和对话内容无声地走在明文通道上。
        // （系统层面也需要 usesCleartextTraffic，两者配合才是"默认拒绝、显式放行"）
        val customUrl = baseModel.customApiUrl?.trim().orEmpty()
        if (customUrl.startsWith("http://", ignoreCase = true) && !allowInsecureHttp.value) {
            postError(
                "该模型使用的是 http:// 明文地址。请前往「设置 → 危险区域」开启「允许非加密的 HTTP 连接」后重试。",
                canRetry = false
            )
            return
        }

        // MCP 服务器同样受这条限制：开启 MCP 时不允许悄悄走明文通道
        if (_mcpEnabled.value && !allowInsecureHttp.value) {
            val insecureServer = mcpServers.value.firstOrNull {
                it.enabled && it.url.trim().startsWith("http://", ignoreCase = true)
            }
            if (insecureServer != null) {
                postError(
                    "MCP 服务器「" + insecureServer.name + "」使用的是 http:// 明文地址。请前往「设置 → 危险区域」开启「允许非加密的 HTTP 连接」后重试。",
                    canRetry = false
                )
                return
            }
        }

        cancelEditing()
        _phase.value = ChatPhase.Preparing
        generationJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val apiMessages = buildApiMessages()
                if (apiMessages.isEmpty()) {
                    postError("没有可发送的消息", canRetry = false)
                    _phase.value = ChatPhase.Idle
                    return@launch
                }
                executeChatRequest(baseModel, apiMessages)
            } catch (e: CancellationException) {
                // buildApiMessages 阶段被取消时不会进入 executeChatRequest，
                // 这里复位，避免切模型后 clearChat 被 isBusy 拦住。
                _phase.value = ChatPhase.Idle
                throw e
            } catch (e: Exception) {
                postError(
                    "读取附件失败：${e.localizedMessage ?: e.message ?: "未知错误"}",
                    canRetry = false
                )
                _phase.value = ChatPhase.Idle
            } finally {
                // 只有当前协程仍是"正在生成"的那一个时才清空，
                // 避免停止旧请求的收尾动作把刚发起的新请求抹掉
                if (generationJob === coroutineContext[Job]) {
                    generationJob = null
                }
            }
        }.also { it.start() }
        // 用户发送时这里会直接对准新消息；流式期间不会再有第二次滚动。
        _scrollToLatest.tryEmit(Unit)
    }

    /**
     * 构建发送给 API 的消息列表。
     *
     * 附件内容在这里按需从本地文件读取，构建完的 API 消息只活在本次请求
     * 协程里；不再缓存到 ViewModel 字段，也不写回聊天消息。
     */
    private suspend fun buildApiMessages(): List<ApiMessage> = withContext(Dispatchers.IO) {
        val visible = _messages.value
            .filter { !it.isError && !it.text.contains(Conversation.ERROR_MARKER) }

        // 关掉预算就全量发送，交给服务端自己的窗口
        val window = if (contextBudgetEnabled.value) {
            trimToContextBudget(visible, contextBudget.value.toLong())
        } else {
            visible
        }

        // 摘要放在最前面，且内容稳定 → 提示词前缀缓存友好
        val contextBlocks = buildList {
            // 关掉预算时发送的是完整历史，摘要就是重复信息，别再占 token
            if (contextBudgetEnabled.value) {
                _contextSummary.value?.trim()?.takeIf { it.isNotBlank() }?.let {
                    add(
                        ApiMessage(
                            role = "system",
                            content = JsonPrimitive("[较早对话的摘要]\n" + it)
                        )
                    )
                }
            }
        }

        contextBlocks + window
            .mapNotNull { msg ->
                val files = msg.attachments
                val images = files.filter { it.isImage }
                val textFiles = files.filterNot { it.isImage }

                val textContent = when {
                    msg.sender == Sender.LLM -> buildAssistantContent(msg)
                    textFiles.isEmpty() -> msg.text
                    else -> buildUserMessageText(msg.text, textFiles)
                }
                if (textContent.isBlank() && msg.sender == Sender.LLM) {
                    // 仅包含工具调用的空 assistant 消息不回传，避免部分 API 拒绝空内容
                    return@mapNotNull null
                }

                // 图片走多模态 content 数组，文本附件拼进正文
                val content = if (msg.sender == Sender.USER && images.isNotEmpty()) {
                    buildMultimodalContent(textContent, images)
                } else {
                    JsonPrimitive(textContent)
                }

                ApiMessage(
                    role = if (msg.sender == Sender.USER) "user" else "assistant",
                    content = content
                )
            }
    }

    /** 新附件从磁盘读取；旧历史数据仍可能把内容直接存在 content 里。 */
    private fun readAttachmentText(file: SelectedFile): String {
        val path = file.localPath
        if (!path.isNullOrBlank()) {
            val local = File(path)
            if (!local.exists()) {
                throw IllegalStateException("附件文件已失效：${file.fileName}")
            }
            return local.readText()
        }
        return file.content
    }

    /** 图片读取为 Base64；返回值只在本次请求构建期间使用。 */
    private fun readAttachmentBase64(file: SelectedFile): String {
        val path = file.localPath
        if (!path.isNullOrBlank()) {
            val local = File(path)
            if (!local.exists()) {
                throw IllegalStateException("附件文件已失效：${file.fileName}")
            }
            return Base64.encodeToString(local.readBytes(), Base64.NO_WRAP)
        }
        return file.content
    }

    /** 构建 OpenAI 兼容的多模态用户消息：文字 + 一张或多张 base64 图片。 */
    private fun buildMultimodalContent(
        text: String,
        images: List<SelectedFile>
    ): JsonElement {
        return buildJsonArray {
            if (text.isNotBlank()) {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    }
                )
            }
            images.forEach { file ->
                val base64 = readAttachmentBase64(file)
                add(
                    buildJsonObject {
                        put("type", "image_url")
                        put(
                            "image_url",
                            buildJsonObject {
                                put(
                                    "url",
                                    "data:${file.mimeType ?: "image/jpeg"};base64,$base64"
                                )
                            }
                        )
                    }
                )
            }
        }
    }

    /** 工具调用会把正文拆进 segments，回传给 API 时需要按顺序拼回。 */
    private fun buildAssistantContent(message: Message): String {
        val parts = mutableListOf<String>()
        message.segments.filterIsInstance<McpSegment.Text>().forEach {
            if (it.text.isNotBlank()) parts += it.text
        }
        if (message.text.isNotBlank()) parts += message.text
        return parts.joinToString("\n\n")
    }

    /**
     * 执行聊天请求（流式/非流式 / MCP 工具调用）。
     *
     * 统一在这里创建助手占位消息、处理异常、复位阶段并落盘：
     * 子方法只负责“把结果写进占位消息”，不再各自 append/emit/finally。
     */
    private suspend fun executeChatRequest(baseModel: LlmModel, apiMessages: List<ApiMessage>) {
        val assistantId = nextMessageId()
        appendMessage(
            Message(
                id = assistantId,
                text = "",
                sender = Sender.LLM,
                isStreaming = true
            )
        )

        _scrollToLatest.tryEmit(Unit)

        // 聊天页顶部的 Chips 可以在本次会话中临时开关思考 / MCP，
        // 这里把覆盖值应用到请求所用的模型配置上，不改动已保存的设置
        val requestModel = baseModel.copy(
            // 聊天页 Chip 是唯一运行时开关；模型配置里的旧布尔值不再参与决策。
            enableThinking = _thinkingEnabled.value && baseModel.supportsThinking,
            reasoningEffort = when {
                !_thinkingEnabled.value -> null
                _reasoningEffort.value != null -> _reasoningEffort.value
                baseModel.reasoningEffort != null -> baseModel.reasoningEffort
                else -> baseModel.defaultReasoningEffort
            }
        )
        val enabledServers = if (_mcpEnabled.value) {
            mcpServers.value.filter { it.enabled }
        } else {
            emptyList()
        }

        try {
            if (enabledServers.isNotEmpty()) {
                executeMcpRequest(requestModel, apiMessages, enabledServers, assistantId)
            } else if (requestModel.useStream) {
                executeStreamingRequest(requestModel, apiMessages, assistantId)
            } else {
                executeNonStreamingRequest(requestModel, apiMessages, assistantId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorText = "LLM API 响应出错: ${e.message ?: "未知错误"}"
            updateMessageById(assistantId) {
                it.copy(
                    text = errorText,
                    isError = true,
                    isStreaming = false,
                    isThinkingStreaming = false
                )
            }
            postError(
                message = "API 调用失败：${e.localizedMessage ?: e.message ?: "未知错误"}",
                canRetry = true
            )
        } finally {
            updateMessageById(assistantId) {
                it.copy(isStreaming = false, isThinkingStreaming = false)
            }
            _phase.value = ChatPhase.Idle
            // 一次问答结束后保存会话（流式过程中不写盘，避免频繁 IO）
            persistActiveConversation()
            // 这一轮之后如果已经超出上下文预算，后台把老消息归纳成摘要
            scheduleContextSummary()
        }
    }

    private suspend fun executeMcpRequest(
        currentModel: LlmModel,
        apiMessages: List<ApiMessage>,
        mcpServers: List<McpServer>,
        assistantId: Long
    ) {
        val useStream = currentModel.useStream

        // 只保存“当前一轮”的思考：工具开始时固化进 segments 并清空。
        // 之前用跨轮累加的 StringBuilder，下一轮会把上一轮思考再拼回 reasoningText，
        // 界面上就会重复出现大段思考内容。
        val roundReasoning = StringBuilder()

        val result = apiService.sendChatWithMcp(
            apiMessages, currentModel, mcpServers,
            stream = useStream,
            onChunk = { content: String, reasoningText: String? ->
                if (!reasoningText.isNullOrEmpty()) {
                    roundReasoning.append(reasoningText)
                    _phase.value = ChatPhase.Thinking
                }
                if (content.isNotEmpty()) {
                    _phase.value = ChatPhase.Streaming
                }
                val aggregatedReasoning = roundReasoning.toString().ifEmpty { null }
                updateMessageById(assistantId) { m ->
                    m.copy(
                        text = if (content.isEmpty()) m.text else m.text + content,
                        reasoningText = aggregatedReasoning ?: m.reasoningText,
                        isStreaming = true,
                        // 开始输出正文时思考已经结束，避免思考块一直显示“思考中…”
                        isThinkingStreaming = when {
                            reasoningText != null -> reasoningText.isNotBlank()
                            content.isNotEmpty() -> false
                            else -> m.isThinkingStreaming
                        }
                    )
                }
            },
            onCheckingMcp = { _phase.value = ChatPhase.CheckingMcp },
            onMcpChecked = { _phase.value = ChatPhase.Preparing },
            onToolStart = { serverName: String, toolName: String ->
                _phase.value = ChatPhase.Tooling
                // 本轮思考已经写进消息，下一轮从空开始
                roundReasoning.clear()
                updateMessageById(assistantId) { m ->
                    val segments = m.segments.toMutableList()
                    if (!m.reasoningText.isNullOrBlank()) {
                        segments += McpSegment.Thinking(m.reasoningText)
                    }
                    // 把调用前已经输出的正文也固化到分段中，保证
                    // 「正文 → 工具调用 → 后续正文」的显示顺序不被破坏。
                    val visibleText = ToolCallMarkup.stripMarkup(m.text)
                    if (visibleText.isNotBlank()) {
                        segments += McpSegment.Text(visibleText)
                    }
                    val last = segments.lastOrNull()
                    if (last is McpSegment.Calls) {
                        segments[segments.size - 1] = McpSegment.Calls(
                            last.calls + McpCallInfo(serverName = serverName, toolName = toolName, durationMs = 0, pending = true)
                        )
                    } else {
                        segments += McpSegment.Calls(
                            listOf(McpCallInfo(serverName = serverName, toolName = toolName, durationMs = 0, pending = true))
                        )
                    }
                    m.copy(
                        reasoningText = null,
                        isThinkingStreaming = false,
                        text = "",
                        segments = segments
                    )
                }
            },
            onToolComplete = { completed: McpCallInfo ->
                // 工具调用完成：将“进行中”的调用替换为完成状态（立即显示）
                _phase.value = ChatPhase.Preparing
                updateMessageById(assistantId) { m ->
                    var replaced = false
                    val newSegments = m.segments.map { seg ->
                        if (replaced) seg
                        else when (seg) {
                            is McpSegment.Thinking -> seg
                            is McpSegment.Text -> seg
                            is McpSegment.Calls -> McpSegment.Calls(seg.calls.map { call ->
                                if (!replaced && call.pending) {
                                    replaced = true
                                    completed
                                } else call
                            })
                        }
                    }
                    m.copy(segments = newSegments)
                }
            },
        )

        // 最终化消息：用最终结果替换“进行中”的调用信息，保留分段顺序
        updateMessageById(assistantId) { m ->
            val finalCalls = result.mcpCalls
            var callIdx = 0
            val finalizedSegments = m.segments.map { seg ->
                when (seg) {
                    is McpSegment.Thinking -> seg
                    is McpSegment.Text -> seg
                    is McpSegment.Calls -> McpSegment.Calls(seg.calls.map { call ->
                        if (call.pending && callIdx < finalCalls.size) {
                            val f = finalCalls[callIdx]
                            callIdx++
                            f
                        } else call
                    })
                }
            }
            val finalText = ToolCallMarkup.stripMarkup(
                result.content.ifBlank { m.text }
            )
            m.copy(
                // 工具执行完但模型没有返回文本时给出明确提示，避免“回复停住”
                text = finalText.ifBlank {
                    if (finalizedSegments.any { it is McpSegment.Calls }) {
                        "（工具调用已完成，但模型没有返回内容，可尝试重新生成）"
                    } else {
                        ""
                    }
                },
                reasoningText = result.reasoningText,
                isStreaming = false,
                isThinkingStreaming = false,
                segments = finalizedSegments
            )
        }
    }

    private suspend fun executeStreamingRequest(
        currentModel: LlmModel,
        apiMessages: List<ApiMessage>,
        assistantId: Long
    ) {
        // 不在这里累积全文：每次都用增量追加到消息里，避免长回答时反复复制整段文本
        // 思考内容按片段累加：服务端每个 chunk 只带新增的那段
        val reasoningBuilder = StringBuilder()
        var isThinkingStreaming = false
        val shouldIgnoreThinking = !currentModel.enableThinking

        apiService.sendChatStream(
            apiMessages,
            currentModel,
            throttleMillis = LlmApiService.STREAM_THROTTLE_MS
        ).collect { chunk ->
            if (!shouldIgnoreThinking && !chunk.reasoningText.isNullOrEmpty()) {
                reasoningBuilder.append(chunk.reasoningText)
                isThinkingStreaming = true
                _phase.value = ChatPhase.Thinking
            }
            if (chunk.content.isNotEmpty()) {
                isThinkingStreaming = false
                _phase.value = ChatPhase.Streaming
            }

            appendMessageChunk(
                id = assistantId,
                content = chunk.content,
                reasoningText = if (shouldIgnoreThinking) {
                    null
                } else {
                    reasoningBuilder.toString().ifEmpty { null }
                },
                isThinkingStreaming = isThinkingStreaming
            )
        }

        // 流结束却什么也没收到：给一条明确提示，避免留下空气泡
        updateMessageById(assistantId) { message ->
            if (message.text.isBlank() &&
                message.reasoningText.isNullOrBlank() &&
                message.segments.isEmpty()
            ) {
                message.copy(text = "未能获取到 LLM API 响应。")
            } else {
                message
            }
        }
    }

    private suspend fun executeNonStreamingRequest(
        currentModel: LlmModel,
        apiMessages: List<ApiMessage>,
        assistantId: Long
    ) {
        val result = apiService.sendChat(apiMessages, currentModel)
        updateMessageById(assistantId) {
            it.copy(
                text = result.content,
                reasoningText = result.reasoningText,
                isStreaming = false,
                isThinkingStreaming = false
            )
        }
    }

    /**
     * 把若干文本附件按顺序拼到用户正文后面（图片不走这里）。
     *
     * 单个文件超过 [MAX_ATTACHMENT_TEXT_CHARS] 时只内联前面一段：
     * 这类内容会一直留在历史里，每一轮都要重新付一次 token。
     */
    private fun buildUserMessageText(
        text: String,
        files: List<SelectedFile>
    ): String {
        val blocks = files.joinToString("\n\n") { file ->
            buildTextAttachmentBlock(file.fileName, readAttachmentText(file))
        }
        return if (text.isBlank()) blocks else text + "\n\n" + blocks
    }

    /** 追加一条消息：复制原列表后 add，避免 update{} 的整表映射 */
    private fun appendMessage(message: Message) {
        val updated = _messages.value.toMutableList()
        updated += message
        _messages.value = updated
    }

    /**
     * 流式增量追加。
     *
     * 旧实现每个 chunk 都把累积全文拼成新字符串传入，长回答时会产生
     * O(n²) 的拷贝；这里只在消息尾部追加新增内容，最后再传 null 做收尾。
     */
    private fun appendMessageChunk(
        id: Long,
        content: String,
        reasoningText: String?,
        isThinkingStreaming: Boolean
    ) {
        updateMessageById(id) { message ->
            message.copy(
                text = if (content.isEmpty()) message.text else message.text + content,
                reasoningText = reasoningText ?: message.reasoningText,
                isStreaming = true,
                isThinkingStreaming = isThinkingStreaming
            )
        }
    }

    private inline fun updateMessageById(id: Long, transform: (Message) -> Message) {
        val list = _messages.value
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return
        val updated = list.toMutableList()
        updated[index] = transform(updated[index])
        _messages.value = updated
    }

    /**
     * 新建对话：先把当前会话保存到历史记录，再清空界面开始新的对话
     */
    fun clearChat() {
        if (isBusy) return
        persistActiveConversation()
        resetConversationState()
    }

    // ------------------- 历史对话逻辑 -------------------

    /**
     * 冷启动时的初始会话。
     *
     * 默认从一段全新的对话开始；只有用户在设置里打开「启动时恢复上次对话」，
     * 才会续接上次打开的会话。
     */
    private fun restoreLastConversation() {
        viewModelScope.launch {
            // 先把历史列表读进内存，之后展开抽屉时无需再等待磁盘
            conversationRepository.refresh()
            // 顺手回收老版本遗留的孤儿附件（旧版删除会话只删了 JSON）
            conversationRepository.gcOrphanAttachments()

            if (!settingsRepository.resumeLastConversationFlow.first()) return@launch

            val lastId = settingsRepository.activeConversationIdFlow.first()
            if (lastId.isNullOrBlank() || _messages.value.isNotEmpty()) return@launch

            val conversation = conversationRepository.load(lastId)
            if (conversation == null) {
                // 会话文件已不存在（例如已被清空），忘掉这个 id
                settingsRepository.setActiveConversationId(null)
            } else if (_messages.value.isEmpty()) {
                // 恢复期间用户可能已经开始新对话，此时不要覆盖现有内容
                applyConversation(conversation)
            }
        }
    }

    // ------------------- 上下文摘要 -------------------

    /**
     * 收起摘要提示条。
     *
     * 每个会话只在摘要刚出现时展示一次；收起后（以及重新进入会话后）
     * 都改由顶栏的「已摘要」图标入口查看。
     */
    fun collapseSummaryBanner() {
        if (_summaryBannerCollapsed.value) return
        _summaryBannerCollapsed.value = true
        activeConversation = activeConversation?.copy(summaryBannerCollapsed = true)
        persistActiveConversation()
    }

    /**
     * 异步触发一次滚动摘要（不阻塞发送流程）。
     *
     * 只有"确实要裁掉一批老消息、且这批里还有没被摘要覆盖的"才会真的调模型，
     * 所以正常短对话不会产生额外请求。
     */
    private fun scheduleContextSummary() {
        if (summaryJob?.isActive == true) return
        summaryJob = viewModelScope.launch {
            runCatching { updateContextSummaryIfNeeded() }
        }
    }

    private suspend fun updateContextSummaryIfNeeded() {
        if (isBusy) return
        if (!contextBudgetEnabled.value) return
        val budget = contextBudget.value

        val visible = _messages.value
            .filter { !it.isError && !it.text.contains(Conversation.ERROR_MARKER) }
        if (visible.isEmpty()) return

        val window = trimToContextBudget(visible, budget.toLong())
        if (window.size >= visible.size) return

        val keepFrom = visible.indexOfFirst { it.id == window.first().id }
        if (keepFrom <= 0) return

        val coveredUpTo = summaryUpToMessageId
        val pending = visible.subList(0, keepFrom)
            .filter { coveredUpTo == null || it.id > coveredUpTo }
        if (pending.size < SUMMARY_MIN_NEW_MESSAGES) return

        val model = activeModel ?: return
        val summary = summarizer.summarize(model, _contextSummary.value, pending)

        // 首次产生摘要时把提示条重新展开，让用户知道发生了什么；
        // 之后（收起或重进会话）就不再打扰
        if (_contextSummary.value.isNullOrBlank()) {
            _summaryBannerCollapsed.value = false
        }
        _contextSummary.value = summary
        summaryUpToMessageId = pending.last().id
        activeConversation = activeConversation?.copy(
            contextSummary = summary,
            summaryUpToMessageId = summaryUpToMessageId
        )
        persistActiveConversation()
    }

    /**
     * 手动把当前对话总结成一段记忆，然后开一个带这段记忆的新对话。
     *
     * 相当于 Cline 的「总结后新建任务」：长对话聊到后期时，
     * 比继续硬撑着更省 token，也比直接丢弃更"记得住"。
     */
    fun summarizeAndStartNewChat() {
        if (isBusy) return
        val visible = _messages.value
            .filter { !it.isError && !it.text.contains(Conversation.ERROR_MARKER) }
        if (visible.isEmpty()) return
        val model = activeModel ?: return

        viewModelScope.launch {
            val summary = runCatching {
                summarizer.summarize(model, _contextSummary.value, visible)
            }.getOrNull() ?: return@launch

            persistActiveConversation()
            resetConversationState()
            // 新对话从这段摘要起步
            _contextSummary.value = summary
            summaryUpToMessageId = null
        }
    }

    /** 供历史列表页主动刷新（例如从其他页面返回时） */
    fun refreshConversations() {
        viewModelScope.launch { conversationRepository.refresh() }
    }

    /**
     * 打开一条历史对话：恢复其消息列表，之后可以直接继续发送消息。
     */
    fun openConversation(conversationId: String) {
        if (isBusy) return
        viewModelScope.launch {
            val conversation = conversationRepository.load(conversationId) ?: return@launch
            applyConversation(conversation)
            persistenceMutex.withLock {
                settingsRepository.setActiveConversationId(conversation.id)
            }
            // 模型由 applyConversation 恢复成"这条会话自己的模型"，
            // 不再去改设置页的默认模型：默认模型只负责新对话的初始选择
        }
    }

    /**
     * 重命名一条历史对话。
     *
     * 只改标题、不碰 updatedAt：改名不算一次新的对话活动，不应该把它顶到列表最上面。
     * 如果改的是当前对话，内存里的实体也要同步改，
     * 否则下一次 persistActiveConversation 会拿旧标题把磁盘上的新标题盖回去。
     */
    fun renameConversation(conversationId: String, newTitle: String) {
        val title = newTitle.trim()
        if (title.isEmpty()) return

        viewModelScope.launch {
            persistenceMutex.withLock {
                val current = activeConversation
                val target = if (current?.id == conversationId) {
                    val renamed = current.copy(title = title)
                    activeConversation = renamed
                    _conversationTitle.value = title
                    renamed
                } else {
                    conversationRepository.load(conversationId) ?: return@withLock
                }
                conversationRepository.save(target.copy(title = title))
            }
        }
    }

    /** 删除单条历史对话；若删除的正是当前对话，则顺带清空界面 */
    fun deleteConversation(conversationId: String) {
        if (isBusy) return
        viewModelScope.launch {
            persistenceMutex.withLock { conversationRepository.delete(conversationId) }
            if (activeConversation?.id == conversationId) {
                resetConversationState()
            }
        }
    }

    /** 清空全部历史对话 */
    fun deleteAllConversations() {
        if (isBusy) return
        viewModelScope.launch {
            persistenceMutex.withLock { conversationRepository.deleteAll() }
            resetConversationState()
        }
    }

    /**
     * 把当前消息列表保存为一个会话。
     *
     * 只保存「有实际内容」的消息（流式占位气泡不落盘），并在保存前清掉
     * isStreaming 标记，避免重新打开历史对话时一直显示打字机状态。
     */
    private fun persistActiveConversation() {
        // 流式输出期间每几帧都会触发一次保存的话，会把主线程拖垮；只保存稳定状态
        if (_messages.value.any { it.isStreaming || it.isThinkingStreaming }) return
        val snapshot = _messages.value
            .filter {
                it.text.isNotBlank() ||
                    !it.reasoningText.isNullOrBlank() ||
                    it.segments.isNotEmpty() ||
                    // 用户手动停止、但一个 token 都没收到的回答也要落盘：
                    // 否则重新打开历史时，"我停过这条"的记录会凭空消失
                    it.stoppedByUser
            }
            .map { it.copy(isStreaming = false, isThinkingStreaming = false) }
        if (snapshot.isEmpty()) return

        val now = System.currentTimeMillis()
        val previous = activeConversation
        val current = activeModel
        val conversation = Conversation(
            id = previous?.id ?: UUID.randomUUID().toString(),
            title = previous?.title?.takeIf { it.isNotBlank() } ?: deriveTitle(snapshot),
            createdAt = previous?.createdAt ?: now,
            updatedAt = now,
            modelId = current?.id ?: previous?.modelId,
            modelName = current?.name ?: previous?.modelName,
            messages = snapshot,
            contextSummary = _contextSummary.value,
            summaryUpToMessageId = summaryUpToMessageId,
            summaryBannerCollapsed = _summaryBannerCollapsed.value
        )

        activeConversation = conversation
        _activeConversationId.value = conversation.id
        _conversationTitle.value = conversation.title.ifBlank { null }

        viewModelScope.launch {
            persistenceMutex.withLock {
                // 会话正文落盘是纯文件操作；但 activeConversationId 写的是 DataStore，
                // 而 DataStore 每次写入都会让 settings 里所有 Flow 重新发一份数据
                //（模型列表会被反序列化、MCP 列表会被重新解密）。只有 id 真的变了才写
                conversationRepository.save(conversation)
                if (settingsRepository.activeConversationIdFlow.first() != conversation.id) {
                    settingsRepository.setActiveConversationId(conversation.id)
                }
            }
        }
    }

    /** 用一条历史会话填充界面状态 */
    private fun applyConversation(conversation: Conversation) {
        val restoredMessages = ensureUniqueMessageIds(
            conversation.messages.map {
                it.copy(
                    isStreaming = false,
                    isThinkingStreaming = false,
                    // 兼容旧数据：以前错误消息没有 isError 字段，只靠中文前缀识别
                    isError = it.isError || it.text.contains(Conversation.ERROR_MARKER)
                )
            }
        )
        activeConversation = conversation.copy(messages = restoredMessages)
        // 先恢复消息再广播会话 id；列表状态以 id 为 key，打开即停在最新消息
        _messages.value = restoredMessages
        _phase.value = ChatPhase.Idle
        _activeConversationId.value = conversation.id
        _conversationTitle.value = conversation.title.ifBlank { null }
        // 恢复这条会话当初用的模型。这里不校验模型是否还存在：
        // 冷启动时模型列表可能还没加载完，校验会把"指定了模型"的会话误降级成默认模型；
        // 真正的兜底在 modelState 里——找不到这个 id 就自动落到默认模型。
        _conversationModelId.value = conversation.modelId
        // 恢复摘要与用量：摘要会被拼到请求最前面
        _contextSummary.value = conversation.contextSummary
        summaryUpToMessageId = conversation.summaryUpToMessageId
        // 原则上每个会话只在摘要刚生成时提示一次：
        // 重新进入时，只要已经有摘要，就直接用顶栏图标代表，不再弹提示条
        _summaryBannerCollapsed.value = conversation.summaryBannerCollapsed ||
            !conversation.contextSummary.isNullOrBlank()
        lastMessageId = maxOf(lastMessageId, restoredMessages.maxOfOrNull { it.id } ?: 0L)
        _inputText.value = ""
        discardDraftAttachments(deleteFiles = true)
        cancelEditing()
        // 打开一条长会话时，如果裁剪已经会丢掉一批老消息，就顺手归纳一次
        scheduleContextSummary()
    }

    /** 清空界面状态并解除与当前会话的绑定（不删除已保存的历史文件） */
    private fun resetConversationState() {
        activeConversation = null
        _activeConversationId.value = null
        _conversationTitle.value = null
        // 新对话从默认模型开始
        _conversationModelId.value = null
        _phase.value = ChatPhase.Idle
        _messages.value = emptyList()
        _contextSummary.value = null
        _summaryBannerCollapsed.value = false
        summaryUpToMessageId = null
        cancelEditing()
        _inputText.value = ""
        discardDraftAttachments(deleteFiles = true)
        viewModelScope.launch {
            persistenceMutex.withLock { settingsRepository.setActiveConversationId(null) }
        }
    }

    /** 生成历史列表标题：取第一条用户消息的第一行 */
    private fun deriveTitle(messages: List<Message>): String {
        val firstUser = messages.firstOrNull { it.sender == Sender.USER && !it.isError }
            ?: messages.firstOrNull { !it.isError }
            ?: messages.first()
        val firstLine = firstUser.text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: firstUser.attachments.firstOrNull()?.fileName
            ?: ""
        val compact = firstLine.replace(WHITESPACE_REGEX, " ").trim()
        return if (compact.length > TITLE_MAX_LENGTH) {
            compact.take(TITLE_MAX_LENGTH).trimEnd() + "…"
        } else {
            compact
        }
    }

    /** 单调递增的消息 id，避免同一毫秒内创建的多个消息 id 冲突 */
    private fun nextMessageId(): Long {
        val now = System.currentTimeMillis()
        lastMessageId = if (now > lastMessageId) now else lastMessageId + 1
        return lastMessageId
    }

    /** 旧数据里可能存在重复 id，打开会话时补齐，避免 LazyColumn 的 key 冲突 */
    private fun ensureUniqueMessageIds(messages: List<Message>): List<Message> {
        val seen = HashSet<Long>(messages.size)
        var fallback = messages.maxOfOrNull { it.id } ?: 0L
        return messages.map { message ->
            if (seen.add(message.id)) {
                message
            } else {
                var candidate = fallback + 1
                while (!seen.add(candidate)) candidate++
                fallback = candidate
                message.copy(id = candidate)
            }
        }
    }

    // ------------------- 模型配置逻辑 -------------------

    fun addOrUpdateModel(model: LlmModel) {
        viewModelScope.launch {
            settingsRepository.addOrUpdateModel(model)
            if (activeModel == null || activeModel?.id == model.id) {
                settingsRepository.setCurrentModel(model.id)
            }
        }
    }

    fun deleteModel(model: LlmModel) {
        // 删掉的正好是当前会话指定的模型：会话回到"跟随默认模型"
        if (_conversationModelId.value == model.id) {
            _conversationModelId.value = null
        }
        viewModelScope.launch { settingsRepository.deleteModel(model) }
    }

    /**
     * 设置页里的「默认模型」：只决定新对话（以及没有单独指定模型的会话）用哪个。
     * 不再顺手清空当前对话——切换默认模型不应该把正在聊的内容丢掉。
     */
    fun setCurrentModel(modelId: String) {
        viewModelScope.launch {
            settingsRepository.setCurrentModel(modelId)
            // 当前会话如果跟着默认模型走，它的能力和参数都变了，临时开关回到新模型的默认值
            if (_conversationModelId.value == null) {
                resetChatToggles()
            }
        }
    }

    /**
     * 给当前会话单独指定模型。
     *
     * 只影响这条对话，不改变设置页的默认模型；空会话（还没有任何消息）
     * 只记在内存里，等第一条消息落盘时一起写进会话实体。
     */
    fun selectConversationModel(model: LlmModel) {
        if (isBusy) return
        if (_conversationModelId.value == model.id) return

        _conversationModelId.value = model.id
        // 新模型的能力不同（思考 / MCP / 强度档位），临时开关回到它的默认配置
        resetChatToggles()
        // 同步已有会话实体，避免下一次落盘用旧模型把它盖回去
        activeConversation = activeConversation?.copy(
            modelId = model.id,
            modelName = model.name
        )
        persistActiveConversation()
    }

    /** 把聊天页的临时开关恢复为模型的保存配置 */
    private fun resetChatToggles() {
        _thinkingEnabled.value = true
        _mcpEnabled.value = true
        _reasoningEffort.value = null
    }

    // ------------------- MCP 服务器配置逻辑 -------------------

    fun addOrUpdateMcpServer(server: McpServer) {
        apiService.invalidateMcpCache(server.id)
        viewModelScope.launch {
            settingsRepository.addOrUpdateMcpServer(server)
        }
    }

    fun deleteMcpServer(server: McpServer) {
        apiService.invalidateMcpCache(server.id)
        viewModelScope.launch {
            settingsRepository.deleteMcpServer(server)
        }
    }

    /** 配置页：测试一个 MCP 服务器是否连通 */
    suspend fun testMcpServer(server: com.hoeteam.opendroidchat.data.McpServer) =
        apiService.probeMcpServer(server)

    /** 配置页：测试一个模型配置的 API 是否连通 */
    suspend fun testModelConnection(model: com.hoeteam.opendroidchat.data.LlmModel) =
        apiService.testConnection(model)

    fun setMcpServerEnabled(serverId: String, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setMcpServerEnabled(serverId, enabled)
        }
    }

    private companion object {
        /** 历史列表标题的最大长度 */
        const val TITLE_MAX_LENGTH = 40
        val WHITESPACE_REGEX = Regex("\\s+")
    }
}

class ChatViewModelFactory(private val context: Context) : androidx.lifecycle.ViewModelProvider.Factory {
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
            val settingsRepository = SettingsRepository.get(context)
            val conversationRepository = ConversationRepository(context)
            val apiService = LlmApiService()
            val ttsController = runCatching { TtsController(context.applicationContext) }.getOrNull()
            val sttController = runCatching { SttController(context.applicationContext) }.getOrNull()
            @Suppress("UNCHECKED_CAST")
            return ChatViewModel(
                apiService,
                settingsRepository,
                conversationRepository,
                ttsController,
                sttController
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
