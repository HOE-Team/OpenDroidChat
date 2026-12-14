/*
OpenDroidChat — BLACK model runtime state
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * BLACK 模式的运行时状态。
 *
 * 用 Compose 的可观察状态保存"当前是否禁止剪贴板"：Activity 订阅设置后写入，
 * 深层的文本组件与系统选择工具条代理直接读取，不必层层传参。
 * 截屏保护不在这里——它由 Window 的 FLAG_SECURE 控制。
 */
object BlackMode {
    var clipboardBlocked by mutableStateOf(false)
}
