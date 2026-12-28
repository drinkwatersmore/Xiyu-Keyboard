/**
 * [INPUT]: 依赖 SettingsStore、PersonalTraining、ContextSense、学习数据、键盘记忆、延迟统计，以及 Rows 和 GlassControls。
 * [OUTPUT]: 提供不能写成一条选项的内容：诊断页、界面语言页、学习记录页、清除按钮、加密卡片和隐私说明，另有模式与模糊音的名称。
 * [POS]: 由 OptionPages 放进各页。能写成开关、滑杆和选择的都归 Options。清除学习数据失败时提示并可再试。
 *        删一条读法走 LearningData.forgetWord。任一存储没写盘时，这一行留在原处并可重试（learnedRows）。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.FuzzyRule
import com.yuanzhe.kotomo.ime.GlassProgress
import com.yuanzhe.kotomo.ime.JapaneseFuzzyRule
import com.yuanzhe.kotomo.ime.KeyboardMemory
import com.yuanzhe.kotomo.ime.LearningData
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.Probe
import com.yuanzhe.kotomo.ime.RimeFiles
import com.yuanzhe.kotomo.ime.clipboard.ClipboardHistory

/** Names each input mode in the settings. */
@get:StringRes
internal val Mode.label get() = when (this) {
    Mode.MIXED -> R.string.mode_mixed
    Mode.CHINESE -> R.string.mode_chinese
    Mode.JAPANESE -> R.string.mode_japanese
    Mode.ENGLISH -> R.string.mode_english
    Mode.PC -> R.string.mode_pc
}

/** Names each Chinese script in the settings and the quick panel. */
@get:StringRes
internal val ChineseScript.label get() = when (this) {
    ChineseScript.SIMPLIFIED -> R.string.script_simplified
    ChineseScript.TRADITIONAL -> R.string.script_traditional
    ChineseScript.TAIWAN -> R.string.script_taiwan
    ChineseScript.HONG_KONG -> R.string.script_hong_kong
}

/** Names each Mixed-mode level in the settings. */
@get:StringRes
internal val MixedLevel.label get() = when (this) {
    MixedLevel.CONSERVATIVE -> R.string.level_conservative
    MixedLevel.BALANCED -> R.string.level_balanced
    MixedLevel.AGGRESSIVE -> R.string.level_aggressive
}

/** Names a fuzzy-pinyin rule and gives its example, as string resources. */
internal val FuzzyRule.labels get() = when (this) {
    FuzzyRule.Z_ZH -> R.string.fuzzy_z_zh to R.string.fuzzy_z_zh_desc
    FuzzyRule.C_CH -> R.string.fuzzy_c_ch to R.string.fuzzy_c_ch_desc
    FuzzyRule.S_SH -> R.string.fuzzy_s_sh to R.string.fuzzy_s_sh_desc
    FuzzyRule.N_L -> R.string.fuzzy_n_l to R.string.fuzzy_n_l_desc
    FuzzyRule.F_H -> R.string.fuzzy_f_h to R.string.fuzzy_f_h_desc
    FuzzyRule.L_R -> R.string.fuzzy_l_r to R.string.fuzzy_l_r_desc
    FuzzyRule.AN_ANG -> R.string.fuzzy_an_ang to R.string.fuzzy_an_ang_desc
    FuzzyRule.EN_ENG -> R.string.fuzzy_en_eng to R.string.fuzzy_en_eng_desc
    FuzzyRule.IN_ING -> R.string.fuzzy_in_ing to R.string.fuzzy_in_ing_desc
    FuzzyRule.IAN_IANG -> R.string.fuzzy_ian_iang to R.string.fuzzy_ian_iang_desc
    FuzzyRule.UAN_UANG -> R.string.fuzzy_uan_uang to R.string.fuzzy_uan_uang_desc
}

