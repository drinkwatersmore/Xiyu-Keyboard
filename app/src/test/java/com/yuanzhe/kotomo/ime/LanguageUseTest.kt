package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests the estimate of the language being written (PLAN §9.10). */
class LanguageUseTest {
    /** A candidate in [target] made of (letters, origin) pieces. */
    private fun candidate(target: Lang, vararg pieces: Pair<Int, Origin>): SnapshotCandidate {
        var at = 0
        return SnapshotCandidate("x", target, 0, 0, pieces.map { (letters, origin) ->
            Piece(at, at + letters, "x", "", target, origin, pinned = false).also { at += letters }
        })
    }

    private val chinese = candidate(Lang.CHINESE, 4 to Origin.RIME)
    private val japanese = candidate(Lang.JAPANESE, 4 to Origin.MOZC)
    private val english = candidate(Lang.ENGLISH, 5 to Origin.ENGLISH)

    /** Commits [candidate] [times] times. */
    private fun LanguageUse.after(candidate: SnapshotCandidate, times: Int, passed: Lang? = null) =
        (1..times).fold(this) { use, _ -> use.committed(candidate, passed) }

    private fun LanguageUse.weight(lang: Lang, before: String = "", primary: Lang = Lang.CHINESE) =
        weights(primary, before)[lang.ordinal]

    @Test
    fun theMainLanguageOnlyStartsIt() {
        assertEquals(0, LanguageUse().weight(Lang.CHINESE))
        assertTrue(LanguageUse().weight(Lang.JAPANESE) in -25..-10)
        assertEquals(LanguageUse().weight(Lang.JAPANESE), LanguageUse().weight(Lang.ENGLISH))
        // Someone who writes Japanese gets Japanese, whatever the setting says.
        val writesJapanese = LanguageUse().after(japanese, 20)
        assertEquals(0, writesJapanese.weight(Lang.JAPANESE))
        assertTrue(writesJapanese.weight(Lang.CHINESE) < -20)
    }

    @Test
    fun choosingAnotherLanguageTurnsItAround() {
        val writesChinese = LanguageUse().after(chinese, 300)
        assertEquals(-60, writesChinese.weight(Lang.JAPANESE))
        // One choice past the Chinese first candidate already brings Japanese much closer.
        val once = writesChinese.committed(japanese, passed = Lang.CHINESE)
        assertTrue(once.weight(Lang.JAPANESE) > -40)
        assertTrue(once.weight(Lang.JAPANESE) > writesChinese.committed(japanese).weight(Lang.JAPANESE))
        // A few more and it comes first; some Chinese later it is Chinese again.
        val switched = once.after(japanese, 8)
        assertTrue(switched.weight(Lang.JAPANESE) > -5)
        assertEquals(0, switched.after(chinese, 8).weight(Lang.CHINESE))
        assertTrue(switched.after(chinese, 8).weight(Lang.JAPANESE) < -20)
    }

    @Test
    fun theTextBeforeTheCursorCounts() {
        val writesChinese = LanguageUse().after(chinese, 50)
        val plain = writesChinese.weight(Lang.JAPANESE)
        assertTrue(writesChinese.weight(Lang.JAPANESE, "今日は一緒に") > plain + 20)
        assertTrue(writesChinese.weight(Lang.ENGLISH, "I would like to ") > plain + 20)
        // Chinese text and text without letters change nothing for someone who writes Chinese.
        assertEquals(0, writesChinese.weight(Lang.CHINESE, "今天我们去"))
        assertEquals(plain, writesChinese.weight(Lang.JAPANESE, "123 (:"))
    }

    @Test
    fun contextReadsScriptsAndPrefersTheEnd() {
        assertEquals(1.0, LanguageUse.context("今天去西安")!!.first[Lang.CHINESE.ordinal], 1e-9)
        // The ideographs of a sentence with kana are Japanese; the next sentence is its own.
        assertEquals(1.0, LanguageUse.context("本を読む")!!.first[Lang.JAPANESE.ordinal], 1e-9)
        val (share, trust) = LanguageUse.context("本を読む。今天我们去西安")!!
        assertTrue(share[Lang.CHINESE.ordinal] > share[Lang.JAPANESE.ordinal])
        assertEquals(1.0, trust, 1e-9)
        // Capitals stand in any language's text; one word is little to go by.
        assertTrue(LanguageUse.context("我做PPT")!!.first[Lang.ENGLISH.ordinal] < 0.2)
        assertTrue(LanguageUse.context("hello")!!.second < 0.5)
        assertNull(LanguageUse.context("12:30 …"))
    }

    @Test
    fun anEnglishWordInAChineseSentenceIsMostlyChinese() {
        val shares = LanguageUse.shares(candidate(Lang.CHINESE, 9 to Origin.RIME, 3 to Origin.ENGLISH))
        assertEquals(listOf(0.75, 0.0, 0.25), shares)
        assertEquals(listOf(0.0, 0.0, 1.0), LanguageUse.shares(english))
        // A literal commit counts by its script; one without letters does not count.
        assertEquals(LanguageUse().committed(chinese), LanguageUse().committed("西安"))
        assertEquals(LanguageUse(), LanguageUse().committed("😀"))
    }
}
