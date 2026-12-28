/**
 * [INPUT]: 依赖主题配置、TideGlass、Android 资源与本地图片。
 * [OUTPUT]: KeyboardColors 提供调色板、背景图与玻璃绘制对象。keyMaterial 把主题的经典背景样式交给 GlassKeys。
 * [POS]: 连接主题配置、键盘视图与 Compose 预览。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.settings.ColorRole
import com.yuanzhe.kotomo.settings.Theme
import com.yuanzhe.kotomo.settings.ThemeShade
import java.io.File

/**
 * Holds the colors every part of the keyboard draws with (keys, candidate bar, popups, Compose
 * panels), for the theme in use: its glass, light or dark, the person's own colors over it
 * (PLAN §11.4), and its background picture.
 *
 * Notes: main thread. The keyboard calls [apply] when the theme changes and rebuilds its views;
 * colors not in the palette (or before [apply]) fall back to the resources, which follow the
 * system's light or dark mode.
 */
object KeyboardColors {
    /** The theme-able color resources; light and dark values live in values/ and values-night/. */
    private val ids = listOf(
        R.color.kb_background, R.color.kb_key, R.color.kb_key_function, R.color.kb_key_pressed,
        R.color.kb_ink, R.color.kb_ink_secondary, R.color.kb_accent, R.color.kb_on_accent,
        R.color.kb_accent_container, R.color.kb_on_accent_container, R.color.kb_key_shadow,
        R.color.clip_tag_phrase, R.color.clip_on_tag_phrase, R.color.clip_tag_neutral, R.color.clip_on_tag_neutral,
        R.color.seg_tag_en, R.color.seg_on_tag_en,
    )

    /** The color resource each theme color replaces. */
    val roles: Map<ColorRole, Int> = mapOf(
        ColorRole.BACKGROUND to R.color.kb_background,
        ColorRole.KEY to R.color.kb_key,
        ColorRole.FUNCTION_KEY to R.color.kb_key_function,
        ColorRole.PRESSED_KEY to R.color.kb_key_pressed,
        ColorRole.TEXT to R.color.kb_ink,
        ColorRole.SECONDARY_TEXT to R.color.kb_ink_secondary,
        ColorRole.ACCENT to R.color.kb_accent,
        ColorRole.ON_ACCENT to R.color.kb_on_accent,
        ColorRole.CANDIDATE to R.color.kb_accent_container,
        ColorRole.CANDIDATE_TEXT to R.color.kb_on_accent_container,
    )

    private var palette: Map<Int, Int> = emptyMap()
    /** 当前是潮汐玻璃。没有主题时按经典画。 */
    internal val tidal get() = applied?.base?.tidal == true

    private var applied: Theme? = null
    internal val theme get() = applied

    /** 每个视图独占着色器。预览传入待编辑主题，不改变键盘全局调色板。 */
    internal fun keyMaterial(context: Context, theme: Theme? = applied, colors: Map<Int, Int> = palette, scale: Float = 1f): GlassKeys? {
        if (theme == null) return null
        val unit = context.resources.displayMetrics.density * scale
        val surface = TideGlass(colors, unit, theme.image != null, classic = !theme.base.tidal)
        val ground = colors.getValue(R.color.kb_background)
        return GlassKeys(ground, unit, surface, theme.image != null, if (theme.base.tidal) TideWater(context.resources, ground, surface.dark) else null, theme.backdrop)
    }

    /** 两种玻璃共用镜片边缘。工具栏、拼写和按键提示各自复用画笔。 */
    internal fun barMaterial(context: Context): TideGlass? =
        if (applied != null) TideGlass(palette, context.resources.displayMetrics.density,
            background != null, classic = !tidal) else null

    private var brushes: GlassPlates? = null

    /** 面板、工具栏和选中的一瞬共用一套画笔。换主题或屏幕密度后重建。 */
    internal fun plates(context: Context): GlassPlates {
        val unit = context.resources.displayMetrics.density
        brushes?.takeIf { it.unit == unit }?.let { return it }
        return GlassPlates(
            tidal, dark = android.graphics.Color.luminance(color(context, R.color.kb_background)) < .4f, unit,
            ink = color(context, R.color.kb_ink), accent = color(context, R.color.kb_accent), onAccent = color(context, R.color.kb_on_accent),
            face = color(context, R.color.kb_key), pressed = color(context, R.color.kb_key_pressed), solid = background != null,
        ).also { if (applied != null) brushes = it }
    }

