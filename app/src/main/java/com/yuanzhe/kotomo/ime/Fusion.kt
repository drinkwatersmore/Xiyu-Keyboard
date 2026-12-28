/**
 * [INPUT]: 接收一组水滴的位置、大小、圆角和粘连距离，单位为像素。可再给一张 Membrane，轮廓随它鼓出和凹进。
 * [OUTPUT]: Drop 描述一颗水滴。Fusion 求出粘连后的外轮廓 Path。
 * [POS]: 潮汐玻璃唯一的轮廓算法。工具栏、面板、预览水滴和设置页都从这里取形状。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 一颗水滴：左上角、大小和圆角。[neck] 为 0 时沿用整组的粘连距离。 */
internal data class Drop(val x: Float, val y: Float, val w: Float, val h: Float, val r: Float, val neck: Float = 0f) {
    val right get() = x + w
    val bottom get() = y + h
    val centerX get() = x + w / 2
    val centerY get() = y + h / 2
}

/** 包住全部水滴的外框。上下叠着的水滴按它打光，连成一片后中间不留横线。 */
internal fun List<Drop>.hull(): Drop {
    val left = minOf { it.x }
    val top = minOf { it.y }
    return Drop(left, top, maxOf { it.right } - left, maxOf { it.bottom } - top, first().r)
}

/*
 * 每颗水滴是一个圆角矩形的距离场，挨得近的两颗用平滑最小值连成一片。
 * 间隔小于粘连距离的三分之一时长出水颈。轮廓由网格上的零线连成，再用二次曲线磨圆。
 */
/** 同一个对象反复使用同一组网格，调用方按需缓存算出的 [path]。[step] 是网格边长。 */
internal class Fusion(private val step: Float) {
    val path = Path()
    private var field = FloatArray(0)
    private var next = IntArray(0)
    private var nx = 0
    private var ny = 0
    private var left = 0f
    private var top = 0f

    /** 重算轮廓。空组得到空路径，单独一颗直接画圆角矩形。[crop] 之外不计算，轮廓沿它的边合拢。[skin] 是包在外面的膜。 */
    fun trace(drops: List<Drop>, neck: Float, crop: RectF? = null, skin: Membrane? = null): Path {
        path.rewind()
        if (drops.isEmpty()) return path
        if (drops.size == 1 && skin == null) return path.apply { drops[0].let { d -> min(d.r, min(d.w, d.h) / 2).let { r -> addRoundRect(d.x, d.y, d.right, d.bottom, r, r, Path.Direction.CW) } } }
        fill(drops, neck, crop, skin)
        link()
        walk()
        return path
    }

    /** 只在每颗水滴附近求距离，远处保持足够大的正值。 */
    private fun fill(drops: List<Drop>, neck: Float, crop: RectF?, skin: Membrane?) {
        val out = skin?.most ?: 0f
        val room = max(neck, drops.maxOf { it.neck }) / 4 + step * 2 + out
        left = max(drops.minOf { it.x } - room, crop?.left ?: -FAR)
        top = max(drops.minOf { it.y } - room, crop?.top ?: -FAR)
        nx = ceil((min(drops.maxOf { it.right } + room, crop?.right ?: FAR) - left) / step).toInt().coerceAtLeast(1) + 1
        ny = ceil((min(drops.maxOf { it.bottom } + room, crop?.bottom ?: FAR) - top) / step).toInt().coerceAtLeast(1) + 1
        val count = nx * ny
        if (field.size < count) {
            field = FloatArray(count)
            next = IntArray(count * 2)
        }
        field.fill(FAR, 0, count)
        for (d in drops) {
            val k = (if (d.neck > 0f) d.neck else neck).coerceAtLeast(.01f)
            val reach = k * 1.2f + step * 2 + out
            val i0 = max(0, floor((d.x - reach - left) / step).toInt())
            val i1 = min(nx - 1, ceil((d.right + reach - left) / step).toInt())
            val j0 = max(0, floor((d.y - reach - top) / step).toInt())
            val j1 = min(ny - 1, ceil((d.bottom + reach - top) / step).toInt())
            val hw = d.w / 2
            val hh = d.h / 2
            val r = min(d.r, min(hw, hh))
            for (j in j0..j1) {
                val qy = abs(top + j * step - d.centerY) - hh + r
                var at = j * nx + i0
                for (i in i0..i1) {
                    val qx = abs(left + i * step - d.centerX) - hw + r
                    val inner = min(max(qx, qy), 0f)
                    val ox = max(qx, 0f)
                    val oy = max(qy, 0f)
                    val b = inner - r + if (ox == 0f) oy else if (oy == 0f) ox else sqrt(ox * ox + oy * oy)
                    field[at] = blend(field[at], b, k)
                    at++
                }
            }
        }
        if (skin != null) for (i in 0 until nx) {
            val push = skin.at(left + i * step)
            if (push != 0f) for (j in 0 until ny) field[j * nx + i] -= push * skin.side(top + j * step)
        }
        if (crop == null) return
        // 最外一圈算作水滴之外，被裁断的轮廓才能合拢。
        for (i in 0 until nx) { rim(i); rim((ny - 1) * nx + i) }
        for (j in 0 until ny) { rim(j * nx); rim(j * nx + nx - 1) }
    }

