package com.mgshd.recomp;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What is new since this version: the messages for all apps of the collection, and the newest release. */
final class Live {
  /** A message for the start screen. It is only shown as text, and a link opens only when the player wants it. */
  static final class Message {
    String title = "", text = "", link = "";
    private String from = "", until = "", games = "";

    /** @param today Such as 2027-01-31. */
    boolean isOn(String today, String game) {
      return (games.isEmpty() || games.contains("," + game + ",")) && (!title.isEmpty() || !text.isEmpty())
          && (from.isEmpty() || from.compareTo(today) <= 0) && (until.isEmpty() || until.compareTo(today) >= 0);
    }
  }

  private static final Pattern LINE = Pattern.compile("(?i)\\s*(title|text|for|from|until|link)\\s*:\\s*(.*?)\\s*");
  private static final Pattern DATE = Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})");
  private static final Pattern VERSION = Pattern.compile("v?(\\d{1,4}(?:\\.\\d{1,4}){1,3})");
  /** One file for all apps, so that news has to be written only once. */
  private static final String MESSAGES =
      "https://raw.githubusercontent.com/MTV2223/mgspw-hd-recomp-android/main/live/messages.txt";
  private static final int MOST = 3, LONGEST = 600, FILE = 16384;
  private static final long AGAIN = 10 * 60 * 1000;
  private static long asked;

  /** Asks GitHub, at most every ten minutes. Blocks. Returns whether it did. */
  static synchronized boolean load(Context context) {
    String page = Game.of(context).page();
    long now = android.os.SystemClock.elapsedRealtime();
    if (page.isEmpty() || asked != 0 && now - asked < AGAIN) {
      return false;
    }
    asked = now;
    try {
      String text = read(MESSAGES);
      Options.of(context).edit().putString(Options.MESSAGES, text).commit();
    } catch (IOException e) {
      asked = 0;  // there is no internet: the last ones stay until their day is over
    }
    try {
      String newest = newest(page);
      Options.of(context).edit().putString(Options.NEWEST, newest).commit();
    } catch (IOException ignored) {
      // Next time.
    }
    return true;
  }

  private static HttpURLConnection connect(String address) throws IOException {
    HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
    connection.setConnectTimeout(5000);
    connection.setReadTimeout(5000);
    connection.setUseCaches(false);
    return connection;
  }

  /** The text of a small file, empty if there is none. */
  static String read(String address) throws IOException {
    HttpURLConnection connection = connect(address);
    try {
      if (connection.getResponseCode() == 404) {
        return "";
      }
      try (InputStream in = connection.getInputStream()) {
        byte[] data = new byte[FILE];
        int size = 0;
        for (int n; size < data.length && (n = in.read(data, size, data.length - size)) > 0; ) {
          size += n;
        }
        return new String(data, 0, size, StandardCharsets.UTF_8);
      }
    } finally {
      connection.disconnect();
    }
  }

  /** The version of the latest release: its page is an address with the version at the end. */
  static String newest(String page) throws IOException {
    HttpURLConnection connection = connect(page + "/releases/latest");
    connection.setInstanceFollowRedirects(false);
    try {
      String to = connection.getHeaderField("Location");
      Matcher version = VERSION.matcher(to == null ? "" : to.substring(to.lastIndexOf('/') + 1));
      return version.matches() ? version.group(1) : "";
    } finally {
      connection.disconnect();
    }
  }

  /** Whether a version such as 0.15 is newer than another one. */
  static boolean isNewer(String version, String than) {
    if (!VERSION.matcher(version).matches() || !VERSION.matcher(than).matches()) {
      return false;
    }
    String[] a = version.split("\\."), b = than.split("\\.");
    for (int i = 0; i < Math.max(a.length, b.length); ++i) {
      int difference = (i < a.length ? Integer.parseInt(a[i]) : 0) - (i < b.length ? Integer.parseInt(b[i]) : 0);
      if (difference != 0) {
        return difference > 0;
      }
    }
    return false;
  }

  /** The messages for a day and a game, such as mgs2. Mistakes in the file must not break the app, so unknown lines are left out. */
  static List<Message> messages(String file, String today, String game) {
    List<Message> all = new ArrayList<>();
    Message last = null;
    for (String line : file.replace("\uFEFF", "").split("\r\n|\r|\n")) {
      Matcher part = LINE.matcher(line);
      if (line.trim().startsWith("#") || !part.matches()) {
        continue;
      }
      String name = part.group(1).toLowerCase(Locale.ROOT), value = part.group(2);
      if (name.equals("title") || last == null) {
        last = new Message();
        all.add(last);
      }
      switch (name) {
        case "title":
          last.title = cut(value, 80);
          break;
        case "text":
          last.text = cut(last.text.isEmpty() ? value : last.text + "\n" + value, LONGEST);
          break;
        case "link":
          last.link = value.startsWith("https://") ? value : "";
          break;
        case "for":
          last.games = games(value);
          break;
        case "from":
          last.from = date(value);
          break;
        default:
          last.until = date(value);
      }
    }
    List<Message> now = new ArrayList<>();
    for (Message message : all) {
      if (message.isOn(today, game) && now.size() < MOST) {
        now.add(message);
      }
    }
    return now;
  }

  /** "MGS2, Peace Walker" as ",mgs2,mgspw,". Empty is for all. */
  private static String games(String text) {
    String names = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9,]", "");
    if (names.isEmpty() || names.equals("all") || names.equals("everyone")) {
      return "";
    }
    return ("," + names.replace(",", ",,") + ",").replace(",pw,", ",mgspw,").replace(",peacewalker,", ",mgspw,")
        .replace(",gz,", ",mgsgz,").replace(",groundzeroes,", ",mgsgz,");
  }

  private static String cut(String text, int most) {
    return text.length() <= most ? text : text.substring(0, most - 1) + "\u2026";
  }

  private static String date(String text) {
    Matcher date = DATE.matcher(text);
    return date.matches() ? String.format(Locale.ROOT, "%s-%02d-%02d", date.group(1),
        Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3))) : "";
  }
}
