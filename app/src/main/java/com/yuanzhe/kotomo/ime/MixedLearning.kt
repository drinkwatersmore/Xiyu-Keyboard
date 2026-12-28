/**
 * [INPUT]: 读取混合候选、设置和版本化读法文件。
 * [OUTPUT]: 提供读法权重、学习撤销、密封格式和密钥。update 与 clear 返回写盘结果的 Future。
 * [POS]: 独立于上下文排序记录。文件线程共用密钥时串行创建。删词和清除只在后台线程等待写盘结果。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.dictionary.Json
import com.yuanzhe.kotomo.dictionary.list
import com.yuanzhe.kotomo.dictionary.long
import com.yuanzhe.kotomo.dictionary.str
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import com.yuanzhe.kotomo.settings.readVersioned
import com.yuanzhe.kotomo.settings.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/** Names what the person decided about a learned reading (PLAN §9.8). */
enum class LearnedRank { NORMAL, DEMOTED, BLOCKED, PINNED }

/**
 * Says how a reading was chosen, and so how much one choice of it counts (the uses added to
 * [LearnedReading]; doc/en-us/personal-learning.md): going out of one's way for a candidate says
 * more than taking what stood first.
 */
internal object Choice {
    /** Letters typed as they are, or a word made of pieces chosen one after another. */
    const val COMPOSED = 1.8
    /** Chosen right after the person deleted another reading of the same letters. */
    const val CORRECTED = 2.0
    const val TYPED = 1.0
    private const val TAKEN = 0.3
    /** What taking a candidate the engine is sure of still counts, as a part of [TAKEN]. */
    private const val SURE = 0.1

    /**
     * What taking the first candidate with space, Enter or punctuation counts, when the list gave
     * it the likelihood [p]: the surer the list was, the less is learned from agreeing with it, so
     * a first place never strengthens itself.
     */
    fun taken(p: Double): Double = TAKEN * maxOf(1 - p, SURE)

    /** What tapping the candidate at [place] of the bar (0 first) counts. */
    fun tapped(place: Int): Double = when {
        place <= 0 -> 0.6
        place == 1 -> 1.0
        place < 5 -> 1.3
        else -> 1.6
    }

    /** The likelihood of [candidates]' entry [at], from the engine's costs (500 units per nat). */
    fun likelihood(candidates: List<SnapshotCandidate>, at: Int): Double {
        val own = candidates.getOrNull(at)?.cost ?: return 1.0
        // Written around its own cost, so nothing overflows; the far end of a full list adds nothing.
        return 1 / candidates.take(LISTED).sumOf { exp((own - it.cost) / 500.0) }.coerceAtLeast(1.0)
    }

    private const val LISTED = 40
}

/**
 * How strongly choices rank words, from the person's settings (`learning.*`): each choice counts
 * [speed] times (at 1 two deliberate picks reach the front), [recentShare] of a word's rank
 * follows the last days, and the rest halves after [lastingDays] days without use.
 */
data class LearnTuning(val speed: Double = 1.0, val recentShare: Double = LearnedReading.RECENT_SHARE, val lastingDays: Double = LearnedReading.LASTING_DAYS)

/**
 * Holds one reading Mixed mode learned (PLAN §9.9): the letters typed ([input], lower case,
 * without spaces), the [text] they were committed as, how many times in all ([count]), when last
 * ([usedUtcMs]) and what the person decided about it ([rank]).
 *
 * Notes: the uses that rank it are kept twice, as they stood at [usedUtcMs]: [recent] halves
 * every [RECENT_DAYS] and follows what is being written about, [lasting] every
 * [LearnTuning.lastingDays] and holds the habit. A file written before they existed gets them from its count ([seeded]).
 * [extra] keeps members this version does not know.
 */
