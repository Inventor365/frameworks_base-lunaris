/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axion.volume.ui.composable

import android.media.AudioManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.axion.blur.axBlurBackground
import com.android.systemui.axion.volume.domain.model.AxionStreamInfo
import com.android.systemui.axion.volume.ui.viewmodel.AxionVolumeDialogViewModel
import com.android.systemui.haptics.slider.SeekableSliderTrackerConfig
import com.android.systemui.haptics.slider.SliderHapticFeedbackConfig
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.res.R
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ThinWidth = 7.dp
private val ThinHeight = 124.dp
private val GrownWidth = 54.dp
private val GrownHeight = 164.dp
private val GrownCornerRadius = 18.dp
private val GrownIconSize = 24.dp
private val GrownIconCenter = 28.dp
private val MaxStretch = 10.dp
private const val MaxOverscroll = 0.3f
private const val StretchSquash = 0.35f
private const val LeanGain = 2.2f
private const val MaxLean = 0.45f
private const val SpeakerWaves = 3
private const val GlyphSize = 24f
private const val BlurTintSteps = 16f
private const val AppVolumeSteps = 100
private const val GrownLingerMs = 900L
private const val LevelHoldMs = 250L
private val GlyphCenter = Offset(GlyphSize / 2, GlyphSize / 2)
private val IconOnFill = Color(0xFF66615B)
private val WaveStroke = Stroke(1.8f, cap = StrokeCap.Round)

private class PillDragTarget(val steps: Int, val apply: (Float) -> Unit)

private class PillShape(private val pill: Density.(Size) -> RoundRect) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rounded(density.pill(size))
}

private fun Density.pillRadius(width: Float, grow: Float, reveal: Float): Float {
    val resting = lerp(width / 2, GrownCornerRadius.toPx(), grow).coerceAtMost(width / 2)
    // Release the mask near the end so the style's own corners take over smoothly.
    return resting * ((1f - reveal) / 0.25f).coerceIn(0f, 1f)
}

private fun Density.pillRect(
    size: Size,
    grow: Float,
    reveal: Float,
    stretch: Float,
    leftEdge: Boolean,
): RoundRect {
    val stretchPx = stretch * MaxStretch.toPx() * (1f - reveal)
    val pillWidth = lerp(ThinWidth.toPx(), GrownWidth.toPx(), grow) - abs(stretchPx) * StretchSquash
    val width = lerp(pillWidth, size.width, reveal)
    val height = lerp(lerp(ThinHeight.toPx(), GrownHeight.toPx(), grow), size.height, reveal)
    val left = if (leftEdge) 0f else size.width - width
    val top = (size.height - height) / 2
    return RoundRect(
        left,
        top - stretchPx.coerceAtLeast(0f),
        left + width,
        top + height - stretchPx.coerceAtMost(0f),
        cornerRadius = CornerRadius(pillRadius(width, grow, reveal)),
    )
}

private fun rubberBand(overscroll: Float): Float {
    val pull = (abs(overscroll) / MaxOverscroll).coerceIn(0f, 1f)
    val eased = 1f - (1f - pull) * (1f - pull)
    return if (overscroll < 0f) -eased else eased
}

private class SpeakerGlyph {
    private val slashGap = Path()
    private val body = Path().apply {
        moveTo(2f, 10.5f)
        quadraticTo(2f, 9f, 3.5f, 9f)
        lineTo(6.5f, 9f)
        lineTo(10.2f, 5.6f)
        quadraticTo(11.5f, 4.4f, 11.5f, 6.2f)
        lineTo(11.5f, 17.8f)
        quadraticTo(11.5f, 19.6f, 10.2f, 18.4f)
        lineTo(6.5f, 15f)
        lineTo(3.5f, 15f)
        quadraticTo(2f, 15f, 2f, 13.5f)
        close()
    }

