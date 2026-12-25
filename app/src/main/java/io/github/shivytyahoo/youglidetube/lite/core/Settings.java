package io.github.shivytyahoo.youglidetube.lite.core;

import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Typed access to every user setting, all in the shared "lite_prefs"
 * file. Other features read settings only through here, so a key name or
 * a default lives in exactly one place. The download folder pair is
 * owned by {@link Downloader}. Subtitles live under "subtitle_lang";
 * the older "caption_lang" key WatchActivity reads today is mirrored on
 * every write so both names always agree (absent = subtitles off).
 */
public final class Settings {

    public static final String PREFS = "lite_prefs";

    public static final String KEY_DEFAULT_QUALITY = "default_quality";
    public static final String KEY_PLAYBACK_SPEED = "default_speed";
    public static final String KEY_AUTOPLAY_NEXT = "autoplay_next";
    public static final String KEY_BACKGROUND_PLAY = "background_play";
    public static final String KEY_PIP_AUTO_ENTER = "pip_auto";
    public static final String KEY_SUBTITLE_LANG = "subtitle_lang";
    /** Legacy mirror of {@link #KEY_SUBTITLE_LANG}; do not read directly. */
    public static final String KEY_CAPTION_LANG = "caption_lang";
    public static final String KEY_APP_LANGUAGE = "app_language";
    public static final String KEY_CONTENT_COUNTRY = "content_country";
    public static final String KEY_BUFFER_SECONDS = "buffer_seconds";
    public static final String KEY_AUDIO_TRACK_ID = "audio_track_id";
    public static final String KEY_SPONSORBLOCK = "sponsorblock";
    public static final String KEY_DEARROW = "dearrow";
    public static final String KEY_RYD = "ryd";
    public static final String KEY_THEME_ACCENT = "accent";
    public static final String KEY_BATTERY_SAVER = "battery_saver";
    public static final String KEY_NOTIFICATIONS_INTERVAL =
            "notifications_interval_hours";
    /** Per-network quality; -1 inherits {@link #KEY_DEFAULT_QUALITY}. */
    public static final String KEY_QUALITY_WIFI = "quality_wifi";
    public static final String KEY_QUALITY_MOBILE = "quality_mobile";
    public static final String KEY_RESTRICTED_MODE = "restricted_mode";
    public static final String KEY_PROXY_ENABLED = "proxy_enabled";
    public static final String KEY_PROXY_TYPE = "proxy_type";
    public static final String KEY_PROXY_HOST = "proxy_host";
    public static final String KEY_PROXY_PORT = "proxy_port";
    public static final String KEY_CUSTOM_SPEEDS_ENABLED =
            "custom_speeds_enabled";
    public static final String KEY_CUSTOM_SPEED_PRESETS =
            "custom_speed_presets";
    public static final String KEY_FONT = "font_family";
    public static final String KEY_NAV_ORDER = "nav_order";
    /**
     * Custom theme colours share the keys SystemExtras presets write
     * ("theme_bg"/"theme_surface") plus the accent key above, so the
     * editor, the presets and every screen reading those keys always
     * agree; this flag only records that the colours came from the
     * editor rather than a preset.
     */
    public static final String KEY_CUSTOM_THEME = "custom_theme";
    public static final String KEY_THEME_BG = "theme_bg";
    public static final String KEY_THEME_SURFACE = "theme_surface";

    public static final int PROXY_HTTP = 0;
    public static final int PROXY_SOCKS = 1;
    public static final String[] PROXY_TYPE_NAMES = {"HTTP", "SOCKS"};

    /** System font families (no downloads), index-aligned. */
    public static final String[] FONT_NAMES = {
            "System default", "Sans", "Serif", "Monospace",
            "Condensed", "Light",
    };
    public static final String[] FONT_FAMILIES = {
            "sans-serif", "sans-serif", "serif", "monospace",
            "sans-serif-condensed", "sans-serif-light",
    };

    /** Bottom-nav destinations, in their factory order. */
    public static final String[] NAV_ITEMS = {
            "home", "shorts", "music", "library", "subs",
    };
    public static final String[] NAV_LABELS = {
            "Home", "Shorts", "Music", "Library", "Subscriptions",
    };

    /** Default-quality choices; 0 means Auto. */
    public static final int[] QUALITY_HEIGHTS =
            {0, 360, 480, 720, 1080, 1440, 2160, 4320};

