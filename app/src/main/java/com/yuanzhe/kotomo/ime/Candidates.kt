/**
 * [INPUT]: 读取 Mozc 分段、混合引擎快照和 ContextOrder 的候选排列。
 * [OUTPUT]: Candidates 生成候选映射、按上下文调整后的顺序、预编辑文本与假名注音。
 * [POS]: 保持原始序号，供输入法与语料测试共用。mixedKana 只在混合模式开着日语时补假名（原语言优先）。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Origin

/**
 * Builds the candidate lists the candidate bar shows from each engine's results.
 *
 * Notes: pure functions, so the conversion corpus (tests/conversion) runs the same assembly on the
 * host that the keyboard runs on the device.
 */
internal object Candidates {
    /**
     * The most emoji suggested for one composition that is a whole emoji word (cat, smile, xiao):
     * the first [EMOJI_HEAD] take the usual place after the two best words, the rest come a few
     * words later so they never push the words out of the first screen.
     */
    const val EMOJI_SUGGESTIONS = 9
    /** The emoji that take the usual place; a composition that is only the start of a word gets just these. */
    const val EMOJI_HEAD = 3
    /** How many entries come between the first emoji and the rest of them. */
    const val EMOJI_TAIL_GAP = 6
    /** The place emoji take in the list: after the two most likely words. */
    const val EMOJI_POSITION = 2
    /** The place the best emoji of a word typed in full takes: after the three most likely words (C2). */
    const val EMOJI_WHOLE = 3
    /** The most Chinese candidates read from librime per update. */
    const val CHINESE_LIMIT = 30
    /** The most read for the page of every candidate (the expand arrow). */
    const val CHINESE_EXPANDED = 300

    /**
     * One Japanese candidate: what it commits, the hiragana reading it stands for, whether it is
     * [cross]-language (typed as pinyin or English, from the coordinator) and, for those, whether
     * the coordinator ranked it before its own reading of the letters as romaji ([leads]).
     */
    data class Japanese(
        val text: String,
        val reading: String,
        val cross: Boolean = false,
        val leads: Boolean = false,
        val particle: Boolean = false,
        /** Reached through a Japanese fuzzy rule (`japanese.fuzzy.*`, feedback B4). */
        val fuzzy: Boolean = false,
    )

    /** The most cross-language candidates Japanese mode adds to Mozc's own. */
    const val JAPANESE_CROSS = 3

    /** The most fuzzy-rule candidates Japanese mode adds, and how many of Mozc's stand before the later ones. */
    const val JAPANESE_FUZZY = 3
    const val JAPANESE_FUZZY_AFTER = 2

    /**
     * Picks Japanese mode's cross-language candidates out of the coordinator's [snapshot] of the
     * same letters (PLAN §2.3: Japanese mode also reads pinyin and English as Japanese).
     * Returns: its candidates written in Japanese that hold a cross-language piece, best first,
     * each with its reading; those the coordinator put before its first candidate typed as
     * romaji throughout are marked [Japanese.leads]. Before them comes the coordinator's best
     * sentence typed as romaji throughout when it reads a `wa`, `o` or `e` as the particle は, を
     * or へ ([Japanese.particle]): Mozc's own session reads those letters as わ, お and え
     * (`watashiwanihonjin`, PLAN §5.4); a sentence that ends in letters still being typed is
     * not one. With [fuzzy] (a `japanese.fuzzy.*` rule is on), the candidates the coordinator
     * reached through a fuzzy reading come too, marked [Japanese.fuzzy]. Empty for null.
     */
    fun japaneseCross(snapshot: Snapshot?, fuzzy: Boolean = false): List<Japanese> {
        val all = snapshot?.candidates.orEmpty().filter { it.target == Lang.JAPANESE }
        val plain = all.indexOfFirst { !it.crossLanguage && !it.fuzzy }.let { if (it < 0) all.size else it }
        // A rule piece is a particle unless it is letters still being typed (`shur` → しゅ + r),
        // which Mozc's own session already shows.
        val particle = all.getOrNull(plain)?.takeIf { c -> c.pieces.any { it.origin == Origin.RULE } && c.pieces.none { it.pending } }
            ?.let { c -> Japanese(c.text, c.pieces.joinToString("") { it.reading }, particle = true) }
        return listOfNotNull(particle) + all.withIndex().filter { it.value.crossLanguage || (fuzzy && it.value.fuzzy) }
            .map { (i, c) -> Japanese(c.text, c.pieces.joinToString("") { it.reading }, cross = c.crossLanguage, leads = i < plain, fuzzy = !c.crossLanguage) }
    }

