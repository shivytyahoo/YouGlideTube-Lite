package io.github.shivytyahoo.youglidetube.lite;

import android.app.Activity;
import android.app.Application;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi;
import io.github.shivytyahoo.youglidetube.lite.core.Settings;
import io.github.shivytyahoo.youglidetube.lite.core.SystemExtras;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Earliest possible point: the crash handler is installed before any
 * activity exists, so even a startup crash lands in Diagnostics.
 */
public final class LiteApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Diagnostics.install(this);
        Diagnostics.log("App started");
        // Captured first so context-free readers (Http's proxy,
        // restricted mode, feed language) work from the first request.
        Settings.captureContext(this);
        InnerTube.setAppContext(this);
        DiscoveryApi.setAuth(Auth.get(this));
        if (SystemExtras.crashRecoveryNeeded(this)) {
            getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                    .putBoolean("offer_recovery", true).apply();
        }
        SystemExtras.armCrashWatch(this);
        applyThemeBackgrounds();
    }

    /**
     * Global theme background: every activity's window and decor are
     * painted with the preset/custom theme colour as it is created,
     * so no screen flashes the factory colour behind its content and
     * a theme change applies app-wide on the next screen opened.
     * Content roots keep their own backgrounds; screens that want the
     * theme on the root itself call Ui.applyThemeBackground(root).
     */
    private void applyThemeBackgrounds() {
        registerActivityLifecycleCallbacks(
                new ActivityLifecycleCallbacks() {
                    @Override
                    public void onActivityCreated(Activity activity,
                                                  Bundle state) {
                        paint(activity);
                    }

                    @Override
                    public void onActivityStarted(Activity activity) {
                    }

                    @Override
                    public void onActivityResumed(Activity activity) {
                        // Returning from Settings with a new theme:
                        // repaint the window behind this screen too.
                        paint(activity);
                    }

                    @Override
                    public void onActivityPaused(Activity activity) {
                    }

                    @Override
                    public void onActivityStopped(Activity activity) {
                    }

                    @Override
                    public void onActivitySaveInstanceState(
                            Activity activity, Bundle state) {
                    }

                    @Override
                    public void onActivityDestroyed(Activity activity) {
                    }
                });
    }

    private void paint(Activity activity) {
        if (activity == null || activity.getWindow() == null) {
            return;
        }
        int bg = Ui.background(activity);
        activity.getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        View decor = activity.getWindow().getDecorView();
        if (decor != null) {
            decor.setBackgroundColor(bg);
        }
        // Theme background on the content root too (every screen
        // except the video surfaces, which stay black).
        String name = activity.getClass().getSimpleName();
        if (!"WatchActivity".equals(name)
                && !"ShortsActivity".equals(name)) {
            View content = activity.findViewById(
                    android.R.id.content);
            if (content instanceof android.view.ViewGroup
                    && ((android.view.ViewGroup) content)
                            .getChildCount() > 0) {
                ((android.view.ViewGroup) content).getChildAt(0)
                        .setBackgroundColor(bg);
            }
        }
    }
}
