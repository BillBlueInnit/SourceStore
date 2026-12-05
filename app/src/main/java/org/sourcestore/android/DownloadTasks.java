package org.sourcestore.android;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages multiple concurrent downloads, real-time transfer speed, persistent APK storage across
 * app restarts / cancelled installs, and a serial auto-install queue.
 */
final class DownloadTasks {
    enum Phase { TRANSFERRING, VERIFYING, READY, QUEUED, INSTALLING, CANCELLED, CHECKED, FAILED }

    record State(Catalog.App app, boolean install, Phase phase, String summary, String speed,
                 int progress, boolean hasLocalApk, String versionLabel) {
        boolean running() { return phase == Phase.TRANSFERRING || phase == Phase.VERIFYING; }
        boolean canInstallNow() {
            return hasLocalApk && (phase == Phase.READY || phase == Phase.CANCELLED || phase == Phase.FAILED);
        }
        boolean canRestartDownload() {
            return !hasLocalApk && (phase == Phase.FAILED || phase == Phase.CHECKED);
        }
    }

    private record PersistedEntry(Catalog.App app, String stageName, String versionLabel,
                                  String phaseName, String summary) {}

    private final StoreRepository store;
    private final File downloadsDir;
    private final File indexFile;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final ExecutorService installer = Executors.newSingleThreadExecutor();
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final LinkedHashMap<String, Task> tasks = new LinkedHashMap<>();
    private final AbiAlternates abiAlternates = new AbiAlternates();
    private final ArrayDeque<String> installQueue = new ArrayDeque<>();
    private String activeInstallId;
    private Runnable listener;

    DownloadTasks(Context application) {
        store = new StoreRepository(application);
        downloadsDir = new File(application.getFilesDir(), "downloads");
        indexFile = new File(downloadsDir, "tasks.json");
        // Clean legacy volatile cache directory if any remained from earlier versions.
        File legacy = new File(application.getCacheDir(), "manual-downloads");
        disk.execute(() -> {
            if (legacy.exists()) Apks.discard(legacy);
            restorePersisted();
        });
    }

    private final class Task {
        final String id;
        final Catalog.App app;
        final boolean install;
        final Network.Transfer transfer;
        State state;
        Apks.Prepared prepared;
        File stageDir;
        String versionLabel = "";
        long lastSampleTime;
        long lastSampleBytes;
        double smoothedBps;

        Task(Catalog.App app, boolean install, Phase initialPhase, String initialSummary) {
            this.id = app.packageName();
            this.app = app;
            this.install = install;
            state = new State(app, install, initialPhase, initialSummary, "", -1, false, "");
            transfer = new Network.Transfer((done, total) -> {
                long now = SystemClock.elapsedRealtime();
                String speedText = updateSpeed(done, now);
                int progress = total > 0 ? (int) Math.min(100, done * 100L / total) : -1;
                String sizeText = total > 0
                        ? String.format(Locale.getDefault(), "%.1f / %.1f MB · %d%%",
                        done / 1048576.0, total / 1048576.0, progress)
                        : String.format(Locale.getDefault(), "%.1f MB", done / 1048576.0);
                String summary = speedText.isEmpty() ? sizeText : speedText + " · " + sizeText;
                main.post(() -> {
                    if (tasks.get(id) != this || transferCancelled() || state.phase() != Phase.TRANSFERRING) return;
                    update(this, Phase.TRANSFERRING, summary, speedText, progress, false);
                });
            });
        }

        private synchronized String updateSpeed(long done, long now) {
            if (lastSampleTime == 0) {
                lastSampleTime = now;
                lastSampleBytes = done;
                return "";
            }
            long dt = now - lastSampleTime;
            if (dt >= 300) {
                long db = Math.max(0, done - lastSampleBytes);
                double instant = db * 1000.0 / dt;
                smoothedBps = smoothedBps <= 0 ? instant : smoothedBps * 0.6 + instant * 0.4;
                lastSampleTime = now;
                lastSampleBytes = done;
            }
            return formatSpeed(smoothedBps);
        }

