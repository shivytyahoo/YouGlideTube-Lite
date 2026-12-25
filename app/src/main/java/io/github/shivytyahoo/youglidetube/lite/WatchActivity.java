package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.Manifest;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.HttpDataSource;
import io.github.shivytyahoo.youglidetube.lite.core.SegmentHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultAllocator;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.shivytyahoo.youglidetube.lite.core.DashBuilder;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.core.EngagementApi;
import io.github.shivytyahoo.youglidetube.lite.core.CommunityApi;
import io.github.shivytyahoo.youglidetube.lite.core.LiveChatApi;
import io.github.shivytyahoo.youglidetube.lite.core.DownloadsStore;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore;
import io.github.shivytyahoo.youglidetube.lite.core.QueueStore;
import io.github.shivytyahoo.youglidetube.lite.core.PlayerExtras;
import io.github.shivytyahoo.youglidetube.lite.core.History;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CaptionTrack;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem;
import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentsPage;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Cue;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.Models.WatchMeta;
import io.github.shivytyahoo.youglidetube.lite.ui.AvatarView;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.PlayerOverlayView;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;
import io.github.shivytyahoo.youglidetube.lite.ui.UpNextAdapter;

/**
 * Watch page: adaptive DASH playback with a locking quality menu, seek,
 * subtitles, audio-language choice, description, channel row, download,
 * fullscreen/PiP on phone, swipe volume/brightness, and Up Next.
 *
 * Playback tries the client ladder silently: if one client's streams are
 * refused, the next client is asked and playback resumes at the same
 * position. Only when every rung fails does a plain retry error show.
 * A manually chosen quality stays locked at that height — 4320p included,
 * never stepped down; only Auto adapts, and Auto is capped at the
 * display height so a phone never pulls an 8K stream by itself.
 */
