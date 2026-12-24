#!/usr/bin/env bash
# Proves that the JVM image starts from its ahead of time cache. The JVM ignores a cache it cannot use
# and only starts slower, so a smoke boot stays green without it.
# Usage: scripts/check-aot-cache.sh <image>
set -euo pipefail

image="${1:?usage: check-aot-cache.sh <image>}"
name="qlawkus-aot-check-$$"
trap 'docker rm -f -v "${name}" > /dev/null 2>&1 || true' EXIT

fail() {
  echo "FAIL: $1" >&2
  docker logs --tail 40 "${name}" 2>&1 | sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g' >&2 || true
  exit 1
}

boot() {
  docker rm -f -v "${name}" > /dev/null 2>&1 || true
  docker run -d --name "${name}" "$@" > /dev/null
}

wait_for_live() {
  local _
  for _ in $(seq 1 90); do
    [ "$(docker inspect -f '{{.State.Running}}' "${name}")" = "true" ] || return 1
    if docker exec "${name}" curl -fs -o /dev/null http://localhost:8080/q/health/live; then return 0; fi
    sleep 1
  done
  return 1
}

# Loaded from the cache at boot only when the training run had a chat turn.
chat_class="dev.langchain4j.model.openai.internal.chat.ChatCompletionRequest"
strict="-XX:AOTMode=on -Xlog:class+load=info:file=/tmp/classes.log"

for limits in "" "--memory=1g --cpus=1" "--memory=256m --cpus=1"; do
  # shellcheck disable=SC2086
  boot ${limits} -e JAVA_OPTS="${strict}" "${image}"
  wait_for_live || fail "the image does not start when the cache is mandatory (limits: ${limits:-none})"
  for package in io.quarkus. dev.omatheusmesmo.qlawkus.; do
    cached="$(docker exec "${name}" grep -F "${package}" /tmp/classes.log | grep -c 'source: shared objects file' || true)"
    echo "limits: ${limits:-none}, ${package}* classes from the cache: ${cached}"
    [ "${cached}" -ge 100 ] || fail "only ${cached} ${package}* classes came from the cache"
  done
  docker exec "${name}" grep -F "${chat_class} " /tmp/classes.log | grep -q 'source: shared objects file' \
    || fail "${chat_class} is not in the cache, so the training run had no chat turn"
done

boot "${image}"
wait_for_live || fail "the image does not start with its own options"
if docker logs "${name}" 2>&1 | grep -E '\[(warning|error)\]\[(aot|cds)'; then
  fail "the JVM complains about the cache"
fi

boot -e JAVA_OPTS="${strict}" --entrypoint sh "${image}" -c \
  'touch /deployments/quarkus-run.jar && exec java ${JAVA_STARTUP_OPTS} ${JAVA_OPTS} ${JAVA_OPTS_APPEND} -jar "${JAVA_APP_JAR}"'
if wait_for_live; then
  fail "a cache that does not match the jars was accepted, so this check proves nothing"
fi
echo "the image starts from its cache"
