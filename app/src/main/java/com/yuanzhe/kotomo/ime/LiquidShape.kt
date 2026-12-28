/**
 * [INPUT]: 读取空格键的尺寸、归一化落点，以及 KeyMotion 的按压深度和松手后的进度。
 * [OUTPUT]: LiquidShape 提供空格的按压曲面和随之起伏的文字基线。
 * [POS]: 仅供潮汐玻璃绘制。每个视图复用路径，Layout 独立判定触点。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Path
import kotlin.math.abs
import kotlin.math.exp

/** 空格只在手指按的地方凹下去，水往两边拱起。上缘和文字用同一条水面。 */
internal class LiquidShape(private val unit: Float) {
    val edge = Path()
    val baseline = Path()

    /**
     * 画出 [w] × [h] 的空格在 [touch] 处按下 [depth] 时的轮廓。[travel] 是松手后水波已走的路程，从 0 到 1。
     * Notes: 键底与热区不动，两端圆角不动。文字基线在本地 y=0 附近。
     */
    fun space(w: Float, h: Float, r: Float, touch: Float, depth: Float, travel: Float) {
        val radius = minOf(r, h / 2, w / 2)
        val finger = touch.coerceIn(.12f, .88f) * w
        val size = unit * minOf(1f, h / (KEY * unit))
        edge.rewind()
        baseline.rewind()
        edge.moveTo(radius, 0f)
        baseline.moveTo(0f, 0f)
        for (i in 1..STEPS) {
            val x = radius + (w - 2 * radius) * i / STEPS
            val calm = (minOf(x - radius, w - radius - x) / (CORNER * unit)).coerceIn(0f, 1f)
            val y = surface(abs(x - finger) / unit, depth, travel) * size * KeyMotion.smooth(calm)
            edge.lineTo(x, y)
            baseline.lineTo(x, y * .52f)
        }
        baseline.lineTo(w, 0f)
        val k = radius * .5523f
        edge.cubicTo(w - radius + k, 0f, w, radius - k, w, radius)
        edge.lineTo(w, h - radius)
        edge.cubicTo(w, h - radius + k, w - radius + k, h, w - radius, h)
        edge.lineTo(radius, h)
        edge.cubicTo(radius - k, h, 0f, h - radius + k, 0f, h - radius)
        edge.lineTo(0f, radius)
        edge.cubicTo(0f, radius - k, radius - k, 0f, radius, 0f)
        edge.close()
    }

    companion object {
        private const val STEPS = 56
        /** 数值按这么高的键定。键更矮时水面起伏同比减小，单位 dp。 */
        private const val KEY = 41f
        /** 离圆角这么近时水面收平，避免压出折角，单位 dp。 */
        private const val CORNER = 14f

        private fun hump(u: Float, center: Float, width: Float) = exp(-((u - center) / width).let { it * it })

        /**
         * 离落点 [d] 处的水面高低，向下为正，单位 dp。落点最深，两边各拱起一道，再外面还有更轻的一道。
         * Inputs: [depth] 为负时中间反而鼓起。[travel] 增大时水波往外走，走得越远越平。
         */
        fun surface(d: Float, depth: Float, travel: Float): Float {
            val down = depth > 0f
            val u = d / if (down) 22f else 24f
            // 落指时水波从手指边上推出去，松手后继续往外走。
            val crest = 1.9f - (if (down && travel == 0f) .8f * (1f - depth) else 0f) + 2.2f * travel
            val rise = (if (down) 4.4f else 4.8f) * depth
            return (if (down) 13f else 7.3f) * depth * exp(-u * u) - rise * hump(u, crest, .78f) + .34f * rise * hump(u, crest + 1.4f, .7f)
        }
    }
}
