package com.mgshd.recomp;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * When the touch controls show. Both the start screen and the game change it. They are two
 * processes, and SharedPreferences would show one of them old values, so it is a small file.
 */
final class TouchChoice {
  static final int WITHOUT_GAMEPAD = 0, ALWAYS = 1, OFF = 2;
  private static final String[] NAMES = {"Without a gamepad", "Always", "Off"};

  private static File file(Context context) {
    return new File(context.getFilesDir(), "touch");
  }

  static int get(Context context) {
    try {
      byte[] data = Files.readAllBytes(file(context).toPath());
      return data.length > 0 ? Math.floorMod(data[0] - '0', NAMES.length) : WITHOUT_GAMEPAD;
    } catch (IOException e) {
      return WITHOUT_GAMEPAD;  // not chosen yet
    }
  }

  static String name(Context context) {
    return NAMES[get(context)];
  }

  static void next(Context context) {
    try {
      Files.write(file(context).toPath(),
          new byte[] {(byte) ('0' + (get(context) + 1) % NAMES.length)});
    } catch (IOException e) {
      Log.w("Recomp", "The choice was not saved", e);
    }
  }

  private TouchChoice() {}
}
