/**
 * [INPUT]: 依赖 GlassPlates 的材质、FusedShape 的轮廓、Marks 的停稳图标、经典的 ToolLens、潮汐的 FingerDrop、IconSway 算出的图标反应，以及与设置标签栏共用的 TabTrack、DropTrail 和 Membrane。
 * [OUTPUT]: ToolbarGlass 绘制空闲时的工具栏，接收手指的按下、横移和抬起，还在动时要求下一帧。ToolSlot 描述一个槽。
 * [POS]: CandidateBar 独占一份。槽的位置、命中和动作仍由 CandidateBar 决定，两种玻璃下手指怎么动由这里分。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withScale
import com.yuanzhe.kotomo.settings.TabTrack
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren

/** 工具栏上的一个槽。自动填充和收起键没有 [tool]，因此没有选中态。 */
internal class ToolSlot(val icon: Drawable, val tool: Tool?)

/**
 * 经典是一块整板，发丝线分格，选中的格子上色并加下划线。
 * 潮汐是一串连着的水滴，外面包着一张膜。打开的工具是一颗彩珠，换工具时像设置的标签栏一样
 * 粘住、拉长、弹过去，膜被它从里面顶起来，走到哪跟到哪。手指下的清水滴走法相同，也顶着同一张膜，
 * 经过的图标被它吸住、放大、变成自己的颜色，走后弹回。手指停下或抬起时，水滴化进膜里。
 */
internal class ToolbarGlass(private val plates: GlassPlates, private val iconSize: Float) {
    private val unit = plates.unit
    private val chain = FusedShape(1.8f * unit)
    private val finger = FusedShape(1.5f * unit)
    private val marks = Marks()
    private var woke = -1L
    private var active = -1
    private var since = 0L
    private var left = -1
    private var leftTool: Tool? = null
    private var leftAt = 0L
    private val trail = FusedShape(1.5f * unit)
    private val skin = Membrane()
    private val sway = IconSway()
    private val lens = ToolLens()
    private val drop = FingerDrop()
    private val spill = FusedShape(1.5f * unit)
    /** 这串水滴的左右两端。手指下的水滴不越过它们。 */
    private var start = 0f
    private var end = 0f
    /** 经典玻璃下手指在第几格。 */
    private var under = -1
    /** 彩珠的动画在界面线程上跑，每帧先于绘制。 */
    private val scope by lazy { CoroutineScope(AndroidUiDispatcher.Main) }
    /** 彩珠此刻在哪。没有打开的工具时为空。 */
    private var track: TabTrack? = null
    private var tail = 0f
    private var drawn = 0L
    private var color = 0
    /** 彩珠从哪一格来，那一格原来是什么工具。 */
    private var origin = -1
    private var originTool: Tool? = null

    /** 打字时整条水面合拢。回到空闲后从合拢的样子重新滴成一串。 */
    fun close() {
        woke = -1L
        stop()
        letGo()
        skin.forget()
    }

    /** 手指按在 [centers] 的第 [slot] 格。 */
    fun press(slot: Int, centers: List<Float>, now: Long) {
        under = slot
        if (plates.tidal) drop.down(slot, centers.lastIndex, now) else lens.down(centers[slot], now)
    }

    /** 手指横移到 [x]。Returns: 滑到了另一个图标上，该轻震一下。 */
    fun slide(x: Float, centers: List<Float>, now: Long, animate: Boolean): Boolean {
        val pitch = pitch(centers)
        val place = ((x - centers[0]) / pitch).coerceIn(0f, centers.lastIndex.toFloat())
        if (plates.tidal) return drop.move(place, now, animate)
        lens.move(centers[0] + place * pitch, minOf(pitch, BUTTON * unit), now)
        return (place.roundToInt() != under).also { under = place.roundToInt() }
    }

    /** 手指抬起。潮汐的水滴化进膜里，经典的方板收起。 */
    fun lift(now: Long, animate: Boolean) = if (plates.tidal) drop.up(animate) else lens.up(now)

