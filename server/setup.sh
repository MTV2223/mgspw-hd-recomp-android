#!/bin/bash
# Room server of the HD Recomp apps. Needs Ubuntu 22.04 or newer. Also open UDP port 31370 at your provider.
set -e
mkdir -p /opt/relay
cat > /opt/relay/relay.py <<'RELAY_PY'
#!/usr/bin/env python3
"""Passes packets between the players of a room, for the online play of the HD Recomp apps.

    python3 relay.py [--port 31370] [--daily-gb 12]

Players that have the same room code get each other's packets. The room PUBLIC is for everybody. The server keeps nothing: a room is there
while somebody is in it, and neither codes nor addresses are written down. It needs only Python 3.

Packets start with "RXR1" and a type. All numbers are little endian.
  1 join      player -> server  token 8, console 6, version 1, room 8, padding up to 64 bytes
  2 challenge server -> player  token 8, to send with the next join. Only who gets it can join, so nobody
                                can make this server send packets to somebody else.
  3 welcome   server -> player  players in the room 1
  4 refused   server -> player  reason 1: 1 room full, 2 server full, 3 other version, 4 too many tries
  5 forward   player -> server  token 8, console 6 (all FF: everybody), the packet
  6 leave     player -> server  token 8
  7 packet    server -> player  the packet
  8 ping      player -> server  number 8, 1 to ask for the players too, padding up to 64 bytes
  9 pong      server -> player  number 8, version 1, players in the public room 1 if asked
"""
import argparse, asyncio, hashlib, hmac, os, signal, socket, time

MAGIC, VERSION = b'RXR1', 1
JOIN, CHALLENGE, WELCOME, REFUSED, FORWARD, LEAVE, PACKET, PING, PONG = range(1, 10)
EVERYBODY = b'\xff' * 6
ROOM_SIZE, MOST_PLAYERS, PLAYERS_PER_ADDRESS = 8, 400, 40
PUBLIC, PUBLIC_SIZE = b'PUBLIC\0\0', 64   # the room for everybody, a name that no code can have
SILENCE = 20           # seconds until a player counts as gone
LARGEST = 1500
PACKETS, BYTES = 400, 200_000   # a second for each player, with a reserve of two seconds
TRIES = 20             # different rooms a minute from one address, so codes can't be guessed
ANSWERS = 30           # answers a second to an address that has not joined


class Bucket:
    __slots__ = ('rate', 'left', 'at')

    def __init__(self, rate, now, seconds=2):
        self.rate, self.left, self.at = rate, rate * seconds, now

    def take(self, amount, now, seconds=2):
        self.left = min(self.rate * seconds, self.left + (now - self.at) * self.rate)
        self.at = now
        if self.left < amount:
            return False
        self.left -= amount
        return True


class Player:
    __slots__ = ('address', 'console', 'room', 'token', 'seen', 'packets', 'bytes')

    def __init__(self, address, console, room, token, now):
        self.address, self.console, self.room, self.token, self.seen = address, console, room, token, now
        self.packets, self.bytes = Bucket(PACKETS, now), Bucket(BYTES, now)


