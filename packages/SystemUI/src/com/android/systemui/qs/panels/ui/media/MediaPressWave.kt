/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.media

import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Dp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal val LocalMediaPressWave = staticCompositionLocalOf<MediaPressWaveState?> { null }

@Stable
internal class MediaPressWaveState(
    private val scope: CoroutineScope,
    private val graphicsContext: GraphicsContext,
) {
    internal var cardCoordinates: LayoutCoordinates? = null
    internal var origin by mutableStateOf(Offset.Zero)
        private set

    internal var previousContent by mutableStateOf<ImageBitmap?>(null)
        private set

    internal var tail by mutableStateOf<MediaPressWaveTail?>(null)
        private set

    internal var layers: MediaPressWaveLayers? = null
        private set

    var isRunning by mutableStateOf(false)
        private set

    private val time = Animatable(0f)
    private val visibility = Animatable(1f)
    private var job: Job? = null
    private var enabled = false
    private var stopping = false

    internal val seconds: Float
        get() = time.value

    internal val alpha: Float
        get() = visibility.value

    fun updateEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value && job != null) fadeOut()
    }

    fun start(button: LayoutCoordinates?) {
        val card = cardCoordinates ?: return
        if (!enabled || button == null || !card.isAttached || !button.isAttached) return
        if (job != null && !stopping && seconds < CONTENT_SETTLED_SECONDS) return
        val center =
            card.localPositionOf(button, Offset(button.size.width / 2f, button.size.height / 2f))
        val nextTail =
            if (isRunning && !stopping) MediaPressWaveTail(origin, seconds) else null
        launchReplacing {
            time.snapTo(0f)
            visibility.snapTo(1f)
            tail = nextTail
            origin = center
            previousContent = null
            val activeLayers =
                layers ?: MediaPressWaveLayers(graphicsContext).also { layers = it }
            isRunning = true
            launch { capturePreviousContent(activeLayers.content) }
            time.animateTo(
                DURATION_SECONDS,
                tween((DURATION_SECONDS * 1000).toInt(), easing = LinearEasing),
            )
        }
        stopping = false
    }

    fun cancel() {
        job?.cancel()
        reset()
    }

    private fun fadeOut() {
        stopping = true
        launchReplacing { visibility.animateTo(0f, tween(FADE_OUT_MILLIS, easing = LinearEasing)) }
    }

    private fun launchReplacing(block: suspend CoroutineScope.() -> Unit) {
        job?.cancel()
        job =
            scope.launch {
                val self = coroutineContext.job
                try {
                    coroutineScope(block)
                } finally {
                    if (job === self) reset()
                }
            }
    }

    private fun reset() {
        job = null
        stopping = false
        isRunning = false
        previousContent = null
        tail = null
        layers?.release()
        layers = null
    }

    private suspend fun capturePreviousContent(contentLayer: GraphicsLayer) {
        repeat(2) { withFrameNanos {} }
        val bitmap =
            try {
                contentLayer.toImageBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not capture the media card", e)
                null
            }
        if (seconds < FRONT_START_SECONDS) previousContent = bitmap
    }
}

internal class MediaPressWaveTail(val origin: Offset, val seconds: Float)

internal class MediaPressWaveLayers(private val graphicsContext: GraphicsContext) {
    val content = graphicsContext.createGraphicsLayer()
    val live = graphicsContext.createGraphicsLayer()
    val previous = graphicsContext.createGraphicsLayer()

    fun release() {
        graphicsContext.releaseGraphicsLayer(live)
        graphicsContext.releaseGraphicsLayer(previous)
        graphicsContext.releaseGraphicsLayer(content)
    }
}

@Composable
internal fun rememberMediaPressWaveState(enabled: Boolean): MediaPressWaveState {
    val scope = rememberCoroutineScope()
    val graphicsContext = LocalGraphicsContext.current
    val state = remember(scope, graphicsContext) { MediaPressWaveState(scope, graphicsContext) }
    SideEffect { state.updateEnabled(enabled) }
    DisposableEffect(state) { onDispose { state.cancel() } }
    return state
}

