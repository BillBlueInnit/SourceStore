package org.sourcestore.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.util.LruCache;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

/** Keeps previews of the previous visible page in memory only. */
final class BackPreview {
    private final ImageView behind;
    private final View current;
    private final float density;
    private final LruCache<String, Bitmap> screens = new LruCache<>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap image) { return image.getAllocationByteCount(); }
    };
    private boolean active;
    private float direction;

    BackPreview(ImageView behind, View current) {
        this.behind = behind;
        this.current = current;
        density = current.getResources().getDisplayMetrics().density;
    }

    void remember(String key) {
        int width = current.getWidth(), height = current.getHeight();
        if (width <= 0 || height <= 0) return;
        float scale = Math.min(1f, Math.min(640f / width, 1_220f / height));
        Bitmap image = Bitmap.createBitmap(Math.round(width * scale), Math.round(height * scale), Bitmap.Config.ARGB_8888);
        try {
            var canvas = new Canvas(image);
            canvas.scale(scale, scale);
            current.draw(canvas);
            screens.put(key, image);
        } catch (IllegalArgumentException ignored) {
            image.recycle();
        }
    }

    void start(String destination, boolean fromRight) {
        clear();
        Bitmap previous = screens.get(destination);
        active = true;
        direction = fromRight ? -1f : 1f;
        behind.setImageBitmap(previous);
        behind.setVisibility(previous == null ? View.GONE : View.VISIBLE);
        current.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 24 * density);
            }
        });
        current.setClipToOutline(true);
    }

    void progress(float progress) {
        if (!active) return;
        current.setScaleX(1f - 0.10f * progress);
        current.setScaleY(1f - 0.10f * progress);
        current.setTranslationX(Math.min(170 * density, current.getWidth() * 0.35f) * direction * progress);
        behind.setAlpha(progress * 0.6f + 0.4f);
    }

    void cancel() {
        if (!active) return;
        active = false;
        current.animate().scaleX(1f).scaleY(1f).translationX(0f).setDuration(160)
                .withEndAction(this::clear).start();
    }

    void clear() {
        active = false;
        current.animate().cancel();
        current.setScaleX(1);
        current.setScaleY(1);
        current.setTranslationX(0);
        current.setClipToOutline(false);
        current.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        behind.setVisibility(View.GONE);
        behind.setAlpha(1);
        behind.setImageDrawable(null);
    }
}
