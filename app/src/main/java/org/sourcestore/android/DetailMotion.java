package org.sourcestore.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.BackEventCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import java.util.function.BooleanSupplier;

/** Previews the full detail surface and morphs to the source card after commit. */
final class DetailMotion {
    private final FrameLayout panel;
    private final View scrim;
    private final View browse;
    private final ViewGroup overlayHost;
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
    private float previewProgress;
    private float direction = 1f;
    private float touchStart;
    private float touchDelta;
    private boolean closing;
    private boolean previewing;
    private PreviewPose returnStart;
    private ValueAnimator animator;
    private Runnable pendingContent;

    private final ViewOutlineProvider outlineProvider = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            outline.setRoundRect(clip.left, clip.top, clip.right, clip.bottom, radius);
        }
    };

    DetailMotion(FrameLayout panel, View scrim, View browse, BooleanSupplier animated, Runnable stateChanged) {
        this.panel = panel;
        this.scrim = scrim;
        this.browse = browse;
        this.overlayHost = (ViewGroup) panel.getParent();
        this.animated = animated;
        this.stateChanged = stateChanged;
        density = panel.getResources().getDisplayMetrics().density;
    }

    boolean showing() { return panel.getVisibility() == View.VISIBLE; }
    View currentView() { return detailView; }

    void updateContent(View view, Runnable update) {
        if (detailView != view || closing) return;
        if (previewing || animator != null || panel.getAlpha() == 0f) pendingContent = update;
        else update.run();
    }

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
            animate(1f, 0f, 320, Motion.EMPHASIZED_DECELERATE, this::draw, this::finishOpening);
        });
    }

    void beginPreview(BackEventCompat event) {
        if (!showing() || closing || !animated.getAsBoolean()) return;
        cancelAnimator();
        if (anchor != null || collapse != 0f || panel.getAlpha() != 1f) showFully();
        previewing = true;
        direction = event.getSwipeEdge() == BackEventCompat.EDGE_RIGHT ? -1f : 1f;
        touchStart = event.getTouchY() - touchDelta;
        drawPreview(previewProgress);
    }

    void previewProgress(BackEventCompat event) {
        if (!previewing || closing) return;
        touchDelta = event.getTouchY() - touchStart;
        drawPreview(Motion.progress(event.getProgress()));
    }

    void cancelPreview() {
        if (!previewing || closing) return;
        previewing = false;
        animate(previewProgress, 0f, 230, Motion.RETURN_SETTLE, this::drawPreview, this::finishOpening);
    }

    void dismiss(boolean animate) {
        if (!showing() || closing) return;
        if (!animate || !animated.getAsBoolean()) {
            finish();
            return;
        }
        closing = true;
        cancelAnimator();
        previewing = false;
        if (collapse == 0f && anchor == null) {
            returnStart = new PreviewPose(panel.getScaleX(), panel.getTranslationX(), panel.getTranslationY(),
                    panel.getTranslationZ(), previewProgress == 0f ? Motion.backStartRadiusPx(panel) : radius,
                    previewProgress == 0f ? Motion.MAX_SCRIM_ALPHA : scrim.getAlpha());
            // Measure both endpoints in the untransformed panel's coordinate space.
            transformPanel(1f, 0f, 0f, 0f);
            startPath();
            draw(0f);
        }
        animate(collapse, 1f, Motion.DETAIL_RETURN_MS, Motion.RETURN_SETTLE, this::draw, this::finish);
    }

    private void drawPreview(float progress) {
        previewProgress = progress;
        clip.set(0, 0, panel.getWidth(), panel.getHeight());
        radius = Motion.mix(Motion.backStartRadiusPx(panel), Motion.backTargetRadiusPx(panel, density), progress);
        transformPanel(Motion.mix(1f, Motion.MIN_BACK_SCALE, progress),
                Motion.horizontalShift(panel, direction, density, progress),
                Motion.verticalShift(panel, touchDelta, density, progress),
                Motion.BACK_ELEVATION_DP * density * progress);
        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * (1f - progress));
        applyOutline();
    }

    private void transformPanel(float scale, float x, float y, float elevation) {
        panel.setScaleX(scale);
        panel.setScaleY(scale);
        panel.setTranslationX(x);
        panel.setTranslationY(y);
        panel.setTranslationZ(elevation);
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
        overlayHost.getOverlay().add(movingIcon);
        detailIconAlpha = icon.getAlpha();
        originIconAlpha = originIcon.getAlpha();
        icon.setAlpha(0f);
        originIcon.setAlpha(0f);
    }

    private void prepareTitle() {
        TextView title = detailView.findViewById(R.id.detail_name);
        if (title == null || TextUtils.isEmpty(title.getText())) return;
        TextView cardTitle = originCard.findViewById(R.id.name);
        if (cardTitle == null || !TextUtils.equals(title.getText(), cardTitle.getText())) return;
        Rect from = fullBounds(title);
        Rect to = fullBounds(cardTitle);
        Layout layout = title.getLayout();
        Layout cardLayout = cardTitle.getLayout();
        if (from == null || to == null || !singleUnbrokenLine(layout) || !singleUnbrokenLine(cardLayout)) return;
        movingTitle = new SharedTitle(title, cardTitle, layout, textPosition(title, from), textPosition(cardTitle, to));
        movingTitle.setBounds(0, 0, overlayHost.getWidth(), overlayHost.getHeight());
        overlayHost.getOverlay().add(movingTitle);
    }

    private static boolean singleUnbrokenLine(Layout layout) {
        return layout != null && layout.getLineCount() == 1 && layout.getEllipsisCount(0) == 0;
    }

    private static TextPosition textPosition(TextView view, Rect bounds) {
        return new TextPosition(bounds.left + view.getCompoundPaddingLeft() + view.getLayout().getLineLeft(0),
                bounds.top + view.getBaseline(), view.getTextSize(), view.getCurrentTextColor());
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
        float startScrim = returnStart == null ? Motion.MAX_SCRIM_ALPHA : returnStart.scrim;
        float startRadius = returnStart == null ? Motion.backStartRadiusPx(panel) : returnStart.radius;
        scrim.setAlpha(startScrim * (1f - position));
        if (anchor != null) {
            if (returnStart != null) {
                transformPanel(Motion.mix(returnStart.scale, 1f, position), returnStart.x * (1f - position),
                        returnStart.y * (1f - position), returnStart.z * (1f - position));
            }
            setBounds(clip, width, height, anchor.card, position);
            radius = Motion.mix(startRadius, anchor.radius, position);
            detailContent.setAlpha(1f - segment(position, 0.06f, 0.55f));
            panel.setAlpha(1f - segment(position, 0.70f, 1f));
            float scale = panel.getScaleX();
            float x = panel.getLeft() + panel.getTranslationX() + panel.getPivotX() * (1f - scale);
            float y = panel.getTop() + panel.getTranslationY() + panel.getPivotY() * (1f - scale);
            if (movingIcon != null) {
                Rect from = anchor.detailIcon;
                Rect to = anchor.cardIcon;
                movingIcon.setBounds(
                        Math.round(x + scale * Motion.mix(from.left, to.left, position)),
                        Math.round(y + scale * Motion.mix(from.top, to.top, position)),
                        Math.round(x + scale * Motion.mix(from.right, to.right, position)),
                        Math.round(y + scale * Motion.mix(from.bottom, to.bottom, position)));
            }
            if (movingTitle != null) movingTitle.position(position, scale, x, y);
        } else {
            clip.set(0, 0, width, height);
            PreviewPose start = returnStart == null ? new PreviewPose(1f, 0f, 0f, 0f, startRadius, startScrim) : returnStart;
            transformPanel(Motion.mix(start.scale, 0.88f, position),
                    Motion.mix(start.x, Motion.horizontalShift(panel, direction, density, 1f), position),
                    start.y * (1f - position), start.z * (1f - position));
            radius = Motion.mix(startRadius, Motion.backTargetRadiusPx(panel, density), position);
            panel.setAlpha(1f - segment(position, 0.55f, 1f));
        }
        applyOutline();
    }

    private void applyOutline() {
        if (panel.getOutlineProvider() != outlineProvider) {
            panel.setOutlineProvider(outlineProvider);
            panel.setClipToOutline(true);
        }
        panel.invalidateOutline();
    }

    private static void setBounds(Rect clip, int width, int height, Rect target, float t) {
        clip.set(blend(0, target.left, t), blend(0, target.top, t),
                blend(width, target.right, t), blend(height, target.bottom, t));
    }

    private static int blend(int from, int to, float t) { return Math.round(Motion.mix(from, to, t)); }

    private static float segment(float progress, float start, float end) {
        return Math.max(0f, Math.min(1f, (progress - start) / (end - start)));
    }

    private void animate(float start, float destination, long duration, android.animation.TimeInterpolator curve,
                         java.util.function.Consumer<Float> frame, Runnable finished) {
        cancelAnimator();
        var next = ValueAnimator.ofFloat(start, destination);
        animator = next;
        next.setDuration(duration);
        next.setInterpolator(curve);
        next.addUpdateListener(value -> frame.accept((float) value.getAnimatedValue()));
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
            overlayHost.getOverlay().remove(movingIcon);
            icon.setAlpha(detailIconAlpha);
            originIcon.setAlpha(originIconAlpha);
            movingIcon = null;
        }
        if (movingTitle != null) {
            overlayHost.getOverlay().remove(movingTitle);
            movingTitle.restore();
            movingTitle = null;
        }
        anchor = null;
        returnStart = null;
        collapse = 0f;
        previewProgress = 0f;
        touchDelta = 0f;
        panel.setAlpha(1f);
        transformPanel(1f, 0f, 0f, 0f);
        panel.setClipToOutline(false);
        panel.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        if (detailContent != null) detailContent.setAlpha(1f);
    }

    private void finishOpening() {
        showFully();
        Runnable update = pendingContent;
        pendingContent = null;
        if (update != null) update.run();
    }

    private void finishSilent() {
        cancelAnimator();
        showFully();
        panel.setVisibility(View.GONE);
        panel.removeAllViews();
        pendingContent = null;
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
    private record PreviewPose(float scale, float x, float y, float z, float radius, float scrim) {}
    private record TextPosition(float x, float baseline, float size, int color) {}

    private static final class SharedTitle extends Drawable {
        private final TextView detail;
        private final TextView card;
        private final Layout layout;
        private final TextPosition from;
        private final TextPosition to;
        private final float detailAlpha;
        private final float cardAlpha;
        private float progress;
        private float scale;
        private float x;
        private float y;

        SharedTitle(TextView detail, TextView card, Layout layout, TextPosition from, TextPosition to) {
            this.detail = detail;
            this.card = card;
            this.layout = layout;
            this.from = from;
            this.to = to;
            detailAlpha = detail.getAlpha();
            cardAlpha = card.getAlpha();
            detail.setAlpha(0f);
            card.setAlpha(0f);
        }

        void position(float progress, float scale, float x, float y) {
            this.progress = progress;
            this.scale = scale;
            this.x = x;
            this.y = y;
            invalidateSelf();
        }

        void restore() {
            detail.setAlpha(detailAlpha);
            card.setAlpha(cardAlpha);
        }

        @Override public void draw(Canvas canvas) {
            float textScale = scale * Motion.mix(from.size, to.size, progress) / from.size;
            var paint = layout.getPaint();
            int originalColor = paint.getColor();
            int saved = canvas.save();
            canvas.translate(x + scale * Motion.mix(from.x, to.x, progress),
                    y + scale * Motion.mix(from.baseline, to.baseline, progress));
            canvas.scale(textScale, textScale);
            canvas.translate(-layout.getLineLeft(0), -layout.getLineBaseline(0));
            paint.setColor(ColorUtils.blendARGB(from.color, to.color, progress));
            layout.draw(canvas);
            paint.setColor(originalColor);
            canvas.restoreToCount(saved);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
