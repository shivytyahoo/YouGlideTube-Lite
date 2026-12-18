package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Library data: local playlists, Watch Later, Liked, history, and the
 * signed-in account's server playlists.
 *
 * Local lists live as one JSON document in "lite_prefs" and work the
 * same guest or signed in. Watch Later and Liked are built-in local
 * lists with fixed ids, newest first; user playlists keep save order.
 *
 * Server side follows the main app's proven method: the account list is
 * browse FEplaylist_aggregation, a playlist's videos are browse
 * VL&lt;id&gt; (Watch Later is WL, Liked is LL), and edits are
 * browse/edit_playlist on the main site with the session's own client
 * (WEB for a cookie session, TV for a TV-code session) — the route the
 * main app uses for Watch Later, whose edits the music host refuses.
 * Guest calls never reach the network for account data: they answer
 * with an empty list or a plain error the UI can show as a sign-in note.
 */
public final class LibraryStore {

    public interface Callback<T> {
        void onResult(T result);

        void onError(String message);
    }

    /** One playlist, local or from the account. */
    public static final class Playlist {
        public String id;
        public String name;
        /** True when this is one of the account's server playlists. */
        public boolean server;
        /** True for the built-in Watch Later / Liked local lists. */
        public boolean builtIn;
        /** Video count when known, else -1. */
        public int videoCount = -1;
        public String thumbnailUrl = "";
        /** Server privacy: PUBLIC / PRIVATE / UNLISTED, or "" unknown. */
        public String privacy = "";
        /** Local videos; empty for server playlists until fetched. */
        public final List<VideoItem> videos = new ArrayList<VideoItem>();

        public Playlist(String id, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
        }
    }

    /** One server playlist row; setVideoId is what a remove edit needs. */
    public static final class PlaylistEntry {
        public final VideoItem video;
        /** Null when the row shape did not carry one (guest lockups). */
        public final String setVideoId;

        public PlaylistEntry(VideoItem video, String setVideoId) {
            this.video = video;
            this.setVideoId = setVideoId;
        }
    }

    /** One page of a server playlist. */
    public static final class ServerPlaylistPage {
        public String title = "";
        public final List<PlaylistEntry> entries = new ArrayList<PlaylistEntry>();
        public String continuation;
        /** Total videos in the playlist when the page says, else -1. */
        public int totalCount = -1;
    }

    /** One row of save-to-playlist picker data. */
    public static final class PickerEntry {
        public Playlist playlist;
        /** Local lists know; server lists report false (unknown). */
        public boolean contains;
    }

    // addVideo / createPlaylist result codes, so the UI can say why.
    public static final int RESULT_OK = 0;
    public static final int RESULT_DUPLICATE = 1;
    public static final int RESULT_FULL = 2;
    public static final int RESULT_NOT_FOUND = 3;
    public static final int RESULT_INVALID = 4;

    public static String resultMessage(int code) {
        switch (code) {
            case RESULT_OK:
                return "Saved.";
            case RESULT_DUPLICATE:
                return "Already in this playlist.";
            case RESULT_FULL:
                return "This playlist is full ("
                        + MAX_VIDEOS_PER_PLAYLIST + " videos).";
            case RESULT_NOT_FOUND:
                return "Playlist not found.";
            default:
                return "Could not save to this playlist.";
        }
    }

    private static volatile String lastError = "";

    /** Why the last create/add was refused, for the UI to show. */
    public static String lastError() {
        return lastError;
    }

    public static final String ID_WATCH_LATER = "local_watch_later";
    public static final String ID_LIKED = "local_liked";
    /** Server ids of the account's own Watch Later and Liked lists. */
    public static final String SERVER_WATCH_LATER = "WL";
    public static final String SERVER_LIKED = "LL";

    private static final String KEY_LOCAL = "library_local_playlists_v1";
    private static final int MAX_PLAYLISTS = 100;
    private static final int MAX_VIDEOS_PER_PLAYLIST = 500;
    private static final int MAX_SERVER_ROWS = 200;

    private static final String API = "https://www.youtube.com/youtubei/v1/";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";
    private static final String TV_UA =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold "
                    + "(unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)";
    private static final String TV_VERSION = "7.20260901.15.00";

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private LibraryStore() {
    }

    // ---------------------------------------------------------- local lists

    /** Built-ins first (Watch Later, Liked), then user playlists. */
    public static synchronized List<Playlist> localPlaylists(Context context) {
        List<Playlist> all = loadLocal(context);
        List<Playlist> ordered = new ArrayList<Playlist>();
        ordered.add(findOrCreateBuiltIn(all, ID_WATCH_LATER, "Watch Later"));
        ordered.add(findOrCreateBuiltIn(all, ID_LIKED, "Liked videos"));
        for (Playlist playlist : all) {
            if (!playlist.builtIn) {
                ordered.add(playlist);
            }
        }
        for (Playlist playlist : ordered) {
            playlist.videoCount = playlist.videos.size();
            if (playlist.thumbnailUrl.isEmpty() && !playlist.videos.isEmpty()) {
                playlist.thumbnailUrl = playlist.videos.get(0).thumbUrl();
            }
        }
        return ordered;
    }

    /** User playlists only, without the built-ins. */
    public static synchronized List<Playlist> userPlaylists(Context context) {
        List<Playlist> out = new ArrayList<Playlist>();
        for (Playlist playlist : loadLocal(context)) {
            if (!playlist.builtIn) {
                out.add(playlist);
            }
        }
        return out;
    }

    public static synchronized Playlist localPlaylist(Context context, String id) {
        for (Playlist playlist : localPlaylists(context)) {
            if (playlist.id.equals(id)) {
                return playlist;
            }
        }
        return null;
    }

    public static synchronized List<VideoItem> watchLater(Context context) {
        return videosOf(context, ID_WATCH_LATER);
    }

    public static synchronized List<VideoItem> liked(Context context) {
        return videosOf(context, ID_LIKED);
    }

    public static synchronized List<VideoItem> videosOf(Context context, String playlistId) {
        Playlist playlist = localPlaylist(context, playlistId);
        return playlist == null
                ? new ArrayList<VideoItem>()
                : new ArrayList<VideoItem>(playlist.videos);
    }

