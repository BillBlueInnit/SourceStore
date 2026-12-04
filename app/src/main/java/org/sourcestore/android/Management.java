package org.sourcestore.android;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.text.InputType;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

final class Management {
    static final String APPEARANCE = "appearance";
    static final String MOTION = "interface-motion";
    static final String REMOTE_ICONS = "remote-app-icons";

    private static final int SHIZUKU_REQUEST = 3101;
    private final MainActivity activity;
    private final StoreRepository store;
    private final ActivityResultLauncher<String[]> filePicker;
    private final ActivityResultLauncher<Uri> treePicker;
    private final ActivityResultLauncher<Uri> obbPicker;
    private final ActivityResultLauncher<String[]> importPicker;
    private final ActivityResultLauncher<String> notificationPermission;
    private Apks.Prepared localPending;
    private Uri obbTree;
    private boolean awaitingSystemGrant;
    private boolean localSubmitting;
    private List<MainActivity.Row> scanned = List.of();
    private List<StoreDb.InstallLog> latestHistory;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermission = this::onShizukuPermission;

    private void onShizukuPermission(int request, int result) {
        if (request != SHIZUKU_REQUEST) return;
        if (result == PackageManager.PERMISSION_GRANTED && PrivilegedInstall.shizukuGranted()) {
            choose(PrivilegedInstall.Mode.SHIZUKU);
            activity.toast("已启用 Shizuku 安装");
        } else activity.toast("Shizuku 未授权，安装模式可在管理中切换");
    }

