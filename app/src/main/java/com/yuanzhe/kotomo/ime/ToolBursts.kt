/**
 * [INPUT]: 依赖 Marks 的图案、GlassPlates 的材质和 Fusion 的粘连轮廓。
 * [OUTPUT]: ToolBurst 以图标为中心播放工具被选中的一瞬，每个工具一套形状，潮汐与经典各一版。
 * [POS]: PopupLayer 独占一份，画在工具栏和面板之上。只管画面，不推迟工具的动作。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withRotation
import androidx.core.graphics.withScale
import com.yuanzhe.kotomo.ime.Marks.Companion.BACK
import com.yuanzhe.kotomo.ime.Marks.Companion.BOARD
import com.yuanzhe.kotomo.ime.Marks.Companion.CHEVRON_LEFT
import com.yuanzhe.kotomo.ime.Marks.Companion.CHEVRON_RIGHT
import com.yuanzhe.kotomo.ime.Marks.Companion.CLIP
import com.yuanzhe.kotomo.ime.Marks.Companion.FACE
import com.yuanzhe.kotomo.ime.Marks.Companion.GLOBE
import com.yuanzhe.kotomo.ime.Marks.Companion.LATIN
import com.yuanzhe.kotomo.ime.Marks.Companion.MIC
import com.yuanzhe.kotomo.ime.Marks.Companion.MIC_ARC
import com.yuanzhe.kotomo.ime.Marks.Companion.MIC_STAND
import com.yuanzhe.kotomo.ime.Marks.Companion.PALETTE
import com.yuanzhe.kotomo.ime.Marks.Companion.PEN
import com.yuanzhe.kotomo.ime.Marks.Companion.SOFT
import com.yuanzhe.kotomo.ime.Marks.Companion.STAR
import com.yuanzhe.kotomo.ime.Marks.Companion.WEN
import kotlin.math.cos
import kotlin.math.sin

/** 相对工具中心的一块形状，单位 dp。[tint] 为 0 时用工具自己的颜色。 */
private class Piece(val x: Float, val y: Float, val w: Float, val h: Float, val tint: Int = 0, val turn: Float = 0f, val share: Float = 1f)

/**
 * 一个工具在一套玻璃里的样子。潮汐的 [solid] 粘成一整滴，[loose] 是飞开的小水珠；
 * 经典的 [solid] 是方玻璃板，[loose] 是留在原处的线框。
 */
private class Scene(val solid: List<Piece>, val loose: List<Piece> = emptyList(), val neck: Float = 1f, val r: Float = 9f, val ring: Boolean = false, val art: Art.() -> Unit) {
    /** 整组形状的正中，单位 dp。摆放时让它对准图标。 */
    val midX = (solid.minOf { it.x - it.w / 2 } + solid.maxOf { it.x + it.w / 2 }) / 2
    val midY = (solid.minOf { it.y - it.h / 2 } + solid.maxOf { it.y + it.h / 2 }) / 2
}

/** 在工具中心附近摆放图案。[k] 是 dp 对应的像素，[flip] 用于左右镜像的重做。 */
private class Art(val marks: Marks, val canvas: Canvas, val cx: Float, val cy: Float, val k: Float, val ink: Int, val flip: Float) {
    fun at(x: Float, y: Float, size: Float = 24f, sx: Float = 1f, sy: Float = 1f, draw: Marks.() -> Unit) =
        marks.at(canvas, cx + x * k * flip, cy + y * k, size * k, ink, sx * flip, sy, draw)
}

private fun boxes(vararg v: Int) = v.toList().chunked(4) { (x, y, w, h) -> Piece(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()) }
private fun bead(x: Float, y: Float, r: Float, tint: Long = 0L) = Piece(x, y, r * 2, r * 2, tint.toInt())
private fun frame(x: Float, y: Float, w: Float, h: Float, share: Float, turn: Float = 0f) = Piece(x, y, w, h, 0, turn, share)

