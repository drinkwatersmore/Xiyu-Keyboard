/**
 * [INPUT]: 依赖 Layout、KeyboardColors、GlassKeys、LiquidShape、KeyMotion、KeyFeedback 与 PopupLayer。
 * [OUTPUT]: 提供 KeyboardView、ShiftState、InputRoot 和 FloatGrip。keysHeight 在首次布局前也按行高算出。
 * [POS]: 将触摸映射到服务动作。按键形变与背景柔光独立调度，不修改布局。PopupLayer 正在画的键这里跳过，并向它提供底色和键上的字。
 *        underBar 让键盘向下盖住系统导航条，背景画到屏幕底，那里不放键、不接触摸；面板取 keysHeight。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import kotlin.math.roundToInt
import androidx.core.content.res.ResourcesCompat
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.graphics.Rect
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.settings.DeleteReach
import com.yuanzhe.kotomo.settings.Feel
import com.yuanzhe.kotomo.settings.Gestures
import com.yuanzhe.kotomo.settings.KeyStyle
import com.yuanzhe.kotomo.settings.KeyWeight
import com.yuanzhe.kotomo.settings.PrimaryLanguage
import com.yuanzhe.kotomo.settings.Shortcut

/** Shift states: off, one capital, or locked capitals. */
enum class Shift { OFF, ONCE, LOCKED }

/**
 * Tracks the Shift key's Gboard-style state machine across taps, single-letter consumption, and
 * auto-capitalization.
 *
 * Notes: main thread; pure state, unit-tested. A single tap toggles [Shift.OFF] ↔ [Shift.ONCE];
 * two Shift taps within [DOUBLE_TAP_MS] with no other key in between enter [Shift.LOCKED]
 * (including starting from auto-caps [Shift.ONCE], where the first tap turns Shift off and the
 * quick second tap locks); a tap on [Shift.LOCKED] turns Shift off without arming a re-lock.
 */
class ShiftState {
    var state: Shift = Shift.OFF
        private set

    private var lastTapAt: Long = 0L
    private var lockEligible: Boolean = false

    /**
     * Applies a tap on the Shift key at [at] (uptime milliseconds).
     *
     * Inputs: [at] the event uptime in milliseconds.
     * Returns: the resulting [Shift] state.
     */
    fun tap(at: Long): Shift {
        val quick = lockEligible && (at - lastTapAt) in 0L until DOUBLE_TAP_MS
        when (state) {
            Shift.OFF -> if (quick) {
                state = Shift.LOCKED
                cancelDoubleTap()
            } else {
                state = Shift.ONCE
                lockEligible = true
                lastTapAt = at
            }
            Shift.ONCE -> if (quick) {
                state = Shift.LOCKED
                cancelDoubleTap()
            } else {
                state = Shift.OFF
                lockEligible = true
                lastTapAt = at
            }
            Shift.LOCKED -> {
                state = Shift.OFF
                cancelDoubleTap()
            }
        }
        return state
    }

    /** Consumes a one-letter [Shift.ONCE] after a character is typed and cancels pending double-tap. */
    fun consumeOnce() {
        if (state == Shift.ONCE) state = Shift.OFF
        cancelDoubleTap()
    }

    /**
     * Updates Shift for field auto-capitalization while preserving [Shift.LOCKED].
     *
     * Inputs: [caps] whether the field asks for a capital at the cursor.
     */
    fun applyAutoCaps(caps: Boolean) {
        if (state == Shift.LOCKED) return
        val next = if (caps) Shift.ONCE else if (state == Shift.ONCE) Shift.OFF else state
        if (next != state) {
            state = next
            cancelDoubleTap()
        }
    }

    /** Disarms any pending double-tap lock window (e.g., when another key or mode switch occurs). */
    fun cancelDoubleTap() {
        lockEligible = false
        lastTapAt = 0L
    }

    /** Resets Shift to [Shift.OFF] and clears any pending double-tap state. */
    fun reset() {
        state = Shift.OFF
        cancelDoubleTap()
    }

    companion object {
        /** Two Shift taps closer than this lock capitals. */
        const val DOUBLE_TAP_MS = 400L
    }
}

/** 背景两帧之间至少隔这么久，单位毫秒。60 赫兹的屏幕因此每帧都画，120 赫兹的隔一帧画一次。 */
private const val DRIFT_GAP = 10L
/** 背景一帧最多往前走这么久，单位毫秒。 */
private const val LONGEST_STEP = 50L
/** Keys never shrink below this share of their height to fit a height limit. */
private const val MIN_FIT = 0.6f
/** A held backspace deletes one letter per this many milliseconds, at the designed speed. */
private const val REPEAT_INTERVAL = 50L
/** Held backspace deletes several words at a time after this many letters (about 0.6 s, iPhone). */
private const val WORD_DELETE_AFTER = 12
/** And then [WORD_DELETE_COUNT] words per this many milliseconds: faster than letter by letter. */
private const val WORD_DELETE_INTERVAL = 110L
private const val WORD_DELETE_COUNT = 3
/** Held on (about 2.5 s in all), it deletes whole lines, one per [LINE_DELETE_INTERVAL]. */
private const val LINE_DELETE_AFTER = WORD_DELETE_AFTER + 17
private const val LINE_DELETE_INTERVAL = 450L
/** The room one word's pulse takes when several words go at once (a swipe from backspace): pulse and gap. */
private const val WORD_PULSE_SPACE_MS = 34
/** The key preview balloon's bubble, as multiples of the key's width and height (iPhone's proportions). */
/** The Return styles drawn in the accent color (iPhone's blue key); the others look like function keys. */
private val ACTION_ENTER = setOf(EnterStyle.SEARCH, EnterStyle.SEND, EnterStyle.GO, EnterStyle.DONE)
/** What the held emoji key offers, in order: every language (null), then each alone. */
private val LANGUAGES = listOf(null, PrimaryLanguage.CHINESE, PrimaryLanguage.JAPANESE, PrimaryLanguage.ENGLISH)
/** On the trackpad, one character per this many space-bar cursor steps (finer control than the plain drag). */
private const val TRACKPAD_STEP = 0.8f
/** On the trackpad, one line per this share of a key's height. */
private const val TRACKPAD_LINE = 0.9f
/** The share of a key's width and height a label may fill, and of its height a corner hint may (largest font scale). */
private const val LABEL_MAX_WIDTH = 0.86f
private const val LABEL_MAX_HEIGHT = 0.6f
private const val HINT_MAX_HEIGHT = 0.24f
/** The share of the width a label keeps on a key with a corner hint. */
private const val HINTED_LABEL_WIDTH = 0.78f

/** The typeface of the key labels at [weight]: the phone's own font, lighter or bolder. */
private fun typefaceOf(weight: KeyWeight): Typeface = when {
    weight == KeyWeight.REGULAR -> Typeface.DEFAULT
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P ->
        Typeface.create(Typeface.DEFAULT, if (weight == KeyWeight.LIGHT) 300 else 600, false)
    else -> Typeface.create(if (weight == KeyWeight.LIGHT) "sans-serif-light" else "sans-serif-medium", Typeface.NORMAL)
}

/**
 * Shrinks [paint]'s text size so [label] fits a key of [width] × [height] px: labels keep their
 * theme size until a large font scale would make them overflow the key.
 */
internal fun fitLabel(paint: Paint, label: String, width: Float, height: Float) {
    val maxWidth = width * LABEL_MAX_WIDTH
    val measured = paint.measureText(label)
    if (measured > maxWidth) paint.textSize *= maxWidth / measured
    paint.textSize = minOf(paint.textSize, height * LABEL_MAX_HEIGHT)
}

/**
 * Draws one keyboard page as in the design and turns touches into key actions.
 *
 * Notes: main thread. A tap reports the key's action on release. A long press on a key with
 * choices ([Key.more]) opens a popup on
 * [popupLayer]: sliding picks a choice and releasing types it, as on Gboard. Holding Backspace
 * repeats. A second finger finishes the first key at once, so fast typing never drops a key. Every
 * touch down is timed to the next onDraw for [Probe.keyDraw]. In [split] mode the rows are two
 * halves of fixed width at the edges (the design's thumb zones), clear of a [hinge], and the keys
 * are lower; elsewhere the keys keep within [maxWidth] and shrink to [heightLimit].
 */
