/**
 * [INPUT]: 依赖 Glass 的玻璃、plates() 的画笔、TabTrack 的运动、DropTrail 的形状和 Membrane，以及 SettingsApp 给出的当前标签和搜索文字。
 * [OUTPUT]: Tab 列出四个标签。BottomBar 画浮在页面上的标签栏和搜索，BarShrink 决定它何时缩小。
 * [POS]: 设置应用唯一的导航栏，只管画和手势。水珠怎么走由 TabTrack 决定，栏的外轮廓怎么跟着动由 Membrane 决定。页头和页面转场在 GlassChrome。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Bulge
import com.yuanzhe.kotomo.ime.Drop
import com.yuanzhe.kotomo.ime.FusedShape
import com.yuanzhe.kotomo.ime.GlassPlates
import com.yuanzhe.kotomo.ime.Membrane
import com.yuanzhe.kotomo.ime.comet
import com.yuanzhe.kotomo.ime.drips
import com.yuanzhe.kotomo.ime.hull
import com.yuanzhe.kotomo.ime.plates
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest

/** One tab of the bar: its name and icon. */
internal enum class Tab(@StringRes val title: Int, @DrawableRes val icon: Int) {
    KEYBOARD(R.string.tab_keyboard, R.drawable.ic_set_tab_keyboard),
    TYPING(R.string.tab_typing, R.drawable.ic_set_tab_typing),
    SMART(R.string.tab_smart, R.drawable.ic_set_tab_smart),
    MORE(R.string.tab_more, R.drawable.ic_set_tab_more),
}

/** The room pages leave under their content for the floating bar. */
internal val BAR_ROOM = 104.dp

/** 栏所在区域的高度。潮汐的膜被顶起时会超出它一点。 */
private const val BAR_AREA = 62f

/* ==================== 位置 ==================== */

/**
 * 栏身、搜索和关闭三块玻璃的位置，单位是 dp。
 * [mini] 从完整的 0 到缩小的 1，[fold] 从标签的 0 到搜索的 1。
 */
private class BarPlan(val tidal: Boolean, val width: Float, val mini: Float, val fold: Float) {
    private fun mix(full: Float, small: Float, search: Float) = (full + (small - full) * mini).let { it + (search - it) * fold }
    private fun of(tide: Float, classic: Float) = if (tidal) tide else classic

    val height = mix(of(56f, 60f), 46f, 52f)
    val middle = mix(31f, 37f, 31f)
    val round = if (tidal) height / 2 else mix(17f, 14f, 14f)
    val tabs = mix(width - of(66f, 68f), minOf(206f, width - 60f), 52f)
    val find = mix(of(56f, 62f), of(46f, 48f), width - of(120f, 114f)).coerceAtLeast(1f)
    val findX = mix(width - of(56f, 62f), width - of(46f, 48f), of(62f, 60f))
    val close = (of(48f, 46f) * fold).coerceAtLeast(0f)
    val segment = (tabs - 8f) / Tab.entries.size

    /** 标签还占着栏的程度。搜索展开后为 0。 */
    val shown = (1f - fold * 2).coerceIn(0f, 1f)

    /** 第 [place] 格的中线，可以在两格之间。 */
    fun middleOf(place: Float) = 4f + segment * (place + .5f)
}

/** 选中的一格：[place] 在哪一格，[swell] 按住时鼓起多少，[tail] 是追在后面的尾巴，[wobble] 是碰到一格后的晃动。 */
@Stable
private class TabLens(private val track: TabTrack, private val held: State<Float>, private val behind: State<Float>, private val moving: Boolean) {
    val place get() = track.place
    val leaks get() = track.leaks
    val wobble get() = if (moving) track.wobble else 0f

    /** 按住的程度，动画关闭时也有，用来变亮。 */
    val light get() = held.value.coerceIn(0f, 1f)
    val swell get() = if (moving) held.value.coerceIn(0f, 1.15f) else 0f
    val tail get() = if (moving) behind.value else place

    /** 第 [i] 格离选中位置有多近。 */
    fun near(i: Int) = (1f - abs(i - place) / .8f).coerceIn(0f, 1f)
}

/* ==================== 标签栏 ==================== */

