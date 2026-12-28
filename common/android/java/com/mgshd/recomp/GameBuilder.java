package com.mgshd.recomp;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Makes the game's library from the player's own disc. The app has no game code: it reads the
 * program from the disc, the recompiler (librexglue.so) turns it into C++, and Clang, which
 * is a part of Zig (libzig.so), into native code. Uses nothing of Android, so it can be tested on a PC.
 */
final class GameBuilder {
  /** A program of the game. The first one is the game, the others are libraries that it loads. */
  static final class Program {
    /** The name of its folder in generated/, and where it is on the disc. */
    final String name, file;
    /** Of the revision that the addresses in the manifest are for. */
    final String sha256;

    Program(String name, String file, String sha256) {
      this.name = name;
      this.file = file;
      this.sha256 = sha256;
    }
  }

  static final class Recipe {
    final String id, title, disc;
    final Program[] programs;

    /** @param disc What players see about the supported disc. */
    Recipe(String id, String title, String disc, Program... programs) {
      this.id = id;
      this.title = title;
      this.disc = disc;
      this.programs = programs;
    }

    String library(Program program) {
      return "lib" + (program == programs[0] ? id : id + "_" + program.name) + ".so";
    }
  }

  interface Listener {
    /** @param done From 0 to 1. */
    void progress(String step, float done);
  }

  /** The archive with the headers, the app's own objects and the project. Read more than once. */
  interface Kit {
    InputStream open() throws IOException;
  }

  /** A failure whose message the player can act on. */
  static final class BuildException extends IOException {
    BuildException(String message) {
      super(message);
    }
  }

  private final Recipe recipe;
  private final File tools, work, parts, log;
  private final int jobs;
  private final Listener listener;
  private final List<Process> running = Collections.synchronizedList(new ArrayList<>());
  private volatile boolean cancelled;
  private static final String NO_SPACE = "There is no space left on the device.";

  /**
   * @param tools The folder with the native libraries and programs of the app.
   * @param work Gets several hundred MB of temporary files. A stopped build continues there.
   * @param parts The compiled game without the app's own code. If it is there from an earlier
   *     version of the app, only the last step is left, which takes seconds and needs no disc.
   */
  GameBuilder(Recipe recipe, File tools, File work, File parts, File log, int jobs,
      Listener listener) {
    this.recipe = recipe;
    this.tools = tools;
    this.work = work;
    this.parts = parts;
    this.log = log;
    this.jobs = jobs;
    this.listener = listener;
  }

  void cancel() {
    cancelled = true;
    synchronized (running) {
      for (Process process : running) {
        process.destroyForcibly();
      }
    }
  }

