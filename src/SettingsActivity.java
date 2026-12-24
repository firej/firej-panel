package org.firej.kabinet;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.RadioGroup;
import java.util.Locale;

public class SettingsActivity extends Activity {
    private PanelSettings settings;
    private RadioGroup sensitivity;
    private int dayStart, nightStart;

    private EditText field(int id) { return findViewById(id); }
    private String text(int id) { return field(id).getText().toString().trim(); }
    private CheckBox check(int id) { return findViewById(id); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setShowWhenLocked(!getSystemService(KeyguardManager.class).isKeyguardSecure());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.settings);
        settings = new PanelSettings(this);
        sensitivity = findViewById(R.id.sensitivity);
        dayStart = state == null ? settings.dayStart() : state.getInt("day");
        nightStart = state == null ? settings.nightStart() : state.getInt("night");
        if (state == null) {
            field(R.id.start_url).setText(settings.startUrl());
            field(R.id.seconds).setText(String.valueOf(settings.seconds()));
            field(R.id.day_brightness).setText(String.valueOf(settings.dayBrightness()));
            field(R.id.night_brightness).setText(String.valueOf(settings.nightBrightness()));
            field(R.id.night_seconds).setText(String.valueOf(settings.nightSeconds()));
            check(R.id.system_brightness).setChecked(settings.systemBrightness());
            check(R.id.smooth_sleep).setChecked(settings.smoothSleep());
            check(R.id.boot).setChecked(settings.boot());
            check(R.id.schedule).setChecked(settings.schedule());
            check(R.id.mqtt).setChecked(settings.mqttEnabled());
            field(R.id.broker).setText(settings.broker());
            field(R.id.mqtt_user).setText(settings.user());
            field(R.id.mqtt_password).setText(settings.password());
            switch (settings.sensitivity()) {
                case LOW: sensitivity.check(R.id.low); break;
                case HIGH: sensitivity.check(R.id.high); break;
                default: sensitivity.check(R.id.normal);
            }
        }
        android.widget.TextView topic = findViewById(R.id.topic);
        topic.setText("Топик планшета   firej-panel/" + PanelMqtt.deviceId(this));
        CheckBox system = check(R.id.system_brightness);
        system.setOnCheckedChangeListener((box, enabled) -> showProfileBrightness(!enabled));
        showProfileBrightness(!system.isChecked());
        bindGroup(R.id.schedule, R.id.night_fields);
        bindGroup(R.id.mqtt, R.id.mqtt_fields);
        bindTime(true);
        bindTime(false);
        findViewById(R.id.diagnostics).setOnClickListener(v ->
                startActivity(new Intent(this, DiagnosticsActivity.class)));
        findViewById(R.id.reload).setOnClickListener(v -> {
            setResult(RESULT_OK);
            finish();
        });
        findViewById(R.id.cancel).setOnClickListener(v -> finish());
        findViewById(R.id.save).setOnClickListener(v -> save());
    }

    private void showProfileBrightness(boolean show) {
        int visibility = show ? View.VISIBLE : View.GONE;
        findViewById(R.id.day_brightness_label).setVisibility(visibility);
        field(R.id.day_brightness).setVisibility(visibility);
        findViewById(R.id.night_brightness_label).setVisibility(visibility);
        field(R.id.night_brightness).setVisibility(visibility);
    }

    private void bindGroup(int toggle, int group) {
        CheckBox box = check(toggle);
        View fields = findViewById(group);
        fields.setVisibility(box.isChecked() ? View.VISIBLE : View.GONE);
        box.setOnCheckedChangeListener((v, enabled) -> fields.setVisibility(enabled ? View.VISIBLE : View.GONE));
    }

    private void bindTime(boolean day) {
        int value = day ? dayStart : nightStart;
        Button button = findViewById(day ? R.id.day_start : R.id.night_start);
        button.setText(String.format(Locale.getDefault(), "%s с %02d:%02d", day ? "День" : "Ночь", value / 60, value % 60));
        button.setOnClickListener(v -> new TimePickerDialog(this, (picker, h, m) -> {
            if (day) dayStart = h * 60 + m; else nightStart = h * 60 + m;
            bindTime(day);
        }, value / 60, value % 60, true).show());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("day", dayStart);
        state.putInt("night", nightStart);
    }

    private int positive(int id, int max) {
        try {
            int value = Integer.parseInt(text(id));
            if (value >= 1 && value <= max) return value;
        } catch (NumberFormatException ignored) {}
        error(id, max == 100 ? "Введите яркость от 1 до 100%" : "Введите целое число секунд больше нуля");
        return 0;
    }

    private void error(int id, String message) {
        field(id).requestFocus();
        field(id).setError(message);
    }

    private void save() {
        String url = text(R.id.start_url);
        if (!PanelSettings.validUrl(url)) {
            error(R.id.start_url, "Введите полный HTTPS-адрес");
            return;
        }
        int seconds = positive(R.id.seconds, Integer.MAX_VALUE);
        if (seconds == 0) return;
        boolean system = check(R.id.system_brightness).isChecked();
        int brightness = system ? settings.dayBrightness() : positive(R.id.day_brightness, 100);
        if (brightness == 0) return;
        boolean schedule = check(R.id.schedule).isChecked();
        if (schedule && dayStart == nightStart) {
            android.widget.Toast.makeText(this, "Выберите разное время начала дня и ночи", 1).show();
            return;
        }
        int nightBrightness = schedule && !system ? positive(R.id.night_brightness, 100) : settings.nightBrightness();
        if (nightBrightness == 0) return;
        int nightSeconds = schedule ? positive(R.id.night_seconds, Integer.MAX_VALUE) : settings.nightSeconds();
        if (nightSeconds == 0) return;
        boolean mqtt = check(R.id.mqtt).isChecked();
        String broker = text(R.id.broker);
        if (mqtt) {
            try { PanelMqtt.serverUri(broker); }
            catch (IllegalArgumentException e) {
                error(R.id.broker, "Введите адрес брокера, например mqtt://192.168.1.10:1883");
                return;
            }
        }
        PanelSettings.Sensitivity level = PanelSettings.Sensitivity.NORMAL;
        int checked = sensitivity.getCheckedRadioButtonId();
        if (checked == R.id.low) level = PanelSettings.Sensitivity.LOW;
        if (checked == R.id.high) level = PanelSettings.Sensitivity.HIGH;
        settings.save(url, seconds, level, check(R.id.boot).isChecked(), schedule, dayStart, nightStart,
                brightness, nightBrightness, nightSeconds, system, check(R.id.smooth_sleep).isChecked(), mqtt, broker, text(R.id.mqtt_user),
                field(R.id.mqtt_password).getText().toString());
        finish();
    }
}
