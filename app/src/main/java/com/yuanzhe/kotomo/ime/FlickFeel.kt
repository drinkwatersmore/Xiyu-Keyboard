/**
 * [INPUT]: 接收手指上下滑的行程（以手势阈值为 1）、是否正好换字、时刻和用户选的力度。
 * [OUTPUT]: FlickFeel 算出滑动途中每一下震动，以及松手后水滴缩回时的一串。
 * [POS]: KeyboardView 在字母键上下滑时调用，DeleteBuzzer 播放。不参与手势判定。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * 让字母键上的滑动像拨过一排刻度：每走一格轻震一下，离键越远越重，换字的一下最重。
 * 往回滑时经过同样的刻度，震动逐格变轻。
 * Notes: 主线程。手指停在两格之间抖动不会连着震，因为要走满一格才算。
 */
internal class FlickFeel {
    /** 上一次震动时在第几格，向下为负。 */
    private var notch = 0
    private var last = 0L

    /** 手指重新按下。 */
    fun start() {
        notch = 0
        last = 0L
    }

    /**
     * 手指滑到 [pull]。[turned] 表示这一刻正好换了字，它总会震。
     * Returns: 现在要震的一下，没有走满一格或离上一下太近时为 null。
     */
    fun move(pull: Float, turned: Boolean, now: Long, power: Float): Pulse? {
        val at = pull.coerceIn(-REACH, REACH) / STEP
        val moved = abs(at - notch) >= 1f - SLACK
        if (moved) notch = (if (at > notch) floor(at + SLACK) else ceil(at - SLACK)).toInt()
        if (turned) {
            last = now
            return Pulse(0, (power * TURN).coerceAtMost(1f), TURN_MS)
        }
        if (!moved || abs(notch) < FIRST || now - last < SPACE_MS) return null
        last = now
        return Pulse(0, (power * (LIGHT + HEAVY * abs(notch) * STEP / REACH)).coerceAtMost(1f), TICK_MS)
    }

    /** 松手后水滴缩回键里的一串：先等它拉长，再随缩回的快慢震三下，一下比一下轻。只有潮汐有这段动画。 */
    fun settle(power: Float): List<Pulse> {
        var free = 0
        return SETTLE.map { (at, share) ->
            val start = (KeyMotion.DEW_STRETCH_MS + (KeyMotion.DEW_RETURN_MS - KeyMotion.DEW_STRETCH_MS) * at).toInt()
            Pulse(start - free, (power * share).coerceAtMost(1f), TICK_MS).also { free = start + TICK_MS }
        }
    }

    private companion object {
        /** 一格有多长，以手势阈值为 1。 */
        const val STEP = .2f
        /** 预览跟手只到这里，再远不再震。 */
        const val REACH = 1.4f
        /** 从第几格开始震。更近的是普通点按时的手抖。 */
        const val FIRST = 2
        /** 抵消浮点误差，刚好走满一格也算。 */
        const val SLACK = .001f
        /** 两下之间至少隔这么久，马达才分得开。 */
        const val SPACE_MS = 16L
        const val TICK_MS = 20
        const val TURN_MS = 20
        const val LIGHT = .55f
        const val HEAVY = .65f
        const val TURN = 1.2f
        /** 缩回走到哪里震一下，和它的力度。 */
        val SETTLE = listOf(.33f to .62f, .5f to .45f, .71f to .30f)
    }
}