/**
 * Draws the floating bar at the bottom, after iOS 26 and the person's xiyan app: the tabs, and a
 * search button beside them.
 *
 * - 潮汐：栏像一个细胞，外面包着一张有弹性的膜，选中的水珠在里面。水珠把膜顶起来，走到哪膜就跟到哪，走后弹回去抖两下。按住变成更大的清水滴。换标签时先粘住、拉长，再弹过去；途经的一格把它挡一下，留下一两颗小水滴。
 * - 经典：两块平整的玻璃板。选中的一格是浅色方块，按住时浮起一块清玻璃。
 * - While the page scrolls down the bar shrinks to its icons ([minimized]).
 * - Search widens the search button into a field above the keyboard, the tabs fold into one button
 *   that leads back, and a close button parts from the field.
 *
 * Inputs: [select] opens a tab (or, for the one open, goes back to its top); [search] is the text
 * looked for, null while not searching.
 */
@Composable
internal fun BottomBar(
    scene: GlassScene, selected: Tab, minimized: Boolean, search: String?, select: (Tab) -> Unit, setSearch: (String?) -> Unit, modifier: Modifier = Modifier,
) {
    val plates = plates()
    val searching = search != null
    val fold by animateFloatAsState(if (searching) 1f else 0f, Springs.follow(plates.tidal), label = "fold")
    val mini by animateFloatAsState(if (minimized && !searching) 1f else 0f, Springs.follow(plates.tidal), label = "mini")
    val scope = rememberCoroutineScope()
    val track = remember { TabTrack(selected.ordinal, Tab.entries.lastIndex, scope) }
    var held by remember { mutableStateOf(false) }
    val swell = animateFloatAsState(if (held) 1f else 0f, if (!held) Springs.release(plates.tidal) else if (plates.tidal) Springs.pop() else Springs.press(), label = "lens")
    val tail = animateFloatAsState(track.anchor, spring(1f, 640f), label = "tail")
    val motion = motionAllowed()
    val lens = remember(motion) { TabLens(track, swell, tail, motion) }
    LaunchedEffect(selected) { if (!held) track.go(selected.ordinal, plates.tidal, motion) }
    val home = rememberPress()
    val find = rememberPress()
    val close = rememberPress()
    val skin = remember { Membrane() }
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        val whole = minOf(maxWidth, 400.dp)
        val plan = BarPlan(plates.tidal, whole.value, mini, fold)
        if (plates.tidal) Wear(skin, plan, lens, plates.unit, motion)
        Box(
            Modifier.width(whole).height(BAR_AREA.dp)
                .glass(scene, glassStyle(solid = searching, thin = true), if (plates.tidal) 14.dp else 7.dp, 20.dp, skin = skin.takeIf { plates.tidal }) { bodies(plates, plan, home, find, close) },
        ) {
            if (plan.shown > 0f) {
                val lensShape = rememberShape()
                Box(
                    Modifier.width(plan.tabs.dp).height(BAR_AREA.dp).graphicsLayer { alpha = plan.shown }
                        .drawBehind { if (plates.tidal) dropLens(plates, lensShape, plan, lens) else plateLens(plates, plan, lens) }
                        .tabDrag(plan, track, !searching, { held = it }, selected, select),
                ) { Tab.entries.forEachIndexed { i, each -> TabItem(each, each == selected, i, plan, lens, select) } }
            }
            if (fold > .02f) Box(
                Modifier.size(plan.tabs.dp, BAR_AREA.dp).clickable(home.source, null, searching, role = Role.Button) { setSearch(null) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(selected.icon), stringResource(selected.title), Modifier.size(24.dp).graphicsLayer { alpha = (fold * 2 - 1).coerceIn(0f, 1f) }, tint = MaterialTheme.colorScheme.onSurface)
            }
            SearchField(plan, search, find, close, setSearch)
        }
    }
}

