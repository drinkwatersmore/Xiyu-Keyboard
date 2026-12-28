/**
 * [INPUT]: 依赖 Voice 的识别状态、SiriWaveView、PanelParts 的版式和 GlassPlates 的材质。
 * [OUTPUT]: VoicePanel 绘制识别状态、波形和麦克风，回传文字、标点、换行和删除。
 * [POS]: 由输入法服务挂载。经典是跳动的竖条和方形麦克风，潮汐是流动的波和一颗大水滴。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.ime

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.yuanzhe.kotomo.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
/**
 * Shows the voice typing panel in the keyboard's place (PLAN §12): what is being heard, the
 * microphone button, the languages and Back.
 *
 * Inputs: [start] the language it opens in, [chinese] the Chinese for the person's script;
 * [onAskPermission] opens Kotomo's screen that asks for the microphone; [onText] commits a final
 * result; [onBack] returns to the keys; [onPunctuation] and [onDelete] serve the punctuation row;
 * [listenAtOnce] starts listening as the panel opens; [onReady] plays the "speak now" cue when the
 * microphone and the model are ready; [fixing] says the online model is still checking what was
 * heard.
 * Notes: main thread. Nothing listens before the person taps the microphone; the recognizer is
 * closed when the panel goes away. A missing speech model is downloaded by the system only after
 * the person taps Download under the notice saying so.
 */
