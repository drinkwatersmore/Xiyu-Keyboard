/**
 * [INPUT]: 读取本机训练授权、成功点选和系统充电空闲状态。
 * [OUTPUT]: 按提交序号撤销样本，提供后台训练、只读推理快照、样本计数和回滚。clear 如实返回是否删净。
 * [POS]: JobScheduler 限制训练时机。文件队列串行处理删除与模型发布。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.yuanzhe.kotomo.settings.Settings
import com.yuanzhe.kotomo.settings.SettingsStore
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 只向设置页公开数量和状态。 */
internal data class TrainingStatus(val samples: Int = 0, val trained: Boolean = false, val rollback: Boolean = false, val failed: Boolean = false)

/** 训练不占用上下文线程。模型发布后只读。 */
internal object PersonalTraining {
    private const val JOB_ID = 0x6b6f7403
    private val io = Executors.newSingleThreadExecutor { Thread(it, "kotomo-training-files").apply { isDaemon = true } }
    private val revision = AtomicLong()
    private val epoch = AtomicLong()

    /** 排序任务入队前捕获授权代次，清空后不接收旧任务。 */
    fun recordingEpoch() = epoch.get()
    private var files: PersonalFiles? = null
    @Volatile private var enabled = false
    @Volatile private var activeModel: PersonalRank? = null
    val status = MutableStateFlow(TrainingStatus())

    /** 只有本机开启两项开关，且不在无痕模式时才用。 */
    fun allowed(s: Settings) = s.mixed.contextOrder && s.mixed.personalTraining && !s.incognito

    /** 由设置流驱动，进程重建后恢复调度。 */
    fun configure(context: Context, on: Boolean) {
        enabled = on
        if (!on) {
            epoch.incrementAndGet()
            revision.incrementAndGet()
            activeModel = null
        }
        io.execute {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return@execute
            if (on != enabled) return@execute
            if (!on) {
                jobs.cancel(JOB_ID)
                return@execute
            }
            access(context) { load() }
            if (enabled && jobs.getPendingJob(JOB_ID) == null) {
                val info = JobInfo.Builder(JOB_ID, ComponentName(context, PersonalTrainingJob::class.java))
                    .setRequiresCharging(true).setRequiresDeviceIdle(true).setRequiresBatteryNotLow(true)
                    .setPeriodic(TimeUnit.DAYS.toMillis(1)).build()
                if (runCatching { jobs.schedule(info) }.getOrNull() != JobScheduler.RESULT_SUCCESS) status.value = status.value.copy(failed = true)
            }
        }
    }

    /** 文件只在 io 队列访问。密钥或文件异常时停用推理。 */
    private fun access(context: Context, action: PersonalFiles.() -> Unit): Boolean {
        try {
            val store = files ?: PersonalFiles(File(context.noBackupFilesDir, "personal-rank"), MixedLearning::keystoreKey)
                .also { files = it }
            store.action()
            activeModel = if (enabled) store.model else null
            status.value = TrainingStatus(store.count, store.model != null, store.canUndo)
            return true
        } catch (_: Exception) {
            activeModel = null
            status.value = status.value.copy(failed = true)
            return false
        }
    }

    /** 输入路径只读权重，不等待文件和训练。 */
    fun rank(raw: String, group: ContextGroup, around: Around, words: List<String>): List<String> =
        if (enabled && around.personal) activeModel?.rank(raw, group, around, words) ?: words else words

    /** 写入明确点选。无效候选不得撤销之前的记录。 */
    fun record(context: Context, pick: ContextPick, commit: Long, submitted: Long) {
        val save = enabled && pick.around.personal
        io.execute {
            if (save && enabled && submitted == epoch.get()) access(context) {
                load()
                append(pick, commit)
            }
        }
    }

    /** 只撤回对应的最后一个训练样本。 */
    fun undo(context: Context, commit: Long) {
        revision.incrementAndGet()
        io.execute {
            access(context) { undo(commit) }
        }
    }

    /** 删除含该词的正负样本，使在途训练结果失效。 */
    fun forget(context: Context, word: String): java.util.concurrent.Future<Boolean> {
        revision.incrementAndGet()
        return io.submit<Boolean> {
            val token = RankSample.token(word)
            access(context) { remove { it.chosen == token || it.other == token } }
        }
    }

    /** 设置页撤回上一次成功发布。 */
    fun rollback(context: Context) {
        revision.incrementAndGet()
        val app = context.applicationContext
        io.execute { access(app) { rollback() } }
    }

    /**
     * 用于后台清除流程。排在之前的写入全部结束后才返回。
     * Returns: 目录能枚举且每个文件都删掉时为 true；枚举失败、删不掉或密钥异常时为 false。
     */
    fun clear(context: Context): Boolean {
        epoch.incrementAndGet()
        revision.incrementAndGet()
        activeModel = null
        return io.submit<Boolean> {
            access(context) { clear() }
        }.get()
    }

    /** 训练与文件线程分离。撤销、删除、取消和温度变化均可阻止发布。 */
    suspend fun train(context: Context, safe: () -> Boolean) = withContext(Dispatchers.Default) {
        val version = revision.get()
        val running = { isActive && enabled && version == revision.get() && safe() }
        val snapshot = io.submit<Triple<List<RankSample>, PersonalRank?, Long>?> {
            var result: Triple<List<RankSample>, PersonalRank?, Long>? = null
            access(context) {
                load()
                if (count >= PersonalRank.MINIMUM) result = Triple(samples(), model, evaluated)
            }
            result
        }.get() ?: return@withContext
        val (rows, current, evaluated) = snapshot
        if (rows.count { it.id > evaluated } < PersonalRank.NEW_CHOICES || !running()) return@withContext
        val candidate = PersonalRank.train(rows, current, evaluated, running)
        io.submit {
            if (running()) access(context) {
                if (model === current && this.evaluated == evaluated) promote(candidate, rows.last().id)
            }
        }.get()
    }
}

/** 系统在充电且空闲时启动。电池温度达到 40°C 或系统报告中度发热时暂停。 */
class PersonalTrainingJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    /** 额外检查温度与充电状态。短期缓存避免每批样本都查询系统。 */
    private fun cool(): Boolean {
        val power = getSystemService(PowerManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT >= 29 && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) return false
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        return battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) in 0 until 400 &&
            battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 && !power.isInteractive
    }

    /** 重新核对授权，进程重建时不依赖键盘实例。 */
    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            val store = SettingsStore.get(applicationContext)
            val settings = store.loaded.filterNotNull().first()
            if (PersonalTraining.allowed(settings)) {
                var checked = 0L
                var ok = false
                PersonalTraining.train(applicationContext) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (checked == 0L || now - checked >= 1000) {
                        ok = runCatching { cool() }.getOrDefault(false)
                        checked = now
                    }
                    ok && store.loaded.value?.let(PersonalTraining::allowed) == true
                }
            }
            if (isActive) jobFinished(params, false)
        }
        return true
    }

    /** 服务销毁时取消未完成的训练。 */
    override fun onDestroy() {
        work?.cancel()
        super.onDestroy()
    }

    /** 充电或空闲约束消失时取消，不发布半成品。 */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
