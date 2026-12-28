/**
 * [INPUT]: 依赖 Options 的选项写法、Settings 的字段与范围，以及各页自己的内容。
 * [OUTPUT]: Page 列出每个设置页，Tab.cards 与 Page.cards 给出标签页和子页上的选项。
 * [POS]: 设置页的目录。加一个选项只改这里，画法在 Options 和 Rows。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Candidates
import com.yuanzhe.kotomo.ime.DoublePinyin
import com.yuanzhe.kotomo.ime.FuzzyRule
import com.yuanzhe.kotomo.ime.JapaneseFuzzyRule
import com.yuanzhe.kotomo.ime.KeyboardMemory
import com.yuanzhe.kotomo.ime.OneHandedMemory
import com.yuanzhe.kotomo.ime.Posture
import com.yuanzhe.kotomo.ime.QuickInput
import com.yuanzhe.kotomo.ime.hue
import com.yuanzhe.kotomo.ime.plates

/** Which example a page keeps in view while its options change. */
internal enum class Sample { NONE, KEYS, BAR }

private const val BLUE = 0xFF1E86FF
private const val INDIGO = 0xFF6462E8
private const val TEAL = 0xFF22B2BE
private const val GREEN = 0xFF35C360
private const val ORANGE = 0xFFFF9A1F
private const val PINK = 0xFFFF4F73
private const val VIOLET = 0xFFAE5BE0
private const val SKY = 0xFF37B0EA
private const val GRAY = 0xFF8D919C

/**
 * Names every settings page: its title, icon and icon colour, the tab it belongs to, the page it
 * opens from when that is not the tab itself ([parent]), and what it keeps in view ([sample]).
 */
internal enum class Page(
    @StringRes val title: Int, @DrawableRes val icon: Int, hue: Long, val tab: Tab, val parent: Page? = null, val sample: Sample = Sample.NONE,
) {
    THEMES(R.string.page_themes, R.drawable.ic_set_theme, PINK, Tab.KEYBOARD),
    SIZE(R.string.page_size, R.drawable.ic_set_size, BLUE, Tab.KEYBOARD, sample = Sample.KEYS),
    KEYS(R.string.page_key_look, R.drawable.ic_set_keys, INDIGO, Tab.KEYBOARD, sample = Sample.KEYS),
    ROWS(R.string.page_rows, R.drawable.ic_set_rows, SKY, Tab.KEYBOARD, sample = Sample.KEYS),
    FEEL(R.string.page_feel, R.drawable.ic_set_feel, ORANGE, Tab.KEYBOARD, sample = Sample.KEYS),
    GESTURES(R.string.page_gestures, R.drawable.ic_set_gestures, TEAL, Tab.KEYBOARD, sample = Sample.KEYS),
    TOOLBAR(R.string.page_toolbar, R.drawable.ic_set_toolbar, GRAY, Tab.KEYBOARD),

    BAR(R.string.page_bar, R.drawable.ic_set_bar, BLUE, Tab.TYPING, sample = Sample.BAR),
    LANGUAGES(R.string.page_languages, R.drawable.ic_set_languages, INDIGO, Tab.TYPING),
    CHINESE(R.string.page_pinyin, R.drawable.ic_set_fuzzy, PINK, Tab.TYPING),
    JAPANESE(R.string.page_japanese, R.drawable.ic_set_language, ORANGE, Tab.TYPING),
    COMMIT(R.string.page_commit, R.drawable.ic_set_commit, TEAL, Tab.TYPING),
    QUICK(R.string.page_quick, R.drawable.ic_set_quick, GREEN, Tab.TYPING),
    LEARNING(R.string.page_learning, R.drawable.ic_set_learning, VIOLET, Tab.TYPING),

    VOICE(R.string.page_voice, R.drawable.ic_set_voice, ORANGE, Tab.SMART),
    AI(R.string.page_online_ai, R.drawable.ic_set_cloud, SKY, Tab.SMART),
    INK(R.string.page_ink, R.drawable.ic_set_ink, GREEN, Tab.SMART),

    DICTIONARIES(R.string.page_dictionaries, R.drawable.ic_set_dictionary, BLUE, Tab.MORE),
    LEARNED(R.string.page_learned, R.drawable.ic_set_words, VIOLET, Tab.MORE),
    EMOJI(R.string.page_emoji, R.drawable.ic_set_emoji, ORANGE, Tab.MORE),
    CLIPBOARD(R.string.page_clipboard_options, R.drawable.ic_set_clipboard, TEAL, Tab.MORE),
    BACKUP(R.string.page_backup, R.drawable.ic_set_sync, GREEN, Tab.MORE),
    PRIVACY(R.string.page_privacy, R.drawable.ic_set_privacy, INDIGO, Tab.MORE),
    LANGUAGE(R.string.page_language, R.drawable.ic_set_language, SKY, Tab.MORE),
    DIAGNOSTICS(R.string.diag_title, R.drawable.ic_set_stats, GRAY, Tab.MORE),
    ABOUT(R.string.page_about, R.drawable.ic_set_about, GRAY, Tab.MORE),

    CLIPS(R.string.page_clipboard, R.drawable.ic_set_clipboard, TEAL, Tab.MORE, CLIPBOARD),
    LICENSES(R.string.page_licenses, R.drawable.ic_set_about, GRAY, Tab.MORE, ABOUT),
    SOURCES(R.string.page_sources, R.drawable.ic_set_about, GRAY, Tab.MORE, ABOUT),
    DESIGN(R.string.page_design, R.drawable.ic_set_about, GRAY, Tab.MORE, ABOUT);

    val hue = Color(hue)

    /** The page's options; empty for pages drawn by their own code. */
    val cards: List<Card> get() = pages[this].orEmpty()
}

