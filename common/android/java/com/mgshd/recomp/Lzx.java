package com.mgshd.recomp;

import java.io.IOException;
import java.util.Arrays;

/** Unpacks LZX data as Xbox 360 games have it: chunks of up to 32 KB with their sizes, window 128 KB. */
final class Lzx {
  private static final int WINDOW = 1 << 17, SLOTS = 34, MAIN = 256 + 8 * SLOTS, LENGTHS = 249, FRAME = 32768;

  private final byte[] in, out;
  private int at, end, bits, held, done;
  private final byte[] mainLengths = new byte[MAIN], lengthLengths = new byte[LENGTHS];

  private Lzx(byte[] in, int end, byte[] out) {
    this.in = in;
    this.end = end;
    this.out = out;
  }

  static byte[] unpack(byte[] packed, int size) throws IOException {
    byte[] joined = new byte[packed.length];
    int used = 0;
    for (int at = 0; at + 2 <= packed.length; ) {
      int length;
      if ((packed[at] & 255) == 0xFF && at + 5 <= packed.length) {  // a chunk that unpacks to less than 32 KB
        length = (packed[at + 3] & 255) << 8 | packed[at + 4] & 255;
        at += 5;
      } else {
        length = (packed[at] & 255) << 8 | packed[at + 1] & 255;
        at += 2;
      }
      if (length == 0 || at + length > packed.length) {
        break;
      }
      System.arraycopy(packed, at, joined, used, length);
      used += length;
      at += length;
    }
    byte[] out = new byte[size];
    try {
      new Lzx(joined, used, out).run();
    } catch (ArrayIndexOutOfBoundsException e) {
      throw new IOException("Damaged data", e);
    }
    return out;
  }

  // The bits come from 16 bit little endian words, the highest first.
  private void fill(int count) {
    while (held < count) {
      int word = at + 1 < end ? in[at] & 255 | (in[at + 1] & 255) << 8 : 0;
      at += 2;
      bits |= word << (16 - held);
      held += 16;
    }
  }

  private int read(int count) {
    if (count == 0) {
      return 0;
    }
    if (count > 16) {
      int high = read(count - 16);
      return high << 16 | read(16);
    }
    fill(count);
    int value = bits >>> (32 - count);
    bits <<= count;
    held -= count;
    return value;
  }

  /** A Huffman code, read bit by bit from the lengths of its symbols. */
  private static final class Code {
    final int[] count = new int[17], symbols;

    Code(byte[] lengths, int size) {
      for (int i = 0; i < size; ++i) {
        ++count[lengths[i]];
      }
      count[0] = 0;
      int[] first = new int[18];
      for (int i = 1; i <= 16; ++i) {
        first[i + 1] = first[i] + count[i];
      }
      symbols = new int[Math.max(1, first[17])];
      for (int i = 0; i < size; ++i) {
        if (lengths[i] != 0) {
          symbols[first[lengths[i]]++] = i;
        }
      }
    }
  }

  private int read(Code code) throws IOException {
    int value = 0, first = 0, index = 0;
    for (int length = 1; length <= 16; ++length) {
      value |= read(1);
      int count = code.count[length];
      if (value - first < count) {
        return code.symbols[index + value - first];
      }
      index += count;
      first = (first + count) << 1;
      value <<= 1;
    }
    throw new IOException("Damaged data");
  }

  /** The lengths of a code, as differences to the last ones and packed with a small code. */
  private void lengths(byte[] lengths, int from, int to) throws IOException {
    byte[] small = new byte[20];
    for (int i = 0; i < 20; ++i) {
      small[i] = (byte) read(4);
    }
    Code code = new Code(small, 20);
    for (int i = from; i < to; ) {
      int symbol = read(code);
      if (symbol == 17 || symbol == 18) {
        int zeros = symbol == 17 ? read(4) + 4 : read(5) + 20;
        Arrays.fill(lengths, i, Math.min(to, i + zeros), (byte) 0);
        i += zeros;
      } else if (symbol == 19) {
        int same = read(1) + 4;
        byte value = (byte) ((lengths[i] - read(code) + 17) % 17);
        Arrays.fill(lengths, i, Math.min(to, i + same), value);
        i += same;
      } else {
        lengths[i] = (byte) ((lengths[i] - symbol + 17) % 17);
        ++i;
      }
    }
  }

  private void run() throws IOException {
    int r0 = 1, r1 = 1, r2 = 1, left = 0, type = 0;
    Code main = null, length = null, aligned = null;
    if (read(1) != 0) {
      read(32);  // for programs, which this is not used for
    }
    int frame = FRAME;
    while (done < out.length) {
      if (left == 0) {
        type = read(3);
        left = read(8) << 16;
        left |= read(16);
        if (type == 1 || type == 2) {
          if (type == 2) {
            byte[] eight = new byte[8];
            for (int i = 0; i < 8; ++i) {
              eight[i] = (byte) read(3);
            }
            aligned = new Code(eight, 8);
          }
          lengths(mainLengths, 0, 256);
          lengths(mainLengths, 256, MAIN);
          main = new Code(mainLengths, MAIN);
          lengths(lengthLengths, 0, LENGTHS);
          length = new Code(lengthLengths, LENGTHS);
        } else if (type == 3) {
          if (held == 0) {
            fill(16);
          }
          // Up to the next word, of which one or two are held.
          at -= held >= 16 ? 2 : 0;
          held = 0;
          bits = 0;
          r0 = word();
          r1 = word();
          r2 = word();
        } else {
          throw new IOException("Damaged data");
        }
        if (left == 0) {
          continue;
        }
      }
      if (type == 3) {
        int count = Math.min(Math.min(left, out.length - done), frame - done);
        System.arraycopy(in, at, out, done, count);
        at += count;
        done += count;
        left -= count;
        if (left == 0 && (at & 1) != 0) {
          ++at;
        }
      } else {
        int symbol = read(main);
        if (symbol < 256) {
          out[done++] = (byte) symbol;
          --left;
        } else {
          int slot = (symbol - 256) >> 3, count = (symbol - 256) & 7;
          if (count == 7) {
            count += read(length);
          }
          count += 2;
          int distance;
          if (slot == 0) {
            distance = r0;
          } else if (slot == 1) {
            distance = r1;
            r1 = r0;
            r0 = distance;
          } else if (slot == 2) {
            distance = r2;
            r2 = r0;
            r0 = distance;
          } else {
            int extra = slot < 4 ? 0 : Math.min(17, (slot >> 1) - 1);
            int base = slot < 4 ? slot : slot < 36 ? (2 + (slot & 1)) << extra : 0;
            distance = base - 2;
            if (type == 2 && extra >= 3) {
              distance += read(extra - 3) << 3;
              distance += read(aligned);
            } else {
              distance += read(extra);
            }
            r2 = r1;
            r1 = r0;
            r0 = distance;
          }
          if (distance <= 0 || distance > done || distance > WINDOW) {
            throw new IOException("Damaged data");
          }
          int stop = Math.min(out.length, done + count);
          for (left -= count; done < stop; ++done) {
            out[done] = out[done - distance];
          }
        }
      }
      if (done >= frame) {  // each one starts with a new word
        frame += FRAME;
        if (type != 3 || left == 0) {
          int spare = held & 15;
          bits <<= spare;
          held -= spare;
        }
      }
    }
  }

  private int word() {
    int value = in[at] & 255 | (in[at + 1] & 255) << 8 | (in[at + 2] & 255) << 16 | (in[at + 3] & 255) << 24;
    at += 4;
    return value;
  }
}
