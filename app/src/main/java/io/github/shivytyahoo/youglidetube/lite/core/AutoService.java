package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.service.media.MediaBrowserService;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.shivytyahoo.youglidetube.lite.PlaybackService;
import io.github.shivytyahoo.youglidetube.lite.WatchActivity;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Android Auto / Automotive media browse service, hand-written on the
 * framework android.service.media.MediaBrowserService + MediaSession.
 * No androidx media library is needed for this surface: browse tree,
 * search, voice "play X", and transport controls are all framework
 * APIs since API 21/26, and Lite's minSdk is 26. What androidx would
 * add (MediaLibraryService extras, playback resumption plumbing) is
 * not required for a working car browse-and-play experience.
 *
 * Browse tree: Home / Subscriptions / Library (queue + history) /
 * Categories / Search (recent queries, each opening its results).
 * Playing an item opens the watch screen, which owns the player; when
 * a player already exists, transport commands delegate straight to
 * PlaybackService's holder and controller, so pause/next/seek work
 * from the car without touching the phone UI.
 *
 * Honest limits, by platform design: this is a media app, so while
 * driving the car shows the browse list and now-playing audio controls
 * only -- no video surface, and list depth/rows are capped by the
 * host. Video itself plays on the phone (or parked, via the phone
 * screen). There is deliberately no navigation-category masquerade:
 * that route is ruled out for this project.
 *
 * The service must be declared exported with the
 * android.media.browse.MediaBrowserService intent-filter plus the
 * com.google.android.gms.car.application meta-data pointing at
 * res/xml/automotive_app_desc.xml; see HOOKS-search-auto.md. R8 also
 * needs a keep rule for this class name.
 */
public final class AutoService extends MediaBrowserService {

    private static final String ROOT = "root";
    private static final String NODE_HOME = "home";
    private static final String NODE_SUBS = "subscriptions";
    private static final String NODE_LIBRARY = "library";
    private static final String NODE_CATEGORIES = "categories";
    private static final String NODE_SEARCH = "search";
    private static final String NODE_PLAYLISTS = "playlists";
    private static final String NODE_DOWNLOADS = "downloads";
    private static final String NODE_SIGNIN = "signin";
    private static final String PREFIX_CATEGORY = "category:";
    private static final String PREFIX_QUERY = "query:";
    private static final String PREFIX_VIDEO = "video:";
    private static final String PREFIX_PLAYLIST = "playlist:";
    private static final String PREFIX_DOWNLOAD = "download:";

    /**
     * Exact car-host packages allowed to browse; anything else gets
     * no root. Prefix matching would let any app that names itself
     * com.google.android.car.* read the user's library titles.
     */
    private static final String[] ALLOWED_PACKAGES = {
            "com.google.android.projection.gearhead", // Android Auto
            "com.google.android.apps.automotive.templates.host",
            "com.android.car.media",                  // Automotive OS host
            "com.google.android.car.media",
            "com.android.car",                        // AAOS system host
    };

    private MediaSession session;
    private static volatile AutoService instance;
    private final android.os.Handler handler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private String lastMetadataVideoId = "";
    private final Map<String, DownloadsStore.Entry> knownDownloads =
            new HashMap<String, DownloadsStore.Entry>();

    private final Runnable stateTick = new Runnable() {
        @Override
        public void run() {
            if (PlaybackService.player != null) {
                syncMetadata();
                refreshState();
            }
            handler.postDelayed(this, 5000);
        }
    };

    /**
     * PlaybackService hook: call on every play/pause/track change so
     * the car session never shows stale state. Safe when no car is
     * connected (no instance = no-op).
     */
    public static void refreshSessionState() {
        AutoService service = instance;
        if (service != null) {
            service.handler.post(new Runnable() {
                @Override
                public void run() {
                    AutoService current = instance;
                    if (current != null) {
                        current.syncMetadata();
                        current.refreshState();
                    }
                }
            });
        }
    }

