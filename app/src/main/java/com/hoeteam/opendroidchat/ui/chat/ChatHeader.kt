/*
OpenDroidChat — Chat header
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.LlmModel

/**
 * 聊天页顶栏。
 *
 * 刻意不再使用 [androidx.compose.material3.TopAppBar]：
 * 大标题会把可用高度吃掉，而聊天页最贵的就是垂直空间。
 * 这里只保留「历史 / 标题 / 新对话」三件事，标题左对齐、两行信息一体排布，
 * 滚动时底部才浮出一条极淡的分割线。
 */
@Composable
internal fun ChatHeader(
    title: String,
    /** 生成中显示状态文案；为 null 时副标题位置显示"当前模型 ▾" */
    statusText: String?,
    modelName: String,
    models: List<LlmModel>,
    activeModelId: String?,
    modelSwitchEnabled: Boolean,
    onSelectModel: (LlmModel) -> Unit,
    onOpenDrawer: () -> Unit,
    onNewConversation: () -> Unit,
    newConversationEnabled: Boolean,
    scrolled: Boolean,
    modifier: Modifier = Modifier,
    /** 摘要提示条收起后，在「新对话」左边显示一个入口 */
    summaryEntryVisible: Boolean = false,
    onOpenSummary: () -> Unit = {}
) {
    val dividerAlpha by animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        label = "ChatHeaderDivider"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(ChatTokens.headerHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onOpenDrawer,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.nav_open_drawer),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.width(4.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (statusText != null) {
                    // 生成过程中没有意义去切模型：这里只显示状态
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    ModelSelectorRow(
                        modelName = modelName,
                        models = models,
                        activeModelId = activeModelId,
                        enabled = modelSwitchEnabled,
                        onSelectModel = onSelectModel
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            // 摘要入口：提示条收起后，用它代表"这条会话有较早内容被归纳"
            if (summaryEntryVisible) {
                IconButton(
                    onClick = onOpenSummary,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderZip,
                        contentDescription = stringResource(R.string.chat_summary_entry),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            IconButton(
                onClick = onNewConversation,
                enabled = newConversationEnabled,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AddComment,
                    contentDescription = stringResource(R.string.chat_new_conversation),
                    modifier = Modifier.size(20.dp),
                    tint = if (newConversationEnabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                    }
                )
            }
        }

        // 顶部内容与消息之间只留一根 1dp 的线，滚起来才出现，收起时完全隐身
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(chatHairline().copy(alpha = chatHairline().alpha * dividerAlpha))
        )
    }
}

/**
 * 顶栏副标题位置的"当前模型"。
 *
 * 点击展开模型列表，只改当前这条会话用的模型；右边的小三角就是"这里能点"的提示。
 */
@Composable
private fun ModelSelectorRow(
    modelName: String,
    models: List<LlmModel>,
    activeModelId: String?,
    enabled: Boolean,
    onSelectModel: (LlmModel) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
    val canSwitch = enabled && models.isNotEmpty()

    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    enabled = canSwitch,
                    interactionSource = interactionSource,
                    indication = null
                ) { expanded = true }
                .padding(start = 4.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = modelName,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = stringResource(R.string.chat_model_switch),
                modifier = Modifier.size(16.dp),
                tint = if (canSwitch) contentColor else contentColor.copy(alpha = 0.4f)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            models.forEach { model ->
                val isActive = model.id == activeModelId
                DropdownMenuItem(
                    text = {
                        Text(
                            text = model.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    trailingIcon = {
                        if (isActive) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectModel(model)
                    }
                )
            }
        }
    }
}
