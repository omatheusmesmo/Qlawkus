#!/usr/bin/env bash
# Boots the previous published release on a named volume, creates state the way an owner does, replaces
# the container with a new image on the same volume and checks that the state survived.
# Usage: scripts/smoke-upgrade.sh <new-image> [previous-image]
#   previous-image defaults to the `latest` tag of the new image's repository, or `latest-native` when
#   the new tag says -native, so one command checks both packagings.
# Tuning, all optional: SMOKE_PORT (host port, 8743), SMOKE_NAME_PREFIX (container and volume names,
# qlawkus-upgrade), SMOKE_LOG_ATTEMPTS (wait for a log line, 90), SMOKE_HEALTH_ATTEMPTS (wait for a
# port, 30), SMOKE_PAUSE (seconds between attempts, 2), SMOKE_NEW_ARGS (extra `docker run` arguments for
# the new container only, which is how the check is proven to fail: -e QLAWKUS_AGENT_STATE_ROOT=/tmp/moved).
#
# A step the previous release does not serve (the endpoint answers 404 or 405) is skipped with a notice
# that names it, and so is the assertion that depends on it, so a release older than an endpoint never
# blocks the publish. Declare a deliberate breaking change by guarding the matching assertion below on the
# release that changed it, with a comment naming the release note that explains it, never by deleting it.
# SMOKE_NEW_ARGS is split on whitespace, so a value containing a space cannot be passed through it.
# The error check reads the agent's JSON log (a "level" field); it fails when the log has no such field.
set -euo pipefail

new="${1:?usage: smoke-upgrade.sh <new-image> [previous-image]}"
previous="${2:-}"
port="${SMOKE_PORT:-8743}"
prefix="${SMOKE_NAME_PREFIX:-qlawkus-upgrade}"
log_attempts="${SMOKE_LOG_ATTEMPTS:-90}"
health_attempts="${SMOKE_HEALTH_ATTEMPTS:-30}"
pause="${SMOKE_PAUSE:-2}"
new_args="${SMOKE_NEW_ARGS:-}"
# thrillhousebot:allow-secret (throwaway test values for a container that is removed on exit)
password="upgrade-smoke-password-1"
# thrillhousebot:allow-secret
secret_alias="qlawkus.upgrade.MixedCaseSecret"
secret_stored="$(printf '%s' "${secret_alias}" | tr '[:upper:]' '[:lower:]')"
task_id="qlawkus-task-upgrade-smoke"
state_dir="/home/default/.qlawkus/state"
base="http://localhost:${port}"
container="${prefix}-app"
volume="${prefix}-home"

if [ -z "${previous}" ]; then
  repository="${new}"
  case "${new##*/}" in *:*) repository="${new%:*}" ;; esac
  case "${new##*:}" in
    *native*) previous="${repository}:latest-native" ;;
    *) previous="${repository}:latest" ;;
  esac
fi

if [ -z "${RUNNER_TEMP:-}" ]; then
  work="$(mktemp -d)"
  own_work=true
else
  work="${RUNNER_TEMP}/${prefix}"
  mkdir -p "${work}"
  own_work=false
fi

