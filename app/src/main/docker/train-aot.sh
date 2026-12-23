#!/bin/sh
# Boots the application once to record its ahead of time cache (see Dockerfile.jvm-build). Runs in a
# throwaway stage of the image build: only the cache leaves it, never the state or the log.
set -eu

cache="${1:?usage: train-aot.sh <cache file>}"
log=/tmp/train-aot.log
canary="aot-canary-$(cat /proc/sys/kernel/random/uuid)"

fail() {
  echo "$1" >&2
  sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g' "${log}" | tail -n 60 >&2
  exit 1
}

# shellcheck disable=SC2086
AOT_TRAINING_CANARY="${canary}" QLAWKUS_STARTUP_THOUGHT_ENABLED=false LLM_API_KEY="${canary}" \
  java -XX:AOTCacheOutput="${cache}" ${JAVA_OPTS_APPEND:-} -jar "${JAVA_APP_JAR}" > "${log}" 2>&1 &
pid=$!

attempts=0
until curl -fs -o /dev/null http://localhost:8080/q/health/live; do
  attempts=$((attempts + 1))
  kill -0 "${pid}" 2> /dev/null || fail "the application stopped during the training run"
  [ "${attempts}" -lt 120 ] || fail "the application did not start during the training run"
  sleep 1
done
curl -s -o /dev/null http://localhost:8080/q/health/ready || true
curl -fs -o /dev/null http://localhost:8080/console/first-run || fail "the first-run page did not answer"

kill -TERM "${pid}"
wait "${pid}" || true
[ -s "${cache}" ] || fail "the training run wrote no cache"

token="$(sed -n -E 's/.*setup token ([A-Za-z0-9_-]+).*/\1/p' "${log}" | head -n 1)"
[ -n "${token}" ] || fail "no setup token in the training log, so the cache cannot be checked for it"
for secret in "${canary}" "${token}"; do
  if grep -q -a -F -e "${secret}" "${cache}"; then
    fail "the cache holds a value of the training run"
  fi
done
ls -l "${cache}"
