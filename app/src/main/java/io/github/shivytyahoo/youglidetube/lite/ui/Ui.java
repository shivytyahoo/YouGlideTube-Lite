package io.github.shivytyahoo.youglidetube.lite.ui;

import android.app.Activity;
import android.app.Dialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.shivytyahoo.youglidetube.lite.core.Settings;

/**
 * Hand-written design system for the code-built UI. Everything is drawn
 * in code — colours, gradients, rounded corners, rings, ripples — so the
 * look costs zero asset bytes.
 *
 * Palette: deep blue-black background, layered slate surfaces, soft
 * off-white text, muted blue-grey secondary text, one accent (user
 * changeable in Settings, red by default). Radii: 14dp cards, 22dp pill
 * buttons/chips, 20dp dialogs. Type: 22/17/15/13/12sp scale, medium
 * weight via sans-serif-medium where it exists. Focus on TV is
 * impossible to miss: accent ring on cards, filled accent pill on
 * buttons, plus a slight scale on the focused card.
 */
public final class Ui {

    public static final int BG = 0xFF0A0C12;
    public static final int SURFACE = 0xFF151922;
    public static final int SURFACE_LIGHT = 0xFF202633;
    public static final int BORDER = 0xFF2A3247;
    public static final int TEXT = 0xFFF4F6FB;
    public static final int TEXT_SECONDARY = 0xFF9AA6BC;
    public static final int ACCENT = 0xFFFF0033;

    // Design tokens: one spacing/radius scale for every screen, so
    // cards, chips, buttons and dialogs line up everywhere.
    // Compile-time constants: zero APK size cost, zero assets.
    public static final int SPACE_XS = 4;
    public static final int SPACE_S = 8;
    public static final int SPACE_M = 12;
    public static final int SPACE_L = 16;
    public static final int SPACE_XL = 24;
    public static final int RADIUS_S = 8;
    public static final int RADIUS_CARD = 14;
    public static final int RADIUS_DIALOG = 20;
    public static final int RADIUS_PILL = 22;
    public static final int FOCUS_RING_DP = 3;

    private Ui() {
    }

    public static boolean isTv(Context context) {
        UiModeManager manager =
                (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
        if (manager != null
                && manager.getCurrentModeType()
                        == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        // Some TV boxes/projectors report normal UI mode; leanback
        // feature or a non-touchscreen device still means remote-first.
        android.content.pm.PackageManager pm = context.getPackageManager();
        return pm != null && (pm.hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_LEANBACK)
                || !pm.hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_TOUCHSCREEN));
    }