    /**
     * Adds up to [JAPANESE_CROSS] cross-language candidates to Mozc's list for Japanese mode.
     * Inputs: [own] Mozc's candidates ([japanese]); [cross] from [japaneseCross]; [reading] the
     * kana Mozc's romaji table made of the letters.
     * Returns: [own] with the new texts of [cross]: those that lead go right after Mozc's best
     * (romaji first, cross-language next, PLAN §2.3), or in front when the reading still holds
     * letters (`dongjing` is not Japanese as typed, so Mozc's reading of it is a guess); the
     * others, which the coordinator itself ranks below the romaji reading, go last. A sentence
     * read with a particle goes first: it is the romaji reading itself, read correctly.
     * Up to [JAPANESE_FUZZY] fuzzy-rule candidates come as well: those the coordinator ranks
     * before the reading as typed right after Mozc's best (never in its place: what was typed
     * comes first), the others after [JAPANESE_FUZZY_AFTER] of Mozc's own.
     */
    fun japaneseWithCross(own: List<Japanese>, cross: List<Japanese>, reading: String): List<Japanese> {
        val texts = own.mapTo(HashSet()) { it.text }
        val fresh = cross.filter { texts.add(it.text) }
        val added = fresh.filter { !it.fuzzy }.take(JAPANESE_CROSS)
        val (fuzzyLeading, fuzzyTrailing) = fresh.filter { it.fuzzy }.take(JAPANESE_FUZZY).partition { it.leads }
        if (added.isEmpty() && fuzzyLeading.isEmpty() && fuzzyTrailing.isEmpty()) return own
        val first = added.filter { it.particle }
        val (leading, trailing) = added.filter { !it.particle }.partition { it.leads }
        val at = if (reading.any { it in 'a'..'z' || it in 'A'..'Z' }) 0 else minOf(1, own.size)
        val rest = own.drop(at)
        val early = (JAPANESE_FUZZY_AFTER - at).coerceIn(0, rest.size)
        return first + own.take(at) + leading + fuzzyLeading + rest.take(early) + fuzzyTrailing + rest.drop(early) + trailing
    }

    /** The most predicted words placed right after the best sentence. */
    const val JAPANESE_PREDICTIONS = 3

    /**
     * Lists Japanese candidates for a conversion: the whole sentence, the first
     * [JAPANESE_PREDICTIONS] words predicted from the whole reading that are longer than it
     * (completions such as ありがとう for ありがと), the first segment's alternatives with the
     * rest of the sentence, the other predictions, then the reading in hiragana and in katakana.
     * Inputs: [segments] of the whole composition; [predicted] Mozc's predictions for its reading.
     * Returns: each candidate with its reading (a sentence's is the whole reading, a word's its
     * own); empty for no segments; no text twice.
     */
    fun japanese(segments: List<Mozc.Segment>, predicted: List<Mozc.Candidate> = emptyList()): List<Japanese> {
        if (segments.isEmpty()) return emptyList()
        val reading = segments.joinToString("") { it.reading }
        val firsts = segments.map { s -> s.candidates.firstOrNull()?.value ?: s.reading }
        val rest = firsts.drop(1).joinToString("")
        val restReading = segments.drop(1).joinToString("") { it.reading }
        val seen = HashSet<String>()
        val (completions, others) = predicted.partition { it.reading.length > reading.length }
        val early = completions.take(JAPANESE_PREDICTIONS)
        return buildList {
            add(Japanese(firsts.joinToString(""), reading))
            early.forEach { add(Japanese(it.value, it.reading)) }
            segments.first().candidates.forEach { add(Japanese(it.value + rest, it.reading + restReading)) }
            (completions.drop(early.size) + others).forEach { add(Japanese(it.value, it.reading)) }
            add(Japanese(reading, reading))
            add(Japanese(katakana(reading), reading))
        }.filter { seen.add(it.text) }
    }

    /**
     * Lists the candidates of one segment while it is being edited: its alternatives, then its
     * reading in hiragana and katakana.
     * Returns: the alternatives with the segment's reading; no text twice.
     */
    fun segment(segment: Mozc.Segment): List<Japanese> {
        val seen = HashSet<String>()
        return (segment.candidates.map { Japanese(it.value, it.reading) } +
            Japanese(segment.reading, segment.reading) + Japanese(katakana(segment.reading), segment.reading))
            .filter { seen.add(it.text) }
    }

    /**
     * Lists English suggestions: what was typed stays first (space commits it), then the engine's
     * words, capitalized when the typed word starts with a capital.
     * Inputs: [typed] may be empty, for next-word prediction.
     */
    fun english(typed: String, words: List<String>): List<String> {
        val capital = typed.firstOrNull()?.isUpperCase() == true
        val shown = words.map { if (capital) it.replaceFirstChar(Char::uppercase) else it }
        return if (typed.isEmpty()) shown.distinct() else (listOf(typed) + shown).distinct()
    }

