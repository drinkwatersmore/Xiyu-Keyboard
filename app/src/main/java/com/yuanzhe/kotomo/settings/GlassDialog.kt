/**
 * [INPUT]: 依赖 plates() 的画笔，以及调用者给的标题、正文和按钮。
 * [OUTPUT]: GlassAlert 弹出一块居中的玻璃，参数与 Material 的 AlertDialog 一致。
 * [POS]: 设置页的全部对话框都用它。页面里的弹出菜单由 GlassMenu 画。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import com.yuanzhe.kotomo.ime.plates

/** 对话框正文到边的距离。勾选行自己带边距，用它对齐标题。 */
internal val ALERT_PAD = 22.dp

/**
 * Draws a dialog on a sheet of nearly opaque glass: its title, its content, then its buttons.
 * Side effects: a tap outside or Back calls [onDismissRequest].
 * Notes: 正文过长时在框里滚动，按钮一直看得见。对话框不属于页面里的卡片，行在这里自己画按压。
 * 系统允许窗口模糊时，玻璃变薄，透出糊掉的页面。不允许时玻璃接近不透明，字仍然清楚。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun GlassAlert(
    onDismissRequest: () -> Unit, title: @Composable () -> Unit, text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit = {},
) = Dialog(onDismissRequest) {
    val plates = plates()
    val soft = blurBehind()
    val strength = if (!soft) .97f else if (plates.tidal) (if (plates.dark) .56f else .60f) else .80f
    val face = if (plates.dark) Color(0xFF232A36) else Color(0xFFF6F9FC)
    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().drawBehind {
            val round = (if (plates.tidal) 32 else 14).dp.toPx()
            plates.slab(native, 0f, 0f, size.width, size.height, round, strength, face.toArgb(), lift = 4f)
        }.padding(vertical = 20.dp),
    ) {
        CompositionLocalProvider(LocalCard provides null, LocalContentColor provides Color(plates.ink)) {
            Box(Modifier.fillMaxWidth().padding(horizontal = ALERT_PAD), contentAlignment = Alignment.Center) {
                Styled(17f, FontWeight.SemiBold, title)
            }
            Box(Modifier.weight(1f, fill = false).padding(top = 10.dp).verticalScroll(rememberScrollState()).padding(horizontal = ALERT_PAD)) { Styled(14.5f, FontWeight.Normal, text) }
            FlowRow(
                Modifier.fillMaxWidth().padding(start = ALERT_PAD, end = ALERT_PAD, top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                dismissButton()
                confirmButton()
            }
        }
    }
}

/** 让对话框后面的窗口变糊。Returns: 系统是否真的会模糊（Android 12 起，省电等情况下关闭）。 */
@Composable
private fun blurBehind(): Boolean {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return false
    val radius = with(LocalDensity.current) { 22.dp.roundToPx() }
    return remember(window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !window.windowManager.isCrossWindowBlurEnabled) return@remember false
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = radius }
        window.setDimAmount(.18f)
        true
    }
}

/** 给标题和正文定字号。 */
@Composable
private fun Styled(size: Float, weight: FontWeight, content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalTextStyle provides MaterialTheme.typography.bodyMedium.copy(fontSize = size.sp, lineHeight = (size * 1.4f).sp, fontWeight = weight), content = content,
)
