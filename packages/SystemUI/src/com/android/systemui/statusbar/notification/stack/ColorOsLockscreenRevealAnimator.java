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

package com.android.systemui.statusbar.notification.stack;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.PowerManager;
import android.util.ArrayMap;
import android.util.ArraySet;
import android.util.MathUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import com.android.internal.dynamicanimation.animation.FloatValueHolder;
import com.android.internal.dynamicanimation.animation.SpringAnimation;
import com.android.internal.dynamicanimation.animation.SpringForce;
import com.android.systemui.axdynamicbar.ui.AxDynamicBarColorOsController;
import com.android.systemui.res.R;
import com.android.systemui.statusbar.NotificationShelf;
import com.android.systemui.statusbar.notification.row.ActivatableNotificationView;
import com.android.systemui.statusbar.notification.row.ExpandableNotificationRow;
import com.android.systemui.statusbar.notification.row.ExpandableView;

import java.util.ArrayList;
import java.util.Comparator;

/**
 * Animates lockscreen notification cards and the lockscreen media card directly out of (and back
 * into) the bottom Dynamic Bar pill bounds with a staggered spring cascade matching ColorOS.
 */
final class ColorOsLockscreenRevealAnimator {
    private static final float DEFAULT_PILL_WIDTH_DP = 180f;
    private static final float DEFAULT_PILL_HEIGHT_DP = 58f;
    private static final float ALPHA_RAMP_WINDOW = 0.14f;
    private static final float VISIBILITY_THRESHOLD = 0.001f;
    private static final float REVEAL_TRAVEL_STIFFNESS = 300f;
    private static final float REVEAL_TRAVEL_DAMPING = 0.80f;
    private static final float REVEAL_SHAPE_STIFFNESS = 360f;
    private static final float REVEAL_SHAPE_DAMPING = 0.92f;
    private static final float COLLAPSE_TRAVEL_STIFFNESS = 380f;
    private static final float COLLAPSE_TRAVEL_DAMPING = 0.94f;
    private static final float COLLAPSE_SHAPE_STIFFNESS = 420f;
    private static final float COLLAPSE_SHAPE_DAMPING = 0.96f;
    private static final float REVEAL_MAX_OVERSHOOT_DP = 8f;
    private static final float PILE_STEP_DP = 4f;
    private static final float PILE_WIDTH_STEP = 0.08f;
    private static final float PILE_LAG = 0.16f;
    private static final float GLASS_START = 0.18f;
    private static final float GLASS_END = 0.85f;
    private static final float GLASS_LATE_START = 0.80f;
    private static final float CONTENT_FOCUS_START = 0.30f;
    private static final float CONTENT_FOCUS_END = 0.92f;
    private static final float CONTENT_BLUR_STEP_DP = 2.5f;
    private static final int CONTENT_BLUR_LEVELS = 6;
    private static final int FULL_EFFECT_CARDS = 2;
    private static final int MAX_PILE_DEPTH = 3;
    private static final int MAX_MOVING_CARDS = 8;
    private static final int BOOST_DURATION_MS = 450;
    private static final Comparator<View> CARD_ORDER = Comparator.comparingInt(
            view -> view instanceof NotificationShelf ? Integer.MAX_VALUE
                    : ((ExpandableView) view).getViewState().notGoneIndex);

    private final NotificationStackScrollLayout mHost;
    private final ArrayMap<View, Card> mItems = new ArrayMap<>();
    private final Progress mTravel;
    private final Progress mShape;
    private final RenderEffect[] mContentEffects = new RenderEffect[CONTENT_BLUR_LEVELS];
    private final ArrayList<View> mOrderedChildren = new ArrayList<>();
    private final ArraySet<View> mHiddenNotificationChildren = new ArraySet<>();
    private final RectF mPillAnchorScreen = new RectF();
    private final int[] mHostLocation = new int[2];