@Composable
fun VoicePanel(
    start: VoiceLang,
    chinese: VoiceLang,
    onAskPermission: () -> Unit,
    onText: (String) -> Unit,
    onBack: () -> Unit,
    onPunctuation: (String) -> Unit = onText,
    onDelete: () -> Unit = {},
    onEnter: () -> Unit = {},
    listenAtOnce: Boolean = false,
    onReady: () -> Unit = {},
    fixing: Boolean = false,
) {
    val context = LocalContext.current
    var lang by remember { mutableStateOf(start) }
    var state by remember { mutableStateOf(if (!Voice.available(context)) null else if (Voice.permitted(context)) VoiceState.IDLE else VoiceState.NO_PERMISSION) }
    var heard by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(0f) }
    var model by remember { mutableStateOf(VoiceModel.UNKNOWN) }
    val voice = remember {
        Voice(
            context,
            onState = { state = it; if (it != VoiceState.LISTENING && it != VoiceState.PREPARING) { heard = ""; level = 0f } },
            onPartial = { heard = it },
            onFinal = { heard = ""; onText(it) },
            onLevel = { level = it },
        )
    }
    DisposableEffect(voice) { onDispose { voice.close() } }
    LaunchedEffect(lang, state == VoiceState.NO_PERMISSION) { if (state != null) model = Voice.model(context, lang) }
    // Opened from the toolbar's microphone: listening starts without another tap.
    LaunchedEffect(Unit) {
        if (listenAtOnce && state == VoiceState.IDLE) {
            val m = Voice.model(context, lang)
            model = m
            if (m == VoiceModel.INSTALLED || m == VoiceModel.UNKNOWN) voice.start(lang)
        }
    }

    // The on-device model's download (Kotomo's own, about 1 GB) and what became of it.
    val offline = remember(lang) { Voice.useOffline(context, lang) }
    val progress by SpeechModel.progress.collectAsState()
    val failed by SpeechModel.failed.collectAsState()
    var listenAfterDownload by remember { mutableStateOf(listenAtOnce) }
    LaunchedEffect(progress, failed) {
        if (offline && progress == null && SpeechModel.ready(context) && model != VoiceModel.INSTALLED) {
            model = VoiceModel.INSTALLED
            if (listenAfterDownload && state == VoiceState.IDLE) voice.start(lang)
        } else if (offline && progress == null && failed && model == VoiceModel.DOWNLOADING) {
            model = VoiceModel.DOWNLOADABLE
        }
    }
    val needsModel = state == VoiceState.NEEDS_MODEL || model == VoiceModel.DOWNLOADABLE || model == VoiceModel.DOWNLOADING
    val message = when {
        state == null -> stringResource(R.string.voice_unavailable)
        state == VoiceState.NO_PERMISSION -> stringResource(R.string.voice_permission)
        model == VoiceModel.UNSUPPORTED -> stringResource(R.string.voice_unsupported)
        offline && model == VoiceModel.DOWNLOADING ->
            stringResource(R.string.voice_model_progress, ((progress ?: 0f) * 100).toInt())
        offline && needsModel && failed -> stringResource(R.string.voice_model_failed)
        offline && needsModel -> stringResource(R.string.voice_model_download)
        model == VoiceModel.DOWNLOADING -> stringResource(R.string.voice_downloading)
        needsModel -> stringResource(R.string.voice_needs_model)
        state == VoiceState.PREPARING -> stringResource(R.string.voice_preparing)
        state == VoiceState.LISTENING -> heard.ifEmpty { stringResource(R.string.voice_listening) }
        state == VoiceState.NO_MATCH -> stringResource(R.string.voice_no_match)
        state == VoiceState.FAILED -> stringResource(R.string.voice_fail)
        else -> stringResource(R.string.voice_tap)
    }
    val active = state == VoiceState.LISTENING || state == VoiceState.PREPARING
    // Ready to listen: a vibration and a rising chime say "speak now" (the words said while
    // getting ready are kept and recognized as well).
    var wasPreparing by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state == VoiceState.LISTENING && wasPreparing) onReady()
        wasPreparing = state == VoiceState.PREPARING
    }
    Column(Modifier.fillMaxSize().panelGlass().padding(bottom = 10.dp)) {
        PanelHead(stringResource(R.string.translate_back), onBack) {
            // The offline model hears all three languages as spoken; the system's recognizer needs to be told.
            if (offline) PanelTitle(stringResource(R.string.tool_voice))
            else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
                val langs = listOf(chinese to R.string.translate_lang_chinese, VoiceLang.JAPANESE to R.string.ai_lang_japanese, VoiceLang.ENGLISH to R.string.ai_lang_english)
                TextChips(langs.map { stringResource(it.second) }, langs.indexOfFirst { it.first == lang }, {
                    voice.stop()
                    if (state != null && state != VoiceState.NO_PERMISSION) state = VoiceState.IDLE
                    model = VoiceModel.UNKNOWN
                    lang = langs[it].first
                }, Modifier.width(222.dp))
            }
            HeadButton(R.drawable.ic_key_backspace, stringResource(R.string.key_backspace), onDelete)
        }
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            Message(message, heard.takeIf { state == VoiceState.LISTENING }.orEmpty(), state == VoiceState.PREPARING, fixing)
            when {
                offline && model == VoiceModel.DOWNLOADING -> GlassProgress(progress ?: 0f, Modifier.width(220.dp))
                state == null || model == VoiceModel.UNSUPPORTED || model == VoiceModel.DOWNLOADING -> Unit
                state == VoiceState.NO_PERMISSION -> GlassButton(stringResource(R.string.voice_allow), Modifier.width(200.dp).height(44.dp), face = Face.MAIN, onClick = onAskPermission)
                needsModel -> GlassButton(stringResource(R.string.ai_download), Modifier.width(200.dp).height(44.dp), face = Face.MAIN) {
                    voice.download(lang)
                    listenAfterDownload = true
                    model = VoiceModel.DOWNLOADING
                }
                plates().tidal -> {
                    val dark = plates().dark
                    AndroidView(
                        factory = { SiriWaveView(it, dark) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(66.dp),
                        update = { view ->
                            view.preparing = state == VoiceState.PREPARING
                            view.level = if (state == VoiceState.LISTENING) level else 0f
                            view.alpha = if (active) 1f else .5f
                        },
                    )
                }
                else -> LevelBars(level, state == VoiceState.LISTENING, Modifier.fillMaxWidth().padding(horizontal = 28.dp).height(66.dp))
            }
        }
        val marks = when (lang) {
            VoiceLang.JAPANESE -> listOf("、", "。", "…", "？", "！")
            VoiceLang.ENGLISH -> listOf(",", ".", "…", "?", "!")
            else -> listOf("，", "。", "、", "？", "！")
        }
        val ready = state != null && state != VoiceState.NO_PERMISSION && !needsModel && model != VoiceModel.UNSUPPORTED
        Dock(marks, active, state == VoiceState.LISTENING, ready, onPunctuation, onEnter) { if (active) voice.stop() else voice.start(lang) }
    }
}

