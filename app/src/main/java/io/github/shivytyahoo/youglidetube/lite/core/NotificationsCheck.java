package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * New-upload notifications without WorkManager: an inexact repeating
 * AlarmManager alarm (plus a check on app launch) fetches the signed-in
 * subscriptions feed, diffs it against the seen-id set, stores new
 * uploads in an inbox and posts one system notification. The first
 * check only seeds the seen set - turning this on must never flood the
 * user with everything already in the feed.
 *
 * The interval setting is the shared "lite_prefs" key Settings owns:
 *   notifications_interval_hours int, default 1, 0 = off
 * (Settings.KEY_NOTIFICATIONS_INTERVAL; the literal is repeated here so
 * this file does not depend on that one).
 * State (last check, seen ids, inbox) lives in "lite_notifications".
 *
 * Honest limits: inexact alarms are batched by the OS and can slip by
 * a while in Doze; a force-stopped app gets no alarms until reopened;
 * comment activity is not covered here (that is the server notifications
 * inbox, a separate feature). Guest mode has no subscriptions feed, so
 * checks quietly do nothing until sign-in.
 */
public final class NotificationsCheck {

    /** Same key as Settings.KEY_NOTIFICATIONS_INTERVAL. */
    public static final String PREF_INTERVAL_HOURS =
            "notifications_interval_hours";
    public static final int DEFAULT_INTERVAL_HOURS = 1;

    private static final String SETTINGS_PREFS = "lite_prefs";
    private static final String STATE_PREFS = "lite_notifications";
    private static final String KEY_LAST_CHECK = "last_check_ms";
    private static final String KEY_SEEN = "seen_ids";
    private static final String KEY_INBOX = "inbox";
    private static final String KEY_SEEDED = "seeded";
    private static final String CHANNEL_ID = "new_uploads";
    private static final int NOTIFICATION_ID = 71;
    private static final int REQUEST_ALARM = 7101;
    private static final int SEEN_CAP = 300;
    private static final int INBOX_CAP = 100;
    private static final int FEED_CONSIDERED = 50;
    public static final String ACTION_CHECK =
            "io.github.shivytyahoo.youglidetube.lite.CHECK_NEW_UPLOADS";

    private NotificationsCheck() {
    }

    /** One inbox row: a new upload found by a check. */
    public static final class InboxItem {
        public String videoId = "";
        public String title = "";
        public String channel = "";
        public String channelId = "";
        public long foundMs;
        public boolean read;
    }

    public interface Listener {
        /** newUploads is empty on the seeding check and when quiet. */
        void onChecked(List<InboxItem> newUploads);

        void onError(String message);
    }

    // -------------------------------------------------------------- settings

    /** Enabled means a non-zero interval, as in Settings. */
    public static boolean isEnabled(Context context) {
        return intervalHours(context) > 0;
    }

    public static int intervalHours(Context context) {
        int value = settings(context).getInt(PREF_INTERVAL_HOURS,
                DEFAULT_INTERVAL_HOURS);
        // Same allowed set Settings offers; a stray value must not
        // arm a years-long or minute-long alarm.
        for (int allowed : new int[]{0, 1, 2, 3, 6, 12, 24}) {
            if (value == allowed) {
                return value;
            }
        }
        return DEFAULT_INTERVAL_HOURS;
    }

    /** Turning on restores the default interval if it was off. */
    public static void setEnabled(Context context, boolean enabled) {
        if (enabled) {
            if (intervalHours(context) <= 0) {
                settings(context).edit().putInt(PREF_INTERVAL_HOURS,
                        DEFAULT_INTERVAL_HOURS).apply();
            }
            schedule(context);
        } else {
            settings(context).edit().putInt(PREF_INTERVAL_HOURS, 0).apply();
            cancelSchedule(context);
        }
    }

    public static void setIntervalHours(Context context, int hours) {
        settings(context).edit()
                .putInt(PREF_INTERVAL_HOURS, Math.max(0, hours)).apply();
        // Re-arm at the new interval, or disarm when turned off
        // (previously 0 left the old alarm running).
        if (hours > 0) {
            schedule(context);
        } else {
            cancelSchedule(context);
        }
    }

    // Interval changes made through Settings (which writes the pref
    // directly) must re-arm the alarm too, not only changes made
    // through setIntervalHours above. One process-lifetime listener.
    private static SharedPreferences.OnSharedPreferenceChangeListener
            intervalListener;

