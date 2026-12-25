package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.github.shivytyahoo.youglidetube.lite.core.AccountExtras;
import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi;
import io.github.shivytyahoo.youglidetube.lite.core.EngagementApi;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.LibraryStore;
import io.github.shivytyahoo.youglidetube.lite.core.SearchApi;
import io.github.shivytyahoo.youglidetube.lite.core.Settings;
import io.github.shivytyahoo.youglidetube.lite.core.ShortsApi;
import io.github.shivytyahoo.youglidetube.lite.core.SystemExtras;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.AvatarView;
import io.github.shivytyahoo.youglidetube.lite.ui.IconButton;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Settings, hand-written in the main app's settings shape (concept
 * only): grouped cards, one row per setting with a small hand-drawn
 * icon in a tonal disc, title, a supporting line saying what the row
 * does or its current value, and a switch pill or value on the right.
 * Values live in {@link Settings}; this screen only reads and writes
 * them. Rows rebuild after every change so the value shown is always
 * the value stored, and D-pad focus returns to the row just used.
 * Zero assets: icons are the shared canvas glyphs, cards are code.
 */
public final class SettingsActivity extends Activity {

    private static final int REQUEST_FOLDER = 41;
    private static final int REQUEST_DIAGNOSTICS_SAVE = 42;
    private static final int REQUEST_WEB_LOGIN = 43;
    private static final int REQUEST_NOTIFICATIONS = 44;
    private String pendingDiagnostics;

    private interface RowAction {
        void run();
    }

    private static final class Spec {
        final String section;
        final String label;
        final String subtitle;
        final String value;
        final int icon;
        final Boolean toggle;
        boolean instant;
        final RowAction action;

        Spec(String section, String label, String subtitle, String value,
             int icon, Boolean toggle, RowAction action) {
            this.section = section;
            this.label = label;
            this.subtitle = subtitle;
            this.value = value;
            this.icon = icon;
            this.toggle = toggle;
            this.instant = toggle != null;
            this.action = action;
        }
    }

    private interface ChoiceListener {
        void onChosen(int index);
    }

