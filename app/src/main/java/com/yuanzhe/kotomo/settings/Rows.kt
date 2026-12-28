/**
 * [INPUT]: 依赖 plates() 的画笔、GlassControls 的控件与按压，以及行自己报告的位置。
 * [OUTPUT]: Section 画一张卡片，RowDivider 分行，BaseRow 及各种行摆放内容。LinkGrid 排入口，OrderList 排序。
 * [POS]: 每个设置页都由这里的卡片和行拼成。经典是一块带发丝线的整板，潮汐是一行一颗、互相粘连的水滴。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.graphics.withTranslation
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.FusedShape
import com.yuanzhe.kotomo.ime.GlassPlates
import com.yuanzhe.kotomo.ime.Joins
import com.yuanzhe.kotomo.ime.glassCell
import com.yuanzhe.kotomo.ime.panelGap
import com.yuanzhe.kotomo.ime.plates
import kotlin.math.roundToInt

/** 潮汐水滴的圆角，和上下两颗之间的粘连距离。 */
private val DROP_ROUND = 25.dp
private val DROP_NECK = 22.dp
/** 经典整板的圆角。 */
private val PLATE_ROUND = 14.dp

/** 内容到卡片边的距离。水滴两端是圆的，留得多一些。 */
internal val cardPad: Dp
    @Composable get() = dimensionResource(if (plates().tidal) R.dimen.settings_card_pad_tide else R.dimen.settings_card_pad)

/* ==================== 卡片 ==================== */

/** 卡片里的一个位置：断口的上沿，或一行的中线。[press] 是那一行按下的程度。 */
internal class Spot(val press: Press? = null) {
    var y by mutableFloatStateOf(Float.NaN)
}

/** 潮汐卡片的断口和按压。行自己报告位置，卡片在绘制时据此分成一颗颗水滴。 */
@Stable
internal class CardState {
    private var place: LayoutCoordinates? = null
    internal val cuts = mutableStateListOf<Spot>()
    internal val rows = mutableStateListOf<Spot>()
    private val shapes = ArrayList<FusedShape>()

    internal fun placed(at: LayoutCoordinates) { place = at }

    /** [child] 的上沿在卡片里的高度。 */
    internal fun topOf(child: LayoutCoordinates): Float = place?.takeIf { it.isAttached && child.isAttached }?.localPositionOf(child, Offset.Zero)?.y ?: Float.NaN

    /** 按断口画出每一颗水滴。按下的一颗压扁变清，水颈仍连着上下两颗。 */
    internal fun draw(canvas: android.graphics.Canvas, plates: GlassPlates, w: Float, h: Float, gap: Float, round: Float, neck: Float) {
        val ends = cuts.map { it.y }.filter { !it.isNaN() }.sorted() + h
        var top = 0f
        ends.forEachIndexed { i, end ->
            val tall = end - top
            if (i > shapes.lastIndex) shapes += FusedShape(1.7f * plates.unit)
            if (tall > 1f) canvas.withTranslation(0f, top) {
                val depth = rows.maxOfOrNull { if (it.y in top..end) it.press?.depth ?: 0f else 0f } ?: 0f
                plates.cell(this, shapes[i], w, tall, Joins(up = i > 0, down = i < ends.lastIndex), gap, round, neck, depth)
            }
            top = end + gap
        }
    }
}

/** 正在画的卡片。为空时行自己画按下的样子。 */
internal val LocalCard = compositionLocalOf<CardState?> { null }

/**
 * Draws a page section: its title above a card of glass.
 * 经典是一块整板。潮汐在每个 [RowDivider] 处断开，每段是一颗水滴。
 * Inputs: [bare] 不画底，留给自己画水滴的内容（入口网格和排序列表）。
 * Notes: rows (switches, choices) span the card; anything else goes in an [Inset].
 */
@Composable
internal fun Section(title: String?, modifier: Modifier = Modifier, bare: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val plates = plates()
    val gap = panelGap
    val card = remember(plates) { CardState() }
    Column(modifier.fillMaxWidth()) {
        if (title != null) CardTitle(title)
        CompositionLocalProvider(LocalCard provides card.takeIf { !bare }) {
            Column(
                Modifier.fillMaxWidth().onPlaced(card::placed).drawBehind {
                    when {
                        bare || size.height < 1f -> Unit
                        plates.tidal -> card.draw(native, plates, size.width, size.height, gap.roundToPx().toFloat(), DROP_ROUND.toPx(), DROP_NECK.toPx())
                        else -> plates.slab(native, 0f, 0f, size.width, size.height, PLATE_ROUND.toPx())
                    }
                },
                content = content,
            )
        }
    }
}

