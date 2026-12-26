package com.zfile.app;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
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
import com.google.android.material.materialswitch.MaterialSwitch;
import com.zfile.app.index.FileIndex;
import com.zfile.app.index.IndexService;
import com.zfile.app.index.IndexWatcher;
import com.zfile.app.index.Indexer;
import com.zfile.app.media.Thumbs;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.ShizukuBinderState;
import com.zfile.app.shell.ShizukuShell;
import com.zfile.app.ui.UiStyle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Partitioned settings page using M3 Expressive grouped cards and MaterialSwitch toggles.
 */
public class SettingsSectionActivity extends AppCompatActivity {

    public static final String EXTRA_SECTION = "section";

    public static final int SECTION_UI = 0;
    public static final int SECTION_FILES = 1;
    public static final int SECTION_PERMISSIONS = 2;
    public static final int SECTION_INDEX = 3;
    public static final int SECTION_GENERAL = 4;
    public static final int SECTION_ARCHIVE = 5;

    private static final int REQ_SHIZUKU = 4301;

    private int section;
    private LinearLayout container;
    private long cachedThumbBytes = -1;
    private boolean thumbBytesLoading;
    private final Runnable indexRefresh = this::refreshIndex;

    private static final class RowSpec {
        final String title;
        final String value;
        final boolean isSwitch;
        final boolean checked;
        final View.OnClickListener click;

        RowSpec(String title, String value, View.OnClickListener click) {
            this.title = title;
            this.value = value;
            this.isSwitch = false;
            this.checked = false;
            this.click = click;
        }

        RowSpec(String title, boolean checked, View.OnClickListener click) {
            this.title = title;
            this.value = "";
            this.isSwitch = true;
            this.checked = checked;
            this.click = click;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_settings);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        section = getIntent() == null ? SECTION_UI
                : getIntent().getIntExtra(EXTRA_SECTION, SECTION_UI);
        toolbar.setTitle(titleOf(section));
        toolbar.setNavigationOnClickListener(v -> finish());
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

    @Override
    protected void onResume() {
        super.onResume();
        ShizukuBinderState.invalidate();
        if (section == SECTION_FILES) {
            refreshThumbBytes();
        }
        build();
    }

