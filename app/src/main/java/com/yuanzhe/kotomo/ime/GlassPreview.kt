/**
 * [INPUT]: 依赖 GlassPlates 的水和玻璃板、Fusion 的粘连轮廓、KeyMotion 的时长。底色和键上的字向 KeyboardView 要。
 * [OUTPUT]: GlassPreview 画按键的预览字。经典是浮在键上方的独立镜片。潮汐把整颗键和拉出来的水滴画成一片。
 * [POS]: PopupLayer 独占此对象。潮汐里被它画着的键，KeyboardView 不再画。不参与手势判定。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.abs

/**
 * 潮汐的一次按压：键压扁，水滴从键里拉出来，松手后整颗先拉长，再慢慢缩回键里。
 * Notes: 主线程。连按几个键时每次按压各走各的，前一颗不会被后一颗打断。
 */
internal class GlassPreview(private val plates: GlassPlates, private val ink: Int, private val base: Int) {
    private val unit = plates.unit
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** 一次按压。[host] 为空时槽位空闲。[box] 在弹层坐标里，[keyX]、[keyY] 是键盘坐标里的中心。 */
    private class Press(val shape: FusedShape) {
        var host: KeyboardView? = null
        val box = RectF()
        var keyX = 0f
        var keyY = 0f
        var start = 0L
        var release = -1L
        var label = ""
        /** 上滑换字时正在离开的旧字，和换字的方向、起点、当前位置。 */
        var old: String? = null
        var changed = 0L
        var direction = 0
        var from = 0f
        var offset = 0f
        /** 手指沿竖直方向走了多远，以手势阈值为 1。 */
        var drag = 0f
    }

    private val presses = List(SLOTS) { Press(FusedShape(1.5f * unit)) }
    private var held: Press? = null

    private val moving get() = plates.moving && KeyboardColors.pressHighlight

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** 显示 [label]。还是同一个键时，新字从 [flick] 的方向移进来，否则开始一次新的按压。 */
    fun show(host: KeyboardView, key: PlacedKey, box: RectF, label: String, flick: Int, now: Long) {
        val same = held?.takeIf { it.keyX == key.centerX && it.keyY == key.centerY }
        if (same != null) {
            if (label == same.label && flick == same.direction) return
            same.old = same.label
            same.from = same.offset
            same.changed = now
            same.direction = flick
            same.label = label
            return
        }
        clear(true, now)
        val press = presses.firstOrNull { it.host != null && it.keyX == key.centerX && it.keyY == key.centerY }
            ?: presses.firstOrNull { it.host == null } ?: presses.minBy { it.start }.also(::drop)
        press.host = host
        press.box.set(box)
        press.keyX = key.centerX
        press.keyY = key.centerY
        press.start = now
        press.changed = now
        press.release = -1L
        press.label = label
        press.old = null
        press.direction = 0
        press.from = 0f
        press.offset = 0f
        press.drag = 0f
        held = press
    }

    /** 越过手势阈值后仍有少量跟手行程。返回是否要重画。 */
    fun track(distance: Float): Boolean {
        val press = held ?: return false
        val next = distance.coerceIn(-1.4f, 1.4f)
        if (press.drag == next) return false
        press.drag = next
        return true
    }

    /** 手指离开。[retract] 为真时潮汐的水滴自己缩回，否则立即消失。 */
    fun clear(retract: Boolean, now: Long) {
        val press = held ?: return
        held = null
        if (retract && plates.tidal && moving) press.release = maxOf(now, press.start + KeyMotion.DEW_PRESS_MS) else drop(press)
    }

    /** 立即清空，包括正在缩回的。窗口隐藏时用。 */
    fun reset() {
        held = null
        presses.forEach(::drop)
    }

    /** 放开槽位，让键盘自己把键画回来。 */
    private fun drop(press: Press) {
        press.host?.postInvalidateOnAnimation()
        press.host = null
    }

    /** 中心在 ([x], [y]) 的键现在由这里画。 */
    fun carries(x: Float, y: Float) = plates.tidal && presses.any { it.host != null && it.keyX == x && it.keyY == y }

    /** 预览水滴现在的位置，长按选单从它展开。没有时返回 null。 */
    fun bubble(): RectF? = held?.let { p -> dropBox(p, 1f, 0f, 0f, Float.MAX_VALUE) }

    /** 画出全部按压，返回是否需要下一帧。[width] 是弹层的宽，[size] 是预览字号。 */
    fun draw(canvas: Canvas, now: Long, width: Float, size: Float): Boolean {
        var next = false
        for (press in presses) if (press !== held && press.host != null) next = drawDrop(canvas, press, now, width, size) || next
        held?.let { next = (if (plates.tidal) drawDrop(canvas, it, now, width, size) else drawLens(canvas, it, now, width, size)) || next }
        return next
    }

    /** 换字的进度。同时更新当前位置。 */
    private fun swap(press: Press, now: Long): Float {
        val t = if (moving) ease(now - press.changed, SWAP_MS) else 1f
        press.offset = press.from + (press.direction - press.from) * t
        if (t >= 1f) press.old = null
        return t
    }

