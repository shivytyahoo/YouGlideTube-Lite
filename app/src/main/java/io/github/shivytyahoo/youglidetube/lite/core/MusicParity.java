package io.github.shivytyahoo.youglidetube.lite.core;

import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.view.animation.LinearInterpolator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;

import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Music parity features the main app has and Lite was missing, kept in
 * one hand-written file so MusicActivity stays the player/screen and
 * this stays the data + settings layer:
 *
 * - Real YouTube Music browse shelves (WEB_REMIX {@code browse}:
 *   FEmusic_home / explore / charts / moods, artist pages, album and
 *   playlist pages) instead of slicing one search result into fake
 *   shelves. Guest-shaped on purpose: a cookie session's SAPISIDHASH
 *   is origin-bound, and the music origin is not the one Auth signs
 *   for, so shelves are the public ones in the user's language/country.
 * - Crossfade / gapless / lock-screen / animated-artwork / romanised
 *   lyrics settings (plain lite_prefs keys; SettingsActivity can add
 *   rows over these accessors without touching MusicActivity).
 * - Last.fm scrobbling (Audioscrobbler 2.0). No API key or secret is
 *   bundled: the user pastes their own pair from last.fm/api and
 *   signs in once; only the session key is kept, never the password.
 *   ListenBrainz keeps working beside it (SystemExtras).
 * - Song recognition: 12s of 16kHz mono PCM from the microphone, a
 *   hand-written Shazam DejaVu signature (FFT peak picking, the same
 *   wire format the main app speaks), posted to the Shazam discovery
 *   endpoint. Every failure is reported as itself - no match is
 *   "no match", never a guessed song.
 * - Lyrics share card bitmap + share intent.
 * - Ken Burns animated artwork helper shared by Music + lock screen.
 */
public final class MusicParity {

    private MusicParity() {
    }

    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------ settings

    public static final String KEY_CROSSFADE_SECONDS =
            "music_crossfade_seconds";
    public static final String KEY_CROSSFADE_MANUAL_SKIP =
            "music_crossfade_manual_skip";
    public static final String KEY_CROSSFADE_AUTO_ADVANCE =
            "music_crossfade_auto_advance";
    public static final String KEY_GAPLESS = "music_gapless";
    public static final String KEY_LOCK_SCREEN = "music_lock_screen";
    public static final String KEY_ANIMATED_ARTWORK =
            "music_animated_artwork";
    public static final String KEY_ROMANISE_LYRICS =
            "music_romanise_lyrics";
    public static final String KEY_LASTFM_ENABLED = "lastfm_enabled";
    public static final String KEY_LASTFM_API_KEY = "lastfm_api_key";
    public static final String KEY_LASTFM_SECRET = "lastfm_secret";
    public static final String KEY_LASTFM_SESSION = "lastfm_session";
    public static final String KEY_LASTFM_USER = "lastfm_user";

