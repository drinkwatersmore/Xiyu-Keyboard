/**
 * [INPUT]: 向 ChoiceMotion、LiquidShape、KeyMotion、TideWater 和 ToolLens 注入坐标与毫秒时间。
 * [OUTPUT]: 验证经典回弹、潮汐的压扁拉长和缩回、空格水波、水光的漂移，以及镜片伸缩。
 * [POS]: 默认键盘的主机测试，不依赖 Android 帧时钟。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** G4 主题动效只改变当前按键与刚松开的按键。 */
class KeyMotionTest {
    /** 潮汐松手后先拉长，再用更长的时间缩回。接缝处不跳帧，也不会第二次变形。 */
    @Test fun tideStretchesThenReturnsSlowly() {
        assertEquals(1f, KeyMotion.dewReturn(0), 0f)
        assertEquals(-KeyMotion.DEW_STRETCH, KeyMotion.dewReturn(KeyMotion.DEW_STRETCH_MS), .001f)
        assertEquals(0f, KeyMotion.dewReturn(KeyMotion.DEW_RETURN_MS), .001f)
        assertTrue(KeyMotion.DEW_RETURN_MS - KeyMotion.DEW_STRETCH_MS > 2 * KeyMotion.DEW_STRETCH_MS)
        var last = 1f
        for (ms in 1..KeyMotion.DEW_RETURN_MS) {
            val depth = KeyMotion.dewReturn(ms)
            assertTrue(kotlin.math.abs(depth - last) < .04f)
            assertTrue(if (ms <= KeyMotion.DEW_STRETCH_MS) depth <= last else depth >= last)
            last = depth
        }
    }

    /** 压扁时变宽变矮，拉长时变窄变高。宽键变得少一些，静止时与原样重合。 */
    @Test fun tideKeysKeepTheirVolume() {
        for (wide in listOf(false, true)) {
            assertEquals(1f, GlassKeys.dewWidth(0f, wide), 0f)
            assertTrue(GlassKeys.dewWidth(1f, wide) > 1f && GlassKeys.dewWidth(-1f, wide) < 1f)
        }
        assertEquals(1f, GlassKeys.dewHeight(0f), 0f)
        assertTrue(GlassKeys.dewHeight(1f) < 1f && GlassKeys.dewHeight(-1f) > 1f)
        assertTrue(GlassKeys.dewWidth(1f, true) < GlassKeys.dewWidth(1f, false))
    }
    /** 滑过格线时高光连续，停下后回到目标格中心。 */
    @Test fun letterChoicesCrossBoundaryAndSettle() {
        val lens = ChoiceMotion()
        lens.open(0, 0)
        assertFalse(lens.advance(200, true))
        lens.move(0, .999f, 220)
        assertTrue(lens.advance(220, true))
        val left = lens.center
        lens.move(1, 1.001f, 221)
        assertTrue(lens.advance(221, true))
        assertEquals(left, lens.center, .005f)
        assertTrue(lens.stretch in .4f..0.56f)
        assertFalse(lens.advance(380, true))
        assertEquals(1.5f, lens.center, .001f)
        assertEquals(0f, lens.stretch, .001f)
    }

    /** 反向滑动不沿用旧目标。新按键打断尚未结束的退出动画。 */
    @Test fun letterChoicesReverseAndReopen() {
        val lens = ChoiceMotion()
        lens.open(3, 10)
        lens.move(2, 2.1f, 47)
        lens.move(1, 1.2f, 57)
        lens.move(2, 2.2f, 66)
        lens.advance(66, true)
        assertTrue(lens.center in 2f..2.5f)
        lens.close(80, true)
        assertTrue(lens.advance(120, true))
        assertTrue(lens.opacity in .6f..0.8f)
        assertTrue(lens.grow < 1f)
        lens.open(0, 125)
        assertFalse(lens.closing)
        lens.advance(125, true)
        assertEquals(1f, lens.opacity, 0f)
        assertEquals(.5f, lens.center, 0f)
        lens.close(140, true)
        assertTrue(lens.advance(240, true))
        assertFalse(lens.advance(290, true))
        assertFalse(lens.closing)
    }

    /** 关闭动画和取消手势都不留下收回帧。 */
    @Test fun letterChoicesRespectReducedMotionAndCancel() {
        val lens = ChoiceMotion()
        lens.open(0, 0)
        lens.move(3, 3.99f, 10)
        assertFalse(lens.advance(11, false))
        assertEquals(3.5f, lens.center, 0f)
        assertEquals(1f, lens.grow, 0f)
        lens.close(15, false)
        assertFalse(lens.closing)
        lens.open(2, 20)
        lens.close(22, true)
        assertFalse(lens.advance(27, false))
        assertEquals(0f, lens.opacity, 0f)
    }

