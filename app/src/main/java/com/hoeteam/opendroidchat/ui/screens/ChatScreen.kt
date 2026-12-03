/*
OpenDroidChat Chat Screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.LlmModel
import com.hoeteam.opendroidchat.data.createFilePickerIntent
import com.hoeteam.opendroidchat.data.selectFileFromUri
import com.hoeteam.opendroidchat.data.supportsImageInput
import com.hoeteam.opendroidchat.data.supportsThinking
import com.hoeteam.opendroidchat.ui.components.ChatInput
import com.hoeteam.opendroidchat.ui.components.ChatToolChips
import com.hoeteam.opendroidchat.ui.components.EmptyConfigScreen
import com.hoeteam.opendroidchat.ui.components.MessageBubble
import com.hoeteam.opendroidchat.viewmodel.ChatEvent
import com.hoeteam.opendroidchat.viewmodel.ChatPhase
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.viewmodel.ChatViewModelFactory
import com.hoeteam.opendroidchat.viewmodel.ModelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 聊天页。
 *
 * 滚动策略：
 * - 消息列表使用 reverseLayout，index 0 是底部的最新消息，打开会话天然停在最新一条；
 * - **只在一次请求开始时定位一次**（发送、重试、重新生成、编辑后重发），
 *   调用 animateScrollToItem(0) 把刚插入的用户消息/助手占位带到眼前；
 * - 流式输出期间不再调用任何滚动 API：助手消息已经在 index 0，
 *   reverseLayout 会让它随内容增长保持贴底，不会逐 chunk “快进”；
 * - 用户一拖动就会取消定位动画，之后新内容不再改变视口；
 * - 定位只到 index 0，没有 scrollToItem(…, 100000) 这种大偏移，不会撞列表边界。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = viewModel(factory = ChatViewModelFactory(LocalContext.current)),
    onOpenHistoryDrawer: () -> Unit,
    onNavigateToModelSettings: () -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val modelState by viewModel.modelState.collectAsState()
    val conversationTitle by viewModel.conversationTitle.collectAsState()
    val phase by viewModel.phase.collectAsState()
    val isBusy = phase != ChatPhase.Idle

    // 错误通过 Channel 送达；Snackbar 显示多久都不会阻塞请求协程的 finally。
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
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

    when (val state = modelState) {
        ModelState.Loading -> {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }

        ModelState.Missing -> {
            EmptyConfigScreen(onNavigateToModelSettings = onNavigateToModelSettings)
        }

        is ModelState.Ready -> {
            ChatScaffold(
                viewModel = viewModel,
                model = state.model,
                conversationTitle = conversationTitle,
                isBusy = isBusy,
                snackbarHostState = snackbarHostState,
                onOpenHistoryDrawer = onOpenHistoryDrawer
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatScaffold(
    viewModel: ChatViewModel,
    model: LlmModel,
    conversationTitle: String?,
    isBusy: Boolean,
    snackbarHostState: SnackbarHostState,
    onOpenHistoryDrawer: () -> Unit
) {
    // 输入栏作为根 Column 的最后一个子项，永远贴着内容区底部。
    // 键盘让位仍交给系统窗口处理（与 1.5 一致），这里不再额外加 imePadding，
    // 避免系统 resize 和 Compose padding 叠加，把输入栏抬到中间。
    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        ChatTopBar(
            modelName = model.name,
            conversationTitle = conversationTitle,
            isBusy = isBusy,
            onOpenHistoryDrawer = onOpenHistoryDrawer,
            onNewConversation = viewModel::clearChat
        )

        Box(modifier = Modifier.weight(1f)) {
            ChatMessageList(
                viewModel = viewModel,
                isBusy = isBusy,
                modifier = Modifier.fillMaxSize()
            )
            // Snackbar 贴消息区底部，位于输入栏上方，不参与输入栏定位
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        ChatComposerBar(
            viewModel = viewModel,
            model = model,
            isBusy = isBusy,
            snackbarHostState = snackbarHostState
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    modelName: String,
    conversationTitle: String?,
    isBusy: Boolean,
    onOpenHistoryDrawer: () -> Unit,
    onNewConversation: () -> Unit
) {
    TopAppBar(
        windowInsets = WindowInsets(0, 0, 0, 0),
        title = {
            Column {
                Text(
                    text = modelName,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // 当前会话标题，方便确认正在延续哪一段历史
                conversationTitle?.let { title ->
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        actions = {
            IconButton(onClick = onOpenHistoryDrawer) {
                Icon(
                    Icons.Filled.History,
                    contentDescription = stringResource(R.string.chat_history)
                )
            }
            // 请求进行中禁止新建对话，避免把正在流式输出的内容清掉
            IconButton(onClick = onNewConversation, enabled = !isBusy) {
                Icon(
                    Icons.Filled.AddComment,
                    contentDescription = stringResource(R.string.chat_new_conversation)
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    )
}

@Composable
private fun ChatComposerBar(
    viewModel: ChatViewModel,
    model: LlmModel,
    isBusy: Boolean,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inputText by viewModel.inputText.collectAsState()
    val selectedFile by viewModel.selectedFile.collectAsState()
    val thinkingEnabled by viewModel.thinkingEnabled.collectAsState()
    val reasoningEffort by viewModel.reasoningEffort.collectAsState()
    val effortOptions by viewModel.reasoningEffortOptions.collectAsState()
    val mcpEnabled by viewModel.mcpEnabled.collectAsState()
    val mcpServers by viewModel.mcpServers.collectAsState()
    val allowImages = model.supportsImageInput

    val photoPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    fun hasPhotoPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 34) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            val uri = data.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                // 文件入口只接收文本文件；图片必须走下面的照片选择器
                val file = withContext(Dispatchers.IO) {
                    selectFileFromUri(context, uri, allowImages = false)
                }
                if (file != null) {
                    viewModel.setSelectedFile(file)
                } else {
                    snackbarHostState.showSnackbar(context.getString(R.string.chat_file_read_error))
                }
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                selectFileFromUri(context, uri, allowImages = true)
            }
            if (file != null) {
                viewModel.setSelectedFile(file)
            } else {
                snackbarHostState.showSnackbar(context.getString(R.string.chat_file_read_error))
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

    val launchPhotoPicker = {
        if (hasPhotoPermission()) {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } else {
            photoPermissionLauncher.launch(photoPermission)
        }
    }

    // 输入栏始终只有这一份，并且由外层 ChatScaffold 的 Column 固定在底部。
    // 键盘让位交给系统窗口处理，这里不做额外的 IME padding。
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        ChatToolChips(
            thinkingSupported = model.supportsThinking,
            thinkingEnabled = thinkingEnabled,
            onThinkingChange = viewModel::setThinkingEnabled,
            effort = reasoningEffort,
            effortOptions = effortOptions,
            onEffortChange = viewModel::setReasoningEffort,
            mcpAvailable = mcpServers.any { it.enabled },
            mcpEnabled = mcpEnabled,
            onMcpChange = viewModel::setMcpEnabled
        )
        ChatInput(
            text = inputText,
            onTextChange = viewModel::updateInputText,
            onSend = viewModel::sendMessage,
            isBusy = isBusy,
            selectedFile = selectedFile,
            imagePickEnabled = allowImages,
            onAddFile = {
                filePickerLauncher.launch(createFilePickerIntent())
            },
            onAddImage = launchPhotoPicker,
            onRemoveFile = viewModel::clearSelectedFile
        )
    }
}

@Composable
private fun ChatMessageList(
    viewModel: ChatViewModel,
    isBusy: Boolean,
    modifier: Modifier = Modifier
) {
    val messages by viewModel.messages.collectAsState()
    val activeConversationId by viewModel.activeConversationId.collectAsState()
    val editingMessageId by viewModel.editingMessageId.collectAsState()
    val editingText by viewModel.editingText.collectAsState()

    // 每个会话一份独立的列表状态。reverseLayout 下 index 0 是底部最新消息，
    // 新建状态天然停在最新一条；切换会话时 key 变化，自动归位。
    val listState = rememberSaveable(
        activeConversationId,
        saver = LazyListState.Saver
    ) {
        LazyListState()
    }

    // 每次请求开始时只定位一次（发送 / 重试 / 重新生成 / 编辑后重发）：
    // - 用户之前上滑到了历史位置：平滑回到 index 0（reverseLayout 下的最新消息）；
    // - 用户本来就在底部：目标仍是 0，不会产生可见位移，但能确保刚插入的
    //   用户消息和助手占位出现在视口内（LazyList 会按 key 保住旧的首个可见项，
    //   如果不主动定位，新消息可能被插到视口下方）。
    // 动画期间用户一拖动就会取消这次滚动；之后流式内容由反向列表自然锚定。
    LaunchedEffect(viewModel, listState) {
        viewModel.scrollToLatest.collect {
            runCatching { listState.animateScrollToItem(0) }
        }
    }

    Box(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(
                count = messages.size,
                key = { index -> messages[messages.lastIndex - index].id },
                contentType = { index -> messages[messages.lastIndex - index].sender }
            ) { index ->
                val message = messages[messages.lastIndex - index]
                val isEditing = editingMessageId == message.id
                MessageBubble(
                    message = message,
                    isEditing = isEditing,
                    // 只有正在编辑的气泡拿到 editingText；其它气泡参数不变，可以直接跳过重组
                    editingText = if (isEditing) editingText else "",
                    onEditTextChange = viewModel::updateEditingText,
                    onSaveEdit = { viewModel.saveEditedMessage(message.id) },
                    onCancelEdit = viewModel::cancelEditing,
                    onEdit = { viewModel.startEditing(message.id) },
                    onRegenerate = { viewModel.regenerateMessage(message.id) },
                    isGenerating = isBusy
                )
            }
        }

        // 空状态只显示问候语，输入栏始终在底栏。
        if (messages.isEmpty() && !isBusy) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(R.string.chat_empty_greeting),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
