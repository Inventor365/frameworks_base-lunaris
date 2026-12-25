/*
 * Copyright (C) 2023 The Android Open Source Project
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

package com.android.systemui.bouncer.ui.composable

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.Easings
import com.android.compose.grid.VerticalGrid
import com.android.compose.modifiers.thenIf
import com.android.compose.theme.LocalAndroidColorScheme
import com.android.systemui.bouncer.ui.viewmodel.ActionButtonAppearance
import com.android.systemui.bouncer.ui.viewmodel.PinBouncerViewModel
import com.android.systemui.common.shared.model.ContentDescription
import com.android.systemui.common.shared.model.Icon
import com.android.systemui.common.ui.compose.Icon
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.res.R
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tanh
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Renders the PIN button pad. */
@Composable
fun PinPad(viewModel: PinBouncerViewModel, verticalSpacing: Dp, modifier: Modifier = Modifier) {
    DisposableEffect(Unit) { onDispose { viewModel.onHidden() } }

    val isInputEnabled: Boolean by viewModel.isInputEnabled.collectAsStateWithLifecycle()
    val backspaceButtonAppearance by
        viewModel.backspaceButtonAppearance.collectAsStateWithLifecycle()
    val confirmButtonAppearance by viewModel.confirmButtonAppearance.collectAsStateWithLifecycle()
    val animateFailure: Boolean by viewModel.animateFailure.collectAsStateWithLifecycle()
    val isDigitButtonAnimationEnabled: Boolean by
        viewModel.isDigitButtonAnimationEnabled.collectAsStateWithLifecycle()

    val buttonScaleAnimatables = remember { List(12) { Animatable(1f) } }
    LaunchedEffect(animateFailure) {
        // Show the failure animation if the user entered the wrong input.
        if (animateFailure) {
            showFailureAnimation(buttonScaleAnimatables)
            viewModel.onFailureAnimationShown()
        }
    }

    // set the focus, so adb can send the key events for testing.
    val focusRequester = FocusRequester()
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    VerticalGrid(
        columns = columns,
        verticalSpacing = verticalSpacing,
        horizontalSpacing = calculateHorizontalSpacingBetweenColumns(gridWidth = 300.dp),
        modifier =
            modifier.focusRequester(focusRequester).sysuiResTag("pin_pad_grid").semantics {
                isTraversalGroup = true
            },
    ) {
        repeat(9) { index ->
            DigitButton(
                digit = index + 1,
                isInputEnabled = isInputEnabled,
                onClicked = viewModel::onPinButtonClicked,
                scaling = buttonScaleAnimatables[index]::value,
                isAnimationEnabled = isDigitButtonAnimationEnabled,
                onPointerDown = viewModel::onDigitButtonDown,
                resetTrigger = animateFailure,
            )
        }

        ActionButton(
            icon =
                Icon.Resource(
                    resId =
                        if (backspaceButtonAppearance == ActionButtonAppearance.Shown) {
                            R.drawable.pin_bouncer_delete_outline
                        } else {
                            R.drawable.pin_bouncer_delete_filled
                        },
                    contentDescription =
                        ContentDescription.Resource(R.string.keyboardview_keycode_delete),
                ),
            isInputEnabled = isInputEnabled,
            onClicked = viewModel::onBackspaceButtonClicked,
            onPointerDown = viewModel::onBackspaceButtonPressed,
            onLongPressed = viewModel::onBackspaceButtonLongPressed,
            appearance = backspaceButtonAppearance,
            scaling = buttonScaleAnimatables[9]::value,
            elementId = "delete_button",
            resetTrigger = animateFailure,
        )

        DigitButton(
            digit = 0,
            isInputEnabled = isInputEnabled,
            onClicked = viewModel::onPinButtonClicked,
            scaling = buttonScaleAnimatables[10]::value,
            isAnimationEnabled = isDigitButtonAnimationEnabled,
            onPointerDown = viewModel::onDigitButtonDown,
            resetTrigger = animateFailure,
        )

        ActionButton(
            icon =
                Icon.Resource(
                    resId = R.drawable.pin_bouncer_confirm,
                    contentDescription =
                        ContentDescription.Resource(R.string.keyboardview_keycode_enter),
                ),
            isInputEnabled = isInputEnabled,
            onClicked = viewModel::onAuthenticateButtonClicked,
            appearance = confirmButtonAppearance,
            scaling = buttonScaleAnimatables[11]::value,
            elementId = "key_enter",
            resetTrigger = animateFailure,
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun DigitButton(
    digit: Int,
    isInputEnabled: Boolean,
    onClicked: (Int) -> Unit,
    onPointerDown: (View?) -> Unit,
    scaling: () -> Float,
    isAnimationEnabled: Boolean,
    resetTrigger: Boolean,
) {
    PinPadButton(
        onClicked = { onClicked(digit) },
        isEnabled = isInputEnabled,
        backgroundColor = LocalAndroidColorScheme.current.surfaceEffect1,
        foregroundColor = MaterialTheme.colorScheme.onSurface,
        isAnimationEnabled = isAnimationEnabled,
        onPointerDown = onPointerDown,
        resetTrigger = resetTrigger,
        modifier =
            Modifier.graphicsLayer {
                val scale = if (isAnimationEnabled) scaling() else 1f
                scaleX = scale
                scaleY = scale
            },
    ) { contentColor ->
        // TODO(b/281878426): once "color: () -> Color" (added to BasicText in aosp/2568972) makes
        // it into Text, use that here, to animate more efficiently.
        Text(
            text = digit.toString(),
            style = MaterialTheme.typography.displaySmallEmphasized,
            color = contentColor(),
        )
    }
}

@Composable
private fun ActionButton(
    icon: Icon,
    isInputEnabled: Boolean,
    onClicked: () -> Unit,
    elementId: String,
    onLongPressed: (() -> Unit)? = null,
    onPointerDown: ((View?) -> Unit)? = null,
    appearance: ActionButtonAppearance,
    scaling: () -> Float,
    resetTrigger: Boolean,
) {
    val isHidden = appearance == ActionButtonAppearance.Hidden
    val hiddenAlpha by animateFloatAsState(if (isHidden) 0f else 1f, label = "Action button alpha")

    val foregroundColor = MaterialTheme.colorScheme.onSurface

    val backgroundColor =
        when (appearance) {
            ActionButtonAppearance.Shown -> LocalAndroidColorScheme.current.surfaceEffect0
            else -> Color.Transparent
        }

    PinPadButton(
        onClicked = onClicked,
        onLongPressed = onLongPressed,
        isEnabled = isInputEnabled && !isHidden,
        backgroundColor = backgroundColor,
        foregroundColor = foregroundColor,
        isAnimationEnabled = true,
        elementId = elementId,
        onPointerDown = onPointerDown,
        resetTrigger = resetTrigger,
        modifier =
            Modifier.graphicsLayer {
                alpha = hiddenAlpha
                val scale = scaling()
                scaleX = scale
                scaleY = scale
            },
    ) { contentColor ->
        Icon(icon = icon, tint = contentColor())
    }
}

private class PinGlowDrawer(
    fillColor: Color,
    rimColor: Color,
    private val maxFillAlpha: Float,
    private val maxRimAlpha: Float,
    private val strokePx: Float,
) {
    private val shaderMatrix = Matrix()
    private val pillRect = RectF()
    private val rimRect = RectF()
    private val fillShader =
        RadialGradient(
            0f,
            0f,
            1f,
            intArrayOf(
                fillColor.copy(alpha = 1f).toArgb(),
                fillColor.copy(alpha = 0.43f).toArgb(),
                fillColor.copy(alpha = 0.10f).toArgb(),
            ),
            pinGlowFillStops,
            Shader.TileMode.CLAMP,
        )
    private val rimShader =
        RadialGradient(
            0f,
            0f,
            1f,
            intArrayOf(
                rimColor.copy(alpha = 1f).toArgb(),
                rimColor.copy(alpha = 0.40f).toArgb(),
                rimColor.copy(alpha = 0.18f).toArgb(),
            ),
            pinGlowRimStops,
            Shader.TileMode.CLAMP,
        )
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = fillShader
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        shader = rimShader
    }

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        cornerRadius: Float,
        spotX: Float,
        spotY: Float,
        glowAlpha: Float,
    ) {
        if (width <= 0f || height <= 0f || glowAlpha <= 0.001f) return
        val maxDim = max(width, height)
        val spotRadius = max(maxDim * 0.88f, 1f)
        shaderMatrix.setScale(spotRadius, spotRadius)
        shaderMatrix.postTranslate(spotX, spotY)
        fillShader.setLocalMatrix(shaderMatrix)

        pillRect.set(0f, 0f, width, height)
        fillPaint.alpha = (glowAlpha * maxFillAlpha * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, fillPaint)

        val halfStroke = strokePx * 0.5f
        if (width > strokePx && height > strokePx) {
            val rimRadius = max(maxDim * 0.95f, 1f)
            shaderMatrix.setScale(rimRadius, rimRadius)
            shaderMatrix.postTranslate(spotX, spotY)
            rimShader.setLocalMatrix(shaderMatrix)

            rimRect.set(halfStroke, halfStroke, width - halfStroke, height - halfStroke)
            rimPaint.alpha = (glowAlpha * maxRimAlpha * 255f).roundToInt().coerceIn(0, 255)
            val rimCorner = (cornerRadius - halfStroke).coerceAtLeast(0f)
            canvas.drawRoundRect(rimRect, rimCorner, rimCorner, rimPaint)
        }
    }
}

@Composable
private fun PinPadButton(
    onClicked: () -> Unit,
    isEnabled: Boolean,
    backgroundColor: Color,
    foregroundColor: Color,
    isAnimationEnabled: Boolean,
    modifier: Modifier = Modifier,
    elementId: String? = null,
    onLongPressed: (() -> Unit)? = null,
    onPointerDown: ((View?) -> Unit)? = null,
    resetTrigger: Boolean = false,
    content: @Composable (contentColor: () -> Color) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val view = LocalView.current
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val coroutineScope = rememberCoroutineScope()

    val jellyScaleX = remember { Animatable(1f) }
    val jellyScaleY = remember { Animatable(1f) }
    val jellyTranslationX = remember { Animatable(0f) }
    val jellyTranslationY = remember { Animatable(0f) }
    val jellyRotation = remember { Animatable(0f) }
    val glowAlpha = remember { Animatable(0f) }

    var isHovered by remember { mutableStateOf(false) }
    var spotOffset by remember { mutableStateOf(Offset.Unspecified) }

    val indication = LocalIndication.current.takeUnless { isPressed || isHovered }

    LaunchedEffect(isEnabled, isAnimationEnabled, resetTrigger) {
        if (!isEnabled || !isAnimationEnabled || resetTrigger) {
            isHovered = false
            jellyScaleX.snapTo(1f)
            jellyScaleY.snapTo(1f)
            jellyTranslationX.snapTo(0f)
            jellyTranslationY.snapTo(0f)
            jellyRotation.snapTo(0f)
            glowAlpha.snapTo(0f)
        }
    }

    val pressedContainerColor = MaterialTheme.colorScheme.primary
    val colorAnimationSpec: AnimationSpec<Color> =
        if (isPressed) pinButtonPressColorSpec else pinButtonReleaseColorSpec
    val containerColor: Color by
        animateColorAsState(
            when {
                isAnimationEnabled && isPressed -> pressedContainerColor
                else -> backgroundColor
            },
            label = "Pin button container color",
            animationSpec = colorAnimationSpec,
        )
    val contentColor =
        animateColorAsState(
            when {
                isAnimationEnabled && isPressed -> MaterialTheme.colorScheme.onPrimary
                else -> foregroundColor
            },
            label = "Pin button content color",
            animationSpec = colorAnimationSpec,
        )

    val isDarkBackdrop =
        if (backgroundColor.alpha < 0.62f) {
            foregroundColor.luminance() > 0.45f
        } else {
            backgroundColor.luminance() < 0.5f
        }
    val glowFillColor =
        lerp(Color.White, pressedContainerColor, if (isDarkBackdrop) 0.22f else 0.36f)
    val glowRimColor =
        lerp(Color.White, pressedContainerColor, if (isDarkBackdrop) 0.14f else 0.24f)
    val maxFillAlpha = if (isDarkBackdrop) 0.24f else 0.28f
    val maxRimAlpha = if (isDarkBackdrop) 0.44f else 0.46f
    val rimStrokePx = with(density) { 1.25.dp.toPx() }
    val glowDrawer =
        remember(glowFillColor, glowRimColor, maxFillAlpha, maxRimAlpha, rimStrokePx) {
            PinGlowDrawer(glowFillColor, glowRimColor, maxFillAlpha, maxRimAlpha, rimStrokePx)
        }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .focusRequester(FocusRequester.Default)
                .focusable()
                .sizeIn(maxWidth = pinButtonMaxSize, maxHeight = pinButtonMaxSize)
                .aspectRatio(1f)
                .thenIf(isEnabled && isAnimationEnabled) {
                    Modifier.pointerInput(density, touchSlop, resetTrigger) {
                        val maxDragPullPx = with(density) { 5.5.dp.toPx() }
                        val maxHoverPullPx = with(density) { 3.0.dp.toPx() }
                        val clickPopVelocityPx = with(density) { -16.dp.toPx() }
                        var activeDown = false
                        var activePointerId: PointerId? = null
                        var downPos = Offset.Zero
                        var lastDragProgress = 0f
                        var lastAxisBias = 0f
                        var pointerInside = false
                        var glowTarget = 0f

                        fun isInside(pos: Offset): Boolean =
                            pos.x >= -touchSlop &&
                                pos.y >= -touchSlop &&
                                pos.x < size.width + touchSlop &&
                                pos.y < size.height + touchSlop

                        fun animateGlow(
                            target: Float,
                            spec: AnimationSpec<Float>,
                            minStart: Float = 0f,
                        ) {
                            if (minStart == 0f && glowTarget == target &&
                                (glowAlpha.isRunning || glowAlpha.value == target)
                            ) {
                                return
                            }
                            glowTarget = target
                            coroutineScope.launch {
                                if (minStart > 0f && glowAlpha.value < minStart) {
                                    glowAlpha.snapTo(minStart)
                                }
                                glowAlpha.animateTo(target, spec)
                            }
                        }

                        fun launchRelease(clicked: Boolean) {
                            val restScale = if (isHovered) 1.045f else 1f
                            val restGlow = if (isHovered) 0.72f else 0f
                            val dragProgress = lastDragProgress
                            val axisBias = lastAxisBias
                            lastDragProgress = 0f
                            lastAxisBias = 0f

                            if (clicked) {
                                val dirImpulse = dragProgress * 1.45f
                                coroutineScope.launch {
                                    jellyScaleX.animateTo(
                                        targetValue = restScale,
                                        initialVelocity = 2.35f - axisBias * dirImpulse,
                                        animationSpec = pinClickReleaseScaleXSpec,
                                    )
                                }
                                coroutineScope.launch {
                                    jellyScaleY.animateTo(
                                        targetValue = restScale,
                                        initialVelocity = 1.50f + axisBias * dirImpulse,
                                        animationSpec = pinClickReleaseScaleYSpec,
                                    )
                                }
                                if (jellyTranslationX.value != 0f || jellyTranslationX.isRunning) {
                                    coroutineScope.launch {
                                        jellyTranslationX.animateTo(
                                            0f,
                                            pinClickReleaseTranslationSpec,
                                        )
                                    }
                                }
                                val needsVerticalPop = dragProgress < 0.15f
                                if (needsVerticalPop ||
                                    jellyTranslationY.value != 0f ||
                                    jellyTranslationY.isRunning
                                ) {
                                    coroutineScope.launch {
                                        jellyTranslationY.animateTo(
                                            targetValue = 0f,
                                            initialVelocity =
                                                if (needsVerticalPop) clickPopVelocityPx else 0f,
                                            animationSpec = pinClickReleaseTranslationSpec,
                                        )
                                    }
                                }
                                if (jellyRotation.value != 0f || jellyRotation.isRunning) {
                                    coroutineScope.launch {
                                        jellyRotation.animateTo(0f, pinClickReleaseRotationSpec)
                                    }
                                }
                                animateGlow(restGlow, pinClickGlowOutSpec, minStart = 0.85f)
                            } else {
                                if (jellyScaleX.value != restScale || jellyScaleX.isRunning) {
                                    coroutineScope.launch {
                                        jellyScaleX.animateTo(restScale, pinCancelScaleSpec)
                                    }
                                }
                                if (jellyScaleY.value != restScale || jellyScaleY.isRunning) {
                                    coroutineScope.launch {
                                        jellyScaleY.animateTo(restScale, pinCancelScaleSpec)
                                    }
                                }
                                if (jellyTranslationX.value != 0f || jellyTranslationX.isRunning) {
                                    coroutineScope.launch {
                                        jellyTranslationX.animateTo(0f, pinCancelTranslationSpec)
                                    }
                                }
                                if (jellyTranslationY.value != 0f || jellyTranslationY.isRunning) {
                                    coroutineScope.launch {
                                        jellyTranslationY.animateTo(0f, pinCancelTranslationSpec)
                                    }
                                }
                                if (jellyRotation.value != 0f || jellyRotation.isRunning) {
                                    coroutineScope.launch {
                                        jellyRotation.animateTo(0f, pinCancelRotationSpec)
                                    }
                                }
                                animateGlow(restGlow, pinCancelGlowOutSpec)
                            }
                        }

                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change =
                                    activePointerId?.let { id ->
                                        event.changes.firstOrNull { it.id == id }
                                    } ?: event.changes.firstOrNull() ?: continue
                                val pos = change.position

                                when (event.type) {
                                    PointerEventType.Press -> {
                                        if (!activeDown) {
                                            activeDown = true
                                            activePointerId = change.id
                                            pointerInside = true
                                            downPos = pos
                                            spotOffset = pos
                                            lastDragProgress = 0f
                                            lastAxisBias = 0f

                                            coroutineScope.launch {
                                                jellyScaleX.animateTo(0.90f, pinPressScaleSpec)
                                            }
                                            coroutineScope.launch {
                                                jellyScaleY.animateTo(0.90f, pinPressScaleSpec)
                                            }
                                            if (jellyTranslationX.value != 0f ||
                                                jellyTranslationX.isRunning
                                            ) {
                                                coroutineScope.launch {
                                                    jellyTranslationX.animateTo(
                                                        0f,
                                                        pinPressTranslationSpec,
                                                    )
                                                }
                                            }
                                            if (jellyTranslationY.value != 0f ||
                                                jellyTranslationY.isRunning
                                            ) {
                                                coroutineScope.launch {
                                                    jellyTranslationY.animateTo(
                                                        0f,
                                                        pinPressTranslationSpec,
                                                    )
                                                }
                                            }
                                            if (jellyRotation.value != 0f ||
                                                jellyRotation.isRunning
                                            ) {
                                                coroutineScope.launch {
                                                    jellyRotation.animateTo(0f, pinPressRotationSpec)
                                                }
                                            }
                                            animateGlow(1f, pinPressGlowInSpec)
                                        }
                                    }
                                    PointerEventType.Move -> {
                                        if (activeDown) {
                                            val inside = isInside(pos)
                                            val wasInside = pointerInside
                                            pointerInside = inside
                                            if (inside) {
                                                spotOffset = pos
                                                if (!wasInside) {
                                                    animateGlow(1f, pinPressGlowInSpec)
                                                }
                                                val dx = pos.x - downPos.x
                                                val dy = pos.y - downPos.y
                                                val dist = hypot(dx, dy)
                                                if (dist > 0.5f && maxDragPullPx > 0f) {
                                                    val normDx = dx / dist
                                                    val normDy = dy / dist
                                                    val dampedDist =
                                                        maxDragPullPx *
                                                            tanh(
                                                                    (dist /
                                                                            (maxDragPullPx * 1.55f))
                                                                        .toDouble()
                                                                )
                                                                .toFloat()
                                                    val progress =
                                                        (dampedDist / maxDragPullPx)
                                                            .coerceIn(0f, 1f)
                                                    val axisBias =
                                                        (normDx * normDx) - (normDy * normDy)
                                                    lastDragProgress = progress
                                                    lastAxisBias = axisBias

                                                    val baseScale = 0.90f + progress * 0.03f
                                                    val stretch = progress * 0.055f
                                                    val sx =
                                                        (baseScale + axisBias * stretch)
                                                            .coerceIn(0.84f, 0.99f)
                                                    val sy =
                                                        (baseScale - axisBias * stretch)
                                                            .coerceIn(0.84f, 0.99f)
                                                    val rot =
                                                        (normDx * 2.5f * progress)
                                                            .coerceIn(-2.5f, 2.5f)
                                                    coroutineScope.launch {
                                                        jellyTranslationX.animateTo(
                                                            normDx * dampedDist,
                                                            pinDragTranslationSpec,
                                                        )
                                                    }
                                                    coroutineScope.launch {
                                                        jellyTranslationY.animateTo(
                                                            normDy * dampedDist,
                                                            pinDragTranslationSpec,
                                                        )
                                                    }
                                                    coroutineScope.launch {
                                                        jellyScaleX.animateTo(sx, pinDragScaleSpec)
                                                    }
                                                    coroutineScope.launch {
                                                        jellyScaleY.animateTo(sy, pinDragScaleSpec)
                                                    }
                                                    coroutineScope.launch {
                                                        jellyRotation.animateTo(
                                                            rot,
                                                            pinDragRotationSpec,
                                                        )
                                                    }
                                                } else if (!wasInside) {
                                                    coroutineScope.launch {
                                                        jellyScaleX.animateTo(
                                                            0.90f,
                                                            pinDragScaleSpec,
                                                        )
                                                    }
                                                    coroutineScope.launch {
                                                        jellyScaleY.animateTo(
                                                            0.90f,
                                                            pinDragScaleSpec,
                                                        )
                                                    }
                                                }
                                            } else if (wasInside) {
                                                lastDragProgress = 0f
                                                lastAxisBias = 0f
                                                coroutineScope.launch {
                                                    jellyScaleX.animateTo(1f, pinCancelScaleSpec)
                                                }
                                                coroutineScope.launch {
                                                    jellyScaleY.animateTo(1f, pinCancelScaleSpec)
                                                }
                                                if (jellyTranslationX.value != 0f ||
                                                    jellyTranslationX.isRunning
                                                ) {
                                                    coroutineScope.launch {
                                                        jellyTranslationX.animateTo(
                                                            0f,
                                                            pinCancelTranslationSpec,
                                                        )
                                                    }
                                                }
                                                if (jellyTranslationY.value != 0f ||
                                                    jellyTranslationY.isRunning
                                                ) {
                                                    coroutineScope.launch {
                                                        jellyTranslationY.animateTo(
                                                            0f,
                                                            pinCancelTranslationSpec,
                                                        )
                                                    }
                                                }
                                                if (jellyRotation.value != 0f ||
                                                    jellyRotation.isRunning
                                                ) {
                                                    coroutineScope.launch {
                                                        jellyRotation.animateTo(
                                                            0f,
                                                            pinCancelRotationSpec,
                                                        )
                                                    }
                                                }
                                                animateGlow(0f, pinCancelGlowOutSpec)
                                            }
                                        } else if (isHovered) {
                                            spotOffset = pos
                                            val halfW = (size.width * 0.5f).coerceAtLeast(1f)
                                            val halfH = (size.height * 0.5f).coerceAtLeast(1f)
                                            val nx = ((pos.x - halfW) / halfW).coerceIn(-1f, 1f)
                                            val ny = ((pos.y - halfH) / halfH).coerceIn(-1f, 1f)
                                            coroutineScope.launch {
                                                jellyTranslationX.animateTo(
                                                    nx * maxHoverPullPx,
                                                    pinHoverTranslationSpec,
                                                )
                                            }
                                            coroutineScope.launch {
                                                jellyTranslationY.animateTo(
                                                    ny * maxHoverPullPx,
                                                    pinHoverTranslationSpec,
                                                )
                                            }
                                            coroutineScope.launch {
                                                jellyRotation.animateTo(
                                                    nx * 1.8f,
                                                    pinHoverRotationSpec,
                                                )
                                            }
                                        }
                                    }
                                    PointerEventType.Release -> {
                                        if (activeDown && (!change.pressed || event.changes.none { it.pressed })) {
                                            activeDown = false
                                            activePointerId = null
                                            val clicked = !change.isConsumed && isInside(pos)
                                            pointerInside = false
                                            launchRelease(clicked)
                                        }
                                    }
                                    PointerEventType.Enter -> {
                                        isHovered = true
                                        spotOffset = pos
                                        if (!activeDown) {
                                            val halfW = (size.width * 0.5f).coerceAtLeast(1f)
                                            val halfH = (size.height * 0.5f).coerceAtLeast(1f)
                                            val nx = ((pos.x - halfW) / halfW).coerceIn(-1f, 1f)
                                            val ny = ((pos.y - halfH) / halfH).coerceIn(-1f, 1f)
                                            coroutineScope.launch {
                                                jellyScaleX.animateTo(1.045f, pinHoverScaleSpec)
                                            }
                                            coroutineScope.launch {
                                                jellyScaleY.animateTo(1.045f, pinHoverScaleSpec)
                                            }
                                            coroutineScope.launch {
                                                jellyTranslationX.animateTo(
                                                    nx * maxHoverPullPx,
                                                    pinHoverTranslationSpec,
                                                )
                                            }
                                            coroutineScope.launch {
                                                jellyTranslationY.animateTo(
                                                    ny * maxHoverPullPx,
                                                    pinHoverTranslationSpec,
                                                )
                                            }
                                            coroutineScope.launch {
                                                jellyRotation.animateTo(
                                                    nx * 1.8f,
                                                    pinHoverRotationSpec,
                                                )
                                            }
                                            animateGlow(0.72f, pinHoverGlowInSpec)
                                        }
                                    }
                                    PointerEventType.Exit -> {
                                        isHovered = false
                                        if (!activeDown) {
                                            coroutineScope.launch {
                                                jellyScaleX.animateTo(1f, pinHoverExitSpec)
                                            }
                                            coroutineScope.launch {
                                                jellyScaleY.animateTo(1f, pinHoverExitSpec)
                                            }
                                            if (jellyTranslationX.value != 0f ||
                                                jellyTranslationX.isRunning
                                            ) {
                                                coroutineScope.launch {
                                                    jellyTranslationX.animateTo(0f, pinHoverExitSpec)
                                                }
                                            }
                                            if (jellyTranslationY.value != 0f ||
                                                jellyTranslationY.isRunning
                                            ) {
                                                coroutineScope.launch {
                                                    jellyTranslationY.animateTo(0f, pinHoverExitSpec)
                                                }
                                            }
                                            if (jellyRotation.value != 0f ||
                                                jellyRotation.isRunning
                                            ) {
                                                coroutineScope.launch {
                                                    jellyRotation.animateTo(0f, pinHoverExitSpec)
                                                }
                                            }
                                            animateGlow(0f, pinHoverGlowOutSpec)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    scaleX = jellyScaleX.value
                    scaleY = jellyScaleY.value
                    translationX = jellyTranslationX.value
                    translationY = jellyTranslationY.value
                    rotationZ = jellyRotation.value
                }
                .drawBehind {
                    val cornerRadiusPx = size.minDimension * 0.5f
                    drawRoundRect(
                        color = containerColor,
                        cornerRadius = CornerRadius(cornerRadiusPx),
                    )
                    val currentGlow = glowAlpha.value
                    if (isAnimationEnabled && currentGlow > 0.001f) {
                        val spotX =
                            if (spotOffset != Offset.Unspecified) {
                                spotOffset.x.coerceIn(0f, size.width)
                            } else {
                                size.width * 0.5f
                            }
                        val spotY =
                            if (spotOffset != Offset.Unspecified) {
                                spotOffset.y.coerceIn(0f, size.height)
                            } else {
                                size.height * 0.5f
                            }
                        drawIntoCanvas { canvas ->
                            glowDrawer.draw(
                                canvas = canvas.nativeCanvas,
                                width = size.width,
                                height = size.height,
                                cornerRadius = cornerRadiusPx,
                                spotX = spotX,
                                spotY = spotY,
                                glowAlpha = currentGlow,
                            )
                        }
                    }
                }
                .clip(CircleShape)
                .thenIf(isEnabled) {
                    Modifier.combinedClickable(
                            interactionSource = interactionSource,
                            indication = indication,
                            onClick = onClicked,
                            onLongClick = onLongPressed,
                        )
                        .pointerInteropFilter { motionEvent ->
                            if (motionEvent.action == MotionEvent.ACTION_DOWN) {
                                onPointerDown?.let { it(view) }
                            }
                            false
                        }
                }
                .thenIf(elementId != null) { Modifier.sysuiResTag(elementId!!) },
    ) {
        content(contentColor::value)
    }
}

private suspend fun showFailureAnimation(
    buttonScaleAnimatables: List<Animatable<Float, AnimationVector1D>>
) {
    coroutineScope {
        buttonScaleAnimatables.forEachIndexed { index, animatable ->
            launch {
                animatable.animateTo(
                    targetValue = pinButtonErrorShrinkFactor,
                    animationSpec =
                        tween(
                            durationMillis = pinButtonErrorShrinkMs,
                            delayMillis = index * pinButtonErrorStaggerDelayMs,
                            easing = Easings.Linear,
                        ),
                )

                animatable.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        tween(durationMillis = pinButtonErrorRevertMs, easing = Easings.Legacy),
                )
            }
        }
    }
}

/** Returns the amount of horizontal spacing between columns, in dips. */
private fun calculateHorizontalSpacingBetweenColumns(gridWidth: Dp): Dp {
    return (gridWidth - (pinButtonMaxSize * columns)) / (columns - 1)
}

/** Number of columns in the PIN pad grid. */
private const val columns = 3
/** Maximum size (width and height) of each PIN pad button. */
private val pinButtonMaxSize = 96.dp
/** Scale factor to apply to buttons when animating the "error" animation on them. */
private val pinButtonErrorShrinkFactor = 67.dp / pinButtonMaxSize
/** Animation duration of the "shrink" phase of the error animation, on each PIN pad button. */
private const val pinButtonErrorShrinkMs = 50
/** Amount of time to wait between application of the "error" animation to each row of buttons. */
private const val pinButtonErrorStaggerDelayMs = 33
/** Animation duration of the "revert" phase of the error animation, on each PIN pad button. */
private const val pinButtonErrorRevertMs = 617

private val pinGlowFillStops = floatArrayOf(0f, 0.58f, 1f)
private val pinGlowRimStops = floatArrayOf(0f, 0.62f, 1f)

private val pinButtonPressedDuration = 45.milliseconds
private val pinButtonPressedEasing = Easings.Standard
private val pinButtonHoldTime = 24.milliseconds
private val pinButtonReleasedDuration = 260.milliseconds
private val pinButtonReleasedEasing = Easings.Standard

private val pinButtonPressColorSpec: AnimationSpec<Color> =
    tween(
        durationMillis = pinButtonPressedDuration.toInt(DurationUnit.MILLISECONDS),
        easing = pinButtonPressedEasing,
    )
private val pinButtonReleaseColorSpec: AnimationSpec<Color> =
    tween(
        durationMillis = pinButtonReleasedDuration.toInt(DurationUnit.MILLISECONDS),
        delayMillis = pinButtonHoldTime.toInt(DurationUnit.MILLISECONDS),
        easing = pinButtonReleasedEasing,
    )

private val pinPressScaleSpec = spring<Float>(0.68f, 780f)
private val pinPressTranslationSpec = spring<Float>(0.72f, 620f)
private val pinPressRotationSpec = spring<Float>(0.72f, 520f)
private val pinDragTranslationSpec = spring<Float>(0.72f, 760f)
private val pinDragScaleSpec = spring<Float>(0.60f, 560f)
private val pinDragRotationSpec = spring<Float>(0.62f, 440f)
private val pinClickReleaseScaleXSpec = spring<Float>(0.40f, 440f)
private val pinClickReleaseScaleYSpec = spring<Float>(0.39f, 380f)
private val pinClickReleaseTranslationSpec = spring<Float>(0.44f, 400f)
private val pinClickReleaseRotationSpec = spring<Float>(0.44f, 360f)
private val pinCancelScaleSpec = spring<Float>(0.58f, 440f)
private val pinCancelTranslationSpec = spring<Float>(0.60f, 440f)
private val pinCancelRotationSpec = spring<Float>(0.60f, 400f)
private val pinHoverScaleSpec = spring<Float>(0.58f, 460f)
private val pinHoverTranslationSpec = spring<Float>(0.62f, 460f)
private val pinHoverRotationSpec = spring<Float>(0.60f, 400f)
private val pinHoverExitSpec = spring<Float>(0.54f, 400f)

private val pinPressGlowInSpec = tween<Float>(50, easing = Easings.Standard)
private val pinClickGlowOutSpec = tween<Float>(260, delayMillis = 24, easing = Easings.Standard)
private val pinCancelGlowOutSpec = tween<Float>(180, easing = Easings.Standard)
private val pinHoverGlowInSpec = tween<Float>(120, easing = Easings.Standard)
private val pinHoverGlowOutSpec = tween<Float>(190, easing = Easings.Standard)
