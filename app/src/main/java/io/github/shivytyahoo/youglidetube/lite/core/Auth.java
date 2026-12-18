package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Google sign-in state, hand-written.
 *
 * Two ways in, same as the main app: the TV device-code OAuth flow
 * (code on screen, approve on a phone) and WebView web login (session
 * cookies + SAPISIDHASH authorization). Guest mode needs neither.
 *
 * Tokens and cookies live only in app-private storage, encrypted with an
 * AndroidKeyStore AES-GCM key, and are never logged.
 */
public final class Auth {

    // Public YouTube TV client credentials, the same arrangement every
    // open-source YouTube TV client uses; not confidential for installed apps.
    private static final String CLIENT_ID =
            "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com";
    private static final String CLIENT_SECRET = "SboVhoG9s0rNafixCSGGKXAT";
    private static final String SCOPE = "https://www.googleapis.com/auth/youtube";
    private static final String DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String PREFS = "lite_auth";
    private static final String KEY_ALIAS = "lite_auth_key";

    private static Auth instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private String cookie;
    private String accessToken;
    private String refreshToken;
    private long expiresAtMs;
    private String accountName;
    private String accountHandle;
    private String accountByline;
    private String avatarUrl;
    private String pageIdToken;

    private Auth(Context context) {
        appContext = context.getApplicationContext();
        Settings.captureContext(appContext);
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        cookie = read("cookie");
        accessToken = read("access_token");
        refreshToken = read("refresh_token");
        expiresAtMs = prefs.getLong("expires_at", 0L);
        accountName = read("account_name");
        accountHandle = read("account_handle");
        accountByline = read("account_byline");
        avatarUrl = read("avatar_url");
        pageIdToken = read("page_id");
    }

    public static synchronized Auth get(Context context) {
        Settings.captureContext(context);
        if (instance == null) {
            instance = new Auth(context.getApplicationContext());
        }
        return instance;
    }

    /** Page id of the live identity, for account-slot matching only. */
    String pageIdForSlot() {
        return pageIdToken;
    }

    public boolean signedIn() {
        return cookie != null || refreshToken != null;
    }

    /** True when the session is the TV-code OAuth one (no cookie session). */
    public boolean oauthSession() {
        return cookie == null && refreshToken != null;
    }

    public String accountName() {
        return accountName;
    }

    public String avatarUrl() {
        return avatarUrl;
    }

    public String accountHandle() {
        return accountHandle;
    }

    public String accountByline() {
        return accountByline;
    }

    public void onWebLogin(String sessionCookie) {
        // A fresh web session replaces any TV-code session wholesale:
        // tokens and identity from the other account must not mix in.
        clearOAuthAndIdentity();
        cookie = sessionCookie;
        write("cookie", cookie);
        captureSlot();
    }

    private void clearOAuthAndIdentity() {
        accessToken = null;
        refreshToken = null;
        expiresAtMs = 0L;
        clearIdentity();
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove("access_token").remove("refresh_token")
                .remove("expires_at");
        editor.commit();
    }

    private void clearCookieAndIdentity() {
        cookie = null;
        clearIdentity();
        prefs.edit().remove("cookie").commit();
    }

    private void clearIdentity() {
        accountName = null;
        accountHandle = null;
        accountByline = null;
        avatarUrl = null;
        pageIdToken = null;
        SharedPreferences.Editor editor = prefs.edit();
        editor.remove("account_name").remove("account_handle")
                .remove("account_byline").remove("avatar_url")
                .remove("page_id");
        editor.commit();
    }

    /**
     * Sign-in success hook: keep the account slot snapshot current
     * without waiting for someone to open the account screen. Called
     * when a session is stored and again when its identity lands, so
     * the slot gets the name/handle/avatar as soon as they are known.
     */
    private void captureSlot() {
        if (signedIn()) {
            AccountExtras.captureCurrent(appContext);
        }
    }

    public void onOAuthTokens(String access, String refresh, long expiresInSeconds) {
        accessToken = access;
        if (refresh != null) {
            refreshToken = refresh;
            write("refresh_token", refreshToken);
        }
        write("access_token", accessToken);
        expiresAtMs = System.currentTimeMillis() + expiresInSeconds * 1000L;
        prefs.edit().putLong("expires_at", expiresAtMs).commit();
    }

    public void onIdentity(String name, String avatar, String pageId) {
        onIdentity(name, avatar, pageId, null, null);
    }

