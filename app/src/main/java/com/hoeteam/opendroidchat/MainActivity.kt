/*
OpenDroidChat
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.NavType
import androidx.compose.ui.platform.LocalConfiguration
import com.hoeteam.opendroidchat.data.SettingsRepository
import com.hoeteam.opendroidchat.data.ThemeMode
import com.hoeteam.opendroidchat.data.UpdateManager
import com.hoeteam.opendroidchat.data.dataStore
import com.hoeteam.opendroidchat.network.LlmApiService
import com.hoeteam.opendroidchat.network.UpdateCheckResult
import com.hoeteam.opendroidchat.network.VersionType
import com.hoeteam.opendroidchat.ui.chat.ChatHistoryDrawer
import com.hoeteam.opendroidchat.ui.chat.ChatScreen
import com.hoeteam.opendroidchat.ui.components.LegalConsentDialog
import com.hoeteam.opendroidchat.ui.screens.ModelEditScreen
import com.hoeteam.opendroidchat.ui.screens.ModelSettingsScreen
import com.hoeteam.opendroidchat.ui.screens.BlackModeScreen
import com.hoeteam.opendroidchat.ui.screens.FeaturesScreen
import com.hoeteam.opendroidchat.ui.screens.ImportScreen
import com.hoeteam.opendroidchat.ui.screens.PermissionsScreen
import com.hoeteam.opendroidchat.ui.screens.SettingsScreen
import com.hoeteam.opendroidchat.ui.screens.McpScreen
import com.hoeteam.opendroidchat.ui.screens.McpServerEditScreen
import com.hoeteam.opendroidchat.ui.screens.AboutScreen
import com.hoeteam.opendroidchat.ui.screens.LegalScreen
import com.hoeteam.opendroidchat.ui.screens.LicenseScreen
import com.hoeteam.opendroidchat.ui.theme.OpenDroidChatTheme
import com.hoeteam.opendroidchat.viewmodel.ChatPhase
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.viewmodel.ChatViewModelFactory
import com.hoeteam.opendroidchat.viewmodel.ThemeViewModel
import com.hoeteam.opendroidchat.viewmodel.ThemeViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 在 setContent 之前同步应用已保存的语言设置
        applySavedLanguageSync()

        // 预热 DataStore：在 Activity 创建时触发 DataStore 文件加载，
        // 确保第一个 Flow 订阅时数据已在内存中，避免冷启动 IO 延迟
        prewarmDataStore()

        // BLACK 模式：截屏/录屏/屏幕共享共用 FLAG_SECURE；剪贴板限制是纯应用层开关
        val blackModeRepo = SettingsRepository.get(this)
        lifecycleScope.launch {
            blackModeRepo.screenProtectionActiveFlow.collect { active ->
                if (active) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
        lifecycleScope.launch {
            blackModeRepo.clipboardBlockedFlow.collect { blocked ->
                com.hoeteam.opendroidchat.data.BlackMode.clipboardBlocked = blocked
            }
        }

        setContent {
            // 初始化主题 ViewModel
            val themeViewModel: ThemeViewModel = viewModel(factory = ThemeViewModelFactory(this@MainActivity))
            val themeMode by themeViewModel.themeMode.collectAsState()
            // 跟随系统时由系统深浅色决定，其余模式由用户选择决定
            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = themeMode.forcesDark ?: systemDark

            // 更新检查状态
            var updateCheckResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
            var showUpdateDialog by remember { mutableStateOf(false) }
            val updateManager = remember { UpdateManager(this@MainActivity) }

            // 根据存储的主题设置来应用主题（OLED 模式额外把背景压成纯黑）
            OpenDroidChatTheme(
                darkTheme = isDarkTheme,
                oledDark = themeMode == ThemeMode.OLED_DARK
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainNavigation(themeViewModel)

                    // 自动更新检查对话框
                    if (showUpdateDialog && updateCheckResult?.hasUpdate == true) {
                        val result = updateCheckResult!!
                        val versionTag = result.latestVersion ?: ""

                        AlertDialog(
                            onDismissRequest = { showUpdateDialog = false },
                            shape = RoundedCornerShape(24.dp),
                            title = {
                                Text(
                                    text = stringResource(R.string.update_dialog_title),
                                    fontWeight = FontWeight.ExtraBold
                                )
                            },
                            text = {
                                Column {
                                    if (versionTag.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.update_dialog_new_version, versionTag),
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = stringResource(R.string.update_dialog_download_question),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            },
                            dismissButton = {
                                Button(
                                    onClick = {
                                        updateManager.openDownloadPage(versionTag)
                                        showUpdateDialog = false
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.update_dialog_download), fontWeight = FontWeight.Bold)
                                }
                            },
                            confirmButton = {
                                OutlinedButton(
                                    onClick = { showUpdateDialog = false },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(stringResource(R.string.update_dialog_cancel))
                                }
                            },
                        )
                    }
                }
            }

            // 启动时异步检查更新（使用 LaunchedEffect 在组合内安全启动协程）
            LaunchedEffect(Unit) {
                try {
                    // 更新检查会访问网络，且只影响一个弹窗：
                    // 放到后台并且延后执行，避免和应用启动、首屏渲染抢主线程
                    delay(3_000)
                    val settingsRepo = SettingsRepository.get(this@MainActivity)
                    val autoCheckEnabled = withContext(Dispatchers.IO) {
                        settingsRepo.autoUpdateCheckFlow.first()
                    }
                    if (!autoCheckEnabled) return@LaunchedEffect

                    val currentType = updateManager.getCurrentVersionType()
                    if (currentType == VersionType.NIGHTLY) return@LaunchedEffect

                    val result = withContext(Dispatchers.IO) {
                        updateManager.checkForUpdates(currentType)
                    }
                    if (result.hasUpdate && result.error == null) {
                        updateCheckResult = result
                        showUpdateDialog = true
                    }
                } catch (_: Exception) {
                    // 更新检查失败不影响正常使用
                }
            }
        }
    }

    /**
     * 在 setContent 之前同步应用已保存的语言设置。
     * 使用 runBlocking 确保语言在 UI 组合之前生效。
     */
    private fun applySavedLanguageSync() {
        try {
            val languageCode = runBlocking(Dispatchers.IO) {
                val settingsRepo = SettingsRepository.get(this@MainActivity)
                settingsRepo.appLanguageFlow.first()
            }
            // 用「跟随系统」或与当前已生效的语言相同时，不要再调用 setApplicationLocales：
            // 它会触发 Activity 重建，在 onCreate 阶段重建会进入无意义的循环
            val desired = localeListFor(languageCode)
            if (desired == AppCompatDelegate.getApplicationLocales()) return
            AppCompatDelegate.setApplicationLocales(desired)
        } catch (_: Exception) {
            // 语言应用失败不影响主流程
        }
    }

    /** 语言代码 -> LocaleListCompat（空字符串表示跟随系统） */
    private fun localeListFor(languageCode: String): LocaleListCompat = when (languageCode) {
        "zh-CN" -> LocaleListCompat.forLanguageTags("zh-CN")
        "zh-TW" -> LocaleListCompat.forLanguageTags("zh-TW")
        "en" -> LocaleListCompat.forLanguageTags("en")
        else -> LocaleListCompat.getEmptyLocaleList()
    }

    /**
     * 从 DataStore 读取已保存的语言设置并应用到 AppCompatDelegate。
     */
    private fun applySavedLanguage() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val settingsRepo = SettingsRepository.get(this@MainActivity)
                val languageCode = settingsRepo.appLanguageFlow.first()
                applyLanguage(languageCode)
            } catch (_: Exception) {
                // 语言应用失败不影响主流程
            }
        }
    }

    /**
     * 根据语言代码设置 AppCompatDelegate 的区域设置。
     */
    private fun applyLanguage(languageCode: String) {
        AppCompatDelegate.setApplicationLocales(localeListFor(languageCode))
    }

    /**
     * 预加载 DataStore 数据。
     * 通过提前触发 dataStore.data 的首次读取，让 DataStore 在后台线程
     * 完成文件加载和解析，减少后续 UI 首次订阅时的等待时间。
     */
    private fun prewarmDataStore() {
        // 使用 lifecycleScope 在后台协程触发 DataStore 读取，提前将数据缓存到内存
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // 只读取一次 DataStore 数据，触发 DataStore 完成反序列化。
                // 注意必须用 first()：collect{} + return@collect 会永久订阅，
                // 之后每次写入都会把整份设置重新读一遍
                applicationContext.dataStore.data.first()
            } catch (_: Exception) {
                // 预读取失败不影响主流程，UI 层会正常读取
            }
        }
    }
}

