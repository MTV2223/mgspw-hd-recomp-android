#!/usr/bin/env python3
"""Print a black box file:  read_blackbox.py <file> [folder with the .so files of that version]"""
import bisect, collections, datetime, functools, pathlib, struct, subprocess, sys

data = open(sys.argv[1], "rb").read()
symbols = pathlib.Path(sys.argv[2]) if len(sys.argv) > 2 else None
magic, size, count, text_size, total = struct.unpack_from("<8sQQQQ", data)
assert magic == b"MGS2BBX1"
text = data[128:128 + text_size]
modules = []
for line in text[:65536].split(b"\0")[0].decode(errors="replace").splitlines():
    a, b, base, name = line.split(" ", 3)
    modules.append((int(a, 16), int(b, 16), int(base, 16), name.rsplit("/", 1)[-1]))

@functools.cache
def table(name):
    if not symbols or not (symbols / name).exists(): return [], []
    out = subprocess.run(["nm", "-C", "--defined-only", symbols / name], capture_output=True, text=True).stdout
    out += subprocess.run(["nm", "-DC", "--defined-only", symbols / name], capture_output=True, text=True).stdout
    rows = sorted({(int(p[0], 16), p[2]) for p in (l.split(" ", 2) for l in out.splitlines()) if len(p) == 3 and p[1] in "tTwW"})
    return [r[0] for r in rows], [r[1] for r in rows]

def where(address):
    for a, b, base, name in modules:
        if a <= address < b:
            starts, names = table(name)
            i = bisect.bisect_right(starts, address - base) - 1
            return f"{name}+{address - base:#x}" + (f" {names[i][:90]}+{address - base - starts[i]:#x}" if i >= 0 else "")
    return f"{address:#x}"

events = []
for i in range(count):
    f = struct.unpack_from("<QQiiiI9Q31Q16Q16s", data, 128 + text_size + i * size)
    if f[0]: events.append(f)
events.sort()
def show(e, title):
    seq, ns, tid, sig, code, stage, addr, pc, lr, sp, fp, mask = e[:12]
    print(f"\n{title} #{seq} {datetime.datetime.fromtimestamp(ns / 1e9)} thread {tid} '{e[-1].split(bytes(1))[0].decode().strip()}' signal {sig} code {code}")
    print(f"  address {addr:#x}  mask {mask:#x}  sp {sp:#x}"); print("  pc", where(pc)); print("  lr", where(lr))
    for a in e[46:62]:
        if a: print("    ", where(a))
    print("  x0-x30", " ".join(f"{r:x}" for r in e[15:46]))
def ring(at, n): return sorted(e for i in range(n) if (e := struct.unpack_from("<QQiiiI9Q31Q16Q16s", data, at + i * size))[0])
at = 128 + text_size + count * size
if len(data) > at:
    seen, exits = ring(at, 512), ring(at + 512 * size, 256)
    print("watcher saw", len(seen), "signals (last 512) and", len(exits), "exits")
    for e in seen:
        if e[5] == 11: show(e, "FATAL, NO HANDLER")
    for e in seen[-3:]: show(e, "last signals")
    for e in exits[:200]:
        if e[4]: show(e, "exit"); break
    for e in exits: print(f"  exit {e[1]/1e9%1000:.4f} {e[2]} {e[-1].split(bytes(1))[0].decode().strip()} status {e[4]:#x} at {where(e[7])} from {where(e[8])}")
print(text[65536:].split(b"\0")[0].decode(errors="replace"))
print("signals in total:", total, " by place:")
for (sig, place), n in collections.Counter((e[3], where(e[7])) for e in events).most_common(12): print(f"  {n:5} signal {sig} at {place}")
unfinished = [e for e in events if e[5] != 2]
print(f"\nnot finished: {len(unfinished)}")
for e in (unfinished[-6:] or events[-4:]):
    seq, ns, tid, sig, code, stage, addr, pc, lr, sp, fp, mask, alt, alt_size, hsp = e[:15]
    print(f"\n#{seq} {datetime.datetime.fromtimestamp(ns / 1e9)} thread {tid} '{e[-1].split(bytes(1))[0].decode().strip()}' signal {sig} code {code} stage {stage}")
    print(f"  address {addr:#x}  mask {mask:#x}  sp {sp:#x}  alt stack {alt:#x}+{alt_size:#x}  handler used {alt + alt_size - hsp:#x}")
    print("  pc", where(pc)); print("  lr", where(lr))
    for a in e[46:62]:
        if a: print("    ", where(a))
    print("  x0-x30", " ".join(f"{r:x}" for r in e[15:46]))
