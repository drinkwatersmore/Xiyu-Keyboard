/**
 * [INPUT]: 依赖 ai 包 Translations 的模型状态与 Rows 的行。
 * [OUTPUT]: TranslationModels 按语言下载和删除本地翻译模型。
 * [POS]: 翻译页的一张卡片。只有用户点按才联网下载。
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
import com.yuanzhe.kotomo.ai.TranslateException
import com.yuanzhe.kotomo.ai.TranslateLang
import com.yuanzhe.kotomo.ai.Translations
import kotlinx.coroutines.launch

/**
 * Draws the AI page's list of translation language models on the device, each with Delete
 * (PLAN §11.1: the person controls what was downloaded).
 * Side effects: Delete removes that model through ML Kit.
 * Notes: shown only while AI is on, so nothing asks ML Kit while it is off; the list is read when
 * the section appears and after each deletion.
 */
@Composable
internal fun TranslationModels() {
    val scope = rememberCoroutineScope()
    val translations = remember { Translations() }
    DisposableEffect(translations) { onDispose { translations.close() } }
    var models by remember { mutableStateOf<Set<TranslateLang>?>(null) }
    var reads by remember { mutableIntStateOf(0) }
    LaunchedEffect(reads) { models = try { translations.downloaded() } catch (_: TranslateException) { emptySet() } }
    Section(stringResource(R.string.translate_models)) {
        val shown = models ?: return@Section
        if (shown.isEmpty()) Inset { Note(stringResource(R.string.translate_models_none)) }
        shown.sortedBy { it.ordinal }.forEachIndexed { i, lang ->
            if (i > 0) RowDivider()
            BaseRow(stringResource(R.string.translate_models_desc, stringResource(lang.label)), null) {
                PlainButton(onClick = {
                    scope.launch {
                        runCatching { translations.delete(lang) }
                        reads++
                    }
                }) { Text(stringResource(R.string.translate_models_delete)) }
            }
        }
    }
}

/** The name of a translation language as the keyboard's panel shows it. */
private val TranslateLang.label: Int
    get() = when (this) {
        TranslateLang.CHINESE -> R.string.translate_lang_chinese
        TranslateLang.ENGLISH -> R.string.ai_lang_english
        TranslateLang.JAPANESE -> R.string.ai_lang_japanese
    }