    /** 触摸被取消或换栏时，立即收走手指下的玻璃。 */
    fun letGo() {
        drop.clear()
        lens.clear()
    }

    private fun pitch(centers: List<Float>) = if (centers.size > 1) centers[1] - centers[0] else 60f * unit

    /** 手指此刻的玻璃在 [x]，尾巴在 [tail]。[amount] 是它吸住图标的程度，松手后为 0。 */
    private class Touch(val x: Float, val tail: Float, val amount: Float)

    private fun touch(centers: List<Float>, pitch: Float): Touch? = when {
        plates.tidal -> if (drop.visible) Touch(centers[0] + pitch * drop.x, centers[0] + pitch * drop.tail, if (drop.held) drop.show else 0f) else null
        lens.visible -> Touch(lens.x, lens.tail, lens.height.coerceIn(0f, 1f))
        else -> null
    }

    /** 停下还没走完的彩珠。下次绘制时它直接在打开的工具上。 */
    private fun stop() {
        if (track == null) return
        scope.coroutineContext.cancelChildren()
        track = null
        color = 0
        origin = -1
    }

    /**
     * 画一帧。[top] 是拼写行还占着的高度，[chosen] 是打开着的工具所在的槽。
     * 返回是否还需要下一帧。
     */
    fun draw(canvas: Canvas, w: Float, h: Float, top: Float, centers: List<Float>, slots: List<ToolSlot>, chosen: Int, now: Long, animate: Boolean): Boolean {
        if (woke < 0L) woke = now
        if (chosen != active) {
            left = active
            leftTool = slots.getOrNull(active)?.tool
            leftAt = now
            // 潮汐从一个工具换到另一个：同一颗彩珠走过去，不在原处缩没再长出来。
            val travels = plates.tidal && track != null && chosen >= 0 && left >= 0
            active = chosen
            if (travels) {
                origin = left
                originTool = leftTool
                left = -1
                track?.go(chosen, water = true, motion = animate)
            } else {
                since = now
                stop()
            }
        }
        val pitch = pitch(centers)
        val cy = (h + top) / 2
        val show = if (!animate) 1f else ((now - since - WAIT) / GROW).coerceIn(0f, 1f)
        val hide = if (!animate || left < 0) 1f else ((now - leftAt) / SHRINK).coerceIn(0f, 1f)
        val apart = if (!animate) 1f else ((now - woke) / DRIP).coerceIn(0f, 1f)
        val moving = if (plates.tidal) drop.advance(now, animate) else lens.advance(now, animate)
        val held = touch(centers, pitch)
        val swaying = sway.advance(now, animate, centers, pitch, held?.x ?: 0f, held?.amount ?: 0f)
        val ball = if (plates.tidal) roll(centers, pitch, now, animate) else null
        var alive = false
        if (plates.tidal) alive = drawChain(canvas, w, h, top, centers, pitch, apart, show, held, ball, now, animate) else drawRules(canvas, centers, cy, held, pitch)
        if (ball != null && show > 0f) drawBall(canvas, ball, centers, slots, cy, pitch, show)
        slots.forEachIndexed { i, slot ->
            val near = if (held == null) 0f else (1f - minOf(abs(centers[i] - held.x), abs(centers[i] - held.tail)) / (pitch * .75f)).coerceAtLeast(0f)
            val on = i == active && slot.tool != null
            // 手指下的图标由 drawFinger 画在玻璃上面，选中的图标由彩珠上的实心图案接替。
            if (near > LIFTED && i != active) return@forEachIndexed
            val share = when {
                on -> 1f - show * (ball?.near(centers[i], pitch) ?: 1f)
                i == left && leftTool != null -> hide
                i == origin && ball != null -> 1f - ball.near(centers[i], pitch)
                else -> 1f
            }
            if (share > 0f) drawIcon(canvas, slot, i, centers[i], cy, share, held != null && abs(held.x - held.tail) < 3f * unit)
        }
        // 打开的工具也认得手指：图标在彩珠里被带偏一点、放大一点。
        if (active in slots.indices) slots[active].tool?.let { drawSteady(canvas, it, centers[active] + if (plates.tidal) sway.shift[active] * .5f else 0f, cy, pitch, show * (ball?.near(centers[active], pitch) ?: 1f), bare = ball != null, swell = 1f + .16f * sway.size[active]) }
        if (ball != null && origin in centers.indices) originTool?.let { drawSteady(canvas, it, centers[origin], cy, pitch, ball.near(centers[origin], pitch), leaving = true, bare = true) }
        if (hide < 1f && left in centers.indices) leftTool?.let { drawSteady(canvas, it, centers[left], cy, pitch, 1f - hide, leaving = true) }
        if (plates.tidal) drawDrop(canvas, held, h - top, cy, pitch, centers) else if (held != null) drawSlab(canvas, cy, pitch)
        // 图标浮在玻璃上面，隔着透亮的水放大。
        if (held != null) centers.forEachIndexed { i, cx ->
            val near = (1f - minOf(abs(cx - held.x), abs(cx - held.tail)) / (pitch * .75f)).coerceAtLeast(0f)
            if (near > LIFTED && i in slots.indices && i != active) drawIcon(canvas, slots[i], i, cx, cy, 1f, abs(held.x - held.tail) < 3f * unit)
        }
        val late = ball != null && abs(ball.x - ball.tail) > .5f
        return alive || late || moving || swaying || track?.busy == true || apart < 1f || show < 1f && active >= 0 || hide < 1f && leftTool != null
    }

