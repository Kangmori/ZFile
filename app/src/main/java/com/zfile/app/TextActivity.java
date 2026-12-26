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
    private static final int MENU_FIND = 0x0F1D;
    private static final int MENU_ENCODING = 0x0F1E;
    private static final long HIGHLIGHT_DELAY = 400;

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

    private com.zfile.app.ui.LineGutter gutter;
    private com.zfile.app.ui.ScrollPad scrollPad;
    /** Status text without the caret suffix, so the suffix can be rebuilt cleanly. */
    private String baseStatus = "";
    /** Offsets where each logical line starts; rebuilt when the text changes. */
    private int[] lineStarts = new int[]{0};
    /** Inertial scrolling, needed while read only because the stock fling is absent then. */
    private android.widget.OverScroller flingScroller;
    private android.view.VelocityTracker velocity;
    private float touchDownY;
    private float touchDownX;
    private float scrollLastY;
    private float scrollLastX;
    private long touchDownTime;
    private boolean scrollDragging;
    private boolean longPressFired;
    /** Charset used to read and write; detected from the file unless the user picks one. */
    private String charset;
    private android.os.Handler ui;
    private Runnable pendingHighlight;
    private View findBar;
    private EditText findInput;
    private EditText replaceInput;
    private TextView findStatus;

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
            // restored without a file (for example after an update): close without complaining
            finish();
            return;
        }
        String name = path == null ? "" : new File(path).getName();

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(name);
        toolbar.setNavigationIcon(R.drawable.ic_up);
        toolbar.setNavigationOnClickListener(v -> confirmExit());
        toolbar.inflateMenu(R.menu.text);
        toolbar.getMenu().add(0, MENU_FIND, 1, R.string.menu_find)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER);
        toolbar.getMenu().add(0, MENU_ENCODING, 2, R.string.menu_encoding)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_NEVER);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == MENU_FIND) {
                toggleFindBar();
                return true;
            }
            if (item.getItemId() == MENU_ENCODING) {
                pickEncoding();
                return true;
            }
            return false;
        });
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
            // setInputType reinstalls a text key listener, so the lock state is re-applied
            applyLock();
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
                rebuildLineStarts();
                gutter.invalidateMapping();
                gutter.setLineCount(Math.max(1, editor.getLineCount()));
                if (scrollPad != null) {
                    scrollPad.invalidate();
                }
                scheduleHighlight();
            }
        });

        ui = new android.os.Handler(android.os.Looper.getMainLooper());
        gutter = findViewById(R.id.gutter);
        gutter.attach(editor);
        scrollPad = findViewById(R.id.scrollPad);
        scrollPad.attach(editor);
        editor.setOnScrollChangeListener((v, sx, sy, ox, oy) -> {
            gutter.invalidate();
            if (scrollPad != null) {
                scrollPad.invalidate();
            }
            updateCursorLine();
        });
        editor.setOnTouchListener((v, ev) -> handleEditorTouch(v, ev));

        findBar = findViewById(R.id.findBar);
        findBar.setBackground(com.zfile.app.ui.UiStyle.roundRect(
                com.zfile.app.ui.UiStyle.surfaceContainerHigh(this),
                com.zfile.app.ui.UiStyle.dp(this, 18)));
        btnWrap.setBackground(com.zfile.app.ui.UiStyle.ripple(this,
                com.zfile.app.ui.UiStyle.secondaryContainer(this), 14));
        findViewById(R.id.btnSave).setBackground(com.zfile.app.ui.UiStyle.ripple(this,
                com.zfile.app.ui.UiStyle.primaryContainer(this), 14));
        findInput = findViewById(R.id.findInput);
        replaceInput = findViewById(R.id.replaceInput);
        findStatus = status;

        findViewById(R.id.findClose).setOnClickListener(v -> toggleFindBar());
        findViewById(R.id.findNext).setOnClickListener(v -> findStep(1));
        findViewById(R.id.findPrev).setOnClickListener(v -> findStep(-1));
        findViewById(R.id.replaceOne).setOnClickListener(v -> replaceCurrent());
        findViewById(R.id.replaceAll).setOnClickListener(v -> replaceAll());
        findInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                findStep(1, false);     // jump without stealing focus from the find box
            }
        });

        status.setText(R.string.loading);
        load();
    }

    /** Applies the current lock state to the editor and the toolbar action. */
    private void applyLock() {
        // changing the key listener can reset the caret and scroll; remember where we were
        final int keptStart = Math.max(0, editor.getSelectionStart());
        final int keptEnd = Math.max(0, editor.getSelectionEnd());
        final int keptX = editor.getScrollX();
        final int keptY = editor.getScrollY();
        if (locked) {
            // no key listener means no typing, but the scrolling movement method must stay:
            // it is what turns a quick swipe into a fling
            editor.setKeyListener(null);
            editor.setMovementMethod(android.text.method.ArrowKeyMovementMethod.getInstance());
            editor.clearFocus();
            hideKeyboard();
            findViewById(R.id.btnSave).setVisibility(View.GONE);
        } else {
            editor.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setKeyListener(android.text.method.TextKeyListener.getInstance(
                    false, android.text.method.TextKeyListener.Capitalize.NONE));
            editor.setMovementMethod(android.text.method.ArrowKeyMovementMethod.getInstance());
            editor.setFocusableInTouchMode(true);
            findViewById(R.id.btnSave).setVisibility(View.VISIBLE);
        }
        if (flingScroller != null) {
            flingScroller.abortAnimation();
            editor.removeCallbacks(flingStep);
        }
        if (lockItem != null) {
            lockItem.setIcon(locked ? R.drawable.ic_lock_closed : R.drawable.ic_lock_open);
            lockItem.setTitle(locked ? R.string.editor_readonly : R.string.editor_editable);
        }
        int len = editor.length();
        editor.setSelection(Math.min(keptStart, len), Math.min(keptEnd, len));
        editor.scrollTo(keptX, keptY);
        editor.post(() -> editor.scrollTo(keptX, keptY));   // after the relayout settles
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
        if (Privilege.shell() != null) {
            showElevateDialog();
            return;
        }
        if (Privilege.mode() == Privilege.MODE_NONE) {
            toast(getString(R.string.editor_no_write));
            return;
        }
        Privilege.refresh((ok, detail) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (ok) {
                showElevateDialog();
            } else {
                toast(getString(R.string.editor_no_write));
            }
        }));
    }

    private void showElevateDialog() {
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

    private void toggleFindBar() {
        boolean show = findBar.getVisibility() != View.VISIBLE;
        findBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            findInput.requestFocus();
            findInput.setSelection(findInput.getText().length());
            findStep(1, false);
        } else {
            hideKeyboard();
            findInput.clearFocus();
            replaceInput.clearFocus();
        }
    }

    /** Moves the selection to the next (or previous) occurrence, wrapping around. */
    private void findStep(int direction) {
        findStep(direction, false);
    }

    private void findStep(int direction, boolean focusEditor) {
        if (editor == null) {
            return;
        }
        String needle = findInput.getText().toString();
        String hay = editor.getText().toString();
        if (needle.isEmpty()) {
            updateStatus();
            return;
        }
        int total = countMatches(hay, needle);
        if (total == 0) {
            status.setText(getString(R.string.find_none));
            return;
        }
        int from = Math.max(0, Math.max(editor.getSelectionStart(), editor.getSelectionEnd()));
        int at;
        if (direction > 0) {
            at = hay.indexOf(needle, from);
            if (at < 0) {
                at = hay.indexOf(needle);
            }
        } else {
            int start = Math.max(0, Math.min(editor.getSelectionStart(), editor.getSelectionEnd()) - 1);
            at = hay.lastIndexOf(needle, start);
            if (at < 0) {
                at = hay.lastIndexOf(needle);
            }
        }
        if (at < 0) {
            status.setText(getString(R.string.find_none));
            return;
        }
        if (focusEditor) {
            editor.requestFocus();
        }
        editor.setSelection(at, at + needle.length());
        scrollToOffset(at);
        int index = countMatches(hay.substring(0, at), needle) + 1;
        status.setText(getString(R.string.find_count, index, total));
    }

    private void scrollToOffset(int offset) {
        android.text.Layout layout = editor.getLayout();
        if (layout == null) {
            return;
        }
        int line = layout.getLineForOffset(Math.max(0, Math.min(offset, editor.length())));
        int lineTop = layout.getLineTop(line);
        int viewport = editor.getHeight() - editor.getTotalPaddingTop()
                - editor.getTotalPaddingBottom();
        if (viewport <= 0) {
            return;
        }
        int targetY = Math.max(0, Math.min(editorScrollRange(), lineTop - viewport / 3));
        editor.scrollTo(editor.getScrollX(), targetY);
    }

    private static int countMatches(String hay, String needle) {
        if (needle.isEmpty()) {
            return 0;
        }
        int count = 0;
        int at = hay.indexOf(needle);
        while (at >= 0) {
            count++;
            at = hay.indexOf(needle, at + needle.length());
        }
        return count;
    }

    /** Replaces the current selection when it matches, otherwise jumps to one first. */
    private void replaceCurrent() {
        if (locked) {
            toast(getString(R.string.find_readonly));
            return;
        }
        String needle = findInput.getText().toString();
        if (needle.isEmpty()) {
            return;
        }
        int len = editor.length();
        int rawStart = editor.getSelectionStart();
        int rawEnd = editor.getSelectionEnd();
        int start = Math.max(0, Math.min(len, Math.min(rawStart, rawEnd)));
        int end = Math.max(0, Math.min(len, Math.max(rawStart, rawEnd)));
        String selected = editor.getText().toString().substring(start, end);
        if (!needle.equals(selected)) {
            findStep(1, false);
            len = editor.length();
            rawStart = editor.getSelectionStart();
            rawEnd = editor.getSelectionEnd();
            start = Math.max(0, Math.min(len, Math.min(rawStart, rawEnd)));
            end = Math.max(0, Math.min(len, Math.max(rawStart, rawEnd)));
            selected = editor.getText().toString().substring(start, end);
            if (!needle.equals(selected)) {
                return;
            }
        }
        editor.getText().replace(start, end, replaceInput.getText().toString());
        findStep(1, false);
    }

    private void replaceAll() {
        if (locked) {
            toast(getString(R.string.find_readonly));
            return;
        }
        String needle = findInput.getText().toString();
        if (needle.isEmpty()) {
            return;
        }
        String hay = editor.getText().toString();
        int total = countMatches(hay, needle);
        if (total == 0) {
            status.setText(getString(R.string.find_none));
            return;
        }
        String replaced = hay.replace(needle, replaceInput.getText().toString());
        editor.setText(replaced);
        toast(getString(R.string.replaced_count, total));
        findStep(1);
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
                rebuildLineStarts();
                applyLock();
                gutter.invalidateMapping();
                gutter.setLineCount(Math.max(1, editor.getLineCount()));
                if (scrollPad != null) {
                    scrollPad.invalidate();
                }
                scheduleHighlight();
            });
        });
    }

    /** Lets the user override the detected charset and re-reads the file. */
    private void pickEncoding() {
        final String[] names = {"UTF-8", "GBK", "GB18030"};
        String active = charset == null ? "UTF-8" : charset;
        int checked = 0;
        for (int i = 0; i < names.length; i++) {
            if (names[i].equalsIgnoreCase(active)) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.menu_encoding) + " · " + active)
                .setSingleChoiceItems(names, checked, (d, w) -> {
                    charset = names[w];
                    d.dismiss();
                    load();
                })
                .show();
    }

    /** Sniffs a BOM, then tries strict UTF-8, then falls back to GBK. */
    private static String detect(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return "UTF-8";
        }
        try {
            java.nio.charset.CharsetDecoder dec = java.nio.charset.StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            dec.decode(java.nio.ByteBuffer.wrap(bytes));
            return "UTF-8";
        } catch (Throwable ignored) {
            return "GBK";
        }
    }

    private String read(String p) throws Exception {
        File f = new File(p);
        if (f.isFile() && f.length() > TextEditor.MAX_BYTES) {
            throw new IllegalStateException(getString(R.string.file_too_large));
        }
        if (f.isFile() && f.canRead()) {
            try (FileInputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                byte[] bytes = bos.toByteArray();
                if (charset == null) {
                    charset = detect(bytes);
                }
                return new String(bytes, charset);
            }
        }
        Shell.Result r = Privilege.run("cat " + Shell.quote(p));
        if (r == null || !r.ok()) {
            throw new IllegalStateException(r == null ? "no privilege" : r.output);
        }
        if (charset == null) {
            charset = "UTF-8";
        }
        return r.output;
    }

    private void save() {
        save(false);
    }

    private void saveAndFinish() {
        save(true);
    }

    private void save(boolean finishOnSuccess) {
        if (locked) {
            toast(getString(R.string.editor_readonly));
            return;
        }
        final String text = editor.getText().toString();
        if (text.equals(loadedText)) {
            toast(getString(R.string.editor_unchanged));
            if (finishOnSuccess) {
                finish();
            }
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
                    if (finishOnSuccess) {
                        finish();
                    }
                } else {
                    status.setText(getString(R.string.toast_failed, ferr));
                }
            });
        });
    }

    private void write(String p, String text) throws Exception {
        String enc = charset == null ? "UTF-8" : charset;
        byte[] bytes = text.getBytes(enc);
        if (incoming != null && "content".equals(incoming.getScheme())) {
            java.io.OutputStream out = null;
            try {
                out = getContentResolver().openOutputStream(incoming, "wt");
            } catch (Throwable ignored) {
            }
            if (out == null) {
                out = getContentResolver().openOutputStream(incoming, "w");
            }
            if (out == null) {
                throw new IllegalStateException("cannot open destination stream");
            }
            try (java.io.OutputStream os = out) {
                os.write(bytes);
            }
            try (FileOutputStream cacheOut = new FileOutputStream(new File(p))) {
                cacheOut.write(bytes);
            } catch (Throwable ignored) {
            }
            return;
        }
        File f = new File(p);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(bytes);
            return;
        } catch (Throwable direct) {
            App.diag("direct write failed, trying shell: " + direct);
        }
        File tmp = null;
        try {
            File dir = com.zfile.app.open.OpenHelper.exportDir(this);
            tmp = File.createTempFile("zfile-save-", ".tmp", dir);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            Shell.Result r = Privilege.run(
                    "cp -f " + Shell.quote(tmp.getAbsolutePath()) + " " + Shell.quote(p));
            if (r != null && r.ok()) {
                return;
            }
            App.diag("temp copy write failed: " + (r == null ? "null" : r.output));
        } catch (Throwable tmpErr) {
            App.diag("temp file write failed: " + tmpErr);
        } finally {
            if (tmp != null) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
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

    /**
     * One gesture pipeline for both modes. Every touch is consumed so the field never
     * starts its own word selection or magnifier while the finger is only scrolling:
     * vertical drags scroll and fling, a tap places the caret, a still long press picks
     * the word under the finger.
     */
    private boolean handleEditorTouch(View v, android.view.MotionEvent ev) {
        if (flingScroller == null) {
            flingScroller = new android.widget.OverScroller(this);
        }
        int action = ev.getActionMasked();
        int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            flingScroller.abortAnimation();
            editor.removeCallbacks(flingStep);
            touchDownY = ev.getY();
            touchDownX = ev.getX();
            scrollLastY = ev.getY();
            scrollLastX = ev.getX();
            touchDownTime = ev.getEventTime();
            scrollDragging = false;
            longPressFired = false;
            if (velocity == null) {
                velocity = android.view.VelocityTracker.obtain();
            }
            velocity.clear();
            velocity.addMovement(ev);
            if (ui != null) {
                ui.postDelayed(longPressAction,
                        android.view.ViewConfiguration.getLongPressTimeout());
            }
            return true;
        }
        if (velocity == null) {
            velocity = android.view.VelocityTracker.obtain();
        }
        velocity.addMovement(ev);
        if (action == android.view.MotionEvent.ACTION_MOVE) {
            float dyTotal = ev.getY() - touchDownY;
            float dxTotal = ev.getX() - touchDownX;
            if (!scrollDragging && (Math.abs(dyTotal) > slop
                    || (!wrap && Math.abs(dxTotal) > slop))) {
                if (Math.abs(dyTotal) >= Math.abs(dxTotal) || !wrap) {
                    scrollDragging = true;
                    scrollLastY = ev.getY();
                    scrollLastX = ev.getX();
                    cancelLongPress();
                } else {
                    cancelLongPress();
                }
            } else if (!scrollDragging && Math.abs(dxTotal) > slop) {
                cancelLongPress();
            }
            if (!scrollDragging) {
                return true;
            }
            int rangeY = editorScrollRange();
            int movedY = Math.round(scrollLastY - ev.getY());
            int targetY = Math.max(0, Math.min(rangeY, editor.getScrollY() + movedY));
            int targetX = editor.getScrollX();
            if (!wrap) {
                int rangeX = editorScrollRangeX();
                int movedX = Math.round(scrollLastX - ev.getX());
                targetX = Math.max(0, Math.min(rangeX, editor.getScrollX() + movedX));
            }
            if (targetX != editor.getScrollX() || targetY != editor.getScrollY()) {
                editor.scrollTo(targetX, targetY);
            }
            scrollLastY = ev.getY();
            scrollLastX = ev.getX();
            return true;
        }
        if (action == android.view.MotionEvent.ACTION_UP
                || action == android.view.MotionEvent.ACTION_CANCEL) {
            cancelLongPress();
            boolean wasDragging = scrollDragging;
            scrollDragging = false;
            float scrollVy = 0f;
            float scrollVx = 0f;
            if (velocity != null) {
                velocity.computeCurrentVelocity(1000, 8000f);
                scrollVy = -velocity.getYVelocity();
                scrollVx = -velocity.getXVelocity();
            }
            if (Math.abs(scrollVy) < 1f && Math.abs(scrollVx) < 1f && wasDragging) {
                long dt = ev.getEventTime() - touchDownTime;
                if (dt > 0 && dt < 500) {
                    scrollVy = (touchDownY - ev.getY()) * 1000f / dt;
                    scrollVx = (touchDownX - ev.getX()) * 1000f / dt;
                }
            }
            releaseVelocity();
            if (wasDragging && action == android.view.MotionEvent.ACTION_UP) {
                float min = android.view.ViewConfiguration.get(this)
                        .getScaledMinimumFlingVelocity();
                int vx = wrap ? 0 : Math.round(scrollVx);
                int vy = Math.round(scrollVy);
                if (Math.abs(vy) > min || Math.abs(vx) > min) {
                    int rangeY = editorScrollRange();
                    int rangeX = wrap ? 0 : editorScrollRangeX();
                    if (rangeY > 0 || rangeX > 0) {
                        flingScroller.fling(editor.getScrollX(), editor.getScrollY(),
                                vx, vy, 0, rangeX, 0, rangeY);
                        editor.postOnAnimation(flingStep);
                    }
                }
            } else if (!longPressFired && action == android.view.MotionEvent.ACTION_UP) {
                editor.requestFocus();
                int off = offsetAt(ev.getX(), ev.getY());
                editor.setSelection(off);
                if (!locked) {
                    showKeyboard();
                }
            }
            v.post(this::updateCursorLine);
            return true;
        }
        return true;
    }

    private void cancelLongPress() {
        if (ui != null) {
            ui.removeCallbacks(longPressAction);
        }
    }

    /** Picks the word under the finger when the press was held still. */
    private final Runnable longPressAction = () -> {
        if (scrollDragging || longPressFired) {
            return;
        }
        longPressFired = true;
        int off = offsetAt(touchDownX, touchDownY);
        CharSequence text = editor.getText();
        int start = off;
        int end = off;
        while (start > 0 && isWordChar(text.charAt(start - 1))) {
            start--;
        }
        while (end < text.length() && isWordChar(text.charAt(end))) {
            end++;
        }
        editor.setSelection(end > start ? start : off, end > start ? end : off);
    };

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Character offset under a point given in editor view coordinates. */
    private int offsetAt(float x, float y) {
        android.text.Layout layout = editor.getLayout();
        if (layout == null) {
            return 0;
        }
        int lx = (int) x - editor.getTotalPaddingLeft() + editor.getScrollX();
        int ly = (int) y - editor.getTotalPaddingTop() + editor.getScrollY();
        int line = layout.getLineForVertical(
                Math.max(0, Math.min(ly, layout.getHeight())));
        int off = layout.getOffsetForHorizontal(line, Math.max(0, lx));
        return Math.max(0, Math.min(off, editor.length()));
    }

    private void showKeyboard() {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }
    private void releaseVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }
    private final Runnable flingStep = new Runnable() {
        @Override
        public void run() {
            if (flingScroller == null || !flingScroller.computeScrollOffset()) {
                return;
            }
            editor.scrollTo(flingScroller.getCurrX(), flingScroller.getCurrY());
            editor.postOnAnimation(this);
        }
    };

    /** How far the editor can scroll horizontally when wrap is off. */
    private int editorScrollRangeX() {
        android.text.Layout layout = editor.getLayout();
        if (layout == null) {
            return 0;
        }
        float maxW = 0f;
        int lines = layout.getLineCount();
        for (int i = 0; i < lines; i++) {
            float lw = layout.getLineWidth(i);
            if (lw > maxW) {
                maxW = lw;
            }
        }
        int viewport = editor.getWidth() - editor.getTotalPaddingLeft()
                - editor.getTotalPaddingRight();
        return Math.max(0, (int) Math.ceil(maxW) - viewport);
    }

    /** How far the editor can scroll vertically. */
    private int editorScrollRange() {
        android.text.Layout layout = editor.getLayout();
        if (layout == null) {
            return 0;
        }
        int viewport = editor.getHeight() - editor.getTotalPaddingTop()
                - editor.getTotalPaddingBottom();
        return Math.max(0, layout.getHeight() - viewport);
    }

    /** Recomputes the logical line boundaries after the text changed. */
    private void rebuildLineStarts() {
        CharSequence text = editor.getText();
        int n = text.length();
        int count = 1;
        for (int i = 0; i < n; i++) {
            if (text.charAt(i) == '\n') {
                count++;
            }
        }
        int[] starts = new int[count];
        int at = 1;
        for (int i = 0; i < n; i++) {
            if (text.charAt(i) == '\n') {
                starts[at++] = i + 1;
            }
        }
        lineStarts = starts;
    }

    /** One-based logical line containing the offset. */
    private int logicalLineOf(int offset) {
        int lo = 0;
        int hi = lineStarts.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (lineStarts[mid] <= offset) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo + 1;
    }

    private void updateCursorLine() {
        android.text.Layout layout = editor.getLayout();
        if (layout == null) {
            status.setText(baseStatus);
            return;
        }
        int offset = Math.max(0, Math.min(editor.getSelectionStart(), editor.length()));
        int line = logicalLineOf(offset);
        int col = offset - lineStarts[line - 1] + 1;
        String suffix = getString(R.string.editor_cursor_pos, line, col);
        String text = baseStatus.isEmpty() ? suffix : baseStatus + "  ·  " + suffix;
        status.setText(text + (dirty ? "  •" : ""));
        gutter.setLineCount(Math.max(1, layout.getLineCount()));
    }

    /** Colours the buffer a moment after typing stops. */
    private void scheduleHighlight() {
        if (ui == null || pendingHighlight != null) {
            return;
        }
        pendingHighlight = () -> {
            pendingHighlight = null;
            if (!com.zfile.app.media.Highlighter.supported(
                    path == null ? "" : new File(path).getName())) {
                return;
            }
            android.text.Editable body = editor.getText();
            boolean dark = (getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            com.zfile.app.media.Highlighter.apply(body,
                    path == null ? "" : new File(path).getName(), dark);
            gutter.setLineCount(Math.max(1, editor.getLineCount()));
        };
        ui.postDelayed(pendingHighlight, HIGHLIGHT_DELAY);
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
        baseStatus = getString(R.string.editor_status, size, String.valueOf(lines))
                + (locked ? "  ·  " + getString(R.string.editor_readonly) : "")
                + (privileged && !locked ? "  ·  " + getString(R.string.editor_editable) : "");
        updateCursorLine();
    }

    private void confirmExit() {
        if (!dirty) {
            finish();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.editor_unsaved)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.editor_save_exit, (d, w) -> saveAndFinish())
                .setPositiveButton(R.string.editor_discard, (d, w) -> finish())
                .show();
    }

    @Override
    protected void onDestroy() {
        if (ui != null) {
            if (pendingHighlight != null) {
                ui.removeCallbacks(pendingHighlight);
                pendingHighlight = null;
            }
            ui.removeCallbacks(longPressAction);
        }
        if (editor != null) {
            editor.removeCallbacks(flingStep);
        }
        if (flingScroller != null) {
            flingScroller.abortAnimation();
        }
        releaseVelocity();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (findBar != null && findBar.getVisibility() == View.VISIBLE) {
            toggleFindBar();
            return;
        }
        confirmExit();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
