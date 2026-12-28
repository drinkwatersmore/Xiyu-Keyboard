/**
 * [INPUT]: 依赖 ai 包的 Writer、PanelParts 的版式和 GlassChips。
 * [OUTPUT]: WritingPanel 绘制动作、语言和边写边出的结果，回传替换与复制。
 * [POS]: 由输入法服务挂载。结果板的按钮在经典里是一行格子，在潮汐里挂在板下。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ai.AiAction
import com.yuanzhe.kotomo.ai.AiException
import com.yuanzhe.kotomo.ai.AiFailure
import com.yuanzhe.kotomo.ai.AiLanguage
import com.yuanzhe.kotomo.ai.AiRequest
import com.yuanzhe.kotomo.ai.AiStatus
import com.yuanzhe.kotomo.ai.LocalWriter
import com.yuanzhe.kotomo.ai.RemoteWriter
import com.yuanzhe.kotomo.ai.Writer
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
/** What the writing panel shows under its actions. */
private sealed interface WritingState {
    data object Idle : WritingState
    data object NeedsDownload : WritingState
    data class Downloading(val fraction: Float?) : WritingState
    data class Working(val loading: Boolean) : WritingState
    data class Streaming(val text: String) : WritingState
    data class Done(val text: String?) : WritingState
    data class Failed(val failure: AiFailure) : WritingState
}

/**
 * Shows the writing assistant in the keys' place (as Gboard's writing tools and Samsung's Writing
 * assist do, without leaving the app): what it works on, the actions, and the answer as it is
 * written, with Replace, Copy and Again.
 *
 * Inputs: [request] the field's text (its selection, or all of it) and its language;
 * [onReplace] puts the answer in its place; [onCopy] copies it; [onClose] returns to the keys.
 * Notes: main thread. Nothing runs until an action is tapped. The online model the person
 * connected comes first, else the phone's own model (downloaded only when the person taps
 * Download); the phone's model is freed when the panel closes.
 */
