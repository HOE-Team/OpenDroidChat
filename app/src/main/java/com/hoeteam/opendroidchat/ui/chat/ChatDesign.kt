/*
OpenDroidChat — Chat design tokens
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * 聊天页的排版常量。
 *
 * 集中在这里是为了让「气泡、输入栏、抽屉」共享同一套节奏：
 * 4dp 网格、统一的圆角族，以及一条贯穿全页的内容基线（[contentInset]）。
 */
internal object ChatTokens {
    /** 消息区左右留白；助手全文与用户气泡共用，保证文字左边缘对齐 */
    val contentInset: Dp = 20.dp

    /** 输入栏与顶栏的外层留白 */
    val chromeInset: Dp = 12.dp

    /** 顶栏高度（不含状态栏） */
    val headerHeight: Dp = 56.dp

    /** 用户气泡最大宽度，长文本靠右收拢，避免出现"整行色块" */
    val userBubbleMaxWidth: Dp = 336.dp

    /** 用户气泡形状：右下角收一个小尾巴，指向"这条是我说的" */
    val userBubbleShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = 22.dp,
        bottomEnd = 6.dp
    )

    /** 助手侧的信息块（思考 / 工具调用）统一圆角 */
    val infoBlockShape = RoundedCornerShape(16.dp)

    /** 输入栏容器 */
    val composerShape = RoundedCornerShape(26.dp)

    /** 抽屉里的条目 */
    val listItemShape = RoundedCornerShape(16.dp)

    /** 行高倍数：正文行高比字号更宽，长回答读起来不挤 */
    const val bodyLineHeight = 26
}

/** 分割线颜色：比 outlineVariant 再轻一点，避免页面被横线切碎 */
@Composable
internal fun chatHairline(): Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)

/**
 * 低干扰的文字操作按钮（复制 / 重新生成 / 编辑）。
 *
 * 和以前的 IconButton 相比：带文字标签更易发现，尺寸更小，
 * 只做一层很淡的按压底色，不会在每条消息下面堆一排"按钮墙"。
 */
@Composable
internal fun QuietAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (pressed) tint.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint.copy(alpha = 0.85f)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint.copy(alpha = 0.85f)
        )
    }
}

/**
 * 三点脉冲：等待首个 token、以及流式输出末尾的"还在写"提示。
 *
 * 用一条无限循环的相位驱动三个点的透明度，而不是三个独立动画，
 * 既省 recomposition 也能保证节奏严格错开。
 */
@Composable
internal fun PulsingDots(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    dotSize: Dp = 5.dp,
    spacing: Dp = 4.dp
) {
    val transition = rememberInfiniteTransition(label = "ChatPulsingDots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ChatPulsingDotsPhase"
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        repeat(3) { index ->
            val shifted = (phase + index * 0.18f) % 1f
            val alpha = 0.25f + 0.75f * (1f - abs(shifted * 2f - 1f)).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

/** 小圆点状态徽标（例如输入栏上的"选项已开启"提示） */
@Composable
internal fun ActiveDot(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary
) {
    Box(
        modifier = modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(color)
    )
}
