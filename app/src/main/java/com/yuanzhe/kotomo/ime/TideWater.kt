/**
 * [INPUT]: 接收底色、明暗、画布尺寸与单调时钟，读取 tool/BakeTide.java 烘好的水光图 tide_light。
 * [OUTPUT]: TideWater 画浅海的水：一种海水色，水面折下来的光纹慢慢晃动，上缘淡出。
 * [POS]: 潮汐玻璃键帽下的背景，设置页用它静止的一刻。不申请动画帧，不读取触点。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.os.Build
import com.yuanzhe.kotomo.R

/*
 * 同一张光纹铺两遍，角度、大小和去向都不同，再相乘。只有两层都亮的地方才亮，
 * 光纹因此一边漂一边变形，和真的水光一样，不需要逐帧计算水面。
 */
/** Draws moving light on shallow water. Runs on the thread that draws; [light] is read on the first use. */
internal class TideWater(private val resources: Resources, private val background: Int, private val dark: Boolean) {
    private val sky = Paint()
    private val fade = Paint()
    private val glow = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(if (dark) 0xFF97ECE0.toInt() else 0xFFFFFFFF.toInt(), PorterDuff.Mode.SRC_IN) }
    /** 浅色的海水本来就亮，光纹要更白、更集中才看得见：淡的压掉，亮的翻倍。 */
    private val rays = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = if (dark) glow.colorFilter else SPARKLE }
    private val wide by lazy { ripple() }
    private val one by lazy { ripple() }
    private val two by lazy { ripple() }
    private val place = Matrix()
    private var height = 0f

    /** 铺满 [w]×[h]。[timeMs] 相同时画面相同。 */
    fun draw(canvas: Canvas, w: Float, h: Float, timeMs: Long) {
        if (height != h) {
            height = h
            sky.shader = LinearGradient(0f, 0f, 0f, h, background, (if (dark) 0xFF0A3D4B else 0xFF4FAFC2).toInt(), Shader.TileMode.CLAMP)
            fade.shader = LinearGradient(0f, 0f, 0f, h * FADE, background, background and 0xFFFFFF, Shader.TileMode.CLAMP)
        }
        canvas.save()
        // 主题预览和键盘共用画布时，水不能盖到相邻的候选栏。
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawRect(0f, 0f, w, h, sky)
        val tile = minOf(w, 2.2f * h) * TILE
        // 大片的明暗，让光纹有疏有密。
        glow.alpha = if (dark) 34 else 50
        glow.shader = wide.at(tile * 4.3f, 14f, slide(timeMs, .30), 0f)
        canvas.drawRect(0f, 0f, w, h, glow)
        rays.alpha = if (dark) 150 else 235
        val near = one.at(tile, 0f, slide(timeMs, 1.7), slide(timeMs, 1.0))
        val far = two.at(tile * 1.27f, 38f, slide(timeMs, -1.3), slide(timeMs, 1.55))
        // Android 8 的硬件画布不能叠两张同类的图，只铺一层。
        rays.shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ComposeShader(near, far, PorterDuff.Mode.MULTIPLY) else near
        canvas.drawRect(0f, 0f, w, h, rays)
        canvas.drawRect(0f, 0f, w, h * FADE, fade)
        canvas.restore()
    }

    private fun ripple() = BitmapShader(light(resources), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)

    /** 把一格光纹放到 [tile] 像素大，转 [turn] 度，再移动 [dx]、[dy] 格。 */
    private fun BitmapShader.at(tile: Float, turn: Float, dx: Float, dy: Float): BitmapShader = apply {
        val side = light(resources).width
        place.setTranslate(dx * side, dy * side)
        place.postScale(tile / side, tile / side)
        place.postRotate(turn)
        setLocalMatrix(place)
    }

    companion object {
        /** 一格光纹占画面宽度的多少。 */
        private const val TILE = .66f
        /** 上缘这么高的一段淡入候选栏的底色。 */
        private const val FADE = .2f
        /** 浅色的光纹：颜色换成纯白，浓度乘 2.2 再减去底噪。 */
        private val SPARKLE: ColorFilter = ColorMatrixColorFilter(floatArrayOf(
            0f, 0f, 0f, 0f, 255f,
            0f, 0f, 0f, 0f, 255f,
            0f, 0f, 0f, 0f, 255f,
            0f, 0f, 0f, 2.2f, -12f,
        ))

        private var picture: Bitmap? = null

        /** 光纹图整个进程只解码一次。 */
        private fun light(resources: Resources): Bitmap = picture ?: BitmapFactory.decodeResource(
            resources, R.drawable.tide_light, BitmapFactory.Options().apply { inScaled = false },
        ).also { picture = it }

        /** 每分钟漂 [perMinute] 格时，此刻漂到一格中的哪里，从 0 到 1。走满一格回到原处，画面接得上。 */
        internal fun slide(timeMs: Long, perMinute: Double): Float = (timeMs * perMinute / 60_000.0).let { (it - Math.floor(it)).toFloat() }
    }
}