/**
 * [INPUT]: 用假的打分函数和假的数据文件代替 Mitsu。
 * [OUTPUT]: 验证密文迁移、主动删除、认证失败、迟到、出错、过期、关闭和崩溃之后都不影响打字。
 * [POS]: 在主机上验证 ContextSense 与 ContextData。换位规则由 ContextOrderTest 验证。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import javax.crypto.spec.SecretKeySpec
import com.yuanzhe.kotomo.engine.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ContextSenseTest {
    @get:Rule val folder = TemporaryFolder()

    private val here = Around("他说的", "")
    private val chinese = mapOf(ContextGroup(Lang.CHINESE) to listOf("花", "话"))

    /** 打开一个用 [weigh] 打分的 ContextSense，等它准备好。 */
    private fun opened(closed: CountDownLatch = CountDownLatch(1), weigh: (String, Around, List<String>) -> IntArray?): ContextSense {
        val sense = ContextSense { ContextSense.Scorer(weigh, {}, closed::countDown) }
        sense.start()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (sense.ask("a", here, chinese) == null && System.nanoTime() < end) Thread.sleep(1)
        return sense
    }

    /** 反复提问直到按时答上：测试机很忙时，单次 8 毫秒可能不够。 */
    private fun ContextSense.answer(raw: String): ContextClues? =
        (1..200).firstNotNullOfOrNull { ask(raw, here, chinese)?.let(::take).also { if (it == null) Thread.sleep(2) } }

    @Test
    fun answersWithTheCluesOfTheseLetters() {
        val sense = opened { letters, around, words ->
            if (letters == "hua" && around == here && words == listOf("花", "话")) intArrayOf(1, 0) else intArrayOf(0, 1)
        }
        val clues = sense.answer("hu'a")!!
        assertEquals("hu'a", clues.raw)
        assertEquals(listOf("话", "花"), clues.ranked[ContextGroup(Lang.CHINESE)])
        assertNull(clues.ranked[ContextGroup(Lang.JAPANESE)])
        sense.close()
    }

    /** 拒绝重复、越界、截断和过期回答。 */
    @Test
    fun rejectsBrokenAndStaleOrders() {
        val sense = opened { raw, _, _ ->
            when (raw) {
                "bad" -> intArrayOf(1, 1)
                "short" -> intArrayOf(0)
                "outside" -> intArrayOf(-1, 2)
                else -> intArrayOf(0, 1)
            }
        }
        for (raw in listOf("bad", "short", "outside")) assertNull(sense.take(sense.ask(raw, here, chinese)!!))
        val old = sense.ask("hua", here, chinese)!!
        old.answer.get()
        sense.forget()
        assertNull(sense.take(old))
        sense.close()
    }

    /** 错密钥、篡改或密钥不可用时不覆盖文件或退回明文。 */
    @Test
    fun profileIsSealedAndCleared() {
        val file = folder.root.resolve("context-v2.kenc")
        val key = SecretKeySpec(ByteArray(32) { 3 }, "AES")
        val profile = ContextProfile(file) { key }
        val data = "@rank1\tlinxucheng\t林许橙\t0 0.25\n"
        assertEquals("", profile.read())
        assertTrue(profile.save(data))
        assertFalse(file.readBytes().decodeToString().contains("林许橙"))
        assertEquals(data, profile.read())
        val wrong = ContextProfile(file) { SecretKeySpec(ByteArray(32), "AES") }
        assertNull(wrong.read())
        assertFalse(wrong.save("overwrite"))
        assertEquals(data, profile.read())
        file.writeBytes(file.readBytes().also { it[it.lastIndex] = (it.last() + 1).toByte() })
        assertNull(profile.read())
        assertFalse(profile.save("overwrite"))
        profile.clear()
        assertFalse(ContextProfile(file) { error("locked") }.save(data))
        assertFalse(file.exists())
    }

    /** 迁移与普通保存不得改动回退副本。 */
    @Test fun importsLegacyOnceAndKeepsRollbackCopy() {
        val old = folder.root.resolve("context.kenc")
        val file = folder.root.resolve("context-v2.kenc")
        val key = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val bytes = LearnedSeal.seal("context-v1\nlegacy", key)
        old.writeBytes(bytes)
        val errors = mutableListOf<String>()
        val locked = ContextProfile(file, { errors.add(it) }) { error("locked") }
        assertNull(locked.read())
        assertFalse(locked.save(""))
        assertEquals(1, errors.size)
        assertFalse(file.exists())
        val profile = ContextProfile(file) { key }
        assertEquals("legacy", profile.read())
        assertTrue(profile.migrating)
        assertTrue(profile.save("converted"))
        assertEquals("converted", profile.read())
        assertFalse(profile.migrating)
        profile.rejected()
        assertFalse(profile.save(""))
        assertTrue(bytes.contentEquals(old.readBytes()))
    }

    /** 删词先写新版。密钥失效时保留旧文件和临时文件，成功后两者都删除。 */
    @Test fun deletionRetiresLegacyOnlyAfterCommit() {
        val old = folder.root.resolve("context.kenc")
        val temp = folder.root.resolve("context.kenc.tmp")
        val file = folder.root.resolve("context-v2.kenc")
        val key = SecretKeySpec(ByteArray(32) { 5 }, "AES")
        val bytes = LearnedSeal.seal("context-v1\nlegacy", key)
        old.writeBytes(bytes)
        temp.writeBytes(bytes)
        var locked = false
        val profile = ContextProfile(file) { check(!locked); key }
        assertEquals("legacy", profile.read())
        assertTrue(profile.save("before"))
        locked = true
        assertFalse(profile.saveDeletion("kept"))
        assertTrue(bytes.contentEquals(old.readBytes()))
        assertTrue(bytes.contentEquals(temp.readBytes()))
        assertEquals("before", ContextProfile(file) { key }.read())
        locked = false
        assertTrue(profile.saveDeletion("kept"))
        assertFalse(old.exists())
        assertFalse(temp.exists())
        assertEquals("kept", ContextProfile(file) { key }.read())
    }

    /** 未打开会话也能清空，孤立的旧临时文件不能遗留。 */
    @Test fun clearRetiresBothLegacyFiles() {
        val old = folder.root.resolve("context.kenc")
        val temp = folder.root.resolve("context.kenc.tmp")
        val file = folder.root.resolve("context-v2.kenc")
        val key = SecretKeySpec(ByteArray(32) { 4 }, "AES")
        val bytes = LearnedSeal.seal("context-v1\nlegacy", key)
        old.writeBytes(bytes)
        temp.writeBytes(bytes)
        assertFalse(ContextProfile(file) { error("locked") }.clear())
        assertTrue(bytes.contentEquals(old.readBytes()))
        assertTrue(bytes.contentEquals(temp.readBytes()))
        repeat(2) {
            temp.writeBytes(bytes)
            assertTrue(ContextProfile(file) { key }.clear())
            assertFalse(old.exists())
            assertFalse(temp.exists())
            assertTrue(file.isFile)
            assertEquals("", ContextProfile(file) { key }.read())
        }
    }

    /** Review3 B3：引擎打不开时，只有磁盘上没有任何上下文密文才算删词完成。 */
    @Test fun emptyOnlyWithoutAnyProfileFile() {
        val file = folder.root.resolve("context-v2.kenc")
        val profile = ContextProfile(file) { SecretKeySpec(ByteArray(32) { 9 }, "AES") }
        assertTrue(profile.empty())
        listOf(file, folder.root.resolve("context.kenc"), folder.root.resolve("context.kenc.tmp")).forEach {
            it.writeText("x")
            assertFalse(it.name, profile.empty())
            it.delete()
        }
    }

    /** 已认证但原生拒绝的旧记录允许在新版从空表重学。 */
    @Test fun rejectedLegacyCanStartEmpty() {
        val old = folder.root.resolve("context.kenc")
        val key = SecretKeySpec(ByteArray(32) { 8 }, "AES")
        val bytes = LearnedSeal.seal("context-v1\nbad", key)
        old.writeBytes(bytes)
        val profile = ContextProfile(folder.root.resolve("context-v2.kenc")) { key }
        assertEquals("bad", profile.read())
        profile.rejected()
        assertTrue(profile.save("new"))
        assertEquals("new", profile.read())
        assertTrue(bytes.contentEquals(old.readBytes()))
    }

    /** 引擎卡住时每次最多等 8 毫秒；连续迟到后不再等。 */
    @Test
    fun aStuckEngineNeverHoldsTypingUp() {
        val gate = CountDownLatch(1)
        val sense = opened { letters, _, _ -> if (letters == "hua") gate.await(); intArrayOf(0, 1) }
        repeat(ContextSense.LATE_LIMIT) { assertNull(sense.take(sense.ask("hua", here, chinese)!!)) }
        val started = System.nanoTime()
        repeat(100) { assertNull(sense.take(sense.ask("hua", here, chinese)!!)) }
        // 100 次都按 8 毫秒等待会超过 800 毫秒。
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 100 * ContextSense.WAIT_MS / 2)
        gate.countDown()
        sense.close()
    }

    /** 打分抛出异常时没有答案，下一次仍能正常回答。 */
    @Test
    fun anErrorMeansNoAnswerAndTheNextOneStillWorks() {
        val sense = opened { letters, _, _ -> if (letters == "bad") error("engine") else intArrayOf(0, 1) }
        assertNull(sense.take(sense.ask("bad", here, chinese)!!))
        assertNotNull(sense.answer("hua"))
        sense.close()
    }

    /** 反例：没打开、打不开、已关闭、没有上下文、不许读上下文或字母不适用时，都不提问。 */
    @Test
    fun asksNothingWhenThereIsNothingToSay() {
        assertNull(ContextSense { error("never opened") }.ask("hua", here, chinese))
        val failing = ContextSense { error("no data") }.also { it.start() }
        Thread.sleep(50)
        assertNull(failing.ask("hua", here, chinese))
        val closed = CountDownLatch(1)
        val sense = opened(closed) { _, _, _ -> intArrayOf(0, 1) }
        assertNull(sense.ask("hua", null, chinese))
        assertNull(sense.ask("hua", Around(" ", "\n"), chinese))
        assertNull(sense.ask("你hua", here, chinese))
        sense.stop()
        assertNull(sense.ask("hua", here, chinese))
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        sense.close()
    }

    @Test
    fun lettersDropTheMarksMitsuDoesNotNeed() {
        assertEquals("xian", ContextSense.letters("Xi'an", Lang.CHINESE))
        assertEquals("nihao", ContextSense.letters("ni hao", Lang.CHINESE))
        assertEquals("nv", ContextSense.letters("nü", Lang.CHINESE))
        assertEquals("kin'en", ContextSense.letters("kin'en", Lang.JAPANESE))
        assertEquals("ko-hi-", ContextSense.letters("ko-hi-", Lang.JAPANESE))
        assertEquals("kaki", ContextSense.letters("ka'ki", Lang.JAPANESE))
        assertNull(ContextSense.letters("ko-hi-", Lang.CHINESE))
        assertNull(ContextSense.letters("你 hao", Lang.CHINESE))
        assertNull(ContextSense.letters("", Lang.CHINESE))
        assertNull(ContextSense.letters("a".repeat(65), Lang.CHINESE))
    }

    @Test
    fun aroundKeepsUpWithCommitsAndStaysShort() {
        assertEquals("他说的话", here.committed("话").before)
        assertEquals(Around.CHARS, Around("字".repeat(Around.CHARS), "").committed("话").before.length)
    }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** 数据只复制一次；清单变了才重新复制；校验不符时不给目录。 */
    @Test
    fun dataIsCopiedOnceAndCheckedAgainstItsHash() {
        var body = "one"
        var hash = sha(body)
        var copies = 0
        val dir = folder.newFolder("mitsu")
        fun data() = ContextData(dir, "1") { name -> (if (name == ContextData.MANIFEST) "$hash  lex.bin\n" else body.also { copies++ }).byteInputStream() }
        assertEquals(dir, data().prepare())
        dir.resolve("pairs.bin").writeText("stale")
        assertEquals(dir, data().prepare())
        assertFalse(dir.resolve("pairs.bin").exists())
        assertEquals(1, copies)
        body = "two"
        assertEquals(dir, data().prepare())
        hash = sha(body)
        assertEquals(dir, data().prepare())
        assertEquals("two", dir.resolve("lex.bin").readText())
        body = "damaged"
        hash = sha("three")
        assertNull(data().prepare())
        assertNull(data().prepare())
        assertFalse(dir.resolve("lex.bin.part").exists())
    }

    /** 打开引擎时连续崩溃两次后，这次安装不再打开；重新安装或成功一次就重新计数。 */
    @Test
    fun twoCrashesKeepTheEngineClosedForThisInstall() {
        val dir = folder.newFolder("trial")
        fun data(install: String) = ContextData(dir, install) { "".byteInputStream() }
        assertTrue(data("1").trying())
        assertTrue(data("1").trying())
        assertFalse(data("1").trying())
        assertTrue(data("2").trying())
        data("2").worked()
        assertTrue(data("2").trying())
        assertTrue(data("2").trying())
        assertFalse(data("2").trying())
    }
}
