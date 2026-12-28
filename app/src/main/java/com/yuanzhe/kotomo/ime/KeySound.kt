package com.yuanzhe.kotomo.ime

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays Kotomo's own key clicks: a short, crisp "tock" like a phone's glass keyboard, a lower one
 * for backspace (deeper for the words and lines a held backspace deletes) and a deeper one for space and Enter, instead of the system's click (which many
 * phones leave silent).
 *
 * Notes: main thread. The three sounds are synthesized once ([Click.pcm], pure Kotlin, no recorded
 * audio) into the app's cache and played through a low-latency SoundPool. Silent while the
 * phone's ringer is on silent or vibrate, as phone keyboards are.
 */
class KeySound(context: Context) : AutoCloseable {
    /** Which click a key makes. */
    enum class Click(val pitch: Double, val body: Double, val lengthMs: Int, val gain: Double) {
        KEY(pitch = 2200.0, body = 230.0, lengthMs = 38, gain = 0.85),
        DELETE(pitch = 1650.0, body = 190.0, lengthMs = 42, gain = 0.8),
        MODIFIER(pitch = 1250.0, body = 150.0, lengthMs = 55, gain = 0.9),
        /**
         * The held backspace's clicks, by what it deletes, matching its vibration: the letter's is
         * [DELETE] (light), a word's is deeper and a little longer, a line's the deepest and longest.
         */
        DELETE_WORD(pitch = 1000.0, body = 115.0, lengthMs = 50, gain = 0.92),
        DELETE_LINE(pitch = 720.0, body = 80.0, lengthMs = 90, gain = 1.0),
        /** The light tick of the cursor moving one character on the space-bar trackpad. */
        TICK(pitch = 3100.0, body = 320.0, lengthMs = 22, gain = 0.55);

        /**
         * Synthesizes the click as 16-bit mono PCM at [RATE]: a fast-decaying tone sweeping down
         * from [pitch] (the "tick"), a short noise burst (the contact) and a low thump at [body].
         * Pure: the same samples every time (the noise is a fixed-seed generator).
         */
        fun pcm(): ShortArray {
            val n = RATE * lengthMs / 1000
            var seed = 0x2545F491
            var lowPassed = 0.0
            return ShortArray(n) { i ->
                val t = i.toDouble() / RATE
                val sweep = pitch * (1.0 - 0.35 * (t * 1000 / lengthMs))
                val tick = sin(2 * PI * sweep * t) * exp(-t / 0.0035)
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val noise = (seed % 1000) / 1000.0
                lowPassed += 0.35 * (noise - lowPassed)
                val contact = (noise - lowPassed) * exp(-t / 0.0012)
                val thump = sin(2 * PI * body * t) * exp(-t / 0.009)
                // A few samples of attack so the click does not pop.
                val attack = minOf(1.0, i / (RATE * 0.0004))
                val v = gain * attack * (0.55 * tick + 0.35 * contact + 0.45 * thump)
                (v.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
            }
        }
    }

    private val audio = context.getSystemService(AudioManager::class.java)

    /** How loud the clicks are, relative to the designed loudness ([VOLUME] is 1). */
    var loudness = 1f

    /** How fast the clicks play, which raises or lowers their pitch (1 as synthesized). */
    var rate = 1f
    private var chimeId = 0
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val ids: Map<Click, Int> = Click.entries.associateWith { click ->
        val file = File(context.cacheDir, "kotomo-click-${click.name.lowercase()}-v1.wav")
        if (!file.isFile) runCatching { file.writeBytes(wav(click.pcm())) }
        pool.load(file.path, 1)
    }

    init {
        val file = File(context.cacheDir, "kotomo-bloop-ready-v1.wav")
        if (!file.isFile) runCatching { file.writeBytes(wav(chimePcm())) }
        chimeId = pool.load(file.path, 1)
    }

    /** Plays the soft "bloop" that says voice typing is listening ([chimePcm]), unless the ringer is silent. */
    fun chime() {
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        pool.play(chimeId, CHIME_VOLUME, CHIME_VOLUME, 1, 0, 1f)
    }

    /** Takes the person's loudness and pitch (`feel.volume`, `feel.pitch`). */
    fun tune(volumePercent: Int, pitch: com.yuanzhe.kotomo.settings.SoundPitch) {
        loudness = volumePercent / 100f / VOLUME
        rate = when (pitch) {
            com.yuanzhe.kotomo.settings.SoundPitch.LOW -> 0.78f
            com.yuanzhe.kotomo.settings.SoundPitch.NORMAL -> 1f
            com.yuanzhe.kotomo.settings.SoundPitch.HIGH -> 1.28f
        }
    }

    /** Plays [click] at [volume] (0–1) times [loudness], unless the ringer is silent or on vibrate. */
    fun play(click: Click, volume: Float = VOLUME) {
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val loud = (volume * loudness).coerceAtMost(1f)
        ids[click]?.let { pool.play(it, loud, loud, 1, 0, rate) }
    }

    override fun close() = pool.release()

    companion object {
        const val RATE = 44_100
        const val VOLUME = 0.6f
        const val CHIME_VOLUME = 0.4f

        /**
         * Synthesizes the ready cue as 16-bit mono PCM at [RATE]: one short, soft "bloop" like a
         * drop of water (the voice assistants' start sound): a pure tone gliding up a fifth, from
         * 660 to 990 Hz, in its first 50 ms, with a smooth rise and a quick fade; no low notes
         * and no buzzing overtones. Pure.
         */
        fun chimePcm(): ShortArray {
            val length = 0.18
            val n = (RATE * length).toInt()
            var phase = 0.0
            return ShortArray(n) { i ->
                val t = i.toDouble() / RATE
                val f = 660.0 * Math.pow(1.5, 1.0 - exp(-t / 0.018))
                phase += 2 * PI * f / RATE
                val attack = if (t < 0.008) 0.5 - 0.5 * kotlin.math.cos(PI * t / 0.008) else 1.0
                val decay = exp(-t / 0.045)
                val tone = sin(phase) + 0.12 * sin(2 * phase)
                (0.6 * attack * decay * tone).coerceIn(-1.0, 1.0).times(Short.MAX_VALUE).toInt().toShort()
            }
        }

        /** Wraps 16-bit mono PCM at [RATE] in a WAV file (pure). */
        fun wav(pcm: ShortArray): ByteArray {
            val data = pcm.size * 2
            val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
            b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            b.put("data".toByteArray()).putInt(data)
            pcm.forEach { b.putShort(it) }
            return b.array()
        }
    }
}
