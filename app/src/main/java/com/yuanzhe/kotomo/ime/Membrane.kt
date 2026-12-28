/**
 * [INPUT]: 接收膜的位置、里面的水珠把它顶起的几处 Bulge，以及单调时钟。单位是像素和毫秒。
 * [OUTPUT]: Membrane 给出膜上每一处此刻鼓出或凹进多少。Bulge 是膜搭在一颗拉长的水珠上的形状。
 * [POS]: 标签栏和键盘工具栏外轮廓的运动。它不画，Fusion 与设置页的着色器照它推动轮廓。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos

/*
 * 膜是一排互相牵着的点。水珠在的地方，点被它从里面顶住，不会陷进去；
 * 水珠走后，点被拉回原位，冲过头再弹回来，抖动沿着膜向两边传开。
 * 相邻两点之间用三次样条连接，轮廓处处光滑。
 */
/** The elastic outline around a row of drops. One per bar; main thread only. */
@Stable
internal class Membrane {
    /** 每个点沿法线向外的位移，负数是凹进去。 */
    val wave = FloatArray(NODES)
    private val speed = FloatArray(NODES)
    private val goal = FloatArray(NODES)
    private val lag = FloatArray(NODES)
    private var clock = -1L

    /** 第一个点的横坐标，和相邻两点的距离。 */
    var from = 0f
        private set
    var gap = 1f
        private set

    /** 膜的中线和半高，上沿与下沿各跟着动多少。 */
    var middle = 0f
        private set
    var half = 1f
        private set
    var upper = 1f
        private set
    var lower = 1f
        private set

    /** 每动一次换一个值。读过它的绘制会跟着重画，缓存的轮廓据此判断是否过期。 */
    var stamp by mutableIntStateOf(0)
        private set

    /** 此刻鼓得最高的一处有多高。 */
    var most = 0f
        private set

    /** 膜从 [left] 到 [right]，两端各多留两个点，轮廓绕过圆头时也有弹性。 */
    fun lay(left: Float, right: Float, middle: Float, half: Float, upper: Float = 1f, lower: Float = 1f) {
        gap = ((right - left) / (NODES - 1 - 2 * SPARE)).coerceAtLeast(1e-3f)
        from = left - SPARE * gap
        this.middle = middle
        this.half = half
        this.upper = upper
        this.lower = lower
    }

    /**
     * 推进到 [now]。[bulges] 是此刻被水珠顶起的几处。
     * Returns: 膜是否还在动。[motion] 为 false 时直接到位。
     */
    fun advance(now: Long, motion: Boolean, bulges: List<Bulge>): Boolean {
        val first = clock < 0L
        val dt = (now - clock).coerceIn(0L, LONGEST) / 1000f
        clock = now
        for (i in 0 until NODES) goal[i] = bulges.maxOfOrNull { it.at(from + i * gap) } ?: 0f
        if (goal.contentEquals(wave) && speed.all { it == 0f }) return false
        if (first || !motion) {
            goal.copyInto(wave)
            speed.fill(0f)
            settle()
            return false
        }
        val steps = ceil(dt / STEP).toInt()
        val h = if (steps > 0) dt / steps else 0f
        repeat(steps) { step(h) }
        val alive = (0 until NODES).any { abs(wave[it] - goal[it]) > STILL * half || abs(speed[it]) > STILL * half * 20 }
        if (!alive) {
            goal.copyInto(wave)
            speed.fill(0f)
        }
        settle()
        return alive
    }

    private fun step(h: Float) {
        for (i in 0 until NODES) lag[i] = wave[i] - goal[i]
        for (i in 0 until NODES) {
            val pull = lag[maxOf(i - 1, 0)] + lag[minOf(i + 1, NODES - 1)] - 2 * lag[i]
            speed[i] += h * (TENSION * pull - STIFF * lag[i] - DAMP * speed[i])
        }
        for (i in 0 until NODES) {
            wave[i] += h * speed[i]
            // 水珠顶着的地方陷不下去。
            val hold = goal[i] * HUG
            if (goal[i] > 0f && wave[i] < hold) {
                wave[i] = hold
                if (speed[i] < 0f) speed[i] = 0f
            }
        }
    }

    private fun settle() {
        most = wave.max().coerceAtLeast(0f)
        stamp++
    }

    /** 横坐标 [x] 处鼓出多少。与着色器里的 pushed 是同一个公式。 */
    fun at(x: Float): Float {
        val s = (x - from) / gap
        val near = s.toInt()
        var sum = 0f
        for (i in maxOf(near - 1, 0)..minOf(near + 2, NODES - 1)) {
            val t = abs(s - i)
            val far = (2f - t).coerceAtLeast(0f)
            val close = (1f - t).coerceAtLeast(0f)
            sum += wave[i] * (far * far * far - 4f * close * close * close) / 6f
        }
        return sum
    }

    /** 纵坐标 [y] 处跟着动多少，从上沿的 [upper] 过渡到下沿的 [lower]。 */
    fun side(y: Float): Float = upper + (lower - upper) * ((y - middle) / half * .5f + .5f).coerceIn(0f, 1f)

    /** 忘掉上一刻，下次直接从水珠此刻的位置开始。 */
    fun forget() { clock = -1L }

    companion object {
        /** 着色器里的数组也是这么长。 */
        const val NODES = 28
        private const val SPARE = 2

        /** 相邻两点互相牵引的力、回到原位的力和阻力。阻力小，所以水珠走后会冲过头再弹两下。 */
        private const val TENSION = 9000f
        private const val STIFF = 560f
        private const val DAMP = 10.5f

        /** 水珠顶着的地方至少保持这么多。 */
        private const val HUG = .72f

        /** 一步最多这么长，单位秒。再长，这组弹簧会算不稳。 */
        private const val STEP = .003f
        /** 卡顿之后一次最多补这么久，单位毫秒。 */
        private const val LONGEST = 40L
        /** 比半高的这么多还小的抖动看不出来。 */
        private const val STILL = .002f
    }
}

/**
 * 膜被一颗水珠顶起的一处：从头 [head] 到尾 [tail] 一路顶起，头上顶起 [high]，尾端只剩 [slim] 倍，
 * 两头各用 [shoulder] 这么宽平缓地落回。
 */
internal data class Bulge(val head: Float, val tail: Float, val high: Float, val slim: Float, val shoulder: Float) {
    /** 横坐标 [x] 处顶起多少。 */
    fun at(x: Float): Float {
        val off = maxOf(minOf(head, tail) - x, x - maxOf(head, tail), 0f)
        if (off >= shoulder) return 0f
        val along = if (abs(tail - head) < 1e-3f) 0f else ((x - head) / (tail - head)).coerceIn(0f, 1f)
        val fall = cos(Math.PI.toFloat() / 2 * off / shoulder)
        return high * (1f - (1f - slim) * along) * fall * fall
    }
}