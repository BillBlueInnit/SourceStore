package org.sourcestore.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Outline;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.activity.BackEventCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import java.util.function.BooleanSupplier;

/**
 * Origin-anchored Material container transform for the app detail page:
 * unfolds smoothly from the tapped card/row bounds and collapses back into it,
 * with native Material Design 3 device-corner predictive back support.
 */
final class DetailMotion {
    private static final long OPEN_MS = 320;
    private static final long CLOSE_MS = 240;
    private static final long PREDICTIVE_COMMIT_MS = 200;
    private static final long PREDICTIVE_CANCEL_MS = 200;

    private final FrameLayout panel;
    private final View scrim;
    private final View browse;
    private final BooleanSupplier animated;
    private final Runnable stateChanged;
    private final float density;

    private View detailView;
    private View detailContent;
    private ImageView icon;
    private View originCard;
    private View originIcon;
    private boolean closing;
    private boolean previewing;
    private ValueAnimator morphAnimator;

    // Outline morph state
    private final Rect clipRect = new Rect();
    private boolean useClipRect;
    private float cornerRadius;
    private float startRadius;
    private float targetRadius;
    private float direction = 1f;
    private float initialTouchY;

    private final ViewOutlineProvider dynamicOutline = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            if (useClipRect && !clipRect.isEmpty()) {
                outline.setRoundRect(clipRect.left, clipRect.top, clipRect.right, clipRect.bottom, cornerRadius);
            } else {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
            }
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
    View currentView() { return detailView; }

