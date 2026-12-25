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
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import java.text.NumberFormat
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ChargingRingGlowView(
    context: Context,
    batteryLevel: Int,
    private val showBackdrop: Boolean,
) : View(context) {

    private val showNumber = batteryLevel in 0..100
    private val level = if (showNumber) batteryLevel else 100
    private val target = level / 100f

    private val fillEnd = FILL_START + FILL_DURATION
    private val fullAt = fillEnd - 60f
    private val coolStart = fillEnd + BLOOM
    private val dissolveStart = coolStart + COOL * 0.8f
    private val total = dissolveStart + DISSOLVE_DURATION

    private val shader = RuntimeShader(RING_SHADER)
    private val ringPaint = Paint().apply { shader = this@ChargingRingGlowView.shader }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
            typeface =
                Typeface.create(
                    Typeface.create(
                        context.getString(
                            com.android.internal.R.string.config_headlineFontFamily
                        ),
                        Typeface.NORMAL,
                    ),
                    TEXT_WEIGHT,
                    false,
                )
        }
    private val textNode = RenderNode("ChargingRingNumber")
    private val percentFormat = NumberFormat.getPercentInstance()
    private val density = resources.displayMetrics.density

    private var animator: ValueAnimator? = null
    private var elapsed = 0f
    private var shownNumber = -1
    private var ringRadius = 0f

    val duration: Long
        get() = total.toLong()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        elapsed = 0f
        animator =
            ValueAnimator.ofFloat(0f, total).apply {
                duration = (total / max(1f, ValueAnimator.getDurationScale())).toLong()
                interpolator = LINEAR
                addUpdateListener {
                    elapsed = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        textNode.discardDisplayList()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ringRadius = min(min(w, h) * 0.33f, MAX_RADIUS_DP * density)
        textPaint.textSize = ringRadius * 0.32f
        shownNumber = -1
    }

    override fun onDraw(canvas: Canvas) {
        if (ringRadius <= 0f || elapsed <= 0f || elapsed >= total) return

        val centerX = width * 0.5f
        val centerY = height * 0.5f
        val fill = phase(FILL_START, fillEnd, FILL)
        val turn = phase(fullAt, total)
        val cool = smooth(phase(coolStart, coolStart + COOL))
        val bloom = smooth((fill - 0.88f) / 0.12f) * (1f - cool)
        val violet = smooth((fill - 0.62f) / 0.2f) * (1f - smooth(turn / 0.1f))
        val flare =
            smooth(phase(fullAt - 80f, fullAt + 60f)) *
                (1f - smooth(phase(fullAt + 60f, fullAt + 320f)))
        val soft = phase(dissolveStart, total)
        val dim = phase(0f, 220f) * (1f - smooth(soft))

        shader.setFloatUniform("uCenter", centerX, centerY)
        shader.setFloatUniform("uRadius", ringRadius)
        shader.setFloatUniform("uFill", fill)
        shader.setFloatUniform("uBloom", bloom)
        shader.setFloatUniform("uViolet", violet)
        shader.setFloatUniform("uFlare", flare)
        shader.setFloatUniform("uDrift", 0.19f * fill + 0.08f * bloom - 0.36f * turn)
        shader.setFloatUniform("uOrbit", 0.40f + 0.32f * turn)
        shader.setFloatUniform("uSoft", soft)
        shader.setFloatUniform(
            "uGlow",
            smooth(phase(FILL_START, FILL_START + 160f)) * (1f - soft * soft * soft),
        )
        shader.setFloatUniform("uDim", if (showBackdrop) MAX_DIM * dim else 0f)
        shader.setFloatUniform("uDisc", if (showBackdrop) 0f else MAX_DIM * dim)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), ringPaint)

        if (showNumber) drawNumber(canvas, centerX, centerY, fill, soft)
    }

    private fun drawNumber(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        fill: Float,
        soft: Float,
    ) {
        val enter = phase(FILL_START, FILL_START + 260f, FILL)
        val alpha = enter * (1f - soft * soft * soft)
        if (alpha <= 0f) return

        val number = (min(fill, target) * 100f).roundToInt()
        if (number != shownNumber || !textNode.hasDisplayList()) {
            shownNumber = number
            recordNumber(percentFormat.format(number / 100.0))
        }

        val blur = MAX_TEXT_BLUR_DP * density * max(1f - enter, soft)
        val scale = (0.88f + 0.12f * enter) * (1f - 0.12f * soft)
        textNode.alpha = alpha
        textNode.scaleX = scale
        textNode.scaleY = scale
        textNode.setRenderEffect(
            if (blur > 0.5f) {
                RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL)
            } else {
                null
            }
        )
        canvas.save()
        canvas.translate(centerX - textNode.width * 0.5f, centerY - textNode.height * 0.5f)
        canvas.drawRenderNode(textNode)
        canvas.restore()
    }

    private fun recordNumber(text: String) {
        val padding = MAX_TEXT_BLUR_DP * density * 2f
        val nodeWidth = ceil(ringRadius * 1.4f + padding * 2f).toInt()
        val nodeHeight = ceil(textPaint.textSize * 1.4f + padding * 2f).toInt()
        textNode.setPosition(0, 0, nodeWidth, nodeHeight)
        textNode.pivotX = nodeWidth * 0.5f
        textNode.pivotY = nodeHeight * 0.5f
        val baseline = (nodeHeight - textPaint.ascent() - textPaint.descent()) * 0.5f
        val recording = textNode.beginRecording(nodeWidth, nodeHeight)
        try {
            recording.drawText(text, nodeWidth * 0.5f, baseline, textPaint)
        } finally {
            textNode.endRecording()
        }
    }

    private fun phase(start: Float, end: Float, interpolator: Interpolator = LINEAR): Float =
        interpolator.getInterpolation(((elapsed - start) / (end - start)).coerceIn(0f, 1f))

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        private const val FILL_START = 60f
        private const val FILL_DURATION = 1000f
        private const val BLOOM = 420f
        private const val COOL = 260f
        private const val DISSOLVE_DURATION = 440f

        private const val MAX_DIM = 0.7f
        private const val MAX_RADIUS_DP = 170f
        private const val MAX_TEXT_BLUR_DP = 10f
        private const val TEXT_WEIGHT = 600

        private val LINEAR = LinearInterpolator()
        private val FILL = PathInterpolator(0.4f, 0.15f, 0.45f, 1f)

        private const val RING_SHADER =
            """
            uniform float2 uCenter;
            uniform float uRadius;
            uniform float uFill;
            uniform float uBloom;
            uniform float uViolet;
            uniform float uFlare;
            uniform float uDrift;
            uniform float uOrbit;
            uniform float uSoft;
            uniform float uGlow;
            uniform float uDim;
            uniform float uDisc;

            const float TAU = 6.2831853;

            float noise(float2 p) {
                return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
            }

            float spot(float a, float center, float spread) {
                float d = fract(a - center + 0.5) - 0.5;
                return exp(-d * d / (2.0 * spread * spread));
            }

            half4 main(float2 pos) {
                float2 p = pos - uCenter;
                float r = length(p) / uRadius;
                float dim = max(uDim, uDisc * (1.0 - smoothstep(1.0, 1.7, r)));
                if (r < 0.6 || r > 1.8 + 0.6 * min(uFlare * 20.0, 1.0)) {
                    return half4(0.0, 0.0, 0.0, half(dim));
                }

                float a = fract(atan(p.x, -p.y) / TAU + 1.12) - 0.12;
                float head = min(uFill + 0.05, 0.88);
                float arc = smoothstep(-0.12, 0.03, a) * (1.0 - smoothstep(head - 0.11, head, a));
                arc = mix(arc, 1.0, smoothstep(0.84, 0.96, uFill));
                if (arc <= 0.0) {
                    return half4(0.0, 0.0, 0.0, half(dim));
                }

                float spread = mix(0.034, 0.055, uBloom);
                float lobes = 0.35 * spot(a, 0.060 - uDrift, spread)
                        + spot(a, 0.3275 - uDrift, spread)
                        + spot(a, 0.500 - uDrift, spread)
                        + spot(a, 0.827 - uDrift, spread)
                        + 0.6 * uBloom * spot(a, 0.060 - uDrift, spread);
                lobes = min(lobes, 1.0);
                float gap = (1.0 - lobes) * smoothstep(0.36, 0.46, a)
                        * (1.0 - smoothstep(0.79, 0.88, a)) * uViolet;

                float width = mix(mix(0.014, 0.046, lobes), mix(0.036, 0.062, lobes), uBloom);
                width = mix(width, max(width, 0.036), gap) + 0.016 * uFlare;
                width *= mix(0.4, 1.0, arc);

                float edge = 0.965 + 0.035 * uFill + 0.012 * uFlare - 0.055 * uSoft;
                float d = r - edge;
                float outer = max(d, 0.0);
                float under = min(d, 0.0) / 0.012;
                float inner = exp(-under * under);

                float3 ember = float3(1.0, 0.26, 0.08);
                float3 violet = float3(0.52, 0.09, 1.20);
                float3 peach = float3(1.0, 0.60, 0.33);
                float3 cyan = float3(0.20, 0.95, 1.05);
                float cool = min(spot(a, uOrbit, 0.055) + spot(a, uOrbit + 0.54, 0.065), 1.0);
                float3 rich = mix(peach, float3(0.72, 0.80, 0.74), 0.45 * lobes);
                rich = mix(rich, cyan, cool);
                float3 tint = mix(mix(ember, violet, gap), rich, uBloom);
                tint = mix(tint, cyan, cool * smoothstep(0.0, 0.7, uBloom));

                float whiteWidth = width * mix(0.42, 0.54, uBloom);
                float3 energy = tint * (9.0 * exp(-outer / width)
                        + mix(0.35, 1.5, uBloom) * exp(-outer / 0.12))
                        + mix(3.6, 9.0, uBloom) * exp(-outer / whiteWidth);
                energy += uFlare * mix(float3(0.42, 0.46, 0.62), cyan, 0.7 * cool)
                        * exp(-outer / 0.26);
                energy *= inner;

                if (uSoft > 0.0) {
                    float blur = 0.028 + 0.030 * uSoft;
                    float core = exp(-d * d / (2.0 * blur * blur));
                    float haze = exp(-pow(max(d - 0.01, 0.0) / 0.075, 1.4))
                            * smoothstep(-0.09, 0.03, d);
                    float3 melted = float3(2.2, 1.65, 1.10) * core * mix(0.16, 1.0, lobes)
                            + float3(1.0, 0.24, 0.10) * haze * mix(1.0, 1.7, lobes);
                    energy = mix(energy, melted, smoothstep(0.05, 0.5, uSoft));
                }

                float3 color = 1.0 - exp(-energy);
                float2 inward = float2(fract(a - uOrbit + 0.5) - 0.5, r - edge + 0.02);
                inward.x *= TAU;
                float glint = exp(-dot(inward, inward) / 0.018) * uBloom * step(d, 0.0);
                color += (1.0 - color) * float3(0.10, 0.46, 0.62) * glint;
                color *= arc * uGlow;

                float peak = max(color.r, max(color.g, color.b));
                float alpha = peak + dim * (1.0 - peak);
                color += (noise(pos) - 0.5) / 255.0 * peak;
                return half4(half3(clamp(color, 0.0, alpha)), half(alpha));
            }
            """
    }
}
