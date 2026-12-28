package com.yuanzhe.kotomo.ime

/**
 * How much of the keyboard's height the app is told about ([KotomoService.onComputeInsets]):
 * all of it, or for a moment a little less or nothing, which makes an app that missed the first
 * report lay itself out again.
 */
internal enum class ReportedHeight { FULL, SHORT, NONE }

/**
 * Where the keyboard's window meets the system's bar below it and the app above it.
 * Notes: pure; unit-tested (WindowFitTest). Everything is in screen pixels.
 */
internal object WindowFit {
    /**
     * Returns the space to leave under the keys: only the part of the system's bar of height
     * [inset] at the bottom of a [screen] pixels high that lies over the keyboard, whose lower edge
     * is at [bottom].
     * Notes: some systems already place the keyboard above their bar and still report the bar's
     * height; leaving all of it there showed an empty strip under the keys.
     */
    fun bottomPadding(bottom: Int, screen: Int, inset: Int): Int = (bottom - (screen - inset)).coerceIn(0, maxOf(0, inset))

    /**
     * Whether the text cursor of the app, reaching down to [cursorBottom], is behind the keyboard,
     * which starts at [keyboardTop]; [slop] is how far it may reach in. False for an unknown place.
     */
    fun covers(keyboardTop: Int, cursorBottom: Float, slop: Float): Boolean = !cursorBottom.isNaN() && cursorBottom > keyboardTop + slop

    /**
     * Returns what to report for a moment when the keyboard was found over the text for the
     * [times]th time in a field (from 0), or null to leave it: first a height that differs too
     * little to see, then none at all.
     */
    fun nudge(times: Int): ReportedHeight? = when (times) {
        0 -> ReportedHeight.SHORT
        1 -> ReportedHeight.NONE
        else -> null
    }
}
