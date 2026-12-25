/*
 * Copyright (C) 2026 Lunaris AOSP
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.systemui.charging

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.view.View
import android.view.WindowManager
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import com.android.internal.graphics.drawable.BackgroundBlurDrawable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ChargingGlowView(context: Context, private val showBackdrop: Boolean) : View(context) {

    private val shader = RuntimeShader(GLOW_SHADER)
    private val paint = Paint().apply { shader = this@ChargingGlowView.shader }
    private val maxBlurRadius = MAX_BLUR_RADIUS_DP * resources.displayMetrics.density

    private var blurDrawable: BackgroundBlurDrawable? = null
    private var animator: ValueAnimator? = null
    private var elapsed = 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val windowManager = context.getSystemService(WindowManager::class.java)
        if (showBackdrop && windowManager?.isCrossWindowBlurEnabled == true) {
            blurDrawable = viewRootImpl?.createBackgroundBlurDrawable()?.apply { setBlurRadius(0) }
            background = blurDrawable
        }
        elapsed = 0f
        animator =
            ValueAnimator.ofFloat(0f, DURATION.toFloat()).apply {
                duration = (DURATION / max(1f, ValueAnimator.getDurationScale())).toLong()
                interpolator = LINEAR
                addUpdateListener {
                    elapsed = it.animatedValue as Float
                    updateBlur()
                    invalidate()
                }
                start()
            }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        blurDrawable?.setBlurRadius(0)
        blurDrawable = null
        background = null
        super.onDetachedFromWindow()
    }

    private fun updateBlur() {
        val amount = phase(0f, 330f) * (1f - phase(1040f, 1480f))
        blurDrawable?.setBlurRadius((maxBlurRadius * amount).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || elapsed <= 0f || elapsed >= DURATION) return

        val extent = min(w, h * 0.62f)
        val fade = phase(1110f, 1480f)
        val restY = h + (1f - phase(0f, 600f, RISE)) * extent * 0.92f
        val topY = extent * (-0.1f - 0.35f * fade)
        val centerY = restY + (topY - restY) * phase(850f, 1300f, SWEEP)
        val travel = (centerY / h).coerceIn(0f, 1f)
        val squeeze = 4f * travel * (1f - travel)
        val radiusX = w * (1.15f - 0.35f * squeeze + 0.35f * fade)
        val radiusY = extent * (0.8f - 0.1f * squeeze - 0.15f * fade)
        val maxDim =
            when {
                !showBackdrop -> 0f
                blurDrawable != null -> DIM_WITH_BLUR
                else -> DIM_WITHOUT_BLUR
            }

        shader.setFloatUniform("uSize", w, h)
        shader.setFloatUniform("uCenter", w * 0.54f, centerY)
        shader.setFloatUniform("uRadius", radiusX, radiusY)
        shader.setFloatUniform("uTilt", extent * 0.16f)
        shader.setFloatUniform("uGlow", phase(0f, 200f) * (1f - fade))
        shader.setFloatUniform("uHeat", phase(400f, 920f))
        shader.setFloatUniform("uCool", phase(1000f, 1225f))
        shader.setFloatUniform("uDim", maxDim * phase(0f, 300f) * (1f - phase(1000f, 1480f)))
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun phase(start: Float, end: Float, interpolator: Interpolator = LINEAR): Float =
        interpolator.getInterpolation(((elapsed - start) / (end - start)).coerceIn(0f, 1f))

    companion object {
        const val DURATION = 1500L

        private const val MAX_BLUR_RADIUS_DP = 24f
        private const val DIM_WITH_BLUR = 0.55f
        private const val DIM_WITHOUT_BLUR = 0.68f

        private val LINEAR = LinearInterpolator()
        private val RISE = PathInterpolator(0.2f, 0.6f, 0.2f, 1f)
        private val SWEEP = PathInterpolator(0.35f, 0f, 0.1f, 1f)

        private const val GLOW_SHADER =
            """
            uniform float2 uSize;
            uniform float2 uCenter;
            uniform float2 uRadius;
            uniform float uTilt;
            uniform float uGlow;
            uniform float uHeat;
            uniform float uCool;
            uniform float uDim;

            float noise(float2 p) {
                return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
            }

            half4 main(float2 pos) {
                float x = pos.x / uSize.x;
                float2 q = (pos - uCenter + float2(0.0, (x - 0.5) * uTilt)) / uRadius;
                float d = length(q);
                float mask = 1.0 - smoothstep(0.48, 1.14, d);

                float3 violet = float3(0.33, 0.13, 0.80);
                float3 magenta = float3(0.86, 0.47, 0.80);
                float3 orange = float3(0.85, 0.49, 0.20);
                float3 edge = mix(violet, magenta, smoothstep(-0.04, 0.44, x));
                edge = mix(edge, orange, smoothstep(0.30, 0.84, x));

                float3 lilac = float3(0.84, 0.72, 0.98);
                float3 blush = float3(0.99, 0.91, 0.97);
                float3 cream = float3(0.97, 0.85, 0.68);
                float3 core = mix(lilac, blush, smoothstep(0.0, 0.42, x));
                core = mix(core, cream, smoothstep(0.42, 1.0, x));

                float lift = 1.0 - smoothstep(mix(-0.10, 0.42, uHeat), mix(0.95, 1.10, uHeat), d);
                lift *= mix(0.75, 1.0, uHeat) * smoothstep(-0.06, 0.30, x);
                float3 color = mix(edge, core, lift);

                float3 mint = mix(float3(0.60, 0.62, 0.95), float3(0.76, 0.94, 0.84),
                        smoothstep(0.1, 0.6, x));
                color = mix(color, mint, uCool * smoothstep(0.1, 0.8, mask) * 0.8);

                float glow = mask * uGlow;
                float alpha = glow + uDim * (1.0 - glow);
                float3 rgb = color * glow + (noise(pos) - 0.5) / 255.0 * alpha;
                return half4(half3(clamp(rgb, 0.0, alpha)), half(alpha));
            }
            """
    }
}