    /**
     * Finds emoji for a composition (English words, pinyin, romaji; CLDR keywords), the person's
     * own mappings for exactly these letters first (PLAN §10.6).
     * Returns: up to [EMOJI_SUGGESTIONS] emoji, best first, when the letters are a whole emoji
     * word, else up to [EMOJI_HEAD]; none for fewer than two letters.
     */
    fun emoji(index: EmojiIndex?, typed: String, mine: Map<String, List<String>> = emptyMap()): List<String> {
        val key = typed.lowercase().filter { it in 'a'..'z' }
        if (key.length < 2) return emptyList()
        val limit = if (key in mine || index?.has(key) == true) EMOJI_SUGGESTIONS else EMOJI_HEAD
        return (mine[key].orEmpty() + index?.lookup(key, limit).orEmpty()).distinct().take(limit)
    }

    /** [emoji] split into those that take the usual place and those that follow later. */
    private fun <T> List<T>.head() = take(EMOJI_HEAD)
    private fun <T> List<T>.tail() = drop(EMOJI_HEAD)

    /**
     * Whether [typed] is a whole emoji word (a key of the index or of the person's own mappings),
     * not just the start of one (C2): the best emoji of a word typed in full is shown early
     * ([EMOJI_WHOLE]), where the bar usually shows it without scrolling.
     */
    fun emojiWhole(index: EmojiIndex?, typed: String, mine: Map<String, List<String>> = emptyMap()): Boolean {
        val key = typed.lowercase().filter { it in 'a'..'z' }
        return key.length >= 2 && (key in mine || index?.has(key) == true)
    }

    /**
     * Finds emoji for the emoji search's [query] (PLAN §8.6): English words, pinyin or romaji
     * matched against the CLDR keywords, spaces ignored (the keys are stored without them).
     * Returns: up to [EMOJI_SEARCH_RESULTS] emoji, best first; none for an empty query.
     */
    fun emojiSearch(index: EmojiIndex?, query: String): List<String> {
        val key = query.lowercase().filter { !it.isWhitespace() }
        if (key.isEmpty()) return emptyList()
        return index?.lookup(key, EMOJI_SEARCH_RESULTS).orEmpty()
    }

    /** The most results the emoji search shows (the bar scrolls; the expand arrow shows all). */
    const val EMOJI_SEARCH_RESULTS = 48

    /** Marks an entry of [chinese] that is not one of librime's candidates. */
    const val TYPED = -2
    const val EMOJI = -1

    /**
     * Lists Chinese candidates: librime's two best, then the letters as typed (English typed in
     * Chinese mode, PLAN §8.2), then the emoji after the first [emojiPosition] of librime's
     * candidates ([emojiPosition], PLAN §10.6), with the rest of librime's around them. With
     * [whole] ([emojiWhole]) the best emoji comes after the first [EMOJI_WHOLE] of librime's.
     * Inputs: [texts] are librime's candidates, best first; [typed] is librime's raw input.
     * Returns: each entry's text with where it comes from: its index in [texts], [TYPED] or
     * [EMOJI]; no text twice. The typed letters are left out when they are empty or are already
     * one of librime's candidates.
     */
    fun chinese(texts: List<String>, typed: String, emoji: List<String>, emojiPosition: Int = EMOJI_POSITION, whole: Boolean = false): List<Pair<String, Int>> {
        val indexed = texts.withIndex().map { it.value to it.index }
        val at = maxOf(emojiPosition, EMOJI_POSITION)
        val letters = if (typed.isEmpty() || typed in texts) emptyList() else listOf(typed to TYPED)
        val seen = HashSet<String>()
        val first = minOf(EMOJI_WHOLE, at)
        val early = if (whole) emoji.take(1) else emptyList()
        val after = indexed.drop(at)
        return (indexed.take(EMOJI_POSITION) + letters + indexed.subList(minOf(EMOJI_POSITION, indexed.size), minOf(first, indexed.size)) + early.map { it to EMOJI } +
            indexed.drop(first).take(at - first) + emoji.head().map { it to EMOJI } + after.take(EMOJI_TAIL_GAP) + emoji.tail().map { it to EMOJI } +
            after.drop(EMOJI_TAIL_GAP)).filter { seen.add(it.first) }
    }

