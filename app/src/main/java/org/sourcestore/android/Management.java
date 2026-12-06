package org.sourcestore.android;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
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
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

final class Management {
    static final String COLOR_MODE = "color-mode";
    static final String COLOR_SEED = "color-seed";
    static final String LANGUAGE = "app-language";
    static final String APPEARANCE = "appearance";
    static final String MOTION = "interface-motion";
    static final String REMOTE_ICONS = "remote-app-icons";

    private static final int SHIZUKU_REQUEST = 3101;
    private final MainActivity activity;
    private final StoreRepository store;
    private final ActivityResultLauncher<String[]> filePicker;
    private final ActivityResultLauncher<Uri> obbPicker;
    private final ActivityResultLauncher<String[]> importPicker;
    private final ActivityResultLauncher<String> notificationPermission;
    private final ActivityResultLauncher<String> storagePermission;
    private Apks.Prepared localPending;
    private Uri obbTree;
    private boolean awaitingSystemGrant;
    private boolean awaitingStorageGrant;
    private boolean localSubmitting;
    private volatile boolean rootAvailable;
    private final ActivityResultLauncher<Uri> scanDirectory;
    private final java.util.LinkedHashSet<ScanEntry> selection = new java.util.LinkedHashSet<>();
    private List<ScanEntry> scanned = List.of();
    private boolean scanRequested;
    private boolean scanTruncated;
    private String scanError = "";
    private Network.Transfer scanTransfer;

    private record ScanEntry(String name, String detail, MainActivity.Task<Apks.Prepared> prepare,
                             MainActivity.Task<Void> delete) {}
    private List<StoreDb.InstallLog> latestHistory;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermission = this::onShizukuPermission;

    private void onShizukuPermission(int request, int result) {
        if (request != SHIZUKU_REQUEST) return;
        if (result == PackageManager.PERMISSION_GRANTED && PrivilegedInstall.shizukuGranted()) {
            choose(PrivilegedInstall.Mode.SHIZUKU);
            activity.toast(UiText.get(R.string.copy_shizuku_install_enabled_277, "已启用 Shizuku 安装"));
        } else activity.toast(UiText.get(R.string.copy_shizuku_not_authorized_install_mode_can_b_83, "Shizuku 未授权，安装模式可在设置中切换"));
    }

