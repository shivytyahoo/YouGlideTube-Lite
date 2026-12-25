package io.github.shivytyahoo.youglidetube.lite.core;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Shorts feed, hand-written for Lite.
 *
 * Method (proven in the main app, rewritten here): there is no browse id
 * for Shorts — FEshorts answers HTTP 400 on every client. The feed is the
 * reel sequence: POST reel/reel_watch_sequence with the seedless first
 * page token, then follow the continuation each page returns. Entries
 * carry only a video id and a poster; title, channel and counts come
 * per reel from POST reel/reel_item_watch (the WEB overlay), and the
 * streams themselves come from the normal InnerTube player ladder.
 *
 * The IOS client answers the sequence with a small page (ids and
 * posters only); ANDROID is the fallback when IOS returns nothing.
 * The sequence is asked guest-shaped even when signed in, the same way
 * the main app asks it: no cookie and no authorization ride along, so
 * the feed works identically signed in or out. Personalisation of the
 * Shorts feed is therefore not claimed here.
 */
public final class ShortsApi {

    /** One Short: the shared video item plus overlay facts, filled in late. */
    public static final class Short {
        public final VideoItem item;
        /** Portrait poster from the sequence entry; may be empty. */
        public String posterUrl = "";
        /** Pre-formatted counts from the overlay, e.g. "4.8K"; may be empty. */
        public String likeText = "";
        public String commentText = "";
        /** True once reel_item_watch has answered for this reel. */
        public boolean overlayLoaded;
        /** Subscription state when the overlay knew it; null = unknown. */
        public Boolean subscribed;
        /** "LIKE" / "DISLIKE" / "INDIFFERENT" when known, else "". */
        public String likeStatus = "";

        public Short(VideoItem item) {
            this.item = item;
        }
    }

    /** One page of Shorts plus the opaque token for the next page. */
    public static final class Page {
        public final List<Short> shorts = new ArrayList<Short>();
        /** Pass back to {@link #feed} unchanged; null when exhausted. */
        public String continuation;
    }

    private static final String API = "https://www.youtube.com/youtubei/v1/";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";
    /** The seedless first page: one entry plus the continuation of the rest. */
    private static final String INITIAL_SEQUENCE = "CA8%3D";
    private static final int MAX_PAGE = 40;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String visitorData;
    private static volatile String visitorLocale = "";

    private ShortsApi() {
    }