public final class WatchActivity extends Activity
        implements PlaybackService.Controller,
        PlaybackService.WatchHandler {

    public static final String EXTRA_ID = "id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_CHANNEL = "channel";
    public static final String EXTRA_CHANNEL_ID = "channelId";
    public static final String EXTRA_CHANNEL_AVATAR = "channelAvatar";
    public static final String EXTRA_OPEN_COMMENTS = "openComments";
    /** Opened from Shorts: Back returns to Shorts, never miniplayer. */
    public static final String EXTRA_FROM_SHORTS = "fromShorts";

    private static final String PREFS = "lite_prefs";
    private static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};

    private boolean tv;
    private String videoId;
    private String title;
    private String channel;
    private String channelId;
    private String channelAvatar;
    private WatchMeta meta;

    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private BandwidthMeter bandwidthMeter;
    private int rebufferCount;
    private long rebufferStartedMs;
    private long rebufferBufferedAheadAtStartMs;
    private static long lastErrorHandledAtMs;
    private static String lastErrorKey = "";
    private long rebufferTotalMs;
    private boolean playbackStartedOnce;
    private int sourceRetryCount;
    private boolean deferredLoadsDone;
    private int clientAttempt;
    private boolean progressiveTried;
    private PlayerResult lastResult;
    private List<Integer> heights = new ArrayList<Integer>();
    private int lockedHeight; // 0 = Auto
    private long resumePositionMs;
    private boolean wasPlaying;
    private boolean ended;
    private float speed = 1f;

    // Subtitles + audio choice, remembered across videos.
    private List<Cue> cues = new ArrayList<Cue>();
    private String captionLanguage; // null = off
    private String chosenAudioTrackId; // null = source default
    private String appliedAudioOverrideKey = "";

    private FrameLayout playerFrame;
    private View surfaceView;
    private boolean tvSurfaceView;
    private AlertDialog downloadDialog;
    private TextView upNextEmptyView;
    private ProgressBar spinner;
    private TextView captionView;
    private TextView gestureView;
    private TextView titleView;
    private TextView metaView;
    private TextView channelView;
    private TextView subsView;
    private AvatarView channelAvatarView;
    private TextView commentsPreviewTitle;
    private AvatarView commentsPreviewAvatar;
    private TextView commentsPreviewText;
    private ScrollView descriptionBox;
    private TextView descriptionView;
    private boolean descriptionOpen;
    private Button qualityChip;
    private PlayerOverlayView overlayView;
    private View progressLine;
    private boolean scrubbing;
    private LinearLayout controlsBar;
    private LinearLayout errorBox;
    private TextView errorText;
    private ListView upNextList;
    private UpNextAdapter upNextAdapter;
    private LinearLayout upNextPanel;
    private LinearLayout descriptionPanel;
    private LinearLayout commentsPanel;
    private ViewGroup upNextColumn;
    private ListView commentsList;
    private CommentsAdapter commentsAdapter;
    private TextView commentsStatus;
    private TextView commentsTitle;
    private String commentsContinuation;
    private final java.util.List<String> commentSortTokens =
            new ArrayList<String>();
    private int commentSort; // 0 Top, 1 Newest, 2 Oldest
    private boolean commentsTimedOnly;
    private boolean sortReplacePending;
    private final Button[] commentSortChips = new Button[4];
    private boolean commentsLoading;
    private int commentsGeneration;
    private boolean commentsLoaded;
    private boolean commentsLoadFailed;
    private String commentsPreviewCount = "";
    private String commentsPreviewBody = "";
    private String commentsPreviewAuthor = "";
    private String commentsPreviewAvatarUrl = "";
    private boolean commentsOpen;
    private io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
            .CommentSession commentWriteSession;
    private final java.util.Map<String, io.github.shivytyahoo
            .youglidetube.lite.core.AccountExtras.CommentSession>
            replyWriteSessions = new java.util.HashMap<String,
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentSession>();
    private int resizeMode; // 0 fit, 1 zoom-fill, 2 = 2x, 3 stretch (TV)
    private android.animation.ValueAnimator resizeAnimator;
    private float zoomScale = 1f;
    private float zoomOffsetX;
    private float zoomOffsetY;
    private View watchInfoView;
    private View commentsPreviewCardView;
    private ProgressBar commentsSpinner;
    private Button commentsRetry;
    private android.widget.EditText commentField;
    private Button commentPostButton;
    // Portrait/TV: comments sheet overlays content (translucent,
    // Shorts-style) instead of replacing the Up Next column.
    private boolean commentsOverlay;
    private Button likeButton;
    private Button dislikeButton;
    private Button subscribeButton;
    private int likeState; // 1 liked, -1 disliked, 0 neither (session only)
    private long likeDelta;
    private long dislikeDelta;
    private ImageView posterView;
    private boolean subscribed;
    private boolean liveTried;
    private boolean visitorRerolled;
    private long watchStartedMs;
    private long lastProgressSaveMs;
    // SponsorBlock, loop and sleep state live in PlaybackService so
    // they keep working in the miniplayer/background with no activity.
    private final CommunityApi.Skipper sponsorSkipper =
            PlaybackService.sponsorSkipper;
    private CommunityApi.Counts dislikeCounts;
    private String deArrowTitle;
    private String deArrowThumbUrl;
    private boolean liveMode;
    private boolean liveContent;
    private boolean liveHint;
    private String liveCheckedFor = "";
    private String upNextContinuation;
    private boolean upNextLoadingMore;
    private boolean upNextLoading;
    private String upNextLoadingFor;
    // Autoplay asked for the next video while a page was already
    // loading: whichever callback lands consumes this instead of
    // the request being dropped on the floor.
    private boolean upNextPlayFirstPending;
    private int openDialogCount;
    private String premiereDismissedFor;
    private boolean navigatingPrevious;
    private boolean watchResumed;
    private int resizeGeneration;
    private String commentDraft = "";
    private int eqSessionId = -1;
    private TextView liveBadge;
    private Button sponsorButton;
    private FrameLayout markersLayer;
    private GestureTouchListener sharedGestureListener;
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private LoudnessEnhancer loudness;
    private ScrollView descriptionPanelScroll;
    private boolean controlsVisible = true;
    private Player.Listener playerListener;
    private boolean reattaching;
    private boolean switchingVideo;
    // A different video was explicitly opened (channel/Home/search
    // tap creating this page, Up Next, notification) but its stream
    // has not replaced the playing one yet: PlaybackService still
    // reports the old video until the resolve lands. adoptServiceVideo
    // must not "adopt" that old video back over the tap in the
    // meantime - that discarded the new resolve as stale and the
    // current video just kept playing. Cleared once the service
    // reports this page's video.
    private boolean pendingVideoSwitch;
    private boolean internalNavigation;
    private boolean inPip;
    private boolean pipUiApplied;
    private boolean pipEnterPending;
    private boolean pipWasInMode;
    private boolean collapsingToMini;
    // Watch state cache for miniplayer/PiP round-trips: expanding
    // recreates this activity, and without this the comments card
    // went back to "Loading comments...", Up Next reloaded and the
    // views line changed format (6.7L vs 666,457) every time.
    private static String cacheVideoId;
    private static WatchMeta cacheMeta;
    private static java.util.List<VideoItem> cacheUpNext;
    private static String cacheUpNextContinuation;
    private static CommunityApi.Counts cacheCounts;
    private static String cacheCommentsCount = "";
    private static String cacheCommentsBody = "";
    private static String cacheCommentsAuthor = "";
    private static String cacheCommentsAvatar = "";
    private static boolean cacheCommentsLoaded;
    private static long cacheAtMs;
    private boolean restoredFromCache;

    private void saveWatchCache() {
        if (videoId == null || videoId.isEmpty()) { return; }
        cacheVideoId = videoId;
        if (meta != null) { cacheMeta = meta; }
        if (dislikeCounts != null) { cacheCounts = dislikeCounts; }
        if (upNextAdapter != null && upNextAdapter.getCount() > 0) {
            cacheUpNext = new ArrayList<VideoItem>();
            for (int i = 0; i < upNextAdapter.getCount(); i++) {
                cacheUpNext.add(upNextAdapter.getItem(i));
            }
        }
        cacheUpNextContinuation = upNextContinuation;
        if (commentsLoaded || !commentsPreviewBody.isEmpty()) {
            cacheCommentsLoaded = commentsLoaded;
            cacheCommentsCount = commentsPreviewCount;
            cacheCommentsBody = commentsPreviewBody;
            cacheCommentsAuthor = commentsPreviewAuthor;
            cacheCommentsAvatar = commentsPreviewAvatarUrl;
        }
        cacheAtMs = System.currentTimeMillis();
    }

    private void restoreWatchCache() {
        restoredFromCache = videoId != null
                && videoId.equals(cacheVideoId)
                && System.currentTimeMillis() - cacheAtMs < 15 * 60 * 1000L;
        if (!restoredFromCache) { return; }
        if (cacheMeta != null) { meta = cacheMeta; }
        if (cacheCounts != null) { dislikeCounts = cacheCounts; }
        // Only the preview card is cached, not the comment rows:
        // claiming loaded here left the sheet empty forever because
        // nothing ever fetched the real list. Keep the preview text
        // for instant paint, but load the rows in the background.
        commentsLoaded = false;
        commentsLoadFailed = false;
        upNextContinuation = cacheUpNextContinuation;
        commentsPreviewCount = cacheCommentsCount;
        commentsPreviewBody = cacheCommentsBody;
        commentsPreviewAuthor = cacheCommentsAuthor;
        commentsPreviewAvatarUrl = cacheCommentsAvatar;
    }
    private final java.util.List<View> pipHiddenViews =
            new java.util.ArrayList<View>();
    private boolean pipFromFullscreen;
    private View watchRoot;
    private View leftColumn;
    private int overlaySurfaceWidth;
    private int overlaySurfaceHeight;
    private Bitmap artwork;
    private boolean fullscreen;
    private int layoutOrientation;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            updateCaption();
            updateSponsorButton();
            handler.postDelayed(this, 250);
        }
    };
    private final Runnable hideControls = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.isPlaying()
                    && openDialogCount == 0
                    && (errorBox == null
                    || errorBox.getVisibility() != View.VISIBLE)
                    && (upNextPanel == null || upNextPanel.getVisibility() != View.VISIBLE)
                    && (descriptionPanel == null
                    || descriptionPanel.getVisibility() != View.VISIBLE)
                    && (commentsPanel == null
                    || commentsPanel.getVisibility() != View.VISIBLE)) {
                setControlsVisible(false);
            }
        }
    };
    private final Runnable hideGesture = new Runnable() {
        @Override
        public void run() {
            if (gestureView != null) {
                gestureView.setVisibility(View.GONE);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.install(this);
        tv = Ui.isTv(this);
        // Predictive back (default ON at targetSdk 36 / Android 16):
        // the system no longer calls onBackPressed(), so Back was
        // finishing Watch outright instead of collapsing to the
        // miniplayer like the chevron. Register the new callback
        // and route it through the exact same handler.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher
                            .PRIORITY_DEFAULT,
                    new android.window.OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            handleBack();
                        }
                    });
        }
        videoId = getIntent().getStringExtra(EXTRA_ID);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        channel = getIntent().getStringExtra(EXTRA_CHANNEL);
        channelId = getIntent().getStringExtra(EXTRA_CHANNEL_ID);
        channelAvatar = getIntent().getStringExtra(EXTRA_CHANNEL_AVATAR);
        if (title == null) {
            title = "";
        }
        if (channel == null) {
            channel = "";
        }
        if (channelId == null) {
            channelId = "";
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        PlaybackService.registerContext(this);
        captionLanguage = io.github.shivytyahoo.youglidetube.lite.core
                .Settings.subtitleLanguage(this);
        // Session lock/speed win over the defaults: expanding from
        // the miniplayer must restore what the user chose before
        // collapsing, not reset to the Settings default.
        lockedHeight = PlaybackService.lockedHeight >= 0
                ? PlaybackService.lockedHeight
                : io.github.shivytyahoo.youglidetube.lite.core.Settings
                        .defaultQualityHeight(this);
        PlaybackService.lockedHeight = lockedHeight;
        speed = PlaybackService.sessionSpeed > 0
                ? PlaybackService.sessionSpeed
                : io.github.shivytyahoo.youglidetube.lite.core.Settings
                        .playbackSpeed(this);
        PlaybackService.sessionSpeed = speed;
        chosenAudioTrackId = PlaybackService.chosenAudioTrackId != null
                ? PlaybackService.chosenAudioTrackId
                : prefs.getString("audio_track_id", null);
        PlaybackService.chosenAudioTrackId = chosenAudioTrackId;
        PlaybackService.repeatMode = QueueStore.repeatMode(this);
        PlaybackService.shuffleMode = QueueStore.shuffleMode(this);
        PlaybackService.loopOne = PlaybackService.repeatMode
                == QueueStore.REPEAT_ONE;
        liveMode = PlaybackService.liveMode
                && videoId != null
                && videoId.equals(PlaybackService.playerVideoId);
        initEngagementState();
        resumePositionMs = History.resumePosition(this, videoId);
        History.add(this, new VideoItem(videoId, title, channel, "", ""));
        io.github.shivytyahoo.youglidetube.lite.core.SystemExtras.notifyHistoryChanged(this);
        watchStartedMs = System.currentTimeMillis();
        commentsAdapter = new CommentsAdapter();
        upNextAdapter = new UpNextAdapter(this);
        upNextAdapter.setChannelListener(new UpNextAdapter.ChannelListener() {
            @Override
            public void onChannel(VideoItem item) {
                openChannel(item.channelId, item.channel, item.channelAvatarUrl);
            }
        });
        PlaybackService.controller = this;
        PlaybackService.watchHandler = this;
        PlaybackService.miniActive = false;
        pendingVideoSwitch = videoId != null
                && PlaybackService.playerVideoId != null
                && !videoId.equals(PlaybackService.playerVideoId);
        if (videoId != null
                && !videoId.equals(PlaybackService.playerVideoId)) {
            sponsorSkipper.reset();
        }
        if (PlaybackService.player != null
                && PlaybackService.playerVideoId != null
                && !PlaybackService.playerVideoId.equals(videoId)
                && "watch".equals(PlaybackService.playerOwner)) {
            // Opening a different video over a background session:
            // the interrupted one goes on the previous stack.
            VideoItem interrupted = new VideoItem(
                    PlaybackService.playerVideoId,
                    PlaybackService.currentTitle(),
                    PlaybackService.currentChannel(), "", "");
            interrupted.channelId = PlaybackService.currentChannelId();
            interrupted.channelAvatarUrl =
                    PlaybackService.currentChannelAvatar();
            QueueStore.pushPrevious(this, interrupted);
            PlaybackService.sponsorSkipper.reset();
            PlaybackService.liveMode = false;
            liveMode = false;
        }
        if (!tv && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            // Denied is fine: PiP still works and the service still runs,
            // the system just hides its notification.
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
        reattaching = PlaybackService.player != null
                && videoId != null && videoId.equals(PlaybackService.playerVideoId)
                && PlaybackService.player.getPlaybackState() != Player.STATE_IDLE
                && PlaybackService.player.getPlaybackState() != Player.STATE_ENDED
                && PlaybackService.player.getPlayerError() == null;
        overridePendingTransition(0, 0);
        restoreWatchCache();
        buildPlayer();
        buildPlayerFrame();
        View root = tv ? buildTvLayout() : buildPhoneLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        if (!tvSurfaceView) {
            PlaybackService.attachVideoView(this, playerFrame,
                    surfaceView.getLayoutParams(), "watch");
        }
        if (restoredFromCache && cacheUpNext != null
                && !cacheUpNext.isEmpty()) {
            upNextAdapter.setItems(cacheUpNext);
            applyMetaToViews();
        }
        // Up Next / community / artwork wait for the first frame: on a
        // slow link they were competing with the first segments and
        // the video buffered before it had even started.
        if (reattaching) {
            runDeferredLoads();
        }
        startPlayback(0, reattaching);
        setControlsVisible(true);
        scheduleHideControls();
        if (getIntent().getBooleanExtra(EXTRA_OPEN_COMMENTS, false)) {
            toggleComments(true);
        }
        if (tv) {
            focusPlay();
        }
    }

    // ---------------------------------------------------------------- player

    private void buildPlayer() {
        if (PlaybackService.player != null
                && "watch".equals(PlaybackService.playerOwner)) {
            // Reuse the service-held player (background/PiP survivor):
            // same stream, same position, no restart.
            player = PlaybackService.player;
            trackSelector = PlaybackService.trackSelector;
            bandwidthMeter = PlaybackService.bandwidthMeter;
            speed = player.getPlaybackParameters().speed;
            PlaybackService.sessionSpeed = speed;
            PlaybackService.attachSessionListener(player);
            attachPlayerListener();
            return;
        }
        // Smooth-playback tuning (main-app method, hand-written):
        // Auto climbs only after a deep buffer proves the link can
        // hold the next rung, uses at most 70% of the estimate, and
        // steps down while ~25s is still banked instead of draining
        // to zero first. The old 4s/80% gate climbed on the first
        // burst and stalled its way back down — that oscillation
        // was the buffering. Manual lock is untouched: it is a
        // track override, never adapted.
        trackSelector = new DefaultTrackSelector(this, tv
                ? new AdaptiveTrackSelection.Factory(12000, 10000,
                        AdaptiveTrackSelection
                                .DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
                        0.7f)
                : new AdaptiveTrackSelection.Factory(30000, 25000,
                        AdaptiveTrackSelection
                                .DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
                        0.7f));
        ActivityManager am = (ActivityManager)
                getSystemService(Context.ACTIVITY_SERVICE);
        int memoryClassMb = am == null ? 256 : am.getMemoryClass();
        // 0.4.7 regression: memoryClass <= 256 was treated as
        // low-RAM. That is the NORMAL heap class of flagship
        // phones (the user's Samsung reports 256MB), so the
        // player got a 16MB byte cap with time thresholds NOT
        // prioritised - the loader stopped banking at 16MB no
        // matter what the 30s/60s window said, and playback
        // stuttered. Low-RAM means isLowRamDevice only; the
        // heap class only sizes the byte budget below.
        boolean lowMemory = am != null && am.isLowRamDevice();
        // 0.4.9 buffer shape, restored after the audit build
        // shrank it and buffering returned: max is the buffer-ahead
        // setting floored at 60s (cap 180s), min is half of it
        // (20-60s), the time window always binds on phone AND TV,
        // and the byte budget is only a RAM guard (phone 96MB, TV
        // 128MB, low-RAM 32MB, never more than a third of the
        // heap). The audit build sized the byte budget from the
        // saved bandwidth seed and let it bind on TV, so a stale
        // low seed left a 4K stream only a few seconds of bank.
        int bufferSeconds = io.github.shivytyahoo.youglidetube.lite
                .core.Settings.bufferSeconds(this);
        int maxBufferMs = Math.max(60000,
                Math.min(180000, bufferSeconds * 1000));
        int minBufferMs = Math.max(20000,
                Math.min(60000, maxBufferMs / 2));
        long heapThird = Runtime.getRuntime().maxMemory() / 3;
        int targetBytes = (int) Math.min(heapThird,
                (lowMemory ? 32 : tv ? 128 : 96) * 1024 * 1024L);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setAllocator(new DefaultAllocator(true, 64 * 1024))
                // Start/resume on ~1-2s banked: waiting for 5s after
                // every hiccup read as long buffering.
                .setBufferDurationsMs(minBufferMs, maxBufferMs, 1000, 2000)
                .setTargetBufferBytes(targetBytes)
                .setPrioritizeTimeOverSizeThresholds(true)
                // Seek back within 30s needs no network at all.
                .setBackBuffer(lowMemory ? 0 : tv ? 10000 : 30000, true)
                .build();
        // Seed from last session's measured estimate, capped: a
        // stale-high seed (fast Wi-Fi yesterday, slow data today)
        // must not start at a rung the link cannot hold. No seed
        // yet = modest 1 Mbps start, climbs on live measurement.
        long seed = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getLong("bandwidth_estimate_bps", 0L);
        long initial = seed > 0
                ? Math.max(100_000L, Math.min(3_000_000L, seed))
                : 1_000_000L;
        // Capped meter (main-app method): the raw estimate is
        // burst-inflated (56-271 Mbps in the user's 0.4.7
        // diagnostics) and Auto climbed to rungs the link
        // could not hold. The cap reports only sustained
        // throughput, so Auto stays stable.
        bandwidthMeter = new io.github.shivytyahoo.youglidetube.lite
                .core.CappedBandwidthMeter(
                new DefaultBandwidthMeter.Builder(this)
                        .setInitialBitrateEstimate(initial)
                        .setResetOnNetworkTypeChange(true)
                        .build(), tv);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Buffer config: min=" + minBufferMs + "ms max=" + maxBufferMs
                        + "ms target=" + (targetBytes / 1024 / 1024)
                        + "MB heapClass=" + memoryClassMb + "MB tv=" + tv
                        + " lowRam=" + lowMemory
                        + " prioritizeTime=true"
                        + " cappedMeter=true fetcher=range-url-keepalive"
                        + " initialEstimate=" + initial);
        player = new ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setBandwidthMeter(bandwidthMeter)
                .setSeekBackIncrementMs(10000)
                .setSeekForwardIncrementMs(10000)
                .build();
        // Frame-drop proof: stutter with a full buffer is decoder/
        // render load, stutter with an empty buffer is fetching.
        // Log both so the next diagnostics separates them.
        player.addAnalyticsListener(new AnalyticsListener() {
            private int droppedTotal;
            @Override
            public void onDroppedVideoFrames(EventTime eventTime,
                    int droppedFrames, long elapsedMs) {
                droppedTotal += droppedFrames;
                if (droppedFrames >= 5) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .Diagnostics.log("Dropped frames +"
                                    + droppedFrames + " total="
                                    + droppedTotal + " elapsed="
                                    + elapsedMs + "ms height="
                                    + (player == null ? -1
                                            : player.getVideoSize().height)
                                    + " bufferedAhead="
                                    + (player == null ? -1 : Math.max(0,
                                            player.getBufferedPosition()
                                                    - player
                                                            .getCurrentPosition()))
                                    + "ms");
                }
            }
        });
        PlaybackService.claimPlayer(player, "watch");
        PlaybackService.trackSelector = trackSelector;
        PlaybackService.bandwidthMeter = bandwidthMeter;
        attachPlayerListener();
    }

    private void attachPlayerListener() {
        playerListener = new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                syncOverlayPlaying();
                if (state == Player.STATE_BUFFERING
                        && playbackStartedOnce && rebufferStartedMs == 0) {
                    rebufferStartedMs = System.currentTimeMillis();
                    rebufferBufferedAheadAtStartMs = Math.max(0,
                            player.getBufferedPosition()
                                    - player.getCurrentPosition());
                    rebufferCount++;
                } else if (state == Player.STATE_READY) {
                    playbackStartedOnce = true;
                    // Deferred loads wait for the first rendered
                    // frame (onRenderedFirstFrame), not STATE_READY:
                    // Up Next/community/artwork must not compete
                    // with the first segments while the buffer is
                    // still banking.
                    if (rebufferStartedMs > 0) {
                        long held = System.currentTimeMillis()
                                - rebufferStartedMs;
                        rebufferTotalMs += held;
                        rebufferStartedMs = 0;
                        io.github.shivytyahoo.youglidetube.lite.core
                                .Diagnostics.log("Rebuffer #" + rebufferCount
                                        + " held=" + held + "ms total="
                                        + rebufferTotalMs
                                        + "ms bufferedAheadAtStart="
                                        + rebufferBufferedAheadAtStartMs
                                        + "ms bufferedAhead="
                                        + Math.max(0, player.getBufferedPosition()
                                                - player.getCurrentPosition())
                                        + "ms estimate="
                                        + (bandwidthMeter == null ? -1
                                                : bandwidthMeter
                                                        .getBitrateEstimate())
                                        + "bps height="
                                        + player.getVideoSize().height
                                        + " locked=" + lockedHeight);
                    }
                    saveBandwidthEstimate();
                }
                spinner.setVisibility(state == Player.STATE_BUFFERING
                        ? View.VISIBLE : View.GONE);
                if (state == Player.STATE_ENDED) {
                    // Sleep-at-end, loop and autoplay are decided by
                    // PlaybackService's session listener (it also
                    // works with no activity); the page only syncs
                    // its own ended flag and chrome here.
                    ended = true;
                    syncOverlayPlaying();
                    updateNotification();
                    updatePipParams();
                } else if (state == Player.STATE_READY
                        || state == Player.STATE_BUFFERING) {
                    ended = false;
                }
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady,
                    int reason) {
                syncOverlayPlaying();
            }

            @Override
            public void onRenderedFirstFrame() {
                runDeferredLoads();
                if (posterView != null) {
                    posterView.setVisibility(View.GONE);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePipParams();
                if (isPlaying && posterView != null) {
                    posterView.setVisibility(View.GONE);
                }
                syncOverlayPlaying();
                if (isPlaying) {
                    scheduleHideControls();
                } else {
                    // Paused: the overlay stays up.
                    handler.removeCallbacks(hideControls);
                    setControlsVisible(true);
                }
                if (isPlaying) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
                updateNotification();
                updatePipParams();
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                // A transient source error (one segment refused /
                // timed out) used to throw away the whole stream
                // and re-extract from the next client — a long
                // rebuffer for a one-segment hiccup. Retry the same
                // source in place first; only repeated failure
                // walks the client ladder.
                // Duplicate listeners (a finishing Watch and its
                // replacement both attached) used to handle the
                // same error twice - two retries, two fallbacks,
                // double stalls in the diagnostics. One error,
                // one handler.
                String errorKey = error.errorCode + "@"
                        + (player.getCurrentPosition() / 1000L);
                long nowMs = System.currentTimeMillis();
                if (errorKey.equals(lastErrorKey)
                        && nowMs - lastErrorHandledAtMs < 5000L) {
                    return;
                }
                lastErrorKey = errorKey;
                lastErrorHandledAtMs = nowMs;
                // 2004 = bad HTTP status (403/410: the stream URL
                // is refused/expired). Retrying the SAME source
                // in place cannot succeed and prepare() throws
                // away the banked buffer - 0.4.7 did that twice
                // before falling back, ~8s of stall each time.
                // Go straight to the client ladder, which
                // re-extracts fresh URLs at the same position.
                // Other IO errors (network hiccup) get ONE
                // in-place retry.
                if (sourceRetryCount < 1
                        && error.errorCode >= 2000 && error.errorCode < 3000
                        && error.errorCode != PlaybackException
                                .ERROR_CODE_IO_BAD_HTTP_STATUS) {
                    sourceRetryCount++;
                    io.github.shivytyahoo.youglidetube.lite.core
                            .Diagnostics.log("Source error retry "
                                    + sourceRetryCount + " in place code="
                                    + error.errorCode + " pos="
                                    + player.getCurrentPosition());
                    player.prepare();
                    player.setPlayWhenReady(true);
                    return;
                }
                io.github.shivytyahoo.youglidetube.lite.core
                        .Diagnostics.log("Source error code="
                                + error.errorCode + " pos="
                                + player.getCurrentPosition()
                                + " -> client ladder (no buffer discard)");
                fallback(error.getMessage());
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
                fitSurface(size.width, size.height, size.pixelWidthHeightRatio);
                updateQualityLabel(0);
                updatePipParams();
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                // HLS/progressive tracks arrive here: harvest their
                // rungs so the quality menu and lock clamp work on
                // live streams exactly like DASH.
                harvestTrackHeights(tracks);
                applyQualityLock();
                applyAudioOverride();
                updateQualityLabel(0);
            }
        };
        player.addListener(playerListener);
    }

    private void runDeferredLoads() {
        if (deferredLoadsDone || isFinishing() || isDestroyed()) {
            return;
        }
        deferredLoadsDone = true;
        // Even on a cache restore: cached rows paint instantly, but
        // the continuation must be refreshed in the background or
        // endless Up Next dies at the end of the cached page.
        loadUpNext();
        if (!restoredFromCache || dislikeCounts == null) {
            loadCommunityData();
        }
        fetchArtwork();
        rebuildSponsorMarkers();
    }

    private void saveBandwidthEstimate() {
        if (bandwidthMeter == null) {
            return;
        }
        long estimate = Math.min(bandwidthMeter.getBitrateEstimate(),
                60_000_000L);
        if (estimate > 0) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putLong("bandwidth_estimate_bps", estimate).apply();
        }
    }

    private void startPlayback(final int attempt, final boolean metadataOnly) {
        clientAttempt = attempt;
        // Watch owns the heap now: shrink the Shorts segment bank
        // so it never competes with the Watch buffer cushion.
        SegmentHttpDataSource.trimCache(8L * 1024 * 1024);
        if (attempt == 0 && !metadataOnly) {
            checkLiveEarly();
        }
        spinner.setVisibility(View.VISIBLE);
        if (errorBox != null) {
            errorBox.setVisibility(View.GONE);
        }
        final String requestedId = videoId;
        if (attempt == 0) {
            // Comments load in parallel with the player resolve AND
            // paint the preview card when they land. The old empty
            // prefetch callback warmed the cache but never told the
            // preview, so after an in-place video switch the card
            // sat on "Loading comments..." forever.
            if (!commentsLoaded && !commentsLoading
                    && !commentsLoadFailed) {
                loadComments(null);
            }
        }
        InnerTube.player(videoId, attempt, new InnerTube.Callback<PlayerResult>() {
            @Override
            public void onResult(PlayerResult result) {
                // A late answer for the previous video must never
                // overwrite the video the user just tapped.
                if (isFinishing() || isDestroyed()
                        || !requestedId.equals(videoId)) { return; }
                lastResult = result;
                appliedAudioOverrideKey = "";
                if (result.title != null && !result.title.isEmpty()) {
                    title = result.title;
                }
                if (result.author != null && !result.author.isEmpty()) {
                    channel = result.author;
                }
                if (result.channelId != null && !result.channelId.isEmpty()) {
                    channelId = result.channelId;
                }
                applyMetaToViews();
                if (metadataOnly || liveMode) {
                    // Reattached to the background player (or live
                    // HLS already started): refresh meta,
                    // heights and captions only — never touch the stream.
                    heights = PlaybackService.rungHeights(result);
                    spinner.setVisibility(View.GONE);
                    // Restore the session lock/speed on expand.
                    lockedHeight = PlaybackService.lockedHeight >= 0
                            ? PlaybackService.lockedHeight
                            : lockedHeight;
                    speed = player.getPlaybackParameters().speed;
                    applyQualityLock();
                    updateQualityLabel(0);
                    restoreCaptionChoice();
                    updateLiveBadge();
                    updateNotification();
                    return;
                }
                heights = PlaybackService.rungHeights(result);
                HttpDataSource.Factory httpFactory =
                        new SegmentHttpDataSource.Factory(result.clientUserAgent);
                DashManifest manifest = DashBuilder.build(result,
                        PlayerExtras.displaySupportsHdr(
                                WatchActivity.this));
                MediaSource source;
                if (manifest != null) {
                    source = new DashMediaSource.Factory(httpFactory)
                            .setLoadErrorHandlingPolicy(new io.github.shivytyahoo.youglidetube.lite.core.FastFailLoadErrorPolicy())
                            .createMediaSource(manifest,
                                    MediaItem.fromUri(Uri.parse("lite://watch/" + videoId)));
                } else if (!result.progressive.isEmpty()) {
                    progressiveTried = true;
                    source = progressiveSource(httpFactory, result);
                } else if (!liveTried) {
                    // No DASH ranges and no progressive file is the
                    // live shape: go straight to HLS instead of
                    // walking the whole client ladder first.
                    liveTried = true;
                    tryLivePlayback("No adaptive streams");
                    return;
                } else {
                    fallback("No adaptive streams");
                    return;
                }
                applyQualityLock();
                sourceRetryCount = 0;
                PlaybackService.playerVideoId = videoId;
        pendingVideoSwitch = false;
                pendingVideoSwitch = false;
                ended = false;
                player.setMediaSource(source);
                player.prepare();
                if (resumePositionMs > 0) {
                    player.seekTo(resumePositionMs);
                }
                player.setPlaybackSpeed(speed);
                player.setPlayWhenReady(true);
                updateQualityLabel(0);
                restoreCaptionChoice();
                updateNotification();
            }

            @Override
            public void onError(String message) {
                if (!requestedId.equals(videoId)) { return; }
                fallback(message);
            }
        });
    }

    private MediaSource progressiveSource(HttpDataSource.Factory httpFactory,
                                          PlayerResult result) {
        StreamFormat pick = PlaybackService.pickProgressive(result,
                lockedHeight, displayCapHeight());
        if (pick == null) {
            pick = result.progressive.get(0);
        }
        return new ProgressiveMediaSource.Factory(httpFactory)
                .createMediaSource(MediaItem.fromUri(Uri.parse(pick.url)));
    }

    /**
     * Early live detection when the tapped card already looked live
     * (LIVE badge/duration): ask in parallel with the first player
     * request and switch to HLS as soon as it answers, instead of
     * discovering it only after every DASH client fails. Cards with
     * no live hint skip the extra request; the no-streams shape in
     * startPlayback still routes to HLS immediately.
     */
    private void checkLiveEarly() {
        if (!liveHint || videoId == null
                || videoId.equals(liveCheckedFor)) {
            return;
        }
        liveCheckedFor = videoId;
        final String requestedId = videoId;
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .liveInfo(videoId,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.Callback<io.github
                                        .shivytyahoo.youglidetube.lite
                                        .core.DiscoveryApi.LiveInfo>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.DiscoveryApi
                                    .LiveInfo live) {
                                if (isFinishing() || isDestroyed()
                                        || !requestedId.equals(videoId)) {
                                    return;
                                }
                                liveContent = live.isLiveContent
                                        || live.isLive;
                                if (live.isLive
                                        && live.hlsManifestUrl != null
                                        && !live.hlsManifestUrl
                                                .isEmpty()
                                        && !liveMode) {
                                    liveTried = true;
                                    playHls(live.hlsManifestUrl);
                                } else if (live.isUpcoming
                                        && player != null
                                        && player.getPlaybackState()
                                                != Player.STATE_READY) {
                                    showUpcoming(live);
                                }
                                updateLiveBadge();
                            }

                            @Override
                            public void onError(String message) {
                                // Playback ladder still decides.
                            }
                        });
    }

    /** Switches the player to a live HLS manifest, lock/speed kept. */
    private void playHls(String hlsUrl) {
        if (player == null) {
            return;
        }
        liveMode = true;
        liveContent = true;
        PlaybackService.liveMode = true;
        heights = new ArrayList<Integer>();
        HttpDataSource.Factory factory =
                new SegmentHttpDataSource.Factory(lastResult == null
                        ? "Mozilla/5.0" : lastResult.clientUserAgent);
        applyQualityLock();
        PlaybackService.playerVideoId = videoId;
        ended = false;
        player.setMediaSource(
                new androidx.media3.exoplayer.hls.HlsMediaSource
                        .Factory(factory)
                        .createMediaSource(MediaItem.fromUri(
                                Uri.parse(hlsUrl))));
        player.prepare();
        player.setPlaybackSpeed(speed);
        player.setPlayWhenReady(true);
        restoreCaptionChoice();
        updateLiveBadge();
        updateQualityLabel(0);
        updateNotification();
        spinner.setVisibility(View.GONE);
    }

    /**
     * Manual skip affordance for segments that are not auto-skipped
     * (filler/preview, or one the user seeked into): a small button
     * naming the segment while playback is inside it.
     */
    private void updateSponsorButton() {
        if (sponsorButton == null) {
            return;
        }
        CommunityApi.Segment segment = null;
        if (player != null && player.isPlaying() && !inPip
                && CommunityApi.enabled(this,
                        CommunityApi.KEY_SPONSORBLOCK)) {
            segment = sponsorSkipper.segmentAt(
                    player.getCurrentPosition());
            if (segment != null && segment.skippable()) {
                // Auto-skip owns skippable segments; the button is
                // only for the ones left to the user.
                segment = null;
            }
        }
        if (segment == null) {
            if (sponsorButton.getVisibility() == View.VISIBLE) {
                sponsorButton.setVisibility(View.GONE);
            }
            return;
        }
        sponsorButton.setText("Skip " + segment.label()
                .toLowerCase(java.util.Locale.US));
        sponsorButton.setVisibility(View.VISIBLE);
    }

    /** Segment ticks along the seek bar's surface-width track. */
    private void rebuildSponsorMarkers() {
        if (markersLayer == null) {
            return;
        }
        markersLayer.removeAllViews();
        long duration = player == null ? 0 : player.getDuration();
        if (duration <= 0 || playerFrame == null
                || playerFrame.getWidth() <= 0
                || sponsorSkipper.segments().isEmpty()
                || !CommunityApi.enabled(this,
                        CommunityApi.KEY_SPONSORBLOCK)) {
            markersLayer.setVisibility(View.GONE);
            return;
        }
        int surfaceWidth = overlaySurfaceWidth > 0
                ? Math.min(overlaySurfaceWidth, playerFrame.getWidth())
                : playerFrame.getWidth();
        int surfaceHeight = overlaySurfaceHeight > 0
                ? Math.min(overlaySurfaceHeight,
                        playerFrame.getHeight())
                : playerFrame.getHeight();
        int left = (playerFrame.getWidth() - surfaceWidth) / 2;
        int bottom = (playerFrame.getHeight() - surfaceHeight) / 2
                + Ui.dp(this, tv ? 34 : 26);
        for (CommunityApi.Segment segment
                : sponsorSkipper.segments()) {
            if (segment.endMs <= segment.startMs) {
                continue;
            }
            View tick = new View(this);
            tick.setBackgroundColor(segment.skippable()
                    ? 0xFF2BA640 : 0xFFF7C948);
            int tickLeft = left + (int) (surfaceWidth
                    * segment.startMs / (float) duration);
            int tickWidth = Math.max(Ui.dp(this, 3),
                    (int) (surfaceWidth
                            * (segment.endMs - segment.startMs)
                            / (float) duration));
            FrameLayout.LayoutParams params =
                    new FrameLayout.LayoutParams(tickWidth,
                            Ui.dp(this, 4));
            params.gravity = Gravity.BOTTOM | Gravity.START;
            params.setMargins(tickLeft, 0, 0, bottom);
            markersLayer.addView(tick, params);
        }
        markersLayer.setVisibility(controlsVisible && !inPip
                ? View.VISIBLE : View.GONE);
    }

    private void clearSponsorMarkers() {
        if (markersLayer != null) {
            markersLayer.removeAllViews();
            markersLayer.setVisibility(View.GONE);
        }
    }

    private void updateLiveBadge() {
        if (liveBadge != null) {
            liveBadge.setVisibility(liveMode && !inPip
                    ? View.VISIBLE : View.GONE);
        }
    }

    /** Silent ladder: next client, then progressive, then a plain retry error. */
    private void fallback(String reason) {
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Playback fallback (client " + clientAttempt + "): " + reason);
        if (!pendingVideoSwitch && player != null
                && player.getCurrentPosition() > 0) {
            resumePositionMs = player.getCurrentPosition();
        }
        if (clientAttempt + 1 < InnerTube.playerClientCount()) {
            startPlayback(clientAttempt + 1, false);
            return;
        }
        if (!liveTried) {
            // Live streams have no DASH-usable ranges; HLS is the route.
            liveTried = true;
            tryLivePlayback(reason);
            return;
        }
        if (!visitorRerolled) {
            visitorRerolled = true;
            InnerTube.resetVisitor();
            startPlayback(0, false);
            return;
        }
        if (!progressiveTried && lastResult != null && !lastResult.progressive.isEmpty()) {
            progressiveTried = true;
            HttpDataSource.Factory httpFactory = new SegmentHttpDataSource.Factory(lastResult.clientUserAgent);
            heights = PlaybackService.rungHeights(lastResult);
            applyQualityLock();
            player.setMediaSource(progressiveSource(httpFactory, lastResult));
            player.prepare();
            if (resumePositionMs > 0) {
                player.seekTo(resumePositionMs);
            }
            player.setPlaybackSpeed(speed);
            player.setPlayWhenReady(true);
            restoreCaptionChoice();
            updateQualityLabel(0);
            return;
        }
        showErrorBox("This video could not be played.\n"
                + (reason == null ? "" : reason));
    }

    private void showErrorBox(String message) {
        // A failed switch must not leave the previous video playing
        // behind the error box.
        if (pendingVideoSwitch && player != null) {
            player.pause();
        }
        pendingVideoSwitch = false;
        if (spinner != null) {
            spinner.setVisibility(View.GONE);
        }
        if (errorText != null) {
            errorText.setText(message);
        }
        if (errorBox != null) {
            // Already in Auto: an Auto button would do nothing new.
            View auto = errorBox.findViewWithTag("auto");
            if (auto != null) {
                auto.setVisibility(lockedHeight == 0
                        ? View.GONE : View.VISIBLE);
            }
            errorBox.setVisibility(View.VISIBLE);
        }
        setControlsVisible(true);
        if (tv && errorBox != null) {
            View retry = errorBox.findViewWithTag("retry");
            if (retry != null) {
                retry.requestFocus();
            }
        }
    }

    private void tryLivePlayback(final String reason) {
        final String requestedId = videoId;
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.liveInfo(
                videoId,
                new io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.Callback<io.github.shivytyahoo.youglidetube.lite
                        .core.DiscoveryApi.LiveInfo>() {
                    @Override
                    public void onResult(io.github.shivytyahoo.youglidetube.lite
                                                 .core.DiscoveryApi.LiveInfo live) {
                        if (isFinishing() || isDestroyed()
                                || !requestedId.equals(videoId)) { return; }
                        liveContent = live.isLiveContent || live.isLive;
                        if (live.hlsManifestUrl != null
                                && !live.hlsManifestUrl.isEmpty()
                                && player != null) {
                            playHls(live.hlsManifestUrl);
                            Ui.safeToast(WatchActivity.this, "LIVE", android.widget.Toast.LENGTH_SHORT);
                        } else if (live.isUpcoming) {
                            showUpcoming(live);
                        } else {
                            fallback(reason);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (!requestedId.equals(videoId)) { return; }
                        fallback(reason);
                    }
                });
    }

    private void showUpcoming(io.github.shivytyahoo.youglidetube.lite.core
                                      .DiscoveryApi.LiveInfo live) {
        if (videoId != null && videoId.equals(premiereDismissedFor)) {
            // The ladder reached here again after the user already
            // dismissed the premiere dialog once: do not nag with
            // the same dialog, land on the retry error instead.
            showErrorBox("This video has not premiered yet.");
            return;
        }
        spinner.setVisibility(View.GONE);
        final String requestedId = videoId;
        final long startMs = live.scheduledStartEpochSec * 1000L;
        String when = startMs > 0
                ? new java.text.SimpleDateFormat("dd MMM, h:mm a",
                        java.util.Locale.US).format(new java.util.Date(startMs))
                : "soon";
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Premiere", 20, Ui.TEXT, true));
        TextView body = Ui.text(this,
                "This video premieres on " + when + ".", 15,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams bodyParams = wrap();
        bodyParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        box.addView(body, bodyParams);
        Button notify = Ui.buttonWithIcon(this, "Notify me", IconButton.BELL);
        box.addView(notify);
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(close, closeParams);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        trackDialog(dialog, new Runnable() {
            @Override
            public void run() {
                // Dismissing must not leave a black dead screen:
                // the retry error box takes over from here.
                premiereDismissedFor = requestedId;
                if (!isFinishing() && !isDestroyed()
                        && requestedId != null
                        && requestedId.equals(videoId)) {
                    showErrorBox("This video has not premiered yet.");
                }
            }
        });
        notify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                        .setPremiereReminder(WatchActivity.this, videoId,
                                title, startMs);
                Ui.safeToast(WatchActivity.this, "Reminder set", android.widget.Toast.LENGTH_SHORT);
                Ui.safeDismiss(dialog);
            }
        });
        Ui.safeShow(WatchActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        notify.requestFocus();
    }

    private void retry() {
        // Keep the position: a retry after a network failure must
        // resume where the video stopped, not restart it. Every
        // ladder flag resets so the full route is available again.
        if (!pendingVideoSwitch && player != null
                && player.getCurrentPosition() > 0) {
            resumePositionMs = player.getCurrentPosition();
        }
        progressiveTried = false;
        liveTried = false;
        visitorRerolled = false;
        premiereDismissedFor = null;
        sourceRetryCount = 0;
        ended = false;
        lastErrorKey = "";
        lastErrorHandledAtMs = 0;
        if (errorBox != null) {
            errorBox.setVisibility(View.GONE);
        }
        if (tv) {
            // Retry held focus; hiding the error box must hand
            // the remote back to the player, not to nowhere.
            setControlsVisible(true);
            focusPlay();
            scheduleHideControls();
        }
        startPlayback(0, false);
    }

    /** Escape hatch from a locked quality that will not play. */
    private void retryInAuto() {
        lockedHeight = 0;
        PlaybackService.lockedHeight = 0;
        applyQualityLock();
        updateQualityLabel(0);
        retry();
    }

    /**
     * Next video from the queue (shuffle-aware), else Up Next
     * (shuffle-aware), else the next Up Next page. Repeat-all
     * re-queues the finished video at the tail. Returns false when
     * there is genuinely nothing next.
     */
    private boolean playNext() {
        VideoItem queued = PlaybackService.shuffleMode
                ? QueueStore.nextShuffled(this, videoId)
                : QueueStore.next(this);
        VideoItem next = queued;
        if (next == null && upNextAdapter.getCount() > 0) {
            int index = PlaybackService.shuffleMode
                    && upNextAdapter.getCount() > 1
                    ? new java.util.Random()
                            .nextInt(upNextAdapter.getCount())
                    : 0;
            next = upNextAdapter.getItem(index);
            removeUpNextAt(index);
        }
        if (next == null) {
            if (upNextContinuation != null
                    && !upNextContinuation.isEmpty()) {
                loadMoreUpNext(true);
                return true;
            }
            if (PlaybackService.repeatMode == QueueStore.REPEAT_ALL
                    && player != null) {
                sponsorSkipper.rearm();
                ended = false;
                player.seekTo(0);
                player.play();
                return true;
            }
            Ui.safeToast(WatchActivity.this, "No next video", android.widget.Toast.LENGTH_SHORT);
            return false;
        }
        if (PlaybackService.repeatMode == QueueStore.REPEAT_ALL) {
            QueueStore.requeue(this, currentItem());
        }
        openVideo(next);
        return true;
    }

    private void removeUpNextAt(int index) {
        java.util.List<VideoItem> items = new ArrayList<VideoItem>();
        for (int i = 0; i < upNextAdapter.getCount(); i++) {
            if (i != index) {
                items.add(upNextAdapter.getItem(i));
            }
        }
        upNextAdapter.setItems(items);
        syncUpNextSnapshot();
    }

    private void syncUpNextSnapshot() {
        PlaybackService.upNextSnapshot.clear();
        if (upNextAdapter != null) {
            for (int i = 0; i < upNextAdapter.getCount(); i++) {
                PlaybackService.upNextSnapshot.add(
                        upNextAdapter.getItem(i));
            }
        }
        PlaybackService.upNextContinuation = upNextContinuation;
    }

    /** Previous from the session stack, or restart this one. */
    private boolean playPrevious() {
        VideoItem previous = QueueStore.popPrevious(this);
        if (previous != null && !previous.id.equals(videoId)) {
            navigatingPrevious = true;
            openVideo(previous);
            return true;
        }
        if (player != null) {
            sponsorSkipper.rearm();
            ended = false;
            player.seekTo(0);
            player.play();
            return true;
        }
        return false;
    }

    // PlaybackService.WatchHandler: the service asks the live page
    // to advance first so the UI switches with the video.
    @Override
    public boolean advanceNext() {
        if (isFinishing() || isDestroyed() || staleForService()) {
            return false;
        }
        return playNext();
    }

    /**
     * The service advanced in the background while this page was
     * paused: its Up Next list belongs to an older video, so the
     * service must advance from its own snapshot instead.
     */
    private boolean staleForService() {
        return !watchResumed && videoId != null
                && PlaybackService.playerVideoId != null
                && !videoId.equals(PlaybackService.playerVideoId);
    }

    @Override
    public boolean advancePrevious() {
        if (isFinishing() || isDestroyed() || staleForService()) {
            return false;
        }
        return playPrevious();
    }

    @Override
    public void onSessionStopped() {
        if (!isFinishing()) {
            finish();
        }
    }

    private void openVideo(VideoItem item) {
        if (item == null) {
            return;
        }
        liveHint = io.github.shivytyahoo.youglidetube.lite.core
                .DiscoveryApi.looksLive(item);
        switchVideo(item.id, item.title, item.channel,
                item.channelId, item.channelAvatarUrl);
    }

    /**
     * Up Next / queue / next-previous: replace the video inside THIS
     * Watch activity. The old code started a new WatchActivity and
     * finished — but Watch is singleTop, so the intent came back to
     * this same instance via onNewIntent and finish() then closed
     * it, dropping the user on Home instead of playing the tap.
     * Quality/manual lock, speed and caption choice carry over;
     * everything per-video resets.
     */
    private void switchVideo(String newId, String newTitle,
                             String newChannel, String newChannelId,
                             String newChannelAvatar) {
        if (newId == null || newId.isEmpty()) {
            return;
        }
        if (newId.equals(videoId)) {
            resetCommentPostButton();
            ended = false;
            if (player != null) {
                player.seekTo(0);
                player.play();
            }
            return;
        }
        if (!navigatingPrevious && videoId != null
                && !videoId.equals(newId)) {
            QueueStore.pushPrevious(this, currentItem());
        }
        navigatingPrevious = false;
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Watch switch in-place to " + newId
                        + " lockedHeight=" + lockedHeight);
        switchingVideo = false;
        internalNavigation = false;
        collapsingToMini = false;
        PlaybackService.controller = this;
        PlaybackService.miniActive = false;
        videoId = newId;
        pendingVideoSwitch = PlaybackService.playerVideoId != null
                && !newId.equals(PlaybackService.playerVideoId);
        title = newTitle == null ? "" : newTitle;
        channel = newChannel == null ? "" : newChannel;
        channelId = newChannelId == null ? "" : newChannelId;
        channelAvatar = newChannelAvatar;
        meta = null;
        lastResult = null;
        heights = new ArrayList<Integer>();
        cues = new ArrayList<Cue>();
        appliedAudioOverrideKey = "";
        progressiveTried = false;
        liveTried = false;
        visitorRerolled = false;
        clientAttempt = 0;
        ended = false;
        wasPlaying = false;
        likeDelta = 0;
        dislikeDelta = 0;
        restoredFromCache = false;
        dislikeCounts = null;
        deArrowTitle = null;
        deArrowThumbUrl = null;
        artwork = null;
        // Per-video player state resets: SponsorBlock segments, live
        // flags, resize/zoom and the comment draft belong to the
        // old video and must never leak into the new one.
        sponsorSkipper.reset();
        liveMode = false;
        liveContent = false;
        PlaybackService.liveMode = false;
        updateLiveBadge();
        resizeMode = 0;
        resizeGeneration++;
        if (resizeAnimator != null) {
            resizeAnimator.cancel();
            resizeAnimator = null;
        }
        zoomScale = 1f;
        zoomOffsetX = 0f;
        zoomOffsetY = 0f;
        applyZoomTransform();
        commentDraft = "";
        if (commentField != null) {
            commentField.setText("");
        }
        resetCommentPostButton();
        upNextPlayFirstPending = false;
        premiereDismissedFor = null;
        descriptionOpen = false;
        if (descriptionBox != null) {
            descriptionBox.setVisibility(View.GONE);
        }
        if (tv && descriptionPanel != null
                && descriptionPanel.getVisibility() == View.VISIBLE) {
            toggleDescriptionPanel(false);
        }
        chatOpen = false;
        chatGeneration++;
        chatContinuation = null;
        chatRows.clear();
        chatSeenIds.clear();
        upNextContinuation = null;
        PlaybackService.upNextSnapshot.clear();
        PlaybackService.upNextContinuation = null;
        clearSponsorMarkers();
        if (sponsorButton != null) {
            sponsorButton.setVisibility(View.GONE);
        }
        initEngagementState();
        resumePositionMs = History.resumePosition(this, videoId);
        watchStartedMs = System.currentTimeMillis();
        History.add(this, new VideoItem(videoId, title, channel, "", ""));
        io.github.shivytyahoo.youglidetube.lite.core.SystemExtras.notifyHistoryChanged(this);
        // Comments belong to the old video: drop them wholesale.
        commentsLoaded = false;
        commentsLoading = false;
        commentsGeneration++;
        commentsLoadFailed = false;
        commentsContinuation = null;
        commentSortTokens.clear();
        commentSort = 0;
        commentsTimedOnly = false;
        sortReplacePending = false;
        commentsPreviewCount = "";
        commentsPreviewBody = "";
        commentsPreviewAuthor = "";
        commentsPreviewAvatarUrl = "";
        commentWriteSession = null;
        replyWriteSessions.clear();
        if (commentsAdapter != null) {
            commentsAdapter.clear();
        }
        if (commentsOpen) {
            toggleComments(false);
        }
        refreshCommentSortChips();
        refreshCommentsPreview();
        loadComments(null);
        // Up Next belongs to the old video too; reload below.
        if (upNextAdapter != null) {
            upNextAdapter.setItems(new ArrayList<VideoItem>());
        }
        toggleUpNextPanel(false);
        if (upNextList != null) {
            // New video starts at the top of the one list.
            upNextList.setSelection(0);
        }
        if (posterView != null) {
            posterView.setLayoutParams(matchParent());
            posterView.setVisibility(inPip
                    ? View.GONE : View.VISIBLE);
            io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader
                    .get(this).load(posterView,
                            "https://i.ytimg.com/vi/" + videoId
                                    + "/hqdefault.jpg",
                            Ui.dp(this, 640));
        }
        applyMetaToViews();
        refreshEngagementChips();
        updateQualityLabel(0);
        updateProgress();
        // Same first-frame deferral as onCreate: segments first.
        deferredLoadsDone = false;
        playbackStartedOnce = false;
        startPlayback(0, false);
        setControlsVisible(true);
        scheduleHideControls();
        updateNotification();
        updatePipParams();
        if (tv && overlayView != null) {
            focusPlay();
        }
    }

    private void openChannel(String id, String name, String avatar) {
        if (id == null || id.isEmpty()) {
            return;
        }
        internalNavigation = true;
        Intent intent = new Intent(this, ChannelActivity.class);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID, id);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, name);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR, avatar);
        startActivity(intent);
    }

    private void loadUpNext() {
        if (upNextLoading && videoId != null
                && videoId.equals(upNextLoadingFor)) {
            return;
        }
        upNextLoading = true;
        final String requestedId = videoId;
        upNextLoadingFor = requestedId;
        InnerTube.upNext(videoId, new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                if (requestedId != null
                        && requestedId.equals(upNextLoadingFor)) {
                    upNextLoading = false;
                    upNextLoadingFor = null;
                }
                if (isFinishing() || isDestroyed()
                        || !requestedId.equals(videoId)) { return; }
                if (page.videos.isEmpty()
                        && upNextAdapter.getCount() > 0) {
                    // A thin refresh must not wipe the restored
                    // cache rows (and their endless continuation).
                    if (page.continuation != null
                            && !page.continuation.isEmpty()) {
                        upNextContinuation = page.continuation;
                        syncUpNextSnapshot();
                    }
                } else {
                    upNextAdapter.setItems(page.videos);
                    upNextContinuation = page.continuation;
                    syncUpNextSnapshot();
                }
                if (upNextEmptyView != null) {
                    boolean empty = upNextAdapter.getCount() == 0;
                    upNextEmptyView.setVisibility(empty
                            ? View.VISIBLE : View.GONE);
                    if (empty) {
                        upNextEmptyView.setText(
                                "No suggestions yet.");
                    }
                }
                saveWatchCache();
                if (page.meta != null) {
                    meta = page.meta;
                    if (channelId.isEmpty() && !meta.channelId.isEmpty()) {
                        channelId = meta.channelId;
                        initEngagementState();
                        refreshEngagementChips();
                    }
                    if ((channelAvatar == null || channelAvatar.isEmpty())
                            && !meta.channelAvatarUrl.isEmpty()) {
                        channelAvatar = meta.channelAvatarUrl;
                    }
                    applyMetaToViews();
                }
            }

            @Override
            public void onError(String message) {
                if (requestedId != null
                        && requestedId.equals(upNextLoadingFor)) {
                    upNextLoading = false;
                    upNextLoadingFor = null;
                }
                if (isFinishing() || isDestroyed()
                        || !requestedId.equals(videoId)) { return; }
                io.github.shivytyahoo.youglidetube.lite.core
                        .Diagnostics.log(
                                "Up Next load failed: " + message);
                if (upNextAdapter.getCount() == 0) {
                    // Never sit on "Loading suggestions..." forever:
                    // the empty row becomes the retry button.
                    if (upNextEmptyView != null) {
                        upNextEmptyView.setText(
                                "Could not load suggestions. "
                                        + "Select to retry.");
                        upNextEmptyView.setVisibility(View.VISIBLE);
                    }
                    Ui.safeToast(WatchActivity.this,
                            "Could not load suggestions",
                            Toast.LENGTH_SHORT);
                }
            }
        });
    }

    /**
     * Pages in the next Up Next batch (scroll near the end, or
     * autoplay running dry). De-duplicated against what is shown.
     */
    private void loadMoreUpNext(final boolean playFirst) {
        loadMoreUpNext(playFirst, 0);
    }

    private void loadMoreUpNext(final boolean playFirst,
                                final int emptyStreak) {
        if (upNextLoadingMore) {
            // A page is already on its way; remember the autoplay
            // request so that callback plays the first new video
            // instead of the request being silently dropped.
            if (playFirst) {
                upNextPlayFirstPending = true;
            }
            return;
        }
        if (upNextContinuation == null
                || upNextContinuation.isEmpty()) {
            if (playFirst) {
                upNextExhausted();
            }
            return;
        }
        upNextLoadingMore = true;
        final String requestedId = videoId;
        final String token = upNextContinuation;
        upNextContinuation = null;
        PlaybackService.fetchUpNextContinuation(token,
                new PlaybackService.ContinuationCallback() {
                    @Override
                    public void onPage(java.util.List<VideoItem> videos,
                                       String continuation) {
                        upNextLoadingMore = false;
                        boolean wantPlay = playFirst
                                || upNextPlayFirstPending;
                        upNextPlayFirstPending = false;
                        if (isFinishing() || isDestroyed()
                                || !requestedId.equals(videoId)) {
                            return;
                        }
                        upNextContinuation = continuation;
                        java.util.Set<String> seen =
                                new java.util.HashSet<String>();
                        java.util.List<VideoItem> items =
                                new ArrayList<VideoItem>();
                        for (int i = 0; i < upNextAdapter.getCount();
                                i++) {
                            VideoItem item = upNextAdapter.getItem(i);
                            items.add(item);
                            seen.add(item.id);
                        }
                        int added = 0;
                        for (VideoItem item : videos) {
                            if (!item.id.equals(videoId)
                                    && seen.add(item.id)) {
                                items.add(item);
                                added++;
                            }
                        }
                        upNextAdapter.setItems(items);
                        syncUpNextSnapshot();
                        saveWatchCache();
                        if (added == 0) {
                            // A page of pure duplicates (or a failed
                            // fetch, which lands here empty) must not
                            // stall autoplay or panel endless scroll:
                            // walk to the next page, bounded.
                            if (continuation != null
                                    && !continuation.isEmpty()
                                    && emptyStreak < 3) {
                                loadMoreUpNext(wantPlay,
                                        emptyStreak + 1);
                            } else if (wantPlay) {
                                upNextExhausted();
                            }
                            return;
                        }
                        if (wantPlay
                                && upNextAdapter.getCount() > 0) {
                            playNext();
                        }
                    }
                });
    }

    /** Nothing left to autoplay: repeat-all, else say so plainly. */
    private void upNextExhausted() {
        if (PlaybackService.repeatMode == QueueStore.REPEAT_ALL
                && player != null) {
            sponsorSkipper.rearm();
            ended = false;
            player.seekTo(0);
            player.play();
            return;
        }
        Ui.safeToast(WatchActivity.this, "No next video",
                Toast.LENGTH_SHORT);
    }

    /**
     * The service advanced to another video while this page was
     * paused (background autoplay): adopt it without touching the
     * stream — same reset as a switch, metadata-only refresh.
     */
    private void adoptServiceVideo() {
        String serviceId = PlaybackService.playerVideoId;
        if (serviceId != null && serviceId.equals(videoId)) {
            // The opened video is the playing one now; a later
            // background advance may be adopted again.
            pendingVideoSwitch = false;
            return;
        }
        if (pendingVideoSwitch) {
            // The user explicitly opened a different video and its
            // stream is still resolving; the service reporting the
            // old video is expected, not a background advance.
            return;
        }
        if (serviceId == null || player == null) {
            return;
        }
        videoId = serviceId;
        title = PlaybackService.currentTitle();
        channel = PlaybackService.currentChannel();
        channelId = PlaybackService.currentChannelId();
        channelAvatar = PlaybackService.currentChannelAvatar();
        meta = null;
        lastResult = null;
        heights = new ArrayList<Integer>();
        cues = new ArrayList<Cue>();
        appliedAudioOverrideKey = "";
        progressiveTried = false;
        liveTried = false;
        visitorRerolled = false;
        ended = false;
        likeDelta = 0;
        dislikeDelta = 0;
        dislikeCounts = null;
        deArrowTitle = null;
        deArrowThumbUrl = null;
        artwork = null;
        liveMode = PlaybackService.liveMode;
        liveHint = liveMode;
        initEngagementState();
        commentsLoaded = false;
        commentsLoading = false;
        commentsGeneration++;
        commentsContinuation = null;
        commentSortTokens.clear();
        commentsPreviewCount = "";
        commentsPreviewBody = "";
        commentsPreviewAuthor = "";
        commentsPreviewAvatarUrl = "";
        resetCommentPostButton();
        upNextPlayFirstPending = false;
        premiereDismissedFor = null;
        descriptionOpen = false;
        if (descriptionBox != null) {
            descriptionBox.setVisibility(View.GONE);
        }
        if (tv && descriptionPanel != null
                && descriptionPanel.getVisibility() == View.VISIBLE) {
            toggleDescriptionPanel(false);
        }
        if (commentsAdapter != null) {
            commentsAdapter.clear();
        }
        if (upNextAdapter != null) {
            upNextAdapter.setItems(new ArrayList<VideoItem>());
        }
        upNextContinuation = null;
        deferredLoadsDone = false;
        applyMetaToViews();
        refreshEngagementChips();
        refreshCommentsPreview();
        loadComments(null);
        updateLiveBadge();
        startPlayback(0, true);
        runDeferredLoads();
        updateNotification();
        updatePipParams();
    }

    // ------------------------------------------------------------ meta/views

    private String metaLine() {
        List<String> parts = new ArrayList<String>();
        if (meta != null && !meta.viewsText.isEmpty()) {
            parts.add(meta.viewsText);
        } else if (lastResult != null && lastResult.viewCount != null
                && !lastResult.viewCount.isEmpty()) {
            try {
                long views = Long.parseLong(lastResult.viewCount);
                parts.add(("IN".equals(Locale.getDefault().getCountry())
                        || "Asia/Kolkata".equals(java.util.TimeZone
                                .getDefault().getID())
                        || "Asia/Calcutta".equals(java.util.TimeZone
                                .getDefault().getID()))
                        ? indianCount(views) + " views"
                        : String.format(Locale.US, "%,d views", views));
            } catch (NumberFormatException ignored) {
            }
        }
        if (meta != null && !meta.dateText.isEmpty()) {
            parts.add(meta.dateText);
        }
        if (dislikeCounts != null && dislikeCounts.likes > 0) {
            parts.add(CommunityApi.formatCount(Math.max(0,
                    dislikeCounts.likes + likeDelta)) + " likes");
        } else if (meta != null && !meta.likeText.isEmpty()) {
            long base = parseShortCount(meta.likeText);
            parts.add((base > 0 ? CommunityApi.formatCount(
                    Math.max(0, base + likeDelta)) : meta.likeText)
                    + " likes");
        }
        if (dislikeCounts != null && CommunityApi.enabled(this,
                CommunityApi.KEY_RYD)) {
            parts.add(CommunityApi.formatCount(Math.max(0,
                    dislikeCounts.dislikes + dislikeDelta))
                    + " dislikes");
        }
        StringBuilder line = new StringBuilder();
        for (String part : parts) {
            if (line.length() > 0) {
                line.append("  -  ");
            }
            line.append(part);
        }
        return line.toString();
    }

    private String descriptionText() {
        if (lastResult != null && lastResult.description != null
                && !lastResult.description.isEmpty()) {
            return lastResult.description;
        }
        if (meta != null && !meta.description.isEmpty()) {
            return meta.description;
        }
        return "No description for this video.";
    }

    /**
     * Description text with clean links plus tappable timestamps
     * (seek) and hashtags (hashtag shelf).
     */
    private void applyDescriptionText() {
        if (descriptionView == null) {
            return;
        }
        Ui.setCleanLinks(descriptionView, descriptionText());
        CharSequence current = descriptionView.getText();
        android.text.SpannableStringBuilder builder =
                current instanceof android.text.SpannableStringBuilder
                        ? (android.text.SpannableStringBuilder) current
                        : new android.text.SpannableStringBuilder(
                                current);
        String text = builder.toString();
        java.util.regex.Matcher times = java.util.regex.Pattern
                .compile("(?<!\\d)(?:(\\d+):)?([0-5]?\\d):([0-5]\\d)"
                        + "(?!\\d)")
                .matcher(text);
        while (times.find()) {
            long h = times.group(1) == null ? 0
                    : Long.parseLong(times.group(1));
            long minutes = Long.parseLong(times.group(2));
            if (times.group(1) != null && minutes >= 60) {
                continue;
            }
            final long target = ((h * 60 + minutes) * 60
                    + Long.parseLong(times.group(3))) * 1000L;
            builder.setSpan(new android.text.style.ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    if (player != null) {
                        sponsorSkipper.noteUserSeek(target);
                        player.seekTo(target);
                        player.play();
                        if (tv) {
                            toggleDescriptionPanel(false);
                        }
                    }
                }

                @Override
                public void updateDrawState(
                        android.text.TextPaint ds) {
                    ds.setColor(0xFF6CB2F5);
                    ds.setUnderlineText(false);
                }
            }, times.start(), times.end(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        java.util.regex.Matcher tags = java.util.regex.Pattern
                .compile("#([\\p{L}0-9_]+)").matcher(text);
        while (tags.find()) {
            final String tag = tags.group(1);
            builder.setSpan(new android.text.style.ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    internalNavigation = true;
                    Intent intent = new Intent(WatchActivity.this,
                            ExploreActivity.class);
                    intent.putExtra(ExploreActivity.EXTRA_TAG, tag);
                    startActivity(intent);
                }

                @Override
                public void updateDrawState(
                        android.text.TextPaint ds) {
                    ds.setColor(0xFF6CB2F5);
                    ds.setUnderlineText(false);
                }
            }, tags.start(), tags.end(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        descriptionView.setText(builder);
        descriptionView.setMovementMethod(
                android.text.method.LinkMovementMethod.getInstance());
    }

    private void applyMetaToViews() {
        if (titleView != null) {
            titleView.setText(deArrowTitle != null ? deArrowTitle : title);
        }
        if (overlayView != null) {
            overlayView.setTitle(deArrowTitle != null ? deArrowTitle : title);
        }
        if (metaView != null) {
            String line = metaLine();
            metaView.setText(line);
            metaView.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (channelView != null) {
            channelView.setText(channel);
        }
        if (subsView != null) {
            String subs = meta == null ? "" : meta.subscriberText;
            subsView.setText(subs);
            subsView.setVisibility(subs.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (channelAvatarView != null && channelAvatar != null
                && !channelAvatar.isEmpty()) {
            io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader.get(this)
                    .load(channelAvatarView, channelAvatar, Ui.dp(this, 96));
        }
        if (descriptionView != null) {
            applyDescriptionText();
        }
    }

    // ---------------------------------------------------------------- quality

    /**
     * Auto cap: the panel's smaller dimension (a portrait phone and
     * the same phone in landscape cap identically), in rung pixels.
     * Manual lock may exceed it.
     */
    private int displayCapHeight() {
        return PlaybackService.displayCapHeight(this);
    }

    /** The rung the stored lock plays at on this video (clamped). */
    private int effectiveLockedHeight() {
        return PlaybackService.effectiveLockedHeight(lockedHeight,
                heights);
    }

    private void applyQualityLock() {
        if (trackSelector == null) {
            return;
        }
        PlaybackService.lockedHeight = lockedHeight;
        PlaybackService.applyQualityLock(this, trackSelector,
                lastResult);
        // Hardware-first codec preference on top of the size box:
        // with every codec family present per rung, this is what
        // keeps a software-only AV1 decoder from being chosen over
        // hardware VP9/H.264 at the same height.
        DefaultTrackSelector.Parameters.Builder builder =
                trackSelector.buildUponParameters();
        builder.setPreferredVideoMimeTypes(preferredVideoMimeTypes());
        trackSelector.setParameters(builder.build());
    }

    /**
     * Harvests rung heights from the player's current tracks (HLS
     * and progressive sources have no PlayerResult ladder). Rungs
     * are smaller-dimension heights, highest first.
     */
    private void harvestTrackHeights(Tracks tracks) {
        if (tracks == null || (!liveMode && !heights.isEmpty()
                && lastResult != null)) {
            return;
        }
        java.util.List<Integer> found = new ArrayList<Integer>();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_VIDEO) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                androidx.media3.common.Format format =
                        group.getTrackFormat(i);
                int rung = format.width > 0 && format.height > 0
                        ? Math.min(format.width, format.height)
                        : format.height;
                if (rung > 0 && !found.contains(rung)) {
                    found.add(rung);
                }
            }
        }
        if (!found.isEmpty()) {
            java.util.Collections.sort(found,
                    java.util.Collections.reverseOrder());
            heights = found;
        }
    }

    /** The format actually selected for video right now, or null. */
    private androidx.media3.common.Format selectedVideoFormat() {
        if (player == null) {
            return null;
        }
        for (Tracks.Group group
                : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_VIDEO) {
                continue;
            }
            for (int i = 0; i < group.length; i++) {
                if (group.isTrackSelected(i)) {
                    return group.getTrackFormat(i);
                }
            }
        }
        return null;
    }

    private static String[] cachedMimePreference;

    /**
     * Prefer codecs this device decodes in HARDWARE. A 4K TV whose
     * AV1 decoder is software-only will crawl if the selector picks
     * AV1; VP9 hardware (near-universal on 4K TVs) stays smooth.
     * Order within hardware: AV1, VP9, AVC (best quality first).
     */
    private String[] preferredVideoMimeTypes() {
        if (cachedMimePreference != null) {
            return cachedMimePreference;
        }
        java.util.Set<String> hardware = new java.util.HashSet<String>();
        try {
            android.media.MediaCodecList list = new android.media
                    .MediaCodecList(android.media.MediaCodecList
                            .REGULAR_CODECS);
            for (android.media.MediaCodecInfo info
                    : list.getCodecInfos()) {
                if (info.isEncoder()) {
                    continue;
                }
                boolean software = android.os.Build.VERSION.SDK_INT >= 29
                        && info.isSoftwareOnly();
                if (software) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    hardware.add(type.toLowerCase(java.util.Locale.US));
                }
            }
        } catch (Exception ignored) {
        }
        String[][] candidates = {
                {"video/av01", "video/av01"},
                {"video/x-vnd.on2.vp9", "video/x-vnd.on2.vp9"},
                {"video/avc", "video/avc"}};
        java.util.List<String> order = new java.util.ArrayList<String>();
        for (String[] c : candidates) {
            if (hardware.contains(c[0])) {
                order.add(c[1]);
            }
        }
        for (String[] c : candidates) {
            if (!order.contains(c[1])) {
                order.add(c[1]);
            }
        }
        cachedMimePreference = order.toArray(new String[0]);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Codec preference (hardware first): " + order
                        + " tv=" + tv);
        return cachedMimePreference;
    }

    /**
     * Quality pill: a manual lock shows the clamped rung it will
     * actually play (stored lock preserved for taller videos), with
     * frame rate and HDR from the selected format; Auto shows the
     * selected format's rung, or plain "Auto" before selection.
     */
    private void updateQualityLabel(int currentHeight) {
        androidx.media3.common.Format selected = selectedVideoFormat();
        int selectedRung = 0;
        int fps = 0;
        boolean hdr = false;
        if (selected != null) {
            selectedRung = selected.width > 0 && selected.height > 0
                    ? Math.min(selected.width, selected.height)
                    : selected.height;
            fps = Math.round(selected.frameRate);
            hdr = PlayerExtras.isHdrCodec(selected.codecs)
                    && PlayerExtras.displaySupportsHdr(this);
        }
        String label;
        if (lockedHeight > 0) {
            int effective = effectiveLockedHeight();
            if (selectedRung != effective) {
                // Not playing the locked rung yet: describe the rung
                // from the ladder instead of the transient format.
                int[] facts = rungFacts(effective);
                fps = facts[0];
                hdr = facts[1] == 1;
            }
            label = qualityPillLabel(effective, fps, hdr);
        } else if (selectedRung > 0) {
            label = qualityPillLabel(selectedRung, fps, hdr);
        } else {
            label = "Auto";
        }
        if (overlayView != null) {
            overlayView.setQualityLabel(label);
        }
        if (qualityChip != null) {
            qualityChip.setText("Quality " + label);
        }
    }

    /** {fps, hdr?1:0} of the best format at one rung, for labels. */
    private int[] rungFacts(int rung) {
        int fps = 0;
        boolean hdr = false;
        if (lastResult != null) {
            for (StreamFormat f : lastResult.adaptive) {
                if (f.hasVideo && !f.hasAudio
                        && DashBuilder.rungHeight(f) == rung) {
                    fps = Math.max(fps, f.fps);
                    if (PlayerExtras.isHdr(f)
                            && PlayerExtras.displaySupportsHdr(this)) {
                        hdr = true;
                    }
                }
            }
        }
        if (fps == 0 && player != null) {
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
                    if (formatRung == rung) {
                        fps = Math.max(fps,
                                Math.round(format.frameRate));
                        if (PlayerExtras.isHdrCodec(format.codecs)
                                && PlayerExtras
                                        .displaySupportsHdr(this)) {
                            hdr = true;
                        }
                    }
                }
            }
        }
        return new int[]{fps, hdr ? 1 : 0};
    }

    /** Reference-style pill label: FHD / 4K / 8K / 720p, +60/HDR. */
    private String qualityPillLabel(int height, int fps, boolean hdr) {
        if (height <= 0) {
            return "Auto";
        }
        String base;
        if (height >= 4320) {
            base = "8K";
        } else if (height >= 2160) {
            base = "4K";
        } else if (height >= 1440) {
            base = "1440p";
        } else if (height >= 1080) {
            base = "FHD";
        } else {
            base = height + "p";
        }
        if (fps >= 59) {
            base += "60";
        } else if (fps >= 49) {
            base += "50";
        }
        return base + (hdr ? " HDR" : "");
    }

    // ------------------------------------------------------------- list dialog

    private interface ListChoice {
        void onChosen(int position);
    }

    /**
     * Every dialog registers here: the auto-hide timer stays out
     * while one is open, and on dismiss the TV controls come back
     * with focus instead of leaving a hidden overlay owning (or
     * losing) the remote. Only Quality used to restore itself.
     */
    private void trackDialog(AlertDialog dialog) {
        trackDialog(dialog, null);
    }

    private void trackDialog(AlertDialog dialog,
                             final Runnable onDismissed) {
        openDialogCount++;
        dialog.setOnDismissListener(
                new android.content.DialogInterface
                        .OnDismissListener() {
                    @Override
                    public void onDismiss(
                            android.content.DialogInterface d) {
                        openDialogCount = Math.max(0,
                                openDialogCount - 1);
                        if (onDismissed != null) {
                            onDismissed.run();
                        }
                        restoreControlsAfterDialog();
                    }
                });
    }

    private void restoreControlsAfterDialog() {
        if (!tv || isFinishing() || isDestroyed()
                || openDialogCount > 0) {
            return;
        }
        boolean panelOpen = (upNextPanel != null
                && upNextPanel.getVisibility() == View.VISIBLE)
                || (descriptionPanel != null
                && descriptionPanel.getVisibility() == View.VISIBLE)
                || (commentsPanel != null
                && commentsPanel.getVisibility() == View.VISIBLE)
                || (errorBox != null
                && errorBox.getVisibility() == View.VISIBLE);
        if (panelOpen) {
            return;
        }
        setControlsVisible(true);
        if (overlayView != null) {
            overlayView.grabFocus();
        }
        scheduleHideControls();
    }

    private void saveDiagnostics() {
        String saved = io.github.shivytyahoo.youglidetube.lite.core
                .Diagnostics.saveToDownloads(this,
                        io.github.shivytyahoo.youglidetube.lite.core
                                .Diagnostics.report(this));
        Ui.safeToast(this, saved == null
                        ? "Diagnostics could not be saved"
                        : "Diagnostics saved to " + saved,
                Toast.LENGTH_LONG);
    }

    /** One shared menu shape: ringed rows, opens focused on the selection. */
    private void showListDialog(String heading, List<String> labels, int selected,
                                final ListChoice choice) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, heading, 20, Ui.TEXT, true));
        final ListView list = new ListView(this);
        list.setSelector(Ui.focusRing(this));
        list.setDrawSelectorOnTop(true);
        list.setDivider(Ui.color(Ui.SURFACE));
        list.setDividerHeight(1);
        final int selectedIndex = selected;
        list.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(Ui.TEXT);
                view.setTextSize(17);
                view.setSingleLine(true);
                view.setMinHeight(Ui.dp(WatchActivity.this, tv ? 52 : 44));
                view.setGravity(Gravity.CENTER_VERTICAL);
                view.setPadding(Ui.dp(WatchActivity.this, 16), 0,
                        Ui.dp(WatchActivity.this, 16), 0);
                view.setBackgroundColor(position == selectedIndex
                        ? Ui.SURFACE_LIGHT : Color.TRANSPARENT);
                return view;
            }
        });
        // Width fits the longest label (quality dialog was a wide
        // empty slab in fullscreen): text + row padding, clamped.
        android.graphics.Paint measure = new android.graphics.Paint();
        measure.setTextSize(Ui.dp(this, 17));
        float longest = 0;
        for (String label : labels) {
            longest = Math.max(longest, measure.measureText(label));
        }
        int listWidthDp = (int) (longest
                / getResources().getDisplayMetrics().density) + 56;
        listWidthDp = Math.max(200,
                Math.min(tv ? 380 : 260, listWidthDp));
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                Ui.dp(this, listWidthDp),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        listParams.setMargins(0, Ui.dp(this, 12), 0, 0);
        box.addView(list, listParams);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Ui.safeDismiss(dialog);
                choice.onChosen(position);
                scheduleHideControls();
            }
        });
        trackDialog(dialog);
        Ui.safeShow(WatchActivity.this, dialog);
        // Tighten past safeShow's generic cap: content width only.
        Ui.capDialogWidth(this, dialog, listWidthDp + 40);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        list.setSelection(selectedIndex);
        list.requestFocus();
    }

    private void showQualityDialog() {
        final List<String> labels = new ArrayList<String>();
        labels.add("Auto (up to " + displayCapHeight() + "p)");
        for (Integer height : heights) {
            int[] facts = rungFacts(height);
            String label = height + "p";
            if (facts[0] >= 59) {
                label += "60";
            } else if (facts[0] >= 49) {
                label += "50";
            }
            if (facts[1] == 1) {
                label += " HDR";
            }
            labels.add(label);
        }
        int selected = 0;
        int effective = effectiveLockedHeight();
        for (int i = 0; i < heights.size(); i++) {
            if (heights.get(i) == effective && lockedHeight > 0) {
                selected = i + 1;
            }
        }
        showListDialog("Quality", labels, selected, new ListChoice() {
            @Override
            public void onChosen(int position) {
                lockedHeight = position == 0 ? 0
                        : heights.get(position - 1);
                PlaybackService.lockedHeight = lockedHeight;
                applyQualityLock();
                updateQualityLabel(0);
                if (tv && overlayView != null) {
                    // Controls may have auto-hidden behind the
                    // dialog; focusing an INVISIBLE overlay fails.
                    setControlsVisible(true);
                    overlayView.focusQuality();
                    scheduleHideControls();
                }
            }
        });
    }

    // -------------------------------------------------------------- subtitles

    /**
     * Best caption track for the remembered language: exact match
     * first, then a prefix match ("en" remembered, "en-US" offered
     * and vice versa), preferring human captions over auto-generated
     * at each step.
     */
    private CaptionTrack bestCaptionTrack(String language) {
        if (language == null || lastResult == null) {
            return null;
        }
        CaptionTrack prefixHuman = null;
        CaptionTrack prefixAuto = null;
        for (CaptionTrack track : lastResult.captions) {
            if (PlayerExtras.languageExact(language,
                    track.languageCode)) {
                if (!track.autoGenerated) {
                    return track;
                }
                if (prefixHuman == null) {
                    prefixHuman = track;
                }
            } else if (PlayerExtras.languageMatches(language,
                    track.languageCode)) {
                if (!track.autoGenerated && prefixHuman == null) {
                    prefixHuman = track;
                } else if (track.autoGenerated
                        && prefixAuto == null) {
                    prefixAuto = track;
                }
            }
        }
        return prefixHuman != null ? prefixHuman : prefixAuto;
    }

    private void restoreCaptionChoice() {
        cues = new ArrayList<Cue>();
        if (captionView != null) {
            captionView.setVisibility(View.GONE);
        }
        CaptionTrack track = bestCaptionTrack(captionLanguage);
        if (track != null) {
            loadCaptions(track);
        }
    }

    private void loadCaptions(CaptionTrack track) {
        final String requestedId = videoId;
        final String requestedLanguage = track.languageCode;
        InnerTube.captions(track, new InnerTube.Callback<List<Cue>>() {
            @Override
            public void onResult(List<Cue> result) {
                if (isFinishing() || isDestroyed()
                        || !requestedId.equals(videoId)
                        || captionLanguage == null
                        || !PlayerExtras.languageMatches(
                                captionLanguage, requestedLanguage)) {
                    return;
                }
                cues = result;
                updateCaption();
            }

            @Override
            public void onError(String message) {
                if (!requestedId.equals(videoId)) {
                    return;
                }
                Ui.safeToast(WatchActivity.this, "Subtitles could not be loaded", android.widget.Toast.LENGTH_SHORT);
            }
        });
    }

    private void showSubtitleDialog() {
        if (lastResult == null || lastResult.captions.isEmpty()) {
            showMessageDialog("Subtitles", "No subtitles for this video.");
            return;
        }
        final List<CaptionTrack> tracks = lastResult.captions;
        List<String> labels = new ArrayList<String>();
        labels.add("Off");
        int selected = 0;
        CaptionTrack best = bestCaptionTrack(captionLanguage);
        for (int i = 0; i < tracks.size(); i++) {
            CaptionTrack track = tracks.get(i);
            String label = track.name == null || track.name.isEmpty()
                    ? track.languageCode : track.name;
            if (track.autoGenerated
                    && !label.toLowerCase(java.util.Locale.US)
                            .contains("auto")) {
                label += " (auto-generated)";
            }
            labels.add(label);
            if (track == best) {
                selected = i + 1;
            }
        }
        showListDialog("Subtitles", labels, selected, new ListChoice() {
            @Override
            public void onChosen(int position) {
                if (position == 0) {
                    captionLanguage = null;
                    cues = new ArrayList<Cue>();
                    captionView.setVisibility(View.GONE);
                    io.github.shivytyahoo.youglidetube.lite.core
                            .Settings.setSubtitleLanguage(
                                    WatchActivity.this, null);
                } else {
                    CaptionTrack track = tracks.get(position - 1);
                    captionLanguage = track.languageCode;
                    io.github.shivytyahoo.youglidetube.lite.core
                            .Settings.setSubtitleLanguage(
                                    WatchActivity.this,
                                    captionLanguage);
                    loadCaptions(track);
                }
            }
        });
    }

    private void updateCaption() {
        if (inPip) {
            if (captionView != null) {
                captionView.setVisibility(View.GONE);
            }
            return;
        }
        if (captionView == null || player == null || cues.isEmpty()
                || captionLanguage == null) {
            if (captionView != null && captionLanguage == null) {
                captionView.setVisibility(View.GONE);
            }
            return;
        }
        long position = player.getCurrentPosition();
        String text = null;
        int low = 0;
        int high = cues.size() - 1;
        while (low <= high) {
            int mid = (low + high) / 2;
            Cue cue = cues.get(mid);
            if (position < cue.startMs) {
                high = mid - 1;
            } else if (position >= cue.endMs) {
                low = mid + 1;
            } else {
                text = cue.text;
                break;
            }
        }
        if (text == null) {
            captionView.setVisibility(View.GONE);
        } else {
            captionView.setText(text);
            captionView.setVisibility(View.VISIBLE);
        }
    }

    // ------------------------------------------------------------------ audio

    private static final class AudioOption {
        String trackId;
        String label;
        boolean isDefault;
    }

    private List<AudioOption> audioOptions() {
        List<AudioOption> options = new ArrayList<AudioOption>();
        if (lastResult != null) {
            for (StreamFormat f : lastResult.adaptive) {
                if (!f.hasAudio || f.hasVideo) {
                    continue;
                }
                String id = f.audioTrackId == null ? "" : f.audioTrackId;
                boolean known = false;
                for (AudioOption option : options) {
                    if (option.trackId != null
                            && option.trackId.equals(id)) {
                        known = true;
                        break;
                    }
                }
                if (!known) {
                    AudioOption option = new AudioOption();
                    option.trackId = id;
                    option.label = f.audioLabel == null
                            || f.audioLabel.isEmpty()
                            ? "Original" : f.audioLabel;
                    option.isDefault = f.audioIsDefault;
                    options.add(option);
                }
            }
        }
        if (options.isEmpty() && player != null) {
            // HLS/progressive: list the player's own audio groups.
            for (Tracks.Group group
                    : player.getCurrentTracks().getGroups()) {
                if (group.getType() != C.TRACK_TYPE_AUDIO
                        || group.length == 0) {
                    continue;
                }
                androidx.media3.common.Format format =
                        group.getTrackFormat(0);
                AudioOption option = new AudioOption();
                option.trackId = format.language == null
                        ? (format.id == null ? "" : format.id)
                        : format.language;
                option.label = format.label != null
                        && !format.label.isEmpty() ? format.label
                        : format.language != null
                                ? io.github.shivytyahoo.youglidetube
                                        .lite.core.Settings
                                        .subtitleName(format.language)
                                : "Audio";
                option.isDefault = (format.selectionFlags
                        & C.SELECTION_FLAG_DEFAULT) != 0;
                boolean known = false;
                for (AudioOption existing : options) {
                    if (existing.trackId.equals(option.trackId)) {
                        known = true;
                        break;
                    }
                }
                if (!known) {
                    options.add(option);
                }
            }
        }
        return options;
    }

    private void showAudioDialog() {
        final List<AudioOption> options = audioOptions();
        if (options.isEmpty()) {
            showMessageDialog("Audio", "No audio tracks for this video.");
            return;
        }
        // "Original" is an explicit choice that clears any dub
        // override, listed first whenever there is a choice to make
        // -- unless a track already carries that exact label, which
        // used to show two identical Original rows.
        boolean hasOriginalLabel = false;
        for (AudioOption option : options) {
            if ("Original".equals(option.label)) {
                hasOriginalLabel = true;
                break;
            }
        }
        final boolean withOriginal = !hasOriginalLabel
                && (options.size() > 1 || chosenAudioTrackId != null);
        List<String> labels = new ArrayList<String>();
        int selected = 0;
        if (withOriginal) {
            labels.add("Original");
            selected = chosenAudioTrackId == null ? 0 : -1;
        }
        for (int i = 0; i < options.size(); i++) {
            AudioOption option = options.get(i);
            labels.add(option.label);
            if (chosenAudioTrackId != null
                    && chosenAudioTrackId.equals(option.trackId)) {
                selected = i + (withOriginal ? 1 : 0);
            } else if (chosenAudioTrackId == null
                    && "Original".equals(option.label)) {
                selected = i + (withOriginal ? 1 : 0);
            } else if (chosenAudioTrackId == null
                    && !withOriginal && option.isDefault) {
                selected = i;
            }
        }
        if (selected < 0) {
            selected = 0;
        }
        showListDialog("Audio", labels, selected, new ListChoice() {
            @Override
            public void onChosen(int position) {
                if (withOriginal && position == 0) {
                    chosenAudioTrackId = null;
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .remove("audio_track_id").apply();
                } else {
                    AudioOption option = options.get(
                            position - (withOriginal ? 1 : 0));
                    if (option.isDefault
                            && "Original".equals(option.label)) {
                        chosenAudioTrackId = null;
                        getSharedPreferences(PREFS, MODE_PRIVATE)
                                .edit().remove("audio_track_id")
                                .apply();
                    } else {
                        chosenAudioTrackId = option.trackId;
                        getSharedPreferences(PREFS, MODE_PRIVATE)
                                .edit().putString("audio_track_id",
                                        chosenAudioTrackId).apply();
                    }
                }
                PlaybackService.chosenAudioTrackId =
                        chosenAudioTrackId;
                appliedAudioOverrideKey = "";
                applyAudioOverride();
            }
        });
    }

    /**
     * Switches the audio language in place via a track-selection
     * override (service-shared, so background advances re-apply it);
     * Original clears the override. Position never restarts.
     */
    private void applyAudioOverride() {
        PlaybackService.chosenAudioTrackId = chosenAudioTrackId;
        String key = PlaybackService.applyAudioOverride();
        appliedAudioOverrideKey = key;
    }

    /**
     * Download/clip audio: the chosen dub when this result carries
     * it (AAC first, then bitrate), otherwise the best audio.
     */
    private StreamFormat chosenDownloadAudio(PlayerResult result) {
        if (result != null && chosenAudioTrackId != null
                && !chosenAudioTrackId.isEmpty()) {
            StreamFormat best = null;
            for (StreamFormat f : result.adaptive) {
                if (!f.hasAudio || f.hasVideo) {
                    continue;
                }
                boolean match = chosenAudioTrackId.equals(
                        f.audioTrackId)
                        || (f.audioLanguage() != null
                                && PlayerExtras.languageMatches(
                                        chosenAudioTrackId,
                                        f.audioLanguage()));
                if (!match) {
                    continue;
                }
                boolean aac = f.codec != null
                        && f.codec.startsWith("mp4a");
                boolean bestAac = best != null && best.codec != null
                        && best.codec.startsWith("mp4a");
                if (best == null || (aac && !bestAac)
                        || (aac == bestAac
                                && f.bitrate > best.bitrate)) {
                    best = f;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return Downloader.bestAudio(result);
    }

    private void showSpeedDialog() {
        List<String> labels = new ArrayList<String>();
        int selected = 3;
        for (int i = 0; i < SPEEDS.length; i++) {
            labels.add(SPEEDS[i] == 1f ? "Normal (1x)" : SPEEDS[i] + "x");
            if (SPEEDS[i] == speed) {
                selected = i;
            }
        }
        showListDialog("Playback speed", labels, selected, new ListChoice() {
            @Override
            public void onChosen(int position) {
                speed = SPEEDS[position];
                PlaybackService.sessionSpeed = speed;
                // Persist as the default for the next video/session.
                io.github.shivytyahoo.youglidetube.lite.core.Settings
                        .setPlaybackSpeed(WatchActivity.this, speed);
                if (player != null) {
                    player.setPlaybackSpeed(speed);
                }
                updateNotification();
            }
        });
    }

    // -------------------------------------------------------------- download

    private static final int REQUEST_FOLDER = 9;

    private void showDownloadPicker() {
        if (Downloader.isRunning()) {
            showDownloadProgress();
            return;
        }
        final AlertDialog loading = showMessageDialog("Download", "Getting qualities...");
        final String requestedId = videoId;
        InnerTube.extractAll(videoId, new InnerTube.Callback<PlayerResult>() {
            @Override
            public void onResult(final PlayerResult result) {
                if (isFinishing() || isDestroyed()
                        || !requestedId.equals(videoId)) {
                    Ui.safeDismiss(loading);
                    return;
                }
                Ui.safeDismiss(loading);
                final java.util.List<StreamFormat> ladder =
                        Downloader.downloadLadder(result);
                final StreamFormat audio = chosenDownloadAudio(result);
                if (ladder.isEmpty() && audio == null) {
                    showMessageDialog("Download", "No downloadable streams for this video.");
                    return;
                }
                LinearLayout box = new LinearLayout(WatchActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setBackground(Ui.dialogBackground(WatchActivity.this));
                int pad = Ui.dp(WatchActivity.this, 20);
                box.setPadding(pad, pad, pad, pad);
                box.addView(Ui.text(WatchActivity.this, "Download quality",
                        20, Ui.TEXT, true));
                TextView sub = Ui.text(WatchActivity.this,
                        "Single MP4 with sound, merged on this device.",
                        13, Ui.TEXT_SECONDARY, false);
                LinearLayout.LayoutParams subParams = wrap();
                subParams.setMargins(0, Ui.dp(WatchActivity.this, 4), 0,
                        Ui.dp(WatchActivity.this, 10));
                box.addView(sub, subParams);

                final java.util.List<String> labels = new java.util.ArrayList<String>();
                for (StreamFormat f : ladder) {
                    labels.add(Downloader.qualityLabel(f));
                }
                if (audio != null) {
                    labels.add("Audio only"
                            + (audio.contentLength > 0
                            ? "  -  " + Downloader.formatBytes(audio.contentLength) : ""));
                }
                final ListView list = new ListView(WatchActivity.this);
                list.setSelector(Ui.focusRing(WatchActivity.this));
                list.setDrawSelectorOnTop(true);
                list.setDivider(Ui.color(Ui.SURFACE));
                list.setDividerHeight(1);
                list.setAdapter(new ArrayAdapter<String>(WatchActivity.this,
                        android.R.layout.simple_list_item_1, labels) {
                    @Override
                    public View getView(int position, View convertView, ViewGroup parent) {
                        TextView view = (TextView) super.getView(position, convertView, parent);
                        view.setTextColor(Ui.TEXT);
                        view.setTextSize(17);
                        view.setSingleLine(true);
                        view.setMinHeight(Ui.dp(WatchActivity.this, 52));
                        view.setGravity(Gravity.CENTER_VERTICAL);
                        view.setPadding(Ui.dp(WatchActivity.this, 16), 0,
                                Ui.dp(WatchActivity.this, 16), 0);
                        return view;
                    }
                });
                int screenHeightDp = (int) (getResources()
                        .getDisplayMetrics().heightPixels
                        / getResources().getDisplayMetrics().density);
                int listHeightDp = Math.min(labels.size() * 52,
                        Math.max(120, Math.min(tv ? 380 : 460,
                                screenHeightDp - 230)));
                box.addView(list, new LinearLayout.LayoutParams(
                        Ui.dp(WatchActivity.this, tv ? 460 : 340),
                        Ui.dp(WatchActivity.this, listHeightDp)));

                Button folder = Ui.button(WatchActivity.this,
                        "Folder: " + downloadFolderLabel() + "  (change)");
                LinearLayout.LayoutParams folderParams = wrap();
                folderParams.setMargins(0, Ui.dp(WatchActivity.this, 14), 0, 0);
                box.addView(folder, folderParams);

                final AlertDialog dialog =
                        new AlertDialog.Builder(WatchActivity.this).setView(box).create();
                folder.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Ui.safeDismiss(dialog);
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        try {
                            startActivityForResult(intent, REQUEST_FOLDER);
                        } catch (Exception e) {
                            showMessageDialog("Folder",
                                    "No folder picker on this device. "
                                            + "Downloads go to Downloads/YouGlideTubeLite.");
                        }
                    }
                });
                list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                    @Override
                    public void onItemClick(AdapterView<?> parent, View view,
                                            int position, long id) {
                        Ui.safeDismiss(dialog);
                        StreamFormat video = position < ladder.size()
                                ? ladder.get(position) : null;
                        startDownload(video, audio);
                    }
                });
                trackDialog(dialog);
                Ui.safeShow(WatchActivity.this, dialog);
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
                }
                list.setSelection(0);
                list.requestFocus();
            }

            @Override
            public void onError(String message) {
                Ui.safeDismiss(loading);
                if (!requestedId.equals(videoId)) { return; }
                showMessageDialog("Download", "Could not get streams. " + message);
            }
        });
    }

    private String downloadFolderLabel() {
        SharedPreferences prefs = getSharedPreferences(Downloader.PREFS, MODE_PRIVATE);
        String name = prefs.getString(Downloader.PREF_FOLDER_NAME, null);
        return name == null ? "Downloads/YouGlideTubeLite" : name;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_FOLDER && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            String name = tree.getLastPathSegment();
            if (name != null && name.contains(":")) {
                name = name.substring(name.indexOf(':') + 1);
            }
            getSharedPreferences(Downloader.PREFS, MODE_PRIVATE).edit()
                    .putString(Downloader.PREF_FOLDER_URI, tree.toString())
                    .putString(Downloader.PREF_FOLDER_NAME,
                            name == null || name.isEmpty() ? "chosen folder" : name)
                    .apply();
            showDownloadPicker();
        }
    }

    private String downloadVideoId = "";

    private void startDownload(StreamFormat video, StreamFormat audio) {
        downloadVideoId = videoId;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(
                    new String[]{"android.permission.POST_NOTIFICATIONS"}, 3);
        }
        Downloader.start(this, videoId, title, video, audio);
        DownloadService.start(this);
        showDownloadProgress();
    }

    private void showDownloadProgress() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        final TextView headingView = Ui.text(this,
                Downloader.isRunning() ? "Downloading" : "Downloaded",
                20, Ui.TEXT, true);
        box.addView(headingView);
        final TextView percentView = Ui.text(this, Downloader.lastPercent() + "%",
                34, Ui.TEXT, true);
        LinearLayout.LayoutParams percentParams = wrap();
        percentParams.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        box.addView(percentView, percentParams);
        final ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(Downloader.lastPercent());
        box.addView(bar, new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 320), ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView statusView = Ui.text(this, Downloader.lastStatus(),
                14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 16));
        box.addView(statusView, statusParams);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        final Button pauseResume = Ui.button(this,
                Downloader.isPaused() ? "Resume" : "Pause");
        buttons.addView(pauseResume);
        final Button cancel = Ui.button(this, "Cancel");
        addSpaced(buttons, cancel);
        final Button close = Ui.button(this, "Close");
        addSpaced(buttons, close);
        box.addView(buttons);

        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        dialog.setCancelable(false);
        downloadDialog = dialog;
        pauseResume.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Downloader.isPaused()) {
                    Downloader.resume();
                    pauseResume.setText("Pause");
                } else {
                    Downloader.pause();
                    pauseResume.setText("Resume");
                }
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Downloader.cancel();
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        Downloader.setListener(new Downloader.Listener() {
            @Override
            public void onProgress(final int percent, final String status) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!dialog.isShowing()
                                || !downloadVideoId.equals(videoId)) {
                            return;
                        }
                        headingView.setText(percent >= 100
                                ? "Downloaded" : "Downloading");
                        percentView.setText(percent + "%");
                        bar.setProgress(percent);
                        statusView.setText(status);
                    }
                });
            }

            @Override
            public void onDone(final boolean success, final String message) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        stopService(new Intent(WatchActivity.this,
                                DownloadService.class));
                        if (!dialog.isShowing()
                                || !downloadVideoId.equals(videoId)) {
                            return;
                        }
                        headingView.setText(success
                                ? "Downloaded" : "Download failed");
                        percentView.setText(success ? "100%" : "");
                        bar.setProgress(success ? 100 : Downloader.lastPercent());
                        statusView.setText(message);
                        pauseResume.setVisibility(View.GONE);
                        cancel.setVisibility(View.GONE);
                        close.requestFocus();
                    }
                });
            }
        });
        trackDialog(dialog);
        Ui.safeShow(WatchActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        pauseResume.requestFocus();
    }

    /**
     * The download keeps running in DownloadService with its
     * notification; its dialog must never follow the user into the
     * miniplayer/PiP window (it showed squeezed over the feed,
     * covering the video). Dismiss it on every exit path.
     */
    private void dismissDownloadDialog() {
        if (downloadDialog != null) {
            Ui.safeDismiss(downloadDialog);
            downloadDialog = null;
        }
    }

    private AlertDialog showMessageDialog(String headingText, String message) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, headingText, 20, Ui.TEXT, true));
        TextView messageView = Ui.text(this, message, 15, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams messageParams = wrap();
        messageParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        box.addView(messageView, messageParams);
        Button close = Ui.button(this, "Close");
        box.addView(close);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        trackDialog(dialog);
        Ui.safeShow(WatchActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        close.requestFocus();
        return dialog;
    }

    // ---------------------------------------------------------------- layout

    private void buildPlayerFrame() {
        playerFrame = new FrameLayout(this);
        playerFrame.setBackgroundColor(Color.BLACK);
        // Shared TextureView: the same view (and SurfaceTexture)
        // moves to the miniplayer dock on Back, so the picture
        // never recreates and cannot black-screen.
        FrameLayout.LayoutParams surfaceParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        surfaceParams.gravity = Gravity.CENTER;
        tvSurfaceView = tv
                && android.os.Build.VERSION.SDK_INT >= 31;
        if (tvSurfaceView) {
            // TV fullscreen is rectangular and never morphs into a
            // miniplayer, so it gets a SurfaceView: direct scanout,
            // no per-frame GPU copy. TextureView's copy is what
            // makes 4K crawl on a TV SoC (main-app policy).
            SurfaceView tvSurface = new SurfaceView(this);
            tvSurface.getHolder().addCallback(
                    new SurfaceHolder.Callback() {
                        @Override
                        public void surfaceCreated(SurfaceHolder holder) {
                            if (player != null) {
                                player.setVideoSurface(holder.getSurface());
                            }
                            io.github.shivytyahoo.youglidetube.lite
                                    .core.Diagnostics.log(
                                            "TV SurfaceView created");
                        }

                        @Override
                        public void surfaceChanged(SurfaceHolder holder,
                                int format, int width, int height) {
                        }

                        @Override
                        public void surfaceDestroyed(
                                SurfaceHolder holder) {
                            if (player != null) {
                                player.clearVideoSurface(
                                        holder.getSurface());
                            }
                        }
                    });
            surfaceView = tvSurface;
            playerFrame.addView(tvSurface, surfaceParams);
        } else {
            surfaceView = PlaybackService.attachVideoView(this,
                    playerFrame, surfaceParams, "watch");
        }
        posterView = new ImageView(this);
        posterView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterView.setBackgroundColor(Color.BLACK);
        playerFrame.addView(posterView, matchParent());
        // Expanding from miniplayer: player is ALREADY playing, so
        // onIsPlayingChanged never fires and this poster (added
        // above the video) covered the live picture forever --
        // audio playing, picture "frozen". Hide it up front when
        // reattaching to a playing player.
        if (reattaching && player != null && player.isPlaying()) {
            posterView.setVisibility(View.GONE);
        }
        if (videoId != null && !videoId.isEmpty()
                && posterView.getVisibility() == View.VISIBLE) {
            ThumbLoader.get(this).load(posterView,
                    "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg",
                    Ui.dp(this, 640));
        }
        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerParams.gravity = Gravity.CENTER;
        playerFrame.addView(spinner, spinnerParams);
        progressLine = new View(this);
        progressLine.setBackgroundColor(Ui.ACCENT);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(
                0, Ui.dp(this, 3));
        progressParams.gravity = Gravity.BOTTOM | Gravity.START;
        playerFrame.addView(progressLine, progressParams);
        playerFrame.addView(buildOverlay(), matchParent());

        captionView = Ui.text(this, "", tv ? 20 : 16, Ui.TEXT, true);
        captionView.setGravity(Gravity.CENTER);
        captionView.setBackground(Ui.rounded(this, 0xB3000000, 6));
        int capPad = Ui.dp(this, 10);
        captionView.setPadding(capPad, Ui.dp(this, 4), capPad, Ui.dp(this, 4));
        captionView.setMaxLines(2);
        captionView.setVisibility(View.GONE);
        FrameLayout.LayoutParams captionParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        captionParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        captionParams.setMargins(Ui.dp(this, 24), 0, Ui.dp(this, 24),
                Ui.dp(this, captionBottomMarginDp(controlsVisible)));
        playerFrame.addView(captionView, captionParams);

        markersLayer = new FrameLayout(this);
        markersLayer.setVisibility(View.GONE);
        playerFrame.addView(markersLayer, matchParent());

        liveBadge = Ui.text(this, "LIVE", 12, Color.WHITE, true);
        liveBadge.setBackground(Ui.rounded(this, 0xFFCC0000, 4));
        liveBadge.setPadding(Ui.dp(this, 8), Ui.dp(this, 3),
                Ui.dp(this, 8), Ui.dp(this, 3));
        liveBadge.setVisibility(liveMode ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.gravity = Gravity.TOP | Gravity.START;
        badgeParams.setMargins(Ui.dp(this, 14), Ui.dp(this, 14), 0, 0);
        playerFrame.addView(liveBadge, badgeParams);

        sponsorButton = Ui.button(this, "Skip");
        sponsorButton.setVisibility(View.GONE);
        sponsorButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CommunityApi.Segment segment = player == null ? null
                        : sponsorSkipper.segmentAt(
                                player.getCurrentPosition());
                if (segment != null && player != null) {
                    player.seekTo(segment.endMs);
                    sponsorButton.setVisibility(View.GONE);
                }
            }
        });
        FrameLayout.LayoutParams sponsorParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        sponsorParams.gravity = Gravity.BOTTOM | Gravity.END;
        sponsorParams.setMargins(0, 0, Ui.dp(this, 14),
                Ui.dp(this, bottomBarHeightDp() + 18));
        playerFrame.addView(sponsorButton, sponsorParams);

        gestureView = Ui.text(this, "", 17, Ui.TEXT, true);
        gestureView.setGravity(Gravity.CENTER);
        gestureView.setBackground(Ui.rounded(this, 0xB3000000, 8));
        gestureView.setPadding(Ui.dp(this, 16), Ui.dp(this, 8),
                Ui.dp(this, 16), Ui.dp(this, 8));
        gestureView.setVisibility(View.GONE);
        FrameLayout.LayoutParams gestureParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gestureParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        gestureParams.setMargins(0, Ui.dp(this, 20), 0, 0);
        playerFrame.addView(gestureView, gestureParams);

        if (tv) {
            // Clickable would make the full-screen frame focusable
            // (FOCUSABLE_AUTO) with no visible ring: a focus trap
            // where every remote key goes dead. Mouse clicks still
            // work; D-pad focus belongs to the overlay/panels.
            playerFrame.setFocusable(false);
            playerFrame.setFocusableInTouchMode(false);
            playerFrame.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setControlsVisible(!controlsVisible);
                    if (controlsVisible) {
                        scheduleHideControls();
                    }
                }
            });
        } else {
            playerFrame.setOnTouchListener(gestureListener());
        }
    }

    private void detachPlayerFrame() {
        ViewGroup parent = (ViewGroup) playerFrame.getParent();
        if (parent != null) {
            parent.removeView(playerFrame);
        }
    }

    /**
     * Portrait player height for the current video aspect: 16:9 for
     * landscape video, taller for portrait/square video (clamped so
     * the below-player content always has room), never a fixed 16:9
     * box squeezing a vertical video into letterbox.
     */
    private int portraitPlayerHeight(int width) {
        int fallback = width * 9 / 16;
        if (player == null || width <= 0) {
            return fallback;
        }
        VideoSize size = player.getVideoSize();
        if (size == null || size.width <= 0 || size.height <= 0) {
            return fallback;
        }
        float aspect = size.width * size.pixelWidthHeightRatio
                / size.height;
        if (aspect >= 16f / 9f) {
            return fallback;
        }
        int wanted = Math.round(width / aspect);
        int screenHeight = getResources().getDisplayMetrics()
                .heightPixels;
        int cap = Math.min(width * 4 / 3, screenHeight * 65 / 100);
        return Math.max(fallback, Math.min(cap, wanted));
    }

    /** Put the TV ring on Play and give the overlay view focus. */
    private void focusPlay() {
        if (overlayView != null) {
            overlayView.focusPlay();
        }
    }

    private View buildTvLayout() {
        layoutOrientation = Configuration.ORIENTATION_LANDSCAPE;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        detachPlayerFrame();
        root.addView(playerFrame, matchParent());

        // No TV top bar: it covered the overlay top row (Settings
        // gear focus invisible) and duplicated the title the overlay
        // draws. Channel/Like/Dislike/Subscribe/Up Next live in the
        // Player Settings sheet on TV, reachable by D-pad.
        titleView = null;
        metaView = null;
        channelView = null;
        subsView = null;
        channelAvatarView = null;
        likeButton = null;
        dislikeButton = null;
        subscribeButton = null;

        controlsBar = null;

        upNextPanel = buildUpNextPanel();
        upNextPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
                Ui.dp(this, 420), ViewGroup.LayoutParams.MATCH_PARENT);
        panelParams.gravity = Gravity.END;
        root.addView(upNextPanel, panelParams);

        descriptionPanel = buildDescriptionPanel();
        descriptionPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams descParams = new FrameLayout.LayoutParams(
                Ui.dp(this, 460), ViewGroup.LayoutParams.MATCH_PARENT);
        descParams.gravity = Gravity.END;
        root.addView(descriptionPanel, descParams);

        commentsPanel = buildCommentsPanel();
        commentsPanel.setVisibility(commentsOpen ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams commentsParams = new FrameLayout.LayoutParams(
                Ui.dp(this, 460), ViewGroup.LayoutParams.MATCH_PARENT);
        commentsParams.gravity = Gravity.END;
        root.addView(commentsPanel, commentsParams);

        root.addView(buildErrorBox(), matchParent());
        applyMetaToViews();
        return root;
    }

    private View buildPhoneLayout() {
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        layoutOrientation = landscape
                ? Configuration.ORIENTATION_LANDSCAPE
                : Configuration.ORIENTATION_PORTRAIT;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        watchRoot = root;
        // Portrait scroll architecture (0.3.9): the player is
        // pinned at a FIXED 16:9 height at the top and everything
        // below it (title, channel, chips, comments preview,
        // Up Next heading + rows) is ONE ListView - the below
        // content rides as the list header. The old layout kept
        // info fixed above a separate Up Next list and, once the
        // list scrolled, hid the info and shrank the player to
        // 120dp in one instant step: the list viewport resized
        // mid-scroll, rows clipped/jumped and the scroll position
        // snapped (user recording 2026-12-17). Nothing below the
        // player changes height while scrolling now.
        LinearLayout belowPlayer = new LinearLayout(this);
        belowPlayer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout left = null;
        detachPlayerFrame();
        if (landscape) {
            left = new LinearLayout(this);
            leftColumn = left;
            left.setOrientation(LinearLayout.VERTICAL);
            root.addView(left, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.7f));
            left.addView(playerFrame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0));
        } else {
            leftColumn = root;
            int playerHeight = portraitPlayerHeight(
                    getResources().getDisplayMetrics().widthPixels);
            root.addView(playerFrame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, playerHeight));
        }
        if (playerFrame.getTag() == null) {
            playerFrame.setTag("aspect");
            playerFrame.addOnLayoutChangeListener(
                    new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r,
                                           int b, int ol, int ot,
                                           int or, int ob) {
                    if (fullscreen || tv || inPip) {
                        return;
                    }
                    int width = r - l;
                    int wanted = portraitPlayerHeight(width);
                    if (width > 0 && v.getHeight() != wanted
                            && v.getLayoutParams()
                                    instanceof LinearLayout.LayoutParams) {
                        ViewGroup.LayoutParams params = v.getLayoutParams();
                        params.height = wanted;
                        v.setLayoutParams(params);
                        VideoSize size = player == null ? null
                                : player.getVideoSize();
                        if (size != null) {
                            fitSurface(size.width, size.height,
                                    size.pixelWidthHeightRatio);
                        }
                    }
                }
            });
        }

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 2));
        titleView = Ui.text(this, title, 17, Ui.TEXT, true);
        titleView.setMaxLines(2);
        info.addView(titleView);
        metaView = Ui.text(this, "", 13, Ui.TEXT_SECONDARY, false);
        metaView.setMinLines(1);
        LinearLayout.LayoutParams metaParams = wrap();
        metaParams.setMargins(0, Ui.dp(this, 4), 0, 0);
        info.addView(metaView, metaParams);

        LinearLayout channelRow = new LinearLayout(this);
        channelRow.setOrientation(LinearLayout.HORIZONTAL);
        channelRow.setGravity(Gravity.CENTER_VERTICAL);
        channelRow.setClickable(true);
        channelRow.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        channelRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openChannel(channelId, channel, channelAvatar);
            }
        });
        channelAvatarView = new AvatarView(this);
        channelAvatarView.setInitial(channel);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40));
        avatarParams.setMargins(0, 0, Ui.dp(this, 10), 0);
        channelRow.addView(channelAvatarView, avatarParams);
        LinearLayout channelTexts = new LinearLayout(this);
        channelTexts.setOrientation(LinearLayout.VERTICAL);
        channelView = Ui.text(this, channel, 15, Ui.TEXT, true);
        channelView.setMaxLines(1);
        channelTexts.addView(channelView);
        subsView = Ui.text(this, "", 12, Ui.TEXT_SECONDARY, false);
        subsView.setMinLines(1);
        channelTexts.addView(subsView);
        channelRow.addView(channelTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        subscribeButton = Ui.button(this, "Subscribe");
        subscribeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSubscribe();
            }
        });
        channelRow.addView(subscribeButton);
        info.addView(channelRow);

        descriptionBox = new ScrollView(this);
        descriptionBox.setBackground(Ui.rounded(this, Ui.SURFACE, 8));
        descriptionView = Ui.text(this, descriptionText(), 14, Ui.TEXT, false);
        descriptionView.setPadding(Ui.dp(this, 12), Ui.dp(this, 10),
                Ui.dp(this, 12), Ui.dp(this, 10));
        descriptionBox.addView(descriptionView);
        descriptionBox.setVisibility(descriptionOpen ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, landscape ? 110 : 170));
        descParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        info.addView(descriptionBox, descParams);
        watchInfoView = info;
        belowPlayer.addView(info);

        controlsBar = buildBelowChips();
        belowPlayer.addView(controlsBar);
        commentsPreviewCardView = buildCommentsPreview();
        belowPlayer.addView(commentsPreviewCardView);
        belowPlayer.addView(buildErrorBox());

        TextView heading = Ui.text(this, "Up Next", 16, Ui.TEXT, true);
        heading.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 6));
        commentsPanel = buildCommentsPanel();
        commentsPanel.setVisibility(commentsOpen ? View.VISIBLE : View.GONE);
        if (landscape) {
            commentsOverlay = false;
            left.addView(belowPlayer);
            LinearLayout right = new LinearLayout(this);
            upNextColumn = right;
            right.setOrientation(LinearLayout.VERTICAL);
            right.addView(heading);
            upNextList = buildUpNextList(null);
            right.addView(upNextList, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            right.setVisibility(commentsOpen ? View.GONE : View.VISIBLE);
            root.addView(right, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            root.addView(commentsPanel, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        } else {
            // One smooth list under the pinned player: below-player
            // content + heading are the header, Up Next rows follow.
            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.VERTICAL);
            header.setBackgroundColor(Ui.BG);
            header.addView(belowPlayer);
            header.addView(heading);
            upNextList = buildUpNextList(header);
            FrameLayout listWrap = new FrameLayout(this);
            listWrap.addView(upNextList, matchParent());
            upNextColumn = listWrap;
            commentsOverlay = true;
            FrameLayout below = new FrameLayout(this);
            below.setBackgroundColor(Ui.BG);
            below.addView(listWrap, matchParent());
            FrameLayout.LayoutParams sheetParams =
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT);
            sheetParams.setMargins(0, Ui.dp(this, 24), 0, 0);
            below.addView(commentsPanel, sheetParams);
            root.addView(below, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        applyMetaToViews();
        updateQualityLabel(0);
        return root;
    }

    /**
     * Player overlay: ONE custom-drawn view (PlayerOverlayView).
     *
     * The old overlay was a nest of LinearLayouts inside a FrameLayout
     * whose size came from a separate code path; on device the two
     * silently disagreed for four releases - top row in the black
     * letterbox, pills floating mid-height over Previous/Next, seek
     * bar below the picture, invisible and undraggable. Now the
     * overlay covers the player frame, is told the exact surface
     * rectangle, and draws + hit-tests every control itself from
     * OverlayGeometry rectangles (JVM-tested in
     * tests/OverlayGeometryTest.java). Nothing is laid out, so
     * nothing can drift.
     */
    /**
     * Centre icon follows the player's real intent, miniplayer
     * rule: playWhenReady and not ended. Expanding from the
     * miniplayer reuses an already-playing player, so no
     * onIsPlayingChanged ever fires - without this sync the
     * overlay kept its default icon while the video played.
     */
    private void syncOverlayPlaying() {
        if (overlayView != null && player != null) {
            overlayView.setPlaying(player.getPlayWhenReady()
                    && player.getPlaybackState() != Player.STATE_ENDED);
        }
    }

    private PlayerOverlayView buildOverlay() {
        overlayView = new PlayerOverlayView(this);
        overlayView.setMode(tv, tv || fullscreen, fullscreen);
        overlayView.setTitle(title);
        syncOverlayPlaying();
        if (!tv) {
            overlayView.setGestureListener(gestureListener());
        }
        overlayView.setListener(new PlayerOverlayView.Listener() {
            @Override
            public void onCollapse() {
                if (fullscreen) {
                    exitFullscreen();
                } else if (tv) {
                    setControlsVisible(false);
                } else {
                    collapseToMiniplayer();
                }
            }

            @Override
            public void onPip() {
                enterPip();
            }

            @Override
            public void onCast() {
                showCastPicker();
            }

            @Override
            public void onResize() {
                cycleResize();
            }

            @Override
            public void onSleep() {
                showSleepTimer();
            }

            @Override
            public void onSettings() {
                showPlayerSettings();
            }

            @Override
            public void onPrevious() {
                playPrevious();
            }

            @Override
            public void onPlayPause() {
                togglePlay();
                scheduleHideControls();
            }

            @Override
            public void onNext() {
                playNext();
            }

            @Override
            public void onQuality() {
                showQualityDialog();
            }

            @Override
            public void onFullscreenToggle() {
                if (fullscreen) {
                    exitFullscreen();
                } else {
                    enterFullscreen();
                }
            }

            @Override
            public void onScrubStart() {
                scrubbing = true;
                handler.removeCallbacks(hideControls);
            }

            @Override
            public void onSeekFraction(float fraction) {
                if (player != null && player.getDuration() > 0) {
                    long target = (long) (player.getDuration() * fraction);
                    sponsorSkipper.noteUserSeek(target);
                    overlayView.setTimeText(Ui.formatTime(target) + " / "
                            + Ui.formatTime(player.getDuration()));
                    player.seekTo(target);
                }
            }

            @Override
            public void onScrubEnd() {
                scrubbing = false;
                scheduleHideControls();
            }

            @Override
            public void onSeekStep(int direction) {
                if (player == null) {
                    return;
                }
                long target = player.getCurrentPosition()
                        + direction * 10000L;
                sponsorSkipper.noteUserSeek(Math.max(0, target));
                if (direction < 0) {
                    player.seekBack();
                } else {
                    player.seekForward();
                }
                // Time preview so TV seeking is never blind.
                if (player.getDuration() > 0) {
                    long clamped = Math.max(0,
                            Math.min(player.getDuration(), target));
                    showGesture((direction < 0 ? "-10s  " : "+10s  ")
                            + Ui.formatTime(clamped) + " / "
                            + Ui.formatTime(player.getDuration()));
                    handler.removeCallbacks(hideGesture);
                    handler.postDelayed(hideGesture, 900);
                }
                scheduleHideControls();
            }

            @Override
            public void onInteraction() {
                setControlsVisible(true);
                handler.removeCallbacks(hideControls);
                scheduleHideControls();
            }
        });
        updateQualityLabel(0);
        return overlayView;
    }

    /**
     * Refresh the overlay for the current mode (portrait/fullscreen/
     * TV). The view itself is never rebuilt - only its mode and the
     * surface rectangle change, and it redraws from geometry.
     */
    private void rebuildOverlay() {
        if (overlayView == null) {
            return;
        }
        overlayView.setMode(tv, tv || fullscreen, fullscreen);
        overlayView.setTitle(title);
        syncOverlayPlaying();
        updateQualityLabel(0);
        layoutOverlayToSurface();
        updateProgress();
        setControlsVisible(true);
    }

    /**
     * Tell the overlay the exact video surface rectangle inside the
     * player frame (centred, clamped to the frame when zoom-fill
     * overflows), so every control is drawn on the picture.
     */
    private void layoutOverlayToSurface() {
        if (overlayView == null || playerFrame == null
                || overlaySurfaceWidth <= 0 || overlaySurfaceHeight <= 0) {
            return;
        }
        int frameWidth = playerFrame.getWidth();
        int frameHeight = playerFrame.getHeight();
        if (frameWidth <= 0 || frameHeight <= 0) {
            playerFrame.post(new Runnable() {
                @Override
                public void run() {
                    layoutOverlayToSurface();
                }
            });
            return;
        }
        int width = Math.min(overlaySurfaceWidth, frameWidth);
        int height = Math.min(overlaySurfaceHeight, frameHeight);
        overlayView.setSurfaceRect((frameWidth - width) / 2f,
                (frameHeight - height) / 2f, width, height);
    }

    private IconButton icon(int type, String description, int sizePx,
                            View.OnClickListener listener) {
        IconButton button = new IconButton(this, type, description);
        button.setTint(Color.WHITE);
        button.setOnClickListener(listener);
        button.setFocusable(true);
        return button;
    }

    /** SponsorBlock segments, DeArrow title, dislike counts. */
    private void loadCommunityData() {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        final String id = videoId;
        dislikeCounts = null;
        deArrowTitle = null;
        // Segments may already be loaded by the service for this
        // video (background advance); only fetch when none are held.
        // Switch/create reset the skipper for a new video.
        if (CommunityApi.enabled(this, CommunityApi.KEY_SPONSORBLOCK)
                && sponsorSkipper.segments().isEmpty()) {
            CommunityApi.fetchSegments(this, id,
                    new CommunityApi.Callback<java.util.List<
                            CommunityApi.Segment>>() {
                        @Override
                        public void onResult(java.util.List<
                                CommunityApi.Segment> segments) {
                            if (id.equals(videoId)) {
                                sponsorSkipper.setSegments(segments);
                                rebuildSponsorMarkers();
                            }
                        }
                    });
        }
        if (CommunityApi.enabled(this, CommunityApi.KEY_DEARROW)) {
            CommunityApi.fetchBranding(id, 0,
                    new CommunityApi.Callback<CommunityApi.Branding>() {
                        @Override
                        public void onResult(CommunityApi.Branding branding) {
                            if (!id.equals(videoId) || branding == null) {
                                return;
                            }
                            if (branding.title != null
                                    && !branding.title.isEmpty()) {
                                deArrowTitle = branding.title;
                                applyMetaToViews();
                            }
                            if (branding.thumbnailUrl != null
                                    && !branding.thumbnailUrl.isEmpty()) {
                                deArrowThumbUrl = branding.thumbnailUrl;
                                // Poster shows the community frame
                                // instead of the clickbait thumbnail
                                // until playback takes over.
                                if (posterView != null
                                        && posterView.getVisibility()
                                                == View.VISIBLE) {
                                    ThumbLoader.get(WatchActivity.this)
                                            .load(posterView,
                                                    deArrowThumbUrl,
                                                    Ui.dp(WatchActivity
                                                            .this, 640));
                                }
                            }
                        }
                    });
        }
        if (CommunityApi.enabled(this, CommunityApi.KEY_RYD)) {
            CommunityApi.fetchCounts(id,
                    new CommunityApi.Callback<CommunityApi.Counts>() {
                        @Override
                        public void onResult(CommunityApi.Counts counts) {
                            if (id.equals(videoId) && counts != null) {
                                dislikeCounts = counts;
                                refreshEngagementChips();
                                applyMetaToViews();
                            }
                        }
                    });
        }
    }

    /**
     * Player Settings sheet (main-app reference concept): ALL player
     * options in sections with icon rows, current value + chevron,
     * toggles for Loop / Auto-play Next. Gear opens it in portrait
     * and fullscreen; rows are D-pad focusable on TV.
     */
    private void showPlayerSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 16);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Player Settings", 19, Ui.TEXT, true));
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        // Height fits the screen: fullscreen landscape is only
        // ~360dp tall, a fixed 440dp sheet was cut off at the
        // bottom. Title stays pinned, rows scroll inside.
        int screenHeightDp = (int) (getResources().getDisplayMetrics()
                .heightPixels
                / getResources().getDisplayMetrics().density);
        int scrollHeightDp = Math.max(160,
                Math.min(tv ? 460 : 440, screenHeightDp - 96));
        box.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, scrollHeightDp)));
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        String[] resizeNames = {"Fit", "Zoom to fill", "2x", "Stretch"};
        boolean autoplay = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean("autoplay_next", true);
        if (tv) {
            addSettingsSection(list, "This video");
            addSettingsRow(list, dialog, IconButton.ACCOUNT,
                    "Channel: " + channel, "",
                    new Runnable() {
                        @Override public void run() {
                            openChannel(channelId, channel, channelAvatar);
                        }
                    });
            addSettingsRow(list, dialog, IconButton.LIKE,
                    likeState == 1 ? "Liked" : "Like", "",
                    new Runnable() {
                        @Override public void run() { toggleLike(); }
                    });
            addSettingsRow(list, dialog, IconButton.DISLIKE,
                    likeState == -1 ? "Disliked" : "Dislike", "",
                    new Runnable() {
                        @Override public void run() { toggleDislike(); }
                    });
            addSettingsRow(list, dialog, IconButton.BELL,
                    subscribed ? "Subscribed" : "Subscribe", "",
                    new Runnable() {
                        @Override public void run() { toggleSubscribe(); }
                    });
            addSettingsRow(list, dialog, IconButton.UP_NEXT,
                    "Up Next", "",
                    new Runnable() {
                        @Override public void run() {
                            toggleUpNextPanel(true);
                        }
                    });
            addSettingsRow(list, dialog, IconButton.SAVE,
                    "Save", "",
                    new Runnable() {
                        @Override public void run() {
                            showSavePicker();
                        }
                    });
            addSettingsRow(list, dialog, IconButton.SHARE,
                    "Share", "",
                    new Runnable() {
                        @Override public void run() { shareVideo(); }
                    });
        }
        addSettingsSection(list, "Video");
        addSettingsRow(list, dialog, IconButton.QUALITY, "Quality",
                overlayView == null ? ""
                        : overlayView.qualityLabel(),
                new Runnable() {
                    @Override public void run() { showQualityDialog(); }
                });
        addSettingsRow(list, dialog, IconButton.RESIZE, "Resize",
                resizeNames[Math.min(resizeMode, 3)], new Runnable() {
                    @Override public void run() { cycleResize(); }
                });
        if (!tv) {
            // No PiP on TV: the row was a dead button there.
            addSettingsRow(list, dialog, IconButton.PIP,
                    "Picture in picture", "", new Runnable() {
                        @Override public void run() { enterPip(); }
                    });
        }
        addSettingsRow(list, dialog, IconButton.CAST, "Cast", "",
                new Runnable() {
                    @Override public void run() { showCastPicker(); }
                });
        addSettingsSection(list, "Playback");
        addSettingsRow(list, dialog, IconButton.SPEED, "Playback Speed",
                player == null ? "" : String.format(java.util.Locale.US,
                        "%.2fx", player.getPlaybackParameters().speed)
                        .replace(".00x", "x").replace("0x", "x"),
                new Runnable() {
                    @Override public void run() { showSpeedDialog(); }
                });
        final LinearLayout[] loopRow = new LinearLayout[1];
        final LinearLayout[] repeatRow = new LinearLayout[1];
        loopRow[0] = addSettingsToggle(list, IconButton.LOOP,
                "Loop video", PlaybackService.loopOne,
                new Runnable() {
                    @Override public void run() {
                        PlaybackService.loopOne =
                                !PlaybackService.loopOne;
                        PlaybackService.repeatMode =
                                PlaybackService.loopOne
                                        ? QueueStore.REPEAT_ONE
                                        : QueueStore.REPEAT_OFF;
                        QueueStore.setRepeatMode(WatchActivity.this,
                                PlaybackService.repeatMode);
                        if (repeatRow[0] != null) {
                            setSettingsRowValue(repeatRow[0],
                                    repeatLabel());
                        }
                    }
                });
        repeatRow[0] = addSettingsRow(list, dialog, IconButton.LOOP,
                "Repeat", repeatLabel(),
                new Runnable() {
                    @Override public void run() {
                        int next = (PlaybackService.repeatMode + 1) % 3;
                        PlaybackService.repeatMode = next;
                        PlaybackService.loopOne =
                                next == QueueStore.REPEAT_ONE;
                        QueueStore.setRepeatMode(WatchActivity.this,
                                next);
                        if (loopRow[0] != null) {
                            syncSettingsToggle(loopRow[0],
                                    PlaybackService.loopOne);
                        }
                        if (repeatRow[0] != null) {
                            setSettingsRowValue(repeatRow[0],
                                    repeatLabel());
                        }
                        Ui.safeToast(WatchActivity.this,
                                "Repeat " + (next == QueueStore
                                        .REPEAT_ALL ? "all"
                                        : next == QueueStore
                                                .REPEAT_ONE
                                                ? "one" : "off"),
                                Toast.LENGTH_SHORT);
                    }
                });
        addSettingsToggle(list, IconButton.QUEUE, "Shuffle next",
                PlaybackService.shuffleMode, new Runnable() {
                    @Override public void run() {
                        PlaybackService.shuffleMode =
                                !PlaybackService.shuffleMode;
                        QueueStore.setShuffleMode(WatchActivity.this,
                                PlaybackService.shuffleMode);
                    }
                });
        addSettingsToggle(list, IconButton.UP_NEXT, "Auto-play Next",
                autoplay, new Runnable() {
                    @Override public void run() {
                        boolean now = getSharedPreferences(PREFS,
                                MODE_PRIVATE)
                                .getBoolean("autoplay_next", true);
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                .putBoolean("autoplay_next", !now).apply();
                    }
                });
        addSettingsRow(list, dialog, IconButton.SLEEP, "Sleep timer",
                PlaybackService.sleepAtMs == -1 ? "End of video"
                        : PlaybackService.sleepAtMs > 0
                                ? Math.max(1, (PlaybackService
                                        .sleepAtMs
                                        - System.currentTimeMillis())
                                        / 60000) + " min"
                                : "Off",
                new Runnable() {
                    @Override public void run() { showSleepTimer(); }
                });
        addSettingsRow(list, dialog, IconButton.QUEUE, "Queue", "",
                new Runnable() {
                    @Override public void run() { showQueuePanel(); }
                });
        addSettingsSection(list, "Audio & subtitles");
        addSettingsRow(list, dialog, IconButton.SUBTITLES,
                "Subtitles / CC",
                captionLanguage == null ? "Off"
                        : captionLanguageLabel(),
                new Runnable() {
                    @Override public void run() { showSubtitleDialog(); }
                });
        addSettingsRow(list, dialog, IconButton.AUDIO, "Audio track",
                chosenAudioTrackId == null ? "Original" : "Selected",
                new Runnable() {
                    @Override public void run() { showAudioDialog(); }
                });
        addSettingsRow(list, dialog, IconButton.EQUALIZER, "Equalizer",
                eqEnabledState() ? "On" : "Off",
                new Runnable() {
                    @Override public void run() { showEqualizer(); }
                });
        addSettingsSection(list, "More");
        addSettingsRow(list, dialog, IconButton.DOWNLOAD, "Download", "",
                new Runnable() {
                    @Override public void run() { showDownloadPicker(); }
                });
        addSettingsRow(list, dialog, IconButton.CLIP, "Clip", "",
                new Runnable() {
                    @Override public void run() { showClipPicker(); }
                });
        addSettingsRow(list, dialog, IconButton.DESCRIPTION, "Description",
                "", new Runnable() {
                    @Override public void run() { toggleDescription(); }
                });
        addSettingsRow(list, dialog, IconButton.TRANSCRIPT, "Transcript",
                "", new Runnable() {
                    @Override public void run() { showTranscript(); }
                });
        addSettingsRow(list, dialog, IconButton.CHAPTERS, "Chapters", "",
                new Runnable() {
                    @Override public void run() { showChapters(); }
                });
        addSettingsRow(list, dialog, IconButton.COMMENTS, "Comments", "",
                new Runnable() {
                    @Override public void run() { toggleComments(true); }
                });
        addSettingsRow(list, dialog, IconButton.INFO,
                "Save diagnostics", "", new Runnable() {
                    @Override public void run() { saveDiagnostics(); }
                });
        if (liveMode) {
            // Live chat exists only on a live stream; a dead row on
            // every ordinary video helped nobody.
            addSettingsRow(list, dialog, IconButton.LIVE,
                    "Live chat", "", new Runnable() {
                        @Override public void run() {
                            showLiveChat();
                        }
                    });
        }
        trackDialog(dialog);
        Ui.safeShow(this, dialog);
        // Sheet fits content: no wide empty slab in fullscreen.
        Ui.capDialogWidth(this, dialog,
                (tv || fullscreen) ? 380 : 340);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        // Open with focus on the first row so the ring is visible.
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child.isFocusable()) {
                child.requestFocus();
                break;
            }
        }
    }

    private void addSettingsSection(LinearLayout list, String title) {
        TextView header = Ui.text(this, title, 13, Ui.ACCENT, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(Ui.dp(this, 4), Ui.dp(this, 16), 0,
                Ui.dp(this, 4));
        list.addView(header, params);
    }

    private String repeatLabel() {
        return PlaybackService.repeatMode == QueueStore.REPEAT_ALL
                ? "All"
                : PlaybackService.repeatMode == QueueStore.REPEAT_ONE
                        ? "One" : "Off";
    }

    private String captionLanguageLabel() {
        String name = io.github.shivytyahoo.youglidetube.lite.core
                .Settings.subtitleName(captionLanguage);
        if (name.equals(captionLanguage)
                && captionLanguage.contains("-")) {
            // "en-US" remembered, list knows "en": show the name.
            name = io.github.shivytyahoo.youglidetube.lite.core
                    .Settings.subtitleName(captionLanguage
                            .substring(0,
                                    captionLanguage.indexOf('-')));
        }
        return name;
    }

    private LinearLayout addSettingsRow(LinearLayout list,
                                final AlertDialog dialog, int icon,
                                String label, String value,
                                final Runnable action) {
        LinearLayout row = settingsRowBase(icon, label);
        if (!value.isEmpty()) {
            TextView valueView = Ui.text(this, value, 14,
                    Ui.TEXT_SECONDARY, false);
            row.setTag(valueView);
            row.addView(valueView);
        }
        TextView chevron = Ui.text(this, "\u203a", 20,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams chevronParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        chevronParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        row.addView(chevron, chevronParams);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                action.run();
            }
        });
        list.addView(row);
        return row;
    }

    private void setSettingsRowValue(LinearLayout row, String value) {
        if (row.getTag() instanceof TextView) {
            ((TextView) row.getTag()).setText(value);
        }
    }

    private LinearLayout addSettingsToggle(LinearLayout list, int icon,
                                   String label, boolean initial,
                                   final Runnable action) {
        LinearLayout row = settingsRowBase(icon, label);
        final TextView pill = Ui.text(this, initial ? "On" : "Off", 13,
                initial ? Color.WHITE : Ui.TEXT_SECONDARY, true);
        pill.setBackground(Ui.rounded(this,
                initial ? Ui.ACCENT : Ui.SURFACE_LIGHT, 999));
        pill.setPadding(Ui.dp(this, 14), Ui.dp(this, 5),
                Ui.dp(this, 14), Ui.dp(this, 5));
        final boolean[] state = {initial};
        row.addView(pill);
        row.setTag(new Object[]{state, pill});
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                state[0] = !state[0];
                action.run();
                paintSettingsToggle(pill, state[0]);
            }
        });
        list.addView(row);
        return row;
    }

    private void paintSettingsToggle(TextView pill, boolean on) {
        pill.setText(on ? "On" : "Off");
        pill.setTextColor(on ? Color.WHITE : Ui.TEXT_SECONDARY);
        pill.setBackground(Ui.rounded(this,
                on ? Ui.ACCENT : Ui.SURFACE_LIGHT, 999));
    }

    /** External state change (Repeat row) repaints the toggle. */
    private void syncSettingsToggle(LinearLayout row, boolean on) {
        if (row.getTag() instanceof Object[]) {
            Object[] tag = (Object[]) row.getTag();
            ((boolean[]) tag[0])[0] = on;
            paintSettingsToggle((TextView) tag[1], on);
        }
    }

    private LinearLayout settingsRowBase(int icon, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 14));
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        row.setClickable(true);
        row.setFocusable(true);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(this, 6), 0, 0);
        row.setLayoutParams(rowParams);
        IconButton glyph = new IconButton(this, icon, label);
        glyph.setFlat(true);
        glyph.setTint(Ui.TEXT);
        glyph.setGlyphFraction(0.58f);
        glyph.setFocusable(false);
        row.addView(glyph, new LinearLayout.LayoutParams(
                Ui.dp(this, 30), Ui.dp(this, 30)));
        TextView labelView = Ui.text(this, label, 15, Ui.TEXT, false);
        LinearLayout.LayoutParams labelParams =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        row.addView(labelView, labelParams);
        return row;
    }

    private void showQueuePanel() {
        final java.util.List<VideoItem> queue = QueueStore.list(this);
        final List<String> labels = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();
        if (queue.isEmpty()) {
            labels.add("Queue is empty. Long-press a video to add it.");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    Ui.safeToast(WatchActivity.this,
                            "Queue is empty. Long-press a video "
                                    + "to add it.",
                            Toast.LENGTH_SHORT);
                }
            });
        }
        for (int i = 0; i < queue.size(); i++) {
            final int index = i;
            final VideoItem item = queue.get(i);
            labels.add((i + 1) + ". " + item.title);
            actions.add(new Runnable() {
                @Override
                public void run() {
                    showQueueItemMenu(item, index);
                }
            });
        }
        labels.add("Shuffle queue order");
        actions.add(new Runnable() {
            @Override
            public void run() {
                QueueStore.shuffle(WatchActivity.this);
                Ui.safeToast(WatchActivity.this, "Queue shuffled", android.widget.Toast.LENGTH_SHORT);
                showQueuePanel();
            }
        });
        labels.add("Shuffle next: "
                + (PlaybackService.shuffleMode ? "On" : "Off"));
        actions.add(new Runnable() {
            @Override
            public void run() {
                PlaybackService.shuffleMode =
                        !PlaybackService.shuffleMode;
                QueueStore.setShuffleMode(WatchActivity.this,
                        PlaybackService.shuffleMode);
                showQueuePanel();
            }
        });
        labels.add("Repeat: "
                + (PlaybackService.repeatMode == QueueStore.REPEAT_ALL
                        ? "All"
                        : PlaybackService.repeatMode
                                == QueueStore.REPEAT_ONE
                                ? "One" : "Off"));
        actions.add(new Runnable() {
            @Override
            public void run() {
                int next = (PlaybackService.repeatMode + 1) % 3;
                PlaybackService.repeatMode = next;
                PlaybackService.loopOne =
                        next == QueueStore.REPEAT_ONE;
                QueueStore.setRepeatMode(WatchActivity.this, next);
                showQueuePanel();
            }
        });
        labels.add("Clear queue");
        actions.add(new Runnable() {
            @Override
            public void run() {
                QueueStore.clear(WatchActivity.this);
                Ui.safeToast(WatchActivity.this, "Queue cleared", android.widget.Toast.LENGTH_SHORT);
            }
        });
        showListDialog("Play queue (" + queue.size() + ")", labels, 0,
                new ListChoice() {
                    @Override
                    public void onChosen(int index) {
                        Runnable action = actions.get(index);
                        if (action != null) {
                            action.run();
                        }
                    }
                });
    }

    /** Per-item queue actions: play, reorder, remove, channel. */
    private void showQueueItemMenu(final VideoItem item,
                                   final int index) {
        final List<String> labels = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();
        labels.add("Play now");
        actions.add(new Runnable() {
            @Override
            public void run() {
                QueueStore.remove(WatchActivity.this, item.id);
                openVideo(item);
            }
        });
        if (index > 0) {
            labels.add("Move up");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    QueueStore.move(WatchActivity.this, index,
                            index - 1);
                    showQueuePanel();
                }
            });
        }
        if (index < QueueStore.size(this) - 1) {
            labels.add("Move down");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    QueueStore.move(WatchActivity.this, index,
                            index + 1);
                    showQueuePanel();
                }
            });
        }
        labels.add("Remove from queue");
        actions.add(new Runnable() {
            @Override
            public void run() {
                QueueStore.remove(WatchActivity.this, item.id);
                Ui.safeToast(WatchActivity.this,
                        "Removed from queue", Toast.LENGTH_SHORT);
                showQueuePanel();
            }
        });
        if (item.channelId != null && !item.channelId.isEmpty()) {
            labels.add("Open channel");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    openChannel(item.channelId, item.channel,
                            item.channelAvatarUrl);
                }
            });
        }
        showListDialog(item.title, labels, 0, new ListChoice() {
            @Override
            public void onChosen(int chosen) {
                actions.get(chosen).run();
            }
        });
    }

    /** Long-press menu for an Up Next row. */
    private void showVideoMenu(final VideoItem item) {
        final List<String> labels = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();
        labels.add("Play now");
        actions.add(new Runnable() {
            @Override
            public void run() {
                openVideo(item);
            }
        });
        labels.add("Play next");
        actions.add(new Runnable() {
            @Override
            public void run() {
                QueueStore.playNext(WatchActivity.this, item);
                Ui.safeToast(WatchActivity.this,
                        "Playing next", Toast.LENGTH_SHORT);
            }
        });
        labels.add("Add to queue");
        actions.add(new Runnable() {
            @Override
            public void run() {
                QueueStore.add(WatchActivity.this, item);
                Ui.safeToast(WatchActivity.this,
                        "Added to queue", Toast.LENGTH_SHORT);
            }
        });
        if (item.channelId != null && !item.channelId.isEmpty()) {
            labels.add("Open channel");
            actions.add(new Runnable() {
                @Override
                public void run() {
                    openChannel(item.channelId, item.channel,
                            item.channelAvatarUrl);
                }
            });
        }
        showListDialog(item.title, labels, 0, new ListChoice() {
            @Override
            public void onChosen(int chosen) {
                actions.get(chosen).run();
            }
        });
    }

    private VideoItem currentItem() {
        VideoItem item = new VideoItem(videoId, title, channel, "", "");
        item.channelId = channelId == null ? "" : channelId;
        item.channelAvatarUrl = channelAvatar == null ? "" : channelAvatar;
        return item;
    }

    /** Save to Watch Later / local playlists / account playlists. */
    private void showSavePicker() {
        final VideoItem item = currentItem();
        final java.util.List<String> labels = new ArrayList<String>();
        final java.util.List<Runnable> actions = new ArrayList<Runnable>();
        boolean inWatchLater = LibraryStore.isInWatchLater(this, videoId);
        labels.add((inWatchLater ? "Remove from Watch Later" : "Watch Later"));
        actions.add(new Runnable() {
            @Override
            public void run() {
                boolean saved = LibraryStore.toggleWatchLater(
                        WatchActivity.this, item);
                Ui.safeToast(WatchActivity.this, saved ? "Saved to Watch Later"
                                : "Removed from Watch Later", android.widget.Toast.LENGTH_SHORT);
                if (saved && io.github.shivytyahoo.youglidetube.lite.core.Auth
                        .get(WatchActivity.this).signedIn()) {
                    LibraryStore.addToServerPlaylist(WatchActivity.this,
                            LibraryStore.SERVER_WATCH_LATER, item.id,
                            new LibraryStore.Callback<Boolean>() {
                                @Override
                                public void onResult(Boolean result) {
                                if (isFinishing() || isDestroyed()) { return; }
                                }

                                @Override
                                public void onError(String message) {
                                    Ui.safeToast(WatchActivity.this, "Saved on this device. Account sync: "
                                                    + message, android.widget.Toast.LENGTH_LONG);
                                }
                            });
                }
            }
        });
        for (final LibraryStore.Playlist playlist
                : LibraryStore.userPlaylists(this)) {
            boolean contains = LibraryStore.contains(this, playlist.id, videoId);
            labels.add((contains ? "Remove from " : "Add to ") + playlist.name);
            actions.add(new Runnable() {
                @Override
                public void run() {
                    if (LibraryStore.contains(WatchActivity.this, playlist.id,
                            item.id)) {
                        LibraryStore.removeVideo(WatchActivity.this,
                                playlist.id, item.id);
                        Ui.safeToast(WatchActivity.this, "Removed from " + playlist.name, android.widget.Toast.LENGTH_SHORT);
                    } else {
                        LibraryStore.addVideo(WatchActivity.this,
                                playlist.id, item);
                        Ui.safeToast(WatchActivity.this, "Saved to " + playlist.name, android.widget.Toast.LENGTH_SHORT);
                    }
                }
            });
        }
        labels.add("New playlist");
        actions.add(new Runnable() {
            @Override
            public void run() {
                showNewPlaylistDialog(item);
            }
        });
        showListDialog("Save to playlist", labels, 0, new ListChoice() {
            @Override
            public void onChosen(int index) {
                actions.get(index).run();
            }
        });
    }

    private void showNewPlaylistDialog(final VideoItem item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "New playlist", 20, Ui.TEXT, true));
        final android.widget.EditText field = new android.widget.EditText(this);
        field.setHint("Playlist name");
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setSingleLine(true);
        field.setBackground(Ui.rounded(this, Ui.SURFACE, 8));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 420 : 300),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        box.addView(field, fieldParams);
        Button create = Ui.button(this, "Create and save");
        box.addView(create);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        create.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String name = field.getText().toString().trim();
                if (name.isEmpty()) {
                    return;
                }
                LibraryStore.Playlist playlist =
                        LibraryStore.createPlaylist(WatchActivity.this, name);
                if (playlist != null) {
                    LibraryStore.addVideo(WatchActivity.this, playlist.id, item);
                    Ui.safeToast(WatchActivity.this, "Saved to " + name, android.widget.Toast.LENGTH_SHORT);
                }
                Ui.safeDismiss(dialog);
            }
        });
        trackDialog(dialog);
        Ui.safeShow(WatchActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        field.requestFocus();
    }

    // ------------------------------------------------------- live chat/clip

    private String chatContinuation;
    private boolean chatOpen;
    private final java.util.Set<String> chatSeenIds =
            new java.util.HashSet<String>();
    private final java.util.List<String> chatRows =
            new java.util.ArrayList<String>();
    private ArrayAdapter<String> chatAdapter;

    private int chatGeneration;
    private ListView chatListView;

    private void showLiveChat() {
        if (!liveMode) {
            showMessageDialog("Live chat",
                    "Live chat is available while this stream is live.");
            return;
        }
        final String requestedId = videoId;
        final int generation = ++chatGeneration;
        chatRows.clear();
        chatSeenIds.clear();
        chatContinuation = null;
        chatOpen = true;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 16);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Live chat", 20, Ui.TEXT, true));
        final ListView list = new ListView(this);
        chatListView = list;
        list.setSelector(Ui.focusRing(this));
        list.setDrawSelectorOnTop(true);
        list.setTranscriptMode(ListView.TRANSCRIPT_MODE_NORMAL);
        chatAdapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, chatRows) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(Ui.TEXT);
                view.setTextSize(14);
                view.setPadding(Ui.dp(WatchActivity.this, 8),
                        Ui.dp(WatchActivity.this, 6),
                        Ui.dp(WatchActivity.this, 8),
                        Ui.dp(WatchActivity.this, 6));
                return view;
            }
        };
        list.setAdapter(chatAdapter);
        int chatScreenHeightDp = (int) (getResources()
                .getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density);
        box.addView(list, new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 340),
                Ui.dp(this, Math.max(160,
                        Math.min(tv ? 380 : 340,
                                chatScreenHeightDp - 200)))));
        // Composer: send through LiveChatApi (web sign-in; the API
        // states plainly when the session cannot send).
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        final android.widget.EditText field =
                new android.widget.EditText(this);
        field.setHint("Chat...");
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setSingleLine(true);
        field.setBackground(Ui.rounded(this, Ui.SURFACE, 14));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams fieldParams =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fieldParams.setMargins(0, Ui.dp(this, 10), Ui.dp(this, 8), 0);
        composer.addView(field, fieldParams);
        final Button send = Ui.button(this, "Send");
        LinearLayout.LayoutParams sendParams = wrap();
        sendParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        composer.addView(send, sendParams);
        box.addView(composer);
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String text = field.getText().toString().trim();
                if (text.isEmpty()
                        || !requestedId.equals(videoId)) {
                    return;
                }
                send.setEnabled(false);
                LiveChatApi.send(WatchActivity.this, requestedId,
                        channelId, text,
                        new InnerTube.Callback<Boolean>() {
                            @Override
                            public void onResult(Boolean ok) {
                                send.setEnabled(true);
                                if (!requestedId.equals(videoId)
                                        || generation
                                                != chatGeneration) {
                                    return;
                                }
                                field.setText("");
                                Ui.safeToast(WatchActivity.this,
                                        "Message sent",
                                        Toast.LENGTH_SHORT);
                            }

                            @Override
                            public void onError(String message) {
                                send.setEnabled(true);
                                if (!requestedId.equals(videoId)) {
                                    return;
                                }
                                Ui.safeToast(WatchActivity.this,
                                        message, Toast.LENGTH_LONG);
                            }
                        });
            }
        });
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(close, closeParams);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        trackDialog(dialog, new Runnable() {
            @Override
            public void run() {
                if (generation == chatGeneration) {
                    chatOpen = false;
                }
            }
        });
        Ui.safeShow(WatchActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        list.requestFocus();
        chatRows.add("Connecting to live chat...");
        chatAdapter.notifyDataSetChanged();
        LiveChatApi.seed(this, videoId, new InnerTube.Callback<LiveChatApi.Page>() {
            @Override
            public void onResult(LiveChatApi.Page page) {
                if (isFinishing() || isDestroyed()
                        || !requestedId.equals(videoId)
                        || generation != chatGeneration
                        || !chatOpen) { return; }
                chatContinuation = page.continuation;
                chatRows.clear();
                chatAdapter.notifyDataSetChanged();
                pollLiveChat(page.isReplay, requestedId, generation);
            }

            @Override
            public void onError(String message) {
                if (!requestedId.equals(videoId)
                        || generation != chatGeneration) { return; }
                chatRows.clear();
                chatRows.add(message);
                chatAdapter.notifyDataSetChanged();
            }
        });
    }

    private void pollLiveChat(final boolean replay,
                              final String requestedId,
                              final int generation) {
        if (!chatOpen || chatContinuation == null
                || generation != chatGeneration
                || !requestedId.equals(videoId)) {
            return;
        }
        long offset = replay && player != null ? player.getCurrentPosition() : -1;
        LiveChatApi.poll(this, chatContinuation, offset,
                new InnerTube.Callback<LiveChatApi.Page>() {
                    @Override
                    public void onResult(LiveChatApi.Page page) {
                        if (isFinishing() || isDestroyed()
                                || !chatOpen
                                || generation != chatGeneration
                                || !requestedId.equals(videoId)) {
                            return;
                        }
                        chatContinuation = page.continuation;
                        // Autoscroll only when the reader is already
                        // at (or near) the bottom; never yank the
                        // list away while they read history.
                        boolean atBottom = chatListView == null
                                || chatListView.getLastVisiblePosition()
                                        >= chatRows.size() - 3;
                        for (LiveChatApi.Message message : page.messages) {
                            if (message.id == null
                                    || message.id.isEmpty()
                                    || chatSeenIds.add(message.id)) {
                                String row = message.author + ": " + message.text;
                                if (message.amountText != null
                                        && !message.amountText.isEmpty()) {
                                    row = message.amountText + "  " + row;
                                }
                                chatRows.add(row);
                            }
                        }
                        while (chatRows.size() > 200) {
                            chatRows.remove(0);
                        }
                        chatAdapter.notifyDataSetChanged();
                        if (atBottom && chatListView != null
                                && !chatRows.isEmpty()) {
                            chatListView.setSelection(
                                    chatRows.size() - 1);
                        }
                        if (chatContinuation != null) {
                            handler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    pollLiveChat(replay, requestedId,
                                            generation);
                                }
                            }, page.clampedTimeoutMs());
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (chatOpen && generation == chatGeneration
                                && requestedId.equals(videoId)) {
                            handler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    pollLiveChat(replay, requestedId,
                                            generation);
                                }
                            }, 10000);
                        }
                    }
                });
    }

    private void showClipPicker() {
        if (lastResult == null) {
            Ui.safeToast(WatchActivity.this, "Video is still loading", android.widget.Toast.LENGTH_SHORT);
            return;
        }
        final String requestedId = videoId;
        final java.util.List<StreamFormat> ladder =
                Downloader.downloadLadder(lastResult);
        final StreamFormat audio = chosenDownloadAudio(lastResult);
        if (ladder.isEmpty() || !DownloadsStore.canClip(ladder.get(0), audio)) {
            showMessageDialog("Clip",
                    "Clip download needs an MP4 video with AAC audio, "
                            + "which this video does not offer.");
            return;
        }
        final long startMs = player == null ? 0 : player.getCurrentPosition();
        List<String> labels = new ArrayList<String>();
        labels.add("30 seconds from " + Ui.formatTime(startMs));
        labels.add("1 minute from " + Ui.formatTime(startMs));
        labels.add("5 minutes from " + Ui.formatTime(startMs));
        final long[] lengths = {30000, 60000, 300000};
        showListDialog("Download clip", labels, 0, new ListChoice() {
            @Override
            public void onChosen(final int index) {
                if (!requestedId.equals(videoId)) {
                    return;
                }
                // Quality step: every clip-capable rung, not just
                // the top one.
                final java.util.List<StreamFormat> choices =
                        new ArrayList<StreamFormat>();
                List<String> qualityLabels = new ArrayList<String>();
                for (StreamFormat f : ladder) {
                    if (DownloadsStore.canClip(f, audio)) {
                        choices.add(f);
                        qualityLabels.add(Downloader.qualityLabel(f));
                    }
                }
                if (choices.isEmpty()) {
                    return;
                }
                showListDialog("Clip quality", qualityLabels, 0,
                        new ListChoice() {
                            @Override
                            public void onChosen(int qualityIndex) {
                                if (!requestedId.equals(videoId)) {
                                    return;
                                }
                                startClipDownload(requestedId,
                                        choices.get(qualityIndex),
                                        audio, startMs,
                                        startMs + lengths[index]);
                            }
                        });
            }
        });
    }

    private void startClipDownload(final String requestedId,
                                   StreamFormat video,
                                   StreamFormat audio,
                                   long startMs, long endMs) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        final TextView heading = Ui.text(this, "Downloading clip",
                20, Ui.TEXT, true);
        box.addView(heading);
        final TextView percentView = Ui.text(this, "0%", 34,
                Ui.TEXT, true);
        LinearLayout.LayoutParams percentParams = wrap();
        percentParams.setMargins(0, Ui.dp(this, 10), 0,
                Ui.dp(this, 6));
        box.addView(percentView, percentParams);
        final ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(bar, new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 320),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView statusView = Ui.text(this, "", 14,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.setMargins(0, Ui.dp(this, 10), 0,
                Ui.dp(this, 16));
        box.addView(statusView, statusParams);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        final Button cancel = Ui.button(this, "Cancel");
        buttons.addView(cancel);
        final Button close = Ui.button(this, "Close");
        addSpaced(buttons, close);
        box.addView(buttons);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        dialog.setCancelable(false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                DownloadsStore.cancelClip();
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        boolean started = DownloadsStore.startClip(this,
                requestedId, title, video, audio, startMs, endMs,
                new DownloadsStore.ClipListener() {
                    @Override
                    public void onProgress(final int percent,
                                           final String status) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!dialog.isShowing()
                                        || !requestedId
                                                .equals(videoId)) {
                                    return;
                                }
                                percentView.setText(percent + "%");
                                bar.setProgress(percent);
                                statusView.setText(status);
                            }
                        });
                    }

                    @Override
                    public void onDone(final boolean success,
                                       final String message,
                                       long actualStartMs,
                                       long actualEndMs) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!requestedId.equals(videoId)) {
                                    Ui.safeDismiss(dialog);
                                    return;
                                }
                                heading.setText(success
                                        ? "Clip downloaded"
                                        : "Clip failed");
                                percentView.setText(success
                                        ? "100%" : "");
                                bar.setProgress(success ? 100
                                        : DownloadsStore
                                                .clipPercent());
                                statusView.setText(message);
                                cancel.setVisibility(View.GONE);
                                close.requestFocus();
                            }
                        });
                    }
                });
        if (!started) {
            Ui.safeToast(this, "Another download is already running.",
                    Toast.LENGTH_LONG);
            return;
        }
        trackDialog(dialog);
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
        }
        cancel.requestFocus();
    }

    private void showCastPicker() {
        Ui.safeToast(WatchActivity.this, "Searching for TVs on this Wi-Fi...", android.widget.Toast.LENGTH_SHORT);
        io.github.shivytyahoo.youglidetube.lite.core.CastDlna.discover(
                this, 4000,
                new io.github.shivytyahoo.youglidetube.lite.core.CastDlna.Callback<java.util.List<io.github.shivytyahoo
                        .youglidetube.lite.core.CastDlna.Device>>() {
                    @Override
                    public void onResult(final java.util.List<io.github.shivytyahoo
                                                 .youglidetube.lite.core.CastDlna
                                                 .Device> devices) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (devices.isEmpty()) {
                            showMessageDialog("Cast",
                                    "No DLNA TVs found on this Wi-Fi network.");
                            return;
                        }
                        List<String> labels = new ArrayList<String>();
                        for (io.github.shivytyahoo.youglidetube.lite.core
                                .CastDlna.Device device : devices) {
                            labels.add(device.name);
                        }
                        showListDialog("Cast to", labels, 0, new ListChoice() {
                            @Override
                            public void onChosen(int index) {
                                castTo(devices.get(index));
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        showMessageDialog("Cast", message);
                    }
                });
    }

    private void castTo(io.github.shivytyahoo.youglidetube.lite.core
                                .CastDlna.Device device) {
        String streamUrl = null;
        if (lastResult != null && !lastResult.progressive.isEmpty()) {
            streamUrl = lastResult.progressive.get(0).url;
        }
        if (streamUrl == null || streamUrl.isEmpty()) {
            showMessageDialog("Cast",
                    "This video has no single-file stream to cast.");
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.CastDlna.play(
                device, streamUrl, title, "video/mp4",
                new io.github.shivytyahoo.youglidetube.lite.core.CastDlna.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        Ui.safeToast(WatchActivity.this, "Casting to TV", android.widget.Toast.LENGTH_SHORT);
                        if (player != null) {
                            player.pause();
                        }
                    }

                    @Override
                    public void onError(String message) {
                        showMessageDialog("Cast", message);
                    }
                });
    }

    private void showCommentComposer() {
        if (!io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this)
                .signedIn()) {
            Ui.safeToast(WatchActivity.this, "Sign in to comment.", android.widget.Toast.LENGTH_SHORT);
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Write a comment", 20, Ui.TEXT, true));
        io.github.shivytyahoo.youglidetube.lite.core.Auth auth =
                io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this);
        AvatarView avatar = new AvatarView(this);
        avatar.setInitial(auth.accountName());
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40));
        avatarParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(avatar, avatarParams);
        if (auth.avatarUrl() != null && !auth.avatarUrl().isEmpty()) {
            ThumbLoader.get(this).load(avatar, auth.avatarUrl(),
                    Ui.dp(this, 120));
        }
        final android.widget.EditText field = new android.widget.EditText(this);
        field.setHint("Add a comment");
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setBackground(Ui.rounded(this, Ui.SURFACE, 14));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 320),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        box.addView(field, fieldParams);
        Button post = Ui.buttonWithIcon(this, "Post", IconButton.PLUS);
        box.addView(post);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        post.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String text = field.getText().toString().trim();
                if (text.isEmpty()) {
                    return;
                }
                Ui.safeDismiss(dialog);
                postCommentText(text);
            }
        });
        trackDialog(dialog);
        Ui.safeShow(WatchActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        field.requestFocus();
    }

    // ------------------------------------------------------------ engagement

    // Local engagement state. The server exposes no initial
    // like/subscribe state in Models/EngagementApi (write-only), so
    // the on-device record is the source of truth for the initial
    // chips: Liked playlist for likes, these sets for dislikes and
    // subscriptions. Every toggle updates it optimistically and
    // rolls it back on failure, for the captured video/channel even
    // if the user has already switched away.
    private java.util.Set<String> localIdSet(String key) {
        return new java.util.HashSet<String>(
                getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getStringSet(key,
                                new java.util.HashSet<String>()));
    }

    private void setLocalId(String key, String id, boolean present) {
        if (id == null || id.isEmpty()) {
            return;
        }
        java.util.Set<String> set = localIdSet(key);
        if (present) {
            set.add(id);
        } else {
            set.remove(id);
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putStringSet(key, set).apply();
    }

    private void initEngagementState() {
        if (videoId != null && LibraryStore.isLiked(this, videoId)) {
            likeState = 1;
        } else if (videoId != null
                && localIdSet("disliked_video_ids").contains(videoId)) {
            likeState = -1;
        } else {
            likeState = 0;
        }
        subscribed = channelId != null && !channelId.isEmpty()
                && localIdSet("subscribed_channel_ids")
                        .contains(channelId);
    }

    /** Writes the local record for one like-state value. */
    private void storeLikeState(String id, VideoItem item, int state) {
        boolean liked = LibraryStore.isLiked(this, id);
        if (state == 1 && !liked) {
            LibraryStore.toggleLiked(this, item);
        } else if (state != 1 && liked) {
            LibraryStore.toggleLiked(this, item);
        }
        setLocalId("disliked_video_ids", id, state == -1);
    }

    private void toggleLike() {
        if (!io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this).signedIn()) {
            Ui.safeToast(WatchActivity.this, "Sign in to like videos.", android.widget.Toast.LENGTH_SHORT);
            return;
        }
        final String id = videoId;
        final VideoItem item = currentItem();
        final int before = likeState;
        final int after = before == 1 ? 0 : 1;
        likeState = after;
        adjustCountDeltas(before, after);
        refreshEngagementChips();
        storeLikeState(id, item, after);
        InnerTube.Callback<Boolean> cb = engagementCallback(id,
                new Runnable() {
                    @Override
                    public void run() {
                        storeLikeState(id, item, before);
                        if (id.equals(videoId)) {
                            likeState = before;
                            adjustCountDeltas(after, before);
                            refreshEngagementChips();
                        }
                    }
                });
        if (after == 1) {
            EngagementApi.like(this, id, cb);
        } else {
            EngagementApi.removeLike(this, id, cb);
        }
    }

    private void toggleDislike() {
        if (!io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this).signedIn()) {
            Ui.safeToast(WatchActivity.this, "Sign in to dislike videos.", android.widget.Toast.LENGTH_SHORT);
            return;
        }
        final String id = videoId;
        final VideoItem item = currentItem();
        final int before = likeState;
        final int after = before == -1 ? 0 : -1;
        likeState = after;
        adjustCountDeltas(before, after);
        refreshEngagementChips();
        storeLikeState(id, item, after);
        InnerTube.Callback<Boolean> cb = engagementCallback(id,
                new Runnable() {
                    @Override
                    public void run() {
                        storeLikeState(id, item, before);
                        if (id.equals(videoId)) {
                            likeState = before;
                            adjustCountDeltas(after, before);
                            refreshEngagementChips();
                        }
                    }
                });
        if (after == -1) {
            EngagementApi.dislike(this, id, cb);
        } else {
            EngagementApi.removeLike(this, id, cb);
        }
    }

    private void toggleSubscribe() {
        if (!io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this).signedIn()) {
            Ui.safeToast(WatchActivity.this, "Sign in to subscribe to channels.", android.widget.Toast.LENGTH_SHORT);
            return;
        }
        if (channelId == null || channelId.isEmpty()) {
            Ui.safeToast(WatchActivity.this, "Channel is still loading.", android.widget.Toast.LENGTH_SHORT);
            return;
        }
        final String id = channelId;
        final boolean before = subscribed;
        subscribed = !before;
        refreshEngagementChips();
        setLocalId("subscribed_channel_ids", id, subscribed);
        InnerTube.Callback<Boolean> cb = engagementCallback(videoId,
                new Runnable() {
                    @Override
                    public void run() {
                        setLocalId("subscribed_channel_ids", id,
                                before);
                        if (id.equals(channelId)) {
                            subscribed = before;
                            refreshEngagementChips();
                        }
                    }
                });
        if (subscribed) {
            EngagementApi.subscribe(this, id, cb);
        } else {
            EngagementApi.unsubscribe(this, id, cb);
        }
    }

    static long parseShortCount(String text) {
        try {
            String value = text.trim().replace(",", "");
            double multiplier = 1;
            if (value.endsWith("K")) {
                multiplier = 1000;
                value = value.substring(0, value.length() - 1);
            } else if (value.endsWith("M")) {
                multiplier = 1000000;
                value = value.substring(0, value.length() - 1);
            } else if (value.endsWith("B")) {
                multiplier = 1000000000;
                value = value.substring(0, value.length() - 1);
            }
            return Math.round(Double.parseDouble(value) * multiplier);
        } catch (Exception e) {
            return 0;
        }
    }

    private InnerTube.Callback<Boolean> engagementCallback(
            final String forVideoId, final Runnable rollback) {
        return new InnerTube.Callback<Boolean>() {
            @Override
            public void onResult(Boolean result) {
            }

            @Override
            public void onError(String message) {
                io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                        .log("Engagement failed, reverted: " + message);
                // Rollback always runs (it repairs the local store
                // for the captured video); the toast only shows when
                // the user is still looking at that video.
                rollback.run();
                if (forVideoId != null && forVideoId.equals(videoId)
                        && !isFinishing() && !isDestroyed()) {
                    Ui.safeToast(WatchActivity.this, message, android.widget.Toast.LENGTH_SHORT);
                }
            }
        };
    }

    /** Optimistic counters: switching moves both, revert undoes. */
    private void adjustCountDeltas(int before, int after) {
        if (before == 1) {
            likeDelta--;
        } else if (before == -1) {
            dislikeDelta--;
        }
        if (after == 1) {
            likeDelta++;
        } else if (after == -1) {
            dislikeDelta++;
        }
    }

    private void refreshEngagementChips() {
        if (likeButton != null) {
            String count;
            if (dislikeCounts != null && dislikeCounts.likes > 0) {
                count = " " + CommunityApi.formatCount(
                        Math.max(0, dislikeCounts.likes + likeDelta));
            } else if (meta != null && !meta.likeText.isEmpty()) {
                long base = parseShortCount(meta.likeText);
                count = " " + (base > 0
                        ? CommunityApi.formatCount(
                                Math.max(0, base + likeDelta))
                        : meta.likeText);
            } else {
                count = "";
            }
            likeButton.setText((likeState == 1 ? "Liked" : "Like") + count);
        }
        if (dislikeButton != null) {
            String count = dislikeCounts != null
                    && CommunityApi.enabled(this, CommunityApi.KEY_RYD)
                    ? " " + CommunityApi.formatCount(Math.max(0,
                            dislikeCounts.dislikes + dislikeDelta))
                    : "";
            dislikeButton.setText((likeState == -1 ? "Disliked" : "Dislike")
                    + count);
        }
        if (subscribeButton != null) {
            subscribeButton.setText(subscribed ? "Subscribed" : "Subscribe");
            // Reference pill: light accent fill + dark text to
            // subscribe; tonal once subscribed.
            subscribeButton.setBackground(Ui.rounded(this,
                    subscribed ? Ui.SURFACE_LIGHT : 0xFFFFC7D1, 999));
            subscribeButton.setTextColor(subscribed ? Ui.TEXT : 0xFF2B0A12);
        }
    }

    // ---------------------------------------------------------- watch extras

    /**
     * Main-app resize cycle: Fit -> Zoom to fill -> 2x (TV adds
     * Stretch). Each step sets the pinch transform explicitly so a
     * leftover pinch never compounds with the crop; the read-out
     * pill flashes the resulting scale.
     */
    private void cycleResize() {
        // Fit -> Zoom to fill -> Stretch -> 2x -> Fit...
        int[] sequence = {0, 1, 3, 2};
        int index = 0;
        for (int i = 0; i < sequence.length; i++) {
            if (sequence[i] == resizeMode) {
                index = i;
                break;
            }
        }
        // Capture the current surface box + transform so the mode
        // change can animate from it instead of jump-cutting.
        final int startWidth = surfaceView == null ? 0
                : surfaceView.getWidth();
        final int startHeight = surfaceView == null ? 0
                : surfaceView.getHeight();
        final float startScaleX = surfaceView == null ? 1f
                : surfaceView.getScaleX();
        final float startScaleY = surfaceView == null ? 1f
                : surfaceView.getScaleY();
        final float startTransX = surfaceView == null ? 0f
                : surfaceView.getTranslationX();
        final float startTransY = surfaceView == null ? 0f
                : surfaceView.getTranslationY();
        resizeMode = sequence[(index + 1) % sequence.length];
        zoomScale = resizeMode == 2 ? 2f : 1f;
        zoomOffsetX = 0f;
        zoomOffsetY = 0f;
        String[] names = {"Fit", "Zoom to fill", "2x", "Stretch"};
        showGesture(names[resizeMode]
                + (resizeMode == 2 ? "" : "  " + zoomLabel()));
        Ui.safeToast(WatchActivity.this, names[resizeMode],
                android.widget.Toast.LENGTH_SHORT);
        handler.removeCallbacks(hideGesture);
        handler.postDelayed(hideGesture, 900);
        animateResizeTransition(startWidth, startHeight,
                startScaleX, startScaleY, startTransX, startTransY);
    }

    /**
     * Smooth ~250ms transition between resize modes: the surface
     * box (layout size) and the pinch transform (scale/translation)
     * are interpolated together, and the overlay follows the
     * surface every frame. Falls back to an instant refit when
     * sizes are not known yet (or in PiP, which stays untouched).
     */
    private void animateResizeTransition(final int startWidth,
            final int startHeight, final float startScaleX,
            final float startScaleY, final float startTransX,
            final float startTransY) {
        final int generation = ++resizeGeneration;
        if (resizeAnimator != null) {
            resizeAnimator.cancel();
            resizeAnimator = null;
        }
        if (inPip || player == null || surfaceView == null
                || playerFrame == null || startWidth <= 0
                || startHeight <= 0 || playerFrame.getWidth() <= 0
                || playerFrame.getHeight() <= 0) {
            refitSurface();
            return;
        }
        VideoSize size = player.getVideoSize();
        if (size.width <= 0 || size.height <= 0) {
            refitSurface();
            return;
        }
        float aspect = size.width * size.pixelWidthHeightRatio
                / size.height;
        int[] target = surfaceSizeForMode(aspect,
                playerFrame.getWidth(), playerFrame.getHeight(),
                resizeMode);
        final int targetWidth = target[0];
        final int targetHeight = target[1];
        final float targetScale = zoomScale;
        final float targetTransX = zoomOffsetX;
        final float targetTransY = zoomOffsetY;
        android.animation.ValueAnimator animator =
                android.animation.ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(250);
        animator.setInterpolator(
                new android.view.animation.DecelerateInterpolator());
        resizeAnimator = animator;
        animator.addUpdateListener(
                new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        if (generation != resizeGeneration) {
                            return;
                        }
                        float f = (Float) a.getAnimatedValue();
                        int width = Math.round(startWidth
                                + (targetWidth - startWidth) * f);
                        int height = Math.round(startHeight
                                + (targetHeight - startHeight) * f);
                        FrameLayout.LayoutParams params =
                                new FrameLayout.LayoutParams(width, height);
                        params.gravity = Gravity.CENTER;
                        surfaceView.setLayoutParams(params);
                        overlaySurfaceWidth = width;
                        overlaySurfaceHeight = height;
                        layoutOverlayToSurface();
                        surfaceView.setScaleX(startScaleX
                                + (targetScale - startScaleX) * f);
                        surfaceView.setScaleY(startScaleY
                                + (targetScale - startScaleY) * f);
                        surfaceView.setTranslationX(startTransX
                                + (targetTransX - startTransX) * f);
                        surfaceView.setTranslationY(startTransY
                                + (targetTransY - startTransY) * f);
                    }
                });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (generation != resizeGeneration) {
                    return;
                }
                resizeAnimator = null;
                refitSurface();
            }
        });
        animator.start();
    }


    // ---- recovered helpers (comments panel, zoom, sleep, EQ) ----

    private int[] surfaceSizeForMode(float aspect, int frameWidth,
                                     int frameHeight, int mode) {
        if (mode == 3) {
            return new int[]{frameWidth, frameHeight};
        }
        float frameAspect = (float) frameWidth / frameHeight;
        int width;
        int height;
        if (mode == 1 || mode == 2) {
            // Zoom-fill / 2x: cover the frame, crop the overflow.
            if (aspect > frameAspect) {
                height = frameHeight;
                width = Math.round(frameHeight * aspect);
            } else {
                width = frameWidth;
                height = Math.round(frameWidth / aspect);
            }
            if (mode == 2) {
                width = Math.round(width * 1f);
                height = Math.round(height * 1f);
            }
        } else {
            if (aspect > frameAspect) {
                width = frameWidth;
                height = Math.round(frameWidth / aspect);
            } else {
                height = frameHeight;
                width = Math.round(frameHeight * aspect);
            }
        }
        return new int[]{Math.max(1, width), Math.max(1, height)};
    }

    private void applyZoomTransform() {
        if (surfaceView == null) {
            return;
        }
        if (playerFrame != null && surfaceView.getWidth() > 0) {
            zoomOffsetX = PlayerExtras.clampPanOffset(zoomOffsetX,
                    surfaceView.getWidth(), playerFrame.getWidth(),
                    zoomScale);
            zoomOffsetY = PlayerExtras.clampPanOffset(zoomOffsetY,
                    surfaceView.getHeight(), playerFrame.getHeight(),
                    zoomScale);
        }
        surfaceView.setScaleX(zoomScale);
        surfaceView.setScaleY(zoomScale);
        surfaceView.setTranslationX(zoomOffsetX);
        surfaceView.setTranslationY(zoomOffsetY);
    }

    private void resetZoom() {
        zoomScale = resizeMode == 2 ? 2f : 1f;
        zoomOffsetX = 0f;
        zoomOffsetY = 0f;
        applyZoomTransform();
    }

    private String zoomLabel() {
        return String.format(Locale.US, "%.1fx", zoomScale);
    }

    private LinearLayout buildCommentsPanel() {
        // Shorts-style translucent sheet (user liked that look):
        // semi-transparent dark background over the video/content,
        // rounded top corners, drag handle, X close, inline
        // composer at the bottom. TV stays more opaque for
        // readability from the couch, rounded on the left edge.
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(tv ? 0xF2161616 : 0xE6161616);
        float r = Ui.dp(this, 20);
        if (tv) {
            bg.setCornerRadii(new float[]{r, r, 0, 0, 0, 0, r, r});
        } else {
            bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        }
        panel.setBackground(bg);
        int pad = Ui.dp(this, 16);
        panel.setPadding(pad, Ui.dp(this, 10), pad, pad);
        panel.setClickable(true);
        panel.setFocusable(true);
        View handle = new View(this);
        handle.setBackground(Ui.rounded(this, Ui.BORDER, 999));
        LinearLayout.LayoutParams handleParams =
                new LinearLayout.LayoutParams(
                        Ui.dp(this, 40), Ui.dp(this, 4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.setMargins(0, 0, 0, Ui.dp(this, 10));
        panel.addView(handle, handleParams);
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
                toggleComments(false);
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 48 : 40), Ui.dp(this, tv ? 48 : 40)));
        panel.addView(header);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"Top", "Newest", "Oldest", "Timed"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button chip = Ui.button(this, labels[i]);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (index == 3) {
                        commentsTimedOnly = !commentsTimedOnly;
                        commentsAdapter.applyFilter(commentSort,
                                commentsTimedOnly);
                    } else {
                        commentSort = index;
                        // Invalidate any in-flight sort load: Top and
                        // Newest racing must land in tap order, not
                        // network order.
                        commentsGeneration++;
                        commentsLoading = false;
                        if (index < commentSortTokens.size()
                                && !commentSortTokens.get(index).isEmpty()) {
                            sortReplacePending = true;
                            loadComments(commentSortTokens.get(index));
                        } else {
                            sortReplacePending = false;
                            if (commentsSpinner != null) {
                                commentsSpinner.setVisibility(
                                        View.GONE);
                            }
                            if (commentsStatus != null
                                    && commentsAdapter.getCount()
                                            > 0) {
                                commentsStatus.setText("");
                            }
                            commentsAdapter.applyFilter(commentSort,
                                    commentsTimedOnly);
                        }
                    }
                    refreshCommentSortChips();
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
        panel.addView(chips);
        commentsStatus = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        panel.addView(commentsStatus);
        commentsSpinner = new ProgressBar(this);
        commentsSpinner.setVisibility(View.GONE);
        panel.addView(commentsSpinner);
        commentsRetry = Ui.button(this, "Retry");
        commentsRetry.setVisibility(View.GONE);
        commentsRetry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadComments(null);
            }
        });
        panel.addView(commentsRetry);
        commentsList = new ListView(this);
        commentsList.setAdapter(commentsAdapter);
        commentsList.setSelector(Ui.focusRing(this));
        commentsList.setDrawSelectorOnTop(true);
        commentsList.setDivider(Ui.color(Ui.SURFACE));
        commentsList.setDividerHeight(1);
        commentsList.setOnItemClickListener(
                new AdapterView.OnItemClickListener() {
                    @Override
                    public void onItemClick(AdapterView<?> parent,
                                            View view, int position,
                                            long id) {
                        if (position >= 0
                                && position < commentsAdapter
                                        .getCount()) {
                            showCommentMenu(commentsAdapter
                                    .getItem(position));
                        }
                    }
                });
        commentsList.setOnItemLongClickListener(
                new AdapterView.OnItemLongClickListener() {
                    @Override
                    public boolean onItemLongClick(
                            AdapterView<?> parent, View view,
                            int position, long id) {
                        if (position < 0
                                || position >= commentsAdapter
                                        .getCount()) {
                            return false;
                        }
                        showCommentMenu(commentsAdapter
                                .getItem(position));
                        return true;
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
                        if (!commentsLoading
                                && commentsContinuation != null
                                && !commentsContinuation.isEmpty()
                                && first + visible >= total - 4
                                && total > 0) {
                            String token = commentsContinuation;
                            commentsContinuation = null;
                            loadComments(token);
                        }
                    }
                });
        panel.addView(commentsList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // Inline composer like the Shorts sheet: avatar, field, Post.
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        AvatarView avatar = new AvatarView(this);
        io.github.shivytyahoo.youglidetube.lite.core.Auth auth =
                io.github.shivytyahoo.youglidetube.lite.core.Auth
                        .get(this);
        avatar.setInitial(auth.accountName());
        if (auth.avatarUrl() != null && !auth.avatarUrl().isEmpty()) {
            ThumbLoader.get(this).load(avatar, auth.avatarUrl(),
                    Ui.dp(this, 96));
        }
        composer.addView(avatar, new LinearLayout.LayoutParams(
                Ui.dp(this, 36), Ui.dp(this, 36)));
        commentField = new android.widget.EditText(this);
        commentField.setHint("Add a comment");
        commentField.setTextColor(Ui.TEXT);
        commentField.setHintTextColor(Ui.TEXT_SECONDARY);
        commentField.setBackground(Ui.rounded(this, Ui.SURFACE, 14));
        commentField.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        commentField.setSingleLine(true);
        LinearLayout.LayoutParams fieldParams =
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fieldParams.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        composer.addView(commentField, fieldParams);
        commentPostButton = Ui.button(this, "Post");
        commentPostButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!io.github.shivytyahoo.youglidetube.lite.core
                        .Auth.get(WatchActivity.this).signedIn()) {
                    Ui.safeToast(WatchActivity.this,
                            "Sign in to comment.", Toast.LENGTH_SHORT);
                    return;
                }
                String text = commentField.getText().toString().trim();
                if (text.isEmpty()) {
                    return;
                }
                // Clear + disable at once so a second tap cannot
                // post a duplicate; postCommentText re-enables.
                commentField.setText("");
                commentPostButton.setEnabled(false);
                commentPostButton.setText("Posting...");
                postCommentText(text);
            }
        });
        composer.addView(commentPostButton);
        LinearLayout.LayoutParams composerParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        composerParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        panel.addView(composer, composerParams);
        refreshCommentSortChips();
        return panel;
    }

    private void refreshCommentSortChips() {
        for (int i = 0; i < commentSortChips.length; i++) {
            Button chip = commentSortChips[i];
            if (chip == null) {
                continue;
            }
            boolean active = i == 3 ? commentsTimedOnly
                    : commentSort == i;
            chip.setBackground(Ui.chipBackground(this, active));
            chip.setTextColor(active ? Color.WHITE : Ui.TEXT);
        }
    }

    private void toggleComments(boolean open) {
        commentsOpen = open;
        if (commentsPanel != null) {
            commentsPanel.setVisibility(open ? View.VISIBLE : View.GONE);
            if (open) {
                Ui.fadeIn(commentsPanel);
            }
        }
        if (upNextColumn != null && !commentsOverlay) {
            upNextColumn.setVisibility(open ? View.GONE : View.VISIBLE);
        }
        applyCommentsLayout();
        if (open && !commentsLoaded && !commentsLoading) {
            loadComments(null);
        }
        if (open && commentsList != null) {
            commentsList.requestFocus();
        }
        if (!open && tv) {
            // Closing comments must hand D-pad focus back to the
            // player, not leave it on a hidden panel. Controls
            // first: focusing an INVISIBLE overlay fails.
            setControlsVisible(true);
            focusPlay();
            scheduleHideControls();
        }
    }

    private void showCommentError(String message) {
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                .log("Comment action failed: " + message);
        Ui.safeToast(this, message, Toast.LENGTH_LONG);
    }

    private void resetCommentPostButton() {
        if (commentPostButton != null) {
            commentPostButton.setEnabled(true);
            commentPostButton.setText("Post");
        }
    }

    private void postCommentText(final String text) {
        final String requestedId = videoId;
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchCommentSession(this, videoId,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .CommentSession>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.AccountExtras
                                    .CommentSession session) {
                                if (isFinishing() || isDestroyed()
                                        || !requestedId.equals(videoId)) {
                                    resetCommentPostButton();
                                    return;
                                }
                                commentWriteSession = session;
                                if (session.commentsOff) {
                                    resetCommentPostButton();
                                    restoreCommentDraft(text);
                                    showCommentError(
                                            "Comments are turned off "
                                                    + "for this video.");
                                    return;
                                }
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.AccountExtras.postComment(
                                                WatchActivity.this,
                                                session.createCandidates,
                                                text,
                                                new InnerTube
                                                        .Callback<Boolean>() {
                                                    @Override
                                                    public void onResult(
                                                            Boolean ok) {
                                                        resetCommentPostButton();
                                                        Ui.safeToast(
                                                                WatchActivity.this,
                                                                "Comment posted.",
                                                                Toast.LENGTH_SHORT);
                                                        InnerTube.invalidateComments(
                                                                videoId);
                                                        commentsLoaded = false;
                                                        loadComments(null);
                                                    }

                                                    @Override
                                                    public void onError(
                                                            String message) {
                                                        resetCommentPostButton();
                                                        restoreCommentDraft(
                                                                text);
                                                        showCommentError(
                                                                message);
                                                    }
                                                });
                            }

                            @Override
                            public void onError(String message) {
                                resetCommentPostButton();
                                restoreCommentDraft(text);
                                showCommentError(message);
                            }
                        });
    }

    /** A failed post must not eat the typed comment. */
    private void restoreCommentDraft(String text) {
        if (commentField != null
                && commentField.getText().toString().trim()
                        .isEmpty()) {
            commentField.setText(text);
            commentField.setSelection(text.length());
        }
    }

    private void showSleepTimer() {
        final String[] labels = {"Off", "15 minutes", "30 minutes",
                "45 minutes", "60 minutes", "End of video"};
        final long[] minutes = {0, 15, 30, 45, 60, -1};
        int selected = 0;
        if (PlaybackService.sleepAtMs == -1) {
            selected = 5;
        } else if (PlaybackService.sleepAtMs > 0) {
            long left = (PlaybackService.sleepAtMs - System.currentTimeMillis()) / 60000;
            for (int i = 1; i < 5; i++) {
                if (Math.abs(left - minutes[i]) <= 2) {
                    selected = i;
                }
            }
        }
        List<String> list = new ArrayList<String>();
        for (String label : labels) {
            list.add(label);
        }
        showListDialog("Sleep timer", list, selected, new ListChoice() {
            @Override
            public void onChosen(int position) {
                if (minutes[position] == 0) {
                    PlaybackService.sleepAtMs = 0;
                    Ui.safeToast(WatchActivity.this, "Sleep timer off.",
                            Toast.LENGTH_SHORT);
                } else if (minutes[position] < 0) {
                    PlaybackService.sleepAtMs = -1;
                    Ui.safeToast(WatchActivity.this,
                            "Sleep at end of video.", Toast.LENGTH_SHORT);
                } else {
                    PlaybackService.sleepAtMs = System.currentTimeMillis()
                            + minutes[position] * 60000L;
                    Ui.safeToast(WatchActivity.this,
                            "Sleep in " + minutes[position] + " minutes.",
                            Toast.LENGTH_SHORT);
                }
            }
        });
    }

    /**
     * Equalizer bound to the player's current audio session:
     * re-created when the session changes (new player), released
     * with the page, levels persisted, and every effect that exists
     * has a control (bass, virtualizer, loudness included) inside a
     * scrollable sheet.
     */
    private void releaseEqualizer() {
        try {
            if (equalizer != null) {
                equalizer.release();
            }
        } catch (Exception ignored) {
        }
        try {
            if (bassBoost != null) {
                bassBoost.release();
            }
        } catch (Exception ignored) {
        }
        try {
            if (virtualizer != null) {
                virtualizer.release();
            }
        } catch (Exception ignored) {
        }
        try {
            if (loudness != null) {
                loudness.release();
            }
        } catch (Exception ignored) {
        }
        equalizer = null;
        bassBoost = null;
        virtualizer = null;
        loudness = null;
        eqSessionId = -1;
    }

    private boolean ensureEqualizer() {
        if (player == null) {
            return false;
        }
        int session = player.getAudioSessionId();
        if (session == 0) {
            return false;
        }
        if (equalizer != null && eqSessionId == session) {
            return true;
        }
        releaseEqualizer();
        try {
            equalizer = new Equalizer(0, session);
        } catch (Exception ignored) {
            equalizer = null;
        }
        try {
            bassBoost = new BassBoost(0, session);
        } catch (Exception ignored) {
            bassBoost = null;
        }
        try {
            virtualizer = new Virtualizer(0, session);
        } catch (Exception ignored) {
            virtualizer = null;
        }
        try {
            loudness = new LoudnessEnhancer(session);
        } catch (Exception ignored) {
            loudness = null;
        }
        if (equalizer == null && bassBoost == null
                && virtualizer == null && loudness == null) {
            return false;
        }
        eqSessionId = session;
        // Restore persisted levels onto the fresh session.
        SharedPreferences prefs =
                getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean on = prefs.getBoolean("eq_enabled", false);
        try {
            if (equalizer != null) {
                short bands = equalizer.getNumberOfBands();
                for (short band = 0; band < bands; band++) {
                    int level = prefs.getInt("eq_band_" + band,
                            Integer.MIN_VALUE);
                    if (level != Integer.MIN_VALUE) {
                        equalizer.setBandLevel(band, (short) level);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        try {
            if (bassBoost != null
                    && bassBoost.getStrengthSupported()) {
                bassBoost.setStrength((short) prefs.getInt(
                        "eq_bass", 0));
            }
        } catch (Exception ignored) {
        }
        try {
            if (virtualizer != null
                    && virtualizer.getStrengthSupported()) {
                virtualizer.setStrength((short) prefs.getInt(
                        "eq_virtualizer", 0));
            }
        } catch (Exception ignored) {
        }
        try {
            if (loudness != null) {
                loudness.setTargetGain(
                        prefs.getInt("eq_loudness", 0));
            }
        } catch (Exception ignored) {
        }
        setEqEnabled(on, null);
        return true;
    }

    private boolean eqEnabledState() {
        try {
            if (equalizer != null) {
                return equalizer.getEnabled();
            }
            if (bassBoost != null) {
                return bassBoost.getEnabled();
            }
            if (virtualizer != null) {
                return virtualizer.getEnabled();
            }
            if (loudness != null) {
                return loudness.getEnabled();
            }
        } catch (Exception ignored) {
        }
        return getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean("eq_enabled", false);
    }

    /** All effects switch together; the toggle label follows. */
    private void setEqEnabled(boolean on, Button toggle) {
        try {
            if (equalizer != null) {
                equalizer.setEnabled(on);
            }
        } catch (Exception ignored) {
        }
        try {
            if (bassBoost != null) {
                bassBoost.setEnabled(on);
            }
        } catch (Exception ignored) {
        }
        try {
            if (virtualizer != null) {
                virtualizer.setEnabled(on);
            }
        } catch (Exception ignored) {
        }
        try {
            if (loudness != null) {
                loudness.setEnabled(on);
            }
        } catch (Exception ignored) {
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("eq_enabled", on).apply();
        if (toggle != null) {
            toggle.setText(on ? "Turn off" : "Turn on");
        }
    }

    private void showEqualizer() {
        if (!ensureEqualizer()) {
            showMessageDialog("Equalizer",
                    "Audio effects are not available on this device.");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Equalizer", 20, Ui.TEXT, true));
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(controls);
        int screenHeightDp = (int) (getResources().getDisplayMetrics()
                .heightPixels
                / getResources().getDisplayMetrics().density);
        box.addView(scroll, new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 320),
                Ui.dp(this, Math.max(180,
                        Math.min(460, screenHeightDp - 140)))));
        final Button toggle = Ui.button(this,
                eqEnabledState() ? "Turn off" : "Turn on");
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setEqEnabled(!eqEnabledState(), toggle);
            }
        });
        controls.addView(toggle);
        short bands = equalizer == null ? 0
                : equalizer.getNumberOfBands();
        final short[] range = equalizer == null
                ? new short[]{0, 0} : equalizer.getBandLevelRange();
        for (short band = 0; band < bands; band++) {
            final short b = band;
            int hz = equalizer.getCenterFreq(band) / 1000;
            controls.addView(Ui.text(this, hz + " Hz", 13,
                    Ui.TEXT_SECONDARY, false));
            android.widget.SeekBar seek = new android.widget.SeekBar(this);
            Ui.styleSeekBar(this, seek);
            seek.setMax(range[1] - range[0]);
            seek.setProgress(equalizer.getBandLevel(band) - range[0]);
            seek.setOnSeekBarChangeListener(
                    new android.widget.SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(
                                android.widget.SeekBar bar, int progress,
                                boolean fromUser) {
                            if (fromUser) {
                                short level =
                                        (short) (progress + range[0]);
                                setEqEnabled(true, toggle);
                                equalizer.setBandLevel(b, level);
                                getSharedPreferences(PREFS,
                                        MODE_PRIVATE).edit()
                                        .putInt("eq_band_" + b, level)
                                        .apply();
                            }
                        }

                        @Override
                        public void onStartTrackingTouch(
                                android.widget.SeekBar bar) {
                        }

                        @Override
                        public void onStopTrackingTouch(
                                android.widget.SeekBar bar) {
                        }
                    });
            controls.addView(seek);
        }
        addEffectSlider(controls, "Bass boost", toggle,
                bassBoost != null && bassBoost.getStrengthSupported()
                        ? bassBoost.getRoundedStrength() : -1,
                "eq_bass", new EffectSetter() {
                    @Override
                    public void set(int value) {
                        if (bassBoost != null) {
                            bassBoost.setEnabled(true);
                            bassBoost.setStrength((short) value);
                        }
                    }
                });
        addEffectSlider(controls, "Virtualizer", toggle,
                virtualizer != null
                        && virtualizer.getStrengthSupported()
                        ? virtualizer.getRoundedStrength() : -1,
                "eq_virtualizer", new EffectSetter() {
                    @Override
                    public void set(int value) {
                        if (virtualizer != null) {
                            virtualizer.setEnabled(true);
                            virtualizer.setStrength((short) value);
                        }
                    }
                });
        addEffectSlider(controls, "Loudness", toggle,
                loudness == null ? -1
                        : Math.max(0, Math.min(1000,
                                Math.round(
                                        loudness.getTargetGain()))),
                "eq_loudness", new EffectSetter() {
                    @Override
                    public void set(int value) {
                        if (loudness != null) {
                            loudness.setEnabled(true);
                            loudness.setTargetGain(value);
                        }
                    }
                });
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box).create();
        trackDialog(dialog);
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
        }
        toggle.requestFocus();
    }

    private interface EffectSetter {
        void set(int value);
    }

    /** One 0..1000 effect slider; negative initial hides the row. */
    private void addEffectSlider(LinearLayout controls, String label,
                                 final Button toggle,
                                 int initial, final String prefKey,
                                 final EffectSetter setter) {
        if (initial < 0) {
            return;
        }
        controls.addView(Ui.text(this, label, 13,
                Ui.TEXT_SECONDARY, false));
        android.widget.SeekBar seek = new android.widget.SeekBar(this);
        Ui.styleSeekBar(this, seek);
        seek.setMax(1000);
        seek.setProgress(Math.max(0, Math.min(1000, initial)));
        seek.setOnSeekBarChangeListener(
                new android.widget.SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(
                            android.widget.SeekBar bar, int progress,
                            boolean fromUser) {
                        if (fromUser) {
                            setter.set(progress);
                            // Moving any slider turns the whole EQ
                            // on, toggle label included.
                            setEqEnabled(true, toggle);
                            getSharedPreferences(PREFS, MODE_PRIVATE)
                                    .edit().putInt(prefKey, progress)
                                    .apply();
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(
                            android.widget.SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(
                            android.widget.SeekBar bar) {
                    }
                });
        controls.addView(seek);
    }

    private void showChapters() {
        String text = descriptionText();
        final List<String> labels = new ArrayList<String>();
        final List<Long> starts = new ArrayList<Long>();
        long duration = player == null ? 0 : player.getDuration();
        if (text != null) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("(?:^|\\n)\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{2})"
                            + "\\s+([^\\n]+)")
                    .matcher(text);
            while (matcher.find()) {
                long h = matcher.group(1) == null ? 0
                        : Long.parseLong(matcher.group(1));
                long minutes = Long.parseLong(matcher.group(2));
                long seconds = Long.parseLong(matcher.group(3));
                if (minutes >= 60 || seconds >= 60) {
                    continue;
                }
                long start = ((h * 60 + minutes) * 60 + seconds)
                        * 1000L;
                if (duration > 0 && start >= duration) {
                    continue;
                }
                if (!starts.isEmpty()
                        && start - starts.get(starts.size() - 1)
                                < 10000) {
                    // Chapters are at least 10s apart; closer stamps
                    // are description noise, not chapters.
                    continue;
                }
                starts.add(start);
                labels.add(matcher.group(0).trim());
            }
        }
        // A real chapter list starts at (or near) 0:00 and has at
        // least three entries; anything else is just timestamps.
        if (labels.size() < 3 || starts.get(0) > 5000) {
            showMessageDialog("Chapters",
                    "No chapters in this video's description.");
            return;
        }
        long position = player == null ? 0
                : player.getCurrentPosition();
        int selected = 0;
        for (int i = 0; i < starts.size(); i++) {
            if (starts.get(i) <= position) {
                selected = i;
            }
        }
        showListDialog("Chapters", labels, selected, new ListChoice() {
            @Override
            public void onChosen(int position) {
                if (player != null) {
                    sponsorSkipper.noteUserSeek(starts.get(position));
                    player.seekTo(starts.get(position));
                    player.play();
                }
            }
        });
    }

    private void showTranscript() {
        if (cues == null || cues.isEmpty()) {
            // Autoload a track (remembered language, else the first
            // human track, else any) instead of telling the user to
            // go turn subtitles on first.
            CaptionTrack track = bestCaptionTrack(captionLanguage);
            if (track == null && lastResult != null) {
                for (CaptionTrack candidate : lastResult.captions) {
                    if (!candidate.autoGenerated) {
                        track = candidate;
                        break;
                    }
                }
                if (track == null
                        && !lastResult.captions.isEmpty()) {
                    track = lastResult.captions.get(0);
                }
            }
            if (track == null) {
                showMessageDialog("Transcript",
                        "No subtitles for this video.");
                return;
            }
            final String requestedId = videoId;
            final CaptionTrack chosen = track;
            Ui.safeToast(this, "Loading transcript...",
                    Toast.LENGTH_SHORT);
            InnerTube.captions(chosen,
                    new InnerTube.Callback<List<Cue>>() {
                        @Override
                        public void onResult(List<Cue> result) {
                            if (isFinishing() || isDestroyed()
                                    || !requestedId.equals(videoId)) {
                                return;
                            }
                            cues = result;
                            showTranscript();
                        }

                        @Override
                        public void onError(String message) {
                            if (!requestedId.equals(videoId)) {
                                return;
                            }
                            showMessageDialog("Transcript",
                                    "Transcript could not be loaded.");
                        }
                    });
            return;
        }
        final List<String> labels = new ArrayList<String>();
        final List<Long> starts = new ArrayList<Long>();
        long position = player == null ? 0
                : player.getCurrentPosition();
        int selected = 0;
        for (int i = 0; i < cues.size(); i++) {
            Cue cue = cues.get(i);
            long seconds = cue.startMs / 1000;
            labels.add(String.format(Locale.US, "%d:%02d  %s",
                    seconds / 60, seconds % 60, cue.text));
            starts.add(cue.startMs);
            if (cue.startMs <= position) {
                selected = i;
            }
        }
        showListDialog("Transcript", labels, selected,
                new ListChoice() {
                    @Override
                    public void onChosen(int position) {
                        if (player != null) {
                            sponsorSkipper.noteUserSeek(
                                    starts.get(position));
                            player.seekTo(starts.get(position));
                            player.play();
                        }
                    }
                });
    }

    private void applyCommentsLayout() {
        // Intentionally empty since 0.3.9: the comments panel
        // overlays the below-player area, so title/channel/chips
        // stay put underneath. Hiding them changed the list
        // header height and made the scroll position jump.
    }

    private void loadComments(final String token) {
        if (token == null && commentsLoading) {
            return;
        }
        commentsLoading = true;
        final int generation = commentsGeneration;
        if (token == null) {
            commentsLoadFailed = false;
        }
        if (commentsSpinner != null) {
            commentsSpinner.setVisibility(View.VISIBLE);
        }
        if (commentsRetry != null) {
            commentsRetry.setVisibility(View.GONE);
        }
        if (token == null && commentsStatus != null) {
            commentsStatus.setText("Loading comments...");
        }
        final String requestedId = videoId;
        InnerTube.comments(videoId, token, new InnerTube.Callback<CommentsPage>() {
            @Override
            public void onResult(CommentsPage page) {
                if (isFinishing() || isDestroyed()
                        || generation != commentsGeneration
                        || !requestedId.equals(videoId)) { return; }
                commentsLoading = false;
                if (commentsSpinner != null) {
                    commentsSpinner.setVisibility(View.GONE);
                }
                commentsLoaded = true;
                commentsContinuation = page.continuation;
                if (!page.sortTokens.isEmpty()) {
                    commentSortTokens.clear();
                    commentSortTokens.addAll(page.sortTokens);
                }
                if (!page.countText.isEmpty() && commentsTitle != null) {
                    commentsTitle.setText("Comments  " + page.countText
                            .replace(" Comments", ""));
                }
                if (page.disabled) {
                    if (commentsStatus != null) {
                        commentsStatus.setText(
                                "Comments are turned off for this video.");
                    }
                    commentsPreviewBody =
                            "Comments are turned off for this video.";
                    refreshCommentsPreview();
                    return;
                }
                if (token == null) {
                    applyFirstCommentsPage(page);
                    refreshCommentsPreview();
                }
                if (token == null || sortReplacePending) {
                    sortReplacePending = false;
                    commentsAdapter.setItems(page.comments);
                } else {
                    commentsAdapter.addItems(page.comments);
                }
                commentsAdapter.applyFilter(commentSort, commentsTimedOnly);
                if (commentsStatus != null) {
                    commentsStatus.setText(commentsAdapter.getCount() == 0
                            ? "No comments yet." : "");
                }
            }

            @Override
            public void onError(String message) {
                if (generation != commentsGeneration
                        || !requestedId.equals(videoId)) { return; }
                commentsLoading = false;
                if (token == null) {
                    commentsLoadFailed = true;
                    refreshCommentsPreview();
                }
                if (commentsSpinner != null) {
                    commentsSpinner.setVisibility(View.GONE);
                }
                if (commentsRetry != null) {
                    commentsRetry.setVisibility(View.VISIBLE);
                }
                io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                        .log("Comments load failed: " + message);
                if (commentsStatus != null) {
                    commentsStatus.setText("Could not load comments. " + message);
                }
            }
        });
    }

    /** Store a first comments page into preview + sheet state. */
    private void applyFirstCommentsPage(CommentsPage page) {
        commentsLoaded = true;
        commentsContinuation = page.continuation;
        if (!page.sortTokens.isEmpty()) {
            commentSortTokens.clear();
            commentSortTokens.addAll(page.sortTokens);
        }
        if (page.disabled) {
            commentsPreviewBody =
                    "Comments are turned off for this video.";
            return;
        }
        commentsPreviewCount = page.countText.isEmpty()
                ? "" : page.countText.replace(" Comments", "");
        if (!page.comments.isEmpty()) {
            CommentItem top = page.comments.get(0);
            commentsPreviewBody = top.text;
            commentsPreviewAuthor = top.author;
            commentsPreviewAvatarUrl = top.avatarUrl == null
                    ? "" : top.avatarUrl;
        } else {
            commentsPreviewBody = "No comments yet.";
            commentsPreviewAuthor = "";
            commentsPreviewAvatarUrl = "";
        }
        if (commentsAdapter != null) {
            commentsAdapter.setItems(page.comments);
            commentsAdapter.applyFilter(commentSort, commentsTimedOnly);
        }
    }

    private final class CommentsAdapter extends BaseAdapter {
        private final List<CommentItem> all = new ArrayList<CommentItem>();
        private final List<CommentItem> items = new ArrayList<CommentItem>();
        private final java.util.Set<String> expanded =
                new java.util.HashSet<String>();
        // Expanded threads live beside the top-level list, not only
        // inside the visible rows: rebuilding rows for pagination
        // or a filter used to drop every open thread on the floor.
        private final java.util.Map<String, List<CommentItem>>
                repliesByParent =
                new java.util.HashMap<String, List<CommentItem>>();
        private final java.util.Map<String, String> replyContinuations =
                new java.util.HashMap<String, String>();
        private final java.util.Set<String> repliesLoading =
                new java.util.HashSet<String>();
        private int lastSort;
        private boolean lastTimedOnly;

        String keyOf(CommentItem item) {
            return item.author + "|" + item.text;
        }

        boolean isExpanded(CommentItem item) {
            return expanded.contains(keyOf(item));
        }

        String replyContinuation(CommentItem parent) {
            return replyContinuations.get(keyOf(parent));
        }

        boolean hasMoreReplies(CommentItem parent) {
            String token = replyContinuation(parent);
            return token != null && !token.isEmpty();
        }

        void setReplyContinuation(CommentItem parent, String token) {
            if (token == null || token.isEmpty()) {
                replyContinuations.remove(keyOf(parent));
            } else {
                replyContinuations.put(keyOf(parent), token);
            }
        }

        boolean markRepliesLoading(CommentItem parent) {
            return repliesLoading.add(keyOf(parent));
        }

        void clearRepliesLoading(CommentItem parent) {
            repliesLoading.remove(keyOf(parent));
        }

        void insertReplies(CommentItem parent, List<CommentItem> replies) {
            expanded.add(keyOf(parent));
            List<CommentItem> stored = new ArrayList<CommentItem>();
            for (CommentItem reply : replies) {
                reply.repliesToken = parent.repliesToken;
                if (!stored.contains(reply)) {
                    stored.add(reply);
                }
            }
            repliesByParent.put(keyOf(parent), stored);
            rebuildItems();
        }

        void appendReplies(CommentItem parent, List<CommentItem> more) {
            expanded.add(keyOf(parent));
            List<CommentItem> stored = repliesByParent.get(keyOf(parent));
            if (stored == null) {
                stored = new ArrayList<CommentItem>();
                repliesByParent.put(keyOf(parent), stored);
            }
            for (CommentItem reply : more) {
                reply.repliesToken = parent.repliesToken;
                boolean known = false;
                for (CommentItem existing : stored) {
                    if (existing == reply
                            || keyOf(existing).equals(keyOf(reply))) {
                        known = true;
                        break;
                    }
                }
                if (!known) {
                    stored.add(reply);
                }
            }
            rebuildItems();
        }

        void removeReplies(CommentItem parent) {
            expanded.remove(keyOf(parent));
            rebuildItems();
        }

        void removeItem(CommentItem item) {
            all.remove(item);
            expanded.remove(keyOf(item));
            repliesByParent.remove(keyOf(item));
            replyContinuations.remove(keyOf(item));
            for (List<CommentItem> stored : repliesByParent.values()) {
                stored.remove(item);
            }
            rebuildItems();
        }

        void setItems(List<CommentItem> fresh) {
            all.clear();
            all.addAll(fresh);
            // A fresh first page (new video/sort/post) starts with
            // no open threads; stale expanded keys used to leave
            // "Hide replies" labels over threads that were gone.
            expanded.clear();
            repliesByParent.clear();
            replyContinuations.clear();
            repliesLoading.clear();
            rebuildItems();
        }

        void addItems(List<CommentItem> fresh) {
            all.addAll(fresh);
            rebuildItems();
        }

        /** Oldest reverses loaded chronological pages; Timed filters. */
        void applyFilter(int sort, boolean timedOnly) {
            lastSort = sort;
            lastTimedOnly = timedOnly;
            rebuildItems();
        }

        private void rebuildItems() {
            items.clear();
            java.util.regex.Pattern stamp = java.util.regex.Pattern
                    .compile("\\b\\d{1,2}:\\d{2}(:\\d{2})?\\b");
            List<CommentItem> base = new ArrayList<CommentItem>();
            for (CommentItem item : all) {
                if (!lastTimedOnly
                        || stamp.matcher(item.text).find()) {
                    base.add(item);
                }
            }
            if (lastSort == 2) {
                java.util.Collections.reverse(base);
            }
            for (CommentItem item : base) {
                items.add(item);
                if (expanded.contains(keyOf(item))) {
                    List<CommentItem> stored =
                            repliesByParent.get(keyOf(item));
                    if (stored != null) {
                        items.addAll(stored);
                    }
                }
            }
            notifyDataSetChanged();
        }

        void clear() {
            // Everything, not just the visible rows: leftovers in
            // all/expanded resurrected the previous video's
            // comments on the next filter rebuild.
            all.clear();
            items.clear();
            expanded.clear();
            repliesByParent.clear();
            replyContinuations.clear();
            repliesLoading.clear();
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
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            CommentItem item = items.get(position);
            LinearLayout row = new LinearLayout(WatchActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(Ui.dp(WatchActivity.this,
                            item.isReply ? 34 : 0),
                    Ui.dp(WatchActivity.this, 10),
                    Ui.dp(WatchActivity.this, 4),
                    Ui.dp(WatchActivity.this, 10));
            final CommentItem rowItem = item;
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showCommentMenu(rowItem);
                    return true;
                }
            });
            AvatarView avatar = new AvatarView(WatchActivity.this);
            avatar.setInitial(item.author);
            int avatarSize = Ui.dp(WatchActivity.this, 36);
            LinearLayout.LayoutParams avatarParams =
                    new LinearLayout.LayoutParams(avatarSize, avatarSize);
            avatarParams.setMargins(0, 0, Ui.dp(WatchActivity.this, 10), 0);
            row.addView(avatar, avatarParams);
            if (item.avatarUrl != null && !item.avatarUrl.isEmpty()) {
                ThumbLoader.get(WatchActivity.this).load(avatar, item.avatarUrl,
                        Ui.dp(WatchActivity.this, 72));
            }
            LinearLayout texts = new LinearLayout(WatchActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            if (item.pinnedText != null && !item.pinnedText.isEmpty()) {
                TextView pinned = Ui.text(WatchActivity.this,
                        item.pinnedText.startsWith("Pinned")
                                ? item.pinnedText : "Pinned - " + item.pinnedText,
                        12, Ui.ACCENT, true);
                texts.addView(pinned);
            }
            LinearLayout authorRow = new LinearLayout(WatchActivity.this);
            authorRow.setOrientation(LinearLayout.HORIZONTAL);
            String handle = item.author.startsWith("@")
                    ? item.author : "@" + item.author;
            TextView handleView = Ui.text(WatchActivity.this, handle,
                    13, 0xFF6CB2F5, true);
            handleView.setSingleLine(true);
            authorRow.addView(handleView);
            if (!item.timeText.isEmpty()) {
                TextView time = Ui.text(WatchActivity.this,
                        "  \u00b7  " + item.timeText, 12,
                        Ui.TEXT_SECONDARY, false);
                authorRow.addView(time);
            }
            texts.addView(authorRow);
            TextView body = Ui.text(WatchActivity.this, item.text, 14,
                    Ui.TEXT, false);
            LinearLayout.LayoutParams bodyParams = wrap();
            bodyParams.setMargins(0, Ui.dp(WatchActivity.this, 3), 0, 0);
            texts.addView(body, bodyParams);
            LinearLayout actions = new LinearLayout(WatchActivity.this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            IconButton like = new IconButton(WatchActivity.this,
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
                    Ui.dp(WatchActivity.this, 32),
                    Ui.dp(WatchActivity.this, 32)));
            String likeLabel = commentLikeLabel(item);
            if (!likeLabel.isEmpty()) {
                actions.addView(Ui.text(WatchActivity.this,
                        likeLabel, 12, Ui.TEXT_SECONDARY, false));
            }
            IconButton dislike = new IconButton(WatchActivity.this,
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
                            Ui.dp(WatchActivity.this, 32),
                            Ui.dp(WatchActivity.this, 32));
            dislikeParams.setMargins(Ui.dp(WatchActivity.this, 8), 0, 0, 0);
            actions.addView(dislike, dislikeParams);
            TextView reply = Ui.text(WatchActivity.this, "Reply", 13,
                    Ui.TEXT_SECONDARY, true);
            reply.setPadding(Ui.dp(WatchActivity.this, 12),
                    Ui.dp(WatchActivity.this, 6),
                    Ui.dp(WatchActivity.this, 8),
                    Ui.dp(WatchActivity.this, 6));
            reply.setClickable(true);
            reply.setFocusable(true);
            reply.setBackground(Ui.focusableBackground(
                    WatchActivity.this, Ui.SURFACE, 999));
            reply.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    replyToComment(rowItem);
                }
            });
            actions.addView(reply);
            IconButton more = new IconButton(WatchActivity.this,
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
                    Ui.dp(WatchActivity.this, 32),
                    Ui.dp(WatchActivity.this, 32)));
            LinearLayout.LayoutParams actionsParams = wrap();
            actionsParams.setMargins(0, Ui.dp(WatchActivity.this, 2), 0, 0);
            texts.addView(actions, actionsParams);
            if (!item.isReply && !item.replyCountText.isEmpty()
                    && !"0".equals(item.replyCountText)) {
                boolean expanded = commentsAdapter.isExpanded(item);
                TextView replies = Ui.text(WatchActivity.this,
                        (expanded
                                ? commentsAdapter.hasMoreReplies(item)
                                        ? "\u25be View more replies"
                                        : "\u25b4 Hide replies"
                                : "\u25be View " + item.replyCountText
                                        + " replies"),
                        13, 0xFF6CB2F5, true);
                replies.setPadding(Ui.dp(WatchActivity.this, 8),
                        Ui.dp(WatchActivity.this, 4),
                        Ui.dp(WatchActivity.this, 8),
                        Ui.dp(WatchActivity.this, 4));
                replies.setClickable(true);
                replies.setFocusable(true);
                replies.setBackground(Ui.focusableBackground(
                        WatchActivity.this, Ui.SURFACE, 999));
                replies.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        toggleReplies(rowItem);
                    }
                });
                texts.addView(replies);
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
        Ui.safeToast(this, "Sign in to " + what + ".",
                android.widget.Toast.LENGTH_SHORT);
        startActivity(new android.content.Intent(
                this, MainActivity.class));
        return false;
    }

    private io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
            .CommentWrite matchWrite(
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentSession session, CommentItem item) {
        if (session == null) {
            return null;
        }
        if (!item.commentId.isEmpty()) {
            for (io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .CommentWrite write : session.writes) {
                if (item.commentId.equals(write.commentId)) {
                    return write;
                }
            }
        }
        String prefix = normCommentText(item.text);
        if (prefix.length() > 48) {
            prefix = prefix.substring(0, 48);
        }
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .CommentWrite fallback = null;
        for (io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .CommentWrite write : session.writes) {
            String writeText = normCommentText(write.textPrefix);
            boolean textMatches = !prefix.isEmpty()
                    && !writeText.isEmpty()
                    && (writeText.equals(prefix)
                    || prefix.startsWith(writeText)
                    || writeText.startsWith(prefix));
            boolean authorMatches = normCommentAuthor(write.author)
                    .equals(normCommentAuthor(item.author));
            // Own rows: a write carrying edit/delete tokens for the
            // same text is ours even if the handle format differs
            // (@handle vs display name).
            boolean ownWrite = !write.deleteEndpointJson.isEmpty()
                    || !write.updateCommentParams.isEmpty()
                    || !write.updateReplyParams.isEmpty();
            if (textMatches && (authorMatches
                    || (item.isOwn && ownWrite))) {
                if (ownWrite || !item.isOwn) {
                    return write;
                }
                if (fallback == null) {
                    fallback = write;
                }
            }
        }
        return fallback;
    }

    private static String normCommentAuthor(String author) {
        if (author == null) {
            return "";
        }
        String value = author.trim().toLowerCase(java.util.Locale.US);
        return value.startsWith("@") ? value.substring(1) : value;
    }

    private static String normCommentText(String text) {
        return text == null ? ""
                : text.trim().replaceAll("\\s+", " ");
    }

    /** Bind real id + tokens onto a row matched from a session. */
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
                .fetchCommentSession(this, videoId,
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
    private void voteComment(final CommentItem item, final int direction) {
        if (!requireCommentSignIn(direction > 0
                ? "like comments" : "dislike comments")) {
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
                String endpoint = "";
                if (w != null) {
                    if (after == 1) {
                        endpoint = w.likeEndpointJson;
                    } else if (after == -1) {
                        endpoint = w.dislikeEndpointJson;
                    } else if (before == 1) {
                        endpoint = w.unlikeEndpointJson.isEmpty()
                                ? w.likeEndpointJson
                                : w.unlikeEndpointJson;
                    } else if (before == -1) {
                        endpoint = w.undislikeEndpointJson.isEmpty()
                                ? w.dislikeEndpointJson
                                : w.undislikeEndpointJson;
                    }
                }
                io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                        .log("Comment vote tap direction=" + direction
                                + " before=" + before + " after=" + after
                                + " endpoint="
                                + (endpoint == null || endpoint.isEmpty()
                                        ? "missing" : "present")
                                + " id=" + item.commentId);
                if (endpoint == null || endpoint.isEmpty()) {
                    revertVote(item, before);
                    showCommentError("Could not "
                            + (direction > 0 ? "like" : "dislike")
                            + " this comment. Try again.");
                    return;
                }
                io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                        .performCommentAction(WatchActivity.this, endpoint,
                                new InnerTube.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean r) {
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
                                        revertVote(item, before);
                                        showCommentError(message);
                                    }
                                });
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
            String more = commentsAdapter.replyContinuation(parent);
            if (more != null && !more.isEmpty()) {
                // Thread has another page: fetch it instead of
                // silently truncating the replies at page one.
                loadMoreReplies(parent, more);
            } else {
                commentsAdapter.removeReplies(parent);
            }
            return;
        }
        if (parent.repliesToken == null
                || parent.repliesToken.isEmpty()) {
            Ui.safeToast(this, "Replies could not be loaded.",
                    android.widget.Toast.LENGTH_SHORT);
            return;
        }
        if (!commentsAdapter.markRepliesLoading(parent)) {
            return;
        }
        Ui.safeToast(this, "Loading replies...",
                android.widget.Toast.LENGTH_SHORT);
        final String requestedId = videoId;
        InnerTube.commentReplies(parent.repliesToken,
                new InnerTube.Callback<CommentsPage>() {
                    @Override
                    public void onResult(CommentsPage page) {
                        commentsAdapter.clearRepliesLoading(parent);
                        if (isFinishing() || isDestroyed()
                                || !requestedId.equals(videoId)) {
                            return;
                        }
                        if (page.comments.isEmpty()) {
                            Ui.safeToast(WatchActivity.this,
                                    "No replies returned.",
                                    android.widget.Toast.LENGTH_SHORT);
                            return;
                        }
                        commentsAdapter.setReplyContinuation(parent,
                                page.continuation);
                        commentsAdapter.insertReplies(parent,
                                page.comments);
                    }

                    @Override
                    public void onError(String message) {
                        commentsAdapter.clearRepliesLoading(parent);
                        showCommentError(message);
                    }
                });
    }

    private void loadMoreReplies(final CommentItem parent,
                                 String token) {
        if (!commentsAdapter.markRepliesLoading(parent)) {
            return;
        }
        Ui.safeToast(this, "Loading replies...",
                android.widget.Toast.LENGTH_SHORT);
        final String requestedId = videoId;
        InnerTube.commentReplies(token,
                new InnerTube.Callback<CommentsPage>() {
                    @Override
                    public void onResult(CommentsPage page) {
                        commentsAdapter.clearRepliesLoading(parent);
                        if (isFinishing() || isDestroyed()
                                || !requestedId.equals(videoId)) {
                            return;
                        }
                        commentsAdapter.setReplyContinuation(parent,
                                page.continuation);
                        if (page.comments.isEmpty()) {
                            commentsAdapter.notifyDataSetChanged();
                            Ui.safeToast(WatchActivity.this,
                                    "No more replies.",
                                    android.widget.Toast.LENGTH_SHORT);
                            return;
                        }
                        commentsAdapter.appendReplies(parent,
                                page.comments);
                    }

                    @Override
                    public void onError(String message) {
                        commentsAdapter.clearRepliesLoading(parent);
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
                                        .core.AccountExtras.replyComment(
                                        WatchActivity.this,
                                        w.createReplyParams, text,
                                        new InnerTube.Callback<Boolean>() {
                                            @Override
                                            public void onResult(Boolean r) {
                                                if (isFinishing()
                                                        || isDestroyed()) {
                                                    return;
                                                }
                                                Ui.safeToast(
                                                        WatchActivity.this,
                                                        "Reply posted",
                                                        android.widget.Toast
                                                                .LENGTH_SHORT);
                                                if (!item.isReply) {
                                                    commentsAdapter
                                                            .removeReplies(
                                                                    item);
                                                    toggleReplies(item);
                                                } else {
                                                    InnerTube.invalidateComments(
                                                            videoId);
                                                    commentsLoaded = false;
                                                    loadComments(null);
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
                                                InnerTube.invalidateComments(
                                                        videoId);
                                                commentsAdapter
                                                        .notifyDataSetChanged();
                                                Ui.safeToast(
                                                        WatchActivity.this,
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
                                            .editReply(WatchActivity.this,
                                                    w.updateReplyParams,
                                                    text, done);
                                } else if (w != null
                                        && !w.updateCommentParams.isEmpty()) {
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.AccountExtras
                                            .editComment(WatchActivity.this,
                                                    w.updateCommentParams,
                                                    text, done);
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
                                .AccountExtras.performCommentAction(
                                WatchActivity.this, w.deleteEndpointJson,
                                new InnerTube.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean r) {
                                        if (isFinishing() || isDestroyed()) {
                                            return;
                                        }
                                        commentsAdapter.removeItem(item);
                                        InnerTube.invalidateComments(videoId);
                                        Ui.safeToast(WatchActivity.this,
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
        trackDialog(dialog);
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        cancel.requestFocus();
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
        boolean own = item.isOwn
                || (auth.accountHandle() != null
                        && auth.accountHandle().equals(item.author))
                || (auth.accountName() != null
                        && auth.accountName().equals(item.author));
        List<String> labelList = new ArrayList<String>();
        labelList.add(item.voteState == 1 ? "Unlike" : "Like");
        labelList.add(item.voteState == -1 ? "Undislike" : "Dislike");
        labelList.add("Reply");
        if (!item.isReply && !item.replyCountText.isEmpty()
                && !"0".equals(item.replyCountText)) {
            labelList.add(commentsAdapter.isExpanded(item)
                    ? "Hide replies" : "View replies");
        }
        labelList.add("Copy text");
        if (own) {
            labelList.add("Edit");
            labelList.add("Delete");
        }
        final Button[] firstButton = new Button[1];
        for (final String label : labelList) {
            Button button = Ui.button(this, label);
            LinearLayout.LayoutParams params = wrap();
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            if (firstButton[0] == null) {
                firstButton[0] = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    if ("Like".equals(label)
                            || "Unlike".equals(label)) {
                        voteComment(item, 1);
                    } else if ("Dislike".equals(label)
                            || "Undislike".equals(label)) {
                        voteComment(item, -1);
                    } else if ("Reply".equals(label)) {
                        replyToComment(item);
                    } else if ("Copy text".equals(label)) {
                        android.content.ClipboardManager clipboard =
                                (android.content.ClipboardManager)
                                        getSystemService(CLIPBOARD_SERVICE);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(
                                    android.content.ClipData.newPlainText(
                                            "comment", item.text));
                        }
                        Ui.safeToast(WatchActivity.this, "Comment copied",
                                android.widget.Toast.LENGTH_SHORT);
                    } else if ("View replies".equals(label)
                            || "Hide replies".equals(label)) {
                        if (commentsAdapter.isExpanded(item)) {
                            commentsAdapter.removeReplies(item);
                        } else {
                            toggleReplies(item);
                        }
                    } else if ("Edit".equals(label)) {
                        editCommentItem(item);
                    } else if ("Delete".equals(label)) {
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
        trackDialog(dialog);
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        if (firstButton[0] != null) {
            firstButton[0].requestFocus();
        }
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
        field.setBackground(Ui.rounded(this, Ui.SURFACE, 14));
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
        trackDialog(dialog);
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        field.requestFocus();
    }


    /** Reference comments preview card; tap opens full comments. */
    private View buildCommentsPreview() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.rounded(this, Ui.SURFACE, 16));
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (commentsLoadFailed && !commentsLoading) {
                    commentsPreviewText.setText("Loading comments...");
                    loadComments(null);
                } else {
                    toggleComments(true);
                }
            }
        });
        commentsPreviewTitle = Ui.text(this, "Comments", 14, Ui.TEXT, true);
        card.addView(commentsPreviewTitle);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(this, 6), 0, 0);
        commentsPreviewAvatar = new AvatarView(this);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 28), Ui.dp(this, 28));
        avatarParams.setMargins(0, 0, Ui.dp(this, 10), 0);
        row.addView(commentsPreviewAvatar, avatarParams);
        commentsPreviewText = Ui.text(this, "Loading comments...", 13,
                Ui.TEXT_SECONDARY, false);
        commentsPreviewText.setMinLines(2);
        commentsPreviewText.setMaxLines(2);
        commentsPreviewText.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        row.addView(commentsPreviewText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row, rowParams);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(Ui.dp(this, 16), Ui.dp(this, 2),
                Ui.dp(this, 16), Ui.dp(this, 8));
        card.setLayoutParams(cardParams);
        // Populate from stored state first: the card may be built
        // after comments already loaded (or failed), and must never
        // sit on "Loading comments..." forever.
        refreshCommentsPreview();
        if (!commentsLoaded && !commentsLoading && !commentsLoadFailed) {
            loadComments(null);
        }
        return card;
    }

    /** Paint the below-player comments preview from stored state. */
    private void refreshCommentsPreview() {
        if (commentsPreviewTitle == null || commentsPreviewText == null) {
            return;
        }
        if (!commentsLoaded && commentsPreviewBody.isEmpty()
                && videoId != null) {
            // Prefetch may have finished before this card was built
            // or refreshed: paint from cache synchronously instead
            // of waiting for a callback that already fired.
            CommentsPage cached = InnerTube.cachedComments(videoId);
            if (cached != null) {
                applyFirstCommentsPage(cached);
            }
        }
        commentsPreviewTitle.setText(commentsPreviewCount.isEmpty()
                ? "Comments"
                : "Comments \u00b7 " + commentsPreviewCount);
        if (commentsLoadFailed) {
            commentsPreviewText.setText(
                    "Could not load comments. Tap to retry.");
            return;
        }
        if (!commentsPreviewBody.isEmpty()) {
            commentsPreviewText.setText(commentsPreviewBody);
            if (commentsPreviewAvatar != null) {
                commentsPreviewAvatar.setInitial(commentsPreviewAuthor);
                if (!commentsPreviewAvatarUrl.isEmpty()) {
                    ThumbLoader.get(this).load(commentsPreviewAvatar,
                            commentsPreviewAvatarUrl, Ui.dp(this, 84));
                }
            }
        } else if (!commentsLoading && commentsLoaded) {
            commentsPreviewText.setText("No comments yet.");
        } else {
            commentsPreviewText.setText("Loading comments...");
        }
    }

    /** Indian short format (1.2Cr / 3.4L) when region is India. */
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
        String text = String.format(Locale.US, "%.1f", value);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2)
                : text;
    }

    /**
     * Below-video essentials only (reference): Like, Dislike, Save,
     * Download, Share. Every other player option lives in the gear
     * Player Settings sheet — nothing scattered below the video.
     */
    private LinearLayout buildBelowChips() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 2), Ui.dp(this, 12),
                Ui.dp(this, 8));
        LinearLayout row = chipRow();
        likeButton = addChip(row, "Like", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleLike();
            }
        }, true);
        dislikeButton = addChip(row, "Dislike", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleDislike();
            }
        });
        addChip(row, "Save", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSavePicker();
            }
        });
        addChip(row, "Download", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDownloadPicker();
            }
        });
        addChip(row, "Share", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareVideo();
            }
        });
        refreshEngagementChips();
        bar.addView(wrapRow(row));
        return bar;
    }

    private LinearLayout chipRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        return row;
    }

    /** Phone rows scroll sideways; TV rows are fixed and fully visible. */
    private View wrapRow(LinearLayout row) {
        if (tv) {
            return row;
        }
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFocusable(false);
        scroll.setHorizontalScrollBarEnabled(false);
        // Fade the trailing edge so a half-visible chip reads as
        // "scroll for more", not as a broken cut-off.
        scroll.setHorizontalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(Ui.dp(this, 24));
        scroll.setClipToPadding(false);
        scroll.addView(row);
        return scroll;
    }

    private static int chipIcon(String label) {
        if (label.startsWith("Quality")) return IconButton.QUALITY;
        if ("CC".equals(label)) return IconButton.SUBTITLES;
        if ("Audio".equals(label)) return IconButton.AUDIO;
        if ("Fullscreen".equals(label)) return IconButton.FULLSCREEN;
        if ("Download".equals(label)) return IconButton.DOWNLOAD;
        if ("Speed".equals(label)) return IconButton.SPEED;
        if ("PiP".equals(label)) return IconButton.PIP;
        if ("Share".equals(label)) return IconButton.SHARE;
        if ("Like".equals(label)) return IconButton.LIKE;
        if ("Dislike".equals(label)) return IconButton.DISLIKE;
        if ("Subscribe".equals(label)) return IconButton.BELL;
        if ("Queue".equals(label)) return IconButton.QUEUE;
        if ("Save".equals(label)) return IconButton.SAVE;
        if ("Chapters".equals(label)) return IconButton.CHAPTERS;
        if ("Resize".equals(label)) return IconButton.RESIZE;
        if ("Loop".equals(label)) return IconButton.LOOP;
        if ("Sleep".equals(label)) return IconButton.SLEEP;
        if ("Equalizer".equals(label)) return IconButton.EQUALIZER;
        if ("Transcript".equals(label)) return IconButton.TRANSCRIPT;
        if ("Live chat".equals(label)) return IconButton.LIVE;
        if ("Clip".equals(label)) return IconButton.CLIP;
        if ("Cast".equals(label)) return IconButton.CAST;
        if ("Write comment".equals(label)) return IconButton.PLUS;
        if ("Comments".equals(label)) return IconButton.COMMENTS;
        if ("Description".equals(label)) return IconButton.DESCRIPTION;
        return IconButton.PLAY;
    }

    private Button addChip(LinearLayout row, String label,
                           View.OnClickListener listener) {
        return addChip(row, label, listener, false);
    }

    private Button addChip(LinearLayout row, String label,
                           View.OnClickListener listener, boolean first) {
        Button button = Ui.buttonWithIcon(this, label, chipIcon(label));
        button.setOnClickListener(listener);
        if (first) {
            row.addView(button);
        } else {
            addSpaced(row, button);
        }
        return button;
    }

    private LinearLayout buildUpNextPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xF2161616);
        panel.setPadding(Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 12));
        TextView heading = Ui.text(this, "Up Next", 20, Ui.TEXT, true);
        heading.setPadding(Ui.dp(this, 8), 0, 0, Ui.dp(this, 10));
        panel.addView(heading);
        upNextEmptyView = Ui.text(this, "Loading suggestions...",
                16, Ui.TEXT_SECONDARY, false);
        upNextEmptyView.setPadding(Ui.dp(this, 8), Ui.dp(this, 8),
                Ui.dp(this, 8), Ui.dp(this, 8));
        upNextEmptyView.setVisibility(View.GONE);
        upNextEmptyView.setClickable(true);
        upNextEmptyView.setFocusable(true);
        upNextEmptyView.setBackground(
                Ui.focusableBackground(this, Ui.SURFACE, 12));
        upNextEmptyView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                upNextEmptyView.setText("Loading suggestions...");
                loadUpNext();
            }
        });
        panel.addView(upNextEmptyView);
        upNextList = buildUpNextList(null);
        panel.addView(upNextList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return panel;
    }

    private LinearLayout buildDescriptionPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xF2161616);
        panel.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 16));
        panel.addView(Ui.text(this, "Description", 20, Ui.TEXT, true));
        descriptionPanelScroll = new ScrollView(this);
        descriptionPanelScroll.setFocusable(true);
        descriptionPanelScroll.setBackground(
                Ui.focusableBackground(this, Ui.SURFACE, 12));
        descriptionView = Ui.text(this, descriptionText(), 16, Ui.TEXT, false);
        descriptionView.setPadding(Ui.dp(this, 8), Ui.dp(this, 12),
                Ui.dp(this, 8), Ui.dp(this, 12));
        descriptionPanelScroll.addView(descriptionView);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        panel.addView(descriptionPanelScroll, scrollParams);
        Button close = Ui.button(this, "Close");
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleDescriptionPanel(false);
            }
        });
        panel.addView(close);
        return panel;
    }

    private ListView buildUpNextList(View header) {
        ListView list = new ListView(this);
        list.setBackgroundColor(Ui.BG);
        list.setCacheColorHint(0);
        list.setFastScrollEnabled(false);
        if (header != null) {
            // Header must be added before the adapter; it scrolls
            // with the rows as one list under the pinned player.
            list.addHeaderView(header, null, false);
        }
        list.setAdapter(upNextAdapter);
        list.setSelector(Ui.focusRing(this));
        list.setDrawSelectorOnTop(true);
        list.setDivider(Ui.color(Ui.SURFACE));
        list.setDividerHeight(1);
        list.setFocusable(true);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view,
                                             int state) {
            }

            @Override
            public void onScroll(AbsListView view, int first,
                                 int visible, int total) {
                if (total > 0 && first + visible >= total - 4) {
                    loadMoreUpNext(false);
                }
            }
        });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                int index = position - ((ListView) parent)
                        .getHeaderViewsCount();
                if (index >= 0 && index < upNextAdapter.getCount()) {
                    openVideo(upNextAdapter.getItem(index));
                }
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view,
                                           int position, long id) {
                int index = position - ((ListView) parent)
                        .getHeaderViewsCount();
                if (index < 0 || index >= upNextAdapter.getCount()) {
                    return false;
                }
                showVideoMenu(upNextAdapter.getItem(index));
                return true;
            }
        });
        return list;
    }

    private LinearLayout buildErrorBox() {
        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER);
        errorBox.setBackgroundColor(0xE6000000);
        errorBox.setPadding(Ui.dp(this, 32), Ui.dp(this, 24), Ui.dp(this, 32), Ui.dp(this, 24));
        errorText = Ui.text(this, "", 16, Ui.TEXT, false);
        errorText.setGravity(Gravity.CENTER);
        errorBox.addView(errorText);
        Button retry = Ui.buttonWithIcon(this, "Retry", IconButton.LOOP);
        retry.setTag("retry");
        LinearLayout.LayoutParams retryParams = wrap();
        retryParams.gravity = Gravity.CENTER_HORIZONTAL;
        retryParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        errorBox.addView(retry, retryParams);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                retry();
            }
        });
        Button auto = Ui.button(this, "Play in Auto quality");
        auto.setTag("auto");
        LinearLayout.LayoutParams autoParams = wrap();
        autoParams.gravity = Gravity.CENTER_HORIZONTAL;
        autoParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        errorBox.addView(auto, autoParams);
        auto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                retryInAuto();
            }
        });
        Button diagnostics = Ui.button(this, "Save diagnostics");
        diagnostics.setTag("diagnostics");
        LinearLayout.LayoutParams diagnosticsParams = wrap();
        diagnosticsParams.gravity = Gravity.CENTER_HORIZONTAL;
        diagnosticsParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        errorBox.addView(diagnostics, diagnosticsParams);
        diagnostics.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveDiagnostics();
            }
        });
        errorBox.setVisibility(View.GONE);
        return errorBox;
    }

    // -------------------------------------------------------------- behaviour

    private void togglePlay() {
        if (player == null) {
            return;
        }
        if (player.getPlayWhenReady()) {
            player.pause();
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                    "Watch paused by user");
        } else {
            if (ended) {
                ended = false;
                player.seekTo(0);
            }
            player.play();
        }
        syncOverlayPlaying();
    }

    private void toggleDescription() {
        if (tv) {
            toggleDescriptionPanel(descriptionPanel.getVisibility() != View.VISIBLE);
            return;
        }
        descriptionOpen = !descriptionOpen;
        if (descriptionBox != null) {
            applyDescriptionText();
            descriptionBox.setVisibility(descriptionOpen ? View.VISIBLE : View.GONE);
        }
    }

    private void toggleDescriptionPanel(boolean show) {
        if (descriptionPanel == null) {
            return;
        }
        descriptionPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            applyDescriptionText();
            setControlsVisible(true);
            handler.removeCallbacks(hideControls);
            descriptionPanelScroll.scrollTo(0, 0);
            descriptionPanelScroll.requestFocus();
        } else {
            setControlsVisible(true);
            if (overlayView != null) {
                focusPlay();
            }
            scheduleHideControls();
        }
    }

    private void toggleUpNextPanel(boolean show) {
        if (upNextPanel == null) {
            return;
        }
        upNextPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            setControlsVisible(true);
            handler.removeCallbacks(hideControls);
            boolean empty = upNextAdapter == null
                    || upNextAdapter.getCount() == 0;
            if (upNextEmptyView != null) {
                upNextEmptyView.setVisibility(
                        empty ? View.VISIBLE : View.GONE);
            }
            if (empty) {
                loadUpNext();
            }
            upNextList.setSelection(0);
            upNextList.requestFocus();
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("TV Up Next panel opened, items="
                            + (upNextAdapter == null ? 0
                                    : upNextAdapter.getCount()));
        } else {
            setControlsVisible(true);
            focusPlay();
            scheduleHideControls();
        }
    }

    /** Bottom overlay bar height in dp (see buildOverlay budget). */
    private int bottomBarHeightDp() {
        return tv ? 72 : 58;
    }

    /**
     * Caption bottom margin: clear of the bottom bar (+8dp) while the
     * overlay is up; drops to near the bottom edge when it hides.
     */
    private int captionBottomMarginDp(boolean overlayUp) {
        return overlayUp ? bottomBarHeightDp() + (tv ? 10 : 8)
                : (tv ? 24 : 16);
    }

    private void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        if (markersLayer != null
                && markersLayer.getChildCount() > 0) {
            markersLayer.setVisibility(visible && !inPip
                    ? View.VISIBLE : View.GONE);
        }
        if (captionView != null
                && captionView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams captionParams =
                    (FrameLayout.LayoutParams) captionView.getLayoutParams();
            captionParams.bottomMargin =
                    Ui.dp(this, captionBottomMarginDp(visible));
            captionView.setLayoutParams(captionParams);
        }
        int visibility = visible ? View.VISIBLE : View.INVISIBLE;
        if (overlayView != null) {
            overlayView.setVisibility(visibility);
        }
        if (tv && visible && overlayView != null) {
            // Controls up means the ring is visible and owns the
            // remote, wherever focus drifted before (dialog
            // dismiss, Skip button expiring, error retry, panel
            // close). Panels/error keep their own focus.
            View focus = getCurrentFocus();
            boolean panelFocus = isDescendant(focus, upNextPanel)
                    || isDescendant(focus, descriptionPanel)
                    || isDescendant(focus, commentsPanel)
                    || isDescendant(focus, errorBox)
                    || focus == sponsorButton;
            if (!panelFocus) {
                overlayView.grabFocus();
            }
        }
        if (tv && !visible) {
            // An INVISIBLE focused view (or stray focus on the
            // player frame / Skip button) swallows D-pad focus
            // with no ring anywhere; release it so the
            // hidden-overlay key handling owns the remote until
            // controls return.
            View focus = getCurrentFocus();
            if (focus != null && (focus == overlayView
                    || focus == playerFrame
                    || focus == sponsorButton)) {
                focus.clearFocus();
            }
        }
        View root = findViewById(android.R.id.content);
        if (root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0) {
            View content = ((ViewGroup) root).getChildAt(0);
            if (content.getTag() instanceof View) {
                ((View) content.getTag()).setVisibility(visibility);
            }
        }
    }

    private void scheduleHideControls() {
        handler.removeCallbacks(hideControls);
        handler.postDelayed(hideControls, 2500);
    }

    private void updateProgress() {
        if (player == null) {
            return;
        }
        long duration = player.getDuration();
        long position = player.getCurrentPosition();
        if (duration > 0 && duration != C.TIME_UNSET) {
            if (overlayView != null && !scrubbing
                    && controlsVisible) {
                // The drawn seek bar advances with playback; while
                // scrubbing the finger owns the thumb and time pill.
                overlayView.setProgress(
                        position / (float) duration,
                        player.getBufferedPosition() / (float) duration);
                overlayView.setTimeText(Ui.formatTime(position) + " / "
                        + Ui.formatTime(duration));
            }
            if (progressLine != null && playerFrame != null
                    && (!tv || controlsVisible)
                    && playerFrame.getWidth() > 0) {
                // Slim line on the surface's bottom edge (not the
                // frame's, which can be a black letterbox bar).
                int surfaceWidth = overlaySurfaceWidth > 0
                        ? Math.min(overlaySurfaceWidth,
                                playerFrame.getWidth())
                        : playerFrame.getWidth();
                int surfaceHeight = overlaySurfaceHeight > 0
                        ? Math.min(overlaySurfaceHeight,
                                playerFrame.getHeight())
                        : playerFrame.getHeight();
                float fraction = Math.max(0, Math.min(1f,
                        position / (float) duration));
                FrameLayout.LayoutParams params =
                        (FrameLayout.LayoutParams)
                                progressLine.getLayoutParams();
                int leftMargin = (playerFrame.getWidth()
                        - surfaceWidth) / 2;
                int bottomMargin = (playerFrame.getHeight()
                        - surfaceHeight) / 2;
                if (params.width != surfaceWidth
                        || params.leftMargin != leftMargin
                        || params.bottomMargin != bottomMargin) {
                    params.width = surfaceWidth;
                    params.leftMargin = leftMargin;
                    params.bottomMargin = bottomMargin;
                    progressLine.setLayoutParams(params);
                }
                // Transform, not layout: a LayoutParams change
                // 4x/second forced a full page relayout and a
                // composite over the video surface every tick.
                progressLine.setPivotX(0f);
                progressLine.setScaleX(Math.max(0.001f, fraction));
                // Slim line stays when the overlay auto-hides; the
                // full seek bar replaces it while controls are up.
                progressLine.setVisibility(controlsVisible
                        ? View.INVISIBLE : View.VISIBLE);
            }
        }
    }

    private void fitSurface(int videoWidth, int videoHeight, float pixelRatio) {
        if (inPip) {
            // PiP window aspect already matches the video; the surface
            // fills the bare container, nothing to fit.
            return;
        }
        if (videoWidth <= 0 || videoHeight <= 0 || playerFrame == null) {
            return;
        }
        int frameWidth = playerFrame.getWidth();
        int frameHeight = playerFrame.getHeight();
        if (frameWidth <= 0 || frameHeight <= 0) {
            playerFrame.post(new Runnable() {
                @Override
                public void run() {
                    if (player == null) {
                        return;
                    }
                    VideoSize size = player.getVideoSize();
                    fitSurface(size.width, size.height, size.pixelWidthHeightRatio);
                }
            });
            return;
        }
        float aspect = videoWidth * pixelRatio / videoHeight;
        int[] box = surfaceSizeForMode(aspect, frameWidth,
                frameHeight, resizeMode);
        int width = box[0];
        int height = box[1];
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
        params.gravity = Gravity.CENTER;
        surfaceView.setLayoutParams(params);
        if (posterView != null) {
            // Poster covers the picture box, not the whole frame:
            // a full-frame centre-crop stretched portrait/square
            // posters across the letterbox.
            FrameLayout.LayoutParams posterParams =
                    new FrameLayout.LayoutParams(width, height);
            posterParams.gravity = Gravity.CENTER;
            posterView.setLayoutParams(posterParams);
        }
        overlaySurfaceWidth = width;
        overlaySurfaceHeight = height;
        layoutOverlayToSurface();
        rebuildSponsorMarkers();
        surfaceView.post(new Runnable() {
            @Override
            public void run() {
                applyZoomTransform();
            }
        });
    }

    private void refitSurface() {
        if (player == null) {
            return;
        }
        VideoSize size = player.getVideoSize();
        if (size.width > 0) {
            // Frame size settles after layout; fit again next frame.
            playerFrame.post(new Runnable() {
                @Override
                public void run() {
                    VideoSize current = player.getVideoSize();
                    fitSurface(current.width, current.height,
                            current.pixelWidthHeightRatio);
                }
            });
        }
    }

    // ------------------------------------------------------------- fullscreen

    private void enterFullscreen() {
        if (tv || fullscreen) {
            return;
        }
        fullscreen = true;
        // Portrait video fullscreens in portrait; forcing landscape
        // letterboxed it into a thin strip.
        VideoSize size = player == null ? null : player.getVideoSize();
        boolean portraitVideo = size != null && size.width > 0
                && size.height > size.width;
        setRequestedOrientation(portraitVideo
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        detachPlayerFrame();
        ViewGroup.LayoutParams frameParams = playerFrame.getLayoutParams();
        playerFrame.setLayoutParams(matchParent());
        root.addView(playerFrame, matchParent());

        setContentView(root);
        applyImmersive(true);
        rebuildOverlay();
        scheduleHideControls();
        refitSurface();
        // Orientation settles after the window turns; rebuild once
        // more so the overlay/bottom bar sit on the real frame.
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (fullscreen) {
                    rebuildOverlay();
                    refitSurface();
                }
            }
        }, 350);
    }

    private void exitFullscreen() {
        if (!fullscreen) {
            return;
        }
        fullscreen = false;
        applyImmersive(false);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        View root = buildPhoneLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        rebuildOverlay();
        setControlsVisible(true);
        refitSurface();
    }

    private void applyImmersive(boolean immersive) {
        View decor = getWindow().getDecorView();
        if (immersive) {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    /**
     * Main-app PiP method (PictureInPictureHelper/PipModeHandler in
     * YouGlideTube): the activity content view is NEVER swapped and
     * the SurfaceView is NEVER reparented. Params (aspect, source
     * rect, auto-enter, actions) are kept current while playing;
     * entering PiP only hides every non-video view in place, so the
     * window the system shrinks already contains only the picture.
     * The old Lite swap (setContentView + reparent surface, enter
     * next frame) is what Samsung snapshotted as the squeezed watch
     * UI - title/views/Up Next - in the PiP window.
     */
    private void enterPip() {
        if (tv || collapsingToMini || isInPictureInPictureMode()
                || pipEnterPending) {
            return;
        }
        pipEnterPending = true;
        dismissDownloadDialog();
        // Params first, while the surface rect is still the video
        // rect in the watch layout (sourceRectHint for the shrink
        // transition), then hide everything but the picture, force
        // a layout pass, and enter in the same frame.
        final PictureInPictureParams params = buildPipParams();
        // Main-app recipe: do NOT hide UI before enter. Hiding first
        // makes the system snapshot the shrunken layout; with
        // seamless resize off it crossfades from sourceRectHint
        // (the video rect), and onPictureInPictureModeChanged hides
        // every non-video view once PiP is real.
        logPipCensus("manual enter");
        attemptPipEnter(params, 0);
    }

    private void attemptPipEnter(final PictureInPictureParams params,
                                 final int attempt) {
        boolean entered = false;
        String failure = "";
        try {
            entered = enterPictureInPictureMode(params);
        } catch (Exception e) {
            failure = " error=" + e;
        }
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                .log("PiP entered=" + entered + " attempt=" + attempt
                        + " focus=" + hasWindowFocus()
                        + " multiWindow=" + isInMultiWindowMode()
                        + " pipMode=" + pipAppOpMode() + failure);
        if (entered) {
            pipEnterPending = false;
            return;
        }
        if (attempt < 3 && !isFinishing() && !isDestroyed()) {
            final int next = attempt + 1;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isInPictureInPictureMode()) {
                        // Same params: source rect must stay the
                        // pre-hide video rect.
                        attemptPipEnter(params, next);
                    } else {
                        pipEnterPending = false;
                    }
                }
            }, attempt == 0 ? 350 : 700);
            return;
        }
        pipEnterPending = false;
        restorePipUi();
        Ui.safeToast(WatchActivity.this,
                "Picture-in-picture is not available here",
                android.widget.Toast.LENGTH_SHORT);
    }

    /**
     * Hide every non-video view in place and expand the player
     * frame to the whole window. Surface, player and position are
     * untouched - no reparent, no setContentView, no surface
     * destroy/recreate for the system to snapshot wrongly.
     */
    private void applyPipUi() {
        if (pipUiApplied || surfaceView == null) {
            return;
        }
        pipUiApplied = true;
        inPip = true;
        pipFromFullscreen = fullscreen;
        // Generic video-only guarantee: hide EVERY visible view that
        // is not the surface or one of its ancestors, whatever the
        // current layout (portrait/fullscreen/scroll) contains. The
        // named hides below are then just belt-and-braces.
        pipHiddenViews.clear();
        java.util.Set<View> keep = new java.util.HashSet<View>();
        View node = surfaceView;
        while (node != null) {
            keep.add(node);
            android.view.ViewParent parent = node.getParent();
            node = parent instanceof View ? (View) parent : null;
        }
        hideNonVideoViews(getWindow().getDecorView(), keep);
        hideForPip(watchInfoView);
        hideForPip(controlsBar);
        hideForPip(commentsPreviewCardView);
        hideForPip(upNextColumn);
        hideForPip(commentsPanel);
        hideForPip(errorBox);
        hideForPip(overlayView);
        hideForPip(captionView);
        hideForPip(gestureView);
        hideForPip(posterView);
        hideForPip(spinner);
        hideForPip(progressLine);
        hideForPip(liveBadge);
        hideForPip(sponsorButton);
        hideForPip(markersLayer);
        if (watchRoot != null) {
            watchRoot.setBackgroundColor(Color.BLACK);
        }
        if (leftColumn != null
                && leftColumn.getLayoutParams()
                        instanceof LinearLayout.LayoutParams) {
            leftColumn.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (playerFrame != null) {
            if (playerFrame.getLayoutParams()
                    instanceof LinearLayout.LayoutParams) {
                playerFrame.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            } else {
                playerFrame.setLayoutParams(matchParent());
            }
            playerFrame.setBackgroundColor(Color.BLACK);
        }
        surfaceView.setLayoutParams(matchParent());
        surfaceView.setVisibility(View.VISIBLE);
        // Complete a layout pass NOW so the window content the
        // system shrinks is already video-only.
        View decor = getWindow().getDecorView();
        decor.requestLayout();
        int w = decor.getWidth();
        int h = decor.getHeight();
        if (w > 0 && h > 0) {
            decor.measure(
                    View.MeasureSpec.makeMeasureSpec(w,
                            View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h,
                            View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, w, h);
        }
        decor.invalidate();
    }

    private void hideForPip(View view) {
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    private void hideNonVideoViews(View view, java.util.Set<View> keep) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (!keep.contains(view)) {
            pipHiddenViews.add(view);
            view.setVisibility(View.GONE);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                hideNonVideoViews(group.getChildAt(i), keep);
            }
        }
    }

    /** Visible-view census so Diagnostics proves PiP content. */
    private void logPipCensus(String when) {
        int[] counts = new int[3];
        census(getWindow().getDecorView(), counts);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "PiP census " + when + ": visibleViews=" + counts[0]
                        + " visibleText=" + counts[1]
                        + " surfaceVisible=" + (surfaceView != null
                                && surfaceView.getVisibility()
                                        == View.VISIBLE)
                        + " surfaceParent=" + (surfaceView == null
                                || surfaceView.getParent() == null
                                ? "none"
                                : surfaceView.getParent().getClass()
                                        .getSimpleName()));
    }

    private void census(View view, int[] counts) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        counts[0]++;
        if (view instanceof android.widget.TextView
                && ((android.widget.TextView) view).getText() != null
                && ((android.widget.TextView) view).getText().length() > 0) {
            counts[1]++;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                census(group.getChildAt(i), counts);
            }
        }
    }

    /**
     * Back from PiP: rebuild the watch layout around the SAME
     * playerFrame/surface (detachPlayerFrame in buildPhoneLayout
     * moves the frame, never the surface out of it).
     */
    private void restorePipUi() {
        pipEnterPending = false;
        if (!pipUiApplied) {
            return;
        }
        pipUiApplied = false;
        inPip = false;
        logPipCensus("restore");
        if (pipFromFullscreen) {
            pipFromFullscreen = false;
            for (View hidden : pipHiddenViews) {
                hidden.setVisibility(View.VISIBLE);
            }
            pipHiddenViews.clear();
            if (overlayView != null) {
                overlayView.setVisibility(View.VISIBLE);
            }
            if (posterView != null && player != null
                    && !player.isPlaying()) {
                posterView.setVisibility(View.VISIBLE);
            }
            rebuildOverlay();
            setControlsVisible(true);
            scheduleHideControls();
            refitSurface();
            updatePipParams();
            return;
        }
        fullscreen = false;
        applyImmersive(false);
        View root = buildPhoneLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        rebuildOverlay();
        setControlsVisible(true);
        scheduleHideControls();
        refitSurface();
        updatePipParams();
    }

    /**
     * PiP shows ONLY the video: source-rect hint is the surface bounds
     * (so the transition crops to the picture, not the whole watch UI),
     * aspect ratio is the real video ratio clamped to PiP limits,
     * auto-enter on Home while playing (API 31+), and the PiP window
     * gets Previous / Play-Pause / Next remote actions.
     */
    private String pipAppOpMode() {
        try {
            android.app.AppOpsManager ops = (android.app.AppOpsManager)
                    getSystemService(APP_OPS_SERVICE);
            int mode = ops.checkOpNoThrow(
                    android.app.AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                    android.os.Process.myUid(), getPackageName());
            return String.valueOf(mode);
        } catch (Exception e) {
            return "?";
        }
    }

    private PictureInPictureParams buildPipParams() {
        Rational ratio = new Rational(16, 9);
        if (player != null) {
            VideoSize size = player.getVideoSize();
            if (size != null && size.width > 0 && size.height > 0) {
                float aspect = size.width * size.pixelWidthHeightRatio / size.height;
                aspect = Math.max(0.42f, Math.min(2.39f, aspect));
                ratio = new Rational(Math.round(aspect * 100), 100);
            }
        }
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(ratio);
        if (surfaceView != null && !inPip) {
            Rect rect = new Rect();
            if (surfaceView.getGlobalVisibleRect(rect) && rect.width() > 0) {
                builder.setSourceRectHint(rect);
            }
        }
        boolean playing = player != null && player.isPlaying();
        java.util.List<RemoteAction> actions = new ArrayList<RemoteAction>();
        actions.add(new RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                "Previous", "Previous video",
                PlaybackService.actionIntent(this, PlaybackService.ACTION_PREVIOUS)));
        actions.add(new RemoteAction(
                Icon.createWithResource(this, playing
                        ? android.R.drawable.ic_media_pause
                        : android.R.drawable.ic_media_play),
                playing ? "Pause" : "Play", playing ? "Pause" : "Play",
                PlaybackService.actionIntent(this, PlaybackService.ACTION_PLAY_PAUSE)));
        actions.add(new RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_next),
                "Next", "Next video",
                PlaybackService.actionIntent(this, PlaybackService.ACTION_NEXT)));
        builder.setActions(actions);
        if (Build.VERSION.SDK_INT >= 31) {
            // Main-app method: auto-enter ON while playing (system
            // shrinks from sourceRectHint), seamless resize OFF so
            // the transition crossfades instead of scaling a
            // snapshot of the whole watch UI. onUserLeaveHint hides
            // the non-video views before the transition completes.
            // NEVER auto-enter: with separate Watch/Main activities,
            // auto-enter hijacks Back-to-miniplayer - finishing Watch
            // shrank it into a floating PiP over the feed instead of
            // docking (user screenshot 2026-12-17). Main app is one
            // activity and defaults auto-PiP off; here PiP is manual
            // only (PiP button / Home via onUserLeaveHint).
            builder.setAutoEnterEnabled(false);
            builder.setSeamlessResizeEnabled(false);
        }
        return builder.build();
    }

    private void updatePipParams() {
        if (tv || Build.VERSION.SDK_INT < 26) {
            return;
        }
        try {
            setPictureInPictureParams(buildPipParams());
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------- background playback

    /** Pushes title/channel/state/artwork to the media notification. */
    private void updateNotification() {
        if (tv || player == null
                || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        PlaybackService.update(this, videoId, title, channel, channelId,
                channelAvatar, player.isPlaying(), player.getCurrentPosition(),
                player.getDuration(), artwork);
    }

    private void fetchArtwork() {
        if (tv || videoId == null || videoId.isEmpty()) {
            return;
        }
        final String id = videoId;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.net.HttpURLConnection connection =
                            (java.net.HttpURLConnection) new java.net.URL(
                                    "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg")
                                    .openConnection();
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(10000);
                    java.io.InputStream in = connection.getInputStream();
                    final Bitmap bitmap = BitmapFactory.decodeStream(in);
                    in.close();
                    if (bitmap != null && id.equals(videoId)) {
                        artwork = bitmap;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                updateNotification();
                            }
                        });
                    }
                } catch (Exception ignored) {
                    // Notification simply shows without artwork.
                }
            }
        }).start();
    }

    // PlaybackService.Controller: notification / session / PiP actions.
    @Override
    public void playPausePressed() {
        togglePlay();
        updateNotification();
        updatePipParams();
    }

    @Override
    public void nextPressed() {
        playNext();
    }

    @Override
    public void previousPressed() {
        playPrevious();
    }

    @Override
    public void stopPressed() {
        // STOP releases the player and clears the session;
        // onSessionStopped finishes this page.
        PlaybackService.stopAll(this);
    }

    private void shareVideo() {
        final long position = player == null ? 0
                : player.getCurrentPosition();
        if (position < 5000 || liveMode) {
            shareLink(0);
            return;
        }
        List<String> labels = new ArrayList<String>();
        labels.add("Share video");
        labels.add("Share at " + Ui.formatTime(position));
        showListDialog("Share", labels, 0, new ListChoice() {
            @Override
            public void onChosen(int index) {
                shareLink(index == 1 ? position / 1000 : 0);
            }
        });
    }

    private void shareLink(long atSeconds) {
        internalNavigation = true;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, title);
        String url = "https://www.youtube.com/watch?v=" + videoId
                + (atSeconds > 0 ? "&t=" + atSeconds + "s" : "");
        intent.putExtra(Intent.EXTRA_TEXT, title + "\n" + url);
        try {
            startActivity(Intent.createChooser(intent, "Share video"));
        } catch (android.content.ActivityNotFoundException e) {
            copyShareLink(url);
        } catch (Exception e) {
            copyShareLink(url);
        }
    }

    private void copyShareLink(String url) {
        internalNavigation = false;
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText(
                            "video link", url));
        }
        Ui.safeToast(this, "Link copied", Toast.LENGTH_SHORT);
    }

    // --------------------------------------------------------------- gestures

    /**
     * Phone gestures on the video surface only: right-half vertical swipe
     * is volume, left-half is brightness, double-tap sides seek 10s,
     * single tap toggles play (or the fullscreen controls). The seek bar
     * and buttons live outside the surface, so nothing fights them.
     */
    /**
     * Player gestures, main-app concept hand-written: single tap
     * toggles controls, double-tap sides seek -/+10s, double-tap
     * centre toggles Fit/Zoom-fill, vertical swipe brightness
     * (left) / volume (right), long-press 2x while held, two-finger
     * pinch zoom 1-6x with resisted overshoot + pan (clamped to the
     * revealed area), release under 1.02x settles back to 1x, zoom
     * read-out pill ("1.5x"). One-finger drag pans while zoomed.
     */
    /** One gesture listener for surface + overlay: split instances
     *  each kept their own tap/pinch state and fought. */
    private GestureTouchListener gestureListener() {
        if (sharedGestureListener == null) {
            sharedGestureListener = new GestureTouchListener();
        }
        return sharedGestureListener;
    }

    private final class GestureTouchListener implements View.OnTouchListener {
        private float downX;
        private float downY;
        private float lastX;
        private float lastY;
        private long downTime;
        private int mode; // 0 undecided 1 volume 2 brightness 3 pinch 4 pan 5 long-press
        private int startVolume;
        private float startBrightness;
        private long lastTapTime;
        private float lastTapX;
        private float rawZoom = 1f;
        private float previousSpeed = 1f;
        private int zoomGeneration;
        private final ScaleGestureDetector pinch;
        private final Runnable singleTap = new Runnable() {
            @Override
            public void run() {
                setControlsVisible(!controlsVisible);
                if (controlsVisible) {
                    scheduleHideControls();
                }
            }
        };
        private final Runnable longPress = new Runnable() {
            @Override
            public void run() {
                if (mode == 0 && player != null && player.isPlaying()) {
                    mode = 5;
                    previousSpeed = player.getPlaybackParameters().speed;
                    player.setPlaybackSpeed(2f);
                    showGesture("2x");
                }
            }
        };

        GestureTouchListener() {
            pinch = new ScaleGestureDetector(WatchActivity.this,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScaleBegin(ScaleGestureDetector d) {
                            if (mode == 5 && player != null) {
                                // Pinch interrupts long-press 2x:
                                // restore the real speed first.
                                player.setPlaybackSpeed(previousSpeed);
                                hideGestureSoon();
                            }
                            mode = 3;
                            handler.removeCallbacks(longPress);
                            handler.removeCallbacks(singleTap);
                            rawZoom = zoomScale;
                            lastX = d.getFocusX();
                            lastY = d.getFocusY();
                            return true;
                        }

                        @Override
                        public boolean onScale(ScaleGestureDetector d) {
                            rawZoom = Math.max(0.6f, Math.min(8f,
                                    rawZoom * d.getScaleFactor()));
                            zoomScale = rawZoom < 1f
                                    ? 1f - (1f - rawZoom) * 0.35f
                                    : rawZoom > 6f
                                            ? 6f + (rawZoom - 6f) * 0.35f
                                            : rawZoom;
                            zoomOffsetX += d.getFocusX() - lastX;
                            zoomOffsetY += d.getFocusY() - lastY;
                            lastX = d.getFocusX();
                            lastY = d.getFocusY();
                            if (resizeMode == 2) {
                                resizeMode = 0;
                            }
                            applyZoomTransform();
                            showGesture(zoomLabel());
                            return true;
                        }

                        @Override
                        public void onScaleEnd(ScaleGestureDetector d) {
                            settleZoom();
                        }
                    });
        }

        private void settleZoom() {
            final int generation = ++zoomGeneration;
            final float fromScale = zoomScale;
            final float fromX = zoomOffsetX;
            final float fromY = zoomOffsetY;
            final float target = fromScale < 1.02f ? 1f
                    : Math.min(6f, fromScale);
            final float targetX = target <= 1f ? 0f : fromX;
            final float targetY = target <= 1f ? 0f : fromY;
            if (target == fromScale && targetX == fromX
                    && targetY == fromY) {
                hideGestureSoon();
                return;
            }
            android.animation.ValueAnimator animator =
                    android.animation.ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(220);
            animator.addUpdateListener(
                    new android.animation.ValueAnimator
                            .AnimatorUpdateListener() {
                        @Override
                        public void onAnimationUpdate(
                                android.animation.ValueAnimator a) {
                            if (generation != zoomGeneration) {
                                return;
                            }
                            float f = (Float) a.getAnimatedValue();
                            zoomScale = fromScale + (target - fromScale) * f;
                            zoomOffsetX = fromX + (targetX - fromX) * f;
                            zoomOffsetY = fromY + (targetY - fromY) * f;
                            applyZoomTransform();
                            showGesture(zoomLabel());
                        }
                    });
            animator.addListener(
                    new android.animation.AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(
                                android.animation.Animator a) {
                            if (generation == zoomGeneration) {
                                // Pinch may have left resize mode 2:
                                // refit so surface and mode agree.
                                refitSurface();
                            }
                        }
                    });
            animator.start();
            hideGestureSoon();
        }

        private void hideGestureSoon() {
            handler.removeCallbacks(hideGesture);
            handler.postDelayed(hideGesture, 700);
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            pinch.onTouchEvent(event);
            if (mode == 3) {
                if (event.getActionMasked() == MotionEvent.ACTION_UP
                        || event.getActionMasked()
                                == MotionEvent.ACTION_CANCEL) {
                    mode = 0;
                }
                return true;
            }
            AudioManager audio = (AudioManager) getSystemService(
                    Context.AUDIO_SERVICE);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = event.getX();
                    downY = lastY = event.getY();
                    downTime = System.currentTimeMillis();
                    mode = 0;
                    handler.postDelayed(longPress, 500);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getX() - downX;
                    float dy = downY - event.getY();
                    if (mode == 0 && zoomScale > 1.02f
                            && (Math.abs(dx) > Ui.dp(WatchActivity.this, 12)
                                    || Math.abs(dy)
                                            > Ui.dp(WatchActivity.this, 12))) {
                        mode = 4;
                        handler.removeCallbacks(longPress);
                    }
                    if (mode == 4) {
                        zoomOffsetX += event.getX() - lastX;
                        zoomOffsetY += event.getY() - lastY;
                        applyZoomTransform();
                        lastX = event.getX();
                        lastY = event.getY();
                        return true;
                    }
                    if (mode == 0 && Math.abs(dy) > Ui.dp(WatchActivity.this, 24)
                            && Math.abs(dy) > Math.abs(dx)) {
                        mode = downX > v.getWidth() / 2f ? 1 : 2;
                        handler.removeCallbacks(longPress);
                        if (mode == 1 && audio != null) {
                            startVolume = audio.getStreamVolume(
                                    AudioManager.STREAM_MUSIC);
                        } else {
                            float current = getWindow().getAttributes()
                                    .screenBrightness;
                            if (current < 0) {
                                try {
                                    current = Settings.System.getInt(
                                            getContentResolver(),
                                            Settings.System.SCREEN_BRIGHTNESS)
                                            / 255f;
                                } catch (Exception e) {
                                    current = 0.5f;
                                }
                            }
                            startBrightness = Math.max(0.01f,
                                    Math.min(1f, current));
                        }
                    }
                    if (mode == 1 && audio != null) {
                        int max = audio.getStreamMaxVolume(
                                AudioManager.STREAM_MUSIC);
                        float fraction = dy / Math.max(1, v.getHeight());
                        int target = Math.round(
                                startVolume + fraction * max * 1.2f);
                        target = Math.max(0, Math.min(max, target));
                        audio.setStreamVolume(
                                AudioManager.STREAM_MUSIC, target, 0);
                        showGesture("Volume "
                                + Math.round(target * 100f / max) + "%");
                        return true;
                    }
                    if (mode == 2) {
                        float fraction = dy / Math.max(1, v.getHeight());
                        float target = Math.max(0.01f,
                                Math.min(1f, startBrightness + fraction));
                        WindowManager.LayoutParams attrs =
                                getWindow().getAttributes();
                        attrs.screenBrightness = target;
                        getWindow().setAttributes(attrs);
                        showGesture("Brightness "
                                + Math.round(target * 100) + "%");
                        return true;
                    }
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    handler.removeCallbacks(longPress);
                    if (mode == 5) {
                        if (player != null) {
                            player.setPlaybackSpeed(previousSpeed);
                        }
                        hideGestureSoon();
                        mode = 0;
                        return true;
                    }
                    if (mode != 0) {
                        hideGestureSoon();
                        mode = 0;
                        return true;
                    }
                    long now = System.currentTimeMillis();
                    if (now - downTime > 350) {
                        return true;
                    }
                    if (now - lastTapTime < 300
                            && Math.abs(event.getX() - lastTapX)
                                    < Ui.dp(WatchActivity.this, 80)) {
                        handler.removeCallbacks(singleTap);
                        lastTapTime = 0;
                        float x = event.getX();
                        if (x < v.getWidth() / 3f) {
                            sponsorSkipper.noteUserSeek(Math.max(0,
                                    player.getCurrentPosition()
                                            - 10000));
                            player.seekBack();
                            showGesture("-10s");
                        } else if (x > v.getWidth() * 2f / 3f) {
                            sponsorSkipper.noteUserSeek(
                                    player.getCurrentPosition()
                                            + 10000);
                            player.seekForward();
                            showGesture("+10s");
                        } else {
                            // Centre double-tap: Fit <-> Zoom to fill.
                            resizeMode = resizeMode == 1 ? 0 : 1;
                            resetZoom();
                            showGesture(resizeMode == 1
                                    ? "Zoom to fill" : "Fit");
                            refitSurface();
                        }
                        hideGestureSoon();
                    } else {
                        lastTapTime = now;
                        lastTapX = event.getX();
                        handler.postDelayed(singleTap, 300);
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    private void showGesture(String text) {
        gestureView.setText(text);
        gestureView.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------- keys

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (event.getRepeatCount() > 0
                    && (code == KeyEvent.KEYCODE_DPAD_CENTER
                    || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                    || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    || code == KeyEvent.KEYCODE_MEDIA_PLAY
                    || code == KeyEvent.KEYCODE_MEDIA_PAUSE
                    || code == KeyEvent.KEYCODE_HEADSETHOOK)) {
                // Held Centre used to activate over and over
                // (play/pause flapping, dialogs reopening). Arrow
                // repeat stays: holding Left/Right keeps seeking.
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    || code == KeyEvent.KEYCODE_HEADSETHOOK) {
                togglePlay();
                setControlsVisible(true);
                scheduleHideControls();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
                if (player != null && !player.getPlayWhenReady()) {
                    togglePlay();
                }
                setControlsVisible(true);
                scheduleHideControls();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                if (player != null && player.getPlayWhenReady()) {
                    togglePlay();
                }
                setControlsVisible(true);
                scheduleHideControls();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                playNext();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                playPrevious();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
                stopPressed();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
                    || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                if (player != null) {
                    long target = Math.max(0,
                            player.getCurrentPosition()
                                    + (code == KeyEvent
                                            .KEYCODE_MEDIA_FAST_FORWARD
                                            ? 10000 : -10000));
                    sponsorSkipper.noteUserSeek(target);
                    player.seekTo(target);
                }
                setControlsVisible(true);
                scheduleHideControls();
                return true;
            }
            if (tv) {
                // The activity owns the remote during playback.
                // Keys used to depend on which view happened to
                // hold focus: at an overlay ring edge the overlay
                // returned false, Android focus search parked
                // focus on the full-screen player frame (clickable,
                // hence focusable, no visible ring), and every
                // later arrow did nothing while each press reset
                // the auto-hide timer, so the dead state lasted
                // as long as the user kept pressing. Now routing
                // depends only on panel/controls/ring state, and
                // every key below does its job every time.
                boolean panelOpen = upNextPanel != null
                        && upNextPanel.getVisibility() == View.VISIBLE;
                boolean descOpen = descriptionPanel != null
                        && descriptionPanel.getVisibility() == View.VISIBLE;
                boolean commentsShown = commentsPanel != null
                        && commentsPanel.getVisibility() == View.VISIBLE;
                boolean errorShown = errorBox != null
                        && errorBox.getVisibility() == View.VISIBLE;
                boolean arrow = code == KeyEvent.KEYCODE_DPAD_LEFT
                        || code == KeyEvent.KEYCODE_DPAD_RIGHT
                        || code == KeyEvent.KEYCODE_DPAD_UP
                        || code == KeyEvent.KEYCODE_DPAD_DOWN;
                boolean centre = code == KeyEvent.KEYCODE_DPAD_CENTER
                        || code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
                View focus = getCurrentFocus();
                if (errorShown && (arrow || centre)) {
                    if (!isDescendant(focus, errorBox)) {
                        View retry = errorBox.findViewWithTag("retry");
                        if (retry != null) {
                            retry.requestFocus();
                        }
                        return true;
                    }
                    if (arrow) {
                        // Trap focus inside the error box: walk its
                        // visible buttons, never out to the overlay
                        // hidden behind it.
                        String[] tags = {"retry", "auto",
                                "diagnostics"};
                        java.util.List<View> buttons =
                                new ArrayList<View>();
                        for (String tag : tags) {
                            View button =
                                    errorBox.findViewWithTag(tag);
                            if (button != null
                                    && button.getVisibility()
                                            == View.VISIBLE) {
                                buttons.add(button);
                            }
                        }
                        int at = buttons.indexOf(focus);
                        if (at >= 0 && !buttons.isEmpty()) {
                            int step = code
                                    == KeyEvent.KEYCODE_DPAD_DOWN
                                    || code
                                            == KeyEvent
                                                    .KEYCODE_DPAD_RIGHT
                                    ? 1 : -1;
                            int next = Math.max(0, Math.min(
                                    buttons.size() - 1, at + step));
                            buttons.get(next).requestFocus();
                        }
                        return true;
                    }
                    // Centre on a button: normal click below.
                } else if (panelOpen || descOpen || commentsShown) {
                    View panel = commentsShown ? commentsPanel
                            : descOpen ? descriptionPanel
                            : upNextPanel;
                    if ((arrow || centre)
                            && !isDescendant(focus, panel)) {
                        // Focus fell out of the panel (list
                        // refresh, dialog, auto-hide): put it
                        // back instead of walking the overlay
                        // ring hidden behind the panel.
                        View target = commentsShown ? commentsList
                                : descOpen ? descriptionPanelScroll
                                : upNextList;
                        if (target != null) {
                            target.requestFocus();
                        }
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (commentsShown) {
                            // Left closes comments only from the
                            // list itself or the leftmost sort
                            // chip. Mid-row (Newest chip, Post
                            // button, reply actions) Left is a
                            // normal focus move inside the panel.
                            if (focus == commentsList
                                    || focus == commentsPanel
                                    || focus == commentSortChips[0]) {
                                toggleComments(false);
                                return true;
                            }
                        } else if (descOpen) {
                            toggleDescriptionPanel(false);
                            return true;
                        } else {
                            toggleUpNextPanel(false);
                            return true;
                        }
                    }
                    if (arrow && focus != null
                            && (focus == commentsList
                            || focus == upNextList
                            || focus == descriptionPanelScroll)) {
                        // Lists/scroll keep Up/Down, but at the
                        // panel edges focus search would land on
                        // the overlay hidden behind the panel.
                        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            return true;
                        }
                        if (focus == upNextList
                                && code == KeyEvent.KEYCODE_DPAD_UP
                                && upNextList
                                        .getSelectedItemPosition()
                                        <= 0
                                && (upNextEmptyView == null
                                || upNextEmptyView.getVisibility()
                                        != View.VISIBLE)) {
                            return true;
                        }
                        if (focus == upNextList
                                && code == KeyEvent.KEYCODE_DPAD_DOWN
                                && upNextAdapter != null
                                && upNextAdapter.getCount() > 0
                                && upNextList
                                        .getSelectedItemPosition()
                                        >= upNextAdapter.getCount()
                                                - 1) {
                            // Still page in more at the bottom.
                            loadMoreUpNext(false);
                            return true;
                        }
                        if (focus == descriptionPanelScroll
                                && code
                                        == KeyEvent.KEYCODE_DPAD_UP) {
                            return true;
                        }
                    }
                    if (arrow && focus != null
                            && focus != commentsList
                            && focus != upNextList
                            && focus != descriptionPanelScroll
                            && !(focus instanceof
                                    android.widget.EditText)) {
                        // Contained focus search for chips/buttons/
                        // row actions: the next focus must stay in
                        // the panel, never escape behind it. Lists,
                        // the description scroll and the text field
                        // keep their own arrow handling below.
                        int direction = code
                                == KeyEvent.KEYCODE_DPAD_LEFT
                                ? View.FOCUS_LEFT
                                : code == KeyEvent.KEYCODE_DPAD_RIGHT
                                        ? View.FOCUS_RIGHT
                                        : code == KeyEvent
                                                .KEYCODE_DPAD_UP
                                                ? View.FOCUS_UP
                                                : View.FOCUS_DOWN;
                        View next = android.view.FocusFinder
                                .getInstance().findNextFocus(
                                        (ViewGroup) getWindow()
                                                .getDecorView(),
                                        focus, direction);
                        if (next != null
                                && isDescendant(next, panel)) {
                            next.requestFocus();
                        }
                        return true;
                    }
                    // Focus inside the panel: list/scroll keys
                    // work as before, below.
                } else if (arrow || centre) {
                    boolean sponsorShown = sponsorButton != null
                            && sponsorButton.getVisibility()
                                    == View.VISIBLE;
                    if (sponsorShown && focus == sponsorButton) {
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT
                                || code == KeyEvent.KEYCODE_DPAD_UP) {
                            setControlsVisible(true);
                            scheduleHideControls();
                            return true;
                        }
                        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                            toggleUpNextPanel(true);
                            return true;
                        }
                        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            return true;
                        }
                        // Centre clicks Skip, below.
                    } else if (!controlsVisible) {
                        // Hidden overlay: centre toggles play,
                        // left/right seek, up wakes controls on
                        // Play, down opens Up Next.
                        if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                            toggleUpNextPanel(true);
                            return true;
                        }
                        if (centre) {
                            togglePlay();
                        } else if (code
                                == KeyEvent.KEYCODE_DPAD_LEFT) {
                            if (player != null) {
                                player.seekBack();
                            }
                        } else if (code
                                == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            if (player != null) {
                                player.seekForward();
                            }
                        }
                        setControlsVisible(true);
                        if (code == KeyEvent.KEYCODE_DPAD_UP) {
                            focusPlay();
                        }
                        scheduleHideControls();
                        return true;
                    } else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                        // Down opens Up Next, like the official
                        // TV app. Only from the top row does it
                        // first step down to the centre cluster.
                        if (overlayView != null
                                && overlayView.isTopRowFocused()) {
                            overlayView.moveRing(0, 1);
                            scheduleHideControls();
                        } else {
                            toggleUpNextPanel(true);
                        }
                        return true;
                    } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
                        setControlsVisible(true);
                        if (overlayView != null) {
                            overlayView.moveRing(0, -1);
                        }
                        scheduleHideControls();
                        return true;
                    } else if (code == KeyEvent.KEYCODE_DPAD_LEFT
                            || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        int direction = code
                                == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                        if (direction > 0 && sponsorShown
                                && overlayView != null
                                && overlayView.focusAtRightEdge()) {
                            sponsorButton.requestFocus();
                            scheduleHideControls();
                            return true;
                        }
                        setControlsVisible(true);
                        if (overlayView == null
                                || overlayView.isPlayFocused()
                                || overlayView.isSeekFocused()) {
                            // On Play/seek bar, left/right seek.
                            if (player != null) {
                                if (direction < 0) {
                                    player.seekBack();
                                } else {
                                    player.seekForward();
                                }
                            }
                            if (overlayView != null) {
                                overlayView.grabFocus();
                            }
                        } else {
                            // On any other control, left/right
                            // walk the ring, clamped at edges.
                            overlayView.moveRing(direction, 0);
                        }
                        scheduleHideControls();
                        return true;
                    } else if (centre) {
                        setControlsVisible(true);
                        if (overlayView != null) {
                            overlayView.grabFocus();
                            overlayView.activateFocused();
                        } else {
                            togglePlay();
                        }
                        scheduleHideControls();
                        return true;
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event);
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

    @Override
    public void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Back pressed: fullscreen=" + fullscreen + " tv=" + tv
                        + " playing=" + (player != null
                                && player.isPlaying())
                        + " state=" + (player == null ? -1
                                : player.getPlaybackState()));
        if (fullscreen) {
            exitFullscreen();
            return;
        }
        if (tv && commentsPanel != null
                && commentsPanel.getVisibility() == View.VISIBLE) {
            toggleComments(false);
            return;
        }
        if (!tv && commentsOpen) {
            toggleComments(false);
            return;
        }
        if (tv && descriptionPanel != null
                && descriptionPanel.getVisibility() == View.VISIBLE) {
            toggleDescriptionPanel(false);
            return;
        }
        if (tv && upNextPanel != null && upNextPanel.getVisibility() == View.VISIBLE) {
            toggleUpNextPanel(false);
            return;
        }
        if (tv && controlsVisible) {
            setControlsVisible(false);
            return;
        }
        if (!tv) {
            collapseToMiniplayer();
            return;
        }
        finish();
    }

    /**
     * Back / collapse chevron on phone: dock into the miniplayer
     * (main-app method) instead of killing playback. The shared
     * player in PlaybackService keeps playing at the same position;
     * MainActivity shows it above the bottom nav while the user
     * scrolls. Only a dead/ended player finishes for real.
     */
    private void collapseToMiniplayer() {
        if (getIntent().getBooleanExtra(EXTRA_FROM_SHORTS, false)) {
            // Shorts is underneath: docking here leaked the
            // miniplayer onto Home and left Shorts black. Finish
            // plainly; Shorts rebuilds its player at the same
            // Short and position.
            PlaybackService.miniActive = false;
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                    "Back from Shorts-opened Watch: finish, no miniplayer");
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        if (player == null || ended
                || player.getPlaybackState() == Player.STATE_IDLE
                || player.getPlaybackState() == Player.STATE_ENDED
                || player.getPlayerError() != null) {
            finish();
            return;
        }
        collapsingToMini = true;
        dismissDownloadDialog();
        saveWatchCache();
        PlaybackService.miniActive = true;
        // Take the shared view out of this window; its
        // SurfaceTexture and last frame survive, Main reparents
        // the same view into the dock. Player output untouched.
        PlaybackService.detachVideoView("watch-collapse");
        // Kill any PiP params BEFORE finishing so the system cannot
        // turn this Back into a PiP shrink; dock only, never PiP.
        updatePipParams();
        updateNotification();
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Back -> miniplayer dock (PiP disabled), playing="
                        + player.isPlaying()
                        + " surface=" + (surfaceView == null ? "none"
                                : surfaceView.getWidth() + "x"
                                        + surfaceView.getHeight()));
        finish();
        // No activity animation: the default slide cross-faded
        // Home and Watch into a smeared double-exposure.
        overridePendingTransition(0, 0);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pipUiApplied || inPip || pipEnterPending
                || isInPictureInPictureMode()) {
            // PiP window bounds are landscape even from portrait:
            // rebuilding the phone layout here put the whole watch
            // UI (title/views/Up Next) squeezed inside the PiP
            // window. In PiP, only refit the picture.
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("Config change in PiP ignored, orientation="
                            + newConfig.orientation);
            refitSurface();
            return;
        }
        if (tv || fullscreen) {
            rebuildOverlay();
            refreshEngagementChips();
            refitSurface();
            return;
        }
        if (newConfig.orientation != layoutOrientation
                && newConfig.orientation != Configuration.ORIENTATION_UNDEFINED) {
            // Preserve what the rebuild would lose: the comment
            // draft (text + cursor) and list positions.
            if (commentField != null) {
                commentDraft = commentField.getText().toString();
            }
            int upNextPos = upNextList == null ? 0
                    : upNextList.getFirstVisiblePosition();
            int commentsPos = commentsList == null ? 0
                    : commentsList.getFirstVisiblePosition();
            View root = buildPhoneLayout();
            setContentView(root);
            Ui.applySystemBarInsets(root);
            if (commentField != null && !commentDraft.isEmpty()) {
                commentField.setText(commentDraft);
                commentField.setSelection(commentDraft.length());
            }
            if (upNextList != null && upNextPos > 0) {
                upNextList.setSelection(upNextPos);
            }
            if (commentsList != null && commentsPos > 0) {
                commentsList.setSelection(commentsPos);
            }
            rebuildOverlay();
            refreshEngagementChips();
            refreshCommentSortChips();
            refreshCommentsPreview();
            applyMetaToViews();
            updateQualityLabel(0);
            updateLiveBadge();
            refitSurface();
        } else {
            rebuildOverlay();
            refitSurface();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String newId = intent.getStringExtra(EXTRA_ID);
        if (newId != null && !newId.equals(videoId)) {
            liveHint = false;
            // Notification/miniplayer tap for a different video than
            // this page shows: same in-place switch as Up Next.
            switchVideo(newId,
                    intent.getStringExtra(EXTRA_TITLE),
                    intent.getStringExtra(EXTRA_CHANNEL),
                    intent.getStringExtra(EXTRA_CHANNEL_ID),
                    intent.getStringExtra(EXTRA_CHANNEL_AVATAR));
        }
        updateNotification();
    }

    @Override
    protected void onStart() {
        super.onStart();
        PlaybackService.controller = this;
        PlaybackService.watchHandler = this;
        PlaybackService.registerContext(this);
        if (player != null && surfaceView != null
                && playerFrame != null) {
            PlaybackService.attachVideoView(this, playerFrame,
                    surfaceView.getLayoutParams(), "watch-start");
        }
        updateNotification();
        updatePipParams();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!tv && player != null && !isInPictureInPictureMode()
                && !PlaybackService.miniActive) {
            // Background playback: keep the audio and the media
            // notification going. The shared texture stays bound;
            // it simply is not on screen.
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("Surface: watch stopped, texture kept");
            updateNotification();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Home/recents while playing on phone: shrink into PiP (the
        // media notification keeps running alongside). Internal
        // navigation (channel page, share sheet) must not trigger it.
        if (!tv && !internalNavigation && !collapsingToMini
                && !PlaybackService.miniActive && !isFinishing()
                && player != null && player.isPlaying()
                && !isInPictureInPictureMode()
                && getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getBoolean("pip_auto", true)) {
            // Home/recents only (Back sets collapsingToMini first and
            // never reaches here as PiP): manual enter after hiding
            // every non-video view, so PiP content is video-only.
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("Home -> PiP manual enter");
            enterPip();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
                                              Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (isInPictureInPictureMode) {
            pipWasInMode = true;
            saveWatchCache();
            applyPipUi();
            logPipCensus("modeChanged in");
            updatePipParams();
        } else {
            restorePipUi();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        watchResumed = true;
        internalNavigation = false;
        if (pipUiApplied && pipWasInMode
                && !isInPictureInPictureMode()
                && !pipEnterPending) {
            pipWasInMode = false;
            restorePipUi();
        }
        adoptServiceVideo();
        refreshCommentsPreview();
        updatePipParams();
        syncOverlayPlaying();
        handler.removeCallbacks(progressTick);
        handler.post(progressTick);
        updateProgress();
        if (player != null && wasPlaying) {
            wasPlaying = false;
            player.play();
        }
        updateNotification();
        if (tv && overlayView != null && controlsVisible
                && (upNextPanel == null
                        || upNextPanel.getVisibility() != View.VISIBLE)
                && (descriptionPanel == null
                        || descriptionPanel.getVisibility()
                                != View.VISIBLE)
                && (commentsPanel == null
                        || commentsPanel.getVisibility()
                                != View.VISIBLE)
                && (errorBox == null
                        || errorBox.getVisibility() != View.VISIBLE)) {
            // Returning from another screen must not leave the
            // remote in a focus hole.
            overlayView.grabFocus();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        watchResumed = false;
        saveBandwidthEstimate();
        if (watchStartedMs > 0) {
            long playedSeconds = (System.currentTimeMillis() - watchStartedMs) / 1000;
            watchStartedMs = 0;
            io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                    .recordWatch(this, playedSeconds);
            if (io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                    .dailyLimitReached(this)) {
                Ui.safeToast(WatchActivity.this, "Daily watch limit reached. Take a break.", android.widget.Toast.LENGTH_LONG);
            }
        }
        if (lastResult != null && player != null) {
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .pingWatchHistory(this, lastResult.playbackStatsUrl,
                            lastResult.watchtimeStatsUrl,
                            player.getCurrentPosition() / 1000.0);
        }
        io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                .publishNowPlaying(this, videoId, title, channel,
                        player != null && player.isPlaying());
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .recordWatch(this, currentItem(), -1f);
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(hideControls);
        if (player != null) {
            if (!pendingVideoSwitch) {
                resumePositionMs = player.getCurrentPosition();
            }
            if (tv) {
                // getPlayWhenReady, not isPlaying: pausing during
                // buffering must still resume on return.
                wasPlaying = player.getPlayWhenReady();
                player.pause();
            } else if (getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean("background_play", true)
                    || isInPictureInPictureMode()
                    || PlaybackService.miniActive) {
                // Phone: PiP and background playback keep playing; the
                // notification/PiP actions control it from here.
                wasPlaying = false;
                updateNotification();
            } else {
                wasPlaying = player.getPlayWhenReady();
                player.pause();
            }
        }
    }

    @Override
    protected void onDestroy() {
        dismissDownloadDialog();
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (player != null && playerListener != null) {
            player.removeListener(playerListener);
        }
        if (PlaybackService.controller == this) {
            PlaybackService.controller = null;
        }
        if (PlaybackService.watchHandler == this) {
            PlaybackService.watchHandler = null;
        }
        if (commentField != null) {
            commentDraft = commentField.getText().toString();
        }
        if (isFinishing() && !PlaybackService.miniActive) {
            releaseEqualizer();
        }
        if (switchingVideo) {
            // Next watch page reuses the same player; do not release.
            return;
        }
        if (!tv && PlaybackService.miniActive) {
            // Collapsed to miniplayer: player + service stay alive,
            // MainActivity docks the same shared view.
            PlaybackService.detachVideoView("watch-destroy-mini");
            return;
        }
        if (isFinishing()) {
            // User left for good (stop): end playback + notification.
            // A non-finishing TV destroy is recreation: the player
            // survives it, exactly like on phone.
            if (!tv) {
                PlaybackService.stop(this);
            }
            if (player != null) {
                player.release();
                if (PlaybackService.player == player) {
                    PlaybackService.player = null;
                    PlaybackService.trackSelector = null;
                    PlaybackService.playerVideoId = null;
                }
                player = null;
            }
        }
        // Otherwise (PiP dismissed, system reclaim): player + foreground
        // service stay alive for background audio; reopening the watch
        // page from the notification reattaches at the same position.
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addSpaced(LinearLayout parent, View child) {
        addSpaced(parent, child, Ui.dp(this, 8));
    }

    /** Adds a child keeping its own fixed size, with a left margin. */
    private void addSpaced(LinearLayout parent, View child, int gapPx) {
        ViewGroup.LayoutParams existing = child.getLayoutParams();
        LinearLayout.LayoutParams params;
        if (existing instanceof LinearLayout.LayoutParams) {
            params = (LinearLayout.LayoutParams) existing;
        } else if (existing != null) {
            params = new LinearLayout.LayoutParams(existing.width, existing.height);
        } else {
            params = wrap();
        }
        params.setMargins(gapPx, 0, 0, 0);
        parent.addView(child, params);
    }
}
