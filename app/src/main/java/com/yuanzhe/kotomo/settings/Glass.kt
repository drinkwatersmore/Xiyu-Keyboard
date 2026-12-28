/**
 * [INPUT]: 依赖 plates() 的主题画笔、Fusion 的水滴轮廓、Membrane 的起伏、GlassLook 和 Android 绘图能力。
 * [OUTPUT]: Modifier.glass 画一块或几块粘连的玻璃，透出并折射后面的内容。GlassScene 保存后面的画面。
 * [POS]: 底栏、弹出菜单和搜索复用同一场景，底栏用其中最清的一种，外面还包一张膜。潮汐的玻璃连同阴影和反光由一个着色器一次画完，不描线。
 * [PROTOCOL]: Update this header on change, then check AGENTS.md
 */
package com.yuanzhe.kotomo.settings

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yuanzhe.kotomo.ime.Drop
import com.yuanzhe.kotomo.ime.Membrane
import com.yuanzhe.kotomo.ime.plates
import kotlin.math.ceil
import kotlin.math.floor

/** The glass look in force ([Settings.glass]) for everything drawn with [glass]. */
internal val LocalGlassLook = staticCompositionLocalOf { GlassLook.CLEAR }

/**
 * What lies behind the glass: the picture of everything drawn inside [glassSource], which pieces
 * of [glass] over it blur and bend.
 */
@Stable
internal class GlassScene(internal val layer: GraphicsLayer) {
    /** Where the source sits in the window. */
    internal var origin by mutableStateOf(Offset.Zero)
}

/** Remembers a scene for one source and the glass over it. */
@Composable
internal fun rememberGlassScene(): GlassScene {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassScene(layer) }
}

/** Draws the content and keeps its picture in [scene]; glass over it must be drawn after it, as a sibling. */
internal fun Modifier.glassSource(scene: GlassScene): Modifier = this
    .onGloballyPositioned { scene.origin = it.positionInRoot() }
    .drawWithContent {
        scene.layer.record { this@drawWithContent.drawContent() }
        drawLayer(scene.layer)
    }

/**
 * How a piece of glass treats what is behind it: [blur] softens it, [tint] is the glass's own
 * colour over it, [bend] how far the rim displaces it (a lens' edge) within [edge] of the border,
 * and [fringe] how much more the rim bends blue than red. [calm] 压低后面特别亮的地方，暗处不动：
 * 玻璃不用染深，上面的白字也看得清。
 */
internal data class GlassStyle(val blur: Dp, val tint: Color, val edge: Dp, val bend: Dp, val fringe: Float, val calm: Float = 0f)

/**
 * The glass of bars, buttons and menus in the look and the light or dark mode in force. [solid] is for text to be read on.
 * [thin] 是潮汐底栏用的清水：几乎不染色，模糊更轻，后面的内容看得见。用户选了加实的玻璃，或手机没有着色器时不变清。
 */
@Composable
internal fun glassStyle(solid: Boolean = false, thin: Boolean = false): GlassStyle {
    val plates = plates()
    val clear = LocalGlassLook.current == GlassLook.CLEAR
    val water = thin && !solid && clear && plates.tidal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val base = if (plates.tidal) {
        if (!plates.dark) Color(0xFFF2FEFF) else if (water) Color(0xFF2C5468) else Color(0xFF143049)
    } else if (plates.dark) Color(0xFF24262E) else Color.White
    val alpha = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> 0.95f
        solid -> if (clear) 0.70f else 0.88f
        !clear -> 0.80f
        water -> if (plates.dark) 0.14f else 0.20f
        plates.tidal -> if (plates.dark) 0.42f else 0.40f
        else -> if (plates.dark) 0.60f else 0.66f
    }
    val tint = base.copy(alpha = alpha)
    return when {
        !plates.tidal -> GlassStyle(if (clear) 15.dp else 25.dp, tint, 9.dp, if (clear) 7.dp else 3.dp, .02f)
        water -> GlassStyle(5.dp, tint, 16.dp, 22.dp, 0.10f, calm = if (plates.dark) 1.8f else 0f)
        clear -> GlassStyle(if (solid) 18.dp else 9.dp, tint, 16.dp, 22.dp, 0.10f)
        else -> GlassStyle(26.dp, tint, 10.dp, 6.dp, 0f)
    }
}

/** Puts one rounded piece of glass of the content's size behind it. [radius] is the corner radius. */
@Composable
internal fun Modifier.glass(
    scene: GlassScene, radius: Dp, style: GlassStyle = glassStyle(), shadow: Dp = 10.dp, clear: () -> Float = { 0f },
): Modifier = glass(scene, style, shadow, 1.dp, clear) { listOf(Drop(0f, 0f, size.width, size.height, radius.toPx())) }

