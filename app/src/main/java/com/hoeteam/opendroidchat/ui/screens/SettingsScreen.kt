/*
OpenDroidChat Settings Screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.SettingsRepository
import com.hoeteam.opendroidchat.data.UpdateManager
import com.hoeteam.opendroidchat.ui.components.AppTextField
import com.hoeteam.opendroidchat.data.ThemeMode
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.network.VersionType
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.platform.LocalConfiguration
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.core.os.LocaleListCompat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: ChatViewModel,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onNavigateToAbout: () -> Unit,
    onNavigateToPermissions: () -> Unit,
    onNavigateToImport: () -> Unit,
    onNavigateToFeatures: () -> Unit,
    onNavigateToBlackMode: () -> Unit,
    onNavigateToChat: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateManager = remember { UpdateManager(context) }
    val settingsRepository = remember { SettingsRepository.get(context) }
    val currentVersionType by remember { mutableStateOf(updateManager.getCurrentVersionType()) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    // 自动更新检查开关
    val autoUpdateCheck by settingsRepository.autoUpdateCheckFlow.collectAsState(initial = true)

    // 启动时是否恢复上次对话（默认关闭，即每次启动都是新对话）
    val resumeLastConversation by settingsRepository.resumeLastConversationFlow.collectAsState(initial = false)

    // 聊天列表的惯性甩动速度（dp/s），默认取仓库里的默认值
    val scrollFlingSpeed by settingsRepository.scrollFlingSpeedFlow.collectAsState(
        initial = SettingsRepository.DEFAULT_SCROLL_FLING_SPEED
    )
    var showScrollSpeedDialog by remember { mutableStateOf(false) }
    var showThemeModeDialog by remember { mutableStateOf(false) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var budgetDraft by remember { mutableStateOf("") }
    var budgetUnitMega by remember { mutableStateOf(false) }


    val contextBudget by settingsRepository.contextBudgetFlow.collectAsState(
        initial = SettingsRepository.DEFAULT_CONTEXT_BUDGET
    )
    val contextBudgetEnabled by settingsRepository.contextBudgetEnabledFlow.collectAsState(
        initial = true
    )
    val contextBudgetLarge by settingsRepository.contextBudgetLargeFlow.collectAsState(
        initial = false
    )
    val contextBudgetDisabled by settingsRepository.contextBudgetDisabledFlow.collectAsState(
        initial = false
    )

    // 危险区域开关（默认关闭）
    val allowInsecureHttp by settingsRepository.allowInsecureHttpFlow.collectAsState(initial = false)
    // 文件与图片功能是否启用：关闭后隐藏上传大小开关，但保留其取值
    val attachmentsEnabled by settingsRepository.attachmentsEnabledFlow.collectAsState(initial = true)
    // BLACK 模式总开关：打开后才显示"自定义"入口
    val blackModeEnabled by settingsRepository.blackModeEnabledFlow.collectAsState(initial = false)
    // 顶部隐私提示条：关闭后不再出现
    val privacyTipDismissed by settingsRepository.privacyTipDismissedFlow.collectAsState(initial = false)
    val scrollState = rememberScrollState()
    // "权限和隐私"分组在滚动内容里的偏移，提示条点击后滚到这里
    var privacySectionOffset by remember { mutableIntStateOf(0) }
    val unlimitedUpload by settingsRepository.unlimitedUploadFlow.collectAsState(initial = false)
    var pendingDangerSetting by remember { mutableStateOf<DangerSetting?>(null) }

    // 应用语言
    val appLanguage by settingsRepository.appLanguageFlow.collectAsState(initial = "")
    var showLanguageDialog by remember { mutableStateOf(false) }

    // 语言选项
    val languageOptions = listOf(
        "" to stringResource(R.string.settings_language_follow_system),
        "zh-CN" to stringResource(R.string.settings_language_zh_cn),
        "zh-TW" to stringResource(R.string.settings_language_zh_tw),
        "en" to stringResource(R.string.settings_language_en)
    )

    // 获取当前语言显示名称
    val currentLanguageDisplay = remember(appLanguage) {
        languageOptions.find { it.first == appLanguage }?.second
            ?: languageOptions[0].second
    }

    fun getWarningText(): String? {
        return when (currentVersionType) {
            VersionType.NIGHTLY -> context.getString(R.string.settings_warning_nightly)
            VersionType.BETA -> context.getString(R.string.settings_warning_beta)
            VersionType.STABLE -> null
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            val backgroundColor = MaterialTheme.colorScheme.surface

            // 配置完全配平的 containerColor，并消除默认的不安全 windowInsets 边距
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.settings_title),
                        letterSpacing = (-0.2).sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back)
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = backgroundColor,
                    scrolledContainerColor = backgroundColor,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(bottom = 24.dp)
        ) {
            val warningText = getWarningText()
            if (warningText != null) {
                // M3E 表现力警告容器：高对比度、大圆角
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    tonalElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(20.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            text = warningText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            lineHeight = 20.sp
                        )
                    }
                }
            }

            if (!privacyTipDismissed) {
                PrivacyTipBanner(
                    onGo = {
                        scope.launch {
                            scrollState.animateScrollTo(privacySectionOffset.coerceAtLeast(0))
                        }
                    },
                    onDismiss = {
                        scope.launch { settingsRepository.setPrivacyTipDismissed(true) }
                    }
                )
            }

            // ===== 通用设置 =====
            SettingsGroup(
                title = stringResource(R.string.settings_section_general),
                dividerVisible = true
            ) {
                SettingsListItem(
                    headline = stringResource(R.string.settings_theme_mode),
                    subhead = themeModeLabel(themeMode),
                    icon = Icons.Filled.DarkMode,
                    onClick = { showThemeModeDialog = true },
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                SettingsListItem(
                    headline = stringResource(R.string.settings_context_budget),
                    subhead = if (contextBudgetEnabled) {
                        contextBudgetLabel(contextBudget)
                    } else {
                        stringResource(R.string.context_budget_disabled)
                    },
                    icon = Icons.Filled.DataUsage,
                    onClick = {
                        val chars = contextBudget
                        when {
                            chars <= 0 -> {
                                budgetDraft = ""
                                budgetUnitMega = false
                            }
                            chars % 1_000_000 == 0 -> {
                                budgetDraft = (chars / 1_000_000).toString()
                                budgetUnitMega = true
                            }
                            else -> {
                                budgetDraft = (chars / 1_000).toString()
                                budgetUnitMega = false
                            }
                        }
                        showBudgetDialog = true
                    },
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                SettingsListItem(
                    headline = stringResource(R.string.settings_resume_last_conversation),
                    subhead = stringResource(R.string.settings_resume_last_conversation_desc),
                    icon = Icons.Filled.History,
                    trailing = {
                        Switch(
                            checked = resumeLastConversation,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    settingsRepository.setResumeLastConversation(enabled)
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                )

                SettingsListItem(
                    headline = stringResource(R.string.settings_scroll_speed),
                    subhead = scrollSpeedLabel(scrollFlingSpeed),
                    icon = Icons.Filled.Speed,
                    onClick = { showScrollSpeedDialog = true },
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }

            // 外观模式选择
            if (showThemeModeDialog) {
                AlertDialog(
                    onDismissRequest = { showThemeModeDialog = false },
                    shape = RoundedCornerShape(24.dp),
                    title = {
                        Text(
                            text = stringResource(R.string.settings_theme_mode),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column {
                            THEME_MODE_OPTIONS.forEach { option ->
                                val selected = option == themeMode
                                val rowInteraction = remember { MutableInteractionSource() }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(
                                            interactionSource = rowInteraction,
                                            indication = null
                                        ) {
                                            showThemeModeDialog = false
                                            onThemeModeChange(option)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = themeModeLabel(option),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showThemeModeDialog = false }) {
                            Text(stringResource(R.string.update_dialog_cancel))
                        }
                    }
                )
            }

            // 上下文预算：数字 + 单位（K / M）
            if (showBudgetDialog) {
                AlertDialog(
                    onDismissRequest = { showBudgetDialog = false },
                    shape = RoundedCornerShape(24.dp),
                    title = {
                        Text(
                            text = stringResource(R.string.settings_context_budget),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AppTextField(
                                    value = budgetDraft,
                                    onValueChange = { raw ->
                                        // 只收数字，最多 4 位，避免填出天文数字
                                        budgetDraft = raw.filter { it.isDigit() }.take(4)
                                    },
                                    placeholder = "24",
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                BudgetUnitSelector(
                                    unitMega = budgetUnitMega,
                                    enabled = true,
                                    onSelect = { budgetUnitMega = it }
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            val maxChars = if (contextBudgetLarge) {
                                SettingsRepository.MAX_CONTEXT_BUDGET_CHARS_LARGE
                            } else {
                                SettingsRepository.MAX_CONTEXT_BUDGET_CHARS
                            }
                            val entered = (budgetDraft.toLongOrNull() ?: 0L) *
                                if (budgetUnitMega) 1_000_000L else 1_000L
                            val tooLarge = entered > maxChars
                            Text(
                                text = if (tooLarge) {
                                    stringResource(
                                        R.string.context_budget_hint_limit,
                                        contextBudgetLabel(maxChars)
                                    )
                                } else {
                                    stringResource(R.string.context_budget_hint)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (tooLarge) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    },
                    confirmButton = {
                        val maxChars = if (contextBudgetLarge) {
                            SettingsRepository.MAX_CONTEXT_BUDGET_CHARS_LARGE
                        } else {
                            SettingsRepository.MAX_CONTEXT_BUDGET_CHARS
                        }
                        val entered = (budgetDraft.toLongOrNull() ?: 0L) *
                            if (budgetUnitMega) 1_000_000L else 1_000L
                        TextButton(
                            // 输入框禁止空值，也不能超过当前档位的上限
                            enabled = budgetDraft.isNotBlank() && entered <= maxChars,
                            onClick = {
                                showBudgetDialog = false
                                scope.launch { settingsRepository.setContextBudget(entered.toInt()) }
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.history_rename_save),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showBudgetDialog = false }) {
                            Text(stringResource(R.string.update_dialog_cancel))
                        }
                    }
                )
            }

            // 滑动速度选择
            if (showScrollSpeedDialog) {
                AlertDialog(
                    onDismissRequest = { showScrollSpeedDialog = false },
                    shape = RoundedCornerShape(24.dp),
                    title = {
                        Text(
                            text = stringResource(R.string.settings_scroll_speed),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column {
                            SettingsRepository.SCROLL_FLING_SPEED_OPTIONS.forEach { option ->
                                val selected = option == scrollFlingSpeed
                                val rowInteraction = remember { MutableInteractionSource() }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(
                                            interactionSource = rowInteraction,
                                            indication = null
                                        ) {
                                            showScrollSpeedDialog = false
                                            scope.launch {
                                                settingsRepository.setScrollFlingSpeed(option)
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = scrollSpeedLabel(option),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showScrollSpeedDialog = false }) {
                            Text(stringResource(R.string.update_dialog_cancel))
                        }
                    }
                )
            }

            // ===== 语言设置 =====
            SettingsGroup(
                title = stringResource(R.string.settings_section_language),
                dividerVisible = true
            ) {
                SettingsListItem(
                    headline = stringResource(R.string.settings_app_language),
                    subhead = currentLanguageDisplay,
                    icon = Icons.Filled.Language,
                    onClick = { showLanguageDialog = true },
                    trailing = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(20.dp)) }
                )
            }

            // 语言选择对话框
            if (showLanguageDialog) {
                AlertDialog(
                    onDismissRequest = { showLanguageDialog = false },
                    shape = RoundedCornerShape(24.dp),
                    title = {
                        Text(
                            text = stringResource(R.string.settings_app_language),
                            fontWeight = FontWeight.ExtraBold
                        )
                    },
                    text = {
                        Column {
                            languageOptions.forEach { (code, displayName) ->
                                val onLanguageSelected: () -> Unit = {
                                    // 先关掉对话框再切换语言：setApplicationLocales 会重建 Activity，
                                    // 对话框若还处于打开状态，重建后的首帧会带着它一起组合
                                    showLanguageDialog = false
                                    val localeList = when (code) {
                                        "zh-CN" -> LocaleListCompat.forLanguageTags("zh-CN")
                                        "zh-TW" -> LocaleListCompat.forLanguageTags("zh-TW")
                                        "en" -> LocaleListCompat.forLanguageTags("en")
                                        else -> LocaleListCompat.getEmptyLocaleList()
                                    }
                                    // 与原语言相同就不重建 Activity
                                    if (localeList != AppCompatDelegate.getApplicationLocales()) {
                                        AppCompatDelegate.setApplicationLocales(localeList)
                                    }
                                    scope.launch {
                                        settingsRepository.setAppLanguage(code)
                                    }
                                }
                                // 注意：不能用无参 clickable / RadioButton 默认波纹。
                                // 当前 foundation 1.12 要求 LocalIndication 必须是
                                // IndicationNodeFactory，而 Material 的 PlatformRipple 不是，
                                // 一旦弹窗里出现这类节点就会直接崩溃（语言切换即命中）。
                                val rowInteraction = remember { MutableInteractionSource() }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            interactionSource = rowInteraction,
                                            indication = null,
                                            onClick = onLanguageSelected
                                        )
                                        .padding(vertical = 12.dp, horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = appLanguage == code,
                                        onClick = onLanguageSelected,
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = MaterialTheme.colorScheme.primary,
                                            unselectedColor = MaterialTheme.colorScheme.outline
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showLanguageDialog = false }) {
                            Text(stringResource(R.string.update_dialog_cancel))
                        }
                    }
                )
            }



            // ===== 更新设置 =====
            SettingsGroup(
                title = stringResource(R.string.settings_section_update),
                dividerVisible = true
            ) {
                SettingsListItem(
                    headline = stringResource(R.string.settings_auto_update),
                    subhead = stringResource(R.string.settings_auto_update_desc),
                    icon = Icons.Default.SystemUpdate,
                    trailing = {
                        Switch(
                            checked = autoUpdateCheck,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    settingsRepository.setAutoUpdateCheck(enabled)
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                )
            }

            // ===== 权限和隐私 =====
            SettingsGroup(
                title = stringResource(R.string.settings_section_permissions),
                dividerVisible = true,
                modifier = Modifier.onGloballyPositioned { coordinates ->
                    privacySectionOffset = coordinates.positionInParent().y.toInt()
                }
            ) {
                SettingsListItem(
                    headline = stringResource(R.string.settings_black_mode),
                    subhead = stringResource(R.string.settings_black_mode_desc),
                    icon = Icons.Filled.VisibilityOff,
                    onClick = {
                        scope.launch {
                            settingsRepository.setBlackModeEnabled(!blackModeEnabled)
                        }
                    },
                    trailing = {
                        Switch(
                            checked = blackModeEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { settingsRepository.setBlackModeEnabled(enabled) }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.primary,
                                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                )

                if (blackModeEnabled) {
                    SettingsListItem(
                        headline = stringResource(R.string.settings_black_mode_custom),
                        subhead = stringResource(R.string.settings_black_mode_custom_desc),
                        icon = Icons.Filled.Tune,
                        onClick = onNavigateToBlackMode,
                        trailing = {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                }

                SettingsListItem(
                    headline = stringResource(R.string.settings_manage_permissions),
                    subhead = stringResource(R.string.settings_manage_permissions_desc),
                    icon = Icons.Filled.Security,
                    onClick = { openAppSettings(context) },
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                SettingsListItem(
                    headline = stringResource(R.string.settings_permissions_list),
                    subhead = stringResource(R.string.settings_permissions_list_desc),
                    icon = Icons.Filled.Checklist,
                    onClick = onNavigateToPermissions,
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )

                SettingsListItem(
                    headline = stringResource(R.string.settings_features),
                    subhead = stringResource(R.string.settings_features_desc),
                    icon = Icons.Filled.Tune,
                    onClick = onNavigateToFeatures,
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }

            // ===== 数据 =====
            SettingsGroup(
                title = stringResource(R.string.settings_section_data),
                dividerVisible = true
            ) {
                SettingsListItem(
                    headline = stringResource(R.string.settings_import_conversations),
                    subhead = stringResource(R.string.settings_import_conversations_desc),
                    icon = Icons.Filled.FileDownload,
                    onClick = onNavigateToImport,
                    trailing = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }

            // ===== 危险区域 =====
            DangerZoneSection(
                allowInsecureHttp = allowInsecureHttp,
                unlimitedUpload = unlimitedUpload,
                showUploadLimit = attachmentsEnabled,
                contextBudgetDisabled = contextBudgetDisabled,
                contextBudgetLarge = contextBudgetLarge,
                // 关闭是即时的；开启必须先通过确认弹窗
                onToggleInsecureHttp = { enabled ->
                    if (enabled) {
                        pendingDangerSetting = DangerSetting.InsecureHttp
                    } else {
                        scope.launch { settingsRepository.setAllowInsecureHttp(false) }
                    }
                },
                onToggleUnlimitedUpload = { enabled ->
                    if (enabled) {
                        pendingDangerSetting = DangerSetting.UnlimitedUpload
                    } else {
                        scope.launch { settingsRepository.setUnlimitedUpload(false) }
                    }
                },
                onToggleContextBudgetDisabled = { enabled ->
                    if (enabled) {
                        pendingDangerSetting = DangerSetting.DisableContextBudget
                    } else {
                        scope.launch { settingsRepository.setContextBudgetDisabled(false) }
                    }
                },
                onToggleContextBudgetLarge = { enabled ->
                    if (enabled) {
                        pendingDangerSetting = DangerSetting.LargeContextBudget
                    } else {
                        scope.launch { settingsRepository.setContextBudgetLarge(false) }
                    }
                }
            )

            // 危险区域之后补一条分割线，保持各分组之间的节奏一致
            HorizontalDivider(
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            // ===== 支持与关于 =====
            // 关于类信息放到最后：它不是常用设置，放在最下面最不打扰
            SettingsGroup(
                title = stringResource(R.string.settings_section_about),
                dividerVisible = false
            ) {
                SettingsListItem(
                    headline = stringResource(R.string.settings_about_app),
                    subhead = stringResource(R.string.settings_about_app_desc),
                    icon = Icons.Filled.Info,
                    onClick = onNavigateToAbout,
                    trailing = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(20.dp)) }
                )
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    // 开启危险选项前的确认：必须把提示词原样敲一遍
    pendingDangerSetting?.let { setting ->
        val requiredPhrase = stringResource(R.string.danger_confirm_phrase)
        var input by remember(setting) { mutableStateOf("") }
        val confirmed = input.trim() == requiredPhrase

        AlertDialog(
            onDismissRequest = { pendingDangerSetting = null },
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = stringResource(R.string.danger_confirm_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.danger_confirm_message),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = buildAnnotatedString {
                            append(stringResource(R.string.danger_confirm_phrase_label))
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                append("「")
                                append(requiredPhrase)
                                append("」")
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    AppTextField(
                        value = input,
                        onValueChange = { input = it },
                        // 提示语直接用"要输入的那句话"：用户照抄就行，不必读懂说明
                        placeholder = requiredPhrase,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            when (setting) {
                                DangerSetting.InsecureHttp ->
                                    settingsRepository.setAllowInsecureHttp(true)

                                DangerSetting.UnlimitedUpload ->
                                    settingsRepository.setUnlimitedUpload(true)

                                DangerSetting.DisableContextBudget ->
                                    settingsRepository.setContextBudgetDisabled(true)

                                DangerSetting.LargeContextBudget ->
                                    settingsRepository.setContextBudgetLarge(true)
                            }
                        }
                        pendingDangerSetting = null
                    },
                    enabled = confirmed
                ) {
                    Text(
                        text = stringResource(R.string.danger_confirm_action),
                        // 未输入 / 输错时用禁用色：显式指定的颜色不会跟随 TextButton 的 enabled 一起变暗
                        color = if (confirmed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDangerSetting = null }) {
                    Text(stringResource(R.string.danger_cancel))
                }
            }
        )
    }

}

/**
 * 打开系统里的「应用信息 → 权限」页面。
 *
 * Android 没有公开的"直接打开应用权限页"的 Intent：
 * `ACTION_APPLICATION_DETAILS_SETTINGS` 会落到应用信息页（权限是其中的一行），
 * 这是各家 ROM 都能用的最接近的入口；失败再退到应用列表。
 */
