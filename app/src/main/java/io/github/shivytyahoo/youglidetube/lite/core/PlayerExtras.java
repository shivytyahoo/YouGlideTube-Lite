package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;

import java.util.List;
import java.util.Locale;

import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;

/**
 * Small player helpers with no UI of their own: the sleep timer, the
 * resize (fit / smart zoom-fill / 2x / stretch) surface math, and HDR +
 * quality badge detection. Concepts from the main app (SleepTimerManager,
 * TvResizeFrame, HdrBadgeState), rewritten as plain static helpers the
 * watch screen wires into its overlay. Nothing here imports Media3, so
 * it stays free to compile and tiny after R8.
 */
public final class PlayerExtras {

    private PlayerExtras() {
    }

    // ----------------------------------------------------------- sleep timer

    /**
     * Pauses playback after a chosen delay, or at the end of the current
     * video. The timer owns no player: the watch screen passes an
     * onFire that pauses (and stops the foreground service if wanted),
     * and calls notifyVideoEnded() from its STATE_ENDED handling before
     * autoplaying the next video. Main-thread only, like the player.
     */
    public static final class SleepTimer {

        public interface Listener {
            void onSleepTimerFired();
        }

        /** Menu presets in minutes; 0 in a menu means "end of video". */
        public static final int[] PRESET_MINUTES = {5, 10, 15, 30, 45, 60};

        private final Handler handler = new Handler(Looper.getMainLooper());
        private Listener listener;
        private long fireAtMs;
        private boolean endOfVideo;

        private final Runnable fire = new Runnable() {
            @Override
            public void run() {
                fireAtMs = 0;
                endOfVideo = false;
                if (listener != null) {
                    listener.onSleepTimerFired();
                }
            }
        };

        public void setListener(Listener value) {
            listener = value;
        }

        /** Starts (or replaces) a countdown of the given minutes. */
        public void startMinutes(int minutes) {
            cancel();
            if (minutes <= 0) {
                return;
            }
            fireAtMs = System.currentTimeMillis() + minutes * 60_000L;
            handler.postDelayed(fire, minutes * 60_000L);
        }

        /** Fires when the current video ends instead of on a clock. */
        public void startEndOfVideo() {
            cancel();
            endOfVideo = true;
        }

        public void cancel() {
            handler.removeCallbacks(fire);
            fireAtMs = 0;
            endOfVideo = false;
        }

        public boolean isActive() {
            return fireAtMs > 0 || endOfVideo;
        }

        public boolean isEndOfVideo() {
            return endOfVideo;
        }

        /** Milliseconds left on a countdown; 0 for end-of-video / off. */
        public long remainingMs() {
            return fireAtMs > 0
                    ? Math.max(0, fireAtMs - System.currentTimeMillis())
                    : 0;
        }

        /**
         * Call when playback reaches STATE_ENDED, before autoplay.
         * Returns true when the timer consumed the ending: the caller
         * must not start the next video.
         */
        public boolean notifyVideoEnded() {
            if (!endOfVideo) {
                return false;
            }
            endOfVideo = false;
            if (listener != null) {
                listener.onSleepTimerFired();
            }
            return true;
        }

        /** Short menu/status label, e.g. "Sleep in 24 min" / "Sleep at end". */
        public String label() {
            if (endOfVideo) {
                return "Sleep at end of video";
            }
            if (fireAtMs <= 0) {
                return "Sleep timer off";
            }
            long minutes = (remainingMs() + 59_999L) / 60_000L;
            return "Sleep in " + minutes + " min";
        }
    }

    // ---------------------------------------------------------------- resize

    /** Resize modes, same numbering as the main app's TV resize. */
    public static final int RESIZE_FIT = 0;
    public static final int RESIZE_ZOOM_FILL = 1;
    public static final int RESIZE_2X = 2;
    public static final int RESIZE_STRETCH = 3;

    public static String resizeLabel(int mode) {
        switch (mode) {
            case RESIZE_ZOOM_FILL:
                return "Zoom to fill";
            case RESIZE_2X:
                return "2x zoom";
            case RESIZE_STRETCH:
                return "Stretch";
            default:
                return "Fit";
        }
    }

    public static int nextResizeMode(int mode) {
        return (mode + 1) % 4;
    }

