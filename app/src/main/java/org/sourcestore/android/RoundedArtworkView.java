package org.sourcestore.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

/** Clips artwork identically on screen and in software-rendered back previews. */
public final class RoundedArtworkView extends AppCompatImageView {
    private final Path corners = new Path();

    public RoundedArtworkView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onSizeChanged(int width, int height, int previousWidth, int previousHeight) {
        super.onSizeChanged(width, height, previousWidth, previousHeight);
        corners.reset();
        float radius = Math.min(width, height) * 0.25f;
        corners.addRoundRect(new RectF(0, 0, width, height), radius, radius, Path.Direction.CW);
    }

    @Override public void draw(Canvas canvas) {
        int saved = canvas.save();
        canvas.clipPath(corners);
        super.draw(canvas);
        canvas.restoreToCount(saved);
    }
}
