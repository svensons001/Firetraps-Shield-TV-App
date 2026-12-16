#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
asset_dir="$root/app/src/main/assets/alpine"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/rootfs" "$tmp/modules" "$asset_dir"
rootfs_url='https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/aarch64/alpine-minirootfs-3.22.8-aarch64.tar.gz'
curl -fL "$rootfs_url" -o "$tmp/alpine-minirootfs.tar.gz"
printf '%s  %s\n' '36091efacd083c1cf5a8c837272530bff4fc72db1fbfdef559f52de0d890bca4' "$tmp/alpine-minirootfs.tar.gz" | sha256sum -c -
tar -xzf "$tmp/alpine-minirootfs.tar.gz" -C "$tmp/rootfs"
kernel_apk_url='https://dl-cdn.alpinelinux.org/alpine/v3.22/main/aarch64/linux-virt-6.12.118-r0.apk'
curl -fL "$kernel_apk_url" -o "$tmp/linux-virt.apk"
printf '%s  %s\n' 'a78f4198dbdfa84a342f0146d9b8509ec89b76b760b6830a4374b98aead53949' "$tmp/linux-virt.apk" | sha256sum -c -
tar --warning=no-unknown-keyword -xzf "$tmp/linux-virt.apk" -C "$tmp/modules" 2>/dev/null
# Install filesystem checker/resizer into the aarch64 initramfs. apk verifies
# Alpine repository signatures and exact package versions; scripts never run.
docker run --rm -v "$tmp/rootfs:/rootfs" alpine:3.22 sh -lc '
  apk --root /rootfs --initdb --arch aarch64 --no-scripts \
    --repository https://dl-cdn.alpinelinux.org/alpine/v3.22/main \
    add libeconf=0.6.3-r0 libblkid=2.41.6-r1 libcom_err=1.47.2-r2 \
        e2fsprogs-libs=1.47.2-r2 libuuid=2.41.6-r1 \
        e2fsprogs=1.47.2-r2 e2fsprogs-extra=1.47.2-r2
'
# The package database and downloaded indexes are build-time metadata only.
docker run --rm -v "$tmp/rootfs:/rootfs" alpine:3.22 sh -lc \
  'rm -rf /rootfs/lib/apk /rootfs/var/cache/apk'
ssh_apks="$tmp/rootfs/opt/firetraps-apks"
mkdir -p "$ssh_apks"
while read -r package digest; do
  archive="$ssh_apks/$package.apk"
  curl -fL "https://dl-cdn.alpinelinux.org/alpine/v3.22/main/aarch64/$package.apk" -o "$archive"
  printf '%s  %s\n' "$digest" "$archive" | sha256sum -c -
done <<'PACKAGES'
dropbear-2025.88-r1 1f0be7952d825fc368ca2efc37d63ef104775e87c1a2c3f436afd1aebd285ace
skalibs-libs-2.14.4.0-r0 cf56900eea79347e8ccdaccb2917a19dae138d1eb083b4b80f85ea1bd73998be
utmps-libs-0.1.3.1-r0 dbc6a9bd1d1899074b60ada4ad7e8d3ce6eaabb5d9e3ff532c27d78c82d38a40
PACKAGES
kernel_release='6.12.118-0-virt'
module_root="$tmp/modules/lib/modules/$kernel_release"
modules_dep="$module_root/modules.dep"
test -s "$tmp/modules/boot/vmlinuz-virt"
test -s "$modules_dep"
declare -A staged_modules=()
module_load_order=()
copy_module_with_dependencies() {
  local module="$1"
  local dependency
  local dependencies
  local destination
  [[ -z "${staged_modules[$module]:-}" ]] || return 0
  staged_modules[$module]=1
  dependencies="$(awk -F ': ' -v wanted="$module.ko.gz" '$1 == wanted { print $2 }' "$modules_dep")"
  for dependency in $dependencies; do
    copy_module_with_dependencies "${dependency%.ko.gz}"
  done
  destination="$tmp/rootfs/lib/modules/$kernel_release/kernel/${module#kernel/}.ko"
  mkdir -p "$(dirname "$destination")"
  gzip -dc "$module_root/$module.ko.gz" > "$destination"
  module_load_order+=("$module")
}
for module in \
  kernel/drivers/virtio/virtio_mmio \
  kernel/net/packet/af_packet \
  kernel/net/core/failover \
  kernel/drivers/net/net_failover \
  kernel/drivers/net/virtio_net \
  kernel/fs/netfs/netfs \
  kernel/net/9p/9pnet \
  kernel/fs/9p/9p \
  kernel/net/9p/9pnet_virtio \
  kernel/drivers/block/virtio_blk \
  kernel/lib/crc16 \
  kernel/crypto/crc32c_generic \
  kernel/lib/libcrc32c \
  kernel/fs/mbcache \
  kernel/fs/jbd2/jbd2 \
  kernel/fs/ext4/ext4 \
  kernel/fs/overlayfs/overlay \
  kernel/drivers/net/macvlan \
  kernel/drivers/net/ipvlan/ipvlan \
  kernel/drivers/net/veth \
  kernel/net/bridge/bridge \
  kernel/net/bridge/br_netfilter \
  kernel/net/ipv4/netfilter/ip_tables \
  kernel/net/ipv4/netfilter/iptable_nat \
  kernel/net/netfilter/nf_tables \
  kernel/net/netfilter/nf_conntrack \
  kernel/net/netfilter/nf_nat \
  kernel/net/netfilter/nft_compat \
  kernel/net/netfilter/nft_chain_nat \
  kernel/net/netfilter/nft_masq \
  kernel/net/netfilter/xt_addrtype \
  kernel/net/netfilter/xt_MASQUERADE \
  kernel/net/netfilter/xt_conntrack \
  kernel/net/netfilter/xt_tcpudp \
  kernel/drivers/net/vxlan/vxlan; do
  copy_module_with_dependencies "$module"