data class LearnedReading(
    val input: String,
    val text: String,
    val count: Int = 0,
    val usedUtcMs: Long = 0,
    val rank: LearnedRank = LearnedRank.NORMAL,
    val extra: Map<String, Any?> = emptyMap(),
    val recent: Double = 0.0,
    val lasting: Double = seeded(count),
) {
    /**
     * Returns what the engine is told about this reading at [nowUtcMs] (`Request::adjust`,
     * core/mixed/request.h): minus its uses in hundredths, or what the person decided about it.
     * Notes: rounded to [STEP] hundredths, so a few minutes' fading changes (and sends) nothing.
     */
    fun adjust(nowUtcMs: Long, tuning: LearnTuning = LearnTuning()): Int = when (rank) {
        LearnedRank.PINNED -> PINNED_ADJUST
        LearnedRank.BLOCKED -> BLOCKED_ADJUST
        LearnedRank.DEMOTED -> DEMOTED_ADJUST
        LearnedRank.NORMAL -> -((strength(nowUtcMs, tuning) * 100 / STEP).roundToInt() * STEP).coerceAtMost(MOST_USES)
    }

    /** The uses that count at [nowUtcMs], as [tuning] weighs them: the recent and the lasting ones, each faded. */
    fun strength(nowUtcMs: Long, tuning: LearnTuning = LearnTuning()): Double = tuning.speed * (
        tuning.recentShare * faded(recent, RECENT_DAYS, nowUtcMs) + (1 - tuning.recentShare) * faded(lasting, tuning.lastingDays, nowUtcMs)
    )

    /** This reading chosen once more at [nowUtcMs], counting [weight] uses ([Choice]). */
    fun chosen(nowUtcMs: Long, weight: Double, tuning: LearnTuning = LearnTuning()): LearnedReading = copy(
        count = (count + 1).coerceIn(1, Learned.MAX_COUNT),
        // After a clock was set back, what is left counts as it stood: nothing fades twice.
        usedUtcMs = nowUtcMs,
        recent = (faded(recent, RECENT_DAYS, nowUtcMs) + weight).coerceAtMost(MOST),
        lasting = (faded(lasting, tuning.lastingDays, nowUtcMs) + weight).coerceAtMost(MOST),
    )

    /** This reading after the person took it back for another one: half of its uses are left. */
    fun halved(): LearnedReading = copy(recent = recent / 2, lasting = lasting / 2)

    /** [uses] as they stood at [usedUtcMs], halved every [days] since; a time ahead of the clock fades nothing. */
    private fun faded(uses: Double, days: Double, nowUtcMs: Long): Double =
        uses * 0.5.pow((nowUtcMs - usedUtcMs).coerceAtLeast(0) / DAY_MS / days)

    companion object {
        const val RECENT_DAYS = 3.0
        /** The designed values of [LearnTuning]. */
        const val LASTING_DAYS = 90.0
        const val RECENT_SHARE = 0.35
        /** Below this many uses a phrase the engines do not know is no longer offered. */
        const val FADED = 0.2
        /** From this many on, such a phrase stands first (`kPersonalPrior`, core/mixed/personal.h). */
        const val LEADS = 1.9

        /** The engine's value for a reading that always leads (`kPinned`, core/mixed/request.h). */
        const val PINNED_ADJUST = -32768
        const val DEMOTED_ADJUST = 3000

        /** The engine's value for a hidden reading (`kBlocked`, core/mixed/request.h). */
        const val BLOCKED_ADJUST = 32767
        /** The most uses the engine is told, in hundredths (`kMostUses`). */
        const val MOST_USES = 30000
        private const val STEP = 5
        private const val MOST = 1000.0
        private const val DAY_MS = 86_400_000.0

        /**
         * The lasting uses of a reading from a file without them. Its [count] rarely grew past one
         * (it was cut to a whole number after every fade), so one stands for a habit: enough to
         * keep the first place it had.
         */
        fun seeded(count: Int): Double = 3.54 * count.coerceIn(0, 3)
    }
}

/**
 * Holds every learned reading, keyed by input and text, how much each language is written
 * ([languages]), and the rules that change them.
 *
 * Notes: pure Kotlin; unit-tested (MixedLearningTest). [extra] keeps the file's unknown members;
 * [tuning] comes from the settings and is not in the file.
 */