private fun openAppSettings(context: android.content.Context) {
    val packageUri = android.net.Uri.parse("package:" + context.packageName)
    val candidates = listOf(
        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
        android.content.Intent(android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
    )
    candidates.forEach { intent ->
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    android.widget.Toast.makeText(
        context,
        context.getString(R.string.settings_open_settings_failed),
        android.widget.Toast.LENGTH_SHORT
    ).show()
}

/** 上下文预算的展示文案：0 表示不限制，其余按 K / M 折算 */
@Composable
private fun contextBudgetLabel(chars: Int): String = when {
    chars % 1_000_000 == 0 -> stringResource(R.string.context_budget_value, (chars / 1_000_000).toString() + "M")
    chars % 1_000 == 0 -> stringResource(R.string.context_budget_value, (chars / 1_000).toString() + "K")
    else -> stringResource(R.string.context_budget_value, chars.toString())
}

/** 预算单位选择框：K（千）/ M（百万） */
@Composable
private fun BudgetUnitSelector(
    unitMega: Boolean,
    enabled: Boolean,
    onSelect: (Boolean) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { if (enabled) expanded = true },
            enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (unitMega) "M" else "K",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("K") },
                onClick = {
                    expanded = false
                    onSelect(false)
                }
            )
            DropdownMenuItem(
                text = { Text("M") },
                onClick = {
                    expanded = false
                    onSelect(true)
                }
            )
        }
    }
}

