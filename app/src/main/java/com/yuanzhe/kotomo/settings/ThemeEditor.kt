/**
 * [INPUT]: 依赖 SettingsStore 的当前主题、ThemeLibrary 的保存与图片，以及 KeyboardPreview 的缩略图。
 * [OUTPUT]: ThemesPage 选择玻璃、经典的背景样式（四个真键盘缩略图）、改颜色与背景图片、保存和导入导出主题。glassName 与 ThemeShade.label 给出玻璃和明暗的名字。
 * [POS]: 设置里唯一改主题的页面。每次改动立即写入文件，键盘随之重画。缩略图格子的尺寸统一用 THUMB_* 常量。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.KeyboardColors
import com.yuanzhe.kotomo.ime.Mode
import com.yuanzhe.kotomo.ime.plates
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Draws the Themes page, the theme editor (PLAN §11.4): the two glasses side by side as small
 * keyboards, Classic Glass's backdrop (aurora, soft light, frosted or pearl, each a small keyboard;
 * only for Classic Glass without a picture), the person's own colors, a background picture with its opacity, the
 * key corners and pressed highlight, the theme each input mode uses, the saved themes, import and
 * export.
 * Notes: light or dark is an ordinary option, listed for this page and the Keyboard tab in OptionPages.
 * Side effects: every change writes the current theme file (or the library) at once and the
 * keyboard repaints; pictures and theme files are read only when the person picks them.
 * Notes: an imported file is untrusted: it is read with a size cap, its colors and values
 * checked by [ThemeFormat], its picture decoded and re-encoded, and it is previewed before use.
 */
