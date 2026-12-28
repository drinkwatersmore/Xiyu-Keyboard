/**
 * [INPUT]: 依赖 EmojiIndex 的表情数据、KeyboardMemory 的使用记录、PanelParts 的版式和 GlassChips。
 * [OUTPUT]: EmojiPanel 绘制表情网格、常用与收藏、组合、颜文字和肤色卡片，回传用户选择。
 * [POS]: 由输入法服务挂载。主页按类别连续滚动，底栏的时钟进入“常用”页，那里还有收藏、组合和颜文字。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.yuanzhe.kotomo.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the panel needs before it can draw: the emoji data, and the frequently used and recent
 * emoji as the panel opened.
 */
private class PanelData(val index: EmojiIndex, val frequent: List<String>, val shownRecents: List<String>)

/** The person's own parts of the panel (PLAN §10.6): favorites, then the combinations to offer. */
class EmojiLists(val favorites: List<String> = emptyList(), val combos: List<String> = EmojiExtras.COMBOS)

/** 网格里的一格：占满一行的标题或提示，或一个表情。[toned] 表示有肤色可选。 */
private sealed interface Cell {
    data class Title(val label: Int) : Cell
    data class Emoji(val text: String, val toned: Boolean) : Cell
}

/** 时钟标签进入的几页，顺序即标签顺序。 */
private enum class Shelf(val label: Int) {
    FREQUENT(R.string.emoji_frequent), FAVORITES(R.string.emoji_favorites), COMBOS(R.string.emoji_combos), KAOMOJI(R.string.emoji_kaomoji),
}

/** 长按的表情和它在面板里的位置（像素）。 */
private class HeldEmoji(val base: String, val place: Rect)

/** Maps an emoji group id of the asset to its title. */
private fun groupTitle(id: String): Int = when (id) {
    "smileys" -> R.string.emoji_smileys
    "people" -> R.string.emoji_people
    "animals" -> R.string.emoji_animals
    "food" -> R.string.emoji_food
    "travel" -> R.string.emoji_travel
    "activities" -> R.string.emoji_activities
    "objects" -> R.string.emoji_objects
    "symbols" -> R.string.emoji_symbols
    else -> R.string.emoji_flags
}

/**
 * Shows the emoji panel in the keyboard's place: Search on top, every emoji of the system font in
 * one adaptive grid with a title per group, and the section tabs between ABC and backspace at the
 * bottom. The clock tab opens the person's own page (PLAN §10.6): Frequently used and Recents,
 * Favorites, Combinations and Kaomoji. Long-pressing an emoji grows a card out of it with its skin
 * tones (an emoji that has them is marked in its corner) and the favorite switch.
 *
 * Inputs: [onEmoji] commits one emoji (a base emoji or a chosen tone); [onBackspace] deletes
 * before the cursor; [onSpace] types a space; [onBack] returns to the keyboard; [recordRecents]
 * adds sent emoji to Recents and must be false in sensitive fields and incognito (passwords,
 * IME_FLAG_NO_PERSONALIZED_LEARNING); [memory] is the keyboard's memory, null before the first
 * unlock (then Recents is neither read nor shown); [onSearch] opens the emoji search over the keys
 * (PLAN §8.6); [lists] holds the favorites and combinations, [onFavorite] adds or removes a
 * favorite (the caller stores it).
 * Side effects: reads the emoji asset on an I/O thread; records sent emoji in [memory] when
 * [recordRecents] is true.
 * Notes: built with Compose inside the input method window (S1's Compose check); the first frame
 * is timed by the service. Recents shows the list as it was when the panel opened, so cells do
 * not move under the finger; what is sent now appears the next time. [recordRecents] defaults to
 * false so a caller that does not know the field never records.
 */
