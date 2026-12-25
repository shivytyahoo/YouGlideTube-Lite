package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.HttpDataSource;
import io.github.shivytyahoo.youglidetube.lite.core.SegmentHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;

import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.CommunityApi;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.core.Settings;
import io.github.shivytyahoo.youglidetube.lite.core.EngagementApi;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore;
import io.github.shivytyahoo.youglidetube.lite.core.DashBuilder;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.History;
import io.github.shivytyahoo.youglidetube.lite.core.Http;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.LyricsApi;
import io.github.shivytyahoo.youglidetube.lite.core.MusicParity;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.AvatarView;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;
import io.github.shivytyahoo.youglidetube.lite.ui.UpNextAdapter;

/**
 * Music mode: search/browse songs, play them audio-first with artwork,
 * synced lyrics that follow the song, and SponsorBlock non-music parts
 * skipped. The results list is the queue: Next/Previous and the end of
 * a song move through it.
 *
 * Playback uses this activity's own ExoPlayer, deliberately not the
 * PlaybackService holder: the watch page reuses that holder and its
 * track selector (buildUponParameters), so disabling the video track
 * here would leave the watch page with no picture. The DASH manifest
 * is the same one the watch page builds, with the video track type
 * disabled so only audio is downloaded. The media notification still
 * comes from PlaybackService (this activity is its Controller while
 * alive), so music keeps playing with the screen off or the app in
 * the background; leaving Music with Back stops it.
 */
