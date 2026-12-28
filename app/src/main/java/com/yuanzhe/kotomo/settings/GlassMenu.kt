/**
 * [INPUT]: 依赖 Glass 的玻璃、plates() 的画笔，以及行给出的值的位置。
 * [OUTPUT]: MenuHost 记录打开的菜单，GlassMenu 画出它，MenuValue 画行尾的当前值。
 * [POS]: 菜单叠在设置页内容之上，由 Options 的 MenuRow 打开。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Drop
import com.yuanzhe.kotomo.ime.plates
import kotlin.math.roundToInt

/** The menu a row opens over the page; one at a time, drawn by [GlassMenu]. */
@Stable
internal class MenuHost {
    internal class Shown(val at: Rect, val names: List<String>, val selected: Int, val select: (Int) -> Unit)

    internal var shown by mutableStateOf<Shown?>(null)
        private set
    internal var closing by mutableStateOf(false)
        private set

    /** Opens a menu of [names] at [at] (in the window), the one at [selected] checked. */
    fun open(at: Rect, names: List<String>, selected: Int, select: (Int) -> Unit) {
        shown = Shown(at, names, selected, select)
        closing = false
    }

    /** Starts closing; the menu shrinks back into its row. */
    fun close() {
        closing = true
    }

    internal fun gone() {
        shown = null
        closing = false
    }
}

/** The menu host of the window. */
internal val LocalMenu = staticCompositionLocalOf { MenuHost() }

/** 一行的高度，以及菜单最窄多宽。名字更长时菜单跟着变宽。 */
private val MENU_ROW = 44.dp
private val MENU_WIDTH = 184.dp