    /**
     * Leaves out the entries whose text holds an ideograph the font cannot draw (A11: librime
     * lists rare characters from the CJK extensions that the device's fonts may lack, and they
     * would show as empty boxes).
     * Inputs: [entries] from [chinese] or [mixed]; [canDraw] answers for one ideograph's code
     * point and is asked about ideographs only (emoji come from what the font draws already,
     * letters always draw).
     * Returns: the other entries in order with their source indexes unchanged, so a pick still
     * reaches the engine's own candidate.
     */
    fun drawable(entries: List<Pair<String, Int>>, canDraw: (Int) -> Boolean): List<Pair<String, Int>> =
        entries.filter { (text, _) -> text.codePoints().allMatch { !Character.isIdeographic(it) || canDraw(it) } }

    /**
     * Puts [emoji] into [list] after its first [position] entries, without duplicates; with
     * [whole] ([emojiWhole]) the best one comes after the first [EMOJI_WHOLE] entries.
     */
    fun withEmoji(list: List<String>, emoji: List<String>, position: Int = EMOJI_POSITION, whole: Boolean = false): List<String> {
        if (emoji.isEmpty()) return list
        val at = minOf(position, list.size)
        val first = minOf(EMOJI_WHOLE, at)
        val early = if (whole) emoji.take(1) else emptyList()
        val after = list.drop(at)
        return (list.take(first) + early + list.subList(first, at) + emoji.head() + after.take(EMOJI_TAIL_GAP) + emoji.tail() + after.drop(EMOJI_TAIL_GAP)).distinct()
    }

    /** Marks an entry of [mixed] that is not one of the snapshot's candidates. */
    const val MIXED_TYPED = -2
    const val MIXED_EMOJI = -1
    /** Marks the kana [mixed] adds for the letters read as romaji ([mixedKana]). */
    const val MIXED_KANA = -3
    /** Marks a phrase [mixed] adds from what the person taught it ([Learned.phrases]). */
    const val MIXED_LEARNED = -4
    const val HOT_ZH = -5
    const val HOT_JA = -6

    /** 精确热词占用独立槽位。保留首选，剔除重复项。 */
    fun withHot(entries: List<Pair<String, Int>>, extra: List<Pair<String, Int>>): List<Pair<String, Int>> {
        if (extra.isEmpty() || entries.isEmpty()) return entries
        val fresh = extra.distinctBy { it.first }.filter { hit -> entries.none { it.first == hit.first } }.take(2)
        if (fresh.isEmpty()) return entries
        val at = minOf(entries.size, 2)
        return entries.take(at) + fresh + entries.drop(at)
    }

    /**
     * The hiragana [mixed] shows (with its katakana) for the letters read as romaji, after the
     * snapshot's candidate [after] (its index), or before the letters as typed when [after] is -1.
     */
    data class MixedKana(val hiragana: String, val after: Int)

    /**
     * Lists Mixed-mode candidates from the coordinator's snapshot (PLAN §2.3): its candidates in
     * the engine's order, the emoji after the first [emojiPosition] of them, and last the letters
     * as typed when no candidate is exactly them, so anything typed can always be committed.
     * With [whole] ([emojiWhole]) the best emoji comes after the first [EMOJI_WHOLE] candidates.
     * Inputs: [texts] are the snapshot's candidate texts, best first; [typed] is its composition;
     * [skip] the snapshot indexes left out ([mixedNoise]); [kana] the hiragana and katakana to
     * add ([mixedKana]); [learned] the phrases the person taught for these letters, best first,
     * which the engine did not list: the best one comes first when [learnedFirst] (used more than
     * once), otherwise second, and the others after it.
     * Returns: each entry's text with where it comes from: its index in the snapshot,
     * [MIXED_EMOJI], [MIXED_KANA], [MIXED_LEARNED] or [MIXED_TYPED]; no text twice.
     */
    fun mixed(
        texts: List<String>,
        typed: String,
        emoji: List<String>,
        emojiPosition: Int,
        whole: Boolean = false,
        skip: Set<Int> = emptySet(),
        kana: MixedKana? = null,
        learned: List<String> = emptyList(),
        learnedFirst: Boolean = false,
    ): List<Pair<String, Int>> {
        val engine = texts.withIndex().filter { it.index !in skip }.map { it.value to it.index }
        val taught = learned.filter { it.isNotEmpty() && it !in texts }.map { it to MIXED_LEARNED }
        val place = if (learnedFirst) 0 else minOf(1, engine.size)
        val indexed = engine.take(place) + taught + engine.drop(place)
        val at = minOf(emojiPosition, indexed.size)
        val letters = typed.trim().let { if (it.isEmpty() || it in texts) emptyList() else listOf(it to MIXED_TYPED) }
        val seen = HashSet<String>()
        val first = minOf(EMOJI_WHOLE, at)
        val early = if (whole) emoji.take(1) else emptyList()
        val after = indexed.drop(at)
        val list = (indexed.take(first) + early.map { it to MIXED_EMOJI } + indexed.subList(first, at) + emoji.head().map { it to MIXED_EMOJI } +
            after.take(EMOJI_TAIL_GAP) + emoji.tail().map { it to MIXED_EMOJI } + after.drop(EMOJI_TAIL_GAP)).toMutableList()
        if (kana != null) {
            val pair = listOf(kana.hiragana to MIXED_KANA, katakana(kana.hiragana) to MIXED_KANA)
            val after = list.indexOfFirst { it.second == kana.after }
            if (kana.after >= 0 && after >= 0) list.addAll(after + 1, pair) else list.addAll(pair)
        }
        return (list + letters).filter { seen.add(it.first) }
    }

