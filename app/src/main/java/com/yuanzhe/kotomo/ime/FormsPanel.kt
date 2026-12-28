/**
 * [INPUT]: 依赖 Inflection 给出的词形、PanelParts 的版式和 GlassChips。
 * [OUTPUT]: FormsPanel 绘制一个词的各种变形和假名写法，回传用户选择。FormsView 描述它显示什么，formLabel 等给出名称。
 * [POS]: 由输入法服务挂载，从候选详情、候选页和逐段修改进入。语体标签支持点选、滑动和在卡片上横扫。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.Inflection.Form
import com.yuanzhe.kotomo.ime.Inflection.Kind
import com.yuanzhe.kotomo.ime.Inflection.LexicalCategory
import com.yuanzhe.kotomo.ime.Inflection.Register
/**
 * UI state driving [FormsPanel].
 *
 * Inputs: [target] holds the resolved word, surrounding sentence context (`prefix`/`suffix`), and
 * conjugated forms across registers; [allowScriptVariants] enables hiragana / katakana / half-width
 * katakana pills when inspecting an isolated word or segment without attached affixes.
 */
data class FormsView(
    val target: Inflection.Target,
    val allowScriptVariants: Boolean = target.prefix.isEmpty() && target.suffix.isEmpty(),
)

/** Maps a politeness [register] tab to its localized label string resource. */
fun registerLabel(register: Register): Int = when (register) {
    Register.PLAIN -> R.string.register_plain
    Register.POLITE -> R.string.register_polite
    Register.HONORIFIC -> R.string.register_honorific
    Register.HUMBLE -> R.string.register_humble
}

/** Maps a resolved word [kind] to its localized grammatical class summary. */
fun kindLabel(kind: Kind): Int = when (kind) {
    is Kind.Godan -> R.string.kind_godan
    is Kind.Ichidan -> R.string.kind_ichidan
    Kind.Kuru -> R.string.kind_kuru
    is Kind.Suru -> R.string.kind_suru
    is Kind.Adjective -> R.string.kind_adj_i
    Kind.NaAdjective -> R.string.kind_adj_na
    is Kind.Lexical -> when (kind.category) {
        LexicalCategory.NOUN -> R.string.kind_lex_noun
        LexicalCategory.PRONOUN -> R.string.kind_lex_pronoun
        LexicalCategory.ADVERB -> R.string.kind_lex_adverb
        LexicalCategory.EXPRESSION -> R.string.kind_lex_expression
    }
}

/** Maps a [form] entry to its default localized label in [FormsPanel]. */
fun formLabel(form: Form): Int = when (form) {
    Form.PLAIN -> R.string.form_plain
    Form.POLITE -> R.string.form_polite
    Form.MASU -> R.string.form_masu
    Form.MASEN -> R.string.form_masen
    Form.MASHITA -> R.string.form_mashita
    Form.MASENDESHITA -> R.string.form_masendeshita
    Form.MASHOU -> R.string.form_mashou
    Form.POTENTIAL_POLITE -> R.string.form_potential_polite
    Form.TE_KUDASAI -> R.string.form_te_kudasai
    Form.POLITE_NEGATIVE -> R.string.form_polite_negative
    Form.TE -> R.string.form_te
    Form.TA -> R.string.form_ta
    Form.NAI -> R.string.form_nai
    Form.PAST_NEGATIVE -> R.string.form_past_negative
    Form.BA -> R.string.form_ba
    Form.POTENTIAL -> R.string.form_potential
    Form.PASSIVE -> R.string.form_passive
    Form.CAUSATIVE -> R.string.form_causative
    Form.VOLITIONAL -> R.string.form_volitional
    Form.IMPERATIVE -> R.string.form_imperative
    Form.ADNOMINAL -> R.string.form_adnominal
    Form.ADVERBIAL -> R.string.form_adverbial
    Form.HONORIFIC_PLAIN -> R.string.form_honorific_plain
    Form.HONORIFIC -> R.string.form_honorific
    Form.HONORIFIC_ALT -> R.string.form_honorific_alt
    Form.HONORIFIC_PAST -> R.string.form_honorific_past
    Form.HONORIFIC_PASSIVE -> R.string.form_honorific_passive
    Form.HONORIFIC_REQUEST -> R.string.form_honorific_request
    Form.HUMBLE_PLAIN -> R.string.form_humble_plain
    Form.HUMBLE -> R.string.form_humble
    Form.HUMBLE_ALT -> R.string.form_humble_alt
    Form.HUMBLE_PAST -> R.string.form_humble_past
}

/** Converts katakana codepoints (`ァ`–`ヶ`) in [kana] to hiragana while leaving other text intact. */
private fun toHiragana(kana: String): String = buildString(kana.length) {
    for (ch in kana) {
        append(if (ch in '\u30A1'..'\u30F6') (ch.code - 0x60).toChar() else ch)
    }
}

/** Converts hiragana codepoints (`ぁ`–`ゖ`) in [kana] to katakana while leaving other text intact. */
private fun toKatakana(kana: String): String = buildString(kana.length) {
    for (ch in kana) {
        append(if (ch in '\u3041'..'\u3096') (ch.code + 0x60).toChar() else ch)
    }
}

