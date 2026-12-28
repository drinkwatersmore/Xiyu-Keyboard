/**
 * [INPUT]: 接收一格的大小、邻居、圆角和粘连距离，以及一套只在后台用的 GlassPlates。
 * [OUTPUT]: CellArt 在后台把静止的一格画成图片，之后只贴图。narrow 说明一格能缩到多窄再拉宽。
 * [POS]: GlassPlates.cell 在设置页借它省去每帧重画轮廓。按下的一格和键盘面板不经过这里。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * 水滴的边由许多条抗锯齿的粗线叠成。显卡不会画这种线，系统每帧都在处理器上重画再上传。
 * 设置页滚动时水滴本身不变，所以画一次就够。
 * 一格的中段从左到右都一样，图片只存两端和中间一列，中间一列拉宽。
 */
/**
 * 静止的格子的图片。同样大小、同样邻居的格子共用一张。
 * Inputs: [brushes] 只在后台线程用，不与界面共用画笔。
 * Notes: 在主线程调用，画图片在后台线程。图片超过 [ROOM] 字节后，最久没用的先丢掉。
 */
internal class CellArt(private val unit: Float, private val brushes: GlassPlates) {
    /** 一格现在怎么画：已经贴好，图片还在画，或者不适合存图。 */
    enum class Answer { SHOWN, COMING, NEVER }

    /** 决定一格长什么样的全部条件。 */
    private data class Look(val w: Int, val h: Int, val joins: Joins, val gap: Float, val radius: Float, val neck: Float, val strength: Float)

    private val kept = object : LruCache<Look, Bitmap>(ROOM) {
        override fun sizeOf(key: Look, value: Bitmap) = value.byteCount
    }
    private val shape = FusedShape(1.6f * unit)
    /** 正在后台画的。 */
    private val coming = HashSet<Look>()
    /** 画好了几批。等图片的格子在绘制时读过它，图片到齐后就会重画。 */
    private var batch by mutableIntStateOf(0)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val from = Rect()
    private val to = Rect()

    /** 图片在格子四周多留的一圈，放阴影和水颈。 */
    private val out = ceil(MARGIN * unit).toInt()

    /** 贴出 [w]×[h] 的一格。还没有图片时交给后台去画，画好后这一格会自己重画。 */
    fun draw(canvas: Canvas, w: Float, h: Float, joins: Joins, gap: Float, radius: Float, neck: Float, strength: Float): Answer {
        val wide = w.roundToInt()
        val tall = h.roundToInt()
        if (!canvas.isHardwareAccelerated || wide < 1 || tall < 1 || abs(w - wide) > .01f || abs(h - tall) > .01f) return Answer.NEVER
        val small = narrow(wide, joins, radius, unit)
        val across = small + 2 * out
        val down = tall + 2 * out
        if (across.toLong() * down * 4 > ROOM / 8) return Answer.NEVER
        val look = Look(small, tall, joins, gap, radius, neck, strength)
        val image = kept[look]
        if (image == null) {
            batch
            if (coming.add(look)) worker.execute { paint(look, across, down) }
            return Answer.COMING
        }
        if (small == wide) piece(canvas, image, 0, across, -out, across)
        else {
            val half = across / 2
            piece(canvas, image, 0, half, -out, half)
            piece(canvas, image, half, 1, half - out, wide - small + 1)
            piece(canvas, image, half + 1, across - half - 1, half - out + wide - small + 1, across - half - 1)
        }
        return Answer.SHOWN
    }

    /** 在后台画一张，再交回主线程。同一批的最后一张到了才通知重画。 */
    private fun paint(look: Look, across: Int, down: Int) {
        val image = createBitmap(across, down)
        val canvas = Canvas(image).apply { translate(out.toFloat(), out.toFloat()) }
        brushes.pour(canvas, shape, look.w.toFloat(), look.h.toFloat(), look.joins, look.gap, look.radius, look.neck, 0f, look.strength)
        main.post {
            kept.put(look, image)
            coming -= look
            if (coming.isEmpty()) batch++
        }
    }

    /** 把图片从 [x] 起 [w] 列贴到 [at]，拉成 [wide] 宽。 */
    private fun piece(canvas: Canvas, image: Bitmap, x: Int, w: Int, at: Int, wide: Int) {
        from.set(x, 0, x + w, image.height)
        to.set(at, -out, at + wide, image.height - out)
        canvas.drawBitmap(image, from, to, paint)
    }

    companion object {
        private const val ROOM = 32 shl 20
        private const val MARGIN = 14f
        /** 圆角以外再留这么宽，侧面的水颈和描边都落在里面。 */
        private const val END = 18f

        private val main by lazy { Handler(Looper.getMainLooper()) }
        private val worker by lazy { Executors.newSingleThreadExecutor { Thread(it, "kotomo-cell").apply { isDaemon = true } } }

        /** 图片要多宽。上下的邻居分成两半时中段有水颈，不能拉宽，保持原宽。 */
        internal fun narrow(w: Int, joins: Joins, radius: Float, unit: Float): Int {
            val least = 2 * ceil(radius + END * unit).toInt() + 1
            return if (joins.split || joins.wide || w <= least) w else least
        }
    }
}
