#!/usr/bin/env python3
"""Collects what the app needs to build a game on the device: headers, link inputs and our objects.

    python3 make_kit.py <game folder> <new kit folder> [clang resource folder]
"""
import json, os, re, shutil, subprocess, sys
from pathlib import Path
P = Path(sys.argv[1]).resolve(); G = json.loads((P / 'android/game.json').read_text())['id']; B = P / 'out/build/android-arm64'
SDK = Path('/home/claude/refs/rexglue-sdk/out/install/android-arm64')
NDK = Path('/home/claude/android/sdk/ndk/29.0.14206865/toolchains/llvm/prebuilt/linux-x86_64')
SYS = NDK / 'sysroot'; RES = Path(sys.argv[3]) if len(sys.argv) > 3 else next((NDK / 'lib/clang').iterdir())
K = Path(sys.argv[2]); shutil.rmtree(K, ignore_errors=True); K.mkdir(parents=True)
def run(*a): return subprocess.run(a, capture_output=True, text=True, check=True).stdout
deps = set(); keep = False
for line in run('ninja', '-C', str(B), '-f', 'build-Release.ninja', '-t', 'deps').split('\n'):
    if line and not line.startswith(' '): keep = bool(re.search(f'{G}_[a-z0-9]+\\.dir/Release/generated', line)) or f'{G}_recompiled.dir' in line
    elif keep and line.strip(): deps.add(os.path.realpath(os.path.join(B, line.strip())))
def put(src, dst):
    dst.parent.mkdir(parents=True, exist_ok=True); shutil.copy2(src, dst)
n = 0; other = []
for d in sorted(deps):
    d = Path(d)
    for root, name in ((SYS / 'usr/include', 'sys'), (SDK / 'include', 'sdk')):
        if d.is_relative_to(root): put(d, K / 'include' / name / d.relative_to(root)); n += 1; break
    else:
        if not d.is_relative_to(P / 'generated') and not d.is_relative_to(B) and 'lib/clang' not in str(d): other.append(d)
print(n, 'headers; elsewhere:', other)
shutil.copytree(RES / 'include', K / 'clang/include', ignore=shutil.ignore_patterns('*cuda*', '*opencl*', 'hlsl*', '*openmp*', 'ppc_*', '*riscv*', '*wasm*', '*avx*', '*amx*', 'llvm_*', '*.modulemap', 'altivec.h', 'vecintrin.h', '*hexagon*', 'arm_sve.h', 'arm_sme.h', 'arm_mve.h'))
# our own objects and the static libraries of the link
link = [l for l in run('ninja', '-C', str(B), '-f', 'build-Release.ninja', '-t', 'commands', G).split('\n') if f'-o Release/lib{G}.so' in l][0].split()
order = []
for w in link[link.index(f'Release/lib{G}.so') + 1:]:
    if f'{G}_recompiled.dir' in w: continue
    if w.endswith('.o') or w.endswith('.a'):
        src = Path(w) if w.startswith('/') else B / w
        put(src, K / 'lib' / src.name); order.append(('APP:' if src.name != 'rexglue_host_alloc_stub.cpp.o' and src.suffix == '.o' or 'adreno' in w or '/' not in w else '') + 'lib/' + src.name)
        subprocess.run([str(NDK / 'bin/llvm-strip'), '-g', str(K / 'lib' / src.name)], check=True)
    elif w.endswith('.so'): order.append('SO:' + Path(w).name)
    elif w in ('&&', ':'): break
    elif w.startswith('-l'): order.append(w)
    else: print('skipped', w)
S = SYS / 'usr/lib/aarch64-linux-android'
rt = next((NDK / 'lib/clang').iterdir()) / 'lib/linux'
for f in ('crtbegin_so.o', 'crtend_so.o', 'libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libandroid.so'): put(S / '33' / f, K / 'lib/sys' / f)
put(rt / 'libclang_rt.builtins-aarch64-android.a', K / 'lib/sys/libbuiltins.a'); put(rt / 'aarch64/libunwind.a', K / 'lib/sys/libunwind.a')
# The app has one disc, so its programs are in input/. Here those of disc 2 have a folder of their own.
game = json.loads((P / 'android/game.json').read_text()); INPUT = P.parent / 'input'
if game.get('disc_number', 1) != 1: INPUT /= f"disc{game['disc_number']}"
M = K / 'project' / G / f'{G}_manifest.toml'; M.parent.mkdir(parents=True)
M.write_text((P / f'{G}_manifest.toml').read_text().replace(f'../input/{INPUT.name}', '../input') if INPUT.name != 'input' else (P / f'{G}_manifest.toml').read_text())
shutil.copytree(P / 'src', K / 'project' / G / 'src')
(K / 'link.txt').write_text('\n'.join(order) + '\n'); print(order)

# A fingerprint of all that the compiled game depends on. While it stays the same, an update of the app
# keeps the compiled game of the player and only links it again. The app's own objects are not in it.
import hashlib, tempfile
C = P.parent / 'common/android/java/com/mgshd/recomp/GameBuilder.java'
REX = Path('/home/claude/refs/rexglue-sdk/out/install/linux-amd64/bin/rexglue')
h = hashlib.sha256()
def add(name, data): h.update(f'{name} {len(data)}\n'.encode()); h.update(data)
T = Path(tempfile.gettempdir()) / 'recomp_parts' / G; shutil.rmtree(T, ignore_errors=True)
shutil.copytree(K / 'project' / G, T / G)
for p in game['programs']: put(INPUT / p['file'], T / 'input' / p['file']); add(p['name'], p['sha256'].encode())
subprocess.run([str(REX), 'codegen', f'{G}_manifest.toml'], cwd=T / G, check=True, capture_output=True)
for root in (T / G / 'generated', K / 'include', K / 'clang'):
    for f in sorted(root.rglob('*')):
        if f.is_file() and f.suffix != '.json': add(str(f.relative_to(root)), f.read_bytes())
text = C.read_text(); a = text.index('  private void compile(File project, Program program'); add('flags', text[a:text.index('  private void link(', a)].encode())
add('compiler', hashlib.sha256(Path('/home/claude/ondevice/zig/ziglang/zig').read_bytes()).digest())
(K.parent / f'{G}-parts.txt').write_text(h.hexdigest()[:20] + '\n'); print('parts', h.hexdigest()[:20])
