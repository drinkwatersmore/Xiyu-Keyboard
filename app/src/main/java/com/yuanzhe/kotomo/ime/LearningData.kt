/**
 * [INPUT]: 依赖引擎文件、KeyboardMemory、MixedLearning、NextWords、ContextSense 和 PersonalTraining。
 * [OUTPUT]: 清除个人学习记录与上下文密文。各存储给出可等待的结果，后台汇总后报告是否全部删净。
 * [POS]: 服务与设置页共用清除路径。只在后台线程等待，主线程和按键线程从不阻塞。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import com.yuanzhe.kotomo.backup.Backups
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Clears what Kotomo learned from typing (PLAN §8.8, Privacy → Clear learning data): librime's
 * learned words and frequencies, Mozc's conversion history, Mixed mode's learned readings
 * ([MixedLearning]), the next words ([NextWords]), the context profile ([ContextSense]), the
 * personal model and its samples ([PersonalTraining]), the emoji history, and the mode and script
 * remembered per app. Modes the person fixed for an app, the settings, the clipboard history
 * (cleared on its own) and dictionaries the person added stay.
 *
 * Notes: the engines own their files while open, so when the keyboard is running it clears them on
 * its engine thread (closing and reopening the engines, [attach]); otherwise the files are deleted
 * on a background thread. Both run in the app's one process. Every store reports its own result;
 * they are joined on the background thread, never on the main or the engine thread.
 */
object LearningData {
    /** The running keyboard's way to clear on its engine thread, or null when it is not running. */
    @Volatile private var keyboard: ((done: (Boolean) -> Unit) -> Unit)? = null
    private val background = Executors.newSingleThreadExecutor { Thread(it, "kotomo-clear").apply { isDaemon = true } }

    /** Called by the keyboard service when it starts (after the first unlock) and with null when it stops. */
    fun attach(clear: ((done: (Boolean) -> Unit) -> Unit)?) {
        keyboard = clear
    }

    /**
     * Clears the learning data.
     * Side effects: deletes librime's user dictionaries and Mozc's profile, empties Mixed mode's
     * learned readings and next words, deletes the backup kept to undo a restore (it holds
     * learned readings too), rewrites the keyboard memory; [done] runs on the main thread afterwards.
     * Returns (to [done]): true only when every store confirmed its files are gone or rewritten;
     * false when any delete, directory listing or write failed. The settings then say so and offer
     * to try again; a retry writes every store again even where memory is already empty.
     * Nothing learned is passed on, only whether it worked.
     */
    fun clear(context: Context, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        val stores = listOf(
            KeyboardMemory.get(app).update(force = true, transform = ::forget),
            MixedLearning.get(app).clear(),
            NextWords.get(app).clear(),
        )
        val main = Handler(Looper.getMainLooper())
        val finish = { files: Boolean ->
            background.execute {
                val ok = joined(stores) && files
                main.post { done(ok) }
            }
        }
        keyboard?.let { return it { ok -> finish(ok) } }
        background.execute { finish(deleteFiles(app)) }
    }

    /**
     * Forgets one word everywhere it was learned (Delete on the Learned readings page, Forget in a
     * candidate's details): Mixed mode's reading [reading] (its letters and text) when given, the
     * context profile and the personal samples holding [text].
     * Returns (to [done], main thread): true only when every store wrote its change to disk.
     * Notes: a retry is idempotent and writes each store's current state (never a snapshot taken
     * before an earlier, partly successful attempt), so what already went stays gone. Waits only
     * on the background thread.
     */
    fun forgetWord(context: Context, text: String, reading: Pair<String, String>?, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        val learned = reading?.let { key -> MixedLearning.get(app).update(force = true) { l -> l.readings[key]?.let(l::without) ?: l } }
        val main = Handler(Looper.getMainLooper())
        ContextSense.remove(app, text) { sense ->
            background.execute {
                val ok = joined(listOfNotNull(learned)) && sense
                main.post { done(ok) }
            }
        }
    }

    /**
     * Waits for every store's result (background thread only).
     * Returns: true only when each one finished with true; a failure, an exception or a store that
     * does not answer within [WAIT_S] seconds counts as false. Every result is waited for, even
     * after one failed.
     */
    internal fun joined(results: List<Future<Boolean>>): Boolean =
        results.map { runCatching { it.get(WAIT_S, TimeUnit.SECONDS) }.getOrDefault(false) }.all { it }

    /**
     * Deletes the engines' learning files (the engines must be closed).
     * Returns: true only when every step deleted what it had to; every step runs even after one fails.
     */
    internal fun deleteFiles(context: Context): Boolean {
        val training = runCatching { PersonalTraining.clear(context) }.getOrDefault(false)
        val sense = runCatching { ContextSense.clear(context) }.getOrDefault(false)
        val engines = clearFiles(RimeFiles(context).user, File(context.filesDir, MOZC_PROFILE))
        val undo = File(context.filesDir, Backups.BEFORE).let { !it.exists() || it.delete() }
        return training && sense && engines && undo
    }

    /**
     * Deletes librime's learned data in [rimeUser] (every `*.userdb` database, its `*.userdb.txt`
     * snapshot and the `sync` directory) and empties Mozc's [mozcProfile]; librime's deployed
     * `build/` and its settings files stay.
     * Returns: false when something could not be deleted, or when a directory that exists cannot
     * be listed (an unreadable directory is never taken for an empty one).
     * Notes: pure file work; unit-tested.
     */
    internal fun clearFiles(rimeUser: File, mozcProfile: File): Boolean {
        val rime = listed(rimeUser)
            ?.filter { it.name.endsWith(".userdb") || it.name.endsWith(".userdb.txt") || it.name == "sync" }
            ?.map { it.deleteRecursively() }
        val mozc = listed(mozcProfile)?.map { it.deleteRecursively() }
        return rime != null && mozc != null && rime.all { it } && mozc.all { it }
    }

    /** The entries of [dir]: empty when it does not exist, null when it exists but cannot be listed. */
    private fun listed(dir: File): List<File>? = if (!dir.exists()) emptyList() else dir.listFiles()?.toList()

    /**
     * Returns [memory] without what was learned: no emoji history, no last mode, and per app only
     * the fixed mode (and members a newer version keeps).
     */
    internal fun forget(memory: Memory): Memory = memory.copy(
        lastMode = null,
        apps = memory.apps.mapValues { (_, a) -> a.copy(mode = null, script = null) }.filterValues { !it.empty },
        emoji = EmojiMemory(extra = memory.emoji.extra),
    )

    /** Mozc's profile directory under `files/` (KotomoService.openMozc). */
    const val MOZC_PROFILE = "mozc/profile"

    /** The longest wait for one store's result before it counts as failed. */
    private const val WAIT_S = 30L
}