    /** 彩珠此刻的头 [x] 与尾 [tail]，[wobble] 是碰到一格后的晃动。单位像素。 */
    private class Ball(val x: Float, val tail: Float, val wobble: Float) {
        /** 离 [center] 有多近，到了为 1，差半格为 0。 */
        fun near(center: Float, pitch: Float) = ease(1f - abs(x - center) / (pitch * .5f))
    }

    /** 把彩珠推进到 [now]。换了工具就让它走过去，刚打开时直接在原位。 */
    private fun roll(centers: List<Float>, pitch: Float, now: Long, animate: Boolean): Ball? {
        if (active !in centers.indices) return null
        val track = track?.takeIf { it.leaks.size == centers.size } ?: run {
            stop()
            TabTrack(active, centers.lastIndex, scope).also {
                track = it
                tail = active.toFloat()
            }
        }
        val dt = (now - drawn).coerceIn(0L, 40L) / 1000f
        drawn = now
        tail = if (animate) tail + (track.anchor - tail) * (1f - exp(-CATCH * dt)) else track.place
        fun at(place: Float) = centers[0] + pitch * place
        val x = at(track.place)
        return Ball(x, x + (at(tail) - x).coerceIn(-pitch, pitch), if (animate) track.wobble else 0f)
    }

    /**
     * 潮汐的水链和包在外面的膜。[apart] 为 0 时是合拢的胶囊，为 1 时每个槽一颗水滴。
     * Returns: 膜是否还在动。
     */
    private fun drawChain(
        canvas: Canvas, w: Float, h: Float, top: Float, centers: List<Float>, pitch: Float, apart: Float, show: Float, held: Touch?, ball: Ball?, now: Long, animate: Boolean,
    ): Boolean {
        val open = 1f - (1f - apart) * (1f - apart)
        fun mix(a: Float, b: Float) = a + (b - a) * open
        val full = h - top - 6f * unit
        val high = minOf(HIGH * unit, full)
        val wide = pitch - 2.6f * unit
        val cy = (h + top) / 2
        val drops = centers.mapIndexed { i, cx ->
            val dw = mix(pitch + 6f * unit, wide)
            val dh = mix(full, high)
            var x0 = cx - dw / 2
            var x1 = cx + dw / 2
            if (i == 0) x0 = mix(4f * unit, x0)
            if (i == centers.lastIndex) x1 = mix(w - 4f * unit, x1)
            // 手指横跨两格时，这两颗合成一颗。
            if (held != null) {
                val at = (held.x + held.tail) / 2
                val merge = (1f - abs(at - (cx + pitch / 2)) / (pitch / 2)).coerceAtLeast(0f)
                val back = (1f - abs(at - (cx - pitch / 2)) / (pitch / 2)).coerceAtLeast(0f)
                if (i < centers.lastIndex) x1 += pitch * .3f * merge
                if (i > 0) x0 -= pitch * .3f * back
            }
            Drop(x0, cy - dh / 2, x1 - x0, dh, 31f * unit)
        }
        // 膜最多顶到离上下边一线的地方，冲过头也不会被裁平。
        val room = ((h - top - mix(full, high)) / 2 - unit).coerceAtLeast(0f) / OVER
        val bulges = buildList {
            if (ball != null) {
                val rush = abs(ball.x - ball.tail) / pitch
                add(Bulge(ball.x, ball.tail, minOf((4.4f + rush + 1.6f * ball.wobble) * unit, room) * show, .5f, pitch * .95f))
            }
            // 水滴化进去的一刻，膜鼓得最高。化完松开，膜自己弹回来。
            if (held != null) {
                val rush = abs(held.x - held.tail) / pitch
                val swell = 3.2f + .8f * rush + 1.4f * drop.wobble + 1.8f * sin(Math.PI.toFloat() * drop.melt)
                add(Bulge(held.x, held.tail, minOf(swell * unit, room) * drop.show, .6f, pitch * (.85f + .25f * ease(drop.melt))))
            }
        }
        start = drops.first().x
        end = drops.last().right
        skin.lay(start, end, cy, mix(full, high) / 2)
        val alive = skin.advance(now, animate, bulges)
        val outline = chain.of(drops, 25f * unit, skin = skin)
        // 高光是连着的一整条。按格画，两格挨近时会叠出一块方形的亮斑。
        plates.water(canvas, outline, listOf(drops.hull()), rim = SOFT_RIM)
        plates.wall(canvas, outline, .4f + .6f * (skin.most / (4.4f * unit)).coerceAtMost(1f))
        return alive
    }