@Composable
internal fun Modifier.mediaPressWave(state: MediaPressWaveState, cornerRadius: Dp): Modifier {
    val shaders = remember { MediaPressWaveShaders() }
    return onPlaced { state.cardCoordinates = it }
        .drawWithContent {
            val layers = if (state.isRunning) state.layers else null
            if (
                layers != null &&
                    size.width >= 1f &&
                    size.height >= 1f &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                    shaders.prepare()
            ) {
                if (state.seconds < CONTENT_SETTLED_SECONDS) {
                    drawWaveContent(state, layers, checkNotNull(shaders.content))
                } else {
                    drawContent()
                }
                drawWaveGlow(state, shaders, cornerRadius.toPx())
            } else {
                drawContent()
            }
        }
}

private fun ContentDrawScope.drawWaveContent(
    state: MediaPressWaveState,
    layers: MediaPressWaveLayers,
    shader: RuntimeShader,
) {
    val previous =
        state.previousContent?.takeIf {
            it.width == size.width.roundToInt() && it.height == size.height.roundToInt()
        }
    shader.updateWave(this, state.origin, state.seconds, state.alpha)

    layers.content.record { this@drawWaveContent.drawContent() }
    shader.setFloatUniform("uSide", if (previous == null) 0f else -1f)
    layers.live.renderEffect = shader.asContentEffect()
    layers.live.record { drawLayer(layers.content) }
    drawLayer(layers.live)

    if (previous != null) {
        shader.setFloatUniform("uSide", 1f)
        layers.previous.renderEffect = shader.asContentEffect()
        layers.previous.record { drawImage(previous) }
        drawLayer(layers.previous)
    }
}

private fun DrawScope.drawWaveGlow(
    state: MediaPressWaveState,
    shaders: MediaPressWaveShaders,
    cornerRadius: Float,
) {
    val shader = checkNotNull(shaders.glow)
    shader.setFloatUniform("uRadius", minOf(cornerRadius, size.minDimension / 2f))
    state.tail?.let { tail ->
        val seconds = tail.seconds + state.seconds
        if (seconds < DURATION_SECONDS) {
            shader.updateWave(this, tail.origin, seconds, state.alpha)
            drawIntoCanvas {
                it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaders.glowPaint)
            }
        }
    }
    shader.updateWave(this, state.origin, state.seconds, state.alpha)
    drawIntoCanvas {
        it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaders.glowPaint)
    }
}

private fun RuntimeShader.updateWave(
    scope: DrawScope,
    origin: Offset,
    seconds: Float,
    alpha: Float,
) {
    val size = scope.size
    setFloatUniform("uSize", size.width, size.height)
    setFloatUniform("uOrigin", origin.x, origin.y)
    setFloatUniform(
        "uReach",
        hypot(max(origin.x, size.width - origin.x), max(origin.y, size.height - origin.y)),
    )
    setFloatUniform("uDensity", scope.density)
    setFloatUniform("uTime", seconds)
    setFloatUniform("uAlpha", alpha)
}

private fun RuntimeShader.asContentEffect() =
    RenderEffect.createRuntimeShaderEffect(this, "uContent").asComposeRenderEffect()

private class MediaPressWaveShaders {
    var content: RuntimeShader? = null
        private set

    var glow: RuntimeShader? = null
        private set

    val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var failed = false

    fun prepare(): Boolean {
        if (failed) return false
        if (content != null && glow != null) return true
        try {
            content = RuntimeShader(CONTENT_SHADER)
            glow = RuntimeShader(GLOW_SHADER).also { glowPaint.shader = it }
        } catch (e: RuntimeException) {
            failed = true
            Log.w(TAG, "Could not create the media press wave", e)
        }
        return !failed
    }
}

private const val TAG = "MediaPressWave"
private const val DURATION_SECONDS = 2.2f
private const val FRONT_START_SECONDS = 0.5f
private const val CONTENT_SETTLED_SECONDS = 1.38f
private const val FADE_OUT_MILLIS = 180

private const val WAVE_COMMON =
    """
    uniform float2 uSize;
    uniform float2 uOrigin;
    uniform float uReach;
    uniform float uDensity;
    uniform float uTime;
    uniform float uAlpha;

    float waveFront() {
        float t = clamp((uTime - 0.5) / 0.62, 0.0, 1.0);
        float eased = t * t * (3.0 - 2.0 * t);
        return mix(30.0 * uDensity, uReach + 80.0 * uDensity, mix(t, eased, 0.5));
    }

    float waveStrength() {
        return smoothstep(0.46, 0.66, uTime) * (1.0 - smoothstep(1.04, 1.26, uTime));
    }
    """

