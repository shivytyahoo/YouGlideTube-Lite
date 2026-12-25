package io.github.shivytyahoo.youglidetube.lite.core;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.shivytyahoo.youglidetube.lite.core.Models;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CaptionTrack;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentsPage;
import io.github.shivytyahoo.youglidetube.lite.core.Models.ChannelPage;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Cue;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.Models.WatchMeta;

/**
 * Our own InnerTube client, kept deliberately small.
 *
 * Feed, search and up-next speak as the web client with a minted visitor
 * identity. Playback asks a short ladder of first-party clients whose
 * answers carry direct stream URLs (the same method LinkGrab uses), so
 * the player gets adaptive formats up to the highest rendition the
 * source offers without any signature deciphering.
 */
public final class InnerTube {

    public interface Callback<T> {
        void onResult(T result);

        void onError(String message);
    }

    private static final String API = "https://www.youtube.com/youtubei/v1/";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";

    /** name, version, client id, user agent, extra context fields as JSON. */
    private static final String[][] PLAYER_CLIENTS = {
            {"VISIONOS", "1.02", "101",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 "
                            + "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                    "\"deviceMake\":\"Apple\",\"deviceModel\":\"RealityDevice17,1\","
                            + "\"osName\":\"visionOS\",\"osVersion\":\"26.5.23O471\""},
            {"IOS_PRODUCER", "0.147.945", "92",
                    "com.google.ios.youtubeproducer/0.147.945 "
                            + "(iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                    "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\","
                            + "\"osName\":\"iPhone\",\"osVersion\":\"18.3.2.22D82\""},
            {"ANDROID_VR", "1.65.10", "28",
                    "com.google.android.apps.youtube.vr.oculus/1.65.10 "
                            + "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                    "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\","
                            + "\"androidSdkVersion\":32,\"osName\":\"Android\",\"osVersion\":\"12L\""},
    };

    public static int playerClientCount() {
        return PLAYER_CLIENTS.length;
    }

    private static final String TV_UA =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold "
                    + "(unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)";
    private static final String TV_VERSION = "7.20260901.15.00";

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static volatile Auth auth;
    private static volatile android.content.Context appContext;

    public static void setAuth(Auth value) {
        auth = value;
    }

    public static void resetVisitor() {
        visitorData = null;
    }

    public static void setAppContext(android.content.Context context) {
        appContext = context == null ? null : context.getApplicationContext();
    }