/** 栏里的几块玻璃。潮汐按下的一块压扁，挨着的几块粘在一起。 */
private fun bodies(plates: GlassPlates, plan: BarPlan, home: Press, find: Press, close: Press): List<Drop> {
    val u = plates.unit
    fun piece(x: Float, w: Float, press: Float, neck: Float): Drop {
        val out = if (plates.moving) press * if (plates.tidal) 2.4f else -1.4f else 0f
        val down = if (plates.tidal) out else -out
        return Drop((x - out) * u, (plan.middle - plan.height / 2 + down) * u, (w + 2 * out) * u, (plan.height - 2 * down) * u, plan.round * u, neck * u)
    }
    return buildList {
        add(piece(0f, plan.tabs, home.depth, 0f))
        // 经典的几块互不相连，水颈收到最小。
        add(piece(plan.findX, plan.find, find.depth, if (!plates.tidal) .1f else 46f - 4f * plan.fold.coerceIn(0f, 1f)))
        if (plan.close > 1f) add(piece(plan.width - plan.close, plan.close, close.depth, if (plates.tidal) 42f else .1f))
    }
}

/** 选中的水珠有多大：常态 62×58，按住 76×70，缩小时 46×46。碰到一格时横向挤扁、纵向鼓起，再晃回来。 */
private fun bead(plan: BarPlan, lens: TabLens): Offset {
    val full = Offset(62f + 14f * lens.swell, 58f + 12f * lens.swell)
    return Offset(
        full.x + (46f + 10f * lens.swell - full.x) * plan.mini - 9f * lens.wobble,
        full.y + (46f + 8f * lens.swell - full.y) * plan.mini + 7f * lens.wobble,
    )
}

/** 选中的水珠从栏的中线抬起多少。 */
private fun lift(plan: BarPlan) = 2f * (1f - plan.mini)

/* ==================== 外面的膜 ==================== */

/** 膜此刻包着什么：栏身的两端、中线和半高，水珠顶起的一处 [bulge]，下沿跟着动多少 [lower]。单位 dp。 */
private data class Wrap(val right: Float, val middle: Float, val half: Float, val bulge: Bulge, val lower: Float)

/** 膜总比水珠高出 [ROOM]。水珠跑起来会变扁，但冲劲把膜顶得一样高。 */
private fun wrap(plan: BarPlan, lens: TabLens): Wrap {
    val far = drift(plan, lens)
    val reach = bead(plan, lens).y / 2 + 7f * far - plan.height / 2 + ROOM
    val lift = lift(plan) * (1f - far)
    val high = (reach + lift).coerceAtLeast(1f)
    val head = plan.middleOf(lens.place)
    val bulge = Bulge(head, head + reachBack(plan, lens), high * plan.shown, .45f, (50f + 8f * lens.swell) * (1f - .2f * plan.mini))
    return Wrap(plan.tabs, plan.middle, plan.height / 2, bulge, ((reach - lift) / high).coerceIn(.2f, 1f))
}

/** 水珠与膜之间留的空，单位 dp。 */
private const val ROOM = 6.5f

/** 让 [skin] 跟着水珠动。水珠停下后膜自己弹到停稳，再没有动静时不占用动画帧。 */
@Composable
private fun Wear(skin: Membrane, plan: BarPlan, lens: TabLens, unit: Float, motion: Boolean) {
    val latest by rememberUpdatedState(plan)
    LaunchedEffect(skin, lens, unit, motion) {
        snapshotFlow { wrap(latest, lens) }.collectLatest { wrap ->
            skin.lay(0f, wrap.right * unit, wrap.middle * unit, wrap.half * unit, lower = wrap.lower)
            val bulge = with(wrap.bulge) { listOf(Bulge(head * unit, tail * unit, high * unit, slim, shoulder * unit)) }
            while (withFrameMillis { skin.advance(it, motion, bulge) }) { /* 一帧一步 */ }
        }
    }
}

/* ==================== 选中的水珠 ==================== */

/** 尾巴在头后面多远，带方向，单位 dp。 */
private fun reachBack(plan: BarPlan, lens: TabLens) = (plan.middleOf(lens.tail) - plan.middleOf(lens.place)).coerceIn(-TAIL, TAIL)

/** 尾巴落后得多远，0 是贴在一起，1 是拉到最长。 */
private fun drift(plan: BarPlan, lens: TabLens) = abs(reachBack(plan, lens)) / TAIL

/**
 * 潮汐的镜片：常态是一颗青色的水，按住变清变大。移动时是同一滴水被拉长：头在前，身子往后越来越细，
 * 中间不断开。拉得越长压得越扁，停下后从尾到头收成一颗。挣脱一格时漏下的小水滴与它先连着，再分开。
 */
