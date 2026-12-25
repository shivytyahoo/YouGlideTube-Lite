package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.History;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.AvatarView;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;
import io.github.shivytyahoo.youglidetube.lite.ui.VideoGridAdapter;

/**
 * Home, search and history in one light activity.
 *
 * TV gets a left rail (logo, Home, Search, History pinned inside the
 * overscan-safe area, version at the bottom) beside a card grid; the
 * phone gets a top bar with an inline search field. D-pad focus is a
 * thick white ring on cards and a filled accent pill on rail items.
 */
public final class MainActivity extends Activity
        implements PlaybackService.Controller {

    private static final int MODE_HOME = 0;
    private static final int MODE_SEARCH = 1;
    private static final int MODE_HISTORY = 2;
    private static final int MODE_SUBS = 3;
    private static final int MODE_NOTIF = 4;
    private static final int REQUEST_WEB_LOGIN = 7;
    private static final int REQUEST_DIAGNOSTICS_SAVE = 8;
    private static final int MAX_ITEMS = 480;

    private boolean tv;
    private int mode = MODE_HOME;
    private final io.github.shivytyahoo.youglidetube.lite.core.SearchApi.Filter
            searchFilter = new io.github.shivytyahoo.youglidetube.lite.core
            .SearchApi.Filter();
    private String query = "";
    private String continuation;
    private boolean loading;
    private boolean loadingMore;
    // Bumped by every fresh load; stale callbacks from an older
    // load must not hide the spinner (or overwrite the feed)
    // while the newer load is still running.
    private int loadSeq;
    private String pendingDiagnostics;

    private GridView grid;
    private VideoGridAdapter adapter;
    private ProgressBar spinner;
    private LinearLayout messageBox;
    private TextView messageText;
    private Button retryButton;
    private final java.util.List<View> railButtons =
            new java.util.ArrayList<View>();
    private TextView headerTitle;
    private Button homeButton;
    private View searchButton;
    private Button historyButton;
    private Button subscriptionsButton;
    private View accountButton;
    private View aboutButton;
    private Button notificationsButton;
    private TextView notifBadge;
    private TextView filterBadge;
    private IconButton filtersButton;
    private LinearLayout modeBar;
    private LinearLayout suggestBox;
    private android.widget.ListView notifList;
    private android.widget.BaseAdapter notifAdapter;
    private final java.util.List<io.github.shivytyahoo.youglidetube.lite
            .core.AccountExtras.Notice> notices =
            new java.util.ArrayList<io.github.shivytyahoo.youglidetube.lite
                    .core.AccountExtras.Notice>();
    private int notifGen;
    private int suggestSeq;
    private Runnable retryAction;
    private String selectedTopic = "All";
    private final java.util.List<Button> topicChipButtons =
            new java.util.ArrayList<Button>();
    private final java.util.List<IconButton> bottomNavButtons =
            new java.util.ArrayList<IconButton>();
    private int subsColumns;
    private boolean subsCollapsed;
    private String historyClearToken = "";
    // Back-to-Home cache: feed + scroll, restored instead of refetching.
    private java.util.List<VideoItem> cachedHomeItems;
    private String cachedHomeContinuation;
    private int cachedHomeScroll;
    private int cachedHomeScrollTop;
    private LinearLayout searchRowView;
    private LinearLayout subsStrip;
    // Home topic chips: visible on Home (and while browsing a topic
    // picked from them) only — never on Subscriptions/Search/History.
    private View topicChips;
    private boolean topicBrowsing;
    private AvatarView accountAvatar;
    private IconButton accountIcon;
    private Auth auth;
    // Miniplayer dock (phone): same shared player, above bottom nav.
    private LinearLayout phoneRoot;
    private LinearLayout miniPlayer;
    private TextureView miniSurface;
    private FrameLayout miniVideo;
    private ImageView miniPoster;
    private String miniPosterVideoId;
    private Object miniListenerPlayer;
    private TextView miniTitle;
    private TextView miniChannel;
    private IconButton miniPlayPause;
    private View miniProgressFill;
    private boolean miniInternalNav;
    private boolean miniPipApplied;
    private boolean miniSurfaceAttached;
    private final android.os.Handler miniHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable miniTick = new Runnable() {
        @Override
        public void run() {
            refreshMiniPlayer();
            if (PlaybackService.miniActive) {
                miniHandler.postDelayed(this, 500);
            }
        }
    };
    private EditText searchField;
    private View focusInvoker;
    private int loadMoreRetries;
    private View exploreButton;
    private boolean exploreBrowsing;
    private String searchDraft = "";
    private java.util.List<VideoItem> lastSubsVideos =
            new java.util.ArrayList<VideoItem>();
    private EditText searchDialogField;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        tv = Ui.isTv(this);
        auth = Auth.get(this);
        InnerTube.setAuth(auth);
        adapter = new VideoGridAdapter(this, tv);
        adapter.setChannelListener(new VideoGridAdapter.ChannelListener() {
            @Override
            public void onChannel(VideoItem item) {
                openChannel(item);
            }
        });
        View rootView = tv ? buildTvLayout() : buildPhoneLayout();
        setContentView(rootView);
        Ui.applySystemBarInsets(rootView);
        refreshAccountButton();
        if (auth.signedIn() && (auth.accountName() == null
                || auth.avatarUrl() == null)) {
            InnerTube.fetchIdentity(new InnerTube.Callback<String>() {
                @Override
                public void onResult(String name) {
                    if (isFinishing() || isDestroyed()) { return; }
                    refreshAccountButton();
                }

                @Override
                public void onError(String message) {
                }
            });
        }
        loadHome();
        if (tv) {
            grid.requestFocus();
        }
        handleIncomingIntent(getIntent());
        try {
            io.github.shivytyahoo.youglidetube.lite.core.NotificationsCheck
                    .checkOnLaunch(this);
        } catch (Exception ignored) {
        }
        try {
            io.github.shivytyahoo.youglidetube.lite.core.AutoDownloads
                    .schedule(this);
            io.github.shivytyahoo.youglidetube.lite.core.AutoDownloads
                    .checkOnLaunch(this);
        } catch (Exception ignored) {
        }
        if ("subscriptions".equals(getIntent().getStringExtra("open"))
                && auth.signedIn()) {
            loadSubscriptions();
        }
        if (getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getBoolean("offer_recovery", false)) {
            getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                    .putBoolean("offer_recovery", false).apply();
            startActivity(ExtrasActivity.intent(this,
                    ExtrasActivity.MODE_RECOVERY));
        } else if (!io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                .onboardingDone(this)) {
            startActivity(ExtrasActivity.intent(this,
                    ExtrasActivity.MODE_ONBOARDING));
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!tv) {
            refreshMiniPlayer();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        miniInternalNav = false;
        Diagnostics.log("Main resume: miniActive="
                + PlaybackService.miniActive + " player="
                + (PlaybackService.player != null));
        if (spinner != null && !loading) {
            spinner.setVisibility(View.GONE);
        }
        refreshNotifBadge();
        applyGridColumns();
        if (!tv) {
            if (miniPipApplied && !isInPictureInPictureMode()) {
                restoreMiniPipUi();
            }
            refreshMiniPlayer();
            miniHandler.removeCallbacks(miniTick);
            miniHandler.post(miniTick);
        }
    }

    @Override
    protected void onPause() {
        io.github.shivytyahoo.youglidetube.lite.core.FeedPreview.stop();
        miniHandler.removeCallbacks(miniTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) {
            io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                    .markCleanExit(this);
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    /** Opens shared/opened YouTube links straight in the watch page. */
    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String text = null;
        if (Intent.ACTION_VIEW.equals(intent.getAction())
                && intent.getData() != null) {
            text = intent.getData().toString();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            text = intent.getStringExtra(Intent.EXTRA_TEXT);
        }
        if (text == null) {
            return;
        }
        String videoId = extractVideoId(text);
        if (videoId != null) {
            Intent watch = new Intent(this, WatchActivity.class);
            watch.putExtra(WatchActivity.EXTRA_ID, videoId);
            watch.putExtra(WatchActivity.EXTRA_TITLE, "");
            watch.putExtra(WatchActivity.EXTRA_CHANNEL, "");
            startActivity(watch);
            return;
        }
        String handle = extractHandle(text);
        if (handle != null) {
            resolveHandle(handle);
            return;
        }
        String channelId = extractChannelId(text);
        if (channelId != null) {
            Intent channel = new Intent(this, ChannelActivity.class);
            channel.putExtra(ChannelActivity.EXTRA_CHANNEL_ID, channelId);
            channel.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, "");
            startActivity(channel);
        }
    }

    static String extractVideoId(String text) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?:youtube\\.com/(?:watch\\?[^\\s]*v=|shorts/|live/|embed/)|youtu\\.be/)"
                        + "([A-Za-z0-9_-]{11})").matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    static String extractHandle(String text) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "youtube\\.com/(@[A-Za-z0-9._-]+|(?:c|user)/[A-Za-z0-9._-]+)")
                .matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** @handle / custom-URL deep link: resolve via channel search. */
    private void resolveHandle(final String handle) {
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi.Filter filter =
                new io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.Filter();
        filter.type = io.github.shivytyahoo.youglidetube.lite.core
                .SearchApi.TYPE_CHANNEL;
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi.search(
                handle, filter, null,
                new InnerTube.Callback<io.github.shivytyahoo.youglidetube
                        .lite.core.SearchApi.Result>() {
                    @Override
                    public void onResult(io.github.shivytyahoo.youglidetube
                                                 .lite.core.SearchApi.Result
                                                 result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        io.github.shivytyahoo.youglidetube.lite.core
                                .SearchApi.ChannelResult pick = null;
                        for (io.github.shivytyahoo.youglidetube.lite.core
                                .SearchApi.ChannelResult channel
                                : result.channels) {
                            if (handle.equalsIgnoreCase(channel.handle)) {
                                pick = channel;
                                break;
                            }
                            if (pick == null) {
                                pick = channel;
                            }
                        }
                        if (pick == null || pick.id.isEmpty()) {
                            toast("Could not find channel " + handle);
                            return;
                        }
                        Intent intent = new Intent(MainActivity.this,
                                ChannelActivity.class);
                        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID,
                                pick.id);
                        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME,
                                pick.name);
                        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                                pick.avatarUrl);
                        startActivity(intent);
                    }

                    @Override
                    public void onError(String message) {
                        toast("Could not find channel " + handle);
                    }
                });
    }

    static String extractChannelId(String text) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "youtube\\.com/channel/(UC[A-Za-z0-9_-]{20,})").matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    // ---------------------------------------------------------------- layout

    private View buildTvLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackground(Ui.dialogBackground(this));
        // Overscan-safe TV margins: 40dp sides, 28dp top/bottom.
        rail.setPadding(Ui.dp(this, 40), Ui.dp(this, 28),
                Ui.dp(this, 16), Ui.dp(this, 28));
        root.addView(rail, new LinearLayout.LayoutParams(
                Ui.dp(this, 232), ViewGroup.LayoutParams.MATCH_PARENT));

        TextView logo = Ui.text(this, "YouGlideTube", 20, Ui.TEXT, true);
        rail.addView(logo);
        TextView lite = Ui.text(this, "LITE", 13, Ui.ACCENT, true);
        LinearLayout.LayoutParams liteParams = wrap();
        liteParams.setMargins(0, Ui.dp(this, 2), 0, Ui.dp(this, 28));
        rail.addView(lite, liteParams);

        homeButton = railButton("Home");
        searchButton = railButton("Search");
        subscriptionsButton = railButton("Subscriptions");
        notificationsButton = railButton("Notifications");
        historyButton = railButton("History");
        accountButton = railButton("Sign in");
        aboutButton = railButton("About");
        // Middle section scrolls when the rail is taller than a short TV
        // viewport; logo and version stay pinned inside the safe area.
        ScrollView railScroll = new ScrollView(this);
        railScroll.setFocusable(false);
        railScroll.setVerticalScrollBarEnabled(false);
        railScroll.setFocusable(false);
        railScroll.setFocusableInTouchMode(false);
        LinearLayout railItems = new LinearLayout(this);
        railItems.setOrientation(LinearLayout.VERTICAL);
        // Focus-ring room so the ring never clips at the rail edge.
        railItems.setPadding(Ui.dp(this, 4), Ui.dp(this, 4),
                Ui.dp(this, 4), Ui.dp(this, 4));
        railItems.setClipToPadding(false);
        railButtons.add(homeButton);
        railButtons.add(searchButton);
        railButtons.add(subscriptionsButton);
        railButtons.add(notificationsButton);
        railButtons.add(historyButton);
        railButtons.add(accountButton);
        railButtons.add(aboutButton);
        railItems.addView(homeButton);
        railItems.addView(searchButton);
        railItems.addView(navButton("Shorts", "ShortsActivity"));
        exploreButton = navButton("Explore", null);
        railItems.addView(exploreButton);
        railItems.addView(subscriptionsButton);
        railItems.addView(notificationsButton);
        railItems.addView(navButton("Library", "LibraryActivity"));
        railItems.addView(navButton("Music", "MusicActivity"));
        railItems.addView(historyButton);
        railItems.addView(navButton("Downloads", "DownloadsActivity"));
        railItems.addView(navButton("Local media", "LocalMediaActivity"));
        railItems.addView(navButton("Explore+", "ExploreActivity"));
        railItems.addView(navButton("Account+", "ExtrasActivity"));
        railItems.addView(navButton("Settings", "SettingsActivity"));
        railItems.addView(accountButton);
        railItems.addView(aboutButton);
        railScroll.addView(railItems);
        rail.addView(railScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        String railVersion = "";
        try {
            railVersion = "v" + getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        TextView version = Ui.text(this, railVersion, 12,
                Ui.TEXT_SECONDARY, false);
        rail.addView(version);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 16), Ui.dp(this, 28),
                Ui.dp(this, 40), Ui.dp(this, 28));
        root.addView(content, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        headerTitle = Ui.text(this, "Home", 24, Ui.TEXT, true);
        LinearLayout.LayoutParams headerParams = wrap();
        headerParams.setMargins(Ui.dp(this, 6), 0, 0, Ui.dp(this, 12));
        content.addView(headerTitle, headerParams);
        content.addView(buildTopicChips());
        subsStrip = new LinearLayout(this);
        subsStrip.setOrientation(LinearLayout.VERTICAL);
        subsStrip.setVisibility(View.GONE);
        content.addView(subsStrip);
        content.addView(buildModeBar());
        content.addView(buildGridArea(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        wireRail();
        return root;
    }

    /**
     * Top-bar icon action: 40dp target, 22dp glyph, flat — no oversized
     * tonal circle (the old pill Button rendered as a big disc).
     */
    private IconButton iconOnlyButton(int icon, String description) {
        IconButton button = new IconButton(this, icon, description);
        button.setFlat(true);
        button.setTint(Ui.TEXT);
        button.setGlyphFraction(0.55f);
        return button;
    }

    private LinearLayout.LayoutParams topIconParams(boolean first) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, 36), Ui.dp(this, 36));
        params.setMargins(first ? 0 : Ui.dp(this, 1), 0, 0, 0);
        return params;
    }

    private View buildPhoneLayout() {
        LinearLayout root = new LinearLayout(this);
        phoneRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // Reference top bar: logo + wordmark left; plain Search,
        // Notifications (badge), Settings, account avatar right.
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                Ui.dp(this, 6), Ui.dp(this, 4));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        logo.setContentDescription("YouGlideTube Lite");
        Ui.clipRounded(logo, 8);
        topBar.addView(logo, new LinearLayout.LayoutParams(
                Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView wordmark = Ui.text(this, "YouGlideTube", 16, Ui.TEXT, true);
        wordmark.setSingleLine(true);
        wordmark.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // Wordmark wraps its text so the Lite tag sits immediately
        // beside it (no gap); a max width keeps narrow screens from
        // pushing the right icon group off-screen.
        wordmark.setMaxWidth(Ui.dp(this, 150));
        LinearLayout.LayoutParams wordParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        wordParams.setMargins(Ui.dp(this, 6), 0, 0, 0);
        topBar.addView(wordmark, wordParams);
        TextView liteTag = Ui.text(this, "Lite", 10, Ui.ACCENT, true);
        liteTag.setBackground(Ui.rounded(this, 0x26FF0033, 999));
        liteTag.setPadding(Ui.dp(this, 5), Ui.dp(this, 2),
                Ui.dp(this, 5), Ui.dp(this, 2));
        LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tagParams.setMargins(Ui.dp(this, 4), 0, 0, 0);
        tagParams.gravity = Gravity.TOP;
        topBar.addView(liteTag, tagParams);
        // Flexible spacer after the tag keeps icons right-aligned.
        View topSpacer = new View(this);
        topBar.addView(topSpacer, new LinearLayout.LayoutParams(
                0, 1, 1f));
        IconButton searchToggle = iconOnlyButton(IconButton.SEARCH, "Search");
        searchToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (searchRowView != null) {
                    boolean show = searchRowView.getVisibility()
                            != View.VISIBLE;
                    searchRowView.setVisibility(
                            show ? View.VISIBLE : View.GONE);
                    if (show && searchField != null) {
                        searchField.requestFocus();
                    }
                }
            }
        });
        topBar.addView(searchToggle, topIconParams(true));
        FrameLayout bellSlot = new FrameLayout(this);
        IconButton notificationsButton = iconOnlyButton(
                IconButton.BELL, "Notifications");
        notificationsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadNotifications();
            }
        });
        bellSlot.addView(notificationsButton, new FrameLayout.LayoutParams(
                Ui.dp(this, 38), Ui.dp(this, 38)));
        notifBadge = Ui.text(this, "", 10, Color.WHITE, true);
        notifBadge.setGravity(Gravity.CENTER);
        notifBadge.setBackground(Ui.rounded(this, Ui.ACCENT, 999));
        notifBadge.setPadding(Ui.dp(this, 5), Ui.dp(this, 1),
                Ui.dp(this, 5), Ui.dp(this, 1));
        notifBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.gravity = Gravity.TOP | Gravity.END;
        bellSlot.addView(notifBadge, badgeParams);
        topBar.addView(bellSlot, topIconParams(false));
        IconButton settingsButton = iconOnlyButton(
                IconButton.SETTINGS, "Settings");
        settingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openScreen("SettingsActivity");
            }
        });
        topBar.addView(settingsButton, topIconParams(false));
        IconButton overflowButton = iconOnlyButton(
                IconButton.MORE_VERTICAL, "More");
        overflowButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showOverflowDialog();
            }
        });
        topBar.addView(overflowButton, topIconParams(false));
        // Account: real profile photo (32dp circle) when signed in,
        // person glyph when guest — same 40dp slot either way.
        FrameLayout accountSlot = new FrameLayout(this);
        accountIcon = iconOnlyButton(IconButton.ACCOUNT, "Sign in");
        accountSlot.addView(accountIcon, new FrameLayout.LayoutParams(
                Ui.dp(this, 38), Ui.dp(this, 38)));
        accountAvatar = new AvatarView(this);
        accountAvatar.setContentDescription("Account");
        accountAvatar.setVisibility(View.GONE);
        FrameLayout.LayoutParams avatarParams = new FrameLayout.LayoutParams(
                Ui.dp(this, 32), Ui.dp(this, 32));
        avatarParams.gravity = Gravity.CENTER;
        accountSlot.addView(accountAvatar, avatarParams);
        accountButton = accountSlot;
        accountSlot.setFocusable(true);
        accountSlot.setClickable(true);
        topBar.addView(accountSlot, topIconParams(false));
        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));

        // Hidden state buttons: bottom nav / overflow drive these
        // actions now; the duplicated pill row is gone.
        homeButton = new Button(this);
        subscriptionsButton = new Button(this);
        historyButton = new Button(this);

        // Slim search pill (40dp) with icon-only actions.
        LinearLayout searchRow = new LinearLayout(this);
        searchRowView = searchRow;
        searchRow.setVisibility(View.GONE);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(Ui.dp(this, 16), Ui.dp(this, 2),
                Ui.dp(this, 12), Ui.dp(this, 6));
        searchField = new EditText(this);
        searchField.setHint("Search videos");
        searchField.setHintTextColor(Ui.TEXT_SECONDARY);
        searchField.setTextColor(Ui.TEXT);
        searchField.setTextSize(14);
        searchField.setSingleLine(true);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchField.setBackground(Ui.focusableBackground(this,
                Ui.SURFACE, 20));
        searchField.setPadding(Ui.dp(this, 14), Ui.dp(this, 6),
                Ui.dp(this, 14), Ui.dp(this, 6));
        searchRow.addView(searchField, new LinearLayout.LayoutParams(
                0, Ui.dp(this, 40), 1f));
        searchButton = iconOnlyButton(IconButton.SEARCH, "Search");
        LinearLayout.LayoutParams searchParams =
                new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        searchParams.setMargins(Ui.dp(this, 4), 0, 0, 0);
        searchRow.addView(searchButton, searchParams);
        IconButton clearSearch = iconOnlyButton(IconButton.CLOSE,
                "Clear search");
        LinearLayout.LayoutParams clearParams =
                new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        clearParams.setMargins(Ui.dp(this, 4), 0, 0, 0);
        searchRow.addView(clearSearch, clearParams);
        clearSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchField.setText("");
                showSuggestions("");
                searchField.requestFocus();
            }
        });
        FrameLayout filterSlot = new FrameLayout(this);
        filtersButton = iconOnlyButton(IconButton.FILTER, "Filters");
        filterSlot.addView(filtersButton, new FrameLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40)));
        filterBadge = Ui.text(this, "", 10, Color.WHITE, true);
        filterBadge.setGravity(Gravity.CENTER);
        filterBadge.setBackground(Ui.rounded(this, Ui.ACCENT, 999));
        filterBadge.setPadding(Ui.dp(this, 5), Ui.dp(this, 1),
                Ui.dp(this, 5), Ui.dp(this, 1));
        filterBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams filterBadgeParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        filterBadgeParams.gravity = Gravity.TOP | Gravity.END;
        filterSlot.addView(filterBadge, filterBadgeParams);
        LinearLayout.LayoutParams filtersParams =
                new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        filtersParams.setMargins(Ui.dp(this, 4), 0, 0, 0);
        searchRow.addView(filterSlot, filtersParams);
        filtersButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSearchFilters();
            }
        });
        root.addView(searchRow);
        suggestBox = new LinearLayout(this);
        suggestBox.setOrientation(LinearLayout.VERTICAL);
        suggestBox.setVisibility(View.GONE);
        suggestBox.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16),
                Ui.dp(this, 6));
        root.addView(suggestBox);
        searchField.addTextChangedListener(
                new android.text.TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence text,
                                                  int start, int count,
                                                  int after) {
                    }

                    @Override
                    public void onTextChanged(CharSequence text, int start,
                                              int before, int count) {
                        showSuggestions(text == null ? ""
                                : text.toString().trim());
                    }

                    @Override
                    public void afterTextChanged(
                            android.text.Editable text) {
                    }
                });

        headerTitle = Ui.text(this, "Home", 17, Ui.TEXT, true);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerTitle.setPadding(Ui.dp(this, 16), Ui.dp(this, 4),
                Ui.dp(this, 16), Ui.dp(this, 4));
        headerTitle.setVisibility(View.GONE);
        root.addView(headerTitle);
        subsStrip = new LinearLayout(this);
        subsStrip.setOrientation(LinearLayout.VERTICAL);
        subsStrip.setVisibility(View.GONE);
        root.addView(subsStrip);
        root.addView(buildTopicChips());
        root.addView(buildModeBar());

        root.addView(buildGridArea(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(buildMiniPlayer());
        root.addView(buildBottomNav());
        wireRail();
        return root;
    }

    /** Overflow: everything that used to crowd the top as text pills. */
    private void showOverflowDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "More", 20, Ui.TEXT, true));
        ScrollView overflowScroll = new ScrollView(this);
        overflowScroll.setFocusable(false);
        overflowScroll.setFocusableInTouchMode(false);
        overflowScroll.addView(box);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this)
                        .setView(overflowScroll).create();
        boolean previewsOn = io.github.shivytyahoo.youglidetube.lite
                .core.FeedPreview.enabled(this);
        String[][] entries = {
                {"Notifications", "Notifications"},
                {"History", "History"}, {"Explore", "Explore"},
                {"Downloads", "DownloadsActivity"},
                {"Local media", "LocalMediaActivity"},
                {"Explore+", "ExploreActivity"},
                {previewsOn ? "Feed previews: On" : "Feed previews: Off",
                        "FeedPreviews"},
                {"SponsorBlock", "SponsorBlock"},
                {"Cast remote", "CastRemote"},
                {"Account", "Account"},
                {"Settings", "SettingsActivity"}, {"About", "About"}};
        for (final String[] entry : entries) {
            Button button = Ui.buttonWithIcon(this, entry[0],
                    iconForLabel(entry[0]));
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    if ("Notifications".equals(entry[1])) {
                        loadNotifications();
                    } else if ("Account".equals(entry[1])) {
                        showSignInDialog();
                    } else if ("History".equals(entry[1])) {
                        loadHistory();
                    } else if ("Explore".equals(entry[1])) {
                        exploreBrowsing = true;
                        loadTopic("Trending", "trending videos today");
                    } else if ("About".equals(entry[1])) {
                        showAboutDialog();
                    } else if ("FeedPreviews".equals(entry[1])) {
                        boolean on = !io.github.shivytyahoo.youglidetube
                                .lite.core.FeedPreview.enabled(
                                        MainActivity.this);
                        io.github.shivytyahoo.youglidetube.lite.core
                                .FeedPreview.setEnabled(
                                        MainActivity.this, on);
                        toast(on ? "Feed previews on (muted)"
                                : "Feed previews off");
                    } else if ("SponsorBlock".equals(entry[1])) {
                        showSponsorBlockDialog();
                    } else if ("CastRemote".equals(entry[1])) {
                        showCastRemoteDialog();
                    } else {
                        openScreen(entry[1]);
                    }
                }
            });
            box.addView(button, params);
        }
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
    }

    /** Per-mode action strip: history clear, notifications, mixed results. */
    private LinearLayout buildModeBar() {
        modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.VERTICAL);
        modeBar.setVisibility(View.GONE);
        modeBar.setPadding(Ui.dp(this, tv ? 6 : 16), Ui.dp(this, 2),
                Ui.dp(this, tv ? 6 : 16), Ui.dp(this, 6));
        return modeBar;
    }

    private void refreshModeBar() {
        if (modeBar == null) {
            return;
        }
        if (mode == MODE_HISTORY || mode == MODE_NOTIF) {
            modeBar.removeAllViews();
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            if (mode == MODE_HISTORY) {
                Button clear = Ui.buttonWithIcon(this, "Clear history",
                        IconButton.CLOSE);
                clear.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmClearHistory();
                    }
                });
                row.addView(clear);
            } else {
                Button clearAll = Ui.buttonWithIcon(this, "Clear all",
                        IconButton.CLOSE);
                clearAll.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmClearNotifications();
                    }
                });
                row.addView(clearAll);
                Button refresh = Ui.buttonWithIcon(this, "Refresh",
                        IconButton.LOOP);
                LinearLayout.LayoutParams refreshParams = wrap();
                refreshParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
                refresh.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        loadNotifications();
                    }
                });
                row.addView(refresh, refreshParams);
            }
            modeBar.addView(row);
            modeBar.setVisibility(View.VISIBLE);
        } else if (mode != MODE_SEARCH) {
            modeBar.removeAllViews();
            modeBar.setVisibility(View.GONE);
        }
        // Search mode keeps its mixed-results shelf until the mode changes.
    }

    /**
     * Phone bottom navigation: icon + tiny label under, selected pill.
     * Five equal cells: at 320dp each cell is 64dp wide, the longest
     * label ("Subscriptions", 11sp) fits — labels are
     * never truncated. Height 60dp + insets handled by the root.
     */
    private View buildBottomNav() {
        // Reference floating pill: dark capsule, hairline border,
        // side margins, icon-only; selected = filled accent circle.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable capsule =
                new android.graphics.drawable.GradientDrawable();
        capsule.setColor(0xF21C1C1E);
        capsule.setCornerRadius(Ui.dp(this, 999));
        capsule.setStroke(Ui.dp(this, 1), 0x33FFFFFF);
        bar.setBackground(capsule);
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 6),
                Ui.dp(this, 8), Ui.dp(this, 6));
        bottomNavButtons.clear();
        java.util.Map<String, String[]> byId =
                new java.util.HashMap<String, String[]>();
        byId.put("home", new String[]{"Home", null});
        byId.put("shorts", new String[]{"Shorts", "ShortsActivity"});
        byId.put("music", new String[]{"Music", "MusicActivity"});
        byId.put("library", new String[]{"Library", "LibraryActivity"});
        byId.put("subs", new String[]{"Subs", "Subscriptions"});
        java.util.Map<String, Integer> iconById =
                new java.util.HashMap<String, Integer>();
        iconById.put("home", IconButton.HOME);
        iconById.put("shorts", IconButton.SHORTS);
        iconById.put("music", IconButton.MUSIC);
        iconById.put("library", IconButton.LIBRARY);
        iconById.put("subs", IconButton.SUBSCRIPTIONS);
        String[] order =
                io.github.shivytyahoo.youglidetube.lite.core.Settings
                        .navOrder(this);
        String[][] items = new String[order.length][];
        int[] icons = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            items[i] = byId.get(order[i]);
            icons[i] = iconById.get(order[i]);
        }
        for (int i = 0; i < items.length; i++) {
            final String[] item = items[i];
            IconButton button = new IconButton(this, icons[i], item[0]);
            button.setNavItem(true);
            button.setTint(Ui.TEXT);
            button.setContentDescription(item[1] == null
                    ? item[0] : item[1].replace("Activity", ""));
            button.setFlat(true);
            button.setGlyphFraction(0.52f);
            button.setSelectedState(item[1] == null);
            button.setTag(item[0]);
            bottomNavButtons.add(button);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (item[1] == null) {
                        loadHome();
                    } else if ("Subscriptions".equals(item[1])) {
                        if (auth.signedIn()) {
                            loadSubscriptions();
                        } else {
                            showSignInDialog();
                        }
                    } else {
                        openScreen(item[1]);
                    }
                }
            });
            bar.addView(button, new LinearLayout.LayoutParams(
                    0, Ui.dp(this, 48), 1f));
        }
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setPadding(Ui.dp(this, 20), Ui.dp(this, 4),
                Ui.dp(this, 20), Ui.dp(this, 12));
        holder.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return holder;
    }

    /** Badge = local unread only (local read/dismiss state + local inbox). */
    private long lastNotifBadgeFetchMs;

    private void refreshNotifBadge() {
        // Every resume used to refetch the whole inbox just for
        // the badge number. One fetch a minute is plenty.
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastNotifBadgeFetchMs < 60_000L) {
            return;
        }
        lastNotifBadgeFetchMs = nowMs;
        if (!auth.signedIn()) {
            if (notifBadge != null) {
                notifBadge.setVisibility(View.GONE);
            }
            if (notificationsButton != null) {
                notificationsButton.setText("Notifications");
            }
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchNotifications(this, null,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .NoticePage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.AccountExtras
                                                         .NoticePage page) {
                                if (isFinishing() || isDestroyed()) { return; }
                                int unread = 0;
                                for (io.github.shivytyahoo.youglidetube
                                        .lite.core.AccountExtras.Notice n
                                        : page.notices) {
                                    if (!n.read) {
                                        unread++;
                                    }
                                }
                                unread += io.github.shivytyahoo
                                        .youglidetube.lite.core
                                        .NotificationsCheck
                                        .unreadCount(MainActivity.this);
                                applyNotifBadge(unread);
                            }

                            @Override
                            public void onError(String message) {
                                applyNotifBadge(io.github.shivytyahoo
                                        .youglidetube.lite.core
                                        .NotificationsCheck
                                        .unreadCount(MainActivity.this));
                            }
                        });
    }

    private void applyNotifBadge(int unread) {
        if (notifBadge != null) {
            notifBadge.setText(unread > 9 ? "9+" : String.valueOf(unread));
            notifBadge.setVisibility(unread > 0 && auth.signedIn()
                    ? View.VISIBLE : View.GONE);
        }
        if (notificationsButton != null) {
            notificationsButton.setText(unread > 0 && auth.signedIn()
                    ? "Notifications (" + (unread > 99 ? "99+" : unread) + ")"
                    : "Notifications");
        }
    }

    /** Recompute badge from the open inbox after read/dismiss. */
    private void refreshBadgeFromInbox() {
        int unread = 0;
        for (io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .Notice notice : notices) {
            if (!notice.read) {
                unread++;
            }
        }
        applyNotifBadge(unread);
    }

    private Button navButton(String label, final String activityName) {
        Button button = railButton(label);
        railButtons.add(button);
        button.setBackground(Ui.railBackground(this, false));
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openScreen(activityName);
            }
        });
        return button;
    }

    private void openScreen(String activityName) {
        miniInternalNav = true;
        if (activityName == null) {
            exploreBrowsing = true;
            loadTopic("Trending", "trending videos today");
            return;
        }
        try {
            Intent intent = new Intent();
            intent.setClassName(this,
                    "io.github.shivytyahoo.youglidetube.lite." + activityName);
            startActivity(intent);
        } catch (Exception e) {
            Ui.safeToast(MainActivity.this, "This screen is not available yet", android.widget.Toast.LENGTH_SHORT);
        }
    }

    /** Home topic chips (Music/News/Sports/...), concept from main. */
    private View buildTopicChips() {
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(Ui.dp(this, tv ? 6 : 16), Ui.dp(this, 2),
                Ui.dp(this, 12), Ui.dp(this, 8));
        final String[][] topics = {
                {"All", null}, {"Music", "music videos"},
                {"News", "news today"}, {"Sports", "sports highlights"},
                {"Gaming", "gaming videos"}, {"Learning", "learn something new"},
                {"Fashion", "fashion and beauty"}, {"Live", "live stream"},
                {"Comedy", "comedy videos"}, {"Movies", "movie trailers"}};
        topicChipButtons.clear();
        for (final String[] topic : topics) {
            Button chip = Ui.button(this, topic[0]);
            chip.setTag(topic[0]);
            topicChipButtons.add(chip);
            chip.setTextSize(13);
            chip.setMinHeight(Ui.dp(this, 32));
            chip.setMinimumHeight(Ui.dp(this, 32));
            chip.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                    Ui.dp(this, 12), Ui.dp(this, 4));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    exploreBrowsing = false;
                    if (topic[1] == null) {
                        loadHome();
                    } else {
                        loadTopic(topic[0], topic[1]);
                    }
                }
            });
            LinearLayout.LayoutParams chipParams = wrap();
            chipParams.setMargins(0, 0, Ui.dp(this, 8), 0);
            chips.addView(chip, chipParams);
        }
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(chips);
        topicChips = scroll;
        updateTopicChipsVisibility();
        refreshTopicChips();
        return scroll;
    }

    private void refreshTopicChips() {
        for (Button chip : topicChipButtons) {
            boolean active = selectedTopic != null
                    && selectedTopic.equals(chip.getTag());
            chip.setBackground(Ui.chipBackground(this, active));
            chip.setTextColor(active ? Color.WHITE : Ui.TEXT_SECONDARY);
        }
    }

    /** Chips belong to Home only; every other mode hides them. */
    private void updateTopicChipsVisibility() {
        if (topicChips != null) {
            topicChips.setVisibility(
                    mode == MODE_HOME || topicBrowsing
                            ? View.VISIBLE : View.GONE);
        }
    }

    private void loadTopic(final String label, final String searchQuery) {
        final int seq = ++loadSeq;
        focusInvoker = getCurrentFocus();
        loadMoreRetries = 0;
        query = searchQuery;
        selectedTopic = label;
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadTopic(label, searchQuery);
            }
        };
        // Topic picked from the Home chips: keep the chips up so the
        // user can switch topic or tap All to return to the feed.
        topicBrowsing = true;
        setMode(MODE_SEARCH, label);
        showLoading(true);
        InnerTube.search(searchQuery, null, new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                if (isFinishing() || isDestroyed() || seq != loadSeq) { return; }
                showLoading(false);
                continuation = page.continuation;
                adapter.setItems(page.videos);
                grid.setSelection(0);
                if (page.videos.isEmpty()) {
                    showMessage("Nothing in " + label + " right now.", true);
                } else {
                    focusGridIfAllowed();
                }
            }

            @Override
            public void onError(String message) {
                if (seq != loadSeq) { return; }
                showLoading(false);
                showMessage("Could not load this topic.\n" + message, true);
            }
        });
    }

    private View buildGridArea() {
        FrameLayout area = new FrameLayout(this);
        grid = new GridView(this);
        grid.setAdapter(adapter);
        grid.setSelector(Ui.focusRing(this));
        grid.setDrawSelectorOnTop(true);
        grid.setHorizontalSpacing(Ui.dp(this, 12));
        grid.setVerticalSpacing(Ui.dp(this, 16));
        grid.setPadding(Ui.dp(this, tv ? 6 : 10), Ui.dp(this, 6),
                Ui.dp(this, tv ? 6 : 10), Ui.dp(this, tv ? 24 : 36));
        grid.setClipToPadding(false);
        grid.setFocusable(true);
        applyGridColumns();
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                io.github.shivytyahoo.youglidetube.lite.core.FeedPreview
                        .stop();
                openVideo(adapter.getItem(position));
            }
        });
        // Feed previews: TV follows D-pad selection, phone follows
        // the top card once scrolling settles; any scroll stops it.
        grid.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent,
                                               View view, int position,
                                               long id) {
                        if (tv) {
                            schedulePreview(position);
                        }
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {
                        io.github.shivytyahoo.youglidetube.lite.core
                                .FeedPreview.stop();
                    }
                });
        grid.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (!hasFocus) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .FeedPreview.stop();
                } else if (tv) {
                    schedulePreview(grid.getSelectedItemPosition());
                }
            }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view,
                                           int position, long id) {
                showVideoMenu(adapter.getItem(position));
                return true;
            }
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState != AbsListView.OnScrollListener
                        .SCROLL_STATE_IDLE) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .FeedPreview.stop();
                } else if (!tv) {
                    schedulePreview(view.getFirstVisiblePosition());
                } else {
                    schedulePreview(grid.getSelectedItemPosition());
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisible, int visibleCount,
                                 int totalCount) {
                if (continuation != null && !loading && !loadingMore
                        && totalCount < MAX_ITEMS
                        && firstVisible + visibleCount >= totalCount - 8) {
                    loadMore();
                }
            }
        });
        area.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerParams.gravity = Gravity.CENTER;
        area.addView(spinner, spinnerParams);

        messageBox = new LinearLayout(this);
        messageBox.setOrientation(LinearLayout.VERTICAL);
        messageBox.setGravity(Gravity.CENTER);
        messageBox.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        messageText = Ui.text(this, "", 16, Ui.TEXT_SECONDARY, false);
        messageText.setLineSpacing(0, 1.3f);
        messageText.setGravity(Gravity.CENTER);
        messageBox.addView(messageText);
        retryButton = Ui.buttonWithIcon(this, "Retry", IconButton.LOOP);
        LinearLayout.LayoutParams retryParams = wrap();
        retryParams.gravity = Gravity.CENTER_HORIZONTAL;
        retryParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        messageBox.addView(retryButton, retryParams);
        messageBox.setVisibility(View.GONE);
        area.addView(messageBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mode == MODE_NOTIF && !auth.signedIn()
                        && notices.isEmpty()) {
                    showSignInDialog();
                } else if (retryAction != null) {
                    retryAction.run();
                } else if (mode == MODE_SEARCH) {
                    loadSearch(query);
                } else if (mode == MODE_HISTORY) {
                    loadHistory();
                } else if (mode == MODE_SUBS) {
                    loadSubscriptions();
                } else if (mode == MODE_NOTIF) {
                    loadNotifications();
                } else {
                    loadHome();
                }
            }
        });
        notifList = buildNotifList();
        area.addView(notifList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        return area;
    }

    private void schedulePreview(int position) {
        if (position < 0 || adapter == null
                || position >= adapter.getCount()
                || !io.github.shivytyahoo.youglidetube.lite.core
                        .FeedPreview.enabled(this)
                || PlaybackService.miniActive) {
            return;
        }
        final int target = position;
        grid.post(new Runnable() {
            @Override
            public void run() {
                TextureView surface = adapter.previewSurface(grid, target);
                if (surface != null) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .FeedPreview.schedule(MainActivity.this,
                                    surface, adapter.getItem(target));
                }
            }
        });
    }

    private int defaultGridColumns() {
        int widthDp = getResources().getConfiguration().screenWidthDp;
        if (tv) {
            return Math.max(3, Math.min(5, (widthDp - 260) / 300));
        }
        return widthDp >= 600 ? 3 : (widthDp >= 480 ? 2 : 1);
    }

    /** Columns recompute on config change; Subs keeps its own choice. */
    private void applyGridColumns() {
        if (grid == null) {
            return;
        }
        grid.setNumColumns(mode == MODE_SUBS && subsColumns > 0
                ? subsColumns : defaultGridColumns());
    }

    @Override
    public void onConfigurationChanged(
            android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyGridColumns();
    }

    private static int iconForLabel(String label) {
        if ("Home".equals(label)) return IconButton.HOME;
        if ("Search".equals(label)) return IconButton.SEARCH;
        if ("Shorts".equals(label)) return IconButton.SHORTS;
        if ("Explore".equals(label) || "Explore+".equals(label)) return IconButton.EXPLORE;
        if ("Subscriptions".equals(label)) return IconButton.SUBSCRIPTIONS;
        if ("Library".equals(label)) return IconButton.LIBRARY;
        if ("Music".equals(label)) return IconButton.MUSIC;
        if ("History".equals(label)) return IconButton.HISTORY;
        if ("Downloads".equals(label)) return IconButton.DOWNLOAD;
        if ("Local media".equals(label)) return IconButton.FOLDER;
        if ("Account+".equals(label) || "Sign in".equals(label)) return IconButton.ACCOUNT;
        if ("Settings".equals(label)) return IconButton.SETTINGS;
        if ("About".equals(label)) return IconButton.INFO;
        if (label.startsWith("Feed previews")) return IconButton.PLAY;
        if ("SponsorBlock".equals(label)) return IconButton.FILTER;
        if ("Cast remote".equals(label)) return IconButton.CAST;
        return IconButton.PLAY;
    }

    private Button railButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setCompoundDrawablesWithIntrinsicBounds(
                Ui.glyphDrawable(this, iconForLabel(label), Ui.TEXT, 22),
                null, null, null);
        button.setCompoundDrawablePadding(Ui.dp(this, 12));
        button.setTextColor(Ui.TEXT);
        button.setTextSize(16);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setFocusable(true);
        button.setMinHeight(Ui.dp(this, 52));
        button.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, Ui.dp(this, 8));
        button.setLayoutParams(params);
        return button;
    }

    private void wireRail() {
        homeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadHome();
            }
        });
        historyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadHistory();
            }
        });
        subscriptionsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (auth.signedIn()) {
                    loadSubscriptions();
                } else {
                    showSignInDialog();
                }
            }
        });
        View.OnClickListener accountClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSignInDialog();
            }
        };
        accountButton.setOnClickListener(accountClick);
        if (accountAvatar != null) {
            accountAvatar.setOnClickListener(accountClick);
        }
        if (accountIcon != null) {
            accountIcon.setOnClickListener(accountClick);
        }
        if (aboutButton != null) {
            aboutButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showAboutDialog();
                }
            });
        }
        if (notificationsButton != null) {
            notificationsButton.setOnClickListener(
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            loadNotifications();
                        }
                    });
        }
        searchButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (tv) {
                    showSearchDialog();
                } else {
                    String text = searchField.getText().toString().trim();
                    if (!text.isEmpty()) {
                        loadSearch(text);
                    } else {
                        toast("Type something to search");
                        searchField.requestFocus();
                    }
                }
            }
        });
        if (searchField != null) {
            searchField.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                @Override
                public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                    String text = searchField.getText().toString().trim();
                    if (!text.isEmpty()) {
                        loadSearch(text);
                        return true;
                    }
                    toast("Type something to search");
                    return true;
                }
            });
        }
        refreshRailSelection();
        refreshNotifBadge();
    }

    private void refreshRailSelection() {
        if (tv) {
            homeButton.setBackground(Ui.railBackground(this,
                    mode == MODE_HOME
                            || (topicBrowsing && !exploreBrowsing)));
            if (exploreButton != null) {
                exploreButton.setBackground(Ui.railBackground(this,
                        exploreBrowsing && mode == MODE_SEARCH));
            }
            subscriptionsButton.setBackground(
                    Ui.railBackground(this, mode == MODE_SUBS));
            historyButton.setBackground(Ui.railBackground(this, mode == MODE_HISTORY));
            accountButton.setBackground(Ui.railBackground(this, false));
            if (aboutButton != null) {
                aboutButton.setBackground(Ui.railBackground(this, false));
            }
            if (notificationsButton != null) {
                notificationsButton.setBackground(Ui.railBackground(
                        this, mode == MODE_NOTIF));
            }
            searchButton.setBackground(Ui.railBackground(this,
                    mode == MODE_SEARCH && !topicBrowsing));
        }
        for (IconButton button : bottomNavButtons) {
            String label = (String) button.getTag();
            button.setSelectedState(
                    ("Home".equals(label) && mode == MODE_HOME)
                            || ("Subs".equals(label) && mode == MODE_SUBS));
        }
    }

    private void showAboutDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 28);
        box.setPadding(pad, pad, pad, pad);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        int iconSize = Ui.dp(this, 88);
        box.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));

        TextView name = Ui.text(this, "YouGlideTube Lite", 22, Ui.TEXT, true);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameParams = centredText();
        nameParams.gravity = Gravity.CENTER_HORIZONTAL;
        nameParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        box.addView(name, nameParams);
        String versionName = "";
        try {
            versionName = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        TextView version = Ui.text(this,
                versionName.isEmpty() ? "" : "Version " + versionName, 14,
                Ui.TEXT_SECONDARY, false);
        version.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams versionParams = centredText();
        versionParams.gravity = Gravity.CENTER_HORIZONTAL;
        versionParams.setMargins(0, Ui.dp(this, 2), 0, 0);
        box.addView(version, versionParams);

        TextView description = Ui.text(this,
                "A lightweight YouTube client for Android and Android TV.",
                15, Ui.TEXT_SECONDARY, false);
        description.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams descParams = centredText();
        descParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        box.addView(description, descParams);

        TextView developer = Ui.text(this, "Developed by shivytyahoo",
                16, Ui.TEXT, true);
        developer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams devParams = centredText();
        devParams.gravity = Gravity.CENTER_HORIZONTAL;
        devParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 14));
        box.addView(developer, devParams);

        // Scrollable so Close stays reachable on a 540dp TV.
        ScrollView aboutScroll = new ScrollView(this);
        aboutScroll.setFocusable(false);
        aboutScroll.setFocusableInTouchMode(false);
        aboutScroll.addView(box);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(aboutScroll).create();
        Button github = Ui.button(this, "GitHub: github.com/shivytyahoo");
        github.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl("https://github.com/shivytyahoo");
            }
        });
        box.addView(github);
        Button project = Ui.button(this, "YouGlideTube Lite on GitHub");
        LinearLayout.LayoutParams projectParams = wrap();
        projectParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(project, projectParams);
        project.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl("https://github.com/shivytyahoo/YouGlideTube-Lite");
            }
        });
        TextView projectUrl = Ui.text(this,
                "github.com/shivytyahoo/YouGlideTube-Lite", 13, Ui.TEXT_SECONDARY, false);
        projectUrl.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams urlParams = centredText();
        urlParams.gravity = Gravity.CENTER_HORIZONTAL;
        urlParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(projectUrl, urlParams);
        Button diagnostics = Ui.buttonWithIcon(this, io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.hasCrash() ? "Diagnostics (crash recorded)" : "Diagnostics", IconButton.INFO);
        LinearLayout.LayoutParams diagnosticsParams = wrap();
        diagnosticsParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        box.addView(diagnostics, diagnosticsParams);
        diagnostics.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showDiagnosticsDialog();
            }
        });
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(close, closeParams);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        github.requestFocus();
    }

    /** Copyable local log: sign-in steps and crash traces, no secrets. */
    private void showDiagnosticsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Diagnostics", 20, Ui.TEXT, true));
        final String[] report = new String[]{Diagnostics.report(this)};
        final TextView logView = Ui.text(this, report[0], 12,
                Ui.TEXT_SECONDARY, false);
        logView.setTextIsSelectable(true);
        logView.setFocusable(false);
        logView.setFocusableInTouchMode(false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        // Reading area with a visible ring, not an invisible stop.
        scroll.setFocusable(true);
        scroll.setFocusableInTouchMode(false);
        scroll.setBackground(Ui.focusableBackground(this,
                Ui.SURFACE, 12));
        scroll.addView(logView);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                Ui.dp(this, Math.min(tv ? 640 : 320,
                        Math.max(240, getResources()
                                .getConfiguration().screenWidthDp - 96))),
                Ui.dp(this, Math.max(120, Math.min(320,
                        getResources().getConfiguration()
                                .screenHeightDp - 220))));
        scrollParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 16));
        box.addView(scroll, scrollParams);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button copy = Ui.buttonWithIcon(this, "Copy", IconButton.DESCRIPTION);
        buttons.addView(copy);
        Button save = Ui.buttonWithIcon(this, "Save", IconButton.DOWNLOAD);
        LinearLayout.LayoutParams saveParams = wrap();
        saveParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(save, saveParams);
        Button share = Ui.buttonWithIcon(this, "Share", IconButton.SHARE);
        LinearLayout.LayoutParams shareParams = wrap();
        shareParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(share, shareParams);
        Button clear = Ui.buttonWithIcon(this, "Clear", IconButton.CLOSE);
        LinearLayout.LayoutParams clearParams = wrap();
        clearParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(clear, clearParams);
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(close, closeParams);
        box.addView(buttons);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData
                            .newPlainText("YouGlideTube Lite diagnostics",
                                    report[0]));
                }
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Full report, fresh at tap time (copy truncates
                // long logs on some devices; the file never does).
                pendingDiagnostics = Diagnostics.report(MainActivity.this);
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TITLE,
                        Diagnostics.reportFileName());
                try {
                    startActivityForResult(intent,
                            REQUEST_DIAGNOSTICS_SAVE);
                } catch (Exception e) {
                    saveDiagnosticsToDownloads();
                }
            }
        });
        share.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = Diagnostics.shareIntent(
                        MainActivity.this,
                        Diagnostics.report(MainActivity.this));
                if (intent != null) {
                    try {
                        startActivity(intent);
                        return;
                    } catch (Exception ignored) {
                    }
                }
                toast("Could not share diagnostics.");
            }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Diagnostics.clear();
                report[0] = Diagnostics.report(MainActivity.this);
                logView.setText(report[0]);
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        copy.requestFocus();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception ignored) {
            // No browser on this device; the URL stays readable on screen.
        }
    }

    private void showSearchDialog() {
        showSearchDialog(searchDraft);
    }

    private void showSearchDialog(String initialQuery) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Search", 20, Ui.TEXT, true));
        final EditText field = new EditText(this);
        searchDialogField = field;
        if (initialQuery != null && !initialQuery.isEmpty()) {
            field.setText(initialQuery);
            field.setSelection(initialQuery.length());
        }
        field.setHint("Type to search");
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 12));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 520), ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 12));
        box.addView(field, fieldParams);
        final LinearLayout suggest = new LinearLayout(this);
        suggest.setOrientation(LinearLayout.VERTICAL);
        ScrollView suggestScroll = new ScrollView(this);
        suggestScroll.setFocusable(false);
        suggestScroll.setFocusableInTouchMode(false);
        suggestScroll.addView(suggest);
        box.addView(suggestScroll, new LinearLayout.LayoutParams(
                Ui.dp(this, 520), Ui.dp(this, 260)));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button go = Ui.buttonWithIcon(this, "Search", IconButton.SEARCH);
        actions.addView(go);
        Button filters = Ui.buttonWithIcon(this,
                searchFilter.isDefault() ? "Filters"
                        : "Filters (" + searchFilter.activeCount() + ")",
                IconButton.FILTER);
        LinearLayout.LayoutParams filtersParams = wrap();
        filtersParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        actions.addView(filters, filtersParams);
        Button clearHistory = Ui.button(this, "Clear history");
        LinearLayout.LayoutParams clearParams = wrap();
        clearParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        actions.addView(clearHistory, clearParams);
        LinearLayout.LayoutParams actionsParams = wrap();
        actionsParams.setMargins(0, Ui.dp(this, 12), 0, 0);
        box.addView(actions, actionsParams);

        ScrollView dialogScroll = new ScrollView(this);
        dialogScroll.setFocusable(false);
        dialogScroll.setFocusableInTouchMode(false);
        dialogScroll.addView(box);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(dialogScroll).create();
        final Runnable[] renderSuggest = new Runnable[1];
        renderSuggest[0] = new Runnable() {
            @Override
            public void run() {
                String text = field.getText().toString().trim();
                fillSuggestionRows(suggest, text, new SuggestionPick() {
                    @Override
                    public void pick(String value) {
                        Ui.safeDismiss(dialog);
                        loadSearch(value);
                    }
                });
            }
        };
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence t, int a, int b,
                                          int c) {
            }

            @Override
            public void onTextChanged(CharSequence t, int a, int b, int c) {
                renderSuggest[0].run();
            }

            @Override
            public void afterTextChanged(android.text.Editable t) {
            }
        });
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = field.getText().toString().trim();
                if (!text.isEmpty()) {
                    searchDraft = text;
                    Ui.safeDismiss(dialog);
                    loadSearch(text);
                } else {
                    toast("Type something to search");
                    field.requestFocus();
                }
            }
        });
        filters.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Keep the typed query exactly as typed; Back from
                // filters returns here with it intact.
                searchDraft = field.getText().toString().trim();
                Ui.safeDismiss(dialog);
                showSearchFilters(true);
            }
        });
        clearHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .clearQueryHistory(MainActivity.this);
                renderSuggest[0].run();
                toast("Search history cleared");
            }
        });
        field.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId,
                                                  KeyEvent event) {
                        String text = field.getText().toString().trim();
                        if (!text.isEmpty()) {
                            Ui.safeDismiss(dialog);
                            loadSearch(text);
                            return true;
                        }
                        toast("Type something to search");
                        return true;
                    }
                });
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
        }
        renderSuggest[0].run();
        field.requestFocus();
        showKeyboard(field);
    }

    private interface SuggestionPick {
        void pick(String value);
    }

    /** Recent searches (empty query) or live suggestions, with clear. */
    private void fillSuggestionRows(final LinearLayout box, String text,
                                    final SuggestionPick pick) {
        final int seq = ++suggestSeq;
        box.removeAllViews();
        if (text == null || text.isEmpty()) {
            java.util.List<String> recent = io.github.shivytyahoo
                    .youglidetube.lite.core.SearchApi.queryHistory(this);
            if (recent.isEmpty()) {
                box.setVisibility(View.GONE);
                return;
            }
            box.setVisibility(View.VISIBLE);
            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.addView(Ui.text(this, "Recent searches", 13,
                    Ui.TEXT_SECONDARY, true),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button clear = Ui.button(this, "Clear");
            clear.setTextSize(13);
            clear.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                            .clearQueryHistory(MainActivity.this);
                    box.removeAllViews();
                    box.setVisibility(View.GONE);
                    toast("Search history cleared");
                    // This button just removed itself: focus goes
                    // back to the search field, not nowhere.
                    EditText target = searchDialogField != null
                            && searchDialogField.isShown()
                            ? searchDialogField : searchField;
                    if (target != null) {
                        target.requestFocus();
                        showKeyboard(target);
                    }
                }
            });
            header.addView(clear);
            box.addView(header);
            for (String item : recent) {
                box.addView(suggestionRow(item, IconButton.HISTORY, pick));
            }
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                .suggestions(text, new InnerTube.Callback<java.util.List<String>>() {
                    @Override
                    public void onResult(java.util.List<String> values) {
                        if (isFinishing() || isDestroyed()
                                || seq != suggestSeq) {
                            return;
                        }
                        box.removeAllViews();
                        box.setVisibility(values.isEmpty()
                                ? View.GONE : View.VISIBLE);
                        for (String value : values) {
                            box.addView(suggestionRow(value,
                                    IconButton.SEARCH, pick));
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (seq == suggestSeq) {
                            box.setVisibility(View.GONE);
                        }
                    }
                });
    }

    private View suggestionRow(final String value, int icon,
                               final SuggestionPick pick) {
        Button row = Ui.buttonWithIcon(this, value, icon);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        row.setSingleLine(true);
        row.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 4), 0, 0);
        row.setLayoutParams(params);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pick.pick(value);
            }
        });
        return row;
    }

    /** Phone dropdown under the search pill. */
    private void showSuggestions(String text) {
        if (suggestBox == null || searchRowView == null
                || searchRowView.getVisibility() != View.VISIBLE) {
            return;
        }
        fillSuggestionRows(suggestBox, text, new SuggestionPick() {
            @Override
            public void pick(String value) {
                if (searchField != null) {
                    searchField.setText(value);
                    searchField.setSelection(value.length());
                }
                loadSearch(value);
            }
        });
    }

    private void hideSuggestions() {
        suggestSeq++;
        if (suggestBox != null) {
            suggestBox.removeAllViews();
            suggestBox.setVisibility(View.GONE);
        }
    }

    // ----------------------------------------------------------------- data

    private void setMode(int newMode, String title) {
        if (mode == MODE_HOME && newMode != MODE_HOME
                && adapter.getCount() > 0) {
            cachedHomeItems = new java.util.ArrayList<VideoItem>();
            for (int i = 0; i < adapter.getCount(); i++) {
                cachedHomeItems.add(adapter.getItem(i));
            }
            cachedHomeContinuation = continuation;
            cachedHomeScroll = grid.getFirstVisiblePosition();
            View firstChild = grid.getChildAt(0);
            cachedHomeScrollTop = firstChild == null ? 0 : firstChild.getTop();
        }
        io.github.shivytyahoo.youglidetube.lite.core.FeedPreview.stop();
        mode = newMode;
        if (newMode != MODE_SEARCH) {
            topicBrowsing = false;
            exploreBrowsing = false;
        }
        if (newMode == MODE_HOME) {
            selectedTopic = "All";
        }
        continuation = null;
        headerTitle.setText(title);
        // Subscriptions strip carries its own title row (with the
        // Hide/grid controls); showing headerTitle too duplicated
        // "Subscriptions" and stole list height.
        headerTitle.setVisibility(newMode == MODE_SUBS
                || (!tv && newMode == MODE_HOME && !topicBrowsing)
                ? View.GONE : View.VISIBLE);
        if (subsStrip != null && newMode != MODE_SUBS) {
            subsStrip.setVisibility(View.GONE);
        }
        if (notifList != null) {
            notifList.setVisibility(newMode == MODE_NOTIF
                    ? View.VISIBLE : View.GONE);
        }
        if (grid != null) {
            grid.setVisibility(newMode == MODE_NOTIF
                    ? View.GONE : View.VISIBLE);
        }
        updateTopicChipsVisibility();
        refreshTopicChips();
        refreshRailSelection();
        refreshModeBar();
        applyGridColumns();
    }

    /** Back to Home: restore cached feed + scroll, no refetch. */
    private boolean restoreHomeCache() {
        if (cachedHomeItems == null || cachedHomeItems.isEmpty()) {
            return false;
        }
        setMode(MODE_HOME, "Home");
        if (!auth.signedIn()) {
            headerTitle.setText(io.github.shivytyahoo.youglidetube.lite
                    .core.DiscoveryApi.greeting());
        }
        showLoading(false);
        messageBox.setVisibility(View.GONE);
        adapter.setItems(cachedHomeItems);
        continuation = cachedHomeContinuation;
        grid.setSelectionFromTop(cachedHomeScroll, cachedHomeScrollTop);
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadHome();
            }
        };
        focusInvoker = getCurrentFocus();
        focusGridIfAllowed();
        return true;
    }

    /** Subscriptions header: quick access + Shorts/latest shelf. */
    private void buildSubsStrip(final java.util.List<VideoItem> videos) {
        if (subsStrip == null) {
            return;
        }
        subsCollapsed = getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getBoolean("subs_strip_collapsed", false);
        // Rebuilds (collapse toggle, fresh load) keep the focused
        // control: remember its index among the strip's focusables.
        java.util.List<View> beforeFocusables =
                new java.util.ArrayList<View>();
        collectFocusables(subsStrip, beforeFocusables);
        int focusedIndex = beforeFocusables.indexOf(getCurrentFocus());
        subsStrip.removeAllViews();
        subsStrip.setVisibility(View.VISIBLE);
        subsStrip.setPadding(Ui.dp(this, tv ? 6 : 16), Ui.dp(this, 2),
                Ui.dp(this, tv ? 6 : 16), Ui.dp(this, 2));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Ui.text(this, "Subscriptions", tv ? 22 : 19,
                Ui.TEXT, true), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button collapse = Ui.button(this, subsCollapsed ? "Show" : "Hide");
        collapse.setTextSize(12);
        collapse.setMinHeight(Ui.dp(this, 32));
        collapse.setMinimumHeight(Ui.dp(this, 32));
        collapse.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                Ui.dp(this, 12), Ui.dp(this, 4));
        collapse.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                subsCollapsed = !subsCollapsed;
                getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                        .putBoolean("subs_strip_collapsed", subsCollapsed)
                        .apply();
                buildSubsStrip(videos);
            }
        });
        titleRow.addView(collapse);
        Button manage = Ui.button(this, "Manage");
        manage.setTextSize(12);
        manage.setMinHeight(Ui.dp(this, 32));
        manage.setMinimumHeight(Ui.dp(this, 32));
        manage.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                Ui.dp(this, 12), Ui.dp(this, 4));
        manage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showManageSubscriptions();
            }
        });
        LinearLayout.LayoutParams manageParams = wrap();
        manageParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        titleRow.addView(manage, manageParams);
        Button sort = Ui.button(this, "Sort: " + subsSortLabel());
        sort.setTextSize(12);
        sort.setMinHeight(Ui.dp(this, 32));
        sort.setMinimumHeight(Ui.dp(this, 32));
        sort.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                Ui.dp(this, 12), Ui.dp(this, 4));
        sort.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleSubsSort();
            }
        });
        LinearLayout.LayoutParams sortParams = wrap();
        sortParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        titleRow.addView(sort, sortParams);
        IconButton gridToggle = iconOnlyButton(IconButton.LIBRARY,
                "Grid view");
        gridToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int cols = grid.getNumColumns();
                subsColumns = cols >= 2 ? 1 : 2;
                if (tv) {
                    subsColumns = cols >= 4 ? 3 : cols + 1;
                }
                applyGridColumns();
            }
        });
        titleRow.addView(gridToggle, topIconParams(true));
        subsStrip.addView(titleRow);
        if (subsCollapsed) {
            restoreSubsFocus(focusedIndex);
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (final VideoItem item : videos) {
            String key = item.channelId.isEmpty()
                    ? item.channel : item.channelId;
            if (key.isEmpty() || !seen.add(key) || seen.size() > 14) {
                continue;
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setFocusable(true);
            cell.setClickable(true);
            cell.setBackground(Ui.focusableBackground(this,
                    android.graphics.Color.TRANSPARENT, 14));
            cell.setPadding(Ui.dp(this, 4), Ui.dp(this, 3),
                    Ui.dp(this, 4), Ui.dp(this, 2));
            cell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!item.channelId.isEmpty()) {
                        openChannel(item);
                    } else {
                        toast("Channel page is not available for this video");
                    }
                }
            });
            AvatarView avatar = new AvatarView(this);
            avatar.setInitial(item.channel);
            cell.addView(avatar, new LinearLayout.LayoutParams(
                    Ui.dp(this, tv ? 52 : 44), Ui.dp(this, tv ? 52 : 44)));
            if (!item.channelAvatarUrl.isEmpty()) {
                ThumbLoader.get(this).load(avatar, item.channelAvatarUrl,
                        Ui.dp(this, 144));
            }
            TextView name = Ui.text(this, item.channel, 10, Ui.TEXT, false);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER);
            cell.addView(name, new LinearLayout.LayoutParams(
                    Ui.dp(this, 58),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams cellParams = wrap();
            cellParams.setMargins(0, Ui.dp(this, 3), Ui.dp(this, 6), 0);
            row.addView(cell, cellParams);
        }
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(row);
        subsStrip.addView(scroll);
        restoreSubsFocus(focusedIndex);
        // Real Shorts only (<= 60s or tagged); otherwise an honest label.
        java.util.List<VideoItem> shorts =
                new java.util.ArrayList<VideoItem>();
        for (VideoItem item : videos) {
            if (looksLikeShort(item)) {
                shorts.add(item);
            }
        }
        final boolean realShorts = shorts.size() >= 3;
        java.util.List<VideoItem> shelfItems = shorts;
        if (!realShorts) {
            // A one-item (or fake "latest") shelf ate half the
            // screen and duplicated the list below; the videos
            // themselves stay in the full-height list.
            return;
        }
        LinearLayout shortsHeader = new LinearLayout(this);
        shortsHeader.setOrientation(LinearLayout.HORIZONTAL);
        shortsHeader.setGravity(Gravity.CENTER_VERTICAL);
        IconButton shortsIcon = new IconButton(this, IconButton.SHORTS,
                "Shorts");
        shortsIcon.setFlat(true);
        shortsIcon.setTint(Ui.ACCENT);
        shortsIcon.setGlyphFraction(0.6f);
        shortsIcon.setFocusable(false);
        shortsHeader.addView(shortsIcon, new LinearLayout.LayoutParams(
                Ui.dp(this, 28), Ui.dp(this, 28)));
        shortsHeader.addView(Ui.text(this,
                "Shorts", 15, Ui.TEXT, true));
        subsStrip.addView(shortsHeader);
        LinearLayout shortsRow = new LinearLayout(this);
        shortsRow.setOrientation(LinearLayout.HORIZONTAL);
        int shown = 0;
        for (final VideoItem item : shelfItems) {
            if (shown >= 8) {
                break;
            }
            shown++;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setBackground(Ui.focusableBackground(this,
                    android.graphics.Color.TRANSPARENT, 14));
            card.setPadding(Ui.dp(this, 4), Ui.dp(this, 3),
                    Ui.dp(this, 4), Ui.dp(this, 2));
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (realShorts) {
                        openShorts(item);
                    } else {
                        openVideo(item);
                    }
                }
            });
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackground(Ui.rounded(this, Ui.SURFACE, 12));
            Ui.clipRounded(thumb, 12);
            card.addView(thumb, new LinearLayout.LayoutParams(
                    Ui.dp(this, tv ? 88 : 68), Ui.dp(this, tv ? 156 : 112)));
            ThumbLoader.get(this).load(thumb,
                    "https://i.ytimg.com/vi/" + item.id + "/hqdefault.jpg",
                    Ui.dp(this, 220));
            TextView name = Ui.text(this, item.title, 11, Ui.TEXT, false);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(name, new LinearLayout.LayoutParams(
                    Ui.dp(this, tv ? 88 : 68),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams cardParams = wrap();
            cardParams.setMargins(0, Ui.dp(this, 3), Ui.dp(this, 8), 0);
            shortsRow.addView(card, cardParams);
        }
        android.widget.HorizontalScrollView shortsScroll =
                new android.widget.HorizontalScrollView(this);
        shortsScroll.setHorizontalScrollBarEnabled(false);
        shortsScroll.setFocusable(false);
        shortsScroll.setFocusableInTouchMode(false);
        shortsScroll.addView(shortsRow);
        subsStrip.addView(shortsScroll);
        restoreSubsFocus(focusedIndex);
    }

    private static void collectFocusables(View root,
                                          java.util.List<View> out) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return;
        }
        if (root.isFocusable()
                && !(root instanceof android.widget.ScrollView)
                && !(root instanceof android.widget
                        .HorizontalScrollView)) {
            out.add(root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectFocusables(group.getChildAt(i), out);
            }
        }
    }

    private void restoreSubsFocus(int focusedIndex) {
        if (!tv || focusedIndex < 0) {
            return;
        }
        java.util.List<View> now = new java.util.ArrayList<View>();
        collectFocusables(subsStrip, now);
        if (!now.isEmpty()) {
            now.get(Math.min(focusedIndex, now.size() - 1))
                    .requestFocus();
        }
    }

    private static boolean looksLikeShort(VideoItem item) {
        if (item.title != null
                && item.title.toLowerCase(java.util.Locale.US)
                        .contains("#shorts")) {
            return true;
        }
        int seconds = 0;
        try {
            for (String part : item.duration.split(":")) {
                seconds = seconds * 60 + Integer.parseInt(part.trim());
            }
        } catch (Exception e) {
            return false;
        }
        return seconds > 0 && seconds <= 60;
    }

    private void openShorts(VideoItem item) {
        Intent intent = new Intent(this, ShortsActivity.class);
        intent.putExtra(ShortsActivity.EXTRA_SEED_ID, item.id);
        intent.putExtra(ShortsActivity.EXTRA_SEED_TITLE, item.title);
        intent.putExtra(ShortsActivity.EXTRA_SEED_CHANNEL, item.channel);
        intent.putExtra(ShortsActivity.EXTRA_SEED_CHANNEL_ID,
                item.channelId);
        intent.putExtra(ShortsActivity.EXTRA_SEED_CHANNEL_AVATAR,
                item.channelAvatarUrl);
        startActivity(intent);
    }


    private void showLoading(boolean show) {
        loading = show;
        if (spinner != null) {
            spinner.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (show && messageBox != null) {
            messageBox.setVisibility(View.GONE);
        }
    }

    private void showMessage(String message, boolean retry) {
        loading = false;
        if (spinner != null) {
            spinner.setVisibility(View.GONE);
        }
        messageText.setText(message);
        // Empty states are not dead ends: always a focusable action.
        boolean signIn = mode == MODE_NOTIF && !auth.signedIn()
                && notices.isEmpty();
        retryButton.setText(signIn ? "Sign in"
                : retry ? "Retry" : "Refresh");
        retryButton.setVisibility(View.VISIBLE);
        messageBox.setVisibility(View.VISIBLE);
        View focus = getCurrentFocus();
        if (tv && (mayMoveFocus() || focus == grid
                || focus == notifList)) {
            retryButton.requestFocus();
        }
    }

    // ------------------------------------------- parity dialogs (#33/#59/#61/#65/#76/#96)

    private LinearLayout dialogBox(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 19, Ui.TEXT, true));
        return box;
    }

    private android.app.AlertDialog showBoxDialog(LinearLayout box,
                                                  Button firstFocus) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(box);
        android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(scroll)
                        .create();
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
        }
        if (firstFocus != null) {
            firstFocus.requestFocus();
        }
        return dialog;
    }

    private Button dialogButton(LinearLayout box, String label) {
        Button button = Ui.button(this, label);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(button, params);
        return button;
    }

    /** SponsorBlock master + per-category skip choices. */
    private void showSponsorBlockDialog() {
        final LinearLayout box = dialogBox("SponsorBlock");
        TextView note = Ui.text(this,
                "Choose which segment types are skipped automatically.",
                13, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams noteParams = wrap();
        noteParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        box.addView(note, noteParams);
        final Button master = dialogButton(box, "");
        final Runnable refreshMaster = new Runnable() {
            @Override
            public void run() {
                master.setText("SponsorBlock: "
                        + (io.github.shivytyahoo.youglidetube.lite.core
                                .Settings.sponsorBlockEnabled(
                                        MainActivity.this)
                                ? "On" : "Off"));
            }
        };
        refreshMaster.run();
        master.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.Settings
                        .setSponsorBlockEnabled(MainActivity.this,
                                !io.github.shivytyahoo.youglidetube.lite
                                        .core.Settings
                                        .sponsorBlockEnabled(
                                                MainActivity.this));
                refreshMaster.run();
            }
        });
        for (final String category : io.github.shivytyahoo.youglidetube
                .lite.core.SponsorBlockApi.CATEGORIES) {
            final Button button = dialogButton(box, "");
            final Runnable refresh = new Runnable() {
                @Override
                public void run() {
                    button.setText(io.github.shivytyahoo.youglidetube
                            .lite.core.SponsorBlockApi.labelFor(category)
                            + ": " + (io.github.shivytyahoo.youglidetube
                                    .lite.core.SponsorBlockApi
                                    .categoryEnabled(MainActivity.this,
                                            category) ? "Skip" : "Keep"));
                }
            };
            refresh.run();
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean on = io.github.shivytyahoo.youglidetube.lite
                            .core.SponsorBlockApi.categoryEnabled(
                                    MainActivity.this, category);
                    boolean done = io.github.shivytyahoo.youglidetube
                            .lite.core.SponsorBlockApi.setCategoryEnabled(
                                    MainActivity.this, category, !on);
                    if (!done) {
                        toast("Keep at least one category, or turn "
                                + "SponsorBlock off above");
                    }
                    refresh.run();
                }
            });
        }
        showBoxDialog(box, master);
    }

    /** Submit a SponsorBlock segment for a video (start/end seconds). */
    private void showSubmitSegmentDialog(final VideoItem item) {
        final LinearLayout box = dialogBox("Submit SponsorBlock segment");
        TextView note = Ui.text(this, item.title, 13,
                Ui.TEXT_SECONDARY, false);
        note.setMaxLines(2);
        box.addView(note);
        final EditText startField = segmentField("Start (seconds)");
        final EditText endField = segmentField("End (seconds)");
        box.addView(startField);
        box.addView(endField);
        final String[] category = {"sponsor"};
        final Button categoryButton = dialogButton(box, "");
        final Runnable refreshCategory = new Runnable() {
            @Override
            public void run() {
                categoryButton.setText("Category: "
                        + io.github.shivytyahoo.youglidetube.lite.core
                                .SponsorBlockApi.labelFor(category[0]));
            }
        };
        refreshCategory.run();
        categoryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String[] all = io.github.shivytyahoo.youglidetube.lite
                        .core.SponsorBlockApi.CATEGORIES;
                int index = 0;
                for (int i = 0; i < all.length; i++) {
                    if (all[i].equals(category[0])) {
                        index = i;
                    }
                }
                // exclusive_access is a whole-video label, not a range.
                do {
                    index = (index + 1) % all.length;
                } while ("exclusive_access".equals(all[index]));
                category[0] = all[index];
                refreshCategory.run();
            }
        });
        final Button submit = dialogButton(box, "Submit segment");
        final android.app.AlertDialog dialog = showBoxDialog(box, null);
        submit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long startMs = parseSeconds(startField.getText().toString());
                long endMs = parseSeconds(endField.getText().toString());
                if (startMs < 0 || endMs <= startMs) {
                    toast("Enter start and end seconds (end after start)");
                    return;
                }
                Ui.safeDismiss(dialog);
                io.github.shivytyahoo.youglidetube.lite.core
                        .SponsorBlockApi.submitSegment(MainActivity.this,
                                item.id, startMs, endMs, category[0],
                                item.durationMs,
                                new io.github.shivytyahoo.youglidetube
                                        .lite.core.SponsorBlockApi
                                        .Callback<String>() {
                                    @Override
                                    public void onResult(String uuid) {
                                        toast("Segment submitted. "
                                                + "Thank you!");
                                    }

                                    @Override
                                    public void onError(String message) {
                                        toast(message);
                                    }
                                });
            }
        });
        startField.requestFocus();
    }

    private EditText segmentField(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 12));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 420 : 280),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 12), 0, 0);
        field.setLayoutParams(params);
        return field;
    }

    private static long parseSeconds(String text) {
        try {
            return Math.round(Double.parseDouble(text.trim()) * 1000);
        } catch (Exception e) {
            return -1;
        }
    }

    /** DLNA cast remote: play/pause, seek, volume, mute, stop, status. */
    private void showCastRemoteDialog() {
        final io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                .CastState state = io.github.shivytyahoo.youglidetube
                .lite.core.CastDlna.currentState();
        final LinearLayout box = dialogBox("Cast remote");
        final TextView status = Ui.text(this, "", 14,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = wrap();
        statusParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        box.addView(status, statusParams);
        if (state == null || state.device == null) {
            status.setText("Nothing is casting right now. Start a cast "
                    + "from a video's player, then control it here.\n\n"
                    + io.github.shivytyahoo.youglidetube.lite.core
                            .CastDlna.CHROMECAST_NOTE);
            Button discover = dialogButton(box, "Find DLNA TVs");
            final android.app.AlertDialog dialog =
                    showBoxDialog(box, discover);
            discover.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    status.setText("Searching your Wi-Fi...");
                    io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                            .discover(MainActivity.this, 3000,
                                    new io.github.shivytyahoo.youglidetube
                                            .lite.core.CastDlna.Callback<
                                            java.util.List<io.github
                                                    .shivytyahoo
                                                    .youglidetube.lite
                                                    .core.CastDlna
                                                    .Device>>() {
                                        @Override
                                        public void onResult(java.util
                                                .List<io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .CastDlna.Device> devices) {
                                            if (devices.isEmpty()) {
                                                status.setText("No DLNA "
                                                        + "TVs found on "
                                                        + "this Wi-Fi.\n\n"
                                                        + io.github
                                                                .shivytyahoo
                                                                .youglidetube
                                                                .lite.core
                                                                .CastDlna
                                                                .CHROMECAST_NOTE);
                                                return;
                                            }
                                            StringBuilder sb =
                                                    new StringBuilder(
                                                            "Found:\n");
                                            for (io.github.shivytyahoo
                                                    .youglidetube.lite
                                                    .core.CastDlna.Device d
                                                    : devices) {
                                                sb.append("- ")
                                                        .append(d.name)
                                                        .append('\n');
                                            }
                                            sb.append("\nOpen a video and "
                                                    + "tap Cast to play "
                                                    + "on one.");
                                            status.setText(sb.toString());
                                        }

                                        @Override
                                        public void onError(String message) {
                                            status.setText(message);
                                        }
                                    });
                }
            });
            return;
        }
        final io.github.shivytyahoo.youglidetube.lite.core.CastDlna.Device
                device = state.device;
        status.setText(state.title + "\nOn " + device.name);
        final Button playPause = dialogButton(box,
                state.playing ? "Pause" : "Play");
        playPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .CastState now = io.github.shivytyahoo
                        .youglidetube.lite.core.CastDlna.currentState();
                boolean playing = now != null && now.playing;
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .Callback<Boolean> cb = castCallback(status,
                                playPause);
                if (playing) {
                    io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                            .pause(device, cb);
                } else {
                    io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                            .resume(device, cb);
                }
            }
        });
        Button back = dialogButton(box, "Back 10 seconds");
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .seekRelative(device, -10000,
                                castCallback(status, playPause));
            }
        });
        Button forward = dialogButton(box, "Forward 10 seconds");
        forward.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .seekRelative(device, 10000,
                                castCallback(status, playPause));
            }
        });
        Button volumeDown = dialogButton(box, "Volume down");
        volumeDown.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changeCastVolume(device, -5, status, playPause);
            }
        });
        Button volumeUp = dialogButton(box, "Volume up");
        volumeUp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changeCastVolume(device, 5, status, playPause);
            }
        });
        final boolean[] muted = {false};
        final Button mute = dialogButton(box, "Mute");
        mute.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                muted[0] = !muted[0];
                mute.setText(muted[0] ? "Unmute" : "Mute");
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .setMute(device, muted[0],
                                castCallback(status, playPause));
            }
        });
        Button refresh = dialogButton(box, "Refresh status");
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshCastStatus(device, status, playPause);
            }
        });
        Button stop = dialogButton(box, "Stop casting");
        final android.app.AlertDialog dialog = showBoxDialog(box, playPause);
        stop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .stop(device, castCallback(status, playPause));
                Ui.safeDismiss(dialog);
                toast("Casting stopped");
            }
        });
        refreshCastStatus(device, status, playPause);
    }

    private io.github.shivytyahoo.youglidetube.lite.core.CastDlna
            .Callback<Boolean> castCallback(final TextView status,
                                            final Button playPause) {
        return new io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                .Callback<Boolean>() {
            @Override
            public void onResult(Boolean ok) {
                io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                        .CastState now = io.github.shivytyahoo
                        .youglidetube.lite.core.CastDlna.currentState();
                if (now != null) {
                    playPause.setText(now.playing ? "Pause" : "Play");
                    refreshCastStatus(now.device, status, playPause);
                }
            }

            @Override
            public void onError(String message) {
                toast(message);
            }
        };
    }

    private void refreshCastStatus(
            io.github.shivytyahoo.youglidetube.lite.core.CastDlna.Device
                    device, final TextView status,
            final Button playPause) {
        io.github.shivytyahoo.youglidetube.lite.core.CastDlna.status(
                device, new io.github.shivytyahoo.youglidetube.lite.core
                        .CastDlna.Callback<io.github.shivytyahoo
                        .youglidetube.lite.core.CastDlna.Status>() {
                    @Override
                    public void onResult(io.github.shivytyahoo
                            .youglidetube.lite.core.CastDlna.Status s) {
                        io.github.shivytyahoo.youglidetube.lite.core
                                .CastDlna.CastState now = io.github
                                .shivytyahoo.youglidetube.lite.core
                                .CastDlna.currentState();
                        String title = now == null ? "" : now.title;
                        StringBuilder sb = new StringBuilder(title);
                        sb.append("\n").append(s.transportState.isEmpty()
                                ? (s.playing ? "PLAYING" : "PAUSED")
                                : s.transportState);
                        if (s.positionMs >= 0) {
                            sb.append("  ").append(clockText(s.positionMs));
                            if (s.durationMs > 0) {
                                sb.append(" / ")
                                        .append(clockText(s.durationMs));
                            }
                        }
                        if (s.volume >= 0) {
                            sb.append("\nVolume ").append(s.volume);
                        }
                        status.setText(sb.toString());
                        playPause.setText(s.playing ? "Pause" : "Play");
                    }

                    @Override
                    public void onError(String message) {
                        status.setText(message);
                    }
                });
    }

    private void changeCastVolume(
            final io.github.shivytyahoo.youglidetube.lite.core.CastDlna
                    .Device device, final int delta,
            final TextView status, final Button playPause) {
        io.github.shivytyahoo.youglidetube.lite.core.CastDlna.getVolume(
                device, new io.github.shivytyahoo.youglidetube.lite.core
                        .CastDlna.Callback<Integer>() {
                    @Override
                    public void onResult(Integer volume) {
                        int next = Math.max(0, Math.min(100,
                                (volume == null || volume < 0
                                        ? 50 : volume) + delta));
                        io.github.shivytyahoo.youglidetube.lite.core
                                .CastDlna.setVolume(device, next,
                                        castCallback(status, playPause));
                    }

                    @Override
                    public void onError(String message) {
                        toast("This TV does not take volume control");
                    }
                });
    }

    private static String clockText(long ms) {
        long total = Math.max(0, ms / 1000);
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long sec = total % 60;
        return h > 0
                ? String.format(java.util.Locale.US, "%d:%02d:%02d",
                        h, m, sec)
                : String.format(java.util.Locale.US, "%d:%02d", m, sec);
    }

    /**
     * Download with options: quality, several audio languages muxed
     * into one MP4, and a subtitle .srt beside it.
     */
    private void showDownloadOptions(final VideoItem item) {
        toast("Loading download options...");
        io.github.shivytyahoo.youglidetube.lite.core.InnerTube.extractAll(
                item.id, new InnerTube.Callback<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.PlayerResult>() {
                    @Override
                    public void onResult(io.github.shivytyahoo
                            .youglidetube.lite.core.Models.PlayerResult
                            result) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        showDownloadOptionsDialog(item, result);
                    }

                    @Override
                    public void onError(String message) {
                        toast("Could not load streams. " + message);
                    }
                });
    }

    private void showDownloadOptionsDialog(
            final VideoItem item,
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .PlayerResult result) {
        final java.util.List<io.github.shivytyahoo.youglidetube.lite.core
                .Models.StreamFormat> ladder = io.github.shivytyahoo
                .youglidetube.lite.core.Downloader.downloadLadder(result);
        final java.util.List<io.github.shivytyahoo.youglidetube.lite.core
                .Models.StreamFormat> audios = io.github.shivytyahoo
                .youglidetube.lite.core.DownloadsStore
                .audioOptions(result);
        if (ladder.isEmpty() && audios.isEmpty()) {
            toast("No downloadable stream for this video");
            return;
        }
        final LinearLayout box = dialogBox("Download");
        TextView note = Ui.text(this, item.title, 13,
                Ui.TEXT_SECONDARY, false);
        note.setMaxLines(2);
        box.addView(note);
        final int[] qualityIndex = {0};
        // Default to 720p-ish instead of the heaviest rung.
        for (int i = 0; i < ladder.size(); i++) {
            if (ladder.get(i).height <= 720) {
                qualityIndex[0] = i;
                break;
            }
        }
        final Button quality = dialogButton(box, "");
        final Runnable refreshQuality = new Runnable() {
            @Override
            public void run() {
                quality.setText("Quality: " + (ladder.isEmpty()
                        ? "Audio only"
                        : io.github.shivytyahoo.youglidetube.lite.core
                                .Downloader.qualityLabel(
                                        ladder.get(qualityIndex[0]))));
            }
        };
        refreshQuality.run();
        quality.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ladder.isEmpty()) {
                    qualityIndex[0] =
                            (qualityIndex[0] + 1) % ladder.size();
                    refreshQuality.run();
                }
            }
        });
        final java.util.Set<io.github.shivytyahoo.youglidetube.lite.core
                .Models.StreamFormat> chosenAudios =
                new java.util.LinkedHashSet<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.StreamFormat>();
        if (!audios.isEmpty()) {
            chosenAudios.add(audios.get(0));
        }
        for (final io.github.shivytyahoo.youglidetube.lite.core.Models
                .StreamFormat audio : audios) {
            final Button button = dialogButton(box, "");
            final Runnable refresh = new Runnable() {
                @Override
                public void run() {
                    String label = audio.audioLabel == null
                            || audio.audioLabel.isEmpty()
                            ? "Audio" : audio.audioLabel;
                    button.setText("Audio " + label + ": "
                            + (chosenAudios.contains(audio)
                                    ? "Included" : "Off"));
                }
            };
            refresh.run();
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (chosenAudios.contains(audio)) {
                        if (chosenAudios.size() <= 1
                                && !ladder.isEmpty()
                                && !ladder.get(qualityIndex[0]).hasAudio) {
                            toast("Keep at least one audio language");
                            return;
                        }
                        chosenAudios.remove(audio);
                    } else {
                        chosenAudios.add(audio);
                    }
                    refresh.run();
                }
            });
        }
        final int[] subtitleIndex = {-1};
        final Button subtitle = dialogButton(box, "");
        final Runnable refreshSubtitle = new Runnable() {
            @Override
            public void run() {
                subtitle.setText("Subtitles file: "
                        + (subtitleIndex[0] < 0
                                || result.captions.isEmpty()
                                ? "Off"
                                : captionLabel(result.captions.get(
                                        subtitleIndex[0])) + " (.srt)"));
            }
        };
        refreshSubtitle.run();
        subtitle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (result.captions.isEmpty()) {
                    toast("No subtitle tracks for this video");
                    return;
                }
                subtitleIndex[0]++;
                if (subtitleIndex[0] >= result.captions.size()) {
                    subtitleIndex[0] = -1;
                }
                refreshSubtitle.run();
            }
        });
        final Button start = dialogButton(box, "Start download");
        final android.app.AlertDialog dialog = showBoxDialog(box, quality);
        start.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                io.github.shivytyahoo.youglidetube.lite.core.Models
                        .StreamFormat video = ladder.isEmpty() ? null
                        : ladder.get(qualityIndex[0]);
                java.util.List<io.github.shivytyahoo.youglidetube.lite
                        .core.Models.StreamFormat> chosen =
                        new java.util.ArrayList<io.github.shivytyahoo
                                .youglidetube.lite.core.Models
                                .StreamFormat>(chosenAudios);
                io.github.shivytyahoo.youglidetube.lite.core.Models
                        .CaptionTrack track = subtitleIndex[0] >= 0
                        && subtitleIndex[0] < result.captions.size()
                        ? result.captions.get(subtitleIndex[0]) : null;
                boolean started = io.github.shivytyahoo.youglidetube
                        .lite.core.Downloader.startMulti(
                                MainActivity.this, item.id,
                                result.title == null
                                        || result.title.isEmpty()
                                        ? item.title : result.title,
                                video, chosen, track);
                toast(started ? "Download started"
                        : "Download could not start");
            }
        });
    }

    private static String captionLabel(io.github.shivytyahoo.youglidetube
            .lite.core.Models.CaptionTrack track) {
        String name = track.name == null ? "" : track.name;
        if (!name.isEmpty()) {
            return name + (track.autoGenerated ? " (auto)" : "");
        }
        return track.languageCode == null ? "Subtitles"
                : track.languageCode;
    }

    private void showVideoMenu(final VideoItem item) {
        java.util.List<String> labels = new java.util.ArrayList<String>();
        labels.add("Play next");
        labels.add("Add to queue");
        labels.add("Watch Later");
        labels.add("Save to playlist");
        labels.add("Download with options");
        if (!item.channelId.isEmpty()) {
            labels.add(io.github.shivytyahoo.youglidetube.lite.core
                    .AutoDownloads.isEnabled(this, item.channelId)
                    ? "Auto-download channel: On"
                    : "Auto-download channel: Off");
        }
        labels.add("Submit SponsorBlock segment");
        labels.add("Open channel");
        if (mode == MODE_HISTORY) {
            labels.add("Remove from history");
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        TextView heading = Ui.text(this, item.title, 17, Ui.TEXT, true);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(heading);
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(box);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(scroll)
                        .create();
        Button first = null;
        for (int i = 0; i < labels.size(); i++) {
            final String label = labels.get(i);
            Button button = Ui.button(this, label);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 10), 0, 0);
            box.addView(button, params);
            if (first == null) {
                first = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    if ("Play next".equals(label)) {
                        io.github.shivytyahoo.youglidetube.lite.core.QueueStore
                                .playNext(MainActivity.this, item);
                        toast("Playing next");
                    } else if ("Add to queue".equals(label)) {
                        io.github.shivytyahoo.youglidetube.lite.core.QueueStore
                                .add(MainActivity.this, item);
                        toast("Added to queue");
                    } else if ("Watch Later".equals(label)) {
                        boolean saved = io.github.shivytyahoo.youglidetube.lite
                                .core.LibraryStore.toggleWatchLater(
                                        MainActivity.this, item);
                        toast(saved ? "Saved to Watch Later"
                                : "Removed from Watch Later");
                    } else if ("Save to playlist".equals(label)) {
                        showSaveToPlaylist(item);
                    } else if ("Download with options".equals(label)) {
                        showDownloadOptions(item);
                    } else if (label.startsWith(
                            "Auto-download channel")) {
                        boolean on = !io.github.shivytyahoo.youglidetube
                                .lite.core.AutoDownloads.isEnabled(
                                        MainActivity.this,
                                        item.channelId);
                        io.github.shivytyahoo.youglidetube.lite.core
                                .AutoDownloads.setEnabled(
                                        MainActivity.this,
                                        item.channelId, item.channel, on);
                        toast(on ? "New uploads from " + item.channel
                                        + " will download automatically"
                                : "Auto-download off for "
                                        + item.channel);
                    } else if ("Submit SponsorBlock segment"
                            .equals(label)) {
                        showSubmitSegmentDialog(item);
                    } else if ("Remove from history".equals(label)) {
                        removeHistoryItem(item);
                    } else if (!item.channelId.isEmpty()) {
                        openChannel(item);
                    } else {
                        toast("Channel page is not available for this video");
                    }
                }
            });
        }
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        if (first != null) {
            first.requestFocus();
        }
    }

    /** Save picker: existing playlists + New, result honoured. */
    private void showSaveToPlaylist(final VideoItem item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Save to playlist", 18, Ui.TEXT, true));
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(box);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(scroll)
                        .create();
        java.util.List<io.github.shivytyahoo.youglidetube.lite.core
                .LibraryStore.Playlist> playlists = io.github.shivytyahoo
                .youglidetube.lite.core.LibraryStore.userPlaylists(this);
        Button first = null;
        for (final io.github.shivytyahoo.youglidetube.lite.core
                .LibraryStore.Playlist playlist : playlists) {
            boolean contains = io.github.shivytyahoo.youglidetube.lite.core
                    .LibraryStore.contains(this, playlist.id, item.id);
            Button button = Ui.buttonWithIcon(this,
                    playlist.name + (contains ? "  (saved)" : ""),
                    contains ? IconButton.CHECK : IconButton.PLAYLIST);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(button, params);
            if (first == null) {
                first = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    boolean added = io.github.shivytyahoo.youglidetube.lite
                            .core.LibraryStore.addVideo(MainActivity.this,
                                    playlist.id, item);
                    toast(added ? "Saved to " + playlist.name
                            : "Already in " + playlist.name);
                }
            });
        }
        Button create = Ui.buttonWithIcon(this, "New playlist",
                IconButton.PLUS);
        create.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams createParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        createParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        box.addView(create, createParams);
        if (first == null) {
            first = create;
        }
        create.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showNewPlaylistName(item);
            }
        });
        if (auth.signedIn()) {
            Button createServer = Ui.buttonWithIcon(this,
                    "New account playlist", IconButton.PLUS);
            createServer.setGravity(
                    Gravity.CENTER_VERTICAL | Gravity.START);
            LinearLayout.LayoutParams serverParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            serverParams.setMargins(0, Ui.dp(this, 8), 0, 0);
            box.addView(createServer, serverParams);
            createServer.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    showNewServerPlaylistName(item);
                }
            });
        }
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        if (first != null) {
            first.requestFocus();
        }
    }

    private void showNewPlaylistName(final VideoItem item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "New playlist", 18, Ui.TEXT, true));
        final EditText field = new EditText(this);
        field.setHint("Playlist name");
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 12));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 420 : 280),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        box.addView(field, fieldParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box).create();
        Button create = Ui.button(this, "Create and save");
        box.addView(create);
        create.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String name = field.getText().toString().trim();
                if (name.isEmpty()) {
                    toast("Give the playlist a name");
                    field.requestFocus();
                    return;
                }
                Ui.safeDismiss(dialog);
                io.github.shivytyahoo.youglidetube.lite.core.LibraryStore
                        .Playlist playlist = io.github.shivytyahoo
                        .youglidetube.lite.core.LibraryStore
                        .createPlaylist(MainActivity.this, name);
                if (playlist == null) {
                    toast("Playlist limit reached");
                    return;
                }
                boolean added = io.github.shivytyahoo.youglidetube.lite.core
                        .LibraryStore.addVideo(MainActivity.this,
                                playlist.id, item);
                toast(added ? "Saved to " + playlist.name
                        : "Playlist created, but the video was not saved");
            }
        });
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        field.requestFocus();
        showKeyboard(field);
    }

    /** Create an account playlist (name + privacy) and save into it. */
    private void showNewServerPlaylistName(final VideoItem item) {
        LinearLayout box = dialogBox("New account playlist");
        final EditText field = new EditText(this);
        field.setHint("Playlist name");
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 12));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 420 : 280),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        box.addView(field, fieldParams);
        final String[] privacy = {"PRIVATE"};
        final Button privacyButton = dialogButton(box,
                "Privacy: Private");
        privacyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                privacy[0] = "PRIVATE".equals(privacy[0]) ? "UNLISTED"
                        : "UNLISTED".equals(privacy[0]) ? "PUBLIC"
                                : "PRIVATE";
                privacyButton.setText("Privacy: "
                        + privacy[0].charAt(0)
                        + privacy[0].substring(1).toLowerCase(
                                java.util.Locale.US));
            }
        });
        final Button create = dialogButton(box, "Create and save");
        final android.app.AlertDialog dialog = showBoxDialog(box, null);
        create.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String name = field.getText().toString().trim();
                if (name.isEmpty()) {
                    toast("Give the playlist a name");
                    field.requestFocus();
                    return;
                }
                Ui.safeDismiss(dialog);
                toast("Creating playlist...");
                io.github.shivytyahoo.youglidetube.lite.core.LibraryStore
                        .createServerPlaylist(MainActivity.this, name,
                                privacy[0], item.id,
                                new io.github.shivytyahoo.youglidetube
                                        .lite.core.LibraryStore
                                        .Callback<String>() {
                                    @Override
                                    public void onResult(String id) {
                                        toast("Saved to " + name);
                                    }

                                    @Override
                                    public void onError(String message) {
                                        toast(message);
                                    }
                                });
            }
        });
        field.requestFocus();
        showKeyboard(field);
    }

    private void toast(String message) {
        Ui.safeToast(MainActivity.this, message, android.widget.Toast.LENGTH_SHORT);
    }

    /** Async results may only move focus the user has not parked. */
    private boolean mayMoveFocus() {
        View focus = getCurrentFocus();
        return focus == null || !focus.isShown()
                || !focus.isAttachedToWindow() || focus == focusInvoker;
    }

    private void focusGridIfAllowed() {
        if (tv && (mayMoveFocus() || getCurrentFocus() == grid)) {
            grid.requestFocus();
        }
    }

    private static boolean isDescendantOf(View view, View ancestor) {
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

    private void showKeyboard(final EditText field) {
        if (!tv) {
            return;
        }
        field.post(new Runnable() {
            @Override
            public void run() {
                field.requestFocus();
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager)
                                getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(field,
                            android.view.inputmethod
                                    .InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    /**
     * After an append/error the user may already sit at the bottom,
     * so no scroll event will fire again. Re-invoke load-more while
     * still near the end, bounded against dead continuations and
     * pages of duplicates.
     */
    private void maybeLoadMoreAgain(boolean freshAppended) {
        if (freshAppended) {
            loadMoreRetries = 0;
        }
        if (continuation == null || loadingMore || loading
                || loadMoreRetries >= 3) {
            return;
        }
        android.widget.AbsListView active = mode == MODE_NOTIF
                ? notifList : grid;
        if (active == null || active.getAdapter() == null) {
            return;
        }
        int total = active.getAdapter().getCount();
        int threshold = mode == MODE_NOTIF ? 4 : 8;
        if (total >= MAX_ITEMS
                || active.getLastVisiblePosition()
                        < total - threshold) {
            return;
        }
        loadMoreRetries++;
        if (freshAppended) {
            loadMore();
        } else {
            final int seq = loadSeq;
            final int forMode = mode;
            active.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !isDestroyed()
                            && seq == loadSeq && mode == forMode
                            && continuation != null && !loadingMore) {
                        loadMore();
                    }
                }
            }, 800);
        }
    }

    private void loadMoreFailed(String token) {
        continuation = token;
        if (loadMoreRetries >= 3) {
            toast("Could not load more.");
        } else {
            maybeLoadMoreAgain(false);
        }
    }

    private void loadHome() {
        final int seq = ++loadSeq;
        focusInvoker = getCurrentFocus();
        loadMoreRetries = 0;
        hideSuggestions();
        setMode(MODE_HOME, "Home");
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadHome();
            }
        };
        if (!auth.signedIn()) {
            headerTitle.setText(io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.greeting());
        }
        showLoading(true);
        if (auth.signedIn()) {
            // Signed-in Home is the server feed only: no guest/seed
            // fallback, an honest error + Retry instead.
            loadSignedHome(seq, 0);
            return;
        }
        // Guest recommender shelves (Continue watching / Because you
        // watched / interests) ride on top of the guest feed.
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .guestShelves(this, new io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.Callback<
                        java.util.List<io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .Shelf>>() {
                    @Override
                    public void onResult(java.util.List<io.github
                            .shivytyahoo.youglidetube.lite.core
                            .DiscoveryApi.Shelf> shelves) {
                        if (isFinishing() || isDestroyed()
                                || seq != loadSeq || mode != MODE_HOME
                                || auth.signedIn()) {
                            return;
                        }
                        java.util.List<VideoItem> top =
                                new java.util.ArrayList<VideoItem>();
                        for (io.github.shivytyahoo.youglidetube.lite
                                .core.DiscoveryApi.Shelf shelf : shelves) {
                            top.addAll(shelf.videos);
                            if (top.size() >= 40) {
                                break;
                            }
                        }
                        if (!top.isEmpty() && adapter.getCount() > 0) {
                            adapter.prependItems(top);
                        }
                    }

                    @Override
                    public void onError(String message) {
                    }
                });
        final java.util.List<String> interests = io.github.shivytyahoo
                .youglidetube.lite.core.SystemExtras.interests(this);
        InnerTube.home(History.ids(this), new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                if (isFinishing() || isDestroyed() || seq != loadSeq) { return; }
                if (interests.isEmpty()) {
                    showHomePage(seq, page);
                } else {
                    mergeInterestSeeds(seq, page, interests);
                }
            }

            @Override
            public void onError(String message) {
                if (seq != loadSeq) { return; }
                if (!interests.isEmpty()) {
                    mergeInterestSeeds(seq, new Page(), interests);
                    return;
                }
                showLoading(false);
                showMessage("Could not load videos.\n" + message, true);
            }
        });
    }

    private void showHomePage(int seq, Page page) {
        if (seq != loadSeq) {
            return;
        }
        showLoading(false);
        continuation = page.continuation;
        adapter.setItems(page.videos);
        grid.setSelection(0);
        if (page.videos.isEmpty()) {
            showMessage("No videos returned yet.", true);
        } else {
            messageBox.setVisibility(View.GONE);
            focusGridIfAllowed();
        }
    }

    /** Guest seeds include the onboarding interests the user picked. */
    private void mergeInterestSeeds(final int seq, final Page base,
                                    java.util.List<String> interests) {
        final java.util.List<String> seeds =
                new java.util.ArrayList<String>();
        for (String interest : interests) {
            if (interest != null && !interest.trim().isEmpty()
                    && seeds.size() < 3) {
                seeds.add(interest.trim() + " videos");
            }
        }
        if (seeds.isEmpty()) {
            showHomePage(seq, base);
            return;
        }
        final int[] remaining = new int[]{seeds.size()};
        final java.util.List<VideoItem> extra =
                new java.util.ArrayList<VideoItem>();
        for (String seed : seeds) {
            InnerTube.search(seed, null, new InnerTube.Callback<Page>() {
                @Override
                public void onResult(Page page) {
                    synchronized (extra) {
                        extra.addAll(page.videos);
                    }
                    finish();
                }

                @Override
                public void onError(String message) {
                    finish();
                }

                private void finish() {
                    boolean last;
                    synchronized (extra) {
                        last = --remaining[0] == 0;
                    }
                    if (!last || seq != loadSeq || isFinishing()
                            || isDestroyed()) {
                        return;
                    }
                    java.util.Set<String> seen =
                            new java.util.HashSet<String>();
                    java.util.List<VideoItem> merged =
                            new java.util.ArrayList<VideoItem>();
                    // Interleave interest picks with the guest feed.
                    int i = 0;
                    while (merged.size() < 80
                            && (i < extra.size() || i < base.videos.size())) {
                        if (i < extra.size()
                                && seen.add(extra.get(i).id)) {
                            merged.add(extra.get(i));
                        }
                        if (i < base.videos.size()
                                && seen.add(base.videos.get(i).id)) {
                            merged.add(base.videos.get(i));
                        }
                        i++;
                    }
                    Page page = new Page();
                    page.videos.addAll(merged);
                    page.continuation = base.continuation;
                    showHomePage(seq, page);
                }
            });
        }
    }

    private void loadSignedHome(final int seq, final int attempt) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    org.json.JSONObject extra = new org.json.JSONObject();
                    extra.put("browseId", "FEwhat_to_watch");
                    org.json.JSONObject root = InnerTube.signedPost(
                            "browse", extra);
                    final Page page = parseBrowsePage(root);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()
                                    || seq != loadSeq) {
                                return;
                            }
                            if (page.videos.isEmpty() && attempt == 0) {
                                loadSignedHome(seq, 1);
                                return;
                            }
                            if (page.videos.isEmpty()) {
                                showLoading(false);
                                showMessage("Your Home feed came back "
                                        + "empty. Check the connection "
                                        + "and retry.", true);
                                return;
                            }
                            showHomePage(seq, page);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != loadSeq || isFinishing()
                                    || isDestroyed()) {
                                return;
                            }
                            if (attempt == 0) {
                                loadSignedHome(seq, 1);
                                return;
                            }
                            showLoading(false);
                            showMessage("Could not load your Home feed.\n"
                                    + e.getMessage(), true);
                        }
                    });
                }
            }
        }, "lite-signed-home").start();
    }

    private void loadSearch(final String text) {
        final int seq = ++loadSeq;
        focusInvoker = getCurrentFocus();
        loadMoreRetries = 0;
        query = text;
        topicBrowsing = false;
        selectedTopic = "";
        hideSuggestions();
        if (searchRowView != null) {
            searchRowView.setVisibility(View.GONE);
        }
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                .rememberQuery(this, text);
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadSearch(text);
            }
        };
        setMode(MODE_SEARCH, "Search: " + text);
        showLoading(true);
        // Always the rich search: channels/playlists/Shorts shelves
        // ride along with the videos, filters or not.
        loadFilteredSearch(text, null, false, seq);
    }

    private void loadMore() {
        if (loadingMore) {
            return;
        }
        final int seq = loadSeq;
        final int forMode = mode;
        if (forMode == MODE_NOTIF) {
            if (continuation != null) {
                loadMoreNotifications(seq, continuation);
            }
            return;
        }
        if (continuation == null) {
            return;
        }
        loadingMore = true;
        final String token = continuation;
        continuation = null;
        if (forMode == MODE_SEARCH && !topicBrowsing) {
            loadFilteredSearch(query, token, true, seq);
            return;
        }
        if (forMode == MODE_HISTORY) {
            loadMoreHistory(seq, token);
            return;
        }
        if ((forMode == MODE_HOME || forMode == MODE_SUBS)
                && auth.signedIn()) {
            loadBrowseContinuation(seq, forMode, token);
            return;
        }
        if (forMode == MODE_HOME && !auth.signedIn()) {
            java.util.List<String> seeds = new java.util.ArrayList<String>(
                    io.github.shivytyahoo.youglidetube.lite.core.SystemExtras
                            .interests(this));
            seeds.add("music videos");
            seeds.add("cricket highlights");
            seeds.add("comedy videos");
            seeds.add("movie trailers");
            seeds.add("news today");
            String seed = seeds.get((adapter.getCount() / 20
                    + loadMoreRetries) % seeds.size());
            if (!seed.endsWith("videos") && !seed.contains(" ")) {
                seed = seed + " videos";
            }
            InnerTube.search(seed, null, new InnerTube.Callback<Page>() {
                @Override
                public void onResult(Page page) {
                    loadingMore = false;
                    if (isFinishing() || isDestroyed() || seq != loadSeq
                            || mode != forMode) {
                        return;
                    }
                    java.util.List<VideoItem> fresh =
                            dedupeFresh(page.videos);
                    adapter.addItems(fresh);
                    // A seed page of duplicates must not end the
                    // feed while a continuation exists.
                    continuation = token;
                    maybeLoadMoreAgain(!fresh.isEmpty());
                }

                @Override
                public void onError(String message) {
                    loadingMore = false;
                    if (seq == loadSeq && mode == forMode) {
                        loadMoreFailed(token);
                    }
                }
            });
            return;
        }
        InnerTube.search(query, token, new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                loadingMore = false;
                if (isFinishing() || isDestroyed() || seq != loadSeq
                        || mode != forMode) {
                    return;
                }
                continuation = page.continuation;
                java.util.List<VideoItem> fresh =
                        dedupeFresh(page.videos);
                adapter.addItems(fresh);
                maybeLoadMoreAgain(!fresh.isEmpty());
            }

            @Override
            public void onError(String message) {
                loadingMore = false;
                if (seq == loadSeq && mode == forMode) {
                    loadMoreFailed(token);
                }
            }
        });
    }

    private java.util.List<VideoItem> dedupeFresh(
            java.util.List<VideoItem> incoming) {
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (int i = 0; i < adapter.getCount(); i++) {
            seen.add(adapter.getItem(i).id);
        }
        java.util.List<VideoItem> fresh =
                new java.util.ArrayList<VideoItem>();
        for (VideoItem item : incoming) {
            if (item.id != null && seen.add(item.id)) {
                fresh.add(item);
            }
        }
        return fresh;
    }

    /** Home/Subscriptions browse continuation (signed-in). */
    private void loadBrowseContinuation(final int seq, final int forMode,
                                        final String token) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    org.json.JSONObject extra = new org.json.JSONObject();
                    extra.put("continuation", token);
                    org.json.JSONObject root = InnerTube.signedPost(
                            "browse", extra);
                    final Page page = parseBrowsePage(root);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            loadingMore = false;
                            if (isFinishing() || isDestroyed()
                                    || seq != loadSeq || mode != forMode) {
                                return;
                            }
                            continuation = page.continuation;
                            java.util.List<VideoItem> fresh =
                                    dedupeFresh(page.videos);
                            adapter.addItems(fresh);
                            maybeLoadMoreAgain(!fresh.isEmpty());
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            loadingMore = false;
                            if (seq == loadSeq && mode == forMode) {
                                loadMoreFailed(token);
                            }
                        }
                    });
                }
            }
        }, "lite-browse-more").start();
    }

    private void loadFilteredSearch(String text, final String token,
                                    final boolean append, final int seq) {
        final int forMode = MODE_SEARCH;
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi.search(
                text, searchFilter, token,
                new InnerTube.Callback<io.github.shivytyahoo.youglidetube.lite
                        .core.SearchApi.Result>() {
                    @Override
                    public void onResult(io.github.shivytyahoo.youglidetube
                                                 .lite.core.SearchApi.Result
                                                 result) {
                        if (append) {
                            loadingMore = false;
                        }
                        if (isFinishing() || isDestroyed()
                                || seq != loadSeq || mode != forMode) {
                            return;
                        }
                        showLoading(false);
                        continuation = result.page.continuation;
                        java.util.List<VideoItem> videos =
                                new java.util.ArrayList<VideoItem>(
                                        result.page.videos);
                        if (videos.isEmpty()) {
                            videos.addAll(result.shorts);
                        }
                        boolean fresh = true;
                        if (append) {
                            java.util.List<VideoItem> deduped =
                                    dedupeFresh(videos);
                            fresh = !deduped.isEmpty();
                            adapter.addItems(deduped);
                        } else {
                            adapter.setItems(videos);
                            grid.setSelection(0);
                            showMixedShelf(result);
                        }
                        if (!append && videos.isEmpty()
                                && result.channels.isEmpty()
                                && result.playlists.isEmpty()) {
                            showMessage("No results for \"" + query + "\"",
                                    false);
                        } else if (!append) {
                            messageBox.setVisibility(View.GONE);
                            if (!videos.isEmpty()) {
                                focusGridIfAllowed();
                            } else if (tv && mayMoveFocus()) {
                                // Only channels/playlists: land on
                                // the mixed shelf, not an empty grid.
                                View shelf = Ui.firstFocusable(modeBar);
                                if (shelf != null) {
                                    shelf.requestFocus();
                                }
                            }
                        } else {
                            maybeLoadMoreAgain(fresh);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (append) {
                            loadingMore = false;
                        }
                        if (seq != loadSeq || mode != forMode) {
                            return;
                        }
                        showLoading(false);
                        if (append) {
                            loadMoreFailed(token);
                        } else {
                            showMessage("Search failed.\n" + message, true);
                        }
                    }
                });
    }

    /** Channel / playlist / Shorts shelves above mixed search results. */
    private void showMixedShelf(io.github.shivytyahoo.youglidetube.lite
            .core.SearchApi.Result result) {
        if (modeBar == null) {
            return;
        }
        modeBar.removeAllViews();
        boolean any = !result.channels.isEmpty()
                || !result.playlists.isEmpty() || !result.shorts.isEmpty();
        modeBar.setVisibility(any ? View.VISIBLE : View.GONE);
        if (!any) {
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 4),
                Ui.dp(this, 4), Ui.dp(this, 4));
        for (final io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                .ChannelResult channel : result.channels) {
            Button chip = Ui.button(this, "Channel: " + channel.name);
            chip.setBackground(Ui.chipBackground(this, false));
            chip.setTextColor(Ui.TEXT);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setMaxWidth(Ui.dp(this, tv ? 360 : 240));
            LinearLayout.LayoutParams params = wrap();
            params.setMargins(0, 0, Ui.dp(this, 8), 0);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent intent = new Intent(MainActivity.this,
                            ChannelActivity.class);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID,
                            channel.id);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME,
                            channel.name);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                            channel.avatarUrl);
                    startActivity(intent);
                }
            });
            row.addView(chip, params);
        }
        for (final io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                .PlaylistResult playlist : result.playlists) {
            Button chip = Ui.button(this, "Playlist: " + playlist.title);
            chip.setBackground(Ui.chipBackground(this, false));
            chip.setTextColor(Ui.TEXT);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setMaxWidth(Ui.dp(this, tv ? 360 : 240));
            LinearLayout.LayoutParams params = wrap();
            params.setMargins(0, 0, Ui.dp(this, 8), 0);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent intent = new Intent(MainActivity.this,
                            PlaylistActivity.class);
                    intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_ID,
                            playlist.id);
                    intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_TITLE,
                            playlist.title);
                    intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_THUMB,
                            playlist.thumbUrl);
                    intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_COUNT,
                            playlist.countText);
                    intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_CHANNEL,
                            playlist.channel);
                    startActivity(intent);
                }
            });
            row.addView(chip, params);
        }
        int shortsShown = 0;
        for (final VideoItem shortItem : result.shorts) {
            if (shortsShown++ >= 6) {
                break;
            }
            Button chip = Ui.button(this, "Short: " + shortItem.title);
            chip.setBackground(Ui.chipBackground(this, false));
            chip.setTextColor(Ui.TEXT);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setMaxWidth(Ui.dp(this, tv ? 360 : 240));
            LinearLayout.LayoutParams params = wrap();
            params.setMargins(0, 0, Ui.dp(this, 8), 0);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openShorts(shortItem);
                }
            });
            row.addView(chip, params);
        }
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(row);
        modeBar.addView(scroll);
    }

    private void updateFilterIndicator() {
        int active = searchFilter.activeCount();
        if (filterBadge != null) {
            filterBadge.setText(String.valueOf(active));
            filterBadge.setVisibility(active > 0
                    ? View.VISIBLE : View.GONE);
        }
        if (filtersButton != null) {
            filtersButton.setTint(active > 0 ? Ui.ACCENT : Ui.TEXT);
            filtersButton.setContentDescription(active > 0
                    ? "Filters, " + active + " active" : "Filters");
        }
    }

    private void showSearchFilters() {
        showSearchFilters(false);
    }

    private void showSearchFilters(final boolean fromSearchDialog) {
        final io.github.shivytyahoo.youglidetube.lite.core.SearchApi.Filter f =
                searchFilter;
        String[] typeNames = {"All", "Videos", "Shorts", "Channels",
                "Playlists", "Movies", "Live"};
        final int[] typeValues = {
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_ANY,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_VIDEO,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_SHORTS,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_CHANNEL,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_PLAYLIST,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_MOVIE,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.TYPE_LIVE};
        String[] durationNames = {"Any length", "Under 3 min", "3-20 min",
                "Over 20 min"};
        final int[] durationValues = {
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.DURATION_ANY,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DURATION_UNDER_3_MIN,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DURATION_3_TO_20_MIN,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DURATION_OVER_20_MIN};
        String[] dateNames = {"Any time", "Last hour", "Today", "This week",
                "This month", "This year"};
        final int[] dateValues = {
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.DATE_ANY,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DATE_LAST_HOUR,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.DATE_TODAY,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DATE_THIS_WEEK,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DATE_THIS_MONTH,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .DATE_THIS_YEAR};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Search filters", 20, Ui.TEXT, true));
        final TextView activeLabel = Ui.text(this, "", 13,
                Ui.TEXT_SECONDARY, false);
        box.addView(activeLabel);
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(box);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(scroll)
                        .create();
        final java.util.List<Runnable> refreshers =
                new java.util.ArrayList<Runnable>();
        final Runnable refreshActive = new Runnable() {
            @Override
            public void run() {
                int active = f.activeCount();
                activeLabel.setText(active == 0 ? "No filters active"
                        : active + (active == 1 ? " filter active"
                                : " filters active"));
                updateFilterIndicator();
            }
        };
        refreshers.add(refreshActive);
        addFilterCycle(box, "Type", typeNames, typeValues,
                new FilterAccess() {
                    @Override
                    public int get() {
                        return f.type;
                    }

                    @Override
                    public void set(int value) {
                        f.type = value;
                    }
                }, refreshers, refreshActive);
        addFilterCycle(box, "Duration", durationNames, durationValues,
                new FilterAccess() {
                    @Override
                    public int get() {
                        return f.duration;
                    }

                    @Override
                    public void set(int value) {
                        f.duration = value;
                    }
                }, refreshers, refreshActive);
        addFilterCycle(box, "Uploaded", dateNames, dateValues,
                new FilterAccess() {
                    @Override
                    public int get() {
                        return f.uploadDate;
                    }

                    @Override
                    public void set(int value) {
                        f.uploadDate = value;
                    }
                }, refreshers, refreshActive);
        final Button sort = Ui.button(this, "");
        LinearLayout.LayoutParams sortParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sortParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(sort, sortParams);
        refreshers.add(new Runnable() {
            @Override
            public void run() {
                sort.setText("Sort: " + (f.sort
                        == io.github.shivytyahoo.youglidetube.lite.core
                                .SearchApi.SORT_VIEW_COUNT
                        ? "View count" : "Relevance"));
            }
        });
        View.OnClickListener sortClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                f.sort = f.sort == io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.SORT_VIEW_COUNT
                        ? io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                                .SORT_RELEVANCE
                        : io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                                .SORT_VIEW_COUNT;
                for (Runnable refresh : refreshers) {
                    refresh.run();
                }
            }
        };
        sort.setOnClickListener(sortClick);
        sort.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                                || keyCode
                                        == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    sortClick.onClick(v);
                    return true;
                }
                return false;
            }
        });
        final String[] featureNames = {"HD", "4K", "HDR", "Subtitles"};
        final int[] featureValues = {
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.FEATURE_HD,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.FEATURE_4K,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi.FEATURE_HDR,
                io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .FEATURE_SUBTITLES};
        for (int i = 0; i < featureNames.length; i++) {
            final int feature = featureValues[i];
            final String name = featureNames[i];
            final Button toggle = Ui.button(this, "");
            LinearLayout.LayoutParams toggleParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            toggleParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            box.addView(toggle, toggleParams);
            refreshers.add(new Runnable() {
                @Override
                public void run() {
                    toggle.setText(name + ": "
                            + (f.features.contains(feature) ? "On" : "Off"));
                }
            });
            toggle.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!f.features.remove(feature)) {
                        f.features.add(feature);
                    }
                    for (Runnable refresh : refreshers) {
                        refresh.run();
                    }
                }
            });
            toggle.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode,
                                     KeyEvent event) {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) {
                        return false;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        f.features.remove(feature);
                    } else if (keyCode
                            == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        f.features.add(feature);
                    } else {
                        return false;
                    }
                    for (Runnable refresh : refreshers) {
                        refresh.run();
                    }
                    return true;
                }
            });
        }
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button clear = Ui.button(this, "Clear filters");
        actions.addView(clear);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                f.type = io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.TYPE_ANY;
                f.duration = io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.DURATION_ANY;
                f.uploadDate = io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.DATE_ANY;
                f.sort = io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.SORT_RELEVANCE;
                f.features.clear();
                for (Runnable refresh : refreshers) {
                    refresh.run();
                }
                toast("Filters cleared");
            }
        });
        Button apply = Ui.buttonWithIcon(this, "Apply", IconButton.CHECK);
        LinearLayout.LayoutParams applyParams = wrap();
        applyParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        actions.addView(apply, applyParams);
        LinearLayout.LayoutParams actionsParams = wrap();
        actionsParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        box.addView(actions, actionsParams);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Only what the user typed in the field that opened
                // filters; never a stale earlier query.
                String text = fromSearchDialog ? searchDraft
                        : searchField != null
                                ? searchField.getText().toString()
                                        .trim() : "";
                if (text.isEmpty()) {
                    toast("Type a search first, then apply filters");
                    if (fromSearchDialog) {
                        Ui.safeDismiss(dialog);
                        showSearchDialog(searchDraft);
                    }
                    return;
                }
                searchDraft = text;
                Ui.safeDismiss(dialog);
                updateFilterIndicator();
                loadSearch(text);
            }
        });
        if (fromSearchDialog) {
            dialog.setOnCancelListener(
                    new android.content.DialogInterface
                            .OnCancelListener() {
                        @Override
                        public void onCancel(
                                android.content.DialogInterface d) {
                            // Back from filters: return to search
                            // with the typed query intact.
                            showSearchDialog(searchDraft);
                        }
                    });
        }
        for (Runnable refresh : refreshers) {
            refresh.run();
        }
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
    }

    private interface FilterAccess {
        int get();

        void set(int value);
    }

    private void addFilterCycle(LinearLayout box, final String label,
                                final String[] names, final int[] values,
                                final FilterAccess access,
                                java.util.List<Runnable> refreshers,
                                final Runnable onChange) {
        final int[] index = new int[]{0};
        for (int i = 0; i < values.length; i++) {
            if (values[i] == access.get()) {
                index[0] = i;
            }
        }
        final Button button = Ui.button(this, "");
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(button, params);
        refreshers.add(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < values.length; i++) {
                    if (values[i] == access.get()) {
                        index[0] = i;
                    }
                }
                button.setText(label + ": " + names[index[0]]);
            }
        });
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                index[0] = (index[0] + 1) % values.length;
                access.set(values[index[0]]);
                button.setText(label + ": " + names[index[0]]);
                onChange.run();
            }
        });
        button.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) {
                    return false;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    index[0] = (index[0] - 1 + values.length)
                            % values.length;
                } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    index[0] = (index[0] + 1) % values.length;
                } else {
                    return false;
                }
                access.set(values[index[0]]);
                button.setText(label + ": " + names[index[0]]);
                onChange.run();
                return true;
            }
        });
    }

    private void loadHistory() {
        final int seq = ++loadSeq;
        focusInvoker = getCurrentFocus();
        loadMoreRetries = 0;
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadHistory();
            }
        };
        setMode(MODE_HISTORY, "History");
        java.util.List<VideoItem> local = History.list(this);
        for (VideoItem item : local) {
            if (item.durationMs > 0 && item.positionMs > 0) {
                int percent = (int) Math.min(100,
                        item.positionMs * 100 / item.durationMs);
                item.meta = "Watched " + percent + "%";
            }
        }
        adapter.setItems(local);
        grid.setSelection(0);
        if (!auth.signedIn()) {
            showLoading(false);
            if (local.isEmpty()) {
                showMessage("Nothing watched yet.\n"
                        + "Videos you play will show up here.", false);
            } else {
                messageBox.setVisibility(View.GONE);
                focusGridIfAllowed();
            }
            return;
        }
        showLoading(local.isEmpty());
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchServerHistory(this, null,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .ServerHistory>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.AccountExtras
                                                         .ServerHistory result) {
                                if (isFinishing() || isDestroyed()
                                        || seq != loadSeq
                                        || mode != MODE_HISTORY) {
                                    return;
                                }
                                showLoading(false);
                                historyClearToken = result.clearToken;
                                continuation = result.page.continuation;
                                // Merge without duplicates; local
                                // progress rows win.
                                adapter.addItems(
                                        dedupeFresh(result.page.videos));
                                if (adapter.getCount() == 0) {
                                    showMessage("Nothing watched yet.\n"
                                            + "Videos you play will show "
                                            + "up here.", false);
                                } else {
                                    messageBox.setVisibility(View.GONE);
                                    focusGridIfAllowed();
                                }
                            }

                            @Override
                            public void onError(String message) {
                                if (seq != loadSeq
                                        || mode != MODE_HISTORY) {
                                    return;
                                }
                                showLoading(false);
                                if (adapter.getCount() == 0) {
                                    showMessage("Could not load account "
                                            + "history.\n" + message, true);
                                } else {
                                    toast("Account history could not load");
                                }
                            }
                        });
    }

    private void loadMoreHistory(final int seq, final String token) {
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchServerHistory(this, token,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .ServerHistory>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.AccountExtras
                                                         .ServerHistory result) {
                                loadingMore = false;
                                if (isFinishing() || isDestroyed()
                                        || seq != loadSeq
                                        || mode != MODE_HISTORY) {
                                    return;
                                }
                                continuation = result.page.continuation;
                                java.util.List<VideoItem> fresh =
                                        dedupeFresh(result.page.videos);
                                adapter.addItems(fresh);
                                maybeLoadMoreAgain(!fresh.isEmpty());
                            }

                            @Override
                            public void onError(String message) {
                                loadingMore = false;
                                if (seq == loadSeq
                                        && mode == MODE_HISTORY) {
                                    loadMoreFailed(token);
                                }
                            }
                        });
    }

    private void removeHistoryItem(VideoItem item) {
        History.remove(this, item.id);
        io.github.shivytyahoo.youglidetube.lite.core.LibraryStore
                .removeHistoryItem(this, item.id);
        java.util.List<VideoItem> kept =
                new java.util.ArrayList<VideoItem>();
        for (int i = 0; i < adapter.getCount(); i++) {
            if (!item.id.equals(adapter.getItem(i).id)) {
                kept.add(adapter.getItem(i));
            }
        }
        adapter.setItems(kept);
        toast("Removed from history");
        if (kept.isEmpty()) {
            showMessage("Nothing watched yet.", false);
        }
    }

    private void confirmClearHistory() {
        showConfirm("Clear watch history?",
                "This clears history on this device"
                        + (auth.signedIn()
                                ? " and your account history." : "."),
                "Clear history", new Runnable() {
                    @Override
                    public void run() {
                        History.clear(MainActivity.this);
                        io.github.shivytyahoo.youglidetube.lite.core
                                .LibraryStore.clearHistory(MainActivity.this);
                        adapter.setItems(
                                new java.util.ArrayList<VideoItem>());
                        continuation = null;
                        if (auth.signedIn()
                                && !historyClearToken.isEmpty()) {
                            io.github.shivytyahoo.youglidetube.lite.core
                                    .AccountExtras.clearServerHistory(
                                            MainActivity.this,
                                            historyClearToken,
                                            new InnerTube.Callback<Boolean>() {
                                                @Override
                                                public void onResult(
                                                        Boolean ok) {
                                                    toast(Boolean.TRUE
                                                            .equals(ok)
                                                            ? "History cleared"
                                                            : "Device history "
                                                                    + "cleared");
                                                }

                                                @Override
                                                public void onError(
                                                        String message) {
                                                    toast("Device history "
                                                            + "cleared; account "
                                                            + "history was not");
                                                }
                                            });
                            historyClearToken = "";
                        } else {
                            toast("History cleared");
                        }
                        showMessage("Nothing watched yet.", false);
                    }
                });
    }

    private void showConfirm(String title, String body, String confirmLabel,
                             final Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 19, Ui.TEXT, true));
        TextView bodyView = Ui.text(this, body, 14, Ui.TEXT_SECONDARY,
                false);
        LinearLayout.LayoutParams bodyParams = wrap();
        bodyParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        box.addView(bodyView, bodyParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button cancel = Ui.button(this, "Cancel");
        row.addView(cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        Button confirm = Ui.button(this, confirmLabel);
        LinearLayout.LayoutParams confirmParams = wrap();
        confirmParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        row.addView(confirm, confirmParams);
        confirm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                action.run();
            }
        });
        box.addView(row);
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
        }
        cancel.requestFocus();
    }

    // ------------------------------------- subscriptions manage/sort (#26)

    private String subsSort() {
        return getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getString("subs_sort", "latest");
    }

    private String subsSortLabel() {
        String sort = subsSort();
        if ("name".equals(sort)) {
            return "Channel A-Z";
        }
        if ("active".equals(sort)) {
            return "Most active";
        }
        return "Latest";
    }

    private void cycleSubsSort() {
        String sort = subsSort();
        String next = "latest".equals(sort) ? "name"
                : "name".equals(sort) ? "active" : "latest";
        getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                .putString("subs_sort", next).apply();
        if (!lastSubsVideos.isEmpty()) {
            adapter.setItems(sortedSubsVideos(lastSubsVideos));
            buildSubsStrip(lastSubsVideos);
        }
        toast("Subscriptions sort: " + subsSortLabel());
    }

    /** Feed order (latest), channel A-Z, or most videos in feed. */
    private java.util.List<VideoItem> sortedSubsVideos(
            java.util.List<VideoItem> videos) {
        java.util.List<VideoItem> sorted =
                new java.util.ArrayList<VideoItem>(videos);
        String sort = subsSort();
        if ("name".equals(sort)) {
            java.util.Collections.sort(sorted,
                    new java.util.Comparator<VideoItem>() {
                        @Override
                        public int compare(VideoItem a, VideoItem b) {
                            int byChannel = safeText(a.channel)
                                    .compareToIgnoreCase(
                                            safeText(b.channel));
                            return byChannel != 0 ? byChannel
                                    : safeText(a.title)
                                            .compareToIgnoreCase(
                                                    safeText(b.title));
                        }
                    });
        } else if ("active".equals(sort)) {
            final java.util.Map<String, Integer> counts =
                    new java.util.HashMap<String, Integer>();
            for (VideoItem item : videos) {
                Integer count = counts.get(item.channelId);
                counts.put(item.channelId, count == null ? 1 : count + 1);
            }
            // Stable sort: inside one channel, feed order stays.
            java.util.Collections.sort(sorted,
                    new java.util.Comparator<VideoItem>() {
                        @Override
                        public int compare(VideoItem a, VideoItem b) {
                            Integer ca = counts.get(a.channelId);
                            Integer cb = counts.get(b.channelId);
                            return Integer.compare(cb == null ? 0 : cb,
                                    ca == null ? 0 : ca);
                        }
                    });
        }
        return sorted;
    }

    private static String safeText(String value) {
        return value == null ? "" : value;
    }

    /**
     * Manage subscriptions: every subscribed channel with open,
     * auto-download toggle and unsubscribe. The account list comes
     * from FEchannels; when that answers empty the channels in the
     * current feed stand in, so the screen is never a dead end.
     */
    private void showManageSubscriptions() {
        toast("Loading your channels...");
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .subscribedChannels(new io.github.shivytyahoo
                        .youglidetube.lite.core.DiscoveryApi.Callback<
                        java.util.List<io.github.shivytyahoo.youglidetube
                                .lite.core.DiscoveryApi
                                .SubscribedChannel>>() {
                    @Override
                    public void onResult(java.util.List<io.github
                            .shivytyahoo.youglidetube.lite.core
                            .DiscoveryApi.SubscribedChannel> channels) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (channels.isEmpty()) {
                            channels = io.github.shivytyahoo.youglidetube
                                    .lite.core.DiscoveryApi
                                    .channelsFromFeed(lastSubsVideos);
                        }
                        showManageSubscriptionsDialog(channels);
                    }

                    @Override
                    public void onError(String message) {
                        java.util.List<io.github.shivytyahoo.youglidetube
                                .lite.core.DiscoveryApi.SubscribedChannel>
                                channels = io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .channelsFromFeed(lastSubsVideos);
                        if (channels.isEmpty()) {
                            toast("Could not load channels. " + message);
                        } else {
                            showManageSubscriptionsDialog(channels);
                        }
                    }
                });
    }

    private void showManageSubscriptionsDialog(
            java.util.List<io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.SubscribedChannel> channels) {
        // Merge feed counts so "Most active" ordering is visible here.
        java.util.Map<String, Integer> counts =
                new java.util.HashMap<String, Integer>();
        for (VideoItem item : lastSubsVideos) {
            Integer count = counts.get(item.channelId);
            counts.put(item.channelId, count == null ? 1 : count + 1);
        }
        for (io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .SubscribedChannel channel : channels) {
            Integer count = counts.get(channel.id);
            channel.feedCount = count == null ? 0 : count;
        }
        String sort = subsSort();
        if ("name".equals(sort)) {
            java.util.Collections.sort(channels,
                    new java.util.Comparator<io.github.shivytyahoo
                            .youglidetube.lite.core.DiscoveryApi
                            .SubscribedChannel>() {
                        @Override
                        public int compare(io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .SubscribedChannel a, io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .SubscribedChannel b) {
                            return safeText(a.name).compareToIgnoreCase(
                                    safeText(b.name));
                        }
                    });
        } else if ("active".equals(sort)) {
            java.util.Collections.sort(channels,
                    new java.util.Comparator<io.github.shivytyahoo
                            .youglidetube.lite.core.DiscoveryApi
                            .SubscribedChannel>() {
                        @Override
                        public int compare(io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .SubscribedChannel a, io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .SubscribedChannel b) {
                            return Integer.compare(b.feedCount,
                                    a.feedCount);
                        }
                    });
        }
        final LinearLayout box = dialogBox("Manage subscriptions");
        TextView note = Ui.text(this, channels.size() + " channels - "
                + "sort: " + subsSortLabel(), 13, Ui.TEXT_SECONDARY,
                false);
        box.addView(note);
        Button first = null;
        for (final io.github.shivytyahoo.youglidetube.lite.core
                .DiscoveryApi.SubscribedChannel channel : channels) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(Ui.rounded(this, Ui.SURFACE, 12));
            int pad = Ui.dp(this, 12);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rowParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            TextView name = Ui.text(this,
                    channel.name.isEmpty() ? channel.id : channel.name,
                    16, Ui.TEXT, true);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name);
            String meta = channel.subscriberText;
            if (channel.feedCount > 0) {
                meta = (meta.isEmpty() ? "" : meta + " - ")
                        + channel.feedCount + " in feed";
            }
            if (!meta.isEmpty()) {
                row.addView(Ui.text(this, meta, 12,
                        Ui.TEXT_SECONDARY, false));
            }
            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            final Button open = Ui.button(this, "Open");
            buttons.addView(open);
            if (first == null) {
                first = open;
            }
            final Button auto = Ui.button(this, "");
            final Runnable refreshAuto = new Runnable() {
                @Override
                public void run() {
                    auto.setText("Auto-download: "
                            + (io.github.shivytyahoo.youglidetube.lite
                                    .core.AutoDownloads.isEnabled(
                                            MainActivity.this, channel.id)
                                    ? "On" : "Off"));
                }
            };
            refreshAuto.run();
            LinearLayout.LayoutParams autoParams = wrap();
            autoParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
            buttons.addView(auto, autoParams);
            final Button unsubscribe = Ui.button(this, "Unsubscribe");
            LinearLayout.LayoutParams unsubParams = wrap();
            unsubParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
            buttons.addView(unsubscribe, unsubParams);
            LinearLayout.LayoutParams buttonsParams = wrap();
            buttonsParams.setMargins(0, Ui.dp(this, 8), 0, 0);
            row.addView(buttons, buttonsParams);
            box.addView(row, rowParams);
            open.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    VideoItem asItem = new VideoItem("", "", channel.name,
                            "", "");
                    asItem.channelId = channel.id;
                    asItem.channelAvatarUrl = channel.avatarUrl;
                    openChannel(asItem);
                }
            });
            auto.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean on = !io.github.shivytyahoo.youglidetube
                            .lite.core.AutoDownloads.isEnabled(
                                    MainActivity.this, channel.id);
                    io.github.shivytyahoo.youglidetube.lite.core
                            .AutoDownloads.setEnabled(MainActivity.this,
                                    channel.id, channel.name, on);
                    refreshAuto.run();
                }
            });
            unsubscribe.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    unsubscribe.setEnabled(false);
                    unsubscribe.setText("Unsubscribing...");
                    io.github.shivytyahoo.youglidetube.lite.core
                            .EngagementApi.unsubscribe(
                                    MainActivity.this, channel.id,
                                    new InnerTube.Callback<Boolean>() {
                                        @Override
                                        public void onResult(Boolean ok) {
                                            unsubscribe.setText(
                                                    "Unsubscribed");
                                            toast("Unsubscribed from "
                                                    + channel.name);
                                        }

                                        @Override
                                        public void onError(
                                                String message) {
                                            unsubscribe.setEnabled(true);
                                            unsubscribe.setText(
                                                    "Unsubscribe");
                                            toast(message);
                                        }
                                    });
                }
            });
        }
        if (channels.isEmpty()) {
            box.addView(Ui.text(this, "No subscribed channels found.",
                    14, Ui.TEXT_SECONDARY, false));
        }
        showBoxDialog(box, first);
    }

    private void loadSubscriptions() {
        final int seq = ++loadSeq;
        focusInvoker = getCurrentFocus();
        loadMoreRetries = 0;
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadSubscriptions();
            }
        };
        setMode(MODE_SUBS, "Subscriptions");
        showLoading(true);
        InnerTube.subscriptions(new InnerTube.Callback<Page>() {
            @Override
            public void onResult(Page page) {
                if (isFinishing() || isDestroyed() || seq != loadSeq) { return; }
                showLoading(false);
                continuation = page.continuation;
                lastSubsVideos = new java.util.ArrayList<VideoItem>(
                        page.videos);
                adapter.setItems(sortedSubsVideos(page.videos));
                buildSubsStrip(page.videos);
                grid.setSelection(0);
                if (page.videos.isEmpty()) {
                    showMessage("No subscription videos yet.", true);
                } else {
                    messageBox.setVisibility(View.GONE);
                    focusGridIfAllowed();
                }
            }

            @Override
            public void onError(String message) {
                if (seq != loadSeq) { return; }
                showLoading(false);
                showMessage("Could not load subscriptions.\n" + message, true);
            }
        });
    }

    // -------------------------------------------------------- notifications

    private void loadNotifications() {
        focusInvoker = getCurrentFocus();
        loadMoreRetries = 0;
        final int gen = ++notifGen;
        loadSeq++;
        retryAction = new Runnable() {
            @Override
            public void run() {
                loadNotifications();
            }
        };
        setMode(MODE_NOTIF, "Notifications");
        notices.clear();
        if (notifAdapter != null) {
            notifAdapter.notifyDataSetChanged();
        }
        // Local new-uploads inbox first, account inbox merged after.
        for (io.github.shivytyahoo.youglidetube.lite.core.NotificationsCheck
                .InboxItem item : io.github.shivytyahoo.youglidetube.lite
                .core.NotificationsCheck.inbox(this)) {
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .Notice notice = new io.github.shivytyahoo.youglidetube
                    .lite.core.AccountExtras.Notice();
            notice.id = "local:" + item.videoId;
            notice.title = item.title;
            notice.timeText = item.channel;
            notice.videoId = item.videoId;
            notice.channelId = item.channelId;
            notice.thumbUrl = "https://i.ytimg.com/vi/" + item.videoId
                    + "/hqdefault.jpg";
            notice.read = item.read;
            notices.add(notice);
        }
        if (!auth.signedIn()) {
            showLoading(false);
            if (notifAdapter != null) {
                notifAdapter.notifyDataSetChanged();
            }
            if (notices.isEmpty()) {
                showMessage("Sign in to see your notifications.", false);
            } else {
                messageBox.setVisibility(View.GONE);
                focusFirstUnread();
            }
            applyNotifBadge(0);
            return;
        }
        showLoading(notices.isEmpty());
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchNotifications(this, null,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .NoticePage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.AccountExtras
                                                         .NoticePage page) {
                                if (isFinishing() || isDestroyed()
                                        || gen != notifGen
                                        || mode != MODE_NOTIF) {
                                    return;
                                }
                                showLoading(false);
                                continuation = page.continuation;
                                appendNotices(page.notices);
                                if (notices.isEmpty()) {
                                    showMessage("No notifications.", false);
                                } else {
                                    messageBox.setVisibility(View.GONE);
                                    focusFirstUnread();
                                }
                                refreshBadgeFromInbox();
                            }

                            @Override
                            public void onError(String message) {
                                if (gen != notifGen
                                        || mode != MODE_NOTIF) {
                                    return;
                                }
                                showLoading(false);
                                if (notices.isEmpty()) {
                                    showMessage("Could not load "
                                            + "notifications.\n" + message,
                                            true);
                                } else {
                                    toast("Account notifications "
                                            + "could not load");
                                }
                            }
                        });
    }

    private void appendNotices(java.util.List<io.github.shivytyahoo
            .youglidetube.lite.core.AccountExtras.Notice> incoming) {
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .Notice notice : notices) {
            seen.add(notice.id);
        }
        for (io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .Notice notice : incoming) {
            if (seen.add(notice.id)) {
                notices.add(notice);
            }
        }
        if (notifAdapter != null) {
            notifAdapter.notifyDataSetChanged();
        }
    }

    private void loadMoreNotifications(final int seq, final String token) {
        loadingMore = true;
        continuation = null;
        final int gen = notifGen;
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .fetchNotifications(this, token,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.AccountExtras
                                .NoticePage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.AccountExtras
                                                         .NoticePage page) {
                                loadingMore = false;
                                if (isFinishing() || isDestroyed()
                                        || gen != notifGen
                                        || mode != MODE_NOTIF) {
                                    return;
                                }
                                continuation = page.continuation;
                                int before = notices.size();
                                appendNotices(page.notices);
                                maybeLoadMoreAgain(
                                        notices.size() > before);
                            }

                            @Override
                            public void onError(String message) {
                                loadingMore = false;
                                if (gen == notifGen
                                        && mode == MODE_NOTIF) {
                                    loadMoreFailed(token);
                                }
                            }
                        });
    }

    private void focusFirstUnread() {
        if (!tv || notifList == null
                || !(mayMoveFocus()
                        || getCurrentFocus() == notifList)) {
            return;
        }
        int first = 0;
        for (int i = 0; i < notices.size(); i++) {
            if (!notices.get(i).read) {
                first = i;
                break;
            }
        }
        notifList.setSelection(first);
        notifList.requestFocus();
    }

    private void confirmClearNotifications() {
        showConfirm("Clear all notifications?",
                "This clears notifications on this device. "
                        + "Your account inbox itself is not changed.",
                "Clear all", new Runnable() {
                    @Override
                    public void run() {
                        java.util.List<io.github.shivytyahoo.youglidetube
                                .lite.core.AccountExtras.Notice> account =
                                new java.util.ArrayList<io.github.shivytyahoo
                                        .youglidetube.lite.core
                                        .AccountExtras.Notice>();
                        for (io.github.shivytyahoo.youglidetube.lite.core
                                .AccountExtras.Notice notice : notices) {
                            if (!notice.id.startsWith("local:")) {
                                account.add(notice);
                            }
                        }
                        io.github.shivytyahoo.youglidetube.lite.core
                                .AccountExtras.clearNotices(
                                        MainActivity.this, account);
                        io.github.shivytyahoo.youglidetube.lite.core
                                .NotificationsCheck.clearInbox(
                                        MainActivity.this);
                        notices.clear();
                        continuation = null;
                        if (notifAdapter != null) {
                            notifAdapter.notifyDataSetChanged();
                        }
                        applyNotifBadge(0);
                        showMessage("No notifications.", false);
                    }
                });
    }

    private android.widget.ListView buildNotifList() {
        android.widget.ListView list = new android.widget.ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(Ui.focusRing(this));
        list.setDrawSelectorOnTop(true);
        list.setFocusable(true);
        list.setPadding(Ui.dp(this, tv ? 6 : 12), Ui.dp(this, 6),
                Ui.dp(this, tv ? 6 : 12), Ui.dp(this, tv ? 24 : 36));
        list.setClipToPadding(false);
        list.setVisibility(View.GONE);
        notifAdapter = new android.widget.BaseAdapter() {
            @Override
            public int getCount() {
                return notices.size();
            }

            @Override
            public Object getItem(int position) {
                return notices.get(position);
            }

            @Override
            public long getItemId(int position) {
                return notices.get(position).id.hashCode();
            }

            @Override
            public View getView(int position, View convertView,
                                ViewGroup parent) {
                io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                        .Notice notice = notices.get(position);
                LinearLayout row;
                ImageView thumb;
                TextView title;
                TextView time;
                TextView dot;
                if (convertView == null) {
                    row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setBackground(Ui.focusableBackground(
                            MainActivity.this, Ui.SURFACE, 14));
                    row.setPadding(Ui.dp(MainActivity.this, 10),
                            Ui.dp(MainActivity.this, 10),
                            Ui.dp(MainActivity.this, 10),
                            Ui.dp(MainActivity.this, 10));
                    dot = Ui.text(MainActivity.this, "●", 10, Ui.ACCENT,
                            true);
                    row.addView(dot, new LinearLayout.LayoutParams(
                            Ui.dp(MainActivity.this, 18),
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    thumb = new ImageView(MainActivity.this);
                    thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    thumb.setBackground(Ui.rounded(MainActivity.this,
                            Ui.SURFACE_LIGHT, 10));
                    Ui.clipRounded(thumb, 10);
                    LinearLayout.LayoutParams thumbParams =
                            new LinearLayout.LayoutParams(
                                    Ui.dp(MainActivity.this, tv ? 160 : 112),
                                    Ui.dp(MainActivity.this, tv ? 90 : 63));
                    thumbParams.setMargins(0, 0,
                            Ui.dp(MainActivity.this, 12), 0);
                    row.addView(thumb, thumbParams);
                    LinearLayout texts = new LinearLayout(MainActivity.this);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    title = Ui.text(MainActivity.this, "", tv ? 16 : 15,
                            Ui.TEXT, true);
                    title.setMaxLines(2);
                    title.setEllipsize(
                            android.text.TextUtils.TruncateAt.END);
                    texts.addView(title);
                    time = Ui.text(MainActivity.this, "", 13,
                            Ui.TEXT_SECONDARY, false);
                    time.setMaxLines(1);
                    LinearLayout.LayoutParams timeParams =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    timeParams.setMargins(0, Ui.dp(MainActivity.this, 4),
                            0, 0);
                    texts.addView(time, timeParams);
                    row.addView(texts, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.setTag(new View[]{thumb, title, time, dot});
                    LinearLayout.LayoutParams rowParams =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    rowParams.setMargins(0, 0, 0,
                            Ui.dp(MainActivity.this, 8));
                    row.setLayoutParams(rowParams);
                } else {
                    row = (LinearLayout) convertView;
                    View[] views = (View[]) row.getTag();
                    thumb = (ImageView) views[0];
                    title = (TextView) views[1];
                    time = (TextView) views[2];
                    dot = (TextView) views[3];
                }
                title.setText(notice.title);
                title.setTextColor(notice.read ? Ui.TEXT_SECONDARY
                        : Ui.TEXT);
                time.setText(notice.timeText);
                time.setVisibility(notice.timeText.isEmpty()
                        ? View.GONE : View.VISIBLE);
                dot.setVisibility(notice.read ? View.INVISIBLE
                        : View.VISIBLE);
                String thumbUrl = notice.thumbUrl;
                if ((thumbUrl == null || thumbUrl.isEmpty())
                        && !notice.videoId.isEmpty()) {
                    thumbUrl = "https://i.ytimg.com/vi/" + notice.videoId
                            + "/hqdefault.jpg";
                }
                if (thumbUrl != null && !thumbUrl.isEmpty()) {
                    ThumbLoader.get(MainActivity.this).load(thumb,
                            thumbUrl, Ui.dp(MainActivity.this, 320));
                } else {
                    thumb.setTag(null);
                    thumb.setImageBitmap(null);
                }
                return row;
            }
        };
        list.setAdapter(notifAdapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view,
                                    int position, long id) {
                io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                        .Notice notice = notices.get(position);
                notice.read = true;
                if (notice.id.startsWith("local:")) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .NotificationsCheck.dismiss(MainActivity.this,
                                    notice.videoId);
                    notices.remove(position);
                } else {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .AccountExtras.markNoticeRead(
                                    MainActivity.this, notice.id);
                }
                notifAdapter.notifyDataSetChanged();
                refreshBadgeFromInbox();
                if (notices.isEmpty()) {
                    showMessage("No notifications.", false);
                }
                if (!notice.postId.isEmpty()
                        && !notice.channelId.isEmpty()) {
                    Intent intent = new Intent(MainActivity.this,
                            ChannelActivity.class);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID,
                            notice.channelId);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, "");
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                            "");
                    intent.putExtra(ChannelActivity.EXTRA_TAB, "posts");
                    startActivity(intent);
                } else if (!notice.videoId.isEmpty()) {
                    VideoItem item = new VideoItem(notice.videoId,
                            notice.title, "", "", "");
                    item.channelId = notice.channelId;
                    openVideo(item, !notice.commentId.isEmpty());
                } else if (!notice.channelId.isEmpty()) {
                    Intent intent = new Intent(MainActivity.this,
                            ChannelActivity.class);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID,
                            notice.channelId);
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, "");
                    intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                            "");
                    startActivity(intent);
                } else {
                    toast("This notification has no video or channel "
                            + "to open. Marked as read.");
                }
            }
        });
        list.setOnItemLongClickListener(
                new AdapterView.OnItemLongClickListener() {
                    @Override
                    public boolean onItemLongClick(AdapterView<?> parent,
                                                   View view, int position,
                                                   long id) {
                        dismissNoticeAt(position);
                        return true;
                    }
                });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
            }

            @Override
            public void onScroll(AbsListView view, int firstVisible,
                                 int visibleCount, int totalCount) {
                if (continuation != null && !loadingMore
                        && totalCount < MAX_ITEMS
                        && firstVisible + visibleCount >= totalCount - 4) {
                    loadMore();
                }
            }
        });
        return list;
    }

    private void dismissNoticeAt(int position) {
        if (position < 0 || position >= notices.size()) {
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .Notice notice = notices.get(position);
        if (notice.id.startsWith("local:")) {
            io.github.shivytyahoo.youglidetube.lite.core
                    .NotificationsCheck.dismiss(this, notice.videoId);
        } else {
            io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                    .dismissNotice(this, notice.id);
        }
        notices.remove(position);
        if (notifAdapter != null) {
            notifAdapter.notifyDataSetChanged();
        }
        refreshBadgeFromInbox();
        toast("Notification dismissed");
        if (notices.isEmpty()) {
            showMessage("No notifications.", false);
        }
    }

    // ------------------------------------------- browse page parsing (own)

    private static Page parseBrowsePage(org.json.JSONObject root) {
        Page page = new Page();
        harvestBrowse(root, page, new java.util.HashSet<String>(), 0);
        return page;
    }

    private static void harvestBrowse(Object node, Page page,
                                      java.util.Set<String> seen,
                                      int depth) {
        if (node == null || depth > 16 || page.videos.size() >= 80) {
            return;
        }
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject object = (org.json.JSONObject) node;
            VideoItem item = null;
            String[] renderers = {"videoRenderer", "gridVideoRenderer",
                    "compactVideoRenderer", "videoWithContextRenderer",
                    "playlistVideoRenderer"};
            for (String key : renderers) {
                if (object.has(key)) {
                    item = browseRenderer(object.optJSONObject(key));
                    break;
                }
            }
            if (item == null && object.has("lockupViewModel")) {
                item = browseLockup(object.optJSONObject("lockupViewModel"));
            }
            if (item == null && object.has("tileRenderer")) {
                item = browseTile(object.optJSONObject("tileRenderer"));
            }
            if (item != null && item.id != null && item.id.length() == 11
                    && seen.add(item.id)) {
                page.videos.add(item);
            }
            if (page.continuation == null
                    && object.has("continuationItemRenderer")) {
                org.json.JSONObject endpoint = object.optJSONObject(
                        "continuationItemRenderer");
                org.json.JSONObject command = endpoint == null ? null
                        : endpoint.optJSONObject("continuationEndpoint");
                org.json.JSONObject cont = command == null ? null
                        : command.optJSONObject("continuationCommand");
                if (cont != null
                        && !cont.optString("token").isEmpty()) {
                    page.continuation = cont.optString("token");
                }
            }
            org.json.JSONArray names = object.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestBrowse(object.opt(names.optString(i)), page,
                            seen, depth + 1);
                }
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray array = (org.json.JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                harvestBrowse(array.opt(i), page, seen, depth + 1);
            }
        }
    }

    private static String browseText(org.json.JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = node.optString("simpleText");
        if (!simple.isEmpty()) {
            return simple;
        }
        String content = node.optString("content");
        if (!content.isEmpty()) {
            return content;
        }
        org.json.JSONArray runs = node.optJSONArray("runs");
        if (runs == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            org.json.JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                builder.append(run.optString("text"));
            }
        }
        return builder.toString();
    }

    private static String browseChannelId(Object node, int depth) {
        if (node == null || depth > 10) {
            return "";
        }
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject object = (org.json.JSONObject) node;
            org.json.JSONObject browse = object.optJSONObject(
                    "browseEndpoint");
            if (browse != null) {
                String id = browse.optString("browseId");
                if (id.startsWith("UC") && id.length() >= 20) {
                    return id;
                }
            }
            org.json.JSONArray names = object.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = browseChannelId(
                            object.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray array = (org.json.JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = browseChannelId(array.opt(i), depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static VideoItem browseRenderer(org.json.JSONObject renderer) {
        if (renderer == null) {
            return null;
        }
        String id = renderer.optString("videoId");
        if (id.isEmpty()) {
            return null;
        }
        String channel = browseText(renderer.optJSONObject("ownerText"));
        if (channel.isEmpty()) {
            channel = browseText(renderer.optJSONObject("longBylineText"));
        }
        if (channel.isEmpty()) {
            channel = browseText(renderer.optJSONObject("shortBylineText"));
        }
        String views = browseText(
                renderer.optJSONObject("shortViewCountText"));
        if (views.isEmpty()) {
            views = browseText(renderer.optJSONObject("viewCountText"));
        }
        String when = browseText(renderer.optJSONObject("publishedTimeText"));
        String meta = views.isEmpty() ? when
                : when.isEmpty() ? views : views + " - " + when;
        VideoItem item = new VideoItem(id,
                browseText(renderer.optJSONObject("title")), channel, meta,
                browseText(renderer.optJSONObject("lengthText")));
        item.channelId = browseChannelId(renderer, 0);
        return item;
    }

    private static VideoItem browseLockup(org.json.JSONObject lockup) {
        if (lockup == null) {
            return null;
        }
        String type = lockup.optString("contentType");
        if (!type.isEmpty() && !type.contains("VIDEO")) {
            return null;
        }
        String id = lockup.optString("contentId");
        if (id.isEmpty()) {
            return null;
        }
        String title = "";
        String channel = "";
        String meta = "";
        org.json.JSONObject metadata = lockup.optJSONObject("metadata");
        org.json.JSONObject metaVm = metadata == null ? null
                : metadata.optJSONObject("lockupMetadataViewModel");
        if (metaVm != null) {
            title = browseText(metaVm.optJSONObject("title"));
            org.json.JSONObject rowsHolder = metaVm.optJSONObject("metadata");
            org.json.JSONObject contentMeta = rowsHolder == null ? null
                    : rowsHolder.optJSONObject("contentMetadataViewModel");
            org.json.JSONArray rows = contentMeta == null ? null
                    : contentMeta.optJSONArray("metadataRows");
            if (rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    org.json.JSONObject row = rows.optJSONObject(i);
                    org.json.JSONArray parts = row == null ? null
                            : row.optJSONArray("metadataParts");
                    if (parts == null) {
                        continue;
                    }
                    StringBuilder line = new StringBuilder();
                    for (int j = 0; j < parts.length(); j++) {
                        org.json.JSONObject part = parts.optJSONObject(j);
                        String value = part == null ? ""
                                : browseText(part.optJSONObject("text"));
                        if (!value.isEmpty()) {
                            if (line.length() > 0) {
                                line.append(" - ");
                            }
                            line.append(value);
                        }
                    }
                    if (i == 0) {
                        channel = line.toString();
                    } else if (line.length() > 0) {
                        meta = meta.isEmpty() ? line.toString()
                                : meta + " - " + line;
                    }
                }
            }
        }
        VideoItem item = new VideoItem(id, title, channel, meta, "");
        item.channelId = browseChannelId(lockup, 0);
        return item;
    }

    private static VideoItem browseTile(org.json.JSONObject tile) {
        if (tile == null) {
            return null;
        }
        String id = tile.optString("contentId");
        if (id.length() != 11) {
            return null;
        }
        org.json.JSONObject metaHolder = tile.optJSONObject("metadata");
        org.json.JSONObject meta = metaHolder == null ? null
                : metaHolder.optJSONObject("tileMetadataRenderer");
        String title = meta == null ? ""
                : browseText(meta.optJSONObject("title"));
        String channel = "";
        String line = "";
        org.json.JSONArray lines = meta == null ? null
                : meta.optJSONArray("lines");
        if (lines != null) {
            for (int i = 0; i < lines.length(); i++) {
                org.json.JSONObject lineObj = lines.optJSONObject(i);
                org.json.JSONObject renderer = lineObj == null ? null
                        : lineObj.optJSONObject("lineRenderer");
                org.json.JSONArray items = renderer == null ? null
                        : renderer.optJSONArray("items");
                if (items == null) {
                    continue;
                }
                StringBuilder text = new StringBuilder();
                for (int j = 0; j < items.length(); j++) {
                    org.json.JSONObject itemObj = items.optJSONObject(j);
                    org.json.JSONObject itemRenderer = itemObj == null ? null
                            : itemObj.optJSONObject("lineItemRenderer");
                    String part = itemRenderer == null ? ""
                            : browseText(itemRenderer.optJSONObject("text"));
                    if (!part.isEmpty()) {
                        if (text.length() > 0) {
                            text.append(" - ");
                        }
                        text.append(part);
                    }
                }
                if (i == 0) {
                    channel = text.toString();
                } else if (line.isEmpty()) {
                    line = text.toString();
                }
            }
        }
        VideoItem item = new VideoItem(id, title, channel, line, "");
        item.channelId = browseChannelId(tile, 0);
        return item;
    }

    private void refreshAccountButton() {
        if (accountButton == null) {
            return;
        }
        if (tv) {
            String label = auth.signedIn()
                    ? (auth.accountName() == null
                            || auth.accountName().isEmpty()
                            ? "Account" : auth.accountName())
                    : "Sign in";
            ((Button) accountButton).setText(label);
            return;
        }
        if (auth.signedIn()) {
            String name = auth.accountName();
            accountAvatar.setInitial(name);
            accountAvatar.setContentDescription(
                    name == null || name.isEmpty() ? "Account" : name);
            accountAvatar.setVisibility(View.VISIBLE);
            accountIcon.setVisibility(View.GONE);
            String photo = auth.avatarUrl();
            if (photo != null && !photo.isEmpty()) {
                ThumbLoader.get(this).load(accountAvatar, photo,
                        Ui.dp(this, 96));
            } else {
                accountAvatar.setImageBitmap(null);
            }
        } else {
            accountAvatar.setVisibility(View.GONE);
            accountIcon.setVisibility(View.VISIBLE);
        }
    }

    private void showSignInDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        if (auth.signedIn()) {
            String name = auth.accountName();
            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            AvatarView avatar = new AvatarView(this);
            avatar.setInitial(name);
            int avatarSize = Ui.dp(this, 52);
            header.addView(avatar,
                    new LinearLayout.LayoutParams(avatarSize, avatarSize));
            if (auth.avatarUrl() != null && !auth.avatarUrl().isEmpty()) {
                ThumbLoader.get(this).load(avatar, auth.avatarUrl(),
                        Ui.dp(this, 156));
            }
            LinearLayout names = new LinearLayout(this);
            names.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams namesParams = wrap();
            namesParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
            names.addView(Ui.text(this,
                    name == null || name.isEmpty() ? "Signed in" : name,
                    19, Ui.TEXT, true));
            String handle = auth.accountHandle();
            String byline = auth.accountByline();
            String second = handle != null && !handle.isEmpty() ? handle
                    : byline;
            if (second != null && !second.isEmpty()) {
                names.addView(Ui.text(this, second, 13,
                        Ui.TEXT_SECONDARY, false));
            }
            header.addView(names, namesParams);
            box.addView(header);
            TextView sub = Ui.text(this, "Home and Subscriptions come from your account.",
                    14, Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams subParams = wrap();
            subParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 18));
            box.addView(sub, subParams);
            Button switchAccount = Ui.buttonWithIcon(this,
                    "Switch account", IconButton.ACCOUNT);
            box.addView(switchAccount);
            switchAccount.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    openScreen("ExtrasActivity");
                }
            });
            Button signOut = Ui.buttonWithIcon(this, "Sign out", IconButton.ACCOUNT);
            LinearLayout.LayoutParams signOutParams = wrap();
            signOutParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            box.addView(signOut, signOutParams);
            signOut.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    auth.signOut();
                    Ui.safeDismiss(dialog);
                    notices.clear();
                    refreshAccountButton();
                    refreshNotifBadge();
                    loadHome();
                }
            });
            Button close = Ui.button(this, "Close");
            LinearLayout.LayoutParams closeParams = wrap();
            closeParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            box.addView(close, closeParams);
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                }
            });
            Ui.safeShow(MainActivity.this, dialog);
            close.requestFocus();
        } else {
            TextView title = Ui.text(this, "Sign in", 20, Ui.TEXT, true);
            box.addView(title);
            TextView sub = Ui.text(this,
                    "Guest mode keeps working without sign-in. "
                            + "Signed in, Home and Subscriptions are yours.",
                    14, Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams subParams = wrap();
            subParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 18));
            box.addView(sub, subParams);
            Button tvCode = Ui.buttonWithIcon(this, "TV code sign-in", IconButton.ACCOUNT);
            box.addView(tvCode);
            tvCode.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    showTvCodeDialog();
                }
            });
            Button web = Ui.buttonWithIcon(this, "Web sign-in", IconButton.ACCOUNT);
            LinearLayout.LayoutParams webParams = wrap();
            webParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            box.addView(web, webParams);
            web.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    startActivityForResult(
                            new Intent(MainActivity.this, WebLoginActivity.class),
                            REQUEST_WEB_LOGIN);
                }
            });
            Ui.safeShow(MainActivity.this, dialog);
            tvCode.requestFocus();
        }
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(android.graphics.Color.TRANSPARENT));
        }
    }

    private void showTvCodeDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 28);
        box.setPadding(pad, pad, pad, pad);
        TextView title = Ui.text(this, "TV code sign-in", 20, Ui.TEXT, true);
        box.addView(title);
        TextView instruction = Ui.text(this,
                "On your phone or computer, open the address below "
                        + "and enter this code:", 15, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams instructionParams = wrap();
        instructionParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        box.addView(instruction, instructionParams);
        final TextView urlView = Ui.text(this, "www.google.com/device", 18, Ui.TEXT, true);
        box.addView(urlView);
        final TextView codeView = Ui.text(this, "....", tv ? 44 : 34, Ui.TEXT, true);
        codeView.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams codeParams = wrap();
        codeParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        box.addView(codeView, codeParams);
        final TextView statusView = Ui.text(this, "Getting your code...",
                14, Ui.TEXT_SECONDARY, false);
        box.addView(statusView);
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(0, Ui.dp(this, 18), 0, 0);
        box.addView(cancel, cancelParams);

        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        dialog.setCancelable(true);
        final boolean[] cancelled = new boolean[]{false};
        dialog.setOnCancelListener(
                new android.content.DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(
                            android.content.DialogInterface d) {
                        cancelled[0] = true; // Back means Cancel
                    }
                });
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelled[0] = true;
                Ui.safeDismiss(dialog);
            }
        });
        Ui.safeShow(MainActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(android.graphics.Color.TRANSPARENT));
        }
        cancel.requestFocus();

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Auth.DeviceCode code = Auth.requestDeviceCode();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            urlView.setText(code.verificationUrl
                                    .replace("https://", ""));
                            codeView.setText(code.userCode);
                            statusView.setText("Waiting for approval...");
                        }
                    });
                    long deadline = System.currentTimeMillis()
                            + code.expiresInSeconds * 1000L;
                    int intervalSeconds = Math.max(2, code.intervalSeconds);
                    int networkFailures = 0;
                    while (!cancelled[0] && System.currentTimeMillis() < deadline) {
                        Thread.sleep(intervalSeconds * 1000L);
                        if (cancelled[0]) {
                            return;
                        }
                        final int state;
                        try {
                            state = auth.pollDeviceCodeState(code.deviceCode);
                            networkFailures = 0;
                        } catch (java.io.IOException transientError) {
                            // A dropped connection must not kill sign-in:
                            // keep polling with backoff until the code expires.
                            networkFailures++;
                            Diagnostics.log("TV code poll network error "
                                    + networkFailures + ": "
                                    + transientError.getMessage() + " (retrying)");
                            final int failures = networkFailures;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (!cancelled[0]) {
                                        statusView.setText("Waiting for approval..."
                                                + " (connection retry " + failures + ")");
                                    }
                                }
                            });
                            Thread.sleep(Math.min(20, 2 * networkFailures) * 1000L);
                            continue;
                        }
                        if (state == Auth.POLL_SLOW_DOWN) {
                            intervalSeconds += 5;
                            continue;
                        }
                        if (state == Auth.POLL_SUCCESS) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Ui.safeDismiss(dialog);
                                    refreshAccountButton();
                                    InnerTube.fetchIdentity(
                                            new InnerTube.Callback<String>() {
                                                @Override
                                                public void onResult(String name) {
                                                    if (isFinishing() || isDestroyed()) { return; }
                                                    Diagnostics.log(
                                                            "Signed in, account loaded");
                                                    refreshAccountButton();
                                                }

                                                @Override
                                                public void onError(String message) {
                                                    Diagnostics.log(
                                                            "Identity fetch failed: "
                                                                    + message);
                                                }
                                            });
                                    loadHome();
                                }
                            });
                            return;
                        }
                        // Still pending: keep waiting quietly.
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!cancelled[0]) {
                                    statusView.setText("Waiting for approval...");
                                }
                            }
                        });
                    }
                    if (!cancelled[0]) {
                        Diagnostics.log("TV code expired before approval");
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                statusView.setText("Code expired. "
                                        + "Press Cancel and try again.");
                            }
                        });
                    }
                } catch (final Exception e) {
                    Diagnostics.log("TV code sign-in failed: " + e.getMessage());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!cancelled[0]) {
                                statusView.setText("Sign-in failed: " + e.getMessage());
                            }
                        }
                    });
                }
            }
        }, "lite-tv-code").start();
    }

    private void saveDiagnosticsToDownloads() {
        String report = pendingDiagnostics != null
                ? pendingDiagnostics : Diagnostics.report(this);
        pendingDiagnostics = null;
        String saved = Diagnostics.saveToDownloads(this, report);
        toast(saved != null
                ? "Diagnostics saved to " + saved
                : "Could not save diagnostics.");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_DIAGNOSTICS_SAVE) {
            if (resultCode == RESULT_OK && data != null
                    && data.getData() != null) {
                String report = pendingDiagnostics != null
                        ? pendingDiagnostics : Diagnostics.report(this);
                pendingDiagnostics = null;
                try {
                    java.io.OutputStream out = getContentResolver()
                            .openOutputStream(data.getData());
                    if (out == null) {
                        throw new java.io.IOException("no stream");
                    }
                    out.write(report.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                    out.close();
                    toast("Diagnostics saved.");
                } catch (Exception e) {
                    pendingDiagnostics = report;
                    saveDiagnosticsToDownloads();
                }
            } else {
                // Picker cancelled/unavailable: Downloads fallback
                // so the full log still lands somewhere.
                saveDiagnosticsToDownloads();
            }
            return;
        }
        if (requestCode == REQUEST_WEB_LOGIN && resultCode == RESULT_OK) {
            refreshAccountButton();
            InnerTube.fetchIdentity(new InnerTube.Callback<String>() {
                @Override
                public void onResult(String name) {
                    if (isFinishing() || isDestroyed()) { return; }
                    refreshAccountButton();
                }

                @Override
                public void onError(String message) {
                }
            });
            loadHome();
        }
    }

    private void openVideo(VideoItem item) {
        openVideo(item, false);
    }

    private void openVideo(VideoItem item, boolean openComments) {
        miniInternalNav = true;
        // Watch reparents the same shared view; picture survives.
        PlaybackService.detachVideoView("mini-open-video");
        miniSurfaceAttached = false;
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, item.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, item.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, item.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR, item.channelAvatarUrl);
        if (openComments) {
            intent.putExtra(WatchActivity.EXTRA_OPEN_COMMENTS, true);
        }
        startActivity(intent);
    }

    private void openChannel(VideoItem item) {
        Intent intent = new Intent(this, ChannelActivity.class);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, item.channel);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR, item.channelAvatarUrl);
        startActivity(intent);
    }


    // ---------------------------------------------------------- miniplayer

    /**
     * Docked miniplayer above the bottom nav (main-app concept):
     * Back from Watch collapses here, the SAME shared player keeps
     * playing on this surface while the feed scrolls underneath.
     * Tap expands back to Watch at the same position, swipe or X
     * closes playback for good.
     */
    private View buildMiniPlayer() {
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                Ui.dp(this, 12), Ui.dp(this, 2));
        miniPlayer = new LinearLayout(this);
        miniPlayer.setOrientation(LinearLayout.HORIZONTAL);
        miniPlayer.setGravity(Gravity.CENTER_VERTICAL);
        miniPlayer.setBackground(Ui.rounded(this, Ui.SURFACE_LIGHT, 14));
        miniPlayer.setPadding(Ui.dp(this, 6), Ui.dp(this, 6),
                Ui.dp(this, 2), Ui.dp(this, 6));
        miniVideo = new FrameLayout(this);
        miniVideo.setBackgroundColor(Color.BLACK);
        // The shared TextureView is reparented in here by
        // refreshMiniPlayer(); its SurfaceTexture and last frame
        // survive the Watch -> dock move, so the dock shows live
        // video immediately, never a black blank. No poster: the
        // preserved frame IS the poster.
        miniPoster = new ImageView(this);
        miniPoster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniPoster.setVisibility(View.GONE);
        miniVideo.addView(miniPoster, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        miniPlayer.addView(miniVideo, new LinearLayout.LayoutParams(
                Ui.dp(this, 112), Ui.dp(this, 63)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 4), 0);
        miniTitle = Ui.text(this, "", 14, Ui.TEXT, true);
        miniTitle.setMaxLines(2);
        miniTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(miniTitle);
        miniChannel = Ui.text(this, "", 12, Ui.TEXT_SECONDARY, false);
        miniChannel.setSingleLine(true);
        miniChannel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(miniChannel);
        miniPlayer.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        miniPlayPause = new IconButton(this, IconButton.PAUSE, "Pause");
        miniPlayPause.setFlat(true);
        miniPlayPause.setGlyphFraction(0.55f);
        miniPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playPausePressed();
            }
        });
        miniPlayer.addView(miniPlayPause, new LinearLayout.LayoutParams(
                Ui.dp(this, 44), Ui.dp(this, 44)));
        IconButton miniClose = new IconButton(this, IconButton.CLOSE, "Close");
        miniClose.setFlat(true);
        miniClose.setGlyphFraction(0.5f);
        miniClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissMiniPlayer();
            }
        });
        miniPlayer.addView(miniClose, new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 44)));
        holder.addView(miniPlayer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        // Thin progress line under the bar.
        FrameLayout track = new FrameLayout(this);
        track.setBackgroundColor(Ui.SURFACE);
        miniProgressFill = new View(this);
        miniProgressFill.setBackgroundColor(Ui.ACCENT);
        track.addView(miniProgressFill, new FrameLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 2));
        trackParams.setMargins(Ui.dp(this, 14), Ui.dp(this, 3),
                Ui.dp(this, 14), 0);
        holder.addView(track, trackParams);
        holder.setVisibility(View.GONE);
        miniPlayer.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean swiping;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        swiping = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (Math.abs(dx) > Ui.dp(MainActivity.this, 12)
                                || dy > Ui.dp(MainActivity.this, 12)) {
                            swiping = true;
                        }
                        if (swiping) {
                            v.setTranslationX(dx);
                            v.setTranslationY(Math.max(0, dy));
                            v.setAlpha(Math.max(0.3f, 1f
                                    - Math.abs(dx)
                                    / Math.max(1, v.getWidth())));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        float upDx = event.getRawX() - downX;
                        float upDy = event.getRawY() - downY;
                        v.setTranslationX(0);
                        v.setTranslationY(0);
                        v.setAlpha(1f);
                        if (swiping && (Math.abs(upDx)
                                        > Ui.dp(MainActivity.this, 72)
                                || upDy > Ui.dp(MainActivity.this, 56))) {
                            dismissMiniPlayer();
                        } else if (!swiping
                                && event.getActionMasked()
                                        == MotionEvent.ACTION_UP) {
                            expandMiniPlayer();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
        // The holder is what shows/hides; keep a handle via tag chain.
        miniPlayer.setTag(holder);
        return holder;
    }

    private View miniHolder() {
        return miniPlayer == null ? null : (View) miniPlayer.getTag();
    }

    /** Shows/hides the dock and keeps its facts current. */
    private void refreshMiniPlayer() {
        if (tv || miniPlayer == null) {
            return;
        }
        boolean show = PlaybackService.miniActive
                && PlaybackService.player != null
                && "watch".equals(PlaybackService.playerOwner);
        if (PlaybackService.miniActive && !show) {
            Diagnostics.log("Miniplayer blocked: player is null");
        }
        if (show && PlaybackService.player.getPlaybackState()
                == androidx.media3.common.Player.STATE_ENDED) {
            dismissMiniPlayer();
            return;
        }
        View holder = miniHolder();
        if (holder != null) {
            holder.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (!show) {
            miniSurfaceAttached = false;
            return;
        }
        PlaybackService.controller = this;
        // Reparent the ONE shared TextureView into the dock. Its
        // SurfaceTexture was preserved across the move, so live
        // video is already on it - no black frame, no poster.
        // Only attach when it is not already docked: re-attaching
        // on every 500ms tick re-layouts the surface (0x0 in the
        // log) and spams Diagnostics.
        if (miniSurface == null || miniSurface.getParent() != miniVideo) {
            miniSurface = PlaybackService.attachVideoView(this, miniVideo,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT),
                    "miniplayer");
            miniSurfaceAttached = false;
        }
        if (!miniSurfaceAttached) {
            miniSurfaceAttached = true;
            // Log after layout so the size is real, once per dock.
            final TextureView surface = miniSurface;
            surface.post(new Runnable() {
                @Override
                public void run() {
                    Diagnostics.log("Miniplayer dock shown, surface="
                            + surface.getWidth() + "x"
                            + surface.getHeight()
                            + " available=" + surface.isAvailable()
                            + " playing=" + (PlaybackService.player != null
                                    && PlaybackService.player.isPlaying()));
                }
            });
        }
        if (miniPoster != null) {
            miniPoster.setVisibility(View.GONE);
        }
        if (miniListenerPlayer != PlaybackService.player) {
            miniListenerPlayer = PlaybackService.player;
            PlaybackService.player.addListener(
                    new androidx.media3.common.Player.Listener() {
                        @Override
                        public void onRenderedFirstFrame() {
                            Diagnostics.log("Surface: first frame"
                                    + " rendered, miniActive="
                                    + PlaybackService.miniActive);
                            if (miniPoster != null) {
                                miniPoster.setVisibility(View.GONE);
                            }
                        }

                        @Override
                        public void onIsPlayingChanged(
                                boolean isPlaying) {
                            if (PlaybackService.miniActive) {
                                refreshMiniPlayer();
                            }
                        }

                        @Override
                        public void onPlaybackStateChanged(
                                int state) {
                            if (PlaybackService.miniActive) {
                                refreshMiniPlayer();
                            }
                        }
                    });
        }
        miniTitle.setText(PlaybackService.currentTitle());
        miniChannel.setText(PlaybackService.currentChannel());
        boolean playing = PlaybackService.player.getPlayWhenReady()
                && PlaybackService.player.getPlaybackState()
                        != androidx.media3.common.Player.STATE_ENDED;
        miniPlayPause.setIcon(playing ? IconButton.PAUSE : IconButton.PLAY);
        miniPlayPause.setContentDescription(playing ? "Pause" : "Play");
        long duration = PlaybackService.player.getDuration();
        long position = PlaybackService.player.getCurrentPosition();
        if (miniProgressFill != null && miniProgressFill.getParent() != null) {
            int trackWidth = ((View) miniProgressFill.getParent()).getWidth();
            int fill = duration > 0 && trackWidth > 0
                    ? (int) (trackWidth * Math.min(1f,
                            (float) position / (float) duration))
                    : 0;
            ViewGroup.LayoutParams params = miniProgressFill.getLayoutParams();
            if (params.width != fill) {
                params.width = fill;
                miniProgressFill.setLayoutParams(params);
            }
        }
        updateMiniPipParams();
    }

    private void expandMiniPlayer() {
        if (PlaybackService.playerVideoId == null) {
            return;
        }
        miniInternalNav = true;
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID,
                PlaybackService.playerVideoId);
        intent.putExtra(WatchActivity.EXTRA_TITLE,
                PlaybackService.currentTitle());
        intent.putExtra(WatchActivity.EXTRA_CHANNEL,
                PlaybackService.currentChannel());
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID,
                PlaybackService.currentChannelId());
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR,
                PlaybackService.currentChannelAvatar());
        // Watch clears miniActive and reattaches to the same player:
        // same position, no rebuffer, no restart.
        startActivity(intent);
        // Instant swap, no slide: default transition smeared
        // Home and Watch over each other mid-expand.
        overridePendingTransition(0, 0);
    }

    private void dismissMiniPlayer() {
        PlaybackService.dismissMini(this);
        View holder = miniHolder();
        if (holder != null) {
            holder.setVisibility(View.GONE);
        }
    }

    private void updateMiniNotification() {
        if (PlaybackService.player == null) {
            return;
        }
        PlaybackService.update(this, PlaybackService.playerVideoId,
                PlaybackService.currentTitle(),
                PlaybackService.currentChannel(),
                PlaybackService.currentChannelId(),
                PlaybackService.currentChannelAvatar(),
                PlaybackService.player.isPlaying(),
                PlaybackService.player.getCurrentPosition(),
                Math.max(0, PlaybackService.player.getDuration()), null);
    }

    // PlaybackService.Controller while the miniplayer is docked.
    @Override
    public void playPausePressed() {
        if (PlaybackService.player == null) {
            return;
        }
        if (PlaybackService.player.isPlaying()) {
            PlaybackService.player.pause();
        } else {
            PlaybackService.player.play();
        }
        refreshMiniPlayer();
        updateMiniNotification();
    }

    @Override
    public void nextPressed() {
        // Miniplayer Next: a queued video plays straight away in
        // Watch; with an empty queue, expand so Up Next is at hand.
        VideoItem queued = io.github.shivytyahoo.youglidetube.lite
                .core.QueueStore.next(this);
        if (queued != null) {
            openVideo(queued);
        } else {
            expandMiniPlayer();
        }
    }

    @Override
    public void previousPressed() {
        if (PlaybackService.player != null) {
            PlaybackService.player.seekBack();
        }
    }

    @Override
    public void stopPressed() {
        dismissMiniPlayer();
    }

    // PiP from the miniplayer: Home shrinks to video-only.
    private android.app.PictureInPictureParams buildMiniPipParams() {
        android.app.PictureInPictureParams.Builder builder =
                new android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(new android.util.Rational(16, 9));
        if (miniSurface != null && miniSurface.getWidth() > 0) {
            int[] location = new int[2];
            miniSurface.getLocationInWindow(location);
            builder.setSourceRectHint(new android.graphics.Rect(
                    location[0], location[1],
                    location[0] + miniSurface.getWidth(),
                    location[1] + miniSurface.getHeight()));
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // Never auto-enter (see WatchActivity): it hijacks
            // Back/miniplayer transitions into a floating PiP.
            // PiP from the dock is manual via onUserLeaveHint.
            builder.setAutoEnterEnabled(false);
            builder.setSeamlessResizeEnabled(false);
        }
        return builder.build();
    }

    private void updateMiniPipParams() {
        if (tv || isInPictureInPictureMode()) {
            return;
        }
        try {
            setPictureInPictureParams(buildMiniPipParams());
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!tv && !miniInternalNav && PlaybackService.miniActive
                && PlaybackService.player != null
                && PlaybackService.player.isPlaying()
                && !isInPictureInPictureMode()
                && getSharedPreferences("lite_prefs", MODE_PRIVATE)
                        .getBoolean("pip_auto", true)) {
            Diagnostics.log("Miniplayer Home -> PiP manual enter");
            // Hide after enter (modeChanged), main-app recipe.
            logMiniPipCensus();
            try {
                boolean entered = enterPictureInPictureMode(
                        buildMiniPipParams());
                Diagnostics.log("Miniplayer PiP entered=" + entered);
                if (!entered) {
                    restoreMiniPipUi();
                    refreshMiniPlayer();
                }
            } catch (Exception e) {
                Diagnostics.log("Miniplayer PiP failed: " + e);
                restoreMiniPipUi();
                refreshMiniPlayer();
            }
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip,
            android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        if (inPip) {
            applyMiniPipUi();
        } else {
            restoreMiniPipUi();
            refreshMiniPlayer();
        }
    }

    /** PiP window shows ONLY the video: hide feed/nav/texts. */
    private void applyMiniPipUi() {
        if (miniPipApplied || phoneRoot == null || miniPlayer == null) {
            return;
        }
        miniPipApplied = true;
        View holder = miniHolder();
        for (int i = 0; i < phoneRoot.getChildCount(); i++) {
            View child = phoneRoot.getChildAt(i);
            if (child != holder) {
                child.setVisibility(View.GONE);
            }
        }
        if (holder != null) {
            holder.setVisibility(View.VISIBLE);
            holder.setPadding(0, 0, 0, 0);
            holder.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        miniPlayer.setPadding(0, 0, 0, 0);
        for (int i = 0; i < miniPlayer.getChildCount(); i++) {
            View child = miniPlayer.getChildAt(i);
            if (child != miniVideo) {
                child.setVisibility(View.GONE);
            }
        }
        if (miniVideo != null) {
            miniVideo.setVisibility(View.VISIBLE);
            miniVideo.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (miniPoster != null) {
            miniPoster.setVisibility(View.GONE);
        }
        miniSurface = PlaybackService.attachVideoView(this, miniVideo,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT),
                "miniplayer-pip");
        Diagnostics.log("Miniplayer PiP: video-only UI applied");
    }

    private void logMiniPipCensus() {
        int[] counts = new int[2];
        miniCensus(getWindow().getDecorView(), counts);
        Diagnostics.log("Miniplayer PiP census: visibleViews="
                + counts[0] + " visibleText=" + counts[1]
                + " surfaceVisible=" + (miniSurface != null
                        && miniSurface.getVisibility() == View.VISIBLE));
    }

    private void miniCensus(View view, int[] counts) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        counts[0]++;
        if (view instanceof TextView
                && ((TextView) view).getText() != null
                && ((TextView) view).getText().length() > 0) {
            counts[1]++;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                miniCensus(group.getChildAt(i), counts);
            }
        }
    }

    private void restoreMiniPipUi() {
        if (!miniPipApplied) {
            return;
        }
        miniPipApplied = false;
        // Rebuild the phone layout cleanly around the same player,
        // restoring mode strip, nav selection and search state.
        miniSurfaceAttached = false;
        final int savedMode = mode;
        final String savedTitle = headerTitle == null ? ""
                : headerTitle.getText().toString();
        final boolean searchWasOpen = searchRowView != null
                && searchRowView.getVisibility() == View.VISIBLE;
        final String searchText = searchField == null ? ""
                : searchField.getText().toString();
        final boolean stripWasVisible = subsStrip != null
                && subsStrip.getVisibility() == View.VISIBLE;
        View rootView = buildPhoneLayout();
        setContentView(rootView);
        Ui.applySystemBarInsets(rootView);
        // The rebuilt layout must not resurrect the feed spinner
        // over an already-loaded feed (it spun forever after a
        // PiP return); it follows the load flag only.
        if (spinner != null) {
            spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        }
        if (messageBox != null && !loading) {
            messageBox.setVisibility(View.GONE);
        }
        refreshAccountButton();
        refreshNotifBadge();
        updateFilterIndicator();
        if (searchField != null && !searchText.isEmpty()) {
            searchField.setText(searchText);
        }
        if (searchRowView != null) {
            searchRowView.setVisibility(searchWasOpen
                    ? View.VISIBLE : View.GONE);
        }
        headerTitle.setText(savedTitle);
        headerTitle.setVisibility(savedMode == MODE_SUBS
                || (savedMode == MODE_HOME && !topicBrowsing)
                ? View.GONE : View.VISIBLE);
        if (savedMode == MODE_SUBS && stripWasVisible
                && adapter.getCount() > 0) {
            java.util.List<VideoItem> items =
                    new java.util.ArrayList<VideoItem>();
            for (int i = 0; i < adapter.getCount(); i++) {
                items.add(adapter.getItem(i));
            }
            buildSubsStrip(items);
        }
        if (notifList != null) {
            notifList.setVisibility(savedMode == MODE_NOTIF
                    ? View.VISIBLE : View.GONE);
        }
        if (grid != null) {
            grid.setVisibility(savedMode == MODE_NOTIF
                    ? View.GONE : View.VISIBLE);
        }
        hideSuggestions();
        refreshTopicChips();
        refreshRailSelection();
        refreshModeBar();
        applyGridColumns();
        refreshMiniPlayer();
        miniHandler.removeCallbacks(miniTick);
        miniHandler.post(miniTick);
    }

    // -------------------------------------------------------------- D-pad

    /**
     * First visible content control Right-from-rail should land on:
     * Retry over a message, then topic chips / mode bar (mixed
     * shelf, clear/refresh) / subs strip, then the list itself.
     */
    private View contentEntryFocus() {
        if (messageBox != null
                && messageBox.getVisibility() == View.VISIBLE) {
            return retryButton;
        }
        if (topicChips != null
                && topicChips.getVisibility() == View.VISIBLE) {
            for (Button chip : topicChipButtons) {
                if (selectedTopic != null
                        && selectedTopic.equals(chip.getTag())) {
                    return chip;
                }
            }
            View chip = Ui.firstFocusable(topicChips);
            if (chip != null) {
                return chip;
            }
        }
        if (modeBar != null
                && modeBar.getVisibility() == View.VISIBLE) {
            View control = Ui.firstFocusable(modeBar);
            if (control != null) {
                return control;
            }
        }
        if (subsStrip != null
                && subsStrip.getVisibility() == View.VISIBLE) {
            View control = Ui.firstFocusable(subsStrip);
            if (control != null) {
                return control;
            }
        }
        if (mode == MODE_NOTIF && notifList != null
                && notifList.getVisibility() == View.VISIBLE
                && !notices.isEmpty()) {
            return notifList;
        }
        if (grid != null && grid.getVisibility() == View.VISIBLE
                && adapter.getCount() > 0) {
            return grid;
        }
        return Ui.firstFocusable(findViewById(android.R.id.content));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Long-press OK on a focused card opens the video menu
        // (queue / Watch Later / save / Open channel).
        if (tv && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 1
                && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                || event.getKeyCode() == KeyEvent.KEYCODE_ENTER)
                && getCurrentFocus() == grid) {
            int selected = grid.getSelectedItemPosition();
            if (selected >= 0 && selected < adapter.getCount()) {
                showVideoMenu(adapter.getItem(selected));
                return true;
            }
        }
        if (tv && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 1
                && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                        || event.getKeyCode() == KeyEvent.KEYCODE_ENTER)
                && getCurrentFocus() == notifList) {
            int selected = notifList.getSelectedItemPosition();
            if (selected >= 0 && selected < notices.size()) {
                dismissNoticeAt(selected);
                return true;
            }
        }
        if (tv && event.getAction() == KeyEvent.ACTION_DOWN) {
            View focus = getCurrentFocus();
            int code = event.getKeyCode();
            if (focus == null && (code == KeyEvent.KEYCODE_DPAD_LEFT
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP
                    || code == KeyEvent.KEYCODE_DPAD_DOWN
                    || code == KeyEvent.KEYCODE_DPAD_CENTER
                    || code == KeyEvent.KEYCODE_ENTER)) {
                // Focus fell out of the window (dialog dismiss,
                // list refresh): first key puts a visible
                // selection back on the active content, never an
                // empty grid behind a message.
                View target;
                if (messageBox != null && messageBox.getVisibility()
                        == View.VISIBLE) {
                    target = retryButton;
                } else if (mode == MODE_NOTIF && notifList != null
                        && !notices.isEmpty()) {
                    target = notifList;
                } else if (grid != null
                        && grid.getVisibility() == View.VISIBLE
                        && adapter.getCount() > 0) {
                    target = grid;
                } else {
                    target = contentEntryFocus();
                }
                if (target != null) {
                    target.requestFocus();
                    return true;
                }
            }
            // Left edge of the grid goes back to the rail.
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && focus == grid) {
                int columns = grid.getNumColumns();
                int selected = grid.getSelectedItemPosition();
                if (selected >= 0 && columns > 0 && selected % columns == 0) {
                    View target = mode == MODE_HISTORY ? historyButton
                            : mode == MODE_SEARCH ? searchButton
                            : mode == MODE_NOTIF ? notificationsButton
                            : mode == MODE_SUBS ? subscriptionsButton
                            : homeButton;
                    target.requestFocus();
                    return true;
                }
            }
            // Right from ANY rail button enters the content
            // (navButton items included - they used to be a dead
            // end). Notifications mode shows the list, not the
            // grid: focusing the gone grid ate every Right press.
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT
                    && focus != null && railButtons.contains(focus)) {
                View target = contentEntryFocus();
                if (target != null) {
                    target.requestFocus();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (searchRowView != null
                && searchRowView.getVisibility() == View.VISIBLE) {
            searchRowView.setVisibility(View.GONE);
            hideSuggestions();
            return;
        }
        if (mode != MODE_HOME) {
            if (!restoreHomeCache()) {
                loadHome();
            }
            return;
        }
        super.onBackPressed();
    }

    /** Match-parent text params for centred dialog text. */
    private LinearLayout.LayoutParams centredText() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
