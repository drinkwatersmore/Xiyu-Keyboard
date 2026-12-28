/**
 * [INPUT]: 依赖 MixedLearning、LearnedFormat、LearnedSeal 与临时目录、测试密钥。
 * [OUTPUT]: 验证读法学习、衰减、导入导出、加密，以及清除和删词的写盘失败如实报告、重试不回写旧快照。
 * [POS]: 混合输入学习的主机测试。review3 B2、B3 的存储侧在这里。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * T10 (PLAN §9.8, §9.9): what Mixed mode learns from a commit, how it fades, what the person can
 * decide about it, and the versioned file it is kept in.
 */
class MixedLearningTest {
    @get:Rule val folder = TemporaryFolder()

    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun candidate(text: String, vararg pieces: Triple<Int, Int, String>, sentence: Boolean = true) = SnapshotCandidate(
        text, Lang.JAPANESE, 0, if (sentence) SnapshotCandidate.FLAG_SENTENCE else 0,
        pieces.map { (begin, end, t) -> Piece(begin, end, t, "", Lang.JAPANESE, Origin.MOZC, pinned = false) },
    )

    private val sentence = candidate("本を読む", Triple(0, 3, "本"), Triple(4, 6, "を"), Triple(7, 11, "読む"))

    @Test
    fun aCommitTeachesTheSentenceAndItsPieces() {
        val learned = Learned().committed("hon wo yomu", sentence, now)
        assertEquals(
            setOf("honwoyomu" to "本を読む", "hon" to "本", "wo" to "を", "yomu" to "読む"),
            learned.readings.keys,
        )
        assertEquals(-100, learned.adjustments(now)["hon" to "本"])
        // One piece: only the whole input.
        assertEquals(setOf("shu" to "書"), Learned().committed("shu", candidate("書", Triple(0, 3, "書")), now).readings.keys)
        // Negative: nothing typed, nothing learned.
        assertTrue(Learned().committed("  ", candidate(""), now).readings.isEmpty())
    }

    /**
     * The count grew only within the same instant: a fade rounded down to a whole number took each
     * use back before the next one, a minute later as well as a week later.
     */
    @Test
    fun usesAddUpHoweverFarApartTheyAre() {
        for (gap in listOf(60_000L, day / 24, day, 7 * day)) {
            var learned = Learned()
            var last = 0.0
            for (i in 0 until 20) {
                val at = now + i * gap
                learned = learned.committed("shu", candidate("書"), at)
                val strength = learned.readings.getValue("shu" to "書").strength(at)
                assertTrue("use ${i + 1}, $gap ms apart: $strength after $last", strength > last)
                last = strength
            }
            assertEquals(20, learned.readings.getValue("shu" to "書").count)
        }
    }

    @Test
    fun theRecentFadesFastAndTheHabitSlowly() {
        val reading = LearnedReading("shu", "書").chosen(now, 1.0)
        assertEquals(1.0, reading.strength(now), 1e-9)
        assertEquals(0.35 * 0.5 + 0.65 * Math.pow(0.5, 3 / 90.0), reading.strength(now + 3 * day), 1e-9)
        assertEquals(0.65 * 0.5, reading.strength(now + 90 * day), 1e-6)
        // Long after, nothing is left to tell the engine.
        assertEquals(0, reading.adjust(now + 1000 * day))
        // A clock set back fades nothing and loses nothing.
        val back = reading.chosen(now - 30 * day, 1.0)
        assertEquals(2.0, back.strength(now - 30 * day), 1e-9)
    }

    @Test
    fun aChoiceCountsByHowItWasMade() {
        val tap = Learned().committed("shu", candidate("書"), now, weight = Choice.tapped(1))
        assertEquals(-100, tap.adjustments(now).values.single())
        // Two taps on another candidate reach the uses that put a reading first.
        val two = tap.committed("shu", candidate("書"), now + 60_000, weight = Choice.tapped(1))
        assertTrue(two.readings.values.single().strength(now + 60_000) >= LearnedReading.LEADS)
        // One slip, whatever its place, does not.
        assertTrue((0..40).all { Choice.tapped(it) < LearnedReading.LEADS })
        assertTrue((0 until 40).all { Choice.tapped(it) <= Choice.tapped(it + 1) })
        // Taking a first place the engine is sure of teaches next to nothing; an even one more.
        assertEquals(0.03, Choice.taken(1.0), 1e-9)
        assertEquals(0.15, Choice.taken(0.5), 1e-9)
        assertTrue(Choice.taken(0.0) < Choice.tapped(0))
    }