    private boolean tv;
    private LinearLayout rootBox;
    private LinearLayout rowsBox;
    private EditText searchField;
    private String filter = "";
    private final List<View> focusableRows = new ArrayList<View>();
    private int lastFocusIndex = -1;
    private boolean resumedOnce;
    private volatile String cacheLabel = "…";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        Settings.captureContext(this);
        tv = Ui.isTv(this);
        View root = buildLayout();
        setContentView(root);
        Ui.applySystemBarInsets(root);
        rebuild(-1);
        if (tv && !focusableRows.isEmpty()) {
            focusableRows.get(0).requestFocus();
        }
        refreshCacheLabel();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!resumedOnce) {
            resumedOnce = true;
            return;
        }
        // Theme, account or interests may have changed in Extras.
        Ui.applyThemeBackground(rootBox);
        rebuild(lastFocusIndex);
    }

    // ------------------------------------------------------------- palette

    private boolean lightTheme() {
        int bg = SystemExtras.themeBackground(this);
        double luminance = (0.299 * Color.red(bg) + 0.587 * Color.green(bg)
                + 0.114 * Color.blue(bg)) / 255.0;
        return luminance > 0.6;
    }

    private int textColor() {
        return lightTheme() ? 0xFF141414 : Ui.TEXT;
    }

    private int secondaryColor() {
        return lightTheme() ? 0xFF5A5A5A : Ui.TEXT_SECONDARY;
    }

    private int cardColor() {
        return SystemExtras.themeSurface(this);
    }

    // ---------------------------------------------------------------- layout

    private View buildLayout() {
        rootBox = new LinearLayout(this);
        rootBox.setOrientation(LinearLayout.VERTICAL);
        Ui.applyThemeBackground(rootBox);
        int side = Ui.dp(this, tv ? 48 : 16);
        rootBox.setPadding(side, Ui.dp(this, tv ? 32 : 16), side,
                Ui.dp(this, 16));
        rootBox.addView(Ui.text(this, "Settings", tv ? 28 : 24,
                textColor(), true));
        TextView sub = Ui.text(this, "Playback, account, appearance and more",
                13, secondaryColor(), false);
        LinearLayout.LayoutParams subParams = wrap();
        subParams.setMargins(0, Ui.dp(this, 2), 0, 0);
        rootBox.addView(sub, subParams);

        searchField = new EditText(this);
        searchField.setHint("Search settings");
        searchField.setTextColor(textColor());
        searchField.setHintTextColor(secondaryColor());
        searchField.setSingleLine(true);
        searchField.setBackground(Ui.focusableBackground(this, cardColor(), 14));
        int pad = Ui.dp(this, 14);
        searchField.setPadding(pad, pad, pad, pad);
        searchField.setCompoundDrawablesWithIntrinsicBounds(
                Ui.glyphDrawable(this, IconButton.SEARCH, secondaryColor(), 18),
                null, null, null);
        searchField.setCompoundDrawablePadding(Ui.dp(this, 10));
        searchField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count,
                                          int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before,
                                      int count) {
                filter = s.toString().trim().toLowerCase();
                rebuild(-1);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        searchParams.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        rootBox.addView(searchField, searchParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        rowsBox = new LinearLayout(this);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setPadding(0, 0, 0, Ui.dp(this, 32));
        scroll.addView(rowsBox);
        rootBox.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return rootBox;
    }

    private void rebuild(int focusIndex) {
        // Async rebuilds (cache label, onResume) used to destroy
        // the focused row and restore by a stale click index, so
        // D-pad focus vanished. Capture where focus really is.
        View focused = getCurrentFocus();
        int current = focused == null ? -1
                : focusableRows.indexOf(focused);
        if (current >= 0) {
            focusIndex = current;
            lastFocusIndex = current;
        }
        rowsBox.removeAllViews();
        focusableRows.clear();
        if (filter.isEmpty()) {
            rowsBox.addView(buildAccountCard());
        }
        String currentSection = null;
        LinearLayout card = null;
        for (final Spec spec : specs()) {
            if (!filter.isEmpty()
                    && !spec.label.toLowerCase().contains(filter)
                    && !spec.section.toLowerCase().contains(filter)
                    && !spec.subtitle.toLowerCase().contains(filter)) {
                continue;
            }
            if (!spec.section.equals(currentSection)) {
                currentSection = spec.section;
                TextView header = Ui.text(this, currentSection, 13,
                        Ui.accent(this), true);
                header.setAllCaps(true);
                header.setLetterSpacing(0.08f);
                LinearLayout.LayoutParams headerParams = wrap();
                headerParams.setMargins(Ui.dp(this, 6), Ui.dp(this, 20), 0,
                        Ui.dp(this, 8));
                rowsBox.addView(header, headerParams);
                card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.rounded(this, cardColor(), 18));
                card.setPadding(Ui.dp(this, 6), Ui.dp(this, 6),
                        Ui.dp(this, 6), Ui.dp(this, 6));
                rowsBox.addView(card, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            } else if (card != null && card.getChildCount() > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(lightTheme()
                        ? 0xFFE3E3E3 : Ui.BORDER);
                LinearLayout.LayoutParams dividerParams =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 1);
                dividerParams.setMargins(Ui.dp(this, 58), 0,
                        Ui.dp(this, 12), 0);
                card.addView(divider, dividerParams);
            }
            if (card != null) {
                card.addView(buildRow(spec));
            }
        }
        if (focusableRows.isEmpty()
                || (filter.isEmpty() && focusableRows.size() == 1)) {
            if (!filter.isEmpty()) {
                TextView empty = Ui.text(this,
                        "No settings match your search.", 15,
                        secondaryColor(), false);
                LinearLayout.LayoutParams params = wrap();
                params.setMargins(Ui.dp(this, 6), Ui.dp(this, 24), 0, 0);
                rowsBox.addView(empty, params);
            }
        } else if (focusIndex >= 0) {
            focusableRows.get(Math.min(focusIndex, focusableRows.size() - 1))
                    .requestFocus();
        }
    }

    /** Account header card: avatar, name, handle; tap for account page. */
    private View buildAccountCard() {
        final Auth auth = Auth.get(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setFocusable(true);
        card.setClickable(true);
        int pad = Ui.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        AvatarView avatar = new AvatarView(this);
        avatar.setFocusable(false);
        avatar.setClickable(false);
        String name = auth.signedIn() ? auth.accountName() : null;
        avatar.setInitial(name == null || name.isEmpty() ? "G" : name);
        int avatarSize = Ui.dp(this, 52);
        card.addView(avatar, new LinearLayout.LayoutParams(
                avatarSize, avatarSize));
        if (auth.signedIn() && auth.avatarUrl() != null
                && !auth.avatarUrl().isEmpty()) {
            ThumbLoader.get(this).load(avatar, auth.avatarUrl(),
                    Math.min(Ui.dp(this, 156),
                            Settings.thumbnailMaxWidth(this)));
        }
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams namesParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        namesParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
        names.addView(Ui.text(this, auth.signedIn()
                        ? (name == null || name.isEmpty() ? "Signed in" : name)
                        : "Guest",
                18, textColor(), true));
        String handle = auth.accountHandle();
        String byline = auth.accountByline();
        String second = auth.signedIn()
                ? (handle != null && !handle.isEmpty() ? handle : byline)
                : "Sign in for your subscriptions and history";
        if (second != null && !second.isEmpty()) {
            names.addView(Ui.text(this, second, 13, secondaryColor(), false));
        }
        card.addView(names, namesParams);
        TextView chevron = Ui.text(this, "›", 22, secondaryColor(), false);
        card.addView(chevron);
        final int index = focusableRows.size();
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lastFocusIndex = index;
                if (auth.signedIn()) {
                    startActivity(ExtrasActivity.intent(
                            SettingsActivity.this,
                            ExtrasActivity.MODE_ACCOUNT));
                } else {
                    showSignInDialog();
                }
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, 14), 0, 0);
        card.setLayoutParams(params);
        card.setBackground(cardBackground());
        focusableRows.add(card);
        return card;
    }

    private android.graphics.drawable.StateListDrawable cardBackground() {
        GradientDrawable focused = Ui.rounded(this, cardColor(), 18);
        focused.setStroke(Ui.dp(this, 3), Ui.accent(this));
        GradientDrawable normal = Ui.rounded(this, cardColor(), 18);
        android.graphics.drawable.StateListDrawable states =
                new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private View buildRow(final Spec spec) {
        final int index = focusableRows.size();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.railBackground(this, false));
        row.setFocusable(true);
        row.setClickable(true);
        row.setPadding(Ui.dp(this, 10), Ui.dp(this, 10),
                Ui.dp(this, 12), Ui.dp(this, 10));
        row.setMinimumHeight(Ui.dp(this, 56));

        TextView iconDisc = new TextView(this);
        iconDisc.setGravity(Gravity.CENTER);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        int accent = Ui.accent(this);
        disc.setColor((accent & 0x00FFFFFF) | 0x26000000);
        iconDisc.setBackground(disc);
        iconDisc.setCompoundDrawablesWithIntrinsicBounds(
                Ui.glyphDrawable(this, spec.icon, accent, 20), null, null, null);
        int discSize = Ui.dp(this, 38);
        row.addView(iconDisc, new LinearLayout.LayoutParams(discSize, discSize));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        TextView label = Ui.text(this, spec.label, tv ? 17 : 16,
                textColor(), false);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(label);
        String supporting = spec.subtitle;
        if (spec.toggle == null && spec.value != null
                && !spec.value.isEmpty()
                && !supporting.contains(spec.value)) {
            supporting = supporting.isEmpty() ? spec.value
                    : supporting + " · " + spec.value;
        }
        if (!supporting.isEmpty()) {
            TextView sub = Ui.text(this, supporting, 13,
                    secondaryColor(), false);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(sub);
        }
        row.addView(texts, textsParams);

        if (spec.toggle != null) {
            row.addView(switchPill(spec.toggle));
        } else if (spec.value != null && !spec.value.isEmpty()) {
            TextView value = Ui.text(this, spec.value, 14,
                    secondaryColor(), false);
            value.setMaxLines(1);
            value.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(value);
            TextView chevron = Ui.text(this, " ›", 18, secondaryColor(), false);
            row.addView(chevron);
        } else {
            TextView chevron = Ui.text(this, "›", 20, secondaryColor(), false);
            row.addView(chevron);
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lastFocusIndex = index;
                spec.action.run();
                // Only instant rows rebuild here; dialog rows rebuild
                // on choice and navigation rows on resume, so focus
                // is never stolen from a dialog that just opened.
                if (spec.instant) {
                    rebuild(index);
                }
            }
        });
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        focusableRows.add(row);
        return row;
    }

    /** Hand-drawn switch: accent track + white thumb when on. */
    private View switchPill(boolean on) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setGravity(on ? Gravity.END : Gravity.START);
        track.setPadding(Ui.dp(this, 3), Ui.dp(this, 3),
                Ui.dp(this, 3), Ui.dp(this, 3));
        GradientDrawable bg = Ui.rounded(this, on ? Ui.accent(this)
                : (lightTheme() ? 0xFFC9C9C9 : Ui.SURFACE_LIGHT), 999);
        track.setBackground(bg);
        View thumb = new View(this);
        GradientDrawable thumbBg = new GradientDrawable();
        thumbBg.setShape(GradientDrawable.OVAL);
        thumbBg.setColor(Color.WHITE);
        thumb.setBackground(thumbBg);
        int thumbSize = Ui.dp(this, 20);
        track.addView(thumb, new LinearLayout.LayoutParams(
                thumbSize, thumbSize));
        track.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, 48), Ui.dp(this, 26)));
        track.setContentDescription(on ? "On" : "Off");
        return track;
    }

    // ------------------------------------------------------------------ specs

    private Spec spec(String section, String label, String subtitle,
                      String value, int icon, RowAction action) {
        return new Spec(section, label, subtitle, value, icon, null, action);
    }

    private Spec toggle(String section, String label, String subtitle,
                        boolean on, int icon, RowAction action) {
        return new Spec(section, label, subtitle, on ? "On" : "Off", icon,
                on, action);
    }

    private Spec specInstant(String section, String label, String subtitle,
                             int icon, RowAction action) {
        Spec spec = new Spec(section, label, subtitle, "", icon, null, action);
        spec.instant = true;
        return spec;
    }

    private RowAction openExtras(final String mode) {
        return new RowAction() {
            @Override
            public void run() {
                startActivity(ExtrasActivity.intent(
                        SettingsActivity.this, mode));
            }
        };
    }

    private List<Spec> specs() {
        List<Spec> specs = new ArrayList<Spec>();
        final Activity activity = this;

        specs.add(spec("Playback", "Default quality",
                "Quality new videos start at",
                Settings.qualityLabel(Settings.defaultQualityHeight(this)),
                IconButton.QUALITY, new RowAction() {
                    @Override
                    public void run() {
                        String[] labels = new String[Settings.QUALITY_HEIGHTS.length];
                        int selected = 0;
                        for (int i = 0; i < labels.length; i++) {
                            labels[i] = Settings.qualityLabel(
                                    Settings.QUALITY_HEIGHTS[i]);
                            if (Settings.QUALITY_HEIGHTS[i]
                                    == Settings.defaultQualityHeight(activity)) {
                                selected = i;
                            }
                        }
                        showChoice("Default quality", labels, selected,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setDefaultQualityHeight(activity,
                                                Settings.QUALITY_HEIGHTS[index]);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        specs.add(spec("Playback", "Playback speed",
                "Speed new videos start at",
                Settings.speedLabel(Settings.playbackSpeed(this)),
                IconButton.SPEED, new RowAction() {
                    @Override
                    public void run() {
                        final float[] presets =
                                Settings.speedPresets(activity);
                        String[] labels = new String[presets.length];
                        int selected = 0;
                        for (int i = 0; i < labels.length; i++) {
                            labels[i] = Settings.speedLabel(presets[i]);
                            if (presets[i]
                                    == Settings.playbackSpeed(activity)) {
                                selected = i;
                            }
                        }
                        showChoice("Playback speed", labels, selected,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setPlaybackSpeed(activity,
                                                presets[index]);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        specs.add(spec("Playback", "Speed presets",
                Settings.customSpeedsEnabled(this)
                        ? "Your own speed list for every picker"
                        : "Built-in speed list; tap to use your own",
                Settings.speedPresetsLabel(this),
                IconButton.SPEED, new RowAction() {
                    @Override
                    public void run() {
                        showSpeedPresets();
                    }
                }));

        specs.add(toggle("Playback", "Autoplay next video",
                "Play the next Up Next video when one ends",
                Settings.autoplayNext(this), IconButton.UP_NEXT,
                new RowAction() {
                    @Override
                    public void run() {
                        Settings.setAutoplayNext(activity,
                                !Settings.autoplayNext(activity));
                    }
                }));

        if (!tv) {
            specs.add(toggle("Playback", "Background play",
                    "Keep audio playing outside the app",
                    Settings.backgroundPlay(this), IconButton.PLAY,
                    new RowAction() {
                        @Override
                        public void run() {
                            Settings.setBackgroundPlay(activity,
                                    !Settings.backgroundPlay(activity));
                        }
                    }));
            specs.add(toggle("Playback", "Picture-in-picture on Home",
                    "Shrink to a floating window on Home",
                    Settings.pipAutoEnter(this), IconButton.PIP,
                    new RowAction() {
                        @Override
                        public void run() {
                            Settings.setPipAutoEnter(activity,
                                    !Settings.pipAutoEnter(activity));
                        }
                    }));
        }

        specs.add(spec("Playback", "Buffer ahead",
                "How far ahead the player buffers",
                Settings.bufferSeconds(this) + " seconds",
                IconButton.HISTORY, new RowAction() {
                    @Override
                    public void run() {
                        String[] labels =
                                new String[Settings.BUFFER_SECONDS.length];
                        int selected = 0;
                        for (int i = 0; i < labels.length; i++) {
                            labels[i] = Settings.BUFFER_SECONDS[i] + " seconds";
                            if (Settings.BUFFER_SECONDS[i]
                                    == Settings.bufferSeconds(activity)) {
                                selected = i;
                            }
                        }
                        showChoice("Buffer ahead", labels, selected,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setBufferSeconds(activity,
                                                Settings.BUFFER_SECONDS[index]);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        specs.add(spec("Subtitles", "Subtitle language",
                "Preferred captions when a video has them",
                Settings.subtitleName(Settings.subtitleLanguage(this)),
                IconButton.SUBTITLES, new RowAction() {
                    @Override
                    public void run() {
                        String current = Settings.subtitleLanguage(activity);
                        int selected = 0;
                        for (int i = 0; i < Settings.SUBTITLE_CODES.length; i++) {
                            if (Settings.SUBTITLE_CODES[i].equals(
                                    current == null ? "" : current)) {
                                selected = i;
                            }
                        }
                        showChoice("Subtitle language", Settings.SUBTITLE_NAMES,
                                selected, new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setSubtitleLanguage(activity,
                                                Settings.SUBTITLE_CODES[index]);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        specs.add(toggle("Enhancements", "SponsorBlock",
                "Skip sponsor and self-promo segments",
                Settings.sponsorBlockEnabled(this), IconButton.FILTER,
                new RowAction() {
                    @Override
                    public void run() {
                        Settings.setSponsorBlockEnabled(activity,
                                !Settings.sponsorBlockEnabled(activity));
                    }
                }));
        specs.add(toggle("Enhancements", "DeArrow titles and thumbnails",
                "Community titles instead of clickbait",
                Settings.deArrowEnabled(this), IconButton.DESCRIPTION,
                new RowAction() {
                    @Override
                    public void run() {
                        Settings.setDeArrowEnabled(activity,
                                !Settings.deArrowEnabled(activity));
                    }
                }));
        specs.add(toggle("Enhancements", "Return YouTube Dislike",
                "Show dislike counts again",
                Settings.rydEnabled(this), IconButton.DISLIKE,
                new RowAction() {
                    @Override
                    public void run() {
                        Settings.setRydEnabled(activity,
                                !Settings.rydEnabled(activity));
                    }
                }));
        specs.add(toggle("Enhancements", "AI filter",
                "Hide videos labelled Made with AI",
                DiscoveryApi.aiFilterEnabled(this), IconButton.FILTER,
                new RowAction() {
                    @Override
                    public void run() {
                        DiscoveryApi.setAiFilterEnabled(activity,
                                !DiscoveryApi.aiFilterEnabled(activity));
                    }
                }));
        specs.add(spec("Enhancements", "Feed interests",
                "Topics that seed your guest home feed",
                interestsLabel(), IconButton.EXPLORE,
                openExtras(ExtrasActivity.MODE_ONBOARDING)));

        specs.add(spec("Downloads", "Download folder",
                "Where downloaded videos are saved",
                Settings.downloadFolderName(this), IconButton.DOWNLOAD,
                new RowAction() {
                    @Override
                    public void run() {
                        if (tv) {
                            // Many TVs have no folder picker; offer
                            // the default folder directly instead of
                            // a dead toast.
                            showChoice("Download folder",
                                    new String[]{
                                            "Downloads/YouGlideTubeLite",
                                            "Choose with file picker"},
                                    Settings.hasCustomDownloadFolder(
                                            activity) ? 1 : 0,
                                    new ChoiceListener() {
                                        @Override
                                        public void onChosen(int index) {
                                            if (index == 0) {
                                                Settings.resetDownloadFolder(
                                                        activity);
                                                toast("Downloads go to "
                                                        + "Downloads/"
                                                        + "YouGlideTubeLite.");
                                                rebuild(lastFocusIndex);
                                            } else {
                                                pickDownloadFolder();
                                            }
                                        }
                                    });
                            return;
                        }
                        pickDownloadFolder();
                    }
                }));
        if (Settings.hasCustomDownloadFolder(this)) {
            specs.add(specInstant("Downloads", "Reset download folder",
                    "Back to Downloads/YouGlideTubeLite",
                    IconButton.FOLDER, new RowAction() {
                        @Override
                        public void run() {
                            Settings.resetDownloadFolder(activity);
                            toast("Download folder reset.");
                        }
                    }));
        }

        specs.add(spec("Appearance", "Themes and backgrounds",
                tv ? "Preset looks and accent colour"
                        : "Preset looks and animated backgrounds",
                Settings.customThemeEnabled(this) ? "Custom"
                        : SystemExtras.THEME_NAMES[
                                SystemExtras.themeIndex(this)],
                IconButton.RESIZE, openExtras(ExtrasActivity.MODE_THEMES)));
        specs.add(spec("Appearance", "Theme accent",
                "Colour for focus and highlights",
                Settings.accentName(Ui.accent(this)),
                IconButton.RESIZE, new RowAction() {
                    @Override
                    public void run() {
                        int selected = 0;
                        for (int i = 0; i < Settings.ACCENT_COLORS.length; i++) {
                            if (Settings.ACCENT_COLORS[i] == Ui.accent(activity)) {
                                selected = i;
                            }
                        }
                        showChoice("Theme accent", Settings.ACCENT_NAMES, selected,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setAccentColor(activity,
                                                Settings.ACCENT_COLORS[index]);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));
        specs.add(spec("Appearance", "Custom theme",
                "Your own accent, background and surface colours",
                Settings.customThemeEnabled(this) ? "On" : "Off",
                IconButton.RESIZE, new RowAction() {
                    @Override
                    public void run() {
                        showCustomThemeEditor();
                    }
                }));
        specs.add(spec("Appearance", "Font",
                "System font used across the app",
                Settings.FONT_NAMES[Settings.fontIndex(this)],
                IconButton.DESCRIPTION, new RowAction() {
                    @Override
                    public void run() {
                        showChoice("Font", Settings.FONT_NAMES,
                                Settings.fontIndex(activity),
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setFontIndex(activity,
                                                index);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));
        specs.add(spec("Appearance", "Navigation order",
                "Order of the bottom navigation",
                Settings.navOrderLabel(this),
                IconButton.MORE, new RowAction() {
                    @Override
                    public void run() {
                        showNavOrderEditor();
                    }
                }));
        if (!tv) {
            specs.add(toggle("Appearance", "Battery saver",
                    "Pauses animations and new-video checks, smaller thumbnails",
                    Settings.batterySaver(this), IconButton.SLEEP,
                    new RowAction() {
                        @Override
                        public void run() {
                            Settings.setBatterySaver(activity,
                                    !Settings.batterySaver(activity));
                        }
                    }));
        }
        specs.add(spec("Appearance", "Wellbeing",
                "Watch time, daily limit and bedtime reminder",
                "", IconButton.HISTORY,
                openExtras(ExtrasActivity.MODE_WELLBEING)));

        specs.add(spec("Language and region", "Feed language",
                "Language for feeds, search and titles",
                Settings.languageName(Settings.appLanguage(this)),
                IconButton.EXPLORE, new RowAction() {
                    @Override
                    public void run() {
                        int selected = indexOf(Settings.LANGUAGE_CODES,
                                Settings.appLanguage(activity));
                        showChoice("Feed language", Settings.LANGUAGE_NAMES,
                                selected, new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setAppLanguage(activity,
                                                Settings.LANGUAGE_CODES[index]);
                                        resetVisitors();
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));
        specs.add(spec("Language and region", "Content country",
                "Country for trending and local content",
                Settings.countryName(Settings.contentCountry(this)),
                IconButton.EXPLORE, new RowAction() {
                    @Override
                    public void run() {
                        int selected = indexOf(Settings.COUNTRY_CODES,
                                Settings.contentCountry(activity));
                        showChoice("Content country", Settings.COUNTRY_NAMES,
                                selected, new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setContentCountry(activity,
                                                Settings.COUNTRY_CODES[index]);
                                        resetVisitors();
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        specs.add(toggle("Network", "Use proxy",
                "App requests and downloads via proxy; playback streams stay direct",
                Settings.proxyEnabled(this), IconButton.EXPLORE,
                new RowAction() {
                    @Override
                    public void run() {
                        boolean on = !Settings.proxyEnabled(activity);
                        Settings.setProxyEnabled(activity, on);
                        if (on && !Settings.proxyConfigured(activity)) {
                            toast("Set the proxy host and port below.");
                        }
                    }
                }));
        specs.add(spec("Network", "Proxy type",
                "Protocol the proxy server speaks",
                Settings.PROXY_TYPE_NAMES[Settings.proxyType(this)],
                IconButton.EXPLORE, new RowAction() {
                    @Override
                    public void run() {
                        showChoice("Proxy type",
                                Settings.PROXY_TYPE_NAMES,
                                Settings.proxyType(activity),
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        Settings.setProxyType(activity,
                                                index);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));
        specs.add(spec("Network", "Proxy host",
                "Proxy server address",
                Settings.proxyHost(this).isEmpty()
                        ? "Not set" : Settings.proxyHost(this),
                IconButton.EXPLORE, new RowAction() {
                    @Override
                    public void run() {
                        showTextInput("Proxy host",
                                Settings.proxyHost(activity),
                                "e.g. 127.0.0.1", false,
                                new TextListener() {
                                    @Override
                                    public void onText(String text) {
                                        Settings.setProxyHost(activity,
                                                text);
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));
        specs.add(spec("Network", "Proxy port",
                "Proxy server port",
                Settings.proxyPort(this) == 0 ? "Not set"
                        : String.valueOf(Settings.proxyPort(this)),
                IconButton.EXPLORE, new RowAction() {
                    @Override
                    public void run() {
                        int port = Settings.proxyPort(activity);
                        showTextInput("Proxy port",
                                port == 0 ? "" : String.valueOf(port),
                                "e.g. 8080", true,
                                new TextListener() {
                                    @Override
                                    public void onText(String text) {
                                        try {
                                            int value = Integer.parseInt(
                                                    text.trim());
                                            if (value < 1 || value > 65535) {
                                                throw new NumberFormatException();
                                            }
                                            Settings.setProxyPort(activity,
                                                    value);
                                        } catch (NumberFormatException e) {
                                            toast("Port must be 1-65535.");
                                        }
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        specs.add(spec("Notifications", "Check for new videos",
                Settings.batterySaver(this)
                        ? "Paused while battery saver is on"
                        : "How often Lite checks your subscriptions",
                Settings.notificationsLabel(
                        Settings.notificationsIntervalHours(this)),
                IconButton.BELL, new RowAction() {
                    @Override
                    public void run() {
                        String[] labels = new String[
                                Settings.NOTIFICATION_INTERVAL_HOURS.length];
                        int selected = 0;
                        for (int i = 0; i < labels.length; i++) {
                            labels[i] = Settings.notificationsLabel(
                                    Settings.NOTIFICATION_INTERVAL_HOURS[i]);
                            if (Settings.NOTIFICATION_INTERVAL_HOURS[i]
                                    == Settings.notificationsIntervalHours(activity)) {
                                selected = i;
                            }
                        }
                        showChoice("Check for new videos", labels, selected,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        int hours = Settings
                                                .NOTIFICATION_INTERVAL_HOURS[index];
                                        Settings.setNotificationsIntervalHours(
                                                activity, hours);
                                        if (hours > 0) {
                                            requestNotificationPermission();
                                        }
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));

        final Auth auth = Auth.get(this);
        if (auth.signedIn()) {
            specs.add(spec("Account", "Switch account",
                    "Accounts saved on this device",
                    auth.accountHandle() == null ? "" : auth.accountHandle(),
                    IconButton.ACCOUNT,
                    openExtras(ExtrasActivity.MODE_ACCOUNT)));
            specs.add(spec("Account", "Sign out",
                    "Browse as guest; the account stays saved",
                    "", IconButton.ACCOUNT, new RowAction() {
                        @Override
                        public void run() {
                            showChoice("Sign out?",
                                    new String[]{"Sign out", "Cancel"}, 1,
                                    new ChoiceListener() {
                                        @Override
                                        public void onChosen(int index) {
                                            if (index == 0) {
                                                auth.signOut();
                                                toast("Signed out.");
                                            }
                                            rebuild(lastFocusIndex);
                                        }
                                    });
                        }
                    }));
        } else {
            specs.add(spec("Account", "Sign in",
                    "TV code or web sign-in; guest keeps working",
                    "Guest", IconButton.ACCOUNT, new RowAction() {
                        @Override
                        public void run() {
                            showSignInDialog();
                        }
                    }));
        }
        specs.add(toggle("Account", "Pause watch history",
                "Watches are not saved or sent to your account",
                AccountExtras.historyPaused(this), IconButton.PAUSE,
                new RowAction() {
                    @Override
                    public void run() {
                        AccountExtras.setHistoryPaused(activity,
                                !AccountExtras.historyPaused(activity));
                    }
                }));
        specs.add(spec("Account", "Profiles",
                "Separate settings and looks, optional PIN",
                "", IconButton.ACCOUNT,
                openExtras(ExtrasActivity.MODE_PROFILES)));
        specs.add(spec("Account", "Backup and sync",
                "Export or import settings and history",
                "", IconButton.SAVE,
                openExtras(ExtrasActivity.MODE_BACKUP)));

        specs.add(spec("Storage", "Clear watch history",
                "Also clears taste and search history",
                LibraryStore.history(this).size() + " videos",
                IconButton.HISTORY, new RowAction() {
                    @Override
                    public void run() {
                        showChoice("Clear watch history?",
                                new String[]{"Clear history", "Cancel"}, 1,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        if (index == 0) {
                                            LibraryStore.clearHistory(activity);
                                            DiscoveryApi.clearTaste(activity);
                                            SearchApi.clearQueryHistory(activity);
                                            toast("History cleared.");
                                        }
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                }));
        specs.add(spec("Storage", "Clear cache",
                "Thumbnails and temporary files",
                cacheLabel, IconButton.FOLDER, new RowAction() {
                    @Override
                    public void run() {
                        clearCache();
                    }
                }));

        specs.add(spec("About", "Check for updates",
                "New Lite versions from GitHub releases",
                "Version " + versionName(), IconButton.DOWNLOAD,
                openExtras(ExtrasActivity.MODE_UPDATE)));
        specs.add(spec("About", "About YouGlideTube Lite",
                "A lightweight YouTube client by shivytyahoo",
                "Version " + versionName(), IconButton.INFO,
                new RowAction() {
                    @Override
                    public void run() {
                        showAbout();
                    }
                }));
        specs.add(spec("About", "Diagnostics",
                "Logs for bug reports; save or share",
                "", IconButton.DESCRIPTION, new RowAction() {
                    @Override
                    public void run() {
                        showDiagnostics();
                    }
                }));
        return specs;
    }

    private String interestsLabel() {
        List<String> interests = SystemExtras.interests(this);
        if (interests.isEmpty()) {
            return "None picked";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < interests.size() && i < 3; i++) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(interests.get(i));
        }
        if (interests.size() > 3) {
            sb.append(" +").append(interests.size() - 3);
        }
        return sb.toString();
    }

    /** Feed language/country changed: every visitor identity resets. */
    private void resetVisitors() {
        InnerTube.resetVisitor();
        DiscoveryApi.resetVisitor();
        SearchApi.resetVisitor();
        ShortsApi.resetVisitor();
        EngagementApi.resetVisitor();
        AccountExtras.resetVisitor();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{"android.permission.POST_NOTIFICATIONS"},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private static int indexOf(String[] values, String wanted) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(wanted)) {
                return i;
            }
        }
        return 0;
    }

    // ------------------------------------------------------------- sign-in

    /** Guest sign-in entries, same two routes as Home. */
    private void showSignInDialog() {
        showChoice("Sign in",
                new String[]{"TV code sign-in", "Web sign-in", "Cancel"}, 0,
                new ChoiceListener() {
                    @Override
                    public void onChosen(int index) {
                        if (index == 0) {
                            showTvCodeDialog();
                        } else if (index == 1) {
                            startActivityForResult(new Intent(
                                    SettingsActivity.this,
                                    WebLoginActivity.class),
                                    REQUEST_WEB_LOGIN);
                        }
                        rebuild(lastFocusIndex);
                    }
                });
    }

    private void showTvCodeDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 28);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "TV code sign-in", 20, Ui.TEXT, true));
        TextView instruction = Ui.text(this,
                "On your phone or computer, open the address below "
                        + "and enter this code:", 15,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams instructionParams = wrap();
        instructionParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        box.addView(instruction, instructionParams);
        final TextView urlView = Ui.text(this, "www.google.com/device",
                18, Ui.TEXT, true);
        box.addView(urlView);
        final TextView codeView = Ui.text(this, "....", tv ? 44 : 34,
                Ui.TEXT, true);
        codeView.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams codeParams = wrap();
        codeParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        box.addView(codeView, codeParams);
        final TextView statusView = Ui.text(this, "Getting your code...",
                14, Ui.TEXT_SECONDARY, false);
        box.addView(statusView);
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(0, Ui.dp(this, 18), 0, 0);
        box.addView(cancel, cancelParams);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        dialog.setCancelable(false);
        final boolean[] cancelled = new boolean[]{false};
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelled[0] = true;
                Ui.safeDismiss(dialog);
                rebuild(lastFocusIndex);
            }
        });
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        cancel.requestFocus();
        final Auth auth = Auth.get(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Auth.DeviceCode code = Auth.requestDeviceCode();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            urlView.setText(code.verificationUrl
                                    .replace("https://", ""));
                            codeView.setText(code.userCode);
                            statusView.setText("Waiting for approval...");
                        }
                    });
                    long deadline = System.currentTimeMillis()
                            + code.expiresInSeconds * 1000L;
                    int intervalSeconds = Math.max(2, code.intervalSeconds);
                    while (!cancelled[0]
                            && System.currentTimeMillis() < deadline) {
                        Thread.sleep(intervalSeconds * 1000L);
                        if (cancelled[0]) {
                            return;
                        }
                        final int state;
                        try {
                            state = auth.pollDeviceCodeState(code.deviceCode);
                        } catch (java.io.IOException transientError) {
                            continue; // dropped connection: keep polling
                        }
                        if (state == Auth.POLL_SLOW_DOWN) {
                            intervalSeconds += 5;
                            continue;
                        }
                        if (state == Auth.POLL_SUCCESS) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Ui.safeDismiss(dialog);
                                    toast("Signed in.");
                                    fetchIdentityAndRebuild();
                                }
                            });
                            return;
                        }
                    }
                    if (!cancelled[0]) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                statusView.setText(
                                        "Code expired. Close and try again.");
                            }
                        });
                    }
                } catch (final Exception e) {
                    if (!cancelled[0]) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                statusView.setText(
                                        "Sign-in failed: " + e.getMessage());
                            }
                        });
                    }
                }
            }
        }, "lite-settings-tv-code").start();
    }

    private void fetchIdentityAndRebuild() {
        InnerTube.setAuth(Auth.get(this));
        InnerTube.fetchIdentity(new InnerTube.Callback<String>() {
            @Override
            public void onResult(String name) {
                rebuild(lastFocusIndex);
            }

            @Override
            public void onError(String message) {
                rebuild(lastFocusIndex);
            }
        });
        rebuild(lastFocusIndex);
    }

    // ---------------------------------------------------------------- dialogs

    /** Focusable choice list; the current value takes D-pad focus. */
    private void showChoice(String title, final String[] labels, int selected,
                            final ChoiceListener listener) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 18, Ui.TEXT, true));
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(options);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                Ui.dp(this, tv ? 520 : 300), ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollParams.setMargins(0, Ui.dp(this, 12), 0, 0);
        box.addView(scroll, scrollParams);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        Button selectedButton = null;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button button = Ui.button(this,
                    (i == selected ? "● " : "○ ") + labels[i]);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            if (i == selected) {
                button.setBackground(Ui.railBackground(this, true));
                selectedButton = button;
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, Ui.dp(this, i == 0 ? 0 : 6), 0, 0);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    listener.onChosen(index);
                }
            });
            options.addView(button, params);
        }
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        if (selectedButton != null) {
            selectedButton.requestFocus();
        }
    }

    private void showAbout() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 28);
        box.setPadding(pad, pad, pad, pad);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        int iconSize = Ui.dp(this, 88);
        box.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
        TextView name = Ui.text(this, "YouGlideTube Lite", 22, Ui.TEXT, true);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameParams = centredText();
        nameParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        box.addView(name, nameParams);
        TextView version = Ui.text(this, "Version " + versionName(), 14,
                Ui.TEXT_SECONDARY, false);
        version.setGravity(Gravity.CENTER);
        box.addView(version, centredText());
        TextView description = Ui.text(this,
                "A lightweight YouTube client for Android and Android TV.",
                15, Ui.TEXT_SECONDARY, false);
        description.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams descParams = centredText();
        descParams.setMargins(0, Ui.dp(this, 14), 0, 0);
        box.addView(description, descParams);
        TextView developer = Ui.text(this, "Developed by shivytyahoo",
                16, Ui.TEXT, true);
        developer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams devParams = centredText();
        devParams.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 14));
        box.addView(developer, devParams);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        Button github = Ui.button(this, "GitHub: github.com/shivytyahoo");
        github.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl("https://github.com/shivytyahoo");
            }
        });
        box.addView(github);
        Button project = Ui.button(this, "YouGlideTube Lite on GitHub");
        LinearLayout.LayoutParams projectParams = wrap();
        projectParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        project.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl("https://github.com/shivytyahoo/YouGlideTube-Lite");
            }
        });
        box.addView(project, projectParams);
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(0, Ui.dp(this, 10), 0, 0);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        box.addView(close, closeParams);
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        github.requestFocus();
    }

    private void showDiagnostics() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Diagnostics", 20, Ui.TEXT, true));
        final String[] report = new String[]{Diagnostics.report(this)};
        final TextView logView = Ui.text(this, report[0], 12,
                Ui.TEXT_SECONDARY, false);
        logView.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFocusable(true);
        scroll.addView(logView);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                Ui.dp(this, Math.min(tv ? 640 : 320,
                        Math.max(240, getResources()
                                .getConfiguration().screenWidthDp - 96))),
                Ui.dp(this, Math.max(120, Math.min(320,
                        getResources().getConfiguration()
                                .screenHeightDp - 220))));
        scrollParams.setMargins(0, Ui.dp(this, 12), 0, Ui.dp(this, 16));
        box.addView(scroll, scrollParams);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button copy = Ui.buttonWithIcon(this, "Copy", IconButton.DESCRIPTION);
        buttons.addView(copy);
        Button save = Ui.buttonWithIcon(this, "Save", IconButton.DOWNLOAD);
        LinearLayout.LayoutParams saveParams = wrap();
        saveParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(save, saveParams);
        Button share = Ui.buttonWithIcon(this, "Share", IconButton.SHARE);
        LinearLayout.LayoutParams shareParams = wrap();
        shareParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(share, shareParams);
        Button clear = Ui.buttonWithIcon(this, "Clear", IconButton.CLOSE);
        LinearLayout.LayoutParams clearParams = wrap();
        clearParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(clear, clearParams);
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = wrap();
        closeParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        buttons.addView(close, closeParams);
        box.addView(buttons);
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData
                            .newPlainText("YouGlideTube Lite diagnostics",
                                    report[0]));
                    toast("Diagnostics copied.");
                } else {
                    toast("Copy is not available on this device.");
                }
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pendingDiagnostics = Diagnostics.report(
                        SettingsActivity.this);
                if (tv) {
                    // One tap straight to Downloads: many TVs have
                    // no document picker, and cancelling it saved
                    // nothing.
                    saveDiagnosticsToDownloads();
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TITLE,
                        Diagnostics.reportFileName());
                try {
                    startActivityForResult(intent,
                            REQUEST_DIAGNOSTICS_SAVE);
                } catch (Exception e) {
                    saveDiagnosticsToDownloads();
                }
            }
        });
        share.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = Diagnostics.shareIntent(
                        SettingsActivity.this,
                        Diagnostics.report(SettingsActivity.this));
                if (intent != null) {
                    try {
                        startActivity(intent);
                        return;
                    } catch (Exception ignored) {
                    }
                }
                toast("Could not share diagnostics.");
            }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Diagnostics.clear();
                report[0] = Diagnostics.report(SettingsActivity.this);
                logView.setText(report[0]);
                toast("Diagnostics cleared.");
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
            }
        });
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        if (tv) {
            save.requestFocus();
        } else {
            copy.requestFocus();
        }
    }


    // ------------------------------------------- parity settings dialogs

    private interface TextListener {
        void onText(String text);
    }

    /** Wi-Fi / mobile quality row; -1 inherits the plain default. */
    private Spec networkQualitySpec(final String label, final boolean wifi) {
        final Activity activity = this;
        int current = wifi ? Settings.wifiQualityHeight(this)
                : Settings.mobileQualityHeight(this);
        String network = Settings.onWifiOrEthernet(this)
                ? "Wi-Fi now" : "Mobile data now";
        return spec("Playback", label,
                "Starting quality on " + (wifi ? "Wi-Fi" : "mobile data")
                        + " (" + network + ", "
                        + Settings.qualityLabel(
                                Settings.effectiveQualityHeight(this))
                        + " in force)",
                Settings.networkQualityLabel(current),
                IconButton.QUALITY, new RowAction() {
                    @Override
                    public void run() {
                        int[] values =
                                new int[Settings.QUALITY_HEIGHTS.length + 1];
                        String[] labels = new String[values.length];
                        values[0] = -1;
                        labels[0] = "Same as default";
                        int selected = 0;
                        int stored = wifi
                                ? Settings.wifiQualityHeight(activity)
                                : Settings.mobileQualityHeight(activity);
                        for (int i = 0; i < Settings.QUALITY_HEIGHTS.length;
                             i++) {
                            values[i + 1] = Settings.QUALITY_HEIGHTS[i];
                            labels[i + 1] = Settings.qualityLabel(
                                    Settings.QUALITY_HEIGHTS[i]);
                            if (values[i + 1] == stored) {
                                selected = i + 1;
                            }
                        }
                        final int[] chosen = values;
                        showChoice(label, labels, selected,
                                new ChoiceListener() {
                                    @Override
                                    public void onChosen(int index) {
                                        if (wifi) {
                                            Settings.setWifiQualityHeight(
                                                    activity, chosen[index]);
                                        } else {
                                            Settings.setMobileQualityHeight(
                                                    activity, chosen[index]);
                                        }
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                });
    }

    /** One-line text entry; Save and Cancel are D-pad reachable. */
    private void showTextInput(String title, String initial, String hint,
                               boolean numeric,
                               final TextListener listener) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, title, 18, Ui.TEXT, true));
        final EditText field = new EditText(this);
        field.setText(initial == null ? "" : initial);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setTextColor(Ui.TEXT);
        field.setHintTextColor(Ui.TEXT_SECONDARY);
        field.setBackground(Ui.focusableBackground(this, Ui.surface(this), 14));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 12),
                Ui.dp(this, 14), Ui.dp(this, 12));
        if (numeric) {
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
        }
        field.setSelection(field.getText().length());
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        box.addView(field, fieldParams);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        Button save = Ui.button(this, "Save");
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                listener.onText(field.getText().toString().trim());
            }
        });
        buttons.addView(save);
        Button cancel = Ui.button(this, "Cancel");
        LinearLayout.LayoutParams cancelParams = wrap();
        cancelParams.setMargins(Ui.dp(this, 8), 0, 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                rebuild(lastFocusIndex);
            }
        });
        buttons.addView(cancel, cancelParams);
        box.addView(buttons);
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        field.requestFocus();
    }

    private void showSpeedPresets() {
        final Activity activity = this;
        boolean on = Settings.customSpeedsEnabled(this);
        showChoice("Speed presets",
                new String[]{
                        "Use my preset list: " + (on ? "On" : "Off"),
                        "Edit preset list",
                }, 0, new ChoiceListener() {
                    @Override
                    public void onChosen(int index) {
                        if (index == 0) {
                            boolean enable =
                                    !Settings.customSpeedsEnabled(activity);
                            if (enable && Settings.parseSpeedPresets(
                                    Settings.customSpeedPresetsRaw(activity))
                                    .length == 0) {
                                toast("Edit the preset list first.");
                            } else {
                                Settings.setCustomSpeedsEnabled(activity,
                                        enable);
                            }
                            rebuild(lastFocusIndex);
                            return;
                        }
                        String raw = Settings.customSpeedPresetsRaw(activity);
                        showTextInput("Speed presets",
                                raw.isEmpty() ? "0.5, 0.75, 1, 1.25, 1.5, 2"
                                        : raw,
                                "Speeds from 0.25 to 4, comma separated",
                                false, new TextListener() {
                                    @Override
                                    public void onText(String text) {
                                        if (Settings.parseSpeedPresets(text)
                                                .length == 0) {
                                            toast("No valid speeds; "
                                                    + "use 0.25 to 4.");
                                        } else {
                                            Settings.setCustomSpeedPresetsRaw(
                                                    activity, text);
                                            Settings.setCustomSpeedsEnabled(
                                                    activity, true);
                                            toast("Presets: " + Settings
                                                    .speedPresetsLabel(
                                                            activity));
                                        }
                                        rebuild(lastFocusIndex);
                                    }
                                });
                    }
                });
    }

    private static final String[] BG_PALETTE_NAMES = {
            "Midnight", "Blue-black", "Ocean", "Forest", "Grape",
            "Ember", "Pure black", "Paper", "White",
    };
    private static final int[] BG_PALETTE = {
            0xFF0F0F0F, 0xFF0A0C12, 0xFF07131F, 0xFF0A1710, 0xFF150B24,
            0xFF1A0E06, 0xFF000000, 0xFFF7F7F7, 0xFFFFFFFF,
    };
    private static final String[] SURFACE_PALETTE_NAMES = {
            "Charcoal", "Slate", "Ocean", "Forest", "Grape", "Ember",
            "Graphite", "Light grey", "White",
    };
    private static final int[] SURFACE_PALETTE = {
            0xFF1F1F1F, 0xFF151922, 0xFF10283C, 0xFF16301F, 0xFF271645,
            0xFF33200F, 0xFF232323, 0xFFEDEDED, 0xFFFFFFFF,
    };

    /**
     * Custom theme editor: accent, background and surface, each from
     * a palette or a typed hex value. Every pick is saved at once
     * through Settings.setCustomTheme and the editor reopens with
     * the new colours in force, so what is shown is what is stored.
     */
    private void showCustomThemeEditor() {
        final Activity activity = this;
        final int accent = Ui.accent(this);
        final int background = Ui.background(this);
        final int surface = Ui.surface(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Custom theme", 18, Ui.TEXT, true));
        TextView note = Ui.text(this,
                "Colours apply across the app as you pick them.", 13,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams noteParams = wrap();
        noteParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 12));
        box.addView(note, noteParams);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        Button accentButton = themeColorButton("Accent", accent);
        accentButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showColorChoice("Accent colour", accent,
                        Settings.ACCENT_NAMES, Settings.ACCENT_COLORS,
                        new ColorListener() {
                            @Override
                            public void onColor(int color) {
                                Settings.setCustomTheme(activity, color,
                                        background, surface);
                                afterThemeEdit();
                            }
                        });
            }
        });
        box.addView(accentButton, themeButtonParams(true));
        Button bgButton = themeColorButton("Background", background);
        bgButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showColorChoice("Background colour", background,
                        BG_PALETTE_NAMES, BG_PALETTE,
                        new ColorListener() {
                            @Override
                            public void onColor(int color) {
                                Settings.setCustomTheme(activity, accent,
                                        color, surface);
                                afterThemeEdit();
                            }
                        });
            }
        });
        box.addView(bgButton, themeButtonParams(false));
        Button surfaceButton = themeColorButton("Surface", surface);
        surfaceButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                showColorChoice("Surface colour", surface,
                        SURFACE_PALETTE_NAMES, SURFACE_PALETTE,
                        new ColorListener() {
                            @Override
                            public void onColor(int color) {
                                Settings.setCustomTheme(activity, accent,
                                        background, color);
                                afterThemeEdit();
                            }
                        });
            }
        });
        box.addView(surfaceButton, themeButtonParams(false));
        Button close = Ui.button(this, "Done");
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                rebuild(lastFocusIndex);
            }
        });
        box.addView(close, themeButtonParams(false));
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        accentButton.requestFocus();
    }

    private void afterThemeEdit() {
        Ui.applyThemeBackground(rootBox);
        rebuild(lastFocusIndex);
        showCustomThemeEditor();
    }

    private LinearLayout.LayoutParams themeButtonParams(boolean first) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, Ui.dp(this, first ? 0 : 8), 0, 0);
        return params;
    }

    /** Editor row button with a colour swatch before its label. */
    private Button themeColorButton(String label, int color) {
        Button button = Ui.button(this,
                label + "  " + Settings.colorHex(color));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        GradientDrawable swatch = new GradientDrawable();
        swatch.setShape(GradientDrawable.OVAL);
        swatch.setColor(color);
        swatch.setStroke(Ui.dp(this, 1), Ui.BORDER);
        int size = Ui.dp(this, 20);
        swatch.setSize(size, size);
        button.setCompoundDrawablesWithIntrinsicBounds(
                swatch, null, null, null);
        button.setCompoundDrawablePadding(Ui.dp(this, 10));
        return button;
    }

    private interface ColorListener {
        void onColor(int color);
    }

    /** Palette choice plus a typed #RRGGBB entry at the end. */
    private void showColorChoice(final String title, final int current,
                                 String[] names, final int[] colors,
                                 final ColorListener listener) {
        String[] labels = new String[names.length + 1];
        int selected = names.length;
        for (int i = 0; i < names.length; i++) {
            labels[i] = names[i] + "  " + Settings.colorHex(colors[i]);
            if (colors[i] == current) {
                selected = i;
            }
        }
        labels[names.length] = "Custom hex...";
        showChoice(title, labels, selected, new ChoiceListener() {
            @Override
            public void onChosen(int index) {
                if (index < colors.length) {
                    listener.onColor(colors[index]);
                    return;
                }
                showTextInput(title, Settings.colorHex(current),
                        "#RRGGBB", false, new TextListener() {
                            @Override
                            public void onText(String text) {
                                Integer color = Settings.parseColorHex(text);
                                if (color == null) {
                                    toast("Use a colour like #FF0033.");
                                    rebuild(lastFocusIndex);
                                    showCustomThemeEditor();
                                } else {
                                    listener.onColor(color);
                                }
                            }
                        });
            }
        });
    }

    /**
     * Navigation order editor: tap a destination, move it up or
     * down; the list reopens in the new order after every move.
     */
    private void showNavOrderEditor() {
        final Activity activity = this;
        final String[] order = Settings.navOrder(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.dialogBackground(this));
        int pad = Ui.dp(this, 24);
        box.setPadding(pad, pad, pad, pad);
        box.addView(Ui.text(this, "Navigation order", 18, Ui.TEXT, true));
        TextView note = Ui.text(this,
                "Tap a destination to move it.", 13,
                Ui.TEXT_SECONDARY, false);
        LinearLayout.LayoutParams noteParams = wrap();
        noteParams.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 12));
        box.addView(note, noteParams);
        final AlertDialog dialog =
                new AlertDialog.Builder(this).setView(box).create();
        Button firstButton = null;
        for (int i = 0; i < order.length; i++) {
            final int index = i;
            Button button = Ui.button(this,
                    (i + 1) + ". " + Settings.navLabel(order[i]));
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            if (firstButton == null) {
                firstButton = button;
            }
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.safeDismiss(dialog);
                    showChoice(Settings.navLabel(order[index]),
                            new String[]{"Move up", "Move down"}, 0,
                            new ChoiceListener() {
                                @Override
                                public void onChosen(int choice) {
                                    Settings.moveNavItem(activity, index,
                                            choice == 0 ? -1 : 1);
                                    rebuild(lastFocusIndex);
                                    showNavOrderEditor();
                                }
                            });
                }
            });
            box.addView(button, themeButtonParams(i == 0));
        }
        Button reset = Ui.button(this, "Reset to default order");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                Settings.resetNavOrder(activity);
                rebuild(lastFocusIndex);
                showNavOrderEditor();
            }
        });
        box.addView(reset, themeButtonParams(false));
        Button close = Ui.button(this, "Done");
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.safeDismiss(dialog);
                rebuild(lastFocusIndex);
            }
        });
        box.addView(close, themeButtonParams(false));
        Ui.safeShow(SettingsActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.color(Color.TRANSPARENT));
        }
        if (firstButton != null) {
            firstButton.requestFocus();
        }
    }

    // ----------------------------------------------------------------- misc

    private void pickDownloadFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_FOLDER);
        } catch (Exception e) {
            toast("No folder picker on this device. Downloads stay "
                    + "in Downloads/YouGlideTubeLite.");
        }
    }

    private void saveDiagnosticsToDownloads() {
        String report = pendingDiagnostics != null
                ? pendingDiagnostics : Diagnostics.report(this);
        pendingDiagnostics = null;
        String saved = Diagnostics.saveToDownloads(this, report);
        toast(saved != null
                ? "Diagnostics saved to " + saved
                : "Could not save diagnostics.");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_WEB_LOGIN) {
            if (resultCode == RESULT_OK) {
                toast("Signed in.");
                fetchIdentityAndRebuild();
            } else {
                rebuild(lastFocusIndex);
            }
            return;
        }
        if (requestCode == REQUEST_DIAGNOSTICS_SAVE) {
            if (resultCode == RESULT_OK && data != null
                    && data.getData() != null) {
                String report = pendingDiagnostics != null
                        ? pendingDiagnostics : Diagnostics.report(this);
                pendingDiagnostics = null;
                try {
                    java.io.OutputStream out = getContentResolver()
                            .openOutputStream(data.getData());
                    if (out == null) {
                        throw new java.io.IOException("no stream");
                    }
                    out.write(report.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                    out.close();
                    toast("Diagnostics saved.");
                } catch (Exception e) {
                    pendingDiagnostics = report;
                    saveDiagnosticsToDownloads();
                }
            } else {
                // Picker cancelled: save nothing.
                pendingDiagnostics = null;
            }
            return;
        }
        if (requestCode == REQUEST_FOLDER && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            String name = tree.getLastPathSegment();
            if (name != null && name.contains(":")) {
                name = name.substring(name.indexOf(':') + 1);
            }
            Settings.setDownloadFolder(this, tree.toString(), name);
            toast("Download folder set.");
            rebuild(lastFocusIndex);
        }
    }

    private String versionName() {
        try {
            String name = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            return name == null || name.isEmpty() ? "unknown" : name;
        } catch (Exception e) {
            return "unknown";
        }
    }

    /** Cache size off the UI thread, cached for rebuilds. */
    private void refreshCacheLabel() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                long bytes = dirSize(getCacheDir());
                final String label = bytes < 1024 ? bytes + " B"
                        : bytes < 1024 * 1024 ? (bytes / 1024) + " KB"
                        : String.format("%.1f MB", bytes / (1024f * 1024f));
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!label.equals(cacheLabel)) {
                            cacheLabel = label;
                            rebuild(lastFocusIndex);
                        }
                    }
                });
            }
        }, "lite-cache-size").start();
    }

    private long dirSize(File dir) {
        if (dir == null) {
            return 0;
        }
        long total = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                total += file.isDirectory() ? dirSize(file) : file.length();
            }
        }
        return total;
    }

    private void clearCache() {
        final ProgressBar progress = new ProgressBar(this);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(progress).create();
        Ui.safeShow(SettingsActivity.this, dialog);
        new Thread(new Runnable() {
            @Override
            public void run() {
                deleteRecursively(getCacheDir());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Ui.safeDismiss(dialog);
                        toast("Cache cleared.");
                        cacheLabel = "0 B";
                        rebuild(lastFocusIndex);
                        refreshCacheLabel();
                    }
                });
            }
        }).start();
    }

    private void deleteRecursively(File file) {
        if (file == null) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        if (!file.equals(getCacheDir())) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private LinearLayout.LayoutParams centredText() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {
            // No browser on this device; the URL stays readable on screen.
        }
    }

    private void toast(String message) {
        Ui.safeToast(SettingsActivity.this, message,
                android.widget.Toast.LENGTH_SHORT);
    }
}
