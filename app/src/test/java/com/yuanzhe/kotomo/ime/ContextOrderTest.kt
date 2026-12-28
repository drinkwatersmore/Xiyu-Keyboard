/**
 * [INPUT]: 构造候选列表和 Mitsu 的打分。
 * [OUTPUT]: 验证按前后文换位的规则：谁能动、动到哪里、谁不能动。
 * [POS]: 在主机上验证 Candidates.byContext 及三种模式的分组。线程与超时由 ContextSenseTest 验证。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import org.junit.Assert.assertEquals
import org.junit.Test

class ContextOrderTest {
    /** 构造同组排列。 */
    private fun clues(lang: Lang, vararg words: String) = ContextClues("hua", mapOf(ContextGroup(lang) to words.toList()))

    private fun candidate(text: String, lang: Lang, flags: Int = SnapshotCandidate.FLAG_SENTENCE) = SnapshotCandidate(text, lang, 0, flags, emptyList())

    /** 词表外姓名保留序号。无依据时保持原顺序。 */
    @Test
    fun externalNamesAndUnchangedOrder() {
        val list = listOf("林栩澄" to 7, "林许橙" to 12)
        assertEquals(list.reversed(), Candidates.chineseByContext(list, clues(Lang.CHINESE, "林许橙", "林栩澄")))
        assertEquals(list, Candidates.chineseByContext(list, ContextClues("linxucheng", emptyMap())))
    }

    /** 窗口外不动。 */
    @Test
    fun wordsBeyondTheWindowStay() {
        val words = (0..Candidates.CONTEXT_WINDOW).map { "词$it" to it }
        val order = clues(Lang.CHINESE, *words.reversed().map { it.first }.toTypedArray())
        assertEquals(words.last(), Candidates.chineseByContext(words, order).last())
    }

    /** 混合模式：换位只在同一种语言、同样是否跨语言的整句之间发生，每个词仍带着自己的序号。 */
    @Test
    fun mixedMovesOnlyWithinOneLanguageAndNeverLearnedOnes() {
        val found = listOf(
            candidate("花", Lang.CHINESE),
            candidate("鼻", Lang.JAPANESE),
            candidate("华", Lang.CHINESE, SnapshotCandidate.FLAG_SENTENCE or SnapshotCandidate.FLAG_LEARNED),
            candidate("话", Lang.CHINESE),
            candidate("花", Lang.JAPANESE, SnapshotCandidate.FLAG_SENTENCE or SnapshotCandidate.FLAG_CROSS),
            candidate("hua", Lang.ENGLISH),
        )
        val entries = listOf("花" to 0, "鼻" to 1, "🌸" to Candidates.MIXED_EMOJI, "华" to 2, "话" to 3, "はな" to Candidates.MIXED_KANA, "花" to 4, "hua" to 5)
        val both = ContextClues("hua", mapOf(
            ContextGroup(Lang.CHINESE) to listOf("话", "花"),
            ContextGroup(Lang.JAPANESE) to listOf("花", "鼻"),
        ))
        assertEquals(
            listOf("话" to 3, "鼻" to 1, "🌸" to Candidates.MIXED_EMOJI, "华" to 2, "花" to 0, "はな" to Candidates.MIXED_KANA, "花" to 4, "hua" to 5),
            Candidates.mixedByContext(entries, found, both),
        )
    }

    /** 中文模式：librime 的序号跟着词走，字母和表情留在原位。 */
    @Test
    fun chineseKeepsRimeIndexesTypedLettersAndEmoji() {
        val entries = listOf("花" to 0, "画" to 1, "hua" to Candidates.TYPED, "🌸" to Candidates.EMOJI, "话" to 2)
        assertEquals(
            listOf("话" to 2, "花" to 0, "hua" to Candidates.TYPED, "🌸" to Candidates.EMOJI, "画" to 1),
            Candidates.chineseByContext(entries, clues(Lang.CHINESE, "话", "花", "画")),
        )
    }

    /** 日语模式：假名、预测词和跨语言词不动，假名始终能选到。 */
    @Test
    fun japaneseMovesOnlyKanjiWordsOfTheWholeReading() {
        val list = listOf(
            Candidates.Japanese("神", "かみ"),
            Candidates.Japanese("カミング", "かみんぐ"),
            Candidates.Japanese("紙", "かみ"),
            Candidates.Japanese("髪", "かみ"),
            Candidates.Japanese("かみ", "かみ"),
            Candidates.Japanese("カミ", "かみ"),
        )
        val moved = Candidates.japaneseByContext(list, "かみ", clues(Lang.JAPANESE, "髪", "神", "紙"))
        assertEquals(listOf("髪", "カミング", "神", "紙", "かみ", "カミ"), moved.map { it.text })
    }

}
