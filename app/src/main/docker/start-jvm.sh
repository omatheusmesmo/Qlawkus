#!/bin/sh
# Entrypoint of the JVM image. The heap ceiling is half of the memory the container may use, and never
# more than 512 MiB. It is given as a share, so that an owner's -Xmx or -XX:MaxRAMPercentage replaces it.
# The serial collector fits a heap of that size; it steps aside when the owner names another one, because
# the JVM refuses to start with two.
# The heap starts at 32 MiB, because the ahead of time cache is loaded into it before it can grow and the
# JVM aborts when it does not fit. The JDK default is 1/64 of the memory, only 8 MiB in a 512 MiB container.
set -eu

memory_kib="$(awk '/^MemTotal:/ { print $2 }' /proc/meminfo)"
for file in /sys/fs/cgroup/memory.max /sys/fs/cgroup/memory/memory.limit_in_bytes; do
  [ -r "${file}" ] || continue
  memory_kib="$(awk -v host="${memory_kib}" '{ kib = $1 / 1024 } $1 == "max" || kib > host { kib = host } { printf "%d", kib }' "${file}")"
  break
done
heap_share="$(LC_ALL=C awk -v kib="${memory_kib}" 'BEGIN { share = 512 * 1024 * 100 / kib; printf "%.2f", share < 50 ? share : 50 }')"

collector="-XX:+UseSerialGC"
case " ${JAVA_STARTUP_OPTS:-} ${JAVA_OPTS:-} ${JAVA_OPTS_APPEND:-} " in
  *" -XX:+Use"*"GC "*) collector="" ;;
esac

# umask 0007 keeps what the agent creates in the shared workspace writable by the agentdev group and
# closed to everyone else.
umask 0007
# shellcheck disable=SC2086
exec java -Xms32m "-XX:MaxRAMPercentage=${heap_share}" ${collector} ${JAVA_STARTUP_OPTS:-} ${JAVA_OPTS:-} ${JAVA_OPTS_APPEND:-} \
  -jar "${JAVA_APP_JAR}" "$@"
