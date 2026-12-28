/**
 * [INPUT]: 依赖 Fusion 的水滴轮廓、CellArt 存的图片和调用方给出的底色、字色、强调色。
 * [OUTPUT]: GlassPlates 绘制潮汐的水滴、膜壁、彩珠，以及经典的整板、发丝线和选中格。Joins 说明一格和哪几边的邻居相接。
 * [POS]: 两套玻璃的共用画笔。工具栏、面板和设置页只决定形状，不各自调光。
 *   潮汐水滴和彩珠的边是水色光，不用白；经典的整板保留白边。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.floor

/** 一格的四边各有没有相接的邻居。潮汐在相接处长出水颈，经典画发丝线。 */
internal data class Joins(
    val left: Boolean = false, val up: Boolean = false, val right: Boolean = false, val down: Boolean = false,
    /** 自己占满两列，上面是并排的两格。 */
    val split: Boolean = false,
    /** 自己是并排两格之一，下面一格占满两列。 */
    val wide: Boolean = false,
) {
    companion object {
        val NONE = Joins()

        /** 按行排满的网格里第 [i] 格的邻居。 */
        fun grid(i: Int, count: Int, columns: Int) = Joins(
            left = i % columns > 0, up = i >= columns,
            right = i % columns < columns - 1 && i + 1 < count, down = i + columns < count,
        )
    }
}

/**
 * 经典是平整的玻璃板：小圆角、发丝线、选中格描边加下划线。
 * 潮汐是水：每格一颗水滴，边缘厚、中间透，选中是鼓起来的彩色水滴。
 * 每个视图各有一份，画笔和渐变按尺寸缓存。
 */