/** Changes the parts of the settings the options below set. */
private fun Settings.style(change: KeyStyle.() -> KeyStyle) = copy(keyStyle = keyStyle.change())
private fun Settings.feel(change: Feel.() -> Feel) = copy(feel = feel.change())
private fun Settings.gesture(change: Gestures.() -> Gestures) = copy(gestures = gestures.change())
private fun Settings.mixed(change: Mixed.() -> Mixed) = copy(mixed = mixed.change())
private fun Settings.cross(change: CrossLanguage.() -> CrossLanguage) = mixed { copy(cross = cross.change()) }
private fun Settings.clip(change: ClipboardSettings.() -> ClipboardSettings) = copy(clipboard = clipboard.change())

/** The name of each thing a gesture or a held key can do. */
@get:StringRes
internal val Shortcut.label get() = when (this) {
    Shortcut.NONE -> R.string.do_none
    Shortcut.CAPITAL -> R.string.do_capital
    Shortcut.HINT -> R.string.do_hint
    Shortcut.CURSOR -> R.string.do_cursor
    Shortcut.UNDO -> R.string.tool_undo
    Shortcut.REDO -> R.string.tool_redo
    Shortcut.COPY -> R.string.do_copy
    Shortcut.PASTE -> R.string.do_paste
    Shortcut.SELECT_ALL -> R.string.do_select_all
    Shortcut.LINE_START -> R.string.do_line_start
    Shortcut.LINE_END -> R.string.do_line_end
    Shortcut.NEWLINE -> R.string.do_newline
    Shortcut.HIDE -> R.string.do_hide
    Shortcut.VOICE -> R.string.tool_voice
    Shortcut.CLIPBOARD -> R.string.tool_clipboard
    Shortcut.HANDWRITING -> R.string.tool_handwriting
    Shortcut.TRANSLATE -> R.string.tool_translate
    Shortcut.AI -> R.string.tool_ai
    Shortcut.KEYBOARDS -> R.string.do_keyboards
    Shortcut.LANGUAGE -> R.string.do_language
}

/** A choice among [values] of what a gesture does. */
private fun does(title: Int, note: Int?, values: List<Shortcut>, get: (Gestures) -> Shortcut, set: Gestures.(Shortcut) -> Gestures) =
    Pick(title, note, values.map { it.label }, menu = true, get = { values.indexOf(get(it.gestures)) }) { i -> gesture { set(values[i]) } }

private val languageNames = listOf(R.string.translate_lang_chinese, R.string.ai_lang_japanese, R.string.ai_lang_english)
private val doubleNames = listOf(R.string.double_full, R.string.double_microsoft, R.string.double_sogou, R.string.double_xiaohe, R.string.double_ziranma)
private val doubles = listOf<DoublePinyin?>(null) + DoublePinyin.entries

// Options that stand both on a tab and on the page they belong to.
private val shade = Pick(R.string.theme_shade, names = ThemeShade.entries.map { it.label }, get = { it.shade.ordinal }) { copy(shade = ThemeShade.entries[it]) }
private val height = Slide(R.string.opt_height, range = Settings.HEIGHT_RANGE, step = 5, measure = Measure.PERCENT, get = { it.heightPercent }) {
    // The sideways height goes along until it is set to something else.
    copy(heightPercent = it, landscapeHeightPercent = if (landscapeHeightPercent == heightPercent) it else landscapeHeightPercent)
}
private val haptics = Toggle(R.string.opt_haptics, get = { it.feel.haptics }) { feel { copy(haptics = it) } }
private val sound = Toggle(R.string.opt_sound, get = { it.feel.sound }) { feel { copy(sound = it) } }
private val numberRow = Toggle(R.string.opt_number_row, get = { it.keyStyle.numberRow }) { style { copy(numberRow = it) } }
private val languages = Several(
    R.string.opt_languages, R.string.opt_languages_note, languageNames, atLeast = 1,
    get = { s -> s.mixed.languages.map { it.ordinal }.toSet() },
) { on -> mixed { copy(languages = on.map { PrimaryLanguage.entries[it] }.toSet()) } }
private val primary = Pick(R.string.opt_primary, R.string.opt_primary_note, languageNames, get = { it.mixed.primary.ordinal }) { i ->
    mixed { copy(primary = PrimaryLanguage.entries[i]) }
}
private val script = Pick(R.string.opt_script, names = ChineseScript.entries.map { it.label }, menu = true, get = { it.chineseScript.ordinal }) { i ->
    copy(chineseScript = ChineseScript.entries[i])
}
private val predict = Toggle(R.string.opt_predict, R.string.opt_predict_note, { it.mixed.predict }) { mixed { copy(predict = it) } }
private val hotWords = Toggle(R.string.opt_hot_words, R.string.opt_hot_words_note, { it.mixed.hotWords }) { mixed { copy(hotWords = it) } }
private val online = Toggle(R.string.opt_ai, R.string.opt_ai_note, { it.ai.enabled }) { copy(ai = ai.copy(enabled = it)) }
private val incognito = Toggle(R.string.opt_incognito, R.string.opt_incognito_note, { it.incognito }) { copy(incognito = it) }