    @Test
    fun aLikelihoodComesFromTheCostsOfTheList() {
        fun costs(vararg cost: Int) = cost.map { SnapshotCandidate("x", Lang.CHINESE, it, 0, emptyList()) }
        assertEquals(1.0, Choice.likelihood(costs(3000), 0), 1e-9)
        assertEquals(0.5, Choice.likelihood(costs(3000, 3000), 0), 1e-9)
        assertEquals(1 / (1 + Math.exp(1.0)), Choice.likelihood(costs(1000, 1500), 1), 1e-9)
        // Negative: no such candidate, and costs far apart, stay between nothing and certain.
        assertEquals(1.0, Choice.likelihood(costs(1000), 4), 1e-9)
        assertEquals(0.0, Choice.likelihood(costs(0, 2_000_000_000), 1), 1e-9)
    }

    @Test
    fun aMistakeLosesHalfAndNeverMore() {
        val learned = Learned().used("shu", "書", now, 1.0).used("shu", "樹", now, 1.0)
        val after = learned.mistaken("shu", "書")
        assertEquals(0.5, after.readings.getValue("shu" to "書").strength(now), 1e-9)
        assertEquals(1.0, after.readings.getValue("shu" to "樹").strength(now), 1e-9)
        // Never told to the engine as worse than a reading never chosen.
        assertTrue(after.readings.values.all { it.adjust(now) <= 0 })
        // Negative: nothing remembered, or ranked by the person: nothing changes.
        assertEquals(learned, learned.mistaken("shu", "鼠"))
        val pinned = learned.ranked(learned.readings.getValue("shu" to "書"), LearnedRank.PINNED)
        assertEquals(pinned, pinned.mistaken("shu", "書"))
    }

    /** A file from before the two kinds of uses keeps the order the person had. */
    @Test
    fun anOlderFileGetsItsUsesFromItsCount() {
        val old = LearnedFormat.read("""{"format_version": 1, "readings": [
            {"input": "shu", "text": "書", "count": 1, "used_utc_ms": $now},
            {"input": "shu", "text": "樹", "count": 40, "used_utc_ms": $now}]}""")!!
        val once = old.readings.getValue("shu" to "書")
        assertTrue(once.strength(now) >= LearnedReading.LEADS)
        assertTrue(old.readings.getValue("shu" to "樹").strength(now) > once.strength(now))
        // Written again, an older version still finds the count it knows.
        val written = LearnedFormat.write(old, now)
        assertTrue("\"count\": 40" in written && "\"recent_uses\"" in written)
        assertEquals(old.readings, LearnedFormat.read(written)!!.readings)
        // Negative: uses that are not numbers of 0 or more are not believed.
        val broken = LearnedFormat.read("""{"readings": [{"input": "a", "text": "啊", "count": 1, "recent_uses": -4, "lasting_uses": "x"}]}""")!!
        assertEquals(LearnedReading.seeded(1), broken.readings.values.single().lasting, 1e-9)
    }

    @Test
    fun lettersKeptAsTypedAreLearnedOnlyWhereTheyLookLikeAWord() {
        for (word in listOf("Kotomo", "github", "iQOO", "zshell")) assertTrue(word, Learned.wordLike(word))
        for (other in listOf("ab", "sdfghjk", "a1b2", "你好", "x".repeat(30), "")) assertFalse(other, Learned.wordLike(other))
    }

    @Test
    fun thePersonRanksAndDeletes() {
        val learned = Learned().committed("shu", candidate("書"), now)
        val reading = learned.readings.values.single()
        assertEquals(LearnedReading.DEMOTED_ADJUST, learned.ranked(reading, LearnedRank.DEMOTED).adjustments(now).values.single())
        assertEquals(LearnedReading.BLOCKED_ADJUST, learned.ranked(reading, LearnedRank.BLOCKED).adjustments(now).values.single())
        assertEquals(LearnedReading.PINNED_ADJUST, learned.ranked(reading, LearnedRank.PINNED).adjustments(now + 3650 * day).values.single())
        assertTrue(learned.without(reading).readings.isEmpty())
    }

