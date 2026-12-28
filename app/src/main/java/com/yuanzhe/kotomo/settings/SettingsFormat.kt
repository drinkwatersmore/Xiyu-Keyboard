/**
 * [INPUT]: 依赖 DataStore 偏好键、Settings 的默认值与范围，以及 KeyboardTheme 对旧主题名字的解释。
 * [OUTPUT]: SettingsFormat 在 Settings 与偏好文件之间互相转换。
 * [POS]: 偏好文件唯一的编解码。SettingsStore 与备份恢复都经过它。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuanzhe.kotomo.ime.DoublePinyin
import com.yuanzhe.kotomo.ime.FuzzyRule
import com.yuanzhe.kotomo.ime.JapaneseFuzzyRule
import com.yuanzhe.kotomo.ime.Tool

/**
 * Maps [Settings] to and from the keys of its Preferences file: one [Slot] per key.
 *
 * Notes: enum values are stored by their lowercase constant name, so renaming a constant is a
 * format change. Values out of range or unknown (from a newer version) read as the default and
 * stay untouched in the file until the person changes that setting; keys this version does not
 * know (a newer version's, or options an older one had) are never removed.
 */
internal object SettingsFormat {
    /** The format version this build writes. */
    const val VERSION = 1

    val version = intPreferencesKey("format_version")
    val updated = longPreferencesKey("updated_utc_ms")

    /**
     * One key of the file: [read] applies its value to the settings (which keep their default
     * when it is missing or not allowed), [write] stores it when it changed.
     */
    private class Slot(val read: (Settings, Preferences) -> Settings, val write: (MutablePreferences, Settings, Settings) -> Unit)

    /** A slot for any stored type: [decode] returns null for a value that is not allowed. */
    private fun <S, T> slot(
        key: Preferences.Key<S>, decode: (S) -> T?, encode: (T) -> S, get: (Settings) -> T, set: Settings.(T) -> Settings,
    ) = Slot(
        read = { s, p -> p[key]?.let(decode)?.let { s.set(it) } ?: s },
        write = { p, old, new -> if (get(old) != get(new)) p[key] = encode(get(new)) },
    )

    /** A slot for a switch. */
    private fun flag(name: String, get: (Settings) -> Boolean, set: Settings.(Boolean) -> Settings) =
        slot(booleanPreferencesKey(name), { it }, { it }, get, set)

    /** A slot for a number, which reads as the default outside [range]. */
    private fun number(name: String, range: IntRange, get: (Settings) -> Int, set: Settings.(Int) -> Settings) =
        slot(intPreferencesKey(name), { v -> v.takeIf { it in range } }, { it }, get, set)

    /** A slot for a choice among [values], which reads as the default for any other name. */
    private fun <E : Enum<E>> choice(name: String, values: List<E>, get: (Settings) -> E, set: Settings.(E) -> Settings) =
        slot(stringPreferencesKey(name), { raw -> values.firstOrNull { it.key == raw } }, { it.key }, get, set)

    /** A slot for the person's own text. */
    private fun text(name: String, get: (Settings) -> String, set: Settings.(String) -> Settings) =
        slot(stringPreferencesKey(name), { it }, { it }, get, set)

    /**
     * A slot for a gesture that got its own choice after the switch [before] had decided it: while
     * [key] is missing the gesture is [on] with the switch on and nothing with it off. Changing
     * the switch later stores the gesture too, so it stays as the person sees it.
     */
    private fun since(
        key: Preferences.Key<String>, values: List<Shortcut>, before: Preferences.Key<Boolean>, on: Shortcut,
        switch: (Settings) -> Boolean, get: (Settings) -> Shortcut, set: Settings.(Shortcut) -> Settings,
    ) = Slot(
        read = { s, p -> s.set(p[key]?.let { raw -> values.firstOrNull { it.key == raw } } ?: if (p[before] == false) Shortcut.NONE else on) },
        write = { p, old, new -> if (get(old) != get(new) || switch(old) != switch(new)) p[key] = get(new).key },
    )

    /** A switch's slot in the settings' [Mixed]. */
    private fun mixedFlag(name: String, get: (Mixed) -> Boolean, set: Mixed.(Boolean) -> Mixed) =
        flag("mixed.$name", { get(it.mixed) }) { copy(mixed = mixed.set(it)) }

