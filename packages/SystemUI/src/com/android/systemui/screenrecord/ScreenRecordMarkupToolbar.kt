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

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.android.systemui.screenrecord

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.android.systemui.res.R

enum class MarkupTool {
    NONE,
    PEN,
    ERASER,
}

class ScreenRecordMarkupState {
    var tool by mutableStateOf(MarkupTool.NONE)
    var color by mutableIntStateOf(Swatches.first().color)
    var hasMarks by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var expanded by mutableStateOf(true)
    var showColors by mutableStateOf(false)
}

interface ScreenRecordMarkupActions {
    fun selectTool(tool: MarkupTool)

    fun undo()

    fun clear()

    fun togglePaused()
}

private class Swatch(val color: Int, @param:StringRes val label: Int)

private val Swatches =
    listOf(
        Swatch(0xFFF23B50.toInt(), R.string.screenrecord_markup_color_red),
        Swatch(0xFFFFD600.toInt(), R.string.screenrecord_markup_color_yellow),
        Swatch(0xFF2EBD59.toInt(), R.string.screenrecord_markup_color_green),
        Swatch(0xFF0FB5F4.toInt(), R.string.screenrecord_markup_color_blue),
        Swatch(0xFF8B5CF6.toInt(), R.string.screenrecord_markup_color_purple),
        Swatch(0xFFFFFFFF.toInt(), R.string.screenrecord_markup_color_white),
        Swatch(0xFF000000.toInt(), R.string.screenrecord_markup_color_black),
    )

private val ToolbarWidth = 300.dp
private val ItemSize = 48.dp
private val OuterPadding = 8.dp

