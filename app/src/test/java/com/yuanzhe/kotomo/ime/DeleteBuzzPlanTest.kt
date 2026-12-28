/**
 * [INPUT]: 依赖按键动作和马达脉冲计划。
 * [OUTPUT]: 验证按键反馈类型、连删间隔与声音节拍。
 * [POS]: 主机端验证时序，不评估真机马达的力度。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.settings.HapticStrength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the held backspace's vibration plan: a pulse per deletion, stronger per stage, never merged. */
class DeleteBuzzPlanTest {
    /** 潮汐的系统刻度与固定强度都区别于经典。三档仍能区分。 */
    @Test fun tidalTapsAreSofter() {
        val taps = KeyFeedback()
        assertEquals(android.view.HapticFeedbackConstants.SEGMENT_FREQUENT_TICK, taps.press(KeyAction.Text("a"), 0, 34, true))
        assertEquals(android.view.HapticFeedbackConstants.CLOCK_TICK, taps.press(KeyAction.Space, 80, 29, true))
        var previous = 0
        for (strength in listOf(HapticStrength.LIGHT, HapticStrength.MEDIUM, HapticStrength.STRONG)) {
            val a = KeyVibration.softAmplitudes(strength)
            assertTrue(a[0] < a[1] && a[1] > a[2] && a[2] > a[3] && a[3] > 0)
            assertTrue(a[1] > previous && a[1] < KeyVibration.share(strength, false) * 255)
            previous = a[1]
        }
    }

    /** 慢马达在一个周期内放不下三次震动，应减少脉冲而不延长周期。 */
    @Test fun slowMotorLeavesTimeBeforeNextRepeat() {
        val plan = DeleteBuzzPlan.plan(DeleteStage.WORD, 3, 110, measuredMs = 27)
        assertEquals(2, plan.size)
        assertTrue(DeleteBuzzPlan.span(plan) + DeleteBuzzPlan.TAIL_MS <= 110)
    }

    /** 连打轻触，停顿后的空格及退格加重。旧系统不请求确认效果。 */
    @Test fun feedbackFollowsActionAndPace() {
        val taps = KeyFeedback()
        assertEquals(android.view.HapticFeedbackConstants.KEYBOARD_TAP, taps.press(KeyAction.Text("a"), 0, 34))
        assertEquals(android.view.HapticFeedbackConstants.KEYBOARD_TAP, taps.press(KeyAction.Space, 42, 34))
        assertEquals(android.view.HapticFeedbackConstants.VIRTUAL_KEY, taps.press(KeyAction.Space, 180, 34))
        assertEquals(android.view.HapticFeedbackConstants.VIRTUAL_KEY, taps.press(KeyAction.Backspace, 280, 34))
        assertEquals(android.view.HapticFeedbackConstants.VIRTUAL_KEY, taps.press(KeyAction.Enter, 420, 26))
        assertEquals(android.view.HapticFeedbackConstants.CONFIRM, taps.press(KeyAction.Enter, 530, 34))
    }

    @Test
    fun noDeletionMakesNoPulse() {
        assertTrue(DeleteBuzzPlan.plan(DeleteStage.LETTER, 0, 50).isEmpty())
    }

    @Test
    fun oneDeletionIsOnePulse() {
        assertEquals(1, DeleteBuzzPlan.plan(DeleteStage.LETTER, 1, 50).size)
        assertEquals(1, DeleteBuzzPlan.plan(DeleteStage.LINE, 1, 450).size)
    }

    @Test
    fun eachStageIsStrongerAndLongerThanTheOneBefore() {
        val letter = DeleteBuzzPlan.pulseOf(DeleteStage.LETTER)
        val word = DeleteBuzzPlan.pulseOf(DeleteStage.WORD)
        val line = DeleteBuzzPlan.pulseOf(DeleteStage.LINE)
        assertTrue(letter.first < word.first && word.first < line.first)
        assertTrue(letter.second < word.second && word.second < line.second)
    }

    @Test
    fun severalWordsMakeSeveralPulsesThatStayApart() {
        val pulses = DeleteBuzzPlan.plan(DeleteStage.WORD, 3, 110)
        assertEquals(3, pulses.size)
        // Every pulse after the first starts a clear gap after the one before ended.
        assertTrue(pulses.drop(1).all { it.gapMs >= DeleteBuzzPlan.MIN_GAP_MS })
        // And the whole plan ends before the next repeat's first pulse, with the tail to spare.
        assertTrue(DeleteBuzzPlan.span(pulses) <= 110 - DeleteBuzzPlan.TAIL_MS)
    }

    @Test
    fun pulsesThatCannotAllFitAreFewerNotMerged() {
        val pulses = DeleteBuzzPlan.plan(DeleteStage.WORD, 10, 110)
        assertTrue(pulses.size in 1..9)
        assertTrue(pulses.drop(1).all { it.gapMs >= DeleteBuzzPlan.MIN_GAP_MS })
        assertTrue(DeleteBuzzPlan.span(pulses) <= 110 - DeleteBuzzPlan.TAIL_MS + DeleteBuzzPlan.MIN_GAP_MS)
    }

    @Test
    fun aLetterRepeatLeavesRoomBeforeTheNext() {
        // One letter every 50 ms: the 8 ms pulse is followed by the tail, so two repeats never run together.
        val pulse = DeleteBuzzPlan.plan(DeleteStage.LETTER, 1, 50).single()
        assertTrue(pulse.lengthMs + DeleteBuzzPlan.TAIL_MS < 50)
    }

    @Test
    fun clicksStartWhereThePulsesStart() {
        val pulses = DeleteBuzzPlan.plan(DeleteStage.WORD, 3, 110)
        val onsets = DeleteBuzzPlan.onsets(pulses)
        assertEquals(3, onsets.size)
        assertEquals(0, onsets.first())
        // Each click starts after the pulse before it ended, plus the gap: never on top of it.
        for (i in 1 until onsets.size) {
            assertEquals(onsets[i - 1] + pulses[i - 1].lengthMs + pulses[i].gapMs, onsets[i])
            assertTrue(onsets[i] - onsets[i - 1] >= pulses[i - 1].lengthMs + DeleteBuzzPlan.MIN_GAP_MS)
        }
    }

    @Test
    fun theClicksGrowDeeperAndLongerWithTheStage() {
        val letter = KeySound.Click.DELETE
        val word = KeySound.Click.DELETE_WORD
        val line = KeySound.Click.DELETE_LINE
        assertTrue(letter.pitch > word.pitch && word.pitch > line.pitch)
        assertTrue(letter.body > word.body && word.body > line.body)
        assertTrue(letter.lengthMs < word.lengthMs && word.lengthMs < line.lengthMs)
        // What can be heard of the word click (until it falls under 5% of its peak) is over before the
        // next word's click at the planned spacing, so the clicks stay apart as the pulses do.
        val pcm = word.pcm()
        val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
        val audibleMs = (pcm.indexOfLast { kotlin.math.abs(it.toInt()) > peak / 20 } + 1) * 1000 / KeySound.RATE
        val onsets = DeleteBuzzPlan.onsets(DeleteBuzzPlan.plan(DeleteStage.WORD, 3, 110))
        assertTrue("audible $audibleMs ms", onsets[1] - onsets[0] >= audibleMs)
    }
}