    /** A switch's slot among the cross-language ones. */
    private fun cross(name: String, get: (CrossLanguage) -> Boolean, set: CrossLanguage.(Boolean) -> CrossLanguage) =
        mixedFlag("cross.$name", { get(it.cross) }) { copy(cross = cross.set(it)) }

    private val height = intPreferencesKey("layout.height_percent")
    private val landscapeHeight = intPreferencesKey("layout.landscape_height_percent")
    private val keyHints = booleanPreferencesKey("keys.corner_hints")
    private val doublePinyin = stringPreferencesKey("chinese.double_pinyin")
    private val spaceCursor = booleanPreferencesKey("gestures.space_cursor")
    private val swipeUp = stringPreferencesKey("gestures.swipe_up")
    private val spaceHold = stringPreferencesKey("gestures.space_hold")
    private val theme = stringPreferencesKey("theme.choice")
    private val themeShade = stringPreferencesKey("theme.shade")
    private val toolOrder = stringPreferencesKey("toolbar.order")
    private val hiddenTools = stringPreferencesKey("toolbar.hidden")

    /** Every key but the toolbar's two, which are read and written together. */
    private val slots: List<Slot> = listOf(
        // What the candidates are (`mixed.*`, `chinese.*`, `japanese.*`).
        flag("modes.url_english", { it.urlEnglish }) { copy(urlEnglish = it) },
        choice("mixed.level", MixedLevel.entries, { it.mixed.level }) { copy(mixed = mixed.copy(level = it)) },
        slot(
            stringPreferencesKey("mixed.languages"),
            { raw -> PrimaryLanguage.entries.filter { it.key in raw.split(',') }.toSet().ifEmpty { null } },
            { set -> PrimaryLanguage.entries.filter { it in set }.joinToString(",") { it.key } },
            { it.mixed.languages },
        ) { copy(mixed = mixed.copy(languages = it)) },
        choice("mixed.primary", PrimaryLanguage.entries, { it.mixed.primary }) { copy(mixed = mixed.copy(primary = it)) },
        number("mixed.context_percent", Settings.SHARE_RANGE, { it.mixed.contextPercent }) { copy(mixed = mixed.copy(contextPercent = it)) },
        number("mixed.habit_percent", Settings.PERCENT_RANGE, { it.mixed.habitPercent }) { copy(mixed = mixed.copy(habitPercent = it)) },
        cross("pinyin_to_kanji", { it.pinyinToKanji }) { copy(pinyinToKanji = it) },
        cross("english_to_kanji", { it.englishToKanji }) { copy(englishToKanji = it) },
        cross("english_to_katakana", { it.englishToKatakana }) { copy(englishToKatakana = it) },
        cross("whole_sentence", { it.wholeSentence }) { copy(wholeSentence = it) },
        cross("readings", { it.readings }) { copy(readings = it) },
        cross("emoji", { it.emoji }) { copy(emoji = it) },
        number("mixed.weight_emoji", Settings.PERCENT_RANGE, { it.mixed.weightEmoji }) { copy(mixed = mixed.copy(weightEmoji = it)) },
        mixedFlag("emoji_eager", { it.emojiEager }) { copy(emojiEager = it) },
        mixedFlag("language_tags", { it.languageTags }) { copy(languageTags = it) },
        mixedFlag("personal_training", { it.personalTraining }) { copy(personalTraining = it) },
        mixedFlag("context_order", { it.contextOrder }) { copy(contextOrder = it) },
        mixedFlag("abbreviation", { it.abbreviation }) { copy(abbreviation = it) },
        mixedFlag("hot_words", { it.hotWords }) { copy(hotWords = it) },
        mixedFlag("predict", { it.predict }) { copy(predict = it) },
        number("mixed.predictions", Settings.PREDICTION_RANGE, { it.mixed.predictions }) { copy(mixed = mixed.copy(predictions = it)) },
        choice("mixed.space", SpaceKey.entries, { it.mixed.keys.space }) { copy(mixed = mixed.copy(keys = mixed.keys.copy(space = it))) },
        choice("mixed.enter", EnterKey.entries, { it.mixed.keys.enter }) { copy(mixed = mixed.copy(keys = mixed.keys.copy(enter = it))) },
        choice("chinese.script", ChineseScript.entries, { it.chineseScript }) { copy(chineseScript = it) },
        flag("chinese.key_correction", { it.chineseKeyCorrection }) { copy(chineseKeyCorrection = it) },
        flag("chinese.quick_input", { it.quickInput }) { copy(quickInput = it) },
        text("chinese.quick_custom", { it.quickCustom }) { copy(quickCustom = it) },
        // Only a scheme known here: "none" and a newer version's read as full pinyin.
        Slot({ s, p -> s.copy(doublePinyin = DoublePinyin.entries.firstOrNull { it.key == p[doublePinyin] }) }) { p, old, new ->
            if (old.doublePinyin != new.doublePinyin) p[doublePinyin] = new.doublePinyin?.key ?: NONE
        },
        // What the person taught it (`learning.*`).
        choice("learning.speed", LearnSpeed.entries, { it.learning.speed }) { copy(learning = learning.copy(speed = it)) },
        number("learning.recent_percent", Settings.SHARE_RANGE, { it.learning.recentPercent }) { copy(learning = learning.copy(recentPercent = it)) },
        number("learning.lasting_days", Settings.LASTING_RANGE, { it.learning.lastingDays }) { copy(learning = learning.copy(lastingDays = it)) },
        // The keyboard's size and place (`layout.*`).
        choice("layout.split", SplitLayout.entries, { it.split }) { copy(split = it) },
        number("layout.thumb_zone_dp", Settings.THUMB_RANGE, { it.thumbZoneDp }) { copy(thumbZoneDp = it) },
        flag("layout.tabletop_lower_half", { it.tabletopLowerHalf }) { copy(tabletopLowerHalf = it) },
        choice("layout.one_handed", OneHanded.entries, { it.oneHanded }) { copy(oneHanded = it) },
        // The sideways height follows the upright one until the person sets it.
        Slot({ s, p ->
            val upright = p[height]?.takeIf { it in Settings.HEIGHT_RANGE } ?: s.heightPercent
            s.copy(heightPercent = upright, landscapeHeightPercent = p[landscapeHeight]?.takeIf { it in Settings.HEIGHT_RANGE } ?: upright)
        }) { p, old, new ->
            if (old.heightPercent != new.heightPercent) p[height] = new.heightPercent
            if (old.landscapeHeightPercent != new.landscapeHeightPercent) p[landscapeHeight] = new.landscapeHeightPercent
        },
        flag("layout.floating", { it.floating }) { copy(floating = it) },
        number("layout.float_width_dp", Settings.FLOAT_RANGE, { it.floatWidthDp }) { copy(floatWidthDp = it) },
        flag("layout.number_row", { it.keyStyle.numberRow }) { copy(keyStyle = keyStyle.copy(numberRow = it)) },
        number("layout.space_percent", KeyStyle.SPACE_RANGE, { it.keyStyle.spacePercent }) { copy(keyStyle = keyStyle.copy(spacePercent = it)) },
        text("layout.space_label", { it.keyStyle.spaceLabel }) { copy(keyStyle = keyStyle.copy(spaceLabel = it.take(KeyStyle.MAX_SPACE_LABEL))) },
        flag("layout.comma_key", { it.keyStyle.commaKey }) { copy(keyStyle = keyStyle.copy(commaKey = it)) },
        flag("layout.emoji_key", { it.keyStyle.emojiKey }) { copy(keyStyle = keyStyle.copy(emojiKey = it)) },
        flag("layout.period_key", { it.keyStyle.periodKey }) { copy(keyStyle = keyStyle.copy(periodKey = it)) },
        flag("layout.mirrored", { it.keyStyle.mirrored }) { copy(keyStyle = keyStyle.copy(mirrored = it)) },
        number("layout.bottom_pad_dp", KeyStyle.BOTTOM_RANGE, { it.keyStyle.bottomPadDp }) { copy(keyStyle = keyStyle.copy(bottomPadDp = it)) },
        number("layout.side_pad_dp", KeyStyle.SIDE_RANGE, { it.keyStyle.sidePadDp }) { copy(keyStyle = keyStyle.copy(sidePadDp = it)) },
        // The keys (`keys.*`, `theme.*`).
        number("keys.gap_dp", KeyStyle.GAP_RANGE, { it.keyStyle.gapDp }) { copy(keyStyle = keyStyle.copy(gapDp = it)) },
        number("keys.row_gap_dp", KeyStyle.ROW_GAP_RANGE, { it.keyStyle.rowGapDp }) { copy(keyStyle = keyStyle.copy(rowGapDp = it)) },
        number("keys.text_percent", KeyStyle.TEXT_RANGE, { it.keyStyle.textPercent }) { copy(keyStyle = keyStyle.copy(textPercent = it)) },
        choice("keys.text_weight", KeyWeight.entries, { it.keyStyle.weight }) { copy(keyStyle = keyStyle.copy(weight = it)) },
        number("keys.hint_percent", KeyStyle.HINT_RANGE, { it.keyStyle.hintPercent }) { copy(keyStyle = keyStyle.copy(hintPercent = it)) },
        flag("keys.balloon", { it.keyStyle.balloon }) { copy(keyStyle = keyStyle.copy(balloon = it)) },
        slot(stringPreferencesKey("keys.long_press_custom"), KeyStyle::parse, KeyStyle::format, { it.keyStyle.longPress }) {
            copy(keyStyle = keyStyle.copy(longPress = it))
        },
        flag("keys.long_press_symbols", { it.longPressSymbols }) { copy(longPressSymbols = it) },
        flag("keys.shift_separator", { it.shiftSeparator }) { copy(shiftSeparator = it) },
        flag("keys.backspace_restores_commit", { it.backspaceRestores }) { copy(backspaceRestores = it) },
        slot(keyHints, { it }, { it }, { it.keyHints }) { copy(keyHints = it) },
        flag("keys.preedit", { it.preedit }) { copy(preedit = it) },
        number("bar.text_percent", Settings.BAR_TEXT_RANGE, { it.barTextPercent }) { copy(barTextPercent = it) },
        // 旧版把明暗也写在主题名里。新键没有时沿用旧名字里的明暗。
        Slot({ s, p ->
            val (glass, shade) = p[theme]?.let(KeyboardTheme::resolve) ?: (s.theme to s.shade)
            s.copy(theme = glass, shade = p[themeShade]?.let(ThemeShade::of) ?: shade)
        }) { p, old, new ->
            if (old.theme != new.theme || old.shade != new.shade) {
                p[theme] = new.theme.key
                p[themeShade] = new.shade.key
            }
        },
        number("theme.key_radius_dp", Settings.RADIUS_RANGE, { it.keyRadiusDp }) { copy(keyRadiusDp = it) },
        // What a press feels and sounds like.
        flag("keys.haptics", { it.feel.haptics }) { copy(feel = feel.copy(haptics = it)) },
        choice("feel.strength", HapticStrength.entries, { it.feel.strength }) { copy(feel = feel.copy(strength = it)) },
        flag("keys.sound", { it.feel.sound }) { copy(feel = feel.copy(sound = it)) },
        number("feel.volume", Settings.VOLUME_RANGE, { it.feel.volume }) { copy(feel = feel.copy(volume = it)) },
        choice("feel.pitch", SoundPitch.entries, { it.feel.pitch }) { copy(feel = feel.copy(pitch = it)) },
        flag("feel.cursor", { it.feel.cursor }) { copy(feel = feel.copy(cursor = it)) },
        flag("feel.flick", { it.feel.flick }) { copy(feel = feel.copy(flick = it)) },
        flag("feel.voice_chime", { it.feel.voiceChime }) { copy(feel = feel.copy(voiceChime = it)) },
        // Gestures and held keys.
        slot(intPreferencesKey("gestures.long_press_ms"), { v -> v.takeIf { it == 0 || it in Settings.LONG_PRESS_RANGE } }, { it }, { it.gestures.longPressMs }) {
            copy(gestures = gestures.copy(longPressMs = it))
        },
        // Before a flick up had a choice of its own, hiding the corner hints turned it off.
        since(swipeUp, Shortcut.FLICKS, keyHints, Shortcut.HINT, { it.keyHints }, { it.gestures.swipeUp }) { copy(gestures = gestures.copy(swipeUp = it)) },
        choice("gestures.swipe_down", Shortcut.FLICKS, { it.gestures.swipeDown }) { copy(gestures = gestures.copy(swipeDown = it)) },
        number("gestures.swipe_percent", Settings.SWIPE_RANGE, { it.gestures.swipePercent }) { copy(gestures = gestures.copy(swipePercent = it)) },
        slot(spaceCursor, { it }, { it }, { it.gestures.spaceCursor }) { copy(gestures = gestures.copy(spaceCursor = it)) },
        number("gestures.cursor_speed", Settings.SPEED_RANGE, { it.gestures.cursorSpeed }) { copy(gestures = gestures.copy(cursorSpeed = it)) },
        flag("gestures.loupe", { it.gestures.loupe }) { copy(gestures = gestures.copy(loupe = it)) },
        // Likewise, holding the space bar followed the switch for sliding along it.
        since(spaceHold, Shortcut.SPACE, spaceCursor, Shortcut.CURSOR, { it.gestures.spaceCursor }, { it.gestures.spaceHold }) {
            copy(gestures = gestures.copy(spaceHold = it))
        },
        choice("gestures.emoji_hold", Shortcut.EMOJI, { it.gestures.emojiHold }) { copy(gestures = gestures.copy(emojiHold = it)) },
        choice("gestures.enter_hold", Shortcut.ENTER, { it.gestures.enterHold }) { copy(gestures = gestures.copy(enterHold = it)) },
        choice("gestures.delete_reach", DeleteReach.entries, { it.gestures.deleteReach }) { copy(gestures = gestures.copy(deleteReach = it)) },
        number("gestures.delete_speed", Settings.SPEED_RANGE, { it.gestures.deleteSpeed }) { copy(gestures = gestures.copy(deleteSpeed = it)) },
        flag("gestures.delete_swipe", { it.gestures.deleteSwipe }) { copy(gestures = gestures.copy(deleteSwipe = it)) },
        flag("gestures.double_space_period", { it.gestures.doubleSpacePeriod }) { copy(gestures = gestures.copy(doubleSpacePeriod = it)) },
        flag("gestures.smart_space", { it.gestures.smartSpace }) { copy(gestures = gestures.copy(smartSpace = it)) },
        flag("punctuation.half_width", { it.halfWidthMarks }) { copy(halfWidthMarks = it) },
        flag("punctuation.smart_quotes", { it.smartQuotes }) { copy(smartQuotes = it) },
        flag("punctuation.auto_pair", { it.autoPair }) { copy(autoPair = it) },
        // Voice, handwriting, clipboard, emoji.
        number("voice.silence_seconds", Settings.SILENCE_RANGE, { it.voice.silenceSeconds }) { copy(voice = voice.copy(silenceSeconds = it)) },
        number("voice.max_minutes", Settings.VOICE_MINUTES_RANGE, { it.voice.maxMinutes }) { copy(voice = voice.copy(maxMinutes = it)) },
        flag("voice.preload", { it.voice.preload }) { copy(voice = voice.copy(preload = it)) },
        number("handwriting.pause_ms", Settings.INK_PAUSE_RANGE, { it.inkPauseMs }) { copy(inkPauseMs = it) },
        flag("clipboard.history", { it.clipboard.history }) { copy(clipboard = clipboard.copy(history = it)) },
        number("clipboard.retention_days", Settings.RETENTION_RANGE, { it.clipboard.retentionDays }) { copy(clipboard = clipboard.copy(retentionDays = it)) },
        number("clipboard.max_items", Settings.CLIP_ITEMS_RANGE, { it.clipboard.maxItems }) { copy(clipboard = clipboard.copy(maxItems = it)) },
        flag("clipboard.quick_paste", { it.clipboard.quickPaste }) { copy(clipboard = clipboard.copy(quickPaste = it)) },
        number("clipboard.quick_paste_seconds", Settings.QUICK_PASTE_RANGE, { it.clipboard.quickPasteSeconds }) {
            copy(clipboard = clipboard.copy(quickPasteSeconds = it))
        },
        slot(
            stringPreferencesKey("clipboard.excluded_apps"),
            { raw -> raw.split(',').map { it.trim() }.filter { PACKAGE.matches(it) }.toSet() }, { it.sorted().joinToString(",") },
            { it.clipboard.excludedApps },
        ) { copy(clipboard = clipboard.copy(excludedApps = it)) },
        text("emoji.favorites", { it.emojiFavorites }) { copy(emojiFavorites = it) },
        text("emoji.combos", { it.emojiCombos }) { copy(emojiCombos = it) },
        text("emoji.mappings", { it.emojiMappings }) { copy(emojiMappings = it) },
        // Privacy, AI, the toolbar and this app.
        flag("privacy.incognito", { it.incognito }) { copy(incognito = it) },
        flag("privacy.learned_encrypted", { it.learnedEncrypted }) { copy(learnedEncrypted = it) },
        flag("ai.enabled", { it.ai.enabled }) { copy(ai = ai.copy(enabled = it)) },
        text("ai.remote.base_url", { it.ai.remote.baseUrl }) { copy(ai = ai.copy(remote = ai.remote.copy(baseUrl = it))) },
        text("ai.remote.model", { it.ai.remote.model }) { copy(ai = ai.copy(remote = ai.remote.copy(model = it))) },
        flag("ai.remote.writing", { it.ai.remote.writing }) { copy(ai = ai.copy(remote = ai.remote.copy(writing = it))) },
        flag("ai.remote.translate", { it.ai.remote.translate }) { copy(ai = ai.copy(remote = ai.remote.copy(translate = it))) },
        flag("ai.remote.voice", { it.ai.remote.voice }) { copy(ai = ai.copy(remote = ai.remote.copy(voice = it))) },
        flag("toolbar.inline_autofill", { it.inlineAutofill }) { copy(inlineAutofill = it) },
        choice("app.glass", GlassLook.entries, { it.glass }) { copy(glass = it) },
    ) + FuzzyRule.entries.map { rule ->
        flag("chinese.fuzzy.${rule.key}", { rule in it.chineseFuzzy }) { copy(chineseFuzzy = if (it) chineseFuzzy + rule else chineseFuzzy - rule) }
    } + JapaneseFuzzyRule.entries.map { rule ->
        flag("japanese.fuzzy.${rule.key}", { rule in it.japaneseFuzzy }) { copy(japaneseFuzzy = if (it) japaneseFuzzy + rule else japaneseFuzzy - rule) }
    }

