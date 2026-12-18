package io.github.shivytyahoo.youglidetube.lite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.core.DownloadsStore;

/**
 * Foreground service that keeps a download (or clip download) alive
 * with a numeric-progress notification and Pause/Resume/Cancel
 * actions. It owns its own progress listeners, so it never steals
 * the watch screen's dialog listener, and it stops itself when the
 * queue and any clip are done.
 */
public final class DownloadService extends Service {

    public static final String ACTION_PAUSE = "io.github.shivytyahoo.youglidetube.lite.PAUSE";
    public static final String ACTION_RESUME = "io.github.shivytyahoo.youglidetube.lite.RESUME";
    public static final String ACTION_CANCEL = "io.github.shivytyahoo.youglidetube.lite.CANCEL";

    private static final String CHANNEL_ID = "downloads";
    private static final int NOTIFICATION_ID = 41;

    private final Downloader.Listener downloadListener =
            new Downloader.Listener() {
                @Override
                public void onProgress(int percent, String status) {
                    updateNotification();
                }

                @Override
                public void onDone(boolean success, String message) {
                    updateNotification();
                    stopIfIdle();
                }
            };

    private final DownloadsStore.ClipListener clipListener =
            new DownloadsStore.ClipListener() {
                @Override
                public void onProgress(int percent, String status) {
                    updateNotification();
                }

                @Override
                public void onDone(boolean success, String message,
                                   long actualStartMs, long actualEndMs) {
                    updateNotification();
                    stopIfIdle();
                }
            };

    /**
     * Starts the service; returns false instead of crashing when the
     * platform refuses a foreground start (background restrictions).
     * The download itself still runs in-process either way.
     */
    public static boolean start(Context context) {
        Intent intent = new Intent(context, DownloadService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
            return true;
        } catch (Exception e) {
            Diagnostics.log("Download service start refused: "
                    + e.getMessage());
            return false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW));
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, buildNotification());
            }
        } catch (Exception e) {
            // A refused foreground start must not kill the download.
            Diagnostics.log("Download foreground start failed: "
                    + e.getMessage());
            stopSelf();
            return;
        }
        Downloader.addListener(downloadListener);
        DownloadsStore.addClipListener(clipListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        boolean clip = DownloadsStore.isClipRunning();
        if (ACTION_PAUSE.equals(action)) {
            if (clip) {
                DownloadsStore.pauseClip();
            } else {
                Downloader.pause();
            }
        } else if (ACTION_RESUME.equals(action)) {
            if (clip) {
                DownloadsStore.resumeClip();
            } else {
                Downloader.resume();
            }
        } else if (ACTION_CANCEL.equals(action)) {
            if (clip) {
                DownloadsStore.cancelClip();
            } else {
                Downloader.cancel();
            }
        }
        updateNotification();
        if (!Downloader.isRunning() && !DownloadsStore.isClipRunning()
                && action == null) {
            // Started after the job already finished; nothing to keep alive.
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Downloader.removeListener(downloadListener);
        DownloadsStore.removeClipListener(clipListener);
        super.onDestroy();
    }

    private void stopIfIdle() {
        // onDone fires just before the worker flips running off, so
        // re-check shortly after instead of trusting this instant.
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        stopIfIdleNow();
                    }
                }, 700);
    }

    private void stopIfIdleNow() {
        if (!Downloader.isRunning() && !DownloadsStore.isClipRunning()) {
            try {
                stopForeground(true);
            } catch (Exception ignored) {
            }
            stopSelf();
        }
    }

    public void updateNotification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            try {
                manager.notify(NOTIFICATION_ID, buildNotification());
            } catch (Exception ignored) {
            }
        }
    }

    private Notification buildNotification() {
        boolean clip = DownloadsStore.isClipRunning();
        int percent = clip ? DownloadsStore.clipPercent()
                : Downloader.lastPercent();
        String status = clip ? DownloadsStore.clipStatus()
                : Downloader.lastStatus();
        boolean paused = clip ? DownloadsStore.isClipPaused()
                : Downloader.isPaused();
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        String text = percent + "%"
                + (status == null || status.isEmpty() ? "" : "  -  " + status);
        int queued = Downloader.queuedCount();
        if (queued > 0) {
            text += "  (" + queued + " queued)";
        }
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(clip ? "YouGlideTube Lite clip download"
                        : "YouGlideTube Lite download")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setProgress(100, percent, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (paused) {
            builder.addAction(action(android.R.drawable.ic_media_play, "Resume",
                    ACTION_RESUME));
        } else {
            builder.addAction(action(android.R.drawable.ic_media_pause, "Pause",
                    ACTION_PAUSE));
        }
        builder.addAction(action(android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel", ACTION_CANCEL));
        return builder.build();
    }

    private Notification.Action action(int icon, String label, String action) {
        Intent intent = new Intent(this, DownloadService.class);
        intent.setAction(action);
        PendingIntent pending = PendingIntent.getService(this, action.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(icon, label, pending).build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
