package org.sourcestore.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Rect;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import androidx.activity.BackEventCompat;
import androidx.core.view.OneShotPreDrawListener;

/**
 * Handles both Material Design 3 predictive back (with exact device-matched corners)
 * and directional layered push/pop page transitions so navigation always has clear spatial continuity.
 */
final class BackPreview {
    private static final long CANCEL_MS = 200;
    private static final long PUSH_MS = 280;

    private final ImageView behind;
    private final View scrim;
    private final View current;
    private final float density;
    private final LruCache<String, Snapshot> screens = new LruCache<>(28 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Snapshot snapshot) { return snapshot.image.getAllocationByteCount(); }
    };

    private boolean active;
    private boolean transitioning;
    private Runnable pendingEndAction;
    private OneShotPreDrawListener destinationFrame;
    private ValueAnimator anchoredMotion;
    private Anchor backAnchor;
    private final Rect clip = new Rect();
    private float[] pageContentAlphas;
    private float direction = 1f;
    private float initialTouchY;
    private float cornerRadius;
    private float startRadius;
    private float targetRadius;

    private final ViewOutlineProvider roundedOutline = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            if (clip.isEmpty()) outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
            else outline.setRoundRect(clip, cornerRadius);
        }
    };

    BackPreview(ImageView behind, View scrim, View current) {
        this.behind = behind;
        this.scrim = scrim;
        this.current = current;
        this.density = current.getResources().getDisplayMetrics().density;
        this.behind.setScaleType(ImageView.ScaleType.MATRIX);
    }

    boolean isActive() { return active; }
    boolean isTransitioning() { return transitioning; }

    /** Completes any in-flight commit/pop/push transition cleanly before starting a new navigation action. */
    void flushPending() {
        Runnable action = pendingEndAction;
        pendingEndAction = null;
        clear();
        if (action != null) action.run();
    }

    void remember(String key) {
        remember(key, null);
    }

    void remember(String key, View origin) {
        if (transitioning) flushPending();
        int width = current.getWidth(), height = current.getHeight();
        if (width <= 0 || height <= 0) return;
        float scale = Math.min(1f, Math.min(720f / width, 1440f / height));
        int bmpW = Math.max(1, Math.round(width * scale));
        int bmpH = Math.max(1, Math.round(height * scale));
        Bitmap image = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
        try {
            var canvas = new Canvas(image);
            canvas.scale(scale, scale);
            current.draw(canvas);
            screens.put(key, new Snapshot(image, capture(origin)));
        } catch (RuntimeException ignored) {
            image.recycle();
        }
    }

    private Anchor capture(View origin) {
        if (origin == null) return null;
        Rect bounds = new Rect();
        Rect pageBounds = new Rect();
        if (!origin.getGlobalVisibleRect(bounds) || !current.getGlobalVisibleRect(pageBounds)
                || !bounds.intersect(pageBounds)) return null;
        bounds.offset(-pageBounds.left, -pageBounds.top);
        float radius = origin instanceof com.google.android.material.card.MaterialCardView card ? card.getRadius()
                : origin instanceof com.google.android.material.chip.Chip ? bounds.height() / 2f : 20f * density;
        return new Anchor(bounds, radius);
    }

    private void showBehindBitmap(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            behind.setImageDrawable(null);
            behind.setVisibility(View.GONE);
            return;
        }
        behind.setImageBitmap(bitmap);
        int viewW = behind.getWidth() > 0 ? behind.getWidth() : current.getWidth();
        if (viewW > 0 && bitmap.getWidth() > 0) {
            float sx = (float) viewW / bitmap.getWidth();
            Matrix matrix = new Matrix();
            matrix.setScale(sx, sx);
            behind.setImageMatrix(matrix);
        }
        behind.setVisibility(View.VISIBLE);
    }

    /** Plays a spatial forward push: previous page glides slightly left behind a soft scrim while new page enters from right. */
    void animatePush(String previousKey) {
        flushPending();
        Snapshot previous = screens.get(previousKey);
        if (previous == null || current.getWidth() <= 0) return;
        int rtl = current.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
        transitioning = true;

        showBehindBitmap(previous.image);
        behind.setAlpha(1f);
        behind.setScaleX(1f);
        behind.setScaleY(1f);
        behind.setTranslationX(0f);

        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(0f);

        if (previous.anchor != null) {
            current.setAlpha(0f);
            destinationFrame = OneShotPreDrawListener.add(current, () -> {
                destinationFrame = null;
                playAnchored(previous.anchor, true);
            });
            return;
        }

        float enterDist = Math.min(current.getWidth() * 0.24f, 110f * density);
        current.setAlpha(0.15f);
        current.setTranslationX(enterDist * rtl);
        current.setTranslationZ(8f * density);

        behind.animate().translationX(-28f * density * rtl).scaleX(0.97f).scaleY(0.97f)
                .setDuration(PUSH_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        scrim.animate().alpha(0.16f).setDuration(PUSH_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        current.animate().alpha(1f).translationX(0f).translationZ(0f)
                .setDuration(PUSH_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE)
                .withEndAction(this::clear).start();
    }

    /** Plays a spatial reverse pop (e.g. tapping toolbar Back arrow): outgoing page exits right while destination glides in from left. */
    void animatePop(String destinationKey, Runnable swapToDestination, Runnable fallback) {
        flushPending();
        Snapshot dest = screens.get(destinationKey);
        if (dest == null || current.getWidth() <= 0) {
            fallback.run();
            return;
        }
        int rtl = current.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
        transitioning = true;
        pendingEndAction = swapToDestination;

        showBehindBitmap(dest.image);
        behind.setAlpha(1f);
        if (dest.anchor != null) {
            playAnchored(dest.anchor, false);
            return;
        }
        behind.setScaleX(0.97f);
        behind.setScaleY(0.97f);
        behind.setTranslationX(-28f * density * rtl);

        scrim.setVisibility(View.VISIBLE);
        scrim.setAlpha(0.16f);

        float exitDist = Math.min(current.getWidth() * 0.28f, 128f * density);
        current.setTranslationZ(8f * density);

        behind.animate().translationX(0f).scaleX(1f).scaleY(1f)
                .setDuration(Motion.PAGE_RETURN_MS).setInterpolator(Motion.RETURN_SETTLE).start();
        scrim.animate().alpha(0f).setDuration(Motion.PAGE_RETURN_MS).setInterpolator(Motion.RETURN_SETTLE).start();
        current.animate().alpha(0f).translationX(exitDist * rtl).translationZ(0f)
                .setDuration(Motion.PAGE_RETURN_MS).setInterpolator(Motion.RETURN_SETTLE)
                .withEndAction(this::revealDestination).withLayer().start();
    }

    void start(String destination, BackEventCompat event) {
        flushPending();
        Snapshot previous = screens.get(destination);
        active = true;
        transitioning = false;
        direction = event.getSwipeEdge() == BackEventCompat.EDGE_RIGHT ? -1f : 1f;
        initialTouchY = event.getTouchY();
        startRadius = Motion.backStartRadiusPx(current);
        targetRadius = Motion.backTargetRadiusPx(current, density);
        cornerRadius = startRadius;

        backAnchor = previous == null ? null : previous.anchor;
        showBehindBitmap(previous == null ? null : previous.image);
        behind.setAlpha(1f);
        if (backAnchor == null) {
            behind.setScaleX(Motion.BEHIND_START_SCALE);
            behind.setScaleY(Motion.BEHIND_START_SCALE);
            behind.setTranslationX(-Motion.BEHIND_PARALLAX_DP * density * direction);
        }

        scrim.setVisibility(previous == null ? View.GONE : View.VISIBLE);
        scrim.setAlpha(Motion.MAX_SCRIM_ALPHA);

        current.setOutlineProvider(roundedOutline);
        current.setClipToOutline(true);
        current.setTranslationZ(0f);
        current.invalidateOutline();
    }

    void progress(BackEventCompat event) {
        if (!active || transitioning) return;
        float p = Motion.progress(event.getProgress());
        float scale = 1f - (1f - Motion.MIN_BACK_SCALE) * p;
        current.setScaleX(scale);
        current.setScaleY(scale);
        current.setTranslationX(Motion.horizontalShift(current, direction, density, p));
        current.setTranslationY(Motion.verticalShift(current, event.getTouchY() - initialTouchY, density, p));
        current.setTranslationZ(Motion.BACK_ELEVATION_DP * density * p);
        cornerRadius = startRadius + (targetRadius - startRadius) * p;
        current.invalidateOutline();

        if (behind.getVisibility() == View.VISIBLE) {
            if (backAnchor == null) {
                float behindScale = Motion.mix(Motion.BEHIND_START_SCALE, 1f, p);
                behind.setScaleX(behindScale);
                behind.setScaleY(behindScale);
                behind.setTranslationX(-Motion.BEHIND_PARALLAX_DP * density * direction * (1f - p));
            }
            scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * (1f - p));
        }
    }

    void commit(Runnable swapToDestination, Runnable fallback) {
        if (!active || transitioning || behind.getVisibility() != View.VISIBLE) {
            flushPending();
            fallback.run();
            return;
        }
        transitioning = true;
        active = false;
        pendingEndAction = swapToDestination;
        if (backAnchor != null) {
            playAnchored(backAnchor, false);
            return;
        }

        behind.animate().scaleX(1f).scaleY(1f).translationX(0f)
                .setDuration(Motion.PAGE_RETURN_MS).setInterpolator(Motion.RETURN_SETTLE).start();
        scrim.animate().alpha(0f).setDuration(Motion.PAGE_RETURN_MS).setInterpolator(Motion.RETURN_SETTLE).start();
        current.animate().alpha(0f).scaleX(0.86f).scaleY(0.86f)
                .translationXBy(28f * density * direction)
                .setDuration(Motion.PAGE_RETURN_MS).setInterpolator(Motion.RETURN_SETTLE)
                .withEndAction(this::revealDestination).withLayer().start();
    }

    private void playAnchored(Anchor anchor, boolean opening) {
        int width = current.getWidth(), height = current.getHeight();
        float fromScale = current.getScaleX();
        float fromX = current.getTranslationX(), fromY = current.getTranslationY();
        float fromZ = current.getTranslationZ();
        float fromRadius = current.getOutlineProvider() == roundedOutline ? cornerRadius : Motion.backStartRadiusPx(current);
        float fromScrim = current.getOutlineProvider() == roundedOutline ? scrim.getAlpha() : 0f;
        current.setOutlineProvider(roundedOutline);
        current.setClipToOutline(true);
        scrim.setVisibility(View.VISIBLE);
        if (current instanceof ViewGroup page) {
            pageContentAlphas = new float[page.getChildCount()];
            for (int i = 0; i < pageContentAlphas.length; i++) pageContentAlphas[i] = page.getChildAt(i).getAlpha();
        }
        var motion = ValueAnimator.ofFloat(0f, 1f);
        anchoredMotion = motion;
        motion.setDuration(opening ? PUSH_MS : Motion.PAGE_RETURN_MS);
        motion.setInterpolator(Motion.RETURN_SETTLE);
        motion.addUpdateListener(anim -> {
            float elapsed = (float) anim.getAnimatedValue();
            float collapse = opening ? 1f - elapsed : elapsed;
            Rect target = anchor.bounds;
            clip.set(Math.round(target.left * collapse), Math.round(target.top * collapse),
                    Math.round(Motion.mix(width, target.right, collapse)), Math.round(Motion.mix(height, target.bottom, collapse)));
            cornerRadius = Motion.mix(fromRadius, anchor.radius, collapse);
            current.invalidateOutline();
            float scale = Motion.mix(fromScale, 1f, elapsed);
            current.setScaleX(scale);
            current.setScaleY(scale);
            current.setTranslationX(fromX * (1f - elapsed));
            current.setTranslationY(fromY * (1f - elapsed));
            current.setTranslationZ(fromZ * (1f - elapsed));
            current.setAlpha(1f - Math.max(0f, (collapse - 0.68f) / 0.32f));
            setPageContentAlpha(1f - Math.max(0f, Math.min(1f, (collapse - 0.17f) / 0.45f)));
            scrim.setAlpha(opening ? 0.18f * (1f - collapse) : fromScrim * (1f - elapsed));
        });
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (anchoredMotion != animation) return;
                anchoredMotion = null;
                if (opening) clear();
                else revealDestination();
            }
        });
        motion.start();
    }

    private void setPageContentAlpha(float alpha) {
        if (pageContentAlphas == null || !(current instanceof ViewGroup page)) return;
        for (int i = 0; i < Math.min(pageContentAlphas.length, page.getChildCount()); i++) {
            page.getChildAt(i).setAlpha(pageContentAlphas[i] * alpha);
        }
    }

    private void revealDestination() {
        Runnable action = pendingEndAction;
        pendingEndAction = null;
        if (action != null) action.run();
        if (transitioning) destinationFrame = OneShotPreDrawListener.add(current, this::clear);
    }

    void cancel() {
        if (!active || transitioning) return;
        active = false;
        transitioning = true;
        if (backAnchor == null) {
            behind.animate().scaleX(Motion.BEHIND_START_SCALE).scaleY(Motion.BEHIND_START_SCALE)
                    .translationX(-Motion.BEHIND_PARALLAX_DP * density * direction)
                    .setDuration(CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        }
        scrim.animate().alpha(Motion.MAX_SCRIM_ALPHA)
                .setDuration(CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        current.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).translationZ(0f)
                .setDuration(CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE)
                .withEndAction(this::clear).start();
    }

    void clear() {
        setPageContentAlpha(1f);
        pageContentAlphas = null;
        if (anchoredMotion != null) {
            var motion = anchoredMotion;
            anchoredMotion = null;
            motion.cancel();
        }
        if (destinationFrame != null) {
            destinationFrame.removeListener();
            destinationFrame = null;
        }
        active = false;
        transitioning = false;
        pendingEndAction = null;
        backAnchor = null;
        clip.setEmpty();
        cornerRadius = 0f;
        current.animate().cancel();
        current.setAlpha(1f);
        current.setScaleX(1f);
        current.setScaleY(1f);
        current.setTranslationX(0f);
        current.setTranslationY(0f);
        current.setTranslationZ(0f);
        current.setClipToOutline(false);
        current.setOutlineProvider(ViewOutlineProvider.BACKGROUND);

        behind.animate().cancel();
        behind.setVisibility(View.GONE);
        behind.setAlpha(1f);
        behind.setScaleX(1f);
        behind.setScaleY(1f);
        behind.setTranslationX(0f);
        behind.setImageDrawable(null);

        scrim.animate().cancel();
        scrim.setVisibility(View.GONE);
        scrim.setAlpha(0f);
    }

    private record Snapshot(Bitmap image, Anchor anchor) {}
    private record Anchor(Rect bounds, float radius) {}
}
