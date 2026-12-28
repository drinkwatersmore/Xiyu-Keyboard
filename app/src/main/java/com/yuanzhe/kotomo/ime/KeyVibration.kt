/**
 * [INPUT]: 依赖触感强度、点按主题与设备马达能力。
 * [OUTPUT]: KeyVibration 缓存各档脉冲。系统档交给视图反馈。
 * [POS]: KeyboardView 在点按时调用。长按连删由 DeleteBuzzer 定时。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.media.AudioAttributes

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import com.yuanzhe.kotomo.settings.HapticStrength

/**
 * Plays a key's vibration at one of the fixed strengths the person can choose
 * ([HapticStrength]), instead of the phone's own touch feedback.
 *
 * Notes: main thread. On a motor with composition primitives the strength scales a crisp click;
 * otherwise the predefined effects (Android 10) or a short one-shot stand in for it. The phone's
 * touch feedback being off in its settings also silences these (they count as touch).
 */
internal class KeyVibration(private val context: Context) {
    private val vibrator: Vibrator? by lazy {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()?.takeIf { it.hasVibrator() }
    }
    private val effects = mutableMapOf<Pair<HapticStrength, Boolean>, VibrationEffect>()
    private val softEffects = mutableMapOf<HapticStrength, VibrationEffect>()
    private val touch by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build()
    }

    /**
     * Plays the feedback [type] ([HapticFeedbackConstants]) at [strength].
     * Returns: false when the phone's own feedback should play instead ([HapticStrength.SYSTEM],
     * or no motor this can drive).
     */
    fun play(strength: HapticStrength, type: Int, soft: Boolean = false): Boolean {
        if (strength == HapticStrength.SYSTEM) return false
        val motor = vibrator ?: return false
        val firm = type == HapticFeedbackConstants.LONG_PRESS || type == HapticFeedbackConstants.CONFIRM
        val effect = if (soft) softEffects.getOrPut(strength) { softEffect(motor, strength) }
            else effects.getOrPut(strength to firm) { effect(motor, strength, firm) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            if (soft) {
                @Suppress("DEPRECATION")
                motor.vibrate(effect, touch)
            } else motor.vibrate(effect)
        }
        return true
    }

    /** 语音就绪提示用单次低起、平稳、柔和收尾的短嗡。 */
    fun voiceReady(strength: HapticStrength): Boolean {
        val motor = vibrator ?: return false
        return runCatching {
            val effect = if (motor.hasAmplitudeControl()) {
                val peak = (share(strength, false) * 195).toInt()
                VibrationEffect.createWaveform(longArrayOf(9, 13, 30, 16, 12),
                    intArrayOf(peak / 4, peak * 2 / 3, peak, peak / 2, peak / 5), -1)
            } else VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= 33) {
                motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                motor.vibrate(effect, touch)
            }
            true
        }.getOrDefault(false)
    }

    /** 调幅马达用一个连续的软脉冲，避免双击。普通马达使用轻刻度。 */
    private fun softEffect(motor: Vibrator, strength: HapticStrength): VibrationEffect {
        val peak = share(strength, false) * .68f
        return when {
            motor.hasAmplitudeControl() -> VibrationEffect.createWaveform(
                longArrayOf(4, 6, 6, 5), softAmplitudes(strength), -1)
            Build.VERSION.SDK_INT >= 31 && motor.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, peak).compose()
            Build.VERSION.SDK_INT >= 29 -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else -> VibrationEffect.createOneShot((peak * 13).toLong().coerceAtLeast(3), VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    /** Builds the effect of [strength] for [motor]; a [firm] one (a long press) is a step stronger. */
    private fun effect(motor: Vibrator, strength: HapticStrength, firm: Boolean): VibrationEffect {
        val share = share(strength, firm)
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && motor.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, share).compose()
            motor.hasAmplitudeControl() -> VibrationEffect.createOneShot(ONE_SHOT_MS, (share * 255).toInt().coerceIn(1, 255))
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> VibrationEffect.createPredefined(
                when {
                    share < 0.4f -> VibrationEffect.EFFECT_TICK
                    share < 0.8f -> VibrationEffect.EFFECT_CLICK
                    else -> VibrationEffect.EFFECT_HEAVY_CLICK
                },
            )
            else -> VibrationEffect.createOneShot((ONE_SHOT_MS * share * 2).toLong().coerceAtLeast(4), VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    companion object {
        private const val ONE_SHOT_MS = 14L

        /** 四段连续振幅先柔和起振，再分两级衰减。 */
        internal fun softAmplitudes(strength: HapticStrength): IntArray {
            val peak = (share(strength, false) * .68f * 255).toInt()
            return intArrayOf(peak * 2 / 5, peak, peak * 3 / 5, peak / 5)
        }

        /** The part of the motor's full click that [strength] uses; [firm] for a long press. Pure. */
        internal fun share(strength: HapticStrength, firm: Boolean): Float {
            val base = when (strength) {
                HapticStrength.SYSTEM, HapticStrength.MEDIUM -> 0.55f
                HapticStrength.LIGHT -> 0.25f
                HapticStrength.STRONG -> 0.9f
            }
            return if (firm) (base + 0.25f).coerceAtMost(1f) else base
        }
    }
}
