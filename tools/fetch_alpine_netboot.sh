#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/app/src/main/assets/alpine"
base='https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/aarch64/netboot'
mkdir -p "$out"
curl -fL "$base/vmlinuz-virt" -o "$out/vmlinuz-virt"
printf '%s  %s\n' \
  'ebf299aa6829b15166008db24b076ac0a8b3e778c72ed66be488742aaf05d741' "$out/vmlinuz-virt" | sha256sum -c -
