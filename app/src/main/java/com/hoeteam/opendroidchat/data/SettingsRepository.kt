/*
OpenDroidChat Settings Repository
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey

// DataStore 实例 (在 Context 扩展属性中定义)
val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 设置仓库的进程级单例。
 *
 * DataStore 本身是单例，但每次 new SettingsRepository 都会新建
 * KeyStoreEncryptionUtil（读取 Android Keystore 很慢），并且各自持有一份
 * JSON 缓存。MainActivity、各个 ViewModel、设置页过去都各自 new 一份，
 * 冷启动时会重复初始化解密组件，拖慢启动与首次渲染。
 */
object SettingsRepositoryProvider {
    @Volatile
    private var instance: SettingsRepository? = null

    fun get(context: Context): SettingsRepository =
        instance ?: synchronized(this) {
            instance ?: SettingsRepository(context.applicationContext).also { instance = it }
        }
}

class SettingsRepository private constructor(context: Context) {

    constructor(context: Context, unused: Unit = Unit) : this(context.applicationContext)

    /** 统一的获取入口：优先使用进程级单例 */
    companion object {
        fun get(context: Context): SettingsRepository = SettingsRepositoryProvider.get(context)

        /**
         * 滑动速度的默认值（dp/s）。
         *
         * 档位已经整体上移过两版：现在"正常"档就是最初被嫌慢的那一档的两倍多。
         */
        const val DEFAULT_SCROLL_FLING_SPEED = 6000

        /**
         * 可选档位（dp/s），设置页按这个顺序展示：
         * 慢 4000 / 正常 6000 / 快速 9000 / 极快 14000。
         *
         * 参考：3x 屏上一次普通快甩约 6000–12000px/s（≈2000–4000dp/s），
         * 所以这里四档都至少不会比系统原生甩动更短；"快速/极快"基本等于不限制，
         * 只有在极用力的甩动时才会被压一点。
         */
        val SCROLL_FLING_SPEED_OPTIONS = listOf(4000, 6000, 9000, 14000)

        /** 上下文预算默认值（字符）；与 ContextWindow 的默认预算保持一致 */
        const val DEFAULT_CONTEXT_BUDGET = 24_000

        /** 上下文预算的常规上限（字符）：2M（= 2048K） */
        const val MAX_CONTEXT_BUDGET_CHARS = 2_048_000

        /** 危险区域开启"更大预算"后的上限（字符） */
        const val MAX_CONTEXT_BUDGET_CHARS_LARGE = 20_000_000

        /** 上下文预算下限（字符）：输入框不允许空值，至少 1K */
        const val MIN_CONTEXT_BUDGET_CHARS = 1_000
    }

    private val appContext: Context = context.applicationContext

    private val dataStore = context.dataStore

    // 实例化加密工具
    private val encryptionUtil = KeyStoreEncryptionUtil()

    private object PreferencesKeys {
        val MODELS_LIST = stringPreferencesKey("llm_models_list")
        val CURRENT_MODEL_ID = stringPreferencesKey("current_model_id")
        // 旧版布尔开关：只用于迁移，新代码不再写入
        val DARK_THEME_ENABLED = booleanPreferencesKey("dark_theme_enabled")

        // 新版主题模式：SYSTEM / LIGHT / DARK / OLED_DARK
        val THEME_MODE = stringPreferencesKey("theme_mode")



        // 单次请求的上下文字符预算；是否启用由下面的开关决定
        val CONTEXT_BUDGET = intPreferencesKey("context_budget")

        // 旧的启用开关（迁移用）：现在换成危险区域里的"不启用"
        val CONTEXT_BUDGET_ENABLED = booleanPreferencesKey("context_budget_enabled")

        // 危险区域：不启用上下文预算（默认关闭 = 预算启用）
        val CONTEXT_BUDGET_DISABLED = booleanPreferencesKey("context_budget_disabled")

