package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers the words the trackpad's cursor passes, one tick each. */
class TextWordsTest {
    @Test
    fun countsTheWordsPassed() {
        // "hello |world again": right through "world" passes one word end, left through "hello" one start.
        assertEquals(0, TextWords.crossed("hello ", "world again", 1))
        assertEquals(1, TextWords.crossed("hello ", "world again", 5))
        assertEquals(2, TextWords.crossed("hello ", "world again", 11))
        assertEquals(1, TextWords.crossed("hello ", "world again", -6))
        assertEquals(0, TextWords.crossed("hello ", "world again", -1))
    }

    @Test
    fun nothingToPass() { // negative
        assertEquals(0, TextWords.crossed("", "", 3))
        assertEquals(0, TextWords.crossed(null, null, -2))
        assertEquals(0, TextWords.crossed("abc", "", 4))
        assertEquals(0, TextWords.crossed("abc", "def", 0))
        assertEquals(0, TextWords.crossed("a, ", "  ", 2))
    }
}
