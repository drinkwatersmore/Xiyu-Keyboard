package com.yuanzhe.kotomo.ime

import java.text.BreakIterator

/**
 * Finds the words the cursor passes as it moves, for the trackpad's tick (one per word, as on
 * iPhone). Chinese and Japanese are split into words by ICU's dictionary, other scripts at spaces
 * and punctuation.
 */
object TextWords {
    /**
     * Counts the words the cursor passes when it moves [steps] characters (negative: left) from
     * between [before] and [after] (the text either side of it, as the field gives it).
     * Returns: how many word ends (moving right) or word starts (moving left) it reaches; 0 when it
     * cannot move or the field gives no text.
     */
    fun crossed(before: CharSequence?, after: CharSequence?, steps: Int): Int {
        if (steps == 0) return 0
        val text = "${before ?: ""}${after ?: ""}"
        val at = before?.length ?: 0
        val to = (at + steps).coerceIn(0, text.length)
        if (to == at || text.isEmpty()) return 0
        val lo = minOf(at, to)
        val hi = maxOf(at, to)
        val words = BreakIterator.getWordInstance()
        words.setText(text)
        var count = 0
        var start = words.first()
        var end = words.next()
        while (end != BreakIterator.DONE) {
            if (isWord(text, start, end)) {
                // Moving right a word is passed at its end; moving left, at its start.
                val edge = if (steps > 0) end else start
                if (edge in (if (steps > 0) (lo + 1)..hi else lo until hi)) count++
            }
            start = end
            end = words.next()
        }
        return count
    }

    private fun isWord(text: String, start: Int, end: Int): Boolean =
        (start until end).any { Character.isLetterOrDigit(text.codePointAt(it)) }
}
