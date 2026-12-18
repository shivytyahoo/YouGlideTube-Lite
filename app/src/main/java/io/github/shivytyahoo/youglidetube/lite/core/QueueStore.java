package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * The play queue: an ordered, persisted list of videos the user lined up
 * with "Play next" / "Add to queue". It survives process death (same
 * tab-separated SharedPreferences shape as History, plus channel id and
 * avatar so a queued row can still open its channel), and it is the
 * list WatchActivity drains before falling back to Up Next.
 *
 * Semantics, matching the main app's queue behaviour:
 *  - playNext inserts at the head; add appends at the tail.
 *  - A video already queued is moved, never duplicated.
 *  - next() pops the head (the video that should play now); peek()
 *    looks without removing. Shuffle picks a random entry and removes
 *    it, so nothing repeats until the queue is refilled.
 *  - Repeat is a player concern, not a queue concern: repeat-one never
 *    touches the queue, repeat-all re-queues the finished video at the
 *    tail via requeue() when the caller wants it.
 *
 * All methods are synchronized and cheap; the cap keeps a runaway
 * "add all" from bloating prefs on a 1 GB TV.
 */
public final class QueueStore {

    private static final String PREFS = "lite_queue";
    private static final String KEY = "entries";
    private static final String KEY_AUTOPLAY = "autoplay";
    private static final String KEY_REPEAT = "repeat_mode";
    private static final String KEY_SHUFFLE = "shuffle_mode";
    private static final String KEY_PREVIOUS = "previous_stack";
    private static final int CAP = 200;
    private static final int PREVIOUS_CAP = 50;

    /** Repeat modes: off, repeat the current video, repeat the queue. */
    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ONE = 1;
    public static final int REPEAT_ALL = 2;

    private QueueStore() {
    }

    /** Queues a video to play immediately after the current one. */
    public static synchronized void playNext(Context context, VideoItem item) {
        if (!valid(item)) {
            return;
        }
        List<VideoItem> entries = list(context);
        removeId(entries, item.id);
        entries.add(0, item);
        save(context, entries);
    }

    /** Appends a video to the end of the queue. */
    public static synchronized void add(Context context, VideoItem item) {
        if (!valid(item)) {
            return;
        }
        List<VideoItem> entries = list(context);
        removeId(entries, item.id);
        entries.add(item);
        save(context, entries);
    }

    /** Appends many videos at once (a playlist, a shelf), de-duplicated. */
    public static synchronized void addAll(Context context,
                                           List<VideoItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<VideoItem> entries = list(context);
        for (VideoItem item : items) {
            if (valid(item)) {
                removeId(entries, item.id);
                entries.add(item);
            }
        }
        save(context, entries);
    }

    /** The whole queue in play order; index 0 plays next. */
    public static synchronized List<VideoItem> list(Context context) {
        return parse(prefs(context).getString(KEY, ""));
    }

