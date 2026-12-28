/**
 * [INPUT]: 依赖离线模型目录、语音会话计数和显式预加载偏好。
 * [OUTPUT]: SpeechModel 按需提供识别器，空闲或内存紧张时释放。
 * [POS]: 工作线程加载和释放原生资源。活动会话期间禁止回收。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Holds the on-device speech model, Fun-ASR-Nano (FunAudioLLM, int8, through sherpa-onnx): Chinese,
 * English and Japanese with punctuation, one model for all three.
 *
 * The model (about 1 GB) either ships in the APK's assets, and [prepare] copies it once per app
 * version into private storage (sherpa-onnx reads the files by path), or is downloaded once by
 * [download] when the person taps Download: from hf-mirror.com (reachable in mainland China),
 * else huggingface.co, resumed after an interruption and checked against [FILES]' SHA-256 digests.
 * [preload] loads the recognizer when the keyboard opens, so the microphone listens at once;
 * [acquire] returns it to a session, loading it when need be. It is kept while the keyboard is
 * open and released [IDLE_MS] after it closed ([keyboardClosed]).
 *
 * Notes: one worker thread does the copying and loading in order; the recognizer is shared by
 * every voice session of the process.
 */
object SpeechModel {
    private const val TAG = "KotomoVoice"
    /** The model's files (csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30 on Hugging Face). */
    private val FILES = listOf(
        ModelFile("encoder_adaptor.int8.onnx", 237_792_748, "f36dea2e30fbc33b5db1d7a7265cc976c5e5586c77b042d5adb1ad27c72db422"),
        ModelFile("llm.int8.onnx", 600_356_593, "dfbf9aa3be41bccc257587f151e15c63fbe1b549f2b517f5ccd5bdce3bf4322a"),
        ModelFile("embedding.int8.onnx", 155_584_380, "95e61cd0c9c3b9543339a4cf973c95c116815e745ccc1e0285cbd81f76d18644"),
        ModelFile("Qwen3-0.6B/tokenizer.json", 11_422_654, "aeb13307a71acd8fe81861d94ad54ab689df773318809eed3cbe794b4492dae4"),
        ModelFile("Qwen3-0.6B/vocab.json", 2_776_833, "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        ModelFile("Qwen3-0.6B/merges.txt", 1_671_853, "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
    )
    /** Where the model is downloaded from, in order: a mirror reachable in mainland China first. */
    private val SOURCES = listOf(
        "https://hf-mirror.com/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/resolve/main/",
        "https://huggingface.co/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/resolve/main/",
    )
    /** The whole download, in bytes. */
    val DOWNLOAD_BYTES = FILES.sumOf { it.size }
    private const val ASSET_DIR = "voice/funasr-nano"
    /** The voice-activity detector, read straight from the assets. */
    const val VAD = "voice/silero_vad.onnx"
    /** The model is kept this long after the keyboard closed or the last session ended, so the next use is instant. */
    private const val IDLE_MS = 45_000L
    /** Free memory the model may be loaded ahead with: its own size and half as much again. */
    private const val ROOM_BYTES = 1_500_000_000L

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "kotomo-voice-model").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var prepared: Future<File?>? = null
    @Volatile private var loaded: Future<OfflineRecognizer?>? = null
    private var sessions = 0
    private val release = Runnable { drop() }
    /** Whether the keyboard is open, so the recognizer stays loaded. */
    @Volatile private var keyboardOpen = false

    /** Whether this build carries the model. */
    fun bundled(context: Context): Boolean = runCatching { context.assets.open("$ASSET_DIR/${FILES.last().name}").close() }.isSuccess

    /** The downloaded model's directory. */
    private fun downloadDir(context: Context) = File(context.filesDir, "voice/download/funasr-nano")

    /** Whether the model is ready to load: bundled, or downloaded and checked. */
    fun ready(context: Context): Boolean = bundled(context) || File(downloadDir(context), ".verified").isFile

    private val progressFlow = MutableStateFlow<Float?>(null)
    /** The download's progress 0–1 while it runs, else null. */
    val progress: StateFlow<Float?> get() = progressFlow
    private val failedFlow = MutableStateFlow(false)
    /** Whether the last download failed (no network, or a damaged file). */
    val failed: StateFlow<Boolean> get() = failedFlow
    private var downloading: Future<*>? = null

    /**
     * Downloads the model when it is not ready (background; at most one download at a time).
     * Side effects: about 1 GB from [SOURCES] into private storage; partial files are resumed.
     */
    @Synchronized
    fun download(context: Context) {
        val app = context.applicationContext
        if (ready(app) || downloading?.isDone == false) return
        failedFlow.value = false
        progressFlow.value = 0f
        downloading = worker.submit {
            val ok = runCatching { fetch(app) }.onFailure { Log.w(TAG, "model download failed: ${it.javaClass.simpleName}") }.isSuccess
            progressFlow.value = null
            failedFlow.value = !ok
            if (ok) synchronized(this) { prepared = null }
        }
    }

    private fun fetch(context: Context) =
        ModelFiles.fetch(downloadDir(context), FILES, SOURCES) { progressFlow.value = it }

