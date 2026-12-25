package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.HttpDataSource;
import io.github.shivytyahoo.youglidetube.lite.core.SegmentHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.DashBuilder;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.EngagementApi;
import io.github.shivytyahoo.youglidetube.lite.core.EngagementGuards;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.AccountExtras;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentsPage;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.Settings;
import io.github.shivytyahoo.youglidetube.lite.core.ShortsApi;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.core.History;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore;
import io.github.shivytyahoo.youglidetube.lite.ui.AvatarView;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Full-screen vertical Shorts feed for phone and TV, one light player.
 *
 * A single ExoPlayer and a single surface serve every page: swiping (or
 * D-pad up/down on TV) swaps the media source and
 * the overlay text, nothing else is built. The current Short autoplays
 * and loops. The next three Shorts are resolved ahead (streams,
 * overlay, poster) and the first seconds of the next two are
 * prefetched into the segment cache, so a swipe starts from memory
 * with the poster already up instead of paying a cold resolve plus
 * cold segment fetches; played segments stay cached write-through,
 * so loop restarts and swipes back are local too. Never a second
 * decoder, so RAM stays flat however far the feed scrolls. Quality
 * is Auto capped at display size, or the manual lock when set.
 *
 * Playback uses the same silent client ladder as Watch: if one client's
 * streams are refused, the next client is asked; only when every rung
 * fails does a plain Retry / Next box show.
 */
public final class ShortsActivity extends Activity {

    /** Optional seed: open Shorts at this video, feed follows from it. */
    public static final String EXTRA_SEED_ID = "seedId";
    public static final String EXTRA_SEED_TITLE = "seedTitle";
    public static final String EXTRA_SEED_CHANNEL = "seedChannel";
    public static final String EXTRA_SEED_CHANNEL_ID = "seedChannelId";
    public static final String EXTRA_SEED_CHANNEL_AVATAR = "seedChannelAvatar";

    private boolean tv;
    private final List<ShortsApi.Short> items = new ArrayList<ShortsApi.Short>();
    private int index = -1;
    private String continuation;
    private boolean loadingMore;
    private boolean pendingNext;
    private int generation;
    private int clientAttempt;
    private boolean progressiveTried;
    private PlayerResult lastResult;
    // Next Shorts resolved ahead of the swipe (id -> streams), plus
    // the ids whose resolve is still in flight. Kept across swipes
    // both ways so going back is instant too; trimmed to the window
    // around the current index.
    private final Map<String, PlayerResult> resolvedAhead =
            new java.util.LinkedHashMap<String, PlayerResult>();
    private final Set<String> resolvingAhead = new HashSet<String>();
    // Ids whose segment prefix may still be prefetched (next two);
    // read by the prefetch thread to cancel stale work on a swipe.
    private volatile String[] prefetchWantedIds = new String[0];
    private java.util.concurrent.ExecutorService prefetchPool;
    private boolean frameRendered;
    private final Runnable spinnerShow = new Runnable() {
        @Override
        public void run() {
            if (player != null && spinner != null
                    && player.getPlaybackState()
                            == Player.STATE_BUFFERING) {
                spinner.setVisibility(View.VISIBLE);
            }
        }
    };
    private boolean userPaused;
    private boolean wasPlaying;
    private long resumePositionMs;
    private long pendingSeekMs;
    /** Set only by restore paths so show() keeps their pending seek. */
    private boolean keepPendingSeek;
    private String historyRecordedId = "";
    private final Map<String, Integer> overlayAttempts =
            new HashMap<String, Integer>();
    // TV seek: left/right accumulate a target, committed after a pause
    // (or Centre), so holding/repeating the key is one seek, not ten.
    private long tvSeekTargetMs = -1;
    private final Runnable tvSeekCommit = new Runnable() {
        @Override
        public void run() {
            commitTvSeek();
        }
    };
    private final Runnable seekLabelHide = new Runnable() {
        @Override
        public void run() {
            if (seekTimeView != null && !scrubbing) {
                seekTimeView.setVisibility(View.GONE);
            }
        }
    };
    // Comments bottom sheet over the playing Short (never a new page:
    // opening Watch claimed and released this player, so Back landed
    // on a black Short that never resumed).
    private LinearLayout commentsSheet;
    private TextView commentsTitle;
    private TextView commentsStatus;
    private ProgressBar commentsSpinner;
    private ListView commentsList;
    private ShortsCommentsAdapter commentsAdapter;
    private EditText commentField;
    private final Button[] commentSortChips = new Button[4];
    private boolean commentsTimedOnly;
    private Button commentPostButton;
    private long commentsCountValue = -1;
    private String highlightCommentKey = "";
    private String pendingOwnText = "";
    private int pendingOwnRetries;
    private AccountExtras.CommentSession commentWriteSession;
    private final Map<String, AccountExtras.CommentSession>
            replyWriteSessions =
            new HashMap<String, AccountExtras.CommentSession>();
    private final List<String> commentSortTokens = new ArrayList<String>();
    private int commentSort;
    private boolean commentsOpen;
    private boolean commentsLoading;
    /** Bumped whenever the sheet changes video/sort: stale loads drop. */
    private int commentsGeneration;
    private int commentSortBeforeLoad;
    private final Map<String, String> replyContinuations =
            new HashMap<String, String>();
    private boolean commentsLoaded;
    private String commentsForId = "";
    private String commentsContinuation;
    private boolean sortReplacePending;
    // Survives activity recreation (system may destroy Shorts while
    // Watch/channel is on top): feed, index and position restore
    // instead of restarting from the first Short.
    private static List<ShortsApi.Short> savedItems;
    private static int savedIndex = -1;
    private static long savedPositionMs;
    private static String savedContinuation;

    /** Session like state per video: 1 liked, -1 disliked, absent neither. */
    private final Map<String, Integer> likeStates = new HashMap<String, Integer>();
    private final Map<String, Long> likeDeltas = new HashMap<String, Long>();
    /** Session subscribe state per channel, once known or toggled. */
    private final Map<String, Boolean> subStates = new HashMap<String, Boolean>();