    /**
     * The preedit line (`keys.preedit`): the code being typed as it splits, shown above the
     * candidates. [text] holds it with an apostrophe between syllables and words (display only:
     * the composition itself never changes), the pieces already chosen as their text; [locked]
     * says which characters those are; [raw] maps each character back to the composition (−1 for a
     * separator the display added), and [cursor] is where the composition's cursor falls in [text].
     */
    data class Preedit(val text: String, val locked: BooleanArray, val raw: IntArray, val cursor: Int)

    /**
     * Builds the preedit line of a Mixed composition [raw] (letters, apostrophes and spaces)
     * from the best candidate's [pieces]: a Chinese piece is
     * split into as many pinyin syllables as it has characters, a chosen piece shows its text,
     * other pieces their letters; without pieces the letters split into the fewest syllables that
     * spell them, what is left after them as typed. [cursor] is the composition's cursor.
     */
    fun preedit(raw: String, pieces: List<com.yuanzhe.kotomo.engine.Piece>, cursor: Int): Preedit {
        val out = StringBuilder()
        val locked = ArrayList<Boolean>()
        val map = ArrayList<Int>()
        fun put(c: Char, at: Int, chosen: Boolean = false) {
            out.append(c)
            locked.add(chosen)
            map.add(at)
        }
        fun separate() {
            if (out.isNotEmpty() && out.last() != '\'') put('\'', -1)
        }
        fun spell(from: Int, to: Int, syllables: Int) {
            // Each run between the delimiters the person typed splits on its own.
            var start = from
            while (start < to) {
                while (start < to && (raw[start] == '\'' || raw[start] == ' ')) start++
                if (start >= to) break
                var end = start
                while (end < to && raw[end] != '\'' && raw[end] != ' ') end++
                val word = raw.substring(start, end).lowercase()
                val cuts = pinyinCuts(word, if (start == from && end == to) syllables else 0)
                separate()
                for (i in start until end) {
                    if (i > start && i - start in cuts) separate()
                    put(raw[i], i)
                }
                start = end
            }
        }
        var at = 0
        val ordered = pieces.filter { it.end <= raw.length && it.begin < it.end }.sortedBy { it.begin }
        for (p in ordered) {
            if (p.begin < at) continue
            // Delimiters typed between pieces show as one apostrophe.
            if (p.begin > at) separate()
            separate()
            when {
                p.locked -> p.text.forEach { put(it, p.end - 1, chosen = true) }
                p.typed == com.yuanzhe.kotomo.engine.Lang.CHINESE ->
                    spell(p.begin, p.end, p.text.codePointCount(0, p.text.length).takeIf { n -> p.text.all { Character.isIdeographic(it.code) || Character.isHighSurrogate(it) || Character.isLowSurrogate(it) } } ?: 0)
                else -> (p.begin until p.end).forEach { i -> if (raw[i] != ' ' && raw[i] != '\'') put(raw[i], i) }
            }
            at = p.end
        }
        if (at < raw.length) {
            if (at > 0) separate()
            spell(at, raw.length, 0)
        }
        // The cursor: before the first character that stands at or after it in the composition.
        val shown = map.indexOfFirst { it >= cursor }.let { if (it < 0) out.length else it }
        return Preedit(out.toString(), locked.toBooleanArray(), map.toIntArray(), shown)
    }

