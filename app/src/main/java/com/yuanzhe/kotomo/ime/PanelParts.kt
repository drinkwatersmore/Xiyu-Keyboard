/**
 * [INPUT]: 依赖 PanelGlass 的格子、GlassPlates 的材质和 GlassChips 的字色约定。
 * [OUTPUT]: 提供面板顶行、按钮、网格、结果板、进度条、弹出层和长按菜单。popupPlace 决定弹出层放在哪一边。
 * [POS]: 所有键盘面板共用的版式。各面板只写自己的内容和状态。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toRect
import androidx.core.graphics.withClip
import com.yuanzhe.kotomo.R
import kotlin.math.roundToInt

/* ---------- 顶行 ---------- */

/** 面板顶行：左边是返回，后面依次放 [content]。所有面板的返回都在同一处，[icon] 可换成关闭。 */
@Composable
internal fun PanelHead(back: String, onBack: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int = R.drawable.ic_set_back, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().height(dimensionResource(R.dimen.panel_head_height)).padding(horizontal = dimensionResource(R.dimen.panel_side)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HeadButton(icon, back, onClick = onBack)
        content()
    }
}

/** 顶行的标题，占满剩余宽度。 */
@Composable
internal fun RowScope.PanelTitle(text: String) {
    Text(text, Modifier.weight(1f).padding(start = 4.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color(plates().ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** 顶行的圆按钮。经典是小方块。 */
@Composable
internal fun HeadButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    val size = dimensionResource(R.dimen.panel_head_button)
    Box(
        Modifier.size(size).glassCell(round = size / 2, onClick = onClick).semantics { role = Role.Button; contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { GlassIcon(icon, Color(plates().ink), 21.dp) }
}

/** 单色图标，按 [ink] 着色。 */
@Composable
internal fun GlassIcon(@DrawableRes icon: Int, ink: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Image(painterResource(icon), null, modifier.size(size), colorFilter = ColorFilter.tint(ink))
}

/* ---------- 按钮与网格 ---------- */

/** 一格按钮：[icon]（转 [turn] 度）或 [shown]，[label] 供读屏念出。[enabled] 为假时变淡并忽略点击。 */
@Composable
internal fun GlassButton(
    label: String, modifier: Modifier = Modifier, joins: Joins = Joins.NONE, face: Face = Face.PLAIN, @DrawableRes icon: Int? = null, shown: String = label,
    enabled: Boolean = true, round: Dp = 22.dp, turn: Float = 0f, size: TextUnit = 15.sp, toggle: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val ink = faceInk(face)
    Box(
        modifier.glassCell(joins, face, round, onLong = onLong, onClick = if (enabled) onClick else null).semantics(mergeDescendants = true) {
            contentDescription = label
            role = if (toggle) Role.Switch else Role.Button
            if (toggle) selected = face != Face.PLAIN
        },
        contentAlignment = Alignment.Center,
    ) {
        val faint = Modifier.alpha(if (enabled) 1f else .38f)
        if (icon != null) GlassIcon(icon, ink, modifier = faint.rotate(turn))
        // 大字号下缩小字，不截断。
        else Text(
            shown, faint.padding(horizontal = 4.dp), color = ink, maxLines = 1, softWrap = false, fontWeight = if (face == Face.PLAIN) FontWeight.Normal else FontWeight.SemiBold,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = size),
        )
    }
}

/** 把 [count] 格排成 [columns] 列。缝宽和相接关系随主题，格子自己画自己的地盘。 */
@Composable
internal fun GlassGrid(count: Int, columns: Int, modifier: Modifier = Modifier, cell: @Composable RowScope.(index: Int, joins: Joins) -> Unit) {
    val gap = panelGap
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        for (start in 0 until count step columns) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (i in start until start + columns) if (i < count) cell(i, Joins.grid(i, count, columns)) else Spacer(Modifier.weight(1f))
        }
    }
}

/* ---------- 结果板 ---------- */

/** 结果板下沿的一个动作。[main] 是主要动作。 */
internal class SheetAction(val label: String, val main: Boolean = false, val enabled: Boolean = true, onClick: () -> Unit) {
    /** 不可用时没有点击。 */
    val run: (() -> Unit)? = onClick.takeIf { enabled }
}

/**
 * 一块放文字的板，动作排在下沿。经典是板内的一行格子。潮汐的按钮是挂在板下的水滴，[hang] 为假时收在板内。
 * [joined] 表示上面紧挨着另一格，两块粘在一起。[fill] 为假时高度随内容。
 */
@Composable
internal fun GlassSheet(actions: List<SheetAction>, modifier: Modifier = Modifier, hang: Boolean = true, joined: Boolean = false, fill: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    val plates = plates()
    val shape = remember(plates) { FusedShape(1.7f * plates.unit) }
    val hung = plates.tidal && hang && actions.isNotEmpty()
    val foot = if (actions.isEmpty()) 0.dp else if (!plates.tidal) 44.dp else if (hang) 40.dp else 42.dp
    val gap = panelGap
    Column(modifier.drawBehind {
        val canvas = drawContext.canvas.nativeCanvas
        val u = plates.unit
        val w = size.width
        val top = size.height - foot.toPx()
        // 上面有邻居时只画到两块之间的一半，另一半由邻居画。
        val ceiling = if (joined) -gap.toPx() / 2 else -20f * u
        canvas.withClip(-20f * u, ceiling, w + 20f * u, size.height + 20f * u) {
            if (plates.tidal) {
                val h = if (hung) top + 11f * u else size.height
                val drops = ArrayList<Drop>(actions.size + 2)
                drops += Drop(0f, 0f, w, h, minOf(26f * u, h / 2))
                if (joined) drops += Drop(0f, -gap.toPx() - 60f * u, w, 60f * u, 22f * u)
                // 按钮上沿压进板里，水颈才连得上。
                if (hung) for (i in actions.indices) drops += Drop(hangAt(i, actions.size, w, u), top, HANG * u, foot.toPx(), foot.toPx() / 2, 16f * u)
                plates.water(this, shape.of(drops, JOIN * u), drops, lit = 1)
            } else {
                val over = if (joined) 20f * u else 0f
                plates.slab(this, 0f, -over, w, size.height + over, 14f * u)
                if (joined) plates.rule(this, 0f, 0f, w, 0f)
                if (actions.isNotEmpty()) plates.rule(this, 0f, top, w, 0f)
                for (i in 1 until actions.size) plates.rule(this, i * w / actions.size, top, 0f, foot.toPx())
            }
        }
    }) {
        Box(if (fill) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth(), content = content)
        if (actions.isNotEmpty()) Row(
            Modifier.fillMaxWidth().height(foot).padding(horizontal = if (plates.tidal) HANG_SIDE.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(if (plates.tidal) HANG_GAP.dp else 0.dp),
        ) {
            if (plates.tidal && actions.size < 3) Spacer(Modifier.weight(1f))
            actions.forEachIndexed { i, a ->
                val cell = if (!plates.tidal) Modifier.weight(1f).fillMaxHeight().bareCell(a.main, 0.dp, onClick = a.run)
                else if (hung) Modifier.width(HANG.dp).fillMaxHeight().bareCell(a.main, 0.dp, onClick = a.run)
                else Modifier.width(HANG.dp).height(34.dp).glassCell(face = if (a.main) Face.MAIN else Face.PLAIN, onClick = a.run)
                Box(cell.alpha(if (a.enabled) 1f else .4f).semantics(mergeDescendants = true) { role = Role.Button }, contentAlignment = Alignment.Center) {
                    Text(
                        a.label, Modifier.padding(horizontal = 6.dp), color = if (a.main) faceInk(Face.MAIN) else Color(plates.ink), maxLines = 1, softWrap = false,
                        fontWeight = if (a.main) FontWeight.SemiBold else FontWeight.Normal, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 15.sp),
                    )
                }
                if (plates.tidal && i == 0 && actions.size > 2) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** 第 [i] 颗挂着的水滴的左边。三颗时第一颗靠左，其余靠右。 */
private fun hangAt(i: Int, count: Int, w: Float, u: Float): Float =
    if (count > 2 && i == 0) HANG_SIDE * u else w - HANG_SIDE * u - (count - i) * HANG * u - (count - 1 - i) * HANG_GAP * u

/** 挂着的按钮的宽度、离板边的距离和间隔，单位 dp。 */
private const val HANG = 84
private const val HANG_SIDE = 14
private const val HANG_GAP = 8
/** 输入格与结果板之间的粘连距离，单位 dp。 */
internal const val JOIN = 20f

/** 面板里的说明文字，用次要字色。 */
@Composable
internal fun PanelNote(text: String, modifier: Modifier = Modifier, size: TextUnit = 14.sp) {
    Text(text, modifier, fontSize = size, lineHeight = size * 1.4f, color = kbColor(R.color.kb_ink_secondary))
}

/** 进度条。[share] 为空时亮段来回流动。 */
@Composable
internal fun GlassProgress(share: Float?, modifier: Modifier = Modifier) {
    val plates = plates()
    val run = rememberInfiniteTransition(label = "progress").animateFloat(0f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "run")
    Box(modifier.fillMaxWidth().height(if (plates.tidal) 8.dp else 4.dp).drawBehind {
        val from = if (share == null) run.value * .65f else 0f
        plates.parts.bar(drawContext.canvas.nativeCanvas, size.width, size.height, from, if (share == null) from + .35f else share)
    })
}

/* ---------- 弹出层 ---------- */

/** 弹出层下面的内容要变糊多少。Android 12 以下不糊，弹出层改用更实的面色。 */
internal fun Modifier.underPopup(open: Boolean): Modifier = if (open && Build.VERSION.SDK_INT >= 31) blur(5.dp) else this

/** 弹出层后面的画面。内容照常清晰，只在弹出层的轮廓里透出它变糊的样子。 */
internal class PopupScene(val sharp: GraphicsLayer, val soft: GraphicsLayer)

@Composable
internal fun rememberPopupScene(): PopupScene {
    val sharp = rememberGraphicsLayer()
    val soft = rememberGraphicsLayer()
    return remember(sharp, soft) { PopupScene(sharp, soft) }
}

/** 弹出层打开时把内容录进 [scene]。Android 12 以下不录，弹出层改用更实的面色。 */
internal fun Modifier.underPopup(scene: PopupScene, open: Boolean): Modifier = if (!open || Build.VERSION.SDK_INT < 31) this else drawWithContent {
    scene.sharp.record { this@drawWithContent.drawContent() }
    drawLayer(scene.sharp)
    scene.soft.renderEffect = BlurEffect(9.dp.toPx(), 9.dp.toPx(), TileMode.Clamp)
    scene.soft.record { drawLayer(scene.sharp) }
}

/**
 * 给弹出层找位置。先试 [above] 指定的一侧，再试另一侧，上下都放不下时放到原格旁边，最后才盖住原格。
 * Inputs: 全部是像素。[width] 和 [height] 是弹出层想要的大小，[least] 是放在旁边时最窄的宽度。
 * Returns: 弹出层的矩形，不超出 [room] 减去 [edge]。
 */
internal fun popupPlace(anchor: IntRect, width: Int, height: Int, room: IntSize, edge: Int, gap: Int, above: Boolean, centered: Boolean, least: Int): IntRect {
    val w = minOf(width, room.width - 2 * edge)
    val h = minOf(height, room.height - 2 * edge)
    val x = when {
        centered -> anchor.center.x - w / 2
        anchor.center.x < room.width / 2 -> anchor.left
        else -> anchor.right - w
    }.coerceIn(edge, maxOf(edge, room.width - w - edge))
    val low = room.height - h - edge
    val over = anchor.top - gap - h
    val under = anchor.bottom + gap
    val y = if (above && over >= edge) over else if (under <= low) under else if (over >= edge) over else null
    if (y != null) return IntRect(IntOffset(x, y), IntSize(w, h))
    val right = room.width - edge - anchor.right - gap
    val left = anchor.left - gap - edge
    val side = minOf(w, maxOf(left, right))
    if (side < least) return IntRect(IntOffset(x, maxOf(edge, low)), IntSize(w, h))
    return IntRect(IntOffset(if (right >= left) anchor.right + gap else anchor.left - gap - side, (anchor.center.y - h / 2).coerceIn(edge, maxOf(edge, low))), IntSize(side, h))
}

/**
 * 从 [anchor]（面板内的像素坐标）里长出来的一层。潮汐用水颈连着原来那一格，经典是旁边的一块板。
 * [above] 优先放在上方，[centered] 与原格居中对齐，位置由 [popupPlace] 决定。[held] 重画原格的内容，点外面关闭。
 * [scene] 是后面的画面，在轮廓里糊着透出来。已经整页变糊的面板不用传。
 */
@Composable
internal fun GlassPopup(
    anchor: Rect, onDismiss: () -> Unit, above: Boolean = false, centered: Boolean = false, veil: Float = .18f,
    scene: PopupScene? = null, held: @Composable () -> Unit = {}, content: @Composable () -> Unit,
) {
    val plates = plates()
    val shape = remember(plates) { FusedShape(1.7f * plates.unit) }
    val grow = remember { Animatable(if (plates.moving) 0f else 1f) }
    var box by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(Unit) { grow.animateTo(1f, if (plates.tidal) spring(.70f, 420f) else spring(.92f, 900f)) }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } }.drawBehind {
            drawRect(if (plates.dark) Color.Black else Color.White, alpha = veil * grow.value.coerceIn(0f, 1f))
            if (box.isEmpty) return@drawBehind
            val canvas = drawContext.canvas.nativeCanvas
            val u = plates.unit
            val p = grow.value
            val soft = Build.VERSION.SDK_INT >= 31
            val strength = if (!soft) .95f else if (plates.tidal) (if (plates.dark) .46f else .52f) else if (plates.dark) .72f else .78f
            val behind = scene?.soft?.takeIf { soft }
            if (!plates.tidal) {
                plates.slab(canvas, anchor.left, anchor.top, anchor.width, anchor.height, 12f * u, strength)
                val s = .92f + .08f * p
                if (behind != null) {
                    val at = Rect(box.center.x - box.width / 2 * s, box.center.y - box.height / 2 * s, box.center.x + box.width / 2 * s, box.center.y + box.height / 2 * s)
                    clipPath(Path().apply { addRoundRect(RoundRect(at, CornerRadius(12f * u))) }) { behind.alpha = p.coerceIn(0f, 1f); drawLayer(behind) }
                }
                plates.slab(canvas, box.center.x - box.width / 2 * s, box.center.y - box.height / 2 * s, box.width * s, box.height * s, 12f * u, strength, opacity = p.coerceIn(0f, 1f), lift = 3f)
                return@drawBehind
            }
            // 新的一滴从原来那一格的中心鼓出来，长到自己的位置。
            val w = anchor.width * .5f * (1f - p) + box.width * p
            val h = anchor.height * .5f * (1f - p) + box.height * p
            val x = anchor.center.x + (box.center.x - anchor.center.x) * p
            val y = anchor.center.y + (box.center.y - anchor.center.y) * p
            val drops = listOf(
                Drop(x - w / 2, y - h / 2, w, h, minOf(28f * u, w / 2, h / 2)),
                Drop(anchor.left, anchor.top, anchor.width, anchor.height, minOf(24f * u, anchor.width / 2, anchor.height / 2), 42f * u),
            )
            val outline = shape.of(drops, u)
            if (behind != null) clipPath(outline.asComposePath()) { behind.alpha = 1f; drawLayer(behind) }
            plates.water(canvas, outline, drops, clear = if (soft) .5f else 0f, strength = strength, lift = 2)
        },
    ) {
        Box(Modifier.layout { measurable, _ ->
            val p = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(anchor.width.roundToInt(), anchor.height.roundToInt()))
            layout(p.width, p.height) { p.place(anchor.left.roundToInt(), anchor.top.roundToInt()) }
        }) { if (!box.overlaps(anchor)) held() }
        Box(
            Modifier.layout { measurable, room ->
                val edge = 8.dp.roundToPx()
                val size = IntSize(room.maxWidth, room.maxHeight)
                val width = minOf(measurable.maxIntrinsicWidth(size.height), size.width - 2 * edge)
                val at = popupPlace(anchor.roundToIntRect(), width, measurable.maxIntrinsicHeight(width), size, edge, 9.dp.roundToPx(), above, centered, POPUP_LEAST.dp.roundToPx())
                val p = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(at.width, at.height))
                layout(size.width, size.height) {
                    box = at.toRect()
                    p.place(at.left, at.top)
                }
            }.graphicsLayer { alpha = ((grow.value - .4f) / .5f).coerceIn(0f, 1f) }.pointerInput(Unit) { detectTapGestures { } },
        ) { content() }
    }
}

/** 弹出层放在原格旁边时至少这么宽，单位 dp。 */
private const val POPUP_LEAST = 140

/** 长按菜单的一行。 */
internal class MenuRow(val label: String, @param:DrawableRes val icon: Int, val danger: Boolean = false, val onClick: () -> Unit)

/** 长按菜单。第一行是主要动作，每行不低于面板的触摸高度，放不下时滚动。 */
@Composable
internal fun PanelMenu(anchor: Rect, rows: List<MenuRow>, onDismiss: () -> Unit, held: @Composable () -> Unit = {}) {
    val plates = plates()
    GlassPopup(anchor, onDismiss, held = held) {
        Column(Modifier.width(dimensionResource(R.dimen.panel_menu_width)).padding(6.dp).verticalScroll(rememberScrollState())) {
            rows.forEachIndexed { i, row ->
                val main = i == 0
                val ink = if (row.danger) Color(plates.danger) else if (main) faceInk(Face.MAIN) else Color(plates.ink)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = dimensionResource(R.dimen.panel_touch)).drawBehind {
                        val u = plates.unit
                        if (!main && i < rows.lastIndex && !plates.tidal) plates.rule(drawContext.canvas.nativeCanvas, 10f * u, size.height, size.width - 20f * u, 0f)
                    }.bareCell(main, onClick = row.onClick).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassIcon(row.icon, ink, 20.dp)
                    Text(row.label, fontSize = 16.sp, color = ink, fontWeight = if (main) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
    }
}
