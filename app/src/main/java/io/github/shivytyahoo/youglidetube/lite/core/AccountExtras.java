package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.shivytyahoo.youglidetube.lite.core.Models.Page;
import io.github.shivytyahoo.youglidetube.lite.core.Models.VideoItem;

/**
 * Account depth for Lite, hand-written: multiple account slots (#43),
 * comment writes (#48), watch-history sync (#50) and the notifications
 * inbox (#52). Concepts follow the main app; every line here is fresh.
 *
 * Multi-account design (lightest honest shape around the existing Auth):
 * Auth keeps one session in the "lite_auth" prefs file, every value
 * already encrypted at rest (AndroidKeyStore AES-GCM, "enc:" prefix).
 * A slot is a verbatim snapshot of those encrypted strings plus the
 * display name/avatar/kind, kept in "lite_accounts". Plaintext tokens
 * and cookies never exist outside Auth, are never logged, and a slot
 * can only be read by this app on this device (the keystore key does
 * not leave it), so slots are useless in a backup — backup excludes
 * them on purpose (see SystemExtras).
 *
 * Switching writes the slot's encrypted values back into "lite_auth".
 * Auth caches its session in memory with no reload hook, so a switch
 * restarts the process (restartApp) unless the integrator adds the
 * small Auth.reload() hook documented in HOOKS-extras.md, in which
 * case switchTo(..., false) + Auth.reload() is instant.
 *
 * Guest behaviour: every network write refuses with a plain "Sign in
 * to ..." error and sends nothing. Reads that need an account say so.
 * Callbacks always run on the main thread.
 */
public final class AccountExtras {

    private static final String AUTH_PREFS = "lite_auth";
    private static final String SLOT_PREFS = "lite_accounts";
    private static final String PREFS = "lite_prefs";
    private static final String KEY_SLOTS = "slots_json";
    private static final String KEY_ACTIVE = "active_slot";
    private static final String KEY_HISTORY_PAUSED = "history_paused";
    private static final String KEY_NOTIF_DISMISSED = "notif_dismissed_ids";
    private static final String KEY_NOTIF_READ = "notif_read_ids";
    private static final int MAX_SLOTS = 6;

    /** Encrypted Auth fields a slot snapshots; expires_at is a long. */
    private static final String[] SESSION_KEYS = {
            "cookie", "access_token", "refresh_token",
            "account_name", "account_handle", "account_byline",
            "avatar_url", "page_id",
    };

    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "2.20251203.01.00";
    private static final String TV_UA =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold "
                    + "(unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)";
    private static final String TV_VERSION = "7.20260901.15.00";
    private static final String ORIGIN = "https://www.youtube.com";

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String visitorData;
    private static volatile String visitorLocale = "";

    private AccountExtras() {
    }

    // ------------------------------------------------------ #43 slots

    /** One saved account. Never carries a token in readable form. */
    public static final class Slot {
        public String id = "";
        public String name = "";
        public String handle = "";
        public String byline = "";
        public String avatarUrl = "";
        /** "web" (cookie session) or "tv" (device-code OAuth). */
        public String kind = "";
        public long savedMs;
        public boolean active;
    }

    public static List<Slot> slots(Context context) {
        List<Slot> out = new ArrayList<Slot>();
        String active = slotPrefs(context).getString(KEY_ACTIVE, "");
        for (JSONObject o : slotObjects(context)) {
            Slot slot = new Slot();
            slot.id = o.optString("id");
            slot.name = o.optString("name");
            slot.handle = o.optString("handle");
            slot.byline = o.optString("byline");
            slot.avatarUrl = o.optString("avatar");
            slot.kind = o.optString("kind");
            slot.savedMs = o.optLong("savedMs");
            slot.active = slot.id.equals(active);
            out.add(slot);
        }
        return out;
    }

    public static String activeSlotId(Context context) {
        return slotPrefs(context).getString(KEY_ACTIVE, "");
    }

    /** Sign-out: no slot is active, saved slots stay for switching. */
    public static void clearActiveSlot(Context context) {
        slotPrefs(context).edit().remove(KEY_ACTIVE).commit();
    }

    private static String handleKey(String handle) {
        if (handle == null) {
            return "";
        }
        String key = handle.trim().toLowerCase(java.util.Locale.US);
        return key.startsWith("@") ? key.substring(1) : key;
    }

