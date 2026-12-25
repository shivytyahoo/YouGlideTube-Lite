package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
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
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.Downloader;
import io.github.shivytyahoo.youglidetube.lite.core.DownloadsStore;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Downloads manager: every completed file (registry + folder scan),
 * the running download/clip with pause/resume/cancel, and offline
 * playback in a simple fullscreen ExoPlayer. Play, Share and Delete
 * are real buttons per row so D-pad focus walks them naturally on TV;
 * the player takes OK = play/pause, Left/Right = seek 10 s, Back =
 * close player first, then leave.
 *
 * The running-job card polls Downloader/DownloadsStore statics instead
 * of setListener, so it never steals the watch screen's listener.
 * Background audio through PlaybackService is a hook (that service is
 * owned elsewhere); PiP keeps video playing when leaving the app.
 */
public final class DownloadsActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean tv;
    private LinearLayout listBox;
    private TextView summaryView;
    private LinearLayout jobCard;
    private TextView jobStatusView;
    private TextView jobPercentView;
    private ProgressBar jobBar;
    private Button jobPauseButton;
    private Button jobCancelButton;
    private final List<DownloadsStore.Entry> entries =
            new ArrayList<DownloadsStore.Entry>();

    // Offline player overlay.
    private FrameLayout playerBox;
    private SurfaceView surfaceView;
    private LinearLayout playerControls;
    private TextView playerTitleView;
    private TextView playerTimeView;
    private SeekBar seekBar;
    private Button playPauseButton;
    private ExoPlayer player;
    private DownloadsStore.Entry playing;
    private boolean seeking;
    private TextView playerErrorView;
    private Button speedButton;
    private int videoWidth;
    private int videoHeight;
    private long resumeSeekMs;
    private float playbackSpeed = 1f;
    private int renderCap = 100;
    private boolean firstRenderDone;
    private int refreshGeneration;
    private boolean wasJobRunning;

    private final Downloader.Listener downloadListener =
            new Downloader.Listener() {
                @Override
                public void onProgress(int percent, String status) {
                }

                @Override
                public void onDone(boolean success, String message) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                refresh();
                            }
                        }
                    });
                }
            };

    private final DownloadsStore.ClipListener clipListener =
            new DownloadsStore.ClipListener() {
                @Override
                public void onProgress(int percent, String status) {
                }

                @Override
                public void onDone(boolean success, String message,
                                   long actualStartMs, long actualEndMs) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                refresh();
                            }
                        }
                    });
                }
            };

    private final Runnable jobPoll = new Runnable() {
        @Override
        public void run() {
            refreshJobCard();
            handler.postDelayed(this, 500);
        }
    };

    private final Runnable playerPoll = new Runnable() {
        @Override
        public void run() {
            updatePlayerUi();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        tv = Ui.isTv(this);
        playbackSpeed = getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getFloat("offline_speed", 1f);
        setContentView(buildLayout());
        Downloader.addListener(downloadListener);
        DownloadsStore.addClipListener(clipListener);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(jobPoll);
        if (player != null && playerBox.getVisibility() == View.VISIBLE) {
            handler.post(playerPoll);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(jobPoll);
        handler.removeCallbacks(playerPoll);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        Downloader.removeListener(downloadListener);
        DownloadsStore.removeClipListener(clipListener);
        savePosition();
        releasePlayer();
        super.onDestroy();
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
        TextView title = Ui.text(this, "Downloads", tv ? 28 : 22, Ui.TEXT, true);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refresh = Ui.buttonWithIcon(this, "Refresh", IconButton.LOOP);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refresh();
            }
        });
        header.addView(refresh);
        column.addView(header);

        summaryView = Ui.text(this, "Scanning...", 14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams summaryParams = wrap();
        summaryParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 12));
        column.addView(summaryView, summaryParams);

        jobCard = buildJobCard();
        jobCard.setVisibility(View.GONE);
        column.addView(jobCard);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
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
        return root;
    }

    private LinearLayout buildJobCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.rounded(this, Ui.SURFACE, 10));
        int pad = Ui.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, 0, Ui.dp(this, 14));
        card.setLayoutParams(cardParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        jobPercentView = Ui.text(this, "0%", 26, Ui.TEXT, true);
        row.addView(jobPercentView);
        jobStatusView = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
        row.addView(jobStatusView, statusParams);
        card.addView(row);

        jobBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        jobBar.setMax(100);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        barParams.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 12));
        card.addView(jobBar, barParams);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        jobPauseButton = Ui.button(this, "Pause");
        jobPauseButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DownloadsStore.isClipRunning()) {
                    if (DownloadsStore.isClipPaused()) {
                        DownloadsStore.resumeClip();
                    } else {
                        DownloadsStore.pauseClip();
                    }
                } else if (Downloader.isPaused()) {
                    Downloader.resume();
                } else {
                    Downloader.pause();
                }
                refreshJobCard();
            }
        });
        buttons.addView(jobPauseButton);
        jobCancelButton = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(Ui.dp(this, 10), 0, 0, 0);
        jobCancelButton.setLayoutParams(cancelParams);
        jobCancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (DownloadsStore.isClipRunning()) {
                    DownloadsStore.cancelClip();
                } else {
                    Downloader.cancel();
                }
                refreshJobCard();
            }
        });
        buttons.addView(jobCancelButton);
        card.addView(buttons);
        return card;
    }

    // ------------------------------------------------------------------ list

    private void refresh() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        final int generation = ++refreshGeneration;
        summaryView.setText("Scanning...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<DownloadsStore.Entry> found =
                        DownloadsStore.list(DownloadsActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != refreshGeneration
                                || isFinishing() || isDestroyed()) {
                            return; // a newer refresh superseded this one
                        }
                        entries.clear();
                        entries.addAll(found);
                        renderList();
                    }
                });
            }
        }, "lite-downloads-scan").start();
    }

    private void renderList() {
        // Rebuilds (job finish, delete, Show more) used to delete
        // the focused button with no restore: OK/Menu dead until
        // an arrow happened to land somewhere. Remember the
        // focused button by tag and refocus its twin.
        Object focusTag = null;
        View focusedBefore = getCurrentFocus();
        if (tv && focusedBefore != null
                && isDescendant(focusedBefore, listBox)) {
            focusTag = focusedBefore.getTag();
        }
        listBox.removeAllViews();
        long total = DownloadsStore.totalBytes(entries);
        summaryView.setText(entries.isEmpty()
                ? "No downloads yet. Downloaded videos land in your chosen "
                + "folder, or Downloads/YouGlideTubeLite."
                : entries.size() + (entries.size() == 1 ? " file - " : " files - ")
                + Downloader.formatBytes(total));
        Button firstPlay = null;
        boolean foundHeaderShown = false;
        int rendered = 0;
        for (final DownloadsStore.Entry entry : entries) {
            if (rendered >= renderCap) {
                break;
            }
            if (entry.foundInFolder && !foundHeaderShown) {
                foundHeaderShown = true;
                TextView header = Ui.text(this,
                        "Found in download folder (not downloaded by Lite)",
                        15, Ui.TEXT_SECONDARY, true);
                LinearLayout.LayoutParams headerParams = wrap();
                headerParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 10));
                listBox.addView(header, headerParams);
            }
            rendered++;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(Ui.rounded(this, Ui.SURFACE, 10));
            int pad = Ui.dp(this, 14);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.setMargins(0, 0, 0, Ui.dp(this, 10));
            row.setLayoutParams(rowParams);

            TextView title = Ui.text(this, entry.title, tv ? 18 : 16,
                    Ui.TEXT, true);
            title.setMaxLines(2);
            row.addView(title);
            TextView meta = Ui.text(this, entry.metaLine(), 13,
                    Ui.TEXT_SECONDARY, false);
            LinearLayout.LayoutParams metaParams = wrap();
            metaParams.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
            row.addView(meta, metaParams);

            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            if (entry.exists) {
                Button play = Ui.buttonWithIcon(this, "Play", IconButton.PLAY);
                play.setTag(entry.uri + ":play");
                play.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        playEntry(entry);
                    }
                });
                buttons.addView(play);
                if (firstPlay == null) {
                    firstPlay = play;
                }
                Button share = Ui.buttonWithIcon(this, "Share", IconButton.SHARE);
                share.setTag(entry.uri + ":share");
                share.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        shareEntry(entry);
                    }
                });
                addSpaced(buttons, share);
                Button delete = Ui.buttonWithIcon(this, "Delete", IconButton.CLOSE);
                delete.setTag(entry.uri + ":delete");
                delete.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmDelete(entry);
                    }
                });
                addSpaced(buttons, delete);
            } else {
                Button remove = Ui.button(this, "Remove from list");
                remove.setTag(entry.uri + ":remove");
                remove.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        DownloadsStore.removeFromRegistry(
                                DownloadsActivity.this, entry);
                        refresh();
                    }
                });
                buttons.addView(remove);
            }
            row.addView(buttons);
            listBox.addView(row);
        }
        if (entries.size() > renderCap) {
            Button more = Ui.button(this, "Show more ("
                    + (entries.size() - renderCap) + " more)");
            more.setTag("show-more");
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    renderCap += 100;
                    renderList();
                }
            });
            listBox.addView(more);
        }
        // First render focuses the first Play; later rebuilds
        // restore the button the user was on (or the first Play
        // when it is gone) instead of leaving focus nowhere.
        // Never steal focus while the player is open.
        if (tv && playerBox.getVisibility() != View.VISIBLE) {
            if (!firstRenderDone && firstPlay != null) {
                firstPlay.requestFocus();
            } else if (focusTag != null) {
                View twin = listBox.findViewWithTag(focusTag);
                if (twin != null) {
                    twin.requestFocus();
                } else if (firstPlay != null) {
                    firstPlay.requestFocus();
                } else {
                    View first = Ui.firstFocusable(
                            findViewById(android.R.id.content));
                    if (first != null) {
                        first.requestFocus();
                    }
                }
            }
        }
        if (!entries.isEmpty()) {
            firstRenderDone = true;
        }
        refreshJobCard();
    }

    private void refreshJobCard() {
        boolean clip = DownloadsStore.isClipRunning();
        boolean running = clip || Downloader.isRunning();
        if (wasJobRunning && !running) {
            // A job just finished: the new file lists itself.
            refresh();
        }
        wasJobRunning = running;
        if (!running && tv && isDescendant(getCurrentFocus(), jobCard)) {
            // Pause/Cancel held focus and the card is about to
            // hide: hand focus to the list, not to nowhere.
            View first = Ui.firstFocusable(listBox);
            if (first != null) {
                first.requestFocus();
            }
        }
        jobCard.setVisibility(running ? View.VISIBLE : View.GONE);
        if (!running) {
            return;
        }
        int percent = clip ? DownloadsStore.clipPercent()
                : Downloader.lastPercent();
        String status = clip ? DownloadsStore.clipStatus()
                : Downloader.lastStatus();
        boolean paused = clip ? DownloadsStore.isClipPaused()
                : Downloader.isPaused();
        jobPercentView.setText(percent + "%");
        jobBar.setProgress(percent);
        int queued = Downloader.queuedCount();
        jobStatusView.setText((status == null ? "" : status)
                + (queued > 0 ? "  (" + queued + " queued)" : ""));
        jobPauseButton.setText(paused ? "Resume" : "Pause");
    }

    private void shareEntry(DownloadsStore.Entry entry) {
        if (entry == null || entry.uri == null || entry.uri.isEmpty()) {
            Ui.safeToast(this, "File not found.", Toast.LENGTH_SHORT);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(entry.mime.isEmpty() ? "*/*" : entry.mime);
        intent.putExtra(Intent.EXTRA_STREAM, Uri.parse(entry.uri));
        intent.putExtra(Intent.EXTRA_SUBJECT, entry.title);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, "Share download"));
        } catch (Exception e) {
            Ui.safeToast(DownloadsActivity.this, "No app can share this file.", android.widget.Toast.LENGTH_SHORT);
        }
    }

    private void confirmDelete(final DownloadsStore.Entry entry) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Delete download?", 20, Ui.TEXT, true));
        TextView message = Ui.text(this,
                entry.foundInFolder
                        ? "\"" + entry.title + "\" was only found in the "
                                + "download folder - Lite did not download "
                                + "it. Deleting removes the file from the "
                                + "device for every app."
                        : "\"" + entry.title
                                + "\" will be deleted from the device.",
                15, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams messageParams = wrap();
        messageParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        box.addView(message, messageParams);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        final Button cancel = Ui.button(this, "Cancel");
        buttons.addView(cancel);
        Button delete = Ui.buttonWithIcon(this, "Delete", IconButton.CLOSE);
        addSpaced(buttons, delete);
        box.addView(buttons);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box).create();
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
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final boolean gone = DownloadsStore.delete(
                                DownloadsActivity.this, entry);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                Ui.safeToast(DownloadsActivity.this, gone ? "Deleted."
                                                : "Could not delete the file.", android.widget.Toast.LENGTH_SHORT);
                                refresh();
                            }
                        });
                    }
                }, "lite-download-delete").start();
            }
        });
        Ui.safeShow(DownloadsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        cancel.requestFocus();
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
        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleControls();
            }
        });

        playerControls = new LinearLayout(this);
        playerControls.setOrientation(LinearLayout.VERTICAL);
        playerControls.setBackgroundColor(0xCC000000);
        int pad = Ui.dp(this, 16);
        playerControls.setPadding(pad, pad, pad, pad);
        FrameLayout.LayoutParams controlsParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        box.addView(playerControls, controlsParams);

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
        // D-pad on the seek bar previews, then commits on key release
        // (touch already commits in onStopTrackingTouch).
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
                    return false; // let the bar move its thumb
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
        Button rewind = Ui.button(this, "-10s");
        rewind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seekBy(-10000);
            }
        });
        addSpaced(row, rewind);
        playPauseButton = Ui.button(this, "Pause");
        playPauseButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
            }
        });
        addSpaced(row, playPauseButton);
        Button forward = Ui.button(this, "+10s");
        forward.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                seekBy(10000);
            }
        });
        addSpaced(row, forward);
        speedButton = Ui.button(this, speedLabel());
        speedButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleSpeed();
            }
        });
        addSpaced(row, speedButton);
        playerTimeView = Ui.text(this, "", 14, Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams timeParams = wrap();
        timeParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
        row.addView(playerTimeView, timeParams);
        playerControls.addView(row);
        return box;
    }

    private void playEntry(DownloadsStore.Entry entry) {
        if (entry == null || entry.uri == null || entry.uri.isEmpty()) {
            Ui.safeToast(this, "File not found.", Toast.LENGTH_SHORT);
            return;
        }
        savePosition();
        releasePlayer();
        playing = entry;
        videoWidth = 0;
        videoHeight = 0;
        resumeSeekMs = getSharedPreferences("lite_prefs", MODE_PRIVATE)
                .getLong(positionKey(entry), 0);
        player = new ExoPlayer.Builder(this).build();
        // Proper audio focus: duck/pause for calls and other media.
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(entry.isAudio()
                        ? C.AUDIO_CONTENT_TYPE_MUSIC
                        : C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        player.setVideoSurfaceView(surfaceView);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    playPauseButton.setText("Play");
                    clearPosition();
                } else if (state == Player.STATE_READY
                        && resumeSeekMs > 10000 && player != null
                        && player.getDuration() > 0
                        && resumeSeekMs < player.getDuration() - 15000) {
                    player.seekTo(resumeSeekMs);
                    resumeSeekMs = 0;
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
                        + "  Press Play to retry.");
                playerErrorView.setVisibility(View.VISIBLE);
                playerControls.setVisibility(View.VISIBLE);
                playPauseButton.setText("Play");
                playPauseButton.requestFocus();
            }
        });
        playerErrorView.setVisibility(View.GONE);
        player.setMediaItem(MediaItem.fromUri(Uri.parse(entry.uri)));
        player.setPlaybackSpeed(playbackSpeed);
        player.prepare();
        player.play();
        playerTitleView.setText(entry.title);
        playPauseButton.setText("Pause");
        playerControls.setVisibility(View.VISIBLE);
        playerBox.setVisibility(View.VISIBLE);
        fitSurface();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        handler.removeCallbacks(playerPoll);
        handler.post(playerPoll);
        playPauseButton.requestFocus();
    }

    /** Aspect-fit the surface inside the player box (no stretching). */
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
        if (videoWidth <= 0 || videoHeight <= 0
                || (playing != null && playing.isAudio())) {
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

    private String positionKey(DownloadsStore.Entry entry) {
        return "offline_pos_" + Math.abs(entry.uri.hashCode());
    }

    private void savePosition() {
        if (player == null || playing == null) {
            return;
        }
        long position = player.getCurrentPosition();
        long duration = player.getDuration();
        if (position > 10000 && duration > 0
                && position < duration - 15000) {
            getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                    .putLong(positionKey(playing), position).apply();
        }
    }

    private void clearPosition() {
        if (playing != null) {
            getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                    .remove(positionKey(playing)).apply();
        }
    }

    private String speedLabel() {
        return playbackSpeed == 1f ? "1x" : playbackSpeed + "x";
    }

    private void cycleSpeed() {
        float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
        int next = 0;
        for (int i = 0; i < speeds.length; i++) {
            if (speeds[i] == playbackSpeed) {
                next = (i + 1) % speeds.length;
                break;
            }
        }
        playbackSpeed = speeds[next];
        getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                .putFloat("offline_speed", playbackSpeed).apply();
        if (player != null) {
            player.setPlaybackSpeed(playbackSpeed);
        }
        speedButton.setText(speedLabel());
    }

    private void closePlayer() {
        savePosition();
        releasePlayer();
        playing = null;
        playerBox.setVisibility(View.GONE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
        if (tv) {
            // The focused player button just hid with the box;
            // land back on the list instead of nowhere.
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
            savePosition();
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

    private void toggleControls() {
        playerControls.setVisibility(
                playerControls.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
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
                    // The player owns the remote while open: focus
                    // must never escape to the list behind it, and
                    // Left/Right walk the button row (Back/Speed
                    // were unreachable when every press seeked).
                    // Seek only from the seek bar itself or while
                    // controls are hidden.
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
                        break; // seek bar moves its own thumb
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
                        return true; // edge: stay in the player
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
                    // OK toggles play/pause unless a button has focus
                    // (then OK must click that button).
                    View focused = getCurrentFocus();
                    if (focused == null || focused == seekBar
                            || playerControls.getVisibility()
                                    != View.VISIBLE) {
                        togglePlayPause();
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
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        savePosition();
        // Video keeps playing in PiP; audio-only files pause with the
        // activity until the PlaybackService hook lands.
        if (Build.VERSION.SDK_INT >= 26 && player != null
                && player.isPlaying() && playing != null && !playing.isAudio()
                && !tv) {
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
