/**
 * [INPUT]: 依赖 Rows 的行与网格、GlassControls 的控件，以及 SettingsStore 的读写。
 * [OUTPUT]: Option 的各种写法、Card 与 Cards，菜单行 MenuRow，以及全部选项的搜索 searchOptions。
 * [POS]: 选项只写成数据，画法集中在这里。OptionPages 列出每一页有哪些选项。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.plates
import kotlinx.coroutines.delay

/*
 * The options as data. A page is a list of cards, a card a list of options, and each option says
 * how to read and change [Settings], so one place draws them all, search can look through every
 * one, and a page can put its own back to the defaults.
 */

/** One option of a page, named [title] with an optional [note]; [shown] hides it where it means nothing. */
internal sealed class Option {
    abstract val title: Int
    open val note: Int? = null
    open val shown: (Settings) -> Boolean = { true }
    /** Returns [Settings] with this option as in [from]; an option not kept in the settings changes nothing. */
    open fun restore(s: Settings, from: Settings): Settings = s
}

/** An option on or off. */
internal class Toggle(
    @StringRes override val title: Int, @StringRes override val note: Int? = null, val get: (Settings) -> Boolean,
    override val shown: (Settings) -> Boolean = { true }, val set: Settings.(Boolean) -> Settings,
) : Option() {
    override fun restore(s: Settings, from: Settings) = s.set(get(from))
}

/** What a slider's number counts. */
internal enum class Measure(@StringRes val label: Int?) {
    PLAIN(null), PERCENT(R.string.value_percent), DP(R.string.value_dp), MS(R.string.value_ms), SECONDS(R.string.value_seconds),
    MINUTES(R.string.value_minutes), DAYS(R.string.value_days), PLACE(R.string.value_place), ITEMS(R.string.value_items),
}

/** A number in [range], in steps of [step]. */
internal class Slide(
    @StringRes override val title: Int, @StringRes override val note: Int? = null, val range: IntRange, val step: Int, val measure: Measure,
    val get: (Settings) -> Int, override val shown: (Settings) -> Boolean = { true }, val set: Settings.(Int) -> Settings,
) : Option() {
    override fun restore(s: Settings, from: Settings) = s.set(get(from))
}

/** One of [names], by index: side by side, or in a menu when [menu] (many or long names). */
internal class Pick(
    @StringRes override val title: Int, @StringRes override val note: Int? = null, val names: List<Int>, val menu: Boolean = false,
    val get: (Settings) -> Int, override val shown: (Settings) -> Boolean = { true }, val set: Settings.(Int) -> Settings,
) : Option() {
    override fun restore(s: Settings, from: Settings) = s.set(get(from))
}

/** One of [names], each explained by its [notes], as a list with a check mark. */
internal class PickList(
    @StringRes override val title: Int, val names: List<Int>, val notes: List<Int>, val get: (Settings) -> Int,
    override val shown: (Settings) -> Boolean = { true }, val set: Settings.(Int) -> Settings,
) : Option() {
    override fun restore(s: Settings, from: Settings) = s.set(get(from))
}

/** Any of [names], by index, as capsules that turn on and off; at least [atLeast] stay on. */
internal class Several(
    @StringRes override val title: Int, @StringRes override val note: Int? = null, val names: List<Int>, val atLeast: Int = 0,
    val get: (Settings) -> Set<Int>, override val shown: (Settings) -> Boolean = { true }, val set: Settings.(Set<Int>) -> Settings,
) : Option() {
    override fun restore(s: Settings, from: Settings) = s.set(get(from))
}

/** The person's own text, stored when the field loses focus. */
internal class Words(
    @StringRes override val title: Int, @StringRes override val note: Int? = null, @StringRes val example: Int, val lines: Int = 1,
    val get: (Settings) -> String, override val shown: (Settings) -> Boolean = { true }, val set: Settings.(String) -> Settings,
) : Option() {
    override fun restore(s: Settings, from: Settings) = s.set(get(from))
}

/** A row that opens [page], with the [value] in force. */
internal class Link(val page: Page, val value: @Composable (Settings) -> String? = { null }) : Option() {
    override val title get() = page.title
}

/** Something drawn by its own code, found by search under [title]. */
internal class Own(@StringRes override val title: Int, override val shown: (Settings) -> Boolean = { true }, val draw: @Composable (OptionScope) -> Unit) : Option()

/** A card of options under a [title]; [note] stands under the card. */
internal class Card(@StringRes val title: Int?, vararg val options: Option, @StringRes val note: Int? = null)

