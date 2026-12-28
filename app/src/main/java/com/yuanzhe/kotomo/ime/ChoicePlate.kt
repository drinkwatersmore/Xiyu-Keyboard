/**
 * [INPUT]: 依赖 GlassPlates 的材质、Fusion 的粘连轮廓和 ChoiceMotion 的进度。
 * [OUTPUT]: ChoicePlate 画长按弹出的底板和选中的一格。
 * [POS]: PopupLayer 独占此对象。选项的文字、位置和选中序号由 PopupLayer 决定。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF

/** 经典是离开键盘的一块平板，选中是实心方块。潮汐从按着的键里流出来，水颈一直连着键，选中是一颗彩珠。 */
internal class ChoicePlate(private val plates: GlassPlates) {
    private val unit = plates.unit
    private val shape = FusedShape(1.7f * unit)

    /**
     * 画底板。[plate] 是展开后的位置，[key] 是按着的键，[from] 是展开的起点。
     * [backdrop] 在轮廓里铺上没有字母的底色。
     */
    fun draw(canvas: Canvas, plate: RectF, key: RectF, from: RectF, motion: ChoiceMotion?, backdrop: (Canvas, Path) -> Unit) {
        if (!plates.tidal || motion == null) {
            val round = 15f * unit
            backdrop(canvas, shape.of(listOf(Drop(plate.left, plate.top, plate.width(), plate.height(), round)), unit))
            plates.slab(canvas, plate.left, plate.top, plate.width(), plate.height(), round, if (plates.solid) .86f else if (plates.dark) .70f else .80f, lift = 4f)
            return
        }
        val g = motion.grow
        fun mix(a: Float, b: Float) = a + (b - a) * g
        val left = mix(from.left, plate.left)
        val top = mix(from.top, plate.top)
        val pill = Drop(left, top, mix(from.right, plate.right) - left, mix(from.bottom, plate.bottom) - top, 24f * unit)
        // 关闭时键已经由键盘自己画，只剩选单缩回去。
        val drops = if (motion.closing) listOf(pill) else listOf(
            Drop(key.left - 2.5f * unit, key.top + key.height() * .10f, key.width() + 5f * unit, key.height() * .84f, minOf(key.width() / 2 + 2.5f * unit, key.height() * .42f)), pill,
        )
        val path = shape.of(drops, 44f * unit)
        if (!motion.closing) backdrop(canvas, path)
        plates.water(canvas, path, listOf(drops.hull()), .6f, strength = if (plates.solid) .78f else if (plates.dark) .42f else .50f, opacity = motion.opacity, lift = 3)
    }

    /** 画选中的一格，中心在 ([cx], [cy])。[stretch] 是横滑时的拉长。 */
    fun lens(canvas: Canvas, cx: Float, cy: Float, cell: Float, height: Float, stretch: Float, opacity: Float) {
        val w = (cell - 3f * unit) * (1f + .5f * stretch)
        val h = (height - 12f * unit) * (1f - .08f * stretch)
        if (plates.tidal) plates.ball(canvas, cx - w / 2, cy - h / 2, w, h, h / 2, plates.flow, opacity)
        else plates.slab(canvas, cx - w / 2, cy - h / 2, w, h, 10f * unit, .96f, plates.accent, opacity)
    }
}
