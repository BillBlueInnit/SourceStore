package org.sourcestore.android;

import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import java.util.function.BooleanSupplier;

/** Keeps the originating list in place while the detail icon moves between screens. */
final class DetailMotion {
    private static final long OPEN_MS = 260;
    private static final long CLOSE_MS = 210;
    private final FrameLayout panel;
    private final View browse;
    private final BooleanSupplier animated;
    private final Runnable stateChanged;
    private ImageView icon;
    private View origin;
    private boolean closing;
    private boolean previewing;
    private Transform previewTarget;

    DetailMotion(FrameLayout panel, View browse, BooleanSupplier animated, Runnable stateChanged) {
        this.panel = panel;
        this.browse = browse;
        this.animated = animated;
        this.stateChanged = stateChanged;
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
        panel.setAlpha(0);
        OneShotPreDrawListener.add(panel, () -> {
            if (!showing() || closing || this.icon != icon) return;
            moveToOrigin();
            panel.animate().alpha(1).setDuration(OPEN_MS).setInterpolator(new DecelerateInterpolator()).start();
            icon.animate().translationX(0).translationY(0).scaleX(1).scaleY(1)
                    .setDuration(OPEN_MS).setInterpolator(new DecelerateInterpolator()).start();
        });
    }

    void dismiss(boolean animate) {
        if (!showing() || closing) return;
        if (!animate || !animated.getAsBoolean()) {
            finish();
            return;
        }
        closing = true;
        var change = previewing ? previewTarget : geometry();
        previewing = false;
        previewTarget = null;
        icon.animate().cancel();
        if (change != null) {
            icon.animate().translationX(change.x()).translationY(change.y())
                    .scaleX(change.scaleX()).scaleY(change.scaleY()).setDuration(CLOSE_MS)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        panel.animate().alpha(0).setDuration(CLOSE_MS).setInterpolator(new DecelerateInterpolator())
                .withEndAction(this::finish).start();
    }

    void beginPreview() {
        if (!showing() || closing || !animated.getAsBoolean()) return;
        panel.animate().cancel();
        icon.animate().cancel();
        panel.setAlpha(1);
        icon.setTranslationX(0);
        icon.setTranslationY(0);
        icon.setScaleX(1);
        icon.setScaleY(1);
        previewTarget = geometry();
        previewing = true;
    }

    void previewProgress(float progress) {
        if (!previewing) return;
        panel.setAlpha(1f - 0.80f * progress);
        var target = previewTarget;
        if (target != null) {
            icon.setTranslationX(target.x() * progress);
            icon.setTranslationY(target.y() * progress);
            icon.setScaleX(1f + (target.scaleX() - 1f) * progress);
            icon.setScaleY(1f + (target.scaleY() - 1f) * progress);
        }
    }

    void cancelPreview() {
        if (!previewing) return;
        previewing = false;
        previewTarget = null;
        panel.animate().alpha(1).setDuration(160).start();
        icon.animate().translationX(0).translationY(0).scaleX(1).scaleY(1).setDuration(160).start();
    }

    private void moveToOrigin() {
        var change = geometry();
        if (change == null) return;
        icon.setTranslationX(change.x());
        icon.setTranslationY(change.y());
        icon.setScaleX(change.scaleX());
        icon.setScaleY(change.scaleY());
    }

    private Transform geometry() {
        if (origin == null || !origin.isShown() || !origin.isAttachedToWindow() || icon.getWidth() == 0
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
        panel.removeAllViews();
        panel.setAlpha(1);
        panel.setVisibility(View.GONE);
        browse.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        var previous = origin;
        origin = null;
        icon = null;
        closing = false;
        previewing = false;
        previewTarget = null;
        if (previous != null && previous.isShown()) {
            var item = previous.getParent();
            if (item instanceof View view && view.isFocusable()) view.requestFocus();
        }
        stateChanged.run();
    }

    private record Transform(float x, float y, float scaleX, float scaleY) {}
}
