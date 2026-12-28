/**
 * [INPUT]: 依赖 ThemeFormat、应用文件和输入模式。
 * [OUTPUT]: ThemeLibrary 保存用户的主题、背景图片和各输入模式使用的主题。ThemePresets 给出两种内置玻璃。ThemeLibraryFormat 读写主题库与分享文件。
 * [POS]: 按稳定标识解析主题，显示名称由 ThemeEditor 本地化。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.content.Context
import com.yuanzhe.kotomo.dictionary.Json
import com.yuanzhe.kotomo.dictionary.list
import com.yuanzhe.kotomo.dictionary.obj
import com.yuanzhe.kotomo.dictionary.str
import com.yuanzhe.kotomo.ime.Mode
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One theme the person saved, under its [id] (`saved.<uuid>`). */
data class SavedTheme(val id: String, val theme: Theme)


/**
 * Holds the saved themes and the theme each input mode uses (PLAN §11.4: different languages can
 * use different themes), as the file `files/themes/library.json` stores them.
 *
 * Notes: [modes] maps a mode to a saved or built-in theme id; a mode without one uses the current
 * theme. [extra] keeps unknown members.
 */
data class ThemeLibraryData(
    val saved: List<SavedTheme> = emptyList(),
    val modes: Map<Mode, String> = emptyMap(),
    val extra: Map<String, Any?> = emptyMap(),
) {
    /** Returns the theme [id] names (saved or built-in), or null when it is gone. */
    fun find(id: String): Theme? = saved.firstOrNull { it.id == id }?.theme ?: ThemePresets.find(id)

    /**
     * Returns the theme [mode] uses: its own one when set and still there, otherwise [current].
     * Notes: 内置玻璃自己不带明暗，沿用当前主题的选择。
     */
    fun forMode(mode: Mode, current: Theme): Theme {
        val id = modes[mode] ?: return current
        saved.firstOrNull { it.id == id }?.let { return it.theme }
        val preset = ThemePresets.find(id) ?: return current
        return if (preset.shade == ThemeShade.SYSTEM) preset.copy(shade = current.shade) else preset
    }
}

/** 内置的两种玻璃，标识是 `builtin.<名字>`。旧版的标识仍能读出，落在两种玻璃之一。 */
object ThemePresets {
    private const val PREFIX = "builtin."

    /** 某种玻璃的标识。 */
    fun id(glass: KeyboardTheme) = PREFIX + glass.key

    fun find(id: String): Theme? = id.takeIf { it.startsWith(PREFIX) }?.let { KeyboardTheme.resolve(it.removePrefix(PREFIX)) }
        ?.let { (glass, shade) -> Theme(base = glass, shade = shade) }
}

/**
 * Maps the theme library and exported theme files to and from JSON.
 * Notes: pure Kotlin; unit-tested. The layout is documented in `doc/en-us/settings-format.md`.
 */
internal object ThemeLibraryFormat {
    /** The library file's format version this build writes. */
    const val VERSION = 1
    private const val FORMAT = "format_version"
    private const val UPDATED = "updated_utc_ms"
    private const val THEMES = "themes"
    private const val MODES = "modes"
    private const val ID = "id"
    private val KNOWN = setOf(FORMAT, UPDATED, THEMES, MODES)
    /** The export-only member holding the background image, base64-encoded PNG. */
    const val IMAGE_DATA = "background_image_png"
    /** The largest export or import read, in bytes (a theme with its picture). */
    const val EXPORT_MAX = 12L shl 20
    /** The most themes kept. */
    const val SAVED_MAX = 100
    private val SAVED_ID = Regex("saved\\.[0-9a-f-]{36}")