    @Override
    protected void onPause() {
        if (container != null) {
            container.removeCallbacks(indexRefresh);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (container != null) {
            container.removeCallbacks(indexRefresh);
        }
        super.onDestroy();
    }

    private void refreshThumbBytes() {
        if (thumbBytesLoading) {
            return;
        }
        thumbBytesLoading = true;
        Privilege.pool().execute(() -> {
            long bytes = Thumbs.diskBytes();
            runOnUiThread(() -> {
                thumbBytesLoading = false;
                cachedThumbBytes = bytes;
                if (!isFinishing() && !isDestroyed() && section == SECTION_FILES) {
                    build();
                }
            });
        });
    }

    private void build() {
        container.removeCallbacks(indexRefresh);
        container.removeAllViews();

        List<RowSpec> rows = new ArrayList<>();
        switch (section) {
            case SECTION_UI:
                rows.add(new RowSpec(getString(R.string.setting_theme), themeLabel(), v -> pickTheme()));
                rows.add(new RowSpec(getString(R.string.setting_language), langLabel(), v -> pickLanguage()));
                rows.add(new RowSpec(getString(R.string.setting_folder_style), folderStyleLabel(),
                        v -> pickFolderStyle()));
                rows.add(new RowSpec(getString(R.string.setting_font_scale), fontScaleLabel(),
                        v -> pickFontScale()));
                rows.add(new RowSpec(getString(R.string.setting_item_size), itemSizeLabel(),
                        v -> pickItemSize()));
                rows.add(new RowSpec(getString(R.string.setting_show_fab),
                        Prefs.getBool(Prefs.KEY_SHOW_FAB, true), v -> {
                            Prefs.putBool(Prefs.KEY_SHOW_FAB,
                                    !Prefs.getBool(Prefs.KEY_SHOW_FAB, true));
                            build();
                        }));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    rows.add(new RowSpec(getString(R.string.setting_dynamic_color),
                            Prefs.getBool(Prefs.KEY_DYNAMIC_COLOR, true), v -> {
                                Prefs.putBool(Prefs.KEY_DYNAMIC_COLOR,
                                        !Prefs.getBool(Prefs.KEY_DYNAMIC_COLOR, true));
                                recreate();
                            }));
                }
                break;

            case SECTION_FILES:
                rows.add(new RowSpec(getString(R.string.setting_view), viewLabel(), v -> pickViewMode()));
                rows.add(new RowSpec(getString(R.string.setting_sort), sortLabel(), v -> pickSort()));
                rows.add(new RowSpec(getString(R.string.setting_sort_desc),
                        Prefs.getBool(Prefs.KEY_SORT_DESC, false), v -> {
                            Prefs.putBool(Prefs.KEY_SORT_DESC,
                                    !Prefs.getBool(Prefs.KEY_SORT_DESC, false));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_show_hidden),
                        Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false), v -> {
                            Prefs.putBool(Prefs.KEY_SHOW_HIDDEN,
                                    !Prefs.getBool(Prefs.KEY_SHOW_HIDDEN, false));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_thumbnails),
                        Prefs.getBool(Prefs.KEY_THUMBS, true), v -> {
                            Prefs.putBool(Prefs.KEY_THUMBS,
                                    !Prefs.getBool(Prefs.KEY_THUMBS, true));
                            Thumbs.clear();
                            cachedThumbBytes = 0;
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_pdf_thumbs),
                        Prefs.getBool(Prefs.KEY_PDF_THUMBS, true), v -> {
                            Prefs.putBool(Prefs.KEY_PDF_THUMBS,
                                    !Prefs.getBool(Prefs.KEY_PDF_THUMBS, true));
                            Thumbs.clear();
                            cachedThumbBytes = 0;
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_thumb_cache),
                        thumbCacheLabel(), v -> {
                            Thumbs.clear();
                            cachedThumbBytes = 0;
                            toast(getString(R.string.thumb_cache_cleared));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_chip),
                        Prefs.getBool(Prefs.KEY_SHOW_CHIP, true), v -> {
                            Prefs.putBool(Prefs.KEY_SHOW_CHIP,
                                    !Prefs.getBool(Prefs.KEY_SHOW_CHIP, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_show_count),
                        Prefs.getBool(Prefs.KEY_SHOW_COUNT, true), v -> {
                            Prefs.putBool(Prefs.KEY_SHOW_COUNT,
                                    !Prefs.getBool(Prefs.KEY_SHOW_COUNT, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_show_date),
                        Prefs.getBool(Prefs.KEY_SHOW_DATE, true), v -> {
                            Prefs.putBool(Prefs.KEY_SHOW_DATE,
                                    !Prefs.getBool(Prefs.KEY_SHOW_DATE, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_show_size),
                        Prefs.getBool(Prefs.KEY_SHOW_SIZE, true), v -> {
                            Prefs.putBool(Prefs.KEY_SHOW_SIZE,
                                    !Prefs.getBool(Prefs.KEY_SHOW_SIZE, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_clip_expand),
                        String.valueOf(Prefs.getInt(Prefs.KEY_CLIP_EXPAND, 5)),
                        v -> pickClipExpand()));
                break;

            case SECTION_PERMISSIONS:
                rows.add(new RowSpec(getString(R.string.all_files_title),
                        App.hasAllFilesAccess(this) ? "OK" : "—", v -> openAllFiles()));
                rows.add(new RowSpec(getString(R.string.setting_privilege), privilegeLabel(),
                        v -> pickPrivilege()));
                rows.add(new RowSpec(getString(R.string.menu_privilege), privilegeState(),
                        v -> refreshPrivilege()));
                if (Privilege.mode() == Privilege.MODE_SHIZUKU) {
                    rows.add(new RowSpec(getString(R.string.privilege_grant), "", v -> {
                        if (!ShizukuShell.ping()) {
                            toast(getString(R.string.privilege_state_shizuku_no_binder));
                            return;
                        }
                        ShizukuShell.request(REQ_SHIZUKU);
                        toast(getString(R.string.privilege_grant));
                    }));
                }
                break;

            case SECTION_GENERAL:
                rows.add(new RowSpec(getString(R.string.setting_home_dir), homeDirLabel(),
                        v -> pickHomeDir()));
                rows.add(new RowSpec(getString(R.string.setting_pull_refresh),
                        Prefs.getBool(Prefs.KEY_PULL_REFRESH, true), v -> {
                            Prefs.putBool(Prefs.KEY_PULL_REFRESH,
                                    !Prefs.getBool(Prefs.KEY_PULL_REFRESH, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_confirm_overwrite),
                        Prefs.getBool(Prefs.KEY_CONFIRM_OVERWRITE, true), v -> {
                            Prefs.putBool(Prefs.KEY_CONFIRM_OVERWRITE,
                                    !Prefs.getBool(Prefs.KEY_CONFIRM_OVERWRITE, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_delete_after_compress),
                        Prefs.getBool(Prefs.KEY_DELETE_AFTER_COMPRESS, false), v -> {
                            Prefs.putBool(Prefs.KEY_DELETE_AFTER_COMPRESS,
                                    !Prefs.getBool(Prefs.KEY_DELETE_AFTER_COMPRESS, false));
                            build();
                        }));
                break;

            case SECTION_ARCHIVE:
                rows.add(new RowSpec(getString(R.string.setting_default_format),
                        Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip").toUpperCase(Locale.ROOT),
                        v -> pickDefaultFormat()));
                rows.add(new RowSpec(getString(R.string.setting_zip_confirm), zipConfirmLabel(),
                        v -> pickZipConfirm()));
                rows.add(new RowSpec(getString(R.string.setting_7z_solid),
                        Prefs.getBool(Prefs.KEY_7Z_SOLID, true), v -> {
                            Prefs.putBool(Prefs.KEY_7Z_SOLID,
                                    !Prefs.getBool(Prefs.KEY_7Z_SOLID, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.setting_compress_level), levelLabel(),
                        v -> pickLevel()));
                rows.add(new RowSpec(getString(R.string.setting_7z_dict), dictLabel(),
                        v -> pickDict()));
                rows.add(new RowSpec(getString(R.string.setting_7z_threads), threadsLabel(),
                        v -> pickThreads()));
                break;

            default:
                rows.add(new RowSpec(getString(R.string.setting_index_enabled),
                        Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true), v -> toggleIndexSwitch()));
                rows.add(new RowSpec(getString(R.string.setting_index), indexLabel(),
                        v -> askBuildIndex()));
                rows.add(new RowSpec(getString(R.string.index_last_built), indexAge(),
                        v -> build()));
                rows.add(new RowSpec(getString(R.string.setting_index_interval), intervalLabel(),
                        v -> pickIndexInterval()));
                rows.add(new RowSpec(getString(R.string.setting_index_all),
                        Prefs.getBool(Prefs.KEY_INDEX_ALL, true), v -> {
                            Prefs.putBool(Prefs.KEY_INDEX_ALL,
                                    !Prefs.getBool(Prefs.KEY_INDEX_ALL, true));
                            build();
                        }));
                rows.add(new RowSpec(getString(R.string.index_rescan), "", v -> rescanIndex()));
                rows.add(new RowSpec(getString(R.string.index_rebuild), "", v -> buildIndex()));
                rows.add(new RowSpec(getString(R.string.setting_index_delete), "",
                        v -> askDeleteIndex()));
                break;
        }

        for (int i = 0; i < rows.size(); i++) {
            addRowCard(rows.get(i), i, rows.size());
        }

        if (section == SECTION_INDEX && Indexer.isRunning()) {
            container.postDelayed(indexRefresh, 800);
        }
    }

    private void addRowCard(RowSpec spec, int index, int total) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(UiStyle.dp(this, 60));
        row.setPadding(UiStyle.dp(this, 18), UiStyle.dp(this, 12),
                UiStyle.dp(this, 16), UiStyle.dp(this, 12));
        row.setBackground(UiStyle.segmentedCardBg(this, index, total, 22, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = index < total - 1 ? UiStyle.dp(this, 2) : 0;
        row.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(spec.title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(UiStyle.onSurface(this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginEnd(UiStyle.dp(this, 12));
        row.addView(t, tlp);

        if (spec.isSwitch) {
            MaterialSwitch sw = new MaterialSwitch(this);
            sw.setChecked(spec.checked);
            sw.setClickable(false);
            sw.setFocusable(false);
            row.addView(sw);
        } else if (spec.value != null && !spec.value.isEmpty()) {
            TextView pill = new TextView(this);
            pill.setText(spec.value);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            pill.setTextColor(UiStyle.onSecondaryContainer(this));
            pill.setBackground(UiStyle.roundRect(
                    UiStyle.surfaceContainerHigh(this), UiStyle.dp(this, 12)));
            pill.setPadding(UiStyle.dp(this, 12), UiStyle.dp(this, 5),
                    UiStyle.dp(this, 12), UiStyle.dp(this, 5));
            pill.setMaxLines(1);
            row.addView(pill);
        }

        row.setOnClickListener(spec.click);
        container.addView(row);
    }

    private void refreshIndex() {
        if (isFinishing() || isDestroyed() || section != SECTION_INDEX) {
            return;
        }
        build();
    }

    private void pickClipExpand() {
        final int[] values = {3, 5, 10, 20};
        String[] labels = {"3", "5", "10", "20"};
        int current = Prefs.getInt(Prefs.KEY_CLIP_EXPAND, 5);
        int checked = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_clip_expand)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Prefs.putInt(Prefs.KEY_CLIP_EXPAND, values[w]);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String zipConfirmLabel() {
        int mb = Prefs.getInt(Prefs.KEY_ZIP_CONFIRM_MB, 100);
        return mb <= 0 ? getString(R.string.no_confirm) : mb + " MB";
    }

    private void pickZipConfirm() {
        final int[] values = {0, 100, 500, 1024};
        String[] labels = {getString(R.string.no_confirm), "100 MB", "500 MB", "1 GB"};
        int current = Prefs.getInt(Prefs.KEY_ZIP_CONFIRM_MB, 100);
        int checked = 1;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_zip_confirm)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Prefs.putInt(Prefs.KEY_ZIP_CONFIRM_MB, values[w]);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private void pickDefaultFormat() {
        String[] labels = {"ZIP", "7Z"};
        String current = Prefs.getString(Prefs.KEY_DEFAULT_FORMAT, "zip");
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_default_format)
                .setSingleChoiceItems(labels, "7z".equals(current) ? 1 : 0, (d, w) -> {
                    Prefs.putString(Prefs.KEY_DEFAULT_FORMAT, w == 1 ? "7z" : "zip");
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String itemSizeLabel() {
        switch (Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1)) {
            case 0:
                return getString(R.string.size_compact);
            case 2:
                return getString(R.string.size_large);
            default:
                return getString(R.string.size_normal);
        }
    }

    private void pickItemSize() {
        String[] opts = {getString(R.string.size_compact), getString(R.string.size_normal),
                getString(R.string.size_large)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_item_size)
                .setSingleChoiceItems(opts, Prefs.getInt(Prefs.KEY_ITEM_SIZE, 1), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_ITEM_SIZE, w);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String dictLabel() {
        int mb = Prefs.getInt(Prefs.KEY_7Z_DICT, 0);
        return mb <= 0 ? getString(R.string.dict_auto) : mb + " MB";
    }

    private void pickDict() {
        final int[] values = {0, 16, 32, 64, 128};
        String[] labels = {getString(R.string.dict_auto), "16 MB", "32 MB", "64 MB", "128 MB"};
        int current = Prefs.getInt(Prefs.KEY_7Z_DICT, 0);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_7z_dict)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Prefs.putInt(Prefs.KEY_7Z_DICT, values[w]);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String threadsLabel() {
        int n = Prefs.getInt(Prefs.KEY_7Z_THREADS, 0);
        return n <= 0 ? getString(R.string.threads_auto) : String.valueOf(n);
    }

    private void pickThreads() {
        final int[] values = {0, 1, 2, 4, 8};
        String[] labels = {getString(R.string.threads_auto), "1", "2", "4", "8"};
        int current = Prefs.getInt(Prefs.KEY_7Z_THREADS, 0);
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_7z_threads)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Prefs.putInt(Prefs.KEY_7Z_THREADS, values[w]);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String levelLabel() {
        int level = Prefs.getInt(Prefs.KEY_COMPRESS_LEVEL, 5);
        if (level <= 0) {
            return getString(R.string.level_store);
        }
        if (level <= 1) {
            return getString(R.string.level_fast);
        }
        if (level >= 9) {
            return getString(R.string.level_max);
        }
        return getString(R.string.level_normal);
    }

    private void pickLevel() {
        final int[] values = {0, 1, 5, 9};
        String[] labels = {getString(R.string.level_store), getString(R.string.level_fast),
                getString(R.string.level_normal), getString(R.string.level_max)};
        int current = Prefs.getInt(Prefs.KEY_COMPRESS_LEVEL, 5);
        int checked = 2;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_compress_level)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Prefs.putInt(Prefs.KEY_COMPRESS_LEVEL, values[w]);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String thumbCacheLabel() {
        if (cachedThumbBytes < 0) {
            return "…";
        }
        return Formatter.formatShortFileSize(this, cachedThumbBytes);
    }

    private String fontScaleLabel() {
        switch (Prefs.getInt(Prefs.KEY_FONT_SCALE, 1)) {
            case 0:
                return getString(R.string.font_small);
            case 2:
                return getString(R.string.font_large);
            default:
                return getString(R.string.font_normal);
        }
    }

    private void pickFontScale() {
        String[] opts = {getString(R.string.font_small), getString(R.string.font_normal),
                getString(R.string.font_large)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_font_scale)
                .setSingleChoiceItems(opts, Prefs.getInt(Prefs.KEY_FONT_SCALE, 1), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_FONT_SCALE, w);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String homeDirLabel() {
        String dir = Prefs.getString(Prefs.KEY_HOME_DIR, "");
        return dir.isEmpty() ? getString(R.string.loc_device) : dir;
    }

    private void pickHomeDir() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        String current = Prefs.getString(Prefs.KEY_HOME_DIR, "");
        et.setText(current.isEmpty()
                ? Environment.getExternalStorageDirectory().getAbsolutePath() : current);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_home_dir)
                .setView(UiStyle.dialogInput(this, et))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    Prefs.putString(Prefs.KEY_HOME_DIR, et.getText().toString().trim());
                    build();
                })
                .show();
    }

    private String viewLabel() {
        switch (Prefs.getInt(Prefs.KEY_VIEW_MODE, 0)) {
            case 1:
                return getString(R.string.view_compact);
            case 2:
                return getString(R.string.view_grid);
            default:
                return getString(R.string.view_detail);
        }
    }

    private void pickViewMode() {
        String[] opts = {getString(R.string.view_detail), getString(R.string.view_compact),
                getString(R.string.view_grid)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_view)
                .setSingleChoiceItems(opts, Prefs.getInt(Prefs.KEY_VIEW_MODE, 0), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_VIEW_MODE, w);
                    Prefs.putBool(Prefs.KEY_GRID, w == 2);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String sortLabel() {
        switch (Prefs.getInt(Prefs.KEY_SORT, 0)) {
            case 1:
                return getString(R.string.sort_size);
            case 2:
                return getString(R.string.sort_date);
            case 3:
                return getString(R.string.sort_type);
            default:
                return getString(R.string.sort_name);
        }
    }

    private void pickSort() {
        String[] opts = {getString(R.string.sort_name), getString(R.string.sort_size),
                getString(R.string.sort_date), getString(R.string.sort_type)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_sort)
                .setSingleChoiceItems(opts, Prefs.getInt(Prefs.KEY_SORT, 0), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_SORT, w);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private String titleOf(int s) {
        switch (s) {
            case SECTION_FILES:
                return getString(R.string.section_files);
            case SECTION_PERMISSIONS:
                return getString(R.string.section_permissions);
            case SECTION_INDEX:
                return getString(R.string.section_index);
            case SECTION_GENERAL:
                return getString(R.string.section_general);
            case SECTION_ARCHIVE:
                return getString(R.string.section_archive);
            default:
                return getString(R.string.section_ui);
        }
    }

    private String themeLabel() {
        switch (Prefs.getInt(Prefs.KEY_THEME, 0)) {
            case 1:
                return getString(R.string.theme_light);
            case 2:
                return getString(R.string.theme_dark);
            default:
                return getString(R.string.theme_system);
        }
    }

    private String langLabel() {
        String tag = Prefs.getString(Prefs.KEY_LANG, "");
        if (tag.isEmpty()) {
            return getString(R.string.theme_system);
        }
        return tag.equals("zh") ? "中文" : "English";
    }

    private String privilegeLabel() {
        switch (Privilege.mode()) {
            case Privilege.MODE_ROOT:
                return getString(R.string.privilege_root);
            case Privilege.MODE_SHIZUKU:
                return getString(R.string.privilege_shizuku);
            default:
                return getString(R.string.privilege_none);
        }
    }

    private String privilegeState() {
        switch (Privilege.mode()) {
            case Privilege.MODE_ROOT:
                return Privilege.shell() != null
                        ? getString(R.string.privilege_state_root_ok)
                        : getString(R.string.privilege_state_root_missing);
            case Privilege.MODE_SHIZUKU:
                switch (ShizukuShell.state()) {
                    case ShizukuShell.STATE_READY:
                        return getString(R.string.privilege_state_shizuku_ok,
                                String.valueOf(ShizukuShell.version()));
                    case ShizukuShell.STATE_NO_PERMISSION:
                        return getString(R.string.privilege_state_shizuku_no_perm);
                    case ShizukuShell.STATE_NO_BINDER:
                        return getString(R.string.privilege_state_shizuku_no_binder);
                    default:
                        return getString(R.string.privilege_state_shizuku_missing);
                }
            default:
                return getString(R.string.privilege_state_none);
        }
    }

    private void toggleIndexSwitch() {
        boolean on = Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true);
        if (on) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.index_off_title)
                    .setMessage(R.string.index_off_msg)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.ok, (d, w) -> {
                        Prefs.putBool(Prefs.KEY_INDEX_ENABLED, false);
                        IndexWatcher.stop();
                        Indexer.deleteIndex();
                        toast(getString(R.string.index_deleted));
                        build();
                    })
                    .show();
            return;
        }
        Prefs.putBool(Prefs.KEY_INDEX_ENABLED, true);
        IndexWatcher.start();
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.index_on_title)
                .setMessage(R.string.index_on_msg)
                .setNegativeButton(R.string.not_now, (d, w) -> build())
                .setPositiveButton(R.string.build_now, (d, w) -> {
                    build();
                    buildIndex();
                })
                .show();
    }

    private String intervalLabel() {
        int m = Prefs.getInt(Prefs.KEY_INDEX_INTERVAL_MIN, 1440);
        switch (m) {
            case 0:
                return getString(R.string.interval_off);
            case 30:
                return getString(R.string.interval_30);
            case 60:
                return getString(R.string.interval_60);
            case 360:
                return getString(R.string.interval_360);
            case 10080:
                return getString(R.string.interval_10080);
            default:
                return getString(R.string.interval_1440);
        }
    }

    private void pickIndexInterval() {
        final int[] values = {0, 30, 60, 360, 1440, 10080};
        String[] labels = {getString(R.string.interval_off), getString(R.string.interval_30),
                getString(R.string.interval_60), getString(R.string.interval_360),
                getString(R.string.interval_1440), getString(R.string.interval_10080)};
        int current = Prefs.getInt(Prefs.KEY_INDEX_INTERVAL_MIN, 1440);
        int checked = 4;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_index_interval)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    Prefs.putInt(Prefs.KEY_INDEX_INTERVAL_MIN, values[w]);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private void askDeleteIndex() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_index_delete)
                .setMessage(indexLabel())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.setting_index_delete, (d, w) -> {
                    Indexer.deleteIndex();
                    toast(getString(R.string.index_deleted));
                    build();
                })
                .show();
    }

    private String indexLabel() {
        long n = Indexer.rows();
        if (Indexer.isRunning()) {
            return getString(R.string.index_running);
        }
        if (n == 0 || Indexer.indexedAt() == 0) {
            return getString(R.string.index_incomplete);
        }
        String size = Formatter.formatShortFileSize(this, FileIndex.cachedBytes());
        return getString(R.string.index_size,
                getString(R.string.items_count, (int) Math.min(n, Integer.MAX_VALUE)), size);
    }

    private String indexAge() {
        if (Indexer.isRunning()) {
            return getString(R.string.index_running);
        }
        return SearchActivity.ageLabel(this);
    }

    private void askBuildIndex() {
        if (Indexer.isRunning()) {
            toast(getString(R.string.index_running));
            return;
        }
        long n = Indexer.rows();
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_index)
                .setMessage(indexLabel())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(n == 0 ? R.string.index_build : R.string.index_rebuild,
                        (d, w) -> buildIndex())
                .show();
    }

    private void buildIndex() {
        if (!Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
            toast(getString(R.string.index_disabled_hint));
            return;
        }
        if (Indexer.isRunning()) {
            toast(getString(R.string.index_busy));
            return;
        }
        IndexService.startRebuild(this);
        toast(getString(R.string.index_running));
        build();
    }

    private void rescanIndex() {
        if (!Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
            toast(getString(R.string.index_disabled_hint));
            return;
        }
        if (Indexer.isRunning()) {
            toast(getString(R.string.index_busy));
            return;
        }
        IndexService.startRescan(this);
        toast(getString(R.string.index_running));
        build();
    }

    private String folderStyleLabel() {
        switch (Prefs.getInt(Prefs.KEY_FOLDER_STYLE, 0)) {
            case 1:
                return getString(R.string.folder_outline);
            case 2:
                return getString(R.string.folder_duotone);
            default:
                return getString(R.string.folder_filled);
        }
    }

    private void pickFolderStyle() {
        String[] opts = {getString(R.string.folder_filled),
                getString(R.string.folder_outline),
                getString(R.string.folder_duotone)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_folder_style)
                .setSingleChoiceItems(opts, Prefs.getInt(Prefs.KEY_FOLDER_STYLE, 0), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_FOLDER_STYLE, w);
                    d.dismiss();
                    build();
                })
                .show();
    }

    private void pickTheme() {
        String[] opts = {getString(R.string.theme_system), getString(R.string.theme_light),
                getString(R.string.theme_dark)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_theme)
                .setSingleChoiceItems(opts, Prefs.getInt(Prefs.KEY_THEME, 0), (d, w) -> {
                    Prefs.putInt(Prefs.KEY_THEME, w);
                    d.dismiss();
                    if (App.get() != null) {
                        App.get().applyTheme();
                    }
                    recreate();
                })
                .show();
    }

    private void pickLanguage() {
        String[] opts = {"跟随系统 / System", "中文", "English"};
        String[] tags = {"", "zh", "en"};
        int cur = 0;
        String now = Prefs.getString(Prefs.KEY_LANG, "");
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(now)) {
                cur = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_language)
                .setSingleChoiceItems(opts, cur, (d, w) -> {
                    Prefs.putString(Prefs.KEY_LANG, tags[w]);
                    d.dismiss();
                    AppCompatDelegate.setApplicationLocales(
                            tags[w].isEmpty() ? LocaleListCompat.getEmptyLocaleList()
                                    : LocaleListCompat.forLanguageTags(tags[w]));
                    recreate();
                })
                .show();
    }

    private void pickPrivilege() {
        String[] opts = {getString(R.string.privilege_none), getString(R.string.privilege_root),
                getString(R.string.privilege_shizuku)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.setting_privilege)
                .setSingleChoiceItems(opts, Privilege.mode(), (d, w) -> {
                    d.dismiss();
                    Privilege.setMode(w);
                    if (w == Privilege.MODE_SHIZUKU) {
                        ShizukuBinderState.invalidate();
                        if (ShizukuShell.ping() && !ShizukuShell.hasPermission()) {
                            ShizukuShell.request(REQ_SHIZUKU);
                        }
                    }
                    refreshPrivilege();
                    build();
                })
                .show();
    }

    private void refreshPrivilege() {
        Privilege.refresh((ok, detail) -> runOnUiThread(this::build));
    }

    private void openAllFiles() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
