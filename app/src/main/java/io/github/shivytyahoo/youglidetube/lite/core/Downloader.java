package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.ArrayDeque;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.shivytyahoo.youglidetube.lite.core.Models.CaptionTrack;
import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;

/**
 * Video downloader, adapted from LinkGrab's proven method: chunked
 * ranged download of the video and audio tracks (up to 8K when the
 * source has it), same-itag alternate sources and one re-extract on
 * HTTP 403, then a single merged MP4 from our hand-written muxer.
 * AAC audio is preferred so the merged MP4 always has sound; audio is
 * never re-encoded. Pause keeps the partial file and resumes from the
 * same byte; cancel acts immediately and also keeps parts for resume.
 */
public final class Downloader {

    public interface Listener {
        void onProgress(int percent, String status);

        void onDone(boolean success, String message);
    }

    public static final String PREFS = "lite_prefs";
    public static final String PREF_FOLDER_URI = "download_folder_uri";
    public static final String PREF_FOLDER_NAME = "download_folder_name";

    private static volatile boolean running;
    private static volatile boolean paused;
    private static volatile boolean cancelled;
    private static volatile Listener listener;
    private static final CopyOnWriteArrayList<Listener> extraListeners =
            new CopyOnWriteArrayList<Listener>();
    private static volatile int lastPercent;
    private static volatile String lastStatus = "";
    private static volatile long lastSpeedBps;
    private static volatile long lastEtaSeconds = -1;
    private static volatile HttpURLConnection activeConnection;
    private static PlayerResult refreshed;
    private static long subtitleBytes;

    private static final class Job {
        Context app;
        String videoId;
        String title;
        StreamFormat video;
        StreamFormat audio;
        /** Extra audio languages muxed into the same MP4 (#59). */
        final List<StreamFormat> extraAudios = new ArrayList<StreamFormat>();
        /** Subtitle track saved as .srt beside the file (#65). */
        CaptionTrack subtitle;
        boolean subtitleOnly;
    }

    private static final ArrayDeque<Job> queue = new ArrayDeque<Job>();
    private static final int MAX_QUEUE = 8;

    private Downloader() {
    }

    public static boolean isRunning() {
        return running;
    }

    public static boolean isPaused() {
        return paused;
    }

    public static int lastPercent() {
        return lastPercent;
    }

    public static String lastStatus() {
        return lastStatus;
    }

    /** Smoothed download speed of the current track, bytes/sec. */
    public static long lastSpeedBps() {
        return lastSpeedBps;
    }

    /** Seconds left for the current track at the current speed, or -1. */
    public static long lastEtaSeconds() {
        return lastEtaSeconds;
    }

    public static synchronized int queuedCount() {
        return queue.size();
    }

    /** Legacy single listener (the watch screen dialog). */
    public static void setListener(Listener value) {
        listener = value;
    }

    /** Additional listeners (DownloadService, Downloads manager). */
    public static void addListener(Listener value) {
        if (value != null && !extraListeners.contains(value)) {
            extraListeners.add(value);
        }
    }

    public static void removeListener(Listener value) {
        extraListeners.remove(value);
    }

    public static void pause() {
        paused = true;
        // Drop the socket so the read unblocks now instead of at the
        // read timeout; resume re-requests from the same byte.
        disconnectActive();
    }

    public static void resume() {
        paused = false;
    }

    public static void cancel() {
        paused = false;
        cancelled = true;
        synchronized (Downloader.class) {
            queue.clear();
        }
        disconnectActive();
    }

