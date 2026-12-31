package com.mgshd.recomp;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.TextView;

import org.libsdl.app.SDLControllerManager;

import dev.rexglue.app.ReXActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Runs the game with the launcher's choices. */
public class GameActivity extends ReXActivity {
  private static Object[] locks;

  @Override
  protected void onCreate(Bundle state) {
    Game.of(this);
    showFps = Options.fps(this);
    if (Game.of(this).gyro) {
      gyro = new GyroAim(this);
    }
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    try {
      Os.setenv("MGS2_SINGLE_PASS", Options.fastGraphics(this) ? "1" : "0", true);
      Os.setenv("MGS2_COLORS", Look.colors(), true);
      Os.setenv("MGS2_FPS", showFps ? "1" : "0", true);
      if (Options.skipLogos(this)) {
        Os.setenv("SKIP_LOGOS", "1", true);
      }
      if (Options.record(this) > 0) {
        Os.setenv("MGS2_BLACKBOX_DIR", new File(getFilesDir(), "blackbox").getAbsolutePath(), true);
      }
      if (Options.online(this)) {
        Os.setenv("REX_NETPLAY", Options.player(this), true);
        if (!Options.room(this).isEmpty()) {
          Os.setenv("REX_NETPLAY_ROOM", Options.room(this), true);
          Os.setenv("REX_NETPLAY_SERVER", Rooms.server(this), true);
        }
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        // Android drops the searches of other devices without the first, and saves power without the second.
        WifiManager.MulticastLock searches = wifi.createMulticastLock("search");
        searches.setReferenceCounted(false);
        searches.acquire();
        WifiManager.WifiLock fast = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "play");
        fast.setReferenceCounted(false);
        fast.acquire();
        locks = new Object[] {searches, fast};  // held as long as the game's process
      }
      Os.setenv("MGS2_PERF", Options.record(this) > 0 ? "1" : "0", true);
    } catch (ErrnoException e) {
      Log.e("MGS2", "The options were not set", e);
    }
    Drivers.Driver driver = Drivers.selected(this);
    if (driver != null) {
      try {
        // main.cpp opens the driver with these.
        // Turnip reads its flags again when this file changes. See DriverModeTuner in perf.cpp.
        File flags = new File(new File(getFilesDir(), "turnip"), "flags");
        flags.getParentFile().mkdirs();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(flags)) {
          out.write("sysmem".getBytes());
        }
        Os.setenv("TU_DEBUG_FILE", flags.getAbsolutePath(), true);
        if (Options.record(this) > 1) {
          Os.setenv("MGS2_TEST_DRIVER_MODES", "1", true);
        }
        Os.setenv("MGS2_DRIVER_DIR", driver.folder.getAbsolutePath() + "/", true);
        Os.setenv("MGS2_DRIVER_LIBRARY", driver.library, true);
        Os.setenv("MGS2_DRIVER_NAME", driver.name, true);
        Os.setenv("MGS2_HOOK_DIR", getApplicationInfo().nativeLibraryDir + "/", true);
      } catch (ErrnoException | java.io.IOException e) {
        Log.e("MGS2", "The driver was not selected", e);
      }
    }
    super.onCreate(state);
    fillScreen();
    setPictureHeight();
    Art art = Game.of(this).art;
    if (art != null && art.title != null && !Art.file(this).isFile()) {
      new TitleArt(getApplicationContext(), art).start();
    }
  }

  /** Lets the display enlarge a smaller picture, which costs the game's GPU time nothing. */
  private void setPictureHeight() {
    Game.Picture picture = Options.picture(this);
    if (picture == null || picture.height == 0 || mSurface == null) {
      return;
    }
    Rect screen = getWindowManager().getCurrentWindowMetrics().getBounds();
    int width = Math.max(screen.width(), screen.height());
    int height = Math.min(screen.width(), screen.height());
    if (height > picture.height) {
      // The view would shrink to the size of the picture if it was free to.
      ViewGroup.LayoutParams layout = mSurface.getLayoutParams();
      layout.width = ViewGroup.LayoutParams.MATCH_PARENT;
      layout.height = ViewGroup.LayoutParams.MATCH_PARENT;
      mSurface.setLayoutParams(layout);
      // An even width, as some displays need it.
      mSurface.getHolder().setFixedSize(
          Math.round(width * (float) picture.height / height / 2) * 2, picture.height);
    }
  }

  private final Runnable hideBars = () -> {
    // SDL sets the opposite while its window is not full screen yet.
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    WindowInsetsController bars = getWindow().getInsetsController();
    if (bars != null) {
      bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
      bars.hide(WindowInsets.Type.systemBars());
    }
  };

  /**
   * SDL hides the bars of Android once, and they can come back. They must neither stay nor take
   * space from the picture.
   */
  private void fillScreen() {
    getWindow().setDecorFitsSystemWindows(false);
    WindowManager.LayoutParams attributes = getWindow().getAttributes();
    attributes.layoutInDisplayCutoutMode =
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
    getWindow().setAttributes(attributes);
    View decor = getWindow().getDecorView();
    decor.setOnApplyWindowInsetsListener((view, insets) -> {
      if (insets.isVisible(WindowInsets.Type.statusBars())
          || insets.isVisible(WindowInsets.Type.navigationBars())) {
        view.removeCallbacks(hideBars);
        view.postDelayed(hideBars, 500);
      }
      // No view gets a margin for them.
      return WindowInsets.CONSUMED;
    });
    decor.post(hideBars);
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    // Under Android's quick settings the game has to leave the GPU to them, or they stutter.
    covered = !focused;
    updatePause();
    if (focused) {
      fillScreen();
    }
  }

  /** The game's library is in the app, or in private storage if it was built on this device. */
  @Override
  public void loadLibraries() {
    if (BuildService.isIncluded(this)) {
      super.loadLibraries();
      return;
    }
    System.load(BuildService.library(this).getPath());
    // The runtime opens these by name when the game does, and finds them if they are loaded.
    for (GameBuilder.Program program : Game.of(this).recipe.programs) {
      if (!program.name.equals(Game.of(this).id)) {
        System.load(new File(BuildService.library(this).getParentFile(),
            Game.of(this).recipe.library(program)).getPath());
      }
    }
    System.loadLibrary("SDL3");
    System.loadLibrary("rexbase");
  }

  @Override
  protected String getMainSharedObject() {
    return BuildService.isIncluded(this) ? super.getMainSharedObject()
                                         : BuildService.library(this).getPath();
  }

  private PauseView menu;
  private boolean inBackground, covered, showFps;
  /** Null for a game that does not use it. */
  private GyroAim gyro;

  private static native void nativeSetPaused(boolean paused);
  private static native void nativeShowFps(boolean show);
  private static native boolean nativeIsPromptShown();
  private static native void nativeFrameLimit(int fps);
  private static native void nativeHalfRate(boolean on);
  private static native void nativeStealthPad(boolean on);
  private static native void nativeTouch(int buttons, int leftTrigger, int rightTrigger, int leftStick,
      int rightStick);

  private TouchPad touchPad;

  private final InputManager.InputDeviceListener gamepads = new InputManager.InputDeviceListener() {
    @Override
    public void onInputDeviceAdded(int id) {
      updateTouch();
    }

    @Override
    public void onInputDeviceRemoved(int id) {
      updateTouch();
    }

    @Override
    public void onInputDeviceChanged(int id) {
      updateTouch();
    }
  };

  private static boolean hasGamepad() {
    for (int id : InputDevice.getDeviceIds()) {
      InputDevice device = InputDevice.getDevice(id);
      // Some phones have a sensor that says it is a gamepad, so it needs a stick too.
      if (device != null && !device.isVirtual() && device.supportsSource(InputDevice.SOURCE_GAMEPAD)
          && device.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_JOYSTICK) != null) {
        return true;
      }
    }
    return false;
  }

  /** Shows or hides the touch controls. They are away while the menu is open. */
  private void updateTouch() {
    if (mLayout == null) {
      return;
    }
    int choice = TouchChoice.get(this);
    boolean wanted = menu == null && (choice == TouchChoice.ALWAYS
        || choice == TouchChoice.WITHOUT_GAMEPAD && !hasGamepad());
    if (wanted && touchPad == null) {
      touchPad = new TouchPad(this, (buttons, leftTrigger, rightTrigger, leftStick, rightStick) -> {
        try {
          nativeTouch(buttons, leftTrigger, rightTrigger, leftStick, rightStick);
        } catch (UnsatisfiedLinkError e) {
          Log.w("MGS2", "The game is not loaded yet");
        }
      }, this::openMenu, () -> {
        try {
          return nativeIsPromptShown();
        } catch (UnsatisfiedLinkError e) {
          return false;
        }
      });
      mLayout.addView(touchPad, new ViewGroup.LayoutParams(-1, -1));
    } else if (!wanted && touchPad != null) {
      touchPad.releaseAll();
      mLayout.removeView(touchPad);
      touchPad = null;
    }
  }

  private SharedPreferences inGame() {
    return getSharedPreferences("in_game", MODE_PRIVATE);
  }

  /** The game stands still while the menu is open or the app is not on the screen. */
  private void updatePause() {
    updateTouch();
    if (gyro != null) {
      gyro.update(menu == null && !inBackground);
    }
    try {
      nativeSetPaused(menu != null || inBackground || covered);
      if (Game.of(this).halfRate) {
        nativeHalfRate(Options.halfRate(this));
      }
      if (Game.of(this).stealthPad) {
        nativeStealthPad(inGame().getBoolean("stealth_pad", false));
      }
      if (Game.of(this).frameLimit) {
        nativeFrameLimit(inGame().getBoolean("frame_limit", true) ? 30 : 0);
      }
    } catch (UnsatisfiedLinkError e) {
      Log.w("MGS2", "The game is not loaded yet");
    }
  }

  private void openMenu() {
    if (menu != null || mLayout == null) {
      return;
    }
    menu = new PauseView(this);
    menu.addRow("Return to game", this::closeMenu);
    TextView fps = menu.addRow("Frame rate counter", null);
    fps.setText(showFps ? "On" : "Off");
    ((View) fps.getParent()).setOnClickListener(row -> {
      // For this run. The start screen has the lasting choice.
      showFps = !showFps;
      nativeShowFps(showFps);
      fps.setText(showFps ? "On" : "Off");
    });
    if (gyro != null && gyro.isAvailable()) {
      TextView aiming = menu.addRow("Gyro aiming", null);
      TextView speed = menu.addRow("Gyro sensitivity", null);
      aiming.setText(gyro.isOn() ? "On" : "Off");
      speed.setText(gyro.sensitivity() + "%");
      ((View) aiming.getParent()).setOnClickListener(row -> {
        gyro.toggle();
        aiming.setText(gyro.isOn() ? "On" : "Off");
      });
      ((View) speed.getParent()).setOnClickListener(row -> {
        gyro.nextSensitivity();
        speed.setText(gyro.sensitivity() + "%");
      });
    }
    if (Game.of(this).halfRate) {
      TextView rate = menu.addRow("Frame rate", null);
      rate.setText(Options.halfRate(this) ? "30 FPS" : "60 FPS");
      ((View) rate.getParent()).setOnClickListener(row -> {
        boolean on = !Options.halfRate(this);
        Options.of(this).edit().putBoolean(Options.HALF_RATE, on).commit();
        nativeHalfRate(on);
        rate.setText(on ? "30 FPS" : "60 FPS");
      });
    }
    if (Game.of(this).stealthPad) {
      TextView walk = menu.addRow("D-pad stealth walk", null);
      walk.setText(inGame().getBoolean("stealth_pad", false) ? "On" : "Off");
      ((View) walk.getParent()).setOnClickListener(row -> {
        boolean on = !inGame().getBoolean("stealth_pad", false);
        inGame().edit().putBoolean("stealth_pad", on).apply();
        nativeStealthPad(on);
        walk.setText(on ? "On" : "Off");
      });
    }
    if (Game.of(this).frameLimit) {
      TextView limit = menu.addRow("Steady 30 FPS", null);
      limit.setText(inGame().getBoolean("frame_limit", true) ? "On" : "Off");
      ((View) limit.getParent()).setOnClickListener(row -> {
        boolean on = !inGame().getBoolean("frame_limit", true);
        inGame().edit().putBoolean("frame_limit", on).apply();
        nativeFrameLimit(on ? 30 : 0);
        limit.setText(on ? "On" : "Off");
      });
    }
    TextView touch = menu.addRow("Touch controls", null);
    touch.setText(TouchChoice.name(this));
    ((View) touch.getParent()).setOnClickListener(row -> {
      TouchChoice.next(this);
      touch.setText(TouchChoice.name(this));
    });
    menu.addRow("Quit game", this::quit).setText("Unsaved progress is lost");
    mLayout.addView(menu, new ViewGroup.LayoutParams(-1, -1));
    menu.focusFirst();
    updatePause();
  }

  private void closeMenu() {
    if (menu == null) {
      return;
    }
    mLayout.removeView(menu);
    menu = null;
    if (mSurface != null) {
      mSurface.requestFocus();
    }
    updatePause();
  }

  private void quit() {
    startActivity(new Intent(this, LauncherActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    finishAndRemoveTask();
    // The game has its own process, and it does not end by itself.
    new Handler(Looper.getMainLooper())
        .postDelayed(() -> Process.killProcess(Process.myPid()), 300);
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    int key = event.getKeyCode();
    boolean up = event.getAction() == KeyEvent.ACTION_UP;
    if (key == KeyEvent.KEYCODE_BACK) {
      // A gamepad's B sends Back too if nothing took it. In the game it is only B.
      if (up && !event.isCanceled() && (event.getFlags() & KeyEvent.FLAG_FALLBACK) == 0) {
        if (menu == null) {
          openMenu();
        } else {
          closeMenu();
        }
      }
      return true;
    }
    if (menu == null) {
      return super.dispatchKeyEvent(event);
    }
    if (up) {
      // Or a button held when the menu opened would stay down in the game.
      SDLControllerManager.onNativePadUp(event.getDeviceId(), key, event.getScanCode());
    }
    if (key == KeyEvent.KEYCODE_BUTTON_B) {
      if (up) {
        closeMenu();
      }
      return true;
    }
    if (key == KeyEvent.KEYCODE_BUTTON_A) {
      View chosen = menu.findFocus();
      if (up && chosen != null) {
        chosen.performClick();
      }
      return true;
    }
    return getWindow().superDispatchKeyEvent(event);
  }

  @Override
  public boolean dispatchGenericMotionEvent(MotionEvent event) {
    if (menu != null && event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
      // The game learns that a stick was let go. Android turns the event into arrow keys.
      SDLControllerManager.handleJoystickMotionEvent(event);
    }
    return super.dispatchGenericMotionEvent(event);
  }

  /** The gesture for Back. */
  @Override
  public void onBackPressed() {
    if (menu == null) {
      openMenu();
    } else {
      closeMenu();
    }
  }

  @Override
  protected void onPause() {
    inBackground = true;
    if (touchPad != null) {
      touchPad.releaseAll();
    }
    getSystemService(InputManager.class).unregisterInputDeviceListener(gamepads);
    updatePause();
    super.onPause();
  }

  @Override
  protected void onResume() {
    super.onResume();
    inBackground = false;
    getSystemService(InputManager.class).registerInputDeviceListener(gamepads, null);
    updatePause();
  }

  @Override
  protected String[] getArguments() {
    List<String> args = new ArrayList<>();
    String disc = Options.of(this).getString(Options.DISC, "");
    if (!disc.isEmpty()) {
      args.add("--title.game_root=" + disc);
    }
    args.add("--gpu.vulkan.hoist_uploads=" + Options.fastGraphics(this));
    args.add("--gpu.vulkan.trim_render_area=" + Options.fastGraphics(this));
    args.add("--gpu.vulkan.specialize_plain_state=" + Options.fastGraphics(this));
    args.add("--gpu.vulkan.cpu_visibility=" + Options.fastGraphics(this));
    if (Options.halfRate(this)) {
      args.add("--gpu.vulkan.draw_every_frames=2");
    }
    Game.Picture picture = Options.picture(this);
    if (picture != null) {
      args.add("--gpu.xenos.draw_size=" + picture.size);
      args.add("--gpu.xenos.present_sharp=" + picture.sharp);
    }
    if (Options.record(this) > 1) {
      File logs = new File(getExternalFilesDir(null), Game.of(this).id + "/logs");
      args.add("--perf.counters_csv=" + logs + "/frames-" + System.currentTimeMillis() / 1000 + ".csv");
      args.add("--perf.gpu_timing=true");
    }
    return args.toArray(new String[0]);
  }
}
