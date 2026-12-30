#!/usr/bin/env python3
"""Make a smaller copy of an MGS HD Collection or Ground Zeroes disc (Xbox 360) with only one game.

    python trim_disc.py mgs2 "D:/path/to/disc1.iso" "D:/path/to/MGS2 only.iso"
    python trim_disc.py mgs3 "D:/path/to/disc1.iso" "D:/path/to/MGS3 only.iso"
    python trim_disc.py mgspw "D:/path/to/disc2.iso" "D:/path/to/Peace Walker only.iso"
    python trim_disc.py mgsgz "D:/path/to/GZ.iso" "D:/path/to/Ground Zeroes only.iso"

The original is only ever read. Keep it: the copy is for the recompiled games, not for a console.
"""
import struct, sys
from pathlib import Path

SECTOR = 2048
MAGIC = b"MICROSOFT*XBOX*MEDIA"
PARTITIONS = (0, 0xFB20, 0x20600, 0x2080000, 0xFD90000)
DIRECTORY = 0x10
CHUNK = 1 << 24


class Iso:
    def __init__(self, path):
        self.f = open(path, "rb")
        for base in PARTITIONS:
            head = self.at(base + 32 * SECTOR, 28)
            if head[:20] == MAGIC:
                self.base = base
                self.root = struct.unpack_from("<II", head, 20)
                return
        raise ValueError("this is not an Xbox 360 disc image")

    def at(self, offset, size):
        self.f.seek(offset)
        return self.f.read(size)

    def entries(self, sector, size):
        table, todo, seen, out = self.at(self.base + sector * SECTOR, size), [0], set(), []
        while todo:
            pos = todo.pop()
            if pos in seen or pos + 14 > len(table):
                continue
            seen.add(pos)
            left, right, start, length, flags, n = struct.unpack_from("<HHIIBB", table, pos)
            if left == 0xFFFF:
                if pos % SECTOR:
                    todo.append((pos // SECTOR + 1) * SECTOR)
                continue
            out.append((table[pos + 14:pos + 14 + n], start, length, flags))
            todo += [c * 4 for c in (left, right) if c]
        return out

    def tree(self, sector, size, prefix=""):
        """Returns {name: (start, length, flags, children or None)}."""
        found = {}
        for name, start, length, flags in self.entries(sector, size):
            path = prefix + name.decode("latin-1").lower()
            children = self.tree(start, length, path + "/") if flags & DIRECTORY and length else None
            found[name] = (start, length, flags, children)
        return found


def sectors(size):
    return (size + SECTOR - 1) // SECTOR


def layout(names):
    """Places the entries of a folder. None crosses a sector. Returns the offsets and the size."""
    offsets, at = [], 0
    for name in names:
        need = (14 + len(name) + 3) & ~3
        if at % SECTOR + need > SECTOR:
            at = (at // SECTOR + 1) * SECTOR
        offsets.append(at)
        at += need
    return offsets, sectors(at) * SECTOR


def link(first, last, offsets, out):
    """Makes a balanced search tree of sorted entries, the root first. Returns its index."""
    if first >= last:
        return None
    middle = (first + last) // 2
    out[middle] = (link(first, middle, offsets, out), link(middle + 1, last, offsets, out))
    return middle


def order(names):
    """The root of the tree has to be the first entry, so entries are stored root first."""
    names = sorted(names, key=lambda n: n.upper())
    links, stored = {}, []
    root = link(0, len(names), None, links)
    todo = [root]
    while todo:
        i = todo.pop(0)
        stored.append(i)
        todo += [c for c in links[i] if c is not None]
    place = {i: p for p, i in enumerate(stored)}
    return ([names[i] for i in stored],
            [tuple(None if c is None else place[c] for c in links[i]) for i in stored])


def write(iso, tree, path):
    copies, tables, next_sector = [], [], 34

    def add(folder):
        nonlocal next_sector
        names, links = order(list(folder))
        offsets, size = layout(names)
        start = next_sector
        next_sector += sectors(size)
        table = bytearray(b"\xff" * size)
        for name, (left, right), at in zip(names, links, offsets):
            source, length, flags, children = folder[name]
            if children:
                where, length = add(children)
            elif length:
                where = next_sector
                next_sector += sectors(length)
                copies.append((source, where, length, name))
            else:
                where = 0
            struct.pack_into("<HHIIBB", table, at,
                             0 if left is None else offsets[left] // 4,
                             0 if right is None else offsets[right] // 4,
                             where, length, flags, len(name))
            table[at + 14:at + 14 + len(name)] = name
        tables.append((start, table))
        return start, size

    root = add(tree)
    total = sum(c[2] for c in copies)
    done = 0
    with open(path, "xb") as out:
        head = bytearray(SECTOR)
        head[:20] = MAGIC
        struct.pack_into("<II", head, 20, *root)
        head[0x7EC:0x800] = MAGIC
        out.seek(32 * SECTOR)
        out.write(head)
        for start, table in tables:
            out.seek(start * SECTOR)
            out.write(table)
        for source, where, length, name in copies:
            iso.f.seek(iso.base + source * SECTOR)
            out.seek(where * SECTOR)
            left = length
            while left:
                data = iso.f.read(min(CHUNK, left))
                if not data:
                    raise ValueError(f"the image ends inside {name.decode('latin-1')}, dump it again")
                out.write(data)
                left -= len(data)
                done += len(data)
                print(f"\r{done * 100 // total}%  {name.decode('latin-1')}{' ' * 24}", end="", flush=True)
        out.truncate(next_sector * SECTOR)
    print()
    return next_sector * SECTOR


def main():
    if len(sys.argv) != 4 or sys.argv[1] not in ("mgs2", "mgs3", "mgspw", "mgsgz"):
        sys.exit(__doc__)
    game, source, target = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
    if target.exists():
        sys.exit(f"{target} already exists. Choose another name.")
    try:
        iso = Iso(source)
        tree = iso.tree(*iso.root)
        names = {n.decode("latin-1").lower() for n in tree}
        if game == "mgspw":  # the disc has nothing else but the console's own update
            keep = names - {"$systemupdate"}
            if not {"default.xex", "ms0", "shader"} <= names:
                sys.exit("This is not disc 2 of the collection.")
        elif game == "mgsgz":
            keep = names - {"$systemupdate"}
            if not {"default.xex", "texture.qar", "as"} <= names:
                sys.exit("This is not Ground Zeroes.")
        else:
            keep = {"default.xex", game, game + ".xex"}
            if not keep <= names:
                sys.exit("This is not disc 1 of the collection.")
        chosen = {n: e for n, e in tree.items() if n.decode("latin-1").lower() in keep}
        size = write(iso, chosen, target)
    except (OSError, ValueError) as error:
        sys.exit(f"Failed: {error}")
    print(f"{target}: {size / 1e9:.2f} GB, the original is {source.stat().st_size / 1e9:.2f} GB")


if __name__ == "__main__":
    main()
