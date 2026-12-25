package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Like / dislike / subscribe writes, hand-written for Lite.
 *
 * Method (proven in the main app, rewritten here): the writes are plain
 * InnerTube posts — like/like, like/dislike, like/removelike with a
 * {target:{videoId}} body, and subscription/subscribe /
 * subscription/unsubscribe with a {channelIds:[...]} body. A cookie
 * session speaks as WEB_REMIX to the music host, which is the route the
 * main app's device-proven like (HTTP 200) and subscribe take; the
 * SAPISIDHASH is therefore signed for the music origin. A TV-code OAuth
 * session speaks as TVHTML5 to the main site with its bearer token, the
 * same split Lite's signed-in browse already uses.
 *
 * Guests get a clear "sign in" error through the callback and no
 * request is sent: these are account actions, and faking them locally
 * would show a state the account never recorded. Callbacks always run
 * on the main thread; success means the server accepted the write
 * (HTTP 200 with no error object), nothing more is claimed.
 */
public final class EngagementApi {

    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";
    private static final String REMIX_VERSION = "1.20260213.01.00";
    private static final String TV_UA =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold "
                    + "(unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)";
    private static final String TV_VERSION = "7.20260901.15.00";

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String visitorData;
    private static volatile String visitorLocale = "";

    private EngagementApi() {
    }

    public static void like(Context context, String videoId,
                            InnerTube.Callback<Boolean> cb) {
        videoAction(context, "like/like", videoId, "like videos", cb);
    }

    public static void dislike(Context context, String videoId,
                               InnerTube.Callback<Boolean> cb) {
        videoAction(context, "like/dislike", videoId, "dislike videos", cb);
    }

    /** Clears a like or a dislike, back to neither. */
    public static void removeLike(Context context, String videoId,
                                  InnerTube.Callback<Boolean> cb) {
        videoAction(context, "like/removelike", videoId, "change your rating", cb);
    }

    public static void subscribe(Context context, String channelId,
                                 InnerTube.Callback<Boolean> cb) {
        channelAction(context, "subscription/subscribe", channelId,
                "subscribe to channels", cb);
    }

    public static void unsubscribe(Context context, String channelId,
                                   InnerTube.Callback<Boolean> cb) {
        channelAction(context, "subscription/unsubscribe", channelId,
                "unsubscribe from channels", cb);
    }

    // -------------------------------------------------------------- actions

    private static void videoAction(final Context context, final String path,
                                    final String videoId, final String what,
                                    final InnerTube.Callback<Boolean> cb) {
        if (videoId == null || videoId.length() != 11) {
            deliverError(cb, "This video cannot be rated.");
            return;
        }
        run(context, what, cb, "video:" + videoId, new BodyBuilder() {
            @Override
            public JSONObject build(JSONObject contextBody) throws Exception {
                JSONObject target = new JSONObject();
                target.put("videoId", videoId);
                contextBody.put("target", target);
                return contextBody;
            }
        }, path);
    }

    private static void channelAction(final Context context, final String path,
                                      final String channelId, final String what,
                                      final InnerTube.Callback<Boolean> cb) {
        if (channelId == null || !channelId.startsWith("UC")
                || channelId.length() != 24) {
            deliverError(cb, "This channel cannot be subscribed to.");
            return;
        }
        run(context, what, cb, "channel:" + channelId, new BodyBuilder() {
            @Override
            public JSONObject build(JSONObject contextBody) throws Exception {
                JSONArray ids = new JSONArray();
                ids.put(channelId);
                contextBody.put("channelIds", ids);
                return contextBody;
            }
        }, path);
    }

    private interface BodyBuilder {
        JSONObject build(JSONObject contextBody) throws Exception;
    }

