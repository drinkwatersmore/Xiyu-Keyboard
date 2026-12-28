/**
 * [INPUT]: 依赖 GlassPlates 的材质和 Fusion 的粘连轮廓。接收控件的进度和按住的程度。
 * [OUTPUT]: GlassParts 绘制凹槽、开关、滑杆、分段滑块、多选块、进度条和图标底。
 * [POS]: 设置页与键盘面板的控件共用这一份画法。手势和无障碍语义留在各自的 Compose 控件里。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation

/** 经典控件偏方，滑块是白色小方板。潮汐控件是水管和水滴，按住时压扁并拖出尾巴。 */
internal class GlassParts(private val plates: GlassPlates) {
    private val unit = plates.unit
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val flow = plates.fluid
    private val sea = ColorUtils.blendARGB(flow, 0xFF7DF3E4.toInt(), .5f)

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** 画控件的凹槽。[depth] 越大颜色越深。 */
    fun groove(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, depth: Float = 1f) {
        fill.color = if (plates.dark) ColorUtils.setAlphaComponent(Color.WHITE, (38 * depth).toInt())
        else ColorUtils.setAlphaComponent(if (plates.tidal) 0xFF0C3C60.toInt() else 0xFF3C465F.toInt(), ((if (plates.tidal) 43 else 38) * depth).toInt())
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, fill)
    }

    /** 画管子里的水：从浅到深，上沿一道反光。 */
    private fun tube(canvas: Canvas, x: Float, y: Float, width: Float, h: Float, opacity: Float = 1f) {
        val w = width.coerceAtLeast(h)
        canvas.withTranslation(x, y) {
            tint.shader = LinearGradient(0f, 0f, w, 0f, sea, flow, Shader.TileMode.CLAMP)
            tint.alpha = (255 * opacity).toInt()
            drawRoundRect(0f, 0f, w, h, h / 2, h / 2, tint)
            fill.color = ColorUtils.setAlphaComponent(Color.WHITE, (107 * opacity).toInt())
            drawRoundRect(h * .3f, h * .14f, w - h * .3f, h * .4f, h * .13f, h * .13f, fill)
        }
    }

    /** 经典的滑块。[held] 从实心白板变成抬起的透明方板。 */
    private fun plate(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, r: Float, held: Float) {
        val solid = if (plates.dark) 0xFFE9ECF5.toInt() else Color.WHITE
        plates.slab(canvas, cx - w / 2, cy - h / 2, w, h, r, mix(.97f, if (plates.dark) .22f else .34f, held), solid, lift = 1f + 2f * held)
    }

    /** 潮汐的滑块。[held] 从半透的圆水珠变成压扁的清水滴。 */
    private fun drop(canvas: Canvas, shape: FusedShape, drops: List<Drop>, neck: Float, held: Float) {
        plates.water(canvas, shape.of(drops, neck), drops, held * .7f, Color.WHITE, mix(if (plates.dark) .62f else .72f, .2f, held), lit = 1)
    }

    /** 开关，画在 [WIDTH]×[HEIGHT] dp 里。[on] 是滑块的进度，[held] 是按住的程度。 */
    fun toggle(canvas: Canvas, shape: FusedShape, on: Float, held: Float) {
        val u = unit
        val cy = HEIGHT / 2 * u
        val at = on.coerceIn(0f, 1f)
        if (!plates.tidal) {
            groove(canvas, 6 * u, 0f, 54 * u, 28 * u, 8.5f * u, 1.15f * (1f - at))
            fill.color = ColorUtils.setAlphaComponent(flow, (255 * at).toInt())
            canvas.drawRoundRect(6 * u, 0f, 60 * u, 28 * u, 8.5f * u, 8.5f * u, fill)
            val w = mix(27f, 36f, held) * u
            val h = mix(23f, 33f, held) * u
            val low = 8.5f * u + w / 2 - 5 * u * held
            val high = 57.5f * u - w / 2 + 5 * u * held
            plate(canvas, low + (high - low) * on, cy, w, h, mix(6.5f, 9f, held) * u, held)
            return
        }
        groove(canvas, 5 * u, cy - 10 * u, 53 * u, 20 * u, 10 * u, 1.1f)
        val cx = (17f + 29f * on) * u
        if (at > 0f) tube(canvas, 5 * u, cy - 10 * u, cx + 12 * u * at - 5 * u, 20 * u, at)
        val r = 15.5f * u
        val w = mix(2 * r, 42f * u, held)
        val h = mix(2 * r, 29f * u, held)
        val drops = ArrayList<Drop>(2)
        drops += Drop(cx - w / 2 + mix(2f, -2f, at) * u * held, cy - h / 2, w, h, h / 2)
        // 尾巴留在滑块要去的那一侧。
        if (held > .05f) (17f * u * held).let { b -> drops += Drop(cx + mix(26f, -26f, at) * u * held - b / 2, cy - b / 2, b, b, b / 2, 30f * u) }
        drop(canvas, shape, drops, u, held)
    }

    /**
     * 滑杆，画满 [w]×[h]。返回按住时潮汐从滑块里拉出的那一滴，没有时返回 null。
     * 数值由调用方写在那一滴上，[tag] 是数值的宽度。
     */
    fun slider(canvas: Canvas, shape: FusedShape, w: Float, h: Float, share: Float, held: Float, tag: Float = 0f): Drop? {
        val u = unit
        val cy = h / 2
        val cx = knobAt(w, share)
        if (!plates.tidal) {
            groove(canvas, 0f, cy - 2 * u, w, 4 * u, 2 * u, 1.1f)
            fill.color = flow
            canvas.drawRoundRect(0f, cy - 2 * u, cx, cy + 2 * u, 2 * u, 2 * u, fill)
            plate(canvas, cx, cy, mix(20f, 32f, held) * u, mix(26f, 34f, held) * u, mix(6.5f, 9f, held) * u, held)
            return null
        }
        groove(canvas, 0f, cy - 6.5f * u, w, 13 * u, 6.5f * u)
        tube(canvas, 0f, cy - 6.5f * u, cx, 13 * u)
        val kw = mix(29f, 42f, held) * u
        val kh = mix(29f, 30f, held) * u
        val drops = ArrayList<Drop>(2)
        drops += Drop(cx - kw / 2, cy - kh / 2, kw, kh, kh / 2)
        val up = cy - 37f * u * held
        if (held > .05f) {
            val bw = mix(20f * u, maxOf(56f * u, tag + 24f * u), held)
            val bh = mix(20f, 32f, held) * u
            drops += Drop((cx - bw / 2).coerceIn(-10f * u, maxOf(-10f * u, w - bw + 10f * u)), up - bh / 2, bw, bh, bh / 2, 44f * u)
        }
        drop(canvas, shape, drops, u, held)
        return drops.getOrNull(1)
    }

    /** 滑块中心的横坐标。手势用同一个公式换算位置。 */
    fun knobAt(w: Float, share: Float): Float = KNOB / 2 * unit + (w - KNOB * unit) * share

    /** 分段的滑块，占 [x] 起 [w] 宽、[h] 高。[held] 时抬起变透明，[tail] 是潮汐落在后面的一端。 */
    fun thumb(canvas: Canvas, shape: FusedShape, x: Float, y: Float, w: Float, h: Float, held: Float, tail: Float = x + w / 2) {
        val u = unit
        if (!plates.tidal) {
            val pw = w + 9 * u * held
            val ph = h - 6 * u + 12 * u * held
            plates.slab(canvas, x + w / 2 - pw / 2, y + h / 2 - ph / 2, pw, ph, mix(7.5f, 11f, held) * u,
                mix(if (plates.dark) .5f else .95f, if (plates.dark) .12f else .5f, held), if (plates.dark) 0xFF7A8096.toInt() else Color.WHITE, lift = 1f + 2f * held)
            return
        }
        if (held < 1f) plates.ball(canvas, x, y - .5f * u, w, h + u, (h + u) / 2, plates.flow, 1f - held)
        if (held <= 0f) return
        val hh = h + 8 * u * held
        val drops = ArrayList<Drop>(2)
        drops += Drop(x - 4 * u * held, y + h / 2 - hh / 2, w + 8 * u * held, hh, hh / 2)
        val lag = kotlin.math.abs(tail - (x + w / 2))
        if (lag > 6 * u) (h - 6 * u).let { b -> drops += Drop(tail - w * .4f, y + h / 2 - b / 2, w * .8f, b, b / 2, 46f * u) }
        plates.water(canvas, shape.of(drops, u), drops, .6f, Color.WHITE, if (plates.dark) .3f else .5f, held, lit = 1)
    }

    /** 一排多选块。经典是方块，潮汐里相邻的已选块连成一片。[on] 逐块给出选中的程度。 */
    fun multi(canvas: Canvas, shape: FusedShape, w: Float, h: Float, gap: Float, on: List<Float>) {
        val bw = (w - gap * (on.size - 1)) / on.size
        val drops = ArrayList<Drop>(on.size)
        on.forEachIndexed { i, share ->
            val x = i * (bw + gap)
            if (share < 1f) groove(canvas, x, 0f, bw, h, if (plates.tidal) h / 2 else 8 * unit, .75f * (1f - share))
            if (share <= 0f) return@forEachIndexed
            if (plates.tidal) (.7f + .3f * share).let { s -> drops += Drop(x + bw * (1 - s) / 2, h * (1 - s) / 2, bw * s, h * s, h / 2) }
            else {
                fill.color = ColorUtils.setAlphaComponent(plates.accent, (255 * share.coerceIn(0f, 1f)).toInt())
                canvas.drawRoundRect(x, 0f, x + bw, h, 8 * unit, 8 * unit, fill)
            }
        }
        if (drops.isNotEmpty()) plates.water(canvas, shape.of(drops, 26f * unit), drops, tint = plates.flow, strength = .82f)
    }

    /** 进度条，亮段从 [from] 到 [to]，两者都是总宽的比例。 */
    fun bar(canvas: Canvas, w: Float, h: Float, from: Float, to: Float) {
        groove(canvas, 0f, 0f, w, h, h / 2)
        val x = w * from.coerceIn(0f, 1f)
        val end = w * to.coerceIn(0f, 1f)
        if (end <= x) return
        if (plates.tidal) return tube(canvas, x, 0f, end - x, h)
        fill.color = flow
        canvas.drawRoundRect(x, 0f, end, h, h / 2, h / 2, fill)
    }

    /** 图标底：经典是小圆角方块，潮汐是水珠。 */
    fun badge(canvas: Canvas, w: Float, h: Float, color: Int) {
        val d = minOf(w, h)
        if (plates.tidal) return plates.ball(canvas, (w - d) / 2, (h - d) / 2, d, d, d / 2, color)
        tint.shader = LinearGradient(0f, 0f, 0f, h, ColorUtils.blendARGB(color, Color.WHITE, .16f), color, Shader.TileMode.CLAMP)
        tint.alpha = 255
        canvas.drawRoundRect(0f, 0f, w, h, d * .224f, d * .224f, tint)
    }

    /** 单选的标记底。经典不画，潮汐选中是彩珠，未选是浅坑。 */
    fun radio(canvas: Canvas, size: Float, on: Float) {
        if (!plates.tidal) return
        if (on < 1f) {
            groove(canvas, unit, unit, size - 2 * unit, size - 2 * unit, size / 2, .7f)
            line.strokeWidth = unit
            line.color = ColorUtils.setAlphaComponent(Color.WHITE, if (plates.dark) 76 else 230)
            canvas.drawCircle(size / 2, size / 2, size / 2 - unit, line)
        }
        if (on > 0f) (size * (.6f + .4f * on)).let { d -> plates.ball(canvas, (size - d) / 2, (size - d) / 2, d, d, d / 2, flow, on.coerceIn(0f, 1f)) }
    }

    companion object {
        /** 开关的宽和高，单位 dp。 */
        const val WIDTH = 62f
        const val HEIGHT = 28f
        /** 滑块在滑杆两端占的宽度，单位 dp。 */
        const val KNOB = 29f
    }
}