    private static void disconnectActive() {
        HttpURLConnection conn = activeConnection;
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Best audio for download: the source's default language first
     * (a dubbed track must never silently replace the original), AAC
     * preferred inside that language so the MP4 merge keeps sound.
     */
    public static StreamFormat bestAudio(PlayerResult result) {
        StreamFormat best = null;
        for (StreamFormat f : result.adaptive) {
            if (!f.hasAudio || f.hasVideo) {
                continue;
            }
            if (best == null || betterAudio(f, best)) {
                best = f;
            }
        }
        return best;
    }

    static boolean betterAudio(StreamFormat a, StreamFormat b) {
        if (a.audioIsDefault != b.audioIsDefault) {
            return a.audioIsDefault;
        }
        boolean aAac = a.codec != null && a.codec.startsWith("mp4a");
        boolean bAac = b.codec != null && b.codec.startsWith("mp4a");
        if (aAac != bAac) {
            return aAac;
        }
        return a.bitrate > b.bitrate;
    }

    /** HDR rung? VP9 profile 2, Dolby Vision, or an HDR mime marker. */
    public static boolean isHdr(StreamFormat f) {
        String codec = f.codec == null ? "" : f.codec.toLowerCase(Locale.US);
        String mime = f.mimeType == null ? "" : f.mimeType.toLowerCase(Locale.US);
        return codec.startsWith("vp09.02") || codec.startsWith("vp9.02")
                || codec.contains("dvh") || codec.contains("dovi")
                || mime.contains("hdr");
    }

    /**
     * One downloadable rung per height+fps+HDR, highest first, up to
     * 8K. Keying by height alone hid 60fps and HDR rungs behind the
     * 30fps SDR one. When a video offers no adaptive video at all,
     * its progressive (single-file) formats are the ladder instead.
     */
    public static List<StreamFormat> downloadLadder(PlayerResult result) {
        java.util.Map<String, StreamFormat> byKey =
                new java.util.LinkedHashMap<String, StreamFormat>();
        for (StreamFormat f : result.adaptive) {
            if (!f.hasVideo || f.hasAudio || f.height <= 0) {
                continue;
            }
            String key = f.height + "|" + f.fps + "|" + isHdr(f);
            StreamFormat current = byKey.get(key);
            if (current == null || codecRank(f) < codecRank(current)
                    || (codecRank(f) == codecRank(current)
                    && f.bitrate > current.bitrate)) {
                byKey.put(key, f);
            }
        }
        if (byKey.isEmpty()) {
            for (StreamFormat f : result.progressive) {
                if (f.height <= 0) {
                    continue;
                }
                String key = f.height + "|" + f.fps + "|" + isHdr(f);
                StreamFormat current = byKey.get(key);
                if (current == null || f.bitrate > current.bitrate) {
                    byKey.put(key, f);
                }
            }
        }
        List<StreamFormat> ladder = new ArrayList<StreamFormat>(byKey.values());
        java.util.Collections.sort(ladder, new java.util.Comparator<StreamFormat>() {
            @Override
            public int compare(StreamFormat a, StreamFormat b) {
                if (a.height != b.height) {
                    return Integer.compare(b.height, a.height);
                }
                if (a.fps != b.fps) {
                    return Integer.compare(b.fps, a.fps);
                }
                return Boolean.compare(isHdr(b), isHdr(a));
            }
        });
        return ladder;
    }

    /** H.264 plays everywhere, then VP9, then AV1 (needed for 8K). */
    private static int codecRank(StreamFormat f) {
        if (f.codec == null) {
            return 3;
        }
        if (f.codec.startsWith("avc1")) {
            return 0;
        }
        if (f.codec.startsWith("vp9") || f.codec.startsWith("vp09")) {
            return 1;
        }
        return 2;
    }

    public static String qualityLabel(StreamFormat f) {
        return qualityLabel(f, null);
    }

    /** Label with real dimensions and the total (video+audio) size. */
    public static String qualityLabel(StreamFormat f, StreamFormat audio) {
        StringBuilder sb = new StringBuilder();
        if (f.height >= 4320) {
            sb.append(f.height).append("p (8K)");
        } else if (f.height >= 2160) {
            sb.append(f.height).append("p (4K)");
        } else if (f.height >= 1440) {
            sb.append(f.height).append("p (2K)");
        } else {
            sb.append(f.height).append("p");
        }
        if (f.fps > 30) {
            sb.append(f.fps);
        }
        if (isHdr(f)) {
            sb.append(" HDR");
        }
        if (f.width > 0 && f.height > 0) {
            sb.append("  ").append(f.width).append("x").append(f.height);
        }
        long total = f.contentLength
                + (audio != null && !f.hasAudio ? audio.contentLength : 0);
        if (total > 0) {
            sb.append("  -  ").append(formatBytes(total));
        }
        return sb.toString();
    }

    /**
     * Queues a download; {@code video} null means audio-only, a
     * progressive {@code video} (hasAudio) downloads as one file.
     * Jobs run one at a time in order; start is atomic, so two taps
     * can never spawn two workers. Returns false only when the queue
     * is full or there is nothing to download. The foreground service
     * is started here (and again harmlessly by callers) so queued and
     * clip jobs are covered too.
     */
    public static boolean start(Context context, String videoId,
                                String rawTitle, StreamFormat video,
                                StreamFormat audio) {
        return start(context, videoId, rawTitle, video, audio, null, null);
    }

    /**
     * Multi-audio + subtitle download: {@code audios} are muxed as
     * alternate tracks into the one MP4 (first = primary language),
     * {@code subtitle} (may be null) is saved as a .srt beside it.
     * With a progressive {@code video} the extra audios replace its
     * built-in track in the mux, so callers should pass an adaptive
     * video rung when several languages are chosen.
     */
    public static boolean startMulti(Context context, String videoId,
                                     String rawTitle, StreamFormat video,
                                     List<StreamFormat> audios,
                                     CaptionTrack subtitle) {
        if (audios == null || audios.isEmpty()) {
            return start(context, videoId, rawTitle, video, null,
                    null, subtitle);
        }
        if (video == null && audios.size() > 1) {
            // No video track to alternate under: each language is
            // its own audio file, queued in order.
            boolean started = start(context, videoId, rawTitle, null,
                    audios.get(0), null, subtitle);
            for (int i = 1; i < audios.size(); i++) {
                StreamFormat extra = audios.get(i);
                String label = extra.audioLabel == null
                        || extra.audioLabel.isEmpty()
                        ? String.valueOf(extra.audioLanguage())
                        : extra.audioLabel;
                started = start(context, videoId,
                        rawTitle + " [" + label + "]", null, extra,
                        null, null) || started;
            }
            return started;
        }
        List<StreamFormat> extras = audios.size() > 1
                ? new ArrayList<StreamFormat>(
                        audios.subList(1, audios.size()))
                : null;
        return start(context, videoId, rawTitle, video, audios.get(0),
                extras, subtitle);
    }

    /** Subtitle file only, as .srt in the download folder. */
    public static boolean startSubtitle(Context context, String videoId,
                                        String rawTitle,
                                        CaptionTrack subtitle) {
        if (subtitle == null || subtitle.baseUrl == null) {
            lastStatus = "No subtitle track for this video.";
            return false;
        }
        Job job = new Job();
        job.app = context.getApplicationContext();
        job.videoId = videoId;
        job.title = rawTitle;
        job.subtitle = subtitle;
        job.subtitleOnly = true;
        return enqueue(job);
    }

    private static boolean start(Context context, String videoId,
                                 String rawTitle, StreamFormat video,
                                 StreamFormat audio,
                                 List<StreamFormat> extraAudios,
                                 CaptionTrack subtitle) {
        if (video == null && audio == null && subtitle == null) {
            lastStatus = "No downloadable stream for this video.";
            return false;
        }
        Job job = new Job();
        job.app = context.getApplicationContext();
        job.videoId = videoId;
        job.title = rawTitle;
        job.video = video;
        // A progressive file already carries sound; extra languages
        // still mux in, so only drop the primary when nothing extra.
        job.audio = video != null && video.hasAudio
                && (extraAudios == null || extraAudios.isEmpty())
                ? null : audio;
        if (extraAudios != null) {
            for (StreamFormat extra : extraAudios) {
                if (extra != null && extra != job.audio) {
                    job.extraAudios.add(extra);
                }
            }
        }
        job.subtitle = subtitle;
        return enqueue(job);
    }

    private static boolean enqueue(Job job) {
        boolean spawn;
        synchronized (Downloader.class) {
            if (queue.size() >= MAX_QUEUE) {
                lastStatus = "Download queue is full ("
                        + MAX_QUEUE + " waiting).";
                return false;
            }
            queue.add(job);
            spawn = !running;
            running = true;
        }
        startServiceQuietly(job.app);
        if (spawn) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    workerLoop();
                }
            }, "lite-download").start();
        } else {
            progress(lastPercent, "Queued (" + queuedCount()
                    + " waiting). Current: " + lastStatus);
        }
        return true;
    }

    private static void startServiceQuietly(Context app) {
        try {
            android.content.Intent intent = new android.content.Intent()
                    .setClassName(app,
                            "io.github.shivytyahoo.youglidetube.lite"
                                    + ".DownloadService");
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(intent);
            } else {
                app.startService(intent);
            }
        } catch (Exception e) {
            Diagnostics.log("Download service start failed: "
                    + e.getMessage());
        }
    }

    private static void workerLoop() {
        while (true) {
            Job job;
            synchronized (Downloader.class) {
                job = queue.poll();
                if (job == null) {
                    running = false;
                    paused = false;
                    return;
                }
            }
            paused = false;
            cancelled = false;
            refreshed = null;
            lastSpeedBps = 0;
            lastEtaSeconds = -1;
            try {
                // A clip shares the muxer and bandwidth; wait for it.
                while (DownloadsStore.isClipRunning() && !cancelled) {
                    Thread.sleep(400);
                }
                if (cancelled) {
                    throw new IOException("Cancelled");
                }
                runJob(job);
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Download failed"
                        : e.getMessage();
                if ("Cancelled".equals(message) || cancelled) {
                    done(false, "Download cancelled. Finished parts are kept, "
                            + "so starting again resumes.");
                } else {
                    done(false, "Failed: " + message);
                }
            }
        }
    }

    private static void runJob(Job job) throws Exception {
        Context app = job.app;
        String videoId = job.videoId;
        StreamFormat video = job.video;
        StreamFormat audio = job.audio;
        String title = sanitizeTitle(job.title);
        if (job.subtitleOnly) {
            progress(10, "Downloading subtitles...");
            Published sub = publishSubtitle(app, title, job.subtitle);
            try {
                DownloadsStore.registerCompleted(app, videoId, title,
                        sub.name, "application/x-subrip",
                        subtitleBytes, 0, subtitleLabel(job.subtitle),
                        DownloadsStore.KIND_SUBTITLE, sub.uri);
            } catch (Exception ignored) {
            }
            done(true, "Done. Saved to " + sub.label);
            return;
        }
        File jobsRoot = new File(app.getFilesDir(), "jobs");
        StringBuilder keyExtra = new StringBuilder();
        for (StreamFormat extra : job.extraAudios) {
            keyExtra.append('-').append(extra.itag).append('_')
                    .append(extra.audioLanguage() == null ? ""
                            : extra.audioLanguage());
        }
        String jobKey = videoId + "-" + (video == null ? 0 : video.itag)
                + "-" + (audio == null ? 0 : audio.itag) + keyExtra;
        File jobDir = new File(jobsRoot, jobKey);
        //noinspection ResultOfMethodCallIgnored
        jobDir.mkdirs();

        File finalFile;
        String extension;
        String mime;
        if (video != null && video.hasAudio && job.extraAudios.isEmpty()) {
            // Progressive single file: already has sound, publish as-is.
            File videoFile = new File(jobDir, "video.part");
            downloadTrack(video, videoId, videoFile, "Downloading video", 0, 100);
            finalFile = videoFile;
            boolean webm = video.containerMime != null
                    && video.containerMime.contains("webm");
            extension = webm ? "webm" : "mp4";
            mime = webm ? "video/webm" : "video/mp4";
        } else if (video == null) {
            // Audio only.
            File audioFile = new File(jobDir, "audio.part");
            downloadTrack(audio, videoId, audioFile, "Downloading audio", 0, 100);
            finalFile = audioFile;
            extension = audio.codec != null && audio.codec.startsWith("mp4a")
                    ? "m4a" : "webm";
            mime = "m4a".equals(extension) ? "audio/mp4" : "audio/webm";
        } else if (audio == null && job.extraAudios.isEmpty()) {
            File videoFile = new File(jobDir, "video.part");
            downloadTrack(video, videoId, videoFile, "Downloading video", 0, 100);
            finalFile = videoFile;
            extension = "mp4";
            mime = "video/mp4";
        } else {
            File videoFile = new File(jobDir, "video.part");
            File audioFile = new File(jobDir, "audio.part");
            File mp4 = new File(jobDir, "video.mp4");
            File mergedMarker = new File(jobDir, "merged.ok");
            if (!mergedFileReady(mp4, mergedMarker)) {
                boolean multi = !job.extraAudios.isEmpty();
                downloadTrack(video, videoId, videoFile, "Downloading video",
                        0, multi ? 70 : 88);
                downloadTrack(audio, videoId, audioFile,
                        "Downloading audio"
                                + (audio.audioLabel == null ? ""
                                        : " (" + audio.audioLabel + ")"),
                        multi ? 70 : 88, multi ? 78 : 94);
                List<File> audioFiles = new ArrayList<File>();
                List<String> languages = new ArrayList<String>();
                List<String> labels = new ArrayList<String>();
                audioFiles.add(audioFile);
                languages.add(audio.audioLanguage());
                labels.add(audio.audioLabel);
                for (int i = 0; i < job.extraAudios.size(); i++) {
                    StreamFormat extra = job.extraAudios.get(i);
                    File extraFile = new File(jobDir,
                            "audio" + (i + 2) + ".part");
                    int from = 78 + i * 14 / job.extraAudios.size();
                    int to = 78 + (i + 1) * 14 / job.extraAudios.size();
                    downloadTrack(extra, videoId, extraFile,
                            "Downloading audio"
                                    + (extra.audioLabel == null ? ""
                                            : " (" + extra.audioLabel
                                                    + ")"),
                            from, Math.max(from + 1, to));
                    audioFiles.add(extraFile);
                    languages.add(extra.audioLanguage());
                    labels.add(extra.audioLabel);
                }
                progress(94, "Merging video and audio... 0%");
                Thread mergeProgress = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        while (!Thread.currentThread().isInterrupted()) {
                            int pct = 94 + Mp4Muxer.progressPercent * 5 / 100;
                            progress(pct, "Merging video and audio... "
                                    + Mp4Muxer.progressPercent + "%");
                            try {
                                Thread.sleep(500);
                            } catch (InterruptedException e) {
                                return;
                            }
                        }
                    }
                }, "lite-merge-progress");
                mergeProgress.start();
                boolean merged;
                try {
                    merged = Mp4Muxer.mux(videoFile, audioFiles,
                            languages, labels, mp4,
                            new Mp4Muxer.CancelCheck() {
                                @Override
                                public boolean isCancelled() {
                                    return cancelled;
                                }
                            });
                } catch (Throwable t) {
                    merged = false;
                } finally {
                    mergeProgress.interrupt();
                }
                if (cancelled) {
                    throw new IOException("Cancelled");
                }
                if (!merged) {
                    // Single merged MP4 or nothing: never separate
                    // files, never MKV. Parts stay for the retry.
                    throw new IOException("Merge failed (" + Mp4Muxer.lastError
                            + "). Parts are kept; try again.");
                }
                writeMarker(mergedMarker, mp4.length());
            }
            // Parts are deleted only after publish confirms below, so
            // a failed save never forces a re-download.
            finalFile = mp4;
            extension = "mp4";
            mime = "video/mp4";
        }

        progress(99, "Saving...");
        Published published = publish(app, finalFile,
                title + "." + extension, mime);
        String subtitleNote = "";
        if (job.subtitle != null) {
            try {
                Published sub = publishSubtitle(app, title, job.subtitle);
                DownloadsStore.registerCompleted(app, videoId, title,
                        sub.name, "application/x-subrip", subtitleBytes,
                        0, subtitleLabel(job.subtitle),
                        DownloadsStore.KIND_SUBTITLE, sub.uri);
                subtitleNote = " Subtitles saved as " + sub.name + ".";
            } catch (Exception e) {
                // The video is saved; a subtitle failure must not
                // turn the whole download into a failure.
                subtitleNote = " Subtitles could not be saved ("
                        + e.getMessage() + ").";
                Diagnostics.log("Subtitle save failed: " + e.getMessage());
            }
        }
        try {
            DownloadsStore.registerCompleted(app, videoId, title,
                    published.name, mime, finalFile.length(),
                    video == null ? 0 : video.height,
                    audioLabelList(job),
                    video == null ? DownloadsStore.KIND_AUDIO
                            : DownloadsStore.KIND_VIDEO, published.uri);
        } catch (Exception ignored) {
        }
        // Publish confirmed and registered: now the parts can go.
        deleteRecursively(jobDir);
        done(true, "Done. Saved to " + published.label + subtitleNote);
    }

    private static boolean mergedFileReady(File mp4, File marker) {
        try {
            if (!mp4.isFile() || mp4.length() <= 0 || !marker.isFile()) {
                return false;
            }
            byte[] raw = new byte[32];
            java.io.FileInputStream in = new java.io.FileInputStream(marker);
            int n = in.read(raw);
            in.close();
            return n > 0 && Long.parseLong(
                    new String(raw, 0, n, "UTF-8").trim()) == mp4.length();
        } catch (Exception e) {
            return false;
        }
    }

    private static void writeMarker(File marker, long size) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(marker);
            out.write(String.valueOf(size).getBytes("UTF-8"));
            out.getFD().sync();
            out.close();
        } catch (Exception ignored) {
        }
    }

    /**
     * Downloads one track with the 403 ladder: same-itag alternates from
     * other clients, then one shared re-extract for fresh URLs. The
     * partial file survives across attempts, so resume continues at the
     * same byte on whichever source answers.
     */
    private static void downloadTrack(StreamFormat format, String videoId, File output,
                                      String label, int percentFrom, int percentTo)
            throws Exception {
        List<StreamFormat> attempts = new ArrayList<StreamFormat>();
        attempts.add(format);
        attempts.addAll(format.alternates);
        Exception lastError = null;
        int sourceNumber = 0;
        for (int round = 0; round < 2; round++) {
            for (StreamFormat attempt : attempts) {
                if (cancelled) {
                    throw new IOException("Cancelled");
                }
                sourceNumber++;
                if (sourceNumber > 1) {
                    progress(lastPercent, label + ": source refused, trying another...");
                }
                try {
                    downloadChunked(attempt, output, label, percentFrom, percentTo);
                    return;
                } catch (Exception e) {
                    if (cancelled || "Cancelled".equals(e.getMessage())) {
                        throw new IOException("Cancelled");
                    }
                    if (!isHttp403(e)) {
                        throw e;
                    }
                    lastError = e;
                }
            }
            if (round == 0 && videoId != null) {
                if (refreshed == null) {
                    progress(lastPercent, label + ": refreshing stream links...");
                    try {
                        refreshed = InnerTube.extractAllSync(videoId);
                    } catch (Exception e) {
                        if (cancelled) {
                            throw new IOException("Cancelled");
                        }
                        break;
                    }
                }
                StreamFormat fresh = null;
                for (StreamFormat f : refreshed.adaptive) {
                    // Multi-audio rungs share an itag across languages;
                    // refreshing to another language would mux the
                    // wrong track under this one's label.
                    if (f.itag == format.itag
                            && java.util.Objects.equals(
                                    f.audioTrackId, format.audioTrackId)) {
                        fresh = f;
                        break;
                    }
                }
                if (fresh == null) {
                    for (StreamFormat f : refreshed.adaptive) {
                        if (f.itag == format.itag && !format.hasAudio) {
                            fresh = f;
                            break;
                        }
                    }
                }
                if (fresh == null) {
                    break;
                }
                attempts = new ArrayList<StreamFormat>();
                attempts.add(fresh);
                attempts.addAll(fresh.alternates);
            }
        }
        throw lastError != null ? new IOException(
                "Every source for this track was refused (HTTP 403), including "
                        + "after refreshing the links. Try again in a few minutes.")
                : new IOException("Download failed");
    }

    /**
     * 10 MB ranged chunks; resume continues from the partial file size.
     * Every chunk is validated: a 206 must carry a Content-Range that
     * starts exactly where we asked, the byte count must match the
     * range, short reads retry the remainder, and the part file is
     * renamed only when its size equals the known total exactly. An
     * incomplete file is never presented as finished.
     */
    private static void downloadChunked(StreamFormat format, File output,
                                        String label, int percentFrom,
                                        int percentTo) throws Exception {
        File part = new File(output.getAbsolutePath() + ".part");
        long total = format.contentLength > 0 ? format.contentLength : -1;
        // A finished output from an earlier attempt needs no network.
        if (total > 0 && output.isFile() && output.length() == total) {
            progress(percentTo, label + "... 100%");
            return;
        }
        if (output.isFile() && !part.exists()) {
            // Interrupted after rename but before publish, or a partial
            // under the final name: resume from it as the part file.
            //noinspection ResultOfMethodCallIgnored
            output.renameTo(part);
        }
        long done = part.exists() ? part.length() : 0;
        if (total > 0 && done > total) {
            // Stale part from a different encode: start clean.
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            done = 0;
        }
        if (total > 0 && done == total) {
            renamePart(part, output);
            progress(percentTo, label + "... 100%");
            return;
        }
        long chunkSize = 10L * 1024 * 1024;
        int stalls = 0;
        long sampleBytes = done;
        long sampleMs = System.currentTimeMillis();
        java.io.FileOutputStream out =
                new java.io.FileOutputStream(part, true);
        try {
            while (total < 0 || done < total) {
                awaitGate();
                long wantEnd = total > 0
                        ? Math.min(done + chunkSize - 1, total - 1)
                        : done + chunkSize - 1;
                HttpURLConnection conn = (HttpURLConnection)
                        new URL(format.url).openConnection(Settings.proxy());
                activeConnection = conn;
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(true);
                if (format.clientUserAgent != null) {
                    conn.setRequestProperty("User-Agent",
                            format.clientUserAgent);
                }
                conn.setRequestProperty("Range",
                        "bytes=" + done + "-" + wantEnd);
                long chunkStart = done;
                try {
                    int code = conn.getResponseCode();
                    if (code < 200 || code >= 300) {
                        throw new IOException("HTTP " + code);
                    }
                    long expected;
                    if (code == 200) {
                        // Range ignored: body is the whole file. Only
                        // usable by restarting from byte 0.
                        long length = conn.getContentLengthLong();
                        if (done > 0) {
                            out.close();
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            out = new java.io.FileOutputStream(part, false);
                            done = 0;
                            chunkStart = 0;
                        }
                        if (length > 0) {
                            if (total > 0 && length != total) {
                                throw new IOException("Source size changed ("
                                        + length + " != " + total + ")");
                            }
                            total = length;
                        }
                        expected = total > 0 ? total : -1;
                    } else {
                        long[] range = parseContentRange(
                                conn.getHeaderField("Content-Range"));
                        if (range == null) {
                            throw new IOException(
                                    "Missing Content-Range from source");
                        }
                        if (range[0] != done || range[1] < range[0]
                                || range[1] > wantEnd) {
                            throw new IOException("Content-Range mismatch: "
                                    + range[0] + "-" + range[1]
                                    + " for request " + done + "-" + wantEnd);
                        }
                        if (range[2] > 0) {
                            if (total > 0 && range[2] != total) {
                                throw new IOException("Source size changed ("
                                        + range[2] + " != " + total + ")");
                            }
                            total = range[2];
                        }
                        expected = range[1] - range[0] + 1;
                        long length = conn.getContentLengthLong();
                        if (length > 0 && length != expected) {
                            throw new IOException("Chunk length mismatch: "
                                    + length + " != " + expected);
                        }
                    }
                    InputStream in = conn.getInputStream();
                    byte[] buf = new byte[65536];
                    long chunkBytes = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancelled) {
                            throw new IOException("Cancelled");
                        }
                        if (expected > 0 && chunkBytes + n > expected) {
                            throw new IOException(
                                    "Source sent more than the range asked");
                        }
                        out.write(buf, 0, n);
                        done += n;
                        chunkBytes += n;
                        long now = System.currentTimeMillis();
                        if (now - sampleMs >= 500) {
                            long bps = (done - sampleBytes) * 1000L
                                    / Math.max(1, now - sampleMs);
                            lastSpeedBps = lastSpeedBps == 0 ? bps
                                    : (lastSpeedBps * 2 + bps) / 3;
                            lastEtaSeconds = total > 0 && lastSpeedBps > 0
                                    ? (total - done) / lastSpeedBps : -1;
                            sampleBytes = done;
                            sampleMs = now;
                            int pct = total > 0
                                    ? percentFrom + (int) ((percentTo
                                            - percentFrom) * done / total)
                                    : percentFrom;
                            progress(pct, label + "... "
                                    + (total > 0
                                            ? (done * 100 / total) + "%  -  "
                                            : "")
                                    + formatBytes(done)
                                    + (total > 0
                                            ? " / " + formatBytes(total) : "")
                                    + speedSuffix());
                        }
                    }
                    in.close();
                    out.flush();
                    if (cancelled) {
                        throw new IOException("Cancelled");
                    }
                    if (expected > 0 && chunkBytes < expected) {
                        // Short chunk: keep the bytes, retry the rest.
                        if (++stalls > 6) {
                            throw new IOException("Download stalled at "
                                    + formatBytes(done) + " of "
                                    + formatBytes(total)
                                    + ". Parts are kept; try again.");
                        }
                        Thread.sleep(Math.min(4000, 500L * stalls));
                        continue;
                    }
                    if (chunkBytes == 0) {
                        if (++stalls > 6) {
                            throw new IOException(
                                    "Source sent no data. Parts are kept.");
                        }
                        continue;
                    }
                    stalls = 0;
                    if (total < 0) {
                        // No size anywhere and the body ended: that was
                        // the whole file.
                        total = done;
                    }
                } catch (IOException e) {
                    if (cancelled || "Cancelled".equals(e.getMessage())) {
                        throw new IOException("Cancelled");
                    }
                    if (paused) {
                        // Pause dropped the socket on purpose.
                        out.flush();
                        awaitGate();
                        sampleBytes = done;
                        sampleMs = System.currentTimeMillis();
                        continue;
                    }
                    if (e.getMessage() != null
                            && e.getMessage().startsWith("HTTP ")) {
                        throw e;
                    }
                    // Mid-chunk network drop: bytes on disk are kept,
                    // retry from the same byte a few times.
                    out.flush();
                    if (done == chunkStart && ++stalls > 6) {
                        throw e;
                    }
                    if (done > chunkStart) {
                        stalls = 0;
                    }
                    Thread.sleep(700);
                } finally {
                    if (activeConnection == conn) {
                        activeConnection = null;
                    }
                    conn.disconnect();
                }
            }
            out.flush();
            out.getFD().sync();
        } finally {
            out.close();
        }
        if (total <= 0 || done != total || part.length() != total) {
            throw new IOException("Incomplete download (" + done + " of "
                    + total + " bytes). Parts are kept; try again.");
        }
        renamePart(part, output);
        progress(percentTo, label + "... 100%");
    }

    private static String speedSuffix() {
        if (lastSpeedBps <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder("  -  ");
        sb.append(formatBytes(lastSpeedBps)).append("/s");
        if (lastEtaSeconds >= 0) {
            sb.append("  -  ").append(lastEtaSeconds < 60
                    ? lastEtaSeconds + "s left"
                    : (lastEtaSeconds / 60) + "m "
                            + (lastEtaSeconds % 60) + "s left");
        }
        return sb.toString();
    }

    /** Parses "bytes start-end/total" (total may be *); null if invalid. */
    static long[] parseContentRange(String header) {
        if (header == null) {
            return null;
        }
        try {
            String value = header.trim().toLowerCase(Locale.US);
            if (!value.startsWith("bytes ")) {
                return null;
            }
            value = value.substring(6).trim();
            int dash = value.indexOf('-');
            int slash = value.indexOf('/');
            if (dash <= 0 || slash <= dash) {
                return null;
            }
            long start = Long.parseLong(value.substring(0, dash).trim());
            long end = Long.parseLong(
                    value.substring(dash + 1, slash).trim());
            String totalText = value.substring(slash + 1).trim();
            long total = "*".equals(totalText) ? -1
                    : Long.parseLong(totalText);
            if (start < 0 || end < start || (total > 0 && end >= total)) {
                return null;
            }
            return new long[]{start, end, total};
        } catch (Exception e) {
            return null;
        }
    }

    private static void renamePart(File part, File output) throws IOException {
        if (output.exists()) {
            //noinspection ResultOfMethodCallIgnored
            output.delete();
        }
        if (!part.renameTo(output)) {
            throw new IOException("Cannot save downloaded file");
        }
    }

    private static void awaitGate() throws IOException {
        while (paused && !cancelled) {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Cancelled");
            }
        }
        if (cancelled) {
            throw new IOException("Cancelled");
        }
    }

    private static boolean isHttp403(Exception e) {
        String message = e.getMessage();
        return message != null && message.contains("HTTP 403");
    }

    // --------------------------------------------------------------- publish


    private static String audioLabelList(Job job) {
        StringBuilder sb = new StringBuilder();
        if (job.audio != null && job.audio.audioLabel != null) {
            sb.append(job.audio.audioLabel);
        }
        for (StreamFormat extra : job.extraAudios) {
            if (extra.audioLabel != null && !extra.audioLabel.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(" + ");
                }
                sb.append(extra.audioLabel);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String subtitleLabel(CaptionTrack track) {
        if (track == null) {
            return "";
        }
        String name = track.name == null ? "" : track.name;
        String code = track.languageCode == null ? "" : track.languageCode;
        return name.isEmpty() ? code : name;
    }

    /**
     * Fetches one timedtext track and publishes it as SubRip beside
     * the video: "<title>.<lang>.srt" in the same folder, so players
     * that auto-load sidecar subtitles find it.
     */
    private static Published publishSubtitle(Context app, String title,
                                             CaptionTrack track)
            throws Exception {
        String url = track.baseUrl;
        if (url == null || url.isEmpty()) {
            throw new IOException("no subtitle URL");
        }
        if (!url.contains("fmt=")) {
            url += "&fmt=json3";
        }
        String body = new String(Http.getBytes(url,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                        + "AppleWebKit/537.36 (KHTML, like Gecko) "
                        + "Chrome/131.0.0.0 Safari/537.36"),
                java.nio.charset.StandardCharsets.UTF_8);
        org.json.JSONArray events =
                new org.json.JSONObject(body).optJSONArray("events");
        List<Models.Cue> cues = new ArrayList<Models.Cue>();
        if (events != null) {
            for (int i = 0; i < events.length(); i++) {
                org.json.JSONObject event = events.optJSONObject(i);
                org.json.JSONArray segs = event == null ? null
                        : event.optJSONArray("segs");
                if (segs == null) {
                    continue;
                }
                StringBuilder text = new StringBuilder();
                for (int j = 0; j < segs.length(); j++) {
                    org.json.JSONObject seg = segs.optJSONObject(j);
                    if (seg != null) {
                        text.append(seg.optString("utf8"));
                    }
                }
                String line = text.toString().trim();
                if (line.isEmpty()) {
                    continue;
                }
                Models.Cue cue = new Models.Cue();
                cue.startMs = event.optLong("tStartMs");
                long dur = event.optLong("dDurMs");
                cue.endMs = cue.startMs + (dur > 0 ? dur : 3000);
                cue.text = line;
                cues.add(cue);
            }
        }
        String srt = DiscoveryApi.srtFromCues(cues);
        if (srt.trim().isEmpty()) {
            throw new IOException("no subtitle lines returned");
        }
        File temp = new File(app.getCacheDir(),
                "subtitle-" + System.currentTimeMillis() + ".srt");
        java.io.FileOutputStream out = new java.io.FileOutputStream(temp);
        try {
            byte[] bytes = srt.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8);
            out.write(bytes);
            subtitleBytes = bytes.length;
        } finally {
            out.close();
        }
        try {
            String lang = track.languageCode == null
                    || track.languageCode.isEmpty()
                    ? "sub" : track.languageCode.replaceAll(
                            "[^A-Za-z0-9-]", "");
            try {
                return publish(app, temp, title + "." + lang + ".srt",
                        "application/x-subrip");
            } catch (IOException e) {
                // Some MediaStore providers refuse the subrip mime;
                // the file content is what players read.
                return publish(app, temp, title + "." + lang + ".srt",
                        "text/plain");
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    /** A confirmed publish: real URI + real (possibly renamed) name. */
    static final class Published {
        String uri = "";
        String name = "";
        String label = "";
    }

    /**
     * Saves to the user-chosen folder when set, else
     * Downloads/YouGlideTubeLite. A publish either confirms with the
     * real URI/name the provider assigned, or removes the partial /
     * pending row it created and throws - a half-copied file is never
     * left listed as a download. Job parts stay on disk until this
     * returns, so a failed save retries without re-downloading.
     */
    static Published publish(Context app, File file, String displayName,
                             String mime) throws IOException {
        SharedPreferences prefs = app.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE);
        String treeUri = prefs.getString(PREF_FOLDER_URI, null);
        if (treeUri != null) {
            try {
                return publishToChosenFolder(app, file, displayName, mime,
                        Uri.parse(treeUri), prefs);
            } catch (Exception e) {
                if (cancelled) {
                    throw new IOException("Cancelled");
                }
                Diagnostics.log("Chosen-folder publish failed, using "
                        + "Downloads: " + e.getMessage());
            }
        }
        return publishToDownloads(app, file, displayName, mime);
    }

    private static Published publishToChosenFolder(
            Context app, File file, String displayName, String mime,
            Uri treeUri, SharedPreferences prefs) throws IOException {
        ContentResolver resolver = app.getContentResolver();
        String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, treeDocId);
        Uri doc = DocumentsContract.createDocument(
                resolver, parent, mime, displayName);
        if (doc == null) {
            throw new IOException("Could not create file in chosen folder");
        }
        try {
            OutputStream out = resolver.openOutputStream(doc);
            if (out == null) {
                throw new IOException(
                        "Could not open chosen folder file for writing");
            }
            long copied = copyFile(file, out);
            if (copied != file.length()) {
                throw new IOException("Save incomplete (" + copied
                        + " of " + file.length() + " bytes)");
            }
        } catch (IOException e) {
            try {
                DocumentsContract.deleteDocument(resolver, doc);
            } catch (Exception ignored) {
            }
            throw e;
        }
        Published published = new Published();
        published.uri = doc.toString();
        published.name = queryDisplayName(resolver, doc, displayName);
        String folderName = prefs.getString(PREF_FOLDER_NAME, "chosen folder");
        published.label = folderName + "/" + published.name;
        return published;
    }

    private static Published publishToDownloads(
            Context app, File file, String displayName, String mime)
            throws IOException {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            // MediaStore.Downloads needs API 29; on Android 8-9 write to
            // the public Downloads folder directly, never overwriting.
            java.io.File dir = new java.io.File(
                    Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS),
                    "YouGlideTubeLite");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("Could not create Downloads folder");
            }
            java.io.File target = uniqueFile(dir, displayName);
            try {
                long copied = copyFile(file,
                        new java.io.FileOutputStream(target));
                if (copied != file.length()) {
                    throw new IOException("Save incomplete");
                }
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                throw e;
            }
            Published published = new Published();
            published.uri = Uri.fromFile(target).toString();
            published.name = target.getName();
            published.label = "Downloads/YouGlideTubeLite/" + published.name;
            return published;
        }
        ContentResolver resolver = app.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
        values.put(MediaStore.Downloads.MIME_TYPE, mime);
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/YouGlideTubeLite");
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("Could not create file in Downloads");
        }
        try {
            OutputStream out = resolver.openOutputStream(uri);
            if (out == null) {
                throw new IOException(
                        "Could not open Downloads file for writing");
            }
            long copied = copyFile(file, out);
            if (copied != file.length()) {
                throw new IOException("Save incomplete (" + copied
                        + " of " + file.length() + " bytes)");
            }
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) <= 0) {
                throw new IOException("Could not finish Downloads file");
            }
        } catch (IOException e) {
            // Remove the pending/partial row so it never lists.
            try {
                resolver.delete(uri, null, null);
            } catch (Exception ignored) {
            }
            throw e;
        }
        Published published = new Published();
        published.uri = uri.toString();
        published.name = queryDisplayName(resolver, uri, displayName);
        published.label = "Downloads/YouGlideTubeLite/" + published.name;
        return published;
    }

    static String queryDisplayName(ContentResolver resolver, Uri uri,
                                   String fallback) {
        android.database.Cursor cursor = null;
        try {
            cursor = resolver.query(uri,
                    new String[]{MediaStore.MediaColumns.DISPLAY_NAME},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) {
                    return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return fallback;
    }

    static File uniqueFile(File dir, String displayName) {
        File target = new File(dir, displayName);
        if (!target.exists()) {
            return target;
        }
        int dot = displayName.lastIndexOf('.');
        String base = dot > 0 ? displayName.substring(0, dot) : displayName;
        String ext = dot > 0 ? displayName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            target = new File(dir, base + " (" + i + ")" + ext);
            if (!target.exists()) {
                return target;
            }
        }
        return new File(dir, base + " " + System.currentTimeMillis() + ext);
    }

    static long copyFile(File file, OutputStream out) throws IOException {
        InputStream in = new FileInputStream(file);
        long copied = 0;
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                awaitGate();
                out.write(buf, 0, n);
                copied += n;
            }
            out.flush();
            return copied;
        } finally {
            in.close();
            out.close();
        }
    }

    // ---------------------------------------------------------- folder grant

    /**
     * Stores a user-picked download folder. The persistable grant is
     * taken first and the old folder's grant released only after the
     * new one succeeds, so a failed pick never loses the working
     * folder. Returns false when the grant was refused (nothing
     * changed).
     */
    public static boolean setDownloadFolder(Context context, Uri treeUri,
                                            String displayName) {
        if (treeUri == null) {
            return false;
        }
        int flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            context.getContentResolver()
                    .takePersistableUriPermission(treeUri, flags);
        } catch (Exception e) {
            Diagnostics.log("Folder grant refused: " + e.getMessage());
            return false;
        }
        SharedPreferences prefs = context.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        String old = prefs.getString(PREF_FOLDER_URI, null);
        prefs.edit()
                .putString(PREF_FOLDER_URI, treeUri.toString())
                .putString(PREF_FOLDER_NAME,
                        displayName == null || displayName.isEmpty()
                                ? "chosen folder" : displayName)
                .apply();
        if (old != null && !old.equals(treeUri.toString())) {
            releaseGrant(context, Uri.parse(old), flags);
        }
        return true;
    }

    /** Back to Downloads/YouGlideTubeLite; releases the folder grant. */
    public static void resetDownloadFolder(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        String old = prefs.getString(PREF_FOLDER_URI, null);
        prefs.edit().remove(PREF_FOLDER_URI)
                .remove(PREF_FOLDER_NAME).apply();
        if (old != null) {
            releaseGrant(context, Uri.parse(old),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | android.content.Intent
                                    .FLAG_GRANT_WRITE_URI_PERMISSION);
        }
    }

    private static void releaseGrant(Context context, Uri uri, int flags) {
        try {
            context.getContentResolver()
                    .releasePersistableUriPermission(uri, flags);
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------------- helpers

    private static long lastProgressNotifyMs;

    private static void progress(int percent, String status) {
        lastPercent = Math.max(0, Math.min(100, percent));
        lastStatus = status;
        long now = System.currentTimeMillis();
        if (lastPercent < 100 && now - lastProgressNotifyMs < 200) {
            return;
        }
        lastProgressNotifyMs = now;
        notifyProgress(lastPercent, status);
    }

    private static void notifyProgress(int percent, String status) {
        Listener current = listener;
        if (current != null) {
            try {
                current.onProgress(percent, status);
            } catch (Exception ignored) {
            }
        }
        for (Listener extra : extraListeners) {
            if (extra != current) {
                try {
                    extra.onProgress(percent, status);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void done(boolean success, String message) {
        lastStatus = message;
        // A user cancel is not a failure — log it as info so
        // diagnostics do not cry wolf.
        if (!success && message != null
                && message.startsWith("Download cancelled")) {
            Diagnostics.log("Download cancelled by user; "
                    + "partial parts kept for resume");
        } else {
            Diagnostics.log(success ? "Download finished: " + message
                    : "Download failed: " + message);
        }
        if (success) {
            lastPercent = 100;
        }
        Listener current = listener;
        if (current != null) {
            try {
                current.onDone(success, message);
            } catch (Exception ignored) {
            }
        }
        for (Listener extra : extraListeners) {
            if (extra != current) {
                try {
                    extra.onDone(success, message);
                } catch (Exception ignored) {
                }
            }
        }
    }

    static String sanitizeTitle(String raw) {
        String title = raw == null ? "" : raw.trim();
        title = title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ").trim();
        if (title.length() > 90) {
            title = title.substring(0, 90).trim();
        }
        if (title.isEmpty()) {
            title = "YouGlideTube Lite video " + System.currentTimeMillis() / 1000;
        }
        return title;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.US, "%.0f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(Locale.US, "%.1f MB", mb);
        }
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    private static void deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
