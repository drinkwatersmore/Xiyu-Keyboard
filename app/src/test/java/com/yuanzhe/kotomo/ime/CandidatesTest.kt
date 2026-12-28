/**
 * [INPUT]: 构造引擎快照与 Mozc 分段。
 * [OUTPUT]: 验证候选顺序、文本、分段与注音。
 * [POS]: 在主机上验证 Candidates 的纯逻辑。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.engine.SnapshotCandidate
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Piece
import com.yuanzhe.kotomo.engine.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the candidate bar's lists (PLAN §8.2) and English tap positions (PLAN §9.7). */
class CandidatesTest {
    @Test
    fun aWholeEmojiWordOffersUpToNineEmojiOtherwiseThree() {
        val own = listOf("🐱", "🐈", "🐈‍⬛", "😺", "😸", "😹", "😻", "😼", "😽", "🙀")
        assertEquals(Candidates.EMOJI_SUGGESTIONS, Candidates.emoji(null, "cat", mapOf("cat" to own)).size)
        assertEquals(own.take(Candidates.EMOJI_SUGGESTIONS), Candidates.emoji(null, "cat", mapOf("cat" to own)))
    }

    @Test
    fun emojiBeyondTheFirstThreeComeAfterSixMoreEntries() {
        val words = (1..12).map { "w$it" }
        val emoji = listOf("😀", "😂", "🤣", "😊", "😍")
        val list = Candidates.withEmoji(words, emoji)
        // The first three after the two best words; the other two after six more words.
        assertEquals(listOf("w1", "w2", "😀", "😂", "🤣", "w3", "w4", "w5", "w6", "w7", "w8", "😊", "😍", "w9"), list.take(14))
        assertEquals(words.size + emoji.size, list.size)
    }

    @Test
    fun threeEmojiOrFewerKeepTheirPlaceAsBefore() {
        val words = (1..6).map { "w$it" }
        assertEquals(listOf("w1", "w2", "😀", "😂", "🤣", "w3", "w4", "w5", "w6"), Candidates.withEmoji(words, listOf("😀", "😂", "🤣")))
    }

    @Test
    fun chineseOffersTheTypedLettersAfterTheTwoBestWords() {
        val list = Candidates.chinese(listOf("中国", "种过", "种果"), "zhongguo", listOf("🐉"))
        assertEquals(listOf("中国" to 0, "种过" to 1, "zhongguo" to Candidates.TYPED, "🐉" to Candidates.EMOJI, "种果" to 2), list)
    }

    /**
     * A11 (device feedback 2026-11-13, second round): a candidate with an ideograph the font
     * cannot draw is left out, and every other entry keeps its source index, so a pick still
     * reaches the engine's own candidate. Negative: letters, emoji and drawable ideographs are
     * kept, and only ideographs are asked about.
     */
    @Test
    fun drawableLeavesOutWhatTheFontCannotDrawAndKeepsTheIndexes() {
        val rare = String(Character.toChars(0x2B740))
        val asked = HashSet<Int>()
        val entries = Candidates.mixed(listOf("与", rare, "yu", "语", "余$rare"), "yu", listOf("🐟"), 2)
        val shown = Candidates.drawable(entries) { asked += it; it < 0x20000 }
        assertEquals(listOf("与" to 0, "🐟" to Candidates.MIXED_EMOJI, "yu" to 2, "语" to 3), shown)
        assertEquals(setOf(0x4E0E, 0x8BED, 0x4F59, 0x2B740), asked)
        val chinese = Candidates.drawable(Candidates.chinese(listOf("鱼", rare, "雨"), "yu", emptyList())) { it < 0x20000 }
        assertEquals(listOf("鱼" to 0, "yu" to Candidates.TYPED, "雨" to 2), chinese)
    }

