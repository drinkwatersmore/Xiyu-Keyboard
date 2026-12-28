package com.yuanzhe.kotomo.ai

import android.content.Context
import com.yuanzhe.kotomo.settings.SettingsStore

/**
 * Proofreads and rewrites with the online model the person connected ([RemoteChat]), with the
 * same instructions as the phone's model ([WritingPrompt]), the answer streaming into the screen.
 *
 * Notes: available once a base URL, a model and a key are set and `ai.remote.writing` is on.
 */
class RemoteWriter(private val context: Context, private val language: AiLanguage) : Writer {
    private fun endpoint(): RemoteChat.Endpoint? {
        val r = SettingsStore.get(context).current.ai.remote
        return if (r.writing) RemoteChat.endpoint(context, r.baseUrl, r.model) else null
    }

    override suspend fun status(action: AiAction): AiStatus = if (endpoint() != null) AiStatus.AVAILABLE else AiStatus.UNAVAILABLE

    override suspend fun download(action: AiAction, progress: (Long, Long) -> Unit) = Unit

    override suspend fun run(action: AiAction, text: String, seed: Int, partial: (String) -> Unit): List<String> {
        val e = endpoint() ?: throw AiException(AiFailure.UNAVAILABLE, null)
        val answer = try {
            RemoteChat.completeAsync(
                e, WritingPrompt.messages(action, language, text),
                // The online models vary the styles a little more than proofreading.
                if (action == AiAction.PROOFREAD) 0f else 0.8f,
                WritingPrompt.maxTokens(action, text),
            ) { partial(WritingPrompt.clean(it, text)) }
        } catch (f: RemoteChat.Failure) {
            throw AiException(if (f.code == 0) AiFailure.FAILED else AiFailure.UNAVAILABLE, f)
        }
        return listOf(WritingPrompt.clean(answer, text)).filter { it.isNotBlank() }
    }

    override fun close() = Unit
}
