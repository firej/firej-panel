package org.firej.kabinet;

import android.app.Application;

// The foreground service and the panel share one main-thread inactivity deadline.
public class PanelApplication extends Application {
    final ScreenTimer screenTimer = new ScreenTimer();
    // A wake request may arrive before Android has resumed or recreated the Activity.
    private PanelNotice notice;

    PanelNotice notice() { return notice; }

    void setNotice(PanelNotice value) {
        notice = value;
        screenTimer.holdForNotice(value == null ? 0 : value.expiresAt);
    }
}
