package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;

/**
 * Registry + recovery scan for completed downloads, plus clip download
 * and the multi-audio plan.
 *
 * Downloader publishes finished files to the user-chosen SAF folder or
 * to Downloads/YouGlideTubeLite as "<sanitized title>.mp4" (audio-only:
 * .m4a/.webm) but keeps no record of them. This store is that record:
 * a small registry in SharedPreferences (video id, quality, kind) merged
 * with a live scan of both publish locations, so files downloaded before
 * the registry hook existed - or copied back by hand - still list, play,
 * share and delete. Registry metadata wins; scan-only files list with
 * what the filesystem knows. A registry row whose file vanished stays
 * visible as missing until removed, never silently dropped.
 *
 * Clip download fetches only the DASH segments overlapping the requested
 * range: the init+index ranges carry an sidx box mapping segment times
 * to byte ranges (server-proven: segment bytes sum exactly to the
 * content length, segments start with moof at a keyframe), so a clip of
 * a long video downloads megabytes, not the whole file. Boundaries snap
 * to segment edges (video ~5 s, audio ~10 s); the muxer rebases
 * timestamps to the earliest sample. Exact-to-the-second trimming needs
 * a sample filter inside Mp4Muxer.collect(), which this file does not
 * own - see HOOKS-downloads.md. WebM tracks have no sidx, so clips need
 * MP4 video + AAC audio; anything else fails with that reason instead of
 * silently downloading the full file.
 *
 * Multi-audio: Mp4Muxer writes one video + N alternate audio tracks
 * into a single MP4; Downloader.startMulti is the one-file path.
 * planMultiAudio remains for callers that still want the old
 * one-job-per-language split.
 */
public final class DownloadsStore {

    public static final String KIND_VIDEO = "video";
    public static final String KIND_AUDIO = "audio";
    public static final String KIND_CLIP = "clip";
    public static final String KIND_SUBTITLE = "subtitle";

    private static final String PREFS = "lite_downloads";
    private static final String KEY_ENTRIES = "entries";
    private static final int CAP = 500;

    private DownloadsStore() {
    }

    /** One completed (or missing) download. */
    public static final class Entry {
        public String uri = "";        // content:// URI, empty if not found
        public String videoId = "";
        public String title = "";
        public String fileName = "";
        public String mime = "";
        public long sizeBytes;
        public long dateMs;
        public int height;
        public String audioLabel = "";
        public String kind = KIND_VIDEO;
        /** True when the scan found the file on the device. */
        public boolean exists;
        /** True when this row came from the registry (has metadata). */
        public boolean registered;
        /**
         * True when the file was merely found in the download folder
         * with no registry row: it is shown separately and deleting it
         * warns that it may not be a Lite download at all.
         */
        public boolean foundInFolder;

        public boolean isAudio() {
            return KIND_AUDIO.equals(kind) || mime.startsWith("audio/");
        }

        public boolean isSubtitle() {
            return KIND_SUBTITLE.equals(kind)
                    || fileName.toLowerCase(Locale.US).endsWith(".srt");
        }

