package org.sourcestore.android;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public final class Updates {
    static Constraints network() {
        return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    }

    static void schedule(Context context) {
        var work = new PeriodicWorkRequest.Builder(Sweep.class, 24, TimeUnit.HOURS)
                .setConstraints(network()).build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("catalog-daily",
                ExistingPeriodicWorkPolicy.KEEP, work);
    }

    static void request(Context context) {
        var work = new OneTimeWorkRequest.Builder(Sweep.class).setConstraints(network())
                .setInputData(new Data.Builder().putBoolean("catalogOnly", true).build()).build();
        WorkManager.getInstance(context).enqueueUniqueWork("catalog-manual", ExistingWorkPolicy.KEEP, work);
    }

    public static final class Sweep extends Worker {
        private final Network.Transfer transfer = new Network.Transfer(null);
        public Sweep(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }

        @NonNull @Override public Result doWork() {
            var context = getApplicationContext();
            var store = new StoreRepository(context);
            try {
                if (store.preferences.getBoolean(StoreRepository.BUILT_IN_ENABLED, true) && !isStopped()) {
                    try {
                        store.syncBuiltIn(transfer);
                    } catch (IOException ignored) {
                        // Built-in local fallback remains intact when GitHub is unreachable.
                    }
                }
                for (var feed : store.dao.feeds()) {
                    if (!feed.enabled || isStopped()) continue;
                    try {
                        store.refresh(feed.url, transfer);
                    } catch (IOException ignored) {
                        // Last known good responses remain in Room, along with the failed check.
                    }
                }
                if (getInputData().getBoolean("catalogOnly", false)) return Result.success();
                var snapshot = store.snapshot();
                for (var app : snapshot.apps().values()) {
                    if (isStopped() || !app.trusted() || Apks.installed(context, app.packageName(), 0) == null) continue;
                    var imported = snapshot.imported().get(app.packageName());
                    if (imported != null && imported.trackOnly) continue;
                    var request = new OneTimeWorkRequest.Builder(Check.class).setConstraints(network())
                            .setInputData(new Data.Builder().putString("package", app.packageName())
                                    .putString("channel", StoreRepository.key(app)).build()).build();
                    WorkManager.getInstance(context).enqueueUniqueWork("update-" + app.packageName(),
                            ExistingWorkPolicy.KEEP, request);
                }
                return Result.success();
            } catch (Exception error) {
                return Result.failure();
            }
        }

        @Override public void onStopped() { transfer.cancel(); }
    }

    public static final class Check extends Worker {
        private final Network.Transfer transfer = new Network.Transfer(null);
        public Check(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }

        @NonNull @Override public Result doWork() {
            var store = new StoreRepository(getApplicationContext());
            try {
                var snapshot = store.snapshot();
                var app = snapshot.apps().get(getInputData().getString("package"));
                if (app == null || !StoreRepository.key(app).equals(getInputData().getString("channel"))) {
                    return Result.success();
                }
                check(store, app, false, true, transfer);
                return Result.success();
            } catch (Exception error) {
                return Result.failure();
            }
        }

        @Override public void onStopped() { transfer.cancel(); }
    }

    static String check(StoreRepository store, Catalog.App app, boolean force, boolean background,
                        Network.Transfer transfer) throws Exception {
        long started = System.currentTimeMillis();
        Apks.Prepared prepared = null;
        boolean handedOff = false;
        try {
            var old = store.probe(app);
            long known = Math.max(old.versionCode, app.versionCode());
            if (!app.trusted()) throw new IOException(UiText.get(R.string.copy_missing_channel_fingerprint_unable_to_ver_543, "缺少渠道指纹，无法验证 APK 版本"));
            if (Sources.officialGame(app) && background) {
                var installed = Apks.installed(store.context, app.packageName(), 0);
                if (installed == null || known <= Apks.code(installed) || !store.selected(app)
                        || !store.wifiAllowed() || !store.preferences.getBoolean(StoreRepository.AUTO_ENABLED, false)) {
                    return store.context.getString(R.string.source_version_unavailable);
                }
            }
            if (!force && (app.sourceType().equals("tencent") || app.sourceType().equals("vivo"))) {
                var metadata = app.sourceType().equals("tencent")
                        ? Sources.tencentMetadata(app, transfer)
                        : Sources.vivoMetadata(app, transfer);
                if (metadata.versionCode() < known) throw new IOException(UiText.get(R.string.copy_source_metadata_returned_a_version_number_419, "来源元数据返回了低于已验证版本的版本号"));
                var installed = Apks.installed(store.context, app.packageName(), 0);
                boolean pendingAuto = installed != null && known > Apks.code(installed) && background
                        && store.preferences.getBoolean(StoreRepository.AUTO_ENABLED, false)
                        && store.selected(app) && store.wifiAllowed();
                if (metadata.versionCode() == known && !pendingAuto) {
                    store.checked(app, started, "");
                    return UiText.get(R.string.copy_already_on_verified_version_327, "当前已是已验证版本 ") + known;
                }
            }
            prepared = Apks.download(store.context, StoreRepository.withVersionFloor(app, old), transfer);
            store.verified(app, prepared, started);
            if (background && autoAllowed(store, app, prepared)) {
                transfer.ensureActive();
                var mode = PrivilegedInstall.mode(store);
                if (mode == PrivilegedInstall.Mode.SHIZUKU && !PrivilegedInstall.shizukuGranted()) {
                    throw new IOException(UiText.get(R.string.copy_shizuku_authorization_unavailable_backgro_80, "Shizuku 授权不可用，后台安装暂停，可切回系统安装"));
                }
                if (mode != PrivilegedInstall.Mode.SYSTEM) {
                    InstallEngine.submit(store, prepared, mode, null);
                    handedOff = true;
                }
            }
            return UiText.get(R.string.copy_verified_apk_294, "已验证 APK ") + prepared.base().versionName() + "（" + prepared.base().versionCode() + "）";
        } catch (Exception error) {
            if (!transfer.cancelled()) store.checked(app, started, MainActivity.message(error));
            throw error;
        } finally {
            if (prepared != null && !handedOff) Apks.discard(prepared.stage());
        }
    }

    private static boolean autoAllowed(StoreRepository store, Catalog.App app, Apks.Prepared prepared) throws IOException {
        if (!store.preferences.getBoolean(StoreRepository.AUTO_ENABLED, false) || !store.wifiAllowed()
                || !store.selected(app)) return false;
        var snapshot = store.snapshot();
        var current = snapshot.apps().get(app.packageName());
        if (current == null || !StoreRepository.key(app).equals(StoreRepository.key(current))) return false;
        var imported = snapshot.imported().get(app.packageName());
        if (imported != null && imported.trackOnly) return false;
        var installed = Apks.installed(store.context, app.packageName(), 0);
        return installed != null && prepared.base().versionCode() > Apks.code(installed);
    }
}
