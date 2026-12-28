/**
 * [INPUT]: 依赖 TabTrack 的 hold、release、cling、between 与 crossed。
 * [OUTPUT]: 验证水珠在途经的格子上被挂住、换算能还原，以及碰上与挣脱各只算一次。
 * [POS]: settings/ 的主机测试。动画本身在手机上看。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks where the tab bar's drop is caught, and when it touches and leaves a tab. */
class TabTrackTest {
    private val middle = 1..2

    /** A drop near the middle of a tab on its way hardly moves, and has caught up half a tab later. */
    @Test
    fun aTabOnTheWayHoldsTheDrop() {
        assertTrue(hold(1.2f, middle, 2.6f) - 1f < .06f)
        assertEquals(1.5f, hold(1.4999f, middle, 2.6f), .001f)
        assertEquals(1.5f, hold(1.5001f, middle, 2.6f), .001f)
        assertEquals(.8f, 2f - hold(1.2f, IntRange.EMPTY, 2.6f), .001f)
    }

    /** The first and the last tab do not hold a finger that drags to them. */
    @Test
    fun theEndsLetTheDropFollow() {
        assertEquals(.3f, hold(.3f, middle, 2.6f), 0f)
        assertEquals(2.8f, hold(2.8f, middle, 2.6f), 0f)
    }

    /** The drop never goes back while the finger goes on. */
    @Test
    fun theDropOnlyMovesOnward() {
        val places = (0..300).map { hold(it / 100f, middle, 2.6f) }
        assertTrue(places.zipWithNext().all { (a, b) -> b >= a })
    }

    /** Letting go and tapping again start from where the drop is drawn. */
    @Test
    fun releaseUndoesHold() {
        for (at in listOf(.2f, .7f, 1.1f, 1.45f, 2.3f, 2.9f)) assertEquals(at, release(hold(at, middle, 2.6f), middle, 2.6f), .002f)
    }

    /** The tail stays on the tab it touched while the head is well on its way, and lets go at the next one. */
    @Test
    fun theTailClings() {
        assertTrue(cling(1.6f, 1) - 1f < .02f)
        assertTrue(1f - cling(.4f, 1) < .02f)
        assertEquals(2f, cling(2f, 1), 0f)
        assertEquals(2f, cling(2.7f, 1), 0f)
    }

    /** Only the tabs between two others catch: not the goal, and not the one the drop rests on. */
    @Test
    fun onlyTabsOnTheWayCatch() {
        assertEquals(listOf(1, 2), between(0f, 3).toList())
        assertEquals(listOf(1, 2), between(3f, 0).toList())
        assertEquals(listOf(2), between(.98f, 3).toList())
        assertTrue(between(0f, 1).isEmpty())
        assertTrue(between(2f, 1).isEmpty())
        assertTrue(between(2f, 2).isEmpty())
    }

    /** Each mark counts once, in the order it is passed, also when one step jumps over several. */
    @Test
    fun marksAreCrossedOnce() {
        val steps = (0..30).map { it / 10f }
        assertEquals(listOf(1, 2, 3), steps.zipWithNext().flatMap { (a, b) -> crossed(a, b, -.16f, 3) })
        assertEquals(listOf(2, 1, 0), steps.reversed().zipWithNext().flatMap { (a, b) -> crossed(a, b, -.16f, 3) })
        assertEquals(listOf(1, 2), crossed(.5f, 2.6f, .42f, 3))
        assertTrue(crossed(1f, 1f, 0f, 3).isEmpty())
    }
}