/*
OpenDroidChat — Text prepared for speech
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

/**
 * 把 Markdown 正文处理成适合朗读的纯文本，并按句切块。
 *
 * 纯函数，方便单测：TTS 本身不好测，但“读成什么样”可以固定住。
 */
object TtsText {

    /** 结尾短片段（没有标点、只有几个字）并入上一句，避免一句一顿 */
    private const val MIN_TAIL_CHARS = 4

    /**
     * Markdown -> 口语文本：去掉标记、链接地址、表格竖线，代码块压成一句提示。
     *
     * [codeBlockNote] 由调用方传入本地化文案——写死中文会在英文界面下
     * 用英文嗓音念出中文，或者反过来。
     */
    fun toSpeechText(markdown: String, codeBlockNote: String): String {
        if (markdown.isBlank()) return ""
        val out = StringBuilder()
        var inCodeBlock = false

        markdown.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("```") || line.startsWith("~~~")) {
                if (!inCodeBlock) {
                    out.append('\n').append(codeBlockNote).append('\n')
                }
                inCodeBlock = !inCodeBlock
                return@forEach
            }
            if (inCodeBlock) return@forEach

            var text = line
            // 标题 / 引用 / 列表前缀
            text = text.replace(Regex("^#{1,6}\\s*"), "")
            text = text.replace(Regex("^>\\s*"), "")
            text = text.replace(Regex("^([-*+]|\\d+[.)])\\s+"), "")
            // 分隔线没有朗读价值
            if (text.matches(Regex("^([-*_]\\s*){3,}$"))) return@forEach
            // 图片整体去掉，链接只留文字
            text = text.replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "")
            text = text.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "\$1")
            // 行内代码 / 强调标记
            text = text.replace("`", "")
            text = text.replace(Regex("[*_~]{1,3}"), "")
            // 表格竖线改成逗号，读起来像并列关系
            text = text.replace("|", "，")
            if (text.isNotBlank()) out.append(text).append('\n')
        }

        return out.toString().replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /**
     * 按句切分。
     *
     * 中文句号/问号/叹号/分号/换行都算断句点，英文同理；
     * 小数点（3.14）和英文缩写不处理——朗读场景下误差可接受，
     * 而且错误切分只会多一次停顿，不会丢内容。
     */
    fun splitSentences(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val sentences = mutableListOf<String>()
        val buffer = StringBuilder()

        text.forEach { ch ->
            if (ch == '\n') {
                val line = buffer.toString().trim()
                if (line.isNotEmpty()) sentences += line
                buffer.clear()
                return@forEach
            }
            buffer.append(ch)
            if (ch in SENTENCE_END_CHARS) {
                val sentence = buffer.toString().trim()
                if (sentence.isNotEmpty()) sentences += sentence
                buffer.clear()
            }
        }

        // 结尾没有标点的残余片段：太短就和上一句合并，否则单独成句
        val tail = buffer.toString().trim()
        if (tail.isNotEmpty()) {
            if (sentences.isNotEmpty() && tail.length < MIN_TAIL_CHARS) {
                sentences[sentences.lastIndex] = sentences.last() + " " + tail
            } else {
                sentences += tail
            }
        }

        return sentences
    }

    private val SENTENCE_END_CHARS = charArrayOf('。', '！', '？', '；', '!', '?', ';')
}