    /** Playback-speed choices, the same ladder the watch page offers. */
    public static final float[] SPEEDS =
            {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};

    /** Accent choices: display name and ARGB colour, index-aligned. */
    public static final String[] ACCENT_NAMES =
            {"Red", "Blue", "Green", "Purple", "Orange", "Pink", "Teal"};
    public static final int[] ACCENT_COLORS = {
            0xFFFF0033, 0xFF3EA6FF, 0xFF2BA640, 0xFF9B5DE5,
            0xFFF77F00, 0xFFFF5D8F, 0xFF00B4A2,
    };
    public static final int DEFAULT_ACCENT = ACCENT_COLORS[0];

    /** Notification check intervals in hours; 0 means off. */
    public static final int[] NOTIFICATION_INTERVAL_HOURS =
            {0, 1, 2, 3, 6, 12, 24};

    /** Buffer-ahead choices in seconds for the player. */
    public static final int[] BUFFER_SECONDS = {60, 90, 120, 180};

    /** App/feed language choices (InnerTube hl), index-aligned. */
    public static final String[] LANGUAGE_CODES = {
            "en", "hi", "ur", "bn", "ta", "te", "mr", "gu", "pa", "kn",
            "ml", "es", "fr", "de", "pt", "ar", "id", "ja", "ko", "ru",
    };
    public static final String[] LANGUAGE_NAMES = {
            "English", "Hindi", "Urdu", "Bengali", "Tamil", "Telugu",
            "Marathi", "Gujarati", "Punjabi", "Kannada", "Malayalam",
            "Spanish", "French", "German", "Portuguese", "Arabic",
            "Indonesian", "Japanese", "Korean", "Russian",
    };

    /** Content country choices (InnerTube gl), index-aligned. */
    public static final String[] COUNTRY_CODES = {
            "IN", "US", "GB", "PK", "BD", "AE", "SA", "NP", "LK", "CA",
            "AU", "DE", "FR", "BR", "ID", "JP", "KR",
    };
    public static final String[] COUNTRY_NAMES = {
            "India", "United States", "United Kingdom", "Pakistan",
            "Bangladesh", "UAE", "Saudi Arabia", "Nepal", "Sri Lanka",
            "Canada", "Australia", "Germany", "France", "Brazil",
            "Indonesia", "Japan", "South Korea",
    };

    /**
     * Preferred subtitle languages: code and display name, index-aligned.
     * The empty code means subtitles off. A video that does not carry the
     * chosen language simply plays without subtitles until the user picks
     * one on the watch page, which rewrites the same key.
     */
    public static final String[] SUBTITLE_CODES = {
            "", "en", "hi", "ur", "bn", "ta", "te", "mr", "gu", "pa",
            "kn", "ml", "es", "fr", "de", "pt", "ar", "id", "ja", "ko",
            "ru", "zh",
    };
    public static final String[] SUBTITLE_NAMES = {
            "Off", "English", "Hindi", "Urdu", "Bengali", "Tamil",
            "Telugu", "Marathi", "Gujarati", "Punjabi", "Kannada",
            "Malayalam", "Spanish", "French", "German", "Portuguese",
            "Arabic", "Indonesian", "Japanese", "Korean", "Russian",
            "Chinese",
    };

    private Settings() {
    }

