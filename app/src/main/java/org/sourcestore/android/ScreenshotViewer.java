package org.sourcestore.android;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.util.List;

/**
 * Full-screen screenshot viewer:
 * - Phone: horizontal swipeable pager with 100% screen-width images, vertical pan for tall
 *   screenshots, pinch-to-zoom, and double-tap zoom.
 * - Tablet: continuous free-scrolling multi-image horizontal strip (~3 screenshots visible at once),
 *   with tap-to-zoom single-image inspection.
 */
final class ScreenshotViewer {
    private ScreenshotViewer() {}

    static void show(Context context, List<String> urls, int startIndex, boolean tablet) {
        if (urls == null || urls.isEmpty()) return;
        int safeStart = Math.max(0, Math.min(startIndex, urls.size() - 1));

        Dialog dialog = new Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        var root = new FrameLayout(context);
        root.setBackgroundColor(Color.argb(245, 10, 12, 12));

        var recycler = new RecyclerView(context);
        recycler.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        var lm = new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false);
        recycler.setLayoutManager(lm);
        recycler.setItemViewCacheSize(4);
        root.addView(recycler);

        float density = context.getResources().getDisplayMetrics().density;
        int dp12 = Math.round(12 * density);
        int dp16 = Math.round(16 * density);
        int dp48 = Math.round(48 * density);

        var topBar = new FrameLayout(context);
        var topBarLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        topBar.setLayoutParams(topBarLp);
        topBar.setPadding(dp12, dp12, dp12, dp12);

        var close = new ImageButton(context);
        close.setLayoutParams(new FrameLayout.LayoutParams(dp48, dp48, Gravity.START | Gravity.CENTER_VERTICAL));
        var closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(Color.argb(130, 0, 0, 0));
        close.setBackground(closeBg);
        close.setImageResource(R.drawable.ic_back);
        close.setColorFilter(Color.WHITE);
        close.setContentDescription(context.getString(R.string.back));
        close.setOnClickListener(v -> dialog.dismiss());
        topBar.addView(close);

        var counter = new TextView(context);
        var counterLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        counter.setLayoutParams(counterLp);
        counter.setTextColor(Color.WHITE);
        counter.setTextSize(14f);
        counter.setPadding(dp16, Math.round(6 * density), dp16, Math.round(6 * density));
        var pill = new GradientDrawable();
        pill.setColor(Color.argb(145, 0, 0, 0));
        pill.setCornerRadius(99 * density);
        counter.setBackground(pill);
        topBar.addView(counter);
        root.addView(topBar);

