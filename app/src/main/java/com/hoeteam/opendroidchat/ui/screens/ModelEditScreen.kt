/*
OpenDroidChat Model Edit Screen
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import com.hoeteam.opendroidchat.R
import com.hoeteam.opendroidchat.data.DEEPSEEK_MODEL_IDS
import com.hoeteam.opendroidchat.data.DEEPSEEK_MODEL_PRO
import com.hoeteam.opendroidchat.data.LlmModel
import com.hoeteam.opendroidchat.data.LlmProvider
import com.hoeteam.opendroidchat.ui.components.AppTextField
import com.hoeteam.opendroidchat.ui.components.ConnectionTestStatus
import com.hoeteam.opendroidchat.ui.components.M3E_PILL_SHAPE
import com.hoeteam.opendroidchat.ui.components.M3ESection
import com.hoeteam.opendroidchat.viewmodel.ChatViewModel
import com.hoeteam.opendroidchat.viewmodel.ChatViewModelFactory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelEditScreen(
    viewModel: ChatViewModel = viewModel(factory = ChatViewModelFactory(LocalContext.current)),
    modelToEdit: LlmModel?,
    onSave: () -> Unit
) {
    val isNewModel = modelToEdit == null
    val originalId = modelToEdit?.id ?: ""

    var name by remember(modelToEdit) { mutableStateOf(modelToEdit?.name ?: "") }
    var apiKey by remember(modelToEdit) { mutableStateOf(modelToEdit?.apiKey ?: "") }
    var provider by remember(modelToEdit) { mutableStateOf(modelToEdit?.provider ?: LlmProvider.OpenAI) }
    var modelName by remember(modelToEdit) { mutableStateOf(modelToEdit?.modelName ?: "") }
    var systemPrompt by remember(modelToEdit) { mutableStateOf(modelToEdit?.systemPrompt ?: "") }
    var customApiUrl by remember(modelToEdit) { mutableStateOf(modelToEdit?.customApiUrl ?: "") }
    var appId by remember(modelToEdit) { mutableStateOf(modelToEdit?.appId ?: "") }
    var useStream by remember(modelToEdit) {
        mutableStateOf(modelToEdit?.useStream ?: (provider != LlmProvider.Custom))
    }
    var enableThinking by remember(modelToEdit) { mutableStateOf(modelToEdit?.enableThinking ?: false) }
    var enableMcp by remember(modelToEdit) { mutableStateOf(modelToEdit?.enableMcp ?: false) }
    var reasoningEffort by remember(modelToEdit) {
        mutableStateOf(modelToEdit?.reasoningEffort ?: "high")
    }
    var allowImageUpload by remember(modelToEdit) {
        mutableStateOf(modelToEdit?.allowImageUpload ?: false)
    }
    var showImageWarning by remember { mutableStateOf(false) }

    var expanded by remember { mutableStateOf(false) }
    var deepSeekModelExpanded by remember { mutableStateOf(false) }
    var effortExpanded by remember { mutableStateOf(false) }

    val isDeepSeek = provider == LlmProvider.DeepSeek

    // DeepSeek 只允许两个固定模型 ID；老配置/切换 provider 时自动归位
    LaunchedEffect(provider) {
        if (provider == LlmProvider.DeepSeek) {
            if (modelName !in DEEPSEEK_MODEL_IDS) modelName = DEEPSEEK_MODEL_PRO
            allowImageUpload = false
        } else if (modelName in DEEPSEEK_MODEL_IDS) {
            modelName = ""
        }
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var testSuccess by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val isProviderSupported = provider.selectable
    val isSaveEnabled = name.isNotBlank() && apiKey.isNotBlank() &&
            modelName.isNotBlank() && isProviderSupported

    val supportsThinking = provider == LlmProvider.DeepSeek ||
            provider == LlmProvider.OpenAI

    val supportsReasoningEffort = enableThinking && (
            provider == LlmProvider.DeepSeek ||
            provider == LlmProvider.OpenAI
            )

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
                        if (isNewModel) stringResource(R.string.model_edit_title_add) else stringResource(R.string.model_edit_title_edit),
                        style = MaterialTheme.typography.titleLarge.copy(
                            letterSpacing = (-0.2).sp
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onSave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.model_edit_back))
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
                        val newModel = LlmModel(
                            id = originalId.ifBlank { java.util.UUID.randomUUID().toString() },
                            name = name.trim(),
                            provider = provider,
                            apiKey = apiKey.trim(),
                            modelName = modelName.trim(),
                            systemPrompt = systemPrompt.trim(),
                            customApiUrl = customApiUrl.trim().takeIf { it.isNotBlank() && provider == LlmProvider.Custom },
                            appId = appId.trim().takeIf { it.isNotBlank() },
                            useStream = if (provider == LlmProvider.Custom) useStream else true,
                            enableThinking = enableThinking,
                            reasoningEffort = if (enableThinking && supportsReasoningEffort) reasoningEffort else null,
                            enableMcp = enableMcp,
                            allowImageUpload = if (provider == LlmProvider.DeepSeek) false else allowImageUpload
                        )
                        viewModel.addOrUpdateModel(newModel)
                        onSave()
                    },
                    enabled = isSaveEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .scale(scale),
                    shape = M3E_PILL_SHAPE,
                    interactionSource = interactionSource,
                    contentPadding = PaddingValues(horizontal = 24.dp)
                ) {
                    Text(
                        if (isNewModel) stringResource(R.string.model_edit_save_add) else stringResource(R.string.model_edit_save_edit),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            M3EInputSection(title = stringResource(R.string.model_edit_section_basic)) {
                AppTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.model_edit_display_name),
                    placeholder = stringResource(R.string.model_edit_display_name_hint),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = !expanded }
                ) {
                    AppTextField(
                        value = provider.displayName,
                        onValueChange = {},
                        enabled = false,
                        label = stringResource(R.string.model_edit_provider),
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                        singleLine = true,
                        modifier = Modifier.menuAnchor().fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        LlmProvider.entries.filter { it.selectable }.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(p.displayName, fontWeight = FontWeight.Medium) },
                                onClick = {
                                    provider = p
                                    expanded = false
                                    if (p == LlmProvider.DeepSeek &&
                                        modelName !in DEEPSEEK_MODEL_IDS
                                    ) {
                                        modelName = DEEPSEEK_MODEL_PRO
                                    } else if (p != LlmProvider.DeepSeek &&
                                        modelName in DEEPSEEK_MODEL_IDS
                                    ) {
                                        modelName = ""
                                    }
                                    if (p == LlmProvider.DeepSeek) {
                                        allowImageUpload = false
                                    }
                                    if (p != LlmProvider.Custom) {
                                        useStream = true
                                        customApiUrl = ""
                                    } else {
                                        useStream = false
                                    }
                                    appId = ""
                                },
                                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                            )
                        }
                    }
                }

                if (!provider.selectable) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.model_edit_claude_removed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            M3EInputSection(title = stringResource(R.string.model_edit_section_api)) {
                if (isDeepSeek) {
                    ExposedDropdownMenuBox(
                        expanded = deepSeekModelExpanded,
                        onExpandedChange = { deepSeekModelExpanded = !deepSeekModelExpanded }
                    ) {
                        AppTextField(
                            value = modelName.ifBlank { DEEPSEEK_MODEL_PRO },
                            onValueChange = {},
                            enabled = false,
                            label = stringResource(R.string.model_edit_model_id),
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(
                                    expanded = deepSeekModelExpanded
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = deepSeekModelExpanded,
                            onDismissRequest = { deepSeekModelExpanded = false },
                            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            DEEPSEEK_MODEL_IDS.forEach { id ->
                                DropdownMenuItem(
                                    text = { Text(id, fontWeight = FontWeight.Medium) },
                                    onClick = {
                                        modelName = id
                                        deepSeekModelExpanded = false
                                    },
                                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                                )
                            }
                        }
                    }
                } else {
                    AppTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = stringResource(R.string.model_edit_model_id),
                        placeholder = stringResource(R.string.model_edit_model_id_hint),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                AppTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = stringResource(R.string.model_edit_api_key),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )

                if (provider == LlmProvider.Custom) {
                    Spacer(modifier = Modifier.height(12.dp))
                    AppTextField(
                        value = customApiUrl,
                        onValueChange = { customApiUrl = it },
                        label = stringResource(R.string.model_edit_custom_url),
                        placeholder = stringResource(R.string.model_edit_custom_url_hint),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 连接测试：不发对话，只验证地址 / 鉴权 / 模型名
            Column(modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        testing = true
                        testResult = null
                        val probe = LlmModel(
                            id = originalId.ifBlank { "connection-test" },
                            name = name.trim(),
                            provider = provider,
                            apiKey = apiKey.trim(),
                            modelName = modelName.trim(),
                            systemPrompt = systemPrompt.trim(),
                            customApiUrl = customApiUrl.trim()
                                .takeIf { it.isNotBlank() && provider == LlmProvider.Custom },
                            appId = appId.trim().takeIf { it.isNotBlank() },
                            useStream = if (provider == LlmProvider.Custom) useStream else true,
                            enableThinking = enableThinking,
                            reasoningEffort = if (enableThinking && supportsReasoningEffort) reasoningEffort else null,
                            enableMcp = enableMcp,
                            allowImageUpload = if (provider == LlmProvider.DeepSeek) false else allowImageUpload
                        )
                        scope.launch {
                            val result = viewModel.testModelConnection(probe)
                            testing = false
                            testSuccess = result.success
                            testResult = if (result.success) {
                                context.getString(R.string.connection_test_ok_llm, result.elapsedMs)
                            } else {
                                context.getString(
                                    R.string.connection_test_failed,
                                    result.error.orEmpty()
                                )
                            }
                        }
                    },
                    enabled = !testing && apiKey.isNotBlank() && modelName.isNotBlank() && isProviderSupported,
                    modifier = Modifier.fillMaxWidth(),
                    shape = M3E_PILL_SHAPE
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
            }

            M3EInputSection(title = stringResource(R.string.model_edit_section_advanced)) {
                AppTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = stringResource(R.string.model_edit_system_prompt),
                    placeholder = stringResource(R.string.model_edit_system_prompt_hint),
                    maxLines = 5,
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                if (!isDeepSeek) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.model_edit_allow_image_upload),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                stringResource(R.string.model_edit_allow_image_upload_desc),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = allowImageUpload,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    allowImageUpload = true
                                    showImageWarning = true
                                } else {
                                    allowImageUpload = false
                                }
                            }
                        )
                    }
                }

                if (provider == LlmProvider.Custom) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.model_edit_streaming), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.model_edit_streaming_desc), style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = useStream, onCheckedChange = { useStream = it })
                    }
                }



            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    if (showImageWarning) {
        AlertDialog(
            onDismissRequest = {
                showImageWarning = false
                allowImageUpload = false
            },
            title = {
                Text(
                    stringResource(R.string.model_edit_allow_image_upload),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(stringResource(R.string.model_edit_image_warning_message))
            },
            confirmButton = {
                TextButton(
                    onClick = { showImageWarning = false }
                ) {
                    Text(stringResource(R.string.model_edit_image_warning_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showImageWarning = false
                        allowImageUpload = false
                    }
                ) {
                    Text(stringResource(R.string.model_edit_image_warning_cancel))
                }
            }
        )
    }
}

/** 编辑页的分组容器复用统一设计系统的 M3ESection（带描边） */
@Composable
private fun M3EInputSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    M3ESection(title = title, content = content)
}