@Composable
internal fun ThemesPage(settings: Settings, store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { ThemeLibrary.get(context) }
    val stored by store.themeFlow.collectAsState()
    val lib by library.state.collectAsState()
    val theme = stored ?: settings.asTheme()
    var editing by remember { mutableStateOf<ColorRole?>(null) }
    var naming by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<Pair<Theme, ByteArray?>?>(null) }

    fun change(transform: (Theme) -> Theme) = scope.launch {
        store.updateTheme(transform)
        library.dropUnused(store.themeFlow.value ?: Theme())
    }
    fun toast(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val png = withContext(Dispatchers.IO) { readPicture(context, uri) }
            if (png == null) return@launch toast(R.string.theme_image_bad)
            val name = library.addImage(png)
            change { it.copy(image = name) }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val image = library.image(theme.image)?.readBytes()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(ThemeLibraryFormat.export(theme, image, System.currentTimeMillis()).toByteArray()) } != null
                }.getOrDefault(false)
            }
            toast(if (ok) R.string.theme_exported else R.string.theme_export_failed)
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val read = withContext(Dispatchers.IO) { readTheme(context, uri) }
            if (read == null) toast(R.string.theme_import_bad) else imported = read
        }
    }

    val file = library.image(theme.image)
    val picture by produceState<Bitmap?>(null, file) { value = file?.let { withContext(Dispatchers.IO) { KeyboardColors.decode(it, PREVIEW_PX) } } }
    Section(null) {
        Inset {
            Row(Modifier.fillMaxWidth().padding(top = THUMB_TOP).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(THUMB_GAP)) {
                KeyboardTheme.entries.forEach { glass ->
                    GlassCard(theme.copy(base = glass), picture, glass == theme.base, glassName(glass), Modifier.weight(1f)) { change { it.copy(base = glass) } }
                }
            }
        }
    }

    // 经典的底面，四种各画一个真键盘缩略图。潮汐和铺了背景图片时都看不到底面，不显示。
    if (!theme.base.tidal && theme.image == null) Column {
        Section(stringResource(R.string.theme_backdrop)) {
            Inset {
                Column(Modifier.fillMaxWidth().padding(top = THUMB_TOP).selectableGroup(), verticalArrangement = Arrangement.spacedBy(THUMB_GAP)) {
                    ClassicBackdrop.entries.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(THUMB_GAP)) {
                            row.forEach { look ->
                                GlassCard(theme.copy(backdrop = look), null, look == theme.backdrop, stringResource(look.label), Modifier.weight(1f)) {
                                    change { it.copy(backdrop = look) }
                                }
                            }
                        }
                    }
                }
            }
        }
        CardNote(stringResource(R.string.theme_backdrop_note))
    }

    Column {
        ColorList(theme) { editing = it }
        CardNote(stringResource(R.string.theme_colors_note))
    }
    if (theme.colors.isNotEmpty()) Section(null) { ActionRow(stringResource(R.string.theme_colors_reset)) { change { it.copy(colors = emptyMap()) } } }

    Column {
        Section(stringResource(R.string.theme_image)) {
            ActionRow(stringResource(R.string.theme_image_pick)) { pickImage.launch(arrayOf("image/*")) }
            RowDivider()
            if (theme.image != null) {
                ActionRow(stringResource(R.string.theme_image_remove), danger = true) { change { it.copy(image = null) } }
                RowDivider()
                Inset(bottom = 5.dp) {
                    SliderRow(
                        stringResource(R.string.theme_image_opacity), theme.imageOpacity, Theme.OPACITY_RANGE, OPACITY_STEP,
                        label = { stringResource(R.string.value_percent, it) },
                    ) { v -> change { it.copy(imageOpacity = v) } }
                }
                RowDivider()
            }
            Inset(bottom = 5.dp) {
                SliderRow(
                    stringResource(R.string.theme_radius), theme.keyRadiusDp, Settings.RADIUS_RANGE, RADIUS_STEP,
                    label = { stringResource(R.string.value_dp, it) },
                ) { v -> change { it.copy(keyRadiusDp = v) } }
            }
            RowDivider()
            SwitchRow(R.string.theme_press, R.string.theme_press_desc, theme.pressHighlight) { on -> change { it.copy(pressHighlight = on) } }
        }
        CardNote(stringResource(R.string.theme_press_note))
    }

    // The emoji style is its own setting, apart from the colors (PLAN §11.5).
    EmojiStyleSection()

    Column {
        Section(stringResource(R.string.theme_per_mode)) {
            listOf(Mode.MIXED, Mode.CHINESE, Mode.JAPANESE, Mode.ENGLISH).forEachIndexed { i, mode ->
                if (i > 0) RowDivider()
                ModeTheme(mode, lib) { id -> scope.launch { library.update { l -> l.copy(modes = if (id == null) l.modes - mode else l.modes + (mode to id)) } } }
            }
        }
        CardNote(stringResource(R.string.theme_per_mode_note))
    }

    Section(stringResource(R.string.theme_saved)) {
        lib.saved.forEach { saved ->
            SavedRow(saved, use = { change { saved.theme } }) { scope.launch { library.delete(saved.id); library.dropUnused(theme) } }
            RowDivider()
        }
        ActionRow(stringResource(R.string.theme_save)) { naming = true }
        RowDivider()
        ActionRow(stringResource(R.string.theme_export)) { export.launch(EXPORT_NAME) }
        RowDivider()
        ActionRow(stringResource(R.string.theme_import)) { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
    }

    editing?.let { role ->
        ColorDialog(
            role, theme.colors[role] ?: KeyboardColors.palette(context, theme).getValue(KeyboardColors.roles.getValue(role)),
            onPick = { color -> change { it.copy(colors = if (color == null) it.colors - role else it.colors + (role to color)) } },
            onDismiss = { editing = null },
        )
    }
    if (naming) {
        NameDialog(theme.name, onDismiss = { naming = false }) { name ->
            naming = false
            scope.launch {
                library.save(theme.copy(name = name))
                toast(R.string.theme_saved_done)
            }
        }
    }
    imported?.let { (t, bytes) ->
        val image = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
        GlassAlert(
            onDismissRequest = { imported = null },
            title = { Text(t.name.ifEmpty { stringResource(R.string.theme_unnamed) }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    KeyboardThumb(t.copy(image = image?.let { IMPORTED }), image, Modifier.fillMaxWidth().clip(RoundedCornerShape(thumbRound)))
                    Text(stringResource(R.string.theme_import_preview))
                }
            },
            confirmButton = {
                PillButton(tone = ButtonTone.FILLED, onClick = {
                    imported = null
                    scope.launch {
                        val name = bytes?.let { library.addImage(it) }
                        change { t.copy(image = name) }
                    }
                }) { Text(stringResource(R.string.theme_apply)) }
            },
            dismissButton = { PlainButton(onClick = { imported = null }) { Text(stringResource(R.string.ai_cancel)) } },
        )
    }
}