private const val CONTENT_SHADER =
    """
    uniform shader uContent;
    uniform float uSide;
    $WAVE_COMMON

    half4 main(float2 xy) {
        float2 ray = xy - uOrigin;
        float dist = max(length(ray), 0.001);
        float2 dir = ray / dist;
        float s = (dist - waveFront()) / uDensity;
        float strength = waveStrength() * uAlpha;

        float ahead = uAlpha * smoothstep(0.12, 0.45, uTime) * smoothstep(-10.0, 20.0, s)
            * (1.0 - smoothstep(1.0, 1.15, uTime));
        float crest = exp(-s * s / 1100.0) * strength;
        float behind = 1.0 - smoothstep(-14.0, 20.0, s);
        float settle = uAlpha * behind * smoothstep(-210.0, -50.0, s) * smoothstep(0.46, 0.66, uTime)
            * (1.0 - smoothstep(1.0, 1.38, uTime));

        float blur = max(crest, settle) * 10.0 * uDensity;
        float split = (ahead * mix(2.6, 1.3, smoothstep(0.0, 170.0, s)) + crest * 5.0
            + settle * 3.5) * uDensity;
        float2 p = xy - dir * crest * 12.0 * uDensity;
        p.x += (xy.y - uOrigin.y) * 0.04 * ahead;
        float hidden = clamp(settle * 1.35, 0.0, 1.0) * strength;

        half4 color = half4(0.0);
        half3 total = half3(0.0);
        float alpha = 0.0;
        for (int i = 0; i < 13; i++) {
            float k = float(i) / 12.0;
            float angle = float(i) * 2.39996;
            float2 disc = float2(cos(angle), sin(angle)) * sqrt(k) * blur;
            float2 at = clamp(p + disc + float2((k - 0.5) * 2.0 * split, 0.0), float2(0.5),
                uSize - 0.5);
            half4 c = uContent.eval(at);
            half3 w = half3(
                half(smoothstep(0.35, 0.85, k) + 0.02),
                half(1.0 - smoothstep(0.1, 0.5, abs(k - 0.5)) + 0.02),
                half(1.0 - smoothstep(0.15, 0.65, k) + 0.02));
            color.rgb += c.rgb * w;
            total += w;
            alpha += float(c.a) / 13.0;
        }
        color.rgb /= total;
        color.a = half(clamp(max(alpha, float(max(color.r, max(color.g, color.b)))), 0.0, 1.0));

        float old = smoothstep(-14.0, 14.0, s) * uAlpha;
        float keep = uSide > 0.5 ? old : (uSide < -0.5 ? 1.0 - old : 1.0);
        return color * half(keep * (1.0 - hidden * 0.92));
    }
    """