    /** 打开的工具的彩珠。走动时拖着越来越细的水尾，路过的格子上留下小水滴。 */
    private fun drawBall(canvas: Canvas, ball: Ball, centers: List<Float>, slots: List<ToolSlot>, cy: Float, pitch: Float, show: Float) {
        val hue = slots.getOrNull(active)?.tool?.hue ?: return
        // 颜色在路上慢慢换成新工具的。
        color = if (color == 0) hue else ColorUtils.blendARGB(color, hue, ball.near(centers[active], pitch).coerceAtLeast(.08f))
        val tint = rinse(color, hue)
        val far = (abs(ball.x - ball.tail) / pitch).coerceIn(0f, 1f)
        val size = minOf(BALL * unit, pitch * .92f) * bounce(show)
        val dw = size - (4f * far + 5f * ball.wobble) * unit
        val dh = size - (7f * far - 3f * ball.wobble) * unit
        val opacity = (show * 1.6f).coerceAtMost(1f)
        val drops = comet(ball.x, cy, dw, dh, ball.tail - ball.x, unit)
        val spilt = drips(ball.x, cy, track?.leaks.orEmpty(), unit, pitch / (TAB * unit)) { centers[it] }
        if (drops.size > 1 || spilt.isNotEmpty()) plates.water(canvas, trail.of(drops + spilt, unit), listOf(drops.hull()), tint = tint, strength = .86f, opacity = opacity, rim = SOFT_RIM)
        plates.ball(canvas, ball.x - dw / 2, cy - dh / 2, dw, dh, dh / 2, tint, opacity, rim = 1f - ease(far * 3f))
    }

