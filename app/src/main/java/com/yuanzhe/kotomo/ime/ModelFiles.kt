package com.yuanzhe.kotomo.ime

import java.io.File
import java.io.RandomAccessFile
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** One file of a downloaded model: its path in the model, size and SHA-256 (as published). */
class ModelFile(val name: String, val size: Long, val sha256: String)

/**
 * Downloads a model's files the person asked for (the speech model, [SpeechModel]; the writing
 * model, WritingModel): from each source in turn, resumed after an interruption, every file checked
 * against its SHA-256 before it counts, and a `.verified` stamp written when all are in.
 *
 * Notes: blocking; run on a worker thread. HTTPS only; redirects are followed here (Hugging Face and
 * its mirror hand over to their CDNs with 302 and 308) keeping the range on every hop.
 */
object ModelFiles {
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    private const val MAX_REDIRECTS = 8
    /** The stamp a complete, checked download leaves in its directory. */
    const val VERIFIED = ".verified"

    /** Whether [dir] holds a complete, checked download. */
    fun verified(dir: File): Boolean = File(dir, VERIFIED).isFile

    /**
     * Downloads [files] into [dir] from the first of [sources] (URL prefixes) that serves each.
     * Inputs: [onProgress] receives the share done, 0–1, about every megabyte.
     * Throws: on a network failure or a damaged file (the next call resumes).
     */
    fun fetch(dir: File, files: List<ModelFile>, sources: List<String>, onProgress: (Float) -> Unit) {
        dir.mkdirs()
        val total = files.sumOf { it.size }
        var done = files.filter { File(dir, it.name).length() == it.size }.sumOf { it.size }
        for (f in files) {
            val target = File(dir, f.name).apply { parentFile?.mkdirs() }
            if (target.length() == f.size && sha256(target) == f.sha256) continue
            if (target.length() == f.size) done -= f.size
            val part = File(target.path + ".part")
            if (target.exists()) target.delete()
            var lastError: Exception? = null
            for (source in sources) {
                try {
                    get(source + f.name, part, f.size) { bytes -> onProgress(((done + bytes).toFloat() / total).coerceIn(0f, 1f)) }
                    lastError = null
                    break
                } catch (e: Exception) {
                    lastError = e
                }
            }
            lastError?.let { throw it }
            if (sha256(part) != f.sha256) {
                part.delete()
                throw IllegalStateException("checksum")
            }
            check(part.renameTo(target))
            done += f.size
        }
        File(dir, VERIFIED).writeText("1")
    }

    /** Downloads [url] into [part], resuming what it holds, up to [size] bytes; [onBytes] reports progress. */
    private fun get(url: String, part: File, size: Long, onBytes: (Long) -> Unit) {
        var have = part.length().takeIf { it < size } ?: 0L.also { part.delete() }
        var at = URL(url)
        var c: HttpsURLConnection
        var hops = 0
        while (true) {
            c = at.openConnection() as? HttpsURLConnection ?: throw IllegalStateException("insecure")
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            if (c.responseCode !in REDIRECTS) break
            val next = c.getHeaderField("Location") ?: throw IllegalStateException("redirect")
            c.disconnect()
            at = URL(at, next)
            if (++hops > MAX_REDIRECTS) throw IllegalStateException("redirects")
        }
        val code = c.responseCode
        if (code == 200) have = 0 else if (code != 206) throw IllegalStateException("http $code")
        RandomAccessFile(part, "rw").use { out ->
            out.setLength(have)
            out.seek(have)
            c.inputStream.use { input ->
                val buf = ByteArray(1 shl 16)
                var last = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    have += n
                    if (have > size) throw IllegalStateException("size")
                    if (have - last >= 1 shl 20) {
                        last = have
                        onBytes(have)
                    }
                }
            }
        }
        if (have != size) throw IllegalStateException("short")
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
