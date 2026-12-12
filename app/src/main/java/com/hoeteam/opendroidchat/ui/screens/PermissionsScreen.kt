/*
OpenDroidChat Permissions Screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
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
import androidx.core.content.ContextCompat
import com.hoeteam.opendroidchat.R

private data class PermissionItem(
    val nameRes: Int,
    val descRes: Int,
    val granted: Boolean,
    /** 额外状态说明；null 表示不需要（勾/问号本身已经说清） */
    val statusRes: Int? = null
)

/**
 * 应用程序权限页。
 *
 * 只列本程序真正声明过的权限，并实时反映系统里的授予状态：
 * 已授予打勾，未授予显示问号。权限本身不在这里申请——使用时才会触发系统弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    // 从系统设置改完权限回到这里时，重新读取一次授予状态
    val lifecycleOwner = context as? LifecycleOwner
    var refreshKey by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshKey += 1
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    val items = remember(refreshKey) {
        fun granted(permission: String): Boolean =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        buildList {
            // 只列“用户能控制”的权限：INTERNET 是安装时自动授予、界面上无法关闭的
            // normal 权限，列出来反而让人以为需要手动开。
            add(
                PermissionItem(
                    nameRes = R.string.permission_microphone,
                    descRes = R.string.permission_microphone_desc,
                    granted = granted(Manifest.permission.RECORD_AUDIO)
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Android 13+ 照片访问有两种粒度，合并成一行展示，避免看起来像两个独立权限
                val fullAccess = granted(Manifest.permission.READ_MEDIA_IMAGES)
                val selectedOnly = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                add(
                    PermissionItem(
                        nameRes = R.string.permission_media,
                        descRes = R.string.permission_media_desc,
                        granted = fullAccess || selectedOnly,
                        statusRes = when {
                            fullAccess -> R.string.permission_media_status_all
                            selectedOnly -> R.string.permission_media_status_selected
                            else -> R.string.permission_media_status_none
                        }
                    )
                )
            } else {
                add(
                    PermissionItem(
                        nameRes = R.string.permission_storage_legacy,
                        descRes = R.string.permission_storage_legacy_desc,
                        granted = granted(Manifest.permission.READ_EXTERNAL_STORAGE)
                    )
                )
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.permissions_title),
                        letterSpacing = (-0.2).sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.legal_back)
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            InfoBanner(text = stringResource(R.string.permissions_info))

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    items.forEachIndexed { index, item ->
                        PermissionRow(item = item)
                        if (index != items.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.permissions_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            TextButton(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + context.packageName)
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }
            ) {
                Text(
                    text = stringResource(R.string.permissions_open_settings),
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/** 顶部蓝色信息容器：说明这些权限是按需启用的 */
@Composable
private fun InfoBanner(text: String) {
    // 固定的浅蓝/深蓝而不是主题色：这是一条"信息提示"，主题强调色可能是任意色相
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val background = if (isDark) Color(0xFF16324A) else Color(0xFFD8ECFF)
    val foreground = if (isDark) Color(0xFFB9DDFF) else Color(0xFF0B3A5B)

    Row(
        modifier = Modifier
            .fillMaxWidth()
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
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            lineHeight = 21.sp,
            color = foreground
        )
    }
}

@Composable
private fun PermissionRow(item: PermissionItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(item.nameRes),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(item.descRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            item.statusRes?.let { statusRes ->
                Spacer(modifier = Modifier.height(2.dp))
                // 状态是补充信息，用中性的弱化色；授予与否交给右侧图标表达
                Text(
                    text = stringResource(statusRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Icon(
            imageVector = if (item.granted) Icons.Filled.Check else Icons.AutoMirrored.Filled.HelpOutline,
            contentDescription = stringResource(
                if (item.granted) R.string.permissions_granted else R.string.permissions_not_granted
            ),
            tint = if (item.granted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            },
            modifier = Modifier.size(20.dp)
        )
    }
}
