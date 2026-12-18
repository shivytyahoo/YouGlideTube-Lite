package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.github.shivytyahoo.youglidetube.lite.core.InnerTube.Callback;

/**
 * Live chat, hand-written after the main app's method (concept only):
 * the watch {@code next} response carries a seed continuation under
 * conversationBar.liveChatRenderer, then {@code live_chat/get_live_chat}
 * polls return new messages plus the next continuation and the server's
 * recommended poll interval. Server-proven by tests/probe_livechat.py
 * (seed + timed continuation + text messages on a live stream).
 *
 * Reading works as guest. Sending posts {@code live_chat/send_message}
 * with the proto-encoded params (video + channel ids) and needs the web
 * cookie session: the TV-code OAuth token belongs to the TV client and
 * the web context rejects it (same split InnerTube already makes), so a
 * TV-code sign-in reads chat but cannot send - stated, not hidden.
 * A bot-attestation answer is reported as such, never retried blindly.
 *
 * This class mints its own visitor identity because InnerTube's is
 * private; merging the two is a one-line hook (HOOKS-downloads.md).
 */
public final class LiveChatApi {

    public static final int TYPE_TEXT = 0;
    public static final int TYPE_PAID = 1;
    public static final int TYPE_MEMBERSHIP = 2;

    private static final String API = "https://www.youtube.com/youtubei/v1/";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String visitorData;

    private LiveChatApi() {
    }

    public static final class Message {
        public String id = "";
        public String author = "";
        public String authorChannelId = "";
        public String avatarUrl = "";
        public String text = "";
        /** Replay offset text (e.g. "-1:23"); empty on a live stream. */
        public String timeText = "";
        public long timestampUsec;
        public int type = TYPE_TEXT;
        /** Super-chat amount text, e.g. "$5.00"; empty otherwise. */
        public String amountText = "";
        public boolean isOwner;
        public boolean isModerator;
        public boolean isVerified;
        public boolean isMember;
    }

    public static final class Page {
        public final List<Message> messages = new ArrayList<Message>();
        /** Next poll token; null when chat ended or is unavailable. */
        public String continuation;
        /** Server-recommended delay before the next poll. */
        public long timeoutMs = 5000;
        /** Seed only: true for a finished stream's chat replay. */
        public boolean isReplay;

        /** Poll delay kept sane whatever the server asks for. */
        public long clampedTimeoutMs() {
            return Math.max(2000L, Math.min(30000L, timeoutMs));
        }
    }

    /**
     * Seed continuation for a video's live chat. Errors with a plain
     * reason when the video has no live chat (not live, chat off).
     */
    public static void seed(final Context context, final String videoId,
                            final Callback<Page> cb) {
        run(cb, new Work<Page>() {
            @Override
            public Page run() throws Exception {
                JSONObject body = webBody();
                body.put("videoId", videoId);
                JSONObject root = post(context, "next", body, false);
                JSONObject renderer = findLiveChatRenderer(root);
                if (renderer == null) {
                    throw new Exception(
                            "Live chat is not available for this video.");
                }
                Page page = new Page();
                page.isReplay = renderer.optBoolean("isReplay", false);
                page.continuation = continuationToken(
                        renderer.optJSONArray("continuations"));
                if (page.continuation == null) {
                    throw new Exception(
                            "Live chat is not available for this video.");
                }
                return page;
            }
        });
    }

    /**
     * One poll. {@code playerOffsetMs} is the playback position for chat
     * replay, or -1 on a live stream. Messages arrive oldest first;
     * de-duplicate across polls by {@link Message#id}.
     */
    public static void poll(final Context context, final String continuation,
                            final long playerOffsetMs,
                            final Callback<Page> cb) {
        run(cb, new Work<Page>() {
            @Override
            public Page run() throws Exception {
                JSONObject body = webBody();
                body.put("continuation", continuation);
                if (playerOffsetMs >= 0) {
                    JSONObject state = new JSONObject();
                    state.put("playerOffsetMs", String.valueOf(playerOffsetMs));
                    body.put("currentPlayerState", state);
                }
                JSONObject root = post(context, "live_chat/get_live_chat",
                        body, false);
                return parsePage(root);
            }
        });
    }

