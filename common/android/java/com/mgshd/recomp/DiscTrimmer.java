package com.mgshd.recomp;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Makes a smaller disc image that has only one game: no empty space, no other game, no system
 * update of the console. The files stay as they are. The source is only read.
 */
final class DiscTrimmer {
  /** Which entries of the disc's first folder the copy has, in lower case. */
  static final class Rule {
    /** All of these have to be there, or it is the wrong disc. */
    final Set<String> needed;
    /** If not empty, everything but these stays. Otherwise only the needed ones stay. */
    final Set<String> left_out;

    Rule(Set<String> needed, Set<String> leftOut) {
      this.needed = needed;
      this.left_out = leftOut;
    }
  }

  interface Listener {
    void progress(String step, float done);
  }

  private static final int SECTOR = Disc.SECTOR, FIRST = 34, CHUNK = 4 << 20;

  /** Something to write, in the order of its place in the copy. */
  private static final class Piece {
    long to, size;
    /** Of a file in the source. */
    long from;
    /** Of a folder. */
    byte[] table;
    long check;
  }

  private final Disc disc;
  private final List<Piece> pieces = new ArrayList<>();
  private long next = FIRST;
  private final long rootSector, rootSize;
  private volatile boolean cancelled;

  /** Reads the folders and lays out the copy. */
  DiscTrimmer(FileChannel image, Rule rule) throws IOException {
    disc = new Disc(image);
    List<Disc.Entry> all = disc.entries(disc.rootSector, disc.rootSize), kept = new ArrayList<>();
    List<String> found = new ArrayList<>();
    for (Disc.Entry entry : all) {
      String name = entry.name.toLowerCase(Locale.ROOT);
      found.add(name);
      if (rule.left_out.isEmpty() ? rule.needed.contains(name) : !rule.left_out.contains(name)) {
        kept.add(entry);
      }
    }
    if (!found.containsAll(rule.needed)) {
      throw new GameBuilder.BuildException("This is not the right disc for this game.");
    }
    long[] root = add(kept, 0);
    rootSector = root[0];
    rootSize = root[1];
    pieces.sort((a, b) -> Long.compare(a.to, b.to));
  }

  /** The size of the copy in bytes. */
  long size() {
    return next * SECTOR;
  }

  void cancel() {
    cancelled = true;
  }

  private static long sectors(long size) {
    return (size + SECTOR - 1) / SECTOR;
  }

  /** Lays out a folder and what is in it. Returns the sector and the size of its table. */
  private long[] add(List<Disc.Entry> folder, int depth) throws IOException {
    if (depth > 32) {
      throw new IOException("The disc image is damaged.");
    }
    // The entries are a balanced search tree by name. Its root has to be the first one.
    List<Disc.Entry> sorted = new ArrayList<>(folder);
    sorted.sort((a, b) -> a.name.toUpperCase(Locale.ROOT).compareTo(b.name.toUpperCase(Locale.ROOT)));
    int count = sorted.size();
    int[] stored = new int[count], left = new int[count], right = new int[count];
    ArrayDeque<int[]> todo = new ArrayDeque<>();
    int used = 0;
    if (count > 0) {
      todo.add(new int[] {0, count, -1, 0});
    }
    while (!todo.isEmpty()) {
      int[] part = todo.poll();
      int middle = (part[0] + part[1]) >>> 1, place = used++;
      stored[place] = middle;
      if (part[2] >= 0) {
        (part[3] == 0 ? left : right)[part[2]] = place;
      }
      if (part[0] < middle) {
        todo.add(new int[] {part[0], middle, place, 0});
      }
      if (middle + 1 < part[1]) {
        todo.add(new int[] {middle + 1, part[1], place, 1});
      }
    }
    int[] offsets = new int[count];
    int at = 0;
    for (int i = 0; i < count; ++i) {
      int need = (14 + sorted.get(stored[i]).name.length() + 3) & ~3;
      if (at % SECTOR + need > SECTOR) {  // none crosses a sector
        at = (at / SECTOR + 1) * SECTOR;
      }
      offsets[i] = at;
      at += need;
    }
    byte[] bytes = new byte[(int) sectors(at) * SECTOR];
    Arrays.fill(bytes, (byte) 0xFF);
    ByteBuffer table = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    long start = next;
    next += sectors(bytes.length);
    for (int i = 0; i < count; ++i) {
      Disc.Entry entry = sorted.get(stored[i]);
      long where = 0, size = entry.size;
      if (entry.isFolder() && size > 0) {
        long[] inside = add(disc.entries(entry.sector, size), depth + 1);
        where = inside[0];
        size = inside[1];
      } else if (size > 0) {
        where = next;
        next += sectors(size);
        Piece piece = new Piece();
        piece.to = where * SECTOR;
        piece.size = size;
        piece.from = disc.base + entry.sector * SECTOR;
        pieces.add(piece);
      }
      int o = offsets[i];
      table.putShort(o, (short) (left[i] == 0 ? 0 : offsets[left[i]] / 4));
      table.putShort(o + 2, (short) (right[i] == 0 ? 0 : offsets[right[i]] / 4));
      table.putInt(o + 4, (int) where).putInt(o + 8, (int) size);
      table.put(o + 12, entry.flags).put(o + 13, (byte) entry.name.length());
      byte[] name = entry.name.getBytes(StandardCharsets.ISO_8859_1);
      System.arraycopy(name, 0, bytes, o + 14, name.length);
    }
    if (bytes.length > 0) {
      Piece piece = new Piece();
      piece.to = start * SECTOR;
      piece.size = bytes.length;
      piece.table = bytes;
      pieces.add(piece);
    }
    return new long[] {start, bytes.length};
  }