private fun DrawScope.dropLens(plates: GlassPlates, shape: FusedShape, plan: BarPlan, lens: TabLens) {
    val u = plates.unit
    val size = bead(plan, lens)
    val far = drift(plan, lens)
    val w = size.x - 8f * far
    val h = size.y - 10f * far
    val x = plan.middleOf(lens.place)
    val y = plan.middle - lift(plan) * (1f - far)
    val body = comet(x * u, y * u, w * u, h * u, reachBack(plan, lens) * u, u)
    val drips = drips(x * u, plan.middle * u, lens.leaks, u) { plan.middleOf(it.toFloat()) * u }
    val free = maxOf(lens.light, far * .7f)
    val rest = if (plates.dark) .32f else .44f
    // 光按整滴的外框打，拉长后中间不留接缝。小水滴不单独打光，叠在大水珠里时才看不出痕迹。
    plates.water(
        native, shape.of(body + drips, u), listOf(body.hull()), free * .55f,
        lerp(Color(if (plates.dark) 0xFF2A8C97 else 0xFF43C4CD), Color.White, lens.light * .6f).toArgb(), rest + ((if (plates.dark) .1f else .24f) - rest) * free,
        rim = LENS_RIM,
    )
}

/** 经典的选中格是一块描边的浅色方块，按住时换成浮起的清玻璃。 */
private fun DrawScope.plateLens(plates: GlassPlates, plan: BarPlan, lens: TabLens) {
    val u = plates.unit
    val x = plan.middleOf(lens.place)
    val held = lens.light
    if (held < 1f) {
        val w = plan.segment - 2f
        val h = plan.height - 10f
        plates.mark(native, (x - w / 2) * u, (plan.middle - h / 2) * u, w * u, h * u, bar = false, opacity = 1f - held, round = 12f)
    }
    if (held > 0f) {
        val w = plan.segment + 10f * lens.swell
        val h = plan.height + 8f * lens.swell
        plates.slab(native, (x - w / 2) * u, (plan.middle - h / 2) * u, w * u, h * u, 17f * u, if (plates.dark) .12f else .34f, opacity = held, lift = 2f)
    }
}

/** 按住选中的一格左右拖动，松手停在最近的一格。每碰上一格轻震一下。 */
@Composable
private fun Modifier.tabDrag(plan: BarPlan, track: TabTrack, enabled: Boolean, hold: (Boolean) -> Unit, selected: Tab, select: (Tab) -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    val tidal = plan.tidal
    val latest by rememberUpdatedState(plan)
    val current by rememberUpdatedState(selected)
    val choose by rememberUpdatedState(select)
    val motion = motionAllowed()
    val last = Tab.entries.lastIndex
    return pointerInput(enabled, tidal, motion) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            fun at(x: Float) = (x.toDp().value - 4f) / latest.segment
            fun indexAt(x: Float) = at(x).toInt().coerceIn(0, last)
            var target = indexAt(down.position.x)
            hold(true)
            if (motion) track.go(target, tidal, true)
            var moved = false
            var lifted = false
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    lifted = true
                    break
                }
                if (!moved && abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) moved = true
                if (moved) {
                    change.consume()
                    target = indexAt(change.position.x)
                    if (track.follow((at(change.position.x) - .5f).coerceIn(0f, last.toFloat()), tidal, motion)) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
            hold(false)
            if (!lifted) target = current.ordinal
            else {
                if (target != current.ordinal) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                choose(Tab.entries[target])
            }
            track.go(target, tidal, motion)
        }
    }
}

