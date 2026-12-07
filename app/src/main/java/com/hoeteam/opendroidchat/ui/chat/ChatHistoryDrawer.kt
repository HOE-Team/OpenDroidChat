/*
OpenDroidChat — Chat history drawer
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.ConversationSummary
import com.hoeteam.opendroidchat.ui.components.AppTextField
import java.util.Calendar

/**
 * 侧边抽屉：全局导航 + 历史对话。
 *
 * 底部导航栏取消后，抽屉成了唯一的导航入口，因此它承担三件事：
 * - 顶部：模型配置 / MCP 配置两个常驻入口（当前所在页会高亮）；
 * - 中部：搜索 + 新建对话 + 按天分组的历史列表；
 * - 底部：设置，做成一颗填充按钮，落在左下角，拇指最容易够到的位置。
 */
@Composable
internal fun ChatHistoryDrawer(
    conversations: List<ConversationSummary>,
    activeConversationId: String?,
    isGenerating: Boolean,
    modelsSelected: Boolean,
    mcpSelected: Boolean,
    onNewConversation: () -> Unit,
    onOpenConversation: (ConversationSummary) -> Unit,
    onDeleteConversation: (ConversationSummary) -> Unit,
    onRenameConversation: (ConversationSummary, String) -> Unit,
    /** 把当前对话总结成记忆并开一个新对话 */
    onSummarizeAndStartNewChat: () -> Unit,
    onClearAllConversations: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenMcp: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var conversationToDelete by remember { mutableStateOf<ConversationSummary?>(null) }
    var conversationToRename by remember { mutableStateOf<ConversationSummary?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }

    val normalizedQuery = query.trim()
    val filtered = remember(conversations, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            conversations
        } else {
            conversations.filter {
                it.title.contains(normalizedQuery, ignoreCase = true) ||
                    it.preview.contains(normalizedQuery, ignoreCase = true)
            }
        }
    }
    val groups = remember(filtered) { groupByDay(filtered) }

    ModalDrawerSheet(
        drawerShape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp)
        ) {
            Spacer(Modifier.height(16.dp))

            // 最上面只放主操作：新建对话；右侧留一个关闭，抽屉不靠标题也能认出来
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    NewConversationButton(
                        enabled = !isGenerating,
                        isGenerating = isGenerating,
                        onClick = onNewConversation
                    )
                }
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.history_close),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 全局入口：模型 / MCP。
            // 「聊天」不再单独占一行：抽屉只能从聊天页打开，二级页面又有返回键，
            // 再放一个"聊天"既多余、也会让人以为它是一个独立的目的地。
            DrawerNavRow(
                icon = Icons.Filled.AutoAwesome,
                label = stringResource(R.string.drawer_models),
                active = modelsSelected,
                onClick = onOpenModels
            )
            DrawerNavRow(
                icon = Icons.Filled.Storage,
                label = stringResource(R.string.drawer_mcp),
                active = mcpSelected,
                onClick = onOpenMcp
            )

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = chatHairline())
            Spacer(Modifier.height(10.dp))

            if (conversations.isNotEmpty()) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it }
                )
                Spacer(Modifier.height(4.dp))
            }

            // 「历史对话」现在只作为列表的小标题，紧贴在列表上方
            Text(
                text = stringResource(R.string.history_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
            )

            if (isGenerating) {
                Text(
                    text = stringResource(R.string.history_busy),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                )
            }

            // 中间（列表 / 空状态）始终吃掉剩余高度：
            // 这样「设置」才会一直落在抽屉底部，而不是跟着内容停在半空中。
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    conversations.isEmpty() -> DrawerEmpty(
                        icon = Icons.Filled.History,
                        text = stringResource(R.string.history_empty)
                    )

                    filtered.isEmpty() -> DrawerEmpty(
                        icon = Icons.Filled.SearchOff,
                        text = stringResource(R.string.history_search_empty)
                    )

                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        groups.forEach { group ->
                            item(key = "header_" + group.key) {
                                Text(
                                    text = stringResource(group.labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(start = 6.dp, top = 12.dp, bottom = 6.dp)
                                )
                            }
                            items(
                                count = group.items.size,
                                key = { index -> group.items[index].id }
                            ) { index ->
                                val summary = group.items[index]
                                HistoryRow(
                                    summary = summary,
                                    isActive = summary.id == activeConversationId,
                                    enabled = !isGenerating,
                                    onClick = { onOpenConversation(summary) },
                                    onDelete = { conversationToDelete = summary },
                                    onRename = { conversationToRename = summary },
                                    onSummarize = onSummarizeAndStartNewChat
                                )
                            }
                        }
                    }
                }
            }

            if (conversations.isNotEmpty()) {
                HorizontalDivider(color = chatHairline())
                TextButton(
                    onClick = { showClearAllDialog = true },
                    enabled = !isGenerating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.history_clear_all),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // 设置：贴住抽屉左下角，但只做一颗紧凑胶囊按钮——
            // 它是常驻入口而不是主操作，没必要占满整行宽度
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.Start
            ) {
                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier.height(42.dp),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = stringResource(R.string.nav_settings),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    conversationToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { conversationToDelete = null },
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = stringResource(R.string.history_delete_confirm_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.history_delete_confirm_message,
                        target.title.ifBlank { stringResource(R.string.history_untitled) }
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteConversation(target)
                        conversationToDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.history_delete_confirm),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { conversationToDelete = null }) {
                    Text(stringResource(R.string.history_cancel))
                }
            }
        )
    }

    // 修改标题：预填当前标题，保存后立刻反映到列表和顶栏
    conversationToRename?.let { target ->
        val fallbackTitle = stringResource(R.string.history_untitled)
        var draft by remember(target.id) {
            mutableStateOf(target.title.ifBlank { fallbackTitle })
        }

        AlertDialog(
            onDismissRequest = { conversationToRename = null },
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = stringResource(R.string.history_rename_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                AppTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = stringResource(R.string.history_rename_hint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameConversation(target, draft)
                        conversationToRename = null
                    },
                    enabled = draft.isNotBlank()
                ) {
                    Text(
                        text = stringResource(R.string.history_rename_save),
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { conversationToRename = null }) {
                    Text(stringResource(R.string.history_cancel))
                }
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = stringResource(R.string.history_clear_all_confirm_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = { Text(stringResource(R.string.history_clear_all_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAllConversations()
                        showClearAllDialog = false
                    }
                ) {
                    Text(
                        text = stringResource(R.string.history_clear_all_confirm),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text(stringResource(R.string.history_cancel))
                }
            }
        )
    }
}

/** 抽屉里的一个全局入口；[active] 表示当前就在这个页面 */
@Composable
private fun DrawerNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (active) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                } else {
                    androidx.compose.ui.graphics.Color.Transparent
                }
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = if (active) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.history_search_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {})
                )
            }
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    modifier = Modifier
                        .size(16.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onQueryChange("") },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun NewConversationButton(
    enabled: Boolean,
    isGenerating: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (enabled) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                }
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.chat_new_conversation),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                }
            )
        }
    }
}