    Management(MainActivity activity) {
        this.activity = activity;
        store = activity.store;
        filePicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) open(uri); });
        treePicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(),
                tree -> { if (tree != null) scan(tree); });
        obbPicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), this::acceptObb);
        importPicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) imported(uri); });
        notificationPermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                granted -> activity.toast(granted ? "已开启系统安装确认通知" : "返回 SourceStore 前台可继续系统安装确认"));
        Shizuku.addRequestPermissionResultListener(shizukuPermission);
    }

    void rows(List<MainActivity.Row> rows) {
        int updates = activity.availableUpdates().size();
        rows.add(MainActivity.Row.hero("应用更新", updates == 0 ? "检查订阅目录与已安装应用的最新版本" : updates + " 款应用有可用更新",
                R.drawable.ic_refresh, activity::openUpdates));
        rows.add(MainActivity.Row.heading("应用"));
        rows.add(MainActivity.Row.action("下载任务", "查看当前下载、验签与待安装任务", R.drawable.ic_download, activity::openDownloads));
        rows.add(MainActivity.Row.action("已安装应用", "查看系统允许查询的已安装应用", R.drawable.ic_apps, activity::openInstalled));
        rows.add(MainActivity.Row.action("安装记录", "查看历史安装结果与状态", R.drawable.ic_history, activity::openHistory));
        rows.add(MainActivity.Row.heading("本地安装包"));
        if (localPending != null) rows.add(MainActivity.Row.action("继续本地安装", "继续安装上次已验签的安装包", R.drawable.ic_play, this::preview));
        rows.add(MainActivity.Row.action("选择安装包", "支持 APK、APKS、XAPK、APKM", R.drawable.ic_download, this::chooseFile));
        rows.add(MainActivity.Row.action("扫描目录", "批量扫描文件夹中的本地安装包", R.drawable.ic_folder, this::chooseFolder));
    }

    void updateRows(List<MainActivity.Row> rows) {
        rows.add(MainActivity.Row.hero("检查更新", "核对订阅来源与本机已安装应用版本",
                R.drawable.ic_refresh, this::requestUpdate));
        var apps = activity.availableUpdates();
        rows.add(MainActivity.Row.heading("可更新应用"));
        if (apps.isEmpty()) rows.add(MainActivity.Row.caption("当前暂无可用更新"));
        for (var app : apps) rows.add(MainActivity.Row.app(app));
    }

    void settingsRows(List<MainActivity.Row> rows) {
        var mode = PrivilegedInstall.mode(store);
        rows.add(MainActivity.Row.heading("外观"));
        rows.add(MainActivity.Row.action("主题外观", appearanceLabel(), R.drawable.ic_theme, this::chooseAppearance));
        rows.add(preference("界面动效", "启用页面切换、详情过渡与预测性返回动画", R.drawable.ic_play, MOTION, true));
        rows.add(preference("联网加载图标", "从目录来源获取并本地缓存应用图标", R.drawable.ic_apps, REMOTE_ICONS, true));
        rows.add(MainActivity.Row.heading("安装与更新"));
        rows.add(MainActivity.Row.action("安装模式", mode.label, R.drawable.ic_download, this::modes));
        rows.add(preference("安装成功后清理暂存包", "仅清理应用内暂存，保留原文件",
                R.drawable.ic_folder, StoreRepository.DELETE_FILES, false));
        rows.add(MainActivity.Row.toggle("后台自动更新", "仅对详情页中已单独开启的应用生效",
                R.drawable.ic_refresh, store.preferences.getBoolean(StoreRepository.AUTO_ENABLED, false), enabled -> {
                    if (enabled && PrivilegedInstall.mode(store) == PrivilegedInstall.Mode.SYSTEM) {
                        activity.toast("需切换为 Shizuku 或 Root 安装模式后方可启用");
                        activity.render();
                        return;
                    }
                    store.preferences.edit().putBoolean(StoreRepository.AUTO_ENABLED, enabled).apply();
                }));
        rows.add(preference("后台安装仅限 Wi-Fi", "避免在移动网络下自动下载大体积安装包", R.drawable.ic_source, StoreRepository.WIFI_ONLY, true));
        rows.add(MainActivity.Row.action("安装未知应用权限", "在系统设置中管理安装来源授权", R.drawable.ic_check, activity::unknownSources));
        if (Build.VERSION.SDK_INT >= 33) {
            boolean granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            rows.add(MainActivity.Row.action("安装确认通知", granted ? "已允许" : "未允许",
                    R.drawable.ic_notification, () -> {
                        if (granted) openNotificationSettings();
                        else notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
                    }));
        }
        rows.add(MainActivity.Row.heading("目录与关于"));
        rows.add(MainActivity.Row.action("订阅与导入", "管理内置目录、HTTPS 订阅与 Obtainium 导入", R.drawable.ic_source, activity::openSources));
        rows.add(MainActivity.Row.action("关于 SourceStore", "版本 " + version(), R.drawable.ic_info, activity::openAbout));
    }

    private MainActivity.Row preference(String title, String summary, int icon, String key, boolean fallback) {
        return MainActivity.Row.toggle(title, summary, icon, store.preferences.getBoolean(key, fallback),
                enabled -> store.preferences.edit().putBoolean(key, enabled).apply());
    }

    private String appearanceLabel() {
        return switch (AppCompatDelegate.getDefaultNightMode()) {
            case AppCompatDelegate.MODE_NIGHT_NO -> "浅色";
            case AppCompatDelegate.MODE_NIGHT_YES -> "深色";
            default -> "跟随系统";
        };
    }

    private void chooseAppearance() {
        int[] values = {AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES};
        int current = AppCompatDelegate.getDefaultNightMode();
        int checked = current == values[1] ? 1 : current == values[2] ? 2 : 0;
        new MaterialAlertDialogBuilder(activity).setTitle("主题")
                .setSingleChoiceItems(new String[]{"跟随系统", "浅色", "深色"}, checked, (dialog, index) -> {
                    dialog.dismiss();
                    store.preferences.edit().putInt(APPEARANCE, values[index]).apply();
                    AppCompatDelegate.setDefaultNightMode(values[index]);
                    activity.render();
                }).setNegativeButton("关闭", null).show();
    }

    private void openNotificationSettings() {
        activity.startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
    }

    void sourceRows(List<MainActivity.Row> rows) {
        rows.add(MainActivity.Row.toggle("内置订阅", activity.snapshot.builtInCount() + " 款应用 · 可离线浏览",
                R.drawable.ic_apps, store.preferences.getBoolean(StoreRepository.BUILT_IN_ENABLED, true), enabled -> {
                    store.preferences.edit().putBoolean(StoreRepository.BUILT_IN_ENABLED, enabled).apply();
                    activity.loadCatalog();
                }));
        rows.add(MainActivity.Row.heading("自定义来源"));
        rows.add(MainActivity.Row.action("添加 HTTPS 订阅", "", R.drawable.ic_add, this::addFeed));
        rows.add(MainActivity.Row.action("导入 Obtainium 配置", "", R.drawable.ic_folder,
                () -> importPicker.launch(new String[]{"*/*"})));
        if (!activity.snapshot.imported().isEmpty()) {
            rows.add(MainActivity.Row.action("已导入的应用", "", R.drawable.ic_apps, this::manageImports));
        }
        for (var feed : activity.snapshot.feeds()) {
            String name = feed.sourceId.isEmpty() ? Network.https(feed.url).host() : feed.sourceId;
            String subtitle = !feed.enabled ? "停用" : !feed.error.isEmpty() ? "检查失败" : feed.goodAt > 0 ? "已同步" : "待刷新";
            rows.add(MainActivity.Row.action(name, subtitle, R.drawable.ic_source, () -> showFeed(feed)));
        }
        if (!activity.snapshot.conflicts().isEmpty()) {
            rows.add(MainActivity.Row.action("查看来源冲突", activity.snapshot.conflicts().size() + " 项",
                    R.drawable.ic_news, () -> activity.showList("来源冲突", activity.snapshot.conflicts(), "")));
        }
    }

    private void requestUpdate() {
        if (!activity.requireOnline(this::requestUpdate)) return;
        Updates.request(activity);
        activity.toast("已安排订阅和更新检查");
    }

    void aboutRows(List<MainActivity.Row> rows) {
        rows.add(MainActivity.Row.hero(activity.getString(R.string.app_name), "版本 " + version(),
                R.drawable.ic_store, null));
        rows.add(MainActivity.Row.heading("更新"));
        rows.add(MainActivity.Row.action("检查更新", "GitHub Releases", R.drawable.ic_refresh, this::checkSelfUpdate));
        rows.add(MainActivity.Row.action("发布记录", "BillBlueInnit/SourceStore", R.drawable.ic_source,
                () -> openGitHub(StoreRelease.RELEASES)));
        rows.add(MainActivity.Row.heading("项目"));
        rows.add(MainActivity.Row.action("内置订阅", activity.snapshot.builtInEnabled()
                        ? activity.snapshot.builtInCount() + " 款应用" : "已停用",
                R.drawable.ic_apps, activity::openSources));
        rows.add(MainActivity.Row.action("来源与许可", "", R.drawable.ic_news, this::showLicenses));
    }

    private String version() {
        var info = Apks.installed(store.context, store.context.getPackageName(), 0);
        return info == null ? "未知" : info.versionName + "（" + Apks.code(info) + "）";
    }

    private void showLicenses() {
        new MaterialAlertDialogBuilder(activity).setTitle("来源与许可")
                .setMessage("内置目录候选清单基于 China-Obtainium-Apps（MIT），优先使用应用宝分发渠道，并辅以 vivo 应用商店与官方直链。SourceStore 在设备端完整核对 APK 包名、版本与签名证书。"
                        + "\n\n第三方组件（Material Components、AndroidX、Glide、OkHttp、AOSP apksig、Shizuku）遵循各自的开源许可协议。")
                .setNegativeButton("关闭", null).setPositiveButton("查看目录仓库", (d, w) -> {
                    var intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/BillBlueInnit/China-Obtainium-Apps"));
                    try { activity.startActivity(intent); } catch (android.content.ActivityNotFoundException error) {
                        activity.toast("设备未安装网页浏览器");
                    }
                }).show();
    }

    private void openGitHub(String url) {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (android.content.ActivityNotFoundException error) { activity.toast("设备未提供网页浏览器"); }
    }

    private void checkSelfUpdate() {
        if (!activity.requireOnline(this::checkSelfUpdate)) return;
        activity.transfer("检查 SourceStore 更新", "正在查询 GitHub Releases", token -> {
            var installed = Apks.installed(store.context, store.context.getPackageName(), 0);
            if (installed == null || installed.versionName == null) throw new IOException("无法读取当前版本");
            return StoreRelease.check(installed.versionName, token);
        }, release -> new MaterialAlertDialogBuilder(activity).setTitle("SourceStore 更新")
                .setMessage("当前版本  " + version() + "\n最新发布  " + release.version() + "\n\n"
                        + (release.newer() ? "可以查看新版本和安装包。" : "当前版本没有可用更新。"))
                .setNegativeButton("关闭", null)
                .setPositiveButton("查看发布", (dialog, button) -> openGitHub(release.page())).show(),
                null, this::checkSelfUpdate, true);
    }

    private void chooseFile() { filePicker.launch(new String[]{"*/*"}); }

    private void chooseFolder() {
        new MaterialAlertDialogBuilder(activity).setTitle("扫描本地安装包")
                .setItems(new String[]{"授权目录", "使用 Root 扫描目录", "选择单文件"}, (d, index) -> {
                    switch (index) {
                        case 0 -> treePicker.launch(null);
                        case 1 -> chooseRootDirectory();
                        default -> chooseFile();
                    }
                }).setNegativeButton("取消", null).show();
    }

    private void chooseRootDirectory() {
        input("选择 Root 扫描目录", "设备须已有 Root，仅扫描指定的共享存储目录", InputType.TYPE_CLASS_TEXT,
                "/sdcard/Download", this::scanRoot);
    }

    private void scanRoot(String directory) {
        activity.transfer("扫描本地安装包", "正在通过 Root 读取指定目录",
                token -> RootFiles.scan(directory, token), result -> {
                    var rows = new ArrayList<MainActivity.Row>();
                    for (var file : result.files()) {
                        rows.add(MainActivity.Row.action(file.name(), file.path(), R.drawable.ic_download, () -> openRoot(file)));
                    }
                    openScan(rows, result.truncated());
                }, null, this::chooseRootDirectory, true);
    }

    private void scan(Uri tree) {
        activity.transfer("扫描本地安装包", "正在列出目录中的 APK、APKS、XAPK 和 APKM",
                token -> LocalFiles.scan(store.context, tree, token), result -> {
                    var rows = new ArrayList<MainActivity.Row>();
                    for (var file : result.files()) {
                        rows.add(MainActivity.Row.action(file.name(), "", R.drawable.ic_download, () -> open(file.uri())));
                    }
                    openScan(rows, result.truncated());
                }, null, this::chooseFolder, true);
    }

    private void openScan(List<MainActivity.Row> rows, boolean truncated) {
        var result = new ArrayList<MainActivity.Row>();
        result.add(MainActivity.Row.caption(rows.isEmpty() ? "在所选目录中未找到可读取的安装包"
                : "找到 " + rows.size() + " 个安装包" + (truncated ? " · 已达到扫描上限" : "")));
        result.addAll(rows);
        scanned = List.copyOf(result);
        activity.openScanResults();
    }

    void scanRows(List<MainActivity.Row> rows) {
        rows.addAll(scanned);
        rows.add(MainActivity.Row.action("扫描其他目录", "", R.drawable.ic_folder, this::chooseFolder));
    }

    private void openRoot(RootFiles.FileEntry file) {
        activity.transfer("本地安装包", "正在读取文件并验证原厂签名",
                token -> LocalFiles.prepareRoot(store.context, file, token), this::previewPrepared,
                prepared -> Apks.discard(prepared.stage()), () -> openRoot(file), true);
    }

    void open(Uri uri) {
        activity.transfer("本地安装包", "正在读取文件并验证原厂签名", token -> LocalFiles.prepare(store.context, uri,
                        LocalFiles.name(store.context, uri), token), this::previewPrepared,
                prepared -> Apks.discard(prepared.stage()), () -> open(uri), true);
    }

    private void previewPrepared(Apks.Prepared prepared) {
        clearPending();
        localPending = prepared;
        preview();
    }

    private void preview() {
        if (localPending == null || activity.isDestroyed()) return;
        var plan = localPending;
        var part = plan.base();
        String body = part.packageName() + "\n版本 " + part.versionName() + "（" + part.versionCode() + "）"
                + "\n本次安装会话包含 " + plan.parts().size() + " 个 APK"
                + "\n签名 SHA-256\n" + String.join("\n", part.certificates());
        if (!plan.note().isEmpty()) body += "\n\n" + (obbTree == null ? plan.note() : "安装成功后会尝试将 OBB 写入已选目录。");
        var dialog = new MaterialAlertDialogBuilder(activity).setTitle("确认本地安装包").setMessage(body)
                .setNegativeButton("取消", (d, w) -> clearPending()).setOnCancelListener(d -> clearPending())
                .setPositiveButton("安装", (d, w) -> submitLocal());
        if (Build.VERSION.SDK_INT <= 29 && !plan.note().isEmpty()) {
            dialog.setNeutralButton("授权 OBB 目录", (d, w) -> obbPicker.launch(null));
        }
        dialog.show();
    }

    private void acceptObb(Uri tree) {
        if (localPending == null) return;
        if (ObbAccess.allowedTree(tree, localPending.base().packageName())) {
            try {
                activity.getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                obbTree = tree;
            } catch (SecurityException error) {
                activity.toast("未获得目标 OBB 目录的读写授权");
            }
        } else if (tree != null) activity.toast("请选择安装包实际包名对应的 Android/obb 子目录");
        preview();
    }

    private void submitLocal() {
        if (activity.busy()) { activity.toast("已有下载、安装或检查任务"); return; }
        if (localPending == null || !activity.authorizeInstall(() -> awaitingSystemGrant = true)) {
            activity.render();
            return;
        }
        var prepared = localPending;
        var mode = PrivilegedInstall.mode(store);
        var tree = obbTree;
        activity.transfer("安装本地文件", "正在将已验证的 APK 交给 Android 安装服务", token -> {
            try {
                InstallEngine.submit(store, prepared, mode, tree);
                return prepared;
            } catch (Exception error) {
                if (token.cancelled()) Apks.discard(prepared.stage());
                activity.runOnUiThread(() -> localSubmitting = false);
                throw error;
            }
        }, result -> {
            localSubmitting = false;
            if (localPending == result) {
                localPending = null;
                obbTree = null;
            }
            activity.render();
            if (mode == PrivilegedInstall.Mode.SYSTEM) activity.toast("已提交给系统安装器");
        }, null, this::submitLocal, false);
        localSubmitting = true;
    }

    void onResume() {
        if (!awaitingSystemGrant) return;
        awaitingSystemGrant = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) preview();
    }

    private void clearPending() {
        if (localPending != null && !localSubmitting) {
            var stage = localPending.stage();
            localPending = null;
            obbTree = null;
            activity.io.execute(() -> Apks.discard(stage));
        }
    }

    private void addFeed() {
        input("添加 HTTPS 订阅", "目录 JSON 的 HTTPS 地址", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                value -> activity.transfer("添加订阅", "正在验证订阅地址", token -> store.addFeed(value), url -> {
                    activity.loadCatalog();
                    refreshFeed(url);
                }, null, this::addFeed, true));
    }

    private void refreshFeed(String url) {
        if (!activity.requireOnline(() -> refreshFeed(url))) return;
        activity.transfer("刷新订阅", "正在读取并验证目录", token -> { store.refresh(url, token); return url; },
                ignored -> activity.toast("订阅检查完成"), null, () -> refreshFeed(url), true);
    }

    private void showFeed(StoreDb.Subscription row) {
        var message = new StringBuilder(row.url);
        if (row.checkedAt != 0) message.append("\n最近检查 ").append(MainActivity.when(row.checkedAt));
        if (row.goodAt != 0) message.append("\n最后成功 ").append(MainActivity.when(row.goodAt));
        if (!row.error.isEmpty()) message.append("\n").append(row.error).append("\n保留最后可用目录");
        var dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(row.sourceId.isEmpty() ? "订阅" : row.sourceId)
                .setMessage(message)
                .setNegativeButton("删除", (d, w) -> confirmDeleteFeed(row.url))
                .setPositiveButton(row.enabled ? "刷新" : "启用", (d, w) -> {
                    if (row.enabled) refreshFeed(row.url);
                    else activity.io.execute(() -> store.dao.enable(row.url, true));
                });
        if (row.enabled) dialog.setNeutralButton("停用", (d, w) -> activity.io.execute(() -> store.dao.enable(row.url, false)));
        dialog.show();
    }

    private void confirmDeleteFeed(String url) {
        new MaterialAlertDialogBuilder(activity).setTitle("删除订阅")
                .setMessage("将移除订阅地址和该目录的本地缓存。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除订阅", (d, w) -> activity.io.execute(() -> store.dao.deleteFeed(url))).show();
    }

    private void imported(Uri uri) {
        activity.transfer("导入 Obtainium", "正在读取配置与比较来源", token -> {
            try (var input = store.context.getContentResolver().openInputStream(uri); var out = new ByteArrayOutputStream()) {
                if (input == null) throw new IOException("无法读取文件");
                Network.copy(input, out, Catalog.LIMIT, token, -1);
                return Obtainium.parse(new String(out.toByteArray(), StandardCharsets.UTF_8), store.snapshot().apps());
            }
        }, this::importPreview, null, () -> imported(uri), true);
    }

    private void importPreview(Obtainium.Preview result) {
        var summary = new StringBuilder("可导入 ").append(result.entries().size()).append(" 项");
        for (var entry : result.entries()) summary.append("\n").append(entry.app().name()).append(" · ").append(entry.app().sourceType());
        if (!result.warnings().isEmpty()) {
            summary.append("\n\n待确认或不兼容 ").append(result.warnings().size()).append(" 项");
            for (String notice : result.warnings()) summary.append("\n").append(notice);
        }
        var dialog = new MaterialAlertDialogBuilder(activity).setTitle("导入预览").setMessage(summary)
                .setNegativeButton("关闭", null);
        if (!result.entries().isEmpty()) dialog.setPositiveButton("导入兼容项", (d, w) -> {
            activity.io.execute(() -> store.addImports(result.entries()));
        });
        dialog.show();
    }

    void pin(Catalog.App app) {
        input("核对发布者证书", "来自发布者的 SHA-256 指纹，多个用逗号分隔",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, value -> {
                    activity.transfer("保存渠道指纹", "正在检查 SHA-256 格式", token -> {
                        store.pinImport(app.packageName(), value);
                        return app.name();
                    }, name -> activity.toast(name + " · 渠道指纹已保存"), null, () -> pin(app), true);
                });
    }

    private void manageImports() {
        var packages = new ArrayList<>(activity.snapshot.imported().keySet());
        packages.sort(String::compareTo);
        new MaterialAlertDialogBuilder(activity).setTitle("已导入的应用")
                .setItems(packages.toArray(new String[0]), (d, w) -> {
                    String id = packages.get(w);
                    var app = activity.snapshot.apps().get(id);
                    var detail = new MaterialAlertDialogBuilder(activity).setTitle(app.name())
                            .setMessage(app.sourceUrl()).setNegativeButton("关闭", null)
                            .setNeutralButton("移除导入项", (dialog, which) -> new MaterialAlertDialogBuilder(activity)
                                    .setTitle("移除 " + app.name()).setMessage("删除本地导入配置。")
                                    .setNegativeButton("取消", null).setPositiveButton("移除",
                                            (confirm, button) -> activity.io.execute(() -> store.dao.deleteImport(id))).show());
                    if (!app.trusted()) detail.setPositiveButton("填写证书指纹", (dialog, which) -> pin(app));
                    detail.show();
                }).setPositiveButton("关闭", null).show();
    }

    private void modes() {
        var mode = PrivilegedInstall.mode(store);
        new MaterialAlertDialogBuilder(activity).setTitle("安装模式")
                .setSingleChoiceItems(new String[]{"系统 PackageInstaller", "Shizuku（Shell 或 Root 服务）", "设备 Root（su）"},
                        mode.ordinal(), (d, w) -> {
                            d.dismiss();
                            switch (PrivilegedInstall.Mode.values()[w]) {
                                case SYSTEM -> choose(PrivilegedInstall.Mode.SYSTEM);
                                case SHIZUKU -> requestShizuku();
                                case ROOT -> new MaterialAlertDialogBuilder(activity).setTitle("启用设备 Root 安装")
                                        .setMessage("需要设备已有 su。提交安装时由设备上的 Root 管理器授予权限。")
                                        .setNegativeButton("取消", null).setPositiveButton("启用 Root",
                                                (confirm, button) -> choose(PrivilegedInstall.Mode.ROOT)).show();
                            }
                        }).setNegativeButton("关闭", null).show();
    }

    void requestShizuku() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.getVersion() < 13) {
                activity.toast("请先启动支持 UserService 的 Shizuku，再返回授权");
            } else if (PrivilegedInstall.shizukuGranted()) {
                choose(PrivilegedInstall.Mode.SHIZUKU);
                activity.toast(Shizuku.getUid() == 0 ? "已启用 Shizuku Root 服务" : "已启用 Shizuku Shell 服务");
            } else {
                Shizuku.requestPermission(SHIZUKU_REQUEST);
            }
        } catch (RuntimeException error) {
            activity.toast("Shizuku 服务无法连接，可继续使用系统安装");
        }
    }

    void choose(PrivilegedInstall.Mode mode) {
        var editor = store.preferences.edit().putString(StoreRepository.INSTALL_MODE, mode.name());
        if (mode == PrivilegedInstall.Mode.SYSTEM) editor.putBoolean(StoreRepository.AUTO_ENABLED, false);
        editor.apply();
        activity.render();
        if (localPending != null && !awaitingSystemGrant && mode == PrivilegedInstall.Mode.SYSTEM) preview();
    }

    void loadHistory() {
        activity.io.execute(() -> {
            var records = store.dao.history();
            activity.runOnUiThread(() -> {
                latestHistory = records;
                activity.render();
            });
        });
    }

    void historyRows(List<MainActivity.Row> rows) {
        if (latestHistory == null || latestHistory.isEmpty()) {
            rows.add(MainActivity.Row.caption(latestHistory == null ? "正在读取安装记录" : "还没有安装记录"));
            return;
        }
        for (var item : latestHistory) {
            String subtitle = MainActivity.when(item.startedAt) + " · " + item.mode + "\n" + item.result;
            int icon = item.pending ? R.drawable.ic_history : item.result.startsWith("安装成功")
                    ? R.drawable.ic_check : R.drawable.ic_info;
            rows.add(MainActivity.Row.action(item.packageName, subtitle, icon, () ->
                    new MaterialAlertDialogBuilder(activity).setTitle(item.packageName).setMessage(subtitle)
                            .setPositiveButton("关闭", null).show()));
        }
    }

    private void input(String title, String hint, int type, Consumer<String> action) {
        input(title, hint, type, "", action);
    }

    private void input(String title, String hint, int type, String initial, Consumer<String> action) {
        int padding = (int) (24 * activity.getResources().getDisplayMetrics().density);
        var container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padding, padding / 2, padding, 0);
        var field = new TextInputLayout(activity);
        field.setHint(hint);
        var text = new TextInputEditText(field.getContext());
        text.setInputType(type);
        if ((type & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_URI) {
            text.setSingleLine();
            text.setImeHintLocales(android.os.LocaleList.forLanguageTags("en-US"));
        }
        text.setText(initial);
        field.addView(text);
        container.addView(field);
        var dialog = new MaterialAlertDialogBuilder(activity).setTitle(title).setView(container)
                .setNegativeButton("取消", null).setPositiveButton("继续", null).show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = text.getText() == null ? "" : text.getText().toString().trim();
            if (value.isEmpty()) { field.setError("请输入内容"); return; }
            dialog.dismiss();
            action.accept(value);
        });
    }

    void close() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermission);
        clearPending();
    }
}
