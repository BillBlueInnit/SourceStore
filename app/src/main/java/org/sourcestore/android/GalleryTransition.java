package org.sourcestore.android;

import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

final class GalleryTransition extends View {
    private final Drawable photo;
    private final RectF from, to, frame = new RectF();
    private final Path path = new Path();
    private final float fromRadius, toRadius;
    private float progress;

    private GalleryTransition(FrameLayout root, Drawable photo, RectF from, RectF to,
                              float fromRadius, float toRadius) {
        super(root.getContext());
        this.photo = photo.getConstantState() == null ? photo : photo.getConstantState().newDrawable(getResources()).mutate();
        this.from = from;
        this.to = to;
        this.fromRadius = fromRadius;
        this.toRadius = toRadius;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static boolean play(FrameLayout root, Drawable photo, RectF target, ImageView thumb,
                        float radius, boolean opening, Runnable end) {
        Rect visible = new Rect();
        if (!opening && thumb != null && thumb.isShown() && !thumb.getLocalVisibleRect(visible)) {
            thumb.requestRectangleOnScreen(new Rect(0, 0, thumb.getWidth(), thumb.getHeight()), true);
        }
        if (photo == null || thumb == null || !thumb.isShown() || !thumb.getLocalVisibleRect(visible)
                || target.isEmpty()) return false;
        int[] rootLocation = new int[2], thumbLocation = new int[2];
        root.getLocationOnScreen(rootLocation);
        thumb.getLocationOnScreen(thumbLocation);
        RectF small = new RectF(thumbLocation[0] - rootLocation[0], thumbLocation[1] - rootLocation[1],
                thumbLocation[0] - rootLocation[0] + thumb.getWidth(),
                thumbLocation[1] - rootLocation[1] + thumb.getHeight());
        Drawable thumbnail = thumb.getDrawable();
        if (thumbnail != null && thumbnail.getIntrinsicWidth() > 0 && thumbnail.getIntrinsicHeight() > 0) {
            var art = new RectF(0, 0, thumbnail.getIntrinsicWidth(), thumbnail.getIntrinsicHeight());
            thumb.getImageMatrix().mapRect(art);
            art.offset(small.left, small.top);
            if (!small.intersect(art)) return false;
        }
        RectF visibleScreen = new RectF(visible);
        visibleScreen.offset(thumbLocation[0] - rootLocation[0], thumbLocation[1] - rootLocation[1]);
        if (!small.intersect(visibleScreen) || small.width() < 20 || small.height() < 20) return false;

        var overlay = new GalleryTransition(root, photo, opening ? small : target, opening ? target : small,
                opening ? radius : 0, opening ? 0 : radius);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        Motion.spatialSpring(opening, position -> {
            overlay.progress = position;
            overlay.invalidate();
        }, () -> {
            root.removeView(overlay);
            end.run();
        });
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        frame.set(Motion.mix(from.left, to.left, progress), Motion.mix(from.top, to.top, progress),
                Motion.mix(from.right, to.right, progress), Motion.mix(from.bottom, to.bottom, progress));
        float radius = Math.max(0f, Motion.mix(fromRadius, toRadius, progress));
        path.reset();
        path.addRoundRect(frame, radius, radius, Path.Direction.CW);
        int saved = canvas.save();
        canvas.clipPath(path);
        int width = photo.getIntrinsicWidth(), height = photo.getIntrinsicHeight();
        if (width > 0 && height > 0) {
            float scale = Math.max(frame.width() / width, frame.height() / height);
            float x = frame.centerX() - width * scale * 0.5f;
            float y = frame.top;
            Rect old = new Rect(photo.getBounds());
            photo.setBounds((int) x, (int) y, (int) (x + width * scale), (int) (y + height * scale));
            photo.draw(canvas);
            photo.setBounds(old);
        }
        canvas.restoreToCount(saved);
    }
}
