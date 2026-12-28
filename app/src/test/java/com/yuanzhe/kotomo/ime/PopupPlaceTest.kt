/**
 * [INPUT]: 依赖 PanelParts 的 popupPlace。
 * [OUTPUT]: 验证弹出层的位置：上下、旁边和最后的退路。
 * [POS]: 面板长按菜单的布局测试，不启动 Android 界面。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupPlaceTest {
    private val room = IntSize(390, 240)
    private fun place(anchor: IntRect, width: Int, height: Int, above: Boolean = false, centered: Boolean = false, room: IntSize = this.room) =
        popupPlace(anchor, width, height, room, 8, 9, above, centered, 140)

    /** 下方放得下时放在下方，与原格左对齐。 */
    @Test fun opensBelowWhenThereIsRoom() = assertEquals(IntRect(20, 89, 210, 189), place(IntRect(20, 40, 180, 80), 190, 100))

    /** 要求放上方时先试上方，放不下再到下方。 */
    @Test fun prefersAboveWhenAsked() {
        assertEquals(IntRect(100, 41, 200, 91), place(IntRect(130, 100, 170, 140), 100, 50, above = true, centered = true))
        assertEquals(IntRect(100, 59, 200, 109), place(IntRect(130, 10, 170, 50), 100, 50, above = true, centered = true))
    }

    /** 剪贴板的卡片在矮面板中间，上下都放不下三行菜单。菜单放到旁边，不盖住卡片。 */
    @Test fun movesBesideWhenNeitherSideFits() {
        val left = IntRect(10, 100, 191, 158)
        val right = IntRect(199, 100, 380, 158)
        for (card in listOf(left, right)) {
            val menu = place(card, 190, 156)
            assertFalse(menu.overlaps(card))
            assertTrue(menu.left >= 8 && menu.right <= 382 && menu.top >= 8 && menu.bottom <= 232)
        }
    }

    /** 四面都放不下时仍完整留在面板里。 */
    @Test fun staysInsideWhenNothingFits() {
        val menu = place(IntRect(10, 60, 230, 130), 190, 300, room = IntSize(240, 200))
        assertEquals(IntRect(40, 8, 230, 192), menu)
    }
}
