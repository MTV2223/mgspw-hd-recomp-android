#!/usr/bin/env python3
"""Lists what the app's Java uses of Android that is newer than an API level:  check_api.py <level>"""
import pathlib, re, subprocess, sys, tempfile, xml.etree.ElementTree as ET
LEVEL = int(sys.argv[1]); SDK = pathlib.Path('/home/claude/android/sdk/platforms/android-33')
src = sorted((pathlib.Path(__file__).parents[1] / 'common/android/java').rglob('*.java'))
extra = [a for a in sys.argv[2:]]
out = tempfile.mkdtemp(); subprocess.run(['javac', '-nowarn', '-cp', ':'.join([str(SDK / 'android.jar')] + extra), '-d', out, *map(str, src)], check=True, stderr=subprocess.DEVNULL)
api = {}
for c in ET.parse(SDK / 'data/api-versions.xml').getroot():
    s = int(c.get('since', 1)); m = {}; ups = []
    for x in c:
        if x.tag in ('extends', 'implements'): ups.append((x.get('name'), int(x.get('since', s))))
        else: m[x.get('name')] = int(x.get('since', s))
    api[c.get('name')] = (s, m, ups)
def since(cls, member):
    if cls not in api: return None
    s, m, ups = api[cls]
    if member in m: return max(s, m[member])
    found = [max(s, u, r) for n, u in ups if (r := since(n, member)) is not None]
    return min(found) if found else None
seen = set()
for f in pathlib.Path(out).rglob('*.class'):
    for line in subprocess.run(['javap', '-c', '-p', str(f)], capture_output=True, text=True).stdout.split('\n'):
        r = re.search(r'// (?:Interface)?(Method|Field|class) (\S+)', line)
        if not r: continue
        k, t = r.groups()
        if k == 'class': cls, member = t.strip('"'), None
        else:
            if '.' not in t.split(':')[0]: continue
            cls, rest = t.split('.', 1); cls = cls.strip('"'); n, d = rest.split(':', 1); member = n.strip('"') + (d if k == 'Method' else '')
        v = api[cls][0] if member is None and cls in api else since(cls, member) if member else None
        if v and v > LEVEL: seen.add((v, cls, member, f.stem))
for s in sorted(seen, key=str): print(*s)
print('checked', len(src), 'files, newer than', LEVEL, ':', len(seen))
