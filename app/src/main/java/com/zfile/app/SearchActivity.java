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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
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

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dedicated search screen.
 *
 * <p>Results stream in while the walk runs; leaving the screen (or clearing the query)
 * cancels the walk immediately — the worker only touches the tree while its token is
 * still the current one.
 *
 * <p>Two engines:
 * <ul>
 *   <li>filesystem walk — accurate, covers everything including hidden folders</li>
 *   <li>MediaStore index — instant, uses the index the platform already maintains</li>
 * </ul>
 */
public class SearchActivity extends AppCompatActivity implements FileAdapter.Listener {

    public static final String EXTRA_ROOT = "root";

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
    private RecyclerView list;
    private FileAdapter adapter;
    private LinearProgressIndicator progress;
    private TextView status;
    private TextView empty;
    private LinearLayout chips;

    private File root;
    private final Set<Integer> filters = new HashSet<>();
    private boolean fastMode = true;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AtomicBoolean token = new AtomicBoolean(true);
    private int found;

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

        input = findViewById(R.id.input);
        list = findViewById(R.id.list);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.status);
        empty = findViewById(R.id.empty);
        chips = findViewById(R.id.chips);

        adapter = new FileAdapter(this);
        adapter.setViewMode(0);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnClear).setOnClickListener(v -> input.setText(""));

        View rootView = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        buildChips();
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
                handler.removeCallbacks(debounce);
                handler.postDelayed(debounce, 220);
            }
        });
        status.setText(getString(R.string.search_hint));
    }

    private final Runnable debounce = () -> start(input.getText().toString().trim());

    // ------------------------------------------------------------------ chips

    private void buildChips() {
        chips.removeAllViews();
        addChip(getString(R.string.chip_folders), F_FOLDER);
        addChip("APK", F_APK);
        addChip(getString(R.string.chip_archives), F_ARCHIVE);
        addChip(getString(R.string.chip_media), F_MEDIA);
        addChip(getString(R.string.chip_docs), F_DOC);
        addChip(fastMode ? getString(R.string.chip_fast_on) : getString(R.string.chip_fast_off),
                -1);
    }

    private void addChip(String label, final int filter) {
        float d = getResources().getDisplayMetrics().density;
        boolean active = filter == -1 ? fastMode : filters.contains(filter);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding((int) (d * 12), (int) (d * 6), (int) (d * 12), (int) (d * 6));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(d * 16);
        bg.setStroke((int) (d * 1.2), active
                ? MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, 0xFF6B2FD6)
                : 0xFF7A7A7A);
        bg.setColor(active ? 0x223B82F6 : 0x00000000);
        tv.setBackground(bg);
        tv.setTextColor(active ? 0xFFFFFFFF : 0xFFB0B0B0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = (int) (d * 8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            if (filter == -1) {
                fastMode = !fastMode;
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
        token.set(true);                       // stops whatever is running
        final AtomicBoolean mine = new AtomicBoolean(false);
        token = mine;
        found = 0;
        adapter.submit(new ArrayList<>());
        empty.setVisibility(View.GONE);
        if (query.isEmpty()) {
            progress.setVisibility(View.GONE);
            status.setText(root.getAbsolutePath());
            return;
        }
        progress.setVisibility(View.VISIBLE);
        status.setText(getString(R.string.searching, root.getAbsolutePath()));

        if (fastMode) {
            searchMediaStore(query.toLowerCase(Locale.ROOT), mine);
        } else {
            searchTree(query.toLowerCase(Locale.ROOT), mine);
        }
    }

    private boolean allowed(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        boolean dir = f.isDirectory();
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
                    if (k.isDirectory()) {
                        if (!name.startsWith(".")) {
                            queue.add(k);
                        }
                    }
                    if (name.toLowerCase(Locale.ROOT).contains(query) && allowed(k)) {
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

    /** Uses the platform's own MediaStore index — this is what makes it feel instant. */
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
                            long size = c.getLong(2);
                            long mod = c.getLong(3) * 1000L;
                            if (path == null || name == null) {
                                continue;
                            }
                            File f = new File(path);
                            if (!allowed(f)) {
                                continue;
                            }
                            out.add(new FileItem(path, name, false, size, mod, false));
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

    private void post(final List<FileItem> batch, final AtomicBoolean mine,
                      final boolean done, final int scanned) {
        runOnUiThread(() -> {
            if (mine.get()) {
                return;                        // superseded
            }
            if (!batch.isEmpty()) {
                found += batch.size();
                adapter.append(batch);
            }
            if (done) {
                progress.setVisibility(View.GONE);
                empty.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
                status.setText(getString(R.string.search_done, found, scanned));
            } else {
                status.setText(getString(R.string.searching_count, found, scanned));
            }
        });
    }

    // --------------------------------------------------------------- results

    @Override
    public void onClick(FileItem item) {
        if (item.dir) {
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra("path", item.path);
            startActivity(i);
            finish();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider",
                    new File(item.path));
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    getString(R.string.menu_open_with)));
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.toast_failed, String.valueOf(t)),
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onLongClick(FileItem item) {
        Toast.makeText(this, item.path, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onIconClick(FileItem item) {
        onClick(item);
    }

    @Override
    public void onBackPressed() {
        token.set(true);                       // stop the walk before leaving
        finish();
    }

    @Override
    protected void onDestroy() {
        token.set(true);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
