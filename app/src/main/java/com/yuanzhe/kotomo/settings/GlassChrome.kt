/**
 * [INPUT]: 依赖 Glass、GlassScroll、TideWater、页面栈与系统返回进度。
 * [OUTPUT]: GlassPage 摆放标题、返回和固定的预览，Wash 铺底色，PushStack 推入和退回页面。
 * [POS]: 每个设置页的外框。底部的标签栏和搜索在 TabBar。滚动后标题背后的内容几乎被遮住，只在标题行下面淡出。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.content.res.Resources
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import com.yuanzhe.kotomo.R
import com.yuanzhe.kotomo.ime.TideWater
import com.yuanzhe.kotomo.ime.Drop
import com.yuanzhe.kotomo.ime.plates
import kotlin.coroutines.cancellation.CancellationException

/** 页头里返回按钮和标题所占的高度。 */
private val HEAD_ROOM = 66.dp
/** 标题行下面，滚上来的内容从看不见到完全看见所用的距离。 */
private val TITLE_FADE = 18.dp
/** 标题行背后遮住内容的浓度。留一点点透，玻璃感还在，字不会和标题叠在一起读。 */
private const val TITLE_VEIL = .94f

/** Draws the glass button that leads back: 潮汐是一颗清水珠，按下压扁。经典是一块小方板。 */
@Composable
private fun BackButton(scene: GlassScene, onClick: () -> Unit) {
    val plates = plates()
    val press = rememberPress()
    val style = glassStyle()
    val label = stringResource(R.string.nav_back)
    Box(
        Modifier.size(if (plates.tidal) 48.dp else 42.dp).clickable(press.source, null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .glass(scene, style, if (plates.tidal) 9.dp else 5.dp, 1.dp, { .35f * press.depth + if (plates.tidal) .3f else 0f }) {
                val out = if (plates.moving) press.depth * (if (plates.tidal) 3.dp else (-2).dp).toPx() else 0f
                val down = if (plates.tidal) out else -out
                listOf(Drop(-out, down, size.width + 2 * out, size.height - 2 * down, if (plates.tidal) size.height else 12.dp.toPx()))
            },
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(R.drawable.ic_set_back), label, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.onSurface) }
}

/**
 * Lays out one page. 标签页有随内容滚走的大标题，滚动后在顶上变成小标题。子页面的标题始终在顶上居中，左边是返回。
 * Inputs: [back] is null on a tab's own page; [pinned] stays under the title while the rest scrolls
 * behind it (the keyboard preview).
 */
