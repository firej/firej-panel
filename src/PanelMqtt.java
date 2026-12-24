package org.firej.kabinet;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;

final class PanelMqtt implements MqttCallback {
    interface Commands { void accept(String command, String payload); }
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final Map<String,String> states = new LinkedHashMap<>();
    private final Commands commands;
    private final PanelSettings settings;
    final String id, base;
    private MqttClient client;
    private volatile boolean closed;
    volatile String status = "connecting";
    private ScheduledFuture<?> reconnect;
    private int retrySeconds = 2;

    PanelMqtt(Context context, PanelSettings settings, Commands commands) {
        this.commands = commands;
        this.settings = settings;
        String device = deviceId(context);
        id = "firej_panel_" + device;
        base = "firej-panel/" + device;
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        worker.execute(this::connect);
    }
    static String deviceId(Context context) {
        return Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
    }
    static String serverUri(String input) {
        URI uri = URI.create(input.contains("://") ? input : "mqtt://" + input);
        String scheme = uri.getScheme();
        boolean tls = "mqtts".equalsIgnoreCase(scheme);
        if ((!tls && !"mqtt".equalsIgnoreCase(scheme)) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getFragment() != null || uri.getQuery() != null || !uri.getPath().isEmpty()
                || uri.getPort() == 0 || uri.getPort() > 65535) throw new IllegalArgumentException();
        int port = uri.getPort() == -1 ? (tls ? 8883 : 1883) : uri.getPort();
        return (tls ? "ssl://" : "tcp://") + uri.getHost() + ":" + port;
    }
    private void connect() {
        reconnect = null;
        if (closed || (client != null && client.isConnected())) return;
        try {
            if (client == null) {
                client = new MqttClient(serverUri(settings.broker()), id, new MemoryPersistence());
                client.setTimeToWait(8000);
                client.setCallback(this);
            }
            MqttConnectOptions options = new MqttConnectOptions();
            options.setConnectionTimeout(5);
            options.setKeepAliveInterval(30);
            options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
            options.setHttpsHostnameVerificationEnabled(true);
            if (!settings.user().isEmpty()) {
                options.setUserName(settings.user());
                options.setPassword(settings.password().toCharArray());
            }
            options.setWill(base + "/availability", bytes("offline"), 1, true);
            client.connect(options);
            client.subscribe(base + "/set/+", 1);
            discovery();
            for (Map.Entry<String,String> state : states.entrySet())
                publish(base + "/" + state.getKey(), state.getValue());
            publish(base + "/availability", "online");
            status = "online";
            retrySeconds = 2;
        } catch (Exception e) {
            status = "retrying (" + e.getClass().getSimpleName() + ")";
            Log.w("KabinetPanel", "MQTT: " + status);
            if (client != null && client.isConnected()) {
                try { client.disconnectForcibly(0, 1000); } catch (MqttException ignored) {}
            }
            retry();
        }
    }
    private void retry() {
        if (closed || reconnect != null) return;
        reconnect = worker.schedule(this::connect, retrySeconds, TimeUnit.SECONDS);
        retrySeconds = Math.min(60, retrySeconds * 2);
    }
    @Override public void connectionLost(Throwable cause) {
        execute(() -> { status = "disconnected"; retry(); });
    }
    private synchronized void execute(Runnable job) {
        if (!closed) worker.execute(job);
    }
    @Override public void deliveryComplete(IMqttDeliveryToken token) {}
    @Override public void messageArrived(String topic, MqttMessage message) {
        String prefix = base + "/set/";
        if (!closed && topic.startsWith(prefix) && !message.isRetained() && message.getPayload().length <= 2048) {
            commands.accept(topic.substring(prefix.length()), new String(message.getPayload(), StandardCharsets.UTF_8));
        }
    }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private void publish(String topic, String value) throws MqttException {
        client.publish(topic, bytes(value), 1, true);
    }
    void state(String name, String value) {
        execute(() -> {
            String previous = states.put(name, value);
            // Each confirmed wake is useful to MQTT listeners, even for consecutive camera events.
            if (("wake_reason".equals(name) || !value.equals(previous)) && client != null && client.isConnected()) {
                try { publish(base + "/" + name, value); }
                catch (MqttException e) { Log.w("KabinetPanel", "MQTT state delivery failed"); }
            }
        });
    }
    private void discovery() throws Exception {
        entity("switch", "screen", "Экран", new JSONObject().put("command_topic", base + "/set/screen"));
        entity("sensor", "battery", "Заряд", new JSONObject().put("unit_of_measurement", "%").put("device_class", "battery"));
        entity("sensor", "temperature", "Температура батареи", new JSONObject()
                .put("unit_of_measurement", "°C").put("device_class", "temperature")
                .put("state_class", "measurement").put("entity_category", "diagnostic"));
        entity("sensor", "wake_reason", "Причина пробуждения", new JSONObject()
                .put("icon", "mdi:motion-sensor").put("entity_category", "diagnostic"));
        entity("binary_sensor", "plugged", "Внешнее питание", new JSONObject().put("device_class", "plug"));
        String brightnessControl = base + "/brightness_control";
        publish(brightnessControl, settings.systemBrightness() ? "offline" : "online");
        JSONArray availability = new JSONArray()
                .put(new JSONObject().put("topic", base + "/availability"))
                .put(new JSONObject().put("topic", brightnessControl));
        entity("number", "brightness", "Яркость", new JSONObject().put("min", 1).put("max", 100)
                .put("unit_of_measurement", "%").put("command_topic", base + "/set/brightness")
                .put("availability_mode", "all").put("availability", availability));
        entity("button", "reload", "Обновить страницу", new JSONObject().put("command_topic", base + "/set/reload"));
    }
    private void entity(String component, String key, String name, JSONObject config) throws Exception {
        config.put("name", name).put("unique_id", id + "_" + key)
                .put("device", new JSONObject().put("identifiers", new JSONArray().put(id))
                        .put("name", "firej-panel").put("model", android.os.Build.MODEL));
        if (!config.has("availability")) config.put("availability_topic", base + "/availability");
        if (!"button".equals(component)) config.put("state_topic", base + "/" + key);
        publish("homeassistant/" + component + "/" + id + "/" + key + "/config", config.toString());
    }
    synchronized void close() {
        closed = true;
        worker.execute(() -> {
            if (client == null) return;
            try {
                if (client.isConnected()) {
                    publish(base + "/availability", "offline");
                    client.disconnect(500);
                }
            } catch (MqttException ignored) {}
            try { client.close(true); } catch (MqttException ignored) {}
        });
        worker.shutdown();
    }
}
