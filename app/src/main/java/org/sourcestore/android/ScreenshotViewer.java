package org.sourcestore.android;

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
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.activity.OnBackPressedCallback;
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

    static void show(MainActivity context, List<String> urls, int startIndex, boolean tablet,
                     java.util.function.IntFunction<ImageView> thumbnails) {
        if (urls == null || urls.isEmpty()) return;
        int safeStart = Math.max(0, Math.min(startIndex, urls.size() - 1));

        FrameLayout host = context.findViewById(R.id.root);
        var root = new FrameLayout(context);
        root.setClickable(true);
        root.setElevation(32 * context.getResources().getDisplayMetrics().density);
        root.setBackgroundColor(Color.argb(245, 10, 12, 12));
        var barsController = WindowCompat.getInsetsController(context.getWindow(), host);
        boolean lightStatus = barsController.isAppearanceLightStatusBars();
        boolean lightNavigation = barsController.isAppearanceLightNavigationBars();
        var obscured = new java.util.LinkedHashMap<View, Integer>();
        for (int i = 0; i < host.getChildCount(); i++) {
            View layer = host.getChildAt(i);
            obscured.put(layer, layer.getImportantForAccessibility());
            layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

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
        close.setBackground(null);
        close.setImageResource(R.drawable.ic_back);
        close.setColorFilter(Color.WHITE);
        close.setContentDescription(context.getString(R.string.back));
        topBar.addView(close);

        var counter = new TextView(context);
        var counterLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        counter.setLayoutParams(counterLp);
        counter.setTextColor(Color.WHITE);
        counter.setTextSize(14f);
        counter.setPadding(dp16, Math.round(6 * density), dp16, Math.round(6 * density));
        var pill = new GradientDrawable();
        pill.setColor(Color.argb(145, 0, 0, 0));
        pill.setCornerRadius(99 * density);
        counter.setBackground(pill);
        root.addView(topBar);
        root.addView(counter);

        boolean animated = Motion.enabled(context);
        int[] index = {safeStart};
        boolean[] closing = {false};
        Runnable[] onBack = new Runnable[1];
        var back = new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { onBack[0].run(); }
        };
        Runnable restoreBars = () -> {
            barsController.setAppearanceLightStatusBars(lightStatus);
            barsController.setAppearanceLightNavigationBars(lightNavigation);
        };
        Runnable remove = () -> {
            back.remove();
            restoreBars.run();
            host.removeView(root);
            obscured.forEach(View::setImportantForAccessibility);
        };
        Runnable dismiss = () -> {
            if (closing[0]) return;
            closing[0] = true;
            if (!animated) { remove.run(); return; }
            recycler.animate().cancel();
            restoreBars.run();
            ImageView thumb = thumbnails.apply(index[0]);
            ImageView photo = galleryImage(lm.findViewByPosition(index[0]));
            Drawable art = photo == null ? null : photo.getDrawable();
            if (GalleryTransition.play(root, art, imageRect(root, photo), thumb, dp16, false, remove)) {
                recycler.setAlpha(0);
                fadeBackdrop(root, 0, Motion.SHARED_EXIT_MS);
            } else {
                root.animate().alpha(0f).setDuration(180).withEndAction(remove).start();
            }
            counter.setVisibility(View.GONE);
            topBar.setVisibility(View.GONE);
        };
        close.setOnClickListener(v -> dismiss.run());
        onBack[0] = dismiss;
        context.getOnBackPressedDispatcher().addCallback(context, back);

        if (tablet) {
            counter.setText(UiText.get(R.string.copy_app_screenshots_total_313, "应用截图 · 共 ") + urls.size() + UiText.get(R.string.copy_images_20, " 张"));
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
                    (position, source) -> show(context, urls, position, false,
                            current -> galleryImage(lm.findViewByPosition(current)))));
            recycler.scrollToPosition(safeStart);
        } else {
            counter.setText((safeStart + 1) + " / " + urls.size());
            var snap = new PagerSnapHelper();
            snap.attachToRecyclerView(recycler);
            recycler.setAdapter(new PhonePagerAdapter(urls, dismiss, recycler, root, thumbnails));
            recycler.scrollToPosition(safeStart);
            recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                    View snapped = snap.findSnapView(lm);
                    if (snapped != null) {
                        int pos = lm.getPosition(snapped);
                        if (pos >= 0 && pos < urls.size()) {
                            index[0] = pos;
                            counter.setText((pos + 1) + " / " + urls.size());
                        }
                    }
                }
            });
        }

        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(host);
        var bars = insets == null ? androidx.core.graphics.Insets.NONE
                : insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
        topBar.setPadding(Math.round(10 * density) + bars.left, Math.round(8 * density) + bars.top,
                dp12 + bars.right, 0);
        counterLp.bottomMargin = bars.bottom + Math.round(14 * density);
        host.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        barsController.setAppearanceLightStatusBars(false);
        barsController.setAppearanceLightNavigationBars(false);
        if (animated) {
            root.getBackground().setAlpha(0);
            fadeBackdrop(root, 245, Motion.SHARED_ENTER_MS);
            recycler.setAlpha(0);
            androidx.core.view.OneShotPreDrawListener.add(root, () -> {
                if (closing[0]) return;
                ImageView anchor = thumbnails.apply(safeStart);
                ImageView photo = galleryImage(lm.findViewByPosition(safeStart));
                Runnable done = () -> { if (!closing[0]) recycler.setAlpha(1); };
                if (!GalleryTransition.play(root, anchor == null ? null : anchor.getDrawable(), imageRect(root, photo),
                        anchor, dp16, true, done)) {
                    recycler.animate().alpha(1).setDuration(180).start();
                }
            });
        }
    }

    private static void fadeBackdrop(FrameLayout root, int end, long duration) {
        if (root.getTag() instanceof android.animation.ValueAnimator running) running.cancel();
        int from = root.getBackground() instanceof ColorDrawable color ? Color.alpha(color.getColor()) : 245;
        var animator = android.animation.ValueAnimator.ofInt(from, end);
        animator.setDuration(duration);
        animator.setInterpolator(Motion.EMPHASIZED_DECELERATE);
        animator.addUpdateListener(frame -> root.getBackground().setAlpha((int) frame.getAnimatedValue()));
        root.setTag(animator);
        animator.start();
    }

    private static ImageView galleryImage(View view) {
        if (view instanceof ImageView image) return image;
        if (view instanceof ViewGroup group && group.getChildCount() > 0 && group.getChildAt(0) instanceof ImageView image) return image;
        return null;
    }

    private static RectF imageRect(FrameLayout root, ImageView photo) {
        if (photo == null) return new RectF(0, 0, root.getWidth(), root.getHeight());
        int[] location = new int[2], container = new int[2];
        photo.getLocationOnScreen(location);
        root.getLocationOnScreen(container);
        float scale = ((View) photo.getParent()).getScaleX();
        RectF result = photo instanceof ZoomImageView zoom ? zoom.imageBounds()
                : new RectF(0, 0, photo.getWidth(), photo.getHeight());
        if (!result.intersect(0, 0, photo.getWidth(), photo.getHeight())) {
            result.set(0, 0, photo.getWidth(), photo.getHeight());
        }
        result.set(result.left * scale, result.top * scale, result.right * scale, result.bottom * scale);
        result.offset(location[0] - container[0], location[1] - container[1]);
        return result;
    }

    private static final class PhonePagerAdapter extends RecyclerView.Adapter<Holder> {
        private final List<String> urls;
        private final Runnable onDismiss;
        private final View pager;
        private final FrameLayout background;
        private final java.util.function.IntFunction<ImageView> thumbnails;

        PhonePagerAdapter(List<String> urls, Runnable onDismiss, View pager, FrameLayout background,
                          java.util.function.IntFunction<ImageView> thumbnails) {
            this.urls = urls;
            this.onDismiss = onDismiss;
            this.pager = pager;
            this.background = background;
            this.thumbnails = thumbnails;
        }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            var view = new ZoomImageView(parent.getContext(), onDismiss, pager, background);
            view.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return new Holder(view);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            ZoomImageView view = (ZoomImageView) holder.itemView;
            var thumb = thumbnails.apply(position);
            Drawable preview = thumb == null ? null : thumb.getDrawable();
            if (preview != null && preview.getConstantState() != null) {
                preview = preview.getConstantState().newDrawable(view.getResources()).mutate();
            }
            Glide.with(view).load(urls.get(position)).placeholder(preview).dontAnimate().disallowHardwareConfig().into(view);
        }

        @Override public void onViewRecycled(@NonNull Holder holder) { Glide.with(holder.itemView).clear(holder.itemView); }
        @Override public int getItemCount() { return urls.size(); }
    }

    private static final class TabletAdapter extends RecyclerView.Adapter<Holder> {
        private final Context context;
        private final List<String> urls;
        private final int cardWidth;
        private final int cardHeight;
        private final int gap;
        private final float radius;
        private final java.util.function.BiConsumer<Integer, ImageView> onTap;

        TabletAdapter(Context context, List<String> urls, int cardWidth, int cardHeight, int gap,
                      float radius, java.util.function.BiConsumer<Integer, ImageView> onTap) {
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
            img.setOnClickListener(v -> onTap.accept(position, img));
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
        private float downX, downY, pull;
        private long downAt;
        private boolean dragging;
        private boolean initialized;

        ZoomImageView(Context context, Runnable onDismiss, View pager, FrameLayout background) {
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
                    if (currentScale > baseScale * 1.15f) {
                        resetToBase();
                    } else {
                        Matrix before = new Matrix(matrix);
                        float factor = DOUBLE_TAP_MULT * baseScale / currentScale;
                        matrix.postScale(factor, factor, e.getX(), e.getY());
                        clampTranslation();
                        currentScale = baseScale * DOUBLE_TAP_MULT;
                        animateMatrix(before);
                    }
                    return true;
                }

                @Override public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                    if (Math.abs(pull) > 0) return true;
                    if (initialized && currentScale > baseScale * 1.05f) {
                        resetToBase();
                    } else if (onDismiss != null) {
                        onDismiss.run();
                    }
                    return true;
                }
            });
            setOnTouchListener((view, event) -> handleDismissGesture(event, onDismiss, pager, background));
        }

        private boolean handleDismissGesture(MotionEvent event, Runnable dismiss, View pager, FrameLayout background) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getRawX();
                downY = event.getRawY();
                downAt = event.getEventTime();
                pager.animate().cancel();
                if (pull != 0f) settle(pager, background);
                return false;
            }
            if (event.getPointerCount() != 1 || currentScale > baseScale * 1.05f) return false;
            float deltaY = event.getRawY() - downY;
            if (action == MotionEvent.ACTION_MOVE) {
                RectF art = imageBounds();
                float density = getResources().getDisplayMetrics().density;
                boolean edge = art.height() <= getHeight() + 2
                        || deltaY > 0 && art.top >= -2 || deltaY < 0 && art.bottom <= getHeight() + 2;
                if (pull == 0f && (!edge || Math.abs(deltaY) < 14 * density
                        || Math.abs(deltaY) < Math.abs(event.getRawX() - downX) * 1.2f)) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
                pull = deltaY;
                float travel = Math.min(1, Math.abs(pull) / Math.max(1, getHeight() * 0.5f));
                pager.setTranslationY(pull * 0.83f);
                pager.setScaleX(1f - 0.17f * travel);
                pager.setScaleY(pager.getScaleX());
                background.setBackgroundColor(Color.argb((int) (245 - 137 * travel), 10, 12, 12));
                return true;
            }
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && pull != 0) {
                getParent().requestDisallowInterceptTouchEvent(false);
                float density = getResources().getDisplayMetrics().density;
                float velocity = Math.abs(pull) * 1000 / Math.max(1, event.getEventTime() - downAt);
                if (action == MotionEvent.ACTION_UP && (Math.abs(pull) >= 92 * density
                        || Math.abs(pull) > 28 * density && velocity >= 850 * density)) {
                    dismiss.run();
                } else settle(pager, background);
                return true;
            }
            return false;
        }

        private void settle(View pager, FrameLayout background) {
            pull = 0f;
            if (!Motion.enabled(getContext())) {
                pager.setTranslationY(0);
                pager.setScaleX(1);
                pager.setScaleY(1);
            } else {
                pager.animate().translationY(0).scaleX(1).scaleY(1).setDuration(Motion.SETTLE_MS)
                        .setInterpolator(Motion.SETTLE).start();
            }
            background.setBackgroundColor(Color.argb(245, 10, 12, 12));
        }

        @Override public void setImageDrawable(Drawable drawable) {
            super.setImageDrawable(drawable);
            initialized = false;
            if (matrix != null) fitWidth();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            if (initialized) super.onDraw(canvas);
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
            Matrix before = new Matrix(matrix);
            fitWidth();
            animateMatrix(before);
        }

        private android.animation.ValueAnimator zoomAnimation;

        private void animateMatrix(Matrix before) {
            if (zoomAnimation != null) zoomAnimation.cancel();
            if (!Motion.enabled(getContext())) {
                setImageMatrix(matrix);
                return;
            }
            float[] start = new float[9], finish = new float[9], values = new float[9];
            before.getValues(start);
            matrix.getValues(finish);
            var display = new Matrix();
            zoomAnimation = android.animation.ValueAnimator.ofFloat(0, 1);
            zoomAnimation.setInterpolator(Motion.EMPHASIZED_DECELERATE);
            zoomAnimation.setDuration(Motion.SETTLE_MS);
            zoomAnimation.addUpdateListener(frame -> {
                float progress = (float) frame.getAnimatedValue();
                for (int i = 0; i < values.length; i++) values[i] = Motion.mix(start[i], finish[i], progress);
                display.setValues(values);
                setImageMatrix(display);
            });
            zoomAnimation.start();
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
                    if (zoomAnimation != null) {
                        zoomAnimation.cancel();
                        setImageMatrix(matrix);
                    }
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
