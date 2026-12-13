package com.zfile.app;

import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.TextView;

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

    private FileAdapter adapter;
    private TextView subtitle;
    private TextView empty;
    private String kind;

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

        subtitle.setText(R.string.loading);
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
        Privilege.pool().execute(() -> {
            List<FileItem> items = MediaBuckets.list(this, kind);
            if (items.isEmpty()) {
                items = MediaBuckets.scan(this, kind, 500);
            }
            final List<FileItem> out = new ArrayList<>(items);
            runOnUiThread(() -> {
                adapter.submit(out);
                long total = 0;
                for (FileItem it : out) {
                    total += it.size;
                }
                subtitle.setText(getString(R.string.status_items, out.size(),
                        Formatter.formatShortFileSize(this, total)));
                empty.setText(R.string.empty_dir);
                empty.setVisibility(out.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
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
