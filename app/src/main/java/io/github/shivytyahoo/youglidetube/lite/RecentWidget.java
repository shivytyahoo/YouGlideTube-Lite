package io.github.shivytyahoo.youglidetube.lite;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;

import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.History;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Recent-videos home-screen widget (#94): the last four local
 * history entries as tappable rows. Reads History directly (it is
 * a small prefs list), so it is correct even after a reboot with
 * no player alive. Empty history shows one honest line that opens
 * the app. Refresh on placement, on the system period, and via
 * refresh() from the history hook in HOOKS-extras.md.
 */
public final class RecentWidget extends AppWidgetProvider {

    private static final int[] ROW_IDS = {
            R.id.widget_recent_1, R.id.widget_recent_2,
            R.id.widget_recent_3, R.id.widget_recent_4,
    };
    private static final int[] TITLE_IDS = {
            R.id.widget_recent_title_1, R.id.widget_recent_title_2,
            R.id.widget_recent_title_3, R.id.widget_recent_title_4,
    };
    private static final int[] CHANNEL_IDS = {
            R.id.widget_recent_channel_1, R.id.widget_recent_channel_2,
            R.id.widget_recent_channel_3, R.id.widget_recent_channel_4,
    };

    @Override
    public void onUpdate(Context context, AppWidgetManager manager,
                         int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    public static void refresh(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            ComponentName widget = new ComponentName(context,
                    RecentWidget.class);
            int[] ids = manager.getAppWidgetIds(widget);
            for (int id : ids) {
                manager.updateAppWidget(id, buildViews(context));
            }
        } catch (Exception ignored) {
        }
    }

    private static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(),
                R.layout.widget_recent);
        List<VideoItem> recent = History.list(context);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        views.setOnClickPendingIntent(R.id.widget_recent_header,
                PendingIntent.getActivity(context, 9410,
                        new Intent(context, MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        flags));
        for (int i = 0; i < ROW_IDS.length; i++) {
            if (i < recent.size()) {
                VideoItem item = recent.get(i);
                views.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                views.setTextViewText(TITLE_IDS[i],
                        item.title == null || item.title.isEmpty()
                                ? "Untitled video" : item.title);
                views.setTextViewText(CHANNEL_IDS[i],
                        item.channel == null ? "" : item.channel);
                Intent watch = new Intent(context, WatchActivity.class)
                        .putExtra(WatchActivity.EXTRA_ID, item.id)
                        .putExtra(WatchActivity.EXTRA_TITLE, item.title)
                        .putExtra(WatchActivity.EXTRA_CHANNEL, item.channel)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                views.setOnClickPendingIntent(ROW_IDS[i],
                        PendingIntent.getActivity(context, 9411 + i, watch,
                                flags));
            } else {
                views.setViewVisibility(ROW_IDS[i], View.GONE);
            }
        }
        views.setViewVisibility(R.id.widget_recent_empty,
                recent.isEmpty() ? View.VISIBLE : View.GONE);
        return views;
    }
}
