package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.shivytyahoo.youglidetube.lite.core.InnerTube.Callback;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Search suggestions, filtered search, topic categories and channel tabs,
 * hand-written for Lite. Concepts (endpoints, filter field numbers, tab
 * tokens, topic-channel ids) come from the main app's proven routes and
 * were re-verified live by tests/probe_search_filters.py; the code here
 * is fresh and deliberately small.
 *
 * Suggestions ride the suggest host (not InnerTube): a JSONP-ish array.
 * Filters ride a hand-encoded protobuf `params` token on /search.
 * Categories browse YouTube's own topic channels: the old FEtrending /
 * FEexplore / FEshorts browse ids answer HTTP 400 on every client, so
 * they are not attempted. Channel tabs browse the channel with a tab
 * token; About has no token, its continuation hides in the header.
 *
 * This class keeps its own visitor identity and speaks as the web
 * client, guest-shaped, exactly like InnerTube.search. Signed-in
 * personalisation of filtered search would need InnerTube's private
 * post() to become package-visible; see HOOKS-search-auto.md.
 */
public final class SearchApi {

    private static final String API = "https://www.youtube.com/youtubei/v1/";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String visitorData;
    private static volatile String visitorLocale = "";

    private SearchApi() {
    }

    // ------------------------------------------------------------ filters

    /** Content type filter values; TYPE_ANY sends no type field. */
    public static final int TYPE_ANY = 0;
    public static final int TYPE_VIDEO = 1;
    public static final int TYPE_CHANNEL = 2;
    public static final int TYPE_PLAYLIST = 3;
    public static final int TYPE_MOVIE = 4;
    /** Shorts is a content type in the filter model, not an endpoint. */
    public static final int TYPE_SHORTS = 9;
    /** Live is a feature flag on videos, folded in by buildParams. */
    public static final int TYPE_LIVE = 100;

    public static final int DURATION_ANY = 0;
    public static final int DURATION_UNDER_3_MIN = 4;
    public static final int DURATION_3_TO_20_MIN = 5;
    public static final int DURATION_OVER_20_MIN = 2;

    public static final int DATE_ANY = 0;
    public static final int DATE_LAST_HOUR = 1;
    public static final int DATE_TODAY = 2;
    public static final int DATE_THIS_WEEK = 3;
    public static final int DATE_THIS_MONTH = 4;
    public static final int DATE_THIS_YEAR = 5;

    /** Only relevance and view count reorder results (verified live). */
    public static final int SORT_RELEVANCE = 0;
    public static final int SORT_VIEW_COUNT = 3;

    /** Feature booleans: the constant is the protobuf field number. */
    public static final int FEATURE_HD = 4;
    public static final int FEATURE_SUBTITLES = 5;
    public static final int FEATURE_CREATIVE_COMMONS = 6;
    public static final int FEATURE_3D = 7;
    public static final int FEATURE_LIVE = 8;
    public static final int FEATURE_4K = 14;
    public static final int FEATURE_360 = 15;
    public static final int FEATURE_LOCATION = 23;
    public static final int FEATURE_HDR = 25;
    public static final int FEATURE_VR180 = 26;

    /** One filter selection. Defaults mean plain relevance search. */
    public static final class Filter {
        public int type = TYPE_ANY;
        public int duration = DURATION_ANY;
        public int uploadDate = DATE_ANY;
        public int sort = SORT_RELEVANCE;
        public final Set<Integer> features = new HashSet<Integer>();

        public boolean isDefault() {
            return type == TYPE_ANY && duration == DURATION_ANY
                    && uploadDate == DATE_ANY && sort == SORT_RELEVANCE
                    && features.isEmpty();
        }

        /** How many narrowing choices are active, for a filter badge. */
        public int activeCount() {
            int count = features.size();
            if (type != TYPE_ANY) {
                count++;
            }
            if (duration != DURATION_ANY) {
                count++;
            }
            if (uploadDate != DATE_ANY) {
                count++;
            }
            if (sort != SORT_RELEVANCE) {
                count++;
            }
            return count;
        }

        public Filter copy() {
            Filter out = new Filter();
            out.type = type;
            out.duration = duration;
            out.uploadDate = uploadDate;
            out.sort = sort;
            out.features.addAll(features);
            return out;
        }
    }