    @Test
    fun chineseLeavesOutTypedLettersThatAreAlreadyACandidate() { // negative
        val list = Candidates.chinese(listOf("ok", "哦"), "ok", emptyList())
        assertEquals(listOf("ok" to 0, "哦" to 1), list)
        assertTrue(Candidates.chinese(emptyList(), "", emptyList()).isEmpty())
    }

    @Test
    fun englishKeepsTheTypedWordFirstAndItsCapital() {
        assertEquals(listOf("Helo", "Hello", "Help"), Candidates.english("Helo", listOf("hello", "help")))
        assertEquals(listOf("first", "most"), Candidates.english("", listOf("first", "most", "first")))
    }

    private fun seg(reading: String, vararg values: String, pinned: Boolean = false) =
        Mozc.Segment(reading, pinned, values.map { Mozc.Candidate(it, reading) })

    private val sentence = listOf(seg("わたし", "私", "渡し"), seg("は", "は"), seg("にほんじん", "日本人"))

    @Test
    fun japaneseListsSentenceSegmentPredictionsAndKana() { // T03, PLAN §8.2
        val list = Candidates.japanese(sentence, listOf(Mozc.Candidate("私たちは日本人です", "わたしたちはにほんじんです"), Mozc.Candidate("私", "わたし")))
        // A completion longer than the reading comes right after the sentence; a shorter one later.
        assertEquals(listOf("私は日本人", "私たちは日本人です", "渡しは日本人", "私", "わたしはにほんじん", "ワタシハニホンジン"), list.map { it.text })
        // Each candidate carries its own reading, not the whole composition's.
        assertEquals("わたし", list.first { it.text == "私" }.reading)
        assertEquals("わたしはにほんじん", list.first().reading)
    }

    @Test
    fun pickingASegmentPinsItAndKeepsWhatCameBefore() { // PLAN §5.6
        val spans = Candidates.pick(sentence, 1, "わ")!!
        assertEquals(listOf(Mozc.Span("わたし", fixed = true), Mozc.Span("は", "わ"), Mozc.Span("にほんじん")), spans)
    }

    @Test
    fun pickingKeepsPinnedSegmentsAfterIt() { // negative: a chosen segment is never rewritten
        val chosen = listOf(seg("わたし", "私"), seg("は", "は"), seg("にほんじん", "二本人", pinned = true))
        val spans = Candidates.pick(chosen, 0, "渡し")!!
        assertEquals(Mozc.Span("にほんじん", "二本人"), spans.last())
        assertEquals(Mozc.Span("わたし", "渡し"), spans.first())
    }

    @Test
    fun resizingFixesTheNewBoundary() { // PLAN §8.2 文节调整
        assertEquals(listOf(Mozc.Span("わた", fixed = true), Mozc.Span("しはにほんじん")), Candidates.resize(sentence, 0, -1))
        assertEquals(listOf(Mozc.Span("わたし", fixed = true), Mozc.Span("はに", fixed = true), Mozc.Span("ほんじん")), Candidates.resize(sentence, 1, 1))
    }

    @Test
    fun resizingCannotEmptyOrOverrunASegment() { // negative
        assertNull(Candidates.resize(sentence, 1, -1))
        assertNull(Candidates.resize(sentence, 2, 1))
        assertNull(Candidates.resize(sentence, 5, 1))
    }

    @Test
    fun everyModePlacesEmojiByTheirWeight() { // PLAN §10.6: their own weight, after the words by default
        val texts = listOf("一", "二", "三", "四", "五", "六")
        val at = Candidates.emojiPosition(30)
        // Chinese: the letters as typed stay after the two best; the emoji come after five words.
        val chinese = Candidates.chinese(texts, "yi", listOf("🙂"), at).map { it.first }
        assertEquals(listOf("一", "二", "yi", "三", "四", "五", "🙂", "六"), chinese)
        // At 100 they come right after the two best, as before; fewer words: they follow them all.
        assertEquals(listOf("一", "二", "yi", "🙂", "三"), Candidates.chinese(texts.take(3), "yi", listOf("🙂"), Candidates.emojiPosition(100)).map { it.first })
        assertEquals(listOf("一", "🙂"), Candidates.chinese(listOf("一"), "", listOf("🙂"), at).map { it.first })
        // English and Japanese share withEmoji.
        assertEquals(listOf("a", "b", "c", "d", "e", "🙂", "f"), Candidates.withEmoji(listOf("a", "b", "c", "d", "e", "f"), listOf("🙂"), at))
        // Negative: no emoji, nothing moves.
        assertEquals(texts, Candidates.chinese(texts, "", emptyList(), at).map { it.first })
    }

