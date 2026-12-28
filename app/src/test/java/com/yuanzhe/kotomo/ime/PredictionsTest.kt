/**
 * [INPUT]: 使用临时文件和测试密钥。
 * [OUTPUT]: 验证词对的学习条件、读写、联想排序，删不掉时报告失败，以及退格恢复只撤这一次的词对并还原前词。
 * [POS]: 在主机上独立验证词对的计算和持久化。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** Covers the next-word memory. */
class PredictionsTest {
    @get:Rule val folder = TemporaryFolder()

    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")

    /** A new process on the same two files. */
    private fun store() = NextWords(File(folder.root, "next_words.tsv"), File(folder.root, "next_words.kenc")) { key }

    @Test
    fun aPairIsLearnedOnlyWhereTheWordsStandTogether() {
        assertTrue(NextWordTable.follows("今天我们一起", "我们", "一起"))
        assertTrue(NextWordTable.follows("hello world ", "hello", "world"))
        // Negative: punctuation, a line or typed text between them, a moved cursor, another field.
        assertFalse(NextWordTable.follows("我们。一起", "我们", "一起"))
        assertFalse(NextWordTable.follows("我们\n一起", "我们", "一起"))
        assertFalse(NextWordTable.follows("我们abc一起", "我们", "一起"))
        assertFalse(NextWordTable.follows("一起", "我们", "一起"))
        assertFalse(NextWordTable.follows("", "我们", "一起"))
        assertFalse(NextWordTable.follows("我们，一起", "我们，", "一起"))
        assertFalse(NextWordTable.follows("我们🐱", "我们", "🐱"))
    }

    @Test
    fun aPairTakenBackIsForgottenOneUseAtATime() {
        val twice = NextWordTable().learned("我们", "一起").learned("我们", "一起")
        assertEquals(NextWordTable().learned("我们", "一起"), twice.unlearned("我们", "一起"))
        assertEquals(NextWordTable(), twice.unlearned("我们", "一起").unlearned("我们", "一起"))
        assertTrue(twice.unlearned("我们", "明天") === twice)
    }

    @Test
    fun theStoreKeepsWhatWasLearnedAcrossProcesses() {
        store().run { learn("我们", "一起"); flush() }
        // Learned before the file was read: added to it, not in its place.
        val next = store().apply { learn("我们", "明天"); flush() }
        assertEquals(setOf("一起", "明天"), next.table.after("我们", 5).toSet())
        assertEquals(next.table, store().apply { flush() }.table)
    }

    @Test
    fun theStoreFollowsTheEncryptionSetting() {
        val plain = File(folder.root, "next_words.tsv")
        val sealed = File(folder.root, "next_words.kenc")
        store().run { learn("我们", "一起"); setEncrypted(true); flush() }
        assertTrue(sealed.isFile && !plain.exists())
        assertFalse("一起" in String(sealed.readBytes()))
        val reopened = store().apply { flush() }
        assertEquals(listOf("一起"), reopened.table.after("我们", 5))
        reopened.setEncrypted(false)
        reopened.flush()
        assertTrue(plain.isFile && !sealed.exists())
    }

    @Test
    fun clearingLeavesNothingInMemoryOrOnDisk() {
        store().run { learn("我们", "一起"); flush() }
        // Also when the file was not read yet.
        val store = store().apply { clear(); flush() }
        assertEquals(NextWordTable(), store.table)
        assertTrue(folder.root.list()!!.isEmpty())
        store.learn("你好", "世界")
        store.flush()
        assertEquals(listOf("世界"), store().apply { flush() }.table.after("你好", 5))
    }

    /** Review3 B2: a file that cannot be deleted is reported; the retry deletes again and a new process reads nothing. */
    @Test
    fun clearReportsAFileThatStayed() {
        val sealed = File(folder.root, "next_words.kenc")
        store().run { learn("我们", "一起"); flush() }
        // Injected failure: something undeletable stands where the sealed file goes.
        sealed.mkdirs()
        File(sealed, "block").writeText("x")
        assertFalse(store().clear().get())
        File(sealed, "block").delete()
        val retry = store()
        assertTrue(retry.clear().get())
        assertTrue(folder.root.list()!!.isEmpty())
        assertEquals(NextWordTable(), store().apply { flush() }.table)
    }

    /**
     * Review3 B5: A → B → backspace (B taken back) → C. Only this commit's use of A→B goes, the
     * earlier uses of A→B stay, A is the previous word again, and A→C is learned once.
     */
    @Test
    fun undoingACommitTakesBackOnlyItsPair() {
        var table = NextWordTable().learned("A", "B").learned("A", "B")
        val previous = PreviousWord(60_000)
        val always = { _: String -> true }
        fun commit(text: String, now: Long): NextWordStep =
            previous.committed(text, now, always).also { step -> step.pair?.let { table = table.learned(it.first, it.second) } }
        assertEquals(null, commit("A", 0).pair)
        val b = commit("B", 1_000)
        assertEquals("A" to "B", b.pair)
        assertEquals(3, table.counts["A" to "B"])
        // Backspace brings B's letters back.
        b.pair?.let { table = table.unlearned(it.first, it.second) }
        previous.undo(b)
        assertEquals("A", previous.text)
        assertEquals("A" to "C", commit("C", 2_000).pair)
        assertEquals(2, table.counts["A" to "B"])
        assertEquals(1, table.counts["A" to "C"])
        assertEquals("C", previous.text)
        // Negative: no pair outside the window, or where the words do not stand together.
        assertEquals(null, previous.committed("D", 2_000 + 60_000) { true }.pair)
        assertEquals(null, previous.committed("E", 62_001) { false }.pair)
    }

    @Test
    fun whatFollowedBeforeComesMostUsedFirst() {
        val t = NextWordTable().learned("我们", "一起").learned("我们", "明天").learned("我们", "一起")
        assertEquals(listOf("一起", "明天"), t.after("我们", 5))
        // Keyed by the end of the text before: a longer text ending the same way finds it too.
        assertEquals("一起", t.after("今天我们", 5).first())
    }

    @Test
    fun theTableSurvivesWritingAndReading() {
        val t = NextWordTable().learned("你好", "世界").learned("hello", "world")
        assertEquals(t, NextWordTable.read(t.write()))
        // Malformed lines are skipped.
        assertEquals(NextWordTable(), NextWordTable.read("only\\tone\nbad"))
    }

    @Test
    fun nothingIsLearnedForEmptyOrLongTexts() {
        val t = NextWordTable()
        assertTrue(t.learned("", "x") === t)
        assertTrue(t.learned("a", "x".repeat(NextWordTable.MAX_TEXT + 1)) === t)
    }

    @Test
    fun theTableStaysWithinItsSize() {
        var t = NextWordTable()
        repeat(NextWordTable.MAX + 10) { t = t.learned("p$it", "n") }
        assertEquals(NextWordTable.MAX, t.counts.size)
    }
}
