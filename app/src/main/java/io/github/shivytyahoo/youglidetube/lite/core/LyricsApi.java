package io.github.shivytyahoo.youglidetube.lite.core;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Synced lyrics from LRCLIB (https://lrclib.net), the same provider and
 * lookup order the main app uses: exact get by artist + title +
 * duration, then search picking the closest-duration synced result,
 * then looser searches. Video titles are cleaned first ("(Official
 * Video)", "[Lyrics]", "Artist - Title", "Channel - Topic") because
 * LRCLIB is keyed by song, not by video.
 *
 * Async, lightly cached, silent on failure: the callback gets null and
 * the UI shows "No lyrics found". Plain (unsynced) lyrics are returned
 * as untimed lines when no synced version exists.
 */
public final class LyricsApi {

    private static final String API = "https://lrclib.net/api/";
    /** LRCLIB asks clients to identify themselves in the User-Agent. */
    private static final String USER_AGENT =
            "YouGlideTubeLite/0.1 (Android; https://github.com/shivytyahoo)";
    private static final long CACHE_TTL_MS = 60 * 60 * 1000L;
    private static final int MAX_LINES = 600;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Result on the main thread; null when no lyrics were found. */
    public interface Callback {
        void onResult(Lyrics lyrics);
    }

    /** One lyric line. timeMs is -1 for plain (unsynced) lyrics. */
    public static final class Line {
        public long timeMs;
        public String text = "";

        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text == null ? "" : text;
        }
    }

    /** Lyrics for one song: timed lines when synced, plain lines otherwise. */
    public static final class Lyrics {
        public final List<Line> lines = new ArrayList<Line>();
        public boolean synced;
        public boolean instrumental;
        public String trackName = "";
        public String artistName = "";
        public String source = "LRCLIB";
        /** Caller generation this result was fetched for, or -1. */
        public int generation = -1;

        public boolean isEmpty() {
            return lines.isEmpty() && !instrumental;
        }

        /** Index of the line being sung at {@code positionMs}, or -1. */
        public int indexAt(long positionMs) {
            if (!synced || lines.isEmpty()) {
                return -1;
            }
            int low = 0;
            int high = lines.size() - 1;
            int found = -1;
            while (low <= high) {
                int mid = (low + high) / 2;
                if (lines.get(mid).timeMs <= positionMs) {
                    found = mid;
                    low = mid + 1;
                } else {
                    high = mid - 1;
                }
            }
            return found;
        }
    }

    private LyricsApi() {
    }

    // ------------------------------------------------------------------ cache

    private static final class CacheEntry {
        final Lyrics lyrics;
        final long expiresAtMs;

        CacheEntry(Lyrics lyrics) {
            this.lyrics = lyrics;
            this.expiresAtMs = System.currentTimeMillis() + CACHE_TTL_MS;
        }
    }

    private static final Map<String, CacheEntry> CACHE =
            new LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, CacheEntry> eldest) {
                    return size() > 64;
                }
            };

    // -------------------------------------------------------------------- api

    /**
     * Lyrics for a playing video. {@code videoTitle} and
     * {@code channelName} are the raw YouTube values; artist/title are
     * derived from them. {@code durationSec} may be 0 if unknown.
     */
    public static void fetch(String videoTitle, String channelName,
                             int durationSec, Callback cb) {
        fetch(videoTitle, channelName, durationSec, -1, cb);
    }

    /**
     * As {@link #fetch(String, String, int, Callback)}, tagged with the
     * caller's play generation so a late result for a skipped song can
     * be dropped by generation alone (the tag rides on the result).
     */
    public static void fetch(final String videoTitle,
                             final String channelName,
                             final int durationSec,
                             final int generation,
                             final Callback cb) {
        final String[] artistTitle = artistAndTitle(videoTitle, channelName);
        final String artist = artistTitle[0];
        final String title = artistTitle[1];
        if (title.isEmpty()) {
            deliver(cb, null);
            return;
        }
        final String key = (artist + "|" + title + "|" + durationSec)
                .toLowerCase(Locale.US);
        synchronized (CACHE) {
            CacheEntry entry = CACHE.get(key);
            if (entry != null
                    && System.currentTimeMillis() <= entry.expiresAtMs) {
                entry.lyrics.generation = generation;
                deliver(cb, entry.lyrics);
                return;
            }
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Lyrics lyrics = null;
                try {
                    JSONObject hit = tryGet(artist, title, durationSec);
                    if (hit == null) {
                        hit = trySearch(artist, title, durationSec);
                    }
                    if (hit == null && !artist.isEmpty()) {
                        // Title alone sometimes matches where artist+title
                        // does not (featured artists, transliteration).
                        hit = trySearch("", title, durationSec);
                    }
                    if (hit != null) {
                        lyrics = toLyrics(hit);
                    }
                } catch (Exception e) {
                    Diagnostics.log("Lyrics failed for \"" + title
                            + "\": " + e.getMessage());
                }
                if (lyrics != null && lyrics.isEmpty()) {
                    lyrics = null;
                }
                // Failures are never cached: a network blip or a
                // not-yet-indexed song must be retried next play,
                // not remembered as "no lyrics" for an hour.
                if (lyrics != null) {
                    lyrics.generation = generation;
                    synchronized (CACHE) {
                        CACHE.put(key, new CacheEntry(lyrics));
                    }
                }
                deliver(cb, lyrics);
            }
        });
    }

    private static JSONObject tryGet(String artist, String title,
                                     int durationSec) {
        if (artist.isEmpty() || title.isEmpty()) {
            return null;
        }
        String url = API + "get?artist_name=" + encode(artist)
                + "&track_name=" + encode(title);
        if (durationSec > 0) {
            url += "&duration=" + durationSec;
        }
        try {
            String body = new String(Http.getBytes(url, USER_AGENT),
                    StandardCharsets.UTF_8);
            JSONObject hit = new JSONObject(body);
            // Even an exact-get hit must prove it is this song: title +
            // artist + duration + script are verified before accepting.
            return hasLyrics(hit) && score(hit, artist, title, durationSec) >= 55
                    ? hit : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject trySearch(String artist, String title,
                                        int durationSec) {
        String query = artist.isEmpty() ? title : artist + " " + title;
        if (query.trim().isEmpty()) {
            return null;
        }
        try {
            String body = new String(Http.getBytes(
                    API + "search?q=" + encode(query), USER_AGENT),
                    StandardCharsets.UTF_8);
            JSONArray results = new JSONArray(body);
            JSONObject best = null;
            int bestScore = -1;
            for (int i = 0; i < results.length(); i++) {
                JSONObject hit = results.optJSONObject(i);
                if (hit == null || !hasLyrics(hit)) {
                    continue;
                }
                int score = score(hit, artist, title, durationSec);
                if (!hit.optString("syncedLyrics").isEmpty()) {
                    score += 6;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = hit;
                }
            }
            // No confident match -> no lyrics. Wrong lyrics (e.g. a
            // Japanese song for a Hindi title) are worse than none.
            return bestScore >= 55 ? best : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Match confidence 0..100 for a candidate against the requested
     * song: title similarity dominates, then artist, then duration.
     * A script mismatch (Japanese/Korean/Cyrillic/CJK lyrics for a
     * Latin/Devanagari song title, or the reverse) rejects outright.
     * Hindi songs prefer Devanagari or Latin (romanised) lyrics.
     */
    static int score(JSONObject hit, String artist, String title,
                     int durationSec) {
        String hitTitle = hit.optString("trackName");
        String hitArtist = hit.optString("artistName");
        String lyricsText = hit.optString("syncedLyrics");
        if (lyricsText.isEmpty()) {
            lyricsText = hit.optString("plainLyrics");
        }
        if (scriptMismatch(title + " " + artist, lyricsText)) {
            return -1;
        }
        int score = 0;
        score += (int) Math.round(55 * similarity(title, hitTitle));
        if (!artist.isEmpty()) {
            score += (int) Math.round(25 * similarity(artist, hitArtist));
        } else {
            score += 10;
        }
        double hitDuration = hit.optDouble("duration", 0);
        if (durationSec > 0 && hitDuration > 0) {
            double diff = Math.abs(hitDuration - durationSec);
            if (diff <= 3) {
                score += 20;
            } else if (diff <= 8) {
                score += 14;
            } else if (diff <= 15) {
                score += 7;
            } else if (diff > 45) {
                score -= 25;
            }
        } else {
            score += 6;
        }
        if (isDevanagari(lyricsText) || isMostlyLatin(lyricsText)) {
            score += 4;
        }
        return score;
    }

    /** Token-set similarity of two names, 0..1, case/punct-insensitive. */
    static double similarity(String a, String b) {
        java.util.Set<String> left = tokens(a);
        java.util.Set<String> right = tokens(b);
        if (left.isEmpty() || right.isEmpty()) {
            return 0;
        }
        int common = 0;
        for (String token : left) {
            if (right.contains(token)) {
                common++;
            }
        }
        if (common == 0) {
            // One name containing the other still counts a little.
            String na = normalize(a);
            String nb = normalize(b);
            return (!na.isEmpty() && (nb.contains(na) || na.contains(nb)))
                    ? 0.6 : 0;
        }
        return (double) common / Math.max(left.size(), right.size());
    }

    private static java.util.Set<String> tokens(String value) {
        java.util.Set<String> out = new java.util.HashSet<String>();
        for (String token : normalize(value).split(" ")) {
            if (token.length() > 1) {
                out.add(token);
            }
        }
        return out;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.US)
                .replaceAll("[^\\p{L}\\p{N} ]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private static boolean scriptMismatch(String query, String lyrics) {
        int queryScript = dominantForeignScript(query);
        int lyricsScript = dominantForeignScript(lyrics);
        // Foreign script in lyrics that the song title does not use.
        return lyricsScript != 0 && lyricsScript != queryScript;
    }

    /** 0 = Latin/Devanagari/none, else a foreign script bucket id. */
    private static int dominantForeignScript(String text) {
        if (text == null) {
            return 0;
        }
        int kana = 0;
        int hangul = 0;
        int cyrillic = 0;
        int cjk = 0;
        int letters = 0;
        int limit = Math.min(text.length(), 4000);
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) {
                continue;
            }
            letters++;
            if ((c >= 0x3040 && c <= 0x30FF)) {
                kana++;
            } else if (c >= 0xAC00 && c <= 0xD7AF) {
                hangul++;
            } else if (c >= 0x0400 && c <= 0x04FF) {
                cyrillic++;
            } else if (c >= 0x4E00 && c <= 0x9FFF) {
                cjk++;
            }
        }
        if (letters == 0) {
            return 0;
        }
        int threshold = Math.max(8, letters / 10);
        if (kana > threshold) return 1;
        if (hangul > threshold) return 2;
        if (cyrillic > threshold) return 3;
        if (cjk > threshold) return 4;
        return 0;
    }

    private static boolean isDevanagari(String text) {
        if (text == null) {
            return false;
        }
        int count = 0;
        int limit = Math.min(text.length(), 2000);
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c >= 0x0900 && c <= 0x097F && ++count > 20) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMostlyLatin(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int latin = 0;
        int letters = 0;
        int limit = Math.min(text.length(), 2000);
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) {
                letters++;
                if (c < 0x0250) {
                    latin++;
                }
            }
        }
        return letters > 0 && latin * 10 >= letters * 8;
    }

    private static boolean hasLyrics(JSONObject hit) {
        return hit.optBoolean("instrumental")
                || !hit.optString("syncedLyrics").isEmpty()
                || !hit.optString("plainLyrics").isEmpty();
    }

    private static Lyrics toLyrics(JSONObject hit) {
        Lyrics lyrics = new Lyrics();
        lyrics.trackName = hit.optString("trackName");
        lyrics.artistName = hit.optString("artistName");
        lyrics.instrumental = hit.optBoolean("instrumental");
        String synced = hit.optString("syncedLyrics");
        if (!synced.isEmpty()) {
            lyrics.lines.addAll(parseLrc(synced));
            lyrics.synced = !lyrics.lines.isEmpty();
        }
        if (lyrics.lines.isEmpty()) {
            String plain = hit.optString("plainLyrics");
            if (!plain.isEmpty()) {
                for (String raw : plain.split("\n")) {
                    String text = raw.trim();
                    if (lyrics.lines.size() >= MAX_LINES) {
                        break;
                    }
                    lyrics.lines.add(new Line(-1, text));
                }
                lyrics.synced = false;
            }
        }
        return lyrics;
    }

    // -------------------------------------------------------------- LRC parse

    private static final Pattern TIME_TAG =
            Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET_TAG =
            Pattern.compile("\\[offset:\\s*([+-]?\\d+)\\s*\\]",
                    Pattern.CASE_INSENSITIVE);

    /**
     * Parses LRC text into timed lines, sorted by time. Handles
     * [mm:ss], [mm:ss.xx], several time tags on one line (repeated
     * chorus), an [offset:] shift, and ignores metadata tags.
     */
    public static List<Line> parseLrc(String lrc) {
        List<Line> lines = new ArrayList<Line>();
        if (lrc == null) {
            return lines;
        }
        long offsetMs = 0;
        Matcher offset = OFFSET_TAG.matcher(lrc);
        if (offset.find()) {
            try {
                // Positive offset means lyrics appear sooner.
                offsetMs = -Long.parseLong(offset.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        for (String raw : lrc.split("\n")) {
            String row = raw.trim();
            Matcher matcher = TIME_TAG.matcher(row);
            List<Long> times = new ArrayList<Long>();
            int textStart = 0;
            while (matcher.find()) {
                if (matcher.start() > textStart
                        && !row.substring(textStart, matcher.start())
                        .trim().isEmpty()) {
                    break;
                }
                long minutes = Long.parseLong(matcher.group(1));
                long seconds = Long.parseLong(matcher.group(2));
                long fractionMs = 0;
                String fraction = matcher.group(3);
                if (fraction != null) {
                    fractionMs = Long.parseLong(fraction);
                    if (fraction.length() == 1) {
                        fractionMs *= 100;
                    } else if (fraction.length() == 2) {
                        fractionMs *= 10;
                    }
                }
                times.add(Math.max(0,
                        (minutes * 60 + seconds) * 1000 + fractionMs
                                + offsetMs));
                textStart = matcher.end();
            }
            if (times.isEmpty()) {
                continue;
            }
            String text = row.substring(textStart).trim();
            for (Long time : times) {
                if (lines.size() >= MAX_LINES) {
                    break;
                }
                lines.add(new Line(time, text));
            }
        }
        Collections.sort(lines, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return a.timeMs < b.timeMs ? -1
                        : (a.timeMs == b.timeMs ? 0 : 1);
            }
        });
        return lines;
    }

    // ----------------------------------------------------------- title cleanup

    /**
     * Derives {artist, title} from a video title and channel name:
     * "Artist - Song (Official Video)" on any channel, "Song" on an
     * "Artist - Topic" channel, or the channel as the artist otherwise.
     */
    public static String[] artistAndTitle(String videoTitle,
                                          String channelName) {
        String title = videoTitle == null ? "" : videoTitle.trim();
        String channel = channelName == null ? "" : channelName.trim();
        String artist = "";
        if (channel.toLowerCase(Locale.US).endsWith(" - topic")) {
            artist = channel.substring(0, channel.length() - 8).trim();
        } else {
            int dash = title.indexOf(" - ");
            if (dash > 0) {
                artist = title.substring(0, dash).trim();
                title = title.substring(dash + 3).trim();
            } else if (!channel.isEmpty()) {
                artist = channel;
            }
        }
        return new String[]{cleanArtist(artist), cleanTitle(title)};
    }

    private static final Pattern BRACKETED = Pattern.compile(
            "[\\(\\[][^\\(\\)\\[\\]]*[\\)\\]]");
    private static final String[] NOISE_WORDS = {
            "official", "video", "audio", "lyrics", "lyric", "visualizer",
            "music video", "hd", "4k", "8k", "remaster", "remastered",
            "full song", "full video", "feat", "ft.", "featuring",
            "explicit", "clean version", "radio edit", "mv",
    };

    /** Strips "(Official Video)", "[Lyrics]", "| HD" style decorations. */
    public static String cleanTitle(String title) {
        String cleaned = title == null ? "" : title;
        Matcher matcher = BRACKETED.matcher(cleaned);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String inside = matcher.group().toLowerCase(Locale.US);
            boolean noise = false;
            for (String word : NOISE_WORDS) {
                if (inside.contains(word)) {
                    noise = true;
                    break;
                }
            }
            matcher.appendReplacement(out,
                    noise ? "" : Matcher.quoteReplacement(matcher.group()));
        }
        matcher.appendTail(out);
        cleaned = out.toString();
        int pipe = cleaned.indexOf('|');
        if (pipe > 0) {
            cleaned = cleaned.substring(0, pipe);
        }
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        while (cleaned.endsWith("-") || cleaned.endsWith("–")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return cleaned;
    }

    private static String cleanArtist(String artist) {
        String cleaned = artist == null ? "" : artist.trim();
        String lower = cleaned.toLowerCase(Locale.US);
        if (lower.endsWith("vevo")) {
            cleaned = cleaned.substring(0, cleaned.length() - 4).trim();
        }
        if (lower.endsWith(" official")) {
            cleaned = cleaned.substring(0, cleaned.length() - 9).trim();
        }
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    // ------------------------------------------------------------------- misc

    private static void deliver(final Callback cb, final Lyrics lyrics) {
        if (cb == null) {
            return;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(lyrics);
            }
        });
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value;
        }
    }
}