mask() { sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g'; }

evidence() {
  local status=$?
  trap - EXIT
  if [ "${status}" -ne 0 ]; then
    echo "upgrade smoke failed with status ${status}; the container and its last 200 log lines:" >&2
    docker ps -a --filter "name=${container}" >&2 || true
    docker logs --tail 200 "${container}" 2>&1 | mask >&2 || true
  fi
  docker rm -f "${container}" > /dev/null 2>&1 || true
  docker volume rm -f "${volume}" > /dev/null 2>&1 || true
  if [ "${own_work}" = "true" ]; then
    rm -rf "${work}"
  fi
  exit "${status}"
}
trap evidence EXIT

fail() { echo "FAIL: $1" >&2; exit 1; }
ok() { echo "ok:   $1"; }
skip() { echo "skip: $1 (the previous release does not serve it)"; }

running() { [ "$(docker inspect -f '{{.State.Running}}' "${container}" 2>/dev/null)" = "true" ]; }

snapshot() { docker logs "${container}" > "${work}/app.log" 2>&1; }

wait_for_log() {
  local _
  for _ in $(seq 1 "${log_attempts}"); do
    snapshot
    if grep -q -E "$1" "${work}/app.log"; then return 0; fi
    running || return 1
    sleep "${pause}"
  done
  return 1
}

wait_for_live() {
  local _
  for _ in $(seq 1 "${health_attempts}"); do
    running || { echo "${container} is no longer running" >&2; return 1; }
    if curl -fs -o /dev/null "${base}/q/health/live"; then return 0; fi
    sleep "${pause}"
  done
  echo "/q/health/live did not answer after ${health_attempts} attempts" >&2
  return 1
}

start() {
  local image="$1"
  shift
  docker rm -f "${container}" > /dev/null 2>&1 || true
  # shellcheck disable=SC2086
  docker run -d --name "${container}" -p "${port}:8080" -v "${volume}:/home/default" "$@" "${image}" > /dev/null
}

http() {
  local method="$1" path="$2"
  shift 2
  curl -s -o "${work}/body" -w '%{http_code}' -u "qlawkus:${password}" -X "${method}" "${base}${path}" "$@"
}

if ! docker image inspect "${previous}" > /dev/null 2>&1; then
  docker pull "${previous}" > /dev/null || fail "cannot pull the previous release ${previous}"
fi
echo "upgrade ${previous} -> ${new}"

docker volume create "${volume}" > /dev/null
start "${previous}"
wait_for_log "setup token" || fail "the previous release printed no setup token"
wait_for_live
token="$(grep -o -m1 'setup token [A-Za-z0-9_-]\+' "${work}/app.log" | awk '{print $3}' || true)"
[ -n "${token}" ] || fail "no setup token value in the previous release log"
status="$(curl -s -o /dev/null -w '%{http_code}' -X POST "${base}/console/first-run" \
  -d "token=${token}" --data-urlencode "password=${password}" --data-urlencode "confirm=${password}")"
unset token
[ "${status}" = "200" ] || fail "setting the password on the previous release answered ${status}"

secret_made=false
status="$(http PUT /api/admin/secrets -H 'Content-Type: application/json' \
  -d "{\"alias\":\"${secret_alias}\",\"value\":\"upgrade-smoke-value\"}")"
case "${status}" in
  204) secret_made=true ;;
  404 | 405) skip "storing a secret" ;;
  *) fail "storing a secret on the previous release answered ${status}" ;;
esac

rule_made=false
status="$(http PUT /api/admin/permissions/cells/default/execute -H 'Content-Type: application/json' \
  -d '{"level":"ask"}')"
case "${status}" in
  200) rule_made=true ;;
  404 | 405) skip "setting a permission rule" ;;
  *) fail "setting a permission rule on the previous release answered ${status}" ;;
esac

docker exec -i "${container}" sh -c "mkdir -p '${state_dir}/scheduled-tasks' && cat > '${state_dir}/scheduled-tasks/${task_id}.json'" <<TASK
{"id":"${task_id}","memoryId":"qlawkus-shared","destination":{"providerId":"example","chatId":"0","threadId":null},"task":"Example upgrade check","cron":"0 0 9 * * ? 2099","oneShot":true,"createdAt":"2026-01-01T00:00:00Z","status":"ACTIVE","crewTemplate":null,"crewValues":{}}
TASK

docker stop "${container}" > /dev/null
docker rm "${container}" > /dev/null

start "${new}" ${new_args}
wait_for_live
sleep "${pause}"
snapshot

if grep -q "setup token" "${work}/app.log"; then
  fail "the new image asks for a setup token again, so the admin password did not survive"
fi
ok "the admin password survived: no setup token is printed"

status="$(http GET /api/admin/secrets)"
[ "${status}" = "200" ] || fail "the new image answers ${status} to the admin password from the previous release"
ok "the admin password from the previous release authenticates"

if [ "${secret_made}" = "true" ]; then
  grep -q "${secret_stored}" "${work}/body" || fail "the secret ${secret_stored} is not listed after the upgrade"
  ok "the secret with a mixed case name is listed"
fi

if [ "${rule_made}" = "true" ]; then
  status="$(http GET /api/admin/permissions)"
  [ "${status}" = "200" ] || fail "listing the permission matrix answered ${status}"
  grep -q '"execute":{"level":"ask"' "${work}/body" || fail "the permission rule did not survive the upgrade"
  ok "the permission rule survived"
fi

status="$(http DELETE "/api/admin/scheduled-tasks/${task_id}")"
[ "${status}" = "204" ] || fail "the scheduled task was not loaded by the new image (cancel answered ${status})"
ok "the scheduled task written by the previous release was loaded"

status="$(curl -s -o /dev/null -w '%{http_code}' "${base}/q/health/ready")"
[ "${status}" = "200" ] || fail "/q/health/ready answered ${status}"
ok "/q/health/ready is UP"

grep -q '"level":"' "${work}/app.log" || fail "the agent log has no JSON level field, so its errors cannot be checked"
if grep -E '"level":"(ERROR|SEVERE)"' "${work}/app.log" | grep -E -i 'state|keystore|secret|permission|scheduled|load|read' > "${work}/errors.log"; then
  head -n 3 "${work}/errors.log" | cut -c1-400 >&2
  fail "the new image logged an error while reading the previous state"
fi
ok "no error from reading the previous state"
echo "upgrade smoke passed"
