package com.android.internal.policy;

import android.graphics.Matrix;
import android.view.animation.Animation;
import android.view.animation.LinearInterpolator;
import android.view.animation.Transformation;

public final class JellyEnterAnimation extends Animation {
    private static final LinearInterpolator LINEAR = new LinearInterpolator();
    private static final float SETTLE_BLEND_START = 0.82f;
    private static final float SETTLE_BLEND_INV_SPAN = 1f / (1f - SETTLE_BLEND_START);

    private static final long DIALOG_DURATION_MS = 380L;
    private static final float DIALOG_ALPHA_INV_DURATION_SEC = 1f / 0.085f;
    private static final double DIALOG_W0_X = Math.sqrt(560.0);
    private static final double DIALOG_DECAY_X = -0.40 * DIALOG_W0_X;
    private static final double DIALOG_OMEGA_D_X = DIALOG_W0_X * Math.sqrt(1.0 - 0.40 * 0.40);
    private static final double DIALOG_COEF_A_X = 0.86 - 1.0;
    private static final double DIALOG_COEF_B_X =
            (1.85 - DIALOG_DECAY_X * DIALOG_COEF_A_X) / DIALOG_OMEGA_D_X;
    private static final double DIALOG_W0_Y = Math.sqrt(440.0);
    private static final double DIALOG_DECAY_Y = -0.38 * DIALOG_W0_Y;
    private static final double DIALOG_OMEGA_D_Y = DIALOG_W0_Y * Math.sqrt(1.0 - 0.38 * 0.38);
    private static final double DIALOG_COEF_A_Y = 0.82 - 1.0;
    private static final double DIALOG_COEF_B_Y =
            (0.35 - DIALOG_DECAY_Y * DIALOG_COEF_A_Y) / DIALOG_OMEGA_D_Y;
    private static final double DIALOG_W0_TY = Math.sqrt(480.0);
    private static final double DIALOG_DECAY_TY = -0.46 * DIALOG_W0_TY;
    private static final double DIALOG_OMEGA_D_TY = DIALOG_W0_TY * Math.sqrt(1.0 - 0.46 * 0.46);
    private static final double DIALOG_COEF_A_TY_DP = 12.0;
    private static final double DIALOG_COEF_B_TY_DP =
            (-40.0 - DIALOG_DECAY_TY * DIALOG_COEF_A_TY_DP) / DIALOG_OMEGA_D_TY;

    private static final long TOAST_DURATION_MS = 350L;
    private static final float TOAST_ALPHA_INV_DURATION_SEC = 1f / 0.065f;
    private static final double TOAST_W0_X = Math.sqrt(620.0);
    private static final double TOAST_DECAY_X = -0.38 * TOAST_W0_X;
    private static final double TOAST_OMEGA_D_X = TOAST_W0_X * Math.sqrt(1.0 - 0.38 * 0.38);
    private static final double TOAST_COEF_A_X = 0.84 - 1.0;
    private static final double TOAST_COEF_B_X =
            (2.20 - TOAST_DECAY_X * TOAST_COEF_A_X) / TOAST_OMEGA_D_X;
    private static final double TOAST_W0_Y = Math.sqrt(470.0);
    private static final double TOAST_DECAY_Y = -0.36 * TOAST_W0_Y;
    private static final double TOAST_OMEGA_D_Y = TOAST_W0_Y * Math.sqrt(1.0 - 0.36 * 0.36);
    private static final double TOAST_COEF_A_Y = 0.78 - 1.0;
    private static final double TOAST_COEF_B_Y =
            (0.25 - TOAST_DECAY_Y * TOAST_COEF_A_Y) / TOAST_OMEGA_D_Y;
    private static final double TOAST_W0_TY = Math.sqrt(520.0);
    private static final double TOAST_DECAY_TY = -0.44 * TOAST_W0_TY;
    private static final double TOAST_OMEGA_D_TY = TOAST_W0_TY * Math.sqrt(1.0 - 0.44 * 0.44);
    private static final double TOAST_COEF_A_TY_DP = 12.0;
    private static final double TOAST_COEF_B_TY_DP =
            (-55.0 - TOAST_DECAY_TY * TOAST_COEF_A_TY_DP) / TOAST_OMEGA_D_TY;

    private final float mBaseDurationSec;
    private final float mAlphaInvDurationSec;

    private final double mDecayX;
    private final double mOmegaDX;
    private final double mCoefAX;
    private final double mCoefBX;

    private final double mDecayY;
    private final double mOmegaDY;
    private final double mCoefAY;
    private final double mCoefBY;

    private final double mDecayTy;
    private final double mOmegaDTy;
    private final double mCoefATy;
    private final double mCoefBTy;

    private float mPivotX;
    private float mPivotY;