private const val GLOW_SHADER =
    """
    uniform float uRadius;
    $WAVE_COMMON

    float bell(float x) {
        return exp(-x * x);
    }

    float hash(float2 p) {
        return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        f = f * f * (3.0 - 2.0 * f);
        return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x),
            mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), f.x), f.y);
    }

    half4 main(float2 xy) {
        float2 ray = xy - uOrigin;
        float dist = length(ray);
        float2 uv = xy / uSize;
        float wobble = noise(xy / (95.0 * uDensity) + uTime * 1.1) - 0.5;
        float front = waveFront();
        float s = (dist - front) / uDensity + wobble * 34.0;
        float strength = waveStrength();
        float side = smoothstep(-0.45, 0.45, ray.x / max(front, 60.0 * uDensity) + wobble * 0.4);

        float3 outer = mix(float3(0.86, 0.30, 0.54), float3(0.86, 0.50, 0.26), side);
        outer = mix(outer, float3(0.62, 0.44, 0.80), bell((side - 0.5) / 0.2) * 0.7);
        float3 inner = mix(float3(0.44, 0.38, 0.72), float3(0.18, 0.42, 0.58), side);
        float outerBand = bell((s - 21.0) / 21.0);
        float crestBand = bell(s / 14.0);
        float innerBand = bell((s + 29.0) / 27.0);
        float haze = smoothstep(-150.0, -20.0, s) * (1.0 - smoothstep(-20.0, 6.0, s));

        float3 light = outer * outerBand * 0.70 + float3(0.76, 0.71, 0.76) * crestBand * 0.58
            + inner * innerBand * 0.56 + inner * haze * 0.20;
        float cover = clamp(outerBand * 0.65 + crestBand * 0.85 + innerBand * 0.65 + haze * 0.45,
            0.0, 0.94);
        light *= strength;
        cover *= strength;

        float charge = smoothstep(0.15, 0.50, uTime) * (1.0 - smoothstep(0.55, 0.75, uTime));
        float pool = exp(-dist / (60.0 * uDensity)) * charge;
        light += mix(float3(0.42, 0.20, 0.34), float3(0.26, 0.24, 0.36), side) * pool * 0.65;

        float2 extent = uSize * 0.5;
        float2 q = abs(xy - extent) - extent + uRadius;
        float edge = -(min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - uRadius) / uDensity;
        float passed = 1.0 - smoothstep(-34.0, 4.0, s);
        float linger = passed * smoothstep(0.55, 0.85, uTime);
        float fade = 1.0 - smoothstep(1.35, 2.18, uTime);
        float2 around = normalize(xy - extent + 0.001);
        float blob = smoothstep(0.25, 0.8,
            noise(around * 1.7 + float2(4.3 + uTime * 0.35, 8.1 - uTime * 0.25)));
        float deep = mix(2.5, mix(20.0, 13.0, smoothstep(0.0, 0.6, around.x)), blob) * mix(1.25, 0.8, smoothstep(0.9, 1.8, uTime));
        float glow = exp(-max(edge, 0.0) * max(edge, 0.0) / (deep * deep));
        float hairline = exp(-max(edge, 0.0) / 0.9);
        float rim = (glow * mix(0.45, 0.85, blob) + hairline * 0.35) * fade;

        float turn = uTime * 1.5;
        float left = 0.5 - 0.5 * around.x;
        float gold = smoothstep(0.25, 0.85,
            0.5 + 0.5 * dot(around, float2(cos(turn + 2.0), -sin(turn + 2.0))));
        float3 rimColor = mix(float3(0.66, 0.18, 0.78), float3(0.36, 0.62, 0.84),
            smoothstep(0.25, 0.75, left + 0.2 * sin(turn + around.y * 2.0)));
        float right = smoothstep(0.1, 0.7, around.x);
        rimColor = mix(rimColor, float3(0.68, 0.30, 0.48), right * smoothstep(0.0, 0.5, around.y));
        rimColor = mix(rimColor, float3(0.50, 0.50, 0.88),
            (1.0 - right) * smoothstep(0.3, 1.0, around.y) * 0.8);
        rim *= 1.0 - 0.5 * right * smoothstep(0.1, 0.5, abs(around.y + 0.1));
        rim *= 1.0 - 0.45 * smoothstep(0.5, 1.0, -around.y);
        rimColor = mix(rimColor, float3(0.84, 0.60, 0.12), gold * left
            * smoothstep(0.85, 1.2, uTime));
        light += rimColor * rim * linger;
        cover = max(cover, clamp(rim * linger * 0.75, 0.0, 1.0));

        float2 cell = xy / (7.0 * uDensity);
        float2 id = floor(cell);
        float seed = hash(id);
        float2 spot = float2(hash(id + 17.0), hash(id + 41.0)) * 0.7 + 0.15;
        float dotSize = mix(0.05, 0.10, hash(id + 5.0));
        float spark = (1.0 - smoothstep(dotSize * 0.4, dotSize, length(fract(cell) - spot)))
            * step(0.86, seed) * (0.5 + 0.5 * sin(uTime * 14.0 + seed * 90.0));
        float near = bell((dist - waveFront()) / (85.0 * uDensity));
        spark *= near * smoothstep(0.12, 0.35, uTime) * (1.0 - smoothstep(1.0, 1.7, uTime));
        light += float3(spark * 0.8);

        float shape = smoothstep(-0.5, 0.5, edge * uDensity);
        light = clamp(light, 0.0, 1.0);
        float a = clamp(max(cover, max(light.r, max(light.g, light.b))), 0.0, 1.0);
        return half4(half3(light), half(a)) * half(shape * uAlpha);
    }
    """
