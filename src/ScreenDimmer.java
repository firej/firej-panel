package org.firej.kabinet;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

final class ScreenDimmer implements ScreenTimer.Display {
    private static final float SYSTEM = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    private static final float MINIMUM = 1f / 255f;
    private final Window window;
    private final PanelSettings settings;
    private final Handler main = new Handler();
    private final ColorDrawable shade = new ColorDrawable(Color.BLACK);
    private final Runnable frame = this::draw;
    private long start, end;
    private float from;

    ScreenDimmer(Window window, FrameLayout panel, PanelSettings settings) {
        this.window = window;
        this.settings = settings;
        shade.setAlpha(0);
        panel.setForeground(shade);
    }

    void applyBrightness() {
        if (end == 0) setBrightness(settings.systemBrightness() ? SYSTEM : settings.brightness() / 100f);
    }

    @Override public void fade(long start, long end) {
        main.removeCallbacks(frame);
        this.start = start;
        this.end = end;
        if (end == 0) {
            shade.setAlpha(0);
            applyBrightness();
            return;
        }
        from = window.getAttributes().screenBrightness;
        if (from == SYSTEM) {
            int level = Settings.System.getInt(window.getContext().getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            if (level >= 0) from = Math.max(1, Math.min(255, level)) / 255f;
        }
        draw();
    }

    void pause() {
        // Screen locking can pause the Activity while the display is still turning off.
        // Leave the last frame in place until the next resume to avoid a bright flash.
        main.removeCallbacks(frame);
    }

    private void draw() {
        long left = Math.max(0, end - SystemClock.elapsedRealtime());
        float remaining = Math.min(1f, (float) left / (end - start));
        if (from != SYSTEM) setBrightness(MINIMUM + (from - MINIMUM) * remaining);
        // Keep the transition visible even when the LCD is already at its minimum backlight.
        shade.setAlpha(Math.round(255 * (1f - remaining)));
        if (left > 0) main.postDelayed(frame, Math.min(50, left));
    }

    private void setBrightness(float brightness) {
        WindowManager.LayoutParams params = window.getAttributes();
        if (params.screenBrightness != brightness) {
            params.screenBrightness = brightness;
            window.setAttributes(params);
        }
    }
}