    public static JellyEnterAnimation forDialog(float density) {
        final double safeDensity = density > 0f ? density : 1.0;
        return new JellyEnterAnimation(
                DIALOG_DURATION_MS,
                DIALOG_ALPHA_INV_DURATION_SEC,
                DIALOG_DECAY_X,
                DIALOG_OMEGA_D_X,
                DIALOG_COEF_A_X,
                DIALOG_COEF_B_X,
                DIALOG_DECAY_Y,
                DIALOG_OMEGA_D_Y,
                DIALOG_COEF_A_Y,
                DIALOG_COEF_B_Y,
                DIALOG_DECAY_TY,
                DIALOG_OMEGA_D_TY,
                DIALOG_COEF_A_TY_DP * safeDensity,
                DIALOG_COEF_B_TY_DP * safeDensity);
    }

    public static JellyEnterAnimation forToast(float density) {
        final double safeDensity = density > 0f ? density : 1.0;
        return new JellyEnterAnimation(
                TOAST_DURATION_MS,
                TOAST_ALPHA_INV_DURATION_SEC,
                TOAST_DECAY_X,
                TOAST_OMEGA_D_X,
                TOAST_COEF_A_X,
                TOAST_COEF_B_X,
                TOAST_DECAY_Y,
                TOAST_OMEGA_D_Y,
                TOAST_COEF_A_Y,
                TOAST_COEF_B_Y,
                TOAST_DECAY_TY,
                TOAST_OMEGA_D_TY,
                TOAST_COEF_A_TY_DP * safeDensity,
                TOAST_COEF_B_TY_DP * safeDensity);
    }

    private JellyEnterAnimation(
            long durationMs,
            float alphaInvDurationSec,
            double decayX,
            double omegaDX,
            double coefAX,
            double coefBX,
            double decayY,
            double omegaDY,
            double coefAY,
            double coefBY,
            double decayTy,
            double omegaDTy,
            double coefATy,
            double coefBTy) {
        mBaseDurationSec = durationMs / 1000f;
        mAlphaInvDurationSec = alphaInvDurationSec;
        mDecayX = decayX;
        mOmegaDX = omegaDX;
        mCoefAX = coefAX;
        mCoefBX = coefBX;
        mDecayY = decayY;
        mOmegaDY = omegaDY;
        mCoefAY = coefAY;
        mCoefBY = coefBY;
        mDecayTy = decayTy;
        mOmegaDTy = omegaDTy;
        mCoefATy = coefATy;
        mCoefBTy = coefBTy;

        setDuration(durationMs);
        setInterpolator(LINEAR);
        setFillBefore(true);
    }

    @Override
    public void initialize(int width, int height, int parentWidth, int parentHeight) {
        super.initialize(width, height, parentWidth, parentHeight);
        mPivotX = width * 0.5f;
        mPivotY = height * 0.5f;
    }

    @Override
    public boolean willChangeTransformationMatrix() {
        return true;
    }

    @Override
    public boolean willChangeBounds() {
        return true;
    }

    @Override
    public boolean hasAlpha() {
        return true;
    }

    @Override
    protected void applyTransformation(float interpolatedTime, Transformation t) {
        if (interpolatedTime >= 1f) {
            t.setAlpha(1f);
            t.getMatrix().reset();
            return;
        }
        final float u = Math.max(0f, interpolatedTime);
        final float tSec = u * mBaseDurationSec;

        final float alphaProgress = Math.min(1f, tSec * mAlphaInvDurationSec);
        final float invAlpha = 1f - alphaProgress;
        final float alpha = 1f - (invAlpha * invAlpha * invAlpha);

        final float scaleX = smoothSettle(
                evaluatePrecomputedSpring(tSec, 1.0, mDecayX, mOmegaDX, mCoefAX, mCoefBX),
                u, 1f);
        final float scaleY = smoothSettle(
                evaluatePrecomputedSpring(tSec, 1.0, mDecayY, mOmegaDY, mCoefAY, mCoefBY),
                u, 1f);
        final float translationY = smoothSettle(
                evaluatePrecomputedSpring(tSec, 0.0, mDecayTy, mOmegaDTy, mCoefATy, mCoefBTy),
                u, 0f);

        t.setAlpha(alpha);
        final Matrix matrix = t.getMatrix();
        matrix.setScale(scaleX, scaleY, mPivotX, mPivotY);
        if (translationY != 0f) {
            matrix.postTranslate(0f, translationY);
        }
    }

    public static float evaluatePrecomputedSpring(
            float tSec,
            double rest,
            double decay,
            double omegaD,
            double coefA,
            double coefB) {
        final double envelope = Math.exp(decay * tSec);
        final double angle = omegaD * tSec;
        return (float) (rest + envelope * (coefA * Math.cos(angle) + coefB * Math.sin(angle)));
    }

    public static float smoothSettle(float value, float progress, float rest) {
        if (progress <= SETTLE_BLEND_START) {
            return value;
        }
        final float p = Math.min(1f, (progress - SETTLE_BLEND_START) * SETTLE_BLEND_INV_SPAN);
        final float smooth = p * p * (3f - 2f * p);
        return value + (rest - value) * smooth;
    }
}
