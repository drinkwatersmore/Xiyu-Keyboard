package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Covers the romaji reading Mixed mode falls back on for its kana candidates. */
class RomajiTest {
    @Test
    fun readsCommonSpellings() {
        assertEquals("にく", Romaji.hiragana("niku"))
        assertEquals("こんにちは", Romaji.hiragana("konnichiha"))
        assertEquals("きって", Romaji.hiragana("kitte"))
        assertEquals("まっちゃ", Romaji.hiragana("matcha"))
        assertEquals("しんぶん", Romaji.hiragana("shinbun"))
        assertEquals("きゃく", Romaji.hiragana("kyaku"))
        assertEquals("じゃあ", Romaji.hiragana("jaa"))
        assertEquals("らーめん", Romaji.hiragana("ra-men"))
        assertEquals("ほん", Romaji.hiragana("honn"))
        assertEquals("ほんや", Romaji.hiragana("hon'ya"))
        assertEquals("つくえ", Romaji.hiragana("tsukue"))
        assertEquals("ふぁいる", Romaji.hiragana("fairu"))
        assertEquals("にく", Romaji.hiragana("NIKU"))
    }

    @Test
    fun refusesWhatIsNotRomaji() { // negative
        assertNull(Romaji.hiragana("zhongguo"))
        assertNull(Romaji.hiragana("k"))
        assertNull(Romaji.hiragana(""))
        assertNull(Romaji.hiragana("123"))
    }
}
