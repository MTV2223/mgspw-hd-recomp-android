package com.mgshd.recomp;

import android.content.Context;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** GPU driver packages in the adrenotools format: a ZIP with meta.json and the driver library. */
final class Drivers {
  /** In assets/drivers. */
  private static final String INCLUDED = "turnip-mrpurple-T31v2";
  private static final long MAX_BYTES = 256L << 20;

  static final class Driver {
    final File folder;
    final String name, library;

    Driver(File folder) throws Exception {
      this.folder = folder;
      JSONObject meta = new JSONObject(new String(
          Files.readAllBytes(new File(folder, "meta.json").toPath()), StandardCharsets.UTF_8));
      library = meta.getString("libraryName");
      if (!library.matches("[A-Za-z0-9_.+-]+") || !new File(folder, library).isFile()) {
        throw new IOException("The package does not contain its driver library.");
      }
      if (meta.optInt("minApi", 0) > Build.VERSION.SDK_INT) {
        throw new IOException("This driver needs a newer Android version.");
      }
      String version = meta.optString("driverVersion", "");
      name = meta.optString("name", library) + (version.isEmpty() ? "" : " (" + version + ")");
    }
  }

  /** Driver libraries must be in private storage, or Android refuses to load them. */
  private static File root(Context context) {
    return new File(context.getFilesDir(), "drivers");
  }

  static List<Driver> list(Context context) {
    List<Driver> found = new ArrayList<>();
    File[] folders = root(context).listFiles(File::isDirectory);
    if (folders != null) {
      for (File folder : folders) {
        try {
          found.add(new Driver(folder));
        } catch (Exception ignored) {
          // An unfinished import.
        }
      }
    }
    found.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
    return found;
  }

  /** The chosen driver, or null for the one of the device. */
  static Driver selected(Context context) {
    String id = Options.of(context).getString(Options.DRIVER, "");
    for (Driver driver : list(context)) {
      if (driver.folder.getName().equals(id)) {
        return driver;
      }
    }
    return null;
  }

  /**
   * Unpacks the driver that comes with the app. It becomes the chosen one unless the player has
   * chosen before, or the GPU is not one it is for.
   */
  static void addIncluded(Context context) {
    File folder = new File(root(context), INCLUDED);
    if (!new File(folder, "meta.json").isFile()) {
      File unfinished = new File(root(context), INCLUDED + ".tmp");
      delete(unfinished);
      if (!unfinished.mkdirs()) {
        return;
      }
      try (InputStream raw = context.getAssets().open("drivers/" + INCLUDED + ".zip")) {
        unzip(raw, unfinished);
        if (!unfinished.renameTo(folder)) {
          throw new IOException("Could not move the driver.");
        }
      } catch (IOException e) {
        delete(unfinished);
        return;
      }
    }
    if (!Options.of(context).contains(Options.DRIVER) && isSupportedGpu()) {
      Options.of(context).edit().putString(Options.DRIVER, INCLUDED).commit();
    }
  }

  static boolean isIncluded(Driver driver) {
    return driver.folder.getName().equals(INCLUDED);
  }

  /** Whether this is an Adreno 6xx or 7xx, going by the kernel's name for it. */
  private static boolean isSupportedGpu() {
    try {
      String model = new String(Files.readAllBytes(
          new File("/sys/class/kgsl/kgsl-3d0/gpu_model").toPath()), StandardCharsets.UTF_8);
      return model.trim().matches("(?i)adreno\\D*[67]\\d\\d.*");
    } catch (Exception e) {
      return Build.VERSION.SDK_INT >= 31
          && Build.SOC_MODEL.matches("(QCS8550|SM8[1-6]50|SM8475|QCS8250|SM8[1-6]50P).*");
    }
  }

  static Driver install(Context context, Uri zip) throws Exception {
    File folder = new File(root(context), "d" + System.currentTimeMillis());
    if (!folder.mkdirs()) {
      throw new IOException("Could not create the driver folder.");
    }
    try (InputStream raw = context.getContentResolver().openInputStream(zip)) {
      unzip(raw, folder);
      return new Driver(folder);
    } catch (Exception e) {
      delete(folder);
      throw e;
    }
  }

  static void delete(File folder) {
    File[] files = folder.listFiles();
    if (files != null) {
      for (File file : files) {
        file.delete();
      }
    }
    folder.delete();
  }

  /** Extracts by file name only, so an entry can never leave the folder. */
  private static void unzip(InputStream raw, File folder) throws IOException {
    long total = 0;
    byte[] buffer = new byte[1 << 16];
    try (ZipInputStream in = new ZipInputStream(raw)) {
      for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
        String name = new File(entry.getName()).getName();
        if (entry.isDirectory() || name.isEmpty() || name.equals("..") || name.equals(".")) {
          continue;
        }
        try (OutputStream out = new FileOutputStream(new File(folder, name))) {
          for (int n; (n = in.read(buffer)) > 0; ) {
            total += n;
            if (total > MAX_BYTES) {
              throw new IOException("The package is too large for a driver.");
            }
            out.write(buffer, 0, n);
          }
        }
      }
    }
    if (!new File(folder, "meta.json").isFile()) {
      throw new IOException("This ZIP has no meta.json. Pick an adrenotools driver package.");
    }
  }

  private Drivers() {}
}
