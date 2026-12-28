/**
 * [INPUT]: 使用虚构词对、临时目录和测试密钥。
 * [OUTPUT]: 验证训练门槛、反向偏好、未见词、提交序号、加密与回滚。
 * [POS]: 主机测试使用与手机相同的训练、推理和文件代码。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 仅使用合成训练样本。 */
class PersonalRankTest {
    @get:Rule val tmp = TemporaryFolder()
    private val group = ContextGroup(Lang.CHINESE)
    private val a = ContextPick("hua", "花", "话", Around("鲜艳的", "", true), group, false)
    private val b = ContextPick("hua", "话", "花", Around("他说的", "", true), group, false)

    /** 用不同前文制造相反的选择。 */
    private fun rows(n: Int) = (1..n).map { RankSample.from(it.toLong(), if (it % 2 == 0) a else b)!! }

    /** 正例：同拼写随前文切换。反例：不同语言、未见词和拼写保持原样。 */
    @Test fun learnsOnlySeenPairs() {
        val net = PersonalRank.train(rows(120), null, 0) { true }!!
        val words = listOf("话", "花")
        assertEquals(words.reversed(), net.rank("hua", group, a.around, words))
        assertEquals(words, net.rank("hua", group, b.around, words.reversed()))
        assertEquals(words, net.rank("x", group, a.around, words))
        assertEquals(words, net.rank("hua", ContextGroup(Lang.JAPANESE), a.around, words))
        assertEquals(listOf("画", "花"), net.rank("hua", group, a.around, listOf("画", "花")))
        assertNull(PersonalRank.train(rows(160), net, 120) { true })
    }

    /** 新样本不足、取消和留出集变差时不替换。 */
    @Test fun gatesPreventRegression() {
        assertNull(PersonalRank.train(rows(99), null, 0) { true })
        assertNull(PersonalRank.train(rows(100), null, 80) { true })
        assertNull(PersonalRank.train(rows(100), null, 0) { false })
        val reversed = rows(80) + (81..100).map { RankSample.from(it.toLong(), a.copy(chosen = "话", other = "花", first = true))!! }
        assertNull(PersonalRank.train(reversed, null, 0) { true })
    }

    /** 不用验证码、符号或空语境训练。 */
    @Test fun skipsUnsafeSamples() {
        assertNull(RankSample.from(1, a.copy(chosen = "12345")))
        assertNull(RankSample.from(1, a.copy(other = "abc@example.org")))
        assertNull(RankSample.from(1, a.copy(around = Around("1234", ""))))
        assertNull(RankSample.from(1, a.copy(around = Around("", ""))))
    }

    /** 过期退格不得误删后来的样本。重开不接受上次的序号。 */
    @Test fun backspaceMatchesOnlyItsCommit() {
        val dir = tmp.newFolder()
        val key = SecretKeySpec(ByteArray(32) { 6 }, "AES")
        val store = PersonalFiles(dir) { key }.apply { load() }
        store.append(a, 91L)
        store.append(b, 98L)
        store.undo(91L)
        assertEquals(2, store.count)
        store.undo(98L)
        store.undo(98L)
        val reopened = PersonalFiles(dir) { key }.apply { load() }
        reopened.undo(91L)
        assertEquals(RankSample.token(a.chosen), reopened.samples().single().chosen)
    }

    /** 密文跨重启恢复，错误密钥不能读取。撤销、删除与清除都必须持久。 */
    @Test fun sealedSamplesAndModelsSurviveAndRollBack() {
        val dir = tmp.newFolder()
        val key = SecretKeySpec(ByteArray(32) { 9 }, "AES")
        fun store() = PersonalFiles(dir) { key }.apply { load() }
        val file = store()
        file.append(a)
        file.append(b)
        file.remove { it.id == 2L }
        assertEquals(1, store().count)
        assertFalse(dir.listFiles()!!.first().readText().contains("鲜艳的"))
        assertTrue(runCatching { PersonalFiles(dir) { SecretKeySpec(ByteArray(32), "AES") }.load() }.isFailure)
        val model = PersonalRank.train(rows(100), null, 0) { true }!!
        file.promote(model, 100)
        val restored = store()
        assertArrayEquals(model.weights, restored.model!!.weights, 0f)
        assertTrue(restored.canUndo)
        restored.rollback()
        assertNull(store().model)
        restored.promote(model, 125)
        restored.remove { it.chosen == RankSample.token("花") }
        assertNull(store().model)
        assertEquals(0, store().count)
        restored.clear()
        assertTrue(dir.listFiles()!!.isEmpty())
    }
}