/** 卡片上面的标题。经典贴边加粗，潮汐缩进变淡。 */
@Composable
private fun CardTitle(title: String) {
    val tidal = plates().tidal
    Text(
        title, Modifier.padding(start = if (tidal) 18.dp else 4.dp, end = 8.dp, bottom = 8.dp), fontSize = if (tidal) 13.sp else 13.5.sp,
        fontWeight = if (tidal) FontWeight.Medium else FontWeight.SemiBold,
        color = if (tidal) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

/** 卡片下面的说明。 */
@Composable
internal fun CardNote(text: String) = Text(
    text, Modifier.padding(start = if (plates().tidal) 18.dp else 4.dp, end = 12.dp, top = 8.dp), fontSize = 12.5.sp, lineHeight = 17.sp,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Pads non-row content of a [Section] to the card's inner edges. [bottom] 给滑杆这类自带余量的控件减小下边距。 */
@Composable
internal fun Inset(bottom: Dp = dimensionResource(R.dimen.settings_row_pad), content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = cardPad).padding(top = dimensionResource(R.dimen.settings_row_pad), bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_card_gap)),
        content = content,
    )
}

/** 分开两行。经典画一条从文字开始的发丝线（[start] 时让过图标），潮汐把水滴在这里断开。 */
@Composable
internal fun RowDivider(start: Boolean = false) {
    val plates = plates()
    val card = LocalCard.current
    if (!plates.tidal) {
        val from = cardPad + if (start) 41.dp else 0.dp
        return Spacer(Modifier.fillMaxWidth().height(0.7.dp).drawBehind { plates.rule(native, from.toPx(), 0f, size.width - from.toPx(), 0f) })
    }
    val spot = remember { Spot() }
    if (card != null) DisposableEffect(card) {
        card.cuts += spot
        onDispose { card.cuts -= spot }
    }
    Spacer(Modifier.fillMaxWidth().height(panelGap).onGloballyPositioned { if (card != null) spot.y = card.topOf(it) })
}

/** 让整行可点。潮汐由卡片把这一颗水滴压扁，经典在行里压出一块浅色小板。 */
@Composable
internal fun Modifier.pressRow(role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val plates = plates()
    val card = LocalCard.current
    val press = rememberPress()
    val tap = clickable(press.source, null, role = role, onClick = onClick)
    if (!plates.tidal) return tap.drawBehind {
        val d = press.depth.coerceIn(0f, 1f)
        val u = plates.unit
        if (d > 0f) plates.mark(native, 5 * u, 4 * u, size.width - 10 * u, size.height - 8 * u, bar = false, opacity = d)
    }
    val shape = rememberShape()
    if (card == null) return tap.drawBehind {
        val d = press.depth.coerceIn(0f, 1f)
        if (d > 0f) plates.squash(native, shape, size.width / 2, size.height / 2, size.width * .9f, size.height - 6 * plates.unit, if (plates.moving) d else 0f, d)
    }
    val spot = remember(press) { Spot(press) }
    DisposableEffect(card, spot) {
        card.rows += spot
        onDispose { card.rows -= spot }
    }
    return onGloballyPositioned { spot.y = card.topOf(it) + it.size.height / 2f }.then(tap)
}

/* ==================== 行 ==================== */

/** 行首的图标：经典是彩色小方块，潮汐是彩色水珠。 */
@Composable
internal fun IconTile(@DrawableRes icon: Int?, hue: Color, modifier: Modifier = Modifier) {
    val plates = plates()
    Box(
        modifier.size(if (plates.tidal) 33.dp else 29.dp).drawBehind { plates.parts.badge(native, size.width, size.height, hue.toArgb()) },
        contentAlignment = Alignment.Center,
    ) { if (icon != null) Icon(painterResource(icon), null, Modifier.size(if (plates.tidal) 18.5.dp else 19.dp), tint = Color.White) }
}

