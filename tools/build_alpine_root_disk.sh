#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
asset_dir="$root/app/src/main/assets/alpine"
tmp="$(mktemp -d)"
cleanup() {
  docker run --rm -v "$tmp:/cleanup" alpine:3.22 sh -c 'rm -rf /cleanup/rootfs /cleanup/alpine-minirootfs.tar.gz /cleanup/init' >/dev/null 2>&1 || true
  rmdir "$tmp" 2>/dev/null || true
}
trap cleanup EXIT
url='https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/aarch64/alpine-minirootfs-3.22.8-aarch64.tar.gz'
curl -fL "$url" -o "$tmp/alpine-minirootfs.tar.gz"
printf '%s  %s\n' '36091efacd083c1cf5a8c837272530bff4fc72db1fbfdef559f52de0d890bca4' "$tmp/alpine-minirootfs.tar.gz" | sha256sum -c -
mkdir "$tmp/rootfs"
# Extract as container root so root-owned paths such as /root remain UID 0.
docker run --rm -v "$tmp:/work" ghcr.io/cirruslabs/android-sdk:35 \
  bash -lc 'tar --numeric-owner -xzf /work/alpine-minirootfs.tar.gz -C /work/rootfs'

# Install SSH and Docker into the aarch64 root disk. apk only extracts
# packages here; it does not execute guest maintainer scripts.
docker run --rm -v "$tmp/rootfs:/rootfs" alpine:3.22 sh -lc '
  set -euo pipefail
  apk --root /rootfs --initdb --arch aarch64 --no-scripts --allow-untrusted \
    --repository https://dl-cdn.alpinelinux.org/alpine/v3.22/main \
    --repository https://dl-cdn.alpinelinux.org/alpine/v3.22/community \
    add dropbear docker=28.3.3-r5 iproute2=6.15.0-r0
'
cat > "$tmp/init" <<'INIT'
#!/bin/busybox sh
mount -t devtmpfs devtmpfs /dev 2>/dev/null || true
mkdir -p /proc /sys /run /dev/pts /newroot
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t devpts devpts /dev/pts
mods=/lib/modules/6.12.118-0-virt/kernel
/sbin/insmod "$mods/drivers/net/virtio_net.ko" 2>/dev/null || true
udhcpc -i eth0 -q -n -t 5 || true
hostname firetraps
printf 'FIRETRAPS_ALPINE_PERSISTENT_ROOT_READY\\n'
if mount -t ext4 -o rw /dev/vda /newroot; then
  mkdir -p /newroot/dev /newroot/proc /newroot/sys /newroot/run
  mount --bind /dev /newroot/dev
  mount -t proc proc /newroot/proc
  mount -t sysfs sysfs /newroot/sys
  mount --bind /run /newroot/run
  chroot /newroot /usr/sbin/dropbear -R -E -p 22
  echo FIRETRAPS_DROPBEAR_STARTED
  exec chroot /newroot /bin/sh -i
fi
exec /bin/sh -i
INIT
docker run --rm -v "$tmp/rootfs:/rootfs" -v "$tmp/init:/firetraps-init:ro" alpine:3.22 sh -lc '
  mkdir -p /rootfs/etc/apk
  printf "%s\n" "https://dl-cdn.alpinelinux.org/alpine/v3.22/main" "https://dl-cdn.alpinelinux.org/alpine/v3.22/community" > /rootfs/etc/apk/repositories
  cp /firetraps-init /rootfs/init
  chmod 0755 /rootfs/init
'
mkdir -p "$asset_dir"
# e2fsprogs is supplied by the same pinned Android SDK image used for app builds.
docker run --rm -v "$tmp/rootfs:/rootfs" -v "$asset_dir:/assets" ghcr.io/cirruslabs/android-sdk:35 bash -lc 'find /rootfs -exec touch -h -d @0 {} + && truncate -s 512M /assets/rootfs.ext4 && mke2fs -q -t ext4 -F -b 4096 -L FIRETRAPS -U 7db81bc3-9704-4d84-bcfa-7a0b0af14021 -E lazy_itable_init=0,lazy_journal_init=0 -d /rootfs /assets/rootfs.ext4 && gzip -n -9 -f /assets/rootfs.ext4'
sha256sum "$asset_dir/rootfs.ext4.gz"
ls -lh "$asset_dir/rootfs.ext4.gz"
