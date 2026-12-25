/*
 * Copyright (C) 2026 The Android Open Source Project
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

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract
import android.telecom.CallAudioState
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as StatusBarIcon
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.popups.shared.model.PopupActionModel
import com.android.systemui.statusbar.featurepods.popups.shared.model.PopupActionRole
import com.android.systemui.statusbar.featurepods.popups.ui.model.PopupContentModel
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BLUETOOTH_AUDIO_DEVICE_TYPES =
    setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID,
    )

private class CachedCallerPhoto(val bitmap: Bitmap?, val fetchedAtMs: Long)

private const val NEGATIVE_PHOTO_CACHE_TTL_MS = 30_000L

private val callerPhotoCache = LruCache<String, CachedCallerPhoto>(24)

@Composable
internal fun CallPopup(
    model: PopupContentModel.SystemEvent,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit = {},
    onDismissNotification: () -> Unit = {},
    compact: Boolean = false,
) {
    val context = LocalContext.current
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val scope = rememberCoroutineScope()

    val contactPhoto =
        rememberCallerContactPhoto(
            context = context,
            contactUri = model.callContactUri,
            phoneNumber = model.callPhoneNumber,
            callerName = model.title,
            skipLookup = model.callHasRealPhoto && model.icon != null,
        )

    fun checkSpeaker(): Boolean =
        audioManager?.let {
            @Suppress("DEPRECATION")
            it.isSpeakerphoneOn ||
                it.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } ?: false

    fun checkBluetoothRoute(): Boolean =
        audioManager?.communicationDevice?.type in BLUETOOTH_AUDIO_DEVICE_TYPES

    fun checkMute(): Boolean = audioManager?.isMicrophoneMute ?: false

    val speakerState = remember(audioManager) { CallAudioToggleState() }
    val bluetoothState = remember(audioManager) { CallAudioToggleState() }
    val muteState = remember(audioManager) { CallAudioToggleState() }
    val currentAudioRoute by rememberUpdatedState(model.callAudioRoute)
    val currentAudioMuted by rememberUpdatedState(model.callAudioMuted)

    LaunchedEffect(model.callAudioRoute, model.callAudioMuted) {
        model.callAudioRoute?.let { route ->
            speakerState.update(route == CallAudioState.ROUTE_SPEAKER)
            bluetoothState.update(route == CallAudioState.ROUTE_BLUETOOTH)
        }
        model.callAudioMuted?.let { muted -> muteState.update(muted) }
    }

    DisposableEffect(context, audioManager) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        AudioManager.ACTION_SPEAKERPHONE_STATE_CHANGED,
                        AudioManager.ACTION_HEADSET_PLUG -> {
                            if (currentAudioRoute == null) {
                                speakerState.refresh(scope) { checkSpeaker() }
                                bluetoothState.refresh(scope) { checkBluetoothRoute() }
                            }
                        }
                        AudioManager.ACTION_MICROPHONE_MUTE_CHANGED -> {
                            if (currentAudioMuted == null) {
                                muteState.refresh(scope) { checkMute() }
                            }
                        }
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(AudioManager.ACTION_SPEAKERPHONE_STATE_CHANGED)
                addAction(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED)
                addAction(AudioManager.ACTION_HEADSET_PLUG)
            }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)

        val deviceListener =
            AudioManager.OnCommunicationDeviceChangedListener { device ->
                if (currentAudioRoute == null) {
                    speakerState.update(device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                    bluetoothState.update(device?.type in BLUETOOTH_AUDIO_DEVICE_TYPES)
                }
            }
        audioManager?.addOnCommunicationDeviceChangedListener(context.mainExecutor, deviceListener)
        if (currentAudioRoute == null) {
            speakerState.refresh(scope) { checkSpeaker() }
            bluetoothState.refresh(scope) { checkBluetoothRoute() }
        }
        if (currentAudioMuted == null) {
            muteState.refresh(scope) { checkMute() }
        }

        onDispose {
            speakerState.cancelRefresh()
            bluetoothState.cancelRefresh()
            muteState.cancelRefresh()
            context.unregisterReceiver(receiver)
            audioManager?.removeOnCommunicationDeviceChangedListener(deviceListener)
        }
    }

    val openAction = model.actions.firstOrNull { it.role == PopupActionRole.OpenApp }
    val answerAction = model.actions.firstOrNull { it.role == PopupActionRole.AnswerCall }
    val endAction = model.actions.firstOrNull { it.role == PopupActionRole.EndCall }
    val isIncoming = answerAction != null

    if (isIncoming) {
        IncomingCallIosBanner(
            model = model,
            contactPhoto = contactPhoto,
            answerAction = answerAction,
            endAction = endAction,
            openAction = openAction,
            onDismiss = onDismiss,
            onDismissNotification = onDismissNotification,
            compact = compact,
            modifier = modifier,
        )
        return
    }

    ActiveCallIosCard(
        model = model,
        contactPhoto = contactPhoto,
        audioManager = audioManager,
        endAction = endAction,
        openAction = openAction,
        speakerState = speakerState,
        bluetoothState = bluetoothState,
        muteState = muteState,
        scope = scope,
        checkSpeaker = ::checkSpeaker,
        checkBluetooth = ::checkBluetoothRoute,
        checkMute = ::checkMute,
        onDismiss = onDismiss,
        onDismissNotification = onDismissNotification,
        compact = compact,
        modifier = modifier,
    )
}

@Composable
private fun IncomingCallIosBanner(
    model: PopupContentModel.SystemEvent,
    contactPhoto: Bitmap?,
    answerAction: PopupActionModel?,
    endAction: PopupActionModel?,
    openAction: PopupActionModel?,
    onDismiss: () -> Unit,
    onDismissNotification: () -> Unit,
    compact: Boolean,
    modifier: Modifier,
) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val avatarSize = if (compact) 44.dp else 48.dp
    val btnSize = if (compact) 42.dp else 48.dp
    val subtitleText =
        model.appName?.takeIf { it.isNotBlank() }
            ?: model.prominentText
            ?: stringResource(R.string.dynamic_island_incoming_call)

    Row(
        modifier =
            modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(enabled = openAction != null) {
                    openAction?.onClick?.invoke()
                    onDismiss()
                }
                .padding(
                    horizontal = if (compact) 14.dp else 16.dp,
                    vertical = if (compact) 11.dp else 14.dp,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CallAvatar(
            icon = model.icon,
            contactPhoto = contactPhoto,
            preferContactPhoto = !model.callHasRealPhoto,
            appIcon = model.appIcon,
            hasCallerImage = model.callHasCallerImage,
            size = avatarSize,
            modifier = Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Leading),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.labelMedium,
                color = secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = model.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            endAction?.let { action ->
                IosCircleButton(
                    icon = Icons.Filled.CallEnd,
                    contentDescription = action.label,
                    containerColor = IosColors.Red,
                    contentColor = Color.White,
                    size = btnSize,
                    iconSize = 22.dp,
                    onClick = {
                        action.onClick()
                        onDismissNotification()
                    },
                )
            }
            answerAction?.let { action ->
                IosCircleButton(
                    icon = Icons.Filled.Call,
                    contentDescription = action.label,
                    containerColor = IosColors.Green,
                    contentColor = Color.White,
                    size = btnSize,
                    iconSize = 22.dp,
                    onClick = {
                        action.onClick()
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun ActiveCallIosCard(
    model: PopupContentModel.SystemEvent,
    contactPhoto: Bitmap?,
    audioManager: AudioManager?,
    endAction: PopupActionModel?,
    openAction: PopupActionModel?,
    speakerState: CallAudioToggleState,
    bluetoothState: CallAudioToggleState,
    muteState: CallAudioToggleState,
    scope: CoroutineScope,
    checkSpeaker: () -> Boolean,
    checkBluetooth: () -> Boolean,
    checkMute: () -> Boolean,
    onDismiss: () -> Unit,
    onDismissNotification: () -> Unit,
    compact: Boolean,
    modifier: Modifier,
) {
    val primary = iosPrimaryText()
    val secondary = iosSecondaryText()
    val neutral = iosNeutralContainer()
    val status = model.prominentText ?: stringResource(R.string.dynamic_island_event_call)
    val callStatus = model.callStartTimeMs?.let { rememberCallDurationText(it) } ?: status

    val speakerAction =
        model.actions.firstOrNull { it.role == PopupActionRole.CallSpeaker }
            ?: model.actions.firstOrNull { it.label.contains("speaker", ignoreCase = true) }
    val muteAction =
        model.actions.firstOrNull { it.role == PopupActionRole.CallMute }
            ?: model.actions.firstOrNull { it.label.contains("mute", ignoreCase = true) }
    val recordAction =
        model.actions.firstOrNull { it.role == PopupActionRole.CallRecord }
            ?: model.actions.firstOrNull { it.label.contains("record", ignoreCase = true) }
    val messageAction = model.actions.firstOrNull { it.role == PopupActionRole.CallMessage }

    var recordingActive by remember { mutableStateOf(model.callRecordingActive) }
    val currentRecordingActive by rememberUpdatedState(model.callRecordingActive)
    val currentAudioRoute by rememberUpdatedState(model.callAudioRoute)
    val currentAudioMuted by rememberUpdatedState(model.callAudioMuted)
    var recordSyncJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(model.callRecordingActive) {
        recordSyncJob?.cancel()
        recordingActive = model.callRecordingActive
    }
    DisposableEffect(Unit) {
        onDispose { recordSyncJob?.cancel() }
    }

    val subtitle =
        listOfNotNull(
                if (recordingActive) stringResource(R.string.dynamic_island_event_recording)
                else model.appName?.takeIf { it.isNotBlank() },
                callStatus,
            )
            .distinct()
            .joinToString(" · ")

    val btnSize = if (compact) 44.dp else 50.dp
    val iconSize = if (compact) 20.dp else 23.dp

    Column(
        modifier =
            modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 14.dp else 18.dp,
                    vertical = if (compact) 12.dp else 16.dp,
                ),
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth().clickable(enabled = openAction != null) {
                    openAction?.onClick?.invoke()
                    onDismiss()
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CallAvatar(
                icon = model.icon,
                contactPhoto = contactPhoto,
                preferContactPhoto = !model.callHasRealPhoto,
                appIcon = model.appIcon,
                hasCallerImage = model.callHasCallerImage,
                size = if (compact) 42.dp else 46.dp,
                modifier = Modifier.lunarisBarMorphTarget(LunarisBarMorphSlot.Leading),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = model.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (recordingActive) {
                        IosPulsingDot(color = IosColors.Red, size = 7.dp)
                    }
                    Text(
                        text = subtitle,
                        style =
                            MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = if (recordingActive) IosColors.RedText else secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (openAction != null) {
                Box(
                    modifier =
                        Modifier.size(28.dp)
                            .clip(CircleShape)
                            .border(1.2.dp, secondary.copy(alpha = 0.65f), CircleShape)
                            .clickable {
                                openAction.onClick()
                                onDismiss()
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = openAction.label,
                        tint = secondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val bluetoothActive = bluetoothState.isActive
            val audioRouteHighlighted = speakerState.isActive || bluetoothActive
            val speakerIcon =
                if (bluetoothActive && !speakerState.isActive) Icons.Filled.Headset
                else Icons.Filled.VolumeUp
            IosCircleButton(
                icon = speakerIcon,
                contentDescription = speakerAction?.label ?: stringResource(R.string.lunaris_bar_speaker),
                containerColor = if (audioRouteHighlighted) Color.White else neutral,
                contentColor = if (audioRouteHighlighted) Color.Black else primary,
                size = btnSize,
                iconSize = iconSize,
                onClick = {
                    val targetSpeaker = !speakerState.isActive
                    speakerState.update(targetSpeaker)
                    if (targetSpeaker) bluetoothState.update(false)
                    if (speakerAction != null) {
                        speakerAction.onClick()
                    } else {
                        toggleSpeakerFallback(audioManager, targetSpeaker)
                    }
                    speakerState.refresh(scope, delayMillis = 800L) {
                        currentAudioRoute?.let { it == CallAudioState.ROUTE_SPEAKER }
                            ?: checkSpeaker()
                    }
                    bluetoothState.refresh(scope, delayMillis = 800L) {
                        currentAudioRoute?.let { it == CallAudioState.ROUTE_BLUETOOTH }
                            ?: checkBluetooth()
                    }
                },
            )

            val muted = muteState.isActive
            IosCircleButton(
                icon = if (muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                contentDescription =
                    muteAction?.label
                        ?: stringResource(
                            if (muted) R.string.lunaris_bar_unmute else R.string.lunaris_bar_mute
                        ),
                containerColor = if (muted) Color.White else neutral,
                contentColor = if (muted) Color.Black else primary,
                size = btnSize,
                iconSize = iconSize,
                onClick = {
                    val targetMute = !muted
                    muteState.update(targetMute)
                    if (muteAction != null) {
                        muteAction.onClick()
                    } else {
                        audioManager?.isMicrophoneMute = targetMute
                    }
                    muteState.refresh(scope, delayMillis = 800L) {
                        currentAudioMuted ?: checkMute()
                    }
                },
            )

            val canRecord = recordAction != null
            IosCircleButton(
                icon =
                    if (recordingActive) Icons.Filled.Stop else Icons.Filled.RadioButtonChecked,
                contentDescription =
                    recordAction?.label
                        ?: stringResource(
                            if (recordingActive) R.string.lunaris_bar_stop_recording
                            else R.string.lunaris_bar_record_call
                        ),
                containerColor = if (recordingActive) Color.White else neutral,
                contentColor = if (recordingActive) IosColors.Red else primary,
                size = btnSize,
                iconSize = iconSize,
                enabled = canRecord,
                modifier = if (canRecord) Modifier else Modifier.alpha(0.38f),
                onClick = {
                    recordAction?.let { action ->
                        recordingActive = !recordingActive
                        action.onClick()
                        recordSyncJob?.cancel()
                        recordSyncJob =
                            scope.launch {
                                delay(1_200L)
                                recordingActive = currentRecordingActive
                            }
                    }
                },
            )

            val canMessage = messageAction != null
            IosCircleButton(
                icon = Icons.Filled.Sms,
                contentDescription =
                    messageAction?.label ?: stringResource(R.string.lunaris_bar_message),
                containerColor = neutral,
                contentColor = primary,
                size = btnSize,
                iconSize = iconSize,
                enabled = canMessage,
                modifier = if (canMessage) Modifier else Modifier.alpha(0.38f),
                onClick = {
                    messageAction?.onClick?.invoke()
                    onDismiss()
                },
            )

            IosCircleButton(
                icon = Icons.Filled.CallEnd,
                contentDescription = endAction?.label ?: stringResource(R.string.lunaris_bar_end_call),
                containerColor = IosColors.Red,
                contentColor = Color.White,
                size = btnSize,
                iconSize = iconSize,
                enabled = endAction != null,
                modifier = if (endAction != null) Modifier else Modifier.alpha(0.38f),
                onClick = {
                    endAction?.onClick?.invoke()
                    onDismissNotification()
                },
            )
        }
    }
}

@Composable
private fun CallAvatar(
    icon: IconModel?,
    contactPhoto: Bitmap?,
    preferContactPhoto: Boolean,
    appIcon: IconModel?,
    hasCallerImage: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val neutral = iosNeutralContainer()
    val primary = iosPrimaryText()
    val showContactBitmap = contactPhoto != null && (preferContactPhoto || icon == null)
    val badgeDrawable =
        (appIcon as? IconModel.Loaded)?.drawable?.takeIf { showContactBitmap || hasCallerImage }
    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier.fillMaxSize().clip(CircleShape).background(neutral),
            contentAlignment = Alignment.Center,
        ) {
            when {
                showContactBitmap && contactPhoto != null -> {
                    Image(
                        bitmap = contactPhoto.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                icon != null -> {
                    StatusBarIcon(
                        icon = icon,
                        modifier =
                            if (icon is IconModel.Loaded) Modifier.fillMaxSize()
                            else Modifier.size(size * 0.52f),
                        tint = if (icon is IconModel.Loaded) Color.Unspecified else primary,
                    )
                }
                else -> {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(size * 0.55f),
                    )
                }
            }
        }
        if (badgeDrawable != null) {
            val badgeSize = size * 0.38f
            val badgePx = with(LocalDensity.current) { badgeSize.roundToPx() }
            val badge =
                remember(badgeDrawable, badgePx) {
                    badgeDrawable.toBitmap(badgePx, badgePx).asImageBitmap()
                }
            Image(
                bitmap = badge,
                contentDescription = null,
                modifier = Modifier.align(Alignment.BottomEnd).size(badgeSize),
            )
        }
    }
}

@Composable
private fun rememberCallerContactPhoto(
    context: Context,
    contactUri: String?,
    phoneNumber: String?,
    callerName: String?,
    skipLookup: Boolean,
): Bitmap? {
    val cacheKey =
        remember(contactUri, phoneNumber, callerName) {
            listOf(contactUri.orEmpty(), phoneNumber.orEmpty(), callerName.orEmpty())
                .joinToString("|")
        }
    var bitmap by
        remember(cacheKey, skipLookup) {
            mutableStateOf(
                if (skipLookup || cacheKey == "||") null
                else callerPhotoCache.get(cacheKey)?.bitmap
            )
        }
    LaunchedEffect(cacheKey, skipLookup) {
        if (skipLookup || cacheKey == "||") {
            bitmap = null
            return@LaunchedEffect
        }
        val now = SystemClock.uptimeMillis()
        callerPhotoCache.get(cacheKey)?.let { cached ->
            if (cached.bitmap != null || (now - cached.fetchedAtMs) < NEGATIVE_PHOTO_CACHE_TTL_MS) {
                bitmap = cached.bitmap
                return@LaunchedEffect
            }
        }
        val loaded =
            withContext(Dispatchers.IO) {
                loadGoogleContactPhoto(context, contactUri, phoneNumber, callerName)
            }
        callerPhotoCache.put(cacheKey, CachedCallerPhoto(loaded, SystemClock.uptimeMillis()))
        bitmap = loaded
    }
    return bitmap
}

private fun loadGoogleContactPhoto(
    context: Context,
    contactUri: String?,
    phoneNumber: String?,
    callerName: String?,
): Bitmap? {
    val resolver = context.contentResolver
    return try {
        if (!contactUri.isNullOrBlank()) {
            loadPhotoByContactUri(resolver, Uri.parse(contactUri))?.let { return it }
        }
        if (!phoneNumber.isNullOrBlank()) {
            loadPhotoByPhoneNumber(resolver, phoneNumber)?.let { return it }
        }
        if (!callerName.isNullOrBlank()) {
            loadPhotoByDisplayName(resolver, callerName)?.let { return it }
        }
        null
    } catch (_: SecurityException) {
        null
    } catch (_: Exception) {
        null
    }
}

private fun loadPhotoByContactUri(resolver: ContentResolver, uri: Uri): Bitmap? {
    val lookupUri = ContactsContract.Contacts.lookupContact(resolver, uri) ?: uri
    ContactsContract.Contacts.openContactPhotoInputStream(resolver, lookupUri, true)?.use { stream ->
        decodeScaledBitmap(stream)?.let { return it }
    }
    resolver
        .query(
            lookupUri,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.PHOTO_URI,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ),
            null,
            null,
            null,
        )
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val contactId = cursor.getLong(0)
                val photoUri = cursor.getString(1)
                val thumbUri = cursor.getString(2)
                loadPhotoFromUrisOrData(resolver, contactId, photoUri, thumbUri)?.let { return it }
            }
        }
    return null
}

private fun loadPhotoByPhoneNumber(resolver: ContentResolver, phoneNumber: String): Bitmap? {
    val lookupUri =
        Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(phoneNumber),
        )
    resolver
        .query(
            lookupUri,
            arrayOf(
                ContactsContract.PhoneLookup._ID,
                ContactsContract.PhoneLookup.LOOKUP_KEY,
                ContactsContract.PhoneLookup.PHOTO_URI,
                ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
            ),
            null,
            null,
            null,
        )
        ?.use { cursor ->
            while (cursor.moveToNext()) {
                val contactId = cursor.getLong(0)
                val lookupKey = cursor.getString(1)
                val photoUri = cursor.getString(2)
                val thumbUri = cursor.getString(3)
                if (!lookupKey.isNullOrBlank()) {
                    val contactLookup =
                        ContactsContract.Contacts.getLookupUri(contactId, lookupKey)
                    if (contactLookup != null) {
                        ContactsContract.Contacts.openContactPhotoInputStream(
                                resolver,
                                contactLookup,
                                true,
                            )
                            ?.use { stream -> decodeScaledBitmap(stream)?.let { return it } }
                    }
                }
                loadPhotoFromUrisOrData(resolver, contactId, photoUri, thumbUri)?.let { return it }
            }
        }
    return null
}

private fun loadPhotoByDisplayName(resolver: ContentResolver, callerName: String): Bitmap? {
    val trimmed = callerName.trim()
    if (trimmed.length < 2) return null
    resolver
        .query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.PHOTO_URI,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ),
            "${ContactsContract.Contacts.DISPLAY_NAME} = ? COLLATE NOCASE",
            arrayOf(trimmed),
            "${ContactsContract.Contacts.PHOTO_URI} IS NULL, ${ContactsContract.Contacts.PHOTO_THUMBNAIL_URI} IS NULL",
        )
        ?.use { cursor ->
            while (cursor.moveToNext()) {
                val contactId = cursor.getLong(0)
                val lookupKey = cursor.getString(1)
                val photoUri = cursor.getString(2)
                val thumbUri = cursor.getString(3)
                if (!lookupKey.isNullOrBlank()) {
                    val contactLookup =
                        ContactsContract.Contacts.getLookupUri(contactId, lookupKey)
                    if (contactLookup != null) {
                        ContactsContract.Contacts.openContactPhotoInputStream(
                                resolver,
                                contactLookup,
                                true,
                            )
                            ?.use { stream -> decodeScaledBitmap(stream)?.let { return it } }
                    }
                }
                loadPhotoFromUrisOrData(resolver, contactId, photoUri, thumbUri)?.let { return it }
            }
        }
    return null
}

private fun loadPhotoFromUrisOrData(
    resolver: ContentResolver,
    contactId: Long,
    photoUri: String?,
    thumbUri: String?,
): Bitmap? {
    for (uriStr in listOfNotNull(photoUri, thumbUri)) {
        runCatching {
            resolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                decodeScaledBitmap(stream)?.let { return it }
            }
        }
    }
    resolver
        .query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Photo.PHOTO),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(
                contactId.toString(),
                ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE,
            ),
            null,
        )
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val bytes = cursor.getBlob(0)
                if (bytes != null && bytes.isNotEmpty()) {
                    return decodeScaledBitmap(bytes)
                }
            }
        }
    return null
}

private fun decodeScaledBitmap(stream: InputStream, maxDim: Int = 256): Bitmap? {
    val buffer = ByteArrayOutputStream()
    stream.copyTo(buffer)
    val bytes = buffer.toByteArray()
    if (bytes.isEmpty()) return null
    return decodeScaledBitmap(bytes, maxDim)
}

private fun decodeScaledBitmap(bytes: ByteArray, maxDim: Int = 256): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
}

private fun toggleSpeakerFallback(audioManager: AudioManager?, turnOn: Boolean) {
    audioManager ?: return
    if (turnOn) {
        val speaker =
            audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }
        if (speaker != null) {
            audioManager.setCommunicationDevice(speaker)
        } else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = true
        }
    } else {
        val bluetooth =
            audioManager.availableCommunicationDevices.firstOrNull {
                it.type in BLUETOOTH_AUDIO_DEVICE_TYPES
            }
        if (bluetooth != null) {
            audioManager.setCommunicationDevice(bluetooth)
        } else {
            audioManager.clearCommunicationDevice()
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
        }
    }
}

private class CallAudioToggleState {
    var isActive by mutableStateOf(false)
        private set

    private var refreshJob: Job? = null

    fun update(active: Boolean) {
        cancelRefresh()
        isActive = active
    }

    fun refresh(scope: CoroutineScope, delayMillis: Long = 0L, readState: () -> Boolean) {
        cancelRefresh()
        refreshJob =
            scope.launch {
                delay(delayMillis)
                isActive = withContext(Dispatchers.IO) { readState() }
            }
    }

    fun cancelRefresh() {
        refreshJob?.cancel()
        refreshJob = null
    }
}