internal class GlassPlates(
    val tidal: Boolean, val dark: Boolean, val unit: Float, val ink: Int, val accent: Int, val onAccent: Int,
    private val face: Int, private val pressed: Int,
    /** 下面垫着用户的背景图片。面色加实，字才看得清。 */
    val solid: Boolean = false,
    /** 静止的格子存成图片重复用。设置页的长列表靠它滚动不卡，键盘面板的格子大小多变，不存。 */
    keep: Boolean = false,
) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shades = HashMap<Long, Shader>()
    private val art = if (keep && tidal) CellArt(unit, GlassPlates(tidal, dark, unit, ink, accent, onAccent, face, pressed, solid)) else null
    private val shade = if (tidal) (if (dark) 0xFF010812 else 0xFF0D3A5C).toInt() else (if (dark) 0xFF02040A else 0xFF152C53).toInt()
    /** 边上的光。潮汐是水折过来的浅水色，不用白；经典保留白边。 */
    private val edge = if (tidal) (if (dark) WATER_EDGE_DARK else WATER_EDGE_LIGHT) else Color.WHITE
    /** 潮汐浅色下水色比白更重，外轮廓那一道减弱。 */
    private val outline = if (tidal && !dark) WATER_OUTLINE_LIGHT else 1f

    /** 删除一类动作的字色。 */
    val danger = (if (dark) 0xFFFF7A8A else 0xFFD3344B).toInt()

    /** 填满一块面用的强调色。潮汐在浅色下提亮，水滴才透光。文字和图标仍用 [accent]。 */
    val flow = if (tidal && !dark) shift(accent) { it[2] = (it[2] + .075f).coerceAtMost(.5f) } else accent

    /** 开关和滑杆里的颜色，明暗两套亮度相近，白色滑块压在上面都看得清。 */
    val fluid = shift(accent) {
        if (it[1] > .15f) it[1] = .82f
        it[2] = if (tidal) .38f else .60f
    }

    /** 按色相、饱和度、亮度微调一种颜色。 */
    private inline fun shift(color: Int, change: (FloatArray) -> Unit): Int = FloatArray(3).let { hsl ->
        ColorUtils.colorToHSL(color, hsl)
        change(hsl)
        ColorUtils.HSLToColor(hsl)
    }

    /** 系统允许动画。关闭时形体不动，按下只变明暗。 */
    val moving: Boolean get() = ValueAnimator.areAnimatorsEnabled()

    /** 开关、滑杆和分段的画法，用到时才创建。 */
    val parts by lazy { GlassParts(this) }

    /** 面色的常态浓度。 */
    val rest = if (solid) .84f else if (tidal) (if (dark) .36f else .44f) else (if (dark) .48f else .62f)

    /** 透明一端保持原色，渐变末尾不发灰。 */
    private fun fade(color: Int, height: Float, from: Float, to: Float = 0f): Shader {
        val h = height.toInt().coerceAtLeast(1)
        val key = (color.toLong() shl 32) xor (h.toLong() shl 14) xor (from * 100).toLong() xor ((to * 100).toLong() shl 7)
        if (shades.size > CACHE) shades.clear()
        return shades.getOrPut(key) {
            LinearGradient(0f, 0f, 0f, h.toFloat(), ColorUtils.setAlphaComponent(color, (from * 255).toInt()),
                ColorUtils.setAlphaComponent(color, (to * 255).toInt()), Shader.TileMode.CLAMP)
        }
    }

    private fun stroke(canvas: Canvas, path: Path, width: Float, color: Int, alpha: Float) {
        line.strokeWidth = width * unit
        line.color = ColorUtils.setAlphaComponent(color, (alpha * 255).toInt().coerceIn(0, 255))
        canvas.drawPath(path, line)
    }

    /**
     * 画一片水。[path] 是 [drops] 粘连后的轮廓，[clear] 从常态的 0 到按下时最通透的 1。
     * [tint] 给出彩色的水，[strength] 覆盖常态浓度，[opacity] 整体淡入淡出，[lift] 越大离底面越高。
     * [rim] 是边上白光的强弱，调小后边缘靠折射和阴影分开，不再有一圈白线。
     */
    fun water(canvas: Canvas, path: Path, drops: List<Drop>, clear: Float = 0f, tint: Int = face, strength: Float = rest, opacity: Float = 1f, lit: Int = drops.size, lift: Int = 0, rim: Float = 1f) {
        for (i in lift downTo 1) canvas.withTranslation(0f, (1.6f + 1.5f * i) * unit) { stroke(this, path, 3.4f + 3.2f * i, shade, (if (dark) .12f else .07f) * opacity) }
        canvas.withTranslation(0f, (1.6f + clear) * unit) {
            stroke(this, path, 3.4f, shade, (if (dark) .20f else .12f) * opacity)
            stroke(this, path, 1.6f, shade, (if (dark) .26f else .18f) * opacity)
        }
        fill.color = ColorUtils.setAlphaComponent(tint, ((strength + (CLEAR - strength) * clear) * opacity * 255).toInt().coerceIn(0, 255))
        canvas.drawPath(path, fill)
        canvas.withClip(path) {
            // 边缘越厚越亮，中间保持透明。
            val glow = (if (dark) .10f else .24f) * (1f + clear * .15f) * opacity * rim
            stroke(this, path, 8f, edge, glow * .42f)
            stroke(this, path, 3.6f, edge, glow)
            light.alpha = (255 * opacity).toInt()
            for (i in 0 until minOf(lit, drops.size)) {
                val d = drops[i]
                withTranslation(d.x, d.y) {
                    light.shader = fade(Color.WHITE, d.h * .52f, if (dark) .10f else .34f)
                    drawRect(0f, 0f, d.w, d.h * .52f, light)
                }
                withTranslation(d.x, d.bottom - d.h * .34f) {
                    light.shader = fade(Color.WHITE, d.h * .34f, 0f, (if (dark) .07f else .26f) + clear * .1f)
                    drawRect(0f, 0f, d.w, d.h * .34f, light)
                }
            }
        }
        stroke(canvas, path, 1f, edge, (if (dark) .42f + clear * .3f else .92f) * outline * opacity * rim)
    }

    /** 膜壁：轮廓里面两层柔和的水色，中间略透，像细胞外面那层膜。[amount] 是绷紧的程度，越紧越清楚。 */
    fun wall(canvas: Canvas, path: Path, amount: Float) {
        val color = (if (dark) 0xFF6BE6DB else 0xFF0D8599).toInt()
        canvas.withClip(path) {
            // 浅色的水面亮，同样的深青看起来更重，减半。
            val ink = if (dark) amount else amount * .5f
            stroke(this, path, 9f, color, .16f * ink)
            stroke(this, path, 7f, color, .10f * ink)
            stroke(this, path, 3f, color, .40f * ink)
        }
    }

    /** 画一颗彩色水滴：从浅到深再变浅，顶上一弯反光。选中的一格和每个工具的彩球都用它。[rim] 是边上白光的强弱，拖着尾巴时调到 0。 */
    fun ball(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, opacity: Float = 1f, rim: Float = 1f) {
        if (w <= 0f || h <= 0f) return
        val corner = minOf(r, w / 2, h / 2)
        canvas.withTranslation(x, y) {
            for (i in 3 downTo 1) {
                fill.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(color, shade, .5f), ((if (dark) 26 else 17) * opacity).toInt())
                val out = i * unit * .9f
                drawRoundRect(-out * .6f, unit, w + out * .6f, h + out + unit * .6f, corner + out, corner + out, fill)
            }
            fill.color = ColorUtils.setAlphaComponent(color, (opacity * 226).toInt())
            drawRoundRect(0f, 0f, w, h, corner, corner, fill)
            light.alpha = (opacity * 255).toInt()
            light.shader = fade(Color.WHITE, h * .46f, .34f)
            drawRoundRect(0f, 0f, w, h, corner, corner, light)
            withTranslation(0f, h * .5f) {
                light.shader = fade(Color.WHITE, h * .5f, 0f, .36f)
                drawRoundRect(0f, -h * .5f, w, h * .5f, corner, corner, light)
            }
            withTranslation(0f, h * .08f) {
                light.shader = fade(Color.WHITE, h * .32f, .58f)
                val side = minOf(corner * .5f, w * .16f)
                drawRoundRect(side, 0f, w - side, h * .32f, h * .16f, h * .16f, light)
            }
            line.strokeWidth = unit * .9f
            line.color = ColorUtils.setAlphaComponent(edge, (opacity * rim * outline * 190).toInt())
            val edge = unit * .45f
            drawRoundRect(edge, edge, w - edge, h - edge, corner, corner, line)
        }
    }

    /** 画一块平整的玻璃板。[tint] 与 [strength] 用于面板以外更实的底，[lift] 越大离底面越高。 */
    fun slab(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, strength: Float = rest, tint: Int = face, opacity: Float = 1f, lift: Float = 1f) {
        if (w <= 0f || h <= 0f) return
        val u = unit
        line.color = ColorUtils.setAlphaComponent(shade, ((if (dark) 92 else 34) * opacity / lift).toInt())
        for (i in 1..lift.toInt()) {
            line.strokeWidth = (1.7f + (i - 1) * 2f) * u
            canvas.drawRoundRect(x + u * .4f, y + 1.3f * i * u, x + w - u * .4f, y + h + .9f * i * u, r, r, line)
        }
        fill.color = ColorUtils.setAlphaComponent(tint, (strength * opacity * 255).toInt())
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, fill)
        canvas.withTranslation(x, y) {
            light.shader = fade(Color.WHITE, minOf(h, 60f * u) * .6f, if (dark) .06f else .36f)
            light.alpha = (255 * opacity).toInt()
            drawRoundRect(0f, 0f, w, h, r, r, light)
        }
        line.strokeWidth = .6f * u
        line.color = ColorUtils.setAlphaComponent(if (dark) Color.WHITE else 0xFF28376E.toInt(), ((if (dark) 40 else 42) * opacity).toInt())
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, line)
        line.strokeWidth = .9f * u
        line.color = ColorUtils.setAlphaComponent(edge, ((if (dark) 46 else 235) * outline * opacity).toInt())
        canvas.drawRoundRect(x + .7f * u, y + .7f * u, x + w - .7f * u, y + h - .7f * u, r - .7f * u, r - .7f * u, line)
    }

    /** 画一条发丝线。竖线给高度，横线给宽度，另一边传 0。 */
    fun rule(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        fill.color = ColorUtils.setAlphaComponent(ink, if (dark) 38 else 30)
        val thin = .7f * unit
        canvas.drawRect(x, y, x + if (w > 0f) w else thin, y + if (h > 0f) h else thin, fill)
    }

    /** 经典的选中格：浅色底、描边，[bar] 为真时在下沿加一道短横线，[round] 是以 dp 计的圆角。 */
    fun mark(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, bar: Boolean = true, opacity: Float = 1f, round: Float = 8f) {
        val r = round * unit
        fill.color = ColorUtils.setAlphaComponent(accent, ((if (dark) 61 else 34) * opacity).toInt())
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, fill)
        line.strokeWidth = .9f * unit
        line.color = ColorUtils.setAlphaComponent(accent, (106 * opacity).toInt())
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, line)
        if (!bar) return
        fill.color = ColorUtils.setAlphaComponent(accent, (255 * opacity).toInt())
        val half = 8f * unit
        canvas.drawRoundRect(x + w / 2 - half, y + h - 3.6f * unit, x + w / 2 + half, y + h - 1.4f * unit, unit, unit, fill)
    }

    /** 经典按下的一格：格子里压下去的小方板。 */
    fun dent(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, depth: Float) {
        if (depth <= 0f) return
        val inset = 4f * unit
        slab(canvas, x + inset, y + inset, w - 2 * inset, h - 2 * inset, 8f * unit, if (dark) .26f else .30f, pressed, depth.coerceIn(0f, 1f))
    }

    /**
     * 画网格里的一格，只负责自己的地盘。邻居在 [joins] 里，[gap] 是两格之间的空隙。
     * 潮汐每格画半截水颈，邻居画另外半截。滚动列表里的格子因此不需要知道彼此的位置。
     * [gap] 取整像素，两截水颈才不会在中间露出一条细缝。
     */
    fun cell(canvas: Canvas, shape: FusedShape, w: Float, h: Float, joins: Joins, gap: Float, radius: Float, neck: Float, depth: Float = 0f, strength: Float = rest) {
        val kept = if (depth <= 0f) art?.draw(canvas, w, h, joins, gap, radius, neck, strength) else null
        if (kept != CellArt.Answer.SHOWN) pour(canvas, shape, w, h, joins, gap, radius, neck, depth, strength, plain = kept == CellArt.Answer.COMING)
    }

    /** 真正画出一格。参数与 [cell] 相同。[plain] 只铺颜色不描边，图片画好之前先垫一两帧。 */
    internal fun pour(
        canvas: Canvas, shape: FusedShape, w: Float, h: Float, joins: Joins, gap: Float, radius: Float, neck: Float, depth: Float, strength: Float, plain: Boolean = false,
    ) {
        val far = 14f * unit
        // 前一格画到缝的后半，后一格从这里接着画，合起来正好是一条缝。
        val before = floor(gap / 2)
        val after = gap - before
        val x0 = if (joins.left) -before else -far
        val y0 = if (joins.up) -before else -far
        val x1 = w + if (joins.right) after else far
        val y1 = h + if (joins.down) after else far
        if (!tidal) {
            val r = minOf(radius, w / 2, h / 2)
            val over = r + 3f * unit
            canvas.withClip(x0, y0, x1, y1) {
                val left = if (joins.left) -over else 0f
                val top = if (joins.up) -over else 0f
                slab(this, left, top, w - left + if (joins.right) over else 0f, h - top + if (joins.down) over else 0f, r, strength)
            }
            if (joins.right) rule(canvas, w - .35f * unit, 0f, 0f, h)
            if (joins.down) rule(canvas, 0f, h - .35f * unit, w, 0f)
            dent(canvas, 0f, 0f, w, h, depth)
            return
        }
        // 按下时压扁并向两侧鼓开，水颈仍然连着邻居。
        val out = if (moving) 3f * unit * depth else 0f
        val self = Drop(-out, out, w + 2 * out, h - 1.7f * out, radius)
        val drops = ArrayList<Drop>(9).apply {
            add(self)
            val reach = 60f * unit
            val sideW = minOf(w, reach)
            val sideH = minOf(h, reach)
            if (joins.up && joins.split) ((w - gap) / 2).let { half ->
                add(Drop(0f, -gap - sideH, half, sideH, radius))
                add(Drop(half + gap, -gap - sideH, half, sideH, radius))
            } else if (joins.up) add(Drop(0f, -gap - sideH, w, sideH, radius))
            if (joins.down && joins.wide) add(Drop(if (joins.left) -w - gap else 0f, h + gap, 2 * w + gap, sideH, radius))
            else if (joins.down) add(Drop(0f, h + gap, w, sideH, radius))
            if (joins.left) add(Drop(-gap - sideW, 0f, sideW, h, radius))
            if (joins.right) add(Drop(w + gap, 0f, sideW, h, radius))
            if (joins.up && joins.left) add(Drop(-gap - sideW, -gap - sideH, sideW, sideH, radius))
            if (joins.up && joins.right) add(Drop(w + gap, -gap - sideH, sideW, sideH, radius))
            if (joins.down && joins.left && !joins.wide) add(Drop(-gap - sideW, h + gap, sideW, sideH, radius))
            if (joins.down && joins.right && !joins.wide) add(Drop(w + gap, h + gap, sideW, sideH, radius))
        }
        // 只算裁剪区附近的轮廓，邻居露出来的一小截就够了。
        val margin = 6f * unit
        val path = shape.of(drops, neck, RectF(x0 - margin, y0 - margin, x1 + margin, y1 + margin))
        canvas.withClip(x0, y0, x1, y1) {
            if (plain) {
                fill.color = ColorUtils.setAlphaComponent(face, (strength * 255).toInt())
                drawPath(path, fill)
            } else water(this, path, drops, depth.coerceIn(0f, 1f), strength = strength, lit = 1)
        }
    }

    /** 按下的清水滴。[depth] 为 0 时与 [w]、[h] 等大，压到底时变扁变宽。 */
    fun squash(canvas: Canvas, shape: FusedShape, cx: Float, cy: Float, w: Float, h: Float, depth: Float, opacity: Float = 1f) {
        val dw = w * (1f + .10f * depth)
        val dh = h * (1f - .14f * depth)
        val drops = listOf(Drop(cx - dw / 2, cy - dh / 2 + unit * depth, dw, dh, dh / 2))
        water(canvas, shape.of(drops, unit), drops, 1f, opacity = opacity)
    }

    private companion object {
        /** 按到底时剩下的面色浓度。 */
        const val CLEAR = .10f
        /** 潮汐边上的水色光。 */
        const val WATER_EDGE_LIGHT = 0xFF6CC3D6.toInt()
        const val WATER_EDGE_DARK = 0xFF8FE3EE.toInt()
        const val WATER_OUTLINE_LIGHT = .6f
        const val CACHE = 96
    }
}