@Composable
fun EmojiPanel(
    onEmoji: (String) -> Unit,
    onBackspace: () -> Unit,
    onBack: () -> Unit,
    recordRecents: Boolean = false,
    memory: KeyboardMemory? = null,
    onSearch: () -> Unit = {},
    lists: EmojiLists = EmojiLists(),
    onFavorite: (String) -> Unit = {},
    onSpace: () -> Unit = {},
) {
    val context = LocalContext.current
    val data by produceState<PanelData?>(null) {
        value = withContext(Dispatchers.IO) {
            // Before the first unlock (Direct Boot) there is no memory: no Recents.
            val history = memory?.current?.emoji
            PanelData(EmojiIndex.load(context), history?.frequent().orEmpty(), history?.recent.orEmpty())
        }
    }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var shelf by remember { mutableStateOf<Shelf?>(null) }
    var held by remember { mutableStateOf<HeldEmoji?>(null) }
    val loaded = data
    val cells = remember(loaded) { loaded?.let(::cells).orEmpty() }
    // 时钟标签排在最前。没有常用表情时它不对应任何一段。
    val starts = remember(cells) { cells.indices.filter { cells[it] is Cell.Title }.let { if (loaded?.frequent.isNullOrEmpty()) listOf(-1) + it else it } }
    val current by remember(starts) { derivedStateOf { starts.indexOfLast { it <= grid.firstVisibleItemIndex }.coerceAtLeast(0) } }
    val send = { emoji: String ->
        onEmoji(emoji)
        if (recordRecents) memory?.update { it.copy(emoji = it.emoji.sent(emoji)) }
    }
    val hold = { emoji: String, place: Rect -> held = HeldEmoji(emoji, place) }
    val toned = { emoji: String -> loaded?.index?.variants(emoji)?.isNotEmpty() == true }
    val scene = rememberPopupScene()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().underPopup(scene, held != null).panelGlass()) {
            val page = shelf
            if (page == null) {
                SearchField(onSearch)
                Box(Modifier.weight(1f).fillMaxWidth()) { EmojiGrid(cells, grid, send, hold) }
                BottomBar(onBack, onBackspace) { joins ->
                    val tabs = listOf(R.string.emoji_frequent) + loaded?.index?.groups.orEmpty().map { groupTitle(it.id) }
                    Box(Modifier.weight(1f).fillMaxHeight().glassCell(joins, round = BAR_ROUND)) {
                        GlassChips(tabs.map { stringResource(it) }, current, { i -> if (i == 0) shelf = Shelf.FREQUENT else starts.getOrNull(i)?.let { scope.launch { grid.scrollToItem(it) } } }, Modifier.fillMaxSize().padding(horizontal = 4.dp), 40.dp, bare = true) { i, _, _ ->
                            if (i == 0) GlassIcon(R.drawable.ic_emoji_recent, Color(plates().ink), 19.dp)
                            else Text(loaded!!.index.groups[i - 1].emoji.first(), fontSize = 18.dp.asText(), maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                PanelHead(stringResource(R.string.translate_back), { shelf = null }) {
                    TextChips(Shelf.entries.map { stringResource(it.label) }, page.ordinal, { shelf = Shelf.entries[it] }, Modifier.weight(1f))
                    HeadButton(R.drawable.ic_key_search, stringResource(R.string.emoji_search), onSearch)
                }
                ShelfPage(page, loaded, lists, toned, send, hold)
                BottomBar(onBack, onBackspace) { joins ->
                    GlassButton(stringResource(R.string.hw_space), Modifier.weight(1f).fillMaxHeight(), joins, round = BAR_ROUND, onClick = onSpace)
                }
            }
        }
        held?.let { h ->
            TonePicker(h, scene, listOf(h.base) + loaded?.index?.variants(h.base).orEmpty(), h.base in lists.favorites, { held = null }, { held = null; onFavorite(h.base) }) {
                held = null
                send(it)
            }
        }
    }
}

/** 主页的内容：有常用表情时先放一行，然后是每个类别的标题和表情。 */
private fun cells(data: PanelData): List<Cell> = buildList {
    if (data.frequent.isNotEmpty()) {
        add(Cell.Title(R.string.emoji_frequent))
        data.frequent.take(FREQUENT_SHOWN).forEach { add(Cell.Emoji(it, false)) }
    }
    for (g in data.index.groups) {
        add(Cell.Title(groupTitle(g.id)))
        g.emoji.forEach { add(Cell.Emoji(it, data.index.variants(it).isNotEmpty())) }
    }
}

/** 顶部的搜索框。点一下回到按键上输入。 */
@Composable
private fun SearchField(onSearch: () -> Unit) {
    val label = stringResource(R.string.emoji_search)
    val edge = dimensionResource(R.dimen.panel_side)
    Row(
        Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 6.dp, bottom = 4.dp).height(40.dp).glassCell(round = BAR_ROUND, onClick = onSearch)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = label }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        GlassIcon(R.drawable.ic_key_search, kbColor(R.color.kb_ink_secondary), 18.dp)
        PanelNote(label, size = 15.sp)
    }
}