    @Test
    fun aWholeEmojiWordShowsItsBestEmojiEarly() { // feedback C2
        val texts = listOf("一", "二", "三", "四", "五", "六")
        val at = Candidates.emojiPosition(30)
        val emoji = listOf("🙂", "😀")
        // The best emoji follows the three best words (in Chinese mode the letters stay third); the others keep their place.
        assertEquals(listOf("一", "二", "三", "🙂", "四", "五", "😀", "六", "yi"), Candidates.mixed(texts, "yi", emoji, at, whole = true).map { it.first })
        assertEquals(listOf("一", "二", "yi", "三", "🙂", "四", "五", "😀", "六"), Candidates.chinese(texts, "yi", emoji, at, whole = true).map { it.first })
        assertEquals(listOf("一", "二", "三", "🙂", "四", "五", "😀", "六"), Candidates.withEmoji(texts, emoji, at, whole = true))
        assertEquals(listOf("一", "yi", "🙂", "😀"), Candidates.chinese(listOf("一"), "yi", emoji, at, whole = true).map { it.first })
        assertEquals(listOf("一", "🙂", "😀"), Candidates.withEmoji(listOf("一"), emoji, at, whole = true))
        // Negative: a word still being typed leaves every emoji at the weight's place.
        assertEquals(listOf("一", "二", "三", "四", "五", "🙂", "😀", "六", "yi"), Candidates.mixed(texts, "yi", emoji, at).map { it.first })
        // What is whole: a key of the person's own mappings; two letters at least; a prefix is not.
        val mine = mapOf("cat" to listOf("🐈"))
        assertTrue(Candidates.emojiWhole(null, "Cat", mine))
        assertFalse(Candidates.emojiWhole(null, "ca", mine))
        assertFalse(Candidates.emojiWhole(null, "c", mapOf("c" to listOf("🐈"))))
    }

    @Test
    fun mixedKeepsTheEnginesOrderAndPlacesEmojiByWeight() { // T04, PLAN §2.3
        val texts = listOf("一", "二", "三", "四", "五", "六")
        // The default emoji weight (30) puts emoji after five candidates; the letters come last.
        val list = Candidates.mixed(texts, "yi er", listOf("🙂"), Candidates.emojiPosition(30))
        assertEquals(listOf("一", "二", "三", "四", "五", "🙂", "六", "yi er"), list.map { it.first })
        assertEquals(listOf(0, 1, 2, 3, 4, Candidates.MIXED_EMOJI, 5, Candidates.MIXED_TYPED), list.map { it.second })
        assertEquals(2, Candidates.emojiPosition(100))
        assertEquals(7, Candidates.emojiPosition(0))
        // Fewer candidates than the position: the emoji follow them all.
        assertEquals(listOf("一", "🙂", "yi"), Candidates.mixed(listOf("一"), "yi", listOf("🙂"), 5).map { it.first })
    }

    @Test
    fun mixedNeverListsATextTwice() { // negative
        // The letters are already a candidate (an English word), and an emoji equals a candidate.
        val list = Candidates.mixed(listOf("book", "本", "🙂"), "book", listOf("🙂"), 1)
        assertEquals(listOf("book", "🙂", "本"), list.map { it.first })
        // Nothing typed and nothing found lists nothing.
        assertEquals(emptyList<Pair<String, Int>>(), Candidates.mixed(emptyList(), " ", emptyList(), 2))
    }

