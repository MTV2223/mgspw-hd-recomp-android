package com.mgshd.recomp;

import java.util.ArrayDeque;

/** Finds the title screen in the pictures of the game, and which of them to keep. No Android in here. */
final class TitleWatch {
  static final int WIDTH = 1280, HEIGHT = 720;
  /** The letters of the title are compared in a grid of this size. */
  static final int COLUMNS = 96, ROWS = 16;

  /** Where the letters are and where something blinks, as left, top, width, height. */
  private final int[] title, blink;
  private final byte[] letters;
  /** Whether to keep the picture just before the letters appear. */
  private final boolean before;
  /** The last pictures without the title, the newest at the end. */
  private final ArrayDeque<int[]> clean = new ArrayDeque<>();
  private int[] best;
  private float bestBlink;
  private long since;
  /** The most that a picture was like the title, for the log. */
  float highest;
  int seen;

  TitleWatch(int[] title, byte[] letters, boolean before, int[] blink) {
    this.title = title;
    this.letters = letters;
    this.before = before;
    this.blink = blink;
  }

  /**
   * Takes the next picture.
   *
   * @param now The time in milliseconds.
   * @return The picture to keep, once there is one, or null.
   */
  int[] next(int[] picture, long now) {
    float score = likeness(part(picture, title), letters);
    highest = Math.max(highest, score);
    ++seen;
    if (before) {
      if (score > 0.5f) {
        for (int[] one : clean) {  // the newest ones may have a trace of the letters
          if (brighten(one)) {
            return one;
          }
        }
        clean.clear();  // it was too dark, so wait for the next time
      } else if (score < 0.08f) {  // between the two the letters are already there, but faint
        clean.add(picture);
        if (clean.size() > 3) {
          clean.poll();
        }
      }
      return null;
    }
    if (score < 0.9f) {
      // The player went on. A picture from after the fade is good even if it was only a moment.
      int[] found = best;
      since = 0;
      best = null;
      return found;
    }
    since = since == 0 ? now : since;
    if (now - since < 2500) {  // it is still fading in
      return null;
    }
    float light = 0;
    for (float cell : part(picture, blink)) {
      light += cell;
    }
    if (best == null || light < bestBlink) {
      best = picture;
      bestBlink = light;
    }
    return now - since > 5000 ? best : null;
  }

  /** The picture is from the middle of a fade from black. Returns false if it is too early in it. */
  private static boolean brighten(int[] pixels) {
    int[] count = new int[256];
    for (int pixel : pixels) {
      ++count[Math.max(Math.max(pixel >> 16 & 255, pixel >> 8 & 255), pixel & 255)];
    }
    int brightest = 255;
    for (int left = pixels.length / 200; brightest > 1 && (left -= count[brightest]) > 0; ) {
      --brightest;
    }
    if (brightest < 45) {
      return false;
    }
    float gain = Math.max(1, 225f / brightest);
    for (int i = 0; i < pixels.length; ++i) {
      int pixel = pixels[i];
      pixels[i] = 0xFF000000 | Math.min(255, Math.round((pixel >> 16 & 255) * gain)) << 16
          | Math.min(255, Math.round((pixel >> 8 & 255) * gain)) << 8
          | Math.min(255, Math.round((pixel & 255) * gain));
    }
    return true;
  }

  /** The average brightness of each cell of the grid over a part of the picture: left, top, width, height. */
  private static float[] part(int[] picture, int[] at) {
    int[] pixels = new int[at[2] * at[3]];
    for (int y = 0; y < at[3]; ++y) {
      System.arraycopy(picture, (at[1] + y) * WIDTH + at[0], pixels, y * at[2], at[2]);
    }
    return cells(pixels, at[2], at[3]);
  }

  static float[] cells(int[] pixels, int width, int height) {
    int w = width / COLUMNS, h = height / ROWS;
    float[] cells = new float[COLUMNS * ROWS];
    for (int y = 0; y < h * ROWS; ++y) {
      for (int x = 0; x < w * COLUMNS; ++x) {
        int pixel = pixels[y * width + x];
        cells[y / h * COLUMNS + x / w] +=
            (0.30f * (pixel >> 16 & 255) + 0.59f * (pixel >> 8 & 255) + 0.11f * (pixel & 255)) / (w * h);
      }
    }
    return cells;
  }

  /** How much the details of the cells are like the letters, 1 for the same at any brightness. */
  static float likeness(float[] cells, byte[] letters) {
    float[] detail = new float[cells.length];
    double mean = 0, meanLetters = 0;
    for (int y = 0; y < ROWS; ++y) {
      for (int x = 0; x < COLUMNS; ++x) {
        float around = 0;
        for (int j = -2; j <= 2; ++j) {
          for (int i = -4; i <= 4; ++i) {
            around += cells[Math.min(ROWS - 1, Math.max(0, y + j)) * COLUMNS
                + Math.min(COLUMNS - 1, Math.max(0, x + i))];
          }
        }
        int at = y * COLUMNS + x;
        detail[at] = cells[at] - around / 45;
        mean += detail[at] / cells.length;
        meanLetters += (double) letters[at] / cells.length;
      }
    }
    double both = 0, one = 0, other = 0;
    for (int i = 0; i < detail.length; ++i) {
      double a = detail[i] - mean, b = letters[i] - meanLetters;
      both += a * b;
      one += a * a;
      other += b * b;
    }
    return one / detail.length < 0.02 ? 0 : (float) (both / Math.sqrt(one * other));
  }
}
