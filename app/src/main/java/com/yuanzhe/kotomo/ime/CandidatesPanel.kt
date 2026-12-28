/**
 * [INPUT]: 依赖候选列表的 Compose 状态、PanelParts 的版式和 PanelGlass 的格子。
 * [OUTPUT]: CandidatesPanel 铺开全部候选和右侧功能键。WordRows 把一组词按宽度排成行，packRows 是它的排法。
 * [POS]: 候选栏的展开箭头打开它，由输入法服务挂载。SegmentPanel 的整句候选复用 WordRows。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.text.TextPaint
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import kotlinx.coroutines.launch

/** 展开页底部可选的入口。为空的不显示。 */
class CandidateActions(val segments: (() -> Unit)? = null, val forms: (() -> Unit)? = null, val kana: (() -> Unit)? = null)

/**
 * Shows every candidate in the keyboard's place (the candidate bar's expand arrow).
 *
 * Inputs: [candidates] follows the bar; [onPick] commits candidate n; [onLongPick] shows
 * candidate n's details; [onBack] returns to the keys; [tags] supplies optional Mixed-mode
 * language badges (`中` / `EN` / `日`); [actions] offers the composition's pieces, forms and kana;
 * [syllables] lists the pinyin spellings to fix next ([onSyllable]), [syllableActive] the one whose
 * words are shown, and [syllableUndo] whether [onUndoSyllable] can take one back; [onBackspace] and
 * [onEnter] act as the keys do.
 * Notes: closes itself when nothing is left to choose.
 */
@Composable
fun CandidatesPanel(
    candidates: State<List<String>>,
    onPick: (Int) -> Unit,
    onBack: () -> Unit,
    onLongPick: (Int) -> Unit = {},
    tags: State<List<String>>? = null,
    actions: State<CandidateActions>? = null,
    syllables: State<List<String>>? = null,
    onSyllable: (String) -> Unit = {},
    syllableUndo: State<Boolean>? = null,
    onUndoSyllable: () -> Unit = {},
    syllableActive: State<String?>? = null,
    onBackspace: () -> Unit = {},
    onEnter: () -> Unit = {},
) {
    val words = candidates.value
    LaunchedEffect(words.isEmpty()) { if (words.isEmpty()) onBack() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(words) { list.scrollToItem(0) }
    fun page(by: Int) = scope.launch { list.animateScrollBy(by * list.layoutInfo.viewportSize.height * .9f) }
    val edge = dimensionResource(R.dimen.panel_side)
    Column(Modifier.fillMaxSize().panelGlass().padding(start = edge, end = edge, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val spellings = syllables?.value.orEmpty()
            val undo = syllableUndo?.value == true
            if (spellings.isNotEmpty() || undo) Column(
                // The pinyin column: fix where the next syllable ends.
                Modifier.width(62.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(panelGap),
            ) {
                val count = spellings.size + if (undo) 1 else 0
                val cell = Modifier.fillMaxWidth().height(40.dp)
                spellings.forEachIndexed { i, s -> GlassButton(s, cell, Joins.grid(i, count, 1), if (s == syllableActive?.value) Face.CHOSEN else Face.PLAIN) { onSyllable(s) } }
                if (undo) GlassButton(stringResource(R.string.tool_undo), cell, Joins.grid(count - 1, count, 1), icon = R.drawable.ic_tool_undo, onClick = onUndoSyllable)
            }
            WordRows(words, tags?.value.orEmpty(), list, Modifier.weight(1f).fillMaxHeight(), onLongPick, onPick)
            Column(Modifier.width(54.dp).fillMaxHeight().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val key = Modifier.weight(1f).fillMaxWidth()
                GlassButton(stringResource(R.string.key_backspace), key, icon = R.drawable.ic_key_backspace, onClick = onBackspace)
                GlassButton(stringResource(R.string.candidates_page_up), key, icon = R.drawable.ic_set_chevron, turn = -90f, enabled = list.canScrollBackward) { page(-1) }
                GlassButton(stringResource(R.string.candidates_page_down), key, icon = R.drawable.ic_set_chevron, turn = 90f, enabled = list.canScrollForward) { page(1) }
                GlassButton(stringResource(R.string.key_enter), key, icon = R.drawable.ic_key_enter, onClick = onEnter)
            }
        }
        Row(Modifier.fillMaxWidth().height(42.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            GlassButton(stringResource(R.string.candidates_collapse), cell, size = 14.sp, onClick = onBack)
            actions?.value?.segments?.let { GlassButton(stringResource(R.string.candidates_segments), cell, size = 14.sp, onClick = it) }
            actions?.value?.forms?.let { GlassButton(stringResource(R.string.candidate_forms), cell, size = 14.sp, onClick = it) }
            actions?.value?.kana?.let { GlassButton(stringResource(R.string.segment_group_kana_raw), cell, size = 14.sp, onClick = it) }
        }
    }
}

/** 把 [words] 从左到右排成行，每个词是一颗单独的键。[tags] 是语言角标。只摆放看得见的行。 */
@Composable
internal fun WordRows(words: List<String>, tags: List<String>, list: LazyListState, modifier: Modifier, onLong: (Int) -> Unit, onPick: (Int) -> Unit) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val gap = 8.dp
        val room = with(density) { maxWidth.toPx() }
        val widths = remember(words, tags, room, density) { widthsOf(words, tags, room, density) }
        val rows = remember(widths) { packRows(widths, room, with(density) { gap.toPx() }) }
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            items(rows.size) { r ->
                val row = rows[r]
                // 占了大半行就拉满，右边对齐。最后的零头保持原宽。
                val full = row.sumOf { widths[it].toDouble() } > room * .7f && r < rows.lastIndex
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (i in row) {
                        val wide = if (full) Modifier.weight(widths[i]) else Modifier.width(with(density) { widths[i].toDp() })
                        Word(words[i], tags.getOrNull(i).orEmpty(), i == 0, widths[i] >= room, wide, { onLong(i) }) { onPick(i) }
                    }
                }
            }
        }
    }
}