    public static synchronized Playlist createPlaylist(Context context,
                                                       String name) {
        Playlist[] out = new Playlist[1];
        return createPlaylistChecked(context, name, out) == RESULT_OK
                ? out[0] : null;
    }

    /** Creates a local playlist; duplicate names are refused. */
    public static synchronized int createPlaylistChecked(
            Context context, String name, Playlist[] out) {
        List<Playlist> all = loadLocal(context);
        int userCount = 0;
        String cleaned = cleanName(name, "Untitled playlist");
        for (Playlist playlist : all) {
            if (!playlist.builtIn) {
                userCount++;
                if (playlist.name.equalsIgnoreCase(cleaned)) {
                    lastError = "A playlist named \"" + cleaned
                            + "\" already exists.";
                    return RESULT_DUPLICATE;
                }
            }
        }
        if (userCount >= MAX_PLAYLISTS) {
            lastError = "Playlist limit reached (" + MAX_PLAYLISTS
                    + "). Delete one first.";
            return RESULT_FULL;
        }
        Playlist playlist = new Playlist(
                "local_" + UUID.randomUUID().toString(), cleaned);
        all.add(playlist);
        saveLocal(context, all);
        lastError = "";
        if (out != null && out.length > 0) {
            out[0] = playlist;
        }
        return RESULT_OK;
    }

    /** Reorders user playlists to the given id order (unknown ids last). */
    public static synchronized boolean reorderUserPlaylists(
            Context context, List<String> orderedIds) {
        if (orderedIds == null) {
            return false;
        }
        List<Playlist> all = loadLocal(context);
        List<Playlist> reordered = new ArrayList<Playlist>();
        for (Playlist playlist : all) {
            if (playlist.builtIn) {
                reordered.add(playlist);
            }
        }
        for (String id : orderedIds) {
            for (Playlist playlist : all) {
                if (!playlist.builtIn && playlist.id.equals(id)
                        && !reordered.contains(playlist)) {
                    reordered.add(playlist);
                }
            }
        }
        for (Playlist playlist : all) {
            if (!reordered.contains(playlist)) {
                reordered.add(playlist);
            }
        }
        saveLocal(context, reordered);
        return true;
    }

    /** Moves one video inside a local playlist. */
    public static synchronized boolean moveVideo(Context context,
                                                 String playlistId,
                                                 int fromIndex, int toIndex) {
        List<Playlist> all = loadLocal(context);
        for (Playlist playlist : all) {
            if (!playlist.id.equals(playlistId)) {
                continue;
            }
            if (fromIndex < 0 || fromIndex >= playlist.videos.size()
                    || toIndex < 0 || toIndex >= playlist.videos.size()) {
                return false;
            }
            VideoItem item = playlist.videos.remove(fromIndex);
            playlist.videos.add(toIndex, item);
            saveLocal(context, all);
            return true;
        }
        return false;
    }

    public static synchronized boolean renamePlaylist(Context context, String id,
                                                      String name) {
        List<Playlist> all = loadLocal(context);
        for (Playlist playlist : all) {
            if (playlist.id.equals(id) && !playlist.builtIn) {
                playlist.name = cleanName(name, playlist.name);
                saveLocal(context, all);
                return true;
            }
        }
        return false;
    }

