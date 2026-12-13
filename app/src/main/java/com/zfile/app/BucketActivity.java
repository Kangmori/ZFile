package com.zfile.app;

import android.content.DialogInterface;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zfile.app.fs.Fs;
import com.zfile.app.media.MediaBuckets;
import com.zfile.app.open.OpenHelper;
import com.zfile.app.shell.Privilege;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A bucket from the system media database: music, documents, pictures, videos or archives.
 *
 * <p>Reads {@code MediaStore} without any size cap and pages through it as the list scrolls.
 * Files behave like files here too: the view mode and sort order are switchable, and a long
 * press offers the usual operations.
 */
public class BucketActivity extends AppCompatActivity implements FileAdapter.Listener {

    public static final String EXTRA_KIND = "kind";

    /** Rows fetched per request; scrolling past the end pulls the next page. */
    private static final int PAGE = 300;

    private FileAdapter adapter;
    private RecyclerView listView;
    private TextView subtitle;
    private TextView empty;
    private String kind;

    private final List<FileItem> shown = new ArrayList<>();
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
        toolbar.inflateMenu(R.menu.bucket);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_view) {
                pickView();
                return true;
            }
            if (item.getItemId() == R.id.action_sort) {
                pickSort();
                return true;
            }
            return false;
        });

        subtitle = findViewById(R.id.subtitle);
        empty = findViewById(R.id.empty);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, 0);
            return WindowInsetsCompat.CONSUMED;
        });

        listView = findViewById(R.id.list);
        adapter = new FileAdapter(this);
        adapter.setFontScale(Prefs.getInt(Prefs.KEY_FONT_SCALE, 1));
        adapter.setItemSize(Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1));
        adapter.setViewMode(Prefs.getInt(Prefs.KEY_BUCKET_VIEW, 2));
        listView.setAdapter(adapter);
        applyLayout();

        listView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0) {
                    return;
                }
                int last = lastVisible();
                if (last >= rv.getAdapter().getItemCount() - 18) {
                    loadMore();
                }
            }
        });

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        adapter.setClip(MainActivity.clipPaths(), MainActivity.clipIsCut());
    }

    private int lastVisible() {
        RecyclerView.LayoutManager lm = listView.getLayoutManager();
        if (lm instanceof GridLayoutManager) {
            return ((GridLayoutManager) lm).findLastVisibleItemPosition();
        }
        if (lm instanceof LinearLayoutManager) {
            return ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        }
        return 0;
    }

    private void applyLayout() {
        int mode = adapter.viewMode();
        listView.setLayoutManager(mode == 2
                ? new GridLayoutManager(this, 3)
                : new LinearLayoutManager(this));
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

    // ------------------------------------------------------------------ view and sort

    private void pickView() {
        String[] labels = {getString(R.string.view_detail), getString(R.string.view_compact),
                getString(R.string.view_grid)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.vs_view)
                .setSingleChoiceItems(labels, adapter.viewMode(), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_BUCKET_VIEW, w);
                    adapter.setViewMode(w);
                    applyLayout();
                    d.dismiss();
                })
                .show();
    }

    private void pickSort() {
        String[] labels = {getString(R.string.sort_name), getString(R.string.sort_size),
                getString(R.string.sort_date), getString(R.string.sort_type),
                getString(R.string.sort_order)};
        int checked = Prefs.getBool(Prefs.KEY_BUCKET_DESC, false) ? 4 : Prefs.getInt(
                Prefs.KEY_BUCKET_SORT, 2);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.vs_sort)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    if (w == 4) {
                        Prefs.putBool(Prefs.KEY_BUCKET_DESC,
                                !Prefs.getBool(Prefs.KEY_BUCKET_DESC, false));
                    } else {
                        Prefs.putInt(Prefs.KEY_BUCKET_SORT, w);
                    }
                    sortShown();
                    adapter.submit(new ArrayList<>(shown));
                    d.dismiss();
                })
                .show();
    }

    private static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    /** Sorts what has been loaded so far with the chosen key. */
    private void sortShown() {
        final int sort = Prefs.getInt(Prefs.KEY_BUCKET_SORT, 2);
        final boolean desc = Prefs.getBool(Prefs.KEY_BUCKET_DESC, false);
        Collections.sort(shown, (a, b) -> {
            int r;
            switch (sort) {
                case 0:
                    r = String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name);
                    break;
                case 1:
                    r = Long.compare(a.size, b.size);
                    break;
                case 3:
                    r = String.CASE_INSENSITIVE_ORDER.compare(extOf(a.name), extOf(b.name));
                    break;
                default:
                    r = Long.compare(a.modified, b.modified);
                    break;
            }
            return desc ? -r : r;
        });
    }

    // ------------------------------------------------------------------ data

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
            final List<FileItem> scanned = MediaBuckets.scan(this, kind, Integer.MAX_VALUE);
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
        sortShown();
        adapter.submit(new ArrayList<>(shown));
        adapter.setClip(MainActivity.clipPaths(), MainActivity.clipIsCut());
        empty.setText(R.string.empty_dir);
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void refreshSubtitle() {
        subtitle.setText(getString(R.string.bucket_progress, shown.size(), total,
                Formatter.formatShortFileSize(this, bytes)));
    }

    private void reload() {
        shown.clear();
        bytes = 0;
        adapter.submit(new ArrayList<>());
        load();
    }

    // ------------------------------------------------------------------ file operations

    @Override
    public void onClick(FileItem item) {
        OpenHelper.open(this, item.path, item.name);
    }

    @Override
    public void onLongClick(FileItem item) {
        showActions(item);
    }

    @Override
    public void onIconClick(FileItem item) {
        OpenHelper.open(this, item.path, item.name);
    }

    @Override
    public void onIconLongClick(FileItem item) {
        showActions(item);
    }

    private void showActions(final FileItem item) {
        final String[] labels = {
                getString(R.string.menu_open_with),
                getString(R.string.menu_copy),
                getString(R.string.menu_cut),
                getString(R.string.menu_rename),
                getString(R.string.menu_delete),
                getString(R.string.menu_info),
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(item.name)
                .setItems(labels, (d, w) -> {
                    switch (w) {
                        case 0:
                            OpenHelper.open(this, item.path, item.name);
                            break;
                        case 1:
                            MainActivity.clipAdd(Collections.singletonList(item.path), false);
                            toast(getString(R.string.clip_added, 1,
                                    MainActivity.clipPaths().size()));
                            adapter.setClip(MainActivity.clipPaths(), false);
                            break;
                        case 2:
                            MainActivity.clipAdd(Collections.singletonList(item.path), true);
                            adapter.setClip(MainActivity.clipPaths(), true);
                            break;
                        case 3:
                            askRename(item);
                            break;
                        case 4:
                            askDelete(item);
                            break;
                        default:
                            showInfo(item);
                            break;
                    }
                })
                .show();
    }

    private void askRename(final FileItem item) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(item.name);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_rename)
                .setView(et)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    final String name = et.getText().toString().trim();
                    if (name.isEmpty() || name.equals(item.name)) {
                        return;
                    }
                    final File src = new File(item.path);
                    final File dst = new File(src.getParentFile(), name);
                    Privilege.pool().execute(() -> {
                        final boolean ok = Fs.rename(src, dst);
                        runOnUiThread(() -> {
                            if (!ok) {
                                toast(getString(R.string.toast_failed, name));
                            }
                            reload();
                        });
                    });
                })
                .show();
    }

    private void askDelete(final FileItem item) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_delete)
                .setMessage(item.path)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.menu_delete, (DialogInterface d, int w) ->
                        Privilege.pool().execute(() -> {
                            final boolean ok = Fs.delete(new File(item.path));
                            runOnUiThread(() -> {
                                if (!ok) {
                                    toast(getString(R.string.toast_failed, item.name));
                                }
                                reload();
                            });
                        }))
                .show();
    }

    private void showInfo(final FileItem item) {
        String text = item.path
                + "\n\n" + Formatter.formatFileSize(this, item.size)
                + "\n" + android.text.format.DateFormat.format(
                "yyyy-MM-dd HH:mm:ss", item.modified);
        new MaterialAlertDialogBuilder(this)
                .setTitle(item.name)
                .setMessage(text)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
