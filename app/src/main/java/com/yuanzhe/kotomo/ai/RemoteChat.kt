/**
 * [INPUT]: 依赖 Android 密钥库、HTTPS，以及设置里的地址和模型名。
 * [OUTPUT]: RemoteChat 发送对话并流式返回文字，列出服务的模型。失败（含地址解析和连接初始化）一律抛 Failure，带原因 Reason。ApiKeyStore 加密保存密钥。
 * [POS]: 在线 AI 的唯一出口。写作、翻译和语音纠错经它联网，候选栏不经过它。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.yuanzhe.kotomo.dictionary.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Keeps the person's API key for an online model ([RemoteChat]): encrypted with a key that never
 * leaves Android's keystore (AES-GCM), in a private file outside the settings, so settings
 * exports and backups never carry it.
 */
object ApiKeyStore {
    private const val ALIAS = "kotomo_api_key"
    @Volatile private var cached: String? = null
    @Volatile private var read = false

    private fun file(context: Context) = File(context.filesDir, "ai/api_key.bin")

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    /** The key, or null when none was saved (or it can no longer be read). */
    @Synchronized
    fun get(context: Context): String? {
        if (read) return cached
        read = true
        cached = runCatching {
            val bytes = file(context).takeIf { it.isFile }?.readBytes() ?: return@runCatching null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }.getOrNull()
        return cached
    }

    /** Saves [key] (blank: removes it). */
    @Synchronized
    fun set(context: Context, key: String?) {
        val f = file(context)
        val value = key?.trim().orEmpty()
        if (value.isEmpty()) {
            f.delete()
            cached = null
            read = true
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        f.parentFile?.mkdirs()
        f.writeBytes(cipher.iv + cipher.doFinal(value.toByteArray()))
        cached = value
        read = true
    }
}

/**
 * Talks to an online model the person connected with their own API key: any service with the
 * OpenAI chat-completions API (DeepSeek, Qwen on Alibaba Cloud, Kimi, GLM, Doubao, OpenAI,
 * Claude's compatible endpoint…). Used, where the person switched it on, by the writing assistant
 * ([RemoteWriter]) and the translate card in place of the models on the phone, and by voice typing
 * to fix what was heard ([VoiceFix]).
 *
 * Notes: HTTPS only. What is sent is only what each feature needs (the text being rewritten or
 * translated; for a fix what was heard and the text before it), never from
 * a password field, a field that asks for no learning or incognito mode; nothing is logged.
 */
object RemoteChat {
    /** Why a request failed. Only [SERVICE] carries text from the service; the app words the others itself. */
    enum class Reason { SERVICE, CANCELLED, HTTPS_ONLY, ADDRESS, CONNECTION }

    /**
     * A request that failed: [code] is the HTTP status (0 for no connection), [detail] the service's
     * own message (empty unless [reason] is [Reason.SERVICE]).
     */
    class Failure(val code: Int, val detail: String, val reason: Reason = Reason.SERVICE) : Exception("$code $reason $detail")

    /** The service: its base URL (ending in /v1 or the like), the model, and the key. */
    data class Endpoint(val baseUrl: String, val model: String, val key: String)

    /** The endpoint the settings and the saved key make, or null when something is missing. */
    fun endpoint(context: Context, baseUrl: String, model: String): Endpoint? {
        val key = ApiKeyStore.get(context) ?: return null
        if (baseUrl.isBlank() || model.isBlank() || !baseUrl.trim().startsWith("https://")) return null
        return Endpoint(baseUrl.trim().trimEnd('/'), model.trim(), key)
    }

