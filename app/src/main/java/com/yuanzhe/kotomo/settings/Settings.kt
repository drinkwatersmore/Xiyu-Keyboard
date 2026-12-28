/**
 * [INPUT]: 依赖输入模式、工具、模糊音规则，以及 Themes 的玻璃与明暗。
 * [OUTPUT]: 提供 Settings 与它的各组选项、默认值和取值范围。
 * [POS]: 设置的数据模型。读写偏好文件在 SettingsFormat，主题另存在自己的文件里。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import com.yuanzhe.kotomo.ime.DoublePinyin
import com.yuanzhe.kotomo.ime.FuzzyRule
import com.yuanzhe.kotomo.ime.JapaneseFuzzyRule
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Tool

/** Chooses when the keyboard splits into two thumb-zone halves. */
enum class SplitLayout { AUTO, ALWAYS, NEVER }

/** Chooses one-handed mode: off, or the keys pushed toward the left or right thumb. */
enum class OneHanded { OFF, LEFT, RIGHT }

/**
 * Chooses the script Chinese is committed in: Mainland Simplified, OpenCC standard Traditional, or
 * Taiwan or Hong Kong Traditional with their regional phrases (PLAN §8.4).
 */
enum class ChineseScript { SIMPLIFIED, TRADITIONAL, TAIWAN, HONG_KONG }


/** The computer the PC layout types to (PLAN §10.11): names the modifiers and the shortcuts. */
enum class PcHost { WINDOWS, MACOS, LINUX }

/** How strong a key press feels: the phone's own touch feedback, or one of three fixed strengths. */
enum class HapticStrength { SYSTEM, LIGHT, MEDIUM, STRONG }

/** How high the key clicks sound. */
enum class SoundPitch { LOW, NORMAL, HIGH }

/** How bold the letters on the keys are. */
enum class KeyWeight { LIGHT, REGULAR, BOLD }

/** How much a held backspace may take at a time once it speeds up. */
enum class DeleteReach { LETTER, WORD, LINE }

/** How the settings app's glass looks: clear with bright edges, or frosted and calmer to read on. */
enum class GlassLook { CLEAR, FROSTED }

/**
 * What a gesture or a held key does (`gestures.swipe_up`, `gestures.space_hold` and the like).
 * Notes: each place offers its own part of these ([FLICKS], [SPACE], [EMOJI], [ENTER]); stored by
 * lowercase name.
 */
enum class Shortcut {
    NONE, CAPITAL, HINT, CURSOR, UNDO, REDO, COPY, PASTE, SELECT_ALL, LINE_START, LINE_END, NEWLINE, HIDE,
    VOICE, CLIPBOARD, HANDWRITING, TRANSLATE, AI, KEYBOARDS, LANGUAGE;

    companion object {
        /** What a flick on a letter key may do. */
        val FLICKS = listOf(NONE, HINT, CAPITAL, UNDO, REDO, COPY, PASTE, SELECT_ALL, LINE_START, LINE_END, HIDE)
        /** What holding the space bar may do. */
        val SPACE = listOf(CURSOR, VOICE, KEYBOARDS, NONE)
        /** What holding the emoji key may do. */
        val EMOJI = listOf(LANGUAGE, NONE, VOICE, CLIPBOARD, HANDWRITING, TRANSLATE, AI, KEYBOARDS)
        /** What holding Enter may do. */
        val ENTER = listOf(NONE, NEWLINE, HIDE, VOICE)
    }
}

/** Chooses how strongly Mixed mode offers cross-language candidates (PLAN §2.3). */
enum class MixedLevel { CONSERVATIVE, BALANCED, AGGRESSIVE }

/**
 * One of the three languages of the candidates: the one the person writes most (`mixed.primary`),
 * whose candidates come a little earlier when the letters read in several languages, and the ones
 * offered at all (`mixed.languages`).
 */
enum class PrimaryLanguage { CHINESE, JAPANESE, ENGLISH }

/**
 * Chooses what the space key does while a composition is open (ADR-010): mark a boundary and
 * keep typing, commit the first candidate, or convert and then move to the next candidate.
 *
 * Notes: each of Chinese, Japanese and Mixed mode keeps its own choice; only Mixed mode offers
 * [SEPARATE] (see [CompositionKeys.SPACE_CHOICES]).
 */
enum class SpaceKey { SEPARATE, COMMIT_FIRST, NEXT }