    @Test
    fun tapsMapIntoTheEnglishEnginesLayout() {
        // The centre of r is (350, 75); a tap at its left edge lands next to e.
        assertEquals(350 to 75, English.touchPoint('r', 0f, 0f))
        assertEquals(300 to 75, English.touchPoint('r', -0.5f, 0f))
        // Second and third rows start half a key and one and a half keys in.
        assertEquals(200 to 225, English.touchPoint('s', 0f, 0f))
        assertEquals(200 to 375, English.touchPoint('Z', 0f, 0f))
        // Taps far outside stay inside the layout; characters without a key map to nothing.
        assertEquals(0 to 0, English.touchPoint('q', -5f, -5f))
        assertNull(English.touchPoint('1', 0f, 0f))
    }

    /** 表情不挤错注音。保留送假名和同形词的实际读音。 */
    @Test fun japaneseReadingsFollowTheDisplayedWords() {
        val words = listOf(
            Candidates.Japanese("食べる", "たべる"), Candidates.Japanese("今日", "きょう"),
            Candidates.Japanese("あい", "あい"), Candidates.Japanese("コーヒー", "こーひー"),
            Candidates.Japanese("東京", "toukyou"), Candidates.Japanese("本", ""),
            Candidates.Japanese("𠮷", "よし"), Candidates.Japanese("池袋", "いけぶくろ", cross = true),
        )
        val plain = words.map { it.text }
        assertEquals(listOf("たべる", "きょう", "", "", "", "", "よし", "いけぶくろ"),
            Candidates.japaneseReadings(plain, words))
        val shown = Candidates.withEmoji(plain, listOf("🍚"), position = 1)
        assertEquals(listOf("たべる", "", "きょう", "", "", "", "", "よし", "いけぶくろ"),
            Candidates.japaneseReadings(shown, words))
        assertEquals("食べる", shown.first())
    }

    /** 同时覆盖跨语言和普通罗马字输入。 */
    @Test
    fun mixedReadingShowsOnlyCompleteJapaneseKanjiReadings() {
        fun piece(text: String, reading: String, typed: Lang, origin: Origin) =
            com.yuanzhe.kotomo.engine.Piece(0, 1, text, reading, typed, origin, origin != Origin.MOZC)
        val cross = SnapshotCandidate("池袋", Lang.JAPANESE, 0, SnapshotCandidate.FLAG_CROSS,
            listOf(piece("池袋", "いけぶくろ", Lang.CHINESE, Origin.PINYIN_JA)))
        assertEquals("いけぶくろ", Candidates.mixedReading(cross))
        val romaji = SnapshotCandidate("猫", Lang.JAPANESE, 0, 0, listOf(piece("猫", "ねこ", Lang.JAPANESE, Origin.MOZC)))
        assertEquals("ねこ", Candidates.mixedReading(romaji))
        assertEquals("", Candidates.mixedReading(romaji.copy(text = "猫舌",
            pieces = romaji.pieces + piece("舌", "", Lang.JAPANESE, Origin.MOZC))))
        val chinese = SnapshotCandidate("电脑", Lang.CHINESE, 0, 0, listOf(piece("电脑", "diannao", Lang.CHINESE, Origin.RIME)))
        assertEquals("", Candidates.mixedReading(chinese))
        val kana = SnapshotCandidate("コーヒー", Lang.JAPANESE, 0, SnapshotCandidate.FLAG_CROSS,
            listOf(piece("コーヒー", "コーヒー", Lang.ENGLISH, Origin.EN_JA)))
        assertEquals("", Candidates.mixedReading(kana))
    }

