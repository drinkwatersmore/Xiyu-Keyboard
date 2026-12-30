/**
 * [INPUT]: 依赖真正的 KeyboardView 和 CandidateBar，构造视图时临时借用预览主题的颜色。
 * [OUTPUT]: KeyboardPreview 是能按的小键盘，BarPreview 是候选栏，KeyboardThumb 是某个主题的静态缩略图。
 * [POS]: 大小、样子、排布和候选栏页面在顶上放预览。主题页用缩略图选主题。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withScale
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.CandidateBar
import com.yuanzhe.kotomo.ime.KeyAction
import com.yuanzhe.kotomo.ime.KeySound
import com.yuanzhe.kotomo.ime.KeyboardColors
import com.yuanzhe.kotomo.ime.KeyboardView
import com.yuanzhe.kotomo.ime.Layout
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.PopupLayer
import com.yuanzhe.kotomo.ime.ThemeBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** How large the example keyboard is drawn, against the real one. */
private const val SCALE = 0.72f

/**
 * Shows the keyboard itself, smaller, as [settings] make it: its keys can be pressed, held, flicked
 * and heard, and the line above them says what each did. Nothing is typed anywhere.
 * Inputs: [settings] may be ahead of the stored ones, while a slider is dragged.
 */
@Composable
internal fun KeyboardPreview(settings: Settings, store: SettingsStore) {
    val context = LocalContext.current
    val sound = remember { KeySound(context) }
    DisposableEffect(Unit) { onDispose { sound.close() } }
    var said by remember { mutableStateOf<String?>(null) }
    val config = LocalConfiguration.current
    Look(settings, store) { theme, colors, picture ->
        Column(Modifier.fillMaxWidth().drawBehind { drawRect(Color(colors.getValue(R.color.kb_background))) }) {
            Box(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    said ?: stringResource(R.string.preview_hint), maxLines = 1, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (said == null) FontWeight.Normal else FontWeight.SemiBold,
                    color = Color(colors.getValue(if (said == null) R.color.kb_ink_secondary else R.color.kb_ink)),
                )
            }
            AndroidView(
                { c ->
                    KeyboardColors.borrow(c, theme, picture) {
                        val popups = PopupLayer(c)
                        val keys = KeyboardView(c, popups) { action, _, _ -> said = describe(c, action) }
                        keys.keySound = sound
                        ScaledKeys(c, keys, popups)
                    }
                },
                Modifier.fillMaxWidth(),
            ) { frame ->
                frame.keys.follow(settings)
                val sideways = config.screenWidthDp > config.screenHeightDp && config.smallestScreenWidthDp < 600
                frame.keys.heightScale = (if (sideways) settings.landscapeHeightPercent else settings.heightPercent) / 100f
                frame.keys.radius = theme.keyRadiusDp * c(frame)
                frame.keys.layout = Layout.letters(Mode.MIXED, shifted = false, style = settings.keyStyle, half = settings.halfWidthMarks)
                frame.requestLayout()
            }
        }
    }
}

private fun c(view: View) = view.resources.displayMetrics.density

/** Shows the candidate bar with an example, as [settings] make it. */
@Composable
internal fun BarPreview(settings: Settings, store: SettingsStore) {
    Look(settings, store) { theme, colors, picture ->
        Column(Modifier.fillMaxWidth().drawBehind { drawRect(Color(colors.getValue(R.color.kb_background))) }.padding(vertical = 6.dp)) {
            AndroidView(
                { c -> KeyboardColors.borrow(c, theme, picture) { CandidateBar(c, {}, {}, {}) } },
                Modifier.fillMaxWidth(),
            ) { bar ->
                val m = settings.mixed
                val words = SAMPLE.filter { it.language in m.languages }
                val emoji = if (m.cross.emoji) (if (m.emojiEager) 3 else emojiPlace(m.weightEmoji) - 1).coerceAtMost(words.size) else -1
                val list = words.toMutableList().also { if (emoji >= 0) it.add(emoji, EMOJI) }
                bar.textScale = settings.barTextPercent / 100f
                bar.show(
                    list.map { it.text }, 0L, readings = list.map { if (m.cross.readings) it.reading else "" },
                    languageTags = list.map { if (m.languageTags) it.tag else "" },
                )
            }
        }
    }
}

/** An example candidate: its [text], the [reading] and [tag] beside it, and its [language]. */
private class Word(val text: String, val reading: String, val tag: String, val language: PrimaryLanguage?)

private val SAMPLE = listOf(
    Word("先", "", "", PrimaryLanguage.CHINESE), Word("線", "せん", "日", PrimaryLanguage.JAPANESE), Word("现", "", "", PrimaryLanguage.CHINESE),
    Word("鮮", "せん", "日", PrimaryLanguage.JAPANESE), Word("send", "", "EN", PrimaryLanguage.ENGLISH), Word("线", "", "", PrimaryLanguage.CHINESE),
    Word("セン", "", "日", PrimaryLanguage.JAPANESE),
)
private val EMOJI = Word("🧵", "", "", null)

/** 缩略图按这么宽的手机排版，再缩到所给的宽度。 */
private const val WHOLE_DP = 390

