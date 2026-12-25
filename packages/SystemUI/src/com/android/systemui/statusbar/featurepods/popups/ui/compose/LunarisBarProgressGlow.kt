/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.LruCache
import android.view.Display
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import com.android.systemui.qs.composefragment.LightShaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class LunarisBarGlowShades(val light: Color, val dark: Color)

private val iconColors = LruCache<Any, Color>(32)

@Composable
internal fun rememberLunarisBarGlowShades(
    enabled: Boolean,
    icon: Drawable?,
    iconKey: Any,
    fallback: Color,
): LunarisBarGlowShades? {
    var iconColor by remember(iconKey) { mutableStateOf(iconColors.get(iconKey)) }
    LaunchedEffect(enabled, iconKey, icon != null) {
        if (!enabled) return@LaunchedEffect
        val resolved =
            icon?.let {
                withContext(Dispatchers.Default) {
                    runCatching { lunarisBarIconColor(it) }.getOrNull()
                }
            } ?: Color.Unspecified
        if (icon != null) iconColors.put(iconKey, resolved)
        iconColor = resolved
    }
    val base = iconColor?.takeOrElse { fallback }
    return remember(base) {
        base?.let {
            LunarisBarGlowShades(light = it.glowShade(0.74f), dark = it.glowShade(0.46f))
        }
    }
}

private fun lunarisBarIconColor(icon: Drawable): Color? {
    val copy = icon.constantState?.newDrawable()?.mutate() ?: return null
    val palette = Palette.from(copy.toBitmap(width = 64, height = 64)).generate()
    val swatch =
        palette.vibrantSwatch
            ?: palette.lightVibrantSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.swatches.filter { it.hsl[1] >= 0.2f }.maxByOrNull { it.population }
    return swatch?.let { Color(it.rgb) }
}

private fun Color.glowShade(lightness: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(toArgb(), hsl)
    if (hsl[1] >= 0.1f) hsl[1] = hsl[1].coerceAtLeast(0.7f)
    hsl[2] = lightness
    return Color(ColorUtils.HSLToColor(hsl))
}

@Composable
internal fun Modifier.lunarisBarProgressGlow(
    enabled: Boolean,
    visible: Boolean,
    cornerRadius: Dp,
    shades: LunarisBarGlowShades?,
    darkSurface: Boolean,
    speed: Float,
    morph: DynamicIslandCollapseState?,
    alpha: () -> Float,
): Modifier {
    val shown = enabled && visible && shades != null
    val level = remember { Animatable(0f) }
    val running by remember { derivedStateOf { level.value > 0f } }
    val frameNanos = remember { mutableLongStateOf(0L) }
    val retainedShades = remember { arrayOfNulls<LunarisBarGlowShades>(1) }
    val holder = remember { ProgressGlowHolder() }
    val view = LocalView.current
    if (enabled && shades != null) retainedShades[0] = shades

    LaunchedEffect(shown) {
        level.animateTo(if (shown) 1f else 0f, tween(if (shown) 450 else 200))
    }
    LaunchedEffect(running, view) {
        if (!running) return@LaunchedEffect
        while (true) {
            if (view.isShown && view.display?.state == Display.STATE_ON) {
                withFrameNanos { frameNanos.longValue = it }
            } else {
                delay(250)
            }
        }
    }

    val colors = retainedShades[0]
    if (!running || colors == null) return this
    return drawWithContent {
            drawContent()
            val opacity = (level.value * alpha()).coerceIn(0f, 1f)
            val bounds = morph?.compactBounds(size) ?: size.toRect()
            if (opacity <= 0f || bounds.minDimension <= 0f) return@drawWithContent
            val glow = holder.getOrCreate() ?: return@drawWithContent
            val radius =
                if (morph != null) bounds.minDimension / 2f
                else minOf(cornerRadius.toPx(), bounds.minDimension / 2f)
            val seconds = frameNanos.longValue / 1e9 * speed
            val outset = GLOW_OUTSET.toPx()
            glow.shader.setFloatUniform("uSize", bounds.width, bounds.height)
            glow.shader.setFloatUniform("uRadius", radius)
            glow.shader.setFloatUniform("uDp", density)
            glow.shader.setFloatUniform(
                "uTurn",
                (seconds / HIGHLIGHT_TURN_SECONDS % 1.0).toFloat(),
                (seconds / SHADE_TURN_SECONDS % 1.0).toFloat(),
            )
            glow.shader.setColor("uHighlight", if (darkSurface) Color.White else colors.dark)
            glow.shader.setColor("uLight", colors.light)
            glow.shader.setColor("uDark", colors.dark)
            glow.shader.setFloatUniform("uAlpha", opacity)
            withTransform({
                val pulse = morph?.pulseScale ?: 1f
                scale(pulse, pulse)
                translate(bounds.left, bounds.top)
            }) {
                drawIntoCanvas {
                    val canvas = it.nativeCanvas
                    if (canvas.isHardwareAccelerated) {
                        canvas.drawRect(
                            -outset,
                            -outset,
                            bounds.width + outset,
                            bounds.height + outset,
                            glow.paint,
                        )
                    }
                }
            }
        }
        .graphicsLayer {}
}