/** 预算上限：4 位数字 + M = 9999M，这里再兜一层 */
private const val MAX_CONTEXT_BUDGET = 5_000_000

/** 外观模式的展示顺序 */
private val THEME_MODE_OPTIONS = listOf(
    ThemeMode.SYSTEM,
    ThemeMode.LIGHT,
    ThemeMode.DARK,
    ThemeMode.OLED_DARK
)

/** 外观模式的展示文案 */
@Composable
private fun themeModeLabel(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.theme_mode_system
        ThemeMode.LIGHT -> R.string.theme_mode_light
        ThemeMode.DARK -> R.string.theme_mode_dark
        ThemeMode.OLED_DARK -> R.string.theme_mode_oled
    }
)

/** 把 dp/s 档位映射成展示文案 */
@Composable
private fun scrollSpeedLabel(dpPerSecond: Int): String = stringResource(
    when (dpPerSecond) {
        4000 -> R.string.settings_scroll_speed_slow
        9000 -> R.string.settings_scroll_speed_fast
        14000 -> R.string.settings_scroll_speed_fastest
        else -> R.string.settings_scroll_speed_normal
    }
)

/** 危险区域里的两个开关 */
private enum class DangerSetting {
    InsecureHttp,
    UnlimitedUpload,
    DisableContextBudget,
    LargeContextBudget
}

