package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Small capped thumbnail loader: downsamples to card size, keeps a 20 MB
 * memory cache and a 24 MB disk cache, and never paints a recycled view
 * with another video's picture.
 *
 * Identical in-flight requests are de-duplicated (one fetch, many
 * waiters), the work queue is bounded (oldest queued request is dropped
 * under a scroll flood, never unbounded growth), and each load carries
 * a token so a recycled view only ever receives its latest image.
 * Battery saver caps decode width (Settings.batterySaver).
 */
public final class ThumbLoader {

    private static final int MEMORY_CAP_BYTES = 20 * 1024 * 1024;
    private static final long DISK_CAP_BYTES = 24L * 1024 * 1024;
    private static final int QUEUE_CAP = 96;
    private static final int BATTERY_MAX_WIDTH_PX = 320;
    private static final int MAX_WIDTH_PX = 1280;
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static ThumbLoader instance;

    private final Context appContext;
    private final File diskDir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memory =
            new LruCache<String, Bitmap>(MEMORY_CAP_BYTES) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    private final Map<String, Task> inFlight = new HashMap<String, Task>();
    private int writesSincePrune;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            3, 3, 30L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(QUEUE_CAP),
            new RejectedExecutionHandler() {
                @Override
                public void rejectedExecution(Runnable runnable,
                                              ThreadPoolExecutor executor) {
                    // Bounded queue: drop the oldest queued request
                    // (its views have usually scrolled away), clean
                    // its de-dup entry, then take the new one.
                    final Runnable oldest = executor.getQueue().poll();
                    if (oldest != null && !executor.isShutdown()) {
                        try {
                            executor.execute(runnable);
                            // The dropped card may still be on screen:
                            // retry it shortly instead of leaving it
                            // blank until rebind.
                            main.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        executor.execute(oldest);
                                    } catch (Exception ignored) {
                                        if (oldest instanceof Task) {
                                            forget((Task) oldest);
                                        }
                                    }
                                }
                            }, 600);
                            return;
                        } catch (Exception ignored) {
                        }
                    }
                    if (oldest instanceof Task) {
                        forget((Task) oldest);
                    }
                    if (runnable instanceof Task) {
                        forget((Task) runnable);
                    }
                }
            });

    /** Per-load token stored as the view tag; identity is the check. */
    private static final class Token {
        final String key;

        Token(String key) {
            this.key = key;
        }
    }

    private static final class Waiter {
        final WeakReference<ImageView> view;
        final Token token;

        Waiter(ImageView view, Token token) {
            this.view = new WeakReference<ImageView>(view);
            this.token = token;
        }
    }

    private final class Task implements Runnable {
        final String key;
        final String url;
        final int targetWidthPx;
        final List<Waiter> waiters = new ArrayList<Waiter>();
        boolean started;

        Task(String key, String url, int targetWidthPx) {
            this.key = key;
            this.url = url;
            this.targetWidthPx = targetWidthPx;
        }

        @Override
        public void run() {
            synchronized (inFlight) {
                started = true;
            }
            Bitmap bitmap = null;
            try {
                bitmap = fetch(url, targetWidthPx);
            } catch (Exception ignored) {
            }
            List<Waiter> targets;
            synchronized (inFlight) {
                inFlight.remove(key);
                targets = new ArrayList<Waiter>(waiters);
                waiters.clear();
            }
            if (bitmap == null) {
                return;
            }
            memory.put(key, bitmap);
            final Bitmap result = bitmap;
            main.post(new Runnable() {
                @Override
                public void run() {
                    for (Waiter waiter : targets) {
                        ImageView view = waiter.view.get();
                        if (view != null && view.getTag() == waiter.token) {
                            view.setImageBitmap(result);
                        }
                    }
                }
            });
        }
    }

    private ThumbLoader(Context context) {
        appContext = context.getApplicationContext();
        diskDir = new File(appContext.getCacheDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        diskDir.mkdirs();
        pool.allowCoreThreadTimeOut(true);
        try {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    pruneDisk();
                }
            });
        } catch (Exception ignored) {
        }
    }

    public static synchronized ThumbLoader get(Context context) {
        if (instance == null && context != null) {
            instance = new ThumbLoader(context.getApplicationContext());
        }
        return instance;
    }

    /** Loads {@code url} into {@code view}, downsampled to about {@code targetWidthPx}. */
    public void load(final ImageView view, final String url, int targetWidthPx) {
        if (view == null) {
            return;
        }
        detach(view);
        if (url == null || url.trim().isEmpty()) {
            view.setTag(null);
            view.setImageBitmap(null);
            return;
        }
        int width = effectiveWidth(targetWidthPx);
        String key = url + "@" + width;
        Token token = new Token(key);
        view.setTag(token);
        Bitmap cached = memory.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageBitmap(null);
        Task task;
        boolean submit;
        synchronized (inFlight) {
            task = inFlight.get(key);
            submit = task == null;
            if (submit) {
                task = new Task(key, url, width);
                inFlight.put(key, task);
            }
            task.waiters.add(new Waiter(view, token));
        }
        if (submit) {
            try {
                // execute(), not submit(): the queue then holds the
                // Task itself, so cancel/rejection can find it.
                pool.execute(task);
            } catch (Exception e) {
                forget(task);
            }
        }
    }

    /**
     * Warm the memory/disk cache for {@code url} without a view, so
     * the next Short's poster is already on screen the instant the
     * swipe lands instead of fading in over black.
     */
    public void preload(final String url, int targetWidthPx) {
        if (url == null || url.trim().isEmpty()) {
            return;
        }
        int width = effectiveWidth(targetWidthPx);
        String key = url + "@" + width;
        if (memory.get(key) != null) {
            return;
        }
        Task task;
        synchronized (inFlight) {
            if (inFlight.containsKey(key)) {
                return;
            }
            task = new Task(key, url, width);
            inFlight.put(key, task);
        }
        try {
            pool.execute(task);
        } catch (Exception e) {
            forget(task);
        }
    }

    /** Cancel any pending delivery to this view (recycled/gone). */
    public void cancel(ImageView view) {
        if (view == null) {
            return;
        }
        detach(view);
        view.setTag(null);
    }

    /** Remove view from its previous request; cancel it if orphaned. */
    private void detach(ImageView view) {
        Object tag = view.getTag();
        if (!(tag instanceof Token)) {
            return;
        }
        String key = ((Token) tag).key;
        Task orphan = null;
        synchronized (inFlight) {
            Task task = inFlight.get(key);
            if (task != null) {
                for (int i = task.waiters.size() - 1; i >= 0; i--) {
                    ImageView waiterView = task.waiters.get(i).view.get();
                    if (waiterView == null || waiterView == view) {
                        task.waiters.remove(i);
                    }
                }
                if (task.waiters.isEmpty() && !task.started) {
                    inFlight.remove(key);
                    orphan = task;
                }
            }
        }
        if (orphan != null) {
            pool.remove(orphan);
        }
    }

    private void forget(Task task) {
        synchronized (inFlight) {
            if (inFlight.get(task.key) == task) {
                inFlight.remove(task.key);
            }
            task.waiters.clear();
        }
    }

    /** Battery saver keeps grids on small thumbs; hard cap for all. */
    private int effectiveWidth(int targetWidthPx) {
        int width = targetWidthPx > 0 ? targetWidthPx : 360;
        width = Math.min(width, MAX_WIDTH_PX);
        try {
            if (Settings.batterySaver(appContext)) {
                width = Math.min(width, BATTERY_MAX_WIDTH_PX);
            }
        } catch (Exception ignored) {
        }
        return width;
    }

    /** Drop the whole memory cache (low-memory / recovery hook). */
    public void evictMemory() {
        memory.evictAll();
    }

    /** Trim to a fraction of the cap, e.g. 0.5f under pressure. */
    public void trimMemoryTo(float fraction) {
        int target = (int) (MEMORY_CAP_BYTES
                * Math.max(0f, Math.min(1f, fraction)));
        memory.trimToSize(target);
    }

    /**
     * ComponentCallbacks2 level hook for LiteApp.onTrimMemory:
     * background levels drop everything, UI-hidden/UI levels halve.
     * Static so it never creates the loader just to trim it.
     */
    public static void trimMemory(int level) {
        ThumbLoader loader;
        synchronized (ThumbLoader.class) {
            loader = instance;
        }
        if (loader == null) {
            return;
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
                || level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            loader.evictMemory();
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            loader.trimMemoryTo(0.5f);
        }
    }

    private Bitmap fetch(String url, int targetWidthPx) {
        byte[] bytes = readDisk(url);
        if (bytes == null) {
            try {
                bytes = Http.getBytes(url, UA);
            } catch (Exception e) {
                // hq720 does not exist for every video; mqdefault always does.
                String fallback = url.replace("hq720.jpg", "mqdefault.jpg");
                if (!fallback.equals(url)) {
                    try {
                        bytes = Http.getBytes(fallback, UA);
                    } catch (Exception ignored) {
                        return null;
                    }
                } else {
                    return null;
                }
            }
            if (bytes != null && bytes.length > 0) {
                writeDisk(url, bytes);
            }
        }
        return bytes == null ? null : decode(bytes, targetWidthPx);
    }

    private Bitmap decode(byte[] bytes, int targetWidthPx) {
        if (bytes.length == 0) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= targetWidthPx && sample < 8) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        try {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (OutOfMemoryError e) {
            memory.evictAll();
            return null;
        }
    }

    /** SHA-1 of the URL: hashCode names collided across videos. */
    private File diskFile(String url) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder(digest.length * 2 + 4);
            for (byte b : digest) {
                name.append(Character.forDigit((b >> 4) & 0xF, 16));
                name.append(Character.forDigit(b & 0xF, 16));
            }
            return new File(diskDir, name.append(".jpg").toString());
        } catch (Exception e) {
            return new File(diskDir,
                    Integer.toHexString(url.hashCode()) + ".jpg");
        }
    }

    private byte[] readDisk(String url) {
        File file = diskFile(url);
        if (!file.isFile() || file.length() == 0 || file.length() > 2 * 1024 * 1024) {
            return null;
        }
        try {
            FileInputStream in = new FileInputStream(file);
            byte[] bytes = new byte[(int) file.length()];
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            in.close();
            //noinspection ResultOfMethodCallIgnored
            file.setLastModified(System.currentTimeMillis());
            return read == bytes.length ? bytes : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void writeDisk(String url, byte[] bytes) {
        try {
            // Write-then-rename so a killed process never leaves a
            // truncated file that later decodes as a broken thumb.
            File target = diskFile(url);
            File temp = new File(diskDir, target.getName() + ".tmp");
            FileOutputStream out = new FileOutputStream(temp);
            out.write(bytes);
            out.close();
            if (!temp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        } catch (Exception ignored) {
        }
        synchronized (this) {
            if (++writesSincePrune >= 50) {
                writesSincePrune = 0;
                pruneDisk();
            }
        }
    }

    private void pruneDisk() {
        File[] files = diskDir.listFiles();
        if (files == null) {
            return;
        }
        long total = 0;
        for (File file : files) {
            total += file.length();
        }
        if (total <= DISK_CAP_BYTES) {
            return;
        }
        java.util.Arrays.sort(files, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        for (File file : files) {
            if (total <= DISK_CAP_BYTES) {
                break;
            }
            total -= file.length();
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
