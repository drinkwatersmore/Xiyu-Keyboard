/**
 * [INPUT]: 依赖 Compose 的 Animatable，以及 GlassControls 的 Springs。
 * [OUTPUT]: TabTrack 给出选中的水珠在哪一格、尾巴粘在哪、晃动多少和漏下的水滴 Leak。hold、release、cling、between、crossed 是其中的算法。
 * [POS]: 设置的标签栏和键盘的工具栏共用的运动。点按与拖动都只告诉它目的地或手指的位置，TabBar 和 ToolbarGlass 照这里的数画。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * 水珠有一个不受阻的位置：拖动时是手指，点按时先慢后快地走向目的地。
 * 画出来的头被途经的格子挂住，靠近正中时几乎不动，离开半格时追上来。
 * 尾巴粘在上一次碰到的格子上，头快到下一格才松开，水珠因此先被拉长，再弹过去。
 * 位置的单位都是格，可以在两格之间。经典玻璃和关闭动画时没有这些阻力。
 */
/** Moves the chosen tab's lens along the tabs 0 to [last]. Runs on the main thread, its animations in [scope]. */
@Stable
internal class TabTrack(start: Int, private val last: Int, private val scope: CoroutineScope) {
    private val free = Animatable(start.toFloat())
    private val shake = Animatable(0f)
    /** 会挂住水珠的格子。停稳后没有。 */
    private var snags by mutableStateOf(IntRange.EMPTY)
    /** 尾巴粘在哪一格。 */
    private var stuck by mutableIntStateOf(start)
    private var trip: Job? = null
    private var goal = start
    private var before = start.toFloat()

    /** 每一格漏下的水滴。 */
    val leaks = List(last + 1) { Leak() }

    /** 水珠的头在哪。 */
    val place get() = hold(free.value, snags, GRIP)

    /** 尾巴想去的地方。 */
    val anchor get() = cling(free.value, stuck)

    /** 碰到一格后的晃动：正数是横向挤扁、纵向鼓起。 */
    val wobble get() = shake.value

    /** 水珠、晃动或漏下的水滴还在动。 */
    val busy get() = trip?.isActive == true || shake.isRunning || leaks.any { it.age < 1f }

    /** 走到第 [to] 格。已经在去那一格的路上时不重新开始。[water] 是潮汐，[motion] 为 false 时直接到位。 */
    fun go(to: Int, water: Boolean, motion: Boolean) {
        if (trip?.isActive == true && goal == to) return
        trip?.cancel()
        goal = to
        val from = place
        var speed = free.velocity
        trip = scope.launch {
            val stops = if (water && motion) between(from, to) else IntRange.EMPTY
            if (stops != snags) {
                free.snapTo(release(from, stops, GRIP))
                snags = stops
                before = free.value
            }
            if (!motion) {
                free.snapTo(to.toFloat())
                before = free.value
                return@launch
            }
            val way = sign(to - free.value)
            val far = abs(to - free.value)
            if (water && far > .6f) {
                free.animateTo(free.value + way * minOf(.5f, far - .5f), tween(PULL_MS, easing = PULL)) { pass(value) }
                val near = to - way * .5f
                val left = abs(near - free.value)
                if (left > .01f) free.animateTo(near, tween((left * PASS_MS).coerceAtMost(LONGEST_PASS).roundToInt(), easing = LinearEasing)) { pass(value) }
                speed = way * SPEED
            }
            free.animateTo(to.toFloat(), Springs.follow(water), speed) { pass(value) }
            snags = IntRange.EMPTY
            stuck = to
        }
    }

    /** 跟着手指到 [to]。Returns: 水珠正好碰上一格，该轻震一下。 */
    fun follow(to: Float, water: Boolean, motion: Boolean): Boolean {
        trip?.cancel()
        val sticky = water && motion
        // 有阻力时在挂住的一刻震，否则在换格的一刻震。
        val touched = crossed(before, to, if (sticky) -TOUCH else -.5f, last).isNotEmpty()
        snags = if (sticky) 1 until last else IntRange.EMPTY
        scope.launch { free.snapTo(to) }
        if (sticky) pass(to) else before = to
        return touched
    }

