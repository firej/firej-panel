package org.firej.kabinet;

import android.Manifest;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.Context;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.os.Handler;
import android.os.SystemClock;
import android.widget.TextView;
import android.widget.EditText;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.net.Uri;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebView;

public class PanelActivity extends Activity {
    private static final int SETTINGS_REQUEST = 2;
    private PanelSettings settings;
    private Uri startPage;
    private WebView web;
    private PanelBrowser browser;
    private ScreenDimmer dimmer;
    private ScreenTimer timer;
    private PanelApplication app;
    private View noticeBanner;
    private final Runnable expireNotice = this::renderNotice;
    private final Handler main = new Handler();
    private boolean temporaryPage;
    private final Runnable goHome = () -> {
        temporaryPage = false;
        browser.load(startPage.toString());
    };
    private final BroadcastReceiver update = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            dimmer.applyBrightness();
            if (!PanelService.UPDATE.equals(intent.getAction())) return;
            if (intent.getBooleanExtra("notice", false)) renderNotice();
            if (intent.getBooleanExtra("reload", false)) browser.reload();
            String url = intent.getStringExtra("page");
            if (url != null && browser.allowed(Uri.parse(url))) {
                temporaryPage = true;
                main.removeCallbacks(goHome);
                browser.load(url);
                main.postDelayed(goHome, 30000);
            }
        }
    };
    private boolean askedForCamera;
    private boolean askedForAdmin;
    private boolean monitoring;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setShowWhenLocked(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        settings = new PanelSettings(this);
        if (settings.startUrl().isEmpty()) {
            setContentView(R.layout.setup);
            EditText field = findViewById(R.id.setup_url);
            findViewById(R.id.open_panel).setOnClickListener(v -> {
                String url = field.getText().toString().trim();
                if (!PanelSettings.validUrl(url)) {
                    field.setError("Введите полный HTTPS-адрес");
                    field.requestFocus();
                    return;
                }
                settings.setStartUrl(url);
                recreate();
            });
            return;
        }
        startPage = Uri.parse(settings.startUrl());
        FrameLayout panel = new FrameLayout(this);
        app = (PanelApplication) getApplication();
        timer = app.screenTimer;
        dimmer = new ScreenDimmer(getWindow(), panel, settings);
        createWebView(panel);
        TextView status = new TextView(this);
        status.setText("Жду Home Assistant…");
        status.setContentDescription("Жду Home Assistant");
        status.setPadding(dp(16), dp(10), dp(16), dp(10));
        status.setBackgroundColor(0xEE202124);
        status.setTextColor(0xFFFFFFFF);
        status.setVisibility(View.GONE);
        panel.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        browser = new PanelBrowser(web, status, startPage.toString(), () -> createWebView(panel));
        IntentFilter filter = new IntentFilter(PanelService.UPDATE);
        filter.addAction(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(update, filter, PanelService.INTERNAL_PERMISSION, null);
        ImageButton button = new ImageButton(this);
        button.setContentDescription("Настройки панели");
        button.setImageResource(R.drawable.settings_icon);
        button.setBackgroundResource(R.drawable.settings_button);
        button.setOnClickListener(v -> {
            app.browserStatus = browser.waitingForServer() ? "Ожидание сервера" : "Страница открыта";
            app.rendererRestarts = browser.rendererRestarts();
            app.cameraStatus = app.mqttStatus = null;
            stopMonitoring();
            startActivityForResult(new Intent(this, SettingsActivity.class), SETTINGS_REQUEST);
        });
        int size = dp(48);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(size, size, Gravity.END | Gravity.BOTTOM);
        position.setMarginEnd(dp(8));
        position.bottomMargin = dp(8);
        panel.addView(button, position);
        noticeBanner = getLayoutInflater().inflate(R.layout.notice, panel, false);
        noticeBanner.findViewById(R.id.notice_close).setOnClickListener(v -> {
            app.setNotice(null);
            renderNotice();
        });
        panel.addView(noticeBanner);
        setContentView(panel);
        if (state == null || state.getBoolean("temporary") || !startPage.toString().equals(state.getString("startPage"))
                || web.restoreState(state) == null) browser.load(startPage.toString());
    }

    private WebView createWebView(FrameLayout panel) {
        if (web != null) {
            panel.removeView(web);
            web.destroy();
        }
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        panel.addView(web, 0);
        return web;
    }

    private void renderNotice() {
        main.removeCallbacks(expireNotice);
        PanelNotice notice = app.notice();
        long now = SystemClock.elapsedRealtime();
        if (notice == null || notice.expiresAt <= now) {
            if (notice != null) app.setNotice(null);
            noticeBanner.setVisibility(View.GONE);
            return;
        }
        TextView title = noticeBanner.findViewById(R.id.notice_title);
        TextView message = noticeBanner.findViewById(R.id.notice_message);
        title.setText(notice.title);
        title.setVisibility(notice.title.isEmpty() ? View.GONE : View.VISIBLE);
        message.setText(notice.message);
        noticeBanner.setVisibility(View.VISIBLE);
        main.postDelayed(expireNotice, notice.expiresAt - now);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SETTINGS_REQUEST && resultCode == RESULT_OK) browser.reload();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immersive();
    }

    @Override public void onResume() {
        super.onResume();
        if (web == null) return;
        timer.interact();
        timer.observe(dimmer);
        renderNotice();
        String url = settings.startUrl();
        if (!url.equals(startPage.toString())) {
            startPage = Uri.parse(url);
            web.stopLoading();
            main.removeCallbacks(goHome);
            temporaryPage = false;
            browser.home(url);
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!askedForCamera) {
                askedForCamera = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
            }
            return;
        }
        DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
        ComponentName admin = new ComponentName(this, ScreenAdmin.class);
        if (!policy.isAdminActive(admin)) {
            if (!askedForAdmin) {
                askedForAdmin = true;
                startActivity(new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_reason)));
            }
            return;
        }
        monitoring = true;
        startForegroundService(new Intent(this, PanelService.class));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (monitoring && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            timer.interact();
        }
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onPause() {
        if (timer != null) {
            timer.observe(null);
            dimmer.pause();
        }
        super.onPause();
    }

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        stopMonitoring();
    }

    private void stopMonitoring() {
        monitoring = false;
        stopService(new Intent(this, PanelService.class));
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else { stopMonitoring(); super.onBackPressed(); }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (web == null) return;
        state.putString("startPage", startPage.toString());
        state.putBoolean("temporary", temporaryPage);
        web.saveState(state);
    }
    @Override public void dump(String prefix, java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        super.dump(prefix, fd, out, args);
        if (web == null) return;
        Uri page = Uri.parse(web.getUrl() == null ? "" : web.getUrl());
        out.println(prefix + "Panel path: " + page.getPath());
        out.println(prefix + "Temporary page: " + temporaryPage);
        out.println(prefix + "Waiting for Home Assistant: " + browser.waitingForServer());
        out.println(prefix + "WebView restarts: " + browser.rendererRestarts());
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (web != null) {
            unregisterReceiver(update);
            browser.close();
            ((android.view.ViewGroup) web.getParent()).removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