    /**
     * Where to split [word] into pinyin syllables: exactly [count] of them when [count] > 0 and it
     * can be done, else the fewest whole syllables with an unfinished one allowed last; no split
     * when the letters are not pinyin. Returns: the indexes each later syllable starts at.
     */
    fun pinyinCuts(word: String, count: Int): Set<Int> {
        val n = word.length
        if (n < 2) return emptySet()
        fun whole(s: String) = com.yuanzhe.kotomo.dictionary.Readings.syllablePrefixes(s).firstOrNull() == s
        fun ok(i: Int, j: Int) = whole(word.substring(i, j)) ||
            (j == n && com.yuanzhe.kotomo.dictionary.Readings.startsSyllable(word.substring(i, j)))
        val wanted = if (count in 1..n) count else 0
        // can[j][k]: whether word[0, j) splits into k syllables; from[j][k] where the last starts.
        val limit = if (wanted > 0) wanted else n
        val from = Array(n + 1) { IntArray(limit + 1) { -1 } }
        val can = Array(n + 1) { BooleanArray(limit + 1) }
        can[0][0] = true
        for (j in 1..n) for (i in maxOf(0, j - 6) until j) {
            if (!ok(i, j)) continue
            for (k in 0 until limit) if (can[i][k] && !can[j][k + 1]) {
                can[j][k + 1] = true
                from[j][k + 1] = i
            }
        }
        val k = if (wanted > 0) wanted.takeIf { can[n][it] } else (1..limit).firstOrNull { can[n][it] }
        if (k == null) return if (wanted > 0) pinyinCuts(word, 0) else emptySet()
        val cuts = HashSet<Int>()
        var j = n
        var left = k
        while (left > 0) {
            val i = from[j][left]
            if (i > 0) cuts.add(i)
            j = i
            left--
        }
        return cuts
    }

    /**
     * The spellings the person can choose next in a Mixed composition, listed beside the
     * candidate page: the whole pinyin syllables the letters from [from] (the end of what
     * is already chosen) start with, up to the next boundary the person typed; the one the best
     * candidate reads first, then the longer before the shorter. Choosing one lists the words for
     * just those letters, in all three languages (wang → 王 / 往 / 网 …).
     * Inputs: [engineFirst] the letters of the best candidate's piece starting at [from], or null.
     * Returns: none when fewer than two letters follow or there is no syllable.
     */
    fun syllableChoices(raw: String, from: Int, engineFirst: String?): List<String> {
        if (from !in raw.indices) return emptyList()
        val rest = raw.substring(from).takeWhile { it in 'a'..'z' || it in 'A'..'Z' }
        if (rest.length < 2) return emptyList()
        val letters = rest.lowercase()
        val whole = com.yuanzhe.kotomo.dictionary.Readings.syllablePrefixes(letters)
        val first = engineFirst?.lowercase()?.takeIf { it in whole }
        return (listOfNotNull(first) + whole).distinct()
    }

    /** 只重排同组的前十二项。 */
    const val CONTEXT_WINDOW = 12

    /** 保留参与排序的原始槽位。筛选后缺失的候选不补回。 */
    fun <T> byContext(entries: List<T>, clues: ContextClues, group: (T) -> ContextGroup?, text: (T) -> String): List<T> {
        if (clues.ranked.isEmpty()) return entries
        val out = entries.toMutableList()
        for ((key, ranked) in clues.ranked) {
            val slots = entries.indices.asSequence().filter { group(entries[it]) == key }.take(CONTEXT_WINDOW)
                .filter { text(entries[it]) in ranked }.toList()
            val ordered = slots.sortedBy { ranked.indexOf(text(entries[it])) }
            slots.forEachIndexed { index, slot -> out[slot] = entries[ordered[index]] }
        }
        return out
    }

    /** 整句、同语言、同转换方向才能互换。 */
    fun mixedGroup(c: SnapshotCandidate): ContextGroup? =
        if (c.sentence && !c.learned && !c.fuzzy && c.target != Lang.ENGLISH) ContextGroup(c.target, c.crossLanguage) else null

    /** 排除日语预测、假名、助词和跨语言候选。 */
    fun japaneseGroup(c: Japanese, reading: String): ContextGroup? =
        if (c.reading == reading && !c.cross && !c.fuzzy && !c.particle && !c.text.all(::isKana)) ContextGroup(Lang.JAPANESE) else null

    /** 混合模式保留原始快照序号。 */
    fun mixedByContext(entries: List<Pair<String, Int>>, found: List<SnapshotCandidate>, clues: ContextClues) =
        byContext(entries, clues, { found.getOrNull(it.second)?.let(::mixedGroup) }, { it.first })

    /** 中文模式保留 librime 序号。 */
    fun chineseByContext(entries: List<Pair<String, Int>>, clues: ContextClues) =
        byContext(entries, clues, { if (it.second >= 0) ContextGroup(Lang.CHINESE) else null }, { it.first })

    /** 日语模式的读音随候选一起移动。 */
    fun japaneseByContext(entries: List<Japanese>, reading: String, clues: ContextClues) =
        byContext(entries, clues, { japaneseGroup(it, reading) }, { it.text })

