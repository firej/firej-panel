package org.firej.kabinet;

import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;

@SuppressWarnings("deprecation")
final class MotionCamera {
    interface Listener {
        void onMotion();
        void onCameraReady(boolean ready);
    }
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("FrontCamera");
    private final Handler handler;
    private static final long FRAME_TIMEOUT_MS = 10000;
    private final Runnable watchdog = this::checkFrames;
    private final Runnable reopen = this::open;
    private Camera camera;
    private SurfaceTexture texture;
    private final int[] previous = new int[32 * 24];
    private final int[] delta = new int[32 * 24];
    private final int[] rowSteps = new int[32];
    private volatile int changedPatches, rowFlicker;
    private volatile long lastSample;
    private volatile int retries;
    private long lastMotion;
    private boolean haveSample, previousMovement;
    private volatile boolean closed;
    private volatile PanelSettings.Sensitivity sensitivity = PanelSettings.Sensitivity.NORMAL;

    void setSensitivity(PanelSettings.Sensitivity value) {
        sensitivity = value;
    }

    MotionCamera(Listener listener) {
        this.listener = listener;
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(reopen);
    }

    private void open() {
        if (closed) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int id = 0;
            for (; id < Camera.getNumberOfCameras(); id++) {
                Camera.getCameraInfo(id, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) break;
            }
            if (id == Camera.getNumberOfCameras()) throw new IllegalStateException("Front camera unavailable");
            camera = Camera.open(id);
            Camera.Parameters params = camera.getParameters();
            Camera.Size size = null;
            for (Camera.Size s : params.getSupportedPreviewSizes()) {
                if (s.width >= 160 && s.height >= 120 && (size == null || s.width*s.height < size.width*size.height)) size = s;
            }
            if (size == null) size = params.getPreviewSize();
            final int width = size.width, height = size.height;
            params.setPreviewSize(width, height);
            params.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(params);
            texture = new SurfaceTexture(0);
            camera.setPreviewTexture(texture);
            haveSample = false;
            previousMovement = false;
            lastSample = SystemClock.elapsedRealtime();
            camera.setErrorCallback((error, source) -> {
                if (source == camera) retry(new IllegalStateException("Camera error " + error));
            });
            camera.setPreviewCallbackWithBuffer((frame, source) -> {
                if (source != camera || frame == null) return;
                long now = SystemClock.elapsedRealtime();
                if (!haveSample || now - lastSample >= 200) {
                    int changed = countChanges(frame, width, height);
                    PanelSettings.Sensitivity level = sensitivity;
                    boolean moving = changed >= level.movingPatches;
                    if (haveSample && moving && (previousMovement || changed >= level.strongMovement)
                            && now - lastMotion >= 700) {
                        lastMotion = now;
                        listener.onMotion();
                    }
                    previousMovement = haveSample && moving;
                    if (!haveSample) {
                        listener.onCameraReady(true);
                        Log.i("KabinetPanel", "Front camera delivering frames");
                    }
                    haveSample = true;
                    lastSample = now;
                }
                source.addCallbackBuffer(frame);
            });
            for (int i = 0; i < 3; i++) camera.addCallbackBuffer(new byte[width * height * 3 / 2]);
            camera.startPreview();
            handler.postDelayed(watchdog, FRAME_TIMEOUT_MS);
            Log.i("KabinetPanel", "Front preview " + width + "x" + height);
        } catch (IOException | RuntimeException e) {
            retry(e);
        }
    }

    // Average small patches to reduce the strong pixel noise from the old sensor in dim light.
    private int countChanges(byte[] frame, int width, int height) {
        int changed = 0, strongestRowStep = 0;
        int index = 0;
        for (int row = 0; row < 24; row++) {
            int y = (2 * row + 1) * height / 48;
            for (int col = 0; col < 32; col++, index++) {
                int x = (2 * col + 1) * width / 64;
                int sum = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int offset = (y + dy) * width + x;
                    sum += (frame[offset - 1] & 255) + (frame[offset] & 255) + (frame[offset + 1] & 255);
                }
                int luma = sum / 9;
                rowSteps[col] = delta[index] = luma - previous[index];
                previous[index] = luma;
            }
            // Fluorescent/LED flicker with a rolling shutter shifts whole scan lines.
            java.util.Arrays.sort(rowSteps);
            int rowMedian = (rowSteps[15] + rowSteps[16]) / 2;
            strongestRowStep = Math.max(strongestRowStep, Math.abs(rowMedian));
            for (int col = 0; col < 32; col++) delta[row * 32 + col] -= rowMedian;
        }
        for (int row = 1; row < 24; row++) {
            for (int col = 1; col < 32; col++) {
                int i = row * 32 + col;
                int a = delta[i], b = delta[i - 1], c = delta[i - 32], d = delta[i - 33];
                if ((a > 15 && b > 15 && c > 15 && d > 15)
                        || (a < -15 && b < -15 && c < -15 && d < -15)) changed++;
            }
        }
        changedPatches = changed;
        rowFlicker = strongestRowStep;
        return changed;
    }

    // Some drivers stop delivering preview buffers without an error callback.
    private void checkFrames() {
        if (closed || camera == null) return;
        long remaining = FRAME_TIMEOUT_MS - (SystemClock.elapsedRealtime() - lastSample);
        if (remaining > 0) handler.postDelayed(watchdog, remaining);
        else retry(new IllegalStateException("No camera frames for 10 seconds"));
    }

    int retries() { return retries; }

    String diagnostics() {
        return "Changed patches: " + changedPatches + ", row brightness shift: " + rowFlicker
                + ", camera retries: " + retries;
    }

    private void retry(Exception e) {
        if (closed) return;
        retries++;
        Log.w("KabinetPanel", "Camera unavailable. Retrying in five seconds", e);
        listener.onCameraReady(false);
        release();
        if (!closed) handler.postDelayed(reopen, 5000);
    }

    private void release() {
        handler.removeCallbacks(watchdog);
        if (camera != null) {
            Camera old = camera;
            camera = null;
            try { old.release(); }
            catch (RuntimeException e) { Log.w("KabinetPanel", "Camera release failed", e); }
        }
        if (texture != null) {
            texture.release();
            texture = null;
        }
    }

    void close() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        handler.post(() -> { release(); thread.quitSafely(); });
    }
}
