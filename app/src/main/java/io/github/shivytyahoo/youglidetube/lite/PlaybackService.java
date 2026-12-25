package io.github.shivytyahoo.youglidetube.lite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import android.view.TextureView;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.BandwidthMeter;

/**
 * Background playback: a mediaPlayback foreground service with a
 * hand-written MediaSession (no media3-session library) and a media
 * notification — title, channel, thumbnail, Previous/Play-Pause/Next
 * actions that work, tap returns to the watch page.
 *
 * The ExoPlayer itself lives here in a static holder, not in the
 * activity, so closing the PiP window or swiping the app away from
 * recents does not kill the audio: the service (and its notification)
 * keep it alive, and reopening the watch page reattaches to the same
 * player at the same position.
 *
 * The watch session also lives here, not in WatchActivity: loop,
 * repeat, shuffle, the sleep timer, SponsorBlock segments, the
 * quality lock, speed, the Up Next snapshot and the previous stack.
 * A player listener + tick owned by this class therefore keeps
 * autoplay, loop, sleep, segment skipping and progress saving
 * working in the miniplayer and in the background, where the
 * activity (and its progress tick) no longer exists. When the watch
 * page is alive it advances itself through {@link WatchHandler} so
 * its UI switches too; when it is gone the service starts the next
 * video itself and the page adopts it on expand.
 */
public final class PlaybackService extends Service {

    public static final String ACTION_PLAY_PAUSE =
            "io.github.shivytyahoo.youglidetube.lite.PLAY_PAUSE";
    public static final String ACTION_NEXT =
            "io.github.shivytyahoo.youglidetube.lite.NEXT";
    public static final String ACTION_PREVIOUS =
            "io.github.shivytyahoo.youglidetube.lite.PREVIOUS";
    public static final String ACTION_STOP =
            "io.github.shivytyahoo.youglidetube.lite.STOP";

    private static final String CHANNEL_ID = "playback";
    private static final int NOTIFICATION_ID = 2001;

    /** Implemented by WatchActivity; called from notification/session. */
    public interface Controller {
        void playPausePressed();

        void nextPressed();

        void previousPressed();

        void stopPressed();
    }

    // Player holder: survives the activity (PiP close, recents swipe).
    public static ExoPlayer player;
    public static DefaultTrackSelector trackSelector;
    public static BandwidthMeter bandwidthMeter;
    public static String playerVideoId;
    public static Controller controller;
    public static String playerOwner = "";

    /**
     * Implemented by WatchActivity while it is alive. The service
     * asks it to advance first (so the page UI switches with the
     * video); a false return means the page is gone/finishing and
     * the service advances on its own.
     */
    public interface WatchHandler {
        boolean advanceNext();

        boolean advancePrevious();

        void onSessionStopped();
    }

    public static WatchHandler watchHandler;

    // ---------------------------------------------------- watch session
    // Session facts that must outlive WatchActivity (miniplayer,
    // background, PiP). WatchActivity writes them as the user
    // changes them and reads them back on expand, so a quality lock
    // or sleep timer set before collapsing is still in force after.
    /** Manual quality lock rung; 0 = Auto, -1 = nothing chosen yet. */
    public static int lockedHeight = -1;
    /** Chosen playback speed; 0 = nothing chosen yet. */
    public static float sessionSpeed;
    public static boolean loopOne;
    /** QueueStore.REPEAT_* mirror. */
    public static int repeatMode;
    public static boolean shuffleMode;
    /** Sleep timer: 0 off, -1 end of video, otherwise epoch ms. */
    public static long sleepAtMs;
    /** Chosen audio track id; null = original/default track. */
    public static String chosenAudioTrackId;
    public static boolean liveMode;
    /** SponsorBlock state for the current video, ticked here. */
    public static final io.github.shivytyahoo.youglidetube.lite.core
            .CommunityApi.Skipper sponsorSkipper =
            new io.github.shivytyahoo.youglidetube.lite.core
                    .CommunityApi.Skipper();
    /** Up Next snapshot for background autoplay, newest page last. */
    public static final java.util.List<io.github.shivytyahoo
            .youglidetube.lite.core.Models.VideoItem> upNextSnapshot =
            new java.util.ArrayList<io.github.shivytyahoo
                    .youglidetube.lite.core.Models.VideoItem>();
    public static String upNextContinuation;

    private static Context appContext;
    private static ExoPlayer listenerPlayer;
    private static String endedHandledFor = "";
    private static long lastProgressSaveMs;
    private static long lastSessionRefreshMs;
    private static boolean advancingInBackground;

