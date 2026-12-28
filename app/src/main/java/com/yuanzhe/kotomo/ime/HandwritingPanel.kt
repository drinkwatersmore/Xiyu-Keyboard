/**
 * [INPUT]: 依赖 InkRecognizer 的识别结果、PanelParts 的版式和 GlassChips。
 * [OUTPUT]: HandwritingPanel 绘制书写区和操作键，把候选词交给候选栏，回传文字、空格、换行和删除。
 * [POS]: 由输入法服务挂载。候选词显示在键盘顶部的候选栏，书写区因此更高。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
/** Whether the handwriting panel can recognize yet. */
private enum class InkState { CHECKING, NEEDS_DOWNLOAD, DOWNLOADING, READY, DOWNLOAD_FAILED, FAILED }

/**
 * Shows the handwriting panel in the keyboard's place (PLAN §12): the writing area, Delete, Undo,
 * Clear and Enter beside it, and Back, the languages and Space below. The candidates for what is
 * written go to the candidate bar.
 *
 * Inputs: [start] the language it opens in, [chinese] the Chinese model for the person's script;
 * [before] reads the text before the cursor; [onText] commits a candidate; [onSpace] and
 * [onBackspace] act as the keys do when nothing is written; [onBack] returns to the keys;
 * [onDownloaded] follows a finished model download; [onEnter] acts as Enter when nothing is written;
 * [onCandidates] takes the words for the ink and what a tap on one does (none: the bar is free).
 * Notes: main thread. Writing is recognized shortly after each stroke, on ML Kit's threads; a
 * missing model is downloaded only after the person taps Download under the notice naming Google.
 * The strokes are kept only while the panel is open and nothing written is learned.
 */
@Composable
fun HandwritingPanel(
    start: InkLang, chinese: InkLang, before: () -> String,
    onText: (String) -> Unit, onSpace: () -> Unit, onBackspace: () -> Unit, onBack: () -> Unit,
    onDownloaded: () -> Unit = {}, onEnter: () -> Unit = {}, onCandidates: (words: List<String>, pick: (Int) -> Unit) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val recognizer = remember { InkRecognizer() }
    DisposableEffect(recognizer) { onDispose { recognizer.close() } }
    var lang by remember { mutableStateOf(start) }
    var state by remember { mutableStateOf(InkState.CHECKING) }
    val strokes = remember { mutableStateListOf<List<InkPoint>>() }
    var current by remember { mutableStateOf<List<InkPoint>>(emptyList()) }
    var candidates by remember { mutableStateOf<List<String>>(emptyList()) }
    var area by remember { mutableStateOf(0f to 0f) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun clear() {
        job?.cancel()
        strokes.clear()
        candidates = emptyList()
    }

    fun recognize() {
        job?.cancel()
        if (strokes.isEmpty() || state != InkState.READY) {
            candidates = emptyList()
            return
        }
        val written = strokes.toList()
        job = scope.launch {
            delay(RECOGNIZE_DELAY_MS)
            candidates = try {
                recognizer.recognize(lang, written, area.first, area.second, before())
            } catch (_: InkException) {
                emptyList()
            }
        }
    }

    fun commit(text: String) {
        clear()
        onText(text)
    }

    fun check(download: Boolean) {
        job?.cancel()
        job = scope.launch {
            state = InkState.CHECKING
            state = try {
                if (recognizer.downloaded(lang)) {
                    InkState.READY
                } else if (download) {
                    state = InkState.DOWNLOADING
                    recognizer.download(lang)
                    onDownloaded()
                    InkState.READY
                } else {
                    InkState.NEEDS_DOWNLOAD
                }
            } catch (e: InkException) {
                if (e.download) InkState.DOWNLOAD_FAILED else InkState.FAILED
            }
            recognize()
        }
    }
    LaunchedEffect(lang) { check(download = false) }

    // 候选词由候选栏显示。面板离开时收回，候选栏恢复原样。
    LaunchedEffect(candidates) { onCandidates(candidates) { i -> candidates.getOrNull(i)?.let(::commit) } }
    DisposableEffect(Unit) { onDispose { onCandidates(emptyList()) {} } }

    /** 去掉最后一笔。没有笔迹时返回假。 */
    fun undo(): Boolean {
        if (strokes.isEmpty()) return false
        strokes.removeAt(strokes.lastIndex)
        recognize()
        return true
    }

    /** 写了字时提交最可能的候选，否则执行 [otherwise]。 */
    fun best(otherwise: () -> Unit) {
        if (strokes.isNotEmpty()) candidates.firstOrNull()?.let(::commit) else otherwise()
    }

    val plates = plates()
    val gap = panelGap
    val edge = dimensionResource(R.dimen.panel_side)
    Column(Modifier.fillMaxSize().panelGlass().padding(start = edge, end = edge, top = 4.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().glassCell(round = if (plates.tidal) 36.dp else 24.dp), contentAlignment = Alignment.Center) {
                if (state != InkState.READY) Setup(state) { check(download = it) }
                else {
                    if (strokes.isEmpty() && current.isEmpty()) PanelNote(stringResource(R.string.hw_hint), size = 15.sp)
                    val ink = Color(plates.ink)
                    val areaName = stringResource(R.string.hw_area)
                    Canvas(
                        Modifier.fillMaxSize()
                            .onSizeChanged { area = it.width.toFloat() to it.height.toFloat() }
                            .semantics { contentDescription = areaName }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    job?.cancel()
                                    down.consume()
                                    val points = mutableListOf(InkPoint(down.position.x, down.position.y, down.uptimeMillis))
                                    current = points.toList()
                                    while (true) {
                                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        points += InkPoint(change.position.x, change.position.y, change.uptimeMillis)
                                        current = points.toList()
                                        change.consume()
                                    }
                                    strokes += points.toList()
                                    current = emptyList()
                                    recognize()
                                }
                            },
                    ) {
                        if (!plates.tidal) guides(ink.copy(alpha = .16f))
                        strokes.forEach { stroke(it, ink) }
                        stroke(current, ink)
                    }
                }
            }
            Column(Modifier.width(54.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                val cell = Modifier.weight(1f).fillMaxWidth()
                GlassButton(stringResource(R.string.key_backspace), cell, Joins(down = true), icon = R.drawable.ic_key_backspace, round = 27.dp) { if (!undo()) onBackspace() }
                GlassButton(stringResource(R.string.tool_undo), cell, Joins(up = true, down = true), icon = R.drawable.ic_tool_undo, round = 27.dp) { undo() }
                GlassButton(stringResource(R.string.hw_clear), cell, Joins(up = true, down = true), icon = R.drawable.ic_set_close, round = 27.dp) { clear() }
                GlassButton(stringResource(R.string.key_enter), cell, Joins(up = true), icon = R.drawable.ic_key_enter, round = 27.dp) { best(onEnter) }
            }
        }
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            GlassButton(stringResource(R.string.translate_back), Modifier.width(52.dp).fillMaxHeight(), shown = "ABC", round = 20.dp, onClick = onBack)
            val langs = listOf(chinese to R.string.translate_lang_chinese, InkLang.JAPANESE to R.string.ai_lang_japanese)
            TextChips(langs.map { stringResource(it.second) }, langs.indexOfFirst { it.first == lang }, { if (langs[it].first != lang) { clear(); lang = langs[it].first } }, Modifier.width(150.dp), 40.dp)
            // Space takes the best candidate when something is written, as on the keys.
            GlassButton(stringResource(R.string.hw_space), Modifier.weight(1f).fillMaxHeight(), round = 20.dp) { best(onSpace) }
        }
    }
}

