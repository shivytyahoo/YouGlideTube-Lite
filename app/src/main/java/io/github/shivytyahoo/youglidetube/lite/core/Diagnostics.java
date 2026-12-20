package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.ActivityManager;
import android.app.UiModeManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.content.res.Configuration;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Local, copyable diagnostics: sign-in steps and crash stack traces,
 * kept in app-private storage so the user can paste the exact failure.
 * Never write tokens, cookies or codes here.
 */
public final class Diagnostics {

    private static final int MAX_BYTES = 64 * 1024;
    private static final int QUEUE_CAP = 512;
    private static final long SYNC_INTERVAL_MS = 30_000L;
    private static volatile Context appContext;
    private static boolean handlerInstalled;

    // Background writer: log() only enqueues (never disk I/O or fsync
    // on the caller's thread, which is often the player/UI thread).
    // One daemon thread batches lines, flushes each batch and fsyncs
    // at most every SYNC_INTERVAL_MS, plus synchronously on crash.
    private static final java.util.concurrent.ArrayBlockingQueue<Object>
            QUEUE = new java.util.concurrent.ArrayBlockingQueue<Object>(QUEUE_CAP);
    private static final Object FILE_LOCK = new Object();
    private static volatile Thread writer;
    private static volatile int generation;
    private static long lastSyncMs;

    private static final class Entry {
        final int gen;
        final String text;
        final java.util.concurrent.CountDownLatch flushed;

        Entry(String text) {
            this.gen = generation;
            this.text = text;
            this.flushed = null;
        }

        Entry(java.util.concurrent.CountDownLatch flushed) {
            this.gen = generation;
            this.text = null;
            this.flushed = flushed;
        }
    }

    private Diagnostics() {
    }

    private static volatile String lastActivity = "unknown";

    public static synchronized void install(Context context) {
        if (context == null) {
            return;
        }
        appContext = context.getApplicationContext();
        ensureWriter();
        lastActivity = context.getClass().getSimpleName();
        if (handlerInstalled) {
            return;
        }
        handlerInstalled = true;
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(
                new Thread.UncaughtExceptionHandler() {
                    @Override
                    public void uncaughtException(Thread thread, Throwable error) {
                        StringWriter writer = new StringWriter();
                        error.printStackTrace(new PrintWriter(writer));
                        // Crash: drain the queue and fsync now, the
                        // process may die before the writer runs.
                        logSync("CRASH in " + lastActivity + " on thread "
                                + thread.getName() + ":\n" + writer, true);
                        if (previous != null) {
                            previous.uncaughtException(thread, error);
                        }
                    }
                });
    }

    /** Enqueue only: safe and cheap from any thread, never blocks. */
    public static void log(String line) {
        if (appContext == null || line == null) {
            return;
        }
        ensureWriter();
        Entry entry = new Entry(stamp() + " " + line + "\n");
        if (!QUEUE.offer(entry)) {
            // Full (writer wedged/slow disk): drop the oldest line,
            // never the newest, and never block the caller.
            QUEUE.poll();
            QUEUE.offer(entry);
        }
    }

