/*
OpenDroidChat Theme Mode
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

/**
 * 应用外观模式。
 *
 * 之前只有一个"深色模式"开关，现在改成四选一：
 * 跟随系统是默认值，OLED 深色在深色基础上把背景压成纯黑。
 */
enum class ThemeMode {
    /** 跟随系统深浅色（默认） */
    SYSTEM,

    /** 始终浅色 */
    LIGHT,

    /** 始终深色 */
    DARK,

    /** 深色 + 纯黑背景，适合 OLED 屏幕 */
    OLED_DARK;

    /** 是否是深色系（SYSTEM 需要结合系统状态判断，不在此列） */
    val forcesDark: Boolean?
        get() = when (this) {
            SYSTEM -> null
            LIGHT -> false
            DARK, OLED_DARK -> true
        }
}
