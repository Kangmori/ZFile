package com.zfile.app.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Pull-down header for the browser.
 *
 * <p>Dragging down at the top and letting go refreshes the current folder. Dragging down
 * and keeping the finger on the screen for longer escalates to an index refresh, which
 * takes half a minute — that is why it needs a deliberate, held gesture rather than a
 * normal pull.
 */
public class PullRefreshLayout extends FrameLayout {

    public interface Listener {
        /** Pulled past the threshold and released. */
        void onRefresh();

        /** Pulled past the threshold and held long enough. */
        void onHoldRefresh();
    }

    private static final long HOLD_HINT_MS = 900;
    private static final long HOLD_FIRE_MS = 1900;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int threshold;
    private final int touchSlop;

    private RecyclerView list;
    private TextView hint;
    private Listener listener;

    private boolean enabled = true;

    /** Pull-to-refresh can be switched off in settings. */
    public void setPullEnabled(boolean on) {
        enabled = on;
    }

    private float downY;
    private boolean pulling;
    private boolean fired;
    private long pullStart;

    public PullRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public PullRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        threshold = (int) (getResources().getDisplayMetrics().density * 72);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c instanceof RecyclerView) {
                list = (RecyclerView) c;
            } else if (c instanceof TextView) {
                hint = (TextView) c;
            }
        }
        if (hint != null) {
            hint.setAlpha(0f);
        }
    }

    private boolean canScrollUp() {
        return list != null && list.canScrollVertically(-1);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!enabled) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = ev.getY();
                pulling = false;
                fired = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!canScrollUp() && ev.getY() - downY > threshold) {
                    pulling = true;
                    pullStart = System.currentTimeMillis();
                    scheduleHoldHint();
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                downY = 0;
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                float dy = ev.getY() - downY;
                showHint(dy);
                if (!fired && System.currentTimeMillis() - pullStart >= HOLD_FIRE_MS) {
                    fired = true;
                    setText(com.zfile.app.R.string.pull_holding);
                    handler.removeCallbacks(holdHint);
                    if (listener != null) {
                        listener.onHoldRefresh();
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(holdHint);
                boolean held = fired;
                float dy = ev.getY() - downY;
                pulling = false;
                downY = 0;
                hideHint();
                if (!held && dy > threshold && ev.getActionMasked() == MotionEvent.ACTION_UP
                        && listener != null) {
                    listener.onRefresh();
                }
                return true;
            }
            default:
                return true;
        }
    }

    private final Runnable holdHint = () -> {
        if (pulling && !fired) {
            setText(com.zfile.app.R.string.pull_hold);
        }
    };

    private void scheduleHoldHint() {
        handler.removeCallbacks(holdHint);
        handler.postDelayed(holdHint, HOLD_HINT_MS);
    }

    private void showHint(float dy) {
        if (hint == null) {
            return;
        }
        float f = Math.min(1f, Math.max(0f, dy / threshold));
        hint.setAlpha(f);
        hint.setTranslationY((1f - f) * -hint.getHeight() * 0.6f);
        if (!fired) {
            setText(dy > threshold ? com.zfile.app.R.string.pull_release
                    : com.zfile.app.R.string.pull_pull);
        }
    }

    private void hideHint() {
        if (hint == null) {
            return;
        }
        hint.animate().alpha(0f).setDuration(120).start();
        hint.setTranslationY(0f);
    }

    private void setText(int res) {
        if (hint != null && hint.getTag() != Integer.valueOf(res)) {
            hint.setTag(res);
            hint.setText(res);
        }
    }
}
