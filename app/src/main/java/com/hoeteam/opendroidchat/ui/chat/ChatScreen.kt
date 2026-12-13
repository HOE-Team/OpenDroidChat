/*
OpenDroidChat — Chat screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.compose.runtime.collectAsState
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.LlmModel
import com.hoeteam.opendroidchat.data.McpSegment
import com.hoeteam.opendroidchat.data.Message
import com.hoeteam.opendroidchat.data.SelectedFile
import com.hoeteam.opendroidchat.data.DEFAULT_MAX_UPLOAD_BYTES
import com.hoeteam.opendroidchat.data.createCameraTarget
import com.hoeteam.opendroidchat.data.normalizeImageFile
import com.hoeteam.opendroidchat.data.selectFileFromUri
import com.hoeteam.opendroidchat.data.supportedTextMimeTypes
import com.hoeteam.opendroidchat.data.supportsImageInput
import com.hoeteam.opendroidchat.data.supportsThinking
import com.hoeteam.opendroidchat.ui.components.EmptyConfigScreen
import com.hoeteam.opendroidchat.ui.theme.LocalOledDark
import com.hoeteam.opendroidchat.viewmodel.ChatEvent
import com.hoeteam.opendroidchat.viewmodel.ChatPhase
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.viewmodel.ModelState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 聊天页入口。
 *
 * 这一版把页面拆成了「顶栏 / 消息流 / 输入区」三段式，
 * 并把状态判断收敛到最外层：模型没配好就引导去配置，
 * 配置好了才进入真正的聊天工作区。错误仍然走 Snackbar，
 * 但错误气泡本身也能直接重试，不用先等提示条出现。
 */
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenDrawer: () -> Unit,
    onNavigateToModelSettings: () -> Unit,
    keyboardVisible: Boolean
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val modelState by viewModel.modelState.collectAsState()

    ChatErrorEffects(viewModel = viewModel, snackbarHostState = snackbarHostState)

    when (val state = modelState) {
        ModelState.Loading -> ChatLoadingState()
        ModelState.Missing -> EmptyConfigScreen(onNavigateToModelSettings = onNavigateToModelSettings)
        is ModelState.Ready -> ChatWorkspace(
            viewModel = viewModel,
            model = state.model,
            snackbarHostState = snackbarHostState,
            onOpenDrawer = onOpenDrawer,
            onNavigateToModelSettings = onNavigateToModelSettings,
            keyboardVisible = keyboardVisible
        )
    }
}

