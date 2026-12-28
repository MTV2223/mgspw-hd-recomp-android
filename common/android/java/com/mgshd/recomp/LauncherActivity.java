package com.mgshd.recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Start screen: play, disc image, GPU driver, resolution and logs. Works with a gamepad. */
public class LauncherActivity extends Activity {
  private static final int PICK_DISC = 1, PICK_DRIVER = 2;

  private LauncherView view;
  private LauncherView.Row disc, driver, fast, fps, record;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    Drivers.addIncluded(this);
    getWindow().setDecorFitsSystemWindows(false);
    view = new LauncherView(this, Game.of(this).title, Game.of(this).background(this));
    view.play.setOnClickListener(play -> play());
    disc = view.addRow("Game disc", () -> pick(PICK_DISC, "*/*"));
    driver = view.addRow("Graphics driver", this::chooseDriver);
    fps = view.addRow("Frame rate counter", () -> toggle(Options.FPS, Options.fps(this)));
    fast = view.addRow("Fast graphics", () -> toggle(Options.FAST, Options.fastGraphics(this)));
    record = view.addRow("Test log", () -> {
      Options.of(this).edit()
          .putInt(Options.RECORD, (Options.record(this) + 1) % Options.RECORD_NAMES.length)
          .commit();
      refresh();
    });
    view.addFooter(new String[] {"Share logs", "About and licenses"},
        new Runnable[] {this::exportLogs, this::about});
    view.version.setText("Version " + Logs.version(this));
    setContentView(view);
    view.play.requestFocus();
    refresh();
  }

  /** Plays, or first builds the game from the disc. */
  private void play() {
    if (BuildService.STATE.building) {
      new AlertDialog.Builder(this).setTitle("Stop building?")
          .setMessage("The finished parts are kept, and the next build continues from there.")
          .setPositiveButton("Keep building", null)
          .setNegativeButton("Stop", (d, which) -> BuildService.cancel()).show();
    } else if (BuildService.isReady(this)) {
      startActivity(new Intent(this, GameActivity.class));
    } else if (!BuildService.isUpdate(this)
        && Options.of(this).getString(Options.DISC, "").isEmpty()) {
      pick(PICK_DISC, "*/*");
    } else {
      startForegroundService(new Intent(this, BuildService.class));
    }
  }

  @Override
  protected void onStart() {
    super.onStart();
    BuildService.onChange = this::refresh;
    if (BuildService.isUpdate(this) && !BuildService.STATE.building
        && BuildService.STATE.error == null) {
      startForegroundService(new Intent(this, BuildService.class));
    }
    refresh();
  }

  @Override
  protected void onStop() {
    BuildService.onChange = null;
    super.onStop();
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    WindowInsetsController bars = getWindow().getInsetsController();
    if (focused && bars != null) {
      bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
      bars.hide(WindowInsets.Type.systemBars());
    }
  }

  private void toggle(String key, boolean value) {
    Options.of(this).edit().putBoolean(key, !value).commit();
    refresh();
  }

  private void refresh() {
    String uri = Options.of(this).getString(Options.DISC, "");
    disc.set(uri.isEmpty() ? "Choose your disc " + Game.of(this).disc + " image" : nameOf(Uri.parse(uri)));
    Drivers.Driver chosen = Drivers.selected(this);
    driver.set(chosen == null ? "This device's own" : label(chosen));
    fast.set(Options.fastGraphics(this) ? "On" : "Off, for troubleshooting");
    fps.set(Options.fps(this) ? "On" : "Off");
    record.set(Options.RECORD_NAMES[Options.record(this)]);
    refreshPlay(uri.isEmpty());
  }

  private void refreshPlay(boolean noDisc) {
    BuildService.State state = BuildService.STATE;
    if (state.building) {
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    } else {
      getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    boolean updating = state.building ? state.update
        : state.error == null && BuildService.isUpdate(this);
    if (updating) {
      view.setPlay("Updating", "Finishing the update. This takes some seconds.", state.done);
    } else if (state.building) {
      long passed = System.currentTimeMillis() - state.began;
      String left = "";
      if (state.done > 0.15f) {
        long minutes = (long) Math.ceil(passed * (1 - state.done) / state.done / 60000);
        left = ", about " + minutes + (minutes == 1 ? " minute left" : " minutes left");
      }
      view.setPlay("Building " + (int) (state.done * 100) + "%", state.step + left, state.done);
    } else if (BuildService.isReady(this)) {
      view.setPlay("Play", null, 1);
    } else if (state.error != null) {
      view.setPlay("Try again", state.error, 1);
    } else if (noDisc) {
      view.setPlay("Choose your disc",
          "The game is made on this device from your own disc " + Game.of(this).disc
              + " image. This happens once.", 1);
    } else {
      view.setPlay("Build the game",
          "Happens once and takes some minutes. Plug in the charger if the battery is low.", 1);
    }
  }

  private static String label(Drivers.Driver driver) {
    return Drivers.isIncluded(driver) ? "Turnip by Mr_Purple_666" : driver.name;
  }

  private void about() {
    String text;
    try (java.io.InputStream in = getAssets().open("licenses.txt")) {
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buffer = new byte[1 << 14];
      for (int n; (n = in.read(buffer)) > 0; ) {
        out.write(buffer, 0, n);
      }
      text = out.toString("UTF-8");
    } catch (java.io.IOException e) {
      text = "licenses.txt is missing.";
    }
    new AlertDialog.Builder(this).setTitle("About and licenses").setMessage(text)
        .setPositiveButton("Close", null).show();
  }

  private String nameOf(Uri uri) {
    String[] columns = {OpenableColumns.DISPLAY_NAME};
    try (Cursor cursor = getContentResolver().query(uri, columns, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        return cursor.getString(0);
      }
    } catch (Exception ignored) {
      // Moved or deleted.
    }
    return "Not found, choose it again";
  }

  private void pick(int request, String type) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType(type);
    startActivityForResult(intent, request);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) {
      return;
    }
    Uri uri = data.getData();
    if (request == PICK_DISC) {
      try {
        getContentResolver().takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        put(Options.DISC, uri.toString());
        BuildService.STATE.error = null;
      } catch (SecurityException e) {
        toast("Android did not give lasting access to that file.");
      }
    } else if (request == PICK_DRIVER) {
      try {
        Drivers.Driver installed = Drivers.install(this, uri);
        put(Options.DRIVER, installed.folder.getName());
        toast("Installed " + installed.name);
      } catch (Exception e) {
        toast("Driver not installed. " + e.getMessage());
      }
    }
    refresh();
  }

  private void chooseDriver() {
    List<Drivers.Driver> drivers = Drivers.list(this);
    List<String> names = new ArrayList<>();
    names.add("This device's own");
    for (Drivers.Driver item : drivers) {
      names.add(label(item));
    }
    names.add("Import a Turnip ZIP...");
    AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Graphics driver").setItems(
        names.toArray(new String[0]), (d, which) -> {
          if (which == names.size() - 1) {
            pick(PICK_DRIVER, "*/*");
            return;
          }
          put(Options.DRIVER, which == 0 ? "" : drivers.get(which - 1).folder.getName());
          refresh();
        });
    Drivers.Driver chosen = Drivers.selected(this);
    if (chosen != null && !Drivers.isIncluded(chosen)) {
      dialog.setNeutralButton("Delete " + chosen.name, (d, which) -> {
        Drivers.delete(chosen.folder);
        put(Options.DRIVER, "");
        refresh();
      });
    }
    dialog.show();
  }

  /** Saves the ZIP in Download and offers to share it. */
  private void exportLogs() {
    try {
      Uri zip = Logs.save(this);
      toast("Saved Download/" + nameOf(zip));
      Intent send = new Intent(Intent.ACTION_SEND);
      send.setType("application/zip");
      send.putExtra(Intent.EXTRA_STREAM, zip);
      send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      startActivity(Intent.createChooser(send, "Send the logs (also saved in Download)"));
    } catch (Exception e) {
      toast("Logs not exported. " + e.getMessage());
    }
  }

  private void put(String key, String value) {
    SharedPreferences.Editor editor = Options.of(this).edit();
    editor.putString(key, value).commit();  // on disk before the game process reads it
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_LONG).show();
  }
}
