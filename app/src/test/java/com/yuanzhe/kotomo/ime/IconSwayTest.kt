/**
 * [INPUT]: 向 IconSway 注入毫秒时间、图标位置和水滴位置。
 * [OUTPUT]: 验证图标被水滴吸住和放大、远处的图标不动、水滴走后弹回并停稳，以及关闭动画时不偏移。
 * [POS]: 工具栏图标与手指互动的主机测试。好不好看在手机上看。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks how the toolbar's icons answer the drop under the finger. */
class IconSwayTest {
    private val centers = List(7) { 100f + it * 200f }

    /** 从 [from] 毫秒起推进 [frames] 帧。Returns: 最后一帧是否还在动。 */
    private fun IconSway.run(from: Long, frames: Int, drop: Float, amount: Float, motion: Boolean = true): Boolean {
        var alive = false
        repeat(frames) { alive = advance(from + it * 16L, motion, centers, 200f, drop, amount) }
        return alive
    }

    /** 水滴停在图标正中：图标放大、不偏，隔一个的图标不动。 */
    @Test fun growsUnderTheDropAndLeavesTheRestAlone() {
        val sway = IconSway()
        assertFalse(sway.run(0L, 90, centers[2], 1f))
        assertEquals(1f, sway.size[2], .01f)
        assertEquals(0f, sway.shift[2], .5f)
        assertEquals(0f, sway.size[4], .01f)
        assertEquals(0f, sway.shift[4], .5f)
    }

    /** 水滴偏在一边时图标被吸向它，紧挨着的图标被挤开。 */
    @Test fun leansTowardsTheDropAndAwayWhenItComesNear() {
        assertTrue(IconSway.lean(.3f) > 0f)
        assertTrue(IconSway.lean(-.3f) < 0f)
        assertTrue(IconSway.lean(.9f) < 0f)
        assertTrue(IconSway.lean(-.9f) > 0f)
        assertEquals(0f, IconSway.lean(1.5f), 0f)
    }

    /** 水滴收起后图标越过原位再停稳，停稳后不再要求动画帧。 */
    @Test fun springsBackAndSettles() {
        val sway = IconSway()
        sway.run(0L, 60, centers[3] + 60f, 1f)
        assertTrue(sway.shift[3] > 10f)
        var lowest = 0f
        var frames = 0
        while (sway.advance(960L + frames * 16L, true, centers, 200f, 0f, 0f)) {
            lowest = minOf(lowest, sway.shift[3])
            frames++
            assertTrue("still moving", frames < 90)
        }
        assertTrue(lowest < 0f)
        assertEquals(0f, sway.shift[3], 0f)
        assertEquals(0f, sway.size[3], 0f)
    }

    /** 卡顿之后不弹飞。 */
    @Test fun survivesALongPause() {
        val sway = IconSway()
        sway.run(0L, 3, centers[1], 1f)
        sway.advance(5000L, true, centers, 200f, centers[5], 1f)
        assertTrue(sway.size.all { it in -.5f..1.5f })
        assertTrue(sway.shift.all { it in -60f..60f })
    }

    /** 系统关闭动画时只放大，不偏移，也不要求动画帧。 */
    @Test fun staysStillWithoutMotion() {
        val sway = IconSway()
        assertFalse(sway.advance(0L, false, centers, 200f, centers[2] + 50f, 1f))
        assertTrue(sway.size[2] > .5f)
        assertEquals(0f, sway.shift[2], 0f)
    }
}