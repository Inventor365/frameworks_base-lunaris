/*
 * Copyright (C) 2026 Lunaris AOSP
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

package com.android.systemui.filedock.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.util.Log
import android.util.LruCache
import android.util.TypedValue
import android.view.DragAndDropPermissions
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Toast
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.filedock.data.FileDockItem
import com.android.systemui.filedock.data.FileDockRepository
import com.android.systemui.filedock.domain.FileDockSettings
import com.android.systemui.res.R
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.policy.ConfigurationController
import com.android.systemui.statusbar.policy.KeyguardStateController
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/** Owns the File Dock window and connects its view to the repository and system state. */
@SysUISingleton
class FileDockOverlay @Inject constructor(
    @Application private val context: Context,
    private val windowManager: WindowManager,
    @Application private val applicationScope: CoroutineScope,
    @Main private val mainExecutor: Executor,
    private val settings: FileDockSettings,
    private val repository: FileDockRepository,
    private val keyguardStateController: KeyguardStateController,
    private val userTracker: UserTracker,
    private val configurationController: ConfigurationController,
) : FileDockView.Callbacks {

    companion object {
        private const val TAG = "FileDockOverlay"
        private const val PREFS = "file_dock"
        private const val KEY_HANDLE_POSITION = "handle_position"
        private const val DEFAULT_HANDLE_POSITION = 0.35f
    }

    /** Marks drags started from the dock so it does not offer to take them back. */
    private val ownDragToken = Any()

    private val prefs: SharedPreferences by lazy {
        context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private val keyguardShowing = MutableStateFlow(keyguardStateController.isShowing)
    private val thumbnails = LruCache<String, Bitmap>(FileDockRepository.MAX_ITEMS)

    private var dockView: FileDockView? = null
    private var params: LayoutParams? = null
    private var rightSide = true
    /** Vertical centre of the handle, as a fraction of the screen height. */
    private var handlePosition = DEFAULT_HANDLE_POSITION

    private val keyguardCallback = object : KeyguardStateController.Callback {
        override fun onKeyguardShowingChanged() {
            keyguardShowing.value = keyguardStateController.isShowing
        }
    }

    private val userCallback = object : UserTracker.Callback {
        override fun onUserChanged(newUser: Int, userContext: Context) {
            thumbnails.evictAll()
            settings.refresh()
            if (settings.isEnabled.value) repository.loadForUser(newUser)
        }
    }

    private val configurationListener = object : ConfigurationController.ConfigurationListener {
        override fun onConfigChanged(newConfig: android.content.res.Configuration) {
            updateLayout()
        }

        override fun onDensityOrFontScaleChanged() = recreateView()

        override fun onLocaleListChanged() = recreateView()

        override fun onUiModeChanged() = recreateView()

        override fun onThemeChanged() = recreateView()
    }

    fun init() {
        settings.init()

        keyguardStateController.addCallback(keyguardCallback)
        userTracker.addCallback(userCallback, mainExecutor)
        configurationController.addCallback(configurationListener)

        combine(
            settings.isEnabled,
            settings.side,
            settings.isGaming,
            keyguardShowing,
        ) { enabled, side, gaming, locked ->
            rightSide = side == FileDockSettings.SIDE_RIGHT
            if (enabled) repository.loadForUser(userTracker.userId)
            if (enabled && !gaming && !locked) {
                showOverlay()
                dockView?.setSide(rightSide)
                updateLayout()
            } else {
                hideOverlay()
            }
        }.launchIn(applicationScope)

        settings.autoDim
            .onEach { dockView?.autoDim = it }
            .launchIn(applicationScope)

        repository.items
            .onEach { items ->
                dockView?.bindItems(items)
                if (dockView?.mode == FileDockView.Mode.EXPANDED) updateLayout()
            }
            .launchIn(applicationScope)
    }

    // region Window

    private fun showOverlay() {
        if (dockView != null) return

        handlePosition = prefs.getFloat(KEY_HANDLE_POSITION, DEFAULT_HANDLE_POSITION)
        val view = FileDockView(context, this)
        view.setSide(rightSide)
        view.autoDim = settings.autoDim.value
        view.bindItems(repository.items.value)
        view.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE &&
                view.mode == FileDockView.Mode.EXPANDED) {
                setMode(FileDockView.Mode.COLLAPSED)
            }
            false
        }

        val lp = LayoutParams(
            0, 0,
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        lp.title = "FileDock"
        lp.fitInsetsTypes = WindowInsets.Type.navigationBars()
        lp.fitInsetsSides = WindowInsets.Side.LEFT or WindowInsets.Side.RIGHT
        lp.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.privateFlags = lp.privateFlags or LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY
        lp.windowAnimations = 0

        dockView = view
        params = lp
        applyLayout(lp, view)
        windowManager.addView(view, lp)
    }

    private fun hideOverlay() {
        dockView?.let { windowManager.removeViewImmediate(it) }
        dockView = null
        params = null
    }

    private fun recreateView() {
        if (dockView == null) return
        hideOverlay()
        showOverlay()
    }

    private fun setMode(mode: FileDockView.Mode) {
        val view = dockView ?: return
        if (view.mode == mode) return
        view.setMode(mode)
        updateLayout()
    }

    private fun updateLayout() {
        val view = dockView ?: return
        val lp = params ?: return
        applyLayout(lp, view)
        windowManager.updateViewLayout(view, lp)
    }

    private fun applyLayout(lp: LayoutParams, view: FileDockView) {
        val bounds = windowManager.currentWindowMetrics.bounds
        val screenWidth = bounds.width()
        val screenHeight = bounds.height()
        val handleHeight = dp(96f)
        when (view.mode) {
            FileDockView.Mode.COLLAPSED -> {
                lp.width = dp(16f)
                lp.height = handleHeight
            }
            FileDockView.Mode.DROP_TARGET -> {
                lp.width = dp(120f)
                lp.height = dp(168f)
            }
            FileDockView.Mode.EXPANDED -> {
                lp.width = min(dp(336f), screenWidth - dp(16f))
                lp.height = view.measureHeight(
                    lp.width, min(dp(476f), (screenHeight * 0.6f).toInt()))
            }
        }
        lp.gravity = Gravity.TOP or if (rightSide) Gravity.RIGHT else Gravity.LEFT
        lp.x = 0

        val margin = dp(48f)
        val centre = (handlePosition * screenHeight).toInt()
        val top = if (view.mode == FileDockView.Mode.EXPANDED) centre - handleHeight / 2
            else centre - lp.height / 2
        lp.y = top.coerceIn(margin, max(margin, screenHeight - lp.height - margin))
    }

    // endregion

    // region FileDockView.Callbacks

    override fun onRequestMode(mode: FileDockView.Mode) = setMode(mode)

    override fun onHandleDragged(deltaY: Float) {
        val screenHeight = windowManager.currentWindowMetrics.bounds.height()
        if (screenHeight <= 0) return
        handlePosition = (handlePosition + deltaY / screenHeight).coerceIn(0.1f, 0.9f)
        updateLayout()
    }

    override fun onHandleDragFinished() {
        prefs.edit().putFloat(KEY_HANDLE_POSITION, handlePosition).apply()
    }

    override fun isOwnDrag(event: DragEvent): Boolean = event.localState === ownDragToken

    override fun onDrop(event: DragEvent) {
        val clip = event.clipData ?: return
        // Drag permissions only last for the duration of the drop, so take them before copying.
        val permissions = try {
            DragAndDropPermissions.obtain(event)?.takeIf { it.takeTransient() }
        } catch (e: SecurityException) {
            Log.w(TAG, "Source app cannot share the dropped content", e)
            null
        }
        repository.addClip(clip, permissions, permissions != null, ::showAddResult)
    }

    override fun onPasteClipboard() {
        val clip = clipboard().primaryClip
        if (clip == null || clip.itemCount == 0) {
            toast(context.getString(R.string.file_dock_clipboard_empty))
            return
        }
        repository.addClip(clip, null, true, ::showAddResult)
    }

    override fun onClearAll() {
        thumbnails.evictAll()
        repository.clear()
    }

    override fun onItemClicked(item: FileDockItem) {
        val clip = repository.toClipData(item) ?: return
        clipboard().setPrimaryClip(clip)
        toast(context.getString(R.string.file_dock_copied))
    }

    override fun onItemDragRequested(item: FileDockItem, source: View) {
        val clip = repository.toClipData(item) ?: return
        val started = source.startDragAndDrop(
            clip,
            View.DragShadowBuilder(source),
            ownDragToken,
            View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ,
        )
        // Get the panel out of the way so the user can drop into the app underneath.
        if (started) setMode(FileDockView.Mode.COLLAPSED)
    }

    override fun onItemRemoved(item: FileDockItem) {
        thumbnails.remove(item.id)
        repository.remove(item.id)
    }

    override fun loadThumbnail(item: FileDockItem, onLoaded: (Bitmap?) -> Unit) {
        thumbnails.get(item.id)?.let {
            onLoaded(it)
            return
        }
        repository.loadThumbnail(item, dp(44f) * 2) { bitmap ->
            if (bitmap != null) thumbnails.put(item.id, bitmap)
            onLoaded(bitmap)
        }
    }

    // endregion

    private fun showAddResult(result: FileDockRepository.AddResult) {
        when {
            result.added > 0 -> toast(context.resources.getQuantityString(
                R.plurals.file_dock_added, result.added, result.added))
            result.failed > 0 -> toast(context.getString(R.string.file_dock_add_failed))
        }
    }

    private fun clipboard(): ClipboardManager =
        userTracker.userContext.getSystemService(ClipboardManager::class.java)!!

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            context.resources.displayMetrics).toInt()
}