    Management(MainActivity activity) {
        this.activity = activity;
        store = activity.store;
        filePicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) open(uri); });
        obbPicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), this::acceptObb);
        importPicker = activity.registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) imported(uri); });
        notificationPermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                granted -> activity.toast(granted ? UiText.get(R.string.copy_system_install_confirmation_notifications_285, "已开启系统安装确认通知") : UiText.get(R.string.copy_return_to_sourcestore_to_continue_system_587, "返回 SourceStore 前台可继续系统安装确认")));
        scanDirectory = activity.registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(),
                uri -> { if (uri != null) scanAuthorizedDirectory(uri); });
        storagePermission = activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) scanExternalStorage();
                    else activity.toast(UiText.get(R.string.copy_storage_read_permission_not_granted_unabl_403, "未获得存储读取权限，无法扫描本机存储"));
                });
        Shizuku.addRequestPermissionResultListener(shizukuPermission);
        refreshRootState();
    }

    boolean hasRoot() { return rootAvailable; }

    void refreshRootState() {
        activity.io.execute(() -> {
            boolean ok = RootFiles.hasRoot();
            if (ok != rootAvailable) {
                rootAvailable = ok;
                activity.runOnUiThread(activity::render);
            }
        });
    }

    void rows(List<MainActivity.Row> rows) {
        int updates = activity.availableUpdates().size();
        rows.add(MainActivity.Row.hero(UiText.get(R.string.copy_app_updates_315, "应用更新"), updates == 0 ? UiText.get(R.string.copy_check_for_latest_versions_in_subscribed_c_444, "检查订阅目录与已安装应用的最新版本") : updates + UiText.get(R.string.copy_apps_have_updates_available_27, " 款应用有可用更新"),
                R.drawable.ic_refresh, activity::openUpdates));
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_apps_299, "应用")));
        int activeDownloads = activity.activeDownloadCount();
        String dlSummary = activeDownloads > 0
                ? activeDownloads + UiText.get(R.string.copy_tasks_in_progress_or_pending_install_view_16, " 个任务进行中或待安装 · 查看已完成记录")
                : UiText.get(R.string.copy_view_downloads_pending_installs_and_compl_434, "查看正在下载、待安装任务与已完成记录");
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_download_install_134, "下载与安装"), dlSummary, R.drawable.ic_download, activity::openDownloads));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_installed_apps_281, "已安装应用"), UiText.get(R.string.copy_filter_user_system_apps_with_uninstall_su_514, "筛选用户/系统应用并支持卸载"), R.drawable.ic_apps, activity::openInstalled));
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_local_package_407, "本地安装包")));
        if (localPending != null) rows.add(MainActivity.Row.action(UiText.get(R.string.copy_continue_local_installation_537, "继续本地安装"), UiText.get(R.string.copy_continue_installing_the_previously_verifi_536, "继续安装上次已验签的安装包"), R.drawable.ic_play, this::preview));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_select_package_589, "选择安装包"), UiText.get(R.string.copy_supports_apk_apks_xapk_apkm_360, "支持 APK、APKS、XAPK、APKM"), R.drawable.ic_download, this::chooseFile));
        boolean canPermScan = LocalFiles.hasAllFilesAccess(activity);
        String scanSummary = canPermScan
                ? UiText.get(R.string.copy_scan_packages_in_local_storage_342, "扫描本机存储中的安装包")
                : rootAvailable
                ? UiText.get(R.string.copy_scan_device_storage_using_root_or_by_gran_155, "使用 Root 或授予文件访问权限扫描本机存储")
                : UiText.get(R.string.copy_grant_file_access_to_scan_packages_in_loc_352, "授予文件访问权限以扫描本机存储中的安装包");
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_scan_packages_339, "扫描安装包"), scanSummary, R.drawable.ic_folder, this::startStorageScan));
    }

    void updateRows(List<MainActivity.Row> rows) {
        rows.add(MainActivity.Row.hero(UiText.get(R.string.copy_check_for_updates_442, "检查更新"), activity.getString(R.string.update_sync_description),
                R.drawable.ic_refresh, this::requestUpdate));
        var apps = activity.availableUpdates();
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_updatable_apps_204, "可更新应用")));
        if (apps.isEmpty()) rows.add(MainActivity.Row.caption(UiText.get(R.string.copy_no_updates_available_329, "当前暂无可用更新")));
        for (var app : apps) rows.add(MainActivity.Row.app(app));
    }

    void settingsRows(List<MainActivity.Row> rows) {
        var mode = PrivilegedInstall.mode(store);
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_appearance_224, "外观")));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_theme_appearance_149, "主题外观"), appearanceLabel(), R.drawable.ic_theme, this::chooseAppearance));
        String palette = switch (store.preferences.getString(COLOR_MODE, "monet")) {
            case "custom" -> UiText.get(R.string.copy_custom_theme_color_632, "自定义主题色");
            case "default" -> UiText.get(R.string.copy_sourcestore_default_612, "SourceStore 默认");
            default -> UiText.get(R.string.copy_follow_wallpaper_monet_634, "跟随壁纸（莫奈取色）");
        };
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_theme_color_613, "主题色"), palette, R.drawable.ic_theme, this::choosePalette));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_app_language_638, "应用语言"), languageLabel(), R.drawable.ic_language, this::chooseLanguage));
        rows.add(preference(UiText.get(R.string.copy_ui_animations_489, "界面动效"), UiText.get(R.string.copy_enable_page_transitions_detail_expansions_217, "启用页面切换、详情展开与预测性返回动画"), R.drawable.ic_play, MOTION, true));
        rows.add(preference(UiText.get(R.string.copy_load_icons_and_screenshots_online_546, "联网加载图标与截图"), UiText.get(R.string.copy_fetch_and_cache_icons_and_app_screenshots_153, "从目录来源获取并缓存图标与应用截图"), R.drawable.ic_apps, REMOTE_ICONS, true));
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_install_update_228, "安装与更新")));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_install_mode_246, "安装模式"), mode.label(), R.drawable.ic_download, this::modes));
        rows.add(preference(UiText.get(R.string.copy_auto_install_after_download_136, "下载完成后自动安装"), UiText.get(R.string.copy_automatically_queue_and_start_installatio_608, "验签完成后自动排队触发安装，关闭后需手动点击安装"),
                R.drawable.ic_play, StoreRepository.AUTO_INSTALL_DOWNLOADS, true));
        rows.add(preference(UiText.get(R.string.copy_clean_up_temporary_package_after_installa_243, "安装成功后清理暂存包"), UiText.get(R.string.copy_clears_in_app_temporary_cache_only_origin_152, "仅清理应用内暂存，保留原文件"),
                R.drawable.ic_folder, StoreRepository.DELETE_FILES, false));
        rows.add(MainActivity.Row.toggle(UiText.get(R.string.copy_background_auto_update_212, "后台自动更新"), UiText.get(R.string.copy_only_applies_to_apps_individually_enabled_150, "仅对详情页中已单独开启的应用生效"),
                R.drawable.ic_refresh, store.preferences.getBoolean(StoreRepository.AUTO_ENABLED, false), enabled -> {
                    if (enabled && PrivilegedInstall.mode(store) == PrivilegedInstall.Mode.SYSTEM) {
                        activity.toast(UiText.get(R.string.copy_switch_to_shizuku_or_root_install_mode_to_597, "需切换为 Shizuku 或 Root 安装模式后方可启用"));
                        activity.render();
                        return;
                    }
                    store.preferences.edit().putBoolean(StoreRepository.AUTO_ENABLED, enabled).apply();
                }));
        rows.add(preference(UiText.get(R.string.copy_background_install_on_wi_fi_only_211, "后台安装仅限 Wi-Fi"), UiText.get(R.string.copy_avoid_automatically_downloading_large_pac_590, "避免在移动网络下自动下载大体积安装包"), R.drawable.ic_wifi, StoreRepository.WIFI_ONLY, true));
        rows.add(MainActivity.Row.action(activity.getString(R.string.official_game_apk_limit),
                activity.getString(R.string.official_game_apk_limit_value, Apks.gameLimitGiB(activity)),
                R.drawable.ic_download, this::chooseGameLimit));
        rows.add(preference(UiText.get(R.string.copy_auto_check_for_updates_on_launch_213, "启动时自动检查更新"), UiText.get(R.string.copy_silently_check_for_sourcestore_updates_on_471, "每次打开应用时静默检查 SourceStore 新版本"),
                R.drawable.ic_refresh, StoreRepository.AUTO_CHECK_SELF_UPDATE, false));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_install_unknown_apps_permission_244, "安装未知应用权限"), UiText.get(R.string.copy_manage_install_source_permissions_in_syst_221, "在系统设置中管理安装来源授权"), R.drawable.ic_check, activity::unknownSources));
        if (Build.VERSION.SDK_INT >= 33) {
            boolean granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            rows.add(MainActivity.Row.action(UiText.get(R.string.copy_install_confirmation_notifications_247, "安装确认通知"), granted ? UiText.get(R.string.copy_allowed_271, "已允许") : UiText.get(R.string.copy_not_allowed_398, "未允许"),
                    R.drawable.ic_notification, () -> {
                        if (granted) openNotificationSettings();
                        else notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
                    }));
        }
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_catalog_about_491, "目录与关于")));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_subscriptions_imports_551, "订阅与导入"), UiText.get(R.string.copy_manage_built_in_github_live_catalog_custo_518, "管理内置 GitHub 实时目录、自定义订阅与导入"), R.drawable.ic_source, activity::openSources));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_about_sourcestore_166, "关于 SourceStore"), UiText.get(R.string.copy_version_484, "版本 ") + version(), R.drawable.ic_info, activity::openAbout));
    }

    private MainActivity.Row preference(String title, String summary, int icon, String key, boolean fallback) {
        return MainActivity.Row.toggle(title, summary, icon, store.preferences.getBoolean(key, fallback),
                enabled -> store.preferences.edit().putBoolean(key, enabled).apply());
    }

    private void chooseGameLimit() {
        String[] values = new String[Network.MAX_GAME_APK_GIB];
        for (int i = 0; i < values.length; i++) values[i] = activity.getString(R.string.official_game_apk_limit_value, i + 1);
        new MaterialAlertDialogBuilder(activity).setTitle(R.string.official_game_apk_limit)
                .setSingleChoiceItems(values, Apks.gameLimitGiB(activity) - 1, (dialog, choice) -> {
                    store.preferences.edit().putInt(StoreRepository.GAME_APK_LIMIT, choice + 1).apply();
                    dialog.dismiss();
                    activity.render();
                }).setNegativeButton(R.string.copy_cancel_199, null).show();
    }

    private String appearanceLabel() {
        return switch (AppCompatDelegate.getDefaultNightMode()) {
            case AppCompatDelegate.MODE_NIGHT_NO -> UiText.get(R.string.copy_light_474, "浅色");
            case AppCompatDelegate.MODE_NIGHT_YES -> UiText.get(R.string.copy_dark_476, "深色");
            default -> UiText.get(R.string.copy_follow_system_583, "跟随系统");
        };
    }

    private void chooseAppearance() {
        int[] values = {AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES};
        int current = AppCompatDelegate.getDefaultNightMode();
        int checked = current == values[1] ? 1 : current == values[2] ? 2 : 0;
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_theme_appearance_149, "主题外观"))
                .setSingleChoiceItems(new String[]{UiText.get(R.string.copy_follow_system_583, "跟随系统"), UiText.get(R.string.copy_light_474, "浅色"), UiText.get(R.string.copy_dark_476, "深色")}, checked, (dialog, index) -> {
                    dialog.dismiss();
                    store.preferences.edit().putInt(APPEARANCE, values[index]).apply();
                    AppCompatDelegate.setDefaultNightMode(values[index]);
                    activity.render();
                }).setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
    }

    private void choosePalette() {
        String[] modes = {"monet", "default", "custom"};
        boolean supported = com.google.android.material.color.DynamicColors.isDynamicColorAvailable();
        String active = store.preferences.getString(COLOR_MODE, "monet");
        int checked = List.of(modes).indexOf(active);
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_theme_color_613, "主题色"))
                .setSingleChoiceItems(new String[]{UiText.get(R.string.copy_follow_wallpaper_monet_634, "跟随壁纸（莫奈取色）"), UiText.get(R.string.copy_sourcestore_default_612, "SourceStore 默认"), UiText.get(R.string.copy_custom_theme_color_632, "自定义主题色")},
                        checked, (dialog, index) -> {
                            dialog.dismiss();
                            if (index == 1) {
                                setPalette(modes[index], null);
                            } else if (!supported) {
                                activity.toast(UiText.get(R.string.copy_current_device_uses_the_sourcestore_defau_626, "当前设备使用 SourceStore 默认调色板"));
                            } else if (index == 0) {
                                setPalette(modes[index], null);
                            } else {
                                customPalette();
                            }
                        }).setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
    }

    private String languageLabel() {
        return switch (store.preferences.getString(LANGUAGE, "")) {
            case "zh-CN" -> UiText.get(R.string.copy_simplified_chinese_639, "简体中文");
            case "en" -> UiText.get(R.string.copy_english_640, "英语");
            default -> UiText.get(R.string.copy_system_language_641, "跟随系统语言");
        };
    }

    private void chooseLanguage() {
        String[] tags = {"", "zh-CN", "en"};
        int selected = List.of(tags).indexOf(store.preferences.getString(LANGUAGE, ""));
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_app_language_638, "应用语言"))
                .setSingleChoiceItems(new String[]{UiText.get(R.string.copy_system_language_641, "跟随系统语言"), UiText.get(R.string.copy_simplified_chinese_639, "简体中文"), UiText.get(R.string.copy_english_640, "英语")}, selected, (dialog, item) -> {
                    dialog.dismiss();
                    store.preferences.edit().putString(LANGUAGE, tags[item]).apply();
                    activity.recreate();
                }).setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
    }

    private void customPalette() {
        String seed = String.format(Locale.ROOT, "#%06X", 0xffffff & store.preferences.getInt(COLOR_SEED, 0xff526783));
        input(UiText.get(R.string.copy_custom_theme_color_632, "自定义主题色"), UiText.get(R.string.copy_enter_a_6_digit_hex_color_e_g_526783_635, "输入六位十六进制颜色，例如 #526783"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, seed, value -> {
                    if (!value.matches("#?[0-9a-fA-F]{6}")) {
                        activity.toast(UiText.get(R.string.copy_please_enter_a_valid_6_digit_color_code_633, "请输入有效的六位颜色代码"));
                        return;
                    }
                    setPalette("custom", android.graphics.Color.parseColor(value.startsWith("#") ? value : "#" + value));
                });
    }

    private void setPalette(String mode, Integer seed) {
        var editor = store.preferences.edit().putString(COLOR_MODE, mode);
        if (seed != null) editor.putInt(COLOR_SEED, seed);
        editor.apply();
        activity.recreate();
    }

    private void openNotificationSettings() {
        activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
    }

    void sourceRows(List<MainActivity.Row> rows) {
        var snap = activity.snapshot;
        String syncNote = snap.builtInFromRemote()
                ? snap.builtInCount() + UiText.get(R.string.copy_apps_github_live_sync_local_fallback_avai_25, " 款应用 · GitHub 实时同步（本地兜底可用）")
                : snap.builtInCount() + UiText.get(R.string.copy_apps_built_in_local_fallback_syncs_from_g_26, " 款应用 · 本地内置兜底（联网可从 GitHub 同步）");
        rows.add(MainActivity.Row.toggle(UiText.get(R.string.copy_built_in_subscription_china_obtainium_app_170, "内置订阅（China-Obtainium-Apps）"), syncNote,
                R.drawable.ic_apps, store.preferences.getBoolean(StoreRepository.BUILT_IN_ENABLED, true), enabled -> {
                    store.preferences.edit().putBoolean(StoreRepository.BUILT_IN_ENABLED, enabled).apply();
                    activity.loadCatalog();
                }));
        String lastSync = snap.builtInSyncedAt() > 0
                ? UiText.get(R.string.copy_last_synced_132, "上次同步 ") + MainActivity.when(snap.builtInSyncedAt())
                + (snap.builtInSyncError().isEmpty() ? "" : UiText.get(R.string.copy_last_failure_103, "\n最近失败：") + snap.builtInSyncError())
                : snap.builtInSyncError().isEmpty()
                ? UiText.get(R.string.copy_fetches_latest_github_manifest_live_falls_255, "实时拉取 GitHub 最新清单，无法连接时自动使用本地兜底")
                : UiText.get(R.string.copy_connection_failed_using_local_fallback_588, "连接失败（已使用本地兜底）：") + snap.builtInSyncError();
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_sync_built_in_catalog_now_509, "立即同步内置目录"), lastSync, R.drawable.ic_refresh, this::syncBuiltInNow));
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_custom_sources_547, "自定义来源")));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_add_https_subscription_477, "添加 HTTPS 订阅"), UiText.get(R.string.copy_supports_catalog_v1_json_urls_361, "支持 Catalog v1 JSON 地址"), R.drawable.ic_add, this::addFeed));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_import_obtainium_config_258, "导入 Obtainium 配置"), UiText.get(R.string.copy_supports_apps_json_v2_and_legacy_formats_362, "支持 apps.json、v2 与旧版格式"), R.drawable.ic_folder,
                () -> importPicker.launch(new String[]{"*/*"})));
        if (!snap.imported().isEmpty()) {
            rows.add(MainActivity.Row.action(UiText.get(R.string.copy_imported_apps_284, "已导入的应用"), snap.imported().size() + UiText.get(R.string.copy_items_28, " 项"), R.drawable.ic_apps, this::manageImports));
        }
        for (var feed : snap.feeds()) {
            String name = feed.sourceId.isEmpty() ? Network.https(feed.url).host() : feed.sourceId;
            String subtitle = !feed.enabled ? UiText.get(R.string.copy_disable_158, "停用") : !feed.error.isEmpty() ? UiText.get(R.string.copy_check_failed_441, "检查失败") : feed.goodAt > 0 ? UiText.get(R.string.copy_synced_274, "已同步") : UiText.get(R.string.copy_pending_refresh_333, "待刷新");
            rows.add(MainActivity.Row.action(name, subtitle, R.drawable.ic_source, () -> showFeed(feed)));
        }
        if (!snap.conflicts().isEmpty()) {
            rows.add(MainActivity.Row.action(UiText.get(R.string.copy_view_source_conflict_433, "查看来源冲突"), snap.conflicts().size() + UiText.get(R.string.copy_items_28, " 项"),
                    R.drawable.ic_news, () -> activity.showList(UiText.get(R.string.copy_source_conflict_420, "来源冲突"), snap.conflicts(), "")));
        }
    }

    void syncBuiltInNow() {
        if (!activity.requireOnline(this::syncBuiltInNow)) return;
        activity.transfer(UiText.get(R.string.copy_sync_built_in_catalog_210, "同步内置目录"), UiText.get(R.string.copy_fetching_latest_china_obtainium_apps_cata_447, "正在从 GitHub 拉取最新 China-Obtainium-Apps 目录…"),
                store::syncBuiltIn, count -> {
                    activity.loadCatalog();
                    activity.toast(UiText.get(R.string.copy_synced_from_github_269, "已从 GitHub 同步 ") + count + UiText.get(R.string.copy_apps_24, " 款应用"));
                }, null, this::syncBuiltInNow, true);
    }

    private void requestUpdate() {
        if (!activity.requireOnline(this::requestUpdate)) return;
        Updates.request(activity);
        activity.toast(UiText.get(R.string.copy_github_catalog_sync_and_update_check_sche_279, "已安排 GitHub 目录同步与更新检查"));
    }

    void aboutRows(List<MainActivity.Row> rows) {
        rows.add(MainActivity.Row.hero(activity.getString(R.string.app_name), UiText.get(R.string.copy_version_484, "版本 ") + version(),
                R.drawable.ic_store, null));
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_update_393, "更新")));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_check_for_updates_442, "检查更新"), "GitHub Releases", R.drawable.ic_refresh, this::checkSelfUpdate));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_release_history_197, "发布记录"), "BillBlueInnit/SourceStore", R.drawable.ic_source,
                () -> openGitHub(StoreRelease.RELEASES)));
        rows.add(MainActivity.Row.heading(UiText.get(R.string.copy_project_604, "项目")));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_built_in_subscription_169, "内置订阅"), activity.snapshot.builtInEnabled()
                        ? activity.snapshot.builtInCount() + UiText.get(R.string.copy_apps_24, " 款应用") : UiText.get(R.string.copy_disabled_270, "已停用"),
                R.drawable.ic_apps, activity::openSources));
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_sources_licenses_418, "来源与许可"), "", R.drawable.ic_news, this::showLicenses));
    }

    private String version() {
        var info = Apks.installed(store.context, store.context.getPackageName(), 0);
        return info == null ? UiText.get(R.string.copy_unknown_402, "未知") : info.versionName + "（" + Apks.code(info) + "）";
    }

    private void showLicenses() {
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_sources_licenses_418, "来源与许可"))
                .setMessage(UiText.get(R.string.copy_the_built_in_catalog_is_based_on_china_ob_168, "内置目录基于 China-Obtainium-Apps（MIT），支持联网从 GitHub 实时更新并保留本地全量兜底，优先使用应用宝分发渠道，辅以 vivo 应用商店与官方直链。SourceStore 在设备端完整核对 APK 包名、版本与签名证书。")
                        + UiText.get(R.string.copy_third_party_components_material_component_91, "\n\n第三方组件（Material Components、AndroidX、Glide、OkHttp、AOSP apksig、Shizuku）遵循各自的开源许可协议。"))
                .setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).setPositiveButton(UiText.get(R.string.copy_view_catalog_repository_435, "查看目录仓库"), (d, w) -> {
                    var intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/BillBlueInnit/China-Obtainium-Apps"));
                    try { activity.startActivity(intent); } catch (android.content.ActivityNotFoundException error) {
                        activity.toast(UiText.get(R.string.copy_no_web_browser_installed_on_device_558, "设备未安装网页浏览器"));
                    }
                }).show();
    }

    private void openGitHub(String url) {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (android.content.ActivityNotFoundException error) { activity.toast(UiText.get(R.string.copy_no_web_browser_installed_on_device_558, "设备未安装网页浏览器")); }
    }

    private void checkSelfUpdate() {
        if (!activity.requireOnline(this::checkSelfUpdate)) return;
        activity.transfer(UiText.get(R.string.copy_check_for_sourcestore_updates_440, "检查 SourceStore 更新"), UiText.get(R.string.copy_querying_github_releases_454, "正在查询 GitHub Releases…"), token -> {
            var installed = Apks.installed(store.context, store.context.getPackageName(), 0);
            if (installed == null || installed.versionName == null) throw new IOException(UiText.get(R.string.copy_unable_to_read_current_version_387, "无法读取当前版本"));
            return StoreRelease.check(installed.versionName, token);
        }, release -> {
            if (!release.newer()) {
                activity.toast(UiText.get(R.string.copy_already_on_latest_version_328, "当前已是最新版本 ") + version());
                return;
            }
            showSelfUpdateDialog(release, false);
        }, null, this::checkSelfUpdate, true);
    }

    /** Silently checks for app self-updates on cold start when user enabled the preference. */
    void checkSelfUpdateOnLaunch() {
        if (!store.preferences.getBoolean(StoreRepository.AUTO_CHECK_SELF_UPDATE, false)) return;
        if (!Network.online(activity)) return;
        activity.io.execute(() -> {
            try {
                var installed = Apks.installed(store.context, store.context.getPackageName(), 0);
                if (installed == null || installed.versionName == null) return;
                var release = StoreRelease.check(installed.versionName, new Network.Transfer(null));
                if (!release.newer()) return;
                String ignored = store.preferences.getString(StoreRepository.IGNORED_SELF_UPDATE_TAG, "");
                if (release.version().equals(ignored)) return;
                activity.runOnUiThread(() -> {
                    if (!activity.isDestroyed()) showSelfUpdateDialog(release, true);
                });
            } catch (IOException | RuntimeException ignored) {
                // Silent on startup failure.
            }
        });
    }

    private void showSelfUpdateDialog(StoreRelease.Release release, boolean allowSkipVersion) {
        var mode = PrivilegedInstall.mode(store);
        boolean privileged = mode == PrivilegedInstall.Mode.ROOT
                || (mode == PrivilegedInstall.Mode.SHIZUKU && PrivilegedInstall.shizukuGranted());
        var body = new StringBuilder();
        body.append(UiText.get(R.string.copy_current_version_331, "当前版本  ")).append(version()).append(UiText.get(R.string.copy_latest_version_102, "\n最新版本  ")).append(release.version());
        if (release.apkSize() > 0) body.append(UiText.get(R.string.copy_package_size_98, "\n安装包大小  ")).append(formatSize(release.apkSize()));
        if (!release.notes().isEmpty()) {
            String notes = release.notes();
            if (notes.length() > 500) notes = notes.substring(0, 500) + "…";
            body.append(UiText.get(R.string.copy_what_s_new_90, "\n\n更新内容：\n")).append(notes);
        }
        String positiveText = release.apkUrl().isEmpty()
                ? UiText.get(R.string.copy_go_to_release_page_184, "前往发布页")
                : (privileged ? UiText.get(R.string.copy_confirm_auto_update_501, "确认并自动更新") : UiText.get(R.string.copy_download_update_now_508, "立即下载更新"));
        var dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(UiText.get(R.string.copy_new_version_found_198, "发现新版本 ") + release.version())
                .setMessage(body.toString())
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null)
                .setPositiveButton(positiveText, (d, w) -> {
                    if (release.apkUrl().isEmpty()) openGitHub(release.page());
                    else downloadAndInstallSelfUpdate(release);
                });
        if (allowSkipVersion) {
            dialog.setNeutralButton(UiText.get(R.string.copy_don_t_remind_for_this_version_470, "此版本不再提示"), (d, w) -> {
                store.preferences.edit().putString(StoreRepository.IGNORED_SELF_UPDATE_TAG, release.version()).apply();
                activity.toast(UiText.get(R.string.copy_ignored_286, "已忽略 ") + release.version() + UiText.get(R.string.copy_launch_notice_18, " 启动提醒"));
            });
        }
        dialog.show();
    }

    private void downloadAndInstallSelfUpdate(StoreRelease.Release release) {
        downloadAndInstallSelfUpdate(release, null);
    }

    private void downloadAndInstallSelfUpdate(StoreRelease.Release release, InstallEngine.PendingSelfUpdate replace) {
        var current = Apks.installed(store.context, store.context.getPackageName(), 0);
        if (current == null || current.versionName == null) return;
        if (StoreRelease.compare(release.version(), current.versionName) <= 0) {
            activity.toast(activity.getString(R.string.copy_already_on_latest_version_328) + version());
            return;
        }
        if (!activity.requireOnline(() -> downloadAndInstallSelfUpdate(release))) return;
        var effectiveMode = PrivilegedInstall.mode(store);
        if (effectiveMode == PrivilegedInstall.Mode.SYSTEM && !activity.authorizeInstall(null)) return;
        if (effectiveMode == PrivilegedInstall.Mode.SHIZUKU && !PrivilegedInstall.shizukuGranted()) {
            if (!activity.authorizeInstall(null)) return;
        }
        activity.transfer(UiText.get(R.string.copy_update_sourcestore_394, "更新 SourceStore ") + release.version(), UiText.get(R.string.copy_downloading_officially_signed_package_446, "正在下载正式签名安装包…"),
                token -> {
                    InstallEngine.checkSelfUpdate(store, replace);
                    Apks.Prepared prepared = StoreRelease.downloadAndPrepare(store.context, release, token);
                    try {
                        token.beginCommit();
                        InstallEngine.submit(store, prepared, effectiveMode, null);
                        return prepared;
                    } catch (Exception error) {
                        Apks.discard(prepared.stage());
                        throw error;
                    }
                },
                prepared -> {
                    store.preferences.edit().remove(StoreRepository.IGNORED_SELF_UPDATE_TAG).apply();
                    if (effectiveMode == PrivilegedInstall.Mode.SYSTEM) {
                        activity.toast(UiText.get(R.string.copy_download_and_signature_verification_compl_268, "已下载验签完成，正在拉起系统安装器"));
                    } else {
                        activity.toast(UiText.get(R.string.copy_sourcestore_auto_updated_to_86, "SourceStore 已自动更新至 ") + release.version());
                    }
                },
                null,
                () -> downloadAndInstallSelfUpdate(release),
                true,
                error -> {
                    if (error instanceof InstallEngine.PendingSelfUpdate pending) {
                        showPendingSelfUpdate(release, pending);
                        return true;
                    }
                    if (error instanceof StoreRelease.SignatureConflictException) {
                        new MaterialAlertDialogBuilder(activity)
                                .setTitle(UiText.get(R.string.copy_signature_mismatch_cannot_overwrite_direc_515, "签名不一致，无法直接覆盖"))
                                .setMessage(MainActivity.message(error))
                                .setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null)
                                .setPositiveButton(UiText.get(R.string.copy_go_to_release_page_184, "前往发布页"), (d, w) -> openGitHub(release.page()))
                                .show();
                        return true;
                    }
                    return false;
                });
    }

    private void showPendingSelfUpdate(StoreRelease.Release release, InstallEngine.PendingSelfUpdate pending) {
        Intent confirmation = InstallReceiver.confirmation(pending);
        var dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.self_update_pending)
                .setMessage(confirmation == null ? R.string.self_update_pending_restart : R.string.self_update_pending_continue)
                .setNegativeButton(R.string.copy_close_167, null)
                .setNeutralButton(R.string.self_update_restart, (d, w) -> downloadAndInstallSelfUpdate(release, pending));
        if (confirmation != null) {
            dialog.setPositiveButton(R.string.self_update_continue, (d, w) -> {
                try {
                    activity.startActivity(confirmation);
                } catch (RuntimeException error) {
                    showPendingSelfUpdate(release, new InstallEngine.PendingSelfUpdate(pending.sessions, java.util.List.of()));
                }
            });
        }
        dialog.show();
    }

    private void chooseFile() { filePicker.launch(new String[]{"*/*"}); }

    /**
     * Scans device shared storage for installable packages.
     * Uses All Files Access when granted; otherwise offers Root scan as primary when Root is available.
     */
    void startStorageScan() {
        activity.openScanResults();
        if (scanTransfer != null) return;
        if (LocalFiles.hasAllFilesAccess(activity)) scanExternalStorage();
        else activity.render();
    }
    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            awaitingStorageGrant = true;
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException error) {
                try {
                    activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (RuntimeException fallback) {
                    awaitingStorageGrant = false;
                    if (rootAvailable) {
                        activity.toast(UiText.get(R.string.copy_system_does_not_provide_a_file_management_532, "系统未提供文件管理授权页，改用 Root 扫描本机存储"));
                        scanRootSdcard();
                    } else {
                        activity.toast(UiText.get(R.string.copy_system_does_not_support_all_files_access_521, "系统不支持所有文件访问授权"));
                    }
                }
            }
        } else {
            storagePermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
    }

    private record ScanResult(List<ScanEntry> entries, boolean truncated) {}

    private void scanExternalStorage() {
        scanOnPage(token -> {
            var result = LocalFiles.scanExternalStorage(token);
            var entries = new ArrayList<ScanEntry>();
            for (var file : result.files()) {
                entries.add(new ScanEntry(file.name(), file.relativePath() + " · " + formatSize(file.sizeBytes()),
                        transfer -> LocalFiles.prepareFile(store.context, file.file(), transfer), transfer -> {
                            transfer.ensureActive();
                            LocalFiles.deleteScannedFile(file);
                            return null;
                        }));
            }
            return new ScanResult(entries, result.truncated());
        });
    }

    private void scanRootSdcard() {
        scanOnPage(token -> {
            var result = RootFiles.scan("/sdcard", token);
            var entries = new ArrayList<ScanEntry>();
            for (var file : result.files()) {
                entries.add(new ScanEntry(file.name(), file.path(),
                        transfer -> LocalFiles.prepareRoot(store.context, file, transfer), transfer -> {
                            RootFiles.delete(file, transfer);
                            return null;
                        }));
            }
            return new ScanResult(entries, result.truncated());
        });
    }

    private void scanAuthorizedDirectory(Uri tree) {
        scanOnPage(token -> {
            var result = LocalFiles.scan(store.context, tree, token);
            var entries = new ArrayList<ScanEntry>();
            for (var file : result.files()) {
                entries.add(new ScanEntry(file.name(), "",
                        transfer -> LocalFiles.prepare(store.context, file.uri(), file.name(), transfer), transfer -> {
                            transfer.ensureActive();
                            if (!android.provider.DocumentsContract.deleteDocument(store.context.getContentResolver(), file.uri())) {
                                throw new IOException(UiText.get(R.string.copy_the_file_provider_did_not_delete_this_pac_627, "文件提供方未删除该安装包"));
                            }
                            return null;
                        }));
            }
            return new ScanResult(entries, result.truncated());
        });
    }

    private void scanOnPage(MainActivity.Task<ScanResult> work) {
        if (scanTransfer != null) scanTransfer.cancel();
        var transfer = new Network.Transfer(null);
        scanTransfer = transfer;
        selection.clear();
        scanError = "";
        scanRequested = true;
        scanned = List.of();
        activity.openScanResults();
        activity.io.execute(() -> {
            ScanResult result = null;
            String error = "";
            try { result = work.run(transfer); }
            catch (Exception failure) { error = MainActivity.message(failure); }
            ScanResult found = result;
            String failureMessage = error;
            activity.runOnUiThread(() -> {
                if (scanTransfer != transfer || activity.isDestroyed()) return;
                scanTransfer = null;
                scanError = failureMessage;
                if (found != null) {
                    scanned = List.copyOf(found.entries());
                    scanTruncated = found.truncated();
                }
                activity.render();
            });
        });
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0);
        return String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576.0);
    }

    void scanRows(List<MainActivity.Row> rows) {
        if (scanTransfer != null) {
            rows.add(MainActivity.Row.scanProgress(UiText.get(R.string.copy_scanning_packages_631, "正在扫描安装包…")));
            rows.add(MainActivity.Row.action(UiText.get(R.string.copy_cancel_scan_617, "取消扫描"), "", R.drawable.ic_info, () -> {
                scanTransfer.cancel();
                scanTransfer = null;
                scanRequested = false;
                activity.render();
            }));
            return;
        }
        if (!scanError.isEmpty()) rows.add(MainActivity.Row.caption(scanError));
        else if (scanRequested) {
            rows.add(MainActivity.Row.caption(scanned.isEmpty() ? UiText.get(R.string.copy_no_readable_packages_found_629, "未找到可读取的安装包")
                    : scanned.size() + UiText.get(R.string.copy_packages_17, " 个安装包") + (scanTruncated ? UiText.get(R.string.copy_scan_limit_reached_8, " · 已达扫描上限") : "")));
        }
        if (!scanned.isEmpty()) {
            if (selection.isEmpty()) rows.add(MainActivity.Row.action(UiText.get(R.string.copy_select_all_614, "全选"), "", R.drawable.ic_check, () -> {
                selection.addAll(scanned);
                activity.render();
            }));
            else {
                rows.add(MainActivity.Row.action(UiText.get(R.string.copy_clear_selection_618, "取消选择"), "", R.drawable.ic_check, () -> {
                    selection.clear();
                    activity.render();
                }));
                rows.add(MainActivity.Row.action(UiText.get(R.string.copy_install_selected_622, "安装所选"), selection.size() + UiText.get(R.string.copy_packages_17, " 个安装包"), R.drawable.ic_download,
                        () -> confirmScanBatch(false)));
                rows.add(MainActivity.Row.action(UiText.get(R.string.copy_delete_selected_615, "删除所选"), selection.size() + UiText.get(R.string.copy_packages_17, " 个安装包"), R.drawable.ic_folder,
                        () -> confirmScanBatch(true)));
            }
            for (var file : scanned) {
                rows.add(MainActivity.Row.scanItem(file.name(), file.detail(), selection.contains(file), selected -> {
                    if (selected) selection.add(file); else selection.remove(file);
                    activity.render();
                }, () -> activity.transfer(UiText.get(R.string.copy_local_package_407, "本地安装包"), UiText.get(R.string.copy_reading_file_and_verifying_original_signa_462, "正在读取文件并验证原厂签名"), file.prepare(),
                        this::previewPrepared, prepared -> Apks.discard(prepared.stage()), null, true)));
            }
        }
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_select_directory_636, "选择目录"), "", R.drawable.ic_folder, () -> scanDirectory.launch(null)));
        rows.add(MainActivity.Row.action(LocalFiles.hasAllFilesAccess(activity) ? UiText.get(R.string.copy_rescan_local_storage_593, "重新扫描本机存储") : UiText.get(R.string.copy_grant_file_access_351, "授予文件访问权限"),
                "", R.drawable.ic_refresh, () -> {
                    if (LocalFiles.hasAllFilesAccess(activity)) scanExternalStorage(); else requestStoragePermission();
                }));
        if (rootAvailable) rows.add(MainActivity.Row.action(UiText.get(R.string.copy_scan_with_root_156, "使用 Root 扫描"), "", R.drawable.ic_search, this::scanRootSdcard));
    }

    void clearScanSelection() { selection.clear(); }

    private void confirmScanBatch(boolean delete) {
        var selected = List.copyOf(selection);
        if (selected.isEmpty()) return;
        new MaterialAlertDialogBuilder(activity)
                .setTitle(delete ? UiText.get(R.string.copy_delete_selected_packages_616, "删除所选安装包") : UiText.get(R.string.copy_install_selected_packages_623, "安装所选安装包"))
                .setMessage(delete ? UiText.get(R.string.copy_selected_files_will_be_permanently_delete_624, "将永久删除所选文件，不会卸载已安装的应用。")
                        : UiText.get(R.string.copy_packages_will_be_signature_verified_one_b_621, "安装包会逐个验签，并按当前安装模式排队安装。"))
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null)
                .setPositiveButton(delete ? UiText.get(R.string.copy_delete_176, "删除") : UiText.get(R.string.copy_install_227, "安装"), (dialog, button) -> runScanBatch(selected, delete)).show();
    }

    private void runScanBatch(List<ScanEntry> selected, boolean delete) {
        if (!delete && !activity.authorizeInstall(null)) return;
        var downloads = StoreApplication.downloads(store.context);
        var progress = new Network.Transfer(null);
        activity.io.execute(() -> {
            var deleted = new ArrayList<ScanEntry>();
            var failures = new ArrayList<String>();
            for (var entry : selected) {
                if (activity.isDestroyed()) break;
                try {
                    if (delete) {
                        entry.delete().run(progress);
                        deleted.add(entry);
                    } else {
                        var prepared = entry.prepare().run(progress);
                        activity.runOnUiThread(() -> {
                            if (activity.isDestroyed() || !downloads.enqueueLocal(prepared, entry.name())) {
                                InstallEngine.CALLBACKS.execute(() -> Apks.discard(prepared.stage()));
                                if (!activity.isDestroyed()) activity.toast(entry.name() + UiText.get(R.string.copy_existing_task_with_same_package_name_611, " · 已有同包名任务"));
                            }
                        });
                    }
                } catch (Exception error) {
                    failures.add(entry.name() + " · " + MainActivity.message(error));
                }
            }
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed()) return;
                if (delete) {
                    scanned = scanned.stream().filter(entry -> !deleted.contains(entry)).collect(java.util.stream.Collectors.toList());
                    selection.removeAll(deleted);
                    activity.toast(UiText.get(R.string.copy_deleted_625, "已删除 ") + deleted.size() + UiText.get(R.string.copy_packages_17, " 个安装包"));
                } else {
                    selection.clear();
                    activity.openDownloads();
                }
                if (!failures.isEmpty()) activity.showList(UiText.get(R.string.copy_incomplete_files_628, "未完成的文件"), failures, "");
                activity.render();
            });
        });
    }

    void open(Uri uri) {
        activity.transfer(UiText.get(R.string.copy_local_package_407, "本地安装包"), UiText.get(R.string.copy_reading_file_and_verifying_original_signa_462, "正在读取文件并验证原厂签名"), token -> LocalFiles.prepare(store.context, uri,
                        LocalFiles.name(store.context, uri), token), this::previewPrepared,
                prepared -> Apks.discard(prepared.stage()), () -> open(uri), true);
    }

    /** Uninstalls a user app (system/Root) or system app (Root only, with mandatory warning every time). */
    void uninstallApp(String packageName, String appName, boolean isSystemApp, Runnable onCompleted) {
        if (isSystemApp) {
            if (!rootAvailable) {
                new MaterialAlertDialogBuilder(activity)
                        .setTitle(UiText.get(R.string.copy_unable_to_uninstall_system_app_380, "无法卸载系统应用"))
                        .setMessage("「" + appName + UiText.get(R.string.copy_is_a_system_app_no_usable_root_access_det_131, "」是系统应用，当前设备未检测到可用的 Root 权限，无法卸载。"))
                        .setPositiveButton(UiText.get(R.string.copy_got_it_499, "知道了"), null).show();
                return;
            }
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(UiText.get(R.string.copy_warning_about_to_uninstall_a_system_app_549, "警告：即将卸载系统应用"))
                    .setMessage(UiText.get(R.string.copy_you_are_attempting_to_uninstall_a_system_154, "你正在尝试使用 Root 权限卸载系统应用：\n\n")
                            + appName + UiText.get(R.string.copy_package_94, "\n包名：") + packageName
                            + UiText.get(R.string.copy_uninstalling_system_apps_pm_uninstall_use_88, "\n\n卸载系统应用（pm uninstall --user 0）可能导致系统功能缺失、界面崩溃甚至无法正常启动。每次卸载系统应用前请务必确认该应用可安全移除。"))
                    .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null)
                    .setPositiveButton(UiText.get(R.string.copy_confirm_uninstall_root_500, "确认卸载（Root）"), (d, w) -> activity.transfer(UiText.get(R.string.copy_uninstall_system_app_193, "卸载系统应用"),
                            UiText.get(R.string.copy_uninstalling_via_root_465, "正在通过 Root 卸载 ") + appName + "…",
                            token -> RootFiles.uninstallPackage(packageName, true, token),
                            ignored -> {
                                activity.toast(UiText.get(R.string.copy_uninstalled_system_app_via_root_293, "已通过 Root 卸载系统应用：") + appName);
                                if (onCompleted != null) onCompleted.run();
                            }, null, null, false))
                    .show();
            return;
        }
        if (PrivilegedInstall.mode(store) == PrivilegedInstall.Mode.ROOT && rootAvailable) {
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(UiText.get(R.string.copy_uninstall_191, "卸载 ") + appName)
                    .setMessage(UiText.get(R.string.copy_will_uninstall_via_root_266, "将通过 Root 权限卸载 ") + appName + "（" + packageName + "）。")
                    .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null)
                    .setPositiveButton(UiText.get(R.string.copy_uninstall_190, "卸载"), (d, w) -> activity.transfer(UiText.get(R.string.copy_uninstall_app_192, "卸载应用"),
                            UiText.get(R.string.copy_uninstalling_448, "正在卸载 ") + appName + "…",
                            token -> RootFiles.uninstallPackage(packageName, false, token),
                            ignored -> {
                                activity.toast(UiText.get(R.string.copy_uninstalled_273, "已卸载 ") + appName);
                                if (onCompleted != null) onCompleted.run();
                            }, null, null, false))
                    .show();
            return;
        }
        try {
            var intent = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + packageName));
            activity.startActivity(intent);
        } catch (RuntimeException error) {
            activity.toast(UiText.get(R.string.copy_system_does_not_provide_an_uninstall_scre_530, "系统未提供卸载界面"));
        }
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
        String body = part.packageName() + UiText.get(R.string.copy_version_111, "\n版本 ") + part.versionName() + "（" + part.versionCode() + "）"
                + UiText.get(R.string.copy_this_install_session_includes_108, "\n本次安装会话包含 ") + plan.parts().size() + UiText.get(R.string.copy_apks_14, " 个 APK")
                + UiText.get(R.string.copy_signature_sha_256_113, "\n签名 SHA-256\n") + String.join("\n", part.certificates());
        if (!plan.note().isEmpty()) body += "\n\n" + (obbTree == null ? plan.note() : UiText.get(R.string.copy_after_installation_succeeds_it_will_attem_242, "安装成功后会尝试将 OBB 写入已选目录。"));
        var dialog = new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_confirm_local_package_502, "确认本地安装包")).setMessage(body)
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), (d, w) -> clearPending()).setOnCancelListener(d -> clearPending())
                .setPositiveButton(UiText.get(R.string.copy_install_227, "安装"), (d, w) -> submitLocal());
        if (Build.VERSION.SDK_INT <= 29 && !plan.note().isEmpty()) {
            dialog.setNeutralButton(UiText.get(R.string.copy_authorize_obb_folder_353, "授权 OBB 目录"), (d, w) -> obbPicker.launch(null));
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
                activity.toast(UiText.get(R.string.copy_read_write_permission_not_granted_for_tar_404, "未获得目标 OBB 目录的读写授权"));
            }
        } else if (tree != null) activity.toast(UiText.get(R.string.copy_select_the_android_obb_subdirectory_match_581, "请选择安装包实际包名对应的 Android/obb 子目录"));
        preview();
    }

    private void submitLocal() {
        if (activity.busy()) { activity.toast(UiText.get(R.string.copy_a_local_check_or_submission_task_is_alrea_289, "已有本地检查或提交任务正在进行")); return; }
        if (localPending == null || !activity.authorizeInstall(() -> awaitingSystemGrant = true)) {
            activity.render();
            return;
        }
        var prepared = localPending;
        var mode = PrivilegedInstall.mode(store);
        var tree = obbTree;
        activity.transfer(UiText.get(R.string.copy_install_local_file_245, "安装本地文件"), UiText.get(R.string.copy_handing_verified_apk_to_android_installer_451, "正在将已验证的 APK 交给 Android 安装服务"), token -> {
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
            if (mode == PrivilegedInstall.Mode.SYSTEM) activity.toast(UiText.get(R.string.copy_submitted_to_system_installer_288, "已提交给系统安装器"));
        }, null, this::submitLocal, false);
        localSubmitting = true;
    }

    void onResume() {
        if (awaitingStorageGrant) {
            awaitingStorageGrant = false;
            if (LocalFiles.hasAllFilesAccess(activity)) {
                scanExternalStorage();
                return;
            }
        }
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
        input(UiText.get(R.string.copy_add_https_subscription_477, "添加 HTTPS 订阅"), UiText.get(R.string.copy_https_url_for_catalog_json_490, "目录 JSON 的 HTTPS 地址"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                value -> activity.transfer(UiText.get(R.string.copy_add_subscription_478, "添加订阅"), UiText.get(R.string.copy_verifying_subscription_url_468, "正在验证订阅地址"), token -> store.addFeed(value), url -> {
                    activity.loadCatalog();
                    refreshFeed(url);
                }, null, this::addFeed, true));
    }

    private void refreshFeed(String url) {
        if (!activity.requireOnline(() -> refreshFeed(url))) return;
        activity.transfer(UiText.get(R.string.copy_refresh_subscription_183, "刷新订阅"), UiText.get(R.string.copy_reading_and_verifying_catalog_461, "正在读取并验证目录"), token -> { store.refresh(url, token); return url; },
                ignored -> activity.toast(UiText.get(R.string.copy_subscription_check_complete_553, "订阅检查完成")), null, () -> refreshFeed(url), true);
    }

    private void showFeed(StoreDb.Subscription row) {
        var message = new StringBuilder(row.url);
        if (row.checkedAt != 0) message.append(UiText.get(R.string.copy_last_checked_104, "\n最近检查 ")).append(MainActivity.when(row.checkedAt));
        if (row.goodAt != 0) message.append(UiText.get(R.string.copy_last_success_101, "\n最后成功 ")).append(MainActivity.when(row.goodAt));
        if (!row.error.isEmpty()) message.append("\n").append(row.error).append(UiText.get(R.string.copy_kept_last_available_catalog_92, "\n保留最后可用目录"));
        var dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(row.sourceId.isEmpty() ? UiText.get(R.string.copy_subscriptions_550, "订阅") : row.sourceId)
                .setMessage(message)
                .setNegativeButton(UiText.get(R.string.copy_delete_176, "删除"), (d, w) -> confirmDeleteFeed(row.url))
                .setPositiveButton(row.enabled ? UiText.get(R.string.copy_refresh_182, "刷新") : UiText.get(R.string.copy_enable_214, "启用"), (d, w) -> {
                    if (row.enabled) refreshFeed(row.url);
                    else activity.io.execute(() -> store.dao.enable(row.url, true));
                });
        if (row.enabled) dialog.setNeutralButton(UiText.get(R.string.copy_disable_158, "停用"), (d, w) -> activity.io.execute(() -> store.dao.enable(row.url, false)));
        dialog.show();
    }

    private void confirmDeleteFeed(String url) {
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_delete_subscription_180, "删除订阅"))
                .setMessage(UiText.get(R.string.copy_the_subscription_url_and_local_cache_for_265, "将移除订阅地址和该目录的本地缓存。"))
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null)
                .setPositiveButton(UiText.get(R.string.copy_delete_subscription_180, "删除订阅"), (d, w) -> activity.io.execute(() -> store.dao.deleteFeed(url))).show();
    }

    private void imported(Uri uri) {
        activity.transfer(UiText.get(R.string.copy_import_obtainium_257, "导入 Obtainium"), UiText.get(R.string.copy_reading_configuration_and_comparing_sourc_464, "正在读取配置与比较来源"), token -> {
            try (var input = store.context.getContentResolver().openInputStream(uri); var out = new ByteArrayOutputStream()) {
                if (input == null) throw new IOException(UiText.get(R.string.copy_unable_to_read_file_388, "无法读取文件"));
                Network.copy(input, out, Catalog.LIMIT, token, -1);
                return Obtainium.parse(new String(out.toByteArray(), StandardCharsets.UTF_8), store.snapshot().apps());
            }
        }, this::importPreview, null, () -> imported(uri), true);
    }

    private void importPreview(Obtainium.Preview result) {
        var summary = new StringBuilder(UiText.get(R.string.copy_ready_to_import_203, "可导入 ")).append(result.entries().size()).append(UiText.get(R.string.copy_items_28, " 项"));
        for (var entry : result.entries()) summary.append("\n").append(entry.app().name()).append(" · ").append(entry.app().sourceType());
        if (!result.warnings().isEmpty()) {
            summary.append(UiText.get(R.string.copy_pending_or_incompatible_89, "\n\n待确认或不兼容 ")).append(result.warnings().size()).append(UiText.get(R.string.copy_items_28, " 项"));
            for (String notice : result.warnings()) summary.append("\n").append(notice);
        }
        var dialog = new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_import_preview_262, "导入预览")).setMessage(summary)
                .setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null);
        if (!result.entries().isEmpty()) dialog.setPositiveButton(UiText.get(R.string.copy_import_compatible_items_259, "导入兼容项"), (d, w) -> {
            activity.io.execute(() -> store.addImports(result.entries()));
        });
        dialog.show();
    }

    void pin(Catalog.App app) {
        input(UiText.get(R.string.copy_verify_publisher_certificate_437, "核对发布者证书"), UiText.get(R.string.copy_publisher_sha_256_fingerprints_separated_431, "来自发布者的 SHA-256 指纹，多个用逗号分隔"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, value -> {
                    activity.transfer(UiText.get(R.string.copy_save_channel_fingerprint_157, "保存渠道指纹"), UiText.get(R.string.copy_checking_sha_256_format_456, "正在检查 SHA-256 格式"), token -> {
                        store.pinImport(app.packageName(), value);
                        return app.name();
                    }, name -> activity.toast(name + UiText.get(R.string.copy_channel_fingerprint_saved_12, " · 渠道指纹已保存")), null, () -> pin(app), true);
                });
    }

    private void manageImports() {
        var packages = new ArrayList<>(activity.snapshot.imported().keySet());
        packages.sort(String::compareTo);
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_imported_apps_284, "已导入的应用"))
                .setItems(packages.toArray(new String[0]), (d, w) -> {
                    String id = packages.get(w);
                    var app = activity.snapshot.apps().get(id);
                    var detail = new MaterialAlertDialogBuilder(activity).setTitle(app.name())
                            .setMessage(app.sourceUrl()).setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null)
                            .setNeutralButton(UiText.get(R.string.copy_remove_imported_item_507, "移除导入项"), (dialog, which) -> new MaterialAlertDialogBuilder(activity)
                                    .setTitle(UiText.get(R.string.copy_remove_506, "移除 ") + app.name()).setMessage(UiText.get(R.string.copy_delete_local_import_configuration_178, "删除本地导入配置。"))
                                    .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null).setPositiveButton(UiText.get(R.string.copy_remove_505, "移除"),
                                            (confirm, button) -> activity.io.execute(() -> store.dao.deleteImport(id))).show());
                    if (!app.trusted()) detail.setPositiveButton(UiText.get(R.string.copy_enter_certificate_fingerprint_223, "填写证书指纹"), (dialog, which) -> pin(app));
                    detail.show();
                }).setPositiveButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
    }

    private void modes() {
        var mode = PrivilegedInstall.mode(store);
        new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_install_mode_246, "安装模式"))
                .setSingleChoiceItems(new String[]{UiText.get(R.string.copy_system_packageinstaller_520, "系统 PackageInstaller"), UiText.get(R.string.copy_shizuku_shell_or_root_service_85, "Shizuku（Shell 或 Root 服务）"), UiText.get(R.string.copy_device_root_su_557, "设备 Root（su）")},
                        mode.ordinal(), (d, w) -> {
                            d.dismiss();
                            switch (PrivilegedInstall.Mode.values()[w]) {
                                case SYSTEM -> choose(PrivilegedInstall.Mode.SYSTEM);
                                case SHIZUKU -> requestShizuku();
                                case ROOT -> new MaterialAlertDialogBuilder(activity).setTitle(UiText.get(R.string.copy_enable_device_root_installation_216, "启用设备 Root 安装"))
                                        .setMessage(UiText.get(R.string.copy_requires_su_on_the_device_permission_is_g_601, "需要设备已有 su。提交安装时由设备上的 Root 管理器授予权限。"))
                                        .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null).setPositiveButton(UiText.get(R.string.copy_enable_root_215, "启用 Root"),
                                                (confirm, button) -> {
                                                    RootFiles.clearRootCache();
                                                    refreshRootState();
                                                    choose(PrivilegedInstall.Mode.ROOT);
                                                }).show();
                            }
                        }).setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
    }

    void requestShizuku() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.getVersion() < 13) {
                activity.toast(UiText.get(R.string.copy_start_shizuku_with_userservice_support_fi_572, "请先启动支持 UserService 的 Shizuku，再返回授权"));
            } else if (PrivilegedInstall.shizukuGranted()) {
                choose(PrivilegedInstall.Mode.SHIZUKU);
                activity.toast(Shizuku.getUid() == 0 ? UiText.get(R.string.copy_shizuku_root_service_enabled_275, "已启用 Shizuku Root 服务") : UiText.get(R.string.copy_shizuku_shell_service_enabled_276, "已启用 Shizuku Shell 服务"));
            } else {
                Shizuku.requestPermission(SHIZUKU_REQUEST);
            }
        } catch (RuntimeException error) {
            activity.toast(UiText.get(R.string.copy_cannot_connect_to_shizuku_service_you_can_82, "Shizuku 服务无法连接，可继续使用系统安装"));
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
        InstallEngine.CALLBACKS.execute(() -> {
            var records = store.dao.history();
            activity.runOnUiThread(() -> {
                latestHistory = records;
                activity.render();
            });
        });
    }

    void historyRows(List<MainActivity.Row> rows) {
        if (latestHistory == null) {
            rows.add(MainActivity.Row.caption(UiText.get(R.string.copy_reading_completed_records_460, "正在读取已完成记录…")));
            return;
        }
        var completed = new ArrayList<StoreDb.InstallLog>();
        for (var item : latestHistory) {
            if (!item.pending) completed.add(item);
        }
        if (completed.isEmpty()) {
            rows.add(MainActivity.Row.caption(UiText.get(R.string.copy_no_completed_records_392, "暂无已完成记录")));
            return;
        }
        rows.add(MainActivity.Row.action(UiText.get(R.string.copy_clear_completed_records_481, "清空已完成记录"), UiText.get(R.string.copy_total_164, "共 ") + completed.size() + UiText.get(R.string.copy_records_does_not_affect_uninstalled_packa_22, " 条记录（不影响上方未安装的安装包）"),
                R.drawable.ic_history, this::confirmClearHistory));
        for (var item : completed) {
            var catalogApp = activity.snapshot.apps().get(item.packageName);
            String title = catalogApp != null ? catalogApp.name() : item.packageName;
            String subtitle = MainActivity.when(item.startedAt) + " · " + item.mode + " · " + item.result;
            int icon = UiText.startsWith(item.result, R.string.copy_installation_succeeded_241, "安装成功") ? R.drawable.ic_check : R.drawable.ic_info;
            rows.add(MainActivity.Row.history(title, subtitle, catalogApp, icon, () ->
                    new MaterialAlertDialogBuilder(activity).setTitle(title)
                            .setMessage(UiText.get(R.string.copy_package_name_189, "包名：") + item.packageName + "\n" + subtitle)
                            .setNegativeButton(UiText.get(R.string.copy_delete_this_record_179, "删除此记录"), (d, w) -> deleteHistoryItem(item.id))
                            .setPositiveButton(UiText.get(R.string.copy_close_167, "关闭"), null).show()));
        }
    }

    private void deleteHistoryItem(String id) {
        activity.io.execute(() -> {
            store.dao.deleteLog(id);
            activity.runOnUiThread(() -> {
                activity.toast(UiText.get(R.string.copy_install_record_deleted_272, "已删除该安装记录"));
                loadHistory();
            });
        });
    }

    private void confirmClearHistory() {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(UiText.get(R.string.copy_clear_all_install_records_480, "清空全部安装记录"))
                .setMessage(UiText.get(R.string.copy_all_local_install_history_will_be_deleted_264, "将删除所有本地安装历史记录，此操作不会影响已安装的应用。"))
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null)
                .setPositiveButton(UiText.get(R.string.copy_clear_479, "清空"), (d, w) -> activity.io.execute(() -> {
                    store.dao.clearHistory();
                    activity.runOnUiThread(() -> {
                        activity.toast(UiText.get(R.string.copy_install_records_cleared_291, "已清空安装记录"));
                        loadHistory();
                    });
                })).show();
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
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null).setPositiveButton(UiText.get(R.string.copy_continue_535, "继续"), null).show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = text.getText() == null ? "" : text.getText().toString().trim();
            if (value.isEmpty()) { field.setError(UiText.get(R.string.copy_please_enter_content_580, "请输入内容")); return; }
            dialog.dismiss();
            action.accept(value);
        });
    }

    void close() {
        if (scanTransfer != null) scanTransfer.cancel();
        Shizuku.removeRequestPermissionResultListener(shizukuPermission);
        clearPending();
    }
}