    /** 水滴的外框。[pull] 从键里的 0 到完全拉出的 1，[thin] 是拉长变细的程度，[lift] 是再往上走的距离。 */
    private fun dropBox(press: Press, pull: Float, thin: Float, lift: Float, width: Float): RectF {
        val key = press.box
        val size = (.72f + .28f * pull) * minOf(1f, .5f + 1.4f * pull)
        val tall = (key.height() * .94f).coerceIn(34f * unit, 47f * unit)
        val w = (key.width() * 1.39f).coerceIn(42f * unit, 62f * unit) * size * (1f - thin)
        val h = tall * size * (1f + .7f * thin)
        val x = key.centerX().coerceIn(w / 2 + 3f * unit, maxOf(w / 2 + 3f * unit, width - w / 2 - 3f * unit))
        val y = (mix(key.centerY(), key.top - tall / 2 - 4.5f * unit, pull) - lift * unit).coerceAtLeast(h / 2 + 2f * unit)
        return RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
    }

    /** 画潮汐的一颗。松手后先拉长，再缩回，最后一帧与键的原样重合。 */
    private fun drawDrop(canvas: Canvas, press: Press, now: Long, width: Float, size: Float): Boolean {
        val host = press.host ?: return false
        val moving = moving
        // 布局换了，这个位置上不再有键。
        if (host.keyAt(press.keyX, press.keyY) == null) {
            if (held === press) held = null
            drop(press)
            return true
        }
        val gone = if (press.release < 0L) -1L else if (moving) now - press.release else KeyMotion.DEW_RETURN_MS
        val swapped = swap(press, now)
        val flick = abs(press.offset)
        val age = now - press.start
        var pull = if (moving) ease(age, GROW_MS) else 1f
        var depth = if (moving) mix(KeyMotion.smooth(age / KeyMotion.DEW_PRESS_MS.toFloat()), -.6f, flick) else 0f
        var lift = if (moving) 2f * flick + 4f * abs(press.drag) else 0f
        var thin = .10f * flick
        var neck = (46f + 8f * flick) * minOf(1f, 2f * pull)
        /** 缩回的进度。 */
        var wane = 0f
        if (gone >= 0L) {
            val out = KeyMotion.smooth(gone / KeyMotion.DEW_STRETCH_MS.toFloat())
            wane = KeyMotion.smooth((gone - KeyMotion.DEW_STRETCH_MS) / (KeyMotion.DEW_RETURN_MS - KeyMotion.DEW_STRETCH_MS).toFloat())
            pull = mix(pull, 1f, out) * (1f - wane)
            depth = mix(depth, -.9f, out) * (1f - wane)
            lift = mix(lift, 10f, out) * (1f - wane)
            thin = mix(thin, .22f, out) * (1f - wane)
            neck = mix(neck, 64f, out) * (1f - wane * wane)
        }
        val key = press.box
        val kw = key.width() * GlassKeys.dewWidth(depth, key.width() > GlassKeys.WIDE_KEY * unit)
        val kh = key.height() * GlassKeys.dewHeight(depth)
        val corner = mix(minOf(host.radius * 1.62f, minOf(kw, kh) / 2), minOf(kw, kh) / 2, minOf(1f, abs(depth) * 1.5f))
        val body = Drop(key.centerX() - kw / 2, key.centerY() - kh / 2 + maxOf(depth, 0f) * 1.2f * unit, kw, kh, corner)
        val bubble = dropBox(press, pull, thin, lift, width)
        val drops = listOf(body, Drop(bubble.left, bubble.top, bubble.width(), bubble.height(), minOf(bubble.width(), bubble.height()) * .46f))
        val path = press.shape.of(drops, neck * unit)
        // 按下的一刻起就是清水，松手拉长时也不发白，缩回到头才恢复常态。
        val clear = if (moving) KeyMotion.smooth(age / KeyMotion.DEW_PRESS_MS.toFloat()) * (1f - wane) else 1f
        val melt = KeyMotion.smooth((wane - .5f) / .5f)
        backdrop(canvas, path, press, host, 1f + LENS * clear)
        if (melt > 0f) canvas.withTranslation(key.centerX() - press.keyX, key.centerY() - press.keyY) { host.drawCap(this, press.keyX, press.keyY, melt) }
        plates.water(canvas, path, listOf(drops.hull()), if (plates.solid) .5f * clear else clear, opacity = 1f - melt, lift = (3f * pull).toInt())
        if (moving && !plates.solid) ripple(canvas, path, body, age)
        canvas.withTranslation(key.centerX() - press.keyX, key.centerY() - press.keyY) {
            val hint = if (gone < 0L) 1f - KeyMotion.smooth(age / KeyMotion.DEW_PRESS_MS.toFloat()) else KeyMotion.smooth((wane - .55f) / .45f)
            host.drawLegend(this, press.keyX, press.keyY, depth, if (moving) hint else 0f)
        }
        val alpha = minOf(1f, pull * 1.25f) * (1f - KeyMotion.smooth(wane / .45f))
        label(canvas, press, bubble, minOf(size, bubble.height() * .70f) * (.55f + .45f * pull), swapped, alpha, 1f - .7f * thin, 1f + .5f * thin)
        // 键盘先画、弹层后画。最后一帧仍由这里画完，下一帧键盘才接手，键不会闪一下。
        if (gone >= KeyMotion.DEW_RETURN_MS) drop(press)
        return moving && (gone >= 0L || age < RIPPLE_MS || swapped < 1f) || gone >= 0L
    }

