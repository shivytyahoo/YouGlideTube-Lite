package io.github.shivytyahoo.youglidetube.lite;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import io.github.shivytyahoo.youglidetube.lite.core.SystemExtras;

/**
 * Now-playing home-screen widget (#94), hand-written RemoteViews.
 * Reads the snapshot SystemExtras.publishNowPlaying writes beside
 * every PlaybackService.update; its buttons send the exact
 * PlaybackService actions the media notification uses, so widget,
 * notification and lock screen can never disagree. Tapping the
 * title reopens the watch page. No polling: refresh happens on
 * publish and on the system's own update period.
 */
public final class NowPlayingWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager,
                         int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    /** Called by SystemExtras.publishNowPlaying after every change. */
    public static void refresh(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            ComponentName widget = new ComponentName(context,
                    NowPlayingWidget.class);
            int[] ids = manager.getAppWidgetIds(widget);
            for (int id : ids) {
                manager.updateAppWidget(id, buildViews(context));
            }
        } catch (Exception ignored) {
            // No widget placed, or launcher gone: nothing to refresh.
        }
    }

    private static RemoteViews buildViews(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                "lite_prefs", Context.MODE_PRIVATE);
        String videoId = prefs.getString("widget_video_id", "");
        String title = prefs.getString("widget_title", "");
        String channel = prefs.getString("widget_channel", "");
        boolean playing = prefs.getBoolean("widget_playing", false);
        long updatedMs = prefs.getLong("widget_updated_ms", 0);
        long ageMs = System.currentTimeMillis() - updatedMs;
        // Stale snapshot: a "playing" flag from long ago means the
        // process died or playback stopped without publishing; do not
        // keep showing a pause icon for a song that is not playing.
        boolean stale = updatedMs <= 0 || ageMs > 12L * 60 * 60 * 1000;
        if (stale) {
            title = "";
            channel = "";
            videoId = "";
            playing = false;
        } else if (playing && ageMs > 30L * 60 * 1000) {
            playing = false;
        }

        RemoteViews views = new RemoteViews(context.getPackageName(),
                R.layout.widget_now_playing);
        views.setTextViewText(R.id.widget_title,
                title.isEmpty() ? "Nothing playing" : title);
        views.setTextViewText(R.id.widget_channel,
                channel.isEmpty() ? "YouGlideTube Lite" : channel);
        views.setTextViewText(R.id.widget_play_pause, playing ? "||" : ">");

        views.setOnClickPendingIntent(R.id.widget_play_pause,
                PlaybackService.actionIntent(context,
                        PlaybackService.ACTION_PLAY_PAUSE));
        views.setOnClickPendingIntent(R.id.widget_next,
                PlaybackService.actionIntent(context,
                        PlaybackService.ACTION_NEXT));
        views.setOnClickPendingIntent(R.id.widget_previous,
                PlaybackService.actionIntent(context,
                        PlaybackService.ACTION_PREVIOUS));

        Intent open = new Intent(context, WatchActivity.class)
                .putExtra(WatchActivity.EXTRA_ID, videoId)
                .putExtra(WatchActivity.EXTRA_TITLE, title)
                .putExtra(WatchActivity.EXTRA_CHANNEL, channel)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (videoId == null || videoId.length() != 11) {
            open = new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        views.setOnClickPendingIntent(R.id.widget_title,
                PendingIntent.getActivity(context, 9401, open, flags));
        return views;
    }
}
