/*
OpenDroidChat — System TTS controller
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * 系统 TTS 的薄封装：初始化状态机 + 分句朗读 + 播放进度 + 音频焦点。
 *
 * 设计前提：TTS 是“锦上添花”，任何失败都不能影响聊天本身——
 * 初始化失败、找不到引擎、语言不支持、引擎不回调，统一通过
 * [unavailableEvents] 通知上层弹提示。
 *
 * HyperOS / MIUI 上的两个坑（都已处理）：
 * 1. 默认引擎可能是个坏掉的实现 → 失败后按反射到的引擎列表依次重试；
 * 2. 只有英文语音数据却在读中文 → 不再“降级成英文嗓音”，直接判定不可用。
 */
class TtsController(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private enum class InitState { NotStarted, Initializing, Ready, Failed }

    private var initState = InitState.NotStarted
    private var tts: TextToSpeech? = null
    private var focusRequest: AudioFocusRequest? = null
    private var pendingMessageId = -1L
    private var pendingSentences: List<String> = emptyList()

    private val triedEngines = mutableSetOf<String>()
    private var engineAttempts = 0
    private var initTimeout: Runnable? = null

    private val readyCallbacks = mutableListOf<() -> Unit>()
    private val failedCallbacks = mutableListOf<() -> Unit>()

    /** 正在朗读的消息 id；null 表示没有在朗读 */
    private val _speakingMessageId = MutableStateFlow<Long?>(null)
    val speakingMessageId: StateFlow<Long?> = _speakingMessageId.asStateFlow()

    /** TTS 不可用（没引擎 / 初始化失败 / 语言缺失 / 朗读失败），上层据此弹 Snackbar */
    private val _unavailableEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val unavailableEvents: Flow<Unit> = _unavailableEvents

    /**
     * 朗读一条消息。
     *
     * 会先把 Markdown 转成口语文本并分句，再逐句排队；
     * 任何一步失败都会发一次 unavailable 事件。
     */
    fun speak(messageId: Long, markdown: String, rate: Float = 1f) {
        val codeBlockNote = appContext.getString(com.hoeteam.opendroidchat.R.string.tts_code_block_note)
        val sentences = TtsText.splitSentences(TtsText.toSpeechText(markdown, codeBlockNote))
        if (sentences.isEmpty()) return

        ensureTts(
            onReady = {
                val engine = tts
                if (engine == null) {
                    _unavailableEvents.tryEmit(Unit)
                    return@ensureTts
                }
                if (!applyLanguage(engine, sentences.joinToString(" "))) {
                    Log.w(TAG, "no usable voice for this text")
                    _unavailableEvents.tryEmit(Unit)
                    return@ensureTts
                }

                runCatching { engine.stop() }
                pendingMessageId = messageId
                pendingSentences = sentences
                runCatching { engine.setSpeechRate(rate) }
                requestFocus()
                _speakingMessageId.value = messageId

                var ok = true
                sentences.forEachIndexed { index, sentence ->
                    val result = runCatching {
                        engine.speak(
                            sentence,
                            if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                            null,
                            utteranceId(messageId, index)
                        )
                    }.getOrDefault(TextToSpeech.ERROR)
                    if (result != TextToSpeech.SUCCESS) ok = false
                }
                if (!ok) {
                    Log.w(TAG, "speak() returned error")
                    fail()
                }
            },
            onUnavailable = { _unavailableEvents.tryEmit(Unit) }
        )
    }

    /** 停止朗读并释放焦点 */
    fun stop() {
        runCatching { tts?.stop() }
        pendingSentences = emptyList()
        pendingMessageId = -1L
        _speakingMessageId.value = null
        abandonFocus()
    }

    /** ViewModel 销毁时调用 */
    fun shutdown() {
        stop()
        cancelInitTimeout()
        runCatching { tts?.shutdown() }
        tts = null
        initState = InitState.NotStarted
    }

    private fun ensureTts(onReady: () -> Unit, onUnavailable: () -> Unit) {
        when (initState) {
            InitState.Ready -> onReady()
            InitState.Failed -> onUnavailable()
            InitState.Initializing -> {
                readyCallbacks += onReady
                failedCallbacks += onUnavailable
            }

            InitState.NotStarted -> {
                initState = InitState.Initializing
                readyCallbacks += onReady
                failedCallbacks += onUnavailable
                startEngineInit(enginePackage = null)
            }
        }
    }

    /** 尝试用指定引擎初始化；package 为 null 表示用系统默认引擎 */
    private fun startEngineInit(enginePackage: String?) {
        engineAttempts += 1
        triedEngines += enginePackage ?: DEFAULT_ENGINE_KEY
        scheduleInitTimeout()

        val created = runCatching {
            if (enginePackage == null) {
                TextToSpeech(appContext) { status -> handleInit(status) }
            } else {
                TextToSpeech(appContext, { status -> handleInit(status) }, enginePackage)
            }
        }.getOrNull()

        tts = created
        if (created == null) {
            Log.w(TAG, "TextToSpeech() threw for engine=$enginePackage")
            cancelInitTimeout()
            tryNextEngineOrFail()
        }
    }

    private fun handleInit(status: Int) {
        // 超时已判失败、或已经换到别的引擎时，迟到的回调直接忽略
        if (initState != InitState.Initializing) return
        cancelInitTimeout()

        val engine = tts
        if (status == TextToSpeech.SUCCESS && engine != null) {
            Log.d(TAG, "engine ready: ${runCatching { engine.defaultEngine }.getOrNull()}")
            initState = InitState.Ready
            runCatching { engine.setOnUtteranceProgressListener(progressListener) }
            readyCallbacks.toList().forEach { it() }
            readyCallbacks.clear()
            failedCallbacks.clear()
        } else {
            Log.w(TAG, "init failed: status=$status engine=${runCatching { engine?.defaultEngine }.getOrNull()}")
            runCatching { engine?.shutdown() }
            tts = null
            tryNextEngineOrFail()
        }
    }

    /** 默认引擎不行就换下一个系统里真实存在的引擎，最多试 [MAX_ENGINE_ATTEMPTS] 次 */
    private fun tryNextEngineOrFail() {
        if (initState == InitState.Failed) return
        if (engineAttempts < MAX_ENGINE_ATTEMPTS) {
            val next = findNextEnginePackage()
            if (next != null) {
                startEngineInit(next)
                return
            }
        }
        initState = InitState.Failed
        cancelInitTimeout()
        failedCallbacks.toList().forEach { it() }
        readyCallbacks.clear()
        failedCallbacks.clear()
    }

    private fun findNextEnginePackage(): String? {
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val services = runCatching {
            appContext.packageManager.queryIntentServices(intent, 0)
        }.getOrNull().orEmpty()
        return services
            .mapNotNull { it.serviceInfo?.packageName }
            .distinct()
            .firstOrNull { it !in triedEngines }
    }

    private fun scheduleInitTimeout() {
        cancelInitTimeout()
        initTimeout = Runnable {
            if (initState == InitState.Initializing) {
                Log.w(TAG, "init timed out")
                runCatching { tts?.shutdown() }
                tts = null
                tryNextEngineOrFail()
            }
        }.also { mainHandler.postDelayed(it, INIT_TIMEOUT_MS) }
    }

    private fun cancelInitTimeout() {
        initTimeout?.let { mainHandler.removeCallbacks(it) }
        initTimeout = null
    }

    /**
     * 按正文内容选语言：中英混排时只要出现汉字就按中文播。
     *
     * 中文正文**不做英文降级**：用英文嗓音读中文只会得到一串听不懂的音节，
     * 甚至完全无声——那比直接告诉用户"当前无法使用TTS"更糟。
     */
    private fun applyLanguage(engine: TextToSpeech, sample: String): Boolean {
        val hasChinese = sample.any { it.code in 0x4E00..0x9FFF }
        val preferred = if (hasChinese) Locale.CHINA else Locale.getDefault()
        val result = runCatching { engine.setLanguage(preferred) }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "language unavailable: $preferred (result=$result)")
            return false
        }
        return true
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            val id = utteranceId ?: return
            val messageId = id.substringBefore('#').toLongOrNull() ?: return
            val index = id.substringAfter('#').toIntOrNull() ?: return
            if (messageId != pendingMessageId) return
            // 最后一句读完才真正结束
            if (index >= pendingSentences.lastIndex) stop()
        }

        @Deprecated("Old API shape, kept for engines that still call it")
        override fun onError(utteranceId: String?) {
            Log.w(TAG, "utterance error: $utteranceId")
            fail()
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            Log.w(TAG, "utterance error: $utteranceId code=$errorCode")
            fail()
        }
    }

    private fun fail() {
        runCatching { tts?.stop() }
        pendingSentences = emptyList()
        pendingMessageId = -1L
        _speakingMessageId.value = null
        abandonFocus()
        _unavailableEvents.tryEmit(Unit)
    }

    private fun utteranceId(messageId: Long, index: Int): String = "$messageId#$index"

    private fun requestFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener { }
                    .build()
                focusRequest = request
                manager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = focusRequest
                if (request != null) manager.abandonAudioFocusRequest(request)
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(null)
            }
        }
        focusRequest = null
    }

    private companion object {
        const val TAG = "TTS"

        /** 单次引擎初始化最长等待时间 */
        const val INIT_TIMEOUT_MS = 4_000L

        /** 最多试几个引擎（默认引擎 + 后备） */
        const val MAX_ENGINE_ATTEMPTS = 3

        const val DEFAULT_ENGINE_KEY = "<default>"
    }
}