    /**
     * Sends one message. Needs the web cookie sign-in and the stream's
     * channel id; the result is true only when the server echoes the
     * message back as an addChatItemAction.
     */
    public static void send(final Context context, final String videoId,
                            final String channelId, final String text,
                            final Callback<Boolean> cb) {
        run(cb, new Work<Boolean>() {
            @Override
            public Boolean run() throws Exception {
                Auth auth = Auth.get(context);
                if (!auth.signedIn()) {
                    throw new Exception("Sign in to send live chat messages.");
                }
                if (auth.oauthSession()) {
                    throw new Exception("Sending live chat needs the web "
                            + "sign-in. TV-code sign-in can read chat only.");
                }
                if (channelId == null || channelId.isEmpty()) {
                    throw new Exception(
                            "Channel is unknown, so chat cannot be sent.");
                }
                String trimmed = text == null ? "" : text.trim();
                if (trimmed.isEmpty()) {
                    throw new Exception("Type a message first.");
                }
                JSONObject segment = new JSONObject();
                segment.put("text", trimmed);
                JSONArray segments = new JSONArray();
                segments.put(segment);
                JSONObject rich = new JSONObject();
                rich.put("textSegments", segments);
                JSONObject body = webBody();
                body.put("richMessage", rich);
                body.put("clientMessageId", UUID.randomUUID().toString());
                body.put("params", sendParams(videoId, channelId));
                JSONObject root = post(context, "live_chat/send_message",
                        body, true);
                if (containsKey(root, "addChatItemAction", 0)) {
                    return Boolean.TRUE;
                }
                if (containsKey(root, "runAttestationCommand", 0)) {
                    throw new Exception("YouTube asked for a bot check, so "
                            + "the message was not sent.");
                }
                throw new Exception("The message was not accepted. "
                        + "Chat may be in slow mode or members-only.");
            }
        });
    }

    // --------------------------------------------------------------- parsing

    static Page parsePage(JSONObject root) {
        Page page = new Page();
        JSONObject contents = root.optJSONObject("continuationContents");
        JSONObject cont = contents == null ? null
                : contents.optJSONObject("liveChatContinuation");
        if (cont == null) {
            return page;
        }
        JSONArray continuations = cont.optJSONArray("continuations");
        page.continuation = continuationToken(continuations);
        long timeout = continuationTimeout(continuations);
        if (timeout > 0) {
            page.timeoutMs = timeout;
        }
        JSONArray actions = cont.optJSONArray("actions");
        if (actions != null) {
            for (int i = 0; i < actions.length(); i++) {
                JSONObject action = actions.optJSONObject(i);
                if (action != null) {
                    collectAction(action, page.messages, 0);
                }
            }
        }
        return page;
    }

    private static void collectAction(JSONObject action, List<Message> out,
                                      int depth) {
        if (depth > 4) {
            return;
        }
        JSONObject add = action.optJSONObject("addChatItemAction");
        if (add != null) {
            JSONObject item = add.optJSONObject("item");
            if (item != null) {
                Message message = parseItem(item);
                if (message != null) {
                    out.add(message);
                }
            }
            return;
        }
        // Chat replay wraps each moment's actions one level deeper.
        JSONObject replay = action.optJSONObject("replayChatItemAction");
        if (replay != null) {
            JSONArray inner = replay.optJSONArray("actions");
            if (inner != null) {
                for (int i = 0; i < inner.length(); i++) {
                    JSONObject innerAction = inner.optJSONObject(i);
                    if (innerAction != null) {
                        collectAction(innerAction, out, depth + 1);
                    }
                }
            }
        }
        // Everything else (viewer-engagement prompts, gift view models,
        // ticker, removals) is not a chat line; skipped on purpose.
    }

    private static Message parseItem(JSONObject item) {
        JSONObject renderer = item.optJSONObject("liveChatTextMessageRenderer");
        int type = TYPE_TEXT;
        if (renderer == null) {
            renderer = item.optJSONObject("liveChatPaidMessageRenderer");
            type = TYPE_PAID;
        }
        if (renderer == null) {
            renderer = item.optJSONObject("liveChatPaidStickerRenderer");
            type = TYPE_PAID;
        }
        if (renderer == null) {
            renderer = item.optJSONObject("liveChatMembershipItemRenderer");
            type = TYPE_MEMBERSHIP;
        }
        if (renderer == null) {
            return null;
        }
        Message m = new Message();
        m.type = type;
        m.id = renderer.optString("id", "");
        m.author = textOf(renderer.optJSONObject("authorName"));
        m.authorChannelId = renderer.optString("authorExternalChannelId", "");
        m.avatarUrl = bestThumb(renderer.optJSONObject("authorPhoto"));
        m.text = textOf(renderer.optJSONObject("message"));
        if (m.text.isEmpty()) {
            m.text = textOf(renderer.optJSONObject("headerSubtext"));
        }
        m.timeText = textOf(renderer.optJSONObject("timestampText"));
        m.amountText = textOf(renderer.optJSONObject("purchaseAmountText"));
        String usec = renderer.optString("timestampUsec", "");
        try {
            m.timestampUsec = usec.isEmpty() ? 0 : Long.parseLong(usec);
        } catch (Exception ignored) {
        }
        JSONArray badges = renderer.optJSONArray("authorBadges");
        if (badges != null) {
            for (int i = 0; i < badges.length(); i++) {
                JSONObject badge = badges.optJSONObject(i);
                JSONObject r = badge == null ? null
                        : badge.optJSONObject("liveChatAuthorBadgeRenderer");
                if (r == null) {
                    continue;
                }
                String tooltip = r.optString("tooltip", "");
                JSONObject icon = r.optJSONObject("icon");
                String iconType = icon == null ? ""
                        : icon.optString("iconType", "");
                if ("OWNER".equals(iconType)
                        || tooltip.toLowerCase().contains("owner")) {
                    m.isOwner = true;
                } else if ("MODERATOR".equals(iconType)
                        || tooltip.toLowerCase().contains("moderator")) {
                    m.isModerator = true;
                } else if ("VERIFIED".equals(iconType)
                        || tooltip.toLowerCase().contains("verified")) {
                    m.isVerified = true;
                } else if (r.optJSONObject("customThumbnail") != null
                        || tooltip.toLowerCase().contains("member")) {
                    m.isMember = true;
                }
            }
        }
        if (m.id.isEmpty()) {
            // Some renderers carry no id; synthesize a stable one so
            // de-duplication across polls still works instead of the
            // first id-less message swallowing every later one.
            m.id = m.timestampUsec + "|" + m.author + "|" + m.text;
        }
        return m.author.isEmpty() && m.text.isEmpty() ? null : m;
    }

