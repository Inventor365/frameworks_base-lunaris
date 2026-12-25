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

@file:OptIn(ExperimentalMaterial3Api::class)

package com.android.systemui.qs.panels.ui.media

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.android.axion.blur.AxBlurRim
import com.android.axion.blur.axBlurBackground
import com.android.axion.blur.rememberAxBlurEnabled
import com.android.compose.animation.Expandable as ExpandableContainer
import com.android.compose.animation.rememberExpandableController
import com.android.compose.ui.graphics.painter.rememberDrawablePainter
import com.android.systemui.animation.Expandable
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.shared.model.asImageBitmap
import com.android.systemui.common.ui.compose.Icon
import com.android.systemui.media.remedia.domain.model.MediaActionModel
import com.android.systemui.media.remedia.domain.model.MediaSessionModel
import com.android.systemui.media.remedia.motionart.FadingLunarisMotionArtVideo
import com.android.systemui.media.remedia.shared.model.MediaCardActionButtonLayout
import com.android.systemui.media.remedia.shared.model.MediaSessionState
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.res.R
import com.android.systemui.statusbar.phone.LyricsFetcher
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val ExpandedCardCornerRadius = 40.dp
private val ExpandedCardShape = RoundedCornerShape(ExpandedCardCornerRadius)
private val ExpandedCardMaxWidth = 360.dp
private val ExpandedArtworkOverlap = 62.dp
private val ExpandedContentPadding = 20.dp
private val ExpandedActionSize = 48.dp
private val ExpandedPlaySize = 52.dp
private val ExpandedArtworkBlur = 16.dp
private val ExpandedDefaultSurface = Color(0xFF1C1B1F)
private val ExpandedActionTint = Color.White.copy(alpha = 0.92f)
private const val EXPANDED_CARD_WIDTH_FRACTION = 0.867f
private const val EXPANDED_ARTWORK_HEIGHT_FRACTION = 0.42f
private const val LYRIC_GAP_MS = 4_000L
private const val LYRIC_CLEAR_DELAY_MS = 700L
private const val LYRIC_SYNC_DELAY_MS = 400L
private const val LYRIC_SYNC_ATTEMPTS = 3

@Composable
internal fun LunarisExpandedMediaPopup(
    session: MediaSessionModel,
    viewModel: AxMediaViewModel,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
    motionArtEnabled: Boolean,
    motionArtPlaying: Boolean,
) {
    val isPlaying = session.state == MediaSessionState.Playing
    val motionArt =
        rememberLunarisMotionArtFile(
            artist = session.subtitle,
            title = session.title,
            enabled = motionArtEnabled && isPlaying,
        )
    val lyricLine =
        rememberSettledLyricLine(
            line = rememberExpandedLyricLine(session.packageName, isPlaying),
            trackTitle = session.title,
            isPaused = session.state == MediaSessionState.Paused,
        )
    val currentSession by rememberUpdatedState(session)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnOpenApp by rememberUpdatedState(onOpenApp)

    Dialog(
        onDismissRequest = { currentOnDismiss() },
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val blurEnabled = rememberAxBlurEnabled()
        ExpandedPopupWindowEffect(blurEnabled)
        val popupScale = remember { Animatable(0.86f) }
        val popupAlpha = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            popupScale.animateTo(
                targetValue = 1f,
                animationSpec =
                    spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
            )
        }
        LaunchedEffect(Unit) { popupAlpha.animateTo(targetValue = 1f, animationSpec = tween(150)) }

        BoxWithConstraints(
            modifier =
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = if (blurEnabled) 0.45f else 0.7f))
                    .pointerInput(Unit) { detectTapGestures(onTap = { currentOnDismiss() }) },
            contentAlignment = Alignment.Center,
        ) {
            val cardWidth = minOf(maxWidth * EXPANDED_CARD_WIDTH_FRACTION, ExpandedCardMaxWidth)
            val artworkHeight = minOf(cardWidth, maxHeight * EXPANDED_ARTWORK_HEIGHT_FRACTION)
            val surface by
                animateColorAsState(
                    targetValue =
                        lerp(
                            session.colorScheme?.background ?: ExpandedDefaultSurface,
                            Color.White,
                            0.08f,
                        ),
                    label = "ExpandedMediaSurface",
                )
            val rimColor by
                animateColorAsState(
                    targetValue = session.colorScheme?.primary ?: Color.White,
                    label = "ExpandedMediaRim",
                )
            Box(
                modifier =
                    Modifier.width(cardWidth)
                        .heightIn(max = maxHeight - 48.dp)
                        .graphicsLayer {
                            scaleX = popupScale.value
                            scaleY = popupScale.value
                            alpha = popupAlpha.value
                        }
                        .clip(ExpandedCardShape)
                        .axBlurBackground(
                            enabled = true,
                            fallbackColor = surface,
                            tintColor = surface.copy(alpha = 0.64f),
                            cornerRadius = ExpandedCardCornerRadius,
                            rim = remember(rimColor) { AxBlurRim(color = rimColor.toArgb()) },
                        )
                        .pointerInput(Unit) { detectTapGestures {} }
                        .verticalScroll(rememberScrollState())
            ) {
                ExpandedArtwork(
                    background = session.background,
                    surface = surface,
                    motionArt = motionArt,
                    motionArtPlaying = isPlaying && motionArtPlaying,
                    modifier = Modifier.fillMaxWidth().height(artworkHeight),
                )
                ExpandedAppIcon(
                    packageName = session.packageName,
                    appName = session.appName,
                    fallbackIcon = session.appIcon,
                    onClick = { currentOnOpenApp() },
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                )
                ExpandedPopupContent(
                    session = session,
                    viewModel = viewModel,
                    lyricLine = lyricLine,
                    surface = surface,
                    onOpenOutput = { expandable ->
                        viewModel.openOutput(currentSession.outputDevice, expandable)
                    },
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(
                                start = ExpandedContentPadding,
                                end = ExpandedContentPadding,
                                top = artworkHeight - ExpandedArtworkOverlap,
                                bottom = 24.dp,
                            ),
                )
            }
        }
    }
}

