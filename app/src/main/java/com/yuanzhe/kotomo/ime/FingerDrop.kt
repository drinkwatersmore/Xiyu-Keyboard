/**
 * [INPUT]: 接收手指按下、横移和抬起的时刻与位置，单位是格和毫秒。走法依赖设置标签栏的 TabTrack。
 * [OUTPUT]: FingerDrop 给出手指下那颗清水滴的头、尾、晃动、漏下的小水滴，以及融进膜里的程度。Melt 是融化的快慢。
 * [POS]: 潮汐工具栏长按滑动的运动，ToolbarGlass 独占。只算数，不画。经典玻璃用 ToolLens。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.ui.platform.AndroidUiDispatcher
import com.yuanzhe.kotomo.settings.Leak
import com.yuanzhe.kotomo.settings.TabTrack
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren

/*
 * 按下时冒出一颗水滴，滑动时像标签栏的彩珠一样被图标粘住、拉长、弹过去。
 * 手指停下，它滑到图标正中，贴上外面的膜，化进去；再滑动时又从膜里冒出来。
 * 松手也是化进去，从不缩小。
 */
/** The clear drop under a finger that slides along the Tidal toolbar. Main thread only. */
internal class FingerDrop {
    private val scope by lazy { CoroutineScope(AndroidUiDispatcher.Main) }
    private val melting = Melt()
    private var track: TabTrack? = null
    private var last = 0
    private var anchor = 0f
    private var resting = false
    private var start = 0L
    private var clock = 0L

    /** 水滴还看得见。松手后要等它化完。 */
    var visible = false
        private set

    /** 手指还按着。 */
    var held = false
        private set

    /** 头和尾在哪，单位是格。 */
    var x = 0f
        private set
    var tail = 0f
        private set

    /** 刚按下时从 0 冒到 1。 */
    var show = 0f
        private set

    /** 0 是一颗独立的水滴，1 是完全化进膜里。 */
    val melt get() = melting.at
    val wobble get() = track?.wobble ?: 0f
    val leaks: List<Leak> get() = track?.leaks.orEmpty()

    /** 手指按在第 [slot] 格，最后一格是 [last]。 */
    fun down(slot: Int, last: Int, now: Long) {
        clear()
        track = TabTrack(slot, last, scope)
        this.last = last
        x = slot.toFloat()
        tail = x
        anchor = x
        resting = false
        start = now
        clock = now
        show = 0f
        visible = true
        held = true
        melting.start(now)
    }

    /** 手指横移到 [place]。比 [SLOP] 还小的抖动算没动。Returns: 碰上了一个图标，该轻震一下。 */
    fun move(place: Float, now: Long, motion: Boolean): Boolean {
        val track = track ?: return false
        if (!held || abs(place - anchor) < SLOP) return false
        anchor = place
        resting = false
        melting.stir(now)
        return track.follow(place, water = true, motion = motion)
    }

    /** 手指抬起。水滴就近停到图标上化开。 */
    fun up(motion: Boolean) {
        if (!held) return
        held = false
        rest(motion)
    }

    private fun rest(motion: Boolean) {
        resting = true
        track?.go(anchor.roundToInt().coerceIn(0, last), water = true, motion = motion)
    }

    /** 推进到 [now]。Returns: 是否还需要下一帧。按住不动、已经化开之后不需要。 */
    fun advance(now: Long, motion: Boolean): Boolean {
        val track = track ?: return false
        val dt = (now - clock).coerceIn(0L, 40L) / 1000f
        clock = now
        show = if (motion) ((now - start) / OPEN_MS).coerceIn(0f, 1f) else 1f
        melting.advance(now, motion, held)
        if (melt > 0f && !resting) rest(motion)
        if (motion) {
            x += (track.place - x) * (1f - exp(-HEAD * dt))
            tail += (track.anchor - tail) * (1f - exp(-TAIL * dt))
            tail = tail.coerceIn(x - 1f, x + 1f)
        } else {
            x = track.place
            tail = x
        }
        if (!held && melt >= 1f) visible = false
        val busy = track.busy
        if (!visible && !busy) clear()
        return busy || visible && motion && (melt < 1f || show < 1f || abs(track.place - x) > NEAR || abs(x - tail) > NEAR)
    }

    /** 立即收走，不演完。 */
    fun clear() {
        if (track != null) scope.coroutineContext.cancelChildren()
        track = null
        visible = false
        held = false
    }

    private companion object {
        /** 手指挪动不到这么多格算停着。 */
        const val SLOP = .04f

        /** 头追手指、尾追头的快慢，每秒。 */
        const val HEAD = 55f
        const val TAIL = 18f

        /** 差不到这么多格就算到了。 */
        const val NEAR = .004f
        const val OPEN_MS = 80f
    }
}

/** 水滴化进膜里的进度。手指停下片刻后开始，再动时很快退回来。 */
internal class Melt {
    /** 0 是一颗独立的水滴，1 是完全化开。 */
    var at = 0f
        private set
    private var stirred = 0L
    private var clock = 0L

    fun start(now: Long) {
        at = 0f
        stirred = now
        clock = now
    }

    /** 手指刚动过。 */
    fun stir(now: Long) { stirred = now }

    /** 推进到 [now]。[held] 时要停够 [STILL_MS] 才化，松手后立即化。[motion] 为 false 时按住不化，松手就没了。 */
    fun advance(now: Long, motion: Boolean, held: Boolean) {
        val dt = (now - clock).coerceIn(0L, 40L).toFloat()
        clock = now
        at = when {
            !motion -> if (held) 0f else 1f
            !held -> at + dt / LIFT_MS
            now - stirred >= STILL_MS -> at + dt / SINK_MS
            else -> at - dt / RISE_MS
        }.coerceIn(0f, 1f)
    }

    private companion object {
        const val STILL_MS = 90L

        /** 停下后化开、松手后化开、再动时冒出来，各用多久。 */
        const val SINK_MS = 360f
        const val LIFT_MS = 210f
        const val RISE_MS = 110f
    }
}