    private boolean mActive;
    private boolean mRevealed;
    private boolean mHideNotificationsOnly;
    private boolean mEffectiveActive;
    private boolean mEffectiveHideNotificationsOnly;
    private boolean mRunning;
    private boolean mSettledRevealed;
    private boolean mFinishedForInteraction;
    private boolean mClippingRelaxed;
    private boolean mSavedHostClipChildren;
    private boolean mSavedHostClipToPadding;
    private ViewGroup mClippedParent;
    private boolean mSavedParentClipChildren;
    private boolean mSavedParentClipToPadding;
    private float mAnchorX;
    private float mAnchorY;
    private float mPillWidth;
    private float mPillHeight;
    private float mTarget = Float.NaN;
    private boolean mEffectsAllowed = true;

    ColorOsLockscreenRevealAnimator(NotificationStackScrollLayout host) {
        mHost = host;
        mTravel = new Progress(host);
        mShape = new Progress(host);
    }

    void updateState(boolean active, boolean revealed, boolean hideNotificationsOnly) {
        final boolean changed = mActive != active
                || mRevealed != revealed
                || mHideNotificationsOnly != hideNotificationsOnly;
        mActive = active;
        mRevealed = revealed;
        mHideNotificationsOnly = hideNotificationsOnly;
        if (!active && !hideNotificationsOnly) {
            cancel();
            return;
        }
        if (!active) {
            if (mEffectiveActive || mRunning || !mItems.isEmpty() || mClippingRelaxed) {
                mEffectiveActive = false;
                mFinishedForInteraction = false;
                mSettledRevealed = false;
                snapAllAndClear();
            }
        } else {
            mEffectiveHideNotificationsOnly = false;
            clearHiddenNotificationChildren();
        }
        if (changed) {
            if (active) {
                mFinishedForInteraction = false;
                mSettledRevealed = false;
                if (mEffectiveActive) {
                    setClippingRelaxed(true);
                }
            }
            mHost.invalidate();
        }
    }

    void prepareFrame(boolean onLockscreen, boolean dozing, boolean pulsing,
            float dozeAmount, float fractionToShade) {
        final boolean canGate = onLockscreen && !pulsing
                && fractionToShade == 0f
                && mHost.getVisibility() == View.VISIBLE;
        final boolean effectiveActive = mActive && canGate;
        final boolean effectiveHideNotifsOnly = !effectiveActive
                && mHideNotificationsOnly && canGate;
        mEffectiveActive = effectiveActive;
        mEffectiveHideNotificationsOnly = effectiveHideNotifsOnly;
        if (effectiveHideNotifsOnly) {
            if (mRunning || !mItems.isEmpty() || mClippingRelaxed) {
                snapAllAndClear();
            }
            AxDynamicBarColorOsController.updateMediaBlurFraction(1f);
            AxDynamicBarColorOsController.updateRevealFraction(0f);
            updateHiddenNotificationChildren();
            return;
        }
        clearHiddenNotificationChildren();
        if (!effectiveActive) {
            if (mRunning || !mItems.isEmpty() || mClippingRelaxed) {
                snapAllAndClear();
            }
            AxDynamicBarColorOsController.updateMediaBlurFraction(1f);
            AxDynamicBarColorOsController.updateRevealFraction(0f);
            return;
        }

        updateAnchorCoordinates();

        mOrderedChildren.clear();
        for (int i = 0; i < mHost.getChildCount(); i++) {
            View child = mHost.getChildAt(i);
            if (!(child instanceof ExpandableView expandable)) {
                continue;
            }
            ExpandableViewState state = expandable.getViewState();
            if (child.getVisibility() != View.VISIBLE
                    || (state != null && (state.hidden || state.gone || state.getAlpha() <= 0f))
                    || child.getWidth() <= 0
                    || expandable.getActualHeight() <= 0) {
                continue;
            }
            mOrderedChildren.add(child);
        }
        mOrderedChildren.sort(CARD_ORDER);

        for (int i = mItems.size() - 1; i >= 0; i--) {
            View v = mItems.keyAt(i);
            if (!mOrderedChildren.contains(v)) {
                resetEffects(v, mItems.valueAt(i));
                mItems.removeAt(i);
            }
        }

        final int count = mOrderedChildren.size();
        final boolean allowMotion = ValueAnimator.areAnimatorsEnabled()
                && !dozing && dozeAmount == 0f;
        updateProgress(count, allowMotion);

        mRunning = count > 0 && (mTravel.animation.isRunning() || mShape.animation.isRunning());
        final float shape = clamp(mShape.value.getValue());
        float mediaGlass = mRevealed ? 1f : 0f;
        Card previous = null;
        for (int i = 0; i < count; i++) {
            View child = mOrderedChildren.get(i);
            Card card = mItems.get(child);
            if (card == null) {
                card = new Card();
                mItems.put(child, card);
            }
            card.index = i;
            card.occluder = previous;
            previous = card;
            if (!mRunning) {
                card.setContentLevel(child, 0);
                applyTransientBlur(child, shape >= 1f ? 1f : 0f);
                continue;
            }
            updateCard(card, (ExpandableView) child);
            final float glass = glassFraction(i, card.shape);
            applyTransientBlur(child, glass);
            card.setContentLevel(child, contentLevel(i, card.shape));
            if (child instanceof MediaContainerView) {
                mediaGlass = glass;
            }
        }
        AxDynamicBarColorOsController.updateMediaBlurFraction(mediaGlass);
        AxDynamicBarColorOsController.updateRevealFraction(shape);

        setClippingRelaxed(mRunning);
        if (mRevealed && !mRunning && count > 0) {
            mSettledRevealed = true;
        } else if (!mRevealed) {
            mSettledRevealed = false;
        }
    }