/** 缩略图的圆角跟着设置页自己的玻璃走。 */
private val thumbRound @Composable get() = if (plates().tidal) 20.dp else 9.dp

/** 一种玻璃：键盘缩略图和下面的名字。选中的一张外面套一圈强调色。 */
@Composable
private fun GlassCard(theme: Theme, picture: Bitmap?, on: Boolean, label: String, modifier: Modifier, pick: () -> Unit) {
    val round = thumbRound
    val accent = Color(plates().accent)
    val ring = animateFloatAsState(if (on) 1f else 0f, Springs.follow(plates().tidal), label = "ring")
    Column(
        modifier.sinks(depth = .035f, role = Role.RadioButton, onClick = pick).semantics(mergeDescendants = true) { selected = on },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        KeyboardThumb(
            theme, picture,
            Modifier.fillMaxWidth().drawBehind {
                val share = ring.value.coerceIn(0f, 1f)
                val out = RING_GAP.toPx() * share
                if (share > 0f) drawRoundRect(
                    accent, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(round.toPx() + out), Stroke(RING.toPx()), alpha = share,
                )
            }.clip(RoundedCornerShape(round)),
        )
        Text(
            label, fontSize = THUMB_LABEL, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
            color = if (on) accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 缩略图格子（玻璃与经典背景两组共用）：离上一行的距离、格子之间的间距和下面标签的字号。 */
private val THUMB_TOP = 2.dp
private val THUMB_GAP = 13.dp
private val THUMB_LABEL = 14.5.sp

/** 选中圈的粗细，和它离缩略图的距离。 */
private val RING = 2.4.dp
private val RING_GAP = 3.5.dp

/** 主题的每一种颜色，自己改过的标出来。经典一行一个色块，潮汐两列彩色水珠。 */
@Composable
private fun ColorList(theme: Theme, edit: (ColorRole) -> Unit) {
    val context = LocalContext.current
    val tidal = plates().tidal
    val palette = KeyboardColors.palette(context, theme)
    val own = stringResource(R.string.theme_color_own)
    fun colorOf(role: ColorRole) = palette.getValue(KeyboardColors.roles.getValue(role))
    Section(stringResource(R.string.theme_title), bare = tidal) {
        if (tidal) return@Section LinkGrid(
            ColorRole.entries.map { role -> LinkTile(null, Color(colorOf(role)), stringResource(role.label), own.takeIf { role in theme.colors }) { edit(role) } },
        )
        ColorRole.entries.forEachIndexed { i, role ->
            if (i > 0) RowDivider()
            BaseRow(stringResource(role.label), null, Modifier.pressRow { edit(role) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (role in theme.colors) Text(own, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Swatch(colorOf(role))
                    Chevron()
                }
            }
        }
    }
}

/** One input mode's theme: the current one, or a glass or saved theme picked from a menu. */
@Composable
private fun ModeTheme(mode: Mode, lib: ThemeLibraryData, pick: (String?) -> Unit) {
    val unnamed = stringResource(R.string.theme_unnamed)
    val ids = listOf(null) + KeyboardTheme.entries.map(ThemePresets::id) + lib.saved.map { it.id }
    val names = listOf(stringResource(R.string.theme_per_mode_same)) + KeyboardTheme.entries.map { glassName(it) } + lib.saved.map { it.theme.name.ifEmpty { unnamed } }
    val id = lib.modes[mode]
    // 旧主题的标识不在菜单里，按它换算成的玻璃显示。
    val at = ids.indexOf(id).takeIf { it >= 0 } ?: id?.let(ThemePresets::find)?.let { 1 + it.base.ordinal } ?: 0
    MenuRow(stringResource(mode.label), null, names, at) { pick(ids[it]) }
}

/** 一个保存的主题：强调色样品、名字，以及使用和删除。 */
@Composable
private fun SavedRow(saved: SavedTheme, use: () -> Unit, delete: () -> Unit) {
    val context = LocalContext.current
    val accent = remember(saved) { KeyboardColors.palette(context, saved.theme).getValue(R.color.kb_accent) }
    BaseRow(saved.theme.name.ifEmpty { stringResource(R.string.theme_unnamed) }, null, lead = { Swatch(accent) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlainButton(onClick = delete) { Text(stringResource(R.string.theme_delete), color = Color(plates().danger)) }
            PillButton(onClick = use) { Text(stringResource(R.string.theme_apply)) }
        }
    }
}

/** Picks a color for [role]: a swatch grid and a hex field, or back to the base's color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorDialog(role: ColorRole, initial: Int, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(ThemeFormat.formatColor(initial)) }
    val parsed = ThemeFormat.parseColor(text)
    GlassAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(role.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SWATCHES.forEach { argb ->
                        val hex = ThemeFormat.formatColor(argb.toInt())
                        Swatch(argb.toInt(), Modifier.sinks(depth = .16f) { text = hex }.semantics { contentDescription = hex; selected = parsed == argb.toInt() })
                    }
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_row_gap))) {
                    SoftField(text, { text = it.trim() }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.theme_color_hex)) }, isError = parsed == null)
                    Swatch(parsed ?: initial, Modifier.padding(bottom = if (plates().tidal) 5.dp else 9.dp))
                }
            }
        },
        confirmButton = { PillButton(enabled = parsed != null, tone = ButtonTone.FILLED, onClick = { onPick(parsed); onDismiss() }) { Text(stringResource(R.string.theme_color_use)) } },
        dismissButton = {
            PlainButton(onClick = { onPick(null); onDismiss() }) { Text(stringResource(R.string.theme_color_default)) }
            PlainButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) }
        },
    )
}

/** Asks for the name a theme is saved under. */
@Composable
private fun NameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    GlassAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.theme_save)) },
        text = { SoftField(name, { name = it.take(ThemeFormat.NAME_MAX) }, singleLine = true, label = { Text(stringResource(R.string.theme_name)) }) },
        confirmButton = { PillButton(enabled = name.isNotBlank(), tone = ButtonTone.FILLED, onClick = { onSave(name.trim()) }) { Text(stringResource(R.string.theme_save)) } },
        dismissButton = { PlainButton(onClick = onDismiss) { Text(stringResource(R.string.ai_cancel)) } },
    )
}
/** 两种玻璃显示的名字。 */
@Composable
internal fun glassName(glass: KeyboardTheme): String = stringResource(if (glass.tidal) R.string.theme_tide else R.string.theme_classic)

