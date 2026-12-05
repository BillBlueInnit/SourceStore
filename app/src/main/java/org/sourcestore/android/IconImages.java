package org.sourcestore.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Priority;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.bumptech.glide.signature.ObjectKey;
import com.google.android.material.color.MaterialColors;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

final class IconImages {
    static final float CORNER_FRACTION = 0.20f;
    private static final int LIMIT = 1_000_000;
    private static final int DISPLAY_SIZE = 192;
    private static final ViewOutlineProvider ROUNDED_ICON = new ViewOutlineProvider() {
        @Override public void getOutline(View view, Outline outline) {
            int width = view.getWidth(), height = view.getHeight();
            if (width <= 0 || height <= 0) return;
            outline.setRoundRect(0, 0, width, height, Math.min(width, height) * CORNER_FRACTION);
        }
    };
    private static final android.util.LruCache<String, Bitmap> installedIcons = new android.util.LruCache<>(64);
    private static Bitmap launcher;
    private static volatile Map<String, IndexEntry> index;
    private record Artwork(String sourceType, String address, String packageName) {
        boolean storeBacked() { return "tencent".equals(sourceType) || "vivo".equals(sourceType); }
    }
    private record IndexEntry(String sourceUrl, String url) {}
    private record Binding(String packageName, String name, Artwork artwork, long installedAt,
                           String archive, long archiveTime, boolean cacheOnly) {}

    static void register(Context context) {
        Glide.get(context).getRegistry().prepend(Artwork.class, InputStream.class, new Factory(context));
    }

    static void applyRoundedShape(View view) {
        if (view instanceof RoundedArtworkView) return;
        if (view.getOutlineProvider() != ROUNDED_ICON) view.setOutlineProvider(ROUNDED_ICON);
        if (!view.getClipToOutline()) view.setClipToOutline(true);
    }

    static void show(ImageView view, Catalog.App app, PackageInfo installed, boolean remote, ImageView origin) {
        var context = view.getContext();
        applyRoundedShape(view);
        var glide = Glide.with(view);
        boolean useInstalled = installed != null && installed.applicationInfo != null && installed.applicationInfo.icon != 0;
        File archive = useInstalled ? null : archiveIcon(context, app);
        if (archive != null && !archive.isFile()) archive = null;
        Artwork artwork = !useInstalled && archive == null && remote ? artwork(app) : null;
        boolean cacheOnly = artwork != null && !Network.online(context);
        var key = new Binding(app.packageName(), app.name(), artwork, useInstalled ? installed.lastUpdateTime : -1,
                archive == null ? "" : archive.getPath(), archive == null ? -1 : archive.lastModified(), cacheOnly);
        if (key.equals(view.getTag(R.id.artwork_binding)) && view.getDrawable() != null) return;
        view.setTag(R.id.artwork_binding, key);

        Drawable fallback = new InitialTile(view, app);
        if (origin != null && origin.getDrawable() != null && origin.getDrawable().getConstantState() != null) {
            fallback = origin.getDrawable().getConstantState().newDrawable(context.getResources()).mutate();
        }
        if (useInstalled) {
            try {
                fallback = installedIcon(context, installed);
            } catch (RuntimeException ignored) {
                // The application may have been removed while the row was binding.
            }
        }
        if (archive != null) {
            iconRequest(glide).load(archive).signature(new ObjectKey(key.archiveTime()))
                    .placeholder(fallback).error(fallback).into(view);
        } else if (artwork != null) {
            iconRequest(glide).load(artwork).onlyRetrieveFromCache(cacheOnly)
                    .placeholder(fallback).error(fallback).into(view);
        } else {
            glide.clear(view);
            view.setImageDrawable(fallback);
        }
    }

    private static Artwork artwork(Catalog.App app) {
        if (app.icon() != null) return new Artwork("", app.icon().url(), "");
        if ("tencent".equals(app.sourceType()) || "vivo".equals(app.sourceType())) {
            return new Artwork(app.sourceType(), app.sourceUrl(), app.packageName());
        }
        return null;
    }

    private static RequestBuilder<Bitmap> iconRequest(RequestManager glide) {
        return glide.asBitmap().override(DISPLAY_SIZE, DISPLAY_SIZE).transform(IconFill.INSTANCE)
                .disallowHardwareConfig().dontAnimate()
                .diskCacheStrategy(DiskCacheStrategy.ALL);
    }

    static Drawable installedIcon(Context context, PackageInfo installed) {
        String key = installed.packageName + "|" + installed.lastUpdateTime;
        Bitmap image = installedIcons.get(key);
        if (image == null) {
            Drawable icon = installed.applicationInfo.loadIcon(context.getPackageManager());
            Bitmap raw = renderedIcon(icon);
            image = Bitmap.createBitmap(DISPLAY_SIZE, DISPLAY_SIZE, Bitmap.Config.ARGB_8888);
            IconFill.draw(raw, image);
            raw.recycle();
            installedIcons.put(key, image);
        }
        return new BitmapDrawable(context.getResources(), image);
    }