@Composable
internal fun GlassPage(
    title: String, scroll: ScrollState, back: (() -> Unit)?, modifier: Modifier = Modifier,
    pinned: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val scene = rememberGlassScene()
    val plates = plates()
    val ground = MaterialTheme.colorScheme.background
    val density = LocalDensity.current
    val inner = back != null || pinned != null
    val past = with(density) { (if (inner) 6.dp else 44.dp).toPx() }
    val small by remember(past) { derivedStateOf { scroll.value > past } }
    val shown by animateFloatAsState(if (small) 1f else 0f, Springs.page(), label = "title")
    var pinnedHeight by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().glassSource(scene)) {
            Wash(Modifier.fillMaxSize())
            // 键盘弹出时滚动区跟着变短，正在写的那一行自己滚到键盘上面。
            Column(Modifier.fillMaxSize().imePadding().glassScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier.statusBarsPadding().widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.settings_gutter)),
                    verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.settings_section_gap)),
                ) {
                    when {
                        pinned != null -> Spacer(Modifier.height(HEAD_ROOM + with(density) { pinnedHeight.toDp() }))
                        inner -> Spacer(Modifier.height(HEAD_ROOM - dimensionResource(R.dimen.settings_section_gap) + 6.dp))
                        else -> Text(
                            title, Modifier.padding(start = 4.dp, top = 26.dp).graphicsLayer { alpha = 1f - (scroll.value / past).coerceIn(0f, 1f) },
                            style = MaterialTheme.typography.headlineLarge,
                        )
                    }
                    content()
                    Spacer(Modifier.navigationBarsPadding().height(BAR_ROOM))
                }
            }
        }
        // The content fades out under the status bar and the small title, as at iOS's scroll edge.
        // Behind the title row it is nearly gone, so the title always reads; it fades only below the row
        // (device review 2026-12-28: the rows behind the title used to show through at about half strength).
        Box(Modifier.fillMaxWidth().drawBehind {
            val edge = ((size.height - TITLE_FADE.toPx()) / size.height).coerceIn(0f, 1f)
            drawRect(
                Brush.verticalGradient(0f to ground, edge to ground.copy(alpha = TITLE_VEIL), 1f to ground.copy(alpha = 0f)),
                alpha = shown,
            )
        }.statusBarsPadding().height(HEAD_ROOM + TITLE_FADE))
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = dimensionResource(R.dimen.settings_gutter), vertical = 6.dp).height(48.dp)) {
            if (back != null) Box(Modifier.align(Alignment.CenterStart)) { BackButton(scene, back) }
            Text(
                title, Modifier.align(Alignment.Center).padding(horizontal = 56.dp).graphicsLayer { if (!inner) { alpha = shown; translationY = (1f - shown) * 14f } },
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (pinned != null) Box(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = HEAD_ROOM).widthIn(max = 640.dp).fillMaxWidth()
                .padding(horizontal = dimensionResource(R.dimen.settings_gutter)).onSizeChanged { pinnedHeight = it.height },
        ) {
            val round = if (plates.tidal) 32.dp else 14.dp
            Box(
                Modifier.fillMaxWidth().glass(scene, round, glassStyle(solid = true), if (plates.tidal) 14.dp else 6.dp).clip(RoundedCornerShape(round)).drawWithContent {
                    drawContent()
                    if (plates.tidal) 1.dp.toPx().let { line ->
                        drawRoundRect(
                            Color.White.copy(alpha = if (plates.dark) .12f else .40f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line),
                            CornerRadius(round.toPx() - line / 2), style = Stroke(line),
                        )
                    }
                },
            ) { pinned() }
        }
    }
}

/* ==================== 底色 ==================== */

/** 潮汐底色缩到这么小再放大，光纹因此是柔的，整张图也只占一两 MB。 */
private const val WASH_SCALE = 3f

/** 最近用过的潮汐底色。每次推入新页面都要用，不重复生成。 */
private object TideWash {
    private var key: Any? = null
    private var image: ImageBitmap? = null

    /** 画一次静止的水光，铺满 [w]×[h] 像素。最后盖一层淡淡的 [ground]，让文字更清楚。 */
    fun of(resources: Resources, w: Float, h: Float, ground: Int, dark: Boolean): ImageBitmap {
        val now = listOf(w, h, ground, dark)
        image?.let { if (key == now) return it }
        val bitmap = createBitmap((w / WASH_SCALE).toInt().coerceAtLeast(1), (h / WASH_SCALE).toInt().coerceAtLeast(1))
        android.graphics.Canvas(bitmap).run {
            TideWater(resources, ground, dark).draw(this, bitmap.width.toFloat(), bitmap.height.toFloat(), WASH_TIME)
            drawColor(ColorUtils.setAlphaComponent(ground, 0x33))
        }
        return bitmap.asImageBitmap().also { image = it; key = now }
    }

    /** 选光纹漂到这一刻的样子，单位毫秒。 */
    private const val WASH_TIME = 1_003L
}

