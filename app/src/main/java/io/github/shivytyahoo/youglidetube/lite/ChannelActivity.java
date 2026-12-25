package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import io.github.shivytyahoo.youglidetube.lite.core.EngagementGuards;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.Models.ChannelPage;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.PlaylistCardAdapter;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;
import io.github.shivytyahoo.youglidetube.lite.ui.VideoGridAdapter;

/**
 * Channel screen: avatar, name and subscriber count over the channel's
 * uploads. Reached by tapping a channel name/avatar anywhere, or by
 * long-pressing OK on a focused card with the TV remote.
 */
public final class ChannelActivity extends Activity {

    public static final String EXTRA_CHANNEL_ID = "channelId";
    public static final String EXTRA_CHANNEL_NAME = "channelName";
    public static final String EXTRA_CHANNEL_AVATAR = "channelAvatar";
    /** Optional starting tab: "posts" opens the Posts tab. */
    public static final String EXTRA_TAB = "tab";

    private static final int MAX_ITEMS = 480;
    // Videos sort tab params (Latest is the plain uploads load).
    private static final String SORT_OLDEST = "EgZ2aWRlb3PyBgQKAjAA";
    private static final String SORT_POPULAR = "EgZ2aWRlb3PyBgQKAjIA";

    private boolean tv;
    private String channelId;
    private GridView grid;
    private VideoGridAdapter adapter;
    private GridView playlistGrid;
    private PlaylistCardAdapter playlistAdapter;
    private ProgressBar spinner;
    private TextView messageText;
    private Button retryButton;
    private ImageView avatarView;
    private TextView nameView;
    private TextView subsView;
    private TextView descriptionView;
    private String continuation;
    private boolean loadingMore;
    private String activeTab;
    private int tabGen;
    private Button subscribeButton;
    private IconButton bellButton;
    private boolean subscribed;
    private boolean notifyOn;
    private android.widget.ScrollView communityScroll;
    private LinearLayout communityBox;
    private String communityContinuation;
    private String searchQuery = "";
    private LinearLayout aboutBox;
    private android.widget.ScrollView aboutScroll;
    private final java.util.List<Button> tabButtons =
            new java.util.ArrayList<Button>();
    // Post engagement (Posts tab)
    private LinearLayout postSheet;
    private android.widget.ListView postCommentsList;
    private PostCommentsAdapter postCommentsAdapter;
    private TextView postCommentsTitle;
    private TextView postCommentsStatus;
    private android.widget.EditText postCommentField;
    private Button postCommentButton;
    private io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.Post
            activePost;
    private String postCommentsContinuation;
    private boolean postCommentsLoading;
    private final java.util.Set<String> votesInFlight =
            new java.util.HashSet<String>();
    private int postCommentsGen;
    private final java.util.List<String> postCreateCandidates =
            new java.util.ArrayList<String>();
    private final java.util.Map<String, String> postReplyContinuations =
            new java.util.HashMap<String, String>();
    private int postCommentSort; // 0 Top, 1 Newest, 2 Oldest
    private boolean postCommentsTimedOnly;
    private final java.util.List<String> postSortTokens =
            new java.util.ArrayList<String>();
    private final Button[] postSortChips = new Button[4];
    private boolean postSortReplacePending;
    private String pendingPostOwnText = "";
    private int pendingPostOwnRetries;
    private View lastPostCard;
    private View focusInvoker;
    private int loadMoreRetries;
    private int postCommentsRetries;
    private Button communityMoreButton;
    private LinearLayout sortRow;
    private final java.util.List<Button> sortButtons =
            new java.util.ArrayList<Button>();
    private boolean subscribeHadFocus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.install(this);
        tv = Ui.isTv(this);
        channelId = getIntent().getStringExtra(EXTRA_CHANNEL_ID);
        String name = getIntent().getStringExtra(EXTRA_CHANNEL_NAME);
        String avatar = getIntent().getStringExtra(EXTRA_CHANNEL_AVATAR);
        adapter = new VideoGridAdapter(this, tv);
        playlistAdapter = new PlaylistCardAdapter(this, tv);
        adapter.setChannelListener(new VideoGridAdapter.ChannelListener() {
            @Override
            public void onChannel(VideoItem item) {
                if (!item.channelId.equals(channelId)) {
                    openChannel(item);
                }
            }
        });
        View rootView = buildLayout(name == null ? "" : name, avatar);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(rootView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        postSheet = buildPostCommentsSheet();
        postSheet.setVisibility(View.GONE);
        FrameLayout.LayoutParams sheetParams = new FrameLayout.LayoutParams(
                tv ? Ui.dp(this, 640) : ViewGroup.LayoutParams.MATCH_PARENT,
                tv ? ViewGroup.LayoutParams.MATCH_PARENT
                        : (int) (getResources().getDisplayMetrics()
                                .heightPixels * 0.72f));
        sheetParams.gravity = tv ? (Gravity.RIGHT | Gravity.CENTER_VERTICAL)
                : Gravity.BOTTOM;
        frame.addView(postSheet, sheetParams);
        setContentView(frame);
        rootView = frame;
        String startTab = getIntent().getStringExtra(EXTRA_TAB);
        boolean startPosts = "posts".equals(startTab)
                || "community".equals(startTab);
        if (startPosts) {
            activeTab = "community";
        }
        markSelectedTab();
        Ui.applySystemBarInsets(rootView);
        load(null); // header + uploads; Posts load below if asked
        if (startPosts) {
            loadCommunity(null, false);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher
                            .PRIORITY_DEFAULT,
                    new android.window.OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            onBackPressed();
                        }
                    });
        }
        if (tv && !startPosts) {
            grid.requestFocus();
        }
    }

    private View buildLayout(String name, String avatar) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int sidePad = Ui.dp(this, tv ? 36 : 16);
        root.setPadding(sidePad, Ui.dp(this, tv ? 28 : 14), sidePad, 0);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        avatarView = new ImageView(this);
        avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarView.setBackground(Ui.rounded(this, Ui.SURFACE_LIGHT, 40));
        Ui.clipCircle(avatarView);
        int avatarSize = Ui.dp(this, tv ? 88 : 64);
        LinearLayout.LayoutParams avatarParams =
                new LinearLayout.LayoutParams(avatarSize, avatarSize);
        avatarParams.setMargins(0, 0, Ui.dp(this, 16), 0);
        header.addView(avatarView, avatarParams);
        if (avatar != null && !avatar.isEmpty()) {
            ThumbLoader.get(this).load(avatarView, avatar, Ui.dp(this, 176));
        }

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        nameView = Ui.text(this, name, tv ? 26 : 20, Ui.TEXT, true);
        nameView.setMaxLines(2);
        texts.addView(nameView);
        subsView = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        subsView.setMaxLines(2);
        texts.addView(subsView);
        descriptionView = Ui.text(this, "", 13, Ui.TEXT_SECONDARY, false);
        descriptionView.setMaxLines(2);
        descriptionView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        descriptionView.setVisibility(View.GONE);
        descriptionView.setClickable(true);
        descriptionView.setFocusable(true);
        descriptionView.setBackground(Ui.focusableBackground(
                this, android.graphics.Color.TRANSPARENT, 10));
        descriptionView.setPadding(Ui.dp(this, 8), Ui.dp(this, 6),
                Ui.dp(this, 8), Ui.dp(this, 6));
        descriptionView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean expanded = descriptionView.getMaxLines() != 2;
                // Capped expand: header never swallows the screen.
                descriptionView.setMaxLines(expanded ? 2 : 6);
                descriptionView.setEllipsize(expanded
                        ? android.text.TextUtils.TruncateAt.END : null);
            }
        });
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descParams.setMargins(0, Ui.dp(this, 4), 0, 0);
        texts.addView(descriptionView, descParams);
        header.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);
        root.addView(buildHeaderActions());

        root.addView(buildTabBar());
        root.addView(buildSortRow());

        FrameLayout area = new FrameLayout(this);
        grid = new GridView(this);
        grid.setAdapter(adapter);
        grid.setSelector(Ui.focusRing(this));
        grid.setDrawSelectorOnTop(true);
        grid.setHorizontalSpacing(Ui.dp(this, 12));
        grid.setVerticalSpacing(Ui.dp(this, 16));
        grid.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 24));
        grid.setClipToPadding(false);
        grid.setFocusable(true);
        int widthDp = getResources().getConfiguration().screenWidthDp;
        if (tv) {
            grid.setNumColumns(Math.max(3, Math.min(5, (widthDp - 80) / 300)));
        } else {
            grid.setNumColumns(widthDp >= 600 ? 3 : (widthDp >= 480 ? 2 : 1));
        }
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                VideoItem item = adapter.getItem(position);
                if (io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .TAB_SHORTS.equals(activeTab)) {
                    openShorts(item);
                } else {
                    openVideo(item);
                }
            }
        });
        grid.setOnItemLongClickListener(
                new AdapterView.OnItemLongClickListener() {
                    @Override
                    public boolean onItemLongClick(AdapterView<?> parent,
                                                   View view, int position,
                                                   long id) {
                        showVideoMenu(adapter.getItem(position));
                        return true;
                    }
                });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
            }

            @Override
            public void onScroll(AbsListView view, int firstVisible, int visibleCount,
                                 int totalCount) {
                if (continuation != null && !loadingMore && totalCount < MAX_ITEMS
                        && firstVisible + visibleCount >= totalCount - 8) {
                    String token = continuation;
                    continuation = null;
                    loadingMore = true;
                    if ("search".equals(activeTab)) {
                        loadChannelSearch(searchQuery, token, true);
                    } else if (activeTab != null) {
                        loadTabPage(activeTab, token, true);
                    } else {
                        load(token);
                    }
                }
            }
        });
        area.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        playlistGrid = new GridView(this);
        playlistGrid.setAdapter(playlistAdapter);
        playlistGrid.setSelector(Ui.focusRing(this));
        playlistGrid.setDrawSelectorOnTop(true);
        playlistGrid.setHorizontalSpacing(Ui.dp(this, 12));
        playlistGrid.setVerticalSpacing(Ui.dp(this, 16));
        playlistGrid.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6),
                Ui.dp(this, 24));
        playlistGrid.setClipToPadding(false);
        playlistGrid.setFocusable(true);
        playlistGrid.setNumColumns(grid.getNumColumns());
        playlistGrid.setVisibility(View.GONE);
        playlistGrid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view,
                                    int position, long id) {
                openPlaylist(playlistAdapter.getItem(position));
            }
        });
        playlistGrid.setOnItemLongClickListener(
                new AdapterView.OnItemLongClickListener() {
                    @Override
                    public boolean onItemLongClick(AdapterView<?> parent,
                                                   View view, int position,
                                                   long id) {
                        showPlaylistMenu(
                                playlistAdapter.getItem(position));
                        return true;
                    }
                });
        playlistGrid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
            }

            @Override
            public void onScroll(AbsListView view, int firstVisible,
                                 int visibleCount, int totalCount) {
                if (continuation != null && !loadingMore
                        && totalCount < MAX_ITEMS
                        && firstVisible + visibleCount >= totalCount - 8
                        && activeTab != null) {
                    String token = continuation;
                    continuation = null;
                    loadingMore = true;
                    loadTabPage(activeTab, token, true);
                }
            }
        });
        area.addView(playlistGrid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        aboutScroll = new android.widget.ScrollView(this);
        // Reading area: focusable so D-pad scrolls it, with a ring.
        aboutScroll.setFocusable(true);
        aboutScroll.setFocusableInTouchMode(false);
        aboutScroll.setBackground(Ui.focusableBackground(
                this, android.graphics.Color.TRANSPARENT, 14));
        aboutBox = new LinearLayout(this);
        aboutBox.setOrientation(LinearLayout.VERTICAL);
        aboutBox.setPadding(Ui.dp(this, 16), Ui.dp(this, 8),
                Ui.dp(this, 16), Ui.dp(this, 32));
        aboutScroll.addView(aboutBox);
        aboutScroll.setVisibility(View.GONE);
        area.addView(aboutScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        communityScroll = new android.widget.ScrollView(this);
        communityScroll.setFocusable(false);
        communityScroll.setFocusableInTouchMode(false);
        communityBox = new LinearLayout(this);
        communityBox.setOrientation(LinearLayout.VERTICAL);
        communityBox.setPadding(Ui.dp(this, 6), Ui.dp(this, 8),
                Ui.dp(this, 6), Ui.dp(this, 32));
        communityScroll.addView(communityBox);
        communityScroll.setVisibility(View.GONE);
        area.addView(communityScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerParams.gravity = Gravity.CENTER;
        area.addView(spinner, spinnerParams);

        LinearLayout messageBox = new LinearLayout(this);
        messageBox.setOrientation(LinearLayout.VERTICAL);
        messageBox.setGravity(Gravity.CENTER);
        messageText = Ui.text(this, "", 16, Ui.TEXT_SECONDARY, false);
        messageText.setGravity(Gravity.CENTER);
        messageBox.addView(messageText);
        retryButton = Ui.buttonWithIcon(this, "Retry", IconButton.LOOP);
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.gravity = Gravity.CENTER_HORIZONTAL;
        retryParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        messageBox.addView(retryButton, retryParams);
        messageBox.setVisibility(View.GONE);
        messageBox.setTag("message");
        area.addView(messageBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectTab(activeTab);
            }
        });
        root.addView(area, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private View buildTabBar() {
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(Ui.dp(this, 6), Ui.dp(this, 16), 0, Ui.dp(this, 8));
        final String[][] definitions = {
                {"Home", io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.TAB_HOME},
                {"Videos", null},
                {"Shorts", io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .TAB_SHORTS},
                {"Live", io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                        .TAB_LIVE},
                {"Playlists", io.github.shivytyahoo.youglidetube.lite.core
                        .SearchApi.TAB_PLAYLISTS},
                {"Posts", "community"},
                {"About", "about"}};
        int[] tabIcons = {IconButton.HOME, IconButton.PLAY,
                IconButton.SHORTS, IconButton.LIVE, IconButton.PLAYLIST,
                IconButton.COMMENTS, IconButton.INFO};
        int tabIndex = 0;
        for (final String[] definition : definitions) {
            Button button = Ui.buttonWithIcon(this, definition[0],
                    tabIcons[tabIndex++]);
            button.setTag(definition[1]);
            tabButtons.add(button);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, Ui.dp(this, 8), 0);
            tabs.addView(button, params);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(definition[1]);
                }
            });
        }
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(tabs);
        return scroll;
    }

    /**
     * Latest/Oldest/Popular chips for the Videos tab. SearchApi
     * exposes no sort params for Shorts/Live/Playlists, so the row
     * only shows on Videos.
     */
    private View buildSortRow() {
        sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), 0,
                Ui.dp(this, 8));
        String[][] sorts = {{"Latest", null}, {"Oldest", SORT_OLDEST},
                {"Popular", SORT_POPULAR}};
        for (final String[] sort : sorts) {
            Button chip = Ui.button(this, sort[0]);
            chip.setTag(sort[1]);
            chip.setTextSize(13);
            chip.setMinHeight(Ui.dp(this, 32));
            chip.setMinimumHeight(Ui.dp(this, 32));
            chip.setPadding(Ui.dp(this, 12), Ui.dp(this, 4),
                    Ui.dp(this, 12), Ui.dp(this, 4));
            LinearLayout.LayoutParams params = new LinearLayout
                    .LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, Ui.dp(this, 8), 0);
            sortRow.addView(chip, params);
            sortButtons.add(chip);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSort(sort[1]);
                }
            });
        }
        return sortRow;
    }

    private static boolean isSortToken(String tab) {
        return SORT_OLDEST.equals(tab) || SORT_POPULAR.equals(tab);
    }

    private boolean onVideosTab() {
        return activeTab == null || isSortToken(activeTab);
    }

    private void selectSort(String token) {
        focusInvoker = getCurrentFocus();
        tabGen++;
        continuation = null;
        loadingMore = false;
        loadMoreRetries = 0;
        hideMessage();
        activeTab = token;
        markSelectedTab();
        aboutScroll.setVisibility(View.GONE);
        communityScroll.setVisibility(View.GONE);
        playlistGrid.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
        if (token == null) {
            load(null);
        } else {
            loadTabPage(token, null, false);
        }
    }

    /** Async results may only move focus the user has not parked. */
    private boolean mayMoveFocus() {
        View focus = getCurrentFocus();
        return focus == null || !focus.isShown()
                || !focus.isAttachedToWindow() || focus == focusInvoker;
    }

    private void focusIfAllowed(View target) {
        if (tv && target != null
                && (mayMoveFocus() || getCurrentFocus() == target)) {
            target.requestFocus();
        }
    }

    private void showKeyboard(final android.widget.EditText field) {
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

    private View buildHeaderActions() {
        subscribed = getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getBoolean("subscribed_" + channelId, false);
        notifyOn = getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getBoolean("notify_" + channelId, false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        row.setLayoutParams(rowParams);
        subscribeButton = Ui.button(this, "");
        subscribeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSubscribe();
            }
        });
        row.addView(subscribeButton);
        bellButton = new IconButton(this, IconButton.BELL, "Notifications");
        bellButton.setFlat(true);
        bellButton.setGlyphFraction(0.55f);
        LinearLayout.LayoutParams bellParams = new LinearLayout.LayoutParams(
                Ui.dp(this, 44), Ui.dp(this, 44));
        bellParams.setMargins(Ui.dp(this, 6), 0, 0, 0);
        row.addView(bellButton, bellParams);
        bellButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                notifyOn = !notifyOn;
                getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                        .putBoolean("notify_" + channelId, notifyOn).apply();
                refreshSubscribeUi();
                toast(notifyOn
                        ? "Notifications on for this channel on this device"
                        : "Notifications off for this channel");
            }
        });
        Button search = Ui.buttonWithIcon(this, "Search channel",
                IconButton.SEARCH);
        LinearLayout.LayoutParams searchParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        searchParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        row.addView(search, searchParams);
        search.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showChannelSearch();
            }
        });
        refreshSubscribeUi();
        return row;
    }

    private void refreshSubscribeUi() {
        if (subscribeButton != null) {
            subscribeButton.setText(subscribed
                    ? "Subscribed" : "Subscribe");
            subscribeButton.setBackground(Ui.chipBackground(this,
                    !subscribed));
            subscribeButton.setTextColor(subscribed
                    ? Ui.TEXT : android.graphics.Color.WHITE);
        }
        if (bellButton != null) {
            bellButton.setVisibility(subscribed
                    ? View.VISIBLE : View.GONE);
            bellButton.setTint(notifyOn ? Ui.ACCENT : Ui.TEXT);
            bellButton.setContentDescription(notifyOn
                    ? "Notifications on" : "Notifications off");
        }
    }

    private void toggleSubscribe() {
        if (!io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this)
                .signedIn()) {
            toast("Sign in from Home to subscribe");
            return;
        }
        final boolean target = !subscribed;
        subscribeHadFocus = subscribeButton.hasFocus();
        subscribeButton.setEnabled(false);
        InnerTube.Callback<Boolean> callback =
                new InnerTube.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean ok) {
                        if (isFinishing() || isDestroyed()) { return; }
                        subscribeButton.setEnabled(true);
                        if (tv && (subscribeHadFocus
                                || getCurrentFocus() == null)) {
                            subscribeButton.requestFocus();
                        }
                        subscribed = target;
                        getSharedPreferences("lite_prefs", MODE_PRIVATE)
                                .edit().putBoolean(
                                        "subscribed_" + channelId, target)
                                .apply();
                        refreshSubscribeUi();
                        toast(target ? "Subscribed" : "Unsubscribed");
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) { return; }
                        subscribeButton.setEnabled(true);
                        if (tv && (subscribeHadFocus
                                || getCurrentFocus() == null)) {
                            subscribeButton.requestFocus();
                        }
                        toast(message);
                    }
                };
        if (target) {
            io.github.shivytyahoo.youglidetube.lite.core.EngagementApi
                    .subscribe(this, channelId, callback);
        } else {
            io.github.shivytyahoo.youglidetube.lite.core.EngagementApi
                    .unsubscribe(this, channelId, callback);
        }
    }

    private void toast(String message) {
        Ui.safeToast(ChannelActivity.this, message,
                android.widget.Toast.LENGTH_SHORT);
    }

    private void showChannelSearch() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Search this channel", 19, Ui.TEXT, true));
        final android.widget.EditText field = new android.widget.EditText(this);
        field.setHint("Search videos");
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo
                .IME_ACTION_SEARCH);
        field.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 12));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 300),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 16));
        box.addView(field, fieldParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        Button go = Ui.buttonWithIcon(this, "Search", IconButton.SEARCH);
        box.addView(go);
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = field.getText().toString().trim();
                if (text.isEmpty()) {
                    toast("Type something to search");
                    field.requestFocus();
                    return;
                }
                Ui.safeDismiss(dialog);
                loadChannelSearch(text, null, false);
            }
        });
        field.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId,
                                                  android.view.KeyEvent event) {
                        String text = field.getText().toString().trim();
                        if (!text.isEmpty()) {
                            Ui.safeDismiss(dialog);
                            loadChannelSearch(text, null, false);
                            return true;
                        }
                        toast("Type something to search");
                        return true;
                    }
                });
        Ui.safeShow(ChannelActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        field.requestFocus();
        showKeyboard(field);
    }

    /**
     * After an append/error the user may already sit at the bottom,
     * so no scroll event will ever fire again. Re-invoke load-more
     * while still near the end, bounded so a dead continuation or a
     * page of duplicates cannot loop forever.
     */
    private void maybeLoadMoreAgain(final boolean freshAppended) {
        if (freshAppended) {
            loadMoreRetries = 0;
        }
        if (continuation == null || loadingMore
                || loadMoreRetries >= 3) {
            return;
        }
        GridView active = playlistGrid.getVisibility() == View.VISIBLE
                ? playlistGrid : grid;
        int total = active.getAdapter() == null ? 0
                : active.getAdapter().getCount();
        if (total >= MAX_ITEMS
                || active.getLastVisiblePosition() < total - 8) {
            return;
        }
        loadMoreRetries++;
        final int gen = tabGen;
        final String tabAtStart = activeTab;
        final String token = continuation;
        continuation = null;
        loadingMore = true;
        // Small delay on the error path so a failing server is not
        // hammered in a tight loop.
        active.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed() || gen != tabGen
                        || (tabAtStart == null
                                ? activeTab != null
                                : !tabAtStart.equals(activeTab))) {
                    loadingMore = false;
                    return;
                }
                if ("search".equals(activeTab)) {
                    loadChannelSearch(searchQuery, token, true);
                } else if (activeTab != null) {
                    loadTabPage(activeTab, token, true);
                } else {
                    load(token);
                }
            }
        }, freshAppended ? 0 : 800);
    }

    private void loadChannelSearch(final String text, final String token,
                                   final boolean append) {
        final int gen = append ? tabGen : ++tabGen;
        if (!append) {
            focusInvoker = getCurrentFocus();
            loadMoreRetries = 0;
            searchQuery = text;
            activeTab = "search";
            continuation = null;
            hideMessage();
            aboutScroll.setVisibility(View.GONE);
            playlistGrid.setVisibility(View.GONE);
            communityScroll.setVisibility(View.GONE);
            grid.setVisibility(View.VISIBLE);
            markSelectedTab();
            spinner.setVisibility(View.VISIBLE);
        }
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                .channelSearch(channelId, text, token,
                        new InnerTube.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.SearchApi.Result>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.SearchApi.Result
                                                         result) {
                                if (isFinishing() || isDestroyed()
                                        || gen != tabGen) {
                                    return;
                                }
                                spinner.setVisibility(View.GONE);
                                loadingMore = false;
                                continuation = result.page.continuation;
                                java.util.List<VideoItem> videos =
                                        new java.util.ArrayList<VideoItem>(
                                                result.page.videos);
                                if (videos.isEmpty()) {
                                    videos.addAll(result.shorts);
                                }
                                videos = io.github.shivytyahoo
                                        .youglidetube.lite.core
                                        .DiscoveryApi.filterAi(
                                                ChannelActivity.this,
                                                videos);
                                boolean fresh = true;
                                if (append) {
                                    java.util.List<VideoItem> deduped =
                                            dedupeFresh(videos);
                                    fresh = !deduped.isEmpty();
                                    adapter.addItems(deduped);
                                } else {
                                    adapter.setItems(videos);
                                    grid.setSelection(0);
                                }
                                if (videos.isEmpty() && !append) {
                                    showMessage("No results for \"" + text
                                            + "\" on this channel.", false);
                                } else {
                                    hideMessage();
                                    if (!append) {
                                        focusIfAllowed(grid);
                                    } else {
                                        maybeLoadMoreAgain(fresh);
                                    }
                                }
                            }

                            @Override
                            public void onError(String message) {
                                if (gen != tabGen) {
                                    return;
                                }
                                spinner.setVisibility(View.GONE);
                                loadingMore = false;
                                if (append) {
                                    continuation = token;
                                    if (loadMoreRetries >= 3) {
                                        toast("Could not load more.");
                                    } else {
                                        maybeLoadMoreAgain(false);
                                    }
                                } else {
                                    showMessage("Channel search failed.\n"
                                            + message, true);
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
            if (seen.add(item.id)) {
                fresh.add(item);
            }
        }
        return fresh;
    }

    private void markSelectedTab() {
        for (Button button : tabButtons) {
            Object tag = button.getTag();
            boolean selected = tag == null ? onVideosTab()
                    : tag.equals(activeTab);
            button.setBackground(Ui.chipBackground(this, selected));
            button.setTextColor(selected
                    ? android.graphics.Color.WHITE : Ui.TEXT_SECONDARY);
        }
        for (Button chip : sortButtons) {
            Object tag = chip.getTag();
            boolean selected = tag == null ? activeTab == null
                    : tag.equals(activeTab);
            chip.setBackground(Ui.chipBackground(this, selected));
            chip.setTextColor(selected
                    ? android.graphics.Color.WHITE : Ui.TEXT_SECONDARY);
        }
        if (sortRow != null) {
            sortRow.setVisibility(onVideosTab()
                    ? View.VISIBLE : View.GONE);
        }
    }

    private void hideMessage() {
        View box = ((ViewGroup) grid.getParent()).findViewWithTag("message");
        if (box != null) {
            box.setVisibility(View.GONE);
        }
    }

    @Override
    public void onBackPressed() {
        if (postSheet != null
                && postSheet.getVisibility() == View.VISIBLE) {
            closePostComments();
            return;
        }
        if (!onVideosTab() || activeTab != null) {
            // Search results / any other tab: Back lands on the
            // Videos tab before it leaves the channel.
            selectTab(null);
            if (tv) {
                for (Button button : tabButtons) {
                    if (button.getTag() == null) {
                        button.requestFocus();
                        break;
                    }
                }
            }
            return;
        }
        super.onBackPressed();
    }

    private void selectTab(String tab) {
        if (isSortToken(tab)) {
            selectSort(tab);
            return;
        }
        focusInvoker = getCurrentFocus();
        tabGen++;
        continuation = null;
        loadingMore = false;
        loadMoreRetries = 0;
        hideMessage();
        if ("search".equals(tab)) {
            if (!searchQuery.isEmpty()) {
                loadChannelSearch(searchQuery, null, false);
            }
            return;
        }
        activeTab = tab;
        markSelectedTab();
        if ("about".equals(tab)) {
            loadAbout();
            return;
        }
        if ("community".equals(tab)) {
            loadCommunity(null, false);
            return;
        }
        aboutScroll.setVisibility(View.GONE);
        communityScroll.setVisibility(View.GONE);
        playlistGrid.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
        if (tab == null) {
            load(null);
            return;
        }
        loadTabPage(tab, null, false);
    }

    /**
     * Warm the first comments page of the top visible posts while
     * the list is on screen, so the sheet opens instantly (same
     * method as video comments). Capped so a long list never floods
     * the network; deeper posts load on tap and then cache.
     */
    private void prefetchPostComments(
            java.util.List<io.github.shivytyahoo.youglidetube.lite
                    .core.DiscoveryApi.Post> posts) {
        int warmed = 0;
        for (io.github.shivytyahoo.youglidetube.lite.core
                .DiscoveryApi.Post post : posts) {
            if (warmed >= 5) {
                break;
            }
            if (post.commentEndpointParams == null
                    || post.commentEndpointParams.isEmpty()) {
                continue;
            }
            io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                    .prefetchPostComments(post);
            warmed++;
        }
    }

    private void loadCommunity(final String token, final boolean append) {
        final int gen = append ? tabGen : tabGen;
        if (!append) {
            communityContinuation = null;
            communityBox.removeAllViews();
            grid.setVisibility(View.GONE);
            playlistGrid.setVisibility(View.GONE);
            aboutScroll.setVisibility(View.GONE);
            communityScroll.setVisibility(View.VISIBLE);
            spinner.setVisibility(View.VISIBLE);
        }
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .communityPosts(channelId, token,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.Callback<io.github.shivytyahoo
                                .youglidetube.lite.core.DiscoveryApi
                                .PostsPage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                                         .youglidetube.lite
                                                         .core.DiscoveryApi
                                                         .PostsPage page) {
                                if (isFinishing() || isDestroyed()
                                        || gen != tabGen
                                        || !"community".equals(activeTab)) {
                                    return;
                                }
                                spinner.setVisibility(View.GONE);
                                loadingMore = false;
                                communityContinuation = page.continuation;
                                hideMessage();
                                if (page.posts.isEmpty() && !append) {
                                    showMessage("This channel has no "
                                            + "community posts.", false);
                                    return;
                                }
                                boolean moreHadFocus =
                                        communityMoreButton != null
                                                && communityMoreButton
                                                        .hasFocus();
                                if (append
                                        && communityMoreButton != null) {
                                    communityBox.removeView(
                                            communityMoreButton);
                                    communityMoreButton = null;
                                }
                                View firstNewCard = null;
                                for (io.github.shivytyahoo.youglidetube
                                        .lite.core.DiscoveryApi.Post post
                                        : page.posts) {
                                    View card = postCard(post);
                                    communityBox.addView(card);
                                    if (firstNewCard == null) {
                                        firstNewCard = card;
                                    }
                                }
                                prefetchPostComments(page.posts);
                                if (communityContinuation != null) {
                                    final Button more = Ui.button(
                                            ChannelActivity.this,
                                            "Load more posts");
                                    LinearLayout.LayoutParams params =
                                            new LinearLayout.LayoutParams(
                                                    ViewGroup.LayoutParams
                                                            .WRAP_CONTENT,
                                                    ViewGroup.LayoutParams
                                                            .WRAP_CONTENT);
                                    params.setMargins(0, Ui.dp(
                                            ChannelActivity.this, 8), 0,
                                            Ui.dp(ChannelActivity.this, 16));
                                    more.setLayoutParams(params);
                                    more.setOnClickListener(
                                            new View.OnClickListener() {
                                                @Override
                                                public void onClick(View v) {
                                                    focusInvoker = more;
                                                    more.setEnabled(false);
                                                    more.setText(
                                                            "Loading...");
                                                    loadingMore = true;
                                                    loadCommunity(
                                                            communityContinuation,
                                                            true);
                                                }
                                            });
                                    communityMoreButton = more;
                                    communityBox.addView(more);
                                }
                                if (!append
                                        && communityBox.getChildCount()
                                                > 0) {
                                    focusIfAllowed(
                                            communityBox.getChildAt(0));
                                } else if (append && tv
                                        && (moreHadFocus
                                                || getCurrentFocus()
                                                        == null)) {
                                    View target = firstNewCard != null
                                            ? firstNewCard
                                            : communityMoreButton;
                                    if (target != null) {
                                        target.requestFocus();
                                    }
                                }
                            }

                            @Override
                            public void onError(String message) {
                                if (gen != tabGen) {
                                    return;
                                }
                                spinner.setVisibility(View.GONE);
                                loadingMore = false;
                                if (append) {
                                    communityContinuation = token;
                                    if (communityMoreButton != null) {
                                        communityMoreButton
                                                .setEnabled(true);
                                        communityMoreButton.setText(
                                                "Load more posts");
                                        focusIfAllowed(
                                                communityMoreButton);
                                    }
                                    toast("Could not load more posts.");
                                } else {
                                    showMessage("Could not load "
                                            + "community posts.\n" + message,
                                            true);
                                }
                            }
                        });
    }

    private View postCard(final io.github.shivytyahoo.youglidetube.lite
            .core.DiscoveryApi.Post post) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 14));
        card.setFocusable(true);
        card.setClickable(true);
        int pad = Ui.dp(this, 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, Ui.dp(this, 12));
        card.setLayoutParams(params);
        String author = post.author;
        if (!post.publishedText.isEmpty()) {
            author += " - " + post.publishedText;
        }
        card.addView(Ui.text(this, author, 14, Ui.TEXT, true));
        if (!post.text.isEmpty()) {
            final TextView body = Ui.text(this, post.text, 15,
                    Ui.TEXT, false);
            body.setMaxLines(8);
            body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams bodyParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            bodyParams.setMargins(0, Ui.dp(this, 8), 0, 0);
            card.addView(body, bodyParams);
            if (post.text.length() > 280) {
                final Button more = Ui.button(this, "Read more");
                more.setTextSize(13);
                more.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean expanded = body.getMaxLines() != 8;
                        body.setMaxLines(expanded ? 8 : 40);
                        body.setEllipsize(expanded
                                ? android.text.TextUtils
                                        .TruncateAt.END : null);
                        more.setText(expanded
                                ? "Read more" : "Show less");
                    }
                });
                card.addView(more);
            }
        }
        if (!post.imageUrls.isEmpty()) {
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(Ui.rounded(this, Ui.SURFACE_LIGHT, 12));
            Ui.clipRounded(image, 12);
            int width = Ui.dp(this, tv ? 480 : 320);
            LinearLayout.LayoutParams imageParams =
                    new LinearLayout.LayoutParams(width, width * 3 / 4);
            imageParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            card.addView(image, imageParams);
            ThumbLoader.get(this).load(image, post.imageUrls.get(0), width);
        }
        for (io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .PollChoice choice : post.poll) {
            String label = choice.text;
            if (!choice.voteText.isEmpty()) {
                label += " - " + choice.voteText;
            } else if (choice.voteRatio >= 0) {
                label += " - " + Math.round(choice.voteRatio * 100) + "%";
            }
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.PollChoice pollChoice = choice;
            TextView choiceView = Ui.text(this,
                    (choice.selected ? "\u2713 " : "") + label,
                    14, Ui.TEXT, choice.selected);
            choiceView.setBackground(Ui.focusableBackground(this,
                    choice.selected ? Ui.SURFACE_LIGHT : Ui.SURFACE, 10));
            choiceView.setClickable(true);
            choiceView.setFocusable(true);
            choiceView.setContentDescription("Vote: " + choice.text);
            choiceView.setTag("post-poll-"
                    + post.poll.indexOf(choice));
            choiceView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    votePoll(post, pollChoice, card);
                }
            });
            choiceView.setPadding(Ui.dp(this, 12), Ui.dp(this, 10),
                    Ui.dp(this, 12), Ui.dp(this, 10));
            LinearLayout.LayoutParams choiceParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            choiceParams.setMargins(0, Ui.dp(this, 8), 0, 0);
            card.addView(choiceView, choiceParams);
        }
        if (!post.pollTotalText.isEmpty()) {
            TextView note = Ui.text(this, post.pollTotalText, 12,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams noteParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            noteParams.setMargins(0, Ui.dp(this, 6), 0, 0);
            card.addView(note, noteParams);
        }
        if (post.sharedVideo != null) {
            Button shared = Ui.button(this,
                    "Play video: " + post.sharedVideo.title);
            shared.setSingleLine(true);
            shared.setEllipsize(android.text.TextUtils.TruncateAt.END);
            shared.setMaxWidth(Ui.dp(this, tv ? 640 : 320));
            LinearLayout.LayoutParams sharedParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            sharedParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            shared.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openVideo(post.sharedVideo);
                }
            });
            card.addView(shared, sharedParams);
        }
        card.addView(postEngagementRow(post, card));
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPostComments(post, v);
            }
        });
        return card;
    }

    private void loadTabPage(final String tab, final String token,
                             final boolean append) {
        final int gen = tabGen;
        if (!append) {
            spinner.setVisibility(View.VISIBLE);
            hideMessage();
        }
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi.channelTab(
                channelId, tab, token,
                new InnerTube.Callback<io.github.shivytyahoo.youglidetube.lite
                        .core.SearchApi.Result>() {
                    @Override
                    public void onResult(io.github.shivytyahoo.youglidetube
                                                 .lite.core.SearchApi.Result
                                                 result) {
                        if (isFinishing() || isDestroyed()
                                || gen != tabGen || !tab.equals(activeTab)) {
                            return;
                        }
                        spinner.setVisibility(View.GONE);
                        loadingMore = false;
                        continuation = result.page.continuation;
                        java.util.List<VideoItem> videos =
                                new java.util.ArrayList<VideoItem>(
                                        result.page.videos);
                        if (videos.isEmpty()) {
                            videos.addAll(result.shorts);
                        }
                        videos = io.github.shivytyahoo.youglidetube
                                .lite.core.DiscoveryApi.filterAi(
                                        ChannelActivity.this, videos);
                        boolean playlistsTab = io.github.shivytyahoo
                                .youglidetube.lite.core.SearchApi
                                .TAB_PLAYLISTS.equals(tab);
                        if (!result.playlists.isEmpty()
                                && (playlistsTab || videos.isEmpty()
                                        || playlistGrid.getVisibility()
                                                == View.VISIBLE)) {
                            // The Playlists tab always shows
                            // playlists, even when the page also
                            // carries videos.
                            int before = playlistAdapter.getCount();
                            showPlaylists(result.playlists, append);
                            hideMessage();
                            if (append) {
                                maybeLoadMoreAgain(
                                        playlistAdapter.getCount()
                                                > before);
                            }
                            return;
                        }
                        if (playlistsTab && !append) {
                            showMessage("No playlists on this channel "
                                    + "yet.", false);
                            return;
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
                        }
                        if (videos.isEmpty() && !append) {
                            showMessage("Nothing here yet.", false);
                        } else {
                            hideMessage();
                            if (!append) {
                                focusIfAllowed(grid);
                            } else {
                                maybeLoadMoreAgain(fresh);
                            }
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (gen != tabGen) {
                            return;
                        }
                        spinner.setVisibility(View.GONE);
                        loadingMore = false;
                        if (append) {
                            continuation = token;
                            if (loadMoreRetries >= 3) {
                                toast("Could not load more.");
                            } else {
                                maybeLoadMoreAgain(false);
                            }
                        } else {
                            showMessage("Could not load this tab.\n"
                                    + message, true);
                        }
                    }
                });
    }

    private void showPlaylists(
            java.util.List<io.github.shivytyahoo.youglidetube.lite.core
                    .SearchApi.PlaylistResult> playlists, boolean append) {
        java.util.List<PlaylistCardAdapter.Card> cards =
                new java.util.ArrayList<PlaylistCardAdapter.Card>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        if (append) {
            for (int i = 0; i < playlistAdapter.getCount(); i++) {
                seen.add(playlistAdapter.getItem(i).id);
            }
        }
        for (io.github.shivytyahoo.youglidetube.lite.core.SearchApi
                .PlaylistResult playlist : playlists) {
            if (!seen.add(playlist.id)) {
                continue;
            }
            PlaylistCardAdapter.Card card = new PlaylistCardAdapter.Card();
            card.id = playlist.id;
            card.title = playlist.title;
            card.channel = playlist.channel;
            card.countText = playlist.countText;
            card.thumbUrl = playlist.thumbUrl;
            cards.add(card);
        }
        if (append) {
            playlistAdapter.addItems(cards);
        } else {
            playlistAdapter.setItems(cards);
            playlistGrid.setSelection(0);
        }
        grid.setVisibility(View.GONE);
        aboutScroll.setVisibility(View.GONE);
        communityScroll.setVisibility(View.GONE);
        playlistGrid.setVisibility(View.VISIBLE);
        if (!append) {
            focusIfAllowed(playlistGrid);
        }
    }

    private void showPlaylistMenu(
            final PlaylistCardAdapter.Card card) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        TextView heading = Ui.text(this, card.title, 17, Ui.TEXT, true);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(heading);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        Button open = Ui.button(this, "Open playlist");
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 10), 0, 0);
        box.addView(open, params);
        open.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                openPlaylist(card);
            }
        });
        Ui.safeShow(ChannelActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        open.requestFocus();
    }

    private void openPlaylist(PlaylistCardAdapter.Card card) {
        Intent intent = new Intent(this, PlaylistActivity.class);
        intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_ID, card.id);
        intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_TITLE, card.title);
        intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_THUMB, card.thumbUrl);
        intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_COUNT, card.countText);
        intent.putExtra(PlaylistActivity.EXTRA_PLAYLIST_CHANNEL, card.channel);
        startActivity(intent);
    }

    private void loadAbout() {
        final int gen = tabGen;
        spinner.setVisibility(View.VISIBLE);
        hideMessage();
        io.github.shivytyahoo.youglidetube.lite.core.SearchApi.channelAbout(
                channelId,
                new InnerTube.Callback<io.github.shivytyahoo.youglidetube.lite
                        .core.SearchApi.About>() {
                    @Override
                    public void onResult(io.github.shivytyahoo.youglidetube.lite
                                                 .core.SearchApi.About about) {
                        if (isFinishing() || isDestroyed()
                                || gen != tabGen) { return; }
                        spinner.setVisibility(View.GONE);
                        hideMessage();
                        renderAbout(about);
                    }

                    @Override
                    public void onError(String message) {
                        if (gen != tabGen) { return; }
                        spinner.setVisibility(View.GONE);
                        showMessage("Could not load About.\n" + message, true);
                    }
                });
    }

    /** Formatted About: clean description, stat icon rows, link rows. */
    private void renderAbout(io.github.shivytyahoo.youglidetube.lite
            .core.SearchApi.About about) {
        aboutBox.removeAllViews();
        if (!about.description.isEmpty()) {
            TextView description = Ui.text(this, "", 15, Ui.TEXT, false);
            description.setLineSpacing(0, 1.25f);
            Ui.setCleanLinks(description, about.description);
            // Link spans are touch-only; D-pad uses the link rows
            // below instead of dead stops inside the text.
            description.setFocusable(false);
            description.setFocusableInTouchMode(false);
            aboutBox.addView(description);
        }
        addAboutStat(IconButton.SUBSCRIPTIONS, about.subscriberText);
        addAboutStat(IconButton.PLAYLIST, about.videoCountText);
        addAboutStat(IconButton.TRENDING, about.viewCountText);
        addAboutStat(IconButton.HISTORY, about.joinedText);
        addAboutStat(IconButton.EXPLORE, about.country);
        if (!about.links.isEmpty()) {
            TextView heading = Ui.text(this, "Links", 16, Ui.TEXT, true);
            LinearLayout.LayoutParams headingParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            headingParams.setMargins(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
            aboutBox.addView(heading, headingParams);
            for (io.github.shivytyahoo.youglidetube.lite.core
                    .SearchApi.AboutLink link : about.links) {
                aboutBox.addView(aboutLinkRow(link));
            }
        }
        grid.setVisibility(View.GONE);
        playlistGrid.setVisibility(View.GONE);
        communityScroll.setVisibility(View.GONE);
        aboutScroll.setVisibility(View.VISIBLE);
        aboutScroll.scrollTo(0, 0);
        focusIfAllowed(aboutScroll);
    }

    private void addAboutStat(int icon, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(this, 12), 0, 0);
        IconButton glyph = new IconButton(this, icon, text);
        glyph.setFlat(true);
        glyph.setTint(Ui.TEXT_SECONDARY);
        glyph.setGlyphFraction(0.58f);
        glyph.setFocusable(false);
        row.addView(glyph, new LinearLayout.LayoutParams(
                Ui.dp(this, 28), Ui.dp(this, 28)));
        TextView label = Ui.text(this, text, 15, Ui.TEXT, false);
        LinearLayout.LayoutParams labelParams =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMargins(Ui.dp(this, 12), 0, 0, 0);
        row.addView(label, labelParams);
        aboutBox.addView(row, rowParams);
    }

    private View aboutLinkRow(final io.github.shivytyahoo.youglidetube
            .lite.core.SearchApi.AboutLink link) {
        final String target = Ui.unwrapUrl(
                link.url.isEmpty() ? link.displayText : link.url);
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
        rowParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        row.setLayoutParams(rowParams);
        IconButton glyph = new IconButton(this, IconButton.EXPLORE,
                link.title);
        glyph.setFlat(true);
        glyph.setTint(0xFF6CB2F5);
        glyph.setGlyphFraction(0.58f);
        glyph.setFocusable(false);
        row.addView(glyph, new LinearLayout.LayoutParams(
                Ui.dp(this, 28), Ui.dp(this, 28)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        String title = link.title.isEmpty()
                ? Ui.shortUrl(target) : link.title;
        TextView titleView = Ui.text(this, title, 15, Ui.TEXT, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView);
        TextView domain = Ui.text(this, Ui.shortUrl(target), 13,
                0xFF6CB2F5, false);
        domain.setSingleLine(true);
        domain.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(domain);
        LinearLayout.LayoutParams textsParams =
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.setMargins(Ui.dp(this, 12), 0, 0, 0);
        row.addView(texts, textsParams);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(target)));
                } catch (Exception ignored) {
                }
            }
        });
        return row;
    }

    private void load(final String token) {
        final int gen = tabGen;
        final boolean first = token == null;
        if (first) {
            spinner.setVisibility(View.VISIBLE);
            View message = ((ViewGroup) grid.getParent()).findViewWithTag("message");
            if (message != null) {
                message.setVisibility(View.GONE);
            }
        }
        InnerTube.channel(channelId, token, new InnerTube.Callback<ChannelPage>() {
            @Override
            public void onResult(ChannelPage result) {
                if (isFinishing() || isDestroyed() || gen != tabGen) { return; }
                spinner.setVisibility(View.GONE);
                loadingMore = false;
                continuation = result.page.continuation;
                if (first) {
                    if (!result.info.name.isEmpty()) {
                        nameView.setText(result.info.name);
                    }
                    StringBuilder metaLine = new StringBuilder();
                    if (!result.info.handle.isEmpty()) {
                        metaLine.append(result.info.handle);
                    }
                    if (!result.info.subscriberText.isEmpty()) {
                        if (metaLine.length() > 0) {
                            metaLine.append("  -  ");
                        }
                        metaLine.append(result.info.subscriberText);
                    }
                    if (!result.info.videoCountText.isEmpty()) {
                        if (metaLine.length() > 0) {
                            metaLine.append("  -  ");
                        }
                        metaLine.append(result.info.videoCountText);
                    }
                    subsView.setText(metaLine.toString());
                    if (!result.info.description.isEmpty()) {
                        descriptionView.setText(result.info.description);
                        descriptionView.setVisibility(View.VISIBLE);
                    }
                    if (result.info.avatarUrl != null
                            && !result.info.avatarUrl.isEmpty()) {
                        ThumbLoader.get(ChannelActivity.this).load(
                                avatarView, result.info.avatarUrl, Ui.dp(ChannelActivity.this, 176));
                    }
                    adapter.setItems(io.github.shivytyahoo.youglidetube
                            .lite.core.DiscoveryApi.filterAi(ChannelActivity.this,
                                    result.page.videos));
                    grid.setSelection(0);
                    if (!onVideosTab()) {
                        // Opened straight onto Posts: this load only
                        // filled the header, leave that tab alone.
                    } else if (result.page.videos.isEmpty()) {
                        showMessage("No videos on this channel yet.",
                                false);
                    } else {
                        hideMessage();
                        focusIfAllowed(grid);
                    }
                } else {
                    java.util.Set<String> seen = new java.util.HashSet<String>();
                    for (int i = 0; i < adapter.getCount(); i++) {
                        seen.add(adapter.getItem(i).id);
                    }
                    java.util.List<VideoItem> fresh =
                            new java.util.ArrayList<VideoItem>();
                    for (VideoItem item : io.github.shivytyahoo
                            .youglidetube.lite.core.DiscoveryApi
                            .filterAi(ChannelActivity.this, result.page.videos)) {
                        if (seen.add(item.id)) {
                            fresh.add(item);
                        }
                    }
                    adapter.addItems(fresh);
                    maybeLoadMoreAgain(!fresh.isEmpty());
                }
            }

            @Override
            public void onError(String message) {
                if (gen != tabGen) { return; }
                spinner.setVisibility(View.GONE);
                loadingMore = false;
                if (first && !onVideosTab()) {
                    // Header load behind the Posts tab: stay quiet.
                } else if (first) {
                    io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                            .log("Channel load failed: " + message);
                    showMessage("Could not load this channel.\n" + message,
                            true);
                } else {
                    continuation = token;
                    if (loadMoreRetries >= 3) {
                        toast("Could not load more.");
                    } else {
                        maybeLoadMoreAgain(false);
                    }
                }
            }
        });
    }

    private void showMessage(String message, boolean retry) {
        messageText.setText(message);
        // Empty states are not dead ends: always a focusable action.
        retryButton.setText(retry ? "Retry" : "Refresh");
        retryButton.setVisibility(View.VISIBLE);
        View box = ((ViewGroup) grid.getParent()).findViewWithTag("message");
        if (box != null) {
            box.setVisibility(View.VISIBLE);
        }
        View focus = getCurrentFocus();
        if (tv && (mayMoveFocus() || focus == grid
                || focus == playlistGrid
                || isDescendant(focus, communityBox)
                || focus == aboutScroll)) {
            retryButton.requestFocus();
        }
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

    /** Long-press menu: queue / Watch Later / save / channel. */
    private void showVideoMenu(final VideoItem item) {
        final String[] labels = {"Play next", "Add to queue",
                "Watch Later", "Save to playlist", "Open channel"};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        TextView heading = Ui.text(this, item.title, 17, Ui.TEXT, true);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(heading);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(box);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(scroll)
                        .create();
        Button first = null;
        for (final String label : labels) {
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
                        io.github.shivytyahoo.youglidetube.lite.core
                                .QueueStore.playNext(ChannelActivity.this,
                                        item);
                        toast("Playing next");
                    } else if ("Add to queue".equals(label)) {
                        io.github.shivytyahoo.youglidetube.lite.core
                                .QueueStore.add(ChannelActivity.this, item);
                        toast("Added to queue");
                    } else if ("Watch Later".equals(label)) {
                        boolean saved = io.github.shivytyahoo.youglidetube
                                .lite.core.LibraryStore.toggleWatchLater(
                                        ChannelActivity.this, item);
                        toast(saved ? "Saved to Watch Later"
                                : "Removed from Watch Later");
                    } else if ("Save to playlist".equals(label)) {
                        showSaveToPlaylist(item);
                    } else if (!item.channelId.isEmpty()
                            && !item.channelId.equals(channelId)) {
                        openChannel(item);
                    } else {
                        toast("You are already on this channel");
                    }
                }
            });
        }
        Ui.safeShow(ChannelActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        if (first != null) {
            first.requestFocus();
        }
    }

    private void showSaveToPlaylist(final VideoItem item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Save to playlist", 18, Ui.TEXT, true));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.addView(box);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(scroll)
                        .create();
        Button first = null;
        for (final io.github.shivytyahoo.youglidetube.lite.core
                .LibraryStore.Playlist playlist : io.github.shivytyahoo
                .youglidetube.lite.core.LibraryStore.userPlaylists(this)) {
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
                            .core.LibraryStore.addVideo(
                                    ChannelActivity.this, playlist.id, item);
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
                io.github.shivytyahoo.youglidetube.lite.core.LibraryStore
                        .Playlist playlist = io.github.shivytyahoo
                        .youglidetube.lite.core.LibraryStore
                        .createPlaylist(ChannelActivity.this,
                                "Saved videos");
                if (playlist == null) {
                    toast("Playlist limit reached");
                    return;
                }
                boolean added = io.github.shivytyahoo.youglidetube.lite.core
                        .LibraryStore.addVideo(ChannelActivity.this,
                                playlist.id, item);
                toast(added ? "Saved to " + playlist.name
                        : "Playlist created, but the video was not saved");
            }
        });
        Ui.safeShow(ChannelActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(android.graphics.Color.TRANSPARENT));
        }
        if (first != null) {
            first.requestFocus();
        }
    }

    private void openVideo(VideoItem item) {
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, item.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, item.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, item.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR, item.channelAvatarUrl);
        startActivity(intent);
    }

    private void openChannel(VideoItem item) {
        Intent intent = new Intent(this, ChannelActivity.class);
        intent.putExtra(EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(EXTRA_CHANNEL_NAME, item.channel);
        intent.putExtra(EXTRA_CHANNEL_AVATAR, item.channelAvatarUrl);
        startActivity(intent);
    }

    private static boolean isDescendant(android.view.View view,
                                        android.view.View ancestor) {
        android.view.View node = view;
        while (node != null) {
            if (node == ancestor) {
                return true;
            }
            android.view.ViewParent parent = node.getParent();
            node = parent instanceof android.view.View
                    ? (android.view.View) parent : null;
        }
        return false;
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (tv && postSheet != null
                && postSheet.getVisibility()
                        == android.view.View.VISIBLE
                && event.getAction()
                        == android.view.KeyEvent.ACTION_DOWN) {
            // The post-comments sheet owns the remote while open:
            // focus must not escape to cards/tabs behind it.
            int code = event.getKeyCode();
            boolean arrow = code
                    == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                    || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == android.view.KeyEvent.KEYCODE_DPAD_UP
                    || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
            boolean centre = code
                    == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || code == android.view.KeyEvent.KEYCODE_ENTER;
            android.view.View focus = getCurrentFocus();
            if ((arrow || centre)
                    && !isDescendant(focus, postSheet)) {
                postCommentsList.requestFocus();
                return true;
            }
            if (focus == postCommentField
                    && (code == android.view.KeyEvent.KEYCODE_DPAD_UP
                            || code == android.view.KeyEvent
                                    .KEYCODE_DPAD_DOWN)) {
                // Up/Down leave the composer only inside the sheet.
                int direction = code
                        == android.view.KeyEvent.KEYCODE_DPAD_UP
                        ? android.view.View.FOCUS_UP
                        : android.view.View.FOCUS_DOWN;
                android.view.View next =
                        postSheet.focusSearch(focus, direction);
                if (next == null || next == focus
                        || !isDescendant(next, postSheet)) {
                    return true;
                }
                next.requestFocus();
                return true;
            }
            if (arrow && focus != null
                    && !(focus instanceof android.widget.EditText)) {
                int direction = code
                        == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                        ? android.view.View.FOCUS_LEFT
                        : code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                        ? android.view.View.FOCUS_RIGHT
                        : code == android.view.KeyEvent.KEYCODE_DPAD_UP
                        ? android.view.View.FOCUS_UP
                        : android.view.View.FOCUS_DOWN;
                android.view.View next =
                        postSheet.focusSearch(focus, direction);
                if (next == null || next == focus
                        || !isDescendant(next, postSheet)) {
                    return true; // edge: stay in the sheet
                }
                next.requestFocus();
                return true;
            }
        }
        // Long-press OK on a focused card opens the video menu.
        if (tv && event.getAction() == android.view.KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 1
                && (event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                || event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)
                && getCurrentFocus() == grid) {
            int selected = grid.getSelectedItemPosition();
            if (selected >= 0 && selected < adapter.getCount()) {
                showVideoMenu(adapter.getItem(selected));
                return true;
            }
        }
        if (tv && event.getAction() == android.view.KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 1
                && (event.getKeyCode()
                        == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                        || event.getKeyCode()
                                == android.view.KeyEvent.KEYCODE_ENTER)
                && getCurrentFocus() == playlistGrid) {
            int selected = playlistGrid.getSelectedItemPosition();
            if (selected >= 0
                    && selected < playlistAdapter.getCount()) {
                showPlaylistMenu(playlistAdapter.getItem(selected));
                return true;
            }
        }
        if (tv && event.getAction()
                == android.view.KeyEvent.ACTION_DOWN
                && getCurrentFocus() == null) {
            int code = event.getKeyCode();
            if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                    || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == android.view.KeyEvent.KEYCODE_DPAD_UP
                    || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                    || code == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || code == android.view.KeyEvent.KEYCODE_ENTER) {
                // Focus fell out of the window: first key puts a
                // visible selection back on the active content,
                // never the header or an empty grid behind a
                // message.
                android.view.View messageBox =
                        ((ViewGroup) grid.getParent())
                                .findViewWithTag("message");
                android.view.View target;
                if (messageBox != null && messageBox.getVisibility()
                        == android.view.View.VISIBLE) {
                    target = retryButton;
                } else if (playlistGrid.getVisibility()
                        == android.view.View.VISIBLE
                        && playlistAdapter.getCount() > 0) {
                    target = playlistGrid;
                } else if (communityScroll.getVisibility()
                        == android.view.View.VISIBLE
                        && communityBox.getChildCount() > 0) {
                    target = Ui.firstFocusable(communityBox);
                } else if (aboutScroll.getVisibility()
                        == android.view.View.VISIBLE) {
                    target = aboutScroll;
                } else if (grid.getVisibility()
                        == android.view.View.VISIBLE
                        && adapter.getCount() > 0) {
                    target = grid;
                } else {
                    target = Ui.firstFocusable(findViewById(
                            android.R.id.content));
                }
                if (target != null) {
                    target.requestFocus();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ------------------------------------------------ post engagement

    private boolean requirePostSignIn(String what) {
        if (io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this)
                .signedIn()) {
            return true;
        }
        toast("Sign in from Home to " + what);
        return false;
    }

    private View postEngagementRow(
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.Post post, final View card) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        row.setLayoutParams(rowParams);
        IconButton like = new IconButton(this, IconButton.LIKE, "Like post");
        like.setTag("post-like");
        like.setFlat(true);
        like.setTint(Ui.TEXT_SECONDARY);
        like.setGlyphFraction(0.58f);
        like.setActiveState(post.isLiked);
        like.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                votePost(post, true, card);
            }
        });
        row.addView(like, new LinearLayout.LayoutParams(
                Ui.dp(this, 36), Ui.dp(this, 36)));
        if (!post.likeText.isEmpty()) {
            row.addView(Ui.text(this, post.likeText, 13,
                    Ui.TEXT_SECONDARY, false));
        }
        IconButton dislike = new IconButton(this, IconButton.DISLIKE,
                "Dislike post");
        dislike.setTag("post-dislike");
        dislike.setFlat(true);
        dislike.setTint(Ui.TEXT_SECONDARY);
        dislike.setGlyphFraction(0.58f);
        dislike.setActiveState(post.isDisliked);
        dislike.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                votePost(post, false, card);
            }
        });
        LinearLayout.LayoutParams dislikeParams =
                new LinearLayout.LayoutParams(
                        Ui.dp(this, 36), Ui.dp(this, 36));
        dislikeParams.setMargins(Ui.dp(this, 10), 0, 0, 0);
        row.addView(dislike, dislikeParams);
        IconButton comments = new IconButton(this, IconButton.COMMENTS,
                "Post comments");
        comments.setTag("post-comments");
        comments.setFlat(true);
        comments.setTint(Ui.TEXT_SECONDARY);
        comments.setGlyphFraction(0.58f);
        comments.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPostComments(post, card);
            }
        });
        LinearLayout.LayoutParams commentsParams =
                new LinearLayout.LayoutParams(
                        Ui.dp(this, 36), Ui.dp(this, 36));
        commentsParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
        row.addView(comments, commentsParams);
        String commentLabel = post.commentText.isEmpty()
                ? "Comments" : post.commentText;
        TextView commentText = Ui.text(this, commentLabel, 13,
                Ui.TEXT_SECONDARY, true);
        commentText.setPadding(Ui.dp(this, 4), Ui.dp(this, 8),
                Ui.dp(this, 8), Ui.dp(this, 8));
        commentText.setTag("post-comments-text");
        commentText.setClickable(true);
        commentText.setFocusable(true);
        commentText.setBackground(Ui.focusableBackground(this,
                android.graphics.Color.TRANSPARENT, 8));
        commentText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPostComments(post, card);
            }
        });
        row.addView(commentText);
        return row;
    }

    private View refreshPostCard(
            io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.Post post,
            View oldCard) {
        if (oldCard == null || oldCard.getParent() == null) {
            return oldCard;
        }
        ViewGroup parent = (ViewGroup) oldCard.getParent();
        int at = parent.indexOfChild(oldCard);
        View focused = oldCard.findFocus();
        boolean hadFocus = oldCard.hasFocus() || focused != null;
        Object role = focused == null ? null : focused.getTag();
        parent.removeViewAt(at);
        View fresh = postCard(post);
        parent.addView(fresh, at);
        if (hadFocus && tv) {
            // Land back on the equivalent control (like/dislike/
            // poll choice/comments), not the whole card. When the
            // rebuild is async and focus has moved elsewhere,
            // hadFocus is false and nothing is yanked.
            View target = role instanceof String
                    ? fresh.findViewWithTag(role) : null;
            (target != null ? target : fresh).requestFocus();
        }
        return fresh;
    }

    private interface PostEndpointPicker {
        String pick(io.github.shivytyahoo.youglidetube.lite.core
                .DiscoveryApi.Post fresh);
    }

    /**
     * Fresh-endpoint refresher for a post/poll vote: re-fetches the
     * posts page, finds the same post, copies its fresh endpoints,
     * answers the picked one. Used once after a stale refusal.
     */
    private io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
            .TokenRefresher postRefresher(
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.Post post,
            final PostEndpointPicker picker) {
        return new io.github.shivytyahoo.youglidetube.lite.core
                .AccountExtras.TokenRefresher() {
            @Override
            public void refresh(
                    final InnerTube.Callback<String> cb) {
                io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                        .communityPosts(channelId, null,
                                new io.github.shivytyahoo.youglidetube
                                        .lite.core.DiscoveryApi
                                        .Callback<io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .DiscoveryApi.PostsPage>() {
                                    @Override
                                    public void onResult(
                                            io.github.shivytyahoo
                                                    .youglidetube.lite
                                                    .core.DiscoveryApi
                                                    .PostsPage page) {
                                        for (io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .DiscoveryApi.Post fresh
                                                : page.posts) {
                                            if (!post.id.equals(
                                                    fresh.id)) {
                                                continue;
                                            }
                                            post.likeEndpointJson =
                                                    fresh.likeEndpointJson;
                                            post.unlikeEndpointJson =
                                                    fresh.unlikeEndpointJson;
                                            post.dislikeEndpointJson =
                                                    fresh.dislikeEndpointJson;
                                            post.undislikeEndpointJson =
                                                    fresh.undislikeEndpointJson;
                                            for (int i = 0;
                                                    i < post.poll.size()
                                                    && i < fresh.poll
                                                            .size();
                                                    i++) {
                                                post.poll.get(i)
                                                        .voteEndpointJson =
                                                        fresh.poll.get(i)
                                                                .voteEndpointJson;
                                            }
                                            String token =
                                                    picker.pick(post);
                                            if (token == null
                                                    || token.isEmpty()) {
                                                cb.onError("No fresh "
                                                        + "endpoint for "
                                                        + "this post.");
                                            } else {
                                                cb.onResult(token);
                                            }
                                            return;
                                        }
                                        cb.onError("This post is no "
                                                + "longer available.");
                                    }

                                    @Override
                                    public void onError(String message) {
                                        cb.onError(message);
                                    }
                                });
            }
        };
    }

    private void votePost(
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.Post post, final boolean like,
            final View card) {
        if (!requirePostSignIn(like ? "like posts" : "dislike posts")) {
            return;
        }
        if (!votesInFlight.add("post:" + post.id)) {
            return; // double-tap: one vote in flight per post
        }
        final String endpoint = like
                ? (post.isLiked ? post.unlikeEndpointJson
                        : post.likeEndpointJson)
                : (post.isDisliked ? post.undislikeEndpointJson
                        : post.dislikeEndpointJson);
        if (endpoint == null || endpoint.isEmpty()) {
            votesInFlight.remove("post:" + post.id);
            toast("This post cannot be reacted to here. "
                    + "Try signing in with web login.");
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("Post vote no endpoint like=" + like);
            return;
        }
        final boolean wasLiked = post.isLiked;
        final boolean wasDisliked = post.isDisliked;
        final String wasLikeText = post.likeText;
        if (like) {
            post.isLiked = !wasLiked;
            if (post.isLiked) {
                post.isDisliked = false;
            }
            post.likeText = adjustCountText(post.likeText,
                    post.isLiked ? 1 : -1);
        } else {
            post.isDisliked = !wasDisliked;
            if (post.isDisliked && wasLiked) {
                post.isLiked = false;
                post.likeText = adjustCountText(post.likeText, -1);
            }
        }
        final View rebuilt = refreshPostCard(post, card);
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .performCommentActionWithRefresh(this, endpoint,
                        postRefresher(post, new PostEndpointPicker() {
                            @Override
                            public String pick(
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.DiscoveryApi
                                            .Post fresh) {
                                return like
                                        ? (wasLiked
                                                ? fresh.unlikeEndpointJson
                                                : fresh.likeEndpointJson)
                                        : (wasDisliked
                                                ? fresh.undislikeEndpointJson
                                                : fresh.dislikeEndpointJson);
                            }
                        }),
                        new InnerTube.Callback<Boolean>() {
                            @Override
                            public void onResult(Boolean ok) {
                                votesInFlight.remove("post:" + post.id);
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.Diagnostics.log(
                                                "Post vote accepted like="
                                                        + like);
                            }

                            @Override
                            public void onError(String message) {
                                votesInFlight.remove("post:" + post.id);
                                post.isLiked = wasLiked;
                                post.isDisliked = wasDisliked;
                                post.likeText = wasLikeText;
                                refreshPostCard(post, rebuilt);
                                toast(message);
                            }
                        });
    }

    private static String adjustCountText(String text, int delta) {
        if (text == null || text.trim().isEmpty()) {
            return delta > 0 ? "1" : text;
        }
        String t = text.trim();
        long mult = 1;
        char last = t.charAt(t.length() - 1);
        if (last == 'K' || last == 'k') {
            mult = 1000;
            t = t.substring(0, t.length() - 1);
        } else if (last == 'M' || last == 'm') {
            mult = 1000000;
            t = t.substring(0, t.length() - 1);
        } else if (last == 'B' || last == 'b') {
            mult = 1000000000L;
            t = t.substring(0, t.length() - 1);
        }
        try {
            long value = Math.round(
                    Double.parseDouble(t.replace(",", "")) * mult);
            value = Math.max(0, value + delta);
            return io.github.shivytyahoo.youglidetube.lite.core
                    .CommunityApi.formatCount(value);
        } catch (Exception e) {
            return text;
        }
    }

    private void votePoll(
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.Post post,
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.PollChoice choice, final View card) {
        if (!requirePostSignIn("vote in polls")) {
            return;
        }
        if (!votesInFlight.add("poll:" + post.id)) {
            return;
        }
        if (choice.voteEndpointJson == null
                || choice.voteEndpointJson.isEmpty()) {
            votesInFlight.remove("poll:" + post.id);
            toast("Poll voting is not available for this post here.");
            io.github.shivytyahoo.youglidetube.lite.core.Diagnostics
                    .log("Poll vote no endpoint");
            return;
        }
        final boolean[] wasSelected = new boolean[post.poll.size()];
        for (int i = 0; i < post.poll.size(); i++) {
            wasSelected[i] = post.poll.get(i).selected;
        }
        for (io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .PollChoice c : post.poll) {
            c.selected = c == choice;
        }
        final View rebuilt = refreshPostCard(post, card);
        final int choiceIndex = post.poll.indexOf(choice);
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .performCommentActionWithRefresh(this,
                        choice.voteEndpointJson,
                        postRefresher(post, new PostEndpointPicker() {
                            @Override
                            public String pick(
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.DiscoveryApi
                                            .Post fresh) {
                                return choiceIndex >= 0
                                        && choiceIndex < fresh.poll.size()
                                        ? fresh.poll.get(choiceIndex)
                                                .voteEndpointJson
                                        : "";
                            }
                        }),
                        new InnerTube.Callback<Boolean>() {
                            @Override
                            public void onResult(Boolean ok) {
                                votesInFlight.remove("poll:" + post.id);
                                toast("Vote counted.");
                                // Percentages only ride the signed-in
                                // post list after voting; pull the
                                // fresh numbers into this card.
                                refreshPollResults(post, rebuilt);
                            }

                            @Override
                            public void onError(String message) {
                                votesInFlight.remove("poll:" + post.id);
                                for (int i = 0; i < post.poll.size()
                                        && i < wasSelected.length; i++) {
                                    post.poll.get(i).selected =
                                            wasSelected[i];
                                }
                                refreshPostCard(post, rebuilt);
                                toast(message);
                            }
                        });
    }

    /** Merge fresh poll ratios/total (and like state) into a card. */
    private void refreshPollResults(
            final io.github.shivytyahoo.youglidetube.lite.core
                    .DiscoveryApi.Post post, final View card) {
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .communityPosts(channelId, null,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.Callback<io.github
                                .shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.PostsPage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.DiscoveryApi
                                    .PostsPage page) {
                                for (io.github.shivytyahoo
                                        .youglidetube.lite.core
                                        .DiscoveryApi.Post fresh
                                        : page.posts) {
                                    if (!post.id.equals(fresh.id)) {
                                        continue;
                                    }
                                    post.pollTotalText =
                                            fresh.pollTotalText;
                                    post.likeText = fresh.likeText;
                                    post.isLiked = fresh.isLiked;
                                    post.isDisliked = fresh.isDisliked;
                                    for (int i = 0; i < post.poll.size()
                                            && i < fresh.poll.size();
                                            i++) {
                                        io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .DiscoveryApi.PollChoice
                                                mine = post.poll.get(i);
                                        io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .DiscoveryApi.PollChoice
                                                theirs =
                                                fresh.poll.get(i);
                                        mine.voteRatio =
                                                theirs.voteRatio;
                                        mine.voteText = theirs.voteText;
                                        mine.selected = theirs.selected;
                                        if (!theirs.voteEndpointJson
                                                .isEmpty()) {
                                            mine.voteEndpointJson =
                                                    theirs
                                                    .voteEndpointJson;
                                        }
                                    }
                                    refreshPostCard(post, card);
                                    return;
                                }
                            }

                            @Override
                            public void onError(String message) {
                                // Vote already counted; percentages
                                // show on next Posts open.
                            }
                        });
    }

    // ------------------------------------------- post comments sheet

    private LinearLayout buildPostCommentsSheet() {
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(tv ? 0xF2161616 : 0xE6161616);
        float r = Ui.dp(this, 20);
        bg.setCornerRadii(tv
                ? new float[]{r, r, 0, 0, 0, 0, r, r}
                : new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(bg);
        int pad = Ui.dp(this, 16);
        sheet.setPadding(pad, Ui.dp(this, 10), pad, pad);
        sheet.setClickable(true);
        sheet.setFocusable(false);
        sheet.setFocusableInTouchMode(false);
        View handle = new View(this);
        handle.setBackground(Ui.rounded(this, Ui.BORDER, 999));
        LinearLayout.LayoutParams handleParams =
                new LinearLayout.LayoutParams(
                        Ui.dp(this, 40), Ui.dp(this, 4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.setMargins(0, 0, 0, Ui.dp(this, 10));
        sheet.addView(handle, handleParams);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        postCommentsTitle = Ui.text(this, "Comments", 18, Ui.TEXT, true);
        header.addView(postCommentsTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        IconButton close = new IconButton(this, IconButton.CLOSE,
                "Close comments");
        close.setFlat(true);
        close.setGlyphFraction(0.5f);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePostComments();
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 48 : 40), Ui.dp(this, tv ? 48 : 40)));
        sheet.addView(header);
        LinearLayout postChips = new LinearLayout(this);
        postChips.setOrientation(LinearLayout.HORIZONTAL);
        String[] postLabels = {"Top", "Newest", "Oldest", "Timed"};
        for (int i = 0; i < postLabels.length; i++) {
            final int chipIndex = i;
            Button chip = Ui.button(this, postLabels[i]);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (chipIndex == 3) {
                        postCommentsTimedOnly =
                                !postCommentsTimedOnly;
                        postCommentsAdapter.applySort(
                                postCommentSort,
                                postCommentsTimedOnly);
                    } else {
                        postCommentSort = chipIndex;
                        // Oldest reads the Newest (slot 1)
                        // continuation and reverses whole threads.
                        int tokenIndex = chipIndex == 2 ? 1 : chipIndex;
                        if (tokenIndex < postSortTokens.size()
                                && !postSortTokens.get(tokenIndex)
                                        .isEmpty()
                                && activePost != null
                                && !postCommentsLoading
                                && !postSortReplacePending) {
                            postSortReplacePending = true;
                            postCommentsGen++;
                            loadPostComments(postSortTokens
                                    .get(tokenIndex), false);
                        } else {
                            postCommentsAdapter.applySort(
                                    postCommentSort,
                                    postCommentsTimedOnly);
                        }
                    }
                    refreshPostSortChips();
                }
            });
            postSortChips[i] = chip;
            LinearLayout.LayoutParams chipParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            chipParams.setMargins(0, Ui.dp(this, 8), Ui.dp(this, 8),
                    Ui.dp(this, 8));
            postChips.addView(chip, chipParams);
        }
        sheet.addView(postChips);
        refreshPostSortChips();
        postCommentsStatus = Ui.text(this, "", 13,
                Ui.TEXT_SECONDARY, false);
        sheet.addView(postCommentsStatus);
        postCommentsAdapter = new PostCommentsAdapter();
        postCommentsList = new android.widget.ListView(this);
        postCommentsList.setAdapter(postCommentsAdapter);
        postCommentsList.setDivider(null);
        postCommentsList.setSelector(Ui.focusRing(this));
        postCommentsList.setDrawSelectorOnTop(true);
        postCommentsList.setFocusable(true);
        postCommentsList.setOnScrollListener(
                new AbsListView.OnScrollListener() {
                    @Override
                    public void onScrollStateChanged(AbsListView v, int s) {
                    }

                    @Override
                    public void onScroll(AbsListView v, int first,
                                         int visible, int total) {
                        if (postCommentsContinuation != null
                                && !postCommentsLoading
                                && first + visible >= total - 4) {
                            String token = postCommentsContinuation;
                            postCommentsContinuation = null;
                            loadPostComments(token, true);
                        }
                    }
                });
        postCommentsList.setOnItemClickListener(
                new AdapterView.OnItemClickListener() {
                    @Override
                    public void onItemClick(AdapterView<?> parent,
                                            View view, int position,
                                            long id) {
                        Object item = postCommentsAdapter
                                .getItem(position);
                        if (item instanceof io.github.shivytyahoo
                                .youglidetube.lite.core.Models
                                .CommentItem) {
                            showPostCommentMenu(
                                    (io.github.shivytyahoo
                                            .youglidetube.lite.core
                                            .Models.CommentItem) item);
                        }
                    }
                });
        sheet.addView(postCommentsList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        postCommentField = new android.widget.EditText(this);
        postCommentField.setHint("Add a comment");
        postCommentField.setHintTextColor(Ui.TEXT_SECONDARY);
        postCommentField.setTextColor(Ui.TEXT);
        postCommentField.setSingleLine(true);
        postCommentField.setBackground(Ui.focusableBackground(this,
                Ui.SURFACE, 999));
        postCommentField.setPadding(Ui.dp(this, 16), Ui.dp(this, 10),
                Ui.dp(this, 16), Ui.dp(this, 10));
        composer.addView(postCommentField, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        postCommentButton = Ui.button(this, "Post");
        LinearLayout.LayoutParams postParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        postParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        composer.addView(postCommentButton, postParams);
        postCommentButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = postCommentField.getText().toString().trim();
                if (text.isEmpty()) {
                    toast("Write something first.");
                    return;
                }
                postPostComment(text);
            }
        });
        LinearLayout.LayoutParams composerParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        composerParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        sheet.addView(composer, composerParams);
        return sheet;
    }

    private void refreshPostSortChips() {
        for (int i = 0; i < postSortChips.length; i++) {
            Button chip = postSortChips[i];
            if (chip == null) {
                continue;
            }
            boolean active = i == 3 ? postCommentsTimedOnly
                    : postCommentSort == i;
            chip.setBackground(Ui.chipBackground(this, active));
            chip.setTextColor(active
                    ? android.graphics.Color.WHITE : Ui.TEXT);
        }
    }

    private void openPostComments(
            io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.Post post,
            View card) {
        activePost = post;
        lastPostCard = card;
        postCommentSort = 0;
        postCommentsTimedOnly = false;
        postSortTokens.clear();
        postSortReplacePending = false;
        refreshPostSortChips();
        postCommentsGen++;
        postCommentsContinuation = null;
        postCreateCandidates.clear();
        postReplyContinuations.clear();
        pendingPostOwnText = "";
        pendingPostOwnRetries = 0;
        postCommentsAdapter.setItems(
                new java.util.ArrayList<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.CommentItem>());
        postCommentsTitle.setText(post.commentText.isEmpty()
                ? "Comments" : "Comments  " + post.commentText);
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .PostCommentsPage cached = io.github.shivytyahoo
                .youglidetube.lite.core.DiscoveryApi
                .cachedPostComments(post.id);
        if (cached != null) {
            postCommentsAdapter.setItems(cached.page.comments);
            postCommentsStatus.setText(
                    cached.page.comments.isEmpty()
                            ? "No comments yet." : "");
        } else {
            postCommentsStatus.setText("Loading comments...");
        }
        postSheet.setVisibility(View.VISIBLE);
        Ui.fadeIn(postSheet);
        if (tv) {
            postCommentsList.requestFocus();
        }
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.log(
                "Post comments sheet opened post=" + post.id);
        loadPostComments(null, false);
    }

    private void closePostComments() {
        postSheet.setVisibility(View.GONE);
        postCommentsGen++;
        activePost = null;
        if (tv) {
            // The card may have been rebuilt while the sheet was
            // open; focusing a detached view fails silently.
            if (lastPostCard != null
                    && lastPostCard.isAttachedToWindow()
                    && lastPostCard.isShown()) {
                lastPostCard.requestFocus();
            } else if (communityScroll.getVisibility()
                    == android.view.View.VISIBLE
                    && communityBox.getChildCount() > 0) {
                android.view.View first =
                        Ui.firstFocusable(communityBox);
                if (first != null) {
                    first.requestFocus();
                }
            } else if (grid != null
                    && grid.getVisibility()
                            == android.view.View.VISIBLE
                    && adapter.getCount() > 0) {
                grid.requestFocus();
            } else {
                android.view.View first = Ui.firstFocusable(
                        findViewById(android.R.id.content));
                if (first != null) {
                    first.requestFocus();
                }
            }
        }
    }

    private void loadPostComments(final String token,
                                  final boolean append) {
        final io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .Post post = activePost;
        if (post == null || postCommentsLoading) {
            return;
        }
        final int gen = postCommentsGen;
        postCommentsLoading = true;
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .postComments(post, token,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.Callback<io.github
                                .shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.PostCommentsPage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.DiscoveryApi
                                    .PostCommentsPage result) {
                                if (isFinishing() || isDestroyed()
                                        || gen != postCommentsGen
                                        || activePost != post) {
                                    return;
                                }
                                postCommentsLoading = false;
                                postCommentsRetries = 0;
                                postCommentsContinuation =
                                        result.page.continuation;
                                if (!result.page.sortTokens.isEmpty()) {
                                    postSortTokens.clear();
                                    postSortTokens.addAll(
                                            result.page.sortTokens);
                                }
                                if (!result.createCandidates.isEmpty()) {
                                    postCreateCandidates.clear();
                                    postCreateCandidates.addAll(
                                            result.createCandidates);
                                }
                                if (!result.page.countText.isEmpty()) {
                                    postCommentsTitle.setText(
                                            "Comments  "
                                                    + result.page.countText);
                                }
                                if (append) {
                                    postCommentsAdapter.addItems(
                                            result.page.comments);
                                } else {
                                    java.util.List<io.github.shivytyahoo
                                            .youglidetube.lite.core.Models
                                            .CommentItem> fresh =
                                            new java.util.ArrayList<io.github
                                                    .shivytyahoo.youglidetube
                                                    .lite.core.Models
                                                    .CommentItem>(
                                                    result.page.comments);
                                    if (!pendingPostOwnText.isEmpty()) {
                                        movePostOwnToTop(fresh);
                                    }
                                    postCommentsAdapter.setItems(fresh);
                                    postSortReplacePending = false;
                                }
                                postCommentsAdapter.applySort(
                                        postCommentSort,
                                        postCommentsTimedOnly);
                                postCommentsStatus.setText(
                                        postCommentsAdapter.getCount() == 0
                                                ? "No comments yet." : "");
                            }

                            @Override
                            public void onError(String message) {
                                if (gen != postCommentsGen) {
                                    return;
                                }
                                postCommentsLoading = false;
                                if (append) {
                                    postCommentsContinuation = token;
                                    if (postCommentsRetries < 2) {
                                        // Already at the bottom: no
                                        // scroll event will retry.
                                        postCommentsRetries++;
                                        postCommentsList.postDelayed(
                                                new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        if (activePost
                                                                != null
                                                                && !postCommentsLoading
                                                                && postCommentsContinuation
                                                                        != null) {
                                                            String next =
                                                                    postCommentsContinuation;
                                                            postCommentsContinuation =
                                                                    null;
                                                            loadPostComments(
                                                                    next,
                                                                    true);
                                                        }
                                                    }
                                                }, 800);
                                        return;
                                    }
                                }
                                postCommentsStatus.setText(
                                        "Could not load comments. "
                                                + message);
                            }
                        });
    }

    private io.github.shivytyahoo.youglidetube.lite.core.Models
            .CommentItem ownPostCommentItem(String text, boolean reply) {
        io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem mine =
                new io.github.shivytyahoo.youglidetube.lite.core.Models
                        .CommentItem();
        io.github.shivytyahoo.youglidetube.lite.core.Auth auth =
                io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this);
        mine.author = auth.accountHandle() != null
                && !auth.accountHandle().isEmpty()
                ? auth.accountHandle() : auth.accountName();
        mine.avatarUrl = auth.avatarUrl() == null ? "" : auth.avatarUrl();
        mine.timeText = "just now";
        mine.text = text;
        mine.isOwn = true;
        mine.isReply = reply;
        mine.commentId = "local:" + System.currentTimeMillis();
        return mine;
    }

    private void movePostOwnToTop(java.util.List<io.github.shivytyahoo
            .youglidetube.lite.core.Models.CommentItem> fresh) {
        io.github.shivytyahoo.youglidetube.lite.core.Auth auth =
                io.github.shivytyahoo.youglidetube.lite.core.Auth.get(this);
        for (int i = 0; i < fresh.size(); i++) {
            io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item = fresh.get(i);
            boolean mine = item.isOwn
                    || (auth.accountHandle() != null
                            && auth.accountHandle().equals(item.author))
                    || (auth.accountName() != null
                            && auth.accountName().equals(item.author));
            if (mine && pendingPostOwnText.equals(item.text)
                    && (item.commentId == null
                            || !item.commentId.startsWith("local:"))) {
                fresh.remove(i);
                fresh.add(0, item);
                pendingPostOwnText = "";
                pendingPostOwnRetries = 0;
                return;
            }
        }
        fresh.add(0, ownPostCommentItem(pendingPostOwnText, false));
        if (pendingPostOwnRetries < 3) {
            pendingPostOwnRetries++;
            final int gen = postCommentsGen;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()
                                    && gen == postCommentsGen
                                    && !pendingPostOwnText.isEmpty()
                                    && !postCommentsLoading) {
                                if (activePost != null) {
                                    io.github.shivytyahoo.youglidetube
                                            .lite.core.DiscoveryApi
                                            .invalidatePostComments(
                                                    activePost.id);
                                }
                                loadPostComments(null, false);
                            }
                        }
                    }, 2500);
        }
    }

    private void resetPostCommentButton() {
        postCommentButton.setEnabled(true);
        postCommentButton.setText("Post");
        if (tv && getCurrentFocus() == null
                && postSheet.getVisibility() == View.VISIBLE) {
            postCommentButton.requestFocus();
        }
    }

    private void postPostComment(final String text) {
        postPostComment(text, false);
    }

    private void postPostComment(final String text,
            final boolean retried) {
        if (!requirePostSignIn("comment on posts")) {
            return;
        }
        if (postCreateCandidates.isEmpty()) {
            toast("The comment box is not ready yet. Try again.");
            return;
        }
        postCommentButton.setEnabled(false);
        postCommentButton.setText("Posting...");
        postCommentsStatus.setText("Posting comment...");
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .postComment(this,
                        new java.util.ArrayList<String>(
                                postCreateCandidates), text,
                        new InnerTube.Callback<Boolean>() {
                            @Override
                            public void onResult(Boolean ok) {
                                resetPostCommentButton();
                                if (isFinishing() || isDestroyed()
                                        || activePost == null) {
                                    return;
                                }
                                toast("Comment posted.");
                                postCommentField.setText("");
                                pendingPostOwnText = text;
                                pendingPostOwnRetries = 0;
                                postCommentsAdapter.prependItem(
                                        ownPostCommentItem(text, false));
                                postCommentsStatus.setText("");
                                postCommentsList.setSelection(0);
                                io.github.shivytyahoo.youglidetube
                                        .lite.core.DiscoveryApi
                                        .invalidatePostComments(
                                                activePost.id);
                                loadPostComments(null, false);
                            }

                            @Override
                            public void onError(String message) {
                                // Create tokens go stale while the
                                // sheet sits open: refresh them from
                                // a fresh post-comments fetch and
                                // retry the same text once.
                                if (!retried && activePost != null
                                        && EngagementGuards
                                                .isStaleWriteError(
                                                        message)) {
                                    io.github.shivytyahoo
                                            .youglidetube.lite.core
                                            .DiscoveryApi
                                            .invalidatePostComments(
                                                    activePost.id);
                                    io.github.shivytyahoo
                                            .youglidetube.lite.core
                                            .DiscoveryApi.postComments(
                                                    activePost, null,
                                                    new io.github
                                                            .shivytyahoo
                                                            .youglidetube
                                                            .lite.core
                                                            .DiscoveryApi
                                                            .Callback<
                                                                    io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.PostCommentsPage>() {
                                                        @Override
                                                        public void onResult(
                                                                io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi.PostCommentsPage result) {
                                                            if (!result.createCandidates.isEmpty()) {
                                                                postCreateCandidates.clear();
                                                                postCreateCandidates.addAll(result.createCandidates);
                                                            }
                                                            postPostComment(text, true);
                                                        }

                                                        @Override
                                                        public void onError(
                                                                String m) {
                                                            resetPostCommentButton();
                                                            postCommentsStatus.setText("");
                                                            toast(message);
                                                        }
                                                    });
                                    return;
                                }
                                resetPostCommentButton();
                                postCommentsStatus.setText("");
                                toast(message);
                            }
                        });
    }

    private interface PostTokenPicker {
        String pick(io.github.shivytyahoo.youglidetube.lite.core.Models
                .CommentItem fresh);
    }

    /**
     * Fresh-token refresher for one post-comment row: re-fetches the
     * post comments (or the replies thread for a reply), finds the
     * same comment id, copies its fresh tokens onto the row, and
     * answers the picked token. Used once after a stale refusal.
     */
    private io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
            .TokenRefresher postCommentRefresher(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item,
            final PostTokenPicker picker) {
        return new io.github.shivytyahoo.youglidetube.lite.core
                .AccountExtras.TokenRefresher() {
            @Override
            public void refresh(
                    final InnerTube.Callback<String> cb) {
                if (item.isReply && item.repliesToken != null
                        && !item.repliesToken.isEmpty()) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .DiscoveryApi.postCommentReplies(
                                    item.repliesToken,
                                    new io.github.shivytyahoo
                                            .youglidetube.lite.core
                                            .DiscoveryApi.Callback<
                                                    io.github.shivytyahoo
                                                            .youglidetube
                                                            .lite.core
                                                            .Models
                                                            .CommentsPage>() {
                                        @Override
                                        public void onResult(
                                                io.github.shivytyahoo
                                                        .youglidetube
                                                        .lite.core.Models
                                                        .CommentsPage page) {
                                            answerPostToken(item,
                                                    page.comments,
                                                    picker, cb);
                                        }

                                        @Override
                                        public void onError(
                                                String message) {
                                            cb.onError(message);
                                        }
                                    });
                    return;
                }
                if (activePost == null) {
                    cb.onError("Post is no longer open.");
                    return;
                }
                io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                        .invalidatePostComments(activePost.id);
                io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                        .postComments(activePost, null,
                                new io.github.shivytyahoo.youglidetube
                                        .lite.core.DiscoveryApi
                                        .Callback<io.github.shivytyahoo
                                                .youglidetube.lite.core
                                                .DiscoveryApi
                                                .PostCommentsPage>() {
                                    @Override
                                    public void onResult(
                                            io.github.shivytyahoo
                                                    .youglidetube.lite
                                                    .core.DiscoveryApi
                                                    .PostCommentsPage
                                                    result) {
                                        if (!result.createCandidates
                                                .isEmpty()) {
                                            postCreateCandidates.clear();
                                            postCreateCandidates.addAll(
                                                    result
                                                            .createCandidates);
                                        }
                                        answerPostToken(item,
                                                result.page.comments,
                                                picker, cb);
                                    }

                                    @Override
                                    public void onError(String message) {
                                        cb.onError(message);
                                    }
                                });
            }
        };
    }

    private void answerPostToken(
            io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item,
            java.util.List<io.github.shivytyahoo.youglidetube.lite
                    .core.Models.CommentItem> fresh,
            PostTokenPicker picker, InnerTube.Callback<String> cb) {
        for (io.github.shivytyahoo.youglidetube.lite.core.Models
                .CommentItem candidate : fresh) {
            boolean same = item.commentId != null
                    && !item.commentId.isEmpty()
                    && item.commentId.equals(candidate.commentId);
            if (!same) {
                continue;
            }
            item.likeEndpointJson = candidate.likeEndpointJson;
            item.unlikeEndpointJson = candidate.unlikeEndpointJson;
            item.dislikeEndpointJson = candidate.dislikeEndpointJson;
            item.undislikeEndpointJson =
                    candidate.undislikeEndpointJson;
            item.deleteEndpointJson = candidate.deleteEndpointJson;
            item.createReplyParams = candidate.createReplyParams;
            item.updateCommentParams = candidate.updateCommentParams;
            item.updateReplyParams = candidate.updateReplyParams;
            String token = picker.pick(item);
            if (token == null || token.isEmpty()) {
                cb.onError("No fresh token for this comment.");
            } else {
                cb.onResult(token);
            }
            return;
        }
        cb.onError("This comment is no longer available.");
    }

    private void votePostComment(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item, final int direction) {
        if (!requirePostSignIn("react to comments")) {
            return;
        }
        final String guardKey =
                EngagementGuards.voteKey("post", item);
        if (!EngagementGuards.tryAcquire(guardKey)) {
            return; // double-tap: one vote per comment in flight
        }
        final int before = item.voteState;
        final int after = before == direction ? 0 : direction;
        String endpoint;
        if (direction > 0) {
            endpoint = before == 1 ? item.unlikeEndpointJson
                    : item.likeEndpointJson;
        } else {
            endpoint = before == -1 ? item.undislikeEndpointJson
                    : item.dislikeEndpointJson;
        }
        if (endpoint == null || endpoint.isEmpty()) {
            EngagementGuards.release(guardKey);
            toast("This comment cannot be changed here.");
            return;
        }
        final boolean likeDirection = direction > 0;
        item.voteState = after;
        item.likeDelta += (after == 1 ? 1 : 0) - (before == 1 ? 1 : 0);
        postCommentsAdapter.notifyDataSetChanged();
        io.github.shivytyahoo.youglidetube.lite.core.AccountExtras
                .performCommentActionWithRefresh(this, endpoint,
                        postCommentRefresher(item,
                                new PostTokenPicker() {
                                    @Override
                                    public String pick(
                                            io.github.shivytyahoo
                                                    .youglidetube.lite
                                                    .core.Models
                                                    .CommentItem fresh) {
                                        if (likeDirection) {
                                            return before == 1
                                                    ? fresh
                                                            .unlikeEndpointJson
                                                    : fresh
                                                            .likeEndpointJson;
                                        }
                                        return before == -1
                                                ? fresh
                                                        .undislikeEndpointJson
                                                : fresh
                                                        .dislikeEndpointJson;
                                    }
                                }),
                        new InnerTube.Callback<Boolean>() {
                            @Override
                            public void onResult(Boolean ok) {
                                EngagementGuards.release(guardKey);
                            }

                            @Override
                            public void onError(String message) {
                                EngagementGuards.release(guardKey);
                                item.voteState = before;
                                item.likeDelta -= (after == 1 ? 1 : 0)
                                        - (before == 1 ? 1 : 0);
                                postCommentsAdapter
                                        .notifyDataSetChanged();
                                toast(message);
                            }
                        });
    }

    private void togglePostReplies(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        if (postCommentsAdapter.isExpanded(item)) {
            postCommentsAdapter.removeReplies(item);
            return;
        }
        String token = item.repliesToken;
        if (token == null || token.isEmpty()) {
            toast("No replies to show.");
            return;
        }
        postCommentsStatus.setText("Loading replies...");
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .postCommentReplies(token,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.Callback<io.github
                                .shivytyahoo.youglidetube.lite.core.Models
                                .CommentsPage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.Models
                                    .CommentsPage page) {
                                postCommentsStatus.setText("");
                                if (page.continuation != null) {
                                    postReplyContinuations.put(
                                            postCommentsAdapter.keyOf(item),
                                            page.continuation);
                                }
                                postCommentsAdapter.insertReplies(item,
                                        page.comments);
                            }

                            @Override
                            public void onError(String message) {
                                postCommentsStatus.setText("");
                                toast(message);
                            }
                        });
    }

    private void loadMorePostReplies(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        String token = postReplyContinuations.get(
                postCommentsAdapter.keyOf(item));
        if (token == null || token.isEmpty()) {
            return;
        }
        io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi
                .postCommentReplies(token,
                        new io.github.shivytyahoo.youglidetube.lite.core
                                .DiscoveryApi.Callback<io.github
                                .shivytyahoo.youglidetube.lite.core.Models
                                .CommentsPage>() {
                            @Override
                            public void onResult(io.github.shivytyahoo
                                    .youglidetube.lite.core.Models
                                    .CommentsPage page) {
                                if (page.continuation != null) {
                                    postReplyContinuations.put(
                                            postCommentsAdapter.keyOf(item),
                                            page.continuation);
                                } else {
                                    postReplyContinuations.remove(
                                            postCommentsAdapter.keyOf(item));
                                }
                                postCommentsAdapter.appendReplies(item,
                                        page.comments);
                            }

                            @Override
                            public void onError(String message) {
                                toast(message);
                            }
                        });
    }

    private interface PostTextAction {
        void onText(String text);
    }

    private void showPostTextDialog(String title, String initial,
                                    String actionLabel,
                                    final PostTextAction action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 19, Ui.TEXT, true));
        final android.widget.EditText field =
                new android.widget.EditText(this);
        field.setText(initial);
        field.setHint("Write a comment");
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setTextColor(Ui.TEXT);
        field.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 12));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout.LayoutParams fieldParams =
                new LinearLayout.LayoutParams(
                        Ui.dp(this, tv ? 520 : 300),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 16));
        box.addView(field, fieldParams);
        final android.app.AlertDialog dialog =
                new android.app.AlertDialog.Builder(this).setView(box)
                        .create();
        Button go = Ui.button(this, actionLabel);
        box.addView(go);
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = field.getText().toString().trim();
                if (text.isEmpty()) {
                    toast("Write something first.");
                    return;
                }
                Ui.safeDismiss(dialog);
                action.onText(text);
            }
        });
        Ui.safeShow(this, dialog);
        field.requestFocus();
        field.setSelection(field.getText().length());
        showKeyboard(field);
    }

    private void replyToPostComment(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        if (!requirePostSignIn("reply to comments")) {
            return;
        }
        if (item.createReplyParams == null
                || item.createReplyParams.isEmpty()) {
            toast("This comment cannot be replied to here.");
            return;
        }
        showPostTextDialog("Reply to " + item.author, "", "Reply",
                new PostTextAction() {
                    @Override
                    public void onText(final String text) {
                        postCommentsStatus.setText("Posting reply...");
                        io.github.shivytyahoo.youglidetube.lite.core
                                .AccountExtras.replyCommentWithRefresh(
                                        ChannelActivity.this,
                                        item.createReplyParams, text,
                                        postCommentRefresher(item,
                                                new PostTokenPicker() {
                                                    @Override
                                                    public String pick(
                                                            io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem fresh) {
                                                        return fresh.createReplyParams;
                                                    }
                                                }),
                                        new InnerTube.Callback<Boolean>() {
                                            @Override
                                            public void onResult(Boolean ok) {
                                                postCommentsStatus
                                                        .setText("");
                                                toast("Reply posted.");
                                                io.github.shivytyahoo
                                                        .youglidetube.lite
                                                        .core.Models
                                                        .CommentItem mine =
                                                        ownPostCommentItem(
                                                                text, true);
                                                postCommentsAdapter
                                                        .insertReplies(item,
                                                                java.util
                                                                .Collections
                                                                .singletonList(
                                                                        mine));
                                            }

                                            @Override
                                            public void onError(
                                                    String message) {
                                                postCommentsStatus
                                                        .setText("");
                                                toast(message);
                                            }
                                        });
                    }
                });
    }

    private void showPostCommentMenu(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        final java.util.List<String> labels =
                new java.util.ArrayList<String>();
        // TV: centre on a row opens this menu, so like/dislike and
        // replies must live here too, not only on the small row
        // buttons a remote cannot reliably land on.
        labels.add(item.voteState == 1 ? "Unlike" : "Like");
        labels.add(item.voteState == -1 ? "Undislike" : "Dislike");
        labels.add("Reply");
        if (!item.isReply && item.replyCountText != null
                && !item.replyCountText.isEmpty()
                && !"0".equals(item.replyCountText)) {
            labels.add(postCommentsAdapter.isExpanded(item)
                    ? "Hide replies" : "View replies");
            if (postCommentsAdapter.isExpanded(item)
                    && postReplyContinuations.containsKey(
                            postCommentsAdapter.keyOf(item))) {
                labels.add("View more replies");
            }
        }
        labels.add("Copy text");
        boolean own = item.isOwn
                || !item.deleteEndpointJson.isEmpty()
                || !item.updateCommentParams.isEmpty()
                || !item.updateReplyParams.isEmpty();
        if (own) {
            labels.add("Edit");
            labels.add("Delete");
        }
        android.app.AlertDialog menuDialog =
                new android.app.AlertDialog.Builder(this)
                .setItems(labels.toArray(new String[0]),
                        new android.content.DialogInterface
                                .OnClickListener() {
                            @Override
                            public void onClick(
                                    android.content.DialogInterface d,
                                    int which) {
                                String label = labels.get(which);
                                if ("Like".equals(label)
                                        || "Unlike".equals(label)) {
                                    votePostComment(item, 1);
                                } else if ("Dislike".equals(label)
                                        || "Undislike".equals(label)) {
                                    votePostComment(item, -1);
                                } else if ("View replies".equals(label)
                                        || "Hide replies".equals(label)) {
                                    togglePostReplies(item);
                                } else if ("View more replies"
                                        .equals(label)) {
                                    loadMorePostReplies(item);
                                } else if ("Reply".equals(label)) {
                                    replyToPostComment(item);
                                } else if ("Copy text".equals(label)) {
                                    android.content.ClipboardManager cm =
                                            (android.content
                                                    .ClipboardManager)
                                                    getSystemService(
                                                            CLIPBOARD_SERVICE);
                                    if (cm != null) {
                                        cm.setPrimaryClip(android.content
                                                .ClipData.newPlainText(
                                                        "comment",
                                                        item.text));
                                        toast("Copied.");
                                    }
                                } else if ("Edit".equals(label)) {
                                    editPostComment(item);
                                } else if ("Delete".equals(label)) {
                                    deletePostComment(item);
                                }
                            }
                        })
                .create();
        Ui.safeShow(this, menuDialog);
    }

    private void editPostComment(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        final String params = item.isReply
                ? item.updateReplyParams : item.updateCommentParams;
        if (params == null || params.isEmpty()) {
            toast("This comment is still syncing. Try again in a moment.");
            loadPostComments(null, false);
            return;
        }
        showPostTextDialog("Edit comment", item.text, "Save",
                new PostTextAction() {
                    @Override
                    public void onText(final String text) {
                        InnerTube.Callback<Boolean> cb =
                                new InnerTube.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean ok) {
                                        item.text = text;
                                        postCommentsAdapter
                                                .notifyDataSetChanged();
                                        toast("Comment updated.");
                                    }

                                    @Override
                                    public void onError(String message) {
                                        toast(message);
                                    }
                                };
                        if (item.isReply) {
                            io.github.shivytyahoo.youglidetube.lite.core
                                    .AccountExtras.editReplyWithRefresh(
                                            ChannelActivity.this, params,
                                            text,
                                            postCommentRefresher(item,
                                                    new PostTokenPicker() {
                                                        @Override
                                                        public String pick(
                                                                io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem fresh) {
                                                            return fresh.updateReplyParams;
                                                        }
                                                    }),
                                            cb);
                        } else {
                            io.github.shivytyahoo.youglidetube.lite.core
                                    .AccountExtras.editCommentWithRefresh(
                                            ChannelActivity.this, params,
                                            text,
                                            postCommentRefresher(item,
                                                    new PostTokenPicker() {
                                                        @Override
                                                        public String pick(
                                                                io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem fresh) {
                                                            return fresh.updateCommentParams;
                                                        }
                                                    }),
                                            cb);
                        }
                    }
                });
    }

    private void deletePostComment(
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        if (item.deleteEndpointJson == null
                || item.deleteEndpointJson.isEmpty()) {
            toast("This comment is still syncing. Try again in a moment.");
            loadPostComments(null, false);
            return;
        }
        android.app.AlertDialog deleteDialog =
                new android.app.AlertDialog.Builder(this)
                .setTitle("Delete comment?")
                .setMessage("This comment will be deleted.")
                .setPositiveButton("Delete",
                        new android.content.DialogInterface
                                .OnClickListener() {
                            @Override
                            public void onClick(
                                    android.content.DialogInterface d,
                                    int which) {
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.AccountExtras
                                        .performCommentActionWithRefresh(
                                                ChannelActivity.this,
                                                item.deleteEndpointJson,
                                                postCommentRefresher(item,
                                                        new PostTokenPicker() {
                                                            @Override
                                                            public String pick(
                                                                    io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem fresh) {
                                                                return fresh.deleteEndpointJson;
                                                            }
                                                        }),
                                                new InnerTube
                                                        .Callback<Boolean>() {
                                                    @Override
                                                    public void onResult(
                                                            Boolean ok) {
                                                        postCommentsAdapter
                                                                .removeItem(
                                                                        item);
                                                        toast("Comment "
                                                                + "deleted.");
                                                    }

                                                    @Override
                                                    public void onError(
                                                            String message) {
                                                        toast(message);
                                                    }
                                                });
                            }
                        })
                .setNegativeButton("Cancel", null)
                .create();
        Ui.safeShow(this, deleteDialog);
    }

    private final class PostCommentsAdapter
            extends android.widget.BaseAdapter {
        private final java.util.List<io.github.shivytyahoo.youglidetube
                .lite.core.Models.CommentItem> all =
                new java.util.ArrayList<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.CommentItem>();
        private final java.util.List<io.github.shivytyahoo.youglidetube
                .lite.core.Models.CommentItem> items =
                new java.util.ArrayList<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.CommentItem>();
        private final java.util.Set<String> expanded =
                new java.util.HashSet<String>();
        private int sort;
        private boolean timedOnly;

        void applySort(int sort, boolean timedOnly) {
            this.sort = sort;
            this.timedOnly = timedOnly;
            rebuild();
        }

        String keyOf(io.github.shivytyahoo.youglidetube.lite.core.Models
                .CommentItem item) {
            if (item.commentId != null && !item.commentId.isEmpty()) {
                return "id:" + item.commentId;
            }
            return item.author + "|" + item.timeText + "|" + item.text;
        }

        int indexOfKey(String key) {
            for (int i = 0; i < items.size(); i++) {
                if (keyOf(items.get(i)).equals(key)) {
                    return i;
                }
            }
            return -1;
        }

        boolean isExpanded(io.github.shivytyahoo.youglidetube.lite.core
                .Models.CommentItem item) {
            return expanded.contains(keyOf(item));
        }

        private boolean containsKey(java.util.List<io.github.shivytyahoo
                .youglidetube.lite.core.Models.CommentItem> list,
                io.github.shivytyahoo.youglidetube.lite.core.Models
                        .CommentItem item) {
            String key = keyOf(item);
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem existing : list) {
                if (existing == item || key.equals(keyOf(existing))) {
                    return true;
                }
            }
            return false;
        }

        void setItems(java.util.List<io.github.shivytyahoo.youglidetube
                .lite.core.Models.CommentItem> fresh) {
            all.clear();
            expanded.clear();
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item : fresh) {
                if (!containsKey(all, item)) {
                    all.add(item);
                }
            }
            rebuild();
        }

        void addItems(java.util.List<io.github.shivytyahoo.youglidetube
                .lite.core.Models.CommentItem> fresh) {
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item : fresh) {
                if (!containsKey(all, item)) {
                    all.add(item);
                }
            }
            rebuild();
        }

        void prependItem(io.github.shivytyahoo.youglidetube.lite.core
                .Models.CommentItem item) {
            if (!containsKey(all, item)) {
                all.add(0, item);
            }
            rebuild();
        }

        void insertReplies(io.github.shivytyahoo.youglidetube.lite.core
                .Models.CommentItem parent,
                java.util.List<io.github.shivytyahoo.youglidetube.lite
                        .core.Models.CommentItem> replies) {
            appendReplies(parent, replies);
        }

        void appendReplies(io.github.shivytyahoo.youglidetube.lite.core
                .Models.CommentItem parent,
                java.util.List<io.github.shivytyahoo.youglidetube.lite
                        .core.Models.CommentItem> replies) {
            expanded.add(keyOf(parent));
            int at = all.indexOf(parent);
            if (at >= 0) {
                int insertAt = at + 1;
                while (insertAt < all.size()
                        && all.get(insertAt).isReply) {
                    insertAt++;
                }
                for (io.github.shivytyahoo.youglidetube.lite.core.Models
                        .CommentItem reply : replies) {
                    reply.isReply = true;
                    reply.repliesToken = parent.repliesToken;
                    if (!containsKey(all, reply)) {
                        all.add(insertAt++, reply);
                    }
                }
            }
            rebuild();
        }

        void removeReplies(io.github.shivytyahoo.youglidetube.lite.core
                .Models.CommentItem parent) {
            expanded.remove(keyOf(parent));
            rebuild();
        }

        void removeItem(io.github.shivytyahoo.youglidetube.lite.core
                .Models.CommentItem item) {
            int at = all.indexOf(item);
            if (at >= 0) {
                all.remove(at);
                if (!item.isReply) {
                    while (at < all.size() && all.get(at).isReply) {
                        all.remove(at);
                    }
                    expanded.remove(keyOf(item));
                }
            }
            rebuild();
        }

        private void rebuild() {
            // Remember the selected comment by key so a rebuild
            // (vote, replies, fresh page) restores the same row.
            String selectedKey = null;
            if (postCommentsList != null
                    && (postCommentsList.hasFocus()
                            || postCommentsList.findFocus() != null)) {
                int selected =
                        postCommentsList.getSelectedItemPosition();
                if (selected >= 0 && selected < items.size()) {
                    selectedKey = keyOf(items.get(selected));
                }
            }
            // Whole threads (parent + its loaded replies) are the
            // sort unit: Oldest/Timed must never split a reply away
            // from its parent.
            java.util.regex.Pattern stamp = java.util.regex.Pattern
                    .compile("\\b\\d{1,2}:\\d{2}(:\\d{2})?\\b");
            java.util.List<java.util.List<io.github.shivytyahoo
                    .youglidetube.lite.core.Models.CommentItem>> groups =
                    new java.util.ArrayList<java.util.List<
                            io.github.shivytyahoo.youglidetube.lite
                                    .core.Models.CommentItem>>();
            java.util.List<io.github.shivytyahoo.youglidetube.lite
                    .core.Models.CommentItem> group = null;
            for (io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item : all) {
                if (!item.isReply) {
                    group = null;
                    if (!timedOnly
                            || stamp.matcher(item.text).find()) {
                        group = new java.util.ArrayList<
                                io.github.shivytyahoo.youglidetube
                                        .lite.core.Models.CommentItem>();
                        group.add(item);
                        groups.add(group);
                    }
                } else if (group != null
                        && expanded.contains(keyOf(group.get(0)))) {
                    group.add(item);
                }
            }
            if (sort == 2) {
                java.util.List<io.github.shivytyahoo.youglidetube
                        .lite.core.Models.CommentItem> parents =
                        new java.util.ArrayList<io.github.shivytyahoo
                                .youglidetube.lite.core.Models
                                .CommentItem>();
                for (java.util.List<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.CommentItem> g
                        : groups) {
                    parents.add(g.get(0));
                }
                java.util.List<io.github.shivytyahoo.youglidetube
                        .lite.core.Models.CommentItem> ordered =
                        EngagementGuards.oldestOrder(parents);
                java.util.List<java.util.List<io.github.shivytyahoo
                        .youglidetube.lite.core.Models.CommentItem>>
                        reordered = new java.util.ArrayList<
                                java.util.List<io.github.shivytyahoo
                                        .youglidetube.lite.core.Models
                                        .CommentItem>>();
                for (io.github.shivytyahoo.youglidetube.lite.core
                        .Models.CommentItem parent : ordered) {
                    for (java.util.List<io.github.shivytyahoo
                            .youglidetube.lite.core.Models
                            .CommentItem> g : groups) {
                        if (g.get(0) == parent) {
                            reordered.add(g);
                            break;
                        }
                    }
                }
                groups = reordered;
            }
            items.clear();
            for (java.util.List<io.github.shivytyahoo.youglidetube
                    .lite.core.Models.CommentItem> g : groups) {
                items.addAll(g);
            }
            notifyDataSetChanged();
            if (selectedKey != null) {
                final int at = indexOfKey(selectedKey);
                if (at >= 0) {
                    postCommentsList.post(new Runnable() {
                        @Override
                        public void run() {
                            postCommentsList.setSelection(at);
                            if (getCurrentFocus() == null && tv) {
                                postCommentsList.requestFocus();
                            }
                        }
                    });
                }
            }
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return keyOf(items.get(position)).hashCode();
        }

        @Override
        public View getView(int position, View convertView,
                            ViewGroup parent) {
            final io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item = items.get(position);
            LinearLayout row = new LinearLayout(ChannelActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(Ui.dp(ChannelActivity.this,
                            item.isReply ? 34 : 0),
                    Ui.dp(ChannelActivity.this, 10),
                    Ui.dp(ChannelActivity.this, 4),
                    Ui.dp(ChannelActivity.this, 10));
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showPostCommentMenu(item);
                    return true;
                }
            });
            io.github.shivytyahoo.youglidetube.lite.ui.AvatarView avatar =
                    new io.github.shivytyahoo.youglidetube.lite.ui
                            .AvatarView(ChannelActivity.this);
            avatar.setInitial(item.author);
            int avatarSize = Ui.dp(ChannelActivity.this, 36);
            LinearLayout.LayoutParams avatarParams =
                    new LinearLayout.LayoutParams(avatarSize, avatarSize);
            avatarParams.setMargins(0, 0,
                    Ui.dp(ChannelActivity.this, 10), 0);
            row.addView(avatar, avatarParams);
            if (item.avatarUrl != null && !item.avatarUrl.isEmpty()) {
                ThumbLoader.get(ChannelActivity.this).load(avatar,
                        item.avatarUrl, Ui.dp(ChannelActivity.this, 72));
            }
            LinearLayout texts = new LinearLayout(ChannelActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            String handle = item.author.startsWith("@")
                    ? item.author : "@" + item.author;
            String authorLine = handle;
            if (!item.timeText.isEmpty()) {
                authorLine += "  \u00b7  " + item.timeText;
            }
            texts.addView(Ui.text(ChannelActivity.this, authorLine, 13,
                    Ui.TEXT_SECONDARY, true));
            TextView body = Ui.text(ChannelActivity.this, item.text, 14,
                    Ui.TEXT, false);
            LinearLayout.LayoutParams bodyParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            bodyParams.setMargins(0, Ui.dp(ChannelActivity.this, 3), 0, 0);
            texts.addView(body, bodyParams);
            LinearLayout actions = new LinearLayout(ChannelActivity.this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            IconButton like = new IconButton(ChannelActivity.this,
                    IconButton.LIKE, "Like comment");
            like.setFlat(true);
            like.setTint(Ui.TEXT_SECONDARY);
            like.setGlyphFraction(0.58f);
            like.setActiveState(item.voteState == 1);
            like.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    votePostComment(item, 1);
                }
            });
            actions.addView(like, new LinearLayout.LayoutParams(
                    Ui.dp(ChannelActivity.this, 32),
                    Ui.dp(ChannelActivity.this, 32)));
            String likeLabel = item.likeCountText;
            if (item.likeDelta != 0 && likeLabel != null
                    && !likeLabel.isEmpty()) {
                likeLabel = adjustCountText(likeLabel,
                        (int) item.likeDelta);
            } else if (item.likeDelta > 0) {
                likeLabel = String.valueOf(item.likeDelta);
            }
            if (likeLabel != null && !likeLabel.isEmpty()) {
                actions.addView(Ui.text(ChannelActivity.this, likeLabel,
                        12, Ui.TEXT_SECONDARY, false));
            }
            IconButton dislike = new IconButton(ChannelActivity.this,
                    IconButton.DISLIKE, "Dislike comment");
            dislike.setFlat(true);
            dislike.setTint(Ui.TEXT_SECONDARY);
            dislike.setGlyphFraction(0.58f);
            dislike.setActiveState(item.voteState == -1);
            dislike.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    votePostComment(item, -1);
                }
            });
            LinearLayout.LayoutParams dislikeParams =
                    new LinearLayout.LayoutParams(
                            Ui.dp(ChannelActivity.this, 32),
                            Ui.dp(ChannelActivity.this, 32));
            dislikeParams.setMargins(Ui.dp(ChannelActivity.this, 8), 0,
                    0, 0);
            actions.addView(dislike, dislikeParams);
            TextView reply = Ui.text(ChannelActivity.this, "Reply", 13,
                    Ui.TEXT_SECONDARY, true);
            reply.setPadding(Ui.dp(ChannelActivity.this, 12),
                    Ui.dp(ChannelActivity.this, 6),
                    Ui.dp(ChannelActivity.this, 8),
                    Ui.dp(ChannelActivity.this, 6));
            reply.setClickable(true);
            reply.setFocusable(true);
            reply.setBackground(Ui.focusableBackground(
                    ChannelActivity.this,
                    android.graphics.Color.TRANSPARENT, 8));
            reply.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    replyToPostComment(item);
                }
            });
            actions.addView(reply);
            IconButton more = new IconButton(ChannelActivity.this,
                    IconButton.MORE_VERTICAL, "Comment options");
            more.setFlat(true);
            more.setTint(Ui.TEXT_SECONDARY);
            more.setGlyphFraction(0.58f);
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPostCommentMenu(item);
                }
            });
            actions.addView(more, new LinearLayout.LayoutParams(
                    Ui.dp(ChannelActivity.this, 32),
                    Ui.dp(ChannelActivity.this, 32)));
            texts.addView(actions);
            if (!item.isReply && item.replyCountText != null
                    && !item.replyCountText.isEmpty()
                    && !"0".equals(item.replyCountText)) {
                boolean isOpen = isExpanded(item);
                TextView replies = Ui.text(ChannelActivity.this,
                        isOpen ? "\u25b4 Hide replies"
                                : "\u25be View " + item.replyCountText
                                        + " replies",
                        13, 0xFF6CB2F5, true);
                replies.setPadding(Ui.dp(ChannelActivity.this, 6),
                        Ui.dp(ChannelActivity.this, 4),
                        Ui.dp(ChannelActivity.this, 6),
                        Ui.dp(ChannelActivity.this, 2));
                replies.setClickable(true);
                replies.setFocusable(true);
                replies.setBackground(Ui.focusableBackground(
                        ChannelActivity.this,
                        android.graphics.Color.TRANSPARENT, 8));
                replies.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        togglePostReplies(item);
                    }
                });
                texts.addView(replies);
                if (isOpen && postReplyContinuations.containsKey(
                        keyOf(item))) {
                    TextView moreReplies = Ui.text(ChannelActivity.this,
                            "\u25be View more replies", 13,
                            0xFF6CB2F5, true);
                    moreReplies.setPadding(Ui.dp(ChannelActivity.this, 6),
                            Ui.dp(ChannelActivity.this, 4),
                            Ui.dp(ChannelActivity.this, 6),
                            Ui.dp(ChannelActivity.this, 2));
                    moreReplies.setClickable(true);
                    moreReplies.setFocusable(true);
                    moreReplies.setBackground(Ui.focusableBackground(
                            ChannelActivity.this,
                            android.graphics.Color.TRANSPARENT, 8));
                    moreReplies.setOnClickListener(
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    loadMorePostReplies(item);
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
}
