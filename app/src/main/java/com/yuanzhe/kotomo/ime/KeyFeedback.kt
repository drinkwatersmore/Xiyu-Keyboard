/**
 * [INPUT]: 依赖 KeyAction、系统版本与相邻触摸事件的时间差。
 * [OUTPUT]: KeyFeedback 返回一次按下需要的系统触感类型。
 * [POS]: KeyboardView 在按下时调用。长按连删由 DeleteBuzzer 单独计时。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.os.Build
import android.view.HapticFeedbackConstants

/** 功能键加重，快速双指交替时避免两个重击紧挨。绝不合并按键事件。 */
internal class KeyFeedback {
    private var previous = -1L

    /** 使用触摸时间，避免掉帧时相邻事件在同一帧处理造成误判。 */
    fun press(action: KeyAction, eventMs: Long, sdk: Int, tidal: Boolean = false): Int {
        // 系统触感保持系统音量和无障碍策略。仅轻点走轻刻度，长按与连删单独处理。
        if (tidal) return if (sdk >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            else HapticFeedbackConstants.CLOCK_TICK
        val rapid = previous >= 0 && eventMs - previous in 0 until FAST_MS
        previous = eventMs
        return when {
            action == KeyAction.Enter && sdk >= Build.VERSION_CODES.R -> HapticFeedbackConstants.CONFIRM
            rapid -> HapticFeedbackConstants.KEYBOARD_TAP
            action == KeyAction.Space || action == KeyAction.Backspace ||
                action == KeyAction.Shift || action == KeyAction.Enter -> HapticFeedbackConstants.VIRTUAL_KEY
            else -> HapticFeedbackConstants.KEYBOARD_TAP
        }
    }

    private companion object {
        const val FAST_MS = 70L
    }
}
