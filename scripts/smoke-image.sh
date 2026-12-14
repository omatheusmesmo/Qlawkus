#!/usr/bin/env bash
# Boots an image with no database and no .env, then checks what a published image must do.
# Usage: scripts/smoke-image.sh [--boot-only] <image>
#   --boot-only  stops once /q/health/live answers, for a fake image that has no setup wizard.
# Tuning, all optional: SMOKE_PORT (host port, 8742), SMOKE_NAME_PREFIX (container names, qlawkus),
# SMOKE_LOG_ATTEMPTS (wait for a log line, 90), SMOKE_HEALTH_ATTEMPTS (wait for the port, 30),
# SMOKE_PAUSE (seconds between attempts, 2).
set -euo pipefail

boot_only=false
if [ "${1:-}" = "--boot-only" ]; then
  boot_only=true
  shift
fi
image="${1:?usage: smoke-image.sh [--boot-only] <image>}"
port="${SMOKE_PORT:-8742}"
prefix="${SMOKE_NAME_PREFIX:-qlawkus}"
log_attempts="${SMOKE_LOG_ATTEMPTS:-90}"
health_attempts="${SMOKE_HEALTH_ATTEMPTS:-30}"
pause="${SMOKE_PAUSE:-2}"
own_work=false
if [ -z "${RUNNER_TEMP:-}" ]; then
  work="$(mktemp -d)"
  own_work=true
else
  work="${RUNNER_TEMP}"
fi
smoke="${prefix}-smoke"
other_uid="${prefix}-uid"
containers=()

mask() { sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g'; }

evidence() {
  local status=$?
  trap - EXIT
  if [ "${status}" -ne 0 ]; then
    echo "smoke failed with status ${status}; containers and their last 200 log lines:" >&2
    docker ps -a >&2 || true
    local name
    for name in "${containers[@]}"; do
      docker inspect -f '{{.Name}} exit={{.State.ExitCode}} running={{.State.Running}}' "${name}" >&2 || true
      docker logs --tail 200 "${name}" 2>&1 | mask >&2 || true
    done
  fi
  for name in "${containers[@]}"; do
    docker rm -f "${name}" > /dev/null 2>&1 || true
  done
  if [ "${own_work}" = "true" ]; then
    rm -rf "${work}"
  fi
  exit "${status}"
}
trap evidence EXIT

start() {
  local name="$1"
  shift
  containers+=("${name}")
  docker run -d --name "${name}" "$@" "${image}" > /dev/null
}

running() { [ "$(docker inspect -f '{{.State.Running}}' "$1" 2>/dev/null)" = "true" ]; }

# The shell runs with pipefail, and grep -q (or head) leaves a pipe as soon as it matches, so
# `docker logs | grep -q` fails with SIGPIPE whenever the log is longer than the pipe buffer, even
# though the line is there. Each check therefore reads a snapshot file.
snapshot() { docker logs "$1" > "${work}/$1.log" 2>&1; }
logged() { snapshot "$1"; grep -q -E "$2" "${work}/$1.log"; }

wait_for_log() {
  local _
  for _ in $(seq 1 "${log_attempts}"); do
    if logged "$1" "$2"; then return 0; fi
    running "$1" || return 1
    sleep "${pause}"
  done
  return 1
}

wait_for_live() {
  local _
  for _ in $(seq 1 "${health_attempts}"); do
    running "$1" || { echo "$1 is no longer running" >&2; return 1; }
    if curl -fs -o /dev/null "http://localhost:${port}/q/health/live"; then return 0; fi
    sleep "${pause}"
  done
  echo "/q/health/live did not answer after ${health_attempts} attempts" >&2
  return 1
}

start "${smoke}" -p "${port}:8080"
wait_for_log "${smoke}" "setup token" || { echo "no setup token in the log" >&2; exit 1; }
wait_for_live "${smoke}"
curl -fsS "http://localhost:${port}/q/health/live"
echo
if [ "${boot_only}" = "true" ]; then
  exit 0
fi

status="$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:${port}/console/first-run")"
[ "${status}" = "200" ] || { echo "first-run page answered ${status}" >&2; exit 1; }
token="$(grep -o -m1 'setup token [A-Za-z0-9_-]\+' "${work}/${smoke}.log" | awk '{print $3}' || true)"
[ -n "${token}" ] || { echo "no setup token value in the log" >&2; exit 1; }
password="smoke-test-password-1"
status="$(curl -s -o /dev/null -w '%{http_code}' -X POST "http://localhost:${port}/console/first-run" \
  -d "token=${token}" --data-urlencode "password=${password}" --data-urlencode "confirm=${password}")"
[ "${status}" = "200" ] || { echo "setting the password answered ${status}" >&2; exit 1; }
docker exec "${smoke}" test -f /home/default/.qlawkus/secrets.p12 \
  || { snapshot "${smoke}"; grep -E "instance lock on" "${work}/${smoke}.log" >&2 || true; echo "the keystore is not under /home/default, so it would not survive a new container" >&2; exit 1; }
curl -s -o /dev/null -m 60 -u "qlawkus:${password}" -X POST "http://localhost:${port}/api/chat/sync" \
  -H 'Content-Type: application/json' -d '{"message":"ping"}' || true
if logged "${smoke}" "is not writable|Error injecting"; then
  grep -m3 -E "is not writable|Error injecting" "${work}/${smoke}.log" >&2
  echo "an agent turn failed before reaching the model" >&2
  exit 1
fi
native_failure="MissingReflectionRegistrationError|CreationException|No agent method found|no default \(no arg\) constructor"
if logged "${smoke}" "${native_failure}"; then
  grep -m3 -E "${native_failure}" "${work}/${smoke}.log" | cut -c1-400 >&2
  echo "the image reports a missing reflection registration or a bean it cannot create" >&2
  exit 1
fi
docker exec --user 185 "${smoke}" sh -c 'test "$(sudo -n -u agentdev /usr/bin/env -i /usr/bin/id -un)" = agentdev' \
  || { echo "uid 185 cannot run a command as agentdev through sudo" >&2; exit 1; }
if docker exec --user 185 "${smoke}" sudo -n -u agentdev /usr/bin/env -i /usr/bin/cat /home/default/.qlawkus/secrets.p12 > /dev/null 2>&1; then
  echo "the run-as user can read the agent's keystore" >&2
  exit 1
fi

start "${other_uid}" --user 4321:0 -e QLAWKUS_SHELL_RUN_AS=
wait_for_log "${other_uid}" "instance lock on" || { echo "no instance lock line in the log" >&2; exit 1; }
logged "${other_uid}" "instance lock on /home/default/.qlawkus" \
  || { grep -E "instance lock on" "${work}/${other_uid}.log" >&2 || true; echo "with another uid the state is not under /home/default" >&2; exit 1; }
docker rm -f "${smoke}" > /dev/null
