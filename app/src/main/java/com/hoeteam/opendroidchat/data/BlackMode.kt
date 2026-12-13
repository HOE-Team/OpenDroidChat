/*
OpenDroidChat — BLACK model runtime state
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

/**
 * BLACK 模式的运行时状态。
 *
 * 只保存"当前是否禁止剪贴板"这一个布尔值：Activity 订阅设置后写入，
 * 深层的文本组件（代码块复制按钮等）直接读取，不必层层传参。
 * 截屏保护不在这里——它由 Window 的 FLAG_SECURE 控制。
 */
object BlackMode {
    @Volatile
    var clipboardBlocked: Boolean = false
}
