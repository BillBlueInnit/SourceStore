package org.sourcestore.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Outline;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;

import androidx.appcompat.widget.AppCompatImageView;

/** Clips artwork identically on screen and in software-rendered back previews. */
public final class RoundedArtworkView extends AppCompatImageView {
    private final Path corners = new Path();

    public RoundedArtworkView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        Math.min(view.getWidth(), view.getHeight()) * IconImages.CORNER_FRACTION);
            }
        });
        setClipToOutline(true);
    }

    @Override protected void onSizeChanged(int width, int height, int previousWidth, int previousHeight) {
        super.onSizeChanged(width, height, previousWidth, previousHeight);
        corners.reset();
        float radius = Math.min(width, height) * IconImages.CORNER_FRACTION;
        corners.addRoundRect(new RectF(0, 0, width, height), radius, radius, Path.Direction.CW);
    }

    @Override public void draw(Canvas canvas) {
        if (canvas.isHardwareAccelerated()) {
            super.draw(canvas);
            return;
        }
        int saved = canvas.save();
        canvas.clipPath(corners);
        super.draw(canvas);
        canvas.restoreToCount(saved);
    }
}
