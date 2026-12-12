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
    }

    private final List<FileItem> items = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final Listener listener;
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

    private boolean grid;

    public FileAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setGrid(boolean grid) {
        if (this.grid != grid) {
            this.grid = grid;
            notifyDataSetChanged();
        }
    }

    public boolean isGrid() {
        return grid;
    }

    public void submit(List<FileItem> list) {
        items.clear();
        items.addAll(list);
        selected.clear();
        notifyDataSetChanged();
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
        return grid ? TYPE_GRID : TYPE_LIST;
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
        h.name.setText(item.name);
        h.itemView.setTag(R.id.tag_path, item.path);
        h.icon.setImageDrawable(null);
        h.icon.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        h.icon.setBackground(null);

        boolean thumbs = Prefs.getBool(Prefs.KEY_THUMBS, true);
        boolean chipOn = Prefs.getBool(Prefs.KEY_SHOW_CHIP, true);

        if (item.dir) {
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
                                * (grid ? 40 : 30));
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

        if (grid) {
            h.detail.setText(item.dir ? "" : Formatter.formatShortFileSize(
                    h.itemView.getContext(), item.size));
        } else {
            StringBuilder sb = new StringBuilder();
            if (!item.dir) {
                sb.append(Formatter.formatShortFileSize(h.itemView.getContext(), item.size));
                sb.append("  ·  ");
            }
            sb.append(dateFormat.format(new Date(item.modified)));
            h.detail.setText(sb.toString());
        }

        boolean sel = selected.contains(item.path);
        h.itemView.setBackgroundColor(sel
                ? h.itemView.getContext().getColor(R.color.zfile_selected)
                : Color.TRANSPARENT);

        h.itemView.setOnClickListener(v -> listener.onClick(item));
        h.iconBox.setOnClickListener(v -> listener.onIconClick(item));
        h.itemView.setOnLongClickListener(v -> {
            listener.onLongClick(item);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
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
