package com.zfile.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.zfile.app.media.Thumbs;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
    private java.util.Set<String> clipPaths = java.util.Collections.emptySet();
    private boolean clipCut;
    private float fontScale = 1f;
    private int itemSize = 1;
    /** Text to emphasise inside row names, used by search results. */
    private String highlight;
    private final java.util.Map<String, Integer> counts = new java.util.HashMap<>();

    public FileAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);          // rows keep their identity while scrolling
    }

    @Override
    public long getItemId(int position) {
        long h = items.get(position).path.hashCode();
        return h * 31L + (items.get(position).dir ? 1 : 0);
    }

    /** Emphasises these characters inside every row name; null clears it. */
    public void setHighlight(String text) {
        highlight = text == null || text.isEmpty() ? null : text;
        notifyDataSetChanged();
    }

    /** 0 = compact, 1 = normal, 2 = tall. */
    public void setItemSize(int size) {
        itemSize = size;
        notifyDataSetChanged();
    }

    /** 0 = small, 1 = normal, 2 = large. */
    public void setFontScale(int scale) {
        fontScale = scale <= 0 ? 0.88f : (scale >= 2 ? 1.15f : 1f);
        notifyDataSetChanged();
    }

    /** Rows that sit in the clipboard are dimmed while the clipboard is in cut mode. */
    public void setClip(java.util.Collection<String> paths, boolean cut) {
        clipPaths = paths == null || paths.isEmpty()
                ? java.util.Collections.<String>emptySet()
                : new java.util.HashSet<>(paths);
        clipCut = cut;
        notifyDataSetChanged();         // the dim applies per row, cheap enough here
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

    /** Read-only view of the rows, used for reveal and selection lookups. */
    public List<FileItem> allItems() {
        return java.util.Collections.unmodifiableList(items);
    }

    /**
     * Replaces the rows. Large folders get a real diff so only the rows that actually
     * changed are rebound; small ones take the cheap path.
     */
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
        androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback() {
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

    /** Clears cached folder child counts. */
    public void clearCounts() {
        counts.clear();
    }

    /** Number of children of a directory, once known. */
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

    /** Append incrementally found results without clearing the selection. */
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
        FileItem item = items.get(position);
        applyHighlight(h, item.name);
        h.name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                (viewMode == 2 ? 12 : 15) * fontScale);
        h.itemView.setTag(R.id.tag_path, item.path);
        h.icon.setImageDrawable(null);
        h.icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        h.icon.setBackground(null);

        boolean thumbs = Prefs.getBool(Prefs.KEY_THUMBS, true);
        boolean chipOn = Prefs.getBool(Prefs.KEY_SHOW_CHIP, true);

        if (item.iconRes != 0) {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            h.icon.setImageResource(item.iconRes);
        } else if (item.dir) {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            h.icon.setImageResource(folderIconRes());
        } else if (thumbs && Thumbs.supported(item.name)) {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            Bitmap cached = Thumbs.cached(item.path);
            if (cached != null) {
                showThumb(h, cached);
            } else {
                h.icon.setImageResource(R.drawable.ic_file);
                final int px = Math.round(
                        h.itemView.getResources().getDisplayMetrics().density
                                * (viewMode == 2 ? 64 : 46));
                final FileItem request = item;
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
            h.chip.setText(ext);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(h.itemView.getResources().getDisplayMetrics().density * 4);
            bg.setColor(colorFor(ext));
            h.chip.setBackground(bg);
        } else {
            h.icon.setVisibility(View.VISIBLE);
            h.chip.setVisibility(View.GONE);
            h.icon.setImageResource(R.drawable.ic_file);
        }

        boolean showCount = Prefs.getBool(Prefs.KEY_SHOW_COUNT, true);
        boolean showDate = Prefs.getBool(Prefs.KEY_SHOW_DATE, true);
        boolean showSize = Prefs.getBool(Prefs.KEY_SHOW_SIZE, true);

        if (viewMode == 2) {
            String d = item.dir ? (showCount ? dirDetail(h, item) : "")
                    : (showSize ? Formatter.formatShortFileSize(
                            h.itemView.getContext(), item.size) : "");
            h.detail.setText(d);
            h.detail.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
        } else if (viewMode == 1) {
            String d = item.dir ? (showCount ? dirDetail(h, item) : "")
                    : (showSize ? Formatter.formatShortFileSize(
                            h.itemView.getContext(), item.size) : "");
            h.detail.setText(d);
            h.detail.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
            int tight = (int) (h.itemView.getResources().getDisplayMetrics().density * 4);
            h.itemView.setPadding(tight * 4, tight, tight * 4, tight);
        } else {
            StringBuilder sb = new StringBuilder();
            if (item.dir) {
                if (showCount) {
                    sb.append(dirDetail(h, item));
                }
            } else if (showSize) {
                sb.append(Formatter.formatShortFileSize(h.itemView.getContext(), item.size));
            }
            if (showDate) {
                if (sb.length() > 0) {
                    sb.append("  ·  ");
                }
                sb.append(dateFormat.format(new Date(item.modified)));
            }
            h.detail.setText(sb.toString());
            h.detail.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
            int pad = (int) (h.itemView.getResources().getDisplayMetrics().density * 9);
            h.itemView.setPadding(pad * 2, pad, pad * 2, pad);
        }

        h.itemView.setAlpha(clipCut && clipPaths.contains(item.path) ? 0.42f : 1f);
        float rh = h.itemView.getResources().getDisplayMetrics().density;
        h.itemView.setMinimumHeight((int) (rh * (itemSize == 0 ? 40 : itemSize == 2 ? 68 : 54)));
        boolean sel = selected.contains(item.path);
        h.itemView.setBackgroundColor(sel
                ? h.itemView.getContext().getColor(R.color.zfile_selected)
                : Color.TRANSPARENT);

        h.itemView.setOnClickListener(v -> listener.onClick(item));
        // in the grid the icon is most of the cell, so it opens instead of selecting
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
        float d = h.itemView.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(d * 5);
        bg.setColor(0x22808080);
        h.icon.setBackground(bg);
        h.icon.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        h.icon.setImageBitmap(bmp);
        h.icon.setVisibility(View.VISIBLE);
        h.chip.setVisibility(View.GONE);
    }

    /** Paints the search term inside the row name so hits are obvious at a glance. */
    private void applyHighlight(VH h, String body) {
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
        android.text.SpannableString span = new android.text.SpannableString(body);
        while (at >= 0) {
            span.setSpan(new android.text.style.BackgroundColorSpan(0x6643A047), at,
                    at + needle.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at,
                    at + needle.length(), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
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
        if (ext.length() > 5) {
            ext = ext.substring(0, 5);
        }
        return ext;
    }

    public static int colorForExt(String ext) {
        return colorFor(ext);
    }

    private static int colorFor(String ext) {
        switch (ext) {
            case "ZIP":
            case "7Z":
            case "RAR":
            case "TAR":
            case "GZ":
            case "XZ":
            case "BZ2":
            case "TGZ":
                return 0xFF8D6E63;
            case "APK":
            case "JAR":
                return 0xFF43A047;
            case "PNG":
            case "JPG":
            case "JPEG":
            case "WEBP":
            case "GIF":
            case "BMP":
                return 0xFFEF6C00;
            case "MP4":
            case "MKV":
            case "AVI":
            case "MOV":
                return 0xFFD81B60;
            case "MP3":
            case "FLAC":
            case "WAV":
            case "M4A":
            case "OGG":
                return 0xFF6A1B9A;
            case "TXT":
            case "MD":
            case "LOG":
            case "JSON":
            case "XML":
                return 0xFF546E7A;
            case "PDF":
            case "DOC":
            case "DOCX":
            case "XLS":
            case "XLSX":
            case "PPT":
            case "PPTX":
                return 0xFF1565C0;
            case "SO":
            case "SH":
            case "PY":
            case "JS":
            case "JAVA":
                return 0xFF00838F;
            default:
                return 0xFF455A64;
        }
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
