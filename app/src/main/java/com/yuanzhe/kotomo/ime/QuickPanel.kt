/**
 * [INPUT]: 依赖 SettingsStore、当前应用的记录、ToolGrid 和两套玻璃的格子与控件。
 * [OUTPUT]: 绘制更多工具和快捷选项，回传用户选择。首屏的工具行按可视高度拉齐，不露半截；还能滚时尾端轻淡出。
 * [POS]: 由输入法服务挂载。开关与分段沿用设置页的控件，画笔跟随键盘主题。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.settings.ChineseScript
import com.yuanzhe.kotomo.settings.Choice
import com.yuanzhe.kotomo.settings.GlassSwitch
import com.yuanzhe.kotomo.settings.OneHanded
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.SplitLayout
import com.yuanzhe.kotomo.settings.label

/**
 * Shows the More panel in the keyboard's place: the tools not on the bar, then the quick settings
 * (including this app's own: no learning, code): one-handed side, split layout,
 * the Chinese script (Mainland, Traditional, Taiwan, Hong Kong), incognito, and a way into the settings app.
 *
 * Inputs: [store] is read and changed directly (the keyboard follows it at once); [script] is the
 * Chinese script remembered for the current app (null: the settings' one) and [onScript] changes
 * it (for the app and the settings); [oneHanded] is the one-handed side on this screen and
 * [onOneHanded] changes it there (PLAN §8.10); [mode] is the mode in use, [pinned] the mode fixed for the
 * current app (null: none) and [onPin] fixes the mode in use there or releases it (PLAN §2.3);
 * [onOpenSettings] opens the settings app; [onBack] returns to the keys; [moreTools] are the
 * toolbar's tools that are not on the bar, shown first as a grid, [onBurst] plays its selection and [onTool] runs it; [app] is
 * what is kept for the current app and [onApp] changes its own settings (no learning, code; PLAN §10.10).
 */
@Composable
internal fun QuickPanel(
    store: SettingsStore,
    script: ChineseScript?,
    onScript: (ChineseScript) -> Unit,
    mode: State<Mode>,
    oneHanded: State<OneHanded>,
    onOneHanded: (OneHanded) -> Unit,
    pinned: State<Mode?>,
    onPin: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    moreTools: State<List<Tool>>,
    onBurst: (Tool, Offset) -> Unit,
    onTool: (Tool) -> Unit,
    app: State<AppMemory>,
    onApp: ((AppMemory) -> AppMemory) -> Unit,
) {
    val settings by store.flow.collectAsState()
    val gap = panelGap
    val edge = dimensionResource(R.dimen.panel_side)
    Column(Modifier.fillMaxSize().panelGlass()) {
        PanelHead(stringResource(R.string.candidates_collapse), onBack) {
            PanelTitle(stringResource(R.string.tools_more_title))
            GlassButton(stringResource(R.string.quick_all_settings), Modifier.height(dimensionResource(R.dimen.panel_head_button)).width(104.dp), round = 19.dp, size = 14.sp, onClick = onOpenSettings)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val scroll = rememberScrollState()
        val top = 2.dp
        val viewport = maxHeight - top
        Column(
            Modifier.fillMaxSize().fadeEnd(scroll).verticalScroll(scroll).padding(start = edge, end = edge, top = top, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ToolGrid(moreTools.value, if (settings.floating) setOf(Tool.FLOATING) else emptySet(), onBurst, onTool, viewport = viewport)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                PickRow(
                    stringResource(R.string.one_handed_title), Joins(down = true),
                    listOf(OneHanded.OFF to R.string.one_handed_off, OneHanded.LEFT to R.string.one_handed_left, OneHanded.RIGHT to R.string.one_handed_right),
                    oneHanded.value, onOneHanded,
                )
                PickRow(
                    stringResource(R.string.split_title), Joins(up = true, down = true),
                    listOf(SplitLayout.AUTO to R.string.split_auto, SplitLayout.ALWAYS to R.string.split_always, SplitLayout.NEVER to R.string.split_never),
                    settings.split,
                ) { value -> store.set { it.copy(split = value) } }
                PickRow(stringResource(R.string.chinese_script), Joins(up = true), ChineseScript.entries.map { it to it.label }, script ?: settings.chineseScript, onScript)
            }
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                val fixed = pinned.value
                SwitchRow(
                    stringResource(R.string.pin_title), stringResource(R.string.pin_desc, stringResource((fixed ?: mode.value).label)),
                    Joins(down = true), fixed != null, onPin,
                )
                SwitchRow(stringResource(R.string.app_incognito_title), stringResource(R.string.app_incognito_desc), Joins(up = true, down = true), app.value.incognito) { on ->
                    onApp { it.copy(incognito = on) }
                }
                SwitchRow(stringResource(R.string.app_code_title), stringResource(R.string.app_code_desc), Joins(up = true, down = true), app.value.code) { on ->
                    onApp { it.copy(code = on) }
                }
                SwitchRow(stringResource(R.string.incognito_title), stringResource(R.string.incognito_desc), Joins(up = true), settings.incognito) { on ->
                    store.set { it.copy(incognito = on) }
                }
            }
        }
        }
    }
}

/**
 * 还能往下滚时，滚动区的最后一小段轻轻淡出，提示下面还有；滚到底就不淡。
 * Notes: 只改画法，不改布局和触摸区域。离屏层只在这一块上。
 */
private fun Modifier.fadeEnd(scroll: ScrollState): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (!scroll.canScrollForward) return@drawWithContent
        val fade = FADE_END.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = FADE_END_STRENGTH)), startY = size.height - fade, endY = size.height),
            topLeft = Offset(0f, size.height - fade), blendMode = BlendMode.DstOut,
        )
    }

/** 滚动区尾端淡出的高度和浓度：轻，只够看出下面还有。 */
private val FADE_END = 22.dp
private const val FADE_END_STRENGTH = .7f

/** 一行开关，整行都能点。 */
@Composable
private fun SwitchRow(title: String, desc: String, joins: Joins, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).glassCell(joins, round = 25.dp) { onChange(!checked) }
            .semantics(mergeDescendants = true) { role = Role.Switch; toggleableState = ToggleableState(checked) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = Color(plates().ink))
            Text(desc, fontSize = 12.sp, lineHeight = 16.sp, color = kbColor(R.color.kb_ink_secondary))
        }
        GlassSwitch(checked, null)
    }
}

/** 一行单选。选项放得下时在标题右边，放不下时另起一行。 */
@Composable
private fun <T> PickRow(title: String, joins: Joins, options: List<Pair<T, Int>>, current: T, onPick: (T) -> Unit) {
    val labels = options.map { stringResource(it.second) }
    val chosen = options.indexOfFirst { it.first == current }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().glassCell(joins, round = 25.dp).padding(horizontal = 16.dp, vertical = 9.dp)) {
        val beside = with(LocalDensity.current) {
            val wide = minOf(240.dp, maxWidth * .66f)
            val head = measurer.measure(title, TextStyle(fontSize = 15.sp), maxLines = 1).size.width.toDp()
            val cell = labels.maxOf { measurer.measure(it, TextStyle(fontSize = 14.sp), maxLines = 1).size.width }.toDp() + 14.dp
            wide.takeIf { head + 10.dp <= maxWidth - wide && cell * labels.size <= wide }
        }
        if (beside != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 15.sp, color = Color(plates().ink), maxLines = 1)
            Box(Modifier.width(beside)) { Choice(labels, chosen) { onPick(options[it].first) } }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontSize = 15.sp, color = Color(plates().ink))
            Choice(labels, chosen) { onPick(options[it].first) }
        }
    }
}
