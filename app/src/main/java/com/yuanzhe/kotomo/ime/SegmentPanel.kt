/**
 * [INPUT]: 依赖服务整理好的 SegmentView、WordRows、PanelParts 的版式和 PanelGlass 的格子。
 * [OUTPUT]: SegmentPanel 绘制各片段、整句候选、分组卡片和假名原文，回传用户选择。SegmentView 等类型描述它显示什么。“提交到这里”写明提交到第几段。
 * [POS]: 由输入法服务挂载。日语模式的展开箭头直接打开它，混合模式从候选页的“逐段修改”进入。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
/** Identifies how a segment or word on [SegmentPanel] was typed. */
enum class SegmentSource { PINYIN, ROMAJI, KANA, ENGLISH }

/** One chip displayed on [SegmentPanel]. */
data class SegmentChipItem(
    val text: String,
    val source: SegmentSource,
    val locked: Boolean = false,
)

/** One rich candidate card shown in the focused section of [SegmentPanel]. */
data class SegmentCandidateCard(
    val text: String,
    val subtitle: String,
    val selected: Boolean = false,
)

/** One kana or original-letters pill shown under "Kana & original" in [SegmentPanel]. */
data class SegmentKanaOption(
    val text: String,
    val reading: String,
    val asTyped: Boolean = false,
)

/**
 * Describes what the segment panel shows: each segment's chip ([SegmentChipItem]), the segment
 * being edited (null for the whole sentence), the whole-sentence candidates or grouped segment
 * cards + kana/original options, and whether its two bottom actions are available: Shorter and
 * Longer for a Japanese conversion; in Mixed mode [shorterLabel] and [longerLabel] name Commit up
 * to here and Restore input instead (PLAN §5.6).
 */
data class SegmentView(
    val chips: List<SegmentChipItem>,
    val focus: Int?,
    val showWholeChip: Boolean,
    val subtitle: String,
    val groupTitle: String,
    val wholeCandidates: List<String>,
    val wholeTags: List<String> = emptyList(),
    val cards: List<SegmentCandidateCard> = emptyList(),
    val kanaRaw: List<SegmentKanaOption> = emptyList(),
    val shorter: Boolean,
    val longer: Boolean,
    val shorterLabel: Int = R.string.segment_shorter,
    val longerLabel: Int = R.string.segment_longer,
    val hasForms: Boolean = false,
)

/**
 * Shows a Japanese or Mixed conversion's segments (or a single word's readings) in the keyboard's
 * place: source-badged chips at the top, joined into one strip, whole-sentence candidates when [SegmentView.focus] is
 * null, or grouped 2-column language/reading cards plus "Kana & original" pills when focused.
 *
 * Inputs: [view] follows the service; [onFocus] chooses a segment (null for the whole sentence);
 * [onPick] chooses candidate n of what is listed; [onPickKana] chooses kana/original pill n;
 * [onLongPick] shows candidate n's details; [onResize] runs the first (−1) or second (+1) action
 * of [SegmentView]; [onBack] returns to the keys.
 */
@Composable
fun SegmentPanel(
    view: State<SegmentView?>,
    onFocus: (Int?) -> Unit,
    onPick: (Int) -> Unit,
    onPickKana: (Int) -> Unit,
    onResize: (Int) -> Unit,
    onBack: () -> Unit,
    onLongPick: (Int) -> Unit = {},
    onForms: () -> Unit = {},
) {
    val v = view.value ?: return
    val edge = dimensionResource(R.dimen.panel_side)
    Column(Modifier.fillMaxSize().panelGlass().padding(bottom = 10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(panelGap)) {
            val before = if (v.showWholeChip) 1 else 0
            val count = v.chips.size + before
            if (v.showWholeChip) Chip(stringResource(R.string.segment_whole), Joins.grid(0, count, count), v.focus == null) { onFocus(null) }
            v.chips.forEachIndexed { i, chip -> Chip(chip.text, Joins.grid(i + before, count, count), v.focus == i, chip) { onFocus(i) } }
        }
        if (v.subtitle.isNotEmpty()) Caption(v.subtitle, Modifier.padding(horizontal = edge + 4.dp))
        if (v.focus == null) WordRows(v.wholeCandidates, v.wholeTags, rememberLazyListState(), Modifier.weight(1f).fillMaxWidth().padding(horizontal = edge), onLongPick, onPick)
        else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = edge, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // 前两张是最可能的，假名和原文紧跟其后，其余的排在下面。
            val lead = v.cards.take(2)
            if (v.groupTitle.isNotEmpty() && lead.isNotEmpty()) Caption(v.groupTitle)
            Cards(lead, 0, onPick, onLongPick)
            if (v.kanaRaw.isNotEmpty()) {
                Caption(stringResource(R.string.segment_group_kana_raw))
                GlassGrid(v.kanaRaw.size, 3) { i, joins -> GlassButton(v.kanaRaw[i].text, Modifier.weight(1f).height(36.dp), joins, round = 18.dp) { onPickKana(i) } }
            }
            Cards(v.cards.drop(2), 2, onPick, onLongPick)
        }
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 6.dp).height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            // “提交到这里”写明到第几段，跳段之后不会多交一段而不自知。
            val through = commitThrough(v.shorterLabel, v.focus)
            val first = if (through != null) stringResource(R.string.segment_commit_through, through) else stringResource(v.shorterLabel)
            GlassButton(first, cell, enabled = v.shorter, size = 14.sp) { onResize(-1) }
            GlassButton(stringResource(v.longerLabel), cell, enabled = v.longer, size = 14.sp) { onResize(1) }
            if (v.hasForms) GlassButton(stringResource(R.string.candidate_forms), cell, size = 14.sp, onClick = onForms)
            GlassButton(stringResource(R.string.candidates_collapse), cell, icon = R.drawable.ic_bar_collapse, onClick = onBack)
        }
    }
}