    void show(String title, View detail, ImageView icon, View originCard, View originIcon) {
        if (showing()) finishSilent();
        this.detailView = detail;
        this.detailContent = detail.findViewById(R.id.detail_content);
        this.icon = icon;
        this.originCard = originCard;
        this.originIcon = originIcon;
        this.closing = false;
        this.previewing = false;

        panel.addView(detail);
        panel.setVisibility(View.VISIBLE);
        browse.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ViewCompat.setAccessibilityPaneTitle(panel, title);
        stateChanged.run();
        if (!animated.getAsBoolean()) return;

        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(0f);
        panel.setAlpha(0f);
        OneShotPreDrawListener.add(panel, () -> {
            if (!showing() || closing || this.detailView != detail) return;
            Rect startBounds = boundsInPanel(originCard);
            Transform iconDelta = iconGeometry();
            if (startBounds == null) {
                // Clean fallback when origin is unavailable (e.g. restored state)
                panel.setScaleX(0.94f);
                panel.setScaleY(0.94f);
                panel.setTranslationY(18f * density);
                scrim.animate().alpha(Motion.MAX_SCRIM_ALPHA).setDuration(OPEN_MS)
                        .setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(OPEN_MS)
                        .setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
                return;
            }
            Rect endBounds = new Rect(0, 0, panel.getWidth(), panel.getHeight());
            float fromRadius = 20f * density;
            float toRadius = Motion.deviceCornerRadiusPx(panel);

            useClipRect = true;
            clipRect.set(startBounds);
            cornerRadius = fromRadius;
            panel.setOutlineProvider(dynamicOutline);
            panel.setClipToOutline(true);
            panel.setAlpha(1f);
            panel.setTranslationZ(10f * density);

            if (iconDelta != null && icon != null) {
                icon.setTranslationX(iconDelta.x());
                icon.setTranslationY(iconDelta.y());
                icon.setScaleX(iconDelta.scaleX());
                icon.setScaleY(iconDelta.scaleY());
            }
            if (detailContent != null) detailContent.setAlpha(0.15f);

            cancelMorph();
            morphAnimator = ValueAnimator.ofFloat(0f, 1f);
            morphAnimator.setDuration(OPEN_MS);
            morphAnimator.setInterpolator(Motion.EMPHASIZED_DECELERATE);
            morphAnimator.addUpdateListener(anim -> {
                float t = (float) anim.getAnimatedValue();
                lerpRect(startBounds, endBounds, t, clipRect);
                cornerRadius = fromRadius + (toRadius - fromRadius) * t;
                panel.invalidateOutline();
                panel.setTranslationZ(10f * density * (1f - t));
                scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * t);
                if (detailContent != null) {
                    float contentT = Math.min(1f, Math.max(0f, (t - 0.12f) / 0.72f));
                    detailContent.setAlpha(0.15f + 0.85f * contentT);
                }
                if (iconDelta != null && icon != null) {
                    icon.setTranslationX(iconDelta.x() * (1f - t));
                    icon.setTranslationY(iconDelta.y() * (1f - t));
                    icon.setScaleX(1f + (iconDelta.scaleX() - 1f) * (1f - t));
                    icon.setScaleY(1f + (iconDelta.scaleY() - 1f) * (1f - t));
                }
            });
            morphAnimator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (closing || previewing) return;
                    useClipRect = false;
                    panel.setTranslationZ(0f);
                    panel.setClipToOutline(false);
                    panel.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                    if (detailContent != null) detailContent.setAlpha(1f);
                    if (icon != null) {
                        icon.setTranslationX(0f);
                        icon.setTranslationY(0f);
                        icon.setScaleX(1f);
                        icon.setScaleY(1f);
                    }
                }
            });
            morphAnimator.start();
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
        cancelMorph();
        panel.animate().cancel();
        if (icon != null) icon.animate().cancel();
        scrim.animate().cancel();
        browse.animate().cancel();

        if (wasPreviewing) {
            // Smoothly finish collapsing toward the origin card (or scale-fade cleanly if offscreen).
            Rect destBounds = boundsInPanel(originCard);
            float targetTx = 24f * density * direction;
            float targetTy = 0f;
            if (destBounds != null && panel.getWidth() > 0 && panel.getHeight() > 0) {
                targetTx = (destBounds.exactCenterX() - panel.getWidth() / 2f) * 0.35f;
                targetTy = (destBounds.exactCenterY() - panel.getHeight() / 2f) * 0.35f;
            }
            browse.animate().scaleX(1f).scaleY(1f).translationX(0f)
                    .setDuration(PREDICTIVE_COMMIT_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
            scrim.animate().alpha(0f)
                    .setDuration(PREDICTIVE_COMMIT_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
            panel.animate().alpha(0f).scaleX(0.80f).scaleY(0.80f)
                    .translationX(targetTx).translationY(targetTy).translationZ(0f)
                    .setDuration(PREDICTIVE_COMMIT_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE)
                    .withEndAction(this::finish).start();
            return;
        }

        Rect endBounds = boundsInPanel(originCard);
        Transform iconDelta = iconGeometry();
        if (endBounds == null) {
            scrim.animate().alpha(0f).setDuration(CLOSE_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE).start();
            panel.animate().alpha(0f).scaleX(0.93f).scaleY(0.93f).translationY(14f * density)
                    .setDuration(CLOSE_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE)
                    .withEndAction(this::finish).start();
            return;
        }

        Rect startBounds = new Rect(0, 0, panel.getWidth(), panel.getHeight());
        float fromRadius = Motion.deviceCornerRadiusPx(panel);
        float toRadius = 20f * density;
        useClipRect = true;
        clipRect.set(startBounds);
        cornerRadius = fromRadius;
        panel.setOutlineProvider(dynamicOutline);
        panel.setClipToOutline(true);
        panel.setTranslationZ(8f * density);

        morphAnimator = ValueAnimator.ofFloat(0f, 1f);
        morphAnimator.setDuration(CLOSE_MS);
        morphAnimator.setInterpolator(Motion.EMPHASIZED_ACCELERATE);
        morphAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            lerpRect(startBounds, endBounds, t, clipRect);
            cornerRadius = fromRadius + (toRadius - fromRadius) * t;
            panel.invalidateOutline();
            panel.setAlpha(t < 0.65f ? 1f : Math.max(0f, 1f - (t - 0.65f) / 0.35f));
            scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * (1f - t));
            if (iconDelta != null && icon != null) {
                icon.setTranslationX(iconDelta.x() * t);
                icon.setTranslationY(iconDelta.y() * t);
                icon.setScaleX(1f + (iconDelta.scaleX() - 1f) * t);
                icon.setScaleY(1f + (iconDelta.scaleY() - 1f) * t);
            }
        });
        morphAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { finish(); }
        });
        morphAnimator.start();
    }

    void beginPreview(BackEventCompat event) {
        if (!showing() || closing || !animated.getAsBoolean()) return;
        cancelMorph();
        panel.animate().cancel();
        if (icon != null) {
            icon.animate().cancel();
            icon.setTranslationX(0f);
            icon.setTranslationY(0f);
            icon.setScaleX(1f);
            icon.setScaleY(1f);
        }
        if (detailContent != null) detailContent.setAlpha(1f);
        scrim.animate().cancel();
        browse.animate().cancel();

        previewing = true;
        useClipRect = false;
        direction = event.getSwipeEdge() == BackEventCompat.EDGE_RIGHT ? -1f : 1f;
        initialTouchY = event.getTouchY();
        startRadius = Motion.backStartRadiusPx(panel);
        targetRadius = Motion.backTargetRadiusPx(panel, density);
        cornerRadius = startRadius;

        panel.setAlpha(1f);
        panel.setScaleX(1f);
        panel.setScaleY(1f);
        panel.setTranslationX(0f);
        panel.setTranslationY(0f);
        panel.setTranslationZ(0f);
        panel.setOutlineProvider(dynamicOutline);
        panel.setClipToOutline(true);
        panel.invalidateOutline();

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
        cornerRadius = startRadius + (targetRadius - startRadius) * p;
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
                        useClipRect = false;
                        panel.setClipToOutline(false);
                        panel.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                    }
                }).start();
    }

    private Rect boundsInPanel(View target) {
        if (target == null || !target.isShown() || !target.isAttachedToWindow()
                || target.getWidth() <= 0 || target.getHeight() <= 0
                || panel.getWidth() <= 0 || panel.getHeight() <= 0) return null;
        int[] tLoc = new int[2], pLoc = new int[2];
        target.getLocationOnScreen(tLoc);
        panel.getLocationOnScreen(pLoc);
        int left = Math.max(0, tLoc[0] - pLoc[0]);
        int top = Math.max(0, tLoc[1] - pLoc[1]);
        int right = Math.min(panel.getWidth(), left + target.getWidth());
        int bottom = Math.min(panel.getHeight(), top + target.getHeight());
        if (right <= left || bottom <= top) return null;
        return new Rect(left, top, right, bottom);
    }

    private Transform iconGeometry() {
        if (originIcon == null || icon == null || !originIcon.isShown() || !originIcon.isAttachedToWindow()
                || icon.getWidth() == 0 || icon.getHeight() == 0
                || originIcon.getWidth() == 0 || originIcon.getHeight() == 0) return null;
        int[] from = new int[2], to = new int[2];
        originIcon.getLocationOnScreen(from);
        icon.getLocationOnScreen(to);
        float x = from[0] + originIcon.getWidth() / 2f - to[0] - icon.getWidth() / 2f + icon.getTranslationX();
        float y = from[1] + originIcon.getHeight() / 2f - to[1] - icon.getHeight() / 2f + icon.getTranslationY();
        return new Transform(x, y, (float) originIcon.getWidth() / icon.getWidth(),
                (float) originIcon.getHeight() / icon.getHeight());
    }

    private static void lerpRect(Rect from, Rect to, float t, Rect out) {
        out.set(
                Math.round(from.left + (to.left - from.left) * t),
                Math.round(from.top + (to.top - from.top) * t),
                Math.round(from.right + (to.right - from.right) * t),
                Math.round(from.bottom + (to.bottom - from.bottom) * t)
        );
    }

    private void cancelMorph() {
        if (morphAnimator != null) {
            morphAnimator.cancel();
            morphAnimator = null;
        }
    }

    private void finishSilent() {
        cancelMorph();
        panel.animate().cancel();
        if (icon != null) icon.animate().cancel();
        scrim.animate().cancel();
        browse.animate().cancel();

        useClipRect = false;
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

        detailView = null;
        detailContent = null;
        originCard = null;
        originIcon = null;
        icon = null;
        closing = false;
        previewing = false;
    }

    private void finish() {
        var previous = originCard;
        finishSilent();
        if (previous != null && previous.isShown() && previous.isFocusable()) previous.requestFocus();
        stateChanged.run();
    }

    private record Transform(float x, float y, float scaleX, float scaleY) {}
}
