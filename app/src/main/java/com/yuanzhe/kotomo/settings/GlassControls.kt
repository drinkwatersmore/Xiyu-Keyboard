/**
 * [INPUT]: 依赖 plates() 给出的画笔、GlassParts 的控件画法、系统字体接口以及 Compose 的触摸和无障碍语义。
 * [OUTPUT]: 提供开关、滑杆、分段、多选、勾选、按钮和输入框，另有 Springs、Press 和 sinks。
 * [POS]: 设置页和键盘快捷设置共用的控件。这里只管手势和进度，形状都由 GlassParts 画。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.animation.ValueAnimator
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Drop
import com.yuanzhe.kotomo.ime.FusedShape
import com.yuanzhe.kotomo.ime.GlassParts
import com.yuanzhe.kotomo.ime.GlassPlates
import com.yuanzhe.kotomo.ime.plates
import com.yuanzhe.kotomo.ime.pressSpring
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/* ==================== 弹簧与按压 ==================== */

/** Whether the phone allows animations; everything jumps to its end when it does not. */
internal fun motionAllowed(): Boolean = ValueAnimator.areAnimatorsEnabled()

/** How the controls move: [follow] a thumb to its place, [press] under the finger, [release] back up with a little bounce. */
internal object Springs {
    /** 经典快速落位，潮汐保留跟随行程。 */
    fun <T> follow(tidal: Boolean = true) = if (tidal) spring<T>(.72f, 380f) else spring<T>(.72f, 940f)
    fun <T> press() = spring<T>(1f, 1800f)
    /** 潮汐放慢回稳，经典保留短促回弹。 */
    fun <T> release(tidal: Boolean = true) = if (tidal) spring<T>(.62f, 420f) else spring<T>(.55f, 980f)
    fun <T> page() = spring<T>(0.92f, 320f)
    fun <T> pop() = spring<T>(0.68f, 560f)
}

/** 当前画布。形状都用 GlassPlates 画在它上面。 */
internal val DrawScope.native get() = drawContext.canvas.nativeCanvas

/** 一个可点控件的触摸源，和按下的程度 [depth]。 */
internal class Press(val source: MutableInteractionSource, private val state: State<Float>) {
    val depth get() = state.value.coerceIn(0f, 1.2f)
}

/** 记住一个控件的按压。按下快，松手按主题的弹簧回来。 */
@Composable
internal fun rememberPress(): Press {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val depth = animateFloatAsState(if (pressed) 1f else 0f, if (pressed) Springs.press() else pressSpring(plates().tidal), label = "press")
    return remember(source, depth) { Press(source, depth) }
}

/** 粘连轮廓的网格随屏幕密度走，每个控件各有一份缓存。 */
@Composable
internal fun rememberShape(): FusedShape = plates().let { remember(it) { FusedShape(1.6f * it.unit) } }

/** 按下时的形变：潮汐压扁并向两侧鼓开，经典整体缩小。系统关闭动画时只变暗。 */
internal fun Modifier.sinking(plates: GlassPlates, press: Press, depth: Float = .06f): Modifier = graphicsLayer {
    val d = press.depth
    if (!plates.moving) {
        alpha = 1f - .3f * d
        return@graphicsLayer
    }
    scaleX = 1f + d * if (plates.tidal) .5f * depth else -depth
    scaleY = 1f - d * if (plates.tidal) 1.3f * depth else depth
}

/** Makes the content clickable without a ripple: it sinks by [depth] of its size while pressed and bounces back. */
@Composable
internal fun Modifier.sinks(
    label: String? = null, depth: Float = .06f, enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit,
): Modifier {
    val press = rememberPress()
    return sinking(plates(), press, depth).clickable(press.source, null, enabled = enabled, onClickLabel = label, role = role, onClick = onClick)
}


/* ==================== 开关与滑杆 ==================== */

/**
 * Draws a switch whose knob slides over and, while held, turns into clear glass.
 * Inputs: [change] null when the row around it does the toggling ([SwitchRow]).
 */