    private static JSONObject findLiveChatRenderer(JSONObject root) {
        JSONObject contents = root.optJSONObject("contents");
        JSONObject watch = contents == null ? null
                : contents.optJSONObject("twoColumnWatchNextResults");
        JSONObject bar = watch == null ? null
                : watch.optJSONObject("conversationBar");
        JSONObject renderer = bar == null ? null
                : bar.optJSONObject("liveChatRenderer");
        if (renderer != null) {
            return renderer;
        }
        // Shape drift fallback: first liveChatRenderer anywhere.
        return deepFind(root, "liveChatRenderer", 0);
    }

    private static JSONObject deepFind(Object node, String key, int depth) {
        if (depth > 14) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject hit = obj.optJSONObject(key);
            if (hit != null) {
                return hit;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    JSONObject found = deepFind(
                            obj.opt(names.optString(i)), key, depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                JSONObject found = deepFind(array.opt(i), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean containsKey(Object node, String key, int depth) {
        if (depth > 14) {
            return false;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has(key)) {
                return true;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    if (containsKey(obj.opt(names.optString(i)), key,
                            depth + 1)) {
                        return true;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                if (containsKey(array.opt(i), key, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Timed first (live), then invalidation, then reload (seed). */
    private static String continuationToken(JSONArray continuations) {
        if (continuations == null) {
            return null;
        }
        String[] kinds = {"timedContinuationData",
                "invalidationContinuationData", "reloadContinuationData",
                "playerSeekContinuationData"};
        for (String kind : kinds) {
            for (int i = 0; i < continuations.length(); i++) {
                JSONObject cont = continuations.optJSONObject(i);
                JSONObject data = cont == null ? null : cont.optJSONObject(kind);
                String token = data == null ? ""
                        : data.optString("continuation", "");
                if (!token.isEmpty()) {
                    return token;
                }
            }
        }
        return null;
    }

    private static long continuationTimeout(JSONArray continuations) {
        if (continuations == null) {
            return 0;
        }
        String[] kinds = {"timedContinuationData",
                "invalidationContinuationData"};
        for (String kind : kinds) {
            for (int i = 0; i < continuations.length(); i++) {
                JSONObject cont = continuations.optJSONObject(i);
                JSONObject data = cont == null ? null : cont.optJSONObject(kind);
                long timeout = data == null ? 0 : data.optLong("timeoutMs", 0);
                if (timeout > 0) {
                    return timeout;
                }
            }
        }
        return 0;
    }

    private static String textOf(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = node.optString("simpleText", "");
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
            if (run == null) {
                continue;
            }
            String text = run.optString("text", "");
            if (!text.isEmpty()) {
                sb.append(text);
                continue;
            }
            JSONObject emoji = run.optJSONObject("emoji");
            if (emoji != null) {
                // Unicode emoji carry the character as emojiId; custom
                // channel emoji fall back to their :shortcut: text.
                String id = emoji.optString("emojiId", "");
                JSONArray shortcuts = emoji.optJSONArray("shortcuts");
                if (!emoji.optBoolean("isCustomEmoji", false)
                        && !id.isEmpty()) {
                    sb.append(id);
                } else if (shortcuts != null && shortcuts.length() > 0) {
                    sb.append(shortcuts.optString(0, ""));
                } else {
                    sb.append(id);
                }
            }
        }
        return sb.toString();
    }

    private static String bestThumb(JSONObject image) {
        if (image == null) {
            return "";
        }
        JSONArray thumbs = image.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) {
            return "";
        }
        String best = "";
        int bestHeight = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject thumb = thumbs.optJSONObject(i);
            if (thumb == null) {
                continue;
            }
            int height = thumb.optInt("height", 0);
            if (height >= bestHeight) {
                bestHeight = height;
                best = thumb.optString("url", "");
            }
        }
        return best;
    }

    // ------------------------------------------------------------ send params
    // LiveMessageParams proto, hand-encoded: field 1 = Params{ field 5 =
    // Ids{ field 1 = channel_id, field 2 = video_id } }, field 2 = 1,
    // field 3 = 4. The bytes are base64'd, percent-encoded, base64'd
    // again - the chain the web client itself uses.

    static String sendParams(String videoId, String channelId)
            throws Exception {
        ByteArrayOutputStream ids = new ByteArrayOutputStream();
        writeLengthDelimited(ids, 1, channelId.getBytes(StandardCharsets.UTF_8));
        writeLengthDelimited(ids, 2, videoId.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream params = new ByteArrayOutputStream();
        writeLengthDelimited(params, 5, ids.toByteArray());
        ByteArrayOutputStream proto = new ByteArrayOutputStream();
        writeLengthDelimited(proto, 1, params.toByteArray());
        writeVarintField(proto, 2, 1);
        writeVarintField(proto, 3, 4);
        String inner = Base64.encodeToString(proto.toByteArray(),
                Base64.NO_WRAP);
        String encoded = URLEncoder.encode(inner, "UTF-8");
        return Base64.encodeToString(encoded.getBytes(StandardCharsets.UTF_8),
                Base64.NO_WRAP);
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        int remaining = value;
        while (true) {
            if ((remaining & ~0x7F) == 0) {
                out.write(remaining);
                return;
            }
            out.write((remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
    }

    private static void writeVarintField(ByteArrayOutputStream out, int field,
                                         int value) {
        writeVarint(out, field << 3);
        writeVarint(out, value);
    }

    private static void writeLengthDelimited(ByteArrayOutputStream out,
                                             int field, byte[] bytes) {
        writeVarint(out, (field << 3) | 2);
        writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    // ------------------------------------------------------------------ http

    private interface Work<T> {
        T run() throws Exception;
    }

    private static <T> void run(final Callback<T> cb, final Work<T> work) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final T result = work.run();
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(result);
                        }
                    });
                } catch (final Exception e) {
                    final String message = e.getMessage() == null
                            ? "Live chat failed." : e.getMessage();
                    Diagnostics.log("LiveChat: " + message);
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onError(message);
                        }
                    });
                }
            }
        }, "lite-livechat").start();
    }