/**
 * 把键盘按 [theme] 画成一张静止的小图，候选栏在上，字母键在下。
 * Inputs: [picture] 是主题的背景图。没有图时传 null。
 * Notes: 用真正的键盘视图画一次，之后只贴图，不占用动画帧，也不改变正在使用的键盘。
 */
@Composable
internal fun KeyboardThumb(theme: Theme, picture: Bitmap?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val description = stringResource(R.string.theme_preview_desc)
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val image = remember(theme, picture, width, config) { drawThumb(context, theme, picture, width).asImageBitmap() }
        Image(image, description, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
    }
}

/** 借用 [theme] 的颜色造一套键盘视图，缩到 [width] 像素宽画进位图。 */
private fun drawThumb(context: Context, theme: Theme, picture: Bitmap?, width: Int): Bitmap = KeyboardColors.borrow(context, theme, picture) {
    val density = context.resources.displayMetrics.density
    val whole = View.MeasureSpec.makeMeasureSpec((WHOLE_DP * density).roundToInt(), View.MeasureSpec.EXACTLY)
    val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    val bar = CandidateBar(context, {}, {}, {}).also { it.show(THUMB_WORDS, 0L, languageTags = THUMB_WORDS.map { w -> if (w == THUMB_ENGLISH) "EN" else "" }) }
    val keys = KeyboardView(context, PopupLayer(context)) { _, _, _ -> }.also { it.radius = theme.keyRadiusDp * density }
    listOf(bar, keys).forEach { it.measure(whole, free); it.layout(0, 0, it.measuredWidth, it.measuredHeight) }
    val scale = width / bar.width.toFloat()
    val image = createBitmap(width, ((bar.height + keys.height) * scale).roundToInt())
    Canvas(image).withScale(scale, scale) {
        val base = KeyboardColors.color(context, R.color.kb_background)
        drawColor(base)
        KeyboardColors.background?.let { (photo, alpha) ->
            ThemeBackground(base, photo, alpha).apply { setBounds(0, 0, bar.width, bar.height + keys.height) }.draw(this)
        }
        bar.draw(this)
        translate(0f, bar.height.toFloat())
        keys.draw(this)
    }
    image
}

private const val THUMB_ENGLISH = "nihao"
private val THUMB_WORDS = listOf("你好", "你", "拟好", "妮", THUMB_ENGLISH, "泥")

/** Resolve the preview locally. Only the AndroidView factories borrow the keyboard palette. */
@Composable
private fun Look(
    settings: Settings,
    store: SettingsStore,
    content: @Composable (Theme, Map<Int, Int>, Bitmap?) -> Unit,
) {
    val context = LocalContext.current
    val library = remember { ThemeLibrary.get(context) }
    val state by library.state.collectAsState()
    val stored by store.themeFlow.collectAsState()
    val current = stored ?: settings.asTheme()
    val theme = state.forMode(Mode.MIXED, current)
    val config = LocalConfiguration.current
    val colors = remember(context, theme, config.uiMode) { KeyboardColors.palette(context, theme) }
    val width = context.resources.displayMetrics.widthPixels.coerceAtLeast(1)
    key(theme.image, width) {
        val picture by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                library.image(theme.image)?.let { KeyboardColors.decode(it, width) }
            }
        }
        // The views read colors at construction, including when the picture becomes available.
        key(theme, config.uiMode, picture) { content(theme, colors, picture) }
    }
}

/** Says what a key did in the example: the text typed, or what the gesture does. */
private fun describe(context: Context, action: KeyAction): String? = when (action) {
    is KeyAction.Text -> action.text
    is KeyAction.Run -> context.getString(action.what.label) + if (action.text.isEmpty()) "" else "  ${action.text}"
    is KeyAction.MoveCursor -> if (action.steps < 0) "←" else "→"
    is KeyAction.DeleteWords -> context.getString(R.string.reach_word)
    KeyAction.DeleteLine -> context.getString(R.string.reach_line)
    KeyAction.Backspace -> "⌫"
    KeyAction.Enter -> "↵"
    KeyAction.Space -> "␣"
    KeyAction.Shift -> "⇧"
    else -> null
}

/** Holds the keys at [SCALE], laid out at their full width; touches and the keys' balloons follow the scale. */
@SuppressLint("ViewConstructor")
private class ScaledKeys(context: Context, val keys: KeyboardView, private val popups: PopupLayer) : ViewGroup(context) {
    init {
        clipChildren = false
        listOf(keys, popups).forEach {
            it.pivotX = 0f
            it.pivotY = 0f
            it.scaleX = SCALE
            it.scaleY = SCALE
            addView(it)
        }
        popups.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val whole = MeasureSpec.makeMeasureSpec((width / SCALE).roundToInt(), MeasureSpec.EXACTLY)
        keys.measure(whole, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        popups.measure(whole, MeasureSpec.makeMeasureSpec(keys.measuredHeight, MeasureSpec.EXACTLY))
        setMeasuredDimension(width, (keys.measuredHeight * SCALE).roundToInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        keys.layout(0, 0, keys.measuredWidth, keys.measuredHeight)
        popups.layout(0, 0, popups.measuredWidth, popups.measuredHeight)
    }
}