  /**
   * Writes the copy into an empty file, then reads it again and compares.
   *
   * @param back The same file, for reading.
   */
  void write(FileChannel out, FileChannel back, Listener listener) throws IOException, InterruptedException {
    long total = 2 * size(), done = 0;
    ByteBuffer head = ByteBuffer.allocate(FIRST * SECTOR).order(ByteOrder.LITTLE_ENDIAN);
    head.position(32 * SECTOR);
    head.put(Disc.MAGIC).putInt((int) rootSector).putInt((int) rootSize);
    head.position(32 * SECTOR + 0x7EC);
    head.put(Disc.MAGIC);
    head.clear();
    put(out, head, 0);
    ByteBuffer buffer = ByteBuffer.allocateDirect(CHUNK);
    CRC32 check = new CRC32();
    for (Piece piece : pieces) {
      check.reset();
      if (piece.table != null) {
        check.update(piece.table);
        put(out, ByteBuffer.wrap(piece.table), piece.to);
        done += piece.size;
      }
      for (long at = 0; piece.table == null && at < piece.size; ) {
        int n = get(disc.image, buffer, piece.from + at, piece.size - at);
        check.update(buffer);
        buffer.flip();
        put(out, buffer, piece.to + at);
        at += n;
        done += n;
        listener.progress("Copying the game's files", (float) done / total);
      }
      piece.check = check.getValue();
    }
    // The image ends with a whole sector.
    if (out.size() < size()) {
      put(out, ByteBuffer.allocate(1), size() - 1);
    }
    out.force(true);

    done = total / 2;
    head.clear();
    ByteBuffer again = ByteBuffer.allocate(head.capacity());
    get(back, again, 0, again.capacity());
    boolean same = again.equals(head);
    for (Piece piece : pieces) {
      check.reset();
      for (long at = 0; at < piece.size; ) {
        int n = get(back, buffer, piece.to + at, piece.size - at);
        check.update(buffer);
        at += n;
        done += n;
        listener.progress("Checking the copy", Math.min(1, (float) done / total));
      }
      same &= check.getValue() == piece.check;
    }
    if (!same || out.size() != size()) {
      throw new GameBuilder.BuildException(
          "The copy is not the same as the original. The storage may be damaged.");
    }
  }

  /** Fills the buffer from a place in a file, ready to read. */
  private int get(FileChannel file, ByteBuffer buffer, long at, long most)
      throws IOException, InterruptedException {
    if (cancelled) {
      throw new InterruptedException();
    }
    buffer.clear();
    buffer.limit((int) Math.min(buffer.capacity(), most));
    while (buffer.hasRemaining()) {
      if (file.read(buffer, at + buffer.position()) <= 0) {
        throw new EOFException("The disc image is incomplete.");
      }
    }
    buffer.flip();
    return buffer.limit();
  }

  private static void put(FileChannel file, ByteBuffer data, long at) throws IOException {
    long start = at - data.position();
    while (data.hasRemaining()) {
      file.write(data, start + data.position());
    }
  }
}