    /**
     * The surface size for one resize mode, centred in its container by
     * the caller (Gravity.CENTER). Fit is the largest frame of the
     * video's true aspect inside the container; zoom-fill is the
     * smallest frame of that same aspect covering the container, so the
     * screen fills with perfect aspect ratio and only the overflow is
     * cropped symmetrically by the parent's clipping -- this is the
     * smart zoom/fill rule, computed from the real screen and video
     * sizes, identical on phone, TV and desktop. 2x doubles the fit
     * frame; stretch is the container itself, aspect aside. An unknown
     * video size falls back to 16:9 fit.
     *
     * @return {width, height} in pixels, both at least 1 when the
     *         container is non-empty
     */
    public static int[] resizeFrame(int mode, int videoWidth, int videoHeight,
                                    float pixelWidthHeightRatio,
                                    int containerWidth, int containerHeight) {
        if (containerWidth <= 0 || containerHeight <= 0) {
            return new int[]{Math.max(0, containerWidth),
                    Math.max(0, containerHeight)};
        }
        float aspect = videoWidth > 0 && videoHeight > 0
                ? videoWidth * (pixelWidthHeightRatio > 0
                        ? pixelWidthHeightRatio : 1f) / videoHeight
                : 16f / 9f;
        float containerAspect = (float) containerWidth / containerHeight;
        int width;
        int height;
        switch (mode) {
            case RESIZE_ZOOM_FILL:
                if (aspect >= containerAspect) {
                    height = containerHeight;
                    width = Math.round(height * aspect);
                } else {
                    width = containerWidth;
                    height = Math.round(width / aspect);
                }
                break;
            case RESIZE_2X: {
                int[] fit = resizeFrame(RESIZE_FIT, videoWidth, videoHeight,
                        pixelWidthHeightRatio, containerWidth, containerHeight);
                width = fit[0] * 2;
                height = fit[1] * 2;
                break;
            }
            case RESIZE_STRETCH:
                width = containerWidth;
                height = containerHeight;
                break;
            default: // RESIZE_FIT and anything unknown
                if (aspect >= containerAspect) {
                    width = containerWidth;
                    height = Math.round(width / aspect);
                } else {
                    height = containerHeight;
                    width = Math.round(height * aspect);
                }
                break;
        }
        return new int[]{Math.max(1, width), Math.max(1, height)};
    }

    // ------------------------------------------------------------- HDR badge

    /**
     * True when a player-response transferCharacteristics names an HDR
     * curve: PQ (HDR10) or HLG. This is the authoritative signal; it
     * needs Models.StreamFormat to carry colorInfo (see hooks doc).
     */
    public static boolean isHdrTransfer(String transferCharacteristics) {
        return transferCharacteristics != null
                && (transferCharacteristics.contains("SMPTEST2084")
                || transferCharacteristics.contains("ARIB_STD_B67"));
    }

    /**
     * HDR from the codec string alone, which Lite already stores:
     * YouTube's vp9.2 / vp09.02 renditions are its HDR VP9 profile, an
     * av01 codec string carries primaries/transfer/matrix fields
     * (transfer 16 = PQ, 18 = HLG), and Dolby Vision codec ids start
     * with "dv". Verified against live player formats: the HDR ladder
     * of an HDR video is exactly vp9.2 + av01 ...09.16.09 renditions
     * beside SDR vp9/avc1 ones. Anything unrecognised is SDR.
     */
    public static boolean isHdrCodec(String codec) {
        if (codec == null) {
            return false;
        }
        String c = codec.trim().toLowerCase(Locale.US);
        if (c.startsWith("dvh") || c.startsWith("dve") || c.startsWith("dav")) {
            return true;
        }
        if (c.startsWith("vp9.2") || c.startsWith("vp09.02")) {
            return true;
        }
        if (c.startsWith("av01.")) {
            // av01.profile.levelTier.bitDepth.mono.chroma.primaries
            //      .transfer.matrix.range
            String[] parts = c.split("\\.");
            if (parts.length >= 8) {
                return "16".equals(parts[7]) || "18".equals(parts[7]);
            }
        }
        return false;
    }

    public static boolean isHdr(StreamFormat format) {
        return format != null && format.hasVideo && isHdrCodec(format.codec);
    }