@Composable
internal fun GlassSwitch(checked: Boolean, change: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, held: Boolean = false, enabled: Boolean = true) {
    val plates = plates()
    val shape = rememberShape()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val place = animateFloatAsState(if (checked) 1f else 0f, Springs.follow(plates.tidal), label = "switch")
    val swell = animateFloatAsState(if (pressed || held) 1f else 0f, if (pressed || held) Springs.press() else Springs.release(plates.tidal), label = "swell")
    val haptic = LocalHapticFeedback.current
    val click = if (change == null) Modifier else Modifier.toggleable(checked, source, null, enabled, Role.Switch) {
        haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        change(it)
    }
    Box(
        modifier.then(click).size(GlassParts.WIDTH.dp, GlassParts.HEIGHT.dp)
            .graphicsLayer { alpha = (if (enabled) 1f else .4f) * if (plates.moving) 1f else 1f - .3f * swell.value }
            .drawBehind { plates.parts.toggle(native, shape, place.value, if (plates.moving) swell.value.coerceIn(0f, 1.1f) else 0f) },
    )
}

/**
 * Draws a slider over the whole numbers of [range] in steps of [step]; every step passed ticks.
 * 按住时经典的滑块抬起变透明，潮汐从滑块里拉出一滴，上面写着 [spoken]。
 * Inputs: [drag] receives the value under the finger, [commit] the one it is let go on.
 * Notes: 调用处会把手指下的值传回 [value]，所以松手时不能拿它判断有没有改过，只看这次有没有动过。
 */
@Composable
internal fun GlassSlider(value: Int, range: IntRange, step: Int, label: String, spoken: String, drag: (Int) -> Unit, commit: (Int) -> Unit) {
    val plates = plates()
    val shape = rememberShape()
    val haptic = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    var share by remember { mutableFloatStateOf(0f) }
    val swell = animateFloatAsState(if (held) 1f else 0f, if (held) Springs.pop() else Springs.release(plates.tidal), label = "swell")
    val span = (range.last - range.first).toFloat()
    val rest = animateFloatAsState((value - range.first) / span, Springs.follow(plates.tidal), label = "value")
    val pen = with(LocalDensity.current) { 15.5.sp.toPx() }.let { size ->
        remember(size, plates) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                textAlign = Paint.Align.CENTER
                typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    Typeface.create(Typeface.DEFAULT, 600, false)
                } else {
                    Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }
                color = plates.ink
            }
        }
    }
    val dragged by rememberUpdatedState(drag)
    val committed by rememberUpdatedState(commit)
    val current by rememberUpdatedState(value)
    fun at(x: Float, width: Float, knob: Float) = ((x - knob / 2) / (width - knob)).coerceIn(0f, 1f)
    fun valueOf(part: Float) = (range.first + ((part * span) / step).roundToInt() * step).coerceIn(range)
    Box(
        Modifier.fillMaxWidth().height(36.dp)
            .semantics {
                contentDescription = label
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), range.first.toFloat()..range.last.toFloat(), (range.last - range.first) / step - 1)
                setProgress { target ->
                    val next = valueOf((target - range.first) / span)
                    if (next == current) false else true.also { dragged(next); committed(next) }
                }
            }
            .pointerInput(range, step) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val knob = GlassParts.KNOB.dp.toPx()
                    // The knob is grabbed where the finger is; anywhere else on the track it comes to the finger.
                    val start = (current - range.first) / span
                    val grip = down.position.x - (knob / 2 + (size.width - knob) * start)
                    val offset = if (abs(grip) <= knob) grip else 0f
                    var last = current
                    var moved = false
                    fun move(x: Float) {
                        share = at(x - offset, size.width.toFloat(), knob)
                        val next = valueOf(share)
                        if (next != last) {
                            last = next
                            moved = true
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            dragged(next)
                        }
                    }
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (drag != null) {
                        share = start
                        held = true
                        move(drag.position.x)
                        horizontalDrag(drag.id) { change -> change.consume(); move(change.position.x) }
                    } else if (currentEvent.changes.any { it.id == down.id && !it.isConsumed }) {
                        move(down.position.x)
                    }
                    held = false
                    if (moved) committed(last)
                }
            }
            .graphicsLayer { alpha = if (plates.moving) 1f else 1f - .2f * swell.value }
            .drawBehind {
                val lift = if (plates.moving) swell.value.coerceIn(0f, 1.1f) else 0f
                val tag = plates.parts.slider(native, shape, size.width, size.height, if (held) share else rest.value.coerceIn(0f, 1f), lift, pen.measureText(spoken))
                if (tag == null) return@drawBehind
                pen.alpha = (255 * ((lift - .4f) / .6f).coerceIn(0f, 1f)).toInt()
                native.drawText(spoken, tag.centerX, tag.centerY - (pen.ascent() + pen.descent()) / 2, pen)
            },
    )
}

