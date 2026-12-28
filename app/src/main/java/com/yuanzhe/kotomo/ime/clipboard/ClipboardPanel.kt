/**
 * [INPUT]: 依赖剪贴历史的条目、PanelParts 的版式和 PanelGlass 的格子。
 * [OUTPUT]: ClipboardPanel 绘制剪贴历史、分类和长按菜单，回传用户选择。laneJoins 算出瀑布流里每张卡片的上下邻居。
 * [POS]: 由输入法服务挂载。经典是一张等高的两列表，潮汐是高低错落、上下粘连的水滴。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime.clipboard

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.GlassButton
import com.yuanzhe.kotomo.ime.GlassIcon
import com.yuanzhe.kotomo.ime.HeadButton
import com.yuanzhe.kotomo.ime.Joins
import com.yuanzhe.kotomo.ime.MenuRow
import com.yuanzhe.kotomo.ime.PanelHead
import com.yuanzhe.kotomo.ime.PanelMenu
import com.yuanzhe.kotomo.ime.PanelNote
import com.yuanzhe.kotomo.ime.PanelTitle
import com.yuanzhe.kotomo.ime.TextChips
import com.yuanzhe.kotomo.ime.glassCell
import com.yuanzhe.kotomo.ime.kbColor
import com.yuanzhe.kotomo.ime.panelGap
import com.yuanzhe.kotomo.ime.panelGlass
import com.yuanzhe.kotomo.ime.plates
import com.yuanzhe.kotomo.ime.underPopup
import kotlin.math.ceil
/** One tab of the clipboard panel and which items it lists. */
private enum class Tab(@StringRes val label: Int, val shows: (Clip) -> Boolean) {
    ALL(R.string.clip_tab_all, { true }),
    PINNED(R.string.clip_tab_pinned, { it.kept }),
    CODES(R.string.clip_tab_codes, { it.kind == ClipKind.CODE }),
    IMAGES(R.string.clip_tab_images, { it.isImage }),
}

/** How long ago an item was copied, as the panel words it. */
internal sealed interface Ago {
    data object JustNow : Ago
    data class Minutes(val n: Int) : Ago
    data class Hours(val n: Int) : Ago
    data object Yesterday : Ago
    data class Days(val n: Int) : Ago

    companion object {
        /**
         * Buckets the time between [thenUtcMs] and [nowUtcMs].
         * Notes: under a minute (or in the future, after a clock change) is "just now"; "yesterday"
         * is 24–48 hours, not the calendar day, so it needs no time zone.
         */
        fun of(nowUtcMs: Long, thenUtcMs: Long): Ago {
            val minutes = (nowUtcMs - thenUtcMs) / 60_000
            return when {
                minutes < 1 -> JustNow
                minutes < 60 -> Minutes(minutes.toInt())
                minutes < 24 * 60 -> Hours((minutes / 60).toInt())
                minutes < 48 * 60 -> Yesterday
                else -> Days((minutes / (24 * 60)).toInt())
            }
        }
    }
}

/** Converts a dimension token to a text size, keeping sp tokens' font scaling. */
@Composable
internal fun Dp.asText(): TextUnit = with(LocalDensity.current) { toSp() }

/** 长按的那一条，和它在面板里的位置（像素）。 */
private class Held(val id: Long, val place: Rect)

/**
 * Shows the clipboard history in the keyboard's place: Back, the title, Search and Manage, the
 * tabs All / Pinned and phrases / Codes / Images, the clips, and a footer saying how the history
 * is kept.
 *
 * Inputs: history is [ClipboardHistory.items] (collectAsState); retentionDays and recording come
 * from the clipboard settings (recording false: the history is off); appExcluded says whether the
 * app being typed in is one where nothing is kept (null: no app, no toggle); onPaste commits
 * text; onPin pins or unpins; onDelete deletes; onExclude adds or removes that app; onBack
 * returns to the keys; onManage opens the clipboard settings.
 * Notes: tapping a clip pastes it (a code pastes the code); a long press grows a menu out of it
 * with Pin or Unpin, Paste the whole text (codes from a longer message) and Delete, each line at
 * least the panel touch size (A6, device feedback 2026-11-13); a tap outside closes it. The times
 * are measured from when the panel opened.
 */
