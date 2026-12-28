/**
 * [INPUT]: 依赖 Tool 的颜色、PanelParts 的版式和 PanelGlass 的格子。
 * [OUTPUT]: Tool 列出全部工具，TextEditing 发送编辑键。ToolGrid 与 EditPanel 绘制网格和编辑键，回传用户选择。
 * [POS]: ToolGrid 是更多面板的上半部分，按首屏高度拉齐整行（toolRowHeight），EditPanel 由输入法服务挂载。选中图案由服务交给 PopupLayer 绘制。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R

/**
 * Names the toolbar's tools (PLAN §10.10) with their icon and label.
 * Notes: More always comes first on the bar; every other tool can be moved and hidden in the
 * settings, and a hidden tool (or one the bar has no room for) waits under More. The constant
 * names are stored (`toolbar.order`, `toolbar.hidden`), so renaming one is a format change.
 */
enum class Tool(val icon: Int, val label: Int) {
    MORE(R.drawable.ic_tool_more, R.string.tool_more),
    CLIPBOARD(R.drawable.ic_tool_clipboard, R.string.tool_clipboard),
    AI(R.drawable.ic_tool_ai, R.string.tool_ai),
    TRANSLATE(R.drawable.ic_tool_translate, R.string.tool_translate),
    SETTINGS(R.drawable.ic_tool_settings, R.string.tool_settings),
    EDIT(R.drawable.ic_tool_edit, R.string.tool_edit),
    EMOJI(R.drawable.ic_key_emoji, R.string.tool_emoji),
    LANGUAGE(R.drawable.ic_tool_language, R.string.tool_language),
    DICTIONARIES(R.drawable.ic_tool_dictionaries, R.string.tool_dictionaries),
    THEMES(R.drawable.ic_tool_themes, R.string.tool_themes),
    FLOATING(R.drawable.ic_tool_floating, R.string.tool_floating),
    UNDO(R.drawable.ic_tool_undo, R.string.tool_undo),
    REDO(R.drawable.ic_tool_redo, R.string.tool_redo),
    HANDWRITING(R.drawable.ic_tool_handwriting, R.string.tool_handwriting),
    VOICE(R.drawable.ic_tool_voice, R.string.tool_voice);

    companion object {
        /** The tools the person can order and hide: all but More, in their default order. */
        val configurable: List<Tool> = entries - MORE
        /** The tools that start under More rather than on the bar (the bar keeps its designed four, and voice typing). */
        val offBar: Set<Tool> = setOf(EDIT, EMOJI, LANGUAGE, DICTIONARIES, THEMES, FLOATING, UNDO, REDO, HANDWRITING)
    }
}

/**
 * Sends the edit panel's keys and actions to the field (PLAN §10.10 "cursor movement, text
 * editing").
 * Notes: main thread. Keys go out as KeyEvent down/up pairs, with Shift held while [select] is on
 * so the arrows extend the selection; the clipboard actions use the field's own context menu
 * actions, which fields that do not support them ignore.
 */
object TextEditing {
    /**
     * Sends [keycode] to [ic] as a down/up pair; when [select] is on, inside a Shift down/up with
     * the Shift meta state, as a hardware keyboard sends it (text fields track Shift from both).
     */
    fun key(ic: InputConnection, keycode: Int, select: Boolean) {
        val meta = if (select) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        val now = SystemClock.uptimeMillis()
        if (select) ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keycode, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keycode, 0, meta))
        if (select) ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
    }

    /** Runs one of the field's context menu actions ([android.R.id.copy] and the like). */
    fun action(ic: InputConnection, id: Int) {
        ic.performContextMenuAction(id)
    }
}

/**
 * 更多面板上半部分的工具网格。经典是一块分格的板，潮汐是一颗颗彩色水珠。
 * [active] 是正开着的工具。[onBurst] 收到图标中心的窗口坐标，先放选中的一瞬，再由 [onTool] 执行。
 */
