#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/app/src/main/assets/alpine/rootfs.cpio.gz"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
url='https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/aarch64/alpine-minirootfs-3.22.8-aarch64.tar.gz'
archive="$tmp/alpine-minirootfs.tar.gz"
curl -fL "$url" -o "$archive"
echo '36091efacd083c1cf5a8c837272530bff4fc72db1fbfdef559f52de0d890bca4  '"$archive" | sha256sum -c -
mkdir "$tmp/rootfs"
tar -xzf "$archive" -C "$tmp/rootfs"
cat > "$tmp/rootfs/init" <<'INIT'
#!/bin/busybox sh
mount -t devtmpfs devtmpfs /dev 2>/dev/null || true
mkdir -p /proc /sys /run /dev/pts
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t devpts devpts /dev/pts
hostname firetraps
printf 'Starting Alpine userspace\n'
exec /bin/sh -c 'echo FIRETRAPS_ALPINE_SHELL_READY; exec /bin/sh -i'
INIT
chmod 0755 "$tmp/rootfs/init"
find "$tmp/rootfs" -exec touch -h -d @0 {} +
mkdir -p "$(dirname "$out")"
(cd "$tmp/rootfs" && LC_ALL=C find . -print0 | sort -z | cpio --null -o -H newc --reproducible --owner=0:0 2>/dev/null | gzip -n -9) > "$out"
printf 'Created %s\n' "$out"
sha256sum "$out"
