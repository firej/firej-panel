package org.firej.kabinet;

import java.util.ArrayDeque;

// Main-thread only. Attribute a wake to the first recent request, once Android confirms it.
final class WakeHistory {
    enum Cause {
        CAMERA("camera", "Фронтальная камера"),
        NOTIFY("mqtt_notify", "MQTT · уведомление"),
        SCREEN("mqtt_screen", "MQTT · включение"),
        PAGE("mqtt_page", "MQTT · страница"),
        SYSTEM("system", "Android");

        final String key, label;
        Cause(String key, String label) { this.key = key; this.label = label; }
    }

    static final class Entry {
        final Cause cause;
        final long time, started;
        long duration = -1;

        Entry(Cause cause, long time, long started) {
            this.cause = cause;
            this.time = time;
            this.started = started;
        }
    }

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private Entry active;
    private Cause pending;
    private long expires;

    Iterable<Entry> entries() { return entries; }
    Entry latest() { return entries.peekFirst(); }

    void requested(Cause cause, long now) {
        if (pending == null || now >= expires) {
            pending = cause;
            expires = now + 5000;
        }
    }

    Entry screenOn(long now, long wallTime) {
        Cause cause = pending != null && now < expires ? pending : Cause.SYSTEM;
        pending = null;
        active = new Entry(cause, wallTime, now);
        entries.addFirst(active);
        if (entries.size() > 12) entries.removeLast();
        return active;
    }

    void screenOff(long now) {
        if (active != null) active.duration = now - active.started;
        stop();
    }

    void stop() {
        active = null;
        pending = null;
    }
}