  /**
   * @param image The disc, or null if the parts are there.
   * @param result The folder for the libraries. The game's own one appears there last.
   */
  void build(FileChannel image, Kit kit, File result) throws Exception {
    if (!parts.isDirectory()) {
      compile(image, kit);
    }

    listener.progress("Putting it together", 0.97f);
    delete(work);
    unzip(kit, work, true);
    if (!new File(work, "tmp").mkdirs() || (!result.isDirectory() && !result.mkdirs())) {
      throw new BuildException(NO_SPACE);
    }
    for (int i = recipe.programs.length; i-- > 0;) {
      Program program = recipe.programs[i];
      String library = recipe.library(program);
      link(program, library);
      Files.move(new File(work, library).toPath(), new File(result, library).toPath(),
          StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
    delete(work);
    listener.progress("Ready", 1);
  }

  /** Makes the parts from the disc. */
  private void compile(FileChannel image, Kit kit) throws Exception {
    listener.progress("Checking your disc", 0);
    Disc disc = new Disc(image);
    byte[][] data = new byte[recipe.programs.length][];
    for (int i = 0; i < data.length; ++i) {
      data[i] = disc.file(recipe.programs[i].file);
      if (data[i] == null) {
        throw new BuildException("There is no " + recipe.title + " on this disc. " + recipe.disc);
      }
      StringBuilder digest = new StringBuilder();
      for (byte part : MessageDigest.getInstance("SHA-256").digest(data[i])) {
        digest.append(String.format("%02x", part));
      }
      if (!digest.toString().equals(recipe.programs[i].sha256)) {
        throw new BuildException("This disc has a different version of " + recipe.title
            + ", or the image is damaged. " + recipe.disc);
      }
    }

    File project = new File(work, "project/" + recipe.id), ready = new File(work, "ready");
    if (!ready.exists()) {
      listener.progress("Unpacking the tools", 0.01f);
      delete(work);
      unzip(kit, work, false);
      if (!new File(work, "tmp").mkdirs()) {
        throw new BuildException(NO_SPACE);
      }
      for (int i = 0; i < data.length; ++i) {
        File input = new File(work, "project/input/" + recipe.programs[i].file);
        input.getParentFile().mkdirs();
        Files.write(input.toPath(), data[i]);
      }
      listener.progress("Translating the game", 0.02f);
      run(project, Arrays.asList(tool("librexglue.so"), "--log-file", work + "/recompiler.log",
          "codegen", recipe.id + "_manifest.toml", "--threads", String.valueOf(jobs)));
      for (Program program : recipe.programs) {
        new File(project, "obj/" + program.name).mkdirs();
        compile(project, program, "-fpch-instantiate-templates", "-x", "c++-header",
            "generated/" + program.name + "/" + program.name + "_pch.h",
            "-o", "obj/" + program.name + "/pch.pch");
      }
      Files.write(ready.toPath(), new byte[0]);
    }

    List<Object[]> sources = new ArrayList<>();
    long all = 0;
    for (Program program : recipe.programs) {
      // Nothing calls the functions of the game's own *_register.cpp, a list that takes long.
      boolean game = program == recipe.programs[0];
      File[] files = new File(project, "generated/" + program.name).listFiles((folder, name) ->
          name.endsWith(".cpp") && !(game && name.endsWith("_register.cpp")));
      if (files == null || files.length == 0) {
        delete(work);
        throw new BuildException("The game was not translated. Try again.");
      }
      for (File file : files) {
        sources.add(new Object[] {program, file});
        all += file.length();
      }
    }
    // The largest files first, so that no core is left with one of them at the end.
    sources.sort((a, b) -> Long.compare(((File) b[1]).length(), ((File) a[1]).length()));
    final long total = all;
    final long[] done = {0};
    ExecutorService pool = Executors.newFixedThreadPool(jobs);
    try {
      List<Future<?>> results = new ArrayList<>();
      for (Object[] entry : sources) {
        Program program = (Program) entry[0];
        File file = (File) entry[1];
        String folder = "obj/" + program.name + "/", name = file.getName().replace(".cpp", "");
        results.add(pool.submit(() -> {
          File object = new File(project, folder + name + ".o");
          File part = new File(project, folder + name + ".part");
          if (!object.exists()) {
            compile(project, program, "-include-pch", folder + "pch.pch", "-c",
                "generated/" + program.name + "/" + name + ".cpp", "-o", folder + name + ".part");
            if (!part.renameTo(object)) {
              throw new BuildException(NO_SPACE);
            }
          }
          synchronized (done) {
            done[0] += file.length();
            listener.progress("Building the game", 0.06f + 0.91f * done[0] / total);
          }
          return null;
        }));
      }
      for (Future<?> one : results) {
        try {
          one.get();
        } catch (java.util.concurrent.ExecutionException e) {
          cancel();
          throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
      }
    } finally {
      pool.shutdownNow();
    }

    for (Program program : recipe.programs) {
      new File(project, "obj/" + program.name + "/pch.pch").delete();
    }
    File folder = parts.getParentFile();
    if ((!folder.isDirectory() && !folder.mkdirs())
        || !new File(project, "obj").renameTo(parts)) {
      throw new BuildException(NO_SPACE);
    }
  }

  private String tool(String name) {
    return new File(tools, name).getPath();
  }

  private void compile(File project, Program program, String... rest) throws IOException, InterruptedException {
    String kit = work.getPath();
    List<String> command = new ArrayList<>(Arrays.asList(tool("libzig.so"), "clang", "--driver-mode=g++",
        "--target=aarch64-none-linux-android33", "-nostdinc", "-nostdinc++",
        "-isystem", kit + "/include/sys/c++/v1", "-isystem", kit + "/clang/include",
        "-isystem", kit + "/include/sys/aarch64-linux-android", "-isystem", kit + "/include/sys",
        "-DANDROID", "-DREX_PHYSICAL_OFFSET_IN_CODE=0", "-DCMAKE_INTDIR=\"Release\"",
        "-DIMGUI_USER_CONFIG=\"rex/ui/imgui_config.h\"", "-I.", "-Isrc", "-Igenerated/" + program.name,
        "-isystem", kit + "/include/sdk", "-fdata-sections", "-ffunction-sections",
        "-funwind-tables", "-fasynchronous-unwind-tables", "-fno-stack-protector",
        "-D_FORTIFY_SOURCE=2", "-O3", "-DNDEBUG", "-std=gnu++23", "-fPIC", "-march=armv8.2-a",
        "-g0"));
    if (program != recipe.programs[0]) {
      command.add("-fvisibility=hidden");
    }
    command.addAll(Arrays.asList(rest));
    run(project, command);
  }

  private void link(Program program, String library) throws IOException, InterruptedException {
    String system = work + "/lib/sys/";
    List<String> arguments = new ArrayList<>(Arrays.asList("-EL", "-m", "aarch64linux", "-shared",
        "-z", "now", "-z", "relro", "-z", "max-page-size=16384", "--hash-style=gnu",
        "--eh-frame-hdr", "--enable-new-dtags", "--gc-sections", "-Bsymbolic-functions",
        "--no-undefined", "--build-id=sha1", "-s", "-soname", library, "-o", library,
        system + "crtbegin_so.o"));
    boolean game = program == recipe.programs[0];
    String[] objects = new File(parts, program.name).list((folder, name) ->
        name.endsWith(".o"));
    Arrays.sort(objects);
    for (String name : objects) {
      arguments.add(parts + "/" + program.name + "/" + name);
    }
    // The app's own objects are for the game's library only.
    for (String line : Files.readAllLines(new File(work, "link.txt").toPath())) {
      if (line.startsWith("APP:")) {
        if (!game) {
          continue;
        }
        line = line.substring(4);
      }
      if (line.startsWith("SO:")) {
        arguments.add(tool(line.substring(3)));
      } else if (line.startsWith("lib/")) {
        arguments.add(work + "/" + line);
      }
    }
    arguments.add(tool("libc++_shared.so"));
    for (String name : new String[] {"libandroid.so", "liblog.so", "libdl.so", "libm.so",
        "libbuiltins.a", "libunwind.a", "libc.so", "libbuiltins.a", "crtend_so.o"}) {
      arguments.add(system + name);
    }
    StringBuilder response = new StringBuilder();
    for (String argument : arguments) {
      response.append('"').append(argument).append("\"\n");
    }
    Files.write(new File(work, "link.rsp").toPath(),
        response.toString().getBytes(StandardCharsets.UTF_8));
    try {
      run(work, Arrays.asList(tool("libzig.so"), "ld.lld", "@link.rsp"));
    } catch (BuildException e) {
      // Damaged parts would fail each time.
      delete(parts);
      throw e;
    }
  }

  private void run(File folder, List<String> command) throws IOException, InterruptedException {
    if (cancelled) {
      throw new InterruptedException();
    }
    ProcessBuilder builder = new ProcessBuilder(command).directory(folder).redirectErrorStream(true);
    builder.environment().put("LD_LIBRARY_PATH", tools.getPath());
    builder.environment().put("TMPDIR", work + "/tmp");
    builder.environment().put("HOME", work.getPath());
    Process process = builder.start();
    running.add(process);
    if (cancelled) {
      process.destroyForcibly();
    }
    process.getOutputStream().close();
    byte[] tail = new byte[0];
    try (InputStream output = process.getInputStream()) {
      byte[] buffer = new byte[1 << 13];
      for (int n; (n = output.read(buffer)) > 0; ) {
        int keep = Math.min(tail.length, Math.max(0, (1 << 14) - n));
        byte[] next = new byte[keep + n];
        System.arraycopy(tail, tail.length - keep, next, 0, keep);
        System.arraycopy(buffer, 0, next, keep, n);
        tail = next;
      }
    }
    int code = process.waitFor();
    running.remove(process);
    if (cancelled) {
      throw new InterruptedException();
    }
    if (code != 0) {
      synchronized (this) {
        try (OutputStream out = new FileOutputStream(log, true)) {
          out.write((String.join(" ", command) + "\nended with " + code + "\n")
              .getBytes(StandardCharsets.UTF_8));
          out.write(tail);
          out.write('\n');
        }
      }
      boolean killed = code == 137 || code == 9;
      throw new BuildException(killed
          ? "Android stopped the build, probably to free memory. Close other apps and try again."
          : "The build failed (" + new File(command.get(0)).getName() + ", " + code
              + "). Share the logs so it can be fixed.");
    }
  }

  /** @param last Only what the last step needs. */
  private void unzip(Kit kit, File target, boolean last) throws IOException {
    byte[] buffer = new byte[1 << 16];
    String root = target.getCanonicalPath() + File.separator;
    try (ZipInputStream in = new ZipInputStream(kit.open())) {
      for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
        File file = new File(target, entry.getName());
        if (!file.getCanonicalPath().startsWith(root)) {
          throw new IOException("bad entry " + entry.getName());
        }
        if (entry.isDirectory() || (last && !entry.getName().startsWith("lib/")
            && !entry.getName().equals("link.txt"))) {
          continue;
        }
        file.getParentFile().mkdirs();
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
          for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
          }
        }
      }
    }
  }

  static void delete(File file) {
    File[] files = file.listFiles();
    if (files != null) {
      for (File inside : files) {
        delete(inside);
      }
    }
    file.delete();
  }
}
