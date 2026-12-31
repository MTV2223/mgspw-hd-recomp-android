package com.mgshd.recomp;

import java.io.IOException;
import java.nio.ByteBuffer;

/** Reads pictures from an archive (.xbarc) on the disc. Files in it only have the hash of their name. */
final class Archive {
  private static final int HEAD = 20, ENTRY = 40, PICTURE_HEAD = 104, DXT1 = 0x52;

  private final Disc disc;
  private final Disc.Entry file;
  private final int blockSize;
  private final ByteBuffer entries;
  private final int count;

  Archive(Disc disc, Disc.Entry file) throws IOException {
    this.disc = disc;
    this.file = file;
    ByteBuffer head = ByteBuffer.wrap(disc.part(file, 0, HEAD));
    count = head.getInt(8);
    blockSize = head.getInt(12);
    if (head.getInt(0) != 0x58424152 || count <= 0 || count > 100000 || blockSize <= 0 || blockSize > 1 << 20) {
      throw new IOException("Not an archive");
    }
    entries = ByteBuffer.wrap(disc.part(file, HEAD, count * ENTRY));
  }

  /** @param hash The first six bytes of the hash, in hex. */
  byte[] read(String hash) throws IOException {
    long wanted = Long.parseLong(hash, 16);
    for (int i = 0; i < count; ++i) {
      int at = i * ENTRY;
      if (entries.getLong(at) >>> 16 != wanted) {
        continue;
      }
      int block = entries.getInt(at + 20), size = entries.getInt(at + 24);
      long from = entries.getLong(at + 32);
      if (size <= 0 || size > 32 << 20) {
        throw new IOException("Damaged archive");
      }
      byte[] out = new byte[size];
      int blocks = (size + blockSize - 1) / blockSize;
      ByteBuffer sizes = ByteBuffer.wrap(disc.part(file, HEAD + (long) count * ENTRY + block * 4L, blocks * 4));
      for (int b = 0; b < blocks; ++b) {
        int whole = Math.min(blockSize, size - b * blockSize), packed = sizes.getInt(b * 4);
        byte[] data = disc.part(file, from, packed);
        System.arraycopy(packed == whole ? data : Lzx.unpack(data, whole), 0, out, b * blockSize, whole);
        from += packed;
      }
      return out;
    }
    return null;
  }

  /** The pixels of a picture as 0xFFRRGGBB, or null if it is not one of the size. */
  static int[] pixels(byte[] picture, int width, int height) {
    ByteBuffer data = ByteBuffer.wrap(picture);
    if (picture.length < PICTURE_HEAD + width * height / 2 || data.getInt(0) != 0x54585452
        || data.getInt(8) != 0 || data.getShort(16) != width || data.getShort(18) != height
        || data.getInt(80) != DXT1) {
      return null;
    }
    int[] out = new int[width * height];
    int across = width / 4;
    int[] color = new int[4];
    for (int y = 0; y < height / 4; ++y) {
      for (int x = 0; x < across; ++x) {
        int at = PICTURE_HEAD + place(x, y, across + 31 & ~31) * 8;
        if (at + 8 > picture.length) {
          return null;
        }
        int a = data.getShort(at) & 0xFFFF, b = data.getShort(at + 2) & 0xFFFF;
        int bits = data.getShort(at + 4) & 0xFFFF | data.getShort(at + 6) << 16;
        color[0] = rgb(a);
        color[1] = rgb(b);
        color[2] = a > b ? mix(color[0], color[1], 2, 1) : mix(color[0], color[1], 1, 1);
        color[3] = a > b ? mix(color[0], color[1], 1, 2) : 0xFF000000;
        for (int i = 0; i < 16; ++i) {
          out[(y * 4 + i / 4) * width + x * 4 + i % 4] = color[bits >>> (2 * i) & 3];
        }
      }
    }
    return out;
  }

  private static int rgb(int color) {
    return 0xFF000000 | (color >> 11) * 255 / 31 << 16 | (color >> 5 & 63) * 255 / 63 << 8 | (color & 31) * 255 / 31;
  }

  private static int mix(int a, int b, int partA, int partB) {
    int all = partA + partB, mixed = 0xFF000000;
    for (int shift = 0; shift <= 16; shift += 8) {
      mixed |= ((a >> shift & 255) * partA + (b >> shift & 255) * partB) / all << shift;
    }
    return mixed;
  }

  /** Which block of 8 bytes has a place, in the order that the console's graphics chip uses. */
  private static int place(int x, int y, int pitch) {
    int macro = ((x >> 5) + (y >> 5) * (pitch >> 5)) << 10;
    int micro = ((x & 7) + ((y & 14) << 2)) << 3;
    int offset = macro + ((micro & ~15) << 1) + (micro & 15) + ((y & 1) << 4);
    return (((offset & ~511) << 3) + ((y & 16) << 7) + ((offset & 448) << 2)
        + ((((y & 8) >> 2) + (x >> 3) & 3) << 6) + (offset & 63)) >> 3;
  }
}