    private void syncMetadata() {
        String videoId = PlaybackService.playerVideoId;
        if (videoId == null || videoId.equals(lastMetadataVideoId)) {
            return;
        }
        lastMetadataVideoId = videoId;
        VideoItem item = new VideoItem(videoId,
                PlaybackService.currentTitle(),
                PlaybackService.currentChannel(), "", "");
        remember(item);
        updateMetadata(item);
    }
    /** Last items handed to the car, for play-by-id metadata. */
    private final Map<String, VideoItem> known =
            new HashMap<String, VideoItem>();

    @Override
    public void onCreate() {
        super.onCreate();
        Diagnostics.install(this);
        session = new MediaSession(this, "YouGlideTubeLiteAuto");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (PlaybackService.player != null) {
                    PlaybackService.player.play();
                    refreshState();
                } else {
                    VideoItem resume = QueueStore.peek(AutoService.this);
                    if (resume == null) {
                        List<VideoItem> history =
                                History.list(AutoService.this);
                        resume = history.isEmpty() ? null : history.get(0);
                    }
                    if (resume != null) {
                        playItem(resume);
                    }
                }
            }

            @Override
            public void onPause() {
                if (PlaybackService.player != null) {
                    PlaybackService.player.pause();
                    refreshState();
                }
            }

            @Override
            public void onStop() {
                if (PlaybackService.controller != null) {
                    PlaybackService.controller.stopPressed();
                } else if (PlaybackService.player != null) {
                    PlaybackService.player.pause();
                }
                refreshState();
            }

            @Override
            public void onSkipToNext() {
                if (PlaybackService.controller != null) {
                    PlaybackService.controller.nextPressed();
                } else {
                    VideoItem next = QueueStore.next(AutoService.this);
                    if (next != null) {
                        playItem(next);
                    }
                }
            }

            @Override
            public void onSkipToPrevious() {
                if (PlaybackService.controller != null) {
                    PlaybackService.controller.previousPressed();
                } else if (PlaybackService.player != null) {
                    PlaybackService.player.seekTo(0);
                }
            }

            @Override
            public void onSeekTo(long pos) {
                if (PlaybackService.player != null) {
                    PlaybackService.player.seekTo(pos);
                    refreshState();
                }
            }

            @Override
            public void onPlayFromMediaId(String mediaId, Bundle extras) {
                if (mediaId != null && mediaId.startsWith(PREFIX_DOWNLOAD)) {
                    playDownload(mediaId.substring(
                            PREFIX_DOWNLOAD.length()));
                    return;
                }
                if (NODE_SIGNIN.equals(mediaId)
                        || "signin:open".equals(mediaId)) {
                    openSignIn();
                    return;
                }
                VideoItem item = itemForMediaId(mediaId);
                if (item != null) {
                    playItem(item);
                }
            }

