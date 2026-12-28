package com.yuanzhe.kotomo.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Draws the voice panel's live waveform in the style of Siri on iOS 9: three coloured, overlapping
 * glowing curves over a thin support line, which rise with the voice and fade back to a line in
 * silence.
 *
 * A Kotlin port of the "ios9" curve of kopiro/siriwave (https://github.com/kopiro/siriwave,
 * MIT License, Copyright (c) 2020 Flavio Maria De Stefano): each colour spawns 2–5 sub-curves
 * with random widths, offsets, speeds and lifetimes; their attenuated sines are summed and drawn
 * mirrored about the centre line.
 *
 * Inputs: [level] the voice's loudness 0–1 (the waves' height follows it smoothly); [preparing]
 * draws the quiet, slowly breathing look used while the microphone and the model get ready.
 * Notes: main thread; animates every frame while attached and visible. On a dark background the
 * curves add up their light, as Siri's do; on a light one they blend normally, so they stay vivid.
 */
class SiriWaveView(context: Context, private val dark: Boolean) : View(context) {
    /** The voice's loudness 0–1; the waves follow it smoothly. */
    var level = 0f
    /** Whether the panel is still getting ready: a low, slow, breathing wave. */
    var preparing = false

    private var amplitude = 0f
    private var speed = 0.1f
    private val started = SystemClock.uptimeMillis()

    private val colors = if (dark) {
        intArrayOf(0xFF2878FF.toInt(), 0xFFFF466E.toInt(), 0xFF3CF0AA.toInt())
    } else {
        intArrayOf(0xFF2F6FE4.toInt(), 0xFFE0457B.toInt(), 0xFF1FBF8F.toInt())
    }
    private val curves = colors.map { Curve(it) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        if (dark) xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // Where the waves are heading: the voice, or a slow breath while getting ready.
        val t = (SystemClock.uptimeMillis() - started) / 1000.0
        val target = if (preparing) (0.08 + 0.10 * (0.5 + 0.5 * sin(t * 2.2))).toFloat() else 0.04f + 0.96f * level
        val targetSpeed = if (preparing) 0.06f else 0.12f + 0.16f * level
        amplitude += (target - amplitude) * LERP
        speed += (targetSpeed - speed) * LERP
        val heightMax = h / 2 - 6f

        // The support line: a soft horizontal glow fading at both ends.
        line.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0x00000000, lineColor(), lineColor(), 0x00000000), floatArrayOf(0f, 0.1f, 0.8f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, heightMax, w, heightMax + 1.5f * resources.displayMetrics.density, line)

        val count = if (dark) canvas.saveLayer(0f, 0f, w, h, null) else -1
        fill.alpha = if (preparing) 110 else 180
        for (c in curves) c.draw(canvas, w, heightMax)
        if (count >= 0) canvas.restoreToCount(count)
        if (isAttachedToWindow && visibility == VISIBLE) postInvalidateOnAnimation()
    }

    private fun lineColor(): Int = if (dark) 0x80FFFFFF.toInt() else 0x803C3C43.toInt()

    /** One colour of the wave: a few sub-curves that spawn, swell and fade (siriwave's iOS9Curve). */
    private inner class Curve(private val color: Int) {
        private var spawnAt = 0L
        private var n = 0
        private var phases = DoubleArray(0)
        private var amplitudes = DoubleArray(0)
        private var despawn = DoubleArray(0)
        private var offsets = DoubleArray(0)
        private var speeds = DoubleArray(0)
        private var finals = DoubleArray(0)
        private var widths = DoubleArray(0)
        private var verses = DoubleArray(0)
        private var prevMaxY = 0f

        private fun range(a: Double, b: Double) = a + Random.nextDouble() * (b - a)

        private fun spawn() {
            spawnAt = SystemClock.uptimeMillis()
            n = range(2.0, 5.0).toInt()
            phases = DoubleArray(n)
            amplitudes = DoubleArray(n)
            despawn = DoubleArray(n) { range(500.0, 2000.0) }
            offsets = DoubleArray(n) { range(-3.0, 3.0) }
            speeds = DoubleArray(n) { range(0.5, 1.0) }
            finals = DoubleArray(n) { range(0.3, 1.0) }
            widths = DoubleArray(n) { range(1.0, 3.0) }
            verses = DoubleArray(n) { range(-1.0, 1.0) }
        }

        private fun att(x: Double) = (ATT / (ATT + x * x)).pow(ATT)

        private fun yRelative(i: Double): Double {
            var y = 0.0
            for (ci in 0 until n) {
                // A static spread so the sub-curves sit apart, plus a dynamic offset.
                var t = 4 * (-1 + (ci.toDouble() / (n - 1).coerceAtLeast(1)) * 2)
                t += offsets[ci]
                val x = i * (1 / widths[ci]) - t
                y += abs(amplitudes[ci] * sin(verses[ci] * x - phases[ci]) * att(x))
            }
            return y / n
        }

        fun draw(canvas: Canvas, w: Float, heightMax: Float) {
            if (spawnAt == 0L) spawn()
            val now = SystemClock.uptimeMillis()
            for (ci in 0 until n) {
                amplitudes[ci] += if (spawnAt + despawn[ci] <= now) -DESPAWN else DESPAWN
                amplitudes[ci] = amplitudes[ci].coerceIn(0.0, finals[ci])
                phases[ci] = (phases[ci] + speed * speeds[ci]) % (2 * PI)
            }
            var maxY = 0f
            fill.color = color
            fill.alpha = if (preparing) 110 else 180
            for (sign in intArrayOf(1, -1)) {
                path.reset()
                var i = -GRAPH_X
                var first = true
                while (i <= GRAPH_X) {
                    val x = (w * ((i + GRAPH_X) / (GRAPH_X * 2))).toFloat()
                    val y = (AMPLITUDE_FACTOR * GAIN * heightMax * amplitude * yRelative(i) * att(i / GRAPH_X * 2)).toFloat().coerceAtMost(heightMax)
                    if (first) path.moveTo(x, heightMax - sign * y) else path.lineTo(x, heightMax - sign * y)
                    first = false
                    if (y > maxY) maxY = y
                    i += DEPTH
                }
                path.close()
                canvas.drawPath(path, fill)
            }
            // Faded out: a new set of sub-curves next frame.
            if (maxY < DEAD_PX && prevMaxY > maxY) spawnAt = 0L
            prevMaxY = maxY
        }
    }

    private companion object {
        const val GRAPH_X = 25.0
        const val AMPLITUDE_FACTOR = 0.8
        /** Taller than siriwave's default, so a normal voice fills the panel's band as Siri's does. */
        const val GAIN = 2.4
        const val DEAD_PX = 2f
        const val ATT = 4.0
        const val DESPAWN = 0.02
        /** The x step between points (siriwave draws at 0.02; 0.08 is as smooth on a phone). */
        const val DEPTH = 0.08
        /** How fast amplitude and speed follow their targets per frame. */
        const val LERP = 0.12f
    }
}
