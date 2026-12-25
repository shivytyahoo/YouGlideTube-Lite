package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Local media: device videos and music from MediaStore, played in the
 * same simple fullscreen ExoPlayer as offline downloads, with a queue
 * (previous/next, auto-advance) over the current list. Rescan re-queries
 * MediaStore; nothing is cached between visits, so the list is always
 * what the device actually has.
 *
 * Permissions: READ_MEDIA_VIDEO / READ_MEDIA_AUDIO on Android 13+,
 * READ_EXTERNAL_STORAGE before that (manifest hooks in
 * HOOKS-downloads.md). Scoped storage means only media the system has
 * indexed is visible - other apps' private files never appear, and the
 * empty state says so instead of pretending the device is empty.
 *
 * Background audio through PlaybackService is a hook (that service is
 * owned elsewhere); video keeps playing in PiP when leaving the app.
 */
public final class LocalMediaActivity extends Activity {

    private static final int REQUEST_PERMISSION = 61;
    private static final int CAP = 1000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean tv;
    private boolean showMusic;
    private LinearLayout listBox;
    private TextView summaryView;
    private Button videosButton;
    private Button musicButton;
    private EditText filterView;
    private final List<LocalItem> items = new ArrayList<LocalItem>();
    private final List<LocalItem> visible = new ArrayList<LocalItem>();

    private FrameLayout playerBox;
    private SurfaceView surfaceView;
    private LinearLayout playerControls;
    private TextView playerTitleView;
    private TextView playerTimeView;
    private SeekBar seekBar;
    private Button playPauseButton;
    private ExoPlayer player;
    private int playingIndex = -1;
    private boolean seeking;
    private TextView playerErrorView;
    private int videoWidth;
    private int videoHeight;
    private int renderCap = 100;
    private boolean firstRenderDone;
    private boolean permissionDeniedOnce;
    private int scanGeneration;

    private final Runnable filterRender = new Runnable() {
        @Override
        public void run() {
            renderList(false);
        }
    };

    private final Runnable playerPoll = new Runnable() {
        @Override
        public void run() {
            updatePlayerUi();
            handler.postDelayed(this, 500);
        }
    };

    private static final class LocalItem {
        String uri = "";
        String title = "";
        String detail = "";   // folder for video, artist for music
        String mime = "";
        long durationMs;
        long sizeBytes;
        boolean music;