    /**
     * Encodes a filter as the URL-escaped base64 protobuf `params` token,
     * or null when nothing is selected (absent params = unfiltered).
     * Duration/date are dropped for channel and playlist searches, which
     * the server does not honour them for.
     */
    public static String buildParams(Filter filter) {
        if (filter == null || filter.isDefault()) {
            return null;
        }
        boolean videoFilters = filter.type != TYPE_CHANNEL
                && filter.type != TYPE_PLAYLIST;
        ByteArrayOutputStream filters = new ByteArrayOutputStream();
        if (videoFilters && filter.uploadDate != DATE_ANY) {
            writeVarintField(filters, 1, filter.uploadDate);
        }
        if (filter.type == TYPE_LIVE) {
            writeVarintField(filters, 2, TYPE_VIDEO);
        } else if (filter.type != TYPE_ANY) {
            writeVarintField(filters, 2, filter.type);
        }
        if (videoFilters && filter.duration != DURATION_ANY) {
            writeVarintField(filters, 3, filter.duration);
        }
        Set<Integer> features = new HashSet<Integer>(filter.features);
        if (filter.type == TYPE_LIVE) {
            features.add(FEATURE_LIVE);
        }
        List<Integer> sorted = new ArrayList<Integer>(features);
        java.util.Collections.sort(sorted);
        for (int field : sorted) {
            writeVarintField(filters, field, 1);
        }
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        if (filter.sort != SORT_RELEVANCE) {
            writeVarintField(request, 1, filter.sort);
        }
        byte[] filterBytes = filters.toByteArray();
        if (filterBytes.length > 0) {
            writeVarint(request, (2 << 3) | 2);
            writeVarint(request, filterBytes.length);
            request.write(filterBytes, 0, filterBytes.length);
        }
        byte[] bytes = request.toByteArray();
        if (bytes.length == 0) {
            return null;
        }
        try {
            return URLEncoder.encode(
                    Base64.encodeToString(bytes, Base64.NO_WRAP), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeVarintField(ByteArrayOutputStream out,
                                         int field, int value) {
        writeVarint(out, (field << 3) | 0);
        writeVarint(out, value);
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        int remaining = value;
        while (true) {
            int bits = remaining & 0x7F;
            remaining >>>= 7;
            if (remaining == 0) {
                out.write(bits);
                return;
            }
            out.write(bits | 0x80);
        }
    }

    // ------------------------------------------------------------- results

    public static final class ChannelResult {
        public String id = "";
        public String name = "";
        public String handle = "";
        public String avatarUrl = "";
        public String subscriberText = "";
        public String videoCountText = "";
        public String description = "";
    }

    public static final class PlaylistResult {
        public String id = "";
        public String title = "";
        public String channel = "";
        public String countText = "";
        public String thumbUrl = "";
    }

    /** One channel tab as the server published it, in server order. */
    public static final class Tab {
        public String title = "";
        public String params;
        public boolean selected;
    }

    public static final class AboutLink {
        public String title = "";
        public String displayText = "";
        public String url = "";
    }

    public static final class About {
        public String description = "";
        public String country = "";
        public String joinedText = "";
        public String viewCountText = "";
        public String videoCountText = "";
        public String subscriberText = "";
        public String canonicalUrl = "";
        public final List<AboutLink> links = new ArrayList<AboutLink>();
    }

    /**
     * Everything one search / browse answer carried. Videos reuse the
     * shared Page so existing grids and paging keep working; channels,
     * playlists and Shorts ride alongside for the screens that show them.
     */
    public static final class Result {
        public final Page page = new Page();
        public final List<ChannelResult> channels =
                new ArrayList<ChannelResult>();
        public final List<PlaylistResult> playlists =
                new ArrayList<PlaylistResult>();
        public final List<VideoItem> shorts = new ArrayList<VideoItem>();
        public final List<Tab> tabs = new ArrayList<Tab>();
        public About about;
    }

    // ---------------------------------------------------------- categories

    /** A topic destination: YouTube's own topic channel, browsed direct. */
    public static final class Category {
        public final String label;
        public final String browseId;
        /** Tab token, or null for the landing shelves. */
        public final String params;

        Category(String label, String browseId, String params) {
            this.label = label;
            this.browseId = browseId;
            this.params = params;
        }
    }

    /**
     * Topic channels from the main app, re-verified live. Music's landing
     * is shelves (videos + playlists, no continuation); Gaming's landing
     * is a game carousel, so its Trending tab is browsed directly; News
     * uses the news destination id. The rest return video shelves.
     */
    public static final Category[] CATEGORIES = {
            new Category("Music", "UC-9-kyTW8ZkZNDHQJ6FgpwQ", null),
            new Category("News", "FEnews_destination", null),
            new Category("Sports", "UCEgdi0XIXXZ-qJOFPf4JSKw", null),
            new Category("Gaming", "UCOpNcN46UbXVtpKMrmU4Abg",
                    "Egh0cmVuZGluZw%3D%3D"),
            new Category("Learning", "UCtFRv9O2AHqOZjjynzrv-xg", null),
            new Category("Fashion & beauty", "UCrpQ4p1Ql_hG8rKXIKM1MOQ", null),
            new Category("Live", "UC4R8DWoMoI7CAwX8_LjQHig", null),
    };

    // --------------------------------------------------------- channel tabs

    /** Fallback tab tokens, for opening a tab before descriptors arrive. */
    public static final String TAB_HOME = "EghmZWF0dXJlZPIGBAoCMgA=";
    public static final String TAB_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA";
    public static final String TAB_SHORTS = "EgZzaG9ydHPyBgUKA5oBAA==";
    public static final String TAB_LIVE = "EgdzdHJlYW1z8gYECgJ6AA==";
    public static final String TAB_PLAYLISTS = "EglwbGF5bGlzdHPyBgoKCEIGCgIQaCIA";
    public static final String TAB_POSTS = "EgVwb3N0c_IGBAoCSgA=";
    public static final String TAB_SEARCH = "EgZzZWFyY2jyBgQKAloA";

    // ----------------------------------------------------------------- API

    /** Typeahead suggestions for a partial query, best first, max 10. */
    public static void suggestions(final String query,
                                   final Callback<List<String>> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, suggestionsSync(query));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    static List<String> suggestionsSync(String query) throws Exception {
        List<String> out = new ArrayList<String>();
        if (query == null || query.trim().isEmpty()) {
            return out;
        }
        String url = "https://suggestqueries-clients6.youtube.com"
                + "/complete/search?client=youtube&ds=yt&hl="
                + Settings.feedLanguageCode() + "&gl="
                + Settings.contentCountryCode() + "&q="
                + URLEncoder.encode(query.trim(), "UTF-8");
        String text = new String(Http.getBytes(url, WEB_UA),
                StandardCharsets.UTF_8);
        // Answer shape: ["query", [["suggestion",0,[...]], ...], {...}]
        // sometimes wrapped in a JSONP callback; slice the array out.
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return out;
        }
        JSONArray root = new JSONArray(text.substring(start, end + 1));
        JSONArray entries = root.length() > 1 ? root.optJSONArray(1) : null;
        if (entries == null) {
            return out;
        }
        for (int i = 0; i < entries.length() && out.size() < 10; i++) {
            Object entry = entries.opt(i);
            String value = null;
            if (entry instanceof JSONArray) {
                JSONArray pair = (JSONArray) entry;
                if (pair.length() > 0 && pair.opt(0) instanceof String) {
                    value = pair.optString(0);
                }
            } else if (entry instanceof String) {
                value = (String) entry;
            }
            if (value != null && !value.trim().isEmpty()
                    && !out.contains(value)) {
                out.add(value);
            }
        }
        return out;
    }

    /** Filtered search. Continuation pages ignore query and filter. */
    public static void search(final String query, final Filter filter,
                              final String continuation,
                              final Callback<Result> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("query", query == null ? "" : query);
                        String params = buildParams(filter);
                        if (params != null) {
                            body.put("params", params);
                        }
                    }
                    deliver(cb, parseResult(post("search", body)));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** One topic category page. Categories are shelves; paging is rare. */
    public static void category(final Category category,
                                final String continuation,
                                final Callback<Result> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", category.browseId);
                        if (category.params != null) {
                            body.put("params", category.params);
                        }
                    }
                    deliver(cb, parseResult(post("browse", body)));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * One channel tab. Pass a TAB_* token (or a descriptor's params from
     * an earlier Result.tabs) for the first page, then the returned
     * page.continuation for more. Topic channels ignore tab tokens and
     * always return their landing shelves.
     */
    public static void channelTab(final String channelId,
                                  final String tabParams,
                                  final String continuation,
                                  final Callback<Result> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", channelId);
                        if (tabParams != null) {
                            body.put("params", tabParams);
                        }
                    }
                    deliver(cb, parseResult(post("browse", body)));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Search inside one channel: Search-tab token plus a query field. */
    public static void channelSearch(final String channelId,
                                     final String query,
                                     final String continuation,
                                     final Callback<Result> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", channelId);
                        body.put("params", TAB_SEARCH);
                        body.put("query", query == null ? "" : query);
                    }
                    deliver(cb, parseResult(post("browse", body)));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * The channel About panel. Two requests: the landing page carries
     * only a header whose attribution suffix hides the panel's
     * continuation; following it returns aboutChannelViewModel. When no
     * continuation exists, the header description is returned instead.
     */
    public static void channelAbout(final String channelId,
                                    final Callback<About> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    body.put("browseId", channelId);
                    body.put("params", TAB_VIDEOS);
                    JSONObject landing = post("browse", body);
                    String token = aboutContinuation(landing);
                    if (token == null) {
                        About about = new About();
                        JSONObject metadata =
                                landing.optJSONObject("metadata");
                        JSONObject channelMeta = metadata == null ? null
                                : metadata.optJSONObject(
                                        "channelMetadataRenderer");
                        if (channelMeta != null) {
                            about.description = InnerTube.cleanText(
                                    InnerTube.safeStr(channelMeta,
                                            "description"));
                            about.canonicalUrl = InnerTube.safeStr(
                                    channelMeta, "vanityChannelUrl");
                        }
                        deliver(cb, about);
                        return;
                    }
                    JSONObject next = webBody();
                    next.put("continuation", token);
                    About about = parseAbout(post("browse", next));
                    if (about == null) {
                        throw new IOException("About panel came back empty");
                    }
                    deliver(cb, about);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** The About continuation hidden in a channel landing response. */
    public static String aboutContinuation(JSONObject root) {
        JSONObject attribution = findObject(root, "attributionViewModel", 0);
        if (attribution == null) {
            return null;
        }
        JSONObject command = findObject(attribution.optJSONObject("suffix"),
                "continuationCommand", 0);
        String token = command == null ? "" : command.optString("token");
        return token.isEmpty() ? null : token;
    }

    /** Parses aboutChannelViewModel out of a browse response, or null. */
    public static About parseAbout(JSONObject root) {
        JSONObject model = findObject(root, "aboutChannelViewModel", 0);
        if (model == null) {
            return null;
        }
        About about = new About();
        about.description = textValue(model.opt("description"));
        if (about.description.isEmpty()) {
            about.description = textValue(model.opt("artistBio"));
        }
        about.country = textValue(model.opt("country"));
        about.joinedText = textValue(model.opt("joinedDateText"));
        about.viewCountText = textValue(model.opt("viewCountText"));
        about.videoCountText = textValue(model.opt("videoCountText"));
        about.subscriberText = textValue(model.opt("subscriberCountText"));
        about.canonicalUrl = InnerTube.safeStr(model, "canonicalChannelUrl");
        JSONArray links = model.optJSONArray("links");
        if (links != null) {
            for (int i = 0; i < links.length(); i++) {
                JSONObject entry = links.optJSONObject(i);
                JSONObject link = entry == null ? null
                        : entry.optJSONObject("channelExternalLinkViewModel");
                if (link == null) {
                    continue;
                }
                AboutLink out = new AboutLink();
                out.title = textValue(link.opt("title"));
                out.displayText = textValue(link.opt("link"));
                JSONObject endpoint = findObject(link, "urlEndpoint", 0);
                out.url = unwrapRedirect(endpoint == null ? ""
                        : endpoint.optString("url"));
                if (out.url.isEmpty()) {
                    out.url = out.displayText;
                }
                if (!out.title.isEmpty() && !out.url.isEmpty()) {
                    about.links.add(out);
                }
            }
        }
        return about;
    }

    // -------------------------------------------------------- search history

    private static final String HISTORY_PREFS = "lite_search";
    private static final String HISTORY_KEY = "history";
    private static final int HISTORY_CAP = 20;

    /** Remembers a submitted query, newest first, duplicates moved up. */
    public static void rememberQuery(Context context, String query) {
        Settings.captureContext(context);
        if (AccountExtras.historyPaused(context)) {
            return; // paused history also pauses search history
        }
        if (query == null || query.trim().isEmpty()) {
            return;
        }
        List<String> history = queryHistory(context);
        history.remove(query.trim());
        history.add(0, query.trim());
        while (history.size() > HISTORY_CAP) {
            history.remove(history.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (String entry : history) {
            sb.append(entry.replace('\n', ' ')).append('\n');
        }
        prefs(context).edit().putString(HISTORY_KEY, sb.toString()).apply();
    }

    public static List<String> queryHistory(Context context) {
        List<String> out = new ArrayList<String>();
        String raw = prefs(context).getString(HISTORY_KEY, "");
        if (raw != null) {
            for (String line : raw.split("\n")) {
                if (!line.trim().isEmpty()) {
                    out.add(line);
                }
            }
        }
        return out;
    }

    public static void clearQueryHistory(Context context) {
        prefs(context).edit().remove(HISTORY_KEY).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(HISTORY_PREFS,
                Context.MODE_PRIVATE);
    }

    // -------------------------------------------------------------- parsing

    /** Videos via the shared harvest; the rest harvested here. */
    static Result parseResult(JSONObject root) {
        Result result = new Result();
        Page page = InnerTube.parsePage(root);
        result.page.videos.addAll(page.videos);
        result.page.continuation = page.continuation;
        Set<String> seenChannels = new HashSet<String>();
        Set<String> seenPlaylists = new HashSet<String>();
        Set<String> seenShorts = new HashSet<String>();
        harvest(root, result, seenChannels, seenPlaylists, seenShorts, 0);
        DiscoveryApi.annotateAi(root, result.shorts);
        java.util.List<VideoItem> keptVideos =
                DiscoveryApi.filterAiCaptured(result.page.videos);
        result.page.videos.clear();
        result.page.videos.addAll(keptVideos);
        java.util.List<VideoItem> keptShorts =
                DiscoveryApi.filterAiCaptured(result.shorts);
        result.shorts.clear();
        result.shorts.addAll(keptShorts);
        result.about = parseAbout(root);
        return result;
    }

    private static void harvest(Object node, Result result,
                                Set<String> seenChannels,
                                Set<String> seenPlaylists,
                                Set<String> seenShorts, int depth) {
        if (node == null || depth > 18) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject channel = o.optJSONObject("channelRenderer");
            if (channel != null) {
                ChannelResult parsed = fromChannelRenderer(channel);
                if (parsed != null && seenChannels.add(parsed.id)) {
                    result.channels.add(parsed);
                }
            }
            JSONObject playlist = o.optJSONObject("playlistRenderer");
            if (playlist == null) {
                playlist = o.optJSONObject("gridPlaylistRenderer");
            }
            if (playlist != null) {
                PlaylistResult parsed = fromPlaylistRenderer(playlist);
                if (parsed != null && seenPlaylists.add(parsed.id)) {
                    result.playlists.add(parsed);
                }
            }
            JSONObject lockup = o.optJSONObject("lockupViewModel");
            if (lockup != null) {
                String type = lockup.optString("contentType");
                if (type.contains("PLAYLIST") || type.contains("ALBUM")) {
                    PlaylistResult parsed = fromPlaylistLockup(lockup);
                    if (parsed != null && seenPlaylists.add(parsed.id)) {
                        result.playlists.add(parsed);
                    }
                }
            }
            JSONObject shorts = o.optJSONObject("shortsLockupViewModel");
            if (shorts != null) {
                VideoItem parsed = fromShortsLockup(shorts);
                if (parsed != null && seenShorts.add(parsed.id)) {
                    result.shorts.add(parsed);
                }
            }
            JSONObject reel = o.optJSONObject("reelItemRenderer");
            if (reel != null && reel.optString("videoId").length() == 11
                    && seenShorts.add(reel.optString("videoId"))) {
                result.shorts.add(new VideoItem(reel.optString("videoId"),
                        textValue(reel.opt("headline")), "",
                        textValue(reel.opt("viewCountText")), ""));
            }
            JSONObject tab = o.optJSONObject("tabRenderer");
            if (tab != null && !tab.optString("title").isEmpty()) {
                Tab parsed = new Tab();
                parsed.title = tab.optString("title");
                parsed.selected = tab.optBoolean("selected");
                JSONObject endpoint = findObject(tab, "browseEndpoint", 0);
                if (endpoint != null) {
                    String params = endpoint.optString("params");
                    parsed.params = params.isEmpty() ? null : params;
                }
                boolean known = false;
                for (Tab existing : result.tabs) {
                    if (existing.title.equals(parsed.title)) {
                        known = true;
                        break;
                    }
                }
                if (!known) {
                    result.tabs.add(parsed);
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvest(o.opt(names.optString(i)), result, seenChannels,
                            seenPlaylists, seenShorts, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                harvest(a.opt(i), result, seenChannels, seenPlaylists,
                        seenShorts, depth + 1);
            }
        }
    }

    private static ChannelResult fromChannelRenderer(JSONObject r) {
        String id = r.optString("channelId");
        if (id.isEmpty()) {
            return null;
        }
        ChannelResult out = new ChannelResult();
        out.id = id;
        out.name = textValue(r.opt("title"));
        out.avatarUrl = firstThumb(r.optJSONObject("thumbnail"));
        out.subscriberText = textValue(r.opt("subscriberCountText"));
        out.videoCountText = textValue(r.opt("videoCountText"));
        out.description = textValue(r.opt("descriptionSnippet"));
        JSONObject endpoint = findObject(r, "browseEndpoint", 0);
        String base = endpoint == null ? ""
                : endpoint.optString("canonicalBaseUrl");
        if (base.startsWith("/@")) {
            out.handle = base.substring(1);
        }
        return out;
    }

    private static PlaylistResult fromPlaylistRenderer(JSONObject r) {
        String id = r.optString("playlistId");
        if (id.isEmpty()) {
            return null;
        }
        PlaylistResult out = new PlaylistResult();
        out.id = id;
        out.title = textValue(r.opt("title"));
        out.channel = textValue(r.opt("shortBylineText"));
        if (out.channel.isEmpty()) {
            out.channel = textValue(r.opt("longBylineText"));
        }
        out.countText = textValue(r.opt("videoCountText"));
        if (out.countText.isEmpty() && r.optInt("videoCount") > 0) {
            out.countText = r.optInt("videoCount") + " videos";
        }
        JSONArray thumbs = r.optJSONArray("thumbnails");
        if (thumbs != null && thumbs.length() > 0) {
            out.thumbUrl = firstThumb(thumbs.optJSONObject(0));
        }
        return out;
    }

    private static PlaylistResult fromPlaylistLockup(JSONObject lockup) {
        String id = lockup.optString("contentId");
        if (id.isEmpty()) {
            return null;
        }
        PlaylistResult out = new PlaylistResult();
        out.id = id;
        JSONObject metadata = lockup.optJSONObject("metadata");
        JSONObject metaVm = metadata == null ? null
                : metadata.optJSONObject("lockupMetadataViewModel");
        if (metaVm != null) {
            out.title = textValue(metaVm.opt("title"));
        }
        out.countText = badgeTextContaining(lockup, "video", 0);
        out.thumbUrl = firstImageSource(lockup, 0);
        return out;
    }

    private static VideoItem fromShortsLockup(JSONObject lockup) {
        JSONObject endpoint = findObject(lockup, "reelWatchEndpoint", 0);
        String id = endpoint == null ? "" : endpoint.optString("videoId");
        if (id.length() != 11) {
            return null;
        }
        String title = "";
        String views = "";
        JSONObject overlay = lockup.optJSONObject("overlayMetadata");
        if (overlay != null) {
            title = textValue(overlay.opt("primaryText"));
            views = textValue(overlay.opt("secondaryText"));
        }
        if (title.isEmpty()) {
            // accessibilityText: "<title>, 21 thousand views - play Short"
            String access = lockup.optString("accessibilityText");
            int cut = access.lastIndexOf(" - play Short");
            if (cut > 0) {
                access = access.substring(0, cut);
            }
            int comma = access.lastIndexOf(", ");
            title = comma > 0 ? access.substring(0, comma) : access;
            if (views.isEmpty() && comma > 0) {
                views = access.substring(comma + 2);
            }
        }
        return new VideoItem(id, InnerTube.cleanText(title), "", views, "");
    }

    /** First badge text containing a word, e.g. "54 videos". */
    private static String badgeTextContaining(Object node, String word,
                                              int depth) {
        if (node == null || depth > 12) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject badge = o.optJSONObject("thumbnailBadgeViewModel");
            if (badge != null) {
                String text = badge.optString("text");
                if (text.toLowerCase(java.util.Locale.US).contains(word)) {
                    return text;
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = badgeTextContaining(
                            o.opt(names.optString(i)), word, depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = badgeTextContaining(a.opt(i), word, depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static String firstImageSource(Object node, int depth) {
        if (node == null || depth > 12) {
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
                    String found = firstImageSource(
                            o.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = firstImageSource(a.opt(i), depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static String firstThumb(JSONObject holder) {
        if (holder == null) {
            return "";
        }
        JSONArray thumbs = holder.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) {
            return "";
        }
        JSONObject first = thumbs.optJSONObject(0);
        return first == null ? "" : first.optString("url");
    }

    /**
     * Any InnerTube text shape: plain string, {simpleText}, {content},
     * {runs:[{text}]}, or a dynamic-text view model. Always clean-guarded
     * so a raw view-model dump can never reach the UI.
     */
    static String textValue(Object node) {
        if (node instanceof String) {
            return InnerTube.cleanText((String) node);
        }
        if (!(node instanceof JSONObject)) {
            return "";
        }
        JSONObject o = (JSONObject) node;
        String simple = InnerTube.cleanText(InnerTube.safeStr(o, "simpleText"));
        if (!simple.isEmpty()) {
            return simple;
        }
        String content = InnerTube.cleanText(InnerTube.safeStr(o, "content"));
        if (!content.isEmpty()) {
            return content;
        }
        JSONArray runs = o.optJSONArray("runs");
        if (runs != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run != null) {
                    sb.append(InnerTube.safeStr(run, "text"));
                }
            }
            return InnerTube.cleanText(sb.toString());
        }
        JSONObject dynamic = o.optJSONObject("dynamicTextViewModel");
        if (dynamic != null) {
            return textValue(dynamic.opt("text"));
        }
        return "";
    }

    /** External links arrive wrapped in youtube.com/redirect?...&q=... */
    private static String unwrapRedirect(String url) {
        if (url == null || !url.contains("/redirect")) {
            return url == null ? "" : url;
        }
        int q = url.indexOf("q=");
        if (q < 0) {
            return url;
        }
        String target = url.substring(q + 2);
        int amp = target.indexOf('&');
        if (amp >= 0) {
            target = target.substring(0, amp);
        }
        try {
            return java.net.URLDecoder.decode(target, "UTF-8");
        } catch (Exception e) {
            return target;
        }
    }

    private static JSONObject findObject(Object node, String key, int depth) {
        if (node == null || depth > 18) {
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
                    JSONObject result =
                            findObject(o.opt(names.optString(i)), key, depth + 1);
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

    // -------------------------------------------------------------- requests

    private static JSONObject webBody() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_VERSION);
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

    private static JSONObject post(String path, JSONObject body)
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
        String text = Http.postJson(API + path + "?prettyPrint=false",
                body.toString(), headers);
        return new JSONObject(text);
    }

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
            if (!value.isEmpty()) {
                visitorData = value;
                return value;
            }
        } catch (Exception ignored) {
        }
        return null;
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
        final String message =
                e.getMessage() == null ? "Network error" : e.getMessage();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
