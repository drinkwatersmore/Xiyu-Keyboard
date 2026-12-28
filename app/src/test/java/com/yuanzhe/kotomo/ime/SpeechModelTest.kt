package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers the clean-up of runaway repetition in recognized sentences. */
class SpeechModelTest {
    @Test
    fun runawayRepetitionIsCut() {
        assertEquals("纠正纠正九六九纠正纠正", SpeechModel.collapseRepeats("纠正纠正九六九纠正纠正纠正纠正纠正纠正纠正"))
        assertEquals("好的好的", SpeechModel.collapseRepeats("好的好的好的好的好的"))
        assertEquals("对不起对不起", SpeechModel.collapseRepeats("对不起对不起对不起"))
    }

    @Test
    fun ordinarySentencesStay() { // negative
        listOf("哈哈哈哈", "谢谢谢谢", "纠正纠正，不是九六。", "抜群の運動神経を持ち合わせ、どんな要求にも応えてきた。", "").forEach {
            assertEquals(it, SpeechModel.collapseRepeats(it))
        }
    }
}
