/**
 * [INPUT]: 接收先后上屏的两个词，以及加密用的密钥。
 * [OUTPUT]: NextWordTable 按前词给出接下来的词。NextWords 保存词对，clear 返回删文件结果的 Future。
 *           PreviousWord 记前词，每次上屏给出 NextWordStep，退格恢复时按它只撤这一次并还原前词。
 * [POS]: 主线程只查内存，专用线程读写词对文件。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.settings.writeAtomically
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey

/**
 * The person's own "what comes next" memory (`mixed.predict`): after a commit, the texts they
 * committed next after the same text before, most used first. Kept as `prev \t next \t count`
 * lines, at most [MAX] of them, the least used dropped first.
 *
 * Notes: pure; unit-tested (PredictionsTest). [NextWords] keeps it in a file.
 */
data class NextWordTable(val counts: Map<Pair<String, String>, Int> = emptyMap()) {
    /** One more time [next] was committed right after [prev]. */
    fun learned(prev: String, next: String): NextWordTable {
        val p = key(prev)
        val n = next.trim()
        if (p.isEmpty() || n.isEmpty() || n.length > MAX_TEXT) return this
        val map = counts.toMutableMap()
        map[p to n] = (map[p to n] ?: 0) + 1
        if (map.size > MAX) {
            // The least used go first (ties: kept in the order they came).
            map.entries.sortedBy { it.value }.take(map.size - MAX).forEach { map.remove(it.key) }
        }
        return NextWordTable(map)
    }

    /** Takes one use of [next] after [prev] back (the person deleted it for another word). */
    fun unlearned(prev: String, next: String): NextWordTable {
        val k = key(prev) to next.trim()
        val n = counts[k] ?: return this
        return NextWordTable(if (n > 1) counts + (k to n - 1) else counts - k)
    }

    /** This table with the uses of [other] added. */
    fun plus(other: NextWordTable): NextWordTable {
        if (other.counts.isEmpty()) return this
        val map = counts.toMutableMap()
        for ((k, n) in other.counts) map[k] = (map[k] ?: 0) + n
        return NextWordTable(map.entries.sortedByDescending { it.value }.take(MAX).associate { it.key to it.value })
    }

