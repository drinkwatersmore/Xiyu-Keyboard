/**
 * [INPUT]: 依赖 KeyboardColors 的键面背景、GlassPlates 的材质与 Compose 按压状态。
 * [OUTPUT]: panelGlass 铺背景，键盘位置上的面板把背景铺到导航条下面（panelUnderBar）。glassCell 画一格玻璃并处理点击。bareCell 只在按下或作为主要动作时显形，用于菜单行和悬在板下的按钮。LocalPlates、Face 和 panelGap 供面板与设置页取色和留缝。
 * [POS]: 键盘面板与设置页的格子都从这里取形状。经典共用一块板，潮汐一格一滴并互相粘连。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.R

/** 设置页提供自己的画笔。键盘面板不提供，使用当前键盘主题的一套。 */
internal val LocalPlates = staticCompositionLocalOf<GlassPlates?> { null }

/** 当前界面的画笔。 */
@Composable
internal fun plates(): GlassPlates = LocalPlates.current ?: KeyboardColors.plates(LocalContext.current)

/** 面板里相邻两格的距离。潮汐留出水颈，经典共用一条发丝线。 */
internal val panelGap: Dp
    @Composable get() = if (plates().tidal) 6.dp else 0.dp

/**
 * 系统导航条压在面板下面的高度，像素。面板打开时由 KotomoService 按窗口 inset 设好，
 * 面板把背景画到这一段，内容停在它上面，和主键盘一样铺到屏幕底。
 */
internal val panelUnderBar = mutableIntStateOf(0)

/**
 * 面板用静态背景。控件下的光幕降到低对比度，避免干扰小字。
 * Inputs: [reach] 为真时（键盘位置上的面板）背景盖住下面的导航条，内容在它上面留出 [panelUnderBar]；
 * 挂在候选栏上方的翻译卡片传 false。
 */
@Composable
internal fun Modifier.panelGlass(reach: Boolean = true): Modifier {
    val context = LocalContext.current
    val material = remember(context, KeyboardColors.theme) { KeyboardColors.keyMaterial(context) }
    val ground = kbColor(R.color.kb_background)
    val under = if (reach) with(LocalDensity.current) { panelUnderBar.intValue.toDp() } else 0.dp
    return drawBehind {
        if (KeyboardColors.background == null) drawRect(ground)
        if (material?.flows == true) {
            material.drawBackground(drawContext.canvas.nativeCanvas, size.width, size.height)
            drawRect(ground, alpha = if (material.tidal) .2f else .28f)
        }
    }.padding(bottom = under)
}

/** 一格的角色：普通、选中，或一组里的主要动作。 */
internal enum class Face { PLAIN, CHOSEN, MAIN }

/** [face] 上的字色。潮汐的彩珠用反白，经典的浅底用强调色。 */
@Composable
internal fun faceInk(face: Face): Color = plates().let { Color(if (face == Face.PLAIN) it.ink else if (it.tidal) it.onAccent else it.accent) }

/** 按下快，松手时经典短促回弹，潮汐慢慢回稳。 */
internal fun pressSpring(tidal: Boolean): AnimationSpec<Float> = if (tidal) spring(.62f, 420f) else spring(.56f, 960f)

/**
 * 把内容放进一格玻璃。[joins] 是相接的邻居，两格之间的距离必须等于 [panelGap]。
 * [hue] 给出彩球的颜色，用于工具图标。[neck] 越大越容易粘连。[onClick] 为空时只画底。
 * [source] 让整格一起响应触摸，而玻璃只占其中一部分。
 * 形变只作用于绘制，点击热区不动。
 */
