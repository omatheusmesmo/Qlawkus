#!/bin/sh
# Boots the application once, and has one chat turn with a scripted model on the loopback, to record its
# ahead of time cache (see Dockerfile.jvm-build). Runs in a throwaway stage of the image build: only the
# cache leaves it, never the state or the log.
set -eu

cache="${1:?usage: train-aot.sh <cache file> <scripted-model.py>}"
model="${2:?usage: train-aot.sh <cache file> <scripted-model.py>}"
log=/tmp/train-aot.log
model_port=/tmp/train-aot.port
canary="aot-canary-$(cat /proc/sys/kernel/random/uuid)"

fail() {
  echo "$1" >&2
  sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g' "${log}" | tail -n 60 >&2
  exit 1
}

python3 "${model}" --port-file "${model_port}" > /dev/null 2>&1 &
model_pid=$!
trap 'kill "${model_pid}" 2> /dev/null || true' EXIT
attempts=0
until [ -s "${model_port}" ]; do
  attempts=$((attempts + 1))
  [ "${attempts}" -lt 30 ] || { echo "the scripted model did not start" >&2; exit 1; }
  sleep 1
done
model_url="http://127.0.0.1:$(cat "${model_port}")/v1"

# shellcheck disable=SC2086
AOT_TRAINING_CANARY="${canary}" QLAWKUS_STARTUP_THOUGHT_ENABLED=false LLM_API_KEY="${canary}" \
  LLM_BASE_URL="${model_url}" LLM_EMBEDDING_BASE_URL="${model_url}" \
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

token="$(sed -n -E 's/.*setup token ([A-Za-z0-9_-]+).*/\1/p' "${log}" | head -n 1)"
[ -n "${token}" ] || fail "no setup token in the training log, so the chat turn cannot sign in"
curl -fs -o /dev/null http://localhost:8080/console/first-run \
  -d "token=${token}" -d "password=${canary}" -d "confirm=${canary}" || fail "the first-run setup did not answer"
reply="$(curl -s -m 120 -u "qlawkus:${canary}" http://localhost:8080/api/chat/sync \
  -H 'Content-Type: application/json' -d '{"message":"hello"}')" || fail "the chat turn did not answer"
case "${reply}" in
  *"Scripted reply."*) ;;
  *) fail "the chat turn did not reach the scripted model" ;;
esac

kill -TERM "${pid}"
wait "${pid}" || true
[ -s "${cache}" ] || fail "the training run wrote no cache"
for secret in "${canary}" "${token}"; do
  if grep -q -a -F -e "${secret}" "${cache}"; then
    fail "the cache holds a value of the training run"
  fi
done
ls -l "${cache}"
