/*
OpenDroidChat MCP Server Edit Screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hoeteam.opendroidchat.ui.components.ConnectionTestStatus
import kotlinx.coroutines.launch
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.McpServer
import com.hoeteam.opendroidchat.ui.components.AppTextField
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.viewmodel.ChatViewModelFactory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpServerEditScreen(
    viewModel: ChatViewModel = viewModel(factory = ChatViewModelFactory(LocalContext.current)),
    serverToEdit: McpServer?,
    onSave: () -> Unit
) {
    val isNewServer = serverToEdit == null
    val originalId = serverToEdit?.id ?: ""

    var name by remember(serverToEdit) { mutableStateOf(serverToEdit?.name ?: "") }
    var url by remember(serverToEdit) { mutableStateOf(serverToEdit?.url ?: "") }
    var description by remember(serverToEdit) { mutableStateOf(serverToEdit?.description ?: "") }
    var enabled by remember(serverToEdit) { mutableStateOf(serverToEdit?.enabled ?: true) }
    var apiKey by remember(serverToEdit) { mutableStateOf(serverToEdit?.apiKey ?: "") }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var testSuccess by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val isSaveEnabled = name.isNotBlank() && url.isNotBlank()

    Scaffold(
        // 键盘弹出时整屏上移一份 ime 内边距：
        // 底部保存按钮跟着抬起，滚动容器也按键盘上沿重新计算可视高度，
        // 否则 adjustResize 之后下面的输入框会被键盘盖住
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .imePadding(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (isNewServer) stringResource(R.string.mcp_edit_title_add) else stringResource(R.string.mcp_edit_title_edit),
                        style = MaterialTheme.typography.titleLarge.copy(
                            letterSpacing = (-0.2).sp
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onSave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.mcp_back))
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface
                ),
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (isPressed) 0.95f else 1f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                color = Color.Transparent
            ) {
                Button(
                    onClick = {
                        val newServer = McpServer(
                            id = originalId.ifBlank { java.util.UUID.randomUUID().toString() },
                            name = name.trim(),
                            url = url.trim(),
                            description = description.trim(),
                            enabled = enabled,
                            apiKey = apiKey.trim()
                        )
                        viewModel.addOrUpdateMcpServer(newServer)
                        onSave()
                    },
                    enabled = isSaveEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .scale(scale),
                    shape = RoundedCornerShape(20.dp),
                    interactionSource = interactionSource,
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Text(
                        if (isNewServer) stringResource(R.string.mcp_edit_save_add) else stringResource(R.string.mcp_edit_save_edit),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            McpInputSection(title = stringResource(R.string.mcp_edit_section_basic)) {
                AppTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.mcp_edit_name),
                    placeholder = stringResource(R.string.mcp_edit_name_hint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                AppTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = stringResource(R.string.mcp_edit_url),
                    placeholder = stringResource(R.string.mcp_edit_url_hint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                AppTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = stringResource(R.string.mcp_edit_api_key),
                    placeholder = stringResource(R.string.mcp_edit_api_key_hint),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 连接测试：强制重新握手并拉取一次工具列表
            Button(
                onClick = {
                    testing = true
                    testResult = null
                    val probe = McpServer(
                        id = originalId.ifBlank { "connection-test" },
                        name = name.trim().ifBlank { "test" },
                        url = url.trim(),
                        description = description.trim(),
                        enabled = true,
                        apiKey = apiKey.trim()
                    )
                    scope.launch {
                        val result = viewModel.testMcpServer(probe)
                        testing = false
                        testSuccess = result.success
                        testResult = if (result.success) {
                            context.getString(
                                R.string.connection_test_ok_mcp,
                                result.toolCount,
                                result.elapsedMs
                            )
                        } else {
                            context.getString(
                                R.string.connection_test_failed,
                                result.error.orEmpty()
                            )
                        }
                    }
                },
                enabled = !testing && url.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (testing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.connection_testing))
                } else {
                    Text(stringResource(R.string.connection_test))
                }
            }

            testResult?.let { message ->
                Spacer(modifier = Modifier.height(8.dp))
                ConnectionTestStatus(message = message, success = testSuccess)
            }

            Spacer(modifier = Modifier.height(16.dp))

            McpInputSection(title = stringResource(R.string.mcp_edit_section_advanced)) {
                AppTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = stringResource(R.string.mcp_edit_description),
                    placeholder = stringResource(R.string.mcp_edit_description_hint),
                    maxLines = 4,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.mcp_edit_enabled), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.mcp_edit_enabled_desc), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.primary,
                            checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun McpInputSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
        )
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                content = content
            )
        }
    }
}

