package org.firej.kabinet;

import android.app.Application;

// The foreground service and the panel share one main-thread inactivity deadline.
public class PanelApplication extends Application {
    final ScreenTimer screenTimer = new ScreenTimer();
}
