package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.shivytyahoo.youglidetube.lite.core.Models.Cue;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Discovery surfaces, hand-written for Lite: the on-device guest
 * recommender, Explore shelves, community posts, mixes/radio, scrub
 * preview storyboards, live detection + HLS manifest, music home /
 * artist / album shelves, hashtags and AI labels.
 *
 * Everything speaks InnerTube directly (WEB for feeds, WEB_REMIX for
 * mixes and music, the playback client ladder for storyboard/live) and
 * reuses InnerTube's page harvester, so there is exactly one video
 * renderer parser in the app. Shapes were probed live on 2026-12-16;
 * see tests/probe_discovery.py.
 *
 * Guest taste never leaves the device: channel/topic weights with a
 * slow daily decay live in lite_prefs and only shape which shelves and
 * seed searches Home asks for while signed out. Signed-in Home stays
 * the server feed only.
 */
public final class DiscoveryApi {

    public interface Callback<T> {
        void onResult(T result);

        void onError(String message);
    }

    public static final int SHELF_VIDEOS = 0;
    public static final int SHELF_SHORTS = 1;
    public static final int SHELF_MIXES = 2;
    public static final int SHELF_MUSIC = 3;

    /** One titled row of cards (videos, Shorts, mixes or music items). */
    public static final class Shelf {
        public String title = "";
        public int kind = SHELF_VIDEOS;
        public final List<VideoItem> videos = new ArrayList<VideoItem>();
        public final List<Mix> mixes = new ArrayList<Mix>();
        /** Browse id behind a "more" / artist / album shelf, if any. */
        public String browseId = "";
    }

    /** A radio/mix queue seed: play it, or queue the whole panel. */
    public static final class Mix {
        public String title = "";
        public String playlistId = "";
        public String seedVideoId = "";
        public String thumbUrl = "";
        public final List<VideoItem> videos = new ArrayList<VideoItem>();
    }

    public static final class PollChoice {
        public String text = "";
        /** 0..1 when the server reveals results, else -1. */
        public float voteRatio = -1f;
        public String voteText = "";
        /** performCommentActionEndpoint JSON for voting, if carried. */
        public String voteEndpointJson = "";
        public boolean selected;
    }

    /** One community (backstage) post: text, images, poll or shared video. */
    public static final class Post {
        public String id = "";
        public String author = "";
        public String authorAvatarUrl = "";
        public String authorChannelId = "";
        public String text = "";
        public String publishedText = "";
        public String likeText = "";
        public String commentText = "";
        public final List<String> imageUrls = new ArrayList<String>();
        public final List<PollChoice> poll = new ArrayList<PollChoice>();
        public String pollTotalText = "";
        public VideoItem sharedVideo;
        // Engagement (main-app method): a post like/dislike is a
        // comment action replayed verbatim; endpoints only ride a
        // signed-in (cookie) post list.
        public boolean isLiked;
        public boolean isDisliked;
        public String likeEndpointJson = "";
        public String unlikeEndpointJson = "";
        public String dislikeEndpointJson = "";
        public String undislikeEndpointJson = "";
        /** FEpost_detail params from the reply button, if carried. */
        public String commentEndpointParams = "";
    }

    /** One page of a post's comments plus composer tokens. */
    public static final class PostCommentsPage {
        public Models.CommentsPage page = new Models.CommentsPage();
        public final List<String> createCandidates =
                new ArrayList<String>();
    }

    public static final class PostsPage {
        public final List<Post> posts = new ArrayList<Post>();
        public String continuation;
    }

    /** Live facts from a player response. */
    public static final class LiveInfo {
        public boolean isLive;
        public boolean isLiveContent;
        public boolean isUpcoming;
        public String hlsManifestUrl = "";
        public String dashManifestUrl = "";
        public String title = "";
        public String author = "";
        /** Scheduled start (epoch seconds) for upcoming streams, else 0. */
        public long scheduledStartEpochSec;
    }

    private static final String API = "https://www.youtube.com/youtubei/v1/";
    private static final String MUSIC_API =
            "https://music.youtube.com/youtubei/v1/";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";
    private static final String REMIX_VERSION = "1.20251203.01.00";

    /**
     * Explore destinations: label, browseId, params (may be null).
     * FEtrending/FEexplore answer HTTP 400 on every client (probed in
     * the main app and re-probed for Lite); these destination channels
     * and the news destination are the surfaces that replaced them.
     */
    public static final String[][] DESTINATIONS = {
            {"News", "FEnews_destination", null},
            {"Live", "UC4R8DWoMoI7CAwX8_LjQHig", null},
            {"Gaming", "UCOpNcN46UbXVtpKMrmU4Abg", "Egh0cmVuZGluZw%3D%3D"},
            {"Sports", "UCEgdi0XIXXZ-qJOFPf4JSKw", null},
            {"Learning", "UCtFRv9O2AHqOZjjynzrv-xg", null},
            {"Fashion", "UCrpQ4p1Ql_hG8rKXIKM1MOQ", null},
    };

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Auth auth;
    private static volatile String visitorData;
    private static volatile String visitorLocale = "";

    private DiscoveryApi() {
    }

    /** Cookie sessions personalize explore/community like the web does. */
    public static void setAuth(Auth value) {
        auth = value;
    }

    // ------------------------------------------------------------ taste
    // Parity #22: on-device guest recommender. Weights decay 2%/day,
    // cap at 10, and only the top handful is kept, so the store stays
    // a few hundred bytes however long the app is used.

    private static final String KEY_TASTE_CHANNELS = "taste_channels";
    private static final String KEY_TASTE_TOPICS = "taste_topics";
    public static final String KEY_AI_FILTER = "ai_filter";
    private static final String[] STARTER_TOPICS = {
            "music videos", "cricket highlights", "comedy videos",
            "movie trailers", "news today", "gaming videos", "science",
            "cooking recipes", "travel vlogs", "technology reviews",
    };
    private static final Set<String> STOP_WORDS = new HashSet<String>();
    static {
        String[] words = {"the", "and", "for", "with", "you", "your",
                "this", "that", "from", "are", "was", "how", "what",
                "why", "who", "when", "best", "top", "full", "part",
                "episode", "ep", "vs", "feat", "ft", "live", "official",
                "video", "videos", "youtube", "new", "shorts", "viral",
                "trending", "hd", "4k", "1080p"};
        Collections.addAll(STOP_WORDS, words);
    }

    /** Call when a video actually plays; fractionWatched 0..1 (or -1). */
    public static void recordWatch(Context context, VideoItem item,
                                   float fractionWatched) {
        Settings.captureContext(context);
        if (item == null || AccountExtras.historyPaused(context)) {
            return; // paused history: no taste learning either
        }
        double weight = fractionWatched < 0 ? 1.0
                : 0.4 + Math.min(1.0, fractionWatched) * 1.2;
        if (item.channel != null && !item.channel.trim().isEmpty()) {
            bump(context, KEY_TASTE_CHANNELS, item.channel.trim(), weight);
        }
        for (String topic : topicsOf(item.title)) {
            bump(context, KEY_TASTE_TOPICS, topic, weight * 0.6);
        }
    }

    public static void recordSearch(Context context, String query) {
        Settings.captureContext(context);
        if (AccountExtras.historyPaused(context)
                || query == null || query.trim().isEmpty()) {
            return;
        }
        bump(context, KEY_TASTE_TOPICS, query.trim().toLowerCase(Locale.US),
                1.4);
    }

    public static void clearTaste(Context context) {
        prefs(context).edit().remove(KEY_TASTE_CHANNELS)
                .remove(KEY_TASTE_TOPICS).apply();
    }

    public static List<String> topChannels(Context context, int limit) {
        return topNames(context, KEY_TASTE_CHANNELS, limit);
    }

    public static List<String> topTopics(Context context, int limit) {
        return topNames(context, KEY_TASTE_TOPICS, limit);
    }

    public static boolean hasTaste(Context context) {
        return !topTopics(context, 1).isEmpty()
                || !topChannels(context, 1).isEmpty();
    }