/** What each tab shows under its title: what is changed most, then its pages. */
internal val Tab.cards: List<Card> get() = tabs.getValue(this)

private val tabs: Map<Tab, List<Card>> by lazy {
    mapOf(
        Tab.KEYBOARD to listOf(
            Card(null, shade, haptics, sound, numberRow),
            Card(
                null,
                Link(Page.THEMES) { glassName(it.theme) },
                Link(Page.SIZE) { s -> if (s.floating) stringResource(R.string.opt_float) else null },
                Link(Page.KEYS),
                Link(Page.ROWS),
                Link(Page.FEEL),
                Link(Page.GESTURES) { stringResource(it.gestures.swipeUp.label) },
                Link(Page.TOOLBAR) { it.tools.size.toString() },
            ),
        ),
        Tab.TYPING to listOf(
            Card(null, languages, primary, script, predict),
            Card(
                null,
                Link(Page.BAR) { stringResource(R.string.value_percent, it.barTextPercent) },
                Link(Page.LANGUAGES) { stringResource(it.mixed.level.label) },
                Link(Page.CHINESE) { stringResource(doubleNames[doubles.indexOf(it.doublePinyin)]) },
                Link(Page.JAPANESE),
                Link(Page.COMMIT),
                Link(Page.QUICK),
                Link(Page.LEARNING) { stringResource(it.learning.speed.label) },
            ),
        ),
        Tab.SMART to listOf(
            Card(null, hotWords, online),
            Card(null, Link(Page.VOICE), Link(Page.AI) { it.ai.remote.model.ifEmpty { null } }, Link(Page.INK)),
        ),
        Tab.MORE to listOf(
            Card(null, incognito),
            Card(null, Link(Page.DICTIONARIES), Link(Page.LEARNED), Link(Page.EMOJI), Link(Page.CLIPBOARD)),
            Card(null, Link(Page.BACKUP), Link(Page.PRIVACY)),
            Card(
                null,
                Link(Page.LANGUAGE),
                Pick(R.string.opt_glass, null, listOf(R.string.glass_clear, R.string.glass_frosted), get = { it.glass.ordinal }) { copy(glass = GlassLook.entries[it]) },
            ),
            Card(null, Link(Page.DIAGNOSTICS), Link(Page.ABOUT)),
        ),
    )
}

/** The name of each learning speed. */
@get:StringRes
private val LearnSpeed.label get() = when (this) {
    LearnSpeed.CAREFUL -> R.string.learn_careful
    LearnSpeed.NORMAL -> R.string.learn_normal
    LearnSpeed.FAST -> R.string.learn_fast
}