/** 一个标签：图标在上，名字在下。离镜片越近越大，颜色越接近强调色。 */
@Composable
private fun TabItem(each: Tab, on: Boolean, i: Int, plan: BarPlan, lens: TabLens, select: (Tab) -> Unit) {
    val title = stringResource(each.title)
    val painter = painterResource(each.icon)
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    fun color() = lerp(ink, accent, lens.near(i))
    fun scale() = 1f + lens.near(i) * (if (plan.tidal) .08f + .14f * lens.swell else .12f * lens.swell)
    val size = with(LocalDensity.current) { 10.8.dp.toSp() }
    Box(
        Modifier.offset(x = (plan.middleOf(i.toFloat()) - plan.segment / 2).dp).size(plan.segment.dp, BAR_AREA.dp).semantics(mergeDescendants = true) {
            role = Role.Tab
            selected = on
            contentDescription = title
            onClick(title) { select(each); true }
        },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier.offset(y = (plan.middle - 12f - 8.5f * (1f - plan.mini)).dp).size(24.dp).graphicsLayer {
                translationY = -lens.near(i) * ((if (plan.tidal) lift(plan) else 0f) + 1.5f * lens.swell) * density
                scaleX = scale()
                scaleY = scaleX
            }.drawBehind { with(painter) { draw(this@drawBehind.size, colorFilter = ColorFilter.tint(color())) } },
        )
        if (plan.mini < .5f) BasicText(
            title, Modifier.offset(y = (plan.middle + 14f - 7.5f).dp).graphicsLayer {
                translationY = lens.near(i) * ((if (plan.tidal) -.6f * lift(plan) else 0f) + 1.5f * lens.swell) * density
                scaleX = scale()
                scaleY = scaleX
                alpha = 1f - plan.mini * 2
            }.semantics { }, TextStyle(fontSize = size, lineHeight = size * 1.4f, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), softWrap = false, maxLines = 1, color = { color() },
        )
    }
}

/* ==================== 搜索 ==================== */

/** 搜索按钮和它展开后的输入框，以及分出来的关闭按钮。玻璃由 [BottomBar] 画，这里只放内容。 */
@Composable
private fun SearchField(plan: BarPlan, search: String?, find: Press, close: Press, setSearch: (String?) -> Unit) {
    val focus = remember { FocusRequester() }
    val ink = MaterialTheme.colorScheme.onSurface
    val label = stringResource(R.string.search_title)
    val open = plan.fold.coerceIn(0f, 1f)
    LaunchedEffect(search != null) { if (search != null) focus.requestFocus() }
    Box(
        Modifier.offset(x = plan.findX.dp).size(plan.find.dp, BAR_AREA.dp)
            .then(if (search == null) Modifier.clickable(find.source, null, onClickLabel = label, role = Role.Button) { setSearch("") } else Modifier),
    ) {
        // The magnifier slides from the button's middle to the field's start.
        val size = 24f - 4f * maxOf(open, plan.mini)
        val x = plan.find / 2 + (24f - plan.find / 2) * open
        Icon(
            painterResource(R.drawable.ic_set_search), if (search == null) label else null,
            Modifier.offset((x - size / 2).dp, (plan.middle - size / 2).dp).size(size.dp), tint = ink.copy(alpha = 1f - .35f * open),
        )
        if (search != null) Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = ((plan.fold - .4f) / .6f).coerceIn(0f, 1f) }.padding(start = 42.dp, end = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (search.isEmpty()) Text(stringResource(R.string.search_hint), color = ink.copy(alpha = 0.5f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            BasicTextField(
                search, { setSearch(it.take(40)) }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
    }
    if (search != null) Box(
        Modifier.offset(x = (plan.width - 48f).dp).size(48.dp, BAR_AREA.dp).clickable(close.source, null, role = Role.Button) { if (search.isEmpty()) setSearch(null) else setSearch("") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_set_close), stringResource(R.string.search_close), Modifier.size(20.dp).graphicsLayer { alpha = (plan.fold * 2 - 1).coerceIn(0f, 1f) }, tint = ink)
    }
}

/** Remembers whether the bar is minimized: scrolling down shrinks it, scrolling up or reaching the top brings it back. */
@Stable
internal class BarShrink : NestedScrollConnection {
    var minimized by mutableStateOf(false)
    private var run = 0f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val dy = consumed.y
        if (dy != 0f) {
            run = if (run * dy < 0) dy else run + dy
            if (run < -SHRINK_AFTER) minimized = true
            if (run > GROW_AFTER) minimized = false
        }
        // Pulled at the top (or a page too short to scroll): the whole bar.
        if (available.y > 0f) minimized = false
        return Offset.Zero
    }

    private companion object {
        /** How far (px) a page scrolls one way before the bar follows. */
        const val SHRINK_AFTER = 60f
        const val GROW_AFTER = 30f
    }
}

/** 尾巴最多落后这么远，单位 dp。正好一格，水珠落到隔壁时尾巴还粘在原处。 */
private const val TAIL = 74f

/** 镜片边上的白光只留这么多。它压在玻璃上，靠自己的颜色分开，不需要一圈白线。 */
private const val LENS_RIM = .3f