    /** Time-of-day greeting for the guest home header. */
    public static String greeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 5) {
            return "Up late? Here is something to watch";
        }
        if (hour < 12) {
            return "Good morning";
        }
        if (hour < 17) {
            return "Good afternoon";
        }
        if (hour < 22) {
            return "Good evening";
        }
        return "Good night";
    }

    private static List<String> topicsOf(String title) {
        List<String> out = new ArrayList<String>();
        if (title == null) {
            return out;
        }
        for (String raw : title.toLowerCase(Locale.US)
                .split("[^a-z0-9]+")) {
            if (raw.length() >= 4 && !STOP_WORDS.contains(raw)
                    && !out.contains(raw)) {
                out.add(raw);
            }
            if (out.size() >= 4) {
                break;
            }
        }
        return out;
    }

    private static void bump(Context context, String key, String name,
                             double weight) {
        Map<String, double[]> map = readTaste(context, key);
        double[] entry = map.get(name);
        long now = System.currentTimeMillis();
        if (entry == null) {
            entry = new double[]{0, now};
            map.put(name, entry);
        }
        entry[0] = Math.min(10.0, decayed(entry, now) + weight);
        entry[1] = now;
        writeTaste(context, key, map);
    }

    private static double decayed(double[] entry, long now) {
        double days = Math.max(0, now - (long) entry[1]) / 86400000.0;
        return entry[0] * Math.pow(0.98, days);
    }

    private static Map<String, double[]> readTaste(Context context,
                                                   String key) {
        Map<String, double[]> map = new LinkedHashMap<String, double[]>();
        String raw = prefs(context).getString(key, "");
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String line : raw.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length == 3) {
                try {
                    map.put(parts[0], new double[]{
                            Double.parseDouble(parts[1]),
                            Long.parseLong(parts[2])});
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return map;
    }

    private static void writeTaste(Context context, String key,
                                   Map<String, double[]> map) {
        final long now = System.currentTimeMillis();
        List<Map.Entry<String, double[]>> entries =
                new ArrayList<Map.Entry<String, double[]>>(map.entrySet());
        Collections.sort(entries,
                new Comparator<Map.Entry<String, double[]>>() {
                    @Override
                    public int compare(Map.Entry<String, double[]> a,
                                       Map.Entry<String, double[]> b) {
                        return Double.compare(decayed(b.getValue(), now),
                                decayed(a.getValue(), now));
                    }
                });
        StringBuilder sb = new StringBuilder();
        int kept = 0;
        for (Map.Entry<String, double[]> e : entries) {
            if (kept >= 24 || decayed(e.getValue(), now) < 0.15) {
                break;
            }
            sb.append(e.getKey().replace('\t', ' ').replace('\n', ' '))
                    .append('\t').append(e.getValue()[0])
                    .append('\t').append((long) e.getValue()[1]).append('\n');
            kept++;
        }
        prefs(context).edit().putString(key, sb.toString()).apply();
    }

    private static List<String> topNames(Context context, String key,
                                         int limit) {
        final long now = System.currentTimeMillis();
        List<Map.Entry<String, double[]>> entries =
                new ArrayList<Map.Entry<String, double[]>>(
                        readTaste(context, key).entrySet());
        Collections.sort(entries,
                new Comparator<Map.Entry<String, double[]>>() {
                    @Override
                    public int compare(Map.Entry<String, double[]> a,
                                       Map.Entry<String, double[]> b) {
                        return Double.compare(decayed(b.getValue(), now),
                                decayed(a.getValue(), now));
                    }
                });
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, double[]> e : entries) {
            if (out.size() >= limit || decayed(e.getValue(), now) < 0.15) {
                break;
            }
            out.add(e.getKey());
        }
        return out;
    }

    // ------------------------------------------------- guest home shelves

    /**
     * Guest home shelves (#22): Continue watching, Because you watched,
     * Your interests, a daily-rotated Discover shelf and Mixes for you.
     * Each shelf fails independently; the list is never empty when the
     * network answers at all.
     */
    public static void guestShelves(final Context context,
                                    final Callback<List<Shelf>> cb) {
        Settings.captureContext(context);
        final Context app = context.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Shelf> shelves = new ArrayList<Shelf>();
                    Set<String> seen = new HashSet<String>();
                    boolean paused = AccountExtras.historyPaused(app);
                    List<VideoItem> history = paused
                            ? new ArrayList<VideoItem>() : History.list(app);
                    if (!history.isEmpty()) {
                        Shelf cont = new Shelf();
                        cont.title = "Continue watching";
                        for (VideoItem item : history) {
                            if (cont.videos.size() >= 20) {
                                break;
                            }
                            cont.videos.add(item);
                            seen.add(item.id);
                        }
                        shelves.add(cont);
                        try {
                            Shelf because = new Shelf();
                            because.title = "Because you watched "
                                    + shortTitle(history.get(0).title);
                            addFresh(because, nextVideos(history.get(0).id),
                                    seen, 20);
                            if (!because.videos.isEmpty()) {
                                shelves.add(because);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    List<String> interests = new ArrayList<String>();
                    interests.addAll(topChannels(app, 2));
                    interests.addAll(topTopics(app, 2));
                    for (String interest : interests) {
                        try {
                            Shelf shelf = new Shelf();
                            shelf.title = "More " + interest;
                            addFresh(shelf, searchVideos(interest), seen, 20);
                            if (!shelf.videos.isEmpty()) {
                                shelves.add(shelf);
                            }
                        } catch (Exception ignored) {
                        }
                        if (shelves.size() >= 5) {
                            break;
                        }
                    }
                    // Onboarding interests seed the guest feed: one
                    // shelf per picked topic until the shelf cap.
                    for (String topic : onboardingInterests(app)) {
                        if (shelves.size() >= 6) {
                            break;
                        }
                        boolean already = false;
                        for (String interest : interests) {
                            if (interest.equalsIgnoreCase(topic)) {
                                already = true;
                            }
                        }
                        if (already) {
                            continue;
                        }
                        try {
                            Shelf shelf = new Shelf();
                            shelf.title = topic;
                            addFresh(shelf, searchVideos(topic), seen, 20);
                            if (!shelf.videos.isEmpty()) {
                                shelves.add(shelf);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    try {
                        int day = Calendar.getInstance()
                                .get(Calendar.DAY_OF_YEAR);
                        String seed = STARTER_TOPICS[
                                day % STARTER_TOPICS.length];
                        Shelf discover = new Shelf();
                        discover.title = "Discover";
                        addFresh(discover, searchVideos(seed), seen, 24);
                        if (!discover.videos.isEmpty()) {
                            shelves.add(discover);
                        }
                    } catch (Exception ignored) {
                    }
                    List<Mix> mixes = dailyMixes(app);
                    if (!mixes.isEmpty()) {
                        Shelf mixShelf = new Shelf();
                        mixShelf.title = "Mixes for you";
                        mixShelf.kind = SHELF_MIXES;
                        mixShelf.mixes.addAll(mixes);
                        shelves.add(mixShelf);
                    }
                    if (shelves.isEmpty()) {
                        throw new IOException("No videos returned");
                    }
                    deliver(cb, shelves);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Topics picked in onboarding (lite_prefs, one per line). */
    static List<String> onboardingInterests(Context context) {
        List<String> out = new ArrayList<String>();
        String raw = prefs(context).getString("onboarding_interests", "");
        if (raw != null) {
            for (String part : raw.split("\n")) {
                if (!part.trim().isEmpty()) {
                    out.add(part.trim());
                }
            }
        }
        return out;
    }

    private static String shortTitle(String title) {
        if (title == null) {
            return "that";
        }
        return title.length() > 42 ? title.substring(0, 42) + "…" : title;
    }

    private static void addFresh(Shelf shelf, List<VideoItem> items,
                                 Set<String> seen, int cap) {
        for (VideoItem item : items) {
            if (shelf.videos.size() >= cap) {
                return;
            }
            if (seen.add(item.id)) {
                shelf.videos.add(item);
            }
        }
    }

    // ------------------------------------------------------------ explore

    /** Shelves for one DESTINATIONS row (News/Live/Gaming/...). */
    public static void explore(final String[] destination,
                               final Callback<List<Shelf>> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    body.put("browseId", destination[1]);
                    if (destination[2] != null) {
                        body.put("params", destination[2]);
                    }
                    JSONObject root = webPost("browse", body);
                    List<Shelf> shelves = parseShelves(root, destination[0]);
                    if (shelves.isEmpty()) {
                        throw new IOException("Nothing returned for "
                                + destination[0]);
                    }
                    deliver(cb, shelves);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Shelf grouping for browse answers: richShelfRenderer (News/Live/
     * Sports), shelfRenderer (Gaming), reelShelfRenderer (Shorts, #41)
     * and musicCarouselShelfRenderer. Falls back to one flat shelf so a
     * destination never renders blank when its shape rotates.
     */
    static List<Shelf> parseShelves(JSONObject root, String fallbackTitle) {
        List<Shelf> shelves = new ArrayList<Shelf>();
        Set<String> titles = new HashSet<String>();
        collectShelves(root, shelves, titles, 0);
        if (shelves.isEmpty()) {
            Page page = InnerTube.parsePage(root);
            annotateAi(root, page.videos);
            if (!page.videos.isEmpty()) {
                Shelf flat = new Shelf();
                flat.title = fallbackTitle;
                flat.videos.addAll(page.videos);
                shelves.add(flat);
            }
        }
        // AI Filter applies on every Discovery path, not just Explore.
        for (int i = shelves.size() - 1; i >= 0; i--) {
            Shelf shelf = shelves.get(i);
            List<VideoItem> kept = filterAiCaptured(shelf.videos);
            if (kept.size() != shelf.videos.size()) {
                shelf.videos.clear();
                shelf.videos.addAll(kept);
            }
            if (shelf.videos.isEmpty() && shelf.mixes.isEmpty()) {
                shelves.remove(i);
            }
        }
        return shelves;
    }

    private static void collectShelves(Object node, List<Shelf> shelves,
                                       Set<String> titles, int depth) {
        if (node == null || depth > 14 || shelves.size() >= 14) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Shelf shelf = null;
            JSONObject rich = o.optJSONObject("richShelfRenderer");
            JSONObject plain = o.optJSONObject("shelfRenderer");
            JSONObject reel = o.optJSONObject("reelShelfRenderer");
            JSONObject music = o.optJSONObject("musicCarouselShelfRenderer");
            if (rich != null) {
                shelf = shelfFrom(rich, text(rich.optJSONObject("title")));
            } else if (plain != null) {
                JSONObject header = plain.optJSONObject("header");
                JSONObject headerRenderer = header == null ? null
                        : header.optJSONObject("shelfHeaderRenderer");
                String title = headerRenderer == null ? ""
                        : text(headerRenderer.optJSONObject("title"));
                if (title.isEmpty()) {
                    title = text(plain.optJSONObject("title"));
                }
                shelf = shelfFrom(plain, title);
            } else if (reel != null) {
                shelf = new Shelf();
                shelf.kind = SHELF_SHORTS;
                shelf.title = text(reel.optJSONObject("title"));
                if (shelf.title.isEmpty()) {
                    shelf.title = "Shorts";
                }
                harvestShorts(reel, shelf.videos, new HashSet<String>(), 0);
            } else if (music != null) {
                shelf = musicShelfFrom(music);
            }
            if (shelf != null && !shelf.videos.isEmpty()) {
                String key = shelf.title.toLowerCase(Locale.US);
                if (titles.add(key)) {
                    shelves.add(shelf);
                }
                return; // do not descend into a shelf we already took
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectShelves(o.opt(names.optString(i)), shelves,
                            titles, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectShelves(a.opt(i), shelves, titles, depth + 1);
            }
        }
    }

    private static Shelf shelfFrom(JSONObject node, String title) {
        Shelf shelf = new Shelf();
        shelf.title = title == null || title.isEmpty() ? "Videos" : title;
        Page page = InnerTube.parsePage(node);
        annotateAi(node, page.videos);
        for (VideoItem item : page.videos) {
            if (shelf.videos.size() >= 24) {
                break;
            }
            shelf.videos.add(item);
        }
        // A shelf of Shorts lockups arrives with no videoRenderer items;
        // keep it as a Shorts shelf instead of dropping it (#41).
        if (shelf.videos.isEmpty()) {
            harvestShorts(node, shelf.videos, new HashSet<String>(), 0);
            if (!shelf.videos.isEmpty()) {
                shelf.kind = SHELF_SHORTS;
            }
        }
        return shelf;
    }

    /** reelItemRenderer / shorts lockups -> portrait Shorts cards. */
    private static void harvestShorts(Object node, List<VideoItem> out,
                                      Set<String> seen, int depth) {
        if (node == null || depth > 12 || out.size() >= 24) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject reel = o.optJSONObject("reelItemRenderer");
            if (reel != null) {
                String id = reel.optString("videoId");
                if (id.length() == 11 && seen.add(id)) {
                    VideoItem item = new VideoItem(id,
                            text(reel.optJSONObject("headline")), "",
                            text(reel.optJSONObject("viewCountText")),
                            "Shorts");
                    out.add(item);
                }
            }
            JSONObject lockup = o.optJSONObject("lockupViewModel");
            if (lockup != null
                    && lockup.optString("contentType").contains("SHORT")) {
                String id = lockup.optString("contentId");
                if (id.length() == 11 && seen.add(id)) {
                    String title = "";
                    JSONObject metadata = lockup.optJSONObject("metadata");
                    JSONObject vm = metadata == null ? null
                            : metadata.optJSONObject("lockupMetadataViewModel");
                    JSONObject titleObj = vm == null ? null
                            : vm.optJSONObject("title");
                    if (titleObj != null) {
                        title = titleObj.optString("content");
                    }
                    out.add(new VideoItem(id, title, "", "", "Shorts"));
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestShorts(o.opt(names.optString(i)), out, seen,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                harvestShorts(a.opt(i), out, seen, depth + 1);
            }
        }
    }

    // ------------------------------------------------------ community (#30)

    /**
     * Community posts for a channel (text / image / poll / shared
     * video). Reading works as guest; voting and liking need sign-in
     * and stay with the engagement layer.
     */
    public static void communityPosts(final String channelId,
                                      final String continuation,
                                      final Callback<PostsPage> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", channelId);
                        body.put("params", SearchApi.TAB_POSTS);
                    }
                    deliver(cb, parsePosts(webPost("browse", body)));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    static PostsPage parsePosts(JSONObject root) {
        PostsPage page = new PostsPage();
        Set<String> seen = new HashSet<String>();
        collectPosts(root, page, seen, 0);
        return page;
    }

    private static void collectPosts(Object node, PostsPage page,
                                     Set<String> seen, int depth) {
        if (node == null || depth > 16) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject renderer = null;
            JSONObject thread = o.optJSONObject("backstagePostThreadRenderer");
            if (thread != null) {
                JSONObject post = thread.optJSONObject("post");
                renderer = post == null ? null
                        : post.optJSONObject("backstagePostRenderer");
            }
            if (renderer == null) {
                renderer = o.optJSONObject("postRenderer");
            }
            if (renderer != null) {
                Post post = postFrom(renderer);
                if (post != null && seen.add(post.id)) {
                    page.posts.add(post);
                }
                return;
            }
            if (page.continuation == null
                    && o.has("continuationItemRenderer")) {
                JSONObject item = o.optJSONObject("continuationItemRenderer");
                JSONObject endpoint = item == null ? null
                        : item.optJSONObject("continuationEndpoint");
                JSONObject command = endpoint == null ? null
                        : endpoint.optJSONObject("continuationCommand");
                if (command != null
                        && !command.optString("token").isEmpty()) {
                    page.continuation = command.optString("token");
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectPosts(o.opt(names.optString(i)), page, seen,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectPosts(a.opt(i), page, seen, depth + 1);
            }
        }
    }

    private static Post postFrom(JSONObject r) {
        String id = r.optString("postId");
        if (id.isEmpty()) {
            return null;
        }
        Post post = new Post();
        post.id = id;
        post.author = text(r.optJSONObject("authorText"));
        post.authorAvatarUrl = firstThumb(r.optJSONObject("authorThumbnail"));
        post.authorChannelId = findBrowseId(r.optJSONObject("authorEndpoint"),
                0);
        post.text = text(r.optJSONObject("contentText"));
        post.publishedText = text(r.optJSONObject("publishedTimeText"));
        post.likeText = text(r.optJSONObject("voteCount"));
        JSONObject buttons = r.optJSONObject("actionButtons");
        JSONObject actionRenderer = buttons == null ? null
                : buttons.optJSONObject("commentActionButtonsRenderer");
        JSONObject reply = actionRenderer == null ? null
                : actionRenderer.optJSONObject("replyButton");
        JSONObject replyRenderer = reply == null ? null
                : reply.optJSONObject("buttonRenderer");
        if (replyRenderer != null) {
            post.commentText = text(replyRenderer.optJSONObject("text"));
            JSONObject nav = replyRenderer.optJSONObject(
                    "navigationEndpoint");
            JSONObject browse = nav == null ? null
                    : nav.optJSONObject("browseEndpoint");
            if (browse == null && nav != null) {
                JSONObject signIn = nav.optJSONObject("signInEndpoint");
                JSONObject next = signIn == null ? null
                        : signIn.optJSONObject("nextEndpoint");
                browse = next == null ? null
                        : next.optJSONObject("browseEndpoint");
            }
            if (browse != null) {
                post.commentEndpointParams =
                        browse.optString("params");
            }
        }
        parsePostToggle(actionRenderer, "likeButton", post, true);
        parsePostToggle(actionRenderer, "dislikeButton", post, false);
        JSONObject attachment = r.optJSONObject("backstageAttachment");
        if (attachment != null) {
            parseAttachment(attachment, post);
        }
        return post;
    }

    private static void parseAttachment(JSONObject attachment, Post post) {
        // Multi-image first: it nests one backstageImageRenderer per
        // photo, and a first-image search would drop the rest.
        JSONObject multi = attachment.optJSONObject("postMultiImageRenderer");
        if (multi != null) {
            JSONArray images = multi.optJSONArray("images");
            if (images != null) {
                for (int i = 0; i < images.length(); i++) {
                    JSONObject entry = images.optJSONObject(i);
                    JSONObject image = entry == null ? null
                            : entry.optJSONObject("backstageImageRenderer");
                    String url = image == null ? ""
                            : firstThumb(image.optJSONObject("image"));
                    if (!url.isEmpty()) {
                        post.imageUrls.add(url);
                    }
                }
            }
            if (!post.imageUrls.isEmpty()) {
                return;
            }
        }
        JSONObject single = attachment.optJSONObject("backstageImageRenderer");
        if (single != null) {
            String url = firstThumb(single.optJSONObject("image"));
            if (!url.isEmpty()) {
                post.imageUrls.add(url);
            }
            return;
        }
        JSONObject poll = attachment.optJSONObject("pollRenderer");
        if (poll != null) {
            JSONArray choices = poll.optJSONArray("choices");
            if (choices != null) {
                for (int i = 0; i < choices.length(); i++) {
                    JSONObject entry = choices.optJSONObject(i);
                    if (entry == null) {
                        continue;
                    }
                    PollChoice choice = new PollChoice();
                    choice.text = text(entry.optJSONObject("text"));
                    if (entry.has("voteRatioIfSelected")) {
                        choice.voteRatio =
                                (float) entry.optDouble("voteRatioIfSelected",
                                        -1);
                    }
                    choice.voteText = text(entry.optJSONObject("numVotes"));
                    if (choice.voteText.isEmpty()) {
                        choice.voteText = text(entry.optJSONObject(
                                "votePercentageIfSelected"));
                    }
                    JSONObject vote = findObject(entry,
                            "performCommentActionEndpoint", 0);
                    if (vote != null) {
                        choice.voteEndpointJson = vote.toString();
                    }
                    choice.selected = entry.optBoolean("selected")
                            || entry.optBoolean("isSelected");
                    if (!choice.text.isEmpty()) {
                        post.poll.add(choice);
                    }
                }
            }
            post.pollTotalText = text(poll.optJSONObject("totalVotes"));
            return;
        }
        JSONObject video = attachment.optJSONObject("videoRenderer");
        if (video != null) {
            Page page = InnerTube.parsePage(attachment);
            if (!page.videos.isEmpty()) {
                post.sharedVideo = page.videos.get(0);
            }
        }
    }


    private static void parsePostToggle(JSONObject actionRenderer,
                                        String key, Post post,
                                        boolean like) {
        JSONObject holder = actionRenderer == null ? null
                : actionRenderer.optJSONObject(key);
        if (holder == null) {
            return;
        }
        JSONObject toggle = holder.optJSONObject("toggleButtonRenderer");
        if (toggle != null) {
            boolean toggled = toggle.optBoolean("isToggled");
            if (like) {
                post.isLiked = toggled;
            } else {
                post.isDisliked = toggled;
            }
            JSONObject def = findObject(
                    toggle.optJSONObject("defaultServiceEndpoint"),
                    "performCommentActionEndpoint", 0);
            JSONObject tog = findObject(
                    toggle.optJSONObject("toggledServiceEndpoint"),
                    "performCommentActionEndpoint", 0);
            if (like) {
                post.likeEndpointJson = def == null ? "" : def.toString();
                post.unlikeEndpointJson =
                        tog == null ? "" : tog.toString();
            } else {
                post.dislikeEndpointJson =
                        def == null ? "" : def.toString();
                post.undislikeEndpointJson =
                        tog == null ? "" : tog.toString();
            }
            return;
        }
        JSONObject button = holder.optJSONObject("buttonRenderer");
        JSONObject endpoint = button == null ? null : findObject(
                button.optJSONObject("serviceEndpoint"),
                "performCommentActionEndpoint", 0);
        if (endpoint != null) {
            if (like) {
                post.likeEndpointJson = endpoint.toString();
            } else {
                post.dislikeEndpointJson = endpoint.toString();
            }
        }
    }

    /**
     * A post's comments (main-app method): browse FEpost_detail with
     * the reply button's params, signed-in when a cookie session
     * exists so composer/vote/reply tokens ride along.
     *
     * Live-probed 2026-12-19: the FEpost_detail answer carries NO
     * comments at all — only the post plus a comments-section
     * (targetId "comments-section", sectionIdentifier
     * "comment-item-section") holding one continuationItemRenderer.
     * The actual comment page comes from following that token on the
     * browse route (the next route answers empty for post tokens).
     * The old code never followed it, so the sheet always showed
     * "No comments yet" even on posts with hundreds of comments.
     */
    // First-page post-comments cache + in-flight dedupe, same method
    // as video comments: the fetch is a two-hop chain (FEpost_detail
    // placeholder token, then the comment page), so the sheet must
    // open from a page prefetched while the Posts list was on screen
    // instead of paying both hops after the tap. Dedicated pool so
    // prefetches never queue behind feed work (or the sheet itself).
    private static final Map<String, PostCommentsPage>
            POST_COMMENTS_CACHE =
            new LinkedHashMap<String, PostCommentsPage>();
    private static final Map<String, Long> POST_COMMENTS_CACHE_AT =
            new LinkedHashMap<String, Long>();
    private static final Map<String,
            List<Callback<PostCommentsPage>>>
            POST_COMMENTS_IN_FLIGHT =
            new LinkedHashMap<String,
                    List<Callback<PostCommentsPage>>>();
    private static final ExecutorService POST_COMMENTS_POOL =
            Executors.newFixedThreadPool(4);
    private static final long POST_COMMENTS_TTL_MS = 10 * 60 * 1000L;
    private static final int POST_COMMENTS_CACHE_MAX = 12;

    /** Synchronous first-page peek for instant sheet paint. */
    public static PostCommentsPage cachedPostComments(String postId) {
        if (postId == null) {
            return null;
        }
        synchronized (POST_COMMENTS_CACHE) {
            PostCommentsPage cached = POST_COMMENTS_CACHE.get(postId);
            Long at = POST_COMMENTS_CACHE_AT.get(postId);
            if (cached != null && at != null
                    && System.currentTimeMillis() - at
                            < POST_COMMENTS_TTL_MS) {
                return cached;
            }
        }
        return null;
    }

    /** Drop a post's cached page (after posting, so reload is fresh). */
    public static void invalidatePostComments(String postId) {
        if (postId == null) {
            return;
        }
        synchronized (POST_COMMENTS_CACHE) {
            POST_COMMENTS_CACHE.remove(postId);
            POST_COMMENTS_CACHE_AT.remove(postId);
        }
    }

    /** Warm a post's first comments page while the list is shown. */
    public static void prefetchPostComments(Post post) {
        if (post == null || post.id == null || post.id.isEmpty()) {
            return;
        }
        postComments(post, null, new Callback<PostCommentsPage>() {
            @Override
            public void onResult(PostCommentsPage page) {
            }

            @Override
            public void onError(String message) {
            }
        });
    }

    public static void postComments(final Post post,
                                    final String continuation,
                                    final Callback<PostCommentsPage> cb) {
        final String postId = post == null ? null : post.id;
        if (continuation == null && postId != null) {
            synchronized (POST_COMMENTS_CACHE) {
                PostCommentsPage cached = cachedPostComments(postId);
                if (cached != null) {
                    Diagnostics.log("Post comments cache hit post="
                            + postId);
                    deliver(cb, cached);
                    return;
                }
                List<Callback<PostCommentsPage>> waiters =
                        POST_COMMENTS_IN_FLIGHT.get(postId);
                if (waiters != null) {
                    waiters.add(cb);
                    return;
                }
                waiters = new ArrayList<Callback<PostCommentsPage>>();
                waiters.add(cb);
                POST_COMMENTS_IN_FLIGHT.put(postId, waiters);
            }
        }
        final long startedMs = System.currentTimeMillis();
        POST_COMMENTS_POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    PostCommentsPage result =
                            postCommentsSync(post, continuation);
                    Diagnostics.log("Post comments: items="
                            + result.page.comments.size()
                            + " createParams="
                            + result.createCandidates.size()
                            + " continuation="
                            + (result.page.continuation != null)
                            + " loaded in "
                            + (System.currentTimeMillis() - startedMs)
                            + "ms");
                    if (continuation == null && postId != null) {
                        List<Callback<PostCommentsPage>> waiters;
                        synchronized (POST_COMMENTS_CACHE) {
                            POST_COMMENTS_CACHE.put(postId, result);
                            POST_COMMENTS_CACHE_AT.put(postId,
                                    System.currentTimeMillis());
                            while (POST_COMMENTS_CACHE.size()
                                    > POST_COMMENTS_CACHE_MAX) {
                                String eldest = POST_COMMENTS_CACHE
                                        .keySet().iterator().next();
                                POST_COMMENTS_CACHE.remove(eldest);
                                POST_COMMENTS_CACHE_AT.remove(eldest);
                            }
                            waiters = POST_COMMENTS_IN_FLIGHT
                                    .remove(postId);
                        }
                        if (waiters != null) {
                            for (Callback<PostCommentsPage> waiter
                                    : waiters) {
                                deliver(waiter, result);
                            }
                        } else {
                            deliver(cb, result);
                        }
                    } else {
                        deliver(cb, result);
                    }
                } catch (Exception e) {
                    Diagnostics.log("Post comments failed: "
                            + e.getMessage());
                    if (continuation == null && postId != null) {
                        List<Callback<PostCommentsPage>> waiters;
                        synchronized (POST_COMMENTS_CACHE) {
                            waiters = POST_COMMENTS_IN_FLIGHT
                                    .remove(postId);
                        }
                        if (waiters != null) {
                            for (Callback<PostCommentsPage> waiter
                                    : waiters) {
                                deliverError(waiter, e);
                            }
                        } else {
                            deliverError(cb, e);
                        }
                    } else {
                        deliverError(cb, e);
                    }
                }
            }
        });
    }

    private static PostCommentsPage postCommentsSync(Post post,
            String continuation) throws Exception {
        JSONObject body = webBody();
        if (continuation != null) {
            body.put("continuation", continuation);
        } else {
            body.put("browseId", "FEpost_detail");
            if (post != null && post.commentEndpointParams != null
                    && !post.commentEndpointParams.isEmpty()) {
                body.put("params", post.commentEndpointParams);
            } else if (post != null) {
                body.put("canonicalBaseUrl", "/post/" + post.id);
            }
        }
        JSONObject root = webPost("browse", body);
        PostCommentsPage result = new PostCommentsPage();
        result.page = InnerTube.parseComments(root);
        AccountExtras.CommentSession session =
                AccountExtras.parseCommentSession(root);
        result.createCandidates.addAll(session.createCandidates);
        // First page: follow the comments-section placeholder token
        // (and one more hop if that answer is still an empty shell).
        String token = result.page.continuation;
        if (token == null) {
            token = commentsSectionToken(root, 0);
        }
        int hops = 0;
        while (continuation == null
                && result.page.comments.isEmpty()
                && token != null && hops < 2) {
            hops++;
            PostCommentsPage next = postCommentsSync(post, token);
            for (String candidate : result.createCandidates) {
                if (!next.createCandidates.contains(candidate)) {
                    next.createCandidates.add(candidate);
                }
            }
            if (next.page.countText.isEmpty()) {
                next.page.countText = result.page.countText;
            }
            String nextToken = next.page.continuation;
            result = next;
            token = nextToken != null && !nextToken.equals(token)
                    ? nextToken : null;
        }
        return result;
    }

    /**
     * Continuation token inside the post page's comments section
     * placeholder, or null when the section is absent (comments off).
     */
    private static String commentsSectionToken(Object node, int depth) {
        if (node == null || depth > 18) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject section = o.optJSONObject("itemSectionRenderer");
            if (section != null
                    && ("comments-section".equals(
                            section.optString("targetId"))
                    || "comment-item-section".equals(
                            section.optString("sectionIdentifier")))) {
                JSONObject command = findObject(section,
                        "continuationCommand", 0);
                String token = command == null ? ""
                        : command.optString("token");
                if (!token.isEmpty()) {
                    return token;
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = commentsSectionToken(
                            o.opt(names.optString(i)), depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = commentsSectionToken(a.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** One replies-thread page for a post comment (browse route). */
    public static void postCommentReplies(final String token,
            final Callback<Models.CommentsPage> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = webBody();
                    body.put("continuation", token);
                    JSONObject root = webPost("browse", body);
                    Models.CommentsPage page =
                            InnerTube.parseReplies(root);
                    if (page.comments.isEmpty()) {
                        page = InnerTube.parseComments(root);
                        for (Models.CommentItem item : page.comments) {
                            item.isReply = true;
                        }
                    }
                    Diagnostics.log("Post comment replies: items="
                            + page.comments.size());
                    deliver(cb, page);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    // --------------------------------------------------------- mixes (#32)

    /**
     * Radio queue for a seed video. Proven route: WEB_REMIX next with
     * playlistId RD&lt;videoId&gt; (WEB next returns no panel). The
     * panel's first item is the seed itself.
     */
    public static void mix(final String seedVideoId,
                           final Callback<Mix> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, mixSync(seedVideoId));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static Mix mixSync(String seedVideoId) throws Exception {
        JSONObject body = remixBody();
        body.put("videoId", seedVideoId);
        body.put("playlistId", "RD" + seedVideoId);
        JSONObject root = remixPost("next", body);
        Mix mix = new Mix();
        mix.seedVideoId = seedVideoId;
        mix.playlistId = "RD" + seedVideoId;
        mix.thumbUrl = "https://i.ytimg.com/vi/" + seedVideoId + "/hq720.jpg";
        JSONObject panel = findObject(root, "playlistPanelRenderer", 0);
        if (panel != null) {
            mix.title = text(panel.optJSONObject("title"));
            JSONArray contents = panel.optJSONArray("contents");
            if (contents != null) {
                for (int i = 0; i < contents.length(); i++) {
                    JSONObject entry = contents.optJSONObject(i);
                    JSONObject r = entry == null ? null
                            : entry.optJSONObject(
                                    "playlistPanelVideoRenderer");
                    if (r == null || r.optString("videoId").isEmpty()) {
                        continue;
                    }
                    VideoItem item = new VideoItem(r.optString("videoId"),
                            text(r.optJSONObject("title")),
                            text(r.optJSONObject("shortBylineText")), "",
                            text(r.optJSONObject("lengthText")));
                    String browseId = findBrowseId(
                            r.optJSONObject("shortBylineText"), 0);
                    if (browseId != null) {
                        item.channelId = browseId;
                    }
                    mix.videos.add(item);
                }
            }
        }
        annotateAi(root, mix.videos);
        if (mix.title.isEmpty()) {
            mix.title = "Mix";
        }
        if (mix.videos.isEmpty()) {
            // Fall back to up-next so Play mix never dead-ends.
            mix.videos.addAll(nextVideos(seedVideoId));
        }
        List<VideoItem> keptMix = filterAiCaptured(mix.videos);
        if (keptMix.size() != mix.videos.size() && !keptMix.isEmpty()) {
            mix.videos.clear();
            mix.videos.addAll(keptMix);
        }
        if (mix.videos.isEmpty()) {
            throw new IOException("No mix returned");
        }
        return mix;
    }

    /**
     * Mix cards built locally from history/taste (no network): each
     * opens mix(seed) when tapped. This is the Daily Mix shape Lite
     * can afford — seeds from what was actually watched.
     */
    public static List<Mix> dailyMixes(Context context) {
        List<Mix> mixes = new ArrayList<Mix>();
        Set<String> seeds = new HashSet<String>();
        for (VideoItem item : History.list(context)) {
            if (mixes.size() >= 6) {
                break;
            }
            if (!seeds.add(item.id)) {
                continue;
            }
            Mix mix = new Mix();
            mix.seedVideoId = item.id;
            mix.playlistId = "RD" + item.id;
            mix.thumbUrl = item.thumbUrl();
            mix.title = item.channel == null || item.channel.isEmpty()
                    ? "Mix: " + shortTitle(item.title)
                    : item.channel + " Mix";
            mixes.add(mix);
        }
        return mixes;
    }

    // ---------------------------------------------- storyboard scrub (#7)

    /** One scrub-preview frame inside a sprite sheet. */
    public static final class StoryboardTile {
        public String sheetUrl = "";
        public int left;
        public int top;
        public int width;
        public int height;
        /** Real sheet size: the last sheet is short, so draw at this
         *  size before cropping or end-of-video tiles misplace. */
        public int sheetWidth;
        public int sheetHeight;
    }

    /** One resolution level of a video's storyboard. */
    public static final class StoryboardLevel {
        public int index;
        public int thumbWidth;
        public int thumbHeight;
        public int frameCount;
        public int columns;
        public int rows;
        public long intervalMs;
        String baseUrl;
        String nameTemplate;
        String signature;

        public StoryboardTile tileAt(long positionMs) {
            int perSheet = columns * rows;
            if (perSheet <= 0 || frameCount <= 0 || intervalMs <= 0) {
                return null;
            }
            int frame = (int) Math.min(frameCount - 1,
                    Math.max(0, positionMs) / intervalMs);
            int sheet = frame / perSheet;
            int within = frame % perSheet;
            int framesOnSheet = Math.min(perSheet,
                    frameCount - sheet * perSheet);
            int rowsOnSheet = (framesOnSheet + columns - 1) / columns;
            StoryboardTile tile = new StoryboardTile();
            tile.sheetUrl = baseUrl
                    .replace("$L", String.valueOf(index))
                    .replace("$N", nameTemplate.replace("$M",
                            String.valueOf(sheet)))
                    + "&sigh=" + signature;
            tile.left = (within % columns) * thumbWidth;
            tile.top = (within / columns) * thumbHeight;
            tile.width = thumbWidth;
            tile.height = thumbHeight;
            tile.sheetWidth = columns * thumbWidth;
            tile.sheetHeight = rowsOnSheet * thumbHeight;
            return tile;
        }
    }

    public static final class Storyboard {
        public final List<StoryboardLevel> levels =
                new ArrayList<StoryboardLevel>();

        /** Level whose frames are closest to the drawn width. */
        public StoryboardLevel levelFor(int targetWidthPx) {
            StoryboardLevel best = null;
            for (StoryboardLevel level : levels) {
                if (best == null || Math.abs(level.thumbWidth
                        - targetWidthPx) < Math.abs(best.thumbWidth
                        - targetWidthPx)) {
                    best = level;
                }
            }
            return best;
        }

        public StoryboardTile tileAt(long positionMs, int targetWidthPx) {
            StoryboardLevel level = levelFor(targetWidthPx);
            return level == null ? null : level.tileAt(positionMs);
        }
    }

    /**
     * Fetch the storyboard spec. Proven: the ANDROID_VR player answer
     * carries playerStoryboardSpecRenderer; WEB answers UNPLAYABLE
     * with no spec on this network, so it is not tried first.
     */
    public static void storyboard(final String videoId,
                                  final long durationMs,
                                  final Callback<Storyboard> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String spec = "";
                    Exception last = null;
                    for (String[] client : PLAYER_CLIENTS) {
                        try {
                            JSONObject root = playerPost(videoId, client);
                            JSONObject holder = findObject(root,
                                    "playerStoryboardSpecRenderer", 0);
                            if (holder != null) {
                                spec = holder.optString("spec");
                            }
                            if (!spec.isEmpty()) {
                                break;
                            }
                        } catch (Exception e) {
                            last = e;
                        }
                    }
                    Storyboard board = parseStoryboard(spec, durationMs);
                    if (board.levels.isEmpty()) {
                        throw last != null ? last
                                : new IOException("No storyboard");
                    }
                    deliver(cb, board);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Spec format: baseUrl|level|level..., each level eight
     * '#'-separated fields (width, height, frames, columns, rows,
     * intervalMs, name template, signature). Level 0 declares interval
     * 0 and spreads frames over the whole duration instead.
     */
    public static Storyboard parseStoryboard(String spec, long durationMs) {
        Storyboard board = new Storyboard();
        if (spec == null || spec.isEmpty()) {
            return board;
        }
        String[] segments = spec.split("\\|", -1);
        if (segments.length < 2 || !segments[0].contains("$L")
                || !segments[0].contains("$N")) {
            return board;
        }
        for (int i = 1; i < segments.length; i++) {
            String[] f = segments[i].split("#", -1);
            if (f.length < 8) {
                continue;
            }
            try {
                StoryboardLevel level = new StoryboardLevel();
                level.index = i - 1;
                level.thumbWidth = Integer.parseInt(f[0]);
                level.thumbHeight = Integer.parseInt(f[1]);
                level.frameCount = Integer.parseInt(f[2]);
                level.columns = Integer.parseInt(f[3]);
                level.rows = Integer.parseInt(f[4]);
                long declared = Long.parseLong(f[5]);
                level.intervalMs = declared > 0 ? declared
                        : (level.frameCount > 0
                                ? durationMs / level.frameCount : 0);
                level.baseUrl = segments[0];
                level.nameTemplate = f[6];
                level.signature = f[7];
                if (level.thumbWidth > 0 && level.thumbHeight > 0
                        && level.frameCount > 0 && level.columns > 0
                        && level.rows > 0 && level.intervalMs > 0
                        && !level.nameTemplate.isEmpty()
                        && !level.signature.isEmpty()) {
                    board.levels.add(level);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return board;
    }

    // --------------------------------------------------------- live (#18)

    /**
     * Live detection + manifest. Proven 2026-12-16: VISIONOS (already
     * ladder rung 0 in InnerTube) returns streamingData.hlsManifestUrl
     * for live; IOS returns isLive with adaptive formats that carry no
     * init/index ranges, so the DASH builder cannot use them and there
     * are no progressive formats. HLS is therefore the live route and
     * needs the media3-exoplayer-hls module (see HOOKS-discovery.md).
     */
    public static void liveInfo(final String videoId,
                                final Callback<LiveInfo> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    LiveInfo best = null;
                    Exception last = null;
                    // VISIONOS first: it is the rung that carries HLS.
                    int[] order = {1, 0, 2};
                    for (int index : order) {
                        String[] client = PLAYER_CLIENTS[index];
                        try {
                            LiveInfo info = parseLive(
                                    playerPost(videoId, client));
                            if (best == null) {
                                best = info;
                            }
                            if (!info.hlsManifestUrl.isEmpty()
                                    || !info.dashManifestUrl.isEmpty()) {
                                best = info;
                                break;
                            }
                            if (info.isLive && best != null
                                    && !best.isLive) {
                                best = info;
                            }
                        } catch (Exception e) {
                            last = e;
                        }
                    }
                    if (best == null) {
                        throw last != null ? last
                                : new IOException("No player answer");
                    }
                    deliver(cb, best);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    static LiveInfo parseLive(JSONObject root) {
        LiveInfo info = new LiveInfo();
        JSONObject details = root.optJSONObject("videoDetails");
        if (details != null) {
            info.isLive = details.optBoolean("isLive");
            info.isLiveContent = details.optBoolean("isLiveContent");
            info.title = details.optString("title");
            info.author = details.optString("author");
        }
        JSONObject streaming = root.optJSONObject("streamingData");
        if (streaming != null) {
            info.hlsManifestUrl = streaming.optString("hlsManifestUrl");
            info.dashManifestUrl = streaming.optString("dashManifestUrl");
        }
        JSONObject status = root.optJSONObject("playabilityStatus");
        JSONObject streamability = status == null ? null
                : status.optJSONObject("liveStreamability");
        JSONObject renderer = streamability == null ? null
                : streamability.optJSONObject("liveStreamabilityRenderer");
        if (renderer != null) {
            info.isUpcoming = renderer.optBoolean("isLive")
                    && info.hlsManifestUrl.isEmpty() && !info.isLive;
            JSONObject slate = renderer.optJSONObject("offlineSlate");
            JSONObject slateRenderer = slate == null ? null
                    : slate.optJSONObject("liveStreamOfflineSlateRenderer");
            if (slateRenderer != null) {
                info.scheduledStartEpochSec =
                        slateRenderer.optLong("scheduledStartTime");
                if (info.scheduledStartEpochSec > 0) {
                    info.isUpcoming = true;
                }
            }
        }
        if (!info.hlsManifestUrl.isEmpty() && info.isLiveContent) {
            info.isLive = true;
        }
        return info;
    }

    /** Cheap card-level live guess before any player request. */
    public static boolean looksLive(VideoItem item) {
        if (item == null) {
            return false;
        }
        String meta = item.meta == null ? ""
                : item.meta.toLowerCase(Locale.US);
        return "LIVE".equals(item.duration)
                || meta.contains("watching")
                || meta.startsWith("live");
    }

    // ------------------------------------------------- music shelves (#66-68)

    /** YouTube Music home shelves (WEB_REMIX FEmusic_home). */
    public static void musicHome(final Callback<List<Shelf>> cb) {
        musicBrowse("FEmusic_home", "Music", cb);
    }

    /**
     * Artist / album / playlist page by browse id (the ids music
     * shelves carry in Shelf.browseId / VideoItem.channelId). Items
     * with a video id play; items with only a browse id open another
     * musicBrowse page — that is the discography walk.
     */
    public static void musicBrowse(final String browseId,
                                   final String fallbackTitle,
                                   final Callback<List<Shelf>> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = remixBody();
                    body.put("browseId", browseId);
                    JSONObject root = remixPost("browse", body);
                    List<Shelf> shelves = parseShelves(root, fallbackTitle);
                    if (shelves.isEmpty()) {
                        Shelf flat = musicFlatShelf(root, fallbackTitle);
                        if (!flat.videos.isEmpty()) {
                            shelves.add(flat);
                        }
                    }
                    if (shelves.isEmpty()) {
                        throw new IOException("Nothing returned");
                    }
                    deliver(cb, shelves);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static Shelf musicShelfFrom(JSONObject node) {
        Shelf shelf = new Shelf();
        shelf.kind = SHELF_MUSIC;
        JSONObject header = findObject(node,
                "musicCarouselShelfBasicHeaderRenderer", 0);
        shelf.title = header == null ? "Music"
                : text(header.optJSONObject("title"));
        if (shelf.title.isEmpty()) {
            shelf.title = "Music";
        }
        harvestMusicItems(node, shelf.videos, new HashSet<String>(), 0);
        return shelf;
    }

    private static Shelf musicFlatShelf(JSONObject root, String title) {
        Shelf shelf = new Shelf();
        shelf.kind = SHELF_MUSIC;
        shelf.title = title == null || title.isEmpty() ? "Music" : title;
        harvestMusicItems(root, shelf.videos, new HashSet<String>(), 0);
        return shelf;
    }

    private static void harvestMusicItems(Object node, List<VideoItem> out,
                                          Set<String> seen, int depth) {
        if (node == null || depth > 14 || out.size() >= 40) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject twoRow = o.optJSONObject("musicTwoRowItemRenderer");
            JSONObject listItem =
                    o.optJSONObject("musicResponsiveListItemRenderer");
            VideoItem item = null;
            if (twoRow != null) {
                item = musicItem(text(twoRow.optJSONObject("title")),
                        text(twoRow.optJSONObject("subtitle")),
                        twoRow.optJSONObject("navigationEndpoint"),
                        firstThumb(twoRow.optJSONObject("thumbnailRenderer")));
            } else if (listItem != null) {
                String title = "";
                String subtitle = "";
                JSONArray columns = listItem.optJSONArray("flexColumns");
                if (columns != null) {
                    for (int i = 0; i < columns.length() && i < 2; i++) {
                        JSONObject column = columns.optJSONObject(i);
                        JSONObject renderer = column == null ? null
                                : column.optJSONObject(
                                        "musicResponsiveListItemFlexColumnRenderer");
                        String value = renderer == null ? ""
                                : text(renderer.optJSONObject("text"));
                        if (i == 0) {
                            title = value;
                        } else {
                            subtitle = value;
                        }
                    }
                }
                JSONObject overlay = listItem.optJSONObject("overlay");
                item = musicItem(title, subtitle,
                        listItem.optJSONObject("navigationEndpoint"),
                        firstThumb(listItem.optJSONObject("thumbnail")));
                if (item != null && item.id.isEmpty() && overlay != null) {
                    String videoId = findVideoId(overlay, 0);
                    if (videoId != null) {
                        item.id = videoId;
                    }
                }
            }
            if (item != null && !item.title.isEmpty()) {
                String key = item.id.isEmpty() ? item.channelId : item.id;
                if (!key.isEmpty() && seen.add(key)) {
                    out.add(item);
                }
                return;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestMusicItems(o.opt(names.optString(i)), out, seen,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                harvestMusicItems(a.opt(i), out, seen, depth + 1);
            }
        }
    }

    /**
     * Music item encoding in VideoItem: id = video id when playable,
     * channelId = browse id (artist/album) when it opens a page,
     * channel = subtitle line, channelAvatarUrl = cover art.
     */
    private static VideoItem musicItem(String title, String subtitle,
                                       JSONObject endpoint, String thumb) {
        if (title == null || title.isEmpty()) {
            return null;
        }
        String videoId = "";
        String browseId = "";
        if (endpoint != null) {
            JSONObject watch = endpoint.optJSONObject("watchEndpoint");
            if (watch != null) {
                videoId = watch.optString("videoId");
            }
            JSONObject browse = endpoint.optJSONObject("browseEndpoint");
            if (browse != null) {
                browseId = browse.optString("browseId");
            }
        }
        VideoItem item = new VideoItem(videoId, title,
                subtitle == null ? "" : subtitle, "", "");
        item.channelId = browseId;
        item.channelAvatarUrl = thumb == null ? "" : thumb;
        return item;
    }

    private static String findVideoId(Object node, int depth) {
        if (node == null || depth > 8) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String id = o.optString("videoId");
            if (id.length() == 11) {
                return id;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findVideoId(o.opt(names.optString(i)),
                            depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findVideoId(a.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ------------------------------------------- hashtags (#35) + AI (#36)

    private static final Pattern HASHTAG =
            Pattern.compile("#([A-Za-z0-9_\\u0900-\\u097F]{2,50})");

    public static List<String> extractHashtags(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null) {
            return out;
        }
        Matcher matcher = HASHTAG.matcher(text);
        while (matcher.find()) {
            String tag = "#" + matcher.group(1);
            if (!out.contains(tag)) {
                out.add(tag);
            }
        }
        return out;
    }

    public interface HashtagListener {
        void onHashtag(String tag);
    }

    /** Description/comment text with tappable #tags (needs LinkMovementMethod). */
    public static SpannableString linkifyHashtags(String text,
                                                  final HashtagListener l) {
        SpannableString span = new SpannableString(text == null ? "" : text);
        if (text == null || l == null) {
            return span;
        }
        Matcher matcher = HASHTAG.matcher(text);
        while (matcher.find()) {
            final String tag = "#" + matcher.group(1);
            span.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    l.onHashtag(tag);
                }
            }, matcher.start(), matcher.end(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return span;
    }

    /** Hashtag feed: search is the guest route that answers today. */
    public static void hashtag(final String tag,
                               final Callback<List<Shelf>> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Shelf shelf = new Shelf();
                    shelf.title = tag.startsWith("#") ? tag : "#" + tag;
                    shelf.videos.addAll(searchVideos(shelf.title));
                    List<Shelf> shelves = new ArrayList<Shelf>();
                    shelves.add(shelf);
                    deliver(cb, shelves);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    public static boolean aiFilterEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AI_FILTER, false);
    }

    public static void setAiFilterEnabled(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_AI_FILTER, on).apply();
    }

    /** True when annotateAi (or the server meta) labelled this AI-made. */
    public static boolean isAiLabelled(VideoItem item) {
        return item != null && item.meta != null
                && (item.meta.contains("Made with AI")
                        || item.meta.contains("AI-generated"));
    }

    public static boolean isAutoDubbed(VideoItem item) {
        return item != null && item.meta != null
                && item.meta.contains("Auto-dubbed");
    }

    /** AI filter for context-free paths, via the captured context. */
    static List<VideoItem> filterAiCaptured(List<VideoItem> items) {
        Context context = Settings.capturedContext();
        return context == null ? items : filterAi(context, items);
    }

    /** AI Filter switch (#36): drop AI-labelled cards, keep the rest. */
    public static List<VideoItem> filterAi(Context context,
                                           List<VideoItem> items) {
        if (!aiFilterEnabled(context)) {
            return items;
        }
        List<VideoItem> out = new ArrayList<VideoItem>();
        for (VideoItem item : items) {
            if (!isAiLabelled(item)) {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * Stamp "Made with AI" / "Auto-dubbed" onto the meta line of cards
     * whose renderer carries that badge text, so every existing adapter
     * shows the label with no model change.
     */
    public static void annotateAi(Object root, List<VideoItem> videos) {
        if (root == null || videos.isEmpty()) {
            return;
        }
        Map<String, String> labels = new HashMap<String, String>();
        collectAiLabels(root, labels, 0);
        if (labels.isEmpty()) {
            return;
        }
        for (VideoItem item : videos) {
            String label = labels.get(item.id);
            if (label != null && !item.meta.contains(label)) {
                item.meta = item.meta.isEmpty() ? label
                        : item.meta + " - " + label;
            }
        }
    }

    private static void collectAiLabels(Object node,
                                        Map<String, String> labels,
                                        int depth) {
        if (node == null || depth > 16) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String id = o.optString("videoId");
            if (id.isEmpty()) {
                JSONObject lockup = o.optJSONObject("lockupViewModel");
                if (lockup != null) {
                    id = lockup.optString("contentId");
                }
            }
            if (id.length() == 11 && !labels.containsKey(id)) {
                String dump = o.toString().toLowerCase(Locale.US);
                // Only badge-sized subtrees: a whole shelf dump would
                // label every card in it.
                if (dump.length() < 20000) {
                    if (dump.contains("made with ai")
                            || dump.contains("ai-generated")
                            || dump.contains("generated by ai")) {
                        labels.put(id, "Made with AI");
                    } else if (dump.contains("auto-dubbed")
                            || dump.contains("auto dubbed")) {
                        labels.put(id, "Auto-dubbed");
                    }
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectAiLabels(o.opt(names.optString(i)), labels,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectAiLabels(a.opt(i), labels, depth + 1);
            }
        }
    }

    // ------------------------------------------------ self-heal extras (#2)

    /** Error looks like client gating (403 / attestation / sign-in wall). */
    public static boolean isGatedError(String message) {
        if (message == null) {
            return false;
        }
        String m = message.toLowerCase(Locale.US);
        return m.contains("403") || m.contains("attestation")
                || m.contains("sign in to confirm")
                || m.contains("not a bot") || m.contains("unplayable")
                || m.contains("login_required");
    }

    /** Bounded backoff between ladder rungs: 0, 400, 900, 1800 ms. */
    public static long healBackoffMs(int attempt) {
        long[] steps = {0, 400, 900, 1800};
        return steps[Math.max(0, Math.min(attempt, steps.length - 1))];
    }

    /**
     * Forget the minted visitor identity so the next request re-rolls
     * it. Call once when every ladder rung answers gated; a fresh
     * visitor is the cheapest session refresh there is. (InnerTube
     * keeps its own cache — HOOKS-discovery.md asks the coordinator to
     * expose the same reset there.)
     */
    public static void rerollVisitor() {
        visitorData = null;
        visitorLocale = "";
    }

    // --------------------------------- subscriptions manage (#26)

    /** One subscribed channel for the manage/sort list. */
    public static final class SubscribedChannel {
        public String id = "";
        public String name = "";
        public String avatarUrl = "";
        public String subscriberText = "";
        /** Videos from this channel in the latest feed page (sort key). */
        public int feedCount;
    }

    /**
     * The account's subscribed channels: browse FEchannels (the
     * /feed/channels surface) on the signed path, harvesting every
     * channel renderer/lockup shape. When that surface answers with
     * nothing readable, the caller can fall back to deriving channels
     * from the subscriptions feed videos it already has.
     */
    public static void subscribedChannels(
            final Callback<List<SubscribedChannel>> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject extra = new JSONObject();
                    extra.put("browseId", "FEchannels");
                    JSONObject root = InnerTube.signedPost("browse", extra);
                    List<SubscribedChannel> channels =
                            new ArrayList<SubscribedChannel>();
                    harvestChannels(root, channels,
                            new HashSet<String>(), 0);
                    deliver(cb, channels);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Channels derived from feed videos, most-recent-first order. */
    public static List<SubscribedChannel> channelsFromFeed(
            List<VideoItem> videos) {
        Map<String, SubscribedChannel> byId =
                new LinkedHashMap<String, SubscribedChannel>();
        if (videos != null) {
            for (VideoItem item : videos) {
                if (item.channelId == null || item.channelId.isEmpty()) {
                    continue;
                }
                SubscribedChannel channel = byId.get(item.channelId);
                if (channel == null) {
                    channel = new SubscribedChannel();
                    channel.id = item.channelId;
                    channel.name = item.channel == null ? ""
                            : item.channel;
                    channel.avatarUrl = item.channelAvatarUrl == null
                            ? "" : item.channelAvatarUrl;
                    byId.put(channel.id, channel);
                }
                channel.feedCount++;
            }
        }
        return new ArrayList<SubscribedChannel>(byId.values());
    }

    private static void harvestChannels(Object node,
                                        List<SubscribedChannel> out,
                                        Set<String> seen, int depth) {
        if (node == null || depth > 24 || out.size() >= 500) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            SubscribedChannel channel = channelFrom(obj);
            if (channel != null && seen.add(channel.id)) {
                out.add(channel);
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestChannels(obj.opt(names.optString(i)), out,
                            seen, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                harvestChannels(array.opt(i), out, seen, depth + 1);
            }
        }
    }

    private static SubscribedChannel channelFrom(JSONObject obj) {
        String[] rendererKeys = {"channelRenderer", "gridChannelRenderer"};
        for (String key : rendererKeys) {
            JSONObject renderer = obj.optJSONObject(key);
            if (renderer != null) {
                String id = renderer.optString("channelId");
                if (!id.startsWith("UC")) {
                    continue;
                }
                SubscribedChannel channel = new SubscribedChannel();
                channel.id = id;
                channel.name = text(renderer.optJSONObject("title"));
                channel.avatarUrl = firstThumb(
                        renderer.optJSONObject("thumbnail"));
                channel.subscriberText = text(renderer.optJSONObject(
                        "subscriberCountText"));
                if (channel.subscriberText.isEmpty()) {
                    channel.subscriberText = text(renderer.optJSONObject(
                            "videoCountText"));
                }
                return channel;
            }
        }
        // Lockup shape: contentId is the channel, metadata carries
        // the name; only accept UC ids so video lockups never leak in.
        JSONObject lockup = obj.optJSONObject("lockupViewModel");
        if (lockup != null) {
            String id = lockup.optString("contentId");
            if (id.startsWith("UC") && id.length() == 24) {
                SubscribedChannel channel = new SubscribedChannel();
                channel.id = id;
                JSONObject metadata = findObject(lockup,
                        "lockupMetadataViewModel", 0);
                if (metadata != null) {
                    channel.name = text(metadata.optJSONObject("title"));
                }
                channel.avatarUrl = firstThumb(
                        findObject(lockup, "thumbnail", 0));
                return channel;
            }
        }
        return null;
    }

    // ------------------------------------- auto-download RSS (#61) + SRT (#65)

    /**
     * Latest uploads for a channel from its public RSS feed — the
     * auto-download check needs no sign-in and no quota. Items carry
     * id/title/channel; published time rides in meta.
     */
    public static void channelRss(final String channelId,
                                  final Callback<Page> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = "https://www.youtube.com/feeds/videos.xml"
                            + "?channel_id=" + channelId;
                    String xml = new String(Http.getBytes(url, WEB_UA),
                            StandardCharsets.UTF_8);
                    deliver(cb, parseRss(xml));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    static Page parseRss(String xml) {
        Page page = new Page();
        if (xml == null) {
            return page;
        }
        String channel = firstGroup(xml, "<name>([^<]+)</name>");
        Matcher entries = Pattern.compile(
                "<entry>(.*?)</entry>", Pattern.DOTALL).matcher(xml);
        while (entries.find() && page.videos.size() < 30) {
            String entry = entries.group(1);
            String id = firstGroup(entry, "<yt:videoId>([^<]+)</yt:videoId>");
            if (id.length() != 11) {
                continue;
            }
            String title = unescapeXml(
                    firstGroup(entry, "<title>([^<]+)</title>"));
            String published = firstGroup(entry,
                    "<published>([^<]+)</published>");
            page.videos.add(new VideoItem(id, title,
                    unescapeXml(channel), published, ""));
        }
        return page;
    }

    private static String firstGroup(String text, String regex) {
        Matcher matcher = Pattern.compile(regex, Pattern.DOTALL)
                .matcher(text == null ? "" : text);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private static String unescapeXml(String value) {
        return value.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    /** SubRip text for a caption track, ready to save beside the MP4. */
    public static String srtFromCues(List<Cue> cues) {
        StringBuilder sb = new StringBuilder();
        int index = 1;
        for (Cue cue : cues) {
            if (cue.text == null || cue.text.trim().isEmpty()) {
                continue;
            }
            sb.append(index++).append('\n')
                    .append(srtTime(cue.startMs)).append(" --> ")
                    .append(srtTime(Math.max(cue.endMs, cue.startMs + 400)))
                    .append('\n').append(cue.text.trim()).append("\n\n");
        }
        return sb.toString();
    }

    private static String srtTime(long ms) {
        long hours = ms / 3600000;
        long minutes = (ms / 60000) % 60;
        long seconds = (ms / 1000) % 60;
        long millis = ms % 1000;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d",
                hours, minutes, seconds, millis);
    }

    // ------------------------------------------------------------- plumbing

    /** name, version, client id, user agent, extra context JSON. */
    private static final String[][] PLAYER_CLIENTS = {
            {"ANDROID_VR", "1.65.10", "28",
                    "com.google.android.apps.youtube.vr.oculus/1.65.10 "
                            + "(Linux; U; Android 12L; eureka-user "
                            + "Build/SQ3A.220605.009.A1) gzip",
                    "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\","
                            + "\"androidSdkVersion\":32,\"osName\":\"Android\","
                            + "\"osVersion\":\"12L\""},
            {"VISIONOS", "1.02", "101",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) "
                            + "AppleWebKit/605.1.15 (KHTML, like Gecko) "
                            + "Version/26.0 Safari/605.1.15",
                    "\"deviceMake\":\"Apple\","
                            + "\"deviceModel\":\"RealityDevice17,1\","
                            + "\"osName\":\"visionOS\","
                            + "\"osVersion\":\"26.5.23O471\""},
            {"IOS", "20.10.4", "5",
                    "com.google.ios.youtube/20.10.4 (iPhone16,2; U; "
                            + "CPU iOS 18_3_2 like Mac OS X;)",
                    "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\","
                            + "\"osName\":\"iPhone\","
                            + "\"osVersion\":\"18.3.2.22D82\""},
    };

    private static List<VideoItem> searchVideos(String query)
            throws Exception {
        JSONObject body = webBody();
        body.put("query", query);
        JSONObject root = webPost("search", body);
        Page page = InnerTube.parsePage(root);
        annotateAi(root, page.videos);
        return filterAiCaptured(page.videos);
    }

    private static List<VideoItem> nextVideos(String videoId)
            throws Exception {
        JSONObject body = webBody();
        body.put("videoId", videoId);
        JSONObject root = webPost("next", body);
        Page page = InnerTube.parsePage(root);
        annotateAi(root, page.videos);
        for (int i = page.videos.size() - 1; i >= 0; i--) {
            if (videoId.equals(page.videos.get(i).id)) {
                page.videos.remove(i);
            }
        }
        return filterAiCaptured(page.videos);
    }

    private static JSONObject playerPost(String videoId, String[] client)
            throws Exception {
        String visitor = visitorData();
        String body = "{\"context\":{\"client\":{"
                + "\"clientName\":\"" + client[0] + "\","
                + "\"clientVersion\":\"" + client[1] + "\","
                + client[4] + ","
                + "\"hl\":\"" + Settings.feedLanguageCode()
                + "\",\"gl\":\"" + Settings.contentCountryCode()
                + "\",\"utcOffsetMinutes\":330"
                + (visitor != null
                        ? ",\"visitorData\":\"" + visitor + "\"" : "")
                + "}},"
                + "\"videoId\":\"" + videoId + "\","
                + "\"playbackContext\":{\"contentPlaybackContext\":"
                + "{\"html5Preference\":\"HTML5_PREF_WANTS\"}},"
                + "\"contentCheckOk\":true,\"racyCheckOk\":true}";
        Map<String, String> headers = headers(client[3], client[2],
                client[1], visitor);
        String text = Http.postJson(API + "player?prettyPrint=false",
                body, headers);
        return new JSONObject(text);
    }

    private static JSONObject webBody() throws Exception {
        return body("WEB", WEB_VERSION);
    }

    private static JSONObject remixBody() throws Exception {
        return body("WEB_REMIX", REMIX_VERSION);
    }

    private static JSONObject body(String name, String version)
            throws Exception {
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

    private static JSONObject webPost(String path, JSONObject body)
            throws Exception {
        Map<String, String> h = headers(WEB_UA, "1", WEB_VERSION,
                visitorData());
        Auth current = auth;
        if (current != null && current.signedIn()
                && !current.oauthSession()) {
            h.putAll(current.authHeaders("https://www.youtube.com"));
        }
        return new JSONObject(Http.postJson(
                API + path + "?prettyPrint=false", body.toString(), h));
    }

    private static JSONObject remixPost(String path, JSONObject body)
            throws Exception {
        Map<String, String> h = headers(WEB_UA, "67", REMIX_VERSION,
                visitorData());
        h.put("Origin", "https://music.youtube.com");
        h.put("Referer", "https://music.youtube.com/");
        return new JSONObject(Http.postJson(
                MUSIC_API + path + "?prettyPrint=false", body.toString(), h));
    }

    private static Map<String, String> headers(String ua, String clientId,
                                               String version,
                                               String visitor) {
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
            String text = Http.postJson(API + "visitor_id?prettyPrint=false",
                    body.toString(), headers(WEB_UA, "1", WEB_VERSION, null));
            JSONObject root = new JSONObject(text);
            JSONObject responseContext =
                    root.optJSONObject("responseContext");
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

    private static JSONObject findObject(Object node, String key, int depth) {
        if (node == null || depth > 16) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject hit = o.optJSONObject(key);
            if (hit != null) {
                return hit;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    JSONObject found = findObject(
                            o.opt(names.optString(i)), key, depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject found = findObject(a.opt(i), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String findBrowseId(Object node, int depth) {
        if (node == null || depth > 8) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String id = o.optString("browseId");
            if (!id.isEmpty()) {
                return id;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findBrowseId(o.opt(names.optString(i)),
                            depth + 1);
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

    /** Largest thumbnail URL in a {thumbnails:[...]} holder, or "". */
    private static String firstThumb(JSONObject holder) {
        if (holder == null) {
            return "";
        }
        JSONArray thumbs = holder.optJSONArray("thumbnails");
        if (thumbs == null) {
            JSONObject nested = holder.optJSONObject("thumbnail");
            return nested == null ? "" : firstThumb(nested);
        }
        String best = "";
        int bestWidth = -1;
        for (int i = 0; i < thumbs.length(); i++) {
            JSONObject thumb = thumbs.optJSONObject(i);
            if (thumb == null) {
                continue;
            }
            int width = thumb.optInt("width");
            if (width >= bestWidth && !thumb.optString("url").isEmpty()) {
                bestWidth = width;
                best = thumb.optString("url");
            }
        }
        if (best.startsWith("//")) {
            best = "https:" + best;
        }
        return best;
    }

    /** InnerTube text node: {"simpleText":...} or {"runs":[...]}. */
    private static String text(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = node.optString("simpleText");
        if (!simple.isEmpty()) {
            return simple.trim();
        }
        String content = node.optString("content");
        if (!content.isEmpty() && !node.has("runs")) {
            return content.trim();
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
        return sb.toString().trim();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("lite_prefs",
                Context.MODE_PRIVATE);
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
        final String message = e.getMessage() == null ? "Network error"
                : e.getMessage();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