        public String metaLine() {
            StringBuilder sb = new StringBuilder();
            if (height > 0) {
                sb.append(height).append("p");
            } else if (isSubtitle()) {
                sb.append("Subtitles");
            } else if (KIND_CLIP.equals(kind)) {
                sb.append("Clip");
            } else if (isAudio()) {
                sb.append("Audio");
            }
            if (audioLabel != null && !audioLabel.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append(audioLabel);
            }
            if (sizeBytes > 0) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append(Downloader.formatBytes(sizeBytes));
            }
            if (dateMs > 0) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append(new java.text.SimpleDateFormat("d MMM yyyy",
                        Locale.US).format(new java.util.Date(dateMs)));
            }
            if (!exists) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append("file not found");
            }
            if (foundInFolder) {
                if (sb.length() > 0) {
                    sb.append(" - ");
                }
                sb.append("found in folder");
            }
            return sb.toString();
        }
    }

    // ------------------------------------------------------------ registry

    /**
     * Records a finished download. Call from Downloader's completion path
     * (hook snippet in HOOKS-downloads.md); {@code uri} may be empty, the
     * scan merge then adopts the file by name + size.
     */
    public static synchronized void register(Context context, Entry entry) {
        if (entry == null || entry.fileName == null || entry.fileName.isEmpty()) {
            return;
        }
        List<Entry> entries = registry(context);
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry old = entries.get(i);
            boolean sameUri = !entry.uri.isEmpty() && entry.uri.equals(old.uri);
            boolean sameFile = entry.fileName.equals(old.fileName)
                    && (entry.sizeBytes == 0 || old.sizeBytes == 0
                    || entry.sizeBytes == old.sizeBytes);
            if (sameUri || sameFile) {
                entries.remove(i);
            }
        }
        if (entry.dateMs <= 0) {
            entry.dateMs = System.currentTimeMillis();
        }
        entry.registered = true;
        entries.add(0, entry);
        while (entries.size() > CAP) {
            entries.remove(entries.size() - 1);
        }
        saveRegistry(context, entries);
    }

    /** Convenience for the Downloader completion hook. */
    public static void registerCompleted(Context context, String videoId,
                                         String title, String fileName,
                                         String mime, long sizeBytes,
                                         int height, String audioLabel,
                                         String kind) {
        Entry entry = new Entry();
        entry.videoId = videoId == null ? "" : videoId;
        entry.title = title == null ? "" : title;
        entry.fileName = fileName;
        entry.mime = mime == null ? "" : mime;
        entry.sizeBytes = sizeBytes;
        entry.height = height;
        entry.audioLabel = audioLabel == null ? "" : audioLabel;
        entry.kind = kind == null ? KIND_VIDEO : kind;
        register(context, entry);
    }

    /** As above, with the real published URI and file name. */
    public static void registerCompleted(Context context, String videoId,
                                         String title, String fileName,
                                         String mime, long sizeBytes,
                                         int height, String audioLabel,
                                         String kind, String uri) {
        Entry entry = new Entry();
        entry.uri = uri == null ? "" : uri;
        entry.videoId = videoId == null ? "" : videoId;
        entry.title = title == null ? "" : title;
        entry.fileName = fileName;
        entry.mime = mime == null ? "" : mime;
        entry.sizeBytes = sizeBytes;
        entry.height = height;
        entry.audioLabel = audioLabel == null ? "" : audioLabel;
        entry.kind = kind == null ? KIND_VIDEO : kind;
        register(context, entry);
    }

    public static synchronized void removeFromRegistry(Context context,
                                                       Entry entry) {
        List<Entry> entries = registry(context);
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry old = entries.get(i);
            if ((!entry.uri.isEmpty() && entry.uri.equals(old.uri))
                    || entry.fileName.equals(old.fileName)) {
                entries.remove(i);
            }
        }
        saveRegistry(context, entries);
    }

    private static List<Entry> registry(Context context) {
        List<Entry> entries = new ArrayList<Entry>();
        String raw = prefs(context).getString(KEY_ENTRIES, "");
        if (raw == null || raw.isEmpty()) {
            return entries;
        }
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t", -1);
            if (p.length < 10) {
                continue;
            }
            Entry e = new Entry();
            e.uri = p[0];
            e.videoId = p[1];
            e.title = p[2];
            e.fileName = p[3];
            e.mime = p[4];
            e.sizeBytes = parseLong(p[5]);
            e.dateMs = parseLong(p[6]);
            e.height = (int) parseLong(p[7]);
            e.audioLabel = p[8];
            e.kind = p[9].isEmpty() ? KIND_VIDEO : p[9];
            e.registered = true;
            entries.add(e);
        }
        return entries;
    }

    private static void saveRegistry(Context context, List<Entry> entries) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : entries) {
            sb.append(clean(e.uri)).append('\t')
                    .append(clean(e.videoId)).append('\t')
                    .append(clean(e.title)).append('\t')
                    .append(clean(e.fileName)).append('\t')
                    .append(clean(e.mime)).append('\t')
                    .append(e.sizeBytes).append('\t')
                    .append(e.dateMs).append('\t')
                    .append(e.height).append('\t')
                    .append(clean(e.audioLabel)).append('\t')
                    .append(clean(e.kind)).append('\n');
        }
        prefs(context).edit().putString(KEY_ENTRIES, sb.toString()).apply();
    }

    // ---------------------------------------------------------------- list

    /**
     * Registry merged with a scan of the publish locations, newest first.
     * Touches storage (SAF listing can be slow): call off the UI thread.
     */
    public static List<Entry> list(Context context) {
        List<Entry> scanned = scan(context);
        List<Entry> result = new ArrayList<Entry>();
        boolean[] used = new boolean[scanned.size()];
        java.util.Set<String> seenRegistry = new java.util.HashSet<String>();
        for (Entry reg : registry(context)) {
            // Registry dedupe: one row per URI, else per name+size.
            String dedupeKey = !reg.uri.isEmpty() ? "u:" + reg.uri
                    : "n:" + reg.fileName + "|" + reg.sizeBytes;
            if (!seenRegistry.add(dedupeKey)) {
                continue;
            }
            int match = -1;
            for (int i = 0; i < scanned.size(); i++) {
                if (used[i]) {
                    continue;
                }
                Entry s = scanned.get(i);
                if (!reg.uri.isEmpty() && reg.uri.equals(s.uri)) {
                    match = i;
                    break;
                }
                if (reg.fileName.equals(s.fileName)
                        && (reg.sizeBytes == 0 || s.sizeBytes == 0
                        || reg.sizeBytes == s.sizeBytes)) {
                    match = i;
                    break;
                }
            }
            if (match >= 0) {
                used[match] = true;
                Entry s = scanned.get(match);
                reg.uri = s.uri;
                reg.exists = true;
                if (reg.sizeBytes == 0) {
                    reg.sizeBytes = s.sizeBytes;
                }
                if (reg.mime.isEmpty()) {
                    reg.mime = s.mime;
                }
                if (reg.dateMs == 0) {
                    reg.dateMs = s.dateMs;
                }
            } else {
                reg.exists = false;
            }
            if (reg.title.isEmpty()) {
                reg.title = stripExtension(reg.fileName);
            }
            result.add(reg);
        }
        for (int i = 0; i < scanned.size(); i++) {
            if (!used[i]) {
                Entry s = scanned.get(i);
                s.exists = true;
                // Not in the registry: not proven to be a Lite
                // download. Listed separately as found-in-folder.
                s.foundInFolder = true;
                if (s.title.isEmpty()) {
                    s.title = stripExtension(s.fileName);
                }
                result.add(s);
            }
        }
        Collections.sort(result, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.foundInFolder != b.foundInFolder) {
                    return a.foundInFolder ? 1 : -1;
                }
                return Long.compare(b.dateMs, a.dateMs);
            }
        });
        return result;
    }

    public static long totalBytes(List<Entry> entries) {
        long total = 0;
        for (Entry e : entries) {
            if (e.exists) {
                total += e.sizeBytes;
            }
        }
        return total;
    }

    /** Files in the chosen SAF folder + Downloads/YouGlideTubeLite. */
    public static List<Entry> scan(Context context) {
        List<Entry> raw = new ArrayList<Entry>();
        scanChosenFolder(context, raw);
        scanDownloadsFolder(context, raw);
        // The chosen folder can be Downloads itself: the same file
        // then appears via SAF and via MediaStore. Dedupe by URI and
        // by name+size so it lists (and counts) once.
        List<Entry> out = new ArrayList<Entry>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (Entry e : raw) {
            String byUri = "u:" + e.uri;
            String byName = "n:" + e.fileName + "|" + e.sizeBytes;
            if (seen.contains(byUri)
                    || (e.sizeBytes > 0 && seen.contains(byName))) {
                continue;
            }
            seen.add(byUri);
            if (e.sizeBytes > 0) {
                seen.add(byName);
            }
            out.add(e);
        }
        return out;
    }

    private static void scanChosenFolder(Context context, List<Entry> out) {
        SharedPreferences prefs = context.getSharedPreferences(
                Downloader.PREFS, Context.MODE_PRIVATE);
        String treeUri = prefs.getString(Downloader.PREF_FOLDER_URI, null);
        if (treeUri == null) {
            return;
        }
        Cursor cursor = null;
        try {
            Uri tree = Uri.parse(treeUri);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree));
            cursor = context.getContentResolver().query(children,
                    new String[]{
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED},
                    null, null, null);
            if (cursor == null) {
                return;
            }
            while (cursor.moveToNext()) {
                String docId = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (docId == null || name == null || !isMedia(name, mime)) {
                    continue;
                }
                Entry e = new Entry();
                e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                        .toString();
                e.fileName = name;
                e.mime = mime == null ? mimeForName(name) : mime;
                e.sizeBytes = cursor.isNull(3) ? 0 : cursor.getLong(3);
                e.dateMs = cursor.isNull(4) ? 0 : cursor.getLong(4);
                e.kind = e.mime.startsWith("audio/") ? KIND_AUDIO : KIND_VIDEO;
                out.add(e);
            }
        } catch (Exception e) {
            Diagnostics.log("Downloads scan (chosen folder) failed: "
                    + e.getMessage());
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
    }

    private static void scanDownloadsFolder(Context context, List<Entry> out) {
        if (Build.VERSION.SDK_INT >= 29) {
            Cursor cursor = null;
            try {
                cursor = context.getContentResolver().query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Downloads._ID,
                                MediaStore.Downloads.DISPLAY_NAME,
                                MediaStore.Downloads.MIME_TYPE,
                                MediaStore.Downloads.SIZE,
                                MediaStore.Downloads.DATE_MODIFIED},
                        MediaStore.Downloads.RELATIVE_PATH + " LIKE ?",
                        new String[]{"Download/YouGlideTubeLite%"},
                        MediaStore.Downloads.DATE_MODIFIED + " DESC");
                if (cursor == null) {
                    return;
                }
                while (cursor.moveToNext()) {
                    String name = cursor.getString(1);
                    String mime = cursor.getString(2);
                    if (name == null || !isMedia(name, mime)) {
                        continue;
                    }
                    Entry e = new Entry();
                    e.uri = android.content.ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            cursor.getLong(0)).toString();
                    e.fileName = name;
                    e.mime = mime == null ? mimeForName(name) : mime;
                    e.sizeBytes = cursor.isNull(3) ? 0 : cursor.getLong(3);
                    // DATE_MODIFIED is seconds since epoch.
                    e.dateMs = cursor.isNull(4) ? 0 : cursor.getLong(4) * 1000L;
                    e.kind = e.mime.startsWith("audio/")
                            ? KIND_AUDIO : KIND_VIDEO;
                    out.add(e);
                }
            } catch (Exception e) {
                Diagnostics.log("Downloads scan (Downloads) failed: "
                        + e.getMessage());
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
        } else {
            // API 26-28: no MediaStore.Downloads collection; best-effort
            // direct listing (needs storage permission to see anything).
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "YouGlideTubeLite");
                File[] files = dir.listFiles();
                if (files == null) {
                    return;
                }
                for (File file : files) {
                    if (!file.isFile() || !isMedia(file.getName(), null)) {
                        continue;
                    }
                    Entry e = new Entry();
                    e.uri = Uri.fromFile(file).toString();
                    e.fileName = file.getName();
                    e.mime = mimeForName(file.getName());
                    e.sizeBytes = file.length();
                    e.dateMs = file.lastModified();
                    e.kind = e.mime.startsWith("audio/")
                            ? KIND_AUDIO : KIND_VIDEO;
                    out.add(e);
                }
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Deletes the file (SAF document, MediaStore row or plain file) and
     * its registry row. Returns true when the file is gone.
     */
    public static boolean delete(Context context, Entry entry) {
        boolean gone = !entry.exists || entry.uri.isEmpty();
        if (!gone) {
            Uri uri = Uri.parse(entry.uri);
            try {
                if ("file".equals(uri.getScheme())) {
                    gone = new File(uri.getPath()).delete();
                } else if (DocumentsContract.isDocumentUri(context, uri)) {
                    gone = DocumentsContract.deleteDocument(
                            context.getContentResolver(), uri);
                } else {
                    gone = context.getContentResolver().delete(uri, null, null) > 0;
                }
            } catch (Exception e) {
                Diagnostics.log("Download delete failed: " + e.getMessage());
            }
        }
        if (gone) {
            removeFromRegistry(context, entry);
        }
        return gone;
    }

    // ---------------------------------------------------------- multi-audio

    /** Best audio track per language (AAC first), default language first. */
    public static List<StreamFormat> audioOptions(PlayerResult result) {
        Map<String, StreamFormat> byLanguage =
                new LinkedHashMap<String, StreamFormat>();
        for (StreamFormat f : result.adaptive) {
            if (!f.hasAudio || f.hasVideo) {
                continue;
            }
            String key = f.audioLanguage();
            if (key == null || key.isEmpty()) {
                key = f.audioLabel == null ? "audio" : f.audioLabel;
            }
            StreamFormat current = byLanguage.get(key);
            if (current == null || betterAudio(f, current)) {
                byLanguage.put(key, f);
            }
        }
        List<StreamFormat> options =
                new ArrayList<StreamFormat>(byLanguage.values());
        Collections.sort(options, new Comparator<StreamFormat>() {
            @Override
            public int compare(StreamFormat a, StreamFormat b) {
                if (a.audioIsDefault != b.audioIsDefault) {
                    return a.audioIsDefault ? -1 : 1;
                }
                String la = a.audioLabel == null ? "" : a.audioLabel;
                String lb = b.audioLabel == null ? "" : b.audioLabel;
                return la.compareToIgnoreCase(lb);
            }
        });
        return options;
    }

    private static boolean betterAudio(StreamFormat a, StreamFormat b) {
        boolean aAac = a.codec != null && a.codec.startsWith("mp4a");
        boolean bAac = b.codec != null && b.codec.startsWith("mp4a");
        if (aAac != bAac) {
            return aAac;
        }
        return a.bitrate > b.bitrate;
    }

    /** One sequential download job of a multi-audio plan. */
    public static final class Job {
        public StreamFormat video;   // null = audio-only job
        public StreamFormat audio;
        public String title;         // file title for this job
        public String audioLabel = "";
    }

    /**
     * Legacy split plan: job 1 is the MP4 with the primary (first)
     * language muxed in, each extra language an audio-only job named
     * "Title [Language]". Prefer Downloader.startMulti, which muxes
     * every language into the one MP4 as alternate tracks.
     */
    public static List<Job> planMultiAudio(String title, StreamFormat video,
                                           List<StreamFormat> audios) {
        List<Job> jobs = new ArrayList<Job>();
        if (audios == null || audios.isEmpty()) {
            return jobs;
        }
        for (int i = 0; i < audios.size(); i++) {
            StreamFormat audio = audios.get(i);
            Job job = new Job();
            job.audio = audio;
            job.audioLabel = audio.audioLabel == null ? "" : audio.audioLabel;
            if (i == 0) {
                job.video = video;
                job.title = title;
            } else {
                job.video = null;
                job.title = title + " ["
                        + (job.audioLabel.isEmpty()
                        ? String.valueOf(audio.audioLanguage())
                        : job.audioLabel) + "]";
            }
            jobs.add(job);
        }
        return jobs;
    }

    // --------------------------------------------------------- clip download

    public interface ClipListener {
        void onProgress(int percent, String status);

        /** actualStart/EndMs are the segment-snapped boundaries. */
        void onDone(boolean success, String message,
                    long actualStartMs, long actualEndMs);
    }

    private static volatile boolean clipRunning;
    private static volatile boolean clipPaused;
    private static volatile boolean clipCancelled;
    private static volatile int clipPercent;
    private static volatile String clipStatus = "";
    private static volatile HttpURLConnection activeClipConnection;
    private static final java.util.concurrent.CopyOnWriteArrayList<ClipListener>
            clipListeners =
            new java.util.concurrent.CopyOnWriteArrayList<ClipListener>();

    /** Extra clip listeners (DownloadService, Downloads manager). */
    public static void addClipListener(ClipListener listener) {
        if (listener != null && !clipListeners.contains(listener)) {
            clipListeners.add(listener);
        }
    }

    public static void removeClipListener(ClipListener listener) {
        clipListeners.remove(listener);
    }

    private static void notifyClipProgress(int percent, String status) {
        for (ClipListener listener : clipListeners) {
            try {
                listener.onProgress(percent, status);
            } catch (Exception ignored) {
            }
        }
    }

    private static void notifyClipDone(boolean success, String message,
                                       long startMs, long endMs) {
        for (ClipListener listener : clipListeners) {
            try {
                listener.onDone(success, message, startMs, endMs);
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean isClipRunning() {
        return clipRunning;
    }

    public static boolean isClipPaused() {
        return clipPaused;
    }

    public static int clipPercent() {
        return clipPercent;
    }

    public static String clipStatus() {
        return clipStatus;
    }

    public static void pauseClip() {
        clipPaused = true;
        disconnectClip();
    }

    public static void resumeClip() {
        clipPaused = false;
    }

    public static void cancelClip() {
        clipPaused = false;
        clipCancelled = true;
        disconnectClip();
    }

    private static void disconnectClip() {
        HttpURLConnection conn = activeClipConnection;
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Exception ignored) {
            }
        }
    }

    /** True when this format pair can be clip-downloaded by segments. */
    public static boolean canClip(StreamFormat video, StreamFormat audio) {
        return video != null && audio != null
                && "video/mp4".equals(video.containerMime)
                && "audio/mp4".equals(audio.containerMime)
                && video.initStart >= 0 && video.indexEnd > video.initStart
                && audio.initStart >= 0 && audio.indexEnd > audio.initStart;
    }

    /**
     * The clip rung: highest MP4 video format that can actually clip,
     * not simply the ladder top (an 8K AV1/WebM top rung used to make
     * clips "unavailable" while a 1080p MP4 rung sat below it).
     */
    public static StreamFormat clipVideo(PlayerResult result) {
        StreamFormat audio = clipAudio(result);
        if (audio == null) {
            return null;
        }
        StreamFormat best = null;
        for (StreamFormat f : result.adaptive) {
            if (!canClip(f, audio)) {
                continue;
            }
            if (best == null || f.height > best.height
                    || (f.height == best.height && f.fps > best.fps)
                    || (f.height == best.height && f.fps == best.fps
                            && f.bitrate > best.bitrate)) {
                best = f;
            }
        }
        return best;
    }

    /** Default-language AAC (MP4) audio that can clip, else null. */
    public static StreamFormat clipAudio(PlayerResult result) {
        StreamFormat best = null;
        for (StreamFormat f : result.adaptive) {
            if (!f.hasAudio || f.hasVideo
                    || !"audio/mp4".equals(f.containerMime)
                    || f.initStart < 0 || f.indexEnd <= f.initStart) {
                continue;
            }
            if (best == null || Downloader.betterAudio(f, best)) {
                best = f;
            }
        }
        return best;
    }

    /** True when this result has any clippable MP4+AAC pair. */
    public static boolean canClipResult(PlayerResult result) {
        return clipVideo(result) != null;
    }

    /**
     * Downloads only the segments overlapping [startMs, endMs] of both
     * tracks, muxes one MP4 and publishes it like a normal download
     * (chosen folder or Downloads/YouGlideTubeLite), registered as a
     * clip. Refuses while a normal download runs: both share the muxer
     * progress counter and the same bandwidth.
     */
    public static boolean startClip(final Context context,
                                    final String videoId,
                                    final String rawTitle,
                                    final StreamFormat video,
                                    final StreamFormat audio,
                                    final long startMs, final long endMs,
                                    final ClipListener listener) {
        synchronized (DownloadsStore.class) {
            if (clipRunning || Downloader.isRunning()) {
                return false;
            }
            clipRunning = true;
        }
        clipPaused = false;
        clipCancelled = false;
        clipPercent = 0;
        clipStatus = "Starting clip...";
        final Context app = context.getApplicationContext();
        startServiceQuietly(app);
        new Thread(new Runnable() {
            @Override
            public void run() {
                long actualStart = startMs;
                long actualEnd = endMs;
                try {
                    if (!canClip(video, audio)) {
                        throw new IOException("Clip download needs MP4 video "
                                + "with AAC audio at this quality. Pick another "
                                + "quality, or download the full video.");
                    }
                    if (startMs < 0 || endMs <= startMs) {
                        throw new IOException(
                                "Clip end must be after its start.");
                    }
                    if (endMs - startMs > 30L * 60 * 1000) {
                        throw new IOException("Clips are limited to "
                                + "30 minutes. Download the full video "
                                + "for longer ranges.");
                    }
                    long durationMs = Math.max(video.approxDurationMs,
                            audio.approxDurationMs);
                    if (durationMs > 0 && startMs >= durationMs) {
                        throw new IOException(
                                "That clip range is outside the video.");
                    }
                    // filesDir, not cache: the job (and its resume
                    // state) must survive cache clears and restarts.
                    File dir = new File(new File(app.getFilesDir(),
                            "clip-jobs"), videoId + "-" + video.itag + "-"
                            + audio.itag + "-" + startMs + "-" + endMs);
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    File videoFile = new File(dir, "video.part");
                    File audioFile = new File(dir, "audio.part");
                    long[] videoRange = fetchClipTrack(video, videoFile,
                            startMs, endMs, "Downloading clip video", 0, 70,
                            listener);
                    actualStart = videoRange[0];
                    actualEnd = videoRange[1];
                    fetchClipTrack(audio, audioFile, startMs, endMs,
                            "Downloading clip audio", 70, 90, listener);
                    clipProgress(listener, 92, "Merging clip... 0%");
                    File mp4 = new File(dir, "clip.mp4");
                    Thread mergeProgress = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            while (!Thread.currentThread().isInterrupted()) {
                                clipProgress(listener,
                                        92 + Mp4Muxer.progressPercent * 5 / 100,
                                        "Merging clip... "
                                                + Mp4Muxer.progressPercent
                                                + "%");
                                try {
                                    Thread.sleep(500);
                                } catch (InterruptedException e) {
                                    return;
                                }
                            }
                        }
                    }, "lite-clip-merge-progress");
                    mergeProgress.start();
                    boolean merged;
                    try {
                        merged = Mp4Muxer.mux(videoFile, audioFile, mp4,
                                new Mp4Muxer.CancelCheck() {
                                    @Override
                                    public boolean isCancelled() {
                                        return clipCancelled;
                                    }
                                });
                    } finally {
                        mergeProgress.interrupt();
                    }
                    if (clipCancelled) {
                        throw new IOException("Cancelled");
                    }
                    if (!merged) {
                        throw new IOException("Clip merge failed ("
                                + Mp4Muxer.lastError
                                + "). Parts are kept; try again.");
                    }
                    String title = Downloader.sanitizeTitle(rawTitle)
                            + " (clip " + clock(actualStart)
                            + "-" + clock(actualEnd) + ")";
                    clipProgress(listener, 98, "Saving clip...");
                    Downloader.Published published = Downloader.publish(
                            app, mp4, title + ".mp4", "video/mp4");
                    registerCompleted(app, videoId, title, published.name,
                            "video/mp4", mp4.length(), video.height,
                            audio.audioLabel, KIND_CLIP, published.uri);
                    // Only after publish confirms do the parts go.
                    deleteRecursively(dir);
                    clipProgress(listener, 100,
                            "Done. Saved to " + published.label);
                    if (listener != null) {
                        listener.onDone(true,
                                "Done. Saved to " + published.label,
                                actualStart, actualEnd);
                    }
                    notifyClipDone(true,
                            "Done. Saved to " + published.label,
                            actualStart, actualEnd);
                } catch (Exception e) {
                    String message = e.getMessage() == null
                            ? "Clip download failed" : e.getMessage();
                    if ("Cancelled".equals(message) || clipCancelled) {
                        message = "Clip download cancelled. "
                                + "Parts are kept, so starting again resumes.";
                    }
                    clipStatus = message;
                    Diagnostics.log("Clip download: " + message);
                    if (listener != null) {
                        listener.onDone(false, message,
                                actualStart, actualEnd);
                    }
                    notifyClipDone(false, message, actualStart, actualEnd);
                } finally {
                    clipRunning = false;
                }
            }
        }, "lite-clip-download").start();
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
            Diagnostics.log("Clip service start failed: " + e.getMessage());
        }
    }

    /**
     * Writes init+index+overlapping segments of one track to {@code out}.
     * Returns {actualStartMs, actualEndMs} snapped to segment edges.
     * Same-itag alternates are tried on HTTP 403, like Downloader.
     */
    private static long[] fetchClipTrack(StreamFormat format, File out,
                                         long startMs, long endMs,
                                         String label, int from, int to,
                                         ClipListener listener)
            throws Exception {
        List<StreamFormat> attempts = new ArrayList<StreamFormat>();
        attempts.add(format);
        attempts.addAll(format.alternates);
        Exception last = null;
        for (StreamFormat attempt : attempts) {
            try {
                return fetchClipTrackOnce(attempt, out, startMs, endMs,
                        label, from, to, listener);
            } catch (Exception e) {
                if (clipCancelled || "Cancelled".equals(e.getMessage())) {
                    throw new IOException("Cancelled");
                }
                if (e.getMessage() == null
                        || !e.getMessage().contains("HTTP 403")) {
                    throw e;
                }
                last = e;
            }
        }
        throw last != null ? last : new IOException("Clip source refused.");
    }

    private static long[] fetchClipTrackOnce(StreamFormat format, File out,
                                             long startMs, long endMs,
                                             String label, int from, int to,
                                             ClipListener listener)
            throws Exception {
        byte[] head = fetchRange(format, format.initStart, format.indexEnd);
        Sidx sidx = Sidx.parse(head, format.indexStart - format.initStart);
        if (sidx == null || sidx.refs.isEmpty()) {
            throw new IOException("This stream has no segment index, so a "
                    + "clip cannot be fetched on its own. Download the full "
                    + "video instead.");
        }
        // Segment i covers [segStartMs, segEndMs) at a known byte offset.
        long bytePos = format.indexEnd + 1 + sidx.firstOffset;
        long timeMs = sidx.earliestMs();
        int first = -1;
        int last = -1;
        long firstStartMs = 0;
        long lastEndMs = 0;
        long[] starts = new long[sidx.refs.size()];
        long[] byteStarts = new long[sidx.refs.size()];
        for (int i = 0; i < sidx.refs.size(); i++) {
            long[] ref = sidx.refs.get(i); // size, durationUnits, startsWithKey
            long durMs = ref[1] * 1000L / sidx.timescale;
            starts[i] = timeMs;
            byteStarts[i] = bytePos;
            if (timeMs < endMs && timeMs + durMs > startMs) {
                if (first < 0) {
                    first = i;
                    firstStartMs = timeMs;
                }
                last = i;
                lastEndMs = timeMs + durMs;
            }
            bytePos += ref[0];
            timeMs += durMs;
        }
        if (first < 0) {
            throw new IOException("That clip range is outside the video.");
        }
        // A clip must open on a keyframe segment; walk back if needed.
        while (first > 0 && sidx.refs.get(first)[2] == 0) {
            first--;
            firstStartMs = starts[first];
        }
        long totalBytes = 0;
        for (int i = first; i <= last; i++) {
            totalBytes += sidx.refs.get(i)[0];
        }
        // Resume: a meta sidecar records how many whole segments are
        // already in the file for exactly this range. It is trusted
        // only when the file length matches the expected prefix size.
        File meta = new File(out.getAbsolutePath() + ".meta");
        String metaKey = format.itag + "|" + first + "|" + last + "|"
                + head.length + "|" + totalBytes;
        int resumeFrom = first;
        long doneBytes = 0;
        long expectedLength = head.length;
        int savedSegments = readClipMeta(meta, metaKey);
        if (savedSegments > 0 && out.isFile()) {
            long prefix = head.length;
            for (int i = first; i < first + savedSegments && i <= last; i++) {
                prefix += sidx.refs.get(i)[0];
            }
            if (out.length() == prefix) {
                resumeFrom = Math.min(last + 1, first + savedSegments);
                doneBytes = prefix - head.length;
                expectedLength = prefix;
            }
        }
        boolean append = resumeFrom > first;
        OutputStream fileOut = new FileOutputStream(out, append);
        try {
            if (!append) {
                fileOut.write(head);
            }
            for (int i = resumeFrom; i <= last; i++) {
                long size = sidx.refs.get(i)[0];
                long written = streamRange(format, byteStarts[i],
                        byteStarts[i] + size - 1, fileOut);
                if (written != size) {
                    throw new IOException("Clip segment incomplete ("
                            + written + " of " + size + " bytes)");
                }
                doneBytes += written;
                expectedLength += written;
                fileOut.flush();
                writeClipMeta(meta, metaKey, i - first + 1);
                int pct = from + (int) ((to - from) * doneBytes
                        / Math.max(1, totalBytes));
                clipProgress(listener, pct, label + "... " + pct + "%  -  "
                        + Downloader.formatBytes(doneBytes) + " / "
                        + Downloader.formatBytes(totalBytes));
            }
        } finally {
            fileOut.close();
        }
        if (out.length() != head.length + totalBytes
                || out.length() != expectedLength) {
            throw new IOException("Clip track incomplete. "
                    + "Parts are kept; try again.");
        }
        return new long[]{firstStartMs, lastEndMs};
    }

    /** Parsed sidx box: segment sizes/durations in file order. */
    private static final class Sidx {
        long timescale;
        long earliestPresentationTime;
        long firstOffset;
        final List<long[]> refs = new ArrayList<long[]>();

        long earliestMs() {
            return timescale > 0
                    ? earliestPresentationTime * 1000L / timescale : 0;
        }

        static Sidx parse(byte[] data, long indexOffsetInData) {
            int from = (int) Math.max(0, indexOffsetInData);
            int at = -1;
            for (int i = from; i + 8 <= data.length; i++) {
                if (data[i + 4] == 's' && data[i + 5] == 'i'
                        && data[i + 6] == 'd' && data[i + 7] == 'x') {
                    at = i;
                    break;
                }
            }
            if (at < 0) {
                return null;
            }
            long boxSize = u32(data, at);
            int end = (int) Math.min(data.length, at + boxSize);
            int version = data[at + 8] & 0xFF;
            int p = at + 12;
            if (p + 8 > end) {
                return null;
            }
            Sidx sidx = new Sidx();
            p += 4; // reference_ID
            sidx.timescale = u32(data, p);
            p += 4;
            if (version == 0) {
                if (p + 8 > end) {
                    return null;
                }
                sidx.earliestPresentationTime = u32(data, p);
                sidx.firstOffset = u32(data, p + 4);
                p += 8;
            } else {
                if (p + 16 > end) {
                    return null;
                }
                sidx.earliestPresentationTime = u64(data, p);
                sidx.firstOffset = u64(data, p + 8);
                p += 16;
            }
            if (p + 4 > end) {
                return null;
            }
            p += 2; // reserved
            int count = u16(data, p);
            p += 2;
            for (int i = 0; i < count; i++) {
                if (p + 12 > end) {
                    break;
                }
                long size = u32(data, p) & 0x7FFFFFFFL;
                long duration = u32(data, p + 4);
                long sap = (u32(data, p + 8) >>> 31) & 1L;
                sidx.refs.add(new long[]{size, duration, sap});
                p += 12;
            }
            return sidx.timescale > 0 ? sidx : null;
        }

        private static int u16(byte[] d, int p) {
            return ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF);
        }

        private static long u32(byte[] d, int p) {
            return ((long) (d[p] & 0xFF) << 24)
                    | ((long) (d[p + 1] & 0xFF) << 16)
                    | ((long) (d[p + 2] & 0xFF) << 8)
                    | (d[p + 3] & 0xFF);
        }

        private static long u64(byte[] d, int p) {
            return (u32(d, p) << 32) | u32(d, p + 4);
        }
    }

    private static int readClipMeta(File meta, String expectedKey) {
        try {
            byte[] raw = new byte[256];
            java.io.FileInputStream in = new java.io.FileInputStream(meta);
            int n = in.read(raw);
            in.close();
            if (n <= 0) {
                return 0;
            }
            String text = new String(raw, 0, n, "UTF-8").trim();
            int split = text.lastIndexOf('|');
            if (split < 0 || !expectedKey.equals(text.substring(0, split))) {
                return 0;
            }
            return Math.max(0, Integer.parseInt(text.substring(split + 1)));
        } catch (Exception e) {
            return 0;
        }
    }

    private static void writeClipMeta(File meta, String key, int segments) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(meta);
            out.write((key + "|" + segments).getBytes("UTF-8"));
            out.getFD().sync();
            out.close();
        } catch (Exception ignored) {
        }
    }

    /**
     * Exact ranged fetch into memory (init+index head). A 206 must
     * carry a matching Content-Range; short bodies retry the missing
     * tail; the result is exactly end-start+1 bytes or an error.
     */
    private static byte[] fetchRange(StreamFormat format, long start,
                                     long end) throws IOException {
        long expected = end - start + 1;
        if (expected <= 0 || expected > 4 * 1024 * 1024) {
            throw new IOException("Segment index is unexpectedly large.");
        }
        java.io.ByteArrayOutputStream out =
                new java.io.ByteArrayOutputStream((int) expected);
        int stalls = 0;
        while (out.size() < expected) {
            awaitClipGate();
            long from = start + out.size();
            HttpURLConnection conn = openRange(format, from, end);
            activeClipConnection = conn;
            try {
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                if (code == 200) {
                    if (from != 0) {
                        throw new IOException("The stream source ignored "
                                + "the clip range request. Download the "
                                + "full video instead.");
                    }
                    // Whole file from byte 0: take only the head.
                } else {
                    long[] range = Downloader.parseContentRange(
                            conn.getHeaderField("Content-Range"));
                    if (range == null || range[0] != from
                            || range[1] > end) {
                        throw new IOException(
                                "Content-Range mismatch from source");
                    }
                }
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[16384];
                int n;
                long before = out.size();
                while (out.size() < expected
                        && (n = in.read(buf, 0,
                                (int) Math.min(buf.length,
                                        expected - out.size()))) > 0) {
                    if (clipCancelled) {
                        throw new IOException("Cancelled");
                    }
                    out.write(buf, 0, n);
                }
                in.close();
                if (out.size() == before && ++stalls > 4) {
                    throw new IOException(
                            "Clip index download stalled. Try again.");
                }
                if (out.size() > before) {
                    stalls = 0;
                }
            } catch (IOException e) {
                if (clipCancelled || "Cancelled".equals(e.getMessage())) {
                    throw new IOException("Cancelled");
                }
                if (clipPaused) {
                    awaitClipGate();
                    continue;
                }
                if (e.getMessage() != null
                        && (e.getMessage().startsWith("HTTP ")
                                || e.getMessage().contains("ignored")
                                || e.getMessage().contains("mismatch"))) {
                    throw e;
                }
                if (++stalls > 4) {
                    throw e;
                }
            } finally {
                if (activeClipConnection == conn) {
                    activeClipConnection = null;
                }
                conn.disconnect();
            }
        }
        return out.toByteArray();
    }

    /**
     * Exact ranged fetch to a file: validated Content-Range, short
     * reads retry the remainder, returns exactly end-start+1.
     */
    private static long streamRange(StreamFormat format, long start,
                                    long end, OutputStream out)
            throws IOException {
        long expected = end - start + 1;
        long written = 0;
        int stalls = 0;
        while (written < expected) {
            awaitClipGate();
            long from = start + written;
            HttpURLConnection conn = openRange(format, from, end);
            activeClipConnection = conn;
            try {
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("HTTP " + code);
                }
                if (code == 200) {
                    throw new IOException("The stream source ignored the "
                            + "clip range request. Download the full "
                            + "video instead.");
                }
                long[] range = Downloader.parseContentRange(
                        conn.getHeaderField("Content-Range"));
                if (range == null || range[0] != from || range[1] > end) {
                    throw new IOException(
                            "Content-Range mismatch from source");
                }
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[65536];
                int n;
                long before = written;
                while (written < expected
                        && (n = in.read(buf, 0,
                                (int) Math.min(buf.length,
                                        expected - written))) > 0) {
                    if (clipCancelled) {
                        throw new IOException("Cancelled");
                    }
                    out.write(buf, 0, n);
                    written += n;
                }
                in.close();
                out.flush();
                if (written == before && ++stalls > 4) {
                    throw new IOException(
                            "Clip download stalled. Parts are kept.");
                }
                if (written > before) {
                    stalls = 0;
                }
            } catch (IOException e) {
                if (clipCancelled || "Cancelled".equals(e.getMessage())) {
                    throw new IOException("Cancelled");
                }
                if (clipPaused) {
                    awaitClipGate();
                    continue;
                }
                if (e.getMessage() != null
                        && (e.getMessage().startsWith("HTTP ")
                                || e.getMessage().contains("ignored")
                                || e.getMessage().contains("mismatch"))) {
                    throw e;
                }
                if (++stalls > 4) {
                    throw e;
                }
            } finally {
                if (activeClipConnection == conn) {
                    activeClipConnection = null;
                }
                conn.disconnect();
            }
        }
        return written;
    }

    private static HttpURLConnection openRange(StreamFormat format,
                                               long start, long end)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(format.url).openConnection(Settings.proxy());
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        if (format.clientUserAgent != null) {
            conn.setRequestProperty("User-Agent", format.clientUserAgent);
        }
        conn.setRequestProperty("Range", "bytes=" + start + "-" + end);
        return conn;
    }

    private static void awaitClipGate() throws IOException {
        while (clipPaused && !clipCancelled) {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Cancelled");
            }
        }
        if (clipCancelled) {
            throw new IOException("Cancelled");
        }
    }

    private static void clipProgress(ClipListener listener, int percent,
                                     String status) {
        clipPercent = Math.max(0, Math.min(100, percent));
        clipStatus = status;
        if (listener != null) {
            listener.onProgress(clipPercent, status);
        }
        notifyClipProgress(clipPercent, status);
    }

    // -------------------------------------------------------------- helpers

    private static boolean isMedia(String name, String mime) {
        if (mime != null && (mime.startsWith("video/")
                || mime.startsWith("audio/"))) {
            return true;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".srt")
                || lower.endsWith(".mp4") || lower.endsWith(".m4a")
                || lower.endsWith(".webm") || lower.endsWith(".mkv")
                || lower.endsWith(".mp3") || lower.endsWith(".opus")
                || lower.endsWith(".mov");
    }

    private static String mimeForName(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".srt")) {
            return "application/x-subrip";
        }
        if (lower.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".opus")) {
            return "audio/opus";
        }
        if (lower.endsWith(".webm")) {
            return "video/webm";
        }
        if (lower.endsWith(".mkv")) {
            return "video/x-matroska";
        }
        return "video/mp4";
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String clock(long ms) {
        long seconds = Math.max(0, ms / 1000);
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String clean(String value) {
        return value == null ? ""
                : value.replace('\t', ' ').replace('\n', ' ');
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

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
