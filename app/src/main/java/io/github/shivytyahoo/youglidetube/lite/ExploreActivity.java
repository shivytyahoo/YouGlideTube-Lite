package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.QueueStore;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Explore: destination shelves (News / Live / Gaming / Sports /
 * Learning / Fashion), Music home, Mixes and — when opened for a
 * channel — its community posts. One vertical scroll of horizontal
 * shelf rows; every card and chip is D-pad focusable with a thick
 * white focus ring, and rows scroll right while the page scrolls down,
 * like the TV home.
 *
 * Extras: EXTRA_CHANNEL_ID (+name) opens on that channel's community
 * posts; EXTRA_TAG opens a hashtag shelf; EXTRA_MUSIC_BROWSE opens an
 * artist/album page; EXTRA_DESTINATION picks a starting chip.
 */
public final class ExploreActivity extends Activity {

    public static final String EXTRA_CHANNEL_ID = "channelId";
    public static final String EXTRA_CHANNEL_NAME = "channelName";
    public static final String EXTRA_TAG = "tag";
    public static final String EXTRA_MUSIC_BROWSE = "musicBrowseId";
    public static final String EXTRA_MUSIC_TITLE = "musicTitle";
    public static final String EXTRA_DESTINATION = "destination";

    private boolean tv;
    private LinearLayout content;
    private TextView status;
    private ProgressBar spinner;
    private LinearLayout chipRow;
    private String selectedChip = "";
    private String communityChannelId = "";
    private String communityChannelName = "";
    private int generation;
    private Runnable lastLoad;
    private boolean chipPicked;
    private String communityContinuation;
    private final java.util.List<String[]> backStack =
            new java.util.ArrayList<String[]>();
    private String[] currentState;
    private View focusInvoker;
    private Button communityMoreButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        tv = Ui.isTv(this);
        communityChannelId = emptyIfNull(
                getIntent().getStringExtra(EXTRA_CHANNEL_ID));
        communityChannelName = emptyIfNull(
                getIntent().getStringExtra(EXTRA_CHANNEL_NAME));
        setContentView(buildLayout());
        Ui.applySystemBarInsets(findViewById(android.R.id.content));