/** 时钟标签里的一页：常用和收藏是表情网格，组合和颜文字是相连的宽格。 */
@Composable
private fun ColumnScope.ShelfPage(page: Shelf, data: PanelData?, lists: EmojiLists, toned: (String) -> Boolean, onEmoji: (String) -> Unit, onHold: (String, Rect) -> Unit) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        when (page) {
            Shelf.COMBOS -> WideGrid(lists.combos, COMBOS_PER_ROW, onEmoji)
            Shelf.KAOMOJI -> WideGrid(EmojiExtras.KAOMOJI, KAOMOJI_PER_ROW, onEmoji)
            Shelf.FREQUENT, Shelf.FAVORITES -> {
                val cells = remember(page, data, lists) {
                    if (page == Shelf.FAVORITES) lists.favorites.map { Cell.Emoji(it, toned(it)) }
                    else buildList<Cell> {
                        data?.frequent.orEmpty().forEach { add(Cell.Emoji(it, false)) }
                        if (!data?.shownRecents.isNullOrEmpty()) add(Cell.Title(R.string.emoji_recent))
                        data?.shownRecents.orEmpty().forEach { add(Cell.Emoji(it, false)) }
                    }
                }
                if (cells.isEmpty()) PanelNote(stringResource(if (page == Shelf.FAVORITES) R.string.emoji_favorites_empty else R.string.emoji_recent_empty), Modifier.align(Alignment.Center).padding(24.dp))
                else EmojiGrid(cells, rememberLazyGridState(), onEmoji, onHold)
            }
        }
    }
}

/** 表情网格。列数随宽度增加，标题占满一行。 */
@Composable
private fun EmojiGrid(cells: List<Cell>, grid: LazyGridState, onEmoji: (String) -> Unit, onHold: (String, Rect) -> Unit) {
    val glyph = dimensionResource(R.dimen.emoji_glyph).asText()
    val row = dimensionResource(R.dimen.emoji_row)
    val quiet = kbColor(R.color.kb_ink_secondary)
    LazyVerticalGrid(GridCells.Adaptive(dimensionResource(R.dimen.emoji_cell)), Modifier.fillMaxSize(), grid, PaddingValues(horizontal = dimensionResource(R.dimen.panel_side), vertical = 2.dp)) {
        items(cells.size, span = { i -> GridItemSpan(if (cells[i] is Cell.Emoji) 1 else maxLineSpan) }, contentType = { i -> cells[i]::class }) { i ->
            when (val c = cells[i]) {
                is Cell.Title -> Text(stringResource(c.label), Modifier.padding(start = 5.dp, top = 5.dp, bottom = 3.dp), fontSize = 13.sp, color = quiet)
                is Cell.Emoji -> {
                    val place = remember { arrayOf(Rect.Zero) }
                    Box(
                        Modifier.fillMaxWidth().height(row).onGloballyPositioned { place[0] = Rect(it.positionInRoot(), it.size.toSize()) }
                            .bareCell(pad = 0.dp, onLong = { onHold(c.text, place[0]) }) { onEmoji(c.text) }.drawBehind { if (c.toned) toneMark(quiet) },
                        contentAlignment = Alignment.Center,
                    ) { Text(c.text, fontSize = glyph) }
                }
            }
        }
    }
}