    /** True when any rendition in the ladder is HDR. */
    public static boolean hasHdr(List<StreamFormat> formats) {
        if (formats != null) {
            for (StreamFormat format : formats) {
                if (isHdr(format)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True when this device's default display reports any HDR type. */
    public static boolean displaySupportsHdr(Context context) {
        try {
            DisplayManager manager = (DisplayManager) context
                    .getSystemService(Context.DISPLAY_SERVICE);
            Display display = manager == null ? null
                    : manager.getDisplay(Display.DEFAULT_DISPLAY);
            Display.HdrCapabilities caps =
                    display == null ? null : display.getHdrCapabilities();
            return caps != null && caps.getSupportedHdrTypes().length > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Quality badge text for one rendition, e.g. "2160p60 HDR",
     * "1080p", "720p60". Empty when the height is unknown. 59.94 fps
     * rounds to the 60 the badge names.
     */
    public static String qualityBadge(int height, int fps, boolean hdr) {
        if (height <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(height).append('p');
        if (fps >= 59) {
            sb.append("60");
        } else if (fps >= 49) {
            sb.append("50");
        }
        if (hdr) {
            sb.append(" HDR");
        }
        return sb.toString();
    }

    public static String qualityBadge(StreamFormat format) {
        if (format == null) {
            return "";
        }
        // Rungs are named by the smaller picture dimension: a portrait
        // 1080x1920 stream is 1080p, never 1920p.
        int rung = format.width > 0 && format.height > 0
                ? Math.min(format.width, format.height)
                : format.height;
        return qualityBadge(rung, format.fps, isHdr(format));
    }

    // ------------------------------------------------------------ pan clamp

    /**
     * Clamps a pinch-pan offset on one axis so the zoomed picture can
     * never be dragged past its own edge: the revealed overflow is
     * (scaled surface - frame) / 2 on each side, and when the scaled
     * surface still fits inside the frame the offset is pinned to 0
     * (centred). Without this a pan could push the whole picture off
     * screen leaving black.
     */
    public static float clampPanOffset(float offset, int surfaceSize,
                                       int frameSize, float scale) {
        if (surfaceSize <= 0 || frameSize <= 0 || scale <= 0) {
            return 0f;
        }
        float overflow = (surfaceSize * scale - frameSize) / 2f;
        if (overflow <= 0) {
            return 0f;
        }
        return Math.max(-overflow, Math.min(overflow, offset));
    }

    // ------------------------------------------------------- language match

    /**
     * Subtitle/audio language match by prefix: a remembered "en" must
     * match a track labelled "en-US" (and a remembered "en-US" must
     * match an "en" track), because the same language is spelled both
     * ways across videos. Exact matches still win at the call site by
     * checking {@link #languageExact} first.
     */
    public static boolean languageMatches(String wanted, String offered) {
        if (wanted == null || offered == null) {
            return false;
        }
        String w = wanted.toLowerCase(Locale.US);
        String o = offered.toLowerCase(Locale.US);
        return w.equals(o) || o.startsWith(w + "-")
                || w.startsWith(o + "-");
    }

    public static boolean languageExact(String wanted, String offered) {
        return wanted != null && offered != null
                && wanted.equalsIgnoreCase(offered);
    }

    // ------------------------------------------------- background recovery

    /** Media3 ERROR_CODE_IO_BAD_HTTP_STATUS (403/410 stream refusal). */
    public static final int ERROR_BAD_HTTP_STATUS = 2004;

    /**
     * Whether a player error with no watch page alive (miniplayer /
     * background audio) should re-resolve fresh stream URLs instead
     * of dying silently: bad HTTP status means the signed URLs were
     * refused or expired, and retrying the same source cannot work.
     * Other IO errors get one in-place retry at the call site.
     */
    public static boolean isRefusedStreamError(int errorCode) {
        return errorCode == ERROR_BAD_HTTP_STATUS;
    }

    public static boolean isTransientIoError(int errorCode) {
        return errorCode >= 2000 && errorCode < 3000
                && errorCode != ERROR_BAD_HTTP_STATUS;
    }

    /**
     * Next client-ladder rung for background recovery, or -1 when the
     * ladder is exhausted. Recovery starts one rung past the client
     * that just got refused, walks to the end, then wraps once to the
     * first client with a fresh visitor identity (the call site
     * resets it) before giving up.
     */
    public static int nextRecoveryAttempt(int failedAttempt,
            int clientCount, boolean visitorRerolled) {
        if (clientCount <= 0) {
            return -1;
        }
        if (failedAttempt + 1 < clientCount) {
            return failedAttempt + 1;
        }
        return visitorRerolled ? -1 : 0;
    }
}