/**
 * Puts glass behind the content: the part of [scene] under it, blurred and bent at the rim like a
 * lens, the glass's tint, its edges and a soft shadow.
 * Inputs: [drops] gives the pieces in the content's pixels, read while drawing; pieces near enough
 * flow into one ([neck]). [clear] turns the glass clearer, up to 1 while it is pressed. [skin] 是包在外面的膜，
 * 整条轮廓随它鼓出和凹进，边里透出一道水色的膜壁。
 * Notes: the lens is an AGSL shader (Android 13), which on 潮汐 also pours the tint, the light and
 * the shadow, so nothing is stroked while a page moves; Android 12 only blurs, and before that the glass
 * is a nearly opaque panel. Content is not clipped, so it may grow beyond the glass. 折射用的距离场
 * 与 Fusion 相同，最多算 [LENS_DROPS] 颗。更多的水滴照常显示，只是不参与折射。
 */
@Composable
internal fun Modifier.glass(
    scene: GlassScene, style: GlassStyle, shadow: Dp, neck: Dp, clear: () -> Float = { 0f }, skin: Membrane? = null, drops: DrawScope.() -> List<Drop>,
): Modifier {
    val piece = rememberGraphicsLayer()
    val plates = plates()
    val shape = rememberShape()
    val lens = remember {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null else try {
            GlassLens()
        } catch (_: IllegalArgumentException) {
            // 部分图形后端无法编译子着色器。沿用 Android 12 的模糊和反光。
            null
        }
    }
    var at by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { at = it.positionInRoot() }
        .drawBehind {
            val pieces = drops().filter { it.w > 1f && it.h > 1f }
            if (pieces.isEmpty()) return@drawBehind
            val thin = clear().coerceIn(0f, 1f)
            // 读过 stamp，膜一动这里就重画。
            val out = if (skin != null && skin.stamp > 0) skin.most else 0f
            if (plates.tidal && lens != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val pour = GlassPour(style.tint.copy(alpha = style.tint.alpha + (THIN - style.tint.alpha) * thin), plates.dark, shadow.toPx(), density, thin, style.calm)
                val margin = maxOf(style.blur.toPx() + neck.toPx() / 6, pour.reach) + out
                return@drawBehind behind(scene, piece, at, pieces, margin) { lens.effect(pieces, neck.toPx(), it, style.edge.toPx(), style.bend.toPx(), style.fringe, pour, skin).over(softened(style)) }
            }
            val outline = shape.of(pieces, neck.toPx(), skin = skin)
            softShadow(outline, shadow.toPx(), if (plates.dark) 0.34f else 0.13f)
            // The picture reaches a little beyond the glass, so its blur has no hard edge.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) clipPath(outline.asComposePath()) {
                behind(scene, piece, at, pieces, style.blur.toPx() + neck.toPx() / 6 + out) {
                    if (lens == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) softened(style)
                    else lens.effect(pieces, neck.toPx(), it, style.edge.toPx(), style.bend.toPx(), style.fringe).over(softened(style))
                }
            }
            if (plates.tidal) {
                plates.water(native, outline, pieces, thin, style.tint.toArgb(), style.tint.alpha, rim = GLASS_RIM)
                if (skin != null) plates.wall(native, outline, 1f)
                return@drawBehind
            }
            clipPath(outline.asComposePath()) {
                drawRect(style.tint, alpha = 1f - .5f * thin)
                // Light gathers at the top of the glass.
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (plates.dark) 0.05f else 0.24f), Color.Transparent), endY = size.height * 0.55f))
            }
            pieces.forEach { rim(it, plates.dark) }
        }
}

/**
 * Draws the part of [scene] behind [pieces] and [margin] pixels around them through [effect], which
 * is given the picture's corner.
 * Notes: 边界取 [GRID] 的整倍数。底栏缩小时形状每帧在变，图层大小不变就不用每帧重新分配。
 */
@RequiresApi(Build.VERSION_CODES.S)
private inline fun DrawScope.behind(scene: GlassScene, piece: GraphicsLayer, at: Offset, pieces: List<Drop>, margin: Float, effect: (Offset) -> RenderEffect) {
    val left = floor((pieces.minOf { it.x } - margin) / GRID) * GRID
    val top = floor((pieces.minOf { it.y } - margin) / GRID) * GRID
    val right = ceil((pieces.maxOf { it.right } + margin) / GRID) * GRID
    val bottom = ceil((pieces.maxOf { it.bottom } + margin) / GRID) * GRID
    val from = at - scene.origin + Offset(left, top)
    piece.record(size = IntSize((right - left).toInt(), (bottom - top).toInt())) {
        translate(-from.x, -from.y) { drawLayer(scene.layer) }
    }
    piece.renderEffect = effect(Offset(left, top)).asComposeRenderEffect()
    translate(left, top) { drawLayer(piece) }
}

