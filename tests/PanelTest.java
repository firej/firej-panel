package org.firej.kabinet;

import static org.firej.kabinet.WakeHistory.Cause.*;

/** Runs with the SDK's android.jar on the classpath, without a device or saved account. */
public final class PanelTest {
    public static void main(String[] args) {
        assert PanelSettings.validUrl("https://ha.example.org:8123/panel/view?q=1#detail");
        for (String invalid : new String[]{"", "http://ha.example.org", "https://", "file:///tmp/x",
                "https://user:pass@ha.example.org", "https://ha.example.org:0", "https://ha.example.org:70000"}) {
            assert !PanelSettings.validUrl(invalid) : invalid;
        }

        WakeHistory history = new WakeHistory();
        history.requested(NOTIFY, 1000);
        history.requested(CAMERA, 1250);
        assert history.latest() == null : "No screen-on confirmation yet";
        WakeHistory.Entry first = history.screenOn(1500, 100000);
        assert first.cause == NOTIFY : "Keep the first cause";
        history.screenOff(61500);
        assert first.duration == 60000 : "Measure elapsed time from actual screen-on";
        assert history.screenOn(62000, 101000).cause == SYSTEM : "Consume each request once";
        history.screenOff(63000);
        history.requested(PAGE, 64000);
        assert history.screenOn(71000, 102000).cause == SYSTEM : "Ignore stale requests";
        history.requested(SCREEN, 72000);
        history.stop();
        assert history.screenOn(72500, 103000).cause == SYSTEM : "Drop requests when monitoring stops";
        for (int i = 0; i < 15; i++) {
            history.screenOff(73000 + i * 1000);
            history.requested(CAMERA, 73050 + i * 1000);
            history.screenOn(73100 + i * 1000, 104000 + i * 1000);
        }
        int count = 0;
        for (WakeHistory.Entry event : history.entries()) {
            assert event.cause == CAMERA && event.time == 118000 - count * 1000;
            count++;
        }
        assert count == 12 : "Bound history and keep most recent first";

        // Feed the exact expression compiled into the WebView client to the DOM fixtures.
        System.out.print(PanelBrowser.HEALTH_CHECK);
    }
}