/**
 * Chooses what Enter commits while a composition is open (ADR-010): the composition as the field
 * shows it (the letters, or the kana in Japanese mode), or the first candidate.
 *
 * Notes: after the space key chose a candidate ([SpaceKey.NEXT]) the field shows that candidate,
 * and Enter commits it under either choice.
 */
enum class EnterKey { SHOWN, FIRST }

/** Holds one input mode's space and Enter behavior during composition; only Mixed mode's is a setting. */
data class CompositionKeys(val space: SpaceKey, val enter: EnterKey) {
    companion object {
        /** Chinese mode as shipped: space commits the first candidate, Enter the letters. */
        val CHINESE = CompositionKeys(SpaceKey.COMMIT_FIRST, EnterKey.SHOWN)
        /** Japanese mode as Japanese keyboards do: space converts, Enter commits what is shown. */
        val JAPANESE = CompositionKeys(SpaceKey.NEXT, EnterKey.SHOWN)
        /**
         * Mixed mode: space commits the first candidate, the one the bar highlights, as Enter
         * does (a boundary is typed with the apostrophe, or not at all: the engine segments).
         */
        val MIXED = CompositionKeys(SpaceKey.COMMIT_FIRST, EnterKey.FIRST)
    }
}

/**
 * Holds the cross-language conversion switches (PLAN §9.10) and what the bar shows beside such a
 * candidate; every switch is on by default.
 */
data class CrossLanguage(
    val pinyinToKanji: Boolean = true,
    val englishToKanji: Boolean = true,
    val englishToKatakana: Boolean = true,
    val wholeSentence: Boolean = true,
    val readings: Boolean = true,
    val emoji: Boolean = true,
)

/**
 * Holds what decides the candidates: the languages offered and how the likely one is told, the
 * cross-language switches, and the space and Enter keys while composing.
 */
data class Mixed(
    val level: MixedLevel = MixedLevel.BALANCED,
    val cross: CrossLanguage = CrossLanguage(),
    /** The languages candidates are offered in (`mixed.languages`); never empty. */
    val languages: Set<PrimaryLanguage> = PrimaryLanguage.entries.toSet(),
    /** The language written most; Chinese by default. */
    val primary: PrimaryLanguage = PrimaryLanguage.CHINESE,
    /** How much the text before the cursor decides the language, in percent (`mixed.context_percent`). */
    val contextPercent: Int = 40,
    /** Of the rest, how much the long habit decides, against the last few commits (`mixed.habit_percent`). */
    val habitPercent: Int = 40,
    /** How early emoji come among the candidates, 0–100 (`mixed.weight_emoji`). */
    val weightEmoji: Int = 30,
    /**
     * A word typed in full shows its best emoji after the three best candidates, whatever the
     * emoji weight (`mixed.emoji_eager`, feedback C2); off: every emoji where the weight puts it.
     */
    val emojiEager: Boolean = false,
    /** Shows a small 中 / EN / 日 language badge next to Mixed candidates (`mixed.language_tags`). */
    val languageTags: Boolean = true,
    /** 按光标前后的文字调整候选顺序，全部在手机上完成（`mixed.context_order`）；三种中日输入模式都用它。 */
    val contextOrder: Boolean = true,
    /** 仅本机授权。独立于 Mitsu 的即时学习。 */
    val personalTraining: Boolean = false,
    /** A pinyin syllable may be typed by its initial alone (`tq` → 天气; `mixed.abbreviation`). */
    val abbreviation: Boolean = true,
    /**
     * Whole spellings also find trending searches (Baidu, Toutiao, Zhihu, Google Trends
     * Japan), downloaded every few hours (`mixed.hot_words`); nothing typed is sent.
     */
    val hotWords: Boolean = false,
    /** After a commit, words that may come next: what the person typed there before (`mixed.predict`). */
    val predict: Boolean = true,
    /** How many of those words the bar offers (`mixed.predictions`). */
    val predictions: Int = 6,
    val keys: CompositionKeys = CompositionKeys.MIXED,
)

/**
 * Holds how the keyboard learns from the person's choices (`learning.*`), read as a
 * [com.yuanzhe.kotomo.ime.LearnTuning].
 */
data class Learning(
    /** How quickly a choice moves up (`learning.speed`). */
    val speed: LearnSpeed = LearnSpeed.NORMAL,
    /** The part of a word's rank that follows the last few days, in percent (`learning.recent_percent`). */
    val recentPercent: Int = 35,
    /** After how many days without use a habit is half forgotten (`learning.lasting_days`). */
    val lastingDays: Int = 90,
)

