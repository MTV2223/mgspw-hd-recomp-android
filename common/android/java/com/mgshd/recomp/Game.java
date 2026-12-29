package com.mgshd.recomp;

import android.content.Context;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Which game this app is for, from assets/game.json. The rest of the app is the same for all. */
final class Game {
  static final class Release {
    final String version;
    final List<String> changes = new ArrayList<>();

    Release(String version) {
      this.version = version;
    }
  }

  /** The apps of this collection: id, name and page. */
  static final String[][] PROJECTS = {
      {"mgs2", "MGS2: Sons of Liberty", "https://github.com/MTV2223/mgs2-hd-recomp-android"},
      {"mgs3", "MGS3: Snake Eater", "https://github.com/MTV2223/mgs3-hd-recomp-android"},
      {"mgspw", "Peace Walker", "https://github.com/MTV2223/mgspw-hd-recomp-android"},
  };

  private static Game loaded;

  /** The short name in file names, such as mgs2, and the one for players, such as MGS2. */
  final String id, title;
  /** Whether the hooks of the game take the movement of the device for aiming. */
  final boolean gyro;
  /** Whether its hooks can turn the D-pad into a slow, quiet walk. */
  final boolean stealthPad;
  /** Offers an even rate of 30 frames per second, for games that can run a little faster. */
  final boolean frameLimit;
  private final boolean terrain;
  /** Which disc of the collection it is on. */
  final int disc;
  /** What a smaller copy of the disc keeps. */
  final DiscTrimmer.Rule trim;
  /** Another game on the same disc that the smaller copy leaves out, or empty. */
  final String discNeighbor;
  /** What each version changed, the newest first. */
  final List<Release> releases = new ArrayList<>();
  final GameBuilder.Recipe recipe;
  /** Changes with everything that the compiled parts of the game depend on. Empty in own builds. */
  String parts = "";

  private Game(JSONObject json) throws Exception {
    id = json.getString("id");
    title = json.getString("title");
    gyro = json.optBoolean("gyro");
    stealthPad = json.optBoolean("stealth_pad");
    frameLimit = json.optBoolean("frame_limit");
    terrain = json.optString("background").equals("terrain");
    disc = json.optInt("disc_number", 1);
    JSONObject keep = json.getJSONObject("trim");
    trim = new DiscTrimmer.Rule(names(keep.getJSONArray("needed")), names(keep.optJSONArray("leave_out")));
    discNeighbor = keep.optString("neighbor");
    JSONArray news = json.getJSONArray("news");
    for (int i = 0; i < news.length(); ++i) {
      JSONObject item = news.getJSONObject(i);
      Release release = new Release(item.getString("version"));
      JSONArray changes = item.getJSONArray("changes");
      for (int k = 0; k < changes.length(); ++k) {
        release.changes.add(changes.getString(k));
      }
      releases.add(release);
    }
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

  private static Set<String> names(JSONArray array) throws Exception {
    Set<String> names = new HashSet<>();
    for (int i = 0; array != null && i < array.length(); ++i) {
      names.add(array.getString(i));
    }
    return names;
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
