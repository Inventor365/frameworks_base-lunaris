/*
 * SPDX-FileCopyrightText: Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.wm.shell.lmofreeform

import android.animation.ValueAnimator
import android.view.Choreographer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class LmoFreeformSpring(initial: Float, private val restDelta: Float) {

    var value = initial
        private set
    var target = initial
    var velocity = 0f
    private var omega = (2.0 * PI / DEFAULT_RESPONSE).toFloat()
    private var damping = 1f

    val isResting: Boolean
        get() = value == target && velocity == 0f

    fun configure(response: Float, damping: Float) {
        omega = (2.0 * PI / response).toFloat()
        this.damping = damping.coerceIn(0.1f, 1f)
    }

    fun snapTo(position: Float) {
        value = position
        target = position
        velocity = 0f
    }

    fun hold() = snapTo(value)

    fun finish() = snapTo(target)

    fun step(seconds: Float) {
        if (isResting) return
        val offset = value - target
        val nextOffset: Float
        if (damping >= 1f) {
            val decay = exp(-omega * seconds)
            val slope = velocity + omega * offset
            nextOffset = (offset + slope * seconds) * decay
            velocity = (velocity - omega * slope * seconds) * decay
        } else {
            val rate = damping * omega
            val frequency = omega * sqrt(1f - damping * damping)
            val decay = exp(-rate * seconds)
            val cosine = cos(frequency * seconds)
            val sine = sin(frequency * seconds)
            val factor = (velocity + rate * offset) / frequency
            nextOffset = decay * (offset * cosine + factor * sine)
            velocity = decay * ((factor * frequency - rate * offset) * cosine -
                    (offset * frequency + rate * factor) * sine)
        }
        value = target + nextOffset
        if (abs(nextOffset) < restDelta && abs(velocity) < restDelta * REST_VELOCITY_FACTOR) {
            finish()
        }
    }

    private companion object {
        const val DEFAULT_RESPONSE = 0.3f
        const val REST_VELOCITY_FACTOR = 12f
    }
}

class LmoFreeformMotion(private val onFrame: () -> Unit) : Choreographer.FrameCallback {

    val left = LmoFreeformSpring(0f, PIXEL_REST)
    val top = LmoFreeformSpring(0f, PIXEL_REST)
    val width = LmoFreeformSpring(1f, PIXEL_REST)
    val height = LmoFreeformSpring(1f, PIXEL_REST)
    val shiftY = LmoFreeformSpring(0f, PIXEL_REST)
    val scale = LmoFreeformSpring(1f, FRACTION_REST)
    val alpha = LmoFreeformSpring(1f, ALPHA_REST)
    val ring = LmoFreeformSpring(0f, ALPHA_REST)
    val veil = LmoFreeformSpring(0f, ALPHA_REST)
    val bars = LmoFreeformSpring(1f, ALPHA_REST)
    val leftArc = LmoFreeformSpring(0f, ALPHA_REST)
    val rightArc = LmoFreeformSpring(0f, ALPHA_REST)

    private val geometry = arrayOf(left, top, width, height, shiftY, scale)
    private val primary = arrayOf(*geometry, alpha)
    private val secondary = arrayOf(ring, veil, bars, leftArc, rightArc)
    private var scheduled = false
    private var released = false
    private var lastFrameNanos = 0L
    private var until: (() -> Boolean)? = null
    private var end: ((Boolean) -> Unit)? = null

    val isAnimating: Boolean
        get() = end != null

    init {
        ring.configure(0.28f, 1f)
        veil.configure(0.24f, 1f)
        bars.configure(0.24f, 1f)
        leftArc.configure(0.3f, 1f)
        rightArc.configure(0.3f, 1f)
    }

    fun configure(response: Float, damping: Float, alphaResponse: Float = response) {
        geometry.forEach { it.configure(response, damping) }
        alpha.configure(alphaResponse, 1f)
    }

    fun start(until: (() -> Boolean)? = null, end: (cancelled: Boolean) -> Unit) {
        interruptCallback()
        this.until = until
        this.end = end
        wake()
    }

    fun wake() {
        if (released || scheduled) return
        scheduled = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun cancel() {
        primary.forEach { it.hold() }
        if (interruptCallback()) onFrame()
    }

    fun release() {
        released = true
        scheduled = false
        Choreographer.getInstance().removeFrameCallback(this)
        interruptCallback()
    }

    private fun interruptCallback(): Boolean {
        val callback = end ?: return false
        end = null
        until = null
        callback(true)
        return true
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (released) return
        val durationScale = ValueAnimator.getDurationScale()
        val elapsed = if (lastFrameNanos == 0L) {
            FIRST_FRAME_SECONDS
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, MAX_FRAME_SECONDS)
        }
        lastFrameNanos = frameTimeNanos
        for (springs in arrayOf(primary, secondary)) {
            for (spring in springs) {
                if (durationScale <= 0f) spring.finish() else spring.step(elapsed / durationScale)
            }
        }
        onFrame()
        if (end != null && (until?.invoke() == true || primary.all { it.isResting })) {
            val callback = end
            end = null
            until = null
            callback?.invoke(false)
        }
        if (released) return
        if (end == null && primary.all { it.isResting } && secondary.all { it.isResting }) {
            scheduled = false
        } else {
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private companion object {
        const val PIXEL_REST = 0.5f
        const val FRACTION_REST = 0.001f
        const val ALPHA_REST = 0.005f
        const val FIRST_FRAME_SECONDS = 0.008f
        const val MAX_FRAME_SECONDS = 0.034f
    }
}