        // 危险区域：允许更大的上下文预算（默认关闭）
        val CONTEXT_BUDGET_LARGE = booleanPreferencesKey("context_budget_large")
        val AUTO_UPDATE_CHECK = booleanPreferencesKey("auto_update_check")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val MCP_SERVERS_LIST = stringPreferencesKey("mcp_servers_list")
        val ACTIVE_CONVERSATION_ID = stringPreferencesKey("active_conversation_id")
        val RESUME_LAST_CONVERSATION = booleanPreferencesKey("resume_last_conversation")
        val LEGAL_ACCEPTED = booleanPreferencesKey("legal_accepted")
        // 危险区域：默认全部关闭
        val ALLOW_INSECURE_HTTP = booleanPreferencesKey("allow_insecure_http")
        val UNLIMITED_UPLOAD = booleanPreferencesKey("unlimited_upload")
        // 聊天列表的惯性甩动速度上限（dp/s）
        val SCROLL_FLING_SPEED = intPreferencesKey("scroll_fling_speed")

        // 设置页"自定义您的隐私"提示条是否已被关闭
        val PRIVACY_TIP_DISMISSED = booleanPreferencesKey("privacy_tip_dismissed")

        // BLACK 模式：默认关闭；子项默认开启（只有总开关打开时才生效）
        val BLACK_MODE = booleanPreferencesKey("black_mode")
        val BLACK_MODE_SCREEN = booleanPreferencesKey("black_mode_screen")
        val BLACK_MODE_CLIPBOARD = booleanPreferencesKey("black_mode_clipboard")

        // 程序功能开关：默认全部启用，关闭后隐藏对应入口
        val FEATURE_TTS = booleanPreferencesKey("feature_tts")
        val FEATURE_STT = booleanPreferencesKey("feature_stt")
        val FEATURE_ATTACHMENTS = booleanPreferencesKey("feature_attachments")
    }

    private val gson = Gson()
    private val listType = object : TypeToken<List<LlmModel>>() {}.type
    private val mcpServerListType = object : TypeToken<List<McpServer>>() {}.type

    // 内存缓存：缓存解密后的模型列表，避免重复解析 JSON 和解密 API Key
    @Volatile
    private var cachedDecryptedModels: List<LlmModel>? = null

    // 内存缓存：当前的模型 ID（用于快速判断是否变化）
    @Volatile
    private var lastRawJson: String? = null

    // 内存缓存：MCP 服务器列表（同样用于避免重复解密）
    @Volatile
    private var lastMcpJson: String? = null

    @Volatile
    private var cachedMcpServers: List<McpServer>? = null

    // 1. 模型列表 Flow (READ: 从 DataStore 读取后 -> 解密 API Key)
    //    增加内存缓存，避免重复解密
    //
    //    distinctUntilChanged 是关键：DataStore 每次写入（包括只改了一个无关的
    //    布尔开关）都会重新发送整份 Preferences。如果下游不去重，所有依赖的
    //    Flow 都会重发数据、重新解密与反序列化，表现为全局卡顿。
    val allModelsFlow: Flow<List<LlmModel>> = dataStore.data.map { preferences ->
        val jsonString = preferences[PreferencesKeys.MODELS_LIST] ?: "[]"

        // 如果 JSON 未变化且已有缓存，直接返回缓存结果
        if (jsonString == lastRawJson && cachedDecryptedModels != null) {
            return@map cachedDecryptedModels!!
        }

        // 更新缓存标记
        lastRawJson = jsonString

        // 从 JSON 字符串解析出包含加密/占位符 key 的 LlmModel 列表
        val modelsToDecrypt = gson.fromJson<List<LlmModel>>(jsonString, listType) ?: emptyList()

        // 遍历列表，解密 API Key
        val decryptedModels = modelsToDecrypt.map { model ->
            // 检查是否有加密标记（apiKey 可能为 null：异常/旧数据）
            if (model.apiKey?.startsWith("encrypted:") == true) {
                try {
                    val storageString = model.apiKey!!.substringAfter("encrypted:")
                    val wrapper = storageString.toCiphertextWrapper()
                    val decryptedKey = encryptionUtil.decrypt(wrapper)

                    // 返回一个包含解密后 key 的新模型实例 (供应用内部使用)
                    model.copy(apiKey = decryptedKey)
                } catch (e: Exception) {
                    // 解密失败（Keystore 错误、密钥损坏等）
                    model.copy(apiKey = "", name = model.name + " (Key Decryption Failed)")
                }
            } else {
                // 如果没有加密标记，出于安全考虑，返回空 Key
                model.copy(apiKey = "", name = model.name + " (Key Storage Invalid)")
            }
        }

        // 写入内存缓存
        cachedDecryptedModels = decryptedModels
        decryptedModels
    }.distinctUntilChanged()

