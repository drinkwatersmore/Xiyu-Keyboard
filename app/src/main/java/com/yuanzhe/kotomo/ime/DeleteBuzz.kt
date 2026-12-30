/**
 * [INPUT]: 依赖删除阶段、重复间隔和按阶段顺序查询的硬件脉冲时长。
 * [OUTPUT]: DeleteBuzzPlan 安排连删的声震节拍，DeleteBuzzer 发送成串的触觉反馈。
 * [POS]: 响应输入法实际执行的连删，也替 FlickFeel 播放字母键上下滑的震动。不参与单次点按。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/** What one repeat of a held backspace deletes: a letter, words, or a line. */
enum class DeleteStage { LETTER, WORD, LINE }

/**
 * One pulse of a vibration: of a delete, or of a flick on a letter key.
 * [gapMs] is the silence before it (after the pulse before it ended; 0 for the first),
 * [strength] 0..1, [lengthMs] the pulse's own length.
 */
data class Pulse(val gapMs: Int, val strength: Float, val lengthMs: Int)

/**
 * Plans the vibration of a held backspace: at most one pulse per deletion within the repeat, each
 * stage stronger and a little longer than the one before it (letters: a light tick, words: a
 * firmer knock, lines: a heavy thump), and never two pulses so close that they run together.
 *
 * Notes: pure planning, so it can be tested; [DeleteBuzzer] plays it.
 */
object DeleteBuzzPlan {
    /** The least silence between two pulses, so each is felt on its own. */
    const val MIN_GAP_MS = 18

    /** Silence kept after the last pulse before the next repeat's first one. */
    const val TAIL_MS = 20

    /** The strength and length of one pulse of [stage]. */
    fun pulseOf(stage: DeleteStage): Pair<Float, Int> = when (stage) {
        DeleteStage.LETTER -> 0.35f to 8
        DeleteStage.WORD -> 0.65f to 14
        DeleteStage.LINE -> 1f to 26
    }

    /**
     * The pulses for [count] deletions of [stage] carried out within one repeat of [intervalMs]:
     * evenly spread over it, with at least [MIN_GAP_MS] between them and [TAIL_MS] after.
     * Returns: nothing for no deletion; if the pulses cannot all fit, fewer of them.
     */
    fun plan(stage: DeleteStage, count: Int, intervalMs: Int, measuredMs: Int? = null): List<Pulse> {
        if (count <= 0) return emptyList()
        val (strength, standard) = pulseOf(stage)
        val length = measuredMs?.takeIf { it > 0 } ?: standard
        // How many pulses (each with its gap) fit in the repeat, apart from the tail.
        val room = intervalMs - TAIL_MS
        val fit = ((room + MIN_GAP_MS) / (length + MIN_GAP_MS)).coerceAtLeast(1)
        val n = minOf(count, fit)
        val gap = if (n == 1) 0 else ((room - n * length) / (n - 1)).coerceAtLeast(MIN_GAP_MS)
        return List(n) { i -> Pulse(if (i == 0) 0 else gap, strength, length) }
    }

    /** The most a plan's pulses and gaps add up to, in milliseconds. */
    fun span(pulses: List<Pulse>): Int = pulses.sumOf { it.gapMs + it.lengthMs }

    /** When each pulse starts, in milliseconds from the first plan's start (the clicks follow these). */
    fun onsets(pulses: List<Pulse>): List<Int> {
        var at = 0
        return pulses.map { p ->
            at += p.gapMs
            val start = at
            at += p.lengthMs
            start
        }
    }
}

/**
 * Plays [DeleteBuzzPlan]'s and [FlickFeel]'s pulses on the phone's vibrator, as a touch vibration (so the system's
 * touch feedback setting still applies): crisp primitives where the motor has them, else a waveform
 * with the strength as amplitude, else plain on/off pulses of the same lengths.
 *
 * Notes: main thread. Cheap to create; the vibrator is looked up once.
 */