    public static SharedPreferences prefs(Context context) {
        captureContext(context);
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Application context captured from any caller that has one, so the
     * context-free API classes (Search/Shorts/Discovery) can still read
     * the feed language/country and the AI/battery gates. Auth.get and
     * every Settings screen call this; LiteApp reaches Auth at startup,
     * so the capture happens before any feed request.
     */
    private static volatile Context appContext;

    public static void captureContext(Context context) {
        if (context != null && appContext == null) {
            appContext = context.getApplicationContext();
        }
    }

    public static Context capturedContext() {
        return appContext;
    }

    /** Feed language (hl) for context-free callers; "en" until captured. */
    public static String feedLanguageCode() {
        Context context = appContext;
        return context == null ? "en" : appLanguage(context);
    }

    /** Content country (gl) for context-free callers; "IN" until captured. */
    public static String contentCountryCode() {
        Context context = appContext;
        return context == null ? "IN" : contentCountry(context);
    }

    /** Same TV test Ui.isTv uses, kept here so core needs no ui import. */
    public static boolean isTv(Context context) {
        if (context == null) {
            return false;
        }
        UiModeManager manager = (UiModeManager)
                context.getSystemService(Context.UI_MODE_SERVICE);
        return manager != null && manager.getCurrentModeType()
                == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    // ------------------------------------------------------------- playback

    /**
     * Height a new video starts at; 0 = Auto. A manual choice in Settings
     * is a starting lock, not a cap: the watch page quality menu can
     * still change it per video, and Auto stays capped by the display.
     */
    public static int defaultQualityHeight(Context context) {
        int value = prefs(context).getInt(KEY_DEFAULT_QUALITY, 0);
        for (int height : QUALITY_HEIGHTS) {
            if (height == value) {
                return value;
            }
        }
        return 0;
    }

    public static void setDefaultQualityHeight(Context context, int height) {
        prefs(context).edit().putInt(KEY_DEFAULT_QUALITY, height).apply();
    }

    public static String qualityLabel(int height) {
        return height == 0 ? "Auto" : height + "p";
    }

    /** Speed a new video starts at; the watch page can change it live. */
    public static float playbackSpeed(Context context) {
        float value = prefs(context).getFloat(KEY_PLAYBACK_SPEED, 1f);
        // Up to 4x so a custom speed preset can be the default too.
        return value >= 0.25f && value <= 4f ? value : 1f;
    }

    public static void setPlaybackSpeed(Context context, float speed) {
        prefs(context).edit().putFloat(KEY_PLAYBACK_SPEED, speed).apply();
    }

    public static String speedLabel(float speed) {
        return speed == 1f ? "Normal (1x)" : trimFloat(speed) + "x";
    }

    private static String trimFloat(float value) {
        String text = String.valueOf(value);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }

    /** Play the next Up Next video when the current one ends. */
    public static boolean autoplayNext(Context context) {
        return prefs(context).getBoolean(KEY_AUTOPLAY_NEXT, true);
    }

    public static void setAutoplayNext(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTOPLAY_NEXT, enabled).apply();
    }

    /**
     * Keep audio playing when the app leaves the foreground. Phone
     * only: on TV there is no background to play in, so the gate is
     * always off there and the row is hidden.
     */
    public static boolean backgroundPlay(Context context) {
        return !isTv(context)
                && prefs(context).getBoolean(KEY_BACKGROUND_PLAY, true);
    }

    public static void setBackgroundPlay(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_BACKGROUND_PLAY, enabled).apply();
    }

    /** Enter picture-in-picture automatically on Home (phone only). */
    public static boolean pipAutoEnter(Context context) {
        return prefs(context).getBoolean(KEY_PIP_AUTO_ENTER, true);
    }

