/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.keyguard.data.repository

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.RemoteException
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Display
import android.view.IWallpaperZoomListener
import android.view.WindowManager
import android.view.WindowManagerGlobal
import com.android.app.tracing.coroutines.launchTraced as launch
import com.android.systemui.broadcast.BroadcastDispatcher
import com.android.systemui.common.ui.domain.interactor.ConfigurationInteractor
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.keyguard.shared.model.LiquidGlassWallpaperZoom
import com.android.systemui.power.data.repository.PowerRepository
import com.android.systemui.power.shared.model.WakefulnessState
import com.android.systemui.shade.ShadeDisplayAware
import com.android.systemui.shared.Flags.ambientAod
import com.android.systemui.user.data.repository.UserRepository
import com.android.systemui.util.settings.SecureSettings
import com.android.systemui.util.settings.SettingsProxyExt.observerFlow
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import org.lunaris.clockmaker.LiquidGlassWallpaper

interface LiquidGlassRevealRepository {
    val isEnabled: StateFlow<Boolean>

    val wallpaper: StateFlow<LiquidGlassWallpaper?>

    val wallpaperZoom: StateFlow<LiquidGlassWallpaperZoom>
}

@SysUISingleton
class LiquidGlassRevealRepositoryImpl
@Inject
constructor(
    @ShadeDisplayAware private val context: Context,
    @ShadeDisplayAware configurationInteractor: ConfigurationInteractor,
    private val broadcastDispatcher: BroadcastDispatcher,
    private val secureSettings: SecureSettings,
    private val keyguardRepository: KeyguardRepository,
    private val powerRepository: PowerRepository,
    userRepository: UserRepository,
    @Application scope: CoroutineScope,
    @Main private val mainDispatcher: CoroutineDispatcher,
    @Background private val bgDispatcher: CoroutineDispatcher,
) : LiquidGlassRevealRepository {

    private val userId: Flow<Int> =
        userRepository.selectedUserInfo.map { it.id }.distinctUntilChanged()

    override val isEnabled: StateFlow<Boolean> =
        userId
            .flatMapLatest { user ->
                secureSettings
                    .observerFlow(user, Settings.Secure.DOZE_WALLPAPER_LIQUID_GLASS_ENABLED)
                    .onStart { emit(Unit) }
                    .map {
                        ambientAod() &&
                            secureSettings.getIntForUser(
                                Settings.Secure.DOZE_WALLPAPER_LIQUID_GLASS_ENABLED,
                                0,
                                user,
                            ) != 0
                    }
            }
            .flowOn(bgDispatcher)
            .stateIn(scope, SharingStarted.Eagerly, false)

    private val wallpaperChanged: Flow<Unit> =
        merge(
                callbackFlow {
                        val listener = Runnable { trySend(Unit) }
                        LiquidGlassWallpaper.listen(context, listener)
                        awaitClose { LiquidGlassWallpaper.unlisten(listener) }
                    }
                    .flowOn(mainDispatcher),
                broadcastDispatcher.broadcastFlow(
                    IntentFilter().apply {
                        addAction(Intent.ACTION_WALLPAPER_CHANGED)
                        addAction(Intent.ACTION_USER_UNLOCKED)
                    },
                    user = UserHandle.ALL,
                ),
            )
            .onStart { emit(Unit) }

    private val displaySize: Flow<Size> =
        configurationInteractor.onAnyConfigurationChange
            .map {
                val bounds =
                    context
                        .getSystemService(WindowManager::class.java)!!
                        .maximumWindowMetrics
                        .bounds
                Size(
                    min(bounds.width(), bounds.height()),
                    max(bounds.width(), bounds.height()),
                )
            }
            .distinctUntilChanged()

    override val wallpaper: StateFlow<LiquidGlassWallpaper?> =
        combine(isEnabled, userId, ::Pair)
            .flatMapLatest { (enabled, user) ->
                if (enabled) {
                    combine(displaySize, wallpaperChanged) { size, _ -> size }
                        .mapLatest { size ->
                            delay(WALLPAPER_SETTLE_MS)
                            loadWallpaper(user, size)
                        }
                        .onStart { emit(null) }
                } else {
                    flowOf(null)
                }
            }
            .flowOn(bgDispatcher)
            .stateIn(scope, SharingStarted.Eagerly, null)

    override val wallpaperZoom: StateFlow<LiquidGlassWallpaperZoom> =
        isEnabled
            .flatMapLatest { enabled ->
                if (enabled) observeWallpaperZoom() else flowOf(LiquidGlassWallpaperZoom())
            }
            .flowOn(bgDispatcher)
            .stateIn(scope, SharingStarted.Eagerly, LiquidGlassWallpaperZoom())

    init {
        scope.launch {
            isEnabled.collectLatest { enabled ->
                if (enabled) {
                    powerRepository.wakefulness
                        .map { it.internalWakefulnessState }
                        .distinctUntilChanged()
                        .filter { it == WakefulnessState.STARTING_TO_SLEEP }
                        .collect { keyguardRepository.clearLastDozeTapToWakePosition() }
                }
            }
        }
    }

    private fun loadWallpaper(user: Int, size: Size): LiquidGlassWallpaper? =
        try {
            LiquidGlassWallpaper.load(context, user, size.width, size.height)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to load wallpaper", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Not enough memory for wallpaper", e)
            null
        }

    private fun observeWallpaperZoom(): Flow<LiquidGlassWallpaperZoom> =
        callbackFlow {
                val windowManager = WindowManagerGlobal.getWindowManagerService()
                val listener =
                    object : IWallpaperZoomListener.Stub() {
                        override fun onWallpaperZoomChanged(
                            scale: Float,
                            pivotX: Float,
                            pivotY: Float,
                        ) {
                            if (scale > 0f && pivotX.isFinite() && pivotY.isFinite()) {
                                trySend(LiquidGlassWallpaperZoom(scale, pivotX, pivotY))
                            }
                        }
                    }
                try {
                    windowManager?.registerWallpaperZoomListener(listener, Display.DEFAULT_DISPLAY)
                } catch (e: RemoteException) {
                    Log.w(TAG, "Unable to listen for wallpaper zoom", e)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Unable to listen for wallpaper zoom", e)
                }
                awaitClose {
                    try {
                        windowManager?.unregisterWallpaperZoomListener(
                            listener,
                            Display.DEFAULT_DISPLAY,
                        )
                    } catch (e: RemoteException) {
                        Log.w(TAG, "Unable to remove wallpaper zoom listener", e)
                    }
                }
            }
            .conflate()

    private companion object {
        const val TAG = "LiquidGlassReveal"
        const val WALLPAPER_SETTLE_MS = 250L
    }
}
