package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import io.github.shivytyahoo.youglidetube.lite.core.AccountExtras;
import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.NotificationsCheck;
import io.github.shivytyahoo.youglidetube.lite.core.Settings;
import io.github.shivytyahoo.youglidetube.lite.core.SystemExtras;
import io.github.shivytyahoo.youglidetube.lite.core.ThumbLoader;
import io.github.shivytyahoo.youglidetube.lite.ui.AvatarView;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * One activity for the account/system extras, mode via intent extra:
 * account (#43/#50), notifications (#52), onboarding (#92), profiles
 * (#88), wellbeing (#89/#19), backup (#87/#97), themes (#80/#81/#90),
 * update (#91), recovery (#93) and support (#100/#72). Code-built UI
 * like the rest of Lite; every row is a real focusable button with
 * the shared accent focus fill, so the D-pad path is visible on TV
 * and the same screen works by touch on a phone. Guest mode is
 * handled on every screen with a plain explanation, never a crash
 * or a fake success.
 */
public final class ExtrasActivity extends Activity {

    public static final String EXTRA_MODE = "mode";
    public static final String MODE_ACCOUNT = "account";
    public static final String MODE_NOTIFICATIONS = "notifications";
    public static final String MODE_ONBOARDING = "onboarding";
    public static final String MODE_PROFILES = "profiles";
    public static final String MODE_WELLBEING = "wellbeing";
    public static final String MODE_BACKUP = "backup";
    public static final String MODE_THEMES = "themes";
    public static final String MODE_UPDATE = "update";
    public static final String MODE_RECOVERY = "recovery";
    public static final String MODE_SUPPORT = "support";

    private static final int REQ_WEB_LOGIN = 7103;
    private static final int REQ_EXPORT = 7101;
    private static final int REQ_DIAGNOSTICS_SAVE = 73;
    private String pendingDiagnostics;
    private static final int REQ_IMPORT = 7102;

    private FrameLayout rootFrame;
    private LinearLayout column;
    /** Async sections render into a reserved box, not at the end. */
    private LinearLayout actionTarget;
    private LinearLayout historyBox;
    private TextView status;
    private int focusIndex = -1;
    private boolean resumedOnce;
    private String mode = MODE_ACCOUNT;
    private AnimatedBackground background;
    private AccountExtras.NoticePage noticePage;
    private String historyClearToken = "";

    public static Intent intent(Context context, String mode) {
        return new Intent(context, ExtrasActivity.class)
                .putExtra(EXTRA_MODE, mode);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String extra = getIntent().getStringExtra(EXTRA_MODE);
        if (extra != null && !extra.isEmpty()) {
            mode = extra;
        }
        buildShell();
        showMode();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (background != null) {
            background.start();
        }
        if (!resumedOnce) {
            resumedOnce = true;
            return;
        }
        // Wellbeing counts and account state may have moved while
        // this screen was covered; refresh, keeping D-pad focus.
        if (MODE_WELLBEING.equals(mode) || MODE_ACCOUNT.equals(mode)) {
            showMode();
        }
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

    @Override
    protected void onPause() {
        super.onPause();
        if (background != null) {
            background.stop();
        }
    }

    // ------------------------------------------------------------ shell

    private void buildShell() {
        Settings.captureContext(this);
        FrameLayout root = new FrameLayout(this);
        rootFrame = root;
        root.setBackgroundColor(SystemExtras.themeBackground(this));
        background = new AnimatedBackground(this);
        root.addView(background, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, Ui.isTv(this) ? 40 : 20);
        column.setPadding(pad, Ui.dp(this, 24), pad, Ui.dp(this, 32));
        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        Ui.applySystemBarInsets(root);
        setContentView(root);
    }

    private void showMode() {
        // Capture where D-pad focus really is before the rebuild
        // deletes it (async refreshes used to snap focus back to
        // a stale click index).
        View focused = getCurrentFocus();
        if (focused instanceof Button) {
            java.util.List<Button> before =
                    new java.util.ArrayList<Button>();
            collectButtons(column, before);
            int at = before.indexOf(focused);
            if (at >= 0) {
                focusIndex = at;
            }
        }
        column.removeAllViews();
        status = null;
        if (MODE_NOTIFICATIONS.equals(mode)) {
            showNotifications();
        } else if (MODE_ONBOARDING.equals(mode)) {
            showOnboarding();
        } else if (MODE_PROFILES.equals(mode)) {
            showProfiles();
        } else if (MODE_WELLBEING.equals(mode)) {
            showWellbeing();
        } else if (MODE_BACKUP.equals(mode)) {
            showBackup();
        } else if (MODE_THEMES.equals(mode)) {
            showThemes();
        } else if (MODE_UPDATE.equals(mode)) {
            showUpdate();
        } else if (MODE_RECOVERY.equals(mode)) {
            showRecovery();
        } else if (MODE_SUPPORT.equals(mode)) {
            showSupport();
        } else {
            showAccount();
        }
        // D-pad lands somewhere visible immediately on TV, and a
        // rebuild (toggle, theme, refresh) returns focus to the row
        // that was just used instead of jumping to the top.
        column.post(new Runnable() {
            @Override
            public void run() {
                java.util.List<Button> buttons =
                        new java.util.ArrayList<Button>();
                collectButtons(column, buttons);
                if (buttons.isEmpty()) {
                    return;
                }
                int index = focusIndex < 0 ? 0
                        : Math.min(focusIndex, buttons.size() - 1);
                buttons.get(index).requestFocus();
            }
        });
    }

    private void collectButtons(View view, java.util.List<Button> out) {
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof Button && view.isEnabled()) {
            out.add((Button) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectButtons(group.getChildAt(i), out);
            }
        }
    }

    private void title(String text, String subtitle) {
        TextView heading = Ui.text(this, text, Ui.isTv(this) ? 28 : 22,
                textColor(), true);
        column.addView(heading);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = Ui.text(this, subtitle, 14, secondaryColor(), false);
            LinearLayout.LayoutParams p = wrap();
            p.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 16));
            column.addView(sub, p);
        }
        status = Ui.text(this, "", 14, Ui.accent(this), false);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams p = wrap();
        p.setMargins(0, 0, 0, Ui.dp(this, 12));
        column.addView(status, p);
    }

    private LinearLayout target() {
        return actionTarget != null ? actionTarget : column;
    }

    private void section(String text) {
        TextView heading = Ui.text(this, text, 16, textColor(), true);
        LinearLayout.LayoutParams p = wrap();
        p.setMargins(0, Ui.dp(this, 18), 0, Ui.dp(this, 8));
        target().addView(heading, p);
    }

    private void body(String text) {
        TextView view = Ui.text(this, text, 14, secondaryColor(), false);
        LinearLayout.LayoutParams p = wrap();
        p.setMargins(0, 0, 0, Ui.dp(this, 8));
        target().addView(view, p);
    }

    private Button action(String label,
                          final View.OnClickListener listener) {
        final Button button = Ui.button(this, label);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                java.util.List<Button> buttons =
                        new java.util.ArrayList<Button>();
                collectButtons(column, buttons);
                focusIndex = buttons.indexOf(button);
                listener.onClick(v);
            }
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 0, Ui.dp(this, 8));
        target().addView(button, p);
        return button;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void say(String message) {
        if (status != null) {
            status.setText(message);
            status.setVisibility(View.VISIBLE);
        }
        Ui.safeToast(ExtrasActivity.this, message, android.widget.Toast.LENGTH_LONG);
    }

    private void confirm(String titleText, String message, final Runnable yes) {
        Ui.safeShow(this, new AlertDialog.Builder(this)
                .setTitle(titleText)
                .setMessage(message)
                .setPositiveButton("Yes", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        yes.run();
                    }
                })
                .setNegativeButton("Cancel", null)
                .create());
    }

    private void prompt(String titleText, String hint, boolean numeric,
                        boolean password,
                        final java.util.function.Consumer<String> done) {
        final EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        int type = InputType.TYPE_CLASS_TEXT;
        if (numeric) {
            type = InputType.TYPE_CLASS_NUMBER
                    | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        } else if (password) {
            type = InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        }
        field.setInputType(type);
        field.setTextColor(Ui.TEXT);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(titleText)
                .setView(field)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        done.accept(field.getText().toString().trim());
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();
        Ui.safeShow(this, dialog);
        field.post(new Runnable() {
            @Override
            public void run() {
                field.requestFocus();
            }
        });
    }

    // ---------------------------------------------------------- account

    private void showAccount() {
        Auth auth = Auth.get(this);
        title("Account", auth.signedIn()
                ? "Signed in" + (auth.accountName() == null
                        ? "" : " as " + auth.accountName())
                        + (auth.oauthSession() ? " (TV code)" : " (web)")
                : "You are browsing as a guest. Everything works; "
                        + "sign-in adds your subscriptions, history and comments.");
        if (auth.signedIn()) {
            AccountExtras.captureCurrent(this);
            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            AvatarView avatar = new AvatarView(this);
            avatar.setFocusable(false);
            avatar.setClickable(false);
            avatar.setInitial(auth.accountName());
            int avatarSize = Ui.dp(this, 52);
            header.addView(avatar, new LinearLayout.LayoutParams(
                    avatarSize, avatarSize));
            if (auth.avatarUrl() != null && !auth.avatarUrl().isEmpty()) {
                ThumbLoader.get(this).load(avatar, auth.avatarUrl(),
                        Math.min(Ui.dp(this, 156),
                                Settings.thumbnailMaxWidth(this)));
            }
            LinearLayout names = new LinearLayout(this);
            names.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams namesParams = wrap();
            namesParams.setMargins(Ui.dp(this, 14), 0, 0, 0);
            names.addView(Ui.text(this, auth.accountName() == null
                    || auth.accountName().isEmpty()
                    ? "Signed in" : auth.accountName(),
                    18, textColor(), true));
            String second = auth.accountHandle() != null
                    && !auth.accountHandle().isEmpty()
                    ? auth.accountHandle() : auth.accountByline();
            if (second != null && !second.isEmpty()) {
                names.addView(Ui.text(this, second, 13,
                        secondaryColor(), false));
            }
            header.addView(names, namesParams);
            LinearLayout.LayoutParams headerParams = wrap();
            headerParams.setMargins(0, 0, 0, Ui.dp(this, 8));
            column.addView(header, headerParams);
        } else {
            action("Sign in with TV code", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showTvCodeDialog();
                }
            });
            action("Web sign-in", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivityForResult(new Intent(
                            ExtrasActivity.this, WebLoginActivity.class),
                            REQ_WEB_LOGIN);
                }
            });
        }

        section("Accounts on this device");
        List<AccountExtras.Slot> slots = AccountExtras.slots(this);
        if (slots.isEmpty()) {
            body("No saved accounts yet. Sign in once and the account "
                    + "is kept here for one-tap switching.");
        }
        for (final AccountExtras.Slot slot : slots) {
            String label = (slot.active ? "● " : "○ ")
                    + (slot.name.isEmpty() ? "YouTube account" : slot.name)
                    + (slot.handle.isEmpty() ? "" : "  " + slot.handle)
                    + "  ·  " + ("tv".equals(slot.kind) ? "TV code" : "Web");
            action(label, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (slot.active) {
                        say("This account is already active.");
                        return;
                    }
                    confirm("Switch account",
                            "Switch to " + (slot.name.isEmpty()
                                    ? "this account" : slot.name)
                                    + "? Lite restarts into that account.",
                            new Runnable() {
                                @Override
                                public void run() {
                                    AccountExtras.switchTo(
                                            ExtrasActivity.this, slot.id, true);
                                }
                            });
                }
            });
            action("Remove " + (slot.name.isEmpty() ? "account" : slot.name),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            confirm("Remove account",
                                    "Remove this saved account from the device?",
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            AccountExtras.removeSlot(
                                                    ExtrasActivity.this,
                                                    slot.id, true);
                                            showMode();
                                        }
                                    });
                        }
                    });
        }
        action("Add another account", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirm("Add account",
                        "Lite restarts signed out so you can sign in "
                                + "with the other account. This account stays saved.",
                        new Runnable() {
                            @Override
                            public void run() {
                                AccountExtras.prepareAddAccount(
                                        ExtrasActivity.this);
                            }
                        });
            }
        });
        if (auth.signedIn()) {
            action("Browse as guest", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    AccountExtras.switchToGuest(ExtrasActivity.this, true);
                }
            });
        }

        section("Watch history");
        final boolean paused = AccountExtras.historyPaused(this);
        action("Pause watch history: " + (paused ? "On" : "Off"),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        AccountExtras.setHistoryPaused(
                                ExtrasActivity.this, !paused);
                        showMode();
                    }
                });
        body("When on, watches are not sent to your account history "
                + "and are not saved on this device.");
        action("Load account history", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadServerHistory();
            }
        });
        historyBox = new LinearLayout(this);
        historyBox.setOrientation(LinearLayout.VERTICAL);
        column.addView(historyBox, wrap());
        action("Clear account history", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (historyClearToken.isEmpty()) {
                    say("Load account history once, then clear it.");
                    return;
                }
                confirm("Clear account history",
                        "Delete your whole YouTube watch history?",
                        new Runnable() {
                            @Override
                            public void run() {
                                AccountExtras.clearServerHistory(
                                        ExtrasActivity.this, historyClearToken,
                                        new InnerTube.Callback<Boolean>() {
                                            @Override
                                            public void onResult(Boolean r) {
                                                if (isFinishing() || isDestroyed()) { return; }
                                                say("Account history cleared.");
                                            }

                                            @Override
                                            public void onError(String m) {
                                                say(m);
                                            }
                                        });
                            }
                        });
            }
        });

        section("More");
        action("Themes and backgrounds", openMode(MODE_THEMES));
        action("Wellbeing", openMode(MODE_WELLBEING));
        action("Backup and sync", openMode(MODE_BACKUP));
        action("Feed interests", openMode(MODE_ONBOARDING));
        action("Notifications", openMode(MODE_NOTIFICATIONS));
        action("Profiles", openMode(MODE_PROFILES));
        action("Check for updates", openMode(MODE_UPDATE));
        action("Support the developer", openMode(MODE_SUPPORT));
    }

    /** Guest sign-in entries, same two routes as Home/Settings. */
    private void showSignInDialog() {
        Ui.safeShow(this, new AlertDialog.Builder(this)
                .setTitle("Sign in")
                .setItems(new String[]{"TV code sign-in", "Web sign-in"},
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog,
                                                int which) {
                                if (which == 0) {
                                    showTvCodeDialog();
                                } else {
                                    startActivityForResult(new Intent(
                                            ExtrasActivity.this,
                                            WebLoginActivity.class),
                                            REQ_WEB_LOGIN);
                                }
                            }
                        })
                .setNegativeButton("Cancel", null)
                .create());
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
        final TextView codeView = Ui.text(this, "....",
                Ui.isTv(this) ? 44 : 34, Ui.TEXT, true);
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
            }
        });
        Ui.safeShow(ExtrasActivity.this, dialog);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    Ui.color(Color.TRANSPARENT));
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
                            continue;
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
                                    say("Signed in.");
                                    fetchIdentityAndRefresh();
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
        }, "lite-extras-tv-code").start();
    }

    private void fetchIdentityAndRefresh() {
        InnerTube.setAuth(Auth.get(this));
        InnerTube.fetchIdentity(new InnerTube.Callback<String>() {
            @Override
            public void onResult(String name) {
                if (!isFinishing() && !isDestroyed()) {
                    showMode();
                }
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) {
                    showMode();
                }
            }
        });
        showMode();
    }

    private void loadServerHistory() {
        say("Loading account history…");
        AccountExtras.fetchServerHistory(this, null,
                new InnerTube.Callback<AccountExtras.ServerHistory>() {
                    @Override
                    public void onResult(AccountExtras.ServerHistory result) {
                        if (isFinishing() || isDestroyed()) { return; }
                        historyClearToken = result.clearToken;
                        if (historyBox == null
                                || historyBox.getParent() == null) {
                            historyBox = new LinearLayout(
                                    ExtrasActivity.this);
                            historyBox.setOrientation(
                                    LinearLayout.VERTICAL);
                            column.addView(historyBox, wrap());
                        }
                        historyBox.removeAllViews();
                        actionTarget = historyBox;
                        section("Account history ("
                                + result.page.videos.size() + ")");
                        if (result.page.videos.isEmpty()) {
                            body("Nothing in your account history yet.");
                        }
                        for (final io.github.shivytyahoo.youglidetube.lite
                                .core.Models.VideoItem item
                                : result.page.videos) {
                            action(item.title.isEmpty()
                                            ? "Untitled video" : item.title,
                                    new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            openWatch(item.id, item.title,
                                                    item.channel);
                                        }
                                    });
                        }
                        actionTarget = null;
                    }

                    @Override
                    public void onError(String message) {
                        say(message);
                    }
                });
    }

    private View.OnClickListener openMode(final String target) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(intent(ExtrasActivity.this, target));
            }
        };
    }

    private void openWatch(String videoId, String titleText, String channel) {
        if (videoId == null || videoId.length() != 11) {
            say("This item has no video to open.");
            return;
        }
        startActivity(new Intent(this, WatchActivity.class)
                .putExtra(WatchActivity.EXTRA_ID, videoId)
                .putExtra(WatchActivity.EXTRA_TITLE,
                        titleText == null ? "" : titleText)
                .putExtra(WatchActivity.EXTRA_CHANNEL,
                        channel == null ? "" : channel));
    }

    // ---------------------------------------------------- notifications

    private void showNotifications() {
        title("Notifications",
                "Your account inbox, plus new uploads Lite found on "
                        + "this device.");
        action("Refresh", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMode();
            }
        });
        action("Clear all on this device", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirm("Clear all notifications",
                        "Clear the account inbox and new uploads "
                                + "on this device?",
                        new Runnable() {
                            @Override
                            public void run() {
                                if (noticePage != null) {
                                    AccountExtras.clearNotices(
                                            ExtrasActivity.this,
                                            noticePage.notices);
                                }
                                NotificationsCheck.clearInbox(
                                        ExtrasActivity.this);
                                showMode();
                            }
                        });
            }
        });

        section("Account inbox");
        final LinearLayout accountBox = new LinearLayout(this);
        accountBox.setOrientation(LinearLayout.VERTICAL);
        column.addView(accountBox, wrap());
        actionTarget = accountBox;
        if (!Auth.get(this).signedIn()) {
            body("Sign in to see your YouTube notifications. "
                    + "New uploads from your subscriptions still "
                    + "appear below once Lite checks them.");
            action("Sign in", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showSignInDialog();
                }
            });
        } else {
            body("Loading…");
            actionTarget = null;
            AccountExtras.fetchNotifications(this, null,
                    new InnerTube.Callback<AccountExtras.NoticePage>() {
                        @Override
                        public void onResult(AccountExtras.NoticePage page) {
                            if (isFinishing() || isDestroyed()) { return; }
                            noticePage = page;
                            accountBox.removeAllViews();
                            actionTarget = accountBox;
                            if (page.notices.isEmpty()) {
                                body("No notifications the app could read. "
                                        + "Anything unreadable is dropped, "
                                        + "never shown as raw data.");
                                actionTarget = null;
                                return;
                            }
                            for (final AccountExtras.Notice notice
                                    : page.notices) {
                                String label = (notice.read ? "" : "● ")
                                        + notice.title
                                        + (notice.timeText.isEmpty()
                                                ? "" : "  ·  " + notice.timeText);
                                action(label, new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        AccountExtras.markNoticeRead(
                                                ExtrasActivity.this, notice.id);
                                        if (!notice.videoId.isEmpty()) {
                                            openWatch(notice.videoId,
                                                    notice.title, "");
                                        } else if (!notice.channelId
                                                .isEmpty()) {
                                            Intent intent = new Intent(
                                                    ExtrasActivity.this,
                                                    ChannelActivity.class);
                                            intent.putExtra(ChannelActivity
                                                    .EXTRA_CHANNEL_ID,
                                                    notice.channelId);
                                            intent.putExtra(ChannelActivity
                                                    .EXTRA_CHANNEL_NAME, "");
                                            intent.putExtra(ChannelActivity
                                                    .EXTRA_CHANNEL_AVATAR, "");
                                            startActivity(intent);
                                        } else {
                                            showMode();
                                        }
                                    }
                                });
                                action("Dismiss: " + notice.title,
                                        new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        AccountExtras.dismissNotice(
                                                ExtrasActivity.this, notice.id);
                                        showMode();
                                    }
                                });
                            }
                            actionTarget = null;
                        }

                        @Override
                        public void onError(String message) {
                            accountBox.removeAllViews();
                            actionTarget = accountBox;
                            body(message);
                            actionTarget = null;
                        }
                    });
        }
        actionTarget = null;

        section("New uploads on this device");
        List<NotificationsCheck.InboxItem> local =
                NotificationsCheck.inbox(this);
        if (local.isEmpty()) {
            body("Nothing yet. Lite checks your subscriptions on "
                    + "the interval set in Settings.");
        }
        for (final NotificationsCheck.InboxItem item : local) {
            String label = (item.read ? "" : "● ") + item.title
                    + (item.channel.isEmpty() ? "" : "  ·  " + item.channel);
            action(label, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    NotificationsCheck.dismiss(ExtrasActivity.this, item.videoId);
                    openWatch(item.videoId, item.title, item.channel);
                }
            });
        }
        if (!local.isEmpty()) {
            action("Mark all read", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    NotificationsCheck.markAllRead(ExtrasActivity.this);
                    showMode();
                }
            });
        }
    }

    // ------------------------------------------------------- onboarding

    private void showOnboarding() {
        title("Welcome to YouGlideTube Lite",
                "A light YouTube app for phone and TV. No account "
                        + "needed — sign in only if you want your "
                        + "subscriptions and history.");
        section("What do you like watching?");
        body("Pick a few topics. They seed your guest home feed on "
                + "this device only; nothing is uploaded.");
        final String[] topics = {
                "Music", "Movies", "Gaming", "News", "Sports",
                "Comedy", "Tech", "Cooking", "Travel", "Education",
                "Kids", "Live streams",
        };
        final List<String> picked = SystemExtras.interests(this);
        for (final String topic : topics) {
            final Button chip = action(
                    (picked.contains(topic) ? "✓ " : "") + topic,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (picked.contains(topic)) {
                                picked.remove(topic);
                            } else {
                                picked.add(topic);
                            }
                            SystemExtras.setInterests(
                                    ExtrasActivity.this, picked);
                            showMode();
                        }
                    });
            chip.setContentDescription(topic);
        }
        section("Start");
        action("Continue as guest", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemExtras.setOnboardingDone(ExtrasActivity.this, true);
                finish();
            }
        });
        action("Sign in", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemExtras.setOnboardingDone(ExtrasActivity.this, true);
                showSignInDialog();
            }
        });
        body("You can change topics any time; guest picks only ever "
                + "shape this device's feed.");
    }

    // --------------------------------------------------------- profiles

    private void showProfiles() {
        title("Profiles",
                "Each profile keeps its own settings and look. A PIN "
                        + "is a household lock for switching, not a "
                        + "security boundary.");
        for (final SystemExtras.Profile profile : SystemExtras.profiles(this)) {
            String label = (profile.active ? "● " : "○ ") + profile.name
                    + (profile.kid ? "  ·  Kids" : "")
                    + (profile.hasPin ? "  ·  PIN" : "");
            action(label, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (profile.active) {
                        say("This profile is already active.");
                        return;
                    }
                    if (!profile.hasPin) {
                        confirmSwitchProfile(profile);
                        return;
                    }
                    prompt("Enter PIN for " + profile.name, "PIN",
                            true, false,
                            new java.util.function.Consumer<String>() {
                                @Override
                                public void accept(String pin) {
                                    if (SystemExtras.checkPin(
                                            ExtrasActivity.this,
                                            profile.id, pin)) {
                                        confirmSwitchProfile(profile);
                                    } else {
                                        say("Wrong PIN.");
                                    }
                                }
                            });
                }
            });
            action((profile.hasPin ? "Change/remove PIN: " : "Set PIN: ")
                    + profile.name, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    prompt("PIN for " + profile.name
                                    + " (empty removes it)", "PIN",
                            true, false,
                            new java.util.function.Consumer<String>() {
                                @Override
                                public void accept(String pin) {
                                    // Main exists only as a synthetic
                                    // row until persisted; setPin on it
                                    // silently did nothing before.
                                    ensureMainProfilePersisted();
                                    SystemExtras.setPin(ExtrasActivity.this,
                                            profile.id, pin);
                                    say(pin.isEmpty()
                                            ? "PIN removed for "
                                                    + profile.name + "."
                                            : "PIN set for "
                                                    + profile.name + ".");
                                    showMode();
                                }
                            });
                }
            });
            action("Rename profile: " + profile.name,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            prompt("New name for " + profile.name, "Name",
                                    false, false,
                                    new java.util.function.Consumer<String>() {
                                        @Override
                                        public void accept(String name) {
                                            if (name.isEmpty()) {
                                                return;
                                            }
                                            if (profileNameTaken(name,
                                                    profile.id)) {
                                                say("A profile named "
                                                        + name
                                                        + " already exists.");
                                                return;
                                            }
                                            ensureMainProfilePersisted();
                                            renameProfile(profile.id, name);
                                            showMode();
                                        }
                                    });
                        }
                    });
            if (!profile.active && !"main".equals(profile.id)) {
                action("Delete profile: " + profile.name,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                confirm("Delete profile",
                                        "Delete " + profile.name
                                                + " and its settings?",
                                        new Runnable() {
                                            @Override
                                            public void run() {
                                                SystemExtras.deleteProfile(
                                                        ExtrasActivity.this,
                                                        profile.id);
                                                showMode();
                                            }
                                        });
                            }
                        });
            }
        }
        action("Add profile", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prompt("Profile name", "Name", false, false,
                        new java.util.function.Consumer<String>() {
                            @Override
                            public void accept(final String name) {
                                if (name.isEmpty()) {
                                    return;
                                }
                                if (profileNameTaken(name, "")) {
                                    say("A profile named " + name
                                            + " already exists.");
                                    return;
                                }
                                Ui.safeShow(ExtrasActivity.this,
                                        new AlertDialog.Builder(ExtrasActivity.this)
                                        .setTitle("Kids profile?")
                                        .setMessage("Mark " + name
                                                + " as a kids profile?")
                                        .setPositiveButton("Kids",
                                                new DialogInterface
                                                        .OnClickListener() {
                                                    @Override
                                                    public void onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        createProfileWithPin(
                                                                name, true);
                                                    }
                                                })
                                        .setNegativeButton("Regular",
                                                new DialogInterface
                                                        .OnClickListener() {
                                                    @Override
                                                    public void onClick(
                                                            DialogInterface d,
                                                            int w) {
                                                        createProfileWithPin(
                                                                name, false);
                                                    }
                                                })
                                        .create());
                            }
                        });
            }
        });
    }

    private boolean profileNameTaken(String name, String exceptId) {
        for (SystemExtras.Profile profile : SystemExtras.profiles(this)) {
            if (!profile.id.equals(exceptId)
                    && profile.name.equalsIgnoreCase(name.trim())) {
                return true;
            }
        }
        return false;
    }

    /** Add-profile flow ends with an optional PIN, set at creation. */
    private void createProfileWithPin(final String name, final boolean kid) {
        prompt("PIN for " + name + " (empty for none)", "PIN", true, false,
                new java.util.function.Consumer<String>() {
                    @Override
                    public void accept(String pin) {
                        ensureMainProfilePersisted();
                        SystemExtras.createProfile(
                                ExtrasActivity.this, name, kid, pin);
                        say("Profile " + name + " added"
                                + (pin.isEmpty() ? "." : " with a PIN."));
                        showMode();
                    }
                });
    }

    /**
     * Persist the synthetic Main profile into lite_profiles before a
     * PIN/rename targets it. Same JSON shape SystemExtras stores;
     * no-op once any profile list exists.
     */
    private void ensureMainProfilePersisted() {
        android.content.SharedPreferences prefs =
                getSharedPreferences("lite_profiles", MODE_PRIVATE);
        String raw = prefs.getString("profiles_json", "");
        if (raw != null && !raw.isEmpty() && !"[]".equals(raw)) {
            return;
        }
        try {
            org.json.JSONObject main = new org.json.JSONObject();
            main.put("id", "main");
            main.put("name", "Main");
            main.put("kid", false);
            org.json.JSONArray all = new org.json.JSONArray();
            all.put(main);
            prefs.edit().putString("profiles_json", all.toString())
                    .commit();
        } catch (Exception ignored) {
        }
    }

    private void renameProfile(String profileId, String name) {
        android.content.SharedPreferences prefs =
                getSharedPreferences("lite_profiles", MODE_PRIVATE);
        try {
            org.json.JSONArray all = new org.json.JSONArray(
                    prefs.getString("profiles_json", "[]"));
            for (int i = 0; i < all.length(); i++) {
                org.json.JSONObject o = all.optJSONObject(i);
                if (o != null && profileId.equals(o.optString("id"))) {
                    o.put("name", name.trim());
                }
            }
            prefs.edit().putString("profiles_json", all.toString())
                    .commit();
            say("Profile renamed to " + name.trim() + ".");
        } catch (Exception e) {
            say("Could not rename the profile.");
        }
    }

    private void confirmSwitchProfile(final SystemExtras.Profile profile) {
        confirm("Switch profile",
                "Switch to " + profile.name + "? Lite restarts with "
                        + "that profile's settings.",
                new Runnable() {
                    @Override
                    public void run() {
                        SystemExtras.switchProfile(
                                ExtrasActivity.this, profile.id);
                    }
                });
    }

    // -------------------------------------------------------- wellbeing

    private void showWellbeing() {
        title("Wellbeing",
                "Watch time stays on this device. Nothing is uploaded.");
        long todayMin = SystemExtras.watchSecondsToday(this) / 60;
        body("Today: about " + todayMin + " minutes watched.");
        body("Counted from time on the watch screen while a video "
                + "plays. This page refreshes when you come back "
                + "to it, so the latest session is included.");
        long[] week = SystemExtras.watchSecondsWeek(this);
        String[] days = {"6 days ago", "5 days ago", "4 days ago",
                "3 days ago", "2 days ago", "Yesterday", "Today"};
        long max = 1;
        for (long seconds : week) {
            max = Math.max(max, seconds);
        }
        for (int i = 0; i < week.length; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.text(this, days[i], 13,
                    Ui.TEXT_SECONDARY, false);
            row.addView(label, new LinearLayout.LayoutParams(
                    Ui.dp(this, 92), ViewGroup.LayoutParams.WRAP_CONTENT));
            View bar = new View(this);
            int width = (int) (Ui.dp(this, 180) * week[i] / max);
            bar.setBackground(Ui.rounded(this, Ui.accent(this), 4));
            row.addView(bar, new LinearLayout.LayoutParams(
                    Math.max(width, Ui.dp(this, 4)), Ui.dp(this, 14)));
            TextView value = Ui.text(this, "  " + (week[i] / 60) + " min",
                    13, textColor(), false);
            row.addView(value);
            LinearLayout.LayoutParams p = wrap();
            p.setMargins(0, 0, 0, Ui.dp(this, 6));
            column.addView(row, p);
        }

        section("Daily reminder limit");
        int limit = SystemExtras.dailyLimitMinutes(this);
        body(limit == 0 ? "No daily limit set."
                : "Limit: " + limit + " minutes a day"
                        + (SystemExtras.dailyLimitReached(this)
                                ? " — reached today." : "."));
        final int[] choices = {0, 30, 60, 120, 180};
        for (final int choice : choices) {
            action((choice == limit ? "✓ " : "")
                    + (choice == 0 ? "No limit" : choice + " minutes"),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            SystemExtras.setDailyLimitMinutes(
                                    ExtrasActivity.this, choice);
                            showMode();
                        }
                    });
        }

        section("Bedtime reminder");
        android.content.SharedPreferences prefs =
                getSharedPreferences("lite_prefs", MODE_PRIVATE);
        boolean bedtimeOn = prefs.getBoolean("wellbeing_bedtime_on", false);
        int bedtimeHour = prefs.getInt("wellbeing_bedtime_hour", 22);
        int bedtimeMinute = prefs.getInt("wellbeing_bedtime_minute", 30);
        body(bedtimeOn
                ? "On: reminding at " + bedtimeHour + ":"
                        + (bedtimeMinute < 10 ? "0" : "") + bedtimeMinute
                        + " every night."
                : "Off: no bedtime reminder set.");
        action((bedtimeOn && bedtimeHour == 22 && bedtimeMinute == 30
                ? "✓ " : "") + "Remind me at 22:30",
                bedtimeAction(22, 30, true));
        action((bedtimeOn && bedtimeHour == 23 && bedtimeMinute == 30
                ? "✓ " : "") + "Remind me at 23:30",
                bedtimeAction(23, 30, true));
        action((!bedtimeOn ? "✓ " : "") + "Bedtime reminder off",
                bedtimeAction(22, 30, false));
        body("After the device restarts, open Lite once so the "
                + "bedtime and premiere reminders are rescheduled.");

        section("Premiere reminders");
        List<SystemExtras.Premiere> premieres =
                SystemExtras.premiereReminders(this);
        if (premieres.isEmpty()) {
            body("No premiere reminders. Use \"Notify me\" on an "
                    + "upcoming premiere and it will appear here.");
        }
        SimpleDateFormat format = new SimpleDateFormat(
                "EEE d MMM, HH:mm", Locale.getDefault());
        for (final SystemExtras.Premiere premiere : premieres) {
            body((premiere.title.isEmpty() ? premiere.videoId : premiere.title)
                    + " — " + format.format(new Date(premiere.startMs)));
            action("Cancel reminder", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SystemExtras.cancelPremiereReminder(
                            ExtrasActivity.this, premiere.videoId);
                    showMode();
                }
            });
        }
    }

    private View.OnClickListener bedtimeAction(final int hour,
                                               final int minute,
                                               final boolean enabled) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemExtras.setBedtime(ExtrasActivity.this,
                        hour, minute, enabled);
                say(enabled ? "Bedtime reminder set for "
                        + hour + ":" + (minute < 10 ? "0" : "") + minute + "."
                        : "Bedtime reminder off.");
                showMode();
            }
        };
    }

    // ----------------------------------------------------------- backup

    private void showBackup() {
        title("Backup & sync",
                "One file with your settings, history, theme and "
                        + "profiles. Move it to another device to sync "
                        + "Lite there. Accounts, PINs and tokens never "
                        + "go into the file.");
        action("Export backup to a file", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Ui.isTv(ExtrasActivity.this)) {
                    // Many TVs have no document picker: write
                    // straight to Downloads instead.
                    try {
                        String saved = Diagnostics.saveTextToDownloads(
                                ExtrasActivity.this,
                                "youglidetube-lite-backup.json",
                                "application/json",
                                SystemExtras.exportBackup(
                                        ExtrasActivity.this));
                        say(saved != null
                                ? "Backup saved to " + saved
                                : "Could not save the backup.");
                    } catch (Exception e) {
                        say("Export failed: " + e.getMessage());
                    }
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE,
                                "youglidetube-lite-backup.json");
                try {
                    startActivityForResult(intent, REQ_EXPORT);
                } catch (Exception e) {
                    say("No file picker on this device. "
                            + "Use copy instead.");
                }
            }
        });
        action("Import backup from a file", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*");
                try {
                    startActivityForResult(intent, REQ_IMPORT);
                } catch (Exception e) {
                    say("No file picker on this device.");
                }
            }
        });
        action("Copy backup to clipboard", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ClipboardManager clipboard = (ClipboardManager)
                            getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText(
                            "YouGlideTube Lite backup",
                            SystemExtras.exportBackup(ExtrasActivity.this)));
                    say("Backup copied. Paste it somewhere safe.");
                } catch (Exception e) {
                    say("Copy failed: " + e.getMessage());
                }
            }
        });
        action("Import backup from clipboard", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager clipboard = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                CharSequence pasted = null;
                if (clipboard != null && clipboard.hasPrimaryClip()
                        && clipboard.getPrimaryClip() != null
                        && clipboard.getPrimaryClip().getItemCount() > 0) {
                    pasted = clipboard.getPrimaryClip().getItemAt(0)
                            .coerceToText(ExtrasActivity.this);
                }
                if (pasted == null || pasted.length() == 0) {
                    say("Clipboard is empty. Copy a backup first, "
                            + "then import it here.");
                    return;
                }
                SystemExtras.importBackupPasteAsync(ExtrasActivity.this,
                        pasted.toString(),
                        new InnerTube.Callback<String>() {
                            @Override
                            public void onResult(String summary) {
                                if (isFinishing() || isDestroyed()) { return; }
                                say(summary + " Restart Lite so every "
                                        + "screen picks it up.");
                            }

                            @Override
                            public void onError(String message) {
                                say(message);
                            }
                        });
            }
        });
        body("Restoring replaces settings on this device and merges "
                + "history. Restart Lite afterwards so every screen "
                + "picks the restored values up.");
    }

    private void saveDiagnosticsToDownloads() {
        String report = pendingDiagnostics != null
                ? pendingDiagnostics : Diagnostics.report(this);
        pendingDiagnostics = null;
        String saved = Diagnostics.saveToDownloads(this, report);
        say(saved != null
                ? "Diagnostics saved to " + saved
                : "Could not save diagnostics.");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_WEB_LOGIN) {
            if (resultCode == RESULT_OK) {
                say("Signed in.");
                fetchIdentityAndRefresh();
            }
            return;
        }
        if (requestCode == REQ_DIAGNOSTICS_SAVE) {
            if (resultCode == RESULT_OK && data != null
                    && data.getData() != null) {
                String report = pendingDiagnostics != null
                        ? pendingDiagnostics : Diagnostics.report(this);
                pendingDiagnostics = null;
                try {
                    OutputStream out = getContentResolver()
                            .openOutputStream(data.getData());
                    if (out == null) {
                        throw new java.io.IOException("no stream");
                    }
                    out.write(report.getBytes(StandardCharsets.UTF_8));
                    out.close();
                    say("Diagnostics saved.");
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
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        try {
            if (requestCode == REQ_EXPORT) {
                OutputStream out = getContentResolver().openOutputStream(uri);
                out.write(SystemExtras.exportBackup(this)
                        .getBytes(StandardCharsets.UTF_8));
                out.close();
                say("Backup saved.");
            } else if (requestCode == REQ_IMPORT) {
                InputStream in = getContentResolver().openInputStream(uri);
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                reader.close();
                say(SystemExtras.importBackup(this, sb.toString()));
            }
        } catch (Exception e) {
            say("Backup failed: " + e.getMessage());
        }
    }

    // ----------------------------------------------------------- themes

    private void showThemes() {
        title("Appearance",
                "Preset looks, a code-drawn animated background and "
                        + "the battery saver. No image assets, so Lite "
                        + "stays small and light.");
        section("Theme");
        int current = SystemExtras.themeIndex(this);
        for (int i = 0; i < SystemExtras.THEME_NAMES.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            View swatch = new View(this);
            swatch.setBackground(Ui.rounded(this,
                    SystemExtras.THEME_COLORS[i][2], 6));
            LinearLayout.LayoutParams swatchParams =
                    new LinearLayout.LayoutParams(
                            Ui.dp(this, 28), Ui.dp(this, 28));
            swatchParams.setMargins(0, 0, Ui.dp(this, 12), 0);
            row.addView(swatch, swatchParams);
            Button button = Ui.button(this,
                    (index == current ? "✓ " : "")
                            + SystemExtras.THEME_NAMES[i]);
            button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SystemExtras.applyTheme(ExtrasActivity.this, index);
                    if (rootFrame != null) {
                        rootFrame.setBackgroundColor(
                                SystemExtras.themeBackground(
                                        ExtrasActivity.this));
                    }
                    say("Theme applied. The accent colour is used "
                            + "across the app; the background applies "
                            + "here and in Settings.");
                    showMode();
                }
            });
            row.addView(button, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams p = wrap();
            p.setMargins(0, 0, 0, Ui.dp(this, 8));
            column.addView(row, p);
        }

        if (!Ui.isTv(this)) {
        section("Animated background");
        int bg = SystemExtras.animatedBackground(this);
        for (int i = 0; i < SystemExtras.BACKGROUND_NAMES.length; i++) {
            final int index = i;
            action((index == bg ? "✓ " : "")
                    + SystemExtras.BACKGROUND_NAMES[i],
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            SystemExtras.setAnimatedBackground(
                                    ExtrasActivity.this, index);
                            if (background != null) {
                                background.refresh();
                            }
                            showMode();
                        }
                    });
        }
        body("Drawn in code behind this screen. Battery saver "
                + "pauses it everywhere.");

        section("Battery saver");
        final boolean saver = Settings.batterySaver(this);
        action("Battery saver: " + (saver ? "On" : "Off"),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Settings.setBatterySaver(
                                ExtrasActivity.this, !saver);
                        if (background != null) {
                            background.refresh();
                        }
                        showMode();
                    }
                });
        body("Pauses animated backgrounds and new-video checks "
                + "and keeps thumbnails small. Playback quality you "
                + "chose by hand is never lowered.");
        body("App icon choices need alternate icon assets in the "
                + "manifest; they are listed as a hook rather than "
                + "faked here.");
        }
    }

    // ----------------------------------------------------------- update

    private void showUpdate() {
        String installed = SystemExtras.installedVersion(this);
        title("Updates",
                "Installed: " + (installed.isEmpty() ? "unknown" : installed)
                        + ". Checks the project releases on GitHub.");
        action("Check for updates", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                say("Checking…");
                SystemExtras.checkForUpdate(ExtrasActivity.this,
                        new InnerTube.Callback<SystemExtras.Release>() {
                            @Override
                            public void onResult(
                                    final SystemExtras.Release release) {
                                if (isFinishing() || isDestroyed()) { return; }
                                showRelease(release);
                            }

                            @Override
                            public void onError(String message) {
                                say(message);
                            }
                        });
            }
        });
    }

    private void showRelease(final SystemExtras.Release release) {
        section(release.newer
                ? "New version " + release.version
                : "You are up to date (" + release.version + ")");
        if (!release.notes.isEmpty()) {
            body(release.notes.length() > 1200
                    ? release.notes.substring(0, 1200) + "…"
                    : release.notes);
        }
        final boolean skipped = SystemExtras.updateSkipped(
                this, release.version);
        if (release.newer && skipped) {
            body("Version " + release.version + " is skipped. "
                    + "You can un-skip it below.");
        }
        final ProgressBar progressBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = wrap();
        progressParams.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        column.addView(progressBar, progressParams);
        final TextView progressText = Ui.text(this, "", 14,
                secondaryColor(), false);
        progressText.setVisibility(View.GONE);
        column.addView(progressText, wrap());
        if (release.installable) {
            action("Download and install " + release.version,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (!canInstallPackages()) {
                                requestInstallPermission();
                                return;
                            }
                            progressBar.setVisibility(View.VISIBLE);
                            progressText.setVisibility(View.VISIBLE);
                            progressBar.setProgress(0);
                            progressText.setText("Downloading… 0%");
                            SystemExtras.downloadAndInstall(
                                    ExtrasActivity.this, release,
                                    new SystemExtras.Progress() {
                                        @Override
                                        public void onProgress(int percent) {
                                            if (isFinishing()
                                                    || isDestroyed()) {
                                                return;
                                            }
                                            if (percent < 0) {
                                                progressBar.setProgress(100);
                                                progressText.setText(
                                                        "Opening installer…");
                                            } else {
                                                progressBar.setProgress(
                                                        percent);
                                                progressText.setText(
                                                        "Downloading… "
                                                                + percent
                                                                + "%");
                                            }
                                        }

                                        @Override
                                        public void onError(String message) {
                                            progressText.setText(message);
                                            say(message);
                                        }
                                    });
                        }
                    });
        } else if (release.newer) {
            body("This release has no Lite APK attached, so there "
                    + "is nothing safe to install from here. "
                    + "Open the release page to see what changed.");
        }
        if (!release.pageUrl.isEmpty()) {
            action("Open release page", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUrl(release.pageUrl);
                }
            });
        }
        if (release.newer && !skipped) {
            action("Skip this version", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SystemExtras.skipUpdate(ExtrasActivity.this,
                            release.version);
                    say("Version " + release.version + " skipped.");
                    showMode();
                }
            });
        }
        if (release.newer && skipped) {
            action("Un-skip this version", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SystemExtras.skipUpdate(ExtrasActivity.this, "");
                    say("Version " + release.version + " un-skipped.");
                    showMode();
                }
            });
        }
    }

    private boolean canInstallPackages() {
        return android.os.Build.VERSION.SDK_INT < 26
                || getPackageManager().canRequestPackageInstalls();
    }

    private void requestInstallPermission() {
        say("Allow Lite to install updates, then tap download again.");
        try {
            Intent intent = new Intent(
                    android.provider.Settings
                            .ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            say("Install permission is off for Lite in system settings.");
        }
    }

    // --------------------------------------------------------- recovery

    private void showRecovery() {
        title("Lite crashed last time",
                "Sorry about that. Continue normally, or clear the "
                        + "things that usually cause a repeat crash. "
                        + "Your account is not touched.");
        action("Continue normally", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemExtras.consumeCrashRecovery(ExtrasActivity.this);
                finish();
            }
        });
        action("Clear caches", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemExtras.clearCaches(ExtrasActivity.this);
                say("Caches cleared.");
            }
        });
        action("Reset settings to defaults", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirm("Reset settings",
                        "Settings go back to defaults. Account, "
                                + "history and downloads stay.",
                        new Runnable() {
                            @Override
                            public void run() {
                                SystemExtras.resetSettings(
                                        ExtrasActivity.this);
                                say("Settings reset. Restart Lite.");
                            }
                        });
            }
        });
        action("Copy diagnostics report", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager clipboard = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard == null) {
                    say("Copy is not available on this device.");
                    return;
                }
                clipboard.setPrimaryClip(ClipData.newPlainText(
                        "YouGlideTube Lite diagnostics",
                        Diagnostics.report(ExtrasActivity.this)));
                say("Diagnostics copied.");
            }
        });
        action("Save diagnostics report", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pendingDiagnostics = Diagnostics.report(
                        ExtrasActivity.this);
                if (Ui.isTv(ExtrasActivity.this)) {
                    saveDiagnosticsToDownloads();
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TITLE,
                        Diagnostics.reportFileName());
                try {
                    startActivityForResult(intent, REQ_DIAGNOSTICS_SAVE);
                } catch (Exception e) {
                    saveDiagnosticsToDownloads();
                }
            }
        });
        action("Share diagnostics report", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = Diagnostics.shareIntent(
                        ExtrasActivity.this,
                        Diagnostics.report(ExtrasActivity.this));
                if (intent != null) {
                    try {
                        startActivity(intent);
                        return;
                    } catch (Exception ignored) {
                    }
                }
                say("Could not share diagnostics.");
            }
        });
        section("Last crash");
        String report = Diagnostics.report(this);
        body(report.length() > 3000
                ? report.substring(report.length() - 3000) : report);
    }

    // ---------------------------------------------------------- support

    private void showSupport() {
        title("Support",
                "YouGlideTube Lite is free and open source, built by "
                        + "one developer. A star, a share or a good "
                        + "bug report all help.");
        for (final String[] link : SystemExtras.DONATION_LINKS) {
            action(link[0], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUrl(link[1]);
                }
            });
        }

        section("ListenBrainz scrobbling");
        String user = SystemExtras.scrobbleUser(this);
        boolean connected = SystemExtras.scrobbleConfigured(this)
                && !user.isEmpty();
        body(connected
                ? "Connected as " + user + ". Music you play can "
                        + "be scrobbled."
                : SystemExtras.scrobbleConfigured(this)
                        ? "A token is saved but not checked yet. "
                                + "Save and check it to connect."
                        : "Paste your token from listenbrainz.org → "
                                + "Settings → MusicBrainz ID / token. "
                                + "It stays on this device and out "
                                + "of backups.");
        final EditText tokenField = new EditText(this);
        tokenField.setHint("ListenBrainz token");
        tokenField.setSingleLine(true);
        tokenField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenField.setTextColor(textColor());
        tokenField.setHintTextColor(secondaryColor());
        tokenField.setBackground(Ui.focusableBackground(this,
                SystemExtras.themeSurface(this), 8));
        tokenField.setPadding(Ui.dp(this, 14), Ui.dp(this, 10),
                Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout.LayoutParams p = wrap();
        p.setMargins(0, 0, 0, Ui.dp(this, 8));
        column.addView(tokenField, p);
        action("Save and check token", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String token = tokenField.getText().toString().trim();
                if (token.isEmpty()) {
                    say("Paste your ListenBrainz token first.");
                    return;
                }
                // Validate before it counts as connected: keep the
                // previous token to restore if this one is refused.
                final String previous = getSharedPreferences(
                        "lite_prefs", MODE_PRIVATE)
                        .getString("listenbrainz_token", "");
                SystemExtras.setScrobbleToken(ExtrasActivity.this, token);
                say("Checking token…");
                SystemExtras.validateScrobbleToken(ExtrasActivity.this,
                        new InnerTube.Callback<String>() {
                            @Override
                            public void onResult(String name) {
                                if (isFinishing() || isDestroyed()) { return; }
                                say("ListenBrainz connected as " + name + ".");
                                showMode();
                            }

                            @Override
                            public void onError(String message) {
                                SystemExtras.setScrobbleToken(
                                        ExtrasActivity.this,
                                        previous == null ? "" : previous);
                                say(message);
                                showMode();
                            }
                        });
            }
        });
        if (SystemExtras.scrobbleConfigured(this)) {
            action("Disconnect ListenBrainz", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SystemExtras.setScrobbleToken(ExtrasActivity.this, "");
                    showMode();
                }
            });
        }
        body("Last.fm scrobbling lives in Music options and uses "
                + "your own API key and secret from last.fm/api.");
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            say("No browser found for that link.");
        }
    }

    // ------------------------------------------- animated background view

    /**
     * Code-drawn animated backgrounds (#81): drifting stars, slow
     * waves or falling petals on a plain Canvas — no image assets,
     * a few dozen shapes, paused by battery saver and whenever the
     * screen is not in front. Festival looks from the main app are
     * not copied; these are three quiet Lite-native motions.
     */
    static final class AnimatedBackground extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final float[] x = new float[48];
        private final float[] y = new float[48];
        private final float[] speed = new float[48];
        private final float[] size = new float[48];
        private boolean running;
        private long startedMs;

        AnimatedBackground(Context context) {
            super(context);
            Random random = new Random(42);
            for (int i = 0; i < x.length; i++) {
                x[i] = random.nextFloat();
                y[i] = random.nextFloat();
                speed[i] = 0.2f + random.nextFloat() * 0.8f;
                size[i] = 1.5f + random.nextFloat() * 3.5f;
            }
            setFocusable(false);
        }

        void start() {
            refresh();
        }

        void stop() {
            running = false;
            handler.removeCallbacks(tick);
        }

        void refresh() {
            stop();
            if (!Ui.isTv(getContext())
                    && Settings.animationsAllowed(getContext())
                    && SystemExtras.animationsAllowed(getContext())) {
                running = true;
                startedMs = System.currentTimeMillis();
                handler.post(tick);
            }
            invalidate();
        }

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running) {
                    return;
                }
                invalidate();
                handler.postDelayed(this, 50L);
            }
        };

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int kind = SystemExtras.animatedBackground(getContext());
            if (kind == 0 || SystemExtras.batterySaverOn(getContext())) {
                return;
            }
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float t = (System.currentTimeMillis() - startedMs) / 1000f;
            int accent = Ui.accent(getContext());
            if (kind == 2) {
                // Slow waves: three sine ribbons near the bottom.
                paint.setStyle(Paint.Style.STROKE);
                for (int band = 0; band < 3; band++) {
                    paint.setColor(withAlpha(accent, 26 + band * 18));
                    paint.setStrokeWidth(2f + band);
                    android.graphics.Path path = new android.graphics.Path();
                    for (float px = 0; px <= w; px += 24f) {
                        float py = h * (0.78f + band * 0.06f)
                                + (float) Math.sin(px / 140f + t * 0.5f
                                        + band) * 14f;
                        if (px == 0) {
                            path.moveTo(px, py);
                        } else {
                            path.lineTo(px, py);
                        }
                    }
                    canvas.drawPath(path, paint);
                }
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < x.length; i++) {
                float px;
                float py;
                if (kind == 3) {
                    // Falling petals: slow fall with a sideways sway.
                    py = ((y[i] + t * 0.015f * speed[i]) % 1f) * h;
                    px = x[i] * w
                            + (float) Math.sin(t * speed[i] + i) * 18f;
                    paint.setColor(withAlpha(accent, 70));
                    canvas.save();
                    canvas.rotate((t * 20f * speed[i] + i * 30) % 360f,
                            px, py);
                    canvas.drawOval(px - size[i] * 2, py - size[i],
                            px + size[i] * 2, py + size[i], paint);
                    canvas.restore();
                } else {
                    // Drifting stars: gentle rise, soft twinkle.
                    py = (1f - ((y[i] + t * 0.008f * speed[i]) % 1f)) * h;
                    px = x[i] * w;
                    int alpha = 60 + (int) (50
                            * (0.5 + 0.5 * Math.sin(t * speed[i] + i)));
                    paint.setColor(withAlpha(Color.WHITE, alpha));
                    canvas.drawCircle(px, py, size[i] * 0.6f, paint);
                }
            }
        }

        private int withAlpha(int color, int alpha) {
            return (alpha << 24) | (color & 0x00FFFFFF);
        }
    }
}
