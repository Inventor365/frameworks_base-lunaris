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

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.audiofx.Visualizer
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val BAR_COUNT = 6

private const val STALE_SIGNAL_TIMEOUT_MS = 400L

private val PausedRestLevels = floatArrayOf(0.24f, 0.56f, 0.88f, 0.48f, 0.72f, 0.32f)

private val ReactiveEnvelopes = floatArrayOf(0.45f, 0.82f, 1.00f, 0.72f, 0.90f, 0.52f)

private val ReactiveSmoothing = floatArrayOf(0.40f, 0.54f, 0.44f, 0.60f, 0.48f, 0.58f)

private val BeatSpring =
    spring<Float>(
        dampingRatio = 0.52f,
        stiffness = 320f,
    )

private val SettleSpring =
    spring<Float>(
        dampingRatio = 0.72f,
        stiffness = 160f,
    )

private data class IdleConfig(
    val minLevel: Float,
    val maxLevel: Float,
    val durationMs: Int,
    val phaseOffsetMs: Int,
)

private val IdleConfigs =
    arrayOf(
        IdleConfig(minLevel = 0.16f, maxLevel = 0.40f, durationMs = 560, phaseOffsetMs = 0),
        IdleConfig(minLevel = 0.34f, maxLevel = 0.76f, durationMs = 480, phaseOffsetMs = 110),
        IdleConfig(minLevel = 0.46f, maxLevel = 0.98f, durationMs = 520, phaseOffsetMs = 60),
        IdleConfig(minLevel = 0.28f, maxLevel = 0.68f, durationMs = 450, phaseOffsetMs = 210),
        IdleConfig(minLevel = 0.38f, maxLevel = 0.86f, durationMs = 540, phaseOffsetMs = 150),
        IdleConfig(minLevel = 0.18f, maxLevel = 0.46f, durationMs = 500, phaseOffsetMs = 270),
    )

