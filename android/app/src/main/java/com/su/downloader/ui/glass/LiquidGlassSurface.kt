package com.su.downloader.ui.glass

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil

// Only the curved bevel bends and separates colour. The flat centre stays clear.
internal const val LIQUID_GLASS_SHADER = """
    uniform shader backdrop;
    uniform float2 size;
    uniform float padding;
    uniform float radius;
    uniform float bevel;
    uniform float refraction;
    uniform float dispersion;
    uniform float saturation;
    uniform float highlight;
    uniform float rimWidth;
    uniform float zoom;
    uniform float press;
    uniform float2 touch;
    uniform float2 swell;
    uniform float4 sampleBounds;
    uniform float4 trail;
    uniform float join;
    layout(color) uniform half4 tintColor;

    float contour(float2 p, float2 extent, float r) {
        float2 excess = abs(p) - extent + r;
        return length(max(excess, 0.0)) + min(max(excess.x, excess.y), 0.0) - r;
    }

    float outline(float2 p, float2 extent, float r) {
        float d = contour(p, extent, r);
        if (join > 0.01) {
            float other = contour(p - trail.xy, trail.zw, min(trail.z, trail.w));
            float overlap = max(join - abs(d - other), 0.0) / join;
            d = min(d, other) - overlap * overlap * join * 0.25;
        }
        return d;
    }

    half4 readBackdrop(float2 p) {
        return backdrop.eval(clamp(p, sampleBounds.xy, sampleBounds.zw));
    }

    half4 main(float2 pixel) {
        float2 centre = size * 0.5;
        float2 p = pixel - padding - centre;
        float2 extent = centre + swell;
        float r = min(radius + min(swell.x, swell.y), min(extent.x, extent.y));
        float d = outline(p, extent, r);
        float coverage = clamp(0.5 - d, 0.0, 1.0);
        if (coverage <= 0.0) return half4(0.0);

        float depth = max(-d, 0.0);
        float band = min(bevel, min(extent.x, extent.y));
        float curve = clamp(1.0 - depth / max(band, 0.001), 0.0, 1.0);
        float bend = refraction * (1.0 - sqrt(max(1.0 - curve * curve, 0.0)));

        float2 n;
        if (join > 0.01) {
            float2 gradient = float2(
                outline(p + float2(0.5, 0.0), extent, r) - outline(p - float2(0.5, 0.0), extent, r),
                outline(p + float2(0.0, 0.5), extent, r) - outline(p - float2(0.0, 0.5), extent, r));
            n = gradient / max(length(gradient), 0.001);
        } else {
            float2 excess = abs(p) - extent + max(r, band);
            float2 diagonal = max(excess, 0.0);
            n = length(diagonal) > 0.001 ? normalize(diagonal)
                : (excess.x > excess.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
            n *= float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
        }

        float2 basePoint = padding + centre + p / zoom;
        float2 shift = n * bend;
        half4 sampled = readBackdrop(basePoint + shift);
        half alpha = sampled.a;
        half3 rgb = sampled.rgb / max(alpha, half(0.001));
        // Keep the antialiased rim neutral; colour separation belongs inside the curved bevel.
        float separation = dispersion * smoothstep(0.0, max(rimWidth * 2.0, 1.0), depth);
        half4 redSample = readBackdrop(basePoint + shift * (1.0 - separation));
        half4 blueSample = readBackdrop(basePoint + shift * (1.0 + separation));
        // Each sample is premultiplied by its own alpha. Mixing raw channels with the centre
        // alpha creates coloured outlines when samples straddle a transparent layer boundary.
        rgb.r = redSample.a > half(0.001) ? redSample.r / redSample.a : rgb.r;
        rgb.b = blueSample.a > half(0.001) ? blueSample.b / blueSample.a : rgb.b;
        half grey = dot(rgb, half3(0.2126, 0.7152, 0.0722));
        rgb = clamp(mix(half3(grey), rgb, half(saturation)), 0.0, 1.0);
        rgb = mix(rgb, tintColor.rgb, tintColor.a);
        alpha = mix(alpha, half(1.0), tintColor.a);

        float facing = dot(n, normalize(float2(-0.6, -0.8)));
        float lighting = max(facing, 0.0) + 0.3 * max(-facing, 0.0);
        float line = exp(-pow(depth / max(rimWidth, 0.01), 2.0));
        float sheen = highlight * (line * (0.22 + 0.78 * lighting) + curve * curve * lighting * 0.10);
        float2 finger = (pixel - padding - touch) / max(size * 0.45, float2(1.0));
        sheen += press * 0.12 * exp(-dot(finger, finger) * 4.0);
        rgb = mix(rgb, half3(1.0), half(clamp(sheen, 0.0, 1.0)));
        return half4(rgb * alpha, alpha) * half(coverage);
    }
"""