/* ==================== 单选与多选 ==================== */

/** 分段和多选里的字号。 */
@Composable
private fun labelStyle(): TextStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, letterSpacing = 0.sp)

/** 每个标签是否都能在 [room] 里排成一行。按当前字号测量。 */
@Composable
private fun fits(labels: List<String>, room: Dp): Boolean {
    val style = labelStyle().copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val width = with(LocalDensity.current) { room.roundToPx() }
    return width > 0 && labels.all { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= width }
}

/**
 * Draws a segmented choice: a shallow groove with a raised thumb that springs to the chosen label
 * and can be dragged from one to another. 潮汐的滑块移动时变成拖着尾巴的清水滴，停稳后染回颜色。
 */
@Composable
private fun Segments(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    val plates = plates()
    val shape = rememberShape()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val place = remember { Animatable(selected.toFloat()) }
    var held by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(selected)
    val choose by rememberUpdatedState(select)
    LaunchedEffect(selected) { if (!held) place.animateTo(selected.toFloat(), Springs.follow(plates.tidal)) }
    val press = animateFloatAsState(if (held) 1f else 0f, if (held) Springs.press() else Springs.release(plates.tidal), label = "thumb")
    val tail = animateFloatAsState(place.value, spring(1f, 190f), label = "tail")
    /** 滑块有多像清水：按住时全清，潮汐自己滑动时也清一些。 */
    fun clear(): Float = if (!plates.moving) 0f else maxOf(press.value, if (plates.tidal) (abs(place.velocity) * .12f).coerceAtMost(.8f) else 0f).coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(36.dp).selectableGroup()
            .pointerInput(labels.size, plates.tidal) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val seg = size.width / labels.size.toFloat()
                    val from = (down.position.x / seg).toInt().coerceIn(labels.indices)
                    var target = from
                    held = from == current
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> if (from == current) change.consume() }
                    if (drag != null) horizontalDrag(drag.id) { change ->
                        change.consume()
                        val next = (change.position.x / seg).toInt().coerceIn(labels.indices)
                        if (next != target) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        target = next
                        val at = (change.position.x / seg - 0.5f).coerceIn(0f, labels.lastIndex.toFloat())
                        scope.launch { place.snapTo(at) }
                    }
                    val tapped = drag != null || currentEvent.changes.any { it.id == down.id && !it.isConsumed }
                    held = false
                    if (tapped && target != current) {
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        choose(target)
                    } else {
                        scope.launch { place.animateTo(current.toFloat(), Springs.follow(plates.tidal)) }
                    }
                }
            }
            .drawBehind {
                val inset = 3.dp.toPx()
                val seg = (size.width - inset * 2) / labels.size
                plates.parts.groove(native, 0f, 0f, size.width, size.height, if (plates.tidal) size.height / 2 else 10.dp.toPx())
                plates.parts.thumb(
                    native, shape, inset + seg * place.value, inset, seg, size.height - inset * 2, clear(),
                    if (plates.moving) inset + seg * (tail.value + .5f) else inset + seg * (place.value + .5f),
                )
            },
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 3.dp)) {
            labels.forEachIndexed { i, label ->
                val near = (1f - abs(place.value - i)).coerceIn(0f, 1f)
                val chosen = if (plates.tidal) lerp(Color(plates.onAccent), Color(plates.accent), clear()) else Color(plates.accent)
                Box(
                    Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {
                        role = Role.RadioButton
                        this.selected = i == current
                        onClick(label) { choose(i); true }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, maxLines = 1, style = labelStyle(), fontWeight = if (near > 0.5f) FontWeight.SemiBold else FontWeight.Medium,
                        color = lerp(Color(plates.ink).copy(alpha = .86f), chosen, near),
                    )
                }
            }
        }
    }
}

