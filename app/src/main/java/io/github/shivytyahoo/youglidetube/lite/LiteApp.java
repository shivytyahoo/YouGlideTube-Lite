package io.github.shivytyahoo.youglidetube.lite;

import android.app.Application;

import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.DiscoveryApi;
import io.github.shivytyahoo.youglidetube.lite.core.SystemExtras;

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
        InnerTube.setAppContext(this);
        DiscoveryApi.setAuth(Auth.get(this));
        if (SystemExtras.crashRecoveryNeeded(this)) {
            getSharedPreferences("lite_prefs", MODE_PRIVATE).edit()
                    .putBoolean("offer_recovery", true).apply();
        }
        SystemExtras.armCrashWatch(this);
    }
}
