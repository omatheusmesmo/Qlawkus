#!/usr/bin/env bash
set -e

echo "::group::Reclaiming disk space"
sudo docker image prune --all --force > /dev/null 2>&1 &
for dir in \
  /usr/share/dotnet /usr/share/swift /usr/local/lib/android /opt/ghc /usr/local/.ghcup /opt/pipx \
  /usr/share/rust /usr/local/go /usr/share/miniconda /usr/local/share/powershell \
  /usr/lib/google-cloud-sdk /opt/hostedtoolcache/CodeQL; do
  sudo rm -rf "${dir}" > /dev/null 2>&1 &
done
wait
echo "::endgroup::"

echo "Disk space after cleanup:"
df -h /
