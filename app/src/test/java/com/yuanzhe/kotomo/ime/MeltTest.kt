/**
 * [INPUT]: 向 Melt 注入毫秒时间和手指是否按着。
 * [OUTPUT]: 验证手指停下才化开、再动时冒出来、松手后一路化完，以及关闭动画时的两种状态。
 * [POS]: 工具栏手指水滴融进膜里的主机测试。FingerDrop 的走法由 TabTrack 的测试覆盖，好不好看在手机上看。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks when the finger's drop melts into the toolbar's membrane. */
class MeltTest {
    /** 手指一直在动时水滴不化。 */
    @Test fun staysADropWhileTheFingerMoves() {
        val melt = Melt().apply { start(0L) }
        for (now in 16L..800L step 16L) {
            melt.stir(now)
            melt.advance(now, true, held = true)
            assertEquals(0f, melt.at, 0f)
        }
    }

    /** 停下片刻后只进不退地化开，半秒内化完。 */
    @Test fun meltsOnceTheFingerRests() {
        val melt = Melt().apply { start(0L) }
        melt.advance(64L, true, held = true)
        assertEquals(0f, melt.at, 0f)
        var before = 0f
        for (now in 80L..512L step 16L) {
            melt.advance(now, true, held = true)
            assertTrue(melt.at >= before)
            before = melt.at
        }
        assertEquals(1f, melt.at, 0f)
    }

    /** 化开之后再滑动，水滴很快冒出来。 */
    @Test fun comesBackWhenTheFingerMovesOn() {
        val melt = Melt().apply { start(0L) }
        for (now in 16L..640L step 16L) melt.advance(now, true, held = true)
        for (now in 656L..800L step 16L) {
            melt.stir(now)
            melt.advance(now, true, held = true)
        }
        assertEquals(0f, melt.at, 0f)
    }

    /** 滑动途中松手，不等停稳就开始化，从不倒退。 */
    @Test fun meltsAtOnceWhenReleased() {
        val melt = Melt().apply { start(0L) }
        melt.stir(100L)
        melt.advance(100L, true, held = true)
        melt.advance(116L, true, held = false)
        assertTrue(melt.at > 0f)
        for (now in 132L..340L step 16L) melt.advance(now, true, held = false)
        assertEquals(1f, melt.at, 0f)
    }

    /** 系统关闭动画时，按住一直是水滴，松手就没了。 */
    @Test fun jumpsWithoutMotion() {
        val melt = Melt().apply { start(0L) }
        melt.advance(900L, false, held = true)
        assertEquals(0f, melt.at, 0f)
        melt.advance(916L, false, held = false)
        assertEquals(1f, melt.at, 0f)
    }
}