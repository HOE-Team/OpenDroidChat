/*
OpenDroidChat Markdown Text Component
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownHighlightedCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownHighlightedCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.SyntaxThemes

/**
 * 消息正文 / 思考内容的 Markdown 渲染。
 *
 * 使用 multiplatform-markdown-renderer：
 * - 纯 Compose 绘制（不再走 AndroidView + TextView，避免每次重组都做 View 测量）
 * - `-code` 模块提供代码块语法高亮（Highlights）
 * - `-coil3` 模块负责 Markdown 内图片加载
 *
 * [retainState] 为 true 时，内容变化会保留上一帧结果，
 * 流式输出不会闪成“加载中”。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    baseStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    retainState: Boolean = true
) {
    // 用主题底色判断深浅色：用户强制深色/浅色（或 OLED）时，代码高亮也要跟着变
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val markdownState = rememberMarkdownState(
        markdown,
        retainState = retainState
    )
    val highlightsBuilder = remember(isDark) {
        Highlights.Builder().theme(SyntaxThemes.atom(darkMode = isDark))
    }
    val components = remember(highlightsBuilder) {
        markdownComponents(
            codeBlock = {
                MarkdownHighlightedCodeBlock(
                    content = it.content,
                    node = it.node,
                    highlightsBuilder = highlightsBuilder
                )
            },
            codeFence = {
                MarkdownHighlightedCodeFence(
                    content = it.content,
                    node = it.node,
                    highlightsBuilder = highlightsBuilder
                )
            },
            table = {
                // 库里的表格单元格写死了 maxLines = 1 + 省略号：
                // 长文本会被截成 "固体，长时间..."，读起来像丢内容。
                // 这里换成不限行数、按单元格宽度自动换行的版本。
                MarkdownTable(
                    content = it.content,
                    node = it.node,
                    style = it.typography.table,
                    headerBlock = { content, header, tableWidth, style ->
                        MarkdownTableHeader(
                            content = content,
                            header = header,
                            tableWidth = tableWidth,
                            style = style,
                            maxLines = Int.MAX_VALUE,
                            overflow = TextOverflow.Clip
                        )
                    },
                    rowBlock = { content, row, tableWidth, style ->
                        MarkdownTableRow(
                            content = content,
                            header = row,
                            tableWidth = tableWidth,
                            style = style,
                            maxLines = Int.MAX_VALUE,
                            overflow = TextOverflow.Clip
                        )
                    }
                )
            }
        )
    }

    Markdown(
        markdownState = markdownState,
        colors = markdownColor(
            text = textColor,
            codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest,
            inlineCodeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
        ),
        typography = markdownTypography(
            text = baseStyle,
            paragraph = baseStyle,
            h1 = MaterialTheme.typography.headlineSmall,
            h2 = MaterialTheme.typography.titleLarge,
            h3 = MaterialTheme.typography.titleMedium,
            h4 = MaterialTheme.typography.titleSmall,
            h5 = MaterialTheme.typography.bodyLarge,
            h6 = MaterialTheme.typography.bodyMedium,
            code = baseStyle.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            inlineCode = baseStyle.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        ),
        imageTransformer = Coil3ImageTransformerImpl,
        components = components,
        modifier = modifier
    )
}