    @Test
    fun undoTakesBackOnlyWhatTheCommitTaught() {
        val before = Learned().committed("hon", candidate("本"), now)
        val after = before.committed("hon wo yomu", sentence, now)
        // Meanwhile the person ranked another reading in the settings.
        val other = LearnedReading("ai", "愛", 1, now)
        val undone = after.ranked(other, LearnedRank.PINNED).uncommitted("hon wo yomu", sentence, before)
        assertEquals(setOf("hon" to "本", "ai" to "愛"), undone.readings.keys)
        assertEquals(1, undone.readings.getValue("hon" to "本").count)
    }

    @Test
    fun theFileRoundTripsAndKeepsWhatItDoesNotKnow() {
        val learned = Learned().committed("shu", candidate("書"), now).let { it.ranked(it.readings.values.single(), LearnedRank.DEMOTED) }
        assertEquals(learned.readings, LearnedFormat.read(LearnedFormat.write(learned, now))!!.readings)
        val newer = """{"format_version": 9, "later": true, "readings": [
            {"input": "shu", "text": "書", "count": 2, "used_utc_ms": 5, "rank": "sideways", "note": "x"},
            {"input": "Not Letters", "text": "x"}, {"input": "a"}, 7]}"""
        val read = assertNotNull(LearnedFormat.read(newer)).let { LearnedFormat.read(newer)!! }
        val reading = read.readings.values.single()
        assertEquals(LearnedRank.NORMAL, reading.rank)
        val written = LearnedFormat.write(read, now)
        // Never a lower version, and the unknown members are still there.
        assertTrue("\"format_version\": 9" in written && "\"later\": true" in written)
        assertTrue("\"note\": \"x\"" in written && "\"rank\": \"sideways\"" in written)
        // Negative: a damaged file is not read.
        assertNull(LearnedFormat.read("[1, 2"))
    }

    @Test
    fun theLanguagesWrittenAreKeptUndoneAndExported() {
        val once = Learned().committed("shu", candidate("書"), now)
        assertEquals(LanguageUse().committed(candidate("書")), once.languages)
        val read = LearnedFormat.read(LearnedFormat.write(once, now))!!
        assertEquals(once.languages, read.languages)
        assertTrue(read.extra.keys.none { it == "language_use" })
        // Backspace right after a commit takes the count back too.
        val twice = once.committed("shu", candidate("書"), now)
        assertEquals(once.languages, twice.uncommitted("shu", candidate("書"), once).languages)
        // An import keeps the side that saw more, either way round.
        assertEquals(twice.languages, once.merged(twice, now).languages)
        assertEquals(twice.languages, twice.merged(once, now).languages)
        // Negative: counts that are not three numbers each are not read.
        val broken = """{"format_version": 1, "readings": [], "language_use": {"long": [1, 2], "recent": [0, 0, -1]}}"""
        assertEquals(LanguageUse(), LearnedFormat.read(broken)!!.languages)
    }

    /**
     * Import and export (user decision 2026-11-13): an export is the plain file also while the
     * store is encrypted; an import adds what is missing and keeps the copy used later; text
     * that is not a learned readings file changes nothing.
     */
    @Test
    fun exportIsPlainAndImportNeverReplacesNewerLearning() {
        val key = aesKey(3)
        val source = MixedLearning(File(folder.root, "a.json"), File(folder.root, "a.kenc")) { key }
        source.setEncrypted(true)
        source.update { it.committed("shu", candidate("書"), now).committed("ben", candidate("本"), now) }
        val exported = source.export()
        assertTrue("書" in exported && "\"format_version\"" in exported)
        val target = MixedLearning(File(folder.root, "b.json"), File(folder.root, "b.kenc")) { key }
        target.update { l -> l.committed("shu", candidate("書"), now + day).let { it.ranked(it.readings.values.single(), LearnedRank.PINNED) } }
        assertEquals(2, target.import(exported))
        assertEquals(setOf("shu" to "書", "ben" to "本"), target.current.readings.keys)
        // The copy used later (this device's, pinned) stays.
        assertEquals(LearnedRank.PINNED, target.current.readings.getValue("shu" to "書").rank)
        val before = target.current
        assertNull(target.import("[1, 2"))
        assertEquals(before, target.current)
    }