/** The title and the example of each Japanese fuzzy rule's switch. */
internal val JapaneseFuzzyRule.labels get() = when (this) {
    JapaneseFuzzyRule.LONG_VOWEL -> R.string.japanese_fuzzy_long_vowel to R.string.japanese_fuzzy_long_vowel_desc
    JapaneseFuzzyRule.SOKUON -> R.string.japanese_fuzzy_sokuon to R.string.japanese_fuzzy_sokuon_desc
    JapaneseFuzzyRule.MORAIC_N -> R.string.japanese_fuzzy_moraic_n to R.string.japanese_fuzzy_moraic_n_desc
    JapaneseFuzzyRule.VOICED -> R.string.japanese_fuzzy_voiced to R.string.japanese_fuzzy_voiced_desc
    JapaneseFuzzyRule.SEMI_VOICED -> R.string.japanese_fuzzy_semi_voiced to R.string.japanese_fuzzy_semi_voiced_desc
    JapaneseFuzzyRule.YOON -> R.string.japanese_fuzzy_yoon to R.string.japanese_fuzzy_yoon_desc
    JapaneseFuzzyRule.YOTSUGANA -> R.string.japanese_fuzzy_yotsugana to R.string.japanese_fuzzy_yotsugana_desc
    JapaneseFuzzyRule.RA_NA_DA -> R.string.japanese_fuzzy_ra_na_da to R.string.japanese_fuzzy_ra_na_da_desc
    JapaneseFuzzyRule.HI_SHI -> R.string.japanese_fuzzy_hi_shi to R.string.japanese_fuzzy_hi_shi_desc
    JapaneseFuzzyRule.LOANWORD -> R.string.japanese_fuzzy_loanword to R.string.japanese_fuzzy_loanword_desc
    JapaneseFuzzyRule.L_AS_R -> R.string.japanese_fuzzy_l_as_r to R.string.japanese_fuzzy_l_as_r_desc
    JapaneseFuzzyRule.CU -> R.string.japanese_fuzzy_cu to R.string.japanese_fuzzy_cu_desc
}

/** Draws the switch that keeps what was learned encrypted at rest. */
@Composable
internal fun EncryptCard(settings: Settings, store: SettingsStore) {
    val context = LocalContext.current
    Section(null) {
        // The store follows the switch at once; the keyboard also tells it the stored value.
        SwitchRow(R.string.learned_encrypt_title, R.string.learned_encrypt_desc, settings.learnedEncrypted) { on ->
            store.set { it.copy(learnedEncrypted = on) }
            com.yuanzhe.kotomo.ime.MixedLearning.get(context).setEncrypted(on)
            com.yuanzhe.kotomo.ime.NextWords.get(context).setEncrypted(on)
        }
    }
}

/** Draws the button that forgets everything learned, after a confirmation ([LearningData]). */
@Composable
internal fun ClearLearning() {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    // null: not cleared yet; true: everything went; false: some file stayed, offer to try again.
    var cleared by remember { mutableStateOf<Boolean?>(null) }
    Section(null) {
        Inset {
            Heading(
                stringResource(R.string.learning_clear_title),
                stringResource(
                    when (cleared) {
                        true -> R.string.learning_cleared
                        false -> R.string.learning_clear_failed
                        null -> R.string.learning_clear_desc
                    },
                ),
            )
        }
        RowDivider()
        ActionRow(stringResource(if (cleared == false) R.string.learning_clear_retry else R.string.learning_clear), danger = true) { confirm = true }
    }
    if (confirm) {
        GlassAlert(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.learning_clear_confirm_title)) },
            text = { Text(stringResource(R.string.learning_clear_confirm)) },
            confirmButton = {
                PlainButton(onClick = {
                    confirm = false
                    LearningData.clear(context) { ok -> cleared = ok }
                }) { Text(stringResource(R.string.learning_clear)) }
            },
            dismissButton = { PlainButton(onClick = { confirm = false }) { Text(stringResource(R.string.learning_clear_cancel)) } },
        )
    }
}

/** Draws the button that clears the clipboard history's unpinned items. */
@Composable
internal fun ClearClips() {
    val context = LocalContext.current
    PillButton(onClick = { ClipboardHistory.get(context).clearUnpinned() }, tone = ButtonTone.DANGER) { Text(stringResource(R.string.clip_settings_clear)) }
}

/**
 * Draws the apps with settings of their own (PLAN §10.10: no learning, code), set from the
 * keyboard, each with Remove.
 * Notes: apps are named by their label when Android lets Kotomo see it, otherwise by package name.
 */
@Composable
internal fun PinnedApps() {
    val context = LocalContext.current
    val memory = remember { KeyboardMemory.get(context) }
    val apps by memory.flow.collectAsState()
    val own = apps.apps.filterValues { it.incognito || it.code }.toSortedMap().toList()
    Section(stringResource(R.string.opt_apps)) {
        own.forEach { (app, m) ->
            val what = listOfNotNull(
                stringResource(R.string.app_setting_incognito).takeIf { m.incognito },
                stringResource(R.string.app_setting_code).takeIf { m.code },
            ).joinToString(stringResource(R.string.app_setting_separator))
            BaseRow(appLabel(context, app), what) {
                PillButton(onClick = { memory.update { mem -> mem.withApp(app) { it.copy(pinned = null, incognito = false, code = false) } } }) {
                    Text(stringResource(R.string.modes_unpin))
                }
            }
            RowDivider()
        }
        Inset { Note(stringResource(if (own.isEmpty()) R.string.opt_apps_none else R.string.opt_apps_note)) }
    }
}

