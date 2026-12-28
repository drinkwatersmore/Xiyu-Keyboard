/**
 * [INPUT]: 依赖 PersonalTraining、ContextOrder、ContextData、LearnedSeal 和 Android Keystore。
 * [OUTPUT]: ContextSense 按提交序号学习和撤销，迁移密文。主动删除后清理回退副本，clear 报告密文是否删掉。
 *           remove 幂等；引擎打不开时，磁盘上没有密文（ContextProfile.empty）才算删词完成。Around 是光标两侧的文字。
 * [POS]: 候选词和 Mitsu 之间的唯一通道。答案迟到或出错时给 null，KotomoService 就用原来的顺序。
 *        怎样挪动候选词由 Candidates.byContext 决定。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.settings.writeAtomically
import javax.crypto.SecretKey
import com.yuanzhe.kotomo.engine.ContextOrder
import com.yuanzhe.kotomo.engine.Lang
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** 一次输入开始时光标两侧的文字。只留在内存里，不写日志，不写文件。 */
internal data class Around(val before: String, val after: String, val personal: Boolean = false) {
    /** 两侧都没有文字，上下文说明不了什么。 */
    val empty: Boolean get() = before.isBlank() && after.isBlank()

    /** 在光标前又上屏了 [text] 之后的两侧文字。 */
    fun committed(text: String) = copy(before = (before + text).takeLast(CHARS))

    companion object {
        /** 光标前读多少字；光标后读一半。 */
        const val CHARS = 48
    }
}

/** 同一语言和转换方向的候选才能比较。 */
internal data class ContextGroup(val lang: Lang, val cross: Boolean = false)

/** 候选的目标顺序。只在原始组内应用。 */
internal class ContextClues(val raw: String, val ranked: Map<ContextGroup, List<String>>)

/** 通过输入框确认后才交给后台的点选数据。 */
internal data class ContextPick(val raw: String, val chosen: String, val other: String, val around: Around, val group: ContextGroup, val first: Boolean)

/** 主线程持有事件，只有排序线程读写原生序号。 */
internal class ContextCommit {
    var id = 0L
}

