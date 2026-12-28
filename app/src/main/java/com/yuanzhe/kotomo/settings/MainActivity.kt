/**
 * [INPUT]: 读取 SettingsStore 选定的玻璃与明暗、系统明暗和 TideGlass 色板。
 * [OUTPUT]: MainActivity 提供设置导航和搜索。KotomoTheme 按玻璃和明暗给出 Material 3 配色。
 * [POS]: 设置窗口独立选色，不修改输入法当前语言的调色板。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.view.ContextThemeWrapper
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.GlassPlates
import com.yuanzhe.kotomo.ime.LocalPlates
import com.yuanzhe.kotomo.ime.TideGlass
import com.yuanzhe.kotomo.ime.over
import com.yuanzhe.kotomo.ime.plates

/**
 * Hosts the settings app: four tabs on a floating glass bar, a search beside them, and the pages
 * each tab opens.
 *
 * Notes: settings come from the process's [SettingsStore], which the keyboard shares.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = SettingsStore.get(this)
        // A scheduled backup is not kept across reboots; schedule it again (PLAN §11.6).
        com.yuanzhe.kotomo.backup.AutoBackup.schedule(this)
        com.yuanzhe.kotomo.backup.Sync.schedule(this)
        // The keyboard's Dictionaries and Themes tools open their page (PLAN §10.10).
        val start = intent.getStringExtra(EXTRA_PAGE)?.let { name -> Page.entries.firstOrNull { it.name == name && it.parent == null } }
        setContent {
            // 读到存好的设置再画，打开时才不会先闪一下别的明暗。
            val settings = store.loaded.collectAsStateWithLifecycle().value ?: return@setContent
            CompositionLocalProvider(LocalGlassLook provides settings.glass) {
                KotomoTheme(settings.theme.tidal, settings.shade) { SettingsApp(store, start) }
            }
        }
    }

    companion object {
        /** The intent extra naming the page to open on (a [Page] name). */
        const val EXTRA_PAGE = "page"
        /** [EXTRA_PAGE] for the Dictionaries page. */
        const val PAGE_DICTIONARIES = "DICTIONARIES"
        /** [EXTRA_PAGE] for the Themes page. */
        const val PAGE_THEMES = "THEMES"
    }
}

/**
 * Lays out the settings app: the tab in front with the pages opened on it, the floating bar over
 * them, and the menus over both; from `settings_two_pane_min` on, the tab stays at the start and
 * its pages open beside it.
 * Inputs: [start] is the page to open on (the keyboard's tools), or null for the first tab.
 * Notes: each tab keeps its own pages; tapping the open tab goes back to its root, then to its
 * top. Back closes the search, then pages, then the app.
 */