data class Learned(
    val readings: Map<Pair<String, String>, LearnedReading> = emptyMap(),
    val extra: Map<String, Any?> = emptyMap(),
    val languages: LanguageUse = LanguageUse(),
    val tuning: LearnTuning = LearnTuning(),
) {
    /** The uses of [reading] that count at [nowUtcMs] ([LearnedReading.strength] as tuned). */
    fun strength(reading: LearnedReading, nowUtcMs: Long): Double = reading.strength(nowUtcMs, tuning)

    /**
     * Records that [candidate] was committed for the composition [raw] at [nowUtcMs]: the whole
     * input's reading and, when the candidate has several pieces, each piece's reading, and its
     * language ([LanguageUse.committed]).
     * Inputs: [passed] is the language of the list's first candidate when another was chosen;
     * [weight] how much this choice counts ([Choice]).
     * Returns: the new state; the same state when there is nothing to learn (no letters).
     * Notes: at most [MAX_READINGS] are kept; the weakest readings the person did not rank go
     * first. The pieces are learned beside the whole, but the engine rewards one or the other.
     */
    fun committed(raw: String, candidate: SnapshotCandidate, nowUtcMs: Long, passed: Lang? = null, weight: Double = Choice.TYPED): Learned {
        val keys = keys(raw, candidate)
        if (keys.isEmpty()) return this
        val next = readings.toMutableMap()
        for (key in keys) next[key] = (next[key] ?: LearnedReading(key.first, key.second)).chosen(nowUtcMs, weight, tuning)
        return copy(readings = capped(next, nowUtcMs), languages = languages.committed(candidate, passed))
    }

    /**
     * Records one use of the reading [input] → [text] at [nowUtcMs], counting [weight] uses: a
     * phrase the person built by choosing its pieces one after another (`xiongziyu` → 熊, 子, 禹
     * teaches 熊子禹), a learned phrase or the kana of the letters committed.
     * Returns: the same state for empty letters or text.
     * Notes: at most [MAX_READINGS] are kept, as in [committed].
     */
    fun used(input: String, text: String, nowUtcMs: Long, weight: Double = Choice.COMPOSED): Learned {
        val key = letters(input) to text
        if (key.first.isEmpty() || text.isEmpty()) return this
        val next = readings.toMutableMap()
        next[key] = (next[key] ?: LearnedReading(key.first, key.second)).chosen(nowUtcMs, weight, tuning)
        return copy(readings = capped(next, nowUtcMs))
    }

    /**
     * Records that the person deleted [text], just committed for [input], to choose another
     * reading: half of what it had is left. It never sinks below a reading never chosen, and one
     * the person ranked stays as it is.
     */
    fun mistaken(input: String, text: String): Learned {
        val key = letters(input) to text
        val reading = readings[key]?.takeIf { it.rank == LearnedRank.NORMAL } ?: return this
        return copy(readings = readings + (key to reading.halved()))
    }

    /**
     * Lists the learned texts of the letters [input] that are still remembered at [nowUtcMs],
     * pinned ones first, then the most used: what Mixed mode offers even when the engines do not
     * find it (a name never in the dictionary). Blocked, demoted and faded readings are left out.
     */
    fun phrases(input: String, nowUtcMs: Long): List<LearnedReading> {
        val key = letters(input)
        if (key.isEmpty()) return emptyList()
        return readings.values.filter { r ->
            r.input == key && r.rank != LearnedRank.BLOCKED && r.rank != LearnedRank.DEMOTED &&
                (r.rank == LearnedRank.PINNED || strength(r, nowUtcMs) >= LearnedReading.FADED)
        }.sortedWith(compareByDescending<LearnedReading> { it.rank == LearnedRank.PINNED }.thenByDescending { strength(it, nowUtcMs) })
    }

    /**
     * Adds the readings of an imported file ([other]) at [nowUtcMs]: a reading this device does
     * not have is added, and one both have keeps the copy used later, so an import never
     * replaces newer learning with older; this file's unknown members stay. The language counts
     * are the ones of whichever saw more.
     * Notes: at most [MAX_READINGS] are kept, as in [committed].
     */
    fun merged(other: Learned, nowUtcMs: Long): Learned {
        val next = readings.toMutableMap()
        for ((key, theirs) in other.readings) {
            val ours = next[key]
            if (ours == null || theirs.usedUtcMs > ours.usedUtcMs) next[key] = theirs
        }
        val more = if (other.languages.long.sum() > languages.long.sum()) other.languages else languages
        return copy(readings = capped(next, nowUtcMs), languages = more)
    }

    /** Drops the weakest readings the person did not rank until at most [MAX_READINGS] are left. */
    private fun capped(next: MutableMap<Pair<String, String>, LearnedReading>, nowUtcMs: Long): Map<Pair<String, String>, LearnedReading> {
        if (next.size > MAX_READINGS) {
            next.values.filter { it.rank == LearnedRank.NORMAL }.sortedBy { strength(it, nowUtcMs) }
                .take(next.size - MAX_READINGS).forEach { next -= it.input to it.text }
        }
        return next
    }

    /**
     * Takes a commit back (backspace right after it): the readings [committed] changed for
     * [raw] and [candidate] and the language counts return to what they were in [before], the rest
     * stays as it is now.
     */
    fun uncommitted(raw: String, candidate: SnapshotCandidate, before: Learned): Learned {
        return restored(keys(raw, candidate), before)
    }

    /** Puts the readings [keys] and the language counts back to what they were in [before]. */
    fun restored(keys: Set<Pair<String, String>>, before: Learned): Learned =
        copy(readings = readings - keys + before.readings.filterKeys { it in keys }, languages = before.languages)

    /** Returns the state with [reading]'s rank set to [rank]. */
    fun ranked(reading: LearnedReading, rank: LearnedRank): Learned {
        val key = reading.input to reading.text
        return copy(readings = readings + (key to (readings[key] ?: reading).copy(rank = rank)))
    }

    /** Returns the state without [reading]. */
    fun without(reading: LearnedReading): Learned = copy(readings = readings - (reading.input to reading.text))

    /** Returns what the engine is told at [nowUtcMs]: each reading's key and its non-zero adjustment. */
    fun adjustments(nowUtcMs: Long): Map<Pair<String, String>, Int> =
        readings.mapValues { it.value.adjust(nowUtcMs, tuning) }.filterValues { it != 0 }

    companion object {
        const val MAX_READINGS = 2000
        const val MAX_COUNT = 1000

        /**
         * Names the readings a commit of [candidate] for [raw] teaches: the whole input's and,
         * when the candidate has several pieces, each piece's.
         */
        fun keys(raw: String, candidate: SnapshotCandidate): Set<Pair<String, String>> {
            val keys = LinkedHashSet<Pair<String, String>>()
            val scope = if (!candidate.sentence && candidate.pieces.isNotEmpty()) {
                raw.substring(0, candidate.pieces.last().end.coerceAtMost(raw.length))
            } else {
                raw
            }
            letters(scope).takeIf { it.isNotEmpty() && candidate.text.isNotEmpty() }?.let { keys += it to candidate.text }
            if (candidate.pieces.size > 1) {
                for (piece in candidate.pieces) {
                    val typed = letters(raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length)))
                    if (typed.isNotEmpty() && piece.text.isNotEmpty()) keys += typed to piece.text
                }
            }
            return keys
        }

        /**
         * Whether [text], kept as the letters typed, may be a word worth remembering (Kotomo) and
         * not keys hit at random: letters only, of a word's length, with a vowel among every few.
         */
        fun wordLike(text: String): Boolean = text.length in 3..20 &&
            text.all { it in 'a'..'z' || it in 'A'..'Z' } && text.lowercase().split(VOWELS).all { it.length <= 4 }
        private val VOWELS = Regex("[aeiouy]")

        /** The letters of [raw] in lower case: what the engine keys a reading by. */
        fun letters(raw: String): String = raw.filter { it in 'a'..'z' || it in 'A'..'Z' }.lowercase()
    }
}

