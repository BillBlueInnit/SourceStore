package org.sourcestore.android;

import android.os.Build;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/** Material Design 3 motion curves, device corner detection, and predictive back geometry. */
final class Motion {
    static final int SHARED_ENTER_MS = 300;
    static final int SHARED_EXIT_MS = 250;
    static final int SETTLE_MS = 230;
    static final int DETAIL_RETURN_MS = 400;
    static final int PAGE_RETURN_MS = 340;
    static final Interpolator SETTLE = new android.view.animation.OvershootInterpolator(0.55f);
    static final Interpolator EMPHASIZED_DECELERATE = new PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f);
    static final Interpolator EMPHASIZED_ACCELERATE = new PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f);
    static final Interpolator PREDICTIVE_BACK = new PathInterpolator(0.1f, 0.1f, 0.0f, 1.0f);
    static final Interpolator RETURN_SETTLE = new PathInterpolator(0.20f, 0.0f, 0.15f, 1.0f);

    static final float MIN_BACK_SCALE = 0.90f;
    static final float BEHIND_START_SCALE = 0.96f;
    static final float MAX_SCRIM_ALPHA = 0.22f;
    static final float EDGE_GAP_DP = 8f;
    static final float FALLBACK_BACK_CORNER_DP = 28f;
    static final float BACK_ELEVATION_DP = 12f;
    static final float BEHIND_PARALLAX_DP = 16f;

    static float progress(float raw) {
        return PREDICTIVE_BACK.getInterpolation(Math.max(0f, Math.min(1f, raw)));
    }

    static float mix(float from, float to, float progress) { return from + (to - from) * progress; }

    static boolean enabled(android.content.Context context) {
        return StoreRepository.preferences(context).getBoolean(Management.MOTION, true)
                && android.animation.ValueAnimator.areAnimatorsEnabled();
    }

    static void spatialSpring(boolean entering, java.util.function.Consumer<Float> frame, Runnable finish) {
        var value = new androidx.dynamicanimation.animation.FloatValueHolder(0f);
        var spring = new androidx.dynamicanimation.animation.SpringAnimation(value);
        spring.setSpring(new androidx.dynamicanimation.animation.SpringForce(1f)
                .setStiffness(entering ? 380f : 520f).setDampingRatio(entering ? 0.94f : 0.88f));
        spring.setMinimumVisibleChange(0.002f);
        spring.addUpdateListener((animation, position, velocity) -> frame.accept(position));
        spring.addEndListener((animation, cancelled, position, velocity) -> finish.run());
        spring.start();
    }

    /** Returns the device's physical rounded screen corner radius in pixels, or 0 if unavailable/square. */
    static float deviceCornerRadiusPx(View view) {
        if (Build.VERSION.SDK_INT >= 31) {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets != null) {
                int max = 0;
                int[] positions = {
                        RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT,
                        RoundedCorner.POSITION_BOTTOM_LEFT, RoundedCorner.POSITION_BOTTOM_RIGHT
                };
                for (int pos : positions) {
                    RoundedCorner corner = insets.getRoundedCorner(pos);
                    if (corner != null && corner.getRadius() > max) max = corner.getRadius();
                }
                if (max > 0) return max;
            }
        }
        return 0f;
    }

    /** Start corner radius for predictive back card: matches device screen corner directly. */
    static float backStartRadiusPx(View view) {
        return deviceCornerRadiusPx(view);
    }

    /** Target corner radius for predictive back card: strictly unified with device corner if rounded, else 28dp. */
    static float backTargetRadiusPx(View view, float density) {
        float device = deviceCornerRadiusPx(view);
        return device > 0f ? device : FALLBACK_BACK_CORNER_DP * density;
    }

    static float horizontalShift(View view, float direction, float density, float progress) {
        float maxShift = Math.max(0f, view.getWidth() * ((1f - MIN_BACK_SCALE) / 2f) - EDGE_GAP_DP * density);
        return maxShift * direction * progress;
    }

    static float verticalShift(View view, float deltaY, float density, float progress) {
        int height = view.getHeight();
        if (height <= 0) return 0f;
        float maxShift = Math.max(0f, height * ((1f - MIN_BACK_SCALE) / 2f) - EDGE_GAP_DP * density);
        float ratio = Math.min(1f, Math.abs(deltaY) / (height * 0.5f));
        return Math.signum(deltaY) * maxShift * PREDICTIVE_BACK.getInterpolation(ratio) * progress;
    }
}