    public static void setPipAutoEnter(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_PIP_AUTO_ENTER, enabled).apply();
    }

    // ------------------------------------------------------------ subtitles

    /**
     * Preferred subtitle language code, or null when subtitles are off.
     * The watch page writes only the legacy "caption_lang" key, so the
     * two keys are reconciled on every read: caption_lang present wins
     * and is mirrored into subtitle_lang; caption_lang absent while
     * subtitle_lang is present means the watch page turned subtitles
     * off (Settings always writes both), so the stale mirror is
     * cleared instead of resurrecting captions.
     */
    public static String subtitleLanguage(Context context) {
        SharedPreferences prefs = prefs(context);
        String caption = prefs.getString(KEY_CAPTION_LANG, null);
        String subtitle = prefs.getString(KEY_SUBTITLE_LANG, null);
        if (caption != null && !caption.isEmpty()) {
            if (!caption.equals(subtitle)) {
                prefs.edit().putString(KEY_SUBTITLE_LANG, caption).apply();
            }
            return caption;
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            prefs.edit().remove(KEY_SUBTITLE_LANG)
                    .remove(KEY_CAPTION_LANG).apply();
        }
        return null;
    }

    public static void setSubtitleLanguage(Context context, String code) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (code == null || code.isEmpty()) {
            editor.remove(KEY_SUBTITLE_LANG);
            editor.remove(KEY_CAPTION_LANG);
        } else {
            editor.putString(KEY_SUBTITLE_LANG, code);
            editor.putString(KEY_CAPTION_LANG, code);
        }
        editor.apply();
    }

    public static String subtitleName(String code) {
        if (code != null) {
            for (int i = 0; i < SUBTITLE_CODES.length; i++) {
                if (SUBTITLE_CODES[i].equals(code)) {
                    return SUBTITLE_NAMES[i];
                }
            }
        }
        return code == null || code.isEmpty() ? "Off" : code;
    }

    /** Remembered audio track id (dub choice), owned by the watch page. */
    public static String audioTrackId(Context context) {
        return prefs(context).getString(KEY_AUDIO_TRACK_ID, null);
    }

    // ------------------------------------------------------- enhancements

    /** Skip sponsor and self-promo segments (SponsorBlock). */
    public static boolean sponsorBlockEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SPONSORBLOCK, true);
    }

    public static void setSponsorBlockEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SPONSORBLOCK, enabled).apply();
    }

    /** Replace clickbait titles and thumbnails with community ones. */
    public static boolean deArrowEnabled(Context context) {
        return prefs(context).getBoolean(KEY_DEARROW, false);
    }

    public static void setDeArrowEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DEARROW, enabled).apply();
    }

    /** Show the dislike count from Return YouTube Dislike. */
    public static boolean rydEnabled(Context context) {
        return prefs(context).getBoolean(KEY_RYD, true);
    }

    public static void setRydEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_RYD, enabled).apply();
    }

    // ------------------------------------------------------------ downloads

    /** Chosen download folder tree URI, or null for the default folder. */
    public static String downloadFolderUri(Context context) {
        return prefs(context).getString(Downloader.PREF_FOLDER_URI, null);
    }

    /** Display name of the chosen folder; the default when none is chosen. */
    public static String downloadFolderName(Context context) {
        String name = prefs(context).getString(Downloader.PREF_FOLDER_NAME, null);
        return name == null ? "Downloads/YouGlideTubeLite" : name;
    }

    /** Back to the default Downloads/YouGlideTubeLite folder. */
    public static void resetDownloadFolder(Context context) {
        prefs(context).edit()
                .remove(Downloader.PREF_FOLDER_URI)
                .remove(Downloader.PREF_FOLDER_NAME)
                .apply();
    }

    public static boolean hasCustomDownloadFolder(Context context) {
        return downloadFolderUri(context) != null;
    }

    public static void setDownloadFolder(Context context, String treeUri, String name) {
        prefs(context).edit()
                .putString(Downloader.PREF_FOLDER_URI, treeUri)
                .putString(Downloader.PREF_FOLDER_NAME,
                        name == null || name.isEmpty() ? "chosen folder" : name)
                .apply();
    }

    // ------------------------------------------------------------ appearance

    /** Accent colour for focus pills and highlights. */
    public static int accentColor(Context context) {
        return prefs(context).getInt(KEY_THEME_ACCENT, DEFAULT_ACCENT);
    }

    public static void setAccentColor(Context context, int color) {
        prefs(context).edit().putInt(KEY_THEME_ACCENT, color).apply();
    }

    public static String accentName(int color) {
        for (int i = 0; i < ACCENT_COLORS.length; i++) {
            if (ACCENT_COLORS[i] == color) {
                return ACCENT_NAMES[i];
            }
        }
        return "Custom";
    }

    /**
     * Battery saver: lighter work everywhere (no feed previews, smaller
     * thumbnail work, no background polling). Never applied on TV, where
     * the feature does not exist.
     */
    public static boolean batterySaver(Context context) {
        // Never on TV: the feature does not exist there, even if a
        // phone backup/profile carried the flag over.
        return !isTv(context)
                && prefs(context).getBoolean(KEY_BATTERY_SAVER, false);
    }

    public static void setBatterySaver(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_BATTERY_SAVER, enabled).apply();
        // New-video checks pause while the saver is on and resume when
        // it goes off; apply immediately either way.
        if (enabled && !isTv(context)) {
            NotificationsCheck.cancelSchedule(context);
        } else {
            NotificationsCheck.schedule(context);
        }
    }

    /** Thumbnail width cap the saver imposes; grids ask here. */
    public static int thumbnailMaxWidth(Context context) {
        return batterySaver(context) ? 320 : 720;
    }

    /** Animated backgrounds / decorative motion gate. */
    public static boolean animationsAllowed(Context context) {
        return !batterySaver(context);
    }

    /** Background new-video polling gate. */
    public static boolean notificationChecksAllowed(Context context) {
        return !batterySaver(context);
    }

    // ---------------------------------------------------------- notifications

    /** Hours between new-video checks; 0 means notifications are off. */
    public static int notificationsIntervalHours(Context context) {
        int value = prefs(context).getInt(KEY_NOTIFICATIONS_INTERVAL, 1);
        for (int interval : NOTIFICATION_INTERVAL_HOURS) {
            if (interval == value) {
                return value;
            }
        }
        return 1;
    }

    public static void setNotificationsIntervalHours(Context context, int hours) {
        prefs(context).edit().putInt(KEY_NOTIFICATIONS_INTERVAL, hours).apply();
        // The alarm must follow the new interval now, not at next
        // launch (and stays disarmed while battery saver pauses it).
        if (batterySaver(context)) {
            NotificationsCheck.cancelSchedule(context);
        } else {
            NotificationsCheck.schedule(context);
        }
    }

    /** Interval actually in force: 0 while battery saver pauses checks. */
    public static int effectiveNotificationsIntervalHours(Context context) {
        return notificationChecksAllowed(context)
                ? notificationsIntervalHours(context) : 0;
    }

    public static String notificationsLabel(int hours) {
        if (hours == 0) {
            return "Off";
        }
        if (hours == 1) {
            return "Every hour";
        }
        if (hours == 24) {
            return "Once a day";
        }
        return "Every " + hours + " hours";
    }

    // ------------------------------------------------------- language/region

    /** Feed and interface language (InnerTube hl). */
    public static String appLanguage(Context context) {
        String code = prefs(context).getString(KEY_APP_LANGUAGE, "en");
        return code == null || code.isEmpty() ? "en" : code;
    }

    public static void setAppLanguage(Context context, String code) {
        prefs(context).edit().putString(KEY_APP_LANGUAGE, code).apply();
    }

    public static String languageName(String code) {
        return nameFor(LANGUAGE_CODES, LANGUAGE_NAMES, code);
    }

    /** Content country (InnerTube gl) for feeds and trending. */
    public static String contentCountry(Context context) {
        String code = prefs(context).getString(KEY_CONTENT_COUNTRY, "IN");
        return code == null || code.isEmpty() ? "IN" : code;
    }

    public static void setContentCountry(Context context, String code) {
        prefs(context).edit().putString(KEY_CONTENT_COUNTRY, code).apply();
    }

    public static String countryName(String code) {
        return nameFor(COUNTRY_CODES, COUNTRY_NAMES, code);
    }

    private static String nameFor(String[] codes, String[] names, String code) {
        if (code != null) {
            for (int i = 0; i < codes.length; i++) {
                if (codes[i].equals(code)) {
                    return names[i];
                }
            }
        }
        return code == null ? "" : code;
    }

    /** How far ahead the player buffers, in seconds (60-180). */
    public static int bufferSeconds(Context context) {
        int value = prefs(context).getInt(KEY_BUFFER_SECONDS, 60);
        for (int seconds : BUFFER_SECONDS) {
            if (seconds == value) {
                return value;
            }
        }
        // Legacy 15/30s choices and anything out of range clamp in.
        return Math.max(BUFFER_SECONDS[0],
                Math.min(BUFFER_SECONDS[BUFFER_SECONDS.length - 1], value));
    }

    public static void setBufferSeconds(Context context, int seconds) {
        prefs(context).edit().putInt(KEY_BUFFER_SECONDS, seconds).apply();
    }

    // ------------------------------------------- per-network quality

    /** Wi-Fi/ethernet starting quality; -1 inherits the default. */
    public static int wifiQualityHeight(Context context) {
        return storedQuality(context, KEY_QUALITY_WIFI);
    }

    public static void setWifiQualityHeight(Context context, int height) {
        prefs(context).edit().putInt(KEY_QUALITY_WIFI, height).apply();
    }

    /** Mobile-data starting quality; -1 inherits the default. */
    public static int mobileQualityHeight(Context context) {
        return storedQuality(context, KEY_QUALITY_MOBILE);
    }

    public static void setMobileQualityHeight(Context context, int height) {
        prefs(context).edit().putInt(KEY_QUALITY_MOBILE, height).apply();
    }

    private static int storedQuality(Context context, String key) {
        int value = prefs(context).getInt(key, -1);
        if (value == -1) {
            return -1;
        }
        for (int height : QUALITY_HEIGHTS) {
            if (height == value) {
                return value;
            }
        }
        return -1;
    }

    /** Label for a per-network quality value, -1 included. */
    public static String networkQualityLabel(int height) {
        return height < 0 ? "Same as default" : qualityLabel(height);
    }

    /**
     * True on Wi-Fi or ethernet (the unmetered transports); false on
     * mobile data and when the network cannot be read, so an unknown
     * connection falls back to the mobile choice, never the reverse.
     */
    public static boolean onWifiOrEthernet(Context context) {
        if (context == null) {
            return false;
        }
        try {
            ConnectivityManager manager = (ConnectivityManager)
                    context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) {
                return false;
            }
            Network network = manager.getActiveNetwork();
            NetworkCapabilities caps = network == null ? null
                    : manager.getNetworkCapabilities(network);
            return caps != null && (caps.hasTransport(
                            NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(
                            NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The starting quality for the connection in use right now: the
     * Wi-Fi or mobile choice when one is set, else the plain default.
     * 0 = Auto, same contract as {@link #defaultQualityHeight}. The
     * watch page and Music should seed a new video from this instead
     * of defaultQualityHeight so the per-network choices take effect.
     */
    public static int effectiveQualityHeight(Context context) {
        int chosen = onWifiOrEthernet(context)
                ? wifiQualityHeight(context)
                : mobileQualityHeight(context);
        return chosen >= 0 ? chosen : defaultQualityHeight(context);
    }

    // ---------------------------------------------------- speed presets

    /** Whether the user's own speed list replaces {@link #SPEEDS}. */
    public static boolean customSpeedsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_CUSTOM_SPEEDS_ENABLED, false);
    }

    public static void setCustomSpeedsEnabled(Context context,
                                              boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_CUSTOM_SPEEDS_ENABLED, enabled).apply();
    }

    /** Raw comma list as typed, e.g. "0.5, 1, 1.5, 2, 3". */
    public static String customSpeedPresetsRaw(Context context) {
        String raw = prefs(context).getString(KEY_CUSTOM_SPEED_PRESETS, "");
        return raw == null ? "" : raw;
    }

    public static void setCustomSpeedPresetsRaw(Context context, String raw) {
        prefs(context).edit().putString(KEY_CUSTOM_SPEED_PRESETS,
                raw == null ? "" : raw.trim()).apply();
    }

    /**
     * The speed choices every picker should offer: the custom list
     * when enabled and it parses to at least one value in 0.25-4x
     * (sorted, de-duplicated), otherwise the built-in {@link #SPEEDS}
     * ladder. Never empty.
     */
    public static float[] speedPresets(Context context) {
        if (!customSpeedsEnabled(context)) {
            return SPEEDS;
        }
        float[] parsed = parseSpeedPresets(customSpeedPresetsRaw(context));
        return parsed.length == 0 ? SPEEDS : parsed;
    }

    /** Parse a comma/space speed list; invalid entries are dropped. */
    public static float[] parseSpeedPresets(String raw) {
        List<Float> values = new ArrayList<Float>();
        if (raw != null) {
            for (String part : raw.split("[,\\s]+")) {
                if (part.isEmpty()) {
                    continue;
                }
                try {
                    float value = Float.parseFloat(part);
                    if (value >= 0.25f && value <= 4f
                            && !values.contains(value)) {
                        values.add(value);
                    }
                } catch (NumberFormatException ignored) {
                    // One bad entry must not lose the rest.
                }
            }
        }
        java.util.Collections.sort(values);
        float[] out = new float[values.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = values.get(i);
        }
        return out;
    }

    /** "0.5x, 1x, 1.5x" style label for the preset list in force. */
    public static String speedPresetsLabel(Context context) {
        StringBuilder sb = new StringBuilder();
        for (float speed : speedPresets(context)) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(trimFloat(speed)).append('x');
        }
        return sb.toString();
    }

    // --------------------------------------------------- restricted mode

    /**
     * Restricted Mode: hide mature content. The feed/player request
     * builders are the consumer: when this is on they must send
     * context.user.lockedSafetyMode=true and racyCheckOk /
     * contentCheckOk=false (the same fields the main app sends).
     */
    public static boolean restrictedMode(Context context) {
        return prefs(context).getBoolean(KEY_RESTRICTED_MODE, false);
    }

    public static void setRestrictedMode(Context context, boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_RESTRICTED_MODE, enabled).apply();
    }

    /** Context-free read for the request builders; off until captured. */
    public static boolean restrictedMode() {
        Context context = appContext;
        return context != null && restrictedMode(context);
    }

    // ------------------------------------------------------------ proxy

    public static boolean proxyEnabled(Context context) {
        return prefs(context).getBoolean(KEY_PROXY_ENABLED, false);
    }

    public static void setProxyEnabled(Context context, boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_PROXY_ENABLED, enabled).apply();
    }

    /** {@link #PROXY_HTTP} or {@link #PROXY_SOCKS}. */
    public static int proxyType(Context context) {
        return prefs(context).getInt(KEY_PROXY_TYPE, PROXY_HTTP)
                == PROXY_SOCKS ? PROXY_SOCKS : PROXY_HTTP;
    }

    public static void setProxyType(Context context, int type) {
        prefs(context).edit().putInt(KEY_PROXY_TYPE,
                type == PROXY_SOCKS ? PROXY_SOCKS : PROXY_HTTP).apply();
    }

    public static String proxyHost(Context context) {
        String host = prefs(context).getString(KEY_PROXY_HOST, "");
        return host == null ? "" : host.trim();
    }

    public static void setProxyHost(Context context, String host) {
        prefs(context).edit().putString(KEY_PROXY_HOST,
                host == null ? "" : host.trim()).apply();
    }

    public static int proxyPort(Context context) {
        int port = prefs(context).getInt(KEY_PROXY_PORT, 0);
        return port >= 1 && port <= 65535 ? port : 0;
    }

    public static void setProxyPort(Context context, int port) {
        prefs(context).edit().putInt(KEY_PROXY_PORT, port).apply();
    }

    /** True only when the proxy is on AND fully addressed. */
    public static boolean proxyConfigured(Context context) {
        return proxyEnabled(context) && !proxyHost(context).isEmpty()
                && proxyPort(context) > 0;
    }

    /** "HTTP 127.0.0.1:8080", "Off", or "On, needs host and port". */
    public static String proxyLabel(Context context) {
        if (!proxyEnabled(context)) {
            return "Off";
        }
        if (!proxyConfigured(context)) {
            return "On, needs host and port";
        }
        return PROXY_TYPE_NAMES[proxyType(context)] + " "
                + proxyHost(context) + ":" + proxyPort(context);
    }

    /**
     * The java.net proxy to open connections through, or null for a
     * direct connection (proxy off or incompletely addressed, so a
     * half-typed host never silently breaks every request). Http
     * already routes through this; any other code opening its own
     * HttpURLConnection should pass it to URL.openConnection(proxy).
     */
    public static Proxy proxy(Context context) {
        if (context == null || !proxyConfigured(context)) {
            return Proxy.NO_PROXY;
        }
        Proxy.Type type = proxyType(context) == PROXY_SOCKS
                ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
        return new Proxy(type, new InetSocketAddress(
                proxyHost(context), proxyPort(context)));
    }

    /** Context-free read for Http; direct until a context is captured. */
    public static Proxy proxy() {
        Context context = appContext;
        return context == null ? Proxy.NO_PROXY : proxy(context);
    }

    // ---------------------------------------------- custom theme + font

    public static boolean customThemeEnabled(Context context) {
        return prefs(context).getBoolean(KEY_CUSTOM_THEME, false);
    }

    /**
     * Theme background in force, or {@code fallback} when neither a
     * preset nor the editor has written one yet, so the factory look
     * is untouched until the user actually picks a theme.
     */
    public static int themeBackground(Context context, int fallback) {
        SharedPreferences prefs = prefs(context);
        return prefs.contains(KEY_THEME_BG)
                ? prefs.getInt(KEY_THEME_BG, fallback) : fallback;
    }

    /** Theme surface in force, same fallback rule as the background. */
    public static int themeSurface(Context context, int fallback) {
        SharedPreferences prefs = prefs(context);
        return prefs.contains(KEY_THEME_SURFACE)
                ? prefs.getInt(KEY_THEME_SURFACE, fallback) : fallback;
    }

    /**
     * Save the editor's three colours. They land in the same keys the
     * preset themes write, so Settings, Extras and Ui all follow at
     * once, and picking a preset later simply overwrites them.
     */
    public static void setCustomTheme(Context context, int accent,
                                      int background, int surface) {
        prefs(context).edit()
                .putBoolean(KEY_CUSTOM_THEME, true)
                .putInt(KEY_THEME_BG, background)
                .putInt(KEY_THEME_SURFACE, surface)
                .apply();
        setAccentColor(context, accent);
    }

    /** Editor is done: colours stay, the "custom" label goes. */
    public static void clearCustomThemeFlag(Context context) {
        prefs(context).edit().putBoolean(KEY_CUSTOM_THEME, false).apply();
    }

    /** "#RRGGBB" for a colour, for the editor's hex field. */
    public static String colorHex(int color) {
        return String.format("#%06X", color & 0xFFFFFF);
    }

    /** Parse "#RRGGBB"/"RRGGBB"; null when it is not a colour. */
    public static Integer parseColorHex(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (value.length() != 6) {
            return null;
        }
        try {
            return 0xFF000000 | Integer.parseInt(value, 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Chosen system font, an index into {@link #FONT_NAMES}. */
    public static int fontIndex(Context context) {
        int index = prefs(context).getInt(KEY_FONT, 0);
        return index < 0 || index >= FONT_NAMES.length ? 0 : index;
    }

    public static void setFontIndex(Context context, int index) {
        prefs(context).edit().putInt(KEY_FONT,
                index < 0 || index >= FONT_NAMES.length ? 0 : index)
                .apply();
    }

    /** Font family name for Typeface.create, e.g. "serif". */
    public static String fontFamily(Context context) {
        return FONT_FAMILIES[fontIndex(context)];
    }

    // -------------------------------------------------------- nav order

    /**
     * Bottom-nav order in force: always a full permutation of
     * {@link #NAV_ITEMS}. A stored value that is missing, duplicated
     * or unknown falls back to the factory order rather than losing
     * a destination. MainActivity's bottom nav should build its
     * buttons in this order (labels from {@link #navLabel}).
     */
    public static String[] navOrder(Context context) {
        String raw = prefs(context).getString(KEY_NAV_ORDER, "");
        List<String> order = new ArrayList<String>();
        if (raw != null) {
            for (String item : raw.split(",")) {
                String id = item.trim();
                if (isNavItem(id) && !order.contains(id)) {
                    order.add(id);
                }
            }
        }
        for (String item : NAV_ITEMS) {
            if (!order.contains(item)) {
                order.add(item);
            }
        }
        return order.toArray(new String[0]);
    }

    public static void setNavOrder(Context context, String[] order) {
        StringBuilder sb = new StringBuilder();
        if (order != null) {
            for (String item : order) {
                if (isNavItem(item)) {
                    if (sb.length() > 0) {
                        sb.append(',');
                    }
                    sb.append(item);
                }
            }
        }
        prefs(context).edit().putString(KEY_NAV_ORDER, sb.toString())
                .apply();
    }

    /** Move one destination up (-1) or down (+1); ends stay put. */
    public static void moveNavItem(Context context, int index, int delta) {
        String[] order = navOrder(context);
        int target = index + delta;
        if (index < 0 || index >= order.length
                || target < 0 || target >= order.length) {
            return;
        }
        String held = order[index];
        order[index] = order[target];
        order[target] = held;
        setNavOrder(context, order);
    }

    public static void resetNavOrder(Context context) {
        prefs(context).edit().remove(KEY_NAV_ORDER).apply();
    }

    public static String navLabel(String item) {
        for (int i = 0; i < NAV_ITEMS.length; i++) {
            if (NAV_ITEMS[i].equals(item)) {
                return NAV_LABELS[i];
            }
        }
        return item == null ? "" : item;
    }

    /** "Home, Shorts, Music, Library, Subscriptions" style label. */
    public static String navOrderLabel(Context context) {
        StringBuilder sb = new StringBuilder();
        for (String item : navOrder(context)) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(navLabel(item));
        }
        return sb.toString();
    }

    private static boolean isNavItem(String item) {
        if (item != null) {
            for (String known : NAV_ITEMS) {
                if (known.equals(item)) {
                    return true;
                }
            }
        }
        return false;
    }
}
