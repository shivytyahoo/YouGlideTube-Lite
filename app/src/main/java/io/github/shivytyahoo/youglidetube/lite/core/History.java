package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Local watch history in SharedPreferences, capped at 50 entries.
 * Paused history ("lite_prefs"/"history_paused", the key
 * AccountExtras owns; read directly here to avoid a dependency
 * cycle) records nothing: add() and saveProgress() are no-ops.
 */
public final class History {

    private static final String PREFS = "lite_history";
    private static final String KEY = "entries";
    private static final int CAP = 50;
    private static final Object LOCK = new Object();

    public static boolean isPaused(Context context) {
        return context != null && context
                .getSharedPreferences("lite_prefs", Context.MODE_PRIVATE)
                .getBoolean("history_paused", false);
    }

    private History() {
    }

    public static void add(Context context, VideoItem item) {
        if (context == null || item == null || item.id == null
                || item.id.isEmpty() || isPaused(context)) {
            return;
        }
        synchronized (LOCK) {
            List<VideoItem> entries = listLocked(context);
            for (int i = entries.size() - 1; i >= 0; i--) {
                VideoItem old = entries.get(i);
                if (item.id.equals(old.id)) {
                    // Preserve continue-watching progress and any
                    // field the re-open did not carry (watch page
                    // re-adds with empty meta/duration).
                    if (item.positionMs <= 0) {
                        item.positionMs = old.positionMs;
                    }
                    if (item.durationMs <= 0) {
                        item.durationMs = old.durationMs;
                    }
                    if (item.title == null || item.title.isEmpty()) {
                        item.title = old.title;
                    }
                    if (item.channel == null || item.channel.isEmpty()) {
                        item.channel = old.channel;
                    }
                    if (item.meta == null || item.meta.isEmpty()) {
                        item.meta = old.meta;
                    }
                    if (item.duration == null || item.duration.isEmpty()) {
                        item.duration = old.duration;
                    }
                    if (item.channelId == null || item.channelId.isEmpty()) {
                        item.channelId = old.channelId;
                    }
                    if (item.channelAvatarUrl == null
                            || item.channelAvatarUrl.isEmpty()) {
                        item.channelAvatarUrl = old.channelAvatarUrl;
                    }
                    entries.remove(i);
                }
            }
            entries.add(0, item);
            saveLocked(context, entries);
        }
    }

    public static List<VideoItem> list(Context context) {
        synchronized (LOCK) {
            return listLocked(context);
        }
    }

    private static List<VideoItem> listLocked(Context context) {
        List<VideoItem> entries = new ArrayList<VideoItem>();
        if (context == null) {
            return entries;
        }
        String raw = prefs(context).getString(KEY, "");
        if (raw == null || raw.isEmpty()) {
            return entries;
        }
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (String line : raw.split("\n")) {
            String[] parts = line.split("\t", -1);
            if ((parts.length == 3 || parts.length == 5)
                    && parts[0].length() == 11 && seen.add(parts[0])) {
                VideoItem item = new VideoItem(parts[0], parts[1], parts[2], "", "");
                if (parts.length == 5) {
                    try {
                        item.positionMs = Math.max(0L,
                                Long.parseLong(parts[3]));
                        item.durationMs = Math.max(0L,
                                Long.parseLong(parts[4]));
                    } catch (NumberFormatException ignored) {
                    }
                }
                entries.add(item);
                if (entries.size() >= CAP) {
                    break; // cap holds on read too (legacy stores)
                }
            }
        }
        return entries;
    }

    /** Encode + cap + persist. Caller holds LOCK. */
    private static void saveLocked(Context context,
                                   List<VideoItem> entries) {
        while (entries.size() > CAP) {
            entries.remove(entries.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (VideoItem entry : entries) {
            if (entry == null || entry.id == null || entry.id.isEmpty()) {
                continue;
            }
            sb.append(entry.id).append('\t')
                    .append(clean(entry.title)).append('\t')
                    .append(clean(entry.channel)).append('\t')
                    .append(Math.max(0L, entry.positionMs)).append('\t')
                    .append(Math.max(0L, entry.durationMs)).append('\n');
        }
        prefs(context).edit().putString(KEY, sb.toString()).apply();
    }

    public static List<String> ids(Context context) {
        List<String> ids = new ArrayList<String>();
        for (VideoItem item : list(context)) {
            ids.add(item.id);
        }
        return ids;
    }

    /** Saves playback progress for continue-watching/resume. */
    public static void saveProgress(Context context, String videoId,
                                    long positionMs, long durationMs) {
        if (context == null || videoId == null || durationMs <= 0
                || isPaused(context)) {
            return;
        }
        synchronized (LOCK) {
            List<VideoItem> entries = listLocked(context);
            for (VideoItem entry : entries) {
                if (videoId.equals(entry.id)) {
                    entry.positionMs = Math.max(0L, positionMs);
                    entry.durationMs = durationMs;
                    saveLocked(context, entries);
                    return;
                }
            }
        }
    }

    public static long resumePosition(Context context, String videoId) {
        for (VideoItem entry : list(context)) {
            if (videoId != null && videoId.equals(entry.id)
                    && entry.positionMs > 10000
                    && entry.durationMs > 0
                    && entry.positionMs < entry.durationMs - 15000) {
                return entry.positionMs;
            }
        }
        return 0;
    }

    public static void clear(Context context) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            prefs(context).edit().remove(KEY).apply();
        }
    }

    public static void remove(Context context, String videoId) {
        if (context == null || videoId == null) {
            return;
        }
        synchronized (LOCK) {
            List<VideoItem> entries = listLocked(context);
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (videoId.equals(entries.get(i).id)) {
                    entries.remove(i);
                }
            }
            saveLocked(context, entries);
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\t', ' ')
                .replace('\n', ' ').replace('\r', ' ');
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
