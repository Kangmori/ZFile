package com.zfile.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zfile.app.archive.ArchiveEngine;
import com.zfile.app.archive.Native7z;
import com.zfile.app.browser.BrowserState;
import com.zfile.app.browser.ClipboardStore;
import com.zfile.app.fs.Fs;
import com.zfile.app.index.IndexService;
import com.zfile.app.index.Indexer;
import com.zfile.app.install.ApkInstaller;
import com.zfile.app.media.MediaBuckets;
import com.zfile.app.open.OpenHelper;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.Shell;
import com.zfile.app.shell.ShizukuBinderState;
import com.zfile.app.ui.PullRefreshLayout;
import com.zfile.app.ui.UiStyle;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity implements FileAdapter.Listener {

    private static final int REQ_NOTIF = 4202;
    private static final String ROOTS_MARKER = "/storage-root-marker";
    private static final int BUCKET_PAGE = 300;

    private static final ClipboardStore CLIP = new ClipboardStore();
    private final BrowserState state = new BrowserState();

    private final List<FileItem> bucketItems = new ArrayList<>();
    private int bucketTotal;
    private long bucketBytes;
    private boolean bucketLoading;

    private MaterialToolbar toolbar;
    private View titlePill;
    private View titleDrop;
    private TextView titleText;
    private LinearLayout crumb;
    private HorizontalScrollView crumbScroll;
    private LinearLayout selectionBar;
    private LinearLayout bottomArea;
    private View statusBar;
    private TextView statusBarText;
    private TextView statusBarAction1;
    private TextView statusBarAction2;
    private TextView status;
    private TextView diskText;
    private TextView emptyView;
    private RecyclerView list;
    private FloatingActionButton fab;
    private LinearProgressIndicator progress;
    private PullRefreshLayout pull;

    private FileAdapter adapter;
    private boolean selecting;
    private boolean busy;
    private String busyLabel;

    private final Handler indexHandler = new Handler(Looper.getMainLooper());
    private final Runnable indexTick = new Runnable() {
        @Override
        public void run() {
            updateStatusBar();
            indexHandler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        App.applySystemBarAppearance(this);

        bindViews();
        styleChrome();
        setupList();
        setupActions();
        applyInsets();

        Privilege.pool().execute(Native7z::available);

        if (getIntent() != null && getIntent().getBooleanExtra("rebuild_index", false)) {
            Indexer.deleteIndex();
            IndexService.startRebuild(this);
        } else {
            IndexService.startIfEmpty(this);
        }
        indexHandler.post(indexTick);
        Privilege.pool().execute(() -> {
            OpenHelper.prune(this);
            Indexer.maybeAutoRefresh();
        });

        askNotificationPermission();
        if (!App.hasAllFilesAccess(this)) {
            promptAllFiles();
        }

        handleIncomingIntent(getIntent());
        openInitialDestination(getIntent());
    }

    private void bindViews() {
        toolbar = findViewById(R.id.toolbar);
        titlePill = findViewById(R.id.titlePill);
        titleDrop = findViewById(R.id.titleDrop);
        titleText = findViewById(R.id.titleText);
        crumb = findViewById(R.id.crumb);
        crumbScroll = findViewById(R.id.crumbScroll);
        selectionBar = findViewById(R.id.selectionBar);
        bottomArea = findViewById(R.id.bottomArea);
        statusBar = findViewById(R.id.statusBar);
        statusBarText = findViewById(R.id.statusBarText);
        statusBarAction1 = findViewById(R.id.statusBarAction1);
        statusBarAction2 = findViewById(R.id.statusBarAction2);
        status = findViewById(R.id.status);
        diskText = findViewById(R.id.diskText);
        emptyView = findViewById(R.id.empty);
        list = findViewById(R.id.list);
        fab = findViewById(R.id.fab);
        progress = findViewById(R.id.statusBarProgress);
        pull = findViewById(R.id.pull);
    }

    private void styleChrome() {
        toolbar.inflateMenu(R.menu.main);
        toolbar.setOnMenuItemClickListener(this::onMenu);
        toolbar.setNavigationOnClickListener(v -> navigateUp());
        titlePill.setBackground(UiStyle.ripple(this, UiStyle.surfaceContainerHigh(this), 19));
        titlePill.setOnClickListener(v -> showLocations());

        statusBar.setBackground(UiStyle.roundRect(
                UiStyle.secondaryContainer(this), UiStyle.dp(this, 16)));
        statusBarAction1.setBackground(UiStyle.ripple(this, UiStyle.primaryContainer(this), 12));
        statusBarAction2.setBackground(UiStyle.ripple(this, 0x00000000, 12));

        selectionBar.setBackground(UiStyle.topRoundRect(
                UiStyle.surfaceContainerHigh(this), UiStyle.dp(this, 24)));
        diskText.setBackground(UiStyle.roundRect(
                UiStyle.surfaceContainerHigh(this), UiStyle.dp(this, 10)));
        View btnHome = findViewById(R.id.btnHome);
        btnHome.setBackground(UiStyle.ripple(this, UiStyle.secondaryContainer(this), 18));

        View pullHint = findViewById(R.id.pullHint);
        if (pullHint != null) {
            pullHint.setBackground(UiStyle.roundRect(
                    UiStyle.secondaryContainer(this), UiStyle.dp(this, 14)));
        }
    }

    private void setupList() {
        adapter = new FileAdapter(this);
        adapter.setViewMode(savedViewMode());
        adapter.setFontScale(Prefs.getInt(Prefs.KEY_FONT_SCALE, 1));
        adapter.setItemSize(Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1));
        applyLayoutManager();
        list.setAdapter(adapter);
        list.setItemAnimator(null);
        list.setHasFixedSize(true);
        list.setItemViewCacheSize(24);
        list.getRecycledViewPool().setMaxRecycledViews(0, 32);
        list.getRecycledViewPool().setMaxRecycledViews(1, 32);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy > 0) {
                    maybeLoadBucketMore();
                }
            }
        });
    }

    private void setupActions() {
        findViewById(R.id.actCopy).setOnClickListener(v -> copySelection(false));
        findViewById(R.id.actCut).setOnClickListener(v -> copySelection(true));
        findViewById(R.id.actDelete).setOnClickListener(v -> {
            List<String> p = selectedPaths();
            if (!p.isEmpty()) {
                confirmDelete(p);
            }
        });
        findViewById(R.id.actRename).setOnClickListener(v -> {
            List<FileItem> sel = adapter.selectedItems();
            if (sel.size() == 1) {
                promptRename(sel.get(0));
            } else {
                toast(getString(R.string.rename_single_only));
            }
        });
        findViewById(R.id.actMore).setOnClickListener(v -> showSelectionMore());
        findViewById(R.id.btnHome).setOnClickListener(v -> goHome());

        fab.setOnClickListener(v -> showFabMenu());
        fab.setOnLongClickListener(v -> {
            if (CLIP.isEmpty()) {
                return false;
            }
            final List<String> snapshot = new ArrayList<>(CLIP.paths());
            final int threshold = Prefs.getInt(Prefs.KEY_ZIP_CONFIRM_MB, 100);
            Privilege.pool().execute(() -> {
                long bytes = 0;
                if (threshold > 0) {
                    for (String p : snapshot) {
                        bytes += sizeOf(p);
                    }
                }
                final long fbytes = bytes;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (threshold > 0 && fbytes > threshold * 1024L * 1024L) {
                        new MaterialAlertDialogBuilder(this)
                                .setTitle(R.string.compress_here)
                                .setMessage(getString(R.string.zip_confirm,
                                        Formatter.formatShortFileSize(this, fbytes)))
                                .setNegativeButton(R.string.cancel, null)
                                .setPositiveButton(R.string.ok, (d, w) -> compressClipHere())
                                .show();
                    } else {
                        compressClipHere();
                    }
                });
            });
            return true;
        });

        if (pull != null) {
            pull.setPullEnabled(Prefs.getBool(Prefs.KEY_PULL_REFRESH, true));
            pull.setIndexHoldEnabled(Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true));
            pull.setListener(new PullRefreshLayout.Listener() {
                @Override
                public void onRefresh() {
                    refreshCurrent();
                }

                @Override
                public void onHoldRefresh() {
                    IndexService.startRescan(MainActivity.this);
                    toast(getString(R.string.pull_holding));
                }
            });
        }
    }

    private void openInitialDestination(Intent intent) {
        String deepLink = intent == null ? null : intent.getStringExtra("path");
        if (MediaBuckets.isBucket(deepLink)) {
            loadBucket(MediaBuckets.kindOf(deepLink));
            return;
        }
        String preset = intent == null ? null : intent.getStringExtra("search");
        File start = Environment.getExternalStorageDirectory();
        String last = Prefs.getString(Prefs.KEY_LAST_DIR, "");
        if (!last.isEmpty()) {
            File f = new File(last);
            if (f.isDirectory()) {
                start = f;
            }
        }
        if (deepLink != null && !deepLink.isEmpty()) {
            File d = new File(deepLink);
            if (d.isDirectory()) {
                start = d;
            }
        }
        if (start != null && start.isDirectory()) {
            load(start);
        } else {
            showRoots();
        }
        if (preset != null && !preset.isEmpty()) {
            Intent s = new Intent(this, SearchActivity.class);
            s.putExtra(SearchActivity.EXTRA_ROOT, state.dirPath() == null ? "/" : state.dirPath());
            s.putExtra(SearchActivity.EXTRA_QUERY, preset);
            startActivity(s);
        }
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        Uri data = null;
        boolean fromShare = false;
        if (Intent.ACTION_VIEW.equals(action)) {
            data = intent.getData();
        } else if (Intent.ACTION_SEND.equals(action)) {
            fromShare = true;
            data = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                    : intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        if (data == null) {
            return;
        }
        final Uri uri = data;
        final boolean isShare = fromShare;
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            routeIncomingFile(uri.getPath(), isShare);
            return;
        }
        Privilege.pool().execute(() -> {
            String local = OpenHelper.localCopyFrom(this, uri, null);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (local == null) {
                    toast(getString(R.string.toast_failed, String.valueOf(uri)));
                    return;
                }
                routeIncomingFile(local, isShare);
            });
        });
    }

    private void routeIncomingFile(String path, boolean isShare) {
        String name = new File(path).getName();
        if (isShare) {
            toast(getString(R.string.share_received, name));
        }
        if (ArchiveEngine.isArchive(name) && !ApkInstaller.isPackage(name)) {
            Intent a = new Intent(this, ArchiveActivity.class);
            a.putExtra(ArchiveActivity.EXTRA_PATH, path);
            startActivity(a);
        } else if (TextEditor.isText(name)) {
            TextEditor.open(this, path, name);
        } else if (ApkInstaller.isPackage(name)) {
            ApkInstaller.open(this, path, name);
        } else {
            OpenHelper.open(this, path, name);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) {
            return;
        }
        setIntent(intent);
        handleIncomingIntent(intent);
        String path = intent.getStringExtra("path");
        String reveal = intent.getStringExtra("reveal");
        if (reveal != null && !reveal.isEmpty()) {
            state.setPendingReveal(reveal);
        }
        if (MediaBuckets.isBucket(path)) {
            loadBucket(MediaBuckets.kindOf(path));
        } else if (path != null && Fs.exists(new File(path))) {
            load(new File(path));
        }
        String preset = intent.getStringExtra("search");
        if (preset != null && !preset.isEmpty()) {
            Intent s = new Intent(this, SearchActivity.class);
            s.putExtra(SearchActivity.EXTRA_ROOT, state.dirPath() == null ? "/" : state.dirPath());
            s.putExtra(SearchActivity.EXTRA_QUERY, preset);
            startActivity(s);
        }
    }

    private int savedViewMode() {
        return Prefs.getInt(Prefs.KEY_VIEW_MODE, Prefs.getBool(Prefs.KEY_GRID, false) ? 2 : 0);
    }

    private void applyLayoutManager() {
        boolean isHome = state.isHome();
        int mode = savedViewMode();
        boolean grid = isHome || mode == 2;
        adapter.setHomeMode(isHome);
        if (grid) {
            int spans = isHome ? 3 : 3;
            list.setLayoutManager(new GridLayoutManager(this, spans));
            adapter.setViewMode(2);
        } else {
            list.setLayoutManager(new LinearLayoutManager(this));
            adapter.setViewMode(mode);
        }
    }

    private void setViewMode(int mode) {
        Prefs.putInt(Prefs.KEY_VIEW_MODE, mode);
        Prefs.putBool(Prefs.KEY_GRID, mode == 2);
        adapter.setViewMode(mode);
        applyLayoutManager();
    }

    private void applyInsets() {
        final View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, 0);
            bottomArea.setPadding(0, 0, 0, App.bottomInset(insets));
            return WindowInsetsCompat.CONSUMED;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        indexHandler.removeCallbacks(indexTick);
        indexHandler.post(indexTick);
        if (adapter != null) {
            adapter.setFontScale(Prefs.getInt(Prefs.KEY_FONT_SCALE, 1));
            adapter.setItemSize(Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1));
        }
        if (pull != null) {
            pull.setPullEnabled(Prefs.getBool(Prefs.KEY_PULL_REFRESH, true));
            pull.setIndexHoldEnabled(Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true));
        }
        if (!state.isHome()) {
            applyLayoutManager();
        }
        updateFab();
        ShizukuBinderState.invalidate();
        Privilege.refresh((ok, detail) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (state.isDir()) {
                load(currentDirFile());
            } else if (state.isHome()) {
                showRoots();
            }
        }));
    }

    @Override
    protected void onPause() {
        indexHandler.removeCallbacks(indexTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        indexHandler.removeCallbacks(indexTick);
        super.onDestroy();
    }

    private File currentDirFile() {
        String p = state.dirPath();
        return p == null ? null : new File(p);
    }

    // ------------------------------------------------------------- navigation

    private FileItem bucket(String kind, int label, int icon) {
        return new FileItem(MediaBuckets.SCHEME + kind, getString(label), true, 0, 0, false, icon);
    }

    private List<FileItem> roots() {
        List<FileItem> out = new ArrayList<>();
        out.add(bucket(MediaBuckets.MUSIC, R.string.bucket_music, R.drawable.ic_bucket_music));
        out.add(bucket(MediaBuckets.DOCUMENT, R.string.bucket_documents, R.drawable.ic_bucket_doc));
        out.add(bucket(MediaBuckets.IMAGE, R.string.bucket_images, R.drawable.ic_bucket_image));
        out.add(bucket(MediaBuckets.VIDEO, R.string.bucket_videos, R.drawable.ic_bucket_video));
        out.add(bucket(MediaBuckets.ARCHIVE, R.string.bucket_archives, R.drawable.ic_bucket_archive));
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            out.add(new FileItem(ext.getAbsolutePath(), getString(R.string.internal_storage),
                    true, 0, ext.lastModified(), false, R.drawable.ic_gate_device));
        }
        try {
            for (File d : getExternalFilesDirs(null)) {
                if (d == null) {
                    continue;
                }
                File p = d;
                while (p != null && !"Android".equals(p.getName())) {
                    p = p.getParentFile();
                }
                if (p != null) {
                    p = p.getParentFile();
                }
                if (p != null && p.isDirectory() && !p.equals(ext)) {
                    boolean dup = false;
                    for (FileItem e : out) {
                        if (e.path.equals(p.getAbsolutePath())) {
                            dup = true;
                        }
                    }
                    if (!dup) {
                        out.add(new FileItem(p.getAbsolutePath(), p.getName(),
                                true, 0, p.lastModified(), false, R.drawable.ic_gate_device));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        out.add(new FileItem("/", getString(R.string.root_dir), true, 0, 0, false,
                R.drawable.ic_gate_root));
        File androidData = new File("/sdcard/Android/data");
        if (Privilege.shell() != null && Fs.exists(androidData)) {
            out.add(new FileItem(androidData.getAbsolutePath(),
                    getString(R.string.android_data), true, 0, androidData.lastModified(), false,
                    R.drawable.ic_gate_android));
        }
        return out;
    }

    private void showRoots() {
        state.enterHome();
        bucketItems.clear();
        exitSelection();
        applyLayoutManager();
        adapter.submit(roots());
        buildCrumb();
        emptyView.setText(R.string.empty_dir);
        emptyView.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
        status.setText(getString(R.string.status_count, adapter.getItemCount()));
        updateDisk();
        updateTitle();
        updateFab();
    }

    private void load(File dir) {
        if (dir == null) {
            showRoots();
            return;
        }
        final int seq = state.enterDir(dir.getAbsolutePath());
        bucketItems.clear();
        applyLayoutManager();
        Prefs.putString(Prefs.KEY_LAST_DIR, dir.getAbsolutePath());
        exitSelection();
        buildCrumb();
        emptyView.setVisibility(View.GONE);
        status.setText(R.string.loading);

        final boolean showHidden = Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false);
        final int sort = Prefs.getInt(Prefs.KEY_SORT, 0);
        final boolean desc = Prefs.getBool(Prefs.KEY_SORT_DESC, false);

        Privilege.pool().execute(() -> {
            List<FileItem> items = Fs.list(dir, showHidden);
            BrowserState.sortItems(items, sort, desc, true);
            long total = 0;
            for (FileItem i : items) {
                if (!i.dir) {
                    total += i.size;
                }
            }
            final List<FileItem> out = items;
            final long ftotal = total;
            runOnUiThread(() -> {
                if (!state.isCurrentSeq(seq) || isFinishing() || isDestroyed()) {
                    return;
                }
                adapter.submit(out);
                updateDisk();
                Shell sh = Privilege.shell();
                boolean needPriv = out.isEmpty() && Fs.restricted(dir.getAbsolutePath())
                        && sh == null;
                emptyView.setText(needPriv ? R.string.need_privilege : R.string.empty_dir);
                emptyView.setVisibility(out.isEmpty() ? View.VISIBLE : View.GONE);
                status.setText(getString(R.string.status_items, out.size(),
                        Formatter.formatShortFileSize(this, ftotal))
                        + (sh == null ? "" : "  ·  " + sh.id()));
                if (out.size() <= 400) {
                    Privilege.pool().execute(() -> {
                        for (FileItem it : out) {
                            if (!state.isCurrentSeq(seq)) {
                                return;
                            }
                            if (!it.dir) {
                                continue;
                            }
                            String[] kids = new File(it.path).list();
                            if (kids != null) {
                                final int n = kids.length;
                                runOnUiThread(() -> {
                                    if (state.isCurrentSeq(seq)) {
                                        adapter.setCount(it.path, n);
                                    }
                                });
                            }
                        }
                    });
                }
                updateTitle();
                applyPendingReveal();
            });
        });
    }

    private void refreshCurrent() {
        if (state.isBucket()) {
            loadBucket(state.bucketKind());
        } else if (state.isDir()) {
            load(currentDirFile());
        } else {
            showRoots();
        }
    }

    private String bucketLabel(String kind) {
        switch (kind) {
            case MediaBuckets.DOCUMENT:
                return getString(R.string.bucket_documents);
            case MediaBuckets.IMAGE:
                return getString(R.string.bucket_images);
            case MediaBuckets.VIDEO:
                return getString(R.string.bucket_videos);
            case MediaBuckets.ARCHIVE:
                return getString(R.string.bucket_archives);
            default:
                return getString(R.string.bucket_music);
        }
    }

    private void loadBucket(String kind) {
        state.enterBucket(kind);
        bucketItems.clear();
        bucketTotal = 0;
        bucketBytes = 0;
        bucketLoading = false;
        exitSelection();
        applyLayoutManager();
        buildCrumb();
        adapter.submit(new ArrayList<>());
        emptyView.setVisibility(View.GONE);
        status.setText(R.string.loading);
        updateTitle();
        updateDisk();
        updateFab();
        loadBucketPage(0);
    }

    private void loadBucketPage(final int offset) {
        if (!state.isBucket() || bucketLoading) {
            return;
        }
        bucketLoading = true;
        final String kind = state.bucketKind();
        final int seq = state.currentSeq();
        Privilege.pool().execute(() -> {
            final int count = offset == 0 ? MediaBuckets.count(this, kind) : bucketTotal;
            List<FileItem> page = MediaBuckets.page(this, kind, offset, BUCKET_PAGE);
            if (offset == 0 && page.isEmpty()) {
                page = MediaBuckets.scan(this, kind, Integer.MAX_VALUE);
            }
            final List<FileItem> rows = page;
            final int total = Math.max(count, offset + rows.size());
            runOnUiThread(() -> {
                if (!state.isCurrentSeq(seq) || !kind.equals(state.bucketKind())
                        || isFinishing() || isDestroyed()) {
                    return;
                }
                bucketLoading = false;
                bucketTotal = total;
                for (FileItem item : rows) {
                    bucketItems.add(item);
                    bucketBytes += item.size;
                }
                if (rows.isEmpty()) {
                    bucketTotal = bucketItems.size();
                }
                submitBucket();
            });
        });
    }

    private void submitBucket() {
        final int sort = Prefs.getInt(Prefs.KEY_SORT, 0);
        final boolean desc = Prefs.getBool(Prefs.KEY_SORT_DESC, false);
        BrowserState.sortItems(bucketItems, sort, desc, false);
        adapter.submit(new ArrayList<>(bucketItems));
        emptyView.setText(R.string.empty_dir);
        emptyView.setVisibility(bucketItems.isEmpty() ? View.VISIBLE : View.GONE);
        status.setText(getString(R.string.bucket_progress, bucketItems.size(), bucketTotal,
                Formatter.formatShortFileSize(this, bucketBytes)));
        updateTitle();
    }

    private void maybeLoadBucketMore() {
        if (!state.isBucket() || bucketLoading) {
            return;
        }
        if (bucketItems.size() >= bucketTotal && bucketTotal > 0) {
            return;
        }
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        int lastPos;
        if (lm instanceof GridLayoutManager) {
            lastPos = ((GridLayoutManager) lm).findLastVisibleItemPosition();
        } else if (lm instanceof LinearLayoutManager) {
            lastPos = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        } else {
            return;
        }
        if (lastPos >= adapter.getItemCount() - 18) {
            loadBucketPage(bucketItems.size());
        }
    }

    private void navigateTo(String path) {
        File f = new File(path);
        if (Fs.exists(f)) {
            load(f);
        } else {
            toast(getString(R.string.toast_failed, path));
        }
    }

    private void navigateUp() {
        if (selecting) {
            exitSelection();
            return;
        }
        if (state.isBucket()) {
            showRoots();
            return;
        }
        if (!state.isDir()) {
            return;
        }
        String p = state.dirPath();
        File ext = Environment.getExternalStorageDirectory();
        if ("/".equals(p) || (ext != null && p.equals(ext.getAbsolutePath()))) {
            showRoots();
            return;
        }
        File parent = new File(p).getParentFile();
        if (parent == null) {
            showRoots();
        } else {
            load(parent);
        }
    }

    private void goHome() {
        String dir = Prefs.getString(Prefs.KEY_HOME_DIR, "");
        if (!dir.isEmpty() && new File(dir).isDirectory()) {
            if (state.isDir() && dir.equals(state.dirPath())) {
                showRoots();
            } else {
                navigateTo(dir);
            }
            return;
        }
        if (!state.isHome()) {
            showRoots();
            return;
        }
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null && ext.isDirectory()) {
            load(ext);
        }
    }

    // -------------------------------------------------------------- crumb/ui

    private void buildCrumb() {
        crumb.removeAllViews();
        addCrumb(getString(R.string.home), ROOTS_MARKER, state.isHome());
        if (state.isBucket()) {
            crumb.addView(UiStyle.crumbSeparator(this));
            addCrumb(bucketLabel(state.bucketKind()), null, true);
            crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
            return;
        }
        if (state.isDir()) {
            String path = state.dirPath();
            if ("/".equals(path)) {
                crumb.addView(UiStyle.crumbSeparator(this));
                addCrumb("/", "/", true);
            } else if (path.startsWith("/storage/emulated/")) {
                int idx = path.indexOf("/", "/storage/emulated/".length());
                String mid = idx < 0 ? path : path.substring(0, idx);
                crumb.addView(UiStyle.crumbSeparator(this));
                addCrumb(getString(R.string.internal_storage), mid, idx < 0);
                if (idx >= 0) {
                    String[] restParts = path.substring(idx).split("/");
                    StringBuilder racc = new StringBuilder(mid);
                    List<String[]> segs = new ArrayList<>();
                    for (String rp : restParts) {
                        if (!rp.isEmpty()) {
                            racc.append('/').append(rp);
                            segs.add(new String[]{rp, racc.toString()});
                        }
                    }
                    for (int i = 0; i < segs.size(); i++) {
                        crumb.addView(UiStyle.crumbSeparator(this));
                        addCrumb(segs.get(i)[0], segs.get(i)[1], i == segs.size() - 1);
                    }
                }
            } else {
                String[] parts = path.split("/");
                StringBuilder acc = new StringBuilder();
                List<String[]> segs = new ArrayList<>();
                for (String part : parts) {
                    if (!part.isEmpty()) {
                        acc.append('/').append(part);
                        segs.add(new String[]{part, acc.toString()});
                    }
                }
                for (int i = 0; i < segs.size(); i++) {
                    crumb.addView(UiStyle.crumbSeparator(this));
                    addCrumb(segs.get(i)[0], segs.get(i)[1], i == segs.size() - 1);
                }
            }
        }
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    private void addCrumb(String label, String path, boolean current) {
        Runnable click = path == null ? null : () -> {
            if (ROOTS_MARKER.equals(path)) {
                showRoots();
            } else {
                navigateTo(path);
            }
        };
        crumb.addView(UiStyle.crumbPill(this, label, current, click));
    }

    private int dp(int v) {
        return UiStyle.dp(this, v);
    }

    // ---------------------------------------------------------- locations sheet

    private void showLocations() {
        final List<String> favs = splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, ""));
        UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(
                this, getString(R.string.loc_sheet_title), null);

        if (!favs.isEmpty()) {
            UiStyle.addSectionLabel(this, sh.body, getString(R.string.loc_section_fav));
            for (int i = 0; i < favs.size(); i++) {
                final String p = favs.get(i);
                String raw = new File(p).getName();
                String label = raw.isEmpty() ? p : raw;
                UiStyle.addSheetRow(this, sh.body, i, favs.size(), R.drawable.ic_folder,
                        label, p, () -> {
                            sh.dialog.dismiss();
                            navigateTo(p);
                        }, () -> {
                            removeBookmark(p);
                            sh.dialog.dismiss();
                            showLocations();
                        });
            }
        }

        UiStyle.addSectionLabel(this, sh.body, getString(R.string.loc_section_common));
        File ext = Environment.getExternalStorageDirectory();
        List<Object[]> places = commonPlaces(ext);
        for (int i = 0; i < places.size(); i++) {
            final String label = (String) places.get(i)[0];
            final String path = (String) places.get(i)[1];
            final int icon = (Integer) places.get(i)[2];
            UiStyle.addSheetRow(this, sh.body, i, places.size(), icon, label, path, () -> {
                sh.dialog.dismiss();
                navigateTo(path);
            });
        }

        if (state.isDir()) {
            UiStyle.addSectionLabel(this, sh.body, getString(R.string.loc_section_actions));
            boolean marked = isBookmarked(state.dirPath());
            UiStyle.addSheetRow(this, sh.body, 0, 1,
                    marked ? R.drawable.ic_delete : R.drawable.ic_add,
                    getString(marked ? R.string.menu_unbookmark : R.string.menu_bookmark),
                    null, () -> {
                        sh.dialog.dismiss();
                        toggleBookmark();
                    });
        }

        sh.dialog.show();
    }

    private List<Object[]> commonPlaces(File ext) {
        String base = ext.getAbsolutePath();
        List<Object[]> out = new ArrayList<>();
        out.add(new Object[]{getString(R.string.loc_device), base, R.drawable.ic_gate_device});
        out.add(new Object[]{getString(R.string.menu_download), base + "/Download", R.drawable.ic_folder});
        out.add(new Object[]{getString(R.string.loc_documents), base + "/Documents", R.drawable.ic_bucket_doc});
        out.add(new Object[]{getString(R.string.loc_pictures), base + "/Pictures", R.drawable.ic_bucket_image});
        out.add(new Object[]{getString(R.string.loc_music), base + "/Music", R.drawable.ic_bucket_music});
        out.add(new Object[]{getString(R.string.loc_movies), base + "/Movies", R.drawable.ic_bucket_video});
        out.add(new Object[]{getString(R.string.loc_appdata), base + "/Android/data", R.drawable.ic_gate_android});
        out.add(new Object[]{getString(R.string.loc_root), "/", R.drawable.ic_gate_root});
        return out;
    }

    private boolean isBookmarked(String path) {
        return path != null && splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, "")).contains(path);
    }

    private void removeBookmark(String path) {
        List<String> items = splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, ""));
        if (items.remove(path)) {
            Prefs.putString(Prefs.KEY_BOOKMARKS, joinList(items));
            toast(getString(R.string.bookmark_removed));
            updateMenuVisibility();
        }
    }

    private void toggleBookmark() {
        if (!state.isDir()) {
            return;
        }
        String p = state.dirPath();
        List<String> items = splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, ""));
        if (items.remove(p)) {
            Prefs.putString(Prefs.KEY_BOOKMARKS, joinList(items));
            toast(getString(R.string.bookmark_removed));
        } else {
            items.add(p);
            Prefs.putString(Prefs.KEY_BOOKMARKS, joinList(items));
            toast(getString(R.string.bookmark_added));
        }
        updateMenuVisibility();
    }

    private static List<String> splitList(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            return out;
        }
        for (String p : s.split("\n")) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }

    private static String joinList(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------- selection

    private void enterSelection(FileItem first) {
        selecting = true;
        adapter.toggle(first.path);
        updateSelectionUi();
    }

    private void exitSelection() {
        selecting = false;
        adapter.clearSelection();
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        boolean on = selecting && adapter.hasSelection();
        selectionBar.setVisibility(on ? View.VISIBLE : View.GONE);
        updateFab();
        if (on) {
            toolbar.setNavigationIcon(R.drawable.ic_close);
            titleDrop.setVisibility(View.GONE);
            titlePill.setClickable(false);
        } else {
            if (state.isHome()) {
                toolbar.setNavigationIcon(null);
            } else {
                toolbar.setNavigationIcon(R.drawable.ic_up);
            }
            titleDrop.setVisibility(View.VISIBLE);
            titlePill.setClickable(true);
        }
        updateTitle();
    }

    private void updateMenuVisibility() {
        if (toolbar == null || toolbar.getMenu() == null) {
            return;
        }
        MenuItem viewItem = toolbar.getMenu().findItem(R.id.action_view);
        if (viewItem != null) {
            viewItem.setVisible(!state.isHome());
        }
        MenuItem bookmarkItem = toolbar.getMenu().findItem(R.id.action_bookmark);
        if (bookmarkItem != null) {
            bookmarkItem.setVisible(state.isDir());
            if (state.isDir()) {
                bookmarkItem.setTitle(isBookmarked(state.dirPath())
                        ? R.string.menu_unbookmark : R.string.menu_bookmark);
            }
        }
    }

    private void updateTitle() {
        if (selecting && adapter.hasSelection()) {
            titleText.setText(getString(R.string.selected_count, adapter.selection().size()));
            status.setText(getString(R.string.status_selected, adapter.selection().size()));
        } else if (state.isBucket()) {
            titleText.setText(bucketLabel(state.bucketKind()));
        } else if (state.isDir()) {
            titleText.setText(displayName(currentDirFile()));
        } else {
            titleText.setText(getString(R.string.home));
        }
        if (!(selecting && adapter.hasSelection())) {
            if (state.isHome()) {
                toolbar.setNavigationIcon(null);
            } else {
                toolbar.setNavigationIcon(R.drawable.ic_up);
            }
        }
        updateMenuVisibility();
    }

    private List<String> selectedPaths() {
        List<String> paths = new ArrayList<>();
        for (FileItem i : adapter.selectedItems()) {
            paths.add(i.path);
        }
        return paths;
    }

    static List<String> clipPaths() {
        return CLIP.paths();
    }

    static boolean clipIsCut() {
        return CLIP.isCut();
    }

    static void clipAdd(List<String> paths, boolean cut) {
        CLIP.add(paths, cut);
    }

    private void addToClipboard(List<String> paths, boolean cut) {
        if (paths.isEmpty()) {
            return;
        }
        int added = CLIP.add(paths, cut);
        if (added == 0) {
            toast(getString(R.string.clip_already));
            return;
        }
        updateFab();
        toast(getString(R.string.clip_added, added, CLIP.size()));
    }

    private void copySelection(boolean cut) {
        List<String> paths = selectedPaths();
        if (paths.isEmpty()) {
            return;
        }
        addToClipboard(paths, cut);
        exitSelection();
    }

    private void showSelectionMore() {
        final List<FileItem> sel = adapter.selectedItems();
        UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(
                this, getString(R.string.selected_count, sel.size()), null);

        List<Object[]> entries = new ArrayList<>();
        if (sel.size() == 1) {
            final FileItem one = sel.get(0);
            if (!one.dir) {
                entries.add(new Object[]{R.drawable.ic_file, getString(R.string.menu_open_with),
                        (Runnable) () -> openWith(one)});
            }
            if (ArchiveEngine.isArchive(one.name)) {
                entries.add(new Object[]{R.drawable.ic_bucket_archive, getString(R.string.menu_extract),
                        (Runnable) () -> confirmExtract(one)});
                entries.add(new Object[]{R.drawable.ic_check_shield, getString(R.string.menu_test_archive),
                        (Runnable) () -> testArchive(one)});
            }
            if (state.isBucket()) {
                entries.add(new Object[]{R.drawable.ic_folder, getString(R.string.menu_open_parent),
                        (Runnable) () -> revealInParent(one)});
            }
            entries.add(new Object[]{R.drawable.ic_info, getString(R.string.menu_info),
                    (Runnable) () -> showInfo(one)});
        }
        entries.add(new Object[]{R.drawable.ic_bucket_archive, getString(R.string.menu_compress),
                (Runnable) () -> askCompress(selectedPaths())});
        entries.add(new Object[]{R.drawable.ic_vs_detail, getString(R.string.select_all),
                (Runnable) () -> {
                    adapter.selectAll();
                    updateSelectionUi();
                }});
        entries.add(new Object[]{R.drawable.ic_vs_desc, getString(R.string.menu_invert),
                (Runnable) () -> {
                    adapter.invertSelection();
                    if (!adapter.hasSelection()) {
                        exitSelection();
                    } else {
                        updateSelectionUi();
                    }
                }});

        for (int i = 0; i < entries.size(); i++) {
            final Runnable r = (Runnable) entries.get(i)[2];
            UiStyle.addSheetRow(this, sh.body, i, entries.size(),
                    (Integer) entries.get(i)[0], (String) entries.get(i)[1], null, () -> {
                        sh.dialog.dismiss();
                        r.run();
                    });
        }
        sh.dialog.show();
    }

    // -------------------------------------------------------------- adapter

    @Override
    public void onClick(FileItem item) {
        if (selecting) {
            adapter.toggle(item.path);
            if (!adapter.hasSelection()) {
                exitSelection();
            } else {
                updateSelectionUi();
            }
            return;
        }
        if (MediaBuckets.isBucket(item.path)) {
            loadBucket(MediaBuckets.kindOf(item.path));
            return;
        }
        if (item.dir) {
            load(new File(item.path));
        } else if (ApkInstaller.isPackage(item.name)) {
            ApkInstaller.open(this, item.path, item.name);
        } else if (ArchiveEngine.isArchive(item.name)) {
            Intent i = new Intent(this, ArchiveActivity.class);
            i.putExtra(ArchiveActivity.EXTRA_PATH, item.path);
            startActivity(i);
        } else {
            openWith(item);
        }
    }

    @Override
    public void onLongClick(FileItem item) {
        if (BrowserState.isEntry(item)) {
            return;
        }
        if (selecting) {
            toggleSelection(item);
            return;
        }
        showItemSheet(item);
    }

    @Override
    public void onIconLongClick(FileItem item) {
        if (BrowserState.isEntry(item)) {
            return;
        }
        if (!selecting) {
            enterSelection(item);
        } else {
            toggleSelection(item);
        }
    }

    @Override
    public void onIconClick(FileItem item) {
        toggleSelection(item);
    }

    private void toggleSelection(FileItem item) {
        if (BrowserState.isEntry(item)) {
            return;
        }
        if (!selecting) {
            selecting = true;
        }
        adapter.toggle(item.path);
        if (!adapter.hasSelection()) {
            exitSelection();
        } else {
            updateSelectionUi();
        }
    }

    private void showItemSheet(final FileItem item) {
        String sub = item.dir ? item.parent()
                : Formatter.formatShortFileSize(this, item.size) + " · " + item.parent();
        UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(this, item.name, sub);

        List<Object[]> actions = new ArrayList<>();
        if (!item.dir) {
            actions.add(new Object[]{R.drawable.ic_file, getString(R.string.menu_open_with),
                    (Runnable) () -> openWith(item)});
        }
        if (ArchiveEngine.isArchive(item.name)) {
            actions.add(new Object[]{R.drawable.ic_bucket_archive, getString(R.string.menu_extract),
                    (Runnable) () -> confirmExtract(item)});
            actions.add(new Object[]{R.drawable.ic_check_shield, getString(R.string.menu_test_archive),
                    (Runnable) () -> testArchive(item)});
        }
        actions.add(new Object[]{R.drawable.ic_rename, getString(R.string.menu_rename),
                (Runnable) () -> promptRename(item)});
        if (state.isBucket()) {
            actions.add(new Object[]{R.drawable.ic_folder, getString(R.string.menu_open_parent),
                    (Runnable) () -> revealInParent(item)});
        }
        actions.add(new Object[]{R.drawable.ic_copy, getString(R.string.menu_copy),
                (Runnable) () -> addToClipboard(Collections.singletonList(item.path), false)});
        actions.add(new Object[]{R.drawable.ic_cut, getString(R.string.menu_cut),
                (Runnable) () -> addToClipboard(Collections.singletonList(item.path), true)});
        actions.add(new Object[]{R.drawable.ic_bucket_archive, getString(R.string.menu_compress),
                (Runnable) () -> askCompress(Collections.singletonList(item.path))});
        actions.add(new Object[]{R.drawable.ic_delete, getString(R.string.menu_delete),
                (Runnable) () -> confirmDelete(Collections.singletonList(item.path))});
        actions.add(new Object[]{R.drawable.ic_info, getString(R.string.menu_info),
                (Runnable) () -> showInfo(item)});
        actions.add(new Object[]{R.drawable.ic_vs_detail, getString(R.string.multi_select),
                (Runnable) () -> enterSelection(item)});

        for (int i = 0; i < actions.size(); i++) {
            final Runnable r = (Runnable) actions.get(i)[2];
            UiStyle.addSheetRow(this, sh.body, i, actions.size(),
                    (Integer) actions.get(i)[0], (String) actions.get(i)[1], null, () -> {
                        sh.dialog.dismiss();
                        r.run();
                    });
        }
        sh.dialog.show();
    }

    private void revealInParent(FileItem item) {
        File parent = new File(item.path).getParentFile();
        if (parent == null || !Fs.exists(parent)) {
            toast(getString(R.string.toast_failed, item.path));
            return;
        }
        state.setPendingReveal(item.path);
        load(parent);
    }

    private void applyPendingReveal() {
        final String target = state.consumePendingReveal();
        if (target == null) {
            return;
        }
        List<FileItem> all = adapter.allItems();
        for (int i = 0; i < all.size(); i++) {
            FileItem it = all.get(i);
            if (it.path.equals(target)) {
                enterSelection(it);
                list.scrollToPosition(i);
                return;
            }
        }
    }

    private void openWith(FileItem item) {
        if (MediaBuckets.isBucket(item.path)) {
            loadBucket(MediaBuckets.kindOf(item.path));
            return;
        }
        OpenHelper.open(this, item.path, item.name);
    }

    // ---------------------------------------------------------------- menu

    private boolean onMenu(MenuItem mi) {
        int id = mi.getItemId();
        if (id == R.id.action_refresh) {
            refreshCurrent();
        } else if (id == R.id.action_view) {
            showViewSort();
        } else if (id == R.id.action_search) {
            Intent s = new Intent(this, SearchActivity.class);
            s.putExtra(SearchActivity.EXTRA_ROOT, state.dirPath() == null ? "/" : state.dirPath());
            startActivity(s);
        } else if (id == R.id.action_jump) {
            promptJump();
        } else if (id == R.id.action_bookmark) {
            toggleBookmark();
        } else if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
        } else if (id == R.id.action_about) {
            startActivity(new Intent(this, AboutActivity.class));
        } else {
            return false;
        }
        return true;
    }

    private void showFabMenu() {
        boolean hasClip = !CLIP.isEmpty();
        UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(
                this, getString(hasClip ? R.string.fab_actions : R.string.fab_new), null);
        if (hasClip) {
            UiStyle.addSectionLabel(this, sh.body, getString(R.string.clipboard_title));
            List<Object[]> clipItems = new ArrayList<>();
            clipItems.add(new Object[]{R.drawable.ic_copy,
                    getString(R.string.menu_paste) + " (" + CLIP.size() + ")",
                    (Runnable) this::doPaste});
            clipItems.add(new Object[]{R.drawable.ic_bucket_archive,
                    getString(R.string.compress_here),
                    (Runnable) this::compressCurrentSelectionOrHere});
            clipItems.add(new Object[]{R.drawable.ic_view,
                    getString(R.string.clipboard_title) + " (" + CLIP.size() + ")",
                    (Runnable) this::showClipboard});
            for (int i = 0; i < clipItems.size(); i++) {
                final Runnable r = (Runnable) clipItems.get(i)[2];
                UiStyle.addSheetRow(this, sh.body, i, clipItems.size(),
                        (Integer) clipItems.get(i)[0], (String) clipItems.get(i)[1], null, () -> {
                            sh.dialog.dismiss();
                            r.run();
                        });
            }
            UiStyle.addSectionLabel(this, sh.body, getString(R.string.fab_new));
        }
        List<Object[]> newItems = new ArrayList<>();
        newItems.add(new Object[]{R.drawable.ic_folder, getString(R.string.menu_new_folder),
                (Runnable) this::promptNewFolder});
        newItems.add(new Object[]{R.drawable.ic_file, getString(R.string.new_text_file),
                (Runnable) this::promptNewTextFile});
        for (int i = 0; i < newItems.size(); i++) {
            final Runnable r = (Runnable) newItems.get(i)[2];
            UiStyle.addSheetRow(this, sh.body, i, newItems.size(),
                    (Integer) newItems.get(i)[0], (String) newItems.get(i)[1], null, () -> {
                        sh.dialog.dismiss();
                        r.run();
                    });
        }
        sh.dialog.show();
    }

    private static long sizeOf(String path) {
        File f = new File(path);
        if (!f.exists()) {
            return 0;
        }
        if (f.isFile()) {
            return f.length();
        }
        long total = 0;
        for (FileItem item : Fs.list(f, false)) {
            total += item.dir ? sizeOf(item.path) : item.size;
        }
        return total;
    }

    private void compressClipHere() {
        File dir = currentDirFile();
        if (CLIP.isEmpty() || dir == null) {
            return;
        }
        String base = new File(CLIP.paths().get(0)).getName();
        if (base.isEmpty()) {
            base = "archive";
        }
        final String zipFmt = "7z".equals(Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip"))
                ? "7z" : "zip";
        final File target = BrowserState.uniqueFile(dir, base, zipFmt);
        final List<File> files = new ArrayList<>();
        for (String p : CLIP.paths()) {
            files.add(new File(p));
        }
        exitSelection();
        startBusy(getString(R.string.menu_compress) + "…");
        progress.setIndeterminate(false);
        Privilege.pool().execute(() -> {
            try {
                ArchiveEngine.Progress cb = (pct, nm) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true));
                ArchiveEngine.createArchive(files, target, zipFmt, 1, null, false, cb);
                Indexer.updatePath(target.getAbsolutePath());
                runOnUiThread(() -> {
                    stopBusy();
                    toast(getString(R.string.compressed, target.getName()));
                    load(dir);
                });
            } catch (Throwable e) {
                App.diag("quick zip failed: " + e);
                runOnUiThread(() -> {
                    stopBusy();
                    toast(getString(R.string.toast_failed, String.valueOf(e.getMessage())));
                });
            }
        });
    }

    private void compressCurrentSelectionOrHere() {
        List<String> targets = selectedPaths();
        if (targets.isEmpty() && !CLIP.isEmpty()) {
            targets = new ArrayList<>(CLIP.paths());
        }
        if (targets.isEmpty() && state.isDir()) {
            targets = Collections.singletonList(state.dirPath());
        }
        askCompress(targets);
    }

    private int clipPreview() {
        return Math.max(1, Prefs.getInt(Prefs.KEY_CLIP_EXPAND, 5));
    }

    private void showClipboard() {
        if (CLIP.isEmpty()) {
            toast(getString(R.string.clipboard_empty));
            return;
        }
        UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(
                this, getString(R.string.clipboard_title) + " (" + CLIP.size() + ")", null);
        for (String path : new ArrayList<>(CLIP.paths())) {
            sh.body.addView(buildClipRow(path, 0, false));
        }
        TextView clearBtn = new TextView(this);
        clearBtn.setText(R.string.clipboard_clear);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        clearBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        clearBtn.setTextColor(UiStyle.onSecondaryContainer(this));
        clearBtn.setBackground(UiStyle.ripple(this, UiStyle.secondaryContainer(this), 20));
        clearBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(10);
        clearBtn.setOnClickListener(v -> {
            CLIP.clear();
            updateFab();
            sh.dialog.dismiss();
        });
        sh.body.addView(clearBtn, clp);
        sh.dialog.show();
    }

    private View buildClipRow(final String path, final int depth, final boolean child) {
        final File file = new File(path);
        final boolean dir = file.isDirectory();
        boolean dark = UiStyle.isDark(this);

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12 + depth * 16), dp(10), dp(8), dp(10));
        row.setBackground(UiStyle.ripple(this, UiStyle.surfaceContainerHigh(this), 14));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = dp(4);
        row.setLayoutParams(wlp);

        TextView badge = new TextView(this);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        badge.setGravity(Gravity.CENTER);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (dir) {
            badge.setText("DIR");
            badge.setTextColor(UiStyle.onPrimaryContainer(this));
            badge.setBackground(UiStyle.roundRect(UiStyle.primaryContainer(this), dp(8)));
        } else {
            String ext = BrowserState.extensionOf(file.getName());
            int[] pair = UiStyle.tonalBadgeColors(ext, dark);
            badge.setText(ext);
            badge.setTextColor(pair[1]);
            badge.setBackground(UiStyle.roundRect(pair[0], dp(8)));
        }
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(36), dp(24));
        blp.setMarginEnd(dp(10));
        row.addView(badge, blp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(file.getName().isEmpty() ? path : file.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setTextColor(UiStyle.onSurface(this));
        texts.addView(name);

        TextView sub = new TextView(this);
        sub.setText(dir ? path : path + "  ·  "
                + Formatter.formatShortFileSize(this, file.length()));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        sub.setTextColor(UiStyle.onSurfaceVariant(this));
        texts.addView(sub);
        row.addView(texts);

        if (!child) {
            TextView remove = new TextView(this);
            remove.setText("✕");
            remove.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            remove.setPadding(dp(10), dp(4), dp(12), dp(4));
            remove.setTextColor(UiStyle.onSurfaceVariant(this));
            remove.setOnClickListener(v -> {
                CLIP.remove(path);
                updateFab();
                ViewGroup p = (ViewGroup) wrapper.getParent();
                if (p != null) {
                    p.removeView(wrapper);
                    if (CLIP.isEmpty()) {
                        toast(getString(R.string.clipboard_cleared));
                    }
                }
            });
            row.addView(remove);
        }

        wrapper.addView(row);

        if (dir) {
            final LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setVisibility(View.GONE);
            wrapper.addView(group);
            row.setOnClickListener(v -> toggleGroup(group, path, depth + 1));
        } else {
            row.setOnClickListener(v -> openWith(new FileItem(file)));
        }
        return wrapper;
    }

    private void toggleGroup(final LinearLayout group, final String path, final int depth) {
        if (group.getVisibility() == View.VISIBLE) {
            group.setVisibility(View.GONE);
            group.removeAllViews();
            return;
        }
        group.setVisibility(View.VISIBLE);
        group.removeAllViews();
        group.addView(noteRow(R.string.loading, 0));

        Privilege.pool().execute(() -> {
            final List<FileItem> kids = Fs.list(new File(path), false);
            runOnUiThread(() -> {
                group.removeAllViews();
                if (kids.isEmpty()) {
                    group.addView(noteRow(R.string.empty_dir, 0));
                    return;
                }
                int shown = 0;
                for (FileItem kid : kids) {
                    if (shown++ >= clipPreview()) {
                        break;
                    }
                    group.addView(buildClipRow(kid.path, depth, true));
                }
                if (kids.size() > clipPreview()) {
                    group.addView(noteRow(R.string.clip_more, kids.size()));
                }
            });
        });
    }

    private TextView noteRow(int res, int arg) {
        TextView tv = new TextView(this);
        tv.setText(arg == 0 ? getString(res) : getString(res, arg));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(28), dp(6), dp(12), dp(6));
        tv.setTextColor(UiStyle.onSurfaceVariant(this));
        return tv;
    }

    private void updateFab() {
        if (adapter != null) {
            adapter.setClip(CLIP.paths(), CLIP.isCut());
        }
        if (fab != null) {
            boolean selecting2 = selecting && adapter.hasSelection();
            boolean meaningful = state.isDir();
            fab.setVisibility(selecting2 || !Prefs.getBool(Prefs.KEY_SHOW_FAB, true)
                    || !meaningful ? View.GONE : View.VISIBLE);
            boolean pending = !CLIP.isEmpty();
            fab.setImageResource(pending ? R.drawable.ic_more_vertical : R.drawable.ic_add);
            fab.setContentDescription(getString(pending
                    ? R.string.clipboard_title : R.string.fab_new));
        }
        updateStatusBar();
    }

    private void updateDisk() {
        if (diskText == null) {
            return;
        }
        try {
            String path;
            if (!state.isDir()) {
                File ext = Environment.getExternalStorageDirectory();
                path = ext == null ? "/data" : ext.getAbsolutePath();
            } else {
                path = state.dirPath();
            }
            StatFs stat = new StatFs(path);
            long total = stat.getBlockCountLong() * stat.getBlockSizeLong();
            long free = stat.getAvailableBlocksLong() * stat.getBlockSizeLong();
            if (total <= 0) {
                diskText.setVisibility(View.GONE);
                return;
            }
            diskText.setVisibility(View.VISIBLE);
            diskText.setText(getString(R.string.disk_text, fmtSize(free), fmtSize(total)));
        } catch (Throwable e) {
            diskText.setVisibility(View.GONE);
        }
    }

    private static String fmtSize(long bytes) {
        return Formatter.formatShortFileSize(App.ctx(), bytes);
    }

    private void updateStatusBar() {
        if (statusBar == null || statusBarText == null) {
            return;
        }
        statusBarAction1.setVisibility(View.GONE);
        statusBarAction2.setVisibility(View.GONE);
        statusBarAction1.setOnClickListener(null);
        statusBarAction2.setOnClickListener(null);
        statusBarText.setOnClickListener(null);

        if (busy) {
            statusBar.setVisibility(View.VISIBLE);
            statusBarText.setText(busyLabel == null ? getString(R.string.loading) : busyLabel);
            return;
        }

        if (Indexer.isRunning()) {
            int done = Indexer.runningDirs() + Indexer.runningFiles();
            statusBar.setVisibility(View.VISIBLE);
            statusBarText.setText(getString(R.string.index_strip, String.valueOf(done)));
            statusBarAction1.setVisibility(View.VISIBLE);
            statusBarAction1.setText(R.string.cancel);
            statusBarAction1.setOnClickListener(v -> startService(
                    new Intent(this, IndexService.class).setAction(IndexService.ACTION_CANCEL)));
            return;
        }

        if (CLIP.isEmpty()) {
            statusBar.setVisibility(View.GONE);
            return;
        }
        statusBar.setVisibility(View.VISIBLE);
        statusBarText.setText(getString(R.string.clip_count, CLIP.fileCount(), CLIP.dirCount()));
        statusBarText.setOnClickListener(v -> showClipboard());
        statusBarAction1.setVisibility(View.VISIBLE);
        statusBarAction1.setText(R.string.menu_paste_short);
        statusBarAction1.setOnClickListener(v -> doPaste());
        statusBarAction2.setVisibility(View.VISIBLE);
        statusBarAction2.setText(R.string.clipboard_clear);
        statusBarAction2.setOnClickListener(v -> {
            CLIP.clear();
            updateFab();
        });
    }

    private void promptJump() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint(R.string.path_hint);
        if (state.isDir()) {
            et.setText(state.dirPath());
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_jump)
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) ->
                        navigateTo(et.getText().toString().trim()))
                .show();
    }

    // --------------------------------------------------------- view/sort sheet

    private void showViewSort() {
        final UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(
                this, getString(R.string.menu_view), null);
        final Runnable[] repaint = new Runnable[1];
        repaint[0] = () -> {
            sh.body.removeAllViews();
            populateViewSort(sh.body, repaint[0]);
        };
        repaint[0].run();
        sh.dialog.show();
    }

    private void populateViewSort(LinearLayout body, Runnable repaint) {
        int mode = adapter.viewMode();
        int sort = Prefs.getInt(Prefs.KEY_SORT, 0);
        boolean desc = Prefs.getBool(Prefs.KEY_SORT_DESC, false);
        boolean hidden = Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false);

        UiStyle.addSectionLabel(this, body, getString(R.string.vs_view));
        LinearLayout viewRow = iconRow();
        addOption(viewRow, R.drawable.ic_vs_detail, R.string.view_detail, mode == 0, () -> {
            setViewMode(0);
            repaint.run();
        });
        addOption(viewRow, R.drawable.ic_vs_compact, R.string.view_compact, mode == 1, () -> {
            setViewMode(1);
            repaint.run();
        });
        addOption(viewRow, R.drawable.ic_vs_grid, R.string.view_grid, mode == 2, () -> {
            setViewMode(2);
            repaint.run();
        });
        if (state.isDir()) {
            addOption(viewRow, R.drawable.ic_vs_hidden, R.string.view_hidden, hidden, () -> {
                Prefs.putBool(Prefs.KEY_SHOW_HIDDEN, !Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false));
                load(currentDirFile());
                repaint.run();
            });
        }
        body.addView(viewRow);

        UiStyle.addSectionLabel(this, body, getString(R.string.vs_sort));
        LinearLayout sortRow = iconRow();
        addOption(sortRow, R.drawable.ic_vs_name, R.string.sort_name, sort == 0, () -> {
            setSort(0);
            repaint.run();
        });
        addOption(sortRow, R.drawable.ic_vs_size, R.string.sort_size, sort == 1, () -> {
            setSort(1);
            repaint.run();
        });
        addOption(sortRow, R.drawable.ic_vs_date, R.string.sort_date, sort == 2, () -> {
            setSort(2);
            repaint.run();
        });
        addOption(sortRow, R.drawable.ic_vs_type, R.string.sort_type, sort == 3, () -> {
            setSort(3);
            repaint.run();
        });
        addOption(sortRow, R.drawable.ic_vs_desc, R.string.sort_order, desc, () -> {
            Prefs.putBool(Prefs.KEY_SORT_DESC, !Prefs.getBool(Prefs.KEY_SORT_DESC, false));
            if (state.isBucket()) {
                submitBucket();
            } else if (state.isDir()) {
                load(currentDirFile());
            }
            repaint.run();
        });
        body.addView(sortRow);
    }

    private void setSort(int sort) {
        Prefs.putInt(Prefs.KEY_SORT, sort);
        if (state.isBucket()) {
            submitBucket();
        } else if (state.isDir()) {
            load(currentDirFile());
        }
    }

    private LinearLayout iconRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private void addOption(LinearLayout row, int icon, int label, boolean active, Runnable action) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(4), dp(10), dp(4), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(dp(2));
        lp.setMarginEnd(dp(2));
        cell.setLayoutParams(lp);

        int bg = active ? UiStyle.secondaryContainer(this) : UiStyle.surfaceContainerHigh(this);
        int tint = active ? UiStyle.onSecondaryContainer(this) : UiStyle.onSurfaceVariant(this);
        cell.setBackground(UiStyle.ripple(this, bg, 16));

        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setColorFilter(tint);
        cell.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.create(active ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        tv.setTextColor(tint);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(1);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(4);
        cell.addView(tv, tlp);

        cell.setOnClickListener(v -> action.run());
        row.addView(cell);
    }

    // ----------------------------------------------------------- file ops

    private void promptNewFolder() {
        final File dir = currentDirFile();
        if (dir == null) {
            return;
        }
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint(R.string.folder_name);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_new_folder)
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) {
                        return;
                    }
                    File target = new File(dir, name);
                    Privilege.pool().execute(() -> {
                        boolean ok = Fs.mkdir(target);
                        runOnUiThread(() -> {
                            if (!ok) {
                                toast(getString(R.string.toast_failed, "mkdir " + name));
                            }
                            load(dir);
                        });
                    });
                })
                .show();
    }

    private void promptNewTextFile() {
        final File dir = currentDirFile();
        if (dir == null) {
            return;
        }
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint("untitled.txt");
        et.setText("untitled.txt");
        et.setSelection(0, 8);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.new_text_file)
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String fileName = BrowserState.normalizeNewFileName(et.getText().toString());
                    if (fileName.isEmpty()) {
                        return;
                    }
                    File target = new File(dir, fileName);
                    Privilege.pool().execute(() -> {
                        boolean ok = Fs.createFile(target);
                        runOnUiThread(() -> {
                            if (!ok) {
                                toast(getString(R.string.toast_failed, fileName));
                            }
                            load(dir);
                        });
                    });
                })
                .show();
    }

    private void promptRename(FileItem item) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(item.name);
        int selEnd = BrowserState.renameSelectionEnd(item.name, item.dir);
        et.setSelection(0, selEnd);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_rename)
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty() || name.equals(item.name)) {
                        return;
                    }
                    File src = new File(item.path);
                    File dst = new File(src.getParentFile(), name);
                    Privilege.pool().execute(() -> {
                        boolean ok = Fs.rename(src, dst);
                        if (ok) {
                            Indexer.forgetTree(src.getAbsolutePath());
                            Indexer.updatePath(dst.getAbsolutePath());
                        }
                        runOnUiThread(() -> {
                            if (!ok) {
                                toast(getString(R.string.toast_failed, "rename"));
                            }
                            refreshCurrent();
                        });
                    });
                })
                .show();
    }

    private void confirmDelete(List<String> paths) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_delete)
                .setMessage(getString(R.string.delete_confirm, paths.size()))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, w) -> doDelete(paths))
                .show();
    }

    private void doDelete(List<String> paths) {
        startBusy(getString(R.string.menu_delete) + "…");
        exitSelection();
        Privilege.pool().execute(() -> {
            int done = 0;
            final List<String> deleted = new ArrayList<>();
            for (String p : paths) {
                if (Fs.delete(new File(p))) {
                    done++;
                    deleted.add(p);
                    Indexer.forgetTree(p);
                }
            }
            final int fdone = done;
            runOnUiThread(() -> {
                if (!deleted.isEmpty() && CLIP.removeAll(deleted)) {
                    updateFab();
                }
                stopBusy();
                toast(getString(R.string.toast_deleted, fdone));
                refreshCurrent();
            });
        });
    }

    private void startBusy(String label) {
        busy = true;
        busyLabel = label;
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        updateStatusBar();
    }

    private void stopBusy() {
        busy = false;
        busyLabel = null;
        progress.setVisibility(View.GONE);
        progress.setIndeterminate(false);
        updateStatusBar();
    }

    private void doPaste() {
        final File dest = currentDirFile();
        if (CLIP.isEmpty() || dest == null) {
            return;
        }
        final List<String> srcs = new ArrayList<>(CLIP.paths());
        final boolean cut = CLIP.isCut();
        if (!Prefs.getBool(Prefs.KEY_CONFIRM_OVERWRITE, true)) {
            executePaste(srcs, cut, dest, true);
            return;
        }
        Privilege.pool().execute(() -> {
            boolean conflict = false;
            for (String p : srcs) {
                File src = new File(p);
                File dst = new File(dest, src.getName());
                if (Fs.isSameOrDescendant(src, dst)) {
                    continue;
                }
                if (Fs.exists(dst)) {
                    conflict = true;
                    break;
                }
            }
            final boolean hasConflict = conflict;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (!hasConflict) {
                    executePaste(srcs, cut, dest, true);
                    return;
                }
                String[] opts = {getString(R.string.overwrite_skip),
                        getString(R.string.overwrite_yes)};
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.overwrite_title)
                        .setItems(opts, (d, w) -> executePaste(srcs, cut, dest, w == 1))
                        .show();
            });
        });
    }

    private void executePaste(List<String> srcs, boolean cut, File dest, boolean overwrite) {
        startBusy(getString(R.string.menu_paste) + "…");
        Privilege.pool().execute(() -> {
            int done = 0;
            final List<String> succeeded = new ArrayList<>();
            for (String p : srcs) {
                File src = new File(p);
                File dst = new File(dest, src.getName());
                if (Fs.isSameOrDescendant(src, dst)) {
                    continue;
                }
                if (!overwrite && Fs.exists(dst)) {
                    continue;
                }
                boolean ok = cut ? Fs.rename(src, dst) : Fs.copy(src, dst);
                if (ok) {
                    done++;
                    succeeded.add(p);
                    if (cut) {
                        Indexer.forgetTree(src.getAbsolutePath());
                    }
                    Indexer.updatePath(dst.getAbsolutePath());
                }
            }
            final int fdone = done;
            runOnUiThread(() -> {
                if (cut && !succeeded.isEmpty()) {
                    CLIP.removeAll(succeeded);
                    updateFab();
                }
                stopBusy();
                toast(getString(cut ? R.string.toast_moved : R.string.toast_copied, fdone));
                load(dest);
            });
        });
    }

    // ------------------------------------------------------------- archive

    private void testArchive(FileItem item) {
        testArchive(item, null);
    }

    private void testArchive(final FileItem item, final String password) {
        startBusy(getString(R.string.testing_archive, item.name));
        progress.setIndeterminate(false);
        final File archive = new File(item.path);
        Privilege.pool().execute(() -> {
            String error = null;
            boolean maybePw = false;
            try {
                ArchiveEngine.test(archive, password, (pct, name) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true)));
            } catch (Throwable t) {
                App.diag("archive test failed: " + t);
                error = String.valueOf(t.getMessage());
                String low = error.toLowerCase(Locale.ROOT);
                maybePw = low.contains("password") || low.contains("encrypted");
            }
            final String ferr = error;
            final boolean fMaybePw = maybePw;
            runOnUiThread(() -> {
                stopBusy();
                if (ferr == null) {
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(item.name)
                            .setMessage(R.string.archive_test_ok)
                            .setPositiveButton(R.string.ok, null)
                            .show();
                } else if (fMaybePw) {
                    EditText et = new EditText(this);
                    et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    et.setHint(R.string.password_hint);
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.password_title)
                            .setView(UiStyle.dialogInput(this, et))
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.ok,
                                    (d, w) -> testArchive(item, et.getText().toString()))
                            .show();
                } else {
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(item.name)
                            .setMessage(getString(R.string.archive_test_failed, ferr))
                            .setPositiveButton(R.string.ok, null)
                            .show();
                }
            });
        });
    }

    private void confirmExtract(FileItem item) {
        String base = ArchiveEngine.baseName(item.name);
        String[] opts = {
                getString(R.string.extract_here),
                getString(R.string.extract_to_sub, base),
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_extract)
                .setItems(opts, (d, w) -> {
                    File dest = (w == 1) ? new File(item.parent(), base) : new File(item.parent());
                    askOverwrite(item, dest);
                })
                .show();
    }

    private void askOverwrite(FileItem item, File dest) {
        if (!Prefs.getBool(Prefs.KEY_CONFIRM_OVERWRITE, true)) {
            doExtract(item, dest, ArchiveEngine.Overwrite.OVERWRITE);
            return;
        }
        String[] opts = {getString(R.string.overwrite_skip), getString(R.string.overwrite_yes)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.overwrite_title)
                .setItems(opts, (d, w) -> doExtract(item, dest,
                        (w == 1) ? ArchiveEngine.Overwrite.OVERWRITE : ArchiveEngine.Overwrite.SKIP))
                .show();
    }

    private void doExtract(FileItem item, File dest, ArchiveEngine.Overwrite ow) {
        startBusy(getString(R.string.opening_entry, item.name));
        progress.setIndeterminate(false);
        final File archive = new File(item.path);
        Privilege.pool().execute(() -> {
            try {
                int n = ArchiveEngine.extract(archive, dest, ow, null, null, (pct, name) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                Indexer.updatePath(dest.getAbsolutePath());
                runOnUiThread(() -> {
                    stopBusy();
                    toast(getString(R.string.extracted, n, dest.getAbsolutePath()));
                    refreshCurrent();
                });
            } catch (Throwable t) {
                App.diag("extract failed: " + t);
                runOnUiThread(() -> {
                    stopBusy();
                    promptPassword(archive, dest, ow, t);
                });
            }
        });
    }

    private void promptPassword(File archive, File dest, ArchiveEngine.Overwrite ow, Throwable cause) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setHint(R.string.password_hint);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.password_title)
                .setMessage(String.valueOf(cause.getMessage()))
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, (d, w) ->
                        toast(getString(R.string.toast_failed, String.valueOf(cause.getMessage()))))
                .setPositiveButton(R.string.ok, (d, w) -> {
                    String pw = et.getText().toString();
                    startBusy(getString(R.string.opening_entry, archive.getName()));
                    progress.setIndeterminate(false);
                    Privilege.pool().execute(() -> {
                        try {
                            int n = ArchiveEngine.extract(archive, dest, ow, pw, null, (pct, nm) ->
                                    runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                            Indexer.updatePath(dest.getAbsolutePath());
                            runOnUiThread(() -> {
                                stopBusy();
                                toast(getString(R.string.extracted, n, dest.getAbsolutePath()));
                                refreshCurrent();
                            });
                        } catch (Throwable t2) {
                            runOnUiThread(() -> {
                                stopBusy();
                                toast(getString(R.string.toast_failed,
                                        String.valueOf(t2.getMessage())));
                            });
                        }
                    });
                })
                .show();
    }

    private void askCompress(final List<String> paths) {
        if (paths.isEmpty()) {
            return;
        }
        boolean hasDir = false;
        for (String p : paths) {
            if (new File(p).isDirectory()) {
                hasDir = true;
                break;
            }
        }
        String first = new File(paths.get(0)).getName();
        String suggested = paths.size() == 1
                ? ArchiveEngine.baseName(first)
                : getString(R.string.compressed_name);

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        final EditText name = new EditText(this);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        name.setHint(R.string.archive_name);
        name.setText(suggested);
        name.setSelectAllOnFocus(true);
        box.addView(name);

        final String[] formats = hasDir
                ? new String[]{"7z", "zip", "tar"}
                : new String[]{"7z", "zip", "tar", "gz", "xz", "bz2"};
        final Spinner fmt = new Spinner(this);
        fmt.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, formats));
        String defaultFmt = Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip");
        for (int i = 0; i < formats.length; i++) {
            if (formats[i].equalsIgnoreCase(defaultFmt)) {
                fmt.setSelection(i);
                break;
            }
        }
        box.addView(labelled(getString(R.string.compress_format), fmt));

        final String[] levelNames = {getString(R.string.level_store),
                getString(R.string.level_fast), getString(R.string.level_normal),
                getString(R.string.level_max)};
        final int[] levelValues = {0, 1, 5, 9};
        int defaultLevel = Prefs.getInt(Prefs.KEY_COMPRESS_LEVEL, 5);
        int defaultIndex = 2;
        for (int i = 0; i < levelValues.length; i++) {
            if (levelValues[i] == defaultLevel) {
                defaultIndex = i;
            }
        }
        final Spinner lvl = new Spinner(this);
        lvl.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, levelNames));
        lvl.setSelection(defaultIndex);
        final View lvlRow = labelled(getString(R.string.compress_level), lvl);
        box.addView(lvlRow);

        final EditText pw = new EditText(this);
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setHint(R.string.password_optional);
        box.addView(pw);

        final CheckBox mhe = new CheckBox(this);
        mhe.setText(R.string.encrypt_names);
        box.addView(mhe);

        fmt.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                       int pos, long id) {
                String f = formats[pos];
                boolean is7z = "7z".equals(f);
                boolean isZip = "zip".equals(f);
                mhe.setVisibility(is7z ? View.VISIBLE : View.GONE);
                if (!is7z) {
                    mhe.setChecked(false);
                }
                pw.setVisibility((is7z || isZip) ? View.VISIBLE : View.GONE);
                lvlRow.setVisibility((is7z || isZip) ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_compress)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String nm = name.getText().toString().trim();
                    if (nm.isEmpty()) {
                        nm = suggested;
                    }
                    String format = formats[fmt.getSelectedItemPosition()];
                    int level = levelValues[lvl.getSelectedItemPosition()];
                    if (format.equals("gz") || format.equals("xz") || format.equals("bz2")) {
                        level = -1;
                    }
                    runCompress(paths, format, level, pw.getText().toString(),
                            mhe.isChecked(), nm);
                })
                .show();
    }

    private View labelled(String label, View child) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTextColor(UiStyle.onSurfaceVariant(this));
        row.addView(tv);
        row.addView(child);
        return row;
    }

    private void runCompress(List<String> paths, String format, int level, String password,
                             boolean encryptNames, String baseName) {
        if (paths.isEmpty()) {
            return;
        }
        final File targetDir = state.isDir()
                ? currentDirFile() : new File(paths.get(0)).getParentFile();
        if (targetDir == null) {
            return;
        }
        String name = baseName.isEmpty() ? getString(R.string.compressed_name) : baseName;
        for (String ext : new String[]{".7z", ".zip", ".tar", ".gz", ".xz", ".bz2"}) {
            if (name.toLowerCase(Locale.ROOT).endsWith(ext)) {
                name = name.substring(0, name.length() - ext.length());
            }
        }
        final File out = new File(targetDir, name + "." + format);
        if (out.exists()) {
            toast(getString(R.string.toast_failed, getString(R.string.file_exists)));
            return;
        }
        startBusy(getString(R.string.menu_compress) + "…");
        exitSelection();
        progress.setIndeterminate(false);
        final List<File> files = new ArrayList<>();
        for (String p : paths) {
            files.add(new File(p));
        }
        Privilege.pool().execute(() -> {
            try {
                ArchiveEngine.Progress cb = (pct, nm) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true));
                ArchiveEngine.createArchive(files, out, format, level, password, encryptNames, cb);
                Indexer.updatePath(out.getAbsolutePath());
                if (Prefs.getBool(Prefs.KEY_DELETE_AFTER_COMPRESS, false)) {
                    for (File src : files) {
                        if (Fs.delete(src)) {
                            Indexer.forgetTree(src.getAbsolutePath());
                        }
                    }
                }
                runOnUiThread(() -> {
                    stopBusy();
                    toast(getString(R.string.compressed, out.getName()));
                    refreshCurrent();
                });
            } catch (Throwable t) {
                App.diag("compress failed: " + t);
                runOnUiThread(() -> {
                    stopBusy();
                    toast(getString(R.string.toast_failed, String.valueOf(t.getMessage())));
                    if (out.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                    }
                });
            }
        });
    }

    private String displayName(File dir) {
        if (dir == null) {
            return getString(R.string.home);
        }
        String p = dir.getAbsolutePath();
        if (p.startsWith("/storage/emulated/") && p.indexOf('/', "/storage/emulated/".length()) < 0) {
            return getString(R.string.internal_storage);
        }
        String n = dir.getName();
        return n.isEmpty() ? "/" : n;
    }

    private void showInfo(FileItem item) {
        File f = new File(item.path);
        String perm = (f.canRead() ? "r" : "-")
                + (f.canWrite() ? "w" : "-")
                + (f.canExecute() ? "x" : "-");
        String base = getString(R.string.info_path, f.getAbsolutePath())
                + "\n" + getString(R.string.info_size,
                item.dir ? "-" : Formatter.formatFileSize(this, item.size))
                + "\n" + getString(R.string.info_modified,
                DateFormat.format("yyyy-MM-dd HH:mm:ss", item.modified))
                + "\n" + getString(R.string.info_perm, perm);
        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle(item.name)
                .setMessage(base + (item.dir ? "\n\n" + getString(R.string.calc_size) : ""))
                .setNeutralButton(R.string.copy_path, (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText(
                                "path", f.getAbsolutePath()));
                        toast(getString(R.string.path_copied));
                    }
                })
                .setPositiveButton(R.string.ok, null)
                .show();
        if (item.dir) {
            Privilege.pool().execute(() -> {
                long size = dirSize(f, 0);
                runOnUiThread(() -> {
                    if (dlg.isShowing()) {
                        dlg.setMessage(base + "\n\n" + getString(R.string.dir_size,
                                Formatter.formatShortFileSize(this, size)));
                    }
                });
            });
        }
    }

    private long dirSize(File f, int depth) {
        if (depth > 12 || f == null) {
            return 0;
        }
        if (f.isFile()) {
            return f.length();
        }
        long total = 0;
        for (FileItem i : Fs.list(f, true)) {
            total += i.dir ? dirSize(new File(i.path), depth + 1) : i.size;
        }
        return total;
    }

    // ------------------------------------------------------------ helpers

    private void promptAllFiles() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.all_files_title)
                .setMessage(R.string.all_files_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.all_files_grant, (d, w) -> {
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Throwable t) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    }
                })
                .show();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    @Override
    public void onBackPressed() {
        if (busy && Prefs.getBool(Prefs.KEY_CONFIRM_OVERWRITE, true)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.busy_leave_title)
                    .setMessage(R.string.busy_leave_msg)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.ok, (d, w) -> finish())
                    .show();
            return;
        }
        if (selecting) {
            exitSelection();
            return;
        }
        if (state.isBucket()) {
            showRoots();
            return;
        }
        if (state.isDir()) {
            navigateUp();
            return;
        }
        super.onBackPressed();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