    /** Remembers an application context for queue/history/focus work. */
    public static void registerContext(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
            registerNoisyReceiver();
        }
    }

    private static Context context() {
        if (appContext != null) {
            return appContext;
        }
        return instance;
    }

    /**
     * Miniplayer state (main-app GlobalPlayerState concept, hand-written):
     * Back from Watch sets this and finishes WITHOUT releasing the
     * player; MainActivity docks the same player above the bottom nav
     * and the user keeps scrolling. Tap expands back to Watch (which
     * clears this), swipe/X dismisses for good.
     */
    public static boolean miniActive;

    // ------------------------------------------------ shared video view
    // ONE TextureView + ONE SurfaceTexture for Watch and the
    // miniplayer dock (main-app concept: the picture is never
    // recreated when collapsing). The view is reparented between
    // containers; onSurfaceTextureDestroyed returns false so the
    // SurfaceTexture (and its last frame) survives the move, and
    // the player keeps rendering into the SAME Surface the whole
    // time. That is why the dock cannot black-screen: there is no
    // surface destroy/create race and no clearVideoSurface call
    // between Watch and miniplayer at all.
    private static TextureView sharedVideoView;
    private static SurfaceTexture sharedTexture;
    private static Surface sharedSurface;
    private static String sharedOwner = "";
    // Set on every Watch<->dock move; the first frame callback
    // after it proves live frames resumed (frozen-frame check).
    private static volatile boolean awaitingFrameAfterMove;
    private static volatile long moveAtMs;

    private static void slog(String msg) {
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                .log("Surface: " + msg);
    }

    /** The single shared video view, created once per process. */
    public static TextureView videoView(Context context) {
        if (sharedVideoView == null) {
            sharedVideoView = new TextureView(
                    context.getApplicationContext());
            sharedVideoView.setOpaque(true);
            sharedVideoView.setSurfaceTextureListener(
                    new TextureView.SurfaceTextureListener() {
                        @Override
                        public void onSurfaceTextureAvailable(
                                SurfaceTexture st, int w, int h) {
                            if (sharedTexture != null
                                    && sharedTexture != st) {
                                // A fresh texture was made for the
                                // re-attached view; swap back to the
                                // preserved one holding the picture.
                                slog("available " + w + "x" + h
                                        + " -> restoring preserved"
                                        + " texture");
                                sharedVideoView.setSurfaceTexture(
                                        sharedTexture);
                                // The preserved texture still has
                                // the OLD container's buffer size
                                // (mini 112x63 vs Watch full width):
                                // without resizing it the frame
                                // stays frozen at the move.
                                if (w > 0 && h > 0) {
                                    sharedTexture.setDefaultBufferSize(
                                            w, h);
                                }
                                sharedVideoView.setTransform(null);
                                sharedVideoView.requestLayout();
                                forceAttachSurfaceToPlayer();
                                return;
                            }
                            sharedTexture = st;
                            slog("available " + w + "x" + h
                                    + " owner=" + sharedOwner);
                            attachSurfaceToPlayer();
                        }

                        @Override
                        public void onSurfaceTextureSizeChanged(
                                SurfaceTexture st, int w, int h) {
                            slog("sizeChanged " + w + "x" + h
                                    + " owner=" + sharedOwner);
                            if (st == sharedTexture && w > 0 && h > 0) {
                                st.setDefaultBufferSize(w, h);
                            }
                        }

                        @Override
                        public boolean onSurfaceTextureDestroyed(
                                SurfaceTexture st) {
                            // Keep the texture + last frame alive
                            // across the Watch<->dock move.
                            slog("destroyed (kept) owner="
                                    + sharedOwner);
                            return false;
                        }

                        @Override
                        public void onSurfaceTextureUpdated(
                                SurfaceTexture st) {
                            if (awaitingFrameAfterMove) {
                                awaitingFrameAfterMove = false;
                                slog("frame updated after move owner="
                                        + sharedOwner + " in "
                                        + (System.currentTimeMillis()
                                                - moveAtMs) + "ms size="
                                        + sharedVideoView.getWidth()
                                        + "x"
                                        + sharedVideoView.getHeight());
                            }
                        }
                    });
            slog("shared TextureView created");
        }
        return sharedVideoView;
    }

    private static Object attachedPlayer;
    private static Surface attachedSurface;

    private static void attachSurfaceToPlayer() {
        if (sharedTexture == null) {
            return;
        }
        if (sharedSurface == null) {
            sharedSurface = new Surface(sharedTexture);
        }
        if (player != null) {
            // The miniplayer tick calls in every 500ms; pointing
            // the player at the same surface again (and logging
            // it) forever is pure spam and can flicker the size.
            if (attachedPlayer == player
                    && attachedSurface == sharedSurface) {
                return;
            }
            attachedPlayer = player;
            attachedSurface = sharedSurface;
            player.setVideoSurface(sharedSurface);
            slog("attached to player owner=" + sharedOwner
                    + " playing=" + player.isPlaying());
        }
    }

    /**
     * Re-points the player at the shared surface even when it is
     * the same Surface object. Needed after a container move:
     * the decoder can keep rendering into the preserved texture
     * yet the view shows a frozen frame until the output is
     * re-attached at the new size. No restart, no rebuffer.
     */
    private static void forceAttachSurfaceToPlayer() {
        attachedPlayer = null;
        attachedSurface = null;
        attachSurfaceToPlayer();
    }

    private static final Handler surfaceHandler =
            new Handler(Looper.getMainLooper());
    private static int moveGeneration;

    /**
     * Frozen-frame watchdog: user proved pause->play revives the
     * picture after expand, so if no frame arrives within 600ms
     * of a Watch<->dock move, kick the decoder output the same
     * way internally: fresh Surface on the same texture first,
     * then a brief playWhenReady toggle (60ms, no audible gap
     * worth naming) only if still frozen.
     */
    private static void scheduleFrameWatchdog() {
        final int generation = ++moveGeneration;
        surfaceHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (generation != moveGeneration
                        || !awaitingFrameAfterMove
                        || player == null || sharedTexture == null) {
                    return;
                }
                slog("watchdog: no frame 600ms after move owner="
                        + sharedOwner + ", kicking surface");
                try {
                    if (sharedSurface != null) {
                        player.clearVideoSurface(sharedSurface);
                    }
                } catch (Exception ignored) {
                }
                sharedSurface = new Surface(sharedTexture);
                attachedPlayer = null;
                attachedSurface = null;
                attachSurfaceToPlayer();
                surfaceHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != moveGeneration
                                || !awaitingFrameAfterMove
                                || player == null
                                || !player.getPlayWhenReady()) {
                            return;
                        }
                        slog("watchdog: still frozen, playWhenReady"
                                + " toggle owner=" + sharedOwner);
                        player.setPlayWhenReady(false);
                        surfaceHandler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (player != null) {
                                    player.setPlayWhenReady(true);
                                }
                            }
                        }, 60);
                    }
                }, 400);
            }
        }, 600);
    }

    /**
     * Moves the shared video view into {@code parent} (Watch frame
     * or miniplayer dock) and points the player at its surface.
     * Safe to call repeatedly; no-op when already there.
     */
    public static TextureView attachVideoView(Context context,
            ViewGroup parent, ViewGroup.LayoutParams params,
            String owner) {
        TextureView view = videoView(context);
        sharedOwner = owner;
        if (view.getParent() != parent) {
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            view.setVisibility(View.VISIBLE);
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            parent.addView(view, 0, params);
            slog("moved to " + owner);
            awaitingFrameAfterMove = true;
            moveAtMs = System.currentTimeMillis();
            view.setTransform(null);
            view.requestLayout();
            // After layout the view has its real Watch/dock size:
            // size the texture buffer to it and re-attach the
            // player output so live frames resume in the new
            // container (both directions).
            view.post(new Runnable() {
                @Override
                public void run() {
                    int w = view.getWidth();
                    int h = view.getHeight();
                    if (sharedTexture != null && w > 0 && h > 0) {
                        sharedTexture.setDefaultBufferSize(w, h);
                    }
                    view.setTransform(null);
                    view.requestLayout();
                    view.invalidate();
                    forceAttachSurfaceToPlayer();
                    slog("move settled owner=" + sharedOwner
                            + " size=" + w + "x" + h);
                    scheduleFrameWatchdog();
                }
            });
        } else if (params != null
                && (view.getLayoutParams() == null
                        || view.getLayoutParams().width != params.width
                        || view.getLayoutParams().height
                                != params.height)) {
            // Same-size params every tick would re-layout the
            // surface forever; only touch it on a real change.
            view.setLayoutParams(params);
        }
        if (view.isAvailable() && sharedTexture == null) {
            sharedTexture = view.getSurfaceTexture();
        }
        attachSurfaceToPlayer();
        return view;
    }

    /** Removes the shared view from its parent, keeping the picture. */
    public static void detachVideoView(String owner) {
        if (sharedVideoView != null
                && sharedVideoView.getParent() instanceof ViewGroup) {
            ((ViewGroup) sharedVideoView.getParent())
                    .removeView(sharedVideoView);
            slog("detached from " + owner + " (texture kept)");
        }
    }

    public static String currentVideoId() { return videoId; }
    public static String currentTitle() { return title; }
    public static String currentChannel() { return channel; }
    public static String currentChannelId() { return channelId; }
    public static String currentChannelAvatar() { return channelAvatar; }

    // ------------------------------------------------------- session engine

    private static final Handler sessionHandler =
            new Handler(Looper.getMainLooper());

    /**
     * The service tick: sleep clock, SponsorBlock skipping, history
     * progress and notification position. Runs whenever a watch
     * player exists, foreground or not, so none of these depend on
     * WatchActivity being alive. 500 ms is plenty for segment edges
     * and costs nothing on a TV.
     */
    private static final Runnable sessionTick = new Runnable() {
        @Override
        public void run() {
            sessionHandler.postDelayed(this, 500);
            if (player == null || !"watch".equals(playerOwner)) {
                return;
            }
            Context ctx = context();
            long now = System.currentTimeMillis();
            if (sleepAtMs > 0 && now >= sleepAtMs) {
                sleepAtMs = 0;
                player.pause();
                log("Sleep timer fired (clock), paused");
                if (ctx != null) {
                    Toast.makeText(ctx, "Sleep timer: paused.",
                            Toast.LENGTH_LONG).show();
                }
                refreshFromPlayer();
                return;
            }
            if (player.isPlaying() && ctx != null
                    && io.github.shivytyahoo.youglidetube.lite.core
                            .CommunityApi.enabled(ctx,
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.CommunityApi
                                            .KEY_SPONSORBLOCK)) {
                io.github.shivytyahoo.youglidetube.lite.core
                        .CommunityApi.Segment skip =
                        sponsorSkipper.skipSegmentAt(
                                player.getCurrentPosition());
                if (skip != null) {
                    player.seekTo(skip.endMs);
                    Toast.makeText(ctx, "Skipped " + skip.label()
                                    .toLowerCase(java.util.Locale.US),
                            Toast.LENGTH_SHORT).show();
                }
            }
            if (player.isPlaying() && ctx != null
                    && playerVideoId != null
                    && now - lastProgressSaveMs > 10000) {
                lastProgressSaveMs = now;
                io.github.shivytyahoo.youglidetube.lite.core.History
                        .saveProgress(ctx, playerVideoId,
                                player.getCurrentPosition(),
                                player.getDuration());
            }
            if (instance != null && now - lastSessionRefreshMs > 5000) {
                lastSessionRefreshMs = now;
                instance.updateSession();
            }
        }
    };

    private static void log(String msg) {
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                .log("PlaybackService: " + msg);
    }

    private static final Player.Listener sessionListener =
            new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) {
                        endedHandledFor = "";
                    }
                    if (state == Player.STATE_ENDED
                            && "watch".equals(playerOwner)) {
                        handleEnded();
                    }
                    refreshFromPlayer();
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    if (isPlaying) {
                        requestAudioFocus();
                    }
                    refreshFromPlayer();
                    if (appContext != null) {
                        io.github.shivytyahoo.youglidetube.lite.core
                                .SystemExtras.publishPlaybackState(
                                        appContext, isPlaying);
                    }
                }

                @Override
                public void onTracksChanged(Tracks tracks) {
                    if ("watch".equals(playerOwner)) {
                        applyAudioOverride();
                    }
                }
            };

    /** Attaches the session listener once per player instance. */
    public static void attachSessionListener(ExoPlayer target) {
        if (target == null || listenerPlayer == target) {
            return;
        }
        if (listenerPlayer != null) {
            try {
                listenerPlayer.removeListener(sessionListener);
            } catch (Exception ignored) {
            }
        }
        listenerPlayer = target;
        target.addListener(sessionListener);
        if (target.isPlaying()) {
            requestAudioFocus();
        }
        sessionHandler.removeCallbacks(sessionTick);
        sessionHandler.post(sessionTick);
    }

    private static void refreshFromPlayer() {
        if (player == null) {
            return;
        }
        playing = player.isPlaying();
        positionMs = Math.max(0, player.getCurrentPosition());
        long dur = player.getDuration();
        if (dur > 0) {
            durationMs = dur;
        }
        if (instance != null) {
            instance.refresh();
        }
    }

    /**
     * End of a watch video, decided here so it works with no
     * activity: sleep-at-end first (it must beat autoplay), then
     * loop/repeat-one, then autoplay-next.
     */
    private static void handleEnded() {
        if (player == null) {
            return;
        }
        String key = playerVideoId + "@" + player.getDuration();
        if (key.equals(endedHandledFor)) {
            return;
        }
        endedHandledFor = key;
        Context ctx = context();
        if (sleepAtMs == -1) {
            sleepAtMs = 0;
            player.pause();
            log("Sleep timer fired (end of video); autoplay held");
            if (ctx != null) {
                Toast.makeText(ctx,
                        "Sleep timer: stopped at end of video.",
                        Toast.LENGTH_LONG).show();
            }
            refreshFromPlayer();
            return;
        }
        if (loopOne || repeatMode == io.github.shivytyahoo
                .youglidetube.lite.core.QueueStore.REPEAT_ONE) {
            sponsorSkipper.rearm();
            endedHandledFor = "";
            player.seekTo(0);
            player.play();
            log("Loop/repeat-one: restarted");
            return;
        }
        boolean autoplay = ctx == null || io.github.shivytyahoo
                .youglidetube.lite.core.Settings.autoplayNext(ctx);
        if (!autoplay) {
            player.pause();
            refreshFromPlayer();
            return;
        }
        if (!advanceNextInternal()) {
            refreshFromPlayer();
        }
    }

    /**
     * Next video: the live watch page first (UI switches with it),
     * otherwise the service picks from the queue / Up Next snapshot
     * and starts it in the background.
     */
    public static boolean advanceNextInternal() {
        if (watchHandler != null && watchHandler.advanceNext()) {
            return true;
        }
        Context ctx = context();
        if (ctx == null || player == null) {
            return false;
        }
        io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem
                current = currentItem();
        io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem
                next = shuffleMode
                ? io.github.shivytyahoo.youglidetube.lite.core
                        .QueueStore.nextShuffled(ctx, playerVideoId)
                : io.github.shivytyahoo.youglidetube.lite.core
                        .QueueStore.next(ctx);
        if (next == null) {
            next = takeFromUpNext();
        }
        if (next != null) {
            if (repeatMode == io.github.shivytyahoo.youglidetube
                    .lite.core.QueueStore.REPEAT_ALL
                    && current != null
                    && !current.id.equals(next.id)) {
                io.github.shivytyahoo.youglidetube.lite.core
                        .QueueStore.requeue(ctx, current);
            }
            startBackgroundVideo(next, true);
            return true;
        }
        if (repeatMode == io.github.shivytyahoo.youglidetube.lite
                .core.QueueStore.REPEAT_ALL && current != null) {
            sponsorSkipper.rearm();
            endedHandledFor = "";
            player.seekTo(0);
            player.play();
            return true;
        }
        if (upNextContinuation != null
                && !upNextContinuation.isEmpty()
                && !advancingInBackground) {
            // Suggestions ran dry: page in more, then advance.
            final String forId = playerVideoId;
            final String token = upNextContinuation;
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekTo(0);
                player.setPlayWhenReady(false);
            }
            upNextContinuation = null;
            fetchUpNextContinuation(token,
                    new ContinuationCallback() {
                        @Override
                        public void onPage(java.util.List<io.github
                                .shivytyahoo.youglidetube.lite.core
                                .Models.VideoItem> videos,
                                String continuation) {
                            if (forId == null
                                    || !forId.equals(playerVideoId)
                                    || player == null
                                    || player.getPlayWhenReady()) {
                                return;
                            }
                            upNextContinuation = continuation;
                            for (io.github.shivytyahoo.youglidetube
                                    .lite.core.Models.VideoItem item
                                    : videos) {
                                if (!item.id.equals(playerVideoId)) {
                                    upNextSnapshot.add(item);
                                }
                            }
                            io.github.shivytyahoo.youglidetube.lite
                                    .core.Models.VideoItem item =
                                    takeFromUpNext();
                            if (item != null) {
                                startBackgroundVideo(item, true);
                            }
                        }
                    });
            return true;
        }
        return false;
    }

    private static io.github.shivytyahoo.youglidetube.lite.core
            .Models.VideoItem takeFromUpNext() {
        if (upNextSnapshot.isEmpty()) {
            return null;
        }
        int index = 0;
        if (shuffleMode && upNextSnapshot.size() > 1) {
            index = new java.util.Random()
                    .nextInt(upNextSnapshot.size());
        }
        io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem
                item = upNextSnapshot.remove(index);
        if (item.id.equals(playerVideoId)) {
            return upNextSnapshot.isEmpty() ? null
                    : takeFromUpNext();
        }
        return item;
    }

    /** Previous video from the session stack, page first. */
    public static boolean advancePreviousInternal() {
        if (watchHandler != null && watchHandler.advancePrevious()) {
            return true;
        }
        Context ctx = context();
        if (ctx == null || player == null) {
            return false;
        }
        io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem
                previous = io.github.shivytyahoo.youglidetube.lite
                        .core.QueueStore.popPrevious(ctx);
        if (previous == null
                || previous.id.equals(playerVideoId)) {
            player.seekTo(0);
            player.play();
            return true;
        }
        startBackgroundVideo(previous, false);
        return true;
    }

    /**
     * Refreshes the Up Next snapshot for a video started in the
     * background, so the next advance follows this video's
     * suggestions instead of the previous video's leftovers.
     */
    private static void refreshUpNextInBackground(
            final String forId) {
        io.github.shivytyahoo.youglidetube.lite.core.InnerTube
                .upNext(forId,
                new io.github.shivytyahoo.youglidetube.lite.core
                        .InnerTube.Callback<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.Page>() {
                    @Override
                    public void onResult(io.github.shivytyahoo
                            .youglidetube.lite.core.Models.Page page) {
                        if (forId == null
                                || !forId.equals(playerVideoId)
                                || page == null) {
                            return;
                        }
                        upNextSnapshot.clear();
                        for (io.github.shivytyahoo.youglidetube.lite
                                .core.Models.VideoItem item
                                : page.videos) {
                            if (!item.id.equals(forId)) {
                                upNextSnapshot.add(item);
                            }
                        }
                        upNextContinuation = page.continuation;
                    }

                    @Override
                    public void onError(String message) {
                        // Keep the previous snapshot; playback does
                        // not depend on suggestions.
                    }
                });
    }

    private static io.github.shivytyahoo.youglidetube.lite.core
            .Models.VideoItem currentItem() {
        if (playerVideoId == null || playerVideoId.isEmpty()) {
            return null;
        }
        io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem
                item = new io.github.shivytyahoo.youglidetube.lite
                        .core.Models.VideoItem(playerVideoId, title,
                                channel, "", "");
        item.channelId = channelId;
        item.channelAvatarUrl = channelAvatar;
        return item;
    }

    /**
     * Starts a video with no watch page alive (miniplayer/background
     * autoplay, notification Next). Same ladder as the page: DASH
     * with the session quality lock, then progressive at the locked
     * rung, then live HLS. SponsorBlock, history and the
     * notification follow the new video.
     */
    public static void startBackgroundVideo(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .VideoItem item, boolean pushPrevious) {
        final Context ctx = context();
        if (ctx == null || player == null || item == null
                || item.id == null) {
            return;
        }
        if (pushPrevious) {
            io.github.shivytyahoo.youglidetube.lite.core.Models
                    .VideoItem current = currentItem();
            if (current != null && !current.id.equals(item.id)) {
                io.github.shivytyahoo.youglidetube.lite.core.QueueStore
                        .pushPrevious(ctx, current);
            }
        }
        advancingInBackground = true;
        endedHandledFor = "";
        refreshUpNextInBackground(item.id);
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            player.seekTo(0);
            player.setPlayWhenReady(false);
        }
        liveMode = false;
        sponsorSkipper.reset();
        artwork = null;
        videoId = item.id;
        playerVideoId = item.id;
        title = item.title == null ? "" : item.title;
        channel = item.channel == null ? "" : item.channel;
        channelId = item.channelId == null ? "" : item.channelId;
        channelAvatar = item.channelAvatarUrl == null
                ? "" : item.channelAvatarUrl;
        io.github.shivytyahoo.youglidetube.lite.core.History.add(ctx,
                new io.github.shivytyahoo.youglidetube.lite.core.Models
                        .VideoItem(item.id, title, channel, "", ""));
        loadSponsorSegments(ctx, item.id);
        start(ctx);
        refreshFromPlayer();
        startBackgroundAttempt(item, 0);
    }

    private static void loadSponsorSegments(Context ctx,
                                            final String id) {
        if (!io.github.shivytyahoo.youglidetube.lite.core.CommunityApi
                .enabled(ctx, io.github.shivytyahoo.youglidetube.lite
                        .core.CommunityApi.KEY_SPONSORBLOCK)) {
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.CommunityApi
                .fetchSegments(ctx, id,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .CommunityApi.Callback<java.util.List<
                                        io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .CommunityApi.Segment>>() {
                            @Override
                            public void onResult(java.util.List<io.github
                                    .shivytyahoo.youglidetube.lite.core
                                    .CommunityApi.Segment> segments) {
                                if (id.equals(playerVideoId)) {
                                    sponsorSkipper.setSegments(segments);
                                }
                            }
                        });
    }

    private static void startBackgroundAttempt(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .VideoItem item, final int attempt) {
        final Context ctx = context();
        if (ctx == null || player == null
                || !item.id.equals(playerVideoId)) {
            advancingInBackground = false;
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.InnerTube.player(
                item.id, attempt,
                new io.github.shivytyahoo.youglidetube.lite.core
                        .InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.Models
                                .PlayerResult>() {
                    @Override
                    public void onResult(io.github.shivytyahoo
                            .youglidetube.lite.core.Models.PlayerResult
                            result) {
                        if (player == null
                                || !item.id.equals(playerVideoId)) {
                            advancingInBackground = false;
                            return;
                        }
                        if (result.title != null
                                && !result.title.isEmpty()) {
                            title = result.title;
                        }
                        if (result.author != null
                                && !result.author.isEmpty()) {
                            channel = result.author;
                        }
                        if (result.channelId != null
                                && !result.channelId.isEmpty()) {
                            channelId = result.channelId;
                        }
                        HttpDataSource.Factory httpFactory =
                                new io.github.shivytyahoo.youglidetube
                                        .lite.core
                                        .SegmentHttpDataSource.Factory(
                                                result.clientUserAgent);
                        boolean hdr = io.github.shivytyahoo
                                .youglidetube.lite.core.PlayerExtras
                                .displaySupportsHdr(ctx);
                        DashManifest manifest = io.github.shivytyahoo
                                .youglidetube.lite.core.DashBuilder
                                .build(result, hdr);
                        MediaSource source = null;
                        if (manifest != null) {
                            source = new DashMediaSource
                                    .Factory(httpFactory)
                                    .setLoadErrorHandlingPolicy(
                                            new io.github.shivytyahoo
                                                    .youglidetube.lite.core
                                                    .FastFailLoadErrorPolicy())
                                    .createMediaSource(manifest,
                                            MediaItem.fromUri(
                                                    android.net.Uri
                                                            .parse("lite://watch/"
                                                                    + item.id)));
                        } else {
                            io.github.shivytyahoo.youglidetube.lite
                                    .core.Models.StreamFormat pick =
                                    pickProgressive(result,
                                            lockedHeight,
                                            displayCapHeight(ctx));
                            if (pick != null) {
                                source = new ProgressiveMediaSource
                                        .Factory(httpFactory)
                                        .createMediaSource(MediaItem
                                                .fromUri(android.net.Uri
                                                        .parse(pick.url)));
                            }
                        }
                        if (source == null) {
                            backgroundFallback(item, attempt);
                            return;
                        }
                        applyQualityLock(ctx, trackSelector, result);
                        player.setMediaSource(source);
                        player.prepare();
                        long resume = io.github.shivytyahoo
                                .youglidetube.lite.core.History
                                .resumePosition(ctx, item.id);
                        if (resume > 0) {
                            player.seekTo(resume);
                        }
                        player.setPlaybackSpeed(sessionSpeed > 0
                                ? sessionSpeed
                                : io.github.shivytyahoo.youglidetube
                                        .lite.core.Settings
                                        .playbackSpeed(ctx));
                        player.setPlayWhenReady(true);
                        advancingInBackground = false;
                        refreshFromPlayer();
                        log("Background advance to " + item.id);
                    }

                    @Override
                    public void onError(String message) {
                        backgroundFallback(item, attempt);
                    }
                });
    }

    private static void backgroundFallback(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .VideoItem item, int attempt) {
        if (player == null || !item.id.equals(playerVideoId)) {
            advancingInBackground = false;
            return;
        }
        if (attempt + 1 < io.github.shivytyahoo.youglidetube.lite
                .core.InnerTube.playerClientCount()) {
            startBackgroundAttempt(item, attempt + 1);
            return;
        }
        // Last route: live HLS.
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .liveInfo(item.id,
                        new io.github.shivytyahoo.youglidetube.lite
                                .core.DiscoveryApi.Callback<io.github
                                        .shivytyahoo.youglidetube.lite
                                        .core.DiscoveryApi.LiveInfo>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.DiscoveryApi
                                    .LiveInfo live) {
                                advancingInBackground = false;
                                if (player == null
                                        || !item.id.equals(
                                                playerVideoId)
                                        || live.hlsManifestUrl == null
                                        || live.hlsManifestUrl
                                                .isEmpty()) {
                                    return;
                                }
                                liveMode = live.isLive;
                                Context ctx = context();
                                applyQualityLock(ctx, trackSelector,
                                        null);
                                player.setMediaSource(
                                        new androidx.media3.exoplayer
                                                .hls.HlsMediaSource
                                                .Factory(new io.github
                                                        .shivytyahoo
                                                        .youglidetube
                                                        .lite.core
                                                        .SegmentHttpDataSource
                                                        .Factory("Mozilla/5.0"))
                                                .createMediaSource(
                                                        MediaItem.fromUri(
                                                                android.net.Uri
                                                                        .parse(live.hlsManifestUrl))));
                                player.prepare();
                                if (sessionSpeed > 0) {
                                    player.setPlaybackSpeed(
                                            sessionSpeed);
                                }
                                player.setPlayWhenReady(true);
                                refreshFromPlayer();
                            }

                            @Override
                            public void onError(String message) {
                                advancingInBackground = false;
                                log("Background advance failed for "
                                        + item.id + ": " + message);
                            }
                        });
    }

    // ------------------------------------------------------ quality helpers

    /** Auto cap: the panel's smaller dimension, in rung pixels. */
    public static int displayCapHeight(Context ctx) {
        try {
            android.util.DisplayMetrics metrics =
                    new android.util.DisplayMetrics();
            android.view.WindowManager wm = (android.view.WindowManager)
                    ctx.getSystemService(Context.WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(metrics);
            return Math.max(360,
                    Math.min(metrics.widthPixels, metrics.heightPixels));
        } catch (Exception e) {
            return 1080;
        }
    }

    /** Distinct rung heights in a result, highest first. */
    public static java.util.List<Integer> rungHeights(
            io.github.shivytyahoo.youglidetube.lite.core.Models
                    .PlayerResult result) {
        java.util.List<Integer> heights =
                new java.util.ArrayList<Integer>();
        if (result != null) {
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .StreamFormat f : io.github.shivytyahoo
                            .youglidetube.lite.core.DashBuilder
                            .videoLadder(result)) {
                int rung = io.github.shivytyahoo.youglidetube.lite
                        .core.DashBuilder.rungHeight(f);
                if (!heights.contains(rung)) {
                    heights.add(rung);
                }
            }
        }
        return heights;
    }

    /**
     * The rung a stored lock actually plays at on this video: the
     * lock itself when offered, clamped to the highest available
     * rung when the lock is above everything the video has (the
     * stored lock is preserved for the next video), otherwise the
     * nearest rung at or below the lock.
     */
    public static int effectiveLockedHeight(int locked,
            java.util.List<Integer> heights) {
        if (locked <= 0 || heights == null || heights.isEmpty()) {
            return locked;
        }
        int max = 0;
        int nearestBelow = 0;
        int smallest = Integer.MAX_VALUE;
        for (int height : heights) {
            max = Math.max(max, height);
            smallest = Math.min(smallest, height);
            if (height <= locked) {
                nearestBelow = Math.max(nearestBelow, height);
            }
        }
        if (locked > max) {
            return max;
        }
        return nearestBelow > 0 ? nearestBelow : smallest;
    }

    /**
     * Applies the session quality lock (or the Auto display cap) to
     * a track selector. Constraints are a size box taken from the
     * locked rung's real picture dimensions, so portrait and square
     * videos lock by their smaller dimension exactly like landscape
     * ones; Auto caps the smaller dimension by orienting the box to
     * the video's aspect. Returns the effective rung (0 = Auto).
     */
    public static int applyQualityLock(Context ctx,
            DefaultTrackSelector selector,
            io.github.shivytyahoo.youglidetube.lite.core.Models
                    .PlayerResult result) {
        if (selector == null) {
            return 0;
        }
        java.util.List<Integer> heights = rungHeights(result);
        int locked = lockedHeight > 0 ? lockedHeight : 0;
        int effective = effectiveLockedHeight(locked, heights);
        DefaultTrackSelector.Parameters.Builder builder =
                selector.buildUponParameters();
        if (effective > 0) {
            int[] box = rungBox(result, effective);
            if (box != null) {
                builder.setMinVideoSize(box[0], box[1]);
                builder.setMaxVideoSize(box[2], box[3]);
            } else if (heights.isEmpty()) {
                // Live/HLS: rung list unknown yet. A minimum size
                // above every live track would black the picture;
                // cap at the lock instead and let tracks load.
                builder.setMinVideoSize(0, 0);
                builder.setMaxVideoSize(10000, effective);
            } else {
                builder.setMinVideoSize(0, effective);
                builder.setMaxVideoSize(10000, effective);
            }
        } else {
            int cap = ctx == null ? 1080 : displayCapHeight(ctx);
            float aspect = resultAspect(result);
            if (aspect > 0 && aspect < 1f) {
                // Portrait: cap the width (the smaller dimension).
                builder.setMinVideoSize(0, 0);
                builder.setMaxVideoSize(cap, 10000);
            } else if (aspect > 0 && aspect == 1f) {
                builder.setMinVideoSize(0, 0);
                builder.setMaxVideoSize(cap, cap);
            } else {
                builder.setMinVideoSize(0, 0);
                builder.setMaxVideoSize(10000, cap);
            }
        }
        builder.setAllowVideoMixedMimeTypeAdaptiveness(false);
        // One adaptive selection only (0.4.9 behaviour): multiple
        // selections let several video/audio tracks download at
        // once and starve the playing stream — buffering returned
        // in the audit build that enabled this.
        builder.setAllowMultipleAdaptiveSelections(false);
        builder.setForceHighestSupportedBitrate(false);
        selector.setParameters(builder.build());
        return effective;
    }

    /** {minW, minH, maxW, maxH} bounding box of one rung, or null. */
    private static int[] rungBox(io.github.shivytyahoo.youglidetube
            .lite.core.Models.PlayerResult result, int rung) {
        if (result == null) {
            if (player == null) {
                return null;
            }
            int minW = Integer.MAX_VALUE;
            int minH = Integer.MAX_VALUE;
            int maxW = 0;
            int maxH = 0;
            for (Tracks.Group group
                    : player.getCurrentTracks().getGroups()) {
                if (group.getType() != C.TRACK_TYPE_VIDEO) {
                    continue;
                }
                for (int i = 0; i < group.length; i++) {
                    androidx.media3.common.Format format =
                            group.getTrackFormat(i);
                    int formatRung = format.width > 0
                            && format.height > 0
                            ? Math.min(format.width, format.height)
                            : format.height;
                    if (formatRung != rung || format.width <= 0
                            || format.height <= 0) {
                        continue;
                    }
                    minW = Math.min(minW, format.width);
                    minH = Math.min(minH, format.height);
                    maxW = Math.max(maxW, format.width);
                    maxH = Math.max(maxH, format.height);
                }
            }
            return maxW == 0 ? null
                    : new int[]{minW, minH, maxW, maxH};
        }
        int minW = Integer.MAX_VALUE;
        int minH = Integer.MAX_VALUE;
        int maxW = 0;
        int maxH = 0;
        for (io.github.shivytyahoo.youglidetube.lite.core.Models
                .StreamFormat f : result.adaptive) {
            if (!f.hasVideo || f.hasAudio || f.width <= 0
                    || f.height <= 0
                    || io.github.shivytyahoo.youglidetube.lite.core
                            .DashBuilder.rungHeight(f) != rung) {
                continue;
            }
            minW = Math.min(minW, f.width);
            minH = Math.min(minH, f.height);
            maxW = Math.max(maxW, f.width);
            maxH = Math.max(maxH, f.height);
        }
        return maxW == 0 ? null
                : new int[]{minW, minH, maxW, maxH};
    }

    private static float resultAspect(io.github.shivytyahoo
            .youglidetube.lite.core.Models.PlayerResult result) {
        if (result != null) {
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .StreamFormat f : result.adaptive) {
                if (f.hasVideo && f.width > 0 && f.height > 0) {
                    return (float) f.width / f.height;
                }
            }
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .StreamFormat f : result.progressive) {
                if (f.width > 0 && f.height > 0) {
                    return (float) f.width / f.height;
                }
            }
        }
        if (player != null) {
            androidx.media3.common.VideoSize size =
                    player.getVideoSize();
            if (size != null && size.width > 0 && size.height > 0) {
                return size.width * size.pixelWidthHeightRatio
                        / size.height;
            }
        }
        return 0;
    }

    /**
     * Progressive (single-file) pick honouring the lock: the rung
     * nearest the clamped lock, or for Auto the best rung the
     * display cap allows (never an 8K file on a phone by itself).
     */
    public static io.github.shivytyahoo.youglidetube.lite.core.Models
            .StreamFormat pickProgressive(io.github.shivytyahoo
                    .youglidetube.lite.core.Models.PlayerResult result,
                    int locked, int cap) {
        if (result == null || result.progressive.isEmpty()) {
            return null;
        }
        java.util.List<Integer> rungs =
                new java.util.ArrayList<Integer>();
        for (io.github.shivytyahoo.youglidetube.lite.core.Models
                .StreamFormat f : result.progressive) {
            int rung = io.github.shivytyahoo.youglidetube.lite.core
                    .DashBuilder.rungHeight(f);
            if (rung > 0 && !rungs.contains(rung)) {
                rungs.add(rung);
            }
        }
        int wanted = locked > 0
                ? effectiveLockedHeight(locked, rungs)
                : effectiveLockedHeight(cap, rungs);
        io.github.shivytyahoo.youglidetube.lite.core.Models
                .StreamFormat best = null;
        for (io.github.shivytyahoo.youglidetube.lite.core.Models
                .StreamFormat f : result.progressive) {
            int rung = io.github.shivytyahoo.youglidetube.lite.core
                    .DashBuilder.rungHeight(f);
            if (best == null
                    || Math.abs(rung - wanted)
                            < Math.abs(io.github.shivytyahoo
                                    .youglidetube.lite.core.DashBuilder
                                    .rungHeight(best) - wanted)
                    || (rung == io.github.shivytyahoo.youglidetube
                            .lite.core.DashBuilder.rungHeight(best)
                            && f.bitrate > best.bitrate)) {
                best = f;
            }
        }
        return best;
    }

    /**
     * Re-applies the chosen audio language to whatever tracks the
     * player currently has (DASH groups carry the track id in the
     * format id; HLS groups are matched by language/label). Choosing
     * Original clears the override entirely.
     */
    public static String applyAudioOverride() {
        if (player == null || trackSelector == null) {
            return "";
        }
        if (chosenAudioTrackId == null
                || chosenAudioTrackId.isEmpty()) {
            DefaultTrackSelector.Parameters.Builder builder =
                    trackSelector.buildUponParameters();
            builder.clearOverridesOfType(C.TRACK_TYPE_AUDIO);
            builder.setPreferredAudioLanguage(null);
            trackSelector.setParameters(builder.build());
            return "";
        }
        Tracks tracks = player.getCurrentTracks();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO
                    || group.length == 0) {
                continue;
            }
            androidx.media3.common.Format format =
                    group.getTrackFormat(0);
            boolean match = format.id != null
                    && format.id.endsWith("_" + chosenAudioTrackId);
            if (!match && format.language != null) {
                String wanted = chosenAudioTrackId;
                int dot = wanted.indexOf('.');
                if (dot > 0) {
                    wanted = wanted.substring(0, dot);
                }
                match = io.github.shivytyahoo.youglidetube.lite.core
                        .PlayerExtras.languageMatches(wanted,
                                format.language);
            }
            if (!match) {
                continue;
            }
            java.util.List<Integer> indices =
                    new java.util.ArrayList<Integer>();
            for (int i = 0; i < group.length; i++) {
                if (group.isTrackSupported(i)) {
                    indices.add(i);
                }
            }
            if (indices.isEmpty()) {
                return "";
            }
            DefaultTrackSelector.Parameters.Builder builder =
                    trackSelector.buildUponParameters();
            String language = chosenAudioTrackId;
            int dot = language.indexOf('.');
            if (dot > 0) {
                language = language.substring(0, dot);
            }
            builder.setPreferredAudioLanguage(language);
            builder.setOverrideForType(new TrackSelectionOverride(
                    group.getMediaTrackGroup(), indices));
            trackSelector.setParameters(builder.build());
            return format.id == null ? chosenAudioTrackId : format.id;
        }
        return "";
    }

    // ------------------------------------------------- Up Next continuation

    public interface ContinuationCallback {
        void onPage(java.util.List<io.github.shivytyahoo.youglidetube
                .lite.core.Models.VideoItem> videos,
                String continuation);
    }

    /**
     * Pages in more Up Next suggestions. InnerTube exposes no
     * up-next continuation call, so this posts the token to the same
     * "next" endpoint through its public signed path and harvests
     * the video renderers itself.
     */
    public static void fetchUpNextContinuation(final String token,
            final ContinuationCallback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.util.List<io.github.shivytyahoo.youglidetube.lite
                        .core.Models.VideoItem> videos =
                        new java.util.ArrayList<io.github.shivytyahoo
                                .youglidetube.lite.core.Models
                                .VideoItem>();
                String next = null;
                try {
                    org.json.JSONObject extra =
                            new org.json.JSONObject();
                    extra.put("continuation", token);
                    org.json.JSONObject root = io.github.shivytyahoo
                            .youglidetube.lite.core.InnerTube
                            .signedPost("next", extra);
                    java.util.Set<String> seen =
                            new java.util.HashSet<String>();
                    String[] holder = new String[1];
                    harvestUpNext(root, videos, seen, holder, 0);
                    next = holder[0];
                } catch (Exception e) {
                    log("Up Next continuation failed: "
                            + e.getMessage());
                }
                final java.util.List<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.VideoItem>
                        result = videos;
                final String continuation = next;
                sessionHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onPage(result, continuation);
                    }
                });
            }
        }, "lite-upnext").start();
    }

    private static void harvestUpNext(Object node,
            java.util.List<io.github.shivytyahoo.youglidetube.lite
                    .core.Models.VideoItem> out,
            java.util.Set<String> seen, String[] continuation,
            int depth) {
        if (node == null || depth > 16 || out.size() >= 60) {
            return;
        }
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject o = (org.json.JSONObject) node;
            String[] renderers = {"compactVideoRenderer",
                    "videoRenderer", "gridVideoRenderer",
                    "videoWithContextRenderer"};
            for (String key : renderers) {
                org.json.JSONObject r = o.optJSONObject(key);
                if (r != null) {
                    io.github.shivytyahoo.youglidetube.lite.core.Models
                            .VideoItem item = upNextItem(r);
                    if (item != null && seen.add(item.id)) {
                        out.add(item);
                    }
                }
            }
            org.json.JSONObject lockup =
                    o.optJSONObject("lockupViewModel");
            if (lockup != null) {
                String id = lockup.optString("contentId");
                String type = lockup.optString("contentType");
                if (id.length() == 11
                        && (type.isEmpty() || type.contains("VIDEO"))
                        && seen.add(id)) {
                    String title = "";
                    org.json.JSONObject metadata =
                            lockup.optJSONObject("metadata");
                    org.json.JSONObject vm = metadata == null ? null
                            : metadata.optJSONObject(
                                    "lockupMetadataViewModel");
                    org.json.JSONObject titleObj = vm == null ? null
                            : vm.optJSONObject("title");
                    if (titleObj != null) {
                        title = titleObj.optString("content");
                    }
                    out.add(new io.github.shivytyahoo.youglidetube
                            .lite.core.Models.VideoItem(id, title,
                                    "", "", ""));
                }
            }
            if (continuation[0] == null) {
                org.json.JSONObject endpoint =
                        o.optJSONObject("continuationItemRenderer");
                org.json.JSONObject command = endpoint == null ? null
                        : endpoint.optJSONObject(
                                "continuationEndpoint");
                org.json.JSONObject cont = command == null ? null
                        : command.optJSONObject("continuationCommand");
                if (cont != null
                        && !cont.optString("token").isEmpty()) {
                    continuation[0] = cont.optString("token");
                }
            }
            org.json.JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestUpNext(o.opt(names.optString(i)), out,
                            seen, continuation, depth + 1);
                }
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                harvestUpNext(a.opt(i), out, seen, continuation,
                        depth + 1);
            }
        }
    }

    private static io.github.shivytyahoo.youglidetube.lite.core.Models
            .VideoItem upNextItem(org.json.JSONObject r) {
        String id = r.optString("videoId");
        if (id.length() != 11) {
            return null;
        }
        String channel = jsonText(r.optJSONObject("ownerText"));
        if (channel.isEmpty()) {
            channel = jsonText(r.optJSONObject("longBylineText"));
        }
        if (channel.isEmpty()) {
            channel = jsonText(r.optJSONObject("shortBylineText"));
        }
        String views = jsonText(r.optJSONObject("shortViewCountText"));
        String when = jsonText(r.optJSONObject("publishedTimeText"));
        String meta = views.isEmpty() ? when
                : when.isEmpty() ? views : views + " - " + when;
        io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem
                item = new io.github.shivytyahoo.youglidetube.lite
                        .core.Models.VideoItem(id,
                                jsonText(r.optJSONObject("title")),
                                channel, meta,
                                jsonText(r.optJSONObject("lengthText")));
        String browseId = findBrowseId(r, 0);
        if (browseId != null) {
            item.channelId = browseId;
        }
        return item;
    }

    private static String jsonText(org.json.JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = node.optString("simpleText");
        if (!simple.isEmpty()) {
            return simple;
        }
        org.json.JSONArray runs = node.optJSONArray("runs");
        if (runs == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            org.json.JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                sb.append(run.optString("text"));
            }
        }
        return sb.toString();
    }

    private static String findBrowseId(Object node, int depth) {
        if (node == null || depth > 8) {
            return null;
        }
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject o = (org.json.JSONObject) node;
            String id = o.optString("browseId");
            if (id.startsWith("UC")) {
                return id;
            }
            org.json.JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findBrowseId(
                            o.opt(names.optString(i)), depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findBrowseId(a.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // --------------------------------------------------------- audio focus

    private static android.media.AudioManager audioManager;
    private static Object focusRequest;
    private static boolean resumeOnFocusGain;
    private static boolean ducked;
    private static android.content.BroadcastReceiver noisyReceiver;

    private static final android.media.AudioManager
            .OnAudioFocusChangeListener focusListener =
            new android.media.AudioManager
                    .OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int change) {
                    if (player == null) {
                        return;
                    }
                    if (change == android.media.AudioManager
                            .AUDIOFOCUS_LOSS) {
                        resumeOnFocusGain = false;
                        player.pause();
                        log("Audio focus lost, paused");
                    } else if (change == android.media.AudioManager
                            .AUDIOFOCUS_LOSS_TRANSIENT) {
                        resumeOnFocusGain = player.isPlaying()
                                || player.getPlayWhenReady();
                        player.pause();
                    } else if (change == android.media.AudioManager
                            .AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        ducked = true;
                        player.setVolume(0.2f);
                    } else if (change == android.media.AudioManager
                            .AUDIOFOCUS_GAIN) {
                        if (ducked) {
                            ducked = false;
                            player.setVolume(1f);
                        }
                        if (resumeOnFocusGain) {
                            resumeOnFocusGain = false;
                            player.play();
                        }
                    }
                    refreshFromPlayer();
                }
            };

    /** Requests media audio focus; called whenever playback starts. */
    public static void requestAudioFocus() {
        Context ctx = context();
        if (ctx == null) {
            return;
        }
        try {
            if (audioManager == null) {
                audioManager = (android.media.AudioManager)
                        ctx.getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest == null) {
                    focusRequest = new android.media.AudioFocusRequest
                            .Builder(android.media.AudioManager
                                    .AUDIOFOCUS_GAIN)
                            .setAudioAttributes(
                                    new android.media.AudioAttributes
                                            .Builder()
                                            .setUsage(android.media
                                                    .AudioAttributes
                                                    .USAGE_MEDIA)
                                            .setContentType(android
                                                    .media
                                                    .AudioAttributes
                                                    .CONTENT_TYPE_MOVIE)
                                            .build())
                            .setOnAudioFocusChangeListener(
                                    focusListener, sessionHandler)
                            .build();
                }
                audioManager.requestAudioFocus(
                        (android.media.AudioFocusRequest) focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener,
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {
        }
    }

    public static void abandonAudioFocus() {
        try {
            if (audioManager != null) {
                if (Build.VERSION.SDK_INT >= 26
                        && focusRequest != null) {
                    audioManager.abandonAudioFocusRequest(
                            (android.media.AudioFocusRequest)
                                    focusRequest);
                } else {
                    audioManager.abandonAudioFocus(focusListener);
                }
            }
        } catch (Exception ignored) {
        }
        resumeOnFocusGain = false;
        ducked = false;
    }

    /**
     * Headphones unplugged / Bluetooth dropped: pause instead of
     * blasting through the speaker (becoming-noisy).
     */
    private static void registerNoisyReceiver() {
        if (noisyReceiver != null || appContext == null) {
            return;
        }
        noisyReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (android.media.AudioManager
                        .ACTION_AUDIO_BECOMING_NOISY
                        .equals(intent.getAction())
                        && player != null && player.isPlaying()) {
                    player.pause();
                    log("Becoming noisy, paused");
                    refreshFromPlayer();
                }
            }
        };
        try {
            appContext.registerReceiver(noisyReceiver,
                    new android.content.IntentFilter(android.media
                            .AudioManager
                            .ACTION_AUDIO_BECOMING_NOISY));
        } catch (Exception ignored) {
            noisyReceiver = null;
        }
    }

    private static void unregisterNoisyReceiver() {
        if (noisyReceiver != null && appContext != null) {
            try {
                appContext.unregisterReceiver(noisyReceiver);
            } catch (Exception ignored) {
            }
        }
        noisyReceiver = null;
    }

    /**
     * STOP, from anywhere: release the player and clear the whole
     * session so nothing (notification, miniplayer, stale artwork,
     * sleep timer) outlives it.
     */
    public static void stopAll(Context ctx) {
        registerContext(ctx);
        WatchHandler handler = watchHandler;
        miniActive = false;
        sleepAtMs = 0;
        sponsorSkipper.reset();
        upNextSnapshot.clear();
        upNextContinuation = null;
        liveMode = false;
        artwork = null;
        title = "";
        channel = "";
        videoId = "";
        channelId = "";
        channelAvatar = "";
        playing = false;
        positionMs = 0;
        durationMs = 0;
        endedHandledFor = "";
        abandonAudioFocus();
        unregisterNoisyReceiver();
        if (listenerPlayer != null) {
            try {
                listenerPlayer.removeListener(sessionListener);
            } catch (Exception ignored) {
            }
            listenerPlayer = null;
        }
        if (player != null) {
            try {
                player.pause();
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        trackSelector = null;
        bandwidthMeter = null;
        playerVideoId = null;
        playerOwner = "";
        controller = null;
        watchHandler = null;
        sessionHandler.removeCallbacks(sessionTick);
        if (instance != null) {
            instance.stopForeground(true);
            instance.stopSelf();
        } else if (ctx != null) {
            stop(ctx);
        }
        log("Stopped, player released and session cleared");
        if (handler != null) {
            handler.onSessionStopped();
        }
    }

    /**
     * Notification / PiP / session action. Delegates to the live
     * controller when there is one; with no controller (PiP closed,
     * activity gone) the service acts on the player itself instead
     * of dropping the tap.
     */
    public static void handleAction(String action) {
        if (action == null) {
            return;
        }
        if (ACTION_STOP.equals(action)) {
            if (controller != null && !"watch".equals(playerOwner)) {
                controller.stopPressed();
            } else {
                // Watch playback: STOP always releases and clears,
                // whoever the current controller is; a live watch
                // page is finished via onSessionStopped.
                stopAll(context());
            }
            return;
        }
        if (controller != null) {
            if (ACTION_PLAY_PAUSE.equals(action)) {
                controller.playPausePressed();
            } else if (ACTION_NEXT.equals(action)) {
                controller.nextPressed();
            } else if (ACTION_PREVIOUS.equals(action)) {
                controller.previousPressed();
            }
            return;
        }
        if (player == null) {
            return;
        }
        if (ACTION_PLAY_PAUSE.equals(action)) {
            if (player.getPlayWhenReady()
                    && player.getPlaybackState()
                            != Player.STATE_ENDED) {
                player.pause();
            } else {
                if (player.getPlaybackState()
                        == Player.STATE_ENDED) {
                    sponsorSkipper.rearm();
                    player.seekTo(0);
                }
                player.play();
            }
        } else if (ACTION_NEXT.equals(action)) {
            advanceNextInternal();
        } else if (ACTION_PREVIOUS.equals(action)) {
            advancePreviousInternal();
        }
        refreshFromPlayer();
    }

    /** Miniplayer closed by the user: end playback + notification. */
    public static void dismissMini(Context context) {
        stopAll(context);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Miniplayer dismissed, playback stopped");
    }

    /**
     * One authoritative player: claiming pauses and releases any
     * previous different player (Watch vs Shorts vs Music), so audio
     * can never keep playing from a second instance after pause.
     */
    public static void claimPlayer(ExoPlayer next, String owner) {
        if (player != null && player != next) {
            try {
                player.pause();
                player.release();
            } catch (Exception ignored) {
            }
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                    "Player claimed by " + owner + ", previous ("
                            + playerOwner + ") released");
            if (!owner.equals(playerOwner)) {
                // Session state belonged to the released player:
                // never leave a stale mini dock / title behind.
                miniActive = false;
                playerVideoId = null;
                title = "";
                channel = "";
                videoId = "";
                playing = false;
                if (appContext != null) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .SystemExtras.clearNowPlaying(appContext);
                }
            }
        }
        player = next;
        playerOwner = owner;
        attachSessionListener(next);
    }

    private static PlaybackService instance;
    private static String title = "";
    private static String channel = "";
    private static String videoId = "";
    private static String channelId = "";
    private static String channelAvatar = "";
    private static boolean playing;
    private static long positionMs;
    private static long durationMs;
    private static Bitmap artwork;

    private MediaSession session;

    /** Starts (or refreshes) the foreground service. Safe to call often. */
    public static void start(Context context) {
        Intent intent = new Intent(context, PlaybackService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, PlaybackService.class));
    }

    /** Pushes the latest playback facts into the notification/session. */
    public static void update(Context context, String newVideoId, String newTitle,
                              String newChannel, String newChannelId,
                              String newChannelAvatar, boolean newPlaying,
                              long newPositionMs, long newDurationMs, Bitmap newArtwork) {
        registerContext(context);
        String nextId = newVideoId == null ? "" : newVideoId;
        if (!nextId.equals(videoId)) {
            // Artwork belongs to the old video; never show it on the
            // new one while its own thumbnail is still loading.
            artwork = null;
        }
        videoId = nextId;
        title = newTitle == null ? "" : newTitle;
        channel = newChannel == null ? "" : newChannel;
        channelId = newChannelId == null ? "" : newChannelId;
        channelAvatar = newChannelAvatar == null ? "" : newChannelAvatar;
        playing = newPlaying;
        positionMs = newPositionMs;
        durationMs = newDurationMs;
        if (newArtwork != null) {
            artwork = newArtwork;
        }
        if (instance != null) {
            instance.refresh();
        } else {
            start(context);
        }
    }

    public static PendingIntent actionIntent(Context context, String action) {
        Intent intent = new Intent(context, PlaybackService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getService(context, action.hashCode(), intent, flags);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        registerContext(this);
        attachSessionListener(player);
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW));
        }
        session = new MediaSession(this, "YouGlideTubeLite");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (controller != null && !playing) {
                    controller.playPausePressed();
                } else if (player != null) {
                    if (player.getPlaybackState()
                            == Player.STATE_ENDED) {
                        sponsorSkipper.rearm();
                        player.seekTo(0);
                    }
                    player.play();
                    refreshFromPlayer();
                }
            }

            @Override
            public void onPause() {
                if (controller != null && playing) {
                    controller.playPausePressed();
                } else if (player != null) {
                    player.pause();
                    refreshFromPlayer();
                }
            }

            @Override
            public void onSkipToNext() {
                handleAction(ACTION_NEXT);
            }

            @Override
            public void onSkipToPrevious() {
                handleAction(ACTION_PREVIOUS);
            }

            @Override
            public void onSeekTo(long pos) {
                if (player != null) {
                    sponsorSkipper.noteUserSeek(pos);
                    player.seekTo(pos);
                    refreshFromPlayer();
                }
            }

            @Override
            public void onStop() {
                handleAction(ACTION_STOP);
            }

            @Override
            public boolean onMediaButtonEvent(Intent intent) {
                KeyEvent event = intent == null ? null
                        : (KeyEvent) intent.getParcelableExtra(
                                Intent.EXTRA_KEY_EVENT);
                if (event == null
                        || event.getAction() != KeyEvent.ACTION_DOWN) {
                    return super.onMediaButtonEvent(intent);
                }
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_MEDIA_PLAY:
                        onPlay();
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_PAUSE:
                        onPause();
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                    case KeyEvent.KEYCODE_HEADSETHOOK:
                        handleAction(ACTION_PLAY_PAUSE);
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_NEXT:
                        handleAction(ACTION_NEXT);
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                        handleAction(ACTION_PREVIOUS);
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_STOP:
                        handleAction(ACTION_STOP);
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                        if (player != null) {
                            long target = player.getCurrentPosition()
                                    + 10000;
                            sponsorSkipper.noteUserSeek(target);
                            player.seekTo(target);
                        }
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_REWIND:
                        if (player != null) {
                            long target = Math.max(0,
                                    player.getCurrentPosition()
                                            - 10000);
                            sponsorSkipper.noteUserSeek(target);
                            player.seekTo(target);
                        }
                        return true;
                    default:
                        return super.onMediaButtonEvent(intent);
                }
            }
        });
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setActive(true);
        refresh();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        registerContext(this);
        String action = intent == null ? null : intent.getAction();
        if (action != null) {
            // Works with or without a live controller: PiP and
            // notification taps after the activity is gone act on
            // the player directly, STOP releases and clears.
            handleAction(action);
            if (ACTION_STOP.equals(action)) {
                return START_NOT_STICKY;
            }
        }
        refresh();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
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

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void refresh() {
        updateSession();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateSession() {
        if (session == null) {
            return;
        }
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, channel)
                .putLong(MediaMetadata.METADATA_KEY_DURATION,
                        durationMs > 0 ? durationMs : -1);
        if (artwork != null) {
            metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork);
        }
        session.setMetadata(metadata.build());
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP;
        long livePosition = player != null
                ? Math.max(0, player.getCurrentPosition())
                : Math.max(0, positionMs);
        float liveSpeed = playing && player != null
                ? player.getPlaybackParameters().speed : 0f;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING
                                : PlaybackState.STATE_PAUSED,
                        livePosition, liveSpeed)
                .build());
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, WatchActivity.class);
        open.putExtra(WatchActivity.EXTRA_ID, videoId);
        open.putExtra(WatchActivity.EXTRA_TITLE, title);
        open.putExtra(WatchActivity.EXTRA_CHANNEL, channel);
        open.putExtra(WatchActivity.EXTRA_CHANNEL_ID, channelId);
        open.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR, channelAvatar);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent =
                PendingIntent.getActivity(this, 2002, open, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title.isEmpty() ? "YouGlideTube Lite" : title)
                .setContentText(channel)
                .setContentIntent(contentIntent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(playing)
                .setShowWhen(false);
        if (artwork != null) {
            builder.setLargeIcon(artwork);
        }
        builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_previous, "Previous",
                actionIntent(this, ACTION_PREVIOUS)).build());
        builder.addAction(new Notification.Action.Builder(
                playing ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play,
                playing ? "Pause" : "Play",
                actionIntent(this, ACTION_PLAY_PAUSE)).build());
        builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_next, "Next",
                actionIntent(this, ACTION_NEXT)).build());
        builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Stop",
                actionIntent(this, ACTION_STOP)).build());
        builder.setDeleteIntent(actionIntent(this, ACTION_STOP));
        Notification.MediaStyle style = new Notification.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2);
        if (session != null) {
            style.setMediaSession(session.getSessionToken());
        }
        builder.setStyle(style);
        return builder.build();
    }
}
