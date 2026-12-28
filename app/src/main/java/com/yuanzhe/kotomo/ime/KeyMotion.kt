/**
 * [INPUT]: 接收潮汐玻璃标记、按键中心、横向落点和单调时钟毫秒值。
 * [OUTPUT]: KeyMotion 提供按压深度和下一帧需求，潮汐松手后先拉长再缩回。ChoiceMotion 计算选单的展开和镜片位置。
 * [POS]: KeyboardView 与 PopupLayer 仅使用几何状态，状态不含字符或按键动作。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

/** 给当前按键和刚松开的按键分别计时。复用固定数量的槽位。 */
internal class KeyMotion(private val dew: Boolean = false) {
    /** 一个位置的一次按压。松手后保留到回弹结束。[depth] 为 1 时压到底，为负时拉长。 */
    class Pulse {
        var x = 0f
        var y = 0f
        var start = 0L
        var release = 0L
        var depth = 0f
        /** 松手后回弹走完了多少，按住时为 0。空格的水波按它往外走。 */
        var travel = 0f
        var touch = .5f
        var active = false
    }

    private val pressMs = if (dew) DEW_PRESS_MS else 50L
    private val returnMs = if (dew) DEW_RETURN_MS else 190L
    private val slots = Array(5) { Pulse() }
    private var held: Pulse? = null

    /** 重新按同一位置时覆盖旧回弹。高速滑动时优先替换最早的一次。 */
    fun down(x: Float, y: Float, now: Long, touch: Float = .5f) {
        up(now)
        val slot = slots.firstOrNull { it.active && it.x == x && it.y == y }
            ?: slots.firstOrNull { !it.active } ?: slots.minBy { it.start }
        slot.x = x
        slot.y = y
        slot.start = now
        slot.touch = if (dew) touch.coerceIn(0f, 1f) else .5f
        slot.depth = 0f
        slot.active = true
        held = slot
    }

    /** 轻点也画完下沉阶段，不延迟输入事件。 */
    fun up(now: Long) {
        val slot = held ?: return
        slot.release = maxOf(now, slot.start + pressMs)
        held = null
    }

    /** 每帧计算一次深度。长按稳定后停止申请帧，松手时由触摸事件唤醒。 */
    fun advance(now: Long): Boolean {
        var next = false
        for (slot in slots) {
            if (!slot.active) continue
            val age = now - slot.start
            val elapsed = now - slot.release
            slot.travel = if (slot === held || age < pressMs) 0f else (elapsed / returnMs.toFloat()).coerceIn(0f, 1f)
            slot.depth = when {
                age < pressMs -> {
                    next = true
                    val t = age.coerceAtLeast(0) / pressMs.toFloat()
                    if (dew) smooth(t) else 1f - (1f - t) * (1f - t)
                }
                slot === held -> 1f
                elapsed < returnMs -> {
                    next = true
                    if (dew) dewReturn(elapsed) else (elapsed / returnMs.toFloat()).let { t -> (1f - t) * (1f - t) * (1f - REBOUND * t) }
                }
                else -> {
                    slot.active = false
                    0f
                }
            }
        }
        return next
    }

    /** 用中心坐标关联重排后的同位置键帽，不保存按键内容。 */
    fun at(x: Float, y: Float): Pulse? = slots.firstOrNull { it.active && it.x == x && it.y == y }

    /** 未按压的位置保持原尺寸。 */
    fun depth(x: Float, y: Float): Float = at(x, y)?.depth ?: 0f

    /** 窗口移除或系统关闭动效时清空所有按压。 */
    fun clear() {
        held = null
        for (slot in slots) slot.active = false
    }

    companion object {
        /** 背景流动的快慢，从 1 到 0。停手 8 秒后慢下来，12 秒后停住，不靠减少帧数来省电。 */
        fun flow(idleMs: Long): Float = 1f - smooth((idleMs - 8_000L) / 4_000f)

        private const val REBOUND = 4f

        /** 潮汐：压扁、松手拉长、慢慢缩回各用多久。键帽和预览水滴共用。 */
        const val DEW_PRESS_MS = 76L
        const val DEW_STRETCH_MS = 80L
        const val DEW_RETURN_MS = 370L
        /** 拉到最长时的深度。 */
        const val DEW_STRETCH = .75f

        /** 两端速度为零的过渡。 */
        fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

        /** 潮汐松手后的深度：从压到底滑到拉长，再慢慢回到原样。两段相接处速度为零。 */
        fun dewReturn(elapsed: Long): Float =
            if (elapsed < DEW_STRETCH_MS) 1f - (1f + DEW_STRETCH) * smooth(elapsed / DEW_STRETCH_MS.toFloat())
            else -DEW_STRETCH * (1f - smooth((elapsed - DEW_STRETCH_MS) / (DEW_RETURN_MS - DEW_STRETCH_MS).toFloat()))
    }
}

/** 长按选单的几何状态。选中序号始终由 PopupLayer 判定，不等待动画。 */
internal class ChoiceMotion {
    private var opened = 0L
    private var moved = 0L
    private var closed = -1L
    private var drift = 0f
    private var pull = 0f
    private var lastFinger = 0f
    private var target = 0f
    var center = 0f
        private set
    var stretch = 0f
        private set
    /** 选单从预览水滴展开到全长的进度。 */
    var grow = 1f
        private set
    var opacity = 1f
        private set
    val closing get() = closed >= 0

    /** 首帧已能辨认字符。打开新选单时清除上次滑动。 */
    fun open(index: Int, now: Long) {
        opened = now
        moved = now
        target = index + .5f
        center = target
        lastFinger = target
        pull = 0f
        drift = 0f
        closed = -1L
    }

    /** 以一格为单位跟手。跨格时保留一小段回弹，不让高亮停在错误字符上。 */
    fun move(index: Int, finger: Float, now: Long) {
        val next = index + .5f
        val delta = (finger - next).coerceIn(-.5f, .5f)
        // 格中心附近减小颤动。格线两侧使用同一位置，快速跨格也不跳回原处。
        drift = delta * (.68f + .64f * kotlin.math.abs(delta))
        val speed = kotlin.math.abs(finger - lastFinger) * 16f / (now - moved).coerceAtLeast(8L)
        pull = (kotlin.math.abs(drift) + minOf(.21f, speed * .32f)).coerceAtMost(.56f)
        lastFinger = finger
        target = next
        moved = now
    }

    /** 关闭只收回选单外形。取消手势则直接移除。 */
    fun close(now: Long, animate: Boolean) {
        closed = if (animate) now else -1L
        drift = 0f
        pull = 0f
    }

    /** 无手势后停止申请绘制，不持有选项文字。 */
    fun advance(now: Long, animate: Boolean): Boolean {
        val rest = if (animate) (1f - (now - moved) / 138f).coerceIn(0f, 1f) else 0f
        val settle = rest * rest * (3f - 2f * rest)
        val rise = if (animate) (1f - (now - opened) / 170f).coerceIn(0f, 1f) else 0f
        val exit = if (!closing) 0f else if (animate) ((now - closed) / 140f).coerceIn(0f, 1f) else 1f
        center = target + drift * settle
        stretch = pull * settle
        // 展开到头时略微多出一点再收回，关闭时缩回键里。
        grow = (1f - rise * rise * (2.2f * rise - 1.2f)) * (1f - .8f * exit * exit)
        opacity = 1f - exit
        if (exit == 1f) closed = -1L
        return closing || (exit == 0f && (rise > 0f || stretch > 0f))
    }
}
