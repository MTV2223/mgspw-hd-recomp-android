package com.mgshd.recomp;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Collects the game's logs and Android's own crash records in one ZIP in the Download folder. */
final class Logs {
  static Uri save(Context context) throws IOException {
    String name = Game.of(context).id + "-logs-" + System.currentTimeMillis() / 1000 + ".zip";
    ContentValues values = new ContentValues();
    values.put(MediaStore.Downloads.DISPLAY_NAME, name);
    values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
    Uri target =
        context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
    if (target == null) {
      throw new IOException("Android did not create the file.");
    }
    try (OutputStream out = context.getContentResolver().openOutputStream(target);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      StringBuilder about = new StringBuilder();
      about.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ")
          .append(Build.VERSION.RELEASE).append(", ").append(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE).append('\n');
      Drivers.Driver driver = Drivers.selected(context);
      about.append("driver: ").append(driver == null ? "device" : driver.name).append('\n');
      about.append("recording: ").append(Options.RECORD_NAMES[Options.record(context)]).append('\n');
      about.append("new graphics path: ").append(Options.fastGraphics(context)).append('\n');
      about.append("app: ").append(version(context)).append('\n');
      addExits(context, zip, about);
      add(zip, "about.txt", about.toString().getBytes(StandardCharsets.UTF_8));
      if (TitleArt.log(context).isFile()) {
        add(zip, "title-art.log", Files.readAllBytes(TitleArt.log(context).toPath()));
      }
      File build = BuildService.log(context);
      if (build.isFile()) {
        add(zip, "build.log", Files.readAllBytes(build.toPath()));
      }
      File[] boxes = new File(context.getFilesDir(), "blackbox").listFiles();
      if (boxes != null) {
        for (File box : boxes) {
          add(zip, box.getName(), Files.readAllBytes(box.toPath()));
        }
      }
      File[] logs = new File(context.getExternalFilesDir(null), Game.of(context).id + "/logs").listFiles();
      if (logs != null) {
        Arrays.sort(logs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        int kept = 0, recordings = 0;
        for (int i = 0; i < logs.length; i++) {
          boolean recording = logs[i].getName().contains(".csv");
          if (logs[i].isFile() && (recording ? recordings++ < 9 : kept++ < 5)) {
            add(zip, logs[i].getName(), Files.readAllBytes(logs[i].toPath()));
          }
        }
      }
    }
    return target;
  }

  /** Different for each build that players get, also if two have the same version. */
  static String build(Context context) {
    try {
      return version(context) + "-"
          + context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
    } catch (Exception e) {
      return version(context);
    }
  }

  static String version(Context context) {
    try {
      return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
    } catch (Exception e) {
      return "?";
    }
  }

  private static void addExits(Context context, ZipOutputStream zip, StringBuilder about)
      throws IOException {
    ActivityManager manager = context.getSystemService(ActivityManager.class);
    List<ApplicationExitInfo> exits =
        manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 10);
    int index = 0;
    for (ApplicationExitInfo exit : exits) {
      about.append("exit ").append(index).append(": ").append(new Date(exit.getTimestamp()))
          .append(' ').append(exit).append('\n');
      try (InputStream trace = exit.getTraceInputStream()) {
        if (trace != null) {
          add(zip, "android-crash-" + index + ".pb", Game.read(trace));
        }
      } catch (IOException e) {
        about.append("  no trace: ").append(e.getMessage()).append('\n');
      }
      index++;
    }
  }

  private static void add(ZipOutputStream zip, String name, byte[] data) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(data);
    zip.closeEntry();
  }

  private Logs() {}
}
