package org.sourcestore.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class StoreRepository {
    static final String DELETE_FILES = "delete-files";
    static final String WIFI_ONLY = "wifi-only";
    static final String GAME_APK_LIMIT = "official-game-apk-limit-gib";
    static final String AUTO_ENABLED = "auto-enabled";
    static final String AUTO_INSTALL_DOWNLOADS = "auto-install-downloads";
    static final String AUTO_CHECK_SELF_UPDATE = "auto-check-self-update";
    static final String IGNORED_SELF_UPDATE_TAG = "ignored-self-update-tag";
    static final String INSTALL_MODE = "install-mode";
    static final String BUILT_IN_ENABLED = "built-in-enabled";
    static final String BUILT_IN_SYNCED_AT = "built-in-synced-at";
    static final String BUILT_IN_SYNC_ERROR = "built-in-sync-error";
    static final String BUILT_IN_SYNC_COUNT = "built-in-sync-count";
    static final String BUILT_IN_GITHUB_OBTAINIUM = "https://raw.githubusercontent.com/BillBlueInnit/China-Obtainium-Apps/main/apps.json";
    static final String BUILT_IN_GITHUB_CATALOG = "https://raw.githubusercontent.com/BillBlueInnit/SourceStore/main/app/src/main/assets/catalog.json";
    private static final long AUTO_SYNC_INTERVAL_MS = 6L * 60 * 60 * 1000;
    private static final String AUTO = "auto-channel:";
    final Context context;
    final StoreDb db;
    final StoreDb.StoreDao dao;
    final SharedPreferences preferences;

    record Snapshot(Map<String, Catalog.App> apps, Map<String, StoreDb.Probe> probes,
                    List<StoreDb.Subscription> feeds, Map<String, StoreDb.Imported> imported,
                    int builtInCount, boolean builtInEnabled, boolean builtInFromRemote,
                    long builtInSyncedAt, String builtInSyncError, List<String> conflicts) {
        StoreDb.Probe probe(Catalog.App app) { return probes.get(key(app)); }
    }

    StoreRepository(Context context) {
        this.context = context.getApplicationContext();
        db = StoreDb.get(context);
        dao = db.data();
        preferences = preferences(this.context);
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("store-settings", Context.MODE_PRIVATE);
    }

    private File builtInCacheFile() {
        return new File(context.getFilesDir(), "builtin-catalog-cache.json");
    }

    private Catalog.Feed readBundled() throws IOException {
        try (var file = context.getAssets().open("catalog.json"); var output = new ByteArrayOutputStream()) {
            Network.copy(file, output, Catalog.LIMIT, new Network.Transfer(null), -1);
            return Catalog.parse(new String(output.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    Snapshot snapshot() throws IOException {
        Catalog.Feed bundled = readBundled();
        var builtInMap = new LinkedHashMap<String, Catalog.App>();
        for (var app : bundled.apps()) {
            if (allowsBuiltInGame(app, app)) builtInMap.put(app.packageName(), app);
        }

        boolean fromRemote = false;
        File cacheFile = builtInCacheFile();
        if (cacheFile.isFile()) {
            try {
                String cachedJson = new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8);
                Catalog.Feed cached = Catalog.parse(cachedJson);
                if (!cached.apps().isEmpty()) {
                    // Overlay live GitHub apps onto bundled fallback so we always gain new/updated apps
                    // while keeping bundled fallback intact if remote is older or partial.
                    for (var remoteApp : cached.apps()) {
                        var localApp = builtInMap.get(remoteApp.packageName());
                        if (!allowsBuiltInGame(remoteApp, localApp)) continue;
                        builtInMap.put(remoteApp.packageName(), mergeBuiltInApp(localApp, remoteApp));
                    }
                    fromRemote = true;
                }
            } catch (IOException | RuntimeException ignored) {
                // Corrupt or unreadable cache safely falls back to bundled catalog.
            }
        }

        var apps = new LinkedHashMap<String, Catalog.App>();
        var conflicts = new ArrayList<String>();
        boolean enabled = preferences.getBoolean(BUILT_IN_ENABLED, true);
        if (enabled) apps.putAll(builtInMap);

        var sourceIds = new HashSet<String>();
        sourceIds.add(bundled.sourceId());
        var feeds = dao.feeds();
        for (var feed : feeds) {
            if (!feed.enabled || feed.json.isEmpty()) continue;
            try {
                var parsed = Catalog.parse(feed.json);
                if (!sourceIds.add(parsed.sourceId())) {
                    conflicts.add(feed.url + UiText.get(R.string.copy_duplicate_source_id_11, " · 来源 ID 重复 ") + parsed.sourceId());
                    continue;
                }
                for (var app : parsed.apps()) {
                    var occupied = apps.putIfAbsent(app.packageName(), app);
                    if (occupied != null && !key(occupied).equals(key(app))) conflicts.add(app.name()
                            + (Signatures.matches(occupied.certificates(), app.certificates())
                            ? UiText.get(R.string.copy_same_package_name_kept_preferred_source_4, " · 同包名，保留优先来源") : UiText.get(R.string.copy_package_signature_conflict_kept_preferred_3, " · 同包名签名冲突，保留优先来源")));
                }
            } catch (RuntimeException error) {
                conflicts.add(feed.url + UiText.get(R.string.copy_invalid_cache_format_13, " · 缓存格式无效"));
            }
        }
        var imported = new HashMap<String, StoreDb.Imported>();
        for (var row : dao.imports()) {
            var item = Catalog.JSON.fromJson(row.json, Catalog.App.class);
            if (apps.putIfAbsent(item.packageName(), item) == null) imported.put(row.packageName, row);
            else conflicts.add(item.name() + UiText.get(R.string.copy_catalog_source_exists_obtainium_entry_ski_7, " · 已有目录来源，Obtainium 记录暂未采用"));
        }
        var probes = new HashMap<String, StoreDb.Probe>();
        for (var probe : dao.probes()) probes.put(probe.channel, probe);
        return new Snapshot(java.util.Collections.unmodifiableMap(apps), probes, feeds, imported, builtInMap.size(),
                enabled, fromRemote, preferences.getLong(BUILT_IN_SYNCED_AT, 0),
                preferences.getString(BUILT_IN_SYNC_ERROR, ""), conflicts);
    }

    static Catalog.App mergeBuiltInApp(Catalog.App local, Catalog.App remote) {
        if (local == null) return remote;
        if (local.trusted() && !Signatures.matches(local.certificates(), remote.certificates())) return local;
        boolean sameChannel = local.sourceType().equals(remote.sourceType())
                && local.sourceUrl().equals(remote.sourceUrl())
                && Signatures.matches(local.certificates(), remote.certificates());
        if (sameChannel && remote.versionCode() <= 1 && local.versionCode() > 1) {
            return new Catalog.App(remote.packageName(), remote.name(), remote.category(), remote.publisher(),
                    remote.sourceType(), remote.sourceUrl(), local.versionName(), local.versionCode(),
                    remote.certificates(), local.verifiedAt(), local.validUntil(), local.artifact(),
                    remote.icon() != null ? remote.icon() : local.icon());
        }
        if (remote.versionCode() < local.versionCode()) return local;
        if (remote.versionCode() == local.versionCode()
                && sourcePriority(local.sourceType()) > sourcePriority(remote.sourceType())) return local;
        return remote;
    }

    private static boolean isGame(Catalog.App app) {
        return app != null && switch (app.category()) {
            case "games", "游戏与社区", "Games & Community" -> true;
            default -> false;
        };
    }

    static boolean allowsBuiltInGame(Catalog.App app, Catalog.App bundled) {
        if (!isGame(app) && !isGame(bundled)) return true;
        return bundled != null && isGame(bundled) && bundled.trusted() && app.trusted()
                && "direct".equals(bundled.sourceType()) && "direct".equals(app.sourceType())
                && bundled.packageName().equals(app.packageName()) && bundled.sourceUrl().equals(app.sourceUrl())
                && Signatures.matches(bundled.certificates(), app.certificates());
    }

    private static int sourcePriority(String source) {
        return switch (source) {
            case "vivo" -> 4;
            case "vivo-website" -> 3;
            case "direct", "github" -> 2;
            default -> 1;
        };
    }

    boolean shouldAutoSyncBuiltIn() {
        if (!preferences.getBoolean(BUILT_IN_ENABLED, true)) return false;
        long last = preferences.getLong(BUILT_IN_SYNCED_AT, 0);
        return System.currentTimeMillis() - last >= AUTO_SYNC_INTERVAL_MS;
    }

    /**
     * Fetches the live built-in catalog from GitHub (China-Obtainium-Apps apps.json, falling back to SourceStore catalog.json).
     * Local bundled catalog always remains intact as offline fallback.
     */
    int syncBuiltIn(Network.Transfer transfer) throws IOException {
        long now = System.currentTimeMillis();
        Catalog.Feed bundled = readBundled();
        var bundledByPkg = new HashMap<String, Catalog.App>();
        for (var app : bundled.apps()) bundledByPkg.put(app.packageName(), app);

        IOException lastError = null;
        String serialized = null;
        int count = 0;

        // 1. Try China-Obtainium-Apps live apps.json directly from GitHub
        try {
            byte[] raw = Network.bytes(BUILT_IN_GITHUB_OBTAINIUM, "raw.githubusercontent.com"::equals,
                    transfer, "SourceStore/0.6.0", Catalog.LIMIT);
            String text = new String(raw, StandardCharsets.UTF_8);
            var preview = Obtainium.parse(text, Map.of());
            var syncedApps = new ArrayList<Catalog.App>();
            String stamp = Instant.ofEpochMilli(now).toString();
            for (var entry : preview.entries()) {
                var app = entry.app();
                if (!app.trusted() || entry.trackOnly()) continue;
                var local = bundledByPkg.get(app.packageName());
                if (!allowsBuiltInGame(app, local)) continue;
                if (local != null && local.sourceType().equals(app.sourceType())
                        && local.sourceUrl().equals(app.sourceUrl())
                        && Signatures.matches(local.certificates(), app.certificates())) {
                    syncedApps.add(new Catalog.App(app.packageName(), app.name(), app.category(), app.publisher(),
                            app.sourceType(), app.sourceUrl(), local.versionName(), local.versionCode(),
                            app.certificates(), local.verifiedAt(), local.validUntil(), local.artifact(), local.icon()));
                } else {
                    syncedApps.add(new Catalog.App(app.packageName(), app.name(), app.category(), app.publisher(),
                            app.sourceType(), app.sourceUrl(), UiText.get(R.string.copy_latest_version_397, "最新版"), 1,
                            app.certificates(), stamp, "", null, null));
                }
            }
            if (!syncedApps.isEmpty()) {
                serialized = toCatalogV1Json("china-apps", stamp, syncedApps);
                Catalog.parse(serialized);
                count = syncedApps.size();
            }
        } catch (Exception error) {
            if (transfer.cancelled()) throw new IOException(UiText.get(R.string.copy_operation_canceled_359, "操作已取消"), error);
            lastError = new IOException(UiText.get(R.string.copy_github_live_sync_failed_65, "GitHub 实时同步失败 · ") + MainActivity.message(error), error);
        }

        // 2. Fallback: try SourceStore repo catalog.json
        if (serialized == null) {
            try {
                byte[] raw = Network.bytes(BUILT_IN_GITHUB_CATALOG, "raw.githubusercontent.com"::equals,
                        transfer, "SourceStore/0.6.0", Catalog.LIMIT);
                String text = new String(raw, StandardCharsets.UTF_8);
                Catalog.Feed parsed = Catalog.parse(text);
                if (!parsed.apps().isEmpty()) {
                    var approved = parsed.apps().stream()
                            .filter(app -> allowsBuiltInGame(app, bundledByPkg.get(app.packageName())))
                            .collect(java.util.stream.Collectors.toList());
                    if (!approved.isEmpty()) {
                        serialized = toCatalogV1Json(parsed.sourceId(), parsed.generatedAt().toString(), approved);
                        count = approved.size();
                    }
                }
            } catch (Exception error) {
                if (transfer.cancelled()) throw new IOException(UiText.get(R.string.copy_operation_canceled_359, "操作已取消"), error);
                if (lastError == null) lastError = new IOException(UiText.get(R.string.copy_github_live_sync_failed_65, "GitHub 实时同步失败 · ") + MainActivity.message(error), error);
            }
        }

        if (serialized == null) {
            String msg = lastError != null ? MainActivity.message(lastError) : UiText.get(R.string.copy_unable_to_read_catalog_from_github_379, "无法从 GitHub 读取目录");
            preferences.edit().putString(BUILT_IN_SYNC_ERROR, msg).apply();
            throw lastError != null ? lastError : new IOException(msg);
        }

        File target = builtInCacheFile();
        File tmp = File.createTempFile("builtin-catalog-", ".json", target.getParentFile());
        try {
            Files.write(tmp.toPath(), serialized.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            tmp.delete();
        }
        preferences.edit()
                .putLong(BUILT_IN_SYNCED_AT, now)
                .putInt(BUILT_IN_SYNC_COUNT, count)
                .putString(BUILT_IN_SYNC_ERROR, "")
                .apply();
        return count;
    }

    private static String toCatalogV1Json(String sourceId, String generatedAt, List<Catalog.App> apps) {
        var root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        root.addProperty("sourceId", sourceId);
        root.addProperty("generatedAt", generatedAt);
        var arr = new JsonArray();
        for (var app : apps) {
            var item = new JsonObject();
            item.addProperty("packageName", app.packageName());
            item.addProperty("name", app.name());
            item.addProperty("category", app.category());
            item.addProperty("publisher", app.publisher());
            item.addProperty("sourceType", app.sourceType());
            item.addProperty("sourceUrl", app.sourceUrl());
            item.addProperty("versionName", app.versionName().isEmpty() ? UiText.get(R.string.copy_latest_version_397, "最新版") : app.versionName());
            item.addProperty("versionCode", Math.max(1L, app.versionCode()));
            var certs = new JsonArray();
            for (String c : app.certificates()) certs.add(c);
            item.add("certificates", certs);
            item.addProperty("verifiedAt", app.verifiedAt().isEmpty() ? generatedAt : app.verifiedAt());
            if (!app.validUntil().isEmpty()) item.addProperty("validUntil", app.validUntil());
            if (app.artifact() != null) {
                var art = new JsonObject();
                art.addProperty("versionCode", app.artifact().versionCode());
                art.addProperty("sha256", app.artifact().sha256());
                art.addProperty("sizeBytes", app.artifact().sizeBytes());
                item.add("artifact", art);
            }
            arr.add(item);
        }
        root.add("apps", arr);
        return Catalog.JSON.toJson(root);
    }

    String addFeed(String value) {
        var url = Network.https(value);
        var row = new StoreDb.Subscription();
        row.url = url.toString();
        dao.addFeed(row);
        return row.url;
    }

    void refresh(String url, Network.Transfer transfer) throws IOException {
        var row = dao.feed(url);
        if (row == null || !row.enabled) return;
        long now = System.currentTimeMillis();
        try {
            var origin = Network.https(url);
            String json = new String(Network.bytes(url, origin.host()::equals, transfer, "SourceStore/0.6.0",
                    Catalog.LIMIT), StandardCharsets.UTF_8);
            var next = Catalog.parse(json);
            if (next.sourceId().equals("china-apps")) throw new IOException(UiText.get(R.string.copy_this_source_id_is_already_used_by_the_bui_568, "该来源 ID 已由内置目录使用"));
            if (next.generatedAt().isAfter(Instant.now().plusSeconds(300))) throw new IOException(UiText.get(R.string.copy_invalid_subscription_generation_time_554, "订阅生成时间无效"));
            db.runInTransaction(() -> {
                var current = dao.feed(url);
                if (current == null || !current.enabled || current.checkedAt > now) return;
                if (!current.json.isEmpty()) {
                    var old = Catalog.parse(current.json);
                    if (!old.sourceId().equals(next.sourceId()) || old.generatedAt().isAfter(next.generatedAt())) {
                        throw new IllegalArgumentException(UiText.get(R.string.copy_subscription_identity_changed_or_an_older_556, "订阅身份变化或返回了较旧目录"));
                    }
                    var byPackage = new HashMap<String, Catalog.App>();
                    for (var app : old.apps()) byPackage.put(app.packageName(), app);
                    for (var newApp : next.apps()) {
                        var original = byPackage.get(newApp.packageName());
                        if (original != null && (!Signatures.matches(original.certificates(), newApp.certificates())
                                || newApp.versionCode() < original.versionCode())) {
                            throw new IllegalArgumentException(UiText.get(R.string.copy_subscription_signature_changed_or_version_555, "订阅签名变化或版本回退 ") + newApp.packageName());
                        }
                    }
                }
                dao.feedSuccess(url, next.sourceId(), json, now);
            });
        } catch (Exception error) {
            if (!transfer.cancelled()) dao.feedFailure(url, now, MainActivity.message(error));
            throw new IOException(UiText.get(R.string.copy_subscription_refresh_failed_keeping_avail_552, "订阅刷新失败，保留可用缓存 · ") + MainActivity.message(error), error);
        }
    }

    void addImports(List<Obtainium.Entry> entries) {
        db.runInTransaction(() -> {
            for (var entry : entries) {
                var row = new StoreDb.Imported();
                row.packageName = entry.app().packageName();
                row.trackOnly = entry.trackOnly();
                row.json = Catalog.JSON.toJson(entry.app());
                dao.insertImport(row);
            }
        });
    }

    void pinImport(String id, String text) {
        var pins = Signatures.normalize(List.of(text.trim().split("[\\s,，;；]+")));
        var row = dao.imported(id);
        if (row == null) return;
        var app = Catalog.JSON.fromJson(row.json, Catalog.App.class);
        if (app.trusted()) throw new IllegalArgumentException(UiText.get(R.string.copy_to_change_the_channel_fingerprint_delete_225, "如需更换渠道指纹，请删除该导入项并重新添加"));
        var updated = new Catalog.App(app.packageName(), app.name(), app.category(), app.publisher(), app.sourceType(),
                app.sourceUrl(), "", 0, pins, "", "", null, app.icon());
        dao.editImport(id, Catalog.JSON.toJson(updated));
    }

    static String key(Catalog.App app) {
        return app.packageName() + "|" + app.sourceType() + "|" + app.sourceUrl() + "|" + String.join(",", app.certificates());
    }

    void verified(Catalog.App app, Apks.Prepared prepared, long checkedAt) {
        db.runInTransaction(() -> {
            var row = probe(app);
            if (row.versionCode <= prepared.base().versionCode()) {
                row.verifiedAt = System.currentTimeMillis();
                row.versionCode = prepared.base().versionCode();
                row.versionName = prepared.base().versionName();
                row.releaseLabel = prepared.releaseLabel();
            }
            if (row.checkedAt <= checkedAt) {
                row.checkedAt = checkedAt;
                row.error = "";
            }
            dao.probe(row);
        });
    }

    void checked(Catalog.App app, long checkedAt, String error) {
        db.runInTransaction(() -> {
            var row = probe(app);
            if (row.checkedAt > checkedAt) return;
            row.checkedAt = checkedAt;
            row.error = error;
            dao.probe(row);
        });
    }

    StoreDb.Probe probe(Catalog.App app) {
        String key = key(app);
        var row = dao.probe(key);
        if (row == null) {
            row = new StoreDb.Probe();
            row.channel = key;
        }
        return row;
    }

    static Catalog.App withVersionFloor(Catalog.App app, StoreDb.Probe probe) {
        if (probe == null || probe.versionCode <= app.versionCode()) return app;
        return new Catalog.App(app.packageName(), app.name(), app.category(), app.publisher(), app.sourceType(),
                app.sourceUrl(), probe.versionName, probe.versionCode, app.certificates(), app.verifiedAt(),
                app.validUntil(), null, app.icon());
    }

    boolean selected(Catalog.App app) {
        return key(app).equals(preferences.getString(AUTO + app.packageName(), ""));
    }

    void select(Catalog.App app, boolean enabled) {
        var editor = preferences.edit();
        if (enabled) editor.putString(AUTO + app.packageName(), key(app)); else editor.remove(AUTO + app.packageName());
        editor.apply();
    }

    boolean wifiAllowed() {
        if (!preferences.getBoolean(WIFI_ONLY, true)) return true;
        var cm = context.getSystemService(ConnectivityManager.class);
        var active = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return active != null && active.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
}
