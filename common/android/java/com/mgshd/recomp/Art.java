package com.mgshd.recomp;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;

/**
 * The game's own picture for the start screen and the icon. The app has none: it comes from the
 * player's disc, or from the title screen when the game first shows it. It stays on the device.
 */
final class Art {
  /** The size of pictures of the title screen. */
  static final int WIDTH = 1280, HEIGHT = 720;
  private static final String SHORTCUT = "art";

  /** The size of the picture that all places and sizes are for. */
  final int width, height;
  /** The better picture, which only a complete disc has. Null without. */
  private final Art cover;
  /** The archive on the disc that has the picture and the hash of its name there. Empty without. */
  private final String archive, entry;
  /** Where the picture has text that the start screen would show in half: left, top, width, height. Null without. */
  private final int[] erase;
  /** Where the picture fades out: from and to, in percent of the part that the settings leave free. */
  final int[] fade;
  /** The name of the disc in its dashboard file, or empty if that has no picture. */
  final String disc;
  /** The square for the icon: left, top, size. */
  private final int[] icon;
  /** The game's name in the picture, for the icon: left, top, width, height, then how wide it is there and
   * how far down its middle is, in percent. Null without. */
  private final int[] logo;
  /** What has to be in the middle of the left half: x, y and the width that has to fit there. */
  final int[] focus;
  /** Whether the picture has the name of the game in it. */
  final boolean named;
  /** Where the title is, and how its letters look, see TitleArt. Null without. */
  final int[] title;
  final byte[] letters;
  /** Whether the picture is the one just before the letters appear. */
  final boolean before;
  /** Where something blinks that the picture should not have. */
  final int[] blink;
  /** Below this line there is only text, which the picture fades out before. 0 without. */
  final int floor;

  Art(JSONObject json) throws Exception {
    width = json.optInt("width", WIDTH);
    height = json.optInt("height", HEIGHT);
    cover = json.has("cover") ? new Art(json.getJSONObject("cover")) : null;
    archive = json.optString("archive");
    entry = json.optString("entry");
    erase = json.has("erase") ? numbers(json.getJSONArray("erase")) : null;
    fade = json.has("fade") ? numbers(json.getJSONArray("fade")) : new int[] {86, 106};
    disc = json.optString("disc");
    icon = numbers(json.getJSONArray("icon"));
    logo = json.has("logo") ? numbers(json.getJSONArray("logo")) : null;
    focus = numbers(json.getJSONArray("focus"));
    named = json.optBoolean("named");
    before = json.optBoolean("before");
    title = json.has("title") ? numbers(json.getJSONArray("title")) : null;
    floor = json.optInt("floor");
    blink = json.has("blink") ? numbers(json.getJSONArray("blink")) : null;
    letters = title == null ? null : Base64.getDecoder().decode(json.getString("letters"));
  }

  private static int[] numbers(JSONArray array) throws Exception {
    int[] numbers = new int[array.length()];
    for (int i = 0; i < numbers.length; ++i) {
      numbers[i] = array.getInt(i);
    }
    return numbers;
  }

  private static File coverFile(Context context) {
    return new File(context.getFilesDir(), "cover.jpg");
  }

  /** The best picture that there is so far. It may not exist. */
  static File file(Context context) {
    return coverFile(context).isFile() ? coverFile(context) : new File(context.getFilesDir(), "art.jpg");
  }

  /** What is where in that picture. */
  static Art of(Context context) {
    Art art = Game.of(context).art;
    return art != null && art.cover != null && coverFile(context).isFile() ? art.cover : art;
  }

  static Bitmap load(Context context) {
    return file(context).isFile() ? BitmapFactory.decodeFile(file(context).getPath()) : null;
  }

  /** Reads the picture from the chosen disc, or from the complete one that a trimmed copy was made of. */
  static synchronized void fromDisc(Context context) {
    if (!fromDisc(context, Options.of(context).getString(Options.DISC, ""))) {
      fromDisc(context, Options.of(context).getString(Options.OLD_DISC, ""));
    }
  }

