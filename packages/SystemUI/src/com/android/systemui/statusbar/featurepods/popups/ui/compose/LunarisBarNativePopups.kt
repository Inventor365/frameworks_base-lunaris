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

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.media.projection.StopReason
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as StatusBarIcon
import com.android.systemui.flashlight.ui.composable.ArcFlashlightInlineCard
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.alarm.shared.model.AlarmPopupModel
import com.android.systemui.statusbar.featurepods.flashlight.shared.model.FlashlightPopupModel
import com.android.systemui.statusbar.featurepods.livescore.shared.model.LiveScoreChipModel
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupChipId
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupChipModel
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupContentModel
import com.android.systemui.statusbar.featurepods.screenrecord.shared.model.ScreenRecordPopupModel
import com.android.systemui.statusbar.featurepods.stopwatch.shared.model.StopwatchPopupModel
import kotlin.math.roundToInt

@Composable
internal fun LunarisBarAlarmPopup(
    model: AlarmPopupModel,
    compact: Boolean = false,
    onDismiss: () -> Unit = {},
) {
    val primary = iosPrimaryText()
    val neutral = iosNeutralContainer()
    val snoozeAction =
        model.actions.firstOrNull { it.label.contains("snooze", ignoreCase = true) }
    val dismissAction =
        model.actions.firstOrNull {
            it != snoozeAction &&
                (it.label.contains("dismiss", ignoreCase = true) ||
                    it.label.contains("stop", ignoreCase = true) ||
                    it.label.contains("cancel", ignoreCase = true))
        } ?: model.actions.firstOrNull { it != snoozeAction }
    val btnSize = if (compact) 42.dp else 46.dp

    Row(
        modifier =
            Modifier.widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(enabled = model.onOpen != null) {
                    onDismiss()
                    model.onOpen?.invoke()
                }
                .padding(
                    horizontal = if (compact) 14.dp else 18.dp,
                    vertical = if (compact) 12.dp else 14.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (snoozeAction != null || dismissAction != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                snoozeAction?.let { action ->
                    IosCircleButton(
                        icon = Icons.Filled.Snooze,
                        contentDescription = action.label,
                        containerColor = IosColors.OrangeSoftBg,
                        contentColor = IosColors.Orange,
                        size = btnSize,
                        iconSize = 21.dp,
                        onClick = action.onClick,
                    )
                }
                dismissAction?.let { action ->
                    IosCircleButton(
                        icon = Icons.Filled.Close,
                        contentDescription = action.label,
                        containerColor = neutral,
                        contentColor = primary,
                        size = btnSize,
                        iconSize = 21.dp,
                        onClick = action.onClick,
                    )
                }
            }
        } else {
            Box(
                modifier =
                    Modifier.size(if (compact) 40.dp else 44.dp)
                        .clip(CircleShape)
                        .background(IosColors.OrangeSoftBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Alarm,
                    contentDescription = null,
                    tint = IosColors.Orange,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = model.dayText?.takeIf { it.isNotBlank() } ?: model.title,
                style = MaterialTheme.typography.labelMedium,
                color = IosColors.Orange.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = model.fullTimeText,
                modifier = Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Trailing),
                style =
                    MaterialTheme.typography.headlineSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontSize = if (compact) 24.sp else 28.sp,
                    ),
                fontWeight = FontWeight.Medium,
                color = IosColors.Orange,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun LunarisBarStopwatchPopup(
    model: StopwatchPopupModel,
    compact: Boolean = false,
    onDismiss: () -> Unit = {},
) {
    val primary = iosPrimaryText()
    val neutral = iosNeutralContainer()
    val toggleAction =
        model.actions.firstOrNull {
            val l = it.label.lowercase()
            l.contains("pause") || l.contains("resume") || l.contains("start") || l.contains("play")
        } ?: model.actions.firstOrNull()
    val secondaryAction = model.actions.firstOrNull { it != toggleAction }
    val btnSize = if (compact) 42.dp else 46.dp

    Row(
        modifier =
            Modifier.widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(enabled = model.onOpen != null) {
                    onDismiss()
                    model.onOpen?.invoke()
                }
                .padding(
                    horizontal = if (compact) 14.dp else 18.dp,
                    vertical = if (compact) 12.dp else 14.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            toggleAction?.let { action ->
                val isResume =
                    action.label.contains("resume", ignoreCase = true) ||
                        action.label.contains("start", ignoreCase = true) ||
                        action.label.contains("play", ignoreCase = true)
                IosCircleButton(
                    icon = if (isResume) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = action.label,
                    containerColor = IosColors.OrangeSoftBg,
                    contentColor = IosColors.Orange,
                    size = btnSize,
                    iconSize = 22.dp,
                    onClick = action.onClick,
                )
            }
            secondaryAction?.let { action ->
                val icon =
                    when {
                        action.label.contains("lap", ignoreCase = true) -> Icons.Filled.Flag
                        action.label.contains("reset", ignoreCase = true) -> Icons.Filled.Refresh
                        else -> Icons.Filled.Close
                    }
                IosCircleButton(
                    icon = icon,
                    contentDescription = action.label,
                    containerColor = neutral,
                    contentColor = primary,
                    size = btnSize,
                    iconSize = 20.dp,
                    onClick = action.onClick,
                )
            }
        }
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = model.title,
                style = MaterialTheme.typography.labelLarge,
                color = IosColors.Orange.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 3.dp),
            )
            Text(
                text = rememberStopwatchText(model),
                modifier = Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Trailing),
                style =
                    MaterialTheme.typography.headlineSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontSize = if (compact) 24.sp else 28.sp,
                    ),
                fontWeight = FontWeight.Medium,
                color = IosColors.Orange,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun screenRecordDurationText(model: ScreenRecordPopupModel.Recording): String =
    if (model.pausedDurationMs != null) formatElapsedDuration(model.pausedDurationMs / 1000L)
    else rememberElapsedDurationText(model.startElapsedRealtimeMs)

@Composable
internal fun LunarisBarScreenRecordPopup(
    model: ScreenRecordPopupModel,
    compact: Boolean = false,
) {
    val primary = iosPrimaryText()
    val isPaused = model is ScreenRecordPopupModel.Recording && model.isPaused
    val isCameraOn = model is ScreenRecordPopupModel.Recording && model.isCameraOn == true
    val inset = if (compact) 12.dp else 14.dp
    Row(
        modifier =
            Modifier.widthIn(max = 420.dp)
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(
                    start = if (compact) 16.dp else 20.dp,
                    end = inset,
                    top = inset,
                    bottom = inset,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                IosPulsingDot(
                    color = IosColors.Red,
                    size = 9.dp,
                    animated = model is ScreenRecordPopupModel.Recording && !isPaused,
                    modifier = Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Leading),
                )
                val statusText =
                    when (model) {
                        is ScreenRecordPopupModel.Starting ->
                            stringResource(
                                R.string.dynamic_island_screen_record_countdown,
                                model.secondsUntilStarted,
                            )
                        is ScreenRecordPopupModel.Recording -> screenRecordDurationText(model)
                    }
                Text(
                    text = statusText,
                    modifier = Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Trailing),
                    style =
                        MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = IosColors.RedText,
                    maxLines = 1,
                )
            }
            Text(
                text =
                    stringResource(
                        when {
                            !isPaused -> R.string.screenrecord_ongoing_screen_only
                            isCameraOn -> R.string.screenrecord_paused
                            else -> R.string.dynamic_island_event_paused
                        }
                    ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (model is ScreenRecordPopupModel.Recording && isCameraOn) {
                ScreenRecordControls(
                    model = model,
                    buttonSize = if (compact) 42.dp else 46.dp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        if (model is ScreenRecordPopupModel.Recording && !isCameraOn) {
            ScreenRecordControls(model = model, buttonSize = if (compact) 38.dp else 42.dp)
        } else if (model is ScreenRecordPopupModel.Recording) {
            val cardRadius =
                lunarisBarExpandedRadiusDp(
                    LocalLunarisBarState.current.settings,
                    PopupContentModel.ScreenRecord(model),
                )
            ScreenRecordCameraPreview(
                frames = model.cameraFrames,
                shape = RoundedCornerShape((cardRadius - inset).coerceAtLeast(8.dp)),
                modifier = Modifier.width(if (compact) 84.dp else 92.dp).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun ScreenRecordControls(
    model: ScreenRecordPopupModel.Recording,
    buttonSize: Dp,
    modifier: Modifier = Modifier,
) {
    val primary = iosPrimaryText()
    val neutral = iosNeutralContainer()
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val buttonModifier =
            Modifier.weight(1f, fill = false)
                .sizeIn(maxWidth = buttonSize, maxHeight = buttonSize)
                .aspectRatio(1f)
        IosCircleButton(
            icon = Icons.Filled.Stop,
            contentDescription = stringResource(R.string.screenrecord_stop_label),
            containerColor = IosColors.RedSoftBg,
            contentColor = IosColors.RedText,
            size = buttonSize,
            iconSize = 26.dp,
            onClick = model.stopRecording,
            modifier = buttonModifier,
        )
        model.togglePaused?.let { togglePaused ->
            IosCircleButton(
                icon = if (model.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                contentDescription =
                    stringResource(
                        if (model.isPaused) R.string.screenrecord_resume_label
                        else R.string.screenrecord_pause_label
                    ),
                containerColor = neutral,
                contentColor = primary,
                size = buttonSize,
                onClick = togglePaused,
                modifier = buttonModifier,
            )
        }
        model.isAudioMuted?.let { muted ->
            IosCircleButton(
                icon = if (muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                contentDescription =
                    stringResource(
                        if (muted) R.string.screenrecord_unmute_audio
                        else R.string.screenrecord_mute_audio
                    ),
                containerColor = neutral,
                contentColor = if (muted) IosColors.RedText else primary,
                size = buttonSize,
                onClick = model.toggleAudioMuted,
                modifier = buttonModifier,
            )
        }
        model.isCameraOn?.let { cameraOn ->
            IosCircleButton(
                icon = if (cameraOn) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                contentDescription =
                    stringResource(
                        if (cameraOn) R.string.screenrecord_camera_turn_off
                        else R.string.screenrecord_camera_turn_on
                    ),
                containerColor = neutral,
                contentColor = if (cameraOn) primary else IosColors.RedText,
                size = buttonSize,
                onClick = model.toggleCamera,
                modifier = buttonModifier,
            )
        }
    }
}

@Composable
internal fun LunarisBarLiveScorePopup(
    model: LiveScoreChipModel,
    compact: Boolean = false,
    onDismiss: () -> Unit = {},
) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val elevated = iosElevatedContainer()
    Row(
        modifier =
            Modifier.widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(enabled = model.onOpen != null) {
                    onDismiss()
                    model.onOpen?.invoke()
                }
                .padding(
                    horizontal = if (compact) 14.dp else 18.dp,
                    vertical = if (compact) 12.dp else 15.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier.size(if (compact) 40.dp else 44.dp)
                    .clip(CircleShape)
                    .background(IosColors.GreenSoftBg),
            contentAlignment = Alignment.Center,
        ) {
            if (model.icon != null) {
                StatusBarIcon(
                    icon = model.icon,
                    tint = if (model.icon is IconModel.Loaded) Color.Unspecified else IosColors.Green,
                    modifier =
                        if (model.icon is IconModel.Loaded) Modifier.fillMaxSize()
                        else Modifier.size(22.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.SportsScore,
                    contentDescription = null,
                    tint = IosColors.Green,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = model.title ?: model.appName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = model.subtitle?.takeIf { it.isNotBlank() } ?: model.appName
            if (sub.isNotBlank() && sub != (model.title ?: model.appName)) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (model.score.isNotBlank()) {
            Box(
                modifier =
                    Modifier.clip(CircleShape)
                        .background(elevated)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = model.score,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = IosColors.Green,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun LunarisBarFlashlightPopup(
    model: FlashlightPopupModel,
    compact: Boolean = false,
) {
    val maxLevel = (model.maxLevel ?: 1).coerceAtLeast(1)
    val initialLevel = (model.level ?: maxLevel).coerceIn(1, maxLevel)
    var liveLevel by remember(maxLevel) { mutableIntStateOf(initialLevel) }
    LaunchedEffect(initialLevel) { liveLevel = initialLevel }
    val isAdjustable = model.level != null && model.maxLevel != null && maxLevel > 1
    val percentText =
        if (isAdjustable) "${(liveLevel * 100f / maxLevel).roundToInt()}%"
        else stringResource(R.string.lunaris_bar_on)

    Box(modifier = Modifier.widthIn(min = 260.dp, max = if (compact) 360.dp else 320.dp).fillMaxWidth()) {
        ArcFlashlightInlineCard(
            enabled = true,
            level = liveLevel,
            maxLevel = maxLevel,
            isAdjustable = isAdjustable,
            onToggle = model.turnOff,
            onSetLevelTemporary = { next ->
                liveLevel = next
                model.setLevelTemporary(next)
            },
            onSetLevel = { next ->
                liveLevel = next
                model.setLevel(next)
            },
            modifier = Modifier.fillMaxWidth().height(if (compact) 172.dp else 208.dp),
        )
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = stringResource(R.string.quick_settings_flashlight_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = iosPrimaryText(),
                )
                Text(
                    text = percentText,
                    style =
                        MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Medium,
                    color = IosColors.Yellow,
                )
            }
            IosCircleButton(
                icon = Icons.Filled.PowerSettingsNew,
                contentDescription = stringResource(R.string.flashlight_dialog_turn_off),
                containerColor = IosColors.RedSoftBg,
                contentColor = IosColors.RedText,
                size = 38.dp,
                iconSize = 18.dp,
                onClick = model.turnOff,
            )
        }
    }
}

@Composable
internal fun LunarisBarPrivacyPopup(
    model: PopupChipModel.Shown,
    compact: Boolean = false,
    onDismiss: () -> Unit = model.hidePopup,
) {
    val context = LocalContext.current
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val sharing = model.chipId == PopupChipId.ShareScreenPrivacyIndicator
    val title =
        stringResource(
            if (sharing) R.string.lunaris_bar_screen_sharing else R.string.lunaris_bar_privacy
        )
    val subtitle = model.contentDescription?.takeIf { it.isNotBlank() && it != title }

    Column(
        modifier =
            Modifier.widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 14.dp else 18.dp,
                    vertical = if (compact) 12.dp else 16.dp,
                ),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (sharing) {
                IosScreenMirroringGlyph(color = IosColors.Blue, size = 32.dp)
            } else {
                Box(
                    modifier =
                        Modifier.size(36.dp)
                            .clip(CircleShape)
                            .background(IosColors.GreenSoftBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.PrivacyTip,
                        contentDescription = null,
                        tint = IosColors.Green,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (sharing) {
                Icon(
                    imageVector = Icons.Filled.Computer,
                    contentDescription = null,
                    tint = secondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        IosPillButton(
            label =
                stringResource(
                    if (sharing) R.string.screen_share_privacy_indicator_stop_sharing
                    else R.string.lunaris_bar_privacy_settings
                ),
            containerColor = if (sharing) IosColors.BlueSoftBg else iosNeutralContainer(),
            contentColor = if (sharing) IosColors.Blue else primary,
            fullWidth = true,
            height = if (compact) 42.dp else 46.dp,
            onClick = {
                if (sharing) {
                    context
                        .getSystemService(MediaProjectionManager::class.java)
                        ?.stopActiveProjection(StopReason.STOP_PRIVACY_CHIP)
                } else {
                    lunarisBarLaunch(context, Intent(Settings.ACTION_PRIVACY_SETTINGS))
                }
                onDismiss()
            },
        )
    }
}
