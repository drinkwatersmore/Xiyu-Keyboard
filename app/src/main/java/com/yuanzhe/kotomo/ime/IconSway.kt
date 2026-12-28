/**
 * [INPUT]: 接收每个图标的位置、手指下水滴的位置和大小，以及单调时钟。单位是像素和毫秒。
 * [OUTPUT]: IconSway 给出每个图标此刻偏了多少、被水滴放大到什么程度。
 * [POS]: 工具栏图标与手指下水滴的互动，ToolbarGlass 独占。只算数，不画。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sign

/*
 * 水滴靠近时，图标先被挤开一点；碰上后被吸向水滴、放大；水滴走后图标弹回原位，晃两下。
 * 每个图标是一根弹簧，互不相连。
 */
/** How the toolbar's icons answer the drop under the finger. Main thread only. */
internal class IconSway {
    /** 每个图标横向偏了多少像素。 */
    var shift = FloatArray(0)
        private set

    /** 每个图标在水滴里的程度：0 是平常的样子，1 是正在水滴正中，回弹时会略微越过两端。 */
    var size = FloatArray(0)
        private set
    private var slide = FloatArray(0)
    private var grow = FloatArray(0)
    private var clock = 0L

    /**
     * 推进到 [now]。[drop] 是水滴的横坐标，[amount] 是它展开的程度，没有水滴时为 0。
     * Returns: 图标是否还在动。[motion] 为 false 时只放大，不偏移，也不晃。
     */
    fun advance(now: Long, motion: Boolean, centers: List<Float>, pitch: Float, drop: Float, amount: Float): Boolean {
        if (size.size != centers.size) {
            shift = FloatArray(centers.size)
            size = FloatArray(centers.size)
            slide = FloatArray(centers.size)
            grow = FloatArray(centers.size)
        }
        val dt = (now - clock).coerceIn(0L, LONGEST) / 1000f
        clock = now
        val steps = ceil(dt / STEP).toInt()
        var alive = false
        for (i in centers.indices) {
            val off = (drop - centers[i]) / pitch
            val near = near(off) * amount
            val pull = if (motion) lean(off) * pitch * amount else 0f
            if (!motion) {
                size[i] = near
                shift[i] = 0f
                slide[i] = 0f
                grow[i] = 0f
                continue
            }
            repeat(steps) {
                val h = dt / steps
                slide[i] += h * (STIFF * (pull - shift[i]) - DAMP * slide[i])
                shift[i] += h * slide[i]
                grow[i] += h * (STIFF * (near - size[i]) - DAMP * grow[i])
                size[i] += h * grow[i]
            }
            if (abs(shift[i] - pull) + abs(slide[i]) / 30 > .003f * pitch || abs(size[i] - near) + abs(grow[i]) / 30 > .004f) alive = true
            else {
                shift[i] = pull
                size[i] = near
                slide[i] = 0f
                grow[i] = 0f
            }
        }
        return alive
    }

    companion object {
        private const val STIFF = 900f
        private const val DAMP = 24f
        /** 一步最多这么长，单位秒。 */
        private const val STEP = .004f
        /** 卡顿之后一次最多补这么久，单位毫秒。 */
        private const val LONGEST = 40L

        /** 水滴的正中离图标 [off] 格时，图标在水滴里的程度。 */
        internal fun near(off: Float): Float = ease(1f - abs(off) / .8f)

        /** 图标被水滴带偏多少格：半格多以内被吸过去，再远一点被挤开。 */
        internal fun lean(off: Float): Float {
            val far = abs(off)
            return sign(off) * when {
                far < TOUCH -> .5f * far * (1f - far / TOUCH)
                far < 1.4f -> -.07f * ease((far - TOUCH) / .25f) * ease((1.4f - far) / .4f)
                else -> 0f
            }
        }

        private const val TOUCH = .65f
    }
}