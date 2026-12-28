/**
 * [INPUT]: 依赖 KeyboardColors 的字色和 GlassPlates 的材质。
 * [OUTPUT]: CandidateDetailsBar 显示长按候选的读音、来源和操作，回传点中的操作。
 * [POS]: 由输入法服务放在候选栏的位置。底板和操作按钮与面板使用同一套玻璃。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime
import android.content.Context
import android.graphics.Canvas
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.yuanzhe.kotomo.R

/**
 * One action pill shown on [CandidateDetailsBar] (for example switching CJK script `→ 日 天気`,
 * forgetting a learned word, or opening Japanese forms).
 */
data class CandidateAction(val label: String, val onClick: () -> Unit)

/**
 * What [CandidateDetailsBar] shows after a candidate is long-pressed: [info] (reading, source,
 * POS/base form) and zero or more independent [actions] that never crowd each other.
 */
data class CandidateDetailsState(val info: String, val actions: List<CandidateAction> = emptyList())

/**
 * Two-row candidate action strip shown in place of the candidate bar after long-pressing a
 * candidate in the bar or expanded panels.
 *
 * Notes: main thread. Row 1 displays the full [CandidateDetailsState.info] (also set as
 * `contentDescription` for TalkBack and UI tests) and a close button; Row 2 appears only when
 * [CandidateDetailsState.actions] is non-empty and scrolls horizontally so multiple actions
 * (`→ 日/中`, `Forget`, `Forms`) coexist without truncating each other.
 */
class CandidateDetailsBar(context: Context, private val onClose: () -> Unit) : LinearLayout(context) {
    private val res = context.resources
    private val rowHeight = res.getDimensionPixelSize(R.dimen.details_row_height)
    private val padH = res.getDimensionPixelSize(R.dimen.details_pad_h)
    private val actionHeight = res.getDimensionPixelSize(R.dimen.details_action_height)
    private val actionPadH = res.getDimensionPixelSize(R.dimen.details_action_pad_h)
    private val actionGap = res.getDimensionPixelSize(R.dimen.details_action_gap)
    private val density = res.displayMetrics.density
    private val plates = KeyboardColors.plates(context)
    private val board = FusedShape(1.7f * plates.unit)

    private val infoView: TextView
    private val closeButton: ImageView
    private val actionsRow: LinearLayout
    private val actionsScroll: HorizontalScrollView

    /** Current state, or null when hidden. */
    var current: CandidateDetailsState? = null
        private set

    init {
        orientation = VERTICAL
        visibility = GONE
        setWillNotDraw(false)

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = rowHeight
            setPadding(padH, 0, padH / 2, 0)
        }
        infoView = TextView(context).apply {
            textSize = res.getDimension(R.dimen.bar_hint_text) / density
            setTextColor(KeyboardColors.color(context, R.color.kb_ink_secondary))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH / 2, (4 * density).toInt(), padH / 2, (4 * density).toInt())
        }
        closeButton = ImageView(context).apply {
            setImageResource(R.drawable.ic_set_close)
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(KeyboardColors.color(context, R.color.kb_ink))
            contentDescription = context.getString(R.string.candidate_details_close)
            setOnClickListener {
                show(null)
                onClose()
            }
        }
        topRow.addView(infoView, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(closeButton, LayoutParams(rowHeight, rowHeight))
        addView(topRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        actionsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, 0, padH, (6 * density).toInt())
        }
        actionsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = GONE
            addView(actionsRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        addView(actionsScroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** 底板：潮汐是一颗扁水滴，经典是一块小圆角的板。 */
    override fun onDraw(canvas: Canvas) {
        val u = plates.unit
        val w = width - 8f * u
        val h = height - 6f * u
        if (w <= 0f || h <= 0f) return
        if (!plates.tidal) return plates.slab(canvas, 4f * u, 3f * u, w, h, 14f * u)
        val drops = listOf(Drop(4f * u, 3f * u, w, h, minOf(24f * u, h / 2)))
        plates.water(canvas, board.of(drops, u), drops)
    }

    /** Shows [state], or hides the bar when null. */
    fun show(state: CandidateDetailsState?) {
        current = state
        if (state == null) {
            infoView.text = ""
            infoView.contentDescription = null
            actionsRow.removeAllViews()
            actionsScroll.visibility = GONE
            visibility = GONE
            return
        }
        infoView.text = state.info
        infoView.contentDescription = state.info
        actionsRow.removeAllViews()
        if (state.actions.isEmpty()) {
            actionsScroll.visibility = GONE
        } else {
            val textSp = res.getDimension(R.dimen.bar_hint_text) / density
            state.actions.forEachIndexed { i, action ->
                val pill = Pill(context, plates).apply {
                    text = action.label
                    textSize = textSp
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    gravity = Gravity.CENTER
                    minHeight = actionHeight
                    setPadding(actionPadH, 0, actionPadH, 0)

                    setOnClickListener {
                        show(null)
                        onClose()
                        action.onClick()
                    }
                }
                val lp = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, actionHeight).apply {
                    if (i < state.actions.lastIndex) marginEnd = actionGap
                }
                actionsRow.addView(pill, lp)
            }
            actionsScroll.scrollTo(0, 0)
            actionsScroll.visibility = VISIBLE
        }
        visibility = VISIBLE
    }
}

/** 一个操作按钮。潮汐是彩珠，经典是带强调色字的小方板，按下时变浅。 */
@android.annotation.SuppressLint("ViewConstructor", "AppCompatCustomView")
private class Pill(context: Context, private val plates: GlassPlates) : TextView(context) {
    init { setTextColor(if (plates.tidal) plates.onAccent else plates.accent) }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val u = plates.unit
        val h = height - 8f * u
        val w = width - 4f * u
        if (plates.tidal) plates.ball(canvas, 2f * u, 4f * u, w, h, h / 2, plates.flow, if (isPressed) .6f else 1f)
        else if (isPressed) plates.dent(canvas, 0f, 2f * u, width.toFloat(), height - 4f * u, 1f)
        else plates.slab(canvas, 2f * u, 4f * u, w, h, 10f * u)
        super.onDraw(canvas)
    }
}