/** 文件队列独占。先认证再导入。普通写入不碰旧文件。主动删除先提交新版。 */
internal class ContextProfile(
    private val file: File,
    private val report: (String) -> Unit = {},
    private val key: () -> SecretKey,
) {
    private val legacy = File(file.parentFile, "context.kenc")
    private val legacyTemp = File(legacy.path + ".tmp")
    private var writable = false
    var migrating = false
        private set

    /** 仅在新版不存在时尝试旧容器。失败不暴露文件名、异常消息或原文。 */
    fun read(): String? {
        migrating = !file.exists() && legacy.exists()
        val source = if (migrating) legacy else file
        writable = !migrating && !file.exists()
        if (writable) return ""
        return runCatching {
            require(source.length() in 1..MAX_BYTES)
            val bytes = source.readBytes()
            require(LearnedSeal.container(bytes) == LearnedSeal.CONTAINER)
            val text = LearnedSeal.open(bytes, key())
            val prefix = if (migrating) "context-v1\n" else PREFIX
            require(text.startsWith(prefix))
            text.removePrefix(prefix).also { writable = true }
        }.onFailure { report("profile authentication or format failed") }.getOrNull()
    }

    /** 无法导入新版时禁止后续写入；旧版失败仅重建新版。 */
    fun rejected() {
        writable = migrating && writable
        report("profile import failed")
    }

    /** 只原子写入新版密文。空快照也阻止下一次启动重新导入。 */
    fun save(data: String): Boolean = writable && persist(data)

    /** 用当前密钥写新版；只有用户主动清空才允许跳过旧数据读取。 */
    private fun persist(data: String): Boolean {
        val saved = runCatching { writeAtomically(file, LearnedSeal.seal(PREFIX + data, key())) }.getOrDefault(false)
        if (!saved) report("profile save failed")
        return saved
    }

    /** 仅用户主动删词时调用。新版写入失败不得动回退副本。 */
    fun saveDeletion(kept: String): Boolean = save(kept) && removeLegacy()

    /** 新版、旧版和旧版临时密文都不存在：磁盘上没有可删的上下文记录。 */
    fun empty(): Boolean = !file.exists() && !legacy.exists() && !legacyTemp.exists()

    /** 正式文件和中断写入的旧密文都必须清除。 */
    private fun removeLegacy(): Boolean {
        val removed = !legacy.exists() || legacy.delete()
        val tempRemoved = !legacyTemp.exists() || legacyTemp.delete()
        if (!removed || !tempRemoved) report("legacy profile cleanup failed")
        return removed && tempRemoved
    }

    /** 主动清空先提交空快照，防止中断后重新导入旧版。无旧副本时直接清除新版。 */
    fun clear(): Boolean {
        if (legacy.exists() || legacyTemp.exists()) {
            if (!persist("")) return false
            writable = true
            return removeLegacy()
        }
        writable = !file.exists() || file.delete()
        val temp = File(file.path + ".tmp")
        val tempRemoved = !temp.exists() || temp.delete()
        if (!writable || !tempRemoved) report("profile cleanup failed")
        return writable && tempRemoved
    }

    private companion object {
        const val PREFIX = "context-v2\n"
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}

/** 串行访问会话。引擎线程最多等 8 毫秒。文件读写由独立队列执行。 */
internal class ContextSense(private val load: () -> Scorer?) {
    /** 排序的纯函数入口支持主机测试。原生会话由工作线程独占。 */
    class Scorer(
        val rank: (String, Around, List<String>) -> IntArray?,
        val forget: () -> Unit,
        val close: () -> Unit,
        val order: ContextOrder? = null,
    )

    /** 请求和序号一起失效。 */
    class Ask internal constructor(val id: Long, internal val answer: Future<ContextClues?>)

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "kotomo-context").apply { isDaemon = true } }
    private var scorer: Scorer? = null
    @Volatile private var ready = false
    @Volatile private var wanted = false
    private val latest = AtomicLong()
    private var late = 0
    private var pending: ContextCommit? = null

    /** 在后台打开引擎；已经打开或正在打开时什么也不做（主线程）。 */
    fun start() {
        if (wanted) return
        wanted = true
        thread.execute {
            scorer = runCatching(load).getOrNull()
            ready = scorer != null
        }
    }

    /** 关闭引擎并释放内存；[start] 可以再打开它（主线程）。 */
    fun stop() {
        if (!wanted) return
        wanted = false
        ready = false
        latest.incrementAndGet()
        thread.execute {
            ready = false
            scorer?.order?.snapshot()?.takeIf { it.isNotEmpty() }?.let(::save)
            pending = null
            scorer?.close?.invoke()
            scorer = null
        }
    }

    /** 键盘销毁时调用：关闭引擎，做完已排队的事后结束线程。 */
    fun close() {
        stop()
        thread.shutdown()
    }

    /** 丢弃引擎里留着的上下文（换输入框、进入无痕模式）。 */
    fun forget() {
        if (!wanted) return
        latest.incrementAndGet()
        thread.execute { pending = null; runCatching { scorer?.forget?.invoke() } }
    }

    /** 只传入有效的候选组。一个请求共用一次等待预算。 */
    fun ask(raw: String, around: Around?, groups: Map<ContextGroup, List<String>>): Ask? {
        if (!wanted || !ready || around == null || around.empty) return null
        val queries = groups.mapNotNull { (group, words) ->
            if (words.size < 2) null else letters(raw, group.lang)?.let { Triple(group, it, words.take(Candidates.CONTEXT_WINDOW)) }
        }
        if (queries.isEmpty()) return null
        val id = latest.incrementAndGet()
        return Ask(id, thread.submit<ContextClues?> {
            val engine = scorer ?: return@submit null
            val ranked = mutableMapOf<ContextGroup, List<String>>()
            for ((group, typed, words) in queries) {
                if (id != latest.get()) return@submit null
                val order = engine.rank(typed, around, words) ?: return@submit null
                if (order.size != words.size || order.toSet().size != words.size || order.any { it !in words.indices }) return@submit null
                val base = if (order.indices.any { order[it] != it }) order.map(words::get) else words
                val result = if (around.personal) PersonalTraining.rank(typed, group, around, base) else base
                if (result != words) ranked[group] = result
            }
            ContextClues(raw, ranked)
        })
    }

    /** 忽略迟到、过期或失败的请求。连续迟到五次后只轮询。 */
    fun take(ask: Ask): ContextClues? =
        runCatching { ask.answer.get(if (late >= LATE_LIMIT) 0 else WAIT_MS, TimeUnit.MILLISECONDS) }
            .onSuccess { late = 0 }.onFailure { late++ }
            .getOrNull()?.takeIf { ask.id == latest.get() && wanted }

    /** 先交还事件，再串行绑定序号。立即退格也排在同一事件之后。 */
    fun learn(context: Context, pick: ContextPick): ContextCommit? {
        if (!wanted || !ready) return null
        val event = ContextCommit()
        val submitted = PersonalTraining.recordingEpoch()
        thread.execute {
            pending = null
            val order = scorer?.order ?: return@execute
            if (pick.around.empty || pick.chosen == pick.other) return@execute order.forget()
            event.id = order.train(pick.raw, pick.chosen, pick.other, pick.around.before, pick.around.after)
            if (event.id == 0L) return@execute
            pending = event
            PersonalTraining.record(context, pick, event.id, submitted)
            order.snapshot()?.let(::save)
        }
        return event
    }

    /** 不用最新序号代替提交事件。过期请求不得撤销后来的记录。 */
    fun undo(context: Context, event: ContextCommit) {
        thread.execute {
            if (pending !== event) return@execute
            val order = scorer?.order ?: return@execute
            if (!order.undo(event.id)) return@execute
            pending = null
            PersonalTraining.undo(context, event.id)
            order.snapshot()?.let(::save)
        }
    }

    /** 把密封与落盘排到文件队列。 */
    private fun save(data: String) {
        io.execute { profile?.save(data) }
    }

    /** 清除排在之前的学习并等待旧写入完成。只在清除学习数据的后台线程调用。 */
    /** 清掉会话和密文。Returns: 密文文件删掉或本来就没有时为 true。 */
    private fun erase(): Boolean {
        latest.incrementAndGet()
        return thread.submit<Boolean> {
            pending = null
            scorer?.order?.restore("")
            io.submit<Boolean> { profile?.clear() ?: true }.get()
        }.get()
    }

    companion object {
        private val io = Executors.newSingleThreadExecutor { Thread(it, "kotomo-context-file").apply { isDaemon = true } }
        private var profile: ContextProfile? = null
        private var shared: ContextSense? = null

        /**
         * 排空此前的写入。未启动时临时加载同一会话，两个存储都成功才确认。
         * Notes: 重试幂等：词已不在快照里时照样写当前快照并清旧副本。引擎打不开且磁盘上
         * 没有任何上下文密文时，只看样本结果。[done] 在排序线程上调用。
         */
        fun remove(context: Context, word: String, done: (Boolean) -> Unit = {}) {
            val app = context.applicationContext
            val sense = on(app)
            sense.latest.incrementAndGet()
            sense.thread.execute {
                sense.pending = null
                val samples = PersonalTraining.forget(app, word)
                val saved = runCatching {
                    val temporary = if (sense.scorer == null) sense.load() else null
                    try {
                        val order = (sense.scorer ?: temporary)?.order
                            ?: return@runCatching io.submit<Boolean> { profile?.empty() ?: true }.get()
                        val kept = order.withoutWord(word) ?: return@runCatching false
                        io.submit<Boolean> { profile?.saveDeletion(kept) == true }.get()
                    } finally {
                        temporary?.close?.invoke()
                    }
                }.getOrDefault(false)
                done(runCatching { samples.get() }.getOrDefault(false) && saved)
            }
        }

        /** 进程内共用一个队列，服务重建和清除学习时不会写回旧快照。 */
        @Synchronized fun on(context: Context): ContextSense {
            val app = context.applicationContext
            return shared ?: create(app).also {
                profile = ContextProfile(File(app.noBackupFilesDir, "context-v2.kenc"),
                    { android.util.Log.w("KotomoContext", it) }, MixedLearning::keystoreKey)
                shared = it
            }
        }

        /** 同时清除运行中的会话和密文。Returns: 密文没删掉时为 false。 */
        fun clear(context: Context): Boolean = on(context).erase()

        /** 一次按键最多为它等多久。 */
        const val WAIT_MS = 8L
        /** 连续迟到这么多次后不再等，直到它又按时答上一次。 */
        const val LATE_LIMIT = 5
        /** 更长的输入里，整句很难和引擎的候选对上。 */
        private const val LETTERS = 64
        private const val DIRECTORY = "mitsu"

        /**
         * [raw] 交给 Mitsu 的写法：小写，去掉分隔符。日文保留长音 `-` 和 `n'`（ん）。
         * Returns: 含有别的字符、为空或太长时为 null。
         */
        fun letters(raw: String, lang: Lang): String? {
            val typed = raw.lowercase().replace('ü', 'v').replace(" ", "")
            val joined = if (lang == Lang.JAPANESE) typed.replace(LONE_APOSTROPHE, "") else typed.replace("'", "")
            val allowed = joined.all { it in 'a'..'z' || (lang == Lang.JAPANESE && (it == '-' || it == '\'')) }
            return joined.takeIf { allowed && it.isNotEmpty() && it.length <= LETTERS }
        }

        private val LONE_APOSTROPHE = Regex("(?<!n)'")

        /**
         * 用安装包里的数据打开 Mitsu 的 ContextSense。
         * Notes: 打开时先做一次自检（“他说的” 之后的 hua 应当是话）。自检前崩溃两次，这次安装就不再打开它。
         */
        private fun create(context: Context) = ContextSense {
            val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val data = ContextData(File(context.noBackupFilesDir, DIRECTORY), installed.toString()) { context.assets.open("$DIRECTORY/$it") }
            val path = data.prepare()?.path
            if (path == null || !data.trying()) return@ContextSense null
            val order = ContextOrder.open(path)
            val sound = order?.rerank("hua", listOf("花", "话"), "他说的", "")?.firstOrNull() == 1
            data.worked()
            if (order == null || !sound) return@ContextSense null.also { order?.close() }
            val saved = io.submit<String?> { profile?.read() }.get()
            if (saved != null) {
                val accepted = order.restore(saved)
                if (!accepted) {
                    io.submit { profile?.rejected() }.get()
                    if (!order.restore("")) return@ContextSense null.also { order.close() }
                }
                if (profile?.migrating == true) {
                    val migrated = order.snapshot() ?: return@ContextSense null.also { order.close() }
                    io.submit { profile?.save(migrated) }.get()
                }
            }
            Scorer({ raw, around, words -> order.rerank(raw, words, around.before, around.after) }, order::forget, order::close, order)
        }
    }
}
