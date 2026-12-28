/**
 * [INPUT]: 依赖 InkRecognizer 的模型状态与 Rows 的行。
 * [OUTPUT]: HandwritingModels 按语言下载和删除手写模型。
 * [POS]: 手写页的一张卡片。只有用户点按才联网下载。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.InkException
import com.yuanzhe.kotomo.ime.InkLang
import com.yuanzhe.kotomo.ime.InkRecognizer
import kotlinx.coroutines.launch

/**
 * Draws the Keys page's list of handwriting models on the device, each with Delete (PLAN §12: the
 * person controls what was downloaded).
 * Side effects: Delete removes that model through ML Kit.
 * Notes: the list is read when the section appears and after each deletion; it asks ML Kit only
 * which models are stored, nothing goes over the network.
 */
@Composable
internal fun HandwritingModels() {
    val scope = rememberCoroutineScope()
    val recognizer = remember { InkRecognizer() }
    DisposableEffect(recognizer) { onDispose { recognizer.close() } }
    var models by remember { mutableStateOf<Set<InkLang>?>(null) }
    var reads by remember { mutableIntStateOf(0) }
    LaunchedEffect(reads) { models = try { recognizer.downloaded() } catch (_: InkException) { emptySet() } }
    Section(stringResource(R.string.hw_models)) {
        val shown = models ?: return@Section
        if (shown.isEmpty()) Inset { Note(stringResource(R.string.hw_models_none)) }
        shown.sortedBy { it.ordinal }.forEachIndexed { i, lang ->
            if (i > 0) RowDivider()
            BaseRow(stringResource(R.string.translate_models_desc, stringResource(lang.label)), null) {
                PlainButton(onClick = {
                    scope.launch {
                        runCatching { recognizer.delete(lang) }
                        reads++
                    }
                }) { Text(stringResource(R.string.translate_models_delete)) }
            }
        }
    }
}

/** The name of a handwriting language in the settings. */
private val InkLang.label: Int
    get() = when (this) {
        InkLang.CHINESE_CN -> R.string.hw_lang_cn
        InkLang.CHINESE_TW -> R.string.hw_lang_tw
        InkLang.CHINESE_HK -> R.string.hw_lang_hk
        InkLang.JAPANESE -> R.string.hw_lang_ja
    }
