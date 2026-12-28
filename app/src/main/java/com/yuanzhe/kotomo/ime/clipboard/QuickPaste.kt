/**
 * [INPUT]: 依赖剪贴监听给出的 Copied、候选栏的玻璃底条和 PanelGlass 的格子。
 * [OUTPUT]: QuickPaste 决定刚复制的内容何时出现。QuickPasteStrip 把它画成候选栏上的一行按钮。
 * [POS]: 占用候选栏的位置，由输入法服务挂载。底条与候选栏相同，内容是其上的水滴或小方板。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime.clipboard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Face
import com.yuanzhe.kotomo.ime.GlassIcon
import com.yuanzhe.kotomo.ime.KeyboardColors
import com.yuanzhe.kotomo.ime.bareCell
import com.yuanzhe.kotomo.ime.glassCell
import com.yuanzhe.kotomo.ime.kbColor
import com.yuanzhe.kotomo.ime.plates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
/**
 * Decides what the quick-paste strip offers: the text or image just copied, for a short window
 * after copying, shown once per clip (PLAN §10.7).
 *
 * Inputs: windowMs is how long after copying the strip is offered (`clipboard.quick_paste_seconds`).
 * Notes: main thread. A clip leaves the strip when it is pasted, closed, replaced by a newer copy
 * or older than the window, and the same clip (same text/image and time) is never offered again
 * after that. Once the person begins typing in a field ([suppressIn]), that clip stays quiet in
 * that field until a newer clip arrives while remaining available in other fields until it expires.
 * Holds the clip in memory only; nothing is written.
 */
class QuickPaste(var windowMs: Long = WINDOW_MS) {
    private val state = MutableStateFlow<Copied?>(null)
    /** The clip whose strip was last pasted or closed, so the same clip is not offered twice. */
    private var finished: Copied? = null
    /** Fields where typing began while the current clip was offered. */
    private val suppressedFields = HashSet<String>()

    /** The clip on offer, or null; does not expire by itself (use [current]). */
    val offer: StateFlow<Copied?> = state

    /**
     * Offers [copied] on the strip, replacing an older offer.
     * Notes: ignored when that same clip was already pasted or closed; a different clip clears
     * prior per-field typing suppressions so new copies still appear in non-empty fields.
     */
    fun offer(copied: Copied) {
        if (copied == finished) return
        if (copied != state.value) suppressedFields.clear()
        state.value = copied
    }

    /**
     * Returns the clip to show at [nowUtcMs] for [fieldKey] (or any field when null), or null.
     * Side effects: drops an offer older than the window.
     */
    fun current(nowUtcMs: Long, fieldKey: String? = null): Copied? {
        val c = state.value ?: return null
        if (nowUtcMs - c.atUtcMs !in 0 until windowMs) {
            state.value = null
            suppressedFields.clear()
            return null
        }
        if (fieldKey != null && fieldKey in suppressedFields) return null
        return c
    }

    /** Suppresses the current offer in [fieldKey] once typing starts there without dismissing other fields. */
    fun suppressIn(fieldKey: String) {
        if (state.value != null) suppressedFields += fieldKey
    }

    /** Returns how long the current offer still shows at [nowUtcMs], for scheduling its hiding; 0 when none. */
    fun remainingMs(nowUtcMs: Long): Long = current(nowUtcMs)?.let { it.atUtcMs + windowMs - nowUtcMs } ?: 0

    /** Removes the offer after it was pasted or closed; that clip is not offered again. */
    fun done() {
        suppressedFields.clear()
        finished = state.value ?: finished
        state.value = null
    }

    /** One chip of the strip: a code (the likeliest is [best]), the copied text, or a copied image. */
    sealed interface Chip {
        data class Code(val code: VerificationCode, val best: Boolean) : Chip
        data class Text(val text: String) : Chip
        data class Image(val image: CopiedImage) : Chip
    }

    companion object {
        /** How long after copying the strip is offered. */
        const val WINDOW_MS = 60_000L

        /**
         * Lists the chips for [copied]: its image when present and the field accepts images (and
         * is not a number field), or its codes (likeliest first) and copied text.
         * Inputs: numberField is true for number fields (code fields), where only codes are
         * offered when there are any; acceptsImages says whether the field accepts rich content.
         * Notes: when the whole clip is the code, only the code chip is shown.
         */
        fun chips(copied: Copied, numberField: Boolean, acceptsImages: Boolean = true): List<Chip> {
            copied.image?.let { img ->
                return if (acceptsImages && !numberField) listOf(Chip.Image(img)) else emptyList()
            }
            val codes = copied.codes.mapIndexed { i, c -> Chip.Code(c, best = i == 0) }
            val onlyCodes = codes.isNotEmpty() && (numberField || VerificationCodes.bare(copied.text) != null)
            return if (onlyCodes) codes else codes + Chip.Text(copied.text)
        }
    }
}

