/*
OpenDroidChat — Chat composer
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicNone
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.SelectedFile

/**
 * 输入栏。
 *
 * 设计取舍：
 * - 只有一个容器：附件、输入区、工具栏都在同一张卡片里，视觉上是一件事；
 * - 发送按钮在生成时变成「停止」，用户随时能中断一条跑偏的回答；
 * - 思考 / MCP 这类低频开关收进右侧的调节按钮，不再常驻占一行高度，
 *   但开启时按钮上会亮一个圆点，状态仍然一眼可见；
 * - 输入栏有两种形态：键盘收起时是"悬浮卡片 + 免责说明"，
 *   键盘弹出时收起免责说明、只留 6dp 呼吸位，让输入区成为贴着键盘的一整块；
 * - ime 让位由聊天页根节点的 imePadding 统一负责，这里只做形态切换，
 *   不会再叠加第二份键盘内边距。
 */
@Composable
internal fun ChatComposer(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    isBusy: Boolean,
    attachments: List<SelectedFile>,
    imagePickEnabled: Boolean,
    onAddFile: () -> Unit,
    onAddImage: () -> Unit,
    onTakePhoto: () -> Unit,
    isListening: Boolean,
    onMicClick: () -> Unit,
    /** 程序功能开关：关闭后整块入口直接隐藏 */
    showMic: Boolean = true,
    showAttachments: Boolean = true,
    onRemoveAttachment: (SelectedFile) -> Unit,
    onPreviewAttachment: (SelectedFile) -> Unit,
    optionsExpanded: Boolean,
    onToggleOptions: () -> Unit,
    optionsDirty: Boolean,
    focusRequest: Int,
    onFocusRequestHandled: () -> Unit,
    keyboardVisible: Boolean,
    modifier: Modifier = Modifier
) {
    val canSend = (draft.isNotBlank() || attachments.isNotEmpty()) && !isBusy
    val focusRequester = remember { FocusRequester() }

    // 点击首屏的起手问题后，把焦点交回输入框，用户可以立刻接着改。
    // 消费完立刻通知外层把请求清零：输入栏在"编辑消息"时会被移出组合，
    // 重新出现时若这个值还大于 0，就会莫名其妙把键盘重新弹出来。
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) {
            runCatching { focusRequester.requestFocus() }
            onFocusRequestHandled()
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ChatTokens.chromeInset)
            // 两种形态的高度差交给 animateContentSize 过渡：
            // 输入栏不在 LazyColumn 里，这里做高度动画不会牵动列表的滚动锚点
            .animateContentSize(animationSpec = tween(durationMillis = 160))
    ) {
        if (attachments.isNotEmpty()) {
            // 多附件横向滚动：选得多时不会把输入栏顶得很高
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 4.dp)
            ) {
                items(
                    count = attachments.size,
                    key = { index ->
                        attachments[index].localPath ?: "${attachments[index].uri}#$index"
                    }
                ) { index ->
                    val file = attachments[index]
                    ComposerAttachmentChip(
                        file = file,
                        onRemove = { onRemoveAttachment(file) },
                        onPreview = { onPreviewAttachment(file) }
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = ChatTokens.composerShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, chatHairline()),
            shadowElevation = 2.dp
        ) {
            Column {
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .heightIn(min = 48.dp)
                        .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp),
                    enabled = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 22.sp
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    // 回车只负责换行：发送统一交给右下角的按钮，
                    // 避免想写多行时被输入法的"发送"键直接发出去
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    maxLines = 6,
                    decorationBox = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draft.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.chat_input_placeholder),
                                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                )
                            }
                            innerTextField()
                        }
                    }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 10.dp, top = 2.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showAttachments) {
                        AttachButton(
                            imagePickEnabled = imagePickEnabled,
                            enabled = !isBusy,
                            onAddFile = onAddFile,
                            onAddImage = onAddImage,
                            onTakePhoto = onTakePhoto
                        )
                    }

                    OptionsButton(
                        expanded = optionsExpanded,
                        dirty = optionsDirty,
                        onClick = onToggleOptions
                    )

                    if (showMic) {
                        MicButton(
                            listening = isListening,
                            enabled = !isBusy,
                            onClick = onMicClick
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    SendStopButton(
                        isBusy = isBusy,
                        canSend = canSend,
                        onSend = onSend,
                        onStop = onStop
                    )
                }
            }
        }

        if (keyboardVisible) {
            // 贴着键盘时只需要一点呼吸位，免责说明让位给对话内容
            Spacer(Modifier.height(6.dp))
        } else {
            Text(
                text = stringResource(R.string.chat_ai_disclaimer),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp)
            )
        }
    }
}

