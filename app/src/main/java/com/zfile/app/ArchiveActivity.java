package com.zfile.app;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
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
import com.zfile.app.archive.ArchiveTree;
import com.zfile.app.browser.BrowserState;
import com.zfile.app.open.OpenHelper;
import com.zfile.app.shell.Privilege;
import com.zfile.app.ui.UiStyle;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Hierarchical M3 archive browser with selective extraction, password reuse, nested archive
 * opening, and {@code 7z t} integrity verification.
 */
public class ArchiveActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "path";

    private File archive;
    private String archivePassword;
    private ArchiveTree tree = new ArchiveTree(Collections.emptyList());
    private String currentPrefix = "";
    private final List<ArchiveTree.Node> visibleNodes = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private NodeAdapter adapter;
    private LinearLayout crumb;
    private HorizontalScrollView crumbScroll;
    private TextView subtitle;
    private LinearProgressIndicator progress;
    private ExtendedFloatingActionButton fab;
    private Set<String> currentOnly;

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
        toolbar.setNavigationOnClickListener(v -> handleBack());
        toolbar.inflateMenu(R.menu.archive);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_test) {
                runTest(archivePassword);
                return true;
            }
            return false;
        });

        crumb = findViewById(R.id.crumb);
        crumbScroll = findViewById(R.id.crumbScroll);
        subtitle = findViewById(R.id.subtitle);
        progress = findViewById(R.id.progress);

        View summaryCard = findViewById(R.id.summaryCard);
        summaryCard.setBackground(UiStyle.roundRect(
                UiStyle.surfaceContainer(this), UiStyle.dp(this, 16)));

        App.applySystemBarAppearance(this);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, App.bottomInset(insets));
            return WindowInsetsCompat.CONSUMED;
        });

        RecyclerView list = findViewById(R.id.list);
        adapter = new NodeAdapter(visibleNodes);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        fab = findViewById(R.id.fab);
        fab.setOnClickListener(v -> askExtract());
        fab.setText(R.string.extract_short);

        renderCrumbs();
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
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (ArchiveEngine.isPasswordError(err)) {
                        subtitle.setText(R.string.password_title);
                        askPassword(password, this::load);
                    } else {
                        String msg = getString(R.string.toast_failed,
                                String.valueOf(err.getMessage()));
                        subtitle.setText(msg);
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            final ArchiveTree built = new ArchiveTree(list);
            final String workingPw = password;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                archivePassword = workingPw;
                tree = built;
                currentPrefix = "";
                selected.clear();
                renderDirectory();
            });
        });
    }

    private void renderDirectory() {
        visibleNodes.clear();
        visibleNodes.addAll(tree.list(currentPrefix));
        adapter.notifyDataSetChanged();
        renderCrumbs();
        updateSubtitle();
    }

    private void renderCrumbs() {
        crumb.removeAllViews();
        List<ArchiveTree.Crumb> items = ArchiveTree.breadcrumbs(archive.getName(), currentPrefix);
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                crumb.addView(UiStyle.crumbSeparator(this));
            }
            final ArchiveTree.Crumb c = items.get(i);
            boolean current = (i == items.size() - 1);
            crumb.addView(UiStyle.crumbPill(this, c.label, current, current ? null : () -> {
                currentPrefix = c.prefix;
                renderDirectory();
            }));
        }
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    private void updateSubtitle() {
        if (fab != null) {
            fab.setText(selected.isEmpty()
                    ? getString(R.string.extract_short)
                    : getString(R.string.extract_selected, selected.size()));
        }
        if (!selected.isEmpty()) {
            subtitle.setText(getString(R.string.status_selected, selected.size()));
            return;
        }
        subtitle.setText(getString(R.string.archive_entries, tree.totalFiles(),
                Formatter.formatShortFileSize(this, ArchiveEngine.totalVolumeSize(archive))));
    }

    private void handleBack() {
        if (!selected.isEmpty()) {
            selected.clear();
            adapter.notifyDataSetChanged();
            updateSubtitle();
            return;
        }
        if (!currentPrefix.isEmpty()) {
            currentPrefix = ArchiveTree.parentOf(currentPrefix);
            renderDirectory();
            return;
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    // ------------------------------------------------------------- integrity test

    private void runTest(final String password) {
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(false);
        progress.setProgressCompat(0, false);
        subtitle.setText(getString(R.string.testing_archive, archive.getName()));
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
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                progress.setVisibility(View.GONE);
                updateSubtitle();
                if (ferr == null) {
                    archivePassword = password;
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(archive.getName())
                            .setMessage(R.string.archive_test_ok)
                            .setPositiveButton(R.string.ok, null)
                            .show();
                } else if (fMaybePw) {
                    askPassword(password, this::runTest);
                } else {
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(archive.getName())
                            .setMessage(getString(R.string.archive_test_failed, ferr))
                            .setPositiveButton(R.string.ok, null)
                            .show();
                }
            });
        });
    }

    // ------------------------------------------------------------- extraction

    private interface PasswordCallback {
        void onPassword(String password);
    }

    private void askPassword(String previous, PasswordCallback cb) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setHint(R.string.password_hint);
        if (previous != null) {
            et.setText(previous);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.password_title)
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> cb.onPassword(et.getText().toString()))
                .show();
    }

    private void askExtract() {
        String base = ArchiveEngine.baseName(archive.getName());
        UiStyle.SheetHandle sh = UiStyle.buildBottomSheet(
                this, getString(R.string.menu_extract), archive.getName());

        List<Object[]> actions = new ArrayList<>();
        if (!selected.isEmpty()) {
            Set<String> only = new HashSet<>(selected);
            actions.add(new Object[]{R.drawable.ic_vs_detail,
                    getString(R.string.extract_selected, only.size())
                            + " → " + getString(R.string.extract_here),
                    (Runnable) () -> askOverwrite(archive.getParentFile(), only)});
            actions.add(new Object[]{R.drawable.ic_folder,
                    getString(R.string.extract_selected, only.size())
                            + " → \"" + base + "/\"",
                    (Runnable) () -> askOverwrite(new File(archive.getParentFile(), base), only)});
        }
        actions.add(new Object[]{R.drawable.ic_bucket_archive,
                getString(R.string.extract_all) + " → " + getString(R.string.extract_here),
                (Runnable) () -> askOverwrite(archive.getParentFile(), null)});
        actions.add(new Object[]{R.drawable.ic_folder,
                getString(R.string.extract_all) + " → \"" + base + "/\"",
                (Runnable) () -> askOverwrite(new File(archive.getParentFile(), base), null)});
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
                    if (ArchiveEngine.isPasswordError(t)) {
                        askPassword(password, pw -> doExtract(dest, ow, pw));
                    } else {
                        Toast.makeText(this, getString(R.string.toast_failed,
                                String.valueOf(t.getMessage())), Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void toggleNode(ArchiveTree.Node n, int position) {
        String key = n.filterPath();
        if (!selected.remove(key)) {
            selected.add(key);
        }
        if (position >= 0 && position < visibleNodes.size()) {
            adapter.notifyItemChanged(position);
        } else {
            adapter.notifyDataSetChanged();
        }
        updateSubtitle();
    }

    private void openEntry(ArchiveTree.Node n, String password) {
        if (n.dir) {
            currentPrefix = n.path;
            renderDirectory();
            return;
        }
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(false);
        progress.setProgressCompat(0, false);
        subtitle.setText(getString(R.string.opening_entry, n.name));
        final String usedPw = password;
        final String entryPath = n.path;
        Privilege.pool().execute(() -> {
            File out = null;
            String error = null;
            boolean maybePw = false;
            try {
                OpenHelper.prune(this);
                File cache = OpenHelper.exportDir(this);
                //noinspection ResultOfMethodCallIgnored
                cache.mkdirs();
                Set<String> only = new HashSet<>();
                only.add(entryPath);
                ArchiveEngine.extract(archive, cache, ArchiveEngine.Overwrite.OVERWRITE,
                        usedPw, only, (pct, name) ->
                                runOnUiThread(() -> progress.setProgressCompat(pct, true)));
                out = new File(cache, entryPath);
                if (!out.exists()) {
                    error = getString(R.string.toast_failed, entryPath);
                }
            } catch (Throwable t) {
                App.diag("open entry failed: " + t);
                error = String.valueOf(t.getMessage());
                String low = error.toLowerCase(Locale.ROOT);
                maybePw = low.contains("password") || low.contains("encrypted");
            }
            final File fout = out;
            final String ferr = error;
            final boolean fMaybePw = maybePw;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                progress.setVisibility(View.GONE);
                progress.setIndeterminate(false);
                updateSubtitle();
                if (fout == null) {
                    if (fMaybePw) {
                        askPassword(usedPw, pw -> openEntry(n, pw));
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
                OpenHelper.open(this, fout.getAbsolutePath(), fout.getName());
            });
        });
    }

    final class NodeAdapter extends RecyclerView.Adapter<NodeVH> {

        private final List<ArchiveTree.Node> data;

        NodeAdapter(List<ArchiveTree.Node> data) {
            this.data = data;
        }

        @NonNull
        @Override
        public NodeVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_file, parent, false);
            return new NodeVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull NodeVH h, int position) {
            ArchiveTree.Node n = data.get(position);
            boolean dark = UiStyle.isDark(ArchiveActivity.this);
            h.name.setText(n.name);
            h.icon.setBackground(null);
            h.icon.setPadding(0, 0, 0, 0);

            if (n.dir) {
                h.icon.setVisibility(View.VISIBLE);
                h.chip.setVisibility(View.GONE);
                int pad = UiStyle.dp(ArchiveActivity.this, 9);
                h.icon.setPadding(pad, pad, pad, pad);
                h.icon.setBackground(UiStyle.roundRect(
                        UiStyle.primaryContainer(ArchiveActivity.this),
                        UiStyle.dp(ArchiveActivity.this, 14)));
                h.icon.setImageResource(R.drawable.ic_folder);
                h.detail.setText(getString(R.string.archive_folder_detail, n.childCount,
                        Formatter.formatShortFileSize(ArchiveActivity.this, n.size)));
            } else {
                h.icon.setVisibility(View.GONE);
                h.chip.setVisibility(View.VISIBLE);
                String ext = BrowserState.extensionOf(n.name);
                int[] pair = UiStyle.tonalBadgeColors(ext, dark);
                h.chip.setText(ext);
                h.chip.setTextColor(pair[1]);
                h.chip.setBackground(UiStyle.roundRect(
                        pair[0], UiStyle.dp(ArchiveActivity.this, 14)));
                h.detail.setText(Formatter.formatShortFileSize(ArchiveActivity.this, n.size));
            }

            boolean sel = selected.contains(n.filterPath());
            h.itemView.setBackground(UiStyle.ripple(ArchiveActivity.this,
                    sel ? UiStyle.secondaryContainer(ArchiveActivity.this) : Color.TRANSPARENT, 16));

            h.itemView.setOnClickListener(v -> {
                if (!selected.isEmpty() && !n.dir) {
                    toggleNode(n, h.getAbsoluteAdapterPosition());
                } else {
                    openEntry(n, archivePassword);
                }
            });
            h.iconBox.setOnClickListener(v -> toggleNode(n, h.getAbsoluteAdapterPosition()));
            h.itemView.setOnLongClickListener(v -> {
                toggleNode(n, h.getAbsoluteAdapterPosition());
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    static final class NodeVH extends RecyclerView.ViewHolder {
        final View iconBox;
        final ImageView icon;
        final TextView chip;
        final TextView name;
        final TextView detail;

        NodeVH(View v) {
            super(v);
            iconBox = v.findViewById(R.id.iconBox);
            icon = v.findViewById(R.id.icon);
            chip = v.findViewById(R.id.chip);
            name = v.findViewById(R.id.name);
            detail = v.findViewById(R.id.detail);
        }
    }
}
