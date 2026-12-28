package com.yuanzhe.kotomo.ime

/**
 * Reads romaji as hiragana with the usual IME table (Hepburn and Kunrei spellings, `x`/`l` for
 * small kana, `nn` and `n'` for ん, a doubled consonant for っ, `-` for ー).
 *
 * Notes: pure Kotlin, used where Mixed mode has no Japanese reading of the letters from the
 * engine but the person still expects the kana among the candidates; Mozc remains the reference
 * for Japanese mode.
 */
internal object Romaji {
    private val table: Map<String, String> = buildMap {
        val vowels = "aiueo"
        fun row(prefix: String, kana: String) {
            // kana holds five characters, or '_' where the row has no kana of its own.
            vowels.forEachIndexed { i, v -> if (kana[i] != '_') put(prefix + v, kana[i].toString()) }
        }
        row("", "あいうえお")
        row("k", "かきくけこ"); row("g", "がぎぐげご")
        row("s", "さしすせそ"); row("z", "ざじずぜぞ")
        row("t", "たちつてと"); row("d", "だぢづでど")
        row("n", "なにぬねの"); row("h", "はひふへほ")
        row("b", "ばびぶべぼ"); row("p", "ぱぴぷぺぽ")
        row("m", "まみむめも"); row("r", "らりるれろ")
        row("y", "や_ゆ_よ"); row("w", "わ_う_を")
        row("x", "ぁぃぅぇぉ"); row("l", "ぁぃぅぇぉ")
        row("c", "か_く_こ"); row("q", "く_く_く")
        put("qa", "くぁ"); put("qi", "くぃ"); put("qe", "くぇ"); put("qo", "くぉ")
        row("v", "ゔ_ゔ_ゔ")
        put("fa", "ふぁ"); put("fi", "ふぃ"); put("fu", "ふ"); put("fe", "ふぇ"); put("fo", "ふぉ")
        put("va", "ゔぁ"); put("vi", "ゔぃ"); put("ve", "ゔぇ"); put("vo", "ゔぉ")
        put("ye", "いぇ"); put("yi", "い"); put("wi", "うぃ"); put("we", "うぇ"); put("wo", "を")
        put("shi", "し"); put("chi", "ち"); put("tsu", "つ"); put("ji", "じ"); put("ci", "し"); put("ce", "せ")
        put("si", "し"); put("ti", "ち"); put("tu", "つ"); put("hu", "ふ"); put("zi", "じ"); put("di", "ぢ"); put("du", "づ")
        put("xtu", "っ"); put("ltu", "っ"); put("xtsu", "っ"); put("ltsu", "っ")
        put("xya", "ゃ"); put("xyu", "ゅ"); put("xyo", "ょ"); put("lya", "ゃ"); put("lyu", "ゅ"); put("lyo", "ょ")
        put("xwa", "ゎ"); put("lwa", "ゎ"); put("xka", "ゕ"); put("xke", "ゖ")
        put("nn", "ん"); put("n'", "ん")
        // Contracted sounds: consonant + y + a/u/e/o on the i-column kana.
        val small = mapOf('a' to "ゃ", 'u' to "ゅ", 'e' to "ぇ", 'o' to "ょ", 'i' to "ぃ")
        val iColumn = mapOf(
            "k" to "き", "g" to "ぎ", "s" to "し", "z" to "じ", "t" to "ち", "c" to "ち", "d" to "ぢ",
            "n" to "に", "h" to "ひ", "b" to "び", "p" to "ぴ", "m" to "み", "r" to "り", "j" to "じ",
        )
        iColumn.forEach { (c, i) -> small.forEach { (v, s) -> put(c + "y" + v, i + s) } }
        listOf("sh" to "し", "ch" to "ち", "j" to "じ").forEach { (c, i) ->
            put(c + "a", i + "ゃ"); put(c + "u", i + "ゅ"); put(c + "e", i + "ぇ"); put(c + "o", i + "ょ")
        }
        put("tha", "てゃ"); put("thi", "てぃ"); put("thu", "てゅ"); put("the", "てぇ"); put("tho", "てょ")
        put("dha", "でゃ"); put("dhi", "でぃ"); put("dhu", "でゅ"); put("dhe", "でぇ"); put("dho", "でょ")
        put("twu", "とぅ"); put("dwu", "どぅ"); put("tsa", "つぁ"); put("tsi", "つぃ"); put("tse", "つぇ"); put("tso", "つぉ")
    }

    private const val LONGEST = 4

    /**
     * Reads [letters] as hiragana.
     * Returns: the hiragana, or null when a letter has no reading (`x` alone, `q`, a consonant
     * left over in the middle) or [letters] holds no letters. A final `n` reads as ん.
     */
    fun hiragana(letters: String): String? {
        val s = letters.lowercase()
        if (s.none { it in 'a'..'z' }) return null
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '-') { out.append('ー'); i++; continue }
            if (c !in 'a'..'z' && c != '\'') return null
            // A doubled consonant other than n is a small tsu (`kitte`, and `tch` as in `matcha`).
            if (i + 1 < s.length && c !in "aiueon'" && (s[i + 1] == c || (c == 't' && s[i + 1] == 'c' && s.getOrNull(i + 2) == 'h'))) {
                out.append('っ'); i++; continue
            }
            // `nn` is ん; before a vowel or y the second n also starts the next kana (`konnichiha`).
            if (c == 'n' && s.getOrNull(i + 1) == 'n') {
                out.append('ん')
                i += if (s.getOrNull(i + 2)?.let { it in "aiueoy" } == true) 1 else 2
                continue
            }
            // An n before a consonant (but not y) is ん.
            if (c == 'n' && i + 1 < s.length && s[i + 1] !in "aiueoy'") { out.append('ん'); i++; continue }
            if (c == 'n' && i + 1 == s.length) { out.append('ん'); i++; continue }
            var matched = false
            for (len in minOf(LONGEST, s.length - i) downTo 1) {
                val kana = table[s.substring(i, i + len)] ?: continue
                out.append(kana); i += len; matched = true
                break
            }
            if (!matched) return null
        }
        return out.toString()
    }
}