    /** 看这一步碰上了哪一格、从哪一格挣脱。 */
    private fun pass(now: Float) {
        val way = sign(now - before)
        crossed(before, now, -TOUCH, last).lastOrNull()?.let { tab ->
            if (tab in snags) stuck = tab
            scope.launch { shake.animateTo(0f, spring(.42f, 520f), if (tab in snags) HIT else LAND) }
        }
        // 落在目的地时，头到了正中尾巴才松开。
        crossed(before, now, 0f, last).lastOrNull()?.let { stuck = it }
        crossed(before, now, LET_GO, last).forEach { tab -> if (tab in snags) scope.launch { leaks[tab].drip(way) } }
        before = now
    }

    private companion object {
        /** 头被挂住的程度，越大越久。 */
        const val GRIP = 2.6f

        /** 离一格正中这么近算碰上，走出这么远时尾巴松开，漏下水滴。 */
        const val TOUCH = .16f
        const val LET_GO = .62f

        /** 从原来的一格拉开用多久，之后每过一格用多久，单位毫秒。 */
        const val PULL_MS = 130
        const val PASS_MS = 185f

        /** 一路上最多用这么久。工具栏的格子多，也不拖沓。 */
        const val LONGEST_PASS = 420f
        val PULL = CubicBezierEasing(.6f, 0f, 1f, 1f)

        /** 落向目的地的速度，每秒多少格。 */
        const val SPEED = 8.5f

        /** 被途经的一格挡住，和落在目的地，各晃多大。 */
        const val HIT = 42f
        const val LAND = 24f
    }
}

/** 一格漏下的水滴。[age] 从刚离开水珠的 0 到缩没的 1，[way] 是水珠离开的方向。 */
internal class Leak {
    private val life = Animatable(1f)
    var way = 1f
        private set
    val age get() = life.value

    suspend fun drip(way: Float) {
        this.way = way
        life.snapTo(0f)
        life.animateTo(1f, tween(DRIP_MS, easing = LinearEasing))
    }

    private companion object {
        const val DRIP_MS = 1000
    }
}

/** 不受阻的位置 [at] 被 [tabs] 挂住后画在哪。正中附近几乎不动，离开半格时正好追上。[grip] 越大粘得越久。 */
internal fun hold(at: Float, tabs: IntRange, grip: Float): Float {
    val tab = at.roundToInt()
    return if (tab in tabs) tab + bend(at - tab, grip) else at
}

/** [hold] 的反算：画在 [place] 时，不受阻的位置在哪。 */
internal fun release(place: Float, tabs: IntRange, grip: Float): Float = hold(place, tabs, 1 / grip)

/** 不受阻的位置是 [at] 时，粘在第 [tab] 格的尾巴在哪。走出大半格还几乎不动，走满一格时松开跟上。 */
internal fun cling(at: Float, tab: Int): Float = tab + sign(at - tab) * abs(at - tab).coerceAtMost(1f).pow(9)

private fun bend(off: Float, power: Float) = sign(off) * .5f * (2 * abs(off)).coerceAtMost(1f).pow(power)

/** 从 [from] 到 [to] 途经的格子。不含目的地，也不含此刻就停在上面的一格。 */
internal fun between(from: Float, to: Int): IntRange =
    if (to > from) floor(from + .3f).toInt() + 1 until to else to + 1..ceil(from - .3f).toInt() - 1

/** 从 [from] 走到 [to]，依次越过了 0 到 [last] 中哪些格的标记。标记在走过正中以后 [lead] 处，负数是走到正中之前。 */
internal fun crossed(from: Float, to: Float, lead: Float, last: Int): List<Int> {
    val way = sign(to - from)
    if (way == 0f) return emptyList()
    val tabs = if (way > 0) 0..last else last downTo 0
    return tabs.filter { ((it + way * lead) - from) * way > 0f && (to - (it + way * lead)) * way >= 0f }
}