// ------------------- Navigation Destinations -------------------

object Destinations {
    const val CHAT_SCREEN = "chat"
    const val MODEL_SETTINGS = "settings"
    const val MODEL_EDIT = "edit_model/{modelId}"
    const val SETTINGS_SCREEN = "app_settings"
    const val ABOUT_SCREEN = "about_app"
    const val LICENSE_SCREEN = "license_screen"
    const val ARG_MODEL_ID = "modelId"
    const val LEGAL_SCREEN = "legal"
    const val PERMISSIONS_SCREEN = "app_permissions"
    const val IMPORT_SCREEN = "import_conversations"
    const val FEATURES_SCREEN = "features"
    const val BLACK_MODE_SCREEN = "black_mode"
    const val MCP_SCREEN = "mcp_servers"
    const val MCP_EDIT = "edit_mcp/{serverId}"
    const val ARG_MCP_SERVER_ID = "serverId"
}

/** 页面切换动画的时长参数：进入/退出 300ms，淡入 200ms，淡出 160ms */
private const val PAGE_TRANSITION_MS = 300
private const val PAGE_FADE_IN_MS = 200
private const val PAGE_FADE_OUT_MS = 160

@Composable
fun MainNavigation(themeViewModel: ThemeViewModel) {
    val navController = rememberNavController()
    val context = LocalContext.current

    val viewModel: ChatViewModel = viewModel(factory = ChatViewModelFactory(context))

    // 首次启动的法律条款同意状态
    val settingsRepository = remember { SettingsRepository.get(context) }
    // 初始为 null，等 DataStore 首次读取后再决定是否弹窗，避免老用户看到闪一下的弹窗
    val legalAccepted by produceState<Boolean?>(initialValue = null) {
        settingsRepository.legalAcceptedFlow.collect { value = it }
    }
    var legalViewed by rememberSaveable { mutableStateOf(false) }

    // 历史对话抽屉：只在抽屉打开时才订阅会话列表。
    // 之前无条件 collectAsState()，任何一次会话保存都会让整个导航根节点重组，
    // 正在流式输出的聊天页也被牵连，这是全局卡顿的重要来源之一。
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // 抽屉关闭时用一个常量空列表，完全不订阅会话 Flow
    val emptyConversations = remember { emptyList<com.hoeteam.opendroidchat.data.ConversationSummary>() }
    val conversationsFlow = remember(drawerState.isOpen, viewModel) {
        if (drawerState.isOpen) viewModel.conversations else flowOf(emptyConversations)
    }
    val conversations by conversationsFlow.collectAsState(initial = emptyConversations)
    val activeConversationId by viewModel.activeConversationId.collectAsState()
    val chatPhase by viewModel.phase.collectAsState()
    val isGenerating = chatPhase != ChatPhase.Idle
    val scope = rememberCoroutineScope()

    // 键盘可见性只在导航根节点计算一次，聊天页输入栏的"紧凑态"读这个值。
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    // 只要打开过法律页面，就视为已阅读，允许点击「同意并继续」
    val isViewingLegal = currentDestination?.route == Destinations.LEGAL_SCREEN
    LaunchedEffect(isViewingLegal) {
        if (isViewingLegal) legalViewed = true
    }

    // 每次展开抽屉时刷新历史列表，保证与磁盘上的数据一致
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) viewModel.refreshConversations()
    }

    // 统一的根屏幕导航逻辑
    val navigateToRootScreen: (String) -> Unit = { route ->
        navController.navigate(route) {
            // Pop up to the start destination of the graph to avoid building up a large stack
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            // Avoid multiple copies of the same destination when re-selecting the same item
            launchSingleTop = true
            // Restore state when re-selecting a previously selected item
            restoreState = true
        }
    }

    // 全局导航统一收起抽屉：抽屉是唯一的导航入口，跳转后必须回到内容页
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }

    /**
     * 安全返回：栈里没有上一层时什么都不做。
     *
     * 导航转场期间上一页仍然可点击，而二级页的「返回」和聊天页的「菜单」刚好在同一位置
     * （左上角）。用户从设置/模型/MCP 返回后立刻点左上角，这一下会落在还没退场的返回键上，
     * 触发第二次 popBackStack，把聊天页也弹掉 —— NavHost 变成空栈，整屏就空白了。
     * 这里加一道判断，最坏情况只是"这一下没反应"，不会把页面弹空。
     */
    val navigateBack: () -> Unit = {
        if (navController.previousBackStackEntry != null) {
            navController.popBackStack()
        }
    }

    @Composable
    fun Content(modifier: Modifier = Modifier) {
        NavHost(
            navController = navController as NavHostController,
            startDestination = Destinations.CHAT_SCREEN,
            modifier = modifier.fillMaxSize(),
            // 页面切换动效：
            // 位移只取屏宽的 1/4（进入）/ 1/10（退场），不做整屏横移——
            // 聊天类应用里整屏滑动太重，轻推 + 淡入更像"换了一层"而不是"换了一个 App"。
            enterTransition = {
                slideInHorizontally(
                    initialOffsetX = { it / 4 },
                    animationSpec = tween(PAGE_TRANSITION_MS, easing = FastOutSlowInEasing)
                ) + fadeIn(tween(PAGE_FADE_IN_MS))
            },
            exitTransition = {
                slideOutHorizontally(
                    targetOffsetX = { -it / 10 },
                    animationSpec = tween(PAGE_TRANSITION_MS, easing = FastOutSlowInEasing)
                ) + fadeOut(tween(PAGE_FADE_OUT_MS))
            },
            popEnterTransition = {
                slideInHorizontally(
                    initialOffsetX = { -it / 10 },
                    animationSpec = tween(PAGE_TRANSITION_MS, easing = FastOutSlowInEasing)
                ) + fadeIn(tween(PAGE_FADE_IN_MS))
            },
            popExitTransition = {
                slideOutHorizontally(
                    targetOffsetX = { it / 4 },
                    animationSpec = tween(PAGE_TRANSITION_MS, easing = FastOutSlowInEasing)
                ) + fadeOut(tween(PAGE_FADE_OUT_MS))
            }
        ) {
            // 1. 聊天界面
            composable(Destinations.CHAT_SCREEN) {
                ChatScreen(
                    viewModel = viewModel,
                    // 聊天页顶栏的菜单键展开侧边抽屉
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    // 空配置时跳转到模型列表
                    onNavigateToModelSettings = { navigateToRootScreen(Destinations.MODEL_SETTINGS) },
                    keyboardVisible = imeVisible
                )
            }

            // 2. 模型管理列表
            composable(Destinations.MODEL_SETTINGS) {
                ModelSettingsScreen(
                    viewModel = viewModel,
                    onBack = navigateBack,
                    onNavigateToEditModel = { modelId ->
                        navController.navigate("edit_model/$modelId")
                    }
                )
            }

            // 3. 模型编辑/新增界面
            composable(
                Destinations.MODEL_EDIT,
                arguments = listOf(navArgument(Destinations.ARG_MODEL_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                })
            ) { backStackEntry ->
                val modelId = backStackEntry.arguments?.getString(Destinations.ARG_MODEL_ID)

                val allModelsList by viewModel.allModels.collectAsState()

                val modelToEdit = remember(modelId) {
                    allModelsList.find { it.id == modelId }
                }

                ModelEditScreen(
                    viewModel = viewModel,
                    modelToEdit = modelToEdit, // 直接传递找到的模型对象
                    onSave = navigateBack
                )
            }

            // 4. 应用程序设置界面
            composable(Destinations.SETTINGS_SCREEN) {
                val settingsThemeMode by themeViewModel.themeMode.collectAsState()

                SettingsScreen(
                    viewModel = viewModel,
                    // 外观模式：跟随系统 / 浅色 / 深色 / OLED 深色
                    themeMode = settingsThemeMode,
                    onThemeModeChange = { themeViewModel.setThemeMode(it) },
                    onNavigateToAbout = { navController.navigate(Destinations.ABOUT_SCREEN) }, // 导航到 About
                    onNavigateToPermissions = { navController.navigate(Destinations.PERMISSIONS_SCREEN) },
                    onNavigateToImport = { navController.navigate(Destinations.IMPORT_SCREEN) },
                    onNavigateToFeatures = { navController.navigate(Destinations.FEATURES_SCREEN) },
                    onNavigateToBlackMode = { navController.navigate(Destinations.BLACK_MODE_SCREEN) },
                    onNavigateToChat = { navigateToRootScreen(Destinations.CHAT_SCREEN) }, // 导航到 Chat
                    onBack = navigateBack
                )
            }

            // 5. 关于程序界面
            composable(Destinations.ABOUT_SCREEN) {
                AboutScreen(
                    onBack = navigateBack, // 返回到 SettingsScreen
                    onNavigateToLicense = { navController.navigate(Destinations.LICENSE_SCREEN) }, // 导航到开源许可界面
                    onNavigateToLegal = { navController.navigate(Destinations.LEGAL_SCREEN) } // 导航到法律声明页面
                )
            }

            // 6. 开源许可界面
            composable(Destinations.LICENSE_SCREEN) {
                LicenseScreen(
                    onBack = navigateBack // 返回到 AboutScreen
                )
            }

            // 7. 应用程序权限页
            composable(Destinations.PERMISSIONS_SCREEN) {
                PermissionsScreen(onBack = navigateBack)
            }

            // 7.1 导入对话页
            composable(Destinations.IMPORT_SCREEN) {
                ImportScreen(viewModel = viewModel, onBack = navigateBack)
            }

            // 7.2 程序功能开关页
            composable(Destinations.FEATURES_SCREEN) {
                FeaturesScreen(onBack = navigateBack)
            }

            // 7.3 自定义 BLACK 模式
            composable(Destinations.BLACK_MODE_SCREEN) {
                BlackModeScreen(onBack = navigateBack)
            }

            // 8. 法律性和免责声明页面
            composable(Destinations.LEGAL_SCREEN) {
                LegalScreen(
                    onBack = navigateBack // 返回到 AboutScreen
                )
            }

            // 8. MCP 服务器管理页面
            composable(Destinations.MCP_SCREEN) {
                McpScreen(
                    viewModel = viewModel,
                    onNavigateToEditServer = { serverId ->
                        navController.navigate("edit_mcp/$serverId")
                    },
                    onBack = navigateBack
                )
            }

            // 9. MCP 服务器编辑/新增页面
            composable(
                Destinations.MCP_EDIT,
                arguments = listOf(navArgument(Destinations.ARG_MCP_SERVER_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                })
            ) { backStackEntry ->
                val serverId = backStackEntry.arguments?.getString(Destinations.ARG_MCP_SERVER_ID)

                val mcpServerList by viewModel.mcpServers.collectAsState()

                val serverToEdit = remember(serverId) {
                    mcpServerList.find { it.id == serverId }
                }

                McpServerEditScreen(
                    viewModel = viewModel,
                    serverToEdit = serverToEdit,
                    onSave = navigateBack
                )
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // 抽屉是"首页"的侧栏：只有聊天页能从边缘滑出。
        // 模型 / MCP / 设置已经降为二级页面，它们的顶栏是「返回」。
        gesturesEnabled = currentDestination?.route == Destinations.CHAT_SCREEN,
        drawerContent = {
            ChatHistoryDrawer(
                conversations = conversations,
                activeConversationId = activeConversationId,
                isGenerating = isGenerating,
                // 当前所在页会在抽屉里高亮
                modelsSelected = currentDestination?.route == Destinations.MODEL_SETTINGS,
                mcpSelected = currentDestination?.route == Destinations.MCP_SCREEN,
                onNewConversation = {
                    if (!isGenerating) {
                        viewModel.clearChat()
                        scope.launch { drawerState.close() }
                    }
                },
                onOpenConversation = { summary ->
                    if (!isGenerating) {
                        viewModel.openConversation(summary.id)
                        scope.launch { drawerState.close() }
                    }
                },
                onDeleteConversation = { summary -> viewModel.deleteConversation(summary.id) },
                onRenameConversation = { summary, title ->
                    viewModel.renameConversation(summary.id, title)
                },
                onSummarizeAndStartNewChat = {
                    if (!isGenerating) {
                        viewModel.summarizeAndStartNewChat()
                        scope.launch { drawerState.close() }
                    }
                },
                onClearAllConversations = { viewModel.deleteAllConversations() },
                onOpenModels = {
                    navigateToRootScreen(Destinations.MODEL_SETTINGS)
                    closeDrawer()
                },
                onOpenMcp = {
                    navigateToRootScreen(Destinations.MCP_SCREEN)
                    closeDrawer()
                },
                onOpenSettings = {
                    navigateToRootScreen(Destinations.SETTINGS_SCREEN)
                    closeDrawer()
                },
                onClose = closeDrawer
            )
        }
    ) {
        // 导航入口全部收进抽屉后，内容区拿到整块屏幕（横竖屏同一套布局）。
        // Scaffold 只负责把系统栏 inset 让出来：
        // padding 只是"把内容挪开"，并不等于 insets 已被消费，所以这里显式消费底部，
        // 聊天页的 imePadding 才能算出正确的高度差，不会再多算一条导航栏的高度。
        Scaffold { innerPadding ->
            Content(
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(
                        WindowInsets(bottom = innerPadding.calculateBottomPadding())
                    )
            )
        }
    }

    // 未同意法律条款时强制显示同意弹窗；查看条款期间隐藏，返回后继续
    if (legalAccepted == false && !isViewingLegal) {
        LegalConsentDialog(
            hasReadLegal = legalViewed,
            onViewLegal = { navController.navigate(Destinations.LEGAL_SCREEN) },
            onAgree = {
                scope.launch { settingsRepository.setLegalAccepted(true) }
            },
            onDisagree = { (context as? Activity)?.finishAffinity() }
        )
    }
}