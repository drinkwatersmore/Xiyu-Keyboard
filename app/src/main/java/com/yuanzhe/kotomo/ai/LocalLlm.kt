/**
 * [INPUT]: 依赖安装包里的 libkotomo-llm.so（scripts/build-llm.sh）和一个 GGUF 模型文件。
 * [OUTPUT]: LocalLlm 打开模型、边生成边交出文字、释放内存。
 * [POS]: 写作助手离线模型的运行层，由 LocalWriter 独占。运行库里的打分函数留在原生源码中，应用不再调用。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ai

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Receives the generated text so far (UTF-8, whole characters); returning false stops. */
fun interface LlmSink {
    fun onText(text: ByteArray): Boolean
}

/** The JNI side (app/src/main/cpp/llm/kotomo_llm_jni.cpp). */
internal object LlmNative {
    @JvmStatic external fun init(libDir: String): Int
    @JvmStatic external fun load(path: String, threads: Int): Long
    @JvmStatic external fun generate(handle: Long, prompt: ByteArray, maxTokens: Int, temperature: Float, seed: Int, sink: LlmSink?): ByteArray?
    @JvmStatic external fun cancel(handle: Long)
    @JvmStatic external fun free(handle: Long)
}

/**
 * A loaded language model run on the phone's CPU by llama.cpp (scripts/build-llm.sh): the writing
 * assistant's model ([WritingModel]). One request at a time, on the model's own thread.
 *
 * Notes: nothing is logged, neither the prompts nor the results. [close] frees the model's memory
 * (it is memory-mapped, about 2.5 GB of address space, plus the working memory of a request).
 */
class LocalLlm private constructor(private val handle: Long) : AutoCloseable {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "kotomo-llm") }
    private val dispatcher = thread.asCoroutineDispatcher()
    @Volatile private var closed = false

    /**
     * Generates the answer to [prompt] (in the model's chat format).
     * Inputs: [maxTokens] caps its length; [temperature] 0 is greedy, else sampled with [seed];
     * [onText] receives the text so far on the model's thread as it grows.
     * Returns: the text. Throws: [AiException] (FAILED) when the model fails; cancelling the
     * coroutine stops the model within a token.
     */
    suspend fun generate(prompt: String, maxTokens: Int, temperature: Float, seed: Int, onText: (String) -> Unit): String =
        withContext(dispatcher) {
            check(!closed)
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { LlmNative.cancel(handle) }
                val out = LlmNative.generate(handle, prompt.toByteArray(), maxTokens, temperature, seed) { bytes ->
                    if (cont.isActive) onText(String(bytes))
                    cont.isActive
                }
                if (cont.isActive) {
                    if (out == null) cont.resumeWith(Result.failure(AiException(AiFailure.FAILED, null))) else cont.resume(String(out))
                }
            }
        }

    override fun close() {
        if (closed) return
        closed = true
        LlmNative.cancel(handle)
        thread.execute { LlmNative.free(handle) }
        thread.shutdown()
    }

    companion object {
        private const val TAG = "KotomoWriting"
        private const val LIBRARY = "kotomo-llm"
        @Volatile private var initialized: Boolean? = null

        /** Whether this build carries the runtime (without loading it). */
        fun bundled(context: Context): Boolean = File(context.applicationInfo.nativeLibraryDir, "lib$LIBRARY.so").isFile

        /** Loads the runtime once. Returns: whether it can run here. */
        @Synchronized
        fun available(context: Context): Boolean = initialized ?: runCatching {
            System.loadLibrary(LIBRARY)
            LlmNative.init(context.applicationInfo.nativeLibraryDir) > 0
        }.onFailure { Log.w(TAG, "runtime unavailable: ${it.javaClass.simpleName}") }.getOrDefault(false).also { initialized = it }

        /**
         * Loads [file] (blocking: a second or two). Returns: the model, or null when it cannot be
         * read or the runtime is missing.
         */
        fun open(context: Context, file: File): LocalLlm? {
            if (!available(context)) return null
            // The big cores: phones have 2–4 performance cores beside slower efficiency ones.
            val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)
            val handle = LlmNative.load(file.path, threads)
            return if (handle == 0L) null else LocalLlm(handle)
        }
    }
}