@Composable
fun WritingPanel(
    request: AiRequest,
    onReplace: (String) -> Unit,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var language by remember { mutableStateOf(request.language) }
    var action by remember { mutableStateOf<AiAction?>(null) }
    var state by remember { mutableStateOf<WritingState>(WritingState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    val local = remember(language) { LocalWriter(context.applicationContext, language) }
    val remote = remember(language) { RemoteWriter(context.applicationContext, language) }
    var writer by remember { mutableStateOf<Writer>(local) }
    DisposableEffect(Unit) { onDispose { job?.cancel(); LocalWriter.release() } }

    fun start(a: AiAction, download: Boolean = false) {
        job?.cancel()
        action = a
        job = scope.launch {
            state = try {
                state = WritingState.Working(loading = false)
                val w = if (remote.status(a) == AiStatus.AVAILABLE) remote else local
                writer = w
                var status = w.status(a)
                if (status == AiStatus.DOWNLOADABLE && !download) {
                    WritingState.NeedsDownload
                } else {
                    if (status == AiStatus.DOWNLOADABLE || status == AiStatus.DOWNLOADING) {
                        state = WritingState.Downloading(null)
                        w.download(a) { done, total ->
                            scope.launch { state = WritingState.Downloading(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null) }
                        }
                        status = w.status(a)
                    }
                    if (status != AiStatus.AVAILABLE) {
                        WritingState.Failed(AiFailure.UNAVAILABLE)
                    } else {
                        state = WritingState.Working(loading = w === local && !LocalWriter.isLoaded)
                        val results = w.run(a, request.text, seed = (System.nanoTime() and 0x7fffffff).toInt()) { text ->
                            scope.launch { if (state is WritingState.Working || state is WritingState.Streaming) state = WritingState.Streaming(text) }
                        }
                        WritingState.Done(results.firstOrNull { it != request.text })
                    }
                }
            } catch (e: AiException) {
                WritingState.Failed(e.failure)
            }
        }
    }

    /** 停下正在写的，回到选动作之前。 */
    fun stop() {
        job?.cancel()
        action = null
        state = WritingState.Idle
    }

    val edge = dimensionResource(R.dimen.panel_side)
    Column(Modifier.fillMaxSize().panelGlass()) {
        PanelHead(stringResource(R.string.translate_back), onClose) {
            PanelTitle(stringResource(R.string.ai_title))
            TextChips(LANGUAGES.map { it.second }, LANGUAGES.indexOfFirst { it.first == language }, { stop(); language = LANGUAGES[it].first }, Modifier.width(140.dp))
        }
        Column(Modifier.weight(1f).padding(start = edge, end = edge, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            val tall = if (plates().tidal) 40.dp else 45.dp
            GlassGrid(ACTIONS.size, 3) { i, joins ->
                val (value, label) = ACTIONS[i]
                GlassButton(stringResource(label), Modifier.weight(1f).height(tall), joins, if (action == value) Face.CHOSEN else Face.PLAIN, toggle = true) { start(value) }
            }
            GlassSheet(sheetActions(state, action, ::stop, { action?.let { a -> start(a, it) } }, onCopy, onReplace), Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Answer(request.text, state)
                }
            }
        }
    }
}

/** 结果板下沿的动作。[onRun] 重新执行，传真时先下载模型。 */
@Composable
private fun sheetActions(state: WritingState, action: AiAction?, onStop: () -> Unit, onRun: (download: Boolean) -> Unit, onCopy: (String) -> Unit, onReplace: (String) -> Unit): List<SheetAction> {
    val answer = (state as? WritingState.Done)?.text
    return when (state) {
        WritingState.Idle -> emptyList()
        WritingState.NeedsDownload -> listOf(SheetAction(stringResource(R.string.ai_download), main = true) { onRun(true) })
        is WritingState.Working, is WritingState.Streaming, is WritingState.Downloading -> listOf(SheetAction(stringResource(R.string.voice_stop), onClick = onStop))
        is WritingState.Failed -> listOf(SheetAction(stringResource(R.string.ai_retry), main = true, enabled = action != null) { onRun(false) })
        is WritingState.Done -> listOf(
            SheetAction(stringResource(R.string.ai_regenerate), enabled = action != null) { onRun(false) },
            SheetAction(stringResource(R.string.ai_copy), enabled = answer != null) { answer?.let(onCopy) },
            SheetAction(stringResource(R.string.ai_replace), main = true, enabled = answer != null) { answer?.let(onReplace) },
        )
    }
}

/** 板里的文字：先是原文，写的时候末尾渐隐并跟着一个光标，写完是建议。 */
@Composable
private fun Answer(original: String, state: WritingState) {
    val plates = plates()
    val ink = Color(plates.ink)
    @Composable
    fun Body(text: String) = Text(text, fontSize = 16.sp, lineHeight = 24.sp, color = ink)
    @Composable
    fun Note(id: Int) = PanelNote(stringResource(id), size = 12.sp)
    when (state) {
        WritingState.Idle -> { Note(R.string.ai_original); Body(original); Note(R.string.ai_pick) }
        is WritingState.Working -> { Note(if (state.loading) R.string.ai_local_loading else R.string.ai_working); Body(original); GlassProgress(null) }
        is WritingState.Downloading -> { Note(R.string.ai_downloading); GlassProgress(state.fraction) }
        WritingState.NeedsDownload -> { Note(R.string.ai_original); Body(original); Note(R.string.writing_needs_model) }
        is WritingState.Streaming -> {
            Note(R.string.ai_writing)
            val settled = (state.text.length - FADING).coerceAtLeast(0)
            Text(buildAnnotatedString {
                append(state.text.substring(0, settled))
                for (i in settled until state.text.length) withStyle(SpanStyle(color = ink.copy(alpha = 1f - .75f * (i - settled + 1) / FADING))) { append(state.text[i]) }
                withStyle(SpanStyle(color = Color(plates.accent))) { append(if (plates.tidal) "●" else "▎") }
            }, fontSize = 16.sp, lineHeight = 24.sp, color = ink)
        }
        is WritingState.Done -> {
            Note(R.string.ai_suggestions)
            if (state.text == null) PanelNote(stringResource(R.string.ai_no_change)) else Body(state.text)
        }
        is WritingState.Failed -> { Note(R.string.ai_original); Body(original); PanelNote(stringResource(state.failure.message), size = 13.sp) }
    }
}

/** 正在写时末尾渐隐的字数。 */
private const val FADING = 6

/** 可选的结果语言和它们的短名。 */
private val LANGUAGES = listOf(AiLanguage.CHINESE to "中", AiLanguage.ENGLISH to "EN", AiLanguage.JAPANESE to "日")
/** The actions the panel offers, in order, with their labels. */
private val ACTIONS = listOf(
    AiAction.PROOFREAD to R.string.ai_action_proofread,
    AiAction.REPHRASE to R.string.ai_action_rephrase,
    AiAction.PROFESSIONAL to R.string.ai_action_professional,
    AiAction.FRIENDLY to R.string.ai_action_friendly,
    AiAction.ELABORATE to R.string.ai_action_elaborate,
    AiAction.SHORTEN to R.string.ai_action_shorten,
)

/** The message the person sees for each failure. */
private val AiFailure.message: Int
    get() = when (this) {
        AiFailure.UNAVAILABLE -> R.string.writing_unavailable
        AiFailure.BACKGROUND -> R.string.ai_fail_background
        AiFailure.BUSY -> R.string.ai_fail_busy
        AiFailure.QUOTA -> R.string.ai_fail_quota
        AiFailure.TOO_LONG -> R.string.ai_fail_too_long
        AiFailure.FILTERED -> R.string.ai_fail_filtered
        AiFailure.CANCELLED, AiFailure.FAILED -> R.string.ai_fail_failed
    }
