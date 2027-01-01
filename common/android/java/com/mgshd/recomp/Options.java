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
  static final String DISC = "disc", DRIVER = "driver", FPS = "fps", RECORD = "record_level", FAST = "fast_graphics",
      HALF_RATE = "half_rate", PICTURE = "picture_name",
      SKIP_LOGOS = "skip_logos", ONLINE = "online", PLAYER = "player_name",
      IN_ROOM = "online_room", IN_PUBLIC = "online_public", MESSAGES = "messages", NEWEST = "newest_version", ROOM = "room_code", SERVER = "server", ICON_OFFERED = "icon_offered";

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

  /** 30 frames per second instead of 60, at the same speed of the game. */
  static boolean halfRate(Context context) {
    return Game.of(context).halfRate && of(context).getBoolean(HALF_RATE, false);
  }

  /** The chosen resolution, or null if the game has no choice. */
  static Game.Picture picture(Context context) {
    Game game = Game.of(context);
    return game.pictures.isEmpty() ? null : game.pictures.get(pictureIndex(context));
  }

  static int pictureIndex(Context context) {
    Game game = Game.of(context);
    String name = of(context).getString(PICTURE, "");
    for (int i = 0; i < game.pictures.size(); ++i) {
      if (game.pictures.get(i).name.equals(name)) {
        return i;
      }
    }
    return game.defaultPicture;
  }

  /** Whether the game meets other players in the local network. */
  static boolean online(Context context) {
    return Game.of(context).online && of(context).getBoolean(ONLINE, true)
        && !player(context).isEmpty();
  }

  /** The code of the room to play in over the internet, or empty for the local network. */
  static String room(Context context) {
    if (of(context).getBoolean(IN_PUBLIC, !of(context).contains(ONLINE))) {
      return Rooms.PUBLIC;
    }
    return of(context).getBoolean(IN_ROOM, false) ? of(context).getString(ROOM, "") : "";
  }

  static String player(Context context) {
    return of(context).getString(PLAYER, "");
  }

  static boolean skipLogos(Context context) {
    return of(context).getBoolean(SKIP_LOGOS, false);
  }

  static int record(Context context) {
    return Math.floorMod(of(context).getInt(RECORD, 1), RECORD_NAMES.length);
  }

  private Options() {}
}