    private static List<VideoItem> parse(String raw) {
        List<VideoItem> entries = new ArrayList<VideoItem>();
        if (raw == null || raw.isEmpty()) {
            return entries;
        }
        for (String line : raw.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length >= 3 && parts[0].length() == 11) {
                VideoItem item = new VideoItem(parts[0], parts[1], parts[2],
                        parts.length > 4 ? parts[4] : "",
                        parts.length > 5 ? parts[5] : "");
                if (parts.length > 3) {
                    item.channelId = parts[3];
                }
                if (parts.length > 6) {
                    item.channelAvatarUrl = parts[6];
                }
                entries.add(item);
            }
        }
        return entries;
    }

    public static synchronized int size(Context context) {
        return list(context).size();
    }

    public static synchronized boolean isEmpty(Context context) {
        return size(context) == 0;
    }

    public static synchronized boolean contains(Context context, String id) {
        if (id == null) {
            return false;
        }
        for (VideoItem item : list(context)) {
            if (id.equals(item.id)) {
                return true;
            }
        }
        return false;
    }

    /** The video that plays next, without removing it. Null if empty. */
    public static synchronized VideoItem peek(Context context) {
        List<VideoItem> entries = list(context);
        return entries.isEmpty() ? null : entries.get(0);
    }

    /** Pops the head of the queue: the video to play now. Null if empty. */
    public static synchronized VideoItem next(Context context) {
        List<VideoItem> entries = list(context);
        if (entries.isEmpty()) {
            return null;
        }
        VideoItem head = entries.remove(0);
        save(context, entries);
        return head;
    }

    /**
     * Pops a random entry (shuffle). The current video is never handed
     * back while anything else is queued.
     */
    public static synchronized VideoItem nextShuffled(Context context,
                                                      String currentId) {
        List<VideoItem> entries = list(context);
        if (entries.isEmpty()) {
            return null;
        }
        int index = new Random().nextInt(entries.size());
        if (entries.size() > 1 && entries.get(index).id.equals(currentId)) {
            index = (index + 1) % entries.size();
        }
        VideoItem picked = entries.remove(index);
        save(context, entries);
        return picked;
    }

    /** Repeat-all: puts a finished video back at the tail. */
    public static synchronized void requeue(Context context, VideoItem item) {
        add(context, item);
    }

    public static synchronized void remove(Context context, String id) {
        if (id == null) {
            return;
        }
        List<VideoItem> entries = list(context);
        if (removeId(entries, id)) {
            save(context, entries);
        }
    }

    public static synchronized void removeAt(Context context, int index) {
        List<VideoItem> entries = list(context);
        if (index >= 0 && index < entries.size()) {
            entries.remove(index);
            save(context, entries);
        }
    }

    /** Moves one entry to a new position (queue reorder in the UI). */
    public static synchronized void move(Context context, int from, int to) {
        List<VideoItem> entries = list(context);
        if (from < 0 || from >= entries.size()
                || to < 0 || to >= entries.size() || from == to) {
            return;
        }
        VideoItem item = entries.remove(from);
        entries.add(to, item);
        save(context, entries);
    }

    /** Shuffles the stored order itself (a one-off "shuffle queue"). */
    public static synchronized void shuffle(Context context) {
        List<VideoItem> entries = list(context);
        Collections.shuffle(entries);
        save(context, entries);
    }

    public static synchronized void clear(Context context) {
        prefs(context).edit().remove(KEY).apply();
    }

    /**
     * Autoplay-next preference, kept beside the queue it gates. When off,
     * WatchActivity stops at the end of a video instead of draining the
     * queue or Up Next. Defaults on, matching current behaviour.
     */
    public static boolean autoplay(Context context) {
        return prefs(context).getBoolean(KEY_AUTOPLAY, true);
    }

    public static void setAutoplay(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTOPLAY, enabled).apply();
    }

    /** Repeat mode, persisted beside the queue it governs. */
    public static int repeatMode(Context context) {
        int mode = prefs(context).getInt(KEY_REPEAT, REPEAT_OFF);
        return mode >= REPEAT_OFF && mode <= REPEAT_ALL
                ? mode : REPEAT_OFF;
    }

    public static void setRepeatMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_REPEAT,
                Math.max(REPEAT_OFF, Math.min(REPEAT_ALL, mode))).apply();
    }

    /** Shuffle-next mode: the next video is picked at random. */
    public static boolean shuffleMode(Context context) {
        return prefs(context).getBoolean(KEY_SHUFFLE, false);
    }

    public static void setShuffleMode(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SHUFFLE, enabled).apply();
    }

    // ------------------------------------------------------- previous stack

    /**
     * The stack of videos played before the current one, newest first.
     * "Previous" pops this instead of guessing from watch history
     * (history is reordered by re-opens and carries no channel id, so
     * the old guess often landed on the wrong video or none). Pushed
     * on every forward switch; navigating Previous itself does not
     * push, so repeated Previous walks back through the session.
     */
    public static synchronized void pushPrevious(Context context,
                                                 VideoItem item) {
        if (!valid(item)) {
            return;
        }
        List<VideoItem> stack = previousStack(context);
        if (!stack.isEmpty() && stack.get(0).id.equals(item.id)) {
            return;
        }
        removeId(stack, item.id);
        stack.add(0, item);
        while (stack.size() > PREVIOUS_CAP) {
            stack.remove(stack.size() - 1);
        }
        saveKey(context, KEY_PREVIOUS, stack);
    }

    /** Pops the most recent previous video, or null when none. */
    public static synchronized VideoItem popPrevious(Context context) {
        List<VideoItem> stack = previousStack(context);
        if (stack.isEmpty()) {
            return null;
        }
        VideoItem head = stack.remove(0);
        saveKey(context, KEY_PREVIOUS, stack);
        return head;
    }

    public static synchronized List<VideoItem> previousStack(
            Context context) {
        return parse(prefs(context).getString(KEY_PREVIOUS, ""));
    }

    public static synchronized void clearPrevious(Context context) {
        prefs(context).edit().remove(KEY_PREVIOUS).apply();
    }

    // -------------------------------------------------------------- storage

    private static boolean valid(VideoItem item) {
        return item != null && item.id != null && item.id.length() == 11;
    }

    private static boolean removeId(List<VideoItem> entries, String id) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (id.equals(entries.get(i).id)) {
                entries.remove(i);
                return true;
            }
        }
        return false;
    }

    private static void save(Context context, List<VideoItem> entries) {
        saveKey(context, KEY, entries);
    }

    private static void saveKey(Context context, String key,
                                List<VideoItem> entries) {
        while (entries.size() > CAP) {
            entries.remove(entries.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (VideoItem entry : entries) {
            sb.append(entry.id).append('\t')
                    .append(clean(entry.title)).append('\t')
                    .append(clean(entry.channel)).append('\t')
                    .append(clean(entry.channelId)).append('\t')
                    .append(clean(entry.meta)).append('\t')
                    .append(clean(entry.duration)).append('\t')
                    .append(clean(entry.channelAvatarUrl)).append('\n');
        }
        prefs(context).edit().putString(key, sb.toString()).apply();
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\t', ' ').replace('\n', ' ');
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
