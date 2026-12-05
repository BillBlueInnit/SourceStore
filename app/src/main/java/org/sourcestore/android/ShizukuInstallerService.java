package org.sourcestore.android;

import android.content.Context;
import android.os.Binder;
import android.os.ParcelFileDescriptor;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Binder service launched by Shizuku with the authorization of SourceStore. */
public final class ShizukuInstallerService extends IPrivilegedInstaller.Stub {
    private final int ownerUid;

    public ShizukuInstallerService(Context context) {
        ownerUid = context.getApplicationInfo().uid;
    }

    @Override public String install(List<ParcelFileDescriptor> apks, long[] sizes) {
        var inputs = new ArrayList<InputStream>();
        try {
            int caller = Binder.getCallingUid();
            if (caller != ownerUid) throw new SecurityException(UiText.get(R.string.copy_install_caller_does_not_match_authorized_252, "安装调用者与授权应用不符"));
            if (apks == null || sizes == null || apks.size() != sizes.length || apks.size() > 256) {
                throw new IllegalArgumentException(UiText.get(R.string.copy_invalid_install_group_parameters_248, "安装组参数无效"));
            }
            for (var fd : apks) inputs.add(new ParcelFileDescriptor.AutoCloseInputStream(fd));
            // AOSP uses 100,000 UIDs per Android user/profile.
            PmSessions.install(false, caller / 100_000, inputs, sizes);
            return "";
        } catch (Exception error) {
            String message = error.getMessage();
            return message == null ? error.getClass().getSimpleName() : message;
        } finally {
            if (apks != null) for (var fd : apks) {
                if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) {}
            }
        }
    }

    @Override public void destroy() {
        int caller = Binder.getCallingUid();
        if (caller == ownerUid || caller == 0 || caller == 2000) System.exit(0);
    }
}
