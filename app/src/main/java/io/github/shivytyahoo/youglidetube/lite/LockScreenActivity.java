package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.LyricsApi;
import io.github.shivytyahoo.youglidetube.lite.core.MusicParity;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Lock-screen music player: current track, artwork (animated like
 * the Music screen), transport controls, seek and synced lyrics,
 * shown over the keyguard while a song plays. It owns no player -
 * everything reads/writes the PlaybackService holder and its
 * Controller actions, so it can never fight MusicActivity for the
 * audio. Closing it (button or Back) only leaves this screen; the
 * song keeps playing and the notification stays.
 *
 * Manifest hook (integrator): declare this activity exported=false,
 * excludeFromRecents=true, launchMode=singleTop, and add
 * RECORD_AUDIO / USE_FULL_SCREEN_INTENT permissions (recognition /
 * lock-screen wake). PlaybackService already guards its intents
 * with a resolve check, so nothing breaks before that lands.
 */
public final class LockScreenActivity extends Activity {

    private ImageView artworkView;
    private TextView titleText;
    private TextView channelText;
    private TextView positionText;
    private TextView durationText;
    private SeekBar seekBar;
    private IconButton playButton;
    private TextView lyricsText;
    private ScrollView lyricsScroll;
    private boolean seeking;
    private String shownVideoId = "";
    private LyricsApi.Lyrics lyrics;
    private int lyricIndex = -2;
    private android.animation.Animator artworkAnimator;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    /** Intent PlaybackService's notification/full-screen tap uses. */
    public static Intent intent(android.content.Context context) {
        Intent intent = new Intent(context, LockScreenActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        // Over the keyguard, and wake the screen for the tap that
        // brought us here. No keyguard dismissal: unlocking stays
        // the user's own gesture.
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        setContentView(buildLayout());
        Ui.applySystemBarInsets(findViewById(android.R.id.content));
    }

    private View buildLayout() {
        boolean tv = Ui.isTv(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, tv ? 40 : 24);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(Ui.text(this, "Now playing", tv ? 20 : 16,
                        Ui.TEXT_SECONDARY, true),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        IconButton close = new IconButton(this, IconButton.CLOSE,
                "Close lock-screen player");
        close.setFlat(true);
        close.setTint(Ui.TEXT);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(
                Ui.dp(this, 44), Ui.dp(this, 44)));
        root.addView(header, matchRow());

        FrameLayout artworkFrame = new FrameLayout(this);
        artworkFrame.setBackground(Ui.rounded(this, Ui.SURFACE, 20));
        Ui.clipRounded(artworkFrame, 20);
        artworkView = new ImageView(this);
        artworkView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artworkView.setContentDescription("Album artwork");
        artworkFrame.addView(artworkView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams artworkParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, tv ? 300 : 300));
        artworkParams.setMargins(0, Ui.dp(this, 18), 0, 0);
        root.addView(artworkFrame, artworkParams);

        titleText = Ui.text(this, "", tv ? 28 : 24, Ui.TEXT, true);
        titleText.setMaxLines(2);
        titleText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = wrap();
        titleParams.setMargins(0, Ui.dp(this, 20), 0, 0);
        root.addView(titleText, titleParams);
        channelText = Ui.text(this, "", 16, Ui.TEXT_SECONDARY, false);
        channelText.setMaxLines(1);
        channelText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        root.addView(channelText);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        positionText = Ui.text(this, "0:00", 12, Ui.TEXT_SECONDARY, false);
        durationText = Ui.text(this, "0:00", 12, Ui.TEXT_SECONDARY, false);
        seekBar = new SeekBar(this);
        Ui.styleSeekBar(this, seekBar);
        seekBar.setFocusable(true);
        seekBar.setContentDescription("Seek");
        seekBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar,
                                                  int progress,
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
                        if (PlaybackService.player != null) {
                            PlaybackService.player.seekTo(
                                    bar.getProgress());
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
        seekRowParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        root.addView(seekRow, seekRowParams);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        IconButton previous = new IconButton(this, IconButton.PREVIOUS,
                "Previous song");
        previous.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlaybackService.handleAction(
                        PlaybackService.ACTION_PREVIOUS);
            }
        });
        playButton = new IconButton(this, IconButton.PLAY, "Play");
        playButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlaybackService.handleAction(
                        PlaybackService.ACTION_PLAY_PAUSE);
            }
        });
        IconButton next = new IconButton(this, IconButton.NEXT,
                "Next song");
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlaybackService.handleAction(PlaybackService.ACTION_NEXT);
            }
        });
        int small = Ui.dp(this, tv ? 72 : 64);
        int big = Ui.dp(this, tv ? 92 : 80);
        controls.addView(previous,
                new LinearLayout.LayoutParams(small, small));
        LinearLayout.LayoutParams playParams =
                new LinearLayout.LayoutParams(big, big);
        playParams.setMargins(Ui.dp(this, 24), 0, Ui.dp(this, 24), 0);
        controls.addView(playButton, playParams);
        controls.addView(next, new LinearLayout.LayoutParams(small, small));
        LinearLayout.LayoutParams controlsParams = matchRow();
        controlsParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        root.addView(controls, controlsParams);

        lyricsText = Ui.text(this, "", tv ? 19 : 17, Ui.TEXT, false);
        lyricsText.setGravity(Gravity.CENTER);
        lyricsText.setPadding(Ui.dp(this, 8), Ui.dp(this, 12),
                Ui.dp(this, 8), Ui.dp(this, 12));
        lyricsScroll = new ScrollView(this);
        lyricsScroll.setVerticalScrollBarEnabled(false);
        lyricsScroll.setFocusable(tv);
        if (tv) {
            lyricsScroll.setBackground(Ui.focusableBackground(this,
                    Color.TRANSPARENT, 12));
        }
        lyricsScroll.addView(lyricsText);
        LinearLayout.LayoutParams lyricsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lyricsParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        root.addView(lyricsScroll, lyricsParams);
        return root;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams matchRow() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** One refresh from the service snapshot; cheap, 2x a second. */
    private void refresh() {
        String videoId = PlaybackService.currentVideoId();
        if (videoId == null || videoId.isEmpty()
                || PlaybackService.player == null) {
            // Nothing playing any more: this screen has no job.
            finish();
            return;
        }
        boolean playing = PlaybackService.player.isPlaying();
        long position = Math.max(0,
                PlaybackService.player.getCurrentPosition());
        long duration = Math.max(0,
                PlaybackService.player.getDuration());
        if (!videoId.equals(shownVideoId)) {
            shownVideoId = videoId;
            titleText.setText(PlaybackService.currentTitle());
            channelText.setText(PlaybackService.currentChannel());
            ThumbLoader.get(this).load(artworkView,
                    "https://i.ytimg.com/vi/" + videoId
                            + "/hq720.jpg", Ui.dp(this, 720));
            fetchLyrics(videoId);
        }
        playButton.setIcon(playing ? IconButton.PAUSE : IconButton.PLAY);
        playButton.setContentDescription(playing ? "Pause" : "Play");
        if (duration > 0) {
            seekBar.setMax((int) Math.min(duration, Integer.MAX_VALUE));
            durationText.setText(Ui.formatTime(duration));
        }
        if (!seeking) {
            seekBar.setProgress((int) Math.min(position,
                    seekBar.getMax()));
            positionText.setText(Ui.formatTime(position));
        }
        // Screen stays awake only while this player is up and the
        // song is actually playing.
        if (playing) {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        updateArtworkAnimation(playing);
        updateLyric(position);
    }

    private void updateArtworkAnimation(boolean playing) {
        boolean wanted = playing && MusicParity.animatedArtwork(this)
                && !isFinishing();
        if (wanted && artworkAnimator == null) {
            artworkAnimator = MusicParity.kenBurns(artworkView);
            artworkAnimator.start();
        } else if (!wanted && artworkAnimator != null) {
            MusicParity.stopKenBurns(artworkAnimator, artworkView);
            artworkAnimator = null;
        }
    }

    private void fetchLyrics(final String videoId) {
        lyrics = null;
        lyricIndex = -2;
        lyricsText.setText("Loading lyrics…");
        long durationMs = PlaybackService.player == null ? 0
                : Math.max(0, PlaybackService.player.getDuration());
        LyricsApi.fetch(PlaybackService.currentTitle(),
                PlaybackService.currentChannel(),
                durationMs > 0 ? (int) (durationMs / 1000) : 0,
                new LyricsApi.Callback() {
                    @Override
                    public void onResult(LyricsApi.Lyrics result) {
                        if (isFinishing() || isDestroyed()
                                || !videoId.equals(shownVideoId)) {
                            return;
                        }
                        lyrics = result;
                        lyricIndex = -2;
                        if (result == null || result.isEmpty()) {
                            lyricsText.setText(result != null
                                    && result.instrumental
                                    ? "Instrumental - no lyrics."
                                    : "No lyrics found for this song.");
                        } else if (!result.synced) {
                            lyricsText.setText(plainLyrics(result));
                        }
                    }
                });
    }

    private String plainLyrics(LyricsApi.Lyrics result) {
        boolean romanise = MusicParity.romaniseLyrics(this);
        StringBuilder out = new StringBuilder();
        for (LyricsApi.Line line : result.lines) {
            out.append(line.displayText(romanise)).append('\n');
        }
        return out.toString().trim();
    }

    /** Current line large, neighbours dimmed around it. */
    private void updateLyric(long positionMs) {
        if (lyrics == null || !lyrics.synced || lyrics.lines.isEmpty()) {
            return;
        }
        int index = lyrics.indexAt(positionMs);
        if (index == lyricIndex) {
            return;
        }
        lyricIndex = index;
        boolean romanise = MusicParity.romaniseLyrics(this);
        StringBuilder out = new StringBuilder();
        for (int i = Math.max(0, index - 2);
                i <= Math.min(lyrics.lines.size() - 1, index + 2); i++) {
            if (out.length() > 0) {
                out.append('\n');
            }
            String text = lyrics.lines.get(i).displayText(romanise);
            out.append(i == index ? "▶ " : "   ")
                    .append(text.isEmpty() ? "♪" : text);
        }
        lyricsText.setText(out.toString());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    PlaybackService.handleAction(
                            PlaybackService.ACTION_PLAY_PAUSE);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    PlaybackService.handleAction(
                            PlaybackService.ACTION_NEXT);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    PlaybackService.handleAction(
                            PlaybackService.ACTION_PREVIOUS);
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(tick);
        handler.post(tick);
        refresh();
        if (playButton != null) {
            playButton.requestFocus();
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        MusicParity.stopKenBurns(artworkAnimator, artworkView);
        artworkAnimator = null;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