    private void updateProgress(int count, boolean allowMotion) {
        final float next = mRevealed ? 1f : 0f;
        if (!allowMotion || (mRevealed && (mFinishedForInteraction || mSettledRevealed))) {
            mTravel.snap(next);
            mShape.snap(next);
            mTarget = next;
            return;
        }
        if (Float.isNaN(mTarget)) {
            mTravel.snap(0f);
            mShape.snap(0f);
            mTarget = 0f;
        }
        if (mTarget == next || count == 0) {
            if (count == 0 && !mRevealed) {
                mTravel.snap(0f);
                mShape.snap(0f);
                mTarget = 0f;
            }
            return;
        }
        mTarget = next;
        mEffectsAllowed = areEffectsAllowed();
        mHost.boostInteraction(BOOST_DURATION_MS);
        if (mRevealed) {
            mTravel.animate(1f, REVEAL_TRAVEL_DAMPING, REVEAL_TRAVEL_STIFFNESS);
            mShape.animate(1f, REVEAL_SHAPE_DAMPING, REVEAL_SHAPE_STIFFNESS);
        } else {
            mTravel.animate(0f, COLLAPSE_TRAVEL_DAMPING, COLLAPSE_TRAVEL_STIFFNESS);
            mShape.animate(0f, COLLAPSE_SHAPE_DAMPING, COLLAPSE_SHAPE_STIFFNESS);
        }
    }

    private boolean areEffectsAllowed() {
        final PowerManager power = mHost.getContext().getSystemService(PowerManager.class);
        return ActivityManager.isHighEndGfx() && (power == null || !power.isPowerSaveMode());
    }