    @Test
    fun japaneseModePlacesCrossLanguageCandidatesAfterRomaji() { // PLAN §2.3, §9.10
        val own = listOf(Candidates.Japanese("会", "かい"), Candidates.Japanese("回", "かい"), Candidates.Japanese("かい", "かい"))
        val cross = listOf(
            Candidates.Japanese("開", "かい", cross = true, leads = true),
            Candidates.Japanese("回", "かい", cross = true, leads = true),
            Candidates.Japanese("キット", "きっと", cross = true),
        )
        // Romaji throughout: Mozc's best stays first, a leading cross-language candidate is next,
        // one the coordinator ranks below the romaji reading goes last; no text twice.
        assertEquals(listOf("会", "開", "回", "かい", "キット"), Candidates.japaneseWithCross(own, cross, "かい").map { it.text })
        // Not romaji (the reading keeps letters): the cross-language reading leads.
        val guess = listOf(Candidates.Japanese("どんじんg", "どんじんg"))
        val tokyo = listOf(Candidates.Japanese("東京", "とうきょう", cross = true, leads = true))
        assertEquals(listOf("東京", "どんじんg"), Candidates.japaneseWithCross(guess, tokyo, "どんじんg").map { it.text })
        // Negative: nothing to add leaves the list as it is, and at most three are added.
        assertEquals(own, Candidates.japaneseWithCross(own, emptyList(), "かい"))
        val many = (1..5).map { Candidates.Japanese("語$it", "ご", cross = true) }
        assertEquals(own.size + Candidates.JAPANESE_CROSS, Candidates.japaneseWithCross(own, many, "かい").size)
        assertEquals(emptyList<Candidates.Japanese>(), Candidates.japaneseCross(null))
    }

    @Test
    fun japaneseModePlacesFuzzyRuleCandidatesByTheCoordinatorsOrder() { // feedback B4
        fun word(text: String, reading: String, cost: Int, flags: Int) =
            SnapshotCandidate(text, Lang.JAPANESE, cost, flags, listOf(Piece(0, 5, text, reading, Lang.JAPANESE, Origin.MOZC, pinned = false)))
        val tokyo = word("東京", "とうきょう", 10, SnapshotCandidate.FLAG_FUZZY)
        val typed = word("ときょ", "ときょ", 20, 0)
        val late = word("特許", "とっきょ", 30, SnapshotCandidate.FLAG_FUZZY)
        val snapshot = Snapshot(1, 0, "tokyo", 5, "", listOf(tokyo, typed, late))
        val own = listOf("と居", "ときょ", "トキョ", "時よ").map { Candidates.Japanese(it, "ときょ") }
        // The rule's word the coordinator ranks first comes right after Mozc's best; the one it
        // ranks below the reading as typed comes after two of Mozc's own.
        val fuzzy = Candidates.japaneseCross(snapshot, fuzzy = true)
        assertEquals(listOf(true, true), fuzzy.map { it.fuzzy && !it.cross })
        assertEquals(listOf("と居", "東京", "ときょ", "特許", "トキョ", "時よ"), Candidates.japaneseWithCross(own, fuzzy, "ときょ").map { it.text })
        // Negative: with no rule on, a fuzzy reading is not taken.
        assertEquals(emptyList<Candidates.Japanese>(), Candidates.japaneseCross(snapshot))
        // Negative: at most three are added, and never a text Mozc already lists.
        val many = (1..5).map { Candidates.Japanese("語$it", "ご", fuzzy = true) } + Candidates.Japanese("ときょ", "ときょ", fuzzy = true)
        assertEquals(own.size + Candidates.JAPANESE_FUZZY, Candidates.japaneseWithCross(own, many, "ときょ").size)
    }