done
cat > "$tmp/rootfs/init" <<INIT
#!/bin/busybox sh
mount -t devtmpfs devtmpfs /dev 2>/dev/null || true
mkdir -p /proc /sys /run /dev/pts /newroot
mount -t proc proc /proc
mount -t sysfs sysfs /sys
mount -t devpts devpts /dev/pts
mods="/lib/modules/$kernel_release/kernel"
$(for module in "${module_load_order[@]}"; do printf '/sbin/insmod "$mods/%s.ko" || true\n' "${module#kernel/}"; done)
if [ -d /sys/module/macvlan ]; then
  echo FIRETRAPS_MACVLAN_MODULE_READY
else
  echo FIRETRAPS_MACVLAN_MODULE_LOAD_FAILED
fi
if [ -d /sys/module/ipvlan ]; then
  echo FIRETRAPS_IPVLAN_MODULE_READY
else
  echo FIRETRAPS_IPVLAN_MODULE_LOAD_FAILED
fi
i=0
while [ ! -b /dev/vda ] && [ "\$i" -lt 20 ]; do sleep 1; i=\$((i+1)); done
if [ ! -b /dev/vda ]; then echo FIRETRAPS_ROOTDISK_DEVICE_MISSING; exec /bin/sh -i; fi
/sbin/e2fsck -f -p /dev/vda
fsck_status=\$?
if [ "\$fsck_status" -gt 2 ]; then
  echo FIRETRAPS_ROOTDISK_FSCK_FAILED status=\$fsck_status
  exec /bin/sh -i
fi
if ! /usr/sbin/resize2fs /dev/vda; then
  echo FIRETRAPS_ROOTDISK_RESIZE_FAILED
  exec /bin/sh -i
fi
if ! mount -t ext4 -o rw /dev/vda /newroot; then echo FIRETRAPS_ROOTDISK_MOUNT_FAILED; exec /bin/sh -i; fi
mkdir -p /newroot/mnt/shared
if mount -t 9p -o trans=virtio,version=9p2000.L shared /newroot/mnt/shared; then
  echo FIRETRAPS_SHARED_9P_MOUNTED
else
  echo FIRETRAPS_SHARED_9P_MOUNT_FAILED
fi
mkdir -p /newroot/dev /newroot/proc /newroot/sys /newroot/run
mount --bind /dev /newroot/dev
mount -t proc proc /newroot/proc
mount -t sysfs sysfs /newroot/sys
mkdir -p /newroot/sys/fs/cgroup
if mount -t cgroup2 cgroup2 /newroot/sys/fs/cgroup; then
  echo FIRETRAPS_CGROUP2_MOUNTED
else
  echo FIRETRAPS_CGROUP2_MOUNT_FAILED
fi
mount --bind /run /newroot/run
hostname firetraps
ip link set lo up 2>/dev/null || ifconfig lo up 2>/dev/null || true
ifconfig eth0 up 2>/dev/null || true
if ! udhcpc -i eth0 -q -n -t 5; then
  ifconfig eth0 10.0.2.15 netmask 255.255.255.0 up 2>/dev/null || true
  route add default gw 10.0.2.2 2>/dev/null || true
  printf 'nameserver 10.0.2.3\n' > /etc/resolv.conf