/** 状态一行，听到的话另起一行。准备时文字慢慢明暗，不转圈。 */
@Composable
private fun Message(message: String, heard: String, preparing: Boolean, fixing: Boolean) {
    val breathe = rememberInfiniteTransition(label = "voice breathe")
    val glow = breathe.animateFloat(.45f, 1f, infiniteRepeatable(tween<Float>(900), RepeatMode.Reverse), label = "voice glow")
    val status = when {
        fixing -> stringResource(R.string.voice_fixing)
        heard.isNotEmpty() -> stringResource(R.string.voice_listening)
        else -> message
    }
    Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            status, if (preparing || fixing) Modifier.graphicsLayer { alpha = glow.value } else Modifier,
            fontSize = 14.sp, lineHeight = 19.sp, maxLines = 4, textAlign = TextAlign.Center, color = kbColor(if (fixing) R.color.kb_accent else R.color.kb_ink_secondary),
        )
        if (heard.isNotEmpty()) Text(heard, fontSize = 18.sp, lineHeight = 24.sp, maxLines = 2, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, color = Color(plates().ink))
    }
}

/** 经典的音量竖条。没在听时是一排圆点，听的时候两头低中间高，随 [level] 起伏。 */
@Composable
private fun LevelBars(level: Float, live: Boolean, modifier: Modifier) {
    val accent = Color(plates().accent)
    val loud = animateFloatAsState(if (live) .12f + .88f * level else 0f, spring(.8f, 320f), label = "loud")
    val phase = if (live) rememberInfiniteTransition(label = "bars").animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "phase") else null
    Canvas(modifier) {
        val pitch = 7.2.dp.toPx()
        val thick = 3.6.dp.toPx()
        val count = (size.width / pitch).toInt().coerceIn(1, BARS)
        val from = (size.width - (count - 1) * pitch) / 2
        val turn = phase?.value ?: 0f
        for (i in 0 until count) {
            val out = abs(i - (count - 1) / 2f) / (count / 2f)
            val wave = .55f + .45f * sin(i * 1.9f + turn * 2f) * sin(i * .7f - turn)
            val tall = thick + (size.height - thick) * loud.value * (1f - out * out) * wave.coerceIn(.12f, 1f)
            drawRoundRect(accent.copy(alpha = if (live) .4f + .6f * (1f - out) else .34f), Offset(from + i * pitch - thick / 2, (size.height - tall) / 2), Size(thick, tall), CornerRadius(thick / 2))
        }
    }
}

/**
 * 底部的麦克风和两边的标点、换行，一句话说完不用回到按键上。
 * 潮汐是一颗大水滴连着两边的长水滴。经典是一条分格的板，中间立着一块方形按钮。
 */
