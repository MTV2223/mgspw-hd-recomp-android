package com.mgshd.recomp;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Reads files of an Xbox 360 disc image. */
final class Disc {
  private static final int SECTOR = 2048, MAX_FILE = 64 << 20;
  private static final long[] PARTITIONS = {0, 0xFB20, 0x20600, 0x2080000, 0xFD90000};
  private static final byte[] MAGIC = "MICROSOFT*XBOX*MEDIA".getBytes(StandardCharsets.US_ASCII);

  private final FileChannel image;
  private long base = -1;
  private long rootSector, rootSize;

  Disc(FileChannel image) throws IOException {
    this.image = image;
    for (long partition : PARTITIONS) {
      long at = partition + 32L * SECTOR;
      if (at + 28 > image.size()) {
        continue;
      }
      ByteBuffer head = read(at, 28);
      byte[] magic = new byte[MAGIC.length];
      head.get(magic);
      if (Arrays.equals(magic, MAGIC)) {
        base = partition;
        rootSector = head.getInt() & 0xFFFFFFFFL;
        rootSize = head.getInt() & 0xFFFFFFFFL;
        return;
      }
    }
    throw new IOException("This file is not an Xbox 360 disc image.");
  }

  /** Returns a file, or null if there is none. The path has / between folders. */
  byte[] file(String path) throws IOException {
    byte[] folder = read(base + rootSector * SECTOR, checked(rootSize)).array();
    for (String name : path.split("/")) {
      if (folder == null) {
        return null;
      }
      folder = find(folder, name);
    }
    return folder;
  }

  private static int checked(long size) throws IOException {
    if (size > MAX_FILE) {
      throw new IOException("The disc image is damaged.");
    }
    return (int) size;
  }

  /** Returns the data of an entry of a folder. That of a folder is its table. */
  private byte[] find(byte[] folder, String name) throws IOException {
    ByteBuffer table = ByteBuffer.wrap(folder).order(ByteOrder.LITTLE_ENDIAN);
    ArrayDeque<Integer> todo = new ArrayDeque<>();
    Set<Integer> seen = new HashSet<>();
    todo.add(0);
    while (!todo.isEmpty()) {
      int at = todo.poll();
      if (!seen.add(at) || at + 14 > table.limit()) {
        continue;
      }
      int left = table.getShort(at) & 0xFFFF, right = table.getShort(at + 2) & 0xFFFF;
      if (left == 0xFFFF) {  // padding up to the next sector
        if (at % SECTOR != 0) {
          todo.add((at / SECTOR + 1) * SECTOR);
        }
        continue;
      }
      long sector = table.getInt(at + 4) & 0xFFFFFFFFL, size = table.getInt(at + 8) & 0xFFFFFFFFL;
      int length = table.get(at + 13) & 0xFF;
      if (at + 14 + length <= table.limit()) {
        String found = new String(table.array(), at + 14, length, StandardCharsets.ISO_8859_1);
        if (found.equalsIgnoreCase(name)) {
          return read(base + sector * SECTOR, checked(size)).array();
        }
      }
      if (left != 0) {
        todo.add(left * 4);
      }
      if (right != 0) {
        todo.add(right * 4);
      }
    }
    return null;
  }

  private ByteBuffer read(long at, int size) throws IOException {
    ByteBuffer data = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    while (data.hasRemaining()) {
      if (image.read(data, at + data.position()) <= 0) {
        throw new EOFException("The disc image is incomplete.");
      }
    }
    data.flip();
    return data;
  }
}