/** 页面的底色。潮汐是一幅静止的水光，经典是很浅的渐变和三团柔光。 */
@Composable
internal fun Wash(modifier: Modifier) {
    val plates = plates()
    val ground = MaterialTheme.colorScheme.background
    val resources = LocalContext.current.resources
    if (plates.tidal) return Spacer(modifier.drawWithCache {
        val image = TideWash.of(resources, size.width, maxOf(size.height, 760.dp.toPx()), ground.toArgb(), plates.dark)
        val to = IntSize(size.width.toInt(), maxOf(size.height, 760.dp.toPx()).toInt())
        // 光纹本来就是柔的，普通的放大已经看不出差别。更高的画质每个像素要多取十几次样，滚动时每帧都要付。
        onDrawBehind { clipRect { drawImage(image, dstSize = to, filterQuality = FilterQuality.Low) } }
    })
    val dark = plates.dark
    Spacer(modifier.drawWithCache {
        val base = Brush.verticalGradient(if (dark) listOf(Color(0xFF1A1C24), Color(0xFF0E0F14)) else listOf(Color(0xFFE9EEFC), Color(0xFFDFDDF0)))
        val strong = if (dark) .4f else .6f
        fun glow(color: Long, x: Float, y: Float, r: Float) = Color(color).let { Brush.radialGradient(listOf(it.copy(alpha = strong), it.copy(alpha = 0f)), Offset(x, y), r.dp.toPx()) }
        val glows = listOf(
            glow(if (dark) 0xFF35457F else 0xFFB4CBFF, 20.dp.toPx(), 60.dp.toPx(), 420f),
            glow(if (dark) 0xFF3A3566 else 0xFFCFC6F4, size.width + 10.dp.toPx(), size.height * .55f, 380f),
            glow(if (dark) 0xFF214456 else 0xFFBFE4F5, 40.dp.toPx(), size.height, 380f),
        )
        onDrawBehind {
            drawRect(base)
            glows.forEach { drawRect(it) }
        }
    })
}

/* ==================== 页面转场 ==================== */

/**
 * Draws the last of [pages] and lets pages push over each other as in iOS: a new one slides in
 * from the end while the one under it moves a quarter of the way and dims, and back the other way;
 * the system's back gesture drags it along.
 * Inputs: [pop] takes the last page away; [draw] draws a page, given its place in the stack.
 */
@Composable
internal fun <T> PushStack(pages: List<T>, pop: () -> Unit, modifier: Modifier = Modifier, draw: @Composable (T, Int) -> Unit) {
    /** The pages drawn: also the ones on their way out. */
    var drawn by remember { mutableStateOf(pages) }
    val depth = remember { Animatable(pages.lastIndex.toFloat()) }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val latest by rememberUpdatedState(pages)
    LaunchedEffect(pages.toList()) {
        val from = drawn
        val target = pages.lastIndex
        when {
            pages == from -> Unit
            // Another page in the same place (the list pane chose it, or search jumped): no slide.
            target >= 0 && target == from.lastIndex -> drawn = pages.toList()
            target > from.lastIndex -> {
                drawn = pages.toList()
                depth.snapTo(from.lastIndex.toFloat().coerceAtLeast(target - 1f))
            }
            else -> drawn = pages.toList() + from.drop(pages.size)
        }
        if (motionAllowed()) depth.animateTo(target.toFloat(), Springs.page()) else depth.snapTo(target.toFloat())
        drawn.drop(pages.size).forEachIndexed { i, gone -> holder.removeState("${pages.size + i}$gone") }
        drawn = pages.toList()
    }
    PredictiveBackHandler(enabled = pages.size > 1) { progress ->
        val last = latest.lastIndex.toFloat()
        try {
            progress.collect { depth.snapTo(last - it.progress * 0.6f) }
            pop()
        } catch (cancelled: CancellationException) {
            depth.animateTo(last, Springs.page())
            throw cancelled
        }
    }
    val dim = if (isSystemInDarkTheme()) 0.4f else 0.12f
    Box(modifier.fillMaxSize()) {
        drawn.forEachIndexed { i, page ->
            // Only the page in front and, while it moves, the one under it.
            val near by remember(i) { derivedStateOf { depth.value > i - 1f && (depth.value < i + 1f || (i == drawn.lastIndex && depth.value >= i)) } }
            if (!near) return@forEachIndexed
            androidx.compose.runtime.key(i, page) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val away = i - depth.value
                        translationX = if (away > 0) away * size.width else away * size.width * 0.25f
                    }.drawWithContent {
                        drawContent()
                        val under = (depth.value - i).coerceIn(0f, 1f)
                        if (under > 0f) drawRect(Color.Black.copy(alpha = dim * under))
                    }.pointerInput(Unit) { detectTapGestures { } },
                ) { holder.SaveableStateProvider("$i$page") { draw(page, i) } }
            }
        }
    }
}