    /** 当前模型 ID，单独暴露给 combine 使用，避免重复 map */
    private val currentModelIdFlow: Flow<String?> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CURRENT_MODEL_ID]
    }.distinctUntilChanged()

    // 2. 当前选中的模型 Flow (使用缓存优化)
    val currentModelFlow: Flow<LlmModel?> = combine(
        allModelsFlow,
        currentModelIdFlow
    ) { models, currentId ->
        if (models.isEmpty()) {
            null
        } else {
            models.find { it.id == currentId } ?: models.firstOrNull()
        }
    }.distinctUntilChanged()

    // 3. 设置当前使用的模型 ID
    suspend fun setCurrentModel(modelId: String) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CURRENT_MODEL_ID] = modelId
        }
    }

    // ==================== 上下文预算 ====================

    /**
     * 单次请求携带的历史字符预算。
     *
     * 老版本用 0 表示"不限制"，现在改成独立的开关，这里把 0 迁移成默认值，
     * 避免升级后预算直接变成 0 而被当成"极小预算"。
     */
    val contextBudgetFlow: Flow<Int> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CONTEXT_BUDGET]
            ?.takeIf { it > 0 }
            ?: DEFAULT_CONTEXT_BUDGET
    }.distinctUntilChanged()

    /** 危险区域：是否"不启用上下文预算"（默认关闭） */
    val contextBudgetDisabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CONTEXT_BUDGET_DISABLED]
            ?: (preferences[PreferencesKeys.CONTEXT_BUDGET_ENABLED] == false)
    }.distinctUntilChanged()

    /** 是否启用上下文预算（= 没有开启"不启用"） */
    val contextBudgetEnabledFlow: Flow<Boolean> = contextBudgetDisabledFlow
        .map { !it }
        .distinctUntilChanged()

    /** 危险区域：是否允许更大（超过 2M 字符）的预算 */
    val contextBudgetLargeFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CONTEXT_BUDGET_LARGE] ?: false
    }.distinctUntilChanged()

    suspend fun setContextBudget(chars: Int) {
        dataStore.edit { preferences ->
            val large = preferences[PreferencesKeys.CONTEXT_BUDGET_LARGE] ?: false
            val max = if (large) MAX_CONTEXT_BUDGET_CHARS_LARGE else MAX_CONTEXT_BUDGET_CHARS
            preferences[PreferencesKeys.CONTEXT_BUDGET] = chars.coerceIn(MIN_CONTEXT_BUDGET_CHARS, max)
        }
    }

    suspend fun setContextBudgetDisabled(disabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CONTEXT_BUDGET_DISABLED] = disabled
        }
    }

    suspend fun setContextBudgetLarge(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CONTEXT_BUDGET_LARGE] = enabled
            // 关掉"更大的预算"时，把已存的超限值收回到常规上限，避免留着一个用不了的值
            if (!enabled) {
                val current = preferences[PreferencesKeys.CONTEXT_BUDGET] ?: DEFAULT_CONTEXT_BUDGET
                if (current > MAX_CONTEXT_BUDGET_CHARS) {
                    preferences[PreferencesKeys.CONTEXT_BUDGET] = MAX_CONTEXT_BUDGET_CHARS
                }
            }
        }
    }

    // ==================== 主题模式 ====================

    /**
     * 6. 主题模式 Flow。
     *
     * 新的存储键是字符串；没有值时回落到旧的布尔开关做一次迁移：
     * 从没拨过开关（旧键不存在）→ 跟随系统，拨过开/关 → 深色 / 浅色，
     * 保证老用户升级后外观不变。
     */
    val themeModeFlow: Flow<ThemeMode> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.THEME_MODE]
            ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
            ?: when (preferences[PreferencesKeys.DARK_THEME_ENABLED]) {
                true -> ThemeMode.DARK
                false -> ThemeMode.LIGHT
                null -> ThemeMode.SYSTEM
            }
    }.distinctUntilChanged()

    // 7. 设置主题模式
    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME_MODE] = mode.name
        }
    }

    // ==================== 自动更新检查设置 ====================

    // 8. 自动更新检查开关 Flow（默认开启）
    val autoUpdateCheckFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_UPDATE_CHECK] ?: true
    }.distinctUntilChanged()

    // 9. 设置自动更新检查
    suspend fun setAutoUpdateCheck(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_UPDATE_CHECK] = enabled
        }
    }

    // ==================== 应用语言设置 ====================

    // 10. 应用语言 Flow（默认空字符串表示跟随系统）
    val appLanguageFlow: Flow<String> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.APP_LANGUAGE] ?: ""
    }.distinctUntilChanged()

    // 11. 设置应用语言
    suspend fun setAppLanguage(languageCode: String) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.APP_LANGUAGE] = languageCode
        }
    }

    // ==================== MCP 服务器设置 ====================

    // 12. MCP 服务器列表 Flow (READ: 读取后解密 API Key)
    val mcpServersFlow: Flow<List<McpServer>> = dataStore.data.map { preferences ->
        // 与模型列表同理：JSON 没变就不再重复解密
        val jsonString = preferences[PreferencesKeys.MCP_SERVERS_LIST] ?: "[]"
        if (jsonString == lastMcpJson && cachedMcpServers != null) {
            return@map cachedMcpServers!!
        }
        lastMcpJson = jsonString
        val servers = gson.fromJson<List<McpServer>>(jsonString, mcpServerListType) ?: emptyList()
        val decryptedServers = servers.map { server ->
            // 检查是否有加密标记（apiKey 可能为 null：旧数据未包含该字段）
            if (server.apiKey?.startsWith("encrypted:") == true) {
                try {
                    val storageString = server.apiKey!!.substringAfter("encrypted:")
                    val wrapper = storageString.toCiphertextWrapper()
                    server.copy(apiKey = encryptionUtil.decrypt(wrapper))
                } catch (e: Exception) {
                    server.copy(apiKey = "")
                }
            } else {
                // 未加密的 Key 出于安全考虑不返回明文
                server.copy(apiKey = "")
            }
        }
        cachedMcpServers = decryptedServers
        decryptedServers
    }.distinctUntilChanged()

    // 13. 添加或更新 MCP 服务器
    suspend fun addOrUpdateMcpServer(server: McpServer) {
        mcpServersFlow.firstOrNull()?.let { currentServers ->
            val updatedList = currentServers
                .filter { it.id != server.id }
                .toMutableList()
            updatedList.add(server)
            saveMcpServersList(updatedList)
        }
    }

    // 14. 删除 MCP 服务器
    suspend fun deleteMcpServer(server: McpServer) {
        mcpServersFlow.firstOrNull()?.let { currentServers ->
            val updatedList = currentServers.filter { it.id != server.id }
            saveMcpServersList(updatedList)
        }
    }

    // 15. 更新某个 MCP 服务器的启用状态
    suspend fun setMcpServerEnabled(serverId: String, enabled: Boolean) {
        mcpServersFlow.firstOrNull()?.let { currentServers ->
            val updatedList = currentServers.map { server ->
                if (server.id == serverId) server.copy(enabled = enabled) else server
            }
            saveMcpServersList(updatedList)
        }
    }

    // 内部函数：保存整个 MCP 服务器列表 (WRITE: 加密 API Key 后保存)
    private suspend fun saveMcpServersList(servers: List<McpServer>) {
        // 在后台线程执行加密操作
        withContext(Dispatchers.Default) {
            val serversToSave = servers.map { server ->
                val key = server.apiKey.orEmpty()
                if (key.isNotEmpty()) {
                    // 只有当传入的是明文（没有 "encrypted:" 前缀）时才进行加密
                    if (!key.startsWith("encrypted:")) {
                        try {
                            val wrapper = encryptionUtil.encrypt(key)
                            server.copy(apiKey = "encrypted:${wrapper.toStorageString()}")
                        } catch (e: Exception) {
                            server.copy(apiKey = "")
                        }
                    } else {
                        server // 已经加密的直接使用
                    }
                } else {
                    server.copy(apiKey = "") // Key 为空时，清空
                }
            }

            dataStore.edit { preferences ->
                val jsonString = gson.toJson(serversToSave)
                preferences[PreferencesKeys.MCP_SERVERS_LIST] = jsonString
            }
        }
    }

    // 4. 添加新模型 (或更新现有模型)
    suspend fun addOrUpdateModel(newModel: LlmModel) {
        // 先获取明文列表
        allModelsFlow.firstOrNull()?.let { currentModels ->
            val updatedList = currentModels
                // 确保要更新的模型传入的是未加密的明文 Key
                .filter { it.id != newModel.id }
                .toMutableList()
            updatedList.add(newModel)
            saveModelsList(updatedList)
        }
    }

    // 5. 删除模型
    suspend fun deleteModel(model: LlmModel) {
        allModelsFlow.firstOrNull()?.let { currentModels ->
            val updatedList = currentModels.filter { it.id != model.id }
            saveModelsList(updatedList)
        }
    }

    // 内部函数：保存整个模型列表 (WRITE: 必须加密 API Key 后 -> 保存到 DataStore)
    private suspend fun saveModelsList(models: List<LlmModel>) {
        // 在后台线程执行加密操作
        withContext(Dispatchers.Default) {
            // 遍历列表，加密 API Key
            val modelsToSave = models.map { model ->
                val key = model.apiKey.orEmpty()
                if (key.isNotEmpty()) {
                    // 只有当传入的 Key 是明文时（没有 "encrypted:" 前缀）才进行加密
                    if (!key.startsWith("encrypted:")) {
                        try {
                            val wrapper = encryptionUtil.encrypt(key)
                            val storageString = wrapper.toStorageString()

                            // 存储加密后的 key，并加上前缀标记
                            model.copy(apiKey = "encrypted:$storageString")
                        } catch (e: Exception) {
                            // 加密失败，不保存 key
                            model.copy(apiKey = "")
                        }
                    } else {
                        model // 已经加密的直接使用
                    }
                } else {
                    model.copy(apiKey = "") // Key 为空时，清空
                }
            }

            // 序列化并保存到 DataStore
            dataStore.edit { preferences ->
                val jsonString = gson.toJson(modelsToSave)
                preferences[PreferencesKeys.MODELS_LIST] = jsonString
            }
        }
    }

    // ==================== 历史对话 ====================

    // 16. 当前打开的会话 ID Flow（null 表示当前是未保存的新对话）
    //     记录它可以让应用在冷启动后自动恢复上次的对话
    val activeConversationIdFlow: Flow<String?> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.ACTIVE_CONVERSATION_ID]
    }.distinctUntilChanged()

    // 17. 记住/清除当前会话 ID
    suspend fun setActiveConversationId(conversationId: String?) {
        dataStore.edit { preferences ->
            if (conversationId.isNullOrBlank()) {
                preferences.remove(PreferencesKeys.ACTIVE_CONVERSATION_ID)
            } else {
                preferences[PreferencesKeys.ACTIVE_CONVERSATION_ID] = conversationId
            }
        }
    }

    // ==================== 启动行为 ====================

    // 18. 启动时是否恢复上次对话 Flow（默认 false：每次启动都从新对话开始）
    val resumeLastConversationFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.RESUME_LAST_CONVERSATION] ?: false
    }.distinctUntilChanged()

    // 19. 设置启动时是否恢复上次对话
    suspend fun setResumeLastConversation(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.RESUME_LAST_CONVERSATION] = enabled
        }
    }

    // ==================== 法律条款同意 ====================

    // 20. 是否已同意法律与隐私政策（缺失时视为未同意）
    val legalAcceptedFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.LEGAL_ACCEPTED] ?: false
    }.distinctUntilChanged()

    // 21. 记录用户已同意法律条款
    suspend fun setLegalAccepted(accepted: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LEGAL_ACCEPTED] = accepted
        }
    }

    // ==================== 危险区域 ====================

    // 22. 是否允许 http:// 明文连接（默认关闭）
    val allowInsecureHttpFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.ALLOW_INSECURE_HTTP] ?: false
    }.distinctUntilChanged()

    suspend fun setAllowInsecureHttp(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ALLOW_INSECURE_HTTP] = enabled
        }
    }

    // 22.5 聊天列表的惯性甩动速度上限（dp/s）
    //
    // 读取时顺便做一次"档位迁移"：旧版本存过 1200/1800 这类已经不在档位表里的值，
    // 直接沿用会让选择的显示与实际速度对不上，这里统一回落到默认档。
    val scrollFlingSpeedFlow: Flow<Int> = dataStore.data.map { preferences ->
        val stored = preferences[PreferencesKeys.SCROLL_FLING_SPEED]
        if (stored != null && stored in SCROLL_FLING_SPEED_OPTIONS) {
            stored
        } else {
            DEFAULT_SCROLL_FLING_SPEED
        }
    }.distinctUntilChanged()

    suspend fun setScrollFlingSpeed(dpPerSecond: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SCROLL_FLING_SPEED] =
                dpPerSecond.coerceIn(2000, 20000)
        }
    }

    // 22.9 设置页隐私提示条（默认显示，关闭后不再出现）
    val privacyTipDismissedFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PRIVACY_TIP_DISMISSED] ?: false
    }.distinctUntilChanged()

    suspend fun setPrivacyTipDismissed(dismissed: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.PRIVACY_TIP_DISMISSED] = dismissed }
    }

    // 23. BLACK 模式（默认关闭）
    val blackModeEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.BLACK_MODE] ?: false
    }.distinctUntilChanged()

    suspend fun setBlackModeEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.BLACK_MODE] = enabled }
    }

    /** 禁止截屏 / 录屏 / 屏幕共享（同一个 Window 标志，因此合并为一项） */
    val blackModeScreenFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.BLACK_MODE_SCREEN] ?: true
    }.distinctUntilChanged()

    suspend fun setBlackModeScreen(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.BLACK_MODE_SCREEN] = enabled }
    }

    /** 禁止剪贴板（本程序不写入、不读取） */
    val blackModeClipboardFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.BLACK_MODE_CLIPBOARD] ?: true
    }.distinctUntilChanged()

    suspend fun setBlackModeClipboard(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.BLACK_MODE_CLIPBOARD] = enabled }
    }

    /** 实际生效的截屏保护：总开关 + 子项都打开 */
    val screenProtectionActiveFlow: Flow<Boolean> =
        combine(blackModeEnabledFlow, blackModeScreenFlow) { enabled, screen -> enabled && screen }

    /** 实际生效的剪贴板限制 */
    val clipboardBlockedFlow: Flow<Boolean> =
        combine(blackModeEnabledFlow, blackModeClipboardFlow) { enabled, blocked -> enabled && blocked }

    // 24. 程序功能开关（默认全部开启）
    val ttsEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.FEATURE_TTS] ?: true
    }.distinctUntilChanged()

    suspend fun setTtsEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.FEATURE_TTS] = enabled }
    }

    val sttEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.FEATURE_STT] ?: true
    }.distinctUntilChanged()

    suspend fun setSttEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.FEATURE_STT] = enabled }
    }

    val attachmentsEnabledFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.FEATURE_ATTACHMENTS] ?: true
    }.distinctUntilChanged()

    suspend fun setAttachmentsEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[PreferencesKeys.FEATURE_ATTACHMENTS] = enabled }
    }

    // 24. 是否取消上传文件的大小限制（默认关闭）
    val unlimitedUploadFlow: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[PreferencesKeys.UNLIMITED_UPLOAD] ?: false
    }.distinctUntilChanged()

    suspend fun setUnlimitedUpload(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.UNLIMITED_UPLOAD] = enabled
        }
    }
}