/** How many choices bring a word to the front: about four, two or one ([times] scales each choice). */
enum class LearnSpeed(val times: Double) { CAREFUL(0.5), NORMAL(1.0), FAST(2.0) }

/**
 * Holds the clipboard settings (PLAN §10.7): whether copied text is kept in the history, how many
 * unpinned items and for how many days, and whether the quick-paste strip offers what was just
 * copied, and how long.
 *
 * Notes: none of them records anything in sensitive fields, for clips marked sensitive or in
 * incognito mode.
 */
data class ClipboardSettings(
    val history: Boolean = true,
    val retentionDays: Int = 7,
    /** The most unpinned items kept (`clipboard.max_items`). */
    val maxItems: Int = 200,
    val quickPaste: Boolean = true,
    /** How long the strip offers a new clip, in seconds (`clipboard.quick_paste_seconds`). */
    val quickPasteSeconds: Int = 60,
    /** Package names of the apps in whose fields nothing is recorded or offered (PLAN §10.7). */
    val excludedApps: Set<String> = emptySet(),
)

/**
 * Holds what a key press feels and sounds like (`keys.haptics`, `keys.sound`, `feel.*`).
 * Notes: silent while the phone's ringer is, whatever is set here.
 */
data class Feel(
    val haptics: Boolean = true,
    val strength: HapticStrength = HapticStrength.SYSTEM,
    val sound: Boolean = true,
    /** The clicks' loudness, in percent (`feel.volume`). */
    val volume: Int = 60,
    val pitch: SoundPitch = SoundPitch.NORMAL,
    /** A tick for every character the space bar moves the cursor over (`feel.cursor`). */
    val cursor: Boolean = true,
    /** Ticks that follow a flick on a letter key, there and back (`feel.flick`). */
    val flick: Boolean = true,
    /** The short tone when voice typing starts listening (`feel.voice_chime`). */
    val voiceChime: Boolean = true,
)

/**
 * Holds what gestures and held keys do (PLAN §8.1).
 *
 * Notes: [spaceCursor] moves the cursor by sliding along the space bar; [deleteSwipe] deletes
 * whole words by sliding left from backspace; [doubleSpacePeriod] turns two quick spaces after a
 * word into a full stop; [smartSpace] drops the space typed after a picked English word before
 * punctuation and adds one after it.
 */
data class Gestures(
    /** How long a key is held before it counts as a long press, in ms; 0 follows the phone (`gestures.long_press_ms`). */
    val longPressMs: Int = 0,
    /** What a flick up on a letter key does (`gestures.swipe_up`). */
    val swipeUp: Shortcut = Shortcut.HINT,
    /** What a flick down on a letter key does (`gestures.swipe_down`). */
    val swipeDown: Shortcut = Shortcut.CAPITAL,
    /** How far a flick goes before it counts, in percent of the key's height (`gestures.swipe_percent`). */
    val swipePercent: Int = 50,
    val spaceCursor: Boolean = true,
    /** How fast the cursor follows the finger, in percent (`gestures.cursor_speed`). */
    val cursorSpeed: Int = 100,
    /** A magnified view of the text around the cursor while the space bar moves it (`gestures.loupe`). */
    val loupe: Boolean = true,
    /** What holding the space bar does (`gestures.space_hold`). */
    val spaceHold: Shortcut = Shortcut.CURSOR,
    /** What holding the emoji key does (`gestures.emoji_hold`). */
    val emojiHold: Shortcut = Shortcut.LANGUAGE,
    /** What holding Enter does (`gestures.enter_hold`). */
    val enterHold: Shortcut = Shortcut.NONE,
    /** How much a held backspace takes at a time in the end (`gestures.delete_reach`). */
    val deleteReach: DeleteReach = DeleteReach.LINE,
    /** How fast a held backspace deletes, in percent (`gestures.delete_speed`). */
    val deleteSpeed: Int = 100,
    val deleteSwipe: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val smartSpace: Boolean = true,
)

/** Holds voice typing's settings (`voice.*`). */
data class VoiceSettings(
    /** Listening ends after this many seconds without speech (`voice.silence_seconds`). */
    val silenceSeconds: Int = 8,
    /** One session listens this many minutes at most (`voice.max_minutes`). */
    val maxMinutes: Int = 5,
    /** Loads the speech model as the keyboard opens, so the first word is not waited for (`voice.preload`). */
    val preload: Boolean = false,
)