        String metaLine() {
            StringBuilder sb = new StringBuilder();
            if (durationMs > 0) {
                sb.append(Ui.formatTime(durationMs));
            }
            if (!detail.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append(detail);
            }
            if (sizeBytes > 0) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append(Downloader.formatBytes(sizeBytes));
            }
            return sb.toString();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        tv = Ui.isTv(this);
        setContentView(buildLayout());
        if (hasPermission()) {
            rescan();
        } else {
            showPermissionState();
            requestPermission();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (player != null && playerBox.getVisibility() == View.VISIBLE) {
            handler.post(playerPoll);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(playerPoll);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        super.onDestroy();
    }

    // ------------------------------------------------------------- permission

    /** Permission for one tab only: videos and music are separate. */
    private String[] neededPermissions(boolean music) {
        if (Build.VERSION.SDK_INT >= 33) {
            return new String[]{music
                    ? "android.permission.READ_MEDIA_AUDIO"
                    : "android.permission.READ_MEDIA_VIDEO"};
        }
        return new String[]{"android.permission.READ_EXTERNAL_STORAGE"};
    }

    private boolean hasPermission() {
        return hasPermission(showMusic);
    }

    private boolean hasPermission(boolean music) {
        for (String permission : neededPermissions(music)) {
            if (checkSelfPermission(permission)
                    == PackageManager.PERMISSION_GRANTED) {
                return true;
            }
        }
        // Android 14 partial access: user-selected videos only.
        return !music && Build.VERSION.SDK_INT >= 34
                && checkSelfPermission(
                        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                        == PackageManager.PERMISSION_GRANTED;
    }

    private boolean partialAccess() {
        return !showMusic && Build.VERSION.SDK_INT >= 34
                && checkSelfPermission(
                        "android.permission.READ_MEDIA_VIDEO")
                        != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(
                        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                        == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPermission() {
        requestPermissions(neededPermissions(showMusic), REQUEST_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions,
                grantResults);
        if (requestCode != REQUEST_PERMISSION) {
            return;
        }
        if (hasPermission()) {
            permissionDeniedOnce = false;
            rescan();
        } else {
            permissionDeniedOnce = true;
            showPermissionState();
        }
    }

    private void showPermissionState() {
        summaryView.setText("Permission needed to list "
                + (showMusic ? "music." : "videos."));
        listBox.removeAllViews();
        TextView message = Ui.text(this,
                "YouGlideTube Lite needs "
                        + (showMusic ? "music" : "video")
                        + " permission to show "
                        + (showMusic ? "music" : "videos")
                        + " stored on this device. Nothing leaves "
                        + "the device.", 15, Ui.TEXT_SECONDARY, false);
        listBox.addView(message);
        Button grant = Ui.button(this, "Allow access");
        LinearLayout.LayoutParams params = wrap();
        params.setMargins(0, Ui.dp(this, 14), 0, 0);
        grant.setLayoutParams(params);
        grant.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestPermission();
            }
        });
        listBox.addView(grant);
        boolean permanent = permissionDeniedOnce
                && !shouldShowRequestPermissionRationale(
                        neededPermissions(showMusic)[0]);
        if (permanent) {
            Button settings = Ui.button(this, "Open app settings");
            LinearLayout.LayoutParams settingsParams = wrap();
            settingsParams.setMargins(0, Ui.dp(this, 10), 0, 0);
            settings.setLayoutParams(settingsParams);
            settings.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        startActivity(new android.content.Intent(
                                android.provider.Settings
                                        .ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception ignored) {
                    }
                }
            });
            listBox.addView(settings);
        }
        if (tv) {
            grant.requestFocus();
        }
    }