private val pages: Map<Page, List<Card>> by lazy {
    mapOf(
        Page.THEMES to listOf(Card(null, shade)),
        Page.SIZE to listOf(
            Card(
                R.string.card_height, height,
                Slide(R.string.opt_height_sideways, R.string.opt_height_sideways_note, Settings.HEIGHT_RANGE, 5, Measure.PERCENT, { it.landscapeHeightPercent }) {
                    copy(landscapeHeightPercent = it)
                },
            ),
            Card(
                R.string.card_margins,
                Slide(R.string.opt_bottom, R.string.opt_bottom_note, KeyStyle.BOTTOM_RANGE, 2, Measure.DP, { it.keyStyle.bottomPadDp }) { style { copy(bottomPadDp = it) } },
                Slide(R.string.opt_side, null, KeyStyle.SIDE_RANGE, 2, Measure.DP, { it.keyStyle.sidePadDp }) { style { copy(sidePadDp = it) } },
            ),
            Card(R.string.one_handed_title, Own(R.string.one_handed_title) { OneHandedCard(it.settings) }),
            Card(
                R.string.card_float,
                Toggle(R.string.opt_float, R.string.opt_float_note, { it.floating }) { copy(floating = it) },
                Slide(R.string.opt_float_width, null, Settings.FLOAT_RANGE, 10, Measure.DP, { it.floatWidthDp }, { it.floating }) { copy(floatWidthDp = it) },
            ),
            Card(
                R.string.card_large,
                Pick(R.string.opt_split, null, listOf(R.string.split_auto, R.string.split_always, R.string.split_never), get = { it.split.ordinal }) {
                    copy(split = SplitLayout.entries[it])
                },
                Slide(R.string.opt_thumb, null, Settings.THUMB_RANGE, 4, Measure.DP, { it.thumbZoneDp }, { it.split != SplitLayout.NEVER }) { copy(thumbZoneDp = it) },
                Toggle(R.string.opt_tabletop, R.string.opt_tabletop_note, { it.tabletopLowerHalf }) { copy(tabletopLowerHalf = it) },
            ),
        ),
        Page.KEYS to listOf(
            Card(
                R.string.card_gaps,
                Slide(R.string.opt_gap, null, KeyStyle.GAP_RANGE, 1, Measure.DP, { it.keyStyle.gapDp }) { style { copy(gapDp = it) } },
                Slide(R.string.opt_row_gap, null, KeyStyle.ROW_GAP_RANGE, 1, Measure.DP, { it.keyStyle.rowGapDp }) { style { copy(rowGapDp = it) } },
                note = R.string.card_gaps_note,
            ),
            Card(
                R.string.card_letters,
                Slide(R.string.opt_text, null, KeyStyle.TEXT_RANGE, 5, Measure.PERCENT, { it.keyStyle.textPercent }) { style { copy(textPercent = it) } },
                Pick(R.string.opt_weight, null, listOf(R.string.weight_light, R.string.weight_regular, R.string.weight_bold), get = { it.keyStyle.weight.ordinal }) {
                    style { copy(weight = KeyWeight.entries[it]) }
                },
            ),
            Card(
                R.string.card_hints,
                Toggle(R.string.opt_hints, R.string.opt_hints_note, { it.keyHints }) { copy(keyHints = it) },
                Slide(R.string.opt_hint_size, null, KeyStyle.HINT_RANGE, 5, Measure.PERCENT, { it.keyStyle.hintPercent }, { it.keyHints }) { style { copy(hintPercent = it) } },
            ),
            Card(null, Toggle(R.string.opt_balloon, R.string.opt_balloon_note, { it.keyStyle.balloon }) { style { copy(balloon = it) } }),
        ),
        Page.ROWS to listOf(
            Card(null, numberRow, Toggle(R.string.opt_mirrored, R.string.opt_mirrored_note, { it.keyStyle.mirrored }) { style { copy(mirrored = it) } }),
            Card(
                R.string.card_bottom_row,
                Toggle(R.string.opt_comma_key, null, { it.keyStyle.commaKey }) { style { copy(commaKey = it) } },
                Toggle(R.string.opt_emoji_key, null, { it.keyStyle.emojiKey }) { style { copy(emojiKey = it) } },
                Toggle(R.string.opt_period_key, null, { it.keyStyle.periodKey }) { style { copy(periodKey = it) } },
                note = R.string.card_bottom_row_note,
            ),
            Card(
                R.string.card_space,
                Slide(R.string.opt_space_width, null, KeyStyle.SPACE_RANGE, 5, Measure.PERCENT, { it.keyStyle.spacePercent }) { style { copy(spacePercent = it) } },
                Words(R.string.opt_space_label, null, R.string.space_mixed, get = { it.keyStyle.spaceLabel }) { style { copy(spaceLabel = it.trim().take(KeyStyle.MAX_SPACE_LABEL)) } },
            ),
        ),
        Page.FEEL to listOf(
            Card(
                R.string.card_haptics, haptics,
                Pick(
                    R.string.opt_strength, null, listOf(R.string.strength_system, R.string.strength_light, R.string.strength_medium, R.string.strength_strong),
                    get = { it.feel.strength.ordinal }, shown = { it.feel.haptics },
                ) { feel { copy(strength = HapticStrength.entries[it]) } },
                Toggle(R.string.opt_flick_tick, R.string.opt_flick_tick_note, { it.feel.flick }, { it.feel.haptics }) { feel { copy(flick = it) } },
                Toggle(R.string.opt_cursor_tick, null, { it.feel.cursor }, { it.feel.haptics || it.feel.sound }) { feel { copy(cursor = it) } },
            ),
            Card(
                R.string.card_sound, sound,
                Slide(R.string.opt_volume, null, Settings.VOLUME_RANGE, 5, Measure.PERCENT, { it.feel.volume }, { it.feel.sound }) { feel { copy(volume = it) } },
                Pick(
                    R.string.opt_pitch, null, listOf(R.string.pitch_low, R.string.pitch_normal, R.string.pitch_high),
                    get = { it.feel.pitch.ordinal }, shown = { it.feel.sound },
                ) { feel { copy(pitch = SoundPitch.entries[it]) } },
                note = R.string.card_sound_note,
            ),
        ),
        Page.GESTURES to listOf(
            Card(
                R.string.card_flicks,
                does(R.string.opt_swipe_up, null, Shortcut.FLICKS, { it.swipeUp }) { copy(swipeUp = it) },
                does(R.string.opt_swipe_down, null, Shortcut.FLICKS, { it.swipeDown }) { copy(swipeDown = it) },
                Slide(
                    R.string.opt_swipe_distance, R.string.opt_swipe_distance_note, Settings.SWIPE_RANGE, 5, Measure.PERCENT, { it.gestures.swipePercent },
                    { it.gestures.swipeUp != Shortcut.NONE || it.gestures.swipeDown != Shortcut.NONE },
                ) { gesture { copy(swipePercent = it) } },
            ),
            Card(
                R.string.card_hold,
                Toggle(R.string.opt_hold_system, null, { it.gestures.longPressMs == 0 }) { gesture { copy(longPressMs = if (it) 0 else longPressMs.takeIf { ms -> ms != 0 } ?: HOLD_MS) } },
                Slide(R.string.opt_hold_time, null, Settings.LONG_PRESS_RANGE, 25, Measure.MS, { it.gestures.longPressMs }, { it.gestures.longPressMs != 0 }) {
                    gesture { copy(longPressMs = it) }
                },
                Toggle(R.string.opt_hold_symbols, R.string.opt_hold_symbols_note, { it.longPressSymbols }) { copy(longPressSymbols = it) },
                Words(
                    R.string.opt_hold_own, R.string.opt_hold_own_note, R.string.opt_hold_own_example, lines = 2, get = { KeyStyle.format(it.keyStyle.longPress) },
                    shown = { it.longPressSymbols },
                ) { style { copy(longPress = KeyStyle.parse(it)) } },
                does(R.string.opt_emoji_hold, null, Shortcut.EMOJI, { it.emojiHold }) { copy(emojiHold = it) },
                does(R.string.opt_enter_hold, null, Shortcut.ENTER, { it.enterHold }) { copy(enterHold = it) },
            ),
            Card(
                R.string.card_space,
                does(R.string.opt_space_hold, null, Shortcut.SPACE, { it.spaceHold }) { copy(spaceHold = it) },
                Toggle(R.string.opt_space_slide, R.string.opt_space_slide_note, { it.gestures.spaceCursor }) { gesture { copy(spaceCursor = it) } },
                Slide(R.string.opt_cursor_speed, null, Settings.SPEED_RANGE, 10, Measure.PERCENT, { it.gestures.cursorSpeed }, ::movesCursor) { gesture { copy(cursorSpeed = it) } },
                Toggle(R.string.opt_loupe, R.string.opt_loupe_note, { it.gestures.loupe }, ::movesCursor) { gesture { copy(loupe = it) } },
            ),
            Card(
                R.string.card_delete,
                Toggle(R.string.opt_delete_slide, R.string.opt_delete_slide_note, { it.gestures.deleteSwipe }) { gesture { copy(deleteSwipe = it) } },
                Pick(R.string.opt_delete_reach, R.string.opt_delete_reach_note, listOf(R.string.reach_letter, R.string.reach_word, R.string.reach_line), get = { it.gestures.deleteReach.ordinal }) {
                    gesture { copy(deleteReach = DeleteReach.entries[it]) }
                },
                Slide(R.string.opt_delete_speed, null, Settings.SPEED_RANGE, 10, Measure.PERCENT, { it.gestures.deleteSpeed }) { gesture { copy(deleteSpeed = it) } },
            ),
        ),
        Page.TOOLBAR to listOf(
            Card(R.string.card_tools, Own(R.string.card_tools) { ToolbarCard(it.settings, it.store) }, note = R.string.card_tools_note),
            Card(
                null,
                Toggle(
                    R.string.opt_autofill, R.string.opt_autofill_note, { it.inlineAutofill },
                    { android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R },
                ) { copy(inlineAutofill = it) },
            ),
        ),
        Page.BAR to listOf(
            Card(
                R.string.card_candidates,
                Slide(R.string.opt_bar_text, null, Settings.BAR_TEXT_RANGE, 5, Measure.PERCENT, { it.barTextPercent }) { copy(barTextPercent = it) },
                Toggle(R.string.opt_context_order, R.string.opt_context_order_note, { it.mixed.contextOrder }) { mixed { copy(contextOrder = it) } },
                Toggle(R.string.personal_training, R.string.personal_training_note,
                    { it.mixed.personalTraining }, { it.mixed.contextOrder }) { mixed { copy(personalTraining = it) } },
                Own(R.string.personal_status_title, { it.mixed.personalTraining && it.mixed.contextOrder }) { PersonalTrainingStatus() },
                Toggle(R.string.opt_preedit, R.string.opt_preedit_note, { it.preedit }) { copy(preedit = it) },
                Toggle(R.string.opt_tags, R.string.opt_tags_note, { it.mixed.languageTags }) { mixed { copy(languageTags = it) } },
                Toggle(R.string.opt_readings, R.string.opt_readings_note, { it.mixed.cross.readings }) { cross { copy(readings = it) } },
            ),
            Card(
                R.string.card_next, predict,
                Slide(R.string.opt_predictions, null, Settings.PREDICTION_RANGE, 1, Measure.ITEMS, { it.mixed.predictions }, { it.mixed.predict }) { mixed { copy(predictions = it) } },
            ),
            Card(
                R.string.card_emoji,
                Toggle(R.string.opt_emoji, null, { it.mixed.cross.emoji }) { cross { copy(emoji = it) } },
                Slide(R.string.opt_emoji_place, R.string.opt_emoji_place_note, EMOJI_PLACES, 1, Measure.PLACE, { emojiPlace(it.mixed.weightEmoji) }, { it.mixed.cross.emoji }) {
                    mixed { copy(weightEmoji = emojiWeight(it)) }
                },
                Toggle(R.string.opt_emoji_eager, R.string.opt_emoji_eager_note, { it.mixed.emojiEager }, { it.mixed.cross.emoji }) { mixed { copy(emojiEager = it) } },
            ),
        ),
        Page.LANGUAGES to listOf(
            Card(null, languages, primary),
            Card(
                R.string.card_guess,
                Slide(R.string.opt_context, R.string.opt_context_note, Settings.SHARE_RANGE, 5, Measure.PERCENT, { it.mixed.contextPercent }) { mixed { copy(contextPercent = it) } },
                Slide(R.string.opt_habit, R.string.opt_habit_note, Settings.PERCENT_RANGE, 5, Measure.PERCENT, { it.mixed.habitPercent }) { mixed { copy(habitPercent = it) } },
                Toggle(R.string.opt_url_english, R.string.opt_url_english_note, { it.urlEnglish }) { copy(urlEnglish = it) },
            ),
            Card(
                R.string.card_cross,
                Pick(R.string.opt_level, R.string.opt_level_note, MixedLevel.entries.map { it.label }, get = { it.mixed.level.ordinal }) { mixed { copy(level = MixedLevel.entries[it]) } },
                Toggle(R.string.opt_pinyin_kanji, R.string.opt_pinyin_kanji_note, { it.mixed.cross.pinyinToKanji }) { cross { copy(pinyinToKanji = it) } },
                Toggle(R.string.opt_english_kanji, R.string.opt_english_kanji_note, { it.mixed.cross.englishToKanji }) { cross { copy(englishToKanji = it) } },
                Toggle(R.string.opt_english_katakana, R.string.opt_english_katakana_note, { it.mixed.cross.englishToKatakana }) { cross { copy(englishToKatakana = it) } },
                Toggle(R.string.opt_sentence, R.string.opt_sentence_note, { it.mixed.cross.wholeSentence }) { cross { copy(wholeSentence = it) } },
            ),
        ),
        Page.CHINESE to listOf(
            Card(
                null, script,
                Pick(R.string.opt_double, null, doubleNames, menu = true, get = { doubles.indexOf(it.doublePinyin) }) { copy(doublePinyin = doubles[it]) },
                Toggle(R.string.opt_abbreviation, R.string.opt_abbreviation_note, { it.mixed.abbreviation }) { mixed { copy(abbreviation = it) } },
                Toggle(R.string.opt_correction, R.string.opt_correction_note, { it.chineseKeyCorrection }) { copy(chineseKeyCorrection = it) },
            ),
            Card(
                R.string.card_fuzzy,
                Several(R.string.opt_fuzzy_initials, null, FUZZY_INITIALS.map { it.labels.first }, get = { s -> FUZZY_INITIALS.fuzzyOn(s) }) { fuzzy(FUZZY_INITIALS, it) },
                Several(R.string.opt_fuzzy_finals, null, FUZZY_FINALS.map { it.labels.first }, get = { s -> FUZZY_FINALS.fuzzyOn(s) }) { fuzzy(FUZZY_FINALS, it) },
                note = R.string.card_fuzzy_note,
            ),
        ),
        Page.JAPANESE to listOf(
            Card(
                R.string.card_fuzzy,
                *JapaneseFuzzyRule.entries.map { rule ->
                    val (title, note) = rule.labels
                    Toggle(title, note, { rule in it.japaneseFuzzy }) { copy(japaneseFuzzy = if (it) japaneseFuzzy + rule else japaneseFuzzy - rule) }
                }.toTypedArray(),
                note = R.string.card_japanese_note,
            ),
        ),
        Page.COMMIT to listOf(
            Card(
                R.string.card_space_key,
                PickList(
                    R.string.card_space_key, listOf(R.string.space_commit, R.string.space_next, R.string.space_separate),
                    listOf(R.string.space_commit_desc, R.string.space_next_desc, R.string.space_separate_desc), { SPACES.indexOf(it.mixed.keys.space) },
                ) { mixed { copy(keys = keys.copy(space = SPACES[it])) } },
            ),
            Card(
                R.string.card_enter_key,
                PickList(
                    R.string.card_enter_key, listOf(R.string.enter_first, R.string.enter_shown), listOf(R.string.enter_first_desc, R.string.enter_shown_desc),
                    { ENTERS.indexOf(it.mixed.keys.enter) },
                ) { mixed { copy(keys = keys.copy(enter = ENTERS[it])) } },
            ),
            Card(
                R.string.card_editing,
                Toggle(R.string.opt_double_space, R.string.opt_double_space_note, { it.gestures.doubleSpacePeriod }) { gesture { copy(doubleSpacePeriod = it) } },
                Toggle(R.string.opt_smart_space, R.string.opt_smart_space_note, { it.gestures.smartSpace }) { gesture { copy(smartSpace = it) } },
                Toggle(R.string.opt_restore, R.string.opt_restore_note, { it.backspaceRestores }) { copy(backspaceRestores = it) },
                Toggle(R.string.opt_shift_separator, R.string.opt_shift_separator_note, { it.shiftSeparator }) { copy(shiftSeparator = it) },
            ),
            Card(
                R.string.card_marks,
                Toggle(R.string.opt_half_width, R.string.opt_half_width_note, { it.halfWidthMarks }) { copy(halfWidthMarks = it) },
                Toggle(R.string.opt_pair, R.string.opt_pair_note, { it.autoPair }) { copy(autoPair = it) },
                Toggle(R.string.opt_quotes, R.string.opt_quotes_note, { it.smartQuotes }) { copy(smartQuotes = it) },
            ),
        ),
        Page.QUICK to listOf(
            Card(
                null,
                Toggle(R.string.opt_quick, R.string.opt_quick_note, { it.quickInput }) { copy(quickInput = it) },
                Words(R.string.opt_quick_own, R.string.opt_quick_own_note, R.string.opt_quick_own_example, lines = 4, get = { it.quickCustom }, shown = { it.quickInput }) {
                    copy(quickCustom = QuickInput.formatCustom(QuickInput.parseCustom(it)))
                },
            ),
        ),
        Page.LEARNING to listOf(
            Card(
                null,
                Pick(R.string.opt_learn_speed, R.string.opt_learn_speed_note, LearnSpeed.entries.map { it.label }, get = { it.learning.speed.ordinal }) {
                    copy(learning = learning.copy(speed = LearnSpeed.entries[it]))
                },
                Slide(R.string.opt_recent, R.string.opt_recent_note, Settings.SHARE_RANGE, 5, Measure.PERCENT, { it.learning.recentPercent }) { copy(learning = learning.copy(recentPercent = it)) },
                Slide(R.string.opt_lasting, R.string.opt_lasting_note, Settings.LASTING_RANGE, 1, Measure.DAYS, { it.learning.lastingDays }) { copy(learning = learning.copy(lastingDays = it)) },
            ),
            Card(null, Link(Page.LEARNED)),
        ),
        Page.VOICE to listOf(
            Card(
                null,
                Slide(R.string.opt_silence, R.string.opt_silence_note, Settings.SILENCE_RANGE, 1, Measure.SECONDS, { it.voice.silenceSeconds }) { copy(voice = voice.copy(silenceSeconds = it)) },
                Slide(R.string.opt_voice_minutes, null, Settings.VOICE_MINUTES_RANGE, 1, Measure.MINUTES, { it.voice.maxMinutes }) { copy(voice = voice.copy(maxMinutes = it)) },
                Toggle(R.string.opt_chime, null, { it.feel.voiceChime }) { feel { copy(voiceChime = it) } },
            ),
            Card(null, Toggle(R.string.opt_preload, R.string.opt_preload_note, { it.voice.preload }) { copy(voice = voice.copy(preload = it)) }),
        ),
        Page.AI to listOf(
            Card(null, online),
            Card(null, Own(R.string.remote_section) { RemoteAiSection(it.settings, it.store) }),
            Card(null, Own(R.string.opt_ai_notes) { AiNotes() }),
            Card(null, Own(R.string.translate_models, { it.ai.enabled }) { TranslationModels() }),
        ),
        Page.INK to listOf(
            Card(null, Slide(R.string.opt_ink_pause, R.string.opt_ink_pause_note, Settings.INK_PAUSE_RANGE, 100, Measure.MS, { it.inkPauseMs }) { copy(inkPauseMs = it) }),
            Card(null, Own(R.string.hw_models) { HandwritingModels() }),
        ),
        Page.CLIPBOARD to listOf(
            Card(
                R.string.card_clip_history,
                Toggle(R.string.opt_clip_history, R.string.opt_clip_history_note, { it.clipboard.history }) { clip { copy(history = it) } },
                Slide(R.string.opt_clip_days, null, Settings.RETENTION_RANGE, 1, Measure.DAYS, { it.clipboard.retentionDays }, { it.clipboard.history }) { clip { copy(retentionDays = it) } },
                Slide(R.string.opt_clip_items, null, Settings.CLIP_ITEMS_RANGE, 20, Measure.ITEMS, { it.clipboard.maxItems }, { it.clipboard.history }) { clip { copy(maxItems = it) } },
                Link(Page.CLIPS),
            ),
            Card(
                R.string.card_quick_paste,
                Toggle(R.string.opt_quick_paste, R.string.opt_quick_paste_note, { it.clipboard.quickPaste }) { clip { copy(quickPaste = it) } },
                Slide(R.string.opt_quick_paste_time, null, Settings.QUICK_PASTE_RANGE, 10, Measure.SECONDS, { it.clipboard.quickPasteSeconds }, { it.clipboard.quickPaste }) {
                    clip { copy(quickPasteSeconds = it) }
                },
            ),
            Card(null, Own(R.string.clip_apps_section) { AppsSection(it.settings, it.store) }),
            Card(null, Own(R.string.opt_clip_clear) { ClearClips() }),
        ),
        Page.PRIVACY to listOf(
            Card(null, incognito),
            Card(null, Own(R.string.learned_encrypt_title) { EncryptCard(it.settings, it.store) }),
            Card(null, Own(R.string.opt_apps) { PinnedApps() }),
            Card(null, Own(R.string.learning_clear_title) { ClearLearning() }),
            Card(null, Own(R.string.opt_privacy_notes) { PrivacyNotes() }),
        ),
    )
}

