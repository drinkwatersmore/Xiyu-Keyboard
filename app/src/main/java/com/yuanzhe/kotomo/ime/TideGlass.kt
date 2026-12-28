/**
 * [INPUT]: 读取 KeyboardColors 的配色和密度。
 * [OUTPUT]: TideGlass 提供明暗色板、透色键面、候选栏的长条和高亮镜片。ToolLens 驱动工具栏镜片。
 *   潮汐键面的边是水色折光，不用白线；功能键面里多一圈水膜；按得越深越透。经典工具栏保留原来的白边。
 * [POS]: KeyboardView、CandidateBar 和 PreeditBar 各自复用画笔。浮在键盘上面的预览和选单用 GlassPlates 画。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.core.graphics.withTranslation
import com.yuanzhe.kotomo.R

/** 以柔和的水色代替实时模糊。上下两道反光勾出透明边缘。 */
internal class TideGlass(colors: Map<Int, Int>, private val unit: Float, private val picture: Boolean, val classic: Boolean = false) {
    private val background = colors.getValue(R.color.kb_background)
    private val face = colors.getValue(R.color.kb_key)
    private val selection = colors.getValue(R.color.kb_accent_container)
    val dark = Color.luminance(background) < .4f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0x4203162F else 0x610F465C
        style = Paint.Style.STROKE
        strokeWidth = unit
    }
    private val key = Edge()
    private val rail = Edge()
    private val lens = Edge()
    private val depthLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = unit * 2f
        color = if (dark) 0x48010A20 else 0x330F465C
    }

    /** 功能键面里多一圈水膜，靠它和字母键区分，不靠更深更实的颜色。 */
    private val meniscus = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * unit
        color = if (dark) MENISCUS_DARK else MENISCUS_LIGHT
    }

    /**
     * 按下时轮廓更圆、面色更透，反光更亮。保留用户的零圆角设置。[contour] 是空格的凹面。
     * Inputs: [function] 为功能键（shift、删除、?123、回车）时在面里加一圈水膜。
     * Notes: 按下越深面色越淡，深按到底时只剩约六成，按下去也看得见后面的水。
     */
    fun drawCap(canvas: Canvas, w: Float, h: Float, radius: Float, color: Int, accent: Boolean, depth: Float, contour: Path? = null, function: Boolean = false) {
        val press = kotlin.math.abs(depth).coerceAtMost(1f)
        val corner = minOf(radius * (1.62f + .42f * press), minOf(w, h) / 2)
        val opacity = when {
            accent -> 255
            picture -> 224
            dark -> 66
            else -> 84
        }
        key.draw(canvas, w, h, corner, color, if (accent || picture) opacity else (opacity * (1f - PRESS_CLEAR * press)).toInt(), depth, contour)
        if (function && !accent && contour == null) {
            val inset = 3f * unit
            val r = (corner - inset).coerceAtLeast(0f)
            canvas.drawRoundRect(inset, inset, w - inset, h - inset, r, r, meniscus)
        }
    }
    /** 预编辑文字单独占顶行。胶囊只包住余下的工具或候选，不移动热区。 */
    fun drawRail(canvas: Canvas, w: Float, h: Float, top: Float) {
        val inset = 4f * unit
        val gap = 3f * unit - minOf(top * .16f, 2f * unit)
        val inner = h - top - 2 * gap
        if (inner <= 0 || w <= 2 * inset) return
        canvas.save()
        canvas.translate(inset, top + gap)
        val radius = inner * if (classic) .27f else .5f
        rail.draw(canvas, w - 2 * inset, inner, radius, face, if (picture && !classic) 230 else if (picture) 204 else if (classic) 158 else 92, 0f)
        canvas.restore()
    }

    /** 在文字或图标下方绘制独立的高亮镜片。 */
    fun drawLens(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        canvas.save()
        canvas.translate(x, y)
        lens.draw(canvas, w, h, h * if (classic) .32f else .5f, selection, if (picture || classic) 234 else 200, 0f)
        canvas.restore()
    }

    /** 两种玻璃共用短胶囊。只给实际拼写区域铺底。 */
    fun drawSpelling(canvas: Canvas, x: Float, w: Float, h: Float) {
        canvas.save()
        canvas.translate(x, 0f)
        rail.draw(canvas, w, h - unit, h / 2, face, if (picture) 206 else 115, 0f)
        canvas.restore()
    }

    /** 每种高度单独缓存高光，避免键帽、工具栏和镜片交替绘制时重建渐变。 */
    private inner class Edge {
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = unit
        }
        private val reflection = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lastHeight = 0f

        /** 局部坐标下依次画下缘投影、透色面、内反光和细边。 */
        fun draw(canvas: Canvas, w: Float, h: Float, r: Float, color: Int, opacity: Int, depth: Float, path: Path? = null) {
            if (w <= unit || h <= unit) return
            if (kotlin.math.abs(lastHeight - h) > .01f) {
                lastHeight = h
                rim.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    when {
                        classic && dark -> CLASSIC_RIM_DARK
                        classic -> CLASSIC_RIM_LIGHT
                        dark -> WATER_RIM_DARK
                        else -> WATER_RIM_LIGHT
                    },
                    RIM_STOPS, Shader.TileMode.CLAMP,
                )
                // 经典保留贴边的白反光。潮汐的反光离开边缘，收进面里，下缘是一道水色折光。
                reflection.shader = if (classic) LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(Color.WHITE, 0x00FFFFFF, 0x000C2954, 0x19FFFFFF, 0xACFFFFFF.toInt()),
                    floatArrayOf(0f, .29f, .64f, .91f, 1f), Shader.TileMode.CLAMP,
                ) else LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(0x00FFFFFF, WATER_SHINE, 0x00FFFFFF, 0x000C2954, 0x22123962, WATER_CAUSTIC, 0x00FFFFFF),
                    floatArrayOf(0f, .1f, .34f, .64f, .84f, .94f, 1f), Shader.TileMode.CLAMP,
                )
            }
            val half = unit / 2
            val lift = (1.35f - .85f * depth) * unit
            reflection.alpha = ((if (dark) 42 else if (classic) 114 else 98) + kotlin.math.abs(depth) * 60).toInt()
            fill.color = color
            fill.alpha = Color.alpha(color) * opacity / 255
            if (path != null) {
                canvas.withTranslation(0f, lift) { drawPath(path, shadow) }
                canvas.drawPath(path, fill)
                canvas.drawPath(path, reflection)
                canvas.drawPath(path, rim)
                return
            }
            if (this !== key) canvas.drawRoundRect(unit, unit + lift, w - unit, h - unit + lift * 1.8f, r, r, depthLine)
            canvas.drawRoundRect(half, half + lift, w - half, h - half + lift, r, r, shadow)
            canvas.drawRoundRect(0f, 0f, w, h, r, r, fill)
            canvas.drawRoundRect(half, half, w - half, h - half, r, r, reflection)
            canvas.drawRoundRect(half, half, w - half, h - half, r, r, rim)
        }
    }
    companion object {
        /* ==================== 边与反光 ==================== */
        // 四个色标对应 RIM_STOPS：上缘、上部、下部、下缘。

        private val RIM_STOPS = floatArrayOf(0f, .24f, .78f, 1f)
        /** 经典工具栏沿用原来的白边。 */
        private val CLASSIC_RIM_LIGHT = intArrayOf(0xF2FFFFFF.toInt(), 0x7AFFFFFF, 0x4A2F7F95, 0xC4FFFFFF.toInt())
        private val CLASSIC_RIM_DARK = intArrayOf(0xACFFFFFF.toInt(), 0x366ED4EC, 0x25396286, 0x849EDCE8.toInt())
        /** 潮汐的边是水折过来的光：浅水色，不用白。 */
        private val WATER_RIM_LIGHT = intArrayOf(0x8C5FBFD4.toInt(), 0x403E9DB4, 0x4A2F7F95, 0x7A4FAFC6)
        private val WATER_RIM_DARK = intArrayOf(0x7A6ED4EC, 0x2E6ED4EC, 0x25396286, 0x5C5FB7CB)
        /** 收在面里、离上缘一小段的反光。 */
        private const val WATER_SHINE = 0xFFF2FDFF.toInt()
        /** 下缘里面的一道水色折光，代替贴边的白线。 */
        private const val WATER_CAUSTIC = 0x6A9FE6F0
        /** 功能键面里的水膜。 */
        private const val MENISCUS_LIGHT = 0x5C2F8FA6
        private const val MENISCUS_DARK = 0x4A8FE3EE
        /** 按到底时面色减去的比例。 */
        private const val PRESS_CLEAR = .4f

        /** 应用自定颜色前先选取与系统明暗相配的水色和文字。功能键和按下的面都是浅水色，靠透明度显出后面的水。 */
        fun palette(dark: Boolean): Map<Int, Int> = mapOf(
            R.color.kb_background to (if (dark) 0xFF102439 else 0xFFA6D9E6).toInt(),
            R.color.kb_key to (if (dark) 0xFF263D58 else 0xFFF8FFFF).toInt(),
            R.color.kb_key_function to (if (dark) 0xFF1D5F74 else 0xFF8ACFDF).toInt(),
            R.color.kb_key_pressed to (if (dark) 0xFF3A8798 else 0xFFC6F1F8).toInt(),
            R.color.kb_ink to (if (dark) 0xFFF0FCFF else 0xFF0A2C42).toInt(),
            R.color.kb_ink_secondary to (if (dark) 0xFFCBEBF8 else 0xFF1F4258).toInt(),
            R.color.kb_accent to (if (dark) 0xFF81E8E4 else 0xFF006573).toInt(),
            R.color.kb_on_accent to (if (dark) 0xFF062B39 else 0xFFFFFFFF).toInt(),
            R.color.kb_accent_container to (if (dark) 0xFF1F626E else 0xFF86DCE1).toInt(),
            R.color.kb_on_accent_container to (if (dark) 0xFFDEFFFF else 0xFF003D4D).toInt(),
        )
    }
}

