package com.zfile.app;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zfile.app.index.FileIndex;
import com.zfile.app.index.IndexService;
import com.zfile.app.index.Indexer;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dedicated search screen with three engines:
 *
 * <ol>
 *   <li><b>local index</b> — our own SQLite table, built once by {@link Indexer}; closest
 *       thing to an "everything" search and covers hidden/non-media paths</li>
 *   <li><b>MediaStore</b> — the platform's own index; instant, maintained by the system</li>
 *   <li><b>filesystem walk</b> — always correct, no setup, slowest</li>
 * </ol>
 *
 * Results stream in and any in-flight work is cancelled the moment the query changes or
 * the screen is left.
 */
public class SearchActivity extends AppCompatActivity implements FileAdapter.Listener {

    public static final String EXTRA_ROOT = "root";
    public static final String EXTRA_QUERY = "q";

    private static final int ENGINE_INDEX = 0;
    private static final int ENGINE_MEDIASTORE = 1;
    private static final int ENGINE_WALK = 2;

    private static final int F_FOLDER = 0;
    private static final int F_APK = 1;
    private static final int F_ARCHIVE = 2;
    private static final int F_MEDIA = 3;
    private static final int F_DOC = 4;

    private static final String[] APK_EXT = {".apk", ".xapk", ".apks"};
    private static final String[] ARCHIVE_EXT = {".zip", ".7z", ".rar", ".tar", ".gz", ".xz",
            ".bz2", ".zst", ".lz4", ".tgz", ".txz", ".jar"};
    private static final String[] MEDIA_EXT = {".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp",
            ".heic", ".avif", ".mp4", ".mkv", ".avi", ".mov", ".webm", ".mp3", ".flac",
            ".wav", ".m4a", ".ogg", ".opus", ".aac"};
    private static final String[] DOC_EXT = {".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt",
            ".pptx", ".txt", ".md", ".epub", ".csv", ".json", ".xml", ".log"};

    private EditText input;
    private FileAdapter adapter;
    private LinearProgressIndicator progress;
    private TextView status;
    private TextView empty;
    private LinearLayout chips;

