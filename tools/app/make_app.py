#!/usr/bin/env python3
"""Makes the public app: no game code, it builds the game on the device from the player's disc.

    python3 make_app.py <game folder> <kit.zip> <zig for aarch64> <out.apk>
"""
import json, re, shutil, subprocess, sys, zipfile
from pathlib import Path
game, kit, zig, out = map(Path, sys.argv[1:5])
P = Path(__file__).resolve().parents[2]; M = game.resolve(); G = json.loads((M / 'android/game.json').read_text())['id']
SDK = Path('/home/claude/android/sdk'); BT = SDK / 'build-tools/35.0.0'
NDK = SDK / 'ndk/29.0.14206865/toolchains/llvm/prebuilt/linux-x86_64/bin'
REX = Path('/home/claude/refs/rexglue-sdk/out/android-arm64/Release/rexglue')
A = M / 'out/build/android-arm64/app'; R = M / f'out/build/android-arm64/{G}_android/Release'
W = Path('/tmp/make_app_' + G); shutil.rmtree(W, ignore_errors=True); lib = W / 'x/lib/arm64-v8a'; lib.mkdir(parents=True)
def run(*a): subprocess.run([str(x) for x in a], check=True, stdout=subprocess.DEVNULL)
text = (M / 'CMakeLists.txt').read_text(); version = re.search(r' VERSION ([\d.]+)', text)[1]; code = re.search(r'VERSION_CODE (\d+)', text)[1]
m = (P / 'common/android/AndroidManifest.xml.in').read_text()
for a, b in (('@apk_package@', f'io.github.mtv2223.{G}recomp'), ('@RECOMP_VERSION_CODE@', code), ('@RECOMP_VERSION@', version), ('@apk_label@', re.search(r'LABEL "([^"]+)', text)[1]), ('@apk_libraries@', f'lib{G}.so,libSDL3.so,librexbase.so'), ('android:debuggable="true"', 'android:debuggable="false"')):
    assert a in m, a; m = m.replace(a, b)
(W / 'AndroidManifest.xml').write_text(m)
run(BT / 'aapt2', 'compile', '--dir', A / 'res', '-o', W / 'res.zip')
shutil.copytree(A / 'assets', W / 'assets'); shutil.copy(kit, W / 'assets/kit.zip'); shutil.copy(kit.resolve().parent / f'{G}-parts.txt', W / 'assets/parts.txt')
run(BT / 'aapt2', 'link', '-I', SDK / 'platforms/android-33/android.jar', '--manifest', W / 'AndroidManifest.xml', '-A', W / 'assets', '-0', 'zip', '--min-sdk-version', 30, '--target-sdk-version', 33, '-o', W / 'u.apk', W / 'res.zip')
with zipfile.ZipFile(R / f'{G}_android.apk') as z:
    (W / 'x/classes.dex').write_bytes(z.read('classes.dex'))
    for n in z.namelist():
        if n.startswith('lib/') and f'/lib{G}' not in n and not n.endswith('xenos-null.so'): (lib / Path(n).name).write_bytes(z.read(n))
shutil.copy(REX, lib / 'librexglue.so'); shutil.copy(zig, lib / 'libzig.so')
for f in lib.iterdir():
    if f.name != 'libzig.so': run(NDK / 'llvm-strip', '--strip-unneeded', f)
subprocess.run(['zip', '-qr9', str(W / 'u.apk'), 'classes.dex', 'lib'], cwd=W / 'x', check=True)
run(BT / 'zipalign', '-f', '-p', '4', W / 'u.apk', W / 'a.apk')
run(BT / 'apksigner', 'sign', '--ks', P / 'signing/release.keystore', '--ks-pass', f"file:{P / 'signing/release-password.txt'}", '--ks-key-alias', 'mgs2', '--out', out, W / 'a.apk')
with zipfile.ZipFile(out) as z: assert not [n for n in z.namelist() if f'lib{G}' in n]
print(out, version, out.stat().st_size >> 20, 'MB')
