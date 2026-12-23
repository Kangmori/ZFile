package com.zfile.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.Nullable;

/**
 * A narrow left gutter that prints the line numbers of the text view it sits next to.
 *
 * <p>It reads the editor's {@link android.text.Layout} so wrapped lines still get exactly one
 * number, and follows the scroll offset so the numbering never drifts.
 */
public class LineGutter extends View {

    private EditText editor;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint current = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float lineHeight = 0;
    private int digits = 2;
    /** Logical line number for every visual (possibly wrapped) row. */
    private int[] logical;
    private android.text.Layout mappedLayout;
    private int mappedLength = -1;

    public LineGutter(Context context) {
        this(context, null);
    }

    public LineGutter(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        paint.setTextSize(11 * d);
        paint.setColor(0xFF808080);
        current.setTextSize(11 * d);
        current.setColor(0xFF64B5F6);
        setPadding((int) (d * 4), 0, (int) (d * 6), 0);
    }

    public void attach(EditText editor) {
        this.editor = editor;
        invalidate();
    }

    public void invalidateMapping() {
        mappedLength = -1;
    }

    public void setLineCount(int lines) {
        int d = String.valueOf(Math.max(1, lines)).length();
        if (d != digits) {
            digits = d;
            requestLayout();
        }
        invalidate();
    }

    /** Maps every visual row to the logical line it belongs to; rebuilt only when needed. */
    private void ensureMapping(android.text.Layout layout) {
        CharSequence text = editor.getText();
        if (logical != null && mappedLayout == layout && mappedLength == text.length()
                && logical.length == layout.getLineCount()) {
            return;
        }
        int rows = layout.getLineCount();
        int[] out = new int[rows];
        int newlines = 0;
        int scanned = 0;
        for (int i = 0; i < rows; i++) {
            int start = layout.getLineStart(i);
            for (; scanned < start; scanned++) {
                if (text.charAt(scanned) == '\n') {
                    newlines++;
                }
            }
            out[i] = newlines + 1;
        }
        logical = out;
        mappedLayout = layout;
        mappedLength = text.length();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float w = paint.measureText("0".repeat(Math.max(1, digits))) + getPaddingLeft()
                + getPaddingRight();
        setMeasuredDimension((int) Math.ceil(w), MeasureSpec.getSize(heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (editor == null || editor.getLayout() == null) {
            return;
        }
        android.text.Layout layout = editor.getLayout();
        if (lineHeight <= 0) {
            lineHeight = editor.getLineHeight();
        }
        int scrollY = editor.getScrollY();
        int top = editor.getTotalPaddingTop();
        int first = layout.getLineForVertical(Math.max(0, scrollY));
        int last = layout.getLineForVertical(
                Math.min(layout.getHeight(), scrollY + getHeight()));
        int selEnd = Math.max(0, Math.min(editor.getSelectionEnd(), editor.length()));
        int cursorLine = layout.getLineForOffset(selEnd);
        ensureMapping(layout);
        for (int line = first; line <= last; line++) {
            // wrapped rows repeat their logical line: print the number only on the first row
            if (logical != null && line > 0 && line < logical.length
                    && logical[line] == logical[line - 1]) {
                continue;
            }
            int baseline = top + layout.getLineBaseline(line) - scrollY;
            if (baseline < 0 || baseline > getHeight()) {
                continue;
            }
            int shown = logical != null && line < logical.length ? logical[line] : line + 1;
            String label = String.valueOf(shown);
            float x = getWidth() - getPaddingRight() - paint.measureText(label);
            canvas.drawText(label, x, baseline, line == cursorLine ? current : paint);
        }
    }
}
