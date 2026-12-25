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

import android.content.res.Resources;
import android.util.ArrayMap;
import android.util.MathUtils;

import com.android.systemui.res.R;
import com.android.systemui.statusbar.NotificationShelf;
import com.android.systemui.statusbar.notification.emptyshade.ui.view.EmptyShadeIconView;
import com.android.systemui.statusbar.notification.emptyshade.ui.view.EmptyShadeView;
import com.android.systemui.statusbar.notification.footer.ui.view.FooterView;
import com.android.systemui.statusbar.notification.row.ExpandableNotificationRow;
import com.android.systemui.statusbar.notification.row.ExpandableView;

class SeparateShadeNotificationStack implements NotificationStackOccluders {
    static final int MAX_PEEK_CARDS = 2;
    static final float MAX_Z_LEVELS = 3f;
    private static final float HIDE_DEPTH = MAX_PEEK_CARDS + 1f;
    private static final float SCALE_STEP = 0.055f;
    private static final float EXTRA_FADE_SCALE = 0.04f;

    private final ArrayMap<ExpandableNotificationRow, ExpandableNotificationRow> mOccluders =
            new ArrayMap<>();
    private float mPeek;
    private float mStackStep;
    private float mStandardCardHeight;
    private float mElevation;
    private float mMinTopStep;
    private float mDecorFadeDistance;
    private int mMinStackedHeight;

    SeparateShadeNotificationStack(Resources resources) {
        updateResources(resources);
    }

    void updateResources(Resources resources) {
        mPeek = resources.getDimension(R.dimen.separate_shade_notification_stack_peek);
        mStackStep = Math.max(1f,
                resources.getDimension(R.dimen.separate_shade_notification_stack_step));
        mStandardCardHeight = resources.getDimension(
                R.dimen.separate_shade_notification_stack_standard_height);
        mElevation = resources.getDimension(R.dimen.separate_shade_notification_stack_elevation);
        mMinTopStep = Math.max(1f, resources.getDisplayMetrics().density * 2f);
        mDecorFadeDistance = Math.max(1f, Math.min(mPeek,
                resources.getDimension(R.dimen.separate_shade_notification_spacing) * 0.75f));
        mMinStackedHeight = Math.max(1,
                resources.getDimensionPixelSize(R.dimen.notification_min_height));
    }

    @Override
    public int getOccluderCount() {
        return mOccluders.size();
    }

    @Override
    public ExpandableNotificationRow getOccludedRowAt(int index) {
        return mOccluders.keyAt(index);
    }

    @Override
    public ExpandableNotificationRow getOccluderAt(int index) {
        return mOccluders.valueAt(index);
    }

    @Override
    public ExpandableNotificationRow getOccluder(ExpandableNotificationRow child) {
        return mOccluders.get(child);
    }