/** The long-press time the slider starts from when it no longer follows the phone. */
private const val HOLD_MS = 400

/** Whether anything moves the cursor from the space bar. */
private fun movesCursor(s: Settings) = s.gestures.spaceCursor || s.gestures.spaceHold == Shortcut.CURSOR

/** The places the first emoji can be given among the candidates; the last one means after every word. */
private val EMOJI_PLACES = 3..8

/** The place the engine gives the best emoji at [weight], and the weight for a place (one place per 20). */
internal fun emojiPlace(weight: Int): Int = (Candidates.emojiPosition(weight) + 1).coerceIn(EMOJI_PLACES)
internal fun emojiWeight(place: Int): Int = (90 - (place - EMOJI_PLACES.first) * 20).coerceAtLeast(0)

private val SPACES = listOf(SpaceKey.COMMIT_FIRST, SpaceKey.NEXT, SpaceKey.SEPARATE)
private val ENTERS = listOf(EnterKey.FIRST, EnterKey.SHOWN)

private val FUZZY_INITIALS = FuzzyRule.entries.filter { it.ordinal <= FuzzyRule.L_R.ordinal }
private val FUZZY_FINALS = FuzzyRule.entries - FUZZY_INITIALS.toSet()

private fun List<FuzzyRule>.fuzzyOn(s: Settings) = indices.filter { this[it] in s.chineseFuzzy }.toSet()