/**
 * Maps [Learned] to and from its JSON text (`doc/en-us/settings-format.md`, "Learned readings").
 *
 * Notes: unknown members are kept and written back; timestamps are UTC milliseconds; a file of a
 * newer format version is read for what this version knows and never written with a lower version.
 */
internal object LearnedFormat {
    const val VERSION = 1
    private const val FORMAT = "format_version"
    private const val UPDATED = "updated_utc_ms"
    private const val READINGS = "readings"
    private const val INPUT = "input"
    private const val TEXT = "text"
    private const val COUNT = "count"
    private const val USED = "used_utc_ms"
    private const val RECENT_USES = "recent_uses"
    private const val LASTING_USES = "lasting_uses"
    /** The most uses read from a file: a damaged number never outweighs everything. */
    private const val MOST = 1000.0
    private const val RANK = "rank"
    private const val LANGUAGES = "language_use"
    private const val LONG = "long"
    private const val RECENT = "recent"
    private const val MAX_TEXT = 256

    /** Reads a file. Returns: null when the text is not a JSON object (a damaged file). */
    fun read(text: String): Learned? {
        @Suppress("UNCHECKED_CAST")
        val o = runCatching { Json.parse(text) }.getOrNull() as? Map<String, Any?> ?: return null
        val readings = o.list(READINGS).orEmpty().mapNotNull { value ->
            @Suppress("UNCHECKED_CAST")
            val r = value as? Map<String, Any?> ?: return@mapNotNull null
            val input = r.str(INPUT)?.takeIf { it.isNotEmpty() && it.length <= MAX_TEXT && it == Learned.letters(it) } ?: return@mapNotNull null
            val written = r.str(TEXT)?.takeIf { it.isNotEmpty() && it.length <= MAX_TEXT } ?: return@mapNotNull null
            val rank = r.str(RANK)?.let { raw -> LearnedRank.entries.firstOrNull { it.name.lowercase() == raw } }
            val count = r.long(COUNT)?.coerceIn(0, Learned.MAX_COUNT.toLong())?.toInt() ?: 0
            // Both or neither: a file from before them has only the count.
            fun uses(name: String) = (r[name] as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 }?.coerceAtMost(MOST)
            val recent = uses(RECENT_USES)
            val lasting = uses(LASTING_USES)
            val counted = recent != null && lasting != null
            LearnedReading(
                input, written,
                count = count,
                usedUtcMs = r.long(USED)?.coerceAtLeast(0) ?: 0,
                rank = rank ?: LearnedRank.NORMAL,
                extra = r - setOfNotNull(INPUT, TEXT, COUNT, USED, RECENT_USES, LASTING_USES, RANK.takeIf { rank != null }),
                recent = if (counted) recent!! else 0.0,
                lasting = if (counted) lasting!! else LearnedReading.seeded(count),
            )
        }.take(Learned.MAX_READINGS)
        return Learned(readings.associateBy { it.input to it.text }, o - setOf(UPDATED, READINGS, LANGUAGES), languages(o[LANGUAGES]))
    }