/** 只平滑候选栏的绘制高度。快速选词或续打时从当前高度折返。 */
internal class RailMotion {
    var value = 0f
        private set
    private var origin = 0f
    private var target = 0f
    private var start = 0L

    /** 向下让出拼写行，选词后稍慢地展开。停稳后停止申请新帧。 */
    fun advance(top: Float, now: Long, animate: Boolean): Boolean {
        if (target != top) {
            origin = value
            target = top
            start = now
        }
        if (!animate || origin == target) {
            value = target
            origin = target
            return false
        }
        val duration = if (target > origin) 155f else 235f
        val t = ((now - start) / duration).coerceIn(0f, 1f)
        val rest = 1f - t
        value = target + (origin - target) * rest * rest * rest * (1f + 3f * t)
        if (t == 1f) origin = target
        return t < 1f
    }
}

/** 镜片跟随手指横移，位移越大越扁。静止后收圆，松手后收起。 */
internal class ToolLens {
    var visible = false
        private set
    var x = 0f
        private set
    var width = 1f
        private set
    var height = 1f
        private set
    /** 水滴的尾巴。横移时落在手指后面，停下后追上。 */
    var tail = 0f
        private set
    private var origin = 0f
    private var start = 0L
    private var release = -1L
    private var stretch = 0f
    private var moved = 0L