/** 一种颜色的样品：经典是带细边的小方块，潮汐是一颗水珠。 */
@Composable
internal fun Swatch(argb: Int, modifier: Modifier = Modifier) {
    val plates = plates()
    val line = MaterialTheme.colorScheme.outlineVariant
    Spacer(
        modifier.size(if (plates.tidal) 28.dp else 24.dp, if (plates.tidal) 28.dp else 20.dp).drawBehind {
            if (plates.tidal) return@drawBehind plates.parts.badge(native, size.width, size.height, argb)
            val round = CornerRadius(5.dp.toPx())
            drawRoundRect(Color(argb), cornerRadius = round)
            drawRoundRect(line, cornerRadius = round, style = Stroke(1.dp.toPx()))
        },
    )
}

/** Lays out one row of a card: [lead], the title with a note under it, and [end]. */
@Composable
internal fun BaseRow(
    title: String, note: String?, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, pad: Dp = cardPad, end: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.settings_row_min)).padding(horizontal = pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_row_gap)),
    ) {
        lead?.invoke()
        Column(Modifier.weight(1f).padding(vertical = dimensionResource(R.dimen.settings_row_pad))) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!note.isNullOrEmpty()) Note(note, Modifier.padding(top = 1.dp))
        }
        end()
    }
}

/** Draws a switch row; the whole row toggles, and the knob swells while it is touched. */
@Composable
internal fun ToggleRow(title: String, note: String?, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    BaseRow(
        title, note,
        Modifier.toggleable(checked, source, null, enabled, Role.Switch) {
            haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            change(it)
        },
    ) { GlassSwitch(checked, null, held = held, enabled = enabled) }
}

/** Draws a switch row from string resources. */
@Composable
internal fun SwitchRow(@StringRes title: Int, @StringRes desc: Int, checked: Boolean, change: (Boolean) -> Unit) =
    ToggleRow(stringResource(title), stringResource(desc), checked, change = change)

/** Draws a row with a box to tick, its name and a note, for lists where several can be on. */
@Composable
internal fun TickRow(title: String, note: String?, checked: Boolean, enabled: Boolean = true, pad: Dp = cardPad, change: (Boolean) -> Unit) = BaseRow(
    title, note, Modifier.toggleable(checked, remember { MutableInteractionSource() }, null, enabled, Role.Checkbox, change),
    lead = { GlassCheck(checked, null, enabled = enabled) }, pad = pad,
)

/** Draws one row of a list of choices: its name and note, and a mark on the chosen one. 潮汐未选的一行也留一个浅坑。 */
@Composable
internal fun CheckRow(title: String, note: String?, selected: Boolean, select: () -> Unit) {
    val plates = plates()
    val on = animateFloatAsState(if (selected) 1f else 0f, Springs.pop(), label = "check")
    BaseRow(title, note, Modifier.pressRow(Role.RadioButton, select).semantics { this.selected = selected }) {
        Box(Modifier.size(24.dp).drawBehind { plates.parts.radio(native, size.width, on.value.coerceIn(0f, 1f)) }, contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_set_check), null,
                Modifier.size(if (plates.tidal) 15.dp else 21.dp).graphicsLayer { alpha = on.value.coerceIn(0f, 1f); scaleX = 0.5f + 0.5f * on.value; scaleY = scaleX },
                tint = if (plates.tidal) Color.White else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Draws a row of a choice from string resources. */
@Composable
internal fun RadioRow(@StringRes title: Int, @StringRes desc: Int?, selected: Boolean, select: () -> Unit) =
    CheckRow(stringResource(title), desc?.let { stringResource(it) }, selected, select)

/** 行尾的箭头。 */
@Composable
internal fun Chevron() = Icon(painterResource(R.drawable.ic_set_chevron), null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f))

/** Draws a row that opens something: its icon, name, the value in force ([value]) and a chevron. */
@Composable
internal fun LinkRow(title: String, note: String? = null, value: String? = null, lead: (@Composable () -> Unit)? = null, open: () -> Unit) {
    BaseRow(title, note, Modifier.pressRow(onClick = open), lead) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!value.isNullOrEmpty()) {
                Text(value, Modifier.widthIn(max = 150.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Chevron()
        }
    }
}

/** Draws a row that does something at once, its name in the accent colour, or in the warning colour when it deletes ([danger]). */
@Composable
internal fun ActionRow(title: String, danger: Boolean = false, run: () -> Unit) {
    val plates = plates()
    Box(Modifier.fillMaxWidth().pressRow(onClick = run).heightIn(min = dimensionResource(R.dimen.settings_row_min)).padding(horizontal = cardPad), contentAlignment = Alignment.Center) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = Color(if (danger) plates.danger else plates.accent))
    }
}

