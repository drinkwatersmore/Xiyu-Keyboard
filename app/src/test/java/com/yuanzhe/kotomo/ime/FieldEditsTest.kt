/**
 * [INPUT]: 依赖 FieldEdits，用 java.lang.reflect.Proxy 造一个可以拒绝写入的假 InputConnection。
 * [OUTPUT]: 验证整句、前缀和恢复三种编辑在拒写、部分失败和成功时报告的结果。
 * [POS]: review3 B4 的主机测试。KotomoService 只按这些结果推进学习和撤销。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class FieldEditsTest {
    /**
     * A field that keeps its text and composing region and answers each edit as told:
     * [refuse] names the methods that return false, [composeRefusals] how many composing calls
     * fail before one goes in.
     */
    private class Field(
        var text: String = "",
        private val refuse: Set<String> = emptySet(),
        private var composeRefusals: Int = 0,
    ) {
        var composing = ""
        var batches = 0
        val calls = mutableListOf<String>()

        val connection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java),
        ) { _, method, args ->
            calls += method.name
            when (method.name) {
                "beginBatchEdit" -> { batches++; true }
                "endBatchEdit" -> { batches--; true }
                "commitText" -> if ("commitText" in refuse) false else {
                    text += (args[0] as CharSequence).toString()
                    composing = ""
                    true
                }
                "deleteSurroundingText" -> if ("deleteSurroundingText" in refuse) false else {
                    text = text.dropLast(args[0] as Int)
                    true
                }
                "setComposingText" -> if ("setComposingText" in refuse || composeRefusals-- > 0) false else {
                    composing = (args[0] as CharSequence).toString()
                    true
                }
                else -> throw UnsupportedOperationException(method.name)
            }
        } as InputConnection
    }

    @Test
    fun aWholeCommitReportsWhatTheEditorAnswered() {
        val ok = Field()
        assertTrue(FieldEdits.whole(ok.connection, "池袋に"))
        assertEquals("池袋に", ok.text)
        // Negative: a refusing editor and a missing connection learn nothing.
        val refusing = Field(refuse = setOf("commitText"))
        assertFalse(FieldEdits.whole(refusing.connection, "池袋に"))
        assertEquals("", refusing.text)
        assertFalse(FieldEdits.whole(null, "池袋に"))
    }

    @Test
    fun aPrefixCommitReportsHowFarItGot() {
        val ok = Field()
        assertEquals(FieldEdits.Landed.ALL, FieldEdits.prefix(ok.connection, "池袋に", "kaini"))
        assertEquals("池袋に" to "kaini", ok.text to ok.composing)
        assertEquals(0, ok.batches)
        // The commit refused: nothing changed, the composition is not touched.
        val refusing = Field(refuse = setOf("commitText"))
        assertEquals(FieldEdits.Landed.NOTHING, FieldEdits.prefix(refusing.connection, "池袋に", "kaini"))
        assertFalse("setComposingText" in refusing.calls)
        assertEquals(0, refusing.batches)
        // The rest refused once: the retry composes it.
        val once = Field(composeRefusals = 1)
        assertEquals(FieldEdits.Landed.ALL, FieldEdits.prefix(once.connection, "池袋に", "kaini"))
        // The rest refused twice: only the text went in.
        val twice = Field(composeRefusals = 2)
        assertEquals(FieldEdits.Landed.FIRST, FieldEdits.prefix(twice.connection, "池袋に", "kaini"))
        assertEquals("池袋に" to "", twice.text to twice.composing)
        assertEquals(FieldEdits.Landed.NOTHING, FieldEdits.prefix(null, "池袋に", "kaini"))
    }

    @Test
    fun aRestoreReportsHowFarItGot() {
        val ok = Field(text = "我想去北京")
        assertEquals(FieldEdits.Landed.ALL, FieldEdits.restore(ok.connection, "北京", "beijing"))
        assertEquals("我想去" to "beijing", ok.text to ok.composing)
        // The deletion refused: the commit still stands.
        val refusing = Field(text = "我想去北京", refuse = setOf("deleteSurroundingText"))
        assertEquals(FieldEdits.Landed.NOTHING, FieldEdits.restore(refusing.connection, "北京", "beijing"))
        assertEquals("我想去北京", refusing.text)
        assertEquals(0, refusing.batches)
        // Deleted, but the letters refused: the keyboard must follow a field without them.
        val partial = Field(text = "我想去北京", refuse = setOf("setComposingText"))
        assertEquals(FieldEdits.Landed.FIRST, FieldEdits.restore(partial.connection, "北京", "beijing"))
        assertEquals("我想去" to "", partial.text to partial.composing)
        assertEquals(0, partial.batches)
    }
}
