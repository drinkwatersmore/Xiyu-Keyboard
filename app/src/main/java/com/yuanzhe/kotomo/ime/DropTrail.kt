/**
 * [INPUT]: 接收水珠的头、尾和大小，以及 TabTrack 记下的 Leak。单位为像素。
 * [OUTPUT]: comet 把一颗水珠拉成头大尾细的一串 Drop，drips 给出留在路上的小水滴，ease 是两头慢中间快的曲线。
 * [POS]: 标签栏的选中滴和键盘工具栏的彩珠共用的形状。怎么走由 TabTrack 决定，轮廓由 Fusion 连。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.settings.Leak
import kotlin.math.abs

/** 水尾由这么多颗渐小的水珠叠成。 */
private const val BEADS_IN_TAIL = 6

/** 尾端比头细多少。 */
private const val TAPER = .64f

/**
 * 正中在 ([x], [y])、大小 [w]×[h] 的水珠，被拉到 [reach] 之外的尾巴。
 * Notes: 后面几颗与头紧紧叠着，一颗比一颗小，轮廓因此是一条连续的水尾。
 */
internal fun comet(x: Float, y: Float, w: Float, h: Float, reach: Float, unit: Float): List<Drop> = buildList {
    add(Drop(x - w / 2, y - h / 2, w, h, minOf(w, h) / 2))
    if (abs(reach) > .5f * unit) for (i in 1..BEADS_IN_TAIL) {
        val t = i / BEADS_IN_TAIL.toFloat()
        // 先慢后快再慢地变细，肩和尾都是圆的。
        val r = h / 2 * (1f - TAPER * ease(t))
        add(Drop(x + reach * t - r, y - r, 2 * r, 2 * r, r, 16f * unit))
    }
}

/**
 * 漏下的小水滴。栏像一只平放的盘子，从正上方看：水滴留在水珠滑过的路上，圆圆地停着，不往下淌，
 * 停一会儿后原地缩小。大水珠停在旁边时，挨得近的被它吸回去。
 * Inputs: [body] 是大水珠的正中，[y] 是滑行的中线，[size] 相对标签栏放大多少，[middle] 给出第几格的正中。
 */
internal fun drips(body: Float, y: Float, leaks: List<Leak>, unit: Float, size: Float = 1f, middle: (Int) -> Float): List<Drop> = buildList {
    val u = unit * size
    leaks.forEachIndexed { tab, leak ->
        if (leak.age >= 1f) return@forEachIndexed
        for (bead in BEADS) {
            // 尾巴先后经过每一颗，前面的先露出来。
            val age = leak.age - bead.late
            if (age <= 0f) continue
            val gone = ease((age - .5f) / (.5f - bead.late))
            val r = bead.r * (age / .05f).coerceAtMost(1f) * (1f - gone) * u
            if (r < .6f * unit) continue
            val from = middle(tab) + bead.x * leak.way * u
            val pull = (1f - (abs(body - from) / u - PULL_FULL) / (PULL_NONE - PULL_FULL)).coerceIn(0f, 1f) * ease((age - .12f) / .3f)
            // 刚离开时还连着，很快收紧，各自变圆。
            val neck = (14f - 11f * ease(age / .14f)) * u
            add(Drop(from + (body - from) * pull - r, y + bead.y * (1f - pull) * u - r, 2 * r, 2 * r, r, neck))
        }
    }
}

/** 漏下的一颗：离那一格的正中向前 [x]，偏离滑行的中线 [y]，半径 [r]，单位 dp。[late] 是比第一颗晚多少才露出来。 */
private class Bead(val x: Float, val y: Float, val r: Float, val late: Float)

/** 每一格漏下的几颗，越往前越小，零星落在两格之间。 */
private val BEADS = listOf(Bead(14f, -1f, 4.4f, 0f), Bead(27f, 3f, 6.4f, .02f), Bead(38f, -5f, 3.6f, .04f), Bead(48f, 1f, 2.6f, .06f))

/** 大水珠的正中离小水滴这么近时完全吸走，这么远时吸不动，单位 dp。 */
private const val PULL_FULL = 40f
private const val PULL_NONE = 45f

/** 两头慢中间快，从 0 到 1。 */
internal fun ease(at: Float): Float = at.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }