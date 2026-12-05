package org.sourcestore.android;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.LinkedHashMap;

public final class InstallReceiver extends BroadcastReceiver {
    static final String EVENT = "org.sourcestore.android.INSTALL_EVENT";
    private static final String CHANNEL = "system-install";
    private static final LinkedHashMap<String, Intent> waiting = new LinkedHashMap<>();

    static Intent next(Context context) {
        var entries = waiting.entrySet().iterator();
        if (!entries.hasNext()) return null;
        var entry = entries.next();
        Intent result = entry.getValue();
        context.getSystemService(NotificationManager.class).cancel(entry.getKey(), 1);
        entries.remove();
        return result;
    }

    @Override public void onReceive(Context context, Intent intent) {
        String id = intent.getStringExtra("stage");
        if (id == null || !id.matches("[0-9a-f-]{36}")) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation != null) {
                waiting.put(id, confirmation);
                notifyConfirmation(context, id, confirmation);
                publish(context, UiText.get(R.string.copy_waiting_for_system_install_confirmation_512, "等待系统安装确认"));
                return;
            }
        }
        waiting.remove(id);
        context.getSystemService(NotificationManager.class).cancel(id, 1);
        String systemMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        boolean success = status == PackageInstaller.STATUS_SUCCESS;
        boolean cancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED;
        String result = switch (status) {
            case PackageInstaller.STATUS_SUCCESS -> UiText.get(R.string.copy_installation_succeeded_241, "安装成功");
            case PackageInstaller.STATUS_FAILURE_ABORTED -> UiText.get(R.string.copy_installation_canceled_239, "安装已取消");
            case PackageInstaller.STATUS_FAILURE_CONFLICT -> UiText.get(R.string.copy_installation_conflict_check_installed_app_231, "安装冲突，请检查已安装应用签名与版本");
            case PackageInstaller.STATUS_FAILURE_BLOCKED -> UiText.get(R.string.copy_installation_blocked_by_system_check_unkn_251, "安装被系统阻止，请检查未知来源权限或系统策略");
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UiText.get(R.string.copy_package_is_incompatible_with_this_device_233, "安装包与设备不兼容");
            case PackageInstaller.STATUS_FAILURE_STORAGE -> UiText.get(R.string.copy_installation_failed_insufficient_device_s_238, "安装失败，设备存储空间不足");
            default -> UiText.get(R.string.copy_installation_failed_235, "安装失败");
        };
        if (!success && !cancelled && systemMessage != null && !systemMessage.isEmpty()) {
            result += " · " + systemMessage.substring(0, Math.min(systemMessage.length(), 1_000));
        }
        String stagePath = intent.getStringExtra("stagePath");
        String obb = intent.getStringExtra("obb");
        String note = intent.getStringExtra("note");
        String finalResult = result;
        var appContext = context.getApplicationContext();
        var pendingResult = goAsync();
        InstallEngine.CALLBACKS.execute(() -> {
            try {
                InstallEngine.finish(new StoreRepository(appContext), id, stagePath, success, cancelled,
                        finalResult, note, obb == null ? null : Uri.parse(obb));
            } finally {
                pendingResult.finish();
            }
        });
        var data = new Data.Builder().putString("id", id).putString("stagePath", stagePath)
                .putString("result", finalResult)
                .putBoolean("success", success)
                .putBoolean("cancelled", cancelled)
                .putString("obb", obb)
                .putString("note", note).build();
        var job = new OneTimeWorkRequest.Builder(Finalize.class).setInputData(data).build();
        WorkManager.getInstance(context).enqueueUniqueWork("install-result-" + id, ExistingWorkPolicy.KEEP, job);
    }

    static void publish(Context context, String message) {
        context.sendBroadcast(new Intent(EVENT).setPackage(context.getPackageName()).putExtra("message", message));
    }

    private static void notifyConfirmation(Context context, String id, Intent confirmation) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        var notifications = context.getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, UiText.get(R.string.copy_system_install_confirmation_523, "系统安装确认"), NotificationManager.IMPORTANCE_DEFAULT));
        var pending = PendingIntent.getActivity(context, id.hashCode(), confirmation,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        notifications.notify(id, 1, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_manage).setContentTitle(UiText.get(R.string.copy_waiting_for_system_install_confirmation_512, "等待系统安装确认"))
                .setContentText(UiText.get(R.string.copy_tap_to_continue_installation_483, "点按以继续安装")).setContentIntent(pending).setAutoCancel(true).build());
    }

    public static final class Finalize extends Worker {
        public Finalize(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }

        @NonNull @Override public Result doWork() {
            String uri = getInputData().getString("obb");
            InstallEngine.finish(new StoreRepository(getApplicationContext()), getInputData().getString("id"),
                    getInputData().getString("stagePath"),
                    getInputData().getBoolean("success", false),
                    getInputData().getBoolean("cancelled", false),
                    getInputData().getString("result"),
                    getInputData().getString("note"), uri == null ? null : Uri.parse(uri));
            return Result.success();
        }
    }
}
