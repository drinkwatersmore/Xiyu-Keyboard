/**
 * [INPUT]: 依赖 GlassPlates 的材质、FusedShape 的轮廓与 Compose 手势。
 * [OUTPUT]: GlassChips 提供一排单选标签，点选或按住滑动都能换。TextChips 是只放文字的写法。
 * [POS]: 剪贴板分类、翻译语言、语音语言、表情分类和变形页共用。选中项由调用方保存。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 一排文字标签。字放不下时缩小，不截断。 */
@Composable
internal fun TextChips(names: List<String>, chosen: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier, tall: Dp = 36.dp, usable: (Int) -> Boolean = { true }) =
    GlassChips(names, chosen, onPick, modifier, tall, usable = usable) { i, ink, on ->
        Text(
            names[i], Modifier.padding(horizontal = 5.dp), color = ink, maxLines = 1, softWrap = false, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp),
        )
    }

/**
 * 画一排等宽的单选标签。经典是一条分格的板，选中格带下划线。潮汐是一串水滴，彩珠在水滴之间流动。
 * [names] 供读屏念出，[chip] 用给出的字色画每个标签。[usable] 为假的标签变淡，不能选。
 * [bare] 时不画底，由外层的玻璃衬着。此时标签窄，彩珠是一颗半透明的圆，让彩色表情看得清。
 */
@Composable
internal fun GlassChips(
    names: List<String>, chosen: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier, tall: Dp = 36.dp, bare: Boolean = false, usable: (Int) -> Boolean = { true },
    chip: @Composable (index: Int, ink: Color, chosen: Boolean) -> Unit,
) {
    val plates = plates()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val base = remember(plates) { FusedShape(1.7f * plates.unit) }
    val lens = remember(plates) { FusedShape(1.5f * plates.unit) }
    // 头快尾慢，彩珠移动时自然拉长。
    val head = remember { Animatable(chosen.toFloat()) }
    val tail = remember { Animatable(chosen.toFloat()) }
    var held by remember { mutableStateOf(false) }
    val lift = animateFloatAsState(if (held) 1f else 0f, if (held) spring(1f, 1500f) else pressSpring(plates.tidal), label = "chip")
    val current by rememberUpdatedState(chosen)
    val pick by rememberUpdatedState(onPick)
    suspend fun settle(to: Int) {
        if (!ValueAnimator.areAnimatorsEnabled()) { head.snapTo(to.toFloat()); tail.snapTo(to.toFloat()); return }
        scope.launch { tail.animateTo(to.toFloat(), if (plates.tidal) spring(.86f, 260f) else spring(.8f, 900f)) }
        head.animateTo(to.toFloat(), if (plates.tidal) spring(.74f, 620f) else spring(.8f, 900f))
    }
    LaunchedEffect(chosen) { if (!held && chosen >= 0) settle(chosen) }
    Row(
        modifier.height(tall).selectableGroup().pointerInput(names.size) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val slot = size.width / names.size.toFloat()
                fun at(x: Float) = (x / slot).toInt().coerceIn(names.indices)
                var target = at(down.position.x)
                held = target == current && KeyboardColors.pressHighlight
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> if (target == current) change.consume() }
                if (drag != null) horizontalDrag(drag.id) { change ->
                    change.consume()
                    val next = at(change.position.x)
                    if (next != target) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    target = next
                    val place = (change.position.x / slot - .5f).coerceIn(0f, names.lastIndex.toFloat())
                    scope.launch { head.snapTo(place) }
                    scope.launch { tail.animateTo(place, spring(1f, 300f)) }
                }
                val done = drag != null || currentEvent.changes.any { it.id == down.id && !it.isConsumed }
                held = false
                if (done && target != current && usable(target)) pick(target) else if (current >= 0) scope.launch { settle(current) }
            }
        }.drawBehind {
            val canvas = drawContext.canvas.nativeCanvas
            val u = plates.unit
            val h = size.height
            val slot = size.width / names.size
            val up = lift.value
            val from = minOf(head.value, tail.value)
            val to = maxOf(head.value, tail.value)
            if (bare) Unit
            else if (plates.tidal) {
                val drops = List(names.size) { i ->
                    val x0 = i * slot + if (i == 0) 0f else 2f * u
                    val x1 = (i + 1) * slot - if (i == names.lastIndex) 0f else 2f * u
                    // 手指横跨两颗时，下面两颗合成一颗。
                    val merge = if (up > 0f) (1f - abs((from + to) / 2 - i - .5f) * 2).coerceAtLeast(0f) * up else 0f
                    Drop(x0, 0f, x1 - x0 + slot * .3f * merge, h, h / 2)
                }
                plates.water(canvas, base.of(drops, 22f * u), drops)
            } else {
                plates.slab(canvas, 0f, 0f, size.width, h, 10f * u)
                for (i in 1 until names.size) if (abs(head.value + .5f - i) > .8f) plates.rule(canvas, i * slot, 9f * u, 0f, h - 18f * u)
            }
            if (chosen < 0) return@drawBehind
            if (up < 1f) {
                val x = from * slot + u
                val w = (to - from + 1f) * slot - 2f * u
                val clear = (1f - up).coerceIn(0f, 1f)
                if (plates.tidal && bare) (h - 2f * u).let { b -> plates.ball(canvas, x + slot / 2 - u - b / 2, u, w - slot + 2f * u + b, b, b / 2, plates.flow, clear * .55f) }
                else if (plates.tidal) plates.ball(canvas, x, -2f * u, w, h + 4f * u, h / 2 + 2f * u, plates.flow, clear)
                else plates.mark(canvas, x, 3.5f * u, w, h - 7f * u, opacity = clear)
            }
            if (up > 0f) {
                // 窄标签的镜片至少和它一样高，不挤成竖条。
                val grow = 5f * u * up + if (bare) maxOf(0f, (h - slot) / 2) else 0f
                val x = head.value * slot - grow
                val shown = up.coerceIn(0f, 1f)
                if (plates.tidal) {
                    val hh = h + 11f * u * up
                    val drops = ArrayList<Drop>(2)
                    drops += Drop(x, h / 2 - hh / 2, slot + 2 * grow, hh, hh / 2)
                    if (abs(head.value - tail.value) > .12f) (h - 8f * u).let { b -> drops += Drop(tail.value * slot + slot * .15f, h / 2 - b / 2, slot * .7f, b, b / 2, 44f * u) }
                    plates.water(canvas, lens.of(drops, u), drops, .85f, strength = .3f, opacity = shown, lit = 1)
                } else plates.slab(canvas, x, -4f * u * up, slot + 2 * grow, h + 8f * u * up, 11f * u, if (plates.dark) .2f else .56f, opacity = shown, lift = 3f)
            }
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        names.forEachIndexed { i, name ->
            val on = i == chosen
            Box(
                Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {
                    role = Role.Tab
                    selected = on
                    contentDescription = name
                    onClick { pick(i); true }
                },
                contentAlignment = Alignment.Center,
            ) { chip(i, if (!usable(i)) Color(plates.ink).copy(alpha = .35f) else if (!on) Color(plates.ink) else if (held && plates.tidal) Color(plates.accent) else faceInk(Face.CHOSEN), on) }
        }
    }
}