    /** Crossfade length choices offered in the UI; 0 = off. */
    public static final int[] CROSSFADE_SECONDS = {0, 2, 4, 6, 8, 10};

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(Settings.PREFS,
                Context.MODE_PRIVATE);
    }

    /** Crossfade length in seconds; 0 disables crossfade entirely. */
    public static int crossfadeSeconds(Context context) {
        // Playback safety rule: crossfade needs a second player in
        // the song path, so it stays off (see parity report).
        return 0;
    }

    public static void setCrossfadeSeconds(Context context, int seconds) {
        prefs(context).edit().putInt(KEY_CROSSFADE_SECONDS,
                Math.max(0, Math.min(12, seconds))).apply();
    }

    /** Blend into the next song when the user taps Next. */
    public static boolean crossfadeOnManualSkip(Context context) {
        return prefs(context).getBoolean(KEY_CROSSFADE_MANUAL_SKIP, true);
    }

    public static void setCrossfadeOnManualSkip(Context context,
                                                boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_CROSSFADE_MANUAL_SKIP, enabled).apply();
    }

    /** Blend into the next song when one ends by itself. */
    public static boolean crossfadeOnAutoAdvance(Context context) {
        return prefs(context).getBoolean(KEY_CROSSFADE_AUTO_ADVANCE, true);
    }

    public static void setCrossfadeOnAutoAdvance(Context context,
                                                 boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_CROSSFADE_AUTO_ADVANCE, enabled).apply();
    }

    /**
     * Gapless: preload the next song and switch the instant this one
     * ends, even with crossfade off. Crossfade implies the preload.
     */
    public static boolean gapless(Context context) {
        // Playback safety rule: preloading the next song touches
        // the song path, so gapless stays off.
        return false;
    }

    public static void setGapless(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_GAPLESS, enabled).apply();
    }

    /** Show the lock-screen player while music plays (phone only). */
    public static boolean lockScreenPlayer(Context context) {
        return !Settings.isTv(context)
                && prefs(context).getBoolean(KEY_LOCK_SCREEN, true);
    }

    public static void setLockScreenPlayer(Context context,
                                           boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LOCK_SCREEN, enabled).apply();
    }

    /** Slow Ken Burns drift on the playing artwork. */
    public static boolean animatedArtwork(Context context) {
        return prefs(context).getBoolean(KEY_ANIMATED_ARTWORK, true)
                && Settings.animationsAllowed(context);
    }

    public static void setAnimatedArtwork(Context context,
                                          boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_ANIMATED_ARTWORK, enabled).apply();
    }

    /** Show lyrics romanised (Devanagari/Cyrillic/Greek to Latin). */
    public static boolean romaniseLyrics(Context context) {
        return prefs(context).getBoolean(KEY_ROMANISE_LYRICS, false);
    }

    public static void setRomaniseLyrics(Context context,
                                         boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_ROMANISE_LYRICS, enabled).apply();
    }

    // ------------------------------------------------------- music browse

    /** One card on a music shelf: a song, artist, album or playlist. */
    public static final class Item {
        public static final int KIND_SONG = 0;
        public static final int KIND_ARTIST = 1;
        public static final int KIND_ALBUM = 2;
        public static final int KIND_PLAYLIST = 3;
        /** Mood/genre/category tile: opens another browse page. */
        public static final int KIND_BROWSE = 4;

        public int kind = KIND_SONG;
        public String title = "";
        public String subtitle = "";
        public String thumbUrl = "";
        /** Artist/album/playlist/browse id (UC…, MPREb…, VL…, FE…). */
        public String browseId = "";
        /** Playable song facts; only meaningful for KIND_SONG. */
        public VideoItem song;

        public boolean isSong() {
            return kind == KIND_SONG && song != null
                    && !song.id.isEmpty();
        }
    }

    /** One titled row of cards, exactly as the server grouped them. */
    public static final class Shelf {
        public String title = "";
        public String subtitle = "";
        public final List<Item> items = new ArrayList<Item>();

        public List<VideoItem> songs() {
            List<VideoItem> out = new ArrayList<VideoItem>();
            for (Item item : items) {
                if (item.isSong()) {
                    out.add(item.song);
                }
            }
            return out;
        }
    }

    /** A browse page: header facts (artist pages) plus its shelves. */
    public static final class BrowsePage {
        public String browseId = "";
        public String title = "";
        public String subtitle = "";
        public String description = "";
        public String avatarUrl = "";
        public String bannerUrl = "";
        public boolean artist;
        public final List<Shelf> shelves = new ArrayList<Shelf>();
        public String continuation;

        public boolean isEmpty() {
            for (Shelf shelf : shelves) {
                if (!shelf.items.isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        /** Every playable song on the page, shelf order, de-duped. */
        public List<VideoItem> allSongs() {
            List<VideoItem> out = new ArrayList<VideoItem>();
            java.util.Set<String> seen = new java.util.HashSet<String>();
            for (Shelf shelf : shelves) {
                for (VideoItem song : shelf.songs()) {
                    if (seen.add(song.id)) {
                        out.add(song);
                    }
                }
            }
            return out;
        }
    }

    public static final String BROWSE_HOME = "FEmusic_home";
    public static final String BROWSE_EXPLORE = "FEmusic_explore";
    public static final String BROWSE_CHARTS = "FEmusic_charts";
    public static final String BROWSE_NEW_RELEASES =
            "FEmusic_new_releases_albums";
    public static final String BROWSE_MOODS = "FEmusic_moods_and_genres";

    private static final String MUSIC_API =
            "https://music.youtube.com/youtubei/v1/";
    private static final String WEB_REMIX_VERSION = "1.20260213.01.00";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /**
     * One music browse page (home/explore/charts/moods, an artist
     * UC… id, an album MPREb… id, a playlist VL… id, a mood tile id),
     * or the next shelf page when {@code continuation} is given.
     */
    public static void browse(final Context context,
                              final String browseId,
                              final String continuation,
                              final InnerTube.Callback<BrowsePage> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = musicBody(context);
                    if (continuation != null && !continuation.isEmpty()) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", browseId);
                    }
                    JSONObject root = musicPost("browse", body);
                    BrowsePage page = parseBrowse(root);
                    page.browseId = browseId == null ? "" : browseId;
                    page.artist = browseId != null
                            && browseId.startsWith("UC");
                    Diagnostics.log("Music browse " + page.browseId
                            + " shelves=" + page.shelves.size()
                            + " songs=" + page.allSongs().size());
                    deliver(cb, page);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static JSONObject musicBody(Context context) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", WEB_REMIX_VERSION);
        client.put("hl", context == null ? "en"
                : Settings.appLanguage(context));
        client.put("gl", context == null ? "IN"
                : Settings.contentCountry(context));
        client.put("utcOffsetMinutes", 330);
        JSONObject contextNode = new JSONObject();
        contextNode.put("client", client);
        JSONObject body = new JSONObject();
        body.put("context", contextNode);
        return body;
    }

    private static JSONObject musicPost(String path, JSONObject body)
            throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", WEB_UA);
        headers.put("X-YouTube-Client-Name", "67");
        headers.put("X-YouTube-Client-Version", WEB_REMIX_VERSION);
        headers.put("Origin", "https://music.youtube.com");
        headers.put("Referer", "https://music.youtube.com/");
        String text = Http.postJson(
                MUSIC_API + path + "?prettyPrint=false",
                body.toString(), headers);
        JSONObject root = new JSONObject(text);
        JSONObject error = root.optJSONObject("error");
        if (error != null) {
            throw new java.io.IOException("HTTP "
                    + error.optInt("code", 400) + " "
                    + error.optString("message"));
        }
        return root;
    }

    // ---------------------------------------------------- browse parsing

    static BrowsePage parseBrowse(JSONObject root) {
        BrowsePage page = new BrowsePage();
        parseMusicHeader(root.optJSONObject("header"), page);
        JSONObject contents = root.optJSONObject("contents");
        JSONObject single = contents == null ? null
                : contents.optJSONObject("singleColumnBrowseResultsRenderer");
        JSONArray tabs = single == null ? null : single.optJSONArray("tabs");
        JSONObject tab = tabs == null || tabs.length() == 0 ? null
                : tabs.optJSONObject(0);
        JSONObject tabRenderer = tab == null ? null
                : tab.optJSONObject("tabRenderer");
        JSONObject tabContent = tabRenderer == null ? null
                : tabRenderer.optJSONObject("content");
        JSONObject sectionList = tabContent == null ? null
                : tabContent.optJSONObject("sectionListRenderer");
        if (sectionList != null) {
            collectShelves(sectionList.optJSONArray("contents"), page);
            page.continuation = continuationOf(sectionList);
        }
        // Album/playlist pages are two-column: a responsive header
        // in the tab, the track shelf under secondaryContents.
        JSONObject twoColumn = contents == null ? null
                : contents.optJSONObject("twoColumnBrowseResultsRenderer");
        if (twoColumn != null) {
            JSONArray twoTabs = twoColumn.optJSONArray("tabs");
            JSONObject twoTab = twoTabs == null || twoTabs.length() == 0
                    ? null : twoTabs.optJSONObject(0);
            JSONObject twoRenderer = twoTab == null ? null
                    : twoTab.optJSONObject("tabRenderer");
            JSONObject twoContent = twoRenderer == null ? null
                    : twoRenderer.optJSONObject("content");
            JSONObject twoSections = twoContent == null ? null
                    : twoContent.optJSONObject("sectionListRenderer");
            if (twoSections != null) {
                collectShelves(twoSections.optJSONArray("contents"),
                        page);
            }
            JSONObject secondary =
                    twoColumn.optJSONObject("secondaryContents");
            JSONObject secondarySections = secondary == null ? null
                    : secondary.optJSONObject("sectionListRenderer");
            if (secondarySections != null) {
                collectShelves(
                        secondarySections.optJSONArray("contents"),
                        page);
                String next = continuationOf(secondarySections);
                if (next != null) {
                    page.continuation = next;
                }
            }
        }
        // Continuation pages arrive under continuationContents.
        JSONObject continuationContents =
                root.optJSONObject("continuationContents");
        JSONObject sectionContinuation = continuationContents == null
                ? null : continuationContents.optJSONObject(
                        "sectionListContinuation");
        if (sectionContinuation != null) {
            collectShelves(sectionContinuation.optJSONArray("contents"),
                    page);
            page.continuation = continuationOf(sectionContinuation);
        }
        if (page.shelves.isEmpty()) {
            // Shape drift safety net: harvest shelf renderers anywhere.
            harvestShelves(root, page, 0);
        }
        return page;
    }

    private static String continuationOf(JSONObject sectionList) {
        JSONArray continuations =
                sectionList.optJSONArray("continuations");
        if (continuations != null) {
            for (int i = 0; i < continuations.length(); i++) {
                JSONObject entry = continuations.optJSONObject(i);
                JSONObject next = entry == null ? null
                        : entry.optJSONObject("nextContinuationData");
                if (next != null
                        && !next.optString("continuation").isEmpty()) {
                    return next.optString("continuation");
                }
            }
        }
        return null;
    }

    private static void collectShelves(JSONArray sections,
                                       BrowsePage page) {
        if (sections == null) {
            return;
        }
        for (int i = 0; i < sections.length(); i++) {
            JSONObject section = sections.optJSONObject(i);
            if (section == null) {
                continue;
            }
            JSONObject descriptionShelf = section.optJSONObject(
                    "musicDescriptionShelfRenderer");
            if (descriptionShelf != null) {
                if (page.description.isEmpty()) {
                    page.description = text(descriptionShelf
                            .optJSONObject("description"));
                }
                continue;
            }
            JSONObject responsiveHeader = section.optJSONObject(
                    "musicResponsiveHeaderRenderer");
            if (responsiveHeader != null) {
                // Album/playlist header riding the section list.
                JSONObject wrapper = new JSONObject();
                try {
                    wrapper.put("musicResponsiveHeaderRenderer",
                            responsiveHeader);
                } catch (Exception ignored) {
                }
                parseMusicHeader(wrapper, page);
                continue;
            }
            Shelf shelf = shelfFrom(section);
            if (shelf != null && !shelf.items.isEmpty()) {
                page.shelves.add(shelf);
            }
        }
    }

    private static void harvestShelves(Object node, BrowsePage page,
                                       int depth) {
        if (node == null || depth > 14 || page.shelves.size() >= 24) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Shelf shelf = shelfFrom(object);
            if (shelf != null && !shelf.items.isEmpty()) {
                page.shelves.add(shelf);
                return;
            }
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                harvestShelves(object.opt(keys.next()), page, depth + 1);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                harvestShelves(array.opt(i), page, depth + 1);
            }
        }
    }

    /** One section object -> Shelf, or null when it is not a shelf. */
    private static Shelf shelfFrom(JSONObject section) {
        JSONObject carousel =
                section.optJSONObject("musicCarouselShelfRenderer");
        if (carousel != null) {
            Shelf shelf = new Shelf();
            JSONObject header = carousel.optJSONObject("header");
            JSONObject basic = header == null ? null : header
                    .optJSONObject("musicCarouselShelfBasicHeaderRenderer");
            if (basic != null) {
                shelf.title = text(basic.optJSONObject("title"));
                shelf.subtitle = text(basic.optJSONObject("strapline"));
            }
            addItems(shelf, carousel.optJSONArray("contents"));
            return shelf;
        }
        JSONObject musicShelf =
                section.optJSONObject("musicShelfRenderer");
        if (musicShelf != null) {
            Shelf shelf = new Shelf();
            shelf.title = text(musicShelf.optJSONObject("title"));
            addItems(shelf, musicShelf.optJSONArray("contents"));
            return shelf;
        }
        JSONObject grid = section.optJSONObject("gridRenderer");
        if (grid != null) {
            Shelf shelf = new Shelf();
            JSONObject header = grid.optJSONObject("header");
            JSONObject gridHeader = header == null ? null
                    : header.optJSONObject("gridHeaderRenderer");
            if (gridHeader != null) {
                shelf.title = text(gridHeader.optJSONObject("title"));
            }
            addItems(shelf, grid.optJSONArray("items"));
            return shelf;
        }
        return null;
    }

    private static void addItems(Shelf shelf, JSONArray contents) {
        if (contents == null) {
            return;
        }
        for (int i = 0; i < contents.length()
                && shelf.items.size() < 40; i++) {
            JSONObject entry = contents.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            Item item = itemFrom(entry);
            if (item != null && !item.title.isEmpty()) {
                shelf.items.add(item);
            }
        }
    }

    private static Item itemFrom(JSONObject entry) {
        JSONObject twoRow =
                entry.optJSONObject("musicTwoRowItemRenderer");
        if (twoRow != null) {
            return twoRowItem(twoRow);
        }
        JSONObject responsive =
                entry.optJSONObject("musicResponsiveListItemRenderer");
        if (responsive != null) {
            return responsiveItem(responsive);
        }
        JSONObject navButton =
                entry.optJSONObject("musicNavigationButtonRenderer");
        if (navButton != null) {
            // Mood/genre tiles on the moods page.
            Item item = new Item();
            item.kind = Item.KIND_BROWSE;
            item.title = text(navButton.optJSONObject("buttonText"));
            item.browseId = browseIdOf(
                    navButton.optJSONObject("clickCommand"));
            return item.browseId.isEmpty() ? null : item;
        }
        return null;
    }

    private static Item twoRowItem(JSONObject renderer) {
        Item item = new Item();
        JSONObject titleNode = renderer.optJSONObject("title");
        item.title = text(titleNode);
        item.subtitle = text(renderer.optJSONObject("subtitle"));
        item.thumbUrl = thumbOf(renderer.optJSONObject("thumbnailRenderer"));
        String videoId = watchIdOf(titleNode);
        if (videoId.isEmpty()) {
            videoId = watchIdOf(
                    renderer.optJSONObject("navigationEndpoint"));
        }
        item.browseId = browseIdOf(titleNode);
        if (item.browseId.isEmpty()) {
            item.browseId = browseIdOf(
                    renderer.optJSONObject("navigationEndpoint"));
        }
        String pageType = pageTypeOf(titleNode);
        if (pageType.isEmpty()) {
            pageType = pageTypeOf(
                    renderer.optJSONObject("navigationEndpoint"));
        }
        finishItem(item, videoId, pageType,
                renderer.optJSONObject("subtitle"));
        return item;
    }

    private static Item responsiveItem(JSONObject renderer) {
        Item item = new Item();
        JSONArray flex = renderer.optJSONArray("flexColumns");
        JSONObject titleNode = flexText(flex, 0);
        JSONObject subtitleNode = flexText(flex, 1);
        item.title = text(titleNode);
        item.subtitle = text(subtitleNode);
        item.thumbUrl = thumbOf(renderer.optJSONObject("thumbnail"));
        String videoId = "";
        JSONObject playlistData =
                renderer.optJSONObject("playlistItemData");
        if (playlistData != null) {
            videoId = playlistData.optString("videoId");
        }
        if (videoId.isEmpty()) {
            videoId = watchIdOf(titleNode);
        }
        item.browseId = browseIdOf(titleNode);
        String pageType = pageTypeOf(titleNode);
        // Duration rides the fixed columns on list rows.
        String duration = "";
        JSONArray fixed = renderer.optJSONArray("fixedColumns");
        if (fixed != null) {
            for (int i = 0; i < fixed.length(); i++) {
                JSONObject column = fixed.optJSONObject(i);
                JSONObject fixedRenderer = column == null ? null
                        : column.optJSONObject(
                                "musicResponsiveListItemFixedColumnRenderer");
                String value = fixedRenderer == null ? ""
                        : text(fixedRenderer.optJSONObject("text"));
                if (value.matches("[0-9]+:[0-9]{2}(:[0-9]{2})?")) {
                    duration = value;
                }
            }
        }
        finishItem(item, videoId, pageType, subtitleNode);
        if (item.song != null && !duration.isEmpty()) {
            item.song.duration = duration;
        }
        return item;
    }

    private static JSONObject flexText(JSONArray flex, int index) {
        if (flex == null || index >= flex.length()) {
            return null;
        }
        JSONObject column = flex.optJSONObject(index);
        JSONObject renderer = column == null ? null : column
                .optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? null : renderer.optJSONObject("text");
    }

    /**
     * Decides the card kind and, for songs, builds the VideoItem the
     * queue/player already understand (artist = first subtitle run
     * that carries a channel browse id, else the subtitle's head).
     */
    private static void finishItem(Item item, String videoId,
                                   String pageType,
                                   JSONObject subtitleNode) {
        if (!videoId.isEmpty()) {
            item.kind = Item.KIND_SONG;
        } else if (pageType.contains("ARTIST")
                || pageType.contains("USER_CHANNEL")
                || item.browseId.startsWith("UC")) {
            item.kind = Item.KIND_ARTIST;
        } else if (pageType.contains("ALBUM")
                || item.browseId.startsWith("MPRE")) {
            item.kind = Item.KIND_ALBUM;
        } else if (pageType.contains("PLAYLIST")
                || item.browseId.startsWith("VL")
                || item.browseId.startsWith("PL")) {
            item.kind = Item.KIND_PLAYLIST;
        } else if (!item.browseId.isEmpty()) {
            item.kind = Item.KIND_BROWSE;
        }
        if (item.kind != Item.KIND_SONG) {
            return;
        }
        String artist = "";
        String artistId = "";
        JSONArray runs = subtitleNode == null ? null
                : subtitleNode.optJSONArray("runs");
        if (runs != null) {
            for (int i = 0; i < runs.length(); i++) {
                JSONObject run = runs.optJSONObject(i);
                if (run == null) {
                    continue;
                }
                String runBrowse = browseIdOf(run);
                String runText = run.optString("text").trim();
                if (runBrowse.startsWith("UC") && artist.isEmpty()) {
                    artist = runText;
                    artistId = runBrowse;
                }
            }
        }
        if (artist.isEmpty()) {
            // "Song • Artist • Album" / "Artist • 2024": take the
            // first segment that is not a type word or a year.
            for (String part : item.subtitle.split("•")) {
                String candidate = part.trim();
                String lower = candidate.toLowerCase(Locale.US);
                if (candidate.isEmpty() || lower.equals("song")
                        || lower.equals("video") || lower.equals("album")
                        || lower.equals("single") || lower.equals("ep")
                        || candidate.matches("[0-9]{4}")) {
                    continue;
                }
                artist = candidate;
                break;
            }
        }
        String duration = "";
        for (String part : item.subtitle.split("•")) {
            String candidate = part.trim();
            if (candidate.matches("[0-9]+:[0-9]{2}(:[0-9]{2})?")) {
                duration = candidate;
            }
        }
        VideoItem song = new VideoItem(videoId, item.title, artist,
                item.subtitle, duration);
        song.channelId = artistId;
        item.song = song;
    }

    private static void parseMusicHeader(JSONObject header,
                                         BrowsePage page) {
        if (header == null) {
            return;
        }
        String[] kinds = {"musicImmersiveHeaderRenderer",
                "musicVisualHeaderRenderer",
                "musicDetailHeaderRenderer",
                "musicResponsiveHeaderRenderer",
                "musicHeaderRenderer"};
        for (String kind : kinds) {
            JSONObject renderer = header.optJSONObject(kind);
            if (renderer == null) {
                continue;
            }
            page.title = text(renderer.optJSONObject("title"));
            page.subtitle = text(renderer.optJSONObject("subtitle"));
            if (page.subtitle.isEmpty()) {
                page.subtitle = text(renderer.optJSONObject(
                        "monthlyListenerCount"));
            }
            if (page.subtitle.isEmpty()) {
                page.subtitle =
                        text(renderer.optJSONObject("secondSubtitle"));
            }
            String strapline =
                    text(renderer.optJSONObject("straplineTextOne"));
            if (!strapline.isEmpty()
                    && !page.subtitle.contains(strapline)) {
                page.subtitle = page.subtitle.isEmpty() ? strapline
                        : strapline + " \u2022 " + page.subtitle;
            }
            JSONObject description =
                    renderer.optJSONObject("description");
            if (description != null) {
                page.description = text(description.optJSONObject(
                        "musicDescriptionShelfRenderer") == null
                        ? description
                        : description.optJSONObject(
                                "musicDescriptionShelfRenderer")
                                .optJSONObject("description"));
            }
            page.avatarUrl =
                    thumbOf(renderer.optJSONObject("thumbnail"));
            if (page.avatarUrl.isEmpty()) {
                page.avatarUrl = thumbOf(
                        renderer.optJSONObject("foregroundThumbnail"));
            }
            page.bannerUrl =
                    thumbOf(renderer.optJSONObject("background"));
            return;
        }
    }

    /** InnerTube text node: {"simpleText":…} or {"runs":[…]}. */
    static String text(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = node.optString("simpleText");
        if (!simple.isEmpty()) {
            return clean(simple);
        }
        JSONArray runs = node.optJSONArray("runs");
        if (runs == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                out.append(run.optString("text"));
            }
        }
        return clean(out.toString());
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replaceAll("\\s+", " ").trim();
        // Raw JSON must never reach the UI.
        return cleaned.startsWith("{") || cleaned.startsWith("[")
                ? "" : cleaned;
    }

    /** First browseId under a node (endpoint shapes vary by shelf). */
    private static String browseIdOf(Object node) {
        return findString(node, "browseId", 0);
    }

    private static String watchIdOf(Object node) {
        JSONObject endpoint = findObject(node, "watchEndpoint", 0);
        return endpoint == null ? "" : endpoint.optString("videoId");
    }

    private static String pageTypeOf(Object node) {
        return findString(node, "pageType", 0);
    }

    private static String findString(Object node, String key, int depth) {
        if (node == null || depth > 8) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            String value = object.optString(key);
            if (!value.isEmpty()) {
                return value;
            }
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String found = findString(object.opt(keys.next()), key,
                        depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findString(array.opt(i), key, depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static JSONObject findObject(Object node, String key,
                                         int depth) {
        if (node == null || depth > 8) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONObject hit = object.optJSONObject(key);
            if (hit != null) {
                return hit;
            }
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                JSONObject found =
                        findObject(object.opt(keys.next()), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                JSONObject found =
                        findObject(array.opt(i), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Largest thumbnail URL under a thumbnail renderer node. */
    private static String thumbOf(JSONObject node) {
        if (node == null) {
            return "";
        }
        JSONArray thumbnails = findThumbnails(node, 0);
        if (thumbnails == null) {
            return "";
        }
        String best = "";
        int bestWidth = -1;
        for (int i = 0; i < thumbnails.length(); i++) {
            JSONObject thumb = thumbnails.optJSONObject(i);
            if (thumb == null) {
                continue;
            }
            int width = thumb.optInt("width", 0);
            if (width >= bestWidth
                    && !thumb.optString("url").isEmpty()) {
                bestWidth = width;
                best = thumb.optString("url");
            }
        }
        return best;
    }

    private static JSONArray findThumbnails(Object node, int depth) {
        if (node == null || depth > 6) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONArray hit = object.optJSONArray("thumbnails");
            if (hit != null && hit.length() > 0) {
                return hit;
            }
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                JSONArray found =
                        findThumbnails(object.opt(keys.next()), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                JSONArray found = findThumbnails(array.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------ Last.fm

    private static final String LASTFM_API =
            "https://ws.audioscrobbler.com/2.0/";

    public static boolean lastFmConfigured(Context context) {
        SharedPreferences prefs = prefs(context);
        return !prefs.getString(KEY_LASTFM_API_KEY, "").isEmpty()
                && !prefs.getString(KEY_LASTFM_SECRET, "").isEmpty()
                && !prefs.getString(KEY_LASTFM_SESSION, "").isEmpty();
    }

    public static boolean lastFmEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LASTFM_ENABLED, true)
                && lastFmConfigured(context);
    }

    public static String lastFmUser(Context context) {
        return prefs(context).getString(KEY_LASTFM_USER, "");
    }

    public static String lastFmApiKey(Context context) {
        return prefs(context).getString(KEY_LASTFM_API_KEY, "");
    }

    /** Forgets session + key pair; the password was never stored. */
    public static void lastFmDisconnect(Context context) {
        prefs(context).edit()
                .remove(KEY_LASTFM_SESSION)
                .remove(KEY_LASTFM_USER)
                .remove(KEY_LASTFM_API_KEY)
                .remove(KEY_LASTFM_SECRET)
                .apply();
    }

    /**
     * auth.getMobileSession with the user's own API key/secret pair.
     * On success only session + user name + the key pair are saved.
     */
    public static void lastFmSignIn(final Context context,
                                    final String apiKey,
                                    final String secret,
                                    final String userName,
                                    final String password,
                                    final InnerTube.Callback<String> cb) {
        final String key = apiKey == null ? "" : apiKey.trim();
        final String sharedSecret = secret == null ? "" : secret.trim();
        final String user = userName == null ? "" : userName.trim();
        if (key.isEmpty() || sharedSecret.isEmpty()) {
            deliverError(cb, new Exception(
                    "Paste your Last.fm API key and secret first "
                            + "(last.fm/api/account/create)."));
            return;
        }
        if (user.isEmpty() || password == null || password.isEmpty()) {
            deliverError(cb, new Exception(
                    "Enter your Last.fm user name and password."));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Map<String, String> params =
                            new LinkedHashMap<String, String>();
                    params.put("method", "auth.getMobileSession");
                    params.put("username", user);
                    params.put("password", password);
                    JSONObject root = lastFmPost(params, key, sharedSecret);
                    JSONObject session = root.optJSONObject("session");
                    String sessionKey = session == null ? ""
                            : session.optString("key");
                    if (sessionKey.isEmpty()) {
                        throw new Exception(
                                "Last.fm did not return a session.");
                    }
                    String name = session.optString("name");
                    prefs(context).edit()
                            .putString(KEY_LASTFM_API_KEY, key)
                            .putString(KEY_LASTFM_SECRET, sharedSecret)
                            .putString(KEY_LASTFM_SESSION, sessionKey)
                            .putString(KEY_LASTFM_USER,
                                    name.isEmpty() ? user : name)
                            .putBoolean(KEY_LASTFM_ENABLED, true)
                            .apply();
                    deliver(cb, name.isEmpty() ? user : name);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    // Playback hooks, same threshold/dedupe shape as ListenBrainz:
    // now-playing on start, one scrobble once half the track (or
    // 4 minutes) has actually played, tracks under 30s never count.
    private static volatile String lastFmHookKey = "";
    private static volatile long lastFmHookStartMs;
    private static volatile boolean lastFmHookSent;

    public static void lastFmOnTrackStarted(Context context,
                                            String artist, String track,
                                            long durationMs) {
        lastFmHookKey = artist + "|" + track;
        lastFmHookStartMs = System.currentTimeMillis();
        lastFmHookSent = false;
        if (!lastFmEnabled(context) || artist == null
                || artist.isEmpty() || track == null || track.isEmpty()) {
            return;
        }
        final Map<String, String> params =
                new LinkedHashMap<String, String>();
        params.put("method", "track.updateNowPlaying");
        params.put("artist", artist);
        params.put("track", track);
        if (durationMs > 0) {
            params.put("duration",
                    String.valueOf(durationMs / 1000L));
        }
        lastFmSend(context, params, "now playing");
    }

    public static void lastFmOnTrackFinished(Context context,
                                             String artist, String track,
                                             long durationMs,
                                             long playedMs) {
        String key = artist + "|" + track;
        if (lastFmHookSent && key.equals(lastFmHookKey)) {
            return;
        }
        if (durationMs > 0 && durationMs < 30000) {
            return;
        }
        long threshold = durationMs > 0
                ? Math.min(durationMs / 2, 4L * 60 * 1000)
                : 4L * 60 * 1000;
        if (playedMs < threshold || !lastFmEnabled(context)
                || artist == null || artist.isEmpty()
                || track == null || track.isEmpty()) {
            return;
        }
        lastFmHookSent = true;
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("method", "track.scrobble");
        params.put("artist", artist);
        params.put("track", track);
        long started = lastFmHookStartMs > 0 ? lastFmHookStartMs
                : System.currentTimeMillis() - playedMs;
        params.put("timestamp", String.valueOf(started / 1000L));
        if (durationMs > 0) {
            params.put("duration",
                    String.valueOf(durationMs / 1000L));
        }
        lastFmSend(context, params, "scrobble");
    }

    private static void lastFmSend(final Context context,
                                   final Map<String, String> params,
                                   final String what) {
        final SharedPreferences prefs = prefs(context);
        final String apiKey = prefs.getString(KEY_LASTFM_API_KEY, "");
        final String secret = prefs.getString(KEY_LASTFM_SECRET, "");
        final String session = prefs.getString(KEY_LASTFM_SESSION, "");
        if (apiKey.isEmpty() || secret.isEmpty() || session.isEmpty()) {
            return;
        }
        params.put("sk", session);
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    lastFmPost(params, apiKey, secret);
                    Diagnostics.log("Last.fm " + what + " sent");
                } catch (Exception e) {
                    Diagnostics.log("Last.fm " + what + " failed: "
                            + e.getMessage());
                }
            }
        });
    }

    /** Signed Audioscrobbler POST; error bodies are read, not hidden. */
    private static JSONObject lastFmPost(Map<String, String> params,
                                         String apiKey, String secret)
            throws Exception {
        Map<String, String> signed = new TreeMap<String, String>(params);
        signed.put("api_key", apiKey);
        StringBuilder signatureBase = new StringBuilder();
        for (Map.Entry<String, String> entry : signed.entrySet()) {
            signatureBase.append(entry.getKey()).append(entry.getValue());
        }
        signatureBase.append(secret);
        String signature = md5Hex(signatureBase.toString());
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> entry : signed.entrySet()) {
            appendForm(form, entry.getKey(), entry.getValue());
        }
        appendForm(form, "api_sig", signature);
        appendForm(form, "format", "json");
        HttpURLConnection conn = (HttpURLConnection)
                new URL(LASTFM_API).openConnection(Settings.proxy());
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type",
                "application/x-www-form-urlencoded");
        conn.setRequestProperty("User-Agent", "YouGlideTubeLite");
        byte[] payload = form.toString().getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(payload.length);
        OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream();
            String body = in == null ? "" : new String(
                    readAll(in), StandardCharsets.UTF_8);
            JSONObject root = body.isEmpty() ? new JSONObject()
                    : new JSONObject(body);
            int error = root.optInt("error", 0);
            if (error != 0) {
                String message = root.optString("message");
                throw new Exception(message.isEmpty()
                        ? "Last.fm error " + error
                        : "Last.fm: " + message);
            }
            if (code >= 400) {
                throw new Exception("Last.fm HTTP " + code);
            }
            return root;
        } finally {
            conn.disconnect();
        }
    }

    private static void appendForm(StringBuilder form, String key,
                                   String value) throws Exception {
        if (form.length() > 0) {
            form.append('&');
        }
        form.append(URLEncoder.encode(key, "UTF-8")).append('=')
                .append(URLEncoder.encode(value, "UTF-8"));
    }

    private static String md5Hex(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (byte b : digest) {
            out.append(String.format(Locale.US, "%02x", b & 0xFF));
        }
        return out.toString();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
            if (out.size() > 4 * 1024 * 1024) {
                break;
            }
        }
        in.close();
        return out.toByteArray();
    }

    // -------------------------------------------------------- recognition

    /** A recognised song, exactly as the service named it. */
    public static final class Recognized {
        public String title = "";
        public String artist = "";
        public String album = "";
        public String coverUrl = "";
        public String youtubeVideoId = "";
        public String pageUrl = "";
    }

    public interface RecognizeListener {
        /** "Listening…", "Identifying…", countdown text, etc. */
        void onState(String state);

        void onResult(Recognized recognized);

        /** Honest failure: permission, silence, no match, network. */
        void onError(String message);
    }

    private static final int RECOGNIZE_SAMPLE_RATE = 16000;
    private static final int RECOGNIZE_SECONDS = 12;
    private static volatile boolean recognizeCancelled;
    private static volatile AudioRecord activeRecorder;

    /** Stops an in-flight listen; the listener gets "Cancelled". */
    public static void cancelRecognition() {
        recognizeCancelled = true;
        AudioRecord recorder = activeRecorder;
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Records the room for up to 12 seconds and identifies the song.
     * The caller must already hold RECORD_AUDIO. Runs off the main
     * thread; every callback lands back on it.
     */
    public static void recognize(final RecognizeListener listener) {
        recognizeCancelled = false;
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    short[] pcm = recordRoom(listener);
                    if (recognizeCancelled) {
                        recognizeError(listener, "Recognition cancelled.");
                        return;
                    }
                    if (pcm == null || pcm.length < RECOGNIZE_SAMPLE_RATE * 3) {
                        recognizeError(listener,
                                "Could not record enough audio. "
                                        + "Check the microphone and retry.");
                        return;
                    }
                    if (peakLevel(pcm) < 200) {
                        recognizeError(listener,
                                "It sounded silent here. Play the song "
                                        + "near the microphone and retry.");
                        return;
                    }
                    recognizeState(listener, "Identifying the song…");
                    String signature = ShazamSignature.fromPcm(pcm);
                    long sampleMs = pcm.length * 1000L
                            / RECOGNIZE_SAMPLE_RATE;
                    Recognized recognized =
                            shazamRecognize(signature, sampleMs);
                    if (recognized == null
                            || recognized.title.isEmpty()) {
                        recognizeError(listener,
                                "No match found. Move closer to the "
                                        + "music and try again.");
                        return;
                    }
                    final Recognized result = recognized;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onResult(result);
                        }
                    });
                } catch (Exception e) {
                    Diagnostics.log("Recognition failed: "
                            + e.getMessage());
                    recognizeError(listener, recognizeCancelled
                            ? "Recognition cancelled."
                            : "Recognition failed: " + e.getMessage());
                }
            }
        });
    }

    private static short[] recordRoom(RecognizeListener listener)
            throws Exception {
        int minBuffer = AudioRecord.getMinBufferSize(
                RECOGNIZE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            throw new Exception(
                    "This device reports no usable microphone.");
        }
        AudioRecord recorder = new AudioRecord(
                MediaRecorder.AudioSource.MIC, RECOGNIZE_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuffer, RECOGNIZE_SAMPLE_RATE * 2));
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            recorder.release();
            throw new Exception(
                    "Microphone could not be opened (permission or "
                            + "another app is using it).");
        }
        activeRecorder = recorder;
        short[] pcm = new short[RECOGNIZE_SAMPLE_RATE
                * RECOGNIZE_SECONDS];
        int filled = 0;
        try {
            recorder.startRecording();
            long startedMs = System.currentTimeMillis();
            int lastSecond = -1;
            while (filled < pcm.length && !recognizeCancelled) {
                int read = recorder.read(pcm, filled,
                        Math.min(4096, pcm.length - filled));
                if (read > 0) {
                    filled += read;
                } else if (read < 0) {
                    break;
                }
                int elapsed = (int) ((System.currentTimeMillis()
                        - startedMs) / 1000L);
                if (elapsed != lastSecond) {
                    lastSecond = elapsed;
                    recognizeState(listener, "Listening… "
                            + Math.max(0, RECOGNIZE_SECONDS - elapsed)
                            + "s");
                }
            }
        } finally {
            try {
                recorder.stop();
            } catch (Exception ignored) {
            }
            recorder.release();
            if (activeRecorder == recorder) {
                activeRecorder = null;
            }
        }
        if (filled == pcm.length) {
            return pcm;
        }
        short[] trimmed = new short[filled];
        System.arraycopy(pcm, 0, trimmed, 0, filled);
        return trimmed;
    }

    private static int peakLevel(short[] pcm) {
        int peak = 0;
        for (short sample : pcm) {
            int level = Math.abs((int) sample);
            if (level > peak) {
                peak = level;
            }
        }
        return peak;
    }

    private static Recognized shazamRecognize(String signature,
                                              long sampleMs)
            throws Exception {
        long timestamp = System.currentTimeMillis() / 1000L;
        JSONObject geo = new JSONObject();
        geo.put("altitude", 300);
        geo.put("latitude", 28.6);
        geo.put("longitude", 77.2);
        JSONObject sig = new JSONObject();
        sig.put("samplems", sampleMs);
        sig.put("timestamp", timestamp);
        sig.put("uri", signature);
        JSONObject body = new JSONObject();
        body.put("geolocation", geo);
        body.put("signature", sig);
        body.put("timestamp", timestamp);
        body.put("timezone", "Asia/Kolkata");
        String url = "https://amp.shazam.com/discovery/v5/en/US/android/-/"
                + "tag/" + UUID.randomUUID().toString().toUpperCase(
                        Locale.US)
                + "/" + UUID.randomUUID().toString()
                + "?sync=true&webv3=true&sampling=true&connected="
                + "&shazamapiversion=v3&sharehub=true&video=v3";
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent",
                "Dalvik/2.1.0 (Linux; U; Android 14; Pixel 8 Build/AP1A)");
        headers.put("Content-Language", "en_US");
        String text;
        try {
            text = Http.postJson(url, body.toString(), headers);
        } catch (java.io.IOException e) {
            String message = String.valueOf(e.getMessage());
            if (message.contains("404")) {
                return null;
            }
            if (message.contains("429")) {
                throw new Exception(
                        "Recognition service is busy (rate limited). "
                                + "Wait a minute and retry.");
            }
            throw e;
        }
        JSONObject root = new JSONObject(text);
        JSONObject track = root.optJSONObject("track");
        if (track == null) {
            return null;
        }
        Recognized recognized = new Recognized();
        recognized.title = track.optString("title");
        recognized.artist = track.optString("subtitle");
        recognized.pageUrl = track.optString("url");
        JSONObject images = track.optJSONObject("images");
        if (images != null) {
            recognized.coverUrl = images.optString("coverarthq");
            if (recognized.coverUrl.isEmpty()) {
                recognized.coverUrl = images.optString("coverart");
            }
        }
        JSONArray sections = track.optJSONArray("sections");
        if (sections != null) {
            for (int i = 0; i < sections.length(); i++) {
                JSONObject section = sections.optJSONObject(i);
                if (section == null
                        || !"SONG".equals(section.optString("type"))) {
                    continue;
                }
                JSONArray metadata = section.optJSONArray("metadata");
                if (metadata == null) {
                    continue;
                }
                for (int j = 0; j < metadata.length(); j++) {
                    JSONObject entry = metadata.optJSONObject(j);
                    if (entry != null && "Album".equals(
                            entry.optString("title"))) {
                        recognized.album = entry.optString("text");
                    }
                }
            }
        }
        JSONObject hub = track.optJSONObject("hub");
        JSONArray options = hub == null ? null : hub.optJSONArray("options");
        if (options != null) {
            for (int i = 0; i < options.length(); i++) {
                JSONObject option = options.optJSONObject(i);
                if (option == null || !option.optString("type")
                        .toLowerCase(Locale.US).contains("video")) {
                    continue;
                }
                JSONArray actions = option.optJSONArray("actions");
                if (actions == null || actions.length() == 0) {
                    continue;
                }
                String uri = actions.optJSONObject(0) == null ? ""
                        : actions.optJSONObject(0).optString("uri");
                recognized.youtubeVideoId = youtubeIdFrom(uri);
            }
        }
        return recognized;
    }

    private static String youtubeIdFrom(String uri) {
        if (uri == null || uri.isEmpty()) {
            return "";
        }
        int marker = uri.indexOf("v=");
        if (marker >= 0) {
            String tail = uri.substring(marker + 2);
            int end = tail.length();
            for (int i = 0; i < tail.length(); i++) {
                char c = tail.charAt(i);
                if (!(Character.isLetterOrDigit(c) || c == '-'
                        || c == '_')) {
                    end = i;
                    break;
                }
            }
            String id = tail.substring(0, end);
            return id.length() == 11 ? id : "";
        }
        int slash = uri.lastIndexOf('/');
        String tail = slash >= 0 ? uri.substring(slash + 1) : uri;
        return tail.length() == 11 ? tail : "";
    }

    private static void recognizeState(final RecognizeListener listener,
                                       final String state) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                listener.onState(state);
            }
        });
    }

    private static void recognizeError(final RecognizeListener listener,
                                       final String message) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                listener.onError(message);
            }
        });
    }

    /**
     * Shazam DejaVu signature from 16kHz mono PCM: 2048-point FFT
     * every 128 samples, frequency/time peak spreading, band peaks
     * encoded in the wire layout the discovery endpoint expects.
     * Hand-written plain Java (the main app's method, concept only).
     */
    static final class ShazamSignature {
        private static final int FFT_SIZE = 2048;
        private static final int FFT_OUT = FFT_SIZE / 2 + 1;
        private static final int RING = 256;
        private static final double[] HANNING = new double[FFT_SIZE];

        static {
            for (int i = 0; i < FFT_SIZE; i++) {
                HANNING[i] = 0.5 * (1.0 - Math.cos(
                        2.0 * Math.PI * (i + 1) / 2049.0));
            }
        }

        private final int[] samplesRing = new int[FFT_SIZE];
        private int samplesPos;
        private final double[][] fftOutputs = new double[RING][FFT_OUT];
        private int fftPos;
        private final double[][] spreadFfts = new double[RING][FFT_OUT];
        private int spreadPos;
        private int spreadWritten;
        private int numSamples;
        private final List<int[]>[] bandPeaks =
                new List[4];
        private int totalPeaks;

        @SuppressWarnings("unchecked")
        private ShazamSignature() {
            for (int i = 0; i < 4; i++) {
                bandPeaks[i] = new ArrayList<int[]>();
            }
        }

        static String fromPcm(short[] pcm) {
            return new ShazamSignature().process(pcm);
        }

        private String process(short[] pcm) {
            int offset = 0;
            while (offset + 128 <= pcm.length) {
                double elapsed = numSamples / 16000.0;
                if (elapsed >= 12.0 && totalPeaks >= 255) {
                    break;
                }
                numSamples += 128;
                for (int k = offset; k < offset + 128; k++) {
                    samplesRing[samplesPos] = pcm[k];
                    samplesPos = (samplesPos + 1) % FFT_SIZE;
                }
                doFft();
                doPeakSpreading();
                if (spreadWritten >= 47) {
                    doPeakRecognition();
                }
                offset += 128;
            }
            return encode();
        }

        private void doFft() {
            double[] windowed = new double[FFT_SIZE];
            for (int i = 0; i < FFT_SIZE; i++) {
                windowed[i] = samplesRing[(samplesPos + i) % FFT_SIZE]
                        * HANNING[i];
            }
            double[] magnitudes = rfftMagnitudes(windowed);
            System.arraycopy(magnitudes, 0, fftOutputs[fftPos], 0,
                    FFT_OUT);
            fftPos = (fftPos + 1) % RING;
        }

        private void doPeakSpreading() {
            int last = (fftPos - 1 + RING) % RING;
            double[] spread = fftOutputs[last].clone();
            for (int pos = 0; pos < FFT_OUT - 2; pos++) {
                spread[pos] = Math.max(spread[pos],
                        Math.max(spread[pos + 1], spread[pos + 2]));
            }
            int[] offsets = {-1, -3, -6};
            for (int pos = 0; pos < FFT_OUT; pos++) {
                double max = spread[pos];
                for (int offset : offsets) {
                    int idx = ((spreadPos + offset) % RING + RING) % RING;
                    if (spreadFfts[idx][pos] > max) {
                        max = spreadFfts[idx][pos];
                    }
                    spreadFfts[idx][pos] = max;
                }
            }
            System.arraycopy(spread, 0, spreadFfts[spreadPos], 0,
                    FFT_OUT);
            spreadPos = (spreadPos + 1) % RING;
            spreadWritten++;
        }

        private void doPeakRecognition() {
            double[] fftMinus46 =
                    fftOutputs[(fftPos - 46 + RING * 2) % RING];
            double[] spreadMinus49 =
                    spreadFfts[(spreadPos - 49 + RING * 2) % RING];
            int[] otherOffsets = {-53, -45, 165, 172, 179, 186, 193,
                    200, 214, 221, 228, 235, 242, 249};
            int[] neighborOffsets = {-10, -7, -4, -3, 1, 2, 5, 8};
            for (int bin = 10; bin < FFT_OUT - 8; bin++) {
                double value = fftMinus46[bin];
                if (value < 1.0 / 64.0 || value < spreadMinus49[bin]) {
                    continue;
                }
                double maxNeighbor = 0;
                for (int offset : neighborOffsets) {
                    maxNeighbor = Math.max(maxNeighbor,
                            spreadMinus49[bin + offset]);
                }
                if (value <= maxNeighbor) {
                    continue;
                }
                double maxOther = maxNeighbor;
                for (int offset : otherOffsets) {
                    int idx = ((spreadPos + offset) % RING + RING) % RING;
                    maxOther = Math.max(maxOther,
                            spreadFfts[idx][bin - 1]);
                }
                if (value <= maxOther) {
                    continue;
                }
                int fftNumber = spreadWritten - 46;
                double peakMag = Math.log(Math.max(1.0 / 64.0, value))
                        * 1477.3 + 6144;
                double before = Math.log(Math.max(1.0 / 64.0,
                        fftMinus46[bin - 1])) * 1477.3 + 6144;
                double after = Math.log(Math.max(1.0 / 64.0,
                        fftMinus46[bin + 1])) * 1477.3 + 6144;
                double variation1 = peakMag * 2 - before - after;
                if (variation1 == 0) {
                    continue;
                }
                double variation2 = (after - before) * 32 / variation1;
                double correctedBin = bin * 64.0 + variation2;
                double frequencyHz = correctedBin
                        * (16000.0 / 2.0 / 1024.0 / 64.0);
                int band;
                if (frequencyHz < 250.0) {
                    continue;
                } else if (frequencyHz < 520.0) {
                    band = 0;
                } else if (frequencyHz < 1450.0) {
                    band = 1;
                } else if (frequencyHz < 3500.0) {
                    band = 2;
                } else if (frequencyHz <= 5500.0) {
                    band = 3;
                } else {
                    continue;
                }
                bandPeaks[band].add(new int[]{fftNumber,
                        (int) peakMag, (int) correctedBin});
                totalPeaks++;
            }
        }

        private String encode() {
            ByteArrayOutputStream contents = new ByteArrayOutputStream();
            for (int band = 0; band < 4; band++) {
                List<int[]> peaks = bandPeaks[band];
                if (peaks.isEmpty()) {
                    continue;
                }
                ByteArrayOutputStream peakBuf =
                        new ByteArrayOutputStream();
                int previous = 0;
                for (int[] peak : peaks) {
                    if (peak[0] - previous >= 255) {
                        peakBuf.write(0xFF);
                        writeLe32(peakBuf, peak[0]);
                        previous = peak[0];
                    }
                    peakBuf.write(peak[0] - previous);
                    writeLe16(peakBuf, peak[1]);
                    writeLe16(peakBuf, peak[2]);
                    previous = peak[0];
                }
                byte[] peakBytes = peakBuf.toByteArray();
                writeLe32(contents, 0x60030040 + band);
                writeLe32(contents, peakBytes.length);
                contents.write(peakBytes, 0, peakBytes.length);
                int pad = (4 - peakBytes.length % 4) % 4;
                for (int i = 0; i < pad; i++) {
                    contents.write(0);
                }
            }
            byte[] contentBytes = contents.toByteArray();
            int sizeMinusHeader = contentBytes.length + 8;
            int samplesAndOffset = (int) (numSamples + 16000 * 0.24);
            ByteBuffer header = ByteBuffer.allocate(48)
                    .order(ByteOrder.LITTLE_ENDIAN);
            header.putInt(0xcafe2580);
            header.putInt(0);
            header.putInt(sizeMinusHeader);
            header.putInt(0x94119c00);
            header.putInt(0);
            header.putInt(0);
            header.putInt(0);
            header.putInt(3 << 27);
            header.putInt(0);
            header.putInt(0);
            header.putInt(samplesAndOffset);
            header.putInt((15 << 19) + 0x40000);
            ByteArrayOutputStream full = new ByteArrayOutputStream();
            full.write(header.array(), 0, 48);
            writeLe32(full, 0x40000000);
            writeLe32(full, contentBytes.length + 8);
            full.write(contentBytes, 0, contentBytes.length);
            byte[] fullBytes = full.toByteArray();
            CRC32 crc = new CRC32();
            crc.update(fullBytes, 8, fullBytes.length - 8);
            int crcValue = (int) crc.getValue();
            fullBytes[4] = (byte) (crcValue & 0xFF);
            fullBytes[5] = (byte) ((crcValue >>> 8) & 0xFF);
            fullBytes[6] = (byte) ((crcValue >>> 16) & 0xFF);
            fullBytes[7] = (byte) ((crcValue >>> 24) & 0xFF);
            return "data:audio/vnd.shazam.sig;base64,"
                    + Base64.encodeToString(fullBytes, Base64.NO_WRAP);
        }

        private static void writeLe32(ByteArrayOutputStream out,
                                      int value) {
            out.write(value & 0xFF);
            out.write((value >>> 8) & 0xFF);
            out.write((value >>> 16) & 0xFF);
            out.write((value >>> 24) & 0xFF);
        }

        private static void writeLe16(ByteArrayOutputStream out,
                                      int value) {
            out.write(value & 0xFF);
            out.write((value >>> 8) & 0xFF);
        }

        /** Iterative radix-2 FFT; returns FFT_OUT power magnitudes. */
        private static double[] rfftMagnitudes(double[] windowed) {
            int n = windowed.length;
            double[] re = windowed.clone();
            double[] im = new double[n];
            int j = 0;
            for (int i = 1; i < n; i++) {
                int bit = n >>> 1;
                while ((j & bit) != 0) {
                    j ^= bit;
                    bit >>>= 1;
                }
                j ^= bit;
                if (i < j) {
                    double tmp = re[i];
                    re[i] = re[j];
                    re[j] = tmp;
                    tmp = im[i];
                    im[i] = im[j];
                    im[j] = tmp;
                }
            }
            for (int len = 2; len <= n; len <<= 1) {
                int half = len >>> 1;
                double angle = -Math.PI / half;
                double baseRe = Math.cos(angle);
                double baseIm = Math.sin(angle);
                for (int i = 0; i < n; i += len) {
                    double wRe = 1.0;
                    double wIm = 0.0;
                    for (int k = 0; k < half; k++) {
                        int u = i + k;
                        int v = u + half;
                        double oddRe = re[v] * wRe - im[v] * wIm;
                        double oddIm = re[v] * wIm + im[v] * wRe;
                        re[v] = re[u] - oddRe;
                        im[v] = im[u] - oddIm;
                        re[u] += oddRe;
                        im[u] += oddIm;
                        double nextRe = wRe * baseRe - wIm * baseIm;
                        wIm = wRe * baseIm + wIm * baseRe;
                        wRe = nextRe;
                    }
                }
            }
            double[] out = new double[FFT_OUT];
            double scale = 1.0 / (1 << 17);
            for (int i = 0; i < FFT_OUT; i++) {
                double magnitude = (re[i] * re[i] + im[i] * im[i]) * scale;
                out[i] = Math.max(magnitude, 1e-10);
            }
            return out;
        }
    }

    // ------------------------------------------------------ animated art

    /**
     * Slow Ken Burns drift (scale + pan, reversing). Caller owns the
     * animator: start it only while the artwork is visible and the
     * song is playing, cancel it when either stops - a hidden
     * animation must never burn frames.
     */
    public static Animator kenBurns(View view) {
        ObjectAnimator scaleX = ObjectAnimator.ofFloat(view, "scaleX",
                1.02f, 1.14f);
        ObjectAnimator scaleY = ObjectAnimator.ofFloat(view, "scaleY",
                1.02f, 1.14f);
        ObjectAnimator panX = ObjectAnimator.ofFloat(view,
                "translationX", 0f, 14f);
        ObjectAnimator panY = ObjectAnimator.ofFloat(view,
                "translationY", 0f, -10f);
        AnimatorSet set = new AnimatorSet();
        set.playTogether(scaleX, scaleY, panX, panY);
        set.setDuration(14000);
        set.setInterpolator(new LinearInterpolator());
        for (Animator child : set.getChildAnimations()) {
            if (child instanceof ValueAnimator) {
                ((ValueAnimator) child).setRepeatCount(
                        ValueAnimator.INFINITE);
                ((ValueAnimator) child).setRepeatMode(
                        ValueAnimator.REVERSE);
            }
        }
        return set;
    }

    /** Stops a Ken Burns animator and restores the plain artwork. */
    public static void stopKenBurns(Animator animator, View view) {
        if (animator != null) {
            animator.cancel();
        }
        if (view != null) {
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setTranslationX(0f);
            view.setTranslationY(0f);
        }
    }

    // ---------------------------------------------------- lyrics card

    /**
     * Shareable lyrics card: artwork header, song + artist, and the
     * chosen lines on the app's dark surface. Code-drawn, no assets.
     */
    public static Bitmap lyricsShareCard(Bitmap artwork, String title,
                                         String artist,
                                         List<String> lines) {
        int width = 1080;
        int height = 1350;
        Bitmap card = Bitmap.createBitmap(width, height,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(card);
        canvas.drawColor(0xFF0A0C12);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int pad = 72;
        int y = pad;
        if (artwork != null && !artwork.isRecycled()) {
            int artSize = 420;
            RectF dest = new RectF(pad, y, pad + artSize, y + artSize);
            canvas.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(dest, 36, 36,
                    android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            float scale = Math.max(artSize / (float) artwork.getWidth(),
                    artSize / (float) artwork.getHeight());
            float drawW = artwork.getWidth() * scale;
            float drawH = artwork.getHeight() * scale;
            RectF draw = new RectF(pad + (artSize - drawW) / 2f,
                    y + (artSize - drawH) / 2f,
                    pad + (artSize + drawW) / 2f,
                    y + (artSize + drawH) / 2f);
            canvas.drawBitmap(artwork, null, draw, paint);
            canvas.restore();
            y += artSize + 56;
        }
        paint.setColor(Color.WHITE);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(56);
        y = drawWrapped(canvas, paint, title == null ? "" : title,
                pad, y, width - pad * 2, 66, 2);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(40);
        paint.setColor(0xFF9AA6BC);
        y = drawWrapped(canvas, paint, artist == null ? "" : artist,
                pad, y + 8, width - pad * 2, 50, 1);
        y += 64;
        paint.setColor(0xFFFF0033);
        canvas.drawRect(pad, y, pad + 120, y + 8, paint);
        y += 72;
        paint.setColor(Color.WHITE);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(52);
        if (lines != null) {
            int shown = 0;
            for (String line : lines) {
                if (line == null || line.trim().isEmpty()
                        || shown >= 6 || y > height - 220) {
                    continue;
                }
                y = drawWrapped(canvas, paint, line.trim(), pad, y,
                        width - pad * 2, 64, 2);
                y += 18;
                shown++;
            }
        }
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(34);
        paint.setColor(0xFF9AA6BC);
        canvas.drawText("YouGlideTube Lite", pad, height - 72, paint);
        return card;
    }

    private static int drawWrapped(Canvas canvas, Paint paint,
                                   String text, int x, int y,
                                   int maxWidth, int lineHeight,
                                   int maxLines) {
        String remaining = text == null ? "" : text.trim();
        int lines = 0;
        while (!remaining.isEmpty() && lines < maxLines) {
            int count = paint.breakText(remaining, true, maxWidth, null);
            if (count <= 0) {
                break;
            }
            String piece = remaining.substring(0, count);
            if (count < remaining.length()) {
                int space = piece.lastIndexOf(' ');
                if (space > count / 2) {
                    piece = piece.substring(0, space);
                    count = space + 1;
                }
            }
            if (lines == maxLines - 1 && count < remaining.length()) {
                piece = piece.trim() + "…";
            }
            y += lineHeight;
            canvas.drawText(piece, x, y, paint);
            remaining = remaining.substring(
                    Math.min(count, remaining.length())).trim();
            lines++;
        }
        return y;
    }

    /**
     * Share intent for a lyrics card image. On Android 10+ the PNG
     * goes through MediaStore (no permission, no bundled FileProvider
     * needed); older devices get null and the caller shares text.
     */
    public static Intent lyricsCardShareIntent(Context context,
                                               Bitmap card,
                                               String title) {
        if (card == null || Build.VERSION.SDK_INT < 29) {
            return null;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME,
                    "lyrics-card-" + System.currentTimeMillis() + ".png");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    "Pictures/YouGlideTubeLite");
            Uri uri = context.getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                return null;
            }
            OutputStream out =
                    context.getContentResolver().openOutputStream(uri);
            if (out == null) {
                return null;
            }
            card.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT,
                    title == null ? "Lyrics" : title);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return Intent.createChooser(send, "Share lyrics card");
        } catch (Exception e) {
            Diagnostics.log("Lyrics card share failed: "
                    + e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------ helpers

    private static <T> void deliver(final InnerTube.Callback<T> cb,
                                    final T result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final InnerTube.Callback<?> cb,
                                     Exception e) {
        final String message = e.getMessage() == null
                ? "Network error" : e.getMessage();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