/** Turns on exactly the rules at [on] among [rules], leaving the others as they are. */
private fun Settings.fuzzy(rules: List<FuzzyRule>, on: Set<Int>) = copy(chineseFuzzy = chineseFuzzy - rules.toSet() + on.map { rules[it] })

/**
 * Draws one-handed mode's side and width. They are kept per screen and orientation (PLAN §8.10),
 * outside the settings: this changes the one the page is shown on.
 */
@Composable
private fun OneHandedCard(settings: Settings) {
    val config = LocalConfiguration.current
    val context = LocalContext.current
    val memory = remember { KeyboardMemory.get(context) }
    val remembered by memory.flow.collectAsState()
    val screen = Posture.screenKey(config.smallestScreenWidthDp, config.orientation == Configuration.ORIENTATION_LANDSCAPE)
    val hand = remembered.oneHandedOn(screen, settings.oneHanded)
    fun change(change: (OneHandedMemory) -> OneHandedMemory) = memory.update { it.withOneHanded(screen, settings.oneHanded, change) }
    Section(stringResource(R.string.one_handed_title)) {
        Inset {
            Note(stringResource(R.string.one_handed_note))
            Choice(listOf(R.string.one_handed_off, R.string.one_handed_left, R.string.one_handed_right).map { stringResource(it) }, hand.side.ordinal) { i ->
                change { it.copy(side = OneHanded.entries[i]) }
            }
        }
        if (hand.side != OneHanded.OFF) {
            RowDivider()
            Inset(bottom = 5.dp) {
                SliderRow(
                    stringResource(R.string.one_handed_width), hand.widthPercent, OneHandedMemory.WIDTH_RANGE, 2, label = { stringResource(R.string.value_percent, it) },
                ) { v -> change { it.copy(widthPercent = v) } }
            }
        }
    }
}

/** Draws the toolbar's tools in the person's order: drag to reorder, switch off to keep a tool under More. */
@Composable
private fun ToolbarCard(settings: Settings, store: SettingsStore) {
    Section(stringResource(R.string.card_tools), bare = plates().tidal) {
        OrderList(
            settings.toolOrder, name = { stringResource(it.label) }, icon = { it.icon }, hue = { Color(it.hue) }, shown = { it !in settings.hiddenTools },
            move = { tool, to -> store.set { s -> s.copy(toolOrder = s.toolOrder.toMutableList().also { it.remove(tool); it.add(to.coerceIn(0, it.size), tool) }) } },
            show = { tool, on -> store.set { s -> s.copy(hiddenTools = if (on) s.hiddenTools - tool else s.hiddenTools + tool) } },
        )
    }
}
