#!/usr/bin/env bash
# Runs an image on the smallest machine the documentation promises, and fails when it no longer fits.
# The container gets a memory limit with no swap and a CPU limit. It then completes the first-run setup,
# answers turns that call the shell and the file search, and runs a scheduled task, all against a
# scripted model. A process killed for memory, a slow turn or a slow start fails the check.
#
# Usage: scripts/check-hardware-floor.sh <image> <memory MiB> [cpus]
# Tuning, all optional: FLOOR_TURNS (5), FLOOR_TURN_SECONDS (most a turn may take, 15),
# FLOOR_START_SECONDS (most the start may take, 60), FLOOR_COMMAND (one more shell command per turn; with
# "head -c 600m /dev/zero | tail > /dev/null" the check must fail, which proves that it sees a kill).
# Needs Linux with cgroup v2, Docker, curl and python3.
set -euo pipefail

usage="usage: check-hardware-floor.sh <image> <memory MiB> [cpus]"
image="${1:?${usage}}"
memory="${2:?${usage}}"
cpus="${3:-1}"
turns="${FLOOR_TURNS:-5}"
turn_seconds="${FLOOR_TURN_SECONDS:-15}"
start_seconds="${FLOOR_START_SECONDS:-60}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d)"
name="qlawkus-floor-${RANDOM}-$$"
task="qlawkus-task-floor"
proof="floor-shell-ran"
# thrillhousebot:allow-secret the first-run password of a throwaway container, never a real credential
password="hardware-floor-pass-1"
model_pid=""

cleanup() {
  local status=$?
  trap - EXIT
  [ -z "${model_pid}" ] || kill "${model_pid}" 2> /dev/null || true
  docker rm -f -v "${name}" > /dev/null 2>&1 || true
  rm -rf "${work}"
  exit "${status}"
}
trap cleanup EXIT

snapshot() { docker logs "${name}" > "${work}/app.log" 2>&1 || true; }
state() { docker inspect -f "{{.State.$1}}" "${name}" 2> /dev/null || true; }
cgroup() { docker exec "${name}" cat "/sys/fs/cgroup/$1" 2> /dev/null || true; }
now_ms() { echo $(($(date +%s%N) / 1000000)); }

out_of_memory() {
  [ "$(state OOMKilled)" = true ] && return 0
  local kills
  kills="$(cgroup memory.events | awk '$1 == "oom_kill" { print $2 }')"
  [ "${kills:-0}" -gt 0 ]
}

fail() {
  snapshot
  if out_of_memory; then
    echo "FAIL: a process was killed for memory at ${memory} MiB (while: $1)" >&2
  else
    echo "FAIL: $1" >&2
  fi
  echo "container running=$(state Running) exit=$(state ExitCode); last log lines:" >&2
  tail -n 40 "${work}/app.log" | sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g' >&2
  exit 1
}

free_ports() {
  python3 - <<'PY'
import socket
held = [socket.socket() for _ in range(2)]
for s in held:
    s.bind(("127.0.0.1", 0))
print(*(s.getsockname()[1] for s in held))
PY
}

python3 "${here}/perf/scripted-model.py" --port-file "${work}/model-port" --command "touch ${proof}${FLOOR_COMMAND:+; ${FLOOR_COMMAND}}" \
  > "${work}/model.log" 2>&1 &
model_pid=$!
for _ in $(seq 1 50); do
  [ -s "${work}/model-port" ] && break
  sleep 0.1
done
[ -s "${work}/model-port" ] || { echo "FAIL: the scripted model did not start" >&2; cat "${work}/model.log" >&2; exit 1; }
model_url="http://127.0.0.1:$(cat "${work}/model-port")/v1"
read -r port management_port <<< "$(free_ports)"
base="http://127.0.0.1:${port}"

docker create --name "${name}" --network=host \
  --memory="${memory}m" --memory-swap="${memory}m" --cpus="${cpus}" \
  -e "QUARKUS_HTTP_PORT=${port}" \
  -e "QUARKUS_MANAGEMENT_PORT=${management_port}" \
  -e LLM_KIND=openai \
  -e LLM_API_KEY=scripted \
  -e "LLM_BASE_URL=${model_url}" \
  -e "LLM_EMBEDDING_BASE_URL=${model_url}" \
  -e QLAWKUS_STARTUP_THOUGHT_ENABLED=false \
  "${image}" > /dev/null