@Composable
private fun ChatErrorEffects(
    viewModel: ChatViewModel,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ChatEvent.SttUnavailable -> {
                    snackbarHostState.showSnackbar(
                        message = context.getString(R.string.stt_unavailable),
                        withDismissAction = false,
                        duration = SnackbarDuration.Short
                    )
                }

                is ChatEvent.TtsUnavailable -> {
                    // TTS 是加分项：失败只提示一次，不打断任何聊天行为
                    snackbarHostState.showSnackbar(
                        message = context.getString(R.string.tts_unavailable),
                        withDismissAction = false,
                        duration = SnackbarDuration.Short
                    )
                }

                is ChatEvent.Error -> {
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = if (event.canRetry) {
                            context.getString(R.string.chat_retry)
                        } else {
                            null
                        },
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.retryLastRequest()
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatLoadingState() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.5.dp,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun ChatWorkspace(
    viewModel: ChatViewModel,
    model: LlmModel,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit,
    onNavigateToModelSettings: () -> Unit,
    keyboardVisible: Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val messages by viewModel.messages.collectAsState()
    val phase by viewModel.phase.collectAsState()
    val conversationTitle by viewModel.conversationTitle.collectAsState()
    val activeConversationId by viewModel.activeConversationId.collectAsState()
    val draft by viewModel.inputText.collectAsState()
    val attachments by viewModel.attachments.collectAsState()
    val unlimitedUpload by viewModel.unlimitedUpload.collectAsState()
    val scrollFlingSpeed by viewModel.scrollFlingSpeed.collectAsState()
    val thinkingEnabled by viewModel.thinkingEnabled.collectAsState()
    val reasoningEffort by viewModel.reasoningEffort.collectAsState()
    val effortOptions by viewModel.reasoningEffortOptions.collectAsState()
    val mcpEnabled by viewModel.mcpEnabled.collectAsState()
    val mcpServers by viewModel.mcpServers.collectAsState()
    val allModels by viewModel.allModels.collectAsState()
    val contextSummary by viewModel.contextSummary.collectAsState()
    val speakingMessageId by viewModel.ttsSpeakingMessageId.collectAsState()
    val voiceListening by viewModel.voiceListening.collectAsState()
    val ttsEnabled by viewModel.ttsEnabled.collectAsState()
    val sttEnabled by viewModel.sttEnabled.collectAsState()
    val attachmentsEnabled by viewModel.attachmentsEnabled.collectAsState()

    // 功能被关掉时，正在进行的朗读/语音输入要立刻停下，而不是让它继续跑
    LaunchedEffect(ttsEnabled) {
        if (!ttsEnabled) viewModel.stopSpeaking()
    }
    LaunchedEffect(sttEnabled) {
        if (!sttEnabled) viewModel.stopVoiceInput()
    }

    // 语音输入需要录音权限：首次点击时申请，拒绝后仍可通过系统设置授予
    val recordPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startVoiceInput()
    }
    // 离开聊天页时把识别会话收掉，避免后台继续占用麦克风
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { viewModel.stopVoiceInput() }
    }

    val hasRecordPermission = androidx.core.content.ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.RECORD_AUDIO
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val summaryBannerCollapsed by viewModel.summaryBannerCollapsed.collectAsState()
    var showSummaryDialog by remember { mutableStateOf(false) }
    val editingMessageId by viewModel.editingMessageId.collectAsState()
    val editingText by viewModel.editingText.collectAsState()

    val isGenerating = phase != ChatPhase.Idle
    val mcpAvailable = remember(mcpServers) { mcpServers.any { it.enabled } }
    val enabledMcpCount = remember(mcpServers) { mcpServers.count { it.enabled } }

    var optionsExpanded by rememberSaveable { mutableStateOf(false) }
    var focusRequest by remember { mutableStateOf(0) }
    // 正在全屏预览的图片；null 表示没有打开预览
    var previewFile by remember { mutableStateOf<SelectedFile?>(null) }

    // 进入"编辑已发送消息"时收起生成选项面板：
    // 输入区整块会隐藏，面板如果还开着，退出编辑后会莫名重新弹出来
    LaunchedEffect(editingMessageId) {
        if (editingMessageId != null) optionsExpanded = false
    }

    val listState = rememberSaveable(
        activeConversationId,
        saver = LazyListState.Saver
    ) {
        LazyListState()
    }

    // 每次请求开始时只定位一次：发送 / 重试 / 重新生成 / 编辑后重发
    LaunchedEffect(viewModel, listState) {
        viewModel.scrollToLatest.collect {
            runCatching { listState.animateScrollToItem(0) }
        }
    }

    // 用户翻到历史位置时，右下角给一个回到底部的入口。
    //
    // 判定必须用"离底距离"而不是"索引 > 1"：
    // 一条长回答就能占好几屏，在同一item内部滑动时索引一直是 0/1，
    // 只看索引会导致明明离底部很远、按钮却不出现。
    //
    // remember 必须以 listState 为 key —— 切换会话会创建新的 LazyListState，
    // 不重新派生的话这个状态会一直读旧实例，表现为"按钮要么永不出现、要么永不收起"。
    val bottomThresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
    val scrolledAway by remember(listState, bottomThresholdPx) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > bottomThresholdPx
        }
    }

    // 回到底部：动画可能被流式内容增长或手指触摸打断，
    // 落到半路就用瞬时滚动补齐，避免按钮一直挂着不收回
    val jumpToLatest: () -> Unit = {
        scope.launch {
            runCatching { listState.animateScrollToItem(0) }
            if (listState.firstVisibleItemIndex != 0 ||
                listState.firstVisibleItemScrollOffset != 0
            ) {
                runCatching { listState.scrollToItem(0) }
            }
        }
    }

    val allowImages = model.supportsImageInput

    /**
     * 一次选中的多个 Uri 统一转换：能读的追加成附件，读不了的单独提示，
     * 部分失败时不影响已经成功的那些。
     */
    fun handlePickedFiles(uris: List<android.net.Uri>?, allowImages: Boolean) {
        if (uris.isNullOrEmpty()) return
        // 危险区域里可以关掉单文件上限；默认仍是 10MB
        val maxBytes = if (unlimitedUpload) Long.MAX_VALUE else DEFAULT_MAX_UPLOAD_BYTES
        scope.launch {
            val files = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        selectFileFromUri(
                            context = context,
                            uri = uri,
                            allowImages = allowImages,
                            maxBytes = maxBytes
                        )
                    }.getOrNull()
                }
            }
            when {
                files.isEmpty() -> snackbarHostState.showSnackbar(
                    context.getString(R.string.chat_file_read_error)
                )

                files.size < uris.size -> {
                    viewModel.addAttachments(files)
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.chat_attachments_partial)
                    )
                }

                else -> viewModel.addAttachments(files)
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        handlePickedFiles(uris, allowImages = false)
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGE_ATTACHMENTS)
    ) { uris ->
        handlePickedFiles(uris, allowImages = true)
    }

    val photoPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    fun hasPhotoPermission(): Boolean = when {
        Build.VERSION.SDK_INT >= 34 -> {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        }

        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
        }

        else -> {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    // 相机拍摄：先准备好目标文件与它的 FileProvider Uri，再交给系统相机写盘
    var pendingCapturePath by remember { mutableStateOf<String?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val path = pendingCapturePath
        pendingCapturePath = null
        if (path.isNullOrBlank()) return@rememberLauncherForActivityResult

        val captured = File(path)
        if (!success) {
            // 用户取消：把预创建的空文件删掉，别在附件目录里留垃圾
            runCatching { captured.delete() }
            return@rememberLauncherForActivityResult
        }

        scope.launch {
            val ready = withContext(Dispatchers.IO) {
                runCatching { normalizeImageFile(captured) }.getOrNull()
            }
            if (ready == null || !ready.exists() || ready.length() == 0L) {
                runCatching { captured.delete() }
                snackbarHostState.showSnackbar(context.getString(R.string.chat_camera_failed))
                return@launch
            }
            // 和相册选图走同一个入口：生成 SelectedFile 后追加到附件列表
            viewModel.addAttachments(
                listOf(
                    SelectedFile(
                        uri = Uri.fromFile(ready).toString(),
                        fileName = ready.name,
                        isCodeFile = false,
                        content = "",
                        isImage = true,
                        mimeType = "image/jpeg",
                        localPath = ready.absolutePath
                    )
                )
            )
        }
    }

    val launchCamera: () -> Unit = {
        runCatching {
            val target = createCameraTarget(context)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                target
            )
            pendingCapturePath = target.absolutePath
            cameraLauncher.launch(uri)
        }.onFailure {
            pendingCapturePath = null
            scope.launch {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.chat_camera_unavailable)
                )
            }
        }
    }

    val photoPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        if (hasPhotoPermission()) {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.chat_photo_permission_required)
                )
            }
        }
    }

    val launchPhotoPicker: () -> Unit = {
        if (hasPhotoPermission()) {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } else {
            photoPermissionLauncher.launch(photoPermission)
        }
    }

    val headerTitle = conversationTitle?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.chat_new_chat_title)

    // 只有生成中才显示状态文案；空闲时副标题位置留给"当前模型 ▾"
    val statusText = when (phase) {
        ChatPhase.CheckingMcp -> stringResource(R.string.chat_status_checking_mcp)
        ChatPhase.Preparing -> stringResource(R.string.chat_status_preparing)
        ChatPhase.Thinking -> stringResource(R.string.message_thinking_in_progress)
        ChatPhase.Streaming -> stringResource(R.string.chat_status_streaming)
        ChatPhase.Tooling -> stringResource(R.string.chat_status_tooling)
        ChatPhase.Idle -> null
    }

    // 键盘让位只在这一个地方发生。
    // Activity 声明了 adjustResize（系统不再平移整窗），Scaffold 也在根部消费掉了
    // 底部 inset，所以这里的 imePadding 就是唯一一次让位：输入栏的下沿
    // 正好落在键盘上沿，不多不少。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(chatBackgroundBrush())
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val hasSummary = !contextSummary.isNullOrBlank()
            ChatHeader(
                title = headerTitle,
                statusText = statusText,
                modelName = model.name,
                models = allModels,
                activeModelId = model.id,
                modelSwitchEnabled = !isGenerating,
                onSelectModel = viewModel::selectConversationModel,
                onOpenDrawer = onOpenDrawer,
                onNewConversation = viewModel::clearChat,
                newConversationEnabled = !isGenerating,
                scrolled = scrolledAway,
                // 提示条收起后，改由顶栏（新对话按钮左侧）的图标代表这段摘要
                summaryEntryVisible = hasSummary && summaryBannerCollapsed,
                onOpenSummary = { showSummaryDialog = true }
            )

            // 每个会话只在摘要首次出现时展示一次提示条
            if (hasSummary && !summaryBannerCollapsed) {
                SummaryBanner(
                    onClick = { showSummaryDialog = true },
                    onCollapse = viewModel::collapseSummaryBanner,
                    modifier = Modifier.padding(
                        start = ChatTokens.chromeInset,
                        end = ChatTokens.chromeInset,
                        bottom = 4.dp
                    )
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                if (messages.isEmpty()) {
                    ChatEmptyState(
                        onSuggestion = { suggestion ->
                            viewModel.updateInputText(suggestion)
                            focusRequest += 1
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ChatMessageList(
                        messages = messages,
                        listState = listState,
                        isGenerating = isGenerating,
                        editingMessageId = editingMessageId,
                        editingText = editingText,
                        onEditTextChange = viewModel::updateEditingText,
                        onSaveEdit = viewModel::saveEditedMessage,
                        onCancelEdit = viewModel::cancelEditing,
                        onEdit = viewModel::startEditing,
                        onRegenerate = viewModel::regenerateMessage,
                        onCopy = { message ->
                            if (com.hoeteam.opendroidchat.data.BlackMode.clipboardBlocked) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = context.getString(R.string.black_clipboard_blocked),
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            } else {
                                copyMessage(context, message)
                            }
                        },
                        onPreviewAttachment = { previewFile = it },
                        speakingMessageId = speakingMessageId,
                        onToggleSpeak = { messageId ->
                            if (speakingMessageId == messageId) {
                                viewModel.stopSpeaking()
                            } else {
                                viewModel.speakMessage(messageId)
                            }
                        },
                        ttsEnabled = ttsEnabled,
                        maxFlingDpPerSecond = scrollFlingSpeed,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // 回到底部：只在真正翻走了才出现，避免常驻遮挡内容
                JumpToLatestOverlay(
                    visible = scrolledAway && messages.isNotEmpty(),
                    onClick = jumpToLatest,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 12.dp)
                )

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            // 正在编辑一条已发出的消息时，整个输入区（选项面板 + 输入栏）让位。
            // 否则屏幕上会同时出现两个输入框：消息里的编辑框和底部草稿框，
            // 用户根本分不清该在哪里改、按哪个发送。
            AnimatedVisibility(
                visible = editingMessageId == null,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AnimatedVisibility(
                        visible = optionsExpanded,
                        enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                        exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = ChatTokens.chromeInset,
                                    end = ChatTokens.chromeInset,
                                    bottom = 8.dp
                                )
                        ) {
                            GenerationOptionsPanel(
                                thinkingSupported = model.supportsThinking,
                                thinkingEnabled = thinkingEnabled,
                                onThinkingChange = viewModel::setThinkingEnabled,
                                effort = reasoningEffort,
                                effortOptions = effortOptions,
                                onEffortChange = viewModel::setReasoningEffort,
                                mcpAvailable = mcpAvailable,
                                mcpEnabled = mcpEnabled,
                                onMcpChange = viewModel::setMcpEnabled,
                                mcpServerCount = enabledMcpCount,
                                onClose = { optionsExpanded = false }
                            )
                        }
                    }

                    ChatComposer(
                        draft = draft,
                        onDraftChange = viewModel::updateInputText,
                        onSend = {
                            optionsExpanded = false
                            // 发出后立刻收起键盘：接下来是等回答/读回答的时间，
                            // 输入栏贴着键盘反而挡住内容；再想说话点一下输入框即可
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            viewModel.sendMessage()
                        },
                        onStop = viewModel::stopGenerating,
                        isBusy = isGenerating,
                        attachments = attachments,
                        imagePickEnabled = allowImages,
                        isListening = voiceListening,
                        showMic = sttEnabled,
                        showAttachments = attachmentsEnabled,
                        onMicClick = {
                            if (voiceListening) {
                                viewModel.stopVoiceInput()
                            } else if (hasRecordPermission) {
                                viewModel.startVoiceInput()
                            } else {
                                recordPermissionLauncher.launch(
                                    android.Manifest.permission.RECORD_AUDIO
                                )
                            }
                        },
                        onAddFile = { filePickerLauncher.launch(supportedTextMimeTypes()) },
                        onAddImage = launchPhotoPicker,
                        onTakePhoto = launchCamera,
                        onRemoveAttachment = viewModel::removeAttachment,
                        onPreviewAttachment = { previewFile = it },
                        optionsExpanded = optionsExpanded,
                        onToggleOptions = { optionsExpanded = !optionsExpanded },
                        optionsDirty = (model.supportsThinking && !thinkingEnabled) ||
                            (mcpAvailable && !mcpEnabled),
                        focusRequest = focusRequest,
                        onFocusRequestHandled = { focusRequest = 0 },
                        keyboardVisible = keyboardVisible
                    )
                }
            }
        }
    }

    // 图片预览挂在页面最外层：打开时覆盖整屏，退出后回到原来的滚动位置
    previewFile?.let { file ->
        ImageViewerDialog(
            file = file,
            onDismiss = { previewFile = null }
        )
    }

    if (showSummaryDialog) {
        val summaryText = contextSummary.orEmpty()
        AlertDialog(
            onDismissRequest = { showSummaryDialog = false },
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = stringResource(R.string.chat_summary_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(text = summaryText, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = { showSummaryDialog = false }) {
                    Text(stringResource(R.string.import_ok), fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

/** 一次最多选择的图片数量（与系统照片选择器的上限保持一致） */
private const val MAX_IMAGE_ATTACHMENTS = 9

/**
 * 摘要提示条：点正文查看摘要，右侧「收起」把它折叠成顶栏图标。
 *
 * 用 Row + 两个独立的可点区域，而不是整体 Surface(onClick)，
 * 否则点"收起"会同时触发"查看摘要"。
 */
@Composable
private fun SummaryBanner(
    onClick: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Summarize,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.chat_summary_banner),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onCollapse, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.chat_summary_collapse),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

/**
 * 页面底色：顶部一层极淡的主色，向下过渡到 surface，让内容区不显得空。
 *
 * OLED 深色模式下直接给纯黑：这一档的意义就是省电 + 纯黑，不能留淡染。
 */
@Composable
private fun chatBackgroundBrush(): Brush {
    val surface = MaterialTheme.colorScheme.surface
    val tint = MaterialTheme.colorScheme.primary
    val oled = LocalOledDark.current
    return remember(surface, tint, oled) {
        if (oled) {
            SolidColor(Color.Black)
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    tint.copy(alpha = 0.06f),
                    surface,
                    surface
                )
            )
        }
    }
}

/**
 * 回到底部的浮层。
 *
 * 单独抽一个 composable 而不是直接写 [AnimatedVisibility]：
 * 该调用点位于 Box / Column 两层作用域内，直接写会命中
 * ColumnScope 的 AnimatedVisibility 重载而无法解析到全局版本。
 */
@Composable
private fun JumpToLatestOverlay(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.85f),
        exit = fadeOut() + scaleOut(targetScale = 0.85f)
    ) {
        JumpToLatestButton(onClick = onClick)
    }
}

@Composable
private fun JumpToLatestButton(onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Filled.ArrowDownward,
                contentDescription = stringResource(R.string.chat_jump_to_latest),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 复制一条消息：正文分段 + 最终回答，顺序拼回纯文本 */
private fun copyMessage(context: Context, message: Message) {
    val text = buildString {
        message.segments.filterIsInstance<McpSegment.Text>().forEach { segment ->
            if (segment.text.isNotBlank()) {
                append(segment.text)
                append("\n\n")
            }
        }
        append(message.text)
    }.trim()

    if (text.isEmpty()) return
    if (com.hoeteam.opendroidchat.data.BlackMode.clipboardBlocked) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("OpenDroidChat", text))
}