    @Test
    fun japaneseModeTakesTheParticleReadingFirst() { // T03-001, PLAN §5.4
        fun piece(begin: Int, end: Int, text: String, reading: String, origin: Origin) =
            Piece(begin, end, text, reading, Lang.JAPANESE, origin, pinned = false)
        val particle = SnapshotCandidate("本は", Lang.JAPANESE, 10, 0, listOf(piece(0, 3, "本", "ほん", Origin.MOZC), piece(3, 5, "は", "は", Origin.RULE)))
        val plain = SnapshotCandidate("本羽", Lang.JAPANESE, 20, 0, listOf(piece(0, 5, "本羽", "ほんわ", Origin.MOZC)))
        val own = listOf(Candidates.Japanese("本羽", "ほんわ"), Candidates.Japanese("ほんわ", "ほんわ"))
        val read = Candidates.japaneseCross(Snapshot(1, 0, "honwa", 5, "", listOf(particle, plain)))
        assertEquals(listOf("本は", "本羽", "ほんわ"), Candidates.japaneseWithCross(own, read, "ほんわ").map { it.text })
        // Negative: the coordinator's best romaji sentence has no particle; nothing is added.
        assertEquals(own, Candidates.japaneseWithCross(own, Candidates.japaneseCross(Snapshot(1, 0, "honwa", 5, "", listOf(plain, particle))), "ほんわ"))
        // Negative (feedback A7): letters still being typed after the sentence are no particle.
        val pending = SnapshotCandidate("本r", Lang.JAPANESE, 10, 0, listOf(piece(0, 3, "本", "ほん", Origin.MOZC), piece(3, 4, "r", "r", Origin.RULE)))
        assertEquals(emptyList<Candidates.Japanese>(), Candidates.japaneseCross(Snapshot(1, 0, "honr", 4, "", listOf(pending))))
    }

    private fun mixedPiece(text: String, reading: String, typed: Lang, origin: Origin, locked: Boolean = false) =
        Piece(0, 1, text, reading, typed, origin, pinned = false, locked = locked)

    /**
     * Device feedback (2026-11-26): a Chinese candidate with a short English word cut out of the
     * pinyin (`chuxian` → 出席an, `niku` → no哭) is left out; the indexes of the others stay.
     */
    @Test
    fun mixedLeavesOutShortEnglishWordsCutOutOfPinyin() {
        val sentence = SnapshotCandidate.FLAG_SENTENCE
        val best = SnapshotCandidate("出现", Lang.CHINESE, 0, sentence, listOf(mixedPiece("出现", "chuxian", Lang.CHINESE, Origin.RIME)))
        val noise = SnapshotCandidate("出席an", Lang.CHINESE, 10, sentence,
            listOf(mixedPiece("出席", "chuxi", Lang.CHINESE, Origin.RIME), mixedPiece("an", "an", Lang.ENGLISH, Origin.ENGLISH)))
        val front = SnapshotCandidate("no哭", Lang.CHINESE, 20, sentence,
            listOf(mixedPiece("no", "no", Lang.ENGLISH, Origin.ENGLISH), mixedPiece("哭", "ku", Lang.CHINESE, Origin.RIME)))
        val all = listOf(best, noise, front)
        val skip = Candidates.mixedSkip(all)
        assertEquals(setOf(1, 2), skip)
        val list = Candidates.mixed(all.map { it.text }, "chuxian", emptyList(), 5, skip = skip)
        assertEquals(listOf("出现" to 0, "chuxian" to Candidates.MIXED_TYPED), list)
        // Negative: a longer word, an acronym, a locked word and an English sentence stay.
        val word = SnapshotCandidate("用wifi", Lang.CHINESE, 0, sentence,
            listOf(mixedPiece("用", "yong", Lang.CHINESE, Origin.RIME), mixedPiece("wifi", "wifi", Lang.ENGLISH, Origin.ENGLISH)))
        val acronym = SnapshotCandidate("看TV", Lang.CHINESE, 0, sentence,
            listOf(mixedPiece("看", "kan", Lang.CHINESE, Origin.RIME), mixedPiece("TV", "tv", Lang.ENGLISH, Origin.ENGLISH)))
        val locked = SnapshotCandidate("出席an", Lang.CHINESE, 0, sentence,
            listOf(mixedPiece("出席", "chuxi", Lang.CHINESE, Origin.RIME), mixedPiece("an", "an", Lang.ENGLISH, Origin.ENGLISH, locked = true)))
        val english = SnapshotCandidate("no way", Lang.ENGLISH, 0, sentence,
            listOf(mixedPiece("no", "no", Lang.ENGLISH, Origin.ENGLISH), mixedPiece("way", "way", Lang.ENGLISH, Origin.ENGLISH)))
        listOf(word, acronym, locked, english).forEach { assertFalse(it.text, Candidates.mixedNoise(it)) }
        // Never the whole answer: when every candidate is noise, none is left out.
        assertEquals(emptySet<Int>(), Candidates.mixedSkip(listOf(noise, front)))
    }

