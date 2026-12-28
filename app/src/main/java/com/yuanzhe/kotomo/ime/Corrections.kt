/**
 * [INPUT]: 接收混合提交、词对和退格事件。
 * [OUTPUT]: Corrections 识别整词改选并返回原提交的学习记录。
 * [POS]: 将词对绑定到原提交，避免被后一次学习覆盖。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

/**
 * Notices when the person deletes what a Mixed composition just committed to choose another
 * reading of the same letters: the one deletion that says the choice was wrong
 * (doc/en-us/personal-learning.md).
 *
 * Notes: main thread; pure, unit-tested (CorrectionsTest). Deleting only a part, deleting more
 * than the commit, any other key in between, and typing something else afterwards are ordinary
 * editing and say nothing.
 */
internal class Corrections {
    /**
     * One commit that may turn out wrong: the composition typed ([raw]), what went into the field
     * ([written], with a space or punctuation after it), the reading's [text], and how to take back
     * what it taught.
     */
    class Commit(val raw: String, val text: String, val written: String, val revert: (Learned) -> Learned) {
        /** 只记录这次提交实际学到的搭配，保留空格和标点。 */
        var pair: Pair<String, String>? = null
            private set

        /** 后续的联想上屏不能覆盖这次提交的词对。 */
        fun paired(previous: String, next: String) {
            if (pair == null && (next == text || next == written)) pair = previous to next
        }
    }

    private var last: Commit? = null
    /** The characters of [last] still in the field; 0 once all of it was deleted. */
    private var left = 0

    /** Records a commit; the one before it stands. */
    fun committed(commit: Commit) {
        last = commit.takeIf { it.raw.isNotEmpty() && it.written.isNotEmpty() }
        left = commit.written.length
    }

    /** 仅在选词刚上屏、尚未退格时关联词对。 */
    fun paired(previous: String, next: String) {
        val commit = last ?: return
        if (left == commit.written.length) commit.paired(previous, next)
    }

    /**
     * Records a backspace that deletes from the field.
     * Inputs: [before] reads that many characters before the cursor; asked once per commit, at
     * the first backspace after it.
     */
    fun backspace(before: (Int) -> String?) {
        val commit = last ?: return
        if (left == commit.written.length && before(left) != commit.written) return forget()
        val typed = commit.written.substring(0, left)
        if (typed.isEmpty()) return forget()
        left -= Character.charCount(typed.codePointBefore(typed.length))
    }

    /** Records any other key outside a composition: nothing is deleted any more. */
    fun otherKey() {
        if (left != 0) forget()
    }

    /** Drops what is remembered (another field, a deletion of whole words, a moved cursor). */
    fun forget() {
        last = null
        left = 0
    }

    /**
     * Returns the commit that choosing [text] for the composition [raw] corrects, or null; either
     * way nothing stays remembered.
     */
    fun corrected(raw: String, text: String): Commit? {
        val commit = last?.takeIf { left == 0 && it.raw == raw && it.text != text }
        forget()
        return commit
    }
}
