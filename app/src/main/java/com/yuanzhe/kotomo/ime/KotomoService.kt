/**
 * [INPUT]: 接收 Android 输入事件、用户偏好与引擎快照。
 * [OUTPUT]: KotomoService 调度输入会话、候选上屏、联想隔离和误选撤销。
 * [POS]: 主线程提交原文。仅翻译期间挂载翻译卡片。输入窗口铺到导航条下面，键盘或面板的背景画到屏幕底。
 *        按原序号重排，补入本地热词。用同一提交事件撤销 Mitsu 和个人样本。
 *        每次输入框编辑经 FieldEdits 核对结果，接受后才学习、登记撤销和推进组合。退格恢复按 NextWordStep 撤回词对。
 *        删词经 LearningData.forgetWord 汇总各存储结果，失败时提示。混合模式只在开着日语时补假名。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.app.LocaleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.LocaleList
import android.os.IBinder
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.TextAttribute
import android.content.ClipData
import com.yuanzhe.kotomo.ai.AiActivity
import com.yuanzhe.kotomo.ai.AiHandoff
import com.yuanzhe.kotomo.ai.AiLanguage
import com.yuanzhe.kotomo.ai.AiRequest
import com.yuanzhe.kotomo.ai.LocalLlm
import com.yuanzhe.kotomo.ai.VoiceFix
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.yuanzhe.kotomo.settings.MainActivity
import android.content.ClipboardManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.yuanzhe.kotomo.ime.clipboard.Clip
import com.yuanzhe.kotomo.ime.clipboard.ClipboardHistory
import com.yuanzhe.kotomo.ime.clipboard.ClipboardPanel
import com.yuanzhe.kotomo.ime.clipboard.CopiedImage
import com.yuanzhe.kotomo.ime.clipboard.QuickPaste
import com.yuanzhe.kotomo.ime.clipboard.QuickPasteStrip
import com.yuanzhe.kotomo.settings.ChineseScript
import com.yuanzhe.kotomo.settings.CompositionKeys
import com.yuanzhe.kotomo.settings.CrossLanguage
import com.yuanzhe.kotomo.settings.EnterKey
import com.yuanzhe.kotomo.settings.Shortcut
import com.yuanzhe.kotomo.settings.SpaceKey
import com.yuanzhe.kotomo.settings.PcHost
import com.yuanzhe.kotomo.settings.PrimaryLanguage
import com.yuanzhe.kotomo.settings.Settings
import com.yuanzhe.kotomo.settings.SettingsStore
import com.yuanzhe.kotomo.settings.SplitLayout
import com.yuanzhe.kotomo.settings.asTheme
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.annotation.RequiresApi
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.updatePadding
import androidx.core.view.WindowInsetsCompat.Type
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.dictionary.DictionaryStore
import com.yuanzhe.kotomo.engine.Core
import com.yuanzhe.kotomo.engine.English
import com.yuanzhe.kotomo.engine.Lang
import com.yuanzhe.kotomo.engine.Mozc
import com.yuanzhe.kotomo.engine.Origin
import com.yuanzhe.kotomo.engine.Piece
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator
import java.io.File
import com.yuanzhe.kotomo.engine.Rime
import com.yuanzhe.kotomo.engine.Snapshot
import com.yuanzhe.kotomo.engine.SnapshotCandidate
import java.io.IOException

/**
 * Runs the Kotomo keyboard: spike S1's input method skeleton with the S2 Chinese and S4 English
 * engines.
 *
 * Notes: UI work runs on the main thread; the native engines run only on the single engine
 * thread ([engine]). Letters build a composition shown as composing text. In English mode the
 * candidates are the typed word first (space commits it; nothing is replaced automatically), then
 * the engine's corrections and completions, and after a committed word its next-word predictions.
 * In Japanese mode Mozc converts the romaji: the composition shows kana, the first candidate is the
 * whole sentence, Enter keeps the kana.
 * In Chinese mode librime owns the composition: every key goes to the engine thread in order,
 * librime decides whether it belongs to the composition, and the main thread applies the result;
 * librime opens on the data already deployed; when the bundled data changed, [RimeDeployService]
 * deploys it in its own process and the new build replaces the old one when it is done, so typing
 * goes on meanwhile. Only before the very first deploy has finished do letters type directly. Mixed mode uses librime too until
 * the mixed coordinator (S6) exists. Each update carries a
 * generation number and a stale engine result never replaces a newer one. Password, e-mail, URL
 * and raw-key fields get direct typing with no composition and no candidates; sensitive fields
 * ([Fields.sensitive]: passwords and fields asking for no personalized learning) learn and record
 * nothing, while a field that only asks for no learning still converts Chinese and Japanese. The service is its own LifecycleOwner and SavedStateRegistryOwner
 * so Compose panels can run in its window.
 */
