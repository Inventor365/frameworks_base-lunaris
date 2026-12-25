/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.featurepods.popups.ui.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as StatusBarIcon
import com.android.systemui.islandevents.model.LiveActivityInfo
import com.android.systemui.islandevents.shared.LiveActivityType
import com.android.systemui.islandevents.shared.LiveStage
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.popups.shared.model.PopupActionModel
import com.android.systemui.statusbar.featurepods.popups.shared.model.PopupActionRole
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupContentModel
import com.android.systemui.statusbar.featurepods.popups.ui.model.isMoving
import com.android.systemui.statusbar.featurepods.popups.ui.model.labelRes
import com.android.systemui.statusbar.featurepods.popups.ui.model.trackFraction
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private val DeliveryStageOrder =
    listOf(LiveStage.Confirmed, LiveStage.Preparing, LiveStage.OnTheWay, LiveStage.Delivered)
private const val LargeFontScale = 1.15f
private val EtaPattern = Regex("""^(\d+(?:\s?[-–]\s?\d+)?)\s?(\p{L}+)\.?$""")

@Composable
internal fun LiveActivityPopup(
    model: PopupContentModel.SystemEvent,
    live: LiveActivityInfo,
    compact: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val animated = !LocalLunarisBarState.current.settings.isReducedMotion
    val openAction = model.actions.firstOrNull { it.role == PopupActionRole.OpenApp }
    val actions = model.actions.filter { it.role != PopupActionRole.OpenApp }
    Column(
        modifier =
            modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(enabled = openAction != null) {
                    onDismiss()
                    openAction?.onClick?.invoke()
                }
                .padding(
                    horizontal = if (compact) 14.dp else 18.dp,
                    vertical = if (compact) 12.dp else 16.dp,
                ),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        when (live.type) {
            LiveActivityType.Navigation ->
                NavigationCard(live, actions, compact, animated, onDismiss)
            LiveActivityType.Delivery ->
                DeliveryCard(model, live, actions, compact, animated, onDismiss)
            LiveActivityType.Ride -> RideCard(model, live, actions, compact, animated, onDismiss)
        }
    }
}

@Composable
private fun ColumnScope.NavigationCard(
    live: LiveActivityInfo,
    actions: List<PopupActionModel>,
    compact: Boolean,
    animated: Boolean,
    onDismiss: () -> Unit,
) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val content = live.content
    val eta = rememberLiveEta(live)
    val endAction = actions.firstOrNull { it.isDestructive } ?: actions.lastOrNull()
    val otherAction = actions.firstOrNull { it !== endAction }
    val endLabel =
        endAction?.label?.ifBlank { null } ?: stringResource(R.string.lunaris_bar_end_route)
    fun end() {
        onDismiss()
        endAction?.onClick?.invoke()
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 14.dp),
    ) {
        ManeuverTile(live, if (compact) 46.dp else 58.dp, animated)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            content.distance?.let {
                LiveText(
                    text = it,
                    style =
                        (if (compact) MaterialTheme.typography.titleLarge
                            else MaterialTheme.typography.headlineSmall)
                            .numeric,
                    fontWeight = FontWeight.Bold,
                    color = primary,
                    animated = animated,
                )
            }
            LiveText(
                text = content.headline,
                style =
                    if (content.distance != null) MaterialTheme.typography.bodyLarge
                    else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = primary,
                animated = animated,
                maxLines = if (compact) 1 else 2,
            )
            if (content.detail.isNotBlank()) {
                LiveText(
                    text = content.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    animated = animated,
                )
            }
        }
        if (compact && endAction != null) {
            IosCircleButton(
                icon = Icons.Filled.Close,
                contentDescription = endLabel,
                containerColor = IosColors.RedSoftBg,
                contentColor = IosColors.RedText,
                size = 42.dp,
                iconSize = 20.dp,
                onClick = ::end,
            )
        }
    }

    if (live.progress != null || live.indeterminate) {
        LiveTrack(
            live = live,
            fraction = live.progress,
            moving = true,
            animated = animated,
            markerSize = if (compact) 22.dp else 26.dp,
        ) {
            TrackMarker(
                live = live,
                icon = Icons.Filled.Navigation,
                size = if (compact) 22.dp else 26.dp,
                rotation = 90f,
            )
        }
    }

    val metrics =
        listOfNotNull(
            (eta ?: content.duration)
                ?.takeIf { it != content.arrival }
                ?.let { stringResource(R.string.lunaris_bar_live_time) to it },
            content.remaining?.let { stringResource(R.string.lunaris_bar_live_distance) to it },
            content.arrival?.let { stringResource(R.string.lunaris_bar_live_arrival) to it },
        )
    if (compact) {
        if (metrics.isNotEmpty()) {
            LiveText(
                text = metrics.joinToString(" · ") { it.second },
                style = MaterialTheme.typography.labelMedium.numeric,
                color = secondary,
                animated = animated,
            )
        }
        return
    }
    if (metrics.isNotEmpty()) MetricRow(metrics, animated)
    if (endAction != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            otherAction?.let { LiveActionButton(it, live, false, onDismiss, Modifier.weight(1f)) }
            IosPillButton(
                label = endLabel,
                containerColor = IosColors.RedSoftBg,
                contentColor = IosColors.RedText,
                height = 46.dp,
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.weight(1f),
                onClick = ::end,
            )
        }
    }
}