@Composable
internal fun SettingsApp(store: SettingsStore, start: Page?) {
    val settings by store.flow.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(start?.tab ?: Tab.KEYBOARD) }
    val stacks = Tab.entries.associateWith { each ->
        rememberSaveable(each, saver = listSaver<SnapshotStateList<Page>, String>({ it.map(Page::name) }, { it.map(Page::valueOf).toMutableStateList() })) {
            mutableStateListOf<Page>().apply { if (start?.tab == each) add(start) }
        }
    }
    var search by rememberSaveable { mutableStateOf<String?>(null) }
    val wanted = remember { mutableStateOf<Int?>(null) }
    /** Counts taps on the open tab: its root scrolls to the top at each. */
    var tops by remember { mutableIntStateOf(0) }
    val shrink = remember { BarShrink() }
    val scene = rememberGlassScene()
    val menu = remember { MenuHost() }
    val stack = stacks.getValue(tab)
    fun openFrom(hit: Hit) {
        search = null
        tab = hit.page.tab
        stacks.getValue(tab).run { clear(); hit.page.parent?.let { add(it) }; add(hit.page) }
        wanted.value = hit.title.takeIf { it != hit.page.title }
    }
    BackHandler(enabled = search != null) { search = null }

    CompositionLocalProvider(LocalGlassLook provides settings.glass, LocalMenu provides menu, LocalWanted provides wanted) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= dimensionResource(R.dimen.settings_two_pane_min)
            val rootWidth = if (wide) dimensionResource(R.dimen.settings_nav_width) else maxWidth
            Box(Modifier.fillMaxSize().glassSource(scene).nestedScroll(shrink)) {
                AnimatedContent(
                    if (search != null) null else tab, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) }, label = "tab",
                ) { shown ->
                    if (shown == null) {
                        SearchPage(search.orEmpty(), settings, ::openFrom)
                    } else {
                        val pages = stacks.getValue(shown)
                        val open: (Page) -> Unit = { shrink.minimized = false; if (pages.lastOrNull() != it) pages.add(it) }
                        if (wide) {
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.width(rootWidth).fillMaxHeight()) { TabPage(shown, settings, store, tops) { pages.clear(); pages.add(it) } }
                                val first = shown.cards.firstNotNullOf { card -> card.options.firstNotNullOfOrNull { (it as? Link)?.page } }
                                PushStack(listOf(pages.firstOrNull() ?: first) + pages.drop(1), { pages.removeAt(pages.lastIndex) }, Modifier.weight(1f)) { page, depth ->
                                    PageView(page, settings, store, if (depth == 0) null else ({ pages.removeAt(pages.lastIndex) }), open)
                                }
                            }
                        } else {
                            PushStack(listOf<Page?>(null) + pages, { pages.removeAt(pages.lastIndex) }) { page, _ ->
                                if (page == null) TabPage(shown, settings, store, tops, open)
                                else PageView(page, settings, store, { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }, open)
                            }
                        }
                    }
                }
            }
            BottomBar(
                scene, tab, shrink.minimized, search,
                select = { next ->
                    shrink.minimized = false
                    if (next != tab) tab = next else if (stack.isNotEmpty()) stack.clear() else tops++
                },
                setSearch = { search = it },
                // 搜索时停在键盘正上方。在页面里打字时留在原处，让键盘盖住，不挡正在写的那一行。
                modifier = Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter).width(rootWidth)
                    .navigationBarsPadding().then(if (search != null) Modifier.imePadding() else Modifier).padding(horizontal = 16.dp).padding(bottom = 10.dp),
            )
            GlassMenu(menu, scene)
        }
    }
}

/** Draws a tab's own page: on the first one the keyboard's setup, then its options and links. */
@Composable
private fun TabPage(tab: Tab, settings: Settings, store: SettingsStore, tops: Int, open: (Page) -> Unit) {
    val scroll = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(tops) { if (tops > 0) scroll.animateScrollTo(0) }
    GlassPage(stringResource(tab.title), scroll, back = null) {
        if (tab == Tab.KEYBOARD) SetupCard()
        CompositionLocalProvider(LocalPageScroll provides scroll) { Cards(tab.cards, OptionScope(settings, store, open) {}) }
    }
}

/** Draws one page under its title: its example, its options or its own content, and the way back to the defaults. */
@Composable
internal fun PageView(page: Page, settings: Settings, store: SettingsStore, back: (() -> Unit)?, open: (Page) -> Unit) {
    // What a slider under the finger would give, for the example only; the store gets it when it is let go.
    var ahead by remember(settings) { mutableStateOf<Settings?>(null) }
    val scroll = rememberScrollState()
    val sample: (@Composable () -> Unit)? = when (page.sample) {
        Sample.NONE -> null
        Sample.KEYS -> ({ KeyboardPreview(ahead ?: settings, store) })
        Sample.BAR -> ({ BarPreview(ahead ?: settings, store) })
    }
    GlassPage(stringResource(page.title), scroll, back, pinned = sample) {
        CompositionLocalProvider(LocalPageScroll provides scroll) {
            Cards(page.cards, OptionScope(settings, store, open) { ahead = it })
            OwnContent(page, settings, store, open)
            // 主题页的颜色和图片不在选项里，这里恢复不了它们。
            if (page != Page.THEMES && page.cards.changed(settings)) {
                Section(null) { ActionRow(stringResource(R.string.reset_page)) { store.set { page.cards.reset(it) } } }
            }
        }
    }
}

/** Draws the pages that are more than options, by their own code. */
@Composable
private fun ColumnScope.OwnContent(page: Page, settings: Settings, store: SettingsStore, open: (Page) -> Unit) {
    when (page) {
        Page.THEMES -> ThemesPage(settings, store)
        Page.DICTIONARIES -> DictionariesPage()
        Page.LEARNED -> LearnedPage()
        Page.EMOJI -> EmojiPage(settings, store)
        Page.CLIPS -> ClipboardPage()
        Page.BACKUP -> BackupPage()
        Page.LANGUAGE -> LanguagePage()
        Page.DIAGNOSTICS -> DiagnosticsPage()
        Page.ABOUT -> AboutPage(open)
        Page.LICENSES -> LicensesPage()
        Page.SOURCES -> SourcesPage()
        Page.DESIGN -> DesignPage()
        else -> {}
    }
}

