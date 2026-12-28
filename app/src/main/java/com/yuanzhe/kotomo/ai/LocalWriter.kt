package com.yuanzhe.kotomo.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Proofreads and rewrites with the offline model ([WritingModel], run by [LocalLlm]) in Chinese,
 * Japanese or English, writing the result in [language]; it works on any phone, with or without
 * Google's services.
 *
 * Notes: the model is loaded on first use and shared by the AI screen's writers until [release]
 * (when the screen goes away). Nothing is logged.
 */
class LocalWriter(private val context: Context, private val language: AiLanguage) : Writer {
    override suspend fun status(action: AiAction): AiStatus = when {
        !LocalLlm.bundled(context) -> AiStatus.UNAVAILABLE
        WritingModel.ready(context) -> AiStatus.AVAILABLE
        WritingModel.isDownloading -> AiStatus.DOWNLOADING
        else -> AiStatus.DOWNLOADABLE
    }

    override suspend fun download(action: AiAction, progress: (Long, Long) -> Unit) {
        WritingModel.download(context)
        // Follows the download (started here or earlier) until it ends.
        WritingModel.progress.combine(WritingModel.failed) { p, failed -> p to failed }.first { (p, failed) ->
            if (p != null) progress((p * WritingModel.DOWNLOAD_BYTES).toLong(), WritingModel.DOWNLOAD_BYTES)
            failed || (p == null && WritingModel.ready(context))
        }
        if (!WritingModel.ready(context)) throw AiException(AiFailure.FAILED, null)
    }

    override suspend fun run(action: AiAction, text: String, seed: Int, partial: (String) -> Unit): List<String> {
        val llm = model() ?: throw AiException(AiFailure.UNAVAILABLE, null)
        val answer = llm.generate(
            WritingPrompt.build(action, language, text),
            WritingPrompt.maxTokens(action, text),
            WritingPrompt.temperature(action),
            seed,
        ) { partial(WritingPrompt.clean(it, text)) }
        return listOf(WritingPrompt.clean(answer, text)).filter { it.isNotBlank() }
    }

    private suspend fun model(): LocalLlm? = lock.withLock {
        loaded ?: withContext(Dispatchers.IO) { LocalLlm.open(context, WritingModel.file(context)) }?.also { loaded = it }
    }

    /** Nothing to close per writer: the model is shared until [release]. */
    override fun close() = Unit

    companion object {
        private val lock = Mutex()
        @Volatile private var loaded: LocalLlm? = null

        /** Whether the model is loaded (the next request starts at once). */
        val isLoaded: Boolean get() = loaded != null

        /** Frees the model (the AI screen closed). */
        fun release() {
            loaded?.close()
            loaded = null
        }
    }
}