    private static boolean signedIn() {
        return auth != null && auth.signedIn();
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String visitorData;

    private InnerTube() {
    }

    // ------------------------------------------------------------------ API

    /** Guest home: the server feed when it answers with videos, else seed searches. */
    public static void home(final List<String> historyIds, final Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Page page = new Page();
                    Set<String> seen = new HashSet<String>();
                    if (signedIn()) {
                        // Signed in: server feed first (main-app method:
                        // TV identity for OAuth, WEB for cookie), retry
                        // once, then guest feed, then seed searches so
                        // Home is never a dead empty screen. Every step
                        // is logged for Diagnostics.
                        String client = auth != null && auth.oauthSession()
                                ? "TVHTML5" : "WEB";
                        for (int attempt = 0; attempt < 2
                                && page.videos.isEmpty(); attempt++) {
                            try {
                                JSONObject body = authedBody();
                                body.put("browseId", "FEwhat_to_watch");
                                Page feed = parsePage(
                                        postAuthed("browse", body));
                                Diagnostics.log("Home signed feed client="
                                        + client + " attempt=" + attempt
                                        + " items=" + feed.videos.size());
                                addAll(page, seen, feed.videos, 80);
                                page.continuation = feed.continuation;
                            } catch (Exception e) {
                                Diagnostics.log("Home signed feed failed"
                                        + " client=" + client
                                        + " attempt=" + attempt + ": "
                                        + e.getMessage());
                            }
                        }
                        if (!page.videos.isEmpty()) {
                            deliver(cb, applyAiFilter(page));
                            return;
                        }
                        Diagnostics.log("Home signed feed empty, "
                                + "falling back to guest feed");
                        try {
                            JSONObject body = webBody();
                            body.put("browseId", "FEwhat_to_watch");
                            Page feed = parsePage(post("browse", body));
                            Diagnostics.log("Home guest fallback items="
                                    + feed.videos.size());
                            addAll(page, seen, feed.videos, 80);
                            page.continuation = feed.continuation;
                        } catch (Exception e) {
                            Diagnostics.log("Home guest fallback failed: "
                                    + e.getMessage());
                        }
                        if (page.videos.size() < 12) {
                            String[] seeds = {"music videos",
                                    "cricket highlights", "comedy videos",
                                    "movie trailers", "news today"};
                            for (String seed : seeds) {
                                try {
                                    addAll(page, seen,
                                            searchPage(seed, null).videos,
                                            72);
                                } catch (Exception ignored) {
                                }
                                if (page.videos.size() >= 48) {
                                    break;
                                }
                            }
                            Diagnostics.log("Home seed fallback items="
                                    + page.videos.size());
                            page.continuation = null;
                        }
                        if (page.videos.isEmpty()) {
                            throw new IOException(
                                    "Could not load videos. Check the "
                                            + "connection and retry.");
                        }
                        deliver(cb, applyAiFilter(page));
                        return;
                    }
                    // Related to the most recent watch first, like a light
                    // on-device recommender.
                    if (historyIds != null && !historyIds.isEmpty()) {
                        try {
                            addAll(page, seen, nextPage(historyIds.get(0)).videos, 24);
                        } catch (Exception ignored) {
                        }
                    }
                    try {
                        JSONObject body = webBody();
                        body.put("browseId", "FEwhat_to_watch");
                        Page feed = parsePage(post("browse", body));
                        addAll(page, seen, feed.videos, 80);
                        page.continuation = feed.continuation;
                    } catch (Exception ignored) {
                    }
                    if (page.videos.size() < 12) {
                        // The guest server feed is empty on some networks;
                        // starter-topic searches keep home full everywhere.
                        String[] seeds = {
                                "music videos", "cricket highlights", "comedy videos",
                                "movie trailers", "news today", "gaming videos",
                        };
                        List<List<VideoItem>> buckets = new ArrayList<List<VideoItem>>();
                        for (String seed : seeds) {
                            try {
                                buckets.add(searchPage(seed, null).videos);
                            } catch (Exception ignored) {
                            }
                            if (page.videos.size() + total(buckets) >= 72) {
                                break;
                            }
                        }
                        boolean added = true;
                        for (int i = 0; added && page.videos.size() < 72; i++) {
                            added = false;
                            for (List<VideoItem> bucket : buckets) {
                                if (i < bucket.size()
                                        && seen.add(bucket.get(i).id)) {
                                    page.videos.add(bucket.get(i));
                                    added = true;
                                }
                            }
                        }
                        page.continuation = null;
                    }
                    if (page.videos.isEmpty()) {
                        throw new IOException("No videos returned");
                    }
                    deliver(cb, applyAiFilter(page));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    public static void search(final String query, final String continuation,
                              final Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, searchPage(query, continuation));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    public static void upNext(final String videoId, final Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Page page = nextPage(videoId);
                    // Never suggest the video that is already playing.
                    for (int i = page.videos.size() - 1; i >= 0; i--) {
                        if (videoId.equals(page.videos.get(i).id)) {
                            page.videos.remove(i);
                        }
                    }
                    deliver(cb, page);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** One rung of the playback ladder; the caller falls through on failure. */
    public static void player(final String videoId, final int clientIndex,
                              final Callback<PlayerResult> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, playerSync(videoId, clientIndex));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Signed-in subscriptions feed, straight from the server. */
    public static void subscriptions(final Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String client = auth != null && auth.oauthSession()
                            ? "TVHTML5" : "WEB";
                    Page page = new Page();
                    for (int attempt = 0; attempt < 2
                            && page.videos.isEmpty(); attempt++) {
                        try {
                            JSONObject body = authedBody();
                            body.put("browseId", "FEsubscriptions");
                            page = parsePage(postAuthed("browse", body));
                            Diagnostics.log("Subs feed client=" + client
                                    + " attempt=" + attempt
                                    + " items=" + page.videos.size());
                        } catch (Exception e) {
                            Diagnostics.log("Subs feed failed client="
                                    + client + " attempt=" + attempt
                                    + ": " + e.getMessage());
                            if (attempt == 1) {
                                throw e;
                            }
                        }
                    }
                    deliver(cb, applyAiFilter(page));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Channel screen: header facts plus the channel's videos tab. */
    public static void channel(final String channelId, final String continuation,
                               final Callback<ChannelPage> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", channelId);
                        // The Videos tab, so the list is uploads, not shelves.
                        body.put("params", "EgZ2aWRlb3PyBgQKAjoA");
                    }
                    JSONObject root = post("browse", body);
                    ChannelPage result = new ChannelPage();
                    result.info.id = channelId;
                    parseChannelHeader(root, result.info);
                    Page page = applyAiFilter(parsePage(root));
                    result.page.videos.addAll(page.videos);
                    result.page.continuation = page.continuation;
                    deliver(cb, result);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Channel header, concept taken from the main app's proven parser:
     * modern pageHeaderViewModel first (dynamicText title, metadata rows
     * for handle/subscribers/videos, decoratedAvatar sources), then the
     * legacy c4TabbedHeaderRenderer, then channelMetadataRenderer.
     * Every field passes the raw-JSON guard before it can reach the UI.
     */
    private static void parseChannelHeader(JSONObject root,
                                           Models.ChannelInfo info) {
        JSONObject metadata = root.optJSONObject("metadata");
        JSONObject channelMeta = metadata == null ? null
                : metadata.optJSONObject("channelMetadataRenderer");
        if (channelMeta != null) {
            info.name = cleanText(safeStr(channelMeta, "title"));
            info.avatarUrl = firstThumbUrl(channelMeta.optJSONObject("avatar"));
            String vanity = safeStr(channelMeta, "vanityChannelUrl");
            int at = vanity.lastIndexOf('@');
            if (at >= 0) {
                info.handle = cleanText(vanity.substring(at));
            }
            info.description = cleanText(safeStr(channelMeta, "description"));
        }
        JSONObject header = root.optJSONObject("header");
        if (header == null) {
            return;
        }
        JSONObject pageHeader = header.optJSONObject("pageHeaderRenderer");
        JSONObject content = pageHeader == null ? null
                : pageHeader.optJSONObject("content");
        JSONObject vm = content == null ? null
                : content.optJSONObject("pageHeaderViewModel");
        if (vm != null) {
            String title = dynamicText(vm.optJSONObject("title"));
            if (!title.isEmpty()) {
                info.name = title;
            }
            List<String> rows = metadataRowTexts(vm);
            for (String row : rows) {
                String lower = row.toLowerCase(Locale.US);
                if (row.startsWith("@") && info.handle.isEmpty()) {
                    info.handle = row;
                } else if (lower.contains("subscriber")) {
                    info.subscriberText = row;
                } else if (lower.contains("video")) {
                    info.videoCountText = row;
                }
            }
            String avatar = findAvatarUrl(vm.optJSONObject("image"), 0);
            if (!avatar.isEmpty()) {
                info.avatarUrl = avatar;
            }
            JSONObject descVm = vm.optJSONObject("description");
            JSONObject preview = descVm == null ? null
                    : descVm.optJSONObject("descriptionPreviewViewModel");
            JSONObject descText = preview == null ? null
                    : preview.optJSONObject("description");
            String description = cleanText(safeStr(descText, "content"));
            if (!description.isEmpty()) {
                info.description = description;
            }
        }
        JSONObject legacy = header.optJSONObject("c4TabbedHeaderRenderer");
        if (legacy != null) {
            if (info.name.isEmpty()) {
                info.name = cleanText(text(legacy.optJSONObject("title")));
            }
            if (info.subscriberText.isEmpty()) {
                info.subscriberText = cleanText(
                        text(legacy.optJSONObject("subscriberCountText")));
            }
            if (info.handle.isEmpty()) {
                info.handle = cleanText(
                        text(legacy.optJSONObject("channelHandleText")));
            }
            if (info.avatarUrl == null || info.avatarUrl.isEmpty()) {
                info.avatarUrl = firstThumbUrl(legacy.optJSONObject("avatar"));
            }
        }
        if (info.name.isEmpty() && pageHeader != null) {
            info.name = cleanText(safeStr(pageHeader, "pageTitle"));
        }
        if (info.subscriberText.isEmpty()) {
            info.subscriberText = findTextContaining(header, "subscriber", 0);
        }
        if (info.avatarUrl == null || info.avatarUrl.isEmpty()) {
            info.avatarUrl = findAvatarUrl(header, 0);
        }
        info.name = cleanText(info.name);
        info.handle = cleanText(info.handle);
        info.subscriberText = cleanText(info.subscriberText);
        info.videoCountText = cleanText(info.videoCountText);
        info.description = cleanText(info.description);
    }

    /** dynamicTextViewModel.text.content, the modern title shape. */
    private static String dynamicText(JSONObject holder) {
        JSONObject vm = holder == null ? null
                : holder.optJSONObject("dynamicTextViewModel");
        JSONObject textObj = vm == null ? null : vm.optJSONObject("text");
        return cleanText(safeStr(textObj, "content"));
    }

    /** All metadata-row part texts of a pageHeaderViewModel, flattened. */
    private static List<String> metadataRowTexts(JSONObject vm) {
        List<String> out = new ArrayList<String>();
        JSONObject metadata = vm.optJSONObject("metadata");
        JSONObject contentMeta = metadata == null ? null
                : metadata.optJSONObject("contentMetadataViewModel");
        JSONArray rows = contentMeta == null ? null
                : contentMeta.optJSONArray("metadataRows");
        if (rows == null) {
            return out;
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            JSONArray parts = row == null ? null : row.optJSONArray("metadataParts");
            if (parts == null) {
                continue;
            }
            for (int j = 0; j < parts.length(); j++) {
                JSONObject part = parts.optJSONObject(j);
                JSONObject textObj = part == null ? null : part.optJSONObject("text");
                String value = cleanText(safeStr(textObj, "content"));
                if (!value.isEmpty()) {
                    out.add(value);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------- comments

    /**
     * Comments for a video, concept taken from the main app: the next
     * response carries a comments-section continuation; following it
     * returns comment threads whose data lives in framework-update
     * commentEntityPayloads keyed by commentKey, with like/reply counts
     * in the entity toolbar. Pass the returned continuation for more.
     */
    // First-page comments cache + in-flight dedupe: opening the
    // sheet must be instant when the page was prefetched while the
    // video started, and preview + sheet must never fire the same
    // two-request chain twice.
    private static final Map<String, CommentsPage> COMMENTS_CACHE =
            new LinkedHashMap<String, CommentsPage>();
    private static final Map<String, Long> COMMENTS_CACHE_AT =
            new LinkedHashMap<String, Long>();
    private static final Map<String, List<Callback<CommentsPage>>>
            COMMENTS_IN_FLIGHT =
            new LinkedHashMap<String, List<Callback<CommentsPage>>>();
    private static final ExecutorService COMMENTS_POOL =
            Executors.newCachedThreadPool();
    private static final long COMMENTS_TTL_MS = 10 * 60 * 1000L;

    private static String commentsCacheKey(String videoId) {
        String who = "guest";
        Auth a = auth;
        if (a != null && a.signedIn()) {
            String handle = a.accountHandle();
            who = "auth:" + (handle == null || handle.isEmpty()
                    ? String.valueOf(a.accountName()) : handle);
        }
        return videoId + "|" + who;
    }

    /** Drop the cached first page (after posting/replying/editing). */
    public static void invalidateComments(String videoId) {
        if (videoId == null) {
            return;
        }
        synchronized (COMMENTS_CACHE) {
            java.util.Iterator<String> it =
                    COMMENTS_CACHE.keySet().iterator();
            while (it.hasNext()) {
                String key = it.next();
                if (key.equals(videoId)
                        || key.startsWith(videoId + "|")) {
                    it.remove();
                    COMMENTS_CACHE_AT.remove(key);
                }
            }
        }
    }

    /** Synchronous first-page peek for instant preview paint. */
    public static CommentsPage cachedComments(String videoId) {
        if (videoId == null) {
            return null;
        }
        synchronized (COMMENTS_CACHE) {
            CommentsPage cached = COMMENTS_CACHE.get(commentsCacheKey(videoId));
            Long at = COMMENTS_CACHE_AT.get(commentsCacheKey(videoId));
            if (cached != null && at != null
                    && System.currentTimeMillis() - at
                            < COMMENTS_TTL_MS) {
                return cached;
            }
        }
        return null;
    }

    /** Warm the first comments page in parallel with playback. */
    public static void prefetchComments(final String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        comments(videoId, null, new Callback<CommentsPage>() {
            @Override
            public void onResult(CommentsPage page) {
            }

            @Override
            public void onError(String message) {
            }
        });
    }

    public static void comments(final String videoId, final String continuation,
                                final Callback<CommentsPage> cb) {
        if (continuation == null) {
            synchronized (COMMENTS_CACHE) {
                CommentsPage cached = COMMENTS_CACHE.get(commentsCacheKey(videoId));
                Long at = COMMENTS_CACHE_AT.get(commentsCacheKey(videoId));
                if (cached != null && at != null
                        && System.currentTimeMillis() - at
                                < COMMENTS_TTL_MS) {
                    Diagnostics.log("Comments cache hit video="
                            + videoId);
                    deliver(cb, cached);
                    return;
                }
                List<Callback<CommentsPage>> waiters =
                        COMMENTS_IN_FLIGHT.get(commentsCacheKey(videoId));
                if (waiters != null) {
                    waiters.add(cb);
                    return;
                }
                waiters = new ArrayList<Callback<CommentsPage>>();
                waiters.add(cb);
                COMMENTS_IN_FLIGHT.put(commentsCacheKey(videoId), waiters);
            }
        }
        final long startedMs = System.currentTimeMillis();
        COMMENTS_POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String token = continuation;
                    if (token == null) {
                        JSONObject root;
                        if (signedIn()) {
                            // Authed chain (main-app method): guest
                            // continuations cannot be resolved by the
                            // account session for writes/replies.
                            JSONObject extra = new JSONObject();
                            extra.put("videoId", videoId);
                            root = signedPost("next", extra);
                        } else {
                            JSONObject body = webBody();
                            body.put("videoId", videoId);
                            root = post("next", body);
                        }
                        token = commentsToken(root);
                        if (token == null) {
                            Diagnostics.log("Comments: no comments-section"
                                    + " continuation (off or shape drift)");
                            CommentsPage page = new CommentsPage();
                            page.disabled = true;
                            deliverComments(videoId, continuation, cb,
                                    page, startedMs);
                            return;
                        }
                    }
                    JSONObject root;
                    if (signedIn()) {
                        JSONObject extra = new JSONObject();
                        extra.put("continuation", token);
                        root = signedPost("next", extra);
                    } else {
                        JSONObject body = webBody();
                        body.put("continuation", token);
                        root = post("next", body);
                    }
                    CommentsPage page = parseComments(root);
                    Diagnostics.log("Comments next: items="
                            + page.comments.size() + " count="
                            + page.countText + " sortTokens="
                            + page.sortTokens.size() + " continuation="
                            + (page.continuation != null));
                    deliverComments(videoId, continuation, cb, page,
                            startedMs);
                } catch (Exception e) {
                    failComments(videoId, continuation, cb, e);
                }
            }
        });
    }

    private static void deliverComments(String videoId,
                                        String continuation,
                                        Callback<CommentsPage> cb,
                                        CommentsPage page,
                                        long startedMs) {
        Diagnostics.log("Comments loaded in "
                + (System.currentTimeMillis() - startedMs) + "ms");
        if (continuation != null) {
            deliver(cb, page);
            return;
        }
        List<Callback<CommentsPage>> waiters;
        synchronized (COMMENTS_CACHE) {
            COMMENTS_CACHE.put(commentsCacheKey(videoId), page);
            COMMENTS_CACHE_AT.put(commentsCacheKey(videoId),
                    System.currentTimeMillis());
            while (COMMENTS_CACHE.size() > 8) {
                String eldest = COMMENTS_CACHE.keySet().iterator()
                        .next();
                COMMENTS_CACHE.remove(eldest);
                COMMENTS_CACHE_AT.remove(eldest);
            }
            waiters = COMMENTS_IN_FLIGHT.remove(commentsCacheKey(videoId));
        }
        if (waiters == null || waiters.isEmpty()) {
            deliver(cb, page);
            return;
        }
        for (Callback<CommentsPage> waiter : waiters) {
            deliver(waiter, page);
        }
    }

    private static void failComments(String videoId,
                                     String continuation,
                                     Callback<CommentsPage> cb,
                                     Exception e) {
        if (continuation != null) {
            deliverError(cb, e);
            return;
        }
        List<Callback<CommentsPage>> waiters;
        synchronized (COMMENTS_CACHE) {
            waiters = COMMENTS_IN_FLIGHT.remove(commentsCacheKey(videoId));
        }
        if (waiters == null || waiters.isEmpty()) {
            deliverError(cb, e);
            return;
        }
        for (Callback<CommentsPage> waiter : waiters) {
            deliverError(waiter, e);
        }
    }

    /**
     * One page of a comment's replies thread (main-app concept):
     * signed-in reads ride the signed path so own replies carry
     * their menu/write tokens; guests read guest-shaped.
     */
    public static void commentReplies(final String token,
                                      final Callback<CommentsPage> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject root;
                    if (signedIn()) {
                        JSONObject extra = new JSONObject();
                        extra.put("continuation", token);
                        root = signedPost("next", extra);
                    } else {
                        JSONObject body = webBody();
                        body.put("continuation", token);
                        root = post("next", body);
                    }
                    CommentsPage page = parseReplies(root);
                    Diagnostics.log("Comment replies: items="
                            + page.comments.size() + " continuation="
                            + (page.continuation != null));
                    deliver(cb, page);
                } catch (Exception e) {
                    Diagnostics.log("Comment replies failed: "
                            + e.getMessage());
                    deliverError(cb, e);
                }
            }
        });
    }

