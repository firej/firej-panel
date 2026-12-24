package org.firej.kabinet;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.webkit.*;
import android.widget.TextView;
import java.util.function.Supplier;

// Only top-level, retryable failures replace the dashboard with the waiting indicator.
final class PanelBrowser extends WebViewClient {
    private WebView web;
    private final Context context;
    private final Supplier<WebView> replaceView;
    private final TextView status;
    private final Handler main = new Handler();
    private Uri home;
    private String target;
    private int delay = 3000;
    private boolean failed, networkLost, closed;
    private long loadStarted;
    private int disconnectedChecks, navigation, rendererRestarts;
    private final Runnable retry = this::retry;
    private final BroadcastReceiver network = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (closed) return;
            if (online()) {
                if (networkLost) schedule(500);
                networkLost = false;
            } else {
                if (!failed) remember(web.getUrl());
                networkLost = true;
                waiting();
            }
        }
    };
    PanelBrowser(WebView web, TextView status, String url, Supplier<WebView> replaceView) {
        this.web = web;
        this.context = web.getContext();
        this.replaceView = replaceView;
        this.status = status;
        home = Uri.parse(url);
        target = url;
        web.setWebViewClient(this);
        context.registerReceiver(network, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        main.postDelayed(health, 15000);
    }
    private boolean online() {
        return context.getSystemService(ConnectivityManager.class).getActiveNetwork() != null;
    }
    boolean allowed(Uri url) {
        return "https".equalsIgnoreCase(url.getScheme()) && home.getHost().equalsIgnoreCase(url.getHost())
                && url.getUserInfo() == null && (home.getPort() < 0 ? 443 : home.getPort()) == (url.getPort() < 0 ? 443 : url.getPort());
    }
    void home(String url) {
        home = Uri.parse(url);
        load(url);
    }
    private void remember(String url) {
        if (url != null && allowed(Uri.parse(url))) target = url;
    }
    private void navigating() {
        navigation++;
        disconnectedChecks = 0;
        loadStarted = SystemClock.elapsedRealtime();
        failed = false;
        main.removeCallbacks(retry);
    }
    void load(String url) {
        target = url;
        navigating();
        delay = 3000;
        web.loadUrl(url);
    }
    void reload() {
        // Home Assistant can change the current URL without starting a new page load.
        String current = web.getUrl();
        if (current == null || !allowed(Uri.parse(current))) {
            load(target);
            return;
        }
        if (failed) {
            load(current);
            return;
        }
        navigating();
        delay = 3000;
        target = current;
        web.reload();
    }

    @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return !allowed(request.getUrl());
    }
    @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
        if (closed || view != web) return;
        remember(url);
        navigating();
    }
    @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
        // History API navigation in a dashboard need not start a new document.
        if (!closed && view == web && !failed) remember(url);
    }
    @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        if (!closed && view == web) {
            navigation++;
            rendererRestarts++;
            web = replaceView.get();
            web.setWebViewClient(this);
            waiting();
        }
        return true;
    }
    @Override public void onPageFinished(WebView view, String url) {
        if (closed || view != web || !url.equals(target) || failed || !online()) return;
        main.removeCallbacks(retry);
        status.setVisibility(View.GONE);
    }
    @Override public void onReceivedError(WebView view, WebResourceRequest r, WebResourceError error) {
        if (!closed && view == web && r.isForMainFrame() && allowed(r.getUrl())
                && error.getErrorCode() != ERROR_FAILED_SSL_HANDSHAKE) waiting();
    }
    @Override public void onReceivedHttpError(WebView view, WebResourceRequest r, WebResourceResponse error) {
        int code = error.getStatusCode();
        if (!closed && view == web && r.isForMainFrame() && allowed(r.getUrl())
                && (code == 408 || code == 429 || code >= 500)) waiting();
    }
    int rendererRestarts() { return rendererRestarts; }
    boolean waitingForServer() { return status.getVisibility() == View.VISIBLE; }
    private void waiting() {
        failed = true;
        status.setVisibility(View.VISIBLE);
        if (online()) schedule(delay);
    }
    private void schedule(int ms) {
        main.removeCallbacks(retry);
        main.postDelayed(retry, ms);
    }
    private void retry() {
        if (closed || !online()) return;
        navigating();
        delay = Math.min(delay * 2, 60000);
        web.loadUrl(target);
    }
    // Restrict recovery to the HA application shell. Leave sign-in and other sites alone.
    static final String HEALTH_CHECK = "(function(){"
            + "if(/^\\/(auth|onboarding)(\\/|$)/.test(location.pathname)"
            + "||document.querySelector('ha-authorize,ha-onboarding,input[type=password]'))return false;"
            + "var h=document.querySelector('home-assistant');"
            + "if(!h)return !!document.querySelector('ha-launch-screen,#ha-launch-screen');"
            + "return !h.hass||h.hass.connected===false;})()";

    private final Runnable health = new Runnable() {
        @Override public void run() {
            if (closed) return;
            if (online() && !failed && SystemClock.elapsedRealtime() - loadStarted >= 15000) {
                int page = navigation;
                web.evaluateJavascript(HEALTH_CHECK, result -> {
                    if (closed || failed || page != navigation) return;
                    remember(web.getUrl());
                    disconnectedChecks = "true".equals(result) ? disconnectedChecks + 1 : 0;
                    if (disconnectedChecks == 0) delay = 3000;
                    if (disconnectedChecks >= 2) waiting();
                });
            }
            main.postDelayed(this, 15000);
        }
    };
    void close() {
        closed = true;
        context.unregisterReceiver(network);
        main.removeCallbacksAndMessages(null);
    }
}
