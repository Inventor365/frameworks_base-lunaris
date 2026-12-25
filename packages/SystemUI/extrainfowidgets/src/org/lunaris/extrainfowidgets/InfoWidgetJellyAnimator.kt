/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lunaris.extrainfowidgets

import android.animation.ValueAnimator
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

class InfoWidgetJellyAnimator(
    private val view: View,
    private val onTransformChanged: () -> Unit,
) {
    enum class Impulse(
        val scaleXVelocity: Float,
        val scaleYVelocity: Float,
        val translationYDpPerSec: Float,
        val scaleXStiffness: Float,
        val scaleXDamping: Float,
        val scaleYStiffness: Float,
        val scaleYDamping: Float,
        val translationYStiffness: Float,
        val translationYDamping: Float,
    ) {
        AOD_WAKE(
            scaleXVelocity = 1.95f,
            scaleYVelocity = -1.70f,
            translationYDpPerSec = -95f,
            scaleXStiffness = 310f,
            scaleXDamping = 0.38f,
            scaleYStiffness = 290f,
            scaleYDamping = 0.37f,
            translationYStiffness = 330f,
            translationYDamping = 0.42f,
        ),
        TO_SMALL(
            scaleXVelocity = 2.15f,
            scaleYVelocity = -1.90f,
            translationYDpPerSec = -115f,
            scaleXStiffness = 340f,
            scaleXDamping = 0.36f,
            scaleYStiffness = 315f,
            scaleYDamping = 0.36f,
            translationYStiffness = 350f,
            translationYDamping = 0.40f,
        ),
        TO_LARGE(
            scaleXVelocity = -1.70f,
            scaleYVelocity = 1.95f,
            translationYDpPerSec = 120f,
            scaleXStiffness = 295f,
            scaleXDamping = 0.38f,
            scaleYStiffness = 280f,
            scaleYDamping = 0.37f,
            translationYStiffness = 315f,
            translationYDamping = 0.41f,
        ),
        RINGER_SNAP(
            scaleXVelocity = 1.65f,
            scaleYVelocity = -1.40f,
            translationYDpPerSec = 0f,
            scaleXStiffness = 340f,
            scaleXDamping = 0.38f,
            scaleYStiffness = 310f,
            scaleYDamping = 0.37f,
            translationYStiffness = 350f,
            translationYDamping = 0.44f,
        ),
    }

    private val scaleXHolder = FloatValueHolder(1f)
    private val scaleYHolder = FloatValueHolder(1f)
    private val translationYHolder = FloatValueHolder(0f)

    private var scaleXSpring: SpringAnimation? = null
    private var scaleYSpring: SpringAnimation? = null
    private var translationYSpring: SpringAnimation? = null

    val scaleX: Float
        get() = scaleXHolder.value

    val scaleY: Float
        get() = scaleYHolder.value

    val translationY: Float
        get() = translationYHolder.value

    val isRunning: Boolean
        get() =
            scaleXSpring?.isRunning == true ||
                scaleYSpring?.isRunning == true ||
                translationYSpring?.isRunning == true

    private val updateListener = DynamicAnimation.OnAnimationUpdateListener { _, _, _ ->
        onTransformChanged()
    }

    private val endListener = DynamicAnimation.OnAnimationEndListener { _, canceled, _, _ ->
        if (!canceled && !isRunning) {
            if (scaleXSpring?.spring?.finalPosition == 1f) scaleXHolder.value = 1f
            if (scaleYSpring?.spring?.finalPosition == 1f) scaleYHolder.value = 1f
            if (translationYSpring?.spring?.finalPosition == 0f) translationYHolder.value = 0f
            onTransformChanged()
        }
    }

    fun pressDown() {
        if (!canAnimate()) return
        ensureSprings()
        val sx = scaleXSpring ?: return
        val sy = scaleYSpring ?: return
        val ty = translationYSpring ?: return

        sx.spring.apply {
            stiffness = PRESS_SCALE_STIFFNESS
            dampingRatio = PRESS_SCALE_DAMPING
        }
        sy.spring.apply {
            stiffness = PRESS_SCALE_STIFFNESS
            dampingRatio = PRESS_SCALE_DAMPING
        }
        ty.spring.apply {
            stiffness = PRESS_TRANSLATION_STIFFNESS
            dampingRatio = PRESS_TRANSLATION_DAMPING
        }

        sx.animateToFinalPosition(PRESSED_SCALE)
        sy.animateToFinalPosition(PRESSED_SCALE)
        if (translationYHolder.value != 0f || ty.isRunning) {
            ty.animateToFinalPosition(0f)
        }
    }

    fun release(clicked: Boolean) {
        if (!canAnimate()) {
            reset()
            return
        }
        ensureSprings()
        val sx = scaleXSpring ?: return
        val sy = scaleYSpring ?: return
        val ty = translationYSpring ?: return

        val density = view.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f

        if (clicked) {
            sx.cancel()
            sy.cancel()
            ty.cancel()

            sx.spring.apply {
                stiffness = CLICK_RELEASE_SCALE_X_STIFFNESS
                dampingRatio = CLICK_RELEASE_SCALE_X_DAMPING
            }
            sy.spring.apply {
                stiffness = CLICK_RELEASE_SCALE_Y_STIFFNESS
                dampingRatio = CLICK_RELEASE_SCALE_Y_DAMPING
            }
            ty.spring.apply {
                stiffness = CLICK_RELEASE_TRANSLATION_STIFFNESS
                dampingRatio = CLICK_RELEASE_TRANSLATION_DAMPING
            }

            sx.setStartValue(scaleXHolder.value)
            sy.setStartValue(scaleYHolder.value)
            ty.setStartValue(translationYHolder.value)

            sx.setStartVelocity(CLICK_RELEASE_SCALE_X_VELOCITY)
            sy.setStartVelocity(CLICK_RELEASE_SCALE_Y_VELOCITY)
            ty.setStartVelocity(CLICK_RELEASE_TRANSLATION_DP_PER_SEC * density)
        } else {
            sx.spring.apply {
                stiffness = CANCEL_RELEASE_SCALE_STIFFNESS
                dampingRatio = CANCEL_RELEASE_SCALE_DAMPING
            }
            sy.spring.apply {
                stiffness = CANCEL_RELEASE_SCALE_STIFFNESS
                dampingRatio = CANCEL_RELEASE_SCALE_DAMPING
            }
            ty.spring.apply {
                stiffness = CANCEL_RELEASE_TRANSLATION_STIFFNESS
                dampingRatio = CANCEL_RELEASE_TRANSLATION_DAMPING
            }
        }

        sx.animateToFinalPosition(1f)
        sy.animateToFinalPosition(1f)
        if (clicked || translationYHolder.value != 0f || ty.isRunning) {
            ty.animateToFinalPosition(0f)
        }
    }

    fun play(impulse: Impulse) {
        if (!canAnimate()) return
        ensureSprings()
        val sx = scaleXSpring ?: return
        val sy = scaleYSpring ?: return
        val ty = translationYSpring ?: return

        sx.cancel()
        sy.cancel()
        ty.cancel()

        val density = view.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f

        sx.spring.apply {
            stiffness = impulse.scaleXStiffness
            dampingRatio = impulse.scaleXDamping
        }
        sy.spring.apply {
            stiffness = impulse.scaleYStiffness
            dampingRatio = impulse.scaleYDamping
        }
        ty.spring.apply {
            stiffness = impulse.translationYStiffness
            dampingRatio = impulse.translationYDamping
        }

        scaleXHolder.value = 1f
        scaleYHolder.value = 1f
        translationYHolder.value = 0f

        sx.setStartValue(1f)
        sy.setStartValue(1f)
        ty.setStartValue(0f)

        sx.setStartVelocity(impulse.scaleXVelocity)
        sy.setStartVelocity(impulse.scaleYVelocity)
        ty.setStartVelocity(impulse.translationYDpPerSec * density)

        onTransformChanged()

        sx.animateToFinalPosition(1f)
        sy.animateToFinalPosition(1f)
        if (impulse.translationYDpPerSec != 0f) {
            ty.animateToFinalPosition(0f)
        }
    }

    fun reset() {
        val hadState =
            isRunning ||
                scaleXHolder.value != 1f ||
                scaleYHolder.value != 1f ||
                translationYHolder.value != 0f
        scaleXSpring?.cancel()
        scaleYSpring?.cancel()
        translationYSpring?.cancel()
        scaleXHolder.value = 1f
        scaleYHolder.value = 1f
        translationYHolder.value = 0f
        if (hadState) onTransformChanged()
    }

    private fun canAnimate(): Boolean =
        ValueAnimator.areAnimatorsEnabled() &&
            view.isAttachedToWindow &&
            view.isShown &&
            view.windowVisibility == View.VISIBLE &&
            view.width > 0 &&
            view.height > 0

    private fun ensureSprings() {
        if (scaleXSpring != null) return
        scaleXSpring =
            SpringAnimation(scaleXHolder).apply {
                spring = SpringForce(1f)
                minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
                addUpdateListener(updateListener)
                addEndListener(endListener)
            }
        scaleYSpring =
            SpringAnimation(scaleYHolder).apply {
                spring = SpringForce(1f)
                minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
                addUpdateListener(updateListener)
                addEndListener(endListener)
            }
        translationYSpring =
            SpringAnimation(translationYHolder).apply {
                spring = SpringForce(0f)
                minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS
                addUpdateListener(updateListener)
                addEndListener(endListener)
            }
    }

    companion object {
        const val AOD_WAKE_THRESHOLD = 0.45f
        const val SWITCH_TRIGGER_PROGRESS = 0.62f

        private const val PRESSED_SCALE = 0.93f
        private const val PRESS_SCALE_STIFFNESS = 620f
        private const val PRESS_SCALE_DAMPING = 0.72f
        private const val PRESS_TRANSLATION_STIFFNESS = 420f
        private const val PRESS_TRANSLATION_DAMPING = 0.75f

        private const val CLICK_RELEASE_SCALE_X_STIFFNESS = 340f
        private const val CLICK_RELEASE_SCALE_X_DAMPING = 0.38f
        private const val CLICK_RELEASE_SCALE_Y_STIFFNESS = 290f
        private const val CLICK_RELEASE_SCALE_Y_DAMPING = 0.36f
        private const val CLICK_RELEASE_TRANSLATION_STIFFNESS = 340f
        private const val CLICK_RELEASE_TRANSLATION_DAMPING = 0.42f
        private const val CLICK_RELEASE_SCALE_X_VELOCITY = 1.85f
        private const val CLICK_RELEASE_SCALE_Y_VELOCITY = -0.85f
        private const val CLICK_RELEASE_TRANSLATION_DP_PER_SEC = -45f

        private const val CANCEL_RELEASE_SCALE_STIFFNESS = 380f
        private const val CANCEL_RELEASE_SCALE_DAMPING = 0.52f
        private const val CANCEL_RELEASE_TRANSLATION_STIFFNESS = 380f
        private const val CANCEL_RELEASE_TRANSLATION_DAMPING = 0.58f
    }
}