private const val LAUGH_EYES = "M7.4,10.4l1.6,-1.8l1.6,1.8M13.4,10.4l1.6,-1.8l1.6,1.8"
private const val LAUGH_MOUTH = "M7.6,13.4h8.8c0,3.2 -2,5 -4.4,5s-4.4,-1.8 -4.4,-5z"

private fun Marks.laugh() {
    line(FACE, body = .16f)
    line(LAUGH_EYES, 1.6f)
    fill(LAUGH_MOUTH)
}

private fun Marks.microphone() {
    line(MIC, body = 1f)
    line(MIC_ARC, 2f)
    line(MIC_STAND, 2f)
}

/** 播放一次选中的一瞬：从图标的位置散开，停一下，再收回去。 */
internal class ToolBurst(private val plates: GlassPlates) {
    private val unit = plates.unit
    private val marks = Marks()
    private val fusion = Fusion(1.7f * unit)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var tool: Tool? = null
    private var start = 0L
    private var x = 0f
    private var y = 0f

    /** 在所属视图的 [cx]、[cy] 播放 [which]，从画出的第一帧起计时。正在播放的一次直接被接替。 */
    fun play(which: Tool, cx: Float, cy: Float) {
        tool = which
        start = -1L
        x = cx
        y = cy
    }

    /** 画当前帧。返回是否还需要下一帧。[width] 用来避免贴边的工具画出屏幕，[dx]、[dy] 是所属视图此刻在画布上的位置。 */
    fun draw(canvas: Canvas, now: Long, width: Float, dx: Float, dy: Float): Boolean {
        val which = tool ?: return false
        val x = this.x + dx
        val y = this.y + dy
        if (start < 0L) start = now
        val t = (now - start) / LENGTH
        if (t >= 1f) {
            tool = null
            return false
        }
        // 前三成散开并略微越过终点，中间停住，最后三成收回。
        val open = (t / .34f).coerceIn(0f, 1f)
        val shut = ((t - .66f) / .34f).coerceIn(0f, 1f)
        val back = open - 1f
        val spread = (1f + 2.2f * back * back * back + 1.2f * back * back) * (1f - shut * shut * .82f)
        val opacity = (open * 3f).coerceAtMost(1f) * (1f - shut * shut)
        val scene = scene(which, plates.tidal)
        val all = scene.solid + if (plates.tidal) scene.loose else emptyList()
        val flip = if (which == Tool.REDO) -1f else 1f
        // 工具栏贴着输入法窗口的上缘，最边上的工具又靠着屏幕边。放不下时整组缩小，中心始终在图标上。
        val up = (scene.midY - all.minOf { it.y - it.h / 2 }) * unit * SIZE
        val side = all.maxOf { kotlin.math.abs(it.x - scene.midX) + it.w / 2 } * unit * SIZE
        val fit = minOf(1f, (y - 2f * unit) / up, (minOf(x, width - x) - unit) / side).coerceAtLeast(SMALLEST)
        val k = unit * SIZE * fit
        val cx = x - scene.midX * k * flip * spread
        val cy = y - scene.midY * k * spread
        if (plates.tidal) tide(canvas, scene, which, cx, cy, k, spread, opacity, flip) else classic(canvas, scene, cx, cy, k, spread, opacity, flip)
        return true
    }

    /** 潮汐：一整滴裂开又粘住，小水珠飞出去。 */
    private fun tide(canvas: Canvas, scene: Scene, which: Tool, cx: Float, cy: Float, k: Float, spread: Float, opacity: Float, flip: Float) {
        val hue = which.hue
        val grow = .45f + .55f * spread
        val drops = scene.solid.map {
            val w = it.w * k * grow
            val h = it.h * k * grow
            Drop(cx + it.x * k * spread * flip - w / 2, cy + it.y * k * spread - h / 2, w, h, scene.r * k * grow)
        }
        val tint = ColorUtils.blendARGB(hue, Color.WHITE, if (plates.dark) .20f else .42f)
        plates.water(canvas, fusion.trace(drops, scene.neck * k), drops, tint = tint, strength = if (plates.dark) .58f else .68f, opacity = opacity)
        for (b in scene.loose) {
            val r = b.w / 2 * k * grow
            plates.ball(canvas, cx + b.x * k * spread * flip - r, cy + b.y * k * spread - r, r * 2, r * 2, r, if (b.tint == 0) hue else b.tint, opacity)
        }
        if (scene.ring) canvas.withRotation(-24f, cx, cy - 4 * k) {
            line.strokeWidth = 2.2f * k
            line.color = ColorUtils.setAlphaComponent(hue, (204 * opacity).toInt())
            box.set(cx - 37 * k * spread, cy - 14 * k, cx + 37 * k * spread, cy + 6 * k)
            drawArc(box, 7f, 166f, false, line)
        }
        art(canvas, scene, cx, cy, k, spread, opacity, flip, if (plates.dark) Color.WHITE else ColorUtils.blendARGB(hue, 0xFF0A2C42.toInt(), .34f))
    }