    private fun rim(at: Int) {
        field[at] = max(field[at], step)
    }

    /** 三次平滑最小值。两边相差超过 [k] 时等于普通最小值。 */
    private fun blend(a: Float, b: Float, k: Float): Float {
        val h = k - abs(a - b)
        val m = if (a < b) a else b
        if (h <= 0f) return m
        val t = h / k
        return m - t * t * t * k / 6f
    }

    /** 逐格连线。横边编号为偶数，竖边为奇数，行进时水滴始终在同一侧。 */
    private fun link() {
        next.fill(-1, 0, nx * ny * 2)
        for (j in 0 until ny - 1) for (i in 0 until nx - 1) {
            val c = j * nx + i
            val at = (if (field[c] < 0f) 1 else 0) or (if (field[c + 1] < 0f) 2 else 0) or
                (if (field[c + nx + 1] < 0f) 4 else 0) or (if (field[c + nx] < 0f) 8 else 0)
            if (at == 0 || at == 15) continue
            val t = c * 2
            val b = (c + nx) * 2
            val l = c * 2 + 1
            val r = (c + 1) * 2 + 1
            when (at) {
                1 -> next[l] = t
                2 -> next[t] = r
                3 -> next[l] = r
                4 -> next[r] = b
                5 -> { next[l] = t; next[r] = b }
                6 -> next[t] = b
                7 -> next[l] = b
                8 -> next[b] = l
                9 -> next[b] = t
                10 -> { next[t] = r; next[b] = l }
                11 -> next[b] = r
                12 -> next[r] = l
                13 -> next[r] = t
                14 -> next[t] = l
            }
        }
    }

    /** 沿每个闭环走一圈，以相邻两点的中点为端点画二次曲线。 */
    private fun walk() {
        for (from in 0 until nx * ny * 2) {
            if (next[from] < 0) continue
            var at = from
            var px = pointX(at)
            var py = pointY(at)
            var started = false
            var firstX = 0f
            var firstY = 0f
            val startX = px
            val startY = py
            while (true) {
                val to = next[at]
                next[at] = -1
                if (to < 0) break
                val x = if (to == from) startX else pointX(to)
                val y = if (to == from) startY else pointY(to)
                val mx = (px + x) / 2
                val my = (py + y) / 2
                if (started) path.quadTo(px, py, mx, my) else {
                    started = true
                    firstX = mx
                    firstY = my
                    path.moveTo(mx, my)
                }
                px = x
                py = y
                at = to
                if (to == from) break
            }
            if (started) {
                path.quadTo(px, py, firstX, firstY)
                path.close()
            }
        }
    }

    private fun pointX(edge: Int): Float {
        val c = edge / 2
        val x = left + (c % nx) * step
        return if (edge and 1 == 0) x + step * share(field[c], field[c + 1]) else x
    }

    private fun pointY(edge: Int): Float {
        val c = edge / 2
        val y = top + (c / nx) * step
        return if (edge and 1 == 1) y + step * share(field[c], field[c + nx]) else y
    }

    /** 零线在一条边上的位置。远处的值不参与插值，避免水滴边缘被拉歪。 */
    private fun share(a: Float, b: Float): Float {
        val p = a.coerceIn(-step, step)
        val q = b.coerceIn(-step, step)
        return if (p == q) .5f else (p / (p - q)).coerceIn(0f, 1f)
    }

    private companion object {
        const val FAR = 1e4f
    }
}

/** 记住上一次的形状。输入不变时不重算，滚动和普通重绘不增加开销。 */
internal class FusedShape(step: Float) {
    private val fusion = Fusion(step)
    private var last: List<Drop>? = null
    private var neck = 0f
    private var crop: RectF? = null
    private var worn = 0

    fun of(drops: List<Drop>, neck: Float, crop: RectF? = null, skin: Membrane? = null): Path {
        val stamp = skin?.stamp ?: 0
        if (drops != last || neck != this.neck || crop != this.crop || stamp != worn) {
            fusion.trace(drops, neck, crop, skin)
            worn = stamp
            last = drops
            this.neck = neck
            this.crop = crop
        }
        return fusion.path
    }
}
