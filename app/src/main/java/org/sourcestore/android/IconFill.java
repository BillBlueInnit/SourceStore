package org.sourcestore.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import androidx.annotation.NonNull;

import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class IconFill extends BitmapTransformation {
    private static final byte[] KEY = "org.sourcestore.android.icon-fill.v1".getBytes(StandardCharsets.UTF_8);
    private static final int NEUTRAL = 0xffe4e8e0;
    static final IconFill INSTANCE = new IconFill();

    @NonNull @Override protected Bitmap transform(@NonNull BitmapPool pool, @NonNull Bitmap original, int width, int height) {
        Bitmap full = pool.get(width, height, Bitmap.Config.ARGB_8888);
        draw(original, full);
        return full;
    }

    static void draw(Bitmap original, Bitmap full) {
        Rect content = opaqueBounds(original);
        int width = full.getWidth();
        int height = full.getHeight();
        var canvas = new Canvas(full);
        canvas.drawColor(edgeColor(original, content));
        if (content.isEmpty()) return;

        float ratio = (float) content.width() / content.height();
        // For nearly square icon artwork, fill the tile. Keep an unusually wide or tall mark readable.
        float scale = ratio >= 0.85f && ratio <= 1.18f
                ? Math.max((float) width / content.width(), (float) height / content.height())
                : Math.min((float) width / content.width(), (float) height / content.height()) * 0.94f;
        float targetWidth = content.width() * scale;
        float targetHeight = content.height() * scale;
        var target = new RectF((width - targetWidth) / 2, (height - targetHeight) / 2,
                (width + targetWidth) / 2, (height + targetHeight) / 2);
        canvas.drawBitmap(original, content, target, new Paint(Paint.FILTER_BITMAP_FLAG));
    }

    private static Rect opaqueBounds(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (!bitmap.hasAlpha()) return new Rect(0, 0, width, height);
        int left = width, top = height, right = 0, bottom = 0;
        int[] pixels = new int[width];
        for (int y = 0; y < height; y++) {
            bitmap.getPixels(pixels, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                if ((pixels[x] >>> 24) < 48) continue;
                left = Math.min(left, x);
                right = Math.max(right, x + 1);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y + 1);
            }
        }
        return new Rect(left, top, right, bottom);
    }

    private static int edgeColor(Bitmap bitmap, Rect box) {
        if (box.isEmpty()) return NEUTRAL;
        int x = box.centerX(), y = box.centerY();
        int dx = Math.max(1, box.width() / 12), dy = Math.max(1, box.height() / 12);
        int[] edges = {bitmap.getPixel(x, Math.min(box.bottom - 1, box.top + dy)),
                bitmap.getPixel(x, Math.max(box.top, box.bottom - 1 - dy)),
                bitmap.getPixel(Math.min(box.right - 1, box.left + dx), y),
                bitmap.getPixel(Math.max(box.left, box.right - 1 - dx), y)};
        int red = 0, green = 0, blue = 0, count = 0;
        for (int color : edges) {
            if (Color.alpha(color) < 224) continue;
            red += Color.red(color);
            green += Color.green(color);
            blue += Color.blue(color);
            count++;
        }
        return count == 0 ? NEUTRAL : Color.rgb(red / count, green / count, blue / count);
    }

    @Override public boolean equals(Object other) { return other instanceof IconFill; }
    @Override public int hashCode() { return 0x1cf111; }
    @Override public void updateDiskCacheKey(@NonNull MessageDigest digest) { digest.update(KEY); }
}
