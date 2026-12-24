package org.firej.kabinet;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.format.DateUtils;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class DiagnosticsActivity extends Activity implements SensorEventListener {
    private SensorManager sensors;
    private TextView light;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setShowWhenLocked(!getSystemService(KeyguardManager.class).isKeyguardSecure());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.diagnostics);
        findViewById(R.id.done).setOnClickListener(v -> finish());
        PanelApplication app = (PanelApplication) getApplication();
        LinearLayout readings = findViewById(R.id.readings);
        LinearLayout history = findViewById(R.id.history);
        if (getResources().getConfiguration().screenWidthDp >= 800) {
            ((LinearLayout) findViewById(R.id.columns)).setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -2, 1);
            left.setMarginEnd(Math.round(16 * getResources().getDisplayMetrics().density));
            readings.setLayoutParams(left);
            history.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        }
        row(readings, "Home Assistant", app.browserStatus);
        row(readings, "MQTT", app.mqttStatus);
        row(readings, "Камера", app.cameraStatus);
        row(readings, "Повторные запуски", "Камера " + app.cameraRetries + "  ·  WebView " + app.rendererRestarts);
        row(readings, "Подключение", network());
        battery(readings);
        sensors = getSystemService(SensorManager.class);
        light = row(readings, "Освещённость", null);
        PanelSettings settings = new PanelSettings(this);
        row(readings, "Таймер экрана", (settings.night() ? "Ночь" : "День") + "  ·  " + settings.idleSeconds() + " с");
        row(readings, "Время работы", elapsed(SystemClock.elapsedRealtime() - app.started));
        SimpleDateFormat format = new SimpleDateFormat("dd.MM  HH:mm:ss", Locale.getDefault());
        if (app.wakes.latest() == null) row(history, "С запуска панели", "Нет событий");
        for (WakeHistory.Entry entry : app.wakes.entries()) {
            String duration = entry.duration < 0 ? "" : "  ·  " + elapsed(entry.duration);
            row(history, format.format(new Date(entry.time)), entry.cause.label + duration);
        }
    }

    private static String elapsed(long ms) { return DateUtils.formatElapsedTime(ms / 1000); }

    private TextView row(LinearLayout parent, String key, String value) {
        View row = getLayoutInflater().inflate(R.layout.diagnostic_row, parent, false);
        ((TextView) row.findViewById(R.id.key)).setText(key);
        TextView field = row.findViewById(R.id.value);
        field.setText(value == null ? "Нет данных" : value);
        parent.addView(row);
        return field;
    }

    private String network() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = manager.getNetworkCapabilities(manager.getActiveNetwork());
        if (caps == null) return "Нет сети";
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi" : "Другая сеть";
    }

    private void battery(LinearLayout readings) {
        Intent status = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) return;
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
        int temp = status.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        if (level >= 0 && scale > 0) {
            String power = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0 ? "от батареи" : "от сети";
            row(readings, "Заряд", Math.round(level * 100f / scale) + "%  ·  " + power);
        }
        if (temp != Integer.MIN_VALUE) row(readings, "Температура батареи", temp / 10f + " °C");
    }

    @Override protected void onResume() {
        super.onResume();
        Sensor sensor = sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (sensor == null || !sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL))
            light.setText("Датчик недоступен");
    }

    @Override public void onSensorChanged(SensorEvent event) {
        light.setText(Math.round(event.values[0]) + " лк");
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override protected void onPause() {
        sensors.unregisterListener(this);
        super.onPause();
    }
}
