#!/bin/sh
# Builds the root file system the sandbox runs ffmpeg in: a small Alpine Linux with ffmpeg installed.
# Docker is used only here, as a convenient way to download the packages. The sandbox itself never uses it.
set -eu

OUT="${1:-/var/lib/lumenbox/ffmpeg-rootfs}"
NAME=lumenbox-rootfs-build

if [ -e "$OUT/usr/bin/ffmpeg" ]; then
  echo "$OUT already has ffmpeg. Delete it first to rebuild."
  exit 0
fi

docker rm -f "$NAME" >/dev/null 2>&1 || true
docker run --name "$NAME" alpine:3.20 sh -c 'apk add --no-cache ffmpeg'
sudo mkdir -p "$OUT"
docker export "$NAME" | sudo tar -x -C "$OUT"
docker rm "$NAME" >/dev/null
echo "Done: $OUT"
