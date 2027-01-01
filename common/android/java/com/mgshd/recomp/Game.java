package com.mgshd.recomp;

import android.content.Context;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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

  /** A resolution that the player can choose. */
  static final class Picture {
    final String name;
    /** The size that the game draws at in 48ths of its own, 0 for its own. */
    final int size;
    /** The height of the picture that Android gets and enlarges to the screen, 0 for the screen's. */
    final int height;
    /** Whether the game enlarges it with a filter that keeps edges sharp. */
    final boolean sharp;

    Picture(JSONObject json) throws Exception {
      name = json.getString("name");
      size = json.optInt("size");
      height = json.optInt("height");
      sharp = json.optBoolean("sharp");
    }
  }

  /** The apps of this collection: id, name and page. */
  static final String[][] PROJECTS = {
      {"mgs2", "MGS2: Sons of Liberty", "https://github.com/MTV2223/mgs2-hd-recomp-android"},
      {"mgs3", "MGS3: Snake Eater", "https://github.com/MTV2223/mgs3-hd-recomp-android"},
      {"mgspw", "Peace Walker", "https://github.com/MTV2223/mgspw-hd-recomp-android"},
      {"mgsgz", "Ground Zeroes", "https://github.com/MTV2223/mgsgz-recomp-android"},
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
  /** Whether the renderer can leave out every second frame, for games that count frames. */
  final boolean halfRate;
  /** Whether its Xbox LIVE modes work with other devices in the local network. */
  final boolean online;
  /** Where a file says which server the rooms are on, and which one it was for this version. */
  final String serverList, server;
  /** The resolutions to choose from, the default at defaultPicture. Empty if there is no choice. */
  final List<Picture> pictures = new ArrayList<>();
  final int defaultPicture;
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
  /** Where the game's own picture is, or null. */
  final Art art;
  /** Changes with everything that the compiled parts of the game depend on. Empty in own builds. */
  String parts = "";

  private Game(JSONObject json) throws Exception {
    id = json.getString("id");
    title = json.getString("title");
    gyro = json.optBoolean("gyro");
    stealthPad = json.optBoolean("stealth_pad");
    frameLimit = json.optBoolean("frame_limit");
    halfRate = json.optBoolean("half_rate");
    online = json.optBoolean("online");
    serverList = json.optString("server_list");
    server = json.optString("server");
    JSONArray sizes = json.optJSONArray("pictures");
    for (int i = 0; sizes != null && i < sizes.length(); ++i) {
      pictures.add(new Picture(sizes.getJSONObject(i)));
    }
    defaultPicture = json.optInt("default_picture");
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
    art = json.has("art") ? new Art(json.getJSONObject("art")) : null;
    JSONArray colors = json.optJSONArray("colors");
    if (colors != null) {
      Look.setColors(color(colors, 0), color(colors, 1), color(colors, 2), color(colors, 3),
          color(colors, 4), color(colors, 5), color(colors, 6));
    }
  }

  /** The app's own page on GitHub, or empty. */
  String page() {
    for (String[] project : PROJECTS) {
      if (project[0].equals(id)) {
        return project[2];
      }
    }
    return "";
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
        loaded = new Game(new JSONObject(new String(read(in), StandardCharsets.UTF_8)));
        try (InputStream key = context.getAssets().open("parts.txt")) {
          loaded.parts = new String(read(key), StandardCharsets.UTF_8).trim();
        } catch (java.io.FileNotFoundException ignored) {
          // The game's code is in the app.
        }
      } catch (Exception e) {
        throw new IllegalStateException("assets/game.json is damaged", e);
      }
    }
    return loaded;
  }

  /** InputStream.readAllBytes, which Android has only since version 13. */
  static byte[] read(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[1 << 14];
    for (int n; (n = in.read(buffer)) > 0; ) {
      out.write(buffer, 0, n);
    }
    return out.toByteArray();
  }
}