    /**
     * Reads the library file.
     * Returns: the library (unreadable themes and unknown modes left out); null for text that is
     * not a JSON object.
     */
    fun read(text: String): ThemeLibraryData? {
        @Suppress("UNCHECKED_CAST")
        val o = runCatching { Json.parse(text) }.getOrNull() as? Map<String, Any?> ?: return null
        val saved = o.list(THEMES).orEmpty().mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val id = m.str(ID)?.takeIf { SAVED_ID.matches(it) } ?: return@mapNotNull null
            ThemeFormat.read(Json.write(m - ID))?.let { SavedTheme(id, it) }
        }.distinctBy { it.id }.take(SAVED_MAX)
        val modes = o.obj(MODES).orEmpty().mapNotNull { (k, v) ->
            val mode = Mode.entries.firstOrNull { it.name.lowercase() == k } ?: return@mapNotNull null
            (v as? String)?.let { mode to it }
        }.toMap()
        return ThemeLibraryData(saved, modes, o.filterKeys { it !in KNOWN || it == FORMAT })
    }

    /** Writes the library; the format version never goes below one a newer build wrote. */
    fun write(lib: ThemeLibraryData, nowUtcMs: Long): String {
        val out = LinkedHashMap<String, Any?>()
        out[FORMAT] = maxOf((lib.extra[FORMAT] as? Long)?.toInt() ?: 0, VERSION)
        out[UPDATED] = nowUtcMs
        out[THEMES] = lib.saved.map { linkedMapOf<String, Any?>(ID to it.id) + ThemeFormat.toMap(it.theme, nowUtcMs) }
        out[MODES] = lib.modes.entries.associate { (m, id) -> m.name.lowercase() to id }
        lib.extra.forEach { (k, v) -> if (k !in KNOWN) out[k] = v }
        return Json.write(out, indent = true)
    }

    /**
     * Writes [theme] as a file to share: its JSON with the picture's PNG bytes [image] inside.
     */
    fun export(theme: Theme, image: ByteArray?, nowUtcMs: Long): String {
        val m = LinkedHashMap(ThemeFormat.toMap(theme.copy(image = null), nowUtcMs))
        if (image != null) m[IMAGE_DATA] = Base64.getEncoder().encodeToString(image)
        return Json.write(m, indent = true)
    }

    /**
     * Reads a shared theme file.
     * Returns: the theme (without an image name) and the picture's bytes when it has one (the
     * caller checks they decode as an image), or null when the text is not a theme.
     */
    fun import(text: String): Pair<Theme, ByteArray?>? {
        @Suppress("UNCHECKED_CAST")
        val o = runCatching { Json.parse(text) }.getOrNull() as? Map<String, Any?> ?: return null
        if (o["format_version"] == null || o["base"] == null) return null
        val theme = ThemeFormat.read(text)?.copy(image = null) ?: return null
        val bytes = o.str(IMAGE_DATA)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
        return theme.copy(extra = theme.extra - IMAGE_DATA) to bytes
    }
}

/**
 * Keeps the theme library in `files/themes/library.json` and the background pictures in
 * `files/themes/images/`, for the settings app and the keyboard in the same process.
 *
 * Notes: one instance per process ([get]); [state] never touches the disk. Writes run one at a
 * time on the IO dispatcher through a temporary file and an atomic replace. A damaged file is set
 * aside (`.unreadable`) and the library starts empty.
 */
class ThemeLibrary private constructor(private val dir: File) {
    private val file = File(dir, FILE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val _state = MutableStateFlow(ThemeLibraryData())

    /** The library as last read or written. */
    val state: StateFlow<ThemeLibraryData> = _state

    init {
        scope.launch { lock.withLock { _state.value = readVersioned(file, ThemeLibraryFormat::read) ?: ThemeLibraryData() } }
    }

    /** The folder of the background pictures. */
    val images: File get() = File(dir, IMAGES)

    /**
     * Applies [transform] and writes the result.
     * Side effects: rewrites the library file; [state] emits.
     */
    suspend fun update(transform: (ThemeLibraryData) -> ThemeLibraryData) = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = transform(_state.value)
            if (next != _state.value) {
                writeAtomically(file, ThemeLibraryFormat.write(next, System.currentTimeMillis()))
                _state.value = next
            }
        }
    }

    /** Saves [theme] as a new library theme. Returns: its id. */
    suspend fun save(theme: Theme): String {
        val id = "saved." + UUID.randomUUID()
        update { it.copy(saved = (it.saved + SavedTheme(id, theme)).takeLast(ThemeLibraryFormat.SAVED_MAX)) }
        return id
    }

    /** Deletes saved theme [id] and releases the modes that used it. */
    suspend fun delete(id: String) = update { lib ->
        lib.copy(saved = lib.saved.filter { it.id != id }, modes = lib.modes.filterValues { it != id })
    }

    /** Stores [png] as a new background picture. Returns: its file name. */
    suspend fun addImage(png: ByteArray): String = withContext(Dispatchers.IO) {
        val name = UUID.randomUUID().toString().replace("-", "").take(IMAGE_ID) + ".png"
        writeAtomically(File(images, name), png)
        name
    }

    /** Returns the bytes of background picture [name], or null. */
    fun image(name: String?): File? = name?.let { File(images, it) }?.takeIf { it.isFile }

    /**
     * Deletes the pictures no theme uses any more.
     * Inputs: [current] is the current theme, whose picture stays.
     */
    suspend fun dropUnused(current: Theme) = withContext(Dispatchers.IO) {
        val used = (_state.value.saved.map { it.theme.image } + current.image).filterNotNull().toSet()
        images.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }

    companion object {
        private const val FILE = "library.json"
        private const val IMAGES = "images"
        private const val IMAGE_ID = 24

        @Volatile private var instance: ThemeLibrary? = null

        /** Returns the process's library, reading its file on first use (background thread). */
        fun get(context: Context): ThemeLibrary = instance ?: synchronized(this) {
            instance ?: ThemeLibrary(File(context.applicationContext.filesDir, "themes")).also { instance = it }
        }
    }
}