    /**
     * Puts a fuller list in the order the person already sees: the engine's candidates of
     * [entries] (index 0 and up) whose text is in [shown] come first, in that order, and the rest
     * follow; every other entry (emoji, kana, phrases taught) keeps its place.
     * Notes: the first answer is drawn at once, so the full one may add to it but not move what a
     * finger may already be going for.
     */
    fun settled(entries: List<Pair<String, Int>>, shown: List<String>): List<Pair<String, Int>> {
        val places = entries.indices.filter { entries[it].second >= 0 }
        val rank = shown.withIndex().associate { (i, text) -> text to i }
        val order = places.sortedBy { rank[entries[it].first] ?: shown.size }
        if (order == places) return entries
        val out = entries.toMutableList()
        places.forEachIndexed { i, slot -> out[slot] = entries[order[i]] }
        return out
    }

    /** The longest English word kept inside a Chinese or Japanese candidate by [mixedNoise]. */
    const val MIXED_SHORT_ENGLISH = 3

    /**
     * Whether a Mixed-mode candidate is noise the bar leaves out: a Chinese or Japanese candidate
     * with a short lower-case English word cut out of the letters (`chuxian` → 出席an, `niku` →
     * no哭). A word the person locked, an acronym (`TV`) and an English candidate stay.
     */
    fun mixedNoise(candidate: SnapshotCandidate): Boolean =
        candidate.target != Lang.ENGLISH && candidate.pieces.size > 1 &&
            candidate.pieces.any { p ->
                p.origin == Origin.ENGLISH && !p.locked && p.text.none { it.isUpperCase() } &&
                    p.text.count { it.isLetter() } <= MIXED_SHORT_ENGLISH
            }

    /**
     * The snapshot indexes [mixed] leaves out as [mixedNoise]; none when every candidate would go,
     * so the bar never loses all of the engine's answer.
     */
    fun mixedSkip(candidates: List<SnapshotCandidate>): Set<Int> {
        val noise = candidates.indices.filterTo(HashSet()) { mixedNoise(candidates[it]) }
        return if (noise.size == candidates.size) emptySet() else noise
    }

    /**
     * Finds the kana Mixed mode always offers for letters that read as romaji: the reading of the
     * best Japanese sentence typed as romaji throughout, else [Romaji.hiragana] of [typed].
     * Inputs: [candidates] of the snapshot; [skip] from [mixedSkip]; [japaneseOn] whether Mixed
     * mode has Japanese turned on.
     * Returns: the engine's reading placed after the best Japanese candidate shown; [Romaji]'s
     * reading placed at the end; null when the letters do not read as kana, and always null with
     * Japanese off (original language first: English or pinyin alone never get kana).
     */
    fun mixedKana(
        candidates: List<SnapshotCandidate>,
        typed: String,
        skip: Set<Int> = emptySet(),
        japaneseOn: Boolean = true,
    ): MixedKana? {
        if (!japaneseOn) return null
        val japanese = candidates.indices.filter { it !in skip && candidates[it].target == Lang.JAPANESE }
        val engine = japanese.map { candidates[it] }.firstOrNull { c ->
            c.sentence && !c.crossLanguage && !c.fuzzy && c.pieces.isNotEmpty() &&
                c.pieces.all { it.typed == Lang.JAPANESE && !it.pending }
        }?.pieces?.joinToString("") { it.reading }?.takeIf { r -> r.isNotEmpty() && r.all(::isKana) }
        if (engine != null) return MixedKana(engine, japanese.firstOrNull() ?: -1)
        // Without the engine's reading the letters may well be pinyin or English: their kana come
        // last, and never from the x/l spellings of small kana (`chuxian` is not ちゅぃあん).
        val letters = typed.filter { !it.isWhitespace() }.lowercase()
        if (letters.any { it == 'x' || it == 'l' }) return null
        return Romaji.hiragana(letters)?.let { MixedKana(it, -1) }
    }

    /** Whether [c] is hiragana, katakana or the long-vowel mark. */
    private fun isKana(c: Char) = c in '\u3041'..'\u309F' || c in '\u30A0'..'\u30FF'

    /** 只标注含汉字的日文词。缺少读音或仍有未转换的字母时不猜读音。 */
    private fun kanaNote(text: String, reading: String): String {
        if (reading.isEmpty() || !reading.all(::isKana)) return ""
        var offset = 0
        while (offset < text.length) {
            val cp = text.codePointAt(offset)
            if (Character.isIdeographic(cp)) return reading
            offset += Character.charCount(cp)
        }
        return ""
    }

    /** 按表情插入后的显示顺序对齐注音。引擎候选已按原文去重。 */
    fun japaneseReadings(shown: List<String>, words: List<Japanese>): List<String> {
        if (shown.size == words.size && shown.indices.all { shown[it] == words[it].text }) {
            return words.map { kanaNote(it.text, it.reading) }
        }
        val byText = words.associateBy { it.text }
        return shown.map { text -> byText[text]?.let { kanaNote(text, it.reading) }.orEmpty() }
    }