@Composable
private fun ExpandedPopupWindowEffect(blurEnabled: Boolean) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val blurRadius = with(LocalDensity.current) { 28.dp.roundToPx() }
    DisposableEffect(window, blurEnabled, blurRadius) {
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (blurEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = blurRadius }
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
        onDispose {}
    }
}

@Composable
private fun ExpandedPopupContent(
    session: MediaSessionModel,
    viewModel: AxMediaViewModel,
    lyricLine: String?,
    surface: Color,
    onOpenOutput: (Expandable) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors =
        AxMediaColors(
            primary = Color.White,
            onPrimary = Color.Black,
            background = surface,
            foreground = Color.White,
        )
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = session.title,
            color = Color.White,
            style =
                MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 27.sp,
                    lineHeight = 34.sp,
                    fontWeight = FontWeight.Bold,
                    shadow =
                        Shadow(
                            color = Color.Black.copy(alpha = 0.45f),
                            offset = Offset(0f, 2f),
                            blurRadius = 14f,
                        ),
                ),
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE),
        )
        ExpandedSubtitle(
            artist = session.subtitle,
            lyricLine = lyricLine,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(2.dp))
        MediaSeekBar(
            session = session,
            viewModel = viewModel,
            colors = colors,
            dense = false,
            interactive = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ExpandedTimestamps(session = session, viewModel = viewModel)
        Spacer(Modifier.height(20.dp))
        ExpandedActions(session = session, viewModel = viewModel)
        Spacer(Modifier.height(22.dp))
        ExpandedVolumeRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
        Spacer(Modifier.height(18.dp))
        ExpandedOutputPill(onClick = onOpenOutput)
    }
}