    static Drawable launcherTile(Context context) {
        if (launcher == null) launcher = renderedIcon(context.getDrawable(R.mipmap.ic_launcher), true);
        return new BitmapDrawable(context.getResources(), launcher);
    }

    private static Bitmap renderedIcon(Drawable drawable) { return renderedIcon(drawable, false); }

    private static Bitmap renderedIcon(Drawable drawable, boolean launcherInset) {
        int size = launcherInset ? DISPLAY_SIZE * 2 : DISPLAY_SIZE;
        var bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        var canvas = new Canvas(bitmap);
        if (drawable instanceof AdaptiveIconDrawable layered) {
            int inset = launcherInset ? Math.round(size * AdaptiveIconDrawable.getExtraInsetFraction()) : 0;
            drawLayer(canvas, layered.getBackground(), inset);
            drawLayer(canvas, layered.getForeground(), inset);
        } else {
            drawLayer(canvas, drawable, 0);
        }
        return bitmap;
    }

    private static void drawLayer(Canvas canvas, Drawable drawable, int inset) {
        if (drawable == null) return;
        var old = new android.graphics.Rect(drawable.getBounds());
        try {
            drawable.setBounds(-inset, -inset, canvas.getWidth() + inset, canvas.getHeight() + inset);
            drawable.draw(canvas);
        } finally {
            drawable.setBounds(old);
        }
    }

    static List<com.bumptech.glide.request.target.Target<Bitmap>> prewarm(RequestManager glide, List<Catalog.App> apps, boolean cacheOnly) {
        var targets = new java.util.ArrayList<com.bumptech.glide.request.target.Target<Bitmap>>(apps.size());
        for (Catalog.App app : apps) {
            var art = artwork(app);
            if (art != null) {
                targets.add(iconRequest(glide).load(art).onlyRetrieveFromCache(cacheOnly)
                        .priority(Priority.NORMAL).preload());
            }
        }
        return targets;
    }

    static String attribution(Context context, Catalog.App app, boolean remote) {
        var installed = Apks.installed(context, app.packageName(), 0);
        if (installed != null && installed.applicationInfo != null && installed.applicationInfo.icon != 0) {
            return UiText.get(R.string.copy_installed_apps_on_device_413, "本机已安装应用");
        }
        if (archiveIcon(context, app).isFile()) return UiText.get(R.string.copy_verified_packages_on_device_414, "本机已验证安装包");
        if (remote && app.icon() != null) return app.icon().attribution() + " · " + app.icon().license();
        if (remote && "tencent".equals(app.sourceType())) return UiText.get(R.string.copy_tencent_app_store_public_details_302, "应用宝公开详情");
        if (remote && "vivo".equals(app.sourceType())) return UiText.get(R.string.copy_vivo_app_store_public_details_127, "vivo 应用商店公开详情");
        return UiText.get(R.string.copy_default_name_icon_610, "默认名称图标");
    }

    // Save identification artwork only after the source APK passes all checks.
    static void rememberArchive(Context context, Catalog.App app, File apk) {
        var pm = context.getPackageManager();
        File temp = null;
        try {
            var info = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (info == null || info.applicationInfo == null || info.applicationInfo.icon == 0) return;
            var application = info.applicationInfo;
            application.sourceDir = apk.getAbsolutePath();
            application.publicSourceDir = application.sourceDir;
            var bitmap = renderedIcon(application.loadIcon(pm));
            File target = archiveIcon(context, app);
            Files.createDirectories(target.getParentFile().toPath());
            temp = File.createTempFile("icon-", ".png", target.getParentFile());
            try (var out = Files.newOutputStream(temp.toPath())) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return;
            } finally {
                bitmap.recycle();
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ignored) {
            // An unavailable icon has no effect on the verified APK.
        } finally {
            if (temp != null) temp.delete();
        }
    }

    private static File archiveIcon(Context context, Catalog.App app) {
        byte[] identity = StoreRepository.key(app).getBytes(StandardCharsets.UTF_8);
        return new File(context.getCacheDir(), "verified-icons/" + Signatures.hex(Signatures.sha256().digest(identity)) + ".png");
    }

    private static synchronized Map<String, IndexEntry> index(Context context) {
        if (index == null) {
            try (var input = context.getAssets().open("builtin-icons.json");
                 var reader = new java.io.InputStreamReader(input, StandardCharsets.UTF_8)) {
                var type = new com.google.gson.reflect.TypeToken<Map<String, IndexEntry>>() {};
                Map<String, IndexEntry> items = Catalog.JSON.fromJson(reader, type);
                index = items == null ? Map.of() : Map.copyOf(items);
            } catch (IOException | RuntimeException ignored) {
                index = Map.of();
            }
        }
        return index;
    }