    /** 默认键盘的颜色和按压动画共用此开关。 */
    internal var pressHighlight = true
        private set
    private var picture: Pair<File, Bitmap>? = null

    /** The background picture of the theme in use and its opacity (0–255), or null. */
    var background: Pair<Bitmap, Int>? = null
        private set

    /**
     * Computes the palette and loads the picture for [theme].
     * Inputs: [image] is the theme's picture file, or null.
     * Side effects: decodes the picture once per file (scaled to the screen width at most).
     */
    fun apply(context: Context, theme: Theme, image: File?) {
        palette = palette(context, theme)
        applied = theme
        brushes = null
        pressHighlight = theme.pressHighlight
        val bitmap = image?.let { f ->
            picture?.takeIf { it.first == f }?.second ?: decode(f, context.resources.displayMetrics.widthPixels)?.also { picture = f to it }
        }
        background = bitmap?.let { it to theme.imageOpacity * 255 / 100 }
    }

    /**
     * 暂时换成 [theme] 的颜色执行 [make]，做完换回原来的。
     * 视图在创建时取色，所以用它造出的视图一直是那个主题，正在使用的键盘不受影响。
     */
    internal fun <T> borrow(context: Context, theme: Theme, image: Bitmap?, make: () -> T): T {
        val colors = palette
        val before = applied
        val drawn = brushes
        val lit = pressHighlight
        val picture = background
        try {
            apply(context, theme, null)
            background = image?.let { it to theme.imageOpacity * 255 / 100 }
            return make()
        } finally {
            palette = colors
            applied = before
            brushes = drawn
            pressHighlight = lit
            background = picture
        }
    }

    /**
     * Returns the colors of [theme]: its glass's, with the theme's own colors over them.
     * Notes: Light and Dark read the resources through a configuration with that night mode. With
     * the press highlight off, pressed keys keep the key color.
     */
    fun palette(context: Context, theme: Theme): Map<Int, Int> {
        val config = theme.shade.over(context.resources.configuration)
        val dark = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val night = context.createConfigurationContext(config)
        val base = ids.associateWith { night.getColor(it) } + if (theme.base.tidal) TideGlass.palette(dark) else emptyMap()
        val own = base + theme.colors.mapKeys { (role, _) -> roles.getValue(role) }
        return if (theme.pressHighlight) own else own + (R.color.kb_key_pressed to own.getValue(R.color.kb_key))
    }

    /**
     * Decodes picture [file] no wider than about [maxWidth] pixels.
     * Returns: the bitmap, or null when it is not an image. Notes: the file is the app's own.
     */
    fun decode(file: File, maxWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Returns color [id] in the current theme (views). */
    fun color(context: Context, id: Int): Int = palette[id] ?: context.getColor(id)
}

/**
 * Draws the keyboard's background: the theme's background color, then its picture scaled to
 * cover the area (centred, cropped) at the theme's opacity.
 */
class ThemeBackground(private val color: Int, private val bitmap: Bitmap, private val alpha: Int) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = this@ThemeBackground.alpha }
    private val src = Rect()

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawColor(color)
        if (b.isEmpty) return
        val scale = maxOf(b.width().toFloat() / bitmap.width, b.height().toFloat() / bitmap.height)
        val w = (b.width() / scale).toInt()
        val h = (b.height() / scale).toInt()
        val x = (bitmap.width - w) / 2
        val y = (bitmap.height - h) / 2
        src.set(x, y, x + w, y + h)
        canvas.drawBitmap(bitmap, src, b, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** Returns color [id] in the current keyboard theme (Compose panels). */
@Composable
fun kbColor(id: Int): Color = Color(KeyboardColors.color(LocalContext.current, id))

/** 返回按这个明暗固定下来的配置。跟随系统时就是 [now] 本身。键盘和设置页都从这里取明暗。 */
internal fun ThemeShade.over(now: Configuration): Configuration {
    val night = when (this) {
        ThemeShade.SYSTEM -> return now
        ThemeShade.LIGHT -> Configuration.UI_MODE_NIGHT_NO
        ThemeShade.DARK -> Configuration.UI_MODE_NIGHT_YES
    }
    return Configuration(now).apply { uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night }
}
