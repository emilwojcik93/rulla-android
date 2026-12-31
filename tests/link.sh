#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Makes the link of an emulator to the pretend car slow, as a hotspot can be. "adb forward" ends at the loopback
# device of the emulator: netem delays and limits port 47810 there, so that the kernel of the phone sees the round
# trip in its own TCP connection. A proxy on the PC cannot do that.
#
#   sh tests/link.sh SERIAL RTT_MS MBIT     for example: sh tests/link.sh emulator-5590 165 8
#   sh tests/link.sh SERIAL off
#
# A car that comes over "adb forward tcp:N tcp:47810" reaches the app on the loopback address, which counts as USB.
# This script also starts a relay on port 47999 of the emulator, which connects to the address of its Wi-Fi: with
# "adb forward tcp:N tcp:47999" the car counts as one on the hotspot (other buffer and bit rate).
set -eu
serial=${1:?usage: link.sh SERIAL RTT_MS MBIT, or link.sh SERIAL off}
case $serial in emulator-*) ;; *) echo "only for an emulator" >&2; exit 1;; esac
adb -s "$serial" root >/dev/null
adb -s "$serial" wait-for-device
run() { adb -s "$serial" shell "$@"; }
run tc qdisc del dev lo root 2>/dev/null || true
# Only the relay that an earlier run of this script started.
run 'p=/data/local/tmp/relay.pid; [ -f $p ] && kill $(cat $p) 2>/dev/null; rm -f $p' || true
if [ "$2" = off ]; then
    run ip link set lo mtu 65536
    exit 0
fi
# Packets as on Wi-Fi: with the 64 KB of the loopback device the send buffer counts another way.
run ip link set lo mtu 1500
run tc qdisc add dev lo root handle 1: prio bands 3 priomap 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0
run tc qdisc add dev lo parent 1:3 handle 30: netem delay $(($2 / 2))ms rate "${3:?no rate}mbit" limit 2000
for way in sport dport; do
    run tc filter add dev lo parent 1: protocol ip prio 1 u32 match ip $way 47810 0xffff flowid 1:3
    run tc filter add dev lo parent 1: protocol ipv6 prio 2 u32 match ip6 $way 47810 0xffff flowid 1:3
done
wifi=$(run ip -o -4 addr show wlan0 | sed -n 's/.* inet \([0-9.]*\).*/\1/p')
run "nohup nc -L -p 47999 nc $wifi 47810 >/dev/null 2>&1 & echo \$! > /data/local/tmp/relay.pid"
