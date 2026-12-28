/**
 * [INPUT]: 依赖画布、动效时钟、按键几何、LiquidShape 路径、TideWater 和共享的 TideGlass 材质。
 * [OUTPUT]: GlassKeys 绘制经典柔光或潮汐水光并同步变换键面和字形。drawKey 把功能键标记转给潮汐键面。
 *   经典的底面按主题的 ClassicBackdrop 画：极光、柔光、磨砂或珍珠。
 * [POS]: KeyboardView 独占此材质。弹层借它铺底色，文字和图标由调用方绘制。moves 告诉它背景要不要逐帧推进：磨砂静止，不排帧。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.yuanzhe.kotomo.settings.ClassicBackdrop
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 用低频渐变模拟磨砂玻璃下的柔光。只在尺寸变化时重建着色器。 */
internal class GlassKeys(
    private val background: Int,
    private val unit: Float,
    val surface: TideGlass,
    private val picture: Boolean = false,
    private val water: TideWater? = null,
    /** 经典没有背景图片时的底面。潮汐不用。 */
    private val backdrop: ClassicBackdrop = ClassicBackdrop.AURORA,
) {
    val tidal = !surface.classic
    private val dark = if (tidal) surface.dark else Color.red(background) < 128
    /** 没有背景图片时，键盘自己画底面（水光或经典的四种底）。 */
    val flows = !picture
    /**
     * 底面会随时间变化，需要背景时钟逐帧推进。经典的磨砂是静止的：画，但不驱动时钟。
     * Notes: 只管背景；按键压下、回弹和面板底图不看它。
     */
    val moves = moves(picture, tidal, backdrop)
    private val blend = Paint()
    private val base = Paint()
    private val foam = Paint()
    private val blue = Paint()
    private val third = Paint()
    private val grain = Paint()
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = unit
    }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0x52030918 else 0x24152C53
    }
    private var width = 0f
    private var height = 0f
    private var keyHeight = 0f

    /**
     * 潮汐玻璃使用水光，经典玻璃按 [backdrop] 画底面。编辑器和关闭动画时固定在起始帧。
     * Notes: 着色器只在尺寸变化时重建，换样式会新建整个 GlassKeys；磨砂的颗粒是进程里只生成一次的小纹理。
     * 四种底面结构不同：极光是两色两团流动光；柔光是一种冷蓝灰里三团大而慢的明暗；磨砂静止，细颗粒加一道斜向冷光；
     * 珍珠是暖冷交替的斜向光泽带，缓缓滑动。
     */
    fun drawBackground(canvas: Canvas, w: Float, h: Float, timeMs: Long = 0L) {
        if (!flows || w <= 0f || h <= 0f) return
        water?.let { return it.draw(canvas, w, h, timeMs) }
        if (w != width || h != height) {
            width = w
            height = h
            // 顶边与工具栏共用底色。柔光在第一行内逐渐透出，横屏也没有水平色带。
            blend.shader = LinearGradient(0f, 0f, 0f, h * SEAM_HEIGHT,
                intArrayOf(background, background and 0xFFFFFF or 0x80000000.toInt(), background and 0xFFFFFF),
                floatArrayOf(0f, .38f, 1f), Shader.TileMode.CLAMP)
            shapeBackdrop(w, h)
        }
        canvas.drawRect(0f, 0f, w, h, base)
        val phase = (timeMs % CLASSIC_PERIOD) * (2 * PI / CLASSIC_PERIOD)
        when (backdrop) {
            ClassicBackdrop.AURORA -> {
                val dx = .21f * (1f - cos(phase).toFloat())
                val dy = sin(phase * 2).toFloat()
                drawLight(canvas, foam, w * (.14f + dx), h * (.81f - dy * .22f))
                drawLight(canvas, blue, w * (.83f - dx * .76f + .09f * dy), h * (.58f + .22f * sin(phase).toFloat()))
            }
            ClassicBackdrop.SOFT -> {
                // 三团光各走各的慢圈，彼此错开，明暗起伏看得出来。
                val s = sin(phase).toFloat()
                val c = cos(phase).toFloat()
                drawLight(canvas, blue, w * (.72f - .18f * c), h * (.95f + .12f * s))
                drawLight(canvas, foam, w * (.22f + .16f * s), h * (.35f + .25f * c))
                drawLight(canvas, third, w * (.78f + .12f * c), h * (.15f - .2f * s))
            }
            ClassicBackdrop.FROST -> {
                canvas.drawRect(0f, 0f, w, h, foam)
                canvas.drawRect(0f, 0f, w, h, grain)
            }
            ClassicBackdrop.PEARL -> {
                // 光泽带沿斜向慢慢滑过，暖冷交替。
                drawLight(canvas, foam, w * .5f * sin(phase).toFloat(), 0f)
                drawLight(canvas, blue, w * (.3f + .2f * cos(phase).toFloat()), h * .2f)
            }
        }
        canvas.drawRect(0f, 0f, w, h * SEAM_HEIGHT, blend)
    }

    /** 按 [backdrop] 建好 [w]×[h] 的底和几团光。只在尺寸变化时调用。 */
    private fun shapeBackdrop(w: Float, h: Float) {
        val radius = maxOf(h, w * .49f)
        when (backdrop) {
            ClassicBackdrop.AURORA -> {
                val bottom = if (dark) 0xFF34325C else 0xFFBFBFEE
                base.shader = LinearGradient(0f, 0f, 0f, h, background, bottom.toInt(), Shader.TileMode.CLAMP)
                foam.shader = glow(radius, (if (dark) 0xFF17586C else 0xFF8EDCF2).toInt())
                blue.shader = glow(radius * .82f, (if (dark) 0x935956AE else 0x93AC9BED).toInt())
            }
            ClassicBackdrop.SOFT -> {
                // 一种冷蓝灰：底向下沉进这个色相，两团大光是它的亮面，一团是它的暗面。
                // 只有这一个色相，比磨砂的中性灰明显偏冷，起伏也大，缩小了也一眼不同。
                val hue = if (dark) SOFT_HUE_DARK else SOFT_HUE_LIGHT
                base.shader = LinearGradient(0f, 0f, 0f, h, background,
                    ColorUtils.blendARGB(hue, Color.BLACK, if (dark) SOFT_SINK_DARK else SOFT_SINK_LIGHT), Shader.TileMode.CLAMP)
                foam.shader = glow(radius * .95f, ColorUtils.blendARGB(hue, Color.WHITE, if (dark) SOFT_LIFT_DARK else SOFT_LIFT_LIGHT))
                third.shader = glow(radius * .6f, ColorUtils.blendARGB(hue, Color.WHITE, if (dark) SOFT_LIFT_DARK * .7f else SOFT_LIFT_LIGHT * .8f))
                blue.shader = glow(radius * .8f, ColorUtils.blendARGB(hue, Color.BLACK, if (dark) SOFT_SHADE_DARK else SOFT_SHADE_LIGHT))
            }
            ClassicBackdrop.FROST -> {
                // 近乎纯色的底，一道从左上斜下的冷光，静止；上面铺一层细颗粒。
                base.shader = LinearGradient(0f, 0f, 0f, h, background,
                    ColorUtils.blendARGB(background, if (dark) FROST_COOL_DARK else FROST_COOL_LIGHT, .35f), Shader.TileMode.CLAMP)
                val cool = if (dark) FROST_SHINE_DARK else FROST_SHINE_LIGHT
                foam.shader = LinearGradient(0f, 0f, w * .7f, h, intArrayOf(cool and 0xFFFFFF, cool, cool and 0xFFFFFF),
                    floatArrayOf(.18f, .34f, .56f), Shader.TileMode.CLAMP)
                grain.shader = BitmapShader(grainTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                grain.colorFilter = PorterDuffColorFilter(if (dark) GRAIN_DARK else GRAIN_LIGHT, PorterDuff.Mode.SRC_IN)
            }
            ClassicBackdrop.PEARL -> {
                // 暖白或暖石墨的底；一组斜向的暖冷交替光泽带，像贝壳内壁，再有一团暖光。
                base.shader = LinearGradient(0f, 0f, w * .3f, h, if (dark) PEARL_TOP_DARK else PEARL_TOP_LIGHT,
                    if (dark) PEARL_BASE_DARK else PEARL_BASE_LIGHT, Shader.TileMode.CLAMP)
                val warm = if (dark) PEARL_WARM_DARK else PEARL_WARM_LIGHT
                val cool = if (dark) PEARL_COOL_DARK else PEARL_COOL_LIGHT
                foam.shader = LinearGradient(0f, 0f, w * .9f, h * 1.4f,
                    intArrayOf(warm and 0xFFFFFF, warm, cool and 0xFFFFFF, cool, warm and 0xFFFFFF, warm, cool and 0xFFFFFF),
                    floatArrayOf(0f, .16f, .3f, .46f, .62f, .78f, 1f), Shader.TileMode.MIRROR)
                blue.shader = glow(radius * .7f, if (dark) PEARL_GLOW_DARK else PEARL_GLOW_LIGHT)
            }
        }
    }


    /** 透明端保持原色，避免渐变末端出现灰边。 */
    private fun glow(radius: Float, color: Int) =
        RadialGradient(0f, 0f, radius, color, color and 0xFFFFFF, Shader.TileMode.CLAMP)

    /** 仅平移画布，保留已缓存的着色器。 */
    private fun drawLight(canvas: Canvas, paint: Paint, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.drawRect(-x, -y, width - x, height - y, paint)
        canvas.restore()
    }

    /**
     * 只变换当前键的局部画布。经典等比缩小。潮汐压扁时变宽，松手时拉长变细。
     * Inputs: [legend] 为真时变换键上的字，它只跟一半，压扁时仍好认。
     */
    fun deform(canvas: Canvas, key: PlacedKey, depth: Float, legend: Boolean = false) {
        if (!tidal) {
            val scale = 1f - SCALE_DEPTH * depth
            canvas.scale(scale, scale, key.centerX, key.centerY)
            return
        }
        canvas.scale(1f + (dewWidth(depth, key.right - key.left > WIDE_KEY * unit) - 1f) * if (legend) .45f else 1f,
            1f + (dewHeight(depth) - 1f) * if (legend) .6f else 1f, key.centerX, key.centerY)
    }

    /**
     * 同一行的键帽复用局部坐标的高光。强调色保持不透明，确保图标对比度。
     * Inputs: [function] 只影响潮汐：功能键在面里多一圈水膜。经典的功能键只靠面色区分。
     */
    fun drawKey(canvas: Canvas, w: Float, h: Float, radius: Float, color: Int, accent: Boolean, depth: Float, shape: LiquidShape? = null, function: Boolean = false) {
        if (h <= 0f || w <= 0f) return
        if (tidal) return surface.drawCap(canvas, w, h, radius, color, accent, depth, shape?.edge, function)
        if (kotlin.math.abs(keyHeight - h) > .01f) {
            keyHeight = h
            val top = if (dark) 0x65FFFFFF else 0xF5FFFFFF.toInt()
            val bottom = if (dark) 0x1EADCDFF else 0x607593C1
            rim.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
            sheen.shader = LinearGradient(0f, 0f, 0f, h * .65f, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        val corner = radius * (1f - MORPH * depth)
        val lift = unit * (1.5f - depth)
        // 偏移细描边为底边投影，避免整块阴影透过键面。
        shade.style = Paint.Style.STROKE
        shade.strokeWidth = lift
        canvas.drawRoundRect(lift / 2, lift, w - lift / 2, h + lift / 2, corner, corner, shade)
        face.color = color
        if (!accent) face.alpha = (Color.alpha(color) * (if (picture) 224 else if (dark) DARK_ALPHA else LIGHT_ALPHA) / 255 * (1f - CLEAR * depth.coerceIn(0f, 1f))).toInt()
        canvas.drawRoundRect(0f, 0f, w, h, corner, corner, face)
        if (!accent) {
            sheen.alpha = ((if (dark) 25 else 88) + 36 * depth).toInt()
            canvas.drawRoundRect(0f, 0f, w, h, corner, corner, sheen)
        }
        val edge = unit / 2
        canvas.drawRoundRect(edge, edge, w - edge, h - edge, corner, corner, rim)
    }

    companion object {
        /** 背景是否要逐帧推进：有图片时不画底面；潮汐的水和经典的极光、柔光、珍珠会动，磨砂不动。 */
        fun moves(picture: Boolean, tidal: Boolean, backdrop: ClassicBackdrop): Boolean =
            !picture && (tidal || backdrop != ClassicBackdrop.FROST)

        /* ---------- 柔光：同一色相里的明暗 ---------- */
        /** 柔光唯一的色相：冷蓝灰，低饱和，不是霓虹。 */
        private const val SOFT_HUE_LIGHT = 0xFFAEBBD0.toInt()
        private const val SOFT_HUE_DARK = 0xFF34425A.toInt()
        private const val SOFT_SINK_LIGHT = .04f
        private const val SOFT_SINK_DARK = .55f
        private const val SOFT_LIFT_LIGHT = .55f
        private const val SOFT_LIFT_DARK = .26f
        private const val SOFT_SHADE_LIGHT = .18f
        private const val SOFT_SHADE_DARK = .70f

        /* ---------- 磨砂：冷调底、斜向冷光、细颗粒 ---------- */
        private const val FROST_COOL_LIGHT = 0xFFD5DEE8.toInt()
        private const val FROST_COOL_DARK = 0xFF1F2A36.toInt()
        private const val FROST_SHINE_LIGHT = 0x99EEF5FB.toInt()
        private const val FROST_SHINE_DARK = 0x409FB8CF
        /** 颗粒的颜色：浅色是暗点，深色是亮点，透明度就是颗粒的浓淡。 */
        private const val GRAIN_LIGHT = 0x2A1E2A3A
        private const val GRAIN_DARK = 0x2EE4ECF4
        private const val GRAIN_SIZE = 96
        private const val GRAIN_SEED = 20261228L

        /* ---------- 珍珠：暖底、暖冷交替的光泽带、一团暖光 ---------- */
        private const val PEARL_TOP_LIGHT = 0xFFF5F0EA.toInt()
        private const val PEARL_BASE_LIGHT = 0xFFE6DDD2.toInt()
        private const val PEARL_TOP_DARK = 0xFF2A2522.toInt()
        private const val PEARL_BASE_DARK = 0xFF1B1816.toInt()
        private const val PEARL_WARM_LIGHT = 0x8CFFF1DC.toInt()
        private const val PEARL_COOL_LIGHT = 0x7CD6E2EE
        private const val PEARL_WARM_DARK = 0x52866C54
        private const val PEARL_COOL_DARK = 0x46586A80
        private const val PEARL_GLOW_LIGHT = 0x8CFFF8EE.toInt()
        private const val PEARL_GLOW_DARK = 0x40A08468

        /**
         * 磨砂的颗粒：一小块随机明暗的纹理，进程里只生成一次，铺满时重复。
         * Notes: 固定种子，每次画出的颗粒一样；颜色由画笔的 SRC_IN 着色决定。
         */
        private val grainTile: Bitmap by lazy {
            val random = java.util.Random(GRAIN_SEED)
            val pixels = IntArray(GRAIN_SIZE * GRAIN_SIZE) { (random.nextInt(256) * random.nextInt(256) / 255) shl 24 }
            Bitmap.createBitmap(pixels, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888)
        }
        private const val CLASSIC_PERIOD = 21000L
        private const val SEAM_HEIGHT = .26f
        const val SCALE_DEPTH = .06f
        /** 比这更宽的键形变小一些，单位 dp。 */
        const val WIDE_KEY = 44f

        /** 潮汐按键的宽和高各变为原来的多少倍。[depth] 为负时拉长。 */
        fun dewWidth(depth: Float, wide: Boolean): Float = 1f + depth * if (depth > 0f) (if (wide) .10f else .16f) else (if (wide) .07f else .14f)
        fun dewHeight(depth: Float): Float = 1f - depth * if (depth > 0f) .17f else .20f

        /** 经典按到底时面色淡去多少，底下的光透上来。 */
        private const val CLEAR = .52f
        private const val MORPH = .32f
        private const val LIGHT_ALPHA = 184
        private const val DARK_ALPHA = 158
    }
}
