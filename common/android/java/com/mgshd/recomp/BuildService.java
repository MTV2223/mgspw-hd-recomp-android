package com.mgshd.recomp;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.StructStatVfs;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** Builds the game once from the player's disc, also while the app is not on the screen. */
public class BuildService extends Service {
  /** What the start screen shows. Only used on the main thread. */
  static final class State {
    boolean building;
    /** Whether only the last step is left. */
    boolean update;
    /** Whether it makes a smaller copy of the disc instead. */
    boolean trim;
    float done;
    String step = "";
    /** Why the last build ended, or null. */
    String error;
    /** Why the last copy ended, or null. Shown once. */
    String trimError;
    long began;
  }

  static final State STATE = new State();
  /** Called on the main thread after each change. */
  static Runnable onChange;

  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final int NOTIFICATION = 1;
  private static GameBuilder builder;
  private static DiscTrimmer trimmer;
  /** In the intent: the empty file for a smaller copy of the disc. */
  static final String TRIM_TO = "trim_to";

  private PowerManager.WakeLock awake;
  private int shownPercent = -1;

  /** Whether the game's code is in the app (own builds) or was built on this device. */
  static boolean isReady(Context context) {
    return isIncluded(context) || library(context).isFile();
  }

  static boolean isIncluded(Context context) {
    return new File(context.getApplicationInfo().nativeLibraryDir,
        "lib" + Game.of(context).id + ".so").isFile();
  }

  /** Whether the compiled game is there from an earlier version, so that finishing takes seconds. */
  static boolean isUpdate(Context context) {
    return !isReady(context) && parts(context).isDirectory();
  }

  private static File parts(Context context) {
    return new File(context.getFilesDir(), "parts/" + Game.of(context).parts);
  }

  /** The built game. Another version of the app needs to link a new one. */
  static File library(Context context) {
    return new File(folder(context), "lib" + Game.of(context).id + ".so");
  }

  private static File folder(Context context) {
    return new File(context.getFilesDir(), "game/" + Logs.version(context));
  }

  static File log(Context context) {
    return new File(context.getFilesDir(), "build.log");
  }

