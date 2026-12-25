package com.android.systemui.keyguard.ui.binder

import android.annotation.SuppressLint
import android.graphics.PointF
import android.os.VibrationEffect
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.keyguard.logging.KeyguardQuickAffordancesLogger
import com.android.systemui.Flags
import com.android.systemui.animation.Expandable
import com.android.systemui.keyguard.ui.viewmodel.KeyguardQuickAffordanceHapticViewModel
import com.android.systemui.keyguard.ui.viewmodel.KeyguardQuickAffordanceViewModel
import com.android.systemui.plugins.FalsingManager
import com.android.systemui.res.R
import com.android.systemui.statusbar.VibratorHelper
import kotlin.math.hypot
import kotlin.math.tanh

class KeyguardQuickAffordanceSwipeTouchListener(
    private val view: View,
    private var viewModel: KeyguardQuickAffordanceViewModel,
    private val hapticsViewModel: KeyguardQuickAffordanceHapticViewModel,
    private val messageDisplayer: (Int) -> Unit,
    private val vibratorHelper: VibratorHelper?,
    private val falsingManager: FalsingManager?,
    private val logger: KeyguardQuickAffordancesLogger,
) : View.OnTouchListener {

    private val density = view.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private val longPressDurationMs =
        if (android.companion.virtualdevice.flags.Flags.viewconfigurationApis())
            ViewConfiguration.get(view.context).longPressTimeoutMillis.toLong()
        else ViewConfiguration.getLongPressTimeout().toLong()

    private val maxDragPx = MAX_DRAG_DP * density
    private val activationThresholdPx = ACTIVATION_THRESHOLD_DP * density
    private val disarmThresholdPx = DISARM_THRESHOLD_DP * density
    private val minFlingDistPx = MIN_FLING_DIST_DP * density
    private val minFlingVelocityPx = MIN_FLING_VELOCITY_DP_PER_SEC * density
    private val maxReleaseVelocityPx = MAX_RELEASE_VELOCITY_DP_PER_SEC * density

    private val downDisplayCoords = PointF()
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastMoveTimeMs = 0L
    private var velocityX = 0f
    private var velocityY = 0f

    private var isDragging = false
    private var hasDraggedBeyondSlop = false
    private var isArmed = false
    private var longPressTriggered = false
    private var lastProgress = 0f
    private var lastAxisBias = 0f

    private val translationXSpring =
        SpringAnimation(view, DynamicAnimation.TRANSLATION_X, 0f).apply {
            spring = SpringForce(0f)
        }
    private val translationYSpring =
        SpringAnimation(view, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring = SpringForce(0f)
        }
    private val scaleXSpring =
        SpringAnimation(view, DynamicAnimation.SCALE_X, 1f).apply {
            spring = SpringForce(1f)
        }
    private val scaleYSpring =
        SpringAnimation(view, DynamicAnimation.SCALE_Y, 1f).apply {
            spring = SpringForce(1f)
        }
    private val rotationSpring =
        SpringAnimation(view, DynamicAnimation.ROTATION, 0f).apply {
            spring = SpringForce(0f)
        }

    private val thresholdTickEffect: VibrationEffect? by lazy {
        val helper = vibratorHelper ?: return@lazy null
        if (helper.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.4f, 0)
                .compose()
        } else {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        }
    }

    private val longPressRunnable = Runnable {
        if (!isDragging || hasDraggedBeyondSlop || longPressTriggered || viewModel.useSwipe) {
            return@Runnable
        }
        longPressTriggered = true
        springBackWithJellyBounce(0f, 0f, extraCompression = HOLD_RELEASE_COMPRESSION_IMPULSE)
        if (falsingManager?.isFalseLongTap(FalsingManager.MODERATE_PENALTY) != true) {
            triggerAffordance()
        }
    }

    val isAnimatingOrDragging: Boolean
        get() =
            isDragging ||
                translationXSpring.isRunning ||
                translationYSpring.isRunning ||
                scaleXSpring.isRunning ||
                scaleYSpring.isRunning ||
                rotationSpring.isRunning

    fun updateViewModel(newViewModel: KeyguardQuickAffordanceViewModel) {
        if (viewModel.useSwipe != newViewModel.useSwipe) {
            view.removeCallbacks(longPressRunnable)
            longPressTriggered = false
        }
        viewModel = newViewModel
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (viewModel.configKey == null) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onActionDown(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                if (longPressTriggered) return true
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return false
                onActionMove(event, pointerIndex)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (!isDragging) return false
                val liftedIndex = event.actionIndex
                if (event.getPointerId(liftedIndex) == activePointerId) {
                    onActionUp(event, liftedIndex)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging) return false
                val pointerIndex = event.findPointerIndex(activePointerId).coerceAtLeast(0)
                onActionUp(event, pointerIndex)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                onActionCancel()
                return true
            }
            else -> return false
        }
    }

    private fun onActionDown(event: MotionEvent) {
        view.removeCallbacks(longPressRunnable)
        activePointerId = event.getPointerId(0)
        isDragging = true
        hasDraggedBeyondSlop = false
        isArmed = false
        longPressTriggered = false
        lastProgress = 0f
        lastAxisBias = 0f
        velocityX = 0f
        velocityY = 0f

        val rawX = event.getRawX(0)
        val rawY = event.getRawY(0)
        downDisplayCoords.set(rawX, rawY)
        lastRawX = rawX
        lastRawY = rawY
        lastMoveTimeMs = event.eventTime

        view.animate().cancel()
        if (view.width > 0 && view.height > 0) {
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
        }

        (view.parent as? ViewGroup)?.let { parent ->
            parent.requestDisallowInterceptTouchEvent(true)
            if (parent.clipChildren) {
                parent.clipChildren = false
            }
        }

        if (viewModel.useSwipe || isUsingAccurateTool(event, 0)) {
            configureDragSprings()
            scaleXSpring.animateToFinalPosition(TOUCH_DOWN_SCALE)
            scaleYSpring.animateToFinalPosition(TOUCH_DOWN_SCALE)
        } else {
            configureHoldSprings()
            scaleXSpring.animateToFinalPosition(HOLD_PRESSED_SCALE)
            scaleYSpring.animateToFinalPosition(HOLD_PRESSED_SCALE)
            view.postDelayed(longPressRunnable, longPressDurationMs)
        }
    }

    private fun onActionMove(event: MotionEvent, pointerIndex: Int) {
        val rawX = event.getRawX(pointerIndex)
        val rawY = event.getRawY(pointerIndex)
        val dtMs = event.eventTime - lastMoveTimeMs
        if (dtMs > 0L) {
            val dtSec = dtMs / 1000f
            val instVx = (rawX - lastRawX) / dtSec
            val instVy = (rawY - lastRawY) / dtSec
            velocityX = velocityX * 0.4f + instVx * 0.6f
            velocityY = velocityY * 0.4f + instVy * 0.6f
            lastRawX = rawX
            lastRawY = rawY
            lastMoveTimeMs = event.eventTime
        }

        val rawDx = rawX - downDisplayCoords.x
        val rawDy = rawY - downDisplayCoords.y
        val rawDist = hypot(rawDx, rawDy)

        if (!hasDraggedBeyondSlop && rawDist > touchSlop) {
            hasDraggedBeyondSlop = true
            if (!viewModel.useSwipe) {
                view.removeCallbacks(longPressRunnable)
                configureDragSprings()
            }
        }

        if (rawDist <= 0.001f) {
            return
        }

        val normDx = rawDx / rawDist
        val normDy = rawDy / rawDist

        val dampedDist =
            maxDragPx * tanh((rawDist / (maxDragPx * RUBBER_BAND_FACTOR)).toDouble()).toFloat()
        val targetTx = normDx * dampedDist
        val targetTy = normDy * dampedDist

        val progress = (dampedDist / maxDragPx).coerceIn(0f, 1f)
        val axisBias = (normDx * normDx) - (normDy * normDy)

        lastProgress = progress
        lastAxisBias = axisBias

        translationXSpring.animateToFinalPosition(targetTx)
        translationYSpring.animateToFinalPosition(targetTy)

        if (!viewModel.useSwipe && !hasDraggedBeyondSlop) {
            return
        }

        if (viewModel.useSwipe) {
            if (!isArmed && rawDist >= activationThresholdPx) {
                isArmed = true
                playThresholdTickHaptic()
            } else if (isArmed && rawDist < disarmThresholdPx) {
                isArmed = false
            }
        }

        val armedBoost = if (viewModel.useSwipe && isArmed) ARMED_SCALE_BOOST else 0f
        val plumpScale = TOUCH_DOWN_BASE_SCALE + (progress * PLUMP_GROWTH) + armedBoost
        val stretchDelta = progress * MAX_JELLY_STRETCH

        val targetScaleX =
            (plumpScale + axisBias * stretchDelta).coerceIn(MIN_SQUISH_SCALE, MAX_STRETCH_SCALE)
        val targetScaleY =
            (plumpScale - axisBias * stretchDelta).coerceIn(MIN_SQUISH_SCALE, MAX_STRETCH_SCALE)
        val targetRotation =
            (normDx * MAX_TILT_DEGREES * progress).coerceIn(-MAX_TILT_DEGREES, MAX_TILT_DEGREES)

        scaleXSpring.animateToFinalPosition(targetScaleX)
        scaleYSpring.animateToFinalPosition(targetScaleY)
        rotationSpring.animateToFinalPosition(targetRotation)
    }

    private fun onActionUp(event: MotionEvent, pointerIndex: Int) {
        view.removeCallbacks(longPressRunnable)

        val wasLongPressTriggered = longPressTriggered
        longPressTriggered = false

        val rawX = event.getRawX(pointerIndex)
        val rawY = event.getRawY(pointerIndex)
        val dtMs = event.eventTime - lastMoveTimeMs
        if (dtMs in 1..VELOCITY_STALE_MS && (rawX != lastRawX || rawY != lastRawY)) {
            val dtSec = dtMs / 1000f
            val instVx = (rawX - lastRawX) / dtSec
            val instVy = (rawY - lastRawY) / dtSec
            velocityX = velocityX * 0.4f + instVx * 0.6f
            velocityY = velocityY * 0.4f + instVy * 0.6f
            lastMoveTimeMs = event.eventTime
        }
        val isVelocityFresh = (event.eventTime - lastMoveTimeMs) <= VELOCITY_STALE_MS
        val vx = if (isVelocityFresh) velocityX else 0f
        val vy = if (isVelocityFresh) velocityY else 0f
        val flingSpeed = hypot(vx, vy)

        val rawDx = rawX - downDisplayCoords.x
        val rawDy = rawY - downDisplayCoords.y
        val rawDist = hypot(rawDx, rawDy)

        val reachedThreshold = isArmed || rawDist >= activationThresholdPx
        val wasDragged = hasDraggedBeyondSlop
        val isQuickFlick = rawDist >= minFlingDistPx && flingSpeed >= minFlingVelocityPx

        activePointerId = MotionEvent.INVALID_POINTER_ID
        isDragging = false
        isArmed = false
        view.parent?.requestDisallowInterceptTouchEvent(false)

        if (wasLongPressTriggered) {
            return
        }

        if (viewModel.useSwipe) {
            if (reachedThreshold || isQuickFlick) {
                springBackWithJellyBounce(vx, vy)
                if (falsingManager?.isProximityNear() != true) {
                    triggerAffordance()
                }
            } else if (!wasDragged) {
                if (isUsingAccurateTool(event, pointerIndex)) {
                    springBackWithJellyBounce(0f, 0f)
                    if (falsingManager?.isFalseTap(FalsingManager.NO_PENALTY) == false) {
                        triggerAffordance()
                    }
                } else {
                    playTapHintWobble()
                    messageDisplayer.invoke(R.string.keyguard_affordance_swipe_hint)
                    hapticsViewModel.onQuickAffordanceClick()
                    logger.logQuickAffordanceTapped(viewModel.configKey)
                }
            } else {
                springBackWithJellyBounce(vx, vy)
            }
        } else {
            if (!wasDragged) {
                if (isUsingAccurateTool(event, pointerIndex)) {
                    springBackWithJellyBounce(0f, 0f)
                    if (falsingManager?.isFalseTap(FalsingManager.NO_PENALTY) == false) {
                        triggerAffordance()
                    }
                } else {
                    playTapHintWobble()
                    messageDisplayer.invoke(R.string.keyguard_affordance_press_too_short)
                    hapticsViewModel.onQuickAffordanceClick()
                    logger.logQuickAffordanceTapped(viewModel.configKey)
                }
            } else {
                springBackWithJellyBounce(vx, vy)
            }
        }
    }

    private fun onActionCancel() {
        view.removeCallbacks(longPressRunnable)
        activePointerId = MotionEvent.INVALID_POINTER_ID
        isDragging = false
        isArmed = false
        longPressTriggered = false
        view.parent?.requestDisallowInterceptTouchEvent(false)
        springBackWithJellyBounce(0f, 0f)
    }

    private fun triggerAffordance() {
        val configKey = viewModel.configKey ?: return
        hapticsViewModel.onQuickAffordanceLongPress(viewModel.isActivated)
        viewModel.onClicked(
            KeyguardQuickAffordanceViewModel.OnClickedParameters(
                configKey = configKey,
                expandable = Expandable.fromView(view),
                slotId = viewModel.slotId,
            )
        )
    }

    private fun configureDragSprings() {
        translationXSpring.spring.apply {
            stiffness = DRAG_TRANSLATION_STIFFNESS
            dampingRatio = DRAG_TRANSLATION_DAMPING
        }
        translationYSpring.spring.apply {
            stiffness = DRAG_TRANSLATION_STIFFNESS
            dampingRatio = DRAG_TRANSLATION_DAMPING
        }
        scaleXSpring.spring.apply {
            stiffness = DRAG_SCALE_STIFFNESS
            dampingRatio = DRAG_SCALE_DAMPING
        }
        scaleYSpring.spring.apply {
            stiffness = DRAG_SCALE_STIFFNESS
            dampingRatio = DRAG_SCALE_DAMPING
        }
        rotationSpring.spring.apply {
            stiffness = DRAG_ROTATION_STIFFNESS
            dampingRatio = DRAG_ROTATION_DAMPING
        }
    }

    private fun configureHoldSprings() {
        translationXSpring.spring.apply {
            stiffness = DRAG_TRANSLATION_STIFFNESS
            dampingRatio = DRAG_TRANSLATION_DAMPING
        }
        translationYSpring.spring.apply {
            stiffness = DRAG_TRANSLATION_STIFFNESS
            dampingRatio = DRAG_TRANSLATION_DAMPING
        }
        scaleXSpring.spring.apply {
            stiffness = HOLD_SCALE_STIFFNESS
            dampingRatio = HOLD_SCALE_DAMPING
        }
        scaleYSpring.spring.apply {
            stiffness = HOLD_SCALE_STIFFNESS
            dampingRatio = HOLD_SCALE_DAMPING
        }
        rotationSpring.spring.apply {
            stiffness = DRAG_ROTATION_STIFFNESS
            dampingRatio = DRAG_ROTATION_DAMPING
        }
    }

    private fun springBackWithJellyBounce(
        releaseVx: Float,
        releaseVy: Float,
        extraCompression: Float = 0f,
    ) {
        val clampedVx =
            (releaseVx * RELEASE_VELOCITY_SCALE).coerceIn(-maxReleaseVelocityPx, maxReleaseVelocityPx)
        val clampedVy =
            (releaseVy * RELEASE_VELOCITY_SCALE).coerceIn(-maxReleaseVelocityPx, maxReleaseVelocityPx)

        translationXSpring.spring.apply {
            stiffness = RETURN_TRANSLATION_STIFFNESS
            dampingRatio = RETURN_TRANSLATION_DAMPING
        }
        translationYSpring.spring.apply {
            stiffness = RETURN_TRANSLATION_STIFFNESS
            dampingRatio = RETURN_TRANSLATION_DAMPING
        }
        scaleXSpring.spring.apply {
            stiffness = RETURN_SCALE_STIFFNESS
            dampingRatio = RETURN_SCALE_DAMPING
        }
        scaleYSpring.spring.apply {
            stiffness = RETURN_SCALE_STIFFNESS
            dampingRatio = RETURN_SCALE_DAMPING
        }
        rotationSpring.spring.apply {
            stiffness = RETURN_ROTATION_STIFFNESS
            dampingRatio = RETURN_ROTATION_DAMPING
        }

        val directionalImpulse = lastProgress * SQUISH_DIRECTIONAL_IMPULSE
        val compressionImpulse = (lastProgress * SQUISH_COMPRESSION_IMPULSE) + extraCompression
        scaleXSpring.setStartVelocity(-lastAxisBias * directionalImpulse - compressionImpulse)
        scaleYSpring.setStartVelocity(lastAxisBias * directionalImpulse - compressionImpulse)

        translationXSpring.setStartVelocity(clampedVx)
        translationYSpring.setStartVelocity(clampedVy)

        translationXSpring.animateToFinalPosition(0f)
        translationYSpring.animateToFinalPosition(0f)
        scaleXSpring.animateToFinalPosition(1f)
        scaleYSpring.animateToFinalPosition(1f)
        rotationSpring.animateToFinalPosition(0f)
    }

    private fun playTapHintWobble() {
        translationXSpring.spring.apply {
            stiffness = RETURN_TRANSLATION_STIFFNESS
            dampingRatio = RETURN_TRANSLATION_DAMPING
        }
        translationYSpring.spring.apply {
            stiffness = RETURN_TRANSLATION_STIFFNESS
            dampingRatio = RETURN_TRANSLATION_DAMPING
        }
        scaleXSpring.spring.apply {
            stiffness = RETURN_SCALE_STIFFNESS
            dampingRatio = TAP_WOBBLE_SCALE_DAMPING
        }
        scaleYSpring.spring.apply {
            stiffness = RETURN_SCALE_STIFFNESS
            dampingRatio = TAP_WOBBLE_SCALE_DAMPING
        }
        rotationSpring.spring.apply {
            stiffness = RETURN_ROTATION_STIFFNESS
            dampingRatio = RETURN_ROTATION_DAMPING
        }

        if (view.scaleX > PARTIAL_HOLD_WOBBLE_THRESHOLD) {
            scaleXSpring.setStartVelocity(-PARTIAL_HOLD_SQUISH_X_VELOCITY)
            scaleYSpring.setStartVelocity(-PARTIAL_HOLD_SQUISH_Y_VELOCITY)
        } else {
            scaleXSpring.setStartVelocity(TAP_WOBBLE_SCALE_VELOCITY)
            scaleYSpring.setStartVelocity(-TAP_WOBBLE_SCALE_VELOCITY)
        }
        translationXSpring.setStartVelocity(TAP_WOBBLE_TRANSLATION_DP_PER_SEC * density)

        translationXSpring.animateToFinalPosition(0f)
        translationYSpring.animateToFinalPosition(0f)
        scaleXSpring.animateToFinalPosition(1f)
        scaleYSpring.animateToFinalPosition(1f)
        rotationSpring.animateToFinalPosition(0f)
    }

    private fun playThresholdTickHaptic() {
        val effect = thresholdTickEffect ?: return
        vibratorHelper?.vibrate(effect)
    }

    fun reset() {
        view.removeCallbacks(longPressRunnable)
        activePointerId = MotionEvent.INVALID_POINTER_ID
        isDragging = false
        hasDraggedBeyondSlop = false
        isArmed = false
        longPressTriggered = false
        lastProgress = 0f
        lastAxisBias = 0f
        velocityX = 0f
        velocityY = 0f
        view.parent?.requestDisallowInterceptTouchEvent(false)

        translationXSpring.cancel()
        translationYSpring.cancel()
        scaleXSpring.cancel()
        scaleYSpring.cancel()
        rotationSpring.cancel()

        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotation = 0f
    }

    companion object {
        private const val MAX_DRAG_DP = 38f
        private const val ACTIVATION_THRESHOLD_DP = 44f
        private const val DISARM_THRESHOLD_DP = 34f
        private const val MIN_FLING_DIST_DP = 24f
        private const val MIN_FLING_VELOCITY_DP_PER_SEC = 550f
        private const val MAX_RELEASE_VELOCITY_DP_PER_SEC = 1800f
        private const val VELOCITY_STALE_MS = 60L

        private const val RUBBER_BAND_FACTOR = 1.35f
        private const val TOUCH_DOWN_SCALE = 1.07f
        private const val TOUCH_DOWN_BASE_SCALE = 1.04f
        private const val HOLD_PRESSED_SCALE = 1.42f
        private const val HOLD_SCALE_STIFFNESS = 90f
        private const val HOLD_SCALE_DAMPING = 0.85f
        private const val HOLD_RELEASE_COMPRESSION_IMPULSE = 0.8f
        private const val PLUMP_GROWTH = 0.08f
        private const val ARMED_SCALE_BOOST = 0.06f
        private const val MAX_JELLY_STRETCH = 0.24f
        private const val MIN_SQUISH_SCALE = 0.78f
        private const val MAX_STRETCH_SCALE = 1.38f
        private const val MAX_TILT_DEGREES = 6f

        private const val DRAG_TRANSLATION_STIFFNESS = 950f
        private const val DRAG_TRANSLATION_DAMPING = 0.72f
        private const val DRAG_SCALE_STIFFNESS = 480f
        private const val DRAG_SCALE_DAMPING = 0.56f
        private const val DRAG_ROTATION_STIFFNESS = 380f
        private const val DRAG_ROTATION_DAMPING = 0.58f

        private const val RETURN_TRANSLATION_STIFFNESS = 360f
        private const val RETURN_TRANSLATION_DAMPING = 0.44f
        private const val RETURN_SCALE_STIFFNESS = 300f
        private const val RETURN_SCALE_DAMPING = 0.38f
        private const val RETURN_ROTATION_STIFFNESS = 280f
        private const val RETURN_ROTATION_DAMPING = 0.40f

        private const val RELEASE_VELOCITY_SCALE = 0.22f
        private const val SQUISH_DIRECTIONAL_IMPULSE = 3.2f
        private const val SQUISH_COMPRESSION_IMPULSE = 1.1f

        private const val TAP_WOBBLE_SCALE_DAMPING = 0.36f
        private const val TAP_WOBBLE_SCALE_VELOCITY = 2.4f
        private const val TAP_WOBBLE_TRANSLATION_DP_PER_SEC = 180f
        private const val PARTIAL_HOLD_WOBBLE_THRESHOLD = 1.15f
        private const val PARTIAL_HOLD_SQUISH_X_VELOCITY = 1.6f
        private const val PARTIAL_HOLD_SQUISH_Y_VELOCITY = 2.8f

        private fun isUsingAccurateTool(event: MotionEvent, pointerIndex: Int = 0): Boolean {
            return if (Flags.nonTouchscreenDevicesBypassFalsing()) {
                event.device?.supportsSource(InputDevice.SOURCE_TOUCHSCREEN) == false
            } else {
                when (event.getToolType(pointerIndex)) {
                    MotionEvent.TOOL_TYPE_STYLUS -> true
                    MotionEvent.TOOL_TYPE_MOUSE -> true
                    else -> false
                }
            }
        }
    }
}