    /** 在水滴里重新铺一遍没有字母的键盘底色，放大 [zoom] 倍。相邻的字母不会透上来，水还是通透的。 */
    private fun backdrop(canvas: Canvas, path: Path, press: Press, host: KeyboardView, zoom: Float = 1f) {
        canvas.withClip(path) {
            drawColor(base)
            translate(press.box.centerX() - press.keyX, press.box.centerY() - press.keyY)
            host.drawScene(this, zoom, press.keyX, press.keyY - press.box.height() * .6f)
        }
    }

    /** 落指时从键中央推开的两圈水纹。 */
    private fun ripple(canvas: Canvas, path: Path, body: Drop, age: Long) = canvas.withClip(path) {
        for (i in 0..1) {
            val t = (age - 70L * i) / (RIPPLE_MS - 70L).toFloat()
            if (t <= 0f || t >= 1f) continue
            ring.strokeWidth = (3f - 1.4f * t) * unit
            ring.color = ColorUtils.setAlphaComponent(Color.WHITE, ((1f - t) * (1f - t) * if (plates.dark) 74 else 158).toInt())
            drawCircle(body.centerX, body.centerY, (5f + 27f * t) * unit, ring)
        }
    }

    /** 画经典的独立镜片。首行和屏幕边缘始终留出描边。 */
    private fun drawLens(canvas: Canvas, press: Press, now: Long, width: Float, size: Float): Boolean {
        val host = press.host ?: return false
        val key = press.box
        val moving = plates.moving
        val swapped = swap(press, now)
        val appear = if (moving) ease(now - press.start, LENS_MS) else 1f
        val h = key.height().coerceIn(36f * unit, 47f * unit)
        val w = (key.width() * 1.48f).coerceIn(46f * unit, 68f * unit).coerceAtMost(width - 4f * unit)
        if (w <= 0f) return false
        val lifted = if (moving) press.drag * .12f + press.offset * .10f else 0f
        val x = (key.centerX() - w / 2).coerceIn(2f * unit, width - w - 2f * unit)
        val y = (key.top - h - 3f * unit + h * (.13f * (1f - appear) - lifted)).coerceAtLeast(2f * unit)
        val amount = abs(press.offset)
        val scale = .82f + .18f * appear
        val sw = w * (scale - .034f * amount)
        val sh = h * (scale + .035f * amount)
        val box = RectF(x + (w - sw) / 2, y + (h - sh) / 2, x + (w + sw) / 2, y + (h + sh) / 2)
        val round = minOf(sw, sh) * .30f
        val path = press.shape.of(listOf(Drop(box.left, box.top, sw, sh, round)), unit)
        backdrop(canvas, path, press, host)
        plates.slab(canvas, box.left, box.top, sw, sh, round, if (plates.solid) .84f else if (plates.dark) .58f else .64f, lift = 3f)
        label(canvas, press, box, minOf(size, h * .66f) * scale, swapped, 1f, 1f, 1f)
        return moving && (appear < 1f || swapped < 1f)
    }

    /** 写预览字。换字时旧字移出，新字从另一头移入。 */
    private fun label(canvas: Canvas, press: Press, box: RectF, size: Float, swapped: Float, alpha: Float, sx: Float, sy: Float) {
        if (alpha <= .02f) return
        text.textSize = size
        text.color = ink
        val h = box.height()
        val base = box.centerY() - (text.ascent() + text.descent()) / 2
        val travel = h * .56f * if (press.direction == 0) -kotlin.math.sign(press.from) else press.direction.toFloat()
        val old = press.old
        canvas.withClip(box.left, box.top + h * .06f, box.right, box.bottom - h * .06f) {
            scale(sx, sy, box.centerX(), box.centerY())
            if (old != null) {
                text.alpha = ((1f - swapped) * alpha * 255).toInt()
                drawText(old, box.centerX(), base - travel * swapped, text)
            }
            text.alpha = ((if (old == null) 1f else swapped) * alpha * 255).toInt()
            drawText(press.label, box.centerX(), base + if (old == null) 0f else travel * (1f - swapped), text)
        }
    }

    /** 三次缓出使预览在前几帧就能读清。 */
    private fun ease(ms: Long, duration: Long): Float = (1f - (ms / duration.toFloat()).coerceIn(0f, 1f)).let { 1f - it * it * it }

    private companion object {
        /** 同时缩回的水滴最多几颗，加上按着的一颗。 */
        const val SLOTS = 4
        const val GROW_MS = 118L
        const val LENS_MS = 72L
        const val SWAP_MS = 92L
        const val RIPPLE_MS = 420L
        /** 隔着压到底的水滴看，底下放大多少。 */
        const val LENS = .12f
    }
}
