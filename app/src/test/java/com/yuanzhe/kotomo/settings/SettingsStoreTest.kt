/**
 * [INPUT]: 依赖本地偏好、默认配置和设置编解码。
 * [OUTPUT]: 验证开关、数据往返与历史配置兼容。
 * [POS]: 在主机测试旧偏好读取与显式 AI 授权。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuanzhe.kotomo.ime.FuzzyRule
import com.yuanzhe.kotomo.ime.JapaneseFuzzyRule
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Tool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Checks the settings store's format: defaults, round trip, unknown keys and a missing file. */
class SettingsStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val file get() = File(folder.root, "settings.preferences_pb")

    /**
     * Opens a DataStore over [file] and runs [block]; closes it so the file can be reopened.
     * Notes: uses the okio storage, whose replacing move also works on a Windows host (the Android
     * file storage renames, which Windows refuses over an existing file).
     */
    private fun <T> withData(block: suspend (DataStore<Preferences>, CoroutineScope) -> T): T = runBlocking {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.IO + job)
        try {
            val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer, producePath = { file.toOkioPath() })
            block(DataStoreFactory.create(storage, scope = scope), scope)
        } finally {
            job.cancelAndJoin()
        }
    }

    /** 导入不能替用户同意训练。恢复设置不改变此设备已有的授权。 */
    @Test fun personalTrainingIsLocalOnly() = withData { data, scope ->
        val store = SettingsStore(data, scope)
        val key = "mixed.personal_training"
        assertFalse(SettingsFormat.read(data.data.first()).mixed.personalTraining)
        assertTrue(store.importRaw("""{"format_version":1,"values":{"mixed.personal_training":{"type":"boolean","value":true}}}"""))
        assertFalse(SettingsFormat.read(data.data.first()).mixed.personalTraining)
        store.update { it.copy(mixed = it.mixed.copy(personalTraining = true)) }
        assertFalse(store.exportRaw().contains(key))
        assertTrue(store.importRaw("""{"format_version":1,"values":{}}"""))
        assertTrue(SettingsFormat.read(data.data.first()).mixed.personalTraining)
    }

    private val changed = Settings(
        mixed = Mixed(
            level = MixedLevel.AGGRESSIVE,
            cross = CrossLanguage(englishToKatakana = false, emoji = false),
            weightEmoji = 0,
            emojiEager = true,
            languageTags = false,
            contextOrder = false,
            keys = CompositionKeys(SpaceKey.NEXT, EnterKey.SHOWN),
        ),
        chineseScript = ChineseScript.TAIWAN,
        chineseFuzzy = setOf(FuzzyRule.Z_ZH, FuzzyRule.AN_ANG),
        japaneseFuzzy = setOf(JapaneseFuzzyRule.LONG_VOWEL, JapaneseFuzzyRule.CU),
        split = SplitLayout.NEVER,
        thumbZoneDp = 300,
        oneHanded = OneHanded.LEFT,
        heightPercent = 85,
        landscapeHeightPercent = 85,
        keyHints = false,
        feel = Feel(sound = false, volume = 40, flick = false),
        gestures = Gestures(spaceCursor = false, deleteSwipe = false, doubleSpacePeriod = false, smartSpace = false, swipeUp = Shortcut.UNDO),
        incognito = true,
        clipboard = ClipboardSettings(history = false, retentionDays = 30, quickPaste = false, excludedApps = setOf("com.example.bank", "org.example.notes")),
        ai = AiSettings(enabled = true),
    )

    @Test
    fun emptyFileReadsAsDefaults() {
        val s = SettingsFormat.read(emptyPreferences())
        assertEquals(Settings(), s)
        assertEquals(MixedLevel.BALANCED, s.mixed.level)
        assertTrue(s.mixed.languageTags)
        assertTrue(s.mixed.contextOrder)
        assertFalse(s.incognito)
        assertEquals(ClipboardSettings(history = true, retentionDays = 7, quickPaste = true), s.clipboard)
        // The behavior contract: AI is off until the person turns it on (PLAN §11).
        assertFalse(s.ai.enabled)
    }

    /** ADR-010: Mixed mode's space and Enter defaults; an unknown name reads as the default. */
    @Test
    fun compositionKeysDefaults() {
        assertEquals(CompositionKeys(SpaceKey.COMMIT_FIRST, EnterKey.FIRST), Settings().mixed.keys)
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf(
            stringPreferencesKey("mixed.space") to "separate",
            stringPreferencesKey("mixed.enter") to "sometimes",
        )
        assertEquals(CompositionKeys(SpaceKey.SEPARATE, EnterKey.FIRST), SettingsFormat.read(prefs).mixed.keys)
    }

    /**
     * What an older version decided with one switch keeps its meaning: hidden corner hints turned
     * the flick up off, and the space-bar switch the long press; the sideways height was the
     * upright one.
     */
    @Test
    fun olderSwitchesKeepTheirMeaning() {
        val old = androidx.datastore.preferences.core.mutablePreferencesOf(
            booleanPreferencesKey("keys.corner_hints") to false,
            booleanPreferencesKey("gestures.space_cursor") to false,
            intPreferencesKey("layout.height_percent") to 120,
        )
        val read = SettingsFormat.read(old)
        assertEquals(Shortcut.NONE, read.gestures.swipeUp)
        assertEquals(Shortcut.NONE, read.gestures.spaceHold)
        assertEquals(120, read.landscapeHeightPercent)
        // Turning the hints back on later does not bring the flick back by itself.
        val next = old.toMutablePreferences()
        SettingsFormat.write(next, read, read.copy(keyHints = true), 1L)
        assertEquals(Shortcut.NONE, SettingsFormat.read(next).gestures.swipeUp)
        assertTrue(SettingsFormat.read(next).keyHints)
    }

    /**
     * Holding the emoji key chooses the candidates' languages until the person picks something else.
     * A file that already names another action keeps it.
     */
    @Test
    fun emojiHoldChoosesTheLanguageByDefault() {
        val key = stringPreferencesKey("gestures.emoji_hold")
        assertEquals(Shortcut.LANGUAGE, SettingsFormat.read(emptyPreferences()).gestures.emojiHold)
        for (own in Shortcut.EMOJI) assertEquals(own, SettingsFormat.read(androidx.datastore.preferences.core.mutablePreferencesOf(key to own.name.lowercase())).gestures.emojiHold)
        assertTrue(Shortcut.LANGUAGE in Shortcut.EMOJI)
    }

    /**
     * The nine-key layout is gone: a file (or a backup) that had it on, on the toolbar and hidden,
     * reads as the 26 keys with the rest of its choices, and its old keys are left alone.
     */
    @Test
    fun nineKeyIsIgnored() {
        val nine = booleanPreferencesKey("mixed.nine_key")
        val order = stringPreferencesKey("toolbar.order")
        val old = androidx.datastore.preferences.core.mutablePreferencesOf(
            nine to true, booleanPreferencesKey("chinese.nine_key") to true, booleanPreferencesKey("japanese.flick") to true,
            order to "nine_key,voice,clipboard", stringPreferencesKey("toolbar.hidden") to "nine_key", intPreferencesKey("layout.height_percent") to 110,
        )
        val read = SettingsFormat.read(old)
        assertEquals(listOf(Tool.VOICE, Tool.CLIPBOARD), read.toolOrder.take(2))
        assertEquals(Tool.configurable.toSet(), read.toolOrder.toSet())
        assertEquals(110, read.heightPercent)
        val next = old.toMutablePreferences()
        SettingsFormat.write(next, read, read.copy(toolOrder = read.toolOrder.reversed()), 1L)
        assertEquals(true, next[nine])
        assertTrue(next[order]!!.endsWith(",nine_key"))
    }

    @Test
    fun noFileMigratesToCurrentVersionOnFirstWrite() {
        assertFalse(file.exists())
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            assertEquals(Settings(), store.current)
            assertEquals(Settings(), SettingsFormat.read(data.data.first()))
            store.update { it.copy(feel = it.feel.copy(haptics = false)) }
            val prefs = data.data.first()
            assertEquals(SettingsFormat.VERSION, prefs[SettingsFormat.version])
            assertEquals(false, store.flow.first { !it.feel.haptics }.feel.haptics)
        }
    }

    @Test
    fun changesSurviveReopening() {
        withData { data, scope -> SettingsStore(data, scope).update { changed } }
        val read = withData { data, _ -> SettingsFormat.read(data.data.first()) }
        assertEquals(changed, read)
    }

    @Test
    fun unknownKeysAndNewerValuesAreKept() {
        val future = stringPreferencesKey("future.setting")
        val split = stringPreferencesKey("layout.split")
        withData { data, _ ->
            data.edit {
                it[future] = "kept"
                it[split] = "sometimes"
                it[SettingsFormat.version] = SettingsFormat.VERSION + 1
            }
        }
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(heightPercent = 110) }
            val prefs = data.data.first()
            assertEquals("kept", prefs[future])
            assertEquals("sometimes", prefs[split])
            assertEquals(SettingsFormat.VERSION + 1, prefs[SettingsFormat.version])
            val s = SettingsFormat.read(prefs)
            assertEquals(SplitLayout.AUTO, s.split)
            assertEquals(110, s.heightPercent)
        }
    }

    @Test
    fun outOfRangeNumbersReadAsDefaults() {
        withData { data, _ ->
            data.edit {
                it[intPreferencesKey("layout.height_percent")] = 400
                it[intPreferencesKey("mixed.weight_emoji")] = -1
                it[intPreferencesKey("clipboard.retention_days")] = 0
            }
            val s = SettingsFormat.read(data.data.first())
            assertEquals(Settings().heightPercent, s.heightPercent)
            assertEquals(Settings().mixed.weightEmoji, s.mixed.weightEmoji)
            assertEquals(Settings().clipboard.retentionDays, s.clipboard.retentionDays)
        }
    }

    /** CLIP-25: the excluded apps are package names; anything else in the stored list is dropped. */
    @Test
    fun excludedAppsKeepOnlyPackageNames() {
        withData { data, _ ->
            data.edit { it[stringPreferencesKey("clipboard.excluded_apps")] = "com.example.bank, not a package,,org.x" }
            assertEquals(setOf("com.example.bank", "org.x"), SettingsFormat.read(data.data.first()).clipboard.excludedApps)
        }
    }

    /** Feedback B4: each Japanese fuzzy rule is its own switch, `japanese.fuzzy.<rule>`, all off by default. */
    @Test
    fun japaneseFuzzyRulesAreOneKeyEach() {
        assertEquals(emptySet<JapaneseFuzzyRule>(), Settings().japaneseFuzzy)
        assertEquals(0, JapaneseFuzzyRule.mask(emptySet()))
        // The bits are the contract's: every rule its own, together the engine's whole list.
        assertEquals(com.yuanzhe.kotomo.engine.Core.FUZZY_ALL, JapaneseFuzzyRule.mask(JapaneseFuzzyRule.entries.toSet()))
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(japaneseFuzzy = setOf(JapaneseFuzzyRule.VOICED)) }
            val prefs = data.data.first()
            assertEquals(true, prefs[booleanPreferencesKey("japanese.fuzzy.voiced")])
            // Negative: a rule that shares a kana is not turned on with it, and is not written.
            assertEquals(null, prefs[booleanPreferencesKey("japanese.fuzzy.semi_voiced")])
            assertEquals(setOf(JapaneseFuzzyRule.VOICED), SettingsFormat.read(prefs).japaneseFuzzy)
            store.update { it.copy(japaneseFuzzy = emptySet()) }
            assertEquals(false, data.data.first()[booleanPreferencesKey("japanese.fuzzy.voiced")])
            assertEquals(emptySet<JapaneseFuzzyRule>(), SettingsFormat.read(data.data.first()).japaneseFuzzy)
        }
    }

    /** T08: each fuzzy-pinyin rule is its own switch, `chinese.fuzzy.<rule>`, all off by default. */
    @Test
    fun fuzzyRulesAreOneKeyEach() {
        assertEquals(emptySet<FuzzyRule>(), Settings().chineseFuzzy)
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            store.update { it.copy(chineseFuzzy = setOf(FuzzyRule.N_L)) }
            val prefs = data.data.first()
            assertEquals(true, prefs[booleanPreferencesKey("chinese.fuzzy.n_l")])
            // Rules never turned on are not written.
            assertEquals(null, prefs[booleanPreferencesKey("chinese.fuzzy.l_r")])
            store.update { it.copy(chineseFuzzy = emptySet()) }
            assertEquals(false, data.data.first()[booleanPreferencesKey("chinese.fuzzy.n_l")])
            assertEquals(emptySet<FuzzyRule>(), SettingsFormat.read(data.data.first()).chineseFuzzy)
        }
    }

    /** The keyboard's fuzzy-pinyin deploy waits for [SettingsStore.loaded], which carries the stored values. */
    @Test
    fun loadedCarriesTheStoredValues() {
        withData { data, scope -> SettingsStore(data, scope).update { changed } }
        withData { data, scope ->
            val store = SettingsStore(data, scope)
            assertEquals(changed, store.loaded.first { it != null })
        }
    }

    @Test
    fun unchangedUpdateWritesNothing() {
        withData { data, scope ->
            SettingsStore(data, scope).update { it }
            assertEquals(emptyPreferences(), data.data.first())
        }
    }

    /** Mixed mode is the only one offered. */
    @Test
    fun onlyMixedIsOffered() {
        assertEquals(listOf(Mode.MIXED), Settings().modes)
        listOf(null, Mode.CHINESE, Mode.JAPANESE, Mode.PC).forEach { assertEquals(Mode.MIXED, Settings().usable(it)) }
    }

    /** T14-toolbar-1: the toolbar's order and hidden tools survive reopening; More is never in the list. */
    @Test
    fun toolbarOrderAndHiddenTools() {
        assertEquals(listOf(Tool.CLIPBOARD, Tool.AI, Tool.TRANSLATE, Tool.SETTINGS, Tool.VOICE), Settings().tools)
        val wanted = Settings(toolOrder = listOf(Tool.EDIT) + (Tool.configurable - Tool.EDIT), hiddenTools = setOf(Tool.AI, Tool.TRANSLATE))
        withData { data, scope -> SettingsStore(data, scope).update { wanted } }
        withData { data, _ ->
            val read = SettingsFormat.read(data.data.first())
            assertEquals(wanted.toolOrder, read.toolOrder)
            assertEquals(listOf(Tool.EDIT, Tool.CLIPBOARD, Tool.SETTINGS, Tool.EMOJI, Tool.LANGUAGE, Tool.DICTIONARIES, Tool.THEMES, Tool.FLOATING, Tool.UNDO, Tool.REDO, Tool.HANDWRITING, Tool.VOICE), read.tools)
            assertFalse(Tool.MORE in read.toolOrder)
        }
    }

    /**
     * T14-toolbar-2: a tool missing from a stored list (added by a later version) takes its default place:
     * under More when it starts there; an unknown tool name is kept.
     */
    @Test
    fun toolListsKeepUnknownNamesAndDefaultNewTools() {
        val order = stringPreferencesKey("toolbar.order")
        val hidden = stringPreferencesKey("toolbar.hidden")
        withData { data, _ -> data.edit { it[order] = "settings,hologram,clipboard,ai,translate"; it[hidden] = "ai" } }
        withData { data, scope ->
            val read = SettingsFormat.read(data.data.first())
            assertEquals(listOf(Tool.SETTINGS, Tool.CLIPBOARD, Tool.TRANSLATE, Tool.VOICE), read.tools)
            assertEquals(setOf(Tool.AI) + Tool.offBar, read.hiddenTools)
            SettingsStore(data, scope).update { it.copy(hiddenTools = it.hiddenTools - Tool.EDIT) }
            assertEquals("settings,clipboard,ai,translate,edit,emoji,language,dictionaries,themes,floating,undo,redo,handwriting,voice,hologram", data.data.first()[order])
            assertEquals("ai,emoji,language,dictionaries,themes,floating,undo,redo,handwriting", data.data.first()[hidden])
        }
    }

    /** T14-keys-3 (PLAN §10.9): the key style and floating survive reopening; out-of-range numbers read as defaults. */
    @Test
    fun keyStyleAndFloatingRoundTrip() {
        val wanted = Settings(keyStyle = KeyStyle(gapDp = 3, textPercent = 120, numberRow = true, spacePercent = 80, mirrored = true, longPress = mapOf('a' to "@á")), floating = true)
        withData { data, scope -> SettingsStore(data, scope).update { wanted } }
        withData { data, _ -> assertEquals(wanted, SettingsFormat.read(data.data.first())) }
        withData { data, _ -> data.edit { it[intPreferencesKey("keys.gap_dp")] = 99; it[stringPreferencesKey("keys.long_press_custom")] = "nonsense" } }
        withData { data, _ ->
            val read = SettingsFormat.read(data.data.first()).keyStyle
            assertEquals(KeyStyle().gapDp, read.gapDp)
            assertEquals(emptyMap<Char, String>(), read.longPress)
        }
    }
}