    static CommentsPage parseReplies(JSONObject root) {
        CommentsPage page = new CommentsPage();
        Map<String, JSONObject> entities =
                new LinkedHashMap<String, JSONObject>();
        collectEntities(root, entities, 0);
        Map<String, JSONObject> surfaces =
                new LinkedHashMap<String, JSONObject>();
        AccountExtras.collectSurfaces(root, surfaces, 0);
        List<JSONObject> holders = new ArrayList<JSONObject>();
        collectReplyHolders(root, page, holders, 0);
        java.util.Set<String> seen = new HashSet<String>();
        java.util.Set<String> seenIds = new HashSet<String>();
        for (JSONObject holder : holders) {
            JSONObject vm = holder.optJSONObject("commentViewModel");
            if (vm == null) {
                vm = holder;
            }
            JSONObject entity = entities.get(safeStr(vm, "commentKey"));
            if (entity == null) {
                continue;
            }
            String key = safeStr(entity, "key");
            if (!key.isEmpty() && !seen.add(key)) {
                continue;
            }
            CommentItem item = commentFromEntity(entity, "");
            if (item != null && (item.commentId.isEmpty()
                    || seenIds.add(item.commentId))) {
                item.isReply = true;
                JSONObject surface = AccountExtras.surfaceFor(
                        vm, entity, surfaces);
                applySurface(item, surface, entity);
                applyVoteAndBadges(item, entity, surface);
                page.comments.add(item);
            }
        }
        if (page.comments.isEmpty() && !entities.isEmpty()) {
            for (JSONObject entity : entities.values()) {
                CommentItem item = commentFromEntity(entity, "");
                if (item != null && (item.commentId.isEmpty()
                        || seenIds.add(item.commentId))) {
                    JSONObject surface = AccountExtras.surfaceFor(
                            null, entity, surfaces);
                    applySurface(item, surface, entity);
                    applyVoteAndBadges(item, entity, surface);
                    item.isReply = true;
                    page.comments.add(item);
                }
            }
        }
        if (page.continuation == null) {
            // Shape drift: the more-replies token may sit outside a
            // continuationItems array. Take the first continuation
            // command that belongs to a continuation item renderer.
            JSONObject cont = findObject(root,
                    "continuationItemRenderer", 0);
            JSONObject command = cont == null ? null
                    : findObject(cont, "continuationCommand", 0);
            String token = command == null ? ""
                    : safeStr(command, "token");
            if (!token.isEmpty()) {
                page.continuation = token;
            }
        }
        return page;
    }

