/*
OpenDroidChat Chat Input Component
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.SelectedFile

@Composable
fun ChatInput(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    isBusy: Boolean,
    selectedFile: SelectedFile? = null,
    imagePickEnabled: Boolean = false,
    onAddFile: () -> Unit = {},
    onAddImage: () -> Unit = {},
    onRemoveFile: () -> Unit = {}
) {
    val fabInteractionSource = remember { MutableInteractionSource() }
    val isFabPressed by fabInteractionSource.collectIsPressedAsState()
    val addFileInteractionSource = remember { MutableInteractionSource() }
    val isAddPressed by addFileInteractionSource.collectIsPressedAsState()
    var showAttachmentMenu by remember { mutableStateOf(false) }

    LaunchedEffect(imagePickEnabled) {
        if (!imagePickEnabled) showAttachmentMenu = false
    }

    // 请求进行中仍然可以继续打字（准备下一条），只是不能发送。
    // 这样发送按钮是真正禁用的，不会出现“按钮亮着但点了没反应”。
    val isFabEnabled = (text.isNotBlank() || selectedFile != null) && !isBusy

    val fabScale by animateFloatAsState(
        targetValue = if (isFabPressed) 0.9f else if (isFabEnabled) 1f else 0.85f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy)
    )
    val fabShape by animateDpAsState(
        targetValue = if (isBusy) 6.dp else 10.dp,
        animationSpec = spring(Spring.DampingRatioLowBouncy)
    )
    val addBtnScale by animateFloatAsState(
        targetValue = if (isAddPressed) 0.9f else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy)
    )

    Column(
        // 外层 Scaffold + NavigationBar 已经处理了系统导航栏 inset，
        // 这里再叠加一次会让输入框与底部导航之间多出一整条间隙
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        if (selectedFile != null) {
            FileChip(
                fileName = selectedFile.fileName,
                isCodeFile = selectedFile.isCodeFile,
                isImage = selectedFile.isImage,
                onRemove = onRemoveFile,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        // 刻意不使用 OutlinedTextField / TextField：
        // 当前解析到的 Compose 1.12 中，Material3 的 TextField 内部仍以旧的
        // indication = LocalIndication 方式调用 clickable，而 foundation 1.12
        // 已强制要求 IndicationNodeFactory —— 聚焦或点击时会抛
        // IllegalArgumentException 导致崩溃。BasicTextField + 自绘 Surface
        // 既避开该问题，也让输入框渲染更轻。
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    IconButton(
                        onClick = {
                            if (imagePickEnabled) {
                                showAttachmentMenu = true
                            } else {
                                onAddFile()
                            }
                        },
                        interactionSource = addFileInteractionSource,
                        enabled = !isBusy,
                        modifier = Modifier
                            .size(36.dp)
                            .scale(addBtnScale)
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(
                                if (imagePickEnabled) R.string.chat_add_attachment else R.string.chat_add_file
                            ),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    DropdownMenu(
                        expanded = showAttachmentMenu,
                        onDismissRequest = { showAttachmentMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_attach_file)) },
                            leadingIcon = {
                                Icon(Icons.Filled.Description, contentDescription = null)
                            },
                            onClick = {
                                showAttachmentMenu = false
                                onAddFile()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_attach_image)) },
                            leadingIcon = {
                                Icon(Icons.Filled.Image, contentDescription = null)
                            },
                            onClick = {
                                showAttachmentMenu = false
                                onAddImage()
                            }
                        )
                    }
                }

                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                    // 请求进行中也可以继续输入草稿，发送按钮会单独禁用
                    enabled = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Send,
                        // 关闭输入法的自动填充/建议：输入框上方不再弹出"粘贴 / 自动填充"浮层
                        autoCorrectEnabled = false
                    ),
                    keyboardActions = KeyboardActions(onSend = { if (isFabEnabled) onSend() }),
                    maxLines = 5,
                    decorationBox = { innerTextField ->
                        // 占位文字与输入文字必须共用同一个容器和同一段垂直内边距，
                        // 否则两者的基线不同，会出现"光标在中间、提示文字偏上"的错位
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.chat_input_placeholder),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            innerTextField()
                        }
                    }
                )

                Box(
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(36.dp)
                        .scale(fabScale)
                        .clip(RoundedCornerShape(fabShape))
                        .background(
                            if (isFabEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        )
                        .clickable(
                            interactionSource = fabInteractionSource,
                            indication = null,
                            enabled = isFabEnabled
                        ) { onSend() },
                    contentAlignment = Alignment.Center
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.5f.dp
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.chat_send),
                            modifier = Modifier.size(16.dp),
                            tint = if (isFabEnabled) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            }
                        )
                    }
                }
            }
        }

        // 输入框下方的小字提示
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.chat_ai_disclaimer),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
        )
    }
}

@Composable
private fun FileChip(
    fileName: String,
    isCodeFile: Boolean,
    isImage: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.height(36.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = 8.dp, end = 4.dp)
        ) {
            Icon(
                imageVector = when {
                    isImage -> Icons.Filled.Image
                    isCodeFile -> Icons.Filled.Code
                    else -> Icons.Filled.Description
                },
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = fileName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Filled.Close,
                contentDescription = stringResource(R.string.chat_remove_file),
                modifier = Modifier
                    .size(18.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRemove
                    ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}