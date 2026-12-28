package com.mgshd.recomp;

import android.content.Context;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Which game this app is for, from assets/game.json. The rest of the app is the same for all. */
final class Game {
  private static Game loaded;

  /** The short name in file names, such as mgs2, and the one for players, such as MGS2. */
  final String id, title;
  /** Whether the hooks of the game take the movement of the device for aiming. */
  final boolean gyro;
  /** Whether its hooks can turn the D-pad into a slow, quiet walk. */
  final boolean stealthPad;
  private final boolean terrain;
  /** Which disc of the collection it is on. */
  final int disc;
  final GameBuilder.Recipe recipe;
  /** Changes with everything that the compiled parts of the game depend on. Empty in own builds. */
  String parts = "";

  private Game(JSONObject json) throws Exception {
    id = json.getString("id");
    title = json.getString("title");
    gyro = json.optBoolean("gyro");
    stealthPad = json.optBoolean("stealth_pad");
    terrain = json.optString("background").equals("terrain");
    disc = json.optInt("disc_number", 1);
    JSONArray programs = json.getJSONArray("programs");
    GameBuilder.Program[] parts = new GameBuilder.Program[programs.length()];
    for (int i = 0; i < parts.length; ++i) {
      JSONObject program = programs.getJSONObject(i);
      parts[i] = new GameBuilder.Program(
          program.getString("name"), program.getString("file"), program.getString("sha256"));
    }
    recipe = new GameBuilder.Recipe(id, title, json.getString("disc"), parts);
    JSONArray colors = json.optJSONArray("colors");
    if (colors != null) {
      Look.setColors(color(colors, 0), color(colors, 1), color(colors, 2), color(colors, 3),
          color(colors, 4), color(colors, 5), color(colors, 6));
    }
  }

  View background(Context context) {
    return terrain ? new TerrainView(context) : new RadarView(context);
  }

  private static int color(JSONArray colors, int index) throws Exception {
    return 0xFF000000 | Integer.parseInt(colors.getString(index), 16);
  }

  static synchronized Game of(Context context) {
    if (loaded == null) {
      try (InputStream in = context.getAssets().open("game.json")) {
        loaded = new Game(new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        try (InputStream key = context.getAssets().open("parts.txt")) {
          loaded.parts = new String(key.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (java.io.FileNotFoundException ignored) {
          // The game's code is in the app.
        }
      } catch (Exception e) {
        throw new IllegalStateException("assets/game.json is damaged", e);
      }
    }
    return loaded;
  }
}