@Composable
private fun AttachButton(
    imagePickEnabled: Boolean,
    enabled: Boolean,
    onAddFile: () -> Unit,
    onAddImage: () -> Unit,
    onTakePhoto: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(imagePickEnabled) {
        if (!imagePickEnabled) menuOpen = false
    }

    Box {
        IconButton(
            onClick = {
                if (imagePickEnabled) menuOpen = true else onAddFile()
            },
            enabled = enabled,
            modifier = Modifier.size(38.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(
                    if (imagePickEnabled) R.string.chat_add_attachment else R.string.chat_add_file
                ),
                modifier = Modifier.size(21.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false }
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_attach_file)) },
                leadingIcon = {
                    Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(20.dp))
                },
                onClick = {
                    menuOpen = false
                    onAddFile()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_attach_image)) },
                leadingIcon = {
                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(20.dp))
                },
                onClick = {
                    menuOpen = false
                    onAddImage()
                }
            )
            // 相机只在模型支持图片输入时出现：这个菜单本身也只在 imagePickEnabled 时展开
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_take_photo)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.PhotoCamera,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = {
                    menuOpen = false
                    onTakePhoto()
                }
            )
        }
    }
}

@Composable
private fun MicButton(listening: Boolean, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(38.dp)
    ) {
        Icon(
            imageVector = if (listening) Icons.Filled.Mic else Icons.Filled.MicNone,
            contentDescription = stringResource(
                if (listening) R.string.chat_mic_stop else R.string.chat_mic_start
            ),
            modifier = Modifier.size(20.dp),
            tint = if (listening) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun OptionsButton(
    expanded: Boolean,
    dirty: Boolean,
    onClick: () -> Unit
) {
    Box {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(38.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.chat_options_title),
                modifier = Modifier.size(20.dp),
                tint = if (expanded) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        // 有非默认设置时亮一个小圆点，避免"开关藏在面板里就忘了"
        if (dirty && !expanded) {
            ActiveDot(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
            )
        }
    }
}

@Composable
private fun SendStopButton(
    isBusy: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "SendButtonScale"
    )

    val container: Color = when {
        isBusy -> MaterialTheme.colorScheme.errorContainer
        canSend -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val content: Color = when {
        isBusy -> MaterialTheme.colorScheme.onErrorContainer
        canSend -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }
    val enabled = isBusy || canSend
    val stopLabel = stringResource(R.string.chat_stop_generating)
    val sendLabel = stringResource(R.string.chat_send)

    Box(
        modifier = Modifier
            .size(40.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(container)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = { if (isBusy) onStop() else onSend() }
            ),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(targetState = isBusy, label = "SendStopCrossfade") { busy ->
            if (busy) {
                Icon(
                    imageVector = Icons.Filled.Stop,
                    contentDescription = stopLabel,
                    modifier = Modifier.size(20.dp),
                    tint = content
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = sendLabel,
                    modifier = Modifier.size(18.dp),
                    tint = content
                )
            }
        }
    }
}

/**
 * 草稿附件 Chip。
 *
 * 图片 Chip 可以点击直接预览（右侧有一个小小的展开图标作为提示），
 * 任何 Chip 都能用右侧的 × 移除。
 */
@Composable
private fun ComposerAttachmentChip(
    file: SelectedFile,
    onRemove: () -> Unit,
    onPreview: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, chatHairline())
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = file.isImage,
                    onClick = onPreview
                )
                .padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = when {
                    file.isImage -> Icons.Filled.Image
                    file.isCodeFile -> Icons.Filled.Code
                    else -> Icons.Filled.Description
                },
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = file.fileName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 150.dp)
            )
            if (file.isImage) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.OpenInFull,
                    contentDescription = stringResource(R.string.chat_preview_image),
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.chat_remove_file),
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
