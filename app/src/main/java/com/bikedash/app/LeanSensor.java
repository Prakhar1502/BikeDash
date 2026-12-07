package com.bikedash.app;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/**
 * Estimates the bike's lean angle.
 *
 * A phone on the handlebars can't read lean from the accelerometer alone: in a
 * steady corner gravity and cornering force add up to "straight down" through
 * the bike, so the phone thinks it is upright. Instead we use the physics of a
 * turn: lean = atan(speed x turn rate / g). Turn rate comes from the gyroscope
 * (rotation around the bike's own "up" axis, which the gravity sensor gives us),
 * speed comes from GPS. This works whatever angle the phone is mounted at.
 */
final class LeanSensor implements SensorEventListener {

    private static final float G = 9.81f;

    private final SensorManager sm;
    private final Sensor gyro;
    private final Sensor gravity;
    private final float[] up = {0f, 0f, 1f};
    private float yawRate;      // rad/s around the bike's up axis, + = turning left
    private float lean;         // degrees, + = right
    private boolean flip;
    private boolean running;

    LeanSensor(Context context, boolean flip) {
        sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        gyro = sm != null ? sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) : null;
        Sensor grav = sm != null ? sm.getDefaultSensor(Sensor.TYPE_GRAVITY) : null;
        if (grav == null && sm != null) grav = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        gravity = grav;
        this.flip = flip;
    }

    boolean available() {
        return gyro != null && gravity != null;
    }

    void setFlip(boolean flip) {
        this.flip = flip;
    }

    void start() {
        if (running || !available()) return;
        sm.registerListener(this, gravity, SensorManager.SENSOR_DELAY_GAME);
        sm.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
        running = true;
    }

    void stop() {
        if (!running) return;
        sm.unregisterListener(this);
        running = false;
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e.sensor == gravity) {
            float x = e.values[0], y = e.values[1], z = e.values[2];
            float n = (float) Math.sqrt(x * x + y * y + z * z);
            if (n < 1f) return;
            // low-pass so engine vibration doesn't shake the axis
            up[0] += (x / n - up[0]) * 0.1f;
            up[1] += (y / n - up[1]) * 0.1f;
            up[2] += (z / n - up[2]) * 0.1f;
        } else if (e.sensor == gyro) {
            float n = (float) Math.sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2]);
            if (n < 0.1f) return;
            float dot = (e.values[0] * up[0] + e.values[1] * up[1] + e.values[2] * up[2]) / n;
            yawRate += (dot - yawRate) * 0.15f;
        }
    }

    /** Lean in degrees (+ = right), given current speed in m/s. Call a few times a second. */
    float leanDeg(float speedMps) {
        float target = 0f;
        if (speedMps > 2.8f) {   // ~10 km/h; below that the formula is meaningless
            double cos = Math.max(0.5, Math.cos(Math.toRadians(lean)));
            double rate = yawRate / cos;   // gyro sees only cos(lean) of the true turn rate
            target = (float) -Math.toDegrees(Math.atan(speedMps * rate / G));
            if (flip) target = -target;
            target = Math.max(-60f, Math.min(60f, target));
        }
        lean += (target - lean) * 0.35f;
        return lean;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
