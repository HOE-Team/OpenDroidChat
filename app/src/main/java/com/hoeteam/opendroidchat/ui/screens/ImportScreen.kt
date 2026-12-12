/*
OpenDroidChat — Import screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.ImportFormat
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.viewmodel.ImportUiState

/**
 * 导入对话：DeepSeek 与 ChatGPT 各占一个入口。
 *
 * 两家的导出包结构完全不同，混在一个入口里让用户自己猜"这包是哪家的"
 * 只会带来误判和错误提示，所以这里明确分开，各自只解析自己那套格式。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val importState by viewModel.importState.collectAsState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    fun startImport(uri: android.net.Uri, format: ImportFormat) {
        viewModel.startImport(context, uri, format)
    }

    val deepSeekLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { startImport(it, ImportFormat.DEEPSEEK) } }

    val chatGptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { startImport(it, ImportFormat.CHATGPT) } }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.settings_import_conversations),
                        letterSpacing = (-0.2).sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back)
                        )
                    }
                },
                // 外层已经处理状态栏内边距，这里再吃一次会多出一大块空白
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            ImportBanner()

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column {
                    ImportRow(
                        title = stringResource(R.string.import_deepseek_title),
                        subtitle = stringResource(R.string.import_deepseek_desc),
                        onClick = {
                            deepSeekLauncher.launch(
                                arrayOf("application/zip", "application/octet-stream")
                            )
                        }
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                    ImportRow(
                        title = stringResource(R.string.import_chatgpt_title),
                        subtitle = stringResource(R.string.import_chatgpt_desc),
                        onClick = {
                            chatGptLauncher.launch(
                                arrayOf("application/zip", "application/octet-stream")
                            )
                        }
                    )
                }
            }
        }
    }

    ImportDialogs(state = importState, onDismiss = viewModel::clearImportState)
}

/** 顶部紫色信息容器：说明只支持这两种导出，样式对齐权限页的提示条 */
@Composable
private fun ImportBanner() {
    // 固定紫色而不是取主题色：主题强调色会随配色切换，这条提示需要始终"像提示"
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val background = if (isDark) Color(0xFF2E2545) else Color(0xFFEDE7F6)
    val foreground = if (isDark) Color(0xFFD3C4FF) else Color(0xFF4A3B8C)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .background(background, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = foreground,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.import_banner_body),
            style = MaterialTheme.typography.bodyMedium,
            lineHeight = 21.sp,
            color = foreground
        )
    }
}

@Composable
private fun ImportRow(title: String, subtitle: String, onClick: () -> Unit) {
    // 主题提供的是 Material 的 Ripple（不是 IndicationNodeFactory），
    // 单参数的 clickable 会直接抛 IllegalArgumentException，这里沿用项目里的写法
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(18.dp)
        )
    }
}

/** 导入进行中 / 结果提示 */
@Composable
private fun ImportDialogs(state: ImportUiState, onDismiss: () -> Unit) {
    when (state) {
        ImportUiState.Idle -> Unit

        ImportUiState.Running -> AlertDialog(
            onDismissRequest = {},
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(stringResource(R.string.import_in_progress_title), fontWeight = FontWeight.Bold)
            },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(R.string.import_in_progress_message))
                }
            },
            confirmButton = {}
        )

        is ImportUiState.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(stringResource(R.string.import_done_title), fontWeight = FontWeight.Bold)
            },
            text = {
                Column {
                    Text(
                        text = stringResource(
                            R.string.import_done_message,
                            state.result.imported,
                            state.result.skipped
                        )
                    )
                    if (state.result.pruned > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.import_pruned_warning, state.result.pruned),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.import_ok), fontWeight = FontWeight.Bold)
                }
            }
        )

        is ImportUiState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(stringResource(R.string.import_failed_title), fontWeight = FontWeight.Bold)
            },
            text = { Text(state.message) },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.import_ok), fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