@Composable
private fun Dock(marks: List<String>, active: Boolean, listening: Boolean, ready: Boolean, onMark: (String) -> Unit, onEnter: () -> Unit, onMic: () -> Unit) {
    val plates = plates()
    val shape = remember(plates) { FusedShape(1.7f * plates.unit) }
    val tall = if (plates.tidal) 46.dp else 52.dp
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(MIC_ROOM.dp).drawBehind {
            val canvas = drawContext.canvas.nativeCanvas
            val u = plates.unit
            val h = tall.toPx()
            val top = (size.height - h) / 2
            val room = MIC_ROOM * u
            val side = (size.width - room) / 2
            if (plates.tidal) {
                val ball = 90f * u
                val drops = listOf(
                    Drop(0f, top, side + 4f * u, h, h / 2),
                    Drop((size.width - ball) / 2, (size.height - ball) / 2, ball, ball, ball / 2, 34f * u),
                    Drop(size.width - side - 4f * u, top, side + 4f * u, h, h / 2, 34f * u),
                )
                plates.water(canvas, shape.of(drops, 34f * u), drops)
            } else {
                plates.slab(canvas, 0f, top, size.width, h, 14f * u)
                for (i in 1..2) {
                    plates.rule(canvas, i * side / 3, top + 10f * u, 0f, h - 20f * u)
                    plates.rule(canvas, size.width - i * side / 3, top + 10f * u, 0f, h - 20f * u)
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).height(tall)) { marks.take(3).forEach { Mark(it) { onMark(it) } } }
            Mic(active, listening, ready, onMic)
            Row(Modifier.weight(1f).height(tall)) {
                marks.drop(3).forEach { Mark(it) { onMark(it) } }
                val enter = stringResource(R.string.key_enter)
                Box(Modifier.weight(1f).fillMaxHeight().bareCell(onClick = onEnter).semantics { role = Role.Button; contentDescription = enter }, contentAlignment = Alignment.Center) {
                    GlassIcon(R.drawable.ic_key_enter, Color(plates.ink), 20.dp)
                }
            }
        }
    }
}

/** 一个标点。 */
@Composable
private fun RowScope.Mark(mark: String, onClick: () -> Unit) = Box(Modifier.weight(1f).fillMaxHeight().bareCell(onClick = onClick).semantics { role = Role.Button }, contentAlignment = Alignment.Center) {
    Text(mark, fontSize = 18.sp, color = Color(plates().ink))
}

/** 麦克风。听的时候图标换成停止，外面多两圈描边。[ready] 为假时变淡并忽略点击。 */
@Composable
private fun Mic(active: Boolean, listening: Boolean, ready: Boolean, onClick: () -> Unit) {
    val plates = plates()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val depth = animateFloatAsState(if (pressed) 1f else 0f, if (pressed) spring(1f, 1500f) else pressSpring(plates.tidal), label = "mic")
    val label = stringResource(if (active) R.string.voice_stop else R.string.voice_start)
    val accent = Color(plates.accent)
    Box(
        Modifier.size(MIC_ROOM.dp).graphicsLayer { alpha = if (ready) 1f else .4f }.clickable(source, null, enabled = ready, onClick = onClick).semantics { role = Role.Button; contentDescription = label }.drawBehind {
            val canvas = drawContext.canvas.nativeCanvas
            val u = plates.unit
            val d = depth.value
            val move = if (plates.moving) d else 0f
            if (listening) for (i in 1..2) ring(accent.copy(alpha = .62f - .24f * i), (34f + 5f * i) * u, if (plates.tidal) null else (17f + 4f * i) * u)
            if (plates.tidal) {
                val w = 68f * u * (1f + .09f * move)
                val h = 68f * u * (1f - .08f * move)
                plates.ball(canvas, (size.width - w) / 2, (size.height - h) / 2, w, h, h / 2, plates.flow, (1f - .42f * d).coerceIn(0f, 1f))
            } else {
                val s = 68f * u * (1f - .06f * move)
                plates.slab(canvas, (size.width - s) / 2, (size.height - s) / 2, s, s, 17f * u, (.94f - .4f * d).coerceIn(0f, 1f), plates.accent, lift = 2f)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val ink = Color(plates.onAccent)
        if (active) Canvas(Modifier.size(20.dp)) { drawRoundRect(ink, cornerRadius = CornerRadius(5.dp.toPx())) }
        else GlassIcon(R.drawable.ic_tool_voice, ink, dimensionResource(R.dimen.voice_icon))
    }
}

/** 麦克风外的一圈描边。[corner] 为空时是圆。 */
private fun DrawScope.ring(color: Color, half: Float, corner: Float?) = drawRoundRect(
    color, Offset(size.width / 2 - half, size.height / 2 - half), Size(half * 2, half * 2), CornerRadius(corner ?: half), Stroke(1.4.dp.toPx()),
)

/** 音量竖条最多的根数，和麦克风占的宽高（dp）。 */
private const val BARS = 47
private const val MIC_ROOM = 96