    public static int dp(Context context, float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics());
    }

    /** True while the activity can still own a window. */
    public static boolean isAlive(Activity activity) {
        return activity != null && !activity.isFinishing()
                && !activity.isDestroyed();
    }

    /**
     * Cap a dialog window to maxDp (and to the screen minus a
     * margin), centred. Height wraps content but never exceeds the
     * screen minus 64dp: once laid out, an over-tall window is
     * shrunk to that cap, which lets a scrollable option area
     * (ScrollView/ListView, see {@link #scrollableOptions}) take
     * the remaining height and scroll instead of clipping options
     * off-screen on short landscape/TV viewports.
     */
    public static void capDialogWidth(Activity activity, Dialog dialog,
                                      int maxDp) {
        if (activity == null || dialog == null
                || dialog.getWindow() == null) {
            return;
        }
        int screenWidth = activity.getResources().getDisplayMetrics()
                .widthPixels;
        int width = Math.min(dp(activity, maxDp),
                screenWidth - dp(activity, 32));
        if (width > 0) {
            applyDialogSize(activity, dialog, width);
        }
    }

    /** Width + height cap + centring shared by safeShow/capDialogWidth. */
    private static void applyDialogSize(final Activity activity,
                                        final Dialog dialog, final int width) {
        if (dialog.getWindow() == null) {
            return;
        }
        dialog.getWindow().setLayout(width,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dialog.getWindow().setGravity(Gravity.CENTER);
        final View decor = dialog.getWindow().getDecorView();
        decor.post(new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing() || dialog.getWindow() == null) {
                    return;
                }
                int maxHeight = activity.getResources()
                        .getDisplayMetrics().heightPixels - dp(activity, 64);
                if (maxHeight > 0 && decor.getHeight() > maxHeight) {
                    dialog.getWindow().setLayout(width, maxHeight);
                    dialog.getWindow().setGravity(Gravity.CENTER);
                }
            }
        });
    }

    /**
     * Wrap a dialog option area so it scrolls within maxHeightDp
     * instead of pushing the dialog past the screen. The ScrollView
     * itself is not focusable (D-pad focus goes to the options);
     * callers with a ListView do not need this, the list scrolls.
     */
    public static ScrollView scrollableOptions(Context context, View content,
                                               int maxHeightDp) {
        final int maxHeight = dp(context, maxHeightDp);
        ScrollView scroll = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int capped = MeasureSpec.makeMeasureSpec(maxHeight,
                        MeasureSpec.AT_MOST);
                super.onMeasure(widthSpec,
                        MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
                                && MeasureSpec.getSize(heightSpec) < maxHeight
                                ? heightSpec : capped);
            }
        };
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(true);
        if (content != null) {
            scroll.addView(content, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return scroll;
    }

    /**
     * First real control under root, depth-first. Scroll containers
     * are containers, not controls: a bare ScrollView/
     * HorizontalScrollView taking initial focus shows no visible
     * selection on TV and swallows the first D-pad presses, so they
     * (and other plain containers) are skipped in favour of their
     * focusable children. Lists/grids count as controls.
     */
    public static View firstFocusable(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE
                || !root.isEnabled()) {
            return null;
        }
        if (root instanceof AbsListView
                && ((AbsListView) root).getCount() == 0) {
            // An empty list shows no selection: not a focus stop.
            return null;
        }
        if (root instanceof ViewGroup
                && !(root instanceof AbsListView)) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = firstFocusable(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
            // A focusable container with no focusable child (e.g. a
            // focusable description panel) is still a valid stop,
            // unless it is a scroll container.
            if (root.isFocusable()
                    && !(root instanceof ScrollView)
                    && !(root instanceof HorizontalScrollView)) {
                return root;
            }
            return null;
        }
        return root.isFocusable() ? root : null;
    }

    /** Selected descendant (isSelected), depth-first, or null. */
    public static View selectedFocusable(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root.isSelected() && root.isFocusable() && root.isEnabled()
                && !(root instanceof ScrollView)
                && !(root instanceof HorizontalScrollView)) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = selectedFocusable(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Focus target after layout and scroll it into view inside any
     * scrollable ancestor. Posted, because at show() time the dialog
     * has not laid out and a selected row far down a list is not
     * yet positioned; the caller may also setSelection() right
     * after safeShow returns, which this post then honours.
     */
    public static void focusAndScroll(final View target) {
        if (target == null) {
            return;
        }
        target.post(new Runnable() {
            @Override
            public void run() {
                if (!target.isShown() || !target.isEnabled()
                        || !target.isAttachedToWindow()) {
                    // Content changed while this was queued; land
                    // on the first real control instead of nowhere.
                    View parent = target.getParent() instanceof View
                            ? (View) target.getParent() : null;
                    View first = parent == null ? null
                            : firstFocusable(parent);
                    if (first != null && first != target) {
                        first.requestFocus();
                    }
                    return;
                }
                if (target instanceof AbsListView) {
                    AbsListView list = (AbsListView) target;
                    int selected = list.getSelectedItemPosition();
                    if (selected >= 0) {
                        list.setSelection(selected);
                    }
                }
                target.requestFocus();
                target.post(new Runnable() {
                    @Override
                    public void run() {
                        android.graphics.Rect rect =
                                new android.graphics.Rect(0, 0,
                                        target.getWidth(),
                                        target.getHeight());
                        target.requestRectangleOnScreen(rect, false);
                    }
                });
            }
        });
    }

    /**
     * Show a dialog only if its activity is still alive. Async results
     * (network callbacks posted to the main Handler) can land after the
     * user has left the screen; calling Dialog.show() then throws
     * WindowManager.BadTokenException and crashes the app (seen in
     * 0.2.0 diagnostics). Every dialog in the app goes through here.
     *
     * @return true if the dialog was shown
     */
    public static boolean safeShow(Activity activity, Dialog dialog) {
        if (!isAlive(activity) || dialog == null || dialog.isShowing()) {
            return false;
        }
        try {
            dialog.show();
            // Sheets/dialogs fit their content, capped to the screen.
            // TV landscape gets real width (options/labels were
            // squeezed into a 380dp slab): min(screen - 96dp, 720dp),
            // leaving overscan-safe margins. Height is capped at
            // screen - 64dp by applyDialogSize. Callers may tighten
            // further with capDialogWidth.
            android.util.DisplayMetrics metrics =
                    activity.getResources().getDisplayMetrics();
            boolean landscape = metrics.widthPixels > metrics.heightPixels;
            int width;
            if (isTv(activity) && landscape) {
                width = Math.min(metrics.widthPixels - dp(activity, 96),
                        dp(activity, 720));
            } else if (isTv(activity)) {
                width = Math.min(metrics.widthPixels - dp(activity, 64),
                        dp(activity, 560));
            } else {
                width = Math.min(metrics.widthPixels - dp(activity, 32),
                        dp(activity, landscape ? 380 : 440));
            }
            if (width > 0) {
                applyDialogSize(activity, dialog, width);
            }
            // TV: a dialog must open with visible focus on the
            // current selection when there is one (posted so a
            // caller's setSelection/requestFocus right after this
            // call is honoured and scrolled into view), otherwise
            // on the first real control, never a bare scroll view.
            if (dialog.getWindow() != null) {
                final View decor = dialog.getWindow().getDecorView();
                decor.post(new Runnable() {
                    @Override
                    public void run() {
                        View selected = selectedFocusable(decor);
                        if (selected != null) {
                            focusAndScroll(selected);
                            return;
                        }
                        View focused = decor.findFocus();
                        if (focused != null
                                && !(focused instanceof ScrollView)
                                && !(focused instanceof HorizontalScrollView)) {
                            // Caller pre-focused a control: make
                            // sure it is scrolled into view, not
                            // sitting invisible below the fold.
                            focusAndScroll(focused);
                            return;
                        }
                        View first = firstFocusable(decor);
                        if (first != null) {
                            focusAndScroll(first);
                        }
                    }
                });
            }
            return true;
        } catch (android.view.WindowManager.BadTokenException e) {
            return false;
        }
    }

    /** Dismiss that tolerates an already-dead window. */
    public static void safeDismiss(Dialog dialog) {
        if (dialog == null) {
            return;
        }
        try {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (IllegalArgumentException ignored) {
            // Window already gone with its activity; nothing to dismiss.
        }
    }

    /**
     * Toast from any callback: dropped if the activity is gone, and
     * shown with the application context so a finishing activity's
     * window token is never involved.
     */
    public static void safeToast(Activity activity, String message,
                                 int duration) {
        if (!isAlive(activity) || message == null) {
            return;
        }
        android.widget.Toast.makeText(activity.getApplicationContext(),
                message, duration).show();
    }

    /**
     * Text colour on top of the accent fill. The Mono theme accent
     * is white, so near-white text on a focused button/chip was
     * white-on-white and invisible.
     */
    public static int onAccentText(Context context) {
        int accent = accent(context);
        double luminance = (0.299 * Color.red(accent)
                + 0.587 * Color.green(accent)
                + 0.114 * Color.blue(accent)) / 255.0;
        return luminance > 0.6 ? 0xFF111111 : TEXT;
    }

    public static int accent(Context context) {
        return Settings.accentColor(context);
    }

    /**
     * Theme background in force: the preset/custom colour once the
     * user has picked one, the factory {@link #BG} before that, so
     * the shipped look never changes on its own. Screens should paint
     * their root with this (or {@link #applyThemeBackground}) instead
     * of the BG constant so themes reach them.
     */
    public static int background(Context context) {
        return context == null ? BG
                : Settings.themeBackground(context, BG);
    }

    /** Theme surface in force, same fallback rule as the background. */
    public static int surface(Context context) {
        return context == null ? SURFACE
                : Settings.themeSurface(context, SURFACE);
    }

    /** Raised surface: the theme surface lifted toward white. */
    public static int surfaceLight(Context context) {
        int surface = surface(context);
        return surface == SURFACE ? SURFACE_LIGHT : lighten(surface);
    }

    /**
     * Paint a screen root (and, for an activity, its window) with the
     * theme background. This is the one call every screen needs for
     * preset/custom themes to apply globally; LiteApp already paints
     * every activity's decor, this covers the content root itself.
     */
    public static void applyThemeBackground(View root) {
        if (root != null) {
            root.setBackgroundColor(background(root.getContext()));
        }
    }

    public static void applyThemeBackground(Activity activity) {
        if (activity == null || activity.getWindow() == null) {
            return;
        }
        int bg = background(activity);
        activity.getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        View content = activity.findViewById(android.R.id.content);
        if (content != null) {
            content.setBackgroundColor(bg);
        }
    }

    /**
     * The user's chosen system font. The factory choice keeps the
     * shipped look exactly (sans-serif, medium for bold); any other
     * family is used for both weights, bold via the style flag.
     */
    public static Typeface typeface(Context context, boolean bold) {
        if (context == null || Settings.fontIndex(context) == 0) {
            return bold
                    ? Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    : Typeface.create("sans-serif", Typeface.NORMAL);
        }
        return Typeface.create(Settings.fontFamily(context),
                bold ? Typeface.BOLD : Typeface.NORMAL);
    }

    /** Apply the chosen font to a text view built outside {@link #text}. */
    public static void applyFont(TextView view, boolean bold) {
        if (view != null) {
            view.setTypeface(typeface(view.getContext(), bold));
        }
    }

    public static TextView text(Context context, String value, float sp, int color,
                                boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        view.setTypeface(typeface(context, bold));
        view.setLineSpacing(0, 1.12f);
        return view;
    }

    /** Selector ring drawn over the selected card/row in grids and lists. */
    public static GradientDrawable focusRing(Context context) {
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.RECTANGLE);
        ring.setColor(0x14FFFFFF);
        ring.setStroke(dp(context, FOCUS_RING_DP), accent(context));
        ring.setCornerRadius(dp(context, RADIUS_CARD));
        return ring;
    }

    /** ~12% toward white, alpha kept: the shared top-light tint. */
    private static int lighten(int color) {
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        return Color.argb(Color.alpha(color),
                r + (255 - r) / 8, g + (255 - g) / 8, b + (255 - b) / 8);
    }

    private static GradientDrawable pill(Context context, int color,
                                         boolean bordered) {
        // Subtle top light, same hue family: flat colour if transparent.
        GradientDrawable drawable = color == Color.TRANSPARENT
                ? new GradientDrawable()
                : new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{lighten(color), color});
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, RADIUS_PILL));
        if (bordered) {
            drawable.setStroke(dp(context, 1), BORDER);
        }
        return drawable;
    }

    /** Button background: accent pill when focused, quiet bordered pill else. */
    public static android.graphics.drawable.Drawable buttonBackground(
            Context context) {
        GradientDrawable focused = pill(context, accent(context), false);
        GradientDrawable normal = pill(context, surfaceLight(context), true);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[0], normal);
        if (Build.VERSION.SDK_INT >= 21 && !isTv(context)) {
            return new RippleDrawable(
                    ColorStateList.valueOf(0x33FFFFFF), states, null);
        }
        return states;
    }

    /** Rail item: accent pill focused, lighter pill selected, plain else. */
    public static StateListDrawable railBackground(Context context,
                                                   boolean selected) {
        GradientDrawable focused = pill(context, accent(context), false);
        GradientDrawable normal = pill(context,
                selected ? surfaceLight(context) : Color.TRANSPARENT,
                selected);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[0], normal);
        return states;
    }

    public static GradientDrawable rounded(Context context, int color,
                                           float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    /**
     * Focusable row/card background: accent ring + lighter fill when
     * D-pad focused, so focus is impossible to miss on TV. Rows that
     * used a plain rounded() background had invisible focus.
     */
    public static StateListDrawable focusableBackground(
            Context context, int normalColor, float radiusDp) {
        // Focused fill must differ from the normal fill, or only the
        // ring shows and low-contrast rows look unfocused on TV.
        int focusedColor = normalColor == SURFACE_LIGHT
                || normalColor == surfaceLight(context)
                ? BORDER : surfaceLight(context);
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setColor(focusedColor);
        focused.setCornerRadius(dp(context, radiusDp));
        focused.setStroke(dp(context, FOCUS_RING_DP), accent(context));
        GradientDrawable selected = new GradientDrawable();
        selected.setShape(GradientDrawable.RECTANGLE);
        selected.setColor(focusedColor);
        selected.setCornerRadius(dp(context, radiusDp));
        selected.setStroke(dp(context, 1), BORDER);
        GradientDrawable disabled = rounded(context, surface(context), radiusDp);
        GradientDrawable normal = rounded(context, normalColor, radiusDp);
        StateListDrawable states = new StateListDrawable();
        // Focus first: a focused+selected row must show the ring.
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{android.R.attr.state_selected}, selected);
        states.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        states.addState(new int[0], normal);
        return states;
    }

    /**
     * Chip background with a focus ring that survives the active
     * state: focused chips get a white ring whether active or not
     * (refreshing sort chips used to overwrite the focused state).
     */
    public static StateListDrawable chipBackground(
            Context context, boolean active) {
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setColor(active ? accent(context) : surfaceLight(context));
        focused.setCornerRadius(dp(context, 999));
        focused.setStroke(dp(context, FOCUS_RING_DP), Color.WHITE);
        // Selected mirrors active, so a caller refreshing chips via
        // setSelected() (without rebuilding backgrounds) stays right.
        GradientDrawable selected = rounded(context, accent(context), 999);
        GradientDrawable normal = rounded(context,
                active ? accent(context) : surface(context), 999);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{android.R.attr.state_selected}, selected);
        states.addState(new int[0], normal);
        return states;
    }

    /**
     * A ready-made chip using chipBackground: focusable for D-pad,
     * selected mirrors active, white text on the accent when active.
     * Prefer this over hand-rolling chip TextViews so every chip row
     * keeps the same focus ring and active look.
     */
    public static TextView chip(Context context, String label,
                                boolean active) {
        TextView chip = text(context, label == null ? "" : label, 13,
                Color.WHITE, true);
        chip.setTextColor(new ColorStateList(
                new int[][]{
                        {android.R.attr.state_focused,
                                android.R.attr.state_selected},
                        {android.R.attr.state_selected},
                        new int[0]},
                new int[]{onAccentText(context), onAccentText(context),
                        Color.WHITE}));
        chip.setBackground(chipBackground(context, active));
        chip.setSelected(active);
        chip.setFocusable(true);
        chip.setClickable(true);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(context, 14), dp(context, 7),
                dp(context, 14), dp(context, 7));
        return chip;
    }

    /** Refresh a chip made by {@link #chip} (or any chipBackground view). */
    public static void setChipActive(TextView chip, boolean active) {
        if (chip == null) {
            return;
        }
        chip.setBackground(chipBackground(chip.getContext(), active));
        chip.setSelected(active);
    }

    /** Card surface: layered slate with a hairline border. */
    public static GradientDrawable cardBackground(Context context) {
        int surface = surface(context);
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{surface == SURFACE ? 0xFF1A202E
                        : lighten(surface), surface});
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(dp(context, RADIUS_CARD));
        drawable.setStroke(dp(context, 1), BORDER);
        return drawable;
    }

    /** Dialog sheet: deep surface, big radius, hairline border. */
    public static GradientDrawable dialogBackground(Context context) {
        int surface = surface(context);
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                surface == SURFACE
                        ? new int[]{0xFF1C2231, 0xFF12161F}
                        : new int[]{lighten(surface), surface});
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(dp(context, RADIUS_DIALOG));
        drawable.setStroke(dp(context, 1), BORDER);
        return drawable;
    }

    /** Clips a view (thumbnail/avatar) to rounded corners in code. */
    public static void clipRounded(final View view, final float radiusDp) {
        if (Build.VERSION.SDK_INT < 21) {
            return;
        }
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                int radius = dp(v.getContext(), radiusDp);
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }

    public static void clipCircle(final View view) {
        if (Build.VERSION.SDK_INT < 21) {
            return;
        }
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        view.setClipToOutline(true);
    }

    /** Cheap fade-in; no GPU-heavy effects. */
    public static void fadeIn(View view) {
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(220).start();
    }

    /** Hand-drawn glyph as a drawable, for compound button icons. */
    public static android.graphics.drawable.Drawable glyphDrawable(
            final Context context, final int icon, final int color,
            final float sizeDp) {
        return new android.graphics.drawable.Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                paint.setColor(color);
                textPaint.setColor(color);
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setFakeBoldText(true);
            }

            @Override
            public void draw(Canvas canvas) {
                android.graphics.Rect b = getBounds();
                IconButton.drawGlyph(canvas, icon, b.centerX(), b.centerY(),
                        Math.min(b.width(), b.height()) * 0.42f,
                        paint, textPaint);
            }

            @Override
            public int getIntrinsicWidth() {
                return dp(context, sizeDp);
            }

            @Override
            public int getIntrinsicHeight() {
                return dp(context, sizeDp);
            }

            @Override
            public void setAlpha(int alpha) {
                paint.setAlpha(alpha);
                textPaint.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter filter) {
                paint.setColorFilter(filter);
                textPaint.setColorFilter(filter);
            }

            @Override
            public int getOpacity() {
                return android.graphics.PixelFormat.TRANSLUCENT;
            }
        };
    }

    /** Pill button with a pretty glyph before its label. */
    public static Button buttonWithIcon(Context context, String label,
                                        int icon) {
        Button button = button(context, label);
        StateListDrawable glyph = new StateListDrawable();
        glyph.addState(new int[]{android.R.attr.state_focused},
                glyphDrawable(context, icon, onAccentText(context), 18));
        glyph.addState(new int[]{android.R.attr.state_pressed},
                glyphDrawable(context, icon, onAccentText(context), 18));
        glyph.addState(new int[0],
                glyphDrawable(context, icon, TEXT, 18));
        button.setCompoundDrawablesWithIntrinsicBounds(glyph, null, null, null);
        button.setCompoundDrawablePadding(dp(context, 7));
        button.setPadding(dp(context, 12), dp(context, 8),
                dp(context, 14), dp(context, 8));
        return button;
    }

    public static Button button(Context context, String label) {
        Button button = new Button(context);
        button.setText(label);
        button.setTextColor(new ColorStateList(
                new int[][]{
                        {android.R.attr.state_focused},
                        {android.R.attr.state_pressed},
                        new int[0]},
                new int[]{onAccentText(context), onAccentText(context),
                        TEXT}));
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        button.setTypeface(typeface(context, true));
        // One line always: a squeezed button must never wrap letter by letter.
        button.setSingleLine(true);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setAllCaps(false);
        button.setBackground(buttonBackground(context));
        button.setFocusable(true);
        button.setGravity(Gravity.CENTER);
        int padH = dp(context, 14);
        int padV = dp(context, 8);
        button.setPadding(padH, padV, padH, padV);
        button.setMinHeight(dp(context, 40));
        if (Build.VERSION.SDK_INT >= 21) {
            button.setElevation(dp(context, 2));
            button.setStateListAnimator(null);
        }
        return button;
    }

    /**
     * Seek bar at official-app proportions: a thin 3dp (TV 4dp) track
     * centred inside a taller touch target, lighter buffered portion,
     * accent progress, 13dp (TV 16dp) thumb with a white ring. The layer
     * heights are pinned explicitly — without that the LayerDrawable
     * stretches each layer to the SeekBar's full height and the track
     * renders as a thick slab. Focus (D-pad) gets a soft rounded halo
     * behind the track so the focused state is unmissable on TV.
     */
    public static void styleSeekBar(Context context, SeekBar seekBar) {
        int accent = accent(context);
        boolean tv = isTv(context);
        int trackHeight = dp(context, 4);
        GradientDrawable track = seekLayer(context, 0x73FFFFFF, trackHeight);
        GradientDrawable buffered = seekLayer(context, 0xB3FFFFFF, trackHeight);
        GradientDrawable progress = seekLayer(context, accent, trackHeight);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        track,
                        new android.graphics.drawable.ClipDrawable(buffered,
                                Gravity.START,
                                android.graphics.drawable.ClipDrawable.HORIZONTAL),
                        new android.graphics.drawable.ClipDrawable(progress,
                                Gravity.START,
                                android.graphics.drawable.ClipDrawable.HORIZONTAL)});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.secondaryProgress);
        layers.setId(2, android.R.id.progress);
        for (int i = 0; i < 3; i++) {
            layers.setLayerHeight(i, trackHeight);
            layers.setLayerGravity(i, Gravity.CENTER_VERTICAL);
        }
        seekBar.setProgressDrawable(layers);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(accent);
        thumb.setStroke(dp(context, 1.5f), Color.WHITE);
        int thumbSize = dp(context, tv ? 16 : 13);
        thumb.setSize(thumbSize, thumbSize);
        seekBar.setThumb(thumb);
        seekBar.setSplitTrack(false);
        seekBar.setMinHeight(0);
        seekBar.setMinimumHeight(0);
        seekBar.setPadding(dp(context, 2), 0, dp(context, 2), 0);
        GradientDrawable halo = new GradientDrawable();
        halo.setShape(GradientDrawable.RECTANGLE);
        halo.setColor(0x2EFFFFFF);
        halo.setCornerRadius(dp(context, 8));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, halo);
        background.addState(new int[]{android.R.attr.state_pressed}, halo);
        background.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        seekBar.setBackground(background);
    }

    private static GradientDrawable seekLayer(Context context, int color,
                                              int heightPx) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(heightPx / 2f);
        drawable.setSize(0, heightPx);
        return drawable;
    }

    public static ColorDrawable color(int color) {
        return new ColorDrawable(color);
    }

    /**
     * Skeleton placeholder: two soft bars pulsing by alpha only. One
     * runnable, no bitmaps — cheap on low-RAM devices.
     */
    public static final class SkeletonView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float phase;

        public SkeletonView(Context context) {
            super(context);
            paint.setColor(surfaceLight(context));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            phase += 0.04f;
            if (phase > 1f) {
                phase = 0f;
            }
            paint.setAlpha(110 + (int) (70 * Math.sin(phase * Math.PI * 2)));
            int width = getWidth();
            int height = getHeight();
            float radius = dp(getContext(), 12);
            canvas.drawRoundRect(0, 0, width, height * 0.62f, radius, radius, paint);
            canvas.drawRoundRect(0, height * 0.68f, width * 0.85f,
                    height * 0.80f, radius / 2, radius / 2, paint);
            canvas.drawRoundRect(0, height * 0.85f, width * 0.55f,
                    height * 0.97f, radius / 2, radius / 2, paint);
            if (getVisibility() == VISIBLE) {
                postInvalidateDelayed(50);
            }
        }
    }

    /**
     * Edge-to-edge safety: pads a screen root by the status/navigation bar
     * insets (added to its existing padding) so nothing hides behind the
     * system bars in portrait or landscape. On TV the insets are zero and
     * the overscan-safe margins already in the layout stand.
     */
    public static void applySystemBarInsets(final View root) {
        final int baseLeft = root.getPaddingLeft();
        final int baseTop = root.getPaddingTop();
        final int baseRight = root.getPaddingRight();
        final int baseBottom = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                v.setPadding(baseLeft + insets.getSystemWindowInsetLeft(),
                        baseTop + insets.getSystemWindowInsetTop(),
                        baseRight + insets.getSystemWindowInsetRight(),
                        baseBottom + insets.getSystemWindowInsetBottom());
                return insets;
            }
        });
        root.requestApplyInsets();
    }


    /** Unwrap google.com/url?q=... redirects to the real destination. */
    public static String unwrapUrl(String url) {
        if (url == null) {
            return "";
        }
        String value = url.trim();
        try {
            android.net.Uri uri = android.net.Uri.parse(value);
            String host = uri.getHost();
            if (host != null && host.contains("google.")
                    && "/url".equals(uri.getPath())) {
                String target = uri.getQueryParameter("q");
                if (target == null || target.isEmpty()) {
                    target = uri.getQueryParameter("url");
                }
                if (target != null && !target.isEmpty()) {
                    return target;
                }
            }
        } catch (Exception ignored) {
        }
        return value;
    }

    /** Short display for a URL: domain + first path segment. */
    public static String shortUrl(String url) {
        String value = unwrapUrl(url);
        try {
            android.net.Uri uri = android.net.Uri.parse(value);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return value;
            }
            if (host.startsWith("www.")) {
                host = host.substring(4);
            }
            String path = uri.getPath();
            if (path != null && path.length() > 1) {
                String first = path.split("/")[1];
                if (!first.isEmpty()) {
                    return host + "/" + first;
                }
            }
            return host;
        } catch (Exception ignored) {
            return value;
        }
    }

    /**
     * Clean linkified text: raw URLs (query-string walls) display as
     * short domains, tappable to the unwrapped destination.
     */
    public static void setCleanLinks(final TextView view, String text) {
        if (text == null) {
            view.setText("");
            return;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("https?://[^\\s<>\"]+").matcher(text);
        android.text.SpannableStringBuilder builder =
                new android.text.SpannableStringBuilder();
        int last = 0;
        while (matcher.find()) {
            String raw = matcher.group();
            String trimmed = raw.replaceAll("[).,;]+$", "");
            builder.append(text.substring(last, matcher.start()));
            final String target = unwrapUrl(trimmed);
            int start = builder.length();
            builder.append(shortUrl(trimmed));
            builder.setSpan(new android.text.style.ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    try {
                        widget.getContext().startActivity(
                                new android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(target)));
                    } catch (Exception ignored) {
                    }
                }

                @Override
                public void updateDrawState(android.text.TextPaint ds) {
                    ds.setColor(0xFF6CB2F5);
                    ds.setUnderlineText(false);
                }
            }, start, builder.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            builder.append(raw.substring(trimmed.length()));
            last = matcher.end();
        }
        builder.append(text.substring(last));
        view.setText(builder);
        view.setMovementMethod(
                android.text.method.LinkMovementMethod.getInstance());
        view.setHighlightColor(0x336CB2F5);
    }

    public static String formatTime(long ms) {
        if (ms < 0) {
            ms = 0;
        }
        long totalSeconds = ms / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%d:%02d", minutes, seconds);
    }
}