/** 一个候选词。[tight] 表示一行放不下，缩小字号。 */
@Composable
private fun Word(text: String, tag: String, first: Boolean, tight: Boolean, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val ink = Color(plates().ink)
    Box(modifier.height(44.dp).glassCell(round = 22.dp, onLong = onLong, onClick = onClick).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val weight = if (first) FontWeight.SemiBold else FontWeight.Normal
            if (tight) Text(text, Modifier.weight(1f, fill = false).alignByBaseline(), color = ink, fontWeight = weight, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = WORD_SP.sp))
            else Text(text, Modifier.alignByBaseline(), fontSize = WORD_SP.sp, color = ink, fontWeight = weight, maxLines = 1, softWrap = false)
            if (tag.isNotEmpty()) Text(tag, Modifier.alignByBaseline(), fontSize = TAG_SP.sp, color = kbColor(R.color.kb_ink_secondary), maxLines = 1)
        }
    }
}

/** 每个词连同角标和留白的宽度，像素。最宽不超过一行。 */
private fun widthsOf(words: List<String>, tags: List<String>, room: Float, density: androidx.compose.ui.unit.Density): FloatArray = with(density) {
    val word = TextPaint().apply { textSize = WORD_SP.sp.toPx() }
    val tag = TextPaint().apply { textSize = TAG_SP.sp.toPx() }
    FloatArray(words.size) { i ->
        val extra = tags.getOrNull(i).orEmpty().let { if (it.isEmpty()) 0f else tag.measureText(it) + 3.dp.toPx() }
        (word.measureText(words[i]) + extra + 24.dp.toPx()).coerceIn(minOf(44.dp.toPx(), room), room)
    }
}

/** 从左到右装，装不下就换行。返回每行包含的下标。 */
internal fun packRows(widths: FloatArray, room: Float, gap: Float): List<IntRange> {
    val rows = ArrayList<IntRange>()
    var from = 0
    var used = 0f
    for (i in widths.indices) {
        val next = if (i == from) widths[i] else used + gap + widths[i]
        if (i > from && next > room) {
            rows += from until i
            from = i
            used = widths[i]
        } else used = next
    }
    if (from < widths.size) rows += from..widths.lastIndex
    return rows
}

/** 候选词和角标的字号，单位 sp。 */
private const val WORD_SP = 19
private const val TAG_SP = 10