/**
 * Holds the AI settings (PLAN §11): whether the keyboard's AI button may hand text to Gemini Nano.
 *
 * Notes: off by default; while off, Kotomo makes no GenAI call at all.
 */
data class AiSettings(
    val enabled: Boolean = false,
    /** An online model reached with the person's own API key (`ai.remote.*`); the key itself is not a setting. */
    val remote: RemoteAi = RemoteAi(),
)

/**
 * An OpenAI-compatible chat API the person connected (`ai.remote.*`): where it is, which model,
 * and what it is used for: the writing assistant, translation, and fixing what voice typing heard
 * (the text only; the speech stays on the phone). The API key is kept apart, encrypted ([com.yuanzhe.kotomo.ai.ApiKeyStore]).
 */
data class RemoteAi(
    val baseUrl: String = "",
    val model: String = "",
    val writing: Boolean = true,
    val translate: Boolean = true,
    val voice: Boolean = true,
)

/**
 * Holds every setting the person can change in the settings app, with the defaults a fresh
 * install starts from.
 *
 * Notes: immutable; change it with `copy` through [SettingsStore.set]. Stored as a versioned
 * Preferences DataStore file (see [SettingsFormat]); the format is documented in
 * `doc/en-us/settings-format.md`.
 */
data class Settings(
    /**
     * Web-address fields type directly in English (B5); off, they type as anywhere else, since a
     * browser's address bar also searches.
     */
    val urlEnglish: Boolean = false,
    val mixed: Mixed = Mixed(),
    val learning: Learning = Learning(),
    /** The Japanese fuzzy rules turned on (`japanese.fuzzy.*`, feedback B4); none by default. */
    val japaneseFuzzy: Set<JapaneseFuzzyRule> = emptySet(),
    val chineseScript: ChineseScript = ChineseScript.SIMPLIFIED,
    /** The fuzzy-pinyin rules turned on (PLAN §9.6); none by default. */
    val chineseFuzzy: Set<FuzzyRule> = emptySet(),
    /** A pinyin key also reads as its neighbour (`nohao` → 你好; `chinese.key_correction`, on by default: ADR-016). */
    val chineseKeyCorrection: Boolean = true,
    val split: SplitLayout = SplitLayout.AUTO,
    val thumbZoneDp: Int = 268,
    val tabletopLowerHalf: Boolean = true,
    val oneHanded: OneHanded = OneHanded.OFF,
    val heightPercent: Int = 100,
    /** The keys' height on a sideways screen (`layout.landscape_height_percent`); [heightPercent] until it is set. */
    val landscapeHeightPercent: Int = 100,
    val longPressSymbols: Boolean = true,
    /**
     * While Mixed mode composes, the Shift key types the syllable separator ' instead (B1); off by
     * default: Shift capitalizes, and the separator is on the apostrophe key.
     */
    val shiftSeparator: Boolean = false,
    /**
     * Backspace right after a Mixed commit brings the composition back (PLAN §5.6), to choose
     * again. Off by default: it deletes one character as anywhere else, and letters already
     * committed never come back.
     */
    val backspaceRestores: Boolean = false,
    val keyHints: Boolean = true,
    /** The code being typed, split into syllables, in a small line at the top of the candidate bar (`keys.preedit`). */
    val preedit: Boolean = true,
    /** The size of the candidates' text, in percent of the design's (`bar.text_percent`). */
    val barTextPercent: Int = 100,
    val feel: Feel = Feel(),
    val gestures: Gestures = Gestures(),
    /** The comma, full stop and symbol page type half-width marks (`punctuation.half_width`); a flick up types the other width. */
    val halfWidthMarks: Boolean = false,
    /** Curly quotes for the ASCII quote keys (PLAN §10.8); off by default. */
    val smartQuotes: Boolean = false,
    /** An opening bracket or quote types its closing one too (PLAN §10.8); off by default. */
    val autoPair: Boolean = false,
    val incognito: Boolean = false,
    /** Keeps the learned readings encrypted at rest (PLAN §14); off by default. */
    val learnedEncrypted: Boolean = false,
    val clipboard: ClipboardSettings = ClipboardSettings(),
    val voice: VoiceSettings = VoiceSettings(),
    /** How long the pen rests before handwriting is read, in ms (`handwriting.pause_ms`). */
    val inkPauseMs: Int = 700,
    val theme: KeyboardTheme = KeyboardTheme.CLASSIC,
    val shade: ThemeShade = ThemeShade.SYSTEM,
    val keyRadiusDp: Int = 10,
    val ai: AiSettings = AiSettings(),
    /** The toolbar's tools after More, in the person's order (PLAN §10.10). */
    val toolOrder: List<Tool> = Tool.configurable,
    /** The tools kept off the toolbar; they wait under More. */
    val hiddenTools: Set<Tool> = Tool.offBar,
    /** Show an autofill service's inline suggestions in the bar (PLAN §10.10, Android 11 and later). */
    val inlineAutofill: Boolean = true,
    /** Key and layout customizations (PLAN §10.9). */
    val keyStyle: KeyStyle = KeyStyle(),
    /** The keyboard floats over the app and can be dragged (PLAN §10.9). */
    val floating: Boolean = false,
    /** The floating keyboard's width, in dp (`layout.float_width_dp`). */
    val floatWidthDp: Int = 380,
    /** The emoji panel's favorites, one per line in the order added (PLAN §10.6; EmojiExtras.parseFavorites). */
    val emojiFavorites: String = "",
    /** The person's own emoji combinations, one per line (EmojiExtras.parseCombos). */
    val emojiCombos: String = "",
    /** The person's word → emoji mappings, `word=emoji` per line (EmojiExtras.parseMappings). */
    val emojiMappings: String = "",
    /** `v` at the start of a composition opens the quick input (PLAN §10.4). */
    val quickInput: Boolean = true,
    /** The person's quick-input replacements, `abbreviation=text` per line (QuickInput.parseCustom). */
    val quickCustom: String = "",
    /** The double-pinyin scheme, or null for full pinyin (PLAN §10.4). */
    val doublePinyin: DoublePinyin? = null,
    /** How the settings app's glass looks (`app.glass`). */
    val glass: GlassLook = GlassLook.CLEAR,
) {
    /** The tools the toolbar shows after More, in order; the rest are under More. */
    val tools: List<Tool> get() = toolOrder.filter { it !in hiddenTools }

    /**
     * The modes the keyboard offers: Mixed only. It types Chinese, Japanese and English in one
     * place, so the single-language modes are gone from the keyboard.
     */
    val modes: List<Mode> get() = listOf(Mode.MIXED)

    /** The space and Enter behavior of [mode]'s compositions; null for modes without a choice. */
    fun keys(mode: Mode): CompositionKeys? = when (mode) {
        Mode.CHINESE -> CompositionKeys.CHINESE
        Mode.JAPANESE -> CompositionKeys.JAPANESE
        Mode.MIXED -> mixed.keys
        else -> null
    }

    /** Returns [wanted] when the keyboard offers it, otherwise the first mode it offers. */
    fun usable(wanted: Mode?): Mode = wanted?.takeIf { it in modes } ?: modes.first()

    companion object {
        /** Allowed keyboard heights, in percent of the designed height. */
        val HEIGHT_RANGE = 70..140
        /** Allowed widths of one split half, in dp. */
        val THUMB_RANGE = 200..340
        /** Allowed emoji weights and other plain shares, in percent. */
        val PERCENT_RANGE = 0..100
        /** Allowed shares of the text before the cursor and of the last days: something is always left to the rest. */
        val SHARE_RANGE = 0..80
        /** Allowed numbers of next-word suggestions. */
        val PREDICTION_RANGE = 3..12
        /** Allowed days until a habit is half forgotten. */
        val LASTING_RANGE = 14..365
        /** Allowed sizes of the candidates' text, in percent of the design's. */
        val BAR_TEXT_RANGE = 80..140
        /** Allowed widths of the floating keyboard, in dp. */
        val FLOAT_RANGE = 280..480
        /** Allowed loudness of the key clicks, in percent. */
        val VOLUME_RANGE = 10..100
        /** Allowed long-press times, in ms (0, the phone's own, is allowed too). */
        val LONG_PRESS_RANGE = 200..800
        /** Allowed flick distances, in percent of the key's height. */
        val SWIPE_RANGE = 25..90
        /** Allowed speeds of the cursor and of a held backspace, in percent. */
        val SPEED_RANGE = 50..200
        /** Allowed clipboard sizes, in unpinned items. */
        val CLIP_ITEMS_RANGE = 20..1000
        /** Allowed times the quick-paste strip stays, in seconds. */
        val QUICK_PASTE_RANGE = 10..300
        /** Allowed silences that end voice typing, in seconds. */
        val SILENCE_RANGE = 3..30
        /** Allowed lengths of one voice-typing session, in minutes. */
        val VOICE_MINUTES_RANGE = 1..15
        /** Allowed rests of the pen before handwriting is read, in ms. */
        val INK_PAUSE_RANGE = 300..2000
        /** Allowed clipboard retention, in days. */
        val RETENTION_RANGE = 1..90
        /** Allowed key corner radii, in dp. */
        val RADIUS_RANGE = 0..24
    }
}

