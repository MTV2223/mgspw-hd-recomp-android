#!/usr/bin/env python3
"""Checks relay.py on this computer:  python3 test_relay.py"""
import os, socket, subprocess, sys, time
P = 31999
server = subprocess.Popen([sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), 'relay.py'), '--port', str(P)], stdout=subprocess.PIPE, text=True)
print(server.stdout.readline().strip())
class C:
    def __init__(s, n, room=b'ROOM11\0\0'):
        s.k = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.k.settimeout(.3); s.mac = bytes([2, 0, 0, 0, n >> 8, n & 255]); s.room = room; s.t = bytes(8)
    def tx(s, b): s.k.sendto(b'RXR1' + b, ('127.0.0.1', P))
    def rx(s):
        try: return s.k.recv(2000)
        except TimeoutError: return None
    def ask(s, v=1): s.tx((b'\1' + s.t + s.mac + bytes([v]) + s.room).ljust(60, b'\0')); return s.rx()
    def join(s, v=1): s.t = s.ask(v)[5:13]; return s.ask(v)
    def fwd(s, to, body, mac=None): s.tx(b'\5' + s.t + to + b'1NXR\1' + (mac or s.mac) + body)
def ok(name, good):
    print(('ok    ' if good else 'FAIL  ') + name); ok.bad |= not good
ok.bad = False
a, b, c = C(1), C(2), C(3, b'OTHER1\0\0')
r = a.ask(); ok('a join without the token gets only a token, shorter than the question', r[4] == 2 and len(r) == 13)
ok('welcome', a.join()[4:] == b'\3\1' and b.join()[4:] == b'\3\2' and c.join()[4:] == b'\3\1')
a.fwd(b.mac, b'hello'); ok('to one player', b.rx() == b'RXR1\x071NXR\1' + a.mac + b'hello')
a.fwd(b'\xff' * 6, b'all'); ok('to everybody, but not to another room', b.rx().endswith(b'all') and c.rx() is None)
a.fwd(b.mac, b'x', mac=c.mac); ok('nobody can pose as another player', b.rx() is None)
d = C(4); d.tx(b'\5' + bytes(8) + b.mac + b'1NXR\1' + d.mac + b'x'); ok('nothing from who has not joined', b.rx() is None)
ok('another version is refused', C(5).join(2)[4:] == b'\4\3')
more = [C(10 + i) for i in range(7)]; r = [m.join()[4:6] for m in more]; ok('the room is full at 8', all(x[0] == 3 for x in r[:6]) and r[6] == b'\4\1')
for m in more: m.tx(b'\6' + m.t)
time.sleep(.1); ok('leaving', a.ask()[4:] == b'\3\2')
q = [C(400 + i, b'PUBLIC\0\0') for i in range(20)]; r = [(time.sleep(.1), m.join())[1][4:6] for m in q]
time.sleep(1)
ok('20 players in the public room', r[-1] == bytes([3, 20]))
z = C(500); z.tx(b'\x08' + b'12345678' + b'\1' + bytes(50)); ok('ping with the players of the public room', z.rx() == b'RXR1\x0912345678\1' + bytes([20]))
q[0].tx(b'\5' + q[0].t + b'\xff' * 6 + b'1NXR\6' + q[0].mac); ok('a greeting after somebody came', q[9].rx() is not None and q[19].rx() is not None)
for m in q: m.tx(b'\6' + m.t)
time.sleep(1.5)
g = C(200); res = []
for i in range(25): g.room = b'GUESS%02d\0' % i; res.append((g.join() if i == 0 else g.ask())[4:6])
ok('guessing codes is stopped', res[-1] == b'\4\4' and res[5][0] == 3)
n = 0
for i in range(3000):
    a.fwd(b.mac, b'f' * 100)
    if i % 50 == 0: time.sleep(.002)
b.k.settimeout(.2)
while b.rx(): n += 1
ok(f'a flood of 3000 packets is cut to {n}', n < 1300)
s = C(300); s.tx(b'\x08' + b'12345678' + bytes(51)); ok('ping', s.rx() == b'RXR1\x0912345678\1')
for junk in (b'', b'RXR', b'RXR1', b'RXR1\1', b'RXR1\5' + bytes(3), os.urandom(900), b'RXR1\xff' + os.urandom(90)): s.k.sendto(junk, ('127.0.0.1', P))
ok('junk does no harm', s.rx() is None and a.ask()[4] == 3)
server.terminate(); print(server.stdout.read().strip()); sys.exit(ok.bad)