@Composable
private fun ExpandedArtwork(
    background: IconModel?,
    surface: Color,
    motionArt: File?,
    motionArtPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val artwork = rememberAxMediaArtwork(background).artwork
    Box(modifier) {
        Crossfade(
            targetState = artwork,
            animationSpec = tween(400),
            label = "ExpandedMediaArtwork",
            modifier = Modifier.fillMaxSize(),
        ) { current ->
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().fadeBottomEdge(start = 0.72f, end = 0.97f)) {
                    ExpandedArtworkImage(
                        artwork = current,
                        modifier = Modifier.fillMaxSize().blur(ExpandedArtworkBlur),
                    )
                    Box(Modifier.fillMaxSize().background(surface.copy(alpha = 0.6f)))
                }
                ExpandedArtworkImage(
                    artwork = current,
                    modifier = Modifier.fillMaxSize().fadeBottomEdge(start = 0.58f, end = 0.82f),
                )
            }
        }
        FadingLunarisMotionArtVideo(
            file = motionArt,
            crop = true,
            isPlaying = motionArtPlaying,
            modifier = Modifier.fillMaxSize().fadeBottomEdge(start = 0.58f, end = 0.82f),
        )
    }
}

@Composable
private fun ExpandedArtworkImage(artwork: IconModel?, modifier: Modifier = Modifier) {
    when (artwork) {
        is IconModel.Loaded -> {
            val bitmap = remember(artwork) { artwork.asImageBitmap() }
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier,
            )
        }
        is IconModel.Resource ->
            Icon(icon = artwork, tint = Color.Unspecified, modifier = modifier)
        null ->
            Box(
                modifier = modifier.background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                MaterialIcon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.5f),
                    modifier = Modifier.size(88.dp),
                )
            }
    }
}

private fun Modifier.fadeBottomEdge(start: Float, end: Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val mask =
                Brush.verticalGradient(
                    start to Color.Black,
                    (start + end) / 2f to Color.Black.copy(alpha = 0.55f),
                    end to Color.Transparent,
                )
            onDrawWithContent {
                drawContent()
                drawRect(brush = mask, blendMode = BlendMode.DstIn)
            }
        }

@Composable
private fun ExpandedAppIcon(
    packageName: String,
    appName: String,
    fallbackIcon: IconModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val launcherIcon = rememberLauncherIcon(packageName) ?: return
    Box(
        modifier =
            modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = appName },
        contentAlignment = Alignment.Center,
    ) {
        if (launcherIcon.drawable != null) {
            Image(
                painter = rememberDrawablePainter(launcherIcon.drawable),
                contentDescription = null,
                modifier = Modifier.size(26.dp),
            )
        } else {
            Icon(icon = fallbackIcon, tint = Color.White, modifier = Modifier.size(24.dp))
        }
    }
}

private class LauncherIcon(val drawable: Drawable?)

@Composable
private fun rememberLauncherIcon(packageName: String): LauncherIcon? {
    val context = LocalContext.current
    val icon by
        produceState<LauncherIcon?>(initialValue = null, context, packageName) {
            value =
                withContext(Dispatchers.IO) {
                    val packageManager = context.packageManager
                    val drawable =
                        try {
                            packageManager
                                .getApplicationInfoAsUser(
                                    packageName,
                                    0,
                                    ActivityManager.getCurrentUser(),
                                )
                                .loadIcon(packageManager)
                        } catch (_: PackageManager.NameNotFoundException) {
                            null
                        }
                    LauncherIcon(drawable)
                }
        }
    return icon
}

private data class ExpandedSubtitleLine(val text: String, val isLyric: Boolean)

