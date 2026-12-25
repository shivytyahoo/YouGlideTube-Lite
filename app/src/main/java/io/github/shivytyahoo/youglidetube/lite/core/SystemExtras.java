package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.shivytyahoo.youglidetube.lite.NowPlayingWidget;

/**
 * System-side extras for Lite, hand-written: updater (#91), backup /
 * restore + sync-lite (#87/#97), profiles with PIN (#88), wellbeing
 * (#89), themes + code-drawn animated backgrounds (#80/#81), battery
 * saver gates (#90), crash recovery (#93), onboarding state (#92),
 * donation links (#100), premiere reminders (#19) and ListenBrainz
 * scrobbling (#72). No library beyond the framework; every store is
 * a small prefs file or JSON string, sized for a 1 GB TV.
 *
 * Secrets rule: backups never carry account sessions, PIN hashes or
 * the ListenBrainz token. Account slots live in AccountExtras and
 * are device-bound by the keystore, so they cannot travel anyway.
 */
public final class SystemExtras {

    private static final String PREFS = "lite_prefs";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private SystemExtras() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------- #91 updater

    /**
     * Lite's own release repo, hardcoded: a preference (or a restored
     * backup) must never be able to point the updater at another
     * repo. Even so, a downloaded APK is installed only after its
     * package name and signing certificate match the installed app.
     */
    public static final String DEFAULT_UPDATE_REPO =
            "shivytyahoo/YouGlideTube-Lite";

    public static final class Release {
        public String version = "";
        public String name = "";
        public String notes = "";
        public String pageUrl = "";
        public String apkUrl = "";
        public String apkName = "";
        public long apkSize;
        public boolean newer;
        public boolean installable;
        /** User skipped this version; do not offer it again. */
        public boolean skipped;
    }