    private static String stamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
                .format(new Date());
    }

    private static void ensureWriter() {
        if (writer != null) {
            return;
        }
        synchronized (Diagnostics.class) {
            if (writer != null) {
                return;
            }
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    writerLoop();
                }
            }, "diagnostics-writer");
            thread.setDaemon(true);
            writer = thread;
            thread.start();
        }
    }

    private static void writerLoop() {
        java.util.List<Object> batch = new java.util.ArrayList<Object>();
        while (true) {
            try {
                batch.clear();
                batch.add((Entry) QUEUE.take());
                QUEUE.drainTo(batch, 63);
                StringBuilder text = new StringBuilder();
                java.util.List<java.util.concurrent.CountDownLatch> latches =
                        new java.util.ArrayList<java.util.concurrent.CountDownLatch>();
                for (Object item : batch) {
                    Entry entry = (Entry) item;
                    if (entry.gen != generation) {
                        continue; // cleared after enqueue
                    }
                    if (entry.text != null) {
                        text.append(entry.text);
                    }
                    if (entry.flushed != null) {
                        latches.add(entry.flushed);
                    }
                }
                if (text.length() > 0) {
                    append(text.toString(), false);
                }
                for (java.util.concurrent.CountDownLatch latch : latches) {
                    latch.countDown();
                }
            } catch (InterruptedException e) {
                // Keep writing; only process death stops this thread.
            } catch (Exception ignored) {
            }
        }
    }

    /** Append under FILE_LOCK; fsync only when asked or periodic. */
    private static void append(String text, boolean forceSync) {
        synchronized (FILE_LOCK) {
            if (appContext == null) {
                return;
            }
            try {
                File file = file();
                FileOutputStream out = new FileOutputStream(file, true);
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
                long now = System.currentTimeMillis();
                if (forceSync || now - lastSyncMs >= SYNC_INTERVAL_MS) {
                    try {
                        out.getFD().sync();
                    } catch (Exception ignored) {
                    }
                    lastSyncMs = now;
                }
                out.close();
                if (file.length() > MAX_BYTES) {
                    trimLocked(file);
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** Keep the newest half, aligned to a line boundary. Caller holds FILE_LOCK. */
    private static void trimLocked(File file) {
        try {
            String text = readLocked();
            String trimmed = text.substring(text.length() - MAX_BYTES / 2);
            int newline = trimmed.indexOf('\n');
            if (newline >= 0 && newline + 1 < trimmed.length()) {
                trimmed = trimmed.substring(newline + 1);
            }
            FileOutputStream rewrite = new FileOutputStream(file, false);
            rewrite.write(trimmed.getBytes(StandardCharsets.UTF_8));
            rewrite.close();
        } catch (Exception ignored) {
        }
    }

    /** Synchronous write (crash path): queued lines first, then fsync. */
    private static void logSync(String line, boolean fsync) {
        if (appContext == null || line == null) {
            return;
        }
        StringBuilder pending = new StringBuilder();
        Object item;
        while ((item = QUEUE.poll()) != null) {
            Entry entry = (Entry) item;
            if (entry.gen == generation && entry.text != null) {
                pending.append(entry.text);
            }
            if (entry.flushed != null) {
                entry.flushed.countDown();
            }
        }
        pending.append(stamp()).append(' ').append(line).append('\n');
        append(pending.toString(), fsync);
    }

    /** Wait (bounded) until queued lines are on disk. */
    public static void flush() {
        if (appContext == null || Thread.currentThread() == writer) {
            return;
        }
        ensureWriter();
        java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        if (QUEUE.offer(new Entry(latch))) {
            try {
                latch.await(2, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static String read() {
        if (appContext == null) {
            return "";
        }
        flush();
        synchronized (FILE_LOCK) {
            return readLocked();
        }
    }

    /** Caller holds FILE_LOCK (or is the writer trimming). */
    private static String readLocked() {
        try {
            File file = file();
            if (!file.isFile()) {
                return "";
            }
            // Read the newest MAX_BYTES, not the oldest.
            long skip = Math.max(0L, file.length() - MAX_BYTES);
            FileInputStream in = new FileInputStream(file);
            if (skip > 0) {
                //noinspection ResultOfMethodCallIgnored
                in.skip(skip);
            }
            byte[] bytes = new byte[(int) Math.min(
                    file.length() - skip, MAX_BYTES)];
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            in.close();
            return new String(bytes, 0, read, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * The full copyable report. NEVER empty: header facts first, then
     * crash / sign-in / error sections with explicit "none recorded"
     * lines, so the user always sees something meaningful.
     */
    public static String report(Context context) {
        StringBuilder out = new StringBuilder();
        out.append("YouGlideTube Lite diagnostics\n");
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            out.append("App: ").append(info.versionName)
                    .append(" (").append(info.versionCode).append(")\n");
        } catch (Exception ignored) {
            out.append("App: unknown version\n");
        }
        out.append("Package: ").append(context.getPackageName()).append("\n");
        out.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        out.append("Device: ").append(Build.MANUFACTURER).append(" ")
                .append(Build.MODEL).append("\n");
        UiModeManager uiMode = (UiModeManager) context
                .getSystemService(Context.UI_MODE_SERVICE);
        boolean tv = uiMode != null && uiMode.getCurrentModeType()
                == Configuration.UI_MODE_TYPE_TELEVISION;
        out.append("Form factor: ").append(tv ? "TV" : "Phone").append("\n");
        try {
            ActivityManager manager = (ActivityManager) context
                    .getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(memory);
            out.append("RAM: ").append(memory.availMem / (1024 * 1024))
                    .append(" MB free of ")
                    .append(memory.totalMem / (1024 * 1024)).append(" MB\n");
        } catch (Exception ignored) {
        }

        String log = read();
        StringBuilder crashes = new StringBuilder();
        StringBuilder signIn = new StringBuilder();
        StringBuilder errors = new StringBuilder();
        StringBuilder other = new StringBuilder();
        StringBuilder current = other;
        for (String line : log.split("\n")) {
            if (line.matches("^\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} .*")) {
                String lower = line.toLowerCase(Locale.US);
                if (lower.contains("crash")) {
                    current = crashes;
                } else if (lower.contains("sign-in") || lower.contains("tv code")
                        || lower.contains("web sign") || lower.contains("token")) {
                    current = signIn;
                } else if (lower.contains("fail") || lower.contains("error")
                        || lower.contains("fallback") || lower.contains("rejected")) {
                    current = errors;
                } else {
                    current = other;
                }
            }
            if (!line.trim().isEmpty()) {
                current.append(line).append("\n");
            }
        }
        section(out, "Last crash", crashes, "No crash recorded.");
        section(out, "Sign-in steps", signIn, "No sign-in steps recorded.");
        section(out, "Playback / download errors", errors,
                "No playback or download errors recorded.");
        section(out, "Other log", other, "Nothing else logged.");
        return out.toString();
    }

    private static void section(StringBuilder out, String title,
                                StringBuilder body, String emptyLine) {
        out.append("\n--- ").append(title).append(" ---\n");
        out.append(body.length() == 0 ? emptyLine + "\n" : body.toString());
    }

    /** Timestamped file name for a saved/shared report. */
    public static String reportFileName() {
        return "youglidetube-lite-diagnostics-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                        .format(new Date()) + ".txt";
    }

    /**
     * Writes the FULL report (never truncated) to Downloads and
     * returns the display path, or null on failure. API 29+ goes
     * through MediaStore (no permission); older devices write to
     * the public Downloads folder directly, best effort. The SAF
     * picker in the UI is the primary route; this is the fallback
     * when no document provider answers.
     */
    public static String saveToDownloads(Context context, String report) {
        return saveTextToDownloads(context, reportFileName(),
                "text/plain", report);
    }

    /** Writes text to Downloads (MediaStore on API 29+). */
    public static String saveTextToDownloads(Context context, String name,
                                             String mime, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, mime);
                values.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = context.getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    return null;
                }
                OutputStream out = context.getContentResolver()
                        .openOutputStream(uri);
                if (out == null) {
                    return null;
                }
                out.write(bytes);
                out.close();
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                context.getContentResolver().update(uri, values, null, null);
                return "Downloads/" + name;
            }
            File dir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) {
                return null;
            }
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File file = new File(dir, name);
            FileOutputStream out = new FileOutputStream(file);
            out.write(bytes);
            out.close();
            return file.getAbsolutePath();
        } catch (Exception e) {
            log("Diagnostics save to Downloads failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * Share intent carrying the FULL report as a .txt file (the
     * clipboard path truncates long logs on some devices). The
     * file lives in cache and is served by DiagnosticsProvider
     * only to the target the user picks. Null on failure.
     */
    public static Intent shareIntent(Context context, String report) {
        try {
            File dir = new File(context.getCacheDir(), "diagnostics");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            String name = reportFileName();
            File file = new File(dir, name);
            FileOutputStream out = new FileOutputStream(file);
            out.write(report.getBytes(StandardCharsets.UTF_8));
            out.close();
            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(DiagnosticsProvider.AUTHORITY)
                    .appendPath(name)
                    .build();
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.putExtra(Intent.EXTRA_SUBJECT,
                    "YouGlideTube Lite diagnostics");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return Intent.createChooser(intent, "Share diagnostics");
        } catch (Exception e) {
            log("Diagnostics share failed: " + e.getMessage());
            return null;
        }
    }

    /** True when a crash is on record (About flags it unmissably). */
    public static boolean hasCrash() {
        return read().contains("CRASH");
    }

    public static void clear() {
        // Bump generation so lines queued before the clear are
        // dropped by the writer instead of resurrecting the log.
        generation++;
        QUEUE.clear();
        synchronized (FILE_LOCK) {
            if (appContext != null) {
                //noinspection ResultOfMethodCallIgnored
                file().delete();
            }
        }
    }

    private static File file() {
        return new File(appContext.getFilesDir(), "diagnostics.txt");
    }
}