/** 模型还不能用时的说明。[onCheck] 重新检查，传真时先下载。 */
@Composable
private fun Setup(state: InkState, onCheck: (download: Boolean) -> Unit) {
    val note = when (state) {
        InkState.NEEDS_DOWNLOAD -> R.string.hw_download_notice
        InkState.DOWNLOADING -> R.string.hw_downloading
        InkState.DOWNLOAD_FAILED -> R.string.hw_fail_download
        InkState.FAILED -> R.string.hw_fail
        InkState.CHECKING, InkState.READY -> null
    }
    Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        note?.let { PanelNote(stringResource(it), size = 13.sp) }
        if (state == InkState.CHECKING || state == InkState.DOWNLOADING) GlassProgress(null)
        else GlassButton(stringResource(if (state == InkState.NEEDS_DOWNLOAD) R.string.ai_download else R.string.ai_retry), Modifier.width(160.dp).height(42.dp), face = Face.MAIN) { onCheck(state != InkState.FAILED) }
    }
}

/** 经典书写区的田字虚线。 */
private fun DrawScope.guides(color: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))
    val inset = 8.dp.toPx()
    drawLine(color, Offset(inset, size.height / 2), Offset(size.width - inset, size.height / 2), 1.dp.toPx(), pathEffect = dash)
    drawLine(color, Offset(size.width / 2, inset), Offset(size.width / 2, size.height - inset), 1.dp.toPx(), pathEffect = dash)
}

/** 一笔。只有一个点时画成圆点。 */
private fun DrawScope.stroke(points: List<InkPoint>, ink: Color) {
    val first = points.firstOrNull() ?: return
    val thick = STROKE_DP.dp.toPx()
    if (points.size == 1) return drawCircle(ink, thick / 2, Offset(first.x, first.y))
    val path = Path().apply {
        moveTo(first.x, first.y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(path, ink, style = Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** How long after a stroke the writing is recognized, so a quick next stroke is waited for. */
private const val RECOGNIZE_DELAY_MS = 250L
/** The ink's width. */
private const val STROKE_DP = 6f