/** What the options of a page work on: the settings [shown], where to store them, and how to open a page. */
internal class OptionScope(val settings: Settings, val store: SettingsStore, val open: (Page) -> Unit, val live: (Settings?) -> Unit)

/** The option search asked to be shown (its title), until the page has scrolled to it. */
internal val LocalWanted = compositionLocalOf<MutableState<Int?>> { mutableStateOf(null) }

/** The scroll of the page being drawn. */
internal val LocalPageScroll = compositionLocalOf<ScrollState?> { null }

/** Whether any option of the cards differs from its default. */
internal fun List<Card>.changed(s: Settings): Boolean = any { card -> card.options.any { it.restore(s, DEFAULTS) != s } }

/** Returns [s] with every option of the cards back at its default. */
internal fun List<Card>.reset(s: Settings): Settings = fold(s) { all, card -> card.options.fold(all) { each, option -> option.restore(each, DEFAULTS) } }

private val DEFAULTS = Settings()

/**
 * Draws the cards of a page; a card none of whose options is shown is left out.
 * Notes: 先摆出首屏的几张，其余每帧补一张，页面推入时第一帧才不会卡住。回到滚动过的页面、
 * 或搜索要跳到某个选项时，全部一次摆好，位置才对得上。
 */
@Composable
internal fun Cards(cards: List<Card>, scope: OptionScope) {
    val wanted = LocalWanted.current
    val scroll = LocalPageScroll.current
    var laid by remember { mutableIntStateOf(if (wanted.value != null || scroll == null || scroll.value > 0) cards.size else FIRST_CARDS) }
    LaunchedEffect(cards.size) { while (laid < cards.size) withFrameNanos { laid++ } }
    cards.take(laid).forEach { card ->
        val options = card.options.filter { it.shown(scope.settings) }
        if (options.isEmpty()) return@forEach
        Column {
            // A list of choices and drawn pieces bring their own cards.
            if (options.all { it is Own }) {
                Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_section_gap))) { options.forEach { (it as Own).draw(scope) } }
            } else if (plates().tidal && options.size > 1 && options.all { it is Link }) {
                Section(card.title?.let { stringResource(it) }, bare = true) {
                    LinkGrid(options.map { (it as Link).page.entry(it.value(scope.settings)) { scope.open(it.page) } })
                }
            } else {
                Section(card.title?.let { stringResource(it) }) {
                    options.forEachIndexed { i, option ->
                        if (i > 0) RowDivider(start = option is Link && options[i - 1] is Link)
                        Box(Modifier.wanted(option.title)) { Draw(option, scope) }
                    }
                }
            }
            if (card.note != null) CardNote(stringResource(card.note))
        }
    }
}

/** 页面第一帧摆出几张卡片，正好盖住首屏的大半。 */
private const val FIRST_CARDS = 2

/** 这一页在入口网格里的样子。 */
@Composable
internal fun Page.entry(detail: String?, open: () -> Unit) = LinkTile(icon, hue, stringResource(title), detail, open)

/** Scrolls the page to this row and lights it up when search asked for the option named [title]. */
@Composable
private fun Modifier.wanted(title: Int): Modifier {
    var wanted by LocalWanted.current
    val scroll = LocalPageScroll.current
    val window = LocalWindowInfo.current.containerSize.height
    var y by remember { mutableStateOf(0f) }
    val light = remember { Animatable(0f) }
    val color = MaterialTheme.colorScheme.primary
    val tidal = plates().tidal
    LaunchedEffect(wanted) {
        if (wanted != title) return@LaunchedEffect
        // The page slides in first; its rows are then where they stay.
        delay(320)
        scroll?.animateScrollBy(y - window * 0.35f)
        light.animateTo(1f, tween(180))
        delay(500)
        light.animateTo(0f, tween(700))
        wanted = null
    }
    return this.onGloballyPositioned { y = it.positionInRoot().y }.drawBehind {
        if (light.value <= 0f) return@drawBehind
        val inset = 5.dp.toPx()
        drawRoundRect(color.copy(alpha = 0.18f * light.value), Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2), CornerRadius((if (tidal) 20 else 9).dp.toPx()))
    }
}

