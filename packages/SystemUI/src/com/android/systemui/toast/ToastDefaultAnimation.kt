/*
 * Copyright (C) 2021 The Android Open Source Project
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

package com.android.systemui.toast

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import com.android.internal.policy.JellyEnterAnimation

class ToastDefaultAnimation {
    /**
     * sum of the in and out animation durations cannot exceed
     * [com.android.server.policy.PhoneWindowManager.TOAST_WINDOW_ANIM_BUFFER] to prevent the toast
     * window from being removed before animations are completed
     */
    companion object {
        private const val IN_DURATION_MS = 350L
        private const val IN_DURATION_SEC = IN_DURATION_MS / 1000f
        private const val ALPHA_INV_DURATION_SEC = 1f / 0.065f
        private const val CONTENT_ALPHA_DELAY_SEC = 0.016f
        private const val CONTENT_ALPHA_INV_DURATION_SEC = 1f / 0.140f

        private const val START_SCALE_X = 0.84f
        private const val VELOCITY_SCALE_X = 2.20f
        private const val STIFFNESS_SCALE_X = 620.0
        private const val DAMPING_SCALE_X = 0.38

        private const val START_SCALE_Y = 0.78f
        private const val VELOCITY_SCALE_Y = 0.25f
        private const val STIFFNESS_SCALE_Y = 470.0
        private const val DAMPING_SCALE_Y = 0.36

        private const val START_TRANSLATION_Y_DP = 12f
        private const val VELOCITY_TRANSLATION_Y_DP = -55f
        private const val STIFFNESS_TRANSLATION_Y = 520.0
        private const val DAMPING_TRANSLATION_Y = 0.44

        private val LINEAR_INTERP = LinearInterpolator()
        private val OUT_SCALE_INTERP = PathInterpolator(0.3f, 0f, 1f, 1f)

        private val W0_X = kotlin.math.sqrt(STIFFNESS_SCALE_X)
        private val DECAY_X = -DAMPING_SCALE_X * W0_X
        private val OMEGA_D_X = W0_X * kotlin.math.sqrt(1.0 - DAMPING_SCALE_X * DAMPING_SCALE_X)
        private val COEF_A_X = START_SCALE_X - 1.0
        private val COEF_B_X = (VELOCITY_SCALE_X - DECAY_X * COEF_A_X) / OMEGA_D_X

        private val W0_Y = kotlin.math.sqrt(STIFFNESS_SCALE_Y)
        private val DECAY_Y = -DAMPING_SCALE_Y * W0_Y
        private val OMEGA_D_Y = W0_Y * kotlin.math.sqrt(1.0 - DAMPING_SCALE_Y * DAMPING_SCALE_Y)
        private val COEF_A_Y = START_SCALE_Y - 1.0
        private val COEF_B_Y = (VELOCITY_SCALE_Y - DECAY_Y * COEF_A_Y) / OMEGA_D_Y

        private val W0_TY = kotlin.math.sqrt(STIFFNESS_TRANSLATION_Y)
        private val DECAY_TY = -DAMPING_TRANSLATION_Y * W0_TY
        private val OMEGA_D_TY =
            W0_TY * kotlin.math.sqrt(1.0 - DAMPING_TRANSLATION_Y * DAMPING_TRANSLATION_Y)
        private val COEF_A_TY_DP = START_TRANSLATION_Y_DP.toDouble()
        private val COEF_B_TY_DP = (VELOCITY_TRANSLATION_Y_DP - DECAY_TY * COEF_A_TY_DP) / OMEGA_D_TY

        // total duration shouldn't exceed NotificationManagerService's delay for "in" animation
        fun toastIn(view: View, bounceEnabled: Boolean): AnimatorSet? {
            val icon: View? = view.findViewById(com.android.systemui.res.R.id.icon)
            val text: View? = view.findViewById(com.android.systemui.res.R.id.text)
            if (icon == null || text == null) {
                return null
            }
            val content: View = view.findViewById(com.android.systemui.res.R.id.toast_content) ?: view
            if (!bounceEnabled) {
                return stockToastIn(content, icon, text)
            }
            val density = content.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
            val startTy = START_TRANSLATION_Y_DP * density

            val jellyIn = ValueAnimator.ofFloat(0f, 1f).apply {
                interpolator = LINEAR_INTERP
                duration = IN_DURATION_MS
                addUpdateListener { anim ->
                    val u = anim.animatedFraction
                    if (u >= 1f) {
                        content.scaleX = 1f
                        content.scaleY = 1f
                        content.translationY = 0f
                        content.alpha = 1f
                        text.alpha = 1f
                        icon.alpha = 1f
                        return@addUpdateListener
                    }
                    val tSec = u * IN_DURATION_SEC
                    content.scaleX = JellyEnterAnimation.smoothSettle(
                        JellyEnterAnimation.evaluatePrecomputedSpring(
                            tSec, 1.0, DECAY_X, OMEGA_D_X, COEF_A_X, COEF_B_X,
                        ),
                        u,
                        1f,
                    )
                    content.scaleY = JellyEnterAnimation.smoothSettle(
                        JellyEnterAnimation.evaluatePrecomputedSpring(
                            tSec, 1.0, DECAY_Y, OMEGA_D_Y, COEF_A_Y, COEF_B_Y,
                        ),
                        u,
                        1f,
                    )
                    content.translationY = JellyEnterAnimation.smoothSettle(
                        JellyEnterAnimation.evaluatePrecomputedSpring(
                            tSec, 0.0, DECAY_TY, OMEGA_D_TY, COEF_A_TY_DP, COEF_B_TY_DP,
                        ) * density,
                        u,
                        0f,
                    )
                    content.alpha = (tSec * ALPHA_INV_DURATION_SEC).coerceIn(0f, 1f)
                    val innerAlpha =
                        ((tSec - CONTENT_ALPHA_DELAY_SEC) * CONTENT_ALPHA_INV_DURATION_SEC)
                            .coerceIn(0f, 1f)
                    text.alpha = innerAlpha
                    icon.alpha = innerAlpha
                }
            }
            return AnimatorSet().apply {
                play(jellyIn)
                addListener(object : AnimatorListenerAdapter() {
                    private var canceled = false

                    override fun onAnimationStart(animation: Animator) {
                        canceled = false
                        content.scaleX = START_SCALE_X
                        content.scaleY = START_SCALE_Y
                        content.translationY = startTy
                        content.alpha = 0f
                        text.alpha = 0f
                        icon.alpha = 0f
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        canceled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (!canceled) {
                            content.scaleX = 1f
                            content.scaleY = 1f
                            content.translationY = 0f
                            content.alpha = 1f
                            text.alpha = 1f
                            icon.alpha = 1f
                        }
                    }
                })
            }
        }

        private fun stockToastIn(content: View, icon: View, text: View): AnimatorSet {
            val scaleInterp = PathInterpolator(0f, 0f, 0f, 1f)
            val sX = ObjectAnimator.ofFloat(content, View.SCALE_X, 0.9f, 1f).apply {
                interpolator = scaleInterp
                duration = 333
            }
            val sY = ObjectAnimator.ofFloat(content, View.SCALE_Y, 0.9f, 1f).apply {
                interpolator = scaleInterp
                duration = 333
            }
            val vA = ObjectAnimator.ofFloat(content, View.ALPHA, 0f, 1f).apply {
                interpolator = LINEAR_INTERP
                duration = 66
            }
            text.alpha = 0f
            val tA = ObjectAnimator.ofFloat(text, View.ALPHA, 0f, 1f).apply {
                interpolator = LINEAR_INTERP
                duration = 283
                startDelay = 50
            }
            icon.alpha = 0f
            val iA = ObjectAnimator.ofFloat(icon, View.ALPHA, 0f, 1f).apply {
                interpolator = LINEAR_INTERP
                duration = 283
                startDelay = 50
            }
            return AnimatorSet().apply {
                playTogether(sX, sY, vA, tA, iA)
            }
        }

        fun toastOut(view: View): AnimatorSet? {
            // total duration shouldn't exceed NotificationManagerService's delay for "out" anim
            val icon: View? = view.findViewById(com.android.systemui.res.R.id.icon)
            val text: View? = view.findViewById(com.android.systemui.res.R.id.text)
            if (icon == null || text == null) {
                return null
            }
            val content: View = view.findViewById(com.android.systemui.res.R.id.toast_content) ?: view
            val viewScaleX = ObjectAnimator.ofFloat(content, View.SCALE_X, 0.9f).apply {
                interpolator = OUT_SCALE_INTERP
                duration = 250
            }
            val viewScaleY = ObjectAnimator.ofFloat(content, View.SCALE_Y, 0.9f).apply {
                interpolator = OUT_SCALE_INTERP
                duration = 250
            }
            val viewTranslationY = ObjectAnimator.ofFloat(content, View.TRANSLATION_Y, 0f).apply {
                interpolator = OUT_SCALE_INTERP
                duration = 250
            }
            val viewElevation = ObjectAnimator.ofFloat(
                content, "elevation", content.elevation, 0f
            ).apply {
                interpolator = LINEAR_INTERP
                duration = 40
                startDelay = 150
            }
            val viewAlpha = ObjectAnimator.ofFloat(content, View.ALPHA, 0f).apply {
                interpolator = LINEAR_INTERP
                duration = 100
                startDelay = 150
            }
            val textAlpha = ObjectAnimator.ofFloat(text, View.ALPHA, 0f).apply {
                interpolator = LINEAR_INTERP
                duration = 166
            }
            val iconAlpha = ObjectAnimator.ofFloat(icon, View.ALPHA, 0f).apply {
                interpolator = LINEAR_INTERP
                duration = 166
            }
            return AnimatorSet().apply {
                playTogether(
                    viewScaleX,
                    viewScaleY,
                    viewTranslationY,
                    viewElevation,
                    viewAlpha,
                    textAlpha,
                    iconAlpha,
                )
            }
        }
    }
}