    private void updateCard(Card card, ExpandableView child) {
        final float left = child.getX() + child.getPivotX() * (1f - child.getScaleX());
        final float top = child.getY() + child.getPivotY() * (1f - child.getScaleY());
        card.bounds.set(left, top, left + child.getWidth() * child.getScaleX(),
                top + child.getActualHeight() * child.getScaleY());

        final float density = mHost.getResources().getDisplayMetrics().density;
        final int depth = Math.min(card.index, MAX_PILE_DEPTH);
        final float rawTravel = mTravel.value.getValue();
        final float travel = lag(clamp(rawTravel), depth);
        final float shape = lag(clamp(mShape.value.getValue()), depth);
        final float startWidth = Math.min(mPillWidth, card.bounds.width())
                * (1f - depth * PILE_WIDTH_STEP);
        final float startHeight = Math.min(mPillHeight, card.bounds.height());
        final float startTop = mAnchorY + mPillHeight * 0.5f - startHeight
                + depth * PILE_STEP_DP * density;
        final float width = MathUtils.lerp(startWidth, card.bounds.width(), shape);
        final float height = MathUtils.lerp(startHeight, card.bounds.height(), shape);
        final float centerX = MathUtils.lerp(mAnchorX, card.bounds.centerX(), travel);
        float currentTop = MathUtils.lerp(startTop, card.bounds.top, travel);
        if (rawTravel > 1f) {
            final float limit = REVEAL_MAX_OVERSHOOT_DP * density;
            currentTop += MathUtils.constrain(
                    (rawTravel - 1f) * (card.bounds.top - startTop), -limit, limit);
        }
        card.shape = shape;
        card.current.set(centerX - width * 0.5f, currentTop,
                centerX + width * 0.5f, currentTop + height);
        final float cardRadius = mHost.getResources()
                .getDimension(R.dimen.notification_corner_radius) * child.getScaleX();
        final float radius = MathUtils.lerp(startHeight * 0.5f, cardRadius, shape);
        card.path.rewind();
        card.path.addRoundRect(card.current, radius, radius, Path.Direction.CW);
    }

    private static float lag(float progress, int depth) {
        return progress - PILE_LAG * depth * progress * (1f - progress);
    }

    private float glassFraction(int index, float shape) {
        if (!mEffectsAllowed || index >= FULL_EFFECT_CARDS) {
            return smoothstep(GLASS_LATE_START, 1f, shape);
        }
        return smoothstep(GLASS_START, GLASS_END, shape);
    }

    private int contentLevel(int index, float shape) {
        if (!mEffectsAllowed || index >= FULL_EFFECT_CARDS) {
            return 0;
        }
        return Math.round((1f - smoothstep(CONTENT_FOCUS_START, CONTENT_FOCUS_END, shape))
                * CONTENT_BLUR_LEVELS);
    }