            @Override
            public void onPlayFromSearch(String query, Bundle extras) {
                if (query == null || query.trim().isEmpty()) {
                    onPlay();
                    return;
                }
                SearchApi.Filter filter = new SearchApi.Filter();
                filter.type = SearchApi.TYPE_VIDEO;
                SearchApi.search(query, filter, null,
                        new InnerTube.Callback<SearchApi.Result>() {
                            @Override
                            public void onResult(SearchApi.Result result) {
                                if (!result.page.videos.isEmpty()) {
                                    playItem(result.page.videos.get(0));
                                }
                            }

                            @Override
                            public void onError(String message) {
                                Diagnostics.log("Auto voice search failed: "
                                        + message);
                            }
                        });
            }
        });
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        instance = this;
        refreshState();
        handler.postDelayed(stateTick, 5000);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (instance == this) {
            instance = null;
        }
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        super.onDestroy();
    }

    // --------------------------------------------------------------- browse

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid,
                                 Bundle rootHints) {
        if (clientUid != Process.myUid()
                && !allowedClient(clientPackageName)) {
            // Library titles are the user's business; only car hosts
            // (and we ourselves) may browse them.
            Diagnostics.log("Auto browse refused for " + clientPackageName);
            return null;
        }
        Bundle extras = new Bundle();
        // Content-style hints the car host reads (support-library keys,
        // plain strings on the framework service): grid for browsable
        // rows, list for playable rows.
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2);
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1);
        return new BrowserRoot(ROOT, extras);
    }

    private boolean allowedClient(String packageName) {
        if (packageName == null) {
            return false;
        }
        if (packageName.equals(getPackageName())) {
            return true;
        }
        for (String allowed : ALLOWED_PACKAGES) {
            if (packageName.equals(allowed)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onLoadChildren(String parentId,
                               final Result<List<MediaBrowser.MediaItem>> result) {
        if (ROOT.equals(parentId)) {
            List<MediaBrowser.MediaItem> roots =
                    new ArrayList<MediaBrowser.MediaItem>();
            roots.add(browsable(NODE_HOME, "Home", "Videos for you"));
            roots.add(browsable(NODE_SUBS, "Subscriptions",
                    "Latest from your channels"));
            roots.add(browsable(NODE_LIBRARY, "Library",
                    "Queue and watch history"));
            roots.add(browsable(NODE_CATEGORIES, "Categories",
                    "Music, News, Sports and more"));
            roots.add(browsable(NODE_SEARCH, "Search", "Recent searches"));
            if (!Auth.get(this).signedIn()) {
                roots.add(browsable(NODE_SIGNIN, "Sign in",
                        "Sign in on your phone for subscriptions"));
            }
            result.sendResult(roots);
            return;
        }
        if (NODE_CATEGORIES.equals(parentId)) {
            List<MediaBrowser.MediaItem> items =
                    new ArrayList<MediaBrowser.MediaItem>();
            for (SearchApi.Category category : SearchApi.CATEGORIES) {
                items.add(browsable(PREFIX_CATEGORY + category.label,
                        category.label, ""));
            }
            result.sendResult(items);
            return;
        }
        if (NODE_SEARCH.equals(parentId)) {
            List<MediaBrowser.MediaItem> items =
                    new ArrayList<MediaBrowser.MediaItem>();
            for (String query : SearchApi.queryHistory(this)) {
                items.add(browsable(PREFIX_QUERY + query, query, "Search"));
            }
            result.sendResult(items);
            return;
        }
        if (NODE_SIGNIN.equals(parentId)) {
            List<MediaBrowser.MediaItem> items =
                    new ArrayList<MediaBrowser.MediaItem>();
            MediaDescription description = new MediaDescription.Builder()
                    .setMediaId("signin:open")
                    .setTitle("Sign in on your phone")
                    .setSubtitle("Opens Lite sign-in when parked")
                    .build();
            items.add(new MediaBrowser.MediaItem(description,
                    MediaBrowser.MediaItem.FLAG_PLAYABLE));
            result.sendResult(items);
            return;
        }
        if (NODE_PLAYLISTS.equals(parentId)) {
            loadPlaylists(result);
            return;
        }
        if (NODE_DOWNLOADS.equals(parentId)) {
            loadDownloads(result);
            return;
        }
        if (parentId.startsWith(PREFIX_PLAYLIST)) {
            loadPlaylist(parentId.substring(PREFIX_PLAYLIST.length()),
                    result);
            return;
        }
        if (NODE_LIBRARY.equals(parentId)) {
            List<VideoItem> videos = new ArrayList<VideoItem>();
            Set<String> seen = new HashSet<String>();
            for (VideoItem item : QueueStore.list(this)) {
                if (seen.add(item.id)) {
                    videos.add(item);
                }
            }
            for (VideoItem item : History.list(this)) {
                if (seen.add(item.id)) {
                    videos.add(item);
                }
            }
            List<MediaBrowser.MediaItem> items = playableItems(videos);
            items.add(0, browsable(NODE_PLAYLISTS, "Playlists",
                    "Your local and account playlists"));
            items.add(1, browsable(NODE_DOWNLOADS, "Downloads",
                    "Offline files on this device"));
            result.sendResult(items);
            return;
        }
        // Everything below is a network page: detach and answer async.
        result.detach();
        InnerTube.Callback<Page> pageCallback = new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                result.sendResult(playableItems(page.videos));
            }

            @Override
            public void onError(String message) {
                Diagnostics.log("Auto browse failed: " + message);
                result.sendResult(new ArrayList<MediaBrowser.MediaItem>());
            }
        };
        if (NODE_HOME.equals(parentId)) {
            InnerTube.home(History.ids(this), pageCallback);
        } else if (NODE_SUBS.equals(parentId)) {
            // Guest: the subscriptions request errors and the node is
            // simply empty in the car; sign-in stays a phone action.
            InnerTube.subscriptions(pageCallback);
        } else if (parentId.startsWith(PREFIX_CATEGORY)) {
            String label = parentId.substring(PREFIX_CATEGORY.length());
            SearchApi.Category found = null;
            for (SearchApi.Category category : SearchApi.CATEGORIES) {
                if (category.label.equals(label)) {
                    found = category;
                    break;
                }
            }
            if (found == null) {
                result.sendResult(new ArrayList<MediaBrowser.MediaItem>());
                return;
            }
            SearchApi.category(found, null, resultCallback(result));
        } else if (parentId.startsWith(PREFIX_QUERY)) {
            String query = parentId.substring(PREFIX_QUERY.length());
            SearchApi.Filter filter = new SearchApi.Filter();
            filter.type = SearchApi.TYPE_VIDEO;
            SearchApi.search(query, filter, null, resultCallback(result));
        } else {
            result.sendResult(new ArrayList<MediaBrowser.MediaItem>());
        }
    }

    @Override
    public void onLoadItem(String itemId,
                           Result<MediaBrowser.MediaItem> result) {
        VideoItem item = itemForMediaId(itemId);
        if (item == null) {
            result.sendResult(null);
            return;
        }
        List<VideoItem> single = new ArrayList<VideoItem>();
        single.add(item);
        List<MediaBrowser.MediaItem> items = playableItems(single);
        result.sendResult(items.isEmpty() ? null : items.get(0));
    }

    // NOTE: there is no onSearch here. The framework MediaBrowserService
    // has no search callback at all (verified against android.jar); the
    // in-browse text-search box is the one piece that truly needs
    // androidx MediaBrowserServiceCompat. Voice search still works via
    // MediaSession.Callback.onPlayFromSearch, and the Search browse
    // node lists recent queries as a framework-only workaround.

    private InnerTube.Callback<SearchApi.Result> resultCallback(
            final Result<List<MediaBrowser.MediaItem>> result) {
        return new InnerTube.Callback<SearchApi.Result>() {
            @Override
            public void onResult(SearchApi.Result searchResult) {
                result.sendResult(playableItems(searchResult.page.videos));
            }

            @Override
            public void onError(String message) {
                Diagnostics.log("Auto search failed: " + message);
                result.sendResult(new ArrayList<MediaBrowser.MediaItem>());
            }
        };
    }

    private void loadPlaylists(
            final Result<List<MediaBrowser.MediaItem>> result) {
        final List<MediaBrowser.MediaItem> items =
                new ArrayList<MediaBrowser.MediaItem>();
        for (LibraryStore.Playlist playlist
                : LibraryStore.localPlaylists(this)) {
            items.add(browsable(PREFIX_PLAYLIST + playlist.id,
                    playlist.name,
                    playlist.videoCount >= 0
                            ? playlist.videoCount + " videos" : ""));
        }
        if (!Auth.get(this).signedIn()) {
            result.sendResult(items);
            return;
        }
        result.detach();
        LibraryStore.fetchServerPlaylists(this,
                new LibraryStore.Callback<List<LibraryStore.Playlist>>() {
                    @Override
                    public void onResult(List<LibraryStore.Playlist> server) {
                        for (LibraryStore.Playlist playlist : server) {
                            items.add(browsable(
                                    PREFIX_PLAYLIST + playlist.id,
                                    playlist.name,
                                    playlist.videoCount >= 0
                                            ? playlist.videoCount + " videos"
                                            : "Account playlist"));
                        }
                        result.sendResult(items);
                    }

                    @Override
                    public void onError(String message) {
                        result.sendResult(items);
                    }
                });
    }

    private void loadPlaylist(
            String playlistId,
            final Result<List<MediaBrowser.MediaItem>> result) {
        LibraryStore.Playlist local =
                LibraryStore.localPlaylist(this, playlistId);
        if (local != null) {
            result.sendResult(playableItems(local.videos));
            return;
        }
        result.detach();
        LibraryStore.fetchServerPlaylist(this, playlistId, null,
                new LibraryStore.Callback<LibraryStore.ServerPlaylistPage>() {
                    @Override
                    public void onResult(LibraryStore.ServerPlaylistPage page) {
                        List<VideoItem> videos = new ArrayList<VideoItem>();
                        for (LibraryStore.PlaylistEntry entry : page.entries) {
                            videos.add(entry.video);
                        }
                        result.sendResult(playableItems(videos));
                    }

                    @Override
                    public void onError(String message) {
                        Diagnostics.log("Auto playlist failed: " + message);
                        result.sendResult(
                                new ArrayList<MediaBrowser.MediaItem>());
                    }
                });
    }

    private void loadDownloads(
            final Result<List<MediaBrowser.MediaItem>> result) {
        result.detach();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<MediaBrowser.MediaItem> items =
                        new ArrayList<MediaBrowser.MediaItem>();
                try {
                    for (DownloadsStore.Entry entry
                            : DownloadsStore.list(AutoService.this)) {
                        if (!entry.exists || entry.uri.isEmpty()
                                || items.size() >= 50) {
                            continue;
                        }
                        synchronized (knownDownloads) {
                            knownDownloads.put(entry.uri, entry);
                        }
                        MediaDescription description =
                                new MediaDescription.Builder()
                                        .setMediaId(PREFIX_DOWNLOAD
                                                + entry.uri)
                                        .setTitle(entry.title)
                                        .setSubtitle(entry.metaLine())
                                        .build();
                        items.add(new MediaBrowser.MediaItem(description,
                                MediaBrowser.MediaItem.FLAG_PLAYABLE));
                    }
                } catch (Exception e) {
                    Diagnostics.log("Auto downloads failed: "
                            + e.getMessage());
                }
                result.sendResult(items);
            }
        }, "lite-auto-downloads").start();
    }

    private void playDownload(String uri) {
        DownloadsStore.Entry entry;
        synchronized (knownDownloads) {
            entry = knownDownloads.get(uri);
        }
        String title = entry == null ? "Download" : entry.title;
        if (PlaybackService.player != null) {
            PlaybackService.player.setMediaItem(
                    androidx.media3.common.MediaItem.fromUri(
                            Uri.parse(uri)));
            PlaybackService.player.prepare();
            PlaybackService.player.play();
            if (session != null) {
                session.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                        .build());
            }
            refreshState();
            return;
        }
        try {
            Intent intent = new Intent().setClassName(this,
                    "io.github.shivytyahoo.youglidetube.lite"
                            + ".DownloadsActivity")
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Diagnostics.log("Auto downloads open failed: "
                    + e.getMessage());
        }
    }

    private void openSignIn() {
        try {
            Intent intent = new Intent().setClassName(this,
                    "io.github.shivytyahoo.youglidetube.lite"
                            + ".ExtrasActivity")
                    .putExtra("mode", "account")
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Diagnostics.log("Auto sign-in open failed: " + e.getMessage());
        }
    }

    // -------------------------------------------------------------- playback

    /**
     * Plays one video: same video already loaded just resumes; a new
     * one opens the watch screen (it owns extraction, quality lock and
     * the player). A tap-to-play notification rides along because a
     * background activity start can be silently blocked on newer
     * Android when the car request is not treated as user-initiated.
     */
    private void playItem(VideoItem item) {
        remember(item);
        updateMetadata(item);
        if (item.id.equals(PlaybackService.playerVideoId)
                && PlaybackService.player != null) {
            PlaybackService.player.play();
            refreshState();
            return;
        }
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, item.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, item.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, item.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR,
                item.channelAvatarUrl);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Diagnostics.log("Auto startActivity failed: " + e.getMessage());
        }
        postTapToPlay(item, intent);
        refreshState();
    }

    private void postTapToPlay(VideoItem item, Intent intent) {
        try {
            NotificationManager manager = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(new NotificationChannel(
                        "auto", "Android Auto",
                        NotificationManager.IMPORTANCE_DEFAULT));
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending =
                    PendingIntent.getActivity(this, 3001, intent, flags);
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, "auto")
                    : new Notification.Builder(this);
            builder.setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle(item.title)
                    .setContentText(item.channel)
                    .setContentIntent(pending)
                    .setAutoCancel(true);
            manager.notify(3001, builder.build());
        } catch (Exception ignored) {
        }
    }

    private void updateMetadata(VideoItem item) {
        if (session == null) {
            return;
        }
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, item.id)
                .putString(MediaMetadata.METADATA_KEY_TITLE, item.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, item.channel)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                        item.thumbUrl())
                .build());
    }

    /** Publishes transport state from the shared player, if one exists. */
    private void refreshState() {
        if (session == null) {
            return;
        }
        boolean playing = PlaybackService.player != null
                && PlaybackService.player.isPlaying();
        long position = PlaybackService.player == null ? 0
                : Math.max(0, PlaybackService.player.getCurrentPosition());
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                | PlaybackState.ACTION_PLAY_FROM_SEARCH;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING
                                : PlaybackState.STATE_PAUSED,
                        position, playing ? 1f : 0f)
                .build());
    }

    // ---------------------------------------------------------------- items

    private MediaBrowser.MediaItem browsable(String id, String title,
                                             String subtitle) {
        MediaDescription description = new MediaDescription.Builder()
                .setMediaId(id)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowser.MediaItem(description,
                MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private List<MediaBrowser.MediaItem> playableItems(List<VideoItem> videos) {
        List<MediaBrowser.MediaItem> items =
                new ArrayList<MediaBrowser.MediaItem>();
        if (videos == null) {
            return items;
        }
        // The car host caps long lists anyway; keep the answer light.
        for (int i = 0; i < videos.size() && i < 50; i++) {
            VideoItem video = videos.get(i);
            remember(video);
            String subtitle = video.channel == null ? "" : video.channel;
            if (video.duration != null && !video.duration.isEmpty()) {
                subtitle = subtitle.isEmpty() ? video.duration
                        : subtitle + " - " + video.duration;
            }
            MediaDescription description = new MediaDescription.Builder()
                    .setMediaId(PREFIX_VIDEO + video.id)
                    .setTitle(video.title)
                    .setSubtitle(subtitle)
                    .setIconUri(Uri.parse(video.thumbUrl()))
                    .build();
            items.add(new MediaBrowser.MediaItem(description,
                    MediaBrowser.MediaItem.FLAG_PLAYABLE));
        }
        return items;
    }

    private void remember(VideoItem item) {
        synchronized (known) {
            if (known.size() > 300) {
                known.clear();
            }
            known.put(item.id, item);
        }
    }

    private VideoItem itemForMediaId(String mediaId) {
        if (mediaId == null) {
            return null;
        }
        String id = mediaId.startsWith(PREFIX_VIDEO)
                ? mediaId.substring(PREFIX_VIDEO.length()) : mediaId;
        synchronized (known) {
            VideoItem item = known.get(id);
            if (item != null) {
                return item;
            }
        }
        if (id.length() == 11) {
            // Unknown to this process (car resumed after a kill): the
            // watch screen re-fetches title/channel from the player
            // response, so a bare id is enough to play.
            return new VideoItem(id, "", "", "", "");
        }
        return null;
    }
}
