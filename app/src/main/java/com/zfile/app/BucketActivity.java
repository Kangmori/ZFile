package com.zfile.app;

import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.zfile.app.media.MediaBuckets;
import com.zfile.app.open.OpenHelper;
import com.zfile.app.shell.Privilege;

import java.util.ArrayList;
import java.util.List;

/**
 * A bucket from the system media database: music, documents, pictures, videos or archives.
 *
 * <p>Reads {@code MediaStore}, so no privilege is needed and the list is instant. Rows open
 * through {@link OpenHelper}, which keeps the default-handler behaviour of the browser.
 */
public class BucketActivity extends AppCompatActivity
        implements FileAdapter.Listener {

    public static final String EXTRA_KIND = "kind";

    /** Rows fetched per request; scrolling past the end pulls the next page. */
    private static final int PAGE = 300;

    private FileAdapter adapter;
    private TextView subtitle;
    private TextView empty;
    private String kind;

    private final java.util.List<FileItem> shown = new ArrayList<>();
    private int total;
    private boolean loading;
    private long bytes;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_bucket);
        App.applySystemBarAppearance(this);

        kind = getIntent() == null ? MediaBuckets.MUSIC
                : getIntent().getStringExtra(EXTRA_KIND);
        if (kind == null) {
            kind = MediaBuckets.MUSIC;
        }

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(titleOf(kind));
        toolbar.setNavigationOnClickListener(v -> finish());

        subtitle = findViewById(R.id.subtitle);
        empty = findViewById(R.id.empty);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, 0);
            return WindowInsetsCompat.CONSUMED;
        });

        RecyclerView list = findViewById(R.id.list);
        list.setLayoutManager(new GridLayoutManager(this, 3));
        adapter = new FileAdapter(this);
        adapter.setViewMode(2);
        adapter.setFontScale(Prefs.getInt(Prefs.KEY_FONT_SCALE, 1));
        adapter.setItemSize(Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1));
        list.setAdapter(adapter);

        RecyclerView listView = list;
        listView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0) {
                    return;
                }
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof GridLayoutManager) {
                    int last = ((GridLayoutManager) lm).findLastVisibleItemPosition();
                    if (last >= rv.getAdapter().getItemCount() - 18) {
                        loadMore();
                    }
                }
            }
        });

        load();
    }

    private String titleOf(String k) {
        switch (k) {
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

    private void load() {
        loading = true;
        subtitle.setText(R.string.loading);
        Privilege.pool().execute(() -> {
            final int count = MediaBuckets.count(this, kind);
            final List<FileItem> first = MediaBuckets.page(this, kind, 0, PAGE);
            runOnUiThread(() -> {
                total = Math.max(count, first.size());
                shown.clear();
                bytes = 0;
                append(first);
                loading = false;
                if (shown.isEmpty()) {
                    loadByScan();
                } else {
                    refreshSubtitle();
                }
            });
        });
    }

    /** Next page, requested when the list nears its end. */
    private void loadMore() {
        if (loading || shown.size() >= total) {
            return;
        }
        loading = true;
        final int offset = shown.size();
        Privilege.pool().execute(() -> {
            final List<FileItem> next = MediaBuckets.page(this, kind, offset, PAGE);
            runOnUiThread(() -> {
                loading = false;
                if (next.isEmpty()) {
                    total = shown.size();       // database has nothing further
                    refreshSubtitle();
                    return;
                }
                append(next);
                refreshSubtitle();
            });
        });
    }

    /** Fallback for devices without a usable media database. */
    private void loadByScan() {
        Privilege.pool().execute(() -> {
            final List<FileItem> scanned = MediaBuckets.scan(this, kind, 5000);
            runOnUiThread(() -> {
                total = scanned.size();
                append(scanned);
                refreshSubtitle();
            });
        });
    }

    private void append(List<FileItem> items) {
        for (FileItem item : items) {
            shown.add(item);
            bytes += item.size;
        }
        adapter.submit(new ArrayList<>(shown));
        empty.setText(R.string.empty_dir);
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void refreshSubtitle() {
        subtitle.setText(getString(R.string.bucket_progress, shown.size(), total,
                Formatter.formatShortFileSize(this, bytes)));
    }
    @Override
    public void onClick(FileItem item) {
        OpenHelper.open(this, item.path, item.name);
    }

    @Override
    public void onLongClick(FileItem item) {
        OpenHelper.open(this, item.path, item.name);
    }

    @Override
    public void onIconClick(FileItem item) {
        OpenHelper.open(this, item.path, item.name);
    }
}