/**
 * 危险区域：带红色描边的卡片，两个默认关闭的开关。
 *
 * 样式对齐"危险操作"的语义：标题、开关都用 error 色，
 * 让用户在滚动设置页时一眼看出这一块和上面的常规设置不是一回事。
 */
@Composable
private fun DangerZoneSection(
    allowInsecureHttp: Boolean,
    unlimitedUpload: Boolean,
    /** 文件与图片功能被关掉时，上传相关的开关没有意义，直接隐藏（但保留取值） */
    showUploadLimit: Boolean,
    contextBudgetDisabled: Boolean,
    contextBudgetLarge: Boolean,
    onToggleInsecureHttp: (Boolean) -> Unit,
    onToggleUnlimitedUpload: (Boolean) -> Unit,
    onToggleContextBudgetDisabled: (Boolean) -> Unit,
    onToggleContextBudgetLarge: (Boolean) -> Unit
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            text = stringResource(R.string.settings_danger_zone),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
            )
        ) {
            Column {
                DangerRow(
                    icon = Icons.Filled.LockOpen,
                    title = stringResource(R.string.settings_allow_insecure_http),
                    description = stringResource(R.string.settings_allow_insecure_http_desc),
                    checked = allowInsecureHttp,
                    onCheckedChange = onToggleInsecureHttp
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                if (showUploadLimit) {
                    DangerRow(
                        icon = Icons.Filled.AttachFile,
                        title = stringResource(R.string.settings_unlimited_upload),
                        description = stringResource(R.string.settings_unlimited_upload_desc),
                        checked = unlimitedUpload,
                        onCheckedChange = onToggleUnlimitedUpload
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
                DangerRow(
                    icon = Icons.Filled.AllInclusive,
                    title = stringResource(R.string.settings_disable_context_budget),
                    description = stringResource(R.string.settings_disable_context_budget_desc),
                    checked = contextBudgetDisabled,
                    onCheckedChange = onToggleContextBudgetDisabled
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                DangerRow(
                    icon = Icons.Filled.Tune,
                    title = stringResource(R.string.settings_large_context_budget),
                    description = stringResource(R.string.settings_large_context_budget_desc),
                    checked = contextBudgetLarge,
                    onCheckedChange = onToggleContextBudgetLarge
                )
            }
        }
    }
}

@Composable
private fun DangerRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onError,
                checkedTrackColor = MaterialTheme.colorScheme.error
            )
        )
    }
}