  /** Returns whether there is a new picture. */
  private static boolean fromDisc(Context context, String uri) {
    Art art = Game.of(context).art;
    if (art == null || art.disc.isEmpty() && art.cover == null || uri.isEmpty()
        || (art.cover == null ? file(context) : coverFile(context)).isFile()) {
      return false;
    }
    try (ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(Uri.parse(uri), "r");
        FileInputStream image = new FileInputStream(file.getFileDescriptor())) {
      Disc disc = new Disc(image.getChannel());
      if (art.cover != null) {
        return art.cover.fromArchive(context, disc);
      }
      byte[] dashboard = disc.file("nxeart");
      byte[] picture = dashboard == null ? null : packed(dashboard, art.disc, "nxebg.jpg");
      if (picture == null) {
        return false;
      }
      save(context, file(context), out -> out.write(picture));
      return true;
    } catch (Exception e) {
      Log.w("MGS2", "No picture from the disc", e);
      return false;
    }
  }

  private boolean fromArchive(Context context, Disc disc) throws IOException {
    Disc.Entry file = disc.locate(archive);
    byte[] packed = file == null ? null : new Archive(disc, file).read(entry);
    int[] pixels = packed == null ? null : Archive.pixels(packed, width, height);
    if (pixels == null) {
      return false;  // for example a trimmed disc image
    }
    if (erase != null) {
      erase(pixels, width, erase);
    }
    Bitmap picture = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    save(context, coverFile(context), out -> picture.compress(Bitmap.CompressFormat.JPEG, 93, out));
    return true;
  }

  /** Fills a part of a picture from what is on its left and on its right. */
  static void erase(int[] pixels, int across, int[] part) {
    int left = part[0], top = part[1], width = part[2], height = part[3], edge = 12, around = 20, soft = 24;
    float[][] sides = new float[2][height * 3];
    for (int side = 0; side < 2; ++side) {
      for (int y = 0; y < height; ++y) {
        float[] sum = new float[3];
        for (int near = -around; near <= around; ++near) {
          int row = (top + Math.max(0, Math.min(height - 1, y + near))) * across + (side == 0 ? left - edge : left + width);
          for (int x = 0; x < edge; ++x) {
            for (int c = 0; c < 3; ++c) {
              sum[c] += pixels[row + x] >> 8 * c & 255;
            }
          }
        }
        for (int c = 0; c < 3; ++c) {
          sides[side][y * 3 + c] = sum[c] / ((2 * around + 1) * edge);
        }
      }
    }
    for (int y = 0; y < height; ++y) {
      float much = Math.min(1, Math.min(y, height - 1 - y) / (float) soft);
      for (int x = 0; x < width; ++x) {
        int at = (top + y) * across + left + x, color = 0xFF000000;
        float right = x / (float) (width - 1);
        for (int c = 0; c < 3; ++c) {
          float fill = sides[0][y * 3 + c] * (1 - right) + sides[1][y * 3 + c] * right;
          color |= Math.round((pixels[at] >> 8 * c & 255) * (1 - much) + fill * much) << 8 * c;
        }
        pixels[at] = color;
      }
    }
  }

  interface Writer {
    void write(FileOutputStream out) throws IOException;
  }

  /** The other process never sees half a file. */
  static void save(Context context, File file, Writer writer) throws IOException {
    File part = new File(context.getFilesDir(), "art.part");
    try (FileOutputStream out = new FileOutputStream(part)) {
      writer.write(out);
    }
    if (!part.renameTo(file)) {
      throw new IOException("The picture was not saved.");
    }
  }

  /**
   * A file of a package as the console's dashboard has them (STFS), or null if there is none or the
   * package has another name.
   */
  static byte[] packed(byte[] file, String name, String wanted) {
    ByteBuffer data = ByteBuffer.wrap(file);
    if (file.length < 0xA000 || !new String(file, 0x1691, 0x80, StandardCharsets.UTF_16BE).trim().equals(name)) {
      return null;
    }
    int base = data.getInt(0x340) + 0xFFF & ~0xFFF;
    int tables = (file[0x37B] & 1) != 0 ? 1 : 2;
    int first = low(file, 0x37E);
    for (int at = block(base, tables, first), end = at + 4096; at + 64 <= Math.min(end, file.length); at += 64) {
      int length = file[at + 0x28] & 63;
      if (length != 0 && new String(file, at, length, StandardCharsets.US_ASCII).equalsIgnoreCase(wanted)) {
        int size = data.getInt(at + 0x34), start = low(file, at + 0x2F);
        if (size <= 0 || size > file.length) {
          return null;
        }
        byte[] found = new byte[size];
        for (int done = 0; done < size; done += 4096) {
          int from = block(base, tables, start + done / 4096), count = Math.min(4096, size - done);
          if (from + count > file.length) {
            return null;
          }
          System.arraycopy(file, from, found, done, count);
        }
        return found;
      }
    }
    return null;
  }