/** 行尾的当前值和上下箭头。潮汐外面有一颗带色的水滴，[bare] 为真时不画它，由菜单的玻璃代替。 */
@Composable
internal fun MenuValue(text: String, modifier: Modifier = Modifier, bare: Boolean = false) {
    val plates = plates()
    val shape = rememberShape()
    val drop = if (!plates.tidal) Modifier else Modifier.drawBehind {
        if (bare) return@drawBehind
        val drops = listOf(Drop(0f, 0f, size.width, size.height, size.height / 2))
        plates.water(native, shape.of(drops, plates.unit), drops, tint = plates.accent, strength = if (plates.dark) .2f else .13f)
    }.padding(start = 13.dp, end = 7.dp, top = 5.dp, bottom = 5.dp)
    Row(modifier.then(drop), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, Modifier.widthIn(max = 170.dp), fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.primary,
            fontWeight = if (plates.tidal) FontWeight.Medium else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Icon(painterResource(R.drawable.ic_set_updown), null, Modifier.padding(start = 3.dp).size(17.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Draws the open menu with a check mark on the choice in force. A touch anywhere else or Back
 * closes it. 潮汐的菜单从值的水滴里流出来，两者之间留着水颈。经典的菜单是从值的位置展开的一块板。
 */
@Composable
internal fun GlassMenu(host: MenuHost, scene: GlassScene) {
    val menu = host.shown ?: return
    val plates = plates()
    val grown = remember(menu) { Animatable(0f) }
    LaunchedEffect(menu, host.closing) {
        if (host.closing) {
            if (motionAllowed()) grown.animateTo(0f, spring(1f, 900f))
            host.gone()
        } else if (motionAllowed()) grown.animateTo(1f, if (plates.tidal) spring(.70f, 330f) else Springs.pop()) else grown.snapTo(1f)
    }
    BackHandler { host.close() }
    val style = MaterialTheme.typography.bodyLarge
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(menu) { detectTapGestures { host.close() } }) {
        val u = LocalDensity.current.density
        val room = Rect(12 * u, 44 * u, maxWidth.value * u - 12 * u, maxHeight.value * u - 32 * u)
        val widest = remember(menu, style) { menu.names.maxOf { measurer.measure(it, style.copy(fontWeight = FontWeight.SemiBold), softWrap = false).size.width } }
        val width = maxOf(MENU_WIDTH.value * u, widest + 66 * u).coerceAtMost(room.width)
        val height = ((MENU_ROW.value * menu.names.size + 12) * u).coerceAtMost(room.height * .62f)
        val gap = (if (plates.tidal) 12 else 6) * u
        // Under the value when it fits there, else above it; never past the window's edges.
        val below = menu.at.bottom + gap + height < room.bottom
        val x = (menu.at.right + 5 * u - width).coerceIn(room.left, maxOf(room.left, room.right - width))
        val y = if (below) menu.at.bottom + gap else (menu.at.top - gap - height).coerceAtLeast(room.top)
        val whole = Rect(x, y, x + width, y + height)
        /** 玻璃此刻的范围。潮汐从值的水滴长到整块，经典从值的一角展开。 */
        fun panel(): Rect {
            val g = grown.value
            if (plates.tidal) return lerp(menu.at, whole, g)
            val from = Rect(Offset(if (menu.at.center.x > whole.center.x) whole.right - width * .3f else whole.left, if (below) whole.top else whole.bottom - height * .2f), Size(width * .3f, height * .2f))
            return lerp(from, whole, g)
        }
        fun round(r: Rect) = minOf((if (plates.tidal) 32 else 13) * u, minOf(r.width, r.height) / 2)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (plates.tidal) 1f else (grown.value * 2.2f).coerceIn(0f, 1f) }.glass(scene, glassStyle(solid = true), 16.dp, 40.dp) {
            buildList {
                panel().let { add(Drop(it.left, it.top, it.width, it.height, round(it))) }
                if (plates.tidal) menu.at.let { add(Drop(it.left, it.top, it.width, it.height, it.height / 2)) }
            }
        })
        if (plates.tidal) MenuValue(menu.names.getOrElse(menu.selected) { "" }, Modifier.offset { IntOffset(menu.at.left.roundToInt(), menu.at.top.roundToInt()) }, bare = true)
        Column(
            Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }.size((width / u).dp, (height / u).dp)
                .graphicsLayer {
                    alpha = ((grown.value - .35f) / .65f).coerceIn(0f, 1f)
                    if (plates.moving) translationY = (if (below) -1 else 1) * (1f - grown.value) * 18f * u
                }
                .clip(RoundedCornerShape(if (plates.tidal) 32.dp else 13.dp)).verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        ) {
            menu.names.forEachIndexed { i, name ->
                MenuItem(name, i == menu.selected, last = i == menu.names.lastIndex) {
                    if (i != menu.selected) menu.select(i)
                    host.close()
                }
            }
        }
    }
}

/** 菜单里的一项。选中的一项在潮汐是一颗带色的水滴，在经典是一块浅色方块。 */
@Composable
private fun MenuItem(name: String, on: Boolean, last: Boolean, pick: () -> Unit) {
    val plates = plates()
    val shape = rememberShape()
    val press = rememberPress()
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().clickable(press.source, null, role = Role.RadioButton, onClick = pick).semantics { selected = on }.heightIn(min = MENU_ROW)
            .drawBehind {
                val u = plates.unit
                val d = press.depth.coerceIn(0f, 1f)
                if (!plates.tidal) {
                    if (on || d > 0f) plates.mark(native, 5 * u, u, size.width - 10 * u, size.height - 2 * u, bar = false, opacity = if (on) 1f else d)
                    if (!last && !on) plates.rule(native, 14 * u, size.height, size.width - 28 * u, 0f)
                    return@drawBehind
                }
                if (!on && d <= 0f) return@drawBehind
                val out = if (plates.moving) 2 * u * d else 0f
                val drops = listOf(Drop(7 * u - out, u + out, size.width - 14 * u + 2 * out, size.height - 2 * u - 2 * out, 21 * u))
                val tint = if (on) plates.accent else 0xFFFFFFFF.toInt()
                plates.water(native, shape.of(drops, u), drops, .5f * d, tint, if (on) (if (plates.dark) .30f else .20f) else .3f, if (on) 1f else d)
            }.padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_set_check), null, Modifier.size(19.dp).graphicsLayer { alpha = if (on) 1f else 0f }, tint = color)
        Text(name, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyLarge, color = color, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
    }
}