    /** 混合模式只标注日文目标。任一片段缺失读音时省略整个词的注音。 */
    fun mixedReading(candidate: SnapshotCandidate): String {
        if (candidate.target != Lang.JAPANESE || candidate.pieces.any { it.reading.isEmpty() }) return ""
        val reading = candidate.pieces.singleOrNull()?.reading ?: candidate.pieces.joinToString("") { it.reading }
        return kanaNote(candidate.text, reading)
    }

    /**
     * Places emoji by the emoji weight (`mixed.weight_emoji`, 0–100) in every mode (PLAN §10.6:
     * their own weight, after the words by default): after the two best candidates at 100, one
     * place later for every 20 points below, so at the default of 30 they follow the
     * cross-language candidates as in PLAN §2.3's examples.
     */
    fun emojiPosition(weight: Int): Int = EMOJI_POSITION + (100 - weight.coerceIn(0, 100)) / 20

    /**
     * Builds the spans that choosing [surface] for segment [index] asks Mozc to convert: the
     * segments before it keep their boundaries (and their pinned surface, if any), the segment is
     * pinned, and the segments after it are converted again around it, except those already pinned.
     * Returns: spans in reading order; null for an index out of range.
     * Notes: PLAN §5.6: changing one segment never rewrites the segments already chosen.
     */
    fun pick(segments: List<Mozc.Segment>, index: Int, surface: String): List<Mozc.Span>? {
        if (index !in segments.indices) return null
        val spans = ArrayList<Mozc.Span>()
        segments.forEachIndexed { i, s ->
            spans += when {
                i == index -> Mozc.Span(s.reading, surface)
                s.pinned -> Mozc.Span(s.reading, s.candidates.firstOrNull()?.value ?: s.reading)
                i < index -> Mozc.Span(s.reading, fixed = true)
                else -> Mozc.Span(s.reading)
            }
        }
        return merged(spans)
    }

    /**
     * Builds the spans that shrinking or extending segment [index] by [delta] characters asks
     * Mozc to convert: the segments before it keep their boundaries, the segment keeps its new
     * length, and the rest of the reading is converted again.
     * Returns: spans in reading order; null when the segment cannot change that way (it would be
     * empty, or reach past the end of the reading, or [index] is out of range).
     */
    fun resize(segments: List<Mozc.Segment>, index: Int, delta: Int): List<Mozc.Span>? {
        if (index !in segments.indices || delta == 0) return null
        val reading = segments.joinToString("") { it.reading }
        val start = segments.take(index).sumOf { it.reading.length }
        val length = segments[index].reading.length + delta
        if (length <= 0 || start + length > reading.length) return null
        val spans = ArrayList<Mozc.Span>()
        segments.take(index).forEach { s ->
            spans += if (s.pinned) Mozc.Span(s.reading, s.candidates.firstOrNull()?.value ?: s.reading) else Mozc.Span(s.reading, fixed = true)
        }
        spans += Mozc.Span(reading.substring(start, start + length), fixed = true)
        if (start + length < reading.length) spans += Mozc.Span(reading.substring(start + length))
        return spans
    }

    /**
     * Builds the spans that keep the segments the person chose while the reading grows: chosen
     * segments stay pinned, the rest and the new reading are converted again.
     * Returns: null when nothing was chosen or [reading] does not start with the old reading (a
     * deletion undoes the choices).
     */
    fun extend(segments: List<Mozc.Segment>, reading: String): List<Mozc.Span>? {
        if (segments.none { it.pinned }) return null
        val old = segments.joinToString("") { it.reading }
        if (!reading.startsWith(old)) return null
        val spans = segments.map { s ->
            if (s.pinned) Mozc.Span(s.reading, s.candidates.firstOrNull()?.value ?: s.reading) else Mozc.Span(s.reading)
        }
        return merged(if (reading.length > old.length) spans + Mozc.Span(reading.substring(old.length)) else spans)
    }

    /** Joins neighbouring free spans, so Mozc segments them as one stretch of reading. */
    private fun merged(spans: List<Mozc.Span>): List<Mozc.Span> = buildList {
        for (span in spans) {
            val last = lastOrNull()
            if (last != null && span.surface == null && !span.fixed && last.surface == null && !last.fixed) {
                set(size - 1, Mozc.Span(last.reading + span.reading))
            } else {
                add(span)
            }
        }
    }

    /** Converts hiragana to katakana; other characters stay. */
    fun katakana(text: String) = buildString {
        for (c in text) append(if (c in '\u3041'..'\u3096') c + 0x60 else c)
    }
}
