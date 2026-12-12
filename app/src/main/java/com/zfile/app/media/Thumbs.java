package com.zfile.app.media;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import com.zfile.app.App;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thumbnail loader for images, video frames and APK icons.
 *
 * <p>Decoding happens on a small worker pool; results land on the main thread.
 * Views that got recycled in the meantime are protected by the caller checking
 * the bound path before applying a result.
 */
public final class Thumbs {

    public interface Callback {
        void onThumb(String path, Bitmap bitmap);
    }

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "zfile-thumb-" + SEQ.incrementAndGet());
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>(10 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };

    private Thumbs() {
    }

    public static boolean isImage(String name) {
        return has(name, ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic", ".heif", ".avif");
    }

    public static boolean isVideo(String name) {
        return has(name, ".mp4", ".mkv", ".avi", ".mov", ".3gp", ".webm", ".m4v", ".flv", ".ts");
    }

    public static boolean isApk(String name) {
        return has(name, ".apk");
    }

    public static boolean supported(String name) {
        return isImage(name) || isVideo(name) || isApk(name);
    }

    private static boolean has(String name, String... ext) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : ext) {
            if (n.endsWith(e)) {
                return true;
            }
        }
        return false;
    }

    public static Bitmap cached(String path) {
        return CACHE.get(path);
    }

    /** Queue a decode; {@code cb} always runs on the main thread. */
    public static void request(final String path, final int px, final Callback cb) {
        final Bitmap hit = CACHE.get(path);
        if (hit != null) {
            cb.onThumb(path, hit);
            return;
        }
        POOL.execute(() -> {
            Bitmap bmp = null;
            try {
                bmp = decode(path, px);
            } catch (Throwable t) {
                App.diag("thumb failed: " + path + " -> " + t);
            }
            final Bitmap out = bmp;
            if (out != null) {
                CACHE.put(path, out);
            }
            MAIN.post(() -> cb.onThumb(path, out));
        });
    }

    private static Bitmap decode(String path, int px) {
        File f = new File(path);
        if (!f.isFile()) {
            return null;
        }
        String name = f.getName();
        if (isImage(name)) {
            return decodeImage(path, px);
        }
        if (isVideo(name)) {
            return decodeVideo(path, px);
        }
        if (isApk(name)) {
            return decodeApk(path, px);
        }
        return null;
    }

    private static Bitmap decodeImage(String path, int px) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        int sample = 1;
        while ((bounds.outWidth / sample) > px * 2 && (bounds.outHeight / sample) > px * 2) {
            sample *= 2;
        }
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(path, opts);
    }

    private static Bitmap decodeVideo(String path, int px) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            Bitmap frame = r.getFrameAtTime(1_000_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) {
                frame = r.getFrameAtTime(0);
            }
            return frame == null ? null : scale(frame, px);
        } finally {
            try {
                r.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static Bitmap decodeApk(String path, int px) {
        android.content.pm.PackageManager pm = App.ctx().getPackageManager();
        android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(path, 0);
        if (pi == null || pi.applicationInfo == null) {
            return null;
        }
        pi.applicationInfo.sourceDir = path;
        pi.applicationInfo.publicSourceDir = path;
        Drawable d = pm.getApplicationIcon(pi.applicationInfo);
        if (d == null) {
            return null;
        }
        Bitmap bmp;
        if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
            bmp = ((BitmapDrawable) d).getBitmap();
        } else {
            int w = Math.max(1, d.getIntrinsicWidth());
            int h = Math.max(1, d.getIntrinsicHeight());
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            d.setBounds(0, 0, w, h);
            d.draw(c);
        }
        return scale(bmp, px);
    }

    private static Bitmap scale(Bitmap src, int px) {
        int w = src.getWidth();
        int h = src.getHeight();
        int max = Math.max(w, h);
        if (max <= px * 2) {
            return src;
        }
        float f = (float) (px * 2) / max;
        return Bitmap.createScaledBitmap(src, Math.max(1, (int) (w * f)),
                Math.max(1, (int) (h * f)), true);
    }

    public static void clear() {
        CACHE.evictAll();
    }
}
