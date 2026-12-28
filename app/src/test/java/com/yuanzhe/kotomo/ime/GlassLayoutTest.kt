/**
 * [INPUT]: 依赖 Joins、packRows、laneJoins、ToolLens 和 List<Drop>.hull，时间与尺寸由测试给出。
 * [OUTPUT]: 验证玻璃格的邻居、候选词分行、瀑布流的上下关系、工具栏水滴的尾巴和一组水滴的外框。
 * [POS]: 两个玻璃主题排版规则的主机测试，不启动 Android 界面。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.ime.clipboard.laneJoins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassLayoutTest {
    /** 水颈只长在有邻居的一侧。最后一行没排满时，缺口旁边不长。 */
    @Test fun onlyMovingBackdropsDriveTheClock() { // critic B8: the still frosted backdrop asks for no frames
        assertTrue(GlassKeys.moves(picture = false, tidal = true, backdrop = com.yuanzhe.kotomo.settings.ClassicBackdrop.FROST))
        listOf(com.yuanzhe.kotomo.settings.ClassicBackdrop.AURORA, com.yuanzhe.kotomo.settings.ClassicBackdrop.SOFT, com.yuanzhe.kotomo.settings.ClassicBackdrop.PEARL).forEach {
            assertTrue(GlassKeys.moves(picture = false, tidal = false, backdrop = it))
        }
        assertFalse(GlassKeys.moves(picture = false, tidal = false, backdrop = com.yuanzhe.kotomo.settings.ClassicBackdrop.FROST))
        assertFalse(GlassKeys.moves(picture = true, tidal = true, backdrop = com.yuanzhe.kotomo.settings.ClassicBackdrop.AURORA))
    }

    @Test fun toolRowsFillTheFirstScreenWithoutAHalfRow() { // critic B9
        // Two of four rows fit in 200: each grows to (200 - 6) / 2, so the third starts just below.
        assertEquals(97f, toolRowHeight(viewport = 200f, rows = 4, gap = 6f, row = 74f)!!, .001f)
        // Classic Glass: no gap between rows.
        assertEquals(100f, toolRowHeight(viewport = 200f, rows = 3, gap = 0f, row = 74f)!!, .001f)
    }

    @Test fun toolRowsKeepTheirHeightWhenNothingIsCut() { // negative cases of B9
        assertEquals(null, toolRowHeight(viewport = 400f, rows = 3, gap = 6f, row = 74f)) // every row fits
        assertEquals(null, toolRowHeight(viewport = 50f, rows = 3, gap = 6f, row = 74f)) // not one row fits
        assertEquals(null, toolRowHeight(viewport = 147f, rows = 3, gap = 0f, row = 74f)) // one row would stretch past 1.5×
        assertEquals(3, toolRows(9))
        assertEquals(2, toolRows(8))
    }

    @Test fun commitUpToHereNamesTheLastSegment() { // critic C1
        assertEquals(4, commitThrough(com.yuanzhe.kotomo.R.string.segment_commit_here, focus = 3))
        assertEquals(1, commitThrough(com.yuanzhe.kotomo.R.string.segment_commit_here, focus = 0))
        // Negative: the whole sentence chosen, or Japanese mode's Shorter, keep their own label.
        assertEquals(null, commitThrough(com.yuanzhe.kotomo.R.string.segment_commit_here, focus = null))
        assertEquals(null, commitThrough(com.yuanzhe.kotomo.R.string.segment_shorter, focus = 2))
    }

    @Test fun gridCellsJoinOnlyTheirNeighbours() {
        assertEquals(Joins(right = true, down = true), Joins.grid(0, 5, 3))
        assertEquals(Joins(left = true, up = false, right = false, down = false), Joins.grid(2, 5, 3))
        assertEquals(Joins(left = true, up = true), Joins.grid(4, 5, 3))
        assertEquals(Joins.NONE, Joins.grid(0, 1, 3))
    }

    /** 相接是相互的：左边的格说右边有邻居，右边的格也说左边有。 */
    @Test fun joinsAreMutual() {
        val columns = 4
        for (count in 1..13) for (i in 0 until count) {
            val own = Joins.grid(i, count, columns)
            if (own.right) assertTrue(Joins.grid(i + 1, count, columns).left)
            if (own.down) assertTrue(Joins.grid(i + columns, count, columns).up)
        }
    }

    /** 候选词不丢、不重复、不换序，每行都放得下。 */
    @Test fun wordsKeepTheirOrderAcrossRows() {
        val widths = floatArrayOf(50f, 60f, 44f, 200f, 44f, 44f, 120f)
        val rows = packRows(widths, 200f, 6f)
        assertEquals(widths.indices.toList(), rows.flatMap { it.toList() })
        for (row in rows) assertTrue(row.sumOf { widths[it].toDouble() } + 6 * (row.count() - 1) <= 200.0)
        assertEquals(0..2, rows.first())
        assertEquals(emptyList<IntRange>(), packRows(FloatArray(0), 200f, 6f))
    }

    /** 瀑布流的卡片放进最短的一列，上下邻居也按这一列算。 */
    @Test fun lanesJoinTheCardAbove() {
        val joins = laneJoins(listOf(100f, 40f, 40f, 40f), 2, 6f)
        assertEquals(Joins.NONE, joins[0])
        assertEquals(Joins(down = true), joins[1])
        assertEquals(Joins(up = true, down = true), joins[2])
        assertEquals(Joins(up = true), joins[3])
        assertEquals(listOf(Joins(down = true), Joins(up = true)), laneJoins(listOf(10f, 10f), 1, 6f))
    }

    /** 手指横移时尾巴落在后面，停下后追上，中途不越过手指。 */
    @Test fun theDropTrailsTheFingerThenCatchesUp() {
        val lens = ToolLens()
        lens.down(100f, 1_000L)
        assertEquals(100f, lens.tail, 0f)
        lens.move(160f, 60f, 1_016L)
        var last = 100f
        for (now in 1_016L..1_600L step 8) {
            lens.advance(now, animate = true)
            assertTrue(lens.tail in last..160f)
            last = lens.tail
        }
        assertEquals(160f, last, .01f)
    }

    /** 系统关闭动画时没有尾巴和形变，松手立刻消失。 */
    @Test fun theDropStaysStillWithoutAnimations() {
        val lens = ToolLens()
        lens.down(100f, 0L)
        lens.move(160f, 60f, 16L)
        assertFalse(lens.advance(20L, animate = false))
        assertEquals(listOf(160f, 1f, 1f), listOf(lens.tail, lens.width, lens.height))
        lens.up(30L)
        lens.advance(31L, animate = false)
        assertFalse(lens.visible)
    }

    /** 上下两滴按共同的外框打光。 */
    @Test fun hullCoversEveryDrop() {
        val hull = listOf(Drop(10f, 40f, 30f, 30f, 15f), Drop(0f, 0f, 60f, 36f, 18f)).hull()
        assertEquals(Drop(0f, 0f, 60f, 70f, 15f), hull)
    }
}