@Composable
fun ClipboardPanel(
    history: State<List<Clip>>,
    retentionDays: Int,
    recording: Boolean,
    onPaste: (String) -> Unit,
    onPin: (Clip, Boolean) -> Unit,
    onDelete: (Clip) -> Unit,
    onBack: () -> Unit,
    onManage: () -> Unit,
    appExcluded: Boolean? = null,
    onExclude: (Boolean) -> Unit = {},
    onPasteImage: (Clip) -> Unit = {},
    loadThumb: suspend (Clip, Int) -> Bitmap? = { _, _ -> null },
    onSearch: (() -> Unit)? = null,
) {
    var tab by remember { mutableStateOf(Tab.ALL) }
    var held by remember { mutableStateOf<Held?>(null) }
    val now = remember { System.currentTimeMillis() }
    val items = remember(history.value, tab) { history.value.filter(tab.shows) }
    val menu = held?.let { h -> items.firstOrNull { it.id == h.id } }
    val edge = dimensionResource(R.dimen.panel_side)
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().panelGlass().underPopup(menu != null)) {
            PanelHead(stringResource(R.string.clip_back), onBack) {
                PanelTitle(stringResource(R.string.tool_clipboard))
                // Search: the keys come back and type the words; matches show in the candidate bar.
                if (onSearch != null) HeadButton(R.drawable.ic_key_search, stringResource(R.string.clip_search), onSearch)
                HeadButton(R.drawable.ic_tool_settings, stringResource(R.string.clip_manage), onManage)
            }
            TextChips(Tab.entries.map { stringResource(it.label) }, tab.ordinal, { tab = Tab.entries[it] }, Modifier.fillMaxWidth().padding(horizontal = edge))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (items.isEmpty()) {
                    val hint = when (tab) {
                        Tab.ALL -> R.string.clip_empty_all
                        Tab.PINNED -> R.string.clip_empty_pinned
                        Tab.CODES -> R.string.clip_empty_codes
                        Tab.IMAGES -> R.string.clip_empty_images
                    }
                    PanelNote(stringResource(hint), Modifier.align(Alignment.Center).padding(horizontal = 24.dp))
                } else {
                    Clips(items, now, loadThumb, { clip -> if (clip.isImage) onPasteImage(clip) else onPaste(clip.code?.value ?: clip.text) }) { clip, place -> held = Held(clip.id, place) }
                }
            }
            Footer(retentionDays, recording, appExcluded, onExclude)
        }
        if (menu != null) {
            val rows = buildList {
                add(MenuRow(stringResource(if (menu.pinned) R.string.clip_unpin else R.string.clip_pin), R.drawable.ic_clip_pin) { held = null; onPin(menu, !menu.pinned) })
                if (!menu.isImage && menu.code != null && menu.code.value != menu.text.trim()) {
                    add(MenuRow(stringResource(R.string.clip_paste_all), R.drawable.ic_tool_clipboard) { held = null; onPaste(menu.text) })
                }
                add(MenuRow(stringResource(R.string.clip_delete), R.drawable.ic_set_delete, danger = true) { held = null; onDelete(menu) })
            }
            PanelMenu(held!!.place, rows, { held = null }) { ClipFace(menu, now, loadThumb) }
        }
    }
}

/** 列出 [items]。经典每行等高，拼成一张表。潮汐按内容给高度，排成瀑布流。 */
@Composable
private fun Clips(items: List<Clip>, now: Long, loadThumb: suspend (Clip, Int) -> Bitmap?, onPick: (Clip) -> Unit, onHold: (Clip, Rect) -> Unit) {
    val columns = integerResource(R.integer.clip_columns)
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val edge = dimensionResource(R.dimen.panel_side)
    val pad = PaddingValues(start = edge, end = edge, top = 10.dp, bottom = 6.dp)
    val gap = panelGap
    if (plates().tidal) {
        val heights = remember(items, scale) { items.map { tallOf(it) * scale } }
        val joins = remember(heights, columns) { laneJoins(heights, columns, gap.value) }
        LazyVerticalStaggeredGrid(StaggeredGridCells.Fixed(columns), Modifier.fillMaxSize(), contentPadding = pad, verticalItemSpacing = gap, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(items, key = { _, clip -> clip.id }) { i, clip -> ClipCell(clip, heights[i].dp, joins[i], now, loadThumb, onPick, onHold) }
        }
    } else {
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), contentPadding = pad) {
            itemsIndexed(items, key = { _, clip -> clip.id }) { i, clip -> ClipCell(clip, (ROW_TALL * scale).dp, Joins.grid(i, items.size, columns), now, loadThumb, onPick, onHold) }
        }
    }
}

