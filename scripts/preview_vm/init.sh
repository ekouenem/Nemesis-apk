#!/bin/sh
mount -o remount,rw / || exit 1
mountpoint -q /proc || mount -t proc proc /proc
mountpoint -q /sys || mount -t sysfs sys /sys
mountpoint -q /dev || mount -t devtmpfs devtmpfs /dev
mkdir -p /dev/pts /run /workspace; mount -t devpts devpts /dev/pts
modprobe virtio_console;ip link set lo up
export PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/root
exec /usr/bin/python3 /opt/nemesis-control/guest.py
