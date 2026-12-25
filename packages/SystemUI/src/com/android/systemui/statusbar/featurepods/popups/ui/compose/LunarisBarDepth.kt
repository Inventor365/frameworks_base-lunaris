/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.systemui.qs.composefragment.LightShaders

private val DepthOffset = 12.dp
private val DepthBlur = 37.dp
internal val LunarisBarDepthExtent = DepthOffset + DepthBlur

private const val DEPTH_ALPHA = 0.38f
private const val DEPTH_INSET_PX = 2f
private const val SQUIRCLE_INSET_FRACTION = 0.035f

@Composable
internal fun Modifier.lunarisBarDepth(
    radius: Dp,
    alpha: () -> Float,
    frame: DrawScope.() -> Rect,
): Modifier {
    val settings = LocalLunarisBarState.current.settings
    if (!settings.isExpandedDepth) return this
    val shadow =
        remember {
            runCatching { LunarisBarDepthShadow() }
                .onFailure { Log.w("LunarisBarDepth", "Could not create the depth shadow", it) }
                .getOrNull()
        } ?: return this
    val squircle = settings.isCustomRadius && settings.expandedShape == 2
    return drawBehind {
        val opacity = alpha().coerceIn(0f, 1f) * DEPTH_ALPHA
        if (opacity <= 0f) return@drawBehind
        val bounds = frame()
        if (bounds.isEmpty) return@drawBehind
        val radiusPx = radius.toPx()
        val inset = DEPTH_INSET_PX + if (squircle) radiusPx * SQUIRCLE_INSET_FRACTION else 0f
        with(shadow) { drawDepth(bounds, radiusPx, inset, opacity) }
    }
}

private class LunarisBarDepthShadow {
    private val shader = RuntimeShader(DEPTH_SHADER)
    private val paint =
        Paint().apply {
            isDither = true
            shader = this@LunarisBarDepthShadow.shader
        }

    fun DrawScope.drawDepth(bounds: Rect, radius: Float, inset: Float, opacity: Float) {
        val blur = DepthBlur.toPx()
        val offset = DepthOffset.toPx()
        shader.setFloatUniform("uSize", bounds.width, bounds.height)
        shader.setFloatUniform("uRadius", radius)
        shader.setFloatUniform("uOffset", offset)
        shader.setFloatUniform("uBlur", blur)
        shader.setFloatUniform("uInset", inset)
        shader.setFloatUniform("uAlpha", opacity)
        translate(bounds.left, bounds.top) {
            drawIntoCanvas {
                val canvas = it.nativeCanvas
                if (canvas.isHardwareAccelerated) {
                    canvas.drawRect(
                        -blur,
                        offset - blur,
                        bounds.width + blur,
                        bounds.height + offset + blur,
                        paint,
                    )
                }
            }
        }
    }
}

private const val DEPTH_SHADER =
    """
    uniform float2 uSize;
    uniform float uRadius;
    uniform float uOffset;
    uniform float uBlur;
    uniform float uInset;
    uniform float uAlpha;

    ${LightShaders.ROUNDED_BOX}

    half4 main(float2 xy) {
        float2 extent = uSize * 0.5;
        float2 pos = xy - extent;
        float r = clamp(uRadius, 0.0, min(extent.x, extent.y));
        float outside = clamp(roundedBox(pos, extent, r) + uInset, 0.0, 1.0);
        if (outside <= 0.0) {
            return half4(0.0);
        }
        float d = roundedBox(pos - float2(0.0, uOffset), extent, r);
        float shade = 1.0 - smoothstep(-uBlur, uBlur, d);
        return half4(0.0, 0.0, 0.0, half(shade * outside * uAlpha));
    }
    """
