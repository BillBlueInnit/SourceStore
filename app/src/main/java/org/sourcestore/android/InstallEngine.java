package org.sourcestore.android;

import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class InstallEngine {
    static final ExecutorService CALLBACKS = Executors.newSingleThreadExecutor();
    private static final long DAY = 24 * 60 * 60 * 1000L;
    private static final Object SELF_UPDATE_LOCK = new Object();

    static final class PendingSelfUpdate extends IOException {
        final List<Integer> sessions;
        final List<String> records;

        PendingSelfUpdate(List<Integer> sessions, List<String> records) {
            this.sessions = sessions;
            this.records = records;
        }
    }

    static void checkSelfUpdate(StoreRepository store, PendingSelfUpdate replace) throws PendingSelfUpdate {
        synchronized (SELF_UPDATE_LOCK) {
            String pkg = store.context.getPackageName();
            var installer = store.context.getPackageManager().getPackageInstaller();
            var sessions = installer.getMySessions().stream()
                    .filter(session -> pkg.equals(session.getAppPackageName()))
                    .map(android.content.pm.PackageInstaller.SessionInfo::getSessionId).sorted()
                    .collect(java.util.stream.Collectors.toList());
            var records = store.dao.pendingInstalls(pkg);
            if (!sessions.isEmpty()) {
                if (replace == null || !replace.sessions.containsAll(sessions)) throw new PendingSelfUpdate(sessions, records);
                for (int id : sessions) {
                    try {
                        installer.abandonSession(id);
                    } catch (RuntimeException error) {
                        if (installer.getSessionInfo(id) != null) throw new PendingSelfUpdate(sessions, records);
                    }
                }
            }
            // An old Room row may outlive the system session or a process interrupted before commit.
            int result = sessions.isEmpty() ? R.string.install_session_ended : R.string.copy_installation_canceled_239;
            for (String id : records) store.dao.endInstall(id, store.context.getString(result), false);
        }
    }

    static void submit(StoreRepository store, Apks.Prepared prepared, PrivilegedInstall.Mode mode, Uri obb) throws Exception {
        if (store.context.getPackageName().equals(prepared.base().packageName())) {
            synchronized (SELF_UPDATE_LOCK) {
                checkSelfUpdate(store, null);
                submitReserved(store, prepared, mode, obb);
            }
        } else {
            submitReserved(store, prepared, mode, obb);
        }
    }

    private static void submitReserved(StoreRepository store, Apks.Prepared prepared, PrivilegedInstall.Mode mode, Uri obb) throws Exception {
        String installId = UUID.randomUUID().toString();
        var row = new StoreDb.InstallLog();
        row.id = installId;
        row.packageName = prepared.base().packageName();
        row.mode = mode.label();
        row.result = mode == PrivilegedInstall.Mode.SYSTEM ? UiText.get(R.string.copy_waiting_for_system_install_confirmation_512, "等待系统安装确认") : UiText.get(R.string.copy_installing_449, "正在安装");
        row.startedAt = System.currentTimeMillis();
        row.pending = true;
        store.db.runInTransaction(() -> {
            if (store.dao.pendingInstall(row.packageName, row.startedAt - DAY) != null) {
                throw new IllegalStateException(UiText.get(R.string.copy_an_install_session_already_exists_for_thi_567, "该应用已有安装会话，请在系统安装器中完成或取消后重试"));
            }
            store.dao.startInstall(row);
        });
        try {
            if (mode == PrivilegedInstall.Mode.SYSTEM) {
                SystemInstall.submit(store.context, prepared, obb, installId);
                return;
            }
            PrivilegedInstall.install(store.context, prepared, mode);
            finish(store, row.id, prepared.stage().getAbsolutePath(), true, false, UiText.get(R.string.copy_installation_succeeded_241, "安装成功"), prepared.note(), obb);
        } catch (Exception error) {
            String result = UiText.get(R.string.copy_installation_failed_236, "安装失败 · ") + MainActivity.message(error);
            if (mode != PrivilegedInstall.Mode.SYSTEM) result += UiText.get(R.string.copy_you_can_switch_back_to_system_installer_i_96, "\n可在设置中切回系统安装");
            store.dao.endInstall(row.id, result, false);
            throw new IOException(result, error);
        }
    }

    static String finish(StoreRepository store, String id, boolean success, String result, String note, Uri tree) {
        return finish(store, id, null, success, false, result, note, tree);
    }

    static String finish(StoreRepository store, String id, String stagePath, boolean success, boolean cancelled,
                         String result, String note, Uri tree) {
        if (id == null || !id.matches("[0-9a-f-]{36}")) return "";
        var row = store.dao.install(id);
        if (row == null || !row.pending) return "";
        File stage = stagePath != null && !stagePath.isEmpty()
                ? new File(stagePath)
                : new File(new File(store.context.getFilesDir(), "staging"), id);
        if (success) {
            String obb = ObbAccess.finish(store.context, stage, row.packageName, note == null ? "" : note, tree);
            if (!obb.isEmpty()) result += "\n" + obb;
        }
        if (store.dao.endInstall(id, result, false) == 0) return "";
        // Never delete APK files on cancel or failure; only delete on success when user enabled cleanup.
        if (success && store.preferences.getBoolean(StoreRepository.DELETE_FILES, false)) Apks.discard(stage);
        var downloads = StoreApplication.downloads(store.context);
        if (downloads != null) downloads.onInstallFinished(row.packageName, success, cancelled, result);
        InstallReceiver.publish(store.context, result);
        return result;
    }
}