  static void cancel() {
    if (builder != null) {
      builder.cancel();
    }
    if (trimmer != null) {
      trimmer.cancel();
    }
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    NotificationManager manager = getSystemService(NotificationManager.class);
    manager.createNotificationChannel(new NotificationChannel(
        "build", "Building the game", NotificationManager.IMPORTANCE_LOW));
    if (!STATE.building) {
      STATE.trim = intent.hasExtra(TRIM_TO);
      STATE.update = !STATE.trim && isUpdate(this);
    }
    startForeground(NOTIFICATION, notification("Starting", 0));
    if (STATE.building) {
      return START_NOT_STICKY;
    }
    STATE.building = true;
    STATE.done = 0;
    STATE.step = "Starting";
    if (STATE.trim) {
      STATE.trimError = null;
    } else {
      STATE.error = null;
    }
    STATE.began = System.currentTimeMillis();
    changed();
    awake = getSystemService(PowerManager.class)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "recomp:build");
    awake.acquire(2 * 60 * 60 * 1000L);
    Uri disc = Uri.parse(Options.of(this).getString(Options.DISC, ""));
    if (STATE.trim) {
      Uri copy = Uri.parse(intent.getStringExtra(TRIM_TO));
      new Thread(() -> trim(disc, copy), "Trim").start();
    } else {
      new Thread(() -> work(disc), "Build").start();
    }
    return START_NOT_STICKY;
  }

  /** Makes a smaller copy of the disc, and uses it from then on once it is complete and checked. */
  private void trim(Uri disc, Uri copy) {
    String error = null;
    boolean ours = false;
    try (ParcelFileDescriptor from = getContentResolver().openFileDescriptor(disc, "r");
        ParcelFileDescriptor to = getContentResolver().openFileDescriptor(copy, "rw");
        FileInputStream image = new FileInputStream(from.getFileDescriptor());
        FileOutputStream out = new FileOutputStream(to.getFileDescriptor());
        FileInputStream back = new FileInputStream(to.getFileDescriptor())) {
      // Never over a file that has something in it. It could be the disc image itself.
      if (Os.fstat(to.getFileDescriptor()).st_size != 0) {
        throw new GameBuilder.BuildException("That file already exists. Save the copy under a new name.");
      }
      ours = true;
      Options.of(this).edit().putString(Options.PARTIAL, copy.toString()).commit();
      Art.fromDisc(this);  // the copy does not have it
      DiscTrimmer made = new DiscTrimmer(image.getChannel(), Game.of(this).trim);
      MAIN.post(() -> trimmer = made);
      StructStatVfs room = Os.fstatvfs(to.getFileDescriptor());
      long free = room.f_bavail * room.f_frsize;
      if (free < made.size() + (64 << 20)) {
        throw new GameBuilder.BuildException("There is not enough space there. The copy needs "
            + gigabytes(made.size()) + ", and " + gigabytes(free) + " are free.");
      }
      int[] shown = {-1};
      made.write(out.getChannel(), back.getChannel(), (step, done) -> {
        if (shown[0] != (int) (done * 100)) {
          shown[0] = (int) (done * 100);
          progress(step, done);
        }
      });
    } catch (InterruptedException e) {
      error = "";
    } catch (GameBuilder.BuildException e) {
      error = e.getMessage();
    } catch (SecurityException | java.io.FileNotFoundException e) {
      error = "The disc image or the new file can't be opened. Choose the disc image again.";
    } catch (Exception e) {
      Log.e("Recomp", "The copy failed", e);
      String why = String.valueOf(e.getMessage());
      error = why.contains("EFBIG") || why.contains("File too large")
          ? "This storage can't hold files over 4 GB (it is formatted as FAT32). Save the copy somewhere else."
          : why.contains("ENOSPC") || why.contains("No space left") ? "The storage is full."
          : "The copy failed. " + why;
    }
    if (error != null && ours) {
      delete(this, copy);
    }
    SharedPreferences.Editor options = Options.of(this).edit().remove(Options.PARTIAL);
    if (error == null) {
      options.putString(Options.DISC, copy.toString()).putString(Options.OLD_DISC, disc.toString());
    }
    options.commit();  // on disk before the game process reads it
    String result = error;
    MAIN.post(() -> {
      STATE.trimError = result;
      finish();
    });
  }

  /** Deletes a file of the player. Returns whether Android allowed it. */
  static boolean delete(Context context, Uri file) {
    try {
      return DocumentsContract.deleteDocument(context.getContentResolver(), file);
    } catch (Exception e) {
      Log.w("Recomp", "Not deleted", e);
      return false;
    }
  }

  static String gigabytes(long bytes) {
    return String.format(java.util.Locale.ENGLISH, "%.1f GB", bytes / 1e9);
  }

  private void work(Uri disc) {
    String error = null;
    long began = System.currentTimeMillis();
    try {
      File work = new File(getFilesDir(), "building-" + Game.of(this).parts);
      File[] all = getFilesDir().listFiles();
      for (File old : all == null ? new File[0] : all) {
        if (old.getName().startsWith("building-") && !old.equals(work)) {
          GameBuilder.delete(old);
        }
      }
      long free = new StatFs(getFilesDir().getPath()).getAvailableBytes() >> 20;
      boolean update = isUpdate(this);
      if (update && free < 250) {
        throw new GameBuilder.BuildException(
            "The update needs 250 MB of free space in the device's own storage. There are " + free
                + " MB.");
      }
      if (!update && free < 1200 && !work.exists()) {
        throw new GameBuilder.BuildException(
            "Building needs 1.2 GB of free space in the device's own storage. There are "
                + free + " MB.");
      }
      ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
      getSystemService(ActivityManager.class).getMemoryInfo(memory);
      // A compiler takes up to 300 MB.
      int jobs = (int) Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(),
          (memory.availMem - memory.threshold) / (350L << 20)));
      log(this).delete();
      GameBuilder made = new GameBuilder(Game.of(this).recipe,
          new File(getApplicationInfo().nativeLibraryDir), work, parts(this), log(this), jobs,
          this::progress);
      MAIN.post(() -> builder = made);
      GameBuilder.Kit kit = () -> getAssets().open("kit.zip");
      if (update) {
        made.build(null, kit, folder(this));
      } else {
        try (ParcelFileDescriptor file = getContentResolver().openFileDescriptor(disc, "r");
            FileInputStream image = new FileInputStream(file.getFileDescriptor())) {
          made.build(image.getChannel(), kit, folder(this));
        }
      }
      // Builds of older versions.
      File[] games = new File(getFilesDir(), "game").listFiles();
      for (File game : games == null ? new File[0] : games) {
        if (!game.equals(folder(this))) {
          GameBuilder.delete(game);
        }
      }
      File[] kept = new File(getFilesDir(), "parts").listFiles();
      for (File old : kept == null ? new File[0] : kept) {
        if (!old.equals(parts(this))) {
          GameBuilder.delete(old);
        }
      }
      String note = (update ? "Updated in " : "Built in ")
          + (System.currentTimeMillis() - began) / 1000 + " s with " + jobs + " jobs, " + (memory.availMem >> 20) + " MB of memory free\n";
      java.nio.file.Files.write(log(this).toPath(), note.getBytes());
    } catch (InterruptedException e) {
      error = "The build was stopped. It continues from there the next time.";
    } catch (GameBuilder.BuildException e) {
      error = e.getMessage();
    } catch (SecurityException | java.io.FileNotFoundException e) {
      error = "The disc image can't be opened. Choose it again.";
    } catch (Exception e) {
      Log.e("Recomp", "The build failed", e);
      error = "The build failed. " + e.getMessage();
      try {
        java.io.StringWriter trace = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(trace));
        java.nio.file.Files.write(log(this).toPath(), trace.toString().getBytes(),
            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
      } catch (IOException ignored) {
        // The message has to do.
      }
    }
    String result = error;
    MAIN.post(() -> {
      STATE.error = result;
      finish();
    });
  }

  private void finish() {
    STATE.building = false;
    builder = null;
    trimmer = null;
    if (awake.isHeld()) {
      awake.release();
    }
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
    changed();
  }

  private void progress(String step, float done) {
    MAIN.post(() -> {
      STATE.step = step;
      STATE.done = done;
      int percent = (int) (done * 100);
      if (percent != shownPercent) {
        shownPercent = percent;
        getSystemService(NotificationManager.class)
            .notify(NOTIFICATION, notification(step, percent));
      }
      changed();
    });
  }

  private static void changed() {
    if (onChange != null) {
      onChange.run();
    }
  }

  private Notification notification(String step, int percent) {
    PendingIntent open = PendingIntent.getActivity(this, 0,
        new Intent(this, LauncherActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Builder(this, "build").setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(STATE.trim ? "Making a smaller copy of the disc"
            : (STATE.update ? "Updating " : "Building ") + Game.of(this).title + " for this device").setContentText(step)
        .setProgress(100, percent, false).setOngoing(true).setContentIntent(open).build();
  }
}