/** Draws what search found for [words], each with the page it is on; before anything is typed, every page as a capsule. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SearchPage(words: String, settings: Settings, open: (Hit) -> Unit) {
    val context = LocalContext.current
    val hits = remember(words, settings) { searchOptions(context, words, settings) }
    GlassPage(stringResource(R.string.search_title), rememberScrollState(), back = null) {
        when {
            words.isBlank() -> Section(stringResource(R.string.search_pages)) {
                Inset {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Page.entries.filter { it.parent == null }.forEach { page ->
                            val name = stringResource(page.title)
                            Pill(name, false, androidx.compose.ui.semantics.Role.Button) { open(Hit(page, page.title, name, "")) }
                        }
                    }
                }
            }
            hits.isEmpty() -> Text(
                stringResource(R.string.search_none, words.trim()), Modifier.fillMaxWidth().padding(top = 40.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            else -> Section(pluralStringResource(R.plurals.search_found, hits.size, hits.size), bare = plates().tidal) {
                if (plates().tidal) return@Section LinkGrid(hits.map { hit -> LinkTile(hit.page.icon, hit.page.hue, hit.name, placeOf(hit)) { open(hit) } })
                hits.forEachIndexed { i, hit ->
                    if (i > 0) RowDivider(start = true)
                    LinkRow(hit.name, placeOf(hit), lead = { IconTile(hit.page.icon, hit.page.hue) }) { open(hit) }
                }
            }
        }
    }
}

/** 搜到的选项在哪一页。 */
@Composable
private fun placeOf(hit: Hit): String = listOf(hit.page.tab.title, hit.page.title).filter { it != hit.title }.map { stringResource(it) }.joinToString(" › ")

/**
 * Draws the setup card: the two setup steps until the keyboard is enabled and selected, then only
 * the fields to try typing.
 * Notes: the setup state is re-read whenever the screen resumes, since it changes in system
 * settings and the input method picker.
 */
@Composable
private fun SetupCard() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        val imm = context.getSystemService(InputMethodManager::class.java)
        enabled = imm.enabledInputMethodList.any { it.packageName == context.packageName }
        selected = SystemSettings.Secure.getString(context.contentResolver, SystemSettings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("${context.packageName}/") == true
        onPauseOrDispose {}
    }
    if (!enabled || !selected) {
        Section(stringResource(R.string.setup_title)) {
            Step(R.string.setup_enable, enabled, R.string.setup_enable_action) { context.startActivity(Intent(SystemSettings.ACTION_INPUT_METHOD_SETTINGS)) }
            RowDivider()
            Step(R.string.setup_select, selected, R.string.setup_select_action) { context.showKeyboards() }
        }
    }
    Section(null) {
        Inset {
            var text by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            SoftField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.try_example)) })
            SoftField(
                password, { password = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.try_password_hint)) },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true,
            )
        }
    }
}

private fun Context.showKeyboards() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()

/** Draws one setup step: its text, then a check mark or the button that does it. */
@Composable
private fun Step(text: Int, done: Boolean, action: Int, onClick: () -> Unit) {
    BaseRow(stringResource(text), null) {
        if (done) Text(stringResource(R.string.setup_done), color = MaterialTheme.colorScheme.primary)
        else PillButton(onClick, tone = ButtonTone.FILLED) { Text(stringResource(action)) }
    }
}

/** 设置页的字号。字距一律为 0，中日文不会散开。 */
private val TYPE = Typography().run {
    fun TextStyle.at(size: Float, line: Float, weight: FontWeight = FontWeight.Normal) = copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)
    copy(
        headlineLarge = headlineLarge.at(34f, 41f, FontWeight.Bold), titleMedium = titleMedium.at(17f, 22f, FontWeight.SemiBold),
        bodyLarge = bodyLarge.at(16f, 21f), bodyMedium = bodyMedium.at(14.5f, 20f), bodySmall = bodySmall.at(12f, 16.5f),
        labelLarge = labelLarge.at(14f, 20f, FontWeight.Medium), labelMedium = labelMedium.at(12.5f, 17f, FontWeight.Medium),
    )
}