    /**
     * Device feedback (2026-11-26): letters that read as romaji always offer their kana in Mixed
     * mode (`niku` showed ニク and 肉 but no にく): after the best Japanese candidate, katakana
     * not twice.
     */
    @Test
    fun mixedAlwaysOffersTheKanaOfRomaji() {
        val sentence = SnapshotCandidate.FLAG_SENTENCE
        val zh = SnapshotCandidate("你哭", Lang.CHINESE, 0, sentence, listOf(mixedPiece("你哭", "niku", Lang.CHINESE, Origin.RIME)))
        val ja = SnapshotCandidate("ニク", Lang.JAPANESE, 5, sentence, listOf(mixedPiece("ニク", "にく", Lang.JAPANESE, Origin.MOZC)))
        val meat = SnapshotCandidate("肉", Lang.JAPANESE, 6, sentence, listOf(mixedPiece("肉", "にく", Lang.JAPANESE, Origin.MOZC)))
        val all = listOf(zh, ja, meat)
        val kana = Candidates.mixedKana(all, "niku")
        assertEquals(Candidates.MixedKana("にく", 1), kana)
        val list = Candidates.mixed(all.map { it.text }, "niku", listOf("🍖"), 2, kana = kana)
        assertEquals(listOf("你哭", "ニク", "にく", "🍖", "肉", "niku"), list.map { it.first })
        assertEquals(Candidates.MIXED_KANA, list[2].second)
        // No Japanese candidate: the kana of the letters come last, before the letters as typed.
        val only = Candidates.mixedKana(listOf(zh), "niku")
        assertEquals(Candidates.MixedKana("にく", -1), only)
        assertEquals(listOf("你哭", "にく", "ニク", "niku"), Candidates.mixed(listOf("你哭"), "niku", emptyList(), 2, kana = only).map { it.first })
        // Negative: pinyin that is not romaji, and small-kana spellings, add no kana.
        assertNull(Candidates.mixedKana(emptyList(), "zhongguo"))
        assertNull(Candidates.mixedKana(emptyList(), "chuxian"))
    }

    /**
     * Review3 B1 (2026-12-28): with Japanese off in Mixed mode, letters that read as romaji add no
     * kana, so English alone keeps `nihongo` first and pinyin alone keeps 你哭 first (original
     * language first). Positive cases: all three languages, and Japanese alone, still add them.
     */
    @Test
    fun mixedKanaFollowsTheLanguagesTurnedOn() {
        val sentence = SnapshotCandidate.FLAG_SENTENCE
        val en = SnapshotCandidate("nihongo", Lang.ENGLISH, 0, sentence, listOf(mixedPiece("nihongo", "nihongo", Lang.ENGLISH, Origin.ENGLISH)))
        // English alone: no kana, the English word first.
        assertNull(Candidates.mixedKana(listOf(en), "nihongo", japaneseOn = false))
        assertEquals(listOf("nihongo"), Candidates.mixed(listOf("nihongo"), "nihongo", emptyList(), 2,
            kana = Candidates.mixedKana(listOf(en), "nihongo", japaneseOn = false)).map { it.first })
        // Pinyin alone: no kana either.
        val zh = SnapshotCandidate("你哭", Lang.CHINESE, 0, sentence, listOf(mixedPiece("你哭", "niku", Lang.CHINESE, Origin.RIME)))
        assertNull(Candidates.mixedKana(listOf(zh), "niku", japaneseOn = false))
        // All three: the romaji fallback still adds kana after the engine's answer.
        assertEquals(Candidates.MixedKana("にほんご", -1), Candidates.mixedKana(listOf(en), "nihongo", japaneseOn = true))
        // Japanese alone: the engine's reading follows the best Japanese candidate.
        val ja = SnapshotCandidate("日本語", Lang.JAPANESE, 0, sentence, listOf(mixedPiece("日本語", "にほんご", Lang.JAPANESE, Origin.MOZC)))
        assertEquals(Candidates.MixedKana("にほんご", 0), Candidates.mixedKana(listOf(ja), "nihongo", japaneseOn = true))
    }