@Composable
private fun ExpandedSubtitle(artist: String, lyricLine: String?, modifier: Modifier = Modifier) {
    val line =
        if (lyricLine != null) ExpandedSubtitleLine(lyricLine, isLyric = true)
        else ExpandedSubtitleLine(artist, isLyric = false)
    val lineHeight = 21.sp
    val reservedHeight = with(LocalDensity.current) { (lineHeight * 2).toDp() }
    AnimatedContent(
        targetState = line,
        transitionSpec = {
            val transition =
                if (initialState.isLyric && targetState.isLyric) {
                    (fadeIn(tween(260, delayMillis = 60)) +
                        slideInVertically(tween(320)) { it / 3 }) togetherWith
                        (fadeOut(tween(160)) + slideOutVertically(tween(320)) { -it / 3 })
                } else {
                    fadeIn(tween(260, delayMillis = 60)) togetherWith fadeOut(tween(160))
                }
            transition.using(sizeTransform = null)
        },
        contentAlignment = Alignment.TopCenter,
        label = "ExpandedMediaSubtitle",
        modifier = modifier.heightIn(min = reservedHeight),
    ) { current ->
        Text(
            text = current.text,
            color = Color.White.copy(alpha = 0.66f),
            style =
                MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 16.sp,
                    lineHeight = lineHeight,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.sp,
                ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun rememberExpandedLyricLine(packageName: String, isPlaying: Boolean): String? {
    val context = LocalContext.current
    val fetcher = remember(context) { LyricsFetcher.getInstance(context) }
    var line by remember(fetcher, packageName) { mutableStateOf<String?>(null) }
    val callback =
        remember(fetcher, packageName) {
            object : LyricsFetcher.Callback {
                override fun onLyricPosition(
                    lines: List<LyricsFetcher.LyricLine>,
                    index: Int,
                    advance: Boolean,
                ) {
                    line = if (fetcher.isTracking(packageName)) lyricTextAt(lines, index) else null
                }

                override fun onPlainLyricsAvailable(plainLyrics: String) {
                    line = null
                }

                override fun onLyricsCleared() {
                    line = null
                }
            }
        }
    DisposableEffect(fetcher, callback) {
        fetcher.addCallback(callback)
        onDispose { fetcher.removeCallback(callback) }
    }
    LaunchedEffect(fetcher, callback, packageName, isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        repeat(LYRIC_SYNC_ATTEMPTS) {
            delay(LYRIC_SYNC_DELAY_MS)
            fetcher.syncPackage(packageName, callback)
        }
    }
    return line
}

@Composable
private fun rememberSettledLyricLine(
    line: String?,
    trackTitle: String,
    isPaused: Boolean,
): String? {
    var settledLine by remember(trackTitle) { mutableStateOf<String?>(null) }
    LaunchedEffect(trackTitle, line, isPaused) {
        if (line == null && !isPaused) delay(LYRIC_CLEAR_DELAY_MS)
        settledLine = line
    }
    return if (isPaused) null else line ?: settledLine
}

private fun lyricTextAt(lines: List<LyricsFetcher.LyricLine>, index: Int): String? {
    val current = lines.getOrNull(index) ?: return null
    if (current.text.isNotBlank()) return current.text
    val next = lines.getOrNull(index + 1) ?: return null
    if (next.timestampMs - current.timestampMs > LYRIC_GAP_MS) return null
    return lines.getOrNull(index - 1)?.text?.takeIf { it.isNotBlank() }
}

@Composable
private fun ExpandedTimestamps(session: MediaSessionModel, viewModel: AxMediaViewModel) {
    val totalMs = session.durationMs.coerceAtLeast(0L)
    val elapsedSeconds = (viewModel.progress(session) * totalMs).toLong() / 1000L
    val totalSeconds = totalMs / 1000L
    val elapsed = remember(elapsedSeconds) { DateUtils.formatElapsedTime(elapsedSeconds) }
    val total = remember(totalSeconds) { DateUtils.formatElapsedTime(totalSeconds) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ExpandedTimestamp(elapsed)
            ExpandedTimestamp(total)
        }
    }
}

@Composable
private fun ExpandedTimestamp(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.5f),
        style =
            MaterialTheme.typography.labelMedium.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun ExpandedActions(session: MediaSessionModel, viewModel: AxMediaViewModel) {
    val showCoreActions =
        session.actionButtonLayout != MediaCardActionButtonLayout.SecondaryActionsOnly
    val additionalActions = session.additionalActions
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalMediaButtonSquish provides true,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement =
                if (showCoreActions) Arrangement.SpaceBetween else Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showCoreActions) {
                ExpandedSecondaryAction(additionalActions.getOrNull(0), viewModel)
                CoreMediaAction(
                    action = session.leftAction,
                    imageVector = Icons.Filled.SkipPrevious,
                    descriptionRes = R.string.controls_media_button_prev,
                    viewModel = viewModel,
                    width = ExpandedActionSize,
                    iconSize = 30.dp,
                    tint = ExpandedActionTint,
                    interactive = true,
                )
                CoreMediaAction(
                    action = session.playPauseAction,
                    imageVector = playPauseIcon(session),
                    descriptionRes = playPauseDescription(session),
                    viewModel = viewModel,
                    width = ExpandedPlaySize,
                    iconSize = 34.dp,
                    tint = Color.White,
                    background = Color.White.copy(alpha = 0.16f),
                    interactive = true,
                )
                CoreMediaAction(
                    action = session.rightAction,
                    imageVector = Icons.Filled.SkipNext,
                    descriptionRes = R.string.controls_media_button_next,
                    viewModel = viewModel,
                    width = ExpandedActionSize,
                    iconSize = 30.dp,
                    tint = ExpandedActionTint,
                    interactive = true,
                )
                ExpandedSecondaryAction(additionalActions.getOrNull(1), viewModel)
            } else {
                additionalActions.take(5).forEach { ExpandedSecondaryAction(it, viewModel) }
            }
        }
    }
}