        boolean transferCancelled() { return transfer.cancelled(); }
        boolean hasApkFile() {
            return (prepared != null && !prepared.parts().isEmpty() && prepared.base().file().isFile())
                    || (stageDir != null && new File(stageDir, "base.apk").isFile());
        }
    }

    static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec < 1024) return "";
        if (bytesPerSec < 1048576) return String.format(Locale.getDefault(), "%.0f KB/s", bytesPerSec / 1024.0);
        return String.format(Locale.getDefault(), "%.1f MB/s", bytesPerSec / 1048576.0);
    }

    List<State> all() {
        var result = new ArrayList<State>(tasks.size());
        for (Task t : tasks.values()) result.add(t.state);
        return List.copyOf(result);
    }

    State of(String packageName) {
        Task task = tasks.get(packageName);
        return task == null ? null : task.state;
    }

    int count() { return tasks.size(); }

    boolean isEmpty() { return tasks.isEmpty(); }

    boolean autoInstallEnabled() {
        return store.preferences.getBoolean(StoreRepository.AUTO_INSTALL_DOWNLOADS, true);
    }

    void observe(Runnable update) {
        listener = update;
        changed();
    }

    void remove(Runnable update) {
        if (listener == update) listener = null;
    }

    boolean start(Catalog.App app, boolean install) {
        String id = app.packageName();
        Task existing = tasks.get(id);
        if (existing != null) {
            if (existing.state.canInstallNow() && install) {
                enqueueInstall(id);
                return true;
            }
            if (!existing.state.canRestartDownload() && existing.state.phase() != Phase.FAILED) {
                return false;
            }
            discardTaskFiles(existing);
        }
        Task task = new Task(app, install, Phase.TRANSFERRING, UiText.get(R.string.copy_preparing_download_171, "准备下载…"));
        tasks.put(id, task);
        changed();
        workers.execute(() -> download(task));
        return true;
    }

    boolean enqueueLocal(Apks.Prepared prepared, String name) {
        var apk = prepared.base();
        if (tasks.containsKey(apk.packageName())) return false;
        var app = new Catalog.App(apk.packageName(), name, "system", "", "local-scan", "",
                apk.versionName(), apk.versionCode(), apk.certificates(), "", "", null, null);
        var task = new Task(app, true, Phase.READY, UiText.get(R.string.copy_verified_pending_install_296, "已验证 · 待安装"));
        task.prepared = prepared;
        task.versionLabel = apk.versionName();
        tasks.put(task.id, task);
        update(task, Phase.READY, UiText.get(R.string.copy_verified_pending_install_296, "已验证 · 待安装") + versionSuffix(task), "", 100, true);
        enqueueInstall(task.id);
        return true;
    }

    /** Explicitly removes a task and deletes its local APK (user-triggered cancel or delete). */
    boolean cancel(String packageName) {
        Task task = tasks.get(packageName);
        if (task == null || task.state.phase() == Phase.INSTALLING) return false;
        task.transfer.cancel();
        installQueue.remove(packageName);
        tasks.remove(packageName);
        persistAsync();
        changed();
        discardTaskFiles(task);
        return true;
    }

    void cancelAll() {
        var ids = new ArrayList<>(tasks.keySet());
        for (String id : ids) cancel(id);
    }

    /** Manually or automatically enqueues a verified local APK into the serial install queue. */
    void enqueueInstall(String packageName) {
        Task task = tasks.get(packageName);
        if (task == null || !task.hasApkFile()) return;
        if (task.state.phase() == Phase.INSTALLING || task.state.phase() == Phase.QUEUED) return;
        if (!installQueue.contains(packageName)) installQueue.addLast(packageName);
        update(task, Phase.QUEUED, UiText.get(R.string.copy_queued_for_install_356, "排队等待安装") + versionSuffix(task), "", 100, true);
        pumpInstallQueue();
    }

    /** Called by InstallEngine.finish when any install completes, cancels, or fails. */
    void onInstallFinished(String packageName, boolean success, boolean cancelled, String result) {
        main.post(() -> {
            Task task = tasks.get(packageName);
            boolean wasActive = packageName.equals(activeInstallId);
            if (wasActive) activeInstallId = null;
            if (task != null) {
                if (success) {
                    tasks.remove(packageName);
                    installQueue.remove(packageName);
                    persistAsync();
                    changed();
                } else if (cancelled) {
                    update(task, Phase.CANCELLED, UiText.get(R.string.copy_installation_canceled_can_reinstall_240, "安装已取消 · 可重新安装") + versionSuffix(task),
                            "", 100, task.hasApkFile());
                    persistAsync();
                } else {
                    String msg = (result == null || result.isEmpty()) ? UiText.get(R.string.copy_installation_failed_retryable_237, "安装失败 · 可重试") : result;
                    update(task, Phase.FAILED, msg, "", 100, task.hasApkFile());
                    persistAsync();
                }
            }
            pumpInstallQueue();
        });
    }

    private void pumpInstallQueue() {
        if (activeInstallId != null) return;
        while (!installQueue.isEmpty()) {
            String nextId = installQueue.pollFirst();
            Task task = tasks.get(nextId);
            if (task == null || !task.hasApkFile()) continue;
            var mode = PrivilegedInstall.mode(store);
            if (!modeReadyForInstall(mode)) {
                String hint = mode == PrivilegedInstall.Mode.SHIZUKU
                        ? UiText.get(R.string.copy_verified_authorize_shizuku_then_tap_insta_298, "已验证 · 请先授权 Shizuku 后点击安装")
                        : UiText.get(R.string.copy_verified_grant_unknown_sources_permission_297, "已验证 · 请先授予未知来源权限后点击安装");
                update(task, Phase.READY, hint + versionSuffix(task), "", 100, true);
                persistAsync();
                continue;
            }
            activeInstallId = nextId;
            String label = mode == PrivilegedInstall.Mode.SYSTEM ? UiText.get(R.string.copy_waiting_for_system_install_confirmation_513, "等待系统安装确认…") : UiText.get(R.string.copy_auto_installing_458, "正在自动安装…");
            update(task, Phase.INSTALLING, label + versionSuffix(task), "", -1, true);
            installer.execute(() -> runInstall(task, mode));
            return;
        }
    }

    private void runInstall(Task task, PrivilegedInstall.Mode mode) {
        try {
            if (!"local-scan".equals(task.app.sourceType())) available(task.app);
            Apks.Prepared prepared = task.prepared;
            if (prepared == null) {
                File stage = task.stageDir;
                File apk = stage == null ? null : new File(stage, "base.apk");
                if (apk == null || !apk.isFile()) throw new IOException(UiText.get(R.string.copy_local_package_file_does_not_exist_please_409, "本地安装包文件不存在，请重新下载"));
                Apks.Part part = Apks.inspect(store.context, apk);
                if (!part.packageName().equals(task.app.packageName())) throw new IOException(UiText.get(R.string.copy_local_package_does_not_match_package_name_408, "本地安装包与包名不符"));
                if (!Apks.matchesChannel(task.app.certificates(), part)) throw new IOException(UiText.get(R.string.copy_local_package_signature_verification_fail_410, "本地安装包签名校验失败"));
                prepared = new Apks.Prepared(stage, List.of(part), "", part.versionName());
                task.prepared = prepared;
            }
            InstallEngine.submit(store, prepared, mode, null);
            // For SYSTEM mode, onInstallFinished will be invoked by InstallReceiver/InstallEngine.finish.
            // For ROOT/SHIZUKU mode, InstallEngine.submit already called InstallEngine.finish synchronously!
        } catch (Exception error) {
            String msg = MainActivity.message(error);
            main.post(() -> {
                if (task.id.equals(activeInstallId)) activeInstallId = null;
                if (tasks.get(task.id) == task) {
                    update(task, Phase.FAILED, msg, "", task.hasApkFile() ? 100 : -1, task.hasApkFile());
                    persistAsync();
                }
                pumpInstallQueue();
            });
        }
    }

    private boolean modeReadyForInstall(PrivilegedInstall.Mode mode) {
        return switch (mode) {
            case ROOT -> true;
            case SHIZUKU -> PrivilegedInstall.shizukuGranted();
            case SYSTEM -> store.context.getPackageManager().canRequestPackageInstalls();
        };
    }

    private void download(Task task) {
        long started = System.currentTimeMillis();
        Apks.Prepared prepared = null;
        try {
            Files.createDirectories(downloadsDir.toPath());
            var selected = available(task.app);
            var alternate = abiAlternates.find(store.context, selected);
            var device = LocalFiles.device(store.context);
            var downloadSource = AbiAlternates.preferKnownCompatible(selected, alternate, device.abis()) ? alternate : selected;
            Runnable verifying = () -> main.post(() ->
                    update(task, Phase.VERIFYING, UiText.get(R.string.copy_verifying_package_name_and_signature_455, "正在核对包名与签名…"), "", -1, false));
            try {
                prepared = Apks.download(store.context, StoreRepository.withVersionFloor(downloadSource, store.probe(downloadSource)),
                        task.transfer, downloadsDir, verifying);
            } catch (SplitSelector.IncompatibleAbi incompatible) {
                if (alternate == null || downloadSource == alternate) throw incompatible;
                task.transfer.ensureActive();
                main.post(() -> update(task, Phase.TRANSFERRING, UiText.get(R.string.copy_trying_a_compatible_source_with_the_same_642, "正在尝试同签名的备用来源…"), "", -1, false));
                try {
                    prepared = Apks.download(store.context, StoreRepository.withVersionFloor(alternate, store.probe(alternate)),
                            task.transfer, downloadsDir, verifying);
                    downloadSource = alternate;
                } catch (IOException unavailable) {
                    task.transfer.ensureActive();
                    incompatible.addSuppressed(unavailable);
                    throw new IOException(incompatible.getMessage() + "\n"
                            + UiText.get(R.string.copy_alternate_incompatible, "备用来源也无法提供兼容安装包"), incompatible);
                }
            }
            task.transfer.ensureActive();
            store.verified(downloadSource, prepared, started);
            String version = prepared.base().versionName() + "（" + prepared.base().versionCode() + "）"
                    + (downloadSource == selected ? "" : " · " + downloadSource.sourceType());
            var result = prepared;
            main.post(() -> {
                if (tasks.get(task.id) != task || task.transferCancelled()) {
                    disk.execute(() -> Apks.discard(result.stage()));
                } else if (task.install) {
                    task.prepared = result;
                    task.stageDir = result.stage();
                    task.versionLabel = version;
                    update(task, Phase.READY, UiText.get(R.string.copy_verified_295, "已验证 · ") + version, "", 100, true);
                    persistAsync();
                    if (autoInstallEnabled() && modeReadyForInstall(PrivilegedInstall.mode(store))) {
                        enqueueInstall(task.id);
                    }
                } else {
                    disk.execute(() -> Apks.discard(result.stage()));
                    task.versionLabel = version;
                    update(task, Phase.CHECKED, UiText.get(R.string.copy_verified_295, "已验证 · ") + version, "", 100, false);
                }
            });
        } catch (Exception error) {
            if (prepared != null) {
                File stage = prepared.stage();
                disk.execute(() -> Apks.discard(stage));
            }
            if (task.transferCancelled()) return;
            store.checked(task.app, started, MainActivity.message(error));
            main.post(() -> {
                update(task, Phase.FAILED, MainActivity.message(error), "", -1, false);
                persistAsync();
            });
        }
    }

    private void restorePersisted() {
        if (!indexFile.isFile()) return;
        try {
            String raw = new String(Files.readAllBytes(indexFile.toPath()), StandardCharsets.UTF_8);
            var type = new TypeToken<List<PersistedEntry>>() {};
            List<PersistedEntry> entries = Catalog.JSON.fromJson(raw, type);
            if (entries == null || entries.isEmpty()) return;
            var validStages = new HashSet<String>();
            var restored = new ArrayList<Task>();
            for (var entry : entries) {
                if (entry == null || entry.app() == null || entry.stageName() == null || entry.stageName().isEmpty()) continue;
                File stage = new File(downloadsDir, entry.stageName());
                File apk = new File(stage, "base.apk");
                if (!apk.isFile()) continue;
                validStages.add(entry.stageName());
                Phase phase = Phase.READY;
                try {
                    Phase parsed = Phase.valueOf(entry.phaseName());
                    if (parsed == Phase.CANCELLED || parsed == Phase.FAILED || parsed == Phase.READY) phase = parsed;
                } catch (RuntimeException ignored) { }
                String ver = entry.versionLabel() == null ? "" : entry.versionLabel();
                String summary = (entry.summary() == null || entry.summary().isEmpty())
                        ? (phase == Phase.CANCELLED ? UiText.get(R.string.copy_installation_canceled_can_reinstall_240, "安装已取消 · 可重新安装") : UiText.get(R.string.copy_verified_pending_install_296, "已验证 · 待安装")) + (ver.isEmpty() ? "" : " · " + ver)
                        : entry.summary();
                Task t = new Task(entry.app(), true, phase, summary);
                t.stageDir = stage;
                t.versionLabel = ver;
                t.state = new State(entry.app(), true, phase, summary, "", 100, true, ver);
                restored.add(t);
            }
            // Garbage-collect orphan stage folders not referenced in tasks.json
            File[] children = downloadsDir.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (child.isDirectory() && !validStages.contains(child.getName())) Apks.discard(child);
                }
            }
            if (!restored.isEmpty()) {
                main.post(() -> {
                    for (Task t : restored) tasks.putIfAbsent(t.id, t);
                    changed();
                });
            }
        } catch (IOException | RuntimeException ignored) {
            // Corrupt index is ignored gracefully.
        }
    }

    private void persistAsync() {
        var snapshot = new ArrayList<PersistedEntry>();
        for (Task t : tasks.values()) {
            if (!t.install || t.stageDir == null) continue;
            Phase p = t.state.phase();
            // Persist any task that already has a verified APK on disk.
            if (p == Phase.READY || p == Phase.CANCELLED || p == Phase.QUEUED
                    || p == Phase.INSTALLING || (p == Phase.FAILED && t.hasApkFile())) {
                Phase savedPhase = (p == Phase.QUEUED || p == Phase.INSTALLING) ? Phase.READY : p;
                String savedSummary = (p == Phase.QUEUED || p == Phase.INSTALLING)
                        ? UiText.get(R.string.copy_verified_pending_install_296, "已验证 · 待安装") + versionSuffix(t)
                        : t.state.summary();
                snapshot.add(new PersistedEntry(t.app, t.stageDir.getName(), t.versionLabel,
                        savedPhase.name(), savedSummary));
            }
        }
        disk.execute(() -> {
            try {
                Files.createDirectories(downloadsDir.toPath());
                File tmp = File.createTempFile("tasks-", ".json", downloadsDir);
                try {
                    Files.write(tmp.toPath(), Catalog.JSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8));
                    Files.move(tmp.toPath(), indexFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    tmp.delete();
                }
            } catch (IOException ignored) { }
        });
    }

    private Catalog.App available(Catalog.App app) throws IOException {
        var snapshot = store.snapshot();
        var selected = snapshot.apps().get(app.packageName());
        var imported = snapshot.imported().get(app.packageName());
        boolean sameKey = selected != null && StoreRepository.key(selected).equals(StoreRepository.key(app));
        boolean sameTrustedSigner = selected != null && selected.trusted()
                && Signatures.matches(selected.certificates(), app.certificates());
        if (selected == null || (!sameKey && !sameTrustedSigner)
                || imported != null && imported.trackOnly) {
            throw new IOException(UiText.get(R.string.copy_catalog_source_changed_please_reopen_from_495, "目录来源已更改，请从目录重新打开"));
        }
        return selected;
    }

    private static String versionSuffix(Task task) {
        return task.versionLabel == null || task.versionLabel.isEmpty() ? "" : " · " + task.versionLabel;
    }

    private void update(Task task, Phase phase, String summary, String speed, int progress, boolean hasLocalApk) {
        if (tasks.get(task.id) != task) return;
        task.state = new State(task.app, task.install, phase, summary, speed, progress, hasLocalApk, task.versionLabel);
        changed();
    }

    private void discardTaskFiles(Task task) {
        File dir = task.stageDir != null ? task.stageDir : (task.prepared != null ? task.prepared.stage() : null);
        task.prepared = null;
        task.stageDir = null;
        if (dir != null) disk.execute(() -> Apks.discard(dir));
    }

    private void changed() { if (listener != null) listener.run(); }
}
