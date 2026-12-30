/**
 * [INPUT]: 依赖 LearningData、KeyboardMemory、PersonalFiles 与临时目录的实际写权限。
 * [OUTPUT]: 验证清除学习数据删什么、留什么，以及删不掉、读不出目录、写不进时如实报告，重试强制落盘。
 * [POS]: PLAN §8.8 与 review3 B2 的主机测试。混合读法和下一词的故障注入在 MixedLearningTest、PredictionsTest。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.settings.ChineseScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CompletableFuture

/** PLAN §8.8 Clear learning data: what goes and, as negative cases, what stays. */
class LearningDataTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun learnedFilesGoAndTheDeployedDataStays() {
        val user = folder.newFolder("user")
        File(user, "luna_pinyin.userdb").apply { mkdirs(); File(this, "CURRENT").writeText("x") }
        File(user, "luna_pinyin.userdb.txt").writeText("x")
        File(user, "sync").apply { mkdirs(); File(this, "a.txt").writeText("x") }
        File(user, "build").apply { mkdirs(); File(this, "luna_pinyin.prism.bin").writeText("x") }
        File(user, "user.yaml").writeText("x")
        // The person's dictionaries (PLAN §10.5) are plain-text tables beside the learned data.
        listOf("custom_phrase.txt", "kotomo_packs.txt", "kotomo_low.txt").forEach { File(user, it).writeText("x") }
        val profile = folder.newFolder("profile").also { File(it, "history.db").writeText("x") }
        assertTrue(LearningData.clearFiles(user, profile))
        assertEquals(setOf("build", "user.yaml", "custom_phrase.txt", "kotomo_packs.txt", "kotomo_low.txt"), user.list()!!.toSet())
        assertTrue(File(user, "build/luna_pinyin.prism.bin").isFile)
        assertTrue(profile.isDirectory && profile.list()!!.isEmpty())
    }

    @Test
    fun clearFilesReportsWhatStayed() { // negative: a learned database that cannot go is reported, not hidden
        val user = folder.newFolder("user2")
        val db = File(user, "luna_pinyin.userdb").apply { mkdirs(); File(this, "CURRENT").writeText("x") }
        val profile = folder.newFolder("profile2")
        val locked = db.setWritable(false, false)
        try {
            // Creating a probe file itself throws on read-only directories on Linux. Check the
            // effective permission first so we test clearFiles on both normal and privileged hosts.
            if (locked && !Files.isWritable(db.toPath())) {
                assertFalse(LearningData.clearFiles(user, profile))
                assertTrue(File(db, "CURRENT").isFile)
            } else {
                assertTrue(LearningData.clearFiles(user, profile))
                assertFalse(db.exists())
            }
        } finally {
            db.setWritable(true, false)
        }
    }

    /** Review3 B2: a learning directory that exists but cannot be listed is a failure, never an empty one. */
    @Test
    fun clearFilesReportsADirectoryItCannotList() {
        val profile = folder.newFolder("profile3")
        // A plain file where a directory belongs: listing it fails (as an I/O error or a denial would).
        val user = folder.newFile("user3")
        assertFalse(LearningData.clearFiles(user, profile))
        val mozc = folder.newFile("mozc3")
        assertFalse(LearningData.clearFiles(folder.newFolder("user4"), mozc))
        // Directories that are not there yet hold nothing to clear.
        assertTrue(LearningData.clearFiles(File(folder.root, "none"), File(folder.root, "none2")))
    }

    /** Review3 B2: the joined result is false when any store failed, threw or never answered. */
    @Test
    fun joinedFailsWhenAnyStoreFailed() {
        val ok = CompletableFuture.completedFuture(true)
        assertTrue(LearningData.joined(listOf(ok, ok)))
        assertFalse(LearningData.joined(listOf(ok, CompletableFuture.completedFuture(false))))
        assertFalse(LearningData.joined(listOf(CompletableFuture<Boolean>().apply { completeExceptionally(IllegalStateException()) }, ok)))
    }

    /**
     * Review3 B2: the keyboard memory reports a failed write; a forced retry writes although memory
     * already holds the cleared state, and a reopened memory reads the cleared file.
     */
    @Test
    fun keyboardMemoryRetryForcesTheWrite() {
        val file = File(folder.root, "keyboard/memory.json")
        val memory = KeyboardMemory(file) { null }
        memory.update { it.copy(lastMode = Mode.JAPANESE) }.get()
        val tmp = File(file.path + ".tmp").apply { mkdirs(); File(this, "block").writeText("x") }
        assertFalse(memory.update(force = true, transform = LearningData::forget).get())
        assertEquals(Mode.JAPANESE, KeyboardMemory(file) { null }.current.lastMode)
        tmp.deleteRecursively()
        // Unforced, nothing changed in memory and nothing is written: the stale file would stay.
        assertTrue(memory.update(transform = LearningData::forget).get())
        assertEquals(Mode.JAPANESE, KeyboardMemory(file) { null }.current.lastMode)
        assertTrue(memory.update(force = true, transform = LearningData::forget).get())
        assertNull(KeyboardMemory(file) { null }.current.lastMode)
    }

    /** Review3 B2: personal training files that cannot be listed or deleted make clear fail, so the settings can say so. */
    @Test
    fun personalFilesClearFailsWhenAFileStays() {
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(32), "AES")
        val notADirectory = folder.newFile("personal")
        assertTrue(runCatching { PersonalFiles(notADirectory) { key }.clear() }.isFailure)
        val dir = folder.newFolder("personal2")
        File(dir, "sub").apply { mkdirs(); File(this, "x").writeText("x") }
        File(dir, "samples").writeText("x")
        assertTrue(runCatching { PersonalFiles(dir) { key }.clear() }.isFailure)
        // The other files still went.
        assertFalse(File(dir, "samples").exists())
    }

    @Test
    fun memoryKeepsOnlyFixedModes() {
        val memory = Memory(
            lastMode = Mode.CHINESE,
            apps = mapOf(
                "a" to AppMemory(mode = Mode.JAPANESE, script = ChineseScript.TAIWAN),
                "b" to AppMemory(mode = Mode.CHINESE, pinned = Mode.ENGLISH),
            ),
            emoji = EmojiMemory(listOf("🐱"), mapOf("🐱" to 3)),
        )
        val cleared = LearningData.forget(memory)
        assertNull(cleared.lastMode)
        assertFalse("a" in cleared.apps)
        assertEquals(AppMemory(pinned = Mode.ENGLISH), cleared.app("b"))
        assertEquals(EmojiMemory(), cleared.emoji)
    }
}
