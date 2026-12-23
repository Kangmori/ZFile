package com.zfile.app;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;
import com.zfile.app.shell.Privilege;

/**
 * Settings entry point: one row per category, each opening a page of its own.
 */
public class SettingsActivity extends AppCompatActivity {

    private LinearLayout container;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(R.string.settings);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.settings);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_reset) {
                askReset();
                return true;
            }
            return false;
        });
        container = findViewById(R.id.container);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets b = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        App.applySystemBarAppearance(this);
        build();
    }

    private void askReset() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_defaults)
                .setMessage(R.string.reset_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset_defaults, (d, w) -> {
                    Prefs.resetAll();
                    if (App.get() != null) {
                        App.get().applyTheme();
                    }
                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                            androidx.core.os.LocaleListCompat.getEmptyLocaleList());
                    android.widget.Toast.makeText(this, R.string.reset_done,
                            android.widget.Toast.LENGTH_SHORT).show();
                    recreate();
                })
                .show();
    }
    private void build() {
        container.removeAllViews();

        addRow(getString(R.string.section_ui), uiSummary(),
                () -> open(SettingsSectionActivity.SECTION_UI));
        addRow(getString(R.string.section_files), filesSummary(),
                () -> open(SettingsSectionActivity.SECTION_FILES));
        addRow(getString(R.string.section_permissions), privilegeSummary(),
                () -> open(SettingsSectionActivity.SECTION_PERMISSIONS));
        addRow(getString(R.string.section_general), generalSummary(),
                () -> open(SettingsSectionActivity.SECTION_GENERAL));
        addRow(getString(R.string.section_index), indexSummary(),
                () -> open(SettingsSectionActivity.SECTION_INDEX));
        addRow(getString(R.string.section_archive), archiveSummary(),
                () -> open(SettingsSectionActivity.SECTION_ARCHIVE));
        addRow(getString(R.string.about), "",
                () -> startActivity(new Intent(this, AboutActivity.class)));
    }

    private void open(int section) {
        startActivity(new Intent(this, SettingsSectionActivity.class)
                .putExtra(SettingsSectionActivity.EXTRA_SECTION, section));
    }

    private String uiSummary() {
        String theme;
        switch (Prefs.getInt(Prefs.KEY_THEME, 0)) {
            case 1:
                theme = getString(R.string.theme_light);
                break;
            case 2:
                theme = getString(R.string.theme_dark);
                break;
            default:
                theme = getString(R.string.theme_system);
                break;
        }
        String lang = Prefs.getString(Prefs.KEY_LANG, "");
        String langText = lang.isEmpty() ? getString(R.string.theme_system)
                : (lang.equals("zh") ? "中文" : "English");
        return theme + " · " + langText;
    }

    private String filesSummary() {
        String view;
        switch (Prefs.getInt(Prefs.KEY_VIEW_MODE, 0)) {
            case 1:
                view = getString(R.string.view_compact);
                break;
            case 2:
                view = getString(R.string.view_grid);
                break;
            default:
                view = getString(R.string.view_detail);
                break;
        }
        String sort;
        switch (Prefs.getInt(Prefs.KEY_SORT, 0)) {
            case 1:
                sort = getString(R.string.sort_size);
                break;
            case 2:
                sort = getString(R.string.sort_date);
                break;
            case 3:
                sort = getString(R.string.sort_type);
                break;
            default:
                sort = getString(R.string.sort_name);
                break;
        }
        return view + " · " + sort;
    }

    private String privilegeSummary() {
        switch (Privilege.mode()) {
            case Privilege.MODE_ROOT:
                return getString(R.string.privilege_root);
            case Privilege.MODE_SHIZUKU:
                return getString(R.string.privilege_shizuku);
            default:
                return getString(R.string.privilege_none);
        }
    }

    private String generalSummary() {
        String dir = Prefs.getString(Prefs.KEY_HOME_DIR, "");
        return dir.isEmpty() ? getString(R.string.loc_device) : dir;
    }

    private String archiveSummary() {
        String fmt = Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip")
                .toUpperCase(java.util.Locale.ROOT);
        int mb = Prefs.getInt(Prefs.KEY_ZIP_CONFIRM_MB, 100);
        return fmt + " · " + (mb <= 0 ? getString(R.string.no_confirm) : mb + " MB");
    }
    private String indexSummary() {
        long n = com.zfile.app.index.Indexer.rows();
        if (com.zfile.app.index.Indexer.isRunning()) {
            return getString(R.string.index_running);
        }
        return n == 0 ? getString(R.string.index_not_built)
                : getString(R.string.index_size,
                getString(R.string.items_count, (int) Math.min(n, Integer.MAX_VALUE)),
                android.text.format.Formatter.formatShortFileSize(this,
                        com.zfile.app.index.FileIndex.cachedBytes()));
    }

    private void addRow(String title, String summary, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(18), dp(20), dp(18));
        row.setBackgroundResource(android.R.drawable.list_selector_background);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, 0xFF222222));
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);

        if (!summary.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(summary);
            s.setTextSize(13);
            s.setTextColor(MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF888888));
            row.addView(s);
        }

        row.setOnClickListener(v -> action.run());
        container.addView(row);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }
}