/** 经典背景样式的名字。 */
private val ClassicBackdrop.label get() = when (this) {
    ClassicBackdrop.AURORA -> R.string.backdrop_aurora
    ClassicBackdrop.SOFT -> R.string.backdrop_soft
    ClassicBackdrop.FROST -> R.string.backdrop_frost
    ClassicBackdrop.PEARL -> R.string.backdrop_pearl
}

/** 明暗选项的名字。 */
internal val ThemeShade.label get() = when (this) {
    ThemeShade.SYSTEM -> R.string.theme_system
    ThemeShade.LIGHT -> R.string.theme_light
    ThemeShade.DARK -> R.string.theme_dark
}

/** The label of a theme color. */
private val ColorRole.label: Int
    get() = when (this) {
        ColorRole.BACKGROUND -> R.string.theme_role_background
        ColorRole.KEY -> R.string.theme_role_key
        ColorRole.FUNCTION_KEY -> R.string.theme_role_function
        ColorRole.PRESSED_KEY -> R.string.theme_role_pressed
        ColorRole.TEXT -> R.string.theme_role_text
        ColorRole.SECONDARY_TEXT -> R.string.theme_role_secondary
        ColorRole.ACCENT -> R.string.theme_role_accent
        ColorRole.ON_ACCENT -> R.string.theme_role_on_accent
        ColorRole.CANDIDATE -> R.string.theme_role_candidate
        ColorRole.CANDIDATE_TEXT -> R.string.theme_role_candidate_text
    }