@Composable
internal fun Modifier.glassCell(
    joins: Joins = Joins.NONE, face: Face = Face.PLAIN, round: Dp = 24.dp, hue: Color? = null,
    neck: Dp = 25.dp, source: MutableInteractionSource? = null, longLabel: String? = null, onLong: (() -> Unit)? = null, onClick: (() -> Unit)? = null,
): Modifier {
    val plates = plates()
    val gap = panelGap
    val shape = remember(plates) { FusedShape(1.6f * plates.unit) }
    val touch = source ?: remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    // 按下高亮的开关只管键盘，设置页始终有反馈。
    val answers = LocalPlates.current != null || KeyboardColors.pressHighlight
    val depth = animateFloatAsState(if (pressed && answers) 1f else 0f, if (pressed) spring(1f, 1500f) else pressSpring(plates.tidal), label = "press")
    val on = animateFloatAsState(if (face == Face.PLAIN) 0f else 1f, pressSpring(plates.tidal), label = "chosen")
    val tap = if (onClick == null) Modifier else Modifier.combinedClickable(touch, null, onLongClickLabel = longLabel, onLongClick = onLong, onClick = onClick)
    return then(tap).drawBehind {
        val canvas = drawContext.canvas.nativeCanvas
        val d = depth.value
        val lit = on.value
        val w = size.width
        val h = size.height
        val u = plates.unit
        if (hue == null) {
            val corner = minOf(round.toPx() * if (plates.tidal) 1f else CLASSIC_ROUND, h / 2)
            plates.cell(canvas, shape, w, h, joins, gap.roundToPx().toFloat(), corner, neck.toPx(), if (lit > .5f && plates.tidal) 0f else d)
        }
        when {
            hue != null -> ball(plates, shape, w, h, hue, d)
            lit <= 0f -> Unit
            // 彩珠压扁时向两侧鼓开，颜色变浅。
            plates.tidal -> {
                val s = .72f + .28f * lit
                val bw = (w - 2f * u) * s * (1f + .03f * d)
                val bh = (h + 3f * u) * s * (1f - .13f * d)
                plates.ball(canvas, (w - bw) / 2, (h - bh) / 2, bw, bh, bh / 2, plates.flow, (lit * (1f - .3f * d)).coerceIn(0f, 1f))
            }
            face == Face.CHOSEN || lit < 1f -> plates.mark(canvas, 4 * u, 4 * u, w - 8 * u, h - 8 * u, opacity = lit.coerceIn(0f, 1f))
        }
    }.graphicsLayer {
        val d = if (plates.moving) depth.value else 0f
        scaleX = 1f + d * if (plates.tidal) .04f else -.045f
        scaleY = 1f - d * if (plates.tidal) .08f else .045f
    }
}

/** 没有自己底色的一格，按下才显形。[main] 是主要动作，常亮。[pad] 是彩珠上下留出的空。[onClick] 为空时只画。 */
@Composable
internal fun Modifier.bareCell(main: Boolean = false, pad: Dp = 3.dp, onLong: (() -> Unit)? = null, onClick: (() -> Unit)?): Modifier {
    val plates = plates()
    val shape = remember(plates) { FusedShape(1.6f * plates.unit) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val depth = animateFloatAsState(if (pressed) 1f else 0f, if (pressed) spring(1f, 1500f) else pressSpring(plates.tidal), label = "row")
    val tap = if (onClick == null) Modifier else Modifier.combinedClickable(source, null, onLongClick = onLong, onClick = onClick)
    return then(tap).drawBehind {
        val canvas = drawContext.canvas.nativeCanvas
        val d = depth.value.coerceIn(0f, 1f)
        val u = plates.unit
        val w = size.width
        val h = size.height
        when {
            main && plates.tidal -> plates.ball(canvas, 0f, pad.toPx(), w, h - 2f * pad.toPx(), h / 2, plates.flow, 1f - .35f * d)
            main -> plates.mark(canvas, 3f * u, 3f * u, w - 6f * u, h - 6f * u, bar = false, opacity = 1f + .6f * d)
            d > 0f && plates.tidal -> plates.squash(canvas, shape, w / 2, h / 2, w * .9f, h - 4f * u, d, d)
            d > 0f -> plates.dent(canvas, -4f * u, -2f * u, w + 8f * u, h + 4f * u, d)
        }
    }
}

/** 工具的彩球。按下时褪成清水滴，只留一点颜色。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.ball(plates: GlassPlates, shape: FusedShape, w: Float, h: Float, hue: Color, depth: Float) {
    val canvas = drawContext.canvas.nativeCanvas
    val d = minOf(w, h)
    val color = android.graphics.Color.rgb((hue.red * 255).toInt(), (hue.green * 255).toInt(), (hue.blue * 255).toInt())
    if (depth < 1f) plates.ball(canvas, (w - d) / 2, (h - d) / 2, d, d, d / 2, color, (1f - depth).coerceIn(0f, 1f))
    if (depth <= 0f) return
    val bw = d * (1f + .3f * depth)
    val bh = d * (1f - .12f * depth)
    val drops = listOf(Drop((w - bw) / 2, (h - bh) / 2 + 2 * plates.unit * depth, bw, bh, bh / 2))
    plates.water(canvas, shape.of(drops, plates.unit), drops, .8f, color, .3f, depth.coerceIn(0f, 1f))
}

/** 经典的圆角是潮汐的这么多。 */
private const val CLASSIC_ROUND = .58f