    private static void collectReplyHolders(Object node, CommentsPage page,
                                            List<JSONObject> holders,
                                            int depth) {
        if (node == null || depth > 18) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONArray items = o.optJSONArray("continuationItems");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    JSONObject holder =
                            item.optJSONObject("commentViewModel");
                    if (holder != null) {
                        holders.add(holder);
                    }
                    JSONObject thread =
                            item.optJSONObject("commentThreadRenderer");
                    if (thread != null) {
                        JSONObject threadHolder =
                                thread.optJSONObject("commentViewModel");
                        if (threadHolder != null) {
                            holders.add(threadHolder);
                        }
                    }
                    JSONObject cont =
                            item.optJSONObject("continuationItemRenderer");
                    if (cont != null && page.continuation == null) {
                        JSONObject command =
                                findObject(cont, "continuationCommand", 0);
                        String token = command == null ? ""
                                : safeStr(command, "token");
                        if (!token.isEmpty()) {
                            page.continuation = token;
                        }
                    }
                }
                return;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectReplyHolders(o.opt(names.optString(i)), page,
                            holders, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectReplyHolders(a.opt(i), page, holders, depth + 1);
            }
        }
    }

    /** Continuation token of the comments-section, or null when off. */
    private static String commentsToken(Object node) {
        JSONObject section = findSection(node, "comment-item-section", 0);
        if (section == null) {
            section = findSection(node, "comment-item-section-target", 0);
        }
        if (section == null) {
            section = findSection(node, "comments-section", 0);
        }
        if (section == null) {
            section = findSection(node, "engagement-panel-comments-section", 0);
        }
        if (section == null) {
            return null;
        }
        JSONObject command = findObject(section, "continuationCommand", 0);
        String token = command == null ? "" : safeStr(command, "token");
        return token.isEmpty() ? null : token;
    }

    private static JSONObject findSection(Object node, String targetId, int depth) {
        if (node == null || depth > 16) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            // The comments section identifies itself three ways across
            // clients (probed 2026-12-16): sectionIdentifier
            // "comment-item-section" (web + TV), targetId
            // "comment-item-section-target" (TV), older targetIds.
            if (targetId.equals(safeStr(o, "targetId"))
                    || targetId.equals(safeStr(o, "sectionIdentifier"))) {
                return o;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    JSONObject found = findSection(o.opt(names.optString(i)),
                            targetId, depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject found = findSection(a.opt(i), targetId, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static CommentsPage parseComments(JSONObject root) {
        CommentsPage page = new CommentsPage();
        // Entity payloads keyed by commentKey.
        Map<String, JSONObject> entities = new LinkedHashMap<String, JSONObject>();
        collectEntities(root, entities, 0);
        Map<String, JSONObject> surfaces =
                new LinkedHashMap<String, JSONObject>();
        AccountExtras.collectSurfaces(root, surfaces, 0);
        // Thread order + next-page token from continuationItems.
        List<JSONObject> threads = new ArrayList<JSONObject>();
        collectCommentItems(root, page, threads, 0);
        java.util.Set<String> seenIds = new HashSet<String>();
        for (JSONObject thread : threads) {
            CommentItem item = commentFromThread(thread, entities, surfaces);
            if (item != null && (item.commentId.isEmpty()
                    || seenIds.add(item.commentId))) {
                page.comments.add(item);
            }
        }
        if (page.comments.isEmpty() && !entities.isEmpty()) {
            // Shape drift fallback: entities in arrival order.
            for (JSONObject entity : entities.values()) {
                CommentItem item = commentFromEntity(entity, "");
                if (item != null && (item.commentId.isEmpty()
                        || seenIds.add(item.commentId))) {
                    JSONObject surface = AccountExtras.surfaceFor(
                            null, entity, surfaces);
                    applySurface(item, surface, entity);
                    applyVoteAndBadges(item, entity, surface);
                    page.comments.add(item);
                }
            }
        }
        return page;
    }

    private static void collectEntities(Object node,
                                        Map<String, JSONObject> out, int depth) {
        if (node == null || depth > 18) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject entity = o.optJSONObject("commentEntityPayload");
            if (entity != null) {
                String key = safeStr(entity, "key");
                if (!key.isEmpty()) {
                    out.put(key, entity);
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectEntities(o.opt(names.optString(i)), out, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectEntities(a.opt(i), out, depth + 1);
            }
        }
    }

    private static void collectCommentItems(Object node, CommentsPage page,
                                            List<JSONObject> threads, int depth) {
        if (node == null || depth > 18) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONArray items = o.optJSONArray("continuationItems");
            String target = safeStr(o, "targetId");
            if (items != null && (target.contains("comments-section")
                    || target.contains("comment-item-section")
                    || holdsComments(items))) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    JSONObject header = item.optJSONObject("commentsHeaderRenderer");
                    if (header != null) {
                        page.countText = cleanText(
                                text(header.optJSONObject("countText")));
                        // Sort menu (main-app method): subMenuItems in
                        // menu order, each a continuation for that
                        // order. Titles are localized; position is the
                        // contract: 0 = Top, 1 = Newest.
                        JSONObject sortMenu = header.optJSONObject("sortMenu");
                        JSONObject sub = sortMenu == null ? null
                                : sortMenu.optJSONObject(
                                        "sortFilterSubMenuRenderer");
                        JSONArray sortItems = sub == null ? null
                                : sub.optJSONArray("subMenuItems");
                        if (sortItems != null && page.sortTokens.isEmpty()) {
                            for (int j = 0; j < sortItems.length(); j++) {
                                JSONObject entry =
                                        sortItems.optJSONObject(j);
                                JSONObject endpoint = entry == null ? null
                                        : entry.optJSONObject(
                                                "serviceEndpoint");
                                JSONObject command = endpoint == null ? null
                                        : endpoint.optJSONObject(
                                                "continuationCommand");
                                String sortToken = command == null ? ""
                                        : safeStr(command, "token");
                                // Position is the contract (0 = Top,
                                // 1 = Newest): a missing token keeps
                                // its slot as "" instead of shifting
                                // every later sort onto the wrong chip.
                                page.sortTokens.add(sortToken);
                            }
                        }
                    }
                    JSONObject thread = item.optJSONObject("commentThreadRenderer");
                    if (thread != null) {
                        threads.add(thread);
                    }
                    JSONObject cont = item.optJSONObject("continuationItemRenderer");
                    if (cont != null) {
                        JSONObject command =
                                findObject(cont, "continuationCommand", 0);
                        String token = command == null ? ""
                                : safeStr(command, "token");
                        if (!token.isEmpty()) {
                            page.continuation = token;
                        }
                    }
                }
                return;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectCommentItems(o.opt(names.optString(i)), page,
                            threads, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectCommentItems(a.opt(i), page, threads, depth + 1);
            }
        }
    }

    /** True when a continuationItems array carries comment rows/header. */
    private static boolean holdsComments(JSONArray items) {
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && (item.has("commentThreadRenderer")
                    || item.has("commentsHeaderRenderer"))) {
                return true;
            }
        }
        return false;
    }

    private static CommentItem commentFromThread(
            JSONObject thread, Map<String, JSONObject> entities,
            Map<String, JSONObject> surfaces) {
        JSONObject holder = thread.optJSONObject("commentViewModel");
        JSONObject vm = holder == null ? null
                : holder.optJSONObject("commentViewModel");
        if (vm == null) {
            vm = holder;
        }
        String pinned = vm == null ? "" : cleanText(text(vm.optJSONObject("pinnedText")));
        if (pinned.isEmpty() && thread.toString().contains("pinnedCommentBadge")) {
            pinned = "Pinned";
        }
        JSONObject entity = vm == null ? null
                : entities.get(safeStr(vm, "commentKey"));
        if (entity == null) {
            return null;
        }
        CommentItem item = commentFromEntity(entity, pinned);
        if (item != null) {
            JSONObject surface = AccountExtras.surfaceFor(
                    vm, entity, surfaces);
            applySurface(item, surface, entity);
            applyVoteAndBadges(item, entity, surface);
            item.repliesToken = repliesTokenOf(thread);
        }
        return item;
    }

    /** Copy engagement-surface write tokens onto the row itself. */
    private static void applySurface(CommentItem item, JSONObject surface,
                                     JSONObject entity) {
        AccountExtras.CommentWrite write =
                AccountExtras.writeFromSurface(surface, entity);
        if (write == null) {
            return;
        }
        // Merge, never blank: a partial surface (vote commands but
        // no menu, or the reverse) must not erase tokens another
        // payload already bound to this row.
        if (!write.likeEndpointJson.isEmpty()) {
            item.likeEndpointJson = write.likeEndpointJson;
        }
        if (!write.unlikeEndpointJson.isEmpty()) {
            item.unlikeEndpointJson = write.unlikeEndpointJson;
        }
        if (!write.dislikeEndpointJson.isEmpty()) {
            item.dislikeEndpointJson = write.dislikeEndpointJson;
        }
        if (!write.undislikeEndpointJson.isEmpty()) {
            item.undislikeEndpointJson = write.undislikeEndpointJson;
        }
        if (!write.deleteEndpointJson.isEmpty()) {
            item.deleteEndpointJson = write.deleteEndpointJson;
        }
        if (!write.createReplyParams.isEmpty()) {
            item.createReplyParams = write.createReplyParams;
        }
        if (!write.updateCommentParams.isEmpty()) {
            item.updateCommentParams = write.updateCommentParams;
        }
        if (!write.updateReplyParams.isEmpty()) {
            item.updateReplyParams = write.updateReplyParams;
        }
        if (!write.deleteEndpointJson.isEmpty()
                || !write.updateCommentParams.isEmpty()
                || !write.updateReplyParams.isEmpty()) {
            item.isOwn = true;
        }
        if (item.commentId.isEmpty()) {
            item.commentId = write.commentId;
        }
    }

    private static CommentItem commentFromEntity(JSONObject entity, String pinned) {
        JSONObject props = entity.optJSONObject("properties");
        JSONObject author = entity.optJSONObject("author");
        JSONObject toolbar = entity.optJSONObject("toolbar");
        if (props == null) {
            return null;
        }
        CommentItem item = new CommentItem();
        JSONObject content = props.optJSONObject("content");
        item.text = cleanText(safeStr(content, "content"));
        if (item.text.isEmpty()) {
            item.text = cleanText(text(content));
        }
        item.timeText = cleanText(safeStr(props, "publishedTime"));
        item.commentId = safeStr(props, "commentId");
        if (pinned == null || pinned.isEmpty()) {
            pinned = cleanText(text(props.optJSONObject("pinnedText")));
        }
        item.pinnedText = pinned == null ? "" : pinned;
        if (author != null) {
            item.author = cleanText(safeStr(author, "displayName"));
            if (item.author.isEmpty()) {
                item.author = cleanText(text(
                        author.optJSONObject("authorText")));
            }
            item.avatarUrl = safeStr(author, "avatarThumbnailUrl");
            if (item.avatarUrl.isEmpty()) {
                item.avatarUrl = findAvatarUrl(
                        author.optJSONObject("avatar"), 0);
                if (item.avatarUrl == null) {
                    item.avatarUrl = "";
                }
            }
            item.channelId = safeStr(author, "channelId");
            if (item.channelId.isEmpty()) {
                item.channelId = safeStr(author, "externalChannelId");
            }
            item.isCreator = author.optBoolean("isCreator")
                    || author.optBoolean("isChannelOwner");
            item.isOwn = author.optBoolean("isCurrentUser");
            item.isVerified = author.optBoolean("isVerified")
                    || author.optBoolean("isVerifiedArtist");
        }
        if (toolbar != null) {
            item.likeCountText = cleanText(safeStr(toolbar, "likeCountNotliked"));
            if (item.likeCountText.isEmpty()) {
                item.likeCountText = cleanText(
                        safeStr(toolbar, "likeCountLiked"));
            }
            item.replyCountText = cleanText(safeStr(toolbar, "replyCount"));
            if (item.replyCountText.isEmpty()) {
                item.replyCountText = cleanText(
                        safeStr(toolbar, "replyCountText"));
            }
        }
        return item.text.isEmpty() && item.author.isEmpty() ? null : item;
    }

    /**
     * The continuation that loads this thread's replies. Shapes seen:
     * replies.commentRepliesRenderer with a continuation command, a
     * bare continuationItemRenderer under replies, a view-replies
     * button endpoint, or a plain token string. Only the replies
     * subtree is searched, so sort/next-page tokens cannot leak in.
     */
    private static String repliesTokenOf(JSONObject thread) {
        JSONObject replies = thread.optJSONObject("replies");
        if (replies == null) {
            replies = thread.optJSONObject("commentRepliesRenderer");
        }
        if (replies == null) {
            return safeStr(thread, "repliesToken");
        }
        String direct = safeStr(replies, "token");
        if (!direct.isEmpty()) {
            return direct;
        }
        JSONObject command = findObject(replies, "continuationCommand", 0);
        return command == null ? "" : safeStr(command, "token");
    }

    /**
     * Session vote state and creator/verified badges. The entity
     * author block carries isCreator/isVerified on some clients; the
     * toolbar/surface carry the viewer's own like state under several
     * names across clients, so both subtrees are scanned for the
     * known keys (bounded, structural - never free-text matching).
     */
    private static void applyVoteAndBadges(CommentItem item,
                                           JSONObject entity,
                                           JSONObject surface) {
        int vote = scanVoteState(entity, 0);
        if (vote == 0 && surface != null) {
            vote = scanVoteState(surface, 0);
        }
        if (vote != 0) {
            item.voteState = vote;
            JSONObject toolbar = entity == null ? null
                    : entity.optJSONObject("toolbar");
            if (toolbar != null && vote == 1) {
                String liked = cleanText(
                        safeStr(toolbar, "likeCountLiked"));
                if (!liked.isEmpty()) {
                    item.likeCountText = liked;
                }
            }
        }
        if (entity != null) {
            item.isCreator = item.isCreator
                    || scanBadge(entity, "creator", 0);
            item.isVerified = item.isVerified
                    || scanBadge(entity, "verified", 0);
        }
    }

    private static int scanVoteState(Object node, int depth) {
        if (node == null || depth > 8) {
            return 0;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String status = safeStr(o, "likeStatus");
            if (status.isEmpty()) {
                status = safeStr(o, "voteState");
            }
            if (status.isEmpty()) {
                status = safeStr(o, "likeState");
            }
            String upper = status.toUpperCase(Locale.US);
            if (upper.equals("LIKE") || upper.equals("LIKED")
                    || upper.equals("INDIFFERENT_LIKE")) {
                return 1;
            }
            if (upper.equals("DISLIKE") || upper.equals("DISLIKED")) {
                return -1;
            }
            if (o.optBoolean("isLiked") || o.optBoolean("liked")
                    || o.optBoolean("viewerLiked")) {
                return 1;
            }
            if (o.optBoolean("isDisliked") || o.optBoolean("disliked")
                    || o.optBoolean("viewerDisliked")) {
                return -1;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String name = names.optString(i);
                    String lower = name.toLowerCase(Locale.US);
                    // Command/endpoint payloads describe the action
                    // to perform ("likeStatus":"LIKE"), not the
                    // viewer's current state. Never read them.
                    if (lower.contains("command")
                            || lower.contains("endpoint")) {
                        continue;
                    }
                    int found = scanVoteState(o.opt(name), depth + 1);
                    if (found != 0) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                int found = scanVoteState(a.opt(i), depth + 1);
                if (found != 0) {
                    return found;
                }
            }
        }
        return 0;
    }

    /**
     * Creator/verified from boolean flags or badge entries. Only
     * badge-shaped keys are read (badge, badges, authorBadge,
     * channelBadge, badgeType, iconType), so comment text mentioning
     * "verified" can never mint a badge.
     */
    private static boolean scanBadge(Object node, String kind, int depth) {
        if (node == null || depth > 8) {
            return false;
        }
        boolean creator = "creator".equals(kind);
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (creator && (o.optBoolean("isCreator")
                    || o.optBoolean("isChannelOwner")
                    || o.optBoolean("isUploader"))) {
                return true;
            }
            if (!creator && (o.optBoolean("isVerified")
                    || o.optBoolean("isVerifiedArtist")
                    || o.optBoolean("verified"))) {
                return true;
            }
            String[] badgeKeys = {"badgeType", "iconType", "badge",
                    "authorBadge", "channelBadge", "type"};
            for (String key : badgeKeys) {
                String value = safeStr(o, key).toUpperCase(Locale.US);
                if (creator && (value.contains("CREATOR")
                        || value.contains("CHANNEL_OWNER"))) {
                    return true;
                }
                if (!creator && value.contains("VERIFIED")) {
                    return true;
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String name = names.optString(i);
                    String lower = name.toLowerCase(Locale.US);
                    // Never descend into the comment body text or
                    // into command/endpoint payloads.
                    if ("content".equals(name) || "text".equals(name)
                            || lower.contains("command")
                            || lower.contains("endpoint")) {
                        continue;
                    }
                    if (scanBadge(o.opt(name), kind, depth + 1)) {
                        return true;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                if (scanBadge(a.opt(i), kind, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------ text guard

    /** String value only — never org.json's object-to-JSON coercion. */
    static String safeStr(JSONObject node, String key) {
        if (node == null) {
            return "";
        }
        Object value = node.opt(key);
        return value instanceof String ? (String) value : "";
    }

    /**
     * Hard guard: raw JSON or view-model dumps must never reach the UI.
     * Anything that looks like an object dump is treated as missing.
     */
    static String cleanText(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")
                || trimmed.contains("ViewModel")
                || trimmed.contains("attachmentRuns")
                || trimmed.contains("dynamicText")
                || trimmed.contains("\"content\":")) {
            return "";
        }
        return value;
    }

    /** Fetches and hand-parses one subtitle track (timedtext json3). */
    public static void captions(final CaptionTrack track,
                                final Callback<List<Cue>> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = track.baseUrl;
                    if (!url.contains("fmt=")) {
                        url += "&fmt=json3";
                    }
                    String body = new String(Http.getBytes(url, WEB_UA),
                            java.nio.charset.StandardCharsets.UTF_8);
                    JSONObject root = new JSONObject(body);
                    JSONArray events = root.optJSONArray("events");
                    List<Cue> cues = new ArrayList<Cue>();
                    if (events != null) {
                        for (int i = 0; i < events.length(); i++) {
                            JSONObject event = events.optJSONObject(i);
                            if (event == null) {
                                continue;
                            }
                            JSONArray segs = event.optJSONArray("segs");
                            if (segs == null) {
                                continue;
                            }
                            StringBuilder text = new StringBuilder();
                            for (int j = 0; j < segs.length(); j++) {
                                JSONObject seg = segs.optJSONObject(j);
                                if (seg != null) {
                                    text.append(seg.optString("utf8"));
                                }
                            }
                            String line = text.toString().trim();
                            if (line.isEmpty()) {
                                continue;
                            }
                            Cue cue = new Cue();
                            cue.startMs = event.optLong("tStartMs");
                            long dur = event.optLong("dDurMs");
                            cue.endMs = cue.startMs + (dur > 0 ? dur : 3000);
                            cue.text = line;
                            cues.add(cue);
                        }
                    }
                    if (cues.isEmpty()) {
                        throw new IOException("No subtitle lines returned");
                    }
                    deliver(cb, cues);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Every client's formats merged by itag, alternates attached: the
     * downloader's view, up to 8K when the source has it.
     */
    public static void extractAll(final String videoId,
                                  final Callback<PlayerResult> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, extractAllSync(videoId));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    static PlayerResult extractAllSync(String videoId) throws Exception {
        PlayerResult merged = new PlayerResult();
        merged.videoId = videoId;
        Map<Integer, List<StreamFormat>> adaptiveByItag =
                new LinkedHashMap<Integer, List<StreamFormat>>();
        Map<Integer, List<StreamFormat>> progressiveByItag =
                new LinkedHashMap<Integer, List<StreamFormat>>();
        Exception lastError = null;
        for (int i = 0; i < PLAYER_CLIENTS.length; i++) {
            try {
                PlayerResult result = playerSync(videoId, i);
                if (merged.title == null) {
                    merged.title = result.title;
                    merged.author = result.author;
                    merged.durationMs = result.durationMs;
                }
                mergeFormats(adaptiveByItag, result.adaptive);
                mergeFormats(progressiveByItag, result.progressive);
            } catch (Exception e) {
                lastError = e;
            }
        }
        flatten(adaptiveByItag, merged.adaptive);
        flatten(progressiveByItag, merged.progressive);
        if (merged.adaptive.isEmpty() && merged.progressive.isEmpty()) {
            throw lastError != null ? lastError : new IOException("No playable streams");
        }
        return merged;
    }

    private static void mergeFormats(Map<Integer, List<StreamFormat>> byItag,
                                     List<StreamFormat> formats) {
        for (StreamFormat f : formats) {
            List<StreamFormat> same = byItag.get(f.itag);
            if (same == null) {
                same = new ArrayList<StreamFormat>();
                byItag.put(f.itag, same);
            }
            boolean duplicate = false;
            for (StreamFormat existing : same) {
                if (existing.clientName != null
                        && existing.clientName.equals(f.clientName)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                same.add(f);
            }
        }
    }

    private static void flatten(Map<Integer, List<StreamFormat>> byItag,
                                List<StreamFormat> out) {
        for (List<StreamFormat> same : byItag.values()) {
            StreamFormat primary = same.get(0);
            for (int i = 1; i < same.size(); i++) {
                primary.alternates.add(same.get(i));
            }
            out.add(primary);
        }
    }

    /** Account name/avatar for the signed-in session, best effort. */
    public static void fetchIdentity(final Callback<String> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, fetchIdentitySync());
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static String fetchIdentitySync() throws Exception {
        if (!signedIn()) {
            throw new IOException("Not signed in");
        }
        if (auth.oauthSession()) {
            JSONObject body = tvBody();
            JSONObject mask = new JSONObject();
            mask.put("returnOwner", true);
            mask.put("returnBrandAccounts", true);
            mask.put("returnPersonaAccounts", false);
            body.put("accountReadMask", mask);
            JSONObject root = postAuthed("account/accounts_list", body);
            List<JSONObject> items = new ArrayList<JSONObject>();
            collectAccountItems(root, items, 0);
            JSONObject selected = null;
            for (JSONObject item : items) {
                if (item.optBoolean("isSelected")) {
                    selected = item;
                    break;
                }
            }
            if (selected == null && !items.isEmpty()) {
                selected = items.get(0);
            }
            if (selected == null) {
                throw new IOException("Account not found");
            }
            String name = text(selected.optJSONObject("accountName"));
            String pageId = null;
            JSONObject endpoint = selected.optJSONObject("serviceEndpoint");
            JSONObject select = endpoint == null ? null
                    : endpoint.optJSONObject("selectActiveIdentityEndpoint");
            JSONArray tokens = select == null ? null : select.optJSONArray("supportedTokens");
            if (tokens != null) {
                for (int i = 0; i < tokens.length(); i++) {
                    JSONObject token = tokens.optJSONObject(i);
                    JSONObject pageIdToken = token == null ? null
                            : token.optJSONObject("pageIdToken");
                    if (pageIdToken != null) {
                        String value = pageIdToken.optString("pageId");
                        if (!value.isEmpty()) {
                            pageId = value;
                            break;
                        }
                    }
                }
            }
            // The accountItem carries the profile photo too
            // (accountPhoto.thumbnails) — parse it defensively across
            // the shapes the TV client has used, or the top bar can
            // only ever show the generic person icon after TV-code
            // sign-in (the 0.2.1 bug).
            String avatar = accountPhotoUrl(selected);
            String handle = text(selected.optJSONObject("channelHandle"));
            String byline = text(selected.optJSONObject("accountByline"));
            if (avatar == null || avatar.isEmpty()) {
                // Fallback: the account menu header (web shape) also
                // carries name/handle/photo; best effort only.
                try {
                    JSONObject menu = postAuthed("account/account_menu", webBody());
                    JSONObject header = findObject(menu,
                            "activeAccountHeaderRenderer", 0);
                    if (header != null) {
                        avatar = accountPhotoUrl(header);
                        if (handle == null || handle.isEmpty()) {
                            handle = text(header.optJSONObject("channelHandle"));
                        }
                        if (byline == null || byline.isEmpty()) {
                            byline = text(header.optJSONObject("email"));
                        }
                    }
                } catch (Exception ignored) {
                    // Photo stays the initial-letter avatar.
                }
            }
            Diagnostics.log("Identity loaded, photo="
                    + (avatar != null && !avatar.isEmpty()));
            auth.onIdentity(name, avatar, pageId, handle, byline);
            return name;
        }
        JSONObject root = postAuthed("account/account_menu", webBody());
        JSONObject header = findObject(root, "activeAccountHeaderRenderer", 0);
        if (header == null) {
            throw new IOException("Account not found");
        }
        String name = text(header.optJSONObject("accountName"));
        String avatar = accountPhotoUrl(header);
        String handle = text(header.optJSONObject("channelHandle"));
        String byline = text(header.optJSONObject("email"));
        Diagnostics.log("Identity loaded, photo="
                + (avatar != null && !avatar.isEmpty()));
        auth.onIdentity(name, avatar, null, handle, byline);
        return name;
    }

    /**
     * Profile photo URL from an account item/header, largest thumbnail.
     * Shapes seen: accountPhoto.thumbnails[], accountPhoto.thumbnail
     * .thumbnails[], avatar/photo/profilePhoto variants, and the
     * view-model image.sources[] form.
     */
    static String accountPhotoUrl(JSONObject node) {
        if (node == null) {
            return null;
        }
        String[] keys = {"accountPhoto", "avatar", "photo",
                "profilePhoto", "accountAvatar", "image"};
        for (String key : keys) {
            String url = thumbArrayUrl(node.optJSONObject(key));
            if (url != null && !url.isEmpty()) {
                return url;
            }
        }
        return null;
    }

    private static String thumbArrayUrl(JSONObject photo) {
        if (photo == null) {
            return null;
        }
        JSONArray thumbs = photo.optJSONArray("thumbnails");
        if (thumbs == null) {
            JSONObject nested = photo.optJSONObject("thumbnail");
            if (nested != null) {
                thumbs = nested.optJSONArray("thumbnails");
            }
        }
        if (thumbs == null) {
            thumbs = photo.optJSONArray("sources");
        }
        if (thumbs == null || thumbs.length() == 0) {
            String direct = photo.optString("url");
            return direct.isEmpty() ? null : direct;
        }
        String best = null;
        int bestWidth = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject thumb = thumbs.optJSONObject(i);
            if (thumb == null) {
                continue;
            }
            String url = thumb.optString("url");
            int width = thumb.optInt("width", i);
            if (!url.isEmpty() && width >= bestWidth) {
                bestWidth = width;
                best = url;
            }
        }
        return best;
    }

    private static void collectAccountItems(Object node, List<JSONObject> out, int depth) {
        if (node == null || depth > 14) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject item = o.optJSONObject("accountItem");
            if (item != null) {
                out.add(item);
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectAccountItems(o.opt(names.optString(i)), out, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectAccountItems(a.opt(i), out, depth + 1);
            }
        }
    }

    private static JSONObject findObject(Object node, String key, int depth) {
        if (node == null || depth > 14) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject found = o.optJSONObject(key);
            if (found != null) {
                return found;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    JSONObject result = findObject(o.opt(names.optString(i)), key, depth + 1);
                    if (result != null) {
                        return result;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject result = findObject(a.opt(i), key, depth + 1);
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------- requests

    private static Page searchPage(String query, String continuation) throws Exception {
        JSONObject body = webBody();
        if (continuation != null) {
            body.put("continuation", continuation);
        } else {
            body.put("query", query);
        }
        return applyAiFilter(parsePage(post("search", body)));
    }

    private static Page nextPage(String videoId) throws Exception {
        JSONObject body = webBody();
        body.put("videoId", videoId);
        JSONObject root = post("next", body);
        Page page = applyAiFilter(parsePage(root));
        page.meta = parseWatchMeta(root);
        return page;
    }

    /** Views/date/likes/description/channel facts from a next response. */
    private static WatchMeta parseWatchMeta(JSONObject root) {
        WatchMeta meta = new WatchMeta();
        JSONObject primary = findObject(root, "videoPrimaryInfoRenderer", 0);
        if (primary != null) {
            JSONObject viewCount = primary.optJSONObject("viewCount");
            JSONObject renderer = viewCount == null ? null
                    : viewCount.optJSONObject("videoViewCountRenderer");
            if (renderer != null) {
                meta.viewsText = text(renderer.optJSONObject("viewCount"));
            }
            meta.dateText = text(primary.optJSONObject("dateText"));
            if (meta.dateText.isEmpty()) {
                meta.dateText = text(primary.optJSONObject("relativeDateText"));
            }
        }
        JSONObject like = findObject(root, "segmentedLikeDislikeButtonViewModel", 0);
        if (like != null) {
            meta.likeText = findLikeTitle(like, 0);
        }
        JSONObject secondary = findObject(root, "videoSecondaryInfoRenderer", 0);
        if (secondary != null) {
            JSONObject attributed = secondary.optJSONObject("attributedDescription");
            if (attributed != null) {
                meta.description = cleanText(safeStr(attributed, "content"));
            }
            if (meta.description.isEmpty()) {
                meta.description = text(secondary.optJSONObject("description"));
            }
            JSONObject owner = secondary.optJSONObject("owner");
            JSONObject ownerRenderer = owner == null ? null
                    : owner.optJSONObject("videoOwnerRenderer");
            if (ownerRenderer != null) {
                meta.channelAvatarUrl =
                        firstThumbUrl(ownerRenderer.optJSONObject("thumbnail"));
                meta.subscriberText =
                        text(ownerRenderer.optJSONObject("subscriberCountText"));
                String browseId = findBrowseId(ownerRenderer, 0);
                if (browseId != null) {
                    meta.channelId = browseId;
                }
            }
        }
        return meta;
    }

    /** First button title inside the like/dislike view model, e.g. "19M". */
    private static String findLikeTitle(Object node, int depth) {
        if (node == null || depth > 10) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject button = o.optJSONObject("buttonViewModel");
            if (button != null) {
                String title = button.optString("title");
                if (!title.isEmpty()) {
                    return title;
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findLikeTitle(o.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findLikeTitle(a.opt(i), depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    /** First channel browseId ("UC...") anywhere under a node. */
    private static String findBrowseId(Object node, int depth) {
        if (node == null || depth > 12) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject browse = o.optJSONObject("browseEndpoint");
            if (browse != null) {
                String id = browse.optString("browseId");
                if (id.startsWith("UC") && id.length() >= 20) {
                    return id;
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findBrowseId(o.opt(names.optString(i)), depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findBrowseId(a.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** First avatar image URL anywhere under a node. */
    private static String findAvatarUrl(Object node, int depth) {
        if (node == null || depth > 12) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONArray sources = o.optJSONArray("sources");
            if (sources != null && sources.length() > 0) {
                JSONObject first = sources.optJSONObject(0);
                String url = first == null ? "" : first.optString("url");
                if (url.contains("googleusercontent") || url.contains("ggpht")) {
                    return url;
                }
            }
            String thumb = firstThumbUrl(o);
            if (!thumb.isEmpty()
                    && (thumb.contains("googleusercontent") || thumb.contains("ggpht"))) {
                return thumb;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findAvatarUrl(o.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findAvatarUrl(a.opt(i), depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    /** First plain-text value containing a word, e.g. "1.2M subscribers". */
    private static String findTextContaining(Object node, String word, int depth) {
        if (node == null || depth > 14) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String content = cleanText(safeStr(o, "content"));
            if (content.toLowerCase(Locale.US).contains(word)) {
                return content;
            }
            String simple = cleanText(safeStr(o, "simpleText"));
            if (simple.toLowerCase(Locale.US).contains(word)) {
                return simple;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found =
                            findTextContaining(o.opt(names.optString(i)), word, depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findTextContaining(a.opt(i), word, depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static String firstThumbUrl(JSONObject holder) {
        if (holder == null) {
            return "";
        }
        JSONArray thumbs = holder.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) {
            return "";
        }
        // Smallest is plenty for an avatar and keeps downloads tiny.
        JSONObject first = thumbs.optJSONObject(0);
        return first == null ? "" : first.optString("url");
    }

    private static PlayerResult playerSync(String videoId, int clientIndex) throws Exception {
        String[] client = PLAYER_CLIENTS[clientIndex];
        String visitor = visitorData();
        String body = "{\"context\":{\"client\":{"
                + "\"clientName\":\"" + client[0] + "\","
                + "\"clientVersion\":\"" + client[1] + "\","
                + client[4] + ","
                + "\"hl\":\"en\",\"gl\":\"IN\",\"utcOffsetMinutes\":330"
                + (visitor != null ? ",\"visitorData\":\"" + visitor + "\"" : "")
                + "}},"
                + "\"videoId\":\"" + videoId + "\","
                + "\"playbackContext\":{\"contentPlaybackContext\":"
                + "{\"html5Preference\":\"HTML5_PREF_WANTS\"}},"
                + "\"contentCheckOk\":true,\"racyCheckOk\":true}";
        Map<String, String> headers = headers(client[3], client[2], client[1], visitor);
        String endpoint = API + "player?prettyPrint=false";
        if ("VISIONOS".equals(client[0])) {
            endpoint += "&t=" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        JSONObject root = new JSONObject(Http.postJson(endpoint, body, headers));
        JSONObject status = root.optJSONObject("playabilityStatus");
        String state = status == null ? "" : status.optString("status");
        if (!"OK".equals(state)) {
            String reason = status == null ? "" : status.optString("reason");
            throw new IOException(reason.isEmpty() ? "Video unavailable" : reason);
        }
        PlayerResult result = new PlayerResult();
        result.videoId = videoId;
        result.clientName = client[0];
        result.clientUserAgent = client[3];
        JSONObject details = root.optJSONObject("videoDetails");
        if (details != null) {
            result.title = details.optString("title");
            result.author = details.optString("author");
            result.channelId = details.optString("channelId");
            result.description = details.optString("shortDescription");
            result.viewCount = details.optString("viewCount");
            result.durationMs = details.optLong("lengthSeconds") * 1000L;
            JSONObject tracking = root.optJSONObject("playbackTracking");
            if (tracking != null) {
                JSONObject play = tracking.optJSONObject("videostatsPlaybackUrl");
                JSONObject watch = tracking.optJSONObject("videostatsWatchtimeUrl");
                result.playbackStatsUrl = play == null ? null
                        : play.optString("baseUrl", null);
                result.watchtimeStatsUrl = watch == null ? null
                        : watch.optString("baseUrl", null);
            }
        }
        JSONObject streaming = root.optJSONObject("streamingData");
        if (streaming != null) {
            parseFormats(streaming.optJSONArray("adaptiveFormats"), result.adaptive, false,
                    client);
            parseFormats(streaming.optJSONArray("formats"), result.progressive, true,
                    client);
        }
        JSONObject captions = root.optJSONObject("captions");
        JSONObject tracklist = captions == null ? null
                : captions.optJSONObject("playerCaptionsTracklistRenderer");
        JSONArray captionTracks = tracklist == null ? null
                : tracklist.optJSONArray("captionTracks");
        if (captionTracks != null) {
            for (int i = 0; i < captionTracks.length(); i++) {
                JSONObject o = captionTracks.optJSONObject(i);
                if (o == null || o.optString("baseUrl").isEmpty()) {
                    continue;
                }
                CaptionTrack track = new CaptionTrack();
                track.baseUrl = o.optString("baseUrl");
                track.languageCode = o.optString("languageCode");
                track.name = text(o.optJSONObject("name"));
                if (track.name.isEmpty()) {
                    track.name = track.languageCode;
                }
                track.autoGenerated = "asr".equals(o.optString("kind"));
                result.captions.add(track);
            }
        }
        if (result.adaptive.isEmpty() && result.progressive.isEmpty()) {
            throw new IOException("No playable streams");
        }
        if (result.durationMs <= 0 && !result.adaptive.isEmpty()) {
            result.durationMs = result.adaptive.get(0).approxDurationMs;
        }
        return result;
    }

    private static void parseFormats(JSONArray array, List<StreamFormat> out,
                                     boolean progressive, String[] client) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String url = o.optString("url");
            if (url.isEmpty()) {
                continue; // signature-ciphered format, not directly usable
            }
            StreamFormat f = new StreamFormat();
            f.itag = o.optInt("itag");
            f.url = url;
            f.mimeType = o.optString("mimeType");
            int semi = f.mimeType.indexOf(';');
            f.containerMime = (semi >= 0 ? f.mimeType.substring(0, semi) : f.mimeType).trim();
            f.codec = codecOf(f.mimeType);
            f.width = o.optInt("width");
            f.height = o.optInt("height");
            f.fps = o.optInt("fps");
            f.bitrate = o.optLong("bitrate");
            if (f.bitrate <= 0) {
                f.bitrate = o.optLong("averageBitrate");
            }
            f.approxDurationMs = o.optLong("approxDurationMs");
            f.contentLength = o.optLong("contentLength");
            f.clientName = client[0];
            f.clientUserAgent = client[3];
            f.audioSampleRate = o.optInt("audioSampleRate");
            f.audioChannels = o.optInt("audioChannels");
            JSONObject audioTrack = o.optJSONObject("audioTrack");
            if (audioTrack != null) {
                f.audioTrackId = audioTrack.optString("id");
                f.audioLabel = audioTrack.optString("displayName");
                f.audioIsDefault = audioTrack.optBoolean("audioIsDefault");
            }
            JSONObject init = o.optJSONObject("initRange");
            JSONObject index = o.optJSONObject("indexRange");
            if (init != null) {
                f.initStart = init.optLong("start", -1);
                f.initEnd = init.optLong("end", -1);
            }
            if (index != null) {
                f.indexStart = index.optLong("start", -1);
                f.indexEnd = index.optLong("end", -1);
            }
            f.hasVideo = f.containerMime.startsWith("video");
            f.hasAudio = f.containerMime.startsWith("audio") || o.has("audioQuality");
            if (progressive) {
                f.hasVideo = true;
                f.hasAudio = true;
            }
            out.add(f);
        }
    }

    private static String codecOf(String mimeType) {
        if (mimeType == null) {
            return null;
        }
        int start = mimeType.indexOf("codecs=\"");
        if (start < 0) {
            return null;
        }
        start += "codecs=\"".length();
        int end = mimeType.indexOf('"', start);
        if (end < 0) {
            return null;
        }
        String codecs = mimeType.substring(start, end);
        int comma = codecs.indexOf(',');
        return (comma >= 0 ? codecs.substring(0, comma) : codecs).trim();
    }

    // --------------------------------------------------------------- parsing

    /**
     * Harvests every video item in a browse/search/next response, whatever
     * renderer shape the server chose, plus the continuation token.
     */
    static Page parsePage(JSONObject root) {
        Page page = new Page();
        Set<String> seen = new HashSet<String>();
        harvest(root, page, seen, 0);
        // Stamp Made-with-AI / Auto-dubbed onto the meta line here,
        // at the one harvest every surface shares (Home, Search,
        // Channel, Up Next). Filtering itself is per-surface
        // (applyAiFilter) so a post's shared video or a playlist the
        // user opened on purpose is never silently dropped.
        DiscoveryApi.annotateAi(root, page.videos);
        return page;
    }

    /**
     * AI Filter for feed-shaped pages (Home/Search/Channel/Up Next/
     * Subscriptions): drops positively AI-labelled cards when the
     * switch is on, keeps everything else, continuation untouched so
     * paging continues past a filtered page.
     */
    static Page applyAiFilter(Page page) {
        if (page == null || page.videos.isEmpty()) {
            return page;
        }
        List<VideoItem> kept = DiscoveryApi.filterAiCaptured(page.videos);
        if (kept.size() != page.videos.size()) {
            page.videos.clear();
            page.videos.addAll(kept);
        }
        return page;
    }

    /**
     * One Up Next continuation page through the shared harvest, so
     * AI labels/filtering and renderer shapes match the first page.
     * (PlaybackService still harvests its own background-advance
     * continuation; that path needs the same filter there.)
     */
    public static void upNextContinuation(final String token,
                                          final Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject root;
                    if (signedIn()) {
                        JSONObject extra = new JSONObject();
                        extra.put("continuation", token);
                        root = signedPost("next", extra);
                    } else {
                        JSONObject body = webBody();
                        body.put("continuation", token);
                        root = post("next", body);
                    }
                    deliver(cb, applyAiFilter(parsePage(root)));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static void harvest(Object node, Page page, Set<String> seen, int depth) {
        if (node == null || depth > 16 || page.videos.size() >= 80) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            VideoItem item = null;
            if (o.has("videoRenderer")) {
                item = fromRenderer(o.optJSONObject("videoRenderer"));
            } else if (o.has("gridVideoRenderer")) {
                item = fromRenderer(o.optJSONObject("gridVideoRenderer"));
            } else if (o.has("compactVideoRenderer")) {
                item = fromRenderer(o.optJSONObject("compactVideoRenderer"));
            } else if (o.has("lockupViewModel")) {
                item = fromLockup(o.optJSONObject("lockupViewModel"));
            } else if (o.has("tileRenderer")) {
                // TV-client home/subs shelves carry tileRenderer.
                item = fromTile(o.optJSONObject("tileRenderer"));
            } else if (o.has("videoWithContextRenderer")) {
                item = fromRenderer(
                        o.optJSONObject("videoWithContextRenderer"));
            } else if (o.has("playlistVideoRenderer")) {
                item = fromRenderer(o.optJSONObject("playlistVideoRenderer"));
            }
            if (item != null && item.id != null && item.id.length() == 11
                    && seen.add(item.id)) {
                page.videos.add(item);
            }
            if (page.continuation == null && o.has("continuationItemRenderer")) {
                JSONObject endpoint = o.optJSONObject("continuationItemRenderer");
                JSONObject command = endpoint == null ? null
                        : endpoint.optJSONObject("continuationEndpoint");
                JSONObject cont = command == null ? null
                        : command.optJSONObject("continuationCommand");
                if (cont != null) {
                    String token = cont.optString("token");
                    if (!token.isEmpty()) {
                        page.continuation = token;
                    }
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvest(o.opt(names.optString(i)), page, seen, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                harvest(a.opt(i), page, seen, depth + 1);
            }
        }
    }

    private static VideoItem fromRenderer(JSONObject r) {
        if (r == null) {
            return null;
        }
        String id = r.optString("videoId");
        if (id.isEmpty()) {
            return null;
        }
        String channel = text(r.optJSONObject("ownerText"));
        if (channel.isEmpty()) {
            channel = text(r.optJSONObject("longBylineText"));
        }
        if (channel.isEmpty()) {
            channel = text(r.optJSONObject("shortBylineText"));
        }
        String views = text(r.optJSONObject("shortViewCountText"));
        if (views.isEmpty()) {
            views = text(r.optJSONObject("viewCountText"));
        }
        String when = text(r.optJSONObject("publishedTimeText"));
        VideoItem item = new VideoItem(id, text(r.optJSONObject("title")), channel,
                joinMeta(views, when), text(r.optJSONObject("lengthText")));
        String browseId = findBrowseId(r.optJSONObject("ownerText"), 0);
        if (browseId == null) {
            browseId = findBrowseId(r.optJSONObject("longBylineText"), 0);
        }
        if (browseId == null) {
            browseId = findBrowseId(r.optJSONObject("shortBylineText"), 0);
        }
        if (browseId != null) {
            item.channelId = browseId;
        }
        JSONObject avatarHolder =
                r.optJSONObject("channelThumbnailSupportedRenderers");
        JSONObject avatarRenderer = avatarHolder == null ? null
                : avatarHolder.optJSONObject("channelThumbnailWithLinkRenderer");
        if (avatarRenderer != null) {
            item.channelAvatarUrl =
                    firstThumbUrl(avatarRenderer.optJSONObject("thumbnail"));
            if (item.channelId.isEmpty()) {
                String fromAvatar = findBrowseId(avatarRenderer, 0);
                if (fromAvatar != null) {
                    item.channelId = fromAvatar;
                }
            }
        }
        return item;
    }

    /** TV tile: contentId + metadata.tileMetadataRenderer lines. */
    private static VideoItem fromTile(JSONObject tile) {
        if (tile == null) {
            return null;
        }
        String id = tile.optString("contentId");
        if (id.length() != 11) {
            JSONObject endpoint = findObject(tile, "watchEndpoint", 0);
            id = endpoint == null ? "" : endpoint.optString("videoId");
        }
        if (id.length() != 11) {
            return null;
        }
        JSONObject metaHolder = tile.optJSONObject("metadata");
        JSONObject meta = metaHolder == null ? null
                : metaHolder.optJSONObject("tileMetadataRenderer");
        String title = meta == null ? ""
                : text(meta.optJSONObject("title"));
        String channel = "";
        String line = "";
        JSONArray lines = meta == null ? null : meta.optJSONArray("lines");
        if (lines != null) {
            for (int i = 0; i < lines.length(); i++) {
                JSONObject lineObj = lines.optJSONObject(i);
                JSONObject renderer = lineObj == null ? null
                        : lineObj.optJSONObject("lineRenderer");
                JSONArray items = renderer == null ? null
                        : renderer.optJSONArray("items");
                if (items == null) {
                    continue;
                }
                StringBuilder text = new StringBuilder();
                for (int j = 0; j < items.length(); j++) {
                    JSONObject itemObj = items.optJSONObject(j);
                    JSONObject itemRenderer = itemObj == null ? null
                            : itemObj.optJSONObject("lineItemRenderer");
                    String part = itemRenderer == null ? ""
                            : text(itemRenderer.optJSONObject("text"));
                    if (!part.isEmpty()) {
                        if (text.length() > 0) {
                            text.append(" - ");
                        }
                        text.append(part);
                    }
                }
                if (i == 0) {
                    channel = text.toString();
                } else if (line.isEmpty()) {
                    line = text.toString();
                }
            }
        }
        VideoItem item = new VideoItem(id, title, channel, line, "");
        String browseId = findBrowseId(tile, 0);
        if (browseId != null && browseId.startsWith("UC")) {
            item.channelId = browseId;
        }
        return item;
    }

    private static VideoItem fromLockup(JSONObject lockup) {
        if (lockup == null) {
            return null;
        }
        String type = lockup.optString("contentType");
        if (!type.isEmpty() && !type.contains("VIDEO")) {
            return null;
        }
        String id = lockup.optString("contentId");
        if (id.isEmpty()) {
            return null;
        }
        String title = "";
        String channel = "";
        String meta = "";
        JSONObject metadata = lockup.optJSONObject("metadata");
        JSONObject metaVm = metadata == null ? null
                : metadata.optJSONObject("lockupMetadataViewModel");
        if (metaVm != null) {
            JSONObject titleObj = metaVm.optJSONObject("title");
            if (titleObj != null) {
                title = cleanText(safeStr(titleObj, "content"));
            }
            JSONObject rowsHolder = metaVm.optJSONObject("metadata");
            JSONObject contentMeta = rowsHolder == null ? null
                    : rowsHolder.optJSONObject("contentMetadataViewModel");
            JSONArray rows = contentMeta == null ? null
                    : contentMeta.optJSONArray("metadataRows");
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    JSONArray parts = row == null ? null : row.optJSONArray("metadataParts");
                    if (parts == null) {
                        continue;
                    }
                    StringBuilder line = new StringBuilder();
                    for (int j = 0; j < parts.length(); j++) {
                        JSONObject part = parts.optJSONObject(j);
                        JSONObject textObj = part == null ? null : part.optJSONObject("text");
                        String value = textObj == null ? "" : cleanText(safeStr(textObj, "content"));
                        if (!value.isEmpty()) {
                            if (line.length() > 0) {
                                line.append(" - ");
                            }
                            line.append(value);
                        }
                    }
                    if (i == 0) {
                        channel = line.toString();
                    } else if (line.length() > 0) {
                        meta = meta.isEmpty() ? line.toString() : meta + " - " + line;
                    }
                }
            }
        }
        VideoItem item = new VideoItem(id, title, channel, meta, lockupDuration(lockup));
        String browseId = findBrowseId(lockup, 0);
        if (browseId != null) {
            item.channelId = browseId;
        }
        item.channelAvatarUrl = findAvatarUrl(lockup, 0);
        return item;
    }

    private static String lockupDuration(JSONObject lockup) {
        JSONObject image = lockup.optJSONObject("contentImage");
        JSONObject thumb = image == null ? null : image.optJSONObject("thumbnailViewModel");
        JSONArray overlays = thumb == null ? null : thumb.optJSONArray("overlays");
        if (overlays == null) {
            return "";
        }
        for (int i = 0; i < overlays.length(); i++) {
            JSONObject overlay = overlays.optJSONObject(i);
            JSONObject bottom = overlay == null ? null
                    : overlay.optJSONObject("thumbnailBottomOverlayViewModel");
            JSONArray badges = bottom == null ? null : bottom.optJSONArray("badges");
            if (badges == null) {
                continue;
            }
            for (int j = 0; j < badges.length(); j++) {
                JSONObject badge = badges.optJSONObject(j);
                JSONObject vm = badge == null ? null
                        : badge.optJSONObject("thumbnailBadgeViewModel");
                String text = vm == null ? "" : vm.optString("text");
                if (text.matches("[0-9]+:[0-9]{2}(:[0-9]{2})?")) {
                    return text;
                }
            }
        }
        return "";
    }

    /** InnerTube text node: {"simpleText": ...} or {"runs": [{"text": ...}]}. */
    private static String text(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = cleanText(safeStr(node, "simpleText"));
        if (!simple.isEmpty()) {
            return simple;
        }
        JSONArray runs = node.optJSONArray("runs");
        if (runs == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                sb.append(safeStr(run, "text"));
            }
        }
        return cleanText(sb.toString());
    }

    private static String joinMeta(String a, String b) {
        if (a.isEmpty()) {
            return b;
        }
        return b.isEmpty() ? a : a + " - " + b;
    }

    // ---------------------------------------------------------------- helpers

    private static JSONObject webBody() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_VERSION);
        client.put("hl", appContext == null ? "en" : Settings.appLanguage(appContext));
        client.put("gl", appContext == null ? "IN" : Settings.contentCountry(appContext));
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

    private static JSONObject post(String path, JSONObject body) throws Exception {
        String visitor = visitorData();
        Map<String, String> h = headers(WEB_UA, "1", WEB_VERSION, visitor);
        if (signedIn() && !auth.oauthSession()) {
            // Cookie sessions personalize search and up-next too. TV-code
            // sessions keep these guest-shaped: the OAuth token belongs to
            // the TV client and the web context rejects it.
            h.putAll(auth.authHeaders("https://www.youtube.com"));
        }
        String text = Http.postJson(API + path + "?prettyPrint=false", body.toString(), h);
        return new JSONObject(text);
    }

    /** Signed-in browse: cookie sessions speak WEB, TV-code sessions speak TV. */
    private static JSONObject postAuthed(String path, JSONObject body) throws Exception {
        String visitor = visitorData();
        Map<String, String> h;
        if (auth != null && auth.oauthSession()) {
            h = headers(TV_UA, "7", TV_VERSION, visitor);
            h.put("Referer", "https://www.youtube.com/tv");
        } else {
            h = headers(WEB_UA, "1", WEB_VERSION, visitor);
        }
        if (signedIn()) {
            h.putAll(auth.authHeaders("https://www.youtube.com"));
        }
        String text = Http.postJson(API + path + "?prettyPrint=false", body.toString(), h);
        return new JSONObject(text);
    }

    /**
     * Signed POST on the exact path the device-proven Home/Subscriptions
     * feeds use (cookie=WEB, TV-code=TV identity, same headers/visitor).
     * AccountExtras' own signed path added a Referer and a separately
     * minted visitor and the notifications inbox 400'd on device while
     * the feeds loaded — one signed path for everything now.
     */
    public static JSONObject signedPost(String path, JSONObject extra)
            throws Exception {
        JSONObject body = authedBody();
        if (extra != null) {
            java.util.Iterator<String> keys = extra.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                body.put(key, extra.get(key));
            }
        }
        JSONObject root = postAuthed(path, body);
        JSONObject error = root.optJSONObject("error");
        if (error != null) {
            String message = error.optString("message");
            String status = error.optString("status");
            throw new IOException("HTTP " + error.optInt("code", 400)
                    + (status.isEmpty() ? "" : " " + status)
                    + (message.isEmpty() ? "" : ": " + message));
        }
        return root;
    }

    private static JSONObject authedBody() throws Exception {
        return auth != null && auth.oauthSession() ? tvBody() : webBody();
    }

    private static JSONObject tvBody() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "TVHTML5");
        client.put("clientVersion", TV_VERSION);
        client.put("hl", appContext == null ? "en" : Settings.appLanguage(appContext));
        client.put("gl", appContext == null ? "IN" : Settings.contentCountry(appContext));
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

    private static Map<String, String> headers(String ua, String clientId,
                                               String version, String visitor) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Content-Type", "application/json");
        h.put("User-Agent", ua);
        h.put("X-YouTube-Client-Name", clientId);
        h.put("X-YouTube-Client-Version", version);
        h.put("Origin", "https://www.youtube.com");
        if (visitor != null) {
            h.put("X-Goog-Visitor-Id", visitor);
        }
        return h;
    }

    private static String visitorData() {
        String cached = visitorData;
        if (cached != null) {
            return cached;
        }
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "WEB");
            client.put("clientVersion", WEB_VERSION);
            client.put("hl", appContext == null ? "en" : Settings.appLanguage(appContext));
            client.put("gl", appContext == null ? "IN" : Settings.contentCountry(appContext));
            client.put("utcOffsetMinutes", 330);
            JSONObject context = new JSONObject();
            context.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", context);
            String text = Http.postJson(API + "visitor_id?prettyPrint=false", body.toString(),
                    headers(WEB_UA, "1", WEB_VERSION, null));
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

    private static void addAll(Page page, Set<String> seen, List<VideoItem> items, int cap) {
        for (VideoItem item : items) {
            if (page.videos.size() >= cap) {
                return;
            }
            if (seen.add(item.id)) {
                page.videos.add(item);
            }
        }
    }

    private static int total(List<List<VideoItem>> buckets) {
        int n = 0;
        for (List<VideoItem> bucket : buckets) {
            n += bucket.size();
        }
        return n;
    }

    private static <T> void deliver(final Callback<T> cb, final T result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final Callback<?> cb, Exception e) {
        final String message = e.getMessage() == null ? "Network error" : e.getMessage();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