    /**
     * Reads the settings from a Preferences file.
     * Returns: the stored values, with defaults for anything missing, unknown or out of range.
     * Notes: an empty file (a fresh install, no file yet) gives [Settings]'s defaults.
     */
    fun read(p: Preferences): Settings = slots.fold(Settings()) { s, slot -> slot.read(s, p) }.let { s ->
        s.copy(
            toolOrder = (p.names(toolOrder, Tool.configurable) + Tool.configurable).distinct(),
            // A tool this version adds after the list was saved keeps its default place.
            hiddenTools = if (p[hiddenTools] == null) s.hiddenTools else p.names(hiddenTools, Tool.configurable).toSet() +
                Tool.offBar.filter { it.key !in p.rawNames(toolOrder) },
        )
    }

    /**
     * Writes the settings that differ between [old] and [new] into [p].
     * Inputs: old is what [read] gives for the file as it is now.
     * Side effects: sets only the changed keys, stamps [version] (never lowering a newer one) and
     * [updated] (UTC milliseconds) when anything changed.
     * Notes: writing only changes keeps a newer version's values in settings this version reads as
     * defaults.
     */
    fun write(p: MutablePreferences, old: Settings, new: Settings, nowUtcMs: Long) {
        if (old == new) return
        slots.forEach { it.write(p, old, new) }
        // Both lists are written together, so a later read knows which tools were in the list.
        if (old.toolOrder != new.toolOrder || old.hiddenTools != new.hiddenTools) {
            p[toolOrder] = p.joinNames(toolOrder, new.toolOrder, Tool.configurable)
            p[hiddenTools] = p.joinNames(hiddenTools, new.toolOrder.filter { it in new.hiddenTools }, Tool.configurable)
        }
        p[version] = maxOf(p[version] ?: 0, VERSION)
        p[updated] = nowUtcMs
    }

    /** Names an enum value as stored: its lowercase constant name. */
    private val Enum<*>.key get() = name.lowercase()

    /** Reads a comma-separated list of [values]' names, skipping names this version does not know. */
    private fun <E : Enum<E>> Preferences.names(key: Preferences.Key<String>, values: List<E>): List<E> =
        rawNames(key).mapNotNull { raw -> values.firstOrNull { it.key == raw } }

    /** Reads a comma-separated list of names as stored. */
    private fun Preferences.rawNames(key: Preferences.Key<String>): List<String> = this[key].orEmpty().split(',').filter { it.isNotEmpty() }

    /**
     * Joins [items] for [key], keeping the names this version does not know (another version's
     * tools) after them, so they survive a change made here.
     */
    private fun <E : Enum<E>> MutablePreferences.joinNames(key: Preferences.Key<String>, items: List<E>, values: List<E>): String {
        val unknown = rawNames(key).filter { raw -> values.none { it.key == raw } }
        return (items.map { it.key } + unknown).joinToString(",")
    }

    /** An Android package name: dot-separated Java identifiers (anything else in the stored list is dropped). */
    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    /** The stored value of an optional choice that is off (`chinese.double_pinyin`: full pinyin). */
    private const val NONE = "none"
}