/**
 * Reads a picture the person picked, at most [PICTURE_MAX] bytes, scaled to at most
 * [PICTURE_PX] pixels on its long side and re-encoded as PNG.
 * Returns: the PNG bytes, or null when it is too big or not an image.
 * Notes: IO thread; the file is untrusted (true boundary).
 */
private fun readPicture(context: android.content.Context, uri: Uri): ByteArray? = try {
    val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, PICTURE_MAX) } ?: return null
    reencode(bytes)
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** Decodes [bytes] as an image no larger than [PICTURE_PX] on its long side and encodes it as PNG; null when it is not an image. */
internal fun reencode(bytes: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PICTURE_PX) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    return ByteArrayOutputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); out.toByteArray() }
}

/**
 * Reads a theme file the person picked (at most [ThemeLibraryFormat.EXPORT_MAX] bytes).
 * Returns: the theme and its re-encoded picture, or null when it is not a theme.
 */
private fun readTheme(context: android.content.Context, uri: Uri): Pair<Theme, ByteArray?>? = try {
    val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, ThemeLibraryFormat.EXPORT_MAX) } ?: return null
    val text = String(bytes, Charsets.UTF_8)
    ThemeLibraryFormat.import(text)?.let { (t, image) -> t to image?.let(::reencode) }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** Reads [input] up to [max] bytes. Returns: the bytes, or null when there are more. */
internal fun readCapped(input: java.io.InputStream, max: Long): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(BUFFER)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) return out.toByteArray()
        total += n
        if (total > max) return null
        out.write(buf, 0, n)
    }
}

private const val OPACITY_STEP = 5
private const val RADIUS_STEP = 2
private const val PREVIEW_PX = 800
private const val PICTURE_PX = 2048
private const val PICTURE_MAX = 20L shl 20
private const val BUFFER = 64 * 1024
private const val EXPORT_NAME = "kotomo-theme.json"
/** 导入预览里图片还没有存名字，用它表示主题带图。 */
private const val IMPORTED = "imported"

/** The color dialog's swatches: Kotomo's own picks across hues, light to dark. */
private val SWATCHES = listOf(
    0xFFFFFFFF, 0xFFF3F4F6, 0xFFD1D5DB, 0xFF6B7280, 0xFF374151, 0xFF111827, 0xFF000000,
    0xFFFDE2E4, 0xFFF4A6B7, 0xFFE0457B, 0xFFB3243F, 0xFFFFE8CC, 0xFFF7B267, 0xFFE07A1F,
    0xFFFFF4BF, 0xFFF2D04B, 0xFFE1F3DC, 0xFF7CC47F, 0xFF2E7D4F, 0xFFD7EEF7, 0xFF62B6D9,
    0xFF1F6FA8, 0xFFE2E4FB, 0xFF8B93E8, 0xFF3451C7, 0xFFEADCF7, 0xFFA77BD8, 0xFF5B2A86,
)