    /** Reads the language counts; none for a member that is missing or not three finite counts each. */
    private fun languages(value: Any?): LanguageUse {
        val o = value as? Map<*, *> ?: return LanguageUse()
        fun counts(name: String) = (o[name] as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() }
            ?.takeIf { l -> l.size == LanguageUse.NONE.size && l.all { it.isFinite() && it >= 0 } }
        return LanguageUse(counts(LONG) ?: return LanguageUse(), counts(RECENT) ?: return LanguageUse())
    }

    /** Writes [learned] as JSON, stamped [nowUtcMs]. */
    fun write(learned: Learned, nowUtcMs: Long): String {
        val out = LinkedHashMap<String, Any?>()
        out[FORMAT] = maxOf((learned.extra[FORMAT] as? Long)?.toInt() ?: 0, VERSION)
        out[UPDATED] = nowUtcMs
        out[READINGS] = learned.readings.values.sortedWith(compareBy({ it.input }, { it.text })).map { r ->
            LinkedHashMap<String, Any?>(r.extra).apply {
                put(INPUT, r.input)
                put(TEXT, r.text)
                put(COUNT, r.count)
                put(USED, r.usedUtcMs)
                put(RECENT_USES, r.recent)
                put(LASTING_USES, r.lasting)
                // A rank this version could not read stays as it was until the person sets one.
                if (r.rank != LearnedRank.NORMAL) put(RANK, r.rank.name.lowercase())
            }
        }
        if (learned.languages != LanguageUse()) {
            out[LANGUAGES] = linkedMapOf(LONG to learned.languages.long, RECENT to learned.languages.recent)
        }
        learned.extra.forEach { (k, v) -> if (k != FORMAT) out[k] = v }
        return Json.write(out, indent = true)
    }
}

/**
 * Frames the learned readings' JSON text for the optional encryption at rest (PLAN §14;
 * `doc/en-us/settings-format.md`, "Learned readings"): magic, container version, a fresh IV,
 * then AES-256-GCM over the text with the first five bytes as associated data.
 *
 * Notes: the same layout as the clipboard history's container, with its own magic and key.
 */
