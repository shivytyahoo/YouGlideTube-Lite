package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Auto-download new uploads per channel (parity #61), hand-written.
 *
 * Each opted-in channel is checked through its public RSS feed (no
 * sign-in, no quota — DiscoveryApi.channelRss). Enabling a channel
 * seeds the seen marker with its newest upload, so only videos
 * published after opt-in download, never the backlog. A check queues
 * at most {@link #MAX_PER_CHECK} new videos per channel at or below
 * the channel's quality cap through the normal Downloader queue, and
 * the marker only advances for videos actually queued.
 *
 * Scheduling: an inexact repeating alarm (6 h) plus a check on app
 * launch. The alarm targets {@link Receiver}; it needs one manifest
 * entry (exported=false, explicit PendingIntent only, like
 * NotificationsCheck$Receiver) — until that lands, launch checks
 * still run and {@link #schedule} is a harmless no-op delivery-wise.
 */
public final class AutoDownloads {

    public static final int DEFAULT_QUALITY = 720;
    public static final int[] QUALITY_CAPS = {360, 480, 720, 1080, 2160};
    private static final int MAX_PER_CHECK = 3;
    private static final long INTERVAL_MS = 6L * 60 * 60 * 1000;
    private static final String PREFS = "lite_prefs";
    private static final String KEY_CHANNELS = "auto_download_channels";
    private static final String KEY_LAST_CHECK = "auto_download_last_check";
    private static volatile boolean checking;

    /** One opted-in channel. */
    public static final class Channel {
        public String id = "";
        public String name = "";
        public int qualityCap = DEFAULT_QUALITY;
        public boolean enabled = true;
        /** Newest upload already handled; "" until seeded. */
        public String lastSeenVideoId = "";
    }

    public interface Callback {
        void onDone(int queued, String message);
    }

    private AutoDownloads() {
    }

    // ------------------------------------------------------------ store

    public static synchronized List<Channel> channels(Context context) {
        List<Channel> out = new ArrayList<Channel>();
        try {
            String raw = context.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE).getString(KEY_CHANNELS, "[]");
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null || obj.optString("id").isEmpty()) {
                    continue;
                }
                Channel channel = new Channel();
                channel.id = obj.optString("id");
                channel.name = obj.optString("name");
                channel.qualityCap = obj.optInt("quality",
                        DEFAULT_QUALITY);
                channel.enabled = obj.optBoolean("enabled", true);
                channel.lastSeenVideoId = obj.optString("lastSeen");
                out.add(channel);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void save(Context context,
                                          List<Channel> channels) {
        try {
            JSONArray array = new JSONArray();
            for (Channel channel : channels) {
                JSONObject obj = new JSONObject();
                obj.put("id", channel.id);
                obj.put("name", channel.name);
                obj.put("quality", channel.qualityCap);
                obj.put("enabled", channel.enabled);
                obj.put("lastSeen", channel.lastSeenVideoId);
                array.put(obj);
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_CHANNELS, array.toString())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    public static Channel find(Context context, String channelId) {
        for (Channel channel : channels(context)) {
            if (channel.id.equals(channelId)) {
                return channel;
            }
        }
        return null;
    }

    public static boolean isEnabled(Context context, String channelId) {
        Channel channel = find(context, channelId);
        return channel != null && channel.enabled;
    }

    /**
     * Opt a channel in or out. Opting in seeds the seen marker from
     * RSS in the background so the existing catalogue never floods
     * the download queue; opting out keeps the row (quality choice
     * survives) but stops checks.
     */
    public static void setEnabled(final Context context,
                                  final String channelId,
                                  final String channelName,
                                  boolean on) {
        if (channelId == null || channelId.isEmpty()) {
            return;
        }
        List<Channel> all = channels(context);
        Channel channel = null;
        for (Channel candidate : all) {
            if (candidate.id.equals(channelId)) {
                channel = candidate;
                break;
            }
        }
        if (channel == null) {
            channel = new Channel();
            channel.id = channelId;
            all.add(channel);
        }
        if (channelName != null && !channelName.isEmpty()) {
            channel.name = channelName;
        }
        channel.enabled = on;
        save(context, all);
        if (on) {
            schedule(context);
            if (channel.lastSeenVideoId.isEmpty()) {
                seed(context, channelId);
            }
        }
    }

    public static void setQualityCap(Context context, String channelId,
                                     int qualityCap) {
        List<Channel> all = channels(context);
        for (Channel channel : all) {
            if (channel.id.equals(channelId)) {
                channel.qualityCap = qualityCap;
                save(context, all);
                return;
            }
        }
    }

    public static void remove(Context context, String channelId) {
        List<Channel> all = channels(context);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).id.equals(channelId)) {
                all.remove(i);
            }
        }
        save(context, all);
    }

    private static void seed(final Context context,
                             final String channelId) {
        DiscoveryApi.channelRss(channelId,
                new DiscoveryApi.Callback<Page>() {
                    @Override
                    public void onResult(Page page) {
                        if (!page.videos.isEmpty()) {
                            markSeen(context, channelId,
                                    page.videos.get(0).id);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        // Unseeded: the first check seeds instead of
                        // downloading, so a failed seed is safe.
                    }
                });
    }

    private static synchronized void markSeen(Context context,
                                              String channelId,
                                              String videoId) {
        List<Channel> all = channels(context);
        for (Channel channel : all) {
            if (channel.id.equals(channelId)) {
                channel.lastSeenVideoId = videoId;
                save(context, all);
                return;
            }
        }
    }

    // -------------------------------------------------------- scheduling

    /** Inexact 6-hour alarm; safe to call on every launch/opt-in. */
    public static void schedule(Context context) {
        try {
            Context app = context.getApplicationContext();
            AlarmManager alarms = (AlarmManager)
                    app.getSystemService(Context.ALARM_SERVICE);
            if (alarms == null) {
                return;
            }
            Intent intent = new Intent(app, Receiver.class);
            PendingIntent pending = PendingIntent.getBroadcast(app, 6101,
                    intent, PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            alarms.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + INTERVAL_MS,
                    INTERVAL_MS, pending);
        } catch (Exception e) {
            Diagnostics.log("Auto-download schedule failed: "
                    + e.getMessage());
        }
    }

    /** Alarm target; needs the manifest entry noted in the class doc. */
    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            checkNow(context, null);
        }
    }

    /** Launch hook: check at most once per interval. */
    public static void checkOnLaunch(Context context) {
        long last = context.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE).getLong(KEY_LAST_CHECK, 0);
        if (System.currentTimeMillis() - last < INTERVAL_MS) {
            return;
        }
        boolean any = false;
        for (Channel channel : channels(context)) {
            if (channel.enabled) {
                any = true;
                break;
            }
        }
        if (any) {
            checkNow(context, null);
        }
    }

    // ------------------------------------------------------------- check

    /**
     * Check every enabled channel once, sequentially (RSS answers
     * are small; downloads queue behind each other anyway).
     */
    public static void checkNow(final Context context,
                                final Callback callback) {
        // Background checks (alarm/launch) never spend mobile data
        // or compete with playback on a metered link; a manual
        // Check now (callback set) always runs.
        if (callback == null
                && !Settings.onWifiOrEthernet(context)) {
            return;
        }
        if (checking) {
            if (callback != null) {
                callback.onDone(0, "Auto-download check already running.");
            }
            return;
        }
        final List<Channel> enabled = new ArrayList<Channel>();
        for (Channel channel : channels(context)) {
            if (channel.enabled) {
                enabled.add(channel);
            }
        }
        if (enabled.isEmpty()) {
            if (callback != null) {
                callback.onDone(0, "No auto-download channels yet.");
            }
            return;
        }
        checking = true;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                .apply();
        checkChannel(context.getApplicationContext(), enabled, 0, 0,
                callback);
    }

    private static void checkChannel(final Context app,
                                     final List<Channel> enabled,
                                     final int index, final int queued,
                                     final Callback callback) {
        if (index >= enabled.size()) {
            checking = false;
            if (callback != null) {
                callback.onDone(queued, queued == 0
                        ? "No new uploads to download."
                        : "Queued " + queued + " new upload"
                                + (queued == 1 ? "." : "s."));
            }
            return;
        }
        final Channel channel = enabled.get(index);
        DiscoveryApi.channelRss(channel.id,
                new DiscoveryApi.Callback<Page>() {
                    @Override
                    public void onResult(Page page) {
                        List<VideoItem> fresh = freshUploads(channel, page);
                        if (channel.lastSeenVideoId.isEmpty()
                                && !page.videos.isEmpty()) {
                            // First sight: seed, never backlog.
                            markSeen(app, channel.id,
                                    page.videos.get(0).id);
                            checkChannel(app, enabled, index + 1, queued,
                                    callback);
                            return;
                        }
                        queueUploads(app, channel, fresh, 0, queued,
                                new Callback() {
                                    @Override
                                    public void onDone(int total,
                                                       String message) {
                                        checkChannel(app, enabled,
                                                index + 1, total, callback);
                                    }
                                });
                    }

                    @Override
                    public void onError(String message) {
                        Diagnostics.log("Auto-download RSS failed for "
                                + channel.id + ": " + message);
                        checkChannel(app, enabled, index + 1, queued,
                                callback);
                    }
                });
    }

    /** Uploads newer than the seen marker, oldest first, capped. */
    static List<VideoItem> freshUploads(Channel channel, Page page) {
        List<VideoItem> fresh = new ArrayList<VideoItem>();
        if (page == null || channel.lastSeenVideoId.isEmpty()) {
            return fresh;
        }
        for (VideoItem item : page.videos) {
            if (channel.lastSeenVideoId.equals(item.id)) {
                break;
            }
            fresh.add(item);
            if (fresh.size() >= MAX_PER_CHECK) {
                break;
            }
        }
        java.util.Collections.reverse(fresh);
        return fresh;
    }

    private static void queueUploads(final Context app,
                                     final Channel channel,
                                     final List<VideoItem> fresh,
                                     final int index, final int queued,
                                     final Callback done) {
        if (index >= fresh.size()) {
            done.onDone(queued, "");
            return;
        }
        final VideoItem item = fresh.get(index);
        InnerTube.extractAll(item.id,
                new InnerTube.Callback<PlayerResult>() {
                    @Override
                    public void onResult(PlayerResult result) {
                        StreamFormat video = pickVideo(result,
                                channel.qualityCap);
                        StreamFormat audio = Downloader.bestAudio(result);
                        boolean started = video != null && Downloader.start(
                                app, item.id,
                                result.title == null
                                        || result.title.isEmpty()
                                        ? item.title : result.title,
                                video, video.hasAudio ? null : audio);
                        if (started) {
                            markSeen(app, channel.id, item.id);
                            queueUploads(app, channel, fresh, index + 1,
                                    queued + 1, done);
                        } else {
                            // Leave the marker: next check retries.
                            Diagnostics.log("Auto-download could not "
                                    + "queue " + item.id);
                            done.onDone(queued, "");
                        }
                    }

                    @Override
                    public void onError(String message) {
                        Diagnostics.log("Auto-download extract failed "
                                + "for " + item.id + ": " + message);
                        done.onDone(queued, "");
                    }
                });
    }

    /** Tallest ladder rung at or below the cap, else the smallest. */
    static StreamFormat pickVideo(PlayerResult result, int qualityCap) {
        List<StreamFormat> ladder = Downloader.downloadLadder(result);
        StreamFormat smallest = null;
        for (StreamFormat format : ladder) {
            if (format.height <= qualityCap) {
                return format;
            }
            smallest = format;
        }
        return smallest;
    }
}
