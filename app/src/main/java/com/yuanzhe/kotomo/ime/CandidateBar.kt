/**
 * [INPUT]: 依赖候选原文、日文注音、工具动作、KeyboardColors、TideGlass 和 ToolbarGlass。
 * [OUTPUT]: CandidateBar 绘制候选与工具栏，转发选择、滚动和长按。手指在工具栏上每滑过一个图标通知一次 onPass。
 * [POS]: 决定槽位、热区和选中项。空闲时的画面交给 ToolbarGlass，候选出现时立即换成整条胶囊。
 *   候选超出行尾时，只在那一帧开离屏层，让最后一段在箭头前淡出。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.core.content.res.ResourcesCompat
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import com.yuanzhe.kotomo.R

/**
 * Draws the row above the keys: candidates while composing, otherwise the toolbar (with the hide
 * key at its end when [onHide] is set, the microphone before it when [onVoice] is), or a short
 * status [hint].
 *
 * Notes: main thread. As in the design, the first candidate is a highlighted pill (what space
 * commits), the others plain; the row scrolls sideways when dragged, and the arrow at the end
 * opens every candidate ([onExpand]). No candidate takes more than `bar_candidate_max_percent` of
 * the row (A7, device feedback 2026-11-13): a longer one loses its reading first, then the end of
 * its text, so the next candidate always shows beside it. When [show] carries a touch time, the next onDraw records
 * press → candidates drawn in [Probe.candidateDraw].
 */