class DeleteBuzzer(private val context: Context) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()?.takeIf { it.hasVibrator() }

    private val primitives: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && runCatching {
        vibrator?.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_THUD,
        ) == true
    }.getOrDefault(false)

    private val amplitude: Boolean = vibrator?.hasAmplitudeControl() == true

    /** How long each primitive takes on this motor, by stage (API 31+; else a typical length). */
    private val primitiveMs: Map<DeleteStage, Int> = run {
        val typical = mapOf(DeleteStage.LETTER to 6, DeleteStage.WORD to 14, DeleteStage.LINE to 26)
        if (!primitives || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@run typical
        // The returned durations follow the argument order, matching DeleteStage.entries.
        val measured = runCatching {
            vibrator?.getPrimitiveDurations(
                VibrationEffect.Composition.PRIMITIVE_TICK,
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                VibrationEffect.Composition.PRIMITIVE_THUD,
            )
        }.getOrNull()
        if (measured == null || measured.size != 3) typical
        else DeleteStage.entries.zip(measured.toList()).associate { (stage, ms) -> stage to (if (ms > 0) ms else typical.getValue(stage)) }
    }

    /**
     * The pulses for [count] deletions of [stage] done within one repeat of [intervalMs]: the plan,
     * with the motor's own primitive lengths deciding the gaps so pulses stay apart on any phone.
     * The clicks of the same deletions follow these pulses' starts ([DeleteBuzzPlan.onsets]).
     */
    fun pulsesFor(stage: DeleteStage, count: Int, intervalMs: Int): List<Pulse> =
        DeleteBuzzPlan.plan(stage, count, intervalMs, if (primitives) primitiveMs.getValue(stage) else null)

    /**
     * Vibrates [pulses] (from [pulsesFor]) for [stage].
     * Inputs: [feedbackOn] the person's haptics setting.
     */
    fun play(stage: DeleteStage, pulses: List<Pulse>, feedbackOn: Boolean) = play(
        when (stage) {
            DeleteStage.LETTER -> VibrationEffect.Composition.PRIMITIVE_TICK
            DeleteStage.WORD -> VibrationEffect.Composition.PRIMITIVE_CLICK
            DeleteStage.LINE -> VibrationEffect.Composition.PRIMITIVE_THUD
        },
        pulses, feedbackOn,
    )

    /** 播放字母键上下滑的震动。[firm] 是换字的一下，用脆的点击，其余用轻刻度。新的一下会接替还没震完的。 */
    fun slide(pulses: List<Pulse>, firm: Boolean, feedbackOn: Boolean) =
        play(if (firm) VibrationEffect.Composition.PRIMITIVE_CLICK else VibrationEffect.Composition.PRIMITIVE_TICK, pulses, feedbackOn)

    /** Vibrates [pulses], each as the motor's [primitive] where it has them. */
    private fun play(primitive: Int, pulses: List<Pulse>, feedbackOn: Boolean) {
        val v = vibrator ?: return
        if (!feedbackOn || !touchFeedbackOn()) return
        if (pulses.isEmpty()) return
        val effect = runCatching { effectFor(primitive, pulses) }.getOrNull() ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
            }
        }
    }

    /** Stops a pulse still running (the key was let go). */
    fun cancel() {
        runCatching { vibrator?.cancel() }
    }

    private fun effectFor(primitive: Int, pulses: List<Pulse>): VibrationEffect? {
        if (primitives) {
            val composition = VibrationEffect.startComposition()
            pulses.forEach { composition.addPrimitive(primitive, it.strength, it.gapMs) }
            return composition.compose()
        }
        // A waveform: [pause, on, pause, on, …] with the strength as amplitude when the motor has it.
        val timings = LongArray(pulses.size * 2)
        val amplitudes = IntArray(pulses.size * 2)
        pulses.forEachIndexed { i, p ->
            timings[i * 2] = p.gapMs.toLong()
            timings[i * 2 + 1] = p.lengthMs.toLong()
            amplitudes[i * 2 + 1] = if (amplitude) (p.strength * 255).toInt().coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
        }
        // The first pause is zero, which a waveform does not take as its first timing.
        val from = if (timings[0] == 0L) 1 else 0
        return if (amplitude) {
            VibrationEffect.createWaveform(timings.copyOfRange(from, timings.size), amplitudes.copyOfRange(from, amplitudes.size), -1)
        } else {
            VibrationEffect.createWaveform(timings, -1)
        }
    }

    /** The system's "touch feedback" switch (the vibration of taps), read at most once a second. */
    private var checkedAt = 0L
    private var allowed = true
    private fun touchFeedbackOn(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - checkedAt > 1000) {
            checkedAt = now
            allowed = runCatching {
                Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
            }.getOrDefault(true)
        }
        return allowed
    }
}
