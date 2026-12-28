package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests how the keyboard's window meets the navigation bar and the app's text. */
class WindowFitTest {
    @Test
    fun onlyTheCoveredPartOfTheBarIsLeftFree() {
        // The keyboard reaches the bottom of the screen: the whole bar lies over it.
        assertEquals(126, WindowFit.bottomPadding(bottom = 2400, screen = 2400, inset = 126))
        // The system already put the keyboard above its bar: nothing to leave.
        assertEquals(0, WindowFit.bottomPadding(bottom = 2274, screen = 2400, inset = 126))
        assertEquals(26, WindowFit.bottomPadding(bottom = 2300, screen = 2400, inset = 126))
        // No bar, and a keyboard floating higher up.
        assertEquals(0, WindowFit.bottomPadding(bottom = 2400, screen = 2400, inset = 0))
        assertEquals(0, WindowFit.bottomPadding(bottom = 900, screen = 2400, inset = 126))
        // A window reported past the screen never gets more than the bar.
        assertEquals(126, WindowFit.bottomPadding(bottom = 2500, screen = 2400, inset = 126))
    }

    @Test
    fun aCursorBehindTheKeyboardIsCovered() {
        assertTrue(WindowFit.covers(keyboardTop = 1500, cursorBottom = 2250f, slop = 12f))
        assertFalse(WindowFit.covers(keyboardTop = 1500, cursorBottom = 1460f, slop = 12f))
        assertFalse(WindowFit.covers(keyboardTop = 1500, cursorBottom = 1510f, slop = 12f))
        assertFalse(WindowFit.covers(keyboardTop = 1500, cursorBottom = Float.NaN, slop = 12f))
    }

    @Test
    fun theReportIsRepeatedTwiceAtMost() {
        assertEquals(ReportedHeight.SHORT, WindowFit.nudge(0))
        assertEquals(ReportedHeight.NONE, WindowFit.nudge(1))
        assertNull(WindowFit.nudge(2))
    }
}
