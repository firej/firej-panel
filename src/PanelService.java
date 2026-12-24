package org.firej.kabinet;

import android.app.*;
import android.app.admin.DevicePolicyManager;
import android.content.*;
import android.os.*;
import android.util.Log;

public class PanelService extends Service {
    static final String UPDATE = "org.firej.kabinet.UPDATE";
    static final String INTERNAL_PERMISSION = "org.firej.kabinet.INTERNAL";
    private PanelMqtt mqtt;
    private boolean night;
    private long holdUntil;
    private PanelApplication panel;
    private ScreenTimer timer;
    private PanelSettings settings;
    private final Handler main = new Handler();
    private PowerManager power;
    private PowerManager.WakeLock cpu;
    private MotionCamera camera;
    private boolean ready, stopped;
    private long ignoreMotionUntil;
    private long lastMotion;

    private final Runnable sleep = () -> {
        if (!ready || !power.isInteractive()) return;
        DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
        if (!policy.isAdminActive(new ComponentName(this, ScreenAdmin.class))) {
            timer.disable();
            return;
        }
        ignoreMotionUntil = SystemClock.elapsedRealtime() + 1800;
        Log.i("KabinetPanel", "Turning screen off");
        policy.lockNow();
    };

    private void resetTimer() {
        timer.interact();
        scheduleSleep();
    }

    private void scheduleSleep() {
        boolean awake = power.isInteractive();
        camera.setSensitivity(awake ? PanelSettings.Sensitivity.NORMAL : settings.sensitivity());
        if (ready && awake) timer.configure(settings.idleSeconds() * 1000L, holdUntil, settings.smoothSleep(), sleep);
        else timer.disable();
    }