/**
 * Displays Japanese verb/adjective conjugations, keigo registers, and curated lexical equivalents
 * inside the keyboard panel area (PLAN §10.1).
 *
 * Inputs: [view] supplies the resolved [Inflection.Target] and script-variant policy; [onPick]
 * receives `(committedSurface, segmentReading)` when the user selects a form card or script variant;
 * [onBack] closes the panel and restores the previous keyboard or segment view.
 * Notes: defaults to the first non-empty register (always [Register.PLAIN] when present so common
 * plain inflections such as `食べない` are visible without switching tabs), supports horizontal
 * swipe across available registers; a register without forms stays listed, dimmed.
 */
@Composable
fun FormsPanel(
    view: State<FormsView?>,
    onPick: (text: String, reading: String) -> Unit,
    onBack: () -> Unit,
) {
    val current = view.value ?: return
    val target = current.target
    val word = target.word

    val grouped = remember(current) { target.forms.groupBy { it.register } }
    val availableRegisters = remember(grouped) {
        Register.entries.filter { grouped[it].orEmpty().isNotEmpty() }
    }
    val initialRegister = availableRegisters.firstOrNull() ?: Register.PLAIN
    var selectedRegister by remember(current) { mutableStateOf(initialRegister) }
    if (selectedRegister !in availableRegisters && availableRegisters.isNotEmpty()) {
        selectedRegister = initialRegister
    }

    val scrollState = rememberScrollState()
    LaunchedEffect(current, selectedRegister) { scrollState.scrollTo(0) }

    val scriptVariants = remember(current) {
        if (!current.allowScriptVariants || target.prefix.isNotEmpty() || target.suffix.isNotEmpty()) {
            emptyList()
        } else {
            val reading = word.reading
            if (reading.none { it in '\u3041'..'\u3096' || it in '\u30A1'..'\u30F6' }) {
                emptyList()
            } else {
                listOf(
                    toHiragana(reading),
                    toKatakana(reading),
                    Inflection.halfWidthKatakana(reading),
                ).filter { it.isNotEmpty() }.distinct().takeIf { it.size >= 2 }.orEmpty()
            }
        }
    }

    val edge = dimensionResource(R.dimen.panel_side)
    Column(Modifier.fillMaxSize().panelGlass()) {
        PanelHead(stringResource(R.string.candidate_details_close), onBack, icon = R.drawable.ic_set_close) {
            Heading(target, Modifier.weight(1f))
            TextChips(Register.entries.map { stringResource(registerLabel(it)) }, selectedRegister.ordinal, { selectedRegister = Register.entries[it] }, Modifier.width(214.dp)) { Register.entries[it] in availableRegisters }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().pointerInput(current, availableRegisters) {
                if (availableRegisters.size <= 1) return@pointerInput
                var dragged = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f },
                    onHorizontalDrag = { _, by -> dragged += by },
                    onDragEnd = {
                        val at = availableRegisters.indexOf(selectedRegister)
                        val next = if (dragged <= -SWIPE.toPx()) at + 1 else if (dragged >= SWIPE.toPx()) at - 1 else at
                        availableRegisters.getOrNull(next)?.let { selectedRegister = it }
                    },
                )
            }.verticalScroll(scrollState).padding(horizontal = edge, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            grouped[selectedRegister].orEmpty().chunked(COLUMNS).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { item ->
                        val reading = if (target.prefix.isEmpty()) item.reading + target.suffix else item.reading
                        FormCell(item.text, stringResource(item.customLabel ?: formLabel(item.form)), item.text == target.currentSurface, Modifier.weight(1f)) { onPick(target.prefix + item.text + target.suffix, reading) }
                    }
                    repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (scriptVariants.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PanelNote(stringResource(R.string.forms_script_variants), Modifier.padding(start = 4.dp), 11.sp)
                scriptVariants.forEach { text -> GlassButton(text, Modifier.weight(1f).height(38.dp), face = if (text == target.currentSurface) Face.CHOSEN else Face.PLAIN, round = 19.dp, size = 16.sp) { onPick(text, word.reading) } }
            }
        }
    }
}

/** 词、读音和词类。词在句子里时，第二行改为整句预览。 */
@Composable
private fun Heading(target: Inflection.Target, modifier: Modifier) {
    val word = target.word
    val quiet = kbColor(R.color.kb_ink_secondary)
    val accent = Color(plates().accent)
    Column(modifier.padding(start = 2.dp)) {
        Text(word.text, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = Color(plates().ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (target.prefix.isNotEmpty() || target.suffix.isNotEmpty()) Text(
            buildAnnotatedString {
                append(target.prefix)
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(target.currentSurface) }
                append(target.suffix)
            },
            fontSize = 11.sp, lineHeight = 15.sp, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
        ) else Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (word.reading.isNotEmpty() && word.reading != word.text) Text(word.reading, fontSize = 11.sp, lineHeight = 15.sp, color = quiet, maxLines = 1)
            Text(stringResource(kindLabel(word.kind)), fontSize = 11.sp, lineHeight = 15.sp, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 一种变形：词在上，名称在下。 */
@Composable
private fun FormCell(text: String, label: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val face = if (chosen) Face.CHOSEN else Face.PLAIN
    Column(
        modifier.heightIn(min = 52.dp).glassCell(face = face, onClick = onClick).semantics(mergeDescendants = true) { role = Role.Button; selected = chosen }.padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(text, color = faceInk(face), fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 18.sp))
        Text(label, fontSize = 11.sp, lineHeight = 14.sp, color = if (chosen) faceInk(face).copy(alpha = .8f) else kbColor(R.color.kb_ink_secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 每行两种变形。横扫超过 [SWIPE] 换一种语体。 */
private const val COLUMNS = 2
private val SWIPE = 48.dp
