package com.yuanzhe.kotomo.ai

import android.content.Context
import com.yuanzhe.kotomo.dictionary.Json
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * An online-model preset sealed under a password in a private build (`assets/ai/remote_preset.bin`,
 * made by tool/SealPreset.java and never part of the repository): the AI page asks for the
 * password, and the right one fills in the base URL, the model and the key at once; a wrong one
 * leaves the settings to be filled in by hand.
 *
 * Notes: the password is not stored anywhere; only AES-GCM's check tells a right one from a wrong
 * one. Unlocking takes about a second (PBKDF2), so call it off the main thread.
 */
object RemotePreset {
    private const val ASSET = "ai/remote_preset.bin"
    private const val ROUNDS = 310_000

    /** What a preset holds. */
    data class Preset(val baseUrl: String, val key: String, val model: String)

    /** Whether this build carries a sealed preset. */
    fun present(context: Context): Boolean = runCatching { context.assets.open(ASSET).close() }.isSuccess

    /** Opens the preset with [password]. Returns: it, or null for a wrong password or no preset. */
    fun unlock(context: Context, password: String): Preset? = runCatching {
        val bytes = context.assets.open(ASSET).use { it.readBytes() }
        if (bytes.size < 33 || String(bytes, 0, 4) != "KTP1") return null
        val salt = bytes.copyOfRange(4, 20)
        val iv = bytes.copyOfRange(20, 32)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val json = String(cipher.doFinal(bytes, 32, bytes.size - 32))
        @Suppress("UNCHECKED_CAST")
        val map = Json.parse(json) as Map<String, Any?>
        Preset(map["base_url"] as String, map["key"] as String, map["model"] as String)
    }.getOrNull()
}
