/*
OpenDroidChat Markdown Text Component
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hoeteam.opendroidchat.R
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.hoeteam.opendroidchat.data.BlackMode
import com.mikepenz.markdown.coil3.Coil3ImageTransformerImpl
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes
import kotlinx.coroutines.delay

/**
 * 消息正文 / 思考内容的 Markdown 渲染。
 *
 * 使用 multiplatform-markdown-renderer：
 * - 纯 Compose 绘制（不再走 AndroidView + TextView，避免每次重组都做 View 测量）
 * - 代码块由本文件自己的 [CodeBlockView] 绘制：带语言标识与「复制」按钮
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
                MarkdownCodeBlock(content = it.content, node = it.node, style = it.typography.code) { code, language, style ->
                    CodeBlockView(code = code, language = language, style = style, highlightsBuilder = highlightsBuilder)
                }
            },
            codeFence = {
                MarkdownCodeFence(content = it.content, node = it.node, style = it.typography.code) { code, language, style ->
                    CodeBlockView(code = code, language = language, style = style, highlightsBuilder = highlightsBuilder)
                }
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
            code = baseStyle.copy(fontFamily = FontFamily.Monospace),
            inlineCode = baseStyle.copy(fontFamily = FontFamily.Monospace)
        ),
        imageTransformer = Coil3ImageTransformerImpl,
        components = components,
        modifier = modifier
    )
}

/**
 * 代码块：顶部一条语言标识 + 「复制」，下面是带语法高亮的代码。
 *
 * 库自带的 header 只有大写语言名和一个 ⧉ 符号，和 App 的视觉不搭，
 * 所以这里自己画：语言名小写、复制按钮带文字、复制后短暂变成「已复制」。
 */
@Composable
private fun CodeBlockView(
    code: String,
    language: String?,
    style: TextStyle,
    highlightsBuilder: Highlights.Builder
) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    val label = language?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.code_block_language)
    val highlighted = remember(code, language, highlightsBuilder) {
        buildHighlightedCode(code, language, highlightsBuilder)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(8.dp))
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (BlackMode.clipboardBlocked) {
                                Toast.makeText(
                                    context,
                                    R.string.black_clipboard_blocked,
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                clipboardManager.setText(AnnotatedString(code))
                                copied = true
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = if (copied) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(
                            if (copied) R.string.chat_copied else R.string.chat_copy
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (copied) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            Text(
                text = highlighted,
                style = style,
                softWrap = false,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }
    }
}

/** 把 Highlights 的结果转成带 SpanStyle 的 AnnotatedString */
private fun buildHighlightedCode(
    code: String,
    language: String?,
    highlightsBuilder: Highlights.Builder
): AnnotatedString {
    val syntaxLanguage = language
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { SyntaxLanguage.getByName(it) }.getOrNull() }
    val highlights = runCatching {
        highlightsBuilder
            .code(code)
            .let { builder -> if (syntaxLanguage != null) builder.language(syntaxLanguage) else builder }
            .build()
            .getHighlights()
    }.getOrElse { emptyList() }

    return buildAnnotatedString {
        append(code)
        highlights.forEach { highlight ->
            val span = when (highlight) {
                is ColorHighlight -> SpanStyle(color = Color(highlight.rgb).copy(alpha = 1f))
                is BoldHighlight -> SpanStyle(fontWeight = FontWeight.Bold)
            }
            addStyle(span, highlight.location.start, highlight.location.end)
        }
    }
}