/** Draws a control's label inside a section. */
@Composable
internal fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

/** Draws secondary explanatory text. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 控件上面的标题和紧跟着的说明。 */
@Composable
internal fun Heading(title: String?, note: String?) {
    if (title == null && note == null) return
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        if (title != null) Label(title)
        if (note != null) Note(note)
    }
}

/**
 * Draws a slider with its title and current value.
 * Inputs: step is the distance between allowed values; [live] receives each value under the
 * finger; commit receives the value when the drag ends, so a drag writes the settings file once.
 */
@Composable
internal fun SliderRow(
    title: String, value: Int, range: IntRange, step: Int,
    label: @Composable (Int) -> String = { it.toString() }, note: String? = null, live: (Int) -> Unit = {}, commit: (Int) -> Unit,
) {
    var dragged by remember(value) { mutableIntStateOf(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(label(dragged), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (note != null) Note(note, Modifier.padding(top = 1.dp))
        GlassSlider(dragged, range, step, title, label(dragged), { dragged = it; live(it) }, commit)
    }
}

/* ==================== 入口网格 ==================== */

/** 网格里的一个入口。[detail] 是名字下面的一行小字。没有 [icon] 时水珠本身就是一种颜色的样品。 */
internal class LinkTile(@DrawableRes val icon: Int?, val hue: Color, val title: String, val detail: String?, val open: () -> Unit)

/**
 * 把入口排成两列水滴，只在潮汐使用。最后落单的一个占满整行。
 * 名字放不下时先缩小字号，再换成两行。
 */
@Composable
internal fun LinkGrid(entries: List<LinkTile>) {
    val gap = panelGap
    val tall = if (entries.any { !it.detail.isNullOrEmpty() }) 58.dp else 54.dp
    val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.2.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val half = with(density) { ((maxWidth - gap) / 2 - 62.dp).toPx() }
        val whole = with(density) { (maxWidth - 62.dp).toPx() }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            val rows = entries.chunked(2)
            rows.forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEachIndexed { c, entry ->
                        val joins = Joins(
                            left = c > 0, up = r > 0, right = c < row.lastIndex, down = r < rows.lastIndex,
                            split = row.size == 1, wide = row.size == 2 && rows.getOrNull(r + 1)?.size == 1,
                        )
                        val width = remember(entry.title, style) { measurer.measure(entry.title, style, softWrap = false).size.width }
                        val scale = ((if (row.size == 1) whole else half) / width).coerceAtMost(1f)
                        Row(
                            Modifier.weight(1f).fillMaxHeight().heightIn(min = tall).glassCell(joins, round = DROP_ROUND, neck = 25.dp, onClick = entry.open)
                                .padding(start = 11.5.dp, end = 9.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.5.dp),
                        ) {
                            IconTile(entry.icon, entry.hue)
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, style = style.copy(fontSize = style.fontSize * maxOf(scale, SHRINK)), maxLines = if (scale < SHRINK) 2 else 1, overflow = TextOverflow.Ellipsis)
                                if (!entry.detail.isNullOrEmpty()) Text(
                                    entry.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 网格里的名字最多缩小到这么多。 */
private const val SHRINK = .82f

/* ==================== 排序 ==================== */

/**
 * Draws a list whose rows are put in order by dragging their handles, each with a switch.
 * Inputs: [name] of each item; [move] receives the item and its new place; [canHide] false keeps an
 * item on; [show] turns one on or off.
 * Notes: a row under the finger lifts off the card, and the others make room as it passes them;
 * accessibility gets Up and Down actions instead. 潮汐的每行自己画水滴，外面的 [Section] 要设 bare。
 */
@Composable
internal fun <T : Any> OrderList(
    items: List<T>, name: @Composable (T) -> String, icon: (T) -> Int, hue: (T) -> Color, shown: (T) -> Boolean, move: (T, Int) -> Unit,
    show: (T, Boolean) -> Unit, canHide: (T) -> Boolean = { true },
) {
    val plates = plates()
    val gap = panelGap
    val room = with(LocalDensity.current) { gap.roundToPx() }
    val haptic = LocalHapticFeedback.current
    var dragged by remember { mutableStateOf<T?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    /** 一行加上间隔的高度。 */
    var height by remember { mutableIntStateOf(1) }
    val from = items.indexOf(dragged)
    val to = if (from < 0) -1 else (from + (offset / height).roundToInt()).coerceIn(items.indices)
    val moved by rememberUpdatedState(move)
    val order by rememberUpdatedState(items)
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        items.forEachIndexed { i, item ->
            key(item) {
                val held = dragged == item
                // The rows between the old and the new place step aside by one row.
                val aside = when {
                    held || from < 0 -> 0
                    i in (from + 1)..to -> -height
                    i in to until from -> height
                    else -> 0
                }
                val shift by animateFloatAsState(aside.toFloat(), if (from < 0) snap() else Springs.follow(plates.tidal), label = "aside")
                val lift by animateFloatAsState(if (held) 1f else 0f, Springs.pop(), label = "lift")
                val shape = rememberShape()
                val label = name(item)
                val up = stringResource(R.string.modes_up, label)
                val down = stringResource(R.string.modes_down, label)
                Row(
                    Modifier.fillMaxWidth().zIndex(if (held) 1f else 0f).onSizeChanged { height = it.height + room }
                        .graphicsLayer {
                            translationY = if (held) offset else shift
                            scaleX = 1f + 0.02f * lift
                            scaleY = scaleX
                        }
                        .drawBehind {
                            val rise = lift.coerceIn(0f, 1f)
                            if (plates.tidal) {
                                // 拖动时水滴各自分开，松手后重新粘上。
                                val joins = if (from < 0 && rise == 0f) Joins(up = i > 0, down = i < items.lastIndex) else Joins.NONE
                                plates.cell(native, shape, size.width, size.height, joins, room.toFloat(), DROP_ROUND.toPx(), DROP_NECK.toPx(), rise * .5f, plates.rest + (.86f - plates.rest) * rise)
                                return@drawBehind
                            }
                            if (rise > 0f) plates.slab(native, 5.dp.toPx(), 1.dp.toPx(), size.width - 10.dp.toPx(), size.height - 2.dp.toPx(), 10.dp.toPx(), .96f, opacity = rise, lift = 3f)
                            else if (i < items.lastIndex) (16 + 41).dp.toPx().let { plates.rule(native, it, size.height - plates.unit, size.width - it, 0f) }
                        }
                        .heightIn(min = dimensionResource(R.dimen.settings_row_min)).padding(horizontal = cardPad)
                        .semantics {
                            customActions = listOfNotNull(
                                CustomAccessibilityAction(up) { moved(item, i - 1); true }.takeIf { i > 0 },
                                CustomAccessibilityAction(down) { moved(item, i + 1); true }.takeIf { i < items.lastIndex },
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_row_gap)),
                ) {
                    IconTile(icon(item), hue(item))
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Icon(
                        painterResource(R.drawable.ic_set_drag), null,
                        Modifier.width(34.dp).height(44.dp).pointerInput(item) {
                            detectDragGestures(
                                onDragStart = {
                                    dragged = item
                                    offset = 0f
                                    haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                },
                                onDragEnd = {
                                    val at = order.indexOf(item)
                                    val place = (at + (offset / height).roundToInt()).coerceIn(order.indices)
                                    dragged = null
                                    offset = 0f
                                    if (place != at) moved(item, place)
                                },
                                onDragCancel = { dragged = null; offset = 0f },
                            ) { change, by ->
                                change.consume()
                                val before = (offset / height).roundToInt()
                                offset += by.y
                                if ((offset / height).roundToInt() != before) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }.padding(horizontal = 7.dp, vertical = 12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .7f),
                    )
                    val desc = stringResource(R.string.modes_shown, label)
                    GlassSwitch(shown(item), { show(item, it) }, Modifier.semantics { contentDescription = desc }, enabled = canHide(item) || !shown(item))
                }
            }
        }
    }
}