    /** 经典：方玻璃板弹开，线框留在原处。 */
    private fun classic(canvas: Canvas, scene: Scene, cx: Float, cy: Float, k: Float, spread: Float, opacity: Float, flip: Float) {
        fun frame(p: Piece, share: Float, width: Float, body: Boolean) = canvas.withRotation(p.turn * flip, cx + p.x * k * flip, cy + p.y * k) {
            box.set(cx + p.x * k * flip - p.w * k / 2, cy + p.y * k - p.h * k / 2, cx + p.x * k * flip + p.w * k / 2, cy + p.y * k + p.h * k / 2)
            if (body) {
                fill.color = ColorUtils.setAlphaComponent(plates.accent, (18 * opacity).toInt())
                drawRoundRect(box, 9 * k, 9 * k, fill)
            }
            line.strokeWidth = width * k
            line.color = ColorUtils.setAlphaComponent(plates.accent, (share * opacity * 255).toInt())
            drawRoundRect(box, 9 * k, 9 * k, line)
        }
        scene.loose.forEach { frame(it, it.share, 1.3f, true) }
        scene.solid.forEach {
            val p = Piece(it.x * spread, it.y * spread, it.w * (.6f + .4f * spread), it.h * (.6f + .4f * spread))
            plates.slab(canvas, cx + p.x * k * flip - p.w * k / 2, cy + p.y * k - p.h * k / 2, p.w * k, p.h * k, 9 * k, if (plates.dark) .82f else .86f, opacity = opacity)
            frame(p, 1f, 1.5f, false)
        }
        art(canvas, scene, cx, cy, k, spread, opacity, flip, plates.accent)
    }

    private fun art(canvas: Canvas, scene: Scene, cx: Float, cy: Float, k: Float, spread: Float, opacity: Float, flip: Float, ink: Int) {
        marks.opacity = opacity
        canvas.withScale(.5f + .5f * spread, .5f + .5f * spread, cx, cy) { scene.art(Art(marks, this, cx, cy, k, ink, flip)) }
    }

