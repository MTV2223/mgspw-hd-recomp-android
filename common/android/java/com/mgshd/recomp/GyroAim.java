package com.mgshd.recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import android.view.WindowManager;

/** Turns the movement of the device into aiming. The game takes it while it aims in first person. */
final class GyroAim implements SensorEventListener {
  static final int[] SENSITIVITY = {50, 75, 100, 150, 200, 300};
  /** Below this, in radians a second, a hand that holds still would make the view drift. */
  private static final float STEADY = 0.035f;

  /** Radians since the last call. Left and up are positive. */
  private static native void nativeGyro(float yaw, float pitch);

  private final SensorManager sensors;
  private final Sensor gyroscope, gravity;
  private final WindowManager windows;
  // A file of its own: the start screen is another process and would write old values back.
  private final SharedPreferences saved;
  private final float[] up = {0, 0.7f, 0.7f};
  private HandlerThread thread;
  private volatile boolean on;
  private volatile int sensitivity, rotation;
  private long last;

  GyroAim(Context context) {
    sensors = context.getSystemService(SensorManager.class);
    gyroscope = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
    Sensor best = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
    gravity = best != null ? best : sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
    windows = context.getSystemService(WindowManager.class);
    saved = context.getSharedPreferences("in_game", Context.MODE_PRIVATE);
    on = saved.getBoolean("gyro", false);
    sensitivity = Math.floorMod(saved.getInt("gyro_sensitivity", 2), SENSITIVITY.length);
  }

  boolean isAvailable() {
    return gyroscope != null;
  }

  boolean isOn() {
    return on;
  }

  void toggle() {
    on = !on;
    saved.edit().putBoolean("gyro", on).apply();
  }

  int sensitivity() {
    return SENSITIVITY[sensitivity];
  }

  void nextSensitivity() {
    sensitivity = (sensitivity + 1) % SENSITIVITY.length;
    saved.edit().putInt("gyro_sensitivity", sensitivity).apply();
  }

  /** Listens while the game runs, and not while it is paused. */
  void update(boolean playing) {
    boolean wanted = playing && on && gyroscope != null;
    if (wanted == (thread != null)) {
      return;
    }
    if (wanted) {
      rotation = windows.getDefaultDisplay().getRotation();
      last = 0;
      thread = new HandlerThread("Gyro aiming");
      thread.start();
      Handler handler = new Handler(thread.getLooper());
      sensors.registerListener(this, gyroscope, 5000, handler);
      if (gravity != null) {
        sensors.registerListener(this, gravity, 20000, handler);
      }
    } else {
      sensors.unregisterListener(this);
      thread.quitSafely();
      thread = null;
    }
  }

  @Override
  public void onSensorChanged(SensorEvent event) {
    // From the device's own axes to those of the picture: x right, y up, z to the player.
    float x = event.values[0], y = event.values[1], z = event.values[2];
    switch (rotation) {
      case Surface.ROTATION_90: {
        float old = x;
        x = -y;
        y = old;
        break;
      }
      case Surface.ROTATION_180:
        x = -x;
        y = -y;
        break;
      case Surface.ROTATION_270: {
        float old = x;
        x = y;
        y = -old;
        break;
      }
      default:
        break;
    }
    if (event.sensor == gravity) {
      // The picture turns over with the device, and nothing else tells.
      rotation = windows.getDefaultDisplay().getRotation();
      float length = (float) Math.sqrt(x * x + y * y + z * z);
      if (length > 1) {
        up[0] = x / length;
        up[1] = y / length;
        up[2] = z / length;
      }
      return;
    }
    float seconds = (event.timestamp - last) * 1e-9f;
    boolean first = last == 0;
    last = event.timestamp;
    if (first || seconds <= 0 || seconds > 0.1f) {
      return;
    }
    // Turning is around the room's vertical, however the device is tilted. The factor forgives
    // turning around an axis that is up to 45 degrees off.
    float room = y * up[1] + z * up[2];
    float yaw = Math.signum(room) * Math.min(Math.abs(room) * 1.41f, (float) Math.hypot(y, z));
    float speed = (float) Math.hypot(yaw, x);
    float scale = seconds * Math.min(1, speed / STEADY) * SENSITIVITY[sensitivity] / 100f;
    nativeGyro(yaw * scale, x * scale);
  }

  @Override
  public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