public final class MusicActivity extends Activity
        implements PlaybackService.Controller {

    /** Optional starting search, e.g. from a "Music" entry point. */
    public static final String EXTRA_QUERY = "query";

    private static final int MAX_ITEMS = 120;
    /**
     * Browse chips load real YouTube Music shelves (WEB_REMIX browse);
     * the last two are plain searches. The second column is the
     * browse id for the first five and the search query after that.
     */
    private static final String[][] CHIPS = {
            {"Home", MusicParity.BROWSE_HOME},
            {"Explore", MusicParity.BROWSE_EXPLORE},
            {"Charts", MusicParity.BROWSE_CHARTS},
            {"New releases", MusicParity.BROWSE_NEW_RELEASES},
            {"Moods", MusicParity.BROWSE_MOODS},
            {"Hindi hits", "hindi hit songs"},
            {"Lo-fi", "lofi hip hop radio"},
    };
    private static final int BROWSE_CHIPS = 5;

    /** Live instance so the watch page can silence music before playing. */
    private static MusicActivity instance;

    private boolean tv;
    private boolean wide;

    private EditText searchField;
    private TextView statusText;
    private Button retryButton;
    private boolean initialLoadDone;
    private long lyricsManualUntilMs;
    private ProgressBar browseSpinner;
    private ListView list;
    private UpNextAdapter adapter;
    private LinearLayout shelvesBox;
    private ScrollView shelvesScroll;
    private View firstShelfCard;
    /** True while explicit search results (the list) are showing. */
    private boolean searchMode;
    private final java.util.List<Button> chipButtons =
            new java.util.ArrayList<Button>();
    private int selectedChip = -1;
    private String continuation;
    private String currentQuery = "";
    private boolean loading;
    private boolean loadingMore;
    private int searchGeneration;

    private LinearLayout browsePanel;
    private LinearLayout playerPanel;
    private LinearLayout nowPlayingBar;
    private TextView nowPlayingText;
    private ImageView artworkView;
    private TextView songTitle;
    private TextView songChannel;
    private ProgressBar playerSpinner;
    private SeekBar seekBar;
    private TextView positionText;
    private TextView durationText;
    private IconButton playButton;
    private ScrollView lyricsScroll;
    private LinearLayout lyricsBox;
    private TextView lyricsStatus;
    private TextView lyricsHeading;
    private final List<TextView> lyricViews = new ArrayList<TextView>();

    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private int audioCap;
    private IconButton likeButton;
    private IconButton dislikeButton;
    private IconButton qualityButton;
    private final java.util.Map<String, Integer> rateStates =
            new java.util.HashMap<String, Integer>();
    private final java.util.List<Integer> shuffleHistory =
            new java.util.ArrayList<Integer>();
    private int shuffleHistoryAt = -1;
    private long sleepDeadlineMs;
    private boolean sleepAtEndOfSong;
    private android.media.audiofx.Equalizer equalizer;
    private int equalizerSession = -1;
    private long tvSeekTargetMs = -1;
    private final Runnable tvSeekCommit = new Runnable() {
        @Override
        public void run() {
            commitTvSeek();
        }
    };
    private int lastOrientation;
    private String artworkForId = "";
    private static final java.util.concurrent.ExecutorService ARTWORK_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    private final List<VideoItem> queue = new ArrayList<VideoItem>();
    private int queueIndex = -1;
    private VideoItem current;
    private int playGeneration;
    private int clientAttempt;
    private long resumePositionMs;
    private boolean ended;
    private long scrobbleStartMs;
    private VideoItem scrobbleTrack;
    private boolean seeking;
    private LyricsApi.Lyrics lyrics;
    private boolean shuffleOn;
    private int repeatMode; // 0 off, 1 all, 2 one
    private boolean lyricsOn = true;
    private boolean romaniseOn;
    private android.animation.Animator artworkAnimator;
    // Real music browse state: current page + back stack of pages
    // (home -> artist -> album …), each frame caches its shelves.
    private boolean browseMode = true;
    private MusicParity.BrowsePage browsePage;
    private final java.util.List<BrowseFrame> browseStack =
            new ArrayList<BrowseFrame>();
    private boolean recognitionResume;
    private android.app.AlertDialog recognitionDialog;
    private TextView recognitionStatus;

    private static final class BrowseFrame {
        final String browseId;
        final String title;
        MusicParity.BrowsePage page;

        BrowseFrame(String browseId, String title) {
            this.browseId = browseId;
            this.title = title;
        }
    }

    // Crossfade/gapless: a second audio-only player preloads the
    // next song; volumes ramp equal-power, then it is promoted to
    // the shared player and the old one is released by claimPlayer.
    private ExoPlayer fadePlayer;
    private DefaultTrackSelector fadeSelector;
    private int preloadIndex = -1;
    private VideoItem preloadItem;
    private PlayerResult preloadResult;
    private boolean preloadReady;
    private boolean preloadResolving;
    private int preloadGeneration;
    private String preloadFailedId = "";
    private boolean fading;
    private long fadeStartMs;
    private long fadeDurationMs;
    // Screen-off crossfade/gapless driver: the visible tick stops
    // in onPause, but a blend must still start while backgrounded.
    private final Runnable backgroundFadeTick = new Runnable() {
        @Override
        public void run() {
            if (player != null && current != null
                    && player.isPlaying()) {
                maybePreloadOrFade(
                        Math.max(0, player.getCurrentPosition()),
                        player.getDuration());
                handler.postDelayed(this, 500);
            }
        }
    };
    private final Runnable fadeTick = new Runnable() {
        @Override
        public void run() {
            stepFade();
        }
    };
    private IconButton shuffleButton;
    private IconButton repeatButton;
    private final Runnable sleepRunnable = new Runnable() {
        @Override
        public void run() {
            sleepDeadlineMs = 0;
            sleepAtEndOfSong = false;
            // A blend in flight must not keep the next song playing
            // past the sleep deadline.
            cancelFadeAndPreload();
            if (player != null) {
                player.pause();
            }
            Ui.safeToast(MusicActivity.this, "Sleep timer: playback paused",
                    Toast.LENGTH_SHORT);
            updatePlayButton();
            updateNotification(true);
        }
    };
    private int lyricIndex = -2;
    private final CommunityApi.Skipper skipper = new CommunityApi.Skipper();
    private Bitmap artwork;
    private long lastNotificationMs;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 250);
        }
    };

    /** Pauses music if it is playing; the watch page calls this first. */
    public static void pauseIfPlaying() {
        MusicActivity activity = instance;
        if (activity != null && activity.player != null
                && activity.player.isPlaying()) {
            if (activity.fading) {
                activity.cancelFadeAndPreload();
            }
            activity.player.pause();
            activity.updatePlayButton();
            activity.updateNotification(true);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        instance = this;
        tv = Ui.isTv(this);
        int widthDp = getResources().getConfiguration().screenWidthDp;
        wide = tv || widthDp >= 840;
        lastOrientation = getResources().getConfiguration().orientation;
        adapter = new UpNextAdapter(this);
        android.content.SharedPreferences musicPrefs =
                getSharedPreferences("music", MODE_PRIVATE);
        shuffleOn = musicPrefs.getBoolean("shuffle", false);
        repeatMode = Math.max(0, Math.min(2,
                musicPrefs.getInt("repeat", 0)));
        romaniseOn = MusicParity.romaniseLyrics(this);
        audioCap = musicPrefs.contains("audio_cap")
                ? musicPrefs.getInt("audio_cap", 0)
                : capForDefaultQuality();
        buildPlayer();
        View root = buildLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        applyShuffleRepeatButtons();
        applyQualityMarker();
        handler.post(tick);
        String query = getIntent().getStringExtra(EXTRA_QUERY);
        if (query == null || query.trim().isEmpty()) {
            selectChip(0);
            loadBrowse(MusicParity.BROWSE_HOME, "Music", false);
        } else {
            loadSearch(query.trim(), true);
        }
    }

    // ---------------------------------------------------------------- layout

    /** Viewport height in dp, for sizing the player to short TVs. */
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

    /** Short TV (e.g. 540dp high): the player panel must shrink. */
    private boolean shortTv() {
        return tv && viewportHeightDp() < 600;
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

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(wide ? LinearLayout.HORIZONTAL
                : LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, tv ? 36 : 16);
        int padY = Ui.dp(this, shortTv() ? 16 : tv ? 28 : 12);
        root.setPadding(pad, padY, pad, padY);

        browsePanel = buildBrowsePanel();
        playerPanel = buildPlayerPanel();
        if (wide) {
            root.addView(browsePanel, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams playerParams = new LinearLayout.LayoutParams(
                    Ui.dp(this, tv ? 440 : 400),
                    ViewGroup.LayoutParams.MATCH_PARENT);
            playerParams.setMargins(Ui.dp(this, 24), 0, 0, 0);
            root.addView(playerPanel, playerParams);
        } else {
            root.addView(browsePanel, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(playerPanel, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            playerPanel.setVisibility(View.GONE);
        }
        if (!wide) {
            FrameLayout frame = new FrameLayout(this);
            frame.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            IconButton mic = new IconButton(this, IconButton.AUDIO,
                    "Voice search");
            mic.setCircleBackground(true);
            mic.setGlyphFraction(0.55f);
            mic.setContentDescription("Voice search");
            mic.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voiceSearch();
                }
            });
            FrameLayout.LayoutParams micParams = new FrameLayout.LayoutParams(
                    Ui.dp(this, 56), Ui.dp(this, 56));
            micParams.gravity = Gravity.BOTTOM | Gravity.END;
            micParams.setMargins(0, 0, Ui.dp(this, 16), Ui.dp(this, 88));
            frame.addView(mic, micParams);
            return frame;
        }
        return root;
    }

    private void voiceSearch() {
        try {
            android.content.Intent intent = new android.content.Intent(
                    android.speech.RecognizerIntent
                            .ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            startActivityForResult(intent, 77);
        } catch (Exception e) {
            Ui.safeToast(this, "Voice search is not available here.",
                    android.widget.Toast.LENGTH_SHORT);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 77 && resultCode == RESULT_OK && data != null) {
            java.util.ArrayList<String> heard = data.getStringArrayListExtra(
                    android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                searchField.setText(heard.get(0));
                loadSearch(heard.get(0), true);
            }
        }
    }

    /** Reference shelves from real results: charts, artists, releases. */
    private void buildShelves(java.util.List<VideoItem> videos) {
        if (shelvesBox == null) {
            return;
        }
        firstShelfCard = null;
        shelvesBox.removeAllViews();
        if (videos.isEmpty()) {
            return;
        }
        addShelf("Charts", "YouTube Charts", videos, 0, 8, false);
        // Top artists: unique channels, blob avatars.
        java.util.List<VideoItem> artists =
                new java.util.ArrayList<VideoItem>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (VideoItem v : videos) {
            if (seen.add(v.channel)) {
                artists.add(v);
            }
            if (artists.size() >= 10) {
                break;
            }
        }
        addShelf("Top artists in " + Settings.countryName(
                Settings.contentCountry(this)), null, artists, 0,
                artists.size(), true);
        addShelf("New releases", null, videos, 8, 16, false);
        addShelf("Forgotten favorites", null, videos, 16, 24, false);
        addShelf("Listen together", null, videos, 24, 32, false);
    }

    private void addShelf(String title, String subtitle,
                          java.util.List<VideoItem> videos, int from,
                          int to, boolean artists) {
        if (from >= videos.size()) {
            return;
        }
        TextView heading = Ui.text(this, title, tv ? 20 : 17, Ui.TEXT, true);
        LinearLayout.LayoutParams headingParams = wrap();
        headingParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        shelvesBox.addView(heading, headingParams);
        if (subtitle != null) {
            shelvesBox.addView(Ui.text(this, subtitle, 13,
                    Ui.TEXT_SECONDARY, false));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = from; i < Math.min(to, videos.size()); i++) {
            final VideoItem item = videos.get(i);
            final int position = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setBackground(Ui.focusableBackground(
                    this, android.graphics.Color.TRANSPARENT, 14));
            card.setPadding(Ui.dp(this, 6), Ui.dp(this, 6),
                    Ui.dp(this, 6), Ui.dp(this, 6));
            // Tag carries the song id so a shelves rebuild can put
            // focus back on the equivalent card.
            card.setTag(item.id);
            if (firstShelfCard == null) {
                firstShelfCard = card;
            }
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (artists) {
                        // An artist card opens the artist page,
                        // never a song at the artist's position.
                        openArtistPage(item.channelId, item.channel,
                                item.channelAvatarUrl);
                        return;
                    }
                    playFromAdapter(item);
                }
            });
            if (artists) {
                AvatarView avatar = new AvatarView(this);
                avatar.setBlob(true);
                avatar.setInitial(item.channel);
                card.addView(avatar, new LinearLayout.LayoutParams(
                        Ui.dp(this, 84), Ui.dp(this, 84)));
                if (!item.channelAvatarUrl.isEmpty()) {
                    ThumbLoader.get(this).load(avatar,
                            item.channelAvatarUrl, Ui.dp(this, 252));
                }
                TextView name = Ui.text(this, item.channel, 13, Ui.TEXT,
                        false);
                name.setMaxLines(1);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setGravity(Gravity.CENTER);
                card.addView(name, new LinearLayout.LayoutParams(
                        Ui.dp(this, 84),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                ImageView art = new ImageView(this);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setBackground(Ui.rounded(this, Ui.SURFACE, 12));
                Ui.clipRounded(art, 12);
                card.addView(art, new LinearLayout.LayoutParams(
                        Ui.dp(this, 132), Ui.dp(this, 132)));
                ThumbLoader.get(this).load(art,
                        "https://i.ytimg.com/vi/" + item.id
                                + "/hqdefault.jpg", Ui.dp(this, 396));
                boolean playing = current != null
                        && item.id.equals(current.id);
                TextView name = Ui.text(this,
                        (playing ? "\u25B6 " : "") + item.title,
                        13, Ui.TEXT, true);
                name.setMaxLines(1);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(name, new LinearLayout.LayoutParams(
                        Ui.dp(this, 132),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView artist = Ui.text(this, item.channel, 12,
                        Ui.TEXT_SECONDARY, false);
                artist.setMaxLines(1);
                artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(artist, new LinearLayout.LayoutParams(
                        Ui.dp(this, 132),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout.LayoutParams cardParams = wrap();
            cardParams.setMargins(0, Ui.dp(this, 10), Ui.dp(this, 12), 0);
            row.addView(card, cardParams);
        }
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFocusable(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        shelvesBox.addView(scroll);
    }

    /** Move the playing marker on shelf cards without a rebuild. */
    private void refreshShelfNowPlaying() {
        if (shelvesBox != null) {
            refreshShelfNowPlaying(shelvesBox);
        }
    }

    private void refreshShelfNowPlaying(View view) {
        if (view instanceof LinearLayout
                && view.getTag() instanceof String) {
            LinearLayout card = (LinearLayout) view;
            // Song cards are art + title + artist; artist cards
            // start with an avatar and keep their channel name.
            if (card.getChildCount() >= 2
                    && card.getChildAt(0) instanceof ImageView
                    && card.getChildAt(1) instanceof TextView) {
                TextView name = (TextView) card.getChildAt(1);
                String title = name.getText().toString();
                if (title.startsWith("\u25B6 ")) {
                    title = title.substring(2);
                }
                boolean playing = current != null
                        && current.id.equals(view.getTag());
                name.setText((playing ? "\u25B6 " : "") + title);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                refreshShelfNowPlaying(group.getChildAt(i));
            }
        }
    }

    private LinearLayout buildBrowsePanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(Ui.text(this, "MUSIC", tv ? 28 : 22, Ui.TEXT, true),
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        browseSpinner = new ProgressBar(this);
        browseSpinner.setVisibility(View.GONE);
        header.addView(browseSpinner);
        int[] headerIcons = {IconButton.AUDIO, IconButton.SEARCH,
                IconButton.BELL, IconButton.SETTINGS};
        String[] headerLabels = {"Recognize song", "Search",
                "Notifications", "Settings"};
        for (int i = 0; i < headerIcons.length; i++) {
            final int index = i;
            IconButton icon = new IconButton(this, headerIcons[i],
                    headerLabels[i]);
            icon.setFlat(true);
            icon.setTint(Ui.TEXT);
            icon.setGlyphFraction(0.55f);
            icon.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (index == 0) {
                        startRecognition();
                    } else if (index == 1) {
                        searchField.requestFocus();
                    } else if (index == 2) {
                        startActivity(ExtrasActivity.intent(
                                MusicActivity.this,
                                ExtrasActivity.MODE_NOTIFICATIONS));
                    } else {
                        startActivity(new android.content.Intent(
                                MusicActivity.this, SettingsActivity.class));
                    }
                }
            });
            header.addView(icon, new LinearLayout.LayoutParams(
                    Ui.dp(this, 40), Ui.dp(this, 40)));
        }
        panel.addView(header, matchRow());

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams searchRowParams = matchRow();
        searchRowParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 10));
        searchField = new EditText(this);
        searchField.setHint("Search songs");
        searchField.setHintTextColor(Ui.TEXT_SECONDARY);
        searchField.setTextColor(Ui.TEXT);
        searchField.setSingleLine(true);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setBackground(editTextBackground());
        searchField.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        searchField.setFocusable(true);
        searchField.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId,
                                                  KeyEvent event) {
                        submitSearch();
                        return true;
                    }
                });
        searchRow.addView(searchField, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button searchButton = Ui.buttonWithIcon(this, "Search", IconButton.SEARCH);
        LinearLayout.LayoutParams searchParams = wrap();
        searchParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        searchButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submitSearch();
            }
        });
        searchRow.addView(searchButton, searchParams);
        panel.addView(searchRow, searchRowParams);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chipButtons.clear();
        for (int i = 0; i < CHIPS.length; i++) {
            final int chipIndex = i;
            Button button = Ui.button(this, chipLabel(i));
            chipButtons.add(button);
            LinearLayout.LayoutParams chipParams = wrap();
            chipParams.setMargins(0, 0, Ui.dp(this, 8), 0);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    searchField.setText("");
                    selectChip(chipIndex);
                    if (chipIndex < BROWSE_CHIPS) {
                        browseStack.clear();
                        loadBrowse(CHIPS[chipIndex][1],
                                CHIPS[chipIndex][0], false);
                    } else {
                        loadSearch(chipQuery(chipIndex), false);
                    }
                }
            });
            chips.addView(button, chipParams);
        }
        refreshChips();
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setFocusable(false);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.addView(chips);
        panel.addView(chipsScroll);

        statusText = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        statusText.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.setMargins(Ui.dp(this, 4), Ui.dp(this, 10), 0, 0);
        panel.addView(statusText, statusParams);

        // Empty/failed search lands here: a real focused control,
        // never an empty list the remote disappears into.
        retryButton = Ui.button(this, "Retry");
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                retryButton.setVisibility(View.GONE);
                if (browseMode && !browseStack.isEmpty()) {
                    BrowseFrame frame = browseStack.get(
                            browseStack.size() - 1);
                    loadBrowse(frame.browseId, frame.title, false);
                } else {
                    loadSearch(currentQuery, searchMode);
                }
            }
        });
        LinearLayout.LayoutParams retryParams = wrap();
        retryParams.setMargins(Ui.dp(this, 4), Ui.dp(this, 8), 0, 0);
        panel.addView(retryButton, retryParams);

        list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(Ui.focusRing(this));
        list.setDrawSelectorOnTop(true);
        list.setDivider(null);
        list.setDividerHeight(Ui.dp(this, 4));
        list.setPadding(Ui.dp(this, 6), Ui.dp(this, 8),
                Ui.dp(this, 6), Ui.dp(this, 16));
        list.setClipToPadding(false);
        // An empty list must not be an invisible focus stop.
        list.setFocusable(adapter.getCount() > 0);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view,
                                    int position, long id) {
                queue.clear();
                for (int i = 0; i < adapter.getCount(); i++) {
                    queue.add(adapter.getItem(i));
                }
                playAt(position);
            }
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
            }

            @Override
            public void onScroll(AbsListView view, int firstVisible,
                                 int visibleCount, int totalCount) {
                if (continuation != null && !loading && !loadingMore
                        && totalCount < MAX_ITEMS
                        && firstVisible + visibleCount >= totalCount - 6) {
                    loadMore();
                }
            }
        });
        shelvesBox = new LinearLayout(this);
        shelvesBox.setOrientation(LinearLayout.VERTICAL);
        shelvesScroll = new ScrollView(this);
        shelvesScroll.setFocusable(false);
        shelvesScroll.setVerticalScrollBarEnabled(false);
        shelvesScroll.setFocusable(false);
        shelvesScroll.addView(shelvesBox);
        shelvesScroll.setOnScrollChangeListener(
                new View.OnScrollChangeListener() {
                    @Override
                    public void onScrollChange(View v, int x, int y,
                                               int oldX, int oldY) {
                        View child = shelvesScroll.getChildAt(0);
                        if (child != null && continuation != null
                                && !loading && !loadingMore
                                && (browseMode
                                        || adapter.getCount() < MAX_ITEMS)
                                && y + shelvesScroll.getHeight()
                                        >= child.getHeight()
                                                - Ui.dp(MusicActivity.this,
                                                        240)) {
                            loadMore();
                        }
                    }
                });
        panel.addView(shelvesScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        list.setVisibility(searchMode ? View.VISIBLE : View.GONE);
        shelvesScroll.setVisibility(searchMode ? View.GONE : View.VISIBLE);
        panel.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        nowPlayingBar = new LinearLayout(this);
        nowPlayingBar.setOrientation(LinearLayout.HORIZONTAL);
        nowPlayingBar.setGravity(Gravity.CENTER_VERTICAL);
        nowPlayingBar.setBackground(Ui.focusableBackground(this,
                Ui.SURFACE, 10));
        nowPlayingBar.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        nowPlayingBar.setFocusable(true);
        nowPlayingBar.setClickable(true);
        nowPlayingText = Ui.text(this, "", 14, Ui.TEXT, true);
        nowPlayingText.setMaxLines(1);
        nowPlayingText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowPlayingBar.addView(nowPlayingText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nowPlayingBar.addView(Ui.text(this, "Lyrics", 13,
                Ui.accent(this), true));
        nowPlayingBar.setVisibility(View.GONE);
        nowPlayingBar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPlayerPanel(true);
            }
        });
        if (!wide) {
            panel.addView(nowPlayingBar, matchRow());
        }
        return panel;
    }

    private LinearLayout buildPlayerPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);

        FrameLayout artworkFrame = new FrameLayout(this);
        artworkFrame.setBackground(Ui.rounded(this, Ui.SURFACE, 16));
        Ui.clipRounded(artworkFrame, 16);
        artworkView = new ImageView(this);
        artworkView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artworkFrame.addView(artworkView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        playerSpinner = new ProgressBar(this);
        FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerParams.gravity = Gravity.CENTER;
        playerSpinner.setVisibility(View.GONE);
        artworkFrame.addView(playerSpinner, spinnerParams);
        // Height-based artwork: on a 540dp-high TV the fixed 248dp
        // pushed options/lyrics off-screen. Shrink it so title,
        // seek, controls, options and a lyrics strip all fit.
        int artworkDp = shortTv() ? 120
                : tv && viewportHeightDp() < 720 ? 180
                : tv ? 248 : 190;
        panel.addView(artworkFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, artworkDp)));

        songTitle = Ui.text(this, "Pick a song",
                shortTv() ? 18 : tv ? 22 : 18, Ui.TEXT, true);
        songTitle.setMaxLines(2);
        songTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = wrap();
        titleParams.setMargins(0, Ui.dp(this, shortTv() ? 8 : 14), 0, 0);
        panel.addView(songTitle, titleParams);
        songChannel = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        songChannel.setMaxLines(1);
        songChannel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        panel.addView(songChannel);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        positionText = Ui.text(this, "0:00", 12, Ui.TEXT_SECONDARY, false);
        durationText = Ui.text(this, "0:00", 12, Ui.TEXT_SECONDARY, false);
        seekBar = new SeekBar(this);
        Ui.styleSeekBar(this, seekBar);
        seekBar.setFocusable(true);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress,
                                          boolean fromUser) {
                if (fromUser) {
                    positionText.setText(Ui.formatTime(progress));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (fading) {
                    cancelFadeAndPreload();
                }
                if (player != null && current != null) {
                    player.seekTo(bar.getProgress());
                }
            }
        });
        seekRow.addView(positionText);
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        seekParams.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        seekRow.addView(seekBar, seekParams);
        seekRow.addView(durationText);
        LinearLayout.LayoutParams seekRowParams = matchRow();
        seekRowParams.setMargins(0, Ui.dp(this, shortTv() ? 4 : 10), 0, 0);
        panel.addView(seekRow, seekRowParams);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        IconButton previous = new IconButton(
                this, IconButton.PREVIOUS, "Previous song");
        previous.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playPrevious();
            }
        });
        playButton = new IconButton(this, IconButton.PLAY, "Play");
        playButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
            }
        });
        IconButton next = new IconButton(this, IconButton.NEXT, "Next song");
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playNext();
            }
        });
        int small = Ui.dp(this, shortTv() ? 52 : tv ? 64 : 56);
        int big = Ui.dp(this, shortTv() ? 64 : tv ? 80 : 68);
        controls.addView(previous,
                new LinearLayout.LayoutParams(small, small));
        LinearLayout.LayoutParams playParams =
                new LinearLayout.LayoutParams(big, big);
        playParams.setMargins(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        controls.addView(playButton, playParams);
        controls.addView(next, new LinearLayout.LayoutParams(small, small));
        panel.addView(controls, matchRow());
        panel.addView(buildOptionsRow(), matchRow());

        lyricsHeading =
                Ui.text(this, "Lyrics", tv ? 18 : 15, Ui.TEXT, true);
        LinearLayout.LayoutParams headingParams = wrap();
        headingParams.setMargins(0, Ui.dp(this, shortTv() ? 8 : 14), 0,
                Ui.dp(this, shortTv() ? 2 : 6));
        panel.addView(lyricsHeading, headingParams);
        lyricsStatus = Ui.text(this, "Lyrics appear here while a song plays.",
                14, Ui.TEXT_SECONDARY, false);
        panel.addView(lyricsStatus);
        lyricsBox = new LinearLayout(this);
        lyricsBox.setOrientation(LinearLayout.VERTICAL);
        lyricsScroll = new ScrollView(this);
        lyricsScroll.setVerticalScrollBarEnabled(false);
        // TV: the scroll area itself takes focus and D-pad scrolls
        // it; per-line focus would trap the remote in the lyrics.
        lyricsScroll.setFocusable(tv);
        lyricsScroll.setFocusableInTouchMode(false);
        if (tv) {
            lyricsScroll.setBackground(Ui.focusableBackground(this,
                    Color.TRANSPARENT, 12));
        }
        lyricsScroll.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                if (e.getActionMasked()
                        == android.view.MotionEvent.ACTION_MOVE) {
                    lyricsManualUntilMs =
                            System.currentTimeMillis() + 8000;
                }
                return false;
            }
        });
        lyricsScroll.addView(lyricsBox);
        panel.addView(lyricsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return panel;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Full-width row whose weighted child needs a definite parent width. */
    private LinearLayout.LayoutParams matchRow() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Phone: player replaces the list (Back returns); wide/TV: both show. */
    private void showPlayerPanel(boolean show) {
        if (wide) {
            return;
        }
        playerPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        browsePanel.setVisibility(show ? View.GONE : View.VISIBLE);
        refreshArtworkAnimation(player != null && player.isPlaying());
        if (show) {
            playButton.requestFocus();
        } else if (current != null) {
            nowPlayingBar.setVisibility(View.VISIBLE);
            nowPlayingText.setText(current.title);
        }
    }

    // ---------------------------------------------------------------- search

    private void submitSearch() {
        String query = searchField.getText().toString().trim();
        if (query.isEmpty()) {
            toast("Type a song name to search");
            searchField.requestFocus();
            return;
        }
        InputMethodManager keyboard = (InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        }
        selectChip(-1);
        loadSearch(query, true);
    }

    private String chipLabel(int index) {
        if (index == 5) {
            return Settings.languageName(Settings.appLanguage(this))
                    + " hits";
        }
        return CHIPS[index][0];
    }

    /**
     * Search query for the search chips, and the honest fallback
     * query when a browse page cannot load (shelves then come from
     * search and the status line says so).
     */
    private String chipQuery(int index) {
        String language = Settings.languageName(
                Settings.appLanguage(this));
        String country = Settings.countryName(
                Settings.contentCountry(this));
        switch (index) {
            case 0:
                return "trending music " + country;
            case 1:
                return "new " + language + " songs "
                        + java.util.Calendar.getInstance()
                                .get(java.util.Calendar.YEAR);
            case 2:
                return "top songs " + country + " chart";
            case 3:
                return "new music releases";
            case 4:
                return "mood music playlist";
            case 5:
                return language + " hit songs";
            default:
                return "lofi hip hop radio";
        }
    }

    private void selectChip(int index) {
        selectedChip = index;
        refreshChips();
    }

    private void refreshChips() {
        for (int i = 0; i < chipButtons.size(); i++) {
            boolean active = i == selectedChip;
            chipButtons.get(i).setBackground(
                    Ui.chipBackground(this, active));
            chipButtons.get(i).setTextColor(active ? Color.WHITE : Ui.TEXT);
        }
    }

    private StateListDrawable editTextBackground() {
        GradientDrawable focused = Ui.rounded(this, Ui.SURFACE_LIGHT, 8);
        focused.setStroke(Ui.dp(this, 2), Ui.accent(this));
        GradientDrawable normal = Ui.rounded(this, Ui.SURFACE, 8);
        normal.setStroke(Ui.dp(this, 1), Ui.BORDER);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[0], normal);
        return states;
    }

    /** Play a song found in the results, queue = the results list. */
    private void playFromAdapter(VideoItem item) {
        queue.clear();
        int at = -1;
        for (int i = 0; i < adapter.getCount(); i++) {
            VideoItem candidate = adapter.getItem(i);
            queue.add(candidate);
            if (candidate.id.equals(item.id)) {
                at = i;
            }
        }
        if (at >= 0) {
            playAt(at);
        }
    }

    private void loadSearch(final String query, final boolean showList) {
        currentQuery = query;
        searchMode = showList;
        browseMode = false;
        if (list != null && shelvesScroll != null) {
            list.setVisibility(showList ? View.VISIBLE : View.GONE);
            shelvesScroll.setVisibility(showList ? View.GONE
                    : View.VISIBLE);
        }
        continuation = null;
        loading = true;
        final int generation = ++searchGeneration;
        browseSpinner.setVisibility(View.VISIBLE);
        statusText.setVisibility(View.GONE);
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
        InnerTube.search(query, null, new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                if (isFinishing() || isDestroyed()) { return; }
                if (generation != searchGeneration) {
                    return;
                }
                loading = false;
                browseSpinner.setVisibility(View.GONE);
                continuation = page.continuation;
                adapter.setItems(page.videos);
                buildShelves(page.videos);
                list.setFocusable(!page.videos.isEmpty());
                list.setSelection(0);
                if (shelvesScroll != null) {
                    shelvesScroll.scrollTo(0, 0);
                }
                // Only land the remote when it is still in the
                // browse/search area (or this is the first load);
                // a user who moved to the player keeps their focus.
                boolean mayFocus = tv && (!initialLoadDone
                        || getCurrentFocus() == null
                        || isDescendant(getCurrentFocus(), browsePanel));
                initialLoadDone = true;
                if (page.videos.isEmpty()) {
                    showStatus("No songs found for \"" + query + "\".");
                    if (retryButton != null) {
                        retryButton.setVisibility(View.VISIBLE);
                        if (mayFocus) {
                            retryButton.requestFocus();
                        }
                    }
                } else if (mayFocus) {
                    // Land the remote on the first result: the list
                    // for a search, the first shelf card for browse.
                    if (searchMode) {
                        list.requestFocus();
                        list.setSelection(0);
                    } else if (firstShelfCard != null) {
                        firstShelfCard.requestFocus();
                    }
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()
                        || generation != searchGeneration) {
                    return;
                }
                loading = false;
                browseSpinner.setVisibility(View.GONE);
                Diagnostics.log("Music search failed: " + message);
                showStatus("Search failed. Check the connection and retry.");
                boolean mayFocus = tv && (!initialLoadDone
                        || getCurrentFocus() == null
                        || isDescendant(getCurrentFocus(), browsePanel));
                initialLoadDone = true;
                if (retryButton != null) {
                    retryButton.setVisibility(View.VISIBLE);
                    if (mayFocus) {
                        retryButton.requestFocus();
                    }
                }
            }
        });
    }

    // ------------------------------------------------- real music browse

    /** Remote may be landed only from browse/search, never the player. */
    private boolean mayFocusBrowse() {
        return tv && (!initialLoadDone || getCurrentFocus() == null
                || isDescendant(getCurrentFocus(), browsePanel));
    }

    /**
     * Loads one YouTube Music browse page (home/explore/charts/
     * moods, artist, album, playlist, mood tile) as real shelves.
     * {@code push} stacks it for Back (artist/album from a card);
     * chip loads replace the stack root. A failed top-level page
     * falls back to search shelves and says so; a failed artist or
     * album page shows its own error + Retry, never fake shelves.
     */
    private void loadBrowse(final String browseId, final String title,
                            boolean push) {
        browseMode = true;
        searchMode = false;
        if (list != null && shelvesScroll != null) {
            list.setVisibility(View.GONE);
            shelvesScroll.setVisibility(View.VISIBLE);
        }
        final BrowseFrame frame;
        if (push || browseStack.isEmpty()) {
            frame = new BrowseFrame(browseId, title);
            browseStack.add(frame);
        } else {
            frame = new BrowseFrame(browseId, title);
            browseStack.set(browseStack.size() - 1, frame);
        }
        if (frame.page != null) {
            renderBrowsePage(frame);
            return;
        }
        continuation = null;
        loading = true;
        final int generation = ++searchGeneration;
        browseSpinner.setVisibility(View.VISIBLE);
        statusText.setVisibility(View.GONE);
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
        MusicParity.browse(this, browseId, null,
                new InnerTube.Callback<MusicParity.BrowsePage>() {
                    @Override
                    public void onResult(MusicParity.BrowsePage page) {
                        if (isFinishing() || isDestroyed()
                                || generation != searchGeneration) {
                            return;
                        }
                        loading = false;
                        browseSpinner.setVisibility(View.GONE);
                        if (page.isEmpty()) {
                            browseFailed(frame, generation,
                                    "Music page came back empty.");
                            return;
                        }
                        frame.page = page;
                        renderBrowsePage(frame);
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()
                                || generation != searchGeneration) {
                            return;
                        }
                        loading = false;
                        browseSpinner.setVisibility(View.GONE);
                        Diagnostics.log("Music browse failed "
                                + browseId + ": " + message);
                        browseFailed(frame, generation, message);
                    }
                });
    }

    private void browseFailed(BrowseFrame frame, int generation,
                              String message) {
        boolean topLevel = browseStack.size() <= 1
                && frame.browseId.startsWith("FEmusic_");
        boolean mayFocus = mayFocusBrowse();
        initialLoadDone = true;
        if (topLevel) {
            // Honest fallback: search shelves, labelled as such.
            int chip = selectedChip >= 0 && selectedChip < BROWSE_CHIPS
                    ? selectedChip : 0;
            loadSearch(chipQuery(chip), false);
            showStatus("Music home unavailable right now - "
                    + "showing search results instead.");
            return;
        }
        showStatus("Could not load " + frame.title
                + ". Check the connection and retry.");
        if (retryButton != null) {
            retryButton.setVisibility(View.VISIBLE);
            if (mayFocus) {
                retryButton.requestFocus();
            }
        }
    }

    /** Renders a loaded browse page: header (artist) + real shelves. */
    private void renderBrowsePage(BrowseFrame frame) {
        MusicParity.BrowsePage page = frame.page;
        browsePage = page;
        continuation = page.continuation;
        java.util.List<VideoItem> songs = page.allSongs();
        adapter.setItems(songs);
        list.setFocusable(!songs.isEmpty());
        buildParityShelves(page, frame.title);
        if (shelvesScroll != null) {
            shelvesScroll.scrollTo(0, 0);
        }
        boolean mayFocus = mayFocusBrowse();
        initialLoadDone = true;
        if (mayFocus && firstShelfCard != null) {
            firstShelfCard.requestFocus();
        }
    }

    /** Next shelf page of the current browse page, appended in place. */
    private void loadMoreBrowse() {
        final String token = continuation;
        if (token == null || loading || loadingMore
                || browseStack.isEmpty()) {
            return;
        }
        final BrowseFrame frame = browseStack.get(browseStack.size() - 1);
        if (frame.page == null) {
            return;
        }
        continuation = null;
        loadingMore = true;
        final int generation = searchGeneration;
        MusicParity.browse(this, frame.browseId, token,
                new InnerTube.Callback<MusicParity.BrowsePage>() {
                    @Override
                    public void onResult(MusicParity.BrowsePage page) {
                        if (isFinishing() || isDestroyed()
                                || generation != searchGeneration) {
                            return;
                        }
                        loadingMore = false;
                        frame.page.shelves.addAll(page.shelves);
                        frame.page.continuation = page.continuation;
                        continuation = page.continuation;
                        // Rebuild keeping focus card + scroll, like
                        // the search load-more path does.
                        View focus = getCurrentFocus();
                        boolean shelfFocus = focus != null
                                && isDescendant(focus, shelvesBox);
                        final String focusId = shelfFocus
                                && focus.getTag() instanceof String
                                ? (String) focus.getTag() : null;
                        final int focusOrdinal = shelfFocus
                                ? shelfCardOrdinal(focus) : -1;
                        final java.util.List<Integer> shelfScrollXs =
                                shelfScrollPositions();
                        final int scrollY = shelvesScroll == null ? 0
                                : shelvesScroll.getScrollY();
                        adapter.setItems(frame.page.allSongs());
                        buildParityShelves(frame.page, frame.title);
                        if (shelvesScroll != null) {
                            shelvesScroll.post(new Runnable() {
                                @Override
                                public void run() {
                                    shelvesScroll.scrollTo(0, scrollY);
                                    restoreShelfScrolls(shelfScrollXs);
                                    if (focusOrdinal >= 0) {
                                        View card = shelfCardAt(
                                                focusOrdinal, focusId);
                                        if (card != null) {
                                            card.requestFocus();
                                        }
                                    }
                                }
                            });
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (generation != searchGeneration) {
                            return;
                        }
                        loadingMore = false;
                        if (continuation == null) {
                            continuation = token;
                        }
                    }
                });
    }

    /** Artist page inside Music: header + the artist's own shelves. */
    private void openArtistPage(String channelId, String name,
                                String avatarUrl) {
        if (channelId == null || channelId.isEmpty()) {
            if (name != null && !name.isEmpty()) {
                searchField.setText(name);
                loadSearch(name + " songs", true);
            } else {
                toast("Artist page not available for this song");
            }
            return;
        }
        if (!wide) {
            showPlayerPanel(false);
        }
        loadBrowse(channelId,
                name == null || name.isEmpty() ? "Artist" : name, true);
    }

    private void buildParityShelves(MusicParity.BrowsePage page,
                                    String frameTitle) {
        if (shelvesBox == null) {
            return;
        }
        firstShelfCard = null;
        shelvesBox.removeAllViews();
        if (page.artist) {
            addArtistHeader(page);
        } else if (page.title != null && !page.title.isEmpty()
                && !page.title.equals(frameTitle)) {
            TextView heading = Ui.text(this, page.title,
                    tv ? 24 : 20, Ui.TEXT, true);
            LinearLayout.LayoutParams params = wrap();
            params.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 2));
            shelvesBox.addView(heading, params);
            if (!page.subtitle.isEmpty()) {
                shelvesBox.addView(Ui.text(this, page.subtitle, 13,
                        Ui.TEXT_SECONDARY, false));
            }
        }
        for (MusicParity.Shelf shelf : page.shelves) {
            addParityShelf(shelf);
        }
    }

    /** Artist header: avatar, name, subscribers, play/shuffle/channel. */
    private void addArtistHeader(final MusicParity.BrowsePage page) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerParams = matchRow();
        headerParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
        AvatarView avatar = new AvatarView(this);
        avatar.setBlob(true);
        avatar.setInitial(page.title);
        header.addView(avatar, new LinearLayout.LayoutParams(
                Ui.dp(this, 96), Ui.dp(this, 96)));
        if (!page.avatarUrl.isEmpty()) {
            ThumbLoader.get(this).load(avatar, page.avatarUrl,
                    Ui.dp(this, 288));
        }
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.setMargins(Ui.dp(this, 16), 0, 0, 0);
        TextView name = Ui.text(this,
                page.title.isEmpty() ? "Artist" : page.title,
                tv ? 28 : 24, Ui.TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        if (!page.subtitle.isEmpty()) {
            texts.addView(Ui.text(this, page.subtitle, 14,
                    Ui.TEXT_SECONDARY, false));
        }
        header.addView(texts, textsParams);
        shelvesBox.addView(header, headerParams);
        if (!page.description.isEmpty()) {
            TextView description = Ui.text(this, page.description, 14,
                    Ui.TEXT_SECONDARY, false);
            description.setMaxLines(3);
            description.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            shelvesBox.addView(description, matchRow());
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsParams = matchRow();
        actionsParams.setMargins(0, Ui.dp(this, 12), 0, 0);
        final java.util.List<VideoItem> songs = page.allSongs();
        Button play = Ui.buttonWithIcon(this, "Play",
                IconButton.PLAY);
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (songs.isEmpty()) {
                    toast("No songs on this artist page yet");
                    return;
                }
                queue.clear();
                queue.addAll(songs);
                playAt(0);
            }
        });
        actions.addView(play, wrap());
        Button shuffle = Ui.buttonWithIcon(this, "Shuffle",
                IconButton.SHUFFLE);
        LinearLayout.LayoutParams shuffleParams = wrap();
        shuffleParams.setMargins(Ui.dp(this, 10), 0, 0, 0);
        shuffle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (songs.isEmpty()) {
                    toast("No songs on this artist page yet");
                    return;
                }
                shuffleOn = true;
                shuffleHistory.clear();
                shuffleHistoryAt = -1;
                getSharedPreferences("music", MODE_PRIVATE).edit()
                        .putBoolean("shuffle", true).apply();
                applyShuffleRepeatButtons();
                queue.clear();
                queue.addAll(songs);
                playAt((int) (Math.random() * songs.size()));
            }
        });
        actions.addView(shuffle, shuffleParams);
        Button channel = Ui.buttonWithIcon(this, "Channel",
                IconButton.ACCOUNT);
        LinearLayout.LayoutParams channelParams = wrap();
        channelParams.setMargins(Ui.dp(this, 10), 0, 0, 0);
        channel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(MusicActivity.this,
                        ChannelActivity.class);
                intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID,
                        page.browseId);
                intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME,
                        page.title);
                intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                        page.avatarUrl);
                startActivity(intent);
            }
        });
        actions.addView(channel, channelParams);
        shelvesBox.addView(actions, actionsParams);
        if (firstShelfCard == null) {
            firstShelfCard = play;
        }
    }

    /** One real shelf: server title, server grouping, mixed cards. */
    private void addParityShelf(MusicParity.Shelf shelf) {
        if (shelf.items.isEmpty()) {
            return;
        }
        TextView heading = Ui.text(this,
                shelf.title.isEmpty() ? "Songs" : shelf.title,
                tv ? 20 : 17, Ui.TEXT, true);
        LinearLayout.LayoutParams headingParams = wrap();
        headingParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        shelvesBox.addView(heading, headingParams);
        if (!shelf.subtitle.isEmpty()) {
            shelvesBox.addView(Ui.text(this, shelf.subtitle, 13,
                    Ui.TEXT_SECONDARY, false));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (final MusicParity.Item item : shelf.items) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setBackground(Ui.focusableBackground(
                    this, Color.TRANSPARENT, 14));
            card.setPadding(Ui.dp(this, 6), Ui.dp(this, 6),
                    Ui.dp(this, 6), Ui.dp(this, 6));
            card.setTag(item.isSong() ? item.song.id : item.browseId);
            card.setContentDescription(item.title
                    + (item.subtitle.isEmpty() ? ""
                            : ", " + item.subtitle));
            if (firstShelfCard == null) {
                firstShelfCard = card;
            }
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (item.isSong()) {
                        playFromAdapter(item.song);
                    } else if (item.kind
                            == MusicParity.Item.KIND_ARTIST) {
                        openArtistPage(item.browseId, item.title,
                                item.thumbUrl);
                    } else if (!item.browseId.isEmpty()) {
                        loadBrowse(item.browseId, item.title, true);
                    } else {
                        searchField.setText(item.title);
                        loadSearch(item.title, true);
                    }
                }
            });
            boolean artistCard = item.kind
                    == MusicParity.Item.KIND_ARTIST;
            int artDp = artistCard ? 96 : 132;
            if (artistCard) {
                AvatarView avatar = new AvatarView(this);
                avatar.setBlob(true);
                avatar.setInitial(item.title);
                card.addView(avatar, new LinearLayout.LayoutParams(
                        Ui.dp(this, artDp), Ui.dp(this, artDp)));
                if (!item.thumbUrl.isEmpty()) {
                    ThumbLoader.get(this).load(avatar, item.thumbUrl,
                            Ui.dp(this, 288));
                }
            } else {
                ImageView art = new ImageView(this);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setBackground(Ui.rounded(this, Ui.SURFACE, 12));
                Ui.clipRounded(art, 12);
                card.addView(art, new LinearLayout.LayoutParams(
                        Ui.dp(this, artDp), Ui.dp(this, artDp)));
                String thumb = item.thumbUrl;
                if (thumb.isEmpty() && item.isSong()) {
                    thumb = "https://i.ytimg.com/vi/" + item.song.id
                            + "/hqdefault.jpg";
                }
                if (!thumb.isEmpty()) {
                    ThumbLoader.get(this).load(art, thumb,
                            Ui.dp(this, 396));
                }
            }
            boolean playing = item.isSong() && current != null
                    && item.song.id.equals(current.id);
            TextView name = Ui.text(this,
                    (playing ? "\u25B6 " : "") + item.title,
                    13, Ui.TEXT, true);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (artistCard) {
                name.setGravity(Gravity.CENTER);
            }
            card.addView(name, new LinearLayout.LayoutParams(
                    Ui.dp(this, artDp),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            String second = item.isSong()
                    && !item.song.channel.isEmpty()
                    ? item.song.channel : item.subtitle;
            if (!second.isEmpty()) {
                TextView subtitle = Ui.text(this, second, 12,
                        Ui.TEXT_SECONDARY, false);
                subtitle.setMaxLines(1);
                subtitle.setEllipsize(
                        android.text.TextUtils.TruncateAt.END);
                if (artistCard) {
                    subtitle.setGravity(Gravity.CENTER);
                }
                card.addView(subtitle, new LinearLayout.LayoutParams(
                        Ui.dp(this, artDp),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout.LayoutParams cardParams = wrap();
            cardParams.setMargins(0, Ui.dp(this, 10), Ui.dp(this, 12), 0);
            row.addView(card, cardParams);
        }
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFocusable(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        shelvesBox.addView(scroll);
    }

    private void loadMore() {
        if (browseMode) {
            loadMoreBrowse();
            return;
        }
        final String token = continuation;
        continuation = null;
        loadingMore = true;
        final int generation = searchGeneration;
        InnerTube.search(currentQuery, token, new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                if (isFinishing() || isDestroyed()
                        || generation != searchGeneration) {
                    return;
                }
                loadingMore = false;
                continuation = page.continuation;
                List<VideoItem> fresh = new ArrayList<VideoItem>();
                java.util.Set<String> seen = new java.util.HashSet<String>();
                for (int i = 0; i < adapter.getCount(); i++) {
                    seen.add(adapter.getItem(i).id);
                }
                for (VideoItem item : page.videos) {
                    if (seen.add(item.id)) {
                        fresh.add(item);
                    }
                }
                // UpNextAdapter has no addItems; rebuild keeping
                // the selected row (not just the first visible one)
                // and, in shelves mode, the focused card + scroll.
                int selected = list.getSelectedItemPosition();
                int first = list.getFirstVisiblePosition();
                View selectedChild = selected >= first
                        ? list.getChildAt(selected - first) : null;
                int top = selectedChild == null ? 0
                        : selectedChild.getTop();
                View focus = getCurrentFocus();
                boolean shelfFocus = !searchMode && focus != null
                        && isDescendant(focus, shelvesBox);
                final String focusId = shelfFocus
                        && focus.getTag() instanceof String
                        ? (String) focus.getTag() : null;
                final int focusOrdinal = shelfFocus
                        ? shelfCardOrdinal(focus) : -1;
                final java.util.List<Integer> shelfScrollXs =
                        shelfScrollPositions();
                List<VideoItem> all = new ArrayList<VideoItem>();
                for (int i = 0; i < adapter.getCount(); i++) {
                    all.add(adapter.getItem(i));
                }
                all.addAll(fresh);
                adapter.setItems(all);
                list.setFocusable(adapter.getCount() > 0);
                if (selected >= 0 && selected < adapter.getCount()) {
                    list.setSelectionFromTop(selected, top);
                } else if (adapter.getCount() > 0) {
                    list.setSelectionFromTop(
                            Math.min(first, adapter.getCount() - 1), 0);
                }
                if (!searchMode && shelvesScroll != null) {
                    final int scrollY = shelvesScroll.getScrollY();
                    buildShelves(all);
                    shelvesScroll.post(new Runnable() {
                        @Override
                        public void run() {
                            shelvesScroll.scrollTo(0, scrollY);
                            restoreShelfScrolls(shelfScrollXs);
                            if (focusOrdinal >= 0) {
                                View card = shelfCardAt(focusOrdinal,
                                        focusId);
                                if (card != null) {
                                    card.requestFocus();
                                }
                            }
                        }
                    });
                }
            }

            @Override
            public void onError(String message) {
                if (generation != searchGeneration) {
                    return;
                }
                loadingMore = false;
                // Token goes back so the next scroll retries the page.
                if (continuation == null) {
                    continuation = token;
                }
            }
        });
    }

    /** Shelf cards in traversal order (tagged with their song id). */
    private void collectShelfCards(View view, java.util.List<View> out) {
        if (view == null) {
            return;
        }
        if (view != shelvesBox && view.getTag() instanceof String
                && view.isFocusable()) {
            out.add(view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectShelfCards(group.getChildAt(i), out);
            }
        }
    }

    private int shelfCardOrdinal(View card) {
        java.util.List<View> cards = new java.util.ArrayList<View>();
        collectShelfCards(shelvesBox, cards);
        return cards.indexOf(card);
    }

    /** Equivalent card after a rebuild: same slot, else same song. */
    private View shelfCardAt(int ordinal, String songId) {
        java.util.List<View> cards = new java.util.ArrayList<View>();
        collectShelfCards(shelvesBox, cards);
        if (ordinal >= 0 && ordinal < cards.size()) {
            return cards.get(ordinal);
        }
        if (songId != null) {
            for (View card : cards) {
                if (songId.equals(card.getTag())) {
                    return card;
                }
            }
        }
        return firstShelfCard;
    }

    private java.util.List<Integer> shelfScrollPositions() {
        java.util.List<Integer> positions =
                new java.util.ArrayList<Integer>();
        collectShelfScrolls(shelvesBox, positions, null);
        return positions;
    }

    private void restoreShelfScrolls(java.util.List<Integer> positions) {
        collectShelfScrolls(shelvesBox, null, positions);
    }

    private void collectShelfScrolls(View view,
                                     java.util.List<Integer> save,
                                     java.util.List<Integer> restore) {
        if (view == null) {
            return;
        }
        if (view instanceof HorizontalScrollView) {
            HorizontalScrollView scroll = (HorizontalScrollView) view;
            if (save != null) {
                save.add(scroll.getScrollX());
            } else if (restore != null && !restore.isEmpty()) {
                scroll.scrollTo(restore.remove(0), 0);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectShelfScrolls(group.getChildAt(i), save, restore);
            }
        }
    }

    private void showStatus(String message) {
        statusText.setText(message);
        statusText.setVisibility(View.VISIBLE);
    }

    // ---------------------------------------------------------------- player

    /** Audio cap implied by the default-quality setting. */
    private int capForDefaultQuality() {
        int height = Settings.defaultQualityHeight(this);
        if (height == 0) {
            return 0;
        }
        if (height <= 480) {
            return 64000;
        }
        if (height <= 720) {
            return 128000;
        }
        return 256000;
    }

    private void applyAudioQuality() {
        applyAudioQualityTo(trackSelector);
        applyAudioQualityTo(fadeSelector);
    }

    private void applyAudioQualityTo(DefaultTrackSelector selector) {
        if (selector == null) {
            return;
        }
        selector.setParameters(selector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setMaxAudioBitrate(audioCap > 0 ? audioCap
                        : Integer.MAX_VALUE)
                .build());
    }

    /**
     * One audio-only music player. The crossfade preload player is
     * built exactly the same way (same load control, same segment
     * fetching, video track disabled) so promoting it changes
     * nothing about how the song is fetched or buffered.
     */
    private ExoPlayer newMusicPlayer(DefaultTrackSelector selector) {
        applyAudioQualityTo(selector);
        int bufferMs = Math.max(15000, Math.min(120000,
                Settings.bufferSeconds(this) * 1000));
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(Math.min(15000, bufferMs),
                        bufferMs, 2000, 4000)
                .setTargetBufferBytes(16 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
        ExoPlayer created = new ExoPlayer.Builder(this)
                .setTrackSelector(selector)
                .setLoadControl(loadControl)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(10000)
                .setSeekForwardIncrementMs(10000)
                .build();
        created.setPlaybackSpeed(Settings.playbackSpeed(this));
        return created;
    }

    /**
     * The playing player's listener. It moves to the promoted
     * crossfade player on promotion; the preload player carries
     * {@link #fadeListener} until then, so a buffering preload can
     * never drive the UI or the ended logic.
     */
    private final Player.Listener primaryListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (playerSpinner != null) {
                playerSpinner.setVisibility(
                        state == Player.STATE_BUFFERING && !fading
                                ? View.VISIBLE : View.GONE);
            }
            if (state == Player.STATE_ENDED && !ended) {
                ended = true;
                finishScrobble(player == null ? 0
                        : player.getDuration());
                if (fading) {
                    // The next song is already audible; promote it
                    // now instead of waiting out the fade tail.
                    finishCrossfade();
                } else if (sleepAtEndOfSong) {
                    cancelFadeAndPreload();
                    sleepRunnable.run();
                } else if (preloadReady && MusicParity.gapless(
                        MusicActivity.this)
                        && MusicParity.crossfadeSeconds(
                                MusicActivity.this) == 0
                        && (repeatMode == 2 || Settings.autoplayNext(
                                MusicActivity.this))) {
                    // Gapless: next song was preloaded, switch now.
                    promotePreloaded();
                } else if (repeatMode == 2
                        || Settings.autoplayNext(MusicActivity.this)) {
                    playNext();
                } else {
                    // Autoplay off in Settings: stop at the end
                    // of this song instead of rolling on.
                    cancelFadeAndPreload();
                    updatePlayButton();
                    updateNotification(true);
                }
            }
            updatePlayButton();
            updateNotification(false);
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updatePlayButton();
            updateNotification(false);
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            Diagnostics.log("Music playback error (client "
                    + clientAttempt + "): " + error.getMessage());
            if (fading && fadePlayer != null) {
                // The dying track failed mid-blend; the next song
                // is already playing, so just promote it.
                finishCrossfade();
                return;
            }
            if (current != null
                    && clientAttempt + 1 < InnerTube.playerClientCount()) {
                resumePositionMs = Math.max(0, player.getCurrentPosition());
                startPlayback(current, clientAttempt + 1,
                        playGeneration);
            } else {
                playerSpinner.setVisibility(View.GONE);
                Ui.safeToast(MusicActivity.this, "This song could not be played.", android.widget.Toast.LENGTH_SHORT);
                updatePlayButton();
            }
        }
    };

    /** Preload player's listener: readiness + honest abort on error. */
    private final Player.Listener fadeListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY && !fading) {
                preloadReady = true;
            }
            if (state == Player.STATE_ENDED && fading) {
                finishCrossfade();
            }
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            Diagnostics.log("Music preload error: "
                    + error.getMessage());
            if (preloadItem != null) {
                preloadFailedId = preloadItem.id;
            }
            // Abort cleanly: current song back to full volume, the
            // normal ended path resolves the next song fresh.
            cancelFadeAndPreload();
        }
    };

    private void buildPlayer() {
        trackSelector = new DefaultTrackSelector(this);
        // Audio only: the video track type is disabled, so the DASH
        // source downloads no picture at all. The audio-quality cap
        // rides the same selector.
        player = newMusicPlayer(trackSelector);
        PlaybackService.claimPlayer(player, "music");
        player.addListener(primaryListener);
    }

    /** Scrobble-finish for the outgoing track (both services). */
    private void finishScrobble(long durationMs) {
        if (scrobbleTrack == null || scrobbleStartMs <= 0) {
            return;
        }
        long playedMs = System.currentTimeMillis() - scrobbleStartMs;
        io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                .onTrackFinished(this, scrobbleTrack.channel,
                        scrobbleTrack.title, durationMs, playedMs);
        String[] artistTitle = LyricsApi.artistAndTitle(
                scrobbleTrack.title, scrobbleTrack.channel);
        MusicParity.lastFmOnTrackFinished(this, artistTitle[0],
                artistTitle[1], durationMs, playedMs);
        scrobbleStartMs = 0;
    }

    private void playAt(int index) {
        if (index < 0 || index >= queue.size()) {
            return;
        }
        long oldDurationMs = player == null ? 0 : player.getDuration();
        // A fresh pick supersedes any preload/blend in flight.
        cancelFadeAndPreload();
        int generation = onTrackBecameCurrent(index, oldDurationMs);
        playerSpinner.setVisibility(View.VISIBLE);
        startPlayback(current, 0, generation);
    }

    /**
     * Everything that happens when a track becomes current, shared
     * by a fresh pick (playAt) and a crossfade/gapless promotion
     * (the song is already playing on the promoted player).
     * {@code oldDurationMs} is the outgoing track's duration,
     * captured before any player swap. Returns the play generation.
     */
    private int onTrackBecameCurrent(int index, long oldDurationMs) {
        finishScrobble(oldDurationMs);
        queueIndex = index;
        current = queue.get(index);
        scrobbleTrack = current;
        scrobbleStartMs = System.currentTimeMillis();
        io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                .onTrackStarted(this, current.channel, current.title, 0);
        String[] artistTitle = LyricsApi.artistAndTitle(
                current.title, current.channel);
        MusicParity.lastFmOnTrackStarted(this, artistTitle[0],
                artistTitle[1], 0);
        ended = false;
        preloadFailedId = "";
        if (player != null) {
            player.setPlaybackSpeed(Settings.playbackSpeed(this));
            player.setVolume(1f);
        }
        refreshRateButtons();
        refreshShelfNowPlaying();
        resumePositionMs = 0;
        final int generation = ++playGeneration;
        // Never two soundtracks at once: silence the watch page player.
        if (PlaybackService.player != null
                && PlaybackService.player != player
                && PlaybackService.player.isPlaying()) {
            PlaybackService.player.pause();
        }
        PlaybackService.controller = this;
        History.add(this, current);
        io.github.shivytyahoo.youglidetube.lite.core.SystemExtras.notifyHistoryChanged(this);
        songTitle.setText(current.title);
        songChannel.setText(current.channel);
        nowPlayingText.setText(current.title);
        ThumbLoader.get(this).load(artworkView, current.thumbUrl(),
                Ui.dp(this, 720));
        fetchArtworkBitmap(current, generation);
        seekBar.setProgress(0);
        positionText.setText("0:00");
        durationText.setText(current.duration.isEmpty()
                ? "0:00" : current.duration);
        setLyricsStatus("Loading lyrics...");
        applyLyricsVisibility();
        lyrics = null;
        lyricIndex = -2;
        lyricViews.clear();
        lyricsBox.removeAllViews();
        skipper.reset();
        if (CommunityApi.enabled(this, CommunityApi.KEY_SPONSORBLOCK)) {
            final String videoId = current.id;
            CommunityApi.fetchSegments(videoId,
                    new CommunityApi.Callback<List<CommunityApi.Segment>>() {
                        @Override
                        public void onResult(
                                List<CommunityApi.Segment> segments) {
                            if (isFinishing() || isDestroyed()) { return; }
                            if (generation == playGeneration
                                    && current != null
                                    && videoId.equals(current.id)) {
                                skipper.setSegments(CommunityApi
                                        .filterSegments(
                                                MusicActivity.this,
                                                segments));
                            }
                        }
                    });
        }
        showPlayerPanel(true);
        if (tv && wide) {
            // Keep D-pad on the list for queue browsing; play/pause is
            // one Right away and media keys work anywhere.
            list.setSelection(index);
        }
        return generation;
    }

    // ------------------------------------------------ crossfade/gapless

    /** Next queue index for a plain advance, or -1 (shuffle/end). */
    private int nextQueueIndex() {
        if (shuffleOn || queue.isEmpty() || queueIndex < 0) {
            return -1;
        }
        if (queueIndex + 1 < queue.size()) {
            return queueIndex + 1;
        }
        return repeatMode == 1 ? 0 : -1;
    }

    /**
     * Called from the progress tick: preload the next song early
     * enough that resolving it never delays the transition, start
     * the blend when the tail reaches the crossfade length, and
     * switch gaplessly at the end when crossfade is off.
     */
    private void maybePreloadOrFade(long positionMs, long durationMs) {
        if (player == null || current == null || fading
                || !player.isPlaying() || durationMs <= 0
                || sleepAtEndOfSong || repeatMode == 2) {
            return;
        }
        int crossfadeSec = MusicParity.crossfadeSeconds(this);
        boolean gapless = MusicParity.gapless(this);
        if (crossfadeSec == 0 && !gapless) {
            return;
        }
        int next = nextQueueIndex();
        if (next < 0) {
            return;
        }
        long remainingMs = durationMs - positionMs;
        if (preloadReady && preloadIndex == next) {
            if (crossfadeSec > 0
                    && MusicParity.crossfadeOnAutoAdvance(this)
                    && (Settings.autoplayNext(this) || repeatMode == 1)
                    && remainingMs <= crossfadeSec * 1000L
                    && remainingMs > 150) {
                beginFade(remainingMs);
            } else if (crossfadeSec == 0 && gapless
                    && remainingMs <= 120
                    && (Settings.autoplayNext(this) || repeatMode == 1)) {
                promotePreloaded();
            }
            return;
        }
        if (preloadResolving || preloadIndex == next) {
            return;
        }
        long leadMs = Math.max(25000L, crossfadeSec * 1000L + 20000L);
        if (remainingMs > leadMs || positionMs < 8000L) {
            // Never compete with the current song's own start-up
            // buffering for bandwidth on a short track.
            return;
        }
        VideoItem item = queue.get(next);
        if (item.id.equals(preloadFailedId)
                || item.id.equals(current.id)) {
            return;
        }
        preloadNext(next, item);
    }

    /** Resolves + prepares the next song on the preload player. */
    private void preloadNext(final int index, final VideoItem item) {
        preloadResolving = true;
        preloadIndex = index;
        preloadItem = item;
        preloadResult = null;
        preloadReady = false;
        final int generation = ++preloadGeneration;
        final String forCurrentId = current == null ? "" : current.id;
        InnerTube.player(item.id, 0,
                new InnerTube.Callback<PlayerResult>() {
                    @Override
                    public void onResult(PlayerResult result) {
                        if (generation != preloadGeneration
                                || isFinishing() || isDestroyed()) {
                            return;
                        }
                        preloadResolving = false;
                        if (current == null
                                || !forCurrentId.equals(current.id)) {
                            clearPreloadState();
                            return;
                        }
                        MediaSource source = buildMusicSource(result,
                                item);
                        if (source == null) {
                            preloadFailedId = item.id;
                            clearPreloadState();
                            return;
                        }
                        preloadResult = result;
                        ensureFadePlayer();
                        fadePlayer.setVolume(0f);
                        fadePlayer.setMediaSource(source);
                        fadePlayer.prepare();
                        fadePlayer.setPlayWhenReady(false);
                        Diagnostics.log("Music preload ready-pending "
                                + item.id);
                    }

                    @Override
                    public void onError(String message) {
                        if (generation != preloadGeneration) {
                            return;
                        }
                        preloadResolving = false;
                        preloadFailedId = item.id;
                        clearPreloadState();
                        Diagnostics.log("Music preload failed: "
                                + message);
                    }
                });
    }

    private void ensureFadePlayer() {
        if (fadePlayer == null) {
            fadeSelector = new DefaultTrackSelector(this);
            fadePlayer = newMusicPlayer(fadeSelector);
            fadePlayer.addListener(fadeListener);
        }
    }

    private void clearPreloadState() {
        preloadIndex = -1;
        preloadItem = null;
        preloadResult = null;
        preloadReady = false;
        preloadResolving = false;
    }

    /**
     * Stops any blend/preload and restores the current song to full
     * volume. The preload player is kept for reuse; it is only
     * released on promotion (as the old primary) or destroy.
     */
    private void cancelFadeAndPreload() {
        handler.removeCallbacks(fadeTick);
        boolean wasFading = fading;
        fading = false;
        preloadGeneration++;
        clearPreloadState();
        if (fadePlayer != null) {
            try {
                fadePlayer.pause();
                fadePlayer.stop();
                fadePlayer.clearMediaItems();
                fadePlayer.setVolume(0f);
            } catch (Exception ignored) {
            }
        }
        if (wasFading && player != null) {
            player.setVolume(1f);
        }
    }

    /** Starts the equal-power blend into the preloaded next song. */
    private void beginFade(long durationMs) {
        if (fading || !preloadReady || fadePlayer == null
                || player == null) {
            return;
        }
        fading = true;
        fadeDurationMs = Math.max(300L, durationMs);
        fadeStartMs = System.currentTimeMillis();
        fadePlayer.setVolume(0f);
        fadePlayer.setPlaybackSpeed(Settings.playbackSpeed(this));
        fadePlayer.play();
        Diagnostics.log("Music crossfade " + fadeDurationMs + "ms into "
                + (preloadItem == null ? "?" : preloadItem.id));
        handler.removeCallbacks(fadeTick);
        handler.post(fadeTick);
        updatePlayButton();
    }

    private void stepFade() {
        if (!fading || player == null || fadePlayer == null) {
            return;
        }
        double t = (System.currentTimeMillis() - fadeStartMs)
                / (double) fadeDurationMs;
        if (t >= 1.0) {
            finishCrossfade();
            return;
        }
        double angle = t * Math.PI / 2.0;
        player.setVolume((float) Math.cos(angle));
        fadePlayer.setVolume((float) Math.sin(angle));
        handler.postDelayed(fadeTick, 50);
    }

    private void finishCrossfade() {
        if (!fading) {
            return;
        }
        handler.removeCallbacks(fadeTick);
        fading = false;
        promotePreloaded();
    }

    /**
     * The preloaded player becomes the shared player: listeners
     * move, claimPlayer releases the old primary, and the track
     * bookkeeping runs exactly as for a fresh pick - except the
     * song is already playing, so nothing re-resolves or restarts.
     */
    private void promotePreloaded() {
        if (fadePlayer == null || preloadItem == null
                || preloadIndex < 0) {
            cancelFadeAndPreload();
            return;
        }
        long oldDurationMs = player == null ? 0 : player.getDuration();
        int index = preloadIndex;
        PlayerResult result = preloadResult;
        ExoPlayer oldPlayer = player;
        player = fadePlayer;
        trackSelector = fadeSelector;
        fadePlayer = null;
        fadeSelector = null;
        clearPreloadState();
        preloadGeneration++;
        if (oldPlayer != null) {
            oldPlayer.removeListener(primaryListener);
        }
        player.removeListener(fadeListener);
        player.addListener(primaryListener);
        player.setVolume(1f);
        // Releases the old primary; the session/notification now
        // follow the promoted player.
        PlaybackService.claimPlayer(player, "music");
        PlaybackService.controller = this;
        int generation = onTrackBecameCurrent(index, oldDurationMs);
        playerSpinner.setVisibility(View.GONE);
        if (result != null) {
            if (result.durationMs > 0) {
                seekBar.setMax((int) Math.min(result.durationMs,
                        Integer.MAX_VALUE));
                seekBar.setKeyProgressIncrement((int) Math.max(1000,
                        result.durationMs / 20));
                durationText.setText(Ui.formatTime(result.durationMs));
            }
            fetchLyrics(current, result);
        } else {
            // Preload result missing (should not happen): lyrics
            // still load by title/channel instead of spinning.
            final VideoItem promoted = current;
            final int gen = generation;
            LyricsApi.fetch(promoted.title, promoted.channel, 0, gen,
                    new LyricsApi.Callback() {
                        @Override
                        public void onResult(LyricsApi.Lyrics result) {
                            if (isFinishing() || isDestroyed()
                                    || gen != playGeneration) {
                                return;
                            }
                            lyrics = result;
                            lyricIndex = -2;
                            showLyrics();
                        }
                    });
        }
        if (!player.isPlaying()) {
            player.play();
        }
        reattachEqualizer();
        updatePlayButton();
        updateNotification(true);
        Diagnostics.log("Music promoted preloaded track "
                + current.id + " gen=" + generation);
    }

    /** Keeps an enabled equalizer on the promoted player's session. */
    private void reattachEqualizer() {
        if (equalizer == null || player == null) {
            return;
        }
        try {
            int session = player.getAudioSessionId();
            if (equalizerSession == session) {
                return;
            }
            boolean enabled = equalizer.getEnabled();
            short bands = equalizer.getNumberOfBands();
            short[] levels = new short[bands];
            for (short band = 0; band < bands; band++) {
                levels[band] = equalizer.getBandLevel(band);
            }
            equalizer.release();
            equalizer = new android.media.audiofx.Equalizer(0, session);
            equalizerSession = session;
            for (short band = 0; band < bands
                    && band < equalizer.getNumberOfBands(); band++) {
                equalizer.setBandLevel(band, levels[band]);
            }
            equalizer.setEnabled(enabled);
        } catch (Exception e) {
            equalizer = null;
            equalizerSession = -1;
        }
    }

    /**
     * The one music media source: DASH manifest (audio track only
     * via the selector) or the smallest progressive stream. Fresh
     * picks and crossfade preloads build it identically.
     */
    private MediaSource buildMusicSource(PlayerResult result,
                                         VideoItem item) {
        HttpDataSource.Factory httpFactory =
                new SegmentHttpDataSource.Factory(result.clientUserAgent);
        DashManifest manifest = DashBuilder.build(result);
        if (manifest != null) {
            return new DashMediaSource.Factory(httpFactory)
                    .setLoadErrorHandlingPolicy(
                            new io.github.shivytyahoo.youglidetube.lite
                                    .core.FastFailLoadErrorPolicy())
                    .createMediaSource(manifest,
                            MediaItem.fromUri(Uri.parse(
                                    "lite://music/" + item.id)));
        }
        if (!result.progressive.isEmpty()) {
            StreamFormat smallest = null;
            for (StreamFormat format : result.progressive) {
                if (smallest == null
                        || format.height < smallest.height) {
                    smallest = format;
                }
            }
            return new ProgressiveMediaSource.Factory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(
                            Uri.parse(smallest.url)));
        }
        return null;
    }

    private void startPlayback(final VideoItem item, final int attempt,
                               final int generation) {
        clientAttempt = attempt;
        InnerTube.player(item.id, attempt,
                new InnerTube.Callback<PlayerResult>() {
                    @Override
                    public void onResult(PlayerResult result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (generation != playGeneration) {
                            return;
                        }
                        MediaSource source =
                                buildMusicSource(result, item);
                        if (source == null) {
                            playbackFailed(item, attempt, generation,
                                    "No streams");
                            return;
                        }
                        ended = false;
                        player.setMediaSource(source);
                        player.prepare();
                        if (resumePositionMs > 0) {
                            player.seekTo(resumePositionMs);
                            resumePositionMs = 0;
                        }
                        player.setPlayWhenReady(true);
                        if (result.durationMs > 0) {
                            seekBar.setMax((int) Math.min(
                                    result.durationMs, Integer.MAX_VALUE));
                            seekBar.setKeyProgressIncrement(
                                    (int) Math.max(1000,
                                            result.durationMs / 20));
                            durationText.setText(
                                    Ui.formatTime(result.durationMs));
                        }
                        fetchLyrics(item, result);
                        updatePlayButton();
                        updateNotification(true);
                    }

                    @Override
                    public void onError(String message) {
                        if (generation == playGeneration) {
                            playbackFailed(item, attempt, generation, message);
                        }
                    }
                });
    }

    /** Silent ladder like the watch page: next client, then a plain error. */
    private void playbackFailed(VideoItem item, int attempt, int generation,
                                String reason) {
        Diagnostics.log("Music playback fallback (client " + attempt
                + "): " + reason);
        if (attempt + 1 < InnerTube.playerClientCount()) {
            startPlayback(item, attempt + 1, generation);
            return;
        }
        playerSpinner.setVisibility(View.GONE);
        Ui.safeToast(MusicActivity.this, "This song could not be played.", android.widget.Toast.LENGTH_SHORT);
        updatePlayButton();
    }

    private void fetchLyrics(final VideoItem item, PlayerResult result) {
        final int generation = playGeneration;
        String title = result.title != null && !result.title.isEmpty()
                ? result.title : item.title;
        String channel = result.author != null && !result.author.isEmpty()
                ? result.author : item.channel;
        int durationSec = result.durationMs > 0
                ? (int) (result.durationMs / 1000) : 0;
        LyricsApi.fetch(title, channel, durationSec, generation,
                new LyricsApi.Callback() {
                    @Override
                    public void onResult(LyricsApi.Lyrics result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (generation != playGeneration
                                || (result != null
                                        && result.generation >= 0
                                        && result.generation
                                                != playGeneration)) {
                            return;
                        }
                        lyrics = result;
                        lyricIndex = -2;
                        showLyrics();
                    }
                });
    }

    private void playNext() {
        if (fading) {
            // Next during a blend finishes the blend, not a skip
            // past the song already fading in.
            finishCrossfade();
            return;
        }
        if (repeatMode == 2 && current != null && ended) {
            cancelFadeAndPreload();
            ended = false;
            player.seekTo(0);
            player.play();
            return;
        }
        if (shuffleOn && queue.size() > 1) {
            if (shuffleHistoryAt + 1 < shuffleHistory.size()) {
                // Forward through songs already shuffled to.
                shuffleHistoryAt++;
                playAt(shuffleHistory.get(shuffleHistoryAt));
                return;
            }
            int next = queueIndex;
            int guard = 0;
            while ((next == queueIndex
                    || shuffleHistory.contains(next))
                    && guard++ < 40
                    && shuffleHistory.size() < queue.size() - 1) {
                next = (int) (Math.random() * queue.size());
            }
            if (next == queueIndex) {
                next = (queueIndex + 1) % queue.size();
            }
            if (shuffleHistory.isEmpty()
                    || shuffleHistory.get(shuffleHistory.size() - 1)
                            != queueIndex) {
                shuffleHistory.add(queueIndex);
            }
            shuffleHistory.add(next);
            shuffleHistoryAt = shuffleHistory.size() - 1;
            playAt(next);
            return;
        }
        int nextIndex = nextQueueIndex();
        int crossfadeSec = MusicParity.crossfadeSeconds(this);
        if (nextIndex >= 0 && preloadReady
                && preloadIndex == nextIndex && player != null
                && player.isPlaying() && !ended) {
            if (crossfadeSec > 0
                    && MusicParity.crossfadeOnManualSkip(this)) {
                // Manual skip blends too, over the chosen length
                // (or whatever tail is left, if shorter).
                long remaining = player.getDuration() > 0
                        ? player.getDuration()
                                - player.getCurrentPosition()
                        : crossfadeSec * 1000L;
                beginFade(Math.min(crossfadeSec * 1000L,
                        Math.max(300L, remaining)));
                return;
            }
            if (crossfadeSec == 0 && MusicParity.gapless(this)) {
                promotePreloaded();
                return;
            }
        }
        if (queueIndex + 1 < queue.size()) {
            playAt(queueIndex + 1);
        } else if (repeatMode == 1 && !queue.isEmpty()) {
            playAt(0);
        } else {
            updatePlayButton();
            updateNotification(true);
        }
    }

    private void playPrevious() {
        if (fading) {
            cancelFadeAndPreload();
        }
        // Like most music players: restart first, then go back a song.
        if (player != null && player.getCurrentPosition() > 3000) {
            player.seekTo(0);
            player.play();
            return;
        }
        if (shuffleOn && shuffleHistoryAt > 0) {
            shuffleHistoryAt--;
            playAt(shuffleHistory.get(shuffleHistoryAt));
        } else if (queueIndex > 0) {
            playAt(queueIndex - 1);
        } else if (player != null) {
            player.seekTo(0);
        }
    }

    private void togglePlayPause() {
        if (current == null) {
            if (!queue.isEmpty()) {
                playAt(Math.max(0, queueIndex));
            } else if (adapter.getCount() > 0) {
                queue.clear();
                for (int i = 0; i < adapter.getCount(); i++) {
                    queue.add(adapter.getItem(i));
                }
                playAt(0);
            }
            return;
        }
        if (player.isPlaying()) {
            // Pausing mid-blend would strand two half-volume songs;
            // cancel back to the current track, then pause it.
            if (fading) {
                cancelFadeAndPreload();
            }
            player.pause();
        } else {
            if (ended) {
                ended = false;
                player.seekTo(0);
            }
            player.play();
        }
        updatePlayButton();
        updateNotification(true);
    }

    private void updatePlayButton() {
        boolean playing = player != null && player.isPlaying();
        if (playButton != null) {
            playButton.setIcon(playing ? IconButton.PAUSE
                    : IconButton.PLAY);
            playButton.setContentDescription(playing ? "Pause" : "Play");
        }
        refreshArtworkAnimation(playing);
    }

    /**
     * Ken Burns artwork drift: only while a song plays, the player
     * panel is visible and the setting allows it. Any other state
     * cancels it and restores the plain artwork - no hidden frames.
     */
    private void refreshArtworkAnimation(boolean playing) {
        if (artworkView == null) {
            return;
        }
        boolean visible = playerPanel != null
                && playerPanel.getVisibility() == View.VISIBLE;
        boolean wanted = playing && visible && current != null
                && MusicParity.animatedArtwork(this) && !isFinishing();
        if (wanted && artworkAnimator == null) {
            artworkAnimator = MusicParity.kenBurns(artworkView);
            artworkAnimator.start();
        } else if (!wanted && artworkAnimator != null) {
            MusicParity.stopKenBurns(artworkAnimator, artworkView);
            artworkAnimator = null;
        }
    }

    private void updateProgress() {
        if (player == null || current == null) {
            return;
        }
        long position = Math.max(0, player.getCurrentPosition());
        long duration = player.getDuration();
        if (duration > 0) {
            if (seekBar.getMax() != (int) Math.min(duration,
                    Integer.MAX_VALUE)) {
                seekBar.setMax((int) Math.min(duration, Integer.MAX_VALUE));
            }
            durationText.setText(Ui.formatTime(duration));
        }
        if (!seeking) {
            seekBar.setProgress((int) Math.min(position, seekBar.getMax()));
            positionText.setText(Ui.formatTime(position));
        }
        // SponsorBlock: jump over non-music intros/outros and sponsors.
        if (player.isPlaying()) {
            CommunityApi.Segment skip = skipper.skipSegmentAt(position);
            if (skip != null) {
                player.seekTo(skip.endMs);
                Ui.safeToast(MusicActivity.this, "Skipped " + skip.label().toLowerCase(
                        java.util.Locale.US), android.widget.Toast.LENGTH_SHORT);
            }
        }
        updateLyricHighlight(position);
        maybePreloadOrFade(position, duration);
        if (System.currentTimeMillis() - lastNotificationMs > 5000) {
            updateNotification(false);
        }
    }

    // ---------------------------------------------------------------- lyrics

    private void setLyricsStatus(String message) {
        lyricsStatus.setText(message);
        applyLyricsVisibility();
    }

    /**
     * The one place lyrics visibility is decided: heading, status
     * and lines move together with the Lyrics toggle, so a fetch
     * landing while lyrics are off cannot resurrect half the block.
     */
    private void applyLyricsVisibility() {
        int visibility = lyricsOn ? View.VISIBLE : View.GONE;
        if (lyricsHeading != null) {
            lyricsHeading.setVisibility(visibility);
        }
        if (lyricsScroll != null) {
            lyricsScroll.setVisibility(visibility);
        }
        if (lyricsStatus != null) {
            boolean hasLines = lyrics != null && !lyrics.isEmpty();
            lyricsStatus.setVisibility(lyricsOn && !hasLines
                    ? View.VISIBLE : View.GONE);
        }
    }

    private void showLyrics() {
        lyricViews.clear();
        lyricsBox.removeAllViews();
        if (lyrics == null || lyrics.isEmpty()) {
            setLyricsStatus(lyrics != null && lyrics.instrumental
                    ? "Instrumental - no lyrics."
                    : "No lyrics found for this song.");
            return;
        }
        applyLyricsVisibility();
        if (lyricsHeading != null) {
            lyricsHeading.setText(romaniseOn
                    ? "Lyrics (romanised)" : "Lyrics");
        }
        for (final LyricsApi.Line line : lyrics.lines) {
            String shown = line.displayText(romaniseOn);
            TextView view = Ui.text(this, shown.isEmpty() ? " " : shown,
                    tv ? 19 : 16, Ui.TEXT_SECONDARY, false);
            view.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
            if (line.timeMs >= 0 && !tv) {
                // Phone: tap a line to seek. TV lines stay plain
                // text (the scroll area owns D-pad), and the ring
                // is a state list, not a permanent outline.
                view.setClickable(true);
                view.setFocusable(true);
                view.setBackground(Ui.focusableBackground(this,
                        Color.TRANSPARENT, 8));
                view.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (player != null) {
                            player.seekTo(line.timeMs);
                            player.play();
                        }
                    }
                });
            }
            lyricViews.add(view);
            lyricsBox.addView(view);
        }
        applyLyricsVisibility();
        lyricsScroll.scrollTo(0, 0);
        if (lyrics.synced && player != null) {
            updateLyricHighlight(Math.max(0, player.getCurrentPosition()));
        }
    }

    private void updateLyricHighlight(long positionMs) {
        if (lyrics == null || !lyrics.synced || lyricViews.isEmpty()) {
            return;
        }
        int index = lyrics.indexAt(positionMs);
        if (index == lyricIndex) {
            return;
        }
        if (lyricIndex >= 0 && lyricIndex < lyricViews.size()) {
            TextView previous = lyricViews.get(lyricIndex);
            previous.setTextColor(Ui.TEXT_SECONDARY);
            previous.setTypeface(Typeface.DEFAULT);
        }
        lyricIndex = index;
        if (index >= 0 && index < lyricViews.size()) {
            final TextView active = lyricViews.get(index);
            active.setTextColor(Ui.TEXT);
            active.setTypeface(Typeface.DEFAULT_BOLD);
            // While the user is reading/scrolling lyrics by hand,
            // highlight moves but the scroll position is theirs.
            if (lyricsScroll != null && (lyricsScroll.hasFocus()
                    || System.currentTimeMillis()
                            < lyricsManualUntilMs)) {
                return;
            }
            lyricsScroll.post(new Runnable() {
                @Override
                public void run() {
                    int target = active.getTop()
                            - lyricsScroll.getHeight() / 3;
                    lyricsScroll.smoothScrollTo(0, Math.max(0, target));
                }
            });
        }
    }

    // ------------------------------------------------------------ options

    private View buildOptionsRow() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFocusable(false);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 4));
        scroll.addView(row);
        likeButton = addOption(row, IconButton.LIKE, "Like",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { rate(true); }
                });
        dislikeButton = addOption(row, IconButton.DISLIKE, "Dislike",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { rate(false); }
                });
        addOption(row, IconButton.DOWNLOAD, "Download", new View.OnClickListener() {
            @Override public void onClick(View v) { showDownloadPicker(); }
        });
        addOption(row, IconButton.SHARE, "Share", new View.OnClickListener() {
            @Override public void onClick(View v) { shareSong(); }
        });
        addOption(row, IconButton.SAVE, "Save", new View.OnClickListener() {
            @Override public void onClick(View v) { showSaveDialog(); }
        });
        addOption(row, IconButton.QUEUE, "Queue", new View.OnClickListener() {
            @Override public void onClick(View v) { showQueueDialog(); }
        });
        shuffleButton = addOption(row, IconButton.SHUFFLE, "Shuffle",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        shuffleOn = !shuffleOn;
                        shuffleHistory.clear();
                        shuffleHistoryAt = -1;
                        getSharedPreferences("music", MODE_PRIVATE)
                                .edit().putBoolean("shuffle", shuffleOn)
                                .apply();
                        applyShuffleRepeatButtons();
                        toast(shuffleOn ? "Shuffle on" : "Shuffle off");
                    }
                });
        repeatButton = addOption(row, IconButton.LOOP, "Repeat",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        repeatMode = (repeatMode + 1) % 3;
                        getSharedPreferences("music", MODE_PRIVATE)
                                .edit().putInt("repeat", repeatMode)
                                .apply();
                        applyShuffleRepeatButtons();
                        toast(repeatMode == 0 ? "Repeat off"
                                : repeatMode == 1 ? "Repeat all"
                                : "Repeat one");
                    }
                });
        addOption(row, IconButton.SLEEP, "Sleep", new View.OnClickListener() {
            @Override public void onClick(View v) { showSleepDialog(); }
        });
        addOption(row, IconButton.EQUALIZER, "Equalizer",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { openEqualizer(); }
                });
        qualityButton = addOption(row, IconButton.AUDIO, "Quality",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showQualityDialog();
                    }
                });
        addOption(row, IconButton.ACCOUNT, "Artist", new View.OnClickListener() {
            @Override public void onClick(View v) { openArtist(); }
        });
        addOption(row, IconButton.DESCRIPTION, "Lyrics",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        lyricsOn = !lyricsOn;
                        applyLyricsVisibility();
                        toast(lyricsOn ? "Lyrics on" : "Lyrics off");
                    }
                });
        addOption(row, IconButton.AUDIO, "Recognize",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        startRecognition();
                    }
                });
        addOption(row, IconButton.MORE_VERTICAL, "More",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showMusicMoreDialog();
                    }
                });
        return scroll;
    }

    private IconButton addOption(LinearLayout row, int icon, String label,
                                 View.OnClickListener listener) {
        IconButton button = new IconButton(this, icon, label);
        button.setLabel(label);
        button.setGlyphFraction(0.55f);
        button.setOnClickListener(listener);
        int optionSize = Ui.dp(this, shortTv() ? 60 : tv ? 72 : 60);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                optionSize, optionSize);
        params.setMargins(0, 0, Ui.dp(this, 4), 0);
        row.addView(button, params);
        return button;
    }

    private void toast(String message) {
        Ui.safeToast(this, message, Toast.LENGTH_SHORT);
    }

    private boolean needSong() {
        if (current == null) {
            toast("Pick a song first");
            return true;
        }
        return false;
    }

    private void applyShuffleRepeatButtons() {
        if (shuffleButton != null) {
            shuffleButton.setTint(shuffleOn
                    ? Ui.accent(this) : Ui.TEXT);
            shuffleButton.setActiveState(shuffleOn);
        }
        if (repeatButton != null) {
            repeatButton.setTint(repeatMode == 0
                    ? Ui.TEXT : Ui.accent(this));
            repeatButton.setActiveState(repeatMode != 0);
            repeatButton.setLabel(repeatMode == 2 ? "Repeat 1"
                    : "Repeat");
        }
    }

    private void applyQualityMarker() {
        if (qualityButton == null) {
            return;
        }
        qualityButton.setLabel(audioCap == 0 ? "Quality"
                : (audioCap / 1000) + "k");
        qualityButton.setActiveState(audioCap > 0);
    }

    private int rateState(String videoId) {
        Integer state = rateStates.get(videoId);
        if (state != null) {
            return state;
        }
        return LibraryStore.isLiked(this, videoId) ? 1 : 0;
    }

    private void refreshRateButtons() {
        if (current == null) {
            return;
        }
        int state = rateState(current.id);
        if (likeButton != null) {
            likeButton.setActiveState(state == 1);
            likeButton.setTint(state == 1 ? Ui.accent(this) : Ui.TEXT);
            likeButton.setLabel(state == 1 ? "Liked" : "Like");
        }
        if (dislikeButton != null) {
            dislikeButton.setActiveState(state == -1);
            dislikeButton.setTint(state == -1
                    ? Ui.accent(this) : Ui.TEXT);
            dislikeButton.setLabel(state == -1 ? "Disliked" : "Dislike");
        }
    }

    /** Like/dislike toggle with visible state and local Liked sync. */
    private void rate(final boolean like) {
        if (needSong()) {
            return;
        }
        if (!Auth.get(this).signedIn()) {
            showSignInDialog(like ? "like songs" : "dislike songs");
            return;
        }
        final VideoItem song = current;
        final int before = rateState(song.id);
        final int direction = like ? 1 : -1;
        final int after = before == direction ? 0 : direction;
        rateStates.put(song.id, after);
        if (after == 1) {
            LibraryStore.addVideo(this, LibraryStore.ID_LIKED, song);
        } else if (before == 1) {
            LibraryStore.removeVideo(this, LibraryStore.ID_LIKED,
                    song.id);
        }
        refreshRateButtons();
        InnerTube.Callback<Boolean> cb = new InnerTube.Callback<Boolean>() {
            @Override public void onResult(Boolean ok) {
                if (isFinishing() || isDestroyed()) { return; }
                if (!ok) {
                    rollbackRate(song, before, after);
                    toast("Sign in to rate songs");
                } else {
                    toast(after == 1 ? "Liked"
                            : after == -1 ? "Disliked" : "Rating removed");
                }
            }
            @Override public void onError(String message) {
                if (isFinishing() || isDestroyed()) { return; }
                rollbackRate(song, before, after);
                toast(message);
            }
        };
        if (after == 1) {
            EngagementApi.like(this, song.id, cb);
        } else if (after == -1) {
            EngagementApi.dislike(this, song.id, cb);
        } else {
            EngagementApi.removeLike(this, song.id, cb);
        }
    }

    private void rollbackRate(VideoItem song, int before, int after) {
        rateStates.put(song.id, before);
        if (before == 1) {
            LibraryStore.addVideo(this, LibraryStore.ID_LIKED, song);
        } else if (after == 1) {
            LibraryStore.removeVideo(this, LibraryStore.ID_LIKED,
                    song.id);
        }
        refreshRateButtons();
    }

    private void showSignInDialog(String what) {
        LinearLayout box = dialogBox("Sign in");
        TextView sub = Ui.text(this, "Sign in to " + what
                + ". Guest mode keeps working without sign-in.",
                14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams subParams = wrap();
        subParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
        box.addView(sub, subParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        Button web = Ui.buttonWithIcon(this, "Web sign-in",
                IconButton.ACCOUNT);
        box.addView(web, dialogRowParams());
        web.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.safeDismiss(dialog);
                startActivity(new Intent(MusicActivity.this,
                        WebLoginActivity.class));
            }
        });
        Button home = Ui.buttonWithIcon(this,
                "TV code sign-in on Home", IconButton.ACCOUNT);
        box.addView(home, dialogRowParams());
        home.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.safeDismiss(dialog);
                startActivity(new Intent(MusicActivity.this,
                        MainActivity.class));
            }
        });
        showDialog(dialog, web);
    }

    /** In-place download picker (watch-page method); music keeps
     *  playing instead of bouncing to the watch page. */
    private void showDownloadPicker() {
        if (needSong()) {
            return;
        }
        if (Downloader.isRunning()) {
            toast("A download is already running ("
                    + Downloader.lastPercent() + "%)");
            return;
        }
        final VideoItem song = current;
        toast("Getting download qualities...");
        InnerTube.extractAll(song.id,
                new InnerTube.Callback<PlayerResult>() {
                    @Override
                    public void onResult(PlayerResult result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        java.util.List<StreamFormat> ladder =
                                Downloader.downloadLadder(result);
                        final StreamFormat audio =
                                Downloader.bestAudio(result);
                        if (ladder.isEmpty() && audio == null) {
                            toast("No downloadable streams for this song.");
                            return;
                        }
                        LinearLayout box = dialogBox("Download quality");
                        final android.app.AlertDialog dialog =
                                new android.app.AlertDialog.Builder(
                                        MusicActivity.this)
                                        .setView(box).create();
                        ScrollView scroll = dialogScroll(box);
                        View first = null;
                        if (audio != null) {
                            Button button = Ui.buttonWithIcon(
                                    MusicActivity.this,
                                    "Audio only"
                                            + (audio.contentLength > 0
                                                    ? "  -  " + Downloader
                                                            .formatBytes(
                                                                    audio.contentLength)
                                                    : ""),
                                    IconButton.AUDIO);
                            button.setGravity(Gravity.CENTER_VERTICAL
                                    | Gravity.START);
                            scrollBox(scroll).addView(button,
                                    dialogRowParams());
                            first = button;
                            button.setOnClickListener(
                                    new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            Ui.safeDismiss(dialog);
                                            startSongDownload(song, null,
                                                    audio);
                                        }
                                    });
                        }
                        for (final StreamFormat format : ladder) {
                            Button button = Ui.buttonWithIcon(
                                    MusicActivity.this,
                                    Downloader.qualityLabel(format),
                                    IconButton.DOWNLOAD);
                            button.setGravity(Gravity.CENTER_VERTICAL
                                    | Gravity.START);
                            scrollBox(scroll).addView(button,
                                    dialogRowParams());
                            if (first == null) {
                                first = button;
                            }
                            button.setOnClickListener(
                                    new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            Ui.safeDismiss(dialog);
                                            startSongDownload(song, format,
                                                    audio);
                                        }
                                    });
                        }
                        showDialog(dialog, first);
                    }

                    @Override
                    public void onError(String message) {
                        if (!isFinishing() && !isDestroyed()) {
                            toast("Could not get streams. " + message);
                        }
                    }
                });
    }

    private void startSongDownload(VideoItem song, StreamFormat video,
                                   StreamFormat audio) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    "android.permission.POST_NOTIFICATIONS"}, 3);
        }
        boolean started = Downloader.start(this, song.id, song.title,
                video, audio);
        if (started) {
            DownloadService.start(this);
            toast("Download started");
        } else {
            toast("Another download is already running.");
        }
    }

    private void shareSong() {
        if (needSong()) {
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT,
                current.title + "\nhttps://youtu.be/" + current.id);
        startActivity(Intent.createChooser(send, "Share song"));
    }

    private void showSaveDialog() {
        if (needSong()) {
            return;
        }
        final VideoItem song = current;
        LinearLayout box = dialogBox("Save to playlist");
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        ScrollView scroll = dialogScroll(box);
        View first = null;
        for (final LibraryStore.Playlist playlist
                : LibraryStore.localPlaylists(this)) {
            boolean already = LibraryStore.contains(this, playlist.id,
                    song.id);
            Button button = Ui.buttonWithIcon(this,
                    playlist.name + (already ? "  \u2713" : ""),
                    IconButton.PLAYLIST);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            scrollBox(scroll).addView(button, dialogRowParams());
            if (first == null) {
                first = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean added = LibraryStore.addVideo(
                            MusicActivity.this, playlist.id, song);
                    Ui.safeDismiss(dialog);
                    toast(added ? "Saved to " + playlist.name
                            : "Already in " + playlist.name);
                    refreshRateButtons();
                }
            });
        }
        Button create = Ui.buttonWithIcon(this, "New playlist",
                IconButton.PLUS);
        create.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        scrollBox(scroll).addView(create, dialogRowParams());
        create.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showCreatePlaylistDialog(song);
            }
        });
        showDialog(dialog, first);
    }

    private void showCreatePlaylistDialog(final VideoItem song) {
        LinearLayout box = dialogBox("New playlist");
        final EditText field = new EditText(this);
        field.setHint("Playlist name");
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setBackground(editTextBackground());
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        field.setSingleLine(true);
        field.setImeOptions(
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams fieldParams = dialogRowParams();
        box.addView(field, fieldParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        Button create = Ui.buttonWithIcon(this, "Create and save",
                IconButton.PLUS);
        box.addView(create, dialogRowParams());
        View.OnClickListener action = new View.OnClickListener() {
            @Override public void onClick(View v) {
                String name = field.getText().toString().trim();
                if (name.isEmpty()) {
                    toast("Give the playlist a name");
                    return;
                }
                LibraryStore.Playlist playlist =
                        LibraryStore.createPlaylist(MusicActivity.this,
                                name);
                Ui.safeDismiss(dialog);
                if (playlist == null) {
                    toast("Playlist limit reached");
                    return;
                }
                LibraryStore.addVideo(MusicActivity.this, playlist.id,
                        song);
                toast("Saved to " + playlist.name);
            }
        };
        create.setOnClickListener(action);
        field.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId,
                                                  KeyEvent event) {
                        create.performClick();
                        return true;
                    }
                });
        showDialog(dialog, field);
    }

    private void showQueueDialog() {
        LinearLayout box = dialogBox("Up next");
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box).create();
        ScrollView queueScroll = new ScrollView(this);
        queueScroll.setFocusable(false);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        queueScroll.addView(listBox);
        Button closeButton = null;
        if (queue.isEmpty()) {
            box.addView(Ui.text(this, "Queue is empty.", 15,
                    Ui.TEXT_SECONDARY, false));
            closeButton = Ui.button(this, "Close");
            LinearLayout.LayoutParams closeParams = wrap();
            closeParams.setMargins(0, Ui.dp(this, 12), 0, 0);
            box.addView(closeButton, closeParams);
            closeButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                }
            });
        } else {
            box.addView(queueScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, 360)));
        }
        Button currentButton = null;
        for (int i = 0; i < queue.size(); i++) {
            final int index = i;
            VideoItem item = queue.get(i);
            Button button = Ui.buttonWithIcon(this,
                    (i == queueIndex ? "Playing: " : "") + item.title,
                    i == queueIndex ? IconButton.PLAY : IconButton.MUSIC);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            button.setSingleLine(true);
            button.setEllipsize(android.text.TextUtils.TruncateAt.END);
            listBox.addView(button, dialogRowParams());
            if (i == queueIndex) {
                currentButton = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    playAt(index);
                }
            });
        }
        showDialog(dialog, currentButton != null
                ? currentButton : closeButton);
        if (currentButton != null) {
            final Button target = currentButton;
            queueScroll.post(new Runnable() {
                @Override
                public void run() {
                    queueScroll.scrollTo(0, Math.max(0, target.getTop()
                            - Ui.dp(MusicActivity.this, 80)));
                    target.requestFocus();
                }
            });
        }
    }

    private void showSleepDialog() {
        LinearLayout box = dialogBox("Sleep timer");
        if (sleepAtEndOfSong) {
            box.addView(Ui.text(this, "Stops at the end of this song.",
                    14, Ui.TEXT_SECONDARY, false));
        } else if (sleepDeadlineMs > System.currentTimeMillis()) {
            long remainingMin = Math.max(1,
                    (sleepDeadlineMs - System.currentTimeMillis())
                            / 60000L);
            box.addView(Ui.text(this,
                    "Stops in about " + remainingMin + " minutes.",
                    14, Ui.TEXT_SECONDARY, false));
        }
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        ScrollView scroll = dialogScroll(box);
        View first = null;
        final int[] minutes = {0, 5, 15, 30, 45, 60};
        for (final int minute : minutes) {
            Button button = Ui.buttonWithIcon(this,
                    minute == 0 ? "Off" : minute + " minutes",
                    IconButton.SLEEP);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            scrollBox(scroll).addView(button, dialogRowParams());
            if (first == null) {
                first = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    handler.removeCallbacks(sleepRunnable);
                    sleepAtEndOfSong = false;
                    sleepDeadlineMs = minute > 0
                            ? System.currentTimeMillis()
                                    + minute * 60L * 1000L : 0;
                    if (minute > 0) {
                        handler.postDelayed(sleepRunnable,
                                minute * 60L * 1000L);
                    }
                    Ui.safeDismiss(dialog);
                    toast(minute == 0 ? "Sleep timer off"
                            : "Sleep in " + minute + " minutes");
                }
            });
        }
        Button endOfSong = Ui.buttonWithIcon(this, "End of song",
                IconButton.SLEEP);
        endOfSong.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        scrollBox(scroll).addView(endOfSong, dialogRowParams());
        endOfSong.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                handler.removeCallbacks(sleepRunnable);
                sleepDeadlineMs = 0;
                sleepAtEndOfSong = true;
                Ui.safeDismiss(dialog);
                toast("Playback stops at the end of this song");
            }
        });
        showDialog(dialog, first);
    }

    /**
     * In-app equalizer on the player's own audio session (watch-page
     * method). The effect is reused while the session lives and
     * rebuilt when the player gets a new session, instead of firing
     * a system panel that may not exist on TV.
     */
    private void openEqualizer() {
        if (player == null) {
            toast("Pick a song first");
            return;
        }
        try {
            int session = player.getAudioSessionId();
            if (equalizer == null || equalizerSession != session) {
                if (equalizer != null) {
                    equalizer.release();
                }
                equalizer = new android.media.audiofx.Equalizer(0,
                        session);
                equalizerSession = session;
            }
        } catch (Exception e) {
            toast("No equalizer on this device");
            return;
        }
        LinearLayout box = dialogBox("Equalizer");
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        ScrollView scroll = dialogScroll(box);
        LinearLayout inner = scrollBox(scroll);
        final Button toggle = Ui.button(this,
                equalizer.getEnabled() ? "Turn off" : "Turn on");
        inner.addView(toggle, dialogRowParams());
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !equalizer.getEnabled();
                equalizer.setEnabled(on);
                toggle.setText(on ? "Turn off" : "Turn on");
            }
        });
        short bands = equalizer.getNumberOfBands();
        final short[] range = equalizer.getBandLevelRange();
        for (short band = 0; band < bands; band++) {
            final short b = band;
            int hz = equalizer.getCenterFreq(band) / 1000;
            TextView label = Ui.text(this, hz + " Hz", 13,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams labelParams = wrap();
            labelParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            inner.addView(label, labelParams);
            SeekBar seek = new SeekBar(this);
            Ui.styleSeekBar(this, seek);
            seek.setFocusable(true);
            seek.setMax(range[1] - range[0]);
            seek.setProgress(equalizer.getBandLevel(band) - range[0]);
            seek.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar bar,
                                                      int progress,
                                                      boolean fromUser) {
                            if (fromUser) {
                                equalizer.setEnabled(true);
                                equalizer.setBandLevel(b,
                                        (short) (progress + range[0]));
                                toggle.setText("Turn off");
                            }
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar bar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar bar) {
                        }
                    });
            inner.addView(seek, matchRow());
        }
        showDialog(dialog, toggle);
    }

    // ------------------------------------------- parity settings/dialogs

    /**
     * Music parity settings in one reachable dialog (TV + phone):
     * crossfade, gapless, lock-screen player, animated artwork,
     * romanised lyrics, lyrics share card, recognition, Last.fm.
     * Every row acts immediately and shows its real state.
     */
    private void showMusicMoreDialog() {
        LinearLayout box = dialogBox("Music options");
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        ScrollView scroll = dialogScroll(box);
        LinearLayout inner = scrollBox(scroll);
        View first = null;

        if (!tv) {
            addToggleRow(inner, "Lock-screen player",
                    MusicParity.lockScreenPlayer(this),
                    new ToggleAction() {
                        @Override
                        public boolean toggle() {
                            boolean value = !MusicParity
                                    .lockScreenPlayer(MusicActivity.this);
                            MusicParity.setLockScreenPlayer(
                                    MusicActivity.this, value);
                            updateNotification(true);
                            return value;
                        }
                    });
            if (current != null && lockScreenDeclared()) {
                Button lockScreen = Ui.buttonWithIcon(this,
                        "Open lock-screen player", IconButton.PLAY);
                lockScreen.setGravity(
                        Gravity.CENTER_VERTICAL | Gravity.START);
                lockScreen.setOnClickListener(
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                Ui.safeDismiss(dialog);
                                startActivity(LockScreenActivity
                                        .intent(MusicActivity.this));
                            }
                        });
                inner.addView(lockScreen, dialogRowParams());
            }
        }
        addToggleRow(inner, "Animated artwork",
                MusicParity.animatedArtwork(this), new ToggleAction() {
                    @Override
                    public boolean toggle() {
                        boolean value = !MusicParity.animatedArtwork(
                                MusicActivity.this);
                        MusicParity.setAnimatedArtwork(
                                MusicActivity.this, value);
                        refreshArtworkAnimation(player != null
                                && player.isPlaying());
                        return value;
                    }
                });
        addToggleRow(inner, "Romanise lyrics", romaniseOn,
                new ToggleAction() {
                    @Override
                    public boolean toggle() {
                        romaniseOn = !romaniseOn;
                        MusicParity.setRomaniseLyrics(
                                MusicActivity.this, romaniseOn);
                        if (lyrics != null) {
                            lyricIndex = -2;
                            showLyrics();
                        }
                        return romaniseOn;
                    }
                });

        Button shareCard = Ui.buttonWithIcon(this,
                "Share lyrics card", IconButton.SHARE);
        shareCard.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        shareCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                shareLyricsCard();
            }
        });
        inner.addView(shareCard, dialogRowParams());

        Button recognize = Ui.buttonWithIcon(this,
                "Recognize song playing nearby", IconButton.AUDIO);
        recognize.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        recognize.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                startRecognition();
            }
        });
        inner.addView(recognize, dialogRowParams());

        Button lastFm = Ui.buttonWithIcon(this,
                MusicParity.lastFmConfigured(this)
                        ? "Last.fm: connected as "
                                + MusicParity.lastFmUser(this)
                        : "Last.fm scrobbling: connect",
                IconButton.MUSIC);
        lastFm.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        lastFm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showLastFmDialog();
            }
        });
        inner.addView(lastFm, dialogRowParams());
        showDialog(dialog, first);
    }

    private interface ToggleAction {
        boolean toggle();
    }

    private void addToggleRow(LinearLayout inner, final String label,
                              boolean initial,
                              final ToggleAction action) {
        final Button button = Ui.buttonWithIcon(this,
                label + ": " + (initial ? "On" : "Off"),
                IconButton.CHECK);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean value = action.toggle();
                button.setText(label + ": " + (value ? "On" : "Off"));
            }
        });
        inner.addView(button, dialogRowParams());
    }

    private boolean lockScreenDeclared() {
        try {
            getPackageManager().getActivityInfo(
                    new android.content.ComponentName(this,
                            LockScreenActivity.class), 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Lyrics card image share, with an honest text fallback. */
    private void shareLyricsCard() {
        if (needSong()) {
            return;
        }
        if (lyrics == null || lyrics.isEmpty()) {
            toast("No lyrics for this song yet");
            return;
        }
        java.util.List<String> lines = new ArrayList<String>();
        int start = lyricIndex >= 0 ? lyricIndex : 0;
        for (int i = start; i < lyrics.lines.size()
                && lines.size() < 6; i++) {
            String text = lyrics.lines.get(i).displayText(romaniseOn);
            if (!text.trim().isEmpty()) {
                lines.add(text.trim());
            }
        }
        if (lines.isEmpty()) {
            toast("No lyrics lines to share");
            return;
        }
        Bitmap card = MusicParity.lyricsShareCard(artwork,
                current.title, current.channel, lines);
        Intent share = MusicParity.lyricsCardShareIntent(this, card,
                current.title);
        if (share != null) {
            startActivity(share);
            return;
        }
        // Pre-Android-10 (or MediaStore refused): share the words.
        StringBuilder text = new StringBuilder();
        for (String line : lines) {
            text.append(line).append('\n');
        }
        text.append("\n- ").append(current.title)
                .append(" (").append(current.channel).append(")\n")
                .append("https://youtu.be/").append(current.id);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text.toString());
        startActivity(Intent.createChooser(send, "Share lyrics"));
        toast("Lyrics card image needs Android 10+; shared as text");
    }

    // -------------------------------------------------------- Last.fm

    private EditText dialogField(LinearLayout inner, String hint,
                                 String value, boolean password) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setBackground(editTextBackground());
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        field.setFocusable(true);
        if (password) {
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType
                            .TYPE_TEXT_VARIATION_PASSWORD);
        }
        if (value != null && !value.isEmpty()) {
            field.setText(value);
        }
        inner.addView(field, dialogRowParams());
        return field;
    }

    /**
     * Last.fm connect: the user's own API key/secret pair (none is
     * bundled) + one sign-in. Only the session key is stored; the
     * password is used for the sign-in call and never saved.
     */
    private void showLastFmDialog() {
        LinearLayout box = dialogBox("Last.fm scrobbling");
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        ScrollView scroll = dialogScroll(box);
        LinearLayout inner = scrollBox(scroll);
        boolean connected = MusicParity.lastFmConfigured(this);
        TextView status = Ui.text(this, connected
                ? "Connected as " + MusicParity.lastFmUser(this)
                        + ". Songs scrobble beside ListenBrainz."
                : "Create an API account at last.fm/api/account/create, "
                        + "paste its key and secret, then sign in. "
                        + "Your password is never stored.",
                14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        inner.addView(status, statusParams);
        final EditText apiKey = dialogField(inner, "API key",
                MusicParity.lastFmApiKey(this), false);
        final EditText secret = dialogField(inner,
                connected ? "Shared secret (blank keeps saved)"
                        : "Shared secret", "", true);
        final EditText user = dialogField(inner, "Last.fm user name",
                MusicParity.lastFmUser(this), false);
        final EditText password = dialogField(inner,
                "Last.fm password (not stored)", "", true);
        final Button connect = Ui.buttonWithIcon(this,
                connected ? "Reconnect" : "Connect", IconButton.CHECK);
        connect.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        connect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String secretValue = secret.getText().toString().trim();
                if (secretValue.isEmpty()
                        && MusicParity.lastFmConfigured(
                                MusicActivity.this)) {
                    secretValue = getSharedPreferences(
                            Settings.PREFS, MODE_PRIVATE)
                            .getString(MusicParity.KEY_LASTFM_SECRET,
                                    "");
                }
                connect.setEnabled(false);
                connect.setText("Connecting…");
                MusicParity.lastFmSignIn(MusicActivity.this,
                        apiKey.getText().toString(), secretValue,
                        user.getText().toString(),
                        password.getText().toString(),
                        new InnerTube.Callback<String>() {
                            @Override
                            public void onResult(String name) {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                Ui.safeDismiss(dialog);
                                toast("Last.fm connected as " + name);
                            }

                            @Override
                            public void onError(String message) {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                connect.setEnabled(true);
                                connect.setText("Connect");
                                toast(message);
                            }
                        });
            }
        });
        inner.addView(connect, dialogRowParams());
        if (connected) {
            Button disconnect = Ui.buttonWithIcon(this,
                    "Disconnect Last.fm", IconButton.CLOSE);
            disconnect.setGravity(
                    Gravity.CENTER_VERTICAL | Gravity.START);
            disconnect.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    MusicParity.lastFmDisconnect(MusicActivity.this);
                    Ui.safeDismiss(dialog);
                    toast("Last.fm disconnected");
                }
            });
            inner.addView(disconnect, dialogRowParams());
        }
        showDialog(dialog, apiKey);
    }

    // ----------------------------------------------------- recognition

    private static final int REQUEST_RECORD_AUDIO = 78;

    /**
     * Recognize a song playing nearby: permission first, current
     * playback paused so the mic hears the room, then 12s listen +
     * identify with honest states at every step.
     */
    private void startRecognition() {
        if (!getPackageManager().hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_MICROPHONE)) {
            toast("No microphone on this device, so recognition "
                    + "cannot listen here.");
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager
                        .PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    android.Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO);
            return;
        }
        recognitionResume = player != null && player.isPlaying();
        if (recognitionResume) {
            if (fading) {
                cancelFadeAndPreload();
            }
            player.pause();
            updatePlayButton();
            updateNotification(true);
        }
        LinearLayout box = dialogBox("Recognize song");
        recognitionStatus = Ui.text(this,
                "Listening… play the song near the microphone.",
                15, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        box.addView(recognitionStatus, statusParams);
        ProgressBar spinner = new ProgressBar(this);
        box.addView(spinner, wrap());
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .setCancelable(false).create();
        recognitionDialog = dialog;
        Button cancel = Ui.buttonWithIcon(this, "Cancel",
                IconButton.CLOSE);
        cancel.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                MusicParity.cancelRecognition();
            }
        });
        box.addView(cancel, dialogRowParams());
        showDialog(dialog, cancel);
        MusicParity.recognize(new MusicParity.RecognizeListener() {
            @Override
            public void onState(String state) {
                if (recognitionStatus != null
                        && recognitionDialog != null
                        && recognitionDialog.isShowing()) {
                    recognitionStatus.setText(state);
                }
            }

            @Override
            public void onResult(MusicParity.Recognized recognized) {
                dismissRecognition();
                showRecognizedDialog(recognized);
            }

            @Override
            public void onError(String message) {
                dismissRecognition();
                resumeAfterRecognition();
                toast(message);
            }
        });
    }

    private void dismissRecognition() {
        if (recognitionDialog != null) {
            Ui.safeDismiss(recognitionDialog);
            recognitionDialog = null;
        }
        recognitionStatus = null;
    }

    private void resumeAfterRecognition() {
        if (recognitionResume && player != null && current != null
                && !player.isPlaying()) {
            player.play();
            updatePlayButton();
            updateNotification(true);
        }
        recognitionResume = false;
    }

    private void showRecognizedDialog(
            final MusicParity.Recognized recognized) {
        LinearLayout box = dialogBox("Song recognized");
        StringBuilder detail = new StringBuilder();
        detail.append(recognized.title);
        if (!recognized.artist.isEmpty()) {
            detail.append("\n").append(recognized.artist);
        }
        if (!recognized.album.isEmpty()) {
            detail.append("\nAlbum: ").append(recognized.album);
        }
        TextView text = Ui.text(this, detail.toString(), 16, Ui.TEXT,
                false);
        LinearLayout.LayoutParams textParams = wrap();
        textParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        box.addView(text, textParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        Button play = Ui.buttonWithIcon(this, "Play song",
                IconButton.PLAY);
        play.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                recognitionResume = false;
                if (!recognized.youtubeVideoId.isEmpty()) {
                    queue.clear();
                    queue.add(new VideoItem(recognized.youtubeVideoId,
                            recognized.title, recognized.artist,
                            "Recognized song", ""));
                    playAt(0);
                } else {
                    String query = (recognized.artist + " "
                            + recognized.title).trim();
                    searchField.setText(query);
                    loadSearch(query, true);
                }
            }
        });
        box.addView(play, dialogRowParams());
        Button search = Ui.buttonWithIcon(this, "Search this song",
                IconButton.SEARCH);
        search.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        search.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                recognitionResume = false;
                String query = (recognized.artist + " "
                        + recognized.title).trim();
                searchField.setText(query);
                loadSearch(query, true);
            }
        });
        box.addView(search, dialogRowParams());
        Button close = Ui.buttonWithIcon(this, "Close",
                IconButton.CLOSE);
        close.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                resumeAfterRecognition();
            }
        });
        box.addView(close, dialogRowParams());
        dialog.setOnCancelListener(
                new android.content.DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(
                            android.content.DialogInterface d) {
                        resumeAfterRecognition();
                    }
                });
        showDialog(dialog, play);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions,
                grantResults);
        if (requestCode == REQUEST_RECORD_AUDIO) {
            if (grantResults.length > 0 && grantResults[0]
                    == android.content.pm.PackageManager
                            .PERMISSION_GRANTED) {
                startRecognition();
            } else {
                toast("Microphone permission denied, so recognition "
                        + "cannot listen.");
            }
        }
    }

    private void showQualityDialog() {
        LinearLayout box = dialogBox("Audio quality");
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        ScrollView scroll = dialogScroll(box);
        final String[] labels = {"Auto (best available)", "High (256k)",
                "Medium (128k, data saver)", "Low (64k, data saver)"};
        final int[] caps = {0, 256000, 128000, 64000};
        View selected = null;
        for (int i = 0; i < labels.length; i++) {
            final int cap = caps[i];
            Button button = Ui.buttonWithIcon(this,
                    labels[i] + (cap == audioCap ? "  \u2713" : ""),
                    IconButton.AUDIO);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            scrollBox(scroll).addView(button, dialogRowParams());
            if (cap == audioCap) {
                selected = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    audioCap = cap;
                    getSharedPreferences("music", MODE_PRIVATE).edit()
                            .putInt("audio_cap", cap).apply();
                    applyAudioQuality();
                    applyQualityMarker();
                    Ui.safeDismiss(dialog);
                    toast("Audio quality applied");
                }
            });
        }
        showDialog(dialog, selected);
    }

    private void openArtist() {
        if (needSong()) {
            return;
        }
        openArtistPage(current.channelId, current.channel,
                current.channelAvatarUrl);
    }

    private LinearLayout dialogBox(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 20, Ui.TEXT, true));
        return box;
    }

    private LinearLayout.LayoutParams dialogRowParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 8), 0, 0);
        return params;
    }

    /** Capped scroll area inside a dialog box; add rows to scrollBox. */
    private ScrollView dialogScroll(LinearLayout box) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(inner);
        int maxHeight = (int) (getResources().getDisplayMetrics()
                .heightPixels * 0.62f);
        box.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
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
        return scroll;
    }

    private LinearLayout scrollBox(ScrollView scroll) {
        return (LinearLayout) scroll.getChildAt(0);
    }

    private void showDialog(android.app.AlertDialog dialog) {
        showDialog(dialog, null);
    }

    private void showDialog(android.app.AlertDialog dialog, View focus) {
        Ui.safeShow(this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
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

    // ------------------------------------------------------------ notification

    private void fetchArtworkBitmap(final VideoItem item,
                                    final int generation) {
        if (item.id.equals(artworkForId) && artwork != null) {
            updateNotification(true);
            return;
        }
        artwork = null;
        artworkForId = item.id;
        ARTWORK_POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] bytes = Http.getBytes(
                            "https://i.ytimg.com/vi/" + item.id
                                    + "/hqdefault.jpg",
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                                    + "AppleWebKit/537.36 (KHTML, like Gecko) "
                                    + "Chrome/131.0.0.0 Safari/537.36");
                    BitmapFactory.Options options =
                            new BitmapFactory.Options();
                    options.inSampleSize = 2;
                    final Bitmap bitmap = BitmapFactory.decodeByteArray(
                            bytes, 0, bytes.length, options);
                    if (bitmap != null) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (generation == playGeneration) {
                                    artwork = bitmap;
                                    updateNotification(true);
                                }
                            }
                        });
                    }
                } catch (Exception ignored) {
                    // Notification simply has no artwork.
                }
            }
        });
    }

    private void updateNotification(boolean force) {
        if (tv || current == null || player == null
                || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && now - lastNotificationMs < 1000) {
            return;
        }
        lastNotificationMs = now;
        PlaybackService.update(this, current.id, current.title,
                current.channel, current.channelId,
                current.channelAvatarUrl, player.isPlaying(),
                Math.max(0, player.getCurrentPosition()),
                Math.max(0, player.getDuration()), artwork);
    }

    // ------------------------------------------- PlaybackService.Controller

    @Override
    public void playPausePressed() {
        togglePlayPause();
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
        cancelFadeAndPreload();
        if (player != null) {
            player.pause();
        }
        updatePlayButton();
        PlaybackService.stop(this);
    }

    // ------------------------------------------------------------------ keys

    /** Accumulate a TV seek target; commit once the key rests. */
    private void nudgeTvSeek(long deltaMs) {
        if (player == null || current == null) {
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
        seeking = true;
        seekBar.setProgress((int) Math.min(tvSeekTargetMs,
                seekBar.getMax()));
        positionText.setText(Ui.formatTime(tvSeekTargetMs));
        handler.removeCallbacks(tvSeekCommit);
        handler.postDelayed(tvSeekCommit, 700);
    }

    private void commitTvSeek() {
        if (tvSeekTargetMs < 0) {
            return;
        }
        long target = tvSeekTargetMs;
        tvSeekTargetMs = -1;
        seeking = false;
        if (player != null && current != null) {
            player.seekTo(target);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && lyricsScroll != null
                && getCurrentFocus() == lyricsScroll
                && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                        || event.getKeyCode()
                                == KeyEvent.KEYCODE_DPAD_DOWN)) {
            // Manual lyrics scroll: auto-scroll stands down a while.
            lyricsManualUntilMs = System.currentTimeMillis() + 8000;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && current != null) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    togglePlayPause();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    playNext();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    playPrevious();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    nudgeTvSeek(10000);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    nudgeTvSeek(-10000);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (tv && seekBar != null
                            && getCurrentFocus() == seekBar) {
                        nudgeTvSeek(-10000);
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (tv && seekBar != null
                            && getCurrentFocus() == seekBar) {
                        nudgeTvSeek(10000);
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    if (tvSeekTargetMs >= 0) {
                        handler.removeCallbacks(tvSeekCommit);
                        commitTvSeek();
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (!wide && playerPanel.getVisibility() == View.VISIBLE) {
            showPlayerPanel(false);
            return;
        }
        if (browseMode && browseStack.size() > 1) {
            // Back walks the browse stack (album -> artist -> home)
            // from the cached shelves, no refetch.
            browseStack.remove(browseStack.size() - 1);
            BrowseFrame frame = browseStack.get(browseStack.size() - 1);
            if (frame.page != null) {
                searchMode = false;
                if (list != null) {
                    list.setVisibility(View.GONE);
                }
                if (shelvesScroll != null) {
                    shelvesScroll.setVisibility(View.VISIBLE);
                }
                renderBrowsePage(frame);
            } else {
                loadBrowse(frame.browseId, frame.title, false);
            }
            return;
        }
        if (tv && searchMode) {
            // Back from search results returns to the browse
            // shelves instead of leaving Music.
            searchMode = false;
            if (searchField != null) {
                searchField.setText("");
            }
            int chip = selectedChip >= 0 && selectedChip < BROWSE_CHIPS
                    ? selectedChip : 0;
            selectChip(chip);
            if (list != null) {
                list.setVisibility(View.GONE);
            }
            if (shelvesScroll != null) {
                shelvesScroll.setVisibility(View.VISIBLE);
            }
            browseStack.clear();
            loadBrowse(CHIPS[chip][1], CHIPS[chip][0], false);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // The 250ms tick only serves the visible screen.
        handler.removeCallbacks(tick);
        MusicParity.stopKenBurns(artworkAnimator, artworkView);
        artworkAnimator = null;
        handler.removeCallbacks(backgroundFadeTick);
        if (player != null && player.isPlaying()
                && Settings.backgroundPlay(this)) {
            handler.post(backgroundFadeTick);
        }
        handler.removeCallbacks(tvSeekCommit);
        if (tvSeekTargetMs >= 0) {
            commitTvSeek();
        }
        if (!Settings.backgroundPlay(this) && player != null
                && player.isPlaying()) {
            player.pause();
            updatePlayButton();
            updateNotification(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(backgroundFadeTick);
        handler.removeCallbacks(tick);
        handler.post(tick);
        if (player != null) {
            player.setPlaybackSpeed(Settings.playbackSpeed(this));
        }
        applyLyricsVisibility();
        updatePlayButton();
    }

    /**
     * Rotation: rebuild the layout for the new shape (wide two-pane
     * vs phone single-pane) around the same player, queue, results
     * and lyrics - playback never restarts.
     */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean newWide = tv || newConfig.screenWidthDp >= 840;
        if (newWide == wide
                && newConfig.orientation == lastOrientation) {
            return;
        }
        wide = newWide;
        lastOrientation = newConfig.orientation;
        // Artwork view is about to be replaced; its animator dies
        // with it and refreshArtworkAnimation restarts on the new one.
        MusicParity.stopKenBurns(artworkAnimator, artworkView);
        artworkAnimator = null;
        boolean playerShowing = !wide && playerPanel != null
                && playerPanel.getVisibility() == View.VISIBLE;
        View root = buildLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        if (searchField != null) {
            searchField.setText(searchMode && currentQuery != null
                    ? currentQuery : "");
        }
        refreshChips();
        if (browseMode && browsePage != null
                && !browseStack.isEmpty()) {
            buildParityShelves(browsePage,
                    browseStack.get(browseStack.size() - 1).title);
        } else if (adapter.getCount() > 0) {
            java.util.List<VideoItem> all =
                    new java.util.ArrayList<VideoItem>();
            for (int i = 0; i < adapter.getCount(); i++) {
                all.add(adapter.getItem(i));
            }
            buildShelves(all);
        }
        if (list != null) {
            list.setVisibility(searchMode ? View.VISIBLE : View.GONE);
            if (queueIndex >= 0) {
                list.setSelection(queueIndex);
            }
        }
        if (shelvesScroll != null) {
            shelvesScroll.setVisibility(searchMode ? View.GONE
                    : View.VISIBLE);
        }
        if (current != null) {
            songTitle.setText(current.title);
            songChannel.setText(current.channel);
            nowPlayingText.setText(current.title);
            ThumbLoader.get(this).load(artworkView, current.thumbUrl(),
                    Ui.dp(this, 720));
            if (player != null && player.getDuration() > 0) {
                seekBar.setMax((int) Math.min(player.getDuration(),
                        Integer.MAX_VALUE));
            }
            if (lyrics != null) {
                lyricIndex = -2;
                showLyrics();
            } else {
                setLyricsStatus("Lyrics appear here while a song plays.");
            }
            if (!wide && nowPlayingBar != null) {
                nowPlayingBar.setVisibility(playerShowing
                        ? View.GONE : View.VISIBLE);
            }
        }
        applyShuffleRepeatButtons();
        applyQualityMarker();
        refreshRateButtons();
        applyLyricsVisibility();
        updatePlayButton();
        updateProgress();
        if (playerShowing) {
            showPlayerPanel(true);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (current != null) {
            PlaybackService.controller = this;
            updateNotification(true);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        MusicParity.cancelRecognition();
        MusicParity.stopKenBurns(artworkAnimator, artworkView);
        artworkAnimator = null;
        if (fadePlayer != null) {
            try {
                fadePlayer.release();
            } catch (Exception ignored) {
            }
            fadePlayer = null;
            fadeSelector = null;
        }
        if (equalizer != null) {
            equalizer.release();
            equalizer = null;
        }
        if (instance == this) {
            instance = null;
        }
        if (PlaybackService.controller == this) {
            PlaybackService.controller = null;
            PlaybackService.stop(this);
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