/** 右下角的小三角，表示长按有肤色。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.toneMark(color: Color) {
    val m = 6.dp.toPx()
    val x = size.width - m / 2
    val y = size.height - m / 2
    drawPath(Path().apply { moveTo(x, y - m); lineTo(x, y); lineTo(x - m, y); close() }, color)
}

/** 组合或颜文字：每行 [columns] 格，经典拼成一张表，潮汐连成一片水滴。 */
@Composable
private fun WideGrid(words: List<String>, columns: Int, onEmoji: (String) -> Unit) {
    val gap = panelGap
    val tidal = plates().tidal
    LazyVerticalGrid(
        GridCells.Fixed(columns), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = dimensionResource(R.dimen.panel_side), vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(gap), horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        items(words.size) { i ->
            Box(Modifier.fillMaxWidth().height(if (tidal) 48.dp else 54.dp).glassCell(Joins.grid(i, words.size, columns)) { onEmoji(words[i]) }, contentAlignment = Alignment.Center) {
                Text(words[i], Modifier.padding(horizontal = 6.dp), color = Color(plates().ink), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 16.sp))
            }
        }
    }
}

/**
 * Grows the skin-tone choices of one emoji and the favorite switch out of the long-pressed cell,
 * above it when there is room.
 * Inputs: [favorite] whether the emoji is a favorite now; [onPick] receives the chosen emoji;
 * [onFavorite] switches the favorite; [onDismiss] closes the card.
 * Notes: drawn inside the panel rather than in a popup window, so it is never clipped by the
 * input method window.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TonePicker(held: HeldEmoji, scene: PopupScene, choices: List<String>, favorite: Boolean, onDismiss: () -> Unit, onFavorite: () -> Unit, onPick: (String) -> Unit) {
    val cell = dimensionResource(R.dimen.emoji_tone)
    val glyph = dimensionResource(R.dimen.emoji_glyph).asText()
    val columns = minOf(choices.size + 1, integerResource(R.integer.emoji_picker_columns))
    val star = stringResource(if (favorite) R.string.emoji_favorite_remove else R.string.emoji_favorite_add)
    val label = stringResource(R.string.emoji_tones)
    GlassPopup(held.place, onDismiss, above = true, centered = true, veil = 0f, scene = scene, held = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(held.base, fontSize = glyph) } }) {
        FlowRow(Modifier.semantics { contentDescription = label }.verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp).width(cell * columns), maxItemsInEachRow = columns) {
            choices.forEach { e -> Box(Modifier.size(cell).bareCell(pad = 0.dp) { onPick(e) }, contentAlignment = Alignment.Center) { Text(e, fontSize = glyph) } }
            Box(Modifier.size(cell).bareCell(main = favorite, pad = 2.dp, onClick = onFavorite).semantics { role = Role.Switch; contentDescription = star }, contentAlignment = Alignment.Center) {
                Text(if (favorite) "★" else "☆", fontSize = 24.dp.asText(), color = if (favorite) faceInk(Face.MAIN) else Color(plates().ink))
            }
        }
    }
}

/** 底栏：ABC、中间一格和删除，三格相连。 */
@Composable
private fun BottomBar(onBack: () -> Unit, onBackspace: () -> Unit, middle: @Composable androidx.compose.foundation.layout.RowScope.(Joins) -> Unit) {
    val edge = dimensionResource(R.dimen.panel_side)
    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 6.dp, bottom = 10.dp).height(40.dp), horizontalArrangement = Arrangement.spacedBy(panelGap)) {
        GlassButton(stringResource(R.string.emoji_back), Modifier.width(54.dp).fillMaxHeight(), Joins(right = true), shown = "ABC", round = BAR_ROUND, onClick = onBack)
        middle(Joins(left = true, right = true))
        GlassButton(stringResource(R.string.key_backspace), Modifier.width(54.dp).fillMaxHeight(), Joins(left = true), icon = R.drawable.ic_key_backspace, round = BAR_ROUND, onClick = onBackspace)
    }
}

/** Converts a dp size to a text size that ignores the font scale, so glyphs keep fitting their cells. */
@Composable
private fun Dp.asText(): TextUnit = with(LocalDensity.current) { toSp() }

/** 搜索框和底栏的圆角。 */
private val BAR_ROUND = 20.dp
/** 主页开头最多放几个常用表情。 */
private const val FREQUENT_SHOWN = 8
/** How many combinations and kaomoji share a row of the grid (at least one). */
private const val COMBOS_PER_ROW = 4
private const val KAOMOJI_PER_ROW = 3
