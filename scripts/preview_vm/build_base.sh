#!/usr/bin/env bash
# Trusted image preparation, not a shell service. Never run as host root or replace a live backing image.
# Usage: build_base.sh NEW_PRIVATE_STATE_DIR [verified-local-minirootfs.tar.gz]
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd -P)
[[ $# -ge 1 && $# -le 2 && $(id -u) != 0 && $(uname -m) == x86_64 ]] || { echo 'Fresh Linux x86_64 state directory, unprivileged builder required.' >&2; exit 2; }
state=$(realpath -m -- "$1"); [[ $state != "$repo" && $state != "$repo/"* ]] || exit 2
# Intentionally refuse even an empty pre-existing state directory. Production scopes are never rewritten.
mkdir -m 700 -- "$state"; stage=$(mktemp -d "$state/.image.XXXXXXXX"); trap 'rm -rf -- "$stage"' EXIT
root=$stage/root; base=$stage/base; mkdir -m 700 -- "$root" "$base"; archive=$stage/root.tgz
name=alpine-minirootfs-3.22.8-x86_64.tar.gz
if [[ $# == 2 ]]; then cp -- "$2" "$archive"; else curl --proto '=https' --proto-redir '=https' --tlsv1.2 --fail --location --silent --show-error "https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/x86_64/$name" -o "$archive"; fi
printf '%s  %s\n' '2d7f46af9b7e86ad64ebeba3fe9b75b62dd5b259e708afb2ab21268f627696e5' "$archive" | sha256sum -c - >/dev/null
(umask 022; tar --extract --gzip --file "$archive" --directory "$root" --no-same-owner)
printf '%s\n' 'https://dl-cdn.alpinelinux.org/alpine/v3.22/main' 'https://dl-cdn.alpinelinux.org/alpine/v3.22/community' >"$root/etc/apk/repositories"
# Only this preparation step talks to Alpine's signed repositories. No host workspace or home mounted.
mkdir -p "$root/etc/ssl/certs"; touch "$root/etc/ssl/certs/ca-certificates.crt" "$root/etc/resolv.conf"
bwrap --unshare-all --unshare-user --share-net --uid 0 --gid 0 --new-session --die-with-parent --clearenv \
 --bind "$root" / --proc /proc --dev /dev --tmpfs /tmp --ro-bind /etc/resolv.conf /etc/resolv.conf --ro-bind /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt \
 --setenv HOME /root --setenv PATH /sbin:/bin:/usr/sbin:/usr/bin /bin/sh -eu -c '
 umask 022; apk add --no-cache bash sudo python3 nodejs npm git gcc musl-dev binutils make linux-virt mkinitfs e2fsprogs-static
 set -- /lib/modules/*; test "$#" = 1; test -d "$1"; mkinitfs -F "base virtio ext4" -o /boot/initramfs-nemesis "${1##*/}"
 apk info -v | sort >/etc/nemesis-base-packages.txt
 '
install -d -m 755 "$root/opt/nemesis-control" "$root/workspace"
install -m 644 "$repo/scripts/preview_vm/guest.py" "$repo/app/src/debug/python/preview_tree.py" "$root/opt/nemesis-control/"
install -m 755 "$repo/scripts/preview_vm/init.sh" "$root/sbin/nemesis-init"
install -m 444 "$root/boot/vmlinuz-virt" "$base/kernel";install -m 444 "$root/boot/initramfs-nemesis" "$base/initrd";install -m 444 "$root/etc/nemesis-base-packages.txt" "$base/packages.txt"
truncate -s 768M "$base/system-v2.raw"
bwrap --unshare-all --unshare-user --uid 0 --gid 0 --ro-bind / / --bind "$base" "$base" --dev /dev /usr/sbin/mkfs.ext4 -q -F -m 0 -d "$root" "$base/system-v2.raw"
chmod 444 "$base/system-v2.raw";(cd "$base" && sha256sum kernel initrd system-v2.raw packages.txt >manifest.sha256);mv -- "$base" "$state/base"
printf 'Base ready; no listener, credential or ADB reverse created.\n'