    public static synchronized boolean deletePlaylist(Context context, String id) {
        List<Playlist> all = loadLocal(context);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(id) && !all.get(i).builtIn) {
                all.remove(i);
                saveLocal(context, all);
                return true;
            }
        }
        return false;
    }

    /**
     * Saves a video into a local playlist. Returns false when it was
     * already there. Built-ins keep newest first; user playlists keep
     * save order, like the account's own lists.
     */
    public static synchronized boolean addVideo(Context context,
                                                String playlistId,
                                                VideoItem item) {
        return addVideoResult(context, playlistId, item) == RESULT_OK;
    }

    /** As addVideo, with the reason: duplicate / full / not found. */
    public static synchronized int addVideoResult(Context context,
                                                  String playlistId,
                                                  VideoItem item) {
        if (item == null || item.id == null || item.id.isEmpty()) {
            lastError = resultMessage(RESULT_INVALID);
            return RESULT_INVALID;
        }
        List<Playlist> all = loadLocal(context);
        Playlist target = findOrCreateBuiltIn(all, playlistId, null);
        if (target == null) {
            for (Playlist playlist : all) {
                if (playlist.id.equals(playlistId)) {
                    target = playlist;
                    break;
                }
            }
        }
        if (target == null) {
            lastError = resultMessage(RESULT_NOT_FOUND);
            return RESULT_NOT_FOUND;
        }
        for (VideoItem existing : target.videos) {
            if (item.id.equals(existing.id)) {
                lastError = resultMessage(RESULT_DUPLICATE);
                return RESULT_DUPLICATE;
            }
        }
        if (target.videos.size() >= MAX_VIDEOS_PER_PLAYLIST) {
            // Reject honestly instead of silently evicting the oldest.
            lastError = resultMessage(RESULT_FULL);
            return RESULT_FULL;
        }
        if (target.builtIn) {
            target.videos.add(0, copyOf(item));
        } else {
            target.videos.add(copyOf(item));
        }
        saveLocal(context, all);
        lastError = "";
        return RESULT_OK;
    }

    public static synchronized boolean removeVideo(Context context, String playlistId,
                                                   String videoId) {
        List<Playlist> all = loadLocal(context);
        for (Playlist playlist : all) {
            if (!playlist.id.equals(playlistId)) {
                continue;
            }
            for (int i = 0; i < playlist.videos.size(); i++) {
                if (playlist.videos.get(i).id.equals(videoId)) {
                    playlist.videos.remove(i);
                    saveLocal(context, all);
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    public static synchronized boolean contains(Context context,
                                                String playlistId,
                                                String videoId) {
        // Parse-once: reads the cached template directly, no JSON
        // re-parse and no list copying per check.
        for (Playlist playlist : cachedLocal(context)) {
            if (!playlist.id.equals(playlistId)) {
                continue;
            }
            for (VideoItem item : playlist.videos) {
                if (item.id.equals(videoId)) {
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    /** contains() off the UI thread, for large libraries. */
    public static void containsAsync(final Context context,
                                     final String playlistId,
                                     final String videoId,
                                     final Callback<Boolean> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                deliver(cb, contains(context, playlistId, videoId));
            }
        });
    }

    /** Save-picker rows for local lists, with contains state. */
    public static synchronized List<PickerEntry> savePickerEntries(
            Context context, String videoId) {
        List<PickerEntry> out = new ArrayList<PickerEntry>();
        for (Playlist playlist : localPlaylists(context)) {
            PickerEntry entry = new PickerEntry();
            entry.playlist = playlist;
            entry.contains = contains(context, playlist.id, videoId);
            out.add(entry);
        }
        return out;
    }

    /** Save-picker rows: local lists plus the account's playlists. */
    public static void fetchSavePickerEntries(
            final Context context, final String videoId,
            final Callback<List<PickerEntry>> cb) {
        fetchServerPlaylists(context, new Callback<List<Playlist>>() {
            @Override
            public void onResult(List<Playlist> server) {
                List<PickerEntry> out = savePickerEntries(context, videoId);
                for (Playlist playlist : server) {
                    PickerEntry entry = new PickerEntry();
                    entry.playlist = playlist;
                    entry.contains = false;
                    out.add(entry);
                }
                cb.onResult(out);
            }

            @Override
            public void onError(String message) {
                cb.onResult(savePickerEntries(context, videoId));
            }
        });
    }

    public static boolean isInWatchLater(Context context, String videoId) {
        return contains(context, ID_WATCH_LATER, videoId);
    }

    public static boolean isLiked(Context context, String videoId) {
        return contains(context, ID_LIKED, videoId);
    }

    /** Toggles Watch Later; returns true when the video is now saved. */
    public static synchronized boolean toggleWatchLater(Context context, VideoItem item) {
        return toggle(context, ID_WATCH_LATER, item);
    }

    /** Toggles the local Liked list; returns true when now liked. */
    public static synchronized boolean toggleLiked(Context context, VideoItem item) {
        return toggle(context, ID_LIKED, item);
    }

    private static boolean toggle(Context context, String playlistId, VideoItem item) {
        if (item == null || item.id == null) {
            return false;
        }
        if (contains(context, playlistId, item.id)) {
            removeVideo(context, playlistId, item.id);
            return false;
        }
        addVideo(context, playlistId, item);
        return true;
    }

    private static Playlist findOrCreateBuiltIn(List<Playlist> all, String id,
                                                String name) {
        if (!ID_WATCH_LATER.equals(id) && !ID_LIKED.equals(id)) {
            return null;
        }
        for (Playlist playlist : all) {
            if (playlist.id.equals(id)) {
                playlist.builtIn = true;
                return playlist;
            }
        }
        Playlist playlist = new Playlist(id,
                name != null ? name
                        : ID_WATCH_LATER.equals(id) ? "Watch Later" : "Liked videos");
        playlist.builtIn = true;
        all.add(playlist);
        return playlist;
    }

    private static String cleanName(String name, String fallback) {
        String cleaned = name == null ? "" : name.trim();
        if (cleaned.isEmpty()) {
            cleaned = fallback;
        }
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }

    private static VideoItem copyOf(VideoItem item) {
        VideoItem copy = new VideoItem(item.id, item.title, item.channel,
                item.meta, item.duration);
        copy.channelId = item.channelId == null ? "" : item.channelId;
        copy.channelAvatarUrl =
                item.channelAvatarUrl == null ? "" : item.channelAvatarUrl;
        return copy;
    }

    // Parse-once cache: the raw JSON string is the key. loadLocal
    // hands out clones (callers mutate then save); contains() reads
    // the template directly.
    private static String cachedRaw;
    private static List<Playlist> cachedTemplate;

    private static synchronized List<Playlist> cachedLocal(Context context) {
        String raw = Settings.prefs(context).getString(KEY_LOCAL, null);
        if (raw == null) {
            raw = "";
        }
        if (cachedTemplate == null || !raw.equals(cachedRaw)) {
            cachedTemplate = parseLocal(context, raw);
            cachedRaw = raw;
        }
        return cachedTemplate;
    }

    private static List<Playlist> loadLocal(Context context) {
        List<Playlist> out = new ArrayList<Playlist>();
        for (Playlist playlist : cachedLocal(context)) {
            Playlist copy = new Playlist(playlist.id, playlist.name);
            copy.server = playlist.server;
            copy.builtIn = playlist.builtIn;
            copy.videoCount = playlist.videoCount;
            copy.thumbnailUrl = playlist.thumbnailUrl;
            copy.privacy = playlist.privacy;
            for (VideoItem item : playlist.videos) {
                copy.videos.add(copyOf(item));
            }
            out.add(copy);
        }
        return out;
    }

    private static List<Playlist> parseLocal(Context context, String raw) {
        List<Playlist> out = new ArrayList<Playlist>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        if (raw.length() > 4 * 1024 * 1024) {
            Diagnostics.log("Library local playlists oversized, ignored");
            backupCorrupt(context, raw);
            return out;
        }
        try {
            JSONArray array = new JSONArray(raw);
            java.util.Set<String> seenIds = new java.util.HashSet<String>();
            for (int i = 0; i < array.length()
                    && out.size() < MAX_PLAYLISTS + 2; i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                String id = obj.optString("id");
                if (id.isEmpty() || id.length() > 200
                        || !seenIds.add(id)) {
                    continue;
                }
                Playlist playlist = new Playlist(id,
                        cleanName(obj.optString("name"), "Untitled playlist"));
                playlist.builtIn = ID_WATCH_LATER.equals(id)
                        || ID_LIKED.equals(id);
                JSONArray videos = obj.optJSONArray("videos");
                if (videos != null) {
                    java.util.Set<String> seenVideos =
                            new java.util.HashSet<String>();
                    for (int j = 0; j < videos.length()
                            && playlist.videos.size()
                                    < MAX_VIDEOS_PER_PLAYLIST; j++) {
                        JSONObject v = videos.optJSONObject(j);
                        if (v == null || v.optString("id").length() != 11
                                || !seenVideos.add(v.optString("id"))) {
                            continue;
                        }
                        VideoItem item = new VideoItem(v.optString("id"),
                                cap(v.optString("title"), 500),
                                cap(v.optString("channel"), 200),
                                cap(v.optString("meta"), 200),
                                cap(v.optString("duration"), 32));
                        item.channelId = cap(v.optString("channelId"), 64);
                        item.channelAvatarUrl =
                                cap(v.optString("channelAvatarUrl"), 500);
                        playlist.videos.add(item);
                    }
                }
                playlist.videoCount = playlist.videos.size();
                if (!playlist.videos.isEmpty()) {
                    playlist.thumbnailUrl = playlist.videos.get(0).thumbUrl();
                }
                out.add(playlist);
            }
        } catch (Exception e) {
            // Corrupt JSON must not be silently overwritten by the next
            // save: keep a one-time backup of the raw value first.
            Diagnostics.log("Library local playlists unreadable: "
                    + e.getMessage());
            backupCorrupt(context, raw);
        }
        return out;
    }

    private static void backupCorrupt(Context context, String raw) {
        try {
            SharedPreferences prefs = Settings.prefs(context);
            if (!prefs.contains(KEY_LOCAL + "_corrupt_backup")) {
                prefs.edit().putString(KEY_LOCAL + "_corrupt_backup",
                        raw.length() > 1024 * 1024
                                ? raw.substring(0, 1024 * 1024) : raw).apply();
            }
        } catch (Exception ignored) {
        }
    }

    private static String cap(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static void saveLocal(Context context, List<Playlist> all) {
        try {
            JSONArray array = new JSONArray();
            for (Playlist playlist : all) {
                JSONObject obj = new JSONObject();
                obj.put("id", playlist.id);
                obj.put("name", playlist.name);
                JSONArray videos = new JSONArray();
                for (VideoItem item : playlist.videos) {
                    JSONObject v = new JSONObject();
                    v.put("id", item.id);
                    v.put("title", item.title);
                    v.put("channel", item.channel);
                    v.put("channelId", item.channelId);
                    v.put("channelAvatarUrl", item.channelAvatarUrl);
                    v.put("meta", item.meta);
                    v.put("duration", item.duration);
                    videos.put(v);
                }
                obj.put("videos", videos);
                array.put(obj);
            }
            String raw = array.toString();
            Settings.prefs(context).edit().putString(KEY_LOCAL, raw).apply();
            synchronized (LibraryStore.class) {
                cachedRaw = raw;
                cachedTemplate = parseLocal(context, raw);
            }
        } catch (Exception e) {
            Diagnostics.log("Library local playlists save failed: "
                    + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- history

    public static List<VideoItem> history(Context context) {
        return History.list(context);
    }

    /**
     * Clears watch history. History has no clear of its own yet, so this
     * empties its prefs file directly; replace with History.clear() when
     * that lands (see HOOKS-library.md).
     */
    public static void clearHistory(Context context) {
        context.getSharedPreferences("lite_history", Context.MODE_PRIVATE)
                .edit().clear().apply();
    }

    /**
     * Removes one history entry by dropping its raw line, so every other
     * field History stores (continue-watching progress included) is kept
     * byte for byte whatever the line format grows into.
     */
    public static void removeHistoryItem(Context context, String videoId) {
        SharedPreferences prefs = context.getSharedPreferences(
                "lite_history", Context.MODE_PRIVATE);
        String raw = prefs.getString("entries", "");
        if (raw == null || raw.isEmpty() || videoId == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\n")) {
            if (line.isEmpty() || line.startsWith(videoId + "\t")) {
                continue;
            }
            sb.append(line).append('\n');
        }
        prefs.edit().putString("entries", sb.toString()).apply();
    }

    // ------------------------------------------------------- server playlists

    /**
     * The account's playlists (FEplaylist_aggregation). Guest answers an
     * empty list without touching the network. The account's Watch Later
     * and Liked entries are always present when signed in, even when the
     * aggregation page omits them, so both stay reachable.
     */
    public static void fetchServerPlaylists(final Context context,
                                            final Callback<List<Playlist>> cb) {
        final Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            deliver(cb, new ArrayList<Playlist>());
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = sessionBody(auth);
                    body.put("browseId", "FEplaylist_aggregation");
                    JSONObject root = postSession(auth, "browse", body);
                    List<Playlist> playlists = new ArrayList<Playlist>();
                    Set<String> seen = new HashSet<String>();
                    harvestPlaylists(root, playlists, seen, 0);
                    ensureServerEntry(playlists, seen, SERVER_WATCH_LATER,
                            "Watch Later");
                    ensureServerEntry(playlists, seen, SERVER_LIKED,
                            "Liked videos");
                    deliver(cb, playlists);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static void ensureServerEntry(List<Playlist> playlists, Set<String> seen,
                                          String id, String name) {
        if (seen.add(id)) {
            Playlist playlist = new Playlist(id, name);
            playlist.server = true;
            playlists.add(0, playlist);
        }
    }

    /** One page of a server playlist's videos (browse VL&lt;id&gt;). */
    public static void fetchServerPlaylist(final Context context,
                                           final String playlistId,
                                           final String continuation,
                                           final Callback<ServerPlaylistPage> cb) {
        final Auth auth = Auth.get(context);
        // Public playlists (channel/search) open as guest with a plain
        // WEB browse; only the account lists WL/LL need sign-in.
        String bareId = stripVl(playlistId);
        if (!auth.signedIn()
                && (SERVER_WATCH_LATER.equals(bareId)
                || SERVER_LIKED.equals(bareId))) {
            deliverError(cb, new IOException("Sign in to see your account playlists."));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = sessionBody(auth);
                    if (continuation != null) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", "VL" + stripVl(playlistId));
                    }
                    JSONObject root = postSession(auth, "browse", body);
                    ServerPlaylistPage page = new ServerPlaylistPage();
                    page.title = playlistTitle(root);
                    page.totalCount = playlistTotalCount(root, 0);
                    Set<String> seen = new HashSet<String>();
                    harvestEntries(root, page, seen, 0);
                    deliver(cb, page);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Adds a video to a server playlist, Watch Later (WL) included. */
    public static void addToServerPlaylist(final Context context,
                                           final String playlistId,
                                           final String videoId,
                                           final Callback<Boolean> cb) {
        editServerPlaylist(context, playlistId, "ACTION_ADD_VIDEO",
                "addedVideoId", videoId, null, cb);
    }

    /**
     * Removes a video from a server playlist. The edit needs the row's
     * setVideoId; when the fetched shape did not carry one this answers
     * an honest error instead of guessing.
     */
    public static void removeFromServerPlaylist(final Context context,
                                                final String playlistId,
                                                final String videoId,
                                                final String setVideoId,
                                                final Callback<Boolean> cb) {
        if (setVideoId == null || setVideoId.isEmpty()) {
            deliverError(cb, new IOException(
                    "This video cannot be removed from here yet."));
            return;
        }
        editServerPlaylist(context, playlistId, "ACTION_REMOVE_VIDEO",
                "removedVideoId", videoId, setVideoId, cb);
    }

    /** Creates a server playlist; result is the new playlist id. */
    public static void createServerPlaylist(
            final Context context, final String title,
            final String privacy, final String firstVideoId,
            final Callback<String> cb) {
        final Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            deliverError(cb, new IOException("Sign in first."));
            return;
        }
        if (title == null || title.trim().isEmpty()) {
            deliverError(cb, new IOException("Playlist name is empty."));
            return;
        }
        final String privacyStatus = validPrivacy(privacy);
        if (privacyStatus == null) {
            deliverError(cb, new IOException(
                    "Privacy must be PUBLIC, PRIVATE or UNLISTED."));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = sessionBody(auth);
                    body.put("title", cleanName(title, "Untitled playlist"));
                    body.put("privacyStatus", privacyStatus);
                    if (firstVideoId != null && firstVideoId.length() == 11) {
                        body.put("videoIds",
                                new JSONArray().put(firstVideoId));
                    }
                    JSONObject root = postSession(auth,
                            "playlist/create", body);
                    String id = findPlaylistId(root, 0);
                    if (id == null || id.isEmpty()) {
                        throw new IOException(
                                "Server did not return a playlist id.");
                    }
                    deliver(cb, stripVl(id));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    public static void renameServerPlaylist(
            Context context, String playlistId, String newName,
            Callback<Boolean> cb) {
        if (newName == null || newName.trim().isEmpty()) {
            deliverError(cb, new IOException("Playlist name is empty."));
            return;
        }
        try {
            JSONObject action = new JSONObject();
            action.put("action", "ACTION_SET_PLAYLIST_NAME");
            action.put("playlistName",
                    cleanName(newName, "Untitled playlist"));
            editServerActions(context, playlistId,
                    new JSONArray().put(action), cb);
        } catch (Exception e) {
            deliverError(cb, e);
        }
    }

    /** privacy: PUBLIC, PRIVATE or UNLISTED. */
    public static void setServerPlaylistPrivacy(
            Context context, String playlistId, String privacy,
            Callback<Boolean> cb) {
        String value = validPrivacy(privacy);
        if (value == null) {
            deliverError(cb, new IOException(
                    "Privacy must be PUBLIC, PRIVATE or UNLISTED."));
            return;
        }
        try {
            JSONObject action = new JSONObject();
            action.put("action", "ACTION_SET_PLAYLIST_PRIVACY");
            action.put("playlistPrivacy", value);
            editServerActions(context, playlistId,
                    new JSONArray().put(action), cb);
        } catch (Exception e) {
            deliverError(cb, e);
        }
    }

    public static void deleteServerPlaylist(
            final Context context, final String playlistId,
            final Callback<Boolean> cb) {
        final Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            deliverError(cb, new IOException("Sign in first."));
            return;
        }
        String bare = stripVl(playlistId);
        if (SERVER_WATCH_LATER.equals(bare) || SERVER_LIKED.equals(bare)) {
            deliverError(cb, new IOException(
                    "Watch Later and Liked cannot be deleted."));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = sessionBody(auth);
                    body.put("playlistId", stripVl(playlistId));
                    JSONObject root = postSession(auth,
                            "playlist/delete", body);
                    checkEditStatus(root);
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Reorder: move movedSetVideoId to just after
     * predecessorSetVideoId (null predecessor moves it to the top via
     * ACTION_MOVE_VIDEO_BEFORE when successorSetVideoId is given).
     */
    public static void moveServerVideo(
            Context context, String playlistId, String movedSetVideoId,
            String predecessorSetVideoId, String successorSetVideoId,
            Callback<Boolean> cb) {
        if (movedSetVideoId == null || movedSetVideoId.isEmpty()) {
            deliverError(cb, new IOException(
                    "This video cannot be moved from here yet."));
            return;
        }
        try {
            JSONObject action = new JSONObject();
            if (predecessorSetVideoId != null
                    && !predecessorSetVideoId.isEmpty()) {
                action.put("action", "ACTION_MOVE_VIDEO_AFTER");
                action.put("movedSetVideoId", movedSetVideoId);
                action.put("setVideoIdPredecessor", predecessorSetVideoId);
            } else if (successorSetVideoId != null
                    && !successorSetVideoId.isEmpty()) {
                action.put("action", "ACTION_MOVE_VIDEO_BEFORE");
                action.put("movedSetVideoId", movedSetVideoId);
                action.put("setVideoIdSuccessor", successorSetVideoId);
            } else {
                deliverError(cb, new IOException("Nothing to move next to."));
                return;
            }
            editServerActions(context, playlistId,
                    new JSONArray().put(action), cb);
        } catch (Exception e) {
            deliverError(cb, e);
        }
    }

    private static String validPrivacy(String privacy) {
        if (privacy == null) {
            return "PRIVATE";
        }
        String value = privacy.trim().toUpperCase(java.util.Locale.US);
        return "PUBLIC".equals(value) || "PRIVATE".equals(value)
                || "UNLISTED".equals(value) ? value : null;
    }

    private static String findPlaylistId(Object node, int depth) {
        if (node == null || depth > 8) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            String id = obj.optString("playlistId");
            if (!id.isEmpty()) {
                return id;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findPlaylistId(
                            obj.opt(names.optString(i)), depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findPlaylistId(array.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void checkEditStatus(JSONObject root) throws IOException {
        String status = root.optString("status");
        if (!status.isEmpty() && !status.contains("SUCCEEDED")) {
            throw new IOException("The server refused the change ("
                    + status + ").");
        }
    }

    private static void editServerActions(
            final Context context, final String playlistId,
            final JSONArray actions, final Callback<Boolean> cb) {
        final Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            deliverError(cb, new IOException("Sign in first."));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = sessionBody(auth);
                    body.put("playlistId", stripVl(playlistId));
                    body.put("actions", actions);
                    JSONObject root = postSession(auth,
                            "browse/edit_playlist", body);
                    checkEditStatus(root);
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    Diagnostics.log("Library server edit failed: "
                            + e.getMessage());
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Watch Later remove with server sync: local row goes first, then
     * the account list. Without a setVideoId the WL page is fetched to
     * find the row; already-gone counts as success.
     */
    public static void removeFromWatchLaterSync(
            final Context context, final String videoId,
            final String setVideoId, final Callback<Boolean> cb) {
        removeVideo(context, ID_WATCH_LATER, videoId);
        if (!Auth.get(context).signedIn()) {
            deliver(cb, Boolean.TRUE);
            return;
        }
        if (setVideoId != null && !setVideoId.isEmpty()) {
            removeFromServerPlaylist(context, SERVER_WATCH_LATER,
                    videoId, setVideoId, cb);
            return;
        }
        fetchServerPlaylist(context, SERVER_WATCH_LATER, null,
                new Callback<ServerPlaylistPage>() {
                    @Override
                    public void onResult(ServerPlaylistPage page) {
                        for (PlaylistEntry entry : page.entries) {
                            if (entry.video.id.equals(videoId)
                                    && entry.setVideoId != null) {
                                removeFromServerPlaylist(context,
                                        SERVER_WATCH_LATER, videoId,
                                        entry.setVideoId, cb);
                                return;
                            }
                        }
                        deliver(cb, Boolean.TRUE);
                    }

                    @Override
                    public void onError(String message) {
                        deliverError(cb, new IOException(message));
                    }
                });
    }

    /** Watch Later add with server sync (local first, then account). */
    public static void addToWatchLaterSync(
            Context context, VideoItem item, Callback<Boolean> cb) {
        addVideo(context, ID_WATCH_LATER, item);
        if (!Auth.get(context).signedIn() || item == null) {
            deliver(cb, Boolean.TRUE);
            return;
        }
        addToServerPlaylist(context, SERVER_WATCH_LATER, item.id, cb);
    }

    private static void editServerPlaylist(final Context context,
                                           final String playlistId,
                                           final String action,
                                           final String videoField,
                                           final String videoId,
                                           final String setVideoId,
                                           final Callback<Boolean> cb) {
        final Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            deliverError(cb, new IOException("Sign in first."));
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject actionObj = new JSONObject();
                    actionObj.put("action", action);
                    actionObj.put(videoField, videoId);
                    if (setVideoId != null) {
                        actionObj.put("setVideoId", setVideoId);
                    }
                    JSONObject body = sessionBody(auth);
                    body.put("playlistId", stripVl(playlistId));
                    body.put("actions", new JSONArray().put(actionObj));
                    JSONObject root = postSession(auth, "browse/edit_playlist", body);
                    // HTTP 200 alone proves nothing: a guest-shaped edit
                    // also answers 200 and applies to nobody. When the
                    // body carries a status, it must say it succeeded.
                    String status = root.optString("status");
                    if (!status.isEmpty() && !status.contains("SUCCEEDED")) {
                        throw new IOException("The server refused the change ("
                                + status + ").");
                    }
                    Diagnostics.log("Library server edit " + action
                            + " playlist=" + stripVl(playlistId)
                            + " status=" + (status.isEmpty() ? "(none)" : status));
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    Diagnostics.log("Library server edit failed: " + e.getMessage());
                    deliverError(cb, e);
                }
            }
        });
    }

    private static String stripVl(String playlistId) {
        return playlistId != null && playlistId.startsWith("VL")
                ? playlistId.substring(2) : playlistId;
    }

    // ------------------------------------------------------------ harvesting

    private static void harvestPlaylists(Object node, List<Playlist> out,
                                         Set<String> seen, int depth) {
        if (node == null || depth > 18 || out.size() >= 100) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            Playlist playlist = null;
            if (obj.has("playlistRenderer")) {
                playlist = fromPlaylistRenderer(obj.optJSONObject("playlistRenderer"));
            } else if (obj.has("gridPlaylistRenderer")) {
                playlist = fromPlaylistRenderer(
                        obj.optJSONObject("gridPlaylistRenderer"));
            } else if (obj.has("lockupViewModel")) {
                playlist = fromPlaylistLockup(obj.optJSONObject("lockupViewModel"));
            }
            if (playlist != null && seen.add(playlist.id)) {
                out.add(playlist);
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestPlaylists(obj.opt(names.optString(i)), out, seen, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                harvestPlaylists(array.opt(i), out, seen, depth + 1);
            }
        }
    }

    private static Playlist fromPlaylistRenderer(JSONObject renderer) {
        if (renderer == null) {
            return null;
        }
        String id = stripVl(renderer.optString("playlistId"));
        String title = text(renderer.optJSONObject("title"));
        if (id == null || id.isEmpty() || title.isEmpty()) {
            return null;
        }
        Playlist playlist = new Playlist(id, title);
        playlist.server = true;
        String count = renderer.optString("videoCount");
        if (count.isEmpty()) {
            count = leadingCount(text(renderer.optJSONObject("videoCountText")));
        }
        if (count.isEmpty()) {
            count = leadingCount(text(renderer.optJSONObject("videoCountShortText")));
        }
        playlist.videoCount = parseCount(count);
        playlist.thumbnailUrl = firstThumbUrl(renderer.optJSONObject("thumbnail"));
        return playlist;
    }

    private static Playlist fromPlaylistLockup(JSONObject lockup) {
        if (lockup == null) {
            return null;
        }
        String type = lockup.optString("contentType");
        String id = stripVl(lockup.optString("contentId"));
        boolean isPlaylist = type.contains("PLAYLIST") || type.contains("PODCAST")
                || type.contains("ALBUM") || type.contains("COURSE")
                || (type.isEmpty() && id != null && id.startsWith("PL")
                && id.length() > 11);
        if (!isPlaylist || id == null || id.isEmpty()) {
            return null;
        }
        String title = lockupTitle(lockup);
        if (title.isEmpty()) {
            return null;
        }
        Playlist playlist = new Playlist(id, title);
        playlist.server = true;
        for (String part : lockupMetaParts(lockup)) {
            if (part.toLowerCase().contains("video")
                    || part.toLowerCase().contains("song")) {
                playlist.videoCount = parseCount(leadingCount(part));
                break;
            }
        }
        playlist.thumbnailUrl = lockupThumbUrl(lockup);
        return playlist;
    }

    private static void harvestEntries(Object node, ServerPlaylistPage page,
                                       Set<String> seen, int depth) {
        if (node == null || depth > 20 || page.entries.size() >= MAX_SERVER_ROWS) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("playlistVideoRenderer")) {
                JSONObject renderer = obj.optJSONObject("playlistVideoRenderer");
                VideoItem item = fromPlaylistVideoRenderer(renderer);
                if (item != null && seen.add(item.id + "|" + page.entries.size())) {
                    String setVideoId = renderer == null
                            ? null : renderer.optString("setVideoId");
                    page.entries.add(new PlaylistEntry(item,
                            setVideoId == null || setVideoId.isEmpty()
                                    ? null : setVideoId));
                }
            } else if (obj.has("lockupViewModel")) {
                JSONObject lockup = obj.optJSONObject("lockupViewModel");
                VideoItem item = fromVideoLockup(lockup);
                if (item != null && seen.add(item.id + "|" + page.entries.size())) {
                    page.entries.add(new PlaylistEntry(item, null));
                }
            }
            if (page.continuation == null) {
                page.continuation = continuationToken(obj);
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestEntries(obj.opt(names.optString(i)), page, seen, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                harvestEntries(array.opt(i), page, seen, depth + 1);
            }
        }
    }

    private static VideoItem fromPlaylistVideoRenderer(JSONObject renderer) {
        if (renderer == null) {
            return null;
        }
        String id = renderer.optString("videoId");
        if (id.length() != 11) {
            return null;
        }
        String channel = text(renderer.optJSONObject("shortBylineText"));
        if (channel.isEmpty()) {
            channel = text(renderer.optJSONObject("longBylineText"));
        }
        VideoItem item = new VideoItem(id, text(renderer.optJSONObject("title")),
                channel, text(renderer.optJSONObject("videoInfo")),
                text(renderer.optJSONObject("lengthText")));
        String browseId = findBrowseId(renderer.optJSONObject("shortBylineText"), 0);
        if (browseId != null) {
            item.channelId = browseId;
        }
        return item;
    }

    private static VideoItem fromVideoLockup(JSONObject lockup) {
        if (lockup == null) {
            return null;
        }
        String type = lockup.optString("contentType");
        if (!type.isEmpty() && !type.contains("VIDEO")) {
            return null;
        }
        String id = lockup.optString("contentId");
        if (id.length() != 11) {
            return null;
        }
        List<String> parts = lockupMetaParts(lockup);
        String channel = parts.isEmpty() ? "" : parts.get(0);
        StringBuilder meta = new StringBuilder();
        for (int i = 1; i < parts.size(); i++) {
            if (meta.length() > 0) {
                meta.append(" - ");
            }
            meta.append(parts.get(i));
        }
        VideoItem item = new VideoItem(id, lockupTitle(lockup), channel,
                meta.toString(), lockupDuration(lockup));
        String browseId = findBrowseId(lockup, 0);
        if (browseId != null) {
            item.channelId = browseId;
        }
        return item;
    }

    private static String playlistTitle(JSONObject root) {
        JSONObject metadata = root.optJSONObject("metadata");
        JSONObject renderer = metadata == null ? null
                : metadata.optJSONObject("playlistMetadataRenderer");
        if (renderer != null && !renderer.optString("title").isEmpty()) {
            return renderer.optString("title");
        }
        JSONObject header = root.optJSONObject("header");
        JSONObject pageHeader = header == null ? null
                : header.optJSONObject("pageHeaderRenderer");
        return pageHeader == null ? "" : pageHeader.optString("pageTitle");
    }

    /** Total video count from sidebar/header stats, or -1. */
    private static int playlistTotalCount(Object node, int depth) {
        if (node == null || depth > 14) {
            return -1;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            for (String key : new String[]{"numVideos", "totalVideos",
                    "videoCount"}) {
                Object value = obj.opt(key);
                if (value instanceof Number) {
                    return ((Number) value).intValue();
                }
                if (value instanceof String) {
                    int parsed = parseCount(leadingCount((String) value));
                    if (parsed >= 0) {
                        return parsed;
                    }
                }
            }
            JSONObject sidebar = obj.optJSONObject(
                    "playlistSidebarPrimaryInfoRenderer");
            if (sidebar != null) {
                JSONArray stats = sidebar.optJSONArray("stats");
                if (stats != null) {
                    for (int i = 0; i < stats.length(); i++) {
                        String text = text(stats.optJSONObject(i));
                        if (text.toLowerCase(java.util.Locale.US)
                                .contains("video")) {
                            int parsed = parseCount(leadingCount(text));
                            if (parsed >= 0) {
                                return parsed;
                            }
                        }
                    }
                }
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    int found = playlistTotalCount(
                            obj.opt(names.optString(i)), depth + 1);
                    if (found >= 0) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                int found = playlistTotalCount(array.opt(i), depth + 1);
                if (found >= 0) {
                    return found;
                }
            }
        }
        return -1;
    }

    private static String continuationToken(JSONObject obj) {
        JSONObject viewModel = obj.optJSONObject("continuationItemViewModel");
        if (viewModel != null) {
            JSONObject command = viewModel.optJSONObject("continuationCommand");
            JSONObject inner = command == null ? null
                    : command.optJSONObject("innertubeCommand");
            JSONObject cont = inner == null ? null
                    : inner.optJSONObject("continuationCommand");
            String token = cont == null ? "" : cont.optString("token");
            if (!token.isEmpty()) {
                return token;
            }
        }
        JSONObject renderer = obj.optJSONObject("continuationItemRenderer");
        if (renderer != null) {
            JSONObject endpoint = renderer.optJSONObject("continuationEndpoint");
            JSONObject cont = endpoint == null ? null
                    : endpoint.optJSONObject("continuationCommand");
            String token = cont == null ? "" : cont.optString("token");
            if (!token.isEmpty()) {
                return token;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ text shapes

    /** InnerTube text node: {"simpleText": ...} or {"runs": [{"text": ...}]}. */
    private static String text(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = node.optString("simpleText");
        if (!simple.isEmpty()) {
            return simple.trim();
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

    private static String lockupTitle(JSONObject lockup) {
        JSONObject metadata = lockup.optJSONObject("metadata");
        JSONObject metaVm = metadata == null ? null
                : metadata.optJSONObject("lockupMetadataViewModel");
        JSONObject title = metaVm == null ? null : metaVm.optJSONObject("title");
        if (title == null) {
            return "";
        }
        String content = title.optString("content");
        if (!content.isEmpty()) {
            return content.trim();
        }
        JSONObject dynamic = title.optJSONObject("dynamicTextViewModel");
        JSONObject dynamicText = dynamic == null ? null : dynamic.optJSONObject("text");
        return dynamicText == null ? "" : dynamicText.optString("content").trim();
    }

    private static List<String> lockupMetaParts(JSONObject lockup) {
        List<String> parts = new ArrayList<String>();
        JSONObject metadata = lockup.optJSONObject("metadata");
        JSONObject metaVm = metadata == null ? null
                : metadata.optJSONObject("lockupMetadataViewModel");
        JSONObject rowsHolder = metaVm == null ? null : metaVm.optJSONObject("metadata");
        JSONObject contentMeta = rowsHolder == null ? null
                : rowsHolder.optJSONObject("contentMetadataViewModel");
        JSONArray rows = contentMeta == null ? null
                : contentMeta.optJSONArray("metadataRows");
        if (rows == null) {
            return parts;
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            JSONArray rowParts = row == null ? null : row.optJSONArray("metadataParts");
            if (rowParts == null) {
                continue;
            }
            StringBuilder line = new StringBuilder();
            for (int j = 0; j < rowParts.length(); j++) {
                JSONObject part = rowParts.optJSONObject(j);
                JSONObject textObj = part == null ? null : part.optJSONObject("text");
                String value = textObj == null ? "" : textObj.optString("content").trim();
                if (!value.isEmpty()) {
                    if (line.length() > 0) {
                        line.append(" - ");
                    }
                    line.append(value);
                }
            }
            if (line.length() > 0) {
                parts.add(line.toString());
            }
        }
        return parts;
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
                String value = vm == null ? "" : vm.optString("text");
                if (value.matches("[0-9]+:[0-9]{2}(:[0-9]{2})?")) {
                    return value;
                }
            }
        }
        return "";
    }

    private static String lockupThumbUrl(JSONObject lockup) {
        JSONObject image = lockup.optJSONObject("contentImage");
        if (image == null) {
            return "";
        }
        JSONObject thumb = image.optJSONObject("thumbnailViewModel");
        if (thumb == null) {
            JSONObject collection = image.optJSONObject("collectionThumbnailViewModel");
            JSONObject primary = collection == null ? null
                    : collection.optJSONObject("primaryThumbnail");
            thumb = primary == null ? null : primary.optJSONObject("thumbnailViewModel");
        }
        return thumb == null ? "" : firstThumbUrl(thumb.optJSONObject("image"));
    }

    private static String firstThumbUrl(JSONObject holder) {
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
        JSONObject last = thumbs.optJSONObject(thumbs.length() - 1);
        return last == null ? "" : last.optString("url");
    }

    private static String findBrowseId(Object node, int depth) {
        if (node == null || depth > 8) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject endpoint = obj.optJSONObject("browseEndpoint");
            if (endpoint != null) {
                String browseId = endpoint.optString("browseId");
                if (browseId.startsWith("UC")) {
                    return browseId;
                }
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findBrowseId(obj.opt(names.optString(i)), depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findBrowseId(array.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String leadingCount(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
        }
        return digits.toString();
    }

    private static int parseCount(String value) {
        try {
            return value == null || value.isEmpty() ? -1 : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------ session HTTP

    /**
     * Session-shaped body, mirroring InnerTube's authed browse: cookie
     * sessions speak WEB, TV-code (OAuth) sessions speak TV, because the
     * OAuth token belongs to the TV client and a WEB context rejects it.
     */
    private static JSONObject sessionBody(Auth auth) throws Exception {
        JSONObject client = new JSONObject();
        if (auth.oauthSession()) {
            client.put("clientName", "TVHTML5");
            client.put("clientVersion", TV_VERSION);
            client.put("hl", "en");
            client.put("gl", "IN");
            client.put("utcOffsetMinutes", 0);
            client.put("clientScreen", "WATCH");
            client.put("userAgent", TV_UA);
        } else {
            client.put("clientName", "WEB");
            client.put("clientVersion", WEB_VERSION);
            client.put("hl", "en");
            client.put("gl", "IN");
            client.put("utcOffsetMinutes", 330);
        }
        JSONObject context = new JSONObject();
        context.put("client", client);
        JSONObject body = new JSONObject();
        body.put("context", context);
        return body;
    }

    private static JSONObject postSession(Auth auth, String path, JSONObject body)
            throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        if (auth.oauthSession()) {
            headers.put("User-Agent", TV_UA);
            headers.put("X-YouTube-Client-Name", "7");
            headers.put("X-YouTube-Client-Version", TV_VERSION);
            headers.put("Referer", "https://www.youtube.com/tv");
        } else {
            headers.put("User-Agent", WEB_UA);
            headers.put("X-YouTube-Client-Name", "1");
            headers.put("X-YouTube-Client-Version", WEB_VERSION);
        }
        headers.put("Origin", "https://www.youtube.com");
        headers.putAll(auth.authHeaders("https://www.youtube.com"));
        String text = Http.postJson(API + path + "?prettyPrint=false",
                body.toString(), headers);
        return new JSONObject(text);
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
