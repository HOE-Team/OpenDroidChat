/*
OpenDroidChat — Chat message list
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.Message
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * 消息列表。
 *
 * 滚动策略：反向列表 + 只在请求开始时定位一次。
 * 反向列表（index 0 在底部）让"最新一条"天然贴底，流式增长时视口不会追着跳。
 * 惯性甩动使用系统默认行为，不做速度限制：之前的 2500px/s 上限会让一次快速
 * 滑动只走半屏，长对话里需要反复甩动，手感很费力。
 *
 * 新增的是「按天分隔」与「按发送者聚拢」：消息之间不再一律 12dp，
 * 同一个人连续说话时收紧，换人时放松，长对话的段落感因此清楚很多。
 */
@Composable
internal fun ChatMessageList(
    messages: List<Message>,
    listState: LazyListState,
    isGenerating: Boolean,
    editingMessageId: Long?,
    editingText: String,
    onEditTextChange: (String) -> Unit,
    onSaveEdit: (Long) -> Unit,
    onCancelEdit: () -> Unit,
    onEdit: (Long) -> Unit,
    onRegenerate: (Long) -> Unit,
    onCopy: (Message) -> Unit,
    onPreviewAttachment: (com.hoeteam.opendroidchat.data.SelectedFile) -> Unit,
    /** 正在朗读的消息 id */
    speakingMessageId: Long? = null,
    onToggleSpeak: (Long) -> Unit = {},
    /** 文本朗读功能是否启用；关闭后不显示朗读入口 */
    ttsEnabled: Boolean = true,
    maxFlingDpPerSecond: Int = com.hoeteam.opendroidchat.data.SettingsRepository.DEFAULT_SCROLL_FLING_SPEED,
    modifier: Modifier = Modifier
) {
    // 点击消息体展开操作栏；同一时间只展开一条
    var revealedId by rememberSaveable { mutableStateOf(0L) }

    val latestUserIndex = messages.indexOfLast { it.sender == com.hoeteam.opendroidchat.data.Sender.USER }
    val latestAssistantIndex = messages.indexOfLast {
        it.sender == com.hoeteam.opendroidchat.data.Sender.LLM
    }

    // 惯性甩动限速，速度值来自设置页（默认 1800dp/s）。
    //
    // 完全不限速时，一次快甩能走好几屏：中间的 Markdown 回答来不及组合就被甩过去，
    // 视觉上就是"滑得快的地方没有内容"。这里用 dp/s 表达上限，跟屏幕密度解耦。
    val maxFlingVelocity = with(LocalDensity.current) { maxFlingDpPerSecond.dp.toPx() }
    val baseFlingBehavior = ScrollableDefaults.flingBehavior()
    val cappedFlingBehavior = remember(baseFlingBehavior, maxFlingVelocity) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val capped = initialVelocity.coerceIn(-maxFlingVelocity, maxFlingVelocity)
                val scope = this
                return with(baseFlingBehavior) { scope.performFling(capped) }
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        reverseLayout = true,
        flingBehavior = cappedFlingBehavior,
        contentPadding = PaddingValues(
            start = ChatTokens.contentInset,
            end = ChatTokens.contentInset,
            top = 10.dp,
            bottom = 10.dp
        )
    ) {
        items(
            count = messages.size,
            key = { index -> messages[messages.lastIndex - index].id },
            contentType = { index -> messages[messages.lastIndex - index].sender }
        ) { index ->
            val naturalIndex = messages.lastIndex - index
            val message = messages[naturalIndex]
            val previous = messages.getOrNull(naturalIndex - 1)
            val isNewDay = previous == null || !isSameDay(previous.timestamp, message.timestamp)
            val isNewSender = previous == null || previous.sender != message.sender || isNewDay

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        top = when {
                            isNewDay && previous != null -> 14.dp
                            isNewSender -> 16.dp
                            else -> 6.dp
                        }
                    )
            ) {
                Column {
                    if (isNewDay) {
                        DayDivider(timestamp = message.timestamp)
                    }

                    ChatMessageItem(
                        message = message,
                        isLatestInRole = naturalIndex == latestUserIndex ||
                            naturalIndex == latestAssistantIndex,
                        isEditing = editingMessageId == message.id,
                        editingText = if (editingMessageId == message.id) editingText else "",
                        onEditTextChange = onEditTextChange,
                        onSaveEdit = { onSaveEdit(message.id) },
                        onCancelEdit = onCancelEdit,
                        onEdit = { onEdit(message.id) },
                        onRegenerate = { onRegenerate(message.id) },
                        onCopy = { onCopy(message) },
                        onPreviewAttachment = onPreviewAttachment,
                        isSpeaking = speakingMessageId == message.id,
                        onToggleSpeak = { onToggleSpeak(message.id) },
                        ttsEnabled = ttsEnabled,
                        actionsRevealed = revealedId == message.id,
                        onToggleActions = {
                            revealedId = if (revealedId == message.id) 0L else message.id
                        },
                        isGenerating = isGenerating
                    )
                }
            }
        }
    }
}

@Composable
private fun DayDivider(timestamp: Long) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = dayLabel(timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .background(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(percent = 50)
                )
                .padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

/** 今天 / 昨天 / 具体日期；具体日期交给系统 Locale 格式化 */
@Composable
private fun dayLabel(timestamp: Long): String {
    val now = remember { Calendar.getInstance() }
    val target = remember(timestamp) {
        Calendar.getInstance().apply { timeInMillis = timestamp }
    }

    val sameYear = now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
    val sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)

    if (sameDay) return stringResource(R.string.chat_day_today)

    val yesterday = remember(now) {
        (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    }
    val isYesterday = sameYear &&
        yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return stringResource(R.string.chat_day_yesterday)

    val pattern = if (sameYear) {
        android.text.format.DateFormat.getBestDateTimePattern(
            java.util.Locale.getDefault(),
            "MMMd"
        )
    } else {
        android.text.format.DateFormat.getBestDateTimePattern(
            java.util.Locale.getDefault(),
            "yMMMd"
        )
    }
    return remember(timestamp, pattern) {
        android.text.format.DateFormat.format(pattern, Date(timestamp)).toString()
    }
}

private fun isSameDay(first: Long, second: Long): Boolean {
    val a = Calendar.getInstance().apply { timeInMillis = first }
    val b = Calendar.getInstance().apply { timeInMillis = second }
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}