private fun RuntimeShader.setColor(name: String, color: Color) {
    setFloatUniform(name, color.red, color.green, color.blue)
}

private class ProgressGlow {
    val shader = RuntimeShader(PROGRESS_GLOW_SHADER)
    val paint = Paint().apply { shader = this@ProgressGlow.shader }
}

private class ProgressGlowHolder {
    private var glow: ProgressGlow? = null
    private var failed = false

    fun getOrCreate(): ProgressGlow? {
        if (failed) return null
        glow?.let { return it }
        return runCatching { ProgressGlow() }
            .onFailure {
                failed = true
                Log.w("LunarisBarProgressGlow", "Could not create the progress glow", it)
            }
            .getOrNull()
            .also { glow = it }
    }
}

private const val HIGHLIGHT_TURN_SECONDS = 2.8
private const val SHADE_TURN_SECONDS = 4.2
private val GLOW_OUTSET = 6.dp

private const val PROGRESS_GLOW_SHADER =
    """
    uniform float2 uSize;
    uniform float uRadius;
    uniform float uDp;
    uniform float2 uTurn;
    uniform float3 uHighlight;
    uniform float3 uLight;
    uniform float3 uDark;
    uniform float uAlpha;

    ${LightShaders.ROUNDED_BOX}

    float borderTurn(float2 p, float2 extent, float r) {
        float2 a = abs(p);
        float2 c = extent - r;
        float2 v = a - c;
        float arc = r * 1.5707963;
        float along;
        if (v.x > 0.0 && v.y > 0.0) {
            along = c.x + r * atan(v.x, v.y);
        } else if (v.y > v.x) {
            along = min(a.x, c.x);
        } else {
            along = c.x + arc + c.y - min(a.y, c.y);
        }
        float quarter = c.x + arc + c.y;
        float s = p.x >= 0.0
            ? (p.y < 0.0 ? along : 2.0 * quarter - along)
            : (p.y < 0.0 ? 4.0 * quarter - along : 2.0 * quarter + along);
        return s / (4.0 * quarter);
    }

    float streak(float turn, float center, float spread) {
        float t = abs(fract(turn - center + 0.5) - 0.5) / spread;
        return exp(-t * t);
    }

    float light(float d, float strength) {
        float halfWidth = mix(0.25, 0.75, strength) * uDp;
        float line = 1.0 - smoothstep(halfWidth - 0.5, halfWidth + 0.75, abs(d + 0.5 * uDp));
        float edge = 1.0 - smoothstep(3.0 * uDp, 6.0 * uDp, abs(d));
        float bloom = exp(-abs(d) / (1.6 * uDp)) * edge * 0.55 * strength;
        return strength * (line + bloom * (1.0 - line));
    }

    half4 main(float2 xy) {
        float2 extent = uSize * 0.5;
        float2 pos = xy - extent;
        float r = clamp(uRadius, 0.0, min(extent.x, extent.y));
        float d = roundedBox(pos, extent, r);
        if (abs(d) > 6.0 * uDp) {
            return half4(0.0);
        }
        float turn = borderTurn(pos, extent, r);
        float highlight = light(d, streak(turn, uTurn.x, 0.11));
        float core = streak(turn, uTurn.y, 0.08);
        float shade = light(d, streak(turn, uTurn.y, 0.16));
        float3 shadeColor = mix(uDark, uLight, core);
        float a = highlight + shade * (1.0 - highlight);
        float3 rgb = uHighlight * highlight + shadeColor * shade * (1.0 - highlight);
        return half4(half3(rgb * uAlpha), half(a * uAlpha));
    }
    """