    fun DrawScope.draw(color: Color, alpha: Float, waves: Float, slash: Float, mirrored: Boolean) {
        val unit = size.width / GlyphSize
        withTransform({
            if (mirrored) scale(-1f, 1f)
            scale(unit, unit, Offset.Zero)
        }) {
            if (slash > 0f) {
                val end = lerp(3f, 21f, slash)
                val muteScale = lerp(1f, 1.25f, slash)
                slashGap.rewind()
                slashGap.moveTo(1.7f, 4.3f)
                slashGap.lineTo(4.3f, 1.7f)
                slashGap.lineTo(end + 1.3f, end - 1.3f)
                slashGap.lineTo(end - 1.3f, end + 1.3f)
                slashGap.close()
                clipPath(slashGap, ClipOp.Difference) {
                    withTransform({ scale(muteScale, muteScale, GlyphCenter) }) {
                        drawSpeaker(color, alpha, waves)
                    }
                }
                drawLine(
                    color, Offset(3f, 3f), Offset(end, end),
                    strokeWidth = 1.8f, cap = StrokeCap.Round, alpha = alpha,
                )
            } else {
                drawSpeaker(color, alpha, waves)
            }
        }
    }

    private fun DrawScope.drawSpeaker(color: Color, alpha: Float, waves: Float) {
        val shown = waves.coerceIn(0f, SpeakerWaves.toFloat())
        withTransform({ translate(lerp(5.25f, -0.5f, shown / SpeakerWaves), 0f) }) {
            drawPath(body, color, alpha)
            repeat(SpeakerWaves) { index ->
                val wave = (shown - index).coerceIn(0f, 1f)
                if (wave > 0f) drawWave(color, 4f + 3.5f * index - 1.5f * (1f - wave), wave * alpha)
            }
        }
    }

    private fun DrawScope.drawWave(color: Color, radius: Float, alpha: Float) {
        drawArc(
            color, startAngle = -42f, sweepAngle = 84f, useCenter = false,
            topLeft = Offset(11f - radius, 12f - radius), size = Size(radius * 2, radius * 2),
            alpha = alpha, style = WaveStroke,
        )
    }
}

private fun DrawScope.drawPillIcon(
    pill: RoundRect,
    fillTop: Float,
    grow: Float,
    opacity: Float,
    pop: Float,
    icon: DrawScope.(Color, Float) -> Unit,
) {
    val alpha = ((grow - 0.4f) / 0.6f).coerceIn(0f, 1f) * opacity
    if (alpha <= 0f) return
    val iconSize = GrownIconSize.toPx() * lerp(0.6f, 1f, grow) * (1f + pop)
    val iconLeft = (pill.left + pill.right - iconSize) / 2
    val iconTop = pill.bottom - GrownIconCenter.toPx() - iconSize / 2
    fun drawTinted(color: Color) = withTransform({
        inset(iconLeft, iconTop, size.width - iconLeft - iconSize, size.height - iconTop - iconSize)
    }) { icon(color, alpha) }
    clipRect(bottom = fillTop.coerceAtLeast(0f)) { drawTinted(Color.White) }
    clipRect(top = fillTop) { drawTinted(IconOnFill) }
}

@Composable
private fun rememberFollower(target: () -> Float, spec: () -> AnimationSpec<Float>): State<Float> {
    val follower = remember { Animatable(target()) }
    LaunchedEffect(follower) {
        snapshotFlow(target).collect { value ->
            if (value != follower.targetValue) launch { follower.animateTo(value, spec()) }
        }
    }
    return follower.asState()
}