    public void onIdentity(String name, String avatar, String pageId,
                           String handle, String byline) {
        if (name != null && !name.isEmpty()) {
            accountName = name;
            write("account_name", name);
        }
        if (avatar != null && !avatar.isEmpty()) {
            avatarUrl = avatar;
            write("avatar_url", avatar);
        }
        if (pageId != null && !pageId.isEmpty()) {
            pageIdToken = pageId;
            write("page_id", pageId);
        }
        if (handle != null && !handle.isEmpty()) {
            accountHandle = handle;
            write("account_handle", handle);
        }
        if (byline != null && !byline.isEmpty()) {
            accountByline = byline;
            write("account_byline", byline);
        }
        captureSlot();
    }

    public void signOut() {
        cookie = null;
        accessToken = null;
        refreshToken = null;
        expiresAtMs = 0L;
        accountName = null;
        accountHandle = null;
        accountByline = null;
        avatarUrl = null;
        pageIdToken = null;
        // commit(), not apply(): sign-out is often followed at once by
        // a process restart, and the cleared session must survive it.
        prefs.edit().clear().commit();
        // The saved slot stays for one-tap switching back, but it is
        // no longer the active account.
        AccountExtras.clearActiveSlot(appContext);
    }

    /**
     * Authorization headers for an InnerTube call, or empty when guest.
     * Cookie sessions sign with SAPISIDHASH; TV-code sessions send the
     * OAuth bearer token. Call from a background thread: an expired
     * access token is refreshed inline.
     */
    public Map<String, String> authHeaders(String origin) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        if (cookie != null) {
            headers.put("Cookie", cookie);
            String sapisid = cookieValue(cookie, "SAPISID");
            if (sapisid == null) {
                sapisid = cookieValue(cookie, "__Secure-3PSAPISID");
            }
            if (sapisid == null) {
                sapisid = cookieValue(cookie, "__Secure-1PSAPISID");
            }
            if (sapisid != null) {
                long now = System.currentTimeMillis() / 1000L;
                headers.put("Authorization",
                        "SAPISIDHASH " + now + "_" + sha1(now + " " + sapisid + " " + origin));
            }
        } else if (refreshToken != null) {
            String token = validAccessToken();
            if (token != null) {
                headers.put("Authorization", "Bearer " + token);
                if (pageIdToken != null) {
                    headers.put("X-Goog-Pageid", pageIdToken);
                }
            }
        }
        return headers;
    }

    private String validAccessToken() {
        if (accessToken != null
                && expiresAtMs > System.currentTimeMillis() + 60_000L) {
            return accessToken;
        }
        if (refreshToken == null) {
            return accessToken;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Map<String, String> form = new LinkedHashMap<String, String>();
                form.put("client_id", CLIENT_ID);
                form.put("client_secret", CLIENT_SECRET);
                form.put("refresh_token", refreshToken);
                form.put("grant_type", "refresh_token");
                JSONObject root = new JSONObject(Http.postFormAllowError(TOKEN_URL, form));
                String fresh = root.optString("access_token");
                if (!fresh.isEmpty()) {
                    String rotated = root.optString("refresh_token");
                    onOAuthTokens(fresh, rotated.isEmpty() ? null : rotated,
                            root.optLong("expires_in", 3600L));
                    return fresh;
                }
                String error = root.optString("error");
                if (!error.isEmpty()) {
                    Diagnostics.log("Access token refresh rejected: " + error);
                    if ("invalid_grant".equals(error)) {
                        // The refresh token is dead (revoked/expired):
                        // sign out cleanly instead of failing every
                        // request with a zombie session forever.
                        Diagnostics.log("Refresh token invalid, signing out");
                        signOut();
                        return null;
                    }
                    break;
                }
            } catch (Exception e) {
                Diagnostics.log("Access token refresh attempt " + (attempt + 1)
                        + " failed: " + e.getMessage());
                try {
                    Thread.sleep(1000L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return accessToken;
    }

    // ------------------------------------------------------------ device flow

    public static final class DeviceCode {
        public String deviceCode;
        public String userCode;
        public String verificationUrl;
        public int intervalSeconds;
        public int expiresInSeconds;
    }

    /** Blocking; call from a background thread. */
    public static DeviceCode requestDeviceCode() throws Exception {
        Map<String, String> form = new LinkedHashMap<String, String>();
        form.put("client_id", CLIENT_ID);
        form.put("scope", SCOPE);
        JSONObject root = new JSONObject(Http.postFormAllowError(DEVICE_CODE_URL, form));
        String error = root.optString("error");
        if (!error.isEmpty()) {
            String description = root.optString("error_description");
            Diagnostics.log("TV code request rejected: " + error
                    + (description.isEmpty() ? "" : " (" + description + ")"));
            throw new Exception(error.replace('_', ' ')
                    + (description.isEmpty() ? "" : ": " + description));
        }
        DeviceCode code = new DeviceCode();
        code.deviceCode = root.getString("device_code");
        code.userCode = root.getString("user_code");
        code.verificationUrl = root.optString("verification_url", "https://www.google.com/device");
        code.intervalSeconds = root.optInt("interval", 5);
        code.expiresInSeconds = root.optInt("expires_in", 1800);
        Diagnostics.log("TV code issued, polling every " + code.intervalSeconds
                + "s, expires in " + code.expiresInSeconds + "s");
        return code;
    }

    public static final int POLL_PENDING = 0;
    public static final int POLL_SUCCESS = 1;
    public static final int POLL_SLOW_DOWN = 2;

    /**
     * One poll of the token endpoint. Transient network failures surface
     * as IOException and must be retried by the caller — a dropped
     * connection (e.g. "Software caused connection abort" on mobile
     * data) must never kill sign-in. Only real terminal answers
     * (access_denied, expired_token, invalid_grant, ...) throw here.
     */
    public int pollDeviceCodeState(String deviceCode) throws Exception {
        Map<String, String> form = new LinkedHashMap<String, String>();
        form.put("client_id", CLIENT_ID);
        form.put("client_secret", CLIENT_SECRET);
        form.put("device_code", deviceCode);
        form.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        JSONObject root = new JSONObject(Http.postFormAllowError(TOKEN_URL, form));
        String access = root.optString("access_token");
        if (!access.isEmpty()) {
            String refresh = root.optString("refresh_token");
            // Fresh TV-code session: drop any web cookie + identity
            // from a previous account before storing the new tokens.
            clearCookieAndIdentity();
            onOAuthTokens(access, refresh.isEmpty() ? null : refresh,
                    root.optLong("expires_in", 3600L));
            captureSlot();
            Diagnostics.log("TV code sign-in succeeded, tokens stored");
            return POLL_SUCCESS;
        }
        String error = root.optString("error");
        if ("authorization_pending".equals(error)) {
            return POLL_PENDING;
        }
        if ("slow_down".equals(error)) {
            Diagnostics.log("TV code poll: slow_down, backing off");
            return POLL_SLOW_DOWN;
        }
        String description = root.optString("error_description");
        Diagnostics.log("TV code sign-in terminal error: " + error
                + (description.isEmpty() ? "" : " (" + description + ")"));
        throw new Exception("Sign-in " + (error.isEmpty() ? "failed" : error.replace('_', ' '))
                + (description.isEmpty() ? "" : ": " + description));
    }

    // ------------------------------------------------------------ storage

    private void write(String key, String value) {
        // commit(): session writes are rare and a restart can follow
        // immediately (account switch / guest), so they must be durable.
        if (value == null) {
            prefs.edit().remove(key).commit();
            return;
        }
        prefs.edit().putString(key, encrypt(value)).commit();
    }

    private String read(String key) {
        String stored = prefs.getString(key, null);
        if (stored == null) {
            return null;
        }
        String value = decrypt(stored);
        return value == null || value.isEmpty() ? null : value;
    }

    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) store.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }

    private String encrypt(String plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] joined = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, joined, 0, iv.length);
            System.arraycopy(body, 0, joined, iv.length, body.length);
            return "enc:" + Base64.encodeToString(joined, Base64.NO_WRAP);
        } catch (Exception e) {
            // Keystore unavailable on this device; app-private storage only.
            return "plain:" + Base64.encodeToString(
                    plain.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }
    }

    private String decrypt(String stored) {
        try {
            if (stored.startsWith("plain:")) {
                return new String(Base64.decode(stored.substring(6), Base64.NO_WRAP),
                        StandardCharsets.UTF_8);
            }
            if (!stored.startsWith("enc:")) {
                return null;
            }
            byte[] joined = Base64.decode(stored.substring(4), Base64.NO_WRAP);
            byte[] iv = new byte[12];
            System.arraycopy(joined, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] body = cipher.doFinal(joined, 12, joined.length - 12);
            return new String(body, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------ helpers

    static String cookieValue(String cookie, String name) {
        for (String part : cookie.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith(name + "=")) {
                return trimmed.substring(name.length() + 1);
            }
        }
        return null;
    }

    private static String sha1(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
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

    static String formEncode(Map<String, String> form) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(e.getKey(), "UTF-8"))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        return sb.toString();
    }
}