class KotomoService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val engineThread = HandlerThread("kotomo-engine").also { it.start() }
    /** The engine thread's queue; the only place native engines are called. */
    private val engine = Handler(engineThread.looper)
    private val main = Handler(Looper.getMainLooper())
    /** Engine thread only. */
    private var english: English? = null
    /** Engine thread only: Mozc, opened on first use of Japanese mode (null until then or without data). */
    private var mozc: Mozc? = null
    private var mozcTried = false
    /** Engine thread only: librime deployed and its session open. */
    private var rimeReady = false
    /** Main thread: librime was opened after the first unlock, so its build can be checked ([syncRimeBuild]). */
    private val rimeChecked = MutableStateFlow(false)
    /** Serializes [syncRimeBuild]: the settings watch and a finished deploy both call it. */
    private val rimeBuildLock = Mutex()

    private lateinit var keyboard: KeyboardView
    private lateinit var barContainer: FrameLayout
    /** The code being typed, split into syllables, above the candidates (`keys.preedit`). */
    private lateinit var preeditBar: PreeditBar
    private lateinit var candidateBar: CandidateBar
    private lateinit var detailsBar: CandidateDetailsBar
    private lateinit var panelHost: FrameLayout
    private lateinit var popupLayer: PopupLayer
    private lateinit var content: LinearLayout
    private var emojiPanel: ComposeView? = null
    private var candidatesPanel: ComposeView? = null
    /** Main thread: the forms panel of a Japanese word or sentence (PLAN §10.1) and what it shows. */
    private var formsPanel: ComposeView? = null
    private val formsView = androidx.compose.runtime.mutableStateOf<FormsView?>(null)
    private var currentFormsTarget: Inflection.Target? = null
    private var focusedFormsTarget: Inflection.Target? = null
    private var formsReturnToSegments = false
    private var formsPickAction: ((text: String, reading: String) -> Unit)? = null
    private var kanjiScript: KanjiScript? = null
    private var detailsToken = 0
    private var popupOverlayActive = false
    private var quickStripWanted = false
    private var segmentPanel: ComposeView? = null
    private var quickPanel: ComposeView? = null
    private var clipboardPanel: ComposeView? = null
    /** Main thread: the app the clipboard panel was opened in (its package), for the per-app toggle. */
    private val clipboardApp = androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Main thread: whether the current field accepts image input via `commitContent`. */
    private var quickAcceptsImages by androidx.compose.runtime.mutableStateOf(false)
    /** Main thread: whether the current field is a number field for [QuickPasteStrip]. */
    private var quickNumberField by androidx.compose.runtime.mutableStateOf(false)
    /** The quick-paste strip above the keys (shown in the candidate bar's place). */
    private lateinit var quickStrip: ComposeView
    private lateinit var clipboard: ClipboardManager
    private lateinit var history: ClipboardHistory
    private val quickPaste = QuickPaste()
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClip() }
    /** Hides the strip when the offer runs out; one pending at a time. */
    private val quickStripTimeout = Runnable { updateQuickStrip() }
    /** Main thread: librime has a session (mirrors the engine thread's rimeReady). */
    private var rimeOpen = false
    /** Main thread: a toolbar notice shown for a moment, or null. */
    private var notice: String? = null
    /** Main thread: the last AI replacement, offered as Undo until the next key, or null. */
    private var aiUndo: AiUndo? = null

    private val composing = StringBuilder()
    /** Engine thread: Mixed mode's coordinator and the composition it holds. */
    private val mixed = MixedEngine()
    /** Engine thread: where the compiled cross-language lexicon lies in the APK, looked up once. */
    private var lexicon: MixedEngine.Lexicon? = null
    private var lexiconTried = false
    /** Main thread: the snapshot whose candidates Mixed mode shows, or null before it arrived. */
    private var mixedSnapshot: Snapshot? = null
    /** Main thread: for each shown Mixed candidate, its index in the snapshot, or a negative marker. */
    private var mixedIndexes = emptyList<Int>()
    /**
     * Main thread: where the next letter goes inside a Mixed or English composition, while that
     * is not its end (the person tapped into the letters or slid the space bar); null at the end.
     */
    private var compCursor: Int? = null
    /** Main thread: the composition [compCursor] stands for; any other change puts the cursor back at the end. */
    private var compCursorText = ""
    /** Main thread: the field position the keyboard last put the cursor at, until the field reports it. */
    private var compCursorEcho: Int? = null
    /**
     * Main thread: the text being translated while the translate card is open; every key goes to
     * it instead of the app's field ([getCurrentInputConnection]).
     */
    private var translating: TranslateBuffer? = null
    /** Main thread: the field range the translation replaces (the text the card started from). */
    private var translateRequest: AiRequest? = null
    /** 空值表示没有翻译会话。移除组合以停止光标帧和翻译任务。 */
    private val translateState = androidx.compose.runtime.mutableStateOf<Triple<String, Int, Pair<Int, Int>>?>(null)
    /** The online model the translate card uses (`ai.remote.translate`), or null for ML Kit. */
    private val translateRemote = androidx.compose.runtime.mutableStateOf<com.yuanzhe.kotomo.ai.RemoteChat.Endpoint?>(null)
    private lateinit var translateHost: ComposeView

    /** While translating, the keys write into the translate card's text, not the app's field. */
    override fun getCurrentInputConnection(): InputConnection? = translating?.connection ?: super.getCurrentInputConnection()

    /** Main thread: the key clicks ([KeySound]), from the keyboard's creation to [onDestroy]. */
    private var keySound: KeySound? = null
    /** Main thread: where the composition starts in the field, as the field last reported it, or -1. */
    private var compStart = -1
    /**
     * Main thread: the letters and the text of the pieces committed one after another from one
     * Mixed composition (熊 for `xiong`, then 子 for `zi`), learned as one phrase when the last
     * piece is committed (熊子禹 for `xiongziyu`).
     */
    private val phraseLetters = StringBuilder()
    private val phraseText = StringBuilder()
    /** Main thread: the composition left after the last piece; the phrase goes on only from it. */
    private var phraseRest: String? = null
    /** Main thread: the engine may still hold a Mixed composition that the keyboard dropped. */
    /** Main thread: the piece of the best Mixed candidate chosen in the segment panel, or null. */
    private var mixedFocus: Int? = null
    /** Main thread: that piece's readings as the engine listed them, once they arrived. */
    private var mixedSpan: Snapshot? = null
    /** Main thread: fallback hiragana for [mixedFocus] when neither the piece nor [mixedSpan] carries kana. */
    private var mixedFocusHira = ""
    /** Main thread: the text the last Mixed commit put in the field, until another key is pressed. */
    private var mixedUndo: String? = null

    /** The generation of the newest Mixed conversion asked for; the engine thread reads it to drop a stale later stage. */
    @Volatile private var mixedLatest = 0

    /** What the last Mixed commit taught (its input, its candidate, the readings before), for [undoMixed]. */
    private var mixedLearned: Triple<String, com.yuanzhe.kotomo.engine.SnapshotCandidate, Learned>? = null
    /** What the last Mixed commit did to the next-word memory, for [undoMixed] to take back (review3 B5). */
    private var mixedNext: NextWordStep? = null
    private var mixedHeld = false
    /** The candidate the space key chose ([SpaceKey.NEXT]): the field shows it and Enter commits it. */
    private var spaceFocus: Int? = null
    /** A space ([SpaceKey.NEXT]) pressed before the engine answered the letters; it acts on the answer. */
    private var spacePending = false
    /** Main thread: the engine thread is deciding what a Mixed commit commits; keys wait in line. */
    private var mixedAwaiting = false
    private val queuedKeys = ArrayDeque<Triple<KeyAction, Boolean, Long>>()
    /** Main thread: counts the fields and cursor moves a late commit must not cross. */
    private var fieldSerial = 0
        set(value) {
            field = value
            predictions = emptyList()
        }
    /** Main thread: the generation and stage of the candidates on screen ([takes]). */
    private var shownGeneration = 0L
    private var shownStage = 0
    /** Main thread: librime calls asked and answered; candidates are drawn for the last one only. */
    private var rimeAsked = 0
    private var rimeAnswered = 0
    private var candidates = emptyList<String>()
    private var generation = 0
    /** Main thread: the emoji index (loaded off the main thread at start), for emoji suggestions. */
    private var emojiIndex: EmojiIndex? = null
    /** Main thread: the emoji among the shown candidates (picked as emoji, not as words). */
    private var emojiShown = emptySet<String>()
    /** Main thread: for each shown Chinese candidate, librime's index, or -1 for an emoji. */
    private var rimeIndexes = emptyList<Int>()
    /** Main thread: the kana reading Mozc gave for the current Japanese composition. */
    private var japaneseReading = ""
    /** Main thread: the current Japanese conversion's segments (bunsetsu), as Mozc gave them. */
    private var japaneseSegments = emptyList<Mozc.Segment>()
    /** Main thread: the Japanese candidates shown, each with its own reading (candidate details). */
    private var japaneseCandidates = emptyList<Candidates.Japanese>()
    /** Main thread: the segment being edited in the segment panel, or null for the whole sentence. */
    private var segmentFocus: Int? = null
    /** Main thread: Mozc could not open (no data in this build); Japanese mode says so once typing. */
    private var japaneseUnavailable = false
    /** librime's latest preedit and candidates, as last applied on the main thread. */
    private var chinesePreedit = ""
    /**
     * Main thread: whether the letter keys on screen hold the separator in Shift's place (B1,
     * A10), or null when another layout (symbols, keypad) is shown.
     */
    private var separatorShown: Boolean? = null
    /** Main thread: librime's raw input (the letters typed) as last applied, for switching modes. */
    private var chineseInput = ""
    /** Main thread: the mode fixed for the current app, or null (Compose state for the quick panel). */
    private val pinnedHere = androidx.compose.runtime.mutableStateOf<Mode?>(null)
    /** Main thread: the idiom completions from the downloaded Idioms dictionary (PLAN §10.8). */
    private var idioms = Idioms.NONE

    /** Main thread: the input view's root and the floating keyboard's grip, once the views exist. */
    private var inputRoot: InputRoot? = null
    private var floatGrip: FloatGrip? = null

    /**
     * Applies the floating keyboard setting (PLAN §10.9): the root takes the window's height with
     * a transparent background and places the keys, at most `layout.float_width_dp` wide, where they were
     * dragged; the grip shows above the candidate bar. The PC layout never floats.
     */
    private fun applyFloating() {
        val root = inputRoot ?: return
        val on = settings.floating && mode != Mode.PC
        val color = KeyboardColors.color(this, R.color.kb_background)
        val room = resources.displayMetrics.widthPixels
        root.floatWidth = minOf((room * FLOAT_SHARE).toInt(), (settings.floatWidthDp * resources.displayMetrics.density).toInt())
        root.floating = on
        root.setBackgroundColor(if (on) android.graphics.Color.TRANSPARENT else color)
        // The theme's picture lies behind the bar and the keys (PLAN §11.4).
        val picture = KeyboardColors.background
        if (picture != null) content.background = ThemeBackground(color, picture.first, picture.second) else content.setBackgroundColor(if (on) color else android.graphics.Color.TRANSPARENT)
        floatGrip?.visibility = if (on) View.VISIBLE else View.GONE
    }

    /**
     * Reports the keyboard's insets: while floating, the app keeps its whole window (nothing is
     * pushed up) and only the keyboard's own box takes touches (PLAN §10.9).
     */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val root = inputRoot ?: return
        if (!root.floating || !root.isShown) {
            when (reportedHeight) {
                ReportedHeight.FULL -> return
                ReportedHeight.SHORT -> outInsets.contentTopInsets += resources.getDimensionPixelSize(R.dimen.kb_height_nudge)
                ReportedHeight.NONE -> outInsets.contentTopInsets = window.window?.decorView?.height ?: return
            }
            // The keyboard itself is where it was: it keeps taking the touches on it.
            return
        }
        val at = IntArray(2).also(root::getLocationInWindow)
        val bottom = at[1] + root.height
        outInsets.contentTopInsets = bottom
        outInsets.visibleTopInsets = bottom
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(Rect(root.contentRect).apply { offset(at[0], at[1]) })
    }

    /** What [onComputeInsets] tells the app of the keyboard's height; not all of it only during [checkCovered]'s nudge. */
    private var reportedHeight = ReportedHeight.FULL
        set(value) {
            if (field == value) return
            field = value
            inputRoot?.requestLayout()
        }
    /** How often the keyboard was found over the text of the current field, and whether an answer about it is due. */
    private var coveredTimes = 0
    private var coverAsked = false
    private val checkCovered = Runnable {
        val root = inputRoot
        val ic = currentInputConnection
        if (root == null || ic == null || !isInputViewShown || root.floating || isFullscreenMode) return@Runnable
        coverAsked = ic.requestCursorUpdates(InputConnection.CURSOR_UPDATE_IMMEDIATE)
    }
    private val reportFull = Runnable {
        reportedHeight = ReportedHeight.FULL
        main.postDelayed(checkCovered, COVER_SETTLE_MS)
    }

    /**
     * Looks, once the keyboard has settled, whether the app moved its text above it, and if not
     * reports the keyboard's height again ([onUpdateCursorAnchorInfo]). WeChat on a Samsung phone,
     * in a chat opened from a message notification, leaves its text box behind the keyboard: it
     * misses the first report, and the system does not repeat one that has not changed.
     */
    private fun watchCovered() {
        stopWatchingCovered()
        main.postDelayed(checkCovered, COVER_SETTLE_MS)
    }

    /** Ends [watchCovered] with the full height reported. */
    private fun stopWatchingCovered() {
        main.removeCallbacks(checkCovered)
        main.removeCallbacks(reportFull)
        reportedHeight = ReportedHeight.FULL
        coveredTimes = 0
        coverAsked = false
    }

    /** Where the app's text cursor is, asked for by [checkCovered]. */
    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        super.onUpdateCursorAnchorInfo(info)
        if (!coverAsked) return
        coverAsked = false
        val at = floatArrayOf(info.insertionMarkerHorizontal, info.insertionMarkerBottom)
        if (at.any(Float::isNaN) || !::content.isInitialized) return
        info.matrix.mapPoints(at)
        val top = IntArray(2).also(content::getLocationOnScreen)[1]
        if (!WindowFit.covers(top, at[1], COVER_SLOP_DP * resources.displayMetrics.density)) return
        reportedHeight = WindowFit.nudge(coveredTimes) ?: return
        coveredTimes++
        main.postDelayed(reportFull, COVER_NUDGE_MS)
    }

    /** Main thread: the autofill suggestion strip over the toolbar (Android 11 and later). */
    private var inlineAutofill: InlineAutofill? = null

    /**
     * Asks the autofill service for inline suggestions to show in the bar (PLAN §10.10).
     * Returns: null (no request) when the switch is off, before the first unlock, or when the
     * system's inline UI does not take Kotomo's style.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!settings.inlineAutofill || locked) return null
        val strip = inlineAutofill ?: InlineAutofill(this).also { inlineAutofill = it }
        return strip.request(uiExtras)
    }

    /** Shows the autofill service's inline suggestions over the idle toolbar. */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val strip = inlineAutofill ?: return false
        strip.show(if (settings.inlineAutofill) response.inlineSuggestions else emptyList())
        return true
    }

    /** Main thread: what is kept for the current app (empty in sensitive and direct fields); Compose state for the More panel. */
    private val appSettings = androidx.compose.runtime.mutableStateOf(AppMemory())
    private var chineseCandidates = emptyList<String>()
    /** The last word committed in English mode, for predictions and bigram context. */
    private var previousWord: String? = null
    /**
     * Main thread: where each letter of [composing] was tapped, in the English engine's layout
     * space ([English.touchPoint]); null for a letter typed without a position.
     */
    private val taps = ArrayList<Pair<Int, Int>?>()
    private var mode = Mode.MIXED
    private var symbols = false
    private var symbolPage = 0
    private val shiftState = ShiftState()
    private val shift get() = shiftState.state
    /** Main thread: the field gets direct typing ([Fields.direct]). */
    private var direct = false
    /** Main thread: the field is sensitive ([Fields.sensitive]): nothing is learned or recorded. */
    private var sensitive = false
    /** Main thread: the field's hint names a secret ([Fields.guarded]): nothing is learned. */
    private var guarded = false
    /** Main thread: what the current field is for (e-mail, web address, phone, code, …). */
    private var field = Field.TEXT
    /** Main thread: smart quotes and bracket pairing for the current field (PLAN §10.8). */
    private val punctuation = SmartPunctuation()
    /** Main thread: the PC layout's page and modifiers (PLAN §10.11). */
    private val pc = PcInput { requestHideSelf(0) }
    /** Main thread: the Chinese script remembered for the current app, or null to follow the settings (Compose state, so the quick panel follows it). */
    private var appScript by androidx.compose.runtime.mutableStateOf<ChineseScript?>(null)
    /** Main thread: when the last plain space was typed (uptime), for the double-space full stop; 0 after other keys. */
    private var lastSpaceAt = 0L
    /** Main thread: a space was typed after a picked English word, which smart space may move. */
    private var autoSpaced = false
    /** Main thread: librime's latest candidates with their spelling and type. */
    private var rimeCandidates = emptyList<Rime.Candidate>()
    /** Main thread: the window's fold (hinge position and state), or null on devices without one. */
    private var fold: FoldingFeature? = null
    private var createdAt = 0L
    private lateinit var store: SettingsStore
    /** The job applying the store's changes; replaced when the store changes at the first unlock. */
    private var settingsWatch: Job? = null
    /**
     * Before the first unlock (Direct Boot, PLAN §8.1): only read-only built-in data, no personal
     * data read or written. Set on the main thread, read on the engine thread too.
     */
    @Volatile private var locked = false
    /** The theme the current views were built with (PLAN §11.4). */
    private var appliedLook: com.yuanzhe.kotomo.settings.Theme? = null
    /** The saved themes and the theme each mode uses (PLAN §11.4). */
    private val themeLibrary by lazy { com.yuanzhe.kotomo.settings.ThemeLibrary.get(this) }

    /**
     * Returns the theme the keyboard shows in [m]: the mode's own theme when one is set, otherwise
     * the current theme (the settings' base and key radius until the theme file exists).
     */
    private fun lookFor(m: Mode): com.yuanzhe.kotomo.settings.Theme {
        val current = store.themeFlow.value ?: settings.asTheme()
        return if (locked) current else themeLibrary.state.value.forMode(m, current)
    }

    /**
     * Rebuilds the views when the theme for the mode in use is not the one they were built with
     * (a theme edit, or a mode with its own theme).
     * Side effects: drops the cached panels and sets a new input view.
     */
    private fun checkLook() {
        if (appliedLook == null || appliedLook == lookFor(mode)) return
        rebuildViews()
    }

    /** Drops the cached panels and sets a new input view, built with the current theme and language. */
    private fun rebuildViews() {
        emojiPanel = null
        candidatesPanel = null
        formsPanel = null
        segmentPanel = null
        quickPanel = null
        clipboardPanel = null
        setInputView(onCreateInputView())
        refresh(0)
    }
    /** Main thread: the settings in force (the store's latest value; no I/O to read). */
    private val settings: Settings get() = store.current

    /** The interface language chosen on Kotomo's Interface language page (B8), or null to follow the system. */
    private var appLocales: LocaleList? = null
    /** The resources in [appLocales] for the window's current configuration; made when first needed. */
    private var localized: Resources? = null

    /**
     * Returns the service's resources in the interface language chosen in Kotomo (B8, device
     * feedback 2026-11-13). Android gives a per-app language to activities, but an input method's
     * window takes the display's configuration, so the keyboard looks its strings up here.
     * Notes: main thread; cached until the configuration or the chosen language changes, so the
     * key path pays nothing for it.
     */
    override fun getResources(): Resources {
        val base = super.getResources()
        val locales = appLocales ?: return base
        return localized ?: createConfigurationContext(Configuration(base.configuration).apply { setLocales(locales) })
            .resources.also { localized = it }
    }

    /** Drops the resources in the chosen language when the window's configuration changes (B8). */
    override fun onConfigurationChanged(newConfig: Configuration) {
        localized = null
        super.onConfigurationChanged(newConfig)
    }

    /**
     * Reads the interface language chosen in Kotomo (B8) and, when it changed since the views were
     * built, builds them again in it.
     * Side effects: may set a new input view. Notes: main thread, when the keyboard opens (one
     * binder call, not on the key path); per-app languages exist from Android 13.
     */
    private fun checkLanguage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val chosen = getSystemService(LocaleManager::class.java).applicationLocales.takeUnless { it.isEmpty }
        if (chosen == appLocales) return
        appLocales = chosen
        localized = null
        if (appliedLook != null) rebuildViews()
    }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        locked = !getSystemService(UserManager::class.java).isUserUnlocked
        store = if (locked) SettingsStore.forDirectBoot(this) else SettingsStore.get(this)
        lifecycleScope.launch { emojiIndex = runCatching { EmojiIndex.load(this@KotomoService) }.getOrNull() }
        clipboard = getSystemService(ClipboardManager::class.java)
        if (locked) {
            ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        } else {
            history = ClipboardHistory.get(this)
            clipboard.addPrimaryClipChangedListener(clipListener)
            LearningData.attach(::clearLearning)
        }
        // Folding, unfolding and half-folding relayout at once; the composition stays as it is.
        lifecycleScope.launch {
            runCatching {
                WindowInfoTracker.getOrCreate(this@KotomoService).windowLayoutInfo(this@KotomoService).collect { info ->
                    fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                    refresh(0)
                }
            }
        }
        settingsWatch = watchSettings()
        mode = settings.usable(memory()?.current?.lastMode)
        checkLanguage()
        ContextCompat.registerReceiver(
            this, deployDone, IntentFilter(RimeDeployService.ACTION_DONE), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        engine.post {
            english = openEnglish()
            openRime()
        }
    }

    /**
     * Returns the keyboard's own memory (the last mode, the mode and script per app, the emoji
     * history), or null before the first unlock, when credential-protected storage cannot be read
     * (Direct Boot).
     */
    private fun memory() = if (locked) null else KeyboardMemory.get(this)

    /** Receives the first unlock and leaves Direct Boot. */
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = leaveDirectBoot()
    }

    /**
     * Switches from Direct Boot to the person's data after the first unlock: their settings, the
     * clipboard history and their mode, and librime reopened on their user directory.
     * Notes: main thread; the cached panels are rebuilt, since they were made without personal data.
     */
    private fun leaveDirectBoot() {
        if (!locked) return
        locked = false
        unregisterReceiver(unlocked)
        settingsWatch?.cancel()
        store = SettingsStore.get(this)
        settingsWatch = watchSettings()
        history = ClipboardHistory.get(this)
        clipboard.addPrimaryClipChangedListener(clipListener)
        LearningData.attach(::clearLearning)
        mode = settings.usable(memory()?.current?.lastMode ?: mode)
        emojiPanel = null
        quickPanel = null
        clipboardPanel = null
        engine.post {
            if (rimeReady) Rime.shutdown()
            rimeReady = false
            openRime()
        }
    }

    /**
     * Clears the learning data while the keyboard runs (Privacy → Clear learning data,
     * [LearningData]): on the engine thread librime and Mozc close, their files go, and librime
     * opens again on its deployed data (Mozc opens on the next Japanese key).
     * Side effects: keeps the composition as typed; [done] runs on the main thread with whether
     * every learning file was deleted.
     */
    private fun clearLearning(done: (Boolean) -> Unit) {
        main.post { commitComposition() }
        engine.post {
            mixed.detach()
            if (rimeReady) Rime.shutdown()
            rimeReady = false
            mozc?.close()
            mozc = null
            mozcTried = false
            val ok = LearningData.deleteFiles(this)
            openRime()
            main.post { done(ok) }
        }
    }

    /**
     * Opens librime on the engine thread and reports the result to the main thread.
     * Notes: the app ships compiled data; it only needs unpacking (once per version). Without it
     * (a build made without the Linux prebuild) the phone compiles in RimeDeployService. Every
     * step is recorded for the diagnostics page: what was unpacked, whether librime opened, and
     * what it does with a fixed probe. Before the first unlock librime opens on the
     * device-protected shared data with a throwaway user directory, records nothing and starts
     * no deploy.
     */
    private fun openRime() {
        val files = RimeFiles(this)
        val beforeUnlock = locked
        val check = StringBuilder()
        try {
            val unpackMs = files.unpack(this)
            check.append("unpack=").append(if (unpackMs > 0) "${unpackMs}ms" else "kept")
            val user = if (beforeUnlock) files.lockedUser.apply { deleteRecursively() } else files.user
            user.mkdirs()
            check.append(" prebuilt=").append(files.prebuilt).append(" userBuild=").append(files.hasBuild)
            if (files.prebuilt) {
                rimeReady = Rime.initialize(files.shared.path, user.path)
                if (unpackMs > 0 && !beforeUnlock) {
                    files.writeReport(unpackMs, 0, rimeReady)
                    files.writeStatus(if (rimeReady) RimeFiles.Status.Prebuilt else RimeFiles.Status.Failed("prebuilt data did not open"))
                }
            } else if (files.hasBuild && !beforeUnlock) {
                rimeReady = Rime.initialize(files.shared.path, user.path)
            }
            check.append(" open=").append(rimeReady)
            if (rimeReady) check.append(" | ").append(Rime.selfCheck())
        } catch (e: Throwable) {
            rimeReady = false
            check.append(" error=").append(e.javaClass.simpleName).append(": ").append(e.message.orEmpty())
        }
        if (!beforeUnlock) runCatching { files.writeCheck(check.toString()) }
        val open = rimeReady
        val sharedOpencc = File(files.shared, "opencc")
        main.post {
            rimeOpen = open
            applyEngineSettings()
            // The settings watch then deploys if this version's data or the fuzzy rules need it.
            if (!beforeUnlock) rimeChecked.value = true
            lifecycleScope.launch(Dispatchers.IO) {
                val loaded = KanjiScript.load(sharedOpencc)
                withContext(Dispatchers.Main) {
                    if (loaded != null) {
                        kanjiScript = loaded
                        if (composing.isNotEmpty() && mode == Mode.MIXED && !direct) refresh(0)
                    }
                }
            }
            refresh(0)
        }
    }

    /**
     * Applies changes made in the settings app at once: relayout and the engines' options.
     * Returns: the collecting job (cancelled when the store changes after the first unlock).
     */
    private fun watchSettings() = lifecycleScope.launch {
        // The fuzzy-pinyin rules and the double-pinyin scheme decide which librime build the keyboard needs; act only on the
        // stored values (not the defaults before the first read) and never before the first unlock.
        launch {
            combine(rimeChecked, store.loaded.filterNotNull().map { Triple(it.chineseFuzzy, it.doublePinyin, it.chineseKeyCorrection) }.distinctUntilChanged(), ::Pair)
                .collect { (checked, rules) -> if (checked && !locked) syncRimeBuild(rules.first, rules.second, rules.third) }
        }
        // The person's dictionaries rewrote librime's tables: re-selecting the schema reloads them
        // (doc/en-us/dictionaries.md). Their files are personal data, never read before the first unlock.
        if (!locked) {
            // Mixed mode's learned readings (a commit, the settings page, Clear learning data):
            // the engine is told what they add to each reading's cost, off the key path.
            launch {
                MixedLearning.get(this@KotomoService).flow
                    .map { it.adjustments(System.currentTimeMillis()) }
                    .distinctUntilChanged()
                    .flowOn(Dispatchers.Default)
                    .collect { adjustments -> engine.post { mixed.learned(adjustments) } }
            }
            // How strongly the choices rank words (`learning.*`): the adjustments above follow.
            launch {
                store.loaded.filterNotNull().map { it.learning }.distinctUntilChanged().collect {
                    MixedLearning.get(this@KotomoService).tune(LearnTuning(it.speed.times, it.recentPercent / 100.0, it.lastingDays.toDouble()))
                }
            }
            // `privacy.learned_encrypted`: the stored value (not the default before the first
            // read) decides the form of the learned readings' file.
            launch {
                store.loaded.filterNotNull().map { it.learnedEncrypted }.distinctUntilChanged()
                    .collect {
                        MixedLearning.get(this@KotomoService).setEncrypted(it)
                        NextWords.get(this@KotomoService).setEncrypted(it)
                    }
            }
            launch {
                DictionaryStore.get(this@KotomoService).state.map { it.generation }.distinctUntilChanged()
                    .collect {
                        if (it > 0) {
                            applyEngineSettings()
                            store.loaded.value?.let { s -> syncRimeBuild(s.chineseFuzzy, s.doublePinyin, s.chineseKeyCorrection) }
                        }
                    }
            }
            // The idioms come from the downloaded Idioms dictionary; read again when the packs change.
            launch {
                val dictionaries = DictionaryStore.get(this@KotomoService)
                dictionaries.state.map { s -> s.downloadsEnabled to s.packs.firstOrNull { it.meta.id == Idioms.PACK }?.let { it.enabled to it.count } }
                    .distinctUntilChanged()
                    .collect { idioms = withContext(Dispatchers.IO) { Idioms.from(dictionaries.packTable(Idioms.PACK)) } }
            }
        }
        if (!locked) launch {
            // A theme edit or a new theme for a mode repaints everything (PLAN §11.4); not before
            // the first unlock, when the library's files cannot be read.
            kotlinx.coroutines.flow.combine(store.themeFlow, themeLibrary.state) { _, _ -> Unit }.collect { checkLook() }
        }
        store.flow.collect {
            if (it.incognito) forgetWordContext() else if (!it.mixed.predict) predictions = emptyList()
            if (!it.mixed.personalTraining && around?.personal == true) {
                around = around?.copy(personal = false)
                mixedClues = null
                engine.post { rimeAround = rimeAround?.copy(personal = false) }
            }
            if (it.mixed.contextOrder && !locked) sense.start() else if (sensing.isInitialized()) {
                around = null
                mixedClues = null
                contextUndo = null
                engine.post { rimeAround = null }
                sense.stop()
            }
            // A new theme repaints everything: rebuild the views and drop the cached panels.
            checkLook()
            // The mode in use was just hidden: move to one the language choice still offers.
            if (::keyboard.isInitialized && mode !in it.modes) switchMode(it.usable(mode), 0)
            if (::candidateBar.isInitialized) candidateBar.tools = it.tools
            if (!it.clipboard.quickPaste) quickPaste.done()
            quickPaste.windowMs = it.clipboard.quickPasteSeconds * 1000L
            refresh(0)
            applyEngineSettings()
        }
    }

    private val deployConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {}
        override fun onServiceDisconnected(name: ComponentName) {}
    }
    private var deployBound = false

    /** Binds to [RimeDeployService], which deploys on bind (main thread). */
    private fun startDeploy() {
        if (deployBound) return
        deployBound = bindService(Intent(this, RimeDeployService::class.java), deployConnection, BIND_AUTO_CREATE)
    }

    /** Receives the deploy process's result and swaps the new build in on the engine thread. */
    private val deployDone = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (deployBound) {
                unbindService(deployConnection)
                deployBound = false
            }
            if (!intent.getBooleanExtra(RimeDeployService.EXTRA_OK, false)) {
                refresh(0)
                return
            }
            // The rules may have changed while it deployed: a build staged for other rules is not
            // swapped in ([RimeFiles.promote]), and the files are compared with the rules again
            // only after the swap, so a deploy that just finished is never started twice.
            reopenRime({ it.promote() || it.hasBuild || it.prebuilt }) {
                lifecycleScope.launch { store.loaded.value?.let { syncRimeBuild(it.chineseFuzzy, it.doublePinyin, it.chineseKeyCorrection) } }
            }
        }
    }

    /**
     * Restarts librime on the engine thread after its build changed, then applies the settings
     * and drops the composition on the main thread.
     * Inputs: prepare runs with librime shut down and returns whether a build is there to open;
     * [then] runs on the main thread once librime is open again and the files are settled.
     */
    private fun reopenRime(prepare: (RimeFiles) -> Boolean, then: () -> Unit = {}) {
        engine.post {
            val files = RimeFiles(this@KotomoService)
            if (rimeReady) Rime.shutdown()
            rimeReady = false
            if (prepare(files)) rimeReady = Rime.initialize(files.shared.path, files.user.path)
            val open = rimeReady
            main.post {
                rimeOpen = open
                applyEngineSettings()
                clearChinese()
                refresh(0)
                then()
            }
        }
    }

    /**
     * Brings librime's build in line with this version's data, the fuzzy-pinyin [rules] (PLAN
     * §9.6), the [double] pinyin scheme (PLAN §10.4; it applies wherever pinyin is typed,
     * Mixed mode included) and Chinese mode's key [correction] (feedback B2): writes or removes the rule file, then deploys in the deploy process
     * when the build is not current, or, with prebuilt data and the default state (no rule on, full pinyin, the correction on), drops the deployed build so
     * librime reads the prebuilt data again (nothing compiles on the phone then).
     * Notes: main thread, files on the IO dispatcher; the keyboard keeps typing on the previous
     * build until the new one is swapped in. Never before the first unlock.
     */
    private suspend fun syncRimeBuild(rules: Set<FuzzyRule>, double: DoublePinyin?, correction: Boolean) = rimeBuildLock.withLock {
        val files = RimeFiles(this)
        val (drop, deploy) = withContext(Dispatchers.IO) {
            val text = Fuzzy.yaml(rules, double, correction)
            files.writeFuzzy(text)
            if (files.prebuilt && text == null && !files.packs.isFile) files.hasBuild to false else false to !files.current
        }
        if (drop) reopenRime({ it.dropBuild(); true })
        if (deploy) startDeploy()
    }

    /**
     * Opens the English dictionary in place from the APK (engine thread).
     * Returns: the engine, or null when the asset is missing or unreadable; English mode then
     * falls back to the typed word alone.
     */
    private fun openEnglish(): English? = try {
        assets.openFd(ENGLISH_DICT).use { English.open(applicationInfo.sourceDir, it.startOffset, it.length) }
    } catch (_: IOException) {
        null
    }

    override fun onCreateInputView(): View {
        val look = lookFor(mode)
        KeyboardColors.apply(this, look, if (locked) null else themeLibrary.image(look.image))
        appliedLook = look
        createdAt = SystemClock.uptimeMillis()
        window.window?.decorView?.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
        }
        val popups = PopupLayer(this)
        popupLayer = popups
        popupOverlayActive = false
        keyboard = KeyboardView(this, popups, ::onKey)
        detailsBar = CandidateDetailsBar(this) { clearDetails() }
        candidateBar = CandidateBar(this, { pick(it) }, ::toggleCandidates, ::onTool, ::showDetails) { leaveSearch(toPanel = true) }
        candidateBar.onListChanged = ::clearDetails
        candidateBar.tools = settings.tools
        // Nothing typed: the toolbar's last key closes the keyboard.
        candidateBar.onHide = { requestHideSelf(0) }
        // The microphone always on the toolbar: one tap and voice typing listens.
        candidateBar.onVoice = { if (voiceOpen) showKeyboard() else showVoice(listen = true) }
        candidateBar.onBurst = { tool, x, y -> popups.burst(tool, x, y, candidateBar) }
        // 键盘视图可能已被面板换下，系统触感因此由工具栏自己发出。
        candidateBar.onPass = { if (settings.feel.haptics && !keyboard.passTick()) candidateBar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
        // Kotomo's own key clicks, crisp like a phone's glass keyboard.
        keyboard.keySound = keySound ?: KeySound(this).also { keySound = it }
        panelHost = FrameLayout(this).apply { addView(keyboard) }
        keyboard.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (Probe.coldStartMs == null) Probe.coldStartMs = SystemClock.uptimeMillis() - createdAt
                keyboard.post { keyboard.viewTreeObserver.removeOnDrawListener(this) }
            }
        })
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        quickStrip = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                quickPaste.offer.collectAsState().value?.let { copied ->
                    QuickPasteStrip(
                        copied,
                        numberField = quickNumberField,
                        acceptsImages = quickAcceptsImages,
                        onPaste = { text ->
                            currentInputConnection?.commitText(text, 1)
                            quickPaste.done()
                            updateQuickStrip()
                        },
                        onPasteImage = { img ->
                            pasteImageBytes(img.bytes, img.mime)
                            quickPaste.done()
                            updateQuickStrip()
                        },
                        onMore = ::toggleQuickPanel,
                        onClose = {
                            quickPaste.done()
                            updateQuickStrip()
                        },
                    )
                }
            }
        }
        val barHeight = resources.getDimensionPixelSize(R.dimen.bar_height)
        // Autofill suggestions and quick paste share the candidate bar's fixed-height slot so
        // offering, dismissing, or switching between them never changes the keyboard's height.
        barContainer = FrameLayout(this).apply {
            addView(candidateBar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Built once: the system asks for the request before the first input view exists.
            val strip = inlineAutofill ?: InlineAutofill(this).also { inlineAutofill = it }
            (strip.view.parent as? ViewGroup)?.removeView(strip.view)
            strip.obscured = false
            strip.paint()
            barContainer.addView(strip.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            candidateBar.onIdle = { strip.barIdle = it }
            // Suggestions put aside wait behind a key at the toolbar's start (A5).
            strip.onWaiting = { candidateBar.autofillWaiting = it }
            candidateBar.autofillWaiting = strip.waiting
            candidateBar.onAutofill = { strip.dismissed = false }
            popups.onOverlayActive = {
                popupOverlayActive = it
                syncAutofillObscured()
            }
        }
        barContainer.addView(quickStrip, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        translateHost = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                val (text, cursor, composingRange) = translateState.value ?: return@setContent
                TranslateCard(
                    text = text,
                    cursor = cursor,
                    composing = composingRange,
                    onReplace = { result -> finishTranslate(result) },
                    onCopy = { result ->
                        clipboard.setPrimaryClip(ClipData.newPlainText(null, result))
                        showNotice(getString(R.string.ai_copied))
                    },
                    onClose = { finishTranslate(null) },
                    remote = translateRemote.value,
                    onMoveCursor = ::moveTranslateCursor,
                    onClear = ::clearTranslateText,
                )
            }
        }
        preeditBar = PreeditBar(this).apply {
            onCursor = { at ->
                if (editsInside && composing.isNotEmpty()) {
                    setCompCursor(at.coerceAtMost(composing.length))
                    currentInputConnection?.let(::showComposing)
                    refresh(0)
                }
            }
        }
        // Over the top of the bar, so the code being typed never adds a row of its own.
        barContainer.addView(preeditBar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(translateHost, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(barContainer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight))
            addView(detailsBar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(panelHost)
        }
        val root = InputRoot(this, content, popups)
        inputRoot = root
        floatGrip = FloatGrip(this) { dx, dy -> root.moveBy(dx, dy) }.also { content.addView(it, 0) }
        applyFloating()
        // The window reaches under the navigation bar on most devices, where the system draws its
        // own keyboard buttons; the keys stay above it on every device and posture. The insets are
        // read on the window's decor view, since the input view's parents do not pass them on.
        content.updatePadding(bottom = bottomSpace)
        window.window?.let(::reachUnderBar)
        window.window?.decorView?.let { decor ->
            ViewCompat.setOnApplyWindowInsetsListener(decor) { v, insets ->
                root.invalidate()
                ViewCompat.onApplyWindowInsets(v, insets)
            }
            ViewCompat.requestApplyInsets(decor)
        }
        // Checked before every frame, so a change of place or bar never shows a wrong strip.
        root.viewTreeObserver.addOnPreDrawListener { root !== inputRoot || fitBottom(root) }
        return root
    }

    /**
     * Lets the input window draw under the navigation bar (edge to edge) with no color of the
     * system's own there, and gives the bar's handle the contrast of the keyboard's background.
     * Side effects: window flags and system bar appearance of the input window only.
     * Notes: the bar used to show the window's default light gray (device review, 2026-12-28);
     * the space itself is left by [fitBottom].
     */
    private fun reachUnderBar(w: android.view.Window) {
        WindowCompat.setDecorFitsSystemWindows(w, false)
        @Suppress("DEPRECATION")
        w.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) w.isNavigationBarContrastEnforced = false
        val light = android.graphics.Color.luminance(KeyboardColors.color(this, R.color.kb_background)) >= .4f
        WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars = light
    }

    /** The space left under the keys, kept for the next input view so it opens at its height. */
    private var bottomSpace = 0
    /** Frames held back in a row by [fitBottom]. */
    private var bottomMoves = 0

    /**
     * Leaves the space under the keys that the system's bar covers ([WindowFit.bottomPadding]),
     * from where [root] is on the screen.
     * Returns: false when the space changed, which holds this frame back until it is laid out
     * again (at most twice in a row).
     */
    private fun fitBottom(root: View): Boolean {
        val insets = window.window?.decorView?.let(ViewCompat::getRootWindowInsets) ?: return true
        root.getLocationOnScreen(rootAt)
        val bottom = rootAt[1] + root.height
        val space = WindowFit.bottomPadding(bottom, screenHeight(), bottomInset(insets))
        // Whatever sits at the bottom reaches down over the bar itself, so the keyboard's background
        // (or a panel's, the same) runs to the screen's edge with no strip of plain color: the keys
        // through KeyboardView.underBar, a panel by growing by the bar and keeping its content above
        // it (panelUnderBar). Only with no keys on screen (a physical keyboard) is the space padding.
        val shown = panelHost.getChildAt(0)
        val keysAtBottom = shown === keyboard && keyboard.visibility == View.VISIBLE
        val panelAtBottom = shown != null && shown !== keyboard
        val under = if (keysAtBottom) space else keyboard.underBar
        val pad = if (keysAtBottom || panelAtBottom) 0 else space
        val panelHeight = keyboard.keysHeight + space
        val panelFits = !panelAtBottom || shown.layoutParams?.height == panelHeight
        if (space == bottomSpace && content.paddingBottom == pad && keyboard.underBar == under && panelFits && panelUnderBar.intValue == space) {
            bottomMoves = 0
            return true
        }
        // The keys' height budget counts the space actually taken at the bottom: recount it when that changes.
        val budgetChanged = space != bottomSpace
        bottomSpace = space
        if (budgetChanged) applyHeightLimit()
        keyboard.underBar = under
        panelUnderBar.intValue = space
        if (!panelFits) shown.layoutParams = shown.layoutParams.apply { height = panelHeight }
        content.updatePadding(bottom = pad)
        return ++bottomMoves > 2
    }

    /** Where the input root is on the screen, reused by [fitBottom] before every frame. */
    private val rootAt = IntArray(2)
    /** The screen's full height and the configuration it was read for: read again only when that changes. */
    private var screenPx = 0
    private var screenFor: android.content.res.Configuration? = null

    /** The screen's full height in pixels, read once per configuration instead of before every frame. */
    private fun screenHeight(): Int {
        val now = resources.configuration
        if (screenPx == 0 || screenFor != now) {
            screenPx = WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(this).bounds.height()
            screenFor = android.content.res.Configuration(now)
        }
        return screenPx
    }

    /**
     * Sets how tall the keys may be (half-folded, short windows): the window less the candidate bar
     * and the space actually taken at the bottom ([bottomSpace], as padding or as the part the keys
     * or a panel reach down over). KeyboardView adds [KeyboardView.underBar] back on top of the keys,
     * so the whole keyboard fits the budget once, never with the bar counted twice.
     */
    private fun applyHeightLimit(
        window: android.graphics.Rect = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this).bounds,
        posture: Posture = posture(window),
    ) {
        keyboard.heightLimit = posture.heightLimit(
            window.height(),
            (candidateBar.height.takeIf { it > 0 } ?: resources.getDimensionPixelSize(R.dimen.bar_height)) + bottomSpace,
            resources.displayMetrics.density, ResourcesCompat.getFloat(resources, R.dimen.kb_short_window_share), settings.tabletopLowerHalf,
        )
    }

    /** The bottom space the system keeps for itself: the navigation bar or its tappable buttons. */
    private fun bottomInset(insets: WindowInsetsCompat) = maxOf(
        insets.getInsets(Type.navigationBars()).bottom,
        insets.getInsets(Type.tappableElement()).bottom,
    )

    /**
     * Reads the window's size and the fold's position for the layout (PLAN §8.10).
     * Notes: main thread; the fold comes from the WindowManager flow collected in onCreate, in
     * the same window coordinates as the window metrics [bounds] (read once per refresh).
     */
    private fun posture(bounds: android.graphics.Rect): Posture {
        val density = resources.displayMetrics.density
        val f = fold
        val hinge = f?.bounds
        return Posture(
            bounds.width() / density, bounds.height() / density,
            hingeX = if (hinge != null && f.orientation == FoldingFeature.Orientation.VERTICAL && f.isSeparating) {
                hinge.left.toFloat()..hinge.right.toFloat()
            } else null,
            tabletopBottom = if (hinge != null && f.orientation == FoldingFeature.Orientation.HORIZONTAL && f.state == FoldingFeature.State.HALF_OPENED) {
                hinge.bottom.toFloat()
            } else null,
        )
    }

    /**
     * Passes the settings the engines hold to the engine thread: the Chinese script (the app's
     * remembered one first) and no learning in incognito mode, in sensitive fields and before the
     * first unlock (librime's private schema; T12).
     * Notes: setLearning re-selects the schema, which resets its options, so the script options
     * are set after it; exactly one of them is on, or none for OpenCC standard Traditional.
     */
    private fun applyEngineSettings() {
        val script = appScript ?: settings.chineseScript
        val learning = !incognito && !locked && !sensitive
        engine.post {
            if (rimeReady) {
                Rime.setLearning(learning)
                Rime.setOption("zh_hans", script == ChineseScript.SIMPLIFIED)
                Rime.setOption("zh_hant_tw", script == ChineseScript.TAIWAN)
                Rime.setOption("zh_hant_hk", script == ChineseScript.HONG_KONG)
            }
            // The region's words, read once per script from the same OpenCC tables (PLAN §10.3).
            if (script != regionalScript) {
                regionalScript = script
                val words = Regional.table(script)?.let { Regional.words(java.io.File(RimeFiles(this).shared, "opencc/$it")) }.orEmpty()
                main.post { regionalWords = words }
            }
        }
    }

    /** Engine thread: the script whose regional words were read last. */
    private var regionalScript: ChineseScript? = null
    /** Main thread: the regional words of the Taiwan or Hong Kong script, empty otherwise (PLAN §10.3). */
    private var regionalWords: Set<String> = emptySet()

    /**
     * Changes the Chinese script from the quick panel: for every app, and remembered for the
     * current one (not in incognito mode, sensitive or direct fields).
     */
    private fun setScript(script: ChineseScript) {
        val app = currentInputEditorInfo?.packageName
        if (app != null && appConfigurable) {
            appScript = script
            memory()?.update { m -> m.withApp(app) { it.copy(script = script) } }
        }
        store.set { it.copy(chineseScript = script) }
        applyEngineSettings()
    }

    /** Opens or closes the page of every candidate in the keyboard's place. */
    private fun toggleCandidates() {
        if (panelHost.getChildAt(0) === candidatesPanel || panelHost.getChildAt(0) === segmentPanel) {
            showKeyboard()
            return
        }
        if (mode == Mode.JAPANESE && !direct && japaneseSegments.isNotEmpty()) return showSegments()
        // Mixed mode opens every candidate; its pieces are one tap further (Segments).
        if (usesRime && !direct && chinesePreedit.isNotEmpty() && chineseLimit == Candidates.CHINESE_LIMIT) {
            // Chinese mode reads librime's list further for the page; the next key reads 30 again.
            chineseLimit = Candidates.CHINESE_EXPANDED
            rimeAsked++
            engine.post {
                val state = rimeState(false)
                main.post { applyChinese(state, 0) }
            }
        }
        val height = keyboard.keysHeight
        val panel = candidatesPanel ?: ComposeView(this).also { view ->
            candidatesPanel = view
            view.setContent {
                CandidatesPanel(
                    candidates = shownCandidates,
                    onPick = { index ->
                        clearDetails()
                        if (syllableSpan != null) return@CandidatesPanel pickSyllableWord(index)
                        val at = if (mode == Mode.MIXED && !direct) mixedIndexes.getOrNull(index) else null
                        val prefix = at != null && at >= 0 &&
                            mixedSnapshot?.candidates?.getOrNull(at)?.let { !it.sentence && it.pieces.isNotEmpty() } == true
                        if (!prefix) showKeyboard()
                        pick(index)
                    },
                    onBack = ::showKeyboard,
                    onLongPick = ::showDetails,
                    tags = shownTags,
                    actions = candidateActions,
                    syllables = syllableChoices,
                    onSyllable = ::openSyllable,
                    syllableUndo = syllableUndo,
                    onUndoSyllable = ::undoSyllable,
                    syllableActive = syllableActive,
                    onBackspace = {
                        onKey(KeyAction.Backspace, false, SystemClock.uptimeMillis())
                        if (composing.isEmpty() && chinesePreedit.isEmpty()) showKeyboard()
                    },
                    onEnter = {
                        showKeyboard()
                        onKey(KeyAction.Enter, false, SystemClock.uptimeMillis())
                    },
                )
            }
        }
        shownCandidates.value = candidates
        val pieces = if (mode == Mode.MIXED && !direct) mixedPieces().size else 0
        candidateActions.value = CandidateActions(
            segments = if (pieces > 1) ({ showSegments() }) else null,
            forms = if (pieces > 0 && currentFormsTarget != null) ({ mixedFocus = null; openSegmentForms() }) else null,
            kana = if (pieces > 0) ({ showSegments(0) }) else null,
        )
        updateSyllables()
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /**
     * Records a new clip when the field allows it (not sensitive, not incognito, history on) and
     * offers it on the quick-paste strip (main thread).
     */
    private fun onClip() {
        if (!::history.isInitialized) return
        val allowed = ClipboardHistory.allowedIn(currentInputEditorInfo, settings.copy(incognito = incognito))
        val copied = history.onPrimaryClip(
            clipboard.primaryClip,
            allowed,
            contentResolver,
            onImage = { offered ->
                main.post {
                    if (settings.clipboard.quickPaste) {
                        quickPaste.offer(offered)
                        updateQuickStrip()
                    }
                }
            },
        ) ?: return
        if (settings.clipboard.quickPaste) {
            quickPaste.offer(copied)
            updateQuickStrip()
        }
    }

    /** Returns whether [info] advertises support for any image MIME type via `EditorInfoCompat`. */
    private fun acceptsImages(info: EditorInfo?): Boolean {
        val target = info ?: return false
        return EditorInfoCompat.getContentMimeTypes(target).any { pattern ->
            ClipboardHistory.SUPPORTED_IMAGE_MIMES.any { ClipboardHistory.mimeMatches(it, pattern) }
        }
    }

    /** Identifies the current focused field for per-field quick-paste typing suppression. */
    private fun currentFieldKey(): String = currentInputEditorInfo?.let { "${it.packageName.orEmpty()}#${it.fieldId}" }.orEmpty()

    /**
     * Suppresses the current quick-paste offer in the current field once typing or text insertion
     * starts there, so word commits never make an already-seen clip bounce back.
     */
    private fun suppressQuickPasteInField(onlyWhenShown: Boolean) {
        if (onlyWhenShown && !quickStripWanted) return
        if (quickPaste.offer.value == null) return
        quickPaste.suppressIn(currentFieldKey())
        if (quickStripWanted) updateQuickStrip()
    }

    /**
     * Shows the quick-paste strip in the candidate bar's slot while a fresh clip is on offer
     * (with chips applicable to the current field, not yet suppressed by typing here) and hides it
     * when the offer runs out, typing starts, another panel opens, or a notice is shown.
     */
    private fun updateQuickStrip() {
        syncActiveTool()
        if (!::quickStrip.isInitialized) return
        val info = currentInputEditorInfo
        val numberField = ((info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
        val imageField = acceptsImages(info)
        quickNumberField = numberField
        quickAcceptsImages = imageField
        val now = System.currentTimeMillis()
        val offer = quickPaste.current(now, currentFieldKey())
        val composingNow = composing.isNotEmpty() || chinesePreedit.isNotEmpty()
        val hasChips = offer != null && QuickPaste.chips(offer, numberField, imageField).isNotEmpty()
        quickStripWanted = settings.clipboard.quickPaste &&
            hasChips &&
            notice == null &&
            !composingNow &&
            emojiSearch == null &&
            ::panelHost.isInitialized &&
            panelHost.getChildAt(0) === keyboard
        updateHeaderVisibility()
        main.removeCallbacks(quickStripTimeout)
        val remaining = quickPaste.remainingMs(now)
        if (remaining > 0) main.postDelayed(quickStripTimeout, remaining)
    }

    /**
     * Keeps the toolbar's selected tool in step with what is open: a panel carries its tool as its
     * tag, and the translate card, which leaves the keys in place, counts while it is shown.
     */
    private fun syncActiveTool() {
        if (!::candidateBar.isInitialized || !::panelHost.isInitialized) return
        candidateBar.activeTool = panelHost.getChildAt(0)?.tag as? Tool ?: Tool.TRANSLATE.takeIf { translating != null }
    }

    /** Keeps popup overlay, detail-bar, and quick-paste obscuring state synchronized with [inlineAutofill]. */
    private fun syncAutofillObscured() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            inlineAutofill?.obscured = popupOverlayActive || (::detailsBar.isInitialized && detailsBar.current != null) || quickStripWanted
        }
    }

    /** Clears any open candidate details sheet and restores the regular candidate bar. */
    private fun clearDetails() {
        detailsToken++
        if (::detailsBar.isInitialized && detailsBar.current != null) detailsBar.show(null)
        updateHeaderVisibility()
    }

    /**
     * Coordinates visibility across `barContainer` (`candidateBar` + `quickStrip` + autofill)
     * and `detailsBar`, and updates the expand/collapse arrow on [candidateBar].
     */
    private fun updateHeaderVisibility() {
        if (!::detailsBar.isInitialized) return
        val showingDetails = detailsBar.current != null
        val detailsVis = if (showingDetails) View.VISIBLE else View.GONE
        if (detailsBar.visibility != detailsVis) detailsBar.visibility = detailsVis
        val barContainerVis = if (showingDetails) View.GONE else View.VISIBLE
        if (barContainer.visibility != barContainerVis) barContainer.visibility = barContainerVis
        val quickVis = if (!showingDetails && quickStripWanted) View.VISIBLE else View.GONE
        if (quickStrip.visibility != quickVis) quickStrip.visibility = quickVis
        val candidateVis = if (quickStripWanted) View.GONE else View.VISIBLE
        if (candidateBar.visibility != candidateVis) candidateBar.visibility = candidateVis
        candidateBar.expanded = ::panelHost.isInitialized && (panelHost.getChildAt(0) === candidatesPanel || panelHost.getChildAt(0) === segmentPanel)
        syncAutofillObscured()
    }

    /** Opens the clipboard history in the keyboard's place (the toolbar's clipboard button). */
    private fun showClipboard() {
        if (locked) return showNotice(getString(R.string.locked_notice))
        commitComposition()
        history.expire()
        // The app being typed in, for "Not in this app"; none in fields that keep nothing anyway.
        clipboardApp.value = currentInputEditorInfo?.packageName?.takeIf { ClipboardHistory.allowedIn(currentInputEditorInfo, settings.copy(incognito = incognito, clipboard = settings.clipboard.copy(excludedApps = emptySet()))) }
        val height = keyboard.keysHeight
        val panel = clipboardPanel ?: ComposeView(this).also { view ->
            clipboardPanel = view
            view.tag = Tool.CLIPBOARD
            view.setContent {
                val c = store.flow.collectAsState().value.clipboard
                val app = clipboardApp.value
                ClipboardPanel(
                    history.items.collectAsState(), c.retentionDays, c.history,
                    onPaste = {
                        currentInputConnection?.commitText(it, 1)
                        quickPaste.done()
                        showKeyboard()
                    },
                    onPin = { clip, on -> history.pin(clip.id, on) },
                    onDelete = { history.delete(it.id) },
                    onBack = ::showKeyboard,
                    onManage = { onTool(Tool.SETTINGS) },
                    appExcluded = app?.let { it in c.excludedApps },
                    onExclude = { off ->
                        if (app != null) store.set { it.copy(clipboard = it.clipboard.copy(excludedApps = if (off) it.clipboard.excludedApps + app else it.clipboard.excludedApps - app)) }
                    },
                    onPasteImage = ::pasteImageClip,
                    loadThumb = history::loadThumbnail,
                    onSearch = ::startClipSearch,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /**
     * Decrypts [clip]'s stored image on `Dispatchers.IO` and commits it to the focused field via
     * `InputConnectionCompat.commitContent`; shows a brief notice if the field rejects images.
     */
    private fun pasteImageClip(clip: Clip) {
        val image = clip.image ?: return
        val targetInfo = currentInputEditorInfo
        val accepted = targetInfo?.let { EditorInfoCompat.getContentMimeTypes(it).toList() }.orEmpty()
        if (targetInfo == null || ClipboardHistory.chooseCommitMime(image.mime, accepted) == null) {
            showKeyboard()
            showNotice(getString(R.string.clip_image_unsupported))
            return
        }
        quickPaste.done()
        showKeyboard()
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = history.readImageBytes(clip) ?: return@launch
            commitPreparedImage(bytes, image.mime, targetInfo, accepted)
        }
    }

    /**
     * Prepares an in-memory copied image on `Dispatchers.IO` and commits it to the focused field
     * via `InputConnectionCompat.commitContent`.
     */
    private fun pasteImageBytes(bytes: ByteArray, mime: String) {
        val targetInfo = currentInputEditorInfo
        val accepted = targetInfo?.let { EditorInfoCompat.getContentMimeTypes(it).toList() }.orEmpty()
        if (targetInfo == null || ClipboardHistory.chooseCommitMime(mime, accepted) == null) {
            showNotice(getString(R.string.clip_image_unsupported))
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            commitPreparedImage(bytes, mime, targetInfo, accepted)
        }
    }

    /** Writes a temporary share file via `FileProvider` and calls `commitContent` back on `main`. */
    private suspend fun commitPreparedImage(
        bytes: ByteArray,
        sourceMime: String,
        targetInfo: EditorInfo,
        accepted: List<String>,
    ) {
        val prepared = history.prepareShareFile(cacheDir, bytes, sourceMime, accepted) ?: run {
            main.post {
                if (currentInputEditorInfo === targetInfo) showNotice(getString(R.string.clip_image_unsupported))
            }
            return
        }
        val (shareFile, commitMime) = prepared
        val uri = FileProvider.getUriForFile(this, "$packageName.clipboard.fileprovider", shareFile)
        val desc = android.content.ClipDescription(getString(R.string.clip_tag_image), arrayOf(commitMime))
        withContext(Dispatchers.Main) {
            val ic = currentInputConnection
            if (currentInputEditorInfo !== targetInfo || ic == null) return@withContext
            val ok = InputConnectionCompat.commitContent(
                ic,
                targetInfo,
                InputContentInfoCompat(uri, desc, null),
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null,
            )
            if (!ok) showNotice(getString(R.string.clip_image_unsupported))
        }
    }

    /** Main thread: one-handed mode before the first unlock, when nothing may be written (null: none chosen). */
    private var lockedOneHanded: OneHandedMemory? = null
    /** Main thread: the one-handed side in force, for the quick panel. */
    private val quickOneHanded = androidx.compose.runtime.mutableStateOf(com.yuanzhe.kotomo.settings.OneHanded.OFF)

    /** Names the current screen and orientation (PLAN §8.10: one-handed mode is kept per device and orientation). */
    private fun screenKey(): String = resources.configuration.let {
        Posture.screenKey(it.smallestScreenWidthDp, it.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
    }

    /**
     * Returns one-handed mode on this screen in this orientation: as last chosen there, or, on a
     * screen never set, the side the settings chose before it was kept per screen.
     */
    private fun oneHandedHere(): OneHandedMemory =
        lockedOneHanded ?: memory()?.current?.oneHandedOn(screenKey(), settings.oneHanded) ?: OneHandedMemory(settings.oneHanded)

    /**
     * Changes one-handed mode on this screen in this orientation (the side buttons, the grip, the
     * quick panel); before the first unlock only until the keyboard closes.
     */
    private fun setOneHanded(change: (OneHandedMemory) -> OneHandedMemory) {
        val m = memory()
        if (m == null) lockedOneHanded = change(oneHandedHere()) else m.update { it.withOneHanded(screenKey(), settings.oneHanded, change) }
        refresh(0)
    }

    /** Main thread: the mode the quick panel shows (set each time it opens). */
    private val quickMode = androidx.compose.runtime.mutableStateOf(Mode.MIXED)
    /** The tools the bar does not show (hidden or without room), for the More panel's grid. */
    private val moreTools = androidx.compose.runtime.mutableStateOf(emptyList<Tool>())

    /** Opens or closes the quick settings (the toolbar's first button) in the keyboard's place. */
    private fun toggleQuickPanel() {
        if (panelHost.getChildAt(0) === quickPanel) {
            showKeyboard()
            return
        }
        quickMode.value = mode
        moreTools.value = Tool.configurable.sortedBy { settings.toolOrder.indexOf(it) } - candidateBar.shownTools.toSet()
        val height = keyboard.keysHeight
        val panel = quickPanel ?: ComposeView(this).also { view ->
            quickPanel = view
            view.tag = Tool.MORE
            view.setContent {
                QuickPanel(
                    store = store,
                    script = appScript,
                    onScript = ::setScript,
                    mode = quickMode,
                    oneHanded = quickOneHanded,
                    onOneHanded = { side -> setOneHanded { it.copy(side = side) } },
                    pinned = pinnedHere,
                    onPin = ::pinHere,
                    onOpenSettings = { onTool(Tool.SETTINGS) },
                    onBack = ::showKeyboard,
                    moreTools = moreTools,
                    onBurst = { tool, at ->
                        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                            val host = IntArray(2).also(panelHost::getLocationInWindow)
                            popupLayer.burst(tool, at.x - host[0], at.y - host[1], panelHost)
                        }
                    },
                    onTool = ::onTool,
                    app = appSettings,
                    onApp = ::setForApp,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    private val shownCandidates = androidx.compose.runtime.mutableStateOf(emptyList<String>())
    private val shownTags = androidx.compose.runtime.mutableStateOf(emptyList<String>())
    /** 候选页底部的入口：逐段修改、变形、假名与原文。 */
    private val candidateActions = androidx.compose.runtime.mutableStateOf(CandidateActions())
    /** The pinyin spellings the candidate page lists down its left ([Candidates.syllableChoices]). */
    private val syllableChoices = androidx.compose.runtime.mutableStateOf(emptyList<String>())
    private val syllableUndo = androidx.compose.runtime.mutableStateOf(false)
    /** The syllable whose words the page shows, or null for the whole composition's candidates. */
    private val syllableActive = androidx.compose.runtime.mutableStateOf<String?>(null)

    /**
     * Shows candidate [index]'s details in [detailsBar] (a long press on it): its reading, source,
     * and conflict-free action pills (`→ 日` / `→ 中`, Forget, Forms).
     * Notes: main thread, from what the last engine update carried; Mozc POS/forms arrive later.
     */
    private fun showDetails(index: Int) {
        val text = candidates.getOrNull(index) ?: return
        val rimeIndex = rimeIndexes.getOrElse(index) { index }
        val chinese = usesRime && !direct
        val rime = if (chinese && rimeIndex >= 0) rimeCandidates.getOrNull(rimeIndex) else null
        val emoji = text in emojiShown || (chinese && rimeIndex == Candidates.EMOJI)
        if (mode == Mode.MIXED && !direct) {
            val mixedCandidate = mixedIndexes.getOrNull(index)?.takeIf { it >= 0 }
                ?.let { mixedSnapshot?.candidates?.getOrNull(it) }
            showMixedDetails(index, text, mixedCandidate, emoji = emoji)
            return
        }
        val token = ++detailsToken
        val reading = when {
            emoji -> ""
            rime != null -> rime.comment.trim()
            mode == Mode.JAPANESE -> japaneseCandidates.firstOrNull { it.text == text }?.reading ?: japaneseReading
            else -> ""
        }
        val source = getString(
            when {
                emoji -> R.string.source_emoji
                rime != null -> when (rime.type) {
                    "user_phrase" -> R.string.source_learned
                    "user_table" -> R.string.source_your_dictionaries
                    "sentence" -> R.string.source_sentence
                    "completion" -> R.string.source_prediction
                    "punct" -> R.string.source_symbol
                    else -> R.string.source_chinese
                }
                mode == Mode.JAPANESE -> if (japaneseCandidates.any { it.cross && it.text == text }) R.string.source_cross_language else R.string.source_japanese
                mode == Mode.ENGLISH && index == 0 && text == composing.toString() -> R.string.source_typed
                mode == Mode.ENGLISH -> R.string.source_english
                else -> R.string.source_typed
            },
        )
        val info = if (reading.isEmpty()) source else getString(R.string.candidate_details, reading, source)
        val actions = ArrayList<CandidateAction>(2)
        if (!emoji && chinese) {
            kanjiScript?.toJapanese(text)?.let { ja ->
                val syllableCount = chinesePreedit.trim().split(' ').count { it.isNotEmpty() }
                if (text.length >= syllableCount) {
                    actions += CandidateAction(getString(R.string.candidate_to_japanese, ja)) {
                        applyChineseScriptSwitch(ja)
                    }
                }
            }
        }
        if (rime?.type == "user_phrase") {
            actions += CandidateAction(getString(R.string.candidate_forget)) { forget(index) }
        }
        if (!emoji && mode == Mode.JAPANESE && !direct) {
            kanjiScript?.toChinese(text, activeChineseScript())?.let { zh ->
                actions += CandidateAction(getString(R.string.candidate_to_chinese, zh)) {
                    commitJapaneseLiteral(zh)
                }
            }
        }
        detailsBar.show(CandidateDetailsState(info, actions))
        updateHeaderVisibility()
        // A Japanese word or sentence also shows its dictionary form, part of speech, and forms
        // (PLAN §10.1, §10.2).
        if (mode == Mode.JAPANESE && !direct && !emoji && reading.isNotEmpty()) {
            // The segments spell Mozc's best, which the context may have moved from the first place.
            val topSentence = japaneseSegments.joinToString("") { it.candidates.firstOrNull()?.value ?: it.reading }
            val segmentsForForms = if (japaneseSegments.size > 1 && text == topSentence) {
                japaneseSegments.map { seg -> (seg.candidates.firstOrNull()?.value ?: seg.reading) to seg.reading }
            } else {
                listOf(text to reading)
            }
            describeJapanese(token, text, reading, segmentsForForms) { chosenText, _ ->
                commitJapaneseLiteral(chosenText)
            }
        }
    }

    /**
     * Shows Mixed-mode details for [text] (reading, source/shared label, and optional `→ 日` / `→ 中`
     * script switch), querying Mozc for Japanese candidates, whole Mixed Japanese sentences, or
     * focused segments so POS and conjugation/keigo forms appear.
     */
    private fun showMixedDetails(
        index: Int,
        text: String,
        candidate: SnapshotCandidate?,
        emoji: Boolean = false,
        focusPiece: Piece? = null,
    ) {
        // A phrase the person taught (Candidates.MIXED_LEARNED): where it comes from, and Forget.
        if (focusPiece == null && mixedIndexes.getOrNull(index) == Candidates.MIXED_LEARNED && candidates.getOrNull(index) == text) {
            ++detailsToken
            val raw = composing.toString()
            detailsBar.show(
                CandidateDetailsState(
                    getString(R.string.source_learned),
                    listOf(CandidateAction(getString(R.string.candidate_forget)) { forgetPhrase(raw, text) }),
                ),
            )
            updateHeaderVisibility()
            return
        }
        val token = ++detailsToken
        val reading = if (candidate != null && !emoji && candidate.target == Lang.JAPANESE) {
            candidate.pieces.joinToString("") { it.reading }
        } else {
            ""
        }
        val shared = candidate != null && !emoji && isSharedZhJa(candidate)
        val source = getString(
            when {
                emoji -> R.string.source_emoji
                candidate == null -> R.string.source_typed
                shared -> R.string.source_shared_zh_ja
                candidate.crossLanguage -> R.string.source_cross_language
                candidate.target == Lang.JAPANESE -> R.string.source_japanese
                candidate.target == Lang.ENGLISH -> R.string.source_english
                else -> R.string.source_chinese
            },
        )
        val info = if (reading.isEmpty()) source else getString(R.string.candidate_details, reading, source)
        val actions = ArrayList<CandidateAction>(2)
        if (!emoji && candidate != null) {
            when (candidate.target) {
                Lang.CHINESE -> kanjiScript?.toJapanese(text)?.let { ja ->
                    actions += CandidateAction(getString(R.string.candidate_to_japanese, ja)) {
                        applyMixedScriptSwitch(ja, Lang.JAPANESE, candidate, focusPiece)
                    }
                }
                Lang.JAPANESE -> kanjiScript?.toChinese(text, activeChineseScript())?.let { zh ->
                    actions += CandidateAction(getString(R.string.candidate_to_chinese, zh)) {
                        applyMixedScriptSwitch(zh, Lang.CHINESE, candidate, focusPiece)
                    }
                }
                Lang.ENGLISH -> Unit
            }
        }
        detailsBar.show(CandidateDetailsState(info, actions))
        updateHeaderVisibility()
        val hasJapaneseTail = candidate != null && !emoji && (
            candidate.target == Lang.JAPANESE ||
                candidate.pieces.lastOrNull()?.typed == Lang.JAPANESE ||
                hasKana(candidate.pieces.lastOrNull()?.text.orEmpty())
            )
        if (hasJapaneseTail && (reading.isNotEmpty() || candidate.pieces.size > 1 || focusPiece != null)) {
            val raw = composing.toString()
            val pairs = candidate.pieces.map { it.text to it.reading }.ifEmpty { listOf(text to reading) }
            val onPickForm: (String, String) -> Unit = if (focusPiece != null) {
                { chosenText, chosenReading -> lockMixedPieceFromForms(focusPiece, chosenText, chosenReading) }
            } else {
                { chosenText, _ -> commitMixedLiteral(chosenText) }
            }
            describeJapanese(
                token = token,
                text = text,
                reading = reading,
                segmentsForForms = pairs,
                mixedRaw = raw,
                mixedPiecesForReading = candidate.pieces,
                onPickForm = onPickForm,
            )
        }
    }

    /**
     * Shows details in [detailsBar] when long-pressing item [index] inside [SegmentPanel].
     */
    private fun showSegmentDetails(index: Int) {
        if (mode == Mode.MIXED && !direct) {
            val focus = mixedFocus
            if (focus == null) {
                val (text, at) = mixedSentences().getOrNull(index) ?: return
                val c = if (at >= 0) mixedSnapshot?.candidates?.getOrNull(at) else null
                showMixedDetails(index, text, c)
                return
            }
            val piece = mixedPieces().getOrNull(focus) ?: return
            val (candidate, _) = mixedChoices(piece, composing.toString()).getOrNull(index) ?: return
            showMixedDetails(index, candidate.text, candidate, focusPiece = piece)
            return
        }
        val focus = segmentFocus ?: return showDetails(index)
        val seg = japaneseSegments.getOrNull(focus) ?: return
        val cand = Candidates.segment(seg).getOrNull(index) ?: return
        val token = ++detailsToken
        val reading = cand.reading.ifEmpty { seg.reading }
        val source = getString(R.string.source_japanese)
        val info = if (reading.isEmpty()) source else getString(R.string.candidate_details, reading, source)
        val actions = ArrayList<CandidateAction>(2)
        kanjiScript?.toChinese(cand.text, activeChineseScript())?.let { zh ->
            actions += CandidateAction(getString(R.string.candidate_to_chinese, zh)) {
                if (focus == japaneseSegments.lastIndex) showKeyboard()
                reconvert(Candidates.pick(japaneseSegments, focus, zh) ?: return@CandidateAction, focus + 1)
            }
        }
        detailsBar.show(CandidateDetailsState(info, actions))
        updateHeaderVisibility()
        if (reading.isNotEmpty()) {
            describeJapanese(token, cand.text, reading, listOf(cand.text to reading)) { chosenText, _ ->
                lockJapaneseSegmentFromForms(focus, chosenText)
            }
        }
    }

    /**
     * Asks Mozc's dictionary what Japanese candidate matches the current details sheet [token] and
     * adds its dictionary form, part of speech and, when forms exist for [segmentsForForms], the
     * Forms pill to Row 2 without disturbing existing action pills.
     * Notes: the lookup runs on the engine thread; details that closed or changed meanwhile stay put.
     */
    private fun describeJapanese(
        token: Int,
        text: String,
        reading: String,
        segmentsForForms: List<Pair<String, String>>,
        mixedRaw: String = "",
        mixedPiecesForReading: List<Piece> = emptyList(),
        onPickForm: ((String, String) -> Unit)? = null,
    ) {
        val incog = incognito || sensitive
        val returnToSegments = ::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel
        engine.post {
            val resolvedPairs = if (mixedPiecesForReading.isNotEmpty()) {
                mixedPiecePairsOnEngine(mixedPiecesForReading, mixedRaw, incog)
            } else {
                segmentsForForms
            }
            val lookupReading = reading.ifEmpty { resolvedPairs.joinToString("") { it.second } }
            val d = if (resolvedPairs.size == 1 && lookupReading.isNotEmpty()) {
                mozc?.describe(text, lookupReading)
            } else {
                null
            }
            val target = Inflection.extractTarget(resolvedPairs, ::describeWord)
            main.post {
                if (token != detailsToken) return@post
                val shown = detailsBar.current ?: return@post
                val hasForms = target != null && onPickForm != null &&
                    (resolvedPairs.size == 1 || target.forms.any { target.prefix + it.text + target.suffix != text })
                val baseEntry = d?.entry ?: target?.word?.text
                val extra = listOfNotNull(
                    baseEntry?.takeIf { it != text },
                    d?.pos?.let(::posLabel)?.let(::getString),
                ).joinToString(" · ")
                val updatedActions = if (hasForms) {
                    shown.actions + CandidateAction(getString(R.string.candidate_forms)) {
                        openForms(checkNotNull(target), returnToSegments = returnToSegments, onPick = checkNotNull(onPickForm))
                    }
                } else {
                    shown.actions
                }
                if (extra.isEmpty() && updatedActions.size == shown.actions.size) return@post
                detailsBar.show(
                    shown.copy(
                        info = if (extra.isEmpty()) shown.info else getString(R.string.candidate_word, shown.info, extra),
                        actions = updatedActions,
                    ),
                )
            }
        }
    }

    /**
     * Applies a Mixed-mode `→ 日` or `→ 中` script conversion [switched] for [candidate]: locks
     * the focused piece (or prefix) via `kLockText` so remaining letters stay composing, or commits
     * [switched] when it covers the whole composition.
     */
    private fun applyMixedScriptSwitch(
        switched: String,
        targetLang: Lang,
        candidate: SnapshotCandidate,
        focusPiece: Piece?,
    ) {
        if (focusPiece != null) {
            val reading = if (targetLang == Lang.JAPANESE && hasHiragana(focusPiece.reading)) focusPiece.reading else ""
            mixedFocus = null
            askMixed({ raw, touches, options ->
                mixed.lockText(raw, touches, options, focusPiece.begin, focusPiece.end, switched, reading, targetLang)
            }) { snapshot, raw ->
                val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= focusPiece.end }
                if (next >= 0) mixedFocus = next else showKeyboard()
                raw
            }
            return
        }
        if (!candidate.sentence && candidate.pieces.isNotEmpty()) {
            val begin = candidate.pieces.first().begin
            val end = candidate.pieces.last().end
            val reading = if (targetLang == Lang.JAPANESE) {
                candidate.pieces.joinToString("") { it.reading }.takeIf(::hasHiragana).orEmpty()
            } else ""
            askMixed({ raw, touches, options ->
                mixed.lockText(raw, touches, options, begin, end, switched, reading, targetLang)
            }) { _, raw ->
                showKeyboard()
                raw
            }
            return
        }
        commitMixedLiteral(switched)
    }

    /**
     * Commits the letters before the cursor inside the composition as typed (`abc` of `abc|nihao`)
     * and keeps the ones after it as the composition, whose candidates the next refresh asks for.
     */
    private fun splitAtCursor(ic: InputConnection) {
        val at = compCursorAt()
        val head = composing.substring(0, at).trimEnd()
        val rest = composing.substring(at).trimStart()
        val kept = taps.drop(at + (composing.length - at - rest.length).coerceAtLeast(0))
        ic.beginBatchEdit()
        ic.commitText(head, 1)
        composing.setLength(0)
        composing.append(rest)
        taps.clear()
        taps += kept.takeLast(rest.length)
        repeat(rest.length - taps.size) { taps.add(0, null) }
        compCursor = null
        compCursorEcho = null
        resetPhrase()
        if (rest.isEmpty()) ic.commitText("", 1) else ic.setComposingText(composing, 1)
        ic.endBatchEdit()
    }

    /** Forgets the phrase being built from pieces ([phraseLetters]). */
    private fun resetPhrase() {
        phraseLetters.setLength(0)
        phraseText.setLength(0)
        phraseRest = null
    }

    /** Whether Mixed mode may learn here: not incognito, not a field that may leave no trace, not before the first unlock. */
    private val mixedLearns get() = !incognito && !sensitive && !guarded && !locked

    /**
     * Records one more use of the learned phrase [text] for the letters of [raw] (a learned phrase
     * the person committed again), where Mixed mode may learn.
     */
    private fun learnPhrase(raw: String, text: String, weight: Double, written: String = text) {
        if (!mixedLearns) return
        val store = MixedLearning.get(this)
        val now = System.currentTimeMillis()
        val counts = correct(raw, text, weight)
        contextUndo = null
        val before = store.current
        store.update { it.used(raw, text, now, counts) }
        val key = setOf(Learned.letters(raw) to text)
        corrections.committed(Corrections.Commit(raw, text, written) { it.restored(key, before) })
    }

    /** What the last commit taught, while deleting it may still say it was wrong. */
    private val corrections = Corrections()
    /** 最近一次混合提交的学习事件，不持有上屏原文。 */
    private var contextUndo: ContextCommit? = null

    /** 同一次改选必须撤销即时学习和后台训练样本。 */
    private fun undoContextChoice() {
        contextUndo?.let { sense.undo(applicationContext, it) }
        contextUndo = null
    }

    /**
     * Takes back what a wrong choice taught when [text] for [raw] corrects it ([Corrections]).
     * Returns: how much this choice counts: [weight], or more for a correction.
     */
    private fun correct(raw: String, text: String, weight: Double): Double {
        val wrong = corrections.corrected(raw, text) ?: return weight
        undoContextChoice()
        MixedLearning.get(this).update { wrong.revert(it).mistaken(raw, wrong.text) }
        // 还原前词。新词仍须通过输入框相邻性检查才学习。
        lastCommitted.set(wrong.pair?.first.orEmpty())
        wrong.pair?.let { nextWords.unlearn(it.first, it.second) }
        return Choice.CORRECTED
    }

    /**
     * Learns the entry [text] the keyboard added to the engines' list for [raw]: the kana of the
     * letters ([Candidates.MIXED_KANA]) or the letters as typed ([Candidates.MIXED_TYPED]) where
     * they look like a word.
     */
    private fun learnAdded(raw: String, text: String, at: Int, weight: Double, written: String = text) {
        val learns = when (at) {
            Candidates.MIXED_KANA -> raw.firstOrNull() != QuickInput.PREFIX
            Candidates.MIXED_TYPED -> Learned.wordLike(text)
            else -> false
        }
        if (learns) learnPhrase(raw, text, weight, written)
    }

    /**
     * Commits the first Mixed candidate shown (space, Enter or punctuation): a learned phrase the
     * engine did not list is committed as it is, anything else through the engine's best.
     */
    private fun commitFirstMixed(then: String = "", space: Boolean = false) {
        val raw = composing.toString()
        val first = candidates.firstOrNull()
        val at = mixedIndexes.firstOrNull()
        // What the bar highlights is what is committed, in whatever order it shows the list.
        val shown = first != null && at != null && mixedSnapshot?.input == raw
        val after = { text: String -> then + if (space && then.isEmpty() && endsLatin(text)) " " else "" }
        when {
            shown && at == Candidates.MIXED_LEARNED -> {
                commitMixedLiteral(first + after(first)) { learnPhrase(raw, first, Choice.taken(1.0), first + after(first)) }
            }
            shown && at < 0 -> {
                commitMixedLiteral(first + after(first)) { learnAdded(raw, first, at, Choice.taken(1.0), first + after(first)) }
            }
            shown -> commitMixed(at, first, then, space)
            else -> commitMixed(null, null, then, space)
        }
    }

    /** Whether [text] ends in a Latin letter or digit, after which space keeps a space (an English word). */
    private fun endsLatin(text: String) = text.lastOrNull()?.let { it.code < 128 && it.isLetterOrDigit() } == true

    /**
     * Commits [text] directly in place of the current Mixed composition; its language counts as
     * written, where Mixed mode may learn.
     * Inputs: [learn] what choosing it teaches, run only once the field took [text].
     * Notes: when the editor refuses the text (review3 B4), nothing is learned or taken back
     * later and the composition stays as typed.
     */
    private fun commitMixedLiteral(text: String, learn: () -> Unit = {}) {
        resetPhrase()
        if (!FieldEdits.whole(currentInputConnection, text)) return refresh(0)
        learn()
        if (mixedLearns) MixedLearning.get(this).update { it.copy(languages = it.languages.committed(text)) }
        showKeyboard()
        mixedLatest = ++generation
        composing.clear()
        taps.clear()
        mixedSnapshot = null
        mixedIndexes = emptyList()
        mixedFocus = null
        mixedSpan = null
        mixedFocusHira = ""
        currentFormsTarget = null
        focusedFormsTarget = null
        previousWord = null
        mixedUndo = null
        mixedLearned = null
        mixedNext = null
        afterCommit(text)
        refresh(0)
    }

    /** Clears librime and commits [text] directly in Chinese mode after a `→ 日` switch. */
    private fun applyChineseScriptSwitch(text: String) {
        showKeyboard()
        quick = null
        engine.post {
            clearRime()
            main.post {
                currentInputConnection?.commitText(text, 1)
                chinesePreedit = ""
                chineseInput = ""
                chineseCandidates = emptyList()
                rimeIndexes = emptyList()
                refresh(0)
            }
        }
    }

    /** Commits [text] directly in place of the current Japanese composition after a `→ 中` switch. */
    private fun commitJapaneseLiteral(text: String) {
        showKeyboard()
        currentInputConnection?.commitText(text, 1)
        composing.clear()
        taps.clear()
        clearJapanese()
        refresh(0)
    }

    /** Maps the first of id.def's POS fields to its name in the interface language, or null. */
    private fun posLabel(pos: String): Int? = when (pos.substringBefore(',')) {
        "名詞" -> R.string.pos_noun
        "動詞" -> R.string.pos_verb
        "形容詞" -> R.string.pos_adjective
        "副詞" -> R.string.pos_adverb
        "助詞" -> R.string.pos_particle
        "助動詞" -> R.string.pos_auxiliary
        "連体詞" -> R.string.pos_adnominal
        "接続詞" -> R.string.pos_conjunction
        "感動詞" -> R.string.pos_interjection
        "接頭詞" -> R.string.pos_prefix
        "記号" -> R.string.pos_symbol
        else -> null
    }

    /** Queries Mozc for the dictionary entry and part of speech of [surface]/[reading] (engine thread). */
    private fun describeWord(surface: String, reading: String): Inflection.DescribedWord? =
        mozc?.describe(surface, reading)?.let { Inflection.DescribedWord(it.entry, it.reading, it.pos) }

    /** Extracts a conjugable or keigo [Inflection.Target] from Japanese segments on the engine thread. */
    private fun japaneseTargetOnEngine(segments: List<Mozc.Segment>): Inflection.Target? {
        if (segments.isEmpty()) return null
        val pairs = segments.map { seg -> (seg.candidates.firstOrNull()?.value ?: seg.reading) to seg.reading }
        return Inflection.extractTarget(pairs, ::describeWord)
    }

    /**
     * Resolves `(surface, reading)` pairs for Mixed [pieces], filling missing Japanese readings via
     * Mozc near the tail so whole-sentence conjugation and per-piece details work for romaji/kana.
     */
    private fun mixedPiecePairsOnEngine(pieces: List<Piece>, raw: String, incog: Boolean): List<Pair<String, String>> =
        pieces.mapIndexed { i, p ->
            val r = when {
                hasHiragana(p.reading) -> p.reading
                p.text.isNotEmpty() && p.text.all { it in '\u3040'..'\u309F' || it == 'ー' } -> p.text
                p.typed == Lang.JAPANESE || i >= pieces.size - 3 -> {
                    val slice = raw.substring(p.begin.coerceAtMost(raw.length), p.end.coerceAtMost(raw.length))
                    if (slice.isNotEmpty() && slice.all { it.isLetter() && it.code < LATIN_END }) {
                        mozc?.sessionConvert(slice, incog)?.joinToString("") { it.reading }.orEmpty()
                    } else {
                        p.reading
                    }
                }
                else -> p.reading
            }
            p.text to r
        }

    /** Extracts a conjugable or keigo [Inflection.Target] from the best Mixed candidate on the engine thread. */
    private fun mixedTargetOnEngine(snapshot: Snapshot?, raw: String, incog: Boolean): Inflection.Target? {
        val best = snapshot?.candidates?.firstOrNull() ?: return null
        val pieces = best.pieces
        if (pieces.isEmpty()) return null
        val last = pieces.last()
        val prev = pieces.getOrNull(pieces.size - 2)
        val hasJapaneseTail = best.target == Lang.JAPANESE ||
            last.typed == Lang.JAPANESE ||
            hasKana(last.text) ||
            (prev != null && last.text.all { !it.isLetterOrDigit() } && (prev.typed == Lang.JAPANESE || hasKana(prev.text)))
        if (!hasJapaneseTail) return null
        return Inflection.extractTarget(mixedPiecePairsOnEngine(pieces, raw, incog), ::describeWord)
    }

    /** Shows [FormsPanel] for [target], returning to keyboard or [SegmentPanel] on back/lock. */
    private fun openForms(
        target: Inflection.Target,
        returnToSegments: Boolean,
        onPick: (text: String, reading: String) -> Unit,
    ) {
        clearDetails()
        val height = keyboard.keysHeight
        val panel = formsPanel ?: ComposeView(this).also { view ->
            formsPanel = view
            view.setContent {
                FormsPanel(
                    view = formsView,
                    onPick = { chosenText, chosenReading ->
                        formsPickAction?.invoke(chosenText, chosenReading)
                    },
                    onBack = {
                        if (formsReturnToSegments) {
                            showSegments(if (mode == Mode.MIXED) mixedFocus else segmentFocus)
                        } else {
                            showKeyboard()
                        }
                    },
                )
            }
        }
        formsReturnToSegments = returnToSegments
        formsPickAction = onPick
        formsView.value = FormsView(target)
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /** Opens [FormsPanel] from [SegmentPanel]'s bottom button for the focused segment or whole sentence. */
    private fun openSegmentForms() {
        if (mode == Mode.MIXED) {
            val focus = mixedFocus
            if (focus == null) {
                val target = currentFormsTarget ?: return
                openForms(target, returnToSegments = true) { chosenText, _ -> commitMixedLiteral(chosenText) }
                return
            }
            val piece = mixedPieces().getOrNull(focus) ?: return
            val target = focusedFormsTarget ?: return
            openForms(target, returnToSegments = true) { chosenText, chosenReading ->
                lockMixedPieceFromForms(piece, chosenText, chosenReading)
            }
            return
        }
        val focus = segmentFocus
        if (focus == null) {
            val target = currentFormsTarget ?: return
            openForms(target, returnToSegments = true) { chosenText, _ -> commitJapaneseLiteral(chosenText) }
            return
        }
        val target = focusedFormsTarget ?: return
        openForms(target, returnToSegments = true) { chosenText, _ ->
            lockJapaneseSegmentFromForms(focus, chosenText)
        }
    }

    /** Puts [SegmentPanel] back into [panelHost] when returning from [FormsPanel] to advance segments. */
    private fun restoreSegmentHost() {
        val panel = segmentPanel ?: return showKeyboard()
        if (panelHost.getChildAt(0) !== panel) {
            panelHost.removeAllViews()
            panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyboard.keysHeight))
            updateQuickStrip()
        }
    }

    /** Locks Mixed [piece] to [chosenText]/[chosenReading] via `kLockText` and advances focus or closes. */
    private fun lockMixedPieceFromForms(piece: Piece, chosenText: String, chosenReading: String) {
        val reading = chosenReading.ifEmpty {
            piece.reading.takeIf(::hasHiragana) ?: mixedFocusHira
        }
        mixedFocus = null
        askMixed({ raw, touches, options ->
            mixed.lockText(raw, touches, options, piece.begin, piece.end, chosenText, reading, Lang.JAPANESE)
        }) { snapshot, raw ->
            val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
            if (next >= 0) {
                restoreSegmentHost()
                mixedFocus = next
            } else {
                showKeyboard()
            }
            raw
        }
    }

    /** Pins Japanese segment [focus] to [chosenText] via `Candidates.pick` and reconverts or closes. */
    private fun lockJapaneseSegmentFromForms(focus: Int, chosenText: String) {
        val spans = Candidates.pick(japaneseSegments, focus, chosenText) ?: return showKeyboard()
        if (focus == japaneseSegments.lastIndex) showKeyboard() else restoreSegmentHost()
        reconvert(spans, focus + 1)
    }

    /**
     * Forgets what librime learned about Chinese candidate [index] (Forget in its details); other
     * modes learn nothing to forget. A short notice confirms it.
     */
    private fun forget(index: Int) {
        if (!usesRime || direct) return
        val rimeIndex = rimeIndexes.getOrElse(index) { index }
        if (rimeIndex < 0) return
        val word = candidates.getOrNull(index)
        rimeAsked++
        engine.post {
            val removed = rimeReady && Rime.deleteCandidate(rimeIndex)
            if (removed && word != null) main.post { forgetEverywhere(word, null) }
            val state = rimeState(true)
            main.post {
                applyChinese(state, 0)
            }
        }
    }

    /**
     * Forgets the phrase [text] Mixed mode learned for the letters of [raw] (Forget in its details)
     * and shows the composition's candidates without it.
     */
    private fun forgetPhrase(raw: String, text: String) {
        clearDetails()
        mixedClues = null
        forgetEverywhere(text, Learned.letters(raw) to text)
        if (composing.toString() == raw && mode == Mode.MIXED && !direct) showMixed(mixedSnapshot, raw, 0, currentFormsTarget)
    }

    /**
     * Forgets [word] in the context profile, the personal samples and, with [reading], Mixed mode's
     * learned readings ([LearningData.forgetWord]); a notice says whether every store wrote it
     * (main thread). On failure the person can Forget again: the retry is idempotent.
     */
    private fun forgetEverywhere(word: String, reading: Pair<String, String>?) {
        LearningData.forgetWord(this, word, reading) { saved ->
            showNotice(getString(if (saved) R.string.bar_forgotten else R.string.bar_forget_failed))
        }
    }

    /** Shows [text] in the candidate bar for a moment. */
    private fun showNotice(text: String) {
        notice = text
        refresh(0)
        main.postDelayed({
            notice = null
            refresh(0)
        }, NOTICE_MS)
    }

    /**
     * Decides whether the letters put the syllable separator in Shift's place (B1, device
     * feedback 2026-11-13): Chinese or Mixed mode composing pinyin, with `keys.shift_separator` on
     * and Caps Lock off (so Caps Lock stays visible and toggleable while composing capitals).
     * Notes: main thread; the layout is rebuilt on each refresh, and Chinese mode, whose
     * composition is librime's answer, refreshes when that answer changes this (A10).
     */
    private fun separatorOnShift(s: Settings): Boolean = s.shiftSeparator && !direct && shift != Shift.LOCKED && when (mode) {
        Mode.CHINESE -> chinesePreedit.isNotEmpty()
        Mode.MIXED -> composing.isNotEmpty()
        else -> false
    }

    /**
     * Runs a toolbar tool, from the bar or from the More panel's grid (PLAN §10.10).
     * Notes: Settings, Dictionaries and Themes open the settings app (at that page).
     */
    private fun onTool(tool: Tool) {
        // Tapping the tool whose panel is open closes it.
        if (::panelHost.isInitialized && panelHost.getChildAt(0)?.tag == tool) return showKeyboard()
        when (tool) {
            Tool.SETTINGS -> openSettings(null)
            Tool.DICTIONARIES -> openSettings(com.yuanzhe.kotomo.settings.MainActivity.PAGE_DICTIONARIES)
            Tool.THEMES -> openSettings(com.yuanzhe.kotomo.settings.MainActivity.PAGE_THEMES)
            Tool.MORE -> toggleQuickPanel()
            Tool.CLIPBOARD -> showClipboard()
            Tool.AI -> startAi()
            Tool.TRANSLATE -> showTranslate()
            Tool.EDIT -> showEditPanel()
            Tool.EMOJI -> showEmoji()
            Tool.HANDWRITING -> showHandwriting()
            Tool.VOICE -> showVoice(listen = true)
            Tool.FLOATING -> store.set { it.copy(floating = !it.floating) }
            // The field's own undo history (PLAN §10.8); the composition is finished first.
            Tool.UNDO, Tool.REDO -> {
                commitComposition()
                currentInputConnection?.let { TextEditing.action(it, if (tool == Tool.UNDO) android.R.id.undo else android.R.id.redo) }
            }
            // Mixed mode types all three languages: the globe switches to another keyboard, as elsewhere.
            Tool.LANGUAGE -> chooseKeyboard()
        }
    }

    /** Opens the phone's list of keyboards, to switch to another one; what was typed is finished first. */
    private fun chooseKeyboard() {
        commitComposition()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).showInputMethodPicker()
    }

    /** Opens the settings app, at [page] (a [MainActivity] page name) or at its home. */
    private fun openSettings(page: String?) {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            // A settings app already open elsewhere starts over at the page.
            if (page != null) putExtra(com.yuanzhe.kotomo.settings.MainActivity.EXTRA_PAGE, page).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        })
    }

    /**
     * Shows the edit panel (cursor and text-editing keys) in the keyboard's place.
     * Side effects: commits the composition first, so the keys move a cursor in finished text.
     */
    private fun showEditPanel() {
        commitComposition()
        refresh(0)
        val height = keyboard.keysHeight
        val panel = ComposeView(this).apply {
            tag = Tool.EDIT
            setContent {
                EditPanel(
                    onKey = { code, select -> currentInputConnection?.let { TextEditing.key(it, code, select) } },
                    onAction = { id ->
                        if (id == android.R.id.paste) {
                            quickPaste.done()
                            updateQuickStrip()
                        }
                        currentInputConnection?.let { TextEditing.action(it, id) }
                    },
                    onBack = ::showKeyboard,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /**
     * Reads the text writing help and translation work on: the selection, or the whole field when
     * nothing is selected and it is short enough.
     * Returns: the field, the text and its absolute range, or null after showing why not.
     * Side effects: commits the composition.
     * Notes: refuses (with a notice) while AI is off, in sensitive and direct fields and in
     * incognito mode (PLAN §14).
     */
    private fun aiText(allowEmpty: Boolean = false): AiText? {
        // The writing assistant works on the app's field, not the translate card's text.
        finishTranslate(null)
        val info = currentInputEditorInfo
        when {
            locked -> return null.also { showNotice(getString(R.string.locked_notice)) }
            !settings.ai.enabled -> return null.also { showNotice(getString(R.string.ai_off_notice)) }
            info == null || direct || sensitive || incognito -> return null.also { showNotice(getString(R.string.ai_not_here)) }
        }
        commitComposition()
        val ic = currentInputConnection ?: return null
        val extracted = ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = AI_MAX_CHARS + 1 }, 0)
            ?: return null.also { showNotice(getString(R.string.ai_not_here)) }
        val all = extracted.text?.toString().orEmpty()
        val selStart = minOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, all.length)
        val selEnd = maxOf(extracted.selectionStart, extracted.selectionEnd).coerceIn(0, all.length)
        val (from, to) = when {
            selEnd > selStart -> selStart to selEnd
            extracted.startOffset == 0 && all.length <= AI_MAX_CHARS -> 0 to all.length
            // Translating may start from nothing: the card's text is typed there.
            allowEmpty -> selEnd to selEnd
            else -> return null.also { showNotice(getString(R.string.ai_select_shorter)) }
        }
        val text = all.substring(from, to)
        when {
            text.isBlank() && allowEmpty -> return AiText(info, "", extracted.startOffset + selEnd, extracted.startOffset + selEnd)
            text.isBlank() -> return null.also { showNotice(getString(R.string.ai_empty)) }
            text.length > AI_MAX_CHARS -> return null.also { showNotice(getString(R.string.ai_select_shorter)) }
        }
        return AiText(info, text, extracted.startOffset + from, extracted.startOffset + to)
    }

    /**
     * Opens the writing assistant in the keys' place ([showWriting]) for the selected text, or the
     * whole field when nothing is selected.
     * Side effects: commits the composition.
     * Notes: refuses where [aiText] does. The language is guessed from the text (kana: Japanese;
     * Chinese characters: Chinese, which the offline or the online model takes, else refused;
     * else English); the panel lets the person change it.
     */
    private fun startAi() {
        // The ✦ again closes the panel.
        if (writingOpen) return showKeyboard()
        val (info, text, start, end) = aiText() ?: return
        val kana = text.any { it in '\u3040'..'\u30ff' }
        val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        val han = text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        val language = when {
            kana || (mode == Mode.JAPANESE && han > 0 && latin == 0) -> AiLanguage.JAPANESE
            han > 0 && han >= latin / 4 -> if (LocalLlm.bundled(this) || settings.ai.remote.writing) AiLanguage.CHINESE else return showNotice(getString(R.string.ai_chinese))
            else -> AiLanguage.ENGLISH
        }
        showWriting(AiRequest(info.packageName.orEmpty(), info.fieldId, text, start, end, language))
    }

    /** The writing assistant's panel while it is (or was last) in the keys' place. */
    private var writingPanel: ComposeView? = null

    /** Whether the writing assistant's panel is in the keys' place. */
    private val writingOpen get() = writingPanel != null && ::panelHost.isInitialized && panelHost.getChildAt(0) === writingPanel

    /**
     * Opens the writing assistant in the keys' place ([WritingPanel], as Gboard's writing tools):
     * Replace puts the answer in place of [request]'s text (Undo offered) and returns to the keys.
     */
    private fun showWriting(request: AiRequest) {
        val height = keyboard.keysHeight
        val panel = ComposeView(this).apply {
            tag = Tool.AI
            setContent {
                WritingPanel(
                    request = request,
                    onReplace = { result ->
                        showKeyboard()
                        currentInputEditorInfo?.let { replaceAi(it, request, result) }
                    },
                    onCopy = { result ->
                        clipboard.setPrimaryClip(ClipData.newPlainText(null, result))
                        showNotice(getString(R.string.ai_copied))
                    },
                    onClose = ::showKeyboard,
                )
            }
        }
        writingPanel = panel
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /**
     * Shows the translate panel (PLAN §11.1) in the keyboard's place for the selected text or the
     * whole field.
     * Side effects: commits the composition; on Replace puts the translation in place of the
     * original if it is unchanged (Undo then offered), otherwise copies it and says so.
     * Notes: refuses where [aiText] does. ML Kit's translation runs in the keyboard (no foreground
     * rule), off the engine thread; nothing is stored.
     */
    /**
     * Opens the translate card above the keys (Gboard's translate box): it starts from the field's
     * selection, or its whole text, or nothing; the keys then edit that text in the card, and the
     * translation follows it. Replace puts the translation in place of the text it started from.
     */
    private fun showTranslate() {
        if (translating != null) return finishTranslate(null)
        val (info, text, start, end) = aiText(allowEmpty = true) ?: return
        showKeyboard()
        translateRequest = AiRequest(info.packageName.orEmpty(), info.fieldId, text, start, end, AiLanguage.ENGLISH)
        val r = settings.ai.remote
        translateRemote.value = if (r.translate) com.yuanzhe.kotomo.ai.RemoteChat.endpoint(this, r.baseUrl, r.model) else null
        // Where the field's own cursor is: when the person moves it (a tap in the field), the keys
        // go back to the field.
        translateFieldSel = currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)
            ?.let { (it.startOffset + it.selectionStart) to (it.startOffset + it.selectionEnd) }
        translating = TranslateBuffer(translateHost, text) { b -> translateState.value = Triple(b.value, b.cursor, b.composing) }
        translateState.value = Triple(text, text.length, -1 to -1)
        translateHost.visibility = View.VISIBLE
        syncActiveTool()
        refresh(0)
    }

    /** The field's selection when the translate card opened, or null when the field did not say. */
    private var translateFieldSel: Pair<Int, Int>? = null

    /**
     * Puts the translate card's cursor at [at] (a tap on its text); what is being typed there is
     * committed first, and then the cursor stays after it when the tap was inside or after it.
     */
    private fun moveTranslateCursor(at: Int) {
        val buffer = translating ?: return
        val (start, _) = buffer.composing
        if (composing.isNotEmpty() || chinesePreedit.isNotEmpty()) {
            commitComposition()
            refresh(0)
            if (start in 0..<at) return
        }
        buffer.connection.setSelection(at, at)
    }

    /** Empties the translate card's text (its ✕), with what was being typed there. */
    private fun clearTranslateText() {
        val buffer = translating ?: return
        composing.clear()
        taps.clear()
        clearChinese()
        clearJapanese()
        buffer.clear()
        refresh(0)
    }

    /**
     * Closes the translate card and gives the keys back to the field; with [result], puts it in
     * place of the text the card started from (or copies it when the field changed meanwhile).
     */
    private fun finishTranslate(result: String?) {
        if (translating == null) return
        // What is still being typed in the card stays in the card.
        composing.clear()
        taps.clear()
        clearChinese()
        clearJapanese()
        translating = null
        translateState.value = null
        translateRemote.value = null
        translateHost.visibility = View.GONE
        syncActiveTool()
        val request = translateRequest
        translateRequest = null
        refresh(0)
        if (result != null && request != null) currentInputEditorInfo?.let { replaceAi(it, request, result) }
    }

    /**
     * Puts the suggestion the person confirmed in the AI screen into the field it came from.
     * Side effects: replaces the original range and offers Undo; when the field is another one or
     * its text changed meanwhile, copies the suggestion to the clipboard instead and says so.
     */
    private fun applyAiResult(info: EditorInfo) {
        val (request, result) = AiHandoff.take() ?: return
        replaceAi(info, request, result)
    }

    /**
     * Replaces [request]'s range in the field with [result] when the field is the same one and the
     * original text is still there; otherwise copies [result] and says so.
     * Side effects: the replacement, Undo offered until the next key.
     */
    private fun replaceAi(info: EditorInfo, request: AiRequest, result: String) {
        val ic = currentInputConnection ?: return
        val same = info.packageName == request.app && info.fieldId == request.fieldId &&
            textAt(request.start, request.end) == request.text
        if (!same) {
            clipboard.setPrimaryClip(ClipData.newPlainText(null, result))
            return showNotice(getString(R.string.ai_changed_copied))
        }
        ic.beginBatchEdit()
        ic.setSelection(request.start, request.end)
        ic.commitText(result, 1)
        ic.endBatchEdit()
        previousWord = null
        aiUndo = AiUndo(request.start, request.start + result.length, request.text, result)
        showNotice(getString(R.string.ai_replaced))
    }

    /** Restores the text an AI replacement took away, if the replacement is still there unchanged. */
    private fun undoAi(undo: AiUndo) {
        aiUndo = null
        val ic = currentInputConnection ?: return
        if (textAt(undo.start, undo.end) == undo.replacement) {
            ic.beginBatchEdit()
            ic.setSelection(undo.start, undo.end)
            ic.commitText(undo.original, 1)
            ic.endBatchEdit()
            showNotice(getString(R.string.ai_undone))
        } else {
            refresh(0)
        }
    }

    /** Reads the field's text between absolute offsets [start] and [end], or null if out of reach. */
    private fun textAt(start: Int, end: Int): String? {
        val extracted = currentInputConnection?.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = end + 1 }, 0) ?: return null
        val text = extracted.text?.toString() ?: return null
        val from = start - extracted.startOffset
        val to = end - extracted.startOffset
        return if (from >= 0 && to <= text.length && from <= to) text.substring(from, to) else null
    }

    /** 硬件键盘也会切换输入连接。先让旧请求失效，无需等待键盘视图显示。 */
    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        super.onStartInput(info, restarting)
        if (restarting) predictions = emptyList() else forgetWordContext()
    }

    /** 输入连接结束时也清除上下文，覆盖没有显示软键盘的情况。 */
    override fun onFinishInput() {
        forgetWordContext()
        super.onFinishInput()
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) watchCovered()
        direct = Fields.direct(info.inputType, settings.urlEnglish)
        sensitive = Fields.sensitive(info.inputType, info.imeOptions)
        guarded = Fields.guarded(info.hintText, info.label)
        field = Fields.of(info.inputType, info.hintText ?: info.label)
        punctuation.reset()
        pc.reset()
        symbolPage = 0
        symbols = false
        // The emoji panel is built per field, since whether it may record recents depends on it.
        emojiPanel = null
        emojiSearch = null
        clipSearch = false
        if (::candidateBar.isInitialized) candidateBar.search = null
        if (!restarting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) inlineAutofill?.newField()
        lastSpaceAt = 0L
        autoSpaced = false
        popupOverlayActive = false
        clearDetails()
        shiftState.reset()
        composing.clear()
        taps.clear()
        clearChinese()
        fieldSerial++
        previousWord = null
        // An app fixed to a mode always starts in it; otherwise each app comes back in the mode
        // last used in it, and code-like fields start in English (only the package name is stored).
        val app = info.packageName?.takeIf { !direct && !sensitive }
        val remembered = app?.let { memory()?.current?.app(it) }
        appSettings.value = remembered ?: AppMemory()
        // Only now is it known whether this field may be read: the last field's state never decides.
        // An app that restarts input in the same field (after each commit, some do) breaks no chain.
        if (!restarting || !mixedLearns) forgetWordContext()
        if (settings.mixed.hotWords && mixedLearns && !direct) HotWords.refreshIfStale(this)
        field = appField(field)
        mode = when {
            remembered?.pinned != null -> settings.usable(remembered.pinned)
            field == Field.CODE -> settings.usable(Mode.ENGLISH)
            else -> settings.usable(remembered?.mode)
        }
        pinnedHere.value = remembered?.pinned
        appScript = remembered?.script
        applyEngineSettings()
        // The mode this field starts in may have its own theme (PLAN §11.4); the interface
        // language may have changed since the keyboard was last open (B8).
        checkLanguage()
        checkLook()
        showKeyboard()
        showKeys(super.onEvaluateInputViewShown())
        updateAutoCaps()
        aiUndo = null
        refresh(0)
        // Clips copied while the keyboard was away; the clip's timestamp makes a seen one a no-op.
        onClip()
        // Back from the AI screen with a confirmed suggestion; after the field's connection settles.
        main.post { applyAiResult(info) }
        // Back from allowing the microphone: voice typing opens again.
        if (VoicePermissionActivity.reopen.getAndSet(false)) main.post { showVoice() }
    }

    /** Loads voice typing's model while the keyboard is open, where voice typing may be used at all. */
    private val preloadVoice = Runnable {
        if (settings.voice.preload && mixedLearns && !direct && isInputViewShown && Voice.permitted(this)) SpeechModel.preload(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level in 10..15) {
            SpeechModel.trim()
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (::keyboard.isInitialized) keyboard.windowActive(true)
        watchCovered()
        // After the keyboard has drawn, so opening it never waits for the model.
        if (settings.voice.preload && mixedLearns && !direct) main.postDelayed(preloadVoice, VOICE_PRELOAD_MS)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        Thread {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            Probe.pssKb = info.totalPss.toLong()
        }.start()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        main.removeCallbacks(preloadVoice)
        if (::keyboard.isInitialized) keyboard.windowActive(false)
        SpeechModel.keyboardClosed()
        // The microphone is never on while the keyboard is away.
        if (voicePanel != null && ::panelHost.isInitialized && panelHost.getChildAt(0) === voicePanel) showKeyboard()
        voicePanel = null
        // Nor is the writing assistant: what it worked on belongs to the field left.
        if (writingOpen) showKeyboard()
        writingPanel = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        if (!locked) Probe.save(this)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopWatchingCovered()
        finishTranslate(null)
        if (writingOpen) showKeyboard()
        // Fixes still out belong to this field.
        voiceSerial++
        voicePieces.clear()
        popupOverlayActive = false
        clearDetails()
        currentInputConnection?.finishComposingText()
        composing.clear()
        taps.clear()
        clearChinese()
        fieldSerial++
        // What was typed here follows nothing in the next field.
        forgetWordContext()
        super.onFinishInputView(finishingInput)
    }

    /** True while a physical key acts through [onKey]. */
    private var fromHardKey = false

    /** Key codes whose key-down Kotomo took from a physical keyboard; their key-ups are taken too. */
    private val hardDown = HashSet<Int>()

    /**
     * Takes keys of a physical keyboard (PLAN §12): letters compose as on screen, number keys pick
     * candidates, Esc drops the composition, Shift+Space switches the mode ([HardKeys]).
     * Notes: main thread; keys Kotomo does not take go to the app unchanged.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val open = composing.isNotEmpty() || chinesePreedit.isNotEmpty()
        val info = currentInputEditorInfo
        if (currentInputConnection == null || info == null) return super.onKeyDown(keyCode, event)
        // Read from the field itself: a field without the bar (a password field) never starts the
        // input view, so [direct] may still describe the previous one.
        val decision = HardKeys.map(keyCode, event.unicodeChar, event.metaState, mode, Fields.direct(info.inputType, settings.urlEnglish), open, candidates.size)
        if (decision == HardKey.Pass) return super.onKeyDown(keyCode, event)
        hardDown += keyCode
        // The candidates need the bar: bring it back if the person hid the keyboard.
        if (!isInputViewShown && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) requestShowSelf(0)
        if (event.repeatCount > 0 && decision !is HardKey.Act) return true
        when (decision) {
            is HardKey.Act -> {
                // A physical key has no touch point for the English engine's key model.
                fromHardKey = true
                try { onKey(decision.action, false, event.downTime) } finally { fromHardKey = false }
            }
            is HardKey.Pick -> pick(decision.index)
            HardKey.Next -> nextCandidate()
            HardKey.Cancel -> cancelComposition()
            HardKey.NextMode -> {
                val modes = settings.modes
                onKey(KeyAction.SetMode(modes[(modes.indexOf(mode) + 1) % modes.size]), false, event.downTime)
            }
            HardKey.Pass -> Unit
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (hardDown.remove(keyCode)) true else super.onKeyUp(keyCode, event)

    /** Drops the open composition, committing nothing (Esc on a physical keyboard). */
    private fun cancelComposition() {
        currentInputConnection?.commitText("", 1)
        composing.clear()
        taps.clear()
        clearChinese()
        fieldSerial++
        refresh(0)
    }

    /**
     * Shows the bar alone above a physical keyboard (unless the person asked for the on-screen
     * keys with it), the whole keyboard otherwise (PLAN §12).
     * Returns: whether the input view shows; with a physical keyboard, in every field that composes.
     */
    override fun onEvaluateInputViewShown(): Boolean {
        val shown = super.onEvaluateInputViewShown()
        showKeys(shown)
        return currentInputEditorInfo?.let { !Fields.direct(it.inputType, settings.urlEnglish) || shown } ?: shown
    }

    /**
     * Shows the on-screen keys, or hides them ([shown] false) while a physical keyboard is in use alone.
     * Side effects: a change redraws the layout, for the keys on screen.
     */
    private fun showKeys(shown: Boolean) {
        if (!::keyboard.isInitialized) return
        val visibility = if (shown) View.VISIBLE else View.GONE
        if (keyboard.visibility == visibility) return
        keyboard.visibility = visibility
        refresh(0)
    }

    /**
     * A tap on the app's text field. With the translate card open this gives the keys back to the
     * field, as moving its cursor does ([onUpdateSelection]): a tap that leaves the cursor where it
     * was (at the end of the text, say) reports no selection change, so without this the keys kept
     * editing the card and the text in the field could not be deleted.
     */
    @Suppress("DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        if (translating != null) finishTranslate(null)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (translating != null) {
            // The keys are the card's: the field's reports say nothing about what is typed there,
            // unless the person moved the field's cursor from where it was when the card opened
            // (a tap in the field), which takes the keys back to the field. Late reports of what
            // was typed before the card opened do not start from there.
            val held = translateFieldSel
            val moved = held != null && oldSelStart == held.first && oldSelEnd == held.second &&
                (newSelStart != held.first || newSelEnd != held.second)
            if (!moved) return
            finishTranslate(null)
        }
        if (composing.isEmpty()) compStart = -1
        // The cursor moved inside the letters (a tap on them, or the keyboard put it there): the
        // next letter goes there and the composition stays.
        if (composing.isNotEmpty() && editsInside && newSelStart == newSelEnd && candidatesStart >= 0 &&
            candidatesEnd - candidatesStart == composing.length && newSelStart in candidatesStart..candidatesEnd
        ) {
            compStart = candidatesStart
            val echo = compCursorEcho
            when {
                echo != null && newSelStart == echo -> compCursorEcho = null
                // The field's report of the letters just set, before the cursor the keyboard placed.
                echo != null && newSelStart == candidatesEnd -> Unit
                else -> {
                    compCursorEcho = null
                    setCompCursor(newSelStart - candidatesStart)
                }
            }
            return
        }
        // The cursor left the composition (a tap elsewhere in the field): keep the text as typed.
        if ((composing.isNotEmpty() || chinesePreedit.isNotEmpty()) && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            currentInputConnection?.finishComposingText()
            composing.clear()
            taps.clear()
            resetPhrase()
            clearChinese()
            fieldSerial++
            previousWord = null
            refresh(0)
        }
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        keySound?.close()
        keySound = null
        LearningData.attach(null)
        unregisterReceiver(deployDone)
        if (locked) unregisterReceiver(unlocked)
        clipboard.removePrimaryClipChangedListener(clipListener)
        if (deployBound) unbindService(deployConnection)
        if (sensing.isInitialized()) sense.stop()
        engine.post {
            mixed.detach()
            english?.close()
            mozc?.close()
            if (rimeReady) Rime.shutdown()
        }
        engineThread.quitSafely()
        super.onDestroy()
    }

    /** Whether [action] types a letter, which starts a composition. */
    private fun startsWord(action: KeyAction): Boolean =
        action is KeyAction.Text && action.text.length == 1 && action.text[0].let { it in 'a'..'z' || it in 'A'..'Z' }

    private fun onKey(action: KeyAction, longPress: Boolean, downTime: Long) {
        if (mixedAwaiting) {
            // A Mixed commit is on its way from the engine thread: this key acts after it.
            queuedKeys += Triple(action, longPress, downTime)
            return
        }
        val ic = currentInputConnection ?: return
        aiUndo = null
        predictions = emptyList()
        // A held backspace: a vibration for every letter it deletes (words and lines below, where
        // their deletions are done).
        if (longPress && action == KeyAction.Backspace && deletableBefore(ic)) keyboard.deleteBuzz(DeleteStage.LETTER, 1)
        // Any key closes a candidate's details (C4); a new list closes them too (CandidateBar.show).
        clearDetails()
        // With `keys.backspace_restores_commit` on, Backspace right after a Mixed commit takes it
        // back (PLAN §5.6); off (the default, B9) it deletes as usual. Any other key ends that.
        val undo = mixedUndo
        mixedUndo = null
        if (undo != null && settings.backspaceRestores && action == KeyAction.Backspace && composing.isEmpty() && mode == Mode.MIXED && !direct &&
            ic.getTextBeforeCursor(undo.length, 0)?.toString() == undo
        ) {
            return undoMixed(undo)
        }
        if (composing.isEmpty()) when {
            action == KeyAction.Backspace -> corrections.backspace { n -> ic.getTextBeforeCursor(n, 0)?.toString() }
            action != KeyAction.Shift -> if (!startsWord(action)) corrections.forget() else corrections.otherKey()
        }
        if (action != KeyAction.Shift) shiftState.cancelDoubleTap()
        emojiSearch?.let { if (searchKey(action, it)) return }
        if (onChosenKey(action, longPress, downTime)) return
        if (suppressesQuickPaste(action)) suppressQuickPasteInField(onlyWhenShown = true)
        if (mode == Mode.PC && pc.onKey(action, ic, downTime)) {
            refresh(downTime)
            return
        }
        if (action != KeyAction.Space) lastSpaceAt = 0L
        if (action == KeyAction.Enter || action is KeyAction.MoveCursor || action is KeyAction.MoveLine || action is KeyAction.SetMode) punctuation.reset()
        val spaced = autoSpaced
        autoSpaced = false
        if (action is KeyAction.SetMode) {
            // The PC layout sends keys, not a composition: what was typed is committed first.
            if (action.mode == Mode.PC) commitComposition()
            pc.reset()
            switchMode(action.mode, downTime)
            val app = currentInputEditorInfo?.packageName
            memory()?.update { m ->
                val last = m.copy(lastMode = mode)
                if (app != null && remembers) last.withApp(app) { it.copy(mode = mode) } else last
            }
            return
        }
        if (usesRime && !direct && action == KeyAction.Space && CompositionKeys.CHINESE.space == SpaceKey.NEXT &&
            (chinesePreedit.isNotEmpty() || rimeAsked != rimeAnswered)
        ) {
            // `chinese.space` = next: space chooses a candidate instead of committing the first.
            return nextCandidate()
        }
        chineseLimit = Candidates.CHINESE_LIMIT
        if (usesRime && !direct && onChineseKey(action, longPress, downTime)) {
            refresh(0)
            return
        }
        // What a run of backspaces deleted is kept until another key acts (UndoDelete).
        captureDeletion(ic, action)
        when (action) {
            is KeyAction.Text -> {
                val letter = action.text.length == 1 && action.text[0].let { it in 'a'..'z' || it in 'A'..'Z' }
                val mixedOpen = mode == Mode.MIXED && !direct && composing.isNotEmpty()
                if (mixedOpen && !longPress && (action.text == "'" || letter) && composing.length >= Core.MAX_COMPOSITION) {
                    // The coordinator converts no longer composition; the key is dropped.
                } else if (mixedOpen && settings.quickInput && composing[0] == QuickInput.PREFIX &&
                    action.text.length == 1 && action.text[0] in QUICK_KEYS
                ) {
                    // Quick input in Mixed mode (`v` then a date, time, number or sum): digits and
                    // operators join the composition instead of committing it.
                    insertComposing(ic, action.text, null)
                } else if (mixedOpen && action.text == "'" && !longPress) {
                    // An apostrophe marks a boundary inside a Mixed composition (xi'an), as a space does.
                    insertComposing(ic, "'", null)
                } else if (mixedOpen && !(letter && !longPress)) {
                    // Punctuation, digits and long-press symbols commit the best candidate first.
                    shiftState.consumeOnce()
                    commitFirstMixed(then = action.text)
                    return
                } else if (letter && !direct && !longPress) {
                    insertComposing(ic, action.text, if (fromHardKey) null else keyboard.lastTap?.let { (dx, dy) -> English.touchPoint(action.text[0], dx, dy) })
                } else if (spaced && composing.isEmpty() && settings.gestures.smartSpace && Fields.attaches(action.text) &&
                    ic.getTextBeforeCursor(1, 0)?.toString() == " "
                ) {
                    // Smart space: "word ." becomes "word. ", ready for the next word.
                    ic.deleteSurroundingText(1, 0)
                    ic.commitText(action.text + " ", 1)
                    autoSpaced = true
                    previousWord = null
                } else {
                    commitComposition()
                    typePunctuation(ic, action.text)
                    previousWord = null
                }
                shiftState.consumeOnce()
            }
            KeyAction.Space -> if (composing.isNotEmpty() && mode == Mode.MIXED && !direct) {
                // Mixed mode (ADR-010, `mixed.space`): space marks a boundary and commits nothing,
                // unless the person chose that it commits the first candidate.
                when (settings.mixed.keys.space) {
                    SpaceKey.COMMIT_FIRST -> return commitFirstMixed(space = true)
                    SpaceKey.NEXT -> return nextCandidate()
                    SpaceKey.SEPARATE -> Unit
                }
                val at = compCursorAt()
                if (composing.getOrNull(at - 1) == ' ' && at == composing.length) {
                    // A second space at the end is not swallowed: it commits the first candidate.
                    return commitFirstMixed(space = true)
                }
                if (composing.getOrNull(at - 1) != ' ' && composing.getOrNull(at) != ' ' && composing.length < Core.MAX_COMPOSITION) {
                    insertComposing(ic, " ", null)
                }
            } else if (composing.isNotEmpty() && mode == Mode.JAPANESE && CompositionKeys.JAPANESE.space == SpaceKey.NEXT) {
                // Japanese mode (`japanese.space`): space converts, and again moves to the next candidate.
                return nextCandidate()
            } else if (composing.isNotEmpty()) {
                pick(0, explicit = false)
                return
            } else {
                typeSpace(downTime)
                previousWord = null
            }
            KeyAction.Backspace -> if (composing.isNotEmpty() && compCursorAt() < composing.length) {
                // Inside the letters: the letter before the cursor goes; at their start nothing does.
                val at = compCursorAt()
                if (at > 0) {
                    composing.deleteCharAt(at - 1)
                    if (at - 1 < taps.size) taps.removeAt(at - 1)
                    setCompCursor(at - 1)
                    if (composing.isEmpty()) ic.commitText("", 1) else showComposing(ic)
                }
            } else if (composing.isNotEmpty()) {
                composing.setLength(composing.length - 1)
                if (taps.isNotEmpty()) taps.removeAt(taps.size - 1)
                if (composing.isEmpty()) resetPhrase()
                if (composing.isEmpty()) ic.commitText("", 1) else ic.setComposingText(composing, 1)
            } else {
                if (!punctuation.backspace(ic)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                previousWord = null
            }
            KeyAction.Enter -> {
                previousWord = null
                if (composing.isNotEmpty() && editsInside && compCursorAt() in 1 until composing.length) {
                    // The cursor inside the letters (abc|nihao): Enter puts the letters before it in
                    // the field as typed, and the ones after it stay to be converted.
                    splitAtCursor(ic)
                } else if (composing.isNotEmpty() && mode == Mode.JAPANESE && japaneseReading.isNotEmpty() && CompositionKeys.JAPANESE.enter == EnterKey.FIRST) {
                    // `japanese.enter` = first: Enter commits the first candidate.
                    pick(0, explicit = false)
                    return
                } else if (composing.isNotEmpty() && mode == Mode.JAPANESE && japaneseReading.isNotEmpty()) {
                    // Enter keeps the kana as typed, as Japanese keyboards do; after segments were
                    // chosen it commits the conversion as shown.
                    ic.commitText(if (japaneseSegments.any { it.pinned }) japaneseCandidates.firstOrNull()?.text ?: japaneseReading else japaneseReading, 1)
                    composing.clear()
                    taps.clear()
                    clearJapanese()
                } else if (composing.isNotEmpty() && mode == Mode.MIXED && !direct && settings.mixed.keys.enter == EnterKey.FIRST) {
                    // Enter commits the best candidate (ADR-010); the letters as typed stay a candidate.
                    commitFirstMixed()
                    return
                } else if (composing.isNotEmpty()) {
                    commitComposition()
                } else {
                    editorEnter()
                }
            }
            KeyAction.Shift -> shiftState.tap(downTime)
            is KeyAction.Symbols -> {
                symbols = true
                symbolPage = action.page
            }
            KeyAction.Letters -> symbols = false
            KeyAction.Emoji -> {
                commitComposition()
                previousWord = null
                showEmoji()
            }
            is KeyAction.SetMode -> Unit
            is KeyAction.SetLanguages -> store.set {
                it.copy(mixed = it.mixed.copy(languages = action.only?.let(::setOf) ?: com.yuanzhe.kotomo.settings.PrimaryLanguage.entries.toSet()))
            }
            is KeyAction.SetOneHanded -> setOneHanded { it.copy(side = action.side) }
            is KeyAction.SetOneHandedWidth -> setOneHanded { it.copy(widthPercent = action.percent) }
            is KeyAction.MoveCursor -> if (composing.isNotEmpty() && editsInside) {
                // The space bar slides the cursor through the letters, to fix one (Gboard); a tick per letter.
                val before = compCursorAt()
                setCompCursor((before + action.steps).coerceIn(0, composing.length))
                if (compCursorAt() != before) keyboard.cursorTick()
                showComposing(ic)
                updateLoupe(ic)
            } else if (composing.isNotEmpty() || chinesePreedit.isNotEmpty()) {
                // Letters being typed that the cursor cannot move through here (kana, librime's
                // pinyin): sliding never commits them, the candidates stay to choose from.
            } else {
                // A tick and a click for every character the cursor passes (none at the text's ends).
                val moves = if (action.steps < 0) !ic.getTextBeforeCursor(1, 0).isNullOrEmpty() else !ic.getTextAfterCursor(1, 0).isNullOrEmpty()
                if (moves) keyboard.cursorTick()
                val code = if (action.steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                repeat(kotlin.math.abs(action.steps)) { if (selectingText) sendShifted(ic, code) else sendDownUpKeyEvents(code) }
                updateLoupe(ic)
            }
            is KeyAction.MoveLine -> if (composing.isNotEmpty() && editsInside) {
                // Up and down on the trackpad while typing: to the letters' start or end, never a
                // commit (the finger drifting while it moves sideways must not end the composition).
                val before = compCursorAt()
                setCompCursor(if (action.lines < 0) 0 else composing.length)
                if (compCursorAt() != before) keyboard.cursorTick()
                showComposing(ic)
                updateLoupe(ic)
            } else if (composing.isNotEmpty() || chinesePreedit.isNotEmpty()) {
                // Kept as typed, as above.
            } else {
                keyboard.tick()
                val code = if (action.lines < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                repeat(kotlin.math.abs(action.lines)) { if (selectingText) sendShifted(ic, code) else sendDownUpKeyEvents(code) }
                updateLoupe(ic)
            }
            is KeyAction.SelectText -> {
                // A second finger on the trackpad: the moves that follow stretch a selection from
                // where the cursor is; while letters are being typed nothing is selected or committed.
                selectingText = action.on && composing.isEmpty() && chinesePreedit.isEmpty()
            }
            KeyAction.UndoDelete -> {
                // A slide right from backspace: what the last run of deletions took comes back.
                val back = deleted.toString()
                deleted.clear()
                if (back.isNotEmpty()) {
                    commitComposition()
                    ic.commitText(back, 1)
                    keyboard.tick()
                }
            }
            is KeyAction.Run -> run(ic, action.what, action.text)
            is KeyAction.DeleteWords -> if (composing.isNotEmpty() || chinesePreedit.isNotEmpty()) {
                // A slide left from backspace while typing: the letters' last words go, nothing
                // is committed (one word: back to the last boundary typed, or all of it).
                if (chinesePreedit.isNotEmpty()) clearChinese()
                repeat(action.count) {
                    while (composing.isNotEmpty() && (composing.last() == ' ' || composing.last() == '\'')) composing.setLength(composing.length - 1)
                    val cut = composing.indexOfLast { it == ' ' || it == '\'' } + 1
                    composing.setLength(cut)
                }
                while (taps.size > composing.length) taps.removeAt(taps.size - 1)
                setCompCursor(composing.length)
                if (composing.isEmpty()) {
                    resetPhrase()
                    ic.commitText("", 1)
                } else {
                    ic.setComposingText(composing, 1)
                }
                keyboard.deleteBuzz(DeleteStage.WORD, 1)
            } else {
                commitComposition()
                val deleted = deleteWordsBefore(action.count)
                if (deleted > 0) keyboard.deleteBuzz(DeleteStage.WORD, deleted)
                previousWord = null
            }
            KeyAction.DeleteLine -> if (composing.isNotEmpty() || chinesePreedit.isNotEmpty()) {
                // Never commits what is being typed: it goes as a whole.
                if (chinesePreedit.isNotEmpty()) clearChinese()
                composing.clear()
                taps.clear()
                setCompCursor(0)
                resetPhrase()
                ic.commitText("", 1)
                keyboard.deleteBuzz(DeleteStage.LINE, 1)
            } else {
                commitComposition()
                if (deleteLineBefore()) keyboard.deleteBuzz(DeleteStage.LINE, 1)
                previousWord = null
            }
            // Only the PC layout has these keys, and it handles them before this point.
            is KeyAction.Pc -> Unit
        }
        // Not after Shift itself: that would undo the Shift the person just set.
        if (composing.isEmpty() && action != KeyAction.Shift) updateAutoCaps()
        refresh(downTime)
    }

    /**
     * Shows the PC layout (PLAN §10.11): the phone pages, or on a [wide] screen the whole PC
     * keyboard.
     */
    private fun applyPcLayout(wide: Boolean) {
        val s = settings
        keyboard.split = false
        if (wide) keyboard.maxWidth = 0f
        keyboard.layout = if (wide) PcLayout.full(PcHost.WINDOWS) else PcLayout.phone(pc.page, PcHost.WINDOWS, keyboard.split)
        keyboard.modifierState = pc.modifiers::state
    }

    /**
     * Commits a key's text outside a composition through smart punctuation (PLAN §10.8).
     * Notes: both switches are off in code, URL, e-mail and direct-input fields, where an ASCII
     * quote or a lone bracket is meant literally.
     */
    private fun typePunctuation(ic: InputConnection, text: String) {
        val literal = direct || field == Field.CODE || field == Field.URL || field == Field.EMAIL
        punctuation.commit(ic, text, quotes = settings.smartQuotes && !literal, pair = settings.autoPair && !literal)
    }

    /**
     * Sends a Chinese-mode key to librime on the engine thread.
     * Returns: true when the key went to librime (the result arrives later), false for keys the
     * normal path handles (shift, page switches, Emoji).
     */
    private fun onChineseKey(action: KeyAction, longPress: Boolean, downTime: Long): Boolean {
        val ic = currentInputConnection ?: return false
        if (quickKey(action, longPress, ic)) return true
        when (action) {
            is KeyAction.Text -> {
                val c = action.text.singleOrNull()
                if (c == 'u' && !longPress && chinesePreedit.isEmpty()) {
                    // u starts a lookup by strokes (h 一, s 丨, p 丿, n 丶, z 乙), for rare characters (PLAN §10.4):
                    // luna_pinyin's reverse lookup takes the backquote; no syllable starts with u.
                    rimeKey('`'.code, downTime) { ic.commitText(action.text, 1) }
                } else if (c != null && c in 'a'..'z' && !longPress) {
                    rimeKey(c.code, downTime) { ic.commitText(action.text, 1) }
                } else if (c == '\'' && chinesePreedit.isNotEmpty()) {
                    // ' separates syllables, from the apostrophe or from Shift's place (B1).
                    rimeKey(c.code, downTime) { ic.commitText(action.text, 1) }
                } else if (c == ';' && settings.doublePinyin?.semicolon == true && chinesePreedit.isNotEmpty()) {
                    // Microsoft and Sogou double pinyin type ing with ; (b's long press) (PLAN §10.4).
                    rimeKey(c.code, downTime) { ic.commitText(action.text, 1) }
                } else {
                    // Punctuation, digits and capitals commit the top candidate first.
                    rimeKey(SPACE, downTime, onlyIfComposing = true) {}
                    engine.post { main.post { typePunctuation(ic, action.text) } }
                }
                shiftState.consumeOnce()
            }
            KeyAction.Space -> rimeKey(SPACE, downTime) { typeSpace(downTime) }
            KeyAction.Backspace -> rimeKey(BACKSPACE, downTime) { if (!punctuation.backspace(ic)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
            // `chinese.enter`: the letters as typed (librime's Return), or the first candidate
            // (librime's space) while there is a composition.
            KeyAction.Enter -> rimeKey(RETURN, downTime, whileComposing = SPACE.takeIf { CompositionKeys.CHINESE.enter == EnterKey.FIRST }) { editorEnter() }
            else -> return false
        }
        return true
    }

    /**
     * Runs [keycode] through librime on the engine thread and applies the result on the main thread;
     * [fallback] runs when librime did not take the key (or is not ready yet).
     * Inputs: [onlyIfComposing] sends the key only while librime has a composition, and then skips
     * the fallback otherwise; [whileComposing] is sent instead of [keycode] while it has one.
     * Notes: results are applied in key order and never dropped, since they can carry commits;
     * only the candidates of a result that a later key already superseded are not drawn.
     */
    private fun rimeKey(keycode: Int, downTime: Long, onlyIfComposing: Boolean = false, whileComposing: Int? = null, fallback: () -> Unit) {
        // Typed ahead of an answer the text on screen is not settled yet: rimeState keeps the context then.
        val fresh = keycode in 'a'.code..'z'.code && chinesePreedit.isEmpty() && rimeAsked == rimeAnswered
        if (fresh) readAround { textBefore() }
        val here = currentAround()
        // 画面已经跟上时，以画面上的第一个词为准：地区用词和字体也会改变它。
        val shown = if (rimeAsked == rimeAnswered) rimeIndexes.firstOrNull { it >= 0 } else null
        rimeAsked++
        engine.post {
            if (fresh) rimeAround = here
            val started = SystemClock.uptimeMillis()
            // Only keys that commit the top candidate first ask whether anything is composed.
            val composed = (onlyIfComposing || whileComposing != null) && rimeReady && Rime.getComposition().isNotEmpty()
            val skip = onlyIfComposing && !composed
            val key = if (composed && whileComposing != null) whileComposing else keycode
            // 空格上屏候选栏的第一个词。上下文把别的词挪到最前时，它不是 librime 自己的第一个。
            val lead = if (key == SPACE && rimeLead > 0) shown ?: rimeLead else 0
            val handled = rimeReady && !skip && if (lead > 0) Rime.selectCandidate(lead) else Rime.processKey(key, 0)
            val state = rimeState(handled)
            val work = SystemClock.uptimeMillis() - started
            main.post {
                if (downTime != 0L) Probe.engineWork.add(work)
                applyChinese(state, downTime)
                if (!state.handled && !skip) fallback()
            }
        }
    }

    /** librime's state after one call, read on the engine thread; [clues] says which candidates the context supports. */
    private class RimeState(
        val handled: Boolean, val commit: String?, val preedit: String, val input: String, val candidates: List<Rime.Candidate>,
        val clues: ContextClues? = null,
    )

    /**
     * How many of librime's candidates are read: [Candidates.CHINESE_LIMIT] while typing, many
     * more once the page of every candidate opened (a name's rarer character, 禹 for `yu`, may
     * be past the 30th), until the next key.
     */
    @Volatile private var chineseLimit = Candidates.CHINESE_LIMIT

    /** Reads librime's state, with the context's clues for it (engine thread; waits at most [ContextSense.WAIT_MS]). */
    private fun rimeState(handled: Boolean): RimeState {
        rimeLead = 0
        if (!rimeReady) return RimeState(false, null, "", "", emptyList())
        val commit = Rime.getCommit()
        val preedit = Rime.getComposition()
        val found = Rime.getCandidates(chineseLimit)
        if (commit != null) rimeAround = rimeAround?.committed(commit)
        val clues = rimeAround?.let {
            sense.ask(preedit, it, mapOf(ContextGroup(Lang.CHINESE) to found.take(Candidates.CONTEXT_WINDOW).map { c -> c.text }))
        }?.let(sense::take)
        if (clues != null) rimeLead = Candidates.chineseByContext(found.mapIndexed { i, c -> c.text to i }, clues).firstOrNull()?.second ?: 0
        return RimeState(handled, commit, preedit, Rime.getInput(), found, clues)
    }

    /** Drops librime's composition (engine thread). */
    private fun clearRime() {
        rimeLead = 0
        if (rimeReady) Rime.clear()
    }

    /**
     * Applies a librime result to the field and the candidate bar (main thread).
     * Notes: the commit and the composition always apply; the candidates are drawn only for the
     * newest call asked, so a stale list never replaces a newer one.
     */
    private fun applyChinese(state: RimeState, downTime: Long, pick: ContextPick? = null) {
        val newest = ++rimeAnswered == rimeAsked
        val ic = currentInputConnection ?: return
        when {
            state.commit != null -> {
                val accepted = ic.commitText(state.commit, 1)
                if (accepted && state.preedit.isEmpty() && state.commit == pick?.chosen && state.handled) confirmPick(pick)
                if (state.preedit.isNotEmpty()) around = around?.committed(state.commit)
                if (state.preedit.isEmpty() && !(mode == Mode.CHINESE && idioms.complete(state.commit).isNotEmpty())) afterCommit(state.commit)
            }
            state.preedit.isEmpty() && chinesePreedit.isNotEmpty() -> ic.commitText("", 1)
        }
        // After a commit, the rest of an idiom it starts is offered (PLAN §10.8).
        val idiomRest = if (state.commit != null && state.preedit.isEmpty() && mode == Mode.CHINESE) idioms.complete(state.commit) else emptyList()
        if (state.preedit.isNotEmpty()) {
            // API 37: the field learns the conversion candidates and that the composition shows the
            // reading, not a selected conversion (PLAN §8.2); segments that hold a chosen
            // conversion arrive with segment editing (P2).
            if (Build.VERSION.SDK_INT >= API_TEXT_SUGGESTION_SELECTED) {
                val attribute = TextAttribute.Builder()
                    .setTextConversionSuggestions(state.candidates.take(CONVERSION_HINTS).map { it.text })
                    .setTextSuggestionSelected(false)
                    .build()
                ic.setComposingText(state.preedit, 1, attribute)
            } else {
                ic.setComposingText(state.preedit, 1)
            }
        }
        chinesePreedit = state.preedit
        chineseInput = if (state.preedit.isEmpty()) "" else state.input
        updatePreedit()
        rimeCandidates = state.candidates
        val emoji = emojiFor(state.preedit)
        emojiShown = emoji.toSet()
        val entries = Regional.promote(
            Candidates.drawable(Candidates.chinese(state.candidates.map { it.text }, state.input, emoji, Candidates.emojiPosition(settings.mixed.weightEmoji), emojiWhole(state.preedit)), ::canDraw),
            regionalWords,
        ) { it >= 0 }.let { if (state.clues == null) it else Candidates.chineseByContext(it, state.clues) }
        val listed = Candidates.withHot(entries, hotEntries(state.input, Mode.CHINESE))
        chineseCandidates = listed.map { it.first } + idiomRest
        // Completions are not librime's: picking one commits it as it is (index −1).
        rimeIndexes = listed.map { it.second } + idiomRest.map { -1 }
        if (usesRime && newest) {
            candidates = chineseCandidates
            candidateBar.show(candidates, downTime)
            shownCandidates.value = candidates
            answeredSpace()
            // The keys were built before this answer: the separator takes or gives back Shift's
            // place now, not one key later (A10).
            if (separatorShown != null && separatorOnShift(settings) != separatorShown) refresh(0)
        }
    }

    /** Main thread: whether the system font draws each ideograph asked about so far, by code point (A11). */
    private val glyphs = HashMap<Int, Boolean>()
    private val glyphPaint = android.graphics.Paint()

    /**
     * Whether the font the candidate bar and the expanded panel draw with has a glyph for the
     * ideograph [codePoint] (A11), measured once per code point and cached for the service's life.
     * Notes: main thread; the common characters are measured on their first appearance, so later
     * keys only look them up.
     */
    private fun canDraw(codePoint: Int): Boolean = glyphs.getOrPut(codePoint) { glyphPaint.hasGlyph(String(Character.toChars(codePoint))) }

    /** Main thread: the quick-input query after `v` in Chinese mode (PLAN §10.4), or null when not in one. */
    private var quick: StringBuilder? = null

    /**
     * Handles a key of the quick input (PLAN §10.4, §10.8): `v` at the start of a Chinese
     * composition opens it; letters, digits and `+ - * / ^ ( ) .` extend the query (digits and
     * operators also from a long press or a symbol page: the page keys keep it), Space types the
     * first candidate, Enter the query as typed, backspace deletes (past the `v` it closes).
     * Returns: whether the key was the quick input's; another key first commits the query as typed.
     * Notes: the candidates come from [QuickInput] with the local time and the person's own
     * replacements; nothing reaches librime, nothing is learned.
     */
    private fun quickKey(action: KeyAction, longPress: Boolean, ic: InputConnection): Boolean {
        val q = quick
        if (q == null) {
            if (action != KeyAction.Text(QuickInput.PREFIX.toString()) || longPress || chinesePreedit.isNotEmpty() || !settings.quickInput) return false
            quick = StringBuilder()
            showQuick(ic)
            return true
        }
        when {
            // Digits and operators also come from a long press on a letter or from the symbol pages (C1).
            action is KeyAction.Text && action.text.length == 1 && ((action.text[0] in 'a'..'z' && !longPress) || action.text[0] in "0123456789+-*/^()." ) -> {
                q.append(action.text)
                showQuick(ic)
            }
            // Changing the page (to reach the digits) or Shift keeps the query.
            action == KeyAction.Shift || action is KeyAction.Symbols || action == KeyAction.Letters -> return false
            action == KeyAction.Backspace -> if (q.isEmpty()) endQuick(ic, "") else {
                q.setLength(q.length - 1)
                showQuick(ic)
            }
            action == KeyAction.Space -> endQuick(ic, chineseCandidates.firstOrNull() ?: "${QuickInput.PREFIX}$q")
            action == KeyAction.Enter -> endQuick(ic, "${QuickInput.PREFIX}$q")
            else -> {
                endQuick(ic, "${QuickInput.PREFIX}$q")
                return false
            }
        }
        return true
    }

    /** Shows the quick-input query as the composition and its conversions as candidates. */
    private fun showQuick(ic: InputConnection) {
        val q = quick ?: return
        chinesePreedit = "${QuickInput.PREFIX}$q"
        ic.setComposingText(chinesePreedit, 1)
        val custom = QuickInput.parseCustom(settings.quickCustom)
        chineseCandidates = QuickInput.candidates(q.toString(), java.time.LocalDateTime.now(), custom)
        rimeIndexes = chineseCandidates.map { -1 }
        candidates = chineseCandidates
        candidateBar.show(candidates, 0)
        shownCandidates.value = candidates
    }

    /** Ends the quick input, committing [text] (empty: nothing). */
    private fun endQuick(ic: InputConnection, text: String) {
        quick = null
        ic.commitText(text, 1)
        chinesePreedit = ""
        chineseCandidates = emptyList()
        rimeIndexes = emptyList()
    }

    /** Drops librime's composition without committing (the field keeps what it shows). */
    private fun clearChinese() {
        quick = null
        if (chinesePreedit.isEmpty() && chineseCandidates.isEmpty()) return
        chinesePreedit = ""
        chineseInput = ""
        chineseCandidates = emptyList()
        engine.post(::clearRime)
    }

    /**
     * Deletes [count] words before the cursor (dragging left from backspace).
     * Notes: ICU's word iterator also finds words in Chinese and Japanese text without spaces;
     * whitespace before a word goes with it. Reads at most 256 characters of the field.
     * Returns: how many words went (fewer than [count] near the start of the text).
     */
    private fun deleteWordsBefore(count: Int): Int {
        val ic = currentInputConnection ?: return 0
        val before = ic.getTextBeforeCursor(256, 0)?.toString().orEmpty()
        if (before.isEmpty()) return 0
        val words = android.icu.text.BreakIterator.getWordInstance().apply { setText(before) }
        var pos = before.length
        var deleted = 0
        repeat(count) {
            while (pos > 0 && before[pos - 1].isWhitespace()) pos--
            if (pos == 0) return@repeat
            pos = words.preceding(pos).coerceAtLeast(0)
            deleted++
        }
        if (pos < before.length) {
            this.deleted.insert(0, before.substring(pos))
            ic.deleteSurroundingText(before.length - pos, 0)
        }
        return deleted
    }

    /**
     * Shows the loupe (`gestures.loupe`) while the space bar moves the cursor: the letters being
     * typed with the cursor among them, or the field's text around its cursor, read a moment
     * later (the field moves its cursor after the keys are sent).
     */
    private fun updateLoupe(ic: InputConnection) {
        if (!settings.gestures.loupe || sensitive) return
        if (composing.isNotEmpty()) {
            keyboard.showLoupe(composing.toString(), compCursorAt())
            return
        }
        main.postDelayed({
            val c = currentInputConnection ?: return@postDelayed
            val before = c.getTextBeforeCursor(LOUPE_CHARS, 0)?.toString().orEmpty()
            val after = c.getTextAfterCursor(LOUPE_CHARS, 0)?.toString().orEmpty()
            if (before.isEmpty() && after.isEmpty()) return@postDelayed
            keyboard.showLoupe((before + after).replace('\n', '⏎'), before.length)
        }, LOUPE_DELAY_MS)
    }

    /** What the last run of backspace deletions took, oldest first, for a slide right from backspace. */
    private val deleted = StringBuilder()

    /**
     * Does what a flick or a held key is set to do (`gestures.*`): [text] is what a tap on the
     * flicked letter key types, "" for a held key. Whatever acts on the field finishes the
     * composition first.
     */
    private fun run(ic: InputConnection, what: Shortcut, text: String) {
        fun edit(id: Int) {
            commitComposition()
            TextEditing.action(ic, id)
        }
        when (what) {
            // The space bar's trackpad and the emoji key's languages are the view's own.
            Shortcut.NONE, Shortcut.CURSOR, Shortcut.LANGUAGE -> Unit
            Shortcut.CAPITAL -> onKey(KeyAction.Text(text.uppercase()), false, 0)
            Shortcut.HINT -> onKey(KeyAction.Text(Layout.hintOf(text) ?: text), true, 0)
            Shortcut.UNDO -> edit(android.R.id.undo)
            Shortcut.REDO -> edit(android.R.id.redo)
            Shortcut.COPY -> edit(android.R.id.copy)
            Shortcut.PASTE -> edit(android.R.id.paste)
            Shortcut.SELECT_ALL -> edit(android.R.id.selectAll)
            Shortcut.LINE_START, Shortcut.LINE_END -> {
                commitComposition()
                sendDownUpKeyEvents(if (what == Shortcut.LINE_START) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END)
            }
            Shortcut.NEWLINE -> {
                commitComposition()
                ic.commitText("\n", 1)
            }
            Shortcut.HIDE -> {
                commitComposition()
                requestHideSelf(0)
            }
            Shortcut.VOICE -> onTool(Tool.VOICE)
            Shortcut.CLIPBOARD -> onTool(Tool.CLIPBOARD)
            Shortcut.HANDWRITING -> onTool(Tool.HANDWRITING)
            Shortcut.TRANSLATE -> onTool(Tool.TRANSLATE)
            Shortcut.AI -> onTool(Tool.AI)
            Shortcut.KEYBOARDS -> chooseKeyboard()
        }
    }

    /** A second finger on the space-bar trackpad is selecting: the cursor's moves extend the selection. */
    private var selectingText = false

    /** Sends [code] with Shift held, so the field extends its selection as on a hardware keyboard. */
    private fun sendShifted(ic: InputConnection, code: Int) {
        val now = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
    }

    /** Whether a backspace has anything to delete: letters being composed, a selection, or text before the cursor. */
    private fun deletableBefore(ic: InputConnection): Boolean =
        composing.isNotEmpty() || chinesePreedit.isNotEmpty() ||
            !ic.getSelectedText(0).isNullOrEmpty() || !ic.getTextBeforeCursor(1, 0).isNullOrEmpty()

    /**
     * Deletes back to the start of the line the cursor is on; at a line's start, the line break
     * and the whole line before it (a held backspace, after words).
     */
    private fun deleteLineBefore(): Boolean {
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(LINE_WINDOW, 0)?.toString().orEmpty()
        if (before.isEmpty()) return false
        val body = if (before.endsWith('\n')) before.dropLast(1) else before
        val start = body.lastIndexOf('\n') + 1
        deleted.insert(0, before.substring(start))
        ic.deleteSurroundingText(before.length - start, 0)
        return true
    }

    /** Performs the field's editor action, or types a newline when it has none. */
    private fun editorEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        if (Fields.enter(info.imeOptions) == EnterStyle.NEWLINE) sendKeyChar('\n')
        else ic.performEditorAction(info.imeOptions and EditorInfo.IME_MASK_ACTION)
    }

    /**
     * Types a space, or turns a second quick space after a word into a full stop (". " or "。")
     * when that gesture is on.
     * Inputs: downTime is the touch's uptime.
     */
    private fun typeSpace(downTime: Long) {
        val ic = currentInputConnection ?: return
        if (settings.gestures.doubleSpacePeriod && lastSpaceAt != 0L && downTime - lastSpaceAt < DOUBLE_SPACE_MS) {
            Fields.period(ic.getTextBeforeCursor(2, 0), mode)?.let {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(it, 1)
                lastSpaceAt = 0L
                return
            }
        }
        ic.commitText(" ", 1)
        lastSpaceAt = downTime
    }

    /**
     * The space key under [SpaceKey.NEXT]: the first press shows the first candidate in the field,
     * each further press the next one (after the last, the first again); Enter then commits it.
     * Notes: a press before the engine answered the letters typed waits for that answer
     * ([answeredSpace]), so it never chooses from an older list. Main thread.
     */
    private fun nextCandidate() {
        val answered = if (usesRime) rimeAsked == rimeAnswered else shownGeneration == generation.toLong() && shownStage >= 1
        if (!answered) {
            spacePending = true
            return
        }
        if (candidates.isEmpty()) return
        val at = spaceFocus?.let { (it + 1) % candidates.size } ?: 0
        spaceFocus = at
        candidateBar.chosen = at
        setComposition(candidates[at], candidates, true)
    }

    /** Lets a space that waited for the engine's answer act on it ([nextCandidate]). */
    private fun answeredSpace() {
        if (!spacePending) return
        spacePending = false
        nextCandidate()
    }

    /** Forgets the candidate the space key chose; [restore] shows the composition as typed again. */
    private fun leaveChosen(restore: Boolean) {
        spacePending = false
        if (spaceFocus == null) return
        spaceFocus = null
        candidateBar.chosen = null
        if (!restore || (composing.isEmpty() && chinesePreedit.isEmpty())) return
        val shown = when {
            usesRime -> chinesePreedit
            mode == Mode.JAPANESE && japaneseReading.isNotEmpty() ->
                if (japaneseSegments.any { it.pinned }) japaneseCandidates.firstOrNull()?.text ?: japaneseReading else japaneseReading
            else -> composing.toString()
        }
        setComposition(shown, candidates, mode == Mode.JAPANESE && japaneseSegments.any { it.pinned })
    }

    /**
     * Handles a key while the space key has chosen a candidate ([spaceFocus]), as Japanese
     * keyboards do: space moves on, Enter commits the candidate shown, backspace returns to the
     * composition as typed, and a character commits the candidate and is then typed.
     * Returns: true when the key needs nothing more.
     */
    private fun onChosenKey(action: KeyAction, longPress: Boolean, downTime: Long): Boolean {
        val at = spaceFocus
        if (at == null) {
            if (action != KeyAction.Space) spacePending = false
            return false
        }
        when (action) {
            KeyAction.Space -> if (settings.keys(mode)?.space == SpaceKey.NEXT) nextCandidate() else return false.also { leaveChosen(true) }
            KeyAction.Backspace -> leaveChosen(true)
            KeyAction.Enter -> {
                leaveChosen(false)
                pick(at)
            }
            is KeyAction.Text -> {
                leaveChosen(false)
                pick(at)
                onKey(action, longPress, downTime)
            }
            KeyAction.Shift, is KeyAction.Symbols, KeyAction.Letters -> return false
            else -> return false.also { leaveChosen(true) }
        }
        return true
    }

    /**
     * Commits candidate [index] in place of the composition (or a predicted word).
     * Side effects: in English mode also types a space and asks for next-word predictions.
     */
    private fun pick(index: Int, explicit: Boolean = true) {
        ink?.let { return it.pick(index) }
        if (mixedAwaiting) return
        leaveChosen(false)
        if (predictions.isNotEmpty() && composing.isEmpty() && chinesePreedit.isEmpty() && candidates == predictions) {
            // A word predicted after the last commit: typed as it is, and the next ones follow.
            val text = predictions.getOrNull(index) ?: return
            if (!canPredict) return
            predictions = emptyList()
            currentInputConnection?.commitText(text, 1)
            afterCommit(text)
            refresh(0)
            return
        }
        aiUndo?.let { return undoAi(it) }
        if (emojiSearch != null) return pickFound(index)
        // What a Mixed pick of an added entry teaches, once the field took it (review3 B4).
        var landedLearn: (() -> Unit)? = null
        if (mode == Mode.MIXED && !direct && composing.isNotEmpty()) {
            // A candidate of the snapshot is committed through the engine; an emoji or the letters
            // as typed (negative markers) replace the composition directly, below.
            val at = mixedIndexes.getOrNull(index)
            val text = candidates.getOrNull(index) ?: return
            if (at != null && at >= 0) {
                // The list on screen may be one key behind while the engine answers; a tap then
                // waits for the list of what is typed now rather than commit an older reading.
                if (mixedSnapshot?.input != composing.toString()) return
                return commitMixed(at, text, weight = Choice.tapped(index), pick = if (explicit) contextPick(index) else null)
            }
            if (at == Candidates.HOT_ZH || at == Candidates.HOT_JA) {
                if (mixedSnapshot?.input == composing.toString() && settings.mixed.hotWords && mixedLearns) commitMixedLiteral(text)
                return
            }
            // What the pick teaches waits until the field took the text (review3 B4).
            val raw = composing.toString()
            val weight = maxOf(Choice.tapped(index), Choice.TYPED)
            // The kana of the letters read as romaji replace the composition like a literal.
            if (at == Candidates.MIXED_KANA) return commitMixedLiteral(text) { learnAdded(raw, text, Candidates.MIXED_KANA, weight) }
            // A phrase the person taught: committed as it is, and one more use learned.
            if (at == Candidates.MIXED_LEARNED) return commitMixedLiteral(text) { learnPhrase(raw, text, Choice.tapped(index)) }
            if (at != null) landedLearn = { learnAdded(raw, text, at, weight) }
        }
        if (usesRime && !direct) {
            val rimeIndex = rimeIndexes.getOrElse(index) { index }
            if (rimeIndex == Candidates.HOT_ZH && (rimeAsked != rimeAnswered || !settings.mixed.hotWords || !mixedLearns)) return
            if (rimeIndex < 0) {
                // An emoji or the letters as typed: either replaces the whole composition.
                val text = candidates.getOrNull(index) ?: return
                // Also an idiom's completion or a quick-input conversion (PLAN §10.4, §10.8).
                quick = null
                engine.post {
                    clearRime()
                    main.post {
                        currentInputConnection?.commitText(text, 1)
                        chinesePreedit = ""
                        chineseCandidates = emptyList()
                        rimeIndexes = emptyList()
                        refresh(0)
                    }
                }
                return
            }
            val pick = if (explicit && rimeAsked == rimeAnswered) contextPick(index) else null
            rimeAsked++
            engine.post {
                val handled = rimeReady && Rime.selectCandidate(rimeIndex)
                val state = rimeState(handled)
                main.post { applyChinese(state, 0, pick) }
            }
            return
        }
        val text = candidates.getOrNull(index) ?: return
        val ic = currentInputConnection ?: return
        val landed = if (text in emojiShown) {
            ic.commitText(text, 1).also { if (it) previousWord = null }
        } else if (mode == Mode.ENGLISH) {
            ic.commitText("$text ", 1).also { if (it) { previousWord = text; autoSpaced = true } }
        } else {
            val pick = if (explicit && mode == Mode.JAPANESE) contextPick(index) else null
            ic.commitText(text, 1).also { if (it && pick != null) confirmPick(pick) }
        }
        // The editor refused it: nothing is learned and the composition stays as typed.
        if (!landed) return refresh(0)
        landedLearn?.invoke()
        composing.clear()
        taps.clear()
        resetPhrase()
        clearJapanese()
        updateAutoCaps()
        refresh(0)
    }

    /**
     * Sets a one-letter Shift where the field asks for a capital (sentence or word start) in
     * English mode, and clears one the field no longer asks for; a locked Shift stays.
     * Notes: one InputConnection call, made only after commits, not per letter.
     */
    private fun updateAutoCaps() {
        if (mode != Mode.ENGLISH || symbols || shift == Shift.LOCKED) return
        val info = currentInputEditorInfo ?: return
        val caps = (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0
        shiftState.applyAutoCaps(caps)
    }

    private fun commitComposition() {
        if (chinesePreedit.isNotEmpty()) {
            currentInputConnection?.finishComposingText()
            clearChinese()
        }
        if (composing.isEmpty()) return
        currentInputConnection?.finishComposingText()
        composing.clear()
        taps.clear()
        clearJapanese()
    }

    /** Whether [action] starts typing or editing in the field and should silence quick paste there. */
    private fun suppressesQuickPaste(action: KeyAction): Boolean = when (action) {
        is KeyAction.Text,
        KeyAction.Space,
        KeyAction.Backspace,
        KeyAction.Enter,
        is KeyAction.DeleteWords,
        -> true
        is KeyAction.Pc -> action.key is PcKey.Code
        else -> false
    }

    /**
     * Redraws the keyboard page and the candidates after a change.
     * Inputs: [downTime] is the touch that caused the change (0 for none), for [Probe].
     * Notes: the first candidates are drawn at once; engine results follow as a second update
     * that is dropped if anything changed in between.
     */
    private fun refresh(downTime: Long) {
        if (!::keyboard.isInitialized) return
        // Whatever redraws the candidates ends the space key's choice: its list is gone.
        leaveChosen(true)
        val pad = field == Field.PHONE || field == Field.NUMBER || field == Field.DATETIME
        val s = settings
        val window = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this).bounds
        val posture = posture(window)
        // A floating keyboard is never split (PLAN §10.9).
        val split = posture.split(s.split) && !pad && !s.floating
        applyFloating()
        val density = resources.displayMetrics.density
        keyboard.hinge = posture.hingeX?.takeIf { split }?.let { h ->
            val at = IntArray(2).also(keyboard::getLocationInWindow)[0]
            (h.start - at)..(h.endInclusive - at)
        }
        keyboard.maxWidth = if (posture.wide && !split) resources.getDimension(R.dimen.kb_max_width) else 0f
        applyHeightLimit(window, posture)
        keyboard.split = split
        val sideways = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && !posture.wide
        keyboard.heightScale = (if (sideways) s.landscapeHeightPercent else s.heightPercent) / 100f
        keyboard.follow(s)
        val hand = oneHandedHere()
        keyboard.oneHanded = hand.side
        keyboard.oneHandedShare = hand.widthPercent / 100f
        quickOneHanded.value = hand.side
        keyboard.radius = (appliedLook?.keyRadiusDp ?: s.keyRadiusDp) * resources.displayMetrics.density
        keyboard.composingText = composing.isNotEmpty() || chinesePreedit.isNotEmpty()
        keyboard.enterStyle = Fields.enter(currentInputEditorInfo?.imeOptions ?: 0)
        // E-mail, code fields and (when `modes.url_english` is on) web-address fields take ASCII symbols.
        val symbolMode = if (field == Field.EMAIL || field == Field.CODE || (field == Field.URL && s.urlEnglish)) Mode.ENGLISH else mode
        separatorShown = null
        keyboard.layout = when {
            pad -> Layout.pad(field)
            symbols -> Layout.symbols(symbolMode, split, symbolPage, hinge = keyboard.hinge != null, style = s.keyStyle, half = s.halfWidthMarks)
            else -> {
                val separator = separatorOnShift(s)
                separatorShown = separator
                Layout.letters(mode, shift != Shift.OFF, split, field, hinge = keyboard.hinge != null, style = s.keyStyle, separator = separator, half = s.halfWidthMarks)
            }
        }
        updatePreedit()
        candidateBar.textScale = s.barTextPercent / 100f
        if (mode == Mode.PC) applyPcLayout(posture.wide)
        keyboard.shift = shift
        keyboard.mode = mode
        emojiSearch?.let { query ->
            // The keys type into the emoji search: its results replace the candidates.
            takes(++generation, 0)
            clipFound = if (clipSearch) clipMatches(query.toString()) else emptyList()
            candidates = if (clipSearch) clipFound.map { it.replace('\n', ' ').take(CLIP_PREVIEW) } else Candidates.emojiSearch(emojiIndex, query.toString())
            emojiShown = candidates.toSet()
            candidateBar.search = query.toString()
            candidateBar.show(candidates, downTime)
            clearDetails()
            candidateBar.hint = null
            currentFormsTarget = null
            focusedFormsTarget = null
            updateQuickStrip()
            return
        }
        candidateBar.expandable = ink == null
        ink?.let {
            // 手写面板开着：候选栏显示识别结果。
            takes(++generation, 0)
            candidates = it.words
            emojiShown = emptySet()
            candidateBar.show(candidates, 0)
            clearDetails()
            candidateBar.hint = null
            return
        }
        val raw = composing.toString()
        val gen = ++generation
        takes(gen, 0)
        if (mode != Mode.MIXED || raw.isEmpty()) {
            mixedLatest = gen
            mixedSnapshot = null
            mixedIndexes = emptyList()
            if (raw.isEmpty()) {
                currentFormsTarget = null
                focusedFormsTarget = null
            }
        }
        candidates = when {
            direct -> emptyList()
            aiUndo != null && raw.isEmpty() && chinesePreedit.isEmpty() -> listOf(getString(R.string.ai_undo))
            usesRime -> chineseCandidates
            // Until the engine answers this key, Mixed keeps the previous key's list (as Chinese
            // does) rather than flash the bare letters; the first key shows its letter at once.
            mode == Mode.MIXED -> if (raw.isBlank()) emptyList() else if (mixedSnapshot != null) candidates else listOf(raw.trim())
            mode == Mode.ENGLISH -> if (raw.isEmpty()) emptyList() else listOf(raw)
            mode == Mode.JAPANESE -> if (raw.isEmpty()) emptyList() else listOf(raw)
            raw.isEmpty() -> emptyList()
            else -> listOf(raw, raw.replaceFirstChar(Char::uppercase), raw.uppercase()).distinct()
        }
        // After a commit: what may come next (`mixed.predict`), until a key is typed.
        if (predictions.isNotEmpty() && canPredict && raw.isEmpty() && chinesePreedit.isEmpty() && aiUndo == null &&
            (mode == Mode.MIXED || mode == Mode.CHINESE || mode == Mode.JAPANESE)
        ) {
            candidates = predictions
        }
        // Chinese candidates are librime's answer, drawn by applyChinese; what is shown here is the
        // previous key's, so the probe waits for that answer.
        val activeMixed = mode == Mode.MIXED && !direct && mixedSnapshot?.input == raw && raw.isNotBlank()
        val readings = if (activeMixed) mixedReadings() else emptyList()
        val tags = if (activeMixed) mixedTags() else emptyList()
        candidateBar.show(candidates, if ((usesRime || mode == Mode.MIXED) && !direct) 0 else downTime, readings, tags)
        shownCandidates.value = candidates
        shownTags.value = tags
        if (activeMixed) updateSegmentPanel()
        candidateBar.hint = notice ?: chineseHint() ?: japaneseHint(raw)
        updateQuickStrip()
        if (raw.isEmpty()) {
            clearJapanese()
            if (::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel) showKeyboard()
        }
        if (!direct && mode == Mode.ENGLISH && (raw.isNotEmpty() || previousWord != null)) suggestEnglish(raw, previousWord, gen)
        if (!direct && mode == Mode.JAPANESE && raw.isNotEmpty()) suggestJapanese(raw, gen)
        if (!direct && mode == Mode.MIXED && raw.isNotEmpty()) suggestMixed(raw, gen, downTime)
        if (mixedHeld && (direct || (mode != Mode.MIXED && mode != Mode.JAPANESE) || raw.isEmpty())) {
            // The keyboard dropped its Mixed composition (deleted, committed, another mode): the
            // engine drops its copy, in order with the keys before and after.
            mixedHeld = false
            val options = mixedOptions()
            engine.post { mixed.type("", emptyList(), options) }
        }
    }

    /**
     * Whether an update for generation [gen] and [stage] may replace the candidates on screen,
     * recording it when it may: the list drawn at once for a key is stage 0, an engine's answer
     * stage 1, and a stale answer never replaces a newer list, in every mode alike
     * ([Snapshot.replaces], doc/en-us/engine-contract.md).
     */
    private fun takes(gen: Int, stage: Int): Boolean {
        if (!Snapshot.replaces(gen.toLong(), stage, shownGeneration, shownStage)) return false
        shownGeneration = gen.toLong()
        shownStage = stage
        return true
    }

    /**
     * Mixed mode's options from the settings in force (PLAN §9.10): the level, each
     * cross-language switch, each language's weight as [LanguageUse] estimates it from what the
     * person writes and the text before the cursor, and incognito wherever the field may leave no
     * trace.
     * Notes: with one language off, its candidates are not looked for at all.
     */
    private fun mixedOptions(): Core.Options {
        val m = settings.mixed
        // Only what is not seen yet follows the main language; the settings hold no other weight.
        val primary = when (m.primary) {
            PrimaryLanguage.CHINESE -> Lang.CHINESE
            PrimaryLanguage.JAPANESE -> Lang.JAPANESE
            PrimaryLanguage.ENGLISH -> Lang.ENGLISH
        }
        val weights = MixedLearning.get(this).current.languages.weights(primary, mixedBefore, m.contextPercent / 100.0, m.habitPercent / 100.0)
        return Core.Options(
            level = m.level.ordinal,
            pinyinToJapanese = m.cross.pinyinToKanji,
            englishToKanji = m.cross.englishToKanji,
            englishToKatakana = m.cross.englishToKatakana,
            wholeSentence = m.cross.wholeSentence,
            incognito = !mixedLearns,
            abbreviation = m.abbreviation,
            japaneseFuzzy = JapaneseFuzzyRule.mask(settings.japaneseFuzzy),
            chineseWeight = weights[Lang.CHINESE.ordinal],
            japaneseWeight = weights[Lang.JAPANESE.ordinal],
            englishWeight = weights[Lang.ENGLISH.ordinal],
            chinese = PrimaryLanguage.CHINESE in m.languages,
            japanese = PrimaryLanguage.JAPANESE in m.languages,
            english = PrimaryLanguage.ENGLISH in m.languages,
        )
    }

    /**
     * Opens Mixed mode's coordinator over the engines that are open, opening Mozc and locating
     * the lexicon asset on first use (engine thread).
     * Notes: a build without Mozc or without the compiled lexicon still converts with what is
     * there; before the first unlock Mozc stays closed, as in Japanese mode.
     */
    private fun attachMixed() {
        if (!mozcTried && !locked) {
            mozcTried = true
            mozc = openMozc()
        }
        if (!lexiconTried) {
            lexiconTried = true
            lexicon = runCatching {
                assets.openFd(LEXICON).use { MixedEngine.Lexicon(applicationInfo.sourceDir, it.startOffset, it.length) }
            }.getOrNull()
        }
        mixed.attach(rimeReady, mozc, english, lexicon)
    }

    /**
     * Converts the Mixed composition with the coordinator on the engine thread and shows the
     * snapshot if it is still current (PLAN §8.3, §9.1).
     * Inputs: [downTime] the touch that typed the last key (0 for none), for [Probe].
     * Notes: one request per key in the common case; the key's touch position goes along.
     */
    private fun suggestMixed(raw: String, gen: Int, downTime: Long) {
        val touches = taps.toList()
        mixedLatest = gen
        // The text before a new composition, never from a field that may leave no trace.
        val before = if (raw.length != 1) null else if (!mixedLearns) "" else
            currentInputConnection?.getTextBeforeCursor(MIXED_CONTEXT, 0)?.toString().orEmpty().removeSuffix(raw)
        if (before != null) {
            mixedBefore = before
            readAround { before }
        }
        val options = mixedOptions()
        val here = currentAround()
        mixedHeld = true
        engine.post {
            val started = SystemClock.uptimeMillis()
            attachMixed()
            if (before != null) mixed.context(before)
            val snapshot = mixed.type(raw, touches, options)
            val ask = if (here == null || snapshot == null || gen != mixedLatest) null else {
                val groups = snapshot.candidates.mapNotNull { c -> Candidates.mixedGroup(c)?.let { it to c.text } }
                    .groupBy({ it.first }, { it.second })
                sense.ask(raw, here, groups)
            }
            val formsTarget = mixedTargetOnEngine(snapshot, raw, options.incognito)
            val clues = ask?.let(sense::take)
            val work = SystemClock.uptimeMillis() - started
            val first = Runnable {
                Probe.engineWork.add(work)
                if (!takes(gen, 1)) return@Runnable
                mixedClues = clues
                showMixed(snapshot, raw, downTime, formsTarget)
                answeredSpace()
            }
            // A long composition's first answer holds the best sentences only (PLAN §5.5). The
            // rest is its own job behind the keys already waiting, and is skipped when one of
            // them made it stale, so typing never waits for it. The first answer shows at once;
            // the full one only adds to it (Candidates.settled).
            main.post(first)
            if (snapshot?.more == true) {
                engine.post {
                    if (gen != mixedLatest) return@post
                    val full = mixed.refine() ?: return@post
                    val fullTarget = mixedTargetOnEngine(full, raw, options.incognito)
                    val fullClues = clues
                    // A candidate the space key chose stays: the fuller list would move it.
                    main.post {
                        if (spaceFocus == null && takes(gen, 2)) {
                            mixedClues = fullClues
                            showMixed(full, raw, downTime, fullTarget)
                            answeredSpace()
                        }
                    }
                }
            }
        }
    }

    /**
     * Shows a Mixed snapshot of the composition [raw]: its candidates with emoji and the letters
     * as typed, the readings of Japanese kanji candidates, and the segment panel's
     * pieces (main thread).
     */
    private fun showMixed(
        snapshot: Snapshot?,
        raw: String,
        downTime: Long,
        formsTarget: Inflection.Target? = null,
    ) {
        currentFormsTarget = formsTarget
        mixedSnapshot = snapshot
        val emoji = emojiFor(raw)
        emojiShown = emoji.toSet()
        val found = snapshot?.candidates.orEmpty()
        // Short English words cut out of the letters (`chuxian` → 出席an) are left out, and letters
        // that read as romaji always offer their kana (`niku` → にく, ニク).
        val skip = Candidates.mixedSkip(found)
        val kana = Candidates.mixedKana(found, raw, skip, PrimaryLanguage.JAPANESE in settings.mixed.languages)
        // What the person taught for exactly these letters (熊子禹 for `xiongziyu`), even where the
        // engines find nothing like it: second at first, first once chosen often enough.
        val taught = if (!mixedLearns || raw.isBlank()) emptyList()
            else MixedLearning.get(this).current.phrases(raw, System.currentTimeMillis())
        val now = System.currentTimeMillis()
        val taughtFirst = taught.firstOrNull()?.let { it.rank == LearnedRank.PINNED || MixedLearning.get(this).current.strength(it, now) >= LearnedReading.LEADS } == true
        val listed = Regional.promote(
            Candidates.drawable(
                Candidates.mixed(
                    found.map { it.text }, raw, emoji, Candidates.emojiPosition(settings.mixed.weightEmoji), emojiWhole(raw),
                    skip, kana, taught.map { it.text }, taughtFirst,
                ),
                ::canDraw,
            ),
            regionalWords,
        ) { it >= 0 }.let { list ->
            mixedClues?.takeIf { it.raw == raw && currentAround() != null }?.let { Candidates.mixedByContext(list, found, it) } ?: list
        }
        if (snapshot?.more == true) mixedShown = snapshot.generation to listed.filter { it.second >= 0 }.take(SETTLED).map { it.first }
        val entries = mixedShown?.takeIf { snapshot != null && !snapshot.more && it.first == snapshot.generation }
            ?.let { Candidates.settled(listed, it.second) } ?: listed
        // Quick input (`v` + rq, sj, xq, a number, a sum or the person's abbreviations), as in
        // Chinese mode: its results lead the list.
        val quickHits = if (settings.quickInput && raw.length >= 2 && raw[0] == QuickInput.PREFIX) {
            QuickInput.candidates(raw.drop(1).trim(), java.time.LocalDateTime.now(), QuickInput.parseCustom(settings.quickCustom))
        } else {
            emptyList()
        }
        val ranked = if (quickHits.isEmpty()) Candidates.withHot(entries, hotEntries(raw, Mode.MIXED)) else {
            quickHits.map { it to Candidates.MIXED_KANA } + entries.filter { it.first !in quickHits }
        }
        updatePreedit()
        mixedIndexes = ranked.map { it.second }
        candidates = ranked.map { it.first }
        updateSyllables()
        val readings = mixedReadings()
        val tags = mixedTags()
        candidateBar.show(candidates, downTime, readings, tags)
        // The page keeps an open syllable's words until one is chosen or it is left.
        if (syllableSpan == null || syllableSpan?.input != raw) {
            if (syllableSpan != null) closeSyllable()
            shownCandidates.value = candidates
            shownTags.value = tags
        }
        mixedSpan = null
        mixedFocusHira = ""
        // A piece stays chosen only while the segment panel is open on it.
        val open = ::panelHost.isInitialized && panelHost.getChildAt(0) === segmentPanel
        mixedFocus = mixedFocus?.takeIf { open && it in mixedPieces().indices }
        updateSegmentPanel()
        if (mixedFocus != null) focusSegment(mixedFocus)
    }

    /** The generation of the last first answer shown, and its leading candidates: the full one keeps their order. */
    private var mixedShown: Pair<Long, List<String>>? = null

    /** The pieces of the best Mixed candidate, which the segment strip and panel show as chips. */
    private fun mixedPieces() = mixedSnapshot?.candidates?.firstOrNull()?.pieces.orEmpty()

    /** Where the pinyin column starts: after the pieces chosen on it (locked) and any boundary typed. */
    private fun syllableFrom(raw: String): Int {
        val typed = raw.indexOfLast { it == '\'' || it == ' ' } + 1
        val locked = mixedSnapshot?.takeIf { it.input == raw }?.candidates?.firstOrNull()?.pieces
            ?.filter { it.locked }?.maxOfOrNull { it.end } ?: 0
        // Past a boundary right after the chosen pieces too.
        var at = maxOf(typed, locked)
        while (at < raw.length && (raw[at] == '\'' || raw[at] == ' ')) at++
        return at
    }

    /**
     * Lists the pinyin spellings the candidate page offers for the Mixed composition:
     * those the letters after what is already chosen start with, the best
     * candidate's own first; ↶ shows while a syllable's words are open or a piece was chosen.
     */
    private fun updateSyllables() {
        val raw = composing.toString()
        if (mode != Mode.MIXED || direct || raw.isEmpty()) {
            syllableChoices.value = emptyList()
            syllableUndo.value = false
            syllableActive.value = null
            return
        }
        val from = syllableFrom(raw)
        val first = mixedSnapshot?.takeIf { it.input == raw }?.candidates?.firstOrNull()?.pieces
            ?.firstOrNull { it.begin == from && it.typed == Lang.CHINESE }
            ?.let { p -> raw.substring(p.begin.coerceAtMost(raw.length), p.end.coerceAtMost(raw.length)) }
        syllableChoices.value = Candidates.syllableChoices(raw, from, first)
        syllableUndo.value = syllableSpan != null ||
            mixedSnapshot?.takeIf { it.input == raw }?.candidates?.firstOrNull()?.pieces?.any { it.locked } == true
    }

    /** The words of the syllable open on the pinyin column (the engine's answer for that span), or null. */
    private var syllableSpan: Snapshot? = null
    /** Their indexes in [syllableSpan], in the order the page shows them. */
    private var syllableSpanIndexes: List<Int> = emptyList()

    /**
     * Opens the words for just [syllable] (the page's pinyin column): the
     * engines' readings of those letters in every language, shown in the page's grid; choosing
     * one fixes it ([pickSyllableWord]) and the column moves on to the next syllable.
     */
    private fun openSyllable(syllable: String) {
        val raw = composing.toString()
        val begin = syllableFrom(raw)
        val end = begin + syllable.length
        if (end > raw.length || !raw.regionMatches(begin, syllable, 0, syllable.length, ignoreCase = true)) return
        val touches = taps.toList()
        val options = mixedOptions()
        syllableActive.value = syllable
        engine.post {
            attachMixed()
            val span = runCatching { mixed.alternatives(raw, touches, options, begin, end) }.getOrNull()
            main.post {
                if (composing.toString() != raw || syllableActive.value != syllable || span == null) return@post
                val entries = Candidates.drawable(span.candidates.mapIndexed { i, c -> c.text to i }.distinctBy { it.first }, ::canDraw)
                syllableSpan = span
                syllableSpanIndexes = entries.map { it.second }
                shownCandidates.value = entries.map { it.first }
                shownTags.value = if (settings.mixed.languageTags) entries.map { (_, i) -> span.candidates[i].let { langBadge(it.target, isSharedZhJa(it)) } } else emptyList()
                syllableUndo.value = true
            }
        }
    }

    /**
     * Fixes the word [index] of the open syllable; the page lists the whole composition again and
     * the column moves on. When that leaves nothing to choose (every letter is now chosen), what was
     * chosen goes into the field at once and the keys come back.
     */
    private fun pickSyllableWord(index: Int) {
        val span = syllableSpan ?: return
        val choice = syllableSpanIndexes.getOrNull(index) ?: return
        closeSyllable()
        askMixed({ _, _, _ -> mixed.lock(span, choice) }) { snap, raw ->
            val letters = raw.trimEnd('\'', ' ').length
            val whole = snap.candidates.indexOfFirst { c ->
                c.pieces.isNotEmpty() && c.pieces.all { it.locked } && c.pieces.first().begin == 0 && c.pieces.last().end >= letters
            }
            if (whole < 0) return@askMixed raw
            showMixed(snap, raw, 0)
            showKeyboard()
            commitMixed(whole, snap.candidates[whole].text, weight = Choice.COMPOSED)
            null
        }
    }

    /** Leaves the open syllable's words: the page shows the whole composition's candidates. */
    private fun closeSyllable() {
        syllableSpan = null
        syllableSpanIndexes = emptyList()
        syllableActive.value = null
        shownCandidates.value = candidates
        shownTags.value = mixedTags()
    }

    /**
     * ↶ on the pinyin column: leaves the open syllable's words, else takes back the last piece
     * chosen (the others stay chosen), else the last boundary typed.
     */
    private fun undoSyllable() {
        if (syllableSpan != null || syllableActive.value != null) {
            closeSyllable()
            updateSyllables()
            return
        }
        val raw = composing.toString()
        val locked = mixedSnapshot?.takeIf { it.input == raw }?.candidates?.firstOrNull()?.pieces?.filter { it.locked }.orEmpty()
        if (locked.isNotEmpty()) {
            val keep = locked.dropLast(1)
            askMixed({ r, touches, options ->
                var snap = mixed.restore(r, touches, options)
                for (p in keep) snap = mixed.lockText(r, touches, options, p.begin, p.end, p.text, p.reading, p.typed) ?: snap
                snap
            })
            return
        }
        val at = composing.lastIndexOf("'")
        if (at < 0) return
        composing.deleteCharAt(at)
        if (at < taps.size) taps.removeAt(at)
        currentInputConnection?.let { showComposing(it) }
        refresh(0)
    }

    /** The text before the Mixed composition, which says what language is likely ("" where nothing may be read). */
    private var mixedBefore = ""

    /** Weighs candidates by the text around the cursor (`mixed.context_order`, [ContextSense]). */
    private val sensing = lazy { ContextSense.on(applicationContext) }
    private val sense by sensing
    /** Main thread: the text around the cursor when this composition began, or null where it may not be read. */
    private var around: Around? = null
    /** Main thread: the [fieldSerial] [around] was read at; it says nothing once the cursor moved. */
    private var aroundSerial = 0
    /** Main thread: the clues for the last Mixed letters; [showMixed] uses them for exactly those letters. */
    private var mixedClues: ContextClues? = null
    /** Engine thread: the text around librime's composition, kept up with its commits; null where it may not be read. */
    private var rimeAround: Around? = null
    /** Engine thread: librime's index of the first candidate shown when the context moved one there, else 0. */
    private var rimeLead = 0

    /** Reads what stands around the cursor as a composition begins, [before] giving the part before it (main thread). */
    private fun readAround(before: () -> String) {
        aroundSerial = fieldSerial
        around = if (!settings.mixed.contextOrder || !mixedLearns || direct) null else {
            Around(before(), currentInputConnection?.getTextAfterCursor(Around.CHARS / 2, 0)?.toString().orEmpty(),
                personal = field == Field.TEXT && settings.mixed.personalTraining)
        }
    }

    /** The field's text before the cursor without [composed], the letters already shown there. */
    private fun textBefore(composed: String = ""): String =
        currentInputConnection?.getTextBeforeCursor(Around.CHARS, 0)?.toString().orEmpty().removeSuffix(composed)

    /** 光标移动、切换隐私状态或停用排序后不能复用旧上下文。 */
    private fun currentAround() = around?.takeIf {
        settings.mixed.contextOrder && aroundSerial == fieldSerial && mixedLearns && !direct && !it.empty
    }

    /** 只使用完整拼写命中的本地热词。遵守当前语言和隐藏词设置。 */
    private fun hotEntries(raw: String, inputMode: Mode): List<Pair<String, Int>> {
        if (!settings.mixed.hotWords || !mixedLearns || direct || raw.isBlank()) return emptyList()
        val languages = settings.mixed.languages
        val hits = buildList {
            if (inputMode == Mode.CHINESE || inputMode == Mode.MIXED && PrimaryLanguage.CHINESE in languages) {
                HotWords.matches(raw, Lang.CHINESE).forEach { add(it to Candidates.HOT_ZH) }
            }
            if (inputMode == Mode.JAPANESE || inputMode == Mode.MIXED && PrimaryLanguage.JAPANESE in languages) {
                HotWords.matches(raw, Lang.JAPANESE).forEach { add(it to Candidates.HOT_JA) }
            }
        }
        if (hits.isEmpty()) return emptyList()
        val known = MixedLearning.get(this).current.readings
        val key = Learned.letters(raw)
        return Candidates.drawable(hits.filter { (text, _) ->
            val rank = known[key to text]?.rank
            rank != LearnedRank.BLOCKED && rank != LearnedRank.DEMOTED
        }, ::canDraw)
    }

    /** 从点选时的可见顺序选出同组对照词。自动上屏、分段和预测均不训练。 */
    private fun contextPick(index: Int): ContextPick? {
        val here = currentAround() ?: return null
        val raw = if (usesRime) chinesePreedit else composing.toString()
        val chosen = candidates.getOrNull(index) ?: return null
        /** 映射可见槽位，排除补全、标点与混合分段。 */
        fun group(at: Int): ContextGroup? = when {
            usesRime -> rimeIndexes.getOrNull(at)?.let { rimeCandidates.getOrNull(it) }
                ?.takeUnless { it.type in setOf("completion", "punct") }?.let { ContextGroup(Lang.CHINESE) }
            mode == Mode.MIXED -> mixedIndexes.getOrNull(at)?.let { mixedSnapshot?.candidates?.getOrNull(it) }?.let(Candidates::mixedGroup)
            mode == Mode.JAPANESE && japaneseSegments.none { it.pinned } ->
                japaneseCandidates.firstOrNull { it.text == candidates[at] }?.let { Candidates.japaneseGroup(it, japaneseReading) }
            else -> null
        }
        val key = group(index) ?: return null
        val letters = ContextSense.letters(raw, key.lang) ?: return null
        val other = candidates.indices.firstOrNull { candidates[it] != chosen && group(it) == key } ?: return null
        return ContextPick(letters, chosen, candidates[other], here, key, index < other)
    }

    /** 上屏返回成功后再次核对输入框。 */
    private fun confirmPick(pick: ContextPick): ContextCommit? {
        if (currentAround() !== pick.around) return null
        return sense.learn(applicationContext, pick)
    }

    /** Returns the Chinese script currently active for this field (`appScript` first). */
    private fun activeChineseScript(): ChineseScript = appScript ?: settings.chineseScript

    /**
     * Whether [candidate] has the exact same Han surface in Chinese and Japanese Shinjitai and
     * should wear the `中日` badge (`kSharedZhJa` from the engine, or pure identical Han).
     */
    private fun isSharedZhJa(candidate: SnapshotCandidate): Boolean =
        candidate.sharedZhJa ||
            (candidate.target == Lang.JAPANESE && kanjiScript?.isSharedJapaneseKanji(candidate.text, activeChineseScript()) == true)

    /** Maps a Mixed candidate's target language (or shared Han flag) to its badge (`中`/`EN`/`日`/`中日`). */
    private fun langBadge(lang: Lang, sharedZhJa: Boolean = false): String = when {
        sharedZhJa -> getString(R.string.candidate_badge_zh_ja)
        lang == Lang.CHINESE -> getString(R.string.mode_badge_chinese)
        lang == Lang.ENGLISH -> getString(R.string.mode_badge_english)
        else -> getString(R.string.mode_badge_japanese)
    }

    /** Readings matching [mixedIndexes] when `mixed.cross.readings` is enabled. */
    private fun mixedReadings(): List<String> = if (settings.mixed.cross.readings) {
        mixedIndexes.map { i -> mixedSnapshot?.candidates?.getOrNull(i)?.let(Candidates::mixedReading).orEmpty() }
    } else {
        emptyList()
    }

    /** Language badges (`中` / `EN` / `日` / `中日`) matching [mixedIndexes] when `mixed.language_tags` is on. */
    private fun mixedTags(): List<String> = if (settings.mixed.languageTags) {
        mixedIndexes.mapIndexed { at, i ->
            when {
                i >= 0 -> mixedSnapshot?.candidates?.getOrNull(i)?.let { langBadge(it.target, isSharedZhJa(it)) }.orEmpty()
                i == Candidates.HOT_ZH -> langBadge(Lang.CHINESE)
                i == Candidates.HOT_JA -> langBadge(Lang.JAPANESE)
                i == Candidates.MIXED_KANA -> langBadge(Lang.JAPANESE, false)
                // A learned phrase: kana make it Japanese, letters English, ideographs alone Chinese.
                i == Candidates.MIXED_LEARNED -> candidates.getOrNull(at)?.let { text ->
                    when {
                        hasKana(text) -> langBadge(Lang.JAPANESE)
                        text.any { it in 'a'..'z' || it in 'A'..'Z' } -> langBadge(Lang.ENGLISH)
                        else -> langBadge(Lang.CHINESE)
                    }
                }.orEmpty()
                else -> ""
            }
        }
    } else {
        emptyList()
    }

    /**
     * Runs one of the engine's local-change requests for the Mixed composition on the engine
     * thread and shows its answer if nothing was typed meanwhile (PLAN §5.6).
     * Inputs: [ask] gets the composition, its touches and the options, on the engine thread;
     * [then] runs on the main thread before the answer is shown and returns the composition it
     * now stands for (null to drop the answer).
     */
    private fun askMixed(
        ask: (String, List<Pair<Int, Int>?>, Core.Options) -> Snapshot?,
        then: (Snapshot, String) -> String? = { _, raw -> raw },
    ) {
        val raw = composing.toString()
        val touches = taps.toList()
        val options = mixedOptions()
        val gen = ++generation
        val serial = fieldSerial
        engine.post {
            attachMixed()
            val first = runCatching { ask(raw, touches, options) }.getOrNull()
            val snapshot = if (first?.more == true) (runCatching { mixed.refine() }.getOrNull() ?: first) else first
            val targetRaw = if (snapshot?.commit?.isNotEmpty() == true) snapshot.input else raw
            val formsTarget = mixedTargetOnEngine(snapshot, targetRaw, options.incognito)
            main.post {
                if (snapshot == null || serial != fieldSerial || composing.toString() != raw || !takes(gen, 1)) return@post
                val now = then(snapshot, raw) ?: return@post
                showMixed(snapshot, now, 0, formsTarget)
            }
        }
    }

    /**
     * Takes back the Mixed commit that put [text] before the cursor: the engine brings the
     * composition and its locked pieces back, then the text leaves the field and the letters are
     * composed again. Keys pressed meanwhile wait, as during a commit.
     */
    private fun undoMixed(text: String) {
        val event = contextUndo
        val serial = fieldSerial
        mixedAwaiting = true
        val incog = incognito || sensitive
        engine.post {
            val first = runCatching { attachMixed(); mixed.undo() }.getOrNull()
            val snapshot = if (first?.more == true) (runCatching { mixed.refine() }.getOrNull() ?: first) else first
            val formsTarget = mixedTargetOnEngine(snapshot, snapshot?.input.orEmpty(), incog)
            main.post {
                mixedAwaiting = false
                val ic = currentInputConnection
                if (snapshot != null && snapshot.input.isNotEmpty() && serial == fieldSerial && ic != null &&
                    ic.getTextBeforeCursor(text.length, 0)?.toString() == text
                ) {
                    // One edit for the field: a cursor report between the two steps would read
                    // as the cursor leaving the composition (onUpdateSelection).
                    val landed = FieldEdits.restore(ic, text, snapshot.input)
                    if (landed == FieldEdits.Landed.NOTHING) {
                        // The text stayed: the commit still stands, with what it taught.
                        mixedNext = null
                        drainQueuedKeys()
                        return@post
                    }
                    // The text left the field: the commit taught nothing after all.
                    corrections.forget()
                    if (contextUndo === event) undoContextChoice()
                    mixedLearned?.let { (raw, candidate, before) ->
                        MixedLearning.get(this).update { it.uncommitted(raw, candidate, before) }
                    }
                    mixedLearned = null
                    // Only this commit's use of its pair goes, and the word before it is back (review3 B5).
                    mixedNext?.let { step ->
                        step.pair?.let { (prev, next) -> nextWords.unlearn(prev, next) }
                        lastCommitted.undo(step)
                    }
                    mixedNext = null
                    predictions = emptyList()
                    mixedHeld = true
                    if (landed == FieldEdits.Landed.FIRST) {
                        // The field refused the letters twice: the keyboard follows it and holds
                        // no composition (the engine drops its copy on refresh).
                        refresh(0)
                    } else {
                        composing.append(snapshot.input)
                        repeat(snapshot.input.length) { taps += null }
                        takes(++generation, 1)
                        showMixed(snapshot, snapshot.input, 0, formsTarget)
                    }
                } else if (serial == fieldSerial) {
                    // Nothing to take back: the key deletes as usual.
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                }
                drainQueuedKeys()
            }
        }
    }

    /** Lets the keys that waited for the engine act, in order. */
    private fun drainQueuedKeys() {
        while (!mixedAwaiting && queuedKeys.isNotEmpty()) {
            val (action, longPress, downTime) = queuedKeys.removeFirst()
            onKey(action, longPress, downTime)
        }
    }

    /**
     * Commits a Mixed composition: candidate [index] of the snapshot on screen showing
     * [expected], or the best candidate when both are null; [then] is typed right after it.
     * [weight] says how much the choice counts ([Choice]); null when the first was just taken.
     * Notes: what is committed is decided on the engine thread, in order with the keys before it,
     * so a fast Enter or comma never commits a list older than the letters. Keys pressed
     * meanwhile wait in [queuedKeys]; a commit that arrives after the field changed is dropped
     * (the field kept the letters as typed).
     */
    private fun commitMixed(index: Int?, expected: String?, then: String = "", space: Boolean = false, weight: Double? = null, pick: ContextPick? = null) {
        val raw = composing.toString()
        val touches = taps.toList()
        val options = mixedOptions()
        val serial = fieldSerial
        // The language the list's first candidate was in, when another place was chosen.
        val first = mixedIndexes.firstOrNull { it >= 0 }
        val passed = first?.takeIf { index != null && index != it }?.let { mixedSnapshot?.candidates?.getOrNull(it)?.target }
        val counts = weight ?: Choice.taken(Choice.likelihood(mixedSnapshot?.candidates.orEmpty(), index ?: 0))
        mixedLatest = ++generation
        composing.clear()
        taps.clear()
        mixedSnapshot = null
        mixedIndexes = emptyList()
        mixedFocus = null
        mixedSpan = null
        mixedHeld = false
        mixedAwaiting = true
        engine.post {
            // Whatever happens on the way, the keys waiting in line must be let through again.
            val result = runCatching {
                attachMixed()
                mixed.commit(raw, touches, options, index, expected)
            }.getOrDefault(MixedEngine.Commit(expected ?: raw.trim(), null, null))
            val nextTarget = result.next?.let { nextSnap ->
                if (nextSnap.input.isNotEmpty()) mixedTargetOnEngine(nextSnap, nextSnap.input, options.incognito) else null
            }
            main.post {
                mixedAwaiting = false
                val text = result.text
                val candidate = result.candidate
                val next = result.next
                val remainder = next?.input.orEmpty()
                // A phrase goes on only from what the last piece left (letters typed after it may follow).
                if (phraseRest?.let { raw.startsWith(it) } != true) resetPhrase()
                if (serial == fieldSerial && then.isEmpty() && remainder.isNotEmpty()) {
                    val kept = touches.takeLast(remainder.length)
                    val landed = FieldEdits.prefix(currentInputConnection, text, remainder)
                    if (landed == FieldEdits.Landed.NOTHING) {
                        // The field refused the commit and still holds the letters (review3 B4).
                        recomposeRefused(raw, touches)
                        drainQueuedKeys()
                        return@post
                    }
                    contextUndo = null
                    around = currentAround()?.committed(text)
                    // One piece of a phrase: its letters are what the commit consumed.
                    val all = Learned.letters(raw)
                    val rest = Learned.letters(remainder)
                    if (candidate != null && !options.incognito && all.endsWith(rest) && all.length > rest.length) {
                        phraseLetters.append(all, 0, all.length - rest.length)
                        phraseText.append(text)
                        phraseRest = remainder
                    } else {
                        resetPhrase()
                    }
                    previousWord = null
                    mixedFocus = null
                    mixedLearned = null
                    mixedNext = null
                    if (landed == FieldEdits.Landed.FIRST) {
                        // The text went in but the field refused the rest twice: the keyboard
                        // follows the field and drops the letters it no longer shows.
                        resetPhrase()
                        mixedUndo = null
                        mixedHeld = true
                        refresh(0)
                    } else {
                        composing.setLength(0)
                        composing.append(remainder)
                        taps.clear()
                        taps += kept
                        repeat(remainder.length - kept.size) { taps += null }
                        val gen = ++generation
                        mixedLatest = gen
                        takes(gen, 1)
                        showMixed(next, remainder, SystemClock.uptimeMillis(), nextTarget)
                        mixedUndo = text.takeIf { it.isNotEmpty() }
                        if (next?.more == true) refineAfterPrefix(gen, serial, remainder, options)
                    }
                    if (candidate != null && !options.incognito) {
                        val store = MixedLearning.get(this)
                        val before = store.current
                        store.update { it.committed(raw, candidate, System.currentTimeMillis(), passed, counts) }
                        mixedLearned = Triple(raw, candidate, before).takeIf { landed == FieldEdits.Landed.ALL }
                    }
                    drainQueuedKeys()
                    return@post
                }
                // Space after an English word keeps its space, as in English mode.
                val spaced = space && then.isEmpty() && endsLatin(text)
                val tail = then + if (spaced) " " else ""
                val accepted = serial == fieldSerial && FieldEdits.whole(currentInputConnection, text + tail)
                if (serial != fieldSerial) queuedKeys.clear()
                if (serial == fieldSerial && !accepted) {
                    // The editor refused the text: nothing is learned or taken back later, and the
                    // composition the field still holds comes back (review3 B4).
                    resetPhrase()
                    recomposeRefused(raw, touches)
                    drainQueuedKeys()
                    return@post
                }
                previousWord = null
                // Nothing is left to choose from: the page of every candidate gives the keys back
                // (also when the pick came from the bar above it).
                if (::panelHost.isInitialized && composing.isEmpty() &&
                    (panelHost.getChildAt(0) === candidatesPanel || panelHost.getChildAt(0) === segmentPanel)
                ) {
                    showKeyboard()
                }
                if (spaced) autoSpaced = true
                // Backspace as the very next key takes this commit back.
                mixedUndo = (text + tail).takeIf { accepted && then.isEmpty() && text.isNotEmpty() }
                // Learn the reading, except where the field may leave no trace (PLAN §14): a
                // sensitive field, one that asks for no learning, incognito, before the first unlock.
                mixedLearned = null
                if (serial == fieldSerial && candidate == null) contextUndo = null
                if (candidate != null && serial == fieldSerial && !options.incognito && mixedLearns) {
                    val store = MixedLearning.get(this)
                    val uses = correct(raw, text, counts)
                    contextUndo = if (accepted && pick != null && text == pick.chosen && remainder.isEmpty()) {
                        confirmPick(pick)
                    } else null
                    val before = store.current
                    val now = System.currentTimeMillis()
                    // The last piece of a phrase chosen piece by piece: the whole phrase is learned too.
                    val phraseInput = if (phraseLetters.isEmpty()) "" else phraseLetters.toString() + Learned.letters(raw)
                    val phrase = phraseText.toString() + text
                    val learnsPhrase = phraseInput.isNotEmpty() && phrase.codePointCount(0, phrase.length) <= MAX_PHRASE
                    store.update { l -> l.committed(raw, candidate, now, passed, uses).let { if (learnsPhrase) it.used(phraseInput, phrase, now) else it } }
                    mixedLearned = Triple(raw, candidate, before)
                    if (!learnsPhrase) {
                        corrections.committed(Corrections.Commit(raw, text, text + tail) { it.uncommitted(raw, candidate, before) })
                    }
                }
                // 先撤回误选并登记新提交，再检查新词对并刷新联想。
                mixedNext = if (serial == fieldSerial && then.isEmpty() && remainder.isEmpty() && !options.incognito) afterCommit(text) else null
                refresh(0)
                resetPhrase()
                drainQueuedKeys()
            }
        }
    }

    /**
     * Brings the composition [raw] back after the editor refused a commit of it (review3 B4): the
     * field still holds the letters, so the keyboard composes them again and the engine converts
     * them anew ([MixedEngine.type] realigns after its commit).
     * Side effects: no learning, no undo; the field is asked to show [raw] once more.
     */
    private fun recomposeRefused(raw: String, touches: List<Pair<Int, Int>?>) {
        composing.setLength(0)
        composing.append(raw)
        taps.clear()
        taps += touches
        mixedUndo = null
        mixedLearned = null
        mixedNext = null
        currentInputConnection?.setComposingText(composing, 1)
        refresh(0)
    }

    /** Shows the full list of the [remainder] left by a prefix commit once the engine has it (generation [gen]). */
    private fun refineAfterPrefix(gen: Int, serial: Int, remainder: String, options: Core.Options) {
        engine.post {
            if (gen != mixedLatest) return@post
            val full = mixed.refine() ?: return@post
            val fullTarget = mixedTargetOnEngine(full, remainder, options.incognito)
            main.post {
                if (serial == fieldSerial && composing.toString() == remainder && takes(gen, 2)) {
                    showMixed(full, remainder, 0, fullTarget)
                }
            }
        }
    }

    /**
     * Opens Mozc with its data set, copied from the APK to private storage once per app version
     * (engine thread).
     * Returns: Mozc, or null when the APK carries no Mozc data (a build without the CI libraries).
     */
    private fun openMozc(): Mozc? = runCatching {
        val dir = File(filesDir, "mozc").apply { mkdirs() }
        val data = File(dir, MOZC_DATA)
        val stamp = File(dir, ".stamp")
        val version = packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString()
        if (!data.isFile || !stamp.isFile || stamp.readText() != version) {
            assets.open(MOZC_DATA).use { input -> data.outputStream().use { input.copyTo(it) } }
            stamp.writeText(version)
        }
        val profile = File(filesDir, LearningData.MOZC_PROFILE).apply { mkdirs() }
        installJapaneseWords(profile, version)
        Mozc.open(data.path, profile.path)
    }.getOrNull()

    /**
     * Puts the bundled Japanese word list (mozcdic-ut, [JA_USER_DICT]) into Mozc's [profile] as its
     * user dictionary, which Mozc reads when it opens; again after an update or after Clear
     * learning data emptied the profile (engine thread).
     * Notes: written through a temporary file and a rename; a build without the list removes a
     * copy it installed earlier.
     */
    private fun installJapaneseWords(profile: File, version: String) {
        val target = File(profile, "user_dictionary.db")
        val stamp = File(profile, ".kotomo-words")
        val bundled = runCatching { assets.open(JA_USER_DICT).close() }.isSuccess
        if (!bundled) {
            if (stamp.isFile) {
                target.delete()
                stamp.delete()
            }
            return
        }
        if (target.isFile && stamp.isFile && stamp.readText() == version) return
        val tmp = File(profile, "user_dictionary.db.tmp")
        assets.open(JA_USER_DICT).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        if (tmp.renameTo(target)) stamp.writeText(version) else tmp.delete()
    }

    /**
     * Converts the romaji composition with Mozc on the engine thread and shows the result if still
     * current: the composition becomes the kana reading; candidates are the whole sentence, the
     * first segment's alternatives with the rest of the sentence, words predicted from the
     * reading, then hiragana and katakana (PLAN §8.2).
     * Notes: segments the person already chose in the segment panel stay pinned while more is
     * typed; a deletion converts afresh. Nothing is learned (Mozc never commits).
     */
    private fun suggestJapanese(typed: String, gen: Int) {
        val incognito = incognito || sensitive
        val chosen = japaneseSegments
        val cross = japaneseOptions()
        val touches = taps.toList()
        if (typed.length == 1) readAround { textBefore(typed) }
        // Once a segment was chosen the person edits Mozc's conversion: nothing moves then.
        val here = if (chosen.any { it.pinned }) null else currentAround()
        if (cross != null) mixedHeld = true
        engine.post {
            if (!mozcTried && !locked) {
                mozcTried = true
                mozc = openMozc()
            }
            val started = SystemClock.uptimeMillis()
            val m = mozc
            val session = m?.sessionConvert(typed, incognito = incognito).orEmpty()
            val reading = session.joinToString("") { it.reading }
            val segments = Candidates.extend(chosen, reading)?.let { m?.pinnedConvert(it, incognito) } ?: session
            val predicted = if (reading.isEmpty()) emptyList() else m?.predict(reading, incognito).orEmpty()
            // Pinyin and English read as Japanese, from the coordinator (`japanese.cross.*`).
            val crossed = if (cross != null && m != null) {
                attachMixed()
                // Japanese mode shows one list: the full answer at once.
                Candidates.japaneseCross(mixed.type(typed, touches, cross).let { mixed.refine() ?: it }, fuzzy = cross.japaneseFuzzy != 0)
            } else {
                emptyList()
            }
            val ask = if (here == null || segments.isEmpty() || segments.any { it.pinned }) null else {
                val words = Candidates.japanese(segments, predicted).filter { Candidates.japaneseGroup(it, reading) != null }.map { it.text }
                sense.ask(typed, here, mapOf(ContextGroup(Lang.JAPANESE) to words))
            }
            val unavailable = m == null
            val formsTarget = if (segments.isNotEmpty()) japaneseTargetOnEngine(segments) else null
            val clues = ask?.let(sense::take)
            val work = SystemClock.uptimeMillis() - started
            main.post {
                Probe.engineWork.add(work)
                if (!takes(gen, 1)) return@post
                japaneseUnavailable = unavailable
                if (segments.isEmpty()) {
                    if (unavailable) candidateBar.hint = japaneseHint(typed)
                    return@post
                }
                showJapanese(segments, predicted, typed, crossed, formsTarget, clues)
                answeredSpace()
            }
        }
    }

    /**
     * Japanese mode's options for the coordinator (PLAN §9.10): Japanese candidates only, with
     * each `japanese.cross.*` conversion switch and the `japanese.fuzzy.*` rules; null when all
     * three conversions and every rule are off, so the coordinator is not asked at all.
     */
    private fun japaneseOptions(): Core.Options? {
        val c = CrossLanguage()
        val fuzzy = JapaneseFuzzyRule.mask(settings.japaneseFuzzy)
        if (!c.pinyinToKanji && !c.englishToKanji && !c.englishToKatakana && fuzzy == 0) return null
        return Core.Options(
            pinyinToJapanese = c.pinyinToKanji,
            englishToKanji = c.englishToKanji,
            englishToKatakana = c.englishToKatakana,
            wholeSentence = c.wholeSentence,
            incognito = !mixedLearns,
            abbreviation = false,
            japaneseFuzzy = fuzzy,
            chinese = false,
            english = false,
        )
    }

    /**
     * Shows a Japanese conversion: the composition as its reading (as the chosen conversion once
     * a segment was chosen), marked with the conversion
     * candidates (API 37), and the candidate list with emoji.
     * Inputs: [crossed] the coordinator's cross-language candidates for the same letters; they
     * are left out once a segment was chosen (the person is editing Mozc's conversion).
     * Notes: main thread.
     */
    private fun showJapanese(
        segments: List<Mozc.Segment>, predicted: List<Mozc.Candidate>, typed: String,
        crossed: List<Candidates.Japanese> = emptyList(),
        formsTarget: Inflection.Target? = null,
        clues: ContextClues? = null,
    ) {
        currentFormsTarget = formsTarget
        japaneseSegments = segments
        val reading = segments.joinToString("") { it.reading }
        japaneseReading = reading
        val own = Candidates.japanese(segments, predicted)
        japaneseCandidates = if (segments.any { it.pinned }) own else Candidates.japaneseWithCross(own, crossed, reading)
            .let { if (clues == null) it else Candidates.japaneseByContext(it, reading, clues) }
        // Once a segment is chosen the field shows the conversion (design: PhoneSegment), so what
        // Enter commits is what the person sees; until then it shows the reading.
        val chosen = segments.any { it.pinned }
        val shown = if (chosen) japaneseCandidates.firstOrNull()?.text ?: reading else reading
        setComposition(shown, japaneseCandidates.map { it.text }, chosen)
        val visible = withEmoji(japaneseCandidates.map { it.text }, typed)
        candidates = if (chosen) visible else Candidates.withHot(visible.mapIndexed { at, word -> word to at }, hotEntries(typed, Mode.JAPANESE)).map { it.first }
        val readings = Candidates.japaneseReadings(candidates, japaneseCandidates)
        candidateBar.show(candidates, 0, readings)
        updatePreedit()
        shownCandidates.value = candidates
        updateSegmentPanel()
    }

    /**
     * Sets the composition text with, on API 37, the conversion candidates and whether the shown
     * text holds a chosen conversion (TextAttribute, PLAN §8.2).
     */
    /** Whether the cursor can move inside the composition: Mixed and English show the letters as typed. */
    private val editsInside get() = !direct && (mode == Mode.MIXED || mode == Mode.ENGLISH) && spaceFocus == null && translating == null

    /**
     * Returns where the next letter goes in [composing]: [compCursor] while it still stands for the
     * composition as it is, otherwise its end.
     */
    private fun compCursorAt(): Int {
        val at = compCursor ?: return composing.length
        if (!editsInside || compCursorText != composing.toString()) {
            compCursor = null
            compCursorEcho = null
            return composing.length
        }
        return at.coerceIn(0, composing.length)
    }

    /** Puts the cursor at [at] in [composing]; its end clears it. */
    private fun setCompCursor(at: Int) {
        if (at >= composing.length || !editsInside) {
            compCursor = null
        } else {
            compCursor = at.coerceAtLeast(0)
            compCursorText = composing.toString()
        }
    }

    /**
     * Types [text] at the cursor inside the composition (its end, unless the person moved it),
     * with one [tap] position for the first character, and shows the letters.
     */
    /**
     * Shows the preedit line (`keys.preedit`) at the top of the candidate bar: Mixed mode's
     * composition as the best candidate splits it, librime's pinyin, the kana being typed, or the letters; gone while nothing is typed.
     */
    private fun updatePreedit() {
        if (!::preeditBar.isInitialized) return
        fun plain(text: String, cursor: Int = text.length) =
            Candidates.Preedit(text, BooleanArray(text.length), IntArray(text.length) { it }, cursor.coerceIn(0, text.length))
        val raw = composing.toString()
        val line = when {
            !settings.preedit || mode == Mode.PC || direct -> null
            usesRime && chinesePreedit.isNotEmpty() -> plain(chinesePreedit.replace(' ', '\''))
            raw.isEmpty() -> null
            mode == Mode.MIXED -> {
                val best = mixedSnapshot?.takeIf { it.input == raw }?.candidates?.firstOrNull()
                Candidates.preedit(raw, best?.pieces.orEmpty(), compCursorAt())
            }
            mode == Mode.JAPANESE -> plain(japaneseReading.ifEmpty { raw })
            else -> plain(raw, compCursorAt())
        }
        preeditBar.line = line
        preeditBar.caret = editsInside && raw.isNotEmpty()
        val shown = !line?.text.isNullOrEmpty()
        preeditBar.visibility = if (shown) View.VISIBLE else View.GONE
        candidateBar.topSpace = if (shown) resources.getDimensionPixelSize(R.dimen.preedit_height) else 0
    }

    /** What may come next after a commit (`mixed.predict`), shown until a key is typed. */
    private var predictions = emptyList<String>()
    private val canPredict get() = mixedLearns && !direct && settings.mixed.predict
    /** The last text committed by choosing a candidate, and when, for the next-word memory. */
    private val lastCommitted = PreviousWord(NEXT_WORD_WINDOW_MS)
    private val nextWords get() = NextWords.get(applicationContext)

    /** 输入框切换或进入无痕模式时清除前词、待纠错提交和联想。 */
    private fun forgetWordContext() {
        predictions = emptyList()
        lastCommitted.clear()
        mixedNext = null
        mixedBefore = ""
        around = null
        contextUndo = null
        mixedClues = null
        engine.post { rimeAround = null }
        if (sensing.isInitialized()) sense.forget()
        corrections.forget()
    }

    /**
     * After [text] was committed from the candidates: remembers it as following the commit before
     * (within a minute, and only where it stands right after it in the field), and shows what may
     * come next: what the person typed after it before.
     * Returns: what this commit did to the next-word memory, for backspace to take back
     * ([undoMixed]); null where nothing is learned.
     * Notes: nothing is remembered or asked where the field may leave no trace.
     */
    private fun afterCommit(text: String): NextWordStep? {
        if (!mixedLearns) {
            forgetWordContext()
            return null
        }
        val step = lastCommitted.committed(text, SystemClock.uptimeMillis()) { last ->
            val written = currentInputConnection?.getTextBeforeCursor(last.length + text.length + 2, 0)?.toString().orEmpty()
            NextWordTable.follows(written, last, text)
        }
        step.pair?.let { (last, next) ->
            nextWords.learn(last, next)
            corrections.paired(last, next)
        }
        predictions = if (canPredict) nextWords.table.after(text, settings.mixed.predictions) else emptyList()
        return step
    }

    /**
     * Keeps what backspace deletes from the field, so a slide right from backspace can bring it
     * back; any other key forgets it.
     */
    private fun captureDeletion(ic: InputConnection, action: KeyAction) {
        when (action) {
            KeyAction.Backspace -> if (composing.isEmpty() && chinesePreedit.isEmpty()) {
                val gone = ic.getSelectedText(0)?.toString()?.takeIf { it.isNotEmpty() }
                    ?: ic.getTextBeforeCursor(2, 0)?.toString()?.let { t ->
                        // One code point (a surrogate pair stays whole).
                        if (t.length == 2 && Character.isSurrogatePair(t[0], t[1])) t else t.takeLast(1)
                    }.orEmpty()
                deleted.insert(0, gone)
            }
            is KeyAction.DeleteWords, KeyAction.DeleteLine, KeyAction.UndoDelete -> Unit
            else -> deleted.clear()
        }
    }

    private fun insertComposing(ic: InputConnection, text: String, tap: Pair<Int, Int>?) {
        val at = compCursorAt()
        composing.insert(at, text)
        val t = at.coerceAtMost(taps.size)
        taps.add(t, tap)
        repeat(text.length - 1) { taps.add(t + 1 + it, null) }
        setCompCursor(at + text.length)
        showComposing(ic)
    }

    /**
     * Shows the letters as the composition, then moves the field's cursor to [compCursor] inside
     * them (setting the letters leaves it at their end).
     * Notes: where the letters start comes from the extracted text, read right after setting them,
     * or else from the field's last report; a field that tells neither keeps the cursor at the end.
     */
    private fun showComposing(ic: InputConnection) {
        ic.setComposingText(composing, 1)
        val at = compCursorAt()
        if (at >= composing.length) return
        val start = ic.getExtractedText(ExtractedTextRequest(), 0)
            ?.let { it.startOffset + it.selectionEnd - composing.length }?.takeIf { it >= 0 }
            ?: compStart.takeIf { it >= 0 }
            ?: run {
                compCursor = null
                return
            }
        val pos = start + at
        compCursorEcho = pos
        ic.setSelection(pos, pos)
    }

    private fun setComposition(text: String, conversions: List<String>, selected: Boolean) {
        val ic = currentInputConnection ?: return
        if (Build.VERSION.SDK_INT >= API_TEXT_SUGGESTION_SELECTED) {
            val attribute = TextAttribute.Builder()
                .setTextConversionSuggestions(conversions.take(CONVERSION_HINTS))
                .setTextSuggestionSelected(selected)
                .build()
            ic.setComposingText(text, 1, attribute)
        } else {
            ic.setComposingText(text, 1)
        }
    }

    /** Forgets the Japanese conversion (main thread). */
    private fun clearJapanese() {
        japaneseReading = ""
        japaneseSegments = emptyList()
        japaneseCandidates = emptyList()
        segmentFocus = null
        currentFormsTarget = null
        focusedFormsTarget = null
    }

    /** Says that this build cannot convert Japanese while Japanese mode has letters, or null. */
    private fun japaneseHint(raw: String): String? =
        if (mode == Mode.JAPANESE && !direct && japaneseUnavailable && raw.isNotEmpty()) getString(R.string.bar_japanese_unavailable) else null

    private val segmentView = androidx.compose.runtime.mutableStateOf<SegmentView?>(null)

    private fun hasHiragana(s: String): Boolean = s.any { it in '\u3040'..'\u309F' }

    private fun hasKana(s: String): Boolean = s.any { it in '\u3040'..'\u30FF' }

    private fun mixedPieceSource(piece: Piece, rawSlice: String): SegmentSource = when (piece.typed) {
        Lang.CHINESE -> SegmentSource.PINYIN
        Lang.ENGLISH -> SegmentSource.ENGLISH
        Lang.JAPANESE -> if (hasKana(rawSlice)) SegmentSource.KANA else SegmentSource.ROMAJI
    }

    private fun mixedChipItems(pieces: List<Piece>, raw: String): List<SegmentChipItem> =
        pieces.map { piece ->
            val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
            SegmentChipItem(
                text = piece.text,
                source = mixedPieceSource(piece, rawSlice),
                locked = piece.locked,
            )
        }

    private fun japaneseChipItems(): List<SegmentChipItem> {
        val source = if (hasKana(composing.toString())) SegmentSource.KANA else SegmentSource.ROMAJI
        return japaneseSegments.map { seg ->
            val surface = seg.candidates.firstOrNull()?.value ?: seg.reading
            SegmentChipItem(text = surface, source = source, locked = seg.pinned)
        }
    }

    private fun cardSubtitle(lang: Lang, sharedZhJa: Boolean, reading: String): String {
        val label = getString(
            when {
                sharedZhJa -> R.string.segment_lang_zh_ja
                lang == Lang.CHINESE -> R.string.segment_lang_zh
                lang == Lang.JAPANESE -> R.string.segment_lang_ja
                else -> R.string.segment_lang_en
            },
        )
        return if (reading.isEmpty() || lang == Lang.ENGLISH) label
        else getString(R.string.segment_card_meta, label, reading)
    }

    private fun groupTitleFor(source: SegmentSource, rawSlice: String): String =
        if (rawSlice.isEmpty()) getString(R.string.segment_group_candidates)
        else getString(
            when (source) {
                SegmentSource.PINYIN -> R.string.segment_group_pinyin
                SegmentSource.ROMAJI -> R.string.segment_group_romaji
                SegmentSource.KANA -> R.string.segment_group_kana
                SegmentSource.ENGLISH -> R.string.segment_group_english
            },
            rawSlice,
        )

    /** Rebuilds what [SegmentPanel] shows from the current Mixed or Japanese conversion. */
    private fun updateSegmentPanel() {
        if (mode == Mode.MIXED) {
            val pieces = mixedPieces()
            if (pieces.isEmpty()) {
                segmentView.value = null
                return
            }
            val raw = composing.toString()
            val chips = mixedChipItems(pieces, raw)
            val focus = mixedFocus?.takeIf { it in pieces.indices }
            val showBadges = settings.mixed.languageTags
            if (focus == null) {
                val sentences = mixedSentences()
                segmentView.value = SegmentView(
                    chips = chips,
                    focus = null,
                    showWholeChip = true,
                    subtitle = "",
                    groupTitle = "",
                    wholeCandidates = sentences.map { it.first },
                    wholeTags = if (!showBadges) emptyList() else sentences.map { (_, i) ->
                        mixedSnapshot?.candidates?.getOrNull(i)?.let { langBadge(it.target, isSharedZhJa(it)) }.orEmpty()
                    },
                    shorter = false,
                    longer = pieces.any { it.locked },
                    shorterLabel = R.string.segment_commit_here,
                    longerLabel = R.string.segment_restore,
                    hasForms = currentFormsTarget != null,
                )
            } else {
                val piece = pieces[focus]
                val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
                val choices = mixedChoices(piece, raw)
                val cards = choices.map { (c, _) ->
                    val reading = c.pieces.joinToString("") { it.reading }
                    SegmentCandidateCard(
                        text = c.text,
                        subtitle = cardSubtitle(c.target, isSharedZhJa(c), reading),
                        selected = c.text == piece.text,
                    )
                }
                segmentView.value = SegmentView(
                    chips = chips,
                    focus = focus,
                    showWholeChip = chips.size > 1,
                    subtitle = if (chips.size > 1) {
                        getString(R.string.segment_subtitle, focus + 1, chips.size, rawSlice)
                    } else {
                        getString(R.string.segment_word_subtitle, rawSlice)
                    },
                    groupTitle = groupTitleFor(mixedPieceSource(piece, rawSlice), rawSlice),
                    wholeCandidates = emptyList(),
                    cards = cards,
                    kanaRaw = mixedKanaRaw(piece, raw),
                    shorter = focus < pieces.size - 1,
                    longer = pieces.any { it.locked },
                    shorterLabel = R.string.segment_commit_here,
                    longerLabel = R.string.segment_restore,
                    hasForms = focusedFormsTarget != null,
                )
            }
            return
        }
        val segments = japaneseSegments
        if (segments.isEmpty()) {
            segmentView.value = null
            return
        }
        val chips = japaneseChipItems()
        val focus = segmentFocus?.takeIf { it in segments.indices }
        if (focus == null) {
            segmentView.value = SegmentView(
                chips = chips,
                focus = null,
                showWholeChip = true,
                subtitle = "",
                groupTitle = "",
                wholeCandidates = japaneseCandidates.map { it.text },
                shorter = false,
                longer = false,
                hasForms = currentFormsTarget != null,
            )
        } else {
            val seg = segments[focus]
            val currentSurface = seg.candidates.firstOrNull()?.value ?: seg.reading
            val rawSlice = if (segments.size == 1 && composing.isNotEmpty()) composing.toString() else seg.reading
            val source = if (hasKana(rawSlice)) SegmentSource.KANA else SegmentSource.ROMAJI
            val segCands = Candidates.segment(seg)
            segmentView.value = SegmentView(
                chips = chips,
                focus = focus,
                showWholeChip = chips.size > 1,
                subtitle = if (chips.size > 1) {
                    getString(R.string.segment_subtitle, focus + 1, chips.size, rawSlice)
                } else {
                    getString(R.string.segment_word_subtitle, rawSlice)
                },
                groupTitle = groupTitleFor(source, rawSlice),
                wholeCandidates = emptyList(),
                cards = segCands.map { c ->
                    val r = c.reading.ifEmpty { seg.reading }
                    SegmentCandidateCard(
                        text = c.text,
                        subtitle = cardSubtitle(Lang.JAPANESE, false, r),
                        selected = c.text == currentSurface,
                    )
                },
                kanaRaw = japaneseKanaRaw(seg),
                shorter = Candidates.resize(segments, focus, -1) != null,
                longer = Candidates.resize(segments, focus, 1) != null,
                hasForms = focusedFormsTarget != null,
            )
        }
    }

    /** Opens [SegmentPanel] in the keyboard's place, optionally focusing segment/word [initialFocus]. */
    private fun showSegments(initialFocus: Int? = null) {
        val height = keyboard.keysHeight
        val panel = segmentPanel ?: ComposeView(this).also { view ->
            segmentPanel = view
            view.setContent {
                SegmentPanel(
                    view = segmentView,
                    onFocus = ::focusSegment,
                    onPick = ::pickSegment,
                    onPickKana = ::pickSegmentKana,
                    onResize = ::resizeSegment,
                    onBack = ::showKeyboard,
                    onLongPick = ::showSegmentDetails,
                    onForms = ::openSegmentForms,
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        if (mode == Mode.MIXED) {
            segmentFocus = null
            val focus = initialFocus?.takeIf { it in mixedPieces().indices }
            if (focus != null) {
                focusSegment(focus)
            } else {
                mixedFocus = null
                mixedSpan = null
                mixedFocusHira = ""
                focusedFormsTarget = null
                updateSegmentPanel()
            }
        } else {
            focusSegment(initialFocus?.takeIf { it in japaneseSegments.indices })
        }
        updateHeaderVisibility()
    }

    /**
     * Chooses the segment the panel lists candidates for (null for the whole sentence). In Mixed
     * mode it asks the engine for that piece's readings in every language and resolves fallback
     * hiragana via Mozc when needed.
     */
    private fun focusSegment(index: Int?) {
        clearDetails()
        mixedFocusHira = ""
        focusedFormsTarget = null
        if (mode != Mode.MIXED) {
            segmentFocus = index
            updateSegmentPanel()
            val seg = index?.let(japaneseSegments::getOrNull) ?: return
            val segSurface = seg.candidates.firstOrNull()?.value ?: seg.reading
            val segReading = seg.reading
            val typed = composing.toString()
            engine.post {
                val target = if (segReading.isNotEmpty() || Inflection.lexical(segSurface, segReading) != null) {
                    Inflection.extractTarget(listOf(segSurface to segReading), ::describeWord)
                } else null
                main.post {
                    if (composing.toString() != typed || segmentFocus != index || mode != Mode.JAPANESE) return@post
                    focusedFormsTarget = target
                    updateSegmentPanel()
                }
            }
            return
        }
        mixedFocus = index
        mixedSpan = null
        updateSegmentPanel()
        val piece = mixedPieces().getOrNull(index ?: return) ?: return
        val raw = composing.toString()
        val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
        val touches = taps.toList()
        val options = mixedOptions()
        val incog = incognito || sensitive
        engine.post {
            attachMixed()
            val span = mixed.alternatives(raw, touches, options, piece.begin, piece.end)
            val alreadyHasKana = hasHiragana(piece.reading) || span?.candidates.orEmpty().any { c ->
                c.target == Lang.JAPANESE && hasHiragana(c.pieces.joinToString("") { it.reading })
            }
            val fallbackHira = if (!alreadyHasKana && rawSlice.isNotEmpty() && rawSlice.all { it.isLetter() && it.code < LATIN_END }) {
                mozc?.sessionConvert(rawSlice, incog)
                    ?.joinToString("") { it.reading }
                    .orEmpty()
                    .takeIf { s -> s.isNotEmpty() && s.all { c -> c in '\u3040'..'\u309F' || c == 'ー' } }
                    .orEmpty()
            } else ""
            val pieceReading = when {
                hasHiragana(piece.reading) -> piece.reading
                fallbackHira.isNotEmpty() -> fallbackHira
                hasHiragana(piece.text) && piece.text.all { it in '\u3040'..'\u309F' || it == 'ー' } -> piece.text
                else -> span?.candidates.orEmpty()
                    .firstOrNull { it.target == Lang.JAPANESE && hasHiragana(it.pieces.joinToString("") { p -> p.reading }) }
                    ?.pieces?.joinToString("") { it.reading }.orEmpty()
            }
            val segTarget = if (pieceReading.isNotEmpty() || Inflection.lexical(piece.text, piece.reading) != null) {
                Inflection.extractTarget(listOf(piece.text to pieceReading), ::describeWord)
            } else null
            main.post {
                if (composing.toString() != raw || mixedFocus != index || mode != Mode.MIXED) return@post
                mixedSpan = span
                mixedFocusHira = fallbackHira
                focusedFormsTarget = segTarget
                updateSegmentPanel()
            }
        }
    }

    /**
     * Lists the engine candidate cards for [piece] of [raw], drawable by the keyboard font.
     */
    private fun mixedChoices(
        piece: Piece,
        @Suppress("UNUSED_PARAMETER") raw: String,
    ): List<Pair<SnapshotCandidate, Int>> {
        val rawList = mixedSpan?.candidates.orEmpty().mapIndexed { i, c -> c to i }.distinctBy { it.first.text }
        val allowed = Candidates.drawable(rawList.map { it.first.text to it.second }, ::canDraw)
            .mapTo(HashSet()) { it.second }
        val filtered = rawList.filter { it.second in allowed }
        if (filtered.isEmpty()) return filtered
        val selectedAt = filtered.indexOfFirst { it.first.text == piece.text }.coerceAtLeast(0)
        val first = filtered[selectedAt]
        val second = filtered.firstOrNull { it.second != first.second && it.first.target != first.first.target }
        return buildList(filtered.size) {
            add(first)
            if (second != null) add(second)
            for (item in filtered) {
                if (item.second != first.second && item.second != second?.second) add(item)
            }
        }
    }

    /** Lists hiragana, katakana, and original-letters pills for focused Mixed [piece]. */
    private fun mixedKanaRaw(piece: Piece, raw: String): List<SegmentKanaOption> {
        val rawSlice = raw.substring(piece.begin.coerceAtMost(raw.length), piece.end.coerceAtMost(raw.length))
        val spanCands = mixedSpan?.candidates.orEmpty()
        val hira = piece.reading.takeIf(::hasHiragana)
            ?: spanCands.firstOrNull { it.target == Lang.JAPANESE }?.pieces?.joinToString("") { it.reading }?.takeIf(::hasHiragana)
            ?: mixedFocusHira.takeIf(::hasHiragana)
            ?: ""
        val kata = if (hira.isNotEmpty()) Candidates.katakana(hira).takeIf { it != hira } else null
        val out = ArrayList<SegmentKanaOption>(3)
        val seen = HashSet<String>()
        if (hira.isNotEmpty() && hira.codePoints().allMatch(::canDraw) && seen.add(hira)) {
            out += SegmentKanaOption(text = hira, reading = hira, asTyped = false)
        }
        if (!kata.isNullOrEmpty() && kata.codePoints().allMatch(::canDraw) && seen.add(kata)) {
            out += SegmentKanaOption(text = kata, reading = hira, asTyped = false)
        }
        if (rawSlice.isNotEmpty() && rawSlice.codePoints().allMatch(::canDraw) && seen.add(rawSlice)) {
            out += SegmentKanaOption(text = rawSlice, reading = "", asTyped = true)
        }
        return out
    }

    /** Lists hiragana, katakana, and raw romaji pills for focused Japanese [segment]. */
    private fun japaneseKanaRaw(segment: Mozc.Segment): List<SegmentKanaOption> {
        val hira = segment.reading
        val kata = Candidates.katakana(hira).takeIf { it != hira }
        val raw = composing.toString()
        val out = ArrayList<SegmentKanaOption>(3)
        val seen = HashSet<String>()
        if (hira.isNotEmpty() && seen.add(hira)) out += SegmentKanaOption(text = hira, reading = hira, asTyped = false)
        if (!kata.isNullOrEmpty() && seen.add(kata)) out += SegmentKanaOption(text = kata, reading = hira, asTyped = false)
        if (japaneseSegments.size == 1 && raw.isNotEmpty() && raw.all { it.code < LATIN_END } && seen.add(raw)) {
            out += SegmentKanaOption(text = raw, reading = hira, asTyped = true)
        }
        return out
    }

    /**
     * Lists the whole-sentence candidates of the Mixed segment panel: the snapshot's, each with
     * its index there, without those the font cannot draw (A11).
     */
    private fun mixedSentences(): List<Pair<String, Int>> =
        Candidates.drawable(mixedSnapshot?.candidates.orEmpty().mapIndexed { i, c -> c.text to i }, ::canDraw)

    /**
     * Chooses candidate [index] of the Mixed segment panel: for the whole sentence it commits;
     * for a piece it locks the piece to that candidate, and the engine converts the rest around it.
     */
    private fun pickMixedPiece(index: Int) {
        val focus = mixedFocus
        if (focus == null) {
            val (text, at) = mixedSentences().getOrNull(index) ?: return
            if (mixedSnapshot?.input != composing.toString()) return
            val prefix = mixedSnapshot?.candidates?.getOrNull(at)?.let { !it.sentence && it.pieces.isNotEmpty() } == true
            if (!prefix) showKeyboard()
            return commitMixed(at, text, weight = Choice.tapped(index))
        }
        val span = mixedSpan ?: return
        val piece = mixedPieces().getOrNull(focus) ?: return
        val choice = mixedChoices(piece, composing.toString()).getOrNull(index)?.second ?: return
        mixedFocus = null
        askMixed({ _, _, _ -> mixed.lock(span, choice) }) { snapshot, raw ->
            // The next piece starts where the chosen one ended, in the new answer's pieces.
            val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
            if (next >= 0) mixedFocus = next else showKeyboard()
            raw
        }
    }

    /** Chooses kana or raw-letters pill [index] inside [SegmentPanel]. */
    private fun pickSegmentKana(index: Int) {
        clearDetails()
        if (mode == Mode.MIXED) {
            val focus = mixedFocus ?: return
            val piece = mixedPieces().getOrNull(focus) ?: return
            val rawStr = composing.toString()
            val opt = mixedKanaRaw(piece, rawStr).getOrNull(index) ?: return
            val span = mixedSpan
            mixedFocus = null
            if (opt.asTyped && span != null) {
                askMixed({ _, _, _ -> mixed.lock(span, Core.AS_TYPED) }) { snapshot, raw ->
                    val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
                    if (next >= 0) mixedFocus = next else showKeyboard()
                    raw
                }
            } else {
                askMixed({ raw, touches, options ->
                    mixed.lockText(
                        raw,
                        touches,
                        options,
                        piece.begin,
                        piece.end,
                        opt.text,
                        opt.reading,
                        if (opt.asTyped) Lang.ENGLISH else Lang.JAPANESE,
                    )
                }) { snapshot, raw ->
                    val next = snapshot.candidates.firstOrNull()?.pieces.orEmpty().indexOfFirst { it.begin >= piece.end }
                    if (next >= 0) mixedFocus = next else showKeyboard()
                    raw
                }
            }
            return
        }
        val focus = segmentFocus ?: return
        val seg = japaneseSegments.getOrNull(focus) ?: return
        val opt = japaneseKanaRaw(seg).getOrNull(index) ?: return
        if (focus == japaneseSegments.lastIndex) showKeyboard()
        reconvert(Candidates.pick(japaneseSegments, focus, opt.text) ?: return, focus + 1)
    }

    /**
     * Commits the best Mixed candidate's pieces up to the chosen one; the rest stays composed
     * with its locked pieces, and typing goes on after it (PLAN §5.6). The panel stays open on
     * the rest (checklist 8.8).
     */
    private fun commitMixedPrefix() {
        val piece = mixedPieces().getOrNull(mixedFocus ?: return) ?: return
        mixedFocus = null
        askMixed({ raw, touches, options -> mixed.commitPrefix(raw, touches, options, piece.end) }) { snapshot, _ ->
            if (snapshot.commit.isNotEmpty()) {
                val ic = currentInputConnection ?: return@askMixed null
                ic.beginBatchEdit() // one edit, as in undoMixed
                ic.commitText(snapshot.commit, 1)
                val rest = snapshot.input
                val kept = taps.takeLast(rest.length)
                composing.setLength(0)
                composing.append(rest)
                taps.clear()
                taps += kept
                repeat(rest.length - kept.size) { taps += null }
                ic.setComposingText(composing, 1)
                ic.endBatchEdit()
                previousWord = null
            }
            composing.toString()
        }
    }

    /**
     * Chooses candidate [index] in the segment panel: for the whole sentence it commits like the
     * candidate bar; for a segment it pins that segment and converts the rest again around it.
     * Side effects: the whole sentence brings the keys back (A1); a segment keeps the panel open
     * on the next segment, and the last segment brings the keys back (C6).
     */
    private fun pickSegment(index: Int) {
        clearDetails()
        if (mode == Mode.MIXED) return pickMixedPiece(index)
        val focus = segmentFocus ?: return run { showKeyboard(); pick(index) }
        val segment = japaneseSegments.getOrNull(focus) ?: return
        val surface = Candidates.segment(segment).getOrNull(index)?.text ?: return
        if (focus == japaneseSegments.lastIndex) showKeyboard()
        reconvert(Candidates.pick(japaneseSegments, focus, surface) ?: return, focus + 1)
    }

    /** Shrinks (−1) or grows (+1) the segment being edited by one character and converts again. */
    private fun resizeSegment(delta: Int) {
        if (mode == Mode.MIXED) return if (delta < 0) commitMixedPrefix() else askMixed({ raw, touches, options -> mixed.restore(raw, touches, options) })
        val focus = segmentFocus ?: return
        reconvert(Candidates.resize(japaneseSegments, focus, delta) ?: return, focus)
    }

    /**
     * Converts [spans] with Mozc on the engine thread and shows the result, with segment [focus]
     * (clamped to the result) chosen in the segment panel.
     */
    private fun reconvert(spans: List<Mozc.Span>, focus: Int) {
        val incognito = incognito || sensitive
        val typed = composing.toString()
        val gen = ++generation
        engine.post {
            val segments = mozc?.pinnedConvert(spans, incognito).orEmpty()
            val formsTarget = if (segments.isNotEmpty()) japaneseTargetOnEngine(segments) else null
            main.post {
                if (segments.isEmpty() || !takes(gen, 1)) return@post
                val newFocus = focus.coerceIn(0, segments.size - 1)
                segmentFocus = newFocus
                showJapanese(segments, emptyList(), typed, formsTarget = formsTarget)
                if (panelHost.getChildAt(0) === segmentPanel) focusSegment(newFocus)
            }
        }
    }

    /**
     * Switches to mode [to], keeping an open composition (PLAN §2.3): its letters move to the new
     * mode's engine uncommitted, so "nihao" typed in Chinese becomes にはお in Japanese and the
     * letters in English. A Mixed composition leaves its spaces and apostrophes behind.
     * Inputs: [downTime] is the touch that chose the mode (0 for none), for [Probe].
     * Side effects: replaces the composing text in the field; segment choices and the English tap
     * positions of the old mode are dropped. When librime is not open, letters moving into Chinese
     * are committed as typed.
     */
    private fun switchMode(to: Mode, downTime: Long) {
        val fromRime = usesRime
        if (mode == Mode.MIXED && to != Mode.MIXED && composing.isNotEmpty()) {
            // The boundary marks of a Mixed composition mean nothing to the other engines.
            val letters = composing.filter { it != ' ' && it != '\'' }
            composing.clear().append(letters)
            taps.clear()
            repeat(letters.length) { taps += null }
        }
        previousWord = null
        mode = to
        main.post(::checkLook)
        val ic = currentInputConnection
        when {
            direct || ic == null -> Unit
            fromRime && !usesRime && chinesePreedit.isNotEmpty() -> {
                val letters = chineseInput.filter { it in 'a'..'z' || it in 'A'..'Z' }
                clearChinese()
                rimeIndexes = emptyList()
                composing.clear().append(letters)
                taps.clear()
                repeat(letters.length) { taps += null }
                if (letters.isEmpty()) ic.commitText("", 1) else ic.setComposingText(composing, 1)
            }
            !fromRime && usesRime && composing.isNotEmpty() -> {
                val letters = composing.toString().lowercase()
                composing.clear()
                taps.clear()
                clearJapanese()
                rimeAsked++
                val here = around.takeIf { aroundSerial == fieldSerial }
                engine.post {
                    rimeAround = here
                    val state = if (rimeReady) {
                        Rime.clear()
                        rimeState(Rime.setInput(letters))
                    } else {
                        rimeState(false)
                    }
                    main.post {
                        if (state.preedit.isEmpty()) currentInputConnection?.commitText(letters, 1)
                        applyChinese(state, 0)
                        refresh(0)
                    }
                }
            }
            !usesRime && composing.isNotEmpty() -> {
                // English and Japanese keep the romaji; the field shows the letters again until
                // the new mode's engine answers.
                clearJapanese()
                ic.setComposingText(composing, 1)
            }
        }
        shiftState.cancelDoubleTap()
        updateAutoCaps()
        refresh(downTime)
    }

    /**
     * Fixes the current mode for the current app (the quick panel's switch), or releases it when
     * [on] is false; nothing is kept where the field may not leave a trace.
     */
    private fun pinHere(on: Boolean) {
        val app = currentInputEditorInfo?.packageName ?: return
        if (!appConfigurable) return showNotice(getString(R.string.pin_not_here))
        val pin = if (on) mode else null
        pinnedHere.value = pin
        memory()?.update { m -> m.withApp(app) { it.copy(pinned = pin) } }
    }

    /**
     * Whether the composition lives in librime's session: Chinese mode only. Mixed mode keeps its
     * letters in [composing] and converts them through the coordinator ([MixedEngine]), which
     * borrows the same session between keys.
     */
    private val usesRime get() = mode == Mode.CHINESE

    /**
     * Whether this field may leave a trace: the per-app mode and script, emoji recents. False in
     * incognito mode and in sensitive and direct fields.
     */
    private val remembers get() = !direct && !sensitive && !incognito

    /**
     * Whether nothing may be learned or recorded here: incognito mode, or the person turned off
     * learning for the current app (PLAN §10.10).
     */
    private val incognito get() = settings.incognito || appSettings.value.incognito

    /**
     * Whether the current app's own settings (a fixed mode, its script, no learning, code) may be
     * kept: not in sensitive or direct fields and not in incognito mode. An app with learning
     * turned off keeps them, so that switch can be turned back on.
     */
    private val appConfigurable get() = !direct && !sensitive && !settings.incognito && !locked

    /**
     * Changes the person's settings for the current app from the More panel (PLAN §10.10) and
     * applies them at once: no learning re-applies the engines' learning; code makes the current
     * ordinary text field a code field.
     * Side effects: writes `files/keyboard/memory.json`; nothing where [appConfigurable] is false.
     */
    private fun setForApp(change: (AppMemory) -> AppMemory) {
        val app = currentInputEditorInfo?.packageName ?: return
        if (!appConfigurable) return showNotice(getString(R.string.pin_not_here))
        val next = change(appSettings.value)
        appSettings.value = next
        if (next.incognito) forgetWordContext()
        memory()?.update { m -> m.withApp(app) { change(it) } }
        currentInputEditorInfo?.let { field = appField(Fields.of(it.inputType, it.hintText ?: it.label)) }
        applyEngineSettings()
        refresh(0)
    }

    /** Returns [field] as the current app's settings make it: an ordinary text field is code there when its code switch is on. */
    private fun appField(field: Field) = if (appSettings.value.code && field == Field.TEXT) Field.CODE else field

    /**
     * Finds emoji for what is being typed (English words, pinyin, romaji; CLDR keywords), when
     * emoji suggestions are on and the field is not sensitive.
     * Returns: up to nine emoji, best first, for a whole emoji word, else up to three.
     */
    private fun emojiFor(typed: String): List<String> =
        if (direct || !settings.mixed.cross.emoji) emptyList() else Candidates.emoji(emojiIndex, typed, emojiMappings())

    /** Main thread: the person's word → emoji mappings, parsed once per change of the setting. */
    private var mappings: Pair<String, Map<String, List<String>>> = "" to emptyMap()

    /** Returns the parsed `emoji.mappings` (PLAN §10.6), parsing again only when the text changed. */
    private fun emojiMappings(): Map<String, List<String>> {
        val text = settings.emojiMappings
        if (mappings.first != text) mappings = text to EmojiExtras.parseMappings(text)
        return mappings.second
    }

    /**
     * Whether [typed] is a whole emoji word ([Candidates.emojiWhole]) whose best emoji is shown
     * early (`mixed.emoji_eager`); the caller already has its emoji.
     */
    private fun emojiWhole(typed: String) = settings.mixed.emojiEager && Candidates.emojiWhole(emojiIndex, typed, emojiMappings())

    /**
     * Puts the emoji for [typed] into [list] where the emoji weight places them (the best one
     * after the three most likely words when [typed] is a whole emoji word), marking them.
     */
    private fun withEmoji(list: List<String>, typed: String): List<String> {
        val emoji = emojiFor(typed)
        emojiShown = emoji.toSet()
        return Candidates.withEmoji(list, emoji, Candidates.emojiPosition(settings.mixed.weightEmoji), emoji.isNotEmpty() && emojiWhole(typed))
    }

    /** Says why Chinese mode cannot convert yet (dictionary being prepared or failed), or null. */
    private fun chineseHint(): String? {
        if (!(usesRime || mode == Mode.MIXED) || direct || rimeOpen) return null
        return when (RimeFiles(this).readStatus()) {
            is RimeFiles.Status.Failed -> getString(R.string.bar_rime_failed)
            else -> getString(R.string.bar_rime_preparing)
        }
    }

    /**
     * Asks the engine thread for English suggestions and shows them if still current.
     * Notes: the letters' tap positions go along when every letter has one, so the engine weighs
     * a tap near a neighbouring key (key correction, PLAN §9.7); otherwise each letter counts as
     * a tap on its key's centre.
     */
    private fun suggestEnglish(typed: String, previous: String?, gen: Int) {
        val points = taps.takeIf { it.size == typed.length && it.all { p -> p != null } }?.map { it!! }
        val xs = points?.map { it.first }?.toIntArray()
        val ys = points?.map { it.second }?.toIntArray()
        engine.post {
            val started = SystemClock.uptimeMillis()
            val words = english?.suggestions(typed, xs, ys, previous)?.map { it.word }.orEmpty()
            val work = SystemClock.uptimeMillis() - started
            main.post {
                Probe.engineWork.add(work)
                if (!takes(gen, 1)) return@post
                candidates = withEmoji(Candidates.english(typed, words), typed)
                candidateBar.show(candidates, 0)
                shownCandidates.value = candidates
            }
        }
    }

    /** Main thread: the emoji search's query while the keys type into it (PLAN §8.6), or null. */
    private var emojiSearch: StringBuilder? = null

    /** The search typed on the keys is the clipboard's, not the emoji's ([startClipSearch]). */
    private var clipSearch = false
    /** The clips the clipboard search found, whole, in the order the bar shows their previews. */
    private var clipFound: List<String> = emptyList()

    /**
     * Starts the clipboard search (the clipboard panel's search button): the keys come back and
     * type the words, the candidate bar lists the text clips that hold them, newest first, and
     * choosing one pastes it whole.
     */
    private fun startClipSearch() {
        clipSearch = true
        startSearch()
    }

    /** The text clips that hold every word of [query] (any case), newest first, at most [CLIP_RESULTS]. */
    private fun clipMatches(query: String): List<String> {
        val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
        return history.items.value.asSequence().filter { !it.isImage }.map { it.text }
            .filter { t -> val low = t.lowercase(); words.all { it in low } }.distinct().take(CLIP_RESULTS).toList()
    }

    /**
     * Starts the emoji search (the emoji panel's Search tab): the letter keys come back and type
     * into the query shown in the candidate bar, never into the field.
     */
    private fun startSearch() {
        emojiSearch = StringBuilder()
        symbols = false
        shiftState.reset()
        showKeyboard()
        refresh(0)
    }

    /**
     * Handles a key while the emoji search is open: letters, digits and space extend [query],
     * backspace shortens it (and leaves the search when it is empty), Enter sends the first
     * result, the Emoji key returns to the panel and choosing a mode leaves the search.
     * Returns: true when the key was the search's; false lets page and Shift keys work as usual.
     */
    private fun searchKey(action: KeyAction, query: StringBuilder): Boolean {
        when (action) {
            is KeyAction.Text -> query.append(action.text.lowercase()).also { shiftState.consumeOnce() }
            KeyAction.Space -> if (query.isNotEmpty() && query.last() != ' ') query.append(' ')
            KeyAction.Backspace -> if (query.isEmpty()) return true.also { leaveSearch(toPanel = true) } else query.setLength(query.length - 1)
            KeyAction.Enter -> return true.also { if (candidates.isNotEmpty()) pickFound(0) else leaveSearch(toPanel = false) }
            KeyAction.Emoji -> return true.also { leaveSearch(toPanel = true) }
            is KeyAction.SetMode -> {
                leaveSearch(toPanel = false)
                return false
            }
            is KeyAction.MoveCursor, is KeyAction.MoveLine, is KeyAction.DeleteWords -> Unit
            else -> return false
        }
        refresh(0)
        return true
    }

    /** Sends search result [index] to the field and leaves the search, counting it as used. */
    private fun pickFound(index: Int) {
        if (clipSearch) {
            val text = clipFound.getOrNull(index) ?: return
            currentInputConnection?.commitText(text, 1)
            quickPaste.done()
            leaveSearch(toPanel = false)
            return
        }
        val emoji = candidates.getOrNull(index) ?: return
        currentInputConnection?.commitText(emoji, 1)
        suppressQuickPasteInField(onlyWhenShown = false)
        if (!locked && remembers) memory()?.update { it.copy(emoji = it.emoji.sent(emoji)) }
        leaveSearch(toPanel = false)
    }

    /** Leaves the emoji search, back to the emoji panel ([toPanel]) or to the keys. */
    private fun leaveSearch(toPanel: Boolean) {
        emojiSearch = null
        candidateBar.search = null
        candidates = emptyList()
        val clips = clipSearch
        clipSearch = false
        clipFound = emptyList()
        if (toPanel) if (clips) showClipboard() else showEmoji()
        refresh(0)
    }

    private fun showKeyboard() {
        popupOverlayActive = false
        clearDetails()
        // A syllable's words were the page's; back on the keys the whole composition counts.
        syllableSpan = null
        syllableSpanIndexes = emptyList()
        syllableActive.value = null
        syncActiveTool()
        if (!::panelHost.isInitialized || panelHost.getChildAt(0) === keyboard) return
        panelHost.removeAllViews()
        panelHost.addView(keyboard)
        updateQuickStrip()
    }

    /** Whether the voice panel is in the keys' place. */
    private val voiceOpen get() = voicePanel != null && ::panelHost.isInitialized && panelHost.getChildAt(0) === voicePanel

    /**
     * Opens the handwriting panel in the keys' place (PLAN §12), in Japanese in Japanese mode and
     * in the Chinese of the person's script otherwise.
     * Notes: not in direct fields (passwords, addresses), which take typed characters only; the
     * composition is committed first. Recognized text is committed as written and learns nothing.
     */
    private fun showHandwriting() {
        val info = currentInputEditorInfo ?: return
        if (Fields.direct(info.inputType, settings.urlEnglish)) return showNotice(getString(R.string.hw_off_here))
        commitComposition()
        refresh(0)
        val script = appScript ?: settings.chineseScript
        val height = keyboard.keysHeight
        val panel = ComposeView(this).apply {
            tag = Tool.HANDWRITING
            setContent {
                HandwritingPanel(
                    start = InkLang.forMode(mode, script),
                    chinese = InkLang.chinese(script),
                    before = { currentInputConnection?.getTextBeforeCursor(InkRecognizer.PRE_CONTEXT, 0)?.toString().orEmpty() },
                    onText = {
                        currentInputConnection?.commitText(it, 1)
                        suppressQuickPasteInField(onlyWhenShown = false)
                    },
                    onSpace = { currentInputConnection?.commitText(" ", 1) },
                    onBackspace = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
                    onBack = ::showKeyboard,
                    onDownloaded = { inkModels = null },
                    onEnter = ::editorEnter,
                    onCandidates = { words, pick ->
                        val next = if (words.isEmpty()) null else Ink(words, pick)
                        if (next != null || ink != null) {
                            ink = next
                            refresh(0)
                        }
                    },
                )
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /** 手写识别出的候选词，和点中一个时要做的事。 */
    private class Ink(val words: List<String>, val pick: (Int) -> Unit)

    /** 候选栏正在显示的手写候选。没有笔迹或面板已离开时为空。 */
    private var ink: Ink? = null

    /** The voice panel while it is shown; leaving it closes the recognizer and the microphone. */
    private var voicePanel: ComposeView? = null

    /**
     * Opens the voice typing panel in the keys' place (PLAN §12), in the mode's language.
     * Notes: not in direct or sensitive fields or in incognito mode; the composition is committed
     * first. Final results are committed as heard and learn nothing.
     */
    private fun showVoice(listen: Boolean = false) {
        val info = currentInputEditorInfo ?: return
        if (Fields.direct(info.inputType, settings.urlEnglish) || sensitive || incognito) return showNotice(getString(R.string.voice_off_here))
        commitComposition()
        refresh(0)
        val script = appScript ?: settings.chineseScript
        val height = keyboard.keysHeight
        val panel = ComposeView(this).apply {
            tag = Tool.VOICE
            setContent {
                VoicePanel(
                    start = VoiceLang.forMode(mode, script),
                    chinese = VoiceLang.chinese(script),
                    listenAtOnce = listen,
                    onReady = {
                        // 真正开始聆听时只提示一次，震动与提示音分开控制。
                        if (settings.feel.haptics && !keyboard.voiceReady()) {
                            candidateBar.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        }
                        if (settings.feel.voiceChime) keySound?.chime()
                    },
                    onAskPermission = {
                        startActivity(Intent(this@KotomoService, VoicePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    onText = ::commitVoice,
                    onBack = ::showKeyboard,
                    onPunctuation = { mark ->
                        currentInputConnection?.commitText(mark, 1)
                        voicePieces.add(VoicePiece(mark, done = true))
                    },
                    onEnter = {
                        voicePieces.clear()
                        editorEnter()
                    },
                    onDelete = {
                        voicePieces.clear()
                        currentInputConnection?.let { if (!punctuation.backspace(it)) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
                    },
                    fixing = voiceFixing.value > 0,
                )
            }
        }
        voicePanel = panel
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    /**
     * Commits what voice typing heard; Latin words after a Latin word get a space between. With
     * the online model connected for it (`ai.remote.voice`), the text is then sent to be fixed
     * ([VoiceFix]) and the fix replaces it when it comes back, if it is still there as written.
     */
    private fun commitVoice(text: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(VoiceFix.CONTEXT, 0)?.toString().orEmpty()
        fun latin(c: Char) = c.isLetterOrDigit() && c.code < LATIN_END
        val shown = if (before.isNotEmpty() && latin(before.last()) && latin(text.first())) " $text" else text
        ic.commitText(shown, 1)
        suppressQuickPasteInField(onlyWhenShown = false)
        val piece = VoicePiece(shown, done = true)
        voicePieces.add(piece)
        val r = settings.ai.remote
        if (!r.voice || translating != null || incognito || sensitive || text.count { it.isLetterOrDigit() } < 2) return
        val endpoint = com.yuanzhe.kotomo.ai.RemoteChat.endpoint(this, r.baseUrl, r.model) ?: return
        piece.done = false
        val serial = voiceSerial
        val messages = VoiceFix.messages(before, text)
        voiceFixing.value++
        voiceFixer.execute {
            val answer = runCatching {
                com.yuanzhe.kotomo.ai.RemoteChat.complete(endpoint, messages, 0f, VoiceFix.maxTokens(text), timeoutMs = VoiceFix.TIMEOUT_MS) { serial != voiceSerial }
            }.getOrNull()
            main.post {
                voiceFixing.value = (voiceFixing.value - 1).coerceAtLeast(0)
                piece.done = true
                val fixed = answer?.let { VoiceFix.accept(text, it) }
                val at = voicePieces.indexOf(piece)
                val ic2 = currentInputConnection
                if (fixed != null && serial == voiceSerial && at >= 0 && translating == null && ic2 != null) {
                    val pieces = voicePieces.map { it.text }
                    val tail = pieces.subList(at, pieces.size).sumOf { it.length }
                    val now = ic2.getTextBeforeCursor(tail, 0)?.toString().orEmpty()
                    VoiceFix.rewrite(now, pieces, at, fixed)?.let { (delete, write) ->
                        ic2.beginBatchEdit()
                        ic2.deleteSurroundingText(delete, 0)
                        ic2.commitText(write, 1)
                        ic2.endBatchEdit()
                        piece.text = shown.takeWhile { it == ' ' } + fixed
                    }
                }
                // What is settled from the start no longer needs to be followed.
                while (voicePieces.firstOrNull()?.done == true) voicePieces.removeAt(0)
            }
        }
    }

    /** One text voice typing put in the field, followed while its fix may still come back. */
    private class VoicePiece(var text: String, var done: Boolean)
    /** Main thread: what voice typing put before the cursor, oldest first, while fixes are out. */
    private val voicePieces = ArrayList<VoicePiece>()
    /** Changes when the field does, so a fix for another field is dropped. */
    @Volatile private var voiceSerial = 0
    /** How many fixes are out (the voice panel says so). */
    private val voiceFixing = androidx.compose.runtime.mutableIntStateOf(0)
    private val voiceFixer = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "kotomo-voice-fix") }

    /** The handwriting models on the device, as last asked in this process; null before the first stylus session. */
    private var inkModels: Set<InkLang>? = null
    private var inkCheck: Job? = null
    private var stylusRecognizer: InkRecognizer? = null
    private val stylusInk = StylusInk()
    private var stylusView: StylusInkView? = null
    private val stylusIdle = Runnable { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) recognizeStylus() }

    /** The language stylus writing is read in: as the handwriting panel opens ([InkLang.forMode]). */
    private fun stylusLang() = InkLang.forMode(mode, appScript ?: settings.chineseScript)

    private fun inkRecognizer() = stylusRecognizer ?: InkRecognizer().also { stylusRecognizer = it }

    /** Puts the view that draws the pen's strokes into the system's handwriting window (Android 14+). */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onPrepareStylusHandwriting() {
        val view = StylusInkView(this, stylusInk, KeyboardColors.color(this, R.color.kb_accent))
        stylusView = view
        stylusHandwritingWindow?.setContentView(view)
    }

    /**
     * Accepts stylus handwriting in a field (PLAN §12, Android 14 and later: "write in any field").
     * Returns: false in direct fields and when the language's model is known to be missing.
     * Notes: main thread. Which models are here is asked once per process, at the first session,
     * so ML Kit starts only for someone who writes with a stylus.
     */
    override fun onStartStylusHandwriting(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (Fields.direct(info.inputType, settings.urlEnglish)) return false
        val models = inkModels
        if (models != null && stylusLang() !in models) return false
        if (models == null && inkCheck == null) {
            inkCheck = lifecycleScope.launch {
                inkModels = runCatching { inkRecognizer().downloaded() }.getOrDefault(emptySet())
                inkCheck = null
            }
        }
        commitComposition()
        stylusInk.clear()
        return true
    }

    /** Collects the pen's strokes; recognition follows a short pause after the pen lifts. */
    override fun onStylusHandwritingMotionEvent(motionEvent: MotionEvent) {
        if (motionEvent.actionMasked == MotionEvent.ACTION_DOWN) main.removeCallbacks(stylusIdle)
        if (stylusInk.add(motionEvent)) main.postDelayed(stylusIdle, settings.inkPauseMs.toLong())
        stylusView?.invalidate()
    }

    /**
     * Reads what the pen wrote and commits the best candidate, then ends the session.
     * Side effects: commits text; without the model, says where to download it.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun recognizeStylus() {
        val strokes = stylusInk.strokes.toList()
        val view = stylusView
        lifecycleScope.launch {
            inkCheck?.join()
            val lang = stylusLang()
            val here = inkModels?.contains(lang) == true
            if (!here && strokes.isNotEmpty()) Toast.makeText(this@KotomoService, R.string.hw_stylus_needs_model, Toast.LENGTH_LONG).show()
            val text = if (here && strokes.isNotEmpty()) {
                val before = currentInputConnection?.getTextBeforeCursor(InkRecognizer.PRE_CONTEXT, 0)?.toString().orEmpty()
                runCatching { inkRecognizer().recognize(lang, strokes, view?.width?.toFloat() ?: 0f, view?.height?.toFloat() ?: 0f, before) }.getOrNull()?.firstOrNull()
            } else {
                null
            }
            text?.let { currentInputConnection?.commitText(it, 1) }
            finishStylusHandwriting()
        }
    }

    override fun onFinishStylusHandwriting() {
        main.removeCallbacks(stylusIdle)
        stylusInk.clear()
        stylusView?.invalidate()
    }

    private fun showEmoji() {
        val height = keyboard.keysHeight
        val panel = emojiPanel ?: ComposeView(this).also { view ->
            emojiPanel = view
            view.tag = Tool.EMOJI
            val attachedAt = SystemClock.uptimeMillis()
            view.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
                override fun onDraw() {
                    if (Probe.composeFirstFrameMs == null) Probe.composeFirstFrameMs = SystemClock.uptimeMillis() - attachedAt
                    view.post { view.viewTreeObserver.removeOnDrawListener(this) }
                }
            })
            view.setContent {
                // Favorites and combinations follow the settings while the panel is open (PLAN §10.6).
                val s by store.flow.collectAsState()
                val lists = androidx.compose.runtime.remember(s.emojiFavorites, s.emojiCombos) {
                    EmojiLists(EmojiExtras.parseFavorites(s.emojiFavorites), EmojiExtras.COMBOS + EmojiExtras.parseCombos(s.emojiCombos))
                }
                // The emoji style draws the panel's emoji (PLAN §11.5); never read before the first unlock.
                val styles = if (locked) null else EmojiStyles.get(this@KotomoService)
                val style = styles?.config?.collectAsState()?.value
                val typeface = androidx.compose.runtime.remember(style) { styles?.typeface() }
                EmojiFont(typeface) {
                EmojiPanel(
                    onEmoji = {
                        currentInputConnection?.commitText(it, 1)
                        suppressQuickPasteInField(onlyWhenShown = false)
                    },
                    onBackspace = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
                    onSpace = { currentInputConnection?.commitText(" ", 1) },
                    onSearch = ::startSearch,
                    onBack = ::showKeyboard,
                    // Sensitive fields record nothing, recent emoji included.
                    recordRecents = !locked && currentInputEditorInfo != null && remembers,
                    memory = memory(),
                    lists = lists,
                    // A favorite is the person's own choice, kept like a setting; never before the first unlock.
                    onFavorite = { e -> if (!locked) store.set { it.copy(emojiFavorites = EmojiExtras.toggleFavorite(EmojiExtras.parseFavorites(it.emojiFavorites), e)) } },
                )
                }
            }
        }
        panelHost.removeAllViews()
        panelHost.addView(panel, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        updateQuickStrip()
    }

    private companion object {
        const val ENGLISH_DICT = "main_en_us.dict"
        const val MOZC_DATA = "mozc.data"

        /** How much text before the cursor Mixed mode's engine is told (PLAN §9.7). */
        const val MIXED_CONTEXT = 48
        /** How long the keyboard and the app take to settle before [checkCovered] looks, and how long it reports another height. */
        const val COVER_SETTLE_MS = 400L
        const val COVER_NUDGE_MS = 120L
        /** How long after the keyboard opened voice typing's model starts to load ([preloadVoice]). */
        const val VOICE_PRELOAD_MS = 700L
        /** How far the app's text cursor may reach behind the keyboard before it counts as covered. */
        const val COVER_SLOP_DP = 6f
        /** The most text a held backspace deletes as one line. */
        const val LINE_WINDOW = 2000
        /** The compiled cross-language lexicon (doc/en-us/lexicon-format.md), stored uncompressed. */
        const val LEXICON = "cross.klx"
        /** Clips the clipboard search lists, and the characters of each the bar shows. */
        const val CLIP_RESULTS = 30
        const val CLIP_PREVIEW = 24
        /** What joins a Mixed quick-input composition (`v…`) besides letters. */
        const val QUICK_KEYS = "0123456789.+-*/^()"
        /** How soon two commits count as one after the other. */
        const val NEXT_WORD_WINDOW_MS = 60_000L

        /** The leading candidates of a first answer that keep their order when the full one comes. */
        const val SETTLED = 8
        /** Characters the loupe shows on each side of the cursor. */
        const val LOUPE_CHARS = 10
        /** How long the loupe waits for the field to move its cursor. */
        const val LOUPE_DELAY_MS = 40L
        const val NOTICE_MS = 1500L
        /** How much text around the cursor is read to find the words it passes. */
        const val WORD_WINDOW = 64
        /** The bundled Japanese word list in the APK's assets (scripts/build-ja-userdict.sh). */
        const val JA_USER_DICT = "mozc/user_dictionary.db"
        /** The longest phrase (in characters) learned from pieces chosen one after another. */
        const val MAX_PHRASE = 16
        /** Characters below this are Latin-script for voice typing's spacing. */
        const val LATIN_END = 0x0250
        /** The most of the screen's width a floating keyboard takes. */
        const val FLOAT_SHARE = 0.8f
        /** The API level that added TextAttribute.Builder.setTextSuggestionSelected. */
        const val API_TEXT_SUGGESTION_SELECTED = 37
        /** Conversion candidates passed to the field with the composition. */
        const val CONVERSION_HINTS = 5
        /** Two spaces closer than this make a full stop. */
        const val DOUBLE_SPACE_MS = 400L
        /** The most text handed to the AI screen at once. */
        const val AI_MAX_CHARS = 2000
        // X11 keysyms that librime takes.
        const val SPACE = 0x20
        const val BACKSPACE = 0xff08
        const val RETURN = 0xff0d
    }
}

/** The text writing help or translation works on: the field, the text and its absolute range in it. */
private data class AiText(val info: EditorInfo, val text: String, val start: Int, val end: Int)

/** One AI replacement that Undo can take back: the range it now fills and both texts. */
private data class AiUndo(val start: Int, val end: Int, val original: String, val replacement: String)