@Composable
private fun ManeuverTile(live: LiveActivityInfo, size: Dp, animated: Boolean) {
    Box(
        modifier =
            Modifier.size(size)
                .clip(RoundedCornerShape(size * 0.32f))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            lerp(IosColors.Blue, Color.White, 0.14f),
                            lerp(IosColors.Blue, Color.Black, 0.14f),
                        )
                    )
                ),
        contentAlignment = Alignment.Center,
    ) {
        LiveSwap(
            value = live,
            animated = animated,
            contentAlignment = Alignment.Center,
            contentKey = { it.content.maneuver to it.content.headline },
        ) {
            LiveManeuverGlyph(it, Color.White, size * 0.62f, animated)
        }
    }
}

@Composable
private fun MetricRow(metrics: List<Pair<String, String>>, animated: Boolean) {
    val neutral = iosNeutralContainer()
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(neutral.copy(alpha = neutral.alpha * 0.6f))
                .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        metrics.forEach { (label, value) ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                LiveText(
                    text = value,
                    style = MaterialTheme.typography.titleSmall.numeric,
                    fontWeight = FontWeight.SemiBold,
                    color = primary,
                    animated = animated,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.DeliveryCard(
    model: PopupContentModel.SystemEvent,
    live: LiveActivityInfo,
    actions: List<PopupActionModel>,
    compact: Boolean,
    animated: Boolean,
    onDismiss: () -> Unit,
) {
    JourneyHeader(model, live, compact, animated)
    val stage = live.content.stage
    if (live.segments.isEmpty() && stage != null) {
        DeliveryStages(live, stage, compact, animated)
    } else if (live.trackFraction != null || live.indeterminate) {
        LiveTrack(
            live = live,
            fraction = live.trackFraction,
            moving = stage?.isMoving ?: true,
            animated = animated,
            markerSize = if (compact) 26.dp else 30.dp,
        ) {
            TrackMarker(live, live.stageGlyph(stage), if (compact) 26.dp else 30.dp)
        }
    }
    live.content.pin?.let { JourneyCodes(plate = null, pin = it) }
    LiveActions(live, actions, compact, onDismiss)
}

@Composable
private fun ColumnScope.RideCard(
    model: PopupContentModel.SystemEvent,
    live: LiveActivityInfo,
    actions: List<PopupActionModel>,
    compact: Boolean,
    animated: Boolean,
    onDismiss: () -> Unit,
) {
    JourneyHeader(model, live, compact, animated)
    val stage = live.content.stage
    val searching = stage == LiveStage.Finding && live.progress == null
    if (live.trackFraction != null || live.indeterminate) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val secondary = iosSecondaryText()
            Icon(Icons.Filled.Person, null, Modifier.size(18.dp), tint = secondary)
            LiveTrack(
                live = live,
                fraction = live.trackFraction.takeUnless { searching },
                moving = stage?.isMoving ?: true,
                animated = animated,
                markerSize = if (compact) 26.dp else 32.dp,
                modifier = Modifier.weight(1f),
            ) {
                TrackMarker(live, Icons.Filled.DirectionsCar, if (compact) 26.dp else 32.dp)
            }
            Icon(
                Icons.Filled.Place,
                null,
                Modifier.size(20.dp),
                tint =
                    if (stage == LiveStage.InTrip) live.type.accent else secondary,
            )
        }
    }
    if (live.content.plate != null || live.content.pin != null) {
        JourneyCodes(live.content.plate, live.content.pin)
    }
    LiveActions(live, actions, compact, onDismiss)
}

@Composable
private fun JourneyHeader(
    model: PopupContentModel.SystemEvent,
    live: LiveActivityInfo,
    compact: Boolean,
    animated: Boolean,
) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val eta = rememberLiveEta(live)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        JourneyAvatar(model, live, if (compact) 42.dp else 50.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (!compact && !model.appName.isNullOrBlank() && model.appName != model.title) {
                Text(
                    text = model.appName,
                    style = MaterialTheme.typography.labelSmall,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LiveText(
                text = model.title,
                style =
                    if (compact) MaterialTheme.typography.titleSmall
                    else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = primary,
                animated = animated,
                maxLines = if (compact) 1 else 2,
            )
            if (model.text.isNotBlank()) {
                LiveText(
                    text = model.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    animated = animated,
                    maxLines = if (compact) 1 else 2,
                )
            }
        }
        if (eta != null) EtaBadge(eta, live.type, compact, animated)
    }
}

@Composable
private fun JourneyAvatar(model: PopupContentModel.SystemEvent, live: LiveActivityInfo, size: Dp) {
    val image = live.image?.takeUnless { live.isImageGlyph }
    val appIcon = model.appIcon ?: model.icon
    Box(Modifier.size(size)) {
        if (image != null) {
            LiveImage(
                image,
                Modifier.fillMaxSize().clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
            if (model.appIcon != null) {
                Box(
                    modifier =
                        Modifier.align(Alignment.BottomEnd)
                            .size(size * 0.42f)
                            .clip(CircleShape)
                            .background(LocalLunarisBarColors.current.surface)
                            .padding(2.dp)
                ) {
                    StatusBarIcon(
                        icon = model.appIcon,
                        tint = Color.Unspecified,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                }
            }
        } else if (appIcon != null) {
            StatusBarIcon(
                icon = appIcon,
                tint = if (appIcon is IconModel.Loaded) Color.Unspecified else live.type.accent,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Box(
                modifier =
                    Modifier.fillMaxSize()
                        .clip(CircleShape)
                        .background(live.type.accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    live.stageGlyph(live.content.stage),
                    null,
                    Modifier.size(size * 0.5f),
                    tint = live.type.accent,
                )
            }
        }
    }
}

@Composable
private fun EtaBadge(eta: String, type: LiveActivityType, compact: Boolean, animated: Boolean) {
    val accent = type.accentText
    val match = EtaPattern.find(eta)
    val value = match?.groupValues?.get(1) ?: eta
    val unit = match?.groupValues?.get(2)
    Column(
        modifier =
            Modifier.widthIn(max = 112.dp)
                .clip(RoundedCornerShape(if (compact) 14.dp else 18.dp))
                .background(type.accent.copy(alpha = 0.16f))
                .padding(
                    horizontal = if (compact) 10.dp else 12.dp,
                    vertical = if (compact) 5.dp else 7.dp,
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LiveText(
            text = value,
            style =
                (when {
                        unit == null -> MaterialTheme.typography.titleSmall
                        compact || value.length > 3 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleLarge
                    })
                    .numeric,
            fontWeight = FontWeight.Bold,
            color = accent,
            animated = animated,
        )
        if (unit != null) {
            Text(
                text = unit,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneyCodes(plate: String?, pin: String?) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        plate?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.titleSmall.numeric,
                fontWeight = FontWeight.Bold,
                color = primary,
                maxLines = 1,
                modifier =
                    Modifier.border(1.5.dp, primary.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        pin?.let {
            Row(
                modifier =
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .background(iosNeutralContainer())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.lunaris_bar_live_pin),
                    style = MaterialTheme.typography.labelMedium,
                    color = secondary,
                    maxLines = 1,
                )
                Text(
                    text = it,
                    style = MaterialTheme.typography.titleSmall.numeric,
                    fontWeight = FontWeight.Bold,
                    color = primary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DeliveryStages(
    live: LiveActivityInfo,
    stage: LiveStage,
    compact: Boolean,
    animated: Boolean,
) {
    val accent = live.type.accent
    val neutral = iosNeutralContainer()
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val current = DeliveryStageOrder.indexOf(stage).coerceAtLeast(0)
    val nodeSize = if (compact) 26.dp else 34.dp
    val fill = rememberLiveFraction(current.toFloat() / DeliveryStageOrder.lastIndex, animated)
    val moving = animated && stage != LiveStage.Delivered
    val dashes = rememberLivePhase(moving, 900)
    val pulse = rememberLivePhase(moving, 1100, reverse = true)
    val label = stringResource(stage.labelRes)
    val largeText = isLargeText()
    Column(
        modifier =
            Modifier.fillMaxWidth().clearAndSetSemantics {
                contentDescription = label
                progressBarRangeInfo =
                    ProgressBarRangeInfo(
                        current = current.toFloat(),
                        range = 0f..DeliveryStageOrder.lastIndex.toFloat(),
                        steps = DeliveryStageOrder.size - 2,
                    )
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(nodeSize)) {
            Canvas(Modifier.fillMaxSize()) {
                mirroredInRtl {
                    val step = size.width / DeliveryStageOrder.size
                    val start = step / 2f
                    val end = size.width - step / 2f
                    val width = 4.dp.toPx()
                    val filled = start + (end - start) * fill.value.coerceIn(0f, 1f)
                    line(neutral, start, end, width)
                    if (filled > start) line(accent, start, filled, width)
                    if (moving && current < DeliveryStageOrder.lastIndex) {
                        dashes(accent.copy(alpha = 0.75f), filled, filled + step, width, dashes())
                    }
                }
            }
            Row(Modifier.fillMaxSize()) {
                DeliveryStageOrder.forEachIndexed { index, item ->
                    Box(
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        StageNode(
                            icon = live.stageGlyph(item),
                            state = index.compareTo(current),
                            size = nodeSize,
                            accent = accent,
                            animated = animated,
                            pulse = if (index == current) pulse else ({ 0f }),
                        )
                    }
                }
            }
        }
        if (!compact) {
            Row(Modifier.fillMaxWidth()) {
                DeliveryStageOrder.forEachIndexed { index, item ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (index == current || !largeText) {
                            Text(
                                text = stringResource(item.labelRes),
                                modifier = Modifier.wrapContentWidth(unbounded = largeText),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (index == current) FontWeight.SemiBold else null,
                                color = if (index == current) primary else secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StageNode(
    icon: ImageVector,
    state: Int,
    size: Dp,
    accent: Color,
    animated: Boolean,
    pulse: () -> Float,
) {
    val neutral = iosNeutralContainer()
    val surface = LocalLunarisBarColors.current.surface.copy(alpha = 1f)
    val secondary = iosSecondaryText()
    val spec = if (animated) tween<Color>(280) else tween(0)
    val container by
        animateColorAsState(if (state <= 0) accent else neutral, spec, label = "stage_container")
    val tint by
        animateColorAsState(if (state <= 0) Color.White else secondary, spec, label = "stage_tint")
    val scale by
        animateFloatAsState(
            if (state == 0) 1f else 0.76f,
            if (animated) spring(dampingRatio = 0.55f, stiffness = 380f) else tween(0),
            label = "stage_scale",
        )
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (state == 0) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val value = pulse()
                        scaleX = 1f + 0.26f * value
                        scaleY = scaleX
                        alpha = 0.34f * (1f - value)
                    }
                    .background(accent, CircleShape)
            )
        }
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(surface, CircleShape)
                    .background(container, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(size * 0.58f), tint = tint)
        }
    }
}

@Composable
private fun LiveTrack(
    live: LiveActivityInfo,
    fraction: Float?,
    moving: Boolean,
    animated: Boolean,
    markerSize: Dp,
    modifier: Modifier = Modifier,
    marker: @Composable BoxScope.() -> Unit,
) {
    val accent = live.type.accent
    val neutral = iosNeutralContainer()
    val searching = fraction == null
    val target = rememberLiveFraction(fraction ?: 0f, animated && !searching)
    val dashPhase = rememberLivePhase(animated && moving, 900)
    val sweep = rememberLivePhase(animated && searching, 1500, reverse = true)
    fun position(): Float =
        if (searching) (if (animated) sweep() else 0.5f) else target.value.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(markerSize)
            .clearAndSetSemantics {
                progressBarRangeInfo =
                    if (fraction == null) ProgressBarRangeInfo.Indeterminate
                    else ProgressBarRangeInfo(fraction, 0f..1f)
            }
    ) {
        Canvas(Modifier.matchParentSize()) {
            mirroredInRtl {
                val width = 6.dp.toPx()
                val inset = markerSize.toPx() / 2f
                val start = inset
                val end = size.width - inset
                val span = (end - start).coerceAtLeast(1f)
                val current = start + span * position()
                if (live.segments.isEmpty()) {
                    line(neutral, start, end, width)
                    if (!searching) line(accent, start, current, width)
                } else {
                    val gap = 3.dp.toPx()
                    var from = 0f
                    live.segments.forEachIndexed { index, segment ->
                        val color = if (segment.color == 0) accent else Color(segment.color)
                        val to = from + segment.weight
                        val left = start + span * from + if (index == 0) 0f else gap
                        val right =
                            start + span * to -
                                if (index == live.segments.lastIndex) 0f else gap
                        if (right > left) {
                            line(color.copy(alpha = color.alpha * 0.32f), left, right, width)
                            if (current > left) line(color, left, minOf(right, current), width)
                        }
                        from = to
                    }
                }
                if (moving && animated && !searching) {
                    dashes(
                        accent.copy(alpha = 0.7f),
                        current,
                        end,
                        2.dp.toPx(),
                        dashPhase(),
                    )
                }
                live.points.forEach { point ->
                    val center = Offset(start + span * point.position, size.height / 2f)
                    drawCircle(Color.White, width * 0.85f, center)
                    drawCircle(
                        if (point.color == 0) accent else Color(point.color),
                        width * 0.5f,
                        center,
                    )
                }
            }
        }
        Box(
            Modifier.layout { measurable, constraints ->
                    val placeable =
                        measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val width =
                        if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
                    layout(width, placeable.height) {
                        placeable.placeRelative(
                            ((width - placeable.width) * position()).roundToInt(),
                            0,
                        )
                    }
                }
                .graphicsLayer {
                    if (animated && moving && !searching) {
                        translationY = -1.2.dp.toPx() * sin(dashPhase() * 2f * PI.toFloat())
                    }
                },
            content = marker,
        )
    }
}

@Composable
private fun TrackMarker(
    live: LiveActivityInfo,
    icon: ImageVector,
    size: Dp,
    rotation: Float = 0f,
) {
    val tracker = live.trackerIcon
    val mirror = LocalLayoutDirection.current == LayoutDirection.Rtl
    if (tracker != null) {
        LiveImage(tracker, Modifier.size(size))
        return
    }
    Box(
        modifier =
            Modifier.size(size)
                .background(LocalLunarisBarColors.current.surface.copy(alpha = 1f), CircleShape)
                .padding(2.dp)
                .background(live.type.accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            null,
            Modifier.size(size * 0.58f).graphicsLayer {
                scaleX = if (mirror) -1f else 1f
                rotationZ = if (mirror) -rotation else rotation
            },
            tint = Color.White,
        )
    }
}

@Composable
private fun LiveActions(
    live: LiveActivityInfo,
    actions: List<PopupActionModel>,
    compact: Boolean,
    onDismiss: () -> Unit,
) {
    val visible = actions.take(if (compact) 2 else 3)
    if (visible.isEmpty()) return
    val primaryAction = visible.firstOrNull { !it.isDestructive }
    val showIcons = visible.size < 3 && !isLargeText()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visible.forEach { action ->
            LiveActionButton(
                action = action,
                live = live,
                emphasized = action === primaryAction,
                onDismiss = onDismiss,
                modifier = Modifier.weight(1f),
                compact = compact,
                showIcon = showIcons,
            )
        }
    }
}

@Composable
private fun LiveActionButton(
    action: PopupActionModel,
    live: LiveActivityInfo,
    emphasized: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showIcon: Boolean = true,
) {
    val accent = live.type.accent
    IosPillButton(
        label = action.label,
        icon = if (showIcon) action.glyph else null,
        containerColor =
            when {
                action.isDestructive -> IosColors.RedSoftBg
                emphasized -> accent.copy(alpha = 0.2f)
                else -> iosNeutralContainer()
            },
        contentColor =
            when {
                action.isDestructive -> IosColors.RedText
                emphasized -> live.type.accentText
                else -> iosPrimaryText()
            },
        height = if (compact) 38.dp else 46.dp,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = modifier,
        onClick = {
            onDismiss()
            action.onClick()
        },
    )
}

@Composable
private fun isLargeText(): Boolean = LocalDensity.current.fontScale > LargeFontScale

private fun PopupActionModel.mentions(vararg words: String): Boolean {
    val parts = label.lowercase().split(' ')
    return words.any { it in parts }
}

private val PopupActionModel.isDestructive: Boolean
    get() = mentions("cancel", "end", "exit", "stop", "quit")

private val PopupActionModel.glyph: ImageVector?
    get() =
        when {
            isDestructive -> Icons.Filled.Close
            mentions("call", "phone") -> Icons.Filled.Call
            mentions("message", "chat", "text", "sms") -> Icons.Filled.Sms
            mentions("share") -> Icons.Filled.Share
            mentions("track", "map", "directions") -> Icons.Filled.Place
            else -> null
        }

private fun DrawScope.mirroredInRtl(block: DrawScope.() -> Unit) {
    if (layoutDirection == LayoutDirection.Rtl) scale(-1f, 1f, block = block) else block()
}

private fun DrawScope.line(color: Color, start: Float, end: Float, width: Float) {
    if (end <= start) return
    val y = size.height / 2f
    drawLine(color, Offset(start, y), Offset(end, y), width, StrokeCap.Round)
}

private fun DrawScope.dashes(
    color: Color,
    start: Float,
    end: Float,
    width: Float,
    phase: Float,
) {
    val dash = 6.dp.toPx()
    val period = dash * 2f
    var x = start - period + period * phase
    val y = size.height / 2f
    while (x < end) {
        val from = x.coerceAtLeast(start)
        val to = (x + dash).coerceAtMost(end)
        if (to > from) drawLine(color, Offset(from, y), Offset(to, y), width)
        x += period
    }
}
