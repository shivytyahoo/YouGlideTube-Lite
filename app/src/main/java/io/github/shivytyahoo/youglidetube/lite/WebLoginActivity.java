package io.github.shivytyahoo.youglidetube.lite;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import io.github.shivytyahoo.youglidetube.lite.core.Auth;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import io.github.shivytyahoo.youglidetube.lite.core.InnerTube;
import io.github.shivytyahoo.youglidetube.lite.ui.Ui;

/**
 * Web login: Google sign-in on Google's own page in a WebView (a system
 * component, no size cost). Once YouTube's cookies show a completed
 * session the cookie is stored encrypted and the WebView's own cookie
 * store is wiped, so the stored cookie is the only copy. The WebView
 * user agent drops the "; wv" marker Google refuses sign-in from —
 * the same method the main app uses.
 */
public final class WebLoginActivity extends Activity {

    private static final String YOUTUBE_URL = "https://www.youtube.com";
    private static final String LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube"
                    + "&continue=https://www.youtube.com/";

    private WebView webView;
    private ProgressBar progressBar;
    private boolean completed;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Diagnostics.install(this);
        Diagnostics.log("Web sign-in opened");
        try {
            buildWebView();
        } catch (Throwable error) {
            // No WebView provider on this device, or it failed to start:
            // say so plainly instead of crashing.
            Diagnostics.log("Web sign-in could not start: " + error);
            showUnavailable(error);
        }
    }

    private void showUnavailable(Throwable error) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(android.view.Gravity.CENTER);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 32);
        root.setPadding(pad, pad, pad, pad);
        TextView message = Ui.text(this,
                "Web sign-in is not available on this device.\n"
                        + "Please use TV code sign-in instead.\n\n"
                        + "(" + error.getClass().getSimpleName() + ")",
                16, Ui.TEXT, false);
        message.setGravity(android.view.Gravity.CENTER);
        root.addView(message);
        Button close = Ui.button(this, "Close");
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        closeParams.setMargins(0, Ui.dp(this, 20), 0, 0);
        root.addView(close, closeParams);
        close.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                finish();
            }
        });
        setContentView(root);
        Ui.applySystemBarInsets(root);
        close.requestFocus();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void buildWebView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setAllowFileAccess(false);
        webView.getSettings().setAllowContentAccess(false);
        webView.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);
        webView.getSettings().setSupportMultipleWindows(false);
        String ua = webView.getSettings().getUserAgentString();
        if (ua != null) {
            webView.getSettings().setUserAgentString(ua.replace("; wv", ""));
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 1 && newProgress <= 99
                        ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                captureSessionIfSignedIn();
                // Single-page navigations do not always retrigger
                // onPageFinished, so keep polling the cookie store.
                view.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!completed) {
                            captureSessionIfSignedIn();
                        }
                    }
                }, 1500);
                view.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!completed) {
                            captureSessionIfSignedIn();
                        }
                    }
                }, 3500);
                view.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!completed) {
                            captureSessionIfSignedIn();
                        }
                    }
                }, 6000);
            }
        });
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        root.addView(progressBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 6));

        setContentView(root);
        Ui.applySystemBarInsets(root);
        // TV: the WebView must own D-pad focus from the first frame.
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        webView.requestFocus();
        webView.loadUrl(LOGIN_URL);
    }

    private void captureSessionIfSignedIn() {
        if (completed) {
            return;
        }
        String cookie = CookieManager.getInstance().getCookie(YOUTUBE_URL);
        if (cookie == null) {
            return;
        }
        // Session proof = SAPISID plus any of SID / HSID / LOGIN_INFO,
        // matched as exact cookie names: a substring test also fires
        // on __Secure-3PSAPISID / HSID inside other names and could
        // capture a half-finished session.
        boolean hasSession = hasCookie(cookie, "SAPISID")
                && (hasCookie(cookie, "SID") || hasCookie(cookie, "HSID")
                || hasCookie(cookie, "LOGIN_INFO"));
        if (!hasSession) {
            return;
        }
        completed = true;
        Diagnostics.log("Web sign-in succeeded, session stored");
        Auth auth = Auth.get(this);
        auth.onWebLogin(cookie);
        InnerTube.setAuth(auth);
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        WebStorage.getInstance().deleteAllData();
        setResult(RESULT_OK);
        finish();
    }

    /** Exact "name=value" cookie present with a non-empty value. */
    private static boolean hasCookie(String cookie, String name) {
        for (String part : cookie.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith(name + "=")
                    && trimmed.length() > name.length() + 1) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
        }
        super.onDestroy();
    }
}
