package org.sourcestore.android;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.BackEventCompat;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.room.InvalidationTracker;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends AppCompatActivity {
    private enum Page { BROWSE, SETTINGS, SOURCES, ABOUT, UPDATES, HISTORY, INSTALLED, SCAN, DOWNLOADS }
    private static final int NO_ANIMATION = Integer.MIN_VALUE;
    private static final Map<String, String> CATEGORIES = Map.ofEntries(
            Map.entry("social", "社交通讯"), Map.entry("shopping", "购物与支付"),
            Map.entry("video", "视频"), Map.entry("music", "音乐"),
            Map.entry("travel", "地图与出行"), Map.entry("tools", "浏览器与工具"),
            Map.entry("news", "新闻与阅读"), Map.entry("system", "系统与智能设备"),
            Map.entry("finance", "金融银行"), Map.entry("productivity", "办公效率"),
            Map.entry("lifestyle", "生活服务"), Map.entry("education", "学习教育"),
            Map.entry("health", "健康医疗"), Map.entry("photo", "拍摄与设计"),
            Map.entry("gov", "政务民生"), Map.entry("games", "游戏与社区"));
    private static final List<String> FEATURED = List.of("com.tencent.mm", "tv.danmaku.bili",
            "com.autonavi.minimap", "com.netease.cloudmusic", "cn.wps.moffice_eng");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService operations = Executors.newSingleThreadExecutor();
    StoreRepository store;
    StoreRepository.Snapshot snapshot = new StoreRepository.Snapshot(Map.of(), Map.of(), List.of(), Map.of(), 0, true, List.of());
    private Management management;
    private final Rows rows = new Rows();
    private String category = "";
    private String search = "";
    private String catalogError = "";
    private boolean catalogLoaded;
    private int tab = R.id.nav_home;
    private Page page = Page.BROWSE;
    private final ArrayList<Page> trail = new ArrayList<>();
    private final Map<String, Parcelable> scrollStates = new java.util.HashMap<>();
    private final Map<String, Integer> shelfOffsets = new java.util.HashMap<>();
    private int categoryOrigin = R.id.nav_categories;
    private boolean selectingCategory;
    private DetailMotion details;
    private BackPreview backPreview;
    private String detailPackage = "";
    private String restoreDetail = "";
    private boolean renderDeferred;
    private TextInputEditText input;
    private BottomNavigationView nav;
    private TextView title;
    private View backButton;
    private View settingsButton;
    private ImageView brand;
    private TextView network;
    private RecyclerView list;
    private View searchBox;
    private Network.Transfer active;
    private DownloadTasks downloads;
    private final Runnable downloadListener = this::onDownloadChanged;
    private View downloadButton;
    private View downloadStrip;
    private TextView downloadStatus;
    private MaterialButton downloadAction;
    private LinearProgressIndicator downloadProgress;
    private boolean downloadCollapsed;
    private boolean resumed;
    private List<Row> deviceRows;
    private final OnBackPressedCallback insideStore = new OnBackPressedCallback(false) {
        @Override public void handleOnBackStarted(@NonNull BackEventCompat event) {
            if (!animated()) return;
            if (details.showing()) {
                details.beginPreview(event);
            } else {
                String destination = !trail.isEmpty() ? scrollKey(trail.get(trail.size() - 1), tab, category)
                        : !category.isEmpty() ? scrollKey(Page.BROWSE, categoryOrigin, "") : scrollKey() + "|search";
                backPreview.start(destination, event);
            }
        }

        @Override public void handleOnBackProgressed(@NonNull BackEventCompat event) {
            if (details.showing()) details.previewProgress(event);
            else backPreview.progress(event);
        }

        @Override public void handleOnBackCancelled() {
            if (details.showing()) details.cancelPreview();
            else backPreview.cancel();
        }

        @Override public void handleOnBackPressed() {
            if (details.showing()) {
                backPreview.clear();
                details.dismiss(true);
            } else if (backPreview.isActive()) {
                backPreview.commit(() -> navigateBack(false));
            } else {
                backPreview.clear();
                navigateBack(true);
            }
        }
    };

    private void navigateBack(boolean animate) {
        int dir = animate ? -1 : NO_ANIMATION;
        if (!trail.isEmpty()) {
            setPage(trail.remove(trail.size() - 1), dir);
        } else if (!category.isEmpty()) {
            rememberScroll();
            category = "";
            if (categoryOrigin != tab) selectCategoryTab(categoryOrigin);
            showPage(dir);
        } else if (!search.isEmpty()) {
            input.setText("");
        }
    }

    private final InvalidationTracker.Observer invalidation = new InvalidationTracker.Observer("subscriptions", "probes", "imported") {
        @Override public void onInvalidated(@NonNull java.util.Set<String> tables) { runOnUiThread(MainActivity.this::loadCatalog); }
    };

    private final BroadcastReceiver installs = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent event) {
            String message = event.getStringExtra("message");
            if (message != null) {
                if (message.contains("OBB 未就绪") && resumed) {
                    new MaterialAlertDialogBuilder(MainActivity.this).setTitle("安装结果").setMessage(message)
                            .setPositiveButton("关闭", null).show();
                } else toast(message);
            }
            showSystemConfirmation();
            if (page == Page.HISTORY) management.loadHistory();
            render();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new StoreRepository(this);
        downloads = ((StoreApplication) getApplication()).downloads();
        management = new Management(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        View root = findViewById(R.id.root);
        View browseLayer = findViewById(R.id.browse_layer);
        View detailLayer = findViewById(R.id.detail_layer);
        var controller = WindowCompat.getInsetsController(getWindow(), root);
        boolean light = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                != Configuration.UI_MODE_NIGHT_YES;
        controller.setAppearanceLightStatusBars(light);
        controller.setAppearanceLightNavigationBars(light);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            int bottom = Math.max(bars.bottom, ime.bottom);
            browseLayer.setPadding(bars.left, bars.top, bars.right, bottom);
            detailLayer.setPadding(bars.left, bars.top, bars.right, bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        network = findViewById(R.id.network);
        title = findViewById(R.id.title);
        brand = findViewById(R.id.toolbar_brand);
        brand.setImageDrawable(IconImages.launcherTile(this));
        IconImages.applyRoundedShape(brand);
        backPreview = new BackPreview(findViewById(R.id.back_preview), findViewById(R.id.back_scrim), browseLayer);
        details = new DetailMotion(findViewById(R.id.detail_layer), findViewById(R.id.detail_scrim), browseLayer,
                this::animated, () -> {
                    if (!details.showing()) {
                        detailPackage = "";
                        if (renderDeferred) {
                            renderDeferred = false;
                            render();
                        }
                    }
                    updateBack();
                });
        backButton = findViewById(R.id.toolbar_back);
        settingsButton = findViewById(R.id.toolbar_settings);
        downloadButton = findViewById(R.id.toolbar_download);
        downloadStrip = findViewById(R.id.download_strip);
        downloadStatus = findViewById(R.id.download_strip_status);
        downloadAction = findViewById(R.id.download_strip_action);
        downloadProgress = findViewById(R.id.download_strip_progress);
        downloadButton.setOnClickListener(view -> openDownloads());
        downloadStatus.setOnClickListener(view -> openDownloads());
        findViewById(R.id.download_strip_hide).setOnClickListener(view -> {
            downloadCollapsed = true;
            renderDownloadStrip();
        });
        backButton.setOnClickListener(view -> insideStore.handleOnBackPressed());
        settingsButton.setOnClickListener(view -> changePage(Page.SETTINGS));
        getOnBackPressedDispatcher().addCallback(this, insideStore);
        searchBox = findViewById(R.id.search_box);
        list = findViewById(R.id.list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(rows);
        input = findViewById(R.id.search);
        input.setOnEditorActionListener((field, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            closeKeyboard();
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (search.isEmpty() && after > 0 && animated()) backPreview.remember(scrollKey() + "|search");
            }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                search = s.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }
            @Override public void afterTextChanged(Editable editable) {}
        });
        nav = findViewById(R.id.navigation);
        nav.setOnItemSelectedListener(item -> {
            if (selectingCategory) {
                tab = item.getItemId();
                return true;
            }
            rememberScroll();
            tab = item.getItemId();
            category = "";
            closeKeyboard();
            showPage(0);
            return true;
        });
        if (state != null) {
            nav.setSelectedItemId(state.getInt("tab", R.id.nav_home));
            category = state.getString("category", "");
            categoryOrigin = state.getInt("categoryOrigin", R.id.nav_categories);
            page = Page.values()[state.getInt("page", Page.BROWSE.ordinal())];
            int[] savedTrail = state.getIntArray("trail");
            if (savedTrail != null) for (int saved : savedTrail) trail.add(Page.values()[saved]);
            restoreDetail = state.getString("detail", "");
            downloadCollapsed = state.getBoolean("downloadCollapsed", false);
        }
        downloads.observe(downloadListener);
        ContextCompat.registerReceiver(this, installs, new IntentFilter(InstallReceiver.EVENT), ContextCompat.RECEIVER_NOT_EXPORTED);
        io.execute(() -> store.db.getInvalidationTracker().addObserver(invalidation));
        loadCatalog();
        if (state == null) acceptShare(getIntent());
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        out.putInt("tab", tab);
        out.putString("category", category);
        out.putInt("categoryOrigin", categoryOrigin);
        out.putInt("page", page.ordinal());
        out.putIntArray("trail", trail.stream().mapToInt(Page::ordinal).toArray());
        out.putString("detail", detailPackage);
        out.putBoolean("downloadCollapsed", downloadCollapsed);
        super.onSaveInstanceState(out);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        acceptShare(intent);
    }

    private void acceptShare(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return;
        Uri uri = Build.VERSION.SDK_INT >= 33 ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                : intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() == 1) {
            uri = intent.getClipData().getItemAt(0).getUri();
        }
        if (uri != null && "content".equals(uri.getScheme())) management.open(uri);
        else toast("分享未包含可读取的安装包");
    }

    void loadCatalog() {
        if (isDestroyed()) return;
        io.execute(() -> {
            try {
                var newer = store.snapshot();
                runOnUiThread(() -> {
                    boolean first = !catalogLoaded;
                    boolean revealedBuiltIn = !snapshot.builtInEnabled() && newer.builtInEnabled();
                    snapshot = newer;
                    catalogError = "";
                    catalogLoaded = true;
                    render();
                    if (first || revealedBuiltIn) prewarmIcons();
                    if (first && page == Page.BROWSE && tab == R.id.nav_home && search.isEmpty()) animatePage(0);
                    if (!restoreDetail.isEmpty()) {
                        var restored = snapshot.apps().get(restoreDetail);
                        restoreDetail = "";
                        if (restored != null) detail(restored, null);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> { catalogError = message(error); render(); });
            }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        showSystemConfirmation();
        management.onResume();
        if (page == Page.HISTORY) management.loadHistory();
        if (page == Page.INSTALLED) loadInstalled();
        render();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (active != null) active.cancel();
        downloads.remove(downloadListener);
        io.execute(() -> store.db.getInvalidationTracker().removeObserver(invalidation));
        unregisterReceiver(installs);
        management.close();
        io.shutdown();
        operations.shutdown();
        super.onDestroy();
    }

    private void showSystemConfirmation() {
        if (!resumed) return;
        Intent next = InstallReceiver.next(this);
        if (next != null) {
            try {
                startActivity(next);
            } catch (RuntimeException error) {
                toast("系统安装确认无法打开，请从安装记录检查结果");
            }
        }
    }

    static String categoryName(String value) { return CATEGORIES.getOrDefault(value, value); }

    private void closeKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    private void changePage(Page next) {
        if (page == next) return;
        if (animated()) backPreview.remember(scrollKey());
        trail.add(page);
        setPage(next, 1);
    }

    private void setPage(Page next, int direction) {
        closeKeyboard();
        rememberScroll();
        page = next;
        showPage(direction);
    }

    void openSources() { changePage(Page.SOURCES); }
    void openAbout() { changePage(Page.ABOUT); }
    void openUpdates() { changePage(Page.UPDATES); }
    void openDownloads() { changePage(Page.DOWNLOADS); }
    void openHistory() {
        changePage(Page.HISTORY);
        management.loadHistory();
    }
    void openInstalled() {
        changePage(Page.INSTALLED);
        loadInstalled();
    }
    void openScanResults() {
        if (page == Page.SCAN) showPage(0);
        else changePage(Page.SCAN);
    }

    List<Catalog.App> availableUpdates() {
        return snapshot.apps().values().stream().filter(app -> {
            if (!app.trusted() || tracked(app)) return false;
            var installed = Apks.installed(this, app.packageName(), 0);
            return installed != null && Apks.code(installed) < StoreRepository.withVersionFloor(app, snapshot.probe(app)).versionCode();
        }).collect(java.util.stream.Collectors.toList());
    }

    private String scrollKey() { return scrollKey(page, tab, category); }
    private static String scrollKey(Page page, int tab, String category) { return page + "|" + tab + "|" + category; }

    private void rememberScroll() {
        if (list != null && list.getLayoutManager() != null) {
            scrollStates.put(scrollKey(), list.getLayoutManager().onSaveInstanceState());
        }
    }

    private void showPage(int direction) {
        render();
        Parcelable position = scrollStates.get(scrollKey());
        if (position != null) list.getLayoutManager().onRestoreInstanceState(position);
        else if (rows.getItemCount() > 0) list.scrollToPosition(0);
        animatePage(direction);
    }

    boolean animated() {
        return store.preferences.getBoolean(Management.MOTION, true) && ValueAnimator.areAnimatorsEnabled();
    }

    private void animatePage(int direction) {
        list.animate().cancel();
        list.setAlpha(1f);
        list.setScaleX(1f);
        list.setScaleY(1f);
        list.setTranslationY(0f);
        list.setTranslationX(0f);
        if (direction == NO_ANIMATION || !animated()) return;
        if (direction == 0) {
            list.setAlpha(0f);
            list.setScaleX(0.98f);
            list.setScaleY(0.98f);
            list.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        } else {
            int rtl = list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
            list.setAlpha(0f);
            list.setTranslationX(dp(direction > 0 ? 28 : 22) * direction * rtl);
            list.animate().alpha(1f).translationX(0f).setDuration(direction > 0 ? 260 : 240)
                    .setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void updateBack() {
        insideStore.setEnabled(details.showing() || page != Page.BROWSE || !category.isEmpty()
                || tab == R.id.nav_home && !search.isEmpty());
    }

    void render() {
        if (isDestroyed() || list == null) return;
        renderDownloadStrip();
        if (details.showing()) {
            renderDeferred = true;
            return;
        }
        var items = new ArrayList<Row>();
        var apps = snapshot.apps().values();
        boolean browsing = page == Page.BROWSE;
        boolean home = browsing && tab == R.id.nav_home;
        boolean back = !browsing || !category.isEmpty();
        boolean offline = !Network.online(this);
        network.setText("离线浏览");
        network.setVisibility(home && offline ? View.VISIBLE : View.GONE);
        searchBox.setVisibility(home ? View.VISIBLE : View.GONE);
        nav.setVisibility(browsing ? View.VISIBLE : View.GONE);
        settingsButton.setVisibility(browsing ? View.VISIBLE : View.GONE);
        brand.setVisibility(home ? View.VISIBLE : View.GONE);
        backButton.setVisibility(back ? View.VISIBLE : View.GONE);
        updateBack();
        title.setText(switch (page) {
            case SETTINGS -> getString(R.string.settings);
            case SOURCES -> "订阅与导入";
            case ABOUT -> "关于";
            case UPDATES -> "应用更新";
            case HISTORY -> "安装记录";
            case INSTALLED -> "已安装应用";
            case SCAN -> "扫描结果";
            case DOWNLOADS -> "下载任务";
            case BROWSE -> home ? getString(R.string.app_name)
                    : tab == R.id.nav_manage ? "管理" : category.isEmpty() ? "分类" : categoryName(category);
        });
        if (page == Page.SETTINGS) {
            management.settingsRows(items);
        } else if (page == Page.SOURCES) {
            management.sourceRows(items);
        } else if (page == Page.ABOUT) {
            management.aboutRows(items);
        } else if (page == Page.UPDATES) {
            management.updateRows(items);
        } else if (page == Page.HISTORY) {
            management.historyRows(items);
        } else if (page == Page.INSTALLED) {
            items.add(Row.caption("仅列出系统允许查询的已安装应用"));
            if (deviceRows == null || deviceRows.isEmpty()) {
                items.add(Row.caption(deviceRows == null ? "正在读取应用列表…" : "暂无可显示的应用"));
            } else items.addAll(deviceRows);
        } else if (page == Page.SCAN) {
            management.scanRows(items);
        } else if (page == Page.DOWNLOADS) {
            downloadRows(items);
        } else if (tab == R.id.nav_manage) {
            management.rows(items);
        } else if (!catalogError.isEmpty()) {
            items.add(Row.hero("目录加载失败", catalogError));
        } else if (!catalogLoaded) {
            items.add(Row.hero("正在读取目录…", ""));
        } else if (tab == R.id.nav_categories) {
            categoryRows(items);
        } else if (!search.isEmpty()) {
            items.add(Row.heading("搜索结果"));
            for (Catalog.App app : apps) {
                if ((app.name() + " " + app.packageName() + " " + app.publisher()).toLowerCase(Locale.ROOT)
                        .contains(search)) items.add(Row.app(app));
            }
            if (items.size() == 1) items.add(Row.hero("未找到匹配的应用", "请尝试其他应用名、包名或开发者名称"));
        } else {
            homeRows(items);
        }
        rows.show(items);
    }

    private void homeRows(List<Row> items) {
        int total = snapshot.apps().size();
        if (total == 0) {
            String hint = snapshot.builtInEnabled() ? "可在订阅与导入中添加来源"
                    : "可重新开启内置订阅，或添加自定义订阅";
            items.add(Row.hero("暂无可浏览的应用", hint, R.drawable.ic_source, this::openSources));
            return;
        }
        var selections = new ArrayList<Catalog.App>();
        for (String pkg : FEATURED) {
            var app = snapshot.apps().get(pkg);
            if (app != null && app.trusted()) selections.add(app);
        }
        if (!selections.isEmpty()) {
            items.add(Row.heading("编辑精选"));
            items.add(Row.group(R.layout.row_shelf, selections.stream()
                    .map(Row::app).collect(java.util.stream.Collectors.toList())));
        }
        items.add(Row.heading("分类推荐"));
        var suggested = categories().stream().sorted(Comparator.<String>comparingLong(this::categoryCount).reversed()
                        .thenComparing(Comparator.naturalOrder())).limit(4)
                .map(this::categoryTile).collect(java.util.stream.Collectors.toList());
        items.add(Row.group(R.layout.row_shelf, suggested));
        items.add(Row.heading("最近更新"));
        if (snapshot.builtInEnabled()) {
            items.add(Row.caption("内置订阅 · " + snapshot.builtInCount() + " 款"
                    + (total > snapshot.builtInCount() ? " · 当前共 " + total + " 款" : "")));
        }
        snapshot.apps().values().stream().sorted(Comparator.comparing(this::verification).reversed()
                        .thenComparing(Catalog.App::packageName)).forEach(app -> items.add(Row.app(app)));
    }

    private Instant verification(Catalog.App app) {
        var checked = snapshot.probe(app);
        Instant catalogTime = app.verifiedAt().isEmpty() ? Instant.EPOCH : Instant.parse(app.verifiedAt());
        if (checked == null || checked.verifiedAt <= catalogTime.toEpochMilli()) return catalogTime;
        return Instant.ofEpochMilli(checked.verifiedAt);
    }

    private void prewarmIcons() {
        if (isDestroyed() || !remoteIcons()) return;
        var visibleSoon = new java.util.LinkedHashMap<String, Catalog.App>();
        for (String key : FEATURED) {
            var app = snapshot.apps().get(key);
            if (app != null) visibleSoon.put(key, app);
        }
        snapshot.apps().values().stream().sorted(Comparator.comparing(this::verification).reversed())
                .limit(12).forEach(app -> visibleSoon.putIfAbsent(app.packageName(), app));
        IconImages.prewarm(com.bumptech.glide.Glide.with(this), List.copyOf(visibleSoon.values()), !Network.online(this));
    }

    private TreeSet<String> categories() {
        var values = new TreeSet<String>();
        for (Catalog.App app : snapshot.apps().values()) values.add(app.category());
        return values;
    }

    private long categoryCount(String value) {
        return snapshot.apps().values().stream().filter(app -> app.category().equals(value)).count();
    }

    private void openCategory(String value) {
        if (animated()) backPreview.remember(scrollKey());
        rememberScroll();
        categoryOrigin = tab;
        if (tab != R.id.nav_categories) selectCategoryTab(R.id.nav_categories);
        category = value;
        showPage(1);
    }

    private void selectCategoryTab(int target) {
        selectingCategory = true;
        nav.setSelectedItemId(target);
        selectingCategory = false;
    }

    private Row categoryTile(String category) {
        int icon = switch (category) {
            case "social" -> R.drawable.ic_social;
            case "shopping", "finance", "lifestyle" -> R.drawable.ic_bag;
            case "video", "games", "photo" -> R.drawable.ic_play;
            case "music" -> R.drawable.ic_music;
            case "travel" -> R.drawable.ic_map;
            case "news", "education", "gov" -> R.drawable.ic_news;
            case "system", "productivity" -> R.drawable.ic_settings;
            case "health" -> R.drawable.ic_check;
            default -> R.drawable.ic_apps;
        };
        return Row.action(categoryName(category), categoryCount(category) + " 款应用", icon, () -> openCategory(category));
    }

    private void categoryRows(List<Row> items) {
        if (!category.isEmpty()) {
            items.add(Row.caption(categoryCount(category) + " 款应用"));
            snapshot.apps().values().stream().filter(app -> app.category().equals(category)).forEach(app -> items.add(Row.app(app)));
            return;
        }
        List<String> values = new ArrayList<>(categories());
        for (int index = 0; index < values.size(); index += 2) {
            var left = categoryTile(values.get(index));
            items.add(Row.group(R.layout.row_pair, index + 1 < values.size()
                    ? List.of(left, categoryTile(values.get(index + 1))) : List.of(left)));
        }
        if (items.isEmpty()) items.add(Row.hero("暂无分类", "目录更新后会显示可浏览分类"));
    }

    private void loadInstalled() {
        io.execute(() -> {
            var pm = getPackageManager();
            var installed = new ArrayList<Row>();
            for (PackageInfo info : pm.getInstalledPackages(0)) {
                if (info.applicationInfo == null) continue;
                String label = info.applicationInfo.loadLabel(pm).toString();
                String summary = info.packageName + (info.versionName == null ? "" : "\n版本 " + info.versionName);
                installed.add(Row.device(label, summary, info, pm.getLaunchIntentForPackage(info.packageName)));
            }
            installed.sort(Comparator.comparing(Row::title, java.text.Collator.getInstance()));
            runOnUiThread(() -> {
                deviceRows = installed;
                if (page == Page.INSTALLED) render();
            });
        });
    }

    private void openDeviceInfo(PackageInfo info) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + info.packageName)));
        } catch (RuntimeException error) {
            toast("系统未提供此应用的详情页");
        }
    }

    void unknownSources() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException error) {
            toast("系统未提供安装来源授权页面");
        }
    }

    boolean authorizeInstall(Runnable beforeSettings) {
        var mode = PrivilegedInstall.mode(store);
        if (mode == PrivilegedInstall.Mode.SHIZUKU && !PrivilegedInstall.shizukuGranted()) {
            new MaterialAlertDialogBuilder(this).setTitle("Shizuku 授权不可用")
                    .setMessage("请启动 Shizuku 并授予 SourceStore 权限，或切回系统安装。")
                    .setNegativeButton("关闭", null).setNeutralButton("请求授权", (d, w) -> management.requestShizuku())
                    .setPositiveButton("切回系统安装", (d, w) -> management.choose(PrivilegedInstall.Mode.SYSTEM)).show();
            return false;
        }
        if (mode != PrivilegedInstall.Mode.SYSTEM || getPackageManager().canRequestPackageInstalls()) return true;
        new MaterialAlertDialogBuilder(this).setTitle("需要安装来源授权")
                .setMessage("请在系统设置中允许 SourceStore 安装未知应用，返回后即可继续。")
                .setNegativeButton("取消", null).setPositiveButton("前往设置", (d, w) -> {
                    if (beforeSettings != null) beforeSettings.run();
                    unknownSources();
                }).show();
        return false;
    }

    private boolean tracked(Catalog.App app) {
        var row = snapshot.imported().get(app.packageName());
        return row != null && row.trackOnly;
    }

    private String state(Catalog.App app) {
        return state(app, Apks.installed(this, app.packageName(), 0));
    }

    private String state(Catalog.App app, PackageInfo info) {
        var effective = StoreRepository.withVersionFloor(app, snapshot.probe(app));
        if (info != null && Apks.code(info) < effective.versionCode() && effective.trusted() && !tracked(app)) return "更新";
        if (info != null && getPackageManager().getLaunchIntentForPackage(app.packageName()) != null) return "打开";
        if (tracked(app)) return "查看";
        if (!app.trusted()) return "核对";
        return info == null ? "安装" : "检查";
    }

    private void primary(Catalog.App app) {
        primary(app, null);
    }

    private void primary(Catalog.App app, View origin) {
        String action = state(app);
        if ("打开".equals(action)) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(app.packageName());
            if (launch != null) {
                try { startActivity(launch); } catch (RuntimeException error) { toast("应用暂时无法打开"); }
            }
        } else if (!app.trusted() || tracked(app) || "检查".equals(action)) {
            detail(app, origin);
        } else {
            startDownload(app);
        }
    }

    private void detail(Catalog.App app, View origin) {
        closeKeyboard();
        View view = getLayoutInflater().inflate(R.layout.app_detail, findViewById(R.id.detail_layer), false);
        ImageView picture = view.findViewById(R.id.detail_icon);
        var packageInfo = Apks.installed(this, app.packageName(), 0);
        IconImages.show(picture, app, packageInfo, remoteIcons(), origin instanceof ImageView image ? image : null);
        ((TextView) view.findViewById(R.id.detail_name)).setText(app.name());
        ((TextView) view.findViewById(R.id.detail_publisher)).setText(app.publisher());
        String installed = packageInfo == null
                ? "未安装（或系统未暴露包信息）"
                : "已安装 " + (packageInfo.versionName == null ? "" : packageInfo.versionName);
        var probe = snapshot.probe(app);
        var current = StoreRepository.withVersionFloor(app, probe);
        Instant verified = verification(app);
        String version = current.versionCode() == 0 ? "待验证" : current.versionName() + "（" + current.versionCode() + "）";
        String text = categoryName(app.category()) + "  ·  " + sourceName(app.sourceType())
                + "\n目录版本  " + version
                + "\n最近验证  " + (verified.equals(Instant.EPOCH) ? "暂无" : when(verified.toEpochMilli()))
                + "\n本机状态  " + installed;
        if (probe != null && probe.checkedAt != 0) {
            text += "\n最近检查  " + when(probe.checkedAt);
            if (!probe.releaseLabel.isEmpty() && app.sourceType().equals("github")) text += "\n发布标签  " + probe.releaseLabel;
            if (!probe.error.isEmpty()) text += "\n来源暂不可用，已保留可用版本 · " + probe.error;
        }
        if (tracked(app)) text += "\n更新策略  仅跟踪版本";
        ((TextView) view.findViewById(R.id.detail_meta)).setText(text);
        TextView evidence = view.findViewById(R.id.detail_evidence_text);
        String evidenceText = "包名  " + app.packageName() + "\n来源地址  " + app.sourceUrl()
                + "\n图标来源  " + IconImages.attribution(this, app, remoteIcons());
        if (!app.validUntil().isEmpty()) evidenceText += "\n证据有效至  " + when(Instant.parse(app.validUntil()).toEpochMilli());
        evidenceText += app.trusted() ? "\n签名证书 SHA-256\n" + String.join("\n", app.certificates()) : "\n尚未配置签名证书 SHA-256";
        evidence.setText(evidenceText);
        ViewGroup detailContent = view.findViewById(R.id.detail_content);
        MaterialButton toggleEvidence = view.findViewById(R.id.detail_evidence);
        toggleEvidence.setOnClickListener(button -> {
            if (animated()) {
                var transition = new AutoTransition();
                transition.setDuration(200);
                transition.setInterpolator(Motion.EMPHASIZED_DECELERATE);
                TransitionManager.beginDelayedTransition(detailContent, transition);
            }
            boolean expand = evidence.getVisibility() != View.VISIBLE;
            evidence.setVisibility(expand ? View.VISIBLE : View.GONE);
            toggleEvidence.setText(expand ? "收起来源与签名" : getString(R.string.source_evidence));
        });
        MaterialSwitch auto = view.findViewById(R.id.auto_app);
        auto.setVisibility(app.trusted() && !tracked(app) ? View.VISIBLE : View.GONE);
        auto.setChecked(store.selected(app));
        auto.setOnCheckedChangeListener((button, checked) -> store.select(app, checked));

        MaterialButton action = view.findViewById(R.id.detail_primary);
        MaterialButton secondary = view.findViewById(R.id.detail_secondary);
        if (tracked(app)) {
            detailAction(action, "检查来源", () -> checkSource(app));
            secondary.setVisibility(View.GONE);
        } else if (!app.trusted()) {
            detailAction(action, "核对渠道指纹", () -> management.pin(app));
            secondary.setVisibility(View.GONE);
        } else {
            String state = state(app, packageInfo);
            if (state.equals("打开")) detailAction(action, state, () -> primary(app));
            else detailAction(action, state.equals("检查") ? "下载安装" : state, () -> startDownload(app));
            detailAction(secondary, "检查更新", () -> checkSource(app));
        }
        view.findViewById(R.id.detail_close).setOnClickListener(button -> details.dismiss(true));
        details.show(app.name(), view, picture, origin);
        detailPackage = app.packageName();
    }

    private void detailAction(MaterialButton button, String label, Runnable action) {
        button.setText(label);
        button.setOnClickListener(view -> { details.dismiss(false); action.run(); });
    }

    private static String sourceName(String source) {
        return switch (source) {
            case "tencent" -> "应用宝";
            case "vivo" -> "vivo 应用商店";
            case "vivo-website" -> "vivo 官网";
            case "github" -> "GitHub Releases";
            default -> "官方直链";
        };
    }

    private void checkSource(Catalog.App app) {
        if (tracked(app)) {
            if (!requireOnline(() -> checkSource(app))) return;
            transfer(app.name(), "正在检查来源", token -> Sources.resolve(app, token), resolved -> {
                String label = resolved.label().isEmpty() ? "链接已解析" : resolved.label();
                toast("来源可用 · " + label);
            }, null, () -> checkSource(app), true);
        } else {
            enqueueDownload(app, false);
        }
    }

    private void startDownload(Catalog.App app) {
        enqueueDownload(app, true);
    }

    private void enqueueDownload(Catalog.App app, boolean install) {
        if (!requireOnline(() -> enqueueDownload(app, install))) return;
        downloadCollapsed = false;
        if (!downloads.start(app, install)) {
            openDownloads();
            toast("请先处理当前下载任务");
        }
    }

    private void onDownloadChanged() {
        renderDownloadStrip();
        if (page == Page.DOWNLOADS) render();
    }

    private void renderDownloadStrip() {
        var task = downloads.state();
        boolean show = task != null && !downloadCollapsed && page != Page.DOWNLOADS;
        boolean wasVisible = downloadStrip.getVisibility() == View.VISIBLE;
        if (wasVisible != show && animated() && downloadStrip.getParent() instanceof ViewGroup parent) {
            var transition = new AutoTransition();
            transition.setDuration(180);
            transition.setInterpolator(Motion.EMPHASIZED_DECELERATE);
            TransitionManager.beginDelayedTransition(parent, transition);
        }
        downloadButton.setVisibility(task != null && page != Page.DOWNLOADS ? View.VISIBLE : View.GONE);
        downloadStrip.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        downloadStatus.setText(task.app().name() + " · " + task.summary());
        downloadAction.setVisibility(task.phase() == DownloadTasks.Phase.INSTALLING ? View.GONE : View.VISIBLE);
        downloadAction.setText(downloadActionName(task));
        downloadAction.setOnClickListener(view -> performDownloadAction(task));
        if (!task.running()) {
            downloadProgress.setVisibility(View.GONE);
        } else {
            boolean indeterminate = task.progress() < 0;
            if (downloadProgress.isIndeterminate() != indeterminate) {
                downloadProgress.setVisibility(View.GONE);
                downloadProgress.setIndeterminate(indeterminate);
            }
            downloadProgress.setVisibility(View.VISIBLE);
            if (task.progress() >= 0) downloadProgress.setProgressCompat(task.progress(), true);
        }
    }

    private void downloadRows(List<Row> items) {
        var task = downloads.state();
        if (task == null) {
            items.add(Row.caption("暂无下载任务"));
            return;
        }
        items.add(Row.hero(task.app().name(), task.summary(), R.drawable.ic_download, null));
        if (task.phase() == DownloadTasks.Phase.INSTALLING) return;
        items.add(Row.action(downloadActionName(task), "", R.drawable.ic_download, () -> performDownloadAction(task)));
        if (task.phase() == DownloadTasks.Phase.READY) {
            items.add(Row.action("清除暂存包", "", R.drawable.ic_folder, downloads::cancel));
        } else if (task.phase() == DownloadTasks.Phase.FAILED) {
            items.add(Row.action("关闭", "", R.drawable.ic_info, downloads::cancel));
        }
    }

    private static String downloadActionName(DownloadTasks.State task) {
        return switch (task.phase()) {
            case READY -> "安装";
            case FAILED -> "重试";
            case CHECKED -> "完成";
            case INSTALLING -> "安装中";
            default -> "取消";
        };
    }

    private void performDownloadAction(DownloadTasks.State task) {
        var actual = downloads.state();
        if (actual == null || actual.app() != task.app() || task.phase() != actual.phase()) return;
        switch (task.phase()) {
            case READY -> {
                if (authorizeInstall(null)) downloads.install(PrivilegedInstall.mode(store));
            }
            case FAILED -> enqueueDownload(task.app(), task.install());
            case INSTALLING -> { }
            default -> downloads.cancel();
        }
    }

    boolean requireOnline(Runnable retry) {
        if (Network.online(this)) return true;
        new MaterialAlertDialogBuilder(this).setTitle("此操作需要联网")
                .setMessage("可继续离线浏览缓存目录。联网后重试。")
                .setNegativeButton("关闭", null).setPositiveButton("重试", (d, w) -> retry.run()).show();
        return false;
    }

    @FunctionalInterface interface Task<T> { T run(Network.Transfer transfer) throws Exception; }

    boolean busy() { return active != null; }

    <T> void transfer(String title, String initial, Task<T> task, Consumer<T> complete, Consumer<T> discard,
                      Runnable retry, boolean cancellable) {
        if (active != null) { toast("已有下载、安装或检查任务"); return; }
        View view = getLayoutInflater().inflate(R.layout.download_progress, null);
        LinearProgressIndicator bar = view.findViewById(R.id.progress);
        TextView status = view.findViewById(R.id.progress_text);
        status.setText(initial);
        bar.setIndeterminate(true);
        var token = new Network.Transfer((done, total) -> runOnUiThread(() -> {
            if (!view.isShown()) return;
            bar.setIndeterminate(total <= 0);
            if (total > 0) bar.setProgressCompat((int) (100 * done / total), true);
            status.setText(total > 0 && done == total ? "正在验证安装包"
                    : String.format(Locale.getDefault(), "已读取 %.1f MB", done / 1048576.0));
        }));
        active = token;
        var dialog = new MaterialAlertDialogBuilder(this).setTitle(title).setView(view).setCancelable(false);
        if (cancellable) dialog.setNegativeButton("取消", null);
        var shown = dialog.show();
        if (cancellable) shown.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener(button -> {
            if (token.cancel()) {
                if (active == token) active = null;
                shown.dismiss();
            } else {
                button.setEnabled(false);
                status.setText("正在提交系统安装服务，可在系统确认界面取消");
            }
        });
        operations.execute(() -> {
            T value = null;
            Exception failure = null;
            try {
                value = task.run(token);
            } catch (Exception error) {
                failure = error;
            }
            T result = value;
            Exception error = failure;
            runOnUiThread(() -> {
                if (active == token) active = null;
                shown.dismiss();
                if (isDestroyed() || token.cancelled()) {
                    if (result != null && discard != null) InstallEngine.CALLBACKS.execute(() -> discard.accept(result));
                } else if (error == null) {
                    complete.accept(result);
                } else {
                    showError(title, error, retry);
                }
            });
        });
    }

    void showError(String title, Exception error, Runnable retry) {
        if (isDestroyed()) return;
        var builder = new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message(error));
        if (retry == null) builder.setPositiveButton("关闭", null);
        else builder.setNegativeButton("关闭", null).setPositiveButton("重试", (d, w) -> retry.run());
        builder.show();
    }

    void showList(String title, List<String> content, String empty) {
        var builder = new MaterialAlertDialogBuilder(this).setTitle(title).setPositiveButton("关闭", null);
        if (content.isEmpty()) builder.setMessage(empty); else builder.setItems(content.toArray(new String[0]), null);
        builder.show();
    }

    private boolean remoteIcons() { return store.preferences.getBoolean(Management.REMOTE_ICONS, true); }

    void toast(String value) { if (!isDestroyed()) Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }

    static String message(Exception error) {
        String value = error.getLocalizedMessage();
        return value == null || value.isEmpty() ? error.getClass().getSimpleName() : value;
    }

    static String when(long time) {
        return TIME.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
    }

    record Row(int layout, String title, String text, int icon, Runnable action, Catalog.App app,
               List<Row> children, Toggle toggle, Device device) {
        record Toggle(boolean value, Consumer<Boolean> change) {}
        record Device(PackageInfo info, Intent launch) {}
        static Row heading(String title) { return new Row(R.layout.row_section, title, "", 0, null, null, List.of(), null, null); }
        static Row caption(String text) { return new Row(R.layout.row_caption, text, "", 0, null, null, List.of(), null, null); }
        static Row hero(String title, String body) { return hero(title, body, R.drawable.ic_store, null); }
        static Row hero(String title, String body, int icon, Runnable action) {
            return new Row(R.layout.row_hero, title, body, icon, action, null, List.of(), null, null);
        }
        static Row action(String title, String body, int icon, Runnable action) {
            return new Row(R.layout.row_action, title, body, icon, action, null, List.of(), null, null);
        }
        static Row toggle(String title, String body, int icon, boolean value, Consumer<Boolean> change) {
            return new Row(R.layout.row_action, title, body, icon, null, null, List.of(), new Toggle(value, change), null);
        }
        static Row app(Catalog.App app) {
            return new Row(R.layout.row_app, app.name(), categoryName(app.category()), 0, null, app, List.of(), null, null);
        }
        static Row group(int layout, List<Row> children) {
            return new Row(layout, "", "", 0, null, null, children, null, null);
        }
        static Row device(String name, String summary, PackageInfo info, Intent launch) {
            return new Row(R.layout.row_app, name, summary, 0, null, null, List.of(), null, new Device(info, launch));
        }
    }

    private final class Rows extends RecyclerView.Adapter<RowHolder> {
        private List<Row> content = List.of();
        void show(List<Row> items) { content = items; notifyDataSetChanged(); }
        @Override public int getItemCount() { return content.size(); }
        @Override public int getItemViewType(int position) { return content.get(position).layout(); }
        @NonNull @Override public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new RowHolder(LayoutInflater.from(parent.getContext()).inflate(type, parent, false));
        }
        @Override public void onBindViewHolder(@NonNull RowHolder holder, int position) {
            Row row = content.get(position);
            View item = holder.itemView;
            switch (row.layout()) {
                case R.layout.row_hero -> {
                    ((TextView) item.findViewById(R.id.hero_title)).setText(row.title());
                    setSummary(item.findViewById(R.id.hero_body), row.text());
                    ImageView icon = item.findViewById(R.id.row_icon);
                    boolean appBrand = row.icon() == R.drawable.ic_store;
                    int size = dp(appBrand ? 56 : 40);
                    var iconLayout = icon.getLayoutParams();
                    if (iconLayout.width != size || iconLayout.height != size) {
                        iconLayout.width = size;
                        iconLayout.height = size;
                        icon.setLayoutParams(iconLayout);
                    }
                    int inset = appBrand ? 0 : dp(8);
                    icon.setPadding(inset, inset, inset, inset);
                    icon.setBackgroundResource(R.drawable.bg_app_icon);
                    IconImages.applyRoundedShape(icon);
                    if (appBrand) icon.setImageDrawable(IconImages.launcherTile(MainActivity.this));
                    else icon.setImageResource(row.icon());
                    icon.setImageTintList(appBrand ? null
                            : android.content.res.ColorStateList.valueOf(MaterialColors.getColor(icon,
                                    com.google.android.material.R.attr.colorPrimary)));
                    item.findViewById(R.id.row_arrow).setVisibility(row.action() == null ? View.GONE : View.VISIBLE);
                    item.setOnClickListener(row.action() == null ? null : view -> row.action().run());
                }
                case R.layout.row_app -> {
                    if (row.device() == null) bindApp(row, item, false);
                    else bindDevice(row, item);
                }
                case R.layout.row_action -> bindAction(row, item);
                case R.layout.row_shelf, R.layout.row_pair -> bindGroup(row, item);
                case R.layout.row_section -> {
                    ((TextView) item).setText(row.title());
                    ViewCompat.setAccessibilityHeading(item, true);
                }
                default -> ((TextView) item).setText(row.title());
            }
        }

        private void bindGroup(Row group, View view) {
            LinearLayout strip = view.findViewById(R.id.shelf_items);
            boolean featured = group.children().get(0).app() != null;
            if (featured && strip.getChildCount() == group.children().size()
                    && strip.getChildAt(0) instanceof MaterialCardView) {
                for (int index = 0; index < group.children().size(); index++) {
                    bindApp(group.children().get(index), strip.getChildAt(index), true);
                }
                return;
            }
            strip.removeAllViews();
            LayoutInflater inflater = LayoutInflater.from(view.getContext());
            int index = 0;
            boolean inline = group.layout() == R.layout.row_shelf;
            for (Row child : group.children()) {
                if (child.app() != null) {
                    MaterialCardView tile = (MaterialCardView) inflater.inflate(R.layout.tile_featured, strip, false);
                    tintTile(tile, index++);
                    bindApp(child, tile, true);
                    strip.addView(tile);
                } else if (inline) {
                    var chip = new com.google.android.material.chip.Chip(view.getContext());
                    chip.setShapeAppearanceModel(chip.getShapeAppearanceModel()
                            .withCornerSize(new com.google.android.material.shape.RelativeCornerSize(0.5f)));
                    chip.setChipStrokeWidth(0);
                    chip.setChipIconResource(child.icon());
                    chip.setChipIconTint(android.content.res.ColorStateList.valueOf(
                            MaterialColors.getColor(chip, com.google.android.material.R.attr.colorOnSurfaceVariant)));
                    chip.setChipBackgroundColor(android.content.res.ColorStateList.valueOf(
                            MaterialColors.getColor(chip, com.google.android.material.R.attr.colorSurfaceContainerHigh)));
                    chip.setText(child.title());
                    chip.setEnsureMinTouchTargetSize(true);
                    chip.setOnClickListener(button -> child.action().run());
                    var params = new LinearLayout.LayoutParams(-2, -2);
                    params.setMarginEnd(dp(8));
                    strip.addView(chip, params);
                } else {
                    MaterialCardView tile = (MaterialCardView) inflater.inflate(R.layout.tile_category, strip, false);
                    int slot = index++ + child.icon() % 3;
                    tintTile(tile, slot);
                    ((ImageView) tile.findViewById(R.id.row_icon)).setImageResource(child.icon());
                    ((TextView) tile.findViewById(R.id.name)).setText(child.title());
                    setSummary(tile.findViewById(R.id.summary), child.text());
                    tile.setOnClickListener(button -> child.action().run());
                    strip.addView(tile);
                }
            }
            if (!inline && strip.getChildCount() == 1) strip.addView(new Space(view.getContext()), new LinearLayout.LayoutParams(0, 0, 1));
            if (view instanceof HorizontalScrollView scroll) {
                String key = scrollKey() + (group.children().get(0).app() == null ? "|categories" : "|featured");
                scroll.setOnScrollChangeListener((v, x, y, previousX, previousY) -> shelfOffsets.put(key, x));
                int position = shelfOffsets.getOrDefault(key, 0);
                androidx.core.view.OneShotPreDrawListener.add(scroll, () -> scroll.scrollTo(position, 0));
            }
        }

        private void tintTile(MaterialCardView tile, int index) {
            int background = switch (index % 3) {
                case 0 -> com.google.android.material.R.attr.colorPrimaryContainer;
                case 1 -> com.google.android.material.R.attr.colorSecondaryContainer;
                default -> com.google.android.material.R.attr.colorTertiaryContainer;
            };
            int foreground = switch (index % 3) {
                case 0 -> com.google.android.material.R.attr.colorOnPrimaryContainer;
                case 1 -> com.google.android.material.R.attr.colorOnSecondaryContainer;
                default -> com.google.android.material.R.attr.colorOnTertiaryContainer;
            };
            tile.setCardBackgroundColor(MaterialColors.layer(
                    MaterialColors.getColor(tile, com.google.android.material.R.attr.colorSurface),
                    MaterialColors.getColor(tile, background), 0.78f));
            int ink = MaterialColors.getColor(tile, foreground);
            ((TextView) tile.findViewById(R.id.name)).setTextColor(ink);
            ((TextView) tile.findViewById(R.id.summary)).setTextColor(ink);
            ImageView symbol = tile.findViewById(R.id.row_icon);
            if (symbol != null) symbol.setColorFilter(ink);
        }

        private void bindApp(Row row, View item, boolean featured) {
            ((TextView) item.findViewById(R.id.name)).setText(row.title());
            var app = row.app();
            var packageInfo = Apks.installed(MainActivity.this, app.packageName(), 0);
            var effective = StoreRepository.withVersionFloor(app, snapshot.probe(app));
            String summary = row.text();
            if (!featured) {
                if (packageInfo != null && Apks.code(packageInfo) < effective.versionCode() && effective.trusted() && !tracked(app)) {
                    summary += " · 可更新至 " + effective.versionName();
                } else if (packageInfo != null) {
                    summary += " · 已安装";
                } else if (!effective.versionName().isEmpty()) {
                    summary += " · " + effective.versionName();
                } else {
                    summary += " · " + sourceName(app.sourceType());
                }
            }
            setSummary(item.findViewById(R.id.summary), summary);
            MaterialButton button = item.findViewById(R.id.action);
            String action = state(app, packageInfo);
            button.setText(action);
            button.setContentDescription(action + " " + app.name());
            ImageView image = item.findViewById(R.id.icon);
            button.setOnClickListener(view -> primary(app, image));
            item.setOnClickListener(view -> detail(app, image));
            IconImages.show(image, app, packageInfo, remoteIcons(), null);
        }

        private void bindDevice(Row row, View item) {
            var device = row.device();
            ((TextView) item.findViewById(R.id.name)).setText(row.title());
            setSummary(item.findViewById(R.id.summary), row.text());
            ImageView image = item.findViewById(R.id.icon);
            com.bumptech.glide.Glide.with(image).clear(image);
            image.setTag(R.id.artwork_binding, null);
            IconImages.applyRoundedShape(image);
            try {
                image.setImageDrawable(IconImages.installedIcon(MainActivity.this, device.info()));
            } catch (RuntimeException error) {
                image.setImageResource(R.drawable.ic_apps);
            }
            MaterialButton button = item.findViewById(R.id.action);
            String action = device.launch() == null ? "详情" : "打开";
            button.setText(action);
            button.setContentDescription(action + " " + row.title());
            item.setOnClickListener(view -> openDeviceInfo(device.info()));
            button.setOnClickListener(view -> {
                if (device.launch() == null) openDeviceInfo(device.info());
                else {
                    try { startActivity(device.launch()); }
                    catch (RuntimeException error) { toast("应用暂时无法打开"); }
                }
            });
        }

        private void bindAction(Row row, View item) {
            ((TextView) item.findViewById(R.id.name)).setText(row.title());
            setSummary(item.findViewById(R.id.summary), row.text());
            ImageView rowIcon = item.findViewById(R.id.row_icon);
            rowIcon.setImageResource(row.icon());
            IconImages.applyRoundedShape(rowIcon);
            MaterialSwitch toggle = item.findViewById(R.id.row_switch);
            toggle.setOnCheckedChangeListener(null);
            boolean hasToggle = row.toggle() != null;
            toggle.setVisibility(hasToggle ? View.VISIBLE : View.GONE);
            item.findViewById(R.id.row_arrow).setVisibility(hasToggle ? View.GONE : View.VISIBLE);
            if (hasToggle) {
                toggle.setContentDescription(row.title());
                toggle.setChecked(row.toggle().value());
                toggle.setOnCheckedChangeListener((button, value) -> row.toggle().change().accept(value));
                item.setOnClickListener(view -> toggle.toggle());
            } else {
                item.setOnClickListener(view -> row.action().run());
            }
        }

        private void setSummary(TextView view, String value) {
            view.setText(value);
            view.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private static final class RowHolder extends RecyclerView.ViewHolder {
        RowHolder(View item) { super(item); }
    }
}
