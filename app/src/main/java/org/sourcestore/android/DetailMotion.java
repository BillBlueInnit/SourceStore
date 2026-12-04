package org.sourcestore.android;

import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.activity.BackEventCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import java.util.function.BooleanSupplier;

/** Material Design 3 detail screen transition with shared icon continuity and native predictive back. */
final class DetailMotion {
    private static final long OPEN_MS = 300;
    private static final long CLOSE_MS = 220;
    private static final long PREDICTIVE_COMMIT_MS = 180;
    private static final long PREDICTIVE_CANCEL_MS = 200;

    private final FrameLayout panel;
    private final View scrim;
    private final View browse;
    private final BooleanSupplier animated;
    private final Runnable stateChanged;
    private final float density;

    private ImageView icon;
    private View origin;
    private boolean closing;
    private boolean previewing;
    private float direction = 1f;
    private float initialTouchY;
    private float cornerRadius;
    private float targetRadius;

    private final ViewOutlineProvider roundedOutline = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
        }
    };

    DetailMotion(FrameLayout panel, View scrim, View browse, BooleanSupplier animated, Runnable stateChanged) {
        this.panel = panel;
        this.scrim = scrim;
        this.browse = browse;
        this.animated = animated;
        this.stateChanged = stateChanged;
        this.density = panel.getResources().getDisplayMetrics().density;
    }

    boolean showing() { return panel.getVisibility() == View.VISIBLE; }

    void show(String title, View detail, ImageView icon, View origin) {
        if (showing()) finish();
        this.icon = icon;
        this.origin = origin;
        panel.addView(detail);
        panel.setVisibility(View.VISIBLE);
        browse.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ViewCompat.setAccessibilityPaneTitle(panel, title);
        stateChanged.run();
        if (!animated.getAsBoolean()) return;

        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(0f);
        panel.setAlpha(0f);
        panel.setScaleX(0.95f);
        panel.setScaleY(0.95f);
        panel.setTranslationY(14f * density);
        OneShotPreDrawListener.add(panel, () -> {
            if (!showing() || closing || this.icon != icon) return;
            moveToOrigin();
            scrim.animate().alpha(Motion.MAX_SCRIM_ALPHA)
                    .setDuration(OPEN_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(OPEN_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
            icon.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setDuration(OPEN_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        });
    }

    void dismiss(boolean animate) {
        if (!showing() || closing) return;
        if (!animate || !animated.getAsBoolean()) {
            finish();
            return;
        }
        closing = true;
        boolean wasPreviewing = previewing;
        previewing = false;
        panel.animate().cancel();
        if (icon != null) icon.animate().cancel();
        scrim.animate().cancel();
        browse.animate().cancel();

        if (wasPreviewing) {
            browse.animate().scaleX(1f).scaleY(1f).translationX(0f)
                    .setDuration(PREDICTIVE_COMMIT_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
            scrim.animate().alpha(0f)
                    .setDuration(PREDICTIVE_COMMIT_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
            panel.animate().alpha(0f).scaleX(0.84f).scaleY(0.84f)
                    .translationXBy(20f * density * direction)
                    .setDuration(PREDICTIVE_COMMIT_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE)
                    .withEndAction(this::finish).start();
            return;
        }

        var change = geometry();
        if (change != null && icon != null) {
            icon.animate().translationX(change.x()).translationY(change.y())
                    .scaleX(change.scaleX()).scaleY(change.scaleY())
                    .setDuration(CLOSE_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE).start();
        }
        scrim.animate().alpha(0f).setDuration(CLOSE_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE).start();
        panel.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f).translationY(10f * density)
                .setDuration(CLOSE_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE)
                .withEndAction(this::finish).start();
    }

    void beginPreview(BackEventCompat event) {
        if (!showing() || closing || !animated.getAsBoolean()) return;
        panel.animate().cancel();
        if (icon != null) {
            icon.animate().cancel();
            icon.setTranslationX(0f);
            icon.setTranslationY(0f);
            icon.setScaleX(1f);
            icon.setScaleY(1f);
        }
        scrim.animate().cancel();
        browse.animate().cancel();

        previewing = true;
        direction = event.getSwipeEdge() == BackEventCompat.EDGE_RIGHT ? -1f : 1f;
        initialTouchY = event.getTouchY();
        cornerRadius = 0f;
        targetRadius = Motion.displayCornerRadius(panel, Motion.BACK_CORNER_DP * density);

        panel.setAlpha(1f);
        panel.setScaleX(1f);
        panel.setScaleY(1f);
        panel.setTranslationX(0f);
        panel.setTranslationY(0f);
        panel.setTranslationZ(0f);
        panel.setOutlineProvider(roundedOutline);
        panel.setClipToOutline(true);

        browse.setScaleX(Motion.BEHIND_START_SCALE);
        browse.setScaleY(Motion.BEHIND_START_SCALE);
        browse.setTranslationX(-Motion.BEHIND_PARALLAX_DP * density * direction);

        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(Motion.MAX_SCRIM_ALPHA);
    }

    void previewProgress(BackEventCompat event) {
        if (!previewing || closing) return;
        float p = Motion.progress(event.getProgress());
        float scale = 1f - (1f - Motion.MIN_BACK_SCALE) * p;
        panel.setScaleX(scale);
        panel.setScaleY(scale);
        panel.setTranslationX(Motion.horizontalShift(panel, direction, density, p));
        panel.setTranslationY(Motion.verticalShift(panel, event.getTouchY() - initialTouchY, density, p));
        panel.setTranslationZ(Motion.BACK_ELEVATION_DP * density * p);
        cornerRadius = targetRadius * p;
        panel.invalidateOutline();

        float browseScale = Motion.BEHIND_START_SCALE + (1f - Motion.BEHIND_START_SCALE) * p;
        browse.setScaleX(browseScale);
        browse.setScaleY(browseScale);
        browse.setTranslationX(-Motion.BEHIND_PARALLAX_DP * density * direction * (1f - p));
        scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * (1f - p));
    }

    void cancelPreview() {
        if (!previewing || closing) return;
        previewing = false;
        browse.animate().scaleX(1f).scaleY(1f).translationX(0f)
                .setDuration(PREDICTIVE_CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        scrim.animate().alpha(Motion.MAX_SCRIM_ALPHA)
                .setDuration(PREDICTIVE_CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        panel.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).translationZ(0f)
                .setDuration(PREDICTIVE_CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE)
                .withEndAction(() -> {
                    if (!previewing && !closing) {
                        cornerRadius = 0f;
                        panel.setClipToOutline(false);
                        panel.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                    }
                }).start();
    }

    private void moveToOrigin() {
        var change = geometry();
        if (change == null || icon == null) return;
        icon.setTranslationX(change.x());
        icon.setTranslationY(change.y());
        icon.setScaleX(change.scaleX());
        icon.setScaleY(change.scaleY());
    }

    private Transform geometry() {
        if (origin == null || icon == null || !origin.isShown() || !origin.isAttachedToWindow() || icon.getWidth() == 0
                || icon.getHeight() == 0 || origin.getWidth() == 0 || origin.getHeight() == 0) return null;
        int[] from = new int[2], to = new int[2];
        origin.getLocationOnScreen(from);
        icon.getLocationOnScreen(to);
        float x = from[0] + origin.getWidth() / 2f - to[0] - icon.getWidth() / 2f + icon.getTranslationX();
        float y = from[1] + origin.getHeight() / 2f - to[1] - icon.getHeight() / 2f + icon.getTranslationY();
        return new Transform(x, y, (float) origin.getWidth() / icon.getWidth(), (float) origin.getHeight() / icon.getHeight());
    }

    private void finish() {
        panel.animate().cancel();
        if (icon != null) icon.animate().cancel();
        scrim.animate().cancel();
        browse.animate().cancel();

        cornerRadius = 0f;
        panel.removeAllViews();
        panel.setAlpha(1f);
        panel.setScaleX(1f);
        panel.setScaleY(1f);
        panel.setTranslationX(0f);
        panel.setTranslationY(0f);
        panel.setTranslationZ(0f);
        panel.setClipToOutline(false);
        panel.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        panel.setVisibility(View.GONE);

        scrim.setVisibility(View.GONE);
        scrim.setAlpha(0f);

        browse.setScaleX(1f);
        browse.setScaleY(1f);
        browse.setTranslationX(0f);
        browse.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);

        var previous = origin;
        origin = null;
        icon = null;
        closing = false;
        previewing = false;
        if (previous != null && previous.isShown()) {
            var item = previous.getParent();
            if (item instanceof View view && view.isFocusable()) view.requestFocus();
        }
        stateChanged.run();
    }

    private record Transform(float x, float y, float scaleX, float scaleY) {}
}