    private fun aesKey(seed: Int): SecretKey = SecretKeySpec(ByteArray(32) { (it * seed).toByte() }, "AES")

    /**
     * PLAN §14 (`privacy.learned_encrypted`): turning encryption on seals the readings and
     * removes the plain file, a new process reads them back, and turning it off writes the plain
     * file again and removes the sealed one.
     */
    @Test
    fun encryptionSealsTheFileAndTurnsOffAgain() {
        val file = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        val key = aesKey(3)
        val store = MixedLearning(file, sealed) { key }
        store.update { it.committed("shu", candidate("書"), now) }
        store.flush()
        assertTrue(file.isFile && !sealed.exists() && "書" in file.readText())
        store.setEncrypted(true)
        store.flush()
        assertTrue("the plain file stayed", sealed.isFile && !file.exists())
        assertFalse("the sealed file shows the text", "書" in String(sealed.readBytes()) || "shu" in String(sealed.readBytes()))
        // A later change stays sealed, and a new process reads it without being told the setting.
        store.update { it.committed("ben", candidate("本"), now) }
        store.flush()
        assertFalse(file.exists())
        val reopened = MixedLearning(file, sealed) { key }
        assertEquals(setOf("shu" to "書", "ben" to "本"), reopened.current.readings.keys)
        reopened.setEncrypted(false)
        reopened.flush()
        assertTrue(file.isFile && !sealed.exists())
        assertEquals(reopened.current.readings, MixedLearning(file, sealed) { key }.current.readings)
    }

    /**
     * Negative: a sealed file the key does not open is moved aside and nothing of it is read; a
     * sealed file of a newer container version is left untouched and never replaced.
     */
    @Test
    fun aSealedFileThatCannotBeReadIsNeverOverwritten() {
        val file = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        MixedLearning(file, sealed) { aesKey(3) }.run {
            setEncrypted(true)
            update { it.committed("shu", candidate("書"), now) }
            flush()
        }
        val bytes = sealed.readBytes()
        val other = MixedLearning(file, sealed) { aesKey(5) }
        assertTrue(other.current.readings.isEmpty())
        assertTrue(!sealed.exists() && File(sealed.path + ".unreadable").readBytes().contentEquals(bytes))
        val newer = bytes.copyOf().also { it[4] = (LearnedSeal.CONTAINER + 1).toByte() }
        sealed.writeBytes(newer)
        val later = MixedLearning(file, sealed) { aesKey(3) }
        later.update { it.committed("ben", candidate("本"), now) }
        later.setEncrypted(false)
        later.flush()
        assertTrue("a newer file was replaced", sealed.readBytes().contentEquals(newer) && !file.exists())
    }

    /**
     * Review3 B2 (Clear learning data): a write that fails is reported, and a reopened store still
     * finds the readings, so the settings never claim a clear that did not happen. The retry
     * writes again although memory is already empty, and a reopened store then finds nothing.
     */
    @Test
    fun clearReportsAFailedWriteAndTheRetryWritesAgain() {
        val file = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        val store = MixedLearning(file, sealed) { aesKey(3) }
        store.update { it.committed("shu", candidate("書"), now) }.get()
        // Injected failure: the temporary file of the atomic write is a directory.
        val tmp = File(file.path + ".tmp").apply { mkdirs(); File(this, "block").writeText("x") }
        assertFalse(store.clear().get())
        assertTrue(store.current.readings.isEmpty())
        assertEquals(setOf("shu" to "書"), MixedLearning(file, sealed) { aesKey(3) }.current.readings.keys)
        tmp.deleteRecursively()
        assertTrue(store.clear().get())
        assertTrue(MixedLearning(file, sealed) { aesKey(3) }.current.readings.isEmpty())
        // A sealed store whose key is out of reach reports the failure too.
        val locked = MixedLearning(File(folder.root, "l.json"), File(folder.root, "l.kenc")) { error("no key") }
        locked.setEncrypted(true)
        assertFalse(locked.clear().get())
    }

