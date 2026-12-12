/*
OpenDroidChat — Chat message item
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.McpSegment
import com.hoeteam.opendroidchat.data.Message
import com.hoeteam.opendroidchat.data.attachments
import com.hoeteam.opendroidchat.data.Sender
import com.hoeteam.opendroidchat.ui.components.MarkdownText
import kotlinx.coroutines.delay

/**
 * 一条消息的表现层。
 *
 * 这是本次重构里最大的取向变化：
 * - 用户消息仍然是右侧气泡（它需要"我"的身份）；
 * - 助手回答不再套气泡，直接铺在页面底色上，只有正文左边缘的一条基线。
 *   长回答、代码块、表格因此能拿到整屏宽度，不再被"左右各 60dp"的留白挤窄；
 * - 操作按钮默认只出现在最近一条消息下面，点一下消息体可以随时展开，
 *   避免每条历史消息都挂着一排按钮。
 */
@Composable
internal fun ChatMessageItem(
    message: Message,
    isLatestInRole: Boolean,
    isEditing: Boolean,
    editingText: String,
    onEditTextChange: (String) -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onEdit: () -> Unit,
    onRegenerate: () -> Unit,
    onCopy: () -> Unit,
    onPreviewAttachment: (com.hoeteam.opendroidchat.data.SelectedFile) -> Unit,
    actionsRevealed: Boolean,
    onToggleActions: () -> Unit,
    isGenerating: Boolean,
    /** 这条消息是否正在被朗读 */
    isSpeaking: Boolean = false,
    onToggleSpeak: () -> Unit = {},
    /** 文本朗读功能是否启用；关闭后长按菜单和操作栏都不出现朗读 */
    ttsEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val isUser = message.sender == Sender.USER
    val showActions = !isEditing &&
        !message.isStreaming &&
        !isGenerating &&
        (isLatestInRole || actionsRevealed)

    // 长按弹出的菜单（复制 / 选择文本 / 重新生成）
    var menuOpen by remember { mutableStateOf(false) }
    // 长按点在本条消息内的坐标：菜单就从这个位置长出来
    var pressOffset by remember { mutableStateOf(IntOffset.Zero) }
    // 选择文本模式：打开后正文包一层 SelectionContainer，可以拖动选中
    var selectionMode by remember(message.id) { mutableStateOf(false) }
    val gestureEnabled = !isEditing && !message.isStreaming

    // 选择模式下不再拦截手势，把拖动交给 SelectionContainer
    val messageGestures = if (selectionMode) {
        Modifier
    } else {
        Modifier.pointerInput(message.id, gestureEnabled) {
            if (!gestureEnabled) return@pointerInput
            detectTapGestures(
                onTap = { onToggleActions() },
                onLongPress = { offset ->
                    pressOffset = IntOffset(offset.x.toInt(), offset.y.toInt())
                    menuOpen = true
                }
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(messageGestures)
            ) {
                when {
                    message.isError -> ErrorMessageBlock(message)
                    isUser -> UserMessageBlock(
                        message = message,
                        isEditing = isEditing,
                        editingText = editingText,
                        onEditTextChange = onEditTextChange,
                        onSaveEdit = onSaveEdit,
                        onCancelEdit = onCancelEdit,
                        onPreviewAttachment = onPreviewAttachment,
                        selectionMode = selectionMode
                    )

                    else -> AssistantMessageBlock(message, selectionMode = selectionMode)
                }
            }

            // 用一个零尺寸的锚点盒子，把菜单摆到长按的位置上
            Box(
                modifier = Modifier.offset {
                    IntOffset(pressOffset.x, pressOffset.y)
                }
            ) {
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_copy)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onCopy()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.message_menu_select_text)) },
                        leadingIcon = { Icon(Icons.Filled.TextFields, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            selectionMode = true
                        }
                    )
                    // 朗读只对助手回答有意义：用户消息不给这个入口；功能关闭时也不出现
                    if (!isUser && ttsEnabled) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (isSpeaking) R.string.tts_stop else R.string.tts_speak
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isSpeaking) {
                                        Icons.Filled.Stop
                                    } else {
                                        Icons.AutoMirrored.Filled.VolumeUp
                                    },
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onToggleSpeak()
                            }
                        )
                    }
                    if (!isUser) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.message_regenerate)) },
                            leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onRegenerate()
                            }
                        )
                    }
                }
            }
        }

        if (selectionMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.message_select_mode_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { selectionMode = false }) {
                    Text(
                        text = stringResource(R.string.message_select_mode_done),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 用户手动停止的回答：在正文下面留一行灰色说明，
        // 让"这条为什么没写完"在滚动历史时也能一眼看出来
        if (!isUser && message.stoppedByUser) {
            StoppedNotice(modifier = Modifier.padding(top = 8.dp))
        }

        if (showActions) {
            Spacer(Modifier.height(2.dp))
            MessageActions(
                isUser = isUser,
                isError = message.isError,
                onCopy = onCopy,
                onEdit = onEdit,
                onRegenerate = onRegenerate,
                isSpeaking = isSpeaking,
                onToggleSpeak = onToggleSpeak,
                ttsEnabled = ttsEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            )
        }
    }
}

/**
 * 「您已让此条消息停止回答」。
 *
 * 用灰阶 + 小号字：它是一条状态记录，不该抢回答本身的注意力。
 */
@Composable
private fun StoppedNotice(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.message_stopped_notice),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}