@SuppressLint("ViewConstructor")
class KeyboardView(
    context: Context,
    private val popupLayer: PopupLayer,
    /** Receives a key action; `longPress` is true for popup choices and repeats; `downTime` is the touch's uptime. */
    private val onKey: (action: KeyAction, longPress: Boolean, downTime: Long) -> Unit,
) : View(context) {

    var layout: Layout = Layout.letters(Mode.MIXED, shifted = false)
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            requestLayout()
            invalidate()
            if (isAttachedToWindow) access.invalidateRoot()
        }

    var split = false
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            requestLayout()
            invalidate()
        }

    /** Key height as a share of the design's (Settings.heightPercent / 100). */
    var heightScale = 1f
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            requestLayout()
        }

    /**
     * The height of the system's bar below the keys, in pixels, that this view reaches down over.
     * The background (Classic Glass's lights, Tidal Glass's water) is drawn there too, so the keyboard
     * runs to the bottom of the screen; no key is placed in it.
     * Notes: set by KotomoService from the window's insets while the keys are shown.
     */
    var underBar = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /**
     * The height of the keys alone, without [underBar]: what a panel shown in their place takes.
     * Notes: before the first layout (keys hidden at once for a physical keyboard) the view has no
     * height yet, so the rows' own height is computed from the layout and key height instead.
     */
    val keysHeight get() = if (isLaidOut && height > underBar) height - underBar else rowsHeight()

    /**
     * The most height the keys may take, in pixels (0: no limit): the space below the hinge in
     * tabletop posture, or a share of a short landscape window. Keys and gaps shrink to fit.
     */
    var heightLimit = 0
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            requestLayout()
        }

    /** The widest the keys may be outside the split layout, in pixels (0: full width); centred. */
    var maxWidth = 0f
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            invalidate()
        }

    /** The hinge's horizontal extent in view pixels when it divides the window, or null; split halves stay clear of it. */
    var hinge: ClosedFloatingPointRange<Float>? = null
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            invalidate()
        }

    /** Width of each split half in pixels (Settings.thumbZoneDp). */
    var thumbHalf = 0f
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            invalidate()
        }

    /** One-handed side; ignored in the split layout, which already keeps the keys at the edges. */
    var oneHanded = com.yuanzhe.kotomo.settings.OneHanded.OFF
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            invalidate()
        }

    /** Corner hints on the keys (the Emoji key's mode badge stays). */
    var hints = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Haptic feedback on key presses ([feel]). */
    var haptics = true
        set(value) {
            field = value
            popupLayer.isHapticFeedbackEnabled = value
        }
    private val keyFeedback = KeyFeedback()

    /** What a press feels and sounds like (Settings.feel). */
    var feel = Feel()
        set(value) {
            field = value
            haptics = value.haptics
        }

    /** What gestures and held keys do (Settings.gestures). */
    var gestures = Gestures()

    /** Long press on a letter offers its symbol and accents. */
    var longPressSymbols = true

    /** Kotomo's own clicks ([KeySound]); the system's click when null. */
    var keySound: KeySound? = null

    /** Whether the long-pressed space bar has turned the keys into a trackpad that moves the cursor. */
    var trackpad = false
        private set
    /** The finger flicked up on a key: lifting does [Gestures.swipeUp], or types a full-width mark's other width. */
    private var hintFlick = false

    /** The finger flicked down on a letter key: lifting does [Gestures.swipeDown]. */
    private var downFlick = false
    private val flickFeel = FlickFeel()

    /** The finger slid right from backspace: lifting takes the last deletion back. */
    private var undoSwipe = false

    /** A second finger has started selecting text on the trackpad (until the first one lifts). */
    private var selecting = false

    /** Cursor lines already sent while dragging on the trackpad. */
    private var movedLines = 0
    /** The key the finger first went down on (the finger may slide to another key since). */
    private var downKey: PlacedKey? = null
    private var firstX = 0f
    private var firstY = 0f
    /** The 123/ABC key switched the layout as the finger went down (iPhone), so it can slide to a key. */
    private var firedOnDown = false
    /** A slide from 123 types the symbol and returns to the letters. */
    private var returnToLetters = false
    /** A slide from Shift types the letter as a capital. */
    private var fromShift = false
    /** Whether something is being composed: held backspace then deletes letters, never words. */
    var composingText = false
    private var backspaceRepeats = 0
    private val trackpadShade = KeyboardColors.color(context, R.color.kb_background)

    /**
     * How each PC modifier is on (PLAN §10.11): latched and held keys are drawn in the accent
     * color, a locked one also underlined. Set on every refresh of the PC layout.
     */
    var modifierState: (PcModifier) -> PcModifiers.State? = { null }
        set(value) {
            field = value
            invalidate()
        }

    /** The PC modifiers held by a finger while others type, by pointer id. */
    private val heldModifiers = mutableMapOf<Int, PcModifier>()

    /** What the Enter key shows: a new line or the field's action (search, send, …). */
    var enterStyle = EnterStyle.NEWLINE
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var shift = Shift.OFF
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            if (isAttachedToWindow) access.invalidateRoot()
        }

    var mode = Mode.MIXED
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val res = context.resources
    private val keyHeightPhone = res.getDimension(R.dimen.kb_key_height)
    private val keyHeightLarge = res.getDimension(R.dimen.kb_key_height_large)
    /** The gaps, label sizes, space bar text and balloon the person chose (Settings.keyStyle, PLAN §10.9). */
    var style = KeyStyle()
        set(value) {
            if (field == value) return
            field = value
            letters = typefaceOf(value.weight)
            placed = emptyList()
            requestLayout()
            invalidate()
        }
    private var letters = typefaceOf(style.weight)
    private val gap get() = style.gapDp * res.displayMetrics.density
    private val rowGap get() = style.rowGapDp * res.displayMetrics.density
    private val textScale get() = style.textPercent / 100f
    private val padTop = res.getDimension(R.dimen.kb_pad_top)
    private val padBottom get() = style.bottomPadDp * res.displayMetrics.density
    private val sidePhone get() = style.sidePadDp * res.displayMetrics.density
    private val half = res.getDimension(R.dimen.kb_split_half)
    /** 键帽静止时的圆角半径。默认 10 dp。 */
    var radius = res.getDimension(R.dimen.kb_key_radius)
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val shadow = res.getDimension(R.dimen.kb_key_shadow)
    private val iconSize = res.getDimensionPixelSize(R.dimen.kb_icon)
    private val hintTop = res.getDimension(R.dimen.kb_hint_top)
    private val hintEnd = res.getDimension(R.dimen.kb_hint_end)

    private val keyColor = KeyboardColors.color(context, R.color.kb_key)
    private val functionColor = KeyboardColors.color(context, R.color.kb_key_function)
    private val pressedColor = KeyboardColors.color(context, R.color.kb_key_pressed)
    private val accentColor = KeyboardColors.color(context, R.color.kb_accent)
    private val onAccentColor = KeyboardColors.color(context, R.color.kb_on_accent)
    private val inkColor = KeyboardColors.color(context, R.color.kb_ink)
    private val secondaryColor = KeyboardColors.color(context, R.color.kb_ink_secondary)
    private val glass = KeyboardColors.keyMaterial(context)
    private val highlight = KeyboardColors.pressHighlight
    private val tidal = glass?.tidal == true
    private val pressShape = if (tidal) LiquidShape(res.displayMetrics.density) else null
    private val motion = if (glass != null && highlight) KeyMotion(dew = tidal) else null
    private var driftPending = false
    private var windowActive = true
    private var lastContact = SystemClock.uptimeMillis()
    /** 背景流动到的时刻，单位毫秒。慢下来时每帧走不到一毫秒的整数倍，所以带小数。 */
    private var skyTime = 0.0
    private var lastSkyFrame = 0L

    /** 输入法窗口可能仅被系统移出屏幕，不触发视图解绑。 */
    internal fun windowActive(active: Boolean) {
        windowActive = active
        if (active) {
            lastContact = SystemClock.uptimeMillis()
            lastSkyFrame = 0L
            invalidate()
        } else stopGlass()
    }
    private val driftFrame = Runnable {
        driftPending = false
        if (windowActive && isShown && windowVisibility == VISIBLE) invalidate()
    }

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = KeyboardColors.color(context, R.color.kb_key_shadow) }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    /** The corner hint's size from the theme, before [HINT_MAX_HEIGHT] caps it on short keys. */
    private val hintText = res.getDimension(R.dimen.kb_hint_text)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = res.getDimension(R.dimen.kb_hint_text)
        color = secondaryColor
    }
    private val keyText = res.getDimension(R.dimen.kb_key_text)
    private val functionText = res.getDimension(R.dimen.kb_function_text)
    private val spaceText = res.getDimension(R.dimen.kb_space_text)

    private fun icon(id: Int) = ResourcesCompat.getDrawable(context.resources, id, context.theme)!!.mutate()
    private val shiftIcon = icon(R.drawable.ic_key_shift)
    private val shiftOnIcon = icon(R.drawable.ic_key_shift_on)
    private val shiftLockedIcon = icon(R.drawable.ic_key_caps_lock)
    private val backspaceIcon = icon(R.drawable.ic_key_backspace)
    private val enterIcons = mapOf(
        EnterStyle.NEWLINE to icon(R.drawable.ic_key_enter),
        EnterStyle.SEARCH to icon(R.drawable.ic_key_search),
        EnterStyle.SEND to icon(R.drawable.ic_key_send),
        EnterStyle.GO to icon(R.drawable.ic_key_go),
        EnterStyle.NEXT to icon(R.drawable.ic_key_next),
        EnterStyle.PREVIOUS to icon(R.drawable.ic_key_previous),
        EnterStyle.DONE to icon(R.drawable.ic_key_done),
    )
    private val audio = context.getSystemService(AudioManager::class.java)
    private val emojiIcon = icon(R.drawable.ic_key_emoji)

    /**
     * Takes the person's choices for the keys: hints, feel, gestures, the labels and gaps, and the
     * thumb zones; the settings' preview draws with the same call as the keyboard.
     */
    fun follow(s: com.yuanzhe.kotomo.settings.Settings) {
        hints = s.keyHints
        feel = s.feel
        keySound?.tune(s.feel.volume, s.feel.pitch)
        gestures = s.gestures
        longPressSymbols = s.longPressSymbols
        thumbHalf = s.thumbZoneDp * res.displayMetrics.density
        style = s.keyStyle
        languages = s.mixed.languages
    }

    /** The languages candidates come in; one alone is named on the space bar and the emoji key. */
    private var languages = PrimaryLanguage.entries.toSet()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val shownMode: Mode get() = if (mode != Mode.MIXED) mode else when (languages.singleOrNull()) {
        PrimaryLanguage.CHINESE -> Mode.CHINESE
        PrimaryLanguage.JAPANESE -> Mode.JAPANESE
        PrimaryLanguage.ENGLISH -> Mode.ENGLISH
        null -> Mode.MIXED
    }

    private val badges = mapOf(
        Mode.MIXED to context.getString(R.string.mode_badge_mixed),
        Mode.CHINESE to context.getString(R.string.mode_badge_chinese),
        Mode.JAPANESE to context.getString(R.string.mode_badge_japanese),
        Mode.ENGLISH to context.getString(R.string.mode_badge_english),
        Mode.PC to context.getString(R.string.mode_badge_pc),
    )
    private val spaceLabels = mapOf(
        Mode.MIXED to context.getString(R.string.space_mixed),
        Mode.CHINESE to context.getString(R.string.space_chinese),
        Mode.JAPANESE to context.getString(R.string.space_japanese),
        Mode.ENGLISH to context.getString(R.string.space_english),
        Mode.PC to context.getString(R.string.space_pc),
    )

    private val spaceLabel get() = style.spaceLabel.ifBlank { spaceLabels.getValue(shownMode) }

    private var placed = emptyList<PlacedKey>()
    private var pressed: PlacedKey? = null
        set(value) {
            field = value
            motion?.let {
                val now = SystemClock.uptimeMillis()
                when {
                    !ValueAnimator.areAnimatorsEnabled() -> it.clear()
                    value == null -> it.up(now)
                    else -> {
                        val touch = (moveX - value.left) / (value.right - value.left).coerceAtLeast(1f)
                        it.down(value.centerX, value.centerY, now, touch)
                    }
                }
            }
        }
    private var pressDownTime = 0L
    private var longPressed = false
    /** Where the pressed key's finger went down, for the space and backspace drags. */
    private var downX = 0f
    /** Where the pressing finger is now, for flicks (PLAN §10.9). */
    private var moveX = 0f
    private var moveY = 0f
    private var downY = 0f

    /**
     * Where the last tap that typed fell on its key, as a fraction of the key's size from its
     * centre (−0.5…0.5 each way), or null for a tap with no position (accessibility, popups).
     * Notes: main thread; read by the service right after [onKey] for English key correction.
     */
    var lastTap: Pair<Float, Float>? = null
        private set
    /** The pointer that pressed the current key. */
    private var pointerId = 0
    /** Cursor steps already sent while dragging along the space bar. */
    private var movedSteps = 0
    /** Words marked for deletion while dragging left from backspace. */
    private var deleteWords = 0
    /** A drag took over the pressed key: releasing it types nothing. */
    private var swiping = false
    /** How far the finger goes for one character, at the person's cursor speed. */
    private val cursorStep get() = res.getDimension(R.dimen.kb_cursor_step) * 100 / gestures.cursorSpeed
    private val gripWidth = res.getDimension(R.dimen.kb_one_handed_grip)
    /** How far beside the grip a touch still starts a drag of the width. */
    private val gripSlop = res.getDimension(R.dimen.kb_one_handed_grip_slop)
    private val wordStep = res.getDimension(R.dimen.kb_word_step)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var pendingDrawProbe = 0L
    private val box = RectF()

    /** The open popup's choices and actions (in visual left-to-right order), or null. */
    private var popupActions: List<KeyAction>? = null
    /** Where the pressing finger sat in view X when the popup opened, and whether it left the deadzone. */
    private var popupOpenX = 0f
    private var popupTracking = false

    private val longPressTimeout get() = gestures.longPressMs.takeIf { it > 0 }?.toLong() ?: ViewConfiguration.getLongPressTimeout().toLong()

    /** Returns a held backspace's [interval] (ms) at the person's delete speed. */
    private fun paced(interval: Long) = interval * 100 / gestures.deleteSpeed
    private val repeatInterval get() = paced(REPEAT_INTERVAL)

    /** The height scale in force: the person's choice, shrunk to fit [heightLimit]. */
    private var fit = 1f
    private val scale get() = heightScale * fit
    private val keyHeight get() = (if (split) keyHeightLarge else keyHeightPhone) * scale
    private val oneHandedActive get() = !split && oneHanded != com.yuanzhe.kotomo.settings.OneHanded.OFF
    /** Share of the width the one-handed keyboard keeps (the person's width for this screen). */
    var oneHandedShare = OneHandedMemory.DEFAULT_WIDTH / 100f
        set(value) {
            if (field == value) return
            field = value
            placed = emptyList()
            invalidate()
        }
    /** While the one-handed keyboard's edge is dragged: the share shown under the finger, else null. */
    private var resizing: Float? = null
    private val shownShare get() = resizing ?: oneHandedShare
    private val side get() = when {
        split -> width * 0.05f
        maxWidth > 0f && width - sidePhone * 2 > maxWidth -> (width - maxWidth) / 2
        else -> sidePhone
    }

    private val longPress = Runnable {
        val key = pressed ?: return@Runnable
        when (key.key.action) {
            KeyAction.Backspace -> {
                longPressed = true
                backspaceRepeats = 0
                repeatBackspace.run()
            }
            // As on iPhone: holding the space bar turns the keys into a trackpad for the cursor.
            KeyAction.Space -> if (gestures.spaceHold == Shortcut.CURSOR) startTrackpad() else hold(gestures.spaceHold)
            KeyAction.Emoji -> if (gestures.emojiHold == Shortcut.LANGUAGE) openLanguages(key) else hold(gestures.emojiHold)
            KeyAction.Enter -> hold(gestures.enterHold)
            else -> {
                val letter = key.key.label.singleOrNull()?.isLetter() == true
                if (key.key.more.isNotEmpty() && (longPressSymbols || !letter)) openPopup(key, key.key.more, key.key.more.map(KeyAction::Text), 0)
            }
        }
    }

    /** Does what holding the pressed key is set to do, at once; [Shortcut.NONE] leaves the key to its tap. */
    private fun hold(what: Shortcut) {
        if (what == Shortcut.NONE || swiping) return
        longPressed = true
        buzz(HapticFeedbackConstants.LONG_PRESS)
        onKey(KeyAction.Run(what), true, SystemClock.uptimeMillis())
    }

    private val repeatBackspace: Runnable = object : Runnable {
        override fun run() {
            backspaceRepeats++
            // As on iPhone, a held backspace speeds up: letters, then several words at a time,
            // then whole lines. The letters being composed go one by one.
            when {
                composingText -> {
                    onKey(KeyAction.Backspace, true, SystemClock.uptimeMillis())
                    postDelayed(this, repeatInterval)
                }
                backspaceRepeats > LINE_DELETE_AFTER && gestures.deleteReach == DeleteReach.LINE -> {
                    onKey(KeyAction.DeleteLine, true, SystemClock.uptimeMillis())
                    postDelayed(this, paced(LINE_DELETE_INTERVAL))
                }
                backspaceRepeats > WORD_DELETE_AFTER && gestures.deleteReach != DeleteReach.LETTER -> {
                    onKey(KeyAction.DeleteWords(WORD_DELETE_COUNT), true, SystemClock.uptimeMillis())
                    postDelayed(this, paced(WORD_DELETE_INTERVAL))
                }
                else -> {
                    onKey(KeyAction.Backspace, true, SystemClock.uptimeMillis())
                    postDelayed(this, repeatInterval)
                }
            }
        }
    }

    /** Offers the languages of the candidates over the held emoji key: all three, or one of them. */
    private fun openLanguages(key: PlacedKey) = openPopup(
        key,
        listOf(R.string.hold_mixed, R.string.hold_chinese, R.string.space_japanese, R.string.space_english).map(context::getString),
        LANGUAGES.map(KeyAction::SetLanguages), selected = LANGUAGES.indexOf(languages.singleOrNull()), reorder = false,
    )

    private fun openPopup(key: PlacedKey, labels: List<String>, actions: List<KeyAction>, selected: Int, reorder: Boolean = true) {
        longPressed = true
        buzz(HapticFeedbackConstants.LONG_PRESS)
        popupOpenX = moveX
        popupTracking = false
        popupActions = popupLayer.show(labels, selected, key, this, reorder).map(actions::get)
    }
    /**
     * Exposes every key to TalkBack as a virtual view: explore by touch reads it, double tap types
     * it (PLAN §8.1: accessibility from the start).
     */
    private inner class Access : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int =
            keys().indexOfFirst { x >= it.left && x < it.right && y >= it.top && y < it.bottom }
                .let { if (it < 0) INVALID_ID else it }

        override fun getVisibleVirtualViews(ids: MutableList<Int>) {
            keys().indices.forEach(ids::add)
        }

        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val k = keys().getOrNull(id)
            if (k == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect())
                return
            }
            node.contentDescription = describe(k.key)
            node.setBoundsInParent(Rect(k.left.toInt(), k.top.toInt(), k.right.toInt(), k.bottom.toInt()))
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
        }

        override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: android.os.Bundle?): Boolean {
            val k = keys().getOrNull(id) ?: return false
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            onKey(k.key.action, false, SystemClock.uptimeMillis())
            return true
        }
    }

    private val access = Access()

    init {
        ViewCompat.setAccessibilityDelegate(this, access)
    }

    /** Names a key for TalkBack: its label, or what a function key does. */
    private fun describe(key: Key): String = when (key.action) {
        KeyAction.Shift -> context.getString(if (shift == Shift.LOCKED) R.string.key_caps_lock else R.string.key_shift)
        KeyAction.Backspace -> context.getString(R.string.key_backspace)
        KeyAction.Enter -> context.getString(
            when (enterStyle) {
                EnterStyle.NEWLINE -> R.string.key_enter
                EnterStyle.SEARCH -> R.string.key_enter_search
                EnterStyle.SEND -> R.string.key_enter_send
                EnterStyle.GO -> R.string.key_enter_go
                EnterStyle.NEXT -> R.string.key_enter_next
                EnterStyle.PREVIOUS -> R.string.key_enter_previous
                EnterStyle.DONE -> R.string.key_enter_done
            },
        )
        KeyAction.Space -> context.getString(R.string.key_space, spaceLabel)
        KeyAction.Emoji -> context.getString(R.string.key_emoji)
        is KeyAction.Symbols -> context.getString(R.string.key_symbols)
        KeyAction.Letters -> context.getString(R.string.key_letters)
        else -> key.label
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        access.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), rowsHeight() + underBar)
    }

    /**
     * Returns the height of the keys' rows with their padding, shrunk to [heightLimit]; sets [fit].
     * Notes: depends on the layout, the key height and the limit only, never on this view's size,
     * so it also answers before the first layout ([keysHeight]).
     */
    private fun rowsHeight(): Int {
        val rows = layout.rows.size
        fit = 1f
        val natural = padTop + rows * keyHeight + (rows - 1) * rowGap * scale + padBottom
        if (heightLimit in 1 until natural.toInt()) fit = ((heightLimit - padTop - padBottom) / (natural - padTop - padBottom)).coerceIn(MIN_FIT, 1f)
        return (padTop + rows * keyHeight + (rows - 1) * rowGap * scale + padBottom).toInt()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        placed = emptyList()
    }

    private fun keys(): List<PlacedKey> {
        if (placed.isEmpty() && width > 0) {
            val full = width - side * 2
            val inner = if (oneHandedActive) full * shownShare else full
            val x0 = side + if (oneHandedActive && oneHanded == com.yuanzhe.kotomo.settings.OneHanded.RIGHT) full - inner else 0f
            var splitHalf = if (split) minOf(if (thumbHalf > 0) thumbHalf else half, (inner - gap) / 2) else 0f
            // A hinge between the halves: each half ends before it.
            hinge?.let { h -> if (split) splitHalf = minOf(splitHalf, h.start - x0 - gap, x0 + inner - h.endInclusive - gap).coerceAtLeast(0f) }
            placed = layout.place(inner, keyHeight, rowGap * scale, gap, splitHalf).map {
                it.copy(left = it.left + x0, top = it.top + padTop, right = it.right + x0, bottom = it.bottom + padTop)
            }
        }
        return placed
    }

    /** 背景与按压都跟着屏幕逐帧走，高刷屏上背景每秒约 60 帧。停手后背景慢慢停住，图片背景不调度空闲帧。 */
    private fun drawGlass(canvas: Canvas, material: GlassKeys) {
        val animate = ValueAnimator.areAnimatorsEnabled()
        val now = if (animate) SystemClock.uptimeMillis() else 0L
        // 只有会动的背景才走背景时钟；静止的磨砂照样画，但不为它排帧。按键动画不受影响。
        val flow = if (animate && material.moves && windowActive) KeyMotion.flow(now - lastContact) else 0f
        if (flow > 0f) {
            // 停过一阵再动时从原处接着走，不跳。
            if (lastSkyFrame > 0L) skyTime += (now - lastSkyFrame).coerceAtMost(LONGEST_STEP) * flow
            lastSkyFrame = now
        }
        material.drawBackground(canvas, width.toFloat(), height.toFloat(), if (animate) skyTime.toLong() else 0L)
        if (!animate) motion?.clear()
        else if (motion?.advance(now) == true) postInvalidateOnAnimation()
        else if (flow > 0f && !driftPending && isShown && windowVisibility == VISIBLE) {
            driftPending = true
            postOnAnimationDelayed(driftFrame, DRIFT_GAP)
        }
    }

    /** 逐键画键帽和字。被 [popupLayer] 画着的键这里跳过，不重影。 */
    override fun onDraw(canvas: Canvas) {
        if (glass != null) drawGlass(canvas, glass)
        for (k in keys()) if (!popupLayer.carries(k.centerX, k.centerY)) {
            val pulse = motion?.at(k.centerX, k.centerY)
            val bent = pulse != null && bend(k, pulse)
            drawCap(canvas, k, pulse, bent)
            drawLegend(canvas, k, pulse?.depth ?: 0f, bent, 1f)
        }
        sideButtons()?.let { (swap, full) ->
            // The grip on the keys' inner edge: drag it to change the width.
            val edge = innerEdge()
            box.set(edge - gripWidth / 2, height / 2f - keyHeight / 2, edge + gripWidth / 2, height / 2f + keyHeight / 2)
            keyPaint.color = secondaryColor
            canvas.drawRoundRect(box, gripWidth / 2, gripWidth / 2, keyPaint)
            val r = keyHeight * 0.45f
            keyPaint.color = functionColor
            canvas.drawCircle(swap.first, swap.second, r, keyPaint)
            canvas.drawCircle(full.first, full.second, r, keyPaint)
            labelPaint.color = inkColor
            labelPaint.textSize = functionText
            for ((c, glyph) in listOf(swap to "⇆", full to "⤢")) {
                canvas.drawText(glyph, c.first, c.second - (labelPaint.descent() + labelPaint.ascent()) / 2, labelPaint)
            }
        }
        if (trackpad) {
            // The keys fade out, as on iPhone, while the keyboard is a trackpad.
            keyPaint.color = (trackpadShade and 0x00FFFFFF) or (0xD8 shl 24)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), keyPaint)
            labelPaint.color = secondaryColor
            labelPaint.textSize = functionText
            canvas.drawText("◀  ▲ ▼  ▶", width / 2f, height / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2, labelPaint)
        }
        if (pendingDrawProbe != 0L) {
            // Only the frame drawn for this press counts: a press whose view was not drawn again in
            // time (hidden window, a panel over the keys) is not a press-to-draw sample.
            val ms = SystemClock.uptimeMillis() - pendingDrawProbe
            if (ms <= Probe.STALE_MS) Probe.keyDraw.add(ms)
            pendingDrawProbe = 0L
        }
    }

    /** 潮汐的空格按下时水面起伏，算出它的曲面。其他键返回 false，整体压扁。 */
    private fun bend(k: PlacedKey, pulse: KeyMotion.Pulse): Boolean {
        val w = k.right - k.left
        val h = k.bottom - k.top
        if (pressShape == null || radius <= 0 || k.key.action != KeyAction.Space || w < 1.6f * h) return false
        pressShape.space(w, h, radius * 1.62f, pulse.touch, pulse.depth, pulse.travel)
        return true
    }

    private fun modifierOf(k: PlacedKey) = ((k.key.action as? KeyAction.Pc)?.key as? PcKey.Modifier)?.modifier?.let(modifierState)

    /** As on iPhone, Return is blue only when it acts (search, send, go, done); so is a PC modifier in use. */
    private fun accented(k: PlacedKey) = k.key.action == KeyAction.Enter && enterStyle in ACTION_ENTER || modifierOf(k) != null

    /** 系统动画关闭时没有形变，按着的键只换面色。 */
    private fun lit(k: PlacedKey) = k === pressed && (glass == null || highlight) && !(tidal && motion?.at(k.centerX, k.centerY) != null)

    /** 画一颗键帽，不含字。 */
    private fun drawCap(canvas: Canvas, k: PlacedKey, pulse: KeyMotion.Pulse?, bent: Boolean) {
        val enter = accented(k)
        val lit = lit(k)
        val press = pulse?.depth?.coerceIn(0f, 1f) ?: 0f
        // 有形变时按下的键越压越透，只带一点颜色。没有动画时整颗换成按下的面色。
        keyPaint.color = when {
            lit && pulse == null -> pressedColor
            enter && !lit -> accentColor
            else -> ColorUtils.blendARGB(if (k.key.function) functionColor else keyColor, if (tidal) pressedColor else accentColor, press * if (tidal) .76f else .14f)
        }
        if (glass == null) {
            box.set(k.left, k.top + shadow, k.right, k.bottom + shadow)
            canvas.drawRoundRect(box, radius, radius, shadowPaint)
            box.set(k.left, k.top, k.right, k.bottom)
            canvas.drawRoundRect(box, radius, radius, keyPaint)
            return
        }
        val depth = pulse?.depth ?: 0f
        canvas.withSave {
            if (depth != 0f && !bent) glass.deform(this, k, depth)
            translate(k.left, k.top)
            glass.drawKey(this, k.right - k.left, k.bottom - k.top, radius, keyPaint.color, enter && !lit, depth, if (bent) pressShape else null, k.key.function)
        }
    }

    /** 画键上的图标或字，以及角标。[hint] 是角标的浓度，[bent] 时字跟着空格的水面起伏。 */
    private fun drawLegend(canvas: Canvas, k: PlacedKey, depth: Float, bent: Boolean, hint: Float) = canvas.withSave {
        if (depth != 0f && !bent) glass?.deform(this, k, depth, legend = true)
        val ink = if (accented(k) && !lit(k)) onAccentColor else inkColor
        val icon: Drawable? = when (k.key.action) {
            KeyAction.Shift -> when (shift) {
                Shift.OFF -> shiftIcon
                Shift.ONCE -> shiftOnIcon
                Shift.LOCKED -> shiftLockedIcon
            }
            KeyAction.Backspace -> backspaceIcon
            KeyAction.Enter -> enterIcons.getValue(enterStyle)
            KeyAction.Emoji -> emojiIcon
            else -> null
        }
        if (modifierOf(k) == PcModifiers.State.LOCKED) {
            // A locked modifier: underlined, as on the design's PC keys.
            keyPaint.color = onAccentColor
            val w = (k.right - k.left) * 0.3f
            drawRect(k.centerX - w / 2, k.bottom - shadow * 4, k.centerX + w / 2, k.bottom - shadow * 2, keyPaint)
        }
        if (icon != null) {
            val l = (k.centerX - iconSize / 2).toInt()
            val t = (k.centerY - iconSize / 2).toInt()
            icon.setBounds(l, t, l + iconSize, t + iconSize)
            icon.setTint(ink)
            icon.draw(this)
        } else {
            val space = k.key.action == KeyAction.Space
            val label = if (space) spaceLabel else k.key.label
            labelPaint.color = ink
            labelPaint.textSize = when {
                space -> spaceText
                k.key.function -> functionText
                else -> keyText
            } * textScale
            labelPaint.typeface = letters
            // A key with a corner hint leaves the hint's corner to it.
            val hinted = k.key.hint != null && hints
            fitLabel(labelPaint, label, (k.right - k.left) * if (hinted) HINTED_LABEL_WIDTH else 1f, k.bottom - k.top)
            val baseline = k.centerY - (labelPaint.descent() + labelPaint.ascent()) / 2
            if (bent && pressShape != null) withTranslation(k.left, baseline) { drawTextOnPath(label, pressShape.baseline, 0f, 0f, labelPaint) }
            else drawText(label, k.centerX, baseline, labelPaint)
        }
        val corner = if (k.key.action == KeyAction.Emoji) badges.getValue(shownMode) else k.key.hint?.takeIf { hints }
        if (corner != null && hint > 0f) {
            // With a large font the corner hint stays small enough not to run into the label.
            val hintScale = if (k.key.action == KeyAction.Emoji) 1f else style.hintPercent / 100f
            hintPaint.textSize = minOf(hintText * hintScale, (k.bottom - k.top) * HINT_MAX_HEIGHT * maxOf(1f, hintScale))
            hintPaint.alpha = (android.graphics.Color.alpha(secondaryColor) * hint).toInt()
            val inset = if (tidal) minOf(radius * .31f, (k.right - k.left) * .1f) else 0f
            drawText(corner, k.right - hintEnd - inset, k.top + hintTop - hintPaint.ascent(), hintPaint)
        }
    }

    /* ==================== 给 PopupLayer 的底色和字 ==================== */

    /** 中心在 ([x], [y]) 的键。布局换过、键不在了时返回 null。 */
    internal fun keyAt(x: Float, y: Float): PlacedKey? = keys().firstOrNull { it.centerX == x && it.centerY == y }

    /**
     * 画裁剪区里的底色和没有字的键帽。浮起的水滴用它垫底，光能透上来，相邻的字母不会。
     * Inputs: [zoom] 大于 1 时以 ([x], [y]) 为中心放大，像隔着水滴看底下。
     */
    internal fun drawScene(canvas: Canvas, zoom: Float = 1f, x: Float = 0f, y: Float = 0f) = canvas.withSave {
        scale(zoom, zoom, x, y)
        drawScene(this)
    }

    private fun drawScene(canvas: Canvas) {
        if (glass?.flows == false) drawPicture(canvas)
        else glass?.drawBackground(canvas, width.toFloat(), height.toFloat(), if (ValueAnimator.areAnimatorsEnabled()) skyTime.toLong() else 0L)
        if (!canvas.getClipBounds(clip)) return
        for (k in keys()) if (k.right > clip.left && k.left < clip.right && k.bottom > clip.top && k.top < clip.bottom && !popupLayer.carries(k.centerX, k.centerY)) {
            drawCap(canvas, k, null, false)
        }
    }

    /** 图片背景平时由外层容器画。浮起的玻璃要透出它，这里按容器里的位置再画一遍。 */
    private fun drawPicture(canvas: Canvas) {
        var view: View = this
        var x = 0f
        var y = 0f
        while (view.background !is ThemeBackground) {
            x += view.left + view.translationX
            y += view.top + view.translationY
            view = view.parent as? View ?: return
        }
        canvas.withTranslation(-x, -y) { view.background.draw(this) }
    }

    /** 画中心在 ([x], [y]) 的键静止时的键帽，浓度为 [share]。水滴缩回到头时用它接上原样。 */
    internal fun drawCap(canvas: Canvas, x: Float, y: Float, share: Float) {
        val k = keyAt(x, y) ?: return
        val room = 3f * res.displayMetrics.density
        val layer = canvas.saveLayerAlpha(k.left - room, k.top - room, k.right + room, k.bottom + room, (share * 255).toInt())
        drawCap(canvas, k, null, false)
        canvas.restoreToCount(layer)
    }

    /** 画中心在 ([x], [y]) 的键上的字，压扁 [depth]，角标浓度为 [hint]。 */
    internal fun drawLegend(canvas: Canvas, x: Float, y: Float, depth: Float, hint: Float) {
        keyAt(x, y)?.let { drawLegend(canvas, it, depth, false, hint) }
    }

    private val clip = Rect()

    /** Shows the loupe: [text] around the cursor magnified, the cursor after [caret] characters. */
    fun showLoupe(text: String, caret: Int) = popupLayer.showLoupe(text, caret)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // A touch that starts over the system's bar belongs to the system, not to the bottom row.
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y >= height - underBar) return false
        val actions = popupActions
        if (resizing != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    resizing = shareAt(event.getX(0))
                    placed = emptyList()
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val percent = (shareAt(event.getX(0)) * 100).roundToInt()
                    resizing = null
                    placed = emptyList()
                    invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP) onKey(KeyAction.SetOneHandedWidth(percent), false, event.eventTime)
                }
            }
            return true
        }
        if (actions != null) {
            // While the popup is open only the finger that opened it counts; small jitter within
            // touchSlop keeps the initial preselected choice.
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val pi = event.findPointerIndex(pointerId)
                    if (pi >= 0) {
                        val x = event.getX(pi)
                        if (!popupTracking && kotlin.math.abs(x - popupOpenX) >= touchSlop) popupTracking = true
                        if (popupTracking) popupLayer.track(x + popupOffsetX())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                    if (event.getPointerId(event.actionIndex) == pointerId) closePopup(commit = true)
                MotionEvent.ACTION_CANCEL -> closePopup(commit = false)
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && pressed?.key?.action == KeyAction.Space && (trackpad || swiping)) {
                    // As on iPhone: a second finger on the trackpad starts selecting; the first one
                    // keeps moving the cursor, which now stretches the selection.
                    startSelecting(event.eventTime)
                    return true
                }
                val held = ((pressed?.key?.action as? KeyAction.Pc)?.key as? PcKey.Modifier)?.modifier
                if (held != null && event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    // A PC modifier still pressed while another finger goes down is held, not tapped.
                    removeCallbacks(longPress)
                    pressed = null
                    heldModifiers[pointerId] = held
                    onKey(KeyAction.Pc(PcKey.Hold(held)), false, event.eventTime)
                } else if (pressed != null) {
                    release(commit = true, at = event.eventTime)
                }
                val i = event.actionIndex
                sideButtons()?.let { (swap, full) ->
                    val x = event.getX(i)
                    val y = event.getY(i)
                    val r = keyHeight * 0.6f
                    fun near(c: Pair<Float, Float>) = (x - c.first) * (x - c.first) + (y - c.second) * (y - c.second) < r * r
                    if (near(swap)) {
                        val other = if (oneHanded == com.yuanzhe.kotomo.settings.OneHanded.LEFT) com.yuanzhe.kotomo.settings.OneHanded.RIGHT else com.yuanzhe.kotomo.settings.OneHanded.LEFT
                        onKey(KeyAction.SetOneHanded(other), false, event.eventTime)
                        return true
                    }
                    if (near(full)) {
                        onKey(KeyAction.SetOneHanded(com.yuanzhe.kotomo.settings.OneHanded.OFF), false, event.eventTime)
                        return true
                    }
                    // Anywhere else in the empty strip, or on the grip: drag to change the width.
                    val edge = innerEdge()
                    val inStrip = if (oneHanded == com.yuanzhe.kotomo.settings.OneHanded.RIGHT) x < edge + gripSlop else x > edge - gripSlop
                    if (inStrip && event.actionMasked == MotionEvent.ACTION_DOWN) {
                        resizing = shownShare
                        buzz(HapticFeedbackConstants.LONG_PRESS)
                        return true
                    }
                }
                val key = Layout.hit(keys(), event.getX(i), event.getY(i)) ?: return true
                lastContact = event.eventTime
                pressDownTime = event.eventTime
                longPressed = false
                downX = event.getX(i)
                downY = event.getY(i)
                moveX = downX
                moveY = downY
                pressed = key
                pointerId = event.getPointerId(i)
                movedSteps = 0
                deleteWords = 0
                swiping = false
                pendingDrawProbe = event.eventTime
                if (haptics) buzz(keyFeedback.press(key.key.action, event.eventTime, android.os.Build.VERSION.SDK_INT, tidal), tidal)
                click(key.key.action)
                downKey = key
                firstX = downX
                firstY = downY
                firedOnDown = false
                returnToLetters = false
                fromShift = false
                hintFlick = false
                downFlick = false
                flickFeel.start()
                undoSwipe = false
                if (mode != Mode.PC && (key.key.action is KeyAction.Symbols || key.key.action == KeyAction.Letters)) {
                    // iPhone: the layout changes as the finger goes down, so the finger can slide
                    // on to a symbol and type it by lifting.
                    firedOnDown = true
                    returnToLetters = key.key.action is KeyAction.Symbols
                    onKey(key.key.action, false, event.eventTime)
                } else {
                    postDelayed(longPress, longPressTimeout)
                }
                if (key.key.action is KeyAction.Text && !key.key.function) showPreview(key)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointerId)
                val key = pressed
                if (index >= 0) {
                    moveX = event.getX(index)
                    moveY = event.getY(index)
                }
                if (index >= 0 && key != null && trackpad) track(event.getX(index), event.getY(index))
                else if (index >= 0 && key != null) drag(key, event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                // The selecting finger lifting changes nothing: the selection goes on until the first one lifts.
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && selecting && event.getPointerId(event.actionIndex) != pointerId) return true
                val held = heldModifiers.remove(event.getPointerId(event.actionIndex))
                when {
                    held != null -> onKey(KeyAction.Pc(PcKey.Release(held)), false, event.eventTime)
                    pressed != null -> release(commit = true, at = event.eventTime)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                release(commit = false)
                heldModifiers.values.forEach { onKey(KeyAction.Pc(PcKey.Release(it)), false, event.eventTime) }
                heldModifiers.clear()
            }
        }
        return true
    }

    private fun popupOffsetX(): Float {
        val here = IntArray(2).also(::getLocationInWindow)
        val there = IntArray(2).also(popupLayer::getLocationInWindow)
        return (here[0] - there[0]).toFloat()
    }

    private fun closePopup(commit: Boolean) {
        val actions = popupActions ?: return
        val choice = popupLayer.selected
        popupActions = null
        popupLayer.hide(commit)
        pressed = null
        if (commit && choice in actions.indices) onKey(actions[choice], true, pressDownTime)
        invalidate()
    }

    /**
     * Follows a finger on the pressed key: along the space bar it moves the cursor one character
     * per step; left from backspace it marks one more word per step, deleted on release (Gboard's
     * gestures). Either drag cancels the long press and the tap.
     */
    private fun drag(key: PlacedKey, x: Float, y: Float) {
        val dx = x - downX
        when (key.key.action) {
            KeyAction.Space -> {
                if (!gestures.spaceCursor || !swiping && kotlin.math.abs(dx) < touchSlop) return
                startSwipe()
                val steps = (dx / cursorStep).toInt()
                if (steps != movedSteps) {
                    // One step at a time: the service ticks and clicks for every character ([cursorTick]).
                    moveCursorBy(steps - movedSteps)
                    movedSteps = steps
                }
            }
            KeyAction.Backspace -> {
                // Once the held key repeats, the finger drifting sideways changes nothing: the
                // deletion goes on (a slide only counts when it starts before the repeat).
                if (longPressed) return
                // A slide right takes the last deletion back (as the left slide deletes words).
                if (gestures.deleteSwipe && !swiping && dx > touchSlop * 2) {
                    if (!undoSwipe) {
                        undoSwipe = true
                        removeCallbacks(longPress)
                        removeCallbacks(repeatBackspace)
                        buzz(HapticFeedbackConstants.CLOCK_TICK)
                        popupLayer.showBadge("↶", key, this)
                    }
                    return
                }
                if (undoSwipe && dx <= touchSlop) {
                    undoSwipe = false
                    popupLayer.hidePreview()
                }
                if (undoSwipe) return
                if (!gestures.deleteSwipe || !swiping && -dx < touchSlop) return
                startSwipe()
                val words = (-dx / wordStep).toInt().coerceAtLeast(0)
                if (words != deleteWords) {
                    deleteWords = words
                    buzz(HapticFeedbackConstants.CLOCK_TICK)
                    popupLayer.showBadge(if (words > 0) "−$words" else null, key, this)
                }
            }
            else -> slide(key, x, y)
        }
    }

    /**
     * Lets the finger slide from the pressed key to another, as on iPhone: the key under the finger
     * when it lifts is typed. A slide starts from a letter, from Shift (the letter comes as a
     * capital) or from 123/ABC (the symbol is typed and the letters return); an open long-press
     * popup keeps the finger.
     */
    private fun slide(current: PlacedKey, x: Float, y: Float) {
        if (longPressed) return
        if (kotlin.math.abs(x - firstX) < touchSlop && kotlin.math.abs(y - firstY) < touchSlop) return
        val from = current.key.action
        if (from !is KeyAction.Text && from != KeyAction.Shift && !firedOnDown) return
        if (flickHint(current, x, y)) return
        val under = Layout.hit(keys(), x, y) ?: return
        if (under === current) return
        if (under.key.action !is KeyAction.Text) {
            popupLayer.hidePreview()
            return
        }
        if (from == KeyAction.Shift) fromShift = true
        pressed = under
        downX = x
        downY = y
        removeCallbacks(longPress)
        postDelayed(longPress, longPressTimeout)
        if (!under.key.function) showPreview(under) else popupLayer.hidePreview()
        invalidate()
    }

    /**
     * Follows a flick on the key the finger went down on. Up (as on Sogou and Gboard-style
     * keyboards), a letter key does [Gestures.swipeUp] (by default its corner hint, the digit or
     * symbol drawn there) and a full-width mark types its half-width form ([Key.up]); down, a
     * letter key does [Gestures.swipeDown]. The preview shows what will happen while the finger is
     * away, and sliding back takes it back. Only a mostly vertical move of [Gestures.swipePercent]
     * of the key counts, so a slide sideways to a neighbour (iPhone's) still types that neighbour.
     * The motor ticks along with the finger both ways, firmer as the letter changes (`feel.flick`, [FlickFeel]).
     * Returns: whether the finger is flicking now (the slide to another key is held off).
     */
    private fun flickHint(current: PlacedKey, x: Float, y: Float): Boolean {
        if (current !== downKey || current.key.action !is KeyAction.Text) return false
        val letter = !current.key.function && current.key.up == null
        val far = (current.bottom - current.top) * gestures.swipePercent / 100f
        val steep = kotlin.math.abs(y - firstY) > kotlin.math.abs(x - firstX)
        val upLabel = current.key.up ?: if (letter) flickPreview(gestures.swipeUp, current) else null
        val downLabel = if (letter && mode != Mode.PC) flickPreview(gestures.swipeDown, current) else null
        val up = upLabel != null && steep && firstY - y > far
        val down = downLabel != null && steep && y - firstY > far
        val pull = if (steep) (firstY - y) / far.coerceAtLeast(1f) else 0f
        val turned = up != hintFlick || down != downFlick
        if (feel.flick && (turned || (if (pull < 0f) downLabel else upLabel) != null)) {
            flickFeel.move(pull, turned, SystemClock.uptimeMillis(), KeyVibration.share(feel.strength, false))?.let { deleteBuzzer.slide(listOf(it), turned, haptics) }
        }
        if (!turned) {
            popupLayer.trackFlick(pull)
            return up || down
        }
        hintFlick = up
        downFlick = down
        removeCallbacks(longPress)
        if (up || down) {
            popupLayer.showPreview(if (up) requireNotNull(upLabel) else requireNotNull(downLabel), current, this, if (up) 1 else -1)
        } else {
            showPreview(current)
            postDelayed(longPress, longPressTimeout)
        }
        popupLayer.trackFlick(pull)
        invalidate()
        return up || down
    }

    /**
     * Turns the keys into a trackpad (the space bar held): the finger, anywhere over the keys,
     * moves the cursor by characters sideways and by lines up and down until it lifts.
     */
    private fun startTrackpad() {
        startSwipe()
        longPressed = true
        trackpad = true
        downX = moveX
        downY = moveY
        movedSteps = 0
        movedLines = 0
        buzz(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    /**
     * A second finger went down on the trackpad: the cursor's moves from now on select text. A
     * firmer buzz (and a click, with key sounds on) tells it started; the per-character tick and
     * click of the cursor's moves go on as before.
     */
    private fun startSelecting(at: Long) {
        if (selecting) return
        selecting = true
        buzz(HapticFeedbackConstants.CONFIRM)
        if (feel.sound) keySound?.play(KeySound.Click.MODIFIER)
        onKey(KeyAction.SelectText(true), true, at)
        invalidate()
    }

    /** Moves the cursor [delta] characters, one key event per character. */
    private fun moveCursorBy(delta: Int) {
        val step = if (delta < 0) -1 else 1
        repeat(kotlin.math.abs(delta)) { onKey(KeyAction.MoveCursor(step), true, SystemClock.uptimeMillis()) }
    }

    /** Follows the finger on the trackpad ([startTrackpad]). */
    private fun track(x: Float, y: Float) {
        val steps = ((x - downX) / (cursorStep * TRACKPAD_STEP)).toInt()
        if (steps != movedSteps) {
            moveCursorBy(steps - movedSteps)
            movedSteps = steps
        }
        val lines = ((y - downY) / (keyHeight * TRACKPAD_LINE)).toInt()
        if (lines != movedLines) {
            onKey(KeyAction.MoveLine(lines - movedLines), true, SystemClock.uptimeMillis())
            movedLines = lines
        }
    }

    private val deleteBuzzer = DeleteBuzzer(context)

    /**
     * Vibrates for [count] deletions the service just carried out for a held backspace, by stage
     * ([DeleteStage]): a pulse for each, stronger and a little longer from letters to words to
     * lines, spread so no two run together. The service calls it only for deletions it did.
     */
    fun deleteBuzz(stage: DeleteStage, count: Int) {
        val interval = when (stage) {
            DeleteStage.LETTER -> repeatInterval.toInt()
            DeleteStage.WORD -> maxOf(paced(WORD_DELETE_INTERVAL).toInt(), count * WORD_PULSE_SPACE_MS)
            DeleteStage.LINE -> paced(LINE_DELETE_INTERVAL).toInt()
        }
        val pulses = deleteBuzzer.pulsesFor(stage, count, interval)
        deleteBuzzer.play(stage, pulses, haptics)
        // The same deletions make a click each, at their pulses' starts: light for a letter, deeper
        // and longer for a word, deepest for a line.
        val sounds = keySound?.takeIf { feel.sound } ?: return
        val (click, volume) = when (stage) {
            DeleteStage.LETTER -> KeySound.Click.DELETE to KeySound.VOLUME * 0.7f
            DeleteStage.WORD -> KeySound.Click.DELETE_WORD to KeySound.VOLUME * 0.9f
            DeleteStage.LINE -> KeySound.Click.DELETE_LINE to KeySound.VOLUME
        }
        DeleteBuzzPlan.onsets(pulses).forEach { at ->
            if (at == 0) sounds.play(click, volume)
            else {
                val later = Runnable { sounds.play(click, volume) }
                deleteSounds += later
                postDelayed(later, at.toLong())
            }
        }
    }

    /** Clicks of a delete still to come, dropped when the finger lifts or the keyboard goes. */
    private val deleteSounds = mutableListOf<Runnable>()

    private fun dropDeleteSounds() {
        deleteSounds.forEach(::removeCallbacks)
        deleteSounds.clear()
    }

    /** A light tick while the cursor moves (the service calls it as the cursor passes a word). */
    fun tick() {
        if (feel.cursor) buzz(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /**
     * The cursor moved one step on the space-bar trackpad: a tick felt and, with key sounds on, a
     * light click heard, for every character, unless the person turned that off (`feel.cursor`).
     */
    fun cursorTick() {
        if (!feel.cursor) return
        buzz(HapticFeedbackConstants.KEYBOARD_TAP)
        if (feel.sound) keySound?.play(KeySound.Click.TICK, KeySound.VOLUME * 0.8f)
    }

    private val vibration = KeyVibration(context)

    /** 手指在工具栏上滑到另一个图标时的轻震，保留用户震动强度。Returns: 为 false 时由调用者改用系统触感。 */
    internal fun passTick() = vibration.play(feel.strength, HapticFeedbackConstants.CLOCK_TICK, tidal)

    /** 由语音面板的聆听回调触发，保留用户震动强度。 */
    internal fun voiceReady() = vibration.voiceReady(feel.strength)

    /** Plays haptic feedback [type] when the person has it on, at the strength they chose. */
    private fun buzz(type: Int, soft: Boolean = false) {
        if (!haptics || vibration.play(feel.strength, type, soft)) return
        if (!performHapticFeedback(type) && soft && type != HapticFeedbackConstants.CLOCK_TICK) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** Plays the system key click for [action] when the person has key sounds on. */
    private fun click(action: KeyAction) {
        if (!feel.sound) return
        keySound?.let { k ->
            return k.play(
                when (action) {
                    KeyAction.Backspace -> KeySound.Click.DELETE
                    KeyAction.Space, KeyAction.Enter, KeyAction.Shift -> KeySound.Click.MODIFIER
                    else -> KeySound.Click.KEY
                },
            )
        }
        val effect = when (action) {
            KeyAction.Backspace -> AudioManager.FX_KEYPRESS_DELETE
            KeyAction.Space -> AudioManager.FX_KEYPRESS_SPACEBAR
            KeyAction.Enter -> AudioManager.FX_KEYPRESS_RETURN
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }
        audio.playSoundEffect(effect, -1f)
    }

    /** The one-handed keys' inner edge (toward the empty strip), in view pixels. */
    private fun innerEdge(): Float {
        val full = width - side * 2
        return if (oneHanded == com.yuanzhe.kotomo.settings.OneHanded.RIGHT) side + full * (1 - shownShare) else side + full * shownShare
    }

    /** The share of the width the keys would keep with their inner edge at [x], within the allowed widths. */
    private fun shareAt(x: Float): Float {
        val full = width - side * 2
        val share = if (oneHanded == com.yuanzhe.kotomo.settings.OneHanded.RIGHT) (width - side - x) / full else (x - side) / full
        return share.coerceIn(OneHandedMemory.WIDTH_RANGE.first / 100f, OneHandedMemory.WIDTH_RANGE.last / 100f)
    }

    /** Centres of the one-handed side buttons (swap side, full width) in the empty strip, or null. */
    private fun sideButtons(): Pair<Pair<Float, Float>, Pair<Float, Float>>? {
        if (!oneHandedActive) return null
        val full = width - side * 2
        val strip = full * (1 - shownShare)
        val cx = if (oneHanded == com.yuanzhe.kotomo.settings.OneHanded.RIGHT) side + strip / 2 else width - side - strip / 2
        val mid = height / 2f
        return (cx to mid - keyHeight * 0.7f) to (cx to mid + keyHeight * 0.7f)
    }

    private fun startSwipe() {
        if (swiping) return
        swiping = true
        removeCallbacks(longPress)
        removeCallbacks(repeatBackspace)
        popupLayer.hidePreview()
    }

    /**
     * What the balloon shows while a flick on [key] would do [what]: the capital, the hint or the
     * action's sign; null for a flick that does nothing here.
     */
    private fun flickPreview(what: Shortcut, key: PlacedKey): String? = when (what) {
        Shortcut.CAPITAL -> key.key.label.uppercase()
        Shortcut.HINT -> key.key.hint
        Shortcut.UNDO -> "↶"
        Shortcut.REDO -> "↷"
        Shortcut.COPY -> "⧉"
        Shortcut.PASTE -> "📋"
        Shortcut.SELECT_ALL -> "▣"
        Shortcut.HIDE -> "⌄"
        Shortcut.LINE_START -> "⇤"
        Shortcut.LINE_END -> "⇥"
        else -> null
    }

    /** The balloon over [key]: a capital while the finger came from Shift. */
    private fun showPreview(key: PlacedKey) {
        if (!style.balloon) return popupLayer.hidePreview()
        popupLayer.showPreview(if (fromShift) key.key.label.uppercase() else key.key.label, key, this)
    }

    /**
     * Lets go of the pressed key: types it (or ends its drag) when [commit].
     * Inputs: [at] is the release's event time (uptime); the key is typed then, so it is the time
     * handed on, from which [Probe.candidateDraw] counts (the press itself is in [Probe.keyDraw]).
     */
    private fun release(commit: Boolean, at: Long = SystemClock.uptimeMillis()) {
        removeCallbacks(longPress)
        removeCallbacks(repeatBackspace)
        dropDeleteSounds()
        popupLayer.hidePreview(retract = commit && !swiping && !longPressed)
        if (commit && (hintFlick || downFlick) && !longPressed && feel.flick && tidal && ValueAnimator.areAnimatorsEnabled()) {
            deleteBuzzer.slide(flickFeel.settle(KeyVibration.share(feel.strength, false)), false, haptics)
        }
        val key = pressed ?: return
        pressed = null
        when {
            commit && undoSwipe && key.key.action == KeyAction.Backspace -> onKey(KeyAction.UndoDelete, true, at)
            swiping -> if (commit && key.key.action == KeyAction.Backspace && deleteWords > 0) {
                onKey(KeyAction.DeleteWords(deleteWords), true, at)
            }
            commit && downFlick && !longPressed -> flicked(key, gestures.swipeDown, at)
            // A flick up on a mark: its other width, as a choice of the long-press popup would be.
            commit && hintFlick && !longPressed -> key.key.up?.let { onKey(KeyAction.Text(it), true, at) } ?: flicked(key, gestures.swipeUp, at)
            // 123/ABC already switched the layout as the finger went down.
            commit && !longPressed && firedOnDown && key === downKey -> Unit
            commit && !longPressed -> {
                // A slide from Shift types the capital: the key's own text is the layout's (lowercase),
                // so the capital is made here, and Shift's tap is skipped when the keys already were.
                val typed = key.key.action
                val capital = if (fromShift && typed is KeyAction.Text) KeyAction.Text(typed.text.uppercase()) else typed
                if (fromShift && capital != typed) onKey(KeyAction.Shift, false, at)
                lastTap = ((downX - key.centerX) / (key.right - key.left)) to ((downY - key.centerY) / (key.bottom - key.top))
                onKey(capital, false, at)
                lastTap = null
                if (returnToLetters && key !== downKey) onKey(KeyAction.Letters, false, at)
            }
        }
        if (selecting) {
            // The first finger lifted: the text stays selected, the cursor's moves are plain again.
            selecting = false
            onKey(KeyAction.SelectText(false), true, at)
        }
        downKey = null
        firedOnDown = false
        fromShift = false
        hintFlick = false
        downFlick = false
        undoSwipe = false
        popupLayer.hideLoupe()
        returnToLetters = false
        swiping = false
        trackpad = false
        invalidate()
    }

    /** Ends a flick on a letter key: types its corner hint, or has the service do [what]. */
    private fun flicked(key: PlacedKey, what: Shortcut, at: Long) {
        val hint = key.key.hint
        if (what == Shortcut.HINT && hint != null) onKey(KeyAction.Text(hint), true, at)
        else (key.key.action as? KeyAction.Text)?.let { onKey(KeyAction.Run(what, it.text), true, at) }
    }

    /** 输入法窗口隐藏或键盘被面板替换时，撤销待绘帧和按压残影。 */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (glass == null) return
        if (isVisible && windowActive) windowActive(true) else stopGlass()
    }

    /** 取消背景的下一帧。普通按压帧由视图树统一调度。 */
    private fun stopGlass() {
        if (driftPending) removeCallbacks(driftFrame)
        driftPending = false
        motion?.clear()
        popupLayer.settle()
    }

    override fun onDetachedFromWindow() {
        stopGlass()
        super.onDetachedFromWindow()
        removeCallbacks(longPress)
        removeCallbacks(repeatBackspace)
        dropDeleteSounds()
        if (popupActions != null) closePopup(commit = false)
        pressed = null
    }
}

/**
 * Holds the input view: [content] (candidate bar and keys) decides the size, and [popups] covers
 * exactly that area on top.
 *
 * Notes: a plain FrameLayout would let the full-size popup layer stretch the input view to the
 * whole window height. While [floating] (PLAN §10.9) the view takes the whole height it is given
 * and places the content, [floatWidth] wide, at its offset (dragged with [moveBy]); the service
 * then makes only [contentRect] touchable, so the app stays usable around it.
 */
@SuppressLint("ViewConstructor")
class InputRoot(context: Context, private val content: View, private val popups: View) : android.widget.FrameLayout(context) {
    init {
        addView(content)
        addView(popups)
    }

    /** Whether the keyboard floats over the app instead of sitting at the bottom. */
    var floating = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** The floating keyboard's width in pixels. */
    var floatWidth = 0

    /** The floating keyboard's offset from the top left, in pixels; null puts it at the bottom centre. */
    private var offset: Pair<Int, Int>? = null

    /** The content's box in this view's coordinates (what is touchable while floating). */
    val contentRect = android.graphics.Rect()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = if (floating) MeasureSpec.makeMeasureSpec(floatWidth, MeasureSpec.EXACTLY) else widthMeasureSpec
        content.measure(wide, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val w = content.measuredWidth
        val h = content.measuredHeight
        popups.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        if (floating) {
            val full = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) resources.displayMetrics.heightPixels else MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), maxOf(full, h))
        } else {
            setMeasuredDimension(w, h)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = content.measuredWidth
        val h = content.measuredHeight
        val (x, y) = if (floating) clamp(offset ?: (((right - left) - w) / 2 to (bottom - top) - h)) else 0 to ((bottom - top) - h).coerceAtLeast(0)
        content.layout(x, y, x + w, y + h)
        popups.layout(x, y, x + w, y + h)
        contentRect.set(x, y, x + w, y + h)
    }

    /** Moves the floating keyboard by ([dx], [dy]) pixels, kept inside this view. */
    fun moveBy(dx: Int, dy: Int) {
        offset = clamp((offset ?: (contentRect.left to contentRect.top)).let { (x, y) -> x + dx to y + dy })
        requestLayout()
    }

    private fun clamp(at: Pair<Int, Int>) =
        at.first.coerceIn(0, maxOf(0, width - content.measuredWidth)) to at.second.coerceIn(0, maxOf(0, height - content.measuredHeight))
}

/**
 * Draws the floating keyboard's grip, a short bar above the candidate bar; dragging it moves the
 * keyboard ([onDrag] receives the movement in pixels) (PLAN §10.9).
 */
@SuppressLint("ViewConstructor")
class FloatGrip(context: Context, private val onDrag: (dx: Int, dy: Int) -> Unit) : View(context) {
    private val res = context.resources
    private val gripHeight = res.getDimensionPixelSize(R.dimen.kb_float_grip_height)
    private val barWidth = res.getDimension(R.dimen.kb_float_grip_bar)
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = KeyboardColors.color(context, R.color.kb_ink_secondary) }
    private var lastX = 0f
    private var lastY = 0f

    init {
        contentDescription = res.getString(R.string.float_grip)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), gripHeight)

    override fun onDraw(canvas: android.graphics.Canvas) {
        val h = gripHeight / 6f
        canvas.drawRoundRect(width / 2f - barWidth / 2, height / 2f - h / 2, width / 2f + barWidth / 2, height / 2f + h / 2, h / 2, h / 2, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.rawX; lastY = event.rawY }
            MotionEvent.ACTION_MOVE -> {
                onDrag((event.rawX - lastX).toInt(), (event.rawY - lastY).toInt())
                lastX = event.rawX
                lastY = event.rawY
            }
        }
        return true
    }
}