    private companion object {
        /** 从散开到收回的毫秒数。 */
        const val LENGTH = 330f
        /** 工具栏只有 52dp 高，图案按这个比例缩小。 */
        const val SIZE = .74f
        /** 再放不下也不缩得比这更小。 */
        const val SMALLEST = .55f
        val cache = HashMap<Pair<Tool, Boolean>, Scene>()

        fun scene(tool: Tool, tidal: Boolean) = cache.getOrPut(tool to tidal) { if (tidal) tideScene(tool) else classicScene(tool) }

        /** 绕中心一圈的小水滴。 */
        private fun around(n: Int, r: Float, w: Float, h: Float) = List(n) {
            val a = Math.toRadians(it * 360.0 / n)
            Piece(cos(a).toFloat() * r, -4f + sin(a).toFloat() * r, w, h)
        }

        private fun tideScene(tool: Tool): Scene = when (tool) {
            Tool.MORE -> Scene(boxes(-15, -20, 27, 27, 15, -20, 27, 27, -15, 10, 27, 27, 15, 10, 27, 27), neck = 14f, r = 14f) {
                for (y in intArrayOf(-20, 10)) for (x in intArrayOf(-15, 15)) at(x.toFloat(), y.toFloat()) { dot(12f, 12f, 4.8f) }
            }
            Tool.CLIPBOARD -> Scene(boxes(0, 5, 44, 41, 0, -30, 18, 21), listOf(bead(-19f, -26f, 3f), bead(18f, -33f, 2.4f)), 24f, 20.5f) {
                at(0f, 5f) { line(BOARD, body = .16f); line(CLIP, body = 1f); line("M9,11.5h6M9,15h4", 1.7f) }
                at(0f, -30f) { line("M9,10.4h6M9,14h6") }
            }
            Tool.AI -> Scene(
                boxes(0, -5, 32, 32, 0, -29, 9, 17, 0, 19, 9, 17, -25, -5, 17, 9, 25, -5, 17, 9),
                listOf(bead(-25f, -31f, 5.4f, 0xFFF078B8), bead(25f, -30f, 4f, 0xFF4CC9F0), bead(26f, 19f, 6f, 0xFF8F7BFF), bead(-25f, 19f, 3.6f, 0xFF4CC9F0), bead(37f, 3f, 2.4f, 0xFFF078B8)),
                27f, 16f,
            ) { at(0f, -5f, 23f) { moved(y = 2f) { fill(SOFT) } } }
            Tool.TRANSLATE -> Scene(boxes(-18, 6, 37, 35, 18, -17, 37, 35), neck = 40f, r = 18f) {
                at(-18f, 6f, 27f) { moved(-4.6f, -4.6f) { line(LATIN, 2f) } }
                at(18f, -17f, 27f) { moved(3.5f, 4f) { line(WEN, 2f) } }
                at(0f, -5f) { line("M-17,3C-15.5,-7 -8,-12.4 0,-13.4M-4,-17.4L0.4,-13.4L-3.4,-9M41,21C39.5,31 32,36.4 24,37.4M28,41.4L23.6,37.4L27.4,33", 2f, share = .75f) }
            }
            Tool.SETTINGS -> Scene(boxes(0, -4, 38, 38) + around(8, 22.5f, 13f, 14f), listOf(bead(16.5f, -35.8f, 3.4f), bead(18.5f, 26.6f, 2.7f)), 10f, 19f) {
                at(0f, -4f) { line("M12,5.6a6.4,6.4 0,1 1,-0.01 0z", 2.6f, .14f); dot(12f, 12f, 2.6f) }
            }
            Tool.VOICE -> Scene(boxes(0, -5, 32, 48, -24, -5, 8, 28, 24, -5, 8, 28, -35, -5, 6, 14, 35, -5, 6, 14), neck = 4f, r = 16f) {
                at(0f, -5f, 25f) { microphone() }
            }
            Tool.EDIT -> Scene(boxes(0, -4, 17, 62, -27, -4, 27, 27, 27, -4, 27, 27), neck = 25f, r = 13.5f) {
                at(0f, -4f) { line("M12,-9V33M9,-11.4h6M9,35.4h6", 2.2f) }
                at(-28f, -4f) { line(CHEVRON_LEFT, 2.4f) }
                at(28f, -4f) { line(CHEVRON_RIGHT, 2.4f) }
            }
            Tool.EMOJI -> Scene(
                boxes(0, -18, 48, 42, 0, 6, 15, 13, 0, 27, 40, 11),
                listOf(bead(31f, -35f, 6f, 0xFFFF5D8F), bead(-31f, -33f, 4.6f), bead(-35f, -18f, 2.8f), bead(36f, -18f, 2.6f, 0xFFFF5D8F), bead(-27f, 22f, 2.6f), bead(28f, 20f, 3.2f)),
                15f, 21f,
            ) { at(0f, -18f, 30f, 1.08f, .94f) { laugh() } }
            Tool.HANDWRITING -> Scene(boxes(15, -17, 37, 37, -7, 4, 17, 17, -21, 13, 14, 14, -35, 6, 11, 11), listOf(bead(-40f, -6f, 2.6f), bead(-14f, -10f, 2.2f)), 24f, 18.5f) {
                at(15f, -17f, 25f) { moved(1.4f, 1.6f, 8f) { line(PEN, 1.6f, .9f) } }
            }
            Tool.FLOATING -> Scene(boxes(0, -21, 62, 33, 0, 25, 56, 9), listOf(bead(-10f, 5f, 4.6f), bead(8f, 10f, 3.2f), bead(18f, 2f, 2.4f)), 6f, 15f) {
                at(0f, -21f) { for (i in 0 until 5) dot(-4f + i * 8f, 7.6f, 1.8f); line("M2,16.4h20", 2.8f) }
            }
            Tool.LANGUAGE -> Scene(boxes(0, -4, 44, 44), listOf(bead(34f, -21f, 6.4f), bead(-35f, 10f, 4.4f), bead(25f, -34f, 3f)), 6f, 22f, ring = true) {
                at(0f, -4f, 27f) {
                    moved(turn = 20f) {
                        line(GLOBE, 1.7f, .14f)
                        line("M3.6,10.4q8.4,4.6 16.8,0M8,4.2c-1.6,4 -1.6,11.4 .8,16.4M14.6,3.4c3.6,5.2 3.8,11.6 .8,17", 1.5f)
                    }
                }
            }
            Tool.DICTIONARIES -> Scene(boxes(-18, -1, 34, 42, 18, -1, 34, 42), listOf(bead(-9f, -34f, 4.4f), bead(6f, -40f, 5.6f), bead(19f, -33f, 3f)), 15f, 13f) {
                at(0f, -1f) { line("M-14,2q8,-3 16,.6M-14,9q8,-3 16,.6M-14,16q8,-3 12,-.4M38,2q-8,-3 -16,.6M38,9q-8,-3 -16,.6M38,16q-8,-3 -12,-.4", 2.2f) }
            }
            Tool.THEMES -> Scene(boxes(0, 6, 48, 40), listOf(bead(-24f, -24f, 8f, 0xFFFFB020), bead(0f, -33f, 9.4f, 0xFF23C6B8), bead(24f, -23f, 7.4f, 0xFF5B7BF0), bead(36f, -9f, 3f, 0xFFFFB020)), 6f, 20f) {
                at(0f, 6f, 27f) { line(PALETTE, body = .16f) }
            }
            Tool.UNDO, Tool.REDO -> Scene(boxes(-10, -3, 40, 40, 15, -15, 21, 21, 30, -6, 14, 14, 36, 8, 9, 9), listOf(bead(37f, 21f, 2.6f)), 20f, 20f) {
                at(-10f, -3f, 26f) { moved(y = -1.4f) { line(BACK, 2.4f) } }
            }
        }

        private fun classicScene(tool: Tool): Scene = when (tool) {
            Tool.MORE -> Scene(listOf(-15 to -15, 15 to -15, -15 to 12, 15 to 12).map { (x, y) -> Piece(x * 1.03f, y.toFloat(), 27f, 23f) }) {
                listOf(-15 to -15, 15 to -15, -15 to 12, 15 to 12).forEachIndexed { i, (x, y) -> at(x * 1.03f, y.toFloat()) { square(12f, 12f, 3.9f, 1.4f, if (i == 0) 1f else .2f) } }
            }
            Tool.CLIPBOARD -> Scene(boxes(0, -24, 36, 34, 0, 8, 52, 38)) {
                at(0f, -28f) { line("M1,6h22M1,12h22M1,18h13", 1.9f) }
                at(0f, 8f) { line("M4.5,-5.4h15v4.4h-15z", 1.4f, 1f); line("M-3,7h30M-3,14h30M-3,21h17", 2f) }
            }
            Tool.AI -> Scene(boxes(0, -4, 38, 36)) {
                at(0f, -4f) { rays(4, 25f, 33f, 2.4f); rays(4, 28f, 36f, 2.4f, 45f) }
                at(0f, -4f, 27f) { moved(y = 2f) { line(STAR, 1.2f, 1f) } }
            }
            Tool.TRANSLATE -> Scene(boxes(-17, 6, 34, 32, 17, -13, 34, 32)) {
                at(-17f, 6f, 26f) { moved(-4.6f, -4.6f) { line(LATIN, 2f) } }
                at(17f, -13f, 26f) { moved(3.5f, 4f) { line(WEN, 2f) } }
                at(0f, 0f) { line("M-20,-11h22M-3,-16l5,5l-5,5M44,29h-22M27,24l-5,5l5,5", 2.2f) }
            }
            Tool.SETTINGS -> Scene(boxes(0, -3, 40, 40), listOf(frame(0f, -3f, 46f, 46f, .32f, 60f), frame(0f, -3f, 46f, 46f, .6f, 30f))) {
                at(0f, -3f, 26f) { dot(12f, 12f, 3.4f); rays(8, 6.8f, 9.8f, 2.2f, 22.5f) }
            }
            Tool.VOICE -> Scene(boxes(0, -4, 32, 46)) {
                at(0f, -4f, 25f) { microphone() }
                at(0f, -4f) { line("M33.5,4V20M40,-3V27M46,6V18M-9.5,4V20M-16,-3V27M-22,6V18", 3f) }
            }
            Tool.EDIT -> Scene(boxes(-28, -3, 24, 34, 28, -3, 24, 34, 0, -3, 26, 50)) {
                at(0f, -3f) { line("M12,-5V29M8,-7.6h8M8,31.6h8", 2.2f) }
                at(-28f, -3f) { line(CHEVRON_LEFT, 2.4f) }
                at(28f, -3f) { line(CHEVRON_RIGHT, 2.4f) }
            }
            Tool.EMOJI -> Scene(boxes(0, -16, 46, 42)) {
                at(0f, -16f, 30f) { laugh() }
                at(0f, 0f) { line("M-8,22h40", 2.4f); line("M-1,28h26", 2f, share = .6f); line("M6,33.4h12", 1.6f, share = .35f) }
            }
            Tool.HANDWRITING -> Scene(boxes(17, -15, 36, 36)) {
                at(17f, -15f, 25f) { moved(1.4f, 1.6f) { line(PEN, 1.4f, 1f) } }
                at(0f, 0f) { line("M-26,22h42", 3f); line("M-26,29h26", 1.8f, share = .45f) }
            }
            Tool.FLOATING -> Scene(boxes(0, -17, 60, 32), listOf(frame(0f, 9f, 60f, 32f, .5f))) {
                at(0f, -17f) { for (i in 0 until 5) square(-4f + i * 8f, 7.6f, 1.8f, .4f); line("M2,16.4h20", 2.8f) }
                at(0f, 0f) { line("M-14,14v9M38,14v9", 1.6f, share = .6f) }
            }
            Tool.LANGUAGE -> Scene(boxes(0, -3, 40, 42), listOf(frame(-28f, -3f, 24f, 30f, .5f), frame(28f, -3f, 24f, 30f, .5f))) {
                at(0f, -3f, 27f) { line(GLOBE, body = .16f); line("M3,12h18M8.5,3.8v16.4M15.5,3.8v16.4", 1.6f) }
                at(-31f, -3f, 22f) { line(CHEVRON_LEFT, 2.4f) }
                at(31f, -3f, 22f) { line(CHEVRON_RIGHT, 2.4f) }
            }
            Tool.DICTIONARIES -> Scene(boxes(-16, -3, 32, 46, 16, -3, 32, 46)) {
                at(0f, -3f) { line("M-12,0h16M-12,8h16M-12,16h10M20,0h16M20,8h16M20,16h10", 2.2f) }
            }
            Tool.THEMES -> Scene(boxes(0, 7, 50, 40)) {
                at(0f, 7f, 27f) { line(PALETTE, body = .16f) }
                at(0f, -27f) { PAINTS.forEachIndexed { i, c -> square(-6f + i * 18f, 12f, 7f, 2f, color = c) } }
            }
            Tool.UNDO, Tool.REDO -> Scene(boxes(-8, -3, 40, 40), listOf(frame(16f, -3f, 40f, 40f, .3f), frame(5f, -3f, 40f, 40f, .55f))) {
                at(-8f, -3f, 26f) { moved(y = -1.4f) { line(BACK, 2.4f) } }
            }
        }
    }
}