    // ---------------------------------------------------------------- layout

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, tv ? 36 : 16);
        column.setPadding(pad, Ui.dp(this, tv ? 28 : 16), pad, pad);
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, "Local media", tv ? 28 : 22,
                Ui.TEXT, true);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button rescan = Ui.buttonWithIcon(this, "Rescan", IconButton.SEARCH);
        rescan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (hasPermission()) {
                    rescan();
                } else {
                    requestPermission();
                }
            }
        });
        header.addView(rescan);
        column.addView(header);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabsParams = wrap();
        tabsParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        tabs.setLayoutParams(tabsParams);
        videosButton = Ui.buttonWithIcon(this, "Videos", IconButton.PLAY);
        videosButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setTab(false);
            }
        });
        tabs.addView(videosButton);
        musicButton = Ui.buttonWithIcon(this, "Music", IconButton.MUSIC);
        musicButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setTab(true);
            }
        });
        addSpaced(tabs, musicButton);
        column.addView(tabs);

        filterView = new EditText(this);
        filterView.setHint("Filter by name");
        filterView.setTextColor(Ui.TEXT);
        filterView.setHintTextColor(Ui.TEXT_SECONDARY);
        filterView.setSingleLine(true);
        filterView.setBackground(Ui.focusableBackground(this, Ui.SURFACE, 8));
        int filterPad = Ui.dp(this, 12);
        filterView.setPadding(filterPad, filterPad, filterPad, filterPad);
        LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        filterParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        filterView.setLayoutParams(filterParams);
        filterView.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start,
                                          int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start,
                                      int before, int count) {
                // Debounced, and renderList(false) never steals focus
                // from the filter field while typing.
                handler.removeCallbacks(filterRender);
                handler.postDelayed(filterRender, 300);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        column.addView(filterView);

        summaryView = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams summaryParams = wrap();
        summaryParams.setMargins(0, Ui.dp(this, 2), 0, Ui.dp(this, 12));
        column.addView(summaryView, summaryParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        playerBox = buildPlayerBox();
        playerBox.setVisibility(View.GONE);
        root.addView(playerBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        Ui.applySystemBarInsets(column);
        updateTabStyles();
        return root;
    }

    private void setTab(boolean music) {
        if (showMusic == music) {
            return;
        }
        showMusic = music;
        renderCap = 100;
        updateTabStyles();
        if (hasPermission()) {
            rescan();
        } else {
            showPermissionState();
            requestPermission();
        }
    }

    private void updateTabStyles() {
        videosButton.setBackground(Ui.railBackground(this, !showMusic));
        musicButton.setBackground(Ui.railBackground(this, showMusic));
    }

    // ------------------------------------------------------------------ scan

    private void rescan() {
        summaryView.setText(showMusic ? "Scanning music..."
                : "Scanning videos...");
        final boolean music = showMusic;
        final int generation = ++scanGeneration;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<LocalItem> found = scan(music);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (music != showMusic
                                || generation != scanGeneration
                                || isFinishing() || isDestroyed()) {
                            return; // tab changed / superseded mid-scan
                        }
                        items.clear();
                        items.addAll(found);
                        renderList(true);
                    }
                });
            }
        }, "lite-local-scan").start();
    }

    private List<LocalItem> scan(boolean music) {
        List<LocalItem> out = new ArrayList<LocalItem>();
        Uri collection = music
                ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] projection = music
                ? new String[]{MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE}
                : new String[]{MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.MIME_TYPE};
        String sort = (music ? MediaStore.Audio.Media.DATE_MODIFIED
                : MediaStore.Video.Media.DATE_MODIFIED) + " DESC";
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(collection, projection,
                    music ? MediaStore.Audio.Media.IS_MUSIC + " != 0" : null,
                    null, sort);
            if (cursor == null) {
                return out;
            }
            while (cursor.moveToNext() && out.size() < CAP) {
                LocalItem item = new LocalItem();
                item.uri = ContentUris.withAppendedId(collection,
                        cursor.getLong(0)).toString();
                item.title = cursor.getString(1);
                if (item.title == null || item.title.isEmpty()) {
                    item.title = "Untitled";
                }
                item.detail = cursor.getString(2) == null
                        ? "" : cursor.getString(2);
                if ("<unknown>".equals(item.detail)) {
                    item.detail = "";
                }
                item.durationMs = cursor.isNull(3) ? 0 : cursor.getLong(3);
                item.sizeBytes = cursor.isNull(4) ? 0 : cursor.getLong(4);
                item.mime = cursor.getString(5) == null
                        ? "" : cursor.getString(5);
                item.music = music;
                out.add(item);
            }
        } catch (Exception e) {
            Diagnostics.log("Local media scan failed: " + e.getMessage());
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return out;
    }

    private void renderList(boolean mayFocus) {
        String filter = filterView.getText().toString().trim()
                .toLowerCase(Locale.US);
        visible.clear();
        for (LocalItem item : items) {
            if (filter.isEmpty()
                    || item.title.toLowerCase(Locale.US).contains(filter)
                    || item.detail.toLowerCase(Locale.US).contains(filter)) {
                visible.add(item);
            }
        }
        Object focusTag = null;
        View focusedBefore = getCurrentFocus();
        if (tv && focusedBefore != null
                && isDescendant(focusedBefore, listBox)) {
            focusTag = focusedBefore.getTag();
        }
        listBox.removeAllViews();
        if (visible.isEmpty()) {
            summaryView.setText(items.isEmpty()
                    ? "No " + (showMusic ? "music" : "videos")
                    + " found on this device. Only media the system has "
                    + "indexed can be listed."
                    : "Nothing matches the filter.");
            return;
        }
        summaryView.setText(visible.size()
                + (visible.size() == 1 ? " file" : " files")
                + (items.size() >= CAP ? " (first " + CAP + " scanned)" : "")
                + (partialAccess()
                        ? "  -  limited access: only selected videos. "
                                + "Tap Rescan to allow more."
                        : ""));
        Button firstPlay = null;
        for (int i = 0; i < visible.size() && i < renderCap; i++) {
            final int index = i;
            LocalItem item = visible.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.rounded(this, Ui.SURFACE, 10));
            int pad = Ui.dp(this, 14);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.setMargins(0, 0, 0, Ui.dp(this, 10));
            row.setLayoutParams(rowParams);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = Ui.text(this, item.title, tv ? 18 : 16,
                    Ui.TEXT, true);
            title.setMaxLines(2);
            texts.addView(title);
            TextView meta = Ui.text(this, item.metaLine(), 13,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams metaParams = wrap();
            metaParams.setMargins(0, Ui.dp(this, 4), 0, 0);
            texts.addView(meta, metaParams);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button play = Ui.buttonWithIcon(this, "Play", IconButton.PLAY);
            play.setTag(item.uri + ":play");
            play.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    playAt(index);
                }
            });
            LinearLayout.LayoutParams playParams = wrap();
            playParams.setMargins(Ui.dp(this, 12), 0, 0, 0);
            row.addView(play, playParams);
            if (firstPlay == null) {
                firstPlay = play;
            }
            listBox.addView(row);
        }
        if (visible.size() > renderCap) {
            Button more = Ui.button(this, "Show more ("
                    + (visible.size() - renderCap) + " more)");
            more.setTag("show-more");
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    renderCap += 100;
                    renderList(false);
                }
            });
            listBox.addView(more);
        }
        if (tv && playerBox.getVisibility() != View.VISIBLE
                && !filterView.hasFocus()) {
            if (mayFocus && !firstRenderDone && firstPlay != null) {
                firstPlay.requestFocus();
            } else if (focusTag != null) {
                // Rebuild deleted the focused button: refocus its
                // twin, or the first Play when it is gone.
                View twin = listBox.findViewWithTag(focusTag);
                if (twin != null) {
                    twin.requestFocus();
                } else if (firstPlay != null) {
                    firstPlay.requestFocus();
                }
            }
        }
        if (!visible.isEmpty()) {
            firstRenderDone = true;
        }
    }

    // ---------------------------------------------------------------- player

    private FrameLayout buildPlayerBox() {
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(Color.BLACK);
        surfaceView = new SurfaceView(this);
        FrameLayout.LayoutParams surfaceParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        surfaceParams.gravity = Gravity.CENTER;
        box.addView(surfaceView, surfaceParams);
        box.setFocusable(false);
        box.setFocusableInTouchMode(false);
        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playerControls.setVisibility(
                        playerControls.getVisibility() == View.VISIBLE
                                ? View.GONE : View.VISIBLE);
            }
        });

        playerControls = new LinearLayout(this);
        playerControls.setOrientation(LinearLayout.VERTICAL);
        playerControls.setBackgroundColor(0xCC000000);
        int pad = Ui.dp(this, 16);
        playerControls.setPadding(pad, pad, pad, pad);
        box.addView(playerControls, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        playerTitleView = Ui.text(this, "", 16, Ui.TEXT, true);
        playerTitleView.setMaxLines(1);
        playerControls.addView(playerTitleView);
        playerErrorView = Ui.text(this, "", 14, 0xFFFF8080, false);
        playerErrorView.setVisibility(View.GONE);
        playerControls.addView(playerErrorView);

        seekBar = new SeekBar(this);
        Ui.styleSeekBar(this, seekBar);
        seekBar.setMax(1000);
        seekBar.setFocusable(true);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress,
                                          boolean fromUser) {
                if (fromUser && player != null && player.getDuration() > 0) {
                    playerTimeView.setText(Ui.formatTime(
                            player.getDuration() * progress / 1000)
                            + " / " + Ui.formatTime(player.getDuration()));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (player != null && player.getDuration() > 0) {
                    player.seekTo(player.getDuration()
                            * bar.getProgress() / 1000);
                }
            }
        });
        seekBar.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                        || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (event.getAction() == KeyEvent.ACTION_UP
                            && player != null
                            && player.getDuration() > 0) {
                        seeking = false;
                        player.seekTo(player.getDuration()
                                * seekBar.getProgress() / 1000);
                    } else if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        seeking = true;
                    }
                }
                return false;
            }
        });
        playerControls.addView(seekBar);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Button back = Ui.buttonWithIcon(this, "Back", IconButton.BACK);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePlayer();
            }
        });
        row.addView(back);
        Button previous = Ui.buttonWithIcon(this, "Previous", IconButton.PREVIOUS);
        previous.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playAt(playingIndex - 1);
            }
        });
        addSpaced(row, previous);
        playPauseButton = Ui.button(this, "Pause");
        playPauseButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
            }
        });
        addSpaced(row, playPauseButton);
        Button next = Ui.buttonWithIcon(this, "Next", IconButton.NEXT);
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playAt(playingIndex + 1);
            }
        });
        addSpaced(row, next);
        playerTimeView = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams timeParams = wrap();
        timeParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
        row.addView(playerTimeView, timeParams);
        playerControls.addView(row);
        return box;
    }

    private void playAt(int index) {
        if (index < 0 || index >= visible.size()) {
            return;
        }
        playingIndex = index;
        LocalItem item = visible.get(index);
        if (player == null) {
            player = new ExoPlayer.Builder(this).build();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(), true);
            player.setVideoSurfaceView(surfaceView);
            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_ENDED) {
                        // Queue: roll into the next file, else stop.
                        if (playingIndex + 1 < visible.size()) {
                            playAt(playingIndex + 1);
                        } else {
                            playPauseButton.setText("Play");
                        }
                    }
                }

                @Override
                public void onVideoSizeChanged(VideoSize size) {
                    videoWidth = size.width;
                    videoHeight = size.height;
                    fitSurface();
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    playerErrorView.setText("Could not play this file: "
                            + error.getMessage()
                            + "  Press Play to retry, or Next to skip.");
                    playerErrorView.setVisibility(View.VISIBLE);
                    playerControls.setVisibility(View.VISIBLE);
                    playPauseButton.setText("Play");
                    playPauseButton.requestFocus();
                }
            });
        }
        videoWidth = 0;
        videoHeight = 0;
        playerErrorView.setVisibility(View.GONE);
        player.setMediaItem(MediaItem.fromUri(Uri.parse(item.uri)));
        player.prepare();
        player.play();
        playerTitleView.setText(item.title);
        playPauseButton.setText("Pause");
        playerControls.setVisibility(View.VISIBLE);
        playerBox.setVisibility(View.VISIBLE);
        fitSurface();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        handler.removeCallbacks(playerPoll);
        handler.post(playerPoll);
        playPauseButton.requestFocus();
    }

    private void fitSurface() {
        if (surfaceView == null || playerBox == null) {
            return;
        }
        int boxW = playerBox.getWidth();
        int boxH = playerBox.getHeight();
        if (boxW <= 0 || boxH <= 0) {
            playerBox.post(new Runnable() {
                @Override
                public void run() {
                    fitSurface();
                }
            });
            return;
        }
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) surfaceView.getLayoutParams();
        boolean music = playingIndex >= 0 && playingIndex < visible.size()
                && visible.get(playingIndex).music;
        if (videoWidth <= 0 || videoHeight <= 0 || music) {
            params.width = boxW;
            params.height = boxH;
        } else {
            float videoAspect = (float) videoWidth / videoHeight;
            float boxAspect = (float) boxW / boxH;
            if (videoAspect > boxAspect) {
                params.width = boxW;
                params.height = Math.max(1, (int) (boxW / videoAspect));
            } else {
                params.height = boxH;
                params.width = Math.max(1, (int) (boxH * videoAspect));
            }
        }
        params.gravity = Gravity.CENTER;
        surfaceView.setLayoutParams(params);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        fitSurface();
    }

    private void closePlayer() {
        releasePlayer();
        playingIndex = -1;
        playerBox.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (tv) {
            listBox.post(new Runnable() {
                @Override
                public void run() {
                    View first = Ui.firstFocusable(listBox);
                    if (first == null) {
                        first = Ui.firstFocusable(
                                findViewById(android.R.id.content));
                    }
                    if (first != null) {
                        first.requestFocus();
                    }
                }
            });
        }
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

    private void releasePlayer() {
        handler.removeCallbacks(playerPoll);
        if (player != null) {
            player.clearVideoSurfaceView(surfaceView);
            player.release();
            player = null;
        }
    }

    private void togglePlayPause() {
        if (player == null) {
            return;
        }
        if (player.isPlaying()) {
            player.pause();
            playPauseButton.setText("Play");
        } else {
            if (player.getPlayerError() != null) {
                playerErrorView.setVisibility(View.GONE);
                player.prepare();
            }
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekTo(0);
            }
            player.play();
            playPauseButton.setText("Pause");
        }
    }

    private void seekBy(long deltaMs) {
        if (player == null) {
            return;
        }
        long target = player.getCurrentPosition() + deltaMs;
        long duration = player.getDuration();
        if (duration > 0) {
            target = Math.min(target, duration);
        }
        player.seekTo(Math.max(0, target));
    }

    private void updatePlayerUi() {
        if (player == null || seeking) {
            return;
        }
        long duration = player.getDuration();
        long position = player.getCurrentPosition();
        if (duration > 0) {
            seekBar.setProgress((int) (position * 1000 / duration));
            playerTimeView.setText(Ui.formatTime(position)
                    + " / " + Ui.formatTime(duration));
        }
        playPauseButton.setText(player.isPlaying() ? "Pause" : "Play");
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (playerBox.getVisibility() == View.VISIBLE
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_BACK:
                    closePlayer();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN: {
                    // Player owns the remote while open: Left/Right
                    // walk the button row (Previous/Next/Back were
                    // unreachable when every press seeked), seek
                    // only from the seek bar / hidden controls, and
                    // focus never escapes to the list behind.
                    View focused = getCurrentFocus();
                    int code = event.getKeyCode();
                    if (!isDescendant(focused, playerBox)) {
                        playPauseButton.requestFocus();
                        return true;
                    }
                    boolean horizontal = code
                            == KeyEvent.KEYCODE_DPAD_LEFT
                            || code == KeyEvent.KEYCODE_DPAD_RIGHT;
                    if (horizontal && (focused == seekBar
                            || playerControls.getVisibility()
                                    != View.VISIBLE)) {
                        if (focused != seekBar) {
                            seekBy(code == KeyEvent.KEYCODE_DPAD_LEFT
                                    ? -10000 : 10000);
                            return true;
                        }
                        break;
                    }
                    int direction = code == KeyEvent.KEYCODE_DPAD_LEFT
                            ? View.FOCUS_LEFT
                            : code == KeyEvent.KEYCODE_DPAD_RIGHT
                            ? View.FOCUS_RIGHT
                            : code == KeyEvent.KEYCODE_DPAD_UP
                            ? View.FOCUS_UP : View.FOCUS_DOWN;
                    View next = playerBox.focusSearch(focused, direction);
                    if (next == null || next == focused
                            || !isDescendant(next, playerBox)) {
                        return true;
                    }
                    next.requestFocus();
                    return true;
                }
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_SPACE:
                    togglePlayPause();
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    View focused = getCurrentFocus();
                    if (focused == null || focused == seekBar
                            || playerControls.getVisibility()
                                    != View.VISIBLE) {
                        togglePlayPause();
                        return true;
                    }
                    break;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    playAt(playingIndex + 1);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    playAt(playingIndex - 1);
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        boolean video = playingIndex >= 0 && playingIndex < visible.size()
                && !visible.get(playingIndex).music;
        if (Build.VERSION.SDK_INT >= 26 && player != null
                && player.isPlaying() && video && !tv) {
            try {
                int w = videoWidth > 0 ? videoWidth : 16;
                int h = videoHeight > 0 ? videoHeight : 9;
                float aspect = (float) w / h;
                if (aspect > 2.39f) {
                    w = 239;
                    h = 100;
                } else if (aspect < 0.42f) {
                    w = 42;
                    h = 100;
                }
                enterPictureInPictureMode(new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(w, h)).build());
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip,
                                              Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        playerControls.setVisibility(inPip ? View.GONE : View.VISIBLE);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addSpaced(LinearLayout parent, View child) {
        LinearLayout.LayoutParams params = wrap();
        params.setMargins(Ui.dp(this, 10), 0, 0, 0);
        parent.addView(child, params);
    }
}
