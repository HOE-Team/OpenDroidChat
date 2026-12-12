/*
OpenDroidChat — System speech recognition (STT)
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import android.content.Intent
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

/**
 * 系统语音识别（STT）的薄封装。
 *
 * 与 TTS 对称：优先用系统识别服务，任何一步失败都只通知上层提示，不影响输入框本身。
 * 识别结果分"临时结果"和"最终结果"两路回调，界面据此边说边显示。
 */
class SttController(private val context: Context) {

    interface Callback {
        fun onReady()
        fun onPartial(text: String)
        fun onFinal(text: String)
        /** [fatal] 为 true 表示这次识别根本没能开始（没有服务、没权限、服务忙），需要提示用户 */
        fun onError(message: String, fatal: Boolean)
        fun onEnd()
    }

    private var recognizer: SpeechRecognizer? = null
    private var callback: Callback? = null
    private var listening = false

    val isListening: Boolean get() = listening

    fun isAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    /** 开始一次识别；返回 false 表示当前设备/系统没有可用的识别服务 */
    fun start(languageTag: String, callback: Callback): Boolean {
        if (!isAvailable()) return false

        destroyRecognizer()
        this.callback = callback

        val created = runCatching {
            SpeechRecognizer.createSpeechRecognizer(context)
        }.getOrNull() ?: return false

        recognizer = created
        runCatching { created.setRecognitionListener(listener) }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (languageTag.isNotBlank()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            }
        }

        val started = runCatching { created.startListening(intent) }.isSuccess
        if (!started) {
            destroyRecognizer()
            return false
        }
        listening = true
        return true
    }

    /** 用户说完了：让引擎尽快给出最终结果 */
    fun stop() {
        if (!listening) return
        runCatching { recognizer?.stopListening() }
    }

    /** 直接放弃这次识别（不等待结果） */
    fun cancel() {
        listening = false
        runCatching { recognizer?.cancel() }
        callback?.onEnd()
    }

    fun destroy() {
        listening = false
        destroyRecognizer()
        callback = null
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: android.os.Bundle?) {
            callback?.onReady()
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        // API 31+ 新增的事件回调；不需要处理，但必须实现
        override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onPartialResults(partialResults: android.os.Bundle?) {
            val text = bestResult(partialResults) ?: return
            callback?.onPartial(text)
        }

        override fun onResults(results: android.os.Bundle?) {
            listening = false
            val text = bestResult(results)
            if (text.isNullOrBlank()) {
                callback?.onError("没有识别到内容", fatal = false)
            } else {
                callback?.onFinal(text)
            }
            callback?.onEnd()
        }

        override fun onError(error: Int) {
            listening = false
            // 没有识别到内容 / 没有检测到语音属于正常情况，不打扰用户
            val fatal = error != SpeechRecognizer.ERROR_NO_MATCH &&
                error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            Log.w(TAG, "recognition error: " + errorName(error) + " fatal=" + fatal)
            callback?.onError(errorName(error), fatal)
            callback?.onEnd()
        }

        private fun bestResult(bundle: android.os.Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "录音失败"
        SpeechRecognizer.ERROR_CLIENT -> "客户端错误"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "没有麦克风权限"
        SpeechRecognizer.ERROR_NETWORK -> "网络错误"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "网络超时"
        SpeechRecognizer.ERROR_NO_MATCH -> "没有识别到内容"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "识别服务忙"
        SpeechRecognizer.ERROR_SERVER -> "识别服务出错"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "没有检测到语音"
        else -> "识别失败（" + error + "）"
    }

    companion object {
        private const val TAG = "STT"

        /** 跟随系统语言；识别引擎一般支持多语种，交给它自己判断 */
        fun defaultLanguageTag(): String =
            runCatching { Locale.getDefault().toLanguageTag() }.getOrDefault("")
    }
}