@Composable
internal fun ToolGrid(tools: List<Tool>, active: Set<Tool>, onBurst: (Tool, Offset) -> Unit, onTool: (Tool) -> Unit, viewport: Dp = Dp.Unspecified) {
    if (tools.isEmpty()) return
    // 首屏放得下几整行，就把这几行拉高到刚好填满，不露出半截的下一行。
    val row = if (viewport == Dp.Unspecified) null else toolRowHeight(viewport.value, toolRows(tools.size), panelGap.value, TOOL_CELL_MIN.value)?.dp
    GlassGrid(tools.size, TOOLS_PER_ROW) { i, joins ->
        val tool = tools[i]
        ToolCell(tool, tool in active, joins, Modifier.weight(1f), row ?: TOOL_CELL_MIN, { onBurst(tool, it) }) { onTool(tool) }
    }
}

/** [count] 个工具排成几行。 */
internal fun toolRows(count: Int) = (count + TOOLS_PER_ROW - 1) / TOOLS_PER_ROW

/**
 * Returns the height of each tool row so that the rows that fit in [viewport] fill it exactly and
 * no row shows only its top (critic B9), or null to keep [row], the cells' own height.
 * Inputs: all lengths in the same unit; [rows] the grid's rows, [gap] the space between rows.
 * Notes: null when every row fits anyway, when not one row fits, or when filling would stretch a
 * row past [stretch] times its height; the scroll area's fade then marks that more follows.
 * Cells only grow, so no touch target shrinks. Pure; unit-tested.
 */
internal fun toolRowHeight(viewport: Float, rows: Int, gap: Float, row: Float, stretch: Float = TOOL_ROW_STRETCH): Float? {
    if (rows <= 0 || viewport <= 0f || row <= 0f) return null
    val whole = ((viewport + gap) / (row + gap)).toInt()
    if (whole < 1 || whole >= rows) return null
    val fitted = (viewport - (whole - 1) * gap) / whole
    return fitted.takeIf { it <= row * stretch }
}

/** 一个工具：图标在上，名字在下。整格都能点。 */
@Composable
private fun ToolCell(tool: Tool, on: Boolean, joins: Joins, modifier: Modifier, height: Dp, onBurst: (Offset) -> Unit, onClick: () -> Unit) {
    val plates = plates()
    val touch = remember { MutableInteractionSource() }
    var centre by remember { mutableStateOf(Offset.Zero) }
    val run = { onBurst(centre); onClick() }
    val where = Modifier.onGloballyPositioned { centre = it.positionInWindow() + Offset(it.size.width / 2f, it.size.height / 2f) }
    val body = if (plates.tidal) modifier.combinedClickable(touch, null, onClick = run)
    else modifier.glassCell(joins, if (on) Face.CHOSEN else Face.PLAIN, onClick = run)
    Column(
        body.heightIn(min = height).semantics(mergeDescendants = true) { role = Role.Button; selected = on }.padding(vertical = if (plates.tidal) 3.dp else 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (plates.tidal) 5.dp else 6.dp, Alignment.CenterVertically),
    ) {
        if (plates.tidal) Box(where.size(if (on) 52.dp else 49.dp).glassCell(hue = Color(tool.hue), source = touch), contentAlignment = Alignment.Center) { GlassIcon(tool.icon, Color.White, 24.dp) }
        else GlassIcon(tool.icon, faceInk(if (on) Face.CHOSEN else Face.PLAIN), 25.dp, where)
        // 大字号下缩小字，不截断。
        Text(
            stringResource(tool.label), Modifier.padding(horizontal = 2.dp), color = Color(if (on) plates.accent else plates.ink), textAlign = TextAlign.Center, maxLines = 1,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 12.5.sp),
        )
    }
}
/**
 * Shows the cursor and text-editing keys in the keyboard's place (the Edit tool, PLAN §10.10):
 * arrows, line start and end, a Select switch that makes the arrows extend the selection, and
 * Select all, Cut, Copy, Paste and Delete, and Undo and Redo (PLAN §10.8; the field's own history,
 * which fields without one ignore).
 * Inputs: [onKey] sends a keycode (with Shift while selecting); [onAction] runs a context menu
 * action id; [onBack] returns to the keys.
 */