/** 一条剪贴内容：点一下粘贴，长按把自己的位置交给 [onHold]。 */
@Composable
private fun ClipCell(clip: Clip, tall: Dp, joins: Joins, now: Long, loadThumb: suspend (Clip, Int) -> Bitmap?, onPick: (Clip) -> Unit, onHold: (Clip, Rect) -> Unit) {
    val place = remember { arrayOf(Rect.Zero) }
    Box(
        Modifier.fillMaxWidth().height(tall).onGloballyPositioned { place[0] = Rect(it.positionInRoot(), it.size.toSize()) }
            .glassCell(joins, longLabel = stringResource(R.string.clip_actions), onLong = { onHold(clip, place[0]) }) { onPick(clip) },
    ) { ClipFace(clip, now, loadThumb) }
}

/** 一条的内容：文字、验证码或图片在上，类别和时间在左下角，固定的图钉在右下角。 */
@Composable
private fun ClipFace(clip: Clip, now: Long, loadThumb: suspend (Clip, Int) -> Bitmap?) {
    val ink = Color(plates().ink)
    val secondary = kbColor(R.color.kb_ink_secondary)
    if (clip.isImage && !plates().tidal) return Row(Modifier.fillMaxSize().padding(9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Thumb(clip, loadThumb, Modifier.fillMaxHeight().width(64.dp))
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom) { ClipMeta(clip, now) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 15.dp, vertical = 9.dp), verticalArrangement = Arrangement.SpaceBetween) {
        val code = clip.code
        when {
            clip.isImage -> Thumb(clip, loadThumb, Modifier.weight(1f).fillMaxWidth().padding(bottom = 5.dp))
            code != null -> Column {
                Text(code.value, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .5.sp, color = ink, maxLines = 1)
                if (code.context.isNotEmpty()) Text(code.context, fontSize = 10.5.sp, lineHeight = 14.sp, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            else -> Text(clip.text, fontSize = 13.5.sp, lineHeight = LINE.sp, color = ink, maxLines = if (plates().tidal) MOST_LINES else 2, overflow = TextOverflow.Ellipsis)
        }
        ClipMeta(clip, now)
    }
}

/** 左下角的类别和时间，右下角的图钉。 */
@Composable
private fun ClipMeta(clip: Clip, now: Long) {
    val plates = plates()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        tagOf(clip)?.let { Text(stringResource(it), fontSize = 10.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(plates.accent), maxLines = 1) }
        Text(timeOf(clip, now), Modifier.weight(1f), fontSize = 10.5.sp, lineHeight = 14.sp, color = kbColor(R.color.kb_ink_secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!clip.pinned) return@Row
        val label = stringResource(R.string.clip_pinned)
        // 潮汐的图钉是一颗小水珠，高度不占行高。
        Box(Modifier.height(14.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            if (plates.tidal) Box(Modifier.width(21.dp).height(14.dp).drawBehind {
                val r = 10.5f * plates.unit
                plates.ball(drawContext.canvas.nativeCanvas, size.width / 2 - r, size.height / 2 - r, 2 * r, 2 * r, r, plates.flow)
            }, contentAlignment = Alignment.Center) { GlassIcon(R.drawable.ic_clip_pin, Color(plates.onAccent), 12.dp) }
            else GlassIcon(R.drawable.ic_clip_pin, Color(plates.accent), 14.dp)
        }
    }
}

/** 图片的缩略图，读出来之前留空。 */
@Composable
private fun Thumb(clip: Clip, loadThumb: suspend (Clip, Int) -> Bitmap?, modifier: Modifier) {
    val pixels = with(LocalDensity.current) { 160.dp.roundToPx() }
    val bitmap by produceState<Bitmap?>(null, clip.image?.file, pixels) { value = loadThumb(clip, pixels) }
    Box(modifier.clip(RoundedCornerShape(if (plates().tidal) 14.dp else 7.dp)), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), stringResource(R.string.clip_tag_image), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** 潮汐里一条的高度，单位 dp。文字按宽度粗估行数，全角字算两格。 */
private fun tallOf(clip: Clip): Float {
    if (clip.isImage) return 96f
    if (clip.code != null) return if (clip.code.context.isEmpty()) 56f else 70f
    val lines = clip.text.lineSequence().take(MOST_LINES).sumOf { line -> ceil(line.take(80).sumOf { c -> if (c.code >= 0x2E80) 2 else 1 } / LINE_CELLS).toInt().coerceAtLeast(1) }
    return 35f + LINE * lines.coerceIn(1, MOST_LINES)
}

/**
 * 瀑布流里每张卡片的上下邻居。排法与 LazyVerticalStaggeredGrid 相同：依次放进最短的一列。
 * [heights] 是各张的高度，[gap] 是上下间隔。
 */
internal fun laneJoins(heights: List<Float>, columns: Int, gap: Float): List<Joins> {
    val ends = FloatArray(columns)
    val last = IntArray(columns) { -1 }
    val joins = MutableList(heights.size) { Joins.NONE }
    heights.forEachIndexed { i, tall ->
        var lane = 0
        for (c in 1 until columns) if (ends[c] < ends[lane]) lane = c
        val above = last[lane]
        if (above >= 0) {
            joins[above] = joins[above].copy(down = true)
            joins[i] = Joins(up = true)
        }
        last[lane] = i
        ends[lane] += tall + gap
    }
    return joins
}

/** Names a clip's tag, or null for plain text. Notes: a quick phrase shows the phrase tag. */
@StringRes
private fun tagOf(clip: Clip): Int? = when {
    clip.phrase -> R.string.clip_tag_phrase
    else -> when (clip.kind) {
        ClipKind.TEXT -> null
        ClipKind.LINK -> R.string.clip_tag_link
        ClipKind.ADDRESS -> R.string.clip_tag_address
        ClipKind.PHONE -> R.string.clip_tag_phone
        ClipKind.CODE -> R.string.clip_tag_code
        ClipKind.IMAGE -> R.string.clip_tag_image
    }
}

/** Words how long ago a clip was copied; a quick phrase says it is one instead. */
@Composable
private fun timeOf(clip: Clip, now: Long): String {
    if (clip.phrase) return stringResource(R.string.clip_time_phrase)
    return when (val ago = Ago.of(now, clip.timeUtcMs)) {
        Ago.JustNow -> stringResource(R.string.clip_time_now)
        is Ago.Minutes -> pluralStringResource(R.plurals.clip_time_minutes, ago.n, ago.n)
        is Ago.Hours -> pluralStringResource(R.plurals.clip_time_hours, ago.n, ago.n)
        Ago.Yesterday -> stringResource(R.string.clip_time_yesterday)
        is Ago.Days -> pluralStringResource(R.plurals.clip_time_days, ago.n, ago.n)
    }
}

/** 经典表格的行高、正文行高和一行约能放的半角字数。 */
private const val ROW_TALL = 71f
private const val LINE = 18f
private const val LINE_CELLS = 22.0
private const val MOST_LINES = 3

/** 页脚：历史怎样保存（或已关闭、不在此应用记录），以及是否记录当前应用。 */
@Composable
private fun Footer(retentionDays: Int, recording: Boolean, appExcluded: Boolean?, onExclude: (Boolean) -> Unit) {
    val text = when {
        !recording -> stringResource(R.string.clip_footer_off)
        appExcluded == true -> stringResource(R.string.clip_footer_app_off)
        else -> stringResource(R.string.clip_footer, pluralStringResource(R.plurals.clip_kept_days, retentionDays, retentionDays))
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = dimensionResource(R.dimen.panel_side), top = 3.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlassIcon(R.drawable.ic_clip_lock, kbColor(R.color.kb_ink_secondary), 12.dp)
        Text(text, Modifier.weight(1f), fontSize = 11.sp, lineHeight = 14.sp, color = kbColor(R.color.kb_ink_secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (appExcluded != null && recording) {
            GlassButton(stringResource(if (appExcluded) R.string.clip_app_include else R.string.clip_app_exclude), Modifier.height(30.dp).width(112.dp), round = 15.dp, size = 12.sp) { onExclude(!appExcluded) }
        }
    }
}