/**
 * Draws a single-choice control over [labels]: a segmented row when every label fits its segment
 * on one line, otherwise capsules that wrap as whole words (longer names, larger fonts).
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun Choice(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (selected in labels.indices && fits(labels, maxWidth / labels.size - SEGMENT_INNER)) {
            Segments(labels, selected, select)
        } else {
            FlowRow(
                Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                labels.forEachIndexed { i, label -> Pill(label, i == selected) { select(i) } }
            }
        }
    }
}

/** 一排可以多选的块，[on] 是已选的下标。潮汐里相邻的已选块连成一片。放不下时换行。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun MultiChoice(labels: List<String>, on: Set<Int>, toggle: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (!fits(labels, (maxWidth - MULTI_GAP * (labels.size - 1)) / labels.size - SEGMENT_INNER)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { i, label -> Pill(label, i in on, Role.Checkbox) { toggle(i) } }
            }
            return@BoxWithConstraints
        }
        val plates = plates()
        val shape = rememberShape()
        val shares = labels.indices.map { i -> animateFloatAsState(if (i in on) 1f else 0f, Springs.follow(plates.tidal), label = "multi") }
        val haptic = LocalHapticFeedback.current
        Row(
            Modifier.fillMaxWidth().height(34.dp).drawBehind { plates.parts.multi(native, shape, size.width, size.height, MULTI_GAP.toPx(), shares.map { it.value }) },
            horizontalArrangement = Arrangement.spacedBy(MULTI_GAP),
        ) {
            labels.forEachIndexed { i, label ->
                val press = rememberPress()
                Box(
                    Modifier.weight(1f).fillMaxHeight().toggleable(i in on, press.source, null, true, Role.Checkbox) {
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        toggle(i)
                    }.sinking(plates, press),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, maxLines = 1, style = labelStyle(), fontWeight = if (i in on) FontWeight.SemiBold else FontWeight.Medium,
                        color = lerp(Color(plates.ink).copy(alpha = .86f), Color(plates.onAccent), shares[i].value.coerceIn(0f, 1f)),
                    )
                }
            }
        }
    }
}

/** The room a segment keeps at the sides of its label, both together. */
private val SEGMENT_INNER = 14.dp
private val MULTI_GAP = 7.dp

/** Draws one capsule of a wrapping choice, filled in the accent colour when it is the chosen one. */
@Composable
internal fun Pill(label: String, on: Boolean, role: Role = Role.RadioButton, select: () -> Unit) {
    val plates = plates()
    val press = rememberPress()
    val lit = animateFloatAsState(if (on) 1f else 0f, Springs.follow(plates.tidal), label = "pill")
    Box(
        Modifier.sinking(plates, press).clickable(press.source, null, role = role, onClick = select).semantics { selected = on }.heightIn(min = 36.dp)
            .drawBehind {
                val share = lit.value.coerceIn(0f, 1f)
                if (share < 1f) plates.parts.groove(native, 0f, 0f, size.width, size.height, corner(plates), .75f * (1f - share))
                if (share > 0f) fill(plates, plates.flow, share)
            }.padding(horizontal = 15.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = labelStyle(), color = lerp(Color(plates.ink), Color(plates.onAccent), lit.value.coerceIn(0f, 1f)))
    }
}

/** 小控件的圆角。潮汐是胶囊，经典是 9 dp 的方块。多行文字时胶囊不会变成大圆。 */
private fun DrawScope.corner(plates: GlassPlates) = if (plates.tidal) minOf(size.height / 2, 22.dp.toPx()) else 9.dp.toPx()

/** 画满整个控件的强调色：潮汐是彩色水滴，经典是平整的色块。 */
private fun DrawScope.fill(plates: GlassPlates, color: Int, opacity: Float = 1f) {
    if (plates.tidal) plates.ball(native, 0f, 0f, size.width, size.height, corner(plates), color, opacity)
    else plates.slab(native, 0f, 0f, size.width, size.height, corner(plates), 1f, color, opacity)
}

/* ==================== 勾选、按钮与输入框 ==================== */