    void apply(
            StackScrollAlgorithm.StackScrollAlgorithmState algorithmState,
            AmbientState ambientState,
            NotificationStackScrollLayout stack) {
        mOccluders.clear();
        if (stack == null || !stack.isSeparateNotificationShadeActive()) {
            return;
        }

        NotificationShelf shelf = ambientState.getShelf();
        if (shelf != null) {
            ExpandableViewState shelfState = shelf.getViewState();
            if (shelfState != null) {
                shelfState.hidden = true;
                shelfState.setAlpha(0f);
            }
        }

        final float maxStackBottom = stack.getSeparateShadeStackBottom();
        final float deckFloor = maxStackBottom - MAX_PEEK_CARDS * mPeek;
        final boolean canStack = maxStackBottom > 0f && deckFloor > ambientState.getStackY();
        final float baseZ = ambientState.getBaseZHeight();

        ExpandableViewState lastUnstackedState = null;
        ExpandableNotificationRow prevVisibleRow = null;
        float prevTop = Float.NEGATIVE_INFINITY;
        float firstOverflowDepth = 0f;
        boolean hasOverflow = false;
        boolean hasDecor = false;

        final int count = algorithmState.visibleChildren.size();
        for (int i = 0; i < count; i++) {
            ExpandableView child = algorithmState.visibleChildren.get(i);
            if (child instanceof FooterView
                    || child instanceof EmptyShadeView
                    || child instanceof EmptyShadeIconView) {
                continue;
            }
            ExpandableViewState state = child.getViewState();
            if (state == null || state.gone) {
                continue;
            }

            if (child instanceof ExpandableNotificationRow row) {
                state.lockscreenStackRoundness = 1f;
                if (!canStack
                        || row.isPinned()
                        || row.isHeadsUpAnimatingAway()
                        || row.showingPulsing()
                        || row.isExpandAnimationRunning()
                        || row.hasExpandingChild()
                        || row.areGutsExposed()
                        || row.isUserLocked()) {
                    continue;
                }

                final float naturalY = state.getYTranslation();
                final int naturalHeight = state.height;
                if (naturalHeight <= 0) {
                    continue;
                }

                final float anchorHeight = Math.min(naturalHeight, mStandardCardHeight);
                final float overflow = naturalY + anchorHeight - deckFloor;
                if (overflow <= 0f) {
                    lastUnstackedState = state;
                    prevVisibleRow = row;
                    prevTop = naturalY;
                    continue;
                }

                final float depth = overflow / mStackStep;
                if (!hasOverflow) {
                    hasOverflow = true;
                    firstOverflowDepth = depth;
                }
                state.lockscreenStackScaleApplied = true;

                if (depth >= HIDE_DEPTH) {
                    state.setAlpha(0f);
                    state.hidden = true;
                    state.setScaleX(1f - MAX_PEEK_CARDS * SCALE_STEP - EXTRA_FADE_SCALE);
                    state.setZTranslation(baseZ);
                    state.location = ExpandableViewState.LOCATION_BOTTOM_STACK_HIDDEN;
                    continue;
                }

                final float clampedPeekDepth = Math.min(depth, MAX_PEEK_CARDS);
                final float desiredBottom = Math.min(
                        maxStackBottom, deckFloor + clampedPeekDepth * mPeek);
                float stackedY = desiredBottom - naturalHeight;
                int stackedHeight = naturalHeight;
                if (prevTop > Float.NEGATIVE_INFINITY && stackedY < prevTop + mMinTopStep) {
                    stackedY = prevTop + mMinTopStep;
                    stackedHeight = Math.max(
                            mMinStackedHeight, Math.round(desiredBottom - stackedY));
                    stackedHeight = Math.min(naturalHeight, stackedHeight);
                    stackedY = desiredBottom - stackedHeight;
                }

                final float targetY;
                final int targetHeight;
                if (naturalHeight > mStandardCardHeight) {
                    final float tallBlend = MathUtils.saturate(depth);
                    targetY = MathUtils.lerp(naturalY, stackedY, tallBlend);
                    targetHeight = Math.round(
                            MathUtils.lerp(naturalHeight, stackedHeight, tallBlend));
                } else {
                    targetY = stackedY;
                    targetHeight = stackedHeight;
                }
                state.setYTranslation(targetY);
                state.height = targetHeight;
                if (prevVisibleRow != null) {
                    mOccluders.put(row, prevVisibleRow);
                }
                prevVisibleRow = row;
                prevTop = targetY;

                final float scale;
                if (depth <= MAX_PEEK_CARDS) {
                    scale = 1f - depth * SCALE_STEP;
                } else {
                    final float extraT = MathUtils.saturate(depth - MAX_PEEK_CARDS);
                    scale = (1f - MAX_PEEK_CARDS * SCALE_STEP) - extraT * EXTRA_FADE_SCALE;
                }

                state.setScaleX(scale);
                final float zLevel = Math.max(0f, MAX_Z_LEVELS - depth);
                state.setZTranslation(Math.max(state.getZTranslation(),
                        baseZ + zLevel * mElevation));
                state.hidden = false;
                state.location = ExpandableViewState.LOCATION_BOTTOM_STACK_PEEKING;
            } else if (canStack) {
                hasDecor = true;
            }
        }

        if (canStack && hasDecor) {
            float maxRowBottom = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                ExpandableView child = algorithmState.visibleChildren.get(i);
                if (child instanceof FooterView
                        || child instanceof EmptyShadeView
                        || child instanceof EmptyShadeIconView) {
                    continue;
                }
                ExpandableViewState state = child.getViewState();
                if (state == null || state.gone) {
                    continue;
                }
                if (child instanceof ExpandableNotificationRow) {
                    if (!state.hidden && state.getAlpha() > 0f && state.height > 0) {
                        maxRowBottom = Math.max(maxRowBottom,
                                state.getYTranslation() + state.height);
                    }
                } else {
                    final float decorTop = state.getYTranslation();
                    final float decorBottom = decorTop + state.height;
                    if (maxRowBottom > Float.NEGATIVE_INFINITY) {
                        final float topClearance = decorTop - maxRowBottom;
                        if (topClearance < mDecorFadeDistance) {
                            state.setAlpha(state.getAlpha()
                                    * MathUtils.saturate(topClearance / mDecorFadeDistance));
                        }
                    }
                    final float bottomClearance = deckFloor - decorBottom;
                    if (bottomClearance < mDecorFadeDistance) {
                        state.setAlpha(state.getAlpha()
                                * MathUtils.saturate(bottomClearance / mDecorFadeDistance));
                    }
                }
            }

            float minRowTop = Float.POSITIVE_INFINITY;
            for (int i = count - 1; i >= 0; i--) {
                ExpandableView child = algorithmState.visibleChildren.get(i);
                if (child instanceof FooterView
                        || child instanceof EmptyShadeView
                        || child instanceof EmptyShadeIconView) {
                    continue;
                }
                ExpandableViewState state = child.getViewState();
                if (state == null || state.gone) {
                    continue;
                }
                if (child instanceof ExpandableNotificationRow) {
                    if (!state.hidden && state.getAlpha() > 0f && state.height > 0) {
                        minRowTop = Math.min(minRowTop, state.getYTranslation());
                    }
                } else {
                    if (minRowTop < Float.POSITIVE_INFINITY) {
                        final float bottomClearance =
                                minRowTop - (state.getYTranslation() + state.height);
                        if (bottomClearance < mDecorFadeDistance) {
                            state.setAlpha(state.getAlpha()
                                    * MathUtils.saturate(bottomClearance / mDecorFadeDistance));
                        }
                    }
                    if (state.getAlpha() <= 0.01f) {
                        state.setAlpha(0f);
                        state.hidden = true;
                    }
                }
            }
        }

        if (hasOverflow && lastUnstackedState != null) {
            final float deckPresence = MathUtils.saturate(firstOverflowDepth * 2f);
            lastUnstackedState.setZTranslation(Math.max(lastUnstackedState.getZTranslation(),
                    baseZ + deckPresence * MAX_Z_LEVELS * mElevation));
        }
    }
}