    private static void run(final Context context, final String what,
                            final InnerTube.Callback<Boolean> cb,
                            final String guardKey,
                            final BodyBuilder builder, final String path) {
        Settings.captureContext(context);
        final Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            deliverError(cb, "Sign in to " + what + ".");
            return;
        }
        // Double-tap guard: one rating/subscribe write per target in
        // flight. A second tap while the first travels is dropped
        // (reported as accepted so the optimistic UI the caller
        // already painted is not reverted by a phantom failure).
        if (!EngagementGuards.tryAcquire("engagement:" + guardKey)) {
            Diagnostics.log("Engagement " + path
                    + " dropped: write already in flight for "
                    + guardKey);
            deliver(cb, Boolean.TRUE);
            return;
        }
        final boolean oauth = auth.oauthSession();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    try {
                        postOnce(auth, oauth, false, path, builder, what);
                    } catch (IOException e) {
                        String message = e.getMessage() == null
                                ? "" : e.getMessage();
                        if (!oauth && message.startsWith("HTTP 400")) {
                            // A 400 means the write was not applied,
                            // so one retry on the main site as WEB is
                            // safe (music host refuses a shape the
                            // main site accepts).
                            Diagnostics.log("Engagement " + path
                                    + " HTTP 400 on music host, "
                                    + "retrying on www");
                            postOnce(auth, false, true, path, builder,
                                    what);
                        } else if (message.startsWith("HTTP 401")
                                || message.startsWith("HTTP 403")) {
                            // Stale visitor identity is the usual
                            // cause of a sudden 401/403 on a write
                            // that worked before: forget it and
                            // retry once; the refusal means nothing
                            // was applied.
                            Diagnostics.log("Engagement " + path + " "
                                    + message + ", refreshing visitor "
                                    + "and retrying once");
                            resetVisitor();
                            postOnce(auth, oauth, false, path, builder,
                                    what);
                        } else {
                            throw e;
                        }
                    }
                    Diagnostics.log("Engagement " + path + " accepted ("
                            + (oauth ? "TV OAuth" : "cookie") + ")");
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    Diagnostics.log("Engagement " + path + " failed: "
                            + e.getMessage());
                    deliverError(cb, friendly(e, what));
                } finally {
                    EngagementGuards.release("engagement:" + guardKey);
                }
            }
        });
    }

    /**
     * One signed write. Cookie sessions speak WEB_REMIX to the music
     * host (or WEB to www on the 400 retry); OAuth sessions speak
     * TVHTML5 to www with the bearer token.
     */
    private static void postOnce(Auth auth, boolean oauth, boolean wwwWeb,
                                 String path, BodyBuilder builder, String what)
            throws Exception {
        String url;
        String origin;
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        JSONObject body;
        if (oauth) {
            origin = "https://www.youtube.com";
            url = origin + "/youtubei/v1/" + path + "?prettyPrint=false";
            headers.put("User-Agent", TV_UA);
            headers.put("X-YouTube-Client-Name", "7");
            headers.put("X-YouTube-Client-Version", TV_VERSION);
            headers.put("Origin", origin);
            headers.put("Referer", origin + "/tv");
            body = builder.build(tvBody());
        } else if (wwwWeb) {
            origin = "https://www.youtube.com";
            url = origin + "/youtubei/v1/" + path + "?prettyPrint=false";
            headers.put("User-Agent", WEB_UA);
            headers.put("X-YouTube-Client-Name", "1");
            headers.put("X-YouTube-Client-Version", WEB_VERSION);
            headers.put("Origin", origin);
            headers.put("Referer", origin + "/");
            body = builder.build(clientBody("WEB", WEB_VERSION));
        } else {
            origin = "https://music.youtube.com";
            url = origin + "/youtubei/v1/" + path + "?prettyPrint=false";
            headers.put("User-Agent", WEB_UA);
            headers.put("X-YouTube-Client-Name", "67");
            headers.put("X-YouTube-Client-Version", REMIX_VERSION);
            headers.put("Origin", origin);
            headers.put("Referer", origin + "/");
            body = builder.build(clientBody("WEB_REMIX", REMIX_VERSION));
        }
        String visitor = visitorData();
        if (visitor != null) {
            headers.put("X-Goog-Visitor-Id", visitor);
        }
        // SAPISIDHASH (cookie) or bearer (OAuth), signed for the origin
        // actually being called. May refresh the access token inline;
        // we are on a background thread.
        headers.putAll(auth.authHeaders(origin));
        if (!headers.containsKey("Authorization")) {
            throw new IOException("Sign in to " + what + ".");
        }
        String text = Http.postJson(url, body.toString(), headers);
        if (text != null && !text.trim().isEmpty()) {
            JSONObject root = new JSONObject(text);
            JSONObject error = root.optJSONObject("error");
            if (error != null) {
                String message = error.optString("message");
                throw new IOException(message.isEmpty()
                        ? "The server refused this action." : message);
            }
        }
    }

    /** HTTP codes become words the user can act on; the rest passes through. */
    private static String friendly(Exception e, String what) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.startsWith("HTTP 401") || message.startsWith("HTTP 403")) {
            return "Sign in again to " + what + ".";
        }
        if (message.startsWith("HTTP ")) {
            return "The server refused this action (" + message + ").";
        }
        return message.isEmpty() ? "Network error" : message;
    }

    // -------------------------------------------------------------- context

    private static JSONObject clientBody(String name, String version) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", name);
        client.put("clientVersion", version);
        client.put("hl", Settings.feedLanguageCode());
        client.put("gl", Settings.contentCountryCode());
        client.put("utcOffsetMinutes", 330);
        String visitor = visitorData();
        if (visitor != null) {
            client.put("visitorData", visitor);
        }
        JSONObject context = new JSONObject();
        context.put("client", client);
        JSONObject body = new JSONObject();
        body.put("context", context);
        return body;
    }

    /** TV context, same shape Lite's signed-in browse sends. */
    private static JSONObject tvBody() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "TVHTML5");
        client.put("clientVersion", TV_VERSION);
        client.put("hl", Settings.feedLanguageCode());
        client.put("gl", Settings.contentCountryCode());
        client.put("utcOffsetMinutes", 0);
        client.put("clientScreen", "WATCH");
        client.put("userAgent", TV_UA);
        JSONObject tvAppInfo = new JSONObject();
        tvAppInfo.put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION");
        tvAppInfo.put("zylonLeftNav", true);
        client.put("tvAppInfo", tvAppInfo);
        String visitor = visitorData();
        if (visitor != null) {
            client.put("visitorData", visitor);
        }
        JSONObject context = new JSONObject();
        context.put("client", client);
        JSONObject body = new JSONObject();
        body.put("context", context);
        return body;
    }

    /** Minted visitor identity, same shape InnerTube uses; cached per process. */
    /** Forget the visitor identity (language/country changed). */
    public static void resetVisitor() {
        visitorData = null;
        visitorLocale = "";
    }

    private static String visitorData() {
        String locale = Settings.feedLanguageCode() + "|"
                + Settings.contentCountryCode();
        if (!locale.equals(visitorLocale)) {
            // Feed language/country changed: reset the visitor that
            // was minted for the old locale.
            visitorData = null;
            visitorLocale = locale;
        }
        String cached = visitorData;
        if (cached != null) {
            return cached;
        }
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "WEB");
            client.put("clientVersion", WEB_VERSION);
            client.put("hl", Settings.feedLanguageCode());
            client.put("gl", Settings.contentCountryCode());
            client.put("utcOffsetMinutes", 330);
            JSONObject context = new JSONObject();
            context.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", context);
            Map<String, String> headers = new LinkedHashMap<String, String>();
            headers.put("Content-Type", "application/json");
            headers.put("User-Agent", WEB_UA);
            headers.put("X-YouTube-Client-Name", "1");
            headers.put("X-YouTube-Client-Version", WEB_VERSION);
            headers.put("Origin", "https://www.youtube.com");
            String text = Http.postJson(
                    "https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false",
                    body.toString(), headers);
            JSONObject root = new JSONObject(text);
            JSONObject responseContext = root.optJSONObject("responseContext");
            String value = responseContext == null ? ""
                    : responseContext.optString("visitorData");
            if (value.isEmpty()) {
                value = root.optString("visitorData");
            }
            if (!value.isEmpty()) {
                visitorData = value;
                return value;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static void deliver(final InnerTube.Callback<Boolean> cb,
                                final Boolean result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final InnerTube.Callback<?> cb, String message) {
        final String text = message == null ? "Network error" : message;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(text);
            }
        });
    }
}
