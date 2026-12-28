package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import kotlin.math.ln
import kotlin.math.pow

/**
 * Estimates which of the three languages the person is writing (PLAN §9.10), so letters that read
 * in several of them come out in the likely one. Nothing about it is a fixed weight: three pieces
 * of evidence are mixed for every composition ([share]) and turned into what each language's
 * candidates cost on top ([weights]).
 *
 * - [long]: what they committed over the last few hundred commits;
 * - [recent]: what they committed over the last few;
 * - the text before the cursor ([context]).
 *
 * How well the letters themselves read in each language is the engine's part: it adds these
 * weights to its own cost of every reading.
 *
 * Notes: pure and immutable; unit-tested (LanguageUseTest). Counts fade by commit, not by time.
 * The lists are indexed by [Lang]. Stored with the learned readings ([LearnedFormat]), cleared
 * and exported with them.
 */
data class LanguageUse(val long: List<Double> = NONE, val recent: List<Double> = NONE) {
    /**
     * Records that [candidate] was committed.
     * Inputs: [passed] is the language of the first candidate when another one was chosen: going
     * past the list's own favorite says more than taking it, so it counts [CHOSEN] times.
     */
    fun committed(candidate: SnapshotCandidate, passed: Lang? = null): LanguageUse =
        add(shares(candidate), if (passed != null && passed != candidate.target) CHOSEN else 1.0)

    /** Records that [text] was committed as it is (letters as typed, a phrase the person taught). */
    fun committed(text: String): LanguageUse = context(text)?.let { add(it.first, 1.0) } ?: this

    /** Lets the counts fade by one commit and adds [shares], which sum to 1, [times] times. */
    private fun add(shares: List<Double>, times: Double) = LanguageUse(
        long.mapIndexed { i, n -> n * LONG_FADE + shares[i] * times },
        recent.mapIndexed { i, n -> n * RECENT_FADE + shares[i] * times },
    )

    /**
     * Returns the share of each language in what comes next, summing to 1.
     * Inputs: [primary] is the main language of the settings, which only stands in for the use
     * not seen yet; [before] is the text before the cursor ("" where it may not be read), which
     * decides at most [contextShare]; of the rest, [habitShare] is the long habit and what is left
     * the last few commits (`mixed.context_percent`, `mixed.habit_percent`).
     */
    fun share(primary: Lang, before: String, contextShare: Double = CONTEXT_SHARE, habitShare: Double = HABIT_SHARE): List<Double> {
        val start = Lang.entries.map { if (it == primary) START_PRIMARY else START_OTHER }
        val habit = normal(long.zip(start) { n, s -> n + s })
        // The last commits weigh little until there are some; until then habit speaks for them.
        val lately = normal(recent.zip(habit) { n, h -> n + h })
        val text = context(before)
        val trust = contextShare * (text?.second ?: 0.0)
        return Lang.entries.indices.map { i ->
            (1 - trust) * (habitShare * habit[i] + (1 - habitShare) * lately[i]) + trust * (text?.first?.get(i) ?: 0.0)
        }
    }

    /**
     * Returns each language's weight for the engine ([com.yuanzhe.kotomo.engine.Core.Options]): 0
     * for the likeliest, down to −[MAX_STEPS] for one that is hardly ever written, a step for each
     * [STEPS_PER_NAT]th of a nat it is less likely. Inputs as [share].
     */
    fun weights(primary: Lang, before: String, contextShare: Double = CONTEXT_SHARE, habitShare: Double = HABIT_SHARE): List<Int> {
        val share = share(primary, before, contextShare, habitShare)
        val best = share.max()
        return share.map { -(ln(best / it.coerceAtLeast(1e-9)) * STEPS_PER_NAT).toInt().coerceAtMost(MAX_STEPS) }
    }

    companion object {
        /** No use seen yet. */
        val NONE = listOf(0.0, 0.0, 0.0)

        /** Half of what was written fades after 300 commits, and after 4. */
        private val LONG_FADE = 0.5.pow(1.0 / 300)
        private val RECENT_FADE = 0.5.pow(1.0 / 4)
        /** What a language counts as before any use: the main one [START_PRIMARY] commits. */
        private const val START_PRIMARY = 3.0
        private const val START_OTHER = 1.0
        /** The designed share of habit, against the last commits, in what the text before the cursor leaves. */
        private const val HABIT_SHARE = 0.4
        /** The designed part the text before the cursor decides when it is long enough. */
        private const val CONTEXT_SHARE = 0.4
        private const val CHOSEN = 2.5
        /** One step is 40 cost units in the engine (`kWeightStep`, core/mixed/session.cc). */
        private const val STEPS_PER_NAT = 16.0
        /** 2400 units: the other two languages stay among the first candidates (conversion corpus). */
        private const val MAX_STEPS = 60
        /** How much less each character or word counts than the one after it. */
        private const val CONTEXT_FADE = 0.88
        /** The characters and words that make the text before the cursor fully trusted. */
        private const val CONTEXT_FULL = 4.0
        /** What a word of capitals (PPT, OK) counts: every language's text has those. */
        private const val CAPITALS = 0.3

        /** Scales [counts] to sum to 1. */
        private fun normal(counts: List<Double>): List<Double> = counts.sum().let { sum -> counts.map { it / sum } }

        /**
         * Returns how much of [candidate] is in each language: its English words by their letters,
         * the rest in the language it is written in.
         */
        internal fun shares(candidate: SnapshotCandidate): List<Double> {
            val out = doubleArrayOf(0.0, 0.0, 0.0)
            for (piece in candidate.pieces) {
                val lang = if (piece.origin == Origin.ENGLISH) Lang.ENGLISH else candidate.target
                out[lang.ordinal] += (piece.end - piece.begin).coerceAtLeast(1).toDouble()
            }
            if (candidate.pieces.isEmpty()) out[candidate.target.ordinal] = 1.0
            return normal(out.toList())
        }

        /**
         * Reads the languages of [text], the end counting most: kana are Japanese, and so are the
         * ideographs of a sentence that has kana; other ideographs are Chinese; Latin words English.
         * Returns: each language's share, and how far to trust it (0–1, by how much there was to
         * read); null without a letter in any of them.
         */
        fun context(text: String): Pair<List<Double>, Double>? {
            val out = doubleArrayOf(0.0, 0.0, 0.0)
            var worth = 1.0
            for (sentence in text.split(SENTENCE_END).asReversed()) {
                val kana = sentence.any(::isKana)
                for (token in TOKEN.findAll(sentence).toList().asReversed()) {
                    val word = token.value
                    val lang = when {
                        word[0].code < 0x250 -> Lang.ENGLISH
                        kana -> Lang.JAPANESE
                        else -> Lang.CHINESE
                    }
                    val capitals = lang == Lang.ENGLISH && word.length <= 4 && word.none { it.isLowerCase() }
                    out[lang.ordinal] += if (capitals) worth * CAPITALS else worth
                    worth *= CONTEXT_FADE
                }
            }
            val sum = out.sum()
            return if (sum == 0.0) null else normal(out.toList()) to (sum / CONTEXT_FULL).coerceAtMost(1.0)
        }

        private fun isKana(c: Char) = c in '\u3041'..'\u30ff'
        private val SENTENCE_END = Regex("[。！？.!?\\n]")
        /** A Latin word, or one kana or ideograph. */
        private val TOKEN = Regex("[A-Za-z\\u00C0-\\u024F]+|[\\u3041-\\u3096\\u30A1-\\u30FA\\u30FC]|\\p{IsHan}")
    }
}