    /** 蓝和橙这样相对的两色直接相混会发灰。[color] 比 [hue] 灰多少，就向清水退多少，像旧色洗掉、新色再晕开。 */
    private fun rinse(color: Int, hue: Int): Int {
        fun vivid(c: Int) = maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c))
        val lost = (1f - vivid(color).toFloat() / vivid(hue).coerceAtLeast(1)).coerceIn(0f, 1f)
        return ColorUtils.blendARGB(color, CLEAR, lost * .65f)
    }

    /** 经典的发丝线。选中和按住的格子两侧不画。 */
    private fun drawRules(canvas: Canvas, centers: List<Float>, cy: Float, held: Touch?, pitch: Float) {
        for (i in 1 until centers.size) {
            val x = (centers[i] + centers[i - 1]) / 2
            if (i == active || i - 1 == active || held != null && abs(held.x - x) < pitch * .9f) continue
            plates.rule(canvas, x, cy - 11f * unit, 0f, 22f * unit)
        }
    }

    /** 经典：手指下的小方板，横移时拉长。 */
    private fun drawSlab(canvas: Canvas, cy: Float, pitch: Float) {
        val half = minOf(26f * unit, pitch * .5f) * lens.width
        val high = 38f * unit * lens.height
        val from = minOf(lens.x, lens.tail)
        plates.slab(canvas, from - half, cy - high / 2, abs(lens.x - lens.tail) + 2 * half, high, 9.5f * unit, if (plates.dark) .16f else .34f, opacity = lens.height.coerceIn(0f, 1f), lift = 3f)
    }

    /**
     * 潮汐：手指下的清水滴，和它留在路上的小水滴。[tall] 是栏里能用的高。
     * Notes: 化开时它向外长到贴住膜，边缘换成膜壁的颜色，再整个淡进去。大小只增不减。
     */
    private fun drawDrop(canvas: Canvas, held: Touch?, tall: Float, cy: Float, pitch: Float, centers: List<Float>) {
        val scale = pitch / (TAB * unit)
        val melt = ease(drop.melt)
        val whole = held != null && drop.melt == 0f
        val head = held?.x ?: (centers[0] + pitch * drop.x)
        val spilt = drips(head, cy, drop.leaks, unit, scale) { centers[it] }
        // 水滴已经化开时，路上的小水滴单独画，不跟着淡掉。被它吸回去的已经在它里面，不再画。
        val left = if (whole) emptyList() else spilt.filter { abs(it.x + it.w / 2 - head) > pitch * .5f }
        if (left.isNotEmpty()) plates.water(canvas, spill.of(left, unit), left, 1f, rim = FINGER_RIM, lit = 0)
        if (held == null || melt >= 1f) return
        fun mix(a: Float, b: Float) = a + (b - a) * melt
        val far = (abs(held.x - held.tail) / pitch).coerceIn(0f, 1f)
        val open = .8f + .2f * ease(drop.show)
        val room = 2f * minOf(held.x - start, end - held.x) - unit
        val wide = minOf(mix((minOf(56f * unit, pitch * 1.08f) - (4f * far + 5f * drop.wobble) * unit) * open, pitch * 1.3f), room)
        val high = mix((37f - 6f * far + 3f * drop.wobble) * unit * open, minOf(HIGH * unit, tall - 6f * unit) + 2f * skin.at(held.x))
        val body = comet(held.x, cy, wide, high, held.tail - held.x, unit)
        val outline = finger.of(if (whole) body + spilt else body, unit)
        val opacity = ease(drop.show * 1.4f) * (1f - ease((drop.melt - .3f) / .7f))
        plates.water(canvas, outline, listOf(body.hull()), 1f, opacity = opacity, rim = FINGER_RIM * (1f - melt))
        plates.wall(canvas, outline, .9f * melt * opacity)
    }
    /** 画第 [i] 格平常的图标，带上 [sway] 给它的偏移、大小和颜色。[still] 时水滴停着，图标随它压扁一点。 */
    private fun drawIcon(canvas: Canvas, slot: ToolSlot, i: Int, center: Float, cy: Float, share: Float, still: Boolean) {
        val icon = slot.icon
        val near = sway.size[i]
        val cx = center + if (plates.tidal) sway.shift[i] else 0f
        val s = 1f + near * if (plates.tidal) .3f else .14f
        val flat = if (plates.tidal && still) near * .05f else 0f
        val l = (cx - iconSize / 2).toInt()
        val t = (cy - iconSize / 2).toInt()
        icon.setBounds(l, t, l + iconSize.toInt(), t + iconSize.toInt())
        icon.alpha = (255 * share).toInt()
        // 在水滴里换成工具自己的颜色。
        if (near > .02f) icon.colorFilter = PorterDuffColorFilter(ColorUtils.blendARGB(plates.ink, glow(slot.tool), near.coerceIn(0f, 1f)), PorterDuff.Mode.SRC_IN)
        canvas.withScale(s + flat, s - flat, cx, cy) { icon.draw(this) }
        if (near > .02f) icon.clearColorFilter()
        icon.alpha = 255
    }

    /** 图标在水滴里的颜色：工具自己的色相，按明暗调亮或调深，隔着清水也看得清。 */
    private fun glow(tool: Tool?): Int = tool?.hue?.let { ColorUtils.blendARGB(it, if (plates.dark) Color.WHITE else Color.BLACK, if (plates.dark) .3f else .12f) } ?: plates.accent

    /** 打开着的工具：经典是上色的格子和下划线，潮汐是彩色水珠和实心图标。[bare] 时水珠已由 [drawBall] 画好，只画图标。[swell] 是图标另外放大多少。 */
    private fun drawSteady(canvas: Canvas, tool: Tool, cx: Float, cy: Float, pitch: Float, amount: Float, leaving: Boolean = false, bare: Boolean = false, swell: Float = 1f) {
        if (amount <= 0f) return
        val size = if (leaving) .7f + .3f * amount else bounce(amount)
        val opacity = (amount * 1.6f).coerceAtMost(1f)
        marks.opacity = opacity
        if (!plates.tidal) {
            val w = minOf(52f * unit, pitch - 2f * unit) * size
            val h = 38f * unit * size
            plates.mark(canvas, cx - w / 2, cy - h / 2, w, h, opacity = opacity)
            marks.at(canvas, cx, cy - 1.5f * unit, 23f * unit * size * swell, plates.accent) { steady(tool, false, 0) }
            return
        }
        val d = minOf(BALL * unit, pitch * .92f) * size
        if (!bare) plates.ball(canvas, cx - d / 2, cy - d / 2, d, d, d / 2, tool.hue, opacity)
        marks.at(canvas, cx, cy, 23f * unit * size * swell, Color.WHITE) { steady(tool, true, ColorUtils.blendARGB(tool.hue, 0xFF0A2C42.toInt(), .12f)) }
    }

    /** 长到头时略微超过再落回。 */
    private fun bounce(t: Float): Float {
        if (t <= 0f) return 0f
        val back = t - 1f
        return 1f + 2.4f * back * back * back + 1.4f * back * back
    }

    private companion object {
        /** 选中的一瞬先演完大半，停稳的图标再长出来。 */
        const val WAIT = 170f
        const val GROW = 190f
        const val SHRINK = 130f
        const val DRIP = 210f

        /** 潮汐水滴的高和彩珠的直径，单位 dp。水滴比栏矮一截，膜才有地方鼓起来。 */
        const val HIGH = 39f
        const val BALL = 42f

        /** 膜冲过头时比顶起的高度多多少倍。 */
        const val OVER = 1.25f

        /** 边上的白光只留这么多，轮廓靠膜壁分出来。 */
        const val SOFT_RIM = .22f

        /** 彩珠换色途中洗成的清水色。 */
        const val CLEAR = 0xFFD6F1F5.toInt()

        /** 手指下的水滴是清的，边上多留一点光才看得见。 */
        const val FINGER_RIM = .6f

        /** 一个工具按钮的宽，单位 dp。经典方板按它算横移的快慢。 */
        const val BUTTON = 48f

        /** 尾巴追头的快慢，每秒。 */
        const val CATCH = 15f

        /** 设置里一个标签的宽，单位 dp。小水滴按格宽缩放。 */
        const val TAB = 78f

        /** 离手指这么近的图标浮到玻璃上面。 */
        const val LIFTED = .35f
    }
}