    /** SHA-256 of the page id, so the raw id never sits in slot JSON. */
    private static String identityHash(String pageId) {
        if (pageId == null || pageId.isEmpty()) {
            return "";
        }
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(pageId.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Snapshots the live Auth session into its slot (creating one the
     * first time, refreshing it after). Call after every successful
     * sign-in and before sign-out / add-account, so the account the
     * user is leaving is never lost. Returns null when guest.
     */
    public static synchronized Slot captureCurrent(Context context) {
        Auth auth = Auth.get(context);
        if (!auth.signedIn()) {
            return null;
        }
        SharedPreferences authPrefs =
                context.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE);
        JSONObject session = new JSONObject();
        try {
            for (String key : SESSION_KEYS) {
                String value = authPrefs.getString(key, null);
                if (value != null) {
                    session.put(key, value); // already encrypted at rest
                }
            }
            session.put("expires_at", authPrefs.getLong("expires_at", 0L));
        } catch (Exception e) {
            Diagnostics.log("Account slot capture failed: " + e.getMessage());
            return null;
        }
        String kind = auth.oauthSession() ? "tv" : "web";
        String name = auth.accountName() == null ? "" : auth.accountName();
        String handle = auth.accountHandle() == null
                ? "" : auth.accountHandle();
        String byline = auth.accountByline() == null
                ? "" : auth.accountByline();
        // Identity match is page_id (hashed at rest in the slot) or
        // handle, never the display name: two accounts can share a
        // name, and matching on it overwrote the wrong slot.
        String pageHash = identityHash(auth.pageIdForSlot());
        String handleKey = handleKey(handle);
        List<JSONObject> all = slotObjects(context);
        JSONObject match = null;
        if (!pageHash.isEmpty()) {
            for (JSONObject o : all) {
                if (pageHash.equals(o.optString("pageHash"))) {
                    match = o;
                    break;
                }
            }
        }
        if (match == null && !handleKey.isEmpty()) {
            for (JSONObject o : all) {
                if (handleKey.equals(handleKey(o.optString("handle")))) {
                    match = o;
                    break;
                }
            }
        }
        if (match == null) {
            // The active slot only counts when it has no identity yet
            // (captured at sign-in, identity still loading) or the
            // live identity is still unknown; otherwise this is a
            // different account and gets its own slot.
            String activeId = activeSlotId(context);
            for (JSONObject o : all) {
                if (o.optString("id").equals(activeId)
                        && kind.equals(o.optString("kind"))
                        && (o.optString("pageHash").isEmpty()
                                && o.optString("handle").isEmpty()
                                || pageHash.isEmpty()
                                        && handleKey.isEmpty())) {
                    match = o;
                    break;
                }
            }
        }
        try {
            if (match == null) {
                if (all.size() >= MAX_SLOTS) {
                    Diagnostics.log("Account slots full (" + MAX_SLOTS + ")");
                    return null;
                }
                match = new JSONObject();
                match.put("id", "slot-" + System.currentTimeMillis());
                all.add(match);
            }
            match.put("name", name);
            match.put("handle", handle);
            match.put("byline", byline);
            if (!pageHash.isEmpty()) {
                match.put("pageHash", pageHash);
            }
            match.put("avatar", auth.avatarUrl() == null ? "" : auth.avatarUrl());
            match.put("kind", kind);
            match.put("savedMs", System.currentTimeMillis());
            match.put("session", session);
        } catch (Exception e) {
            return null;
        }
        saveSlots(context, all);
        slotPrefs(context).edit()
                .putString(KEY_ACTIVE, match.optString("id")).commit();
        Slot slot = new Slot();
        slot.id = match.optString("id");
        slot.name = name;
        slot.handle = handle;
        slot.byline = byline;
        slot.avatarUrl = match.optString("avatar");
        slot.kind = kind;
        slot.savedMs = match.optLong("savedMs");
        slot.active = true;
        Diagnostics.log("Account slot saved (" + kind + ", "
                + (name.isEmpty() ? "unnamed" : "named") + ")");
        return slot;
    }

    /**
     * Makes a saved slot the live session: captures the current one
     * first, then restores the target's encrypted values into Auth's
     * store. With restart=true the process restarts so Auth re-reads
     * them (required until Auth.reload() exists — see HOOKS-extras.md).
     */
    public static synchronized boolean switchTo(Context context, String slotId,
                                                boolean restart) {
        captureCurrent(context);
        JSONObject target = null;
        for (JSONObject o : slotObjects(context)) {
            if (o.optString("id").equals(slotId)) {
                target = o;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        JSONObject session = target.optJSONObject("session");
        if (session == null) {
            return false;
        }
        SharedPreferences.Editor editor = context
                .getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE).edit();
        editor.clear();
        for (String key : SESSION_KEYS) {
            String value = session.optString(key, "");
            if (!value.isEmpty()) {
                editor.putString(key, value);
            }
        }
        editor.putLong("expires_at", session.optLong("expires_at", 0L));
        // commit() before the restart: apply() can lose the race with
        // System.exit and resurrect the previous account.
        editor.commit();
        slotPrefs(context).edit().putString(KEY_ACTIVE, slotId).commit();
        Diagnostics.log("Account switched to slot (" + target.optString("kind")
                + "), restart=" + restart);
        if (restart) {
            restartApp(context);
        }
        return true;
    }

    /** Guest is a first-class slot: capture, sign out, restart. */
    public static synchronized void switchToGuest(Context context, boolean restart) {
        captureCurrent(context);
        Auth.get(context).signOut();
        slotPrefs(context).edit().remove(KEY_ACTIVE).commit();
        Diagnostics.log("Switched to guest, restart=" + restart);
        if (restart) {
            restartApp(context);
        }
    }

    /**
     * "Add account": keeps the current account in its slot, signs out,
     * and restarts into the normal sign-in flow. The new sign-in is
     * captured by the post-sign-in captureCurrent hook.
     */
    public static synchronized void prepareAddAccount(Context context) {
        captureCurrent(context);
        Auth.get(context).signOut();
        slotPrefs(context).edit().remove(KEY_ACTIVE).commit();
        restartApp(context);
    }

    /** Removes a slot. Removing the active one also signs out. */
    public static synchronized boolean removeSlot(Context context, String slotId,
                                                  boolean restartIfActive) {
        List<JSONObject> all = slotObjects(context);
        boolean removed = false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).optString("id").equals(slotId)) {
                all.remove(i);
                removed = true;
            }
        }
        if (!removed) {
            return false;
        }
        saveSlots(context, all);
        if (slotId.equals(activeSlotId(context))) {
            Auth.get(context).signOut();
            slotPrefs(context).edit().remove(KEY_ACTIVE).commit();
            if (restartIfActive) {
                restartApp(context);
            }
        }
        return true;
    }

    /**
     * Clean process restart into the launcher activity. Used after an
     * account switch because Auth holds its session in memory; the
     * restart is also what clears every per-account cache honestly.
     */
    public static void restartApp(Context context) {
        Context app = context.getApplicationContext();
        Intent launch = app.getPackageManager()
                .getLaunchIntentForPackage(app.getPackageName());
        if (launch == null) {
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        int flags = PendingIntent.FLAG_CANCEL_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(app, 9771, launch, flags);
        AlarmManager alarms =
                (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (alarms != null) {
            alarms.set(AlarmManager.RTC, System.currentTimeMillis() + 250L, pending);
        }
        System.exit(0);
    }

    private static SharedPreferences slotPrefs(Context context) {
        return context.getSharedPreferences(SLOT_PREFS, Context.MODE_PRIVATE);
    }

    private static List<JSONObject> slotObjects(Context context) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            JSONArray array = new JSONArray(
                    slotPrefs(context).getString(KEY_SLOTS, "[]"));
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

    private static void saveSlots(Context context, List<JSONObject> all) {
        JSONArray array = new JSONArray();
        for (JSONObject o : all) {
            array.put(o);
        }
        // commit(): slots are written right before restarts.
        slotPrefs(context).edit().putString(KEY_SLOTS, array.toString()).commit();
    }

    // ------------------------------------------------- #50 history sync

    public static boolean historyPaused(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_HISTORY_PAUSED, false);
    }

    /** Pausing stops the server ping and (via the hook) local saves. */
    public static void setHistoryPaused(Context context, boolean paused) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_HISTORY_PAUSED, paused).apply();
    }

    /**
     * The watch-history beacon, same method the main app proved: one
     * GET to the player response's videostatsPlaybackUrl (host s. ->
     * www.) with fmt/rtn/rt set, then the watchtime URL with
     * st/et/cmt = position and final=1. Params are SET, never
     * appended, and the server-issued cpn in the URL is kept — an
     * appended random cpn answers 204 and records nothing. The
     * SAPISIDHASH/bearer is signed for www, the stats host, or the
     * ping lands unauthenticated and is silently dropped.
     *
     * Pass the two tracking URLs from the player response (the hook in
     * HOOKS-extras.md shows where InnerTube must surface them; today
     * PlayerResult does not carry them, so this is ready-but-unwired
     * until that two-field hook lands). Guest or paused: no request.
     * Fire-and-forget on a background thread; result is only logged.
     */
    public static void pingWatchHistory(final Context context,
                                        final String playbackUrl,
                                        final String watchtimeUrl,
                                        final double positionSeconds) {
        if (historyPaused(context) || !Auth.get(context).signedIn()) {
            return;
        }
        if (playbackUrl == null && watchtimeUrl == null) {
            return;
        }
        final Auth auth = Auth.get(context);
        final boolean oauth = auth.oauthSession();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (playbackUrl != null) {
                        Map<String, String> p = new LinkedHashMap<String, String>();
                        p.put("fmt", "251");
                        p.put("rtn", "0");
                        p.put("rt", "0");
                        statsGet(auth, oauth, playbackUrl, p);
                    }
                    if (watchtimeUrl != null) {
                        String pos = String.format(java.util.Locale.US,
                                "%.3f", Math.max(0, positionSeconds));
                        Map<String, String> p = new LinkedHashMap<String, String>();
                        p.put("st", pos);
                        p.put("et", pos);
                        p.put("cmt", pos);
                        p.put("final", "1");
                        statsGet(auth, oauth, watchtimeUrl, p);
                    }
                    Diagnostics.log("History sync ping sent ("
                            + (oauth ? "TV OAuth" : "cookie") + ")");
                } catch (Exception e) {
                    Diagnostics.log("History sync ping failed: " + e.getMessage());
                }
            }
        });
    }

    private static void statsGet(Auth auth, boolean oauth, String rawUrl,
                                 Map<String, String> params) throws Exception {
        String url = rawUrl.replace("://s.youtube.com", "://www.youtube.com");
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        Map<String, String> query = new LinkedHashMap<String, String>();
        if (q >= 0) {
            for (String pair : url.substring(q + 1).split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && !query.containsKey(pair.substring(0, eq))) {
                    query.put(pair.substring(0, eq), pair.substring(eq + 1));
                }
            }
        }
        query.put("ver", "2");
        query.put("c", oauth ? "tvhtml5" : "web");
        query.put("cbrver", oauth ? TV_VERSION : WEB_VERSION);
        query.put("cver", oauth ? TV_VERSION : WEB_VERSION);
        query.putAll(params);
        StringBuilder sb = new StringBuilder(base).append('?');
        boolean first = true;
        for (Map.Entry<String, String> e : query.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        HttpURLConnection conn =
                (HttpURLConnection) new URL(sb.toString()).openConnection(Settings.proxy());
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", oauth ? TV_UA : WEB_UA);
        conn.setRequestProperty("Origin", ORIGIN);
        conn.setRequestProperty("Referer", ORIGIN + "/");
        for (Map.Entry<String, String> e : auth.authHeaders(ORIGIN).entrySet()) {
            conn.setRequestProperty(e.getKey(), e.getValue());
        }
        try {
            int code = conn.getResponseCode();
            if (code >= 400) {
                throw new IOException("HTTP " + code);
            }
        } finally {
            conn.disconnect();
        }
    }

    /**
     * The account's server history (FEhistory), newest first, plus the
     * Clear-all feedback token the page issued. Guest: clear error.
     */
    public static final class ServerHistory {
        public final Page page = new Page();
        public String clearToken = "";
    }

    public static void fetchServerHistory(final Context context,
                                          final String continuation,
                                          final InnerTube.Callback<ServerHistory> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to see your account history.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = signedBody(context);
                    if (continuation != null && !continuation.isEmpty()) {
                        body.put("continuation", continuation);
                    } else {
                        body.put("browseId", "FEhistory");
                    }
                    JSONObject root = postSigned(context, "browse", body);
                    ServerHistory out = new ServerHistory();
                    harvestVideos(root, out.page, 0);
                    out.page.continuation = findContinuation(root, 0);
                    out.clearToken = findFeedbackToken(root, 0);
                    deliver(cb, out);
                } catch (Exception e) {
                    deliverError(cb, friendly(e, "load your history"));
                }
            }
        });
    }

    /**
     * Clears the server history by posting the FEhistory page's own
     * feedback token to youtubei/v1/feedback (the main app's proven
     * route). Without the token this refuses instead of faking a
     * local-only clear the next fetch would undo.
     */
    public static void clearServerHistory(final Context context,
                                          final String clearToken,
                                          final InnerTube.Callback<Boolean> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to clear your account history.");
            return;
        }
        if (clearToken == null || clearToken.isEmpty()) {
            deliverError(cb, "Open account history once, then clear it.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = signedBody(context);
                    JSONArray tokens = new JSONArray();
                    tokens.put(clearToken);
                    body.put("feedbackTokens", tokens);
                    postSigned(context, "feedback", body);
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, friendly(e, "clear your history"));
                }
            }
        });
    }

    // ------------------------------------------- #52 notifications inbox

    /** One server notification, described only as far as it parsed. */
    public static final class Notice {
        public String id = "";
        public String title = "";
        public String timeText = "";
        public String thumbUrl = "";
        public String videoId = "";
        public String channelId = "";
        public String commentId = "";
        public String postId = "";
        public boolean isShorts;
        public boolean read;
    }

    public static final class NoticePage {
        public final List<Notice> notices = new ArrayList<Notice>();
        public String continuation;
        /** Server-reported unseen count, -1 when it reports none. */
        public int unseenCount = -1;
    }

    /**
     * The account inbox (browse FEnotifications). The main app marks
     * this browse id UNVERIFIED — no shipped code had fetched it — so
     * the parser is defensive: it walks notificationRenderer /
     * notificationViewModel nodes, keeps only items it can fully
     * describe (a title and a target), logs a renderer census to
     * Diagnostics, and drops the rest rather than showing raw JSON.
     * Dismissed/read state is local (the server dismiss endpoint is
     * not proven); ExtrasActivity merges the local new-uploads inbox
     * from NotificationsCheck underneath.
     */
    public static void fetchNotifications(final Context context,
                                          final String continuation,
                                          final InnerTube.Callback<NoticePage> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to see notifications.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                // Ladder on the device-proven signed path (the old
                // AccountExtras signed headers 400'd here while Home/
                // Subscriptions loaded): FEnotifications browse first,
                // then the notification menu endpoint the web bell
                // uses. Exact server error logged per attempt.
                Exception last = null;
                NoticePage firstPage = null;
                // The web bell's own endpoint first (browse
                // FEnotifications answers 400 INVALID_ARGUMENT on
                // device); it needs the menu request type or the
                // server returns an empty shell with zero items.
                String[] paths = continuation != null
                        && !continuation.isEmpty()
                        ? new String[]{"browse"}
                        : new String[]{
                                "notification/get_notification_menu",
                                "browse"};
                for (String path : paths) {
                    try {
                        JSONObject extra = new JSONObject();
                        if (continuation != null
                                && !continuation.isEmpty()) {
                            extra.put("continuation", continuation);
                        } else if ("browse".equals(path)) {
                            extra.put("browseId", "FEnotifications");
                        } else {
                            extra.put("notificationsMenuRequestType",
                                    "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX");
                        }
                        JSONObject root = InnerTube.signedPost(path, extra);
                        NoticePage page = parseNotices(context, root);
                        Diagnostics.log("Notifications inbox via " + path
                                + " parsed " + page.notices.size()
                                + " items renderers="
                                + countKey(root, "notificationRenderer", 0)
                                + " viewModels="
                                + countKey(root, "notificationViewModel", 0));
                        if (page.notices.isEmpty()
                                && countKey(root, "notificationRenderer", 0)
                                        + countKey(root,
                                                "notificationViewModel", 0)
                                        == 0
                                && continuation == null
                                && paths.length > 1
                                && !path.equals(paths[paths.length - 1])) {
                            // Keep it: if the next path fails, this
                            // page still delivers instead of an error.
                            firstPage = page;
                            continue;
                        }
                        deliver(cb, page);
                        return;
                    } catch (Exception e) {
                        last = e;
                        Diagnostics.log("Notifications inbox via " + path
                                + " failed: " + e.getMessage());
                    }
                }
                if (firstPage != null) {
                    deliver(cb, firstPage);
                    return;
                }
                deliverError(cb, friendly(last, "load notifications"));
            }
        });
    }

    private static int countKey(Object node, String key, int depth) {
        if (node == null || depth > 18) {
            return 0;
        }
        int count = 0;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has(key)) {
                count++;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    count += countKey(o.opt(names.optString(i)), key,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                count += countKey(a.opt(i), key, depth + 1);
            }
        }
        return count;
    }

    static NoticePage parseNotices(Context context, JSONObject root) {
        NoticePage page = new NoticePage();
        Set<String> dismissed = stringSet(context, KEY_NOTIF_DISMISSED);
        Set<String> read = stringSet(context, KEY_NOTIF_READ);
        Set<String> seen = new LinkedHashSet<String>();
        int[] census = new int[3];
        String[] firstKeys = new String[1];
        collectNotices(root, page, dismissed, read, seen, 0,
                census, firstKeys);
        page.continuation = findContinuation(root, 0);
        page.unseenCount = findCount(root, 0);
        if (page.unseenCount < 0) {
            int unread = 0;
            for (Notice notice : page.notices) {
                if (!notice.read) {
                    unread++;
                }
            }
            page.unseenCount = unread;
        }
        Diagnostics.log("Notifications parse renderers=" + census[0]
                + " parsed=" + page.notices.size()
                + " dropped=" + census[1]
                + " filtered=" + census[2]
                + " unseen=" + page.unseenCount
                + " firstKeys=" + firstKeys[0]);
        return page;
    }

    /** First unseenCount/notificationCount the feed reports. */
    private static int findCount(Object node, int depth) {
        if (node == null || depth > 18) {
            return -1;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            for (String key : new String[]{"unseenCount",
                    "notificationCount", "unreadCount"}) {
                Object value = o.opt(key);
                if (value instanceof Number) {
                    return ((Number) value).intValue();
                }
                if (value instanceof String) {
                    try {
                        return Integer.parseInt((String) value);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    int found = findCount(o.opt(names.optString(i)),
                            depth + 1);
                    if (found >= 0) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                int found = findCount(a.opt(i), depth + 1);
                if (found >= 0) {
                    return found;
                }
            }
        }
        return -1;
    }

    private static void collectNotices(Object node, NoticePage page,
                                       Set<String> dismissed, Set<String> read,
                                       Set<String> seen, int depth,
                                       int[] census, String[] firstKeys) {
        if (node == null || depth > 18 || page.notices.size() >= 60) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject renderer = o.optJSONObject("notificationRenderer");
            if (renderer == null) {
                renderer = o.optJSONObject("notificationViewModel");
            }
            if (renderer != null) {
                census[0]++;
                if (firstKeys[0] == null) {
                    JSONArray keys = renderer.names();
                    firstKeys[0] = keys == null ? "[]" : keys.toString();
                }
                Notice notice = noticeFrom(renderer);
                if (notice == null) {
                    census[1]++;
                } else {
                    if (dismissed.contains(notice.id)) {
                        census[2]++;
                        // Dismissed means gone: never resurrect as a
                        // read row on reload.
                        JSONArray names0 = o.names();
                        if (names0 != null) {
                            for (int i = 0; i < names0.length(); i++) {
                                collectNotices(
                                        o.opt(names0.optString(i)), page,
                                        dismissed, read, seen, depth + 1,
                                        census, firstKeys);
                            }
                        }
                        return;
                    }
                    // Same id twice in one page (generic/shared id
                    // fields): keep both, suffix the duplicate,
                    // instead of silently dropping every item.
                    String baseId = notice.id;
                    int suffix = 2;
                    while (!seen.add(notice.id)) {
                        notice.id = baseId + "#" + suffix++;
                    }
                    notice.read = notice.read || read.contains(baseId);
                    page.notices.add(notice);
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectNotices(o.opt(names.optString(i)), page,
                            dismissed, read, seen, depth + 1,
                            census, firstKeys);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectNotices(a.opt(i), page, dismissed, read, seen,
                        depth + 1, census, firstKeys);
            }
        }
    }

    /**
     * One notificationRenderer / notificationViewModel. The menu
     * endpoint's shape varies by client: text fields arrive as
     * plain strings on some clients and {simpleText}/{runs}/
     * {content} objects on others (the main app's youtubeText
     * handles both; Lite only handled objects, so every item
     * dropped and the inbox parsed 0 of 9). Targets hide in
     * watch/reel endpoints or only in the navigation URL.
     */
    private static Notice noticeFrom(JSONObject r) {
        Notice notice = new Notice();
        notice.title = clean(textField(r, "shortMessage", "longMessage",
                "title", "message", "header", "bodyText", "text",
                "description", "subtitle"));
        notice.timeText = clean(textField(r, "sentTimeText", "sentTime",
                "timeText", "timestampText", "publishedTimeText"));
        notice.thumbUrl = thumbFrom(r, "videoThumbnail", "thumbnail",
                "icon", "image", "avatar");
        JSONObject endpoint = findObject(r, "watchEndpoint", 0);
        if (endpoint == null) {
            endpoint = findObject(r, "reelWatchEndpoint", 0);
        }
        if (endpoint != null) {
            notice.videoId = str(endpoint, "videoId");
        }
        if (notice.videoId.isEmpty()) {
            notice.videoId = videoIdFromUrls(r);
        }
        if (notice.videoId.isEmpty()) {
            String found = findString(r, "videoId", 0);
            if (found.matches("[A-Za-z0-9_-]{6,20}")) {
                notice.videoId = found;
            }
        }
        notice.channelId = channelIdFrom(r, 0);
        java.util.List<String> urls = new ArrayList<String>();
        collectStrings(r, urls, 0);
        for (String value : urls) {
            if (value.contains("/shorts/")) {
                notice.isShorts = true;
            }
            int lc = value.indexOf("lc=");
            if (lc >= 0 && notice.commentId.isEmpty()) {
                String rest = value.substring(lc + 3);
                int end = 0;
                while (end < rest.length()
                        && (Character.isLetterOrDigit(rest.charAt(end))
                                || rest.charAt(end) == '_'
                                || rest.charAt(end) == '-'
                                || rest.charAt(end) == '.')) {
                    end++;
                }
                notice.commentId = rest.substring(0, end);
            }
            int post = value.indexOf("/post/");
            if (post >= 0 && notice.postId.isEmpty()) {
                String rest = value.substring(post + 6);
                int end = 0;
                while (end < rest.length()
                        && (Character.isLetterOrDigit(rest.charAt(end))
                                || rest.charAt(end) == '_'
                                || rest.charAt(end) == '-')) {
                    end++;
                }
                notice.postId = rest.substring(0, end);
            }
        }
        notice.read = r.optBoolean("isRead", false)
                || r.optBoolean("read", false)
                || "READ".equals(str(r, "readState"))
                || "NOTIFICATION_READ_STATE_READ"
                        .equals(str(r, "readState"));
        String serverId = str(r, "notificationId");
        notice.id = serverId + "|" + notice.videoId + "|"
                + notice.title.hashCode() + "|" + notice.timeText
                + "|" + notice.thumbUrl.hashCode();
        if (notice.title.isEmpty()) {
            return null;
        }
        return notice;
    }

    /** Text field as plain string or {simpleText}/{runs}/{content}. */
    private static String textField(JSONObject r, String... keys) {
        for (String key : keys) {
            Object value = r.opt(key);
            if (value instanceof String
                    && !((String) value).trim().isEmpty()) {
                return (String) value;
            }
            if (value instanceof JSONObject) {
                String text = textOf((JSONObject) value);
                if (!text.trim().isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    private static String thumbFrom(JSONObject r, String... keys) {
        for (String key : keys) {
            JSONObject node = r.optJSONObject(key);
            if (node == null) {
                continue;
            }
            for (String arrayKey : new String[]{"thumbnails", "sources"}) {
                JSONArray array = node.optJSONArray(arrayKey);
                if (array != null && array.length() > 0) {
                    String url = str(array.optJSONObject(
                            array.length() - 1), "url");
                    if (!url.isEmpty()) {
                        return url.startsWith("//")
                                ? "https:" + url : url;
                    }
                }
            }
            String url = str(node, "url");
            if (!url.isEmpty()) {
                return url.startsWith("//") ? "https:" + url : url;
            }
        }
        String direct = str(r, "thumbnailUrl");
        return direct.startsWith("//") ? "https:" + direct : direct;
    }

    /** Video id from any navigation URL in the renderer. */
    private static String videoIdFromUrls(Object node) {
        java.util.List<String> strings = new ArrayList<String>();
        collectStrings(node, strings, 0);
        for (String value : strings) {
            for (String marker : new String[]{"watch?v=", "/shorts/",
                    "/live/", "youtu.be/"}) {
                int at = value.indexOf(marker);
                if (at >= 0) {
                    String rest = value.substring(at + marker.length());
                    int end = rest.length();
                    for (int i = 0; i < rest.length(); i++) {
                        char c = rest.charAt(i);
                        if (!(Character.isLetterOrDigit(c)
                                || c == '-' || c == '_')) {
                            end = i;
                            break;
                        }
                    }
                    String id = rest.substring(0, end);
                    if (id.length() >= 6) {
                        return id;
                    }
                }
            }
        }
        return "";
    }

    private static void collectStrings(Object node,
                                       java.util.List<String> out,
                                       int depth) {
        if (node == null || depth > 14 || out.size() > 300) {
            return;
        }
        if (node instanceof String) {
            out.add((String) node);
        } else if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectStrings(o.opt(names.optString(i)), out,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectStrings(a.opt(i), out, depth + 1);
            }
        }
    }

    /** First UC channel id in any browseEndpoint. */
    private static String channelIdFrom(Object node, int depth) {
        if (node == null || depth > 14) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject browse = o.optJSONObject("browseEndpoint");
            if (browse != null) {
                String id = str(browse, "browseId");
                if (id.startsWith("UC")) {
                    return id;
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = channelIdFrom(
                            o.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = channelIdFrom(a.opt(i), depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    /** Local dismiss/read bookkeeping (server state is not claimed). */
    public static void dismissNotice(Context context, String id) {
        addToSet(context, KEY_NOTIF_DISMISSED, id);
    }

    public static void markNoticeRead(Context context, String id) {
        addToSet(context, KEY_NOTIF_READ, id);
    }

    public static void clearNotices(Context context, List<Notice> notices) {
        for (Notice notice : notices) {
            dismissNotice(context, notice.id);
        }
    }

    private static Set<String> stringSet(Context context, String key) {
        Set<String> out = new LinkedHashSet<String>();
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key, "");
        if (raw != null && !raw.isEmpty()) {
            for (String part : raw.split("\n")) {
                if (!part.isEmpty()) {
                    out.add(part);
                }
            }
        }
        return out;
    }

    private static void addToSet(Context context, String key, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        Set<String> set = stringSet(context, key);
        set.add(value);
        while (set.size() > 300) {
            set.remove(set.iterator().next());
        }
        StringBuilder sb = new StringBuilder();
        for (String part : set) {
            sb.append(part).append('\n');
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(key, sb.toString()).apply();
    }

    // ------------------------------------------------ #48 comment writes

    /**
     * Write tokens harvested from one comments fetch. Lite's read path
     * (InnerTube.comments) drops these, so the write path fetches its
     * own copy: the create box's createCommentParams plus, per
     * comment, the toolbar/menu endpoint objects replayed verbatim
     * for like/dislike/delete and the reply/edit params tokens. Match
     * a row to the read list by author + text prefix.
     */
    public static final class CommentWrite {
        public String author = "";
        public String textPrefix = "";
        public String commentId = "";
        public String likeEndpointJson = "";
        public String unlikeEndpointJson = "";
        public String dislikeEndpointJson = "";
        public String undislikeEndpointJson = "";
        public String deleteEndpointJson = "";
        public String createReplyParams = "";
        public String updateCommentParams = "";
        public String updateReplyParams = "";
    }

    public static final class CommentSession {
        public String createCommentParams = "";
        /** Every create token found, watch response first (main-app ladder). */
        public final List<String> createCandidates = new ArrayList<String>();
        /** True only when the video truly has comments off. */
        public boolean commentsOff;
        public final List<CommentWrite> writes = new ArrayList<CommentWrite>();
    }

    public static void fetchCommentSession(final Context context,
                                           final String videoId,
                                           final InnerTube.Callback<CommentSession> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to comment.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject nextBody = signedBody(context);
                    nextBody.put("videoId", videoId);
                    JSONObject next = postSigned(context, "next", nextBody);
                    // Main-app method: the create box token rides the
                    // WATCH response itself; the section payload holds
                    // more candidates. Collect every candidate and let
                    // the poster try them in order.
                    CommentSession session = new CommentSession();
                    collectCreateCandidates(next, session.createCandidates, 0);
                    String token = commentsContinuation(next);
                    if (token != null) {
                        JSONObject body = signedBody(context);
                        body.put("continuation", token);
                        JSONObject root = postSigned(context, "next", body);
                        CommentSession section = parseCommentSession(root);
                        for (String candidate : section.createCandidates) {
                            if (!session.createCandidates.contains(candidate)) {
                                session.createCandidates.add(candidate);
                            }
                        }
                        session.writes.addAll(section.writes);
                    }
                    if (!session.createCandidates.isEmpty()) {
                        session.createCommentParams =
                                session.createCandidates.get(0);
                    }
                    // Truly off = no section AND no create token AND
                    // the response says so / carries no comments entry.
                    session.commentsOff = token == null
                            && session.createCandidates.isEmpty();
                    Diagnostics.log("Comment session: candidates="
                            + session.createCandidates.size()
                            + " section=" + (token != null)
                            + " rows=" + session.writes.size()
                            + " off=" + session.commentsOff);
                    deliver(cb, session);
                } catch (Exception e) {
                    deliverError(cb, friendly(e, "load the comment box"));
                }
            }
        });
    }

    /**
     * Write tokens for one replies thread: the signed replies payload
     * carries each reply's toolbar/menu endpoints and edit/reply
     * params, matched to rows by author + text prefix like the
     * top-level session.
     */
    public static void fetchRepliesSession(final Context context,
                                           final String token,
                                           final InnerTube.Callback<CommentSession> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to react to comments.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = signedBody(context);
                    body.put("continuation", token);
                    JSONObject root = postSigned(context, "next", body);
                    CommentSession session = parseCommentSession(root);
                    Diagnostics.log("Reply write session: rows="
                            + session.writes.size());
                    deliver(cb, session);
                } catch (Exception e) {
                    Diagnostics.log("Reply write session failed: "
                            + e.getMessage());
                    deliverError(cb, friendly(e, "load reply actions"));
                }
            }
        });
    }

    static CommentSession parseCommentSession(JSONObject root) {
        CommentSession session = new CommentSession();
        collectCreateCandidates(root, session.createCandidates, 0);
        if (!session.createCandidates.isEmpty()) {
            session.createCommentParams = session.createCandidates.get(0);
        }
        Map<String, JSONObject> entities = new LinkedHashMap<String, JSONObject>();
        collectEntities(root, entities, 0);
        Map<String, JSONObject> surfaces =
                new LinkedHashMap<String, JSONObject>();
        collectSurfaces(root, surfaces, 0);
        List<JSONObject> threads = new ArrayList<JSONObject>();
        collectThreads(root, threads, 0);
        for (JSONObject thread : threads) {
            JSONObject holder = thread.optJSONObject("commentViewModel");
            JSONObject vm = holder == null ? null
                    : holder.optJSONObject("commentViewModel");
            if (vm == null) {
                vm = holder;
            }
            JSONObject entity = vm == null ? null
                    : entities.get(str(vm, "commentKey"));
            CommentWrite write = writeFromSurface(
                    surfaceFor(vm, entity, surfaces), entity);
            if (write == null) {
                write = writeFrom(thread, entity);
            }
            if (write != null) {
                session.writes.add(write);
            }
        }
        // Replies payloads carry bare commentViewModel holders beside
        // (and sometimes instead of) the parent thread. Collect them
        // ALWAYS, not only when no thread was found: a replies page
        // that also carries its parent thread used to yield only the
        // parent's write, so reply-in-reply and reply likes found no
        // token for the row the user tapped. Deduped by comment id
        // (author+text only as a last resort).
        List<JSONObject> holders = new ArrayList<JSONObject>();
        collectObjects(root, "commentViewModel", holders, 0);
        for (JSONObject holder : holders) {
            JSONObject vm = holder.optJSONObject("commentViewModel");
            if (vm == null) {
                vm = holder;
            }
            JSONObject entity = entities.get(str(vm, "commentKey"));
            CommentWrite write = writeFromSurface(
                    surfaceFor(vm, entity, surfaces), entity);
            if (write == null) {
                write = writeFrom(holder, entity);
            }
            addWrite(session, write);
        }
        for (JSONObject entity : entities.values()) {
            CommentWrite write = writeFromSurface(
                    surfaceFor(null, entity, surfaces), entity);
            if (write == null) {
                write = writeFrom(entity, entity);
            }
            addWrite(session, write);
        }
        return session;
    }


    /** Adds a write unless the same comment is already in the session. */
    private static void addWrite(CommentSession session, CommentWrite write) {
        if (write == null) {
            return;
        }
        for (CommentWrite existing : session.writes) {
            boolean sameId = !write.commentId.isEmpty()
                    && write.commentId.equals(existing.commentId);
            boolean sameRow = write.commentId.isEmpty()
                    && existing.commentId.isEmpty()
                    && write.author.equals(existing.author)
                    && write.textPrefix.equals(existing.textPrefix)
                    && !write.textPrefix.isEmpty();
            if (sameId || sameRow) {
                // Keep whichever copy carries more tokens.
                mergeWrite(existing, write);
                return;
            }
        }
        session.writes.add(write);
    }

    private static void mergeWrite(CommentWrite into, CommentWrite from) {
        if (into.likeEndpointJson.isEmpty()) {
            into.likeEndpointJson = from.likeEndpointJson;
        }
        if (into.unlikeEndpointJson.isEmpty()) {
            into.unlikeEndpointJson = from.unlikeEndpointJson;
        }
        if (into.dislikeEndpointJson.isEmpty()) {
            into.dislikeEndpointJson = from.dislikeEndpointJson;
        }
        if (into.undislikeEndpointJson.isEmpty()) {
            into.undislikeEndpointJson = from.undislikeEndpointJson;
        }
        if (into.deleteEndpointJson.isEmpty()) {
            into.deleteEndpointJson = from.deleteEndpointJson;
        }
        if (into.createReplyParams.isEmpty()) {
            into.createReplyParams = from.createReplyParams;
        }
        if (into.updateCommentParams.isEmpty()) {
            into.updateCommentParams = from.updateCommentParams;
        }
        if (into.updateReplyParams.isEmpty()) {
            into.updateReplyParams = from.updateReplyParams;
        }
        if (into.commentId.isEmpty()) {
            into.commentId = from.commentId;
        }
    }

    /**
     * The write bound to one server row: exact comment id first, then
     * author + text prefix. This is the nested-reply binding: a reply
     * row matched by id can never receive its parent's (or a sibling
     * reply's) like/reply tokens.
     */
    public static CommentWrite matchWrite(CommentSession session,
            io.github.shivytyahoo.youglidetube.lite.core.Models
                    .CommentItem item) {
        if (session == null || item == null) {
            return null;
        }
        if (item.commentId != null && !item.commentId.isEmpty()) {
            for (CommentWrite write : session.writes) {
                if (item.commentId.equals(write.commentId)) {
                    return write;
                }
            }
        }
        String prefix = normText(item.text);
        if (prefix.length() > 48) {
            prefix = prefix.substring(0, 48);
        }
        CommentWrite fallback = null;
        for (CommentWrite write : session.writes) {
            String writeText = normText(write.textPrefix);
            boolean textMatches = !prefix.isEmpty()
                    && !writeText.isEmpty()
                    && (writeText.equals(prefix)
                    || prefix.startsWith(writeText)
                    || writeText.startsWith(prefix));
            boolean authorMatches = normAuthor(write.author)
                    .equals(normAuthor(item.author));
            boolean ownWrite = !write.deleteEndpointJson.isEmpty()
                    || !write.updateCommentParams.isEmpty()
                    || !write.updateReplyParams.isEmpty();
            if (textMatches && (authorMatches
                    || (item.isOwn && ownWrite))) {
                if (ownWrite || !item.isOwn) {
                    return write;
                }
                if (fallback == null) {
                    fallback = write;
                }
            }
        }
        return fallback;
    }

    private static String normAuthor(String author) {
        if (author == null) {
            return "";
        }
        String value = author.trim().toLowerCase(java.util.Locale.US);
        return value.startsWith("@") ? value.substring(1) : value;
    }

    private static String normText(String text) {
        return text == null ? "" : text.trim().replaceAll("\\s+", " ");
    }

    /**
     * Write tokens from the engagement toolbar surface payload.
     * The thread renderer itself carries none of them: commands live
     * in frameworkUpdates mutations keyed by toolbarSurfaceKey
     * (main-app method). Classification is structural, by command
     * key - the endpoint JSON is opaque and contains no words like
     * "dislike" to substring-match.
     */
    public static CommentWrite writeFromSurface(JSONObject surface,
                                                JSONObject entity) {
        if (surface == null) {
            return null;
        }
        CommentWrite write = new CommentWrite();
        if (entity != null) {
            JSONObject author = entity.optJSONObject("author");
            if (author != null) {
                write.author = clean(str(author, "displayName"));
            }
            JSONObject props = entity.optJSONObject("properties");
            JSONObject content = props == null ? null
                    : props.optJSONObject("content");
            String text = clean(str(content, "content"));
            write.textPrefix = text.length() > 48
                    ? text.substring(0, 48) : text;
            write.commentId = str(props, "commentId");
        }
        write.likeEndpointJson = commandEndpoint(surface, "likeCommand");
        write.unlikeEndpointJson = commandEndpoint(surface, "unlikeCommand");
        write.dislikeEndpointJson =
                commandEndpoint(surface, "dislikeCommand");
        write.undislikeEndpointJson =
                commandEndpoint(surface, "undislikeCommand");
        JSONObject reply = surface.optJSONObject("replyCommand");
        if (reply != null) {
            write.createReplyParams =
                    findString(reply, "createReplyParams", 0);
        }
        JSONObject menu = surface.optJSONObject("menuCommand");
        if (menu != null) {
            write.updateCommentParams =
                    findString(menu, "updateCommentParams", 0);
            write.updateReplyParams =
                    findString(menu, "updateReplyParams", 0);
            JSONObject confirm =
                    findObject(menu, "confirmDialogEndpoint", 0);
            JSONObject endpoint = confirm == null ? null
                    : findObject(confirm, "performCommentActionEndpoint", 0);
            if (endpoint == null) {
                endpoint = findObject(menu,
                        "performCommentActionEndpoint", 0);
            }
            if (endpoint != null) {
                write.deleteEndpointJson = endpoint.toString();
            }
        }
        boolean any = !write.createReplyParams.isEmpty()
                || !write.likeEndpointJson.isEmpty()
                || !write.deleteEndpointJson.isEmpty()
                || !write.updateCommentParams.isEmpty()
                || !write.updateReplyParams.isEmpty();
        return any ? write : null;
    }

    private static String commandEndpoint(JSONObject surface, String key) {
        JSONObject command = surface.optJSONObject(key);
        if (command == null) {
            return "";
        }
        JSONObject endpoint =
                findObject(command, "performCommentActionEndpoint", 0);
        return endpoint == null ? "" : endpoint.toString();
    }

    /** Surface payloads by entityKey, from framework-updates mutations. */
    public static void collectSurfaces(Object node,
                                       Map<String, JSONObject> out,
                                       int depth) {
        if (node == null || depth > 18) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject surface =
                    o.optJSONObject("engagementToolbarSurfaceEntityPayload");
            if (surface != null) {
                String key = str(o, "entityKey");
                if (key.isEmpty()) {
                    key = str(surface, "key");
                }
                if (!key.isEmpty()) {
                    out.put(key, surface);
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectSurfaces(o.opt(names.optString(i)), out,
                            depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectSurfaces(a.opt(i), out, depth + 1);
            }
        }
    }

    /** Resolve a row's surface via view-model or entity properties. */
    public static JSONObject surfaceFor(JSONObject vm, JSONObject entity,
                                        Map<String, JSONObject> surfaces) {
        String key = str(vm, "toolbarSurfaceKey");
        if (key.isEmpty() && entity != null) {
            key = str(entity.optJSONObject("properties"),
                    "toolbarSurfaceKey");
        }
        return key.isEmpty() ? null : surfaces.get(key);
    }

    private static CommentWrite writeFrom(JSONObject scope, JSONObject entity) {
        CommentWrite write = new CommentWrite();
        if (entity != null) {
            JSONObject author = entity.optJSONObject("author");
            if (author != null) {
                write.author = clean(str(author, "displayName"));
            }
            JSONObject props = entity.optJSONObject("properties");
            JSONObject content = props == null ? null
                    : props.optJSONObject("content");
            String text = clean(str(content, "content"));
            write.textPrefix = text.length() > 48 ? text.substring(0, 48) : text;
            write.commentId = str(props, "commentId");
        }
        write.createReplyParams = findString(scope, "createReplyParams", 0);
        write.updateCommentParams = findString(scope, "updateCommentParams", 0);
        write.updateReplyParams = findString(scope, "updateReplyParams", 0);
        // Toolbar vote endpoints and the menu's delete endpoint are
        // command objects; replay them verbatim, never rebuild them.
        List<JSONObject> actions = new ArrayList<JSONObject>();
        collectObjects(scope, "performCommentActionEndpoint", actions, 0);
        for (JSONObject action : actions) {
            String json = action.toString();
            String lower = json.toLowerCase(java.util.Locale.US);
            if (lower.contains("dislike") && write.dislikeEndpointJson.isEmpty()) {
                write.dislikeEndpointJson = json;
            } else if (lower.contains("delete")
                    && write.deleteEndpointJson.isEmpty()) {
                write.deleteEndpointJson = json;
            } else if (write.likeEndpointJson.isEmpty()) {
                write.likeEndpointJson = json;
            }
        }
        boolean any = !write.createReplyParams.isEmpty()
                || !write.likeEndpointJson.isEmpty()
                || !write.deleteEndpointJson.isEmpty()
                || !write.updateCommentParams.isEmpty();
        return any ? write : null;
    }

    /** Posts a top-level comment with the create box's own token. */
    public static void postComment(Context context, String createCommentParams,
                                   String text,
                                   InnerTube.Callback<Boolean> cb) {
        List<String> one = new ArrayList<String>();
        if (createCommentParams != null && !createCommentParams.isEmpty()) {
            one.add(createCommentParams);
        }
        postComment(context, one, text, cb);
    }

    /**
     * Posts trying every create-token candidate in order (main-app
     * ladder): a section payload carries several kinds of create token
     * and only one posts a top-level comment. Exact server errors go
     * to Diagnostics; the screen gets a plain message.
     */
    public static void postComment(final Context context,
                                   final List<String> candidates,
                                   final String text,
                                   final InnerTube.Callback<Boolean> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to post comments.");
            return;
        }
        if (candidates == null || candidates.isEmpty()) {
            deliverError(cb, "The comment box is not ready yet. Try again.");
            return;
        }
        if (text == null || text.trim().isEmpty()) {
            deliverError(cb, "Write something first.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                String lastError = "";
                for (int i = 0; i < candidates.size(); i++) {
                    try {
                        JSONObject body = signedBody(context);
                        body.put("createCommentParams", candidates.get(i));
                        body.put("commentText", text.trim());
                        postCommentPath(context, "comment/create_comment", body);
                        Diagnostics.log("Comment posted, candidate " + i
                                + " of " + candidates.size());
                        deliver(cb, Boolean.TRUE);
                        return;
                    } catch (Exception e) {
                        lastError = e.getMessage() == null
                                ? "" : e.getMessage();
                        Diagnostics.log("Comment candidate " + i + " failed: "
                                + lastError);
                    }
                }
                deliverError(cb, friendly(new java.io.IOException(lastError),
                        "post comments"));
            }
        });
    }

    /** All createCommentParams values in payload order, deduped. */
    private static void collectCreateCandidates(Object node,
                                                List<String> out, int depth) {
        if (node == null || depth > 18 || out.size() >= 12) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String value = o.optString("createCommentParams");
            if (!value.isEmpty() && !out.contains(value)) {
                out.add(value);
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectCreateCandidates(o.opt(names.optString(i)),
                            out, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectCreateCandidates(a.opt(i), out, depth + 1);
            }
        }
    }

    /** Replies with the parent comment's createReplyParams token. */
    public static void replyComment(Context context, String createReplyParams,
                                    String text,
                                    InnerTube.Callback<Boolean> cb) {
        commentWrite(context, "comment/create_comment_reply",
                "createReplyParams", createReplyParams,
                "commentText", text, "reply to comments", cb);
    }

    /** Edits an own top-level comment (updateCommentParams). */
    public static void editComment(Context context, String updateCommentParams,
                                   String text,
                                   InnerTube.Callback<Boolean> cb) {
        commentWrite(context, "comment/update_comment",
                "updateCommentParams", updateCommentParams,
                "commentText", text, "edit comments", cb);
    }

    /** Edits an own reply; its text travels as replyText. */
    public static void editReply(Context context, String updateReplyParams,
                                 String text,
                                 InnerTube.Callback<Boolean> cb) {
        commentWrite(context, "comment/update_comment_reply",
                "updateReplyParams", updateReplyParams,
                "replyText", text, "edit replies", cb);
    }

    /**
     * Like / dislike / delete: replay the comment's own
     * performCommentActionEndpoint object verbatim (actions list or
     * single action) to comment/perform_comment_action.
     */
    public static void performCommentAction(final Context context,
                                            final String endpointJson,
                                            final InnerTube.Callback<Boolean> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to react to comments.");
            return;
        }
        if (endpointJson == null || endpointJson.isEmpty()) {
            deliverError(cb, "This comment cannot be changed here.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject endpoint = new JSONObject(endpointJson);
                    JSONArray actions = endpoint.optJSONArray("actions");
                    if (actions == null) {
                        Object single = endpoint.opt("action");
                        if (single == null) {
                            throw new IOException("No comment action to send.");
                        }
                        actions = new JSONArray();
                        actions.put(single);
                    }
                    JSONObject body = writeBody(context);
                    body.put("actions", actions);
                    postCommentPath(context,
                            "comment/perform_comment_action", body);
                    Diagnostics.log("Comment action accepted");
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    Diagnostics.log("Comment action failed: "
                            + e.getMessage());
                    deliverError(cb, friendly(e, "change this comment"));
                }
            }
        });
    }

    /**
     * Supplies a fresh write token/endpoint for the same row after a
     * stale-token refusal. Implementations re-fetch the owning
     * session (video comments, replies thread, or post comments),
     * match the same comment id, and answer its fresh token, or an
     * error when the row is gone.
     */
    public interface TokenRefresher {
        void refresh(InnerTube.Callback<String> cb);
    }

    /**
     * performCommentAction with one stale-token refresh + retry:
     * vote/delete endpoints minted when the sheet opened go stale
     * while it sits open, and the first tap used to just fail.
     */
    public static void performCommentActionWithRefresh(
            final Context context, final String endpointJson,
            final TokenRefresher refresher,
            final InnerTube.Callback<Boolean> cb) {
        performCommentAction(context, endpointJson,
                new InnerTube.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean ok) {
                        cb.onResult(ok);
                    }

                    @Override
                    public void onError(String message) {
                        if (refresher == null
                                || !EngagementGuards
                                        .isStaleWriteError(message)) {
                            cb.onError(message);
                            return;
                        }
                        Diagnostics.log("Comment action stale token, "
                                + "refreshing once: " + message);
                        refresher.refresh(
                                new InnerTube.Callback<String>() {
                                    @Override
                                    public void onResult(String fresh) {
                                        if (fresh == null
                                                || fresh.isEmpty()) {
                                            cb.onError(message);
                                            return;
                                        }
                                        performCommentAction(context,
                                                fresh, cb);
                                    }

                                    @Override
                                    public void onError(String m) {
                                        cb.onError(message);
                                    }
                                });
                    }
                });
    }

    /** replyComment with one stale-token refresh + retry. */
    public static void replyCommentWithRefresh(Context context,
            String createReplyParams, String text,
            TokenRefresher refresher, InnerTube.Callback<Boolean> cb) {
        commentWriteWithRefresh(context, "comment/create_comment_reply",
                "createReplyParams", createReplyParams, "commentText",
                text, "reply to comments", refresher, cb);
    }

    /** editComment with one stale-token refresh + retry. */
    public static void editCommentWithRefresh(Context context,
            String updateCommentParams, String text,
            TokenRefresher refresher, InnerTube.Callback<Boolean> cb) {
        commentWriteWithRefresh(context, "comment/update_comment",
                "updateCommentParams", updateCommentParams, "commentText",
                text, "edit comments", refresher, cb);
    }

    /** editReply with one stale-token refresh + retry. */
    public static void editReplyWithRefresh(Context context,
            String updateReplyParams, String text,
            TokenRefresher refresher, InnerTube.Callback<Boolean> cb) {
        commentWriteWithRefresh(context, "comment/update_comment_reply",
                "updateReplyParams", updateReplyParams, "replyText",
                text, "edit replies", refresher, cb);
    }

    private static void commentWriteWithRefresh(final Context context,
            final String path, final String paramsField,
            final String params, final String textField,
            final String text, final String what,
            final TokenRefresher refresher,
            final InnerTube.Callback<Boolean> cb) {
        commentWrite(context, path, paramsField, params, textField,
                text, what, new InnerTube.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean ok) {
                        cb.onResult(ok);
                    }

                    @Override
                    public void onError(String message) {
                        if (refresher == null
                                || !EngagementGuards
                                        .isStaleWriteError(message)) {
                            cb.onError(message);
                            return;
                        }
                        Diagnostics.log("Comment write " + path
                                + " stale token, refreshing once: "
                                + message);
                        refresher.refresh(
                                new InnerTube.Callback<String>() {
                                    @Override
                                    public void onResult(String fresh) {
                                        if (fresh == null
                                                || fresh.isEmpty()) {
                                            cb.onError(message);
                                            return;
                                        }
                                        commentWrite(context, path,
                                                paramsField, fresh,
                                                textField, text, what,
                                                cb);
                                    }

                                    @Override
                                    public void onError(String m) {
                                        cb.onError(message);
                                    }
                                });
                    }
                });
    }

    private static void commentWrite(final Context context, final String path,
                                     final String paramsField, final String params,
                                     final String textField, final String text,
                                     final String what,
                                     final InnerTube.Callback<Boolean> cb) {
        if (!Auth.get(context).signedIn()) {
            deliverError(cb, "Sign in to " + what + ".");
            return;
        }
        if (params == null || params.isEmpty()) {
            deliverError(cb, "The comment box is not ready yet. Try again.");
            return;
        }
        if (text == null || text.trim().isEmpty()) {
            deliverError(cb, "Write something first.");
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = writeBody(context);
                    body.put(paramsField, params);
                    body.put(textField, text.trim());
                    postCommentPath(context, path, body);
                    Diagnostics.log("Comment write " + path + " accepted");
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    Diagnostics.log("Comment write " + path + " failed: "
                            + e.getMessage());
                    deliverError(cb, friendly(e, what));
                }
            }
        });
    }

    /**
     * One comment write, with the main app's delegated-channel ladder:
     * a bare 404 can mean the token is bound to the account-slot
     * identity, so retry once carrying X-Goog-AuthUser: 0.
     */
    private static void postCommentPath(Context context, String path,
                                        JSONObject body) throws Exception {
        try {
            postSigned(context, path, body, false);
        } catch (IOException e) {
            if (e.getMessage() == null || !e.getMessage().startsWith("HTTP 404")) {
                throw e;
            }
            Diagnostics.log("Comment write 404, retrying with account slot");
            postSigned(context, path, body, true);
        }
    }

    // ------------------------------------------------------ signed posts

    /**
     * Context body for a signed call: cookie sessions speak WEB,
     * TV-code OAuth sessions speak TVHTML5 (a TV token in a WEB
     * context is refused) — the split Lite's signed browse uses.
     */
    private static JSONObject signedBody(Context context) throws Exception {
        boolean oauth = Auth.get(context).oauthSession();
        JSONObject client = new JSONObject();
        client.put("clientName", oauth ? "TVHTML5" : "WEB");
        client.put("clientVersion", oauth ? TV_VERSION : WEB_VERSION);
        client.put("hl", Settings.appLanguage(context));
        client.put("gl", Settings.contentCountry(context));
        client.put("utcOffsetMinutes", 330);
        if (oauth) {
            client.put("clientScreen", "WATCH");
            client.put("userAgent", TV_UA);
        }
        String visitor = visitorData();
        if (visitor != null) {
            client.put("visitorData", visitor);
        }
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        JSONObject request = new JSONObject();
        request.put("internalExperimentFlags", new JSONArray());
        request.put("useSsl", true);
        ctx.put("request", request);
        JSONObject user = new JSONObject();
        user.put("lockedSafetyMode", false);
        ctx.put("user", user);
        JSONObject body = new JSONObject();
        body.put("context", ctx);
        return body;
    }

    /**
     * Body for comment writes (perform/reply/edit/delete): always
     * WEB context, cookie SAPISIDHASH or OAuth bearer (main-app
     * method - TVHTML5 context is refused by these endpoints).
     */
    private static JSONObject writeBody(Context context) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_VERSION);
        client.put("hl", Settings.appLanguage(context));
        client.put("gl", Settings.contentCountry(context));
        client.put("utcOffsetMinutes", 330);
        String visitor = visitorData();
        if (visitor != null) {
            client.put("visitorData", visitor);
        }
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        JSONObject request = new JSONObject();
        request.put("internalExperimentFlags", new JSONArray());
        request.put("useSsl", true);
        ctx.put("request", request);
        JSONObject user = new JSONObject();
        user.put("lockedSafetyMode", false);
        ctx.put("user", user);
        JSONObject body = new JSONObject();
        body.put("context", ctx);
        return body;
    }

    private static JSONObject postSigned(Context context, String path,
                                         JSONObject body) throws Exception {
        return postSigned(context, path, body, false);
    }

    private static JSONObject postSigned(Context context, String path,
                                         JSONObject body, boolean authUser)
            throws Exception {
        Auth auth = Auth.get(context);
        boolean oauth = auth.oauthSession();
        // Match headers to the body's client: comment writes carry a
        // WEB body even on the TV-code session (bearer auth).
        JSONObject ctxClient = body.optJSONObject("context") == null
                ? null : body.optJSONObject("context")
                        .optJSONObject("client");
        boolean webBody = ctxClient != null
                && "WEB".equals(ctxClient.optString("clientName"));
        boolean tvHeaders = oauth && !webBody;
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("User-Agent", tvHeaders ? TV_UA : WEB_UA);
        headers.put("X-YouTube-Client-Name", tvHeaders ? "7" : "1");
        headers.put("X-YouTube-Client-Version",
                tvHeaders ? TV_VERSION : WEB_VERSION);
        headers.put("Origin", ORIGIN);
        headers.put("Referer", ORIGIN + (tvHeaders ? "/tv" : "/"));
        String visitor = visitorData();
        if (visitor != null) {
            headers.put("X-Goog-Visitor-Id", visitor);
        }
        if (authUser) {
            headers.put("X-Goog-AuthUser", "0");
        }
        headers.putAll(auth.authHeaders(ORIGIN));
        if (!headers.containsKey("Authorization")) {
            throw new IOException("Sign in again to continue.");
        }
        String text = Http.postJson(
                ORIGIN + "/youtubei/v1/" + path + "?prettyPrint=false",
                body.toString(), headers);
        if (text == null || text.trim().isEmpty()) {
            return new JSONObject();
        }
        JSONObject root = new JSONObject(text);
        JSONObject error = root.optJSONObject("error");
        if (error != null) {
            String message = error.optString("message");
            throw new IOException(message.isEmpty()
                    ? "The server refused this action." : message);
        }
        return root;
    }

    /** Forget the visitor identity (feed language/country changed). */
    public static void resetVisitor() {
        visitorData = null;
        visitorLocale = "";
    }

    private static String visitorData() {
        String locale = Settings.feedLanguageCode() + "|"
                + Settings.contentCountryCode();
        if (!locale.equals(visitorLocale)) {
            // Language/country changed: the old visitor was minted
            // for the old locale, so reset it.
            visitorData = null;
            visitorLocale = locale;
        }
        String cached = visitorData;
        if (cached != null) {
            return cached;
        }
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "WEB");
            client.put("clientVersion", WEB_VERSION);
            client.put("hl", Settings.feedLanguageCode());
            client.put("gl", Settings.contentCountryCode());
            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", ctx);
            Map<String, String> headers = new LinkedHashMap<String, String>();
            headers.put("Content-Type", "application/json");
            headers.put("User-Agent", WEB_UA);
            headers.put("X-YouTube-Client-Name", "1");
            headers.put("X-YouTube-Client-Version", WEB_VERSION);
            headers.put("Origin", ORIGIN);
            String text = Http.postJson(
                    ORIGIN + "/youtubei/v1/visitor_id?prettyPrint=false",
                    body.toString(), headers);
            JSONObject root = new JSONObject(text);
            JSONObject rc = root.optJSONObject("responseContext");
            String value = rc == null ? "" : rc.optString("visitorData");
            if (value.isEmpty()) {
                value = root.optString("visitorData");
            }
            if (!value.isEmpty()) {
                visitorData = value;
                return value;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ---------------------------------------------------------- parsing

    private static String commentsContinuation(JSONObject root) {
        // Probed shapes: sectionIdentifier "comment-item-section"
        // (web + TV), targetId "comment-item-section-target" (TV).
        // Searching only the old targetIds found nothing on a TV-code
        // session and every video looked like comments were off.
        JSONObject section = findSection(root, "comment-item-section", 0);
        if (section == null) {
            section = findSection(root, "comment-item-section-target", 0);
        }
        if (section == null) {
            section = findSection(root, "comments-section", 0);
        }
        if (section == null) {
            section = findSection(root, "engagement-panel-comments-section", 0);
        }
        if (section == null) {
            return null;
        }
        JSONObject command = findObject(section, "continuationCommand", 0);
        String token = command == null ? "" : str(command, "token");
        return token.isEmpty() ? null : token;
    }

    private static JSONObject findSection(Object node, String targetId, int depth) {
        if (node == null || depth > 16) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (targetId.equals(str(o, "targetId"))
                    || targetId.equals(str(o, "sectionIdentifier"))) {
                return o;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    JSONObject found = findSection(o.opt(names.optString(i)),
                            targetId, depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject found = findSection(a.opt(i), targetId, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void collectEntities(Object node, Map<String, JSONObject> out,
                                        int depth) {
        if (node == null || depth > 18) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject entity = o.optJSONObject("commentEntityPayload");
            if (entity != null && !str(entity, "key").isEmpty()) {
                out.put(str(entity, "key"), entity);
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectEntities(o.opt(names.optString(i)), out, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectEntities(a.opt(i), out, depth + 1);
            }
        }
    }

    private static void collectThreads(Object node, List<JSONObject> out, int depth) {
        if (node == null || depth > 18 || out.size() >= 60) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject thread = o.optJSONObject("commentThreadRenderer");
            if (thread != null) {
                out.add(thread);
                return;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectThreads(o.opt(names.optString(i)), out, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectThreads(a.opt(i), out, depth + 1);
            }
        }
    }

    private static void harvestVideos(Object node, Page page, int depth) {
        if (node == null || depth > 16 || page.videos.size() >= 60) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            for (String key : new String[]{"videoRenderer", "compactVideoRenderer",
                    "gridVideoRenderer", "playlistVideoRenderer"}) {
                JSONObject v = o.optJSONObject(key);
                if (v != null && str(v, "videoId").length() == 11) {
                    addVideo(page, str(v, "videoId"),
                            clean(textOf(v.optJSONObject("title"))),
                            clean(textOf(v.optJSONObject("ownerText"))));
                }
            }
            JSONObject lockup = o.optJSONObject("lockupViewModel");
            if (lockup != null && str(lockup, "contentId").length() == 11) {
                JSONObject meta = findObject(lockup, "lockupMetadataViewModel", 0);
                String title = meta == null ? ""
                        : clean(textOf(meta.optJSONObject("title")));
                addVideo(page, str(lockup, "contentId"), title, "");
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    harvestVideos(o.opt(names.optString(i)), page, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                harvestVideos(a.opt(i), page, depth + 1);
            }
        }
    }

    private static void addVideo(Page page, String id, String title, String channel) {
        for (VideoItem item : page.videos) {
            if (id.equals(item.id)) {
                return;
            }
        }
        page.videos.add(new VideoItem(id, title, channel, "", ""));
    }

    private static String findContinuation(Object node, int depth) {
        JSONObject command = findObject(node, "continuationCommand", depth);
        String token = command == null ? "" : str(command, "token");
        return token.isEmpty() ? null : token;
    }

    /** First feedbackToken outside a video row: the Clear-all token. */
    private static String findFeedbackToken(Object node, int depth) {
        if (node == null || depth > 14) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject endpoint = o.optJSONObject("feedbackEndpoint");
            if (endpoint != null && !str(endpoint, "feedbackToken").isEmpty()
                    && o.optJSONObject("videoRenderer") == null) {
                return str(endpoint, "feedbackToken");
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findFeedbackToken(
                            o.opt(names.optString(i)), depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findFeedbackToken(a.opt(i), depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    private static JSONObject findObject(Object node, String key, int depth) {
        if (node == null || depth > 16) {
            return null;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject hit = o.optJSONObject(key);
            if (hit != null) {
                return hit;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    JSONObject found = findObject(o.opt(names.optString(i)),
                            key, depth + 1);
                    if (found != null) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject found = findObject(a.opt(i), key, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void collectObjects(Object node, String key,
                                       List<JSONObject> out, int depth) {
        if (node == null || depth > 14 || out.size() >= 8) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject hit = o.optJSONObject(key);
            if (hit != null) {
                out.add(hit);
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectObjects(o.opt(names.optString(i)), key, out, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                collectObjects(a.opt(i), key, out, depth + 1);
            }
        }
    }

    private static String findString(Object node, String key, int depth) {
        if (node == null || depth > 16) {
            return "";
        }
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String hit = str(o, key);
            if (!hit.isEmpty()) {
                return hit;
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = findString(o.opt(names.optString(i)),
                            key, depth + 1);
                    if (!found.isEmpty()) {
                        return found;
                    }
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String found = findString(a.opt(i), key, depth + 1);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return "";
    }

    /** Runs/simpleText text, or "" — never a JSON dump. */
    private static String textOf(JSONObject node) {
        if (node == null) {
            return "";
        }
        String simple = str(node, "simpleText");
        if (!simple.isEmpty()) {
            return simple;
        }
        String content = str(node, "content");
        if (!content.isEmpty()) {
            return content;
        }
        JSONArray runs = node.optJSONArray("runs");
        if (runs != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                sb.append(str(runs.optJSONObject(i), "text"));
            }
            return sb.toString();
        }
        return "";
    }

    private static String str(JSONObject node, String key) {
        if (node == null) {
            return "";
        }
        Object value = node.opt(key);
        return value instanceof String ? (String) value : "";
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")
                || trimmed.contains("ViewModel")) {
            return "";
        }
        return value;
    }

    private static String friendly(Exception e, String what) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.startsWith("HTTP 401") || message.startsWith("HTTP 403")) {
            return "Sign in again to " + what + ".";
        }
        if (message.startsWith("HTTP ")) {
            return "The server refused this (" + message + ").";
        }
        return message.isEmpty() ? "Network error" : message;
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

    /** URL-encode helper kept for callers building share/search links. */
    public static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