internal object LearnedSeal {
    /** The container layout this build reads and writes. */
    const val CONTAINER = 1
    private val MAGIC = "KLRN".toByteArray(Charsets.US_ASCII)
    private const val IV = 12
    private const val TAG_BITS = 128
    private const val CIPHER = "AES/GCM/NoPadding"

    /** Returns the container version of [bytes], or null when they are not a sealed file. */
    fun container(bytes: ByteArray): Int? =
        if (bytes.size > MAGIC.size + 1 + IV && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) bytes[MAGIC.size].toInt() else null

    /** Encrypts and frames [text]; the cipher picks a fresh random IV (required by a Keystore key). */
    fun seal(text: String, key: SecretKey): ByteArray {
        val head = MAGIC + byteArrayOf(CONTAINER.toByte())
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        cipher.updateAAD(head)
        val body = cipher.doFinal(text.toByteArray())
        return head + cipher.iv + body
    }

    /**
     * Decrypts a container of [CONTAINER] layout.
     * Notes: throws GeneralSecurityException when the key does not fit or the bytes were changed.
     */
    fun open(bytes: ByteArray, key: SecretKey): String {
        val head = MAGIC.size + 1
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, head, IV))
        cipher.updateAAD(bytes, 0, head)
        return String(cipher.doFinal(bytes, head + IV, bytes.size - head - IV))
    }
}

/**
 * Keeps Mixed mode's learned readings in memory and in `files/keyboard/learned.json`, or sealed
 * in `learned.kenc` while the person turned encryption on (`privacy.learned_encrypted`), shared
 * by the keyboard and the settings app (one instance per process, [get]).
 *
 * Inputs: [file] the plain file, [sealed] the encrypted one, [key] gives the AES key (the
 * Keystore key in the app, a plain key in tests).
 * Notes: the keyboard records a commit only where the field allows learning (never in a
 * sensitive field, one that asks for no personalized learning, incognito mode or before the
 * first unlock, PLAN §14); the file never leaves the device; Privacy → Clear learning data
 * empties it ([LearningData]). [current] never touches the disk. Each change writes the whole
 * file on one background thread through an atomic replace. The form on disk is the one found
 * when the store opened until [setEncrypted] changes it; the other form is deleted only after
 * the new one was written, so a crash in between loses nothing (the newer file is read).
 */