    /**
     * Sends [messages] (role to content) and returns the answer; with [onText] the answer is
     * streamed and [onText] receives the text so far.
     * Inputs: [cancelled] is checked between chunks; the connection is closed when it is true.
     * Throws: [Failure].
     * Notes: blocking; thinking text some models send (`<think>…</think>`, reasoning fields) is
     * left out.
     */
    fun complete(
        endpoint: Endpoint,
        messages: List<Pair<String, String>>,
        temperature: Float,
        maxTokens: Int,
        timeoutMs: Int = 60_000,
        cancelled: () -> Boolean = { false },
        onText: ((String) -> Unit)? = null,
    ): String {
        val body = Json.write(
            linkedMapOf(
                "model" to endpoint.model,
                "messages" to messages.map { (role, content) -> linkedMapOf("role" to role, "content" to content) },
                "temperature" to temperature.toDouble(),
                "max_tokens" to maxTokens.toLong(),
                "stream" to (onText != null),
            ),
        )
        val c = open("${endpoint.baseUrl}/chat/completions", endpoint.key, timeoutMs)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code != 200) throw Failure(code, errorOf(c))
            if (onText == null) {
                val json = c.inputStream.use { it.readBytes().decodeToString() }
                return clean(answer(json))
            }
            val text = StringBuilder()
            c.inputStream.bufferedReader().use { reader ->
                while (true) {
                    if (cancelled()) throw Failure(0, "", Reason.CANCELLED)
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val piece = delta(data) ?: continue
                    text.append(piece)
                    onText(clean(text.toString()))
                }
            }
            return clean(text.toString())
        } catch (e: Failure) {
            throw e
        } catch (e: Exception) {
            throw Failure(0, "", Reason.CONNECTION)
        } finally {
            c.disconnect()
        }
    }

    /** [complete] as a suspending call on the IO threads, closed when the coroutine is cancelled. */
    suspend fun completeAsync(
        endpoint: Endpoint,
        messages: List<Pair<String, String>>,
        temperature: Float,
        maxTokens: Int,
        onText: ((String) -> Unit)? = null,
    ): String = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { cont ->
            var stop = false
            cont.invokeOnCancellation { stop = true }
            try {
                val answer = complete(endpoint, messages, temperature, maxTokens, cancelled = { stop }, onText = onText)
                if (cont.isActive) cont.resume(answer)
            } catch (e: Failure) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }
    }

    /** The models the service offers (`GET /models`), sorted; throws [Failure]. */
    fun models(baseUrl: String, key: String): List<String> {
        val c = open("${baseUrl.trim().trimEnd('/')}/models", key, 15_000)
        try {
            val code = c.responseCode
            if (code != 200) throw Failure(code, errorOf(c))
            val json = c.inputStream.use { it.readBytes().decodeToString() }
            @Suppress("UNCHECKED_CAST")
            val data = (Json.parse(json) as? Map<String, Any?>)?.get("data") as? List<Any?> ?: return emptyList()
            return data.mapNotNull { (it as? Map<*, *>)?.get("id") as? String }.sorted()
        } catch (e: Failure) {
            throw e
        } catch (e: Exception) {
            throw Failure(0, "", Reason.CONNECTION)
        } finally {
            c.disconnect()
        }
    }

    /**
     * Reads [url] as the service's address.
     * Returns: the URL; throws [Failure] instead of any parsing error: [Reason.HTTPS_ONLY] for a
     * missing or other scheme (`example.com/v1`, `http://…`), [Reason.ADDRESS] for text that is not an
     * address at all or has no host.
     * Notes: the address is typed by the person (a true boundary); pure, no network; unit-tested.
     */
    internal fun address(url: String): URL {
        val uri = try {
            java.net.URI(url.trim())
        } catch (_: java.net.URISyntaxException) {
            throw Failure(0, "", Reason.ADDRESS)
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) throw Failure(0, "", Reason.HTTPS_ONLY)
        if (uri.host.isNullOrEmpty()) throw Failure(0, "", Reason.ADDRESS)
        return try {
            uri.toURL()
        } catch (_: Exception) {
            throw Failure(0, "", Reason.ADDRESS)
        }
    }

    /** Opens a connection to [url]; every failure here is a [Failure] too, never another exception. */
    private fun open(url: String, key: String, timeoutMs: Int): HttpURLConnection {
        val target = address(url)
        val c = try {
            target.openConnection() as? HttpsURLConnection ?: throw Failure(0, "", Reason.HTTPS_ONLY)
        } catch (e: Failure) {
            throw e
        } catch (_: Exception) {
            throw Failure(0, "", Reason.CONNECTION)
        }
        c.connectTimeout = 10_000
        c.readTimeout = timeoutMs
        c.setRequestProperty("Authorization", "Bearer $key")
        return c
    }

    private fun errorOf(c: HttpURLConnection): String = runCatching {
        val text = c.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
        @Suppress("UNCHECKED_CAST")
        val error = (Json.parse(text) as? Map<String, Any?>)?.get("error")
        ((error as? Map<*, *>)?.get("message") as? String ?: error as? String ?: text).take(200)
    }.getOrDefault("")

    /** The answer of a whole (not streamed) response. */
    @Suppress("UNCHECKED_CAST")
    internal fun answer(json: String): String {
        val root = Json.parse(json) as? Map<String, Any?> ?: return ""
        val choice = (root["choices"] as? List<Any?>)?.firstOrNull() as? Map<String, Any?> ?: return ""
        return ((choice["message"] as? Map<String, Any?>)?.get("content") as? String).orEmpty()
    }

    /** The text of one streamed chunk, or null for a chunk without any (a role, a reasoning step). */
    @Suppress("UNCHECKED_CAST")
    internal fun delta(json: String): String? = runCatching {
        val root = Json.parse(json) as? Map<String, Any?> ?: return null
        val choice = (root["choices"] as? List<Any?>)?.firstOrNull() as? Map<String, Any?> ?: return null
        (choice["delta"] as? Map<String, Any?>)?.get("content") as? String
    }.getOrNull()

    /** Drops thinking text (`<think>…</think>`, also unfinished) and the spaces around the answer. */
    internal fun clean(text: String): String {
        var s = text.replace(Regex("(?s)<think>.*?</think>"), "")
        val open = s.indexOf("<think>")
        if (open >= 0) s = s.substring(0, open)
        return s.trim()
    }
}
