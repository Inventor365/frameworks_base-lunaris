/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.Slog
import android.util.TypedValue
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.SurfaceControlViewHost
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.ViewTreeObserver.InternalInsetsInfo
import android.view.WindowManager
import android.view.WindowlessWindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility")
class LmoFreeformDecor(
    private val window: LmoFreeformWindow,
    private val controller: LmoFreeformController,
) {

    enum class WindowAction(val icon: String) {
        Close("ic_close"),
        Fullscreen("ic_maximize"),
        Minimize("ic_minimize"),
    }

    class Layout {
        var width = 0
        var height = 0
        var scaleX = 1f
        var scaleY = 1f
        var ring = 0f
        var veil = 0f
        var bars = 1f
        var leftArc = 0f
        var rightArc = 0f
    }

    private class Host(
        val surface: SurfaceControl,
        val viewHost: SurfaceControlViewHost,
        val root: FrameLayout,
        val content: View,
        private val touchTargets: List<View>,
        private val params: (Int, Int) -> WindowManager.LayoutParams,
    ) {
        var windowWidth = 0
        var windowHeight = 0
        private val rect = Rect()

        val insetsListener = ViewTreeObserver.OnComputeInternalInsetsListener { info ->
            info.setTouchableInsets(InternalInsetsInfo.TOUCHABLE_INSETS_REGION)
            info.touchableRegion.setEmpty()
            for (view in touchTargets) {
                if (!view.isShown) continue
                rect.set(0, 0, view.width, view.height)
                root.offsetDescendantRectToMyCoords(view, rect)
                info.touchableRegion.op(rect, Region.Op.UNION)
            }
        }

        fun setSize(width: Int, height: Int) {
            if (width == windowWidth && height == windowHeight) return
            windowWidth = width
            windowHeight = height
            content.layoutParams = content.layoutParams.apply {
                this.width = width
                this.height = height
            }
            viewHost.relayout(params(width, height))
        }

        fun release(t: SurfaceControl.Transaction) {
            root.viewTreeObserver.removeOnComputeInternalInsetsListener(insetsListener)
            viewHost.release()
            t.remove(surface)
        }
    }

    private val context: Context = controller.context
    private val res = controller.resources
    private val hosts = ArrayList<Host>()
    private val layers = ArrayList<SurfaceControl>()
    private var topHost: Host? = null
    private var bottomHost: Host? = null
    private var iconHost: Host? = null
    private var leftHost: Host? = null
    private var rightHost: Host? = null
    private var miniHost: Host? = null
    private var ringLayer: SurfaceControl? = null
    private var backdropLayer: SurfaceControl? = null
    private var veilLayer: SurfaceControl? = null
    private var leftCorner: LmoFreeformCornerView? = null
    private var rightCorner: LmoFreeformCornerView? = null
    private var moveHandle: View? = null
    private var moveHandleIcon: ImageView? = null
    private var menu: LmoFreeformMenu? = null
    private var iconSize = 0
    private val crop = Rect()
    private val cornerRadius = dpF(CORNER_RADIUS_DP)
    private val miniRadius = dpF(MINI_RADIUS_DP)
    private val shadowRadius = dpF(SHADOW_RADIUS_DP)
    private val borderWidth = dpF(BORDER_WIDTH_DP).coerceAtLeast(1f)
    private val miniRingWidth = dpF(MINI_RING_DP)
    private val cornerSize = dpF(LmoFreeformCornerView.SIZE_DP).roundToInt()
    private val cornerOutset = dpF(LmoFreeformCornerView.OUTSET_DP).roundToInt()
    private val veilBlurRadius = dpF(VEIL_BLUR_DP)
    private val veilBlurEnabled = context.getSystemService(WindowManager::class.java)
        .isCrossWindowBlurEnabled

    var topInset = 0
        private set
    var bottomInset = 0
        private set

    val outset: Int
        get() = cornerOutset

    fun attach(leash: SurfaceControl, width: Int, height: Int): Boolean {
        val attached = runCatching { createLayers(leash, width) }
            .onFailure { Slog.e(TAG, "Could not create the window controls", it) }
            .getOrDefault(false)
        if (!attached) release()
        return attached
    }

    private fun createLayers(leash: SurfaceControl, width: Int): Boolean {
        val display = controller.displayController.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return false
        val content = res.inflate(FREEFORM_LAYOUT) ?: return false
        val topBar = res.child<ViewGroup>(content, "topBarView") ?: return false
        val bottomBar = res.child<ViewGroup>(content, "bottomBarView") ?: return false
        val handle = res.child<View>(content, "moveHandle") ?: return false
        val handleIcon = res.child<ImageView>(content, "moveHandleIcon") ?: return false
        val veilIcon = res.child<ImageView>(content, "veilAppIcon") ?: return false
        val pillTouch = res.child<View>(content, "gesturePillTouchView") ?: return false
        val pill = res.child<View>(content, "gesturePill") ?: return false
        val arrowBack = res.child<View>(content, "arrowBack") ?: return false

        topInset = topBar.layoutParams.height.coerceAtLeast(0)
        bottomInset = bottomBar.layoutParams.height.coerceAtLeast(0)
        iconSize = veilIcon.layoutParams.width.coerceAtLeast(1)
        detach(topBar)
        detach(bottomBar)
        detach(veilIcon)
        veilIcon.setImageDrawable(appIcon())

        handle.setOnClickListener { window.showActions() }
        handle.setOnTouchListener(MoveTouchListener(isMini = false))
        val bottomTarget = if (isGestureMode()) {
            pillTouch.setOnClickListener { window.goBack() }
            pillTouch.setOnTouchListener(PillGestureController(pill))
            pillTouch
        } else {
            pillTouch.visibility = View.GONE
            arrowBack.visibility = View.VISIBLE
            arrowBack.setOnClickListener { window.goBack() }
            arrowBack
        }
        val left = LmoFreeformCornerView(context, isLeft = true)
        val right = LmoFreeformCornerView(context, isLeft = false)
        left.setOnTouchListener(ResizeTouchListener(anchorRight = true))
        right.setOnTouchListener(ResizeTouchListener(anchorRight = false))
        val miniTouch = View(context)
        miniTouch.contentDescription = appLabel()
        miniTouch.setOnClickListener { window.expandFromMini() }
        miniTouch.setOnTouchListener(MoveTouchListener(isMini = true))

        val t = SurfaceControl.Transaction()
        val surfaceColor = Color.valueOf(res.color("color_surface") ?: Color.BLACK)
        val surfaceRgb = floatArrayOf(
            surfaceColor.red(), surfaceColor.green(), surfaceColor.blue()
        )
        ringLayer = createColorLayer("LmoFreeformRing", leash, RING_LAYER, RING_RGB, t)
        backdropLayer =
            createColorLayer("LmoFreeformBackdrop", leash, BACKDROP_LAYER, surfaceRgb, t)
        veilLayer = createColorLayer("LmoFreeformVeil", leash, VEIL_LAYER, surfaceRgb, t)

        topHost = createHost(
            "LmoFreeformTopBar", leash, display, topBar, width, topInset,
            TOP_BAR_LAYER, listOf(handle), t
        ) ?: return false
        bottomHost = createHost(
            "LmoFreeformBottomBar", leash, display, bottomBar, width, bottomInset,
            BOTTOM_BAR_LAYER, listOf(bottomTarget), t
        ) ?: return false
        iconHost = createHost(
            "LmoFreeformVeilIcon", leash, display, veilIcon, iconSize, iconSize,
            VEIL_ICON_LAYER, emptyList(), t
        ) ?: return false
        miniHost = createHost(
            "LmoFreeformMiniTouch", leash, display, miniTouch, 1, 1,
            MINI_TOUCH_LAYER, listOf(miniTouch), t
        ) ?: return false
        leftHost = createHost(
            "LmoFreeformLeftCorner", leash, display, left, cornerSize, cornerSize,
            CORNER_LAYER, listOf(left), t
        ) ?: return false
        rightHost = createHost(
            "LmoFreeformRightCorner", leash, display, right, cornerSize, cornerSize,
            CORNER_LAYER, listOf(right), t
        ) ?: return false

        veilLayer?.let { t.hide(it) }
        iconHost?.let { t.hide(it.surface) }
        miniHost?.let { t.hide(it.surface) }
        t.apply()

        leftCorner = left
        rightCorner = right
        moveHandle = handle
        moveHandleIcon = handleIcon
        return true
    }

    private fun detach(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    private fun createColorLayer(
        name: String,
        leash: SurfaceControl,
        layer: Int,
        color: FloatArray,
        t: SurfaceControl.Transaction,
    ): SurfaceControl {
        val surface = SurfaceControl.Builder()
            .setName(name)
            .setColorLayer()
            .setParent(leash)
            .setCallsite("LmoFreeformDecor.createColorLayer")
            .build()
        layers.add(surface)
        t.setColor(surface, color).setLayer(surface, layer).show(surface)
        return surface
    }

    private fun createHost(
        name: String,
        leash: SurfaceControl,
        display: Display,
        content: View,
        width: Int,
        height: Int,
        layer: Int,
        touchTargets: List<View>,
        t: SurfaceControl.Transaction,
    ): Host? {
        val surface = SurfaceControl.Builder()
            .setName(name)
            .setContainerLayer()
            .setParent(leash)
            .setCallsite("LmoFreeformDecor.createHost")
            .build()
        val root = object : FrameLayout(context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    this@LmoFreeformDecor.window.onDecorTouched()
                }
                return super.dispatchTouchEvent(ev)
            }
        }
        root.addView(content, FrameLayout.LayoutParams(width, height))
        val wwm = WindowlessWindowManager(context.resources.configuration, surface, null)
        val viewHost = SurfaceControlViewHost(context, display, wwm, name)
        val host = Host(surface, viewHost, root, content, touchTargets) { w, h ->
            layoutParams(name, w, h)
        }
        root.viewTreeObserver.addOnComputeInternalInsetsListener(host.insetsListener)
        try {
            viewHost.setView(root, layoutParams(name, width, height))
        } catch (e: RuntimeException) {
            Slog.e(TAG, "Could not add $name", e)
            host.release(t)
            t.apply()
            return null
        }
        host.windowWidth = width
        host.windowHeight = height
        hosts.add(host)
        t.setLayer(surface, layer).setTrustedOverlay(surface, true).show(surface)
        return host
    }

    private fun layoutParams(name: String, width: Int, height: Int) =
        WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            title = name
        }

    fun contentRadius(ring: Float): Float = cornerRadius + (miniRadius - cornerRadius) * ring

    fun setContentWidth(width: Int) {
        topHost?.setSize(width, topInset)
        bottomHost?.setSize(width, bottomInset)
    }

    fun setMini(mini: Boolean, width: Int, height: Int) {
        val host = miniHost ?: return
        if (mini) host.setSize(width.coerceAtLeast(1), height.coerceAtLeast(1))
        val t = SurfaceControl.Transaction()
        if (mini) t.show(host.surface) else t.hide(host.surface)
        t.apply()
    }

    fun applyLayout(t: SurfaceControl.Transaction, layout: Layout) {
        val ring = layout.ring.coerceIn(0f, 1f)
        val radius = contentRadius(ring)
        val thickness = borderWidth + (miniRingWidth - borderWidth) * ring
        val ringPixels = thickness.roundToInt().coerceAtLeast(1)
        ringLayer?.let {
            crop.set(0, 0, layout.width + 2 * ringPixels, layout.height + 2 * ringPixels)
            t.setPosition(it, -ringPixels.toFloat(), -ringPixels.toFloat())
                .setWindowCrop(it, crop)
                .setCornerRadius(it, radius + ringPixels)
                .setAlpha(it, RING_ALPHA)
        }
        crop.set(0, 0, layout.width, layout.height)
        backdropLayer?.let {
            t.setWindowCrop(it, crop)
                .setCornerRadius(it, radius)
                .setShadowRadius(it, shadowRadius)
        }
        applyVeil(t, layout, radius)

        val bars = layout.bars.coerceIn(0f, 1f)
        topHost?.let {
            t.setPosition(it.surface, 0f, 0f)
                .setMatrix(it.surface, layout.scaleX, 0f, 0f, layout.scaleY)
                .setAlpha(it.surface, bars)
        }
        bottomHost?.let {
            t.setPosition(it.surface, 0f, layout.height - bottomInset * layout.scaleY)
                .setMatrix(it.surface, layout.scaleX, 0f, 0f, layout.scaleY)
                .setAlpha(it.surface, bars)
        }

        val cornerTop = (layout.height - cornerSize + cornerOutset).toFloat()
        leftHost?.let {
            t.setPosition(it.surface, -cornerOutset.toFloat(), cornerTop)
                .setAlpha(it.surface, layout.leftArc.coerceIn(0f, 1f))
        }
        rightHost?.let {
            t.setPosition(
                it.surface, (layout.width - cornerSize + cornerOutset).toFloat(), cornerTop
            ).setAlpha(it.surface, layout.rightArc.coerceIn(0f, 1f))
        }
        leftCorner?.ring = ring
        rightCorner?.ring = ring
    }

    private fun applyVeil(t: SurfaceControl.Transaction, layout: Layout, radius: Float) {
        val surface = veilLayer ?: return
        val icon = iconHost?.surface ?: return
        val veil = layout.veil.coerceIn(0f, 1f)
        if (veil <= 0f) {
            t.hide(surface).hide(icon)
            return
        }
        t.setWindowCrop(surface, crop)
            .setCornerRadius(surface, radius)
            .setAlpha(surface, veil * if (veilBlurEnabled) VEIL_BLUR_ALPHA else 1f)
            .setBackgroundBlurRadius(
                surface, if (veilBlurEnabled) (veilBlurRadius * veil).roundToInt() else 0
            )
            .show(surface)
        val iconScale = VEIL_ICON_START_SCALE + (1f - VEIL_ICON_START_SCALE) * veil
        val scaled = iconSize * iconScale
        t.setMatrix(icon, iconScale, 0f, 0f, iconScale)
            .setPosition(icon, (layout.width - scaled) / 2f, (layout.height - scaled) / 2f)
            .setAlpha(icon, veil)
            .show(icon)
    }

    fun setLightAppearance(light: Boolean) {
        moveHandleIcon?.imageTintList =
            ColorStateList.valueOf(if (light) LIGHT_BAR_ICON_COLOR else Color.WHITE)
    }

    fun showActionIcon(action: WindowAction?) {
        moveHandleIcon?.setImageDrawable(res.drawable(action?.icon ?: "ic_freeform_dots"))
    }

    fun showMenu(centerX: Int, top: Int, items: List<LmoFreeformMenu.Item>) {
        if (menu != null) return
        lateinit var next: LmoFreeformMenu
        next = LmoFreeformMenu(controller) {
            if (menu === next) menu = null
            moveHandle?.animate()?.alpha(1f)?.setDuration(HANDLE_FADE_MS)?.start()
        }
        if (!next.show(centerX, top, items)) return
        menu = next
        moveHandle?.animate()?.alpha(0f)?.setDuration(HANDLE_FADE_MS)?.start()
    }

    fun dismissMenu(animate: Boolean = true) {
        menu?.dismiss(animate)
    }

    fun release() {
        dismissMenu(animate = false)
        val t = SurfaceControl.Transaction()
        hosts.forEach { it.release(t) }
        layers.forEach { t.remove(it) }
        t.apply()
        hosts.clear()
        layers.clear()
        topHost = null
        bottomHost = null
        iconHost = null
        leftHost = null
        rightHost = null
        miniHost = null
        ringLayer = null
        backdropLayer = null
        veilLayer = null
        leftCorner = null
        rightCorner = null
        moveHandle = null
        moveHandleIcon = null
    }

    private fun appIcon(): Drawable? = runCatching {
        context.packageManager.getApplicationIcon(window.request.packageName)
    }.getOrNull()

    private fun appLabel(): CharSequence? = runCatching {
        val packageManager = context.packageManager
        packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(window.request.packageName, 0)
        )
    }.getOrNull()

    private fun isGestureMode(): Boolean {
        val mode = Settings.System.getString(context.contentResolver, CONTROL_MODE_SETTING)
        return !(mode.equals(CONTROL_MODE_BUTTON, ignoreCase = true) ||
                mode == LEGACY_BUTTON_MODE)
    }

    private fun isSwipeMinimizeEnabled(): Boolean =
        Settings.System.getInt(context.contentResolver, SWIPE_MINIMIZE_SETTING, 1) != 0

    private fun dpF(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics
    )

    private inner class MoveTouchListener(private val isMini: Boolean) : View.OnTouchListener {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var velocityTracker: VelocityTracker? = null
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (!window.canInteract || window.isMini != isMini) {
                reset(v)
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    dragging = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()
                    track(event)
                    v.isPressed = true
                    if (isMini) window.setMiniPressed(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    track(event)
                    if (!dragging) {
                        if (hypot(event.rawX - startX, event.rawY - startY) <= touchSlop) {
                            return true
                        }
                        dragging = true
                        startX = event.rawX
                        startY = event.rawY
                        v.isPressed = false
                        window.beginMove()
                    }
                    window.moveBy(event.rawX - startX, event.rawY - startY)
                }
                MotionEvent.ACTION_UP -> {
                    track(event)
                    val wasDragging = dragging
                    val tapped = !dragging &&
                            hypot(event.rawX - startX, event.rawY - startY) <= touchSlop
                    val tracker = velocityTracker
                    tracker?.computeCurrentVelocity(1000)
                    val velocityX = tracker?.xVelocity ?: 0f
                    val velocityY = tracker?.yVelocity ?: 0f
                    reset(v)
                    if (wasDragging) {
                        window.endMove(velocityX, velocityY)
                    } else if (tapped) {
                        v.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = dragging
                    reset(v)
                    if (wasDragging) window.endMove(0f, 0f)
                }
            }
            return true
        }

        private fun track(event: MotionEvent) {
            val tracker = velocityTracker ?: return
            val raw = MotionEvent.obtain(event)
            raw.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            tracker.addMovement(raw)
            raw.recycle()
        }

        private fun reset(v: View) {
            dragging = false
            v.isPressed = false
            velocityTracker?.recycle()
            velocityTracker = null
            if (isMini) window.setMiniPressed(false)
        }
    }

    private inner class ResizeTouchListener(
        private val anchorRight: Boolean,
    ) : View.OnTouchListener {
        private var startX = 0f
        private var startY = 0f
        private var active = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (!window.canInteract) {
                if (event.actionMasked != MotionEvent.ACTION_MOVE) active = false
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    active = true
                    window.beginResize(anchorRight)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!active) return true
                    val deltaX = if (anchorRight) startX - event.rawX else event.rawX - startX
                    if (window.resizeBy(deltaX, event.rawY - startY)) {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!active) return true
                    active = false
                    window.endResize()
                }
            }
            return true
        }
    }

    private inner class PillGestureController(private val pill: View) : View.OnTouchListener {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val swipeThreshold = max(dpF(MIN_SWIPE_DP).roundToInt(), touchSlop)
        private var startX = 0f
        private var startY = 0f
        private var activeAction: WindowAction? = null
        private var swipeUpAction = WindowAction.Close

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            if (!window.canInteract || window.isMini) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeUpAction = if (window.canMinimize && isSwipeMinimizeEnabled()) {
                        WindowAction.Minimize
                    } else {
                        WindowAction.Close
                    }
                    startX = event.rawX
                    startY = event.rawY
                    updateAction(null)
                    animatePressed(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    window.updatePillDrag(event.rawY - startY)
                    updateAction(swipeAction(event.rawX - startX, event.rawY - startY))
                }
                MotionEvent.ACTION_UP -> {
                    val deltaX = event.rawX - startX
                    val deltaY = event.rawY - startY
                    animatePressed(false)
                    when (swipeAction(deltaX, deltaY)) {
                        WindowAction.Close -> window.close(fromSwipe = true)
                        WindowAction.Minimize -> window.minimizeToRecents()
                        WindowAction.Fullscreen -> if (!window.enterFullscreen()) {
                            updateAction(null)
                            window.resetPillDrag()
                        }
                        else -> {
                            updateAction(null)
                            window.resetPillDrag()
                            if (abs(deltaX) < touchSlop && abs(deltaY) < touchSlop) {
                                v.performClick()
                            }
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    animatePressed(false)
                    updateAction(null)
                    window.resetPillDrag()
                }
            }
            return true
        }

        private fun swipeAction(deltaX: Float, deltaY: Float): WindowAction? = when {
            abs(deltaY) <= abs(deltaX) -> null
            deltaY < -swipeThreshold -> swipeUpAction
            deltaY > swipeThreshold && window.canEnterFullscreen -> WindowAction.Fullscreen
            else -> null
        }

        private fun updateAction(action: WindowAction?) {
            if (action == activeAction) return
            activeAction = action
            if (action != null) pill.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            showActionIcon(action)
        }

        private fun animatePressed(pressed: Boolean) {
            pill.animate()
                .alpha(if (pressed) 1f else 0.8f)
                .scaleX(if (pressed) 1.15f else 1f)
                .setDuration(PILL_PRESS_MS)
                .start()
        }
    }

    companion object {
        const val CORNER_RADIUS_DP = 20f
        const val MINI_RADIUS_DP = 8f
        const val MINI_RING_DP = 7f
        private const val TAG = LmoFreeformController.TAG
        private const val FREEFORM_LAYOUT = "view_freeform_shell"
        private const val BORDER_WIDTH_DP = 1f
        private const val SHADOW_RADIUS_DP = 20f
        private const val VEIL_BLUR_DP = 40f
        private const val VEIL_BLUR_ALPHA = 0.88f
        private const val VEIL_ICON_START_SCALE = 0.75f
        private const val RING_ALPHA = 0.5f
        private val RING_RGB = floatArrayOf(0.5f, 0.5f, 0.5f)
        private val LIGHT_BAR_ICON_COLOR = 0xFF2A2A2A.toInt()
        private const val RING_LAYER = -2
        private const val BACKDROP_LAYER = -1
        private const val TOP_BAR_LAYER = 99998
        private const val BOTTOM_BAR_LAYER = 99999
        private const val VEIL_LAYER = 100000
        private const val VEIL_ICON_LAYER = 100001
        private const val MINI_TOUCH_LAYER = 100002
        private const val CORNER_LAYER = 100003
        private const val HANDLE_FADE_MS = 160L
        private const val PILL_PRESS_MS = 120L
        private const val MIN_SWIPE_DP = 40f
        private const val CONTROL_MODE_SETTING = "freeform_control_mode"
        private const val SWIPE_MINIMIZE_SETTING = "freeform_swipe_minimize_to_recents"
        private const val CONTROL_MODE_BUTTON = "Button"
        private const val LEGACY_BUTTON_MODE = "0"
    }
}