class MixedLearning internal constructor(private val file: File, private val sealed: File, private val key: () -> SecretKey) {
    /** Whether changes are written sealed; follows the file found at start, then [setEncrypted]. */
    @Volatile private var encrypted = false
    /** A sealed file of a newer container version was found: it is never read or replaced. */
    @Volatile private var newer = false
    private val state = MutableStateFlow(load())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "kotomo-learned").apply { isDaemon = true } }

    /** Emits the readings after every change (the settings page and the keyboard follow it). */
    val flow: StateFlow<Learned> get() = state

    /** Returns the readings as they are now, without I/O. */
    val current: Learned get() = state.value

    /**
     * Applies [transform] and queues a write of the file when it changed something, or always
     * with [force].
     * Returns: the queued write's result (true when nothing needed writing); only a background
     * thread may wait on it.
     * Notes: [force] lets a retried deletion write again after memory already lost the reading.
     */
    fun update(force: Boolean = false, transform: (Learned) -> Learned): Future<Boolean> {
        var changed: Learned? = null
        state.update { old -> transform(old).also { if (it != old) changed = it } }
        val snapshot = changed ?: if (force) state.value else return CompletableFuture.completedFuture(true)
        val now = System.currentTimeMillis()
        return writer.submit<Boolean> { save(snapshot, now) }
    }

    /** Weighs what was learned as [tuning] says from now on (`learning.*`); the file does not change. */
    fun tune(tuning: LearnTuning) = state.update { it.copy(tuning = tuning) }

    /**
     * Turns the encryption of the file on or off (`privacy.learned_encrypted`): the readings are
     * written in the new form and the other file is deleted after that write succeeded.
     * Notes: called with the setting whenever it is read or changed; nothing happens when the
     * file already has that form. If the Keystore gives no key the plain file stays as it is.
     */
    fun setEncrypted(on: Boolean) {
        if (on == encrypted) return
        encrypted = on
        val now = System.currentTimeMillis()
        writer.execute { save(state.value, now) }
    }

    /**
     * Returns the readings as the text of an export file: the plain versioned JSON of
     * `learned.json`, also while the file on this device is encrypted (its key cannot leave the
     * device, so only a plain file can be read elsewhere).
     */
    fun export(): String = LearnedFormat.write(state.value, System.currentTimeMillis())

    /**
     * Merges an exported file's [text] into the readings ([Learned.merged]).
     * Returns: how many readings the file held, or null when it is not a learned readings file
     * (nothing changes then).
     * Notes: [text] comes from a file the person picked; [LearnedFormat.read] checks every entry.
     */
    fun import(text: String): Int? {
        val read = LearnedFormat.read(text) ?: return null
        update { it.merged(read, System.currentTimeMillis()) }
        return read.readings.size
    }

    /** Waits until every write asked for so far is on disk (tests). */
    internal fun flush() = writer.submit {}.get()

    /**
     * Reads the readings at start: the sealed file when it is the only one or the newer one,
     * otherwise the plain file.
     * Side effects: a file that cannot be decrypted or parsed is moved aside to
     * `<name>.unreadable`; a sealed file of a newer container version is left untouched and
     * nothing is written for this run, so newer data is never overwritten.
     */
    private fun load(): Learned {
        if (!sealed.isFile || (file.isFile && file.lastModified() > sealed.lastModified())) {
            return readVersioned(file, LearnedFormat::read) ?: Learned()
        }
        encrypted = true
        val bytes = runCatching { sealed.readBytes() }.getOrNull() ?: return Learned()
        val container = LearnedSeal.container(bytes)
        if (container != null && container > LearnedSeal.CONTAINER) {
            newer = true
            return Learned()
        }
        val read = if (container == null) null else runCatching { LearnedFormat.read(LearnedSeal.open(bytes, key())) }.getOrNull()
        if (read == null) runCatching { Files.move(sealed.toPath(), File(sealed.path + ".unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING) }
        return read ?: Learned()
    }

    /**
     * Writes [snapshot] in the form in force and then deletes the other form (writer thread).
     * Returns: true only when the snapshot is on disk and the other form is gone; false when
     * sealing, writing or deleting failed, or a newer sealed file blocks every write.
     */
    private fun save(snapshot: Learned, nowUtcMs: Long): Boolean {
        if (newer) return false
        val text = LearnedFormat.write(snapshot, nowUtcMs)
        val (target, other) = if (encrypted) sealed to file else file to sealed
        val bytes = if (!encrypted) text.toByteArray() else {
            runCatching { LearnedSeal.seal(text, key()) }.getOrNull() ?: return false
        }
        return writeAtomically(target, bytes) && gone(other)
    }

    /**
     * Forgets every reading and the language counts, keeping only the file's unknown members, and
     * deletes the damaged files set aside earlier, which may still hold readings.
     * Returns: the write's result, true only when the emptied file is on disk and no other form
     * or damaged copy is left; only a background thread may wait on it.
     * Notes: always writes, so a retry after a failed write forces the file to disk. A sealed file
     * of a newer version goes too: the person asked to forget everything.
     */
    fun clear(): Future<Boolean> {
        state.update { it.copy(readings = emptyMap(), languages = LanguageUse()) }
        val now = System.currentTimeMillis()
        return writer.submit<Boolean> {
            newer = false
            val saved = save(state.value, now)
            val damaged = listOf(file, sealed).map { gone(File(it.path + ".unreadable")) }
            saved && damaged.all { it }
        }
    }

    /** Whether [f] is absent after trying to delete it. */
    private fun gone(f: File) = !f.exists() || f.delete()

    companion object {
        private const val FILE = "keyboard/learned.json"
        private const val SEALED = "keyboard/learned.kenc"
        private const val KEY_ALIAS = "kotomo_learned"

        @Volatile private var instance: MixedLearning? = null

        /** Returns the process's store, reading the file on first use (never on a key). */
        fun get(context: Context): MixedLearning = instance ?: synchronized(this) {
            val dir = context.applicationContext.filesDir
            instance ?: MixedLearning(File(dir, FILE), File(dir, SEALED), ::keystoreKey).also { instance = it }
        }

        /**
         * Returns the learned readings' AES-256-GCM key from the Android Keystore, creating it
         * when missing; the key never leaves the Keystore.
         */
        @Synchronized internal fun keystoreKey(): SecretKey {
            val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (keystore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
