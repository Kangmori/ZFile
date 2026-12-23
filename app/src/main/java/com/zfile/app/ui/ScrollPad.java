package com.zfile.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.Nullable;

/**
 * A wide, draggable scrollbar for the text editor.
 *
 * <p>The stock scrollbar is only a couple of pixels wide and cannot be grabbed, which makes
 * travelling through a long document painful. This view sits in its own column at the right
 * edge: it draws a thumb sized to the visible fraction and maps a vertical drag straight to
 * the editor's scroll offset.
 */
public class ScrollPad extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    private EditText editor;
    private float thumbTop;
    private float thumbHeight;
    private float grabOffset;
    private boolean dragging;
    private final float inset;

    public ScrollPad(Context context) {
        this(context, null);
    }

    public ScrollPad(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        inset = d * 3;
        int primary = com.google.android.material.color.MaterialColors.getColor(
                context, com.google.android.material.R.attr.colorPrimary, 0xFF33B5A5);
        track.setColor((primary & 0x00FFFFFF) | 0x22000000);
        thumb.setColor((primary & 0x00FFFFFF) | 0x88000000);
        setClickable(true);
    }

    /** Binds to the editor and hides its own thin scrollbar so only one is visible. */
    public void attach(EditText target) {
        editor = target;
        if (editor != null) {
            editor.setVerticalScrollBarEnabled(false);
        }
    }

    /** How far the editor can scroll vertically. */
    private int scrollRange() {
        if (editor == null) {
            return 0;
        }
        android.text.Layout layout = editor.getLayout();
        if (layout == null) {
            return 0;
        }
        int viewport = editor.getHeight() - editor.getTotalPaddingTop()
                - editor.getTotalPaddingBottom();
        return Math.max(0, layout.getHeight() - viewport);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int range = scrollRange();
        if (range <= 0) {
            return;
        }
        float h = getHeight();
        float w = getWidth();
        android.text.Layout layout = editor.getLayout();
        int viewport = editor.getHeight() - editor.getTotalPaddingTop()
                - editor.getTotalPaddingBottom();
        float visible = Math.min(1f, viewport / (float) Math.max(1, layout.getHeight()));
        float d = getResources().getDisplayMetrics().density;

        canvas.drawRoundRect(inset, 0, w - inset, h, w / 2f, w / 2f, track);

        thumbHeight = Math.max(d * 28, h * visible);
        float travel = Math.max(1f, h - thumbHeight);
        thumbTop = travel * (editor.getScrollY() / (float) range);
        box.set(inset, thumbTop, w - inset, thumbTop + thumbHeight);
        canvas.drawRoundRect(box, w / 2f, w / 2f, thumb);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int range = scrollRange();
        if (range <= 0) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float y = ev.getY();
                if (y >= thumbTop && y <= thumbTop + thumbHeight) {
                    grabOffset = y - thumbTop;
                } else {
                    // tapping the track centres the thumb on the finger
                    grabOffset = thumbHeight / 2f;
                    dragTo(y - grabOffset);
                }
                dragging = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    dragTo(ev.getY() - grabOffset);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void dragTo(float top) {
        float travel = getHeight() - thumbHeight;
        if (travel <= 0) {
            return;
        }
        float fraction = Math.max(0f, Math.min(1f, top / travel));
        int range = scrollRange();
        editor.scrollTo(editor.getScrollX(), Math.round(range * fraction));
        invalidate();
    }
}
