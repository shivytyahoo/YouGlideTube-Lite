package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SponsorBlock write side + per-category choices (parity #76).
 * Segment fetching/skipping already lives in CommunityApi /
 * PlaybackService; this class owns the category list the settings
 * UI toggles (written to the exact pref CommunityApi reads, so a
 * toggle takes effect on the next fetch with no other wiring) and
 * the submit/vote posts the watch screen can call with the current
 * position. No account is needed: SponsorBlock identifies submitters
 * by a locally minted user id, kept in lite_prefs.
 */
public final class SponsorBlockApi {

    public interface Callback<T> {
        void onResult(T result);

        void onError(String message);
    }

    /** Category ids in display order; labels via {@link #labelFor}. */
    public static final String[] CATEGORIES = {
            "sponsor", "selfpromo", "interaction", "intro", "outro",
            "preview", "music_offtopic", "filler", "exclusive_access",
    };

    private static final String API = "https://sponsor.ajay.app/api";
    private static final String PREFS = "lite_prefs";
    private static final String KEY_USER_ID = "sponsorblock_user_id";
    private static final ExecutorService POOL =
            Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private SponsorBlockApi() {
    }

    public static String labelFor(String category) {
        return CommunityApi.labelFor(category);
    }

    public static boolean isKnownCategory(String category) {
        for (String known : CATEGORIES) {
            if (known.equals(category)) {
                return true;
            }
        }
        return false;
    }

    /** Categories currently fetched/skipped (all when never chosen). */
    public static List<String> enabledCategories(Context context) {
        List<String> out = new ArrayList<String>();
        for (String category : CommunityApi.enabledCategories(context)) {
            out.add(category);
        }
        return out;
    }

    public static boolean categoryEnabled(Context context, String category) {
        return enabledCategories(context).contains(category);
    }

    /**
     * Toggle one category. Turning the last one off is refused by
     * keeping it on: an empty choice means "all" to the fetcher, so
     * silently re-enabling everything would be a lie. Use the master
     * SponsorBlock switch to turn skipping off entirely.
     */
    public static boolean setCategoryEnabled(Context context,
                                             String category, boolean on) {
        if (!isKnownCategory(category)) {
            return false;
        }
        List<String> chosen = enabledCategories(context);
        if (on && !chosen.contains(category)) {
            chosen.add(category);
        } else if (!on) {
            if (chosen.size() <= 1) {
                return false;
            }
            chosen.remove(category);
        }
        StringBuilder raw = new StringBuilder();
        for (String name : CATEGORIES) {
            if (chosen.contains(name)) {
                if (raw.length() > 0) {
                    raw.append(',');
                }
                raw.append(name);
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(CommunityApi.KEY_SPONSORBLOCK_CATEGORIES,
                        raw.toString())
                .apply();
        return true;
    }

    /** Stable anonymous submitter id, minted once. */
    public static String userId(Context context) {
        String id = context.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE).getString(KEY_USER_ID, null);
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "");
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_USER_ID, id).apply();
        }
        return id;
    }

    /**
     * Submit one skip segment. Times are milliseconds into the video;
     * videoDurationMs (0 if unknown) helps the server sanity-check.
     * Result is the server-assigned segment UUID when it returns one.
     */
    public static void submitSegment(final Context context,
                                     final String videoId,
                                     final long startMs, final long endMs,
                                     final String category,
                                     final long videoDurationMs,
                                     final Callback<String> cb) {
        if (videoId == null || videoId.length() != 11) {
            deliverError(cb, "This video cannot take a segment.");
            return;
        }
        if (!isKnownCategory(category)
                || "exclusive_access".equals(category)) {
            deliverError(cb, "Pick a segment category first.");
            return;
        }
        if (startMs < 0 || endMs <= startMs) {
            deliverError(cb, "Segment end must be after its start.");
            return;
        }
        final Context app = context.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject segment = new JSONObject();
                    JSONArray range = new JSONArray();
                    range.put(startMs / 1000.0);
                    range.put(endMs / 1000.0);
                    segment.put("segment", range);
                    segment.put("category", category);
                    segment.put("actionType", "skip");
                    JSONObject body = new JSONObject();
                    body.put("videoID", videoId);
                    body.put("userID", userId(app));
                    body.put("userAgent", "YouGlideTubeLite");
                    body.put("segments", new JSONArray().put(segment));
                    if (videoDurationMs > 0) {
                        body.put("videoDuration", videoDurationMs / 1000.0);
                    }
                    String reply = postJson(API + "/skipSegments", body);
                    String uuid = "";
                    try {
                        JSONArray parsed = new JSONArray(reply);
                        if (parsed.length() > 0) {
                            uuid = parsed.getJSONObject(0)
                                    .optString("UUID");
                        }
                    } catch (Exception ignored) {
                        // 200 with an unreadable body still submitted.
                    }
                    Diagnostics.log("SponsorBlock segment submitted for "
                            + videoId + " " + category + " " + startMs
                            + "-" + endMs);
                    deliver(cb, uuid);
                } catch (Exception e) {
                    deliverError(cb, friendly(e));
                }
            }
        });
    }

    /** Vote on a segment: type 1 = up, 0 = down, 20 = undo. */
    public static void voteSegment(final Context context,
                                   final String uuid, final int type,
                                   final Callback<Boolean> cb) {
        if (uuid == null || uuid.isEmpty()) {
            deliverError(cb, "This segment cannot be voted on.");
            return;
        }
        final Context app = context.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = API + "/voteOnSponsorTime?UUID="
                            + encode(uuid) + "&userID="
                            + encode(userId(app)) + "&type=" + type;
                    postEmpty(url);
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, friendly(e));
                }
            }
        });
    }

    private static String friendly(Exception e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.contains("400")) {
            return "SponsorBlock refused this segment (check the times).";
        }
        if (message.contains("403")) {
            return "SponsorBlock refused this submission.";
        }
        if (message.contains("429")) {
            return "Too many submissions; try again later.";
        }
        return message.isEmpty() ? "SponsorBlock request failed." : message;
    }

    private static String encode(String value) throws Exception {
        return java.net.URLEncoder.encode(value, "UTF-8");
    }

    private static String postJson(String url, JSONObject body)
            throws IOException {
        HttpURLConnection conn = open(url);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setFixedLengthStreamingMode(payload.length);
        OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        return readReply(conn);
    }

    private static void postEmpty(String url) throws IOException {
        HttpURLConnection conn = open(url);
        conn.setFixedLengthStreamingMode(0);
        OutputStream out = conn.getOutputStream();
        out.close();
        readReply(conn);
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection(Settings.proxy());
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", "YouGlideTubeLite");
        return conn;
    }

    private static String readReply(HttpURLConnection conn)
            throws IOException {
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream();
            String reply = "";
            if (in != null) {
                java.io.ByteArrayOutputStream buffer =
                        new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, n);
                    if (buffer.size() > 256 * 1024) {
                        break;
                    }
                }
                in.close();
                reply = new String(buffer.toByteArray(),
                        StandardCharsets.UTF_8);
            }
            if (code >= 400) {
                throw new IOException("HTTP " + code
                        + (reply.trim().isEmpty() ? ""
                                : ": " + reply.trim()));
            }
            return reply;
        } finally {
            conn.disconnect();
        }
    }

    private static <T> void deliver(final Callback<T> cb, final T result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final Callback<?> cb,
                                     final String message) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