@Composable
fun AudioReactiveBars(
    isPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    artworkDrawable: Drawable? = null,
    barWidth: Dp = 1.6.dp,
    maxBarHeight: Dp = 14.dp,
    spacing: Dp = 1.3.dp,
    startPadding: Dp = 0.dp,
    active: Boolean = true,
) {
    var rawAccentColor by remember { mutableStateOf<Color?>(null) }

    LaunchedEffect(artworkDrawable) {
        rawAccentColor = null
        if (artworkDrawable == null) return@LaunchedEffect
        val extracted =
            withContext(Dispatchers.Default) {
                runCatching {
                    val bmp = artworkDrawable.toBitmap(width = 64, height = 64)
                    try {
                        val palette = Palette.from(bmp).generate()
                        palette.lightVibrantSwatch?.rgb
                            ?: palette.vibrantSwatch?.rgb
                            ?: palette.lightMutedSwatch?.rgb
                            ?: palette.mutedSwatch?.rgb
                            ?: palette.dominantSwatch?.rgb
                    } finally {
                        if (bmp !== (artworkDrawable as? BitmapDrawable)?.bitmap) {
                            bmp.recycle()
                        }
                    }
                }
                    .getOrNull()
            }
        rawAccentColor = extracted?.let { Color(it) }
    }

    val barColor by
        animateColorAsState(
            targetValue =
                rawAccentColor?.let { accent ->
                    Color(
                        red = color.red * 0.60f + accent.red * 0.40f,
                        green = color.green * 0.60f + accent.green * 0.40f,
                        blue = color.blue * 0.60f + accent.blue * 0.40f,
                        alpha = color.alpha,
                    )
                } ?: color,
            animationSpec = tween(durationMillis = 500),
            label = "visualizer_accent",
        )

    val levelsFlow = remember { MutableStateFlow(PausedRestLevels.copyOf()) }

    val animatedLevels: List<Animatable<Float, AnimationVector1D>> = remember {
        List(BAR_COUNT) { i -> Animatable(PausedRestLevels[i]) }
    }

    val lastCaptureUptimeMs = remember { AtomicLong(0L) }
    var reactiveActive by remember { mutableStateOf(false) }

    LaunchedEffect(isPlaying, active) {
        if (!isPlaying || !active) {
            reactiveActive = false
            levelsFlow.value = PausedRestLevels.copyOf()
            return@LaunchedEffect
        }
        val smoothed = PausedRestLevels.copyOf()
        val listener =
            object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?,
                    waveform: ByteArray?,
                    samplingRate: Int,
                ) {
                    val safe = waveform ?: return
                    if (safe.size < BAR_COUNT) return

                    val windowSize = (safe.size / BAR_COUNT).coerceAtLeast(1)
                    for (i in 0 until BAR_COUNT) {
                        val start = i * windowSize
                        val end = if (i == BAR_COUNT - 1) safe.size else start + windowSize
                        val raw = safe.windowEnergy(start, end)
                        val shaped = (raw * ReactiveEnvelopes[i]).coerceIn(0.14f, 1f)
                        val prevWeight = ReactiveSmoothing[i]
                        smoothed[i] =
                            (smoothed[i] * prevWeight + shaped * (1f - prevWeight))
                                .coerceIn(0.14f, 1f)
                    }
                    lastCaptureUptimeMs.set(SystemClock.uptimeMillis())
                    levelsFlow.value = smoothed.copyOf()
                }

                override fun onFftDataCapture(
                    visualizer: Visualizer?,
                    fft: ByteArray?,
                    samplingRate: Int,
                ) = Unit
            }

        val visualizerRef = AtomicReference<Visualizer?>(null)
        try {
            val created =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val v = Visualizer(0)
                        visualizerRef.set(v)
                        val captureSizes = Visualizer.getCaptureSizeRange()
                        v.captureSize = captureSizes[1].coerceAtMost(256)
                        v.setDataCaptureListener(
                            listener,
                            Visualizer.getMaxCaptureRate() / 2,
                            true,
                            false,
                        )
                        v.enabled = true
                        v
                    }
                        .getOrNull()
                }
            if (created == null) {
                levelsFlow.value = PausedRestLevels.copyOf()
                return@LaunchedEffect
            }
            awaitCancellation()
        } finally {
            val toRelease = visualizerRef.getAndSet(null)
            if (toRelease != null) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { toRelease.enabled = false }
                    runCatching { toRelease.release() }
                }
            }
        }
    }

    LaunchedEffect(active, isPlaying) {
        if (!active) return@LaunchedEffect
        if (!isPlaying) {
            coroutineScope {
                for (index in 0 until BAR_COUNT) {
                    launch {
                        animatedLevels[index].animateTo(
                            PausedRestLevels[index],
                            animationSpec = SettleSpring,
                        )
                    }
                }
            }
            return@LaunchedEffect
        }
        levelsFlow.collectLatest { targets ->
            coroutineScope {
                for (index in 0 until BAR_COUNT) {
                    val target = targets[index]
                    launch { animatedLevels[index].animateTo(target, animationSpec = BeatSpring) }
                }
            }
        }
    }

    val idleFloats = rememberIdleBarLevels(enabled = active && isPlaying && !reactiveActive)

    LaunchedEffect(isPlaying, active) {
        if (!isPlaying || !active) {
            reactiveActive = false
            return@LaunchedEffect
        }
        while (true) {
            reactiveActive =
                (SystemClock.uptimeMillis() - lastCaptureUptimeMs.get()) < STALE_SIGNAL_TIMEOUT_MS
            delay(120L)
        }
    }

    val totalWidth = barWidth * BAR_COUNT + spacing * (BAR_COUNT - 1)

    Canvas(
        modifier =
            modifier
                .padding(start = startPadding)
                .size(width = totalWidth, height = maxBarHeight),
    ) {
        val barPx = barWidth.toPx()
        val spacingPx = spacing.toPx()
        val maxH = size.height
        val radius = CornerRadius(barPx / 2f, barPx / 2f)
        val useReactive = isPlaying && reactiveActive

        for (index in 0 until BAR_COUNT) {
            val level =
                (when {
                    useReactive -> animatedLevels[index].value
                    isPlaying -> idleFloats?.get(index)?.value ?: PausedRestLevels[index]
                    else -> PausedRestLevels[index]
                })
                    .coerceIn(0.14f, 1f)

            val barH = (maxH * level).coerceAtLeast(barPx)
            val left = index * (barPx + spacingPx)
            val top = (maxH - barH) / 2f

            drawRoundRect(
                color = barColor,
                topLeft = Offset(left, top),
                size = Size(barPx, barH),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun rememberIdleBarLevels(enabled: Boolean): Array<State<Float>>? {
    if (!enabled) return null
    val idleTransition = rememberInfiniteTransition(label = "visualizer_idle")
    return Array(BAR_COUNT) { index ->
        val cfg = IdleConfigs[index]
        val start = if (index % 2 == 0) cfg.minLevel else cfg.maxLevel
        val end = if (index % 2 == 0) cfg.maxLevel else cfg.minLevel
        idleTransition.animateFloat(
            initialValue = start,
            targetValue = end,
            animationSpec =
                InfiniteRepeatableSpec(
                    animation =
                        tween(
                            durationMillis = cfg.durationMs,
                            delayMillis = cfg.phaseOffsetMs,
                            easing = FastOutSlowInEasing,
                        ),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "idle_$index",
        )
    }
}

private fun ByteArray.windowEnergy(start: Int, end: Int): Float {
    if (start >= end || start < 0 || end > size) return 0.16f
    var sum = 0f
    var count = 0
    for (i in start until end) {
        val unsigned = this[i].toInt() and 0xFF
        val amplitude = unsigned - 128
        val n = abs(amplitude) / 128f
        sum += n * n
        count++
    }
    if (count == 0) return 0.16f
    return sqrt(sqrt(sum / count)).coerceIn(0.14f, 1f)
}