fi
rm -f /newroot/etc/resolv.conf
if [ -s /etc/resolv.conf ]; then
  printf 'nameserver 1.1.1.1\n' > /etc/resolv.conf
  cp /etc/resolv.conf /newroot/etc/resolv.conf
  echo FIRETRAPS_DNS_CONFIGURED
fi
if [ ! -x /newroot/usr/sbin/dropbear ]; then
  mkdir -p /newroot/opt/firetraps-apks
  cp /opt/firetraps-apks/*.apk /newroot/opt/firetraps-apks/
  chroot /newroot /bin/sh -c '/sbin/apk --no-network add /opt/firetraps-apks/*.apk'
fi
chown 0:0 /newroot/root
chmod 0700 /newroot/root
if [ -s /newroot/mnt/shared/firetraps-debug-authorized_keys ]; then
  mkdir -p /newroot/root/.ssh
  cp /newroot/mnt/shared/firetraps-debug-authorized_keys /newroot/root/.ssh/authorized_keys
  chown 0:0 /newroot/root/.ssh /newroot/root/.ssh/authorized_keys
  chmod 0700 /newroot/root/.ssh
  chmod 0600 /newroot/root/.ssh/authorized_keys
  chroot /newroot /usr/sbin/dropbear -R -E -p 22 >> /newroot/var/log/dropbear-early.log 2>&1 &
  echo FIRETRAPS_EARLY_SSH_DIAGNOSTIC_STARTED
fi
# Optional site-specific L2 overlay. The peer below is documentation-only;
# replace it with the intended peer before building/enabling this path.
vxlan_enable=/newroot/mnt/shared/firetraps-shield-vxlan0.enabled
if [ -s "\$vxlan_enable" ] && grep -qx 'v1' "\$vxlan_enable"; then
  echo FIRETRAPS_SHIELD_VXLAN_STARTING
  if chroot /newroot /sbin/ip link add br-shield50-l2 type bridge &&
     chroot /newroot /sbin/ip link set dev br-shield50-l2 mtu 1450 &&
     chroot /newroot /sbin/ip link set dev br-shield50-l2 up &&
     chroot /newroot /sbin/ip link add vxlan0 type vxlan id 4242 remote 198.51.100.23 dev eth0 dstport 4789 &&
     chroot /newroot /sbin/ip link set dev vxlan0 mtu 1450 &&
     chroot /newroot /sbin/ip link set dev vxlan0 master br-shield50-l2 &&
     chroot /newroot /sbin/ip link set dev vxlan0 up; then
    echo FIRETRAPS_SHIELD_VXLAN_READY
  else
    echo FIRETRAPS_SHIELD_VXLAN_FAILED
  fi
fi
# Opt-in diagnostic path: skip container daemons and expose the guest shell only
# when an explicit marker is present in the app's shared folder.
if [ -s /newroot/mnt/shared/firetraps-debug-shell-only ]; then
  echo FIRETRAPS_DEBUG_SHELL_ONLY
  echo FIRETRAPS_DEBUG_SHELL_READY
  exec chroot /newroot /bin/sh -i
fi
if [ -x /newroot/usr/bin/containerd ] && [ -x /newroot/usr/bin/dockerd ]; then
  mkdir -p /newroot/run/containerd /newroot/var/lib/containerd /newroot/var/lib/docker /newroot/var/log /newroot/etc/containerd
  : > /newroot/var/log/containerd.log
  : > /newroot/var/log/dockerd.log
  printf 'version = 2\\ndisabled_plugins = ["io.containerd.grpc.v1.cri"]\\n' > /newroot/etc/containerd/config.toml
  echo FIRETRAPS_CONTAINERD_CRI_DISABLED
  echo FIRETRAPS_CONTAINERD_STARTING
  chroot /newroot /bin/sh -c 'export PATH=/usr/sbin:/usr/bin:/sbin:/bin; exec /usr/bin/containerd --config /etc/containerd/config.toml --address /run/containerd/containerd.sock --root /var/lib/containerd --state /run/containerd' >> /newroot/var/log/containerd.log 2>&1 &
  echo FIRETRAPS_CONTAINERD_PROCESS_LAUNCHED
  diagnose_containerd() {
    found=0
    echo FIRETRAPS_CONTAINERD_PROC_BEGIN
    for proc in /proc/[0-9]*; do
      [ -r "\$proc/comm" ] || continue
      IFS= read -r comm < "\$proc/comm" || continue
      [ "\$comm" = containerd ] || continue
      found=1
      pid=\${proc##*/}
      echo FIRETRAPS_CONTAINERD_PID=\$pid
      awk '{printf "FIRETRAPS_CONTAINERD_CPU_STATE=%s USER_TICKS=%s SYSTEM_TICKS=%s\\n", \$3, \$14, \$15}' "\$proc/stat" 2>/dev/null || true
      printf 'FIRETRAPS_CONTAINERD_WCHAN='
      cat "\$proc/wchan" 2>/dev/null | tr '\\n' ' '
      printf '\\nFIRETRAPS_CONTAINERD_SYSCALL='
      cat "\$proc/syscall" 2>/dev/null | tr '\\n' ' '
      printf '\\n'
      grep -E '^(State|VmRSS|Threads|voluntary_ctxt_switches|nonvoluntary_ctxt_switches):' "\$proc/status" 2>/dev/null | tr '\\n' ';'
      printf '\\n'
    done
    [ "\$found" -eq 1 ] || echo FIRETRAPS_CONTAINERD_PROC_NOT_FOUND
    echo FIRETRAPS_CONTAINERD_PROC_END
  }
  i=0
  while ! grep -q 'containerd successfully booted' /newroot/var/log/containerd.log && [ "\$i" -lt 300 ]; do
    sleep 1
    i=\$((i+1))
    if [ "\$((i % 30))" -eq 0 ]; then
      echo FIRETRAPS_CONTAINERD_WAIT_SECONDS=\$i
      diagnose_containerd
    fi
  done
  if grep -q 'containerd successfully booted' /newroot/var/log/containerd.log; then
    echo FIRETRAPS_CONTAINERD_READY
    docker_log=/newroot/var/log/dockerd.log
    network_db=/newroot/var/lib/docker/network/files/local-kv.db
    start_dockerd() {
      chroot /newroot /bin/sh -c 'export PATH=/usr/sbin:/usr/bin:/sbin:/bin; exec /usr/bin/dockerd --debug --containerd=/run/containerd/containerd.sock --host=unix:///run/docker.sock --data-root=/var/lib/docker --storage-driver=overlay2 --userland-proxy=false --bridge=none --iptables=false --ip-masq=false --ip-forward=false' >> "\$docker_log" 2>&1 &
    }
    diagnose_dockerd() {
      found=0
      echo FIRETRAPS_DOCKER_PROC_BEGIN
      for proc in /proc/[0-9]*; do
        [ -r "\$proc/comm" ] || continue
        IFS= read -r comm < "\$proc/comm" || continue
        [ "\$comm" = dockerd ] || continue
        found=1
        pid=\${proc##*/}
        echo FIRETRAPS_DOCKER_PID=\$pid
        awk '{printf "FIRETRAPS_DOCKER_CPU_STATE=%s USER_TICKS=%s SYSTEM_TICKS=%s\\n", \$3, \$14, \$15}' "\$proc/stat" 2>/dev/null || true
        printf 'FIRETRAPS_DOCKER_WCHAN='
        cat "\$proc/wchan" 2>/dev/null | tr '\\n' ' '
        printf '\\nFIRETRAPS_DOCKER_SYSCALL='
        cat "\$proc/syscall" 2>/dev/null | tr '\\n' ' '
        printf '\\n'
        grep -E '^(State|VmRSS|Threads|voluntary_ctxt_switches|nonvoluntary_ctxt_switches):' "\$proc/status" 2>/dev/null | tr '\\n' ';'
        printf '\\n'
      done
      [ "\$found" -eq 1 ] || echo FIRETRAPS_DOCKER_PROC_NOT_FOUND
      echo FIRETRAPS_DOCKER_PROC_END
    }
    wait_dockerd() {
      i=0
      while [ "\$i" -lt 450 ]; do
        if grep -q 'API listen on /run/docker.sock' "\$docker_log"; then return 0; fi
        if grep -q 'failed to start daemon:' "\$docker_log"; then return 1; fi
        sleep 1
        i=\$((i+1))
        if [ "\$((i % 30))" -eq 0 ]; then
          echo FIRETRAPS_DOCKER_WAIT_SECONDS=\$i
          diagnose_dockerd
        fi
      done
      return 2
    }
    emit_dockerd_log() {
      echo FIRETRAPS_DOCKER_LOG_BEGIN
      tail -n 40 "\$docker_log" 2>/dev/null || true
      echo FIRETRAPS_DOCKER_LOG_END
    }
    start_dockerd
    echo FIRETRAPS_DOCKER_STARTING
    if wait_dockerd; then
      echo FIRETRAPS_DOCKER_READY
    else
      docker_status=\$?
      emit_dockerd_log
      if [ "\$docker_status" -eq 2 ]; then
        echo FIRETRAPS_DOCKER_READINESS_TIMEOUT
      # A fresh guest can surface a duplicate docker0 bridge as an IPAM pool
      # overlap before libnetwork emits its more specific bridge-name error.
      elif [ -s "\$network_db" ] && { grep -q 'networks have same bridge name' "\$docker_log" || grep -q 'invalid pool request: Pool overlaps with other one on this address space' "\$docker_log"; }; then
        backup=/newroot/var/lib/docker/network/files/local-kv.db.firetraps-backup.\$(date +%s)
        if cp -p "\$network_db" "\$backup" && cp "\$docker_log" /newroot/var/log/dockerd-conflict.log; then
          rm -f "\$network_db"
          : > "\$docker_log"
          echo FIRETRAPS_DOCKER_NETWORK_DB_BACKED_UP
          start_dockerd
          if wait_dockerd; then
            echo FIRETRAPS_DOCKER_READY
          else
            recovery_status=\$?
            emit_dockerd_log
            if [ "\$recovery_status" -eq 2 ]; then
              echo FIRETRAPS_DOCKER_RECOVERY_TIMEOUT
            else
              echo FIRETRAPS_DOCKER_RECOVERY_FAILED
            fi
          fi
        else
          echo FIRETRAPS_DOCKER_RECOVERY_BACKUP_FAILED
        fi
      else
        echo FIRETRAPS_DOCKER_START_FAILED
      fi
    fi
  else
    echo FIRETRAPS_CONTAINERD_READINESS_TIMEOUT
    echo FIRETRAPS_CONTAINERD_LOG_BEGIN
    tail -n 40 /newroot/var/log/containerd.log 2>/dev/null || true
    echo FIRETRAPS_CONTAINERD_LOG_END
  fi
fi
# Android-host tar extraction in earlier root disks left /root owned by host UID.
# Enforce Dropbear's strict root-home ownership checks before opening SSH.
chown 0:0 /newroot/root
chmod 0700 /newroot/root
if [ -d /newroot/root/.ssh ]; then
  chown 0:0 /newroot/root/.ssh
  chmod 0700 /newroot/root/.ssh
fi
if [ -f /newroot/root/.ssh/authorized_keys ]; then
  chown 0:0 /newroot/root/.ssh/authorized_keys
  chmod 0600 /newroot/root/.ssh/authorized_keys
fi
if [ -x /newroot/usr/sbin/dropbear ] && ! chroot /newroot /bin/busybox pidof dropbear >/dev/null 2>&1; then
  chroot /newroot /usr/sbin/dropbear -R -E -p 22
  printf 'FIRETRAPS_DROPBEAR_STARTED\n'
elif [ ! -x /newroot/usr/sbin/dropbear ]; then
  printf 'FIRETRAPS_DROPBEAR_INSTALL_FAILED\n'
fi
printf 'FIRETRAPS_ALPINE_PERSISTENT_ROOT_READY\n'
exec chroot /newroot /bin/sh -i
INIT
chmod 0755 "$tmp/rootfs/init"
# apk writes some root-owned files; normalize timestamps inside the container
# that owns them so the host-side build user need not mutate their metadata.
docker run --rm -v "$tmp/rootfs:/rootfs" ghcr.io/cirruslabs/android-sdk:35 \
  bash -lc 'find /rootfs -exec touch -h -d @0 {} +'
# Retain the module directory for explicit, reproducible module insertion.
cp "$tmp/modules/boot/vmlinuz-virt" "$asset_dir/vmlinuz-virt"
(cd "$tmp/rootfs" && LC_ALL=C find . -print0 | sort -z | cpio --null -o -H newc --reproducible --owner=0:0 2>/dev/null | gzip -n -9) > "$asset_dir/persistent-initramfs.cpio.gz"
sha256sum "$asset_dir/vmlinuz-virt" "$asset_dir/persistent-initramfs.cpio.gz"
ls -lh "$asset_dir/vmlinuz-virt" "$asset_dir/persistent-initramfs.cpio.gz"