@Composable
internal fun CompactVolumePill(
    viewModel: AxionVolumeDialogViewModel,
    style: VolumeStyle,
    panel: @Composable () -> Unit,
) {
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val state = ui.dialogState
    val stream = state.volumeStreams.find { it.streamType == state.activeStream }
        ?: state.volumeStreams.find { it.streamType == AudioManager.STREAM_MUSIC }
    val app = state.appVolumes.find { it.packageName == state.activeAppPackageName }
        ?.takeIf { style == VolumeStyle.MOTO }
    val level = when {
        app != null -> if (app.isMuted) 0f else app.volume
        stream == null || stream.isMuted -> 0f
        else -> stream.level
    }.coerceIn(0f, 1f)
    var dragging by remember { mutableStateOf(false) }
    var dragLevel by remember { mutableStateOf<Float?>(null) }
    var grown by remember { mutableStateOf(false) }
    var overscroll by remember { mutableFloatStateOf(0f) }
    val currentLevel by rememberUpdatedState(level)
    val shownLevel = { dragLevel ?: currentLevel }
    val waveCount by remember {
        derivedStateOf { ceil(shownLevel() * SpeakerWaves).toInt().coerceIn(0, SpeakerWaves) }
    }
    val fill by rememberFollower(shownLevel) {
        if (dragging) {
            spring(dampingRatio = 1f, stiffness = 2600f)
        } else {
            spring(dampingRatio = 0.82f, stiffness = 800f)
        }
    }
    val trailingLevel by rememberFollower(shownLevel) { spring(dampingRatio = 0.75f, stiffness = 160f) }
    val rubber by rememberFollower({ overscroll }) {
        if (overscroll != 0f) {
            spring(dampingRatio = 1f, stiffness = 1500f)
        } else {
            spring(dampingRatio = 0.5f, stiffness = 420f)
        }
    }
    val growSpring by animateFloatAsState(
        if (grown) 1f else 0f,
        if (grown) {
            spring(dampingRatio = 0.7f, stiffness = 420f)
        } else {
            spring(dampingRatio = 0.95f, stiffness = 380f)
        },
        label = "Pill grow",
    )
    val waves by animateFloatAsState(
        waveCount.toFloat(),
        spring(dampingRatio = 0.9f, stiffness = 500f),
        label = "Speaker waves",
    )
    val slash by animateFloatAsState(
        if (waveCount == 0) 1f else 0f,
        spring(dampingRatio = 1f, stiffness = 500f),
        label = "Mute slash",
    )
    val iconPop = remember { Animatable(0f) }
    val atLimit by remember { derivedStateOf { dragging && (shownLevel() <= 0f || shownLevel() >= 1f) } }
    var revealed by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        if (revealed) 1f else 0f, tween(320, easing = FastOutSlowInEasing), label = "Panel reveal"
    )
    val edgeProgress = remember { Animatable(0f) }
    LaunchedEffect(ui.isVisible) {
        if (ui.isVisible) {
            withFrameNanos { }
            edgeProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 480f),
            )
        } else {
            edgeProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 190, easing = FastOutLinearInEasing),
            )
        }
    }

    val growProgress = { growSpring.coerceAtLeast(0f) }
    val stretch = {
        val grow = growProgress().coerceAtMost(1f)
        if (grow == 0f) {
            0f
        } else {
            val lean = ((fill - trailingLevel) * LeanGain).coerceIn(-MaxLean, MaxLean)
            (rubber + lean * grow).coerceIn(-1f, 1f)
        }
    }
    val showGrown by remember { derivedStateOf { growSpring > 0f && progress < 1f } }

    LaunchedEffect(dragging) {
        if (!dragging && dragLevel != null) {
            delay(LevelHoldMs)
            dragLevel = null
        }
    }
    LaunchedEffect(dragging, level, ui.isVisible, revealed) {
        when {
            dragging -> grown = true
            revealed || !ui.isVisible -> grown = false
            grown -> {
                delay(GrownLingerMs)
                grown = false
            }
        }
    }

    val showTapTarget by remember { derivedStateOf { progress < 1f } }
    val startSide = ui.isLeftSide
    val layoutDirection = LocalLayoutDirection.current
    val leftEdge = startSide == (layoutDirection == LayoutDirection.Ltr)
    val edgeSign = if (leftEdge) -1f else 1f
    val currentEdgeSign by rememberUpdatedState(edgeSign)
    val pillShape = remember(leftEdge) {
        PillShape { size -> pillRect(size, growProgress(), progress, stretch(), leftEdge) }
    }

    val density = LocalDensity.current
    val slideDistancePx = with(density) { 28.dp.toPx() }
    val jiggleVelocityPx = with(density) { 75.dp.toPx() }
    val nudgeVelocityPx = with(density) { 45.dp.toPx() }

    val scope = rememberCoroutineScope()
    LaunchedEffect(atLimit) {
        if (atLimit) {
            scope.launch {
                iconPop.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.45f, stiffness = 700f),
                    initialVelocity = 7f,
                )
            }
        }
    }
    val jiggleX = remember { Animatable(0f) }
    val nudgeY = remember { Animatable(0f) }
    val widthPulse = remember { Animatable(0f) }
    var lastJiggleMs by remember { mutableLongStateOf(0L) }

    fun triggerJiggle() {
        val now = SystemClock.uptimeMillis()
        if (now - lastJiggleMs < 40L) return
        lastJiggleMs = now
        scope.launch {
            jiggleX.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.42f, stiffness = 1800f),
                initialVelocity = -currentEdgeSign * jiggleVelocityPx,
            )
        }
        scope.launch {
            widthPulse.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 800f),
                initialVelocity = 3.5f,
            )
        }
    }

    fun triggerNudge(direction: Float) {
        scope.launch {
            nudgeY.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 800f),
                initialVelocity = direction * nudgeVelocityPx,
            )
        }
    }

    var previousLevel by remember { mutableFloatStateOf(level) }
    LaunchedEffect(level) {
        val delta = level - previousLevel
        previousLevel = level
        if (!revealed && !grown && !dragging && ui.isVisible && delta != 0f) {
            triggerJiggle()
            triggerNudge(if (delta > 0f) -1f else 1f)
        }
    }

    Box(
        modifier = Modifier.graphicsLayer {
            val pillWeight = (1f - progress) * (1f - growProgress()).coerceIn(0f, 1f)
            val edgeWeight = 1f - progress
            if (edgeWeight > 0f) {
                val edgeT = edgeProgress.value
                val edgeAlpha = edgeT.coerceIn(0f, 1f)
                translationX = edgeSign * slideDistancePx * (1f - edgeT) * edgeWeight +
                    jiggleX.value * pillWeight
                translationY = nudgeY.value * pillWeight
                scaleX = lerp(1f, 1f + widthPulse.value, pillWeight)
                scaleY = lerp(1f, lerp(0.82f, 1f, edgeAlpha), edgeWeight)
                transformOrigin = TransformOrigin(if (leftEdge) 0f else 1f, 0.5f)
            }
        }
    ) {
        if (showGrown) {
            PillBlurBackground(
                opacity = { (growProgress() * (1f - progress) * edgeProgress.value).coerceIn(0f, 1f) },
                shape = pillShape,
                modifier = Modifier.matchParentSize(),
            )
        }

        val streamIcon = stream?.icon?.takeIf {
            app == null && (stream.isRoutedToBluetooth ||
                stream.streamInfo != AxionStreamInfo.MUSIC && stream.streamInfo != AxionStreamInfo.UNKNOWN)
        }
        val streamPainter = rememberVectorPainter(streamIcon ?: Icons.AutoMirrored.Filled.VolumeUp)
        val speaker = remember { SpeakerGlyph() }
        val icon: DrawScope.(Color, Float) -> Unit = { color, alpha ->
            if (streamIcon != null) {
                with(streamPainter) { draw(size, alpha, ColorFilter.tint(color)) }
            } else {
                with(speaker) { draw(color, alpha, waves, slash, layoutDirection == LayoutDirection.Rtl) }
            }
        }
        val outline = remember { Path() }
        val mask = Modifier.drawWithContent {
            val p = progress
            if (p == 1f) {
                drawContent()
                return@drawWithContent
            }
            val g = growProgress()
            val pill = pillRect(size, g, p, stretch(), leftEdge)
            outline.rewind()
            outline.addRoundRect(pill)
            clipPath(outline) {
                val opacity = (1f - p) * edgeProgress.value.coerceIn(0f, 1f)
                val restingWeight = (1f - g).coerceIn(0f, 1f)
                val fillTop = pill.bottom - pill.height * fill.coerceIn(0f, 1f)
                drawRect(
                    Color.Gray.copy(alpha = 0.55f * restingWeight * opacity),
                    Offset(pill.left, pill.top), Size(pill.width, pill.height)
                )
                drawRect(
                    Color.White.copy(alpha = 0.94f * opacity),
                    Offset(pill.left, fillTop), Size(pill.width, pill.bottom - fillTop)
                )
                drawPath(
                    outline,
                    Color.Gray.copy(alpha = lerp(0.3f, 0.6f, restingWeight) * opacity),
                    style = Stroke(1.dp.toPx())
                )
                drawPillIcon(pill, fillTop, g, opacity, iconPop.value, icon)
                if (p > 0f) this@drawWithContent.drawContent()
            }
        }

        if (!revealed) {
            val view = LocalView.current
            val haptics by viewModel.isHapticEnabled.collectAsStateWithLifecycle()
            val currentVisible by rememberUpdatedState(ui.isVisible)
            LaunchedEffect(viewModel, haptics) {
                viewModel.volumeKeyHapticTrigger.collect {
                    if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (currentVisible) {
                        triggerJiggle()
                        when {
                            currentLevel >= 1f -> triggerNudge(-0.5f)
                            currentLevel <= 0f -> triggerNudge(0.5f)
                        }
                    }
                }
            }
            Box(Modifier.size(GrownWidth, GrownHeight).then(mask))
        } else {
            Box(mask.layout { measurable, constraints ->
                val child = measurable.measure(constraints)
                val p = progress
                val width = lerp(constraints.constrainWidth(GrownWidth.roundToPx()), child.width, p)
                val height = lerp(constraints.constrainHeight(GrownHeight.roundToPx()), child.height, p)
                layout(width, height) {
                    if (p == 1f) {
                        child.placeRelative(0, 0)
                    } else if (p > 0f) {
                        val x = if (startSide) 0 else width - child.width
                        child.placeRelativeWithLayer(x, (height - child.height) / 2) { alpha = p }
                    }
                }
            }) { panel() }
        }

        if (showTapTarget) {
            val label = stringResource(R.string.volume_panel_expand_sliders)
            val percent = remember(level) { NumberFormat.getPercentInstance().format(level.toDouble()) }
            val dragTarget by rememberUpdatedState(
                when {
                    revealed -> null
                    app != null -> PillDragTarget(AppVolumeSteps) {
                        viewModel.setAppVolume(app.packageName, it)
                    }
                    stream != null && stream.maxLevel > stream.minLevel ->
                        PillDragTarget(stream.maxLevel - stream.minLevel) {
                            viewModel.setActiveStream(stream.streamType)
                            viewModel.setVolume(stream.streamType, it)
                        }
                    else -> null
                }
            )
            val hapticsEnabled by viewModel.isHapticEnabled.collectAsStateWithLifecycle()
            val dragInteractions = remember { MutableInteractionSource() }
            val sliderHaptics = rememberViewModel(traceName = "CompactVolumePillHaptics") {
                viewModel.sliderHapticsViewModelFactory.create(
                    dragInteractions,
                    0f..1f,
                    Orientation.Vertical,
                    SliderHapticFeedbackConfig(),
                    SeekableSliderTrackerConfig(),
                )
            }
            val interactionOwner = remember { Any() }
            DisposableEffect(viewModel) {
                onDispose { viewModel.setInteractionActive(interactionOwner, false) }
            }
            Box(
                Modifier.matchParentSize()
                    .semantics {
                        contentDescription = label
                        stateDescription = percent
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                    ) {
                        viewModel.rescheduleTimeout()
                        revealed = true
                    }
                    .pointerInput(viewModel) {
                        val travel = GrownHeight.toPx()
                        var target: PillDragTarget? = null
                        var position = 0f
                        var sentStep = 0
                        fun finishDrag() {
                            val active = target ?: return
                            target = null
                            dragLevel = sentStep.toFloat() / active.steps
                            overscroll = 0f
                            dragging = false
                            sliderHaptics.onValueChangeEnded()
                            viewModel.setInteractionActive(interactionOwner, false)
                            viewModel.rescheduleTimeout()
                        }
                        try {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    target = dragTarget
                                    target?.let {
                                        position = shownLevel()
                                        sentStep = (position * it.steps).roundToInt()
                                        dragLevel = position
                                        dragging = true
                                        if (hapticsEnabled) dragInteractions.tryEmit(DragInteraction.Start())
                                        viewModel.setInteractionActive(interactionOwner, true)
                                    }
                                },
                                onDragEnd = { finishDrag() },
                                onDragCancel = { finishDrag() },
                            ) { change, amount ->
                                val active = target ?: return@detectVerticalDragGestures
                                change.consume()
                                position = (position - amount / travel)
                                    .coerceIn(-MaxOverscroll, 1f + MaxOverscroll)
                                val value = position.coerceIn(0f, 1f)
                                overscroll = rubberBand(position - value)
                                dragLevel = value
                                if (hapticsEnabled) sliderHaptics.onValueChange(value)
                                val step = (value * active.steps).roundToInt()
                                if (step != sentStep) {
                                    sentStep = step
                                    active.apply(step.toFloat() / active.steps)
                                }
                            }
                        } finally {
                            finishDrag()
                        }
                    }
            )
        }
    }
}

@Composable
private fun PillBlurBackground(opacity: () -> Float, shape: Shape, modifier: Modifier) {
    val alpha by remember { derivedStateOf { (opacity() * BlurTintSteps).roundToInt() / BlurTintSteps } }
    Box(
        modifier.axBlurBackground(
            enabled = true,
            fallbackColor = Color.Black.copy(alpha = 0.65f * alpha),
            tintColor = Color.Black.copy(alpha = 0.45f * alpha),
            shape = shape,
        )
    )
}