/**
 * Holds the key and layout customizations of PLAN §10.9: the gaps between and around the keys, the
 * labels, what the bottom row holds, a row of digits above the letters, the function keys mirrored
 * to the other side (Enter and ⇧ on the left), and the person's own long-press symbols per letter.
 * Notes: [longPress] maps a lowercase letter to the symbols its long press offers, the first also
 * drawn in the key's corner; [KeyStyle.parse] reads the settings' text form.
 */
data class KeyStyle(
    val gapDp: Int = 6,
    /** The gap between rows, in dp at the designed key height (`keys.row_gap_dp`). */
    val rowGapDp: Int = 11,
    /** The empty strip under the last row and at both sides, in dp (`layout.bottom_pad_dp`, `layout.side_pad_dp`). */
    val bottomPadDp: Int = 8,
    val sidePadDp: Int = 4,
    val textPercent: Int = 100,
    val weight: KeyWeight = KeyWeight.REGULAR,
    /** The size of the corner hints, in percent of the design's (`keys.hint_percent`). */
    val hintPercent: Int = 100,
    /** A balloon over the pressed letter shows what it types (`keys.balloon`). */
    val balloon: Boolean = true,
    val numberRow: Boolean = false,
    val spacePercent: Int = 100,
    /** The person's own words on the space bar (`layout.space_label`); blank for the designed ones. */
    val spaceLabel: String = "",
    /** Which of the bottom row's keys are there (`layout.comma_key` and the like); the space bar takes a missing one's room. */
    val commaKey: Boolean = true,
    val emojiKey: Boolean = true,
    val periodKey: Boolean = true,
    val mirrored: Boolean = false,
    val longPress: Map<Char, String> = emptyMap(),
) {
    companion object {
        /** Allowed gaps between keys, in dp. */
        val GAP_RANGE = 1..14
        /** Allowed gaps between rows, in dp. */
        val ROW_GAP_RANGE = 3..20
        /** Allowed strips under the last row, in dp. */
        val BOTTOM_RANGE = 0..60
        /** Allowed strips at both sides, in dp. */
        val SIDE_RANGE = 0..28
        /** Allowed key label sizes, in percent of the design's. */
        val TEXT_RANGE = 70..160
        /** Allowed corner hint sizes, in percent of the design's. */
        val HINT_RANGE = 70..160
        /** The longest text the space bar shows, in characters. */
        const val MAX_SPACE_LABEL = 16
        /** Allowed space bar widths, in percent of the design's. */
        val SPACE_RANGE = 60..140
        /** The most symbols one letter's long press may offer. */
        const val MAX_SYMBOLS = 12

        /**
         * Reads long-press symbols from their text form: one `letter=symbols` per line. Lines
         * that are not a letter a–z, an equals sign and at least one symbol
         * are skipped; letters are lowercased, symbols cut at [MAX_SYMBOLS], the last line for a
         * letter wins.
         */
        fun parse(text: String): Map<Char, String> = text.split('\n').mapNotNull { line ->
            val at = line.indexOf('=')
            if (at < 0) return@mapNotNull null
            val letter = line.substring(0, at).trim().lowercase().singleOrNull()?.takeIf { it in 'a'..'z' } ?: return@mapNotNull null
            val cps = line.substring(at + 1).filterNot { it.isWhitespace() }.codePoints().toArray().take(MAX_SYMBOLS)
            if (cps.isEmpty()) null else letter to cps.joinToString("") { String(Character.toChars(it)) }
        }.toMap()

        /** Writes long-press symbols as [parse] reads them, one letter per line in a–z order. */
        fun format(map: Map<Char, String>): String = map.toSortedMap().entries.joinToString("\n") { (k, v) -> "$k=$v" }
    }
}