/** Draws what the keyboard keeps and sends. */
@Composable
internal fun PrivacyNotes() = Notes(R.string.opt_privacy_notes, R.string.privacy_offline, R.string.privacy_local, R.string.privacy_sensitive, R.string.privacy_diagnostics)

/** Draws what the writing assistant does and never does. */
@Composable
internal fun AiNotes() =
    Notes(R.string.opt_ai_notes, R.string.ai_note_how, R.string.ai_note_device, R.string.ai_note_fields, R.string.ai_note_languages, R.string.ai_note_translate)

/** Draws a card of paragraphs under [title]. */
@Composable
private fun Notes(@StringRes title: Int, @StringRes vararg lines: Int) {
    Section(stringResource(title)) { Inset { lines.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) } } }
}

/** Names an app by its label, or by [app] (the package name) when Android does not show it to Kotomo. */
private fun appLabel(context: android.content.Context, app: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString()
}.getOrDefault(app)

/**
 * Draws spike S1's diagnostics: the device, the stored latency and memory summary, the Chinese
 * engine's setup and self-check, with Refresh and Clear.
 * Side effects: Clear deletes the stored measurements.
 * Notes: re-read whenever the screen resumes, since the keyboard records them in another window.
 */
@Composable
internal fun DiagnosticsPage() {
    val context = LocalContext.current
    var summary by remember { mutableStateOf(Probe.load(context)) }
    LifecycleResumeEffect(Unit) {
        summary = Probe.load(context)
        onPauseOrDispose {}
    }
    Section(null) {
        Inset {
            Text(stringResource(R.string.diag_note), style = MaterialTheme.typography.bodySmall)
            val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
            Text(
                stringResource(
                    R.string.diag_device, Build.MODEL, Build.VERSION.RELEASE,
                    stringResource(if (debuggable) R.string.build_debug else R.string.build_release),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Measured(stringResource(R.string.diag_key), summary.keyDraw?.let { stringResource(R.string.diag_series, it.p50, it.p95, it.max, it.count) })
            Measured(stringResource(R.string.diag_candidates), summary.candidateDraw?.let { stringResource(R.string.diag_series, it.p50, it.p95, it.max, it.count) })
            Measured(stringResource(R.string.diag_engine), summary.engineWork?.let { stringResource(R.string.diag_series, it.p50, it.p95, it.max, it.count) })
            Measured(stringResource(R.string.diag_cold), summary.coldStartMs?.let { stringResource(R.string.diag_ms, it.toInt()) })
            Measured(stringResource(R.string.diag_compose), summary.composeFirstFrameMs?.let { stringResource(R.string.diag_ms, it.toInt()) })
            RimeFiles(context).readCheck()?.let { Measured(stringResource(R.string.diag_rime_check), it) }
            val rimeStatus = RimeFiles(context).readStatus()
            Measured(
                stringResource(R.string.diag_rime),
                when (rimeStatus) {
                    RimeFiles.Status.Running -> stringResource(R.string.diag_rime_running)
                    RimeFiles.Status.Prebuilt -> stringResource(R.string.diag_rime_prebuilt, summary.rimeDeployMs?.toInt() ?: 0)
                    is RimeFiles.Status.Failed -> stringResource(R.string.diag_rime_failed, rimeStatus.reason)
                    is RimeFiles.Status.Partial -> stringResource(R.string.diag_rime_partial, summary.rimeDeployMs?.toInt() ?: 0, rimeStatus.tasks)
                    else -> summary.rimeDeployMs?.let { stringResource(R.string.diag_ms_mb, it.toInt(), (summary.rimeDeployPeakKb ?: 0) / 1024.0) }
                },
            )
            Measured(stringResource(R.string.diag_memory), summary.pssKb?.let { stringResource(R.string.diag_mb, it / 1024.0) })
            Row(horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_group_gap))) {
                PillButton(onClick = { summary = Probe.load(context) }) { Text(stringResource(R.string.diag_refresh)) }
                PillButton(onClick = {
                    Probe.clear(context)
                    summary = Probe.load(context)
                }) { Text(stringResource(R.string.diag_clear)) }
            }
        }
    }
}

