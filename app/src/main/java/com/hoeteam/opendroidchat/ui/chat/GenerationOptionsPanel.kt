/*
OpenDroidChat — Generation options panel
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R

/**
 * 生成选项面板：思考 / 思考强度 / MCP。
 *
 * 旧版把这些做成一排常驻 Chip，无论用不用都占掉一行高度，
 * 而真正的使用频率很低。现在收进输入栏上方的一块可展开面板：
 * 需要时展开、点完成收起，状态通过输入栏按钮上的小圆点长期可见。
 */
@Composable
internal fun GenerationOptionsPanel(
    thinkingSupported: Boolean,
    thinkingEnabled: Boolean,
    onThinkingChange: (Boolean) -> Unit,
    effort: String?,
    effortOptions: List<String>,
    onEffortChange: (String) -> Unit,
    mcpAvailable: Boolean,
    mcpEnabled: Boolean,
    onMcpChange: (Boolean) -> Unit,
    mcpServerCount: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, chatHairline())
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.chat_options_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.chat_options_done),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!thinkingSupported && !mcpAvailable) {
                Text(
                    text = stringResource(R.string.chat_options_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp, end = 8.dp)
                )
                return@Column
            }

            if (thinkingSupported) {
                OptionToggleRow(
                    icon = { sizeModifier ->
                        Icon(
                            imageVector = Icons.Outlined.Psychology,
                            contentDescription = null,
                            modifier = sizeModifier,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    },
                    title = stringResource(R.string.chat_chip_thinking),
                    description = stringResource(R.string.chat_chip_thinking_desc),
                    checked = thinkingEnabled,
                    onCheckedChange = onThinkingChange
                )

                if (thinkingEnabled && effortOptions.isNotEmpty()) {
                    EffortSelector(
                        effort = effort ?: effortOptions.first(),
                        options = effortOptions,
                        onSelect = onEffortChange
                    )
                }
            }

            if (mcpAvailable) {
                OptionToggleRow(
                    icon = { sizeModifier ->
                        Icon(
                            imageVector = Icons.Filled.Storage,
                            contentDescription = null,
                            modifier = sizeModifier,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    title = stringResource(R.string.chat_chip_mcp),
                    description = if (mcpServerCount > 0) {
                        stringResource(R.string.chat_options_mcp_count, mcpServerCount)
                    } else {
                        stringResource(R.string.chat_chip_mcp_desc)
                    },
                    checked = mcpEnabled,
                    onCheckedChange = onMcpChange
                )
            }
        }
    }
}

@Composable
private fun OptionToggleRow(
    icon: @Composable (Modifier) -> Unit,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = { onCheckedChange(!checked) }
            )
            .padding(vertical = 8.dp, horizontal = 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon(Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
        }
        Spacer(Modifier.width(12.dp))
        PillSwitch(checked = checked)
    }
}

/** 自绘的药丸开关：Material3 的 Switch 在这套 Compose 版本上会和 foundation 的指示器冲突，这里不用它 */
@Composable
private fun PillSwitch(checked: Boolean) {
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 21.dp else 3.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "PillSwitchKnob"
    )
    val containerAlpha by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        label = "PillSwitchContainer"
    )

    Box(
        modifier = Modifier
            .width(46.dp)
            .size(width = 46.dp, height = 28.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(
                if (checked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobOffset)
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    if (containerAlpha > 0.5f) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.outline
                    }
                )
        )
    }
}

@Composable
private fun EffortSelector(
    effort: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)) {
        Text(
            text = stringResource(R.string.chat_chip_effort),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 8.dp)
        ) {
            items(options.size) { index ->
                val option = options[index]
                val selected = option == effort
                Surface(
                    shape = RoundedCornerShape(percent = 50),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = if (selected) null else BorderStroke(1.dp, chatHairline()),
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(option) }
                    )
                ) {
                    Text(
                        text = effortLabel(option),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun effortLabel(value: String): String = when (value) {
    "none" -> stringResource(R.string.model_edit_effort_none)
    "minimal" -> stringResource(R.string.model_edit_effort_minimal)
    "low" -> stringResource(R.string.model_edit_effort_low)
    "medium" -> stringResource(R.string.model_edit_effort_medium)
    "high" -> stringResource(R.string.model_edit_effort_high)
    "max" -> stringResource(R.string.model_edit_effort_max)
    "xhigh" -> stringResource(R.string.model_edit_effort_xhigh)
    else -> value
}
