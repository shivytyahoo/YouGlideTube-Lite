package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.widget.Toast;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.QueueStore;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;
import io.github.shivytyahoo.youglidetube.lite.ui.VideoGridAdapter;

/**
 * Playlist screen: cover, title, count, Play all / Shuffle, then the
 * playlist's videos as proper cards. Tapping a video plays it with the
 * rest of the playlist queued after it. Public playlists open as guest;
 * account lists (Watch Later/Liked) need sign-in, as before.
 */
public final class PlaylistActivity extends Activity {

    public static final String EXTRA_PLAYLIST_ID = "playlistId";
    public static final String EXTRA_PLAYLIST_TITLE = "playlistTitle";
    public static final String EXTRA_PLAYLIST_THUMB = "playlistThumb";
    public static final String EXTRA_PLAYLIST_COUNT = "playlistCount";
    public static final String EXTRA_PLAYLIST_CHANNEL = "playlistChannel";

    private static final int MAX_ITEMS = 200;

    private boolean tv;
    private String playlistId;
    private VideoGridAdapter adapter;
    private GridView grid;
    private ProgressBar spinner;
    private TextView messageText;
    private Button retryButton;
    private TextView titleView;
    private TextView subView;
    private Button playAllButton;
    private Button shuffleButton;
    private String continuation;
    private boolean loadingMore;
    private int totalCount = -1;
    private String failedToken;
    private final List<VideoItem> videos = new ArrayList<VideoItem>();
    private final java.util.Set<String> seenSetVideoIds =
            new java.util.HashSet<String>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        io.github.shivytyahoo.youglidetube.lite.core.Diagnostics.install(this);
        tv = Ui.isTv(this);
        playlistId = getIntent().getStringExtra(EXTRA_PLAYLIST_ID);
        adapter = new VideoGridAdapter(this, tv);
        View root = buildLayout(
                getIntent().getStringExtra(EXTRA_PLAYLIST_TITLE),
                getIntent().getStringExtra(EXTRA_PLAYLIST_THUMB),
                getIntent().getStringExtra(EXTRA_PLAYLIST_COUNT),
                getIntent().getStringExtra(EXTRA_PLAYLIST_CHANNEL));
        setContentView(root);
        Ui.applySystemBarInsets(root);
        String countExtra = getIntent().getStringExtra(EXTRA_PLAYLIST_COUNT);
        if (countExtra != null) {
            String digits = countExtra.replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                try {
                    totalCount = Integer.parseInt(digits);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        load(null);
        if (tv) {
            playAllButton.requestFocus();
        }
    }

    private View buildLayout(String title, String thumb, String count,
                             String channel) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int sidePad = Ui.dp(this, tv ? 36 : 16);
        root.setPadding(sidePad, Ui.dp(this, tv ? 28 : 14), sidePad, 0);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout coverFrame = new FrameLayout(this);
        coverFrame.setBackground(Ui.rounded(this, Ui.SURFACE_LIGHT, 14));
        Ui.clipRounded(coverFrame, 14);
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverFrame.addView(cover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams coverParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 220 : 150), Ui.dp(this, tv ? 124 : 84));
        coverParams.setMargins(0, 0, Ui.dp(this, 16), 0);
        header.addView(coverFrame, coverParams);
        if (thumb != null && !thumb.isEmpty()) {
            ThumbLoader.get(this).load(cover, thumb, Ui.dp(this, 480));
        }

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        titleView = Ui.text(this, title == null ? "Playlist" : title,
                tv ? 26 : 20, Ui.TEXT, true);
        titleView.setMaxLines(2);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView);
        subView = Ui.text(this, joinMeta(channel, count), 14,
                Ui.TEXT_SECONDARY, false);
        subView.setMaxLines(2);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        subParams.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        texts.addView(subView, subParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        playAllButton = Ui.buttonWithIcon(this, "Play all", IconButton.PLAY);
        playAllButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playFrom(0, false);
            }
        });
        actions.addView(playAllButton);
        shuffleButton = Ui.buttonWithIcon(this, "Shuffle", IconButton.LOOP);
        LinearLayout.LayoutParams shuffleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        shuffleParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        actions.addView(shuffleButton, shuffleParams);
        shuffleButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playFrom(0, true);
            }
        });
        texts.addView(actions);
        header.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        FrameLayout area = new FrameLayout(this);
        grid = new GridView(this);
        grid.setAdapter(adapter);
        grid.setSelector(Ui.focusRing(this));
        grid.setDrawSelectorOnTop(true);
        grid.setHorizontalSpacing(Ui.dp(this, 12));
        grid.setVerticalSpacing(Ui.dp(this, 16));
        grid.setPadding(Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6),
                Ui.dp(this, 24));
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
            public void onItemClick(AdapterView<?> parent, View view,
                                    int position, long id) {
                playFrom(position, false);
            }
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
            }

            @Override
            public void onScroll(AbsListView view, int firstVisible,
                                 int visibleCount, int totalCount) {
                if (continuation != null && !loadingMore
                        && totalCount < MAX_ITEMS
                        && firstVisible + visibleCount >= totalCount - 8) {
                    loadingMore = true;
                    load(continuation);
                }
            }
        });
        area.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerParams.gravity = Gravity.CENTER;
        area.addView(spinner, spinnerParams);

        LinearLayout messageBox = new LinearLayout(this);
        messageBox.setOrientation(LinearLayout.VERTICAL);
        messageBox.setGravity(Gravity.CENTER);
        messageBox.setTag("message");
        messageText = Ui.text(this, "", 16, Ui.TEXT_SECONDARY, false);
        messageText.setGravity(Gravity.CENTER);
        messageBox.addView(messageText);
        retryButton = Ui.buttonWithIcon(this, "Retry", IconButton.LOOP);
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.gravity = Gravity.CENTER_HORIZONTAL;
        retryParams.setMargins(0, Ui.dp(this, 16), 0, 0);
        messageBox.addView(retryButton, retryParams);
        messageBox.setVisibility(View.GONE);
        area.addView(messageBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Retry exactly what failed: a continuation page keeps
                // its token instead of restarting from page one.
                String token = failedToken;
                failedToken = null;
                if (token != null) {
                    loadingMore = true;
                }
                load(token);
            }
        });
        root.addView(area, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private static String joinMeta(String channel, String count) {
        StringBuilder sb = new StringBuilder();
        if (channel != null && !channel.isEmpty()) {
            sb.append(channel);
        }
        if (count != null && !count.isEmpty()) {
            if (sb.length() > 0) {
                sb.append("  -  ");
            }
            sb.append(count);
        }
        return sb.toString();
    }

    private void load(final String token) {
        if (token == null) {
            spinner.setVisibility(View.VISIBLE);
            View message = ((ViewGroup) grid.getParent())
                    .findViewWithTag("message");
            if (message != null) {
                message.setVisibility(View.GONE);
            }
        }
        LibraryStore.fetchServerPlaylist(this, playlistId, token,
                new LibraryStore.Callback<LibraryStore.ServerPlaylistPage>() {
                    @Override
                    public void onResult(LibraryStore.ServerPlaylistPage page) {
                        if (isFinishing() || isDestroyed()) { return; }
                        spinner.setVisibility(View.GONE);
                        loadingMore = false;
                        failedToken = null;
                        continuation = page.continuation;
                        if (page.totalCount > 0) {
                            totalCount = page.totalCount;
                        }
                        if (token == null) {
                            videos.clear();
                            seenSetVideoIds.clear();
                            if (!page.title.isEmpty()) {
                                titleView.setText(page.title);
                            }
                        }
                        for (LibraryStore.PlaylistEntry entry : page.entries) {
                            // Overlapping pages repeat rows; a playlist
                            // may legitimately hold duplicates, so only
                            // the row identity (setVideoId) dedupes.
                            if (entry.setVideoId != null
                                    && !seenSetVideoIds.add(entry.setVideoId)) {
                                continue;
                            }
                            if (videos.size() < MAX_ITEMS) {
                                videos.add(entry.video);
                            }
                        }
                        adapter.setItems(new ArrayList<VideoItem>(videos));
                        if (videos.isEmpty()) {
                            // Empty is a fact, not an error: no Retry.
                            showMessage("This playlist is empty.", false);
                        } else {
                            View message = ((ViewGroup) grid.getParent())
                                    .findViewWithTag("message");
                            if (message != null) {
                                message.setVisibility(View.GONE);
                            }
                            if (tv && (getCurrentFocus() == null
                                    || getCurrentFocus()
                                            == retryButton)) {
                                // Retry just hid with the message.
                                grid.requestFocus();
                            }
                            String countText = totalCount > videos.size()
                                    ? videos.size() + " of " + totalCount
                                            + " videos"
                                    : videos.size() == 1 ? "1 video"
                                            : videos.size() + " videos";
                            if (videos.size() >= MAX_ITEMS
                                    && continuation != null) {
                                countText += " (first " + MAX_ITEMS
                                        + " shown)";
                            }
                            subView.setText(countText);
                            // Focus stays where the user left it
                            // (Play all initially); loading a page must
                            // never yank it into the grid.
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) { return; }
                        spinner.setVisibility(View.GONE);
                        loadingMore = false;
                        failedToken = token;
                        if (token == null) {
                            showMessage("Could not open this playlist.\n"
                                    + message, true);
                        } else {
                            // Keep the videos and the token; offer a
                            // retry of this page, not a restart.
                            showMessage("Could not load more videos.\n"
                                    + message, true);
                        }
                    }
                });
    }

    private void showMessage(String message) {
        showMessage(message, true);
    }

    private void showMessage(String message, boolean showRetry) {
        messageText.setText(message);
        retryButton.setVisibility(showRetry ? View.VISIBLE : View.GONE);
        View box = ((ViewGroup) grid.getParent()).findViewWithTag("message");
        if (box != null) {
            box.setVisibility(View.VISIBLE);
        }
        if (tv && showRetry) {
            // Retry must own the remote while the message is up;
            // focus left on cards behind it made OK play hidden
            // videos and Retry unreachable.
            retryButton.requestFocus();
        } else if (tv && playAllButton != null) {
            playAllButton.requestFocus();
        }
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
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
                View target = retryButton != null
                        && retryButton.getVisibility() == View.VISIBLE
                        ? retryButton
                        : !videos.isEmpty() ? grid : playAllButton;
                if (target != null) {
                    target.requestFocus();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /** Play from an index with the rest of the playlist queued after. */
    private void playFrom(int index, boolean shuffle) {
        if (videos.isEmpty() || index < 0 || index >= videos.size()) {
            Toast.makeText(this, videos.isEmpty()
                    ? "Nothing to play in this playlist yet."
                    : "That video is not available.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        List<VideoItem> order = new ArrayList<VideoItem>(videos);
        VideoItem first;
        if (shuffle) {
            Collections.shuffle(order);
            first = order.remove(0);
        } else {
            first = order.get(index);
            order = new ArrayList<VideoItem>(
                    order.subList(index + 1, order.size()));
        }
        QueueStore.clear(this);
        QueueStore.addAll(this, order);
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, first.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, first.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, first.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, first.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR,
                first.channelAvatarUrl);
        startActivity(intent);
    }
}