    private RenderEffect contentEffect(int level) {
        if (level <= 0) {
            return null;
        }
        RenderEffect effect = mContentEffects[level - 1];
        if (effect == null) {
            final float radius = level * CONTENT_BLUR_STEP_DP
                    * mHost.getResources().getDisplayMetrics().density;
            effect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL);
            mContentEffects[level - 1] = effect;
        }
        return effect;
    }

    float getVisibleFraction() {
        return mEffectiveActive ? clamp(mShape.value.getValue()) : 1f;
    }

    boolean isRunning() {
        return mEffectiveActive && mRunning;
    }

    boolean isUnclipped() {
        return mClippingRelaxed || isRunning();
    }

    boolean shouldBlockTouch() {
        return mEffectiveActive && !mRevealed;
    }

    boolean isHidingNotificationsOnly(boolean onLockscreen, boolean pulsing,
            float fractionToShade) {
        return !mActive && mHideNotificationsOnly
                && onLockscreen && !pulsing
                && fractionToShade == 0f
                && mHost.getVisibility() == View.VISIBLE;
    }

    boolean isChildHiddenForInteraction(View child, boolean onLockscreen, boolean pulsing,
            float fractionToShade) {
        final boolean canGate = onLockscreen && !pulsing
                && fractionToShade == 0f
                && mHost.getVisibility() == View.VISIBLE;
        if (!canGate) {
            return false;
        }
        if (!mActive && mHideNotificationsOnly) {
            return isHiddenNotificationChild(child);
        }
        return !shouldDraw(child);
    }

    boolean isRevealedAndActive() {
        return mEffectiveActive && mRevealed;
    }

    boolean shouldDraw(View child) {
        if (mEffectiveHideNotificationsOnly) {
            return !isHiddenNotificationChild(child);
        }
        if (!mEffectiveActive || !(child instanceof ExpandableView)) {
            return true;
        }
        if (mRunning) {
            Card card = mItems.get(child);
            return card != null && card.index < MAX_MOVING_CARDS && card.shape > 0.01f;
        }
        return mShape.value.getValue() > 0.5f;
    }

    int prepareCanvas(Canvas canvas, View child) {
        if (!mEffectiveActive || !mRunning) {
            return -1;
        }
        Card card = mItems.get(child);
        if (card == null || card.bounds.width() <= 0f || card.bounds.height() <= 0f) {
            return -1;
        }
        final int saveCount = canvas.save();
        final float alpha = clamp(card.shape / ALPHA_RAMP_WINDOW);
        if (alpha < 1f) {
            canvas.saveLayerAlpha(card.current, Math.round(255f * alpha));
        }
        if (card.occluder != null && RectF.intersects(card.occluder.current, card.current)) {
            canvas.clipOutPath(card.occluder.path);
        }
        canvas.clipPath(card.path);
        canvas.translate(card.current.left, card.current.top);
        canvas.scale(card.current.width() / card.bounds.width(),
                card.current.height() / card.bounds.height());
        canvas.translate(-card.bounds.left, -card.bounds.top);
        return saveCount;
    }

    boolean finishForInteraction() {
        if (!mEffectiveActive || !mRevealed || !mRunning) {
            return false;
        }
        mFinishedForInteraction = true;
        mTravel.snap(1f);
        mShape.snap(1f);
        mTarget = 1f;
        for (int i = 0; i < mItems.size(); i++) {
            resetEffects(mItems.keyAt(i), mItems.valueAt(i));
        }
        AxDynamicBarColorOsController.updateMediaBlurFraction(1f);
        AxDynamicBarColorOsController.updateRevealFraction(1f);
        mRunning = false;
        setClippingRelaxed(false);
        mHost.invalidate();
        return true;
    }

    void remove(View child) {
        Card card = mItems.remove(child);
        if (card != null) {
            card.setContentLevel(child, 0);
        }
        mHiddenNotificationChildren.remove(child);
        applyTransientBlur(child, 1f);
    }

    void cancel() {
        mEffectiveActive = false;
        mEffectiveHideNotificationsOnly = false;
        mFinishedForInteraction = false;
        mSettledRevealed = false;
        snapAllAndClear();
        clearHiddenNotificationChildren();
        mHost.invalidate();
    }

    private void updateHiddenNotificationChildren() {
        for (int i = mHiddenNotificationChildren.size() - 1; i >= 0; i--) {
            View v = mHiddenNotificationChildren.valueAt(i);
            if (v.getParent() != mHost || !isHiddenNotificationChild(v)) {
                applyTransientBlur(v, 1f);
                mHiddenNotificationChildren.removeAt(i);
            }
        }
        for (int i = 0; i < mHost.getChildCount(); i++) {
            View child = mHost.getChildAt(i);
            if (isHiddenNotificationChild(child)) {
                mHiddenNotificationChildren.add(child);
                applyTransientBlur(child, 0f);
            }
        }
    }

    private void clearHiddenNotificationChildren() {
        if (mHiddenNotificationChildren.isEmpty()) {
            return;
        }
        for (int i = 0; i < mHiddenNotificationChildren.size(); i++) {
            applyTransientBlur(mHiddenNotificationChildren.valueAt(i), 1f);
        }
        mHiddenNotificationChildren.clear();
    }

    private static boolean isHiddenNotificationChild(View child) {
        return child instanceof ExpandableView && !(child instanceof MediaContainerView);
    }

    private void snapAllAndClear() {
        for (int i = 0; i < mItems.size(); i++) {
            resetEffects(mItems.keyAt(i), mItems.valueAt(i));
        }
        mTravel.snap(0f);
        mShape.snap(0f);
        mTarget = Float.NaN;
        mItems.clear();
        mOrderedChildren.clear();
        mRunning = false;
        setClippingRelaxed(false);
        AxDynamicBarColorOsController.updateMediaBlurFraction(1f);
    }

    private void setClippingRelaxed(boolean relaxed) {
        if (mClippingRelaxed == relaxed) {
            return;
        }
        mClippingRelaxed = relaxed;
        if (relaxed) {
            mSavedHostClipChildren = mHost.getClipChildren();
            mSavedHostClipToPadding = mHost.getClipToPadding();
            mHost.setClipChildren(false);
            mHost.setClipToPadding(false);
            ViewParent parent = mHost.getParent();
            if (parent instanceof ViewGroup vg) {
                mClippedParent = vg;
                mSavedParentClipChildren = vg.getClipChildren();
                mSavedParentClipToPadding = vg.getClipToPadding();
                vg.setClipChildren(false);
                vg.setClipToPadding(false);
                vg.invalidate();
            }
        } else {
            mHost.setClipChildren(mSavedHostClipChildren);
            mHost.setClipToPadding(mSavedHostClipToPadding);
            if (mClippedParent != null) {
                mClippedParent.setClipChildren(mSavedParentClipChildren);
                mClippedParent.setClipToPadding(mSavedParentClipToPadding);
                mClippedParent.invalidate();
                mClippedParent = null;
            }
        }
        mHost.updateClipping();
    }

    private void updateAnchorCoordinates() {
        mHost.getLocationOnScreen(mHostLocation);
        final float density = mHost.getResources().getDisplayMetrics().density;
        AxDynamicBarColorOsController controller = AxDynamicBarColorOsController.getOrNull();
        if (controller != null && controller.getPillAnchorRect(mPillAnchorScreen)) {
            mAnchorX = mPillAnchorScreen.centerX() - mHostLocation[0];
            mAnchorY = mPillAnchorScreen.centerY() - mHostLocation[1];
            mPillWidth = Math.max(48f * density, mPillAnchorScreen.width());
            mPillHeight = Math.max(36f * density, mPillAnchorScreen.height());
        } else {
            mAnchorX = mHost.getWidth() * 0.5f;
            mAnchorY = mHost.getHeight() * 0.88f;
            mPillWidth = DEFAULT_PILL_WIDTH_DP * density;
            mPillHeight = DEFAULT_PILL_HEIGHT_DP * density;
        }
    }

    private void resetEffects(View child, Card card) {
        card.setContentLevel(child, 0);
        applyTransientBlur(child, 1f);
    }

    private static void applyTransientBlur(View child, float fraction) {
        if (child instanceof ActivatableNotificationView anv) {
            anv.setTransientBlurFraction(fraction);
        }
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        final float t = clamp((x - edge0) / (edge1 - edge0));
        return t * t * (3f - 2f * t);
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private final class Card {
        final RectF bounds = new RectF();
        final RectF current = new RectF();
        final Path path = new Path();
        Card occluder;
        int index;
        float shape;
        private int mContentLevel;

        void setContentLevel(View child, int level) {
            if (mContentLevel == level) {
                return;
            }
            mContentLevel = level;
            final RenderEffect effect = contentEffect(level);
            if (child instanceof ExpandableNotificationRow row) {
                row.setTransientContentEffect(effect);
            } else if (child instanceof MediaContainerView media && media.getChildCount() > 0) {
                media.getChildAt(0).setRenderEffect(effect);
            }
        }
    }

    private static final class Progress {
        final FloatValueHolder value = new FloatValueHolder(0f);
        final SpringAnimation animation = new SpringAnimation(value);

        Progress(View host) {
            animation.setSpring(new SpringForce(0f));
            animation.setMinimumVisibleChange(VISIBILITY_THRESHOLD);
            animation.addUpdateListener((spring, current, velocity) -> host.invalidate());
            animation.addEndListener((spring, canceled, current, velocity) -> host.invalidate());
        }

        void animate(float target, float dampingRatio, float stiffness) {
            if (!animation.isRunning()) {
                animation.setStartValue(value.getValue());
            }
            animation.getSpring()
                    .setDampingRatio(dampingRatio)
                    .setStiffness(stiffness);
            animation.animateToFinalPosition(target);
        }

        void snap(float target) {
            if (!animation.isRunning() && value.getValue() == target) return;
            animation.cancel();
            value.setValue(target);
            animation.setStartValue(target);
            animation.setStartVelocity(0f);
            animation.getSpring().setFinalPosition(target);
        }
    }
}