@Composable
private fun MessageActions(
    isUser: Boolean,
    isError: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onRegenerate: () -> Unit,
    isSpeaking: Boolean,
    onToggleSpeak: () -> Unit,
    ttsEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    // 用户消息的按钮跟着气泡靠右，助手消息靠左，和正文的视觉基线保持一致
    Row(
        modifier = modifier,
        horizontalArrangement = if (isUser) {
            Arrangement.spacedBy(2.dp, Alignment.End)
        } else {
            Arrangement.spacedBy(2.dp, Alignment.Start)
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuietAction(
            icon = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
            label = stringResource(
                if (copied) R.string.chat_copied else R.string.chat_copy
            ),
            onClick = {
                onCopy()
                copied = true
            },
            tint = if (copied) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )

        // 朗读：和长按菜单里的那项是同一个动作；用户消息或功能关闭时都不提供
        if (!isUser && ttsEnabled) {
            QuietAction(
                icon = if (isSpeaking) {
                    Icons.Filled.Stop
                } else {
                    Icons.AutoMirrored.Filled.VolumeUp
                },
                label = stringResource(if (isSpeaking) R.string.tts_stop else R.string.tts_speak),
                onClick = onToggleSpeak,
                tint = if (isSpeaking) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }

        if (isError) {
            QuietAction(
                icon = Icons.Filled.Refresh,
                label = stringResource(R.string.chat_retry),
                onClick = onRegenerate
            )
        } else if (isUser) {
            QuietAction(
                icon = Icons.Filled.Edit,
                label = stringResource(R.string.message_edit),
                onClick = onEdit
            )
        } else {
            QuietAction(
                icon = Icons.Filled.Refresh,
                label = stringResource(R.string.message_regenerate),
                onClick = onRegenerate
            )
        }
    }
}

@Composable
private fun UserMessageBlock(
    message: Message,
    isEditing: Boolean,
    editingText: String,
    onEditTextChange: (String) -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onPreviewAttachment: (com.hoeteam.opendroidchat.data.SelectedFile) -> Unit,
    selectionMode: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            shape = ChatTokens.userBubbleShape,
            color = if (isEditing) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.primaryContainer
            },
            modifier = Modifier.widthIn(max = ChatTokens.userBubbleMaxWidth)
        ) {
            if (isEditing) {
                // 进入编辑态后直接把焦点交给编辑框：底部的输入栏已经隐藏，
                // 用户不需要再点一下才能开始打字（否则键盘会先收起来，很打断）
                val editFocusRequester = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    runCatching { editFocusRequester.requestFocus() }
                }

                Column(modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
                    BasicTextField(
                        value = editingText,
                        onValueChange = onEditTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .focusRequester(editFocusRequester),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 24.sp
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        maxLines = 8
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onCancelEdit,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Text(
                                text = stringResource(R.string.message_edit_cancel),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        TextButton(
                            onClick = onSaveEdit,
                            enabled = editingText.isNotBlank(),
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Text(
                                text = stringResource(R.string.message_edit_save),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                    if (message.text.isNotBlank()) {
                        val body: @Composable () -> Unit = {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        if (selectionMode) SelectionContainer { body() } else body()
                    }
                    val files = message.attachments
                    if (files.isNotEmpty()) {
                        if (message.text.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                        }
                        // 多个附件用 FlowRow 自动换行：窄屏也不会把气泡撑出屏幕
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            files.forEach { file ->
                                MessageAttachmentChip(
                                    file = file,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    onClick = if (file.isImage) {
                                        { onPreviewAttachment(file) }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantMessageBlock(message: Message, selectionMode: Boolean = false) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (selectionMode) {
            SelectionContainer { AssistantMessageContent(message) }
            return@Column
        }
        AssistantMessageContent(message)
    }
}

@Composable
private fun AssistantMessageContent(message: Message) {
    Column(modifier = Modifier.fillMaxWidth()) {
        message.segments.forEach { segment ->
            when (segment) {
                is McpSegment.Thinking -> {
                    if (segment.text.isNotBlank()) {
                        ThinkingBlock(reasoning = segment.text, isStreaming = false)
                        Spacer(Modifier.height(12.dp))
                    }
                }

                is McpSegment.Text -> {
                    if (segment.text.isNotBlank()) {
                        MarkdownText(
                            markdown = segment.text,
                            textColor = MaterialTheme.colorScheme.onSurface,
                            retainState = true
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }

                is McpSegment.Calls -> {
                    if (segment.calls.isNotEmpty()) {
                        ToolCallsBlock(calls = segment.calls)
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }

        // 仍在进行的思考内容
        if (!message.reasoningText.isNullOrBlank()) {
            ThinkingBlock(
                reasoning = message.reasoningText,
                isStreaming = message.isThinkingStreaming
            )
            Spacer(Modifier.height(12.dp))
        }

        if (message.text.isNotBlank()) {
            MarkdownText(
                markdown = message.text,
                modifier = Modifier.fillMaxWidth(),
                textColor = MaterialTheme.colorScheme.onSurface,
                retainState = true
            )
        }

        when {
            // 还没收到任何内容：告诉用户"在等"，而不是留一个空气泡
            message.isStreaming &&
                message.text.isBlank() &&
                message.reasoningText.isNullOrBlank() &&
                message.segments.isEmpty() -> {
                WaitingIndicator(modifier = Modifier.padding(vertical = 2.dp))
            }

            // 正文还在增长：末尾留一个安静的三点，不打断阅读
            message.isStreaming && message.text.isNotBlank() -> {
                StreamingTail()
            }
        }
    }
}

@Composable
private fun ErrorMessageBlock(message: Message) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