@Composable
private fun HistoryRow(
    summary: ConversationSummary,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onSummarize: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        shape = ChatTokens.listItemShape,
        color = if (isActive) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
        } else {
            androidx.compose.ui.graphics.Color.Transparent
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(ChatTokens.listItemShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = summary.title.ifBlank { stringResource(R.string.history_untitled) },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary.preview.ifBlank {
                        stringResource(R.string.history_message_count, summary.messageCount)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(6.dp))

            Text(
                text = relativeTime(summary.updatedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                maxLines = 1
            )

            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    enabled = enabled,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.history_more),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.history_rename)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onRename()
                        }
                    )
                    if (isActive) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.history_summarize_new)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Summarize,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onSummarize()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.history_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerEmpty(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}

/** 相对时间（3 分钟前 / 昨天 / 上周），交给系统做本地化 */
private fun relativeTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    return DateUtils.getRelativeTimeSpanString(
        timestamp,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE
    ).toString()
}

private data class DayGroup(
    val key: String,
    val labelRes: Int,
    val items: List<ConversationSummary>
)

/** 按「今天 / 昨天 / 更早」分组，同时保持原有倒序 */
private fun groupByDay(conversations: List<ConversationSummary>): List<DayGroup> {
    if (conversations.isEmpty()) return emptyList()

    val now = Calendar.getInstance()
    val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }

    fun classify(timestamp: Long): String {
        val target = Calendar.getInstance().apply { timeInMillis = timestamp }
        val sameYear = target.get(Calendar.YEAR) == now.get(Calendar.YEAR)
        return when {
            sameYear && target.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) -> "today"
            sameYear && target.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR) -> "yesterday"
            else -> "earlier"
        }
    }

    val buckets = LinkedHashMap<String, MutableList<ConversationSummary>>()
    conversations.forEach { summary ->
        buckets.getOrPut(classify(summary.updatedAt)) { mutableListOf() }.add(summary)
    }

    return listOf(
        "today" to R.string.chat_day_today,
        "yesterday" to R.string.chat_day_yesterday,
        "earlier" to R.string.history_earlier
    ).mapNotNull { (key, labelRes) ->
        buckets[key]?.let { DayGroup(key = key, labelRes = labelRes, items = it) }
    }
}
