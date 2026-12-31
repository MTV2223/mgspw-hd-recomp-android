package com.mgshd.recomp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Waits for the game's title screen and keeps one picture of it for the start screen and the icon. */
final class TitleArt extends Thread {
  private static final int EVERY = 160;
  private static final long GIVE_UP = 15 * 60 * 1000;

  private static native boolean nativeStart(int everyMs);
  private static native boolean nativeTake(int[] pixels, int width, int height);

  private final Context context;
  private final Art art;

  TitleArt(Context context, Art art) {
    super("TitleArt");
    this.context = context;
    this.art = art;
  }

  /** What happened the last time, for the logs. */
  static File log(Context context) {
    return new File(context.getFilesDir(), "title-art.log");
  }

  @Override
  public void run() {
    TitleWatch watch = new TitleWatch(art.title, art.letters, art.before, art.blink);
    String end = "never saw the title screen";
    try {
      long began = System.currentTimeMillis();
      boolean started = false;
      int[] pixels = null;
      while (System.currentTimeMillis() - began < GIVE_UP) {
        Thread.sleep(started ? 30 : 500);
        try {
          if (!started && !(started = nativeStart(EVERY))) {
            continue;
          }
          pixels = pixels == null ? new int[TitleWatch.WIDTH * TitleWatch.HEIGHT] : pixels;
          if (!nativeTake(pixels, TitleWatch.WIDTH, TitleWatch.HEIGHT)) {
            continue;
          }
        } catch (UnsatisfiedLinkError e) {  // the game is not loaded yet
          continue;
        }
        int[] kept = watch.next(pixels, System.currentTimeMillis());
        pixels = null;  // the other one may keep it
        if (kept != null) {
          save(kept);
          end = "saved";
          break;
        }
        note(watch, "looking", false);
      }
      if (started) {
        nativeStart(0);
      }
    } catch (Exception | OutOfMemoryError e) {
      end = e.toString();
    }
    note(watch, end, true);
  }

  private void note(TitleWatch watch, String state, boolean always) {
    if (!always && watch.seen % 50 != 1) {
      return;
    }
    try (FileOutputStream out = new FileOutputStream(log(context))) {
      out.write((state + ", " + watch.seen + " pictures, most like the title " + watch.highest + "\n")
          .getBytes(StandardCharsets.UTF_8));
    } catch (java.io.IOException ignored) {
      // Only for the log.
    }
  }

  private void save(int[] pixels) throws java.io.IOException {
    Bitmap picture = Bitmap.createBitmap(TitleWatch.WIDTH, TitleWatch.HEIGHT, Bitmap.Config.ARGB_8888);
    picture.setPixels(pixels, 0, TitleWatch.WIDTH, 0, 0, TitleWatch.WIDTH, TitleWatch.HEIGHT);
    if (art.floor > 0) {
      Paint fade = new Paint();
      fade.setShader(new LinearGradient(0, art.floor - 40, 0, art.floor, Look.ABYSS & 0xFFFFFF, Look.ABYSS,
          Shader.TileMode.CLAMP));
      new Canvas(picture).drawRect(0, art.floor - 40, Art.WIDTH, Art.HEIGHT, fade);
    }
    Art.save(context, new java.io.File(context.getFilesDir(), "art.jpg"), out -> picture.compress(Bitmap.CompressFormat.JPEG, 93, out));
  }
}
