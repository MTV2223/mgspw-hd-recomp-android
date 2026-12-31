#!/bin/bash
# Makes setup.sh, the script that turns a new Ubuntu server into the room server. Paste it as the
# cloud-init script when you create the server, or run it there once with sudo.
cd "$(dirname "$0")"
{ cat <<'A'
#!/bin/bash
# Room server of the HD Recomp apps. Needs Ubuntu 22.04 or newer. Also open UDP port 31370 at your provider.
set -e
mkdir -p /opt/relay
cat > /opt/relay/relay.py <<'RELAY_PY'
A
cat relay.py
cat <<'B'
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
B
} > setup.sh
