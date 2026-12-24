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

// Only top-level, retryable failures replace the dashboard with the waiting indicator.
final class PanelBrowser extends WebViewClient {
    private final WebView web;
    private final TextView status;
    private final Handler main = new Handler();
    private Uri home;
    private String target;
    private int delay = 3000;
    private boolean failed, networkLost, closed;
    private long loadStarted;
    private int disconnectedChecks;
    private final Runnable retry = this::retry;
    private final BroadcastReceiver network = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (online()) {
                if (networkLost || failed) schedule(500);
                networkLost = false;
            } else {
                networkLost = true;
                waiting();
            }
        }
    };
    PanelBrowser(WebView web, TextView status, String url) {
        this.web = web;
        this.status = status;
        home = Uri.parse(url);
        target = url;
        web.setWebViewClient(this);
        web.getContext().registerReceiver(network, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        main.postDelayed(health, 15000);
    }
    private boolean online() {
        return web.getContext().getSystemService(ConnectivityManager.class).getActiveNetwork() != null;
    }
    boolean allowed(Uri url) {
        return "https".equalsIgnoreCase(url.getScheme()) && home.getHost().equalsIgnoreCase(url.getHost())
                && url.getUserInfo() == null && (home.getPort() < 0 ? 443 : home.getPort()) == (url.getPort() < 0 ? 443 : url.getPort());
    }
    void home(String url) {
        home = Uri.parse(url);
        load(url);
    }
    void load(String url) {
        target = url;
        main.removeCallbacks(retry);
        delay = 3000;
        failed = false;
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
        main.removeCallbacks(retry);
        delay = 3000;
        target = current;
        web.reload();
    }

    @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return !allowed(request.getUrl());
    }
    @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
        if (allowed(Uri.parse(url))) target = url;
        loadStarted = SystemClock.elapsedRealtime();
        disconnectedChecks = 0;
        failed = false;
    }
    @Override public void onPageFinished(WebView view, String url) {
        if (!url.equals(target) || failed || !online()) return;
        main.removeCallbacks(retry);
        status.setVisibility(View.GONE);
        delay = 3000;
    }
    @Override public void onReceivedError(WebView view, WebResourceRequest r, WebResourceError error) {
        if (r.isForMainFrame() && allowed(r.getUrl()) && error.getErrorCode() != ERROR_FAILED_SSL_HANDSHAKE) waiting();
    }
    @Override public void onReceivedHttpError(WebView view, WebResourceRequest r, WebResourceResponse error) {
        int code = error.getStatusCode();
        if (r.isForMainFrame() && allowed(r.getUrl()) && (code == 408 || code == 429 || code >= 500)) waiting();
    }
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
        delay = Math.min(delay * 2, 60000);
        web.loadUrl(target);
    }
    // HA can lose its WebSocket after a successful HTTP load. Let its own reconnect run first.
    private final Runnable health = new Runnable() {
        @Override public void run() {
            if (closed) return;
            if (online() && !failed && SystemClock.elapsedRealtime() - loadStarted > 15000) {
                web.evaluateJavascript("(function(){var h=document.querySelector('home-assistant');return !!(h && h.hass && h.hass.connected === false)})()", result -> {
                    if (closed) return;
                    disconnectedChecks = "true".equals(result) ? disconnectedChecks + 1 : 0;
                    if (disconnectedChecks >= 2) waiting();
                });
            }
            main.postDelayed(this, 15000);
        }
    };
    void close() {
        closed = true;
        web.getContext().unregisterReceiver(network);
        main.removeCallbacksAndMessages(null);
    }
}
