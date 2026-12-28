package com.mgshd.recomp;

import android.content.Context;
import android.content.SharedPreferences;

/** Launcher choices. The game process reads them once at start. */
final class Options {
  /**
   * For the smaller copy of the disc: OLD_DISC is the full image it was made from, until the player
   * says what to do with it. PARTIAL is a copy that is not finished.
   */
  static final String OLD_DISC = "old_disc", PARTIAL = "partial_disc";
  static final String DISC = "disc", DRIVER = "driver", FPS = "fps", RECORD = "record_level", FAST = "fast_graphics";

  /** What the game records: 1 is one line a second, 2 adds the GPU work of every frame. */
  static final String[] RECORD_NAMES = {"Off", "Basic", "Detailed, slower"};

  static SharedPreferences of(Context context) {
    return context.getSharedPreferences("options", Context.MODE_PRIVATE);
  }

  static boolean fps(Context context) {
    return of(context).getBoolean(FPS, true);
  }

  /** Collects uploads at the start of a submission instead of splitting the frame for them. */
  static boolean fastGraphics(Context context) {
    return of(context).getBoolean(FAST, true);
  }

  static int record(Context context) {
    return Math.floorMod(of(context).getInt(RECORD, 1), RECORD_NAMES.length);
  }

  private Options() {}
}