/** Draws one diagnostics measurement; a long value (an error report) goes under its label. */
@Composable
private fun Measured(label: String, value: String?) {
    val shown = value ?: stringResource(R.string.diag_none)
    if (shown.length > LONG_VALUE) {
        Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_chip_gap))) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(shown, style = MaterialTheme.typography.bodySmall)
        }
    } else {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            // The value never takes more than half the row, so the label keeps its width.
            Text(shown, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

/** A diagnostics value longer than this goes under its label. */
private const val LONG_VALUE = 20

/** The interface languages of `locales_config.xml` (B8): language tag and the language's own name. */
private val LANGUAGES = listOf("en" to R.string.language_en, "zh-CN" to R.string.language_zh_cn, "zh-TW" to R.string.language_zh_tw, "ja" to R.string.language_ja)

/**
 * Draws the Interface language page (B8, device feedback 2026-11-13): Follow the system, then
 * each language Kotomo has, through Android's per-app language ([android.app.LocaleManager]).
 * Side effects: choosing one sets the app's language; Android recreates this screen in it, and
 * the keyboard takes it the next time it opens. Android keeps the choice, outside Kotomo's
 * settings file.
 * Notes: per-app languages exist from Android 13; before that the page says Kotomo follows the
 * system.
 */
@Composable
internal fun LanguagePage() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Section(null) { Inset { Note(stringResource(R.string.language_old_android)) } }
        return
    }
    val manager = LocalContext.current.getSystemService(android.app.LocaleManager::class.java)
    val current = manager.applicationLocales.get(0)?.toLanguageTag()
    fun choose(tag: String?) {
        manager.applicationLocales = if (tag == null) android.os.LocaleList.getEmptyLocaleList() else android.os.LocaleList.forLanguageTags(tag)
    }
    Section(null) {
        RadioRow(R.string.language_system, R.string.language_system_desc, current == null) { choose(null) }
        LANGUAGES.forEach { (tag, name) ->
            RowDivider()
            RadioRow(name, null, current == tag) { choose(tag) }
        }
    }
    CardNote(stringResource(R.string.language_note))
}

/**
 * Draws the Learned readings page (PLAN §9.8, §9.9): what Mixed mode learned from the person's
 * choices, most recent first, each with what was typed and what it became, and the ways to rank
 * it lower, hide it, keep it first or delete it.
 * Notes: reads and changes [com.yuanzhe.kotomo.ime.MixedLearning]; the keyboard follows at once.
 * The list shows the [LEARNED_SHOWN] most recent readings.
 */
