package org.sourcestore.android;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;

import java.io.IOException;
import java.nio.file.Files;

final class SystemInstall {
    static void submit(Context context, Apks.Prepared prepared, Uri obb) throws IOException {
        submit(context, prepared, obb, prepared.stage().getName());
    }

    static void submit(Context context, Apks.Prepared prepared, Uri obb, String installId) throws IOException {
        var info = prepared.base();
        Apks.checkInstalled(context, info);
        if (!context.getPackageManager().canRequestPackageInstalls()) {
            throw new IOException(UiText.get(R.string.copy_allow_sourcestore_to_install_unknown_apps_573, "请先在系统设置中允许 SourceStore 安装未知应用，再重试"));
        }
        var installer = context.getPackageManager().getPackageInstaller();
        var params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(info.packageName());
        params.setSize(prepared.parts().stream().mapToLong(part -> part.file().length()).sum());
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        int id = installer.createSession(params);
        try (var session = installer.openSession(id)) {
            int index = 0;
            for (var part : prepared.parts()) {
                String name = index++ == 0 ? "base.apk" : "split_" + index + ".apk";
                try (var in = Files.newInputStream(part.file().toPath());
                     var out = session.openWrite(name, 0, part.file().length())) {
                    long limit = Sources.ARKNIGHTS_PACKAGE.equals(info.packageName())
                            ? Network.MAX_GAME_APK_GIB * Network.MAX_APK : Network.MAX_APK;
                    Network.copy(in, out, limit, new Network.Transfer(null), part.file().length());
                    session.fsync(out);
                }
            }
            Intent callback = new Intent(context, InstallReceiver.class)
                    .setData(Uri.parse("sourcestore://session/" + id))
                    .putExtra("stage", installId)
                    .putExtra("stagePath", prepared.stage().getAbsolutePath())
                    .putExtra("packageName", info.packageName())
                    .putExtra("note", prepared.note())
                    .putExtra("obb", obb == null ? null : obb.toString());
            var pending = PendingIntent.getBroadcast(context, id, callback,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            session.commit(pending.getIntentSender());
        } catch (Exception error) {
            try {
                installer.abandonSession(id);
            } catch (RuntimeException ignored) {
                // It may already have been abandoned by Android.
            }
            throw error;
        }
    }
}
