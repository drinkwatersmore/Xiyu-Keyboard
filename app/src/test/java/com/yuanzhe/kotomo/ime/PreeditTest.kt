package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the preedit line above the candidates (`keys.preedit`): how it splits the letters typed. */
class PreeditTest {
    @Test
    fun preeditSplitsAChinesePieceIntoItsSyllables() {
        val p = Candidates.preedit("nihaoshi", listOf(piece(0, 5, "你好"), piece(5, 8, "是")), 8)
        assertEquals("ni'hao'shi", p.text)
        assertEquals(p.text.length, p.cursor)
        assertEquals(-1, p.raw[2])
    }

    @Test
    fun preeditShowsChosenPiecesAsTheirText() {
        val p = Candidates.preedit("xiongziyu", listOf(piece(0, 5, "熊", locked = true), piece(5, 9, "子禹")), 9)
        assertEquals("熊'zi'yu", p.text)
        assertTrue(p.locked[0] && !p.locked[2])
    }

    @Test
    fun preeditKeepsTheCursorBetweenTheLetters() {
        val p = Candidates.preedit("nihao", listOf(piece(0, 5, "你好")), 2)
        assertEquals("ni'hao", p.text)
        // The cursor after "ni": before the separator's next letter.
        assertEquals('h', p.text[p.cursor])
    }

    @Test
    fun preeditWithoutPiecesSplitsIntoTheFewestSyllables() {
        assertEquals("xi'an", Candidates.preedit("xi'an", emptyList(), 5).text)
        assertEquals("zhong'guo", Candidates.preedit("zhongguo", emptyList(), 8).text)
        // Letters that are not pinyin stay whole.
        assertEquals("hello", Candidates.preedit("hello", listOf(Piece(0, 5, "hello", "hello", Lang.ENGLISH, Origin.ENGLISH, false)), 5).text)
    }

    private fun piece(begin: Int, end: Int, text: String, locked: Boolean = false) =
        Piece(begin, end, text, "", Lang.CHINESE, Origin.RIME, false, locked)

}
