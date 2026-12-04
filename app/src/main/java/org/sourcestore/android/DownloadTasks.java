package org.sourcestore.android;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns manual downloads independently of the screen displaying them. */
final class DownloadTasks {
    enum Phase { TRANSFERRING, VERIFYING, READY, CHECKED, INSTALLING, FAILED }

    record State(Catalog.App app, boolean install, Phase phase, String summary, int progress) {
        boolean running() { return phase == Phase.TRANSFERRING || phase == Phase.VERIFYING; }
        boolean canStartAnother() { return phase == Phase.FAILED || phase == Phase.CHECKED; }
    }

    private final StoreRepository store;
    private final File staging;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newFixedThreadPool(4);
    private Task current;
    private Runnable listener;

    DownloadTasks(Context application) {
        store = new StoreRepository(application);
        File base = new File(application.getCacheDir(), "manual-downloads");
        staging = new File(base, java.util.UUID.randomUUID().toString());
        worker.execute(() -> {
            File[] previous = base.listFiles();
            if (previous != null) for (File directory : previous) {
                if (!directory.equals(staging)) Apks.discard(directory);
            }
        });
    }

    private final class Task {
        final Catalog.App app;
        final boolean install;
        final Network.Transfer transfer;
        State state;
        Apks.Prepared prepared;

        Task(Catalog.App app, boolean install) {
            this.app = app;
            this.install = install;
            state = new State(app, install, Phase.TRANSFERRING, "准备下载", -1);
            transfer = new Network.Transfer((done, total) -> main.post(() -> {
                if (current != this || transferCancelled() || state.phase() != Phase.TRANSFERRING) return;
                int progress = total > 0 ? (int) Math.min(100, done * 100L / total) : -1;
                update(this, Phase.TRANSFERRING, String.format(Locale.getDefault(), "%.1f MB%s",
                        done / 1048576.0, progress >= 0 ? " · " + progress + "%" : ""), progress);
            }));
        }

        boolean transferCancelled() { return transfer.cancelled(); }
    }

    State state() { return current == null ? null : current.state; }

    void observe(Runnable update) {
        listener = update;
        changed();
    }

    void remove(Runnable update) {
        if (listener == update) listener = null;
    }

    boolean start(Catalog.App app, boolean install) {
        if (current != null && !current.state.canStartAnother()) return false;
        Task task = new Task(app, install);
        current = task;
        changed();
        worker.execute(() -> download(task));
        return true;
    }

    boolean cancel() {
        Task task = current;
        if (task == null || task.state.phase() == Phase.INSTALLING || !task.transfer.cancel()) return false;
        current = null;
        changed();
        if (task.prepared != null) removeFiles(task.prepared);
        return true;
    }

    void install(PrivilegedInstall.Mode mode) {
        Task task = current;
        if (task == null || task.state.phase() != Phase.READY || task.prepared == null) return;
        Apks.Prepared prepared = task.prepared;
        task.prepared = null;
        update(task, Phase.INSTALLING, "正在交给系统安装", -1);
        worker.execute(() -> {
            Apks.Prepared moved = null;
            try {
                available(task.app);
                moved = Apks.moveToInstallStage(store.context, prepared);
                InstallEngine.submit(store, moved, mode, null);
                main.post(() -> {
                    if (current == task) {
                        current = null;
                        changed();
                    }
                });
            } catch (Exception error) {
                Apks.discard((moved == null ? prepared : moved).stage());
                main.post(() -> update(task, Phase.FAILED, MainActivity.message(error), -1));
            }
        });
    }

    private void download(Task task) {
        long started = System.currentTimeMillis();
        Apks.Prepared prepared = null;
        try {
            var selected = available(task.app);
            prepared = Apks.download(store.context, StoreRepository.withVersionFloor(selected, store.probe(selected)),
                    task.transfer, staging, () -> main.post(() -> update(task, Phase.VERIFYING, "正在核对包名与签名", -1)));
            task.transfer.ensureActive();
            store.verified(selected, prepared, started);
            String version = prepared.base().versionName() + "（" + prepared.base().versionCode() + "）";
            var result = prepared;
            main.post(() -> {
                if (current != task || task.transferCancelled()) {
                    removeFiles(result);
                } else if (task.install) {
                    task.prepared = result;
                    update(task, Phase.READY, "已验证 · " + version, 100);
                } else {
                    removeFiles(result);
                    update(task, Phase.CHECKED, "已验证 · " + version, 100);
                }
            });
        } catch (Exception error) {
            if (prepared != null) Apks.discard(prepared.stage());
            if (task.transferCancelled()) return;
            store.checked(task.app, started, MainActivity.message(error));
            main.post(() -> update(task, Phase.FAILED, MainActivity.message(error), -1));
        }
    }

    private Catalog.App available(Catalog.App app) throws IOException {
        var snapshot = store.snapshot();
        var selected = snapshot.apps().get(app.packageName());
        var imported = snapshot.imported().get(app.packageName());
        if (selected == null || !StoreRepository.key(selected).equals(StoreRepository.key(app))
                || imported != null && imported.trackOnly) {
            throw new IOException("目录来源已更改，请从目录重新打开");
        }
        return selected;
    }

    private void update(Task task, Phase phase, String summary, int progress) {
        if (current != task) return;
        task.state = new State(task.app, task.install, phase, summary, progress);
        changed();
    }

    private void removeFiles(Apks.Prepared prepared) { worker.execute(() -> Apks.discard(prepared.stage())); }
    private void changed() { if (listener != null) listener.run(); }
}