    /** What followed [prev] before, most used first, at most [limit]. */
    fun after(prev: String, limit: Int): List<String> {
        val text = prev.trim()
        // The longest end of the text before that something followed: 今天我们 finds what followed 我们.
        for (n in minOf(KEY_CHARS, text.length) downTo 1) {
            val p = text.takeLast(n)
            val found = counts.entries.filter { it.key.first == p }.sortedByDescending { it.value }.take(limit).map { it.key.second }
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    /** The table as lines. */
    fun write(): String = counts.entries.joinToString("\n") { (k, v) -> "${k.first}\t${k.second}\t$v" }

    companion object {
        const val MAX = 4000
        /** The longest text remembered as a next word or phrase. */
        const val MAX_TEXT = 24
        /** The characters of the text before that a memory is keyed by (its end). */
        const val KEY_CHARS = 4

        /** The key of a text before: its last few characters, trimmed. */
        fun key(text: String): String = text.trim().takeLast(KEY_CHARS)

        /**
         * Whether [next], just committed, stands right after [prev] in the field, so that one may
         * be remembered as following the other.
         * Inputs: [before] is the text before the cursor, [next] included.
         * Returns: false when anything but spaces came between them (punctuation, typed text, a
         * moved cursor, another field), or when [prev] or [next] is or ends in no word.
         */
        fun follows(before: String, prev: String, next: String): Boolean {
            val p = prev.trim()
            val n = next.trim()
            if (p.lastOrNull()?.isLetterOrDigit() != true || n.none { it.isLetterOrDigit() }) return false
            val text = before.trimEnd()
            return text.endsWith(n) && text.dropLast(n.length).trimEnd(' ').endsWith(p)
        }

        /** Reads lines written by [write]; malformed ones are skipped. */
        fun read(text: String): NextWordTable = NextWordTable(
            text.lineSequence().mapNotNull { line ->
                val parts = line.split('\t')
                val count = parts.getOrNull(2)?.toIntOrNull() ?: return@mapNotNull null
                if (parts.size != 3 || parts[0].isEmpty() || parts[1].isEmpty()) null else (parts[0] to parts[1]) to count
            }.toMap(),
        )

    }
}

/**
 * What one commit did to the next-word memory: the pair it added ([pair], null for none) and the
 * word before it ([previous], committed at [previousAt]), so taking the commit back removes exactly
 * this use and brings the word before back (review3 B5).
 */
internal data class NextWordStep(val pair: Pair<String, String>?, val previous: String, val previousAt: Long)

/**
 * The text last committed from the candidates and when, which the next commit may follow
 * (`mixed.predict`).
 * Notes: main thread; pure, unit-tested (PredictionsTest). Learning the pair is the caller's.
 */
internal class PreviousWord(private val windowMs: Long) {
    /** The text last committed; empty for none. */
    var text = ""
        private set
    private var at = 0L

    /**
     * Records a commit of [next] at [now] (uptime ms).
     * Inputs: [follows] says whether [next] stands right after the given previous text in the field.
     * Returns: the step, whose [NextWordStep.pair] is the pair to learn when [next] follows a
     * commit within [windowMs].
     */
    fun committed(next: String, now: Long, follows: (String) -> Boolean): NextWordStep {
        val pair = (text to next).takeIf { text.isNotEmpty() && now - at < windowMs && follows(text) }
        return NextWordStep(pair, text, at).also {
            text = next
            at = now
        }
    }

    /** Takes [step] back: the word before it is the previous word again. */
    fun undo(step: NextWordStep) {
        text = step.previous
        at = step.previousAt
    }

    /** Makes [previous] the previous word (a correction brings the word before the wrong one back). */
    fun set(previous: String) {
        text = previous
    }

    /** Forgets the previous word (another field, incognito). */
    fun clear() {
        text = ""
    }
}

/**
 * Keeps [NextWordTable] in memory and in `files/next_words.tsv`, or sealed in `next_words.kenc`
 * while the learned readings are encrypted (`privacy.learned_encrypted`), one instance per process.
 *
 * Notes: nothing here waits for the disk: the file is read on a background thread when the store
 * opens, and changes are written together [WRITE_AFTER_MS] after the first of them, through an
 * atomic replace. What is learned before the file was read is added to it.
 */
class NextWords internal constructor(private val file: File, private val sealed: File, private val key: () -> SecretKey) {
    private val disk = Executors.newSingleThreadScheduledExecutor { Thread(it, "kotomo-next-words").apply { isDaemon = true } }
    private var encrypted = false
    /** A sealed file of a newer version, or one whose key is out of reach, is never replaced. */
    private var untouchable = false
    private var cleared = false
    private var pending = false

    /** What is remembered, as it is now. */
    @Volatile var table: NextWordTable = NextWordTable()
        private set

    init {
        disk.execute(::load)
    }

    /** Records [next] after [prev]; written soon. */
    fun learn(prev: String, next: String) = change { it.learned(prev, next) }

    /** Takes one use of [next] after [prev] back. */
    fun unlearn(prev: String, next: String) = change { it.unlearned(prev, next) }

    /**
     * Forgets everything (the person cleared what Kotomo learned) and deletes the files.
     * Returns: true once both files are gone; false when one could not be deleted. Only a
     * background thread may wait on it. A retry deletes again.
     */
    @Synchronized
    fun clear(): Future<Boolean> {
        table = NextWordTable()
        cleared = true
        return disk.submit<Boolean> {
            val plain = !file.exists() || file.delete()
            val seal = !sealed.exists() || sealed.delete()
            plain && seal
        }
    }

    /** Turns the encryption of the file on or off, rewriting it in the new form. */
    fun setEncrypted(on: Boolean) = disk.execute {
        if (on == encrypted) return@execute
        encrypted = on
        save()
    }

    /** Waits until everything learned so far is on disk (tests). */
    internal fun flush() = disk.submit { save() }.get()

    @Synchronized
    private fun change(transform: (NextWordTable) -> NextWordTable) {
        val updated = transform(table)
        if (updated === table) return
        table = updated
        if (pending) return
        pending = true
        disk.schedule(::save, WRITE_AFTER_MS, TimeUnit.MILLISECONDS)
    }

    /** Reads the file (disk thread) and adds what was learned meanwhile. */
    private fun load() {
        encrypted = sealed.isFile
        val text = if (!encrypted) runCatching { file.readText() }.getOrNull() else {
            val bytes = runCatching { sealed.readBytes() }.getOrNull()
            untouchable = bytes?.let(LearnedSeal::container)?.let { it > LearnedSeal.CONTAINER } == true
            bytes?.let { runCatching { LearnedSeal.open(it, key()) }.getOrNull() }
        }
        synchronized(this) {
            // Cleared before the file was read: what it held stays forgotten.
            if (text != null && !cleared) table = NextWordTable.read(text).plus(table)
        }
    }

    /** Writes the table in the form in force and deletes the other form (disk thread). */
    private fun save() {
        val snapshot = synchronized(this) {
            pending = false
            table
        }
        if (untouchable) return
        if (snapshot.counts.isEmpty()) {
            file.delete()
            sealed.delete()
        } else if (encrypted) {
            val bytes = runCatching { LearnedSeal.seal(snapshot.write(), key()) }.getOrNull() ?: return
            if (writeAtomically(sealed, bytes)) file.delete()
        } else if (writeAtomically(file, snapshot.write())) {
            sealed.delete()
        }
    }

    companion object {
        private const val FILE = "next_words.tsv"
        private const val SEALED = "next_words.kenc"
        private const val WRITE_AFTER_MS = 2_000L

        @Volatile private var instance: NextWords? = null

        /** Returns the process's store; never before the first unlock. */
        fun get(context: Context): NextWords = instance ?: synchronized(this) {
            val dir = context.applicationContext.filesDir
            instance ?: NextWords(File(dir, FILE), File(dir, SEALED), MixedLearning::keystoreKey).also { instance = it }
        }
    }
}
