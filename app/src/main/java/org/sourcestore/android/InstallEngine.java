package org.sourcestore.android;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class InstallEngine {
    static final ExecutorService CALLBACKS = Executors.newSingleThreadExecutor();
    private static final long DAY = 24 * 60 * 60 * 1000L;

    static void submit(StoreRepository store, Apks.Prepared prepared, PrivilegedInstall.Mode mode, Uri obb) throws Exception {
        var row = new StoreDb.InstallLog();
        row.id = prepared.stage().getName();
        row.packageName = prepared.base().packageName();
        row.mode = mode.label;
        row.result = "正在提交系统安装服务";
        row.startedAt = System.currentTimeMillis();
        row.pending = true;
        store.db.runInTransaction(() -> {
            if (store.dao.pendingInstall(row.packageName, row.startedAt - DAY) != null) {
                throw new IllegalStateException("该应用已有安装会话，请在系统安装器中完成或取消后重试");
            }
            store.dao.startInstall(row);
        });
        try {
            if (mode == PrivilegedInstall.Mode.SYSTEM) {
                SystemInstall.submit(store.context, prepared, obb);
                return;
            }
            PrivilegedInstall.install(store.context, prepared, mode);
            finish(store, row.id, true, "安装成功", prepared.note(), obb);
        } catch (Exception error) {
            String result = "安装失败 · " + MainActivity.message(error);
            if (mode != PrivilegedInstall.Mode.SYSTEM) result += "\n可在管理中切回系统安装";
            store.dao.endInstall(row.id, result, false);
            throw new IOException(result, error);
        }
    }

    static String finish(StoreRepository store, String id, boolean success, String result, String note, Uri tree) {
        if (id == null || !id.matches("[0-9a-f-]{36}")) return "";
        var row = store.dao.install(id);
        if (row == null || !row.pending) return "";
        File stage = new File(new File(store.context.getFilesDir(), "staging"), id);
        if (success) {
            String obb = ObbAccess.finish(store.context, stage, row.packageName, note == null ? "" : note, tree);
            if (!obb.isEmpty()) result += "\n" + obb;
        }
        if (store.dao.endInstall(id, result, false) == 0) return "";
        if (success && store.preferences.getBoolean(StoreRepository.DELETE_FILES, false)) Apks.discard(stage);
        InstallReceiver.publish(store.context, result);
        return result;
    }
}
