package com.zfile.app;

import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.Shell;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Minimal text / script / code editor.
 *
 * <p>Reads and writes through plain {@code java.io} first; when the file lives outside the
 * app sandbox (e.g. {@code /Android/data} reached through Shizuku) it falls back to
 * {@code cat} for reading and to a base64 pipe for writing, so no byte streaming into a
 * shell stdin is required.
 */
public class TextActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "path";
    public static final String EXTRA_NAME = "name";

    private static final long SHELL_WRITE_LIMIT = 512L * 1024;

    private String path;
    private EditText editor;
    private TextView status;
    private TextView btnWrap;
    private String loadedText = "";
    private boolean wrap = true;
    private boolean dirty;
    /** Files open read only until the user unlocks them explicitly. */
    private boolean locked = true;
    /** True when writes have to go through the shell backend. */
    private boolean privileged;
    private android.view.MenuItem lockItem;
    /** Set when the file came in as a content:// or file:// uri from another app. */
    private android.net.Uri incoming;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_text);
        App.applySystemBarAppearance(this);

        path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PATH);
        incoming = getIntent() == null ? null : getIntent().getData();
        if (path == null && incoming != null) {
            path = com.zfile.app.open.OpenHelper.localCopyFrom(this, incoming,
                    getIntent().getStringExtra(EXTRA_NAME));
        }
        if (path == null) {
            Toast.makeText(this, getString(R.string.toast_failed, ""), Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        String name = path == null ? "" : new File(path).getName();

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(name);
        toolbar.setNavigationIcon(R.drawable.ic_up);
        toolbar.setNavigationOnClickListener(v -> confirmExit());
        toolbar.inflateMenu(R.menu.text);
        lockItem = toolbar.getMenu().findItem(R.id.action_lock);
        lockItem.setOnMenuItemClickListener(item -> {
            toggleLock();
            return true;
        });

        editor = findViewById(R.id.editor);
        status = findViewById(R.id.status);
        btnWrap = findViewById(R.id.btnWrap);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, App.bottomInset(insets));
            return WindowInsetsCompat.CONSUMED;
        });

        btnWrap.setOnClickListener(v -> {
            wrap = !wrap;
            editor.setHorizontallyScrolling(!wrap);
            editor.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            btnWrap.setAlpha(wrap ? 1f : 0.5f);
        });
        findViewById(R.id.btnSave).setOnClickListener(v -> save());

        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                boolean d = !s.toString().equals(loadedText);
                if (d != dirty) {
                    dirty = d;
                    updateStatus();
                }
            }
        });

        status.setText(R.string.loading);
        load();
    }

    /** Applies the current lock state to the editor and the toolbar action. */
    private void applyLock() {
        if (locked) {
            editor.setKeyListener(null);
            editor.clearFocus();
            hideKeyboard();
            findViewById(R.id.btnSave).setVisibility(View.GONE);
        } else {
            editor.setKeyListener(new android.text.method.NumberKeyListener() {
                @Override
                public int getInputType() {
                    return InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
                }

                @androidx.annotation.NonNull
                @Override
                protected char[] getAcceptedChars() {
                    return new char[0];
                }
            });
            editor.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setFocusableInTouchMode(true);
            findViewById(R.id.btnSave).setVisibility(View.VISIBLE);
        }
        if (lockItem != null) {
            lockItem.setIcon(locked ? R.drawable.ic_lock_closed : R.drawable.ic_lock_open);
            lockItem.setTitle(locked ? R.string.editor_readonly : R.string.editor_editable);
        }
        updateStatus();
    }

    private void hideKeyboard() {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(editor.getWindowToken(), 0);
        }
    }

    /** Asks for write access: unlocked outright when the file is writable, via shell otherwise. */
    private void toggleLock() {
        if (!locked) {
            boolean wasDirty = dirty;
            if (wasDirty) {
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.editor_unsaved)
                        .setMessage(R.string.editor_lock_hint)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.editor_discard, (d, w) -> {
                            load();
                            locked = true;
                            applyLock();
                        })
                        .show();
                return;
            }
            locked = true;
            applyLock();
            return;
        }
        File f = new File(path);
        if (f.canWrite()) {
            privileged = false;
            locked = false;
            applyLock();
            return;
        }
        if (!Privilege.isAvailable()) {
            toast(getString(R.string.editor_no_write));
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editor_unlock)
                .setMessage(R.string.editor_elevate)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    privileged = true;
                    locked = false;
                    applyLock();
                })
                .show();
    }

    private void load() {
        Privilege.pool().execute(() -> {
            String text = null;
            String error = null;
            try {
                text = read(path);
            } catch (Throwable t) {
                error = String.valueOf(t.getMessage());
            }
            final String ftext = text;
            final String ferr = error;
            runOnUiThread(() -> {
                if (ftext == null) {
                    status.setText(getString(R.string.toast_failed, ferr));
                    return;
                }
                loadedText = ftext;
                editor.setText(ftext);
                editor.setSelection(0);
                dirty = false;
                applyLock();
            });
        });
    }

    private String read(String p) throws Exception {
        File f = new File(p);
        if (f.isFile() && f.canRead()) {
            try (FileInputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                return new String(bos.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        Shell.Result r = Privilege.run("cat " + Shell.quote(p));
        if (r == null || !r.ok()) {
            throw new IllegalStateException(r == null ? "no privilege" : r.output);
        }
        return r.output;
    }

    private void save() {
        if (locked) {
            toast(getString(R.string.editor_readonly));
            return;
        }
        final String text = editor.getText().toString();
        if (text.equals(loadedText)) {
            toast(getString(R.string.editor_unchanged));
            return;
        }
        status.setText(R.string.editor_saving);
        Privilege.pool().execute(() -> {
            String error = null;
            try {
                write(path, text);
            } catch (Throwable t) {
                error = String.valueOf(t.getMessage());
                App.diag("text save failed: " + t);
            }
            final String ferr = error;
            runOnUiThread(() -> {
                if (ferr == null) {
                    loadedText = text;
                    dirty = false;
                    com.zfile.app.index.Indexer.updatePath(path);
                    updateStatus();
                    toast(getString(R.string.editor_saved));
                } else {
                    status.setText(getString(R.string.toast_failed, ferr));
                }
            });
        });
    }

    private void write(String p, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        File f = new File(p);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(bytes);
            return;
        } catch (Throwable direct) {
            App.diag("direct write failed, trying shell: " + direct);
        }
        if (bytes.length > SHELL_WRITE_LIMIT) {
            throw new IllegalStateException("file too large for shell write");
        }
        String b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
        Shell.Result r = Privilege.run(
                "printf '%s' " + Shell.quote(b64) + " | base64 -d > " + Shell.quote(p));
        if (r == null || !r.ok()) {
            throw new IllegalStateException(r == null ? "no privilege" : r.output);
        }
    }

    private void updateStatus() {
        String text = editor.getText().toString();
        String size = Formatter.formatShortFileSize(this,
                text.getBytes(StandardCharsets.UTF_8).length);
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        status.setText(getString(R.string.editor_status, size, String.valueOf(lines))
                + (locked ? "  ·  " + getString(R.string.editor_readonly) : "")
                + (privileged && !locked ? "  ·  " + getString(R.string.editor_editable) : "")
                + (dirty ? "  •" : ""));
    }

    private void confirmExit() {
        if (!dirty) {
            finish();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editor_unsaved)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.editor_discard, (d, w) -> finish())
                .show();
    }

    @Override
    public void onBackPressed() {
        confirmExit();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