    /** 空格只在落点凹下去，水往两边拱起，远处不动。 */
    @Test fun spaceDipsOnlyUnderTheFinger() {
        val touch = LiquidShape.surface(0f, 1f, 0f)
        assertTrue(touch > 10f)
        for (d in 1..120) assertTrue(LiquidShape.surface(d.toFloat(), 1f, 0f) < touch)
        assertTrue(LiquidShape.surface(42f, 1f, 0f) < -3f)
        assertEquals(0f, LiquidShape.surface(140f, 1f, 0f), .05f)
        assertEquals(0f, LiquidShape.surface(0f, 0f, 1f), 0f)
    }

    /** 落指时波峰从手指边上推出去，松手后继续往外走。 */
    @Test fun spaceWaveTravelsOutward() {
        fun crest(depth: Float, travel: Float) = (0..160).minBy { LiquidShape.surface(it.toFloat(), depth, travel) }
        val pressing = crest(.5f, 0f)
        val pressed = crest(1f, 0f)
        val released = crest(1f, .1f)
        assertTrue(pressing < pressed && pressed < released)
        assertTrue(LiquidShape.surface(0f, -KeyMotion.DEW_STRETCH, .3f) < 0f)
    }
    /** 经典保持等比回弹。潮汐在回弹阶段保留这次的落点。 */
    @Test fun onlyTideCarriesSpaceTouchThroughRelease() {
        for (dew in listOf(false, true)) {
            val motion = KeyMotion(dew)
            motion.down(200f, 100f, 0L, touch = .23f)
            motion.up(100L)
            assertTrue(motion.advance(110L))
            assertEquals(if (dew) .23f else .5f, motion.at(200f, 100f)!!.touch, 0f)
            assertFalse(motion.advance(100L + KeyMotion.DEW_RETURN_MS))
        }
    }

    /** 停手后背景先照常流动，再慢下来，最后停住。中间没有突然的变化。 */
    @Test fun backgroundSlowsDownBeforeItStops() {
        assertEquals(1f, KeyMotion.flow(0L), 0f)
        assertEquals(1f, KeyMotion.flow(8_000L), 0f)
        assertEquals(0f, KeyMotion.flow(12_000L), 0f)
        assertEquals(0f, KeyMotion.flow(60_000L), 0f)
        for (ms in 0L until 13_000L step 16L) assertTrue(KeyMotion.flow(ms) - KeyMotion.flow(ms + 16L) in 0f..0.01f)
    }

    /** 光纹每帧只走一小步，走满一格后从头接上，长时间运行也不丢精度。 */
    @Test fun waterDriftsInSmallStepsWithoutASeam() {
        for (speed in listOf(1.7, -1.3)) for (from in listOf(0L, 86_400_000L)) {
            var last = TideWater.slide(from, speed)
            for (ms in from + 16L until from + 90_000L step 16L) {
                val now = TideWater.slide(ms, speed)
                assertTrue(now in 0f..1f)
                val step = kotlin.math.abs(now - last)
                assertTrue(minOf(step, 1f - step) in 1e-4f..1e-3f)
                last = now
            }
        }
    }
    /** 经典玻璃保留原有的下沉和回弹。潮汐压得更缓，松手后拉长，走完全程更久。 */
    @Test fun classicKeepsItsOriginalPressAndRebound() {
        val classic = KeyMotion()
        val tide = KeyMotion(dew = true)
        for (keys in listOf(classic, tide)) {
            keys.down(1f, 2f, 0)
            keys.up(15)
        }
        var lowest = 0f
        for (time in 0L until 240L) {
            classic.advance(time)
            tide.advance(time)
            val original = requireNotNull(classic.at(1f, 2f)).depth
            val drop = requireNotNull(tide.at(1f, 2f)).depth
            if (time == 25L) assertTrue(drop < original / 2)
            if (time == 76L) assertEquals(1f, drop, .001f)
            assertTrue(original > -.26f)
            lowest = minOf(lowest, drop)
        }
        assertEquals(-KeyMotion.DEW_STRETCH, lowest, .001f)
        assertFalse(classic.advance(240))
        val end = KeyMotion.DEW_PRESS_MS + KeyMotion.DEW_RETURN_MS
        assertTrue(tide.advance(end - 1))
        assertFalse(tide.advance(end))
    }
    /** 选词展开中途再输入，镜片从当前高度继续，不跳帧。 */
    @Test fun railReversesDuringTyping() {
        val rail = RailMotion()
        assertTrue(rail.advance(30f, 0, true))
        assertTrue(rail.advance(30f, 70, true))
        assertTrue(rail.value in 1f..29f)
        assertFalse(rail.advance(30f, 155, true))
        assertEquals(30f, rail.value, 0f)
        assertTrue(rail.advance(0f, 200, true))
        assertTrue(rail.advance(0f, 300, true))
        val mid = rail.value
        assertTrue(mid in 1f..29f)
        assertTrue(rail.advance(30f, 300, true))
        assertEquals(mid, rail.value, .001f)
        assertFalse(rail.advance(0f, 302, false))
        assertEquals(0f, rail.value, 0f)
    }