@SuppressLint("ViewConstructor")
class CandidateBar(
    context: Context,
    private val onPick: (index: Int) -> Unit,
    private val onExpand: () -> Unit,
    private val onTool: (Tool) -> Unit,
    /** Receives a long press on candidate n (show its details). */
    private val onLongPick: (index: Int) -> Unit = {},
    /** Receives a tap on the emoji search's query (leave the search). */
    private val onSearchTap: () -> Unit = {},
) : View(context) {

    private val res = context.resources
    private val tide = KeyboardColors.barMaterial(context)
    private val rail = RailMotion()
    /** 按下时显示玻璃。没有应用主题，或在设置里关掉时不显示。 */
    private val pressable = tide != null && KeyboardColors.pressHighlight
    private val barHeight = res.getDimensionPixelSize(R.dimen.bar_height)
    private val padStart = res.getDimension(R.dimen.bar_pad_start)
    private val pillHeight = res.getDimension(R.dimen.bar_pill_height)
    private val pillGap = res.getDimension(R.dimen.bar_pill_gap)
    private val padFirst = res.getDimension(R.dimen.bar_pill_pad_first)
    private val pad = res.getDimension(R.dimen.bar_pill_pad)
    private val expandWidth = res.getDimension(R.dimen.bar_expand)
    private val toolbarPad = res.getDimension(R.dimen.toolbar_pad)
    private val toolButton = res.getDimension(R.dimen.toolbar_button)
    private val iconSize = res.getDimensionPixelSize(R.dimen.kb_icon)
    private val plates = KeyboardColors.plates(context)
    private val toolbar = ToolbarGlass(plates, iconSize.toFloat())
    private val pressed = FusedShape(1.5f * res.displayMetrics.density)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.bar_text)
        color = KeyboardColors.color(context, R.color.kb_ink)
    }
    /** The candidates' text size relative to the design's (Settings.barTextPercent / 100). */
    var textScale = 1f
        set(value) {
            if (field == value) return
            field = value
            textPaint.textSize = res.getDimension(R.dimen.bar_text) * value
            firstPaint.textSize = textPaint.textSize
            measure()
            invalidate()
        }
    private val firstPaint = Paint(textPaint).apply {
        color = KeyboardColors.color(context, R.color.kb_on_accent_container)
        isFakeBoldText = true
    }
    private val hintPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.bar_hint_text)
        color = KeyboardColors.color(context, R.color.kb_ink_secondary)
    }
    private val tagGap = res.getDimension(R.dimen.bar_lang_gap)
    private val kanaPaint = Paint(hintPaint).apply { textSize = textPaint.textSize * KANA_SCALE }
    private val selectedKanaPaint = Paint(kanaPaint).apply { color = firstPaint.color }
    private var stacked = false
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.bar_lang_text)
        color = KeyboardColors.color(context, R.color.kb_ink_secondary)
    }
    private val firstTagPaint = Paint(tagPaint).apply {
        color = KeyboardColors.color(context, R.color.kb_on_accent_container)
        alpha = 190
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KeyboardColors.color(context, R.color.kb_accent_container) }
    /** 被行尾截断的候选在箭头前淡出。渐变画在局部坐标里，只建一次。 */
    private val fadeWidth = res.getDimension(R.dimen.bar_fade)
    private val fadePaint = Paint().apply {
        shader = LinearGradient(0f, 0f, fadeWidth, 0f, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val inkColor = KeyboardColors.color(context, R.color.kb_ink)

    private fun icon(id: Int) = ResourcesCompat.getDrawable(context.resources, id, context.theme)!!.mutate().apply { setTint(inkColor) }
    private val expandIcon = icon(R.drawable.ic_bar_expand)
    private val collapseIcon = icon(R.drawable.ic_bar_collapse)
    private val searchIcon = icon(R.drawable.ic_key_search)
    private val searchPrompt = res.getString(R.string.emoji_search_prompt)
    private val toolIcons = HashMap<Tool, android.graphics.drawable.Drawable>()

    /**
     * The tools the person put on the toolbar, in order, after More (PLAN §10.10); the bar shows
     * as many as fit ([shownTools]) and the rest wait under More.
     */
    var tools: List<Tool> = Tool.configurable.filter { it !in Tool.offBar }
        set(value) {
            field = value
            invalidate()
        }

    /** The tools the bar has room for: More, then the person's tools while they fit (after the autofill key, if shown). */
    val shownTools: List<Tool>
        get() {
            val room = if (width == 0) Int.MAX_VALUE else ((width - toolbarPad * 2) / toolButton).toInt().coerceAtLeast(2)
            // The fixed microphone ([onVoice]) is not repeated among the tools.
            val own = if (onVoice != null) tools - Tool.VOICE else tools
            return (listOf(Tool.MORE) + own).take(room - slotsBefore - slotsAfter)
        }

    /**
     * Receives a tap on the hide key drawn at the toolbar's end while nothing is typed (close the
     * keyboard); null draws no hide key.
     */
    var onHide: (() -> Unit)? = null
        set(value) {
            field = value
            invalidate()
        }
    private val hideIcon = icon(R.drawable.ic_tool_hide)

    /**
     * Receives a tap on the microphone drawn before the hide key while nothing is typed (voice
     * typing, listening at once); null draws none.
     */
    var onVoice: (() -> Unit)? = null
        set(value) {
            field = value
            invalidate()
        }

    /**
     * The tool whose panel or card is open, or null: its slot is drawn selected in the tool's own
     * look, and More stands in for a tool that is not on the bar.
     */
    var activeTool: Tool? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 选中工具时通知弹层播放它的特效，坐标属于本视图。 */
    internal var onBurst: ((tool: Tool, x: Float, y: Float) -> Unit)? = null
    /** 手指在工具栏上滑到另一个图标时通知一次，用来轻震。 */
    var onPass: (() -> Unit)? = null

    /** 手指下的候选序号，拖动、长按或松手后为 -1。 */
    private var pressedCandidate = -1
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    /** The toolbar slot under the finger while it is down (drawn pressed), or -1. */
    private var pressedSlot = -1

    /** The toolbar slots after the tools: the microphone and the hide key, when set. */
    private val slotsAfter get() = (if (onVoice != null) 1 else 0) + (if (onHide != null) 1 else 0)

    /**
     * Whether autofill suggestions the person put aside wait behind a key at the toolbar's start
     * (A5): a tap on it brings them back ([onAutofill]).
     */
    var autofillWaiting = false
        set(value) {
            field = value
            invalidate()
        }

    /** Receives a tap on the toolbar's autofill key. */
    var onAutofill: (() -> Unit)? = null
    private val autofillIcon = icon(R.drawable.ic_tool_autofill)

    /** The toolbar slots before More: the autofill key, or none. */
    private val slotsBefore get() = if (autofillWaiting) 1 else 0

    private var candidates = emptyList<String>()
    /** 日文注音与上屏原文分开。空串表示该位置不标注。 */
    private var notes = emptyList<String>()
    /** A short language badge drawn beside a Mixed candidate (`中` / `EN` / `日`), by index. */
    private var tags = emptyList<String>()
    /** What is drawn of each candidate, its note and its badge, shortened to the widest allowed cell. */
    private var shownText = emptyList<CharSequence>()
    private var shownNote = emptyList<CharSequence>()
    private var shownTag = emptyList<String>()
    private val maxPercent = res.getInteger(R.integer.bar_candidate_max_percent)
    /** Left edges of the candidates in content coordinates, plus the end of the last one. */
    private var bounds = FloatArray(1)
    private var scroll = 0f
    private var pendingProbe = 0L
    private val box = RectF()

    /** The height kept free above the candidates for the preedit line lying over the bar ([PreeditBar]). */
    var topSpace = 0
        set(value) {
            if (field == value) return
            field = value
            if (notes.isNotEmpty()) measure()
            invalidate()
        }

    /** A short status line shown in place of the toolbar when there are no candidates, or null. */
    var hint: String? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Whether an expanded candidate or segment panel is open in the keyboard's place. */
    var expanded = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 是否能展开成整页候选。手写的候选只在这一行里滑动。 */
    var expandable = true
        set(value) {
            if (field == value) return
            field = value
            measure()
            invalidate()
        }

    /** Called whenever [show] receives a new candidate list (so external details bars close). */
    var onListChanged: (() -> Unit)? = null

    /**
     * The emoji search's query while the keys type into it (PLAN §8.6): drawn with a magnifier
     * before the results ("" shows the prompt); null when not searching. A tap on it leaves the
     * search ([onSearchTap]).
     */
    var search: String? = null
        set(value) {
            field = value
            measure()
            invalidate()
        }

    /** The width the search query takes before the candidates, or 0 when not searching. */
    private fun searchWidth(): Float {
        val q = search ?: return 0f
        return iconSize + pad + (if (q.isEmpty()) hintPaint else textPaint).measureText(q.ifEmpty { searchPrompt }) + pad * 2
    }

    /**
     * The candidate the space key chose (`<mode>.space` = next), drawn as the pill in place of
     * the first one and scrolled into view; null for none. A new list clears it.
     */
    var chosen: Int? = null
        set(value) {
            field = value
            if (value != null && value < candidates.size && width > 0) {
                if (bounds[value] - scroll < 0) scroll = bounds[value] - padStart
                if (bounds[value + 1] - scroll > listEnd) scroll = bounds[value + 1] - listEnd
            }
            invalidate()
        }

    /**
     * [downTime] is the touch that caused the update, or 0.
     * Replaces the candidate list and measures widths for [list], optional [readings] (PLAN §9.3),
     * and optional Mixed-mode [languageTags] (`中` / `EN` / `日`).
     */
    fun show(
        list: List<String>,
        downTime: Long,
        readings: List<String> = emptyList(),
        languageTags: List<String> = emptyList(),
    ) {
        if (list != candidates) {
            scroll = 0f
            chosen = null
            onListChanged?.invoke()
        }
        candidates = list
        notes = readings
        tags = languageTags
        measure()
        if (downTime != 0L) pendingProbe = downTime
        invalidate()
    }

    /**
     * Shortens each candidate to the widest one may be and computes their left edges after the
     * search query, if any.
     * Notes: before the first layout (no width) nothing is shortened; [onSizeChanged] measures again.
     */
    private fun measure() {
        val widest = if (width == 0) Float.MAX_VALUE else (listEnd - padStart) * maxPercent / 100f
        val texts = ArrayList<CharSequence>(candidates.size)
        val shownNotes = ArrayList<CharSequence>(candidates.size)
        val shownTags = ArrayList<String>(candidates.size)
        val availableHeight = minOf(pillHeight, height - topSpace - pillGap)
        stacked = notes.isNotEmpty() && (textPaint.textSize + kanaPaint.textSize) * LINE_SPACING <= availableHeight
        val percent = if (stacked) STACKED_PERCENT else READING_PERCENT
        val noteLimit = if (width == 0) Float.MAX_VALUE else (listEnd - padStart) * percent / 100f
        bounds = FloatArray(candidates.size + 1)
        bounds[0] = padStart + searchWidth()
        candidates.forEachIndexed { i, text ->
            val padding = (if (i == 0) padFirst else pad) * 2
            val room = widest - padding
            val tag = tags.getOrNull(i).orEmpty()
            val tagWidth = if (tag.isEmpty()) 0f else tagGap + tagPaint.measureText(tag)
            val keptTag = if (tag.isNotEmpty() && tagWidth <= room) tag else ""
            val usedTag = if (keptTag.isEmpty()) 0f else tagWidth
            val textRoom = (room - usedTag).coerceAtLeast(0f)
            val textWidth = textPaint.measureText(text)
            val note = notes.getOrNull(i).orEmpty()
            // 注音只显示完整读音，不给省略后的词或半截假名配对。
            val compact = noteLimit - padding - usedTag
            val noteWidth = if (note.isEmpty()) 0f else kanaPaint.measureText(note)
            val combined = if (stacked) maxOf(textWidth, noteWidth) else textWidth + pad / 2 + noteWidth
            val fits = note.isNotEmpty() && combined <= minOf(textRoom, maxOf(textWidth, compact))
            val shown: CharSequence = if (textWidth <= textRoom) text else android.text.TextUtils.ellipsize(text, textPaint, textRoom, android.text.TextUtils.TruncateAt.END)
            texts += shown
            shownNotes += if (fits) note else ""
            shownTags += keptTag
            val content = when {
                fits -> combined
                textWidth <= textRoom -> textWidth
                else -> textPaint.measureText(shown, 0, shown.length)
            }
            bounds[i + 1] = bounds[i] + content + usedTag + padding
        }
        shownText = texts
        shownNote = shownNotes
        shownTag = shownTags
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        toolbar.letGo()
        if (w != oldw || h != oldh) measure()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), barHeight)
    }

    private val listEnd get() = width - if (expandable) expandWidth else padStart

    /** Receives whether the bar shows its toolbar (nothing typed, no hint), each time that changes. */
    var onIdle: ((Boolean) -> Unit)? = null
    private var idle = true
    private val animated get() = android.animation.ValueAnimator.areAnimatorsEnabled()

    override fun onDraw(canvas: Canvas) {
        val nowIdle = search == null && candidates.isEmpty() && hint == null
        if (tide != null) {
            val top = if (nowIdle) 0f else topSpace.toFloat()
            if (rail.advance(top, SystemClock.uptimeMillis(), animated)) postInvalidateOnAnimation()
            // 潮汐空闲时没有整条底板，水滴由 ToolbarGlass 画。
            if (!nowIdle || tide.classic) tide.drawRail(canvas, width.toFloat(), height.toFloat(), rail.value)
        }
        if (!nowIdle) {
            toolbar.close()
        }
        if (nowIdle != idle) {
            idle = nowIdle
            onIdle?.let { listener -> post { listener(nowIdle) } }
        }
        when {
            search != null -> {
                drawSearch(canvas)
                if (candidates.isNotEmpty()) drawCandidates(canvas)
            }
            candidates.isNotEmpty() -> drawCandidates(canvas)
            hint != null -> {
                val baseline = height / 2 - (hintPaint.descent() + hintPaint.ascent()) / 2
                val shown = android.text.TextUtils.ellipsize(hint, hintPaint, width - (padStart + pad) * 2, android.text.TextUtils.TruncateAt.END)
                canvas.drawText(shown, 0, shown.length, padStart + pad, baseline, hintPaint)
            }
            else -> drawToolbar(canvas)
        }
        if (pendingProbe != 0L) {
            Probe.candidateDraw.add(SystemClock.uptimeMillis() - pendingProbe)
            pendingProbe = 0L
        }
    }

    /** Draws the emoji search's magnifier and query (or its prompt) at the start of the row. */
    private fun drawSearch(canvas: Canvas) {
        val q = search ?: return
        drawIcon(canvas, searchIcon, padStart + pad + iconSize / 2f)
        val baseline = height / 2 - (hintPaint.descent() + hintPaint.ascent()) / 2
        val paint = if (q.isEmpty()) hintPaint else textPaint
        canvas.drawText(q.ifEmpty { searchPrompt }, padStart + pad + iconSize + pad, baseline, paint)
    }

    /** 在同一热区内居中排版原文和假名。语言标记始终留在右侧。 */
    private fun drawCandidates(canvas: Canvas) {
        // 拼写出现时文字立即避让。退场时文字与选中镜片一起上移。
        val topInset = if (tide == null) topSpace.toFloat() else maxOf(topSpace.toFloat(), rail.value)
        val center = (height + topInset) / 2f
        val pillHeight = minOf(pillHeight, height - topInset - pillGap)
        val baseline = center - (textPaint.descent() + textPaint.ascent()) / 2
        // While searching, scrolled results stay clear of the query.
        val left = if (search != null) bounds[0] - pad else 0f
        // 只有被截断时才开离屏层，让行尾淡出；放得下时照常直接画。
        val cut = bounds.last() - scroll > listEnd
        val layer = if (cut) canvas.saveLayer(left, 0f, listEnd, height.toFloat(), null) else -1
        canvas.withClip(left, 0f, listEnd, height.toFloat()) {
            shownText.forEachIndexed { i, text ->
                val x = bounds[i] - scroll
                if (x > listEnd || bounds[i + 1] - scroll < 0) return@forEachIndexed
                val inset = if (i == 0) padFirst else pad
                val selected = i == (chosen ?: 0)
                if (i == pressedCandidate && pressable) drawPressed(this, x, bounds[i + 1] - scroll, center, pillHeight)
                else if (selected) {
                    val top = center - pillHeight / 2
                    box.set(x, top, bounds[i + 1] - scroll, top + pillHeight)
                    if (tide == null) drawRoundRect(box, pillHeight / 2, pillHeight / 2, pillPaint)
                    else {
                        val bar = this@CandidateBar
                        val h = minOf(bar.pillHeight, bar.height - rail.value - pillGap * 2)
                        tide.drawLens(this, x, (bar.height + rail.value - h) / 2, box.width(), h)
                    }
                }
                val textAdvance = textPaint.measureText(text, 0, text.length)
                val note = shownNote.getOrNull(i) ?: ""
                val below = stacked && note.isNotEmpty()
                val noteWidth = if (note.isEmpty()) 0f else kanaPaint.measureText(note, 0, note.length)
                val span = if (below) maxOf(textAdvance, noteWidth) else textAdvance
                val textY = if (below) baseline - kanaPaint.textSize * LINE_SPACING / 2 else baseline
                drawText(text, 0, text.length, x + inset + (span - textAdvance) / 2, textY, if (selected) firstPaint else textPaint)
                if (note.isNotEmpty()) {
                    val noteX = x + inset + if (below) (span - noteWidth) / 2 else textAdvance + pad / 2
                    val noteY = if (below) center + textPaint.textSize * LINE_SPACING / 2 -
                        (kanaPaint.ascent() + kanaPaint.descent()) / 2 else baseline
                    drawText(note, 0, note.length, noteX, noteY, if (selected) selectedKanaPaint else kanaPaint)
                }
                val tag = shownTag.getOrNull(i) ?: ""
                if (tag.isNotEmpty()) {
                    val tagX = bounds[i + 1] - scroll - inset - tagPaint.measureText(tag)
                    drawText(tag, tagX, textY, if (selected) firstTagPaint else tagPaint)
                }
            }
        }
        if (cut) {
            canvas.withTranslation(listEnd - fadeWidth, 0f) { drawRect(0f, 0f, fadeWidth, height.toFloat(), fadePaint) }
            canvas.restoreToCount(layer)
        }
        if (expandable) drawIcon(canvas, if (expanded) collapseIcon else expandIcon, listEnd + expandWidth / 2, center)
    }

    /** Spreads the shown tools from one end of the bar to the other (one tool sits at the start). */
    private fun toolCenters(count: Int): List<Float> {
        val start = toolbarPad + toolButton / 2
        val end = width - toolbarPad - toolButton / 2
        return (0 until count).map { if (count == 1) start else start + (end - start) * it / (count - 1) }
    }

    /** 按住的候选是一片清透的玻璃：经典为小方板，潮汐为压扁的水滴。 */
    private fun drawPressed(canvas: Canvas, start: Float, end: Float, center: Float, h: Float) {
        val high = minOf(h, 34f * plates.unit)
        if (plates.tidal) plates.squash(canvas, pressed, (start + end) / 2, center, end - start - 4f * plates.unit, high, 1f)
        else plates.slab(canvas, start + plates.unit, center - high / 2, end - start - 2f * plates.unit, high, high * .32f, .34f, lift = 2f)
    }

    /** 把各槽的图标、位置和选中项交给 [toolbar]。未应用主题时只画图标。 */
    private fun drawToolbar(canvas: Canvas) {
        val shown = shownTools
        val centers = toolCenters(shown.size + slotsBefore + slotsAfter)
        val slots = ArrayList<ToolSlot>(centers.size)
        if (autofillWaiting) slots += ToolSlot(autofillIcon, null)
        shown.forEach { tool -> slots += ToolSlot(toolIcons.getOrPut(tool) { icon(tool.icon) }, tool) }
        if (onVoice != null) slots += ToolSlot(toolIcons.getOrPut(Tool.VOICE) { icon(Tool.VOICE.icon) }, Tool.VOICE)
        if (onHide != null) slots += ToolSlot(hideIcon, null)
        if (tide == null) return slots.forEachIndexed { i, slot -> drawIcon(canvas, slot.icon, centers[i]) }
        val now = SystemClock.uptimeMillis()
        val open = activeTool?.let { tool -> slots.indexOfFirst { it.tool == tool }.takeIf { it >= 0 } ?: slotsBefore } ?: -1
        if (toolbar.draw(canvas, width.toFloat(), height.toFloat(), rail.value, centers, slots, open, now, animated)) postInvalidateOnAnimation()
    }
    private fun drawIcon(canvas: Canvas, icon: android.graphics.drawable.Drawable, centerX: Float, centerY: Float = height / 2f) {
        val l = (centerX - iconSize / 2).toInt()
        val t = (centerY - iconSize / 2).toInt()
        icon.setBounds(l, t, l + iconSize, t + iconSize)
        icon.draw(canvas)
    }

    private var downX = 0f
    private var lastX = 0f
    private var dragging = false
    private var longPressed = false
    private val longPress = Runnable {
        if (dragging || candidates.isEmpty() || downX >= listEnd) return@Runnable
        val index = candidateAt(downX).takeIf { it >= 0 } ?: return@Runnable
        longPressed = true
        pressedCandidate = -1
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLongPick(index)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                lastX = event.x
                dragging = false
                longPressed = false
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                // A toolbar button shows it is pressed while the finger is on it.
                pressedSlot = toolbarSlotAt(event.x)
                pressedCandidate = if (event.x < listEnd) candidateAt(event.x) else -1
                if (pressable && pressedSlot >= 0) toolbar.press(pressedSlot, toolCenters(shownTools.size + slotsBefore + slotsAfter), event.eventTime)
                if (pressedSlot >= 0) invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (candidates.isNotEmpty()) {
                if (!dragging && kotlin.math.abs(event.x - downX) > touchSlop) {
                    dragging = true
                    pressedCandidate = -1
                    removeCallbacks(longPress)
                }
                if (dragging) {
                    val max = (bounds.last() + pad - listEnd).coerceAtLeast(0f)
                    scroll = (scroll - (event.x - lastX)).coerceIn(0f, max)
                    invalidate()
                }
                lastX = event.x
            } else if (pressable && pressedSlot >= 0 &&
                (lastX != downX || kotlin.math.abs(event.x - downX) > touchSlop)) {
                lastX = event.x
                if (toolbar.slide(event.x, toolCenters(shownTools.size + slotsBefore + slotsAfter), event.eventTime, animated)) onPass?.invoke()
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                releaseSlot()
                pressedCandidate = -1
                if (!dragging && !longPressed) tap(event.x)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                toolbar.letGo()
                releaseSlot()
                pressedCandidate = -1
            }
        }
        return true
    }

    /** [x] 处的候选序号。没有候选或落在空白处时为 -1。 */
    private fun candidateAt(x: Float): Int {
        val at = x + scroll
        return candidates.indices.firstOrNull { at >= bounds[it] && at < bounds[it + 1] } ?: -1
    }

    /** The toolbar slot at [x] while the toolbar is shown, or -1. */
    private fun toolbarSlotAt(x: Float): Int {
        if (candidates.isNotEmpty() || hint != null || search != null) return -1
        val centers = toolCenters(shownTools.size + slotsBefore + slotsAfter)
        val i = centers.indices.minByOrNull { kotlin.math.abs(centers[it] - x) } ?: return -1
        return if (kotlin.math.abs(centers[i] - x) <= toolButton / 2) i else -1
    }

    private fun releaseSlot() {
        if (pressedSlot < 0) return
        toolbar.lift(SystemClock.uptimeMillis(), animated)
        pressedSlot = -1
        invalidate()
    }

    /** 移除视图时丢弃尚未结束的工具按压。 */
    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        toolbar.close()
        pressedSlot = -1
        super.onDetachedFromWindow()
    }

    private fun tap(x: Float) {
        if (search != null && x < padStart + searchWidth()) return onSearchTap()
        when {
            search != null && candidates.isEmpty() -> Unit
            candidates.isNotEmpty() -> if (expandable && x >= listEnd) {
                onExpand()
            } else {
                val index = candidateAt(x)
                if (index >= 0) onPick(index)
            }
            hint == null -> {
                val shown = shownTools
                val centers = toolCenters(shown.size + slotsBefore + slotsAfter)
                val i = centers.indices.minByOrNull { kotlin.math.abs(centers[it] - x) } ?: return
                if (kotlin.math.abs(centers[i] - x) > toolButton / 2) return
                val after = slotsBefore + shown.size
                val tool = if (i in slotsBefore until after) shown[i - slotsBefore] else if (onVoice != null && i == after) Tool.VOICE else null
                val fresh = tool != activeTool && pressable && animated
                when {
                    i < slotsBefore -> onAutofill?.invoke()
                    i >= after -> if (tool != null) onVoice?.invoke() else onHide?.invoke()
                    else -> onTool(shown[i - slotsBefore])
                }
                // 工具没打开、只换来一句提示时，特效会盖住那句话。
                if (tool != null && fresh && hint == null) onBurst?.invoke(tool, centers[i], height / 2f)
            }
        }
    }
}

/** 假名随主字大小缩放，两行共用行距系数。 */
private const val KANA_SCALE = .56f
private const val LINE_SPACING = 1.16f

/** 并排注音占三分之一行。分行注音允许较长的词，仍给下一项留出半行。 */
private const val READING_PERCENT = 34
private const val STACKED_PERCENT = 45
