package com.yuanzhe.kotomo.ime

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlin.math.sqrt

/**
 * Runs voice typing entirely on the device with the bundled model ([SpeechModel]: Fun-ASR-Nano,
 * Chinese, English and Japanese with punctuation) and the Silero voice-activity detector, for
 * phones without Android's on-device recognizer (most phones sold in mainland China).
 *
 * The microphone opens the moment [start] is called, before the model is ready: what is said while
 * it loads is kept and recognized once it is, so the first words are never lost.
 *
 * Inputs: the same callbacks as [Voice]: [onState] (listening, idle, nothing heard, failed),
 * [onPartial] the sentence being heard, [onFinal] each finished sentence, [onLevel] how loud.
 * Notes: the microphone is read on a worker thread between [start] and [stop] (or [close], or
 * the silence the person set); callbacks run on the main thread. Audio and text never leave the
 * device and are neither logged nor stored.
 */
class OfflineVoice(
    private val context: Context,
    private val onState: (VoiceState) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onLevel: (Float) -> Unit = {},
    /** When a session ends by itself (`voice.*`), read as it starts. */
    private val limits: () -> com.yuanzhe.kotomo.settings.VoiceSettings,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var closed = false
    private var worker: Thread? = null

    /** Starts listening; a session already running keeps going. The language is recognized by the model. */
    @Suppress("UNUSED_PARAMETER")
    fun start(lang: VoiceLang) {
        if (running) return
        if (!Voice.permitted(context)) return onState(VoiceState.NO_PERMISSION)
        running = true
        closed = false
        onState(VoiceState.PREPARING)
        worker = Thread({ session() }, "kotomo-voice").apply { start() }
    }

    /** Stops listening; what was being said is still recognized and committed. */
    fun stop() {
        running = false
    }

    override fun close() {
        running = false
        closed = true
        worker = null
    }

    private fun post(block: () -> Unit) = main.post { if (!closed) block() }

    /** Worker thread: one listening session, from the microphone opening to its release. */
    @SuppressLint("MissingPermission") // start() checks the permission.
    private fun session() {
        var record: AudioRecord? = null
        var vad: Vad? = null
        var heardAny = false
        val model = SpeechModel.acquire(context)
        val ends = limits()
        try {
            // The microphone first: nothing said is lost while the model loads.
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2 * AUDIO_SECONDS))
            if (record.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("microphone")
            record.startRecording()
            vad = Vad(context.assets, vadConfig())
            val pcm = ShortArray(WINDOW)
            val buffer = SampleBuffer()
            /** Sentences heard before the model was ready, recognized as soon as it is. */
            val waiting = ArrayList<FloatArray>()
            var rec: OfflineRecognizer? = null
            var speechAt = -1
            var lastPartial = 0L
            var partialCost = 0L
            var lastLevel = 0L
            var lastSpeech = SystemClock.uptimeMillis()
            val started = lastSpeech
            fun finish(samples: FloatArray) {
                val r = rec ?: return run { waiting += samples }
                val text = decode(r, samples)
                if (text.isNotBlank()) {
                    heardAny = true
                    post { onPartial(""); onFinal(text) }
                }
            }
            while (running) {
                val n = record.read(pcm, 0, WINDOW)
                if (n <= 0) continue
                val samples = FloatArray(n) { pcm[it] / 32768f }
                buffer.add(samples)
                vad.acceptWaveform(samples)
                val now = SystemClock.uptimeMillis()
                if (now - lastLevel >= LEVEL_MS) {
                    lastLevel = now
                    post { onLevel(level(samples)) }
                }
                if (rec == null && model.isDone) {
                    rec = model.get() ?: throw IllegalStateException("model")
                    // Microphone open and model loaded: the panel says so (sound and vibration).
                    post { onState(VoiceState.LISTENING) }
                    waiting.toList().also { waiting.clear() }.forEach(::finish)
                }
                if (vad.isSpeechDetected()) {
                    lastSpeech = now
                    if (speechAt < 0) speechAt = maxOf(0, buffer.size - LEAD)
                    // Simulated streaming: the sentence so far, a few times a second (less often
                    // when recognizing it takes long, so the microphone is always read in time).
                    val r = rec
                    if (r != null && now - lastPartial >= maxOf(PARTIAL_MS, partialCost * 3) && buffer.size - speechAt >= RATE / 2) {
                        lastPartial = now
                        val text = decode(r, buffer.from(maxOf(speechAt, buffer.size - RATE * PARTIAL_SECONDS)))
                        partialCost = SystemClock.uptimeMillis() - now
                        if (text.isNotBlank()) post { onPartial(text) }
                    }
                }
                while (!vad.empty()) {
                    val segment = vad.front()
                    vad.pop()
                    // The sentence from the microphone's own buffer, from a little before the
                    // detector noticed it: the detector's cut can clip the first syllable.
                    finish(if (speechAt >= 0) buffer.from(speechAt) else segment.samples)
                    buffer.clear()
                    speechAt = -1
                }
                if (now - lastSpeech >= ends.silenceSeconds * 1000L || now - started >= ends.maxMinutes * 60_000L) running = false
            }
            vad.flush()
            while (!vad.empty()) {
                val segment = vad.front()
                vad.pop()
                finish(if (speechAt >= 0) buffer.from(speechAt) else segment.samples)
                buffer.clear()
                speechAt = -1
            }
            // Spoken while the model was still loading and the person already stopped: wait for it.
            if (waiting.isNotEmpty()) {
                rec = model.get() ?: throw IllegalStateException("model")
                waiting.toList().also { waiting.clear() }.forEach(::finish)
            }
            post { onPartial(""); onLevel(0f); onState(if (heardAny) VoiceState.IDLE else VoiceState.NO_MATCH) }
        } catch (t: Throwable) {
            Log.w(TAG, "offline voice failed: ${t.javaClass.simpleName}")
            post { onLevel(0f); onState(VoiceState.FAILED) }
        } finally {
            running = false
            runCatching { record?.stop() }
            record?.release()
            vad?.release()
            SpeechModel.done()
        }
    }

    /** The loudness of [samples] as 0–1: −50 dBFS (silence) to −15 dBFS (a clear voice). */
    private fun level(samples: FloatArray): Float {
        val rms = sqrt(samples.fold(0.0) { a, v -> a + v * v } / samples.size.coerceAtLeast(1))
        val db = 20 * kotlin.math.log10(rms.coerceAtLeast(1e-6))
        return ((db + 50) / 35).toFloat().coerceIn(0f, 1f)
    }

    private fun decode(rec: OfflineRecognizer, samples: FloatArray): String {
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(samples, RATE)
            rec.decode(stream)
            SpeechModel.collapseRepeats(rec.getResult(stream).text.trim())
        } finally {
            stream.release()
        }
    }

    /** Worker thread: the samples since the last finished sentence (at most [MAX_BUFFER]). */
    private class SampleBuffer {
        private var data = FloatArray(RATE * 4)
        var size = 0
            private set

        fun add(samples: FloatArray) {
            if (size + samples.size > MAX_BUFFER) {
                // Keep the newest half: a very long sentence is cut by the detector anyway.
                val keep = MAX_BUFFER / 2
                System.arraycopy(data, size - keep, data, 0, keep)
                size = keep
            }
            if (size + samples.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + samples.size))
            System.arraycopy(samples, 0, data, size, samples.size)
            size += samples.size
        }

        fun from(start: Int): FloatArray = data.copyOfRange(start.coerceIn(0, size), size)

        fun clear() {
            size = 0
        }
    }

    companion object {
        private const val TAG = "KotomoVoice"
        private const val RATE = 16000
        /** Samples per read: the Silero detector's window. */
        private const val WINDOW = 512
        /** Samples kept before the detector noticed speech (0.4 s), so the first syllable is not cut. */
        private const val LEAD = RATE * 2 / 5
        private const val PARTIAL_MS = 400L
        private const val LEVEL_MS = 40L
        private const val MAX_BUFFER = RATE * 30
        /** The microphone's buffer, in seconds: room for the model's first load and long sentences. */
        private const val AUDIO_SECONDS = 20
        /** The partial result covers at most this many seconds of the sentence. */
        private const val PARTIAL_SECONDS = 12

        /** Whether the bundled model can type [lang]: Chinese, English and Japanese. */
        @Suppress("UNUSED_PARAMETER")
        fun supports(lang: VoiceLang): Boolean = true

        /** Whether this build carries sherpa-onnx's native library (loaded once to find out). */
        fun available(): Boolean = native

        private val native: Boolean by lazy { runCatching { System.loadLibrary("sherpa-onnx-jni") }.isSuccess }

        private fun vadConfig() = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = SpeechModel.VAD,
                threshold = 0.5f,
                // A pause this long ends a sentence, which is then committed.
                minSilenceDuration = 0.6f,
                minSpeechDuration = 0.25f,
                windowSize = WINDOW,
                maxSpeechDuration = 20f,
            ),
            sampleRate = RATE,
            numThreads = 1,
        )
    }
}
