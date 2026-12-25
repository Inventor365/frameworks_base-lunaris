/*
 * Copyright (C) 2024-2026 Lunaris AOSP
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

package com.android.systemui.media

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import com.android.systemui.media.remedia.motionart.LunarisMotionArtPlayer
import com.android.systemui.media.remedia.motionart.LunarisMotionArtTextureView
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

internal class FramedMediaArtView(context: Context) : FrameLayout(context) {
    enum class Style {
        FRAMED,
        FADE_BLUR,
    }

    private val artwork = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val density = resources.displayMetrics.density
    private val framedBackground =
        GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = FRAMED_CORNER_RADIUS_DP * density
        }
    private val framedForeground =
        GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = FRAMED_CORNER_RADIUS_DP * density
            setStroke(density.roundToInt().coerceAtLeast(1), Color.argb(210, 255, 255, 255))
        }
    private val topFadePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
    private val bottomFadePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
    private var fadeMaskHeight = -1
    private var topFadePx = 0
    private var bottomFadePx = 0
    var style = Style.FRAMED
        private set
    private var source: Drawable? = null
    private var pendingArtwork: Drawable? = null
    private var activeTransition: TransitionDrawable? = null
    private var motionView: LunarisMotionArtTextureView? = null
    private var motionFile: File? = null

    private val finalizeTransition = Runnable {
        val next = pendingArtwork
        val transition = activeTransition
        pendingArtwork = null
        activeTransition = null
        if (next != null && artwork.drawable === transition) {
            artwork.setImageDrawable(next)
        }
    }

    init {
        outlineAmbientShadowColor = Color.argb(100, 0, 0, 0)
        outlineSpotShadowColor = Color.argb(180, 0, 0, 0)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(artwork, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyStyle()
    }

    fun updateStyle(newStyle: Style): Boolean {
        if (style == newStyle) return false
        style = newStyle
        applyStyle()
        invalidate()
        return true
    }

    private fun applyStyle() {
        when (style) {
            Style.FRAMED -> {
                background = framedBackground
                foreground = framedForeground
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                elevation = FRAMED_ELEVATION_DP * density
            }
            Style.FADE_BLUR -> {
                background = null
                foreground = null
                outlineProvider = null
                clipToOutline = false
                elevation = 0f
                if (height >= 2) ensureFadeMaskShaders(height)
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (style == Style.FADE_BLUR && h >= 2 && h != fadeMaskHeight) {
            ensureFadeMaskShaders(h)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (style != Style.FADE_BLUR || width <= 0 || height < 2) {
            super.dispatchDraw(canvas)
            return
        }
        ensureFadeMaskShaders(height)
        val saveCount = canvas.saveCount
        val topSaveCount = canvas.saveUnclippedLayer(0, 0, width, topFadePx)
        val bottomSaveCount = canvas.saveUnclippedLayer(0, height - bottomFadePx, width, height)
        super.dispatchDraw(canvas)
        canvas.restoreUnclippedLayer(bottomSaveCount, bottomFadePaint)
        canvas.restoreUnclippedLayer(topSaveCount, topFadePaint)
        canvas.restoreToCount(saveCount)
    }

    private fun ensureFadeMaskShaders(targetHeight: Int) {
        if (
            fadeMaskHeight == targetHeight &&
                topFadePaint.shader != null &&
                bottomFadePaint.shader != null
        ) {
            return
        }
        fadeMaskHeight = targetHeight
        val halfHeight = (targetHeight / 2).coerceAtLeast(1)
        val topHeight = (targetHeight * FADE_TOP_FRACTION).roundToInt().coerceIn(1, halfHeight)
        val bottomHeight =
            (targetHeight * FADE_BOTTOM_FRACTION).roundToInt().coerceIn(1, targetHeight - topHeight)
        topFadePx = topHeight
        bottomFadePx = bottomHeight
        topFadePaint.shader = buildFadeOutShader(0f, topHeight.toFloat(), fadeOutAtEnd = false)
        bottomFadePaint.shader =
            buildFadeOutShader(
                (targetHeight - bottomHeight).toFloat(),
                targetHeight.toFloat(),
                fadeOutAtEnd = true,
            )
    }

    private fun buildFadeOutShader(
        startY: Float,
        endY: Float,
        fadeOutAtEnd: Boolean,
    ): LinearGradient {
        val colors = IntArray(FADE_CURVE_STEPS + 1)
        val positions = FloatArray(FADE_CURVE_STEPS + 1)
        for (step in 0..FADE_CURVE_STEPS) {
            val t = step.toFloat() / FADE_CURVE_STEPS
            val edge = if (fadeOutAtEnd) t else 1f - t
            val erase = edge * edge * (3f - 2f * edge)
            positions[step] = t
            colors[step] = Color.argb((erase * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
        }
        return LinearGradient(0f, startY, 0f, endY, colors, positions, Shader.TileMode.CLAMP)
    }

    fun setArtwork(drawable: Drawable) {
        if (source === drawable) return
        source = drawable
        removeCallbacks(finalizeTransition)
        pendingArtwork = null
        activeTransition = null

        val next = drawable.constantState?.newDrawable(resources)?.mutate() ?: drawable
        val previous = (artwork.drawable as? TransitionDrawable)?.getDrawable(1) ?: artwork.drawable
        if (
            previous != null &&
                isAttachedToWindow &&
                visibility == VISIBLE &&
                sameAspectRatio(previous, next)
        ) {
            val transition =
                TransitionDrawable(arrayOf(previous, next)).apply {
                    isCrossFadeEnabled = false
                }
            pendingArtwork = next
            activeTransition = transition
            artwork.setImageDrawable(transition)
            transition.startTransition(CROSSFADE_DURATION_MS)
            postDelayed(finalizeTransition, CROSSFADE_DURATION_MS.toLong())
        } else {
            artwork.setImageDrawable(next)
        }
    }

    private fun sameAspectRatio(a: Drawable, b: Drawable): Boolean {
        val aw = a.intrinsicWidth
        val ah = a.intrinsicHeight
        val bw = b.intrinsicWidth
        val bh = b.intrinsicHeight
        if (aw <= 0 || ah <= 0 || bw <= 0 || bh <= 0) return false
        return abs(aw.toFloat() / ah - bw.toFloat() / bh) < 0.05f
    }

    fun setMotionArt(file: File?) {
        if (motionFile == file) return
        clearMotionArt()
        if (file == null) return
        motionFile = file
        val video =
            LunarisMotionArtTextureView(context).apply {
                isOpaque = false
                alpha = 0f
            }
        motionView = video
        video.loopingPlayer =
            LunarisMotionArtPlayer(video, file, crop = true) { rendering ->
                video.animate().cancel()
                if (rendering) {
                    video.animate().alpha(1f).setDuration(400).start()
                } else {
                    video.alpha = 0f
                }
            }
        video.surfaceTextureListener = video.loopingPlayer
        video.loopingPlayer?.setPlaying(true)
        addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun clearMotionArt() {
        motionView?.let { video ->
            video.animate().cancel()
            video.loopingPlayer?.release()
            video.surfaceTextureListener = null
            video.loopingPlayer = null
            removeView(video)
        }
        motionView = null
        motionFile = null
    }

    fun clear() {
        removeCallbacks(finalizeTransition)
        pendingArtwork = null
        activeTransition = null
        clearMotionArt()
        artwork.setImageDrawable(null)
        source = null
        setRenderEffect(null)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(finalizeTransition)
        pendingArtwork = null
        activeTransition = null
        clearMotionArt()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val CROSSFADE_DURATION_MS = 220
        private const val FRAMED_CORNER_RADIUS_DP = 22f
        private const val FRAMED_ELEVATION_DP = 24f
        private const val FADE_TOP_FRACTION = 0.20f
        private const val FADE_BOTTOM_FRACTION = 0.24f
        private const val FADE_CURVE_STEPS = 12
    }
}