        String tag = getIntent().getStringExtra(EXTRA_TAG);
        String musicBrowse = getIntent().getStringExtra(EXTRA_MUSIC_BROWSE);
        String destination = getIntent().getStringExtra(EXTRA_DESTINATION);
        if (tag != null && !tag.isEmpty()) {
            loadHashtag(tag);
        } else if (musicBrowse != null && !musicBrowse.isEmpty()) {
            loadMusicBrowse(musicBrowse,
                    getIntent().getStringExtra(EXTRA_MUSIC_TITLE));
        } else if (!communityChannelId.isEmpty()) {
            loadCommunity();
        } else if (destination != null && !destination.isEmpty()) {
            loadDestination(destination);
        } else {
            loadDestination(DiscoveryApi.DESTINATIONS[0][0]);
        }
    }

    @Override
    protected void onPause() {
        io.github.shivytyahoo.youglidetube.lite.core.FeedPreview.stop();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (!backStack.isEmpty()) {
            String[] state = backStack.remove(backStack.size() - 1);
            chipPicked = false;
            runState(state);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (tv && event.getAction() == KeyEvent.ACTION_DOWN
                && getCurrentFocus() == null) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_LEFT
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP
                    || code == KeyEvent.KEYCODE_DPAD_DOWN
                    || code == KeyEvent.KEYCODE_DPAD_CENTER
                    || code == KeyEvent.KEYCODE_ENTER) {
                View target = Ui.firstFocusable(content);
                if (target == null) {
                    target = Ui.firstFocusable(chipRow);
                }
                if (target != null) {
                    target.requestFocus();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** Async results may only move focus the user has not parked. */
    private boolean mayMoveFocus() {
        View focus = getCurrentFocus();
        return focus == null || !focus.isShown()
                || !focus.isAttachedToWindow() || focus == focusInvoker;
    }

    private void pushBack() {
        if (currentState != null) {
            backStack.add(currentState);
            if (backStack.size() > 20) {
                backStack.remove(0);
            }
        }
    }

    private void runState(String[] state) {
        if ("music".equals(state[0])) {
            loadMusicHome();
        } else if ("mixes".equals(state[0])) {
            loadMixes();
        } else if ("community".equals(state[0])) {
            loadCommunity();
        } else if ("browse".equals(state[0])) {
            loadMusicBrowse(state[1], state[2]);
        } else if ("tag".equals(state[0])) {
            loadHashtag(state[1]);
        } else {
            loadDestination(state[1]);
        }
    }

    // ---------------------------------------------------------------- layout

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, tv ? 40 : 16);
        root.setPadding(pad, Ui.dp(this, tv ? 28 : 12), pad,
                Ui.dp(this, tv ? 28 : 12));

        root.addView(Ui.text(this, "Explore", tv ? 28 : 22, Ui.TEXT, true));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setFocusable(false);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setFocusable(false);
        chipScroll.setFocusableInTouchMode(false);
        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        for (String[] destination : DiscoveryApi.DESTINATIONS) {
            addChip(destination[0]);
        }
        addChip("Music");
        addChip("Mixes");
        if (!communityChannelId.isEmpty()) {
            addChip("Community");
        }
        chipScroll.addView(chipRow);
        root.addView(chipScroll);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        statusRow.addView(spinner, new LinearLayout.LayoutParams(
                Ui.dp(this, 22), Ui.dp(this, 22)));
        status = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.setMargins(Ui.dp(this, 10), 0, 0, 0);
        statusRow.addView(status, statusParams);
        root.addView(statusRow);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private void addChip(final String label) {
        Button chip = Ui.button(this, label);
        chip.setPadding(Ui.dp(this, 14), Ui.dp(this, 8),
                Ui.dp(this, 14), Ui.dp(this, 8));
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (label.equals(selectedChip) && currentState != null
                        && (label.equals(currentState[1])
                                || ("Music".equals(label)
                                        && "music".equals(currentState[0]))
                                || ("Mixes".equals(label)
                                        && "mixes".equals(currentState[0]))
                                || ("Community".equals(label)
                                        && "community"
                                                .equals(currentState[0])))) {
                    return; // already here: no duplicate back entry
                }
                chipPicked = true;
                focusInvoker = v;
                pushBack();
                if ("Music".equals(label)) {
                    loadMusicHome();
                } else if ("Mixes".equals(label)) {
                    loadMixes();
                } else if ("Community".equals(label)) {
                    loadCommunity();
                } else {
                    loadDestination(label);
                }
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, Ui.dp(this, 10), 0);
        chipRow.addView(chip, params);
        chip.setTag(label);
    }

    private void markSelected(String label) {
        selectedChip = label;
        for (int i = 0; i < chipRow.getChildCount(); i++) {
            View child = chipRow.getChildAt(i);
            if (child instanceof Button) {
                Button chip = (Button) child;
                boolean selected = label.equals(chip.getTag());
                chip.setTextColor(selected ? Color.WHITE : Ui.TEXT_SECONDARY);
                chip.setBackground(Ui.chipBackground(this, selected));
            }
        }
    }

    private void setLoading(boolean loading, String message) {
        spinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        status.setText(message == null ? "" : message);
    }

    // ---------------------------------------------------------------- loads

    private void loadDestination(String label) {
        String[] destination = DiscoveryApi.DESTINATIONS[0];
        for (String[] row : DiscoveryApi.DESTINATIONS) {
            if (row[0].equals(label)) {
                destination = row;
                break;
            }
        }
        markSelected(destination[0]);
        final String labelFinal = destination[0];
        currentState = new String[]{"destination", labelFinal, ""};
        lastLoad = new Runnable() {
            @Override
            public void run() {
                loadDestination(labelFinal);
            }
        };
        final int gen = ++generation;
        setLoading(true, "Loading " + destination[0] + "…");
        DiscoveryApi.explore(destination,
                new DiscoveryApi.Callback<List<DiscoveryApi.Shelf>>() {
                    @Override
                    public void onResult(List<DiscoveryApi.Shelf> shelves) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (gen == generation) {
                            showShelves(shelves);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (gen == generation) {
                            showError(message);
                        }
                    }
                });
    }

    private void loadMusicHome() {
        markSelected("Music");
        currentState = new String[]{"music", "", ""};
        lastLoad = new Runnable() {
            @Override
            public void run() {
                loadMusicHome();
            }
        };
        final int gen = ++generation;
        setLoading(true, "Loading music…");
        DiscoveryApi.musicHome(
                new DiscoveryApi.Callback<List<DiscoveryApi.Shelf>>() {
                    @Override
                    public void onResult(List<DiscoveryApi.Shelf> shelves) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (gen == generation) {
                            showShelves(shelves);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (gen == generation) {
                            showError(message);
                        }
                    }
                });
    }

    private void loadMusicBrowse(final String browseId,
                                 final String title) {
        markSelected("Music");
        currentState = new String[]{"browse", browseId,
                title == null ? "" : title};
        lastLoad = new Runnable() {
            @Override
            public void run() {
                loadMusicBrowse(browseId, title);
            }
        };
        final int gen = ++generation;
        setLoading(true, "Loading " + (title == null ? "music" : title)
                + "…");
        DiscoveryApi.musicBrowse(browseId, title,
                new DiscoveryApi.Callback<List<DiscoveryApi.Shelf>>() {
                    @Override
                    public void onResult(List<DiscoveryApi.Shelf> shelves) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (gen == generation) {
                            showShelves(shelves);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (gen == generation) {
                            showError(message);
                        }
                    }
                });
    }

    private void loadHashtag(final String tag) {
        markSelected("");
        currentState = new String[]{"tag", tag, ""};
        lastLoad = new Runnable() {
            @Override
            public void run() {
                loadHashtag(tag);
            }
        };
        final int gen = ++generation;
        setLoading(true, "Loading " + tag + "…");
        DiscoveryApi.hashtag(tag,
                new DiscoveryApi.Callback<List<DiscoveryApi.Shelf>>() {
                    @Override
                    public void onResult(List<DiscoveryApi.Shelf> shelves) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (gen == generation) {
                            showShelves(shelves);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (gen == generation) {
                            showError(message);
                        }
                    }
                });
    }

    private void loadMixes() {
        markSelected("Mixes");
        currentState = new String[]{"mixes", "", ""};
        lastLoad = new Runnable() {
            @Override
            public void run() {
                loadMixes();
            }
        };
        generation++;
        setLoading(false, "");
        content.removeAllViews();
        List<DiscoveryApi.Mix> mixes = DiscoveryApi.dailyMixes(this);
        if (mixes.isEmpty()) {
            showEmpty("Watch a few videos first - mixes are built "
                    + "from what you watch.");
            return;
        }
        DiscoveryApi.Shelf shelf = new DiscoveryApi.Shelf();
        shelf.title = "Mixes for you";
        shelf.kind = DiscoveryApi.SHELF_MIXES;
        shelf.mixes.addAll(mixes);
        content.addView(shelfView(shelf));
        focusFirstCard();
    }

    private void loadCommunity() {
        loadCommunityPage(null, false);
    }

    private void loadCommunityPage(final String token,
                                   final boolean append) {
        markSelected("Community");
        currentState = new String[]{"community", "", ""};
        lastLoad = new Runnable() {
            @Override
            public void run() {
                loadCommunity();
            }
        };
        final int gen = append ? generation : ++generation;
        if (!append) {
            communityContinuation = null;
        }
        setLoading(true, "Loading posts…");
        DiscoveryApi.communityPosts(communityChannelId, token,
                new DiscoveryApi.Callback<DiscoveryApi.PostsPage>() {
                    @Override
                    public void onResult(DiscoveryApi.PostsPage page) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (gen != generation) {
                            return;
                        }
                        setLoading(false, "");
                        communityContinuation = page.continuation;
                        if (!append) {
                            content.removeAllViews();
                            String heading = communityChannelName.isEmpty()
                                    ? "Community posts"
                                    : communityChannelName + " — posts";
                            content.addView(shelfTitle(heading));
                            if (page.posts.isEmpty()) {
                                showEmpty("This channel has no "
                                        + "community posts.");
                                return;
                            }
                        }
                        boolean moreHadFocus = communityMoreButton != null
                                && communityMoreButton.hasFocus();
                        if (append && communityMoreButton != null) {
                            content.removeView(communityMoreButton);
                            communityMoreButton = null;
                        }
                        View firstNewCard = null;
                        java.util.Set<String> seen =
                                new java.util.HashSet<String>();
                        for (int i = 0; i < content.getChildCount(); i++) {
                            Object tag = content.getChildAt(i).getTag();
                            if (tag instanceof String) {
                                seen.add((String) tag);
                            }
                        }
                        for (DiscoveryApi.Post post : page.posts) {
                            String key = post.id.isEmpty()
                                    ? post.author + post.text : post.id;
                            if (seen.add(key)) {
                                View card = postView(post);
                                card.setTag(key);
                                content.addView(card);
                                if (firstNewCard == null) {
                                    firstNewCard = card;
                                }
                            }
                        }
                        if (communityContinuation != null) {
                            final Button more = Ui.buttonWithIcon(
                                    ExploreActivity.this,
                                    "Load more posts", IconButton.LOOP);
                            LinearLayout.LayoutParams params =
                                    new LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams
                                                    .WRAP_CONTENT,
                                            ViewGroup.LayoutParams
                                                    .WRAP_CONTENT);
                            params.setMargins(0, Ui.dp(
                                    ExploreActivity.this, 6), 0,
                                    Ui.dp(ExploreActivity.this, 24));
                            more.setLayoutParams(params);
                            more.setOnClickListener(
                                    new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            // Keep the button (disabled)
                                            // so focus and the retry
                                            // path survive an error.
                                            focusInvoker = more;
                                            more.setEnabled(false);
                                            more.setText("Loading...");
                                            loadCommunityPage(
                                                    communityContinuation,
                                                    true);
                                        }
                                    });
                            communityMoreButton = more;
                            content.addView(more);
                        }
                        if (!append) {
                            focusFirstCard();
                        } else if (tv && (moreHadFocus
                                || getCurrentFocus() == null)) {
                            View target = firstNewCard != null
                                    ? firstNewCard : communityMoreButton;
                            if (target != null) {
                                target.requestFocus();
                            }
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (gen == generation) {
                            if (append) {
                                setLoading(false, "");
                                communityContinuation = token;
                                if (communityMoreButton != null) {
                                    communityMoreButton.setEnabled(true);
                                    communityMoreButton.setText(
                                            "Load more posts");
                                    if (tv && mayMoveFocus()) {
                                        communityMoreButton
                                                .requestFocus();
                                    }
                                }
                                Ui.safeToast(ExploreActivity.this,
                                        "Could not load more posts.",
                                        Toast.LENGTH_SHORT);
                            } else {
                                showError(message);
                            }
                        }
                    }
                });
    }

    private void showShelves(List<DiscoveryApi.Shelf> shelves) {
        setLoading(false, "");
        content.removeAllViews();
        for (DiscoveryApi.Shelf shelf : shelves) {
            // AI Filter (#36) applies to explore cards too.
            shelf.videos.retainAll(
                    DiscoveryApi.filterAi(this, shelf.videos));
            if (!shelf.videos.isEmpty() || !shelf.mixes.isEmpty()) {
                content.addView(shelfView(shelf));
            }
        }
        if (content.getChildCount() == 0) {
            showEmpty("Nothing here right now.");
            return;
        }
        focusFirstCard();
    }

    /** Empty shelf/mixes/community: message plus a real action. */
    private void showEmpty(String message) {
        content.addView(Ui.text(this, message, 15,
                Ui.TEXT_SECONDARY, false));
        Button retry = Ui.buttonWithIcon(this, "Refresh",
                IconButton.LOOP);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 14), 0, 0);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chipPicked = false;
                focusInvoker = v;
                if (lastLoad != null) {
                    lastLoad.run();
                }
            }
        });
        content.addView(retry, params);
        if (tv && mayMoveFocus()) {
            retry.requestFocus();
        }
    }

    private void showError(String message) {
        setLoading(false, "");
        content.removeAllViews();
        content.addView(Ui.text(this, message, 15, Ui.TEXT_SECONDARY,
                false));
        Button retry = Ui.buttonWithIcon(this, "Retry", IconButton.LOOP);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chipPicked = false;
                if (lastLoad != null) {
                    lastLoad.run();
                } else {
                    loadDestination(DiscoveryApi.DESTINATIONS[0][0]);
                }
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 14), 0, 0);
        content.addView(retry, params);
        if (tv && mayMoveFocus()) {
            retry.requestFocus();
        }
    }

    private void focusFirstCard() {
        if (!tv || chipPicked) {
            // A chip the user just picked keeps focus; only the
            // first load (or Back/retry) moves focus into the cards.
            return;
        }
        content.post(new Runnable() {
            @Override
            public void run() {
                // Ui.firstFocusable skips scroll containers: the
                // old local helper landed invisible focus on the
                // shelf HorizontalScrollView itself.
                View first = Ui.firstFocusable(content);
                if (first != null) {
                    first.requestFocus();
                }
            }
        });
    }

    // ---------------------------------------------------------------- views

    private TextView shelfTitle(String title) {
        TextView view = Ui.text(this, title, tv ? 20 : 17, Ui.TEXT, true);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 18), 0, Ui.dp(this, 10));
        view.setLayoutParams(params);
        return view;
    }

    private View shelfView(DiscoveryApi.Shelf shelf) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(shelfTitle(shelf.title));
        HorizontalScrollView rowScroll = new HorizontalScrollView(this);
        rowScroll.setFocusable(false);
        rowScroll.setHorizontalScrollBarEnabled(false);
        rowScroll.setFocusable(false);
        rowScroll.setFocusableInTouchMode(false);
        // Let D-pad focus scroll the row instead of clipping at edges.
        rowScroll.setClipToPadding(false);
        int bleed = Ui.dp(this, 6);
        rowScroll.setPadding(bleed, bleed, bleed, bleed);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        if (shelf.kind == DiscoveryApi.SHELF_MIXES) {
            for (DiscoveryApi.Mix mix : shelf.mixes) {
                row.addView(mixCard(mix));
            }
        } else {
            for (VideoItem item : shelf.videos) {
                row.addView(videoCard(item,
                        shelf.kind == DiscoveryApi.SHELF_SHORTS,
                        shelf.kind == DiscoveryApi.SHELF_MUSIC));
            }
        }
        rowScroll.addView(row);
        box.addView(rowScroll);
        return box;
    }

    /** Card background: quiet surface, thick white ring when focused. */
    private StateListDrawable cardBackground() {
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setColor(Ui.SURFACE_LIGHT);
        focused.setCornerRadius(Ui.dp(this, 14));
        focused.setStroke(Ui.dp(this, 3), Color.WHITE);
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setColor(Ui.SURFACE);
        normal.setCornerRadius(Ui.dp(this, 14));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[0], normal);
        return states;
    }

    private View videoCard(final VideoItem item, final boolean shorts,
                           final boolean music) {
        int cardWidth = Ui.dp(this, shorts ? (tv ? 150 : 120)
                : (tv ? 300 : 240));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBackground());
        card.setFocusable(true);
        card.setClickable(true);
        int pad = Ui.dp(this, 8);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, Ui.dp(this, 14), 0);
        card.setLayoutParams(cardParams);

        FrameLayout thumbFrame = new FrameLayout(this);
        thumbFrame.setBackground(Ui.rounded(this, Ui.SURFACE_LIGHT, 8));
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int thumbHeight = shorts ? cardWidth * 16 / 9 : cardWidth * 9 / 16;
        if (music && item.id.isEmpty()) {
            thumbHeight = cardWidth - pad * 2; // square cover art
        }
        thumbFrame.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, thumbHeight));
        final android.view.TextureView preview =
                new android.view.TextureView(this);
        preview.setVisibility(View.GONE);
        preview.setFocusable(false);
        preview.setClickable(false);
        Ui.clipRounded(preview, 8);
        thumbFrame.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, thumbHeight));
        String thumbUrl = music && !item.channelAvatarUrl.isEmpty()
                ? item.channelAvatarUrl : item.thumbUrl();
        if (!thumbUrl.isEmpty() && (item.id.length() == 11
                || !item.channelAvatarUrl.isEmpty())) {
            ThumbLoader.get(this).load(thumb, thumbUrl, cardWidth);
        }
        String badge = DiscoveryApi.looksLive(item) ? "LIVE"
                : DiscoveryApi.isAiLabelled(item) ? "AI"
                : item.duration;
        if (badge != null && !badge.isEmpty() && !shorts) {
            TextView badgeView = Ui.text(this, badge, 11, Color.WHITE, true);
            badgeView.setBackground(Ui.rounded(this,
                    "LIVE".equals(badge) ? Ui.ACCENT : 0xCC000000, 4));
            badgeView.setPadding(Ui.dp(this, 5), Ui.dp(this, 2),
                    Ui.dp(this, 5), Ui.dp(this, 2));
            FrameLayout.LayoutParams badgeParams =
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM | Gravity.END);
            badgeParams.setMargins(0, 0, Ui.dp(this, 6), Ui.dp(this, 6));
            thumbFrame.addView(badgeView, badgeParams);
        }
        card.addView(thumbFrame);

        TextView title = Ui.text(this, item.title, tv ? 15 : 14, Ui.TEXT,
                true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(0, Ui.dp(this, 8), 0, 0);
        card.addView(title, titleParams);

        String meta = item.channel;
        if (item.meta != null && !item.meta.isEmpty()) {
            meta = meta.isEmpty() ? item.meta : meta + " - " + item.meta;
        }
        if (!meta.isEmpty()) {
            TextView metaView = Ui.text(this, meta, 12, Ui.TEXT_SECONDARY,
                    false);
            metaView.setMaxLines(2);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(metaView);
        }

        boolean actionable = item.id.length() == 11
                || (music && item.id.isEmpty()
                        && !item.channelId.isEmpty());
        card.setFocusable(actionable);
        card.setClickable(actionable);
        if (actionable && item.id.length() == 11 && !shorts && !music) {
            // Feed preview on TV focus / mouse hover; stops on loss.
            card.setOnFocusChangeListener(
                    new View.OnFocusChangeListener() {
                        @Override
                        public void onFocusChange(View v,
                                                  boolean hasFocus) {
                            if (hasFocus) {
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.FeedPreview.schedule(
                                                ExploreActivity.this,
                                                preview, item);
                            } else {
                                io.github.shivytyahoo.youglidetube.lite
                                        .core.FeedPreview.stop();
                            }
                        }
                    });
            card.setOnHoverListener(new View.OnHoverListener() {
                @Override
                public boolean onHover(View v,
                                       android.view.MotionEvent event) {
                    if (event.getAction()
                            == android.view.MotionEvent.ACTION_HOVER_ENTER) {
                        io.github.shivytyahoo.youglidetube.lite.core
                                .FeedPreview.schedule(
                                        ExploreActivity.this, preview,
                                        item);
                    } else if (event.getAction()
                            == android.view.MotionEvent.ACTION_HOVER_EXIT) {
                        io.github.shivytyahoo.youglidetube.lite.core
                                .FeedPreview.stop();
                    }
                    return false;
                }
            });
        }
        if (actionable) {
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    io.github.shivytyahoo.youglidetube.lite.core
                            .FeedPreview.stop();
                    if (shorts && item.id.length() == 11) {
                        openShorts(item);
                    } else if (music && item.id.isEmpty()
                            && !item.channelId.isEmpty()) {
                        chipPicked = false;
                        pushBack();
                        loadMusicBrowse(item.channelId, item.title);
                    } else if (item.id.length() == 11) {
                        openWatch(item);
                    }
                }
            });
        }
        return card;
    }

    private View mixCard(final DiscoveryApi.Mix mix) {
        VideoItem asItem = new VideoItem(mix.seedVideoId, mix.title,
                "Mix - radio queue", "", "");
        View card = videoCard(asItem, false, false);
        // A mix plays from its seed even when the seed id is not a
        // plain 11-char video id; keep the card reachable.
        card.setFocusable(true);
        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playMix(mix);
            }
        });
        return card;
    }

    private void playMix(final DiscoveryApi.Mix mix) {
        final int gen = generation;
        setLoading(true, "Building your mix…");
        DiscoveryApi.mix(mix.seedVideoId,
                new DiscoveryApi.Callback<DiscoveryApi.Mix>() {
                    @Override
                    public void onResult(DiscoveryApi.Mix result) {
                        if (isFinishing() || isDestroyed()
                                || gen != generation) { return; }
                        setLoading(false, "");
                        if (result.videos.isEmpty()) {
                            Ui.safeToast(ExploreActivity.this, "Mix came back empty", android.widget.Toast.LENGTH_SHORT);
                            return;
                        }
                        // Clear the old queue, queue the rest,
                        // play the first now.
                        QueueStore.clear(ExploreActivity.this);
                        QueueStore.addAll(ExploreActivity.this,
                                result.videos.subList(1,
                                        result.videos.size()));
                        openWatch(result.videos.get(0));
                    }

                    @Override
                    public void onError(String message) {
                        if (gen != generation) { return; }
                        setLoading(false, "");
                        Ui.safeToast(ExploreActivity.this, message, android.widget.Toast.LENGTH_SHORT);
                    }
                });
    }

    private View postView(final DiscoveryApi.Post post) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBackground());
        card.setFocusable(true);
        card.setClickable(true);
        int pad = Ui.dp(this, 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, Ui.dp(this, 14));
        card.setLayoutParams(params);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        if (!post.authorAvatarUrl.isEmpty()) {
            ImageView avatar = new ImageView(this);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setBackground(Ui.rounded(this, Ui.SURFACE_LIGHT, 18));
            int size = Ui.dp(this, 36);
            LinearLayout.LayoutParams avatarParams =
                    new LinearLayout.LayoutParams(size, size);
            avatarParams.setMargins(0, 0, Ui.dp(this, 10), 0);
            header.addView(avatar, avatarParams);
            ThumbLoader.get(this).load(avatar, post.authorAvatarUrl,
                    Ui.dp(this, 72));
        }
        String authorLine = post.author;
        if (!post.publishedText.isEmpty()) {
            authorLine += " - " + post.publishedText;
        }
        header.addView(Ui.text(this, authorLine, 14, Ui.TEXT, true));
        card.addView(header);

        if (!post.text.isEmpty()) {
            TextView body = Ui.text(this, post.text, 15, Ui.TEXT, false);
            body.setMaxLines(8);
            body.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams bodyParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            bodyParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            card.addView(body, bodyParams);
            if (post.text.length() > 280) {
                final TextView bodyView = body;
                final Button more = Ui.button(this, "Read more");
                more.setTextSize(13);
                more.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean expanded = bodyView.getMaxLines() != 8;
                        bodyView.setMaxLines(expanded ? 8 : 40);
                        bodyView.setEllipsize(expanded
                                ? TextUtils.TruncateAt.END : null);
                        more.setText(expanded ? "Read more" : "Show less");
                    }
                });
                card.addView(more);
            }
        }

        if (!post.imageUrls.isEmpty()) {
            HorizontalScrollView imageScroll =
                    new HorizontalScrollView(this);
            imageScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout images = new LinearLayout(this);
            images.setOrientation(LinearLayout.HORIZONTAL);
            imageScroll.setFocusable(false);
            imageScroll.setFocusableInTouchMode(false);
            for (String url : post.imageUrls) {
                ImageView image = new ImageView(this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                // The card handles the tap; a focusable image with
                // no listener was a dead D-pad stop.
                image.setFocusable(false);
                image.setClickable(false);
                image.setContentDescription("Post image");
                image.setBackground(Ui.focusableBackground(this,
                        Ui.SURFACE_LIGHT, 12));
                Ui.clipRounded(image, 12);
                int width = Ui.dp(this, tv ? 420 : 280);
                LinearLayout.LayoutParams imageParams =
                        new LinearLayout.LayoutParams(width, width * 3 / 4);
                imageParams.setMargins(0, Ui.dp(this, 10), Ui.dp(this, 10),
                        0);
                images.addView(image, imageParams);
                ThumbLoader.get(this).load(image, url, width);
            }
            imageScroll.addView(images);
            card.addView(imageScroll);
        }

        for (DiscoveryApi.PollChoice choice : post.poll) {
            String label = choice.text;
            if (!choice.voteText.isEmpty()) {
                label += " - " + choice.voteText;
            } else if (choice.voteRatio >= 0) {
                label += " - " + Math.round(choice.voteRatio * 100) + "%";
            }
            TextView choiceView = Ui.text(this, label, 14, Ui.TEXT, false);
            choiceView.setBackground(Ui.focusableBackground(this,
                    Ui.SURFACE_LIGHT, 8));
            choiceView.setFocusable(true);
            choiceView.setClickable(true);
            choiceView.setContentDescription("Vote: " + choice.text
                    + " (opens the channel Posts tab)");
            choiceView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openChannelPosts(post);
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
        if (!post.poll.isEmpty()) {
            TextView pollNote = Ui.text(this,
                    "Tap a choice to vote on the channel Posts tab.", 12,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams pollNoteParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            pollNoteParams.setMargins(0, Ui.dp(this, 6), 0, 0);
            card.addView(pollNote, pollNoteParams);
        }
        if (!post.pollTotalText.isEmpty()) {
            TextView total = Ui.text(this, post.pollTotalText, 12,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams totalParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            totalParams.setMargins(0, Ui.dp(this, 6), 0, 0);
            card.addView(total, totalParams);
        }

        if (post.sharedVideo != null) {
            Button shared = Ui.button(this,
                    "Play video: " + post.sharedVideo.title);
            shared.setSingleLine(true);
            shared.setEllipsize(TextUtils.TruncateAt.END);
            shared.setMaxWidth(Ui.dp(this, tv ? 640 : 320));
            LinearLayout.LayoutParams sharedParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            sharedParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            shared.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openWatch(post.sharedVideo);
                }
            });
            card.addView(shared, sharedParams);
        }

        String counts = "";
        if (!post.likeText.isEmpty()) {
            counts = post.likeText + " likes";
        }
        if (!post.commentText.isEmpty()) {
            counts = counts.isEmpty() ? post.commentText + " comments"
                    : counts + " - " + post.commentText + " comments";
        }
        boolean canEngage = !post.authorChannelId.isEmpty()
                || !communityChannelId.isEmpty();
        if (canEngage) {
            // Like/comment live on the channel Posts tab; route
            // there instead of showing dead counts.
            Button engage = Ui.button(this, counts.isEmpty()
                    ? "Like / comment" : counts + " - Like / comment");
            engage.setSingleLine(true);
            engage.setEllipsize(TextUtils.TruncateAt.END);
            engage.setMaxWidth(Ui.dp(this, tv ? 640 : 320));
            LinearLayout.LayoutParams engageParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            engageParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            engage.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openChannelPosts(post);
                }
            });
            card.addView(engage, engageParams);
        } else if (!counts.isEmpty()) {
            TextView countsView = Ui.text(this, counts, 12,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams countsParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            countsParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            card.addView(countsView, countsParams);
        }

        boolean actionable = canEngage || post.sharedVideo != null;
        card.setFocusable(actionable);
        card.setClickable(actionable);
        if (actionable) {
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (canEngage) {
                        openChannelPosts(post);
                    } else if (post.sharedVideo != null) {
                        openWatch(post.sharedVideo);
                    }
                }
            });
        }
        return card;
    }

    // ------------------------------------------------------------- intents

    private void openWatch(VideoItem item) {
        DiscoveryApi.recordWatch(this, item, -1f);
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, item.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, item.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, item.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR,
                item.channelAvatarUrl);
        startActivity(intent);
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

    /** Engagement (like/poll/comments) lives on the Posts tab. */
    private void openChannelPosts(DiscoveryApi.Post post) {
        String id = !post.authorChannelId.isEmpty()
                ? post.authorChannelId : communityChannelId;
        if (id.isEmpty()) {
            Ui.safeToast(this, "This post cannot be opened here.",
                    Toast.LENGTH_SHORT);
            return;
        }
        Intent intent = new Intent(this, ChannelActivity.class);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID, id);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, post.author);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR,
                post.authorAvatarUrl);
        intent.putExtra(ChannelActivity.EXTRA_TAB, "posts");
        startActivity(intent);
    }

    private void openChannel(String channelId, String name, String avatar) {
        Intent intent = new Intent(this, ChannelActivity.class);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_ID, channelId);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_NAME, name);
        intent.putExtra(ChannelActivity.EXTRA_CHANNEL_AVATAR, avatar);
        startActivity(intent);
    }

    private static String emptyIfNull(String value) {
        return value == null ? "" : value;
    }
}