    /**
     * Review3 B3: deleting one reading reports a failed write; the retry is idempotent (the reading
     * is already gone from memory, the forced write still goes to disk) and writes the current
     * state, so a deletion that succeeded in between is never undone by an older snapshot.
     */
    @Test
    fun aFailedDeletionRetriesWithoutRestoringOthers() {
        val file = File(folder.root, "learned.json")
        val sealed = File(folder.root, "learned.kenc")
        val store = MixedLearning(file, sealed) { aesKey(3) }
        store.update { it.committed("shu", candidate("書"), now).committed("ben", candidate("本"), now) }.get()
        val shu = "shu" to "書"
        val ben = "ben" to "本"
        fun delete(key: Pair<String, String>) = store.update(force = true) { l -> l.readings[key]?.let(l::without) ?: l }
        val tmp = File(file.path + ".tmp").apply { mkdirs(); File(this, "block").writeText("x") }
        assertFalse(delete(shu).get())
        assertEquals(setOf(shu, ben), MixedLearning(file, sealed) { aesKey(3) }.current.readings.keys)
        tmp.deleteRecursively()
        // Another deletion succeeds meanwhile; it writes memory as it is now (書 already gone).
        assertTrue(delete(ben).get())
        assertTrue(delete(shu).get())
        assertTrue(MixedLearning(file, sealed) { aesKey(3) }.current.readings.isEmpty())
    }

    /** A partial prefix commit teaches only the consumed span, never the unconsumed remainder. */
    @Test
    fun prefixCommitTeachesOnlyConsumedSpan() {
        val prefix = candidate("元", Triple(0, 4, "元"), sentence = false)
        val learned = Learned().committed("yuanzhe", prefix, now)
        assertEquals(setOf("yuan" to "元"), learned.readings.keys)
        assertFalse(learned.readings.containsKey("yuanzhe" to "元"))
    }

    /**
     * Device feedback (2026-11-27): a phrase chosen piece by piece (`xiongziyu` → 熊, 子, 禹) is
     * learned as one, and offered for the same letters with its uses counted; blocked, demoted
     * and faded phrases are not offered, pinned ones lead.
     */
    @Test
    fun aPhraseChosenPieceByPieceIsOfferedForItsLetters() {
        val once = Learned().used("xiong zi yu", "熊子禹", now)
        assertEquals(listOf("熊子禹"), once.phrases("xiongziyu", now).map { it.text })
        assertEquals(1, once.phrases("XiongZiYu", now).single().count)
        val twice = once.used("xiongziyu", "熊子禹", now + day)
        // Both count on: the second one did not start again from one.
        assertTrue(twice.readings.values.single().strength(now + day) > once.readings.values.single().strength(now))
        assertEquals(2, twice.phrases("xiongziyu", now + day).single().count)
        // Other letters, and nothing to learn.
        assertTrue(twice.phrases("xiongzi", now).isEmpty())
        assertEquals(twice, twice.used("", "熊", now))
        assertEquals(twice, twice.used("xiong", "", now))
        // The most used first; a pinned one before it; blocked, demoted and faded ones never.
        val two = twice.used("xiongziyu", "雄自愈", now + day)
        assertEquals(listOf("熊子禹", "雄自愈"), two.phrases("xiongziyu", now + day).map { it.text })
        val pinned = two.ranked(two.readings.getValue("xiongziyu" to "雄自愈"), LearnedRank.PINNED)
        assertEquals("雄自愈", pinned.phrases("xiongziyu", now + day).first().text)
        val blocked = two.ranked(two.readings.getValue("xiongziyu" to "熊子禹"), LearnedRank.BLOCKED)
        assertEquals(listOf("雄自愈"), blocked.phrases("xiongziyu", now + day).map { it.text })
        val demoted = two.ranked(two.readings.getValue("xiongziyu" to "熊子禹"), LearnedRank.DEMOTED)
        assertEquals(listOf("雄自愈"), demoted.phrases("xiongziyu", now + day).map { it.text })
        assertTrue(once.phrases("xiongziyu", now + 400 * day).isEmpty())
    }
}
