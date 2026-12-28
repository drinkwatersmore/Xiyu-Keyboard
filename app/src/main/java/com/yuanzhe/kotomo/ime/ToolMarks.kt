/**
 * [INPUT]: 依赖 Tool 的名单和 Android 画布。
 * [OUTPUT]: Marks 在 24 格坐标里画矢量零件。Tool.hue 给出每个工具的颜色，Marks.steady 画工具打开后停稳的图标。
 * [POS]: 工具栏选中态的图案库。ToolBursts 借用同一套画法画选中的一瞬。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import kotlin.math.cos
import kotlin.math.sin

/** 每个工具在潮汐玻璃里的水色。撤销与重做共用一种。 */
internal val Tool.hue: Int
    get() = when (this) {
        Tool.MORE -> 0xFF5B7BF0
        Tool.CLIPBOARD -> 0xFF16A5B4
        Tool.AI -> 0xFFA157DE
        Tool.TRANSLATE -> 0xFF2B86FA
        Tool.SETTINGS -> 0xFF5E7F9E
        Tool.VOICE -> 0xFFF58A1F
        Tool.EDIT -> 0xFF6A63EC
        Tool.EMOJI -> 0xFFFFA91A
        Tool.HANDWRITING -> 0xFF29B45A
        Tool.FLOATING -> 0xFF22A3E0
        Tool.LANGUAGE -> 0xFF1FA7C9
        Tool.DICTIONARIES -> 0xFF3C7BF2
        Tool.THEMES -> 0xFFF0527C
        Tool.UNDO, Tool.REDO -> 0xFF5B7FA6
    }.toInt()

/** 主题工具的三点颜料，两套玻璃共用。 */
internal val PAINTS = intArrayOf(0xFFFFB020.toInt(), 0xFF23C6B8.toInt(), 0xFF5B7BF0.toInt())

/** 在 24 格坐标里描边、填色和点圆点。路径按文字缓存，一个视图一份。 */
internal class Marks {
    lateinit var canvas: Canvas
    /** 当前图案的颜色。 */
    var ink = 0
    /** 整个图案的浓度，用于淡入淡出。 */
    var opacity = 1f
    private val paths = HashMap<String, Path>()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun path(d: String) = paths.getOrPut(d) { PathParser.createPathFromPathData(d) }
    private fun alpha(color: Int, share: Float) =
        ColorUtils.setAlphaComponent(color, (Color.alpha(color) * share * opacity).toInt().coerceIn(0, 255))

    /** 以 [cx]、[cy] 为中心画一个图案，[size] 是 24 格对应的像素数。 */
    fun at(target: Canvas, cx: Float, cy: Float, size: Float, color: Int, sx: Float = 1f, sy: Float = 1f, draw: Marks.() -> Unit) {
        canvas = target
        ink = color
        target.withSave {
            translate(cx, cy)
            scale(size / 24f * sx, size / 24f * sy)
            translate(-12f, -12f)
            draw()
        }
    }

    /** 描边。[body] 给出时先按这个浓度填满内部。 */
    fun line(d: String, width: Float = 1.8f, body: Float = 0f, color: Int = ink, share: Float = 1f) {
        if (body > 0f) fill(d, color, share * body)
        line.strokeWidth = width
        line.color = alpha(color, share)
        canvas.drawPath(path(d), line)
    }

    fun fill(d: String, color: Int = ink, share: Float = 1f) {
        fill.color = alpha(color, share)
        canvas.drawPath(path(d), fill)
    }

    fun dot(x: Float, y: Float, r: Float, color: Int = ink, share: Float = 1f) {
        fill.color = alpha(color, share)
        canvas.drawCircle(x, y, r, fill)
    }

    /** 圆角方块。[body] 小于 1 时描边并淡淡填色。 */
    fun square(x: Float, y: Float, r: Float, round: Float = .6f, body: Float = 1f, color: Int = ink) {
        fill.color = alpha(color, body)
        canvas.drawRoundRect(x - r, y - r, x + r, y + r, round, round, fill)
        if (body >= 1f) return
        line.strokeWidth = 1.8f
        line.color = alpha(color, 1f)
        canvas.drawRoundRect(x - r, y - r, x + r, y + r, round, round, line)
    }

