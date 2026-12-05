package org.sourcestore.android;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import rikka.shizuku.Shizuku;

final class PrivilegedInstall {
    enum Mode {
        SYSTEM, SHIZUKU, ROOT;

        String label() {
            return switch (this) {
                case SYSTEM -> UiText.get(R.string.copy_system_519, "系统");
                case SHIZUKU -> "Shizuku";
                case ROOT -> "Root";
            };
        }
    }

    private static final Object SHIZUKU_LOCK = new Object();

    static Mode mode(StoreRepository repository) {
        String chosen = repository.preferences.getString(StoreRepository.INSTALL_MODE, Mode.SYSTEM.name());
        try {
            return Mode.valueOf(chosen);
        } catch (IllegalArgumentException error) {
            return Mode.SYSTEM;
        }
    }

    static boolean shizukuGranted() {
        try {
            return Shizuku.pingBinder() && Shizuku.getVersion() >= 13
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException error) {
            return false;
        }
    }

    static void install(Context context, Apks.Prepared prepared, Mode mode) throws Exception {
        Apks.checkInstalled(context, prepared.base());
        long[] sizes = prepared.parts().stream().mapToLong(part -> part.file().length()).toArray();
        if (mode == Mode.ROOT) {
            var streams = new ArrayList<InputStream>();
            try {
                for (var part : prepared.parts()) streams.add(Files.newInputStream(part.file().toPath()));
                PmSessions.install(true, android.os.Process.myUid() / 100_000, streams, sizes);
            } finally {
                for (var stream : streams) try { stream.close(); } catch (IOException ignored) {}
            }
            return;
        }
        if (!shizukuGranted()) throw new IOException(UiText.get(R.string.copy_shizuku_permission_unavailable_re_authori_84, "Shizuku 权限不可用，请重新授权或切换系统安装"));
        synchronized (SHIZUKU_LOCK) {
            shizuku(context, prepared, sizes);
        }
    }

    private static void shizuku(Context context, Apks.Prepared prepared, long[] sizes) throws Exception {
        var args = new Shizuku.UserServiceArgs(new ComponentName(context, ShizukuInstallerService.class))
                .processNameSuffix("installer").daemon(false).version(1);
        var connected = new CountDownLatch(1);
        var binder = new AtomicReference<IBinder>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                binder.set(service);
                connected.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                binder.set(null);
                connected.countDown();
            }
        };
        var descriptors = new ArrayList<ParcelFileDescriptor>();
        try {
            Shizuku.bindUserService(args, connection);
            if (!connected.await(20, TimeUnit.SECONDS) || binder.get() == null) {
                throw new IOException(UiText.get(R.string.copy_shizuku_install_service_not_ready_switch_78, "Shizuku 安装服务未就绪，请切换系统安装后重试"));
            }
            for (var part : prepared.parts()) {
                descriptors.add(ParcelFileDescriptor.open(part.file(), ParcelFileDescriptor.MODE_READ_ONLY));
            }
            String error = IPrivilegedInstaller.Stub.asInterface(binder.get()).install(descriptors, sizes);
            if (error == null || !error.isEmpty()) throw new IOException(error == null ? UiText.get(R.string.copy_shizuku_install_returned_no_result_77, "Shizuku 安装无结果") : error);
        } catch (android.os.RemoteException | IllegalStateException | SecurityException error) {
            throw new IOException(UiText.get(R.string.copy_shizuku_service_or_authorization_expired_81, "Shizuku 服务或授权失效，请重新授权或切换系统安装"), error);
        } finally {
            for (var fd : descriptors) try { fd.close(); } catch (IOException ignored) {}
            try {
                Shizuku.unbindUserService(args, connection, true);
            } catch (RuntimeException ignored) {
                // The service may already be gone.
            }
        }
    }
}
