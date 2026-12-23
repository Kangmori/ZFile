package com.zfile.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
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
import com.zfile.app.fs.Fs;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.ShizukuBinderState;
import com.zfile.app.shell.ShizukuShell;
import com.zfile.app.shell.Shell;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MainActivity extends AppCompatActivity implements FileAdapter.Listener {

    private static final int REQ_NOTIF = 4202;
    private static final String ROOTS_MARKER = "/storage-root-marker";

    private static final List<String> clip = new ArrayList<>();
    /** Rows fetched per bucket request while scrolling. */
    private static final int BUCKET_PAGE = 300;
    private static boolean clipCut = false;
    private static int clipFiles = 0;
    private static int clipDirs = 0;
    /** True while the home page is showing, which is always a grid. */
    private boolean applyingHome;
    /** Path to select once its folder finishes loading. */
    private String pendingReveal;
    /** Monotonic counter to discard stale async directory/bucket loads. */
    private int loadSeq;

    /** Non-null while a media bucket is open; the page then behaves like a folder. */
    private String bucketKind;
    private final List<FileItem> bucketItems = new ArrayList<>();
    private int bucketTotal;
    private long bucketBytes;
    private boolean bucketLoading;

    private MaterialToolbar toolbar;
    private LinearLayout crumb;
    private HorizontalScrollView crumbScroll;
    private LinearLayout selectionBar;
    private LinearLayout bottomArea;
    private TextView status;
    private TextView emptyView;
    private RecyclerView list;
    private FloatingActionButton fab;
    private LinearProgressIndicator progress;
    private com.zfile.app.ui.PullRefreshLayout pull;

    private FileAdapter adapter;
    private File currentDir;
    private boolean selecting;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);

        toolbar = findViewById(R.id.toolbar);
        crumb = findViewById(R.id.crumb);
        crumbScroll = findViewById(R.id.crumbScroll);
        selectionBar = findViewById(R.id.selectionBar);
        bottomArea = findViewById(R.id.bottomArea);
        status = findViewById(R.id.status);
        emptyView = findViewById(R.id.empty);
        list = findViewById(R.id.list);
        fab = findViewById(R.id.fab);
        progress = findViewById(R.id.statusBarProgress);

        toolbar.inflateMenu(R.menu.main);
        toolbar.setOnMenuItemClickListener(this::onMenu);
        toolbar.setNavigationOnClickListener(v -> navigateUp());

        adapter = new FileAdapter(this);
        adapter.setViewMode(Prefs.getInt(Prefs.KEY_VIEW_MODE,
                Prefs.getBool(Prefs.KEY_GRID, false) ? 2 : 0));
        adapter.setFontScale(Prefs.getInt(Prefs.KEY_FONT_SCALE, 1));
        adapter.setItemSize(Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1));
        applyLayoutManager();
        list.setAdapter(adapter);
        // big folders: no change animations, a deeper view cache and a fixed size list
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
            if (clip.isEmpty()) {
                return false;
            }
            final List<String> snapshot = new ArrayList<>(clip);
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
                                        android.text.format.Formatter.formatShortFileSize(this,
                                                fbytes)))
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

        pull = findViewById(R.id.pull);
        if (pull != null) {
            pull.setPullEnabled(Prefs.getBool(Prefs.KEY_PULL_REFRESH, true));
            pull.setIndexHoldEnabled(Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true));
            pull.setListener(new com.zfile.app.ui.PullRefreshLayout.Listener() {
                @Override
                public void onRefresh() {
                    if (bucketKind != null) {
                        loadBucket(bucketKind);
                    } else if (currentDir != null) {
                        load(currentDir);
                    }
                }

                @Override
                public void onHoldRefresh() {
                    com.zfile.app.index.IndexService.startRescan(MainActivity.this);
                    toast(getString(R.string.pull_holding));
                }
            });
        }
        // warm up the native 7-Zip backend (extract + chmod + version probe)
        Privilege.pool().execute(Native7z::available);
        App.applySystemBarAppearance(this);

        // the title is the way into favourites and common places
        attachTitleClick();
        if (getIntent() != null && getIntent().getBooleanExtra("rebuild_index", false)) {
            com.zfile.app.index.Indexer.deleteIndex();
            com.zfile.app.index.IndexService.startRebuild(this);
        } else {
            com.zfile.app.index.IndexService.startIfEmpty(this);
        }
        indexHandler.post(indexTick);
        Privilege.pool().execute(() -> {
            com.zfile.app.open.OpenHelper.prune(this);
            com.zfile.app.index.Indexer.maybeAutoRefresh();
        });
        handleIncomingArchive(getIntent());
        String preset = getIntent() == null ? null : getIntent().getStringExtra("search");
        if (preset != null && !preset.isEmpty()) {
            Intent s = new Intent(this, SearchActivity.class);
            s.putExtra(SearchActivity.EXTRA_ROOT, currentDir == null
                    ? "/" : currentDir.getAbsolutePath());
            s.putExtra(SearchActivity.EXTRA_QUERY, preset);
            startActivity(s);
        }

        applyInsets();

        askNotificationPermission();
        if (!App.hasAllFilesAccess(this)) {
            promptAllFiles();
        }

        String last = Prefs.getString(Prefs.KEY_LAST_DIR, "");
        File start = Environment.getExternalStorageDirectory();
        if (!last.isEmpty()) {
            File f = new File(last);
            if (f.isDirectory()) {
                start = f;
            }
        }
        String deepLink = getIntent() == null ? null : getIntent().getStringExtra("path");
        if (com.zfile.app.media.MediaBuckets.isBucket(deepLink)) {
            loadBucket(com.zfile.app.media.MediaBuckets.kindOf(deepLink));
            return;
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
    }


    private final android.os.Handler indexHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /** Everything dynamic shows up in the status bar: transfers, indexing, clipboard. */
    private final Runnable indexTick = new Runnable() {
        @Override
        public void run() {
            updateStatusBar();
            indexHandler.postDelayed(this, 500);
        }
    };

    private void handleIncomingArchive(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return;
        }
        Uri data = intent.getData();
        if (data == null) {
            return;
        }
        if ("file".equals(data.getScheme()) && data.getPath() != null) {
            Intent a = new Intent(this, ArchiveActivity.class);
            a.putExtra(ArchiveActivity.EXTRA_PATH, data.getPath());
            startActivity(a);
            return;
        }
        Privilege.pool().execute(() -> {
            String local = com.zfile.app.open.OpenHelper.localCopyFrom(this, data, null);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (local == null) {
                    toast(getString(R.string.toast_failed, String.valueOf(data)));
                    return;
                }
                Intent a = new Intent(this, ArchiveActivity.class);
                a.putExtra(ArchiveActivity.EXTRA_PATH, local);
                startActivity(a);
            });
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) {
            return;
        }
        setIntent(intent);
        handleIncomingArchive(intent);
        String path = intent.getStringExtra("path");
        String reveal = intent.getStringExtra("reveal");
        if (reveal != null && !reveal.isEmpty()) {
            pendingReveal = reveal;
        }
        if (com.zfile.app.media.MediaBuckets.isBucket(path)) {
            loadBucket(com.zfile.app.media.MediaBuckets.kindOf(path));
        } else if (path != null && Fs.exists(new java.io.File(path))) {
            load(new java.io.File(path));
        }
        String preset = intent.getStringExtra("search");
        if (preset != null && !preset.isEmpty()) {
            Intent s = new Intent(this, SearchActivity.class);
            s.putExtra(SearchActivity.EXTRA_ROOT, currentDir == null
                    ? "/" : currentDir.getAbsolutePath());
            s.putExtra(SearchActivity.EXTRA_QUERY, preset);
            startActivity(s);
        }
    }
    /** The home page is always a grid; folders keep whatever the user picked. */
    /** The home page is always a grid; every other screen follows the saved preference. */
    private void applyLayoutManager() {
        int mode = Prefs.getInt(Prefs.KEY_VIEW_MODE,
                Prefs.getBool(Prefs.KEY_GRID, false) ? 2 : 0);
        boolean grid = applyingHome || mode == 2;
        if (grid) {
            GridLayoutManager glm = new GridLayoutManager(this, 3);
            glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    return 1;
                }
            });
            list.setLayoutManager(glm);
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
            // the strip rides above the keyboard instead of behind it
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
        if (!applyingHome) {
            applyLayoutManager();
        }
        updateFab();
        ShizukuBinderState.invalidate();
        Privilege.refresh((ok, detail) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (currentDir != null) {
                load(currentDir);
            } else if (bucketKind == null) {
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

    // ------------------------------------------------------------- navigation

    /** Entries that only lead somewhere else: buckets and the three roots. */
    private static boolean isEntry(FileItem item) {
        return item.iconRes != 0 || com.zfile.app.media.MediaBuckets.isBucket(item.path);
    }

    private FileItem bucket(String kind, int label, int icon) {
        return new FileItem(com.zfile.app.media.MediaBuckets.SCHEME + kind,
                getString(label), true, 0, 0, false, icon);
    }
    private List<FileItem> roots() {
        List<FileItem> out = new ArrayList<>();
        // media buckets: instant, backed by the system media database
        out.add(bucket(com.zfile.app.media.MediaBuckets.MUSIC, R.string.bucket_music, R.drawable.ic_bucket_music));
        out.add(bucket(com.zfile.app.media.MediaBuckets.DOCUMENT, R.string.bucket_documents, R.drawable.ic_bucket_doc));
        out.add(bucket(com.zfile.app.media.MediaBuckets.IMAGE, R.string.bucket_images, R.drawable.ic_bucket_image));
        out.add(bucket(com.zfile.app.media.MediaBuckets.VIDEO, R.string.bucket_videos, R.drawable.ic_bucket_video));
        out.add(bucket(com.zfile.app.media.MediaBuckets.ARCHIVE, R.string.bucket_archives, R.drawable.ic_bucket_archive));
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
        loadSeq++;
        currentDir = null;
        bucketKind = null;
        bucketItems.clear();
        exitSelection();
        applyingHome = true;
        adapter.submit(roots());
        applyLayoutManager();
        buildCrumb();
        emptyView.setText(R.string.empty_dir);
        emptyView.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
        status.setText(getString(R.string.status_count, adapter.getItemCount()));
        updateDisk();
        toolbar.setTitle(getString(R.string.home) + "  ▾");
        attachTitleClick();
        updateFab();
    }

    private void load(File dir) {
        final int seq = ++loadSeq;
        currentDir = dir;
        bucketKind = null;
        bucketItems.clear();
        applyingHome = false;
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
            Collections.sort(items, (a, b) -> {
                if (a.dir != b.dir) {
                    return a.dir ? -1 : 1;
                }
                int c;
                switch (sort) {
                    case 1:
                        c = Long.compare(a.size, b.size);
                        break;
                    case 2:
                        c = Long.compare(a.modified, b.modified);
                        break;
                    case 3:
                        c = extensionOfName(a.name).compareTo(extensionOfName(b.name));
                        if (c == 0) {
                            c = a.name.compareToIgnoreCase(b.name);
                        }
                        break;
                    default:
                        c = a.name.compareToIgnoreCase(b.name);
                        break;
                }
                return desc ? -c : c;
            });
            long total = 0;
            for (FileItem i : items) {
                if (!i.dir) {
                    total += i.size;
                }
            }
            final List<FileItem> out = items;
            final long ftotal = total;
            runOnUiThread(() -> {
                if (seq != loadSeq || isFinishing() || isDestroyed()) {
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
                            if (seq != loadSeq) {
                                return;
                            }
                            if (!it.dir) {
                                continue;
                            }
                            String[] kids = new File(it.path).list();
                            if (kids != null) {
                                final int n = kids.length;
                                runOnUiThread(() -> {
                                    if (seq == loadSeq) {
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

    /** Title for a bucket kind. */
    private String bucketLabel(String kind) {
        switch (kind) {
            case com.zfile.app.media.MediaBuckets.DOCUMENT:
                return getString(R.string.bucket_documents);
            case com.zfile.app.media.MediaBuckets.IMAGE:
                return getString(R.string.bucket_images);
            case com.zfile.app.media.MediaBuckets.VIDEO:
                return getString(R.string.bucket_videos);
            case com.zfile.app.media.MediaBuckets.ARCHIVE:
                return getString(R.string.bucket_archives);
            default:
                return getString(R.string.bucket_music);
        }
    }

    /**
     * Opens a media bucket as if it were a folder: same toolbar, same selection model,
     * same bottom bar. The only difference is where the rows come from.
     */
    private void loadBucket(String kind) {
        loadSeq++;
        bucketKind = kind;
        currentDir = null;
        applyingHome = false;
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

    /** Pulls one page of a bucket and appends it to the list. */
    private void loadBucketPage(final int offset) {
        if (bucketKind == null || bucketLoading) {
            return;
        }
        bucketLoading = true;
        final String kind = bucketKind;
        final int seq = loadSeq;
        Privilege.pool().execute(() -> {
            final int count = offset == 0
                    ? com.zfile.app.media.MediaBuckets.count(this, kind) : bucketTotal;
            List<FileItem> page = com.zfile.app.media.MediaBuckets.page(this, kind,
                    offset, BUCKET_PAGE);
            if (offset == 0 && page.isEmpty()) {
                page = com.zfile.app.media.MediaBuckets.scan(this, kind, Integer.MAX_VALUE);
            }
            final List<FileItem> rows = page;
            final int total = Math.max(count, offset + rows.size());
            runOnUiThread(() -> {
                if (seq != loadSeq || !kind.equals(bucketKind)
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

    /** Applies the current sort and hands the list to the adapter. */
    private void submitBucket() {
        final int sort = Prefs.getInt(Prefs.KEY_SORT, 0);
        final boolean desc = Prefs.getBool(Prefs.KEY_SORT_DESC, false);
        Collections.sort(bucketItems, (a, b) -> {
            int c;
            switch (sort) {
                case 1:
                    c = Long.compare(a.size, b.size);
                    break;
                case 2:
                    c = Long.compare(a.modified, b.modified);
                    break;
                case 3:
                    c = extensionOfName(a.name).compareTo(extensionOfName(b.name));
                    break;
                default:
                    c = a.name.compareToIgnoreCase(b.name);
                    break;
            }
            return desc ? -c : c;
        });
        adapter.submit(new ArrayList<>(bucketItems));
        emptyView.setText(R.string.empty_dir);
        emptyView.setVisibility(bucketItems.isEmpty() ? View.VISIBLE : View.GONE);
        status.setText(getString(R.string.bucket_progress, bucketItems.size(), bucketTotal,
                Formatter.formatShortFileSize(this, bucketBytes)));
        updateTitle();
    }

    /** Called from the scroll listener: pull the next page near the end. */
    private void maybeLoadBucketMore() {
        if (bucketKind == null || bucketLoading) {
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
        if (bucketKind != null) {
            showRoots();
            return;
        }
        if (currentDir == null) {
            return;
        }
        String p = currentDir.getAbsolutePath();
        File ext = Environment.getExternalStorageDirectory();
        if ("/".equals(p) || (ext != null && p.equals(ext.getAbsolutePath()))) {
            showRoots();
            return;
        }
        File parent = currentDir.getParentFile();
        if (parent == null) {
            showRoots();
        } else {
            load(parent);
        }
    }

    private void goHome() {
        String dir = Prefs.getString(Prefs.KEY_HOME_DIR, "");
        if (!dir.isEmpty() && new File(dir).isDirectory()) {
            navigateTo(dir);
            return;
        }
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null && ext.isDirectory()) {
            load(ext);
        } else {
            showRoots();
        }
    }

    // -------------------------------------------------------------- crumb/ui

    private void buildCrumb() {
        crumb.removeAllViews();
        addCrumb(getString(R.string.home), ROOTS_MARKER,
                currentDir == null && bucketKind == null);
        if (bucketKind != null) {
            addCrumbSeparator();
            addCrumb(bucketLabel(bucketKind), null, true);
            crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
            return;
        }
        if (currentDir != null) {
            String path = currentDir.getAbsolutePath();
            if ("/".equals(path)) {
                addCrumbSeparator();
                addCrumb("/", "/", true);
            } else {
                String[] parts = path.split("/");
                StringBuilder acc = new StringBuilder();
                int added = 0;
                if (path.startsWith("/storage/emulated/")) {
                    int idx = path.indexOf("/", "/storage/emulated/".length());
                    String mid = idx < 0 ? path : path.substring(0, idx);
                    addCrumbSeparator();
                    added++;
                    addCrumb(getString(R.string.internal_storage), mid, idx < 0);
                    if (idx < 0) {
                        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
                        return;
                    }
                    String rest = path.substring(idx);
                    String[] restParts = rest.split("/");
                    StringBuilder racc = new StringBuilder(mid);
                    for (int i = 1; i < restParts.length; i++) {
                        if (restParts[i].isEmpty()) {
                            continue;
                        }
                        racc.append('/').append(restParts[i]);
                        addCrumbSeparator();
                        added++;
                        addCrumb(restParts[i], racc.toString(), false);
                    }
                    View last = crumb.getChildAt(crumb.getChildCount() - 1);
                    if (last instanceof TextView) {
                        ((TextView) last).setTypeface(Typeface.DEFAULT_BOLD);
                    }
                    crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
                    return;
                }
                for (int i = 1; i < parts.length; i++) {
                    if (parts[i].isEmpty()) {
                        continue;
                    }
                    acc.append('/').append(parts[i]);
                    addCrumbSeparator();
                    added++;
                    addCrumb(parts[i], acc.toString(), false);
                }
                if (added > 0) {
                    View last = crumb.getChildAt(crumb.getChildCount() - 1);
                    if (last instanceof TextView) {
                        ((TextView) last).setTypeface(Typeface.DEFAULT_BOLD);
                    }
                }
            }
        }
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    private void addCrumb(String label, String path, boolean current) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        tv.setTextColor(current ? 0xFF9E9E9E : 0xFF64B5F6);
        if (path != null) {
            tv.setOnClickListener(v -> {
                if (ROOTS_MARKER.equals(path)) {
                    showRoots();
                } else {
                    navigateTo(path);
                }
            });
        }
        crumb.addView(tv);
    }

    private void addCrumbSeparator() {
        TextView tv = new TextView(this);
        tv.setText("›");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding(dp(2), 0, dp(2), 0);
        tv.setTextColor(0xFF9E9E9E);
        crumb.addView(tv);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------- locations

    /** Tapping the toolbar title opens this: favourites plus common places. */
    /** The toolbar creates its title view lazily, so bind the click late. */
    private void attachTitleClick() {
        toolbar.post(() -> {
            for (int i = 0; i < toolbar.getChildCount(); i++) {
                View child = toolbar.getChildAt(i);
                if (child instanceof TextView) {
                    child.setOnClickListener(v -> showLocations());
                }
            }
        });
    }
    private void showLocations() {
        final List<String> favs = splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, ""));
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFF2A2A2A));
        panel.setBackground(bg);

        final android.widget.PopupWindow[] holder = new android.widget.PopupWindow[1];

        addLocHeader(panel, getString(R.string.loc_section_fav));
        if (favs.isEmpty()) {
            addLocNote(panel, getString(R.string.bookmark_empty));
        }
        for (final String path : favs) {
            String raw = new File(path).getName();
            final String label = raw.isEmpty() ? path : raw;
            addLocItem(panel, label, path, () -> {
                if (holder[0] != null) {
                    holder[0].dismiss();
                }
                navigateTo(path);
            });
        }

        addLocHeader(panel, getString(R.string.loc_section_common));
        File ext = android.os.Environment.getExternalStorageDirectory();
        addLocItem(panel, getString(R.string.loc_device), ext.getAbsolutePath(),
                () -> {
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    navigateTo(ext.getAbsolutePath());
                });
        for (String[] entry : commonPlaces(ext)) {
            final String path = entry[1];
            addLocItem(panel, entry[0], path, () -> {
                if (holder[0] != null) {
                    holder[0].dismiss();
                }
                navigateTo(path);
            });
        }

        addLocHeader(panel, getString(R.string.loc_section_actions));
        addLocItem(panel, getString(R.string.menu_bookmark), "", () -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            addBookmark();
        });
        addLocItem(panel, getString(R.string.loc_manage), "", () -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            showBookmarks();
        });

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(panel);

        android.widget.PopupWindow pw = new android.widget.PopupWindow(scroll,
                (int) (getResources().getDisplayMetrics().widthPixels * 0.78f),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        pw.setElevation(dp(12));
        pw.setOutsideTouchable(true);
        int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.6f);
        scroll.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        pw.setHeight(max);
        pw.showAsDropDown(toolbar, dp(12), 0);
        holder[0] = pw;
    }

    /** Name, path pairs for the places a person actually opens. */
    private List<String[]> commonPlaces(File ext) {
        String base = ext.getAbsolutePath();
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{getString(R.string.menu_download), base + "/Download"});
        out.add(new String[]{getString(R.string.loc_documents), base + "/Documents"});
        out.add(new String[]{getString(R.string.loc_pictures),
                base + "/Pictures"});
        out.add(new String[]{getString(R.string.loc_music), base + "/Music"});
        out.add(new String[]{getString(R.string.loc_movies), base + "/Movies"});
        out.add(new String[]{getString(R.string.loc_appdata), base + "/Android/data"});
        out.add(new String[]{getString(R.string.loc_root), "/"});
        return out;
    }

    private void addLocHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(14), dp(10), dp(14), dp(4));
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, 0xFF7C4DFF));
        parent.addView(tv);
    }

    private void addLocNote(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding(dp(14), dp(2), dp(14), dp(6));
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
        parent.addView(tv);
    }

    private void addLocItem(LinearLayout parent, String label, String subtitle,
                            Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(9), dp(14), dp(9));
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        TextView title = new TextView(this);
        title.setText(label);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        title.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, 0xFF222222));
        row.addView(title);

        if (!subtitle.isEmpty()) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            sub.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
            row.addView(sub);
        }

        row.setOnClickListener(v -> action.run());
        parent.addView(row);
    }
    private void addBookmark() {
        if (currentDir == null) {
            return;
        }
        List<String> items = splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, ""));
        String p = currentDir.getAbsolutePath();
        if (!items.contains(p)) {
            items.add(p);
            Prefs.putString(Prefs.KEY_BOOKMARKS, joinList(items));
        }
        toast(getString(R.string.bookmark_added));
    }

    private void showBookmarks() {
        final List<String> items = splitList(Prefs.getString(Prefs.KEY_BOOKMARKS, ""));
        if (items.isEmpty()) {
            toast(getString(R.string.bookmark_empty));
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_bookmarks)
                .setItems(items.toArray(new String[0]), (d, w) -> navigateTo(items.get(w)))
                .setNeutralButton(R.string.fav_remove, (d, w) -> {
                    Prefs.putString(Prefs.KEY_BOOKMARKS, "");
                })
                .show();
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
        toolbar.setNavigationIcon(on ? R.drawable.ic_close : R.drawable.ic_up);
        updateTitle();
    }

    private void updateTitle() {
        if (selecting && adapter.hasSelection()) {
            toolbar.setTitle(getString(R.string.selected_count, adapter.selection().size()));
            status.setText(getString(R.string.status_selected, adapter.selection().size()));
        } else if (bucketKind != null) {
            toolbar.setTitle(bucketLabel(bucketKind) + "  ▾");
            attachTitleClick();
        } else if (currentDir != null) {
            String n = displayName(currentDir);
            toolbar.setTitle(n + "  ▾");
            attachTitleClick();
        } else {
            toolbar.setTitle(getString(R.string.home) + "  ▾");
            attachTitleClick();
        }
    }

    private List<String> selectedPaths() {
        List<String> paths = new ArrayList<>();
        for (FileItem i : adapter.selectedItems()) {
            paths.add(i.path);
        }
        return paths;
    }

    /**
     * Adds paths to the clipboard. Copy appends — the button means "add to the
     * clipboard", not "replace it" — while cut starts a fresh move batch.
     */
    /** Read-only view of the clipboard, for screens that are not the browser. */
    static List<String> clipPaths() {
        return Collections.unmodifiableList(clip);
    }

    static boolean clipIsCut() {
        return clipCut;
    }

    private static void recalcClipCounts() {
        int files = 0;
        int dirs = 0;
        for (String p : clip) {
            if (new File(p).isDirectory()) {
                dirs++;
            } else {
                files++;
            }
        }
        clipFiles = files;
        clipDirs = dirs;
    }

    /** Adds paths to the clipboard from another screen. */
    static void clipAdd(List<String> paths, boolean cut) {
        if (cut) {
            clip.clear();
            clipCut = true;
        } else if (clipCut) {
            clip.clear();
            clipCut = false;
        }
        for (String p : paths) {
            if (!clip.contains(p)) {
                clip.add(p);
            }
        }
        recalcClipCounts();
    }
    private void addToClipboard(List<String> paths, boolean cut) {
        if (paths.isEmpty()) {
            return;
        }
        if (cut) {
            clip.clear();
            clipCut = true;
        } else if (clipCut) {
            // mixing a copy into a pending move would silently cancel the moves
            clip.clear();
            clipCut = false;
        }
        int added = 0;
        for (String p : paths) {
            if (clip.contains(p)) {
                continue;
            }
            clip.add(p);
            added++;
        }
        if (added == 0) {
            toast(getString(R.string.clip_already));
            return;
        }
        recalcClipCounts();
        updateFab();
        toast(getString(R.string.clip_added, added, clip.size()));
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
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();

        if (sel.size() == 1) {
            final FileItem one = sel.get(0);
            if (!one.dir) {
                labels.add(getString(R.string.menu_open_with));
                actions.add(() -> openWith(one));
            }
            if (ArchiveEngine.isArchive(one.name)) {
                labels.add(getString(R.string.menu_extract));
                actions.add(() -> confirmExtract(one));
            }
            labels.add(getString(R.string.menu_open_parent));
            actions.add(() -> revealInParent(one));
            labels.add(getString(R.string.menu_info));
            actions.add(() -> showInfo(one));
        }
        labels.add(getString(R.string.menu_compress));
        actions.add(() -> askCompress(selectedPaths()));
        labels.add(getString(R.string.select_all));
        actions.add(() -> {
            adapter.selectAll();
            updateSelectionUi();
        });
        labels.add(getString(R.string.menu_invert));
        actions.add(() -> {
            adapter.invertSelection();
            if (!adapter.hasSelection()) {
                exitSelection();
            } else {
                updateSelectionUi();
            }
        });

        new MaterialAlertDialogBuilder(this)
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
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
        if (com.zfile.app.media.MediaBuckets.isBucket(item.path)) {
            loadBucket(com.zfile.app.media.MediaBuckets.kindOf(item.path));
            return;
        }
        if (item.dir) {
            load(new File(item.path));
        } else if (com.zfile.app.install.ApkInstaller.isPackage(item.name)) {
            com.zfile.app.install.ApkInstaller.open(this, item.path, item.name);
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
        if (isEntry(item)) {
            return;                 // entry points are not files: no file actions
        }
        if (selecting) {
            toggleSelection(item);
            return;
        }
        showItemSheet(item);
    }

    /** Long press on the icon enters multi-select directly, in every view mode. */
    @Override
    public void onIconLongClick(FileItem item) {
        if (isEntry(item)) {
            return;
        }
        if (!selecting) {
            enterSelection(item);
        } else {
            toggleSelection(item);
        }
    }

    /** Tap on the leading icon: same as long press — enter / toggle multi-select. */
    @Override
    public void onIconClick(FileItem item) {
        toggleSelection(item);
    }

    private void toggleSelection(FileItem item) {
        if (isEntry(item)) {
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

    /** Long press opens the operations for that item. */
    private void showItemSheet(final FileItem item) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();

        if (!item.dir) {
            labels.add(getString(R.string.menu_open_with));
            actions.add(() -> openWith(item));
        }
        if (ArchiveEngine.isArchive(item.name)) {
            labels.add(getString(R.string.menu_extract));
            actions.add(() -> confirmExtract(item));
        }
        labels.add(getString(R.string.menu_rename));
        actions.add(() -> promptRename(item));
        labels.add(getString(R.string.menu_open_parent));
        actions.add(() -> revealInParent(item));
        labels.add(getString(R.string.menu_copy));
        actions.add(() -> addToClipboard(Collections.singletonList(item.path), false));
        labels.add(getString(R.string.menu_cut));
        actions.add(() -> addToClipboard(Collections.singletonList(item.path), true));
        if (!item.dir) {
            labels.add(getString(R.string.menu_compress));
            actions.add(() -> askCompress(Collections.singletonList(item.path)));
        }
        labels.add(getString(R.string.menu_delete));
        actions.add(() -> confirmDelete(Collections.singletonList(item.path)));
        labels.add(getString(R.string.menu_info));
        actions.add(() -> showInfo(item));
        labels.add(getString(R.string.multi_select));
        actions.add(() -> enterSelection(item));

        new MaterialAlertDialogBuilder(this)
                .setTitle(item.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    /** Text in our editor, everything else through the platform default handler. */
    /** Jumps to the folder holding a file and selects it there. */
    private void revealInParent(FileItem item) {
        File parent = new File(item.path).getParentFile();
        if (parent == null || !Fs.exists(parent)) {
            toast(getString(R.string.toast_failed, item.path));
            return;
        }
        pendingReveal = item.path;
        load(parent);
    }

    /** Applied after a load: select and scroll to the revealed row. */
    private void applyPendingReveal() {
        if (pendingReveal == null) {
            return;
        }
        final String target = pendingReveal;
        pendingReveal = null;
        for (FileItem it : adapter.allItems()) {
            if (it.path.equals(target)) {
                enterSelection(it);
                int index = adapter.allItems().indexOf(it);
                if (index >= 0) {
                    list.scrollToPosition(index);
                }
                return;
            }
        }
    }
    private void openWith(FileItem item) {
        if (com.zfile.app.media.MediaBuckets.isBucket(item.path)) {
            loadBucket(com.zfile.app.media.MediaBuckets.kindOf(item.path));
            return;
        }
        com.zfile.app.open.OpenHelper.open(this, item.path, item.name);
    }
    // ---------------------------------------------------------------- menu

    private boolean onMenu(MenuItem mi) {
        int id = mi.getItemId();
        if (id == R.id.action_refresh) {
            if (bucketKind != null) {
                loadBucket(bucketKind);
            } else if (currentDir != null) {
                load(currentDir);
            } else {
                showRoots();
            }
        } else if (id == R.id.action_view) {
            showViewSort();
                } else if (id == R.id.action_search) {
            Intent s = new Intent(this, SearchActivity.class);
            s.putExtra(SearchActivity.EXTRA_ROOT,
                    currentDir == null ? "/" : currentDir.getAbsolutePath());
            startActivity(s);
        } else if (id == R.id.action_jump) {
            promptJump();
        } else if (id == R.id.action_bookmark) {
            addBookmark();
                                } else if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
        } else if (id == R.id.action_about) {
            startActivity(new Intent(this, AboutActivity.class));
        } else {
            return false;
        }
        return true;
    }

    /** FAB menu: plain "new" when the clipboard is empty, action list when it is not. */
    private void showFabMenu() {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();

        labels.add(getString(R.string.menu_new_folder));
        actions.add(this::promptNewFolder);

        if (clip.isEmpty()) {
            labels.add(getString(R.string.new_text_file));
            actions.add(this::promptNewTextFile);
        } else {
            labels.add(getString(R.string.menu_paste) + " (" + clip.size() + ")");
            actions.add(this::doPaste);
            labels.add(getString(R.string.compress_here));
            actions.add(this::compressCurrentSelectionOrHere);
            labels.add(getString(R.string.clipboard_title) + " (" + clip.size() + ")");
            actions.add(this::showClipboard);
        }

        new MaterialAlertDialogBuilder(this)
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    /**
     * Long press on the FAB: pack the clipboard into <first item>.zip right here, at the
     * fastest level. No dialog, no options — that is the whole point of the gesture.
     */
    /** Recursive size of a path, using the same routing as the browser. */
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
        if (clip.isEmpty() || currentDir == null) {
            return;
        }
        String base = new File(clip.get(0)).getName();
        if (base.isEmpty()) {
            base = "archive";
        }
        final String zipFmt = "7z".equals(Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip"))
                ? "7z" : "zip";
        File out = new File(currentDir, base + "." + zipFmt);
        int i = 1;
        while (out.exists()) {
            out = new File(currentDir, base + " (" + (++i) + ")." + zipFmt);
        }
        final List<File> files = new ArrayList<>();
        for (String p : clip) {
            files.add(new File(p));
        }
        final File target = out;
        final File dir = currentDir;
        exitSelection();
        startBusy();
        progress.setIndeterminate(false);
        Privilege.pool().execute(() -> {
            try {
                ArchiveEngine.Progress cb = (pct, nm) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true));
                ArchiveEngine.createArchive(files, target, zipFmt, 1, null, false, cb);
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
    /** Compress whatever is selected, or the clipboard, or just the folder itself. */
    private void compressCurrentSelectionOrHere() {
        List<String> targets = selectedPaths();
        if (targets.isEmpty() && !clip.isEmpty()) {
            targets = new ArrayList<>(clip);
        }
        if (targets.isEmpty() && currentDir != null) {
            targets = Collections.singletonList(currentDir.getAbsolutePath());
        }
        askCompress(targets);
    }

    /** Rows listed per expanded folder; the value comes from settings. */
    private int clipPreview() {
        return Math.max(1, Prefs.getInt(Prefs.KEY_CLIP_EXPAND, 5));
    }

    /**
     * Clipboard panel: one row per pending item. A folder expands on a tap of the whole
     * row; its children are read-only and capped at five.
     */
    private void showClipboard() {
        if (clip.isEmpty()) {
            toast(getString(R.string.clipboard_empty));
            return;
        }
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(4), dp(8), dp(4), dp(8));
        for (String path : new ArrayList<>(clip)) {
            list.addView(buildClipRow(path, 0, false));
        }

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(list);

        final androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.clipboard_title) + " (" + clip.size() + ")")
                .setView(scroll)
                .setNeutralButton(R.string.clipboard_clear, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(v -> {
                    clip.clear();
                    clipCut = false;
                    recalcClipCounts();
                    updateFab();
                    dlg.dismiss();
                }));
        dlg.show();
    }

    /** One row plus, for folders, the hidden container its children land in. */
    private View buildClipRow(final String path, final int depth, final boolean child) {
        final File file = new File(path);
        final boolean dir = file.isDirectory();

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12 + depth * 16), dp(8), dp(8), dp(8));
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        TextView badge = new TextView(this);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        badge.setGravity(android.view.Gravity.CENTER);
        badge.setTextColor(0xFFFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(4));
        if (dir) {
            bg.setColor(0xFF0F6E6E);
            badge.setText("DIR");
        } else {
            String ext = extensionOfName(file.getName());
            bg.setColor(FileAdapter.colorForExt(ext));
            badge.setText(ext);
        }
        badge.setBackground(bg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(34), dp(20));
        blp.rightMargin = dp(10);
        row.addView(badge, blp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(file.getName().isEmpty() ? path : file.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        name.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, 0xFF222222));
        texts.addView(name);

        TextView sub = new TextView(this);
        sub.setText(dir ? path : path + "  ·  "
                + android.text.format.Formatter.formatShortFileSize(this, file.length()));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        sub.setMaxLines(1);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        sub.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
        texts.addView(sub);
        row.addView(texts);

        if (!child) {
            TextView remove = new TextView(this);
            remove.setText("✕");
            remove.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            remove.setPadding(dp(10), dp(4), dp(12), dp(4));
            remove.setTextColor(0xFFB00020);
            remove.setOnClickListener(v -> {
                clip.remove(path);
                if (clip.isEmpty()) {
                    clipCut = false;
                }
                recalcClipCounts();
                updateFab();
                android.view.ViewGroup p = (android.view.ViewGroup) wrapper.getParent();
                if (p != null) {
                    p.removeView(wrapper);
                    if (clip.isEmpty()) {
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

    /** Tap a folder row to expand (first five children) or collapse it again. */
    private void toggleGroup(final LinearLayout group, final String path, final int depth) {
        if (group.getVisibility() == View.VISIBLE) {
            group.setVisibility(View.GONE);
            group.removeAllViews();
            return;
        }
        group.setVisibility(View.VISIBLE);
        group.removeAllViews();
        group.addView(noteRow(R.string.loading));

        Privilege.pool().execute(() -> {
            final List<FileItem> kids = Fs.list(new File(path), false);
            runOnUiThread(() -> {
                group.removeAllViews();
                if (kids.isEmpty()) {
                    group.addView(noteRow(R.string.empty_dir));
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

    private TextView noteRow(int res) {
        return noteRow(res, 0);
    }

    private TextView noteRow(int res, int arg) {
        TextView tv = new TextView(this);
        tv.setText(arg == 0 ? getString(res) : getString(res, arg));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(28), dp(6), dp(12), dp(6));
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
        return tv;
    }

    private static String extensionOfName(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "?";
        }
        String ext = name.substring(dot + 1).toUpperCase(java.util.Locale.ROOT);
        return ext.length() > 4 ? ext.substring(0, 4) : ext;
    }
    /** Swaps the FAB between "new" and "pending clipboard"; the count lives in the strip. */
    private void updateFab() {
        if (adapter != null) {
            adapter.setClip(clip, clipCut);
        }
        if (fab != null) {
            // "new folder / new text file" only means something inside a real folder
            boolean selecting2 = selecting && adapter.hasSelection();
            boolean meaningful = !applyingHome && bucketKind == null;
            fab.setVisibility(selecting2 || !Prefs.getBool(Prefs.KEY_SHOW_FAB, true)
                    || !meaningful ? View.GONE : View.VISIBLE);
            boolean pending = !clip.isEmpty();
            fab.setImageResource(pending ? R.drawable.ic_more_vertical : R.drawable.ic_add);
            fab.setContentDescription(getString(pending
                    ? R.string.clipboard_title : R.string.fab_new));
        }
        updateStatusBar();
    }

    private boolean busy;
    private String busyLabel;

    /**
     * The one status bar under the breadcrumb. Priority: an operation in flight, then a
     * running index build, then whatever waits in the clipboard.
     */
    /** Volume usage of the current folder, written out in the bottom bar. */
    private void updateDisk() {
        TextView label = findViewById(R.id.diskText);
        if (label == null) {
            return;
        }
        try {
            String path;
            if (currentDir == null) {
                File ext = android.os.Environment.getExternalStorageDirectory();
                path = ext == null ? "/data" : ext.getAbsolutePath();
            } else {
                path = currentDir.getAbsolutePath();
            }
            android.os.StatFs stat = new android.os.StatFs(path);
            long total = stat.getBlockCountLong() * stat.getBlockSizeLong();
            long free = stat.getAvailableBlocksLong() * stat.getBlockSizeLong();
            if (total <= 0) {
                label.setVisibility(View.GONE);
                return;
            }
            label.setVisibility(View.VISIBLE);
            label.setText(getString(R.string.disk_text, fmtSize(free), fmtSize(total)));
        } catch (Throwable e) {
            label.setVisibility(View.GONE);
        }
    }

    private static String fmtSize(long bytes) {
        return android.text.format.Formatter.formatShortFileSize(
                App.ctx(), bytes);
    }
    private void updateStatusBar() {
        View bar = findViewById(R.id.statusBar);
        TextView text = findViewById(R.id.statusBarText);
        TextView a1 = findViewById(R.id.statusBarAction1);
        TextView a2 = findViewById(R.id.statusBarAction2);
        if (bar == null || text == null) {
            return;
        }
        a1.setVisibility(View.GONE);
        a2.setVisibility(View.GONE);
        a1.setOnClickListener(null);
        a2.setOnClickListener(null);

        if (busy) {
            bar.setVisibility(View.VISIBLE);
            text.setText(busyLabel == null ? getString(R.string.loading) : busyLabel);
            return;
        }

        if (com.zfile.app.index.Indexer.isRunning()) {
            int done = com.zfile.app.index.Indexer.runningDirs()
                    + com.zfile.app.index.Indexer.runningFiles();
            bar.setVisibility(View.VISIBLE);
            text.setText(getString(R.string.index_strip, String.valueOf(done)));
            a1.setVisibility(View.VISIBLE);
            a1.setText(R.string.cancel);
            a1.setOnClickListener(v -> startService(new Intent(this,
                    com.zfile.app.index.IndexService.class)
                    .setAction(com.zfile.app.index.IndexService.ACTION_CANCEL)));
            return;
        }

        if (clip.isEmpty()) {
            bar.setVisibility(View.GONE);
            return;
        }
        bar.setVisibility(View.VISIBLE);
        text.setText(getString(R.string.clip_count, clipFiles, clipDirs));
        a1.setVisibility(View.VISIBLE);
        a1.setText(R.string.menu_paste_short);
        a1.setOnClickListener(v -> doPaste());
        a2.setVisibility(View.VISIBLE);
        a2.setText(R.string.clipboard_clear);
        a2.setOnClickListener(v -> {
            clip.clear();
            clipCut = false;
            recalcClipCounts();
            updateFab();
        });
    }

    private void promptJump() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint(R.string.path_hint);
        if (currentDir != null) {
            et.setText(currentDir.getAbsolutePath());
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_jump)
                .setView(et)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) ->
                        navigateTo(et.getText().toString().trim()))
                .show();
    }

    /** Popup panel: two labelled rows of icon buttons. */
    /** Rebuilds the panel in place so a tap highlights instantly. */
    private interface Repaint {
        void run();
    }

    private void showViewSort() {
        final android.widget.FrameLayout holder = new android.widget.FrameLayout(this);
        final Repaint[] repaint = new Repaint[1];
        repaint[0] = () -> {
            holder.removeAllViews();
            holder.addView(buildViewSortPanel(repaint[0]));
        };
        repaint[0].run();
        new MaterialAlertDialogBuilder(this)
                .setView(holder)
                .show();
    }

    private View buildViewSortPanel(final Repaint repaint) {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding((int) (d * 16), (int) (d * 12), (int) (d * 16), (int) (d * 16));

        int mode = adapter.viewMode();
        int sort = Prefs.getInt(Prefs.KEY_SORT, 0);
        boolean desc = Prefs.getBool(Prefs.KEY_SORT_DESC, false);
        boolean hidden = Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false);

        panel.addView(groupLabel(getString(R.string.vs_view)));
        LinearLayout viewRow = iconRow();
        addOption(this, viewRow, R.drawable.ic_vs_detail, R.string.view_detail, mode == 0, () -> {
            setViewMode(0);
            repaint.run();
        });
        addOption(this, viewRow, R.drawable.ic_vs_compact, R.string.view_compact, mode == 1, () -> {
            setViewMode(1);
            repaint.run();
        });
        addOption(this, viewRow, R.drawable.ic_vs_grid, R.string.view_grid, mode == 2, () -> {
            setViewMode(2);
            repaint.run();
        });
        addOption(this, viewRow, R.drawable.ic_vs_hidden, R.string.view_hidden, hidden, () -> {
            Prefs.putBool(Prefs.KEY_SHOW_HIDDEN, !Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false));
            if (currentDir != null) {
                load(currentDir);
            }
            repaint.run();
        });
        panel.addView(viewRow);

        panel.addView(groupLabel(getString(R.string.vs_sort)));
        LinearLayout sortRow = iconRow();
        addOption(this, sortRow, R.drawable.ic_vs_name, R.string.sort_name, sort == 0, () -> {
            setSort(0);
            repaint.run();
        });
        addOption(this, sortRow, R.drawable.ic_vs_size, R.string.sort_size, sort == 1, () -> {
            setSort(1);
            repaint.run();
        });
        addOption(this, sortRow, R.drawable.ic_vs_date, R.string.sort_date, sort == 2, () -> {
            setSort(2);
            repaint.run();
        });
        addOption(this, sortRow, R.drawable.ic_vs_type, R.string.sort_type, sort == 3, () -> {
            setSort(3);
            repaint.run();
        });
        addOption(this, sortRow, R.drawable.ic_vs_desc, R.string.sort_order, desc, () -> {
            Prefs.putBool(Prefs.KEY_SORT_DESC, !Prefs.getBool(Prefs.KEY_SORT_DESC, false));
            if (bucketKind != null) {
                submitBucket();
            } else if (currentDir != null) {
                load(currentDir);
            }
            repaint.run();
        });
        panel.addView(sortRow);

        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(d * 20);
        bg.setColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFF2A2A2A));
        panel.setBackground(bg);
        return panel;
    }
    private void setSort(int sort) {
        Prefs.putInt(Prefs.KEY_SORT, sort);
        if (bucketKind != null) {
            submitBucket();
        } else if (currentDir != null) {
            load(currentDir);
        }
    }

    private TextView groupLabel(String text) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, 0xFFEEEEEE));
        tv.setPadding(0, (int) (d * 8), 0, (int) (d * 6));
        return tv;
    }

    private LinearLayout iconRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private static void addOption(android.app.Activity a, LinearLayout row, int icon,
                                  int label, boolean active, Runnable action) {
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        cell.setPadding(0, (int) (d * 8), 0, (int) (d * 8));
        cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        int tint = active
                ? com.google.android.material.color.MaterialColors.getColor(a,
                com.google.android.material.R.attr.colorPrimary, 0xFF6B2FD6)
                : com.google.android.material.color.MaterialColors.getColor(a,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF999999);

        android.widget.ImageView iv = new android.widget.ImageView(a);
        iv.setImageResource(icon);
        iv.setColorFilter(tint);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                (int) (d * 24), (int) (d * 24));
        iv.setLayoutParams(ilp);
        cell.addView(iv);

        TextView tv = new TextView(a);
        tv.setText(label);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextColor(tint);
        tv.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = (int) (d * 4);
        tv.setLayoutParams(tlp);
        cell.addView(tv);

        if (active) {
            tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
            android.graphics.drawable.GradientDrawable pill =
                    new android.graphics.drawable.GradientDrawable();
            pill.setCornerRadius(d * 10);
            pill.setColor((tint & 0x00FFFFFF) | 0x33000000);
            cell.setBackground(pill);
        }

        cell.setOnClickListener(v -> action.run());
        row.addView(cell);
    }

    // ----------------------------------------------------------- file ops

    private void promptNewFolder() {
        if (currentDir == null) {
            return;
        }
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint(R.string.folder_name);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_new_folder)
                .setView(et)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) {
                        return;
                    }
                    File target = new File(currentDir, name);
                    Privilege.pool().execute(() -> {
                        boolean ok = Fs.mkdir(target);
                        runOnUiThread(() -> {
                            if (!ok) {
                                toast(getString(R.string.toast_failed, "mkdir " + name));
                            }
                            load(currentDir);
                        });
                    });
                })
                .show();
    }

    private void promptNewTextFile() {
        if (currentDir == null) {
            return;
        }
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint("untitled.txt");
        et.setText("untitled.txt");
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.new_text_file)
                .setView(et)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) {
                        return;
                    }
                    if (!name.toLowerCase().endsWith(".txt")) {
                        name = name + ".txt";
                    }
                    final String fileName = name;
                    File target = new File(currentDir, fileName);
                    Privilege.pool().execute(() -> {
                        boolean ok = Fs.createFile(target);
                        runOnUiThread(() -> {
                            if (!ok) {
                                toast(getString(R.string.toast_failed, fileName));
                            }
                            load(currentDir);
                        });
                    });
                })
                .show();
    }
    private void promptRename(FileItem item) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(item.name);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_rename)
                .setView(et)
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
                            com.zfile.app.index.Indexer.forgetTree(src.getAbsolutePath());
                            com.zfile.app.index.Indexer.updatePath(dst.getAbsolutePath());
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
        startBusy();
        exitSelection();
        Privilege.pool().execute(() -> {
            int done = 0;
            final List<String> deleted = new ArrayList<>();
            for (String p : paths) {
                if (Fs.delete(new File(p))) {
                    done++;
                    deleted.add(p);
                    com.zfile.app.index.Indexer.forgetTree(p);
                }
            }
            final int fdone = done;
            runOnUiThread(() -> {
                if (!deleted.isEmpty() && clip.removeAll(deleted)) {
                    if (clip.isEmpty()) {
                        clipCut = false;
                    }
                    recalcClipCounts();
                    updateFab();
                }
                stopBusy();
                toast(getString(R.string.toast_deleted, fdone));
                refreshCurrent();
            });
        });
    }

    private void refreshCurrent() {
        if (currentDir != null) {
            load(currentDir);
        } else if (bucketKind != null) {
            loadBucket(bucketKind);
        }
    }

    private void startBusy() {
        startBusy(getString(R.string.loading));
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
        if (clip.isEmpty() || currentDir == null) {
            return;
        }
        final List<String> srcs = new ArrayList<>(clip);
        final boolean cut = clipCut;
        final File dest = currentDir;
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
        startBusy();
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
                        com.zfile.app.index.Indexer.forgetTree(src.getAbsolutePath());
                    }
                    com.zfile.app.index.Indexer.updatePath(dst.getAbsolutePath());
                }
            }
            final int fdone = done;
            runOnUiThread(() -> {
                if (cut && !succeeded.isEmpty()) {
                    clip.removeAll(succeeded);
                    if (clip.isEmpty()) {
                        clipCut = false;
                    }
                    recalcClipCounts();
                    updateFab();
                }
                stopBusy();
                toast(getString(cut ? R.string.toast_moved : R.string.toast_copied, fdone));
                load(dest);
            });
        });
    }

    // ------------------------------------------------------------- archive

    private void confirmExtract(FileItem item) {
        String base = ArchiveEngine.baseName(item.name);
        String[] opts = {
                getString(R.string.extract_here),
                getString(R.string.extract_to_sub, base),
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_extract)
                .setItems(opts, (d, w) -> {
                    File dest = (w == 1) ? new File(item.parent(), base)
                            : new File(item.parent());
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
        startBusy();
        progress.setIndeterminate(false);
        final File archive = new File(item.path);
        Privilege.pool().execute(() -> {
            try {
                int n = ArchiveEngine.extract(archive, dest, ow, null, null, (pct, name) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                com.zfile.app.index.Indexer.updatePath(dest.getAbsolutePath());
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
                .setView(et)
                .setNegativeButton(R.string.cancel, (d, w) ->
                        toast(getString(R.string.toast_failed, String.valueOf(cause.getMessage()))))
                .setPositiveButton(R.string.ok, (d, w) -> {
                    String pw = et.getText().toString();
                    startBusy();
                    progress.setIndeterminate(false);
                    Privilege.pool().execute(() -> {
                        try {
                            int n = ArchiveEngine.extract(archive, dest, ow, pw, null, (pct, nm) ->
                                    runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                            com.zfile.app.index.Indexer.updatePath(dest.getAbsolutePath());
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

        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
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
        final android.widget.Spinner fmt = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> fa = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, formats);
        fmt.setAdapter(fa);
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
        final android.widget.Spinner lvl = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> la = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, levelNames);
        lvl.setAdapter(la);
        lvl.setSelection(defaultIndex);
        box.addView(labelled(getString(R.string.compress_level), lvl));

        final EditText pw = new EditText(this);
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setHint(R.string.password_optional);
        box.addView(pw);

        final android.widget.CheckBox mhe = new android.widget.CheckBox(this);
        mhe.setText(R.string.encrypt_names);
        box.addView(mhe);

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

    private android.view.View labelled(String label, android.view.View child) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
        row.addView(tv);
        row.addView(child);
        return row;
    }

    private void runCompress(List<String> paths, String format, int level, String password,
                             boolean encryptNames, String baseName) {
        if (paths.isEmpty()) {
            return;
        }
        final File targetDir = currentDir != null
                ? currentDir : new File(paths.get(0)).getParentFile();
        if (targetDir == null) {
            return;
        }
        String name = baseName;
        if (name.isEmpty()) {
            name = getString(R.string.compressed_name);
        }
        for (String ext : new String[]{".7z", ".zip", ".tar", ".gz", ".xz", ".bz2"}) {
            if (name.toLowerCase(java.util.Locale.ROOT).endsWith(ext)) {
                name = name.substring(0, name.length() - ext.length());
            }
        }
        final File out = new File(targetDir, name + "." + format);
        if (out.exists()) {
            toast(getString(R.string.toast_failed, getString(R.string.file_exists)));
            return;
        }
        startBusy();
        exitSelection();
        progress.setIndeterminate(false);
        final List<File> files = new ArrayList<>();
        for (String p : paths) {
            files.add(new File(p));
        }
        final String fmt = format;
        final int lv = level;
        final String pwd = password;
        final boolean mhe = encryptNames;
        Privilege.pool().execute(() -> {
            try {
                ArchiveEngine.Progress cb = (pct, nm) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true));
                ArchiveEngine.createArchive(files, out, fmt, lv, pwd, mhe, cb);
                com.zfile.app.index.Indexer.updatePath(out.getAbsolutePath());
                if (Prefs.getBool(Prefs.KEY_DELETE_AFTER_COMPRESS, false)) {
                    for (File src : files) {
                        if (Fs.delete(src)) {
                            com.zfile.app.index.Indexer.forgetTree(src.getAbsolutePath());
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
        String p = dir.getAbsolutePath();
        if (p.startsWith("/storage/emulated/") && p.indexOf('/', "/storage/emulated/".length()) < 0) {
            return getString(R.string.internal_storage);
        }
        String n = dir.getName();
        return n.isEmpty() ? "/" : n;
    }

    private void showInfo(FileItem item) {
        File f = new File(item.path);
        String base = f.getAbsolutePath()
                + "\n\n" + (item.dir ? "-" : Formatter.formatFileSize(this, item.size))
                + "\n" + android.text.format.DateFormat.format("yyyy-MM-dd HH:mm:ss", item.modified)
                + "\nread=" + f.canRead() + " write=" + f.canWrite() + " exec=" + f.canExecute();
        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle(item.name)
                .setMessage(base + (item.dir ? "\n\n" + getString(R.string.calc_size) : ""))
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
            if (i.dir) {
                total += dirSize(new File(i.path), depth + 1);
            } else {
                total += i.size;
            }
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
        if (bucketKind != null) {
            showRoots();
            return;
        }
        if (currentDir != null) {
            navigateUp();
            return;
        }
        super.onBackPressed();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
