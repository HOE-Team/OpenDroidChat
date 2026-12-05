/*
OpenDroidChat — Chat header
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R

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
    subtitle: String,
    subtitleHighlighted: Boolean,
    onOpenHistory: () -> Unit,
    onNewConversation: () -> Unit,
    newConversationEnabled: Boolean,
    scrolled: Boolean,
    modifier: Modifier = Modifier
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
                onClick = onOpenHistory,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = stringResource(R.string.chat_history),
                    modifier = Modifier.size(21.dp),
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
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (subtitleHighlighted) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    },
                    fontWeight = if (subtitleHighlighted) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(4.dp))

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
