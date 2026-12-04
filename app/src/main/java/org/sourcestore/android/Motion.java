package org.sourcestore.android;

import android.os.Build;
import android.view.RoundedCorner;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/** Material Design 3 motion curves and predictive back geometry constants. */
final class Motion {
    static final Interpolator EMPHASIZED_DECELERATE = new PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f);
    static final Interpolator EMPHASIZED_ACCELERATE = new PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f);
    static final Interpolator PREDICTIVE_BACK = new PathInterpolator(0.1f, 0.1f, 0.0f, 1.0f);

    static final float MIN_BACK_SCALE = 0.90f;
    static final float BEHIND_START_SCALE = 0.96f;
    static final float MAX_SCRIM_ALPHA = 0.22f;
    static final float EDGE_GAP_DP = 8f;
    static final float BACK_CORNER_DP = 28f;
    static final float BACK_ELEVATION_DP = 12f;
    static final float BEHIND_PARALLAX_DP = 14f;

    static float progress(float raw) {
        return PREDICTIVE_BACK.getInterpolation(Math.max(0f, Math.min(1f, raw)));
    }

    static float displayCornerRadius(View view, float fallbackPx) {
        if (Build.VERSION.SDK_INT >= 31) {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets != null) {
                RoundedCorner corner = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT);
                if (corner != null && corner.getRadius() > 0) {
                    return Math.max(fallbackPx, corner.getRadius());
                }
            }
        }
        return fallbackPx;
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
