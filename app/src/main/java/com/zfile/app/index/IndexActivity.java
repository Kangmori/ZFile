package com.zfile.app.index;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zfile.app.App;
import com.zfile.app.Prefs;
import com.zfile.app.R;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Dedicated index page: state, age, refresh / rebuild / delete. */
public class IndexActivity extends AppCompatActivity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView age;
    private TextView scope;
    private LinearProgressIndicator bar;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            if (Indexer.isRunning()) {
                handler.postDelayed(this, 600);
            }
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        buildUi();
        App.applySystemBarAppearance(this);
        handler.post(tick);
    }

    private void buildUi() {
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (d * 16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurface, Color.BLACK));

        MaterialToolbar toolbar = new MaterialToolbar(this);
        toolbar.setTitle(R.string.menu_index);
        toolbar.setNavigationIcon(R.drawable.ic_up);
        toolbar.setNavigationOnClickListener(v -> finish());
        root.addView(toolbar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (d * 56)));

        bar = new LinearProgressIndicator(this);
        bar.setIndeterminate(true);
        bar.setVisibility(View.GONE);
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (d * 4)));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, pad, pad, pad);

        status = addLine(body, getString(R.string.index_not_built), 16, true);
        age = addLine(body, "", 14, false);
        scope = addLine(body, "", 13, false);

        addButton(body, R.string.index_rescan, () -> {
            IndexService.startRescan(this);
            handler.post(tick);
        });
        addButton(body, R.string.index_rebuild, () -> {
            confirm(R.string.index_rebuild, () -> {
                IndexService.startRebuild(this);
                handler.post(tick);
            });
        });
        addButton(body, R.string.setting_index_delete, () -> confirm(
                R.string.setting_index_delete, () -> {
                    Indexer.deleteIndex();
                    toast(getString(R.string.index_deleted));
                    render();
                }));

        addButton(body, Prefs.getBool(Prefs.KEY_INDEX_ALL, true)
                ? R.string.setting_index_all : R.string.setting_index_all, () -> {
            Prefs.putBool(Prefs.KEY_INDEX_ALL, !Prefs.getBool(Prefs.KEY_INDEX_ALL, true));
            toast(getString(R.string.index_rebuild_hint));
            render();
        });
        addButton(body, R.string.setting_index_auto, () -> {
            Prefs.putBool(Prefs.KEY_INDEX_AUTO, !Prefs.getBool(Prefs.KEY_INDEX_AUTO, true));
            render();
        });

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        render();

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    private TextView addLine(LinearLayout parent, CharSequence text, int sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) {
            tv.setTypeface(null, android.graphics.Typeface.BOLD);
        }
        tv.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, Color.WHITE));
        tv.setPadding(0, 0, 0, (int) (getResources().getDisplayMetrics().density * 6));
        parent.addView(tv);
        return tv;
    }

    private void addButton(LinearLayout parent, int labelRes, Runnable action) {
        TextView tv = new TextView(this);
        tv.setText(label(parent, labelRes));
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        float d = getResources().getDisplayMetrics().density;
        tv.setPadding((int) (d * 12), (int) (d * 14), (int) (d * 12), (int) (d * 14));
        tv.setTextColor(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, 0xFF7C4DFF));
        tv.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        tv.setOnClickListener(v -> action.run());
        parent.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private CharSequence label(LinearLayout parent, int res) {
        if (res == R.string.setting_index_all) {
            return getString(res) + "  " + (Prefs.getBool(Prefs.KEY_INDEX_ALL, true)
                    ? getString(R.string.on) : getString(R.string.off));
        }
        if (res == R.string.setting_index_auto) {
            return getString(res) + "  " + (Prefs.getBool(Prefs.KEY_INDEX_AUTO, true)
                    ? getString(R.string.on) : getString(R.string.off));
        }
        return getString(res);
    }

    private void confirm(int messageRes, Runnable action) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(messageRes)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(messageRes, (d, w) -> action.run())
                .show();
    }

    private void render() {
        try {
        boolean running = Indexer.isRunning();
        bar.setVisibility(running ? View.VISIBLE : View.GONE);
        FileIndex idx = FileIndex.get();
        long n = Indexer.rows();
        String size = Formatter.formatShortFileSize(this, FileIndex.cachedBytes());

        if (running) {
            int done = Indexer.runningDirs() + Indexer.runningFiles();
            status.setText(getString(R.string.index_running_status, String.valueOf(done)));
        } else if (n == 0) {
            status.setText(getString(R.string.index_not_built));
        } else {
            status.setText(getString(R.string.index_size, n + " 条", size));
        }

        long at = Indexer.indexedAt();
        if (at > 0) {
            String when = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(at));
            age.setText(when + "  ·  " + com.zfile.app.SearchActivity.ageLabel(this));
        } else {
            age.setText(R.string.index_incomplete);
        }
        scope.setText(getString(R.string.index_scope,
                getString(Prefs.getBool(Prefs.KEY_INDEX_ALL, true)
                        ? R.string.index_scope_all : R.string.index_scope_common)));

        if (!running && handler.hasCallbacks(tick)) {
            handler.removeCallbacks(tick);
        }
        com.zfile.app.App.diag("index page: n=" + n + " at=" + at + " size=" + size);
        } catch (Throwable t) {
            com.zfile.app.App.diag("index page render failed: " + t);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