    private static final class InitialTile extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String mark;
        private final int fill;
        private final int ink;
        private int alpha = 255;

        InitialTile(ImageView view, Catalog.App app) {
            int group = Math.floorMod(app.packageName().hashCode(), 3);
            int accent = switch (group) {
                case 0 -> MaterialColors.getColor(view, com.google.android.material.R.attr.colorPrimaryContainer);
                case 1 -> MaterialColors.getColor(view, com.google.android.material.R.attr.colorSecondaryContainer);
                default -> MaterialColors.getColor(view, com.google.android.material.R.attr.colorTertiaryContainer);
            };
            fill = ColorUtils.blendARGB(accent, MaterialColors.getColor(view, com.google.android.material.R.attr.colorSurface), 0.18f);
            ink = MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSurface);
            String text = app.name().trim();
            int count = text.codePointCount(0, text.length());
            int chars = count > 1 && text.codePointAt(0) < 128 ? 2 : 1;
            mark = count == 0 ? "?" : text.substring(0, text.offsetByCodePoints(0, chars))
                    .toUpperCase(java.util.Locale.ROOT);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            paint.setTextAlign(Paint.Align.CENTER);
        }

        @Override public void draw(@NonNull Canvas canvas) {
            var box = getBounds();
            float size = Math.min(box.width(), box.height());
            paint.setColor(fill);
            paint.setAlpha(alpha);
            canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, size * CORNER_FRACTION, size * CORNER_FRACTION, paint);
            paint.setColor(ink);
            paint.setAlpha(alpha);
            paint.setTextSize(size * (mark.length() > 1 ? 0.32f : 0.43f));
            canvas.drawText(mark, box.exactCenterX(), box.exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint);
        }

        @Override public void setAlpha(int alpha) { this.alpha = alpha; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private record Factory(Context context) implements ModelLoaderFactory<Artwork, InputStream> {
        @NonNull @Override public ModelLoader<Artwork, InputStream> build(@NonNull MultiModelLoaderFactory factory) {
            return new ModelLoader<>() {
                @Override public LoadData<InputStream> buildLoadData(@NonNull Artwork art, int width, int height,
                                                                     @NonNull Options options) {
                    String key = art.storeBacked() ? art.sourceType() + "|" + art.address() + "|" + art.packageName() : art.address();
                    return new LoadData<>(new ObjectKey("store-artwork|" + key), new Fetcher(context, art));
                }

                @Override public boolean handles(@NonNull Artwork art) { return true; }
            };
        }

        @Override public void teardown() {}
    }

    private static final class Fetcher implements DataFetcher<InputStream> {
        final Context context;
        final Artwork artwork;
        final Network.Transfer transfer = new Network.Transfer(null);

        Fetcher(Context context, Artwork artwork) {
            this.context = context;
            this.artwork = artwork;
        }

        @Override public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super InputStream> callback) {
            try {
                callback.onDataReady(new ByteArrayInputStream(readArtwork()));
            } catch (Exception error) {
                callback.onLoadFailed(error);
            }
        }

        private byte[] readArtwork() throws IOException {
            if (!artwork.storeBacked()) return readImage(artwork.address());
            var indexed = index(context).get(artwork.packageName());
            if (indexed != null && indexed.url() != null && !indexed.url().isEmpty()) {
                try {
                    String checked = "tencent".equals(artwork.sourceType())
                            ? Sources.checkTencentIcon(indexed.url())
                            : Sources.checkVivoIcon(indexed.url());
                    return readImage(checked);
                } catch (IOException | IllegalArgumentException ignored) {
                    transfer.ensureActive();
                }
            }
            String resolved = "tencent".equals(artwork.sourceType())
                    ? Sources.tencentIcon(artwork.address(), artwork.packageName(), transfer)
                    : Sources.vivoIcon(artwork.address(), artwork.packageName(), transfer);
            return readImage(resolved);
        }

        private byte[] readImage(String url) throws IOException {
            String host = Network.https(url).host();
            byte[] image = Network.bytes(url, host::equals, transfer, "SourceStore/0.6.0", LIMIT);
            var bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length, bounds);
            if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 2048 || bounds.outHeight > 2048) {
                throw new IOException(UiText.get(R.string.copy_source_icon_image_format_is_not_supported_422, "来源图标图片格式不受支持"));
            }
            return image;
        }

        @Override public void cleanup() {}
        @Override public void cancel() { transfer.cancel(); }
        @NonNull @Override public Class<InputStream> getDataClass() { return InputStream.class; }
        @NonNull @Override public DataSource getDataSource() { return DataSource.REMOTE; }
    }
}