@Stable
class LiquidGlassMotion internal constructor() {
    internal var swellX by mutableFloatStateOf(0f)
    internal var swellY by mutableFloatStateOf(0f)
    internal var trailX by mutableFloatStateOf(0f)
    internal var trailHalfWidth by mutableFloatStateOf(0f)
    internal var trailHalfHeight by mutableFloatStateOf(0f)
    internal var join by mutableFloatStateOf(0f)
}

private class GlassPosition {
    var screen by mutableStateOf(Offset.Zero)
}

/** RenderEffect snapshots uniforms; rebuild only when the optical frame changes. */
private class GlassEffectCache(val shader: RuntimeShader) {
    var key: List<Any>? = null
    var effect: RenderEffect? = null
}

@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdropState? = LocalGlassBackdrop.current,
    shape: Shape = RoundedCornerShape(18.dp),
    cornerRadius: Dp = 18.dp,
    style: LiquidGlassStyle = LiquidGlassDefaults.cardStyle(),
    pressProgress: Float = 0f,
    touchPosition: Offset? = null,
    pressProgressProvider: (() -> Float)? = null,
    motion: LiquidGlassMotion? = null,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    if (backdrop == null || Build.VERSION.SDK_INT < 33) {
        StaticGlassSurface(modifier, shape, style, contentAlignment, content)
        return
    }

    val effectCache = remember {
        try {
            GlassEffectCache(RuntimeShader(LIQUID_GLASS_SHADER))
        } catch (error: IllegalArgumentException) {
            // A shader compilation failure must not take down the entire app at startup.
            Log.e("LiquidGlass", "AGSL initialization failed; using a static surface", error)
            null
        }
    }
    if (effectCache == null) {
        StaticGlassSurface(modifier, shape, style, contentAlignment, content)
        return
    }
    val sampleLayer = rememberGraphicsLayer()
    val position = remember { GlassPosition() }

    Box(
        modifier
            .then(if (style.shadowElevation > 0.dp) Modifier.shadow(style.shadowElevation, shape, clip = false) else Modifier)
            .onGloballyPositioned { position.screen = it.positionOnScreen() }
            .drawWithCache {
                val width = size.width.coerceAtLeast(1f)
                val height = size.height.coerceAtLeast(1f)
                val contentClip = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
                val blurPx = style.blurRadius.toPx()
                val blur = if (blurPx > 0f) {
                    AndroidRenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                } else null
                onDrawWithContent {
                    val pressure = (pressProgressProvider?.invoke() ?: pressProgress).coerceIn(0f, 1f)
                    val swellX = motion?.swellX ?: (2.dp.toPx() * pressure)
                    val swellY = motion?.swellY ?: (2.dp.toPx() * pressure)
                    val trailX = motion?.trailX ?: 0f
                    val trailW = motion?.trailHalfWidth ?: 0f
                    val trailH = motion?.trailHalfHeight ?: 0f
                    val join = motion?.join ?: 0f
                    val extraTrail = if (join > 0f) (abs(trailX) + trailW - width / 2f).coerceAtLeast(0f) + join else 0f
                    val nestedMargin = if (backdrop.containsGlass) 28.dp.toPx() else 0f
                    val padding = ceil(
                        blurPx * 2f + abs(style.refraction.toPx()) * (1f + pressure * 0.4f) * (1f + style.dispersion) +
                            maxOf(swellX, swellY) + nestedMargin + extraTrail + 2f,
                    )
                    val layerSize = IntSize(ceil(width + padding * 2).toInt(), ceil(height + padding * 2).toInt())
                    val relative = position.screen - backdrop.screenOrigin
                    val sourceSize = backdrop.screenSize
                    val left = (padding - relative.x).coerceIn(0f, layerSize.width - 1f)
                    val top = (padding - relative.y).coerceIn(0f, layerSize.height - 1f)
                    val right = (padding - relative.x + sourceSize.width - 1f).coerceIn(left, layerSize.width - 1f)
                    val bottom = (padding - relative.y + sourceSize.height - 1f).coerceIn(top, layerSize.height - 1f)
                    val touch = touchPosition ?: Offset(width / 2f, height / 2f)
                    val zoom = 1f + (style.heldZoom - 1f) * pressure
                    val tint = style.tint.copy(alpha = style.tint.alpha * (1f - pressure * 0.35f))
                    val frame = listOf(
                        width, height, padding, cornerRadius, style, pressure, swellX, swellY, trailX, trailW, trailH,
                        join, left, top, right, bottom, touch, zoom, tint,
                    )
                    if (frame != effectCache.key) {
                        val shader = effectCache.shader
                        shader.setFloatUniform("size", width, height)
                        shader.setFloatUniform("padding", padding)
                        shader.setFloatUniform("radius", cornerRadius.toPx())
                        shader.setFloatUniform("bevel", style.bevelWidth.toPx())
                        shader.setFloatUniform("refraction", style.refraction.toPx() * (1f + pressure * 0.4f))
                        shader.setFloatUniform("dispersion", style.dispersion)
                        shader.setFloatUniform("saturation", style.saturation)
                        shader.setFloatUniform("highlight", style.highlight + pressure * 0.12f)
                        shader.setFloatUniform("rimWidth", style.rimWidth.toPx())
                        shader.setFloatUniform("zoom", zoom)
                        shader.setFloatUniform("press", pressure)
                        shader.setFloatUniform("touch", touch.x, touch.y)
                        shader.setFloatUniform("swell", swellX, swellY)
                        shader.setFloatUniform("sampleBounds", left, top, right, bottom)
                        shader.setFloatUniform("trail", trailX, 0f, trailW, trailH)
                        shader.setFloatUniform("join", join)
                        shader.setColorUniform("tintColor", tint.toArgb())
                        val glass = AndroidRenderEffect.createRuntimeShaderEffect(shader, "backdrop")
                        effectCache.effect = (if (blur == null) glass else AndroidRenderEffect.createChainEffect(glass, blur))
                            .asComposeRenderEffect()
                        effectCache.key = frame
                    }
                    sampleLayer.renderEffect = effectCache.effect
                    sampleLayer.record(size = layerSize) {
                        translate(padding - relative.x, padding - relative.y) { drawLayer(backdrop.layer) }
                    }
                    translate(-padding, -padding) { drawLayer(sampleLayer) }
                    // Foreground alone is clipped. Swelling and the trail may extend beyond
                    // the resting outline, without scaling the sampled page.
                    clipPath(contentClip) { this@onDrawWithContent.drawContent() }
                }
            },
        contentAlignment = contentAlignment,
        content = content,
    )
}

@Composable
private fun StaticGlassSurface(
    modifier: Modifier,
    shape: Shape,
    style: LiquidGlassStyle,
    contentAlignment: Alignment,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .then(if (style.shadowElevation > 0.dp) Modifier.shadow(style.shadowElevation, shape, clip = false) else Modifier)
            .clip(shape)
            .background(style.tint).border(0.8.dp, style.border, shape),
        contentAlignment = contentAlignment,
        content = content,
    )
}