    private static synchronized void watchIntervalChanges(Context context) {
        if (intervalListener != null) {
            return;
        }
        final Context app = context.getApplicationContext();
        intervalListener =
                new SharedPreferences.OnSharedPreferenceChangeListener() {
                    @Override
                    public void onSharedPreferenceChanged(
                            SharedPreferences prefs, String key) {
                        if (PREF_INTERVAL_HOURS.equals(key)) {
                            if (isEnabled(app)) {
                                schedule(app);
                            } else {
                                cancelSchedule(app);
                            }
                        }
                    }
                };
        settings(app).registerOnSharedPreferenceChangeListener(
                intervalListener);
    }

    public static long lastCheckMs(Context context) {
        return state(context).getLong(KEY_LAST_CHECK, 0L);
    }

    // -------------------------------------------------------------- schedule

    /**
     * (Re)arms the inexact repeating alarm. Safe to call on every launch
     * and after boot; a disabled setting or 0-hour interval disarms it.
     * Inexact alarms need no exact-alarm permission.
     */
    public static void schedule(Context context) {
        watchIntervalChanges(context);
        AlarmManager alarms = (AlarmManager)
                context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        PendingIntent pending = alarmIntent(context);
        int hours = intervalHours(context);
        if (!isEnabled(context) || hours <= 0) {
            alarms.cancel(pending);
            return;
        }
        long intervalMs = Math.max(15L * 60L * 1000L,
                hours * 60L * 60L * 1000L);
        // First fire honours time already elapsed since the last
        // check, so a reboot/re-arm does not push it a full
        // interval into the future.
        long last = lastCheckMs(context);
        long remaining = last > 0
                ? intervalMs - (System.currentTimeMillis() - last)
                : intervalMs;
        remaining = Math.max(60L * 1000L,
                Math.min(intervalMs, remaining));
        long firstAt = SystemClock.elapsedRealtime() + remaining;
        alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                firstAt, intervalMs, pending);
        Diagnostics.log("New-upload check scheduled every " + hours + "h");
    }

    public static void cancelSchedule(Context context) {
        AlarmManager alarms = (AlarmManager)
                context.getSystemService(Context.ALARM_SERVICE);
        if (alarms != null) {
            alarms.cancel(alarmIntent(context));
        }
    }

    private static PendingIntent alarmIntent(Context context) {
        Intent intent = new Intent(context, Receiver.class);
        intent.setAction(ACTION_CHECK);
        return PendingIntent.getBroadcast(context, REQUEST_ALARM, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * Boot entry point (manifest: exported, BOOT_COMPLETED only).
     * Re-arms the new-upload alarm and, from the data SystemExtras
     * persisted, the bedtime and premiere reminders — alarms do
     * not survive a reboot. Any other action is ignored.
     */
    public static final class BootReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (!Intent.ACTION_BOOT_COMPLETED.equals(action)) {
                return;
            }
            schedule(context);
            rescheduleReminders(context);
        }
    }

    private static void rescheduleReminders(Context context) {
        try {
            SharedPreferences prefs = settings(context);
            if (prefs.getBoolean("wellbeing_bedtime_on", false)) {
                SystemExtras.setBedtime(context,
                        prefs.getInt("wellbeing_bedtime_hour", 22),
                        prefs.getInt("wellbeing_bedtime_minute", 0), true);
            }
            long now = System.currentTimeMillis();
            for (SystemExtras.Premiere premiere
                    : SystemExtras.premiereReminders(context)) {
                if (premiere.startMs > now) {
                    SystemExtras.setPremiereReminder(context,
                            premiere.videoId, premiere.title,
                            premiere.startMs);
                }
            }
        } catch (Exception e) {
            Diagnostics.log("Boot reminder reschedule failed: "
                    + e.getMessage());
        }
    }

    /**
     * Alarm entry point (manifest: exported=false, no filter; the
     * PendingIntent names this component explicitly). Only
     * ACTION_CHECK runs a check — any other action, including a
     * stray BOOT_COMPLETED, is ignored.
     */
    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(final Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (!ACTION_CHECK.equals(action) || !isEnabled(context)) {
                return;
            }
            // The feed fetch is async; keep the process alive for it.
            final PendingResult result = goAsync();
            final java.util.concurrent.atomic.AtomicBoolean finished =
                    new java.util.concurrent.atomic.AtomicBoolean();
            checkNow(context, true, new Listener() {
                @Override
                public void onChecked(List<InboxItem> newUploads) {
                    if (finished.compareAndSet(false, true)) {
                        result.finish();
                    }
                }

                @Override
                public void onError(String message) {
                    if (finished.compareAndSet(false, true)) {
                        result.finish();
                    }
                }
            });
        }
    }

    // ----------------------------------------------------------------- check

    /**
     * Launch hook: checks only when enabled and the interval has passed
     * since the last check (or never checked). Fire-and-forget.
     */
    public static void checkOnLaunch(Context context) {
        if (!isEnabled(context)) {
            return;
        }
        schedule(context);
        long intervalMs = intervalHours(context) * 60L * 60L * 1000L;
        long last = lastCheckMs(context);
        if (last == 0 || intervalMs <= 0
                || System.currentTimeMillis() - last >= intervalMs) {
            checkNow(context, true, null);
        }
    }

    /**
     * Fetches the subscriptions feed now. New uploads land in the inbox;
     * with {@code notifyUser} one system notification is posted for them.
     * The seeding first check never notifies.
     */
    public static void checkNow(final Context context,
                                final boolean notifyUser,
                                final Listener listener) {
        final Context app = context.getApplicationContext();
        Auth auth = Auth.get(app);
        if (!auth.signedIn()) {
            if (listener != null) {
                listener.onError("Sign in to get new-upload notifications.");
            }
            return;
        }
        InnerTube.setAuth(auth);
        InnerTube.subscriptions(new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                List<InboxItem> fresh = diffAndStore(app, page);
                if (notifyUser && !fresh.isEmpty()) {
                    postNotification(app, fresh);
                }
                if (listener != null) {
                    listener.onChecked(fresh);
                }
            }

            @Override
            public void onError(String message) {
                Diagnostics.log("New-upload check failed: " + message);
                if (listener != null) {
                    listener.onError(message);
                }
            }
        });
    }

    private static synchronized List<InboxItem> diffAndStore(Context context,
                                                             Page page) {
        SharedPreferences state = state(context);
        Set<String> seen = new LinkedHashSet<String>();
        String rawSeen = state.getString(KEY_SEEN, "");
        if (rawSeen != null && !rawSeen.isEmpty()) {
            for (String id : rawSeen.split(",")) {
                if (!id.isEmpty()) {
                    seen.add(id);
                }
            }
        }
        boolean seeded = state.getBoolean(KEY_SEEDED, false);
        if (page == null || page.videos == null) {
            return new ArrayList<InboxItem>();
        }
        List<InboxItem> fresh = new ArrayList<InboxItem>();
        long now = System.currentTimeMillis();
        int considered = 0;
        for (VideoItem video : page.videos) {
            if (considered++ >= FEED_CONSIDERED) {
                break;
            }
            if (video.id == null || video.id.isEmpty()) {
                continue;
            }
            if (seeded && !seen.contains(video.id)
                    && !containsId(fresh, video.id)) {
                InboxItem item = new InboxItem();
                item.videoId = video.id;
                item.title = video.title;
                item.channel = video.channel;
                item.channelId = video.channelId;
                item.foundMs = now;
                fresh.add(item);
            }
            seen.add(video.id);
        }
        // Cap the seen set, oldest ids fall out first (insertion order).
        while (seen.size() > SEEN_CAP) {
            java.util.Iterator<String> it = seen.iterator();
            it.next();
            it.remove();
        }
        StringBuilder seenText = new StringBuilder();
        for (String id : seen) {
            if (seenText.length() > 0) {
                seenText.append(',');
            }
            seenText.append(id);
        }
        SharedPreferences.Editor editor = state.edit()
                .putString(KEY_SEEN, seenText.toString())
                .putBoolean(KEY_SEEDED, true)
                .putLong(KEY_LAST_CHECK, now);
        if (!fresh.isEmpty()) {
            List<InboxItem> inbox = inbox(context);
            inbox.addAll(0, fresh);
            while (inbox.size() > INBOX_CAP) {
                inbox.remove(inbox.size() - 1);
            }
            editor.putString(KEY_INBOX, encodeInbox(inbox));
        }
        editor.apply();
        Diagnostics.log("New-upload check: " + page.videos.size()
                + " in feed, " + fresh.size() + " new"
                + (seeded ? "" : " (seeding)"));
        return fresh;
    }

    private static boolean containsId(List<InboxItem> items, String id) {
        for (InboxItem item : items) {
            if (id.equals(item.videoId)) {
                return true;
            }
        }
        return false;
    }

    // ----------------------------------------------------------------- inbox

    public static List<InboxItem> inbox(Context context) {
        List<InboxItem> items = new ArrayList<InboxItem>();
        String raw = state(context).getString(KEY_INBOX, "");
        if (raw == null || raw.isEmpty()) {
            return items;
        }
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t", -1);
            if (p.length < 6) {
                continue;
            }
            if (p[0].isEmpty()) {
                continue;
            }
            InboxItem item = new InboxItem();
            item.videoId = p[0];
            item.title = p[1];
            item.channel = p[2];
            item.channelId = p[3];
            try {
                item.foundMs = Long.parseLong(p[4]);
            } catch (Exception ignored) {
            }
            item.read = "1".equals(p[5]);
            items.add(item);
        }
        return items;
    }

    /**
     * Unread local-inbox count for the bell badge. Counts each
     * video once (a duplicate row must not inflate the badge) and
     * ignores rows without a video id. Server-inbox unread is a
     * separate count (AccountExtras), not merged here.
     */
    public static synchronized int unreadCount(Context context) {
        Set<String> counted = new LinkedHashSet<String>();
        int count = 0;
        for (InboxItem item : inbox(context)) {
            if (!item.read && item.videoId != null
                    && !item.videoId.isEmpty()
                    && counted.add(item.videoId)) {
                count++;
            }
        }
        return count;
    }

    public static synchronized void markAllRead(Context context) {
        List<InboxItem> items = inbox(context);
        for (InboxItem item : items) {
            item.read = true;
        }
        state(context).edit().putString(KEY_INBOX, encodeInbox(items))
                .apply();
    }

    public static synchronized void dismiss(Context context, String videoId) {
        List<InboxItem> items = inbox(context);
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).videoId.equals(videoId)) {
                items.remove(i);
            }
        }
        state(context).edit().putString(KEY_INBOX, encodeInbox(items))
                .apply();
    }

    public static synchronized void clearInbox(Context context) {
        state(context).edit().putString(KEY_INBOX, "").apply();
    }

    private static String encodeInbox(List<InboxItem> items) {
        StringBuilder sb = new StringBuilder();
        for (InboxItem item : items) {
            sb.append(clean(item.videoId)).append('\t')
                    .append(clean(item.title)).append('\t')
                    .append(clean(item.channel)).append('\t')
                    .append(clean(item.channelId)).append('\t')
                    .append(item.foundMs).append('\t')
                    .append(item.read ? '1' : '0').append('\n');
        }
        return sb.toString();
    }

    // ----------------------------------------------------------- notification

    private static void postNotification(Context context,
                                         List<InboxItem> fresh) {
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(
                "android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // Inbox still holds them; the system notification is the
            // only part the missing permission blocks.
            Diagnostics.log("New uploads found but notification permission "
                    + "is not granted; inbox updated only.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "New uploads",
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        InboxItem first = fresh.get(0);
        String title = fresh.size() == 1
                ? first.channel + " uploaded a video"
                : fresh.size() + " new uploads";
        String text = fresh.size() == 1 ? first.title
                : first.channel + ": " + first.title;
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openIntent(context, fresh));
        if (fresh.size() > 1) {
            Notification.BigTextStyle style = new Notification.BigTextStyle();
            StringBuilder lines = new StringBuilder();
            for (int i = 0; i < Math.min(6, fresh.size()); i++) {
                if (lines.length() > 0) {
                    lines.append('\n');
                }
                lines.append(fresh.get(i).channel).append(": ")
                        .append(fresh.get(i).title);
            }
            style.bigText(lines.toString());
            builder.setStyle(style);
        }
        manager.notify(NOTIFICATION_ID, builder.build());
    }

    /**
     * One upload opens straight in the watch screen; several open the
     * app (the inbox/subscriptions hook decides the tab). Class names
     * are strings so core stays decoupled from the activities.
     */
    private static PendingIntent openIntent(Context context,
                                            List<InboxItem> fresh) {
        Intent intent;
        if (fresh.size() == 1) {
            InboxItem item = fresh.get(0);
            intent = new Intent();
            intent.setClassName(context,
                    "io.github.shivytyahoo.youglidetube.lite.WatchActivity");
            intent.putExtra("id", item.videoId);
            intent.putExtra("title", item.title);
            intent.putExtra("channel", item.channel);
            intent.putExtra("channelId", item.channelId);
        } else {
            intent = new Intent();
            intent.setClassName(context,
                    "io.github.shivytyahoo.youglidetube.lite.MainActivity");
            intent.putExtra("open", "subscriptions");
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, NOTIFICATION_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    private static String clean(String value) {
        return value == null ? ""
                : value.replace('\t', ' ').replace('\n', ' ');
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences(SETTINGS_PREFS,
                Context.MODE_PRIVATE);
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences(STATE_PREFS,
                Context.MODE_PRIVATE);
    }
}