    /**
     * Device feedback (2026-11-27): a phrase the person taught for these letters is offered even
     * when the engine does not list it: second after one use, first after more; one the engine
     * lists is not added twice.
     */
    @Test
    fun mixedOffersPhrasesThePersonTaught() {
        val texts = listOf("雄自愈", "熊子", "熊")
        val once = Candidates.mixed(texts, "xiongziyu", emptyList(), 5, learned = listOf("熊子禹"))
        assertEquals(listOf("雄自愈" to 0, "熊子禹" to Candidates.MIXED_LEARNED, "熊子" to 1, "熊" to 2, "xiongziyu" to Candidates.MIXED_TYPED), once)
        val more = Candidates.mixed(texts, "xiongziyu", emptyList(), 5, learned = listOf("熊子禹"), learnedFirst = true)
        assertEquals("熊子禹" to Candidates.MIXED_LEARNED, more.first())
        // Negative: what the engine lists already is not repeated (the engine ranks it).
        val listed = Candidates.mixed(texts, "xiongziyu", emptyList(), 5, learned = listOf("熊子"))
        assertEquals(listOf(0, 1, 2, Candidates.MIXED_TYPED), listed.map { it.second })
        // With no engine candidate at all the phrase still shows.
        assertEquals("熊子禹" to Candidates.MIXED_LEARNED, Candidates.mixed(emptyList(), "xiongziyu", emptyList(), 5, learned = listOf("熊子禹")).first())
    }

    /** The 9-key pinyin column: the syllables from the end of what is chosen, the engine's reading first. */
    @Test
    fun syllableChoicesListTheNextSyllable() {
        assertEquals(listOf("wang", "wan", "wa"), Candidates.syllableChoices("wangguoqiang", 0, null))
        // The best candidate read `wan` first: it leads.
        assertEquals(listOf("wan", "wang", "wa"), Candidates.syllableChoices("wangguoqiang", 0, "wan"))
        // After a chosen piece (wang → 王) the column moves on.
        assertEquals(listOf("guo", "gu"), Candidates.syllableChoices("wangguoqiang", 4, "guo"))
        // Up to the next boundary the person typed.
        assertEquals(listOf("xi"), Candidates.syllableChoices("xi'an", 0, null))
        // Nothing to choose: one letter left, nothing left, or no syllable.
        assertEquals(emptyList<String>(), Candidates.syllableChoices("wangg", 4, null))
        assertEquals(emptyList<String>(), Candidates.syllableChoices("wang", 4, null))
        assertEquals(emptyList<String>(), Candidates.syllableChoices("vvv", 0, null))
    }

    /** The full list of a long composition never moves what its first answer already showed. */
    @Test
    fun settledKeepsTheOrderAlreadyShown() {
        val full = listOf("丙" to 0, "🐱" to -2, "甲" to 1, "丁" to 2, "乙" to 3)
        assertEquals(
            listOf("甲" to 1, "🐱" to -2, "乙" to 3, "丙" to 0, "丁" to 2),
            Candidates.settled(full, listOf("甲", "乙", "gone")),
        )
        // Negative: nothing shown before, or the same order: the list as it is.
        assertTrue(Candidates.settled(full, emptyList()) === full)
        assertTrue(Candidates.settled(full, listOf("丙", "甲")) === full)
    }
}
