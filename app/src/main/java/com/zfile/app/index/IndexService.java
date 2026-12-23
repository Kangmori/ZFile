package com.zfile.app.index;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.zfile.app.App;
import com.zfile.app.MainActivity;
import com.zfile.app.R;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs the index build as a foreground service.
 *
 * <p>Two reasons: the user gets a notification with live progress instead of a silent
 * 50-second pause, and the platform will not quietly kill a foreground service the moment
 * the app leaves the screen — which is exactly what used to leave a half-built index.
 */
public class IndexService extends Service {

    public static final String ACTION_REBUILD = "com.zfile.app.action.INDEX_REBUILD";
    public static final String ACTION_RESCAN = "com.zfile.app.action.INDEX_RESCAN";
    public static final String ACTION_CANCEL = "com.zfile.app.action.INDEX_CANCEL";

    private static final String CHANNEL = "zfile-index";
    private static final int NOTIF_ID = 0x2F11;

    private final AtomicBoolean cancel = new AtomicBoolean(false);
    private boolean rescan;

    public static void startRebuild(Context ctx) {
        start(ctx, ACTION_REBUILD);
    }

    public static void startRescan(Context ctx) {
        start(ctx, ACTION_RESCAN);
    }

    public static void startIfEmpty(Context ctx) {
        if (!com.zfile.app.Prefs.getBool(com.zfile.app.Prefs.KEY_INDEX_ENABLED, true)) {
            return;                       // the user switched the index off
        }
        if (Indexer.isRunning() || com.zfile.app.Prefs.getInt(
                com.zfile.app.Prefs.KEY_INDEX_AT, 0) > 0) {
            return;
        }
        if (FileIndex.cachedRows() > 0) {
            return;                       // exists but incomplete: leave the choice to the user
        }
        startRebuild(ctx);
    }

    private static void start(Context ctx, String action) {
        if (!ACTION_CANCEL.equals(action)
                && !com.zfile.app.Prefs.getBool(com.zfile.app.Prefs.KEY_INDEX_ENABLED, true)) {
            App.diag("index: start refused, switch is off");
            return;
        }
        if (Indexer.isRunning()) {
            // one build at a time: a second request would only fight for the database
            android.widget.Toast.makeText(ctx, R.string.index_busy,
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(ctx, IndexService.class).setAction(action);
            ctx.startForegroundService(i);
        } catch (Throwable t) {
            App.diag("index service start failed: " + t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_REBUILD : intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            cancel.set(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        rescan = ACTION_RESCAN.equals(action);
        cancel.set(false);

        Notification n = notification(rescan ? R.string.index_notif_title_rescan
                : R.string.index_notif_title, getString(R.string.index_notif_text, "0"));
        startForeground(NOTIF_ID, n);

        Indexer.Progress cb = new Indexer.Progress() {
            private long lastNotify;

            @Override
            public void onProgress(int dirs, int files) {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastNotify < 900) {
                    return;               // one notification update per second
                }
                lastNotify = now;
                postNotification(notification(rescan ? R.string.index_notif_title_rescan
                                : R.string.index_notif_title,
                        getString(R.string.index_notif_text,
                                String.valueOf(dirs + files))));
            }

            @Override
            public void onDone(int dirs, int files, boolean cancelled) {
                Notification done = new NotificationCompat.Builder(IndexService.this, CHANNEL)
                        .setSmallIcon(R.drawable.ic_view)
                        .setContentTitle(getString(cancelled
                                ? R.string.index_incomplete : R.string.index_notif_done,
                                String.valueOf(dirs + files)))
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setContentIntent(contentIntent())
                        .build();
                postNotification(done);
                androidx.core.app.ServiceCompat.stopForeground(IndexService.this,
                        androidx.core.app.ServiceCompat.STOP_FOREGROUND_DETACH);
                stopSelf();
            }
        };

        if (rescan) {
            Indexer.rescan(cancel, cb);
        } else {
            Indexer.rebuild(cancel, cb);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        cancel.set(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private PendingIntent contentIntent() {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification(int titleRes, String text) {
        PendingIntent cancelIntent = PendingIntent.getService(this, 1,
                new Intent(this, IndexService.class).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_view)
                .setContentTitle(getString(titleRes))
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .setContentIntent(contentIntent())
                .addAction(0, getString(R.string.cancel), cancelIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void postNotification(Notification n) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIF_ID, n);
            }
        } catch (Throwable ignored) {
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(CHANNEL,
                getString(R.string.index_notif_channel), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.createNotificationChannel(ch);
        }
    }
}
