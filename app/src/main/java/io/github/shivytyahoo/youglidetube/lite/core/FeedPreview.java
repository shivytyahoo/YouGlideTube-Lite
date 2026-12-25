package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.TextureView;
import android.view.View;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;

import io.github.shivytyahoo.youglidetube.lite.PlaybackService;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Feed previews (parity #33): one shared, muted, low-height preview
 * player for the whole app — never one player per card. A second
 * decoder is the heaviest thing a feed can carry on a 1-2 GB TV, so
 * previews are opt-in ({@link #KEY_ENABLED}, off by default; the
 * Settings screen can bind the same key), battery saver forces them
 * off, the stream is the lightest video-only rung at or below 360p
 * (no audio decoder at all), the buffer cushion is a few seconds,
 * and playback stops the moment focus/scroll moves on. The normal
 * watch playback method is untouched: this resolves through the same
 * InnerTube ladder head and only ever plays muted in a card.
 *
 * Callers: TV focus / phone scroll-idle / mouse hover call
 * {@link #schedule}; scroll start, focus loss, leaving the screen
 * and tapping the card call {@link #stop}. Tapping opens the watch
 * page as usual; {@link #positionMs} lets that page continue where
 * the preview was once it reads the hook.
 */
public final class FeedPreview {

    public static final String KEY_ENABLED = "feed_preview_enabled";
    private static final int MAX_HEIGHT = 360;
    private static final long MAX_PREVIEW_MS = 45000;
    private static final long FOCUS_DELAY_MS = 700;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ExoPlayer player;
    private static TextureView surface;
    private static String currentId = "";
    private static int generation;
    private static Runnable pendingStart;
    private static Runnable capStop;

    private FeedPreview() {
    }

    public static boolean enabled(Context context) {
        return context != null
                && !Settings.batterySaver(context)
                && context.getSharedPreferences("lite_prefs",
                        Context.MODE_PRIVATE)
                        .getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean on) {
        context.getSharedPreferences("lite_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, on).apply();
        if (!on) {
            stop();
        }
    }

    public static boolean isPreviewing(String videoId) {
        return player != null && videoId != null
                && videoId.equals(currentId) && player.isPlaying();
    }

    /** Preview position for tap-to-continue, or -1. */
    public static long positionMs(String videoId) {
        return player != null && videoId != null
                && videoId.equals(currentId)
                ? player.getCurrentPosition() : -1;
    }

    /**
     * Start after a short dwell so fast D-pad/scroll passes never
     * spin up a decoder for every card they cross. Re-scheduling the
     * same card is a no-op; scheduling another replaces it.
     */
    public static void schedule(final Context context,
                                final TextureView target,
                                final VideoItem item) {
        if (!enabled(context) || target == null || item == null
                || item.id == null || item.id.length() != 11) {
            return;
        }
        // Never compete with real playback (miniplayer, music,
        // background): previews only run while nothing plays.
        if (PlaybackService.player != null
                && PlaybackService.player.isPlaying()) {
            return;
        }
        if (item.id.equals(currentId) && surface == target) {
            return;
        }
        cancelPending();
        final int gen = ++generation;
        pendingStart = new Runnable() {
            @Override
            public void run() {
                if (gen == generation) {
                    startNow(context, target, item, gen);
                }
            }
        };
        MAIN.postDelayed(pendingStart, FOCUS_DELAY_MS);
    }

    /** Instant stop: scroll, focus loss, tap, leaving the screen. */
    public static void stop() {
        generation++;
        cancelPending();
        if (capStop != null) {
            MAIN.removeCallbacks(capStop);
            capStop = null;
        }
        if (surface != null) {
            surface.setVisibility(View.GONE);
            surface = null;
        }
        currentId = "";
        if (player != null) {
            try {
                player.stop();
                player.clearMediaItems();
                player.clearVideoTextureView(null);
            } catch (Exception ignored) {
            }
        }
    }

    /** Full release (app/screen teardown); stop() keeps the player warm. */
    public static void release() {
        stop();
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
    }

    private static void cancelPending() {
        if (pendingStart != null) {
            MAIN.removeCallbacks(pendingStart);
            pendingStart = null;
        }
    }

    private static void startNow(final Context context,
                                 final TextureView target,
                                 final VideoItem item, final int gen) {
        stopKeepingGeneration(gen);
        surface = target;
        currentId = item.id;
        resolve(item.id, 0, new InnerTube.Callback<PlayerResult>() {
            @Override
            public void onResult(PlayerResult result) {
                if (gen != generation || surface != target
                        || !target.isAttachedToWindow()) {
                    return;
                }
                StreamFormat format = lightest(result);
                if (format == null || format.url == null) {
                    stop();
                    return;
                }
                play(context, target, format);
            }

            @Override
            public void onError(String message) {
                if (gen == generation) {
                    Diagnostics.log("Feed preview resolve failed for "
                            + item.id + ": " + message);
                    stop();
                }
            }
        });
    }

    private static void stopKeepingGeneration(int gen) {
        cancelPending();
        if (capStop != null) {
            MAIN.removeCallbacks(capStop);
            capStop = null;
        }
        if (surface != null) {
            surface.setVisibility(View.GONE);
            surface = null;
        }
        currentId = "";
        if (player != null) {
            try {
                player.stop();
                player.clearMediaItems();
            } catch (Exception ignored) {
            }
        }
        generation = gen;
    }

    /** Same sequential ladder head as watch playback, first answer wins. */
    private static void resolve(final String videoId, final int client,
                                final InnerTube.Callback<PlayerResult> cb) {
        InnerTube.player(videoId, client,
                new InnerTube.Callback<PlayerResult>() {
                    @Override
                    public void onResult(PlayerResult result) {
                        if (lightest(result) == null
                                && client + 1
                                        < InnerTube.playerClientCount()) {
                            resolve(videoId, client + 1, cb);
                        } else {
                            cb.onResult(result);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (client + 1 < InnerTube.playerClientCount()) {
                            resolve(videoId, client + 1, cb);
                        } else {
                            cb.onError(message);
                        }
                    }
                });
    }

    /**
     * Lightest usable rung: video-only adaptive at or below 360p
     * (muted preview needs no audio track), else the smallest
     * progressive file. AVC first inside a height: every TV decodes
     * it in hardware.
     */
    static StreamFormat lightest(PlayerResult result) {
        if (result == null) {
            return null;
        }
        StreamFormat best = null;
        for (StreamFormat f : result.adaptive) {
            if (!f.hasVideo || f.hasAudio || f.url == null
                    || f.height <= 0 || f.height > MAX_HEIGHT) {
                continue;
            }
            if (best == null || better(f, best)) {
                best = f;
            }
        }
        if (best != null) {
            return best;
        }
        for (StreamFormat f : result.progressive) {
            if (f.url == null || f.height <= 0
                    || f.height > MAX_HEIGHT) {
                continue;
            }
            if (best == null || better(f, best)) {
                best = f;
            }
        }
        return best;
    }

    private static boolean better(StreamFormat a, StreamFormat b) {
        // Prefer the tallest rung still under the cap (readable card),
        // then AVC, then the lighter bitrate.
        if (a.height != b.height) {
            return a.height > b.height;
        }
        boolean aAvc = a.codec != null && a.codec.startsWith("avc1");
        boolean bAvc = b.codec != null && b.codec.startsWith("avc1");
        if (aAvc != bAvc) {
            return aAvc;
        }
        return a.bitrate < b.bitrate;
    }

    private static void play(Context context, final TextureView target,
                             StreamFormat format) {
        Context app = context.getApplicationContext();
        if (player == null) {
            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2000, 8000, 500, 1000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build();
            player = new ExoPlayer.Builder(app)
                    .setLoadControl(loadControl)
                    .build();
            player.setVolume(0f);
            player.setRepeatMode(Player.REPEAT_MODE_OFF);
            player.addListener(new Player.Listener() {
                @Override
                public void onVideoSizeChanged(VideoSize size) {
                    // TextureView stretches by default; cards are 16:9
                    // and previews are 16:9 rungs, so no transform is
                    // needed beyond keeping the surface visible.
                    if (surface != null) {
                        surface.setVisibility(View.VISIBLE);
                    }
                }

                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_ENDED
                            || state == Player.STATE_IDLE) {
                        if (surface != null) {
                            surface.setVisibility(View.GONE);
                        }
                    }
                }
            });
        }
        try {
            player.setVideoTextureView(target);
            target.setVisibility(View.VISIBLE);
            player.setMediaItem(MediaItem.fromUri(format.url));
            player.setVolume(0f);
            player.prepare();
            player.play();
        } catch (Exception e) {
            Diagnostics.log("Feed preview play failed: " + e.getMessage());
            stop();
            return;
        }
        final int gen = generation;
        capStop = new Runnable() {
            @Override
            public void run() {
                if (gen == generation) {
                    stop();
                }
            }
        };
        MAIN.postDelayed(capStop, MAX_PREVIEW_MS);
    }
}