    /** 一圈短线，从半径 [from] 到 [to]，每条转 360/[count] 度。 */
    fun rays(count: Int, from: Float, to: Float, width: Float, turn: Float = 0f) {
        line.strokeWidth = width
        line.color = alpha(ink, 1f)
        for (i in 0 until count) {
            val a = Math.toRadians((i * 360f / count + turn).toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(12f + c * from, 12f + s * from, 12f + c * to, 12f + s * to, line)
        }
    }

    /** 移动、旋转或缩放后再画，默认绕 24 格的中心。 */
    inline fun moved(x: Float = 0f, y: Float = 0f, turn: Float = 0f, sx: Float = 1f, sy: Float = 1f, draw: () -> Unit) {
        val saved = canvas.save()
        canvas.translate(x, y)
        canvas.rotate(turn, 12f, 12f)
        canvas.scale(sx, sy, 12f, 12f)
        draw()
        canvas.restoreToCount(saved)
    }

    /** 画工具停稳后的图标。潮汐用实心图形，[hole] 是镂空处的颜色；经典用描线加浅色底。 */
    fun steady(tool: Tool, tidal: Boolean, hole: Int) {
        val cut = if (tidal) hole else ink
        val body = if (tidal) 1f else .22f
        when (tool) {
            Tool.MORE -> {
                val corners = arrayOf(7f to 7f, 17f to 7f, 17f to 17f, 7f to 17f)
                if (tidal) line("M7,7h10v10h-10z", 2.6f)
                corners.forEachIndexed { i, (x, y) -> if (tidal) dot(x, y, 4f) else square(x, y, 3.5f, 1.6f, if (i == 0) 1f else .22f) }
            }
            Tool.CLIPBOARD -> {
                line(BOARD, body = body)
                line(CLIP, body = 1f, color = cut)
                line("M9,11.5h6M9,15h6", 1.7f, color = cut)
            }
            Tool.AI -> {
                line(if (tidal) SOFT else STAR, 1.4f, 1f)
                line(STAR2, 1.2f, 1f)
                if (tidal) dot(5f, 18.5f, 1.5f)
            }
            Tool.TRANSLATE -> {
                line(WEN, 2.2f)
                line(LATIN, 2.2f)
            }
            Tool.SETTINGS -> if (tidal) {
                dot(12f, 12f, 4.2f)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    dot(12f + cos(a).toFloat() * 8.8f, 12f + sin(a).toFloat() * 8.8f, 1.75f)
                }
            } else {
                dot(12f, 12f, 3.6f)
                rays(8, 6.8f, 9.6f, 2.2f)
            }
            Tool.VOICE -> {
                line(MIC, body = 1f)
                line(MIC_ARC, 2f)
                line(MIC_STAND, 2f)
            }
            Tool.EDIT -> {
                line("M7,4h2.4q2.6,0 2.6,2.6v10.8q0,2.6 -2.6,2.6h-2.4M17,4h-2.4q-2.6,0 -2.6,2.6M17,20h-2.4q-2.6,0 -2.6,-2.6", 2.1f)
                line("M6,9.6L3.4,12L6,14.4M18,9.6L20.6,12L18,14.4", 2f)
                if (!tidal) fill("M5.5,6.5h13v11h-13z", share = .16f)
            }
            Tool.EMOJI -> {
                line(FACE, body = body)
                dot(9f, 9.6f, 1.35f, cut)
                dot(15f, 9.6f, 1.35f, cut)
                line("M8,13.8Q12,18.6 16,13.8", 1.9f, color = cut)
            }
            Tool.HANDWRITING -> {
                line(PEN, 1.4f, 1f)
                line(if (tidal) "M2.5,21c3,-3 5,1 7.5,-1s3,-2 5,-.6 4,1.2 6.5,-.4" else "M3,21h18", 2.2f)
            }
            Tool.FLOATING -> {
                line(KEYBOARD, body = body)
                line(KEY_DOTS, color = cut)
                line("M10,5h4", 2.2f)
            }
            Tool.LANGUAGE -> if (tidal) {
                dot(12f, 12f, 9.6f)
                line("M3,12h18M12,3c-3.4,3.4 -3.4,14.6 0,18M12,3c3.4,3.4 3.4,14.6 0,18", 1.5f, color = hole)
            } else {
                line(GLOBE, 2f, .2f)
                line("M3,12h18M12,3c-3,3 -3,15 0,18M12,3c3,3 3,15 0,18")
            }
            Tool.DICTIONARIES -> {
                line(BOOK, body = body)
                line("M5,18a2,2 0,0 1,2 -2h11", color = cut)
                line("M9,8h5", 2f, color = cut)
            }
            Tool.THEMES -> {
                line(PALETTE, body = if (tidal) 1f else .2f)
                val at = arrayOf(7.6f to 11.4f, 10.2f to 7.4f, 14.8f to 7.4f)
                at.forEachIndexed { i, (x, y) -> if (tidal) dot(x, y, 1.7f, PAINTS[i]) else square(x, y, 1.3f, .3f, color = PAINTS[i]) }
            }
            Tool.UNDO -> line(BACK, 2.5f)
            Tool.REDO -> moved(sx = -1f) { line(BACK, 2.5f) }
        }
    }

