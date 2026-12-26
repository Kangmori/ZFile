package com.zfile.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.format.Formatter;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.zfile.app.media.Thumbs;
import com.zfile.app.ui.UiStyle;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class FileAdapter extends RecyclerView.Adapter<FileAdapter.VH> {

    private static final int TYPE_LIST = 0;
    private static final int TYPE_GRID = 1;

    public interface Listener {
        void onClick(FileItem item);

        void onLongClick(FileItem item);

        /** Tap on the leading icon: toggle selection without opening. */
        void onIconClick(FileItem item);

        /** Long press on the leading icon: enter multi-select straight away. */
        default void onIconLongClick(FileItem item) {
            onIconClick(item);
        }
    }

    private final List<FileItem> items = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final Listener listener;
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

    private int viewMode = 0;
    private boolean homeMode;
    private Set<String> clipPaths = Collections.emptySet();
    private boolean clipCut;
    private float fontScale = 1f;
    private int itemSize = 1;
    /** Text to emphasise inside row names, used by search results. */
    private String highlight;
    private final Map<String, Integer> counts = new HashMap<>();

    public FileAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    @Override
    public long getItemId(int position) {
        long h = items.get(position).path.hashCode();
        return h * 31L + (items.get(position).dir ? 1 : 0);
    }

    public void setHomeMode(boolean home) {
        if (this.homeMode != home) {
            this.homeMode = home;
            notifyDataSetChanged();
        }
    }

    /** Emphasises these characters inside every row name; null clears it. */
    public void setHighlight(String text) {
        highlight = text == null || text.isEmpty() ? null : text;
        notifyDataSetChanged();
    }

    /** 0 = compact, 1 = normal, 2 = tall. */
    public void setItemSize(int size) {
        if (itemSize != size) {
            itemSize = size;
            notifyDataSetChanged();
        }
    }

    /** 0 = small, 1 = normal, 2 = large. */
    public void setFontScale(int scale) {
        float next = scale <= 0 ? 0.88f : (scale >= 2 ? 1.15f : 1f);
        if (fontScale != next) {
            fontScale = next;
            notifyDataSetChanged();
        }
    }

    /** Rows that sit in the clipboard are dimmed while the clipboard is in cut mode. */
    public void setClip(Collection<String> paths, boolean cut) {
        Set<String> next = paths == null || paths.isEmpty()
                ? Collections.emptySet()
                : new HashSet<>(paths);
        if (clipCut == cut && clipPaths.equals(next)) {
            return;
        }
        clipPaths = next;
        clipCut = cut;
        notifyDataSetChanged();
    }

    public void setViewMode(int mode) {
        if (this.viewMode != mode) {
            this.viewMode = mode;
            notifyDataSetChanged();
        }
    }

    /** 0 = detailed list, 1 = compact list, 2 = grid. */
    public int viewMode() {
        return viewMode;
    }

    public boolean isGrid() {
        return viewMode == 2;
    }

    public List<FileItem> allItems() {
        return Collections.unmodifiableList(items);
    }

    public void submit(List<FileItem> list) {
        final List<FileItem> old = new ArrayList<>(items);
        final List<FileItem> next = new ArrayList<>(list);
        final Set<String> prevSel = new HashSet<>(selected);
        selected.clear();
        items.clear();
        items.addAll(next);
        if (old.size() + next.size() < 400) {
            notifyDataSetChanged();
            return;
        }
        DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return old.size();
            }

            @Override
            public int getNewListSize() {
                return next.size();
            }

            @Override
            public boolean areItemsTheSame(int o, int n) {
                return old.get(o).path.equals(next.get(n).path);
            }

            @Override
            public boolean areContentsTheSame(int o, int n) {
                FileItem a = old.get(o);
                if (prevSel.contains(a.path)) {
                    return false;
                }
                FileItem b = next.get(n);
                return a.size == b.size && a.modified == b.modified && a.dir == b.dir
                        && a.name.equals(b.name) && a.iconRes == b.iconRes;
            }
        }, false).dispatchUpdatesTo(this);
    }

    public void clearCounts() {
        counts.clear();
    }

    public void setCount(String path, int count) {
        if (counts.size() > 1000) {
            counts.clear();
        }
        Integer old = counts.put(path, count);
        if (old == null || old != count) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).path.equals(path)) {
                    notifyItemChanged(i);
                    break;
                }
            }
        }
    }

    public void append(List<FileItem> more) {
        if (more.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(more);
        notifyItemRangeInserted(start, more.size());
    }

    public List<FileItem> items() {
        return items;
    }

    public Set<String> selection() {
        return selected;
    }

    public boolean hasSelection() {
        return !selected.isEmpty();
    }

    public void toggle(String path) {
        if (!selected.remove(path)) {
            selected.add(path);
        }
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).path.equals(path)) {
                notifyItemChanged(i);
                return;
            }
        }
        notifyDataSetChanged();
    }

    public void clearSelection() {
        selected.clear();
        notifyDataSetChanged();
    }

    public void selectAll() {
        for (FileItem i : items) {
            selected.add(i.path);
        }
        notifyDataSetChanged();
    }

    public void invertSelection() {
        Set<String> next = new HashSet<>();
        for (FileItem i : items) {
            if (!selected.contains(i.path)) {
                next.add(i.path);
            }
        }
        selected.clear();
        selected.addAll(next);
        notifyDataSetChanged();
    }

    public List<FileItem> selectedItems() {
        List<FileItem> out = new ArrayList<>();
        for (FileItem i : items) {
            if (selected.contains(i.path)) {
                out.add(i);
            }
        }
        return out;
    }

    @Override
    public int getItemViewType(int position) {
        return viewMode == 2 ? TYPE_GRID : TYPE_LIST;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == TYPE_GRID ? R.layout.item_grid : R.layout.item_file;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Context ctx = h.itemView.getContext();
        boolean dark = UiStyle.isDark(ctx);
        FileItem item = items.get(position);
        applyHighlight(h, item.name, ctx);
        h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                (viewMode == 2 ? 12.5f : 15f) * fontScale);
        h.itemView.setTag(R.id.tag_path, item.path);

        // Reset icon & chip containers cleanly for recycled views
        h.icon.setImageDrawable(null);
        h.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        h.icon.setBackground(null);
        h.icon.setPadding(0, 0, 0, 0);
        h.icon.setClipToOutline(false);
        h.iconBox.setBackground(null);

        boolean thumbs = Prefs.getBool(Prefs.KEY_THUMBS, true);
        boolean chipOn = Prefs.getBool(Prefs.KEY_SHOW_CHIP, true);

        if (item.iconRes != 0) {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            int pad = UiStyle.dp(ctx, viewMode == 2 ? 13 : 10);
            h.icon.setPadding(pad, pad, pad, pad);
            h.icon.setBackground(UiStyle.roundRect(
                    UiStyle.secondaryContainer(ctx), UiStyle.dp(ctx, viewMode == 2 ? 18 : 14)));
            h.icon.setImageResource(item.iconRes);
        } else if (item.dir) {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            int pad = UiStyle.dp(ctx, viewMode == 2 ? 11 : 9);
            h.icon.setPadding(pad, pad, pad, pad);
            h.icon.setBackground(UiStyle.roundRect(
                    UiStyle.primaryContainer(ctx), UiStyle.dp(ctx, viewMode == 2 ? 16 : 14)));
            h.icon.setImageResource(folderIconRes());
        } else if (thumbs && Thumbs.supported(item.name)) {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            Bitmap cached = Thumbs.cached(item.path);
            if (cached != null) {
                showThumb(h, cached);
            } else {
                int pad = UiStyle.dp(ctx, 10);
                h.icon.setPadding(pad, pad, pad, pad);
                h.icon.setBackground(UiStyle.roundRect(
                        UiStyle.surfaceContainerHigh(ctx), UiStyle.dp(ctx, 12)));
                h.icon.setImageResource(R.drawable.ic_file);
                final int px = UiStyle.dp(ctx, viewMode == 2 ? 56 : 44);
                Thumbs.request(item.path, px, (path, bmp) -> {
                    Object tag = h.itemView.getTag(R.id.tag_path);
                    if (bmp != null && path.equals(tag)) {
                        showThumb(h, bmp);
                    }
                });
            }
        } else if (chipOn) {
            h.icon.setVisibility(View.GONE);
            h.chip.setVisibility(View.VISIBLE);
            String ext = extensionOf(item.name);
            int[] pair = UiStyle.tonalBadgeColors(ext, dark);
            h.chip.setText(ext);
            h.chip.setTextColor(pair[1]);
            h.chip.setBackground(UiStyle.roundRect(
                    pair[0], UiStyle.dp(ctx, viewMode == 2 ? 16 : 14)));
        } else {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            int pad = UiStyle.dp(ctx, 10);
            h.icon.setPadding(pad, pad, pad, pad);
            h.icon.setBackground(UiStyle.roundRect(
                    UiStyle.surfaceContainerHigh(ctx), UiStyle.dp(ctx, 14)));
            h.icon.setImageResource(R.drawable.ic_file);
        }

        boolean showCount = Prefs.getBool(Prefs.KEY_SHOW_COUNT, true);
        boolean showDate = Prefs.getBool(Prefs.KEY_SHOW_DATE, true);
        boolean showSize = Prefs.getBool(Prefs.KEY_SHOW_SIZE, true);

        if (homeMode && item.iconRes != 0) {
            h.detail.setVisibility(View.GONE);
        } else if (viewMode == 2) {
            String d = item.dir ? (showCount ? dirDetail(h, item) : "")
                    : (showSize ? Formatter.formatShortFileSize(ctx, item.size) : "");
            h.detail.setText(d);
            h.detail.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
        } else if (viewMode == 1) {
            String d = item.dir ? (showCount ? dirDetail(h, item) : "")
                    : (showSize ? Formatter.formatShortFileSize(ctx, item.size) : "");
            h.detail.setText(d);
            h.detail.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
            int p = UiStyle.dp(ctx, 5);
            h.itemView.setPadding(UiStyle.dp(ctx, 12), p, UiStyle.dp(ctx, 14), p);
        } else {
            StringBuilder sb = new StringBuilder();
            if (item.dir) {
                if (showCount) {
                    sb.append(dirDetail(h, item));
                }
            } else if (showSize) {
                sb.append(Formatter.formatShortFileSize(ctx, item.size));
            }
            if (showDate) {
                if (sb.length() > 0) {
                    sb.append("  ·  ");
                }
                sb.append(dateFormat.format(new Date(item.modified)));
            }
            h.detail.setText(sb.toString());
            h.detail.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
            int pv = UiStyle.dp(ctx, 9);
            h.itemView.setPadding(UiStyle.dp(ctx, 12), pv, UiStyle.dp(ctx, 14), pv);
        }

        h.itemView.setAlpha(clipCut && clipPaths.contains(item.path) ? 0.42f : 1f);
        if (viewMode == 2) {
            h.itemView.setMinimumHeight(UiStyle.dp(ctx, homeMode ? 112 : 124));
        } else {
            h.itemView.setMinimumHeight(UiStyle.dp(ctx,
                    itemSize == 0 ? 44 : (itemSize == 2 ? 72 : 58)));
        }

        boolean sel = selected.contains(item.path);
        if (viewMode == 2) {
            int fill = sel ? UiStyle.secondaryContainer(ctx)
                    : (homeMode ? UiStyle.surfaceContainerLow(ctx)
                    : UiStyle.surfaceContainerLow(ctx));
            h.itemView.setBackground(UiStyle.ripple(ctx, fill, homeMode ? 22 : 18));
        } else {
            int fill = sel ? UiStyle.secondaryContainer(ctx) : Color.TRANSPARENT;
            h.itemView.setBackground(UiStyle.ripple(ctx, fill, 16));
        }

        h.itemView.setOnClickListener(v -> listener.onClick(item));
        h.iconBox.setOnClickListener(v -> {
            if (viewMode == 2) {
                listener.onClick(item);
            } else {
                listener.onIconClick(item);
            }
        });
        h.itemView.setOnLongClickListener(v -> {
            listener.onLongClick(item);
            return true;
        });
        h.iconBox.setOnLongClickListener(v -> {
            listener.onIconLongClick(item);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private String dirDetail(VH h, FileItem item) {
        Integer n = counts.get(item.path);
        if (n == null) {
            return "";
        }
        return n == 0
                ? h.itemView.getContext().getString(R.string.folder_empty)
                : h.itemView.getContext().getString(R.string.items_count, n);
    }

    private void showThumb(VH h, Bitmap bmp) {
        h.icon.setPadding(0, 0, 0, 0);
        h.icon.setBackground(null);
        h.icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.icon.setImageBitmap(bmp);
        UiStyle.clipRounded(h.icon, viewMode == 2 ? 14 : 12);
        h.icon.setVisibility(View.VISIBLE);
        h.chip.setVisibility(View.GONE);
    }

    private void applyHighlight(VH h, String body, Context ctx) {
        if (highlight == null || body == null || body.isEmpty()) {
            h.name.setText(body);
            return;
        }
        String needle = highlight.toLowerCase(Locale.ROOT);
        String lower = body.toLowerCase(Locale.ROOT);
        int at = lower.indexOf(needle);
        if (at < 0) {
            h.name.setText(body);
            return;
        }
        int bg = (UiStyle.primary(ctx) & 0x00FFFFFF) | 0x44000000;
        SpannableString span = new SpannableString(body);
        while (at >= 0) {
            span.setSpan(new BackgroundColorSpan(bg), at,
                    at + needle.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new StyleSpan(Typeface.BOLD), at,
                    at + needle.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            at = lower.indexOf(needle, at + needle.length());
        }
        h.name.setText(span);
    }

    private static int folderIconRes() {
        switch (Prefs.getInt(Prefs.KEY_FOLDER_STYLE, 0)) {
            case 1:
                return R.drawable.ic_folder_outline;
            case 2:
                return R.drawable.ic_folder_duotone;
            default:
                return R.drawable.ic_folder;
        }
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "•";
        }
        String ext = name.substring(dot + 1).toUpperCase(Locale.ROOT);
        return ext.length() > 4 ? ext.substring(0, 4) : ext;
    }

    public static int colorForExt(String ext) {
        return UiStyle.tonalBadgeColors(ext, true)[0];
    }

    static final class VH extends RecyclerView.ViewHolder {
        final View iconBox;
        final ImageView icon;
        final TextView chip;
        final TextView name;
        final TextView detail;

        VH(View v) {
            super(v);
            iconBox = v.findViewById(R.id.iconBox);
            icon = v.findViewById(R.id.icon);
            chip = v.findViewById(R.id.chip);
            name = v.findViewById(R.id.name);
            detail = v.findViewById(R.id.detail);
        }
    }
}