/**
 * Returns the segment number (from 1) that Commit up to here commits through, or null when the
 * first action is something else or no segment is chosen (critic C1: after the focus moved on by
 * itself, the plain label hid that one more segment would go).
 * Notes: pure; unit-tested.
 */
internal fun commitThrough(label: Int, focus: Int?): Int? =
    if (label == R.string.segment_commit_here && focus != null) focus + 1 else null

/** 一行小字说明。 */
@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, fontSize = 11.sp, lineHeight = 15.sp, color = kbColor(R.color.kb_ink_secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)

/** 两列卡片。[from] 是第一张在整组里的序号。 */
@Composable
private fun Cards(cards: List<SegmentCandidateCard>, from: Int, onPick: (Int) -> Unit, onLong: (Int) -> Unit) {
    if (cards.isEmpty()) return
    GlassGrid(cards.size, 2) { i, joins ->
        val card = cards[i]
        val face = if (card.selected) Face.CHOSEN else Face.PLAIN
        Column(
            Modifier.weight(1f).heightIn(min = 44.dp).glassCell(joins, face, onLong = { onLong(from + i) }) { onPick(from + i) }.semantics(mergeDescendants = true) { selected = card.selected }.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(card.text, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = if (card.selected) FontWeight.SemiBold else FontWeight.Normal, color = faceInk(face), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (card.subtitle.isNotEmpty()) Text(
                card.subtitle, fontSize = 10.sp, lineHeight = 13.sp, color = if (card.selected) faceInk(face).copy(alpha = .8f) else kbColor(R.color.kb_ink_secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 顶部的一个片段。[source] 给出它是用哪种方式输入的，已确认的带一把锁。 */
@Composable
private fun Chip(text: String, joins: Joins, chosen: Boolean, source: SegmentChipItem? = null, onClick: () -> Unit) {
    val face = if (chosen) Face.CHOSEN else Face.PLAIN
    Row(
        Modifier.height(34.dp).glassCell(joins, face, 17.dp, neck = 20.dp, onClick = onClick).semantics(mergeDescendants = true) { role = Role.Tab; selected = chosen }.padding(start = if (source == null) 13.dp else 7.dp, end = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        source?.let { Badge(it.source) }
        Text(text, fontSize = 14.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, color = faceInk(face), maxLines = 1)
        if (source?.locked == true) GlassIcon(R.drawable.ic_clip_lock, faceInk(face), 11.dp)
    }
}

/** 拼、罗、假、英的小标记。 */
@Composable
private fun Badge(source: SegmentSource) {
    val (label, ground, ink) = when (source) {
        SegmentSource.PINYIN -> Triple(R.string.seg_badge_pinyin, R.color.clip_tag_phrase, R.color.clip_on_tag_phrase)
        SegmentSource.ROMAJI -> Triple(R.string.seg_badge_romaji, R.color.kb_accent_container, R.color.kb_on_accent_container)
        SegmentSource.KANA -> Triple(R.string.seg_badge_kana, R.color.kb_accent_container, R.color.kb_on_accent_container)
        SegmentSource.ENGLISH -> Triple(R.string.seg_badge_english, R.color.seg_tag_en, R.color.seg_on_tag_en)
    }
    Box(Modifier.height(18.dp).widthIn(min = 18.dp).clip(RoundedCornerShape(if (plates().tidal) 9.dp else 5.dp)).background(kbColor(ground)).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = kbColor(ink), maxLines = 1)
    }
}
