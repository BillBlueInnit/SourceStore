package org.sourcestore.android;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.BackEventCompat;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.room.InvalidationTracker;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends AppCompatActivity {
    private enum Page { BROWSE, SETTINGS, SOURCES, ABOUT, UPDATES, INSTALLED, SCAN, DOWNLOADS }
    private enum InstalledFilter { ALL, USER, SYSTEM }

    private static final int NO_ANIMATION = Integer.MIN_VALUE;
    private static final Map<String, Integer> CATEGORIES = Map.ofEntries(
            Map.entry("social", R.string.copy_social_messaging_503), Map.entry("shopping", R.string.copy_shopping_payments_582),
            Map.entry("video", R.string.copy_video_548), Map.entry("music", R.string.copy_music_603),
            Map.entry("travel", R.string.copy_maps_navigation_222), Map.entry("tools", R.string.copy_browsers_tools_475),
            Map.entry("news", R.string.copy_news_reading_374), Map.entry("system", R.string.copy_system_smart_devices_522),
            Map.entry("finance", R.string.copy_finance_banking_595), Map.entry("productivity", R.string.copy_office_productivity_186),
            Map.entry("lifestyle", R.string.copy_lifestyle_487), Map.entry("education", R.string.copy_education_226),
            Map.entry("health", R.string.copy_health_medical_159), Map.entry("photo", R.string.copy_photography_design_349),
            Map.entry("gov", R.string.copy_government_public_services_367), Map.entry("games", R.string.copy_games_community_482));
    private static final List<String> FEATURED = List.of("com.tencent.mm", "tv.danmaku.bili",
            "com.autonavi.minimap", "com.netease.cloudmusic", "cn.wps.moffice_eng", "com.eg.android.AlipayGphone");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService operations = Executors.newCachedThreadPool();
    StoreRepository store;
    StoreRepository.Snapshot snapshot = new StoreRepository.Snapshot(
            Map.of(), Map.of(), List.of(), Map.of(), 0, true, false, 0, "", List.of());
    private Management management;
    private final Rows rows = new Rows();
    private final Map<String, Pinyin.Index> namePinyin = new HashMap<>();
    private final Map<String, Pinyin.Index> pubPinyin = new HashMap<>();
    private final LruCache<String, Sources.AppPreview> previewCache = new LruCache<>(64);

    private String category = "";
    private String search = "";
    private String catalogError = "";
    private boolean catalogLoaded;
    private boolean autoSyncStarted;
    private int tab = R.id.nav_home;
    private Page page = Page.BROWSE;
    private InstalledFilter installedFilter = InstalledFilter.USER;
    private final ArrayList<Page> trail = new ArrayList<>();
    private final Map<String, Integer> shelfOffsets = new HashMap<>();
    private final Map<String, BrowsePosition> parentPositions = new HashMap<>();
    private View navigationOrigin;
    private int categoryOrigin = R.id.nav_categories;
    private boolean selectingCategory;

    private DetailMotion details;
    private BackPreview backPreview;
    private Catalog.App openDetailApp;
    private String detailPackage = "";
    private String restoreDetail = "";
    private Network.Transfer previewTransfer;
    private boolean renderDeferred;

    private TextInputEditText input;
    private NavigationBarView nav;
    private TextView title;
    private View backButton;
    private View settingsButton;
    private int safeBottom;
    private boolean keyboardVisible;
    private int originalListBottom;
    private int originalNavBottom;
    private TextView network;
    private RecyclerView list;
    private GridLayoutManager gridLayout;
    private View searchBox;
    private Network.Transfer active;
    private DownloadTasks downloads;
    private final Runnable downloadListener = this::onDownloadChanged;
    private Map<String, DownloadTasks.State> visibleDownloads = Map.of();
    private View downloadWrap;
    private View downloadButton;
    private TextView downloadBadge;
    private final List<com.bumptech.glide.request.target.Target<android.graphics.Bitmap>> prewarmTargets = new ArrayList<>();
    private int lastPrewarmStart = -1;
    private int lastDownloadTaskCount = -1;
    private boolean resumed;
    private List<Row> deviceRows;

    private final OnBackPressedCallback insideStore = new OnBackPressedCallback(false) {
        @Override public void handleOnBackStarted(@NonNull BackEventCompat event) {
            if (!animated()) return;
            if (details.showing()) {
                details.beginPreview(event);
            } else {
                backPreview.start(backDestinationKey(), event);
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
                backPreview.flushPending();
                details.dismiss(true);
            } else if (backPreview.isActive()) {
                backPreview.commit(() -> navigateBackNow(NO_ANIMATION), () -> navigateBackNow(-1));
            } else if (animated() && (!trail.isEmpty() || !category.isEmpty())) {
                backPreview.animatePop(backDestinationKey(), () -> navigateBackNow(NO_ANIMATION), () -> navigateBackNow(-1));
            } else {
                backPreview.flushPending();
                navigateBackNow(-1);
            }
        }
    };

    private String backDestinationKey() {
        if (!trail.isEmpty()) return scrollKey(trail.get(trail.size() - 1), tab, category);
        if (!category.isEmpty()) return scrollKey(Page.BROWSE, categoryOrigin, "");
        return scrollKey() + "|search";
    }

    private void navigateBackNow(int direction) {
        BrowsePosition position = parentPositions.remove(backDestinationKey());
        if (!trail.isEmpty()) {
            setPage(trail.remove(trail.size() - 1), direction, position);
        } else if (!category.isEmpty()) {
            category = "";
            if (categoryOrigin != tab) selectCategoryTab(categoryOrigin);
            showPage(direction, position);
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
                if (message.contains(UiText.get(R.string.copy_obb_not_ready_68, "OBB 未就绪")) && resumed) {
                    new MaterialAlertDialogBuilder(MainActivity.this).setTitle(UiText.get(R.string.copy_install_result_250, "安装结果")).setMessage(message)
                            .setPositiveButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
                } else toast(message);
            }
            showSystemConfirmation();
            if (page == Page.DOWNLOADS) management.loadHistory();
            if (page == Page.INSTALLED) loadInstalled();
            refreshOpenDetail();
            render();
        }
    };

    @Override protected void attachBaseContext(Context base) {
        String language = StoreRepository.preferences(base).getString(Management.LANGUAGE, "");
        if (!language.isEmpty()) {
            var config = new Configuration(base.getResources().getConfiguration());
            config.setLocales(android.os.LocaleList.forLanguageTags(language));
            base = base.createConfigurationContext(config);
        }
        super.attachBaseContext(base);
    }

    @Override protected void onCreate(Bundle state) {
        var theme = StoreRepository.preferences(this);
        switch (theme.getString(Management.COLOR_MODE, "monet")) {
            case "monet" -> com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(this);
            case "custom" -> com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(this,
                    new com.google.android.material.color.DynamicColorsOptions.Builder()
                            .setContentBasedSource(theme.getInt(Management.COLOR_SEED, 0xff526783)).build());
            default -> { }
        }
        super.onCreate(state);
        UiText.configure(this);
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
            safeBottom = bars.bottom;
            keyboardVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            browseLayer.setPadding(bars.left, bars.top, bars.right, keyboardVisible ? bottom : 0);
            detailLayer.setPadding(bars.left, bars.top, bars.right, bottom);
            applyNavigationInsets();
            return WindowInsetsCompat.CONSUMED;
        });

        network = findViewById(R.id.network);
        title = findViewById(R.id.title);
        backPreview = new BackPreview(findViewById(R.id.back_preview), findViewById(R.id.back_scrim), browseLayer);
        details = new DetailMotion(findViewById(R.id.detail_layer), findViewById(R.id.detail_scrim), browseLayer,
                this::animated, () -> {
                    if (!details.showing()) {
                        cancelPreviewFetch();
                        openDetailApp = null;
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
        downloadWrap = findViewById(R.id.toolbar_download_wrap);
        downloadButton = findViewById(R.id.toolbar_download);
        downloadBadge = findViewById(R.id.toolbar_download_badge);
        downloadButton.setOnClickListener(view -> navigateFrom(view, this::openDownloads));
        backButton.setOnClickListener(view -> insideStore.handleOnBackPressed());
        settingsButton.setOnClickListener(view -> navigateFrom(view, () -> changePage(Page.SETTINGS)));
        getOnBackPressedDispatcher().addCallback(this, insideStore);

        searchBox = findViewById(R.id.search_box);
        list = findViewById(R.id.list);
        list.setItemViewCacheSize(24);
        int spans = listSpanCount();
        gridLayout = new GridLayoutManager(this, spans);
        gridLayout.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) {
                if (spans == 1 || position < 0 || position >= rows.getItemCount()) return 1;
                int type = rows.getItemViewType(position);
                return (type == R.layout.row_app || type == R.layout.row_download) ? 1 : spans;
            }
        });
        list.setLayoutManager(gridLayout);
        list.setAdapter(rows);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) prewarmVisibleWindow();
            }
            @Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy == 0) return;
                int first = gridLayout.findFirstVisibleItemPosition();
                if (first >= 0 && Math.abs(first - lastPrewarmStart) >= 8) prewarmVisibleWindow();
            }
        });

        input = findViewById(R.id.search);
        input.setOnEditorActionListener((field, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            closeKeyboard();
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (search.isEmpty() && after > 0 && animated()) {
                    prepareSnapshot();
                    backPreview.remember(scrollKey() + "|search");
                }
            }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                search = s.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }
            @Override public void afterTextChanged(Editable editable) {}
        });

        nav = findViewById(R.id.navigation);
        if (nav == null) nav = findViewById(R.id.nav_rail);
        originalNavBottom = nav.getPaddingBottom();
        originalListBottom = list.getPaddingBottom();
        nav.setOnItemSelectedListener(item -> {
            if (selectingCategory) {
                tab = item.getItemId();
                return true;
            }
            backPreview.flushPending();
            if (details.showing()) details.dismiss(false);
            parentPositions.clear();
            tab = item.getItemId();
            category = "";
            closeKeyboard();
            showPage(0);
            return true;
        });
        nav.setOnItemReselectedListener(item -> {
            backPreview.flushPending();
            if (!category.isEmpty()) {
                insideStore.handleOnBackPressed();
            } else showPage(0);
        });

        if (state != null) {
            nav.setSelectedItemId(state.getInt("tab", R.id.nav_home));
            category = state.getString("category", "");
            categoryOrigin = state.getInt("categoryOrigin", R.id.nav_categories);
            int savedPage = state.getInt("page", Page.BROWSE.ordinal());
            page = savedPage >= 0 && savedPage < Page.values().length ? Page.values()[savedPage] : Page.BROWSE;
            installedFilter = InstalledFilter.values()[state.getInt("installedFilter", InstalledFilter.USER.ordinal())];
            int[] savedTrail = state.getIntArray("trail");
            if (savedTrail != null) {
                for (int saved : savedTrail) {
                    if (saved >= 0 && saved < Page.values().length) trail.add(Page.values()[saved]);
                }
            }
            restoreDetail = state.getString("detail", "");
        }
        downloads.observe(downloadListener);
        ContextCompat.registerReceiver(this, installs, new IntentFilter(InstallReceiver.EVENT), ContextCompat.RECEIVER_NOT_EXPORTED);
        io.execute(() -> store.db.getInvalidationTracker().addObserver(invalidation));
        loadCatalog();
        if (state == null) {
            acceptShare(getIntent());
            management.checkSelfUpdateOnLaunch();
        }
    }

    private boolean isTablet() {
        return getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    private int listSpanCount() {
        int sw = getResources().getConfiguration().screenWidthDp;
        if (sw >= 960) return 3;
        if (sw >= 600) return 2;
        return 1;
    }

    private int categoryColumnCount() {
        int sw = getResources().getConfiguration().screenWidthDp;
        if (sw >= 960) return 4;
        if (sw >= 600) return 3;
        return 2;
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        out.putInt("tab", tab);
        out.putString("category", category);
        out.putInt("categoryOrigin", categoryOrigin);
        out.putInt("page", page.ordinal());
        out.putInt("installedFilter", installedFilter.ordinal());
        out.putIntArray("trail", trail.stream().mapToInt(Page::ordinal).toArray());
        out.putString("detail", detailPackage);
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
        else toast(UiText.get(R.string.copy_shared_content_contains_no_readable_packa_172, "分享未包含可读取的安装包"));
    }

    void loadCatalog() {
        if (isDestroyed()) return;
        io.execute(() -> {
            try {
                var newer = store.snapshot();
                var nMap = new HashMap<String, Pinyin.Index>(newer.apps().size());
                var pMap = new HashMap<String, Pinyin.Index>(newer.apps().size());
                for (var app : newer.apps().values()) {
                    nMap.put(app.packageName(), Pinyin.index(app.name()));
                    pMap.put(app.packageName(), Pinyin.index(app.publisher()));
                }
                runOnUiThread(() -> {
                    boolean first = !catalogLoaded;
                    boolean revealedBuiltIn = !snapshot.builtInEnabled() && newer.builtInEnabled();
                    snapshot = newer;
                    namePinyin.clear();
                    namePinyin.putAll(nMap);
                    pubPinyin.clear();
                    pubPinyin.putAll(pMap);
                    catalogError = "";
                    catalogLoaded = true;
                    refreshOpenDetail();
                    render();
                    if (first || revealedBuiltIn) prewarmVisibleWindow();
                    if (first && !autoSyncStarted && Network.online(this) && store.shouldAutoSyncBuiltIn()) {
                        autoSyncStarted = true;
                        operations.execute(() -> {
                            try {
                                store.syncBuiltIn(new Network.Transfer(null));
                                runOnUiThread(this::loadCatalog);
                            } catch (IOException ignored) {
                                // Silently keep local fallback when GitHub is unreachable.
                            }
                        });
                    }
                    if (first && page == Page.BROWSE && tab == R.id.nav_home && search.isEmpty()) animatePage(0);
                    if (!restoreDetail.isEmpty()) {
                        var restored = snapshot.apps().get(restoreDetail);
                        restoreDetail = "";
                        if (restored != null) detail(restored, null, null);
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
        if (page == Page.DOWNLOADS) management.loadHistory();
        if (page == Page.INSTALLED) loadInstalled();
        refreshOpenDetail();
        render();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (active != null) active.cancel();
        cancelPreviewFetch();
        prewarmTargets.clear();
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
        Intent next = InstallReceiver.next();
        if (next != null) {
            try {
                startActivity(next);
            } catch (RuntimeException error) {
                toast(UiText.get(R.string.copy_unable_to_open_system_install_confirmatio_524, "系统安装确认无法打开，请从安装记录检查结果"));
            }
        }
    }

    static String categoryName(String value) {
        Integer resource = CATEGORIES.get(value);
        return resource == null ? value : UiText.get(resource, value);
    }

    private void closeKeyboard() {
        var imm = getSystemService(InputMethodManager.class);
        if (imm != null && input != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        if (input != null) input.clearFocus();
    }

    private void prepareSnapshot() {
        backPreview.flushPending();
        list.animate().cancel();
        list.setAlpha(1f);
        list.setScaleX(1f);
        list.setScaleY(1f);
        list.setTranslationX(0f);
        list.setTranslationY(0f);
    }

    private record BrowsePosition(android.os.Parcelable listPosition, Map<String, Integer> shelves) {}

    private void navigateFrom(View view, Runnable action) {
        View previous = navigationOrigin;
        navigationOrigin = view;
        try {
            action.run();
        } finally {
            navigationOrigin = previous;
        }
    }

    private void rememberParent(String key) {
        prepareSnapshot();
        list.stopScroll();
        parentPositions.put(key, new BrowsePosition(gridLayout.onSaveInstanceState(), Map.copyOf(shelfOffsets)));
        if (animated()) backPreview.remember(key, navigationOrigin);
    }

    private void changePage(Page next) {
        if (page == next) return;
        String prevKey = scrollKey();
        rememberParent(prevKey);
        trail.add(page);
        setPage(next, NO_ANIMATION, null);
        if (animated()) backPreview.animatePush(prevKey);
    }

    private void setPage(Page next, int direction, BrowsePosition position) {
        closeKeyboard();
        if (page == Page.SCAN && next != page) management.clearScanSelection();
        page = next;
        showPage(direction, position);
    }

    void openSources() { changePage(Page.SOURCES); }
    void openAbout() { changePage(Page.ABOUT); }
    void openUpdates() { changePage(Page.UPDATES); }
    void openDownloads() {
        changePage(Page.DOWNLOADS);
        management.loadHistory();
    }
    void openInstalled() {
        changePage(Page.INSTALLED);
        loadInstalled();
    }
    void openScanResults() {
        if (page == Page.SCAN) render();
        else changePage(Page.SCAN);
    }

    int activeDownloadCount() { return downloads.count(); }

    List<Catalog.App> availableUpdates() {
        return snapshot.apps().values().stream().filter(app -> {
            if (!app.trusted() || tracked(app)) return false;
            var installed = Apks.installed(this, app.packageName(), 0);
            return installed != null && Apks.code(installed) < StoreRepository.withVersionFloor(app, snapshot.probe(app)).versionCode();
        }).collect(java.util.stream.Collectors.toList());
    }

    private String scrollKey() { return scrollKey(page, tab, category); }
    private static String scrollKey(Page page, int tab, String category) { return page + "|" + tab + "|" + category; }

    private void showPage(int direction) {
        showPage(direction, null);
    }

    private void showPage(int direction, BrowsePosition position) {
        if (page == Page.BROWSE && tab == R.id.nav_home && !search.isEmpty()) input.setText("");
        if (position == null) {
            resetPosition();
        } else {
            shelfOffsets.clear();
            shelfOffsets.putAll(position.shelves());
            gridLayout.onRestoreInstanceState(position.listPosition());
        }
        render();
        animatePage(direction);
    }

    private void resetPosition() {
        shelfOffsets.clear();
        for (int i = 0; i < list.getChildCount(); i++) {
            if (list.getChildAt(i) instanceof HorizontalScrollView scroll) {
                scroll.setOnScrollChangeListener(null);
                scroll.scrollTo(0, 0);
                Object binding = scroll.getTag(R.id.shelf_items);
                if (binding instanceof ShelfBinding shelf) scroll.setOnScrollChangeListener(shelf.listener());
            }
        }
        if (rows.getItemCount() > 0) list.scrollToPosition(0);
    }

    private void applyNavigationInsets() {
        if (nav == null || list == null) return;
        int system = keyboardVisible ? 0 : safeBottom;
        boolean bottomNav = nav.getId() == R.id.navigation && nav.getVisibility() == View.VISIBLE;
        int listBottom = originalListBottom + (bottomNav ? 0 : system);
        int navBottom = originalNavBottom + system;
        if (list.getPaddingBottom() != listBottom) {
            list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), listBottom);
        }
        if (nav.getPaddingBottom() != navBottom) {
            nav.setPadding(nav.getPaddingLeft(), nav.getPaddingTop(), nav.getPaddingRight(), navBottom);
        }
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
            list.setScaleX(0.985f);
            list.setScaleY(0.985f);
            list.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(Motion.EMPHASIZED_DECELERATE).start();
        } else {
            int rtl = list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
            list.setAlpha(0f);
            list.setTranslationX(dp(direction > 0 ? 28 : 22) * direction * rtl);
            list.animate().alpha(1f).translationX(0f).setDuration(direction > 0 ? 260 : Motion.PAGE_RETURN_MS)
                    .setInterpolator(direction > 0 ? Motion.EMPHASIZED_DECELERATE : Motion.RETURN_SETTLE).start();
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void updateBack() {
        insideStore.setEnabled(details.showing() || page != Page.BROWSE || !category.isEmpty()
                || tab == R.id.nav_home && !search.isEmpty());
    }

    void render() {
        if (isDestroyed() || list == null) return;
        renderDownloadBadge();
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
        network.setText(UiText.get(R.string.copy_offline_browsing_504, "离线浏览"));
        network.setVisibility(home && offline ? View.VISIBLE : View.GONE);
        searchBox.setVisibility(home ? View.VISIBLE : View.GONE);
        nav.setVisibility(browsing ? View.VISIBLE : View.GONE);
        settingsButton.setVisibility(browsing ? View.VISIBLE : View.GONE);
        applyNavigationInsets();
        backButton.setVisibility(back ? View.VISIBLE : View.GONE);
        updateBack();
        title.setText(switch (page) {
            case SETTINGS -> getString(R.string.settings);
            case SOURCES -> UiText.get(R.string.copy_subscriptions_imports_551, "订阅与导入");
            case ABOUT -> UiText.get(R.string.copy_about_165, "关于");
            case UPDATES -> UiText.get(R.string.copy_app_updates_315, "应用更新");
            case INSTALLED -> UiText.get(R.string.copy_installed_apps_281, "已安装应用");
            case SCAN -> UiText.get(R.string.copy_scan_results_343, "扫描结果");
            case DOWNLOADS -> UiText.get(R.string.copy_download_install_134, "下载与安装");
            case BROWSE -> home ? getString(R.string.app_name)
                    : tab == R.id.nav_manage ? UiText.get(R.string.copy_manage_517, "管理") : category.isEmpty() ? UiText.get(R.string.copy_categories_173, "分类") : categoryName(category);
        });
        if (page == Page.SETTINGS) {
            management.settingsRows(items);
        } else if (page == Page.SOURCES) {
            management.sourceRows(items);
        } else if (page == Page.ABOUT) {
            management.aboutRows(items);
        } else if (page == Page.UPDATES) {
            management.updateRows(items);
        } else if (page == Page.INSTALLED) {
            installedRows(items);
        } else if (page == Page.SCAN) {
            management.scanRows(items);
        } else if (page == Page.DOWNLOADS) {
            downloadRows(items);
        } else if (tab == R.id.nav_manage) {
            management.rows(items);
        } else if (!catalogError.isEmpty()) {
            items.add(Row.hero(UiText.get(R.string.copy_failed_to_load_catalog_492, "目录加载失败"), catalogError));
        } else if (!catalogLoaded) {
            items.add(Row.hero(UiText.get(R.string.copy_reading_catalog_463, "正在读取目录…"), ""));
        } else if (tab == R.id.nav_categories) {
            categoryRows(items);
        } else if (!search.isEmpty()) {
            searchRows(items, apps);
        } else {
            homeRows(items);
        }
        rows.show(items);
        lastPrewarmStart = -1;
        list.post(this::prewarmVisibleWindow);
    }

    private void searchRows(List<Row> items, java.util.Collection<Catalog.App> apps) {
        record Ranked(Catalog.App app, int score) {}
        var matched = new ArrayList<Ranked>();
        for (Catalog.App app : apps) {
            var nIdx = namePinyin.getOrDefault(app.packageName(), Pinyin.index(app.name()));
            var pIdx = pubPinyin.getOrDefault(app.packageName(), Pinyin.index(app.publisher()));
            int score = Pinyin.matchScore(nIdx, pIdx, app.packageName(), search);
            if (score > 0) matched.add(new Ranked(app, score));
        }
        matched.sort(Comparator.comparingInt(Ranked::score).reversed()
                .thenComparing(r -> r.app().name(), java.text.Collator.getInstance()));
        items.add(Row.heading(UiText.get(R.string.copy_search_results_358, "搜索结果（") + matched.size() + "）"));
        if (matched.isEmpty()) {
            items.add(Row.hero(UiText.get(R.string.copy_no_matching_apps_found_400, "未找到匹配的应用"), UiText.get(R.string.copy_try_chinese_name_full_pinyin_initials_e_g_565, "试试中文名、拼音全拼、首字母缩写（如 wx / zfb）或包名")));
        } else {
            for (var r : matched) items.add(Row.app(r.app()));
        }
    }

    private void homeRows(List<Row> items) {
        int total = snapshot.apps().size();
        if (total == 0) {
            String hint = snapshot.builtInEnabled() ? UiText.get(R.string.copy_you_can_add_sources_in_subscriptions_impo_202, "可在订阅与导入中添加来源")
                    : UiText.get(R.string.copy_you_can_re_enable_the_built_in_subscripti_206, "可重新开启内置订阅，或添加自定义订阅");
            items.add(Row.hero(UiText.get(R.string.copy_no_apps_to_browse_391, "暂无可浏览的应用"), hint, R.drawable.ic_source, this::openSources));
            return;
        }
        var selections = new ArrayList<Catalog.App>();
        for (String pkg : FEATURED) {
            var app = snapshot.apps().get(pkg);
            if (app != null && app.trusted()) selections.add(app);
        }
        if (!selections.isEmpty()) {
            items.add(Row.heading(UiText.get(R.string.copy_editor_s_picks_538, "编辑精选")));
            items.add(Row.group(R.layout.row_shelf, selections.stream()
                    .map(Row::app).collect(java.util.stream.Collectors.toList())));
        }
        items.add(Row.heading(UiText.get(R.string.copy_category_picks_174, "分类推荐")));
        var suggested = categories().stream().sorted(Comparator.<String>comparingLong(this::categoryCount).reversed()
                        .thenComparing(Comparator.naturalOrder())).limit(6)
                .map(this::categoryTile).collect(java.util.stream.Collectors.toList());
        items.add(Row.group(R.layout.row_shelf, suggested));
        items.add(Row.heading(UiText.get(R.string.copy_all_apps_163, "全部应用")));
        if (snapshot.builtInEnabled()) {
            String mode = snapshot.builtInFromRemote() ? UiText.get(R.string.copy_github_live_sync_64, "GitHub 实时同步") : UiText.get(R.string.copy_built_in_local_catalog_406, "本地内置目录");
            items.add(Row.caption(mode + " · " + snapshot.builtInCount() + UiText.get(R.string.copy_apps_23, " 款")
                    + (total > snapshot.builtInCount() ? UiText.get(R.string.copy_currently_9, " · 当前共 ") + total + UiText.get(R.string.copy_apps_23, " 款") : "")));
        }
        snapshot.apps().values().stream().sorted(Comparator.comparing(this::verification).reversed()
                        .thenComparing(Catalog.App::name, java.text.Collator.getInstance()))
                .forEach(app -> items.add(Row.app(app)));
    }

    private Instant verification(Catalog.App app) {
        var checked = snapshot.probe(app);
        Instant catalogTime = app.verifiedAt().isEmpty() ? Instant.EPOCH : Instant.parse(app.verifiedAt());
        if (checked == null || checked.verifiedAt <= catalogTime.toEpochMilli()) return catalogTime;
        return Instant.ofEpochMilli(checked.verifiedAt);
    }

    /** Smart bounded per-page icon prewarming: only current visible page + ~1 page ahead (~20 apps). */
    private void prewarmVisibleWindow() {
        if (isDestroyed() || !remoteIcons() || list == null || gridLayout == null) return;
        int total = rows.getItemCount();
        if (total == 0) return;
        int first = Math.max(0, gridLayout.findFirstVisibleItemPosition());
        int last = gridLayout.findLastVisibleItemPosition();
        if (last < first) last = Math.min(total - 1, first + 10);
        int lookAhead = isTablet() ? 24 : 14;
        int end = Math.min(total - 1, last + lookAhead);
        lastPrewarmStart = first;

        var glide = Glide.with(this);
        for (var target : prewarmTargets) glide.clear(target);
        prewarmTargets.clear();

        var apps = new java.util.LinkedHashMap<String, Catalog.App>();
        for (int i = first; i <= end && apps.size() < 26; i++) {
            Row r = rows.itemAt(i);
            if (r == null) continue;
            if (r.app() != null) {
                apps.putIfAbsent(r.app().packageName(), r.app());
            } else if (!r.children().isEmpty()) {
                for (Row child : r.children()) {
                    if (child.app() != null) apps.putIfAbsent(child.app().packageName(), child.app());
                }
            }
        }
        if (!apps.isEmpty()) {
            prewarmTargets.addAll(IconImages.prewarm(glide, List.copyOf(apps.values()), !Network.online(this)));
        }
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
        String prevKey = scrollKey();
        rememberParent(prevKey);
        categoryOrigin = tab;
        if (tab != R.id.nav_categories) selectCategoryTab(R.id.nav_categories);
        category = value;
        showPage(NO_ANIMATION);
        if (animated()) backPreview.animatePush(prevKey);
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
        return Row.action(categoryName(category), categoryCount(category) + UiText.get(R.string.copy_apps_24, " 款应用"), icon, () -> openCategory(category));
    }

    private void categoryRows(List<Row> items) {
        if (!category.isEmpty()) {
            items.add(Row.caption(categoryCount(category) + UiText.get(R.string.copy_apps_24, " 款应用")));
            snapshot.apps().values().stream().filter(app -> app.category().equals(category))
                    .sorted(Comparator.comparing(Catalog.App::name, java.text.Collator.getInstance()))
                    .forEach(app -> items.add(Row.app(app)));
            return;
        }
        List<String> values = new ArrayList<>(categories());
        int cols = categoryColumnCount();
        for (int index = 0; index < values.size(); index += cols) {
            var group = new ArrayList<Row>(cols);
            for (int c = 0; c < cols && index + c < values.size(); c++) {
                group.add(categoryTile(values.get(index + c)));
            }
            items.add(Row.group(R.layout.row_pair, List.copyOf(group)));
        }
        if (items.isEmpty()) items.add(Row.hero(UiText.get(R.string.copy_no_categories_390, "暂无分类"), UiText.get(R.string.copy_browsable_categories_will_appear_after_ca_493, "目录更新后会显示可浏览分类")));
    }

    private void installedRows(List<Row> items) {
        if (deviceRows == null) {
            items.add(Row.caption(UiText.get(R.string.copy_reading_installed_apps_459, "正在读取已安装应用…")));
            return;
        }
        int userCount = 0, sysCount = 0;
        for (Row r : deviceRows) {
            if (r.device().system()) sysCount++;
            else userCount++;
        }
        var filterChips = List.of(
                Row.chip(UiText.get(R.string.copy_user_apps_488, "用户应用 (") + userCount + ")", installedFilter == InstalledFilter.USER, () -> {
                    installedFilter = InstalledFilter.USER;
                    render();
                }),
                Row.chip(UiText.get(R.string.copy_system_app_526, "系统应用 (") + sysCount + ")", installedFilter == InstalledFilter.SYSTEM, () -> {
                    installedFilter = InstalledFilter.SYSTEM;
                    render();
                }),
                Row.chip(UiText.get(R.string.copy_all_161, "全部 (") + deviceRows.size() + ")", installedFilter == InstalledFilter.ALL, () -> {
                    installedFilter = InstalledFilter.ALL;
                    render();
                })
        );
        items.add(Row.group(R.layout.row_chips, filterChips));
        if (installedFilter == InstalledFilter.SYSTEM) {
            items.add(Row.caption(management.hasRoot()
                    ? UiText.get(R.string.copy_root_detected_a_risk_warning_will_be_show_290, "已检测到 Root：卸载系统应用前每次均会进行风险提醒")
                    : UiText.get(R.string.copy_root_not_detected_system_apps_can_only_be_401, "未检测到 Root：仅支持查看系统应用，不可卸载")));
        }
        int added = 0;
        for (Row r : deviceRows) {
            boolean sys = r.device().system();
            if (installedFilter == InstalledFilter.USER && sys) continue;
            if (installedFilter == InstalledFilter.SYSTEM && !sys) continue;
            items.add(r);
            added++;
        }
        if (added == 0) items.add(Row.caption(UiText.get(R.string.copy_no_apps_match_the_current_filter_332, "当前筛选下暂无应用")));
    }

    private static boolean isSystemPackage(PackageInfo info) {
        return info != null && info.applicationInfo != null
                && (info.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
    }

    private void loadInstalled() {
        io.execute(() -> {
            var pm = getPackageManager();
            var installed = new ArrayList<Row>();
            for (PackageInfo info : pm.getInstalledPackages(0)) {
                if (info.applicationInfo == null) continue;
                boolean sys = isSystemPackage(info);
                String label = info.applicationInfo.loadLabel(pm).toString();
                String summary = (sys ? UiText.get(R.string.copy_system_app_527, "系统应用 · ") : "") + info.packageName
                        + (info.versionName == null ? "" : " · " + info.versionName);
                installed.add(Row.device(label, summary, info, pm.getLaunchIntentForPackage(info.packageName), sys));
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
            toast(UiText.get(R.string.copy_system_does_not_provide_a_details_page_fo_533, "系统未提供此应用的详情页"));
        }
    }

    private void showInstalledActions(Row row) {
        var dev = row.device();
        var options = new ArrayList<String>();
        var actions = new ArrayList<Runnable>();
        if (dev.launch() != null) {
            options.add(UiText.get(R.string.copy_open_app_337, "打开应用"));
            actions.add(() -> {
                try { startActivity(dev.launch()); }
                catch (RuntimeException error) { toast(UiText.get(R.string.copy_unable_to_open_app_right_now_314, "应用暂时无法打开")); }
            });
        }
        var inCatalog = snapshot.apps().get(dev.info().packageName);
        if (inCatalog != null) {
            options.add(UiText.get(R.string.copy_view_details_in_store_220, "在商店中查看详情"));
            actions.add(() -> detail(inCatalog, null, null));
        }
        boolean canUninstall = !dev.system() || management.hasRoot();
        if (canUninstall) {
            options.add(dev.system() ? UiText.get(R.string.copy_uninstall_system_app_root_194, "卸载系统应用（Root）") : UiText.get(R.string.copy_uninstall_app_192, "卸载应用"));
            actions.add(() -> management.uninstallApp(dev.info().packageName, row.title(), dev.system(), () -> {
                loadInstalled();
                refreshOpenDetail();
                render();
            }));
        }
        options.add(UiText.get(R.string.copy_system_app_info_529, "系统应用信息"));
        actions.add(() -> openDeviceInfo(dev.info()));
        new MaterialAlertDialogBuilder(this)
                .setTitle(row.title())
                .setItems(options.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).show();
    }

    void unknownSources() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException error) {
            toast(UiText.get(R.string.copy_system_does_not_provide_an_install_source_531, "系统未提供安装来源授权页面"));
        }
    }

    boolean authorizeInstall(Runnable beforeSettings) {
        var mode = PrivilegedInstall.mode(store);
        if (mode == PrivilegedInstall.Mode.SHIZUKU && !PrivilegedInstall.shizukuGranted()) {
            new MaterialAlertDialogBuilder(this).setTitle(UiText.get(R.string.copy_shizuku_authorization_unavailable_79, "Shizuku 授权不可用"))
                    .setMessage(UiText.get(R.string.copy_start_shizuku_and_grant_permission_to_sou_574, "请启动 Shizuku 并授予 SourceStore 权限，或切回系统安装。"))
                    .setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).setNeutralButton(UiText.get(R.string.copy_request_permission_576, "请求授权"), (d, w) -> management.requestShizuku())
                    .setPositiveButton(UiText.get(R.string.copy_switch_back_to_system_installer_175, "切回系统安装"), (d, w) -> management.choose(PrivilegedInstall.Mode.SYSTEM)).show();
            return false;
        }
        if (mode != PrivilegedInstall.Mode.SYSTEM || getPackageManager().canRequestPackageInstalls()) return true;
        new MaterialAlertDialogBuilder(this).setTitle(UiText.get(R.string.copy_install_source_permission_required_598, "需要安装来源授权"))
                .setMessage(UiText.get(R.string.copy_allow_sourcestore_to_install_unknown_apps_575, "请在系统设置中允许 SourceStore 安装未知应用，返回后即可继续。"))
                .setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null).setPositiveButton(UiText.get(R.string.copy_go_to_settings_185, "前往设置"), (d, w) -> {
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
        var task = downloads.of(app.packageName());
        if (task != null) {
            return switch (task.phase()) {
                case TRANSFERRING -> task.progress() >= 0 ? task.progress() + "%" : UiText.get(R.string.copy_downloading_135, "下载中");
                case VERIFYING -> UiText.get(R.string.copy_verifying_signature_606, "验签中");
                case QUEUED -> UiText.get(R.string.copy_queued_354, "排队中");
                case READY, CANCELLED -> UiText.get(R.string.copy_pending_install_334, "待安装");
                case INSTALLING -> UiText.get(R.string.copy_installing_229, "安装中");
                case FAILED -> task.hasLocalApk() ? UiText.get(R.string.copy_pending_install_334, "待安装") : UiText.get(R.string.copy_retry_594, "重试");
                default -> fallbackState(app, info);
            };
        }
        return fallbackState(app, info);
    }

    private String fallbackState(Catalog.App app, PackageInfo info) {
        var effective = StoreRepository.withVersionFloor(app, snapshot.probe(app));
        if (info != null && Apks.code(info) < effective.versionCode() && effective.trusted() && !tracked(app)) return UiText.get(R.string.copy_update_393, "更新");
        if (info != null && getPackageManager().getLaunchIntentForPackage(app.packageName()) != null) return UiText.get(R.string.copy_open_336, "打开");
        if (tracked(app)) return UiText.get(R.string.copy_view_432, "查看");
        if (!app.trusted()) return UiText.get(R.string.copy_verify_436, "核对");
        return info == null ? UiText.get(R.string.copy_install_227, "安装") : UiText.get(R.string.copy_check_439, "检查");
    }

    private void primary(Catalog.App app, View originCard, View originIcon) {
        var task = downloads.of(app.packageName());
        if (task != null) {
            if (task.canInstallNow()) {
                if (authorizeInstall(null)) downloads.enqueueInstall(app.packageName());
            } else if (task.phase() == DownloadTasks.Phase.FAILED && !task.hasLocalApk()) {
                startDownload(app);
            } else {
                openDownloads();
            }
            return;
        }
        String action = state(app);
        if (UiText.get(R.string.copy_open_336, "打开").equals(action)) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(app.packageName());
            if (launch != null) {
                try { startActivity(launch); } catch (RuntimeException error) { toast(UiText.get(R.string.copy_unable_to_open_app_right_now_314, "应用暂时无法打开")); }
            }
        } else if (!app.trusted() || tracked(app) || UiText.get(R.string.copy_check_439, "检查").equals(action)) {
            detail(app, originCard, originIcon);
        } else {
            startDownload(app);
        }
    }

    private void cancelPreviewFetch() {
        if (previewTransfer != null) {
            previewTransfer.cancel();
            previewTransfer = null;
        }
    }

    private void detail(Catalog.App app, View originCard, View originIcon) {
        closeKeyboard();
        backPreview.flushPending();
        cancelPreviewFetch();
        openDetailApp = app;
        detailPackage = app.packageName();

        View view = getLayoutInflater().inflate(R.layout.app_detail, findViewById(R.id.detail_layer), false);
        View content = view.findViewById(R.id.detail_content);
        if (isTablet()) {
            var lp = content.getLayoutParams();
            lp.width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(820));
            content.setLayoutParams(lp);
        }
        ImageView picture = view.findViewById(R.id.detail_icon);
        var packageInfo = Apks.installed(this, app.packageName(), 0);
        IconImages.show(picture, app, packageInfo, remoteIcons(), originIcon instanceof ImageView image ? image : null);
        ((TextView) view.findViewById(R.id.detail_name)).setText(app.name());
        ((TextView) view.findViewById(R.id.detail_publisher)).setText(app.publisher());

        bindDetailDynamicState(view, app);
        loadDetailPreview(view, app);

        view.findViewById(R.id.detail_close).setOnClickListener(button -> details.dismiss(true));
        details.show(app.name(), view, picture, originCard, originIcon);
    }

    private void refreshOpenDetail() {
        if (!details.showing() || openDetailApp == null) return;
        View view = details.currentView();
        if (view == null) return;
        Catalog.App latest = snapshot.apps().get(openDetailApp.packageName());
        if (latest != null) openDetailApp = latest;
        bindDetailDynamicState(view, openDetailApp);
    }

    /** Binds Google Play Store style action bar, live download state, and metadata onto the open detail view. */
    private void bindDetailDynamicState(View view, Catalog.App app) {
        var packageInfo = Apks.installed(this, app.packageName(), 0);
        boolean installed = packageInfo != null;
        boolean sysApp = isSystemPackage(packageInfo);
        var probe = snapshot.probe(app);
        var current = StoreRepository.withVersionFloor(app, probe);
        boolean hasUpdate = installed && app.trusted() && !tracked(app)
                && Apks.code(packageInfo) < current.versionCode();
        var task = downloads.of(app.packageName());

        String installedText = !installed ? UiText.get(R.string.copy_not_installed_399, "未安装")
                : (sysApp ? UiText.get(R.string.copy_system_app_installed_528, "系统应用 · 已安装 ") : UiText.get(R.string.copy_installed_280, "已安装 "))
                + (packageInfo.versionName == null ? "" : packageInfo.versionName + "（" + Apks.code(packageInfo) + "）");
        Instant verified = verification(app);
        String version = current.versionCode() == 0 ? UiText.get(R.string.copy_pending_verification_335, "待验证") : current.versionName() + "（" + current.versionCode() + "）";
        String text = categoryName(app.category()) + "  ·  " + sourceName(app.sourceType())
                + UiText.get(R.string.copy_catalog_version_112, "\n目录版本  ") + version
                + UiText.get(R.string.copy_last_verified_106, "\n最近验证  ") + (verified.equals(Instant.EPOCH) ? UiText.get(R.string.copy_none_389, "暂无") : when(verified.toEpochMilli()))
                + UiText.get(R.string.copy_local_status_107, "\n本机状态  ") + installedText;
        if (probe != null && probe.checkedAt != 0) {
            text += UiText.get(R.string.copy_last_checked_105, "\n最近检查  ") + when(probe.checkedAt);
            if (!probe.releaseLabel.isEmpty() && app.sourceType().equals("github")) text += UiText.get(R.string.copy_release_tag_95, "\n发布标签  ") + probe.releaseLabel;
            if (!probe.error.isEmpty()) text += UiText.get(R.string.copy_source_temporarily_unavailable_kept_avail_110, "\n来源暂不可用，已保留可用版本 · ") + probe.error;
        }
        if (tracked(app)) text += UiText.get(R.string.copy_update_policy_track_version_only_100, "\n更新策略  仅跟踪版本");
        ((TextView) view.findViewById(R.id.detail_meta)).setText(text);

        TextView evidence = view.findViewById(R.id.detail_evidence_text);
        String evidenceText = UiText.get(R.string.copy_package_name_187, "包名  ") + app.packageName() + UiText.get(R.string.copy_source_url_109, "\n来源地址  ") + app.sourceUrl()
                + UiText.get(R.string.copy_icon_source_97, "\n图标来源  ") + IconImages.attribution(this, app, remoteIcons());
        if (!app.validUntil().isEmpty()) evidenceText += UiText.get(R.string.copy_evidence_valid_until_115, "\n证据有效至  ") + when(Instant.parse(app.validUntil()).toEpochMilli());
        evidenceText += app.trusted() ? UiText.get(R.string.copy_signing_certificate_sha_256_114, "\n签名证书 SHA-256\n") + String.join("\n", app.certificates()) : UiText.get(R.string.copy_signing_certificate_sha_256_not_configure_99, "\n尚未配置签名证书 SHA-256");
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
            toggleEvidence.setText(expand ? UiText.get(R.string.copy_collapse_source_signature_365, "收起来源与签名") : getString(R.string.source_evidence));
        });

        MaterialSwitch auto = view.findViewById(R.id.auto_app);
        auto.setOnCheckedChangeListener(null);
        auto.setVisibility(app.trusted() && !tracked(app) ? View.VISIBLE : View.GONE);
        auto.setChecked(store.selected(app));
        auto.setOnCheckedChangeListener((button, checked) -> store.select(app, checked));

        MaterialButton primary = view.findViewById(R.id.detail_primary);
        MaterialButton secondary = view.findViewById(R.id.detail_secondary);
        MaterialButton topCheck = view.findViewById(R.id.detail_check);

        // Google Play Store style action buttons
        if (tracked(app)) {
            secondary.setVisibility(View.GONE);
            topCheck.setVisibility(View.GONE);
            primary.setText(UiText.get(R.string.copy_check_source_443, "检查来源"));
            primary.setOnClickListener(v -> checkSource(app));
        } else if (!app.trusted()) {
            secondary.setVisibility(View.GONE);
            topCheck.setVisibility(View.GONE);
            primary.setText(UiText.get(R.string.copy_verify_channel_fingerprint_438, "核对渠道指纹"));
            primary.setOnClickListener(v -> management.pin(app));
        } else if (task != null && (task.running() || task.canInstallNow()
                || task.phase() == DownloadTasks.Phase.QUEUED || task.phase() == DownloadTasks.Phase.INSTALLING)) {
            topCheck.setVisibility(View.GONE);
            if (task.canInstallNow()) {
                secondary.setVisibility(View.VISIBLE);
                secondary.setText(UiText.get(R.string.copy_delete_package_177, "删除安装包"));
                secondary.setOnClickListener(v -> downloads.cancel(app.packageName()));
                primary.setText(task.phase() == DownloadTasks.Phase.CANCELLED ? UiText.get(R.string.copy_reinstall_592, "重新安装") : UiText.get(R.string.copy_install_now_510, "立即安装"));
                primary.setOnClickListener(v -> {
                    if (authorizeInstall(null)) downloads.enqueueInstall(app.packageName());
                });
            } else if (task.phase() == DownloadTasks.Phase.QUEUED) {
                secondary.setVisibility(View.VISIBLE);
                secondary.setText(UiText.get(R.string.copy_cancel_199, "取消"));
                secondary.setOnClickListener(v -> downloads.cancel(app.packageName()));
                primary.setText(UiText.get(R.string.copy_queued_for_install_355, "排队安装中…"));
                primary.setOnClickListener(v -> {
                    details.dismiss(false);
                    openDownloads();
                });
            } else if (task.phase() == DownloadTasks.Phase.INSTALLING) {
                secondary.setVisibility(View.GONE);
                primary.setText(UiText.get(R.string.copy_installing_450, "正在安装…"));
                primary.setOnClickListener(null);
            } else {
                secondary.setVisibility(View.VISIBLE);
                secondary.setText(UiText.get(R.string.copy_cancel_download_200, "取消下载"));
                secondary.setOnClickListener(v -> downloads.cancel(app.packageName()));
                String pct = task.progress() >= 0 ? " " + task.progress() + "%" : "";
                String spd = task.speed().isEmpty() ? "" : " · " + task.speed();
                primary.setText(task.phase() == DownloadTasks.Phase.VERIFYING ? UiText.get(R.string.copy_verifying_signature_607, "验签中…")
                        : UiText.get(R.string.copy_downloading_135, "下载中") + pct + spd);
                primary.setOnClickListener(v -> {
                    details.dismiss(false);
                    openDownloads();
                });
            }
        } else if (installed) {
            boolean canUninstall = !sysApp || management.hasRoot();
            if (canUninstall) {
                secondary.setVisibility(View.VISIBLE);
                secondary.setText(sysApp ? UiText.get(R.string.copy_uninstall_root_195, "卸载（Root）") : UiText.get(R.string.copy_uninstall_190, "卸载"));
                secondary.setOnClickListener(v -> management.uninstallApp(app.packageName(), app.name(), sysApp, () -> {
                    refreshOpenDetail();
                    render();
                }));
            } else {
                secondary.setVisibility(View.VISIBLE);
                secondary.setText(UiText.get(R.string.copy_check_for_updates_442, "检查更新"));
                secondary.setOnClickListener(v -> checkSource(app));
            }

            Intent launch = getPackageManager().getLaunchIntentForPackage(app.packageName());
            if (hasUpdate) {
                primary.setText(UiText.get(R.string.copy_update_393, "更新"));
                primary.setOnClickListener(v -> startDownload(app));
                topCheck.setVisibility(launch != null ? View.VISIBLE : View.GONE);
                if (launch != null) {
                    topCheck.setText(UiText.get(R.string.copy_open_336, "打开"));
                    topCheck.setOnClickListener(v -> {
                        try { startActivity(launch); } catch (RuntimeException error) { toast(UiText.get(R.string.copy_unable_to_open_app_right_now_314, "应用暂时无法打开")); }
                    });
                }
            } else {
                topCheck.setVisibility(canUninstall ? View.VISIBLE : View.GONE);
                topCheck.setText(UiText.get(R.string.copy_check_for_updates_442, "检查更新"));
                topCheck.setOnClickListener(v -> checkSource(app));
                if (launch != null) {
                    primary.setText(UiText.get(R.string.copy_open_336, "打开"));
                    primary.setOnClickListener(v -> {
                        try { startActivity(launch); } catch (RuntimeException error) { toast(UiText.get(R.string.copy_unable_to_open_app_right_now_314, "应用暂时无法打开")); }
                    });
                } else {
                    primary.setText(UiText.get(R.string.copy_reinstall_592, "重新安装"));
                    primary.setOnClickListener(v -> startDownload(app));
                }
            }
        } else {
            topCheck.setVisibility(View.GONE);
            secondary.setVisibility(View.GONE);
            primary.setText(UiText.get(R.string.copy_install_227, "安装"));
            primary.setOnClickListener(v -> startDownload(app));
        }
    }

    private void loadDetailPreview(View view, Catalog.App app) {
        if (!remoteIcons()) return;
        String cacheKey = StoreRepository.key(app);
        var cached = previewCache.get(cacheKey);
        if (cached != null) {
            applyDetailPreview(view, cached);
            return;
        }
        if (!Network.online(this)) return;
        if (!"tencent".equals(app.sourceType()) && !"vivo".equals(app.sourceType())) return;
        fillScreenshotStrip(view, java.util.Collections.nCopies(3, ""), List.of());
        var token = new Network.Transfer(null);
        previewTransfer = token;
        operations.execute(() -> {
            try {
                var loaded = Sources.preview(app, token);
                if (loaded != null) previewCache.put(cacheKey, loaded);
                runOnUiThread(() -> {
                    if (isDestroyed() || token.cancelled() || openDetailApp == null
                            || !openDetailApp.packageName().equals(app.packageName())
                            || details.currentView() != view) return;
                    details.updateContent(view, () -> applyDetailPreview(view, loaded));
                });
            } catch (IOException | RuntimeException ignored) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && !token.cancelled() && details.currentView() == view) {
                        details.updateContent(view, () -> fillScreenshotStrip(view, List.of(), List.of()));
                    }
                });
            }
        });
    }

    private void applyDetailPreview(View view, Sources.AppPreview preview) {
        if (preview == null) {
            fillScreenshotStrip(view, List.of(), List.of());
            return;
        }
        ViewGroup content = view.findViewById(R.id.detail_content);
        var fullUrls = new ArrayList<String>(preview.thumbs().size());
        for (int i = 0; i < preview.thumbs().size(); i++) {
            fullUrls.add(i < preview.fullImages().size() ? preview.fullImages().get(i) : preview.thumbs().get(i));
        }
        fillScreenshotStrip(view, preview.thumbs(), fullUrls);

        View descCard = view.findViewById(R.id.detail_desc_card);
        TextView descView = view.findViewById(R.id.detail_desc);
        MaterialButton descToggle = view.findViewById(R.id.detail_desc_toggle);
        if (!preview.description().isEmpty()) {
            descView.setText(preview.description());
            descCard.setVisibility(View.VISIBLE);
            boolean longText = preview.description().length() > 90 || preview.description().contains("\n");
            descToggle.setVisibility(longText ? View.VISIBLE : View.GONE);
            descToggle.setOnClickListener(v -> {
                if (animated()) TransitionManager.beginDelayedTransition(content, new AutoTransition().setDuration(200));
                boolean collapsed = descView.getMaxLines() <= 4;
                descView.setMaxLines(collapsed ? Integer.MAX_VALUE : 4);
                descToggle.setText(collapsed ? UiText.get(R.string.copy_collapse_description_366, "收起简介") : UiText.get(R.string.copy_expand_all_267, "展开全部"));
            });
        }
    }

    private void fillScreenshotStrip(View detail, List<String> urls, List<String> fullUrls) {
        View section = detail.findViewById(R.id.detail_screenshots_section);
        LinearLayout strip = detail.findViewById(R.id.detail_screenshots);
        strip.removeAllViews();
        section.setVisibility(urls.isEmpty() ? View.GONE : View.VISIBLE);
        if (urls.isEmpty()) return;

        int width = dp(isTablet() ? 164 : 130);
        int height = dp(isTablet() ? 290 : 230);
        int corner = dp(16);
        ViewOutlineProvider outline = new ViewOutlineProvider() {
            @Override public void getOutline(View thumbnail, Outline shape) {
                shape.setRoundRect(0, 0, thumbnail.getWidth(), thumbnail.getHeight(), corner);
            }
        };
        for (int i = 0; i < urls.size(); i++) {
            int index = i;
            var thumbnail = new ImageView(this);
            var layout = new LinearLayout.LayoutParams(width, height);
            if (i < urls.size() - 1) layout.setMarginEnd(dp(10));
            thumbnail.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumbnail.setBackgroundColor(MaterialColors.getColor(thumbnail,
                    com.google.android.material.R.attr.colorSurfaceContainerHigh));
            thumbnail.setOutlineProvider(outline);
            thumbnail.setClipToOutline(true);
            strip.addView(thumbnail, layout);
            if (urls.get(i).isEmpty()) continue;
            thumbnail.setContentDescription(UiText.get(R.string.copy_app_screenshots_312, "应用截图 ") + (i + 1));
            thumbnail.setOnClickListener(v -> {
                if (thumbnail.getDrawable() == null) return;
                ScreenshotViewer.show(this, fullUrls, index, isTablet(),
                        position -> strip.getChildAt(position) instanceof ImageView shot ? shot : null);
            });
            Glide.with(thumbnail).load(urls.get(i)).override(width, height).dontAnimate().disallowHardwareConfig().into(thumbnail);
        }
    }

    private static String sourceName(String source) {
        return switch (source) {
            case "tencent" -> UiText.get(R.string.copy_tencent_app_store_300, "应用宝");
            case "vivo" -> UiText.get(R.string.copy_vivo_app_store_126, "vivo 应用商店");
            case "vivo-website" -> UiText.get(R.string.copy_vivo_official_website_124, "vivo 官网");
            case "github" -> "GitHub Releases";
            default -> UiText.get(R.string.copy_official_direct_link_254, "官方直链");
        };
    }

    private void checkSource(Catalog.App app) {
        if (tracked(app)) {
            if (!requireOnline(() -> checkSource(app))) return;
            transfer(app.name(), UiText.get(R.string.copy_checking_source_457, "正在检查来源"), token -> Sources.resolve(app, token), resolved -> {
                String label = resolved.label().isEmpty() ? UiText.get(R.string.copy_link_resolved_596, "链接已解析") : resolved.label();
                toast(UiText.get(R.string.copy_source_available_421, "来源可用 · ") + label);
            }, null, () -> checkSource(app), true);
            return;
        }
        var installed = Apks.installed(this, app.packageName(), 0);
        if (installed == null) return;
        var verified = StoreRepository.withVersionFloor(app, snapshot.probe(app));
        long installedCode = Apks.code(installed);
        if (verified.versionCode() > installedCode) {
            offerSourceUpdate(app, verified.versionName(), verified.versionCode());
            return;
        }
        if (!"tencent".equals(app.sourceType()) && !"vivo".equals(app.sourceType())) {
            toast(getString(R.string.source_version_unavailable));
            return;
        }
        if (!requireOnline(() -> checkSource(app))) return;
        transfer(app.name(), getString(R.string.copy_checking_source_457), token ->
                "tencent".equals(app.sourceType()) ? Sources.tencentMetadata(app, token)
                        : Sources.vivoMetadata(app, token), metadata -> {
            var current = Apks.installed(this, app.packageName(), 0);
            if (current == null) return;
            if (metadata.versionCode() > Apks.code(current)) {
                offerSourceUpdate(app, metadata.versionName(), metadata.versionCode());
            } else {
                toast(getString(R.string.source_version_current));
            }
        }, null, () -> checkSource(app), true);
    }

    private void offerSourceUpdate(Catalog.App app, String name, long code) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.source_update_available))
                .setMessage(getString(R.string.source_update_version, name.isEmpty() ? Long.toString(code) : name))
                .setNegativeButton(R.string.copy_cancel_199, null)
                .setPositiveButton(R.string.copy_download_update_now_508, (dialog, which) -> {
                    var installed = Apks.installed(this, app.packageName(), 0);
                    if (installed == null || Apks.code(installed) < code) startDownload(app);
                    else toast(getString(R.string.source_version_current));
                }).show();
    }

    private void startDownload(Catalog.App app) {
        enqueueDownload(app, true);
    }

    private void enqueueDownload(Catalog.App app, boolean install) {
        if (!requireOnline(() -> enqueueDownload(app, install))) return;
        if (install && downloads.autoInstallEnabled()
                && PrivilegedInstall.mode(store) == PrivilegedInstall.Mode.SYSTEM
                && !getPackageManager().canRequestPackageInstalls()) {
            // Still allow downloading immediately; user can authorize unknown sources when installing.
        }
        if (!downloads.start(app, install)) {
            openDownloads();
            toast(app.name() + UiText.get(R.string.copy_is_already_in_the_download_and_install_li_19, " 已在下载与安装列表中"));
        }
    }

    private void onDownloadChanged() {
        renderDownloadBadge();
        refreshOpenDetail();
        var present = new HashMap<String, DownloadTasks.State>();
        for (var task : downloads.all()) present.put(task.app().packageName(), task);
        var changed = new java.util.HashSet<>(visibleDownloads.keySet());
        changed.addAll(present.keySet());
        changed.removeIf(key -> java.util.Objects.equals(visibleDownloads.get(key), present.get(key)));
        visibleDownloads = present;
        if (page == Page.DOWNLOADS) {
            int count = downloads.count();
            if (count != lastDownloadTaskCount) {
                lastDownloadTaskCount = count;
                management.loadHistory();
                render();
            } else {
                // Smooth in-place progress/speed update without resetting scroll or interrupting clicks.
                refreshVisibleDownloads(changed);
            }
        } else if (!details.showing() && page == Page.BROWSE && tab != R.id.nav_manage) {
            refreshVisibleDownloads(changed);
        } else if (!details.showing() && page == Page.BROWSE && tab == R.id.nav_manage) {
            int count = downloads.count();
            if (count != lastDownloadTaskCount) {
                lastDownloadTaskCount = count;
                render();
            }
        }
    }

    private void refreshVisibleDownloads(java.util.Set<String> changed) {
        if (changed.isEmpty()) return;
        for (int index = 0; index < list.getChildCount(); index++) {
            int position = list.getChildAdapterPosition(list.getChildAt(index));
            Row row = rows.itemAt(position);
            if (row == null) continue;
            boolean affected = row.app() != null && changed.contains(row.app().packageName())
                    || row.children().stream().anyMatch(item -> item.app() != null && changed.contains(item.app().packageName()));
            if (affected) rows.notifyItemChanged(position, "download");
        }
    }

    private void renderDownloadBadge() {
        if (downloadWrap == null || downloadBadge == null) return;
        downloadWrap.setVisibility(page == Page.DOWNLOADS ? View.GONE : View.VISIBLE);
        int count = downloads.count();
        if (count > 0 && page != Page.DOWNLOADS) {
            downloadBadge.setText(count > 9 ? "9+" : Integer.toString(count));
            downloadBadge.setVisibility(View.VISIBLE);
        } else {
            downloadBadge.setVisibility(View.GONE);
        }
    }

    private static void bindProgressIndicator(LinearProgressIndicator bar, boolean visible, int progress) {
        if (!visible) {
            bar.setVisibility(View.GONE);
            return;
        }
        boolean indeterminate = progress < 0;
        if (bar.isIndeterminate() != indeterminate) {
            bar.setVisibility(View.GONE);
            bar.setIndeterminate(indeterminate);
        }
        bar.setVisibility(View.VISIBLE);
        if (progress >= 0) bar.setProgressCompat(progress, true);
    }

    private void downloadRows(List<Row> items) {
        var all = downloads.all();
        lastDownloadTaskCount = all.size();
        items.add(Row.heading(UiText.get(R.string.copy_downloading_pending_install_445, "正在下载 / 待安装")));
        if (all.isEmpty()) {
            items.add(Row.caption(UiText.get(R.string.copy_no_active_or_pending_install_tasks_330, "当前暂无进行中或待安装的任务")));
        } else {
            if (all.size() > 1) {
                items.add(Row.action(UiText.get(R.string.copy_cancel_all_delete_pending_packages_162, "全部取消 / 删除待装包"), UiText.get(R.string.copy_total_326, "当前共 ") + all.size() + UiText.get(R.string.copy_tasks_15, " 个任务"),
                        R.drawable.ic_download, downloads::cancelAll));
            }
            for (var task : all) items.add(Row.download(task));
        }
        items.add(Row.heading(UiText.get(R.string.copy_completed_282, "已完成")));
        management.historyRows(items);
    }

    private static String downloadActionName(DownloadTasks.State task) {
        return switch (task.phase()) {
            case READY -> UiText.get(R.string.copy_install_227, "安装");
            case CANCELLED -> UiText.get(R.string.copy_reinstall_592, "重新安装");
            case FAILED -> task.hasLocalApk() ? UiText.get(R.string.copy_reinstall_592, "重新安装") : UiText.get(R.string.copy_retry_594, "重试");
            case CHECKED -> UiText.get(R.string.copy_done_253, "完成");
            case INSTALLING -> UiText.get(R.string.copy_installing_229, "安装中");
            default -> UiText.get(R.string.copy_cancel_199, "取消");
        };
    }

    private void performDownloadAction(DownloadTasks.State task) {
        var actual = downloads.of(task.app().packageName());
        if (actual == null || task.phase() != actual.phase()) return;
        switch (task.phase()) {
            case READY, CANCELLED -> {
                if (authorizeInstall(null)) downloads.enqueueInstall(task.app().packageName());
            }
            case FAILED -> {
                if (task.hasLocalApk()) {
                    if (authorizeInstall(null)) downloads.enqueueInstall(task.app().packageName());
                } else {
                    enqueueDownload(task.app(), task.install());
                }
            }
            case INSTALLING -> { }
            default -> downloads.cancel(task.app().packageName());
        }
    }

    boolean requireOnline(Runnable retry) {
        if (Network.online(this)) return true;
        new MaterialAlertDialogBuilder(this).setTitle(UiText.get(R.string.copy_this_action_requires_an_internet_connecti_469, "此操作需要联网"))
                .setMessage(UiText.get(R.string.copy_you_can_continue_browsing_the_locally_cac_205, "可继续离线浏览本地缓存目录。联网后重试。"))
                .setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).setPositiveButton(UiText.get(R.string.copy_retry_594, "重试"), (d, w) -> retry.run()).show();
        return false;
    }

    @FunctionalInterface interface Task<T> { T run(Network.Transfer transfer) throws Exception; }

    boolean busy() { return active != null; }

    <T> void transfer(String title, String initial, Task<T> task, Consumer<T> complete, Consumer<T> discard,
                      Runnable retry, boolean cancellable) {
        transfer(title, initial, task, complete, discard, retry, cancellable, null);
    }

    <T> void transfer(String title, String initial, Task<T> task, Consumer<T> complete, Consumer<T> discard,
                      Runnable retry, boolean cancellable, java.util.function.Predicate<Exception> customError) {
        if (active != null) { toast(UiText.get(R.string.copy_a_local_check_or_submission_task_is_alrea_289, "已有本地检查或提交任务正在进行")); return; }
        View view = getLayoutInflater().inflate(R.layout.download_progress, null);
        LinearProgressIndicator bar = view.findViewById(R.id.progress);
        TextView status = view.findViewById(R.id.progress_text);
        status.setText(initial);
        bar.setIndeterminate(true);
        final long[] sample = {0L, 0L};
        final double[] bps = {0d};
        var token = new Network.Transfer((done, total) -> {
            long now = android.os.SystemClock.elapsedRealtime();
            if (sample[0] == 0) {
                sample[0] = now;
                sample[1] = done;
            } else if (now - sample[0] >= 300) {
                double instant = Math.max(0, done - sample[1]) * 1000.0 / (now - sample[0]);
                bps[0] = bps[0] <= 0 ? instant : bps[0] * 0.6 + instant * 0.4;
                sample[0] = now;
                sample[1] = done;
            }
            String spd = DownloadTasks.formatSpeed(bps[0]);
            runOnUiThread(() -> {
                if (!view.isShown()) return;
                bar.setIndeterminate(total <= 0);
                if (total > 0) bar.setProgressCompat((int) (100 * done / total), true);
                if (total > 0 && done == total) {
                    status.setText(UiText.get(R.string.copy_verifying_package_467, "正在验证安装包…"));
                } else {
                    String size = total > 0
                            ? String.format(Locale.getDefault(), "%.1f / %.1f MB", done / 1048576.0, total / 1048576.0)
                            : String.format(Locale.getDefault(), UiText.get(R.string.copy_read_1f_mb_292, "已读取 %.1f MB"), done / 1048576.0);
                    status.setText(spd.isEmpty() ? size : spd + " · " + size);
                }
            });
        });
        active = token;
        var dialog = new MaterialAlertDialogBuilder(this).setTitle(title).setView(view).setCancelable(false);
        if (cancellable) dialog.setNegativeButton(UiText.get(R.string.copy_cancel_199, "取消"), null);
        var shown = dialog.show();
        if (cancellable) shown.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener(button -> {
            if (token.cancel()) {
                if (active == token) active = null;
                shown.dismiss();
            } else {
                button.setEnabled(false);
                status.setText(UiText.get(R.string.copy_submitting_to_system_installer_you_can_ca_453, "正在提交系统安装服务，可在系统确认界面取消"));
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
                } else if (customError == null || !customError.test(error)) {
                    showError(title, error, retry);
                }
            });
        });
    }

    void showError(String title, Exception error, Runnable retry) {
        if (isDestroyed()) return;
        var builder = new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message(error));
        if (retry == null) builder.setPositiveButton(UiText.get(R.string.copy_close_167, "关闭"), null);
        else builder.setNegativeButton(UiText.get(R.string.copy_close_167, "关闭"), null).setPositiveButton(UiText.get(R.string.copy_retry_594, "重试"), (d, w) -> retry.run());
        builder.show();
    }

    void showList(String title, List<String> content, String empty) {
        var builder = new MaterialAlertDialogBuilder(this).setTitle(title).setPositiveButton(UiText.get(R.string.copy_close_167, "关闭"), null);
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
               List<Row> children, Toggle toggle, Device device, DownloadTasks.State download, boolean selected) {
        record Toggle(boolean value, Consumer<Boolean> change) {}
        record Device(PackageInfo info, Intent launch, boolean system) {}
        static Row heading(String title) { return new Row(R.layout.row_section, title, "", 0, null, null, List.of(), null, null, null, false); }
        static Row caption(String text) { return new Row(R.layout.row_caption, text, "", 0, null, null, List.of(), null, null, null, false); }
        static Row hero(String title, String body) { return hero(title, body, R.drawable.ic_store, null); }
        static Row hero(String title, String body, int icon, Runnable action) {
            return new Row(R.layout.row_hero, title, body, icon, action, null, List.of(), null, null, null, false);
        }
        static Row action(String title, String body, int icon, Runnable action) {
            return new Row(R.layout.row_action, title, body, icon, action, null, List.of(), null, null, null, false);
        }
        static Row toggle(String title, String body, int icon, boolean value, Consumer<Boolean> change) {
            return new Row(R.layout.row_action, title, body, icon, null, null, List.of(), new Toggle(value, change), null, null, false);
        }
        static Row app(Catalog.App app) {
            return new Row(R.layout.row_app, app.name(), categoryName(app.category()), 0, null, app, List.of(), null, null, null, false);
        }
        static Row group(int layout, List<Row> children) {
            return new Row(layout, "", "", 0, null, null, children, null, null, null, false);
        }
        static Row chip(String title, boolean selected, Runnable action) {
            return new Row(R.layout.row_chips, title, "", 0, action, null, List.of(), null, null, null, selected);
        }
        static Row device(String name, String summary, PackageInfo info, Intent launch, boolean system) {
            return new Row(R.layout.row_app, name, summary, 0, null, null, List.of(), null, new Device(info, launch, system), null, false);
        }
        static Row download(DownloadTasks.State state) {
            return new Row(R.layout.row_download, state.app().name(), state.summary(), 0, null, state.app(), List.of(), null, null, state, false);
        }
        static Row scanProgress(String title) {
            return new Row(R.layout.row_scan_progress, title, "", 0, null, null, List.of(), null, null, null, false);
        }
        static Row scanItem(String title, String summary, boolean selected, Consumer<Boolean> toggle, Runnable open) {
            return new Row(R.layout.row_action, title, summary, R.drawable.ic_download, open, null, List.of(),
                    new Toggle(selected, toggle), null, null, false);
        }
        static Row history(String name, String summary, Catalog.App app, int icon, Runnable open) {
            return new Row(R.layout.row_history, name, summary, icon, open, app, List.of(), null, null, null, false);
        }
    }

    private final class Rows extends RecyclerView.Adapter<RowHolder> {
        private List<Row> content = List.of();
        private String pageKey;
        void show(List<Row> items) {
            String key = scrollKey() + "|" + search;
            if (!key.equals(pageKey) || content.isEmpty() || items.isEmpty()) {
                pageKey = key;
                content = items;
                notifyDataSetChanged();
                return;
            }
            var previous = content;
            var result = androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback() {
                @Override public int getOldListSize() { return previous.size(); }
                @Override public int getNewListSize() { return items.size(); }
                @Override public boolean areItemsTheSame(int old, int now) {
                    var a = previous.get(old);
                    var b = items.get(now);
                    if (a.layout() != b.layout()) return false;
                    if (a.app() != null && b.app() != null) return a.app().packageName().equals(b.app().packageName());
                    return a.title().equals(b.title());
                }
                @Override public boolean areContentsTheSame(int old, int now) { return previous.get(old).equals(items.get(now)); }
            }, false);
            content = items;
            result.dispatchUpdatesTo(this);
        }
        Row itemAt(int position) { return position >= 0 && position < content.size() ? content.get(position) : null; }
        @Override public int getItemCount() { return content.size(); }
        @Override public int getItemViewType(int position) { return content.get(position).layout(); }
        @NonNull @Override public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new RowHolder(LayoutInflater.from(parent.getContext()).inflate(type, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull RowHolder holder, int position, @NonNull List<Object> payloads) {
            if (!payloads.isEmpty()) {
                Row row = content.get(position);
                if (row.layout() == R.layout.row_app && row.device() == null) {
                    bindApp(row, holder.itemView, false);
                    return;
                }
                if (row.layout() == R.layout.row_download && row.download() != null) {
                    var fresh = downloads.of(row.download().app().packageName());
                    bindDownload(fresh != null ? Row.download(fresh) : row, holder.itemView);
                    return;
                }
                if (row.layout() == R.layout.row_shelf && !row.children().isEmpty() && row.children().get(0).app() != null) {
                    bindGroup(row, holder.itemView);
                    return;
                }
            }
            onBindViewHolder(holder, position);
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
                    int size = appBrand ? dp(56) : getResources().getDimensionPixelSize(R.dimen.row_icon_tile);
                    var iconLayout = icon.getLayoutParams();
                    if (iconLayout.width != size || iconLayout.height != size) {
                        iconLayout.width = size;
                        iconLayout.height = size;
                        icon.setLayoutParams(iconLayout);
                    }
                    int inset = appBrand ? 0 : getResources().getDimensionPixelSize(R.dimen.row_icon_inset);
                    icon.setPadding(inset, inset, inset, inset);
                    icon.setBackgroundResource(R.drawable.bg_app_icon);
                    IconImages.applyRoundedShape(icon);
                    if (appBrand) icon.setImageDrawable(IconImages.launcherTile(MainActivity.this));
                    else icon.setImageResource(row.icon());
                    icon.setImageTintList(appBrand ? null
                            : android.content.res.ColorStateList.valueOf(MaterialColors.getColor(icon,
                                    com.google.android.material.R.attr.colorPrimary)));
                    item.findViewById(R.id.row_arrow).setVisibility(row.action() == null ? View.GONE : View.VISIBLE);
                    item.setOnClickListener(row.action() == null ? null : view -> navigateFrom(view, row.action()));
                }
                case R.layout.row_app -> {
                    if (row.device() == null) bindApp(row, item, false);
                    else bindDevice(row, item);
                }
                case R.layout.row_download -> bindDownload(row, item);
                case R.layout.row_chips -> bindFilterChips(row, item);
                case R.layout.row_action -> bindAction(row, item);
                case R.layout.row_scan_progress -> ((TextView) item.findViewById(R.id.summary)).setText(row.title());
                case R.layout.row_history -> bindHistory(row, item);
                case R.layout.row_shelf, R.layout.row_pair -> bindGroup(row, item);
                case R.layout.row_section -> {
                    ((TextView) item).setText(row.title());
                    ViewCompat.setAccessibilityHeading(item, true);
                }
                default -> ((TextView) item).setText(row.title());
            }
        }

        private void bindFilterChips(Row group, View view) {
            LinearLayout container = view.findViewById(R.id.chip_items);
            container.removeAllViews();
            for (Row child : group.children()) {
                var chip = new Chip(view.getContext());
                chip.setCheckable(true);
                chip.setChecked(child.selected());
                chip.setText(child.title());
                chip.setEnsureMinTouchTargetSize(true);
                chip.setShapeAppearanceModel(chip.getShapeAppearanceModel()
                        .withCornerSize(new com.google.android.material.shape.RelativeCornerSize(0.5f)));
                chip.setChipStrokeWidth(child.selected() ? 0 : dp(1));
                int bgAttr = child.selected()
                        ? com.google.android.material.R.attr.colorSecondaryContainer
                        : com.google.android.material.R.attr.colorSurfaceContainerHigh;
                int fgAttr = child.selected()
                        ? com.google.android.material.R.attr.colorOnSecondaryContainer
                        : com.google.android.material.R.attr.colorOnSurface;
                chip.setChipBackgroundColor(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(chip, bgAttr)));
                chip.setTextColor(MaterialColors.getColor(chip, fgAttr));
                chip.setOnClickListener(v -> child.action().run());
                var lp = new LinearLayout.LayoutParams(-2, -2);
                lp.setMarginEnd(dp(8));
                container.addView(chip, lp);
            }
        }

        private void bindDownload(Row row, View item) {
            var task = row.download();
            var app = task.app();
            ImageView icon = item.findViewById(R.id.icon);
            IconImages.show(icon, app, Apks.installed(MainActivity.this, app.packageName(), 0), remoteIcons(), null);
            ((TextView) item.findViewById(R.id.name)).setText(app.name());
            ((TextView) item.findViewById(R.id.summary)).setText(task.summary());

            MaterialButton action = item.findViewById(R.id.action);
            MaterialButton secondary = item.findViewById(R.id.secondary_action);
            action.setVisibility(task.phase() == DownloadTasks.Phase.INSTALLING ? View.GONE : View.VISIBLE);
            action.setText(downloadActionName(task));
            action.setOnClickListener(v -> performDownloadAction(task));

            if (task.canInstallNow() || task.phase() == DownloadTasks.Phase.FAILED) {
                secondary.setVisibility(View.VISIBLE);
                secondary.setText(UiText.get(R.string.copy_delete_176, "删除"));
                secondary.setOnClickListener(v -> downloads.cancel(app.packageName()));
            } else {
                secondary.setVisibility(View.GONE);
            }

            LinearProgressIndicator bar = item.findViewById(R.id.progress);
            bindProgressIndicator(bar, task.running() || task.phase() == DownloadTasks.Phase.INSTALLING, task.progress());
            item.setOnClickListener(v -> detail(app, item, icon));
        }

        private void bindGroup(Row group, View view) {
            LinearLayout strip = view.findViewById(R.id.shelf_items);
            boolean featured = !group.children().isEmpty() && group.children().get(0).app() != null;
            if (view instanceof HorizontalScrollView scroll) scroll.setOnScrollChangeListener(null);
            if (featured && strip.getChildCount() == group.children().size()
                    && strip.getChildAt(0) instanceof MaterialCardView) {
                for (int index = 0; index < group.children().size(); index++) {
                    bindApp(group.children().get(index), strip.getChildAt(index), true);
                }
                if (view instanceof HorizontalScrollView scroll) bindShelf(scroll, scrollKey() + "|featured");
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
                    var chip = new Chip(view.getContext());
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
                    chip.setOnClickListener(button -> navigateFrom(button, child.action()));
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
                    tile.setOnClickListener(button -> navigateFrom(button, child.action()));
                    strip.addView(tile);
                }
            }
            int cols = categoryColumnCount();
            if (!inline) {
                while (strip.getChildCount() < cols) {
                    strip.addView(new Space(view.getContext()), new LinearLayout.LayoutParams(0, 0, 1));
                }
            }
            if (view instanceof HorizontalScrollView scroll && !group.children().isEmpty()) {
                String key = scrollKey() + (group.children().get(0).app() == null ? "|categories" : "|featured");
                bindShelf(scroll, key);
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
                    MaterialColors.getColor(tile, background), 0.37f));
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
                var task = downloads.of(app.packageName());
                if (task != null && (task.running() || task.phase() == DownloadTasks.Phase.QUEUED
                        || task.phase() == DownloadTasks.Phase.INSTALLING
                        || task.phase() == DownloadTasks.Phase.CANCELLED)) {
                    summary += " · " + task.summary();
                } else if (packageInfo != null && Apks.code(packageInfo) < effective.versionCode() && effective.trusted() && !tracked(app)) {
                    summary += UiText.get(R.string.copy_updatable_to_2, " · 可更新至 ") + effective.versionName();
                } else if (packageInfo != null) {
                    summary += UiText.get(R.string.copy_installed_6, " · 已安装");
                } else if (!effective.versionName().isEmpty()) {
                    summary += " · " + effective.versionName();
                } else {
                    summary += " · " + sourceName(app.sourceType());
                }
            }
            setSummary(item.findViewById(R.id.summary), summary);
            MaterialButton button = item.findViewById(R.id.action);
            if (featured) {
                button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(
                        button, com.google.android.material.R.attr.colorPrimary)));
                button.setTextColor(MaterialColors.getColor(button, com.google.android.material.R.attr.colorOnPrimary));
            }
            String action = state(app, packageInfo);
            button.setText(action);
            button.setContentDescription(action + " " + app.name());
            ImageView image = item.findViewById(R.id.icon);
            button.setOnClickListener(view -> primary(app, item, image));
            item.setOnClickListener(view -> detail(app, item, image));
            IconImages.show(image, app, packageInfo, remoteIcons(), null);
        }

        private void bindHistory(Row row, View item) {
            ((TextView) item.findViewById(R.id.name)).setText(row.title());
            setSummary(item.findViewById(R.id.summary), row.text());
            ImageView image = item.findViewById(R.id.icon);
            image.setImageTintList(null);
            item.findViewById(R.id.action).setOnClickListener(view -> row.action().run());
            if (row.app() != null) {
                var app = row.app();
                IconImages.show(image, app, Apks.installed(MainActivity.this, app.packageName(), 0), remoteIcons(), null);
                item.setOnClickListener(view -> detail(app, item, image));
            } else {
                com.bumptech.glide.Glide.with(image).clear(image);
                image.setTag(R.id.artwork_binding, null);
                var installed = Apks.installed(MainActivity.this, row.title(), 0);
                if (installed != null && installed.applicationInfo != null) {
                    image.setImageDrawable(IconImages.installedIcon(MainActivity.this, installed));
                    item.setOnClickListener(view -> openDeviceInfo(installed));
                } else {
                    image.setImageResource(row.icon());
                    image.setImageTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(
                            image, com.google.android.material.R.attr.colorOnSurfaceVariant)));
                    item.setOnClickListener(view -> row.action().run());
                }
            }
        }

        private void bindDevice(Row row, View item) {
            var device = row.device();
            ((TextView) item.findViewById(R.id.name)).setText(row.title());
            setSummary(item.findViewById(R.id.summary), row.text());
            ImageView image = item.findViewById(R.id.icon);
            Glide.with(image).clear(image);
            image.setTag(R.id.artwork_binding, null);
            IconImages.applyRoundedShape(image);
            try {
                image.setImageDrawable(IconImages.installedIcon(MainActivity.this, device.info()));
            } catch (RuntimeException error) {
                image.setImageResource(R.drawable.ic_apps);
            }
            MaterialButton button = item.findViewById(R.id.action);
            boolean canUninstall = !device.system() || management.hasRoot();
            String action = canUninstall ? UiText.get(R.string.copy_uninstall_190, "卸载") : (device.launch() == null ? UiText.get(R.string.copy_details_571, "详情") : UiText.get(R.string.copy_open_336, "打开"));
            button.setText(action);
            button.setContentDescription(action + " " + row.title());
            item.setOnClickListener(view -> showInstalledActions(row));
            button.setOnClickListener(view -> {
                if (canUninstall) {
                    management.uninstallApp(device.info().packageName, row.title(), device.system(), () -> {
                        loadInstalled();
                        refreshOpenDetail();
                        render();
                    });
                } else if (device.launch() == null) {
                    openDeviceInfo(device.info());
                } else {
                    try { startActivity(device.launch()); }
                    catch (RuntimeException error) { toast(UiText.get(R.string.copy_unable_to_open_app_right_now_314, "应用暂时无法打开")); }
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
            com.google.android.material.checkbox.MaterialCheckBox check = item.findViewById(R.id.row_checkbox);
            toggle.setOnCheckedChangeListener(null);
            check.setOnCheckedChangeListener(null);
            boolean hasToggle = row.toggle() != null;
            boolean scanItem = hasToggle && row.action() != null;
            check.setVisibility(scanItem ? View.VISIBLE : View.GONE);
            toggle.setVisibility(hasToggle && !scanItem ? View.VISIBLE : View.GONE);
            item.findViewById(R.id.row_arrow).setVisibility(hasToggle ? View.GONE : View.VISIBLE);
            if (scanItem) {
                check.setContentDescription(row.title());
                check.setChecked(row.toggle().value());
                check.setOnCheckedChangeListener((button, selected) -> row.toggle().change().accept(selected));
                item.setOnClickListener(view -> navigateFrom(view, row.action()));
            } else if (hasToggle) {
                toggle.setContentDescription(row.title());
                toggle.setChecked(row.toggle().value());
                toggle.setOnCheckedChangeListener((button, value) -> row.toggle().change().accept(value));
                item.setOnClickListener(view -> toggle.toggle());
            } else {
                item.setOnClickListener(view -> navigateFrom(view, row.action()));
            }
        }

        private void setSummary(TextView view, String value) {
            view.setText(value);
            view.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private record ShelfBinding(View.OnScrollChangeListener listener) {}

    private void bindShelf(HorizontalScrollView scroll, String key) {
        var binding = new ShelfBinding((view, x, y, previousX, previousY) -> shelfOffsets.put(key, x));
        scroll.setTag(R.id.shelf_items, binding);
        androidx.core.view.OneShotPreDrawListener.add(scroll, () -> {
            if (scroll.getTag(R.id.shelf_items) != binding) return;
            scroll.scrollTo(shelfOffsets.getOrDefault(key, 0), 0);
            scroll.setOnScrollChangeListener(binding.listener());
        });
    }

    private static final class RowHolder extends RecyclerView.ViewHolder {
        RowHolder(View item) { super(item); }
    }
}