python3 - "${task}" <<'PY' | docker cp - "${name}:/home/default/"
import io, json, sys, tarfile
task = sys.argv[1]
record = json.dumps({
    "id": task, "memoryId": "telegram:1", "destination": {"providerId": "telegram", "chatId": "1"},
    "task": "[tool-chain] check the workspace", "cron": "0/10 * * * * ?", "oneShot": False,
    "createdAt": "2026-01-01T00:00:00Z", "status": "ACTIVE", "crewTemplate": None, "crewValues": {}}).encode()
with tarfile.open(fileobj=sys.stdout.buffer, mode="w|") as out:
    def add(path, kind, mode, data=b""):
        entry = tarfile.TarInfo(path)
        entry.type, entry.mode, entry.uid, entry.gid, entry.size = kind, mode, 185, 0, len(data)
        out.addfile(entry, io.BytesIO(data))
    for directory in (".qlawkus", ".qlawkus/state", ".qlawkus/state/scheduled-tasks"):
        add(directory, tarfile.DIRTYPE, 0o700)
    add(f".qlawkus/state/scheduled-tasks/{task}.json", tarfile.REGTYPE, 0o600, record)
PY

# File pages stay charged to whoever read them first. Left cached by the image build or by another
# container, the binary would cost this one nothing, which a small machine does not offer.
docker run --rm --network=none --entrypoint sh "${image}" -c \
  'find / -xdev -type f -size +1M -readable -exec sh -c "for f; do dd if=\$f iflag=nocache count=0; done" sh {} +' \
  > /dev/null 2>&1 || true

started="$(now_ms)"
docker start "${name}" > /dev/null
until curl -fs -o /dev/null -m 5 "${base}/q/health/live"; do
  [ "$(state Running)" = true ] || fail "the container stopped while starting"
  [ $(($(now_ms) - started)) -lt $((start_seconds * 1000)) ] || fail "no answer ${start_seconds} s after the start"
  sleep 0.1
done
start_ms=$(($(now_ms) - started))
[ "$(cgroup memory.max)" = "$((memory * 1024 * 1024))" ] || fail "the memory limit is not in force on this host"
[ "$(cgroup memory.swap.max)" = 0 ] || fail "swap is not off for the container"

snapshot
token="$(grep -o -m1 'setup token [A-Za-z0-9_-]\+' "${work}/app.log" | awk '{ print $3 }' || true)"
[ -n "${token}" ] || fail "no setup token in the log"
status="$(curl -s -o /dev/null -w '%{http_code}' -m 60 -X POST "${base}/console/first-run" \
  -d "token=${token}" --data-urlencode "password=${password}" --data-urlencode "confirm=${password}" || true)"
[ "${status}" = 200 ] || fail "setting the password answered ${status}"

slowest=0
for turn in $(seq 1 "${turns}"); do
  from="$(now_ms)"
  reply="$(curl -sS --fail-with-body -m "${turn_seconds}" -u "qlawkus:${password}" "${base}/api/chat/sync" \
    -H 'Content-Type: application/json' -d "{\"message\":\"[tool-chain] turn ${turn}\"}" 2>&1)" \
    || fail "turn ${turn} did not finish in ${turn_seconds} s: ${reply}"
  took=$(($(now_ms) - from))
  [[ "${reply}" == *"Scripted reply."* ]] || fail "turn ${turn} answered: ${reply}"
  [ "${took}" -le "${slowest}" ] || slowest="${took}"
done
docker exec "${name}" test -f "/home/default/workspace/${proof}" || fail "the shell command of the turn did not run"

for _ in $(seq 1 60); do
  snapshot
  grep -q "Job ${task} finished .*outcome=queued" "${work}/app.log" && break
  [ "$(state Running)" = true ] || break
  sleep 1
done
grep -q "Job ${task} finished .*outcome=queued" "${work}/app.log" || fail "the scheduled task did not run"

if out_of_memory; then
  fail "the run finished"
fi
peak_rss="$(docker exec "${name}" awk '/^VmHWM:/ { print int($2 / 1024) }' /proc/1/status)"
peak_cgroup="$(cgroup memory.peak)"
echo "${image} on $(uname -m), ${memory} MiB with no swap, ${cpus} CPU: start ${start_ms} ms," \
  "slowest of ${turns} turns ${slowest} ms, peak RSS ${peak_rss} MiB," \
  "peak of the container with page cache ${peak_cgroup:+$((peak_cgroup / 1024 / 1024)) MiB}"