/**
 * Draws [content] light or dark as [shade] says: its resources, its colors and the icons on the
 * system bars. Following the system, nothing is replaced.
 * Notes: 换掉的只是配置，外层仍是同一个 Activity，文件选择和返回手势照常。
 */
@Composable
private fun Shaded(shade: ThemeShade, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val fixed = remember(shade, context, config) {
        if (shade == ThemeShade.SYSTEM) context to config
        else ContextThemeWrapper(context, R.style.Theme_Kotomo).apply { applyOverrideConfiguration(shade.over(Configuration())) } to shade.over(config)
    }
    CompositionLocalProvider(LocalContext provides fixed.first, LocalConfiguration provides fixed.second) {
        val dark = isSystemInDarkTheme()
        val view = LocalView.current
        val window = LocalActivity.current?.window
        LaunchedEffect(window, dark) {
            if (window != null) WindowCompat.getInsetsController(window, view).run {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        content()
    }
}

/**
 * Applies Kotomo's colors to Material 3, light or dark as [shade] says: the keyboard's accent
 * tokens and the settings surfaces.
 */
@Composable
internal fun KotomoTheme(tidal: Boolean = false, shade: ThemeShade = ThemeShade.SYSTEM, content: @Composable () -> Unit) = Shaded(shade) {
    val dark = isSystemInDarkTheme()
    val palette = remember(tidal, dark) { if (tidal) TideGlass.palette(dark) else emptyMap() }
    val accent = palette[R.color.kb_accent]?.let { Color(it) } ?: colorResource(R.color.kb_accent)
    val onAccent = palette[R.color.kb_on_accent]?.let { Color(it) } ?: colorResource(R.color.kb_on_accent)
    val container = palette[R.color.kb_accent_container]?.let { Color(it) } ?: colorResource(R.color.kb_accent_container)
    val onContainer = palette[R.color.kb_on_accent_container]?.let { Color(it) } ?: colorResource(R.color.kb_on_accent_container)
    val background = palette[R.color.kb_background]?.let { Color(it) } ?: colorResource(R.color.settings_background)
    val card = colorResource(R.color.settings_card)
    val badge = colorResource(R.color.settings_inset)
    val divider = colorResource(R.color.settings_divider)
    val ink = palette[R.color.kb_ink]?.let { Color(it) } ?: colorResource(R.color.kb_ink)
    val inkSecondary = palette[R.color.kb_ink_secondary]?.let { Color(it) } ?: colorResource(R.color.kb_ink_secondary)
    val scheme = if (dark) {
        darkColorScheme(
            primary = accent, onPrimary = onAccent, primaryContainer = container, onPrimaryContainer = onContainer,
            secondaryContainer = container, onSecondaryContainer = onContainer,
            background = background, onBackground = ink, surface = card, onSurface = ink,
            surfaceVariant = badge, onSurfaceVariant = inkSecondary, outlineVariant = divider,
        )
    } else {
        lightColorScheme(
            primary = accent, onPrimary = onAccent, primaryContainer = container, onPrimaryContainer = onContainer,
            secondaryContainer = container, onSecondaryContainer = onContainer,
            background = background, onBackground = ink, surface = card, onSurface = ink,
            surfaceVariant = badge, onSurfaceVariant = inkSecondary, outlineVariant = divider,
        )
    }
    // 设置页自己的画笔。不借键盘的一套，两边的明暗可以不同。
    val solid = LocalGlassLook.current != GlassLook.CLEAR
    val density = LocalDensity.current.density
    val plates = remember(tidal, dark, density, scheme.primary, solid) {
        GlassPlates(
            tidal, dark, density, ink.toArgb(), accent.toArgb(), onAccent.toArgb(),
            face = (if (tidal) (if (dark) 0xFF1B3A58 else 0xFFF8FFFF) else (if (dark) 0xFF3A3D49 else 0xFFFFFFFF)).toInt(),
            pressed = (if (dark) 0xFF4A5268 else 0xFFFFFFFF).toInt(), solid = solid, keep = true,
        )
    }
    CompositionLocalProvider(LocalPlates provides plates) {
        MaterialTheme(colorScheme = scheme, typography = TYPE) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
        }
    }
}