        if (tablet) {
            counter.setText("应用截图 · 共 " + urls.size() + " 张");
            int screenW = context.getResources().getDisplayMetrics().widthPixels;
            int screenH = context.getResources().getDisplayMetrics().heightPixels;
            int sidePad = Math.round(24 * density);
            int gap = Math.round(16 * density);
            int cardWidth = Math.max(Math.round(260 * density), (screenW - sidePad * 2 - gap * 2) / 3);
            int cardHeight = Math.round(screenH * 0.80f);
            float radius = 20 * density;

            recycler.setClipToPadding(false);
            recycler.setPadding(sidePad, Math.round(72 * density), sidePad, Math.round(28 * density));
            recycler.setAdapter(new TabletAdapter(context, urls, cardWidth, cardHeight, gap, radius,
                    index -> showSingleZoom(context, urls, index)));
            recycler.scrollToPosition(safeStart);
        } else {
            counter.setText((safeStart + 1) + " / " + urls.size());
            var snap = new PagerSnapHelper();
            snap.attachToRecyclerView(recycler);
            recycler.setAdapter(new PhonePagerAdapter(context, urls, dialog::dismiss));
            recycler.scrollToPosition(safeStart);
            recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                    View snapped = snap.findSnapView(lm);
                    if (snapped != null) {
                        int pos = lm.getPosition(snapped);
                        if (pos >= 0 && pos < urls.size()) counter.setText((pos + 1) + " / " + urls.size());
                    }
                }
            });
        }

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            topBar.setPadding(dp12 + bars.left, dp12 + bars.top, dp12 + bars.right, dp12);
            return insets;
        });

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    /** Single-image zoom overlay when tapping an image from tablet multi-image gallery. */
    private static void showSingleZoom(Context context, List<String> urls, int startIndex) {
        show(context, urls, startIndex, false);
    }

    private static final class PhonePagerAdapter extends RecyclerView.Adapter<Holder> {
        private final Context context;
        private final List<String> urls;
        private final Runnable onDismiss;

        PhonePagerAdapter(Context context, List<String> urls, Runnable onDismiss) {
            this.context = context;
            this.urls = urls;
            this.onDismiss = onDismiss;
        }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            var view = new ZoomImageView(parent.getContext(), onDismiss);
            view.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return new Holder(view);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            ZoomImageView view = (ZoomImageView) holder.itemView;
            view.resetZoom();
            Glide.with(context).load(urls.get(position)).into(view);
        }

        @Override public int getItemCount() { return urls.size(); }
    }

    private static final class TabletAdapter extends RecyclerView.Adapter<Holder> {
        private final Context context;
        private final List<String> urls;
        private final int cardWidth;
        private final int cardHeight;
        private final int gap;
        private final float radius;
        private final java.util.function.IntConsumer onTap;

        TabletAdapter(Context context, List<String> urls, int cardWidth, int cardHeight, int gap,
                      float radius, java.util.function.IntConsumer onTap) {
            this.context = context;
            this.urls = urls;
            this.cardWidth = cardWidth;
            this.cardHeight = cardHeight;
            this.gap = gap;
            this.radius = radius;
            this.onTap = onTap;
        }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            var wrap = new FrameLayout(parent.getContext());
            var lp = new RecyclerView.LayoutParams(cardWidth, ViewGroup.LayoutParams.MATCH_PARENT);
            wrap.setLayoutParams(lp);

            var img = new ImageView(parent.getContext());
            var imgLp = new FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER);
            img.setLayoutParams(imgLp);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setBackgroundColor(Color.argb(40, 255, 255, 255));
            img.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            img.setClipToOutline(true);
            wrap.addView(img);
            return new Holder(wrap);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            var wrap = (FrameLayout) holder.itemView;
            var lp = (RecyclerView.LayoutParams) wrap.getLayoutParams();
            lp.setMarginEnd(position < urls.size() - 1 ? gap : 0);
            wrap.setLayoutParams(lp);
            var img = (ImageView) wrap.getChildAt(0);
            img.setOnClickListener(v -> onTap.accept(position));
            Glide.with(context).load(urls.get(position)).into(img);
        }

        @Override public int getItemCount() { return urls.size(); }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        Holder(@NonNull View itemView) { super(itemView); }
    }

    /**
     * Full-width screenshot view:
     * - Base scale fills 100% of view width (0 horizontal padding).
     * - If scaled image height exceeds screen height, vertical dragging smoothly pans up/down
     *   while horizontal swipe cleanly delegates to parent RecyclerView pager.
     * - Pinch-to-zoom and double-tap zoom up to 3.5x with edge-clamped panning.
     */
    private static final class ZoomImageView extends AppCompatImageView {
        private static final float MAX_ZOOM_MULT = 3.5f;
        private static final float DOUBLE_TAP_MULT = 2.2f;

        private final Matrix matrix = new Matrix();
        private final ScaleGestureDetector scaleDetector;
        private final GestureDetector gestureDetector;
        private float baseScale = 1f;
        private float currentScale = 1f;
        private float lastX, lastY;
        private boolean dragging;
        private boolean initialized;

        ZoomImageView(Context context, Runnable onDismiss) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(@NonNull ScaleGestureDetector detector) {
                    if (!initialized) return false;
                    float factor = detector.getScaleFactor();
                    float target = clamp(currentScale * factor, baseScale, baseScale * MAX_ZOOM_MULT);
                    float applied = target / currentScale;
                    currentScale = target;
                    matrix.postScale(applied, applied, detector.getFocusX(), detector.getFocusY());
                    clampTranslation();
                    setImageMatrix(matrix);
                    return true;
                }
            });
            gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDoubleTap(@NonNull MotionEvent e) {
                    if (!initialized) return false;
                    float target = currentScale > baseScale * 1.15f ? baseScale : baseScale * DOUBLE_TAP_MULT;
                    float factor = target / currentScale;
                    currentScale = target;
                    matrix.postScale(factor, factor, e.getX(), e.getY());
                    clampTranslation();
                    setImageMatrix(matrix);
                    return true;
                }

                @Override public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                    if (initialized && currentScale > baseScale * 1.05f) {
                        resetToBase();
                    } else if (onDismiss != null) {
                        onDismiss.run();
                    }
                    return true;
                }
            });
        }

        void resetZoom() {
            initialized = false;
            matrix.reset();
            setImageMatrix(matrix);
        }

        @Override public void setImageDrawable(Drawable drawable) {
            super.setImageDrawable(drawable);
            initialized = false;
            post(this::fitWidth);
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) fitWidth();
        }

        private void fitWidth() {
            Drawable d = getDrawable();
            int vw = getWidth(), vh = getHeight();
            if (d == null || vw <= 0 || vh <= 0) return;
            int dw = d.getIntrinsicWidth(), dh = d.getIntrinsicHeight();
            if (dw <= 0 || dh <= 0) return;

            // Fill 100% of screen width on portrait; if landscape/very wide viewport makes image >2.4x viewport height,
            // keep width filled on portrait phones and reasonable on landscape.
            float scaleW = (float) vw / dw;
            float scaleH = (float) vh / dh;
            boolean landscape = vw > vh;
            baseScale = landscape ? Math.min(scaleW, scaleH) : scaleW;
            currentScale = baseScale;

            matrix.reset();
            matrix.postScale(baseScale, baseScale);
            float scaledW = dw * baseScale;
            float scaledH = dh * baseScale;
            float tx = (vw - scaledW) * 0.5f;
            float ty = scaledH <= vh ? (vh - scaledH) * 0.5f : 0f;
            matrix.postTranslate(tx, ty);
            setImageMatrix(matrix);
            initialized = true;
        }

        private void resetToBase() {
            fitWidth();
        }

        private RectF imageBounds() {
            Drawable d = getDrawable();
            if (d == null) return new RectF();
            RectF r = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
            matrix.mapRect(r);
            return r;
        }

        private void clampTranslation() {
            RectF r = imageBounds();
            int vw = getWidth(), vh = getHeight();
            float dx = 0f, dy = 0f;
            if (r.width() <= vw) dx = (vw - r.width()) * 0.5f - r.left;
            else if (r.left > 0) dx = -r.left;
            else if (r.right < vw) dx = vw - r.right;

            if (r.height() <= vh) dy = (vh - r.height()) * 0.5f - r.top;
            else if (r.top > 0) dy = -r.top;
            else if (r.bottom < vh) dy = vh - r.bottom;

            if (dx != 0f || dy != 0f) matrix.postTranslate(dx, dy);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!initialized) fitWidth();
            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);

            int action = event.getActionMasked();
            if (event.getPointerCount() > 1) {
                getParent().requestDisallowInterceptTouchEvent(true);
                dragging = false;
                return true;
            }
            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    lastX = event.getX();
                    lastY = event.getY();
                    dragging = true;
                    boolean zoomed = currentScale > baseScale * 1.03f;
                    getParent().requestDisallowInterceptTouchEvent(zoomed);
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (dragging && !scaleDetector.isInProgress()) {
                        float dx = event.getX() - lastX;
                        float dy = event.getY() - lastY;
                        lastX = event.getX();
                        lastY = event.getY();
                        RectF r = imageBounds();
                        int vw = getWidth(), vh = getHeight();
                        boolean canPanX = r.width() > vw + 1f;
                        boolean canPanY = r.height() > vh + 1f;

                        if (!canPanX) {
                            // At base 100% width: vertical drag scrolls tall screenshot; horizontal drag swipes pager!
                            if (canPanY && Math.abs(dy) > Math.abs(dx)) {
                                getParent().requestDisallowInterceptTouchEvent(true);
                                matrix.postTranslate(0f, dy);
                                clampTranslation();
                                setImageMatrix(matrix);
                            } else {
                                getParent().requestDisallowInterceptTouchEvent(false);
                            }
                        } else {
                            boolean atLeftEdge = r.left >= -1f && dx > 0;
                            boolean atRightEdge = r.right <= vw + 1f && dx < 0;
                            if ((atLeftEdge || atRightEdge) && Math.abs(dx) > Math.abs(dy)) {
                                getParent().requestDisallowInterceptTouchEvent(false);
                            } else {
                                getParent().requestDisallowInterceptTouchEvent(true);
                                matrix.postTranslate(dx, canPanY ? dy : 0f);
                                clampTranslation();
                                setImageMatrix(matrix);
                            }
                        }
                    }
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false;
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
            }
            return true;
        }

        private static float clamp(float v, float min, float max) {
            return Math.max(min, Math.min(max, v));
        }
    }
}
