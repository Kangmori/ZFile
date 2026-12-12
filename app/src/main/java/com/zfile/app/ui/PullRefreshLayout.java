package com.zfile.app.ui;

import android.content.Context;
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
 * <p>Two stops, decided purely by how far the finger travels: a normal pull (past
 * {@code refreshAt}) refreshes the folder on release, and a much longer pull (past
 * {@code indexAt}) refreshes the index instead. Sliding back up moves the hint back
 * down the ladder, so the gesture is reversible until the finger lifts.
 */
public class PullRefreshLayout extends FrameLayout {

    public interface Listener {
        /** Pulled past the refresh stop and released. */
        void onRefresh();

        /** Pulled past the index stop and released. */
        void onHoldRefresh();
    }

    private final int refreshAt;
    private final int indexAt;

    private RecyclerView list;
    private TextView hint;
    private Listener listener;

    private boolean enabled = true;
    private float downY;

    public PullRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public PullRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float d = getResources().getDisplayMetrics().density;
        refreshAt = (int) (d * 72);
        indexAt = (int) (d * 140);
    }

    /** Pull-to-refresh can be switched off in settings. */
    public void setPullEnabled(boolean on) {
        enabled = on;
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
                showHint(ev.getY() - downY);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float dy = ev.getY() - downY;
                downY = 0;
                hideHint();
                if (ev.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
                    if (dy >= indexAt) {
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

    /** The hint follows the distance travelled; sliding back up steps it back down. */
    private void showHint(float dy) {
        if (hint == null) {
            return;
        }
        hint.setAlpha(Math.max(0.25f, Math.min(1f, dy / refreshAt)));
        if (dy >= indexAt) {
            setText(com.zfile.app.R.string.pull_hold);
        } else if (dy >= refreshAt) {
            setText(com.zfile.app.R.string.pull_release);
        } else {
            setText(com.zfile.app.R.string.pull_pull);
        }
    }

    private void hideHint() {
        if (hint == null) {
            return;
        }
        hint.animate().alpha(0f).setDuration(120).start();
    }

    private void setText(int res) {
        if (hint.getTag() == null || (int) hint.getTag() != res) {
            hint.setTag(res);
            hint.setText(res);
        }
    }
}
