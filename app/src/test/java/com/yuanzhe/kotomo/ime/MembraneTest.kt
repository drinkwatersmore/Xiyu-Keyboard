/**
 * [INPUT]: 向 Membrane 注入毫秒时间和 Bulge，向 comet 注入水珠的位置和尾巴。
 * [OUTPUT]: 验证膜包得住水珠、水珠走后弹回并停稳、关闭动画时直接到位，以及水尾连成一条。
 * [POS]: 标签栏和工具栏外轮廓的主机测试。好不好看在手机上看。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks how the bars' elastic outline follows a drop. */
class MembraneTest {
    private fun skin() = Membrane().apply { lay(0f, 900f, 90f, 80f, lower = .5f) }
    private fun bulge(at: Float, tail: Float = at) = listOf(Bulge(at, tail, 24f, .45f, 150f))

    /** 一开始就在水珠的位置，不从平的样子弹起来。 */
    @Test fun startsAroundTheDrop() {
        val skin = skin()
        assertFalse(skin.advance(0L, true, bulge(300f)))
        assertEquals(24f, skin.at(300f), 2.5f)
        assertEquals(0f, skin.at(700f), .01f)
    }

    /** 水珠一路走过去，膜始终盖得住它，从不陷进水珠里。 */
    @Test fun neverSinksIntoTheDrop() {
        val skin = skin()
        skin.advance(0L, true, bulge(120f))
        for (frame in 1..60) {
            val at = 120f + minOf(frame * 40f, 660f)
            skin.advance(frame * 16L, true, bulge(at, at - 60f))
            assertTrue("frame $frame", skin.at(at) > 24f * .6f)
            assertTrue("frame $frame", skin.most < 24f * 2.2f)
        }
    }

    /** 水珠离开后，那一处先弹过头凹进去，再停平。停稳后不再要求动画帧。 */
    @Test fun springsBackAndSettles() {
        val skin = skin()
        skin.advance(0L, true, bulge(450f))
        var now = 0L
        var lowest = 0f
        do {
            now += 16L
            val alive = skin.advance(now, true, emptyList())
            lowest = minOf(lowest, skin.at(450f))
        } while (alive && now < 5_000L)
        assertTrue("overshoot $lowest", lowest < -1f)
        assertTrue("settled at $now", now in 200L..1_800L)
        assertEquals(0f, skin.at(450f), 0f)
        val stamp = skin.stamp
        assertFalse(skin.advance(now + 16L, true, emptyList()))
        assertEquals(stamp, skin.stamp)
    }

    /** 卡顿一秒之后接着画，也不会弹飞。 */
    @Test fun staysCalmAfterAStall() {
        val skin = skin()
        skin.advance(0L, true, bulge(100f))
        var now = 0L
        repeat(40) {
            now += if (it % 7 == 0) 1_000L else 33L
            skin.advance(now, true, bulge(if (it % 2 == 0) 100f else 800f))
            assertTrue(skin.wave.all { y -> y.isFinite() && abs(y) < 24f * 3 })
        }
    }

    /** 系统关闭动画时直接到位，没有抖动。 */
    @Test fun jumpsWithoutAnimations() {
        val skin = skin()
        skin.advance(0L, false, bulge(100f))
        assertFalse(skin.advance(16L, false, bulge(700f)))
        assertEquals(24f, skin.at(700f), 2.5f)
        assertEquals(0f, skin.at(100f), .01f)
    }

    /** 上沿跟着动得多，下沿少，中间平滑过渡。 */
    @Test fun theLowerEdgeMovesLess() {
        val skin = skin()
        assertEquals(1f, skin.side(0f), 0f)
        assertEquals(.75f, skin.side(90f), .001f)
        assertEquals(.5f, skin.side(400f), 0f)
    }

    /** 拉长的水珠从头到尾越来越矮，两头之外平缓落回。 */
    @Test fun aStretchedDropLiftsLessAtItsTail() {
        val bulge = Bulge(500f, 300f, 20f, .5f, 100f)
        assertEquals(20f, bulge.at(500f), .001f)
        assertEquals(10f, bulge.at(300f), .001f)
        assertEquals(0f, bulge.at(600f), 0f)
        assertTrue(bulge.at(550f) in 5f..15f)
        assertTrue((0..40).map { bulge.at(500f - it * 5) }.zipWithNext().all { (a, b) -> b <= a + .001f })
    }

    /** 水尾的每一颗都与前一颗叠着，越往后越小。没有拉长时只有一颗。 */
    @Test fun theTailIsOnePiece() {
        assertEquals(1, comet(100f, 50f, 60f, 56f, 0f, 3f).size)
        val drops = comet(300f, 50f, 180f, 170f, -220f, 3f)
        val tail = drops.drop(1)
        assertTrue(tail.zipWithNext().all { (a, b) -> b.w < a.w && a.x < b.right && b.centerX < a.centerX })
        assertEquals(80f, tail.last().centerX, .01f)
    }

    /** 粘连轮廓的算法与膜用同一个起伏：膜平的时候不改变任何一处。 */
    @Test fun aFlatMembraneChangesNothing() {
        val skin = skin()
        skin.advance(0L, true, emptyList())
        assertEquals(0f, skin.most, 0f)
        assertTrue((0..90).all { skin.at(it * 10f) == 0f })
    }
}