/** 玻璃后面的画面按这个边长取整，单位像素。 */
private const val GRID = 64f

/** 按到底时玻璃自己的颜色还剩多少，与 GlassPlates 的水一致。 */
private const val THIN = .10f

/** 没有着色器时，潮汐玻璃边上的白光只留这么多。 */
private const val GLASS_RIM = .25f

/** Draws a blurred shadow [spread] pixels wide around [outline], a little lowered. */
private fun DrawScope.softShadow(outline: android.graphics.Path, spread: Float, alpha: Float) {
    if (spread <= 0f) return
    val steps = 6
    val path = outline.asComposePath()
    translate(top = spread * .3f) {
        for (i in steps downTo 1) {
            drawPath(path, Color.Black.copy(alpha = alpha / steps * (1.15f - i.toFloat() / steps)), style = Stroke(2 * spread * i / steps, join = StrokeJoin.Round))
        }
    }
}

/** 经典玻璃的边：上沿亮，两侧淡，下沿一线反光，外面一圈细灰线。 */
private fun DrawScope.rim(d: Drop, dark: Boolean) {
    val width = 1.dp.toPx()
    val corner = d.r.coerceAtMost(minOf(d.w, d.h) / 2)
    val top = Color.White.copy(alpha = if (dark) 0.34f else 0.95f)
    val side = Color.White.copy(alpha = if (dark) 0.08f else 0.35f)
    val bottom = Color.White.copy(alpha = if (dark) 0.18f else 0.75f)
    drawRoundRect(
        Brush.verticalGradient(0f to top, 0.45f to side, 1f to bottom, startY = d.y, endY = d.bottom),
        Offset(d.x + width / 2, d.y + width / 2), Size(d.w - width, d.h - width), CornerRadius(corner - width / 2), style = Stroke(width),
    )
    if (!dark) drawRoundRect(Color(0xFF1B2450).copy(alpha = 0.10f), Offset(d.x, d.y), Size(d.w, d.h), CornerRadius(corner), style = Stroke(width * .6f))
}

/** Builds the blur and the livelier colours of [style]; the lens goes over them where there is one. */
@RequiresApi(Build.VERSION_CODES.S)
private fun DrawScope.softened(style: GlassStyle): RenderEffect {
    val radius = style.blur.toPx()
    return RenderEffect.createColorFilterEffect(if (style.calm > 0f) CALM else VIVID, RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
}

/** Applies this effect to what [first] gives. */
@RequiresApi(Build.VERSION_CODES.S)
private fun RenderEffect.over(first: RenderEffect): RenderEffect = RenderEffect.createChainEffect(this, first)

/** Colours seen through the glass come out a little stronger. */
private val VIVID = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(1.35f) })

/** 清水底栏只比原色鲜一点。再鲜，深色页面上的底栏会发蓝发暗。 */
private val CALM = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(1.1f) })

/** 折射最多跟随这么多颗水滴。底栏的栏身、搜索和关闭正好三颗。 */
private const val LENS_DROPS = 3

/**
 * 潮汐玻璃除折射以外的样子，由着色器一次画完：[tint] 是玻璃的颜色，[spread] 是阴影的宽，[clear] 是按下的程度，
 * [calm] 是后面亮处压低多少。
 * 边上没有白线。上下两端各有一片柔光，只有朝上的边带一点反光，其余靠折射和阴影分出轮廓。
 */
private class GlassPour(val tint: Color, dark: Boolean, val spread: Float, val unit: Float, clear: Float, val calm: Float) {
    /** 阴影最远伸到玻璃外多远。 */
    val reach = spread * 1.3f + 3f * unit
    val shade = if (dark) Color(0f, 0f, 0f, .34f) else Color(.02f, .20f, .30f, .26f)
    /** 膜壁的颜色。 */
    val wall = if (dark) Color(.45f, .95f, .90f, .62f) else Color(.02f, .42f, .52f, .55f)
    /** 顶上的光、底下的光、边缘的厚度、朝上一线的反光。 */
    val shine = if (dark) floatArrayOf(.09f, .06f + .1f * clear, .07f, .12f) else floatArrayOf(.30f, .20f + .1f * clear, .20f, .42f)
}