    /**
     * One page of the Shorts feed. Pass null for the first page, then the
     * previous page's continuation. Guest-safe; callback on the main thread.
     */
    public static void feed(final String continuation,
                            final InnerTube.Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, feedSync(continuation));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * The Shorts that follow one seed video (for opening Shorts from a
     * shelf or a link). The response never contains the seed itself, so
     * the caller prepends the seed item when it wants it first.
     */
    public static void feedFromVideo(final String videoId,
                                     final InnerTube.Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, sequenceSync(seedParams(videoId), null));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Title, channel, avatar and counts for one reel, merged into
     * {@code target} in place. Best-effort: on error the item keeps
     * whatever the player response later fills in.
     */
    public static void overlay(final Short target,
                               final InnerTube.Callback<Short> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    JSONObject playerRequest = new JSONObject();
                    playerRequest.put("videoId", target.item.id);
                    playerRequest.put("contentCheckOk", true);
                    playerRequest.put("racyCheckOk", true);
                    body.put("playerRequest", playerRequest);
                    body.put("disablePlayerResponse", true);
                    JSONObject root = post("reel/reel_item_watch", body,
                            WEB_UA, "1", WEB_VERSION);
                    parseOverlay(root, target);
                    target.overlayLoaded = true;
                    deliver(cb, target);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    // ------------------------------------------------------------- sequence

    private static Page feedSync(String continuation) throws Exception {
        if (continuation == null) {
            return sequenceSync(INITIAL_SEQUENCE, null);
        }
        // The continuation belongs to the client that issued it; the
        // prefix keeps that pairing without exposing it to callers.
        if (continuation.startsWith("a:")) {
            return sequenceSync(continuation.substring(2), "ANDROID");
        }
        String token = continuation.startsWith("i:")
                ? continuation.substring(2) : continuation;
        return sequenceSync(token, "IOS");
    }

    /**
     * @param onlyClient "IOS"/"ANDROID" to stay on one client (a
     *                   continuation page), or null for the first page,
     *                   where IOS is tried first and ANDROID is the
     *                   fallback when IOS answers empty or fails.
     */
    private static Page sequenceSync(String sequenceParams, String onlyClient)
            throws Exception {
        if (onlyClient == null || "IOS".equals(onlyClient)) {
            try {
                Page page = sequenceAs("IOS", sequenceParams);
                if (!page.shorts.isEmpty()) {
                    return page;
                }
                if (onlyClient != null) {
                    return page;
                }
            } catch (Exception e) {
                if (onlyClient != null) {
                    throw e;
                }
                Diagnostics.log("Shorts IOS sequence failed, trying ANDROID: "
                        + e.getMessage());
            }
        }
        Page page = sequenceAs("ANDROID", sequenceParams);
        if (page.shorts.isEmpty() && onlyClient == null) {
            throw new IOException("No Shorts returned");
        }
        return page;
    }

    private static Page sequenceAs(String client, String sequenceParams)
            throws Exception {
        JSONObject body;
        String ua;
        String clientId;
        String version;
        if ("IOS".equals(client)) {
            version = "21.03.1";
            clientId = "5";
            ua = "com.google.ios.youtube/21.03.1 "
                    + "(iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)";
            body = clientBody(client, version);
            JSONObject c = body.getJSONObject("context").getJSONObject("client");
            c.put("deviceMake", "Apple");
            c.put("deviceModel", "iPhone16,2");
            c.put("osName", "iPhone");
            c.put("osVersion", "18.2.22C152");
        } else {
            version = "21.03.38";
            clientId = "3";
            ua = "com.google.android.youtube/21.03.38 "
                    + "(Linux; U; Android 14) gzip";
            body = clientBody(client, version);
            JSONObject c = body.getJSONObject("context").getJSONObject("client");
            c.put("deviceMake", "Google");
            c.put("deviceModel", "Pixel 6 Pro");
            c.put("osName", "Android");
            c.put("osVersion", "14");
            c.put("androidSdkVersion", 34);
        }
        body.put("sequenceParams", sequenceParams);
        JSONObject root = post("reel/reel_watch_sequence", body, ua, clientId, version);
        return parseSequence(root, "IOS".equals(client) ? "i:" : "a:");
    }

    private static Page parseSequence(JSONObject root, String prefix) {
        Page page = new Page();
        Set<String> seen = new HashSet<String>();
        JSONArray entries = root.optJSONArray("entries");
        if (entries != null) {
            for (int i = 0; i < entries.length() && page.shorts.size() < MAX_PAGE; i++) {
                JSONObject entry = entries.optJSONObject(i);
                JSONObject command = entry == null ? null
                        : entry.optJSONObject("command");
                JSONObject endpoint = command == null ? null
                        : command.optJSONObject("reelWatchEndpoint");
                if (endpoint == null || isAd(endpoint)) {
                    continue;
                }
                String id = endpoint.optString("videoId");
                if (id.length() != 11 || !seen.add(id)) {
                    continue;
                }
                Short item = new Short(new VideoItem(id, "", "", "", ""));
                item.posterUrl = largestThumb(endpoint.optJSONObject("thumbnail"));
                page.shorts.add(item);
            }
        }
        // App clients answer with a bare token; WEB wraps it in an endpoint.
        String continuation = root.optString("continuation");
        if (continuation.isEmpty()) {
            JSONObject endpoint = root.optJSONObject("continuationEndpoint");
            JSONObject command = endpoint == null ? null
                    : endpoint.optJSONObject("continuationCommand");
            if (command != null) {
                continuation = command.optString("token");
            }
            if (continuation.isEmpty() && endpoint != null) {
                JSONObject sequence = endpoint.optJSONObject("reelWatchSequenceEndpoint");
                if (sequence != null) {
                    continuation = sequence.optString("sequenceParams");
                }
            }
        }
        java.util.List<VideoItem> items =
                new java.util.ArrayList<VideoItem>();
        for (Short shortItem : page.shorts) {
            items.add(shortItem.item);
        }
        DiscoveryApi.annotateAi(root, items);
        page.continuation = continuation.isEmpty() ? null : prefix + continuation;
        return page;
    }

    /** Ad creatives ride the sequence; they carry no overlay and must not play. */
    private static boolean isAd(JSONObject endpoint) {
        if ("REEL_VIDEO_TYPE_AD".equals(endpoint.optString("videoType"))) {
            return true;
        }
        JSONObject adParams = endpoint.optJSONObject("adClientParams");
        return adParams != null && adParams.optBoolean("isAd");
    }

    /** Protobuf {1: videoId}, base64url — the only accepted seed shape. */
    private static String seedParams(String videoId) {
        byte[] id = videoId.getBytes(StandardCharsets.UTF_8);
        byte[] proto = new byte[id.length + 2];
        proto[0] = 0x0A; // field 1, length-delimited
        proto[1] = (byte) id.length;
        System.arraycopy(id, 0, proto, 2, id.length);
        return Base64.encodeToString(proto,
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    // -------------------------------------------------------------- overlay

    /**
     * Reads the WEB overlay view models first (channel bar, title,
     * like/comment buttons), then the older renderer shape other
     * clients answer with. Every field is optional; missing facts stay
     * empty and the player response fills title/channel later.
     */
    private static void parseOverlay(JSONObject root, Short target) {
        JSONObject overlayHolder = root.optJSONObject("overlay");
        JSONObject overlay = overlayHolder == null ? null
                : overlayHolder.optJSONObject("reelPlayerOverlayRenderer");
        if (overlay != null) {
            parseViewModelOverlay(overlay, target);
            parseLegacyOverlay(overlay, target);
        }
        // Subscription and like state ride the framework updates.
        JSONObject updates = root.optJSONObject("frameworkUpdates");
        JSONObject batch = updates == null ? null
                : updates.optJSONObject("entityBatchUpdate");
        JSONArray mutations = batch == null ? null : batch.optJSONArray("mutations");
        if (mutations != null) {
            for (int i = 0; i < mutations.length(); i++) {
                JSONObject mutation = mutations.optJSONObject(i);
                JSONObject payload = mutation == null ? null
                        : mutation.optJSONObject("payload");
                if (payload == null) {
                    continue;
                }
                JSONObject sub = payload.optJSONObject("subscriptionStateEntity");
                if (sub != null && sub.has("subscribed")) {
                    target.subscribed = sub.optBoolean("subscribed");
                }
                JSONObject like = payload.optJSONObject("likeStatusEntity");
                if (like != null) {
                    String status = like.optString("likeStatus");
                    if (!status.isEmpty()) {
                        target.likeStatus = status;
                    }
                }
            }
        }
    }

    private static void parseViewModelOverlay(JSONObject overlay, Short target) {
        JSONObject playerOverlay = overlay.optJSONObject("playerOverlay");
        JSONObject vm = playerOverlay == null ? null
                : playerOverlay.optJSONObject("reelPlayerOverlayViewModel");
        if (vm == null) {
            return;
        }
        JSONObject metapanel = vm.optJSONObject("metapanel");
        JSONObject metapanelVm = metapanel == null ? null
                : metapanel.optJSONObject("reelMetapanelViewModel");
        JSONArray items = metapanelVm == null ? null
                : metapanelVm.optJSONArray("metadataItems");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                JSONObject titleVm = item.optJSONObject("shortsVideoTitleViewModel");
                if (titleVm != null) {
                    JSONObject text = titleVm.optJSONObject("text");
                    String title = text == null ? "" : clean(text.optString("content"));
                    if (!title.isEmpty()) {
                        target.item.title = title;
                    }
                }
                JSONObject channelBar = item.optJSONObject("reelChannelBarViewModel");
                if (channelBar != null) {
                    JSONObject name = channelBar.optJSONObject("channelName");
                    String channel = name == null ? ""
                            : clean(name.optString("content"));
                    if (!channel.isEmpty()) {
                        target.item.channel = channel;
                    }
                    String browseId = findBrowseId(channelBar, 0);
                    if (browseId != null) {
                        target.item.channelId = browseId;
                    }
                    String avatar = findAvatarUrl(channelBar, 0);
                    if (!avatar.isEmpty()) {
                        target.item.channelAvatarUrl = avatar;
                    }
                }
            }
        }
        JSONObject actionBar = vm.optJSONObject("actionBar");
        JSONObject actionBarVm = actionBar == null ? null
                : actionBar.optJSONObject("reelActionBarViewModel");
        JSONArray buttons = actionBarVm == null ? null
                : actionBarVm.optJSONArray("buttonViewModels");
        if (buttons != null) {
            for (int i = 0; i < buttons.length(); i++) {
                JSONObject button = buttons.optJSONObject(i);
                if (button == null) {
                    continue;
                }
                JSONObject likeVm = button.optJSONObject("likeButtonViewModel");
                if (likeVm != null) {
                    JSONObject toggle = likeVm.optJSONObject("toggleButtonViewModel");
                    JSONObject inner = toggle == null ? null
                            : toggle.optJSONObject("toggleButtonViewModel");
                    JSONObject def = inner == null ? null
                            : inner.optJSONObject("defaultButtonViewModel");
                    JSONObject defButton = def == null ? null
                            : def.optJSONObject("buttonViewModel");
                    String count = defButton == null ? ""
                            : clean(defButton.optString("title"));
                    if (!count.isEmpty()) {
                        target.likeText = count;
                    }
                    continue;
                }
                JSONObject plain = button.optJSONObject("buttonViewModel");
                if (plain != null
                        && "SHORTS_COMMENT".equals(plain.optString("iconName"))) {
                    String count = clean(plain.optString("title"));
                    if (!count.isEmpty()) {
                        target.commentText = count;
                    }
                }
            }
        }
    }

    private static void parseLegacyOverlay(JSONObject overlay, Short target) {
        JSONObject headerHolder = overlay.optJSONObject("reelPlayerHeaderSupportedRenderers");
        JSONObject header = headerHolder == null ? null
                : headerHolder.optJSONObject("reelPlayerHeaderRenderer");
        if (header != null) {
            if (target.item.title.isEmpty()) {
                target.item.title = text(header.optJSONObject("reelTitleText"));
            }
            if (target.item.channel.isEmpty()) {
                target.item.channel = text(header.optJSONObject("channelTitleText"));
            }
            if (target.item.channelId.isEmpty()) {
                JSONObject nav = header.optJSONObject("channelNavigationEndpoint");
                JSONObject browse = nav == null ? null
                        : nav.optJSONObject("browseEndpoint");
                String browseId = browse == null ? "" : browse.optString("browseId");
                if (browseId.startsWith("UC")) {
                    target.item.channelId = browseId;
                }
            }
            if (target.item.channelAvatarUrl.isEmpty()) {
                target.item.channelAvatarUrl =
                        largestThumb(header.optJSONObject("channelThumbnail"));
            }
        }
        JSONObject likeHolder = overlay.optJSONObject("likeButton");
        JSONObject like = likeHolder == null ? null
                : likeHolder.optJSONObject("likeButtonRenderer");
        if (like != null && target.likeText.isEmpty()) {
            target.likeText = text(like.optJSONObject("likeCountText"));
        }
        JSONObject subscribe = overlay.optJSONObject("subscribeButtonRenderer");
        if (subscribe != null) {
            if (target.item.channelId.isEmpty()) {
                String channelId = subscribe.optString("channelId");
                if (channelId.startsWith("UC")) {
                    target.item.channelId = channelId;
                }
            }
            if (target.subscribed == null && subscribe.has("subscribed")) {
                target.subscribed = subscribe.optBoolean("subscribed");
            }
        }
        JSONObject commentsHolder = overlay.optJSONObject("viewCommentsButton");
        JSONObject comments = commentsHolder == null ? null
                : commentsHolder.optJSONObject("buttonRenderer");
        if (comments != null && target.commentText.isEmpty()) {
            target.commentText = text(comments.optJSONObject("text"));
        }
    }

    // -------------------------------------------------------------- helpers

    private static JSONObject webBody() throws Exception {
        return clientBody("WEB", WEB_VERSION);
    }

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

    private static JSONObject post(String path, JSONObject body, String ua,
                                   String clientId, String version) throws Exception {
        String visitor = visitorData();
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", ua);
        headers.put("X-YouTube-Client-Name", clientId);
        headers.put("X-YouTube-Client-Version", version);
        headers.put("Origin", "https://www.youtube.com");
        headers.put("Referer", "https://www.youtube.com/");
        headers.put("Cookie", "SOCS=CAE=");
        if (visitor != null) {
            headers.put("X-Goog-Visitor-Id", visitor);
        }
        String text = Http.postJson(API + path + "?prettyPrint=false",
                body.toString(), headers);
        return new JSONObject(text);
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
            String text = Http.postJson(API + "visitor_id?prettyPrint=false",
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

    /** First channel browseId ("UC...") anywhere under a node. */
    private static String findBrowseId(Object node, int depth) {
        if (node == null || depth > 10) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject browse = o.optJSONObject("browseEndpoint");
            if (browse != null) {
                String id = browse.optString("browseId");
                if (id.startsWith("UC") && id.length() == 24) {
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
        if (node == null || depth > 10) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONArray sources = o.optJSONArray("sources");
            if (sources != null && sources.length() > 0) {
                JSONObject first = sources.optJSONObject(0);
                String url = first == null ? "" : first.optString("url");
                if (url.startsWith("http")) {
                    return url;
                }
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

    /** Largest thumbnail source in a {thumbnails:[...]} or {sources:[...]} holder. */
    private static String largestThumb(JSONObject holder) {
        if (holder == null) {
            return "";
        }
        JSONArray thumbs = holder.optJSONArray("thumbnails");
        if (thumbs == null) {
            thumbs = holder.optJSONArray("sources");
        }
        if (thumbs == null || thumbs.length() == 0) {
            return "";
        }
        String best = "";
        long bestArea = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject thumb = thumbs.optJSONObject(i);
            if (thumb == null) {
                continue;
            }
            String url = thumb.optString("url");
            long area = (long) thumb.optInt("width") * thumb.optInt("height");
            if (url.startsWith("http") && area >= bestArea) {
                best = url;
                bestArea = area;
            }
        }
        return best;
    }

    /** InnerTube text node: {"simpleText": ...} or {"runs": [{"text": ...}]}. */
    private static String text(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = clean(node.optString("simpleText"));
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
                sb.append(run.optString("text"));
            }
        }
        return clean(sb.toString());
    }

    /** Raw-JSON guard: a value that looks like markup never reaches the UI. */
    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return "";
        }
        return trimmed;
    }

    private static <T> void deliver(final InnerTube.Callback<T> cb, final T result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final InnerTube.Callback<?> cb, Exception e) {
        final String message = e.getMessage() == null ? "Network error" : e.getMessage();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
