package org.firej.kabinet;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

final class PanelNotice {
    final String title;
    final String message;
    final long expiresAt;

    private PanelNotice(String title, String message, long expiresAt) {
        this.title = title;
        this.message = message;
        this.expiresAt = expiresAt;
    }

    static PanelNotice parse(String payload, long now) {
        String title = "";
        String message = payload.trim();
        int seconds = 15;
        if (message.startsWith("{")) {
            try {
                JSONTokener input = new JSONTokener(message);
                JSONObject data = new JSONObject(input);
                if (input.nextClean() != 0 || !(data.opt("message") instanceof String)) return null;
                message = data.getString("message").trim();
                if (data.has("title")) {
                    if (!(data.opt("title") instanceof String)) return null;
                    title = data.getString("title").trim();
                }
                if (data.has("duration")) {
                    Object duration = data.get("duration");
                    if (!(duration instanceof Number)) return null;
                    seconds = ((Number) duration).intValue();
                    if (seconds < 1 || seconds > 300 || ((Number) duration).doubleValue() != seconds) return null;
                }
            } catch (JSONException e) {
                return null;
            }
        }
        if (message.isEmpty()) return null;
        return new PanelNotice(title, message, now + seconds * 1000L);
    }
}