    private ExoPlayer player;
    private FrameLayout root;
    private ImageView posterView;
    private SurfaceView surfaceView;
    private ProgressBar spinner;
    private SeekBar progressBar;
    private TextView seekTimeView;
    private boolean scrubbing;
    private DefaultTrackSelector trackSelector;
    private int lockedHeight;
    private TextView pausedView;
    private TextView titleView;
    private TextView metaView;
    private TextView audioView;
    private AvatarView metaAvatarView;
    private AvatarView channelAvatarView;
    private TextView channelButton;
    private Button subscribeButton;
    private IconButton likeButton;
    private IconButton dislikeButton;
    private IconButton commentsButton;
    private IconButton saveButton;
    private IconButton shareButton;
    private IconButton moreButton;
    private float playbackSpeed = 1f;
    private int loopRecoveryStage;
    private int loopWatchdogWaits;
    private final Runnable loopWatchdog = new Runnable() {
        @Override
        public void run() {
            recoverLoopFreeze();
        }
    };
    private TextView likeLabel;
    private TextView dislikeLabel;
    private TextView commentsLabel;
    private TextView saveLabel;
    private LinearLayout audioRow;
    private String chosenAudioLabel = "";
    private TextView subscribeBadge;
    private LinearLayout errorBox;
    private TextView errorText;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        tv = Ui.isTv(this);
        InnerTube.setAuth(Auth.get(this));
        // Shorts owns its own player; never let the background watch
        // player talk over it.
        if (PlaybackService.player != null && PlaybackService.player.isPlaying()) {
            PlaybackService.player.pause();
        }
        // Predictive back (targetSdk 36): Back closes the comments
        // sheet first, only then leaves Shorts.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    new android.window.OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            handleBack();
                        }
                    });
        }
        buildPlayer();
        setContentView(buildLayout());
        Ui.applySystemBarInsets(root);
        player.setVideoSurfaceView(surfaceView);
        root.requestFocus();
        handler.post(progressTick);
        loadInitial();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(tvSeekCommit);
        handler.removeCallbacks(loopWatchdog);
        tvSeekTargetMs = -1;
        if (player != null && PlaybackService.player == player) {
            wasPlaying = player.getPlayWhenReady();
            resumePositionMs = Math.max(0, player.getCurrentPosition());
            player.pause();
            savedItems = new ArrayList<ShortsApi.Short>(items);
            savedIndex = index;
            savedPositionMs = resumePositionMs;
            savedContinuation = continuation;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(progressTick);
        handler.post(progressTick);
        if (index < 0) {
            return;
        }
        if (player == null || PlaybackService.player != player) {
            // Another screen (Watch/channel) claimed the shared player
            // slot and released ours. Rebuild and resume the exact
            // same Short at the exact position instead of black.
            Diagnostics.log("Shorts player was released elsewhere; "
                    + "rebuilding at index=" + index
                    + " positionMs=" + resumePositionMs);
            buildPlayer();
            player.setVideoSurfaceView(surfaceView);
            pendingSeekMs = resumePositionMs;
            keepPendingSeek = true;
            if (posterView != null) {
                posterView.setVisibility(View.VISIBLE);
            }
            ShortsApi.Short item = current();
            if (item != null) {
                String poster = item.posterUrl.isEmpty()
                        ? item.item.thumbUrl() : item.posterUrl;
                ThumbLoader.get(this).load(posterView, poster,
                        Ui.dp(this, 360));
            }
            if (lastResult != null) {
                applyResult(lastResult, generation);
            } else {
                show(index);
            }
            return;
        }
        if (wasPlaying && !userPaused) {
            player.play();
        }
    }

    private void handleBack() {
        if (commentsOpen) {
            toggleCommentsSheet(false);
            return;
        }
        savedItems = null;
        savedIndex = -1;
        savedPositionMs = 0;
        finish();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    @Override
    protected void onDestroy() {
        generation++; // stale async results are dropped
        commentsGeneration++;
        prefetchWantedIds = new String[0];
        if (prefetchPool != null) {
            prefetchPool.shutdownNow();
            prefetchPool = null;
        }
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            player.pause();
            player.release();
            if (PlaybackService.player == player) {
                PlaybackService.player = null;
                PlaybackService.playerOwner = "";
            }
            player = null;
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // The comments sheet height was computed for the old screen;
        // recompute it for the new one or rotation leaves it covering
        // the whole video (or a thin strip).
        resizeCommentsSheet();
        if (player != null && root != null) {
            // Root has not re-measured yet; refit on the next frame.
            root.post(new Runnable() {
                @Override
                public void run() {
                    if (player == null) {
                        return;
                    }
                    VideoSize current = player.getVideoSize();
                    if (current != null && current.width > 0) {
                        fitSurface(current.width, current.height,
                                current.pixelWidthHeightRatio);
                    }
                }
            });
        }
    }

    private void resizeCommentsSheet() {
        if (commentsSheet == null) {
            return;
        }
        android.util.DisplayMetrics metrics =
                getResources().getDisplayMetrics();
        int sheetHeight = (int) (metrics.heightPixels
                * (tv ? 0.72f : 0.62f));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                tv ? Math.min(Ui.dp(this, 640), metrics.widthPixels)
                        : ViewGroup.LayoutParams.MATCH_PARENT,
                sheetHeight);
        params.gravity = Gravity.BOTTOM
                | (tv ? Gravity.END : Gravity.CENTER_HORIZONTAL);
        commentsSheet.setLayoutParams(params);
    }

    // ---------------------------------------------------------------- player

    private void buildPlayer() {
        trackSelector = new DefaultTrackSelector(this,
                new AdaptiveTrackSelection.Factory(2000, 15000, 15000, 0.8f));
        lockedHeight = getSharedPreferences("lite", MODE_PRIVATE)
                .getInt("shorts_quality_height", 0);
        applyShortsQuality();
        // Start on the first half-second banked, keep loading until
        // a minute is buffered (most Shorts whole, so the loop is
        // already local), and let time win over the byte cap: the
        // old size-first cap stopped loading early and every loop
        // restart re-fetched over a slow first-byte link.
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(15000, 60000, 500, 1200)
                .setTargetBufferBytes(40 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        // Start Auto at the rung the prefetch banked (top rung at
        // display size, lightest stream per height) instead of
        // climbing from a low rung mid-Short; the meter still steps
        // down if the link cannot hold it. A manual lock is bound
        // by applyShortsQuality either way.
        DefaultBandwidthMeter bandwidthMeter = new DefaultBandwidthMeter.Builder(this)
                .setInitialBitrateEstimate(10_000_000L)
                .build();
        player = new ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setBandwidthMeter(bandwidthMeter)
                .build();
        PlaybackService.claimPlayer(player, "shorts");
        playbackSpeed = Settings.playbackSpeed(this);
        player.setPlaybackSpeed(playbackSpeed);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (spinner == null) {
                    return;
                }
                if (state == Player.STATE_BUFFERING) {
                    // Poster / last frame covers a short stall; only
                    // a real wait earns a spinner, so brief segment
                    // gaps never flash one over the video.
                    handler.removeCallbacks(spinnerShow);
                    handler.postDelayed(spinnerShow,
                            frameRendered ? 900 : 650);
                } else {
                    handler.removeCallbacks(spinnerShow);
                    spinner.setVisibility(View.GONE);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (pausedView != null) {
                    pausedView.setVisibility(isPlaying || !userPaused
                            ? View.GONE : View.VISIBLE);
                }
                if (isPlaying) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                fallback(error.getMessage(), generation);
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
                fitSurface(size.width, size.height, size.pixelWidthHeightRatio);
            }

            @Override
            public void onPositionDiscontinuity(
                    Player.PositionInfo oldPosition,
                    Player.PositionInfo newPosition, int reason) {
                // A loop restart is an auto transition back to the
                // start. Arm the freeze watchdog for it; a healthy
                // loop renders a frame well inside the window and
                // the watchdog stands down without touching playback.
                if (reason
                        == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    frameRendered = false;
                    loopRecoveryStage = 0;
                    loopWatchdogWaits = 0;
                    handler.removeCallbacks(loopWatchdog);
                    handler.postDelayed(loopWatchdog, 800);
                }
            }

            @Override
            public void onRenderedFirstFrame() {
                frameRendered = true;
                handler.removeCallbacks(loopWatchdog);
                handler.removeCallbacks(spinnerShow);
                if (spinner != null) {
                    spinner.setVisibility(View.GONE);
                }
                if (posterView != null) {
                    posterView.setVisibility(View.GONE);
                }
            }
        });
    }

    /**
     * Loop freeze recovery: audio keeps playing over a frozen last
     * frame after some loop restarts. First rebind the surface; if
     * still no frame renders, seek to the current spot and toggle
     * play. Only runs when no frame arrived after a loop restart,
     * so normal looping is never disturbed.
     */
    private void recoverLoopFreeze() {
        if (player == null || surfaceView == null || frameRendered
                || userPaused || !player.getPlayWhenReady()) {
            return;
        }
        if (!player.isPlaying()) {
            // Still buffering after the loop restart: wait a few
            // more beats and judge once it is actually playing.
            if (player.getPlaybackState() == Player.STATE_BUFFERING
                    && loopWatchdogWaits < 6) {
                loopWatchdogWaits++;
                handler.postDelayed(loopWatchdog, 800);
            }
            return;
        }
        if (loopRecoveryStage == 0) {
            loopRecoveryStage = 1;
            Diagnostics.log("Shorts loop freeze: rebinding surface");
            player.clearVideoSurfaceView(surfaceView);
            player.setVideoSurfaceView(surfaceView);
            handler.postDelayed(loopWatchdog, 800);
            return;
        }
        loopRecoveryStage = 2;
        Diagnostics.log("Shorts loop freeze: seek and play toggle");
        player.seekTo(Math.max(0, player.getCurrentPosition()));
        player.setPlayWhenReady(false);
        if (!userPaused) {
            player.setPlayWhenReady(true);
        }
    }

    /** Contain-fit the surface in the screen; portrait fills, TV pillarboxes. */
    private void fitSurface(int videoWidth, int videoHeight, float pixelRatio) {
        if (videoWidth <= 0 || videoHeight <= 0 || root == null
                || surfaceView == null
                || root.getWidth() == 0 || root.getHeight() == 0) {
            return;
        }
        float aspect = (videoWidth * pixelRatio) / videoHeight;
        int availableWidth = root.getWidth()
                - root.getPaddingLeft() - root.getPaddingRight();
        int availableHeight = root.getHeight()
                - root.getPaddingTop() - root.getPaddingBottom();
        int width = availableWidth;
        int height = (int) (width / aspect);
        if (height > availableHeight) {
            height = availableHeight;
            width = (int) (height * aspect);
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
        params.gravity = Gravity.CENTER;
        surfaceView.setLayoutParams(params);
    }

    private void updateProgress() {
        // While a TV seek target is pending the bar shows the
        // target; the tick must not fight it back to the position.
        if (player == null || progressBar == null || scrubbing
                || tvSeekTargetMs >= 0) {
            return;
        }
        long duration = player.getDuration();
        if (duration > 0) {
            progressBar.setProgress(
                    (int) (1000L * player.getCurrentPosition() / duration));
            progressBar.setSecondaryProgress((int) (1000L
                    * player.getBufferedPosition() / duration));
        } else {
            progressBar.setProgress(0);
        }
    }

    // ------------------------------------------------------------------ feed

    private void loadInitial() {
        spinner.setVisibility(View.VISIBLE);
        String seedId = getIntent().getStringExtra(EXTRA_SEED_ID);
        if (seedId != null && seedId.length() == 11) {
            VideoItem seed = new VideoItem(seedId,
                    emptyIfNull(getIntent().getStringExtra(EXTRA_SEED_TITLE)),
                    emptyIfNull(getIntent().getStringExtra(EXTRA_SEED_CHANNEL)),
                    "", "");
            seed.channelId = emptyIfNull(
                    getIntent().getStringExtra(EXTRA_SEED_CHANNEL_ID));
            seed.channelAvatarUrl = emptyIfNull(
                    getIntent().getStringExtra(EXTRA_SEED_CHANNEL_AVATAR));
            items.add(new ShortsApi.Short(seed));
            show(0);
            ShortsApi.feedFromVideo(seedId, new InnerTube.Callback<ShortsApi.Page>() {
                @Override
                public void onResult(ShortsApi.Page page) {
                    if (isFinishing() || isDestroyed()) { return; }
                    append(page);
                    maybeLoadMore();
                }

                @Override
                public void onError(String message) {
                    // The seed still plays; fill the feed the plain way.
                    loadMore();
                }
            });
            return;
        }
        if (savedItems != null && !savedItems.isEmpty()
                && savedIndex >= 0 && savedIndex < savedItems.size()) {
            items.addAll(savedItems);
            continuation = savedContinuation;
            pendingSeekMs = savedPositionMs;
            keepPendingSeek = true;
            Diagnostics.log("Shorts restored saved feed index="
                    + savedIndex + " positionMs=" + savedPositionMs);
            show(savedIndex);
            maybeLoadMore();
            return;
        }
        ShortsApi.feed(null, new InnerTube.Callback<ShortsApi.Page>() {
            @Override
            public void onResult(ShortsApi.Page page) {
                if (isFinishing() || isDestroyed()) { return; }
                append(page);
                if (items.isEmpty()) {
                    showError("No Shorts returned.");
                    return;
                }
                show(0);
            }

            @Override
            public void onError(String message) {
                showError("Shorts could not be loaded.\n" + message);
            }
        });
    }

    private void append(ShortsApi.Page page) {
        Set<String> seen = new HashSet<String>();
        for (ShortsApi.Short item : items) {
            seen.add(item.item.id);
        }
        for (ShortsApi.Short item : page.shorts) {
            if (io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                    .aiFilterEnabled(this)
                    && io.github.shivytyahoo.youglidetube.lite.core
                            .DiscoveryApi.isAiLabelled(item.item)) {
                continue;
            }
            if (seen.add(item.item.id)) {
                items.add(item);
            }
        }
        continuation = page.continuation;
    }

    private void maybeLoadMore() {
        if (continuation != null && !loadingMore
                && index >= items.size() - 6) {
            loadMore();
        }
    }

    private void loadMore() {
        if (loadingMore || continuation == null) {
            return;
        }
        loadingMore = true;
        final String token = continuation;
        ShortsApi.feed(token, new InnerTube.Callback<ShortsApi.Page>() {
            @Override
            public void onResult(ShortsApi.Page page) {
                if (isFinishing() || isDestroyed()) { return; }
                loadingMore = false;
                int before = items.size();
                append(page);
                if (index >= 0) {
                    prefetchAhead();
                }
                if (pendingNext) {
                    pendingNext = false;
                    if (index + 1 < items.size()) {
                        show(index + 1);
                        return;
                    }
                }
                if (items.size() == before && continuation != null
                        && index >= items.size() - 6) {
                    // A page of duplicates/ads only; keep the feed moving.
                    maybeLoadMore();
                }
            }

            @Override
            public void onError(String message) {
                loadingMore = false;
                if (pendingNext) {
                    pendingNext = false;
                    spinner.setVisibility(View.GONE);
                    toast("More Shorts could not be loaded.");
                }
                Diagnostics.log("Shorts page failed: " + message);
            }
        });
    }

    // -------------------------------------------------------------- playback

    private ShortsApi.Short current() {
        return index >= 0 && index < items.size() ? items.get(index) : null;
    }

    private void show(int newIndex) {
        if (newIndex < 0 || newIndex >= items.size()) {
            return;
        }
        index = newIndex;
        if (commentsOpen) {
            toggleCommentsSheet(false);
        }
        // A pending seek belongs to the Short it was saved for; a
        // fresh swipe must never land mid-video. Restore paths opt in.
        if (!keepPendingSeek) {
            pendingSeekMs = 0;
        }
        keepPendingSeek = false;
        tvSeekTargetMs = -1;
        chosenAudioLabel = "";
        handler.removeCallbacks(tvSeekCommit);
        handler.removeCallbacks(loopWatchdog);
        scrubbing = false;
        if (seekTimeView != null) {
            seekTimeView.setVisibility(View.GONE);
        }
        resumePositionMs = 0;
        final int gen = ++generation;
        clientAttempt = 0;
        progressiveTried = false;
        lastResult = null;
        userPaused = false;
        frameRendered = false;
        ShortsApi.Short item = current();
        errorBox.setVisibility(View.GONE);
        pausedView.setVisibility(View.GONE);
        spinner.setVisibility(View.GONE);
        handler.removeCallbacks(spinnerShow);
        handler.postDelayed(spinnerShow, 650);
        progressBar.setProgress(0);
        posterView.setVisibility(View.VISIBLE);
        String poster = item.posterUrl.isEmpty()
                ? item.item.thumbUrl() : item.posterUrl;
        ThumbLoader.get(this).load(posterView, poster, Ui.dp(this, 360));
        applyMetaToViews();
        ensureOverlay(item);
        if (!item.item.id.equals(historyRecordedId)) {
            historyRecordedId = item.item.id;
            History.add(this, item.item);
        }
        maybeLoadMore();
        trimResolvedAhead();
        PlayerResult ahead = resolvedAhead.get(item.item.id);
        Diagnostics.log("Shorts show index=" + index
                + " resolvedAhead=" + (ahead != null)
                + " resolving=" + resolvingAhead.contains(item.item.id));
        if (ahead != null) {
            applyResult(ahead, gen);
        } else if (resolvingAhead.contains(item.item.id)) {
            // Its prefetch resolve is already in flight; that
            // callback applies the result (or starts the ladder on
            // failure) instead of firing a duplicate resolve.
        } else {
            startPlayback(0, gen);
        }
        prefetchAhead();
        // Warm this Short's comments while it plays; the sheet then
        // opens instantly from cache.
        InnerTube.prefetchComments(item.item.id);
    }

    /** Keep only the window around the current Short resolved. */
    private void trimResolvedAhead() {
        Set<String> keep = new HashSet<String>();
        for (int i = Math.max(0, index - 2);
                i < Math.min(items.size(), index + 5); i++) {
            keep.add(items.get(i).item.id);
        }
        resolvedAhead.keySet().retainAll(keep);
    }

    private void startPlayback(final int attempt, final int gen) {
        clientAttempt = attempt;
        final ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        InnerTube.player(item.item.id, attempt, new InnerTube.Callback<PlayerResult>() {
            @Override
            public void onResult(PlayerResult result) {
                if (isFinishing() || isDestroyed()) { return; }
                if (gen != generation) {
                    return; // Swiped away while resolving.
                }
                applyResult(result, gen);
            }

            @Override
            public void onError(String message) {
                if (gen == generation) {
                    fallback(message, gen);
                }
            }
        });
    }

    private void applyResult(PlayerResult result, int gen) {
        if (gen != generation || result == null || player == null
                || isFinishing() || isDestroyed()) {
            return; // player released / swiped away while resolving
        }
        lastResult = result;
        ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        if (item.item.title.isEmpty() && result.title != null) {
            item.item.title = result.title;
        }
        if (item.item.channel.isEmpty() && result.author != null) {
            item.item.channel = result.author;
        }
        if (item.item.channelId.isEmpty() && result.channelId != null) {
            item.item.channelId = result.channelId;
        }
        applyMetaToViews();
        // Re-record now the real title/channel are known.
        History.add(this, item.item);
        // Clamp a manual lock to the nearest rendition this Short
        // actually has before the source starts selecting tracks.
        applyShortsQuality();
        HttpDataSource.Factory httpFactory = new SegmentHttpDataSource.Factory(result.clientUserAgent, true);
        DashManifest manifest = DashBuilder.build(result);
        MediaSource source;
        if (manifest != null) {
            source = new DashMediaSource.Factory(httpFactory)
                            .setLoadErrorHandlingPolicy(new io.github.shivytyahoo.youglidetube.lite.core.FastFailLoadErrorPolicy())
                    .createMediaSource(manifest,
                            MediaItem.fromUri(Uri.parse("lite://shorts/" + item.item.id)));
        } else if (!result.progressive.isEmpty()) {
            progressiveTried = true;
            source = progressiveSource(httpFactory, result);
        } else {
            fallback("No adaptive streams", gen);
            return;
        }
        player.setMediaSource(source);
        if (pendingSeekMs > 0) {
            player.seekTo(pendingSeekMs);
            pendingSeekMs = 0;
        }
        player.prepare();
        player.setPlayWhenReady(!userPaused);
        prefetchAhead();
        scheduleSegmentPrefetch(0);
    }

    private MediaSource progressiveSource(HttpDataSource.Factory httpFactory,
                                          PlayerResult result) {
        StreamFormat best = chosenProgressive(result);
        return new ProgressiveMediaSource.Factory(httpFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse(best.url)));
    }

    /** The progressive rendition playback would pick (lock respected). */
    private StreamFormat chosenProgressive(PlayerResult result) {
        StreamFormat best = null;
        if (lockedHeight > 0) {
            // Manual lock on the progressive path too: nearest
            // rendition by short side, never a silent step-down to
            // the smallest or a jump to the largest.
            int bestDiff = Integer.MAX_VALUE;
            for (StreamFormat f : result.progressive) {
                int diff = Math.abs(shortSide(f) - lockedHeight);
                if (best == null || diff < bestDiff
                        || (diff == bestDiff
                                && shortSide(f) > shortSide(best))) {
                    best = f;
                    bestDiff = diff;
                }
            }
        } else {
            for (StreamFormat f : result.progressive) {
                if (f.width > 1080 || f.height > 1920) {
                    continue;
                }
                if (best == null || f.height > best.height) {
                    best = f;
                }
            }
            if (best == null) {
                for (StreamFormat f : result.progressive) {
                    if (best == null || f.height < best.height) {
                        best = f;
                    }
                }
            }
        }
        return best;
    }

    /** Quality identity of a rendition: its short side (1080 for 1080x1920). */
    private static int shortSide(StreamFormat f) {
        if (f.width > 0 && f.height > 0) {
            return Math.min(f.width, f.height);
        }
        return Math.max(f.width, f.height);
    }

    /** Silent ladder: next client, then progressive, then Retry / Next. */
    private void fallback(String reason, int gen) {
        if (gen != generation || player == null) {
            return;
        }
        if (clientAttempt + 1 < InnerTube.playerClientCount()) {
            startPlayback(clientAttempt + 1, gen);
            return;
        }
        if (!progressiveTried && lastResult != null
                && !lastResult.progressive.isEmpty()) {
            progressiveTried = true;
            HttpDataSource.Factory httpFactory = new SegmentHttpDataSource.Factory(lastResult.clientUserAgent, true);
            player.setMediaSource(progressiveSource(httpFactory, lastResult));
            if (pendingSeekMs > 0) {
                player.seekTo(pendingSeekMs);
                pendingSeekMs = 0;
            }
            player.prepare();
            player.setPlayWhenReady(!userPaused);
            return;
        }
        showError("This Short could not be played.\n"
                + (reason == null ? "" : reason));
    }

    private void showError(String message) {
        handler.removeCallbacks(spinnerShow);
        spinner.setVisibility(View.GONE);
        errorText.setText(message);
        errorBox.setVisibility(View.VISIBLE);
        if (tv) {
            View retry = errorBox.findViewWithTag("retry");
            if (retry != null) {
                retry.requestFocus();
            }
        }
    }

    /**
     * Resolve the next three Shorts ahead of the swipe: streams,
     * overlay and poster, so landing on one is a source swap, not a
     * cold resolve. Segment prefixes for the next two follow once
     * the current Short has a buffer cushion (see below). No second
     * player or decoder is ever created.
     */
    private void prefetchAhead() {
        List<String> wanted = new ArrayList<String>();
        for (int offset = 1; offset <= 3; offset++) {
            if (index + offset >= items.size()) {
                break;
            }
            final ShortsApi.Short item = items.get(index + offset);
            final String id = item.item.id;
            if (offset <= 2) {
                wanted.add(id);
            }
            ensureOverlay(item);
            String poster = item.posterUrl.isEmpty()
                    ? item.item.thumbUrl() : item.posterUrl;
            ThumbLoader.get(this).preload(poster, Ui.dp(this, 360));
            if (resolvedAhead.containsKey(id)
                    || resolvingAhead.contains(id)) {
                continue;
            }
            resolvingAhead.add(id);
            InnerTube.player(id, 0,
                    new InnerTube.Callback<PlayerResult>() {
                @Override
                public void onResult(PlayerResult result) {
                    resolvingAhead.remove(id);
                    if (isFinishing() || isDestroyed()) { return; }
                    resolvedAhead.put(id, result);
                    trimResolvedAhead();
                    ShortsApi.Short cur = current();
                    if (cur != null && id.equals(cur.item.id)
                            && lastResult == null) {
                        // Swiped here while it was resolving; play
                        // it now instead of resolving a second time.
                        applyResult(result, generation);
                        return;
                    }
                    scheduleSegmentPrefetch(0);
                }

                @Override
                public void onError(String message) {
                    resolvingAhead.remove(id);
                    if (isFinishing() || isDestroyed()) { return; }
                    ShortsApi.Short cur = current();
                    if (cur != null && id.equals(cur.item.id)
                            && lastResult == null) {
                        // The ladder runs normally from here.
                        startPlayback(0, generation);
                    }
                }
            });
        }
        prefetchWantedIds = wanted.toArray(new String[0]);
    }

    private boolean segmentPrefetchPending;

    /**
     * Bank the first seconds of the next two Shorts in the segment
     * cache, but only once the current Short is safely buffered —
     * prefetch must never steal the link from what is playing.
     * Retries for a few seconds while the cushion builds.
     */
    private void scheduleSegmentPrefetch(final int attempt) {
        if (segmentPrefetchPending || isFinishing() || isDestroyed()) {
            return;
        }
        segmentPrefetchPending = true;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                segmentPrefetchPending = false;
                if (player == null || isFinishing() || isDestroyed()) {
                    return;
                }
                long cushion = player.getBufferedPosition()
                        - player.getCurrentPosition();
                long duration = player.getDuration();
                boolean banked = cushion >= 6000
                        || (duration > 0 && player.getBufferedPosition()
                                >= duration - 1000);
                if (!banked && attempt < 8) {
                    scheduleSegmentPrefetch(attempt + 1);
                    return;
                }
                if (!banked) {
                    return;
                }
                for (int offset = 1; offset <= 2; offset++) {
                    if (index + offset >= items.size()) {
                        break;
                    }
                    String id = items.get(index + offset).item.id;
                    PlayerResult result = resolvedAhead.get(id);
                    if (result != null) {
                        enqueueSegmentPrefetch(id, result);
                    }
                }
            }
        }, 900);
    }

    private void enqueueSegmentPrefetch(final String id,
                                        final PlayerResult result) {
        if (prefetchPool == null) {
            prefetchPool = java.util.concurrent.Executors
                    .newSingleThreadExecutor();
        }
        prefetchPool.execute(new Runnable() {
            @Override
            public void run() {
                SegmentHttpDataSource.CancelCheck cancel =
                        new SegmentHttpDataSource.CancelCheck() {
                    @Override
                    public boolean cancelled() {
                        // A swipe moved the window: this Short is
                        // playing now or no longer next — stop and
                        // let playback / the new next Shorts use
                        // the link.
                        for (String wanted : prefetchWantedIds) {
                            if (wanted.equals(id)) {
                                return false;
                            }
                        }
                        return true;
                    }
                };
                if (cancel.cancelled()) {
                    return;
                }
                long videoBytes = 0;
                long audioBytes = 0;
                StreamFormat video = prefetchVideoFormat(result);
                if (video != null) {
                    videoBytes = SegmentHttpDataSource.prefetchPrefix(
                            video.url, result.clientUserAgent,
                            prefixBytes(video, 512 * 1024,
                                    6 * 1024 * 1024), cancel);
                }
                StreamFormat audio = prefetchAudioFormat(result);
                if (audio != null && !cancel.cancelled()) {
                    audioBytes = SegmentHttpDataSource.prefetchPrefix(
                            audio.url, result.clientUserAgent,
                            prefixBytes(audio, 128 * 1024,
                                    640 * 1024), cancel);
                }
                if (videoBytes > 0 || audioBytes > 0) {
                    Diagnostics.log("Shorts prefix banked id=" + id
                            + " videoKB=" + (videoBytes / 1024)
                            + " audioKB=" + (audioBytes / 1024));
                }
            }
        });
    }

    /** First-seconds byte count for a format, index range included. */
    private static long prefixBytes(StreamFormat format, long min,
                                    long max) {
        long bytes = format.bitrate > 0
                ? format.bitrate / 8 * 7 : min;
        if (format.indexEnd > 0) {
            bytes = Math.max(bytes, format.indexEnd + 1 + 128 * 1024);
        }
        return Math.max(min, Math.min(max, bytes));
    }

    /**
     * The video rendition playback will start on: the manual lock's
     * nearest rung, else the highest rung at display size — always
     * the lightest stream of that height (DashBuilder ladder).
     */
    private StreamFormat prefetchVideoFormat(PlayerResult result) {
        List<StreamFormat> ladder = DashBuilder.videoLadder(result);
        if (ladder.isEmpty()) {
            return result.progressive.isEmpty()
                    ? null : chosenProgressive(result);
        }
        if (lockedHeight > 0) {
            StreamFormat best = null;
            int bestDiff = Integer.MAX_VALUE;
            for (StreamFormat f : ladder) {
                int diff = Math.abs(shortSide(f) - lockedHeight);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = f;
                }
            }
            return best;
        }
        android.util.DisplayMetrics metrics =
                getResources().getDisplayMetrics();
        int displayShort = Math.min(metrics.widthPixels,
                metrics.heightPixels);
        for (StreamFormat f : ladder) {
            if (shortSide(f) <= displayShort) {
                return f;
            }
        }
        return ladder.get(ladder.size() - 1);
    }

    /** Default audio track's top rendition, as playback picks it. */
    private StreamFormat prefetchAudioFormat(PlayerResult result) {
        StreamFormat fallback = null;
        for (List<StreamFormat> track
                : DashBuilder.audioTracks(result).values()) {
            if (track.isEmpty()) {
                continue;
            }
            if (fallback == null) {
                fallback = track.get(0);
            }
            for (StreamFormat f : track) {
                if (f.audioIsDefault) {
                    return track.get(0);
                }
            }
        }
        return fallback;
    }

    private void ensureOverlay(final ShortsApi.Short item) {
        if (item.overlayLoaded) {
            return;
        }
        item.overlayLoaded = true;
        ShortsApi.overlay(item, new InnerTube.Callback<ShortsApi.Short>() {
            @Override
            public void onResult(ShortsApi.Short result) {
                if (isFinishing() || isDestroyed()) { return; }
                overlayAttempts.remove(item.item.id);
                if (!likeStates.containsKey(item.item.id)) {
                    if ("LIKE".equals(item.likeStatus)) {
                        likeStates.put(item.item.id, 1);
                        syncLikedList(item, true);
                    } else if ("DISLIKE".equals(item.likeStatus)) {
                        likeStates.put(item.item.id, -1);
                    }
                }
                if (item.subscribed != null
                        && !item.item.channelId.isEmpty()
                        && !subStates.containsKey(item.item.channelId)) {
                    subStates.put(item.item.channelId, item.subscribed);
                }
                if (item == current()) {
                    applyMetaToViews();
                }
            }

            @Override
            public void onError(String message) {
                Diagnostics.log("Shorts overlay failed: " + message);
                // Retry a few times instead of leaving like/comment
                // counts and subscribe state blank for this Short.
                item.overlayLoaded = false;
                Integer attempts = overlayAttempts.get(item.item.id);
                int count = attempts == null ? 1 : attempts + 1;
                overlayAttempts.put(item.item.id, count);
                if (count <= 3 && !isFinishing() && !isDestroyed()) {
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()
                                    && items.contains(item)) {
                                ensureOverlay(item);
                            }
                        }
                    }, 2000L * count);
                }
            }
        });
    }

    // ------------------------------------------------------------ navigation

    private void next() {
        if (index + 1 < items.size()) {
            show(index + 1);
        } else if (continuation != null) {
            pendingNext = true;
            spinner.setVisibility(View.VISIBLE);
            loadMore();
        } else {
            Ui.safeToast(ShortsActivity.this, "No more Shorts", android.widget.Toast.LENGTH_SHORT);
        }
    }

    private void previous() {
        if (index > 0) {
            show(index - 1);
        } else {
            Ui.safeToast(ShortsActivity.this, "First Short", android.widget.Toast.LENGTH_SHORT);
        }
    }

    private void togglePlay() {
        if (player == null || current() == null) {
            return;
        }
        userPaused = player.getPlayWhenReady();
        player.setPlayWhenReady(!userPaused);
        pausedView.setVisibility(userPaused ? View.VISIBLE : View.GONE);
    }

    private static boolean isDescendant(View view, View ancestor) {
        View node = view;
        while (node != null) {
            if (node == ancestor) {
                return true;
            }
            android.view.ViewParent parent = node.getParent();
            node = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private boolean isRailFocus(View focus) {
        return focus != null && (focus == likeButton
                || focus == dislikeButton || focus == commentsButton
                || focus == saveButton || focus == shareButton
                || focus == moreButton
                || focus == channelAvatarView);
    }

    private boolean isMetaFocus(View focus) {
        return focus != null && (focus == channelButton
                || focus == subscribeButton || focus == audioRow);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (commentsOpen) {
            // Sheet owns the remote: D-pad moves in the list/chips,
            // Back closes the sheet, Short never changes underneath.
            // Focus must not escape to the rail/meta behind it.
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                toggleCommentsSheet(false);
                return true;
            }
            if (tv && event.getAction() == KeyEvent.ACTION_DOWN
                    && commentsSheet != null) {
                int code = event.getKeyCode();
                boolean arrow = code == KeyEvent.KEYCODE_DPAD_LEFT
                        || code == KeyEvent.KEYCODE_DPAD_RIGHT
                        || code == KeyEvent.KEYCODE_DPAD_UP
                        || code == KeyEvent.KEYCODE_DPAD_DOWN;
                boolean centre = code == KeyEvent.KEYCODE_DPAD_CENTER
                        || code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
                View focus = getCurrentFocus();
                if ((arrow || centre)
                        && !isDescendant(focus, commentsSheet)) {
                    if (commentsList != null) {
                        commentsList.requestFocus();
                    }
                    return true;
                }
                if (arrow && focus instanceof android.widget.EditText
                        && code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    // The composer sits at the sheet foot: Down stays
                    // in the sheet instead of escaping behind it.
                    // Left/Right keep moving the text cursor.
                    return true;
                }
                if (arrow && focus != null
                        && !(focus instanceof android.widget.EditText)) {
                    int direction = code == KeyEvent.KEYCODE_DPAD_LEFT
                            ? View.FOCUS_LEFT
                            : code == KeyEvent.KEYCODE_DPAD_RIGHT
                            ? View.FOCUS_RIGHT
                            : code == KeyEvent.KEYCODE_DPAD_UP
                            ? View.FOCUS_UP : View.FOCUS_DOWN;
                    View next = commentsSheet.focusSearch(focus, direction);
                    if (next == null || next == focus
                            || !isDescendant(next, commentsSheet)) {
                        return true; // edge: stay in the sheet
                    }
                    next.requestFocus();
                    return true;
                }
            }
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    // While the action rail is focused, Up/Down move
                    // within the rail (Dislike/Comments/Share must be
                    // reachable); from the video, or from the bottom
                    // of the rail/seek bar where focus search has
                    // nowhere to go, Down changes the Short instead
                    // of going dead.
                    if (tv && getCurrentFocus() != null
                            && getCurrentFocus() != root
                            && root.focusSearch(getCurrentFocus(),
                                    View.FOCUS_DOWN) != null) {
                        break;
                    }
                    next();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                case KeyEvent.KEYCODE_PAGE_DOWN:
                    next();
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    // Up from Like (rail top) goes to the previous
                    // Short, never up to the top-bar Close.
                    if (tv && likeButton != null
                            && getCurrentFocus() == likeButton) {
                        previous();
                        return true;
                    }
                    if (tv && getCurrentFocus() != null
                            && getCurrentFocus() != root
                            && root.focusSearch(getCurrentFocus(),
                                    View.FOCUS_UP) != null) {
                        break;
                    }
                    previous();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                case KeyEvent.KEYCODE_PAGE_UP:
                    previous();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_SPACE:
                    togglePlay();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    // Right from the meta row lands on the rail.
                    if (tv && isMetaFocus(getCurrentFocus())
                            && likeButton != null) {
                        likeButton.requestFocus();
                        return true;
                    }
                    if (tv && progressBar != null
                            && getCurrentFocus() == progressBar) {
                        nudgeTvSeek(10000);
                        return true;
                    }
                    if (tv && likeButton != null
                            && (getCurrentFocus() == root
                                    || getCurrentFocus() == null)) {
                        likeButton.requestFocus();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    // Left from the rail lands on Subscribe (or the
                    // channel name when Subscribe is not showing).
                    if (tv && isRailFocus(getCurrentFocus())) {
                        View target = subscribeButton != null
                                && subscribeButton.getVisibility()
                                        == View.VISIBLE
                                ? subscribeButton : channelButton;
                        if (target != null) {
                            target.requestFocus();
                            return true;
                        }
                    }
                    if (tv && progressBar != null
                            && getCurrentFocus() == progressBar) {
                        nudgeTvSeek(-10000);
                        return true;
                    }
                    if (tv && getCurrentFocus() != root
                            && getCurrentFocus() != progressBar) {
                        root.requestFocus();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    nudgeTvSeek(10000);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    nudgeTvSeek(-10000);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (tvSeekTargetMs >= 0) {
                        handler.removeCallbacks(tvSeekCommit);
                        commitTvSeek();
                        return true;
                    }
                    // A focused rail control clicks; anywhere else, pause.
                    View focus = getCurrentFocus();
                    if (focus == null || focus == root
                            || !focus.isClickable()) {
                        togglePlay();
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private float touchDownY;
    private float touchDownX;
    private long touchDownAt;
    private int touchPointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean swipeIntercepting;
    private VelocityTracker velocityTracker;

    private void recycleVelocity() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    /**
     * Vertical swipe anywhere on the video (not just bare surface):
     * touches pass through untouched until movement beats the touch
     * slop and is clearly vertical, then the swipe is intercepted
     * (children get ACTION_CANCEL) and distance/velocity on release
     * decide next/previous. The seek bar strip and the comments
     * sheet never start a swipe.
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (commentsOpen || root == null) {
            recycleVelocity();
            swipeIntercepting = false;
            return super.dispatchTouchEvent(event);
        }
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDownY = event.getY();
                touchDownX = event.getX();
                touchDownAt = event.getEventTime();
                touchPointerId = event.getPointerId(0);
                swipeIntercepting = false;
                recycleVelocity();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(event);
                return super.dispatchTouchEvent(event);
            case MotionEvent.ACTION_MOVE: {
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                }
                int pointer = event.findPointerIndex(touchPointerId);
                if (pointer < 0) {
                    return super.dispatchTouchEvent(event);
                }
                float dy = event.getY(pointer) - touchDownY;
                float dx = event.getX(pointer) - touchDownX;
                boolean seekStrip = touchDownY
                        > root.getHeight() - Ui.dp(this, 44);
                if (!swipeIntercepting && !seekStrip
                        && Math.abs(dy) > slop
                        && Math.abs(dy) > Math.abs(dx) * 1.2f) {
                    swipeIntercepting = true;
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    return true;
                }
                if (swipeIntercepting) {
                    return true;
                }
                return super.dispatchTouchEvent(event);
            }
            case MotionEvent.ACTION_UP: {
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                    velocityTracker.computeCurrentVelocity(1000);
                }
                float velocityY = velocityTracker == null ? 0
                        : velocityTracker.getYVelocity(touchPointerId);
                float dy = event.getY() - touchDownY;
                float dx = event.getX() - touchDownX;
                boolean wasIntercepting = swipeIntercepting;
                swipeIntercepting = false;
                touchPointerId = MotionEvent.INVALID_POINTER_ID;
                recycleVelocity();
                if (wasIntercepting) {
                    int threshold = Ui.dp(this, 72);
                    float fling = Ui.dp(this, 650);
                    if (dy < -threshold
                            || (dy < -slop && velocityY < -fling)) {
                        next();
                    } else if (dy > threshold
                            || (dy > slop && velocityY > fling)) {
                        previous();
                    }
                    return true;
                }
                return super.dispatchTouchEvent(event);
            }
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_UP:
                swipeIntercepting = false;
                touchPointerId = MotionEvent.INVALID_POINTER_ID;
                recycleVelocity();
                return super.dispatchTouchEvent(event);
            default:
                return super.dispatchTouchEvent(event);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // Only unconsumed touches land here: a short still tap on the
        // video toggles play. Swipes are handled in dispatch above.
        if (event.getActionMasked() == MotionEvent.ACTION_UP
                && !commentsOpen) {
            float dy = event.getY() - touchDownY;
            float dx = event.getX() - touchDownX;
            int slop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (Math.abs(dy) <= slop && Math.abs(dx) <= slop
                    && event.getEventTime() - touchDownAt < 350) {
                togglePlay();
            }
            return true;
        }
        return super.onTouchEvent(event);
    }

    /** Accumulate a TV seek target; commit once the key rests. */
    private void nudgeTvSeek(long deltaMs) {
        if (player == null || current() == null) {
            return;
        }
        long duration = player.getDuration();
        if (duration <= 0) {
            return;
        }
        long base = tvSeekTargetMs >= 0 ? tvSeekTargetMs
                : Math.max(0, player.getCurrentPosition());
        tvSeekTargetMs = Math.max(0, Math.min(duration - 250,
                base + deltaMs));
        if (progressBar != null) {
            progressBar.setProgress(
                    (int) (1000L * tvSeekTargetMs / duration));
        }
        showSeekLabel(tvSeekTargetMs, duration);
        handler.removeCallbacks(tvSeekCommit);
        handler.postDelayed(tvSeekCommit, 700);
    }

    private void commitTvSeek() {
        if (tvSeekTargetMs < 0) {
            return;
        }
        long target = tvSeekTargetMs;
        tvSeekTargetMs = -1;
        if (player != null && current() != null) {
            player.seekTo(target);
        }
        handler.removeCallbacks(seekLabelHide);
        handler.postDelayed(seekLabelHide, 900);
    }

    private void showSeekLabel(long targetMs, long durationMs) {
        if (seekTimeView == null) {
            return;
        }
        seekTimeView.setText(Ui.formatTime(targetMs)
                + " / " + Ui.formatTime(durationMs));
        seekTimeView.setVisibility(View.VISIBLE);
        handler.removeCallbacks(seekLabelHide);
    }

    // ------------------------------------------------------------- engagement

    private void adjustLikeDelta(String id, int before, int after) {
        long delta = likeDeltas.containsKey(id) ? likeDeltas.get(id) : 0;
        if (before == 1) {
            delta--;
        }
        if (after == 1) {
            delta++;
        }
        likeDeltas.put(id, delta);
    }

    private void toggleLike() {
        final ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        if (!Auth.get(this).signedIn()) {
            showSignInDialog("like videos");
            return;
        }
        final int before = likeState(item.item.id);
        final int after = before == 1 ? 0 : 1;
        likeStates.put(item.item.id, after);
        adjustLikeDelta(item.item.id, before, after);
        syncLikedList(item, after == 1);
        refreshActionLabels();
        InnerTube.Callback<Boolean> cb = engagementCallback(new Runnable() {
            @Override
            public void run() {
                likeStates.put(item.item.id, before);
                adjustLikeDelta(item.item.id, after, before);
                syncLikedList(item, before == 1);
                refreshActionLabels();
            }
        });
        if (after == 1) {
            EngagementApi.like(this, item.item.id, cb);
        } else {
            EngagementApi.removeLike(this, item.item.id, cb);
        }
    }

    private void toggleDislike() {
        final ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        if (!Auth.get(this).signedIn()) {
            showSignInDialog("dislike videos");
            return;
        }
        final int before = likeState(item.item.id);
        final int after = before == -1 ? 0 : -1;
        likeStates.put(item.item.id, after);
        adjustLikeDelta(item.item.id, before, after);
        if (before == 1) {
            syncLikedList(item, false);
        }
        refreshActionLabels();
        InnerTube.Callback<Boolean> cb = engagementCallback(new Runnable() {
            @Override
            public void run() {
                likeStates.put(item.item.id, before);
                adjustLikeDelta(item.item.id, after, before);
                syncLikedList(item, before == 1);
                refreshActionLabels();
            }
        });
        if (after == -1) {
            EngagementApi.dislike(this, item.item.id, cb);
        } else {
            EngagementApi.removeLike(this, item.item.id, cb);
        }
    }

    private void toggleSubscribe() {
        final ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        if (!Auth.get(this).signedIn()) {
            showSignInDialog("subscribe to channels");
            return;
        }
        final String channelId = item.item.channelId;
        if (channelId.isEmpty()) {
            toast("Channel is still loading.");
            return;
        }
        final boolean before = subscribedState(item);
        final boolean after = !before;
        subStates.put(channelId, after);
        refreshActionLabels();
        InnerTube.Callback<Boolean> cb = engagementCallback(new Runnable() {
            @Override
            public void run() {
                subStates.put(channelId, before);
                refreshActionLabels();
            }
        });
        if (after) {
            EngagementApi.subscribe(this, channelId, cb);
        } else {
            EngagementApi.unsubscribe(this, channelId, cb);
        }
    }

    /** Optimistic UI stands on success; on refusal it rolls back loudly. */
    private InnerTube.Callback<Boolean> engagementCallback(final Runnable rollback) {
        return new InnerTube.Callback<Boolean>() {
            @Override
            public void onResult(Boolean result) {
            if (isFinishing() || isDestroyed()) { return; }
            }

            @Override
            public void onError(String message) {
                rollback.run();
                toast(message);
            }
        };
    }

    private int likeState(String videoId) {
        Integer state = likeStates.get(videoId);
        if (state != null) {
            return state;
        }
        // The local Liked list is the durable record of a like made
        // in an earlier session (or on the watch page).
        return LibraryStore.isLiked(this, videoId) ? 1 : 0;
    }

    /** Keep the local Liked list in step with the account like. */
    private void syncLikedList(ShortsApi.Short item, boolean liked) {
        if (liked) {
            LibraryStore.addVideo(this, LibraryStore.ID_LIKED, item.item);
        } else {
            LibraryStore.removeVideo(this, LibraryStore.ID_LIKED,
                    item.item.id);
        }
    }

    /**
     * Guest tap on an account action: a real sign-in dialog (the
     * MainActivity pattern - web sign-in, or Home for TV code),
     * never a dead toast. Guest browsing itself stays untouched.
     */
    private void showSignInDialog(String what) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Sign in", 20, Ui.TEXT, true));
        TextView sub = Ui.text(this, "Sign in to " + what
                + ". Guest mode keeps working without sign-in.",
                14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams subParams = wrap();
        subParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 18));
        box.addView(sub, subParams);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        Button web = Ui.buttonWithIcon(this, "Web sign-in",
                IconButton.ACCOUNT);
        box.addView(web);
        web.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                startActivity(new Intent(ShortsActivity.this,
                        WebLoginActivity.class));
            }
        });
        Button home = Ui.buttonWithIcon(this,
                "TV code sign-in on Home", IconButton.ACCOUNT);
        LinearLayout.LayoutParams homeParams = wrap();
        homeParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(home, homeParams);
        home.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                startActivity(new Intent(ShortsActivity.this,
                        MainActivity.class));
            }
        });
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(cancel, cancelParams);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        showScrollableDialog(dialog, box, web);
    }

    /**
     * Show a dialog whose content scrolls when it outgrows the
     * screen, with the chosen control focused for the remote.
     */
    private void showScrollableDialog(AlertDialog dialog,
                                      LinearLayout box, View focus) {
        // Re-wrap: the builder already holds box; put box inside a
        // capped ScrollView and hand that to the dialog instead.
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        if (box.getParent() instanceof ViewGroup) {
            ((ViewGroup) box.getParent()).removeView(box);
        }
        scroll.addView(box);
        int maxHeight = (int) (getResources().getDisplayMetrics()
                .heightPixels * 0.82f);
        dialog.setView(scroll, 0, 0, 0, 0);
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
        }
        // Cap the scroll area once measured, so a long option list
        // scrolls inside the dialog instead of running off-screen.
        final ScrollView capped = scroll;
        final int cap = maxHeight;
        capped.post(new Runnable() {
            @Override
            public void run() {
                if (capped.getHeight() > cap) {
                    ViewGroup.LayoutParams params =
                            capped.getLayoutParams();
                    if (params != null) {
                        params.height = cap;
                        capped.setLayoutParams(params);
                    }
                }
            }
        });
        if (focus != null) {
            final View target = focus;
            target.post(new Runnable() {
                @Override
                public void run() {
                    target.requestFocus();
                }
            });
        }
    }

    /** In-place download picker (watch-page method), no page change. */
    private void showDownloadPicker() {
        final ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        if (Downloader.isRunning()) {
            toast("A download is already running ("
                    + Downloader.lastPercent() + "%)");
            return;
        }
        toast("Getting download qualities...");
        final String videoId = item.item.id;
        InnerTube.extractAll(videoId,
                new InnerTube.Callback<PlayerResult>() {
                    @Override
                    public void onResult(PlayerResult result) {
                        if (isFinishing() || isDestroyed()
                                || current() == null
                                || !videoId.equals(current().item.id)) {
                            return;
                        }
                        java.util.List<StreamFormat> ladder =
                                Downloader.downloadLadder(result);
                        final StreamFormat audio =
                                Downloader.bestAudio(result);
                        if (ladder.isEmpty() && audio == null) {
                            toast("No downloadable streams for this Short.");
                            return;
                        }
                        LinearLayout box = new LinearLayout(
                                ShortsActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setBackground(Ui.dialogBackground(
                                ShortsActivity.this));
                        int pad = Ui.dp(ShortsActivity.this, 20);
                        box.setPadding(pad, pad, pad, pad);
                        box.addView(Ui.text(ShortsActivity.this,
                                "Download quality", 18, Ui.TEXT, true));
                        final AlertDialog dialog = new AlertDialog.Builder(
                                ShortsActivity.this).setView(box).create();
                        View first = null;
                        for (final StreamFormat format : ladder) {
                            Button button = Ui.buttonWithIcon(
                                    ShortsActivity.this,
                                    Downloader.qualityLabel(format),
                                    IconButton.DOWNLOAD);
                            button.setGravity(Gravity.CENTER_VERTICAL
                                    | Gravity.START);
                            LinearLayout.LayoutParams params =
                                    new LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams
                                                    .MATCH_PARENT,
                                            ViewGroup.LayoutParams
                                                    .WRAP_CONTENT);
                            params.setMargins(0,
                                    Ui.dp(ShortsActivity.this, 8), 0, 0);
                            box.addView(button, params);
                            if (first == null) {
                                first = button;
                            }
                            button.setOnClickListener(
                                    new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            Ui.safeDismiss(dialog);
                                            startShortDownload(item,
                                                    format, audio);
                                        }
                                    });
                        }
                        if (audio != null) {
                            Button button = Ui.buttonWithIcon(
                                    ShortsActivity.this, "Audio only",
                                    IconButton.AUDIO);
                            button.setGravity(Gravity.CENTER_VERTICAL
                                    | Gravity.START);
                            LinearLayout.LayoutParams params =
                                    new LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams
                                                    .MATCH_PARENT,
                                            ViewGroup.LayoutParams
                                                    .WRAP_CONTENT);
                            params.setMargins(0,
                                    Ui.dp(ShortsActivity.this, 8), 0, 0);
                            box.addView(button, params);
                            if (first == null) {
                                first = button;
                            }
                            button.setOnClickListener(
                                    new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            Ui.safeDismiss(dialog);
                                            startShortDownload(item,
                                                    null, audio);
                                        }
                                    });
                        }
                        showScrollableDialog(dialog, box, first);
                    }

                    @Override
                    public void onError(String message) {
                        if (!isFinishing() && !isDestroyed()) {
                            toast("Could not get streams. " + message);
                        }
                    }
                });
    }

    private void startShortDownload(ShortsApi.Short item,
                                    StreamFormat video,
                                    StreamFormat audio) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    "android.permission.POST_NOTIFICATIONS"}, 3);
        }
        boolean started = Downloader.start(this, item.item.id,
                item.item.title, video, audio);
        if (started) {
            DownloadService.start(this);
            toast("Download started");
        } else {
            toast("Another download is already running.");
        }
    }

    private boolean subscribedState(ShortsApi.Short item) {
        Boolean state = subStates.get(item.item.channelId);
        if (state != null) {
            return state;
        }
        return item.subscribed != null && item.subscribed;
    }

    private void openComments() {
        if (current() == null) {
            return;
        }
        toggleCommentsSheet(true);
    }

    private void openInPlayer() {
        ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, item.item.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, item.item.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, item.item.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, item.item.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR,
                item.item.channelAvatarUrl);
        intent.putExtra(WatchActivity.EXTRA_FROM_SHORTS, true);
        startActivity(intent);
    }

    // ------------------------------------------------- comments sheet

    private void toggleCommentsSheet(boolean open) {
        commentsOpen = open;
        if (commentsSheet == null) {
            return;
        }
        if (!open) {
            commentsSheet.setVisibility(View.GONE);
            if (tv) {
                // Back to the rail button that opened the sheet,
                // not the bare root where the remote goes dead.
                if (commentsButton != null) {
                    commentsButton.requestFocus();
                } else {
                    root.requestFocus();
                }
            }
            Diagnostics.log("Shorts comments sheet closed, short resumes"
                    + " index=" + index);
            return;
        }
        ShortsApi.Short item = current();
        if (item == null) {
            commentsOpen = false;
            return;
        }
        commentsSheet.setVisibility(View.VISIBLE);
        Ui.fadeIn(commentsSheet);
        if (!item.item.id.equals(commentsForId)) {
            commentsForId = item.item.id;
            // A load still in flight for the previous Short must not
            // block (or overwrite) this Short's comments.
            commentsGeneration++;
            commentsLoading = false;
            if (commentsSpinner != null) {
                commentsSpinner.setVisibility(View.GONE);
            }
            sortReplacePending = false;
            replyContinuations.clear();
            commentsLoaded = false;
            commentsContinuation = null;
            commentSort = 0;
            commentsTimedOnly = false;
            commentsCountValue = -1;
            highlightCommentKey = "";
            pendingOwnText = "";
            pendingOwnRetries = 0;
            commentWriteSession = null;
            replyWriteSessions.clear();
            commentSortTokens.clear();
            commentsAdapter.setItems(new ArrayList<CommentItem>());
            commentsTitle.setText("Comments");
            refreshShortsSortChips();
        }
        if (!commentsLoaded && !commentsLoading) {
            loadShortsComments(null);
        }
        if (tv && commentsList != null) {
            commentsList.requestFocus();
        }
        Diagnostics.log("Shorts comments sheet opened over short index="
                + index);
    }

    private void refreshShortsSortChips() {
        for (int i = 0; i < commentSortChips.length; i++) {
            Button chip = commentSortChips[i];
            if (chip == null) {
                continue;
            }
            boolean active = i == 3 ? commentsTimedOnly : commentSort == i;
            chip.setBackground(Ui.chipBackground(this, active));
            chip.setTextColor(active ? Color.WHITE : Ui.TEXT);
        }
    }

    private void loadShortsComments(final String token) {
        final ShortsApi.Short item = current();
        if (item == null || commentsLoading) {
            return;
        }
        final String requestedId = item.item.id;
        final int requestGeneration = ++commentsGeneration;
        commentsLoading = true;
        commentsSpinner.setVisibility(View.VISIBLE);
        if (token == null && commentsAdapter.getCount() == 0) {
            commentsStatus.setText("Loading comments...");
        }
        InnerTube.comments(requestedId, token,
                new InnerTube.Callback<CommentsPage>() {
                    @Override
                    public void onResult(CommentsPage page) {
                        if (isFinishing() || isDestroyed()
                                || requestGeneration != commentsGeneration
                                || !requestedId.equals(commentsForId)) {
                            return; // stale load; the newer one owns the UI
                        }
                        commentsLoading = false;
                        commentsSpinner.setVisibility(View.GONE);
                        commentsLoaded = true;
                        commentsContinuation = page.continuation;
                        if (!page.sortTokens.isEmpty()) {
                            commentSortTokens.clear();
                            commentSortTokens.addAll(page.sortTokens);
                        }
                        if (!page.countText.isEmpty()) {
                            commentsCountValue = parseCountText(
                                    page.countText.replace(" Comments", ""));
                            refreshCommentsTitle();
                        }
                        if (page.disabled) {
                            commentsStatus.setText(
                                    "Comments are turned off "
                                            + "for this video.");
                            return;
                        }
                        if (token == null || sortReplacePending) {
                            sortReplacePending = false;
                            java.util.List<CommentItem> fresh =
                                    new java.util.ArrayList<CommentItem>(
                                            page.comments);
                            if (!pendingOwnText.isEmpty()) {
                                moveOwnCommentToTop(fresh);
                            }
                            commentsAdapter.setItems(fresh);
                        } else {
                            commentsAdapter.addItems(page.comments);
                        }
                        commentsAdapter.applyFilter(commentSort,
                                commentsTimedOnly);
                        if (!highlightCommentKey.isEmpty()
                                && commentsList != null) {
                            commentsList.setSelection(0);
                        }
                        commentsStatus.setText(
                                commentsAdapter.getCount() == 0
                                        ? "No comments yet." : "");
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()
                                || requestGeneration != commentsGeneration
                                || !requestedId.equals(commentsForId)) {
                            return;
                        }
                        commentsLoading = false;
                        commentsSpinner.setVisibility(View.GONE);
                        Diagnostics.log("Shorts comments load failed: "
                                + message);
                        if (token != null && !sortReplacePending) {
                            // Pagination token goes back so scrolling
                            // to the end retries the same page instead
                            // of silently ending the list.
                            commentsContinuation = token;
                        }
                        if (sortReplacePending) {
                            sortReplacePending = false;
                            commentSort = commentSortBeforeLoad;
                            refreshShortsSortChips();
                            commentsAdapter.applyFilter(commentSort,
                                    commentsTimedOnly);
                        }
                        commentsStatus.setText(commentsAdapter.getCount() == 0
                                ? "Could not load comments. " + message
                                : "Could not load more comments. "
                                        + "Scroll to retry.");
                    }
                });
    }

    private void showCommentError(String message) {
        Diagnostics.log("Shorts comment action failed: " + message);
        Ui.safeToast(this, message, Toast.LENGTH_LONG);
    }

    private void refreshCommentsTitle() {
        if (commentsTitle != null) {
            commentsTitle.setText(commentsCountValue >= 0
                    ? "Comments  " + indianCount(commentsCountValue)
                    : "Comments");
        }
    }

    private CommentItem ownCommentItem(String text, boolean isReply) {
        CommentItem mine = new CommentItem();
        Auth auth = Auth.get(this);
        mine.author = auth.accountHandle() != null
                && !auth.accountHandle().isEmpty()
                ? auth.accountHandle() : auth.accountName();
        mine.avatarUrl = auth.avatarUrl() == null ? "" : auth.avatarUrl();
        mine.timeText = "just now";
        mine.text = text;
        mine.isOwn = true;
        mine.isReply = isReply;
        mine.commentId = "local:" + System.currentTimeMillis();
        return mine;
    }

    /** After a reload, the just-posted own comment goes to the top. */
    private void moveOwnCommentToTop(List<CommentItem> fresh) {
        Auth auth = Auth.get(this);
        for (int i = 0; i < fresh.size(); i++) {
            CommentItem item = fresh.get(i);
            boolean mine = item.isOwn
                    || (auth.accountHandle() != null
                            && auth.accountHandle().equals(item.author))
                    || (auth.accountName() != null
                            && auth.accountName().equals(item.author));
            if (mine && pendingOwnText.equals(item.text)
                    && (item.commentId == null
                            || !item.commentId.startsWith("local:"))) {
                fresh.remove(i);
                fresh.add(0, item);
                highlightCommentKey = commentsAdapter.keyOf(item);
                pendingOwnText = "";
                pendingOwnRetries = 0;
                return;
            }
        }
        // Server list has not caught up yet: keep the local copy on
        // top, but keep pendingOwnText so a later reload can bind
        // the real row (id + edit/delete tokens) in its place.
        CommentItem local = ownCommentItem(pendingOwnText, false);
        fresh.add(0, local);
        highlightCommentKey = commentsAdapter.keyOf(local);
        if (pendingOwnRetries < 3) {
            pendingOwnRetries++;
            final String forId = commentsForId;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()
                                    && commentsOpen
                                    && !pendingOwnText.isEmpty()
                                    && forId.equals(commentsForId)
                                    && !commentsLoading) {
                                InnerTube.invalidateComments(forId);
                                commentsLoaded = false;
                                loadShortsComments(null);
                            }
                        }
                    }, 2500);
        }
    }

    private void postShortsComment(final String text) {
        final ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        if (!Auth.get(this).signedIn()) {
            showSignInDialog("comment");
            return;
        }
        final String requestedId = item.item.id;
        if (commentPostButton != null) {
            commentPostButton.setEnabled(false);
            commentPostButton.setText("Posting...");
        }
        commentsStatus.setText("Posting comment...");
        AccountExtras.fetchCommentSession(this, requestedId,
                new InnerTube.Callback<AccountExtras.CommentSession>() {
                    @Override
                    public void onResult(
                            AccountExtras.CommentSession session) {
                        if (isFinishing() || isDestroyed()
                                || !requestedId.equals(commentsForId)) {
                            resetPostButton();
                            return;
                        }
                        commentWriteSession = session;
                        if (session.commentsOff) {
                            resetPostButton();
                            commentsStatus.setText("");
                            toast("Comments are turned off "
                                    + "for this video.");
                            return;
                        }
                        AccountExtras.postComment(ShortsActivity.this,
                                session.createCandidates, text,
                                new InnerTube.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean ok) {
                                        resetPostButton();
                                        if (isFinishing() || isDestroyed()
                                                || !requestedId.equals(
                                                        commentsForId)
                                                || current() == null
                                                || !requestedId.equals(
                                                        current().item.id)) {
                                            // Posted on a Short the user
                                            // has left: do not touch this
                                            // sheet's list, count or field.
                                            return;
                                        }
                                        toast("Comment posted.");
                                        commentField.setText("");
                                        if (commentsCountValue >= 0) {
                                            commentsCountValue++;
                                            refreshCommentsTitle();
                                        }
                                        pendingOwnText = text;
                                        pendingOwnRetries = 0;
                                        CommentItem mine =
                                                ownCommentItem(text, false);
                                        highlightCommentKey =
                                                commentsAdapter.keyOf(mine);
                                        commentsAdapter.prependItem(mine);
                                        commentsStatus.setText("");
                                        if (commentsList != null) {
                                            commentsList.setSelection(0);
                                        }
                                        Diagnostics.log("Shorts comment "
                                                + "posted, shown on top");
                                        // Refresh so the row carries real
                                        // edit/delete tokens; the reload
                                        // keeps it pinned + highlighted.
                                        commentsLoaded = false;
                                        loadShortsComments(null);
                                    }

                                    @Override
                                    public void onError(String message) {
                                        resetPostButton();
                                        if (!requestedId.equals(
                                                commentsForId)) {
                                            return;
                                        }
                                        commentsStatus.setText("");
                                        Diagnostics.log("Shorts comment "
                                                + "post failed: "
                                                + message);
                                        toast(message);
                                    }
                                });
                    }

                    @Override
                    public void onError(String message) {
                        resetPostButton();
                        if (!requestedId.equals(commentsForId)) {
                            return;
                        }
                        commentsStatus.setText("");
                        Diagnostics.log("Shorts comment session failed: "
                                + message);
                        toast(message);
                    }
                });
    }

    private void resetPostButton() {
        if (commentPostButton != null) {
            commentPostButton.setEnabled(true);
            commentPostButton.setText("Post");
        }
    }

    private View buildCommentsSheet() {
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2161616);
        float r = Ui.dp(this, 20);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(bg);
        int pad = Ui.dp(this, 16);
        sheet.setPadding(pad, Ui.dp(this, 10), pad, pad);
        sheet.setClickable(true);
        sheet.setFocusable(true);

        View handle = new View(this);
        handle.setBackground(Ui.rounded(this, Ui.BORDER, 999));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.setMargins(0, 0, 0, Ui.dp(this, 10));
        sheet.addView(handle, handleParams);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        commentsTitle = Ui.text(this, "Comments", 18, Ui.TEXT, true);
        header.addView(commentsTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        IconButton close = new IconButton(this, IconButton.CLOSE,
                "Close comments");
        close.setFlat(true);
        close.setGlyphFraction(0.5f);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleCommentsSheet(false);
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40)));
        sheet.addView(header);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        // "Oldest loaded" is the honest label: there is no server
        // oldest order, only the loaded pages reversed.
        String[] labels = {"Top", "Newest", "Oldest", "Timed"};
        for (int i = 0; i < labels.length; i++) {
            final int chipIndex = i;
            Button chip = Ui.button(this, labels[i]);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (chipIndex == 3) {
                        commentsTimedOnly = !commentsTimedOnly;
                        commentsAdapter.applyFilter(commentSort,
                                commentsTimedOnly);
                    } else {
                        if (commentSort == chipIndex) {
                            return;
                        }
                        commentSortBeforeLoad = commentSort;
                        commentSort = chipIndex;
                        // Oldest reads the chronological (Newest,
                        // slot 1) continuation and reverses whole
                        // threads; reversing Top was not oldest.
                        int tokenIndex = chipIndex == 2 ? 1 : chipIndex;
                        if (tokenIndex < commentSortTokens.size()
                                && !commentSortTokens.get(tokenIndex)
                                        .isEmpty()) {
                            sortReplacePending = true;
                            commentsLoaded = false;
                            loadShortsComments(
                                    commentSortTokens.get(tokenIndex));
                        } else {
                            commentsAdapter.applyFilter(commentSort,
                                    commentsTimedOnly);
                        }
                    }
                    refreshShortsSortChips();
                }
            });
            commentSortChips[i] = chip;
            LinearLayout.LayoutParams chipParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            chipParams.setMargins(0, Ui.dp(this, 8), Ui.dp(this, 8),
                    Ui.dp(this, 8));
            chips.addView(chip, chipParams);
        }
        sheet.addView(chips);
        refreshShortsSortChips();

        commentsStatus = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        sheet.addView(commentsStatus);
        commentsSpinner = new ProgressBar(this);
        commentsSpinner.setVisibility(View.GONE);
        sheet.addView(commentsSpinner);

        commentsAdapter = new ShortsCommentsAdapter();
        commentsList = new ListView(this);
        commentsList.setAdapter(commentsAdapter);
        commentsList.setSelector(Ui.focusRing(this));
        commentsList.setDrawSelectorOnTop(true);
        commentsList.setDivider(Ui.color(Ui.SURFACE));
        commentsList.setDividerHeight(1);
        // Centre on the selected comment (and long-press) opens the
        // full action menu, so like/dislike/reply/replies/edit/
        // delete/channel are all reachable by remote without
        // having to land on each small row button.
        commentsList.setOnItemClickListener(
                new AdapterView.OnItemClickListener() {
                    @Override
                    public void onItemClick(AdapterView<?> parent,
                                            View view, int position,
                                            long id) {
                        if (position >= 0
                                && position
                                        < commentsAdapter.getCount()) {
                            showCommentMenu(commentsAdapter
                                    .getItem(position));
                        }
                    }
                });
        commentsList.setOnItemLongClickListener(
                new AdapterView.OnItemLongClickListener() {
                    @Override
                    public boolean onItemLongClick(AdapterView<?> parent,
                                                   View view,
                                                   int position,
                                                   long id) {
                        if (position >= 0
                                && position
                                        < commentsAdapter.getCount()) {
                            showCommentMenu(commentsAdapter
                                    .getItem(position));
                            return true;
                        }
                        return false;
                    }
                });
        commentsList.setOnScrollListener(
                new AbsListView.OnScrollListener() {
                    @Override
                    public void onScrollStateChanged(AbsListView view,
                                                     int state) {
                    }

                    @Override
                    public void onScroll(AbsListView view, int first,
                                         int visible, int total) {
                        if (commentsOpen && !commentsLoading
                                && commentsContinuation != null
                                && !commentsContinuation.isEmpty()
                                && total > 0
                                && first + visible >= total - 4) {
                            String token = commentsContinuation;
                            commentsContinuation = null;
                            loadShortsComments(token);
                        }
                    }
                });
        sheet.addView(commentsList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        AvatarView avatar = new AvatarView(this);
        Auth auth = Auth.get(this);
        avatar.setInitial(auth.accountName());
        if (auth.avatarUrl() != null && !auth.avatarUrl().isEmpty()) {
            ThumbLoader.get(this).load(avatar, auth.avatarUrl(),
                    Ui.dp(this, 96));
        }
        composer.addView(avatar, new LinearLayout.LayoutParams(
                Ui.dp(this, 36), Ui.dp(this, 36)));
        commentField = new EditText(this);
        commentField.setHint("Add a comment");
        commentField.setTextColor(Ui.TEXT);
        commentField.setHintTextColor(Ui.TEXT_SECONDARY);
        commentField.setBackground(editTextBackground());
        commentField.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        commentField.setSingleLine(true);
        commentField.setImeOptions(
                android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        commentField.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId,
                                                  KeyEvent event) {
                        String text = commentField.getText().toString()
                                .trim();
                        if (!text.isEmpty()) {
                            postShortsComment(text);
                        }
                        return true;
                    }
                });
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fieldParams.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        composer.addView(commentField, fieldParams);
        Button post = Ui.button(this, "Post");
        commentPostButton = post;
        post.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = commentField.getText().toString().trim();
                if (!text.isEmpty()) {
                    postShortsComment(text);
                }
            }
        });
        composer.addView(post);
        LinearLayout.LayoutParams composerParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        composerParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        sheet.addView(composer, composerParams);
        sheet.setVisibility(View.GONE);
        return sheet;
    }

    private final class ShortsCommentsAdapter extends BaseAdapter {
        private final List<CommentItem> all = new ArrayList<CommentItem>();
        private final List<CommentItem> items = new ArrayList<CommentItem>();
        private final java.util.Set<String> expanded =
                new java.util.HashSet<String>();

        String keyOf(CommentItem item) {
            // Identity is the comment id when the server gave one;
            // author+text alone collides for duplicate comments.
            if (item.commentId != null && !item.commentId.isEmpty()) {
                return "id:" + item.commentId;
            }
            return item.author + "|" + item.timeText + "|" + item.text;
        }

        boolean isExpanded(CommentItem item) {
            return expanded.contains(keyOf(item));
        }

        private boolean containsKey(List<CommentItem> list,
                                    CommentItem item) {
            String key = keyOf(item);
            for (CommentItem existing : list) {
                if (existing == item || key.equals(keyOf(existing))) {
                    return true;
                }
            }
            return false;
        }

        /** First replies page: replies live in `all` too, so a later
         *  Timed/Oldest filter rebuild keeps them under their parent. */
        void insertReplies(CommentItem parent, List<CommentItem> replies) {
            appendReplies(parent, replies);
        }

        void appendReplies(CommentItem parent, List<CommentItem> replies) {
            expanded.add(keyOf(parent));
            int allAt = all.indexOf(parent);
            if (allAt >= 0) {
                int insertAt = allAt + 1;
                while (insertAt < all.size()
                        && all.get(insertAt).isReply) {
                    insertAt++;
                }
                for (CommentItem reply : replies) {
                    reply.repliesToken = parent.repliesToken;
                    if (!containsKey(all, reply)) {
                        all.add(insertAt++, reply);
                    }
                }
            }
            applyFilter(commentSort, commentsTimedOnly);
        }

        void removeReplies(CommentItem parent) {
            expanded.remove(keyOf(parent));
            replyContinuations.remove(keyOf(parent));
            applyFilter(commentSort, commentsTimedOnly);
        }

        /**
         * Remove a comment and, for a top-level comment, its loaded
         * replies with it (no orphans). Returns how many rows went,
         * so the header count can move by the same amount. Deleting
         * a reply decrements its parent's reply count.
         */
        int removeItem(CommentItem item) {
            int removed = 0;
            if (!item.isReply) {
                int at = all.indexOf(item);
                if (at >= 0) {
                    all.remove(at);
                    removed++;
                    while (at < all.size() && all.get(at).isReply) {
                        all.remove(at);
                        removed++;
                    }
                }
                expanded.remove(keyOf(item));
                replyContinuations.remove(keyOf(item));
            } else {
                int at = all.indexOf(item);
                if (at >= 0) {
                    all.remove(at);
                    removed++;
                    for (int i = Math.min(at, all.size()) - 1; i >= 0; i--) {
                        CommentItem parent = all.get(i);
                        if (!parent.isReply) {
                            long count = parseCountText(
                                    parent.replyCountText);
                            if (count > 0) {
                                parent.replyCountText =
                                        String.valueOf(count - 1);
                            }
                            break;
                        }
                    }
                }
            }
            applyFilter(commentSort, commentsTimedOnly);
            return removed;
        }

        void setItems(List<CommentItem> fresh) {
            all.clear();
            for (CommentItem item : fresh) {
                if (!containsKey(all, item)) {
                    all.add(item);
                }
            }
            // A fresh page carries no loaded replies; expanded flags
            // for parents in it would claim "Hide replies" over an
            // empty thread.
            expanded.clear();
            applyFilter(commentSort, commentsTimedOnly);
        }

        void prependItem(CommentItem item) {
            if (!containsKey(all, item)) {
                all.add(0, item);
            }
            applyFilter(commentSort, commentsTimedOnly);
        }

        void insertAfter(CommentItem anchor, CommentItem item) {
            int at = all.indexOf(anchor);
            if (at < 0) {
                prependItem(item);
                return;
            }
            if (!containsKey(all, item)) {
                all.add(at + 1, item);
            }
            applyFilter(commentSort, commentsTimedOnly);
        }

        void addItems(List<CommentItem> fresh) {
            for (CommentItem item : fresh) {
                if (!containsKey(all, item)) {
                    all.add(item);
                }
            }
            applyFilter(commentSort, commentsTimedOnly);
        }

        /**
         * Rebuild the visible list from `all`. Expanded replies stay
         * under their parent through Timed and Oldest; Oldest
         * reverses whole threads (parent + replies), never splitting
         * a reply away from its parent.
         */
        void applyFilter(int sort, boolean timedOnly) {
            java.util.regex.Pattern stamp = java.util.regex.Pattern
                    .compile("\\b\\d{1,2}:\\d{2}(:\\d{2})?\\b");
            List<List<CommentItem>> groups =
                    new ArrayList<List<CommentItem>>();
            List<CommentItem> group = null;
            boolean groupVisible = false;
            for (CommentItem item : all) {
                if (!item.isReply) {
                    groupVisible = !timedOnly
                            || stamp.matcher(item.text).find();
                    group = new ArrayList<CommentItem>();
                    if (groupVisible) {
                        group.add(item);
                        groups.add(group);
                    } else {
                        group = null;
                    }
                } else if (group != null && groupVisible
                        && isExpandedParentOf(item)) {
                    group.add(item);
                }
            }
            if (sort == 2) {
                List<CommentItem> parents =
                        new ArrayList<CommentItem>();
                for (List<CommentItem> g : groups) {
                    parents.add(g.get(0));
                }
                List<CommentItem> ordered =
                        EngagementGuards.oldestOrder(parents);
                List<List<CommentItem>> reordered =
                        new ArrayList<List<CommentItem>>();
                for (CommentItem parent : ordered) {
                    for (List<CommentItem> g : groups) {
                        if (g.get(0) == parent) {
                            reordered.add(g);
                            break;
                        }
                    }
                }
                groups = reordered;
            }
            items.clear();
            for (List<CommentItem> g : groups) {
                items.addAll(g);
            }
            notifyDataSetChanged();
        }

        /** A reply shows only while its parent thread is expanded. */
        private boolean isExpandedParentOf(CommentItem reply) {
            int at = all.indexOf(reply);
            for (int i = at - 1; i >= 0; i--) {
                CommentItem parent = all.get(i);
                if (!parent.isReply) {
                    return expanded.contains(keyOf(parent));
                }
            }
            return false;
        }

        void clear() {
            all.clear();
            items.clear();
            expanded.clear();
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public CommentItem getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return keyOf(items.get(position)).hashCode();
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            CommentItem item = items.get(position);
            LinearLayout row = new LinearLayout(ShortsActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(Ui.dp(ShortsActivity.this,
                            item.isReply ? 34 : 0),
                    Ui.dp(ShortsActivity.this, 10),
                    Ui.dp(ShortsActivity.this, 4),
                    Ui.dp(ShortsActivity.this, 10));
            final CommentItem rowItem = item;
            if (!highlightCommentKey.isEmpty()
                    && highlightCommentKey.equals(keyOf(item))) {
                row.setBackground(Ui.rounded(ShortsActivity.this,
                        0x332E7D32, 12));
            }
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showCommentMenu(rowItem);
                    return true;
                }
            });
            AvatarView avatar = new AvatarView(ShortsActivity.this);
            avatar.setInitial(item.author);
            int avatarSize = Ui.dp(ShortsActivity.this, 36);
            LinearLayout.LayoutParams avatarParams =
                    new LinearLayout.LayoutParams(avatarSize, avatarSize);
            avatarParams.setMargins(0, 0, Ui.dp(ShortsActivity.this, 10), 0);
            row.addView(avatar, avatarParams);
            if (item.avatarUrl != null && !item.avatarUrl.isEmpty()) {
                ThumbLoader.get(ShortsActivity.this).load(avatar, item.avatarUrl,
                        Ui.dp(ShortsActivity.this, 72));
            }
            LinearLayout texts = new LinearLayout(ShortsActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            if (item.pinnedText != null && !item.pinnedText.isEmpty()) {
                TextView pinned = Ui.text(ShortsActivity.this,
                        item.pinnedText.startsWith("Pinned")
                                ? item.pinnedText : "Pinned - " + item.pinnedText,
                        12, Ui.accent(ShortsActivity.this), true);
                texts.addView(pinned);
            }
            LinearLayout authorRow = new LinearLayout(ShortsActivity.this);
            authorRow.setOrientation(LinearLayout.HORIZONTAL);
            String handle = item.author.startsWith("@")
                    ? item.author : "@" + item.author;
            TextView handleView = Ui.text(ShortsActivity.this, handle,
                    13, 0xFF6CB2F5, true);
            handleView.setSingleLine(true);
            handleView.setPadding(Ui.dp(ShortsActivity.this, 6),
                    Ui.dp(ShortsActivity.this, 3),
                    Ui.dp(ShortsActivity.this, 6),
                    Ui.dp(ShortsActivity.this, 3));
            handleView.setBackground(Ui.focusableBackground(
                    ShortsActivity.this, Color.TRANSPARENT, 8));
            if (item.channelId != null && !item.channelId.isEmpty()) {
                handleView.setClickable(true);
                handleView.setFocusable(true);
                handleView.setContentDescription(
                        "Open channel " + handle);
                handleView.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent intent = new Intent(ShortsActivity.this,
                                ChannelActivity.class);
                        intent.putExtra(
                                ChannelActivity.EXTRA_CHANNEL_ID,
                                rowItem.channelId);
                        intent.putExtra(
                                ChannelActivity.EXTRA_CHANNEL_NAME,
                                rowItem.author);
                        intent.putExtra(
                                ChannelActivity.EXTRA_CHANNEL_AVATAR,
                                rowItem.avatarUrl);
                        startActivity(intent);
                    }
                });
            }
            authorRow.addView(handleView);
            if (item.isVerified) {
                TextView verified = Ui.text(ShortsActivity.this,
                        "\u2713", 12, Ui.TEXT_SECONDARY, true);
                verified.setContentDescription("Verified");
                authorRow.addView(verified);
            }
            if (item.isCreator) {
                TextView creator = Ui.text(ShortsActivity.this,
                        "Creator", 11, Color.WHITE, true);
                creator.setBackground(Ui.rounded(ShortsActivity.this,
                        Ui.accent(ShortsActivity.this), 999));
                creator.setPadding(Ui.dp(ShortsActivity.this, 7),
                        Ui.dp(ShortsActivity.this, 2),
                        Ui.dp(ShortsActivity.this, 7),
                        Ui.dp(ShortsActivity.this, 2));
                LinearLayout.LayoutParams creatorParams = wrap();
                creatorParams.setMargins(Ui.dp(ShortsActivity.this, 6),
                        0, 0, 0);
                authorRow.addView(creator, creatorParams);
            }
            if (!item.timeText.isEmpty()) {
                TextView time = Ui.text(ShortsActivity.this,
                        "  \u00b7  " + item.timeText, 12,
                        Ui.TEXT_SECONDARY, false);
                authorRow.addView(time);
            }
            texts.addView(authorRow);
            TextView body = Ui.text(ShortsActivity.this, item.text, 14,
                    Ui.TEXT, false);
            LinearLayout.LayoutParams bodyParams = wrap();
            bodyParams.setMargins(0, Ui.dp(ShortsActivity.this, 3), 0, 0);
            texts.addView(body, bodyParams);
            LinearLayout actions = new LinearLayout(ShortsActivity.this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            IconButton like = new IconButton(ShortsActivity.this,
                    IconButton.LIKE, "Like comment");
            like.setFlat(true);
            like.setTint(Ui.TEXT_SECONDARY);
            like.setGlyphFraction(0.58f);
            like.setActiveState(item.voteState == 1);
            like.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voteComment(rowItem, 1);
                }
            });
            actions.addView(like, new LinearLayout.LayoutParams(
                    Ui.dp(ShortsActivity.this, 32),
                    Ui.dp(ShortsActivity.this, 32)));
            String likeLabel = commentLikeLabel(item);
            if (!likeLabel.isEmpty()) {
                actions.addView(Ui.text(ShortsActivity.this,
                        likeLabel, 12, Ui.TEXT_SECONDARY, false));
            }
            IconButton dislike = new IconButton(ShortsActivity.this,
                    IconButton.DISLIKE, "Dislike comment");
            dislike.setFlat(true);
            dislike.setTint(Ui.TEXT_SECONDARY);
            dislike.setGlyphFraction(0.58f);
            dislike.setActiveState(item.voteState == -1);
            dislike.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voteComment(rowItem, -1);
                }
            });
            LinearLayout.LayoutParams dislikeParams =
                    new LinearLayout.LayoutParams(
                            Ui.dp(ShortsActivity.this, 32),
                            Ui.dp(ShortsActivity.this, 32));
            dislikeParams.setMargins(Ui.dp(ShortsActivity.this, 8), 0, 0, 0);
            actions.addView(dislike, dislikeParams);
            TextView reply = Ui.text(ShortsActivity.this, "Reply", 13,
                    Ui.TEXT_SECONDARY, true);
            reply.setPadding(Ui.dp(ShortsActivity.this, 12),
                    Ui.dp(ShortsActivity.this, 6),
                    Ui.dp(ShortsActivity.this, 8),
                    Ui.dp(ShortsActivity.this, 6));
            reply.setClickable(true);
            reply.setFocusable(true);
            reply.setBackground(Ui.focusableBackground(
                    ShortsActivity.this, Color.TRANSPARENT, 8));
            reply.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    replyToComment(rowItem);
                }
            });
            actions.addView(reply);
            IconButton more = new IconButton(ShortsActivity.this,
                    IconButton.MORE_VERTICAL, "Comment options");
            more.setFlat(true);
            more.setTint(Ui.TEXT_SECONDARY);
            more.setGlyphFraction(0.58f);
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showCommentMenu(rowItem);
                }
            });
            actions.addView(more, new LinearLayout.LayoutParams(
                    Ui.dp(ShortsActivity.this, 32),
                    Ui.dp(ShortsActivity.this, 32)));
            LinearLayout.LayoutParams actionsParams = wrap();
            actionsParams.setMargins(0, Ui.dp(ShortsActivity.this, 2), 0, 0);
            texts.addView(actions, actionsParams);
            if (!item.isReply && !item.replyCountText.isEmpty()
                    && !"0".equals(item.replyCountText)) {
                boolean expanded = commentsAdapter.isExpanded(item);
                TextView replies = Ui.text(ShortsActivity.this,
                        (expanded ? "\u25b4 Hide replies"
                                : "\u25be View " + item.replyCountText
                                        + " replies"),
                        13, 0xFF6CB2F5, true);
                replies.setPadding(Ui.dp(ShortsActivity.this, 6),
                        Ui.dp(ShortsActivity.this, 4),
                        Ui.dp(ShortsActivity.this, 6),
                        Ui.dp(ShortsActivity.this, 2));
                replies.setClickable(true);
                replies.setFocusable(true);
                replies.setBackground(Ui.focusableBackground(
                        ShortsActivity.this, Color.TRANSPARENT, 8));
                replies.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        toggleReplies(rowItem);
                    }
                });
                texts.addView(replies);
                String moreToken = expanded
                        ? replyContinuations.get(
                                commentsAdapter.keyOf(item)) : null;
                if (moreToken != null && !moreToken.isEmpty()) {
                    TextView moreReplies = Ui.text(ShortsActivity.this,
                            "\u25be View more replies", 13,
                            0xFF6CB2F5, true);
                    moreReplies.setPadding(Ui.dp(ShortsActivity.this, 6),
                            Ui.dp(ShortsActivity.this, 4),
                            Ui.dp(ShortsActivity.this, 6),
                            Ui.dp(ShortsActivity.this, 2));
                    moreReplies.setClickable(true);
                    moreReplies.setFocusable(true);
                    moreReplies.setBackground(Ui.focusableBackground(
                            ShortsActivity.this, Color.TRANSPARENT, 8));
                    moreReplies.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            loadMoreReplies(rowItem);
                        }
                    });
                    texts.addView(moreReplies);
                }
            }
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return row;
        }
    }


    // ------------------------------------------- comment thread actions

    private interface TextAction {
        void onText(String text);
    }

    private interface WriteAction {
        void onWrite(io.github.shivytyahoo.youglidetube.lite.core
                .AccountExtras.CommentWrite write);
    }

    private boolean requireCommentSignIn(String what) {
        if (io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this)
                .signedIn()) {
            return true;
        }
        showSignInDialog(what);
        return false;
    }

    private io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
            .CommentWrite matchWrite(
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentSession session, CommentItem item) {
        return AccountExtras.matchWrite(session, item);
    }

    private void bindCommentWrite(CommentItem item,
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentWrite write) {
        if (write == null) {
            return;
        }
        if (item.commentId.isEmpty()) {
            item.commentId = write.commentId;
        }
        if (item.likeEndpointJson.isEmpty()) {
            item.likeEndpointJson = write.likeEndpointJson;
        }
        if (item.unlikeEndpointJson.isEmpty()) {
            item.unlikeEndpointJson = write.unlikeEndpointJson;
        }
        if (item.dislikeEndpointJson.isEmpty()) {
            item.dislikeEndpointJson = write.dislikeEndpointJson;
        }
        if (item.undislikeEndpointJson.isEmpty()) {
            item.undislikeEndpointJson = write.undislikeEndpointJson;
        }
        if (item.deleteEndpointJson.isEmpty()) {
            item.deleteEndpointJson = write.deleteEndpointJson;
        }
        if (item.createReplyParams.isEmpty()) {
            item.createReplyParams = write.createReplyParams;
        }
        if (item.updateCommentParams.isEmpty()) {
            item.updateCommentParams = write.updateCommentParams;
        }
        if (item.updateReplyParams.isEmpty()) {
            item.updateReplyParams = write.updateReplyParams;
        }
        if (!write.deleteEndpointJson.isEmpty()
                || !write.updateCommentParams.isEmpty()
                || !write.updateReplyParams.isEmpty()) {
            item.isOwn = true;
        }
    }

    /**
     * Resolves the write tokens for one comment/reply: top-level rows
     * match the comment session, replies match their thread session.
     */
    private void withCommentWrite(final CommentItem item,
                                  final WriteAction action) {
        withCommentWrite(item, action, null);
    }

    private void withCommentWrite(final CommentItem item,
                                  final WriteAction action,
                                  final Runnable onFail) {
        // Tokens ride on the row itself (engagement surface payload,
        // parsed with the list) - no session matching needed.
        if (!item.likeEndpointJson.isEmpty()
                || !item.createReplyParams.isEmpty()
                || !item.deleteEndpointJson.isEmpty()
                || !item.updateCommentParams.isEmpty()
                || !item.updateReplyParams.isEmpty()) {
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentWrite write =
                    new io.github.shivytyahoo.youglidetube.lite.core
                            .AccountExtras.CommentWrite();
            write.commentId = item.commentId;
            write.author = item.author;
            write.likeEndpointJson = item.likeEndpointJson;
            write.unlikeEndpointJson = item.unlikeEndpointJson;
            write.dislikeEndpointJson = item.dislikeEndpointJson;
            write.undislikeEndpointJson = item.undislikeEndpointJson;
            write.deleteEndpointJson = item.deleteEndpointJson;
            write.createReplyParams = item.createReplyParams;
            write.updateCommentParams = item.updateCommentParams;
            write.updateReplyParams = item.updateReplyParams;
            action.onWrite(write);
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Comment write: no tokens on row id=" + item.commentId
                        + " author=" + item.author
                        + " reply=" + item.isReply
                        + ", trying session match");
        if (item.isReply && item.repliesToken != null
                && !item.repliesToken.isEmpty()) {
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentSession cached =
                    replyWriteSessions.get(item.repliesToken);
            if (cached != null) {
                io.github.shivytyahoo.youglidetube.lite.core
                        .AccountExtras.CommentWrite matched =
                        matchWrite(cached, item);
                if (matched != null) {
                    bindCommentWrite(item, matched);
                    action.onWrite(matched);
                    return;
                }
                // Cached thread session may predate this reply;
                // fall through and fetch a fresh one.
            }
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .fetchRepliesSession(this, item.repliesToken,
                            new InnerTube.Callback<io.github.shivytyahoo
                                    .youglidetube.lite.core.AccountExtras
                                    .CommentSession>() {
                                @Override
                                public void onResult(io.github.shivytyahoo
                                                             .youglidetube
                                                             .lite.core
                                                             .AccountExtras
                                                             .CommentSession s) {
                                    if (isFinishing() || isDestroyed()) {
                                        return;
                                    }
                                    replyWriteSessions.put(
                                            item.repliesToken, s);
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.AccountExtras
                                            .CommentWrite matched =
                                            matchWrite(s, item);
                                    bindCommentWrite(item, matched);
                                    action.onWrite(matched);
                                }

                                @Override
                                public void onError(String message) {
                                    if (onFail != null) {
                                        onFail.run();
                                    }
                                    if (onFail != null) {
                                        onFail.run();
                                    }
                                    showCommentError(message);
                                }
                            });
            return;
        }
        if (commentWriteSession != null) {
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentWrite matched =
                    matchWrite(commentWriteSession, item);
            if (matched != null) {
                bindCommentWrite(item, matched);
                action.onWrite(matched);
                return;
            }
            // The cached session was fetched before this comment was
            // posted, so it cannot contain its tokens. Fetch fresh.
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("Comment write: cached session miss, "
                            + "fetching fresh session");
        }
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchCommentSession(this, commentsForId,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .CommentSession>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.AccountExtras
                                                         .CommentSession s) {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                commentWriteSession = s;
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.AccountExtras.CommentWrite
                                        matched = matchWrite(s, item);
                                bindCommentWrite(item, matched);
                                action.onWrite(matched);
                            }

                            @Override
                            public void onError(String message) {
                                showCommentError(message);
                            }
                        });
    }

    private String commentLikeLabel(CommentItem item) {
        long base = parseCountText(item.likeCountText);
        long shown = base + item.likeDelta;
        if (shown <= 0) {
            return item.likeDelta > 0 ? "1" : "";
        }
        return indianCount(shown);
    }

    private static long parseCountText(String text) {
        if (text == null || text.trim().isEmpty()) {
            return 0;
        }
        String value = text.trim().replace(",", "");
        double multiplier = 1;
        if (value.endsWith("K") || value.endsWith("k")) {
            multiplier = 1000;
            value = value.substring(0, value.length() - 1);
        } else if (value.endsWith("L")) {
            multiplier = 100000;
            value = value.substring(0, value.length() - 1);
        } else if (value.endsWith("M")) {
            multiplier = 1000000;
            value = value.substring(0, value.length() - 1);
        } else if (value.endsWith("Cr")) {
            multiplier = 10000000;
            value = value.substring(0, value.length() - 2);
        }
        try {
            return Math.round(Double.parseDouble(value) * multiplier);
        } catch (Exception e) {
            return 0;
        }
    }

    /** Like/dislike a comment or reply, counter moves on tap. */
    private interface TokenPicker {
        String pick(AccountExtras.CommentWrite write);
    }

    /** Fresh-token refresher for one row; see WatchActivity. */
    private AccountExtras.TokenRefresher commentTokenRefresher(
            final CommentItem item, final TokenPicker picker) {
        return new AccountExtras.TokenRefresher() {
            @Override
            public void refresh(final InnerTube.Callback<String> cb) {
                InnerTube.Callback<AccountExtras.CommentSession> done =
                        new InnerTube.Callback<
                                AccountExtras.CommentSession>() {
                            @Override
                            public void onResult(
                                    AccountExtras.CommentSession s) {
                                if (item.isReply
                                        && item.repliesToken != null
                                        && !item.repliesToken.isEmpty()) {
                                    replyWriteSessions.put(
                                            item.repliesToken, s);
                                } else {
                                    commentWriteSession = s;
                                }
                                AccountExtras.CommentWrite matched =
                                        matchWrite(s, item);
                                bindCommentWrite(item, matched);
                                String token = matched == null ? ""
                                        : picker.pick(matched);
                                if (token == null || token.isEmpty()) {
                                    cb.onError("No fresh token for "
                                            + "this comment.");
                                } else {
                                    cb.onResult(token);
                                }
                            }

                            @Override
                            public void onError(String message) {
                                cb.onError(message);
                            }
                        };
                if (item.isReply && item.repliesToken != null
                        && !item.repliesToken.isEmpty()) {
                    AccountExtras.fetchRepliesSession(
                            ShortsActivity.this, item.repliesToken,
                            done);
                } else {
                    AccountExtras.fetchCommentSession(
                            ShortsActivity.this, commentsForId, done);
                }
            }
        };
    }

    private static String voteEndpoint(AccountExtras.CommentWrite w,
            int before, int after) {
        if (w == null) {
            return "";
        }
        if (after == 1) {
            return w.likeEndpointJson;
        }
        if (after == -1) {
            return w.dislikeEndpointJson;
        }
        if (before == 1) {
            return w.unlikeEndpointJson.isEmpty()
                    ? w.likeEndpointJson : w.unlikeEndpointJson;
        }
        if (before == -1) {
            return w.undislikeEndpointJson.isEmpty()
                    ? w.dislikeEndpointJson : w.undislikeEndpointJson;
        }
        return "";
    }

    private void voteComment(final CommentItem item, final int direction) {
        if (!requireCommentSignIn(direction > 0
                ? "like comments" : "dislike comments")) {
            return;
        }
        final String guardKey = EngagementGuards.voteKey("shorts", item);
        if (!EngagementGuards.tryAcquire(guardKey)) {
            return;
        }
        final int before = item.voteState;
        final int after = before == direction ? 0 : direction;
        item.voteState = after;
        item.likeDelta += (after == 1 ? 1 : 0) - (before == 1 ? 1 : 0);
        commentsAdapter.notifyDataSetChanged();
        withCommentWrite(item, new WriteAction() {
            @Override
            public void onWrite(io.github.shivytyahoo.youglidetube.lite
                                        .core.AccountExtras.CommentWrite w) {
                String endpoint = voteEndpoint(w, before, after);
                io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                        .log("Comment vote tap direction=" + direction
                                + " before=" + before + " after=" + after
                                + " endpoint="
                                + (endpoint == null || endpoint.isEmpty()
                                        ? "missing" : "present")
                                + " id=" + item.commentId);
                if (endpoint == null || endpoint.isEmpty()) {
                    EngagementGuards.release(guardKey);
                    revertVote(item, before);
                    showCommentError("Could not "
                            + (direction > 0 ? "like" : "dislike")
                            + " this comment. Try again.");
                    return;
                }
                io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                        .performCommentActionWithRefresh(
                                ShortsActivity.this, endpoint,
                                commentTokenRefresher(item,
                                        new TokenPicker() {
                                            @Override
                                            public String pick(
                                                    AccountExtras
                                                            .CommentWrite w) {
                                                return voteEndpoint(w,
                                                        before, after);
                                            }
                                        }),
                                new InnerTube.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean r) {
                                        EngagementGuards.release(
                                                guardKey);
                                        io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .Diagnostics.log(
                                                "Comment vote "
                                                        + (direction > 0
                                                        ? "like" : "dislike")
                                                        + " accepted");
                                    }

                                    @Override
                                    public void onError(String message) {
                                        EngagementGuards.release(
                                                guardKey);
                                        revertVote(item, before);
                                        showCommentError(message);
                                    }
                                });
            }
        }, new Runnable() {
            @Override
            public void run() {
                EngagementGuards.release(guardKey);
                revertVote(item, before);
            }
        });
    }

    private void revertVote(CommentItem item, int before) {
        item.likeDelta += (before == 1 ? 1 : 0)
                - (item.voteState == 1 ? 1 : 0);
        item.voteState = before;
        if (commentsAdapter != null) {
            commentsAdapter.notifyDataSetChanged();
        }
    }

    private void toggleReplies(final CommentItem parent) {
        if (commentsAdapter.isExpanded(parent)) {
            commentsAdapter.removeReplies(parent);
            return;
        }
        if (parent.repliesToken == null
                || parent.repliesToken.isEmpty()) {
            Ui.safeToast(this, "Replies could not be loaded.",
                    android.widget.Toast.LENGTH_SHORT);
            return;
        }
        Ui.safeToast(this, "Loading replies...",
                android.widget.Toast.LENGTH_SHORT);
        InnerTube.commentReplies(parent.repliesToken,
                new InnerTube.Callback<CommentsPage>() {
                    @Override
                    public void onResult(CommentsPage page) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (page.comments.isEmpty()) {
                            Ui.safeToast(ShortsActivity.this,
                                    "No replies returned.",
                                    android.widget.Toast.LENGTH_SHORT);
                            return;
                        }
                        if (page.continuation != null
                                && !page.continuation.isEmpty()) {
                            replyContinuations.put(
                                    commentsAdapter.keyOf(parent),
                                    page.continuation);
                        } else {
                            replyContinuations.remove(
                                    commentsAdapter.keyOf(parent));
                        }
                        commentsAdapter.insertReplies(parent,
                                page.comments);
                    }

                    @Override
                    public void onError(String message) {
                        showCommentError(message);
                    }
                });
    }

    /** Next page of an expanded thread, appended in place. */
    private void loadMoreReplies(final CommentItem parent) {
        final String key = commentsAdapter.keyOf(parent);
        final String token = replyContinuations.get(key);
        if (token == null || token.isEmpty()) {
            return;
        }
        final String forId = commentsForId;
        Ui.safeToast(this, "Loading replies...",
                android.widget.Toast.LENGTH_SHORT);
        InnerTube.commentReplies(token,
                new InnerTube.Callback<CommentsPage>() {
                    @Override
                    public void onResult(CommentsPage page) {
                        if (isFinishing() || isDestroyed()
                                || !forId.equals(commentsForId)) {
                            return;
                        }
                        if (page.continuation != null
                                && !page.continuation.isEmpty()
                                && !page.continuation.equals(token)) {
                            replyContinuations.put(key,
                                    page.continuation);
                        } else {
                            replyContinuations.remove(key);
                        }
                        commentsAdapter.appendReplies(parent,
                                page.comments);
                    }

                    @Override
                    public void onError(String message) {
                        // Token stays put: tapping again retries.
                        showCommentError(message);
                    }
                });
    }

    private void replyToComment(final CommentItem item) {
        if (!requireCommentSignIn("reply to comments")) {
            return;
        }
        String handle = item.author.startsWith("@")
                ? item.author : "@" + item.author;
        showTextDialog("Reply to " + handle, "Add a reply",
                item.isReply ? handle + " " : "", "Reply",
                new TextAction() {
                    @Override
                    public void onText(final String text) {
                        withCommentWrite(item, new WriteAction() {
                            @Override
                            public void onWrite(io.github.shivytyahoo
                                                        .youglidetube.lite
                                                        .core.AccountExtras
                                                        .CommentWrite w) {
                                if (w == null
                                        || w.createReplyParams.isEmpty()) {
                                    showCommentError(
                                            "Replies are not available "
                                                    + "for this comment.");
                                    return;
                                }
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.AccountExtras.replyCommentWithRefresh(
                                        ShortsActivity.this,
                                        w.createReplyParams, text,
                                        commentTokenRefresher(item,
                                                new TokenPicker() {
                                                    @Override
                                                    public String pick(
                                                            AccountExtras.CommentWrite w) {
                                                        return w.createReplyParams;
                                                    }
                                                }),
                                        new InnerTube.Callback<Boolean>() {
                                            @Override
                                            public void onResult(Boolean r) {
                                                if (isFinishing()
                                                        || isDestroyed()) {
                                                    return;
                                                }
                                                Ui.safeToast(
                                                        ShortsActivity.this,
                                                        "Reply posted",
                                                        android.widget.Toast
                                                                .LENGTH_SHORT);
                                                if (!item.isReply) {
                                                    commentsAdapter
                                                            .removeReplies(
                                                                    item);
                                                    toggleReplies(item);
                                                } else {
                                                    CommentItem mine =
                                                            ownCommentItem(text, true);
                                                    highlightCommentKey =
                                                            commentsAdapter.keyOf(mine);
                                                    commentsAdapter.insertAfter(item, mine);
                                                }
                                            }

                                            @Override
                                            public void onError(String m) {
                                                showCommentError(m);
                                            }
                                        });
                            }
                        });
                    }
                });
    }

    private void editCommentItem(final CommentItem item) {
        if (!requireCommentSignIn("edit comments")) {
            return;
        }
        showTextDialog(item.isReply ? "Edit reply" : "Edit comment",
                "Comment text", item.text, "Save", new TextAction() {
                    @Override
                    public void onText(final String text) {
                        withCommentWrite(item, new WriteAction() {
                            @Override
                            public void onWrite(io.github.shivytyahoo
                                                        .youglidetube.lite
                                                        .core.AccountExtras
                                                        .CommentWrite w) {
                                InnerTube.Callback<Boolean> done =
                                        new InnerTube.Callback<Boolean>() {
                                            @Override
                                            public void onResult(Boolean r) {
                                                if (isFinishing()
                                                        || isDestroyed()) {
                                                    return;
                                                }
                                                item.text = text;
                                                commentsAdapter
                                                        .notifyDataSetChanged();
                                                Ui.safeToast(
                                                        ShortsActivity.this,
                                                        "Comment updated",
                                                        android.widget.Toast
                                                                .LENGTH_SHORT);
                                            }

                                            @Override
                                            public void onError(String m) {
                                                showCommentError(m);
                                            }
                                        };
                                if (w != null && item.isReply
                                        && !w.updateReplyParams.isEmpty()) {
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.AccountExtras
                                            .editReplyWithRefresh(ShortsActivity.this,
                                                    w.updateReplyParams,
                                                    text,
                                                    commentTokenRefresher(item,
                                                            new TokenPicker() {
                                                                @Override
                                                                public String pick(
                                                                        AccountExtras.CommentWrite w) {
                                                                    return w.updateReplyParams;
                                                                }
                                                            }),
                                                    done);
                                } else if (w != null
                                        && !w.updateCommentParams.isEmpty()) {
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.AccountExtras
                                            .editCommentWithRefresh(ShortsActivity.this,
                                                    w.updateCommentParams,
                                                    text,
                                                    commentTokenRefresher(item,
                                                            new TokenPicker() {
                                                                @Override
                                                                public String pick(
                                                                        AccountExtras.CommentWrite w) {
                                                                    return w.updateCommentParams;
                                                                }
                                                            }),
                                                    done);
                                } else {
                                    showCommentError(item.isOwn
                                            ? "Your comment is still "
                                                    + "syncing. Try again "
                                                    + "in a moment."
                                            : "Only your own comments "
                                                    + "can be edited.");
                                }
                            }
                        });
                    }
                });
    }

    private void deleteCommentItem(final CommentItem item) {
        if (!requireCommentSignIn("delete comments")) {
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this,
                item.isReply ? "Delete reply?" : "Delete comment?",
                18, Ui.TEXT, true));
        TextView body = Ui.text(this, item.text, 14,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams bodyParams = wrap();
        bodyParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 12));
        box.addView(body, bodyParams);
        Button delete = Ui.button(this, "Delete");
        box.addView(delete);
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(cancel, cancelParams);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        delete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                withCommentWrite(item, new WriteAction() {
                    @Override
                    public void onWrite(io.github.shivytyahoo.youglidetube
                                                .lite.core.AccountExtras
                                                .CommentWrite w) {
                        if (w == null || w.deleteEndpointJson.isEmpty()) {
                            showCommentError(item.isOwn
                                    ? "Your comment is still syncing. "
                                            + "Try again in a moment."
                                    : "Only your own comments can "
                                            + "be deleted.");
                            return;
                        }
                        io.github.shivytyahoo.youglidetube.lite.core
                                .AccountExtras.performCommentActionWithRefresh(
                                ShortsActivity.this, w.deleteEndpointJson,
                                commentTokenRefresher(item,
                                        new TokenPicker() {
                                            @Override
                                            public String pick(
                                                    AccountExtras.CommentWrite w) {
                                                return w.deleteEndpointJson;
                                            }
                                        }),
                                new InnerTube.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean r) {
                                        if (isFinishing() || isDestroyed()) {
                                            return;
                                        }
                                        int removed = commentsAdapter
                                                .removeItem(item);
                                        if (commentsCountValue > 0) {
                                            commentsCountValue = Math.max(0,
                                                    commentsCountValue
                                                            - Math.max(1,
                                                                    removed));
                                            refreshCommentsTitle();
                                        }
                                        Ui.safeToast(ShortsActivity.this,
                                                "Comment deleted",
                                                android.widget.Toast
                                                        .LENGTH_SHORT);
                                    }

                                    @Override
                                    public void onError(String m) {
                                        showCommentError(m);
                                    }
                                });
                    }
                });
            }
        });
        showScrollableDialog(dialog, box, cancel);
    }

    private void showCommentMenu(final CommentItem item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        String handle = item.author.startsWith("@")
                ? item.author : "@" + item.author;
        box.addView(Ui.text(this, handle, 17, Ui.TEXT, true));
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        io.github.shivytyahoo.youglidetube.lite.core.Auth auth =
                io.github.shivytyahoo.youglidetube.lite.core.Auth
                        .get(this);
        boolean own = item.isOwn || !item.deleteEndpointJson.isEmpty()
                || !item.updateCommentParams.isEmpty()
                || !item.updateReplyParams.isEmpty()
                || (auth.accountHandle() != null
                        && auth.accountHandle().equals(item.author))
                || (auth.accountName() != null
                        && auth.accountName().equals(item.author));
        java.util.List<String> labelList =
                new java.util.ArrayList<String>();
        labelList.add(item.voteState == 1 ? "Remove like" : "Like");
        labelList.add(item.voteState == -1
                ? "Remove dislike" : "Dislike");
        labelList.add("Reply");
        if (!item.isReply && item.replyCountText != null
                && !item.replyCountText.isEmpty()
                && !"0".equals(item.replyCountText)) {
            labelList.add(commentsAdapter.isExpanded(item)
                    ? "Hide replies"
                    : "View " + item.replyCountText + " replies");
            String moreToken = commentsAdapter.isExpanded(item)
                    ? replyContinuations.get(
                            commentsAdapter.keyOf(item)) : null;
            if (moreToken != null && !moreToken.isEmpty()) {
                labelList.add("View more replies");
            }
        }
        if (item.channelId != null && !item.channelId.isEmpty()) {
            labelList.add("Open channel");
        }
        labelList.add("Copy text");
        if (own) {
            labelList.add("Edit");
            labelList.add("Delete");
        }
        String[] labels = labelList.toArray(
                new String[labelList.size()]);
        View firstButton = null;
        for (final String label : labels) {
            Button button = Ui.button(this, label);
            if (firstButton == null) {
                firstButton = button;
            }
            LinearLayout.LayoutParams params = wrap();
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    if ("Like".equals(label)
                            || "Remove like".equals(label)) {
                        voteComment(item, 1);
                    } else if ("Dislike".equals(label)
                            || "Remove dislike".equals(label)) {
                        voteComment(item, -1);
                    } else if ("Reply".equals(label)) {
                        replyToComment(item);
                    } else if (label.startsWith("View ")
                            && label.endsWith(" replies")
                            && !"View more replies".equals(label)
                            || "Hide replies".equals(label)) {
                        toggleReplies(item);
                    } else if ("View more replies".equals(label)) {
                        loadMoreReplies(item);
                    } else if ("Open channel".equals(label)) {
                        Intent intent = new Intent(ShortsActivity.this,
                                ChannelActivity.class);
                        intent.putExtra(
                                ChannelActivity.EXTRA_CHANNEL_ID,
                                item.channelId);
                        intent.putExtra(
                                ChannelActivity.EXTRA_CHANNEL_NAME,
                                item.author);
                        intent.putExtra(
                                ChannelActivity.EXTRA_CHANNEL_AVATAR,
                                item.avatarUrl);
                        startActivity(intent);
                    } else if ("Copy text".equals(label)) {
                        android.content.ClipboardManager clipboard =
                                (android.content.ClipboardManager)
                                        getSystemService(CLIPBOARD_SERVICE);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(
                                    android.content.ClipData.newPlainText(
                                            "comment", item.text));
                        }
                        Ui.safeToast(ShortsActivity.this, "Comment copied",
                                android.widget.Toast.LENGTH_SHORT);
                    } else if ("Edit".equals(label)) {
                        editCommentItem(item);
                    } else {
                        deleteCommentItem(item);
                    }
                }
            });
        }
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(close, closeParams);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        showScrollableDialog(dialog, box, firstButton);
    }

    private void showTextDialog(String title, String hint, String initial,
                                String actionLabel,
                                final TextAction action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 18, Ui.TEXT, true));
        final android.widget.EditText field =
                new android.widget.EditText(this);
        field.setHint(hint);
        field.setText(initial);
        field.setSelection(field.getText().length());
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setBackground(editTextBackground());
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        field.setMinLines(2);
        field.setMaxLines(5);
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 320),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        box.addView(field, fieldParams);
        Button post = Ui.buttonWithIcon(this, actionLabel,
                IconButton.PLUS);
        box.addView(post);
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(cancel, cancelParams);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        post.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = field.getText().toString().trim();
                if (text.isEmpty()) {
                    return;
                }
                Ui.safeDismiss(dialog);
                action.onText(text);
            }
        });
        showScrollableDialog(dialog, box, field);
    }

    /** EditText background with a visible focused state (TV + phone). */
    private StateListDrawable editTextBackground() {
        GradientDrawable focused = Ui.rounded(this, Ui.SURFACE_LIGHT, 14);
        focused.setStroke(Ui.dp(this, 2), Ui.accent(this));
        GradientDrawable normal = Ui.rounded(this, Ui.SURFACE, 14);
        normal.setStroke(Ui.dp(this, 1), Ui.BORDER);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[0], normal);
        return states;
    }


    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static String indianCount(long value) {
        if (value >= 10000000L) {
            return trimZero(value / 10000000.0) + "Cr";
        }
        if (value >= 100000L) {
            return trimZero(value / 100000.0) + "L";
        }
        if (value >= 1000L) {
            return trimZero(value / 1000.0) + "K";
        }
        return String.valueOf(value);
    }

    private static String trimZero(double value) {
        String text = String.format(java.util.Locale.US, "%.1f", value);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2)
                : text;
    }

    private void openChannel() {
        ShortsApi.Short item = current();
        if (item == null || item.item.channelId.isEmpty()) {
            toast("Channel is still loading.");
            return;
        }
        Intent intent = new Intent(this, ChannelActivity.class);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID, item.item.channelId);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, item.item.channel);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                item.item.channelAvatarUrl);
        startActivity(intent);
    }

    private void share() {
        ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, item.item.title);
        intent.putExtra(Intent.EXTRA_TEXT,
                "https://www.youtube.com/shorts/" + item.item.id);
        startActivity(Intent.createChooser(intent, "Share Short"));
    }

    private void toast(String message) {
        Ui.safeToast(ShortsActivity.this, message, android.widget.Toast.LENGTH_SHORT);
    }

    private static String emptyIfNull(String value) {
        return value == null ? "" : value;
    }

    // ---------------------------------------------------------------- layout

    private View buildLayout() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);

        surfaceView = new SurfaceView(this);
        FrameLayout.LayoutParams surfaceParams = matchParent();
        surfaceParams.gravity = Gravity.CENTER;
        root.addView(surfaceView, surfaceParams);

        // Poster sits above the surface so a swipe never shows the last
        // Short's final frame; first rendered frame hides it.
        posterView = new ImageView(this);
        posterView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(posterView, matchParent());

        root.addView(buildTopBar(), topBarParams());
        root.addView(buildRail(), railParams());
        root.addView(buildMeta(), metaParams());

        pausedView = Ui.text(this, "Paused", 17, Ui.TEXT, true);
        pausedView.setBackground(Ui.rounded(this, 0xB3000000, 8));
        int pausedPad = Ui.dp(this, 16);
        pausedView.setPadding(pausedPad, Ui.dp(this, 8), pausedPad, Ui.dp(this, 8));
        pausedView.setVisibility(View.GONE);
        FrameLayout.LayoutParams pausedParams = wrapParams();
        pausedParams.gravity = Gravity.CENTER;
        root.addView(pausedView, pausedParams);

        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinnerParams = wrapParams();
        spinnerParams.gravity = Gravity.CENTER;
        root.addView(spinner, spinnerParams);

        errorBox = buildErrorBox();
        FrameLayout.LayoutParams errorParams = wrapParams();
        errorParams.gravity = Gravity.CENTER;
        errorParams.setMargins(Ui.dp(this, 24), 0, Ui.dp(this, 24), 0);
        root.addView(errorBox, errorParams);

        seekTimeView = Ui.text(this, "", 14, Ui.TEXT, true);
        seekTimeView.setBackground(Ui.rounded(this, 0xB3000000, 999));
        seekTimeView.setPadding(Ui.dp(this, 12), Ui.dp(this, 5),
                Ui.dp(this, 12), Ui.dp(this, 5));
        seekTimeView.setVisibility(View.GONE);
        FrameLayout.LayoutParams seekTimeParams = wrapParams();
        seekTimeParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        seekTimeParams.setMargins(0, 0, 0, Ui.dp(this, 36));
        root.addView(seekTimeView, seekTimeParams);
        // Real seek bar: 24dp touch target, drag scrub + tap jump,
        // time preview while scrubbing. Consumes its own touches so
        // swipe up/down and tap-pause elsewhere are untouched.
        progressBar = new SeekBar(this);
        progressBar.setMax(1000);
        progressBar.setProgress(0);
        Ui.styleSeekBar(this, progressBar);
        progressBar.setFocusable(true);
        progressBar.setContentDescription("Seek");
        progressBar.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        progressBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int progress,
                                                  boolean fromUser) {
                        if (!fromUser || player == null) {
                            return;
                        }
                        long duration = player.getDuration();
                        if (duration <= 0) {
                            return;
                        }
                        // Preview only while scrubbing; the seek
                        // commits once, on release.
                        showSeekLabel(duration * progress / 1000, duration);
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                        scrubbing = true;
                        handler.removeCallbacks(seekLabelHide);
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                        scrubbing = false;
                        if (player != null && current() != null) {
                            long duration = player.getDuration();
                            if (duration > 0) {
                                player.seekTo(duration
                                        * bar.getProgress() / 1000);
                            }
                        }
                        handler.removeCallbacks(seekLabelHide);
                        handler.postDelayed(seekLabelHide, 900);
                    }
                });
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 24));
        progressParams.gravity = Gravity.BOTTOM;
        root.addView(progressBar, progressParams);

        // Comments sheet over the lower part of the Short; the video
        // keeps playing above it and closing returns to the exact
        // same frame — no page change, no player hand-off.
        commentsSheet = (LinearLayout) buildCommentsSheet();
        root.addView(commentsSheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        resizeCommentsSheet();
        return root;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(this, tv ? 28 : 12);
        bar.setPadding(pad, Ui.dp(this, 10), pad, Ui.dp(this, 8));
        IconButton close = new IconButton(this, IconButton.CLOSE, "Close");
        close.setFlat(true);
        close.setGlyphFraction(0.5f);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleBack();
            }
        });
        bar.addView(close, new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView heading = Ui.text(this, "Shorts", tv ? 24 : 19, Ui.TEXT, true);
        heading.setShadowLayer(Ui.dp(this, 3), 0, Ui.dp(this, 1), 0xCC000000);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        headingParams.setMargins(Ui.dp(this, 6), 0, 0, 0);
        bar.addView(heading, headingParams);
        return bar;
    }

    private FrameLayout.LayoutParams topBarParams() {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.TOP;
        return params;
    }

    /**
     * Right action rail like the official/main app: small circular icon
     * buttons (48dp, translucent dark circle, white glyph) with an 11sp
     * count label under each. No Prev/Next pills — swipe (phone) or
     * D-pad up/down (TV) changes the Short.
     */
    private View buildRail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        likeButton = railIcon(IconButton.LIKE, "Like");
        likeLabel = railLabel("Like");
        rail.addView(railItem(likeButton, likeLabel, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleLike();
            }
        }));
        dislikeButton = railIcon(IconButton.DISLIKE, "Dislike");
        dislikeLabel = railLabel("Dislike");
        rail.addView(railItem(dislikeButton, dislikeLabel,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        toggleDislike();
                    }
                }));
        commentsButton = railIcon(IconButton.COMMENTS, "Comments");
        commentsLabel = railLabel("Comments");
        rail.addView(railItem(commentsButton, commentsLabel,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openComments();
                    }
                }));
        saveButton = railIcon(IconButton.SAVE, "Save");
        saveLabel = railLabel("Save");
        rail.addView(railItem(saveButton, saveLabel,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        saveCurrent();
                    }
                }));
        shareButton = railIcon(IconButton.SHARE, "Share");
        rail.addView(railItem(shareButton, railLabel("Share"),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        share();
                    }
                }));
        moreButton = railIcon(IconButton.MORE_VERTICAL, "More options");
        rail.addView(railItem(moreButton, railLabel("More"),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showMoreOptions();
                    }
                }));
        rail.addView(buildRailAvatar());
        return rail;
    }

    /**
     * Auto caps at display size; a manual lock stays locked, clamped
     * to the nearest rendition this Short actually has (a 1440p lock
     * on a 1080p Short selects 1080p, never an unsatisfiable minimum
     * that leaves the player with no track). Quality identity is the
     * short side: 1080x1920 is "1080p".
     */
    private void applyShortsQuality() {
        if (trackSelector == null) {
            return;
        }
        DefaultTrackSelector.Parameters.Builder builder =
                trackSelector.buildUponParameters();
        if (lockedHeight > 0) {
            int boundHeight = lockedBoundHeight();
            builder.setMinVideoSize(0, boundHeight);
            builder.setMaxVideoSize(10000, boundHeight);
        } else {
            android.util.DisplayMetrics metrics =
                    getResources().getDisplayMetrics();
            // Bound by the long side both ways: a portrait Short's
            // 720x1280 / 1080x1920 rung must fit a landscape TV,
            // where width x height would cap Auto below 720p.
            int longSide = Math.max(metrics.widthPixels,
                    metrics.heightPixels);
            builder.setMinVideoSize(0, 0);
            builder.setMaxVideoSize(longSide, longSide);
        }
        trackSelector.setParameters(builder.build());
    }

    /**
     * Player-height bound for the locked short side: the height of
     * the nearest available rendition (1920 for a 1080p portrait
     * lock), or the 16:9 estimate before streams are known.
     */
    private int lockedBoundHeight() {
        StreamFormat nearest = null;
        int bestDiff = Integer.MAX_VALUE;
        if (lastResult != null) {
            java.util.List<StreamFormat> all =
                    new ArrayList<StreamFormat>(lastResult.adaptive);
            all.addAll(lastResult.progressive);
            for (StreamFormat f : all) {
                if (!f.hasVideo && f.width == 0) {
                    continue;
                }
                int side = shortSide(f);
                if (side <= 0) {
                    continue;
                }
                int diff = Math.abs(side - lockedHeight);
                if (nearest == null || diff < bestDiff
                        || (diff == bestDiff
                                && f.height > nearest.height)) {
                    nearest = f;
                    bestDiff = diff;
                }
            }
        }
        if (nearest != null && nearest.height > 0) {
            return nearest.height;
        }
        return lockedHeight * 16 / 9;
    }

    /** Nearest available short side to the lock, for honest labels. */
    private int effectiveLockedHeight() {
        if (lockedHeight <= 0 || lastResult == null) {
            return lockedHeight;
        }
        int best = lockedHeight;
        int bestDiff = Integer.MAX_VALUE;
        java.util.List<StreamFormat> all =
                new ArrayList<StreamFormat>(lastResult.adaptive);
        all.addAll(lastResult.progressive);
        for (StreamFormat f : all) {
            int side = shortSide(f);
            if (side <= 0) {
                continue;
            }
            int diff = Math.abs(side - lockedHeight);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = side;
            }
        }
        return best;
    }

    private void showQualityOptions() {
        java.util.TreeSet<Integer> heights =
                new java.util.TreeSet<Integer>();
        if (lastResult != null) {
            for (StreamFormat format : lastResult.adaptive) {
                int side = shortSide(format);
                if (side > 0) {
                    heights.add(side);
                }
            }
            for (StreamFormat format : lastResult.progressive) {
                int side = shortSide(format);
                if (side > 0) {
                    heights.add(side);
                }
            }
        }
        if (heights.isEmpty()) {
            heights.addAll(java.util.Arrays.asList(
                    360, 480, 720, 1080));
        }
        final java.util.List<Integer> options =
                new java.util.ArrayList<Integer>();
        options.add(0);
        options.addAll(heights);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Quality", 18, Ui.TEXT, true));
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        // A lock this Short has no exact rung for still marks the
        // nearest rung, so the dialog never shows nothing chosen.
        int selectedHeight = 0;
        if (lockedHeight > 0) {
            int bestDiff = Integer.MAX_VALUE;
            for (int height : options) {
                if (height <= 0) {
                    continue;
                }
                int diff = Math.abs(height - lockedHeight);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    selectedHeight = height;
                }
            }
        }
        View selected = null;
        for (final int height : options) {
            String label = (height == 0 ? "Auto" : height + "p")
                    + (height == selectedHeight ? "  \u2713" : "");
            Button button = Ui.button(this, label);
            if (height == selectedHeight) {
                selected = button;
            }
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    lockedHeight = height;
                    getSharedPreferences("lite", MODE_PRIVATE).edit()
                            .putInt("shorts_quality_height", height)
                            .apply();
                    applyShortsQuality();
                    reapplyProgressiveQuality();
                    Ui.safeDismiss(dialog);
                    int effective = effectiveLockedHeight();
                    toast(height == 0 ? "Quality Auto"
                            : "Quality " + effective + "p locked"
                                    + (effective != height
                                            ? " (nearest available)"
                                            : ""));
                }
            });
        }
        showScrollableDialog(dialog, box, selected);
    }

    /**
     * A quality change while the progressive fallback is playing
     * re-picks the nearest progressive rendition in place, keeping
     * position and the user's pause state.
     */
    private void reapplyProgressiveQuality() {
        if (!progressiveTried || lastResult == null || player == null
                || lastResult.progressive.isEmpty()
                || current() == null) {
            return;
        }
        long position = Math.max(0, player.getCurrentPosition());
        HttpDataSource.Factory httpFactory =
                new SegmentHttpDataSource.Factory(
                        lastResult.clientUserAgent, true);
        player.setMediaSource(progressiveSource(httpFactory, lastResult));
        player.seekTo(position);
        player.prepare();
        player.setPlayWhenReady(!userPaused);
    }

    private void showMoreOptions() {
        ShortsApi.Short item = current();
        boolean disliked = item != null
                && likeState(item.item.id) == -1;
        String[] labels = {"Quality", "Playback speed", "Download",
                disliked ? "Remove dislike" : "Dislike",
                "Open channel", "Watch in player", "Share"};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "More options", 18, Ui.TEXT, true));
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box).create();
        View firstButton = null;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button button = Ui.button(this, labels[i]);
            if (firstButton == null) {
                firstButton = button;
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    if (index == 0) {
                        showQualityOptions();
                    } else if (index == 1) {
                        showSpeedOptions();
                    } else if (index == 2) {
                        showDownloadPicker();
                    } else if (index == 3) {
                        toggleDislike();
                    } else if (index == 4) {
                        openChannel();
                    } else if (index == 5) {
                        openInPlayer();
                    } else {
                        share();
                    }
                }
            });
        }
        showScrollableDialog(dialog, box, firstButton);
    }

    /** Playback speed, same choices and stored setting as Watch. */
    private void showSpeedOptions() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Playback speed", 18, Ui.TEXT, true));
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        View selected = null;
        for (final float speed : Settings.speedPresets(this)) {
            boolean current = speed == playbackSpeed;
            Button button = Ui.button(this,
                    Settings.speedLabel(speed)
                            + (current ? "  \u2713" : ""));
            if (current) {
                selected = button;
            }
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    playbackSpeed = speed;
                    Settings.setPlaybackSpeed(ShortsActivity.this,
                            speed);
                    if (player != null) {
                        player.setPlaybackSpeed(speed);
                    }
                    Ui.safeDismiss(dialog);
                    toast("Speed " + Settings.speedLabel(speed));
                }
            });
        }
        showScrollableDialog(dialog, box, selected);
    }

    private IconButton railIcon(int icon, String description) {
        IconButton button = new IconButton(this, icon, description);
        button.setFlat(true);
        // Reference rail: plain white glyphs, no circles.
        button.setGlyphFraction(0.62f);
        return button;
    }

    /** Viewport height in dp, for sizing the rail to short TVs. */
    private int viewportHeightDp() {
        int heightDp = getResources().getConfiguration().screenHeightDp;
        if (heightDp > 0
                && heightDp != Configuration.SCREEN_HEIGHT_DP_UNDEFINED) {
            return heightDp;
        }
        android.util.DisplayMetrics metrics =
                getResources().getDisplayMetrics();
        return metrics.density > 0
                ? (int) (metrics.heightPixels / metrics.density) : 0;
    }

    /** Short TV (e.g. 540dp high): labels go, buttons shrink. */
    private boolean compactRail() {
        return tv && viewportHeightDp() < 600;
    }

    /** Very short TV (360dp): rail must still fit whole. */
    private boolean tinyRail() {
        return tv && viewportHeightDp() < 480;
    }

    /** Mid-height TV: smaller rail so it still fits whole. */
    private boolean mediumRail() {
        return tv && !compactRail() && viewportHeightDp() < 720;
    }

    private TextView railLabel(String text) {
        TextView label = Ui.text(this, text,
                mediumRail() ? 10 : 11, Ui.TEXT, true);
        if (compactRail()) {
            // No room for labels on a 540dp-high TV; the glyphs and
            // their content descriptions still say what each does.
            label.setVisibility(View.GONE);
        }
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setShadowLayer(Ui.dp(this, 3), 0, Ui.dp(this, 1), 0xCC000000);
        return label;
    }

    private View railItem(IconButton button, TextView label,
                          View.OnClickListener listener) {
        button.setOnClickListener(listener);
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        int size = Ui.dp(this, tinyRail() ? 36
                : compactRail() ? 44
                : mediumRail() ? 48 : tv ? 56 : 48);
        item.addView(button, new LinearLayout.LayoutParams(size, size));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 64), ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.setMargins(0, Ui.dp(this, 2), 0, 0);
        item.addView(label, labelParams);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 64), ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this,
                tinyRail() ? 2 : compactRail() ? 4
                        : mediumRail() ? 6 : 10), 0, 0);
        item.setLayoutParams(params);
        return item;
    }

    /** Channel avatar at the rail foot with a subscribe + badge. */
    private View buildRailAvatar() {
        FrameLayout holder = new FrameLayout(this);
        channelAvatarView = new AvatarView(this);
        channelAvatarView.setFocusable(true);
        channelAvatarView.setClickable(true);
        channelAvatarView.setContentDescription("Subscribe");
        channelAvatarView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSubscribe();
            }
        });
        int size = Ui.dp(this, compactRail() ? 40
                : mediumRail() ? 46 : tv ? 52 : 44);
        FrameLayout.LayoutParams avatarParams =
                new FrameLayout.LayoutParams(size, size);
        avatarParams.gravity = Gravity.CENTER_HORIZONTAL;
        holder.addView(channelAvatarView, avatarParams);
        subscribeBadge = Ui.text(this, "+", 15, Color.WHITE, true);
        subscribeBadge.setGravity(Gravity.CENTER);
        subscribeBadge.setBackground(Ui.rounded(this, Ui.accent(this), 9));
        int badge = Ui.dp(this, 18);
        FrameLayout.LayoutParams badgeParams =
                new FrameLayout.LayoutParams(badge, badge);
        badgeParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        holder.addView(subscribeBadge, badgeParams);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 64), Ui.dp(this, compactRail() ? 46
                        : mediumRail() ? 54 : tv ? 64 : 56));
        params.setMargins(0, Ui.dp(this,
                compactRail() ? 6 : mediumRail() ? 8 : 12), 0, 0);
        holder.setLayoutParams(params);
        return holder;
    }

    private FrameLayout.LayoutParams railParams() {
        FrameLayout.LayoutParams params = wrapParams();
        params.gravity = Gravity.BOTTOM | Gravity.END;
        params.setMargins(0, 0, Ui.dp(this, tv ? 24 : 8),
                Ui.dp(this, compactRail() ? 28
                        : mediumRail() ? 36 : tv ? 48 : 28));
        return params;
    }

    private void saveCurrent() {
        ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        boolean saved = LibraryStore.toggleWatchLater(this, item.item);
        refreshActionLabels();
        toast(saved ? "Saved to Watch Later" : "Removed from Watch Later");
    }

    /** Bottom-left: handle + Subscribe row above a 2-line title. */
    private View buildMeta() {
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, tv ? 28 : 14);
        meta.setPadding(pad, Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 16));

        LinearLayout channelRow = new LinearLayout(this);
        channelRow.setOrientation(LinearLayout.HORIZONTAL);
        channelRow.setGravity(Gravity.CENTER_VERTICAL);
        metaAvatarView = new AvatarView(this);
        LinearLayout.LayoutParams metaAvatarParams =
                new LinearLayout.LayoutParams(Ui.dp(this, 36),
                        Ui.dp(this, 36));
        metaAvatarParams.setMargins(0, 0, Ui.dp(this, 10), 0);
        channelRow.addView(metaAvatarView, metaAvatarParams);
        channelButton = Ui.text(this, "Channel", 15, Ui.TEXT, true);
        channelButton.setSingleLine(true);
        channelButton.setEllipsize(TextUtils.TruncateAt.END);
        channelButton.setShadowLayer(Ui.dp(this, 3), 0, Ui.dp(this, 1),
                0xCC000000);
        channelButton.setClickable(true);
        channelButton.setFocusable(true);
        channelButton.setPadding(Ui.dp(this, 8), Ui.dp(this, 5),
                Ui.dp(this, 8), Ui.dp(this, 5));
        channelButton.setBackground(Ui.focusableBackground(this,
                Color.TRANSPARENT, 999));
        channelButton.setContentDescription("Open channel");
        channelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openChannel();
            }
        });
        channelRow.addView(channelButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        subscribeButton = Ui.button(this, "Subscribe");
        subscribeButton.setTextSize(13);
        subscribeButton.setMinHeight(Ui.dp(this, 34));
        subscribeButton.setPadding(Ui.dp(this, 14), Ui.dp(this, 4),
                Ui.dp(this, 14), Ui.dp(this, 4));
        LinearLayout.LayoutParams subscribeParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Ui.dp(this, 34));
        subscribeParams.setMargins(Ui.dp(this, 12), 0, 0, 0);
        subscribeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSubscribe();
            }
        });
        channelRow.addView(subscribeButton, subscribeParams);
        meta.addView(channelRow);

        titleView = Ui.text(this, "", tv ? 18 : 15, Ui.TEXT, false);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setShadowLayer(Ui.dp(this, 3), 0, Ui.dp(this, 1), 0xCC000000);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        meta.addView(titleView, titleParams);

        metaView = Ui.text(this, "", 12, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        metaParams.setMargins(0, Ui.dp(this, 4), 0, 0);
        meta.addView(metaView, metaParams);
        audioRow = new LinearLayout(this);
        audioRow.setOrientation(LinearLayout.HORIZONTAL);
        audioRow.setGravity(Gravity.CENTER_VERTICAL);
        audioRow.setClickable(true);
        audioRow.setFocusable(true);
        audioRow.setContentDescription("Audio track");
        audioRow.setBackground(Ui.focusableBackground(this,
                Color.TRANSPARENT, 999));
        audioRow.setPadding(Ui.dp(this, 6), Ui.dp(this, 3),
                Ui.dp(this, 10), Ui.dp(this, 3));
        audioRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAudioOptions();
            }
        });
        IconButton eq = new IconButton(this, IconButton.EQUALIZER, "Audio");
        eq.setFlat(true);
        eq.setFocusable(false);
        eq.setClickable(false);
        eq.setGlyphFraction(0.6f);
        audioRow.addView(eq, new LinearLayout.LayoutParams(
                Ui.dp(this, 24), Ui.dp(this, 24)));
        audioView = Ui.text(this, "", 12, Ui.TEXT, false);
        audioView.setSingleLine(true);
        audioView.setEllipsize(TextUtils.TruncateAt.END);
        audioView.setShadowLayer(Ui.dp(this, 3), 0, Ui.dp(this, 1),
                0xCC000000);
        LinearLayout.LayoutParams audioParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        audioParams.setMargins(Ui.dp(this, 6), 0, 0, 0);
        audioRow.addView(audioView, audioParams);
        LinearLayout.LayoutParams audioRowParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        audioRowParams.setMargins(0, Ui.dp(this, 4), 0, 0);
        meta.addView(audioRow, audioRowParams);
        return meta;
    }

    private FrameLayout.LayoutParams metaParams() {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.BOTTOM | Gravity.START;
        // Keep the title clear of the right rail at every width.
        params.setMargins(0, 0, Ui.dp(this, 76), Ui.dp(this, 6));
        return params;
    }

    private LinearLayout buildErrorBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(Ui.rounded(this, 0xE6000000, 12));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        errorText = Ui.text(this, "", 16, Ui.TEXT, false);
        errorText.setGravity(Gravity.CENTER);
        box.addView(errorText);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        Button retry = Ui.buttonWithIcon(this, "Retry", IconButton.LOOP);
        retry.setTag("retry");
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                errorBox.setVisibility(View.GONE);
                if (items.isEmpty()) {
                    loadInitial();
                } else if (index >= 0) {
                    show(index);
                }
            }
        });
        row.addView(retry);
        Button next = Ui.buttonWithIcon(this, "Next", IconButton.NEXT);
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                errorBox.setVisibility(View.GONE);
                next();
            }
        });
        LinearLayout.LayoutParams nextParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nextParams.setMargins(Ui.dp(this, 10), 0, 0, 0);
        row.addView(next, nextParams);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        box.addView(row, rowParams);
        box.setVisibility(View.GONE);
        return box;
    }

    private void applyMetaToViews() {
        ShortsApi.Short item = current();
        if (item == null) {
            return;
        }
        titleView.setText(item.item.title.isEmpty()
                ? "Shorts" : item.item.title);
        String channel = item.item.channel.isEmpty()
                ? "Channel" : item.item.channel;
        channelButton.setText(channel.startsWith("@")
                ? channel : "@" + channel.replace(" ", ""));
        channelAvatarView.setInitial(channel);
        if (!item.item.channelAvatarUrl.isEmpty()) {
            ThumbLoader.get(this).load(channelAvatarView,
                    item.item.channelAvatarUrl, Ui.dp(this, 132));
        } else {
            channelAvatarView.setImageBitmap(null);
        }
        refreshActionLabels();
    }

    private void refreshActionLabels() {
        ShortsApi.Short item = current();
        if (item == null || likeButton == null) {
            return;
        }
        int state = likeState(item.item.id);
        long delta = likeDeltas.containsKey(item.item.id)
                ? likeDeltas.get(item.item.id) : 0;
        if (!item.likeText.isEmpty() && delta != 0) {
            long base = WatchActivity.parseShortCount(item.likeText);
            likeLabel.setText(base > 0
                    ? io.github.shivytyahoo.youglidetube.lite.core
                            .CommunityApi.formatCount(
                                    Math.max(0, base + delta))
                    : item.likeText);
        } else {
            likeLabel.setText(item.likeText.isEmpty()
                    ? "Like" : item.likeText);
        }
        likeButton.setActiveState(state == 1);
        if (dislikeButton != null) {
            dislikeButton.setActiveState(state == -1);
        }
        if (dislikeLabel != null) {
            dislikeLabel.setText(state == -1 ? "Disliked" : "Dislike");
        }
        boolean saved = LibraryStore.isInWatchLater(this, item.item.id);
        if (saveButton != null) {
            saveButton.setActiveState(saved);
        }
        if (saveLabel != null) {
            saveLabel.setText(saved ? "Saved" : "Save");
        }
        commentsLabel.setText(item.commentText.isEmpty()
                ? "Comments" : item.commentText);
        boolean subscribed = subscribedState(item);
        subscribeButton.setText(subscribed ? "Subscribed" : "Subscribe");
        // State list, not a plain rounded fill: refreshing the label
        // must not erase the D-pad focus state.
        GradientDrawable subFocused = Ui.rounded(this,
                Ui.accent(this), 999);
        subFocused.setStroke(Ui.dp(this, 2), Color.WHITE);
        GradientDrawable subNormal = Ui.rounded(this,
                subscribed ? 0x80000000 : 0xFFBFE3FF, 999);
        StateListDrawable subStates = new StateListDrawable();
        subStates.addState(new int[]{android.R.attr.state_focused},
                subFocused);
        subStates.addState(new int[]{android.R.attr.state_pressed},
                subFocused);
        subStates.addState(new int[0], subNormal);
        subscribeButton.setBackground(subStates);
        subscribeButton.setTextColor(subscribed ? Ui.TEXT : 0xFF0B2A44);
        if (metaView != null) {
            metaView.setText(item.item.meta);
        }
        if (audioView != null) {
            audioView.setText(audioTrackLabel());
        }
        if (metaAvatarView != null) {
            metaAvatarView.setInitial(item.item.channel);
            if (!item.item.channelAvatarUrl.isEmpty()) {
                ThumbLoader.get(this).load(metaAvatarView,
                        item.item.channelAvatarUrl, Ui.dp(this, 108));
            }
        }
        subscribeBadge.setText(subscribed ? "\u2713" : "+");
        subscribeBadge.setBackground(Ui.rounded(this,
                subscribed ? Ui.SURFACE_LIGHT : Ui.accent(this), 9));
    }

    /** Real audio-track label from the streams, never a guessed
     *  "Original audio" the Short may not have. */
    private String audioTrackLabel() {
        if (!chosenAudioLabel.isEmpty()) {
            return chosenAudioLabel;
        }
        StreamFormat audio = preferredAudioFormat();
        if (audio != null && audio.audioLabel != null
                && !audio.audioLabel.isEmpty()) {
            return audio.audioLabel;
        }
        ShortsApi.Short item = current();
        return item == null || item.item.channel.isEmpty()
                ? "Audio" : "Audio \u00b7 " + item.item.channel;
    }

    private StreamFormat preferredAudioFormat() {
        if (lastResult == null) {
            return null;
        }
        StreamFormat fallback = null;
        for (StreamFormat f : lastResult.adaptive) {
            if (f.hasAudio && !f.hasVideo) {
                if (f.audioIsDefault) {
                    return f;
                }
                if (fallback == null) {
                    fallback = f;
                }
            }
        }
        return fallback;
    }

    /** Audio language choice wired to the track selector. */
    private void showAudioOptions() {
        java.util.LinkedHashMap<String, String> languages =
                new java.util.LinkedHashMap<String, String>();
        if (lastResult != null) {
            for (StreamFormat f : lastResult.adaptive) {
                if (f.hasAudio && !f.hasVideo
                        && f.audioLabel != null
                        && !f.audioLabel.isEmpty()) {
                    String language = f.audioLanguage();
                    languages.put(language == null ? f.audioLabel
                            : language, f.audioLabel);
                }
            }
        }
        if (languages.size() <= 1) {
            toast(audioTrackLabel());
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Audio track", 18, Ui.TEXT, true));
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        // Mark and land on the language actually playing.
        String currentLanguage = null;
        for (java.util.Map.Entry<String, String> entry
                : languages.entrySet()) {
            if (!chosenAudioLabel.isEmpty()
                    && chosenAudioLabel.equals(entry.getValue())) {
                currentLanguage = entry.getKey();
                break;
            }
        }
        if (currentLanguage == null) {
            StreamFormat preferred = preferredAudioFormat();
            if (preferred != null) {
                String language = preferred.audioLanguage();
                currentLanguage = language == null
                        ? preferred.audioLabel : language;
            }
        }
        View first = null;
        for (java.util.Map.Entry<String, String> entry
                : languages.entrySet()) {
            final String language = entry.getKey();
            boolean current = language != null
                    && language.equals(currentLanguage);
            Button button = Ui.button(this, entry.getValue()
                    + (current ? "  \u2713" : ""));
            if (first == null || current) {
                first = button;
            }
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (trackSelector != null) {
                        trackSelector.setParameters(trackSelector
                                .buildUponParameters()
                                .setPreferredAudioLanguage(language)
                                .build());
                    }
                    chosenAudioLabel = entry.getValue();
                    if (audioView != null) {
                        audioView.setText(chosenAudioLabel);
                    }
                    Ui.safeDismiss(dialog);
                }
            });
        }
        showScrollableDialog(dialog, box, first);
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private FrameLayout.LayoutParams wrapParams() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
