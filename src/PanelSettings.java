package org.firej.kabinet;

import android.content.Context;
import android.content.SharedPreferences;
import java.net.URI;

final class PanelSettings {
    static final int DEFAULT_SECONDS = 60;

    enum Sensitivity {
        LOW(60, 135), NORMAL(40, 90), HIGH(25, 60);

        final int movingPatches, strongMovement;
        Sensitivity(int movingPatches, int strongMovement) {
            this.movingPatches = movingPatches;
            this.strongMovement = strongMovement;
        }
    }

    private final SharedPreferences prefs;
    PanelSettings(Context context) {
        prefs = context.getSharedPreferences("panel", Context.MODE_PRIVATE);
    }
    String startUrl() { return prefs.getString("url", ""); }
    void setStartUrl(String url) { prefs.edit().putString("url", url).apply(); }
    static boolean validUrl(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && uri.getPort() != 0 && uri.getPort() <= 65535;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
    int seconds() { return prefs.getInt("seconds", DEFAULT_SECONDS); }
    Sensitivity sensitivity() {
        return Sensitivity.valueOf(prefs.getString("sensitivity", Sensitivity.NORMAL.name()));
    }
    boolean boot() { return prefs.getBoolean("boot", true); }
    boolean schedule() { return prefs.getBoolean("schedule", true); }
    boolean systemBrightness() { return prefs.getBoolean("systemBrightness", false); }
    boolean smoothSleep() { return prefs.getBoolean("smoothSleep", true); }
    int dayStart() { return prefs.getInt("dayStart", 7 * 60); }
    int nightStart() { return prefs.getInt("nightStart", 23 * 60); }
    int dayBrightness() { return prefs.getInt("dayBrightness", 70); }
    int nightBrightness() { return prefs.getInt("nightBrightness", 10); }
    int nightSeconds() { return prefs.getInt("nightSeconds", 20); }
    boolean night() {
        java.util.Calendar now = java.util.Calendar.getInstance();
        int minute = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE);
        int start = nightStart(), end = dayStart();
        return schedule() && (start < end ? minute >= start && minute < end : minute >= start || minute < end);
    }
    int idleSeconds() { return night() ? nightSeconds() : seconds(); }
    int brightness() { return night() ? nightBrightness() : dayBrightness(); }
    void setBrightness(int percent) {
        prefs.edit().putInt(night() ? "nightBrightness" : "dayBrightness", percent).apply();
    }
    boolean mqttEnabled() { return prefs.getBoolean("mqttEnabled", false); }
    String broker() { return prefs.getString("broker", ""); }
    String user() { return prefs.getString("mqttUser", ""); }
    String password() { return prefs.getString("mqttPassword", ""); }
    void save(String url, int seconds, Sensitivity sensitivity, boolean boot, boolean schedule,
              int dayStart, int nightStart, int dayBrightness, int nightBrightness, int nightSeconds,
              boolean systemBrightness, boolean smoothSleep, boolean mqtt, String broker, String user, String password) {
        prefs.edit().putString("url", url).putInt("seconds", seconds)
                .putString("sensitivity", sensitivity.name()).putBoolean("boot", boot)
                .putBoolean("systemBrightness", systemBrightness).putBoolean("smoothSleep", smoothSleep)
                .putBoolean("schedule", schedule).putInt("dayStart", dayStart).putInt("nightStart", nightStart)
                .putInt("dayBrightness", dayBrightness).putInt("nightBrightness", nightBrightness)
                .putInt("nightSeconds", nightSeconds).putBoolean("mqttEnabled", mqtt)
                .putString("broker", broker).putString("mqttUser", user).putString("mqttPassword", password).apply();
    }
}