    private File root;
    private final Set<Integer> filters = new HashSet<>();
    private int engine = ENGINE_INDEX;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AtomicBoolean token = new AtomicBoolean(true);
    private int found;
    private boolean indexRebuildRequested;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_search);
        App.applySystemBarAppearance(this);

        String start = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_ROOT);
        root = (start != null && new File(start).isDirectory())
                ? new File(start)
                : Environment.getExternalStorageDirectory();

        if (Indexer.rows() == 0) {
            engine = ENGINE_MEDIASTORE;          // nothing indexed yet
        } else {
            engine = Prefs.getInt(Prefs.KEY_SEARCH_ENGINE, ENGINE_INDEX);
        }

        View searchBar = findViewById(R.id.searchBar);
        searchBar.setBackground(com.zfile.app.ui.UiStyle.roundRect(
                com.zfile.app.ui.UiStyle.surfaceContainerHigh(this),
                com.zfile.app.ui.UiStyle.dp(this, 26)));

        input = findViewById(R.id.input);
        RecyclerView list = findViewById(R.id.list);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.status);
        empty = findViewById(R.id.empty);
        chips = findViewById(R.id.chips);

        adapter = new FileAdapter(this);
        adapter.setViewMode(0);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        final View btnClear = findViewById(R.id.btnClear);
        btnClear.setVisibility(View.GONE);
        btnClear.setOnClickListener(v -> input.setText(""));

        View rootView = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, App.bottomInset(insets));
            return WindowInsetsCompat.CONSUMED;
        });

        buildChips();
        String preset = getIntent() == null ? null
                : getIntent().getStringExtra(EXTRA_QUERY);
        if (preset != null && !preset.isEmpty()) {
            input.setText(preset);
            input.setSelection(preset.length());
            handler.postDelayed(() -> start(preset), 120);
        }
        input.requestFocus();
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                btnClear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                handler.removeCallbacks(debounce);
                handler.postDelayed(debounce, 200);
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                handler.removeCallbacks(debounce);
                start(input.getText().toString().trim());
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager)
                                getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                }
                return true;
            }
            return false;
        });
        status.setText(engine == ENGINE_INDEX
                ? ageLabel(this) + "  ·  " + root.getAbsolutePath()
                : root.getAbsolutePath());
    }

    private final Runnable debounce = () -> start(input.getText().toString().trim());

    // ------------------------------------------------------------------ chips

    private void buildChips() {
        chips.removeAllViews();
        addChip(engineLabel(), -1);
        addChip(getString(R.string.chip_folders), F_FOLDER);
        addChip("APK", F_APK);
        addChip(getString(R.string.chip_archives), F_ARCHIVE);
        addChip(getString(R.string.chip_media), F_MEDIA);
        addChip(getString(R.string.chip_docs), F_DOC);
    }

    private String engineLabel() {
        switch (engine) {
            case ENGINE_INDEX:
                return getString(R.string.engine_index);
            case ENGINE_MEDIASTORE:
                return getString(R.string.engine_mediastore);
            default:
                return getString(R.string.engine_walk);
        }
    }

    private void addChip(String label, final int filter) {
        float d = getResources().getDisplayMetrics().density;
        boolean active = filter == -1 || filters.contains(filter);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(android.graphics.Typeface.create(
                active ? "sans-serif-medium" : "sans-serif",
                android.graphics.Typeface.NORMAL));
        tv.setPadding((int) (d * 14), (int) (d * 7), (int) (d * 14), (int) (d * 7));
        if (active) {
            tv.setBackground(com.zfile.app.ui.UiStyle.ripple(this,
                    com.zfile.app.ui.UiStyle.secondaryContainer(this), 14));
            tv.setTextColor(com.zfile.app.ui.UiStyle.onSecondaryContainer(this));
        } else {
            android.graphics.drawable.GradientDrawable bg =
                    com.zfile.app.ui.UiStyle.roundRectStroke(
                            com.zfile.app.ui.UiStyle.surfaceContainerLow(this),
                            com.zfile.app.ui.UiStyle.outlineVariant(this),
                            d, d * 14);
            tv.setBackground(bg);
            tv.setTextColor(com.zfile.app.ui.UiStyle.onSurfaceVariant(this));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = (int) (d * 8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            if (filter == -1) {
                engine = (engine + 1) % 3;
                Prefs.putInt(Prefs.KEY_SEARCH_ENGINE, engine);
            } else if (!filters.remove(filter)) {
                filters.add(filter);
            }
            buildChips();
            start(input.getText().toString().trim());
        });
        chips.addView(tv);
    }

    // ----------------------------------------------------------------- search

    private void start(String query) {
        token.set(true);
        final AtomicBoolean mine = new AtomicBoolean(false);
        token = mine;
        found = 0;
        markHighlight();
        adapter.submit(new ArrayList<>());
        empty.setVisibility(View.GONE);
        if (query.isEmpty()) {
            progress.setVisibility(View.GONE);
            status.setText(engine == ENGINE_INDEX
                    ? ageLabel(this) + "  ·  " + root.getAbsolutePath()
                    : root.getAbsolutePath());
            return;
        }
        String q = query.toLowerCase(Locale.ROOT);
        progress.setVisibility(View.VISIBLE);
        status.setText(getString(R.string.searching, engineLabel()));

        switch (engine) {
            case ENGINE_INDEX:
                searchIndex(q, mine);
                break;
            case ENGINE_MEDIASTORE:
                searchMediaStore(q, mine);
                break;
            default:
                searchTree(q, mine);
                break;
        }
    }

    private boolean allowed(String name, boolean dir) {
        String n = name.toLowerCase(Locale.ROOT);
        if (filters.isEmpty()) {
            return true;
        }
        if (dir && filters.contains(F_FOLDER)) {
            return true;
        }
        if (hasExt(n, APK_EXT) && filters.contains(F_APK)) {
            return true;
        }
        if (hasExt(n, ARCHIVE_EXT) && filters.contains(F_ARCHIVE)) {
            return true;
        }
        if (hasExt(n, MEDIA_EXT) && filters.contains(F_MEDIA)) {
            return true;
        }
        return hasExt(n, DOC_EXT) && filters.contains(F_DOC);
    }

    private static boolean hasExt(String name, String[] exts) {
        for (String e : exts) {
            if (name.endsWith(e)) {
                return true;
            }
        }
        return false;
    }

    private void searchIndex(final String query, final AtomicBoolean mine) {
        if (Indexer.isRunning()) {
            progress.setVisibility(View.VISIBLE);
            status.setText(getString(R.string.index_running_status,
                    String.valueOf(Indexer.runningDirs() + Indexer.runningFiles())));
            handler.postDelayed(() -> {
                if (!mine.get() && !isFinishing() && !isDestroyed()) {
                    start(input.getText().toString().trim());
                }
            }, 900);
            return;
        }
        final long total = Indexer.rows();
        if (total == 0 || Indexer.indexedAt() == 0) {
            if (!Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
                // the index is switched off: scan the current folder instead of building one
                searchTree(query, mine);
                return;
            }
            progress.setVisibility(View.GONE);
            status.setText(R.string.index_incomplete);
            if (!indexRebuildRequested) {
                indexRebuildRequested = true;
                IndexService.startRebuild(this);
                handler.postDelayed(() -> {
                    if (!mine.get() && !isFinishing() && !isDestroyed()) {
                        start(input.getText().toString().trim());
                    }
                }, 1200);
            }
            return;
        }
        indexRebuildRequested = false;
        new Thread(() -> {
            List<FileItem> hits = FileIndex.get().search(query, 3000);
            if (!filters.isEmpty()) {
                List<FileItem> kept = new ArrayList<>();
                for (FileItem i : hits) {
                    if (allowed(i.name, i.dir)) {
                        kept.add(i);
                    }
                }
                hits = kept;
            }
            if (!mine.get()) {
                post(hits, mine, true, (int) total);
            }
        }, "zfile-search-index").start();
    }

    /** Human readable index age, e.g. "索引更新于 3 小时前". */
    public static String ageLabel(android.content.Context ctx) {
        long ms = Indexer.ageMillis();
        if (ms <= 0) {
            return ctx.getString(R.string.index_not_built);
        }
        long min = ms / 60000L;
        if (min < 2) {
            return ctx.getString(R.string.index_age_now);
        }
        if (min < 90) {
            return ctx.getString(R.string.index_age_min, (int) min);
        }
        long hours = min / 60L;
        if (hours < 36) {
            return ctx.getString(R.string.index_age_hour, (int) hours);
        }
        return ctx.getString(R.string.index_age_day, (int) (hours / 24L));
    }
    private void searchMediaStore(final String query, final AtomicBoolean mine) {
        new Thread(() -> {
            List<FileItem> out = new ArrayList<>();
            int scanned = 0;
            try {
                Uri uri = MediaStore.Files.getContentUri("external");
                String[] proj = {
                        MediaStore.Files.FileColumns.DATA,
                        MediaStore.Files.FileColumns.DISPLAY_NAME,
                        MediaStore.Files.FileColumns.SIZE,
                        MediaStore.Files.FileColumns.DATE_MODIFIED,
                };
                String sel = MediaStore.Files.FileColumns.DISPLAY_NAME + " LIKE ?";
                try (Cursor c = getContentResolver().query(uri, proj, sel,
                        new String[]{"%" + query + "%"}, null)) {
                    if (c != null) {
                        while (c.moveToNext() && !mine.get()) {
                            scanned++;
                            String path = c.getString(0);
                            String name = c.getString(1);
                            if (path == null || name == null) {
                                continue;
                            }
                            boolean isDir = new File(path).isDirectory();
                            if (!allowed(name, isDir)) {
                                continue;
                            }
                            out.add(new FileItem(path, name, isDir, isDir ? 0 : c.getLong(2),
                                    c.getLong(3) * 1000L, name.startsWith(".")));
                        }
                    }
                }
            } catch (Throwable t) {
                App.diag("mediastore search failed: " + t);
            }
            if (!mine.get()) {
                post(out, mine, true, scanned);
            }
        }, "zfile-search-ms").start();
    }

    private void searchTree(final String query, final AtomicBoolean mine) {
        new Thread(() -> {
            ArrayDeque<File> queue = new ArrayDeque<>();
            queue.add(root);
            List<FileItem> batch = new ArrayList<>();
            long last = SystemClock.uptimeMillis();
            int scanned = 0;
            while (!queue.isEmpty() && !mine.get()) {
                File dir = queue.poll();
                File[] kids = dir.listFiles();
                if (kids == null) {
                    continue;
                }
                for (File k : kids) {
                    if (mine.get()) {
                        return;
                    }
                    scanned++;
                    String name = k.getName();
                    boolean isDir = k.isDirectory();
                    if (isDir && !name.startsWith(".")) {
                        queue.add(k);
                    }
                    if (name.toLowerCase(Locale.ROOT).contains(query) && allowed(name, isDir)) {
                        batch.add(new FileItem(k));
                    }
                    if (batch.size() >= 30 || SystemClock.uptimeMillis() - last > 160) {
                        if (!mine.get()) {
                            post(new ArrayList<>(batch), mine, false, scanned);
                        }
                        batch.clear();
                        last = SystemClock.uptimeMillis();
                    }
                }
            }
            if (!mine.get()) {
                post(new ArrayList<>(batch), mine, true, scanned);
            }
        }, "zfile-search").start();
    }

    private void post(final List<FileItem> batch, final AtomicBoolean mine,
                      final boolean done, final int scanned) {
        runOnUiThread(() -> {
            if (mine.get()) {
                return;
            }
            if (!batch.isEmpty()) {
                found += batch.size();
                adapter.append(batch);
            }
            if (done) {
                progress.setVisibility(View.GONE);
                empty.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
                String suffix = engineLabel();
                if (engine == ENGINE_INDEX) {
                    suffix = suffix + " · " + ageLabel(this);
                }
                status.setText(getString(R.string.search_done, found, scanned, suffix));
            } else {
                status.setText(getString(R.string.searching_count, found, scanned));
            }
        });
    }

    // --------------------------------------------------------------- results

    /** Keeps the adapter told which term to emphasise. */
    private void markHighlight() {
        if (adapter != null && input != null) {
            adapter.setHighlight(input.getText().toString().trim());
        }
    }

    @Override
    public void onClick(FileItem item) {
        if (item.dir) {
            // restricted trees report false for File.isDirectory(), so ask Fs instead
            if (!com.zfile.app.fs.Fs.exists(new File(item.path))) {
                Toast.makeText(this, getString(R.string.toast_failed, item.path),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra("path", item.path);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            finish();
            return;
        }
        if (!item.dir && !com.zfile.app.install.ApkInstaller.isPackage(item.name)
                && com.zfile.app.archive.ArchiveEngine.isArchive(item.name)) {
            File direct = new File(item.path);
            if (direct.isFile() && direct.canRead()) {
                Intent i = new Intent(this, ArchiveActivity.class);
                i.putExtra(ArchiveActivity.EXTRA_PATH, item.path);
                startActivity(i);
                return;
            }
            com.zfile.app.shell.Privilege.pool().execute(() -> {
                File ready = com.zfile.app.open.OpenHelper.materialize(this, item.path);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (ready == null) {
                        Toast.makeText(this, getString(R.string.toast_failed, item.name),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Intent i = new Intent(this, ArchiveActivity.class);
                    i.putExtra(ArchiveActivity.EXTRA_PATH, ready.getAbsolutePath());
                    startActivity(i);
                });
            });
            return;
        }
        com.zfile.app.open.OpenHelper.open(this, item.path, item.name);
    }
    @Override
    public void onLongClick(FileItem item) {
        com.zfile.app.ui.UiStyle.SheetHandle sh = com.zfile.app.ui.UiStyle.buildBottomSheet(
                this, item.name, item.path);
        File parent = new File(item.path).getParentFile();
        List<Object[]> actions = new ArrayList<>();
        if (parent != null) {
            actions.add(new Object[]{R.drawable.ic_folder, getString(R.string.menu_open_parent),
                    (Runnable) () -> {
                        Intent i = new Intent(this, MainActivity.class);
                        i.putExtra("path", parent.getAbsolutePath());
                        i.putExtra("reveal", item.path);
                        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        startActivity(i);
                        finish();
                    }});
        }
        actions.add(new Object[]{R.drawable.ic_file, getString(R.string.menu_open_with),
                (Runnable) () -> onClick(item)});
        actions.add(new Object[]{R.drawable.ic_copy, getString(R.string.copy_path),
                (Runnable) () -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("path", item.path));
                        Toast.makeText(this, R.string.path_copied, Toast.LENGTH_SHORT).show();
                    }
                }});
        for (int i = 0; i < actions.size(); i++) {
            final Runnable r = (Runnable) actions.get(i)[2];
            com.zfile.app.ui.UiStyle.addSheetRow(this, sh.body, i, actions.size(),
                    (Integer) actions.get(i)[0], (String) actions.get(i)[1], null, () -> {
                        sh.dialog.dismiss();
                        r.run();
                    });
        }
        sh.dialog.show();
    }

    @Override
    public void onIconClick(FileItem item) {
        onClick(item);
    }

    @Override
    public void onIconLongClick(FileItem item) {
        onLongClick(item);
    }

    @Override
    public void onBackPressed() {
        token.set(true);
        finish();
    }

    @Override
    protected void onDestroy() {
        token.set(true);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