    private static JSONObject webBody() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_VERSION);
        client.put("hl", "en");
        client.put("gl", "IN");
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

    /**
     * WEB call. Cookie sessions attach their auth (personalizes chat and
     * is required to send); TV-code sessions stay guest-shaped, exactly
     * like InnerTube.post.
     */
    private static JSONObject post(Context context, String path,
                                   JSONObject body, boolean requireAuth)
            throws Exception {
        String visitor = visitorData();
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", WEB_UA);
        headers.put("X-YouTube-Client-Name", "1");
        headers.put("X-YouTube-Client-Version", WEB_VERSION);
        headers.put("Origin", "https://www.youtube.com");
        if (visitor != null) {
            headers.put("X-Goog-Visitor-Id", visitor);
        }
        Auth auth = Auth.get(context);
        if (auth.signedIn() && !auth.oauthSession()) {
            headers.putAll(auth.authHeaders("https://www.youtube.com"));
        } else if (requireAuth) {
            throw new Exception("Sending live chat needs the web sign-in.");
        }
        String text = Http.postJson(API + path + "?prettyPrint=false",
                body.toString(), headers);
        return new JSONObject(text);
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
            client.put("hl", "en");
            client.put("gl", "IN");
            client.put("utcOffsetMinutes", 330);
            JSONObject context = new JSONObject();
            context.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", context);
            Map<String, String> headers =
                    new LinkedHashMap<String, String>();
            headers.put("Content-Type", "application/json");
            headers.put("User-Agent", WEB_UA);
            headers.put("X-YouTube-Client-Name", "1");
            headers.put("X-YouTube-Client-Version", WEB_VERSION);
            headers.put("Origin", "https://www.youtube.com");
            String text = Http.postJson(API + "visitor_id?prettyPrint=false",
                    body.toString(), headers);
            JSONObject root = new JSONObject(text);
            JSONObject responseContext =
                    root.optJSONObject("responseContext");
            String value = responseContext == null ? ""
                    : responseContext.optString("visitorData", "");
            if (value.isEmpty()) {
                value = root.optString("visitorData", "");
            }
            if (!value.isEmpty()) {
                visitorData = value;
                return value;
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