/** 勾选框。经典是小方块，潮汐是彩珠。[change] 为空时由外面的一行负责点击。 */
@Composable
internal fun GlassCheck(checked: Boolean, change: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val plates = plates()
    val on = animateFloatAsState(if (checked) 1f else 0f, Springs.pop(), label = "check")
    val click = if (change == null) Modifier else Modifier.toggleable(checked, remember { MutableInteractionSource() }, null, enabled, Role.Checkbox, change)
    Box(
        modifier.then(click).size(if (change == null) 24.dp else 40.dp).graphicsLayer { alpha = if (enabled) 1f else .4f }.padding(if (change == null) 0.dp else 8.dp).drawBehind {
            val share = on.value.coerceIn(0f, 1f)
            if (plates.tidal) return@drawBehind plates.parts.radio(native, size.width, share)
            if (share < 1f) plates.parts.groove(native, 1.dp.toPx(), 1.dp.toPx(), size.width - 2.dp.toPx(), size.height - 2.dp.toPx(), 6.dp.toPx(), 1f - share)
            if (share > 0f) plates.slab(native, 1.dp.toPx(), 1.dp.toPx(), size.width - 2.dp.toPx(), size.height - 2.dp.toPx(), 6.dp.toPx(), 1f, plates.accent, share)
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_set_check), null,
            Modifier.size(16.dp).graphicsLayer { alpha = on.value.coerceIn(0f, 1f); scaleX = .5f + .5f * on.value; scaleY = scaleX }, tint = Color(plates.onAccent),
        )
    }
}

/** How a [PillButton] looks: tinted, filled in the accent colour, or in the warning colour. */
internal enum class ButtonTone { TINTED, FILLED, DANGER }

/** 画一个会压下去的按钮。潮汐是一滴带色的水，按下变清。经典是一块小玻璃板。 */
@Composable
internal fun PillButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tone: ButtonTone = ButtonTone.TINTED,
    content: @Composable RowScope.() -> Unit,
) {
    val plates = plates()
    val press = rememberPress()
    val shape = rememberShape()
    val color = if (tone == ButtonTone.DANGER) plates.danger else if (tone == ButtonTone.FILLED) plates.flow else plates.accent
    Row(
        modifier.sinking(plates, press).clickable(press.source, null, enabled, role = Role.Button, onClick = onClick).heightIn(min = 40.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .drawBehind {
                val d = press.depth.coerceIn(0f, 1f)
                when {
                    tone == ButtonTone.FILLED -> fill(plates, color, 1f - .25f * d)
                    plates.tidal -> listOf(Drop(0f, 0f, size.width, size.height, corner(plates))).let { drops ->
                        plates.water(native, shape.of(drops, plates.unit), drops, .4f * d, color, if (plates.dark) .26f else .17f)
                    }
                    else -> plates.slab(native, 0f, 0f, size.width, size.height, corner(plates), (if (plates.dark) .22f else .13f) + .1f * d, color)
                }
            }.padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        val ink = if (tone == ButtonTone.FILLED) Color(plates.onAccent) else Color(color)
        CompositionLocalProvider(LocalContentColor provides ink, LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) {
            content()
        }
    }
}

/** Draws a text button without a box, in the accent colour, that sinks under the finger. */
@Composable
internal fun PlainButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.sinks(depth = .08f, enabled = enabled, onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 9.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Color(plates().accent), LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        ) { content() }
    }
}

/** 输入框：一道浅槽，字写在槽里。[label] 在槽的上面，[supportingText] 在下面，出错时都用警告色。 */
@Composable
internal fun SoftField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    label: @Composable (() -> Unit)? = null, placeholder: @Composable (() -> Unit)? = null, supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false, visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
) {
    val plates = plates()
    val source = remember { MutableInteractionSource() }
    val ink = Color(plates.ink)
    val quiet = if (isError) Color(plates.danger) else MaterialTheme.colorScheme.onSurfaceVariant
    val text = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, color = ink)
    BasicTextField(
        value, onValueChange, modifier.graphicsLayer { alpha = if (enabled) 1f else .5f }, enabled = enabled, textStyle = text,
        cursorBrush = SolidColor(Color(plates.accent)), visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, minLines = minLines, maxLines = maxLines, interactionSource = source,
    ) { field ->
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (label != null) Tinted(quiet) { label() }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 38.dp).drawBehind {
                    plates.parts.groove(native, 0f, 0f, size.width, size.height, if (plates.tidal) minOf(size.height / 2, 19.dp.toPx()) else 8.dp.toPx(), .8f)
                }.padding(horizontal = if (plates.tidal) 14.dp else 11.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty() && placeholder != null) CompositionLocalProvider(LocalContentColor provides ink.copy(alpha = .45f), LocalTextStyle provides text.copy(color = Color.Unspecified)) { placeholder() }
                field()
            }
            if (supportingText != null) Tinted(quiet) { supportingText() }
        }
    }
}

/** 输入框上下的小字。 */
@Composable
private fun Tinted(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, LocalTextStyle provides MaterialTheme.typography.bodySmall, content = content)