    /** 滑选不打断上一键的缩回，相邻位置保持静止。按住不动时停帧，松手后重新开始。 */
    @Test fun slideHoldAndReleaseAreIndependent() {
        motion.down(1f, 2f, 0)
        motion.down(2f, 2f, 60)
        motion.advance(170)
        assertTrue(motion.depth(1f, 2f) < 0f)
        assertEquals(1f, motion.depth(2f, 2f), 0f)
        assertTrue(motion.at(1.5f, 2f) == null)
        assertFalse(motion.advance(450))
        assertEquals(0f, requireNotNull(motion.at(2f, 2f)).travel, 0f)
        motion.up(455)
        assertTrue(motion.advance(550))
        assertTrue(requireNotNull(motion.at(2f, 2f)).let { it.depth < 0f && it.travel > 0f })
        motion.clear()
        assertFalse(motion.advance(551))
    }

    /** 镜片横移拉长，手指静止后停止刷新。 */
    @Test fun toolLensFollowsAndSettles() {
        val lens = ToolLens()
        lens.down(20f, 10)
        lens.move(80f, 48f, 80)
        assertTrue(lens.advance(81, true))
        assertEquals(80f, lens.x, 0f)
        assertTrue(lens.width > lens.height)
        assertFalse(lens.advance(200, true))
        assertTrue(lens.visible)
        assertEquals(lens.height, lens.width, 0f)
        lens.up(220)
        assertTrue(lens.advance(240, true))
        assertFalse(lens.advance(350, true))
        assertFalse(lens.visible)
    }

    /** 关闭动画后松手立即清除。取消时不能继续放大。 */
    @Test fun toolLensRespectsReducedMotionAndCancellation() {
        val lens = ToolLens()
        lens.down(10f, 0)
        assertFalse(lens.advance(0, false))
        assertTrue(lens.visible)
        lens.up(1)
        assertFalse(lens.advance(2, false))
        assertFalse(lens.visible)
        lens.down(40f, 100)
        lens.clear()
        assertFalse(lens.advance(101, true))
    }

    private val motion = KeyMotion(dew = true)

    /** 同一帧内按下并松开时仍能看见下沉和小幅回弹。 */
    @Test fun tapBetweenFrames() {
        val motion = KeyMotion()
        motion.down(2f, 3f, 100)
        motion.up(102)
        assertTrue(motion.advance(116))
        assertTrue(motion.depth(2f, 3f) in .4f..1f)
        assertEquals(0f, motion.depth(3f, 2f), 0f)
        assertTrue(motion.advance(150))
        assertEquals(1f, motion.depth(2f, 3f), 0f)
        for (ms in 151L until 340L) {
            assertTrue(motion.advance(ms))
            val scale = 1f - GlassKeys.SCALE_DEPTH * motion.depth(2f, 3f)
            assertTrue(scale in .94f..1.016f)
            if (ms == 245L) assertEquals(1.015f, scale, .0001f)
        }
        assertFalse(motion.advance(340))
        assertEquals(0f, motion.depth(2f, 3f), 0f)
    }

    /** 按住不动时停止刷新，松手时重新开始。 */
    @Test fun longHoldSleeps() {
        motion.down(1f, 2f, 0)
        assertFalse(motion.advance(5000))
        assertEquals(1f, motion.depth(1f, 2f), 0f)
        motion.up(5001)
        assertTrue(motion.advance(5010))
        assertFalse(motion.advance(5001 + KeyMotion.DEW_RETURN_MS))
    }

    /** 滑动时分开跟踪各键，回到原键时覆盖旧回弹。 */
    @Test fun slideAndRepeat() {
        val motion = KeyMotion()
        motion.down(1f, 2f, 0)
        motion.down(2f, 2f, 55)
        motion.advance(150)
        assertTrue(motion.depth(1f, 2f) < 0f)
        assertEquals(1f, motion.depth(2f, 2f), 0f)
        motion.down(1f, 2f, 151)
        motion.advance(167)
        assertTrue(motion.depth(1f, 2f) > 0f)
        assertTrue(motion.depth(2f, 2f) > 0f)
    }

    /** 连续滑过多键后保留当前键。中断时不再请求帧。 */
    @Test fun rapidSlideAndClear() {
        repeat(30) { motion.down(it.toFloat(), 0f, it.toLong()) }
        motion.advance(110)
        assertEquals(1f, motion.depth(29f, 0f), 0f)
        motion.clear()
        assertFalse(motion.advance(90))
        repeat(30) { assertEquals(0f, motion.depth(it.toFloat(), 0f), 0f) }
    }
}