    /** 落指即在当前图标下方展开。 */
    fun down(center: Float, now: Long) {
        x = center
        tail = center
        origin = center
        visible = true
        start = now
        moved = now
        release = -1L
        stretch = 0f
    }

    /** 横向速度换算为镜片伸展量，限制跨槽时的最大宽度。 */
    fun move(center: Float, slot: Float, now: Long) {
        follow(now)
        origin = tail
        val dt = (now - moved).coerceAtLeast(1L)
        stretch = (kotlin.math.abs(center - x) / slot * 16f / dt).coerceAtMost(.21f)
        moved = now
        x = center
    }

    private fun follow(now: Long) {
        val rest = 1f - ((now - moved) / SETTLE_MS.toFloat()).coerceIn(0f, 1f)
        tail = x + (origin - x) * rest * rest
    }

    /** 轻点时也保留展开阶段，不推迟工具触发。 */
    fun up(now: Long) {
        release = maxOf(now, start + OPEN_MS)
    }

    /** 返回是否需要下一帧。系统关闭动效时只显示静态高亮。 */
    fun advance(now: Long, animate: Boolean): Boolean {
        if (!visible) return false
        if (!animate) {
            width = 1f
            height = 1f
            tail = x
            if (release >= 0L) clear()
            return false
        }
        follow(now)
        val open = ((now - start) / OPEN_MS.toFloat()).coerceIn(0f, 1f)
        val close = if (release < 0) 0f else ((now - release) / CLOSE_MS.toFloat()).coerceIn(0f, 1f)
        val elongation = stretch * (1f - (now - moved) / SETTLE_MS.toFloat()).coerceIn(0f, 1f)
        val size = (.82f + .22f * open * (2f - open)) * (1f - close * close)
        width = size * (1f + elongation)
        height = size * (1f - elongation * .32f)
        if (close >= 1f) clear()
        return visible && (open < 1f || elongation > 0f || release >= 0L)
    }

    /** 取消触摸或换栏时停止绘制。 */
    fun clear() { visible = false }

    private companion object {
        const val OPEN_MS = 65L
        const val SETTLE_MS = 100L
        const val CLOSE_MS = 115L
    }
}