/**
 * M3E 风格的设置列表项，集成了弹性物理反馈
 */
/**
 * 统一间距的设置组，包含标题行、列表项和底部可选分割线
 */
@Composable
private fun SettingsGroup(
    title: String,
    dividerVisible: Boolean,
    modifier: Modifier = Modifier,
    groupContent: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.padding(top = 8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )

        groupContent()

        if (dividerVisible) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
        }
    }
}

/**
 * 设置页顶部的绿色提示条：引导用户去看隐私设置。
 * 右侧按钮关闭后写入偏好，之后不再出现。
 */
@Composable
private fun PrivacyTipBanner(onGo: () -> Unit, onDismiss: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val background = if (isDark) Color(0xFF17301F) else Color(0xFFDCEFDF)
    val foreground = if (isDark) Color(0xFFB7E7C4) else Color(0xFF1B5E33)
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onGo
            ),
        shape = RoundedCornerShape(20.dp),
        color = background
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Lightbulb,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_privacy_tip_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = foreground
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.settings_privacy_tip_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = foreground.copy(alpha = 0.85f)
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.settings_privacy_tip_dismiss),
                    tint = foreground.copy(alpha = 0.8f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsListItem(
    headline: String,
    subhead: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "ListItemScale"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                } else Modifier
            ),
        shape = RoundedCornerShape(20.dp),
        color = if (isPressed) MaterialTheme.colorScheme.surfaceContainerLow else androidx.compose.ui.graphics.Color.Transparent
    ) {
        ListItem(
            headlineContent = { Text(headline, fontWeight = FontWeight.SemiBold) },
            supportingContent = { Text(subhead) },
            leadingContent = {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            icon,
                            null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            },
            trailingContent = trailing,
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
        )
    }
}