@Composable
fun EditPanel(onKey: (keycode: Int, select: Boolean) -> Unit, onAction: (Int) -> Unit, onBack: () -> Unit) {
    var select by remember { mutableStateOf(false) }
    val plates = plates()
    val key = { code: Int -> onKey(code, select) }
    // 剪切、复制、粘贴之后选区已经用掉，方向键恢复成移动光标。
    val act = { id: Int -> select = false; onAction(id) }
    val gap = panelGap
    val side = if (plates.tidal) 8.dp else 10.dp
    /** 九宫格的一格。潮汐只把十字连成一片，四角是单独的水滴。 */
    @Composable
    fun androidx.compose.foundation.layout.RowScope.Pad(i: Int, label: Int, icon: Int? = null, turn: Float = 0f, on: Boolean? = null, onClick: () -> Unit) {
        val corner = i % 2 == 0 && i != 4
        val joins = if (!plates.tidal) Joins.grid(i, 9, 3) else if (corner) Joins.NONE
        else Joins(left = i == 4 || i == 5, up = i == 4 || i == 7, right = i == 3 || i == 4, down = i == 1 || i == 4)
        GlassButton(
            stringResource(label), Modifier.weight(1f).fillMaxHeight().padding(if (corner && plates.tidal) 3.dp else 0.dp), joins,
            if (on == true) Face.MAIN else Face.PLAIN, icon, round = 26.dp, turn = turn, toggle = on != null, onClick = onClick,
        )
    }
    Column(Modifier.fillMaxSize().panelGlass().padding(bottom = 10.dp)) {
        PanelHead(stringResource(R.string.candidates_collapse), onBack) { PanelTitle(stringResource(R.string.tool_edit)) }
        val edge = dimensionResource(R.dimen.panel_side)
        Row(Modifier.weight(1f).padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(side)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Pad(0, R.string.edit_home) { key(KeyEvent.KEYCODE_MOVE_HOME) }
                    Pad(1, R.string.edit_up, R.drawable.ic_set_chevron, -90f) { key(KeyEvent.KEYCODE_DPAD_UP) }
                    Pad(2, R.string.edit_end) { key(KeyEvent.KEYCODE_MOVE_END) }
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Pad(3, R.string.edit_left, R.drawable.ic_set_chevron, 180f) { key(KeyEvent.KEYCODE_DPAD_LEFT) }
                    Pad(4, R.string.edit_select, on = select) { select = !select }
                    Pad(5, R.string.edit_right, R.drawable.ic_set_chevron) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Pad(6, R.string.edit_select_all) { onAction(android.R.id.selectAll) }
                    Pad(7, R.string.edit_down, R.drawable.ic_set_chevron, 90f) { key(KeyEvent.KEYCODE_DPAD_DOWN) }
                    Pad(8, R.string.edit_delete, R.drawable.ic_key_backspace) { onKey(KeyEvent.KEYCODE_DEL, false) }
                }
            }
            Column(Modifier.width(86.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
                val cell = Modifier.weight(1f).fillMaxWidth()
                GlassButton(stringResource(R.string.edit_cut), cell, Joins(down = true)) { act(android.R.id.cut) }
                GlassButton(stringResource(R.string.edit_copy), cell, Joins(up = true, down = true)) { act(android.R.id.copy) }
                GlassButton(stringResource(R.string.edit_paste), cell, Joins(up = true)) { act(android.R.id.paste) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = edge, top = 8.dp, end = edge).height(44.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            GlassButton(stringResource(R.string.tool_undo), cell, Joins(right = true), icon = R.drawable.ic_tool_undo) { act(android.R.id.undo) }
            GlassButton(stringResource(R.string.tool_redo), cell, Joins(left = true), icon = R.drawable.ic_tool_redo) { act(android.R.id.redo) }
        }
    }
}
/** How many tools the More panel's grid puts in one row. */
private const val TOOLS_PER_ROW = 4
/** 一格工具的最小高度。 */
private val TOOL_CELL_MIN = 74.dp
/** 为了填满首屏，一行最多拉高到原来的几倍。 */
private const val TOOL_ROW_STRETCH = 1.5f