  private static int low(byte[] file, int at) {
    return file[at] & 255 | (file[at + 1] & 255) << 8 | (file[at + 2] & 255) << 16;
  }

  /** Where a block is: hash tables stand before every 170 blocks. */
  private static int block(int base, int tables, int index) {
    int place = index + (index / 170 + 1) * tables;
    if (index >= 170) {
      place += (index / 28900 + 1) * tables;
    }
    return base + place * 4096;
  }

  /** The icon with the margin that launchers cut off in their own shape. */
  private Bitmap icon(Bitmap picture) {
    int size = 432;
    Bitmap image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(image);
    canvas.drawColor(Look.ABYSS);
    // 72 of 108 parts of it are sure to be seen.
    float scale = size * 72f / 108 / icon[2], margin = size * 18f / 108;
    canvas.translate(margin, margin);
    canvas.scale(scale, scale);
    canvas.translate(-icon[0], -icon[1]);
    Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    canvas.drawBitmap(picture, null, new Rect(0, 0, width, height), smooth);
    if (logo != null) {  // the title again, smaller, where a round icon does not cut it off
      canvas.setMatrix(null);
      float seen = size * 72f / 108, wide = seen * logo[4] / 100, high = wide * logo[3] / logo[2];
      float left = (size - wide) / 2, top = margin + seen * logo[5] / 100 - high / 2, soft = high * 0.9f;
      int clear = Look.ABYSS & 0xFFFFFF, dark = 0xD2000000 | clear;
      Paint band = new Paint();
      band.setShader(new LinearGradient(0, top - soft, 0, top + high + soft, new int[] {clear, dark, dark, clear},
          new float[] {0, soft / (high + 2 * soft), 1 - soft / (high + 2 * soft), 1}, Shader.TileMode.CLAMP));
      canvas.drawPaint(band);
      smooth.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.LIGHTEN));
      float across = picture.getWidth() / (float) width;
      canvas.drawBitmap(picture, new Rect(Math.round(logo[0] * across), Math.round(logo[1] * across),
          Math.round((logo[0] + logo[2]) * across), Math.round((logo[1] + logo[3]) * across)),
          new RectF(left, top, left + wide, top + high), smooth);
    }
    return image;
  }

  /** The icon in the shape that this device gives to icons, or null without a picture. */
  static Bitmap roundIcon(Context context) {
    Art art = of(context);
    Bitmap picture = art == null ? null : load(context);
    if (picture == null) {
      return null;
    }
    int size = 288;
    Bitmap image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    AdaptiveIconDrawable icon = new AdaptiveIconDrawable(new ColorDrawable(Look.ABYSS),
        new BitmapDrawable(context.getResources(), art.icon(picture)));
    icon.setBounds(0, 0, size, size);
    icon.draw(new Canvas(image));
    return image;
  }

  private static ShortcutInfo shortcut(Context context, Bitmap picture) {
    Game game = Game.of(context);
    return new ShortcutInfo.Builder(context, SHORTCUT).setShortLabel(game.title)
        .setIcon(Icon.createWithAdaptiveBitmap(of(context).icon(picture)))
        .setIntent(new Intent(context, LauncherActivity.class).setAction(Intent.ACTION_MAIN)).build();
  }

  static boolean canAddIcon(Context context) {
    ShortcutManager manager = context.getSystemService(ShortcutManager.class);
    return IconWidget.isSupported(context) || manager != null && manager.isRequestPinShortcutSupported();
  }

  /** Asks Android to put an icon with the picture on the home screen. Returns whether it can. */
  static boolean addIcon(Context context, Bitmap picture) {
    if (IconWidget.add(context)) {
      return true;
    }
    ShortcutManager manager = context.getSystemService(ShortcutManager.class);
    if (manager == null || !manager.isRequestPinShortcutSupported()) {
      return false;
    }
    ShortcutInfo shortcut = shortcut(context, picture);
    for (ShortcutInfo old : manager.getPinnedShortcuts()) {
      if (old.getId().equals(SHORTCUT)) {
        manager.updateShortcuts(Collections.singletonList(shortcut));
      }
    }
    return manager.requestPinShortcut(shortcut, null);
  }
}
