package com.mgshd.recomp;

import android.content.Context;

import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Play over the internet: players with the same code meet on the server, see server/relay.py. */
final class Rooms {
  static final int LENGTH = 6;
  /** The room for everybody. It has a letter that codes do not have. */
  static final String PUBLIC = "PUBLIC";
  /** Without letters and digits that look alike. */
  private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  private static final Pattern SERVER = Pattern.compile("([A-Za-z0-9.-]{1,200}) ([0-9]{2,5})");
  private static final int VERSION = 1;

  static String newCode() {
    SecureRandom random = new SecureRandom();
    StringBuilder code = new StringBuilder();
    for (int i = 0; i < LENGTH; ++i) {
      code.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
    }
    return code.toString();
  }

  /** What was typed or pasted as a code, or null if it is none. */
  static String code(String text) {
    String code = text.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "")
        .replace('0', 'O').replace('1', 'I');
    if (code.length() != LENGTH) {
      return null;
    }
    for (int i = 0; i < LENGTH; ++i) {
      if (LETTERS.indexOf(code.charAt(i)) < 0) {
        return null;
      }
    }
    return code;
  }

  /** The host and the port of the server: what was found last, or what this version came with. */
  static String server(Context context) {
    String known = Options.of(context).getString(Options.SERVER, "");
    return known.isEmpty() ? Game.of(context).server : known;
  }

  /**
   * Looks up where the server is now, and asks it. Takes up to some seconds.
   *
   * @return What the player should know, in a few words.
   */
  static String check(Context context) {
    Game game = Game.of(context);
    if (!game.serverList.isEmpty()) {
      try {
        HttpURLConnection connection = (HttpURLConnection) new URL(game.serverList).openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(4000);
        connection.setUseCaches(false);
        try (InputStream in = connection.getInputStream()) {
          byte[] text = new byte[300];
          int size = 0;
          for (int n; size < text.length && (n = in.read(text, size, text.length - size)) > 0; ) {
            size += n;
          }
          Matcher found = SERVER.matcher(new String(text, 0, size, StandardCharsets.US_ASCII).trim());
          if (found.matches()) {
            Options.of(context).edit().putString(Options.SERVER, found.group()).commit();
          }
        } finally {
          connection.disconnect();
        }
      } catch (Exception ignored) {
        // The last one is good most of the time.
      }
    }
    Matcher server = SERVER.matcher(server(context));
    if (!server.matches()) {
      return "no server yet";
    }
    try (DatagramSocket socket = new DatagramSocket()) {
      InetAddress address = null;
      for (InetAddress one : InetAddress.getAllByName(server.group(1))) {
        if (one instanceof Inet4Address) {
          address = one;
        }
      }
      if (address == null) {
        return "server not found";
      }
      byte[] ask = new byte[64];
      byte[] number = new byte[8];
      new SecureRandom().nextBytes(number);
      System.arraycopy("RXR1\u0008".getBytes(StandardCharsets.US_ASCII), 0, ask, 0, 5);
      System.arraycopy(number, 0, ask, 5, 8);
      ask[13] = 1;  // how many are in the public room
      socket.setSoTimeout(1000);
      for (int round = 0; round < 3; ++round) {
        long start = System.nanoTime();
        socket.send(new DatagramPacket(ask, ask.length, address, Integer.parseInt(server.group(2))));
        DatagramPacket answer = new DatagramPacket(new byte[64], 64);
        try {
          socket.receive(answer);
        } catch (java.net.SocketTimeoutException e) {
          continue;
        }
        byte[] data = answer.getData();
        if (answer.getLength() >= 14 && data[4] == 9 && Arrays.equals(Arrays.copyOfRange(data, 5, 13), number)) {
          if (data[13] != VERSION) {
            return "update the app";
          }
          String ready = (System.nanoTime() - start) / 1000000 + " ms";
          if (!Options.room(context).equals(PUBLIC) || answer.getLength() < 15) {
            return "server ready, " + ready;
          }
          int players = data[14] & 255;
          return (players == 0 ? "nobody there yet, " : players == 1 ? "1 player online, "
              : players + " players online, ") + ready;
        }
      }
      return "server does not answer";
    } catch (Exception e) {
      return "no internet";
    }
  }

  private Rooms() {}
}