/**
 * The lens of a piece of glass: near the rim, what is behind is taken from further in, more and
 * more toward the border as on a curved edge, and its colours part slightly.
 * Notes: `outside` 与 Fusion 的距离场是同一个公式，`pushed` 与 [Membrane.at] 是同一个公式，折射因此贴着轮廓走。
 * 膜的起伏只随横坐标变，每个像素算两次就够，不跟着距离场重复算。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class GlassLens {
    private val shader = RuntimeShader(SOURCE)
    private val boxes = FloatArray(LENS_DROPS * 4)
    private val rims = FloatArray(LENS_DROPS * 2)

    /** Returns the effect for [pieces] in a picture whose corner lies at [corner]. [pour] 不为空时连同底色、光和阴影一起画。 */
    fun effect(pieces: List<Drop>, neck: Float, corner: Offset, edge: Float, bend: Float, fringe: Float, pour: GlassPour? = null, skin: Membrane? = null): RenderEffect {
        for (i in 0 until LENS_DROPS) {
            val d = pieces.getOrNull(i)
            // 空位放到远处，不影响轮廓。
            boxes[i * 4] = if (d == null) -1e4f else d.centerX - corner.x
            boxes[i * 4 + 1] = if (d == null) -1e4f else d.centerY - corner.y
            boxes[i * 4 + 2] = if (d == null) 1f else d.w / 2
            boxes[i * 4 + 3] = if (d == null) 1f else d.h / 2
            rims[i * 2] = if (d == null) 1f else minOf(d.r, d.w / 2, d.h / 2)
            rims[i * 2 + 1] = maxOf(if (d == null) 0f else if (d.neck > 0f) d.neck else neck, .01f)
        }
        shader.setFloatUniform("box", boxes)
        shader.setFloatUniform("rims", rims)
        shader.setFloatUniform("edge", edge.coerceIn(1f, maxOf(1f, pieces.maxOf { minOf(it.w, it.h) } / 2)))
        shader.setFloatUniform("bend", bend)
        shader.setFloatUniform("fringe", fringe)
        shader.setFloatUniform("poured", if (pour == null) 0f else 1f)
        shader.setFloatUniform("unit", pour?.unit ?: 1f)
        shader.setFloatUniform("spread", maxOf(pour?.spread ?: 1f, 1f))
        shader.setFloatUniform("span", pieces.minOf { it.y } - corner.y, pieces.maxOf { it.bottom } - corner.y)
        shader.setFloatUniform("shine", pour?.shine ?: NO_SHINE)
        shader.setFloatUniform("calm", pour?.calm ?: 0f)
        shader.setColorUniform("tint", (pour?.tint ?: Color.Transparent).toArgb())
        shader.setColorUniform("shade", (pour?.shade ?: Color.Transparent).toArgb())
        shader.setFloatUniform("worn", if (skin == null) 0f else 1f)
        shader.setFloatUniform("wave", skin?.wave ?: STILL)
        shader.setFloatUniform("film", (skin?.from ?: 0f) - corner.x, skin?.gap ?: 1f, (skin?.middle ?: 0f) - corner.y, skin?.half ?: 1f)
        shader.setFloatUniform("sides", skin?.upper ?: 1f, skin?.lower ?: 1f)
        shader.setColorUniform("wall", (if (skin == null || pour == null) Color.Transparent else pour.wall).toArgb())
        return RenderEffect.createRuntimeShaderEffect(shader, "content")
    }

    private companion object {
        val NO_SHINE = FloatArray(4)
        val STILL = FloatArray(Membrane.NODES)

        const val SOURCE = """
            uniform shader content;
            uniform float4 box[$LENS_DROPS];
            uniform float2 rims[$LENS_DROPS];
            uniform float edge;
            uniform float bend;
            uniform float fringe;
            uniform float poured;
            uniform float unit;
            uniform float spread;
            uniform float2 span;
            uniform float4 shine;
            uniform float calm;
            layout(color) uniform float4 tint;
            layout(color) uniform float4 shade;
            uniform float worn;
            uniform float4 wave[${Membrane.NODES / 4}];
            uniform float4 film;
            uniform float2 sides;
            layout(color) uniform float4 wall;

            // How far the membrane stands out at x: a cubic spline through its points.
            float pushed(float x) {
                float s = (x - film.x) / film.y;
                float sum = 0.0;
                for (int i = 0; i < ${Membrane.NODES / 4}; i++) {
                    float4 t = abs(float4(0.0, 1.0, 2.0, 3.0) + 4.0 * float(i) - s);
                    float4 far = max(2.0 - t, 0.0);
                    float4 near = max(1.0 - t, 0.0);
                    sum += dot(wave[i], far * far * far - 4.0 * near * near * near);
                }
                return sum / 6.0;
            }

            float outside(float2 p, float push) {
                float d = 10000.0;
                for (int i = 0; i < $LENS_DROPS; i++) {
                    float2 q = abs(p - box[i].xy) - box[i].zw + rims[i].x;
                    float b = min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rims[i].x;
                    float t = max(rims[i].y - abs(d - b), 0.0) / rims[i].y;
                    d = min(d, b) - t * t * t * rims[i].y / 6.0;
                }
                return d - push * mix(sides.x, sides.y, clamp((p.y - film.z) / film.w * 0.5 + 0.5, 0.0, 1.0));
            }

            half4 main(float2 at) {
                float push = worn > 0.0 ? pushed(at.x) : 0.0;
                float d = outside(at, push);
                float4 under = float4(0.0);
                if (poured > 0.0 && d > -0.5) {
                    if (d > spread * 1.3 + 3.0 * unit) return half4(0.0);
                    // A wide soft shadow, a little lowered, and a tight one where the drop rests.
                    float wide = clamp(outside(at - float2(0.0, spread * 0.3), push) / spread, 0.0, 1.0);
                    float tight = 1.0 - clamp(outside(at - float2(0.0, 1.6 * unit), push) / (2.6 * unit), 0.0, 1.0);
                    float gloom = shade.a * ((1.0 - wide) * (0.65 - 0.5 * wide) + 0.8 * tight * tight);
                    under = float4(shade.rgb * gloom, gloom);
                    if (d >= 0.5) return half4(under);
                }
                float t = clamp(1.0 + d / edge, 0.0, 1.0);
                float2 slope = float2(0.0);
                float4 seen;
                if (t <= 0.0) {
                    seen = float4(content.eval(at));
                } else {
                    float beside = worn > 0.0 ? pushed(at.x + 1.0) : 0.0;
                    slope = float2(outside(at + float2(1.0, 0.0), beside) - d, outside(at + float2(0.0, 1.0), push) - d);
                    // The slope fades out in the middle of a neck, so the picture bends without a seam there.
                    slope = slope / max(length(slope), 0.6);
                    float2 shift = -slope * (1.0 - sqrt(1.0 - t * t)) * bend;
                    seen = float4(content.eval(at + shift));
                    seen.r = float(content.eval(at + shift * (1.0 - fringe)).r);
                    seen.b = float(content.eval(at + shift * (1.0 + fringe)).b);
                }
                if (poured <= 0.0) return half4(seen);
                // Bright things behind turn into dim blue water, dark ones stay as they are.
                float bright = max(dot(seen.rgb, float3(0.2126, 0.7152, 0.0722)) - 0.3, 0.0);
                seen.rgb /= 1.0 + calm * bright * float3(1.3, 0.95, 0.8);
                float3 glass = mix(seen.rgb + tint.rgb * (1.0 - seen.a), tint.rgb, tint.a);
                float down = clamp((at.y - span.x) / max(span.y - span.x, 1.0), 0.0, 1.0);
                float light = shine.x * max(1.0 - down / 0.52, 0.0) + shine.y * max((down - 0.66) / 0.34, 0.0);
                float thick = clamp(1.0 + d / (6.0 * unit), 0.0, 1.0);
                float glint = clamp(1.0 - abs(d + 0.9 * unit) / (0.9 * unit), 0.0, 1.0);
                light += shine.z * thick * thick * (0.35 + 0.65 * abs(slope.y)) + shine.w * glint * max(-slope.y, 0.0);
                glass = mix(glass, float3(1.0), clamp(light, 0.0, 1.0));
                // The wall of the membrane: two soft layers just inside the outline, clearest and thinnest where a drop stretches it.
                float tight = clamp(push / (9.0 * unit), 0.0, 1.0);
                float skin = (4.6 - 1.2 * tight) * unit;
                float outer = clamp(1.0 - abs(d + 1.1 * unit) / (1.3 * unit), 0.0, 1.0);
                float inner = clamp(1.0 - abs(d + skin) / (1.1 * unit), 0.0, 1.0);
                float between = clamp(1.0 + d / skin, 0.0, 1.0) * step(d, 0.0);
                glass = mix(glass, wall.rgb, wall.a * (0.30 + 0.70 * tight) * max(max(outer, 0.55 * inner), 0.32 * step(-skin, d) * between + 0.16 * step(-skin, d)));
                return half4(mix(under, float4(glass, 1.0), clamp(0.5 - d, 0.0, 1.0)));
            }
        """
    }
}