    companion object {
        const val STAR = "M12,3l1.8,5.2L19,10l-5.2,1.8L12,17l-1.8,-5.2L5,10l5.2,-1.8z"
        const val STAR2 = "M18,16l0.8,2.2L21,19l-2.2,0.8L18,22l-0.8,-2.2L15,19l2.2,-0.8z"
        const val SOFT = "M12,2.5C12.6,7.6 14.4,9.4 19.5,10C14.4,10.6 12.6,12.4 12,17.5C11.4,12.4 9.6,10.6 4.5,10C9.6,9.4 11.4,7.6 12,2.5z"
        const val BOARD = "M7,4h10a2,2 0,0 1,2 2v13a2,2 0,0 1,-2 2h-10a2,2 0,0 1,-2 -2v-13a2,2 0,0 1,2 -2z"
        const val CLIP = "M9,4h6v3h-6z"
        const val WEN = "M4,5h9M8.5,3v2M6,5c1,4 4,7 7,8M11,5c-1,4 -4,7 -7,8"
        const val LATIN = "M13,21l4,-9 4,9M14.5,18h5"
        const val MIC = "M12,3a3,3 0,0 1,3 3v5a3,3 0,0 1,-6 0V6a3,3 0,0 1,3 -3z"
        const val MIC_ARC = "M6,11a6,6 0,0 0,12 0"
        const val MIC_STAND = "M12,17v4M9,21h6"
        const val KEYBOARD = "M5,9h14a1,1 0,0 1,1 1v7a1,1 0,0 1,-1 1h-14a1,1 0,0 1,-1 -1v-7a1,1 0,0 1,1 -1z"
        const val KEY_DOTS = "M8,13h0.01M12,13h0.01M16,13h0.01M9,16h6"
        const val PEN = "M14.5,4.5l3,3L9,16l-4,1 1,-4z"
        const val GLOBE = "M12,3a9,9 0,1 0,0.01 0z"
        const val PALETTE = "M12,3a9,9 0,0 0,0 18c1.5,0 2,-1 2,-2s-1,-1.5 -1,-2.5s0.8,-1.5 2,-1.5h2a4,4 0,0 0,4 -4c0,-4.4 -4,-8 -9,-8z"
        const val BOOK = "M6,4h11a1,1 0,0 1,1 1v15h-11a2,2 0,0 1,-2 -2v-12a2,2 0,0 1,2 -2z"
        const val FACE = "M12,3.5A8.5,8.5 0,1 1,11.99 3.5Z"
        const val BACK = "M9,7l-4,4l4,4M5,11h9a5,5 0,0 1,0 10h-3"
        const val CHEVRON_LEFT = "M14.2,7.4L9.6,12l4.6,4.6"
        const val CHEVRON_RIGHT = "M9.8,7.4L14.4,12l-4.6,4.6"
    }
}
