/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.media

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.systemui.common.ui.compose.Icon
import com.android.systemui.media.controls.shared.MediaSeekBarStyle
import com.android.systemui.media.remedia.domain.model.MediaSessionModel
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.res.R
import java.io.File

@Composable
internal fun LunarisCosMediaPlayer(
    session: MediaSessionModel?,
    viewModel: AxMediaViewModel,
    colors: AxMediaColors,
    subtitleColor: Color,
    interactive: Boolean,
    onOpenApp: (() -> Unit)?,
    hasMultipleSessions: Boolean = false,
    motionArt: File? = null,
    motionArtPlaying: Boolean = false,
    seekBarStyle: MediaSeekBarStyle? = null,
) {
    val isBluetoothConnected by viewModel.isBluetoothConnected.collectAsStateWithLifecycle()
    val resolvedSeekBarStyle =
        seekBarStyle ?: viewModel.seekBarStyle.collectAsStateWithLifecycle().value
    val typography = MaterialTheme.typography
    val titleStyle =
        remember(typography) { typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 24.sp) }
    val subtitleStyle =
        remember(typography) { typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp) }
    val title =
        session?.title?.takeIf { it.isNotBlank() }
            ?: stringResource(
                if (session == null) R.string.lunaris_qs_media_no_history
                else R.string.lunaris_qs_media_not_playing
            )
    val subtitle = session?.subtitle.orEmpty()
    val pagerPadding = if (hasMultipleSessions) 16.dp else 0.dp
    val density = LocalDensity.current
    val metadataHeight = with(density) { 24.sp.toDp() + 20.sp.toDp() }
    val timestampHeight = with(density) { 12.sp.toDp() }
    val seekBarHeight = maxOf(mediaSeekBarHeight(resolvedSeekBarStyle, dense = true), timestampHeight)
    BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = pagerPadding)) {
        val artworkSize = (maxWidth * (68f / 598f)).coerceIn(44.dp, 68.dp)
        val pauseSize = (maxWidth * (64f / 598f)).coerceIn(48.dp, 64.dp)
        val preferredPadding = (maxWidth * (24f / 598f)).coerceIn(12.dp, 24.dp)
        val verticalPadding =
            minOf(
                preferredPadding,
                ((maxHeight -
                        maxOf(artworkSize, metadataHeight, 48.dp) -
                        seekBarHeight -
                        maxOf(pauseSize, 48.dp)) / 2)
                    .coerceAtLeast(0.dp),
            )
        val horizontalPadding = preferredPadding
        val contentWidth = (maxWidth - horizontalPadding * 2).coerceAtLeast(0.dp)
        val leadingSpace = if (contentWidth >= 240.dp) 48.dp else 0.dp
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AlbumCoverArtwork(
                    artwork = session?.background,
                    modifier = Modifier.size(artworkSize),
                    motionArt = motionArt,
                    motionArtPlaying = motionArtPlaying,
                    cornerRadius = 12.dp,
                    placeholderBackground = colors.foreground.copy(alpha = 0.12f),
                    placeholderTint = colors.foreground,
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    AnimatedMediaText(
                        text = title,
                        color = colors.foreground,
                        style = titleStyle,
                    )
                    if (session != null || subtitle.isNotBlank()) {
                        AnimatedMediaText(
                            text = subtitle,
                            color = subtitleColor,
                            style = subtitleStyle,
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier.size(48.dp)
                            .then(
                                if (onOpenApp != null) {
                                    Modifier.clickable(
                                        enabled = interactive,
                                        role = Role.Button,
                                        onClick = onOpenApp,
                                    )
                                } else {
                                    Modifier
                                }
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (session != null) {
                        Icon(
                            icon = session.appIcon,
                            tint = Color.Unspecified,
                            modifier = Modifier.size(24.dp).clip(CosAppIconShape),
                        )
                    } else {
                        MaterialIcon(
                            painter = painterResource(R.drawable.ic_music_note),
                            contentDescription = null,
                            tint = colors.foreground,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
            MediaSeekBar(
                session = session,
                viewModel = viewModel,
                colors = colors,
                dense = true,
                interactive = interactive,
                showTimestamps = true,
                styleOverride = resolvedSeekBarStyle,
            )
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (leadingSpace > 0.dp) Spacer(Modifier.width(leadingSpace))
                    CompactMediaActions(
                        session = session,
                        viewModel = viewModel,
                        foreground = colors.foreground,
                        interactive = interactive,
                        modifier = Modifier.weight(1f),
                        playPauseBackground = colors.foreground.copy(alpha = 0.16f),
                        playPauseSize = pauseSize,
                    )
                    AlbumCoverMediaOutput(
                        session = session,
                        viewModel = viewModel,
                        interactive = interactive,
                        modifier = Modifier.size(48.dp),
                        foreground = colors.foreground,
                        iconRes =
                            if (isBluetoothConnected) R.drawable.ic_lockscreen_media_earbuds
                            else R.drawable.ic_qs_media_output_album_cover,
                    )
                }
            }
        }
    }
}

private val CosAppIconShape = RoundedCornerShape(6.dp)
