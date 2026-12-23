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
 * Pull-down header with two stops.
 *
 * <p>Past {@code refreshAt} the hint says "release to refresh". Pull further, past
 * {@code holdAt}, it says "keep holding" and a three-second countdown starts; when that
 * expires the stop becomes "release to refresh the index". Sliding back up steps the whole
 * thing down again, so nothing is committed until the finger lifts.
 */
public class PullRefreshLayout extends FrameLayout {

    public interface Listener {
        void onRefresh();

        void onHoldRefresh();
    }

    private static final long HOLD_MS = 3000L;

    private final int refreshAt;
    private final int holdAt;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private RecyclerView list;
    private TextView hint;
    private Listener listener;

    private boolean enabled = true;
    private boolean indexHoldEnabled = true;
    private float downY;
    private long holdStart;
    private boolean holding;
    private boolean armedForIndex;

    public PullRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public PullRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        refreshAt = (int) (d * 72);
        holdAt = (int) (d * 230);
    }

    public void setPullEnabled(boolean on) {
        enabled = on;
    }

    public void setIndexHoldEnabled(boolean on) {
        indexHoldEnabled = on;
        if (!on) {
            holding = false;
            armedForIndex = false;
            handler.removeCallbacks(tick);
        }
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
                break;
            case MotionEvent.ACTION_MOVE:
                if (!canScrollUp()
                        && ev.getY() - downY > ViewConfiguration.get(getContext())
                        .getScaledTouchSlop()) {
                    return true;
                }
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                update(ev.getY() - downY);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean index = armedForIndex;
                float dy = ev.getY() - downY;
                reset();
                if (ev.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
                    if (index) {
                        listener.onHoldRefresh();
                    } else if (dy >= refreshAt) {
                        listener.onRefresh();
                    }
                }
                return true;
            }
            default:
                return true;
        }
    }

    /** Decides which stop the gesture is currently sitting on. */
    private void update(float dy) {
        if (hint == null) {
            return;
        }
        hint.setAlpha(Math.max(0.25f, Math.min(1f, dy / refreshAt)));

        if (!indexHoldEnabled || dy < holdAt) {
            // stepped back above the hold zone (or index hold disabled): drop the countdown
            holding = false;
            armedForIndex = false;
            handler.removeCallbacks(tick);
            setText(dy >= refreshAt
                    ? com.zfile.app.R.string.pull_release
                    : com.zfile.app.R.string.pull_pull, null);
            return;
        }

        if (!holding) {
            holding = true;
            holdStart = System.currentTimeMillis();
            handler.removeCallbacks(tick);
            handler.post(tick);
        }
        if (armedForIndex) {
            setText(com.zfile.app.R.string.pull_index_ready, null);
        } else {
            long left = Math.max(0, HOLD_MS - (System.currentTimeMillis() - holdStart));
            setText(com.zfile.app.R.string.pull_hold_progress,
                    String.valueOf((left + 999) / 1000));
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!holding) {
                return;
            }
            long elapsed = System.currentTimeMillis() - holdStart;
            if (elapsed >= HOLD_MS) {
                armedForIndex = true;
                if (hint != null) {
                    setText(com.zfile.app.R.string.pull_index_ready, null);
                }
                return;
            }
            if (hint != null) {
                long left = Math.max(0, HOLD_MS - elapsed);
                setText(com.zfile.app.R.string.pull_hold_progress,
                        String.valueOf((left + 999) / 1000));
            }
            handler.postDelayed(this, 200);
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        reset();
        super.onDetachedFromWindow();
    }

    private void reset() {
        holding = false;
        armedForIndex = false;
        handler.removeCallbacks(tick);
        downY = 0;
        if (hint != null) {
            hint.animate().alpha(0f).setDuration(120).start();
        }
    }

    private void setText(int res, String arg) {
        String text = arg == null ? getContext().getString(res)
                : getContext().getString(res, arg);
        if (!text.contentEquals(hint.getText())) {
            hint.setText(text);
        }
    }
}