@Composable
internal fun LearnedPage() {
    val store = com.yuanzhe.kotomo.ime.MixedLearning.get(LocalContext.current)
    val learned by store.flow.collectAsState()
    // Deletions that did not reach the disk: their rows stay, marked, with a retry (review3 B3).
    var unsaved by remember { mutableStateOf(emptyMap<Pair<String, String>, com.yuanzhe.kotomo.ime.LearnedReading>()) }
    val readings = learnedRows(learned.readings.values, unsaved.values)
    val context = LocalContext.current
    var result by remember { mutableStateOf<String?>(null) }
    val exported = stringResource(R.string.learned_exported)
    val failed = stringResource(R.string.learned_file_failed)
    val notLearned = stringResource(R.string.learned_import_unknown)
    // The person picks where the export goes and which file is imported (Storage Access Framework).
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        result = runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(store.export().toByteArray()) } }
            .fold({ exported }, { failed })
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            // One byte more than the limit is enough to tell a file that is too large.
            context.contentResolver.openInputStream(uri)!!.use { input ->
                val bytes = ByteArray(LEARNED_IMPORT_MAX + 1)
                var size = 0
                while (size < bytes.size) size += input.read(bytes, size, bytes.size - size).takeIf { it > 0 } ?: break
                bytes.copyOf(size)
            }
        }.getOrNull()
        val count = text?.takeIf { it.size <= LEARNED_IMPORT_MAX }?.let { store.import(String(it)) }
        result = when {
            text == null -> failed
            count == null -> notLearned
            else -> context.resources.getQuantityString(R.plurals.learned_imported, count, count)
        }
    }
    Section(null) {
        Inset {
            Note(stringResource(if (readings.isEmpty()) R.string.learned_empty else R.string.learned_desc))
            androidx.compose.foundation.layout.FlowRow {
                PlainButton(onClick = { save.launch(LEARNED_EXPORT_NAME) }) { Text(stringResource(R.string.learned_export)) }
                PlainButton(onClick = { pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                    Text(stringResource(R.string.learned_import))
                }
            }
            Note(result ?: stringResource(R.string.learned_export_note))
        }
        readings.take(LEARNED_SHOWN).forEach { reading ->
            val key = reading.input to reading.text
            val failedDelete = key in unsaved
            RowDivider()
            Inset(bottom = 4.dp) {
                Heading(
                    "${reading.input} → ${reading.text}",
                    if (failedDelete) stringResource(R.string.learned_delete_failed) else when (reading.rank) {
                        com.yuanzhe.kotomo.ime.LearnedRank.NORMAL -> pluralStringResource(R.plurals.learned_uses, reading.count, reading.count)
                        com.yuanzhe.kotomo.ime.LearnedRank.DEMOTED -> stringResource(R.string.learned_demoted)
                        com.yuanzhe.kotomo.ime.LearnedRank.BLOCKED -> stringResource(R.string.learned_blocked)
                        com.yuanzhe.kotomo.ime.LearnedRank.PINNED -> stringResource(R.string.learned_pinned)
                    },
                )
                androidx.compose.foundation.layout.FlowRow {
                    val normal = reading.rank == com.yuanzhe.kotomo.ime.LearnedRank.NORMAL && !failedDelete
                    if (!failedDelete) listOf(
                        com.yuanzhe.kotomo.ime.LearnedRank.PINNED to R.string.learned_pin,
                        com.yuanzhe.kotomo.ime.LearnedRank.DEMOTED to R.string.learned_demote,
                        com.yuanzhe.kotomo.ime.LearnedRank.BLOCKED to R.string.learned_block,
                    ).forEach { (rank, label) ->
                        if (normal) PlainButton(onClick = { store.update { it.ranked(reading, rank) } }) { Text(stringResource(label)) }
                    }
                    if (!normal && !failedDelete) {
                        PlainButton(onClick = { store.update { it.ranked(reading, com.yuanzhe.kotomo.ime.LearnedRank.NORMAL) } }) {
                            Text(stringResource(R.string.learned_reset))
                        }
                    }
                    // The row goes from memory at once; if a store did not write its deletion, it
                    // comes back marked until a retry succeeds.
                    PlainButton(onClick = {
                        com.yuanzhe.kotomo.ime.LearningData.forgetWord(context, reading.text, key) { ok ->
                            unsaved = if (ok) unsaved - key else unsaved + (key to reading)
                        }
                    }) { Text(stringResource(if (failedDelete) R.string.learning_clear_retry else R.string.learned_delete)) }
                }
            }
        }
    }
}

/**
 * Lists the Learned readings page's rows: the [stored] readings, most recent first, then the
 * readings whose deletion failed ([unsaved]) and that memory no longer holds, so the person can
 * retry them where they were.
 */
internal fun learnedRows(
    stored: Collection<com.yuanzhe.kotomo.ime.LearnedReading>,
    unsaved: Collection<com.yuanzhe.kotomo.ime.LearnedReading>,
): List<com.yuanzhe.kotomo.ime.LearnedReading> {
    val keys = stored.mapTo(HashSet()) { it.input to it.text }
    return (stored + unsaved.filter { (it.input to it.text) !in keys }).sortedByDescending { it.usedUtcMs }
}

/** The name offered for an export, and the largest file an import reads (bytes). */
private const val LEARNED_EXPORT_NAME = "kotomo-learned.json"
private const val LEARNED_IMPORT_MAX = 4 * 1024 * 1024

/** How many learned readings the page lists. */
private const val LEARNED_SHOWN = 200

/** 只显示样本计数和启用状态，不向界面暴露任何训练特征。 */
@Composable
internal fun PersonalTrainingStatus() {
    val training = com.yuanzhe.kotomo.ime.PersonalTraining
    val state by training.status.collectAsState()
    val context = LocalContext.current
    Inset {
        val label = when {
            state.failed -> R.string.personal_failed
            state.trained -> R.string.personal_active
            else -> R.string.personal_pending
        }
        Text(stringResource(label, state.samples), style = MaterialTheme.typography.bodyMedium)
        if (state.rollback) PlainButton(onClick = { training.rollback(context) }) {
            Text(stringResource(R.string.personal_rollback))
        }
    }
}
