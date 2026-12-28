/**
 * [INPUT]: 依赖安装包 assets/mitsu 里的四个模型、热词读音表和 mitsu.sha256 清单。
 * [OUTPUT]: ContextData 给出排除搭配表的已校验目录，并记录打开引擎时是否崩溃过。
 * [POS]: ContextSense 打开引擎前的唯一一步。Mitsu 只能按路径映射文件，所以数据要先复制出来。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * 把 Mitsu 的数据放进 [dir]（不参与备份的内部目录），并看守第一次运行。
 * Inputs: [install] 标识这一次安装；[asset] 按文件名打开安装包里的数据。
 * Notes: 在 ContextSense 的线程上调用。
 */
internal class ContextData(private val dir: File, private val install: String, private val asset: (String) -> InputStream) {
    private val stamp = File(dir, ".stamp")
    private val trial = File(dir, ".trial")

    /**
     * 返回可以打开的数据目录；数据已在且清单没变时不再复制。
     * Returns: 清单为空或校验不符时为 null，不留下半份数据的标记。
     */
    fun prepare(): File? {
        val manifest = asset(MANIFEST).use { it.readBytes().decodeToString() }
        val files = manifest.lines().map { it.trim().split(Regex("\\s+")) }.filter { it.size == 2 }
        if (files.isEmpty() || files.any { it[1] == "pairs.bin" }) return null
        // 原生引擎按文件存在性加载搭配表，命中旧缓存时也必须排除它。
        val pairs = File(dir, "pairs.bin")
        if (pairs.exists() && !pairs.delete()) return null
        if (stamp.isFile && stamp.readText() == manifest && files.all { (_, name) -> name == "readings.tsv" || File(dir, name).isFile }) return dir
        stamp.delete()
        dir.mkdirs()
        for ((hash, name) in files) if (name != "readings.tsv" && !copy(name, hash)) return null
        stamp.writeText(manifest)
        return dir
    }

    /**
     * 记下“正在打开引擎”。引擎崩溃时进程会消失，这条记录就留了下来。
     * Returns: 这次安装已有 [TRIALS] 次没能走到 [worked] 时为 false，不要再打开。
     */
    fun trying(): Boolean {
        val failed = runCatching { trial.readLines() }.getOrNull()?.takeIf { it.firstOrNull() == install }?.getOrNull(1)?.toIntOrNull() ?: 0
        if (failed >= TRIALS) return false
        trial.writeText("$install\n${failed + 1}")
        return true
    }

    /** 引擎打开并答对了自检：清除 [trying] 的记录。 */
    fun worked() {
        trial.delete()
    }

    /** 复制一个文件并核对 SHA-256，先写临时文件再改名。 */
    private fun copy(name: String, hash: String): Boolean {
        val part = File(dir, "$name.part")
        val digest = MessageDigest.getInstance("SHA-256")
        asset(name).use { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        val same = digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } == hash
        if (same) Files.move(part.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING) else part.delete()
        return same
    }

    companion object {
        /** 清单：每行一个 SHA-256 和文件名，与 third_party/mitsu/assets 里的相同。 */
        const val MANIFEST = "mitsu.sha256"
        /** 同一次安装里最多允许几次没走完的打开；进程也可能因别的原因被系统结束。 */
        const val TRIALS = 2
    }
}
