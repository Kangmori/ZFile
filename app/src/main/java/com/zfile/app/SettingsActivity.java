package com.zfile.app;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.os.LocaleListCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zfile.app.index.FileIndex;
import com.zfile.app.index.Indexer;
import com.zfile.app.shell.Privilege;
import com.zfile.app.ui.UiStyle;

import java.util.Locale;

/**
 * Settings entry point: M3 Expressive grouped category cards with tonal icons and live summaries.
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
            Insets b = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        App.applySystemBarAppearance(this);
        build();
    }

    private void askReset() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_defaults)
                .setMessage(R.string.reset_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset_defaults, (d, w) -> {
                    Prefs.resetAll();
                    if (App.get() != null) {
                        App.get().applyTheme();
                    }
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList());
                    Toast.makeText(this, R.string.reset_done, Toast.LENGTH_SHORT).show();
                    recreate();
                })
                .show();
    }

    private void build() {
        container.removeAllViews();

        final int total = 7;
        addCard(0, total, R.drawable.ic_palette,
                getString(R.string.section_ui), uiSummary(),
                () -> open(SettingsSectionActivity.SECTION_UI));
        addCard(1, total, R.drawable.ic_folder,
                getString(R.string.section_files), filesSummary(),
                () -> open(SettingsSectionActivity.SECTION_FILES));
        addCard(2, total, R.drawable.ic_check_shield,
                getString(R.string.section_permissions), privilegeSummary(),
                () -> open(SettingsSectionActivity.SECTION_PERMISSIONS));
        addCard(3, total, R.drawable.ic_tune,
                getString(R.string.section_general), generalSummary(),
                () -> open(SettingsSectionActivity.SECTION_GENERAL));
        addCard(4, total, R.drawable.ic_search,
                getString(R.string.section_index), indexSummary(),
                () -> open(SettingsSectionActivity.SECTION_INDEX));
        addCard(5, total, R.drawable.ic_bucket_archive,
                getString(R.string.section_archive), archiveSummary(),
                () -> open(SettingsSectionActivity.SECTION_ARCHIVE));
        addCard(6, total, R.drawable.ic_info,
                getString(R.string.about), "",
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
        String fmt = Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip").toUpperCase(Locale.ROOT);
        int mb = Prefs.getInt(Prefs.KEY_ZIP_CONFIRM_MB, 100);
        return fmt + " · " + (mb <= 0 ? getString(R.string.no_confirm) : mb + " MB");
    }

    private String indexSummary() {
        long n = Indexer.rows();
        if (Indexer.isRunning()) {
            return getString(R.string.index_running);
        }
        return n == 0 ? getString(R.string.index_not_built)
                : getString(R.string.index_size,
                getString(R.string.items_count, (int) Math.min(n, Integer.MAX_VALUE)),
                Formatter.formatShortFileSize(this, FileIndex.cachedBytes()));
    }

    private void addCard(int index, int total, int iconRes, String title, String summary,
                         Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiStyle.dp(this, 16), UiStyle.dp(this, 15),
                UiStyle.dp(this, 14), UiStyle.dp(this, 15));
        row.setBackground(UiStyle.segmentedCardBg(this, index, total, 22, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = index < total - 1 ? UiStyle.dp(this, 2) : 0;
        row.setLayoutParams(lp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(UiStyle.onSecondaryContainer(this));
        int pad = UiStyle.dp(this, 9);
        icon.setPadding(pad, pad, pad, pad);
        icon.setBackground(UiStyle.roundRect(UiStyle.secondaryContainer(this),
                UiStyle.dp(this, 14)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                UiStyle.dp(this, 40), UiStyle.dp(this, 40));
        ilp.setMarginEnd(UiStyle.dp(this, 14));
        row.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(UiStyle.onSurface(this));
        texts.addView(t);

        if (summary != null && !summary.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(summary);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            s.setMaxLines(1);
            s.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            s.setTextColor(UiStyle.onSurfaceVariant(this));
            texts.addView(s);
        }
        row.addView(texts);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        row.addView(chevron, new LinearLayout.LayoutParams(
                UiStyle.dp(this, 22), UiStyle.dp(this, 22)));

        row.setOnClickListener(v -> action.run());
        container.addView(row);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
    }
}