/**
 * Shows the single-row `bar_height` quick-paste strip in the candidate bar's slot: a leading
 * More button so tools remain reachable, a scrollable row of pill chips (verification codes,
 * copied text, or a copied image thumbnail), and a trailing close button.
 *
 * Inputs: copied is [QuickPaste.current]; numberField is true in number fields; acceptsImages says
 * whether the field accepts pasted images; onPaste commits a text/code chip; onPasteImage commits
 * a copied image; onMore opens the More panel; onClose hides the strip.
 * Notes: the caller calls [QuickPaste.done] after onPaste, onPasteImage and onClose.
 */
@Composable
fun QuickPasteStrip(
    copied: Copied,
    numberField: Boolean,
    acceptsImages: Boolean = true,
    onPaste: (String) -> Unit,
    onPasteImage: (CopiedImage) -> Unit = {},
    onMore: () -> Unit = {},
    onClose: () -> Unit,
) {
    val chips = QuickPaste.chips(copied, numberField, acceptsImages)
    if (chips.isEmpty()) return
    val codes = chips.count { it is QuickPaste.Chip.Code }
    val region = stringResource(R.string.quick_region)
    val context = LocalContext.current
    val rail = remember(context, KeyboardColors.theme) { KeyboardColors.barMaterial(context) }
    val ground = kbColor(R.color.kb_background)
    Row(
        Modifier.fillMaxWidth().height(dimensionResource(R.dimen.bar_height)).semantics { paneTitle = region }.drawBehind {
            if (rail == null) drawRect(ground) else rail.drawRail(drawContext.canvas.nativeCanvas, size.width, size.height, 0f)
        }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EndButton(R.drawable.ic_tool_more, stringResource(R.string.tool_more), onMore)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            chips.forEach { chip ->
                when (chip) {
                    is QuickPaste.Chip.Code -> CodeChip(chip, codes > 1) { onPaste(chip.code.value) }
                    is QuickPaste.Chip.Text -> TextChip(chip.text) { onPaste(chip.text) }
                    is QuickPaste.Chip.Image -> ImageChip(chip.image) { onPasteImage(chip.image) }
                }
            }
        }
        EndButton(R.drawable.ic_set_close, stringResource(R.string.quick_close), onClose)
    }
}

/** 底条两端的按钮，按下才显形。 */
@Composable
private fun EndButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) =
    Box(Modifier.size(42.dp).bareCell(onClick = onClick).semantics { role = Role.Button; contentDescription = label }, contentAlignment = Alignment.Center) { GlassIcon(icon, Color(plates().ink), 21.dp) }

/** 验证码：数字加粗，后面是“更可能”或来源。 */
@Composable
private fun CodeChip(chip: QuickPaste.Chip.Code, marked: Boolean, onClick: () -> Unit) = Pill(220.dp, onClick = onClick) {
    val accent = Color(plates().accent)
    GlassIcon(R.drawable.ic_tool_clipboard, accent, 16.dp)
    Text(chip.code.value, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = if (chip.best) accent else Color(plates().ink), maxLines = 1)
    val note = if (chip.best && marked) stringResource(R.string.quick_more_likely) else chip.code.context
    if (note.isNotEmpty()) Text(note, fontSize = 11.sp, color = kbColor(R.color.kb_ink_secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** 刚复制的文字，一行放不下时省略。 */
@Composable
private fun TextChip(text: String, onClick: () -> Unit) {
    val preview = text.replace(whitespace, " ").trim()
    Pill(240.dp, "${stringResource(R.string.quick_copied)}: $preview", onClick = onClick) {
        GlassIcon(R.drawable.ic_tool_clipboard, kbColor(R.color.kb_ink_secondary), 16.dp)
        Text(preview, fontSize = 14.sp, color = Color(plates().ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 刚复制的图片：缩略图和“图片”。 */
@Composable
private fun ImageChip(image: CopiedImage, onClick: () -> Unit) {
    val side = 28.dp
    val pixels = with(LocalDensity.current) { side.roundToPx() }
    val bitmap by produceState<Bitmap?>(null, image.sha256, pixels) {
        value = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return@withContext null
            var sample = 1
            while (maxOf(w, h) / (sample * 2) >= pixels) sample *= 2
            BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    val label = stringResource(R.string.quick_copied_image)
    Pill(Dp.Unspecified, start = 5.dp, onClick = onClick) {
        Box(Modifier.size(side).clip(RoundedCornerShape(if (plates().tidal) 14.dp else 6.dp))) {
            bitmap?.let { Image(it.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Text(label, fontSize = 14.sp, color = Color(plates().ink), maxLines = 1)
    }
}

private val whitespace = Regex("\\s+")

/** 底条上的一格。[widest] 是最大宽度，[label] 供读屏念出。 */
@Composable
private fun Pill(widest: Dp, label: String? = null, start: Dp = 12.dp, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.height(36.dp).widthIn(max = widest).glassCell(face = Face.PLAIN, round = 18.dp, onClick = onClick)
        .semantics(mergeDescendants = true) { role = Role.Button; label?.let { contentDescription = it } }.padding(start = start, end = 12.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = content,
)
