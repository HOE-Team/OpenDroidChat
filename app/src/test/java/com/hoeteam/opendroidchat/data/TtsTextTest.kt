package com.hoeteam.opendroidchat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 朗读前的文本处理是纯函数，把它固定住，避免以后改正则时悄悄读错 */
class TtsTextTest {

    private companion object {
        const val CODE_NOTE = "（此处省略一段代码）"
    }

    @Test
    fun stripsHeadingsAndEmphasis() {
        val speech = TtsText.toSpeechText("# 标题\n这是**加粗**和*斜体*的正文。", CODE_NOTE)

        assertFalse(speech.contains("#"))
        assertFalse(speech.contains("*"))
        assertTrue(speech.contains("标题"))
        assertTrue(speech.contains("加粗"))
    }

    @Test
    fun keepsLinkTextButDropsUrl() {
        val speech = TtsText.toSpeechText("详情见[官方文档](https://example.com/a)", CODE_NOTE)

        assertTrue(speech.contains("官方文档"))
        assertFalse(speech.contains("https"))
    }

    @Test
    fun replacesCodeBlockWithShortNote() {
        val markdown = "先执行下面命令：\n```bash\nnetsh winsock reset\n```\n完成后再重启。"

        val speech = TtsText.toSpeechText(markdown, CODE_NOTE)

        assertFalse(speech.contains("netsh"))
        assertTrue(speech.contains("代码"))
        assertTrue(speech.contains("完成后再重启"))
    }

    @Test
    fun splitsChineseSentences() {
        val sentences = TtsText.splitSentences("第一句话。第二句话！第三句话？")

        assertEquals(listOf("第一句话。", "第二句话！", "第三句话？"), sentences)
    }

    @Test
    fun splitsOnNewlines() {
        val sentences = TtsText.splitSentences("列表第一项\n列表第二项")

        assertEquals(2, sentences.size)
    }

    @Test
    fun shortFragmentIsMergedIntoPrevious() {
        val sentences = TtsText.splitSentences("这是一个完整的句子。好")

        assertEquals(1, sentences.size)
        assertTrue(sentences.single().contains("好"))
    }

    @Test
    fun blankInputProducesNothing() {
        assertTrue(TtsText.toSpeechText("   ", CODE_NOTE).isBlank())
        assertTrue(TtsText.splitSentences("").isEmpty())
    }
}
