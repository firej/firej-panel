package org.firej.kabinet;

import android.os.Handler;
import android.os.SystemClock;

final class ScreenTimer {
    interface Display { void fade(long start, long end); }

    private final Handler main = new Handler();
    private Display display;
    private Runnable lock;
    private long activeSince, idleMs, holdUntil, noticeUntil, fadeAt, sleepAt;
    private boolean smooth, fading;
    private final Runnable beginFade = () -> {
        fading = true;
        notifyDisplay();
    };

    void observe(Display display) {
        this.display = display;
        notifyDisplay();
    }

    void configure(long idleMs, long holdUntil, boolean smooth, Runnable lock) {
        if (idleMs == this.idleMs && holdUntil == this.holdUntil && smooth == this.smooth && lock == this.lock) return;
        this.idleMs = idleMs;
        this.holdUntil = holdUntil;
        this.smooth = smooth;
        this.lock = lock;
        schedule();
    }

    void interact() {
        activeSince = SystemClock.elapsedRealtime();
        schedule();
    }

    long deadline() { return sleepAt; }

    void holdForNotice(long until) {
        if (noticeUntil == until) return;
        boolean expired = until == 0 && noticeUntil <= SystemClock.elapsedRealtime();
        noticeUntil = until;
        if (!expired) schedule();
    }

    void disable() {
        lock = null;
        schedule();
    }

    private void schedule() {
        main.removeCallbacksAndMessages(null);
        sleepAt = 0;
        if (fading) {
            fading = false;
            notifyDisplay();
        }
        if (lock == null) return;
        long now = SystemClock.elapsedRealtime();
        long readableUntil = Math.max(holdUntil, noticeUntil);
        sleepAt = Math.max(activeSince + idleMs, readableUntil);
        // Keep short timers usable and preserve the full MQTT page and notice durations.
        fadeAt = Math.max(readableUntil, sleepAt - Math.min(2000L, idleMs / 2));
        if (smooth && fadeAt < sleepAt && now < sleepAt)
            main.postDelayed(beginFade, Math.max(0, fadeAt - now));
        main.postDelayed(lock, Math.max(0, sleepAt - now));
    }

    private void notifyDisplay() {
        if (display != null) display.fade(fading ? fadeAt : 0, fading ? sleepAt : 0);
    }
}