    /**
     * Copies the model to private storage when this app version has not yet (background).
     * Returns: its directory, or null without a bundled model or when copying failed.
     */
    @Synchronized
    fun prepare(context: Context): Future<File?> {
        prepared?.let { if (it.isDone && it.get() == null) prepared = null }
        return prepared ?: worker.submit(Callable { copy(context.applicationContext) }).also { prepared = it }
    }

    /**
     * Loads the recognizer (after [prepare]) or returns the one loaded; keeps it until [IDLE_MS]
     * after [done]. Returns: the recognizer, or null when the model is missing or failed to load.
     */
    @Synchronized
    fun acquire(context: Context): Future<OfflineRecognizer?> {
        sessions++
        return load(context)
    }

    /** 调用者持有会话锁。预加载只准备识别器，不占用语音会话。 */
    private fun load(context: Context): Future<OfflineRecognizer?> {
        main.removeCallbacks(release)
        val ready = prepare(context)
        loaded?.let { if (it.isDone && it.get() == null) loaded = null }
        return loaded ?: worker.submit(Callable {
            val dir = ready.get() ?: return@Callable null
            runCatching { OfflineRecognizer(null, config(dir)) }.onFailure { Log.w(TAG, "model failed to load: ${it.javaClass.simpleName}") }.getOrNull()
        }).also { loaded = it }
    }

    /**
     * The keyboard is open: loads the recognizer in the background when the model is on the phone,
     * so a tap on the microphone does not wait for it. Kept until [keyboardClosed].
     * Notes: main thread. Everything slow, the native library's first load too, happens on the
     * worker. Not loaded ahead while the phone has less than [ROOM_BYTES] of memory free; the
     * microphone then loads it itself.
     */
    fun preload(context: Context) {
        val app = context.applicationContext
        keyboardOpen = true
        main.removeCallbacks(release)
        worker.submit {
            if (keyboardOpen && OfflineVoice.available() && ready(app) && (loaded != null || hasRoom(app))) {
                synchronized(this) { if (keyboardOpen) load(app) }
            }
        }
    }

    /** The keyboard closed: the recognizer is kept for a while, then released. Main thread. */
    @Synchronized
    fun keyboardClosed() {
        keyboardOpen = false
        if (loaded != null && sessions == 0) {
            main.removeCallbacks(release)
            main.postDelayed(release, IDLE_MS)
        }
    }

    /** A voice session ended: the recognizer is kept while the keyboard is open and for a while after, then released. */
    @Synchronized
    fun done() {
        sessions--
        main.removeCallbacks(release)
        if (!keyboardOpen && sessions == 0) main.postDelayed(release, IDLE_MS)
    }

    /** The system is short on memory: gives the recognizer back unless the keyboard is open. */
    fun trim() {
        if (!keyboardOpen) drop()
    }

    private fun hasRoom(context: Context): Boolean {
        val memory = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
        return !memory.lowMemory && memory.availMem >= ROOM_BYTES
    }

    @Synchronized
    private fun drop() {
        if (sessions != 0) return
        val old = loaded ?: return
        loaded = null
        worker.submit { runCatching { old.get()?.release() } }
    }

    private fun copy(context: Context): File? {
        if (!bundled(context)) return downloadDir(context).takeIf { File(it, ".verified").isFile }
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val root = File(context.filesDir, "voice")
        val dir = File(root, "funasr-nano")
        val stamp = File(dir, ".stamp")
        if (stamp.isFile && stamp.readText() == version && FILES.all { File(dir, it.name).isFile }) return dir
        return runCatching {
            dir.deleteRecursively()
            for (name in FILES.map { it.name }) {
                val target = File(dir, name).apply { parentFile?.mkdirs() }
                val tmp = File(target.path + ".tmp")
                context.assets.open("$ASSET_DIR/$name").use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 20) } }
                check(tmp.renameTo(target))
            }
            stamp.writeText(version)
            dir
        }.onFailure { Log.w(TAG, "model copy failed: ${it.javaClass.simpleName}") }.getOrNull()
    }

    private fun config(dir: File) = OfflineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
        modelConfig = OfflineModelConfig(
            funasrNano = OfflineFunAsrNanoModelConfig(
                encoderAdaptor = File(dir, "encoder_adaptor.int8.onnx").path,
                llm = File(dir, "llm.int8.onnx").path,
                embedding = File(dir, "embedding.int8.onnx").path,
                tokenizer = File(dir, "Qwen3-0.6B").path,
                // A sentence is at most 20 s (the detector cuts longer speech): never a runaway answer.
                maxNewTokens = 200,
                itn = true,
            ),
            numThreads = 4,
            provider = "cpu",
        ),
    )

    /**
     * Removes runaway repetition from a recognized sentence, which language-model recognizers
     * sometimes produce on noise ("纠正纠正纠正…"): a run of 2–8 characters repeated more than
     * [MAX_REPEATS] times in a row is kept [MAX_REPEATS] times. Pure.
     */
    fun collapseRepeats(text: String): String {
        var s = text
        for (n in 2..8) {
            val re = Regex("(.{$n})\\1{$MAX_REPEATS,}")
            s = re.replace(s) { m -> m.groupValues[1].repeat(MAX_REPEATS) }
        }
        return s
    }

    const val MAX_REPEATS = 2
}