class Relay(asyncio.DatagramProtocol):
    def __init__(self, daily_bytes, delay=0.0, loss=0.0):
        self.secret = os.urandom(32)
        self.players = {}   # by address and port
        self.rooms = {}     # code -> console -> player
        self.tries = {}     # IP -> [start of the minute, rooms]
        self.strangers = {}  # IP -> Bucket
        self.per_ip = {}
        self.newest = 0.0   # when somebody last came into the public room
        self.daily, self.today = daily_bytes, 0
        self.sent = self.dropped = 0
        self.delay, self.loss = delay, loss   # for tests

    def connection_made(self, transport):
        self.transport = transport
        transport.get_extra_info('socket').setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4 << 20)

    def error_received(self, error):
        pass

    def send(self, data, address):
        if self.today + len(data) > self.daily:
            self.dropped += 1
            return
        self.today += len(data) + 28
        self.sent += 1
        if self.delay or self.loss:
            import random
            if random.random() >= self.loss:
                asyncio.get_running_loop().call_later(self.delay * random.uniform(.8, 1.2), self.transport.sendto, data, address)
        else:
            self.transport.sendto(data, address)

    def token(self, address, console):
        return hmac.new(self.secret, repr(address).encode() + console, hashlib.sha256).digest()[:8]

    def datagram_received(self, data, address):
        if len(data) < 5 or data[:4] != MAGIC or len(data) > LARGEST:
            return
        kind, now = data[4], time.monotonic()
        if kind == FORWARD:
            self.forward(data, address, now)
        elif kind in (JOIN, PING) and len(data) >= 64:
            if address not in self.players:
                bucket = self.strangers.get(address[0])
                if bucket is None:
                    if len(self.strangers) > 20000:
                        return
                    bucket = self.strangers[address[0]] = Bucket(ANSWERS, now)
                if not bucket.take(1, now):
                    return
            if kind == PING:
                self.send(MAGIC + bytes([PONG]) + data[5:13] + bytes([VERSION])
                          + (bytes([len(self.rooms.get(PUBLIC, ()))]) if data[13] else b''), address)
            else:
                self.join(data, address, now)
        elif kind == LEAVE and len(data) >= 13:
            player = self.players.get(address)
            if player and hmac.compare_digest(player.token, data[5:13]):
                self.remove(player)

    def join(self, data, address, now):
        token, console, version, room = data[5:13], data[13:19], data[19], data[20:28]
        right = self.token(address, console)
        if not hmac.compare_digest(token, right):
            self.send(MAGIC + bytes([CHALLENGE]) + right, address)
            return
        if version != VERSION:
            self.refuse(3, address)
            return
        player = self.players.get(address)
        if player and (player.room != room or player.console != console):
            self.remove(player)
            player = None
        if not player:
            start = self.tries.setdefault(address[0], [now, set()])
            if now - start[0] > 60:
                start[0], start[1] = now, set()
            start[1].add(room)
            if len(start[1]) > TRIES:
                self.refuse(4, address)
                return
            members = self.rooms.get(room, {})
            old = members.get(console)   # the same console, with a new address after a change of network
            if old:
                self.remove(old)
                members = self.rooms.get(room, {})
            if len(members) >= (PUBLIC_SIZE if room == PUBLIC else ROOM_SIZE):
                self.refuse(1, address)
                return
            if len(self.players) >= MOST_PLAYERS or self.per_ip.get(address[0], 0) >= PLAYERS_PER_ADDRESS:
                self.refuse(2, address)
                return
            player = Player(address, console, room, right, now)
            self.players[address] = player
            self.rooms.setdefault(room, {})[console] = player
            if room == PUBLIC:
                self.newest = now
            self.per_ip[address[0]] = self.per_ip.get(address[0], 0) + 1
        player.seen = now
        self.send(MAGIC + bytes([WELCOME, len(self.rooms[room])]), address)

    def refuse(self, reason, address):
        self.send(MAGIC + bytes([REFUSED, reason]), address)

    def forward(self, data, address, now):
        player = self.players.get(address)
        # The packet inside names its sender after "1NXR" and a type. It has to be the one who sent it.
        if (not player or len(data) < 30 or data[5:13] != player.token or data[19:23] != b'1NXR'
                or data[24:30] != player.console):
            return
        player.seen = now
        target, members = data[13:19], self.rooms[player.room]
        # Greetings (type 6) let new players know the others. A large room needs them only when somebody came.
        if data[23] == 6 and len(members) > 16 and now - self.newest > 12:
            return
        to = [m for m in members.values() if m is not player] if target == EVERYBODY else [members.get(target)]
        packet = MAGIC + bytes([PACKET]) + data[19:]
        for other in to:
            if other is None or other is player:
                continue
            if not player.packets.take(1, now) or not player.bytes.take(len(packet), now):
                self.dropped += 1
                return
            self.send(packet, other.address)

    def remove(self, player):
        self.players.pop(player.address, None)
        members = self.rooms.get(player.room, {})
        if members.get(player.console) is player:
            del members[player.console]
            if not members:
                del self.rooms[player.room]
        ip = player.address[0]
        left = self.per_ip.get(ip, 1) - 1
        if left > 0:
            self.per_ip[ip] = left
        else:
            self.per_ip.pop(ip, None)

    async def tidy(self):
        day, shown = time.time() // 86400, time.monotonic()
        while True:
            await asyncio.sleep(5)
            now = time.monotonic()
            for player in [p for p in self.players.values() if now - p.seen > SILENCE]:
                self.remove(player)
            self.tries = {ip: t for ip, t in self.tries.items() if now - t[0] < 60}
            self.strangers = {ip: b for ip, b in self.strangers.items() if now - b.at < 10}
            if time.time() // 86400 != day:
                day, self.today = time.time() // 86400, 0
            if now - shown > 3600:
                shown = now
                self.show()

    def show(self):
        print(f'{len(self.players)} players in {len(self.rooms)} rooms, {self.sent} packets sent, '
              f'{self.dropped} dropped, {self.today / 1e6:.1f} MB today', flush=True)


async def main():
    options = argparse.ArgumentParser()
    options.add_argument('--port', type=int, default=31370)
    options.add_argument('--daily-gb', type=float, default=12)
    options.add_argument('--test-delay-ms', type=float, default=0)
    options.add_argument('--test-loss', type=float, default=0)
    o = options.parse_args()
    loop = asyncio.get_running_loop()
    _, relay = await loop.create_datagram_endpoint(
        lambda: Relay(o.daily_gb * 1e9, o.test_delay_ms / 1000, o.test_loss), local_addr=('0.0.0.0', o.port))
    print(f'Ready on UDP port {o.port}', flush=True)
    stop = asyncio.Event()
    for s in (signal.SIGINT, signal.SIGTERM):
        loop.add_signal_handler(s, stop.set)
    task = asyncio.create_task(relay.tidy())
    await stop.wait()
    task.cancel()
    relay.show()

if __name__ == '__main__':
    asyncio.run(main())
RELAY_PY
cat > /etc/systemd/system/relay.service <<'UNIT'
[Unit]
Description=Room server for online play
After=network-online.target
Wants=network-online.target

[Service]
ExecStart=/usr/bin/python3 -I /opt/relay/relay.py --port 31370 --daily-gb 12
Restart=always
RestartSec=3
DynamicUser=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
PrivateDevices=yes
NoNewPrivileges=yes
CapabilityBoundingSet=
RestrictAddressFamilies=AF_INET AF_UNIX
MemoryMax=300M

[Install]
WantedBy=multi-user.target
UNIT
# Oracle's Ubuntu has a firewall of its own that keeps everything out but SSH.
if command -v iptables > /dev/null && ! iptables -C INPUT -p udp --dport 31370 -j ACCEPT 2> /dev/null; then
  iptables -I INPUT 1 -p udp --dport 31370 -j ACCEPT
  if [ -d /etc/iptables ]; then iptables-save > /etc/iptables/rules.v4; fi
fi
if command -v ufw > /dev/null && ufw status | grep -q "Status: active"; then ufw allow 31370/udp; fi
# Security updates install themselves. This lets them restart the server at night when they have to.
echo 'Unattended-Upgrade::Automatic-Reboot "true"; Unattended-Upgrade::Automatic-Reboot-Time "09:30";' \
  > /etc/apt/apt.conf.d/52relay-reboot
systemctl daemon-reload
systemctl enable --now relay
