/**
 * [INPUT]: 依赖 Compose 滚动余量、释放速度、可视高度与系统动画开关。
 * [OUTPUT]: glassScroll 为设置页提供惯性减速和两端阻尼回弹。
 * [POS]: GlassPage 使用此修饰符。只移动滚动内容，标题栏和底栏保持固定。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.animation.ValueAnimator
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.sign

/** 保留系统滚动状态和可访问性。禁用平台拉伸，避免两套回弹叠加。 */
@Composable
internal fun Modifier.glassScroll(scroll: ScrollState): Modifier {
    val edge = remember(scroll) { PageEdge() }
    return clipToBounds().onSizeChanged { edge.height = it.height.toFloat() }
        .nestedScroll(edge)
        .graphicsLayer { translationY = edge.offset }
        .verticalScroll(scroll, overscrollEffect = null, flingBehavior = PageFling)
}

/** 速度按时间指数衰减。到达边缘后把剩余速度交给回弹。 */
private object PageFling : FlingBehavior {
    private val decay = exponentialDecay<Float>(frictionMultiplier = .55f)

    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) < 1f || !ValueAnimator.areAnimatorsEnabled()) return 0f
        var last = 0f
        var remaining = 0f
        AnimationState(0f, initialVelocity).animateDecay(decay) {
            val delta = value - last
            last = value
            if (abs(delta - scrollBy(delta)) > .5f) {
                remaining = velocity
                cancelAnimation()
            }
        }
        return remaining
    }
}

/** 保存未阻尼的手指行程。反向拖回零点后，剩余位移立即交给列表。 */
internal class PageEdge : NestedScrollConnection {
    var height = 1f
    private var pull by mutableFloatStateOf(0f)
    val offset: Float get() {
        val limit = height * .22f
        val distance = abs(pull) * .55f
        return sign(pull) * limit * distance / (limit + distance).coerceAtLeast(1f)
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (pull == 0f || source != NestedScrollSource.UserInput || pull * available.y >= 0f) return Offset.Zero
        val used = sign(available.y) * minOf(abs(available.y), abs(pull))
        pull += used
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y == 0f || !ValueAnimator.areAnimatorsEnabled()) return Offset.Zero
        pull += available.y
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (pull == 0f) return Velocity.Zero
        settle(available.y)
        return Velocity(0f, available.y)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (abs(available.y) < 1f || !ValueAnimator.areAnimatorsEnabled()) return Velocity.Zero
        settle(available.y)
        return Velocity(0f, available.y)
    }

    /** 惯性撞到边缘时只传递部分速度。新触摸可以打断回弹。 */
    private suspend fun settle(velocity: Float) {
        if (ValueAnimator.areAnimatorsEnabled()) {
            val speed = (velocity * .62f).coerceIn(-height * 3f, height * 3f)
            animate(pull, 0f, speed, spring(dampingRatio = .83f, stiffness = 285f)) { value, _ ->
                pull = value
            }
        }
        pull = 0f
    }
}
