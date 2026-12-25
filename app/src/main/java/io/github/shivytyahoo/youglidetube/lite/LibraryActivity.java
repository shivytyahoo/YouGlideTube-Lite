package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore.Playlist;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore.PlaylistEntry;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore.ServerPlaylistPage;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;
import io.github.shivytyahoo.youglidetube.lite.core.Settings;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Library: playlists (local and account), Watch Later, Liked, History
 * and Downloads in one light screen. Tap plays or opens; long-press (or
 * the remote's Menu key) opens options such as remove, rename and
 * delete. Every row and tab is D-pad focusable with a visible ring or
 * accent pill, and the same rows take touch on the phone.
 */
public final class LibraryActivity extends Activity {

    /** Which tab to open: "playlists", "watch_later", "liked", "history", "downloads". */
    public static final String EXTRA_TAB = "tab";

    private static final int TAB_PLAYLISTS = 0;
    private static final int TAB_WATCH_LATER = 1;
    private static final int TAB_LIKED = 2;
    private static final int TAB_HISTORY = 3;
    private static final int TAB_DOWNLOADS = 4;
    private static final String[] TAB_NAMES =
            {"Playlists", "Watch Later", "Liked", "History", "Downloads"};

    private static final int ROW_HEADER = 0;
    private static final int ROW_PLAYLIST = 1;
    private static final int ROW_VIDEO = 2;
    private static final int ROW_ACTION = 3;
    private static final int ROW_NOTE = 4;
    private static final int ROW_DOWNLOAD = 5;

    private static final class Row {
        int kind;
        Playlist playlist;
        VideoItem video;
        String setVideoId;
        String label = "";
        String sublabel = "";
        int action;
        io.github.shivytyahoo.youglidetube.lite.core.DownloadsStore.Entry
                download;
    }

    private static final int ACTION_NEW_PLAYLIST = 1;
    private static final int ACTION_LOAD_MORE = 2;
    private static final int ACTION_CLEAR_HISTORY = 3;
    private static final int ACTION_RETRY_SERVER = 4;
    private static final int ACTION_OPEN_DOWNLOADS = 5;
    private static final int ACTION_REFRESH_SERVER = 6;
    private static final int ACTION_PLAY_ALL = 7;
    private static final int ACTION_SHUFFLE = 8;
    private static final int ACTION_SIGN_IN = 9;
    private static final int ACTION_NEW_SERVER_PLAYLIST = 10;

    private boolean tv;
    private int tab = TAB_PLAYLISTS;
    private final List<Row> rows = new ArrayList<Row>();
    private RowAdapter adapter;
    private ListView list;
    private TextView headerTitle;
    private TextView headerSub;
    private Button backButton;
    private ProgressBar spinner;
    private final Button[] tabButtons = new Button[TAB_NAMES.length];

    /** Non-null while a playlist detail is open. */
    private Playlist detail;
    private String detailContinuation;
    private boolean detailLoading;

    private List<Playlist> serverPlaylists;
    private boolean serverLoading;
    private String serverError;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        tv = Ui.isTv(this);
        String wanted = getIntent().getStringExtra(EXTRA_TAB);
        if ("watch_later".equals(wanted)) {
            tab = TAB_WATCH_LATER;
        } else if ("liked".equals(wanted)) {
            tab = TAB_LIKED;
        } else if ("history".equals(wanted)) {
            tab = TAB_HISTORY;
        } else if ("downloads".equals(wanted)) {
            tab = TAB_DOWNLOADS;
        }
        View root = buildLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        showTab(tab);
        if (tv) {
            list.requestFocus();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Local lists may have changed on the watch page. Preserve
        // selection/scroll; server detail is never refetched here.
        int selected = list == null ? -1 : list.getSelectedItemPosition();
        int first = list == null ? 0 : list.getFirstVisiblePosition();
        View firstChild = list == null ? null : list.getChildAt(0);
        int top = firstChild == null ? 0 : firstChild.getTop();
        if (detail != null && !detail.server) {
            openLocalDetail(detail.id, false);
        } else if (detail == null) {
            rebuildRows();
        } else {
            return;
        }
        if (list != null && !rows.isEmpty()) {
            int target = selected >= 0
                    ? Math.min(selected, rows.size() - 1) : first;
            list.setSelectionFromTop(
                    Math.min(target, rows.size() - 1), top);
        }
    }

    @Override
    public void onBackPressed() {
        if (detail != null) {
            closeDetail();
        } else {
            super.onBackPressed();
        }
    }

    // ---------------------------------------------------------------- layout

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int side = Ui.dp(this, tv ? 48 : 16);
        root.setPadding(side, Ui.dp(this, tv ? 32 : 16), side, Ui.dp(this, 16));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        backButton = Ui.buttonWithIcon(this, "Back", IconButton.BACK);
        backButton.setVisibility(View.GONE);
        backButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDetail();
            }
        });
        header.addView(backButton);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titlesParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titlesParams.setMargins(Ui.dp(this, 12), 0, 0, 0);
        headerTitle = Ui.text(this, "Library", tv ? 28 : 24, Ui.TEXT, true);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(headerTitle);
        headerSub = Ui.text(this, "", 13, Ui.TEXT_SECONDARY, false);
        titles.addView(headerSub);
        header.addView(titles, titlesParams);
        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        header.addView(spinner);
        root.addView(header);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setFocusable(false);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 10));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            Button button = Ui.button(this, TAB_NAMES[i]);
            button.setTag(index);
            button.setOnFocusChangeListener(
                    new View.OnFocusChangeListener() {
                        @Override
                        public void onFocusChange(View v,
                                                  boolean hasFocus) {
                            refreshTabs();
                        }
                    });
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    detail = null;
                    showTab(index);
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                params.setMargins(Ui.dp(this, 8), 0, 0, 0);
            }
            tabBar.addView(button, params);
            tabButtons[i] = button;
        }
        tabScroll.addView(tabBar);
        root.addView(tabScroll);

        adapter = new RowAdapter();
        list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(Ui.focusRing(this));
        list.setDrawSelectorOnTop(true);
        list.setFocusable(true);
        list.setPadding(0, 0, 0, Ui.dp(this, tv ? 24 : 36));
        list.setClipToPadding(false);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view,
                                    int position, long id) {
                onRowTap(rows.get(position));
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view,
                                           int position, long id) {
                return onRowOptions(rows.get(position));
            }
        });
        list.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_MENU
                        && event.getAction() == KeyEvent.ACTION_DOWN) {
                    int position = list.getSelectedItemPosition();
                    if (position >= 0 && position < rows.size()) {
                        return onRowOptions(rows.get(position));
                    }
                }
                return false;
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private void refreshTabs() {
        for (int i = 0; i < tabButtons.length; i++) {
            boolean selected = i == tab && detail == null;
            tabButtons[i].setBackground(Ui.chipBackground(this, selected));
            // White when focused+selected (accent fill), readable
            // in every other state too.
            tabButtons[i].setTextColor(selected
                    ? Color.WHITE
                    : tabButtons[i].isFocused()
                            ? Color.WHITE : Ui.TEXT_SECONDARY);
        }
        backButton.setVisibility(detail == null ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ tabs

    private void showTab(int index) {
        tab = index;
        detail = null;
        detailContinuation = null;
        headerTitle.setText("Library");
        refreshTabs();
        if (tab == TAB_PLAYLISTS && Auth.get(this).signedIn()
                && serverPlaylists == null && !serverLoading) {
            loadServerPlaylists();
        }
        rebuildRows();
    }

    private void rebuildRows() {
        rows.clear();
        if (detail != null) {
            adapter.notifyDataSetChanged();
            return;
        }
        switch (tab) {
            case TAB_PLAYLISTS:
                buildPlaylistRows();
                headerSub.setText(Auth.get(this).signedIn()
                        ? "On this device and your account"
                        : "On this device");
                break;
            case TAB_WATCH_LATER:
                buildVideoRows(LibraryStore.watchLater(this),
                        "Nothing saved yet. Save a video from its watch page.");
                headerSub.setText(countLabel(LibraryStore.watchLater(this).size()));
                break;
            case TAB_LIKED:
                buildVideoRows(LibraryStore.liked(this),
                        "No liked videos yet.");
                headerSub.setText(countLabel(LibraryStore.liked(this).size()));
                break;
            case TAB_HISTORY:
                List<VideoItem> history = LibraryStore.history(this);
                if (!history.isEmpty()) {
                    rows.add(actionRow(ACTION_CLEAR_HISTORY, "Clear watch history"));
                }
                buildVideoRows(history, "Videos you watch will appear here.");
                headerSub.setText(countLabel(history.size()));
                break;
            case TAB_DOWNLOADS:
                rows.add(actionRow(ACTION_OPEN_DOWNLOADS,
                        "Open Downloads manager"));
                rows.add(noteRow("Download folder: "
                        + Settings.downloadFolderName(this)));
                String status = Downloader.lastStatus();
                if (status != null && !status.isEmpty()) {
                    rows.add(noteRow(status));
                }
                java.util.List<io.github.shivytyahoo.youglidetube.lite.core
                        .DownloadsStore.Entry> downloads =
                        io.github.shivytyahoo.youglidetube.lite.core
                                .DownloadsStore.list(this);
                if (downloads.isEmpty()) {
                    rows.add(noteRow("No downloads yet. Download a video "
                            + "from its watch page."));
                }
                for (io.github.shivytyahoo.youglidetube.lite.core
                        .DownloadsStore.Entry entry : downloads) {
                    Row row = new Row();
                    row.kind = ROW_DOWNLOAD;
                    row.download = entry;
                    row.label = entry.title.isEmpty()
                            ? entry.fileName : entry.title;
                    row.sublabel = entry.metaLine();
                    if (!entry.exists) {
                        row.sublabel = (row.sublabel.isEmpty() ? ""
                                : row.sublabel + " - ") + "File not found";
                    }
                    rows.add(row);
                }
                headerSub.setText(downloads.size() == 1
                        ? "1 download" : downloads.size() + " downloads");
                break;
            default:
                break;
        }
        adapter.notifyDataSetChanged();
    }

    private void buildPlaylistRows() {
        rows.add(headerRow("On this device"));
        rows.add(actionRow(ACTION_NEW_PLAYLIST, "New playlist"));
        for (Playlist playlist : LibraryStore.userPlaylists(this)) {
            rows.add(playlistRow(playlist));
        }
        if (LibraryStore.userPlaylists(this).isEmpty()) {
            rows.add(noteRow("No local playlists yet. Create one, then save "
                    + "videos into it from the watch page."));
        }
        rows.add(headerRow("Your account"));
        if (!Auth.get(this).signedIn()) {
            rows.add(noteRow("Sign in to see your account playlists. "
                    + "Local playlists work without an account."));
            rows.add(actionRow(ACTION_SIGN_IN, "Sign in"));
        } else if (serverLoading) {
            rows.add(noteRow("Loading your account playlists..."));
        } else if (serverError != null) {
            rows.add(noteRow("Account playlists could not be loaded. "
                    + serverError));
            rows.add(actionRow(ACTION_RETRY_SERVER, "Try again"));
        } else if (serverPlaylists != null) {
            rows.add(actionRow(ACTION_NEW_SERVER_PLAYLIST,
                    "New account playlist"));
            for (Playlist playlist : serverPlaylists) {
                rows.add(playlistRow(playlist));
            }
            rows.add(actionRow(ACTION_REFRESH_SERVER, "Refresh account playlists"));
        }
    }

    private void buildVideoRows(List<VideoItem> videos, String emptyText) {
        if (videos.isEmpty()) {
            rows.add(noteRow(emptyText));
            return;
        }
        rows.add(actionRow(ACTION_PLAY_ALL, "Play all"));
        rows.add(actionRow(ACTION_SHUFFLE, "Shuffle play"));
        for (VideoItem video : videos) {
            rows.add(videoRow(video, null));
        }
    }

    private java.util.List<VideoItem> currentVideos() {
        java.util.List<VideoItem> videos =
                new java.util.ArrayList<VideoItem>();
        for (Row row : rows) {
            if (row.kind == ROW_VIDEO && row.video != null) {
                videos.add(row.video);
            }
        }
        return videos;
    }

    /** Play with playlist context: the rest queues behind this video. */
    private void playWithContext(VideoItem item, boolean shuffle) {
        java.util.List<VideoItem> videos = currentVideos();
        io.github.shivytyahoo.youglidetube.lite.core.QueueStore
                .clear(this);
        java.util.List<VideoItem> rest =
                new java.util.ArrayList<VideoItem>();
        boolean after = false;
        for (VideoItem video : videos) {
            if (after) {
                rest.add(video);
            } else if (video.id.equals(item.id)) {
                after = true;
            }
        }
        if (shuffle) {
            java.util.Collections.shuffle(rest);
        }
        io.github.shivytyahoo.youglidetube.lite.core.QueueStore
                .addAll(this, rest);
        playVideo(item);
    }

    private void playAll(boolean shuffle) {
        java.util.List<VideoItem> videos = currentVideos();
        if (videos.isEmpty()) {
            toast("Nothing to play here yet.");
            return;
        }
        VideoItem first = shuffle
                ? videos.get(new java.util.Random().nextInt(videos.size()))
                : videos.get(0);
        playWithContext(first, shuffle);
    }

    private String countLabel(int count) {
        return count == 1 ? "1 video" : count + " videos";
    }

    // ---------------------------------------------------------------- detail

    private void openPlaylist(Playlist playlist) {
        if (playlist.server) {
            openServerDetail(playlist);
        } else {
            openLocalDetail(playlist.id, true);
        }
    }

    private void openLocalDetail(String playlistId, boolean focusList) {
        Playlist playlist = LibraryStore.localPlaylist(this, playlistId);
        if (playlist == null) {
            showTab(TAB_PLAYLISTS);
            return;
        }
        detail = playlist;
        detailContinuation = null;
        headerTitle.setText(playlist.name);
        headerSub.setText(countLabel(playlist.videos.size()) + " - On this device");
        refreshTabs();
        rows.clear();
        if (playlist.videos.isEmpty()) {
            rows.add(noteRow("This playlist is empty."));
        } else {
            rows.add(actionRow(ACTION_PLAY_ALL, "Play all"));
            rows.add(actionRow(ACTION_SHUFFLE, "Shuffle play"));
            for (VideoItem video : playlist.videos) {
                rows.add(videoRow(video, null));
            }
        }
        adapter.notifyDataSetChanged();
        if (focusList && tv) {
            list.setSelection(0);
            list.requestFocus();
        }
    }

    private void openServerDetail(final Playlist playlist) {
        detail = playlist;
        detailContinuation = null;
        headerTitle.setText(playlist.name);
        headerSub.setText("Your account");
        refreshTabs();
        rows.clear();
        rows.add(noteRow("Loading..."));
        adapter.notifyDataSetChanged();
        if (tv) {
            list.requestFocus();
        }
        detailLoading = true;
        spinner.setVisibility(View.VISIBLE);
        LibraryStore.fetchServerPlaylist(this, playlist.id, null,
                new LibraryStore.Callback<ServerPlaylistPage>() {
                    @Override
                    public void onResult(ServerPlaylistPage page) {
                        if (isFinishing() || isDestroyed()) { return; }
                        detailLoading = false;
                        spinner.setVisibility(View.GONE);
                        if (detail != playlist) {
                            return;
                        }
                        if (!page.title.isEmpty()) {
                            headerTitle.setText(page.title);
                        }
                        detailContinuation = page.continuation;
                        rows.clear();
                        if (page.entries.isEmpty()) {
                            rows.add(noteRow("No videos returned for this playlist."));
                        } else {
                            rows.add(actionRow(ACTION_PLAY_ALL, "Play all"));
                            rows.add(actionRow(ACTION_SHUFFLE,
                                    "Shuffle play"));
                            for (PlaylistEntry entry : page.entries) {
                                rows.add(videoRow(entry.video, entry.setVideoId));
                            }
                            if (detailContinuation != null) {
                                rows.add(actionRow(ACTION_LOAD_MORE, "Load more"));
                            }
                        }
                        headerSub.setText(countLabel(page.entries.size())
                                + " - Your account");
                        adapter.notifyDataSetChanged();
                    }

                    @Override
                    public void onError(String message) {
                        detailLoading = false;
                        spinner.setVisibility(View.GONE);
                        if (detail != playlist) {
                            return;
                        }
                        rows.clear();
                        rows.add(noteRow("This playlist could not be loaded. "
                                + message));
                        adapter.notifyDataSetChanged();
                    }
                });
    }

    private void loadMoreDetail() {
        if (detail == null || !detail.server || detailContinuation == null
                || detailLoading) {
            return;
        }
        final Playlist playlist = detail;
        detailLoading = true;
        spinner.setVisibility(View.VISIBLE);
        LibraryStore.fetchServerPlaylist(this, playlist.id, detailContinuation,
                new LibraryStore.Callback<ServerPlaylistPage>() {
                    @Override
                    public void onResult(ServerPlaylistPage page) {
                        if (isFinishing() || isDestroyed()) { return; }
                        detailLoading = false;
                        spinner.setVisibility(View.GONE);
                        if (detail != playlist) {
                            return;
                        }
                        // Drop the Load more row, append, re-add if needed.
                        if (!rows.isEmpty()
                                && rows.get(rows.size() - 1).kind == ROW_ACTION) {
                            rows.remove(rows.size() - 1);
                        }
                        if (page.entries.isEmpty()) {
                            detailContinuation = null;
                            toast("No more videos returned.");
                        } else {
                            for (PlaylistEntry entry : page.entries) {
                                rows.add(videoRow(entry.video, entry.setVideoId));
                            }
                            detailContinuation = page.continuation;
                            if (detailContinuation != null) {
                                rows.add(actionRow(ACTION_LOAD_MORE, "Load more"));
                            }
                        }
                        adapter.notifyDataSetChanged();
                    }

                    @Override
                    public void onError(String message) {
                        detailLoading = false;
                        spinner.setVisibility(View.GONE);
                        toast("Could not load more. " + message);
                    }
                });
    }

    private void closeDetail() {
        detail = null;
        detailContinuation = null;
        showTab(tab);
        if (tv) {
            list.requestFocus();
        }
    }

    // --------------------------------------------------------------- actions

    private void onRowTap(Row row) {
        switch (row.kind) {
            case ROW_PLAYLIST:
                openPlaylist(row.playlist);
                break;
            case ROW_VIDEO:
                playWithContext(row.video, false);
                break;
            case ROW_DOWNLOAD:
                openDownload(row.download);
                break;
            case ROW_ACTION:
                onAction(row.action);
                break;
            default:
                break;
        }
    }

    private void onAction(int action) {
        switch (action) {
            case ACTION_NEW_PLAYLIST:
                showNameDialog("New playlist", "", "Create",
                        new NameListener() {
                            @Override
                            public void onName(String name) {
                                Playlist created =
                                        LibraryStore.createPlaylist(
                                                LibraryActivity.this, name);
                                if (created == null) {
                                    toast("Playlist limit reached.");
                                } else {
                                    rebuildRows();
                                    toast("Playlist created.");
                                }
                            }
                        });
                break;
            case ACTION_NEW_SERVER_PLAYLIST:
                showCreateServerPlaylist();
                break;
            case ACTION_LOAD_MORE:
                loadMoreDetail();
                break;
            case ACTION_CLEAR_HISTORY:
                showOptions("Clear watch history?",
                        new String[]{"Clear history", "Cancel"}, 1,
                        new OptionListener() {
                            @Override
                            public void onOption(int index) {
                                if (index == 0) {
                                    LibraryStore.clearHistory(LibraryActivity.this);
                                    rebuildRows();
                                    toast("History cleared.");
                                }
                            }
                        });
                break;
            case ACTION_RETRY_SERVER:
            case ACTION_REFRESH_SERVER:
                serverPlaylists = null;
                serverError = null;
                loadServerPlaylists();
                rebuildRows();
                break;
            case ACTION_OPEN_DOWNLOADS:
                openDownloads(true);
                break;
            case ACTION_SIGN_IN:
                startActivity(new Intent(this, SettingsActivity.class));
                break;
            case ACTION_PLAY_ALL:
                playAll(false);
                break;
            case ACTION_SHUFFLE:
                playAll(true);
                break;
            default:
                break;
        }
    }

    private boolean onRowOptions(final Row row) {
        if (row.kind == ROW_PLAYLIST && row.playlist != null
                && row.playlist.server) {
            String privacyLabel = "Privacy"
                    + (row.playlist.privacy == null
                            || row.playlist.privacy.isEmpty() ? ""
                            : ": " + privacyName(row.playlist.privacy));
            showOptions(row.playlist.name,
                    new String[]{"Open", "Play all", "Shuffle play",
                            "Rename", privacyLabel, "Delete playlist"},
                    new OptionListener() {
                        @Override
                        public void onOption(int index) {
                            if (index == 0) {
                                openPlaylist(row.playlist);
                            } else if (index == 1) {
                                playServerPlaylist(row.playlist, false);
                            } else if (index == 2) {
                                playServerPlaylist(row.playlist, true);
                            } else if (index == 3) {
                                showNameDialog("Rename playlist",
                                        row.playlist.name, "Save",
                                        new NameListener() {
                                            @Override
                                            public void onName(
                                                    final String name) {
                                                LibraryStore
                                                        .renameServerPlaylist(
                                                        LibraryActivity.this,
                                                        row.playlist.id, name,
                                                        new LibraryStore
                                                                .Callback<Boolean>() {
                                                            @Override
                                                            public void onResult(Boolean ok) {
                                                                if (isFinishing() || isDestroyed()) { return; }
                                                                row.playlist.name = name;
                                                                adapter.notifyDataSetChanged();
                                                                toast("Playlist renamed.");
                                                            }

                                                            @Override
                                                            public void onError(String message) {
                                                                toast(message);
                                                            }
                                                        });
                                            }
                                        });
                            } else if (index == 4) {
                                showPrivacyOptions(row.playlist);
                            } else {
                                showOptions("Delete \"" + row.playlist.name + "\"?",
                                        new String[]{"Delete", "Cancel"}, 1,
                                        new OptionListener() {
                                            @Override
                                            public void onOption(int confirm) {
                                                if (confirm != 0) {
                                                    return;
                                                }
                                                LibraryStore
                                                        .deleteServerPlaylist(
                                                        LibraryActivity.this,
                                                        row.playlist.id,
                                                        new LibraryStore
                                                                .Callback<Boolean>() {
                                                            @Override
                                                            public void onResult(Boolean ok) {
                                                                if (isFinishing() || isDestroyed()) { return; }
                                                                if (serverPlaylists != null) {
                                                                    serverPlaylists.remove(row.playlist);
                                                                }
                                                                rebuildRows();
                                                                toast("Playlist deleted.");
                                                            }

                                                            @Override
                                                            public void onError(String message) {
                                                                toast(message);
                                                            }
                                                        });
                                            }
                                        });
                            }
                        }
                    });
            return true;
        }
        if (row.kind == ROW_PLAYLIST && row.playlist != null
                && !row.playlist.server) {
            showOptions(row.playlist.name,
                    new String[]{"Open", "Rename", "Delete playlist"},
                    new OptionListener() {
                        @Override
                        public void onOption(int index) {
                            if (index == 0) {
                                openPlaylist(row.playlist);
                            } else if (index == 1) {
                                showNameDialog("Rename playlist",
                                        row.playlist.name, "Save",
                                        new NameListener() {
                                            @Override
                                            public void onName(String name) {
                                                boolean renamed =
                                                        LibraryStore
                                                        .renamePlaylist(
                                                        LibraryActivity.this,
                                                        row.playlist.id, name);
                                                rebuildRows();
                                                toast(renamed
                                                        ? "Playlist renamed."
                                                        : "Could not rename "
                                                                + "this playlist.");
                                            }
                                        });
                            } else if (index == 2) {
                                showOptions("Delete \"" + row.playlist.name + "\"?",
                                        new String[]{"Delete", "Cancel"}, 1,
                                        new OptionListener() {
                                            @Override
                                            public void onOption(int confirm) {
                                                if (confirm == 0) {
                                                    boolean deleted =
                                                            LibraryStore
                                                            .deletePlaylist(
                                                            LibraryActivity.this,
                                                            row.playlist.id);
                                                    rebuildRows();
                                                    toast(deleted
                                                            ? "Playlist deleted."
                                                            : "Could not delete "
                                                                    + "this playlist.");
                                                }
                                            }
                                        });
                            }
                        }
                    });
            return true;
        }
        if (row.kind == ROW_VIDEO && row.video != null) {
            final boolean inDetail = detail != null;
            final boolean inHistory = detail == null && tab == TAB_HISTORY;
            final boolean inBuiltIn = detail == null
                    && (tab == TAB_WATCH_LATER || tab == TAB_LIKED);
            String removeLabel = inHistory ? "Remove from history"
                    : inBuiltIn ? "Remove"
                    : inDetail ? "Remove from playlist" : null;
            final boolean canMove = inDetail;
            String[] labels = removeLabel == null
                    ? new String[]{"Play"}
                    : canMove
                    ? new String[]{"Play", "Move up", "Move down",
                            removeLabel}
                    : new String[]{"Play", removeLabel};
            showOptions(row.video.title, labels, new OptionListener() {
                @Override
                public void onOption(int index) {
                    if (index == 0) {
                        playVideo(row.video);
                    } else if (canMove && index == 1) {
                        moveDetailVideo(row, -1);
                    } else if (canMove && index == 2) {
                        moveDetailVideo(row, 1);
                    } else if (inHistory) {
                        LibraryStore.removeHistoryItem(
                                LibraryActivity.this, row.video.id);
                        rebuildRows();
                        toast("Removed from history.");
                    } else if (inBuiltIn) {
                        boolean removed = LibraryStore.removeVideo(
                                LibraryActivity.this,
                                tab == TAB_WATCH_LATER
                                        ? LibraryStore.ID_WATCH_LATER
                                        : LibraryStore.ID_LIKED,
                                row.video.id);
                        rebuildRows();
                        toast(removed ? "Removed."
                                : "This video was not in the list.");
                    } else if (inDetail && detail.server) {
                        removeServerVideo(row);
                    } else if (inDetail) {
                        boolean removed = LibraryStore.removeVideo(
                                LibraryActivity.this, detail.id,
                                row.video.id);
                        openLocalDetail(detail.id, false);
                        toast(removed ? "Removed from playlist."
                                : "This video was not in the playlist.");
                    }
                }
            });
            return true;
        }
        return false;
    }

    private void moveDetailVideo(final Row row, int delta) {
        int videoIndex = -1;
        int count = 0;
        Row neighbour = null;
        for (Row candidate : rows) {
            if (candidate.kind != ROW_VIDEO) {
                continue;
            }
            if (candidate == row) {
                videoIndex = count;
            }
            count++;
        }
        int target = videoIndex + delta;
        if (videoIndex < 0 || target < 0 || target >= count) {
            toast(delta < 0 ? "Already at the top."
                    : "Already at the bottom.");
            return;
        }
        int seen = 0;
        for (Row candidate : rows) {
            if (candidate.kind != ROW_VIDEO) {
                continue;
            }
            if (seen == target) {
                neighbour = candidate;
            }
            seen++;
        }
        if (!detail.server) {
            boolean moved = LibraryStore.moveVideo(this, detail.id,
                    videoIndex, target);
            openLocalDetail(detail.id, false);
            toast(moved ? "Moved." : "Could not move this video.");
            return;
        }
        final Row other = neighbour;
        LibraryStore.moveServerVideo(this, detail.id, row.setVideoId,
                delta > 0 && other != null ? other.setVideoId : null,
                delta < 0 && other != null ? other.setVideoId : null,
                new LibraryStore.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean ok) {
                        if (isFinishing() || isDestroyed()) { return; }
                        int from = rows.indexOf(row);
                        int to = other == null ? -1 : rows.indexOf(other);
                        if (from >= 0 && to >= 0) {
                            rows.remove(from);
                            rows.add(to, row);
                            adapter.notifyDataSetChanged();
                        }
                        toast("Moved.");
                    }

                    @Override
                    public void onError(String message) {
                        toast(message);
                    }
                });
    }

    private void playServerPlaylist(final Playlist playlist,
                                    final boolean shuffle) {
        toast("Loading playlist...");
        LibraryStore.fetchServerPlaylist(this, playlist.id, null,
                new LibraryStore.Callback<ServerPlaylistPage>() {
                    @Override
                    public void onResult(ServerPlaylistPage page) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (page.entries.isEmpty()) {
                            toast("This playlist has no videos "
                                    + "the app could read.");
                            return;
                        }
                        java.util.List<VideoItem> videos =
                                new java.util.ArrayList<VideoItem>();
                        for (PlaylistEntry entry : page.entries) {
                            videos.add(entry.video);
                        }
                        VideoItem first = shuffle ? videos.get(
                                new java.util.Random()
                                        .nextInt(videos.size()))
                                : videos.get(0);
                        io.github.shivytyahoo.youglidetube.lite.core
                                .QueueStore.clear(LibraryActivity.this);
                        java.util.List<VideoItem> rest =
                                new java.util.ArrayList<VideoItem>(videos);
                        rest.remove(first);
                        if (shuffle) {
                            java.util.Collections.shuffle(rest);
                        }
                        io.github.shivytyahoo.youglidetube.lite.core
                                .QueueStore.addAll(LibraryActivity.this,
                                        rest);
                        playVideo(first);
                    }

                    @Override
                    public void onError(String message) {
                        toast("Could not load this playlist. " + message);
                    }
                });
    }

    private void removeServerVideo(final Row row) {
        final Playlist playlist = detail;
        LibraryStore.removeFromServerPlaylist(this, playlist.id, row.video.id,
                row.setVideoId, new LibraryStore.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        if (!Boolean.TRUE.equals(result)) {
                            toast("The account did not remove "
                                    + "this video.");
                            return;
                        }
                        rows.remove(row);
                        adapter.notifyDataSetChanged();
                        toast("Removed from playlist.");
                    }

                    @Override
                    public void onError(String message) {
                        toast(message);
                    }
                });
    }

    private static String privacyName(String privacy) {
        if ("PUBLIC".equals(privacy)) {
            return "Public";
        }
        if ("UNLISTED".equals(privacy)) {
            return "Unlisted";
        }
        if ("PRIVATE".equals(privacy)) {
            return "Private";
        }
        return privacy;
    }

    /** Create on the account: name, then privacy, then the endpoint. */
    private void showCreateServerPlaylist() {
        if (!Auth.get(this).signedIn()) {
            toast("Sign in first.");
            return;
        }
        showNameDialog("New account playlist", "", "Next",
                new NameListener() {
                    @Override
                    public void onName(final String name) {
                        showOptions("Playlist privacy",
                                new String[]{"Private", "Unlisted",
                                        "Public", "Cancel"}, 3,
                                new OptionListener() {
                                    @Override
                                    public void onOption(int index) {
                                        String[] values = {"PRIVATE",
                                                "UNLISTED", "PUBLIC"};
                                        if (index >= values.length) {
                                            return;
                                        }
                                        toast("Creating playlist...");
                                        LibraryStore.createServerPlaylist(
                                                LibraryActivity.this, name,
                                                values[index], null,
                                                new LibraryStore
                                                        .Callback<String>() {
                                                    @Override
                                                    public void onResult(
                                                            String id) {
                                                        if (isFinishing()
                                                                || isDestroyed()) {
                                                            return;
                                                        }
                                                        toast("Playlist "
                                                                + "created.");
                                                        serverPlaylists =
                                                                null;
                                                        loadServerPlaylists();
                                                        rebuildRows();
                                                    }

                                                    @Override
                                                    public void onError(
                                                            String message) {
                                                        toast(message);
                                                    }
                                                });
                                    }
                                });
                    }
                });
    }

    private void showPrivacyOptions(final Playlist playlist) {
        showOptions("Privacy - " + playlist.name,
                new String[]{"Private", "Unlisted", "Public", "Cancel"},
                3, new OptionListener() {
                    @Override
                    public void onOption(int index) {
                        String[] values = {"PRIVATE", "UNLISTED", "PUBLIC"};
                        if (index >= values.length) {
                            return;
                        }
                        final String value = values[index];
                        LibraryStore.setServerPlaylistPrivacy(
                                LibraryActivity.this, playlist.id, value,
                                new LibraryStore.Callback<Boolean>() {
                                    @Override
                                    public void onResult(Boolean ok) {
                                        if (isFinishing()
                                                || isDestroyed()) {
                                            return;
                                        }
                                        playlist.privacy = value;
                                        rebuildRows();
                                        toast("Playlist is now "
                                                + privacyName(value)
                                                        .toLowerCase(
                                                                java.util
                                                                        .Locale
                                                                        .US)
                                                + ".");
                                    }

                                    @Override
                                    public void onError(String message) {
                                        toast(message);
                                    }
                                });
                    }
                });
    }

    private void loadServerPlaylists() {
        if (serverLoading) {
            return;
        }
        serverLoading = true;
        spinner.setVisibility(View.VISIBLE);
        LibraryStore.fetchServerPlaylists(this,
                new LibraryStore.Callback<List<Playlist>>() {
                    @Override
                    public void onResult(List<Playlist> playlists) {
                        if (isFinishing() || isDestroyed()) { return; }
                        serverLoading = false;
                        spinner.setVisibility(View.GONE);
                        serverPlaylists = playlists;
                        serverError = null;
                        if (detail == null && tab == TAB_PLAYLISTS) {
                            rebuildRows();
                        }
                    }

                    @Override
                    public void onError(String message) {
                        serverLoading = false;
                        spinner.setVisibility(View.GONE);
                        serverError = message;
                        Diagnostics.log("Library account playlists failed: "
                                + message);
                        if (detail == null && tab == TAB_PLAYLISTS) {
                            rebuildRows();
                        }
                    }
                });
    }

    private void openDownloads(boolean toastIfMissing) {
        try {
            Class<?> downloads = Class.forName(
                    "io.github.shivytyahoo.youglidetube.lite.DownloadsActivity");
            startActivity(new Intent(this, downloads));
        } catch (Exception e) {
            if (toastIfMissing) {
                toast("Downloads screen is not available yet.");
            }
        }
    }

    private void openDownload(io.github.shivytyahoo.youglidetube.lite
            .core.DownloadsStore.Entry entry) {
        if (entry == null || entry.uri.isEmpty() || !entry.exists) {
            toast("This download file was not found. "
                    + "Open the Downloads manager to check it.");
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(android.net.Uri.parse(entry.uri),
                    entry.mime.isEmpty() ? "video/*" : entry.mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) {
            openDownloads(true);
        }
    }

    private void playVideo(VideoItem item) {
        Intent intent = new Intent(this, WatchActivity.class);
        intent.putExtra(WatchActivity.EXTRA_ID, item.id);
        intent.putExtra(WatchActivity.EXTRA_TITLE, item.title);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL, item.channel);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_ID, item.channelId);
        intent.putExtra(WatchActivity.EXTRA_CHANNEL_AVATAR, item.channelAvatarUrl);
        startActivity(intent);
    }

    private void toast(String message) {
        Ui.safeToast(LibraryActivity.this, message, android.widget.Toast.LENGTH_SHORT);
    }

    // ---------------------------------------------------------------- dialogs

    private interface OptionListener {
        void onOption(int index);
    }

    private interface NameListener {
        void onName(String name);
    }

    private void showOptions(String title, final String[] labels,
                             final OptionListener listener) {
        showOptions(title, labels, 0, listener);
    }

    /**
     * Focusable option list. Destructive confirms pass the Cancel
     * index so one stray OK cannot delete anything.
     */
    private void showOptions(String title, final String[] labels,
                             int focusIndex,
                             final OptionListener listener) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        TextView titleView = Ui.text(this, title, 18, Ui.TEXT, true);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(titleView);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        Button first = null;
        Button focusButton = null;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button button = Ui.button(this, labels[i]);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, i == 0 ? 16 : 8), 0, 0);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    listener.onOption(index);
                }
            });
            box.addView(button, params);
            if (first == null) {
                first = button;
            }
            if (i == focusIndex) {
                focusButton = button;
            }
        }
        Ui.safeShow(LibraryActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        if (focusButton != null) {
            focusButton.requestFocus();
        } else if (first != null) {
            first.requestFocus();
        }
    }

    private void showNameDialog(String title, String initial, String confirmLabel,
                                final NameListener listener) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 18, Ui.TEXT, true));
        final EditText field = new EditText(this);
        field.setText(initial);
        field.setSelection(field.getText().length());
        field.setHint("Playlist name");
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setSingleLine(true);
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 480 : 300), ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 16));
        box.addView(field, fieldParams);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button save = Ui.button(this, confirmLabel);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String name = field.getText().toString().trim();
                if (name.isEmpty()) {
                    toast("Give the playlist a name.");
                    return;
                }
                Ui.safeDismiss(dialog);
                listener.onName(name);
            }
        });
        buttons.addView(save);
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        buttons.addView(cancel, cancelParams);
        box.addView(buttons);
        Ui.safeShow(LibraryActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        field.requestFocus();
    }

    // ------------------------------------------------------------------- rows

    private Row headerRow(String label) {
        Row row = new Row();
        row.kind = ROW_HEADER;
        row.label = label;
        return row;
    }

    private Row noteRow(String label) {
        Row row = new Row();
        row.kind = ROW_NOTE;
        row.label = label;
        return row;
    }

    private Row actionRow(int action, String label) {
        Row row = new Row();
        row.kind = ROW_ACTION;
        row.action = action;
        row.label = label;
        return row;
    }

    private Row playlistRow(Playlist playlist) {
        Row row = new Row();
        row.kind = ROW_PLAYLIST;
        row.playlist = playlist;
        row.label = playlist.name;
        String count = playlist.videoCount >= 0
                ? countLabel(playlist.videoCount) : "Playlist";
        row.sublabel = count + (playlist.server
                ? " - Your account"
                        + (playlist.privacy == null
                                || playlist.privacy.isEmpty() ? ""
                                : " - " + privacyName(playlist.privacy))
                : " - On this device");
        return row;
    }

    private Row videoRow(VideoItem video, String setVideoId) {
        Row row = new Row();
        row.kind = ROW_VIDEO;
        row.video = video;
        row.setVideoId = setVideoId;
        row.label = video.title;
        StringBuilder sub = new StringBuilder();
        if (video.durationMs > 0 && video.positionMs > 0) {
            int percent = (int) Math.min(100,
                    video.positionMs * 100 / video.durationMs);
            sub.append("Watched ").append(percent).append("%");
        }
        if (!video.channel.isEmpty()) {
            if (sub.length() > 0) {
                sub.append(" - ");
            }
            sub.append(video.channel);
        }
        if (!video.meta.isEmpty()) {
            if (sub.length() > 0) {
                sub.append(" - ");
            }
            sub.append(video.meta);
        }
        row.sublabel = sub.toString();
        return row;
    }

    private final class RowAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Row getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int position) {
            int kind = rows.get(position).kind;
            return kind == ROW_PLAYLIST || kind == ROW_VIDEO
                    || kind == ROW_ACTION || kind == ROW_DOWNLOAD;
        }

        private final class Holder {
            FrameLayout thumbFrame;
            ImageView thumb;
            TextView duration;
            TextView title;
            TextView sub;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Holder holder;
            if (convertView == null) {
                convertView = buildRow();
                holder = (Holder) convertView.getTag();
            } else {
                holder = (Holder) convertView.getTag();
            }
            Row row = rows.get(position);
            bind(holder, row);
            return convertView;
        }

        private void bind(Holder holder, Row row) {
            boolean media = row.kind == ROW_PLAYLIST || row.kind == ROW_VIDEO
                    || row.kind == ROW_DOWNLOAD;
            holder.thumbFrame.setVisibility(media ? View.VISIBLE : View.GONE);
            holder.title.setText(row.label);
            holder.sub.setText(row.sublabel);
            holder.sub.setVisibility(row.sublabel.isEmpty()
                    ? View.GONE : View.VISIBLE);
            if (row.kind == ROW_HEADER) {
                holder.title.setTextColor(Settings.accentColor(LibraryActivity.this));
                holder.title.setTextSize(15);
            } else if (row.kind == ROW_NOTE) {
                holder.title.setTextColor(Ui.TEXT_SECONDARY);
                holder.title.setTextSize(14);
            } else if (row.kind == ROW_ACTION) {
                holder.title.setTextColor(Settings.accentColor(LibraryActivity.this));
                holder.title.setTextSize(tv ? 17 : 16);
            } else {
                holder.title.setTextColor(Ui.TEXT);
                holder.title.setTextSize(tv ? 17 : 15);
            }
            holder.duration.setVisibility(View.GONE);
            if (row.kind == ROW_VIDEO && row.video != null) {
                ThumbLoader.get(LibraryActivity.this).load(holder.thumb,
                        row.video.thumbUrl(), Ui.dp(LibraryActivity.this, 320));
                if (!row.video.duration.isEmpty()) {
                    holder.duration.setText(row.video.duration);
                    holder.duration.setVisibility(View.VISIBLE);
                }
            } else if (row.kind == ROW_PLAYLIST && row.playlist != null) {
                String thumb = row.playlist.thumbnailUrl;
                if ((thumb == null || thumb.isEmpty())
                        && !row.playlist.videos.isEmpty()) {
                    thumb = row.playlist.videos.get(0).thumbUrl();
                }
                if (thumb != null && !thumb.isEmpty()) {
                    ThumbLoader.get(LibraryActivity.this).load(holder.thumb,
                            thumb, Ui.dp(LibraryActivity.this, 320));
                } else {
                    holder.thumb.setTag(null);
                    holder.thumb.setImageBitmap(null);
                }
                int count = row.playlist.videoCount >= 0
                        ? row.playlist.videoCount : row.playlist.videos.size();
                if (count > 0) {
                    holder.duration.setText(count + " videos");
                    holder.duration.setVisibility(View.VISIBLE);
                }
            } else if (row.kind == ROW_DOWNLOAD && row.download != null
                    && row.download.videoId.length() == 11) {
                ThumbLoader.get(LibraryActivity.this).load(holder.thumb,
                        "https://i.ytimg.com/vi/" + row.download.videoId
                                + "/hqdefault.jpg",
                        Ui.dp(LibraryActivity.this, 320));
            } else if (media) {
                holder.thumb.setTag(null);
                holder.thumb.setImageBitmap(null);
            }
        }

        private View buildRow() {
            LinearLayout rowView = new LinearLayout(LibraryActivity.this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            rowView.setGravity(Gravity.CENTER_VERTICAL);
            int pad = Ui.dp(LibraryActivity.this, 8);
            rowView.setPadding(pad, pad, pad, pad);
            rowView.setLayoutParams(new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            FrameLayout thumbFrame = new FrameLayout(LibraryActivity.this);
            thumbFrame.setBackground(Ui.rounded(LibraryActivity.this, Ui.SURFACE, 8));
            ImageView thumb = new ImageView(LibraryActivity.this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbFrame.addView(thumb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            TextView duration = Ui.text(LibraryActivity.this, "", 11, Ui.TEXT, true);
            duration.setBackground(Ui.rounded(LibraryActivity.this, 0xCC000000, 4));
            int dPad = Ui.dp(LibraryActivity.this, 4);
            duration.setPadding(dPad * 2, dPad / 2, dPad * 2, dPad / 2);
            FrameLayout.LayoutParams durationParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            durationParams.gravity = Gravity.BOTTOM | Gravity.END;
            durationParams.setMargins(0, 0, Ui.dp(LibraryActivity.this, 4),
                    Ui.dp(LibraryActivity.this, 4));
            thumbFrame.addView(duration, durationParams);
            int thumbWidth = Ui.dp(LibraryActivity.this, tv ? 192 : 144);
            LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(
                    thumbWidth, thumbWidth * 9 / 16);
            thumbParams.setMargins(0, 0, Ui.dp(LibraryActivity.this, 14), 0);
            rowView.addView(thumbFrame, thumbParams);

            LinearLayout texts = new LinearLayout(LibraryActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = Ui.text(LibraryActivity.this, "", tv ? 17 : 15,
                    Ui.TEXT, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);
            TextView sub = Ui.text(LibraryActivity.this, "", 13,
                    Ui.TEXT_SECONDARY, false);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            subParams.setMargins(0, Ui.dp(LibraryActivity.this, 4), 0, 0);
            texts.addView(sub, subParams);
            rowView.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Holder holder = new Holder();
            holder.thumbFrame = thumbFrame;
            holder.thumb = thumb;
            holder.duration = duration;
            holder.title = title;
            holder.sub = sub;
            rowView.setTag(holder);
            return rowView;
        }
    }
}
