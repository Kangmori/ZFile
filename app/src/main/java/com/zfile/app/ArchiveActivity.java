package com.zfile.app;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.LayoutInflater;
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

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zfile.app.archive.ArchiveEngine;
import com.zfile.app.shell.Privilege;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Read-only browser for the contents of one archive, with selective extraction. */
public class ArchiveActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "path";

    private File archive;
    private String archivePassword;
    private final List<ArchiveEngine.Entry> entries = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private EntryAdapter adapter;
    private TextView subtitle;
    private LinearProgressIndicator progress;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_archive);

        String path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PATH);
        if (path == null || path.isEmpty()) {
            finish();
            return;
        }
        archive = new File(path);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(archive.getName());
        toolbar.setNavigationIcon(R.drawable.ic_up);
        toolbar.setNavigationOnClickListener(v -> finish());
        subtitle = findViewById(R.id.subtitle);
        progress = findViewById(R.id.progress);

        App.applySystemBarAppearance(this);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, App.bottomInset(insets));
            return WindowInsetsCompat.CONSUMED;
        });

        RecyclerView list = findViewById(R.id.list);
        adapter = new EntryAdapter(entries);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        ExtendedFloatingActionButton fab = findViewById(R.id.fab);
        fab.setOnClickListener(v -> askExtract());

        subtitle.setText(R.string.loading);
        load(null);
    }

    private void load(String password) {
        Privilege.pool().execute(() -> {
            List<ArchiveEngine.Entry> list;
            try {
                list = ArchiveEngine.list(archive, password);
            } catch (Throwable t) {
                App.diag("archive list failed: " + t);
                final Throwable err = t;
                runOnUiThread(() -> {
                    subtitle.setText(getString(R.string.toast_failed, String.valueOf(err.getMessage())));
                    askPassword(password, pw -> load(pw));
                });
                return;
            }
            final List<ArchiveEngine.Entry> flist = list;
            final String workingPw = password;
            runOnUiThread(() -> {
                archivePassword = workingPw;
                entries.clear();
                entries.addAll(flist);
                selected.clear();
                adapter.notifyDataSetChanged();
                subtitle.setText(getString(R.string.archive_entries, entries.size(),
                        Formatter.formatShortFileSize(this,
                                ArchiveEngine.totalVolumeSize(archive))));
            });
        });
    }

    private interface PasswordCallback {
        void onPassword(String password);
    }

    private void askPassword(String previous, PasswordCallback cb) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setHint(R.string.password_hint);
        if (previous != null) {
            et.setText(previous);
        }
        box.addView(et);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.password_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> cb.onPassword(et.getText().toString()))
                .show();
    }

    private void askExtract() {
        String base = ArchiveEngine.baseName(archive.getName());
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        labels.add(getString(R.string.extract_all) + " → " + getString(R.string.extract_here));
        actions.add(() -> askOverwrite(archive.getParentFile(), null));

        labels.add(getString(R.string.extract_all) + " → \"" + base + "/\"");
        actions.add(() -> askOverwrite(new File(archive.getParentFile(), base), null));

        if (!selected.isEmpty()) {
            Set<String> only = new HashSet<>(selected);
            labels.add(getString(R.string.extract_selected, only.size())
                    + " → " + getString(R.string.extract_here));
            actions.add(() -> askOverwrite(archive.getParentFile(), only));
        }

        currentOnly = null;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.menu_extract)
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    private Set<String> currentOnly;

    private void askOverwrite(File dest, Set<String> only) {
        currentOnly = only;
        if (!Prefs.getBool(Prefs.KEY_CONFIRM_OVERWRITE, true)) {
            doExtract(dest, ArchiveEngine.Overwrite.OVERWRITE, archivePassword);
            return;
        }
        String[] opts = {getString(R.string.overwrite_skip), getString(R.string.overwrite_yes)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.overwrite_title)
                .setItems(opts, (d, w) -> doExtract(dest,
                        (w == 1) ? ArchiveEngine.Overwrite.OVERWRITE : ArchiveEngine.Overwrite.SKIP,
                        archivePassword))
                .show();
    }

    private void doExtract(File dest, ArchiveEngine.Overwrite ow, String password) {
        final Set<String> only = currentOnly;
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(false);
        Privilege.pool().execute(() -> {
            try {
                int n = ArchiveEngine.extract(archive, dest, ow, password, only, (pct, name) ->
                        runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, getString(R.string.extracted, n, dest.getAbsolutePath()),
                            Toast.LENGTH_LONG).show();
                    finish();
                });
            } catch (Throwable t) {
                App.diag("archive extract failed: " + t);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    askPassword(password, pw -> doExtract(dest, ow, pw));
                });
            }
        });
    }

    private void toggleEntry(ArchiveEngine.Entry e) {
        if (selected.contains(e.name)) {
            selected.remove(e.name);
        } else {
            selected.add(e.name);
        }
        int idx = entries.indexOf(e);
        if (idx >= 0) {
            adapter.notifyItemChanged(idx);
        } else {
            adapter.notifyDataSetChanged();
        }
        subtitle.setText(selected.isEmpty()
                ? getString(R.string.archive_entries, entries.size(),
                Formatter.formatShortFileSize(this, ArchiveEngine.totalVolumeSize(archive)))
                : getString(R.string.status_selected, selected.size()));
    }

    /** Open one entry: unpack it to the app cache, then view it or dive into it. */
    private void openEntry(ArchiveEngine.Entry e) {
        openEntry(e, archivePassword);
    }

    private void openEntry(ArchiveEngine.Entry e, String password) {
        if (e.dir) {
            return;
        }
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(false);
        progress.setProgressCompat(0, false);
        subtitle.setText(getString(R.string.opening_entry, e.name));
        final ArchiveEngine.Entry entry = e;
        final String usedPw = password;
        Privilege.pool().execute(() -> {
            File out = null;
            String error = null;
            boolean maybePw = false;
            try {
                com.zfile.app.open.OpenHelper.prune(this);
                File cache = com.zfile.app.open.OpenHelper.exportDir(this);
                //noinspection ResultOfMethodCallIgnored
                cache.mkdirs();
                Set<String> only = new HashSet<>();
                only.add(entry.name);
                ArchiveEngine.extract(archive, cache, ArchiveEngine.Overwrite.OVERWRITE,
                        usedPw, only, (pct, name) ->
                                runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                out = new File(cache, entry.name);
                if (!out.exists()) {
                    error = getString(R.string.toast_failed, entry.name);
                }
            } catch (Throwable t) {
                App.diag("open entry failed: " + t);
                error = String.valueOf(t.getMessage());
                String low = error.toLowerCase(java.util.Locale.ROOT);
                maybePw = low.contains("password") || low.contains("encrypted");
            }
            final File fout = out;
            final String ferr = error;
            final boolean fMaybePw = maybePw;
            runOnUiThread(() -> {
                progress.setVisibility(View.GONE);
                progress.setIndeterminate(false);
                subtitle.setText(getString(R.string.archive_entries, entries.size(),
                        Formatter.formatShortFileSize(this,
                                ArchiveEngine.totalVolumeSize(archive))));
                if (fout == null) {
                    if (fMaybePw) {
                        askPassword(usedPw, pw -> openEntry(entry, pw));
                    } else {
                        Toast.makeText(this, ferr, Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                archivePassword = usedPw;
                if (ArchiveEngine.isArchive(fout.getName())) {
                    Intent nested = new Intent(this, ArchiveActivity.class);
                    nested.putExtra(EXTRA_PATH, fout.getAbsolutePath());
                    startActivity(nested);
                    return;
                }
                com.zfile.app.open.OpenHelper.open(this, fout.getAbsolutePath(),
                        fout.getName());
            });
        });
    }

    final class EntryAdapter extends RecyclerView.Adapter<EntryVH> {

        private final List<ArchiveEngine.Entry> data;

        EntryAdapter(List<ArchiveEngine.Entry> data) {
            this.data = data;
        }

        @NonNull
        @Override
        public EntryVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_file, parent, false);
            return new EntryVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull EntryVH h, int position) {
            ArchiveEngine.Entry e = data.get(position);
            h.name.setText(e.name);
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            h.icon.setImageResource(e.dir ? R.drawable.ic_folder : R.drawable.ic_file);
            h.detail.setText(e.dir ? "" : Formatter.formatShortFileSize(
                    h.itemView.getContext(), e.size));
            h.itemView.setBackgroundColor(selected.contains(e.name)
                    ? getColor(R.color.zfile_selected) : Color.TRANSPARENT);
            h.itemView.setOnClickListener(v -> openEntry(e));
            h.itemView.setOnLongClickListener(v -> {
                toggleEntry(e);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    static final class EntryVH extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView chip;
        final TextView name;
        final TextView detail;

        EntryVH(View v) {
            super(v);
            icon = v.findViewById(R.id.icon);
            chip = v.findViewById(R.id.chip);
            name = v.findViewById(R.id.name);
            detail = v.findViewById(R.id.detail);
        }
    }
}