/** Draws one option by its kind. */
@Composable
private fun Draw(option: Option, scope: OptionScope) {
    val s = scope.settings
    val title = stringResource(option.title)
    val note = option.note?.let { stringResource(it) }
    when (option) {
        is Toggle -> ToggleRow(title, note, option.get(s)) { on -> scope.store.set { option.set(it, on) } }
        is Slide -> Inset(bottom = 5.dp) {
            SliderRow(
                title, option.get(s).coerceIn(option.range), option.range, option.step, label = { option.measure.text(it) }, note = note,
                live = { v -> scope.live(option.set(s, v)) },
            ) { v ->
                scope.store.set { option.set(it, v) }
                scope.live(null)
            }
        }
        is Pick -> if (option.menu) MenuRow(title, note, option.names.map { stringResource(it) }, option.get(s)) { i -> scope.store.set { option.set(it, i) } }
        else Inset {
            Heading(title, note)
            Choice(option.names.map { stringResource(it) }, option.get(s)) { i -> scope.store.set { option.set(it, i) } }
        }
        is PickList -> Column {
            option.names.forEachIndexed { i, name ->
                if (i > 0) RowDivider()
                CheckRow(stringResource(name), stringResource(option.notes[i]), option.get(s) == i) { scope.store.set { option.set(it, i) } }
            }
        }
        is Several -> Inset {
            Heading(title, note)
            val on = option.get(s)
            MultiChoice(option.names.map { stringResource(it) }, on) { i ->
                val next = if (i in on) on - i else on + i
                if (next.size >= option.atLeast) scope.store.set { option.set(it, next) }
            }
        }
        is Words -> Inset {
            Heading(title, note)
            val stored = option.get(s)
            var text by remember(stored) { mutableStateOf(stored) }
            SoftField(
                text, { text = it; scope.live(option.set(s, it)) },
                Modifier.fillMaxWidth().onFocusChanged {
                    if (!it.isFocused && text != stored) {
                        scope.store.set { now -> option.set(now, text) }
                        scope.live(null)
                    }
                },
                placeholder = { Text(stringResource(option.example)) }, singleLine = option.lines == 1, minLines = option.lines, maxLines = if (option.lines == 1) 1 else 6,
            )
        }
        is Link -> LinkRow(title, value = option.value(s), lead = { IconTile(option.page.icon, option.page.hue) }) { scope.open(option.page) }
        is Own -> option.draw(scope)
    }
}

/** Writes [value] with its unit. */
@Composable
private fun Measure.text(value: Int): String = if (label == null) value.toString() else stringResource(label, value)

/** Draws a row whose value opens a glass menu of [names]. 潮汐的值是一颗带色的水滴，菜单从它里面流出来。 */
@Composable
internal fun MenuRow(title: String, note: String?, names: List<String>, selected: Int, select: (Int) -> Unit) {
    val menu = LocalMenu.current
    var at by remember { mutableStateOf(Rect.Zero) }
    BaseRow(title, note, Modifier.pressRow { menu.open(at, names, selected, select) }) {
        MenuValue(names.getOrElse(selected) { "" }, Modifier.onGloballyPositioned { at = it.boundsInRoot() })
    }
}

/** One option search found: the page it is on, and its texts. */
internal class Hit(val page: Page, val title: Int, val name: String, val note: String)

/**
 * Looks for [words] among every option of every page: in its name first, then its note, then the
 * names of its choices and of its page. Every word must be found somewhere.
 */
internal fun searchOptions(context: Context, words: String, settings: Settings): List<Hit> {
    val parts = words.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return emptyList()
    val hits = mutableListOf<Pair<Int, Hit>>()
    Page.entries.forEach { page ->
        val pageName = context.getString(page.title)
        val options = page.cards.flatMap { card -> card.options.filter { it !is Link && it.shown(settings) } }
        fun offer(title: Int, note: Int?, others: List<Int>) {
            val name = context.getString(title)
            val about = note?.let { context.getString(it) }.orEmpty()
            val more = (others.map { context.getString(it) } + pageName).joinToString(" ")
            val rank = parts.maxOf { p ->
                when {
                    name.lowercase().startsWith(p) -> 0
                    p in name.lowercase() -> 1
                    p in about.lowercase() -> 2
                    p in more.lowercase() -> 3
                    else -> MISSED
                }
            }
            if (rank < MISSED) hits += rank to Hit(page, title, name, about)
        }
        if (page.parent == null || options.isEmpty()) offer(page.title, null, emptyList())
        options.forEach { option ->
            offer(
                option.title, option.note,
                when (option) {
                    is Pick -> option.names
                    is PickList -> option.names + option.notes
                    is Several -> option.names
                    else -> emptyList()
                },
            )
        }
    }
    return hits.sortedBy { it.first }.map { it.second }.distinctBy { it.page to it.title }
}

private const val MISSED = 9
