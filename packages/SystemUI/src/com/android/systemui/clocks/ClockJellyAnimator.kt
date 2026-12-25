/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.clocks

import android.animation.ValueAnimator
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

internal class ClockJellyAnimator {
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
            scaleXVelocity = 1.83f,
            scaleYVelocity = -1.57f,
            translationYDpPerSec = -93.5f,
            scaleXStiffness = 300f,
            scaleXDamping = 0.38f,
            scaleYStiffness = 280f,
            scaleYDamping = 0.37f,
            translationYStiffness = 320f,
            translationYDamping = 0.42f,
        ),
        TO_SMALL(
            scaleXVelocity = 2.00f,
            scaleYVelocity = -1.79f,
            translationYDpPerSec = -115f,
            scaleXStiffness = 340f,
            scaleXDamping = 0.36f,
            scaleYStiffness = 315f,
            scaleYDamping = 0.36f,
            translationYStiffness = 350f,
            translationYDamping = 0.40f,
        ),
        TO_LARGE(
            scaleXVelocity = -1.57f,
            scaleYVelocity = 1.79f,
            translationYDpPerSec = 119f,
            scaleXStiffness = 290f,
            scaleXDamping = 0.38f,
            scaleYStiffness = 275f,
            scaleYDamping = 0.37f,
            translationYStiffness = 310f,
            translationYDamping = 0.41f,
        ),
    }

    private val scaleXHolder = FloatValueHolder(1f)
    private val scaleYHolder = FloatValueHolder(1f)
    private val translationYHolder = FloatValueHolder(0f)

    private var scaleXSpring: SpringAnimation? = null
    private var scaleYSpring: SpringAnimation? = null
    private var translationYSpring: SpringAnimation? = null

    private var activeTarget: View? = null
    private var targetResolver: (() -> View?)? = null
    private var pivotX = 0f
    private var pivotY = 0f
    private val boundsRect = RectF()
    private val childRect = RectF()

    val isRunning: Boolean
        get() = scaleXSpring?.isRunning == true ||
            scaleYSpring?.isRunning == true ||
            translationYSpring?.isRunning == true

    private val updateListener = DynamicAnimation.OnAnimationUpdateListener { _, _, _ ->
        applyCurrentTransform()
    }

    private val endListener = DynamicAnimation.OnAnimationEndListener { _, canceled, _, _ ->
        if (!canceled && !isRunning) {
            scaleXHolder.value = 1f
            scaleYHolder.value = 1f
            translationYHolder.value = 0f
            clearView(activeTarget)
            activeTarget = null
            targetResolver = null
        }
    }

    fun play(
        pivotContainer: View,
        pivotContent: ViewGroup,
        impulse: Impulse,
        resolveTarget: () -> View? = { pivotContainer },
    ) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        if (!pivotContainer.isAttachedToWindow || pivotContainer.width <= 0 || pivotContainer.height <= 0) return

        ensureSprings()
        val sx = scaleXSpring ?: return
        val sy = scaleYSpring ?: return
        val ty = translationYSpring ?: return

        sx.cancel()
        sy.cancel()
        ty.cancel()
        clearView(activeTarget)

        targetResolver = resolveTarget
        resolvePivot(pivotContainer, pivotContent)

        val density = pivotContainer.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f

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

        applyCurrentTransform()

        sx.animateToFinalPosition(1f)
        sy.animateToFinalPosition(1f)
        ty.animateToFinalPosition(0f)
    }

    fun syncTarget() {
        if (!isRunning) return
        applyCurrentTransform()
    }

    fun translationYOffset(view: View): Float =
        if (activeTarget === view) translationYHolder.value else 0f

    fun reset() {
        scaleXSpring?.cancel()
        scaleYSpring?.cancel()
        translationYSpring?.cancel()
        scaleXHolder.value = 1f
        scaleYHolder.value = 1f
        translationYHolder.value = 0f
        clearView(activeTarget)
        activeTarget = null
        targetResolver = null
    }

    private fun applyCurrentTransform() {
        val next = targetResolver?.invoke()
        if (activeTarget !== next) {
            clearView(activeTarget)
            activeTarget = next
        }
        val view = next ?: return
        view.pivotX = pivotX
        view.pivotY = pivotY
        view.scaleX = scaleXHolder.value
        view.scaleY = scaleYHolder.value
        view.translationY = translationYHolder.value
    }

    private fun clearView(view: View?) {
        view ?: return
        view.scaleX = 1f
        view.scaleY = 1f
        view.translationY = 0f
    }

    private fun resolvePivot(container: View, content: ViewGroup) {
        boundsRect.setEmpty()
        for (index in 0 until content.childCount) {
            val child = content.getChildAt(index)
            if (child.visibility != View.VISIBLE || child.alpha <= 0f ||
                child.width <= 0 || child.height <= 0) continue
            childRect.set(0f, 0f, child.width.toFloat(), child.height.toFloat())
            child.matrix.mapRect(childRect)
            childRect.offset(child.left.toFloat(), child.top.toFloat())
            if (boundsRect.isEmpty) boundsRect.set(childRect) else boundsRect.union(childRect)
        }
        if (!boundsRect.isEmpty) {
            content.matrix.mapRect(boundsRect)
            boundsRect.offset(content.left.toFloat(), content.top.toFloat())
            pivotX = boundsRect.centerX().coerceIn(0f, container.width.toFloat())
            pivotY = boundsRect.centerY().coerceIn(0f, container.height.toFloat())
        } else {
            pivotX = container.width / 2f
            pivotY = container.height / 2f
        }
    }

    private fun ensureSprings() {
        if (scaleXSpring != null) return
        scaleXSpring = SpringAnimation(scaleXHolder).apply {
            spring = SpringForce(1f)
            minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
            addUpdateListener(updateListener)
            addEndListener(endListener)
        }
        scaleYSpring = SpringAnimation(scaleYHolder).apply {
            spring = SpringForce(1f)
            minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
            addUpdateListener(updateListener)
            addEndListener(endListener)
        }
        translationYSpring = SpringAnimation(translationYHolder).apply {
            spring = SpringForce(0f)
            minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS
            addUpdateListener(updateListener)
            addEndListener(endListener)
        }
    }

    companion object {
        const val AOD_WAKE_THRESHOLD = 0.45f
        const val SWITCH_TRIGGER_PROGRESS = 0.62f
    }
}
