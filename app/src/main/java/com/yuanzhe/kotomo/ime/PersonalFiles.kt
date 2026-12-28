/**
 * [INPUT]: 依赖 LearnedSeal 的 AES-GCM 容器、Keystore 密钥与原子写入。
 * [OUTPUT]: 按原生提交序号撤回分页对照样本、当前模型及单步回滚。
 * [POS]: 只在 PersonalTraining 的文件队列访问。未知版本或损坏时拒绝覆盖。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import com.yuanzhe.kotomo.settings.writeAtomically
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64
import javax.crypto.SecretKey

/** 每页 250 条，最多 200 页。一次点选只改一页。 */
internal class PersonalFiles(private val dir: File, private val key: () -> SecretKey) {
    private val pages = sortedMapOf<Long, List<RankSample>>()
    private val state = File(dir, "network.kenc")
    private var previous: PersonalRank? = null
    var model: PersonalRank? = null
        private set
    var evaluated = 0L
        private set
    var canUndo = false
        private set
    private var next = 1L
    private var loaded = false
    private var pendingCommit = 0L
    private var pendingSample = 0L
    val count get() = pages.values.sumOf { it.size }

    /** 文件名和版本位于密文内，阻止不同类型的容器互换。 */
    private fun save(file: File, body: DataOutputStream.() -> Unit) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeUTF("personal-v1/" + file.name)
            it.writeLong(System.currentTimeMillis())
            it.body()
        }
        val text = Base64.getEncoder().encodeToString(bytes.toByteArray())
        check(writeAtomically(file, LearnedSeal.seal(text, key())))
    }

    /** 在认证成功、版本和长度匹配后读取。 */
    private fun read(file: File, body: DataInputStream.() -> Unit) {
        require(file.length() in 1L..if (file == state) 8_000_000L else 48_000L)
        val bytes = file.readBytes()
        require(LearnedSeal.container(bytes) == LearnedSeal.CONTAINER)
        val raw = Base64.getDecoder().decode(LearnedSeal.open(bytes, key()))
        DataInputStream(ByteArrayInputStream(raw)).use {
            require(it.readUTF() == "personal-v1/" + file.name)
            it.readLong()
            it.body()
            require(it.read() == -1)
        }
    }

    /** 仅从加密页恢复。丢失或无法认证的文件不会被新样本覆盖。 */
    fun load() {
        if (loaded) return
        pages.clear()
        if (state.exists()) read(state) {
            evaluated = readLong()
            canUndo = readBoolean()
            model = network()
            previous = network()
        }
        val files = if (dir.exists()) checkNotNull(dir.listFiles()).toList() else emptyList()
        for (file in files) {
            if (!file.name.endsWith(".kenc")) continue
            val page = file.name.removeSuffix(".kenc").toLongOrNull() ?: continue
            require(page >= 0 && pages.size < PersonalRank.LIMIT / PAGE)
            read(file) {
                val n = readInt()
                require(n in 1..PAGE)
                pages[page] = List(n) {
                    RankSample(readLong(), readLong(), readLong(), readLong(), readBoolean(), LongArray(RankSample.CUES) { readLong() })
                }
            }
        }
        next = maxOf(evaluated, pages.values.lastOrNull()?.last()?.id ?: 0) + 1
        loaded = true
    }

    /** 一次性提取训练快照。 */
    fun samples() = pages.values.flatten()

    /** 保留最近使用的样本页。 */
    fun append(pick: ContextPick, commit: Long = 0L): Long? {
        pendingCommit = 0L
        check(loaded)
        val sample = RankSample.from(next, pick) ?: return null
        val page = (next - 1) / PAGE
        if (page !in pages && pages.size >= PersonalRank.LIMIT / PAGE) replace(pages.firstKey(), emptyList())
        replace(page, pages[page].orEmpty() + sample)
        pendingCommit = commit
        pendingSample = next
        return next++
    }

    /** 原生序号仅在进程内使用，不改变持久化样本编号。 */
    fun undo(commit: Long) {
        if (commit == 0L || commit != pendingCommit) return
        remove { it.id == pendingSample }
        pendingCommit = 0L
    }

    /** 撤销或删除时同时失效包含该记录的模型。 */
    fun remove(matches: (RankSample) -> Boolean) {
        load()
        val changed = pages.filterValues { rows -> rows.any(matches) }
        if (changed.isEmpty()) return
        if (changed.values.any { rows -> rows.any { it.id <= evaluated && matches(it) } }) commit(null, null, 0, false)
        for ((page, rows) in changed) replace(page, rows.filterNot(matches))
    }

    /** 先写密文再更新内存。 */
    private fun replace(page: Long, rows: List<RankSample>) {
        val file = File(dir, "$page.kenc")
        if (rows.isEmpty()) {
            check(!file.exists() || file.delete())
            pages.remove(page)
            return
        }
        save(file) {
            writeInt(rows.size)
            for (s in rows) {
                writeLong(s.id)
                writeLong(s.reading)
                writeLong(s.chosen)
                writeLong(s.other)
                writeBoolean(s.first)
                for (cue in s.cues) writeLong(cue)
            }
        }
        pages[page] = rows
    }

    /** 只有通过验证的模型才替换当前版本。 */
    fun promote(candidate: PersonalRank?, through: Long) {
        check(loaded && through > evaluated)
        if (candidate == null) commit(model, previous, through, canUndo)
        else commit(candidate, model, through, true)
    }

    /** 保留评估进度，避免当晚立即重复训练。 */
    fun rollback() {
        load()
        if (canUndo) commit(previous, null, evaluated, false)
    }

    /** 单个密文原子替换当前权重、回滚权重与评估游标。 */
    private fun commit(current: PersonalRank?, prior: PersonalRank?, id: Long, undo: Boolean) {
        save(state) {
            writeLong(id)
            writeBoolean(undo)
            network(current)
            network(prior)
        }
        model = current
        previous = prior
        evaluated = id
        canUndo = undo
    }

    /** 写入固定形状的浮点权重和对照键。 */
    private fun DataOutputStream.network(rank: PersonalRank?) {
        writeBoolean(rank != null)
        if (rank == null) return
        writeLong(rank.through)
        writeInt(rank.pairs.size)
        for (k in rank.pairs) writeLong(k)
        for (w in rank.weights) writeFloat(w)
    }

    /** 拒绝越界长度和非有限参数。 */
    private fun DataInputStream.network(): PersonalRank? {
        if (!readBoolean()) return null
        val id = readLong()
        val size = readInt()
        require(size in 1..PersonalRank.LIMIT)
        val pairs = LongArray(size) { readLong() }
        val weights = FloatArray(PersonalRank.SIZE) { readFloat().also { require(it.isFinite()) } }
        return PersonalRank(weights, pairs, id)
    }

    /**
     * 清除该目录的正式文件、临时密文和内存状态，无需解密。
     * Notes: 目录枚举失败或任一文件删不掉时抛出 IllegalStateException。其余文件仍会尝试删除。
     */
    fun clear() {
        if (dir.exists()) check(checkNotNull(dir.listFiles()).map { it.isFile && it.delete() }.all { it })
        pages.clear()
        model = null
        previous = null
        evaluated = 0
        next = 1
        pendingCommit = 0L
        canUndo = false
        loaded = true
    }

    private companion object {
        const val PAGE = 250
    }
}