    public static String installedVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** Semver-ish compare: numeric dot parts, suffixes ignored. */
    public static int compareVersions(String a, String b) {
        int[] pa = versionParts(a);
        int[] pb = versionParts(b);
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length ? pa[i] : 0;
            int y = i < pb.length ? pb[i] : 0;
            if (x != y) {
                return x < y ? -1 : 1;
            }
        }
        return 0;
    }

    private static int[] versionParts(String version) {
        if (version == null) {
            return new int[0];
        }
        String clean = version.trim().replaceFirst("^[vV]", "");
        int dash = clean.indexOf('-');
        if (dash >= 0) {
            clean = clean.substring(0, dash);
        }
        String[] parts = clean.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("[^0-9]", "");
            out[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
        }
        return out;
    }

    private static volatile boolean updateCheckRunning;
    private static volatile Release lastRelease;
    private static volatile long lastReleaseMs;

    public static void checkForUpdate(final Context context,
                                      final InnerTube.Callback<Release> cb) {
        // Dedupe: repeated taps / duplicate sections share one check
        // and the cached result for ten minutes.
        Release cached = lastRelease;
        if (cached != null
                && System.currentTimeMillis() - lastReleaseMs < 600000L) {
            cached.skipped = updateSkipped(context, cached.version);
            cached.installable = cached.newer && !cached.skipped
                    && !cached.apkUrl.isEmpty();
            deliver(cb, cached);
            return;
        }
        synchronized (SystemExtras.class) {
            if (updateCheckRunning) {
                deliverError(cb, "Update check already running.");
                return;
            }
            updateCheckRunning = true;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = "https://api.github.com/repos/"
                            + DEFAULT_UPDATE_REPO + "/releases/latest";
                    Map<String, String> headers =
                            new LinkedHashMap<String, String>();
                    headers.put("Accept", "application/vnd.github+json");
                    headers.put("User-Agent", "YouGlideTube-Lite");
                    String text = new String(getBytes(url, headers),
                            StandardCharsets.UTF_8);
                    Release release = parseRelease(new JSONObject(text),
                            installedVersion(context));
                    release.skipped = updateSkipped(context, release.version);
                    if (release.skipped) {
                        release.installable = false;
                    }
                    lastRelease = release;
                    lastReleaseMs = System.currentTimeMillis();
                    prefs(context).edit()
                            .putLong("update_last_check_ms",
                                    System.currentTimeMillis())
                            .putString("update_latest_seen", release.version)
                            .apply();
                    Diagnostics.log("Update check: latest=" + release.version
                            + " newer=" + release.newer
                            + " skipped=" + release.skipped
                            + " liteAsset=" + release.installable);
                    deliver(cb, release);
                } catch (Exception e) {
                    Diagnostics.log("Update check failed: " + e.getMessage());
                    deliverError(cb, "Could not check for updates: "
                            + e.getMessage());
                } finally {
                    updateCheckRunning = false;
                }
            }
        });
    }

    static Release parseRelease(JSONObject root, String installed) {
        Release release = new Release();
        release.version = root.optString("tag_name").trim()
                .replaceFirst("(?i)^lite[-_ ]?", "")
                .replaceFirst("^[vV]", "");
        release.name = root.optString("name");
        release.notes = root.optString("body");
        release.pageUrl = root.optString("html_url");
        release.newer = compareVersions(release.version, installed) > 0;
        JSONArray assets = root.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String name = asset.optString("name");
                String lower = name.toLowerCase(Locale.US);
                if (lower.endsWith(".apk") && lower.contains("lite")) {
                    // Prefer the canonical name over any other Lite APK.
                    if (release.apkUrl.isEmpty()
                            || lower.equals("youglidetubelite.apk")) {
                        release.apkName = name;
                        release.apkUrl =
                                asset.optString("browser_download_url");
                        release.apkSize = asset.optLong("size");
                    }
                }
            }
        }
        release.installable = release.newer && !release.apkUrl.isEmpty();
        return release;
    }

    public static boolean updateSkipped(Context context, String version) {
        return version != null && version.equals(
                prefs(context).getString("update_skipped_version", ""));
    }

    public static void skipUpdate(Context context, String version) {
        prefs(context).edit()
                .putString("update_skipped_version", version).apply();
    }

    /**
     * Downloads the Lite APK and hands it to the system installer via
     * a PackageInstaller session (framework only, no FileProvider or
     * androidx needed). The system still asks the user to confirm;
     * REQUEST_INSTALL_PACKAGES must be declared (HOOKS-extras.md).
     * Progress is reported as 0..100, then -1 while installing.
     */
    public interface Progress {
        void onProgress(int percent);

        void onError(String message);
    }

    public static void downloadAndInstall(final Context context,
                                          final Release release,
                                          final Progress progress) {
        if (release == null || release.apkUrl.isEmpty()) {
            progress.onError("This release has no Lite APK to install.");
            return;
        }
        if (release.skipped || updateSkipped(context, release.version)) {
            progress.onError("Version " + release.version
                    + " was skipped.");
            return;
        }
        if (!release.apkUrl.startsWith("https://")) {
            progress.onError("Update link is not HTTPS; refusing.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                File file = new File(context.getCacheDir(),
                        "youglidetube-lite-update.apk");
                try {
                    downloadApkStreaming(release, file, progress);
                    postProgress(progress, 100);
                    verifyApk(context, file);
                    postProgress(progress, -1);
                    installApk(context, file);
                } catch (Exception e) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    Diagnostics.log("Update download/install failed: "
                            + e.getMessage());
                    postError(progress, "Update failed: " + e.getMessage());
                }
            }
        });
    }

    /** Streams the APK to disk with numeric percent progress. */
    private static void downloadApkStreaming(Release release, File file,
                                             Progress progress)
            throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                new java.net.URL(release.apkUrl).openConnection(Settings.proxy());
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "YouGlideTube-Lite");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new java.io.IOException("HTTP " + code);
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) {
                total = release.apkSize;
            }
            if (total > 64L * 1024 * 1024) {
                throw new java.io.IOException("Update APK is too large");
            }
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(file);
            byte[] buffer = new byte[65536];
            long done = 0;
            int lastPercent = -1;
            int n;
            try {
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    done += n;
                    if (done > 64L * 1024 * 1024) {
                        throw new java.io.IOException(
                                "Update APK is too large");
                    }
                    if (total > 0) {
                        int percent = (int) Math.min(99, done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            postProgress(progress, percent);
                        }
                    }
                }
                out.flush();
                out.getFD().sync();
            } finally {
                in.close();
                out.close();
            }
            if (release.apkSize > 0 && done != release.apkSize) {
                throw new java.io.IOException("Update download incomplete ("
                        + done + " of " + release.apkSize + " bytes)");
            }
            if (total > 0 && done != total) {
                throw new java.io.IOException("Update download incomplete");
            }
        } finally {
            conn.disconnect();
        }
    }

    /**
     * The downloaded APK must be this app, newer, and signed with the
     * same certificate as the installed copy - anything else is
     * refused before the installer ever sees it.
     */
    private static void verifyApk(Context context, File apk)
            throws Exception {
        android.content.pm.PackageManager pm = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28
                ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                : android.content.pm.PackageManager.GET_SIGNATURES;
        PackageInfo archive = pm.getPackageArchiveInfo(
                apk.getAbsolutePath(), flags);
        if (archive == null) {
            throw new java.io.IOException("Downloaded file is not an APK");
        }
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new java.io.IOException("Update is for a different app ("
                    + archive.packageName + "); refusing");
        }
        PackageInfo installed = pm.getPackageInfo(
                context.getPackageName(), flags);
        long archiveCode = Build.VERSION.SDK_INT >= 28
                ? archive.getLongVersionCode() : archive.versionCode;
        long installedCode = Build.VERSION.SDK_INT >= 28
                ? installed.getLongVersionCode() : installed.versionCode;
        if (archiveCode <= installedCode) {
            throw new java.io.IOException("Update is not newer than the "
                    + "installed version; refusing");
        }
        String archiveSigner = signerDigest(archive);
        String installedSigner = signerDigest(installed);
        if (archiveSigner.isEmpty() || installedSigner.isEmpty()
                || !archiveSigner.equals(installedSigner)) {
            throw new java.io.IOException(
                    "Update signing certificate does not match; refusing");
        }
    }

    private static String signerDigest(PackageInfo info) {
        try {
            android.content.pm.Signature[] signatures;
            if (Build.VERSION.SDK_INT >= 28
                    && info.signingInfo != null) {
                signatures = info.signingInfo.getApkContentsSigners();
            } else {
                signatures = info.signatures;
            }
            if (signatures == null || signatures.length == 0) {
                return "";
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            for (android.content.pm.Signature signature : signatures) {
                for (byte b : digest.digest(signature.toByteArray())) {
                    sb.append(String.format("%02x", b));
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static void installApk(Context context, File apk) throws Exception {
        PackageInstaller installer =
                context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            OutputStream out = session.openWrite("update.apk", 0, apk.length());
            InputStream in = new java.io.FileInputStream(apk);
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            in.close();
            session.fsync(out);
            out.close();
            Intent status = new Intent(context, InstallResultReceiver.class)
                    .setAction("io.github.shivytyahoo.youglidetube.lite.INSTALL");
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            } else if (Build.VERSION.SDK_INT >= 23) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                    context, sessionId, status, flags);
            session.commit(pending.getIntentSender());
        } finally {
            session.close();
        }
    }

    /** Installer status: surfaces the system confirm screen if asked. */
    public static final class InstallResultReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                }
            } else {
                Diagnostics.log("Update install status: " + status);
            }
        }
    }

    private static void postProgress(final Progress progress, final int percent) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                progress.onProgress(percent);
            }
        });
    }

    private static void postError(final Progress progress, final String message) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                progress.onError(message);
            }
        });
    }

    // ------------------------------------------- #87/#97 backup + sync

    private static final String BACKUP_FORMAT = "youglidetube-lite-backup";
    private static final int BACKUP_VERSION = 1;
    private static final int MAX_BACKUP_CHARS = 3 * 1024 * 1024;

    /**
     * The only preference keys a backup may carry, with their exact
     * types. Everything else - update repo, download folder URI,
     * tokens, session state, widget state - never exports and never
     * imports, whatever a backup file claims. A hostile backup must
     * not be able to redirect updates or downloads.
     */
    private static final Map<String, String> BACKUP_KEYS =
            new LinkedHashMap<String, String>();

    static {
        String[] ints = {"default_quality", "buffer_seconds",
                "notifications_interval_hours", "accent", "theme_preset",
                "theme_bg", "theme_surface", "animated_background",
                "wellbeing_daily_limit_min", "wellbeing_bedtime_hour",
                "wellbeing_bedtime_minute", "shorts_quality_height"};
        for (String key : ints) {
            BACKUP_KEYS.put(key, "Integer");
        }
        BACKUP_KEYS.put("default_speed", "Float");
        String[] booleans = {"autoplay_next", "background_play", "pip_auto",
                "sponsorblock", "dearrow", "ryd", "battery_saver",
                "onboarding_done", "wellbeing_bedtime_on",
                "history_paused"};
        for (String key : booleans) {
            BACKUP_KEYS.put(key, "Boolean");
        }
        String[] strings = {"subtitle_lang", "caption_lang", "app_language",
                "content_country", "audio_track_id", "onboarding_interests",
                "wellbeing_ledger", "premiere_reminders",
                "library_local_playlists_v1", "update_skipped_version"};
        for (String key : strings) {
            BACKUP_KEYS.put(key, "String");
        }
    }

    /** Validates one allowlisted setting and stages it; false = refused. */
    private static boolean applySetting(SharedPreferences.Editor editor,
                                        String key, String type,
                                        String value) {
        String expected = BACKUP_KEYS.get(key);
        if (expected == null || !expected.equals(type) || value == null) {
            return false;
        }
        try {
            if ("Boolean".equals(type)) {
                if (!"true".equals(value) && !"false".equals(value)) {
                    return false;
                }
                editor.putBoolean(key, Boolean.parseBoolean(value));
            } else if ("Integer".equals(type)) {
                int parsed = Integer.parseInt(value.trim());
                if (!intInRange(key, parsed)) {
                    return false;
                }
                editor.putInt(key, parsed);
            } else if ("Float".equals(type)) {
                float parsed = Float.parseFloat(value.trim());
                if (Float.isNaN(parsed) || parsed < 0.25f || parsed > 2f) {
                    return false;
                }
                editor.putFloat(key, parsed);
            } else {
                int cap = "library_local_playlists_v1".equals(key)
                        ? 2 * 1024 * 1024
                        : "premiere_reminders".equals(key) ? 20000
                        : "wellbeing_ledger".equals(key) ? 10000
                        : "onboarding_interests".equals(key) ? 2000 : 500;
                if (value.length() > cap) {
                    return false;
                }
                editor.putString(key, value);
            }
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean intInRange(String key, int value) {
        if ("default_quality".equals(key)
                || "shorts_quality_height".equals(key)) {
            return value == 0 || value == 144 || value == 240
                    || value == 360 || value == 480 || value == 720
                    || value == 1080 || value == 1440 || value == 2160
                    || value == 4320;
        }
        if ("buffer_seconds".equals(key)) {
            return value >= 5 && value <= 300;
        }
        if ("notifications_interval_hours".equals(key)) {
            return value >= 0 && value <= 168;
        }
        if ("theme_preset".equals(key)) {
            return value >= 0 && value < THEME_NAMES.length;
        }
        if ("animated_background".equals(key)) {
            return value >= 0 && value < BACKGROUND_NAMES.length;
        }
        if ("wellbeing_daily_limit_min".equals(key)) {
            return value >= 0 && value <= 1440;
        }
        if ("wellbeing_bedtime_hour".equals(key)) {
            return value >= 0 && value <= 23;
        }
        if ("wellbeing_bedtime_minute".equals(key)) {
            return value >= 0 && value <= 59;
        }
        return true; // colours
    }

    private static JSONObject snapshotAllowlisted(Context context)
            throws Exception {
        JSONObject settings = new JSONObject();
        Map<String, ?> all = prefs(context).getAll();
        for (Map.Entry<String, String> e : BACKUP_KEYS.entrySet()) {
            Object value = all.get(e.getKey());
            if (value == null
                    || !e.getValue().equals(
                            value.getClass().getSimpleName())) {
                continue;
            }
            JSONObject typed = new JSONObject();
            typed.put("t", e.getValue());
            typed.put("v", String.valueOf(value));
            settings.put(e.getKey(), typed);
        }
        return settings;
    }

    /** Applies allowlisted settings; optionally clears absent keys. */
    private static int applySettings(Context context, JSONObject settings,
                                     boolean clearAbsent) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (clearAbsent) {
            for (String key : BACKUP_KEYS.keySet()) {
                editor.remove(key);
            }
        }
        int applied = 0;
        if (settings != null) {
            Iterator<String> keys = settings.keys();
            int seen = 0;
            while (keys.hasNext() && seen < 100) {
                String key = keys.next();
                seen++;
                JSONObject typed = settings.optJSONObject(key);
                if (typed != null && applySetting(editor, key,
                        typed.optString("t"), typed.optString("v"))) {
                    applied++;
                }
            }
        }
        editor.apply();
        return applied;
    }

    /**
     * One JSON file with allowlisted settings, local history (with
     * progress metadata), theme and profile names. No sessions, no
     * PIN hashes, no scrobble token, no folder URI, no update repo.
     */
    public static String exportBackup(Context context) throws Exception {
        JSONObject root = new JSONObject();
        root.put("format", BACKUP_FORMAT);
        root.put("version", BACKUP_VERSION);
        root.put("appVersion", installedVersion(context));
        root.put("exportedMs", System.currentTimeMillis());
        root.put("settings", snapshotAllowlisted(context));
        JSONArray history = new JSONArray();
        for (Models.VideoItem item : History.list(context)) {
            JSONObject o = new JSONObject();
            o.put("id", item.id);
            o.put("title", item.title);
            o.put("channel", item.channel);
            o.put("channelId", item.channelId == null ? "" : item.channelId);
            o.put("channelAvatarUrl",
                    item.channelAvatarUrl == null
                            ? "" : item.channelAvatarUrl);
            o.put("meta", item.meta == null ? "" : item.meta);
            o.put("duration", item.duration == null ? "" : item.duration);
            o.put("positionMs", item.positionMs);
            o.put("durationMs", item.durationMs);
            history.put(o);
        }
        root.put("history", history);
        JSONArray profiles = new JSONArray();
        for (Profile profile : profiles(context)) {
            JSONObject o = new JSONObject();
            o.put("name", profile.name);
            o.put("kid", profile.kid);
            profiles.put(o);
        }
        root.put("profiles", profiles);
        return root.toString(2);
    }

    public static void exportBackupAsync(final Context context,
                                         final InnerTube.Callback<String> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, exportBackup(context));
                } catch (Exception e) {
                    deliverError(cb, "Export failed: " + e.getMessage());
                }
            }
        });
    }

    /** Applies a backup made by exportBackup. Returns a summary line. */
    public static String importBackup(Context context, String json)
            throws Exception {
        if (json == null || json.length() > MAX_BACKUP_CHARS) {
            throw new Exception("Backup is missing or too large.");
        }
        JSONObject root = new JSONObject(json);
        if (!BACKUP_FORMAT.equals(root.optString("format"))) {
            throw new Exception("This file is not a YouGlideTube Lite backup.");
        }
        int version = root.optInt("version", 0);
        if (version < 1 || version > BACKUP_VERSION) {
            throw new Exception(version > BACKUP_VERSION
                    ? "This backup needs a newer version of Lite."
                    : "This backup version is not supported.");
        }
        int applied = applySettings(context,
                root.optJSONObject("settings"), false);
        JSONArray history = root.optJSONArray("history");
        int restored = 0;
        if (history != null) {
            // Oldest first so History.add leaves newest on top.
            for (int i = Math.min(history.length(), 50) - 1; i >= 0; i--) {
                JSONObject o = history.optJSONObject(i);
                if (o != null && o.optString("id").length() == 11) {
                    Models.VideoItem item = new Models.VideoItem(
                            o.optString("id"),
                            cap(o.optString("title"), 500),
                            cap(o.optString("channel"), 200),
                            cap(o.optString("meta"), 200),
                            cap(o.optString("duration"), 32));
                    item.channelId = cap(o.optString("channelId"), 64);
                    item.channelAvatarUrl =
                            cap(o.optString("channelAvatarUrl"), 500);
                    item.positionMs = Math.max(0, o.optLong("positionMs"));
                    item.durationMs = Math.max(0, o.optLong("durationMs"));
                    History.add(context, item);
                    restored++;
                }
            }
        }
        int profilesAdded = importProfiles(context,
                root.optJSONArray("profiles"));
        Diagnostics.log("Backup restored: " + applied + " settings, "
                + restored + " history items, " + profilesAdded
                + " profiles");
        return "Restored " + applied + " settings, " + restored
                + " history items and " + profilesAdded
                + " profiles. Restart Lite to apply everything.";
    }

    /** Imports profile names/kid flags; PINs never travel. */
    private static int importProfiles(Context context, JSONArray array) {
        if (array == null) {
            return 0;
        }
        int added = 0;
        for (int i = 0; i < array.length() && i < 10; i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String name = o.optString("name").trim();
            if (name.isEmpty() || name.length() > 60
                    || "main".equalsIgnoreCase(name)) {
                continue;
            }
            boolean exists = false;
            for (Profile profile : profiles(context)) {
                if (profile.name.equalsIgnoreCase(name)) {
                    exists = true;
                    break;
                }
            }
            if (!exists && createProfile(context, name,
                    o.optBoolean("kid"), "") != null) {
                added++;
            }
        }
        return added;
    }

    private static String cap(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    /** Background import so a big backup never blocks the UI thread. */
    public static void importBackupAsync(final Context context,
                                         final String json,
                                         final InnerTube.Callback<String> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    deliver(cb, importBackup(context, json));
                } catch (Exception e) {
                    deliverError(cb, e.getMessage());
                }
            }
        });
    }

    /**
     * Paste import: accepts backup JSON pasted with surrounding text
     * (chat wrappers, markdown fences) by extracting the outermost
     * JSON object, with the same size cap and validation.
     */
    public static void importBackupPasteAsync(
            final Context context, final String pasted,
            final InnerTube.Callback<String> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (pasted == null
                            || pasted.length() > MAX_BACKUP_CHARS) {
                        throw new Exception(
                                "Pasted backup is missing or too large.");
                    }
                    int first = pasted.indexOf('{');
                    int last = pasted.lastIndexOf('}');
                    if (first < 0 || last <= first) {
                        throw new Exception(
                                "No backup JSON found in the pasted text.");
                    }
                    deliver(cb, importBackup(context,
                            pasted.substring(first, last + 1)));
                } catch (Exception e) {
                    deliverError(cb, e.getMessage());
                }
            }
        });
    }

    /** Background import from a stream (file picker), size-capped. */
    public static void importBackupStreamAsync(
            final Context context, final InputStream input,
            final InnerTube.Callback<String> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    java.io.ByteArrayOutputStream out =
                            new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = input.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                        if (out.size() > MAX_BACKUP_CHARS) {
                            throw new Exception("Backup is too large.");
                        }
                    }
                    input.close();
                    deliver(cb, importBackup(context,
                            new String(out.toByteArray(),
                                    StandardCharsets.UTF_8)));
                } catch (Exception e) {
                    deliverError(cb, e.getMessage());
                }
            }
        });
    }

    // ------------------------------------------------- #88 profiles+PIN

    /**
     * Person profiles: each owns a snapshot of the settings file
     * (accent, quality, history pause, wellbeing, ...), swapped in on
     * switch like account slots. A profile may carry a PIN gate
     * (salted SHA-256, never stored or backed up in plain form) —
     * a household lock, honestly not a security boundary: anyone
     * with the unlocked device and file access can read prefs.
     */
    public static final class Profile {
        public String id = "";
        public String name = "";
        public boolean kid;
        public boolean hasPin;
        public boolean active;
    }

    private static final String PROFILE_PREFS = "lite_profiles";

    private static SharedPreferences profilePrefs(Context context) {
        return context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE);
    }

    public static List<Profile> profiles(Context context) {
        List<Profile> out = new ArrayList<Profile>();
        String active = profilePrefs(context).getString("active", "main");
        for (JSONObject o : profileObjects(context)) {
            Profile p = new Profile();
            p.id = o.optString("id");
            p.name = o.optString("name");
            p.kid = o.optBoolean("kid");
            p.hasPin = !o.optString("pinHash").isEmpty();
            p.active = p.id.equals(active);
            out.add(p);
        }
        if (out.isEmpty()) {
            Profile main = new Profile();
            main.id = "main";
            main.name = "Main";
            main.active = true;
            out.add(main);
        }
        return out;
    }

    /**
     * Creates a profile, or returns null when the name duplicates an
     * existing profile or the PIN is shorter than 4 characters.
     */
    public static Profile createProfile(Context context, String name,
                                        boolean kid, String pin) {
        String cleaned = name == null || name.trim().isEmpty()
                ? "Profile" : name.trim();
        if (cleaned.length() > 60) {
            cleaned = cleaned.substring(0, 60);
        }
        if (pin != null && !pin.isEmpty() && pin.length() < 4) {
            return null;
        }
        List<JSONObject> all = profileObjects(context);
        if (all.isEmpty()) {
            all.add(profileJson("main", "Main", false, ""));
        }
        if (all.size() >= 10) {
            return null;
        }
        for (JSONObject o : all) {
            if (o.optString("name").equalsIgnoreCase(cleaned)) {
                return null;
            }
        }
        JSONObject o = profileJson(
                "p" + System.currentTimeMillis() + randomHex(3),
                cleaned, kid, pin);
        all.add(o);
        saveProfiles(context, all);
        Profile p = new Profile();
        p.id = o.optString("id");
        p.name = o.optString("name");
        p.kid = kid;
        p.hasPin = pin != null && !pin.isEmpty();
        return p;
    }

    private static JSONObject profileJson(String id, String name, boolean kid,
                                          String pin) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", name);
            o.put("kid", kid);
            if (pin != null && !pin.isEmpty()) {
                String salt = randomHex(16);
                o.put("pinSalt", salt);
                o.put("pinHash", sha256(salt + ":" + pin));
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    private static JSONObject findProfile(Context context, String profileId) {
        if (profileId == null) {
            return null;
        }
        for (JSONObject o : profileObjects(context)) {
            if (o.optString("id").equals(profileId)) {
                return o;
            }
        }
        // The implicit Main profile exists before any profile is saved.
        if ("main".equals(profileId) && profileObjects(context).isEmpty()) {
            return profileJson("main", "Main", false, "");
        }
        return null;
    }

    public static Profile activeProfile(Context context) {
        for (Profile profile : profiles(context)) {
            if (profile.active) {
                return profile;
            }
        }
        return profiles(context).get(0);
    }

    public static boolean isKidsProfileActive(Context context) {
        return activeProfile(context).kid;
    }

    // PIN verification state: a successful check unlocks switch /
    // change / delete for two minutes in this process only.
    private static volatile String pinVerifiedProfile = "";
    private static volatile long pinVerifiedMs;

    /** Milliseconds left in a PIN lockout, or 0 when not locked. */
    public static long pinLockRemainingMs(Context context, String profileId) {
        long until = profilePrefs(context)
                .getLong("pin_lock_until_" + profileId, 0);
        return Math.max(0, until - System.currentTimeMillis());
    }

    /**
     * Checks a profile PIN. Unknown profiles are refused (never
     * waved through); a profile with no PIN passes. Five wrong tries
     * lock PIN entry for a minute, doubling per lockout.
     */
    public static boolean checkPin(Context context, String profileId,
                                   String pin) {
        JSONObject o = findProfile(context, profileId);
        if (o == null) {
            return false;
        }
        String hash = o.optString("pinHash");
        if (hash.isEmpty()) {
            return true;
        }
        if (pinLockRemainingMs(context, profileId) > 0) {
            return false;
        }
        String candidate = sha256(o.optString("pinSalt") + ":"
                + (pin == null ? "" : pin));
        boolean ok = MessageDigest.isEqual(
                hash.getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8));
        SharedPreferences prefs = profilePrefs(context);
        if (ok) {
            prefs.edit().remove("pin_fails_" + profileId).apply();
            pinVerifiedProfile = profileId;
            pinVerifiedMs = System.currentTimeMillis();
            return true;
        }
        int fails = prefs.getInt("pin_fails_" + profileId, 0) + 1;
        SharedPreferences.Editor editor = prefs.edit()
                .putInt("pin_fails_" + profileId, fails);
        if (fails >= 5) {
            int lockouts = prefs.getInt("pin_lockouts_" + profileId, 0) + 1;
            long lockMs = Math.min(15L * 60 * 1000,
                    60000L << Math.min(4, lockouts - 1));
            editor.putInt("pin_lockouts_" + profileId, lockouts)
                    .putLong("pin_lock_until_" + profileId,
                            System.currentTimeMillis() + lockMs)
                    .putInt("pin_fails_" + profileId, 0);
            Diagnostics.log("Profile PIN locked after repeated failures");
        }
        editor.apply();
        return false;
    }

    private static boolean pinGateSatisfied(Context context,
                                            String profileId,
                                            String currentPin) {
        JSONObject o = findProfile(context, profileId);
        if (o == null) {
            return false;
        }
        if (o.optString("pinHash").isEmpty()) {
            return true;
        }
        if (currentPin != null) {
            return checkPin(context, profileId, currentPin);
        }
        return profileId.equals(pinVerifiedProfile)
                && System.currentTimeMillis() - pinVerifiedMs < 120000L;
    }

    /**
     * Legacy entry point kept for existing callers: changing or
     * removing an existing PIN without proving the current one is
     * refused. Setting a first PIN (min 4) still works.
     */
    public static boolean setPin(Context context, String profileId,
                                 String pin) {
        return setPin(context, profileId, null, pin);
    }

    /** Changes/removes a PIN; current PIN required when one exists. */
    public static boolean setPin(Context context, String profileId,
                                 String currentPin, String newPin) {
        if (newPin != null && !newPin.isEmpty() && newPin.length() < 4) {
            return false;
        }
        if (!pinGateSatisfied(context, profileId, currentPin)) {
            return false;
        }
        List<JSONObject> all = profileObjects(context);
        if (all.isEmpty() && "main".equals(profileId)) {
            all.add(profileJson("main", "Main", false, ""));
        }
        boolean changed = false;
        for (JSONObject o : all) {
            if (o.optString("id").equals(profileId)) {
                try {
                    if (newPin == null || newPin.isEmpty()) {
                        o.remove("pinSalt");
                        o.remove("pinHash");
                    } else {
                        String salt = randomHex(16);
                        o.put("pinSalt", salt);
                        o.put("pinHash", sha256(salt + ":" + newPin));
                    }
                    changed = true;
                } catch (Exception ignored) {
                }
            }
        }
        if (changed) {
            saveProfiles(context, all);
            pinVerifiedProfile = "";
        }
        return changed;
    }

    /** Renames a profile; duplicates refused, PIN gate applies. */
    public static boolean renameProfile(Context context, String profileId,
                                        String newName, String currentPin) {
        String cleaned = newName == null ? "" : newName.trim();
        if (cleaned.isEmpty() || cleaned.length() > 60
                || !pinGateSatisfied(context, profileId, currentPin)) {
            return false;
        }
        List<JSONObject> all = profileObjects(context);
        for (JSONObject o : all) {
            if (!o.optString("id").equals(profileId)
                    && o.optString("name").equalsIgnoreCase(cleaned)) {
                return false;
            }
        }
        for (JSONObject o : all) {
            if (o.optString("id").equals(profileId)) {
                try {
                    o.put("name", cleaned);
                } catch (Exception ignored) {
                }
                saveProfiles(context, all);
                return true;
            }
        }
        return false;
    }

    /**
     * Switches profile: snapshots the current allowlisted settings
     * under the old profile, restores the new one's (clearing keys
     * the new profile does not set, so nothing leaks across), then
     * restarts. A PIN profile switches only after a successful
     * checkPin in the last two minutes, or with the PIN passed here.
     */
    public static boolean switchProfile(Context context, String profileId) {
        return switchProfile(context, profileId, null);
    }

    public static boolean switchProfile(Context context, String profileId,
                                        String pin) {
        String active = profilePrefs(context).getString("active", "main");
        if (profileId == null || profileId.equals(active)) {
            return false;
        }
        JSONObject target = findProfile(context, profileId);
        if (target == null || !pinGateSatisfied(context, profileId, pin)) {
            return false;
        }
        snapshotSettings(context, "profile_settings_" + active);
        restoreSettings(context, "profile_settings_" + profileId);
        profilePrefs(context).edit().putString("active", profileId).apply();
        pinVerifiedProfile = "";
        if (target.optBoolean("kid")) {
            applyKidsRestrictions(context);
        }
        Diagnostics.log("Profile switched");
        AccountExtras.restartApp(context);
        return true;
    }

    /**
     * Kids profile enforcement, applied on every switch into one:
     * no autoplay chain, no upload notifications, and a daily watch
     * limit when none is set. Screens can also ask
     * isKidsProfileActive() for content-level gating.
     */
    private static void applyKidsRestrictions(Context context) {
        SharedPreferences.Editor editor = prefs(context).edit()
                .putBoolean("autoplay_next", false)
                .putInt("notifications_interval_hours", 0);
        if (prefs(context).getInt("wellbeing_daily_limit_min", 0) <= 0) {
            editor.putInt("wellbeing_daily_limit_min", 60);
        }
        editor.apply();
    }

    public static boolean deleteProfile(Context context, String profileId) {
        return deleteProfile(context, profileId, null);
    }

    /** Deletes a profile; its PIN (when set) must be proven first. */
    public static boolean deleteProfile(Context context, String profileId,
                                        String pin) {
        if ("main".equals(profileId)
                || profileId == null
                || profileId.equals(profilePrefs(context)
                        .getString("active", "main"))
                || !pinGateSatisfied(context, profileId, pin)) {
            return false;
        }
        List<JSONObject> all = profileObjects(context);
        boolean removed = false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).optString("id").equals(profileId)) {
                all.remove(i);
                removed = true;
            }
        }
        if (removed) {
            saveProfiles(context, all);
            profilePrefs(context).edit()
                    .remove("profile_settings_" + profileId)
                    .remove("pin_fails_" + profileId)
                    .remove("pin_lockouts_" + profileId)
                    .remove("pin_lock_until_" + profileId)
                    .apply();
        }
        return removed;
    }

    private static void snapshotSettings(Context context, String key) {
        try {
            profilePrefs(context).edit()
                    .putString(key, snapshotAllowlisted(context).toString())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private static void restoreSettings(Context context, String key) {
        String raw = profilePrefs(context).getString(key, "");
        if (raw == null || raw.isEmpty()) {
            return; // fresh profile inherits the current look
        }
        try {
            // Clear every allowlisted key first: a setting the new
            // profile never set must fall back to its default, not
            // leak in from the previous profile. Non-allowlisted keys
            // (folder, token, account) are untouched.
            applySettings(context, new JSONObject(raw), true);
        } catch (Exception ignored) {
        }
    }

    private static List<JSONObject> profileObjects(Context context) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            JSONArray array = new JSONArray(
                    profilePrefs(context).getString("profiles_json", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null) {
                    out.add(o);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveProfiles(Context context, List<JSONObject> all) {
        JSONArray array = new JSONArray();
        for (JSONObject o : all) {
            array.put(o);
        }
        profilePrefs(context).edit()
                .putString("profiles_json", array.toString()).apply();
    }

    // ---------------------------------------------------- #89 wellbeing

    /**
     * Watch ledger: seconds per local day, kept 30 days in one JSON
     * string. The watch page hook calls recordWatch on pause/exit
     * with the seconds actually played; nothing is uploaded.
     */
    public static synchronized void recordWatch(Context context, long seconds) {
        if (seconds <= 0) {
            return;
        }
        JSONObject ledger = ledger(context);
        String today = dayKey(System.currentTimeMillis());
        try {
            ledger.put(today, ledger.optLong(today) + seconds);
            Calendar cutoff = Calendar.getInstance();
            cutoff.add(Calendar.DAY_OF_YEAR, -30);
            String cutoffKey = dayKey(cutoff.getTimeInMillis());
            Iterator<String> keys = ledger.keys();
            List<String> stale = new ArrayList<String>();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key.compareTo(cutoffKey) < 0) {
                    stale.add(key);
                }
            }
            for (String key : stale) {
                ledger.remove(key);
            }
        } catch (Exception ignored) {
        }
        prefs(context).edit()
                .putString("wellbeing_ledger", ledger.toString()).apply();
    }

    public static long watchSecondsToday(Context context) {
        return ledger(context).optLong(dayKey(System.currentTimeMillis()));
    }

    /** Last 7 days including today, oldest first. */
    public static long[] watchSecondsWeek(Context context) {
        JSONObject ledger = ledger(context);
        long[] out = new long[7];
        Calendar day = Calendar.getInstance();
        day.add(Calendar.DAY_OF_YEAR, -6);
        for (int i = 0; i < 7; i++) {
            out[i] = ledger.optLong(dayKey(day.getTimeInMillis()));
            day.add(Calendar.DAY_OF_YEAR, 1);
        }
        return out;
    }

    private static JSONObject ledger(Context context) {
        try {
            return new JSONObject(
                    prefs(context).getString("wellbeing_ledger", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String dayKey(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms));
    }

    public static int dailyLimitMinutes(Context context) {
        return prefs(context).getInt("wellbeing_daily_limit_min", 0);
    }

    public static void setDailyLimitMinutes(Context context, int minutes) {
        prefs(context).edit()
                .putInt("wellbeing_daily_limit_min", minutes).apply();
    }

    public static boolean dailyLimitReached(Context context) {
        int limit = dailyLimitMinutes(context);
        return limit > 0 && watchSecondsToday(context) >= limit * 60L;
    }

    /** Bedtime reminder: a daily alarm that posts one quiet notice. */
    public static void setBedtime(Context context, int hour, int minute,
                                  boolean enabled) {
        prefs(context).edit()
                .putInt("wellbeing_bedtime_hour", hour)
                .putInt("wellbeing_bedtime_minute", minute)
                .putBoolean("wellbeing_bedtime_on", enabled).apply();
        AlarmManager alarms =
                (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        PendingIntent pending = bedtimeIntent(context);
        alarms.cancel(pending);
        if (!enabled) {
            return;
        }
        Calendar when = Calendar.getInstance();
        when.set(Calendar.HOUR_OF_DAY, hour);
        when.set(Calendar.MINUTE, minute);
        when.set(Calendar.SECOND, 0);
        if (when.getTimeInMillis() <= System.currentTimeMillis()) {
            when.add(Calendar.DAY_OF_YEAR, 1);
        }
        alarms.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                when.getTimeInMillis(), AlarmManager.INTERVAL_DAY, pending);
    }

    private static PendingIntent bedtimeIntent(Context context) {
        Intent intent = new Intent(context, ReminderReceiver.class)
                .setAction("io.github.shivytyahoo.youglidetube.lite.BEDTIME");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context, 8801, intent, flags);
    }

    // --------------------------------------------- #19 premiere reminder

    public static final class Premiere {
        public String videoId = "";
        public String title = "";
        public long startMs;
    }

    /**
     * "Notify me" for a premiere/live start: one alarm per video,
     * fired at start time (exact when the OS allows, inexact
     * otherwise — never a crash over a reminder). The receiver
     * posts a notification that opens the watch page.
     */
    public static void setPremiereReminder(Context context, String videoId,
                                          String title, long startMs) {
        List<Premiere> all = premiereReminders(context);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).videoId.equals(videoId)) {
                all.remove(i);
            }
        }
        Premiere premiere = new Premiere();
        premiere.videoId = videoId;
        premiere.title = title == null ? "" : title;
        premiere.startMs = startMs;
        all.add(premiere);
        savePremieres(context, all);
        AlarmManager alarms =
                (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null || startMs <= System.currentTimeMillis()) {
            return;
        }
        PendingIntent pending = premiereIntent(context, premiere);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, startMs, pending);
            } else if (Build.VERSION.SDK_INT >= 23) {
                alarms.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, startMs, pending);
            } else {
                alarms.setExact(AlarmManager.RTC_WAKEUP, startMs, pending);
            }
        } catch (SecurityException e) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, startMs, pending);
        }
    }

    public static void cancelPremiereReminder(Context context, String videoId) {
        List<Premiere> all = premiereReminders(context);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).videoId.equals(videoId)) {
                Premiere gone = all.remove(i);
                AlarmManager alarms = (AlarmManager)
                        context.getSystemService(Context.ALARM_SERVICE);
                if (alarms != null) {
                    alarms.cancel(premiereIntent(context, gone));
                }
            }
        }
        savePremieres(context, all);
    }

    public static List<Premiere> premiereReminders(Context context) {
        List<Premiere> out = new ArrayList<Premiere>();
        try {
            JSONArray array = new JSONArray(
                    prefs(context).getString("premiere_reminders", "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null && o.optLong("startMs") > now - 3600_000L) {
                    Premiere p = new Premiere();
                    p.videoId = o.optString("videoId");
                    p.title = o.optString("title");
                    p.startMs = o.optLong("startMs");
                    out.add(p);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void savePremieres(Context context, List<Premiere> all) {
        JSONArray array = new JSONArray();
        try {
            for (Premiere p : all) {
                JSONObject o = new JSONObject();
                o.put("videoId", p.videoId);
                o.put("title", p.title);
                o.put("startMs", p.startMs);
                array.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs(context).edit()
                .putString("premiere_reminders", array.toString()).apply();
    }

    private static PendingIntent premiereIntent(Context context, Premiere p) {
        Intent intent = new Intent(context, ReminderReceiver.class)
                .setAction("io.github.shivytyahoo.youglidetube.lite.PREMIERE")
                .putExtra("videoId", p.videoId)
                .putExtra("title", p.title);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(
                context, 8900 + Math.abs(p.videoId.hashCode() % 900), intent, flags);
    }

    /** Bedtime + premiere notifications, one quiet channel. */
    public static final class ReminderReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction() == null ? "" : intent.getAction();
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(new NotificationChannel(
                        "reminders", "Reminders",
                        NotificationManager.IMPORTANCE_DEFAULT));
            }
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(context, "reminders")
                    : new Notification.Builder(context);
            builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setAutoCancel(true);
            if (action.endsWith("PREMIERE")) {
                String videoId = intent.getStringExtra("videoId");
                String title = intent.getStringExtra("title");
                builder.setContentTitle("Premiere starting")
                        .setContentText(title == null || title.isEmpty()
                                ? "Your premiere is live now." : title);
                Intent watch = new Intent()
                        .setClassName(context,
                                "io.github.shivytyahoo.youglidetube.lite.WatchActivity")
                        .putExtra("id", videoId)
                        .putExtra("title", title == null ? "" : title)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) {
                    flags |= PendingIntent.FLAG_IMMUTABLE;
                }
                builder.setContentIntent(PendingIntent.getActivity(
                        context, 8910, watch, flags));
                manager.notify(8910, builder.build());
            } else {
                long minutes = watchSecondsToday(context) / 60;
                builder.setContentTitle("Time to wind down")
                        .setContentText("You watched about " + minutes
                                + " minutes today.");
                manager.notify(8801, builder.build());
            }
        }
    }

    // ------------------------------------------- #80/#81 themes + looks

    /** Preset looks: name, background, surface, accent (ARGB). */
    public static final String[] THEME_NAMES = {
            "Midnight Red", "Ocean", "Forest", "Grape", "Ember",
            "Mono", "Paper Light",
    };
    public static final int[][] THEME_COLORS = {
            {0xFF0F0F0F, 0xFF1F1F1F, 0xFFFF0033},
            {0xFF07131F, 0xFF10283C, 0xFF3EA6FF},
            {0xFF0A1710, 0xFF16301F, 0xFF2BA640},
            {0xFF150B24, 0xFF271645, 0xFF9B5DE5},
            {0xFF1A0E06, 0xFF33200F, 0xFFF77F00},
            {0xFF101010, 0xFF232323, 0xFFFFFFFF},
            {0xFFF7F7F7, 0xFFFFFFFF, 0xFFFF0033},
    };

    /** Code-drawn animated backgrounds (ExtrasActivity draws them). */
    public static final String[] BACKGROUND_NAMES = {
            "None", "Drifting stars", "Slow waves", "Falling petals",
    };

    public static int themeIndex(Context context) {
        int index = prefs(context).getInt("theme_preset", 0);
        return index < 0 || index >= THEME_NAMES.length ? 0 : index;
    }

    /**
     * Applies a preset: writes the accent through Settings (the one
     * accent store every screen already reads) and records bg/surface
     * for screens that adopt them (HOOKS-extras.md). Icon choices are
     * activity-alias manifest entries — documented there, not faked
     * here, because an alias needs a real alternate icon asset.
     */
    public static void applyTheme(Context context, int index) {
        if (index < 0 || index >= THEME_NAMES.length) {
            return;
        }
        prefs(context).edit()
                .putInt("theme_preset", index)
                .putInt("theme_bg", THEME_COLORS[index][0])
                .putInt("theme_surface", THEME_COLORS[index][1])
                .apply();
        Settings.setAccentColor(context, THEME_COLORS[index][2]);
    }

    public static int themeBackground(Context context) {
        return prefs(context).getInt("theme_bg", THEME_COLORS[0][0]);
    }

    public static int themeSurface(Context context) {
        return prefs(context).getInt("theme_surface", THEME_COLORS[0][1]);
    }

    public static int animatedBackground(Context context) {
        int index = prefs(context).getInt("animated_background", 0);
        return index < 0 || index >= BACKGROUND_NAMES.length ? 0 : index;
    }

    public static void setAnimatedBackground(Context context, int index) {
        prefs(context).edit().putInt("animated_background", index).apply();
    }

    // ------------------------------------------------- #90 battery saver

    /**
     * Battery saver gates (the toggle itself lives in Settings):
     * Lite is already light, so the saver only stops the extras —
     * animated backgrounds, feed previews, high-res thumbnails.
     * Screens ask here instead of reading the pref directly.
     */
    public static boolean batterySaverOn(Context context) {
        return Settings.batterySaver(context);
    }

    public static boolean animationsAllowed(Context context) {
        return !batterySaverOn(context) && animatedBackground(context) != 0;
    }

    public static boolean feedPreviewsAllowed(Context context) {
        return !batterySaverOn(context);
    }

    /** Thumbnail width cap: saver keeps grids on small thumbs. */
    public static int thumbnailMaxWidth(Context context) {
        return batterySaverOn(context) ? 320 : 720;
    }

    // ------------------------------------------------ #93 crash recovery

    /**
     * Startup recovery: LiteApp arms the watch, a clean exit disarms
     * it. If the next launch finds it still armed AND Diagnostics
     * recorded a crash, the app crashed — MainActivity offers the
     * recovery screen (ExtrasActivity mode "recovery": diagnostics,
     * clear caches, reset settings, continue). A force-stop or a
     * reboot leaves it armed without a crash record, so those never
     * trigger the dialog. Snippet in HOOKS-extras.md.
     */
    public static void armCrashWatch(Context context) {
        prefs(context).edit()
                .putBoolean("session_running", true)
                .putLong("session_start_ms", System.currentTimeMillis())
                .apply();
    }

    public static void markCleanExit(Context context) {
        prefs(context).edit().putBoolean("session_running", false).apply();
    }

    public static boolean crashRecoveryNeeded(Context context) {
        SharedPreferences p = prefs(context);
        if (!p.getBoolean("session_running", false)) {
            return false;
        }
        long start = p.getLong("session_start_ms", 0L);
        if (start <= 0) {
            return false;
        }
        long crashMs = lastCrashMs();
        long consumed = p.getLong("crash_consumed_ms", 0L);
        // Only a crash from the previous session counts, and only
        // once: an old crash in the log must not re-offer recovery
        // on every launch forever.
        return crashMs >= start - 5000L && crashMs > consumed;
    }

    /** Timestamp of the newest CRASH line in Diagnostics, or 0. */
    private static long lastCrashMs() {
        String log = Diagnostics.read();
        long latest = 0;
        for (String line : log.split("\\n")) {
            if (!line.contains("CRASH")) {
                continue;
            }
            // Diagnostics stamps lines "MM-dd HH:mm:ss".
            if (line.length() < 14) {
                continue;
            }
            try {
                java.util.Calendar cal = java.util.Calendar.getInstance();
                int month = Integer.parseInt(line.substring(0, 2)) - 1;
                int day = Integer.parseInt(line.substring(3, 5));
                int hour = Integer.parseInt(line.substring(6, 8));
                int minute = Integer.parseInt(line.substring(9, 11));
                int second = Integer.parseInt(line.substring(12, 14));
                cal.set(java.util.Calendar.MONTH, month);
                cal.set(java.util.Calendar.DAY_OF_MONTH, day);
                cal.set(java.util.Calendar.HOUR_OF_DAY, hour);
                cal.set(java.util.Calendar.MINUTE, minute);
                cal.set(java.util.Calendar.SECOND, second);
                cal.set(java.util.Calendar.MILLISECOND, 0);
                long ms = cal.getTimeInMillis();
                if (ms > System.currentTimeMillis() + 86400000L) {
                    // December crash read in January: last year.
                    cal.add(java.util.Calendar.YEAR, -1);
                    ms = cal.getTimeInMillis();
                }
                latest = Math.max(latest, ms);
            } catch (Exception ignored) {
            }
        }
        return latest;
    }

    public static void consumeCrashRecovery(Context context) {
        long crashMs = lastCrashMs();
        prefs(context).edit()
                .putLong("crash_consumed_ms",
                        Math.max(crashMs, System.currentTimeMillis()))
                .putBoolean("offer_recovery", false)
                .apply();
        markCleanExit(context);
        armCrashWatch(context);
    }

    /** Recovery action: drop caches and thumb files, keep the account. */
    public static void clearCaches(Context context) {
        deleteTree(context.getCacheDir());
        Diagnostics.log("Recovery: caches cleared");
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /**
     * Recovery action of last resort: allowlisted settings back to
     * defaults. Account, download folder grant, scrobble token and
     * history are deliberately kept.
     */
    public static void resetSettings(Context context) {
        SharedPreferences.Editor editor = prefs(context).edit();
        for (String key : BACKUP_KEYS.keySet()) {
            editor.remove(key);
        }
        editor.remove("widget_video_id").remove("widget_title")
                .remove("widget_channel").remove("widget_playing")
                .remove("update_last_check_ms")
                .remove("update_latest_seen")
                .apply();
        Diagnostics.log("Recovery: settings reset (account untouched)");
    }

    // --------------------------------------------------- #92 onboarding

    public static boolean onboardingDone(Context context) {
        return prefs(context).getBoolean("onboarding_done", false);
    }

    public static void setOnboardingDone(Context context, boolean done) {
        prefs(context).edit().putBoolean("onboarding_done", done).apply();
    }

    /** Interest topics picked in onboarding; seeds the guest feed. */
    public static List<String> interests(Context context) {
        List<String> out = new ArrayList<String>();
        String raw = prefs(context).getString("onboarding_interests", "");
        if (raw != null && !raw.isEmpty()) {
            for (String part : raw.split("\n")) {
                if (!part.isEmpty()) {
                    out.add(part);
                }
            }
        }
        return out;
    }

    public static void setInterests(Context context, List<String> topics) {
        StringBuilder sb = new StringBuilder();
        for (String topic : topics) {
            sb.append(topic).append('\n');
        }
        prefs(context).edit()
                .putString("onboarding_interests", sb.toString()).apply();
    }

    // ---------------------------------------------------- #100 donation

    /**
     * Support links. Only destinations that certainly exist: the
     * developer's GitHub and the project page (star / share / report
     * bugs). No payment link is invented — add a real one here when
     * the developer publishes it, and the About row follows.
     */
    public static final String[][] DONATION_LINKS = {
            {"Star on GitHub", "https://github.com/shivytyahoo/YouGlideTube-Lite"},
            {"Developer on GitHub", "https://github.com/shivytyahoo"},
            {"Project page", "https://github.com/shivytyahoo/YouGlideTube-Lite"},
            {"Report a bug", "https://github.com/shivytyahoo/YouGlideTube-Lite/issues"},
    };

    // --------------------------------------------------- #72 scrobbling

    /**
     * ListenBrainz only (Last.fm needs an API key/secret pair Lite
     * does not have — honest partial). The user pastes their token
     * from listenbrainz.org settings; it stays in lite_prefs, is
     * excluded from backups by the secret-key filter, and is never
     * logged. Music playback hooks call nowPlaying on start and
     * scrobble once half the track (or 4 minutes) has played.
     */
    private static final String LB_BASE = "https://api.listenbrainz.org/1";

    public static boolean scrobbleConfigured(Context context) {
        return !prefs(context).getString("listenbrainz_token", "").isEmpty();
    }

    public static String scrobbleUser(Context context) {
        return prefs(context).getString("listenbrainz_user", "");
    }

    /**
     * Legacy setter: an empty token disconnects (and clears the user
     * name). Prefer connectScrobbleToken, which validates first and
     * only saves a token ListenBrainz accepts.
     */
    public static void setScrobbleToken(Context context, String token) {
        String cleaned = token == null ? "" : token.trim();
        SharedPreferences.Editor editor = prefs(context).edit()
                .putString("listenbrainz_token", cleaned);
        if (cleaned.isEmpty()) {
            editor.remove("listenbrainz_user");
        }
        editor.apply();
    }

    public static void disconnectScrobble(Context context) {
        prefs(context).edit()
                .remove("listenbrainz_token")
                .remove("listenbrainz_user")
                .apply();
    }

    /** Validates the token, and only then saves token + user name. */
    public static void connectScrobbleToken(
            final Context context, final String token,
            final InnerTube.Callback<String> cb) {
        final String cleaned = token == null ? "" : token.trim();
        if (cleaned.isEmpty()) {
            deliverError(cb, "Paste your ListenBrainz token first.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String user = validateToken(cleaned);
                    prefs(context).edit()
                            .putString("listenbrainz_token", cleaned)
                            .putString("listenbrainz_user", user)
                            .apply();
                    deliver(cb, user);
                } catch (Exception e) {
                    deliverError(cb, e.getMessage());
                }
            }
        });
    }

    private static String validateToken(String token) throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Token " + token);
        headers.put("User-Agent", "YouGlideTube-Lite");
        String text = new String(
                getBytes(LB_BASE + "/validate-token", headers),
                StandardCharsets.UTF_8);
        JSONObject root = new JSONObject(text);
        if (!root.optBoolean("valid")) {
            throw new Exception("ListenBrainz refused that token.");
        }
        return root.optString("user_name");
    }

    // Playback hooks: music screens call these; the threshold and
    // de-dupe rules live here so every caller scrobbles the same way.
    private static volatile String scrobbleHookKey = "";
    private static volatile long scrobbleHookStartMs;
    private static volatile boolean scrobbleHookSent;

    public static void onTrackStarted(Context context, String artist,
                                      String track, long durationMs) {
        scrobbleHookKey = artist + "|" + track;
        scrobbleHookStartMs = System.currentTimeMillis();
        scrobbleHookSent = false;
        scrobbleNowPlaying(context, artist, track, durationMs);
    }

    /** Call on pause/skip/end with how long the track actually played. */
    public static void onTrackFinished(Context context, String artist,
                                       String track, long durationMs,
                                       long playedMs) {
        String key = artist + "|" + track;
        if (scrobbleHookSent && key.equals(scrobbleHookKey)) {
            return;
        }
        long threshold = durationMs > 0
                ? Math.min(durationMs / 2, 4L * 60 * 1000)
                : 4L * 60 * 1000;
        if (durationMs > 0 && durationMs < 30000) {
            return; // too short to scrobble, per ListenBrainz rules
        }
        if (playedMs >= threshold) {
            scrobbleHookSent = true;
            scrobbleTrack(context, artist, track, durationMs,
                    scrobbleHookStartMs);
        }
    }

    /** Validates the saved token and stores the user name. */
    public static void validateScrobbleToken(
            final Context context, final InnerTube.Callback<String> cb) {
        final String token = prefs(context)
                .getString("listenbrainz_token", "");
        if (token.isEmpty()) {
            deliverError(cb, "Paste your ListenBrainz token first.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String user = validateToken(token);
                    prefs(context).edit()
                            .putString("listenbrainz_user", user).apply();
                    deliver(cb, user);
                } catch (Exception e) {
                    if (e.getMessage() != null
                            && e.getMessage().contains("refused")) {
                        prefs(context).edit()
                                .remove("listenbrainz_user").apply();
                    }
                    deliverError(cb, e.getMessage());
                }
            }
        });
    }

    public static void scrobbleNowPlaying(Context context, String artist,
                                          String track, long durationMs) {
        submitListen(context, "playing_now", artist, track, durationMs, 0L);
    }

    public static void scrobbleTrack(Context context, String artist,
                                     String track, long durationMs,
                                     long listenedAtMs) {
        submitListen(context, "single", artist, track, durationMs,
                listenedAtMs > 0 ? listenedAtMs : System.currentTimeMillis());
    }

    private static void submitListen(final Context context, final String type,
                                     final String artist, final String track,
                                     final long durationMs,
                                     final long listenedAtMs) {
        final String token = prefs(context).getString("listenbrainz_token", "");
        if (token.isEmpty() || artist == null || artist.isEmpty()
                || track == null || track.isEmpty()) {
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject meta = new JSONObject();
                    meta.put("artist_name", artist);
                    meta.put("track_name", track);
                    if (durationMs > 0) {
                        JSONObject additional = new JSONObject();
                        additional.put("duration_ms", durationMs);
                        additional.put("media_player", "YouGlideTube Lite");
                        meta.put("additional_info", additional);
                    }
                    JSONObject payloadItem = new JSONObject();
                    payloadItem.put("track_metadata", meta);
                    if (listenedAtMs > 0) {
                        payloadItem.put("listened_at", listenedAtMs / 1000L);
                    }
                    JSONArray payload = new JSONArray();
                    payload.put(payloadItem);
                    JSONObject body = new JSONObject();
                    body.put("listen_type", type);
                    body.put("payload", payload);
                    Map<String, String> headers =
                            new LinkedHashMap<String, String>();
                    headers.put("Content-Type", "application/json");
                    headers.put("Authorization", "Token " + token);
                    headers.put("User-Agent", "YouGlideTube-Lite");
                    Http.postJson(LB_BASE + "/submit-listens",
                            body.toString(), headers);
                    Diagnostics.log("ListenBrainz " + type + " sent");
                } catch (Exception e) {
                    Diagnostics.log("ListenBrainz " + type + " failed: "
                            + e.getMessage());
                }
            }
        });
    }

    // ------------------------------------------- #94 widget data bridge

    /**
     * Now-playing snapshot the home-screen widget reads. The watch
     * page hook writes it beside PlaybackService.update (widgets run
     * in a receiver with no player access); the widget's buttons send
     * the same PlaybackService actions the notification uses.
     */
    public static void publishNowPlaying(Context context, String videoId,
                                         String title, String channel,
                                         boolean playing) {
        SharedPreferences prefs = prefs(context);
        boolean unchanged = (videoId == null ? "" : videoId)
                        .equals(prefs.getString("widget_video_id", ""))
                && (title == null ? "" : title)
                        .equals(prefs.getString("widget_title", ""))
                && (channel == null ? "" : channel)
                        .equals(prefs.getString("widget_channel", ""))
                && playing == prefs.getBoolean("widget_playing", false);
        prefs.edit()
                .putString("widget_video_id", videoId == null ? "" : videoId)
                .putString("widget_title", title == null ? "" : title)
                .putString("widget_channel", channel == null ? "" : channel)
                .putBoolean("widget_playing", playing)
                .putLong("widget_updated_ms", System.currentTimeMillis())
                .apply();
        // Refresh the widget only on a real state change.
        if (!unchanged) {
            NowPlayingWidget.refresh(context);
        }
    }

    /** Play/pause flips without re-sending title/channel. */
    public static void publishPlaybackState(Context context,
                                            boolean playing) {
        SharedPreferences prefs = prefs(context);
        if (prefs.getString("widget_video_id", "").isEmpty()) {
            return;
        }
        publishNowPlaying(context,
                prefs.getString("widget_video_id", ""),
                prefs.getString("widget_title", ""),
                prefs.getString("widget_channel", ""), playing);
    }

    public static void clearNowPlaying(Context context) {
        prefs(context).edit()
                .remove("widget_video_id").remove("widget_title")
                .remove("widget_channel")
                .putBoolean("widget_playing", false)
                .putLong("widget_updated_ms", System.currentTimeMillis())
                .apply();
        NowPlayingWidget.refresh(context);
    }

    /**
     * History changed: refresh the recent-videos widget, de-duped by
     * the newest entry so repeated history writes do not churn it.
     */
    public static void notifyHistoryChanged(Context context) {
        java.util.List<Models.VideoItem> history = History.list(context);
        String key = history.isEmpty() ? ""
                : history.get(0).id + "|" + history.size();
        SharedPreferences prefs = prefs(context);
        if (key.equals(prefs.getString("widget_recent_key", null))) {
            return;
        }
        prefs.edit().putString("widget_recent_key", key).apply();
        io.github.shivytyahoo.youglidetube.lite.RecentWidget
                .refresh(context);
    }

    // ------------------------------------------------------------ helpers

    /** GET with headers (Http only offers a user-agent variant). */
    private static byte[] getBytes(String url, Map<String, String> headers)
            throws Exception {
        java.net.HttpURLConnection conn =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection(Settings.proxy());
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            conn.setRequestProperty(e.getKey(), e.getValue());
        }
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream();
            if (in == null) {
                throw new java.io.IOException("HTTP " + code);
            }
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > 8 * 1024 * 1024) {
                    throw new java.io.IOException("Response too large");
                }
            }
            in.close();
            if (code >= 400) {
                throw new java.io.IOException("HTTP " + code);
            }
            return out.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String randomHex(int bytes) {
        byte[] raw = new byte[bytes];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder();
        for (byte b : raw) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static <T> void deliver(final InnerTube.Callback<T> cb, final T result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final InnerTube.Callback<?> cb, String message) {
        final String text = message == null ? "Network error" : message;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(text);
            }
        });
    }
}