    private final BroadcastReceiver display = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                if (mqtt != null) {
                    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
                    if (level >= 0 && scale > 0) mqtt.state("battery", String.valueOf(Math.round(level * 100f / scale)));
                    mqtt.state("plugged", intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ? "ON" : "OFF");
                    int temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                    if (temperature != Integer.MIN_VALUE) mqtt.state("temperature", String.valueOf(temperature / 10f));
                }
                return;
            }
            if (!Intent.ACTION_SCREEN_ON.equals(action) && !Intent.ACTION_SCREEN_OFF.equals(action)) {
                if (night != settings.night()) {
                    night = settings.night();
                    scheduleSleep();
                    publishDisplay();
                }
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                panel.setNotice(null);
                panel.wakes.screenOff(now);
            } else {
                WakeHistory.Entry event = panel.wakes.screenOn(now, System.currentTimeMillis());
                if (mqtt != null) mqtt.state("wake_reason", event.cause.key);
            }
            publishDisplay();
            ignoreMotionUntil = SystemClock.elapsedRealtime() + 1800;
            resetTimer();
            Log.i("KabinetPanel", intent.getAction());
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        settings = new PanelSettings(this);
        panel = (PanelApplication) getApplication();
        timer = panel.screenTimer;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("panel", "Датчик движения",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "panel")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("firej-panel")
                .setContentText("Фронтальная камера отслеживает движение для включения экрана")
                .setOngoing(true).build());
        power = getSystemService(PowerManager.class);
        cpu = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KabinetPanel:motion");
        cpu.acquire();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        night = settings.night();
        if (settings.mqttEnabled()) {
            mqtt = new PanelMqtt(this, settings, (command, payload) -> main.post(() -> command(command, payload)));
            publishDisplay();
            if (panel.wakes.latest() != null) mqtt.state("wake_reason", panel.wakes.latest().cause.key);
        }
        registerReceiver(display, filter);
        camera = new MotionCamera(new MotionCamera.Listener() {
            @Override public void onMotion() { main.post(PanelService.this::motion); }
            @Override public void onCameraReady(boolean value) {
                main.post(() -> { if (!stopped) { ready = value; resetTimer(); } });
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void motion() {
        if (stopped || !ready || SystemClock.elapsedRealtime() < ignoreMotionUntil) return;
        lastMotion = SystemClock.elapsedRealtime();
        if (!power.isInteractive()) Log.i("KabinetPanel", "Camera motion: waking screen");
        wake(WakeHistory.Cause.CAMERA);
    }

    @SuppressWarnings("deprecation")
    private void wake(WakeHistory.Cause cause) {
        if (!power.isInteractive()) {
            panel.wakes.requested(cause, SystemClock.elapsedRealtime());
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "KabinetPanel:approach").acquire(2500);
            startActivity(new Intent(this, PanelActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        resetTimer();
    }

    private void publishDisplay() {
        if (mqtt == null) return;
        mqtt.state("screen", power.isInteractive() ? "ON" : "OFF");
        if (!settings.systemBrightness()) mqtt.state("brightness", String.valueOf(settings.brightness()));
    }

    private void command(String command, String payload) {
        if (stopped) return;
        Intent update = new Intent(UPDATE).setPackage(getPackageName());
        switch (command) {
            case "screen":
                if ("ON".equals(payload)) wake(WakeHistory.Cause.SCREEN);
                if ("OFF".equals(payload)) {
                    holdUntil = 0;
                    sleep.run();
                }
                return;
            case "brightness":
                if (settings.systemBrightness()) return;
                int percent;
                try { percent = Integer.parseInt(payload); }
                catch (NumberFormatException e) { return; }
                if (percent < 1 || percent > 100) return;
                settings.setBrightness(percent);
                publishDisplay();
                break;
            case "reload":
                if (!"PRESS".equals(payload)) return;
                update.putExtra("reload", true);
                break;
            case "notify":
                PanelNotice notice = PanelNotice.parse(payload, SystemClock.elapsedRealtime());
                if (notice == null) return;
                panel.setNotice(notice);
                wake(WakeHistory.Cause.NOTIFY);
                update.putExtra("notice", true);
                break;
            case "page":
                // Accept dashboard paths only. The WebView also checks the final HTTPS origin.
                if (!payload.startsWith("/") || payload.startsWith("//") || payload.contains("\\")) return;
                try {
                    java.net.URI url = java.net.URI.create(settings.startUrl()).resolve(payload);
                    update.putExtra("page", url.toASCIIString());
                } catch (IllegalArgumentException e) { return; }
                holdUntil = SystemClock.elapsedRealtime() + 30000;
                wake(WakeHistory.Cause.PAGE);
                break;
            default: return;
        }
        sendBroadcast(update, INTERNAL_PERMISSION);
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        resetTimer();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        stopped = true;
        panel.mqttStatus = mqtt == null ? "Выключен" : mqtt.status;
        panel.cameraStatus = ready ? "Получает кадры" : "Ожидание кадров";
        panel.cameraRetries += camera.retries();
        panel.wakes.stop();
        timer.disable();
        panel.setNotice(null);
        if (mqtt != null) mqtt.close();
        unregisterReceiver(display);
        main.removeCallbacksAndMessages(null);
        camera.close();
        cpu.release();
        super.onDestroy();
    }
    @Override protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        long now = SystemClock.elapsedRealtime();
        out.println("Idle time (s): " + settings.idleSeconds());
        out.println("Display profile: " + (settings.night() ? "night" : "day") + ", " + (settings.systemBrightness() ? "Android" : settings.brightness() + "%"));
        out.println("MQTT: " + (mqtt == null ? "disabled" : mqtt.status + ", " + mqtt.base));
        out.println("Wake sensitivity: " + settings.sensitivity());
        out.println("Camera ready: " + ready);
        out.println(camera.diagnostics());
        out.println("Last motion (ms ago): " + (lastMotion == 0 ? "none" : now - lastMotion));
        WakeHistory.Entry wake = panel.wakes.latest();
        out.println("Last wake: " + (wake == null ? "none" : wake.cause.key));
        long sleepAt = timer.deadline();
        out.println("Screen-off timer (ms remaining): " + (sleepAt == 0 ? "inactive" : sleepAt - now));
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
