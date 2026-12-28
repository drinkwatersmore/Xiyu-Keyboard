/**
 * [INPUT]: 以模拟输入框提供提交文字和退格前的后缀。
 * [OUTPUT]: 验证纠错与原词对的一次性撤销。
 * [POS]: 覆盖同码改选和普通编辑的边界。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Covers which deletions say that the last choice was wrong ([Corrections]). */
class CorrectionsTest {
    /** 同码改选只撤销本次误选的搭配，原来积累的次数与其他前词保持不变。 */
    @Test fun correctionReplacesOnlyThePairLearnedByThisCommit() {
        field = "我"
        var table = NextWordTable().learned("我", "想").learned("他", "想")
        commit("xiang", "想")
        table = table.learned("我", "想")
        corrections.paired("我", "想")
        backspace()
        corrections.otherKey()
        val wrong = requireNotNull(corrections.corrected("xiang", "像"))
        val (previous, next) = requireNotNull(wrong.pair)
        table = table.unlearned(previous, next)
        commit("xiang", "像")
        if (NextWordTable.follows(field, previous, "像")) {
            table = table.learned(previous, "像")
            corrections.paired(previous, "像")
        }
        assertEquals(mapOf(("我" to "想") to 1, ("我" to "像") to 1, ("他" to "想") to 1), table.counts)
        assertNull(corrections.corrected("xiang", "向"))
    }

    /** 未形成搭配的提交不继承早先的搭配。带空格的原文按实际学习值撤销。 */
    @Test fun pairBelongsToItsOwnCommit() {
        commit("shi", "是")
        corrections.paired("这", "是")
        commit("shu", "书")
        corrections.paired("这", "是")
        backspace()
        assertNull(requireNotNull(corrections.corrected("shu", "树")).pair)
        commit("ai", "AI", " ")
        corrections.paired("用", "AI ")
        backspace(3)
        assertEquals("用" to "AI ", corrections.corrected("ai", "爱")?.pair)
    }

    private var field = ""
    private val corrections = Corrections()

    private fun commit(raw: String, text: String, tail: String = "") {
        field += text + tail
        corrections.committed(Corrections.Commit(raw, text, text + tail) { it })
    }

    private fun backspace(times: Int = 1) = repeat(times) {
        corrections.backspace { n -> field.takeLast(n) }
        if (field.isNotEmpty()) field = field.dropLast(Character.charCount(field.codePointBefore(field.length)))
    }

    @Test
    fun deletingAllOfItAndChoosingAnotherReadingCorrects() {
        field = "我"
        commit("shu", "書")
        backspace()
        assertEquals("書", corrections.corrected("shu", "樹")?.text)
        // Only once.
        assertNull(corrections.corrected("shu", "鼠"))
        // Several characters, one outside the BMP, and the space typed after it.
        commit("yeshi", "𠮷也是", " ")
        backspace(4)
        corrections.otherKey()
        assertNotNull(corrections.corrected("yeshi", "也是"))
    }

    @Test
    fun ordinaryEditingTeachesNothing() {
        // Another word after it, the same word again, a part of it, more than it.
        commit("shu", "書"); backspace()
        assertNull(corrections.corrected("ben", "本"))
        commit("shu", "書"); backspace()
        assertNull(corrections.corrected("shu", "書"))
        commit("women", "我们"); backspace()
        assertNull(corrections.corrected("women", "窝们"))
        field = "你"
        commit("shu", "書"); backspace(2)
        assertNull(corrections.corrected("shu", "樹"))
        // Nothing deleted; a key in between; the cursor somewhere else; another field.
        commit("shu", "書")
        assertNull(corrections.corrected("shu", "樹"))
        commit("women", "我们"); backspace(); corrections.otherKey(); backspace()
        assertNull(corrections.corrected("women", "窝们"))
        commit("shu", "書"); field = "別の"; backspace()
        assertNull(corrections.corrected("shu", "樹"))
        commit("shu", "書"); backspace(); corrections.forget()
        assertNull(corrections.corrected("shu", "樹"))
    }

    @Test
    fun aBackspaceBeforeAnyCommitIsNothing() {
        backspace()
        corrections.otherKey()
        assertNull(corrections.corrected("shu", "書"))
    }
}
