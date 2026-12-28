/**
 * [INPUT]: 向 FlickFeel 注入手指行程和毫秒时间，向 CellArt.narrow 注入格子的宽和邻居。
 * [OUTPUT]: 验证上滑、回滑、换字和松手时的震动，以及哪些格子能存窄图。
 * [POS]: 主机端验证节奏，不评估真机马达的手感，也不比较画面。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the vibration that follows a flick on a letter key (`feel.flick`). */
class FlickFeelTest {
    private val feel = FlickFeel()

    /** 慢慢滑过 [pulls]，换字由越过 1 决定。返回每一下和它发生时的行程。 */
    private fun slide(vararg pulls: Float): List<Pair<Float, Pulse>> {
        var over = false
        return pulls.toList().mapIndexedNotNull { i, pull ->
            val now = pull > 1f
            val turned = now != over
            over = now
            feel.move(pull, turned, 100L + 40L * i, .55f)?.let { pull to it }
        }
    }

    /** 上滑时逐格变重，换字最重。滑回来经过同样的刻度，逐格变轻。 */
    @Test fun ticksFollowTheFingerBothWays() {
        feel.start()
        val up = slide(.1f, .2f, .3f, .4f, .5f, .6f, .7f, .8f, .9f, 1.05f, 1.2f)
        assertEquals(listOf(.4f, .6f, .8f, 1.05f, 1.2f), up.map { it.first })
        assertTrue(up[0].second.strength < up[1].second.strength && up[1].second.strength < up[2].second.strength)
        assertEquals(up.maxOf { it.second.strength }, up[3].second.strength, 0f)
        val back = listOf(.95f to true, .8f to false, .6f to false, .4f to false, .2f to false, 0f to false)
            .mapIndexedNotNull { i, (pull, turned) -> feel.move(pull, turned, 900L + 40L * i, .55f) }
        assertEquals(4, back.size)
        assertTrue(back.zipWithNext().all { (a, b) -> a.strength > b.strength })
    }

    /** 普通点按时的手抖不震，停在一格边上来回抖也不会连着震。 */
    @Test fun restingFingerStaysQuiet() {
        feel.start()
        assertTrue(slide(.05f, -.1f, .3f, .1f, -.3f).isEmpty())
        feel.start()
        assertNotNull(feel.move(.61f, false, 100, .55f))
        for (i in 1..10) assertNull(feel.move(if (i % 2 == 0) .61f else .59f, false, 100L + 40L * i, .55f))
    }

    /** 滑得再快，两下之间也留出马达分得开的时间。换字的一下不受限制。 */
    @Test fun fastFlickKeepsTicksApart() {
        feel.start()
        assertNotNull(feel.move(.5f, false, 100, .55f))
        assertNull(feel.move(.9f, false, 108, .55f))
        assertNotNull(feel.move(1.1f, true, 112, .55f))
    }

    /** 向下滑与向上滑一样有刻度。力度最大时不超过马达的上限。 */
    @Test fun downwardFlickAndStrongestStayInRange() {
        feel.start()
        val down = listOf(-.4f, -.6f, -.8f, -1f, -1.2f, -1.4f).mapIndexedNotNull { i, pull -> feel.move(pull, i == 3, 100L + 40L * i, .9f) }
        assertEquals(6, down.size)
        assertTrue(down.all { it.strength in 0f..1f })
    }

    /** 松手后的三下落在水滴缩回的那段时间里，一下比一下轻，彼此分得开。 */
    @Test fun settleFollowsTheReturningDrop() {
        val pulses = feel.settle(.55f)
        val starts = DeleteBuzzPlan.onsets(pulses)
        assertEquals(3, pulses.size)
        assertTrue(starts.first() > KeyMotion.DEW_STRETCH_MS && DeleteBuzzPlan.span(pulses) < KeyMotion.DEW_RETURN_MS)
        assertTrue(pulses.zipWithNext().all { (a, b) -> a.strength > b.strength && b.gapMs > 0 })
    }

    /** 宽的格子只存两端。上面或下面并排两格时中段有水颈，窄的格子没有可拉宽的中段，都存原宽。 */
    @Test fun onlyPlainWideCellsAreNarrowed() {
        val small = CellArt.narrow(1320, Joins(up = true, down = true), 94f, 3.75f)
        assertTrue(small < 400 && small % 2 == 1)
        assertEquals(small, CellArt.narrow(700, Joins.NONE, 94f, 3.75f))
        assertEquals(1320, CellArt.narrow(1320, Joins(up = true, split = true), 94f, 3.75f))
        assertEquals(1320, CellArt.narrow(1320, Joins(down = true, wide = true), 94f, 3.75f))
        assertEquals(200, CellArt.narrow(200, Joins.NONE, 94f, 3.75f))
    }
}
