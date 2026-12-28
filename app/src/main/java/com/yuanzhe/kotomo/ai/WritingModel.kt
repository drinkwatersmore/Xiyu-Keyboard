/**
 * [INPUT]: 依赖 ime 的 ModelFiles 下载、续传并校验文件。
 * [OUTPUT]: LlmModel 提供下载进度、就绪状态和删除。WritingModel 是写作助手用的那一个。
 * [POS]: 只在用户点按时下载。LocalWriter 和写作面板使用它。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ai

import android.content.Context
import android.util.Log
import com.yuanzhe.kotomo.ime.ModelFile
import com.yuanzhe.kotomo.ime.ModelFiles
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * One language model file Kotomo downloads only when the person asks: from hf-mirror.com
 * (reachable in mainland China), else huggingface.co, resumed after an interruption and checked
 * against its SHA-256 ([ModelFiles]).
 *
 * Notes: one download at a time per model, on its own thread; [progress] and [failed] follow it
 * for the screen that started it.
 */
class LlmModel(private val tag: String, private val dirName: String, private val model: ModelFile, repository: String) {
    private val sources = listOf("https://hf-mirror.com/$repository/resolve/main/", "https://huggingface.co/$repository/resolve/main/")

    /** The download, in bytes. */
    val DOWNLOAD_BYTES = model.size

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "kotomo-model-download").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private var downloading: Future<*>? = null

    private fun dir(context: Context) = File(context.filesDir, dirName)

    /** Whether the model is downloaded and checked. */
    fun ready(context: Context): Boolean = ModelFiles.verified(dir(context))

    /** The model file, once [ready]. */
    fun file(context: Context): File = File(dir(context), model.name)

    private val progressFlow = MutableStateFlow<Float?>(null)
    /** The download's progress 0–1 while it runs, else null. */
    val progress: StateFlow<Float?> get() = progressFlow
    private val failedFlow = MutableStateFlow(false)
    /** Whether the last download failed (no network, too little space, or a damaged file). */
    val failed: StateFlow<Boolean> get() = failedFlow

    /** Whether a download is running. */
    val isDownloading: Boolean @Synchronized get() = downloading?.isDone == false

    /**
     * Downloads the model when it is not [ready] (background; at most one download at a time).
     * Side effects: the file from the sources into private storage; a partial file is resumed.
     */
    @Synchronized
    fun download(context: Context) {
        val app = context.applicationContext
        if (ready(app) || isDownloading) return
        failedFlow.value = false
        progressFlow.value = 0f
        downloading = worker.submit {
            val ok = runCatching { ModelFiles.fetch(dir(app), listOf(model), sources) { progressFlow.value = it } }
                .onFailure { Log.w(tag, "model download failed: ${it.javaClass.simpleName}") }.isSuccess
            progressFlow.value = null
            failedFlow.value = !ok
        }
    }

    /** Deletes the downloaded model. */
    @Synchronized
    fun delete(context: Context) {
        if (isDownloading) return
        dir(context.applicationContext).deleteRecursively()
    }
}

/**
 * The writing assistant's model, Qwen3-4B-Instruct-2507 (Qwen, Apache-2.0; Q4_K_M GGUF by
 * Unsloth): Chinese, Japanese and English, run by llama.cpp ([LocalLlm]); about 2.5 GB.
 */
val WritingModel = LlmModel(
    "KotomoWriting", "writing/qwen3-4b",
    ModelFile("Qwen3-4B-Instruct-2507-Q4_K_M.gguf", 2_497_281_120, "3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597"),
    "unsloth/Qwen3-4B-Instruct-2507-GGUF",
)
