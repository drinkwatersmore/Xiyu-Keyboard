/**
 * [INPUT]: 依赖 libkotomo_context.so 和校验后的模型。
 * [OUTPUT]: 提供候选排列、点选序号、匹配撤销和原生删词快照。
 * [POS]: 由 ContextSense 串行调用。文件读写留给应用。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.engine

/** 持有一个 Mitsu 会话。所有字符串按标准 UTF-8 传递。 */
class ContextOrder private constructor(private var handle: Long) : AutoCloseable {
    /** 返回本组序号的排列，出错时为 null。 */
    fun rerank(raw: String, words: List<String>, left: String, right: String): IntArray? =
        nativeRank(handle, raw.toByteArray(), words.map { it.toByteArray() }.toTypedArray(), left.toByteArray(), right.toByteArray())

    /** 仅有效训练返回非零序号。 */
    fun train(raw: String, chosen: String, other: String, left: String, right: String): Long =
        nativeTrain(handle, raw.toByteArray(), chosen.toByteArray(), other.toByteArray(), left.toByteArray(), right.toByteArray())

    /** 只撤销最近一次匹配的有效训练。 */
    fun undo(id: Long) = nativeUndo(handle, id)

    /** 原生删除比较组和记忆并重新导出。空串也是有效快照。 */
    fun withoutWord(word: String) = nativeProfile(handle, null, word.toByteArray())?.decodeToString()

    /** 导出完整快照。 */
    fun snapshot() = nativeProfile(handle, null, null)?.decodeToString()

    /** 恢复记录，空串清除全部学习。 */
    fun restore(data: String) = nativeProfile(handle, data.toByteArray(), null) != null

    /** 丢弃编辑框缓存和撤销记录。 */
    fun forget() = nativeForget(handle)

    /** 释放模型。 */
    override fun close() {
        nativeClose(handle)
        handle = 0
    }

    companion object {
        /** 打开本地模型，损坏时返回 null。 */
        fun open(path: String): ContextOrder? {
            System.loadLibrary("kotomo_context")
            return nativeOpen(path.toByteArray()).takeIf { it != 0L }?.let(::ContextOrder)
        }

        /** 创建独立会话。 */
        @JvmStatic private external fun nativeOpen(directory: ByteArray): Long
        /** 传递排序请求。 */
        @JvmStatic private external fun nativeRank(handle: Long, raw: ByteArray, words: Array<ByteArray>, left: ByteArray, right: ByteArray): IntArray?
        /** 返回本进程唯一的原生训练序号。 */
        @JvmStatic private external fun nativeTrain(handle: Long, raw: ByteArray, chosen: ByteArray, other: ByteArray, left: ByteArray, right: ByteArray): Long
        /** 撤销指定序号。 */
        @JvmStatic private external fun nativeUndo(handle: Long, id: Long): Boolean
        /** 读取、还原或删除指定词。 */
        @JvmStatic private external fun nativeProfile(handle: Long, data: ByteArray?, word: ByteArray?): ByteArray?
        /** 清除短期缓存。 */
        @JvmStatic private external fun nativeForget(handle: Long)
        /** 销毁会话。 */
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
