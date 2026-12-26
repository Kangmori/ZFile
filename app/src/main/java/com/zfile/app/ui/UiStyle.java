package com.zfile.app.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDragHandleView;
import com.google.android.material.color.MaterialColors;

/**
 * Shared Material Design 3 styling primitives and BottomSheet builders.
 *
 * <p>Keeps corner radii, tonal surfaces, ripples, extension badge palettes and modal sheet
 * chrome uniform across every screen without duplicating drawable boilerplate.
 */
public final class UiStyle {

    private UiStyle() {
    }

    public static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    public static boolean isDark(Context ctx) {
        return (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    public static int color(Context ctx, int attr, int fallback) {
        return MaterialColors.getColor(ctx, attr, fallback);
    }

    public static int surface(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorSurface, 0xFF111318);
    }

    public static int surfaceContainerLow(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFF191C20);
    }

    public static int surfaceContainer(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorSurfaceContainer, 0xFF1D2024);
    }

    public static int surfaceContainerHigh(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFF282A2F);
    }

    public static int primary(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorPrimary, 0xFFAAC7FF);
    }

    public static int primaryContainer(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorPrimaryContainer, 0xFF0A458F);
    }

    public static int onPrimaryContainer(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFFD7E3FF);
    }

    public static int secondaryContainer(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorSecondaryContainer, 0xFF3B4858);
    }

    public static int onSecondaryContainer(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFFD7E3F7);
    }

    public static int onSurface(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorOnSurface, 0xFFE2E2E9);
    }

    public static int onSurfaceVariant(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFC4C6D0);
    }

    public static int outlineVariant(Context ctx) {
        return color(ctx, com.google.android.material.R.attr.colorOutlineVariant, 0xFF44474F);
    }

    public static GradientDrawable roundRect(int fillColor, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable roundRectStroke(int fillColor, int strokeColor,
                                                   float strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        d.setStroke(Math.max(1, Math.round(strokePx)), strokeColor);
        return d;
    }

    public static GradientDrawable topRoundRect(int fillColor, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadii(new float[]{
                radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f
        });
        return d;
    }

    public static Drawable ripple(Context ctx, int fillColor, float radiusDp) {
        float r = dp(ctx, radiusDp);
        GradientDrawable content = roundRect(fillColor, r);
        GradientDrawable mask = roundRect(Color.WHITE, r);
        int rippleColor = (onSurface(ctx) & 0x00FFFFFF) | 0x1F000000;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    /** M3 Expressive grouped card background with large outer corners and small inner corners. */
    public static Drawable segmentedCardBg(Context ctx, int index, int total,
                                           float outerDp, float innerDp) {
        float outer = dp(ctx, outerDp);
        float inner = dp(ctx, innerDp);
        float top = (index == 0) ? outer : inner;
        float bottom = (index == total - 1) ? outer : inner;
        float[] radii = {top, top, top, top, bottom, bottom, bottom, bottom};

        GradientDrawable content = new GradientDrawable();
        content.setColor(surfaceContainerLow(ctx));
        content.setCornerRadii(radii);

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(radii);

        int rippleColor = (onSurface(ctx) & 0x00FFFFFF) | 0x1C000000;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    /** Clips a view (e.g. thumbnail ImageView) to rounded corners. */
    public static void clipRounded(View view, float radiusDp) {
        final float r = dp(view.getContext(), radiusDp);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        view.setClipToOutline(true);
    }

    /** Refined M3 tonal badge pairs: {@code [containerColor, onContainerColor]}. */
    public static int[] tonalBadgeColors(String ext, boolean dark) {
        String e = ext == null ? "" : ext.toUpperCase(java.util.Locale.ROOT);
        switch (e) {
            case "ZIP":
            case "7Z":
            case "RAR":
            case "TAR":
            case "GZ":
            case "XZ":
            case "BZ2":
            case "TGZ":
            case "ZST":
            case "LZ4":
                return dark ? new int[]{0xFF4A3A2E, 0xFFFFDCC2}
                        : new int[]{0xFFFFEBDC, 0xFF5D3A1A};
            case "APK":
            case "APKS":
            case "XAPK":
            case "JAR":
                return dark ? new int[]{0xFF21462E, 0xFFB8F0C4}
                        : new int[]{0xFFD8F5DF, 0xFF144222};
            case "PNG":
            case "JPG":
            case "JPEG":
            case "WEBP":
            case "GIF":
            case "BMP":
            case "HEIC":
            case "AVIF":
                return dark ? new int[]{0xFF4C331A, 0xFFFFD9B3}
                        : new int[]{0xFFFFE9D2, 0xFF5C3408};
            case "MP4":
            case "MKV":
            case "AVI":
            case "MOV":
            case "WEBM":
                return dark ? new int[]{0xFF52253A, 0xFFFFD8E6}
                        : new int[]{0xFFFFE0EB, 0xFF631738};
            case "MP3":
            case "FLAC":
            case "WAV":
            case "M4A":
            case "OGG":
            case "OPUS":
                return dark ? new int[]{0xFF3E2A58, 0xFFE9D6FF}
                        : new int[]{0xFFEEE2FF, 0xFF3E1C6A};
            case "PDF":
            case "DOC":
            case "DOCX":
            case "XLS":
            case "XLSX":
            case "PPT":
            case "PPTX":
            case "EPUB":
                return dark ? new int[]{0xFF1E395E, 0xFFD2E4FF}
                        : new int[]{0xFFDDEBFF, 0xFF0E3A6E};
            case "JAVA":
            case "KT":
            case "PY":
            case "JS":
            case "TS":
            case "SH":
            case "SO":
            case "C":
            case "CPP":
            case "RS":
            case "GO":
            case "JSON":
            case "XML":
            case "YAML":
            case "YML":
                return dark ? new int[]{0xFF174046, 0xFFB9EFF6}
                        : new int[]{0xFFD6F3F7, 0xFF06444C};
            default:
                return dark ? new int[]{0xFF2B3038, 0xFFD3DAE6}
                        : new int[]{0xFFE6EAF0, 0xFF343B46};
        }
    }

    /** Holder returned by {@link #buildBottomSheet}. */
    public static final class SheetHandle {
        public final BottomSheetDialog dialog;
        public final LinearLayout body;

        SheetHandle(BottomSheetDialog dialog, LinearLayout body) {
            this.dialog = dialog;
            this.body = body;
        }
    }

    /** Builds a styled Material 3 modal bottom sheet with drag handle, header, and scroll body. */
    public static SheetHandle buildBottomSheet(Context ctx, String title, String subtitle) {
        BottomSheetDialog dlg = new BottomSheetDialog(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(topRoundRect(surfaceContainerLow(ctx), dp(ctx, 28)));
        root.setPadding(0, 0, 0, dp(ctx, 16));

        BottomSheetDragHandleView handle = new BottomSheetDragHandleView(ctx);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(handle, hlp);

        if (title != null && !title.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText(title);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setTextColor(onSurface(ctx));
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            tv.setPadding(dp(ctx, 24), dp(ctx, 4), dp(ctx, 24),
                    subtitle == null || subtitle.isEmpty() ? dp(ctx, 10) : dp(ctx, 2));
            root.addView(tv);
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            sub.setTextColor(onSurfaceVariant(ctx));
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            sub.setPadding(dp(ctx, 24), 0, dp(ctx, 24), dp(ctx, 12));
            root.addView(sub);
        }

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(ctx, 16), 0, dp(ctx, 16), dp(ctx, 8));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dlg.setContentView(root);
        dlg.setOnShowListener(d -> {
            View sheet = dlg.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                sheet.setBackgroundColor(Color.TRANSPARENT);
                BottomSheetBehavior<View> b = BottomSheetBehavior.from(sheet);
                b.setSkipCollapsed(true);
                b.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        });
        return new SheetHandle(dlg, body);
    }

    /** Wraps a dialog EditText with standard M3 horizontal and top padding. */
    public static LinearLayout dialogInput(Context ctx, View input) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(ctx, 24), dp(ctx, 8), dp(ctx, 24), 0);
        box.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    /** Adds a segmented M3 card row inside a bottom sheet or settings page. */
    public static LinearLayout addSheetRow(Context ctx, LinearLayout parent, int index, int total,
                                           int iconRes, String title, String subtitle,
                                           Runnable onClick) {
        return addSheetRow(ctx, parent, index, total, iconRes, title, subtitle, onClick, null);
    }

    /** Adds a segmented M3 card row with an optional trailing remove button. */
    public static LinearLayout addSheetRow(Context ctx, LinearLayout parent, int index, int total,
                                           int iconRes, String title, String subtitle,
                                           Runnable onClick, Runnable onRemove) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ctx, 16), dp(ctx, 13), dp(ctx, 16), dp(ctx, 13));
        row.setBackground(segmentedCardBg(ctx, index, total, 20, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = index < total - 1 ? dp(ctx, 2) : dp(ctx, 8);
        row.setLayoutParams(lp);

        if (iconRes != 0) {
            ImageView iv = new ImageView(ctx);
            iv.setImageResource(iconRes);
            iv.setColorFilter(onSecondaryContainer(ctx));
            iv.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
            iv.setBackground(roundRect(secondaryContainer(ctx), dp(ctx, 12)));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
            ilp.setMarginEnd(dp(ctx, 14));
            row.addView(iv, ilp);
        }

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(onSurface(ctx));
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(tv);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            sub.setTextColor(onSurfaceVariant(ctx));
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            texts.addView(sub);
        }
        row.addView(texts);

        if (onRemove != null) {
            TextView remove = new TextView(ctx);
            remove.setText("✕");
            remove.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            remove.setGravity(Gravity.CENTER);
            remove.setTextColor(onSurfaceVariant(ctx));
            remove.setBackground(ripple(ctx, Color.TRANSPARENT, 18));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
            rlp.setMarginStart(dp(ctx, 4));
            remove.setOnClickListener(v -> onRemove.run());
            row.addView(remove, rlp);
        }

        if (onClick != null) {
            row.setOnClickListener(v -> onClick.run());
        }
        parent.addView(row);
        return row;
    }

    /** Small section eyebrow label for bottom sheets and grouped settings lists. */
    public static void addSectionLabel(Context ctx, LinearLayout parent, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextColor(primary(ctx));
        tv.setPadding(dp(ctx, 12), dp(ctx, 14), dp(ctx, 12), dp(ctx, 6));
        parent.addView(tv);
    }

    /** Styles a horizontal pill breadcrumb item. */
    public static TextView crumbPill(Context ctx, String label, boolean current, Runnable onClick) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.create(current ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        tv.setMaxLines(1);
        tv.setPadding(dp(ctx, 12), dp(ctx, 5), dp(ctx, 12), dp(ctx, 5));
        if (current) {
            tv.setTextColor(onSecondaryContainer(ctx));
            tv.setBackground(roundRect(secondaryContainer(ctx), dp(ctx, 14)));
        } else {
            tv.setTextColor(onSurfaceVariant(ctx));
            tv.setBackground(ripple(ctx, Color.TRANSPARENT, 14));
        }
        if (onClick != null) {
            tv.setOnClickListener(v -> onClick.run());
        }
        return tv;
    }

    public static TextView crumbSeparator(Context ctx) {
        TextView tv = new TextView(ctx);
        tv.setText("›");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(outlineVariant(ctx));
        tv.setPadding(dp(ctx, 2), 0, dp(ctx, 2), 0);
        return tv;
    }
}
