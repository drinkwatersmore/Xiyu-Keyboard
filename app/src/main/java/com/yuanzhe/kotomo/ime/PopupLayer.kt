/**
 * [INPUT]: 依赖 GlassPreview、ChoicePlate、ToolBurst 和 GlassPlates。按键的位置、底色和字来自 KeyboardView。
 * [OUTPUT]: PopupLayer 画按键预览、长按选单、角标、光标放大镜和工具选中的一瞬。
 * [POS]: 盖满整个输入窗口的最上层，从不接收触摸，所以预览能伸进候选栏。手势由 KeyboardView 判定。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import com.yuanzhe.kotomo.R

/**
 * Draws what stands over the keys: the pressed key's preview, the long-press popup (a row of
 * choices, one highlighted), the badge of a backspace drag and the cursor's loupe.
 *
 * Notes: main thread; it covers the whole input view and never takes touches, so it can rise
 * above the top row into the candidate bar. Coordinates are its own.
 */
@SuppressLint("ViewConstructor")
class PopupLayer(context: Context) : View(context) {
    private val res = context.resources
    private val unit = res.displayMetrics.density
    private val plates = KeyboardColors.plates(context)
    private val base = KeyboardColors.color(context, R.color.kb_background)
    private val inkColor = KeyboardColors.color(context, R.color.kb_ink)
    private val cell = res.getDimension(R.dimen.kb_popup_cell)
    private val plateHeight = res.getDimension(R.dimen.kb_popup_height)
    private val lift = res.getDimension(R.dimen.kb_popup_lift)
    private val popupText = res.getDimension(R.dimen.kb_popup_text)
    private val wordText = res.getDimension(R.dimen.kb_popup_word)
    private val captionSize = res.getDimension(R.dimen.kb_hint_text)
    private val previewText = res.getDimension(R.dimen.kb_preview_text)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val caretPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = plates.accent }
    private val fullWidth = context.getString(R.string.popup_full_width)
    private val halfWidth = context.getString(R.string.popup_half_width)
    private val shape = FusedShape(1.7f * unit)

    init {
        isClickable = false
        isFocusable = false
    }

    /* ==================== 工具的一瞬 ==================== */

    private val burst = ToolBurst(plates)
    /** 特效跟着它走。工具打开后窗口会长高，工具栏在窗口里的位置随之改变。 */
    private var burstHost: View? = null

    /**
     * 播放工具被选中的一瞬。[x]、[y] 属于 [view]，每一帧按它当时的位置画。
     * 面板随即打开，特效画在它上面，不推迟工具的动作。
     */
    fun burst(tool: Tool, x: Float, y: Float, view: View) {
        if (!KeyboardColors.pressHighlight || !plates.moving) return
        burstHost = view
        burst.play(tool, x, y)
        invalidate()
    }

    /** 画这一瞬的当前帧，返回是否还需要下一帧。放完就放开所属的视图。 */
    private fun drawBurst(canvas: Canvas, now: Long): Boolean {
        val host = burstHost ?: return false
        val here = IntArray(2).also(host::getLocationInWindow)
        val there = IntArray(2).also(::getLocationInWindow)
        val next = burst.draw(canvas, now, width.toFloat(), (here[0] - there[0]).toFloat(), (here[1] - there[1]).toFloat())
        if (!next) burstHost = null
        return next
    }

    /* ==================== 是否有东西浮着 ==================== */

    /** Notifies listeners whenever a long-press popup or key preview is drawn on this layer. */
    var onOverlayActive: ((Boolean) -> Unit)? = null
    private var overlayActive = false

    private fun refresh() {
        val active = labels.isNotEmpty() || previewing || badge != null || loupe != null
        if (active != overlayActive) {
            overlayActive = active
            onOverlayActive?.invoke(active)
        }
        invalidate()
    }

    /** Maps a key of [view] to this layer's coordinates. */
    private fun boxOf(key: PlacedKey, view: View): RectF {
        val here = IntArray(2).also(view::getLocationInWindow)
        val there = IntArray(2).also(::getLocationInWindow)
        val dx = (here[0] - there[0]).toFloat()
        val dy = (here[1] - there[1]).toFloat()
        return RectF(key.left + dx, key.top + dy, key.right + dx, key.bottom + dy)
    }

    /** 中心在键盘坐标 ([x], [y]) 的键现在由弹层画，键盘不要重复画。 */
    internal fun carries(x: Float, y: Float): Boolean =
        preview.carries(x, y) || plates.tidal && labels.isNotEmpty() && popupKey?.let { it.centerX == x && it.centerY == y } == true

    /* ==================== 预览字和角标 ==================== */

    private val preview = GlassPreview(plates, inkColor, base)
    private var previewing = false
    /** 浮在退格键上方的短字，例如“−2”，和它的位置。 */
    private var badge: String? = null
    private val badgeBox = RectF()
    private var badgeHost: KeyboardView? = null

    /** Shows [label] over the pressed [key], so the finger does not hide what it types. */
    fun showPreview(label: String, key: PlacedKey, view: KeyboardView, flick: Int = 0) {
        badge = null
        preview.show(view, key, boxOf(key, view), label, flick, SystemClock.uptimeMillis())
        previewing = true
        refresh()
    }

    /** 预览跟着手指走一小段，不改变手势阈值。 */
    internal fun trackFlick(distance: Float) {
        if (previewing && plates.moving && preview.track(distance)) invalidate()
    }

    /** Shows a short [text] (for example "−2" words) over [key], or hides it for null. */
    fun showBadge(text: String?, key: PlacedKey, view: KeyboardView) {
        if (text == null) return hidePreview()
        preview.reset()
        previewing = false
        badge = text
        badgeHost = view
        val k = boxOf(key, view)
        val w = maxOf(k.width() + 6f * unit, 52f * unit)
        val x = (k.centerX() - w / 2).coerceIn(2f * unit, maxOf(2f * unit, width - w - 2f * unit))
        val y = (k.top - BADGE_HEIGHT * unit - 7f * unit).coerceAtLeast(2f * unit)
        badgeBox.set(x, y, x + w, y + BADGE_HEIGHT * unit)
        refresh()
    }

    /** 收起预览。[retract] 为真时潮汐的水滴慢慢缩回，取消触摸时立即清空。 */
    fun hidePreview(retract: Boolean = false) {
        if (!previewing && badge == null) return
        preview.clear(retract, SystemClock.uptimeMillis())
        previewing = false
        badge = null
        refresh()
    }

    /** 键盘不再显示：正在缩回的水滴也立即清空，键由键盘自己画。 */
    internal fun settle() {
        preview.reset()
        previewing = false
        refresh()
    }

    /* ==================== 光标放大镜 ==================== */

    /** The loupe's text around the cursor and where the cursor is in it. */
    private var loupe: Pair<String, Int>? = null
    private val loupePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }

    /**
     * Shows the loupe above the keys: [text] (a few characters each side of the cursor) magnified,
     * with the cursor drawn after [caret] characters, as the space bar moves it.
     */
    fun showLoupe(text: String, caret: Int) {
        loupe = text to caret.coerceIn(0, text.length)
        refresh()
    }

    fun hideLoupe() {
        if (loupe == null) return
        loupe = null
        refresh()
    }

    /* ==================== 长按选单 ==================== */

    private var labels = emptyList<String>()
    private var captions = emptyList<String?>()
    private val plate = ChoicePlate(plates)
    private val menuMotion = if (plates.tidal) ChoiceMotion() else null
    private var popupHost: KeyboardView? = null
    private var popupKey: PlacedKey? = null
    /** 选单展开后的位置、按着的键，以及展开的起点。 */
    private val plateBox = RectF()
    private val keyBox = RectF()
    private val fromBox = RectF()
    private var left = 0f
    private var cellWidth = cell
    private var labelSize = popupText

    /** Index of the highlighted choice. */
    var selected = 0
        private set

    /**
     * Opens the popup above [key] of [view].
     * Inputs: 有一个选项长过一格时，全部选项改用小一号的字，格子按最长的一个加宽。
     * Returns: the visual slot-to-caller choice index mapping produced by [Layout.placePopup].
     */
    fun show(labels: List<String>, selected: Int, key: PlacedKey, view: KeyboardView, reorder: Boolean = true): List<Int> {
        val box = boxOf(key, view)
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = popupText
        val words = labels.any { textPaint.measureText(it) > cell * .82f }
        labelSize = if (words) wordText else popupText
        textPaint.textSize = labelSize
        val widest = if (words) maxOf(cell, labels.maxOf(textPaint::measureText) + 22f * unit) else cell
        val placed = Layout.placePopup(labels.size, selected, box.centerX(), width.toFloat(), widest, reorder)
        val ordered = placed.order.map(labels::get)
        fromBox.set(preview.bubble() ?: RectF(box.left, box.top - 40f * unit, box.right, box.top - 5f * unit))
        preview.reset()
        previewing = false
        badge = null
        this.labels = ordered
        captions = Layout.widthMarks(ordered).map { full -> full?.let { if (it) fullWidth else halfWidth } }
        this.selected = placed.selected
        cellWidth = placed.cellWidth
        left = placed.left
        popupHost = view
        popupKey = key
        keyBox.set(box)
        val top = (box.top - plateHeight - lift).coerceAtLeast(2f * unit)
        val right = left + ordered.size * cellWidth
        plateBox.set(maxOf(2f * unit, left - PLATE_PAD * unit), top, minOf(width - 2f * unit, right + PLATE_PAD * unit), top + plateHeight)
        menuMotion?.open(this.selected, SystemClock.uptimeMillis())
        refresh()
        view.invalidate()
        return placed.order
    }

    /** Highlights the choice under [x] (clamped to the ends). */
    fun track(x: Float) {
        if (labels.isEmpty()) return
        val index = ((x - left) / cellWidth).toInt().coerceIn(0, labels.lastIndex)
        if (menuMotion != null) {
            menuMotion.move(index, (x - left) / cellWidth, SystemClock.uptimeMillis())
            invalidate()
        }
        if (index != selected) {
            selected = index
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            invalidate()
        }
    }

    /** 收起选单。[commit] 为真时潮汐的底板缩回键里，选项的字立即丢弃。 */
    fun hide(commit: Boolean = false) {
        menuMotion?.close(SystemClock.uptimeMillis(), commit && labels.isNotEmpty() && menuAnimated())
        captions = emptyList()
        labels = emptyList()
        popupHost?.invalidate()
        refresh()
    }

    /** 高亮或系统动画关闭时，选单直接显示在最终位置。 */
    private fun menuAnimated() = KeyboardColors.pressHighlight && plates.moving

    /* ==================== 绘制 ==================== */

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        var next = drawBurst(canvas, now)
        loupe?.let { (text, caret) -> drawLoupe(canvas, text, caret) }
        next = preview.draw(canvas, now, width.toFloat(), previewText) || next
        badge?.let { drawBadge(canvas, it) }
        if (labels.isNotEmpty() || menuMotion?.closing == true) next = drawMenu(canvas, now) || next
        if (next) postInvalidateOnAnimation()
    }

    /**
     * 在 [path] 里铺上没有字的底色，略微放大，再在上面画水。这样水可以很透，底下的字也不会和上面的字叠在一起。
     * Inputs: [host] 为空时整块用纯色，用在盖住候选栏的地方。键盘以上的区域也是纯色。
     */
    private fun backdrop(canvas: Canvas, path: Path, host: KeyboardView?, box: RectF) {
        canvas.withClip(path) {
            drawColor(base)
            if (host == null) return@withClip
            val here = IntArray(2).also(host::getLocationInWindow)
            val there = IntArray(2).also(this@PopupLayer::getLocationInWindow)
            val dx = (here[0] - there[0]).toFloat()
            val dy = (here[1] - there[1]).toFloat()
            translate(dx, dy)
            host.drawScene(this, if (plates.tidal) MENU_LENS else 1f, box.centerX() - dx, box.centerY() - dy)
        }
    }
    private fun drawMenu(canvas: Canvas, now: Long): Boolean {
        val next = menuMotion?.advance(now, menuAnimated()) == true
        val opacity = menuMotion?.opacity ?: 1f
        if (opacity <= 0f) return next
        plate.draw(canvas, plateBox, keyBox, fromBox, menuMotion) { c, path -> backdrop(c, path, popupHost, plateBox) }
        if (labels.isEmpty()) return next
        val key = popupKey
        if (plates.tidal && key != null) canvas.withTranslation(keyBox.left - key.left, keyBox.top - key.top) {
            popupHost?.drawLegend(this, key.centerX, key.centerY, .5f, 0f)
        }
        // 底板还没展开到格子时先不写字，两三帧之后全部出现。
        val shown = ((menuMotion?.grow ?: 1f) * 1.8f - .8f).coerceIn(0f, 1f)
        val center = menuMotion?.center ?: (selected + .5f)
        plate.lens(canvas, left + center * cellWidth, plateBox.centerY(), cellWidth, plateBox.height(), menuMotion?.stretch ?: 0f, shown)
        drawLabels(canvas, shown)
        return next
    }

    /** 写选项。有全角半角之分的，在字下面注明。 */
    private fun drawLabels(canvas: Canvas, shown: Float) = labels.forEachIndexed { i, label ->
        val x = left + (i + .5f) * cellWidth
        val on = i == selected
        textPaint.typeface = if (labelSize == wordText) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textPaint.color = if (on) plates.onAccent else inkColor
        textPaint.alpha = (255 * shown).toInt()
        val caption = captions.getOrNull(i)
        textPaint.textSize = if (caption != null) labelSize * .82f else labelSize
        fitLabel(textPaint, label, cellWidth, plateBox.height())
        val center = plateBox.centerY() - if (caption != null) plateBox.height() * .10f else 0f
        canvas.drawText(label, x, center - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
        if (caption == null) return@forEachIndexed
        captionPaint.color = textPaint.color
        captionPaint.textSize = captionSize
        fitLabel(captionPaint, caption, cellWidth, plateBox.height())
        canvas.drawText(caption, x, plateBox.centerY() + plateBox.height() * .24f - (captionPaint.ascent() + captionPaint.descent()) / 2, captionPaint)
    }

    /** 角标和放大镜共用的一块玻璃。[host] 是它盖住的键盘，盖在候选栏上时为空。 */
    private fun plainPlate(canvas: Canvas, box: RectF, host: KeyboardView?) {
        if (!plates.tidal) return plates.slab(canvas, box.left, box.top, box.width(), box.height(), 12f * unit, if (plates.dark) .92f else .94f, lift = 3f)
        val drops = listOf(Drop(box.left, box.top, box.width(), box.height(), box.height() / 2))
        val path = shape.of(drops, unit)
        backdrop(canvas, path, host, box)
        plates.water(canvas, path, drops, .6f, strength = plates.rest, lift = 3)
    }
    private fun drawBadge(canvas: Canvas, text: String) {
        plainPlate(canvas, badgeBox, badgeHost)
        textPaint.typeface = Typeface.DEFAULT
        textPaint.color = inkColor
        textPaint.textSize = popupText
        fitLabel(textPaint, text, badgeBox.width(), badgeBox.height() * 1.2f)
        canvas.drawText(text, badgeBox.centerX(), badgeBox.centerY() - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
    }

    /** 光标始终在镜片中央，文字从它下面移过。 */
    private fun drawLoupe(canvas: Canvas, text: String, caret: Int) {
        val size = popupText * 1.15f
        loupePaint.textSize = size
        loupePaint.color = inkColor
        val w = minOf(width * .86f, maxOf(loupePaint.measureText(text) + size * 1.6f, size * 6))
        val h = size * 2.1f
        val box = RectF((width - w) / 2, 6f * unit, (width + w) / 2, 6f * unit + h)
        plainPlate(canvas, box, null)
        canvas.withClip(box.left + size * .5f, box.top, box.right - size * .5f, box.bottom) {
            drawText(text, box.centerX() - loupePaint.measureText(text, 0, caret), box.centerY() - (loupePaint.descent() + loupePaint.ascent()) / 2, loupePaint)
            drawRoundRect(box.centerX() - unit, box.top + h * .18f, box.centerX() + unit, box.top + h * .82f, unit, unit, caretPaint)
        }
    }

    private companion object {
        /** 选单底板两头比选项多出的宽度，和角标的高，单位 dp。 */
        const val PLATE_PAD = 7f
        const val BADGE_HEIGHT = 38f
        /** 隔着潮汐的弹层看，底下放大多少倍。 */
        const val MENU_LENS = 1.12f
    }
}
