package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Community data that makes playback nicer, all optional and silent on
 * failure: SponsorBlock segments (skip sponsors/intros/non-music parts),
 * DeArrow branding (community titles and thumbnails instead of
 * clickbait), and Return YouTube Dislike counts.
 *
 * Concepts and endpoints follow the main app's implementations; this is
 * a small hand-written version with plain HttpURLConnection + org.json.
 * Every fetch is async, lightly cached in memory, and answers on the
 * main thread with an empty/null result instead of an error, so callers
 * never need a failure path: no segments, original title/thumbnail, no
 * dislike count.
 *
 * SponsorBlock is asked by a 4-character SHA-256 hash prefix of the
 * video id (the same privacy-preserving lookup the main app uses for
 * non-music segments), so the server cannot tell which video in the
 * bucket is playing. DeArrow and SponsorBlock answer 404 with a usable
 * body (DeArrow's random frame time, "no segments"), which is why this
 * class reads error bodies itself instead of using Http.getBytes.
 */
public final class CommunityApi {

    public static final String PREFS = "lite_prefs";
    public static final String KEY_SPONSORBLOCK = "sponsorblock";
    public static final String KEY_DEARROW = "dearrow";
    public static final String KEY_RYD = "ryd";
    /**
     * Optional per-category SponsorBlock choice, comma-separated
     * category names in lite_prefs (e.g. "sponsor,selfpromo"). Absent
     * means every category; a settings screen can write it without
     * this class changing.
     */
    public static final String KEY_SPONSORBLOCK_CATEGORIES =
            "sponsorblock_categories";

    private static final String SKIP_SEGMENTS_URL =
            "https://sponsor.ajay.app/api/skipSegments";
    private static final String BRANDING_URL =
            "https://sponsor.ajay.app/api/branding";
    private static final String THUMBNAIL_URL =
            "https://dearrow-thumb.ajay.app/api/v1/getThumbnail";
    private static final String RYD_URL =
            "https://returnyoutubedislikeapi.com/Votes";
    private static final String USER_AGENT = "YouGlideTubeLite/0.1 (Android)";

    /** Every category the main app fetches; chapter/highlight are not ranges. */
    public static final String[] CATEGORIES = {
            "sponsor", "intro", "outro", "selfpromo", "interaction",
            "music_offtopic", "filler", "preview", "exclusive_access",
    };
    /** "full" returns whole-video labels (exclusive_access, [0, 0] range). */
    private static final String[] ACTION_TYPES = {"skip", "mute", "full"};

    private static final long SEGMENTS_TTL_MS = 30 * 60 * 1000L;
    private static final long BRANDING_TTL_MS = 60 * 60 * 1000L;
    private static final long COUNTS_TTL_MS = 30 * 60 * 1000L;
    /** Empty/failed answers are cached briefly so grids do not refetch in a loop. */
    private static final long EMPTY_TTL_MS = 5 * 60 * 1000L;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Result on the main thread; empty list / empty branding / null on failure. */
    public interface Callback<T> {
        void onResult(T result);
    }

    private CommunityApi() {
    }

    // ---------------------------------------------------------------- prefs

    /**
     * Feature toggles in lite_prefs. Keys and defaults live in
     * {@link Settings} (sponsorblock on, dearrow off, ryd on); this
     * delegates so there is exactly one source of truth.
     */
    public static boolean enabled(Context context, String key) {
        if (KEY_SPONSORBLOCK.equals(key)) {
            return Settings.sponsorBlockEnabled(context);
        }
        if (KEY_DEARROW.equals(key)) {
            return Settings.deArrowEnabled(context);
        }
        if (KEY_RYD.equals(key)) {
            return Settings.rydEnabled(context);
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(key, true);
    }

    public static void setEnabled(Context context, String key, boolean value) {
        if (KEY_SPONSORBLOCK.equals(key)) {
            Settings.setSponsorBlockEnabled(context, value);
        } else if (KEY_DEARROW.equals(key)) {
            Settings.setDeArrowEnabled(context, value);
        } else if (KEY_RYD.equals(key)) {
            Settings.setRydEnabled(context, value);
        } else {
            SharedPreferences.Editor editor = context
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
            editor.putBoolean(key, value);
            editor.apply();
        }
    }

    // ---------------------------------------------------------------- types

    /** One SponsorBlock segment. Times are milliseconds into the video. */
    public static final class Segment {
        public String category = "";
        public String actionType = "";
        public String uuid = "";
        public long startMs;
        public long endMs;

        /** Human label for a "Skipped sponsor" toast or seek-bar legend. */
        public String label() {
            return labelFor(category);
        }

        /**
         * Whether playback should jump over this segment by default.
         * Filler and previews are often wanted (the main app shows them
         * without skipping); whole-video labels have no range to skip.
         */
        public boolean skippable() {
            return "skip".equals(actionType) && endMs > startMs
                    && !"filler".equals(category)
                    && !"preview".equals(category)
                    && !"exclusive_access".equals(category);
        }
    }

    public static String labelFor(String category) {
        if ("sponsor".equals(category)) {
            return "Sponsor";
        }
        if ("intro".equals(category)) {
            return "Intro";
        }
        if ("outro".equals(category)) {
            return "Outro";
        }
        if ("selfpromo".equals(category)) {
            return "Self promotion";
        }
        if ("interaction".equals(category)) {
            return "Interaction reminder";
        }
        if ("music_offtopic".equals(category)) {
            return "Non-music part";
        }
        if ("filler".equals(category)) {
            return "Filler";
        }
        if ("preview".equals(category)) {
            return "Preview";
        }
        if ("exclusive_access".equals(category)) {
            return "Exclusive access";
        }
        return "Segment";
    }

    /**
     * Skip decision helper for the player's progress tick. Feed it the
     * segments once, then ask on every tick: a non-null answer is the
     * segment to jump over (seek to its endMs).
     *
     * A segment is skipped once per pass: after a skip, landing slightly
     * short of the end does not re-trigger it, and a user who seeks into
     * the middle of an already-skipped segment is left alone. Rewinding
     * to more than a second before the segment re-arms it.
     */
    public static final class Skipper {
        private List<Segment> segments = Collections.emptyList();
        private Segment lastSkipped;
        /** Segment the user deliberately seeked into: never auto-skip. */
        private Segment seekSuppressed;
        private long lastPositionMs = -1;

        public void setSegments(List<Segment> value) {
            segments = value == null
                    ? Collections.<Segment>emptyList()
                    : new ArrayList<Segment>(value);
            Collections.sort(segments, new Comparator<Segment>() {
                @Override
                public int compare(Segment a, Segment b) {
                    return a.startMs < b.startMs ? -1
                            : (a.startMs == b.startMs ? 0 : 1);
                }
            });
            lastSkipped = null;
            seekSuppressed = null;
            lastPositionMs = -1;
        }

        public List<Segment> segments() {
            return segments;
        }

        public void reset() {
            segments = Collections.emptyList();
            lastSkipped = null;
            seekSuppressed = null;
            lastPositionMs = -1;
        }

        /**
         * The user seeked to {@code positionMs} on purpose (scrub,
         * chapter, timestamp, double-tap). If that lands inside a
         * segment they asked to be there, so it is not skipped on
         * this pass; leaving the segment re-arms normal skipping.
         */
        public void noteUserSeek(long positionMs) {
            lastPositionMs = positionMs;
            seekSuppressed = segmentAt(positionMs);
        }

        /** Loop/replay from the start: every segment may skip again. */
        public void rearm() {
            lastSkipped = null;
            seekSuppressed = null;
            lastPositionMs = -1;
        }

        /** The segment covering {@code positionMs}, skippable or not. */
        public Segment segmentAt(long positionMs) {
            for (Segment segment : segments) {
                if (positionMs >= segment.startMs
                        && positionMs < segment.endMs) {
                    return segment;
                }
            }
            return null;
        }

        /** Segment to skip right now, or null to keep playing. */
        public Segment skipSegmentAt(long positionMs) {
            if (seekSuppressed != null
                    && (positionMs < seekSuppressed.startMs
                    || positionMs >= seekSuppressed.endMs)) {
                seekSuppressed = null;
            }
            if (lastPositionMs >= 0
                    && Math.abs(positionMs - lastPositionMs) > 3000) {
                // A jump the tick did not make (seek bar, media
                // session, another surface): landing inside a
                // segment was deliberate, do not skip it this pass.
                Segment landed = segmentAt(positionMs);
                if (landed != null) {
                    seekSuppressed = landed;
                }
            }
            lastPositionMs = positionMs;
            if (lastSkipped != null
                    && positionMs < lastSkipped.startMs - 1000) {
                // Rewound well before it: the next pass skips again.
                lastSkipped = null;
            }
            for (Segment segment : segments) {
                if (!segment.skippable()) {
                    continue;
                }
                if (positionMs >= segment.startMs
                        && positionMs < segment.endMs - 200) {
                    if (segment == lastSkipped
                            || segment == seekSuppressed) {
                        return null;
                    }
                    lastSkipped = segment;
                    return segment;
                }
            }
            return null;
        }

        /** Seek target in ms, or -1 when nothing should be skipped. */
        public long skipTargetMs(long positionMs) {
            Segment segment = skipSegmentAt(positionMs);
            return segment == null ? -1 : segment.endMs;
        }
    }

    /**
     * Resolved DeArrow overrides: non-null fields replace the original
     * title / thumbnail URL; both null means "keep YouTube's version".
     */
    public static final class Branding {
        public static final Branding EMPTY = new Branding(null, null);

        public final String title;
        public final String thumbnailUrl;

        public Branding(String title, String thumbnailUrl) {
            this.title = title;
            this.thumbnailUrl = thumbnailUrl;
        }

        public boolean isEmpty() {
            return title == null && thumbnailUrl == null;
        }
    }

    /** Return YouTube Dislike counts for one video. */
    public static final class Counts {
        public long likes;
        public long dislikes;
        public double rating;
        public long viewCount;
    }

    /** Compact count for display: 999, 1.2K, 3.4M, 1.8B. */
    public static String formatCount(long value) {
        if (value < 1000) {
            return String.valueOf(value);
        }
        String[] units = {"K", "M", "B"};
        double scaled = value;
        int unit = -1;
        while (scaled >= 1000 && unit < units.length - 1) {
            scaled /= 1000;
            unit++;
        }
        if (scaled >= 100) {
            return String.format(Locale.US, "%.0f%s", scaled, units[unit]);
        }
        String text = String.format(Locale.US, "%.1f", scaled);
        if (text.endsWith(".0")) {
            text = text.substring(0, text.length() - 2);
        }
        return text + units[unit];
    }

    // ---------------------------------------------------------------- cache

    private static final class CacheEntry<T> {
        final T value;
        final long expiresAtMs;

        CacheEntry(T value, long ttlMs) {
            this.value = value;
            this.expiresAtMs = System.currentTimeMillis() + ttlMs;
        }
    }

    private static final class Cache<T> {
        private final int capacity;
        private final LinkedHashMap<String, CacheEntry<T>> map;

        Cache(final int capacity) {
            this.capacity = capacity;
            map = new LinkedHashMap<String, CacheEntry<T>>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, CacheEntry<T>> eldest) {
                    return size() > Cache.this.capacity;
                }
            };
        }

        synchronized T get(String key) {
            CacheEntry<T> entry = map.get(key);
            if (entry == null) {
                return null;
            }
            if (System.currentTimeMillis() > entry.expiresAtMs) {
                map.remove(key);
                return null;
            }
            return entry.value;
        }

        synchronized void put(String key, T value, long ttlMs) {
            map.put(key, new CacheEntry<T>(value, ttlMs));
        }
    }

    private static final Cache<List<Segment>> SEGMENT_CACHE =
            new Cache<List<Segment>>(64);
    private static final Cache<Branding> BRANDING_CACHE =
            new Cache<Branding>(500);
    private static final Cache<Counts> COUNTS_CACHE =
            new Cache<Counts>(128);
    /** Branding asks in flight, so a grid of cards shares one request each. */
    private static final Map<String, List<Callback<Branding>>> BRANDING_WAITING =
            new LinkedHashMap<String, List<Callback<Branding>>>();

    // ------------------------------------------------------------ SponsorBlock

    /**
     * Categories the user wants fetched: the
     * {@link #KEY_SPONSORBLOCK_CATEGORIES} setting when present (only
     * known category names survive), otherwise every category.
     */
    public static String[] enabledCategories(Context context) {
        if (context == null) {
            return CATEGORIES;
        }
        String raw = context.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE)
                .getString(KEY_SPONSORBLOCK_CATEGORIES, null);
        if (raw == null) {
            // Never chosen: every category (the pre-setting default).
            return CATEGORIES;
        }
        if (raw.trim().isEmpty() || "none".equals(raw.trim())) {
            // Explicitly all off. This used to fall back to every
            // category, so turning all categories off skipped more,
            // not less.
            return new String[0];
        }
        List<String> chosen = new ArrayList<String>();
        for (String part : raw.split(",")) {
            String name = part.trim();
            for (String known : CATEGORIES) {
                if (known.equals(name) && !chosen.contains(name)) {
                    chosen.add(name);
                }
            }
        }
        return chosen.toArray(new String[0]);
    }

    /**
     * Writes the per-category choice a settings screen picked.
     * Null restores the never-chosen default (every category); an
     * empty list means all categories off. Unknown names are dropped.
     */
    public static void setEnabledCategories(Context context,
            java.util.Collection<String> categories) {
        if (context == null) {
            return;
        }
        SharedPreferences.Editor editor = context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (categories == null) {
            editor.remove(KEY_SPONSORBLOCK_CATEGORIES);
        } else {
            StringBuilder raw = new StringBuilder();
            for (String known : CATEGORIES) {
                if (categories.contains(known)) {
                    if (raw.length() > 0) {
                        raw.append(',');
                    }
                    raw.append(known);
                }
            }
            editor.putString(KEY_SPONSORBLOCK_CATEGORIES,
                    raw.length() == 0 ? "none" : raw.toString());
        }
        editor.apply();
    }

    public static boolean categoryEnabled(Context context,
            String category) {
        for (String known : enabledCategories(context)) {
            if (known.equals(category)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drops segments whose category the user turned off. Applied at
     * consumption time too, so segments fetched before a settings
     * change stop skipping/muting immediately.
     */
    public static List<Segment> filterSegments(Context context,
            List<Segment> segments) {
        if (segments == null || segments.isEmpty() || context == null) {
            return segments == null
                    ? Collections.<Segment>emptyList() : segments;
        }
        String[] enabled = enabledCategories(context);
        if (enabled.length == CATEGORIES.length) {
            return segments;
        }
        List<Segment> kept = new ArrayList<Segment>();
        for (Segment segment : segments) {
            for (String category : enabled) {
                if (category.equals(segment.category)) {
                    kept.add(segment);
                    break;
                }
            }
        }
        return kept;
    }

    /** Segments for a video (empty list when none or on any failure). */
    public static void fetchSegments(final String videoId,
                                     final Callback<List<Segment>> cb) {
        fetchSegments(null, videoId, cb);
    }

    /**
     * As above, honouring the per-category setting. The cache key
     * carries the category choice so changing it never serves the
     * previous choice's segments.
     */
    public static void fetchSegments(Context context,
                                     final String videoId,
                                     final Callback<List<Segment>> cb) {
        final String[] categories = enabledCategories(context);
        if (categories.length == 0) {
            deliver(cb, Collections.<Segment>emptyList());
            return;
        }
        final String cacheKey = videoId + "|"
                + jsonArray(categories);
        if (videoId == null || videoId.isEmpty()) {
            deliver(cb, Collections.<Segment>emptyList());
            return;
        }
        List<Segment> cached = SEGMENT_CACHE.get(cacheKey);
        if (cached != null) {
            deliver(cb, cached);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                List<Segment> result = Collections.emptyList();
                try {
                    String url = SKIP_SEGMENTS_URL + "/" + hashPrefix(videoId)
                            + "?categories=" + encode(jsonArray(categories))
                            + "&actionTypes=" + encode(jsonArray(ACTION_TYPES));
                    Response response = get(url);
                    if (response.code == 200) {
                        result = parseSegments(response.body, videoId);
                        SEGMENT_CACHE.put(cacheKey, result,
                                result.isEmpty() ? EMPTY_TTL_MS : SEGMENTS_TTL_MS);
                    } else if (response.code == 404) {
                        // No segments in this hash bucket at all.
                        SEGMENT_CACHE.put(cacheKey, result, EMPTY_TTL_MS);
                    } else {
                        Diagnostics.log("SponsorBlock HTTP " + response.code
                                + " for " + videoId);
                    }
                } catch (Exception e) {
                    Diagnostics.log("SponsorBlock failed for " + videoId
                            + ": " + e.getMessage());
                }
                deliver(cb, result);
            }
        });
    }

    /** What a previous fetch already answered, or null. For first frames. */
    public static List<Segment> cachedSegments(String videoId) {
        return cachedSegments(null, videoId);
    }

    /** As above, keyed by the user's current category choice. */
    public static List<Segment> cachedSegments(Context context,
            String videoId) {
        if (videoId == null) {
            return null;
        }
        String[] categories = enabledCategories(context);
        if (categories.length == 0) {
            return Collections.emptyList();
        }
        return SEGMENT_CACHE.get(videoId + "|"
                + jsonArray(categories));
    }

    /** Parses the hashed-bucket answer down to one video's segments. */
    public static List<Segment> parseSegments(String body, String videoId) {
        List<Segment> result = new ArrayList<Segment>();
        try {
            JSONArray bucket = new JSONArray(body);
            for (int i = 0; i < bucket.length(); i++) {
                JSONObject video = bucket.optJSONObject(i);
                if (video == null
                        || !videoId.equals(video.optString("videoID"))) {
                    continue;
                }
                JSONArray segments = video.optJSONArray("segments");
                if (segments == null) {
                    break;
                }
                for (int j = 0; j < segments.length(); j++) {
                    JSONObject item = segments.optJSONObject(j);
                    JSONArray range = item == null
                            ? null : item.optJSONArray("segment");
                    if (range == null || range.length() < 2) {
                        continue;
                    }
                    Segment segment = new Segment();
                    segment.category = item.optString("category");
                    segment.actionType = item.optString("actionType");
                    segment.uuid = item.optString("UUID");
                    segment.startMs = Math.round(range.optDouble(0) * 1000);
                    segment.endMs = Math.round(range.optDouble(1) * 1000);
                    if (segment.endMs >= segment.startMs) {
                        result.add(segment);
                    }
                }
                break;
            }
        } catch (Exception ignored) {
            // Unreadable answer counts as no segments.
        }
        Collections.sort(result, new Comparator<Segment>() {
            @Override
            public int compare(Segment a, Segment b) {
                return a.startMs < b.startMs ? -1
                        : (a.startMs == b.startMs ? 0 : 1);
            }
        });
        return result;
    }

    // ---------------------------------------------------------------- DeArrow

    /**
     * Branding for a video. {@code fallbackDurationSec} (0 if unknown)
     * is only used for the random-frame thumbnail when the server does
     * not know the duration itself.
     */
    public static void fetchBranding(final String videoId,
                                     final int fallbackDurationSec,
                                     final Callback<Branding> cb) {
        if (videoId == null || videoId.isEmpty()) {
            deliver(cb, Branding.EMPTY);
            return;
        }
        Branding cached = BRANDING_CACHE.get(videoId);
        if (cached != null) {
            deliver(cb, cached);
            return;
        }
        synchronized (BRANDING_WAITING) {
            List<Callback<Branding>> waiting = BRANDING_WAITING.get(videoId);
            if (waiting != null) {
                waiting.add(cb);
                return;
            }
            waiting = new ArrayList<Callback<Branding>>();
            waiting.add(cb);
            BRANDING_WAITING.put(videoId, waiting);
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Branding result = Branding.EMPTY;
                boolean answered = false;
                try {
                    Response response = get(BRANDING_URL
                            + "?videoID=" + encode(videoId));
                    // 404 still carries the random frame time; parse both.
                    if (response.code == 200 || response.code == 404) {
                        result = parseBranding(response.body, videoId,
                                fallbackDurationSec);
                        answered = true;
                    }
                } catch (Exception ignored) {
                    // Silent: cards keep the original title/thumbnail.
                }
                BRANDING_CACHE.put(videoId, result,
                        answered && !result.isEmpty()
                                ? BRANDING_TTL_MS : EMPTY_TTL_MS);
                List<Callback<Branding>> waiting;
                synchronized (BRANDING_WAITING) {
                    waiting = BRANDING_WAITING.remove(videoId);
                }
                if (waiting != null) {
                    for (Callback<Branding> waiter : waiting) {
                        deliver(waiter, result);
                    }
                }
            }
        });
    }

    /** What a previous fetch already answered, or null. For first frames. */
    public static Branding cachedBranding(String videoId) {
        return videoId == null ? null : BRANDING_CACHE.get(videoId);
    }

    /**
     * Turns a branding answer into overrides, the way the main app does:
     * the server's first usable submission wins, a winning "original"
     * keeps YouTube's version, and a video with no thumbnail submission
     * shows the frame at the server's random time for it, so every
     * DeArrow user sees the same one.
     */
    public static Branding parseBranding(String body, String videoId,
                                         int fallbackDurationSec) {
        try {
            JSONObject root = new JSONObject(body);
            String title = null;
            JSONArray titles = root.optJSONArray("titles");
            if (titles != null) {
                for (int i = 0; i < titles.length(); i++) {
                    JSONObject item = titles.optJSONObject(i);
                    if (item == null
                            || !(item.optBoolean("locked")
                            || item.optInt("votes") >= 0)) {
                        continue;
                    }
                    if (!item.optBoolean("original")) {
                        String cleaned =
                                stripCaseMarkers(item.optString("title")).trim();
                        if (!cleaned.isEmpty()) {
                            title = cleaned;
                        }
                    }
                    break;
                }
            }
            String thumbnailUrl = null;
            JSONObject thumbnail = null;
            JSONArray thumbnails = root.optJSONArray("thumbnails");
            if (thumbnails != null) {
                for (int i = 0; i < thumbnails.length(); i++) {
                    JSONObject item = thumbnails.optJSONObject(i);
                    if (item != null && (item.optBoolean("locked")
                            || item.optInt("votes") >= 0)) {
                        thumbnail = item;
                        break;
                    }
                }
            }
            if (thumbnail != null) {
                if (!thumbnail.optBoolean("original")
                        && thumbnail.has("timestamp")
                        && !thumbnail.isNull("timestamp")) {
                    thumbnailUrl = frameUrl(videoId,
                            thumbnail.optDouble("timestamp"));
                }
            } else if (root.has("randomTime") && !root.isNull("randomTime")) {
                double duration = root.optDouble("videoDuration", 0);
                if (duration <= 0) {
                    duration = fallbackDurationSec;
                }
                if (duration > 0) {
                    thumbnailUrl = frameUrl(videoId,
                            root.optDouble("randomTime") * duration);
                }
            }
            if (title == null && thumbnailUrl == null) {
                return Branding.EMPTY;
            }
            return new Branding(title, thumbnailUrl);
        } catch (Exception e) {
            return Branding.EMPTY;
        }
    }

    /** DeArrow frame thumbnail at a time in seconds. */
    public static String frameUrl(String videoId, double timeSeconds) {
        return THUMBNAIL_URL + "?videoID=" + encode(videoId)
                + "&time=" + String.format(Locale.US, "%.3f", timeSeconds);
    }

    /**
     * DeArrow submitters prefix a word with ">" to keep its casing when
     * titles are auto-formatted; the marker is never part of the title.
     */
    static String stripCaseMarkers(String title) {
        StringBuilder out = new StringBuilder(title.length());
        boolean atWordStart = true;
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            boolean marker = c == '>' && atWordStart
                    && i + 1 < title.length()
                    && !Character.isWhitespace(title.charAt(i + 1));
            if (!marker) {
                out.append(c);
            }
            atWordStart = Character.isWhitespace(c);
        }
        return out.toString();
    }

    // ------------------------------------------------- Return YouTube Dislike

    /** Like/dislike counts for a video (null on any failure). */
    public static void fetchCounts(final String videoId,
                                   final Callback<Counts> cb) {
        if (videoId == null || videoId.isEmpty()) {
            deliver(cb, null);
            return;
        }
        Counts cached = COUNTS_CACHE.get(videoId);
        if (cached != null) {
            deliver(cb, cached);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Counts result = null;
                try {
                    Response response = get(RYD_URL
                            + "?videoId=" + encode(videoId));
                    if (response.code == 200) {
                        result = parseCounts(response.body);
                        if (result != null) {
                            COUNTS_CACHE.put(videoId, result, COUNTS_TTL_MS);
                        }
                    } else {
                        Diagnostics.log("Dislike counts HTTP " + response.code
                                + " for " + videoId);
                    }
                } catch (Exception e) {
                    Diagnostics.log("Dislike counts failed for " + videoId
                            + ": " + e.getMessage());
                }
                deliver(cb, result);
            }
        });
    }

    /** What a previous fetch already answered, or null. */
    public static Counts cachedCounts(String videoId) {
        return videoId == null ? null : COUNTS_CACHE.get(videoId);
    }

    public static Counts parseCounts(String body) {
        try {
            JSONObject root = new JSONObject(body);
            if (root.optBoolean("deleted")) {
                return null;
            }
            Counts counts = new Counts();
            counts.likes = root.optLong("likes");
            counts.dislikes = root.optLong("dislikes");
            counts.rating = root.optDouble("rating");
            counts.viewCount = root.optLong("viewCount");
            return counts;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------- http

    private static final class Response {
        int code;
        String body = "";
    }

    /**
     * GET that keeps the body on HTTP errors: DeArrow's 404 carries the
     * random frame time and SponsorBlock's 404 means "no segments", so
     * Http.getBytes (which throws the body away) cannot be used here.
     */
    private static Response get(String url) throws Exception {
        HttpURLConnection conn =
                (HttpURLConnection) new URL(url).openConnection(Settings.proxy());
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        try {
            Response response = new Response();
            response.code = conn.getResponseCode();
            InputStream in = response.code >= 400
                    ? conn.getErrorStream() : conn.getInputStream();
            if (in != null) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 4 * 1024 * 1024) {
                        break;
                    }
                }
                in.close();
                response.body =
                        new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return response;
        } finally {
            conn.disconnect();
        }
    }

    private static <T> void deliver(final Callback<T> cb, final T result) {
        if (cb == null) {
            return;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    /** First 4 hex chars of the video id's SHA-256 (SponsorBlock bucket). */
    static String hashPrefix(String videoId) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(videoId.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(4);
        for (int i = 0; i < 2; i++) {
            hex.append(String.format(Locale.US, "%02x", digest[i]));
        }
        return hex.toString();
    }

    private static String jsonArray(String[] values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append('"').append(values[i]).append('"');
        }
        return out.append(']').toString();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value;
        }
    }
}
