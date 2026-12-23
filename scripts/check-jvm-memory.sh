#!/usr/bin/env bash
# Reads the heap ceiling and the collector the JVM image really runs with, with and without a memory limit.
# Usage: scripts/check-jvm-memory.sh <image>
set -euo pipefail

image="${1:?usage: check-jvm-memory.sh <image>}"
mib=$((1024 * 1024))

max_heap() {
  docker run --rm "$@" 2> /dev/null | awk '$2 == "MaxHeapSize" { print $4 }'
}

expect() {
  local what="$1" least="$2" most="$3" heap
  shift 3
  heap="$(max_heap "$@")"
  [ -n "${heap}" ] || { echo "FAIL: ${what}: the JVM printed no flags" >&2; exit 1; }
  echo "${what}: heap ceiling $((heap / mib)) MiB"
  if [ "${heap}" -lt $((least * mib)) ] || [ "${heap}" -gt $((most * mib)) ]; then
    echo "FAIL: ${what}: expected between ${least} and ${most} MiB" >&2
    exit 1
  fi
}

flags="-XX:+PrintFlagsFinal -version"
expect "no limit" 480 520 -e JAVA_OPTS="${flags}" "${image}"
expect "4 GiB limit" 480 520 --memory=4g -e JAVA_OPTS="${flags}" "${image}"
expect "512 MiB limit" 240 264 --memory=512m -e JAVA_OPTS="${flags}" "${image}"
expect "owner sets -Xmx" 700 700 -e JAVA_OPTS="-Xmx700m ${flags}" "${image}"
expect "owner sets a share" 1000 1048 --memory=2g -e JAVA_OPTS="-XX:MaxRAMPercentage=50 ${flags}" "${image}"

collector() {
  docker run --rm "$@" 2> /dev/null | awk '$2 ~ /^Use(Serial|Parallel|G1|Z|Shenandoah|Epsilon)GC$/ && $4 == "true" { print $2 }'
}

for wanted in UseSerialGC UseG1GC; do
  extra=""
  [ "${wanted}" = UseSerialGC ] || extra="-XX:+${wanted}"
  found="$(collector -e JAVA_OPTS="${extra} ${flags}" "${image}")"
  echo "JAVA_OPTS='${extra}': ${found:-no collector}"
  [ "${found}" = "${wanted}" ] || { echo "FAIL: expected ${wanted}" >&2; exit 1; }
done
