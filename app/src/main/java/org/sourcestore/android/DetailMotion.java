package org.sourcestore.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.BackEventCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import java.util.function.BooleanSupplier;

/** Runs entry, toolbar back and predictive back on the same detail-to-card path. */
final class DetailMotion {
    private final FrameLayout panel;
    private final View scrim;
    private final View browse;
    private final BooleanSupplier animated;
    private final Runnable stateChanged;
    private final float density;
    private final Rect clip = new Rect();

    private View detailView;
    private View detailContent;
    private View originCard;
    private View originIcon;
    private ImageView icon;
    private Anchor anchor;
    private BitmapDrawable movingIcon;
    private SharedTitle movingTitle;
    private float originIconAlpha;
    private float detailIconAlpha;
    private float radius;
    private float collapse;
    private float gestureStart;
    private float direction = 1f;
    private float touchStart;
    private float touchDelta;
    private boolean closing;
    private boolean previewing;
    private ValueAnimator animator;

    private final ViewOutlineProvider outlineProvider = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            outline.setRoundRect(clip.left, clip.top, clip.right, clip.bottom, radius);
        }
    };

    DetailMotion(FrameLayout panel, View scrim, View browse, BooleanSupplier animated, Runnable stateChanged) {
        this.panel = panel;
        this.scrim = scrim;
        this.browse = browse;
        this.animated = animated;
        this.stateChanged = stateChanged;
        density = panel.getResources().getDisplayMetrics().density;
    }

    boolean showing() { return panel.getVisibility() == View.VISIBLE; }
    View currentView() { return detailView; }

    void show(String title, View detail, ImageView detailIcon, View card, View cardIcon) {
        if (showing()) finishSilent();
        detailView = detail;
        detailContent = detail.findViewById(R.id.detail_content);
        icon = detailIcon;
        originCard = card;
        originIcon = cardIcon;

        panel.addView(detail);
        panel.setVisibility(View.VISIBLE);
        browse.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ViewCompat.setAccessibilityPaneTitle(panel, title);
        stateChanged.run();
        if (!animated.getAsBoolean()) return;

        panel.setAlpha(0f);
        OneShotPreDrawListener.add(panel, () -> {
            if (detailView != detail || closing || previewing) return;
            startPath();
            draw(1f);
            settle(0f, 320, this::showFully);
        });
    }

    void beginPreview(BackEventCompat event) {
        if (!showing() || closing || !animated.getAsBoolean()) return;
        cancelAnimator();
        if (anchor == null && collapse == 0f) startPath();
        previewing = true;
        direction = event.getSwipeEdge() == BackEventCompat.EDGE_RIGHT ? -1f : 1f;
        touchStart = event.getTouchY();
        gestureStart = collapse;
        draw(collapse);
    }

    void previewProgress(BackEventCompat event) {
        if (!previewing || closing) return;
        touchDelta = event.getTouchY() - touchStart;
        float previewEnd = Motion.mix(gestureStart, 1f, 0.70f);
        draw(Motion.mix(gestureStart, previewEnd, Motion.progress(event.getProgress())));
    }

    void cancelPreview() {
        if (!previewing || closing) return;
        previewing = false;
        settle(0f, 240, this::showFully);
    }

    void dismiss(boolean animate) {
        if (!showing() || closing) return;
        if (!animate || !animated.getAsBoolean()) {
            finish();
            return;
        }
        closing = true;
        boolean gesture = previewing;
        previewing = false;
        if (collapse == 0f && anchor == null) startPath();
        settle(1f, gesture ? 250 : 300, this::finish);
    }

    private void startPath() {
        Rect cardBounds = visibleBounds(originCard);
        if (cardBounds == null) return;
        float cardRadius = originCard instanceof com.google.android.material.card.MaterialCardView card
                ? card.getRadius() : 20f * density;
        Rect detailIconBounds = fullBounds(icon);
        Rect cardIconBounds = fullBounds(originIcon);
        anchor = new Anchor(cardBounds, cardRadius, detailIconBounds, cardIconBounds);
        prepareTitle();
        if (detailIconBounds == null || cardIconBounds == null) return;

        // Use the displayed artwork so neither Glide nor RecyclerView can swap it mid-gesture.
        movingIcon = snapshot(icon);
        panel.getOverlay().add(movingIcon);
        detailIconAlpha = icon.getAlpha();
        originIconAlpha = originIcon.getAlpha();
        icon.setAlpha(0f);
        originIcon.setAlpha(0f);
    }

    private void prepareTitle() {
        TextView title = detailView.findViewById(R.id.detail_name);
        if (title == null || TextUtils.isEmpty(title.getText())) return;
        TextView cardTitle = findTitle(originCard, title.getText());
        Rect from = fullBounds(title);
        Rect to = fullBounds(cardTitle);
        if (from == null || to == null) return;
        var detailText = snapshot(title);
        var cardText = snapshot(cardTitle);
        movingTitle = new SharedTitle(title, cardTitle, title.getAlpha(), cardTitle.getAlpha(),
                detailText, cardText, from, to);
        panel.getOverlay().add(detailText);
        panel.getOverlay().add(cardText);
        title.setAlpha(0f);
        cardTitle.setAlpha(0f);
    }

    private static TextView findTitle(View candidate, CharSequence text) {
        if (candidate instanceof TextView title && TextUtils.equals(title.getText(), text)) return title;
        if (candidate instanceof ViewGroup container) {
            for (int i = 0; i < container.getChildCount(); i++) {
                TextView match = findTitle(container.getChildAt(i), text);
                if (match != null) return match;
            }
        }
        return null;
    }

    private BitmapDrawable snapshot(View view) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        BitmapDrawable drawable = new BitmapDrawable(panel.getResources(), bitmap);
        drawable.setFilterBitmap(true);
        return drawable;
    }

    private Rect fullBounds(View view) {
        Rect bounds = visibleBounds(view);
        return bounds != null && bounds.width() == view.getWidth() && bounds.height() == view.getHeight()
                ? bounds : null;
    }

    private Rect visibleBounds(View view) {
        if (view == null || !view.isShown() || !view.isAttachedToWindow()) return null;
        Rect bounds = new Rect();
        if (!view.getGlobalVisibleRect(bounds)) return null;
        Rect viewport = new Rect();
        if (!panel.getGlobalVisibleRect(viewport)) return null;
        bounds.offset(-viewport.left, -viewport.top);
        return bounds.intersect(0, 0, panel.getWidth(), panel.getHeight()) ? bounds : null;
    }

    private void draw(float position) {
        collapse = position;
        int width = panel.getWidth();
        int height = panel.getHeight();
        if (width <= 0 || height <= 0) return;
        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * (1f - position));
        if (panel.getOutlineProvider() != outlineProvider) {
            panel.setOutlineProvider(outlineProvider);
            panel.setClipToOutline(true);
        }
        if (anchor != null) {
            setBounds(clip, width, height, anchor.card, position);
            radius = Motion.mix(Motion.deviceCornerRadiusPx(panel), anchor.radius, position);
            detailContent.setAlpha(1f - segment(position, 0.06f, 0.55f));
            panel.setAlpha(1f - segment(position, 0.70f, 1f));
            if (movingIcon != null) {
                place(movingIcon, anchor.detailIcon, anchor.cardIcon, position);
                // Transfer the remaining artwork opacity to the actual destination icon.
                originIcon.setAlpha(originIconAlpha * segment(position, 0.70f, 1f));
            }
            if (movingTitle != null) {
                place(movingTitle.detailText, movingTitle.from, movingTitle.to, position);
                place(movingTitle.cardText, movingTitle.from, movingTitle.to, position);
                float textBlend = segment(position, 0.27f, 0.68f);
                movingTitle.detailText.setAlpha(Math.round(255 * (1f - textBlend)));
                movingTitle.cardText.setAlpha(Math.round(255 * textBlend));
                movingTitle.card.setAlpha(movingTitle.cardAlpha * segment(position, 0.70f, 1f));
            }
        } else {
            clip.set(0, 0, width, height);
            float scale = Motion.mix(1f, 0.88f, position);
            panel.setScaleX(scale);
            panel.setScaleY(scale);
            panel.setTranslationX(Motion.horizontalShift(panel, direction, density, position));
            panel.setTranslationY(Motion.verticalShift(panel, touchDelta, density, position));
            radius = Motion.mix(Motion.backStartRadiusPx(panel), Motion.backTargetRadiusPx(panel, density), position);
            panel.setAlpha(1f - segment(position, 0.55f, 1f));
        }
        panel.invalidateOutline();
    }

    private static void setBounds(Rect clip, int width, int height, Rect target, float t) {
        clip.set(blend(0, target.left, t), blend(0, target.top, t),
                blend(width, target.right, t), blend(height, target.bottom, t));
    }

    private static int blend(int from, int to, float t) { return Math.round(Motion.mix(from, to, t)); }

    private static void place(BitmapDrawable artwork, Rect from, Rect to, float t) {
        artwork.setBounds(blend(from.left, to.left, t), blend(from.top, to.top, t),
                blend(from.right, to.right, t), blend(from.bottom, to.bottom, t));
    }

    private static float segment(float progress, float start, float end) {
        return Math.max(0f, Math.min(1f, (progress - start) / (end - start)));
    }

    private void settle(float destination, long duration, Runnable finished) {
        cancelAnimator();
        var next = ValueAnimator.ofFloat(collapse, destination);
        animator = next;
        next.setDuration(duration);
        next.setInterpolator(Motion.EMPHASIZED_DECELERATE);
        next.addUpdateListener(frame -> draw((float) frame.getAnimatedValue()));
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator != animation) return;
                animator = null;
                finished.run();
            }
        });
        next.start();
    }

    private void cancelAnimator() {
        var running = animator;
        animator = null;
        if (running != null) running.cancel();
    }

    private void showFully() {
        if (movingIcon != null) {
            panel.getOverlay().remove(movingIcon);
            icon.setAlpha(detailIconAlpha);
            originIcon.setAlpha(originIconAlpha);
            movingIcon = null;
        }
        if (movingTitle != null) {
            panel.getOverlay().remove(movingTitle.detailText);
            panel.getOverlay().remove(movingTitle.cardText);
            movingTitle.detail.setAlpha(movingTitle.detailAlpha);
            movingTitle.card.setAlpha(movingTitle.cardAlpha);
            movingTitle = null;
        }
        anchor = null;
        collapse = 0f;
        touchDelta = 0f;
        panel.setAlpha(1f);
        panel.setScaleX(1f);
        panel.setScaleY(1f);
        panel.setTranslationX(0f);
        panel.setTranslationY(0f);
        panel.setClipToOutline(false);
        panel.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        if (detailContent != null) detailContent.setAlpha(1f);
    }

    private void finishSilent() {
        cancelAnimator();
        showFully();
        panel.setVisibility(View.GONE);
        panel.removeAllViews();
        scrim.setVisibility(View.GONE);
        scrim.setAlpha(0f);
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
        View previous = originCard;
        finishSilent();
        if (previous != null && previous.isShown() && previous.isFocusable()) previous.requestFocus();
        stateChanged.run();
    }

    private record Anchor(Rect card, float radius, Rect detailIcon, Rect cardIcon) {}
    private record SharedTitle(TextView detail, TextView card, float detailAlpha, float cardAlpha,
                               BitmapDrawable detailText, BitmapDrawable cardText, Rect from, Rect to) {}
}
