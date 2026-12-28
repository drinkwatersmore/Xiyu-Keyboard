/**
 * [INPUT]: 依赖 SettingsStore 与 Okio 存储的临时偏好文件。
 * [OUTPUT]: 验证原始偏好导出再恢复后，值、类型和未知键都不变。
 * [POS]: 备份里设置部分的主机测试。用 Okio 存储，Windows 主机才能反复写入。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/** Covers the settings part of a backup (T19-roundtrip, PLAN §11.6): every value and its type, unknown keys included. */
class SettingsRawTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun rawExportRestoresEveryValue() = runBlocking { // T19-roundtrip
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        // 用 Okio 存取：Windows 主机上 File.renameTo 不能覆盖已有文件，默认存储在这里写不了第二次。
        val data = PreferenceDataStoreFactory.create(OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { File(folder.root, "s.preferences_pb").toOkioPath() }, scope = scope)
        val store = SettingsStore(data, scope)
        store.update { it.copy(incognito = true, split = SplitLayout.NEVER) }
        data.updateData { it.toMutablePreferences().apply { this[stringPreferencesKey("future.key")] = "kept"; this[intPreferencesKey("future.n")] = 7 } }
        val raw = store.exportRaw()
        store.update { it.copy(incognito = false, split = SplitLayout.ALWAYS) }
        data.updateData { it.toMutablePreferences().apply { remove(stringPreferencesKey("future.key")) } }
        assert(store.importRaw(raw))
        val s = store.flow.first { it.incognito }
        assertEquals(SplitLayout.NEVER, s.split)
        val prefs = data.data.first()
        assertEquals("kept", prefs[stringPreferencesKey("future.key")])
        assertEquals(7, prefs[intPreferencesKey("future.n")])
        // Negative: text that is not an export changes nothing.
        assertFalse(store.importRaw("""{"hello":1}"""))
        assertEquals(SplitLayout.NEVER, store.current.split)
        scope.cancel()
    }
}