@Composable
private fun ExpandedSecondaryAction(action: MediaActionModel.Action?, viewModel: AxMediaViewModel) {
    if (action == null) {
        Spacer(Modifier.size(ExpandedActionSize))
        return
    }
    MediaAction(
        action = action,
        viewModel = viewModel,
        width = ExpandedActionSize,
        iconSize = 24.dp,
        tint = ExpandedActionTint,
        interactive = true,
    )
}

@Composable
private fun ExpandedVolumeRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    val audioManager =
        remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume =
        remember(audioManager) {
            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        }
    val interactionSource = remember { MutableInteractionSource() }
    val isDragging by interactionSource.collectIsDraggedAsState()
    val currentIsDragging by rememberUpdatedState(isDragging)
    var volume by
        remember(audioManager) {
            mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat())
        }

    DisposableEffect(context, audioManager) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    if (currentIsDragging) return
                    volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                }
            }
        context.registerReceiver(
            receiver,
            IntentFilter(AudioManager.VOLUME_CHANGED_ACTION),
            Context.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    val animatedVolume by
        animateFloatAsState(
            targetValue = volume,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "ExpandedMediaVolume",
        )
    val trackHeight by
        animateDpAsState(
            targetValue = if (isDragging) 8.dp else 4.dp,
            label = "ExpandedMediaVolumeTrack",
        )
    val sliderDescription = stringResource(R.string.stream_music)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ExpandedVolumeIcon(imageVector = Icons.Filled.VolumeDown)
        Slider(
            value = if (isDragging) volume else animatedVolume,
            onValueChange = { value ->
                val step = value.roundToInt()
                if (step != volume.roundToInt()) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                volume = value
            },
            onValueChangeFinished = {
                volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
            },
            valueRange = 0f..maxVolume.toFloat(),
            interactionSource = interactionSource,
            thumb = { Spacer(Modifier.size(width = 0.dp, height = 24.dp)) },
            track = { state ->
                ExpandedVolumeTrack(fraction = state.value / maxVolume, height = trackHeight)
            },
            modifier =
                Modifier.weight(1f).height(32.dp).semantics {
                    contentDescription = sliderDescription
                },
        )
        ExpandedVolumeIcon(imageVector = Icons.Filled.VolumeUp)
    }
}

@Composable
private fun ExpandedVolumeIcon(imageVector: ImageVector) {
    MaterialIcon(
        imageVector = imageVector,
        contentDescription = null,
        tint = Color.White.copy(alpha = 0.5f),
        modifier = Modifier.size(24.dp),
    )
}

@Composable
private fun ExpandedVolumeTrack(fraction: Float, height: Dp) {
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.24f))
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(Color.White)
        )
    }
}

@Composable
private fun ExpandedOutputPill(onClick: (Expandable) -> Unit) {
    ExpandableContainer(
        controller =
            rememberExpandableController(color = { Color.Transparent }, shape = CircleShape),
        defaultMinSize = false,
        useModifierBasedImplementation = true,
    ) { expandable ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier.clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.13f))
                    .clickable(role = Role.Button) { onClick(expandable) }
                    .padding(start = 13.dp, end = 13.dp, top = 8.dp, bottom = 8.dp),
        ) {
            MaterialIcon(
                painter = painterResource(R.drawable.ic_qs_media_output_album_cover),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(23.dp),
            )
            Text(
                text = stringResource(R.string.ax_dynamic_bar_media_output),
                color = Color.White,
                style =
                    MaterialTheme.typography.labelLarge.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                maxLines = 1,
            )
        }
    }
}
