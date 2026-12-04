package org.sourcestore.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.util.LruCache;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import androidx.activity.BackEventCompat;

/** Material Design 3 native-style predictive back preview for in-app navigation. */
final class BackPreview {
    private static final long CANCEL_MS = 200;
    private static final long COMMIT_MS = 180;
    private final ImageView behind;
    private final View scrim;
    private final View current;
    private final float density;
    private final LruCache<String, Bitmap> screens = new LruCache<>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap image) { return image.getAllocationByteCount(); }
    };
    private boolean active;
    private boolean committing;
    private float direction;
    private float initialTouchY;
    private float cornerRadius;
    private float targetRadius;

    private final ViewOutlineProvider roundedOutline = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
        }
    };

    BackPreview(ImageView behind, View scrim, View current) {
        this.behind = behind;
        this.scrim = scrim;
        this.current = current;
        density = current.getResources().getDisplayMetrics().density;
    }

    boolean isActive() { return active; }

    void remember(String key) {
        int width = current.getWidth(), height = current.getHeight();
        if (width <= 0 || height <= 0) return;
        float scale = Math.min(1f, Math.min(1080f / width, 2200f / height));
        int bmpW = Math.max(1, Math.round(width * scale));
        int bmpH = Math.max(1, Math.round(height * scale));
        Bitmap image = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
        try {
            var canvas = new Canvas(image);
            canvas.scale(scale, scale);
            current.draw(canvas);
            screens.put(key, image);
        } catch (RuntimeException ignored) {
            image.recycle();
        }
    }

    void start(String destination, BackEventCompat event) {
        clear();
        Bitmap previous = screens.get(destination);
        active = true;
        committing = false;
        direction = event.getSwipeEdge() == BackEventCompat.EDGE_RIGHT ? -1f : 1f;
        initialTouchY = event.getTouchY();
        cornerRadius = 0f;
        targetRadius = Motion.displayCornerRadius(current, Motion.BACK_CORNER_DP * density);

        behind.setImageBitmap(previous);
        behind.setVisibility(previous == null ? View.GONE : View.VISIBLE);
        behind.setAlpha(1f);
        behind.setScaleX(Motion.BEHIND_START_SCALE);
        behind.setScaleY(Motion.BEHIND_START_SCALE);
        behind.setTranslationX(-Motion.BEHIND_PARALLAX_DP * density * direction);

        scrim.setVisibility(previous == null ? View.GONE : View.VISIBLE);
        scrim.setAlpha(Motion.MAX_SCRIM_ALPHA);

        current.setOutlineProvider(roundedOutline);
        current.setClipToOutline(true);
        current.setTranslationZ(0f);
    }

    void progress(BackEventCompat event) {
        if (!active || committing) return;
        float p = Motion.progress(event.getProgress());
        float scale = 1f - (1f - Motion.MIN_BACK_SCALE) * p;
        current.setScaleX(scale);
        current.setScaleY(scale);
        current.setTranslationX(Motion.horizontalShift(current, direction, density, p));
        current.setTranslationY(Motion.verticalShift(current, event.getTouchY() - initialTouchY, density, p));
        current.setTranslationZ(Motion.BACK_ELEVATION_DP * density * p);
        cornerRadius = targetRadius * p;
        current.invalidateOutline();

        if (behind.getVisibility() == View.VISIBLE) {
            float behindScale = Motion.BEHIND_START_SCALE + (1f - Motion.BEHIND_START_SCALE) * p;
            behind.setScaleX(behindScale);
            behind.setScaleY(behindScale);
            behind.setTranslationX(-Motion.BEHIND_PARALLAX_DP * density * direction * (1f - p));
            scrim.setAlpha(Motion.MAX_SCRIM_ALPHA * (1f - p));
        }
    }

    void commit(Runnable swapToDestination) {
        if (!active || committing) {
            clear();
            swapToDestination.run();
            return;
        }
        committing = true;
        active = false;
        behind.animate().scaleX(1f).scaleY(1f).translationX(0f)
                .setDuration(COMMIT_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        scrim.animate().alpha(0f).setDuration(COMMIT_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        current.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f)
                .translationXBy(20f * density * direction)
                .setDuration(COMMIT_MS).setInterpolator(Motion.EMPHASIZED_ACCELERATE)
                .withEndAction(() -> {
                    swapToDestination.run();
                    clear();
                }).start();
    }

    void cancel() {
        if (!active || committing) return;
        active = false;
        behind.animate().scaleX(Motion.BEHIND_START_SCALE).scaleY(Motion.BEHIND_START_SCALE)
                .translationX(-Motion.BEHIND_PARALLAX_DP * density * direction)
                .setDuration(CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        scrim.animate().alpha(Motion.MAX_SCRIM_ALPHA)
                .setDuration(CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        current.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).translationZ(0f)
                .setDuration(CANCEL_MS).setInterpolator(Motion.EMPHASIZED_DECELERATE)
                .withEndAction(this::clear).start();
    }

    void clear() {
        active = false;
        committing = false;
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
}
