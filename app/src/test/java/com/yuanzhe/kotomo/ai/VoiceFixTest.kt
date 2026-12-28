package com.yuanzhe.kotomo.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceFixTest {
    /** A fix is taken when it looks like one; labels and quotes the model adds go. */
    @Test
    fun acceptsOnlyFixes() {
        assertEquals("我明天去面接", VoiceFix.accept("我明天去面姐", "我明天去面接"))
        assertEquals("我明天去面接", VoiceFix.accept("我明天去面姐", "「我明天去面接」"))
        assertEquals("我明天去面接", VoiceFix.accept("我明天去面姐", "识别结果：我明天去面接"))
        // Nothing to fix, nothing said, or an answer instead of a fix.
        assertNull(VoiceFix.accept("你好", "你好"))
        assertNull(VoiceFix.accept("你好", "  "))
        assertNull(VoiceFix.accept("今天天气怎么样", "今天天气晴，最高气温二十度，适合出门散步，记得带上外套和雨伞以防万一。"))
        assertNull(VoiceFix.accept("我想说的是这个方案还要再改一下", "好"))
    }

    /** The fixed piece is rewritten with what came after it; a change by the person stops it. */
    @Test
    fun rewritesTheEndOfTheField() {
        val pieces = listOf("我明天去面姐", "。", "然后回家")
        assertEquals(
            11 to "我明天去面接。然后回家",
            VoiceFix.rewrite("你好我明天去面姐。然后回家", pieces, 0, "我明天去面接"),
        )
        assertEquals(4 to "然后回去", VoiceFix.rewrite("我明天去面姐。然后回家", pieces, 2, "然后回去"))
        // A space voice typing put before a Latin word stays.
        assertEquals(6 to " hello", VoiceFix.rewrite("Hi hallo", listOf(" hallo"), 0, "hello"))
        // The person typed after it, or deleted part of it.
        assertNull(VoiceFix.rewrite("我明天去面姐。然后回家吧", pieces, 0, "我明天去面接"))
        assertNull(VoiceFix.rewrite("我明天去面姐。然后回", pieces, 0, "我明天去面接"))
        assertNull(VoiceFix.rewrite("x", pieces, 5, "y"))
    }

    /** The model reads what came before, cut short. */
    @Test
    fun asksWithContext() {
        val m = VoiceFix.messages("a".repeat(500), "识别")
        assertEquals("system", m[0].first)
        assertTrue(m[1].second.contains("识别结果：识别"))
        assertTrue(m[1].second.length < VoiceFix.CONTEXT + 20)
    }
}