@Composable
fun ScreenRecordMarkupToolbar(
    state: ScreenRecordMarkupState,
    actions: ScreenRecordMarkupActions,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val view = LocalView.current
    val title = stringResource(R.string.screenrecord_markup_tools)
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = visible,
        enter =
            fadeIn(motion.defaultEffectsSpec()) +
                scaleIn(motion.defaultSpatialSpec(), initialScale = 0.8f),
        exit = fadeOut(motion.fastEffectsSpec()),
        modifier = modifier.semantics { paneTitle = title },
    ) {
        AnimatedContent(
            targetState = state.expanded,
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) +
                    scaleIn(motion.defaultSpatialSpec(), initialScale = 0.8f))
                    .togetherWith(fadeOut(motion.fastEffectsSpec()))
                    .using(SizeTransform(clip = false) { _, _ -> snap() })
            },
            contentAlignment = Alignment.TopEnd,
            label = "markupToolbar",
        ) { expanded ->
            if (expanded) {
                ExpandedToolbar(state, actions)
            } else {
                Surface(
                    shape = FloatingToolbarDefaults.ContainerShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.padding(OuterPadding),
                ) {
                    ActionItem(
                        icon = R.drawable.ic_screenrecord_markup_pen,
                        label = R.string.screenrecord_markup_expand,
                        onClick = {
                            view.tick()
                            state.expanded = true
                        },
                        modifier = Modifier.padding(8.dp).size(ItemSize),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpandedToolbar(state: ScreenRecordMarkupState, actions: ScreenRecordMarkupActions) {
    val motion = MaterialTheme.motionScheme
    val view = LocalView.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        ToolbarSurface(Modifier.padding(OuterPadding)) {
            ActionItem(
                icon =
                    if (state.paused) R.drawable.ic_screenrecord_resume
                    else R.drawable.ic_screenrecord_pause,
                label =
                    if (state.paused) R.string.screenrecord_resume_label
                    else R.string.screenrecord_pause_label,
                onClick = {
                    view.tick()
                    actions.togglePaused()
                },
                modifier = Modifier.weight(1f),
            )
            ToggleItem(
                icon = R.drawable.ic_screenrecord_markup_pen,
                label = R.string.screenrecord_markup_pen,
                checked = state.tool == MarkupTool.PEN,
                onCheckedChange = {
                    view.tick()
                    actions.selectTool(if (it) MarkupTool.PEN else MarkupTool.NONE)
                },
                modifier = Modifier.weight(1f),
            )
            ToggleItem(
                icon = R.drawable.ic_screenrecord_markup_eraser,
                label = R.string.screenrecord_markup_eraser,
                checked = state.tool == MarkupTool.ERASER,
                onCheckedChange = {
                    view.tick()
                    actions.selectTool(if (it) MarkupTool.ERASER else MarkupTool.NONE)
                },
                modifier = Modifier.weight(1f),
            )
            ToggleItem(
                icon = R.drawable.ic_screenrecord_markup_palette,
                label = R.string.screenrecord_markup_color,
                checked = state.showColors,
                onCheckedChange = {
                    view.tick()
                    state.showColors = it
                },
                modifier = Modifier.weight(1f),
                badge = Color(state.color),
            )
            ActionItem(
                icon = R.drawable.ic_screenrecord_markup_undo,
                label = R.string.screenrecord_markup_undo,
                enabled = state.hasMarks,
                onClick = {
                    view.tick()
                    actions.undo()
                },
                modifier = Modifier.weight(1f),
            )
            ActionItem(
                icon = R.drawable.ic_screenrecord_markup_clear,
                label = R.string.screenrecord_markup_clear,
                enabled = state.hasMarks,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    actions.clear()
                },
                modifier = Modifier.weight(1f),
            )
            ActionItem(
                icon = R.drawable.ic_close,
                label = R.string.screenrecord_markup_collapse,
                onClick = {
                    view.tick()
                    actions.selectTool(MarkupTool.NONE)
                    state.showColors = false
                    state.expanded = false
                },
                modifier = Modifier.weight(1f),
                restingColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
        AnimatedVisibility(
            visible = state.showColors,
            enter =
                fadeIn(motion.defaultEffectsSpec()) +
                    scaleIn(motion.defaultSpatialSpec(), initialScale = 0.94f),
            exit =
                fadeOut(motion.fastEffectsSpec()) +
                    scaleOut(motion.fastSpatialSpec(), targetScale = 0.94f),
        ) {
            ToolbarSurface(
                Modifier.padding(start = OuterPadding, end = OuterPadding, bottom = OuterPadding)
                    .selectableGroup()
            ) {
                Swatches.forEach { swatch ->
                    ColorSwatch(
                        swatch = swatch,
                        chosen = state.color == swatch.color,
                        onClick = {
                            view.tick()
                            state.color = swatch.color
                            state.showColors = false
                            actions.selectTool(MarkupTool.PEN)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolbarSurface(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        shape = FloatingToolbarDefaults.ContainerShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        modifier = modifier.width(ToolbarWidth),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun ToggleItem(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    badge: Color? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    ItemContainer(
        icon = icon,
        label = label,
        selected = checked,
        enabled = true,
        interaction = interaction,
        badge = badge,
        modifier =
            modifier.toggleable(
                value = checked,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    )
}

@Composable
private fun ActionItem(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    restingColor: Color = MaterialTheme.colorScheme.secondary.copy(alpha = 0f),
) {
    val interaction = remember { MutableInteractionSource() }
    ItemContainer(
        icon = icon,
        label = label,
        selected = false,
        enabled = enabled,
        interaction = interaction,
        badge = null,
        restingColor = restingColor,
        modifier =
            modifier.clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
    )
}

@Composable
private fun ItemContainer(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    selected: Boolean,
    enabled: Boolean,
    interaction: MutableInteractionSource,
    badge: Color?,
    modifier: Modifier = Modifier,
    restingColor: Color = MaterialTheme.colorScheme.secondary.copy(alpha = 0f),
) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val pressed by interaction.collectIsPressedAsState()
    val container by
        animateColorAsState(
            if (selected) colors.secondary else restingColor,
            motion.fastEffectsSpec(),
            label = "itemContainer",
        )
    val content by
        animateColorAsState(
            when {
                selected -> colors.onSecondary
                enabled -> colors.onSurfaceVariant
                else -> colors.onSurface.copy(alpha = 0.38f)
            },
            motion.fastEffectsSpec(),
            label = "itemContent",
        )
    val corner by
        animateDpAsState(
            if (pressed) 12.dp else 24.dp,
            motion.fastSpatialSpec(),
            label = "itemCorner",
        )
    val scale by
        animateFloatAsState(
            if (selected) 1f else 0.92f,
            motion.fastSpatialSpec(),
            label = "itemScale",
        )
    Box(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
                .background(container)
                .indication(interaction, ripple())
        )
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(label),
            tint = content,
            modifier = Modifier.size(24.dp),
        )
        if (badge != null) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .size(12.dp)
                    .background(badge, CircleShape)
                    .border(1.5.dp, colors.surface, CircleShape)
            )
        }
    }
}

@Composable
private fun ColorSwatch(
    swatch: Swatch,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(swatch.label)
    val color = Color(swatch.color)
    val corner by
        animateIntAsState(
            if (chosen) 30 else 50,
            MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "swatchCorner",
        )
    val shape = RoundedCornerShape(percent = corner.coerceIn(0, 50))
    Box(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(4.dp)
            .background(color, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (chosen) {
            Icon(
                painter = painterResource(R.drawable.ic_check_expressive),
                contentDescription = null,
                tint = if (color.luminance() > 0.4f) Color.Black else Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun View.tick() = performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
