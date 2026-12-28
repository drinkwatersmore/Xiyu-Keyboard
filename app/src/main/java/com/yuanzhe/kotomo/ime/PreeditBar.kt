/**
 * [INPUT]: 依赖 Candidates 的拼写与光标索引、KeyboardColors 的镜片材质。
 * [OUTPUT]: PreeditBar 绘制拼写、选中片段和光标，回传点击位置。
 * [POS]: 叠在候选栏的预留区域，镜片不改变文字和触摸坐标。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.yuanzhe.kotomo.R

/**
 * The preedit line at the top of the candidate bar (`keys.preedit`): the code being typed as the engine
 * splits it (`ni'hao'shi`), the pieces already chosen in the accent color, and the composition's
 * cursor; a tap on a letter moves the cursor there. The apostrophes are display only.
 *
 * Notes: main thread. It lies over the bar, which moves its candidates down a little meanwhile
 * ([CandidateBar.topSpace]), so it never adds to the keyboard's height; it is gone while nothing
 * is typed.
 */
internal class PreeditBar(context: Context) : View(context) {
    private val res = context.resources
    private val glass = KeyboardColors.barMaterial(context)
    private val pad = res.getDimension(R.dimen.preedit_pad)
    private val ink = KeyboardColors.color(context, R.color.kb_ink)
    private val secondary = KeyboardColors.color(context, R.color.kb_ink_secondary)
    private val accent = KeyboardColors.color(context, R.color.kb_accent)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = res.getDimension(R.dimen.preedit_text)
        letterSpacing = 0.02f
    }
    private val caretPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (accent and 0x00FFFFFF) or (0x24 shl 24) }
    private val box = RectF()

    /** What is shown; null while nothing is typed. */
    var line: Candidates.Preedit? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Whether the caret is drawn (only where the cursor can move inside the code). */
    var caret = false

    /** Called with the composition index a tap put the cursor at. */
    var onCursor: ((Int) -> Unit)? = null

    /** Where each character starts, for taps; and how far the line is scrolled to keep the caret in view. */
    private var starts = FloatArray(0)
    private var scroll = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), res.getDimensionPixelSize(R.dimen.preedit_height))
    }

    override fun onDraw(canvas: Canvas) {
        val l = line ?: return
        if (l.text.isEmpty()) return
        val widths = FloatArray(l.text.length)
        paint.getTextWidths(l.text, widths)
        starts = FloatArray(l.text.length + 1)
        for (i in widths.indices) starts[i + 1] = starts[i] + widths[i]
        val caretX = starts[l.cursor.coerceIn(0, l.text.length)]
        val room = width - pad * 2
        scroll = when {
            starts.last() <= room -> 0f
            caretX - scroll > room -> caretX - room
            caretX - scroll < 0 -> caretX
            else -> scroll.coerceAtMost(starts.last() - room)
        }
        glass?.drawSpelling(canvas, pad * .38f, minOf(width - pad * .76f, starts.last() + pad * 1.24f), height.toFloat())
        val baseline = height / 2f - (paint.descent() + paint.ascent()) / 2
        canvas.save()
        canvas.clipRect(pad / 2, 0f, width - pad / 2, height.toFloat())
        // The chosen pieces sit on a soft tonal chip.
        var i = 0
        while (i < l.text.length) {
            if (!l.locked[i]) { i++; continue }
            var j = i
            while (j < l.text.length && l.locked[j]) j++
            box.set(pad + starts[i] - scroll - 3, height * 0.14f, pad + starts[j] - scroll + 3, height * 0.86f)
            canvas.drawRoundRect(box, box.height() / 2, box.height() / 2, chipPaint)
            i = j
        }
        for (k in l.text.indices) {
            paint.color = when {
                l.locked[k] -> accent
                l.text[k] == '\'' && l.raw[k] < 0 -> secondary
                else -> ink
            }
            canvas.drawText(l.text, k, k + 1, pad + starts[k] - scroll, baseline, paint)
        }
        if (caret && l.cursor < l.text.length) {
            val x = pad + caretX - scroll
            box.set(x - 1.5f, height * 0.18f, x + 1.5f, height * 0.82f)
            canvas.drawRoundRect(box, 1.5f, 1.5f, caretPaint)
        }
        canvas.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val l = line ?: return false
        if (!caret || l.text.isEmpty()) return false
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val x = event.x - pad + scroll
            // The nearest boundary between two characters.
            var best = 0
            for (k in starts.indices) if (kotlin.math.abs(starts[k] - x) < kotlin.math.abs(starts[best] - x)) best = k
            val at = if (best >= l.text.length) Int.MAX_VALUE else l.raw.drop(best).firstOrNull { it >= 0 } ?: Int.MAX_VALUE
            onCursor?.invoke(at)
        }
        return true
    }
}
