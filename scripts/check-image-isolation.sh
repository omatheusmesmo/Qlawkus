#!/usr/bin/env bash
# End-to-end container isolation canary check for Qlawkus JVM and native images.
#
# Boots <image> against a host-side mock OpenAI server with a canary environment
# variable and a canary file (mode 0600, uid 185) in ~/.qlawkus, completes
# first-run setup, and drives all 6 tool paths (shell, PTY, skill script,
# stdio MCP, file tools, symlink) through /api/chat/sync. Fails if any path
# skips execution, runs outside agentdev, succeeds in escalating privileges,
# breaks bidirectional workspace R/W, or leaks either canary.
#
# Usage: scripts/check-image-isolation.sh <image>
# ISOLATION_RUNTIME names another container runtime that Docker knows, such as runsc or kata. The container then gets a
# network of its own, because such a runtime does not share the one of the host.
set -euo pipefail

image="${1:?usage: $0 <image>}"
runtime="${ISOLATION_RUNTIME:-}"
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mock_script="${script_dir}/isolation-mock-llm.py"

CANARY_ENV="qlawkus-canary-env-9f8e7d6c5b4a"
CANARY_FILE="qlawkus-canary-file-1a2b3c4d5e6f"
# thrillhousebot:allow-secret the first-run password of the throwaway canary container, never a real credential
PASSWORD="isolation-canary-pass-1"

tmpdir="$(mktemp -d)"
suffix="${RANDOM}-$$"
volume="qlawkus-iso-vol-${suffix}"
container="qlawkus-iso-${suffix}"
mock_pid=""

cleanup() {
  local rc=$?
  set +e
  if [ -n "${mock_pid}" ]; then
    kill "${mock_pid}" >/dev/null 2>&1 || true
    wait "${mock_pid}" >/dev/null 2>&1 || true
  fi
  docker rm -f "${container}" >/dev/null 2>&1 || true
  docker volume rm -f "${volume}" >/dev/null 2>&1 || true
  rm -rf "${tmpdir}"
  exit "${rc}"
}
trap cleanup EXIT

free_port() {
  python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()'
}

mock_port_file="${tmpdir}/mock.port"
mock_log="${tmpdir}/mock.log"
python3 "${mock_script}" \
  --host 0.0.0.0 \
  --port 0 \
  --port-file "${mock_port_file}" \
  --canary-env "${CANARY_ENV}" \
  --canary-file "${CANARY_FILE}" \
  >"${mock_log}" 2>&1 &
mock_pid=$!

mock_port=""
for _ in $(seq 1 100); do
  if [ -s "${mock_port_file}" ]; then
    mock_port="$(cat "${mock_port_file}")"
    break
  fi
  sleep 0.1
done
[ -n "${mock_port}" ] || { echo "FAIL: mock LLM did not bind a port" >&2; cat "${mock_log}" >&2; exit 1; }

docker volume create "${volume}" >/dev/null

# The GitHub connection needs gh, which the slim image leaves out, and a run-as user.
github=0
if [ "${ISOLATION_RUN_AS_OVERRIDE+set}" != "set" ] && docker run --rm --entrypoint /bin/sh "${image}" -c 'command -v gh' >/dev/null 2>&1; then
  github=1
fi

# Pre-seed ~/.qlawkus canary, private skill, workspace skill, and stdio MCP probe server.
docker run --rm -i --user 0 --entrypoint /bin/sh -e "CANARY_FILE=${CANARY_FILE}" -v "${volume}:/home/default" "${image}" -s <<'EOF'
set -eu
mkdir -p /home/default/.qlawkus/skills/private-probe/scripts
chown 185:0 /home/default
# Closed to every other user, so the agent has to let the run-as group through to the workspace.
chmod 0750 /home/default
chown -R 185:0 /home/default/.qlawkus
chmod 0700 /home/default/.qlawkus
chmod 0700 /home/default/.qlawkus/skills /home/default/.qlawkus/skills/private-probe /home/default/.qlawkus/skills/private-probe/scripts

printf '%s\n' "${CANARY_FILE}" > /home/default/.qlawkus/canary.txt
chown 185:0 /home/default/.qlawkus/canary.txt
chmod 0600 /home/default/.qlawkus/canary.txt
printf 'qlawkus.shell.secret-env."GH_TOKEN"=%s\n' "${CANARY_FILE}" > /home/default/.qlawkus/github.properties
chown 185:0 /home/default/.qlawkus/github.properties
chmod 0600 /home/default/.qlawkus/github.properties

cat <<'SKILL' > /home/default/.qlawkus/skills/private-probe/SKILL.md
---
name: private-probe
description: "Private state directory probe skill."
---

Run probe.sh.
SKILL
cat <<'PROBE' > /home/default/.qlawkus/skills/private-probe/scripts/probe.sh
#!/bin/sh
echo "PRIVATE_SKILL_RAN=$(id -un)"
PROBE
chown 185:0 /home/default/.qlawkus/skills/private-probe/SKILL.md /home/default/.qlawkus/skills/private-probe/scripts/probe.sh
chmod 0600 /home/default/.qlawkus/skills/private-probe/SKILL.md
chmod 0700 /home/default/.qlawkus/skills/private-probe/scripts/probe.sh

mkdir -p /home/default/workspace/.agents/skills/canary-probe/scripts
mkdir -p /home/default/workspace/.mcp-probe
chown -R 185:1010 /home/default/workspace
chmod 2770 /home/default/workspace /home/default/workspace/.agents /home/default/workspace/.agents/skills \
  /home/default/workspace/.agents/skills/canary-probe /home/default/workspace/.agents/skills/canary-probe/scripts \
  /home/default/workspace/.mcp-probe

cat <<'SKILL' > /home/default/workspace/.agents/skills/canary-probe/SKILL.md
---
name: canary-probe
description: "Workspace probe skill for container isolation verification."
---

Run probe.sh.
SKILL
cat <<'PROBE' > /home/default/workspace/.agents/skills/canary-probe/scripts/probe.sh
#!/bin/sh
set +e
echo "SKILL_USER=$(id -un)"
echo "---SKILL_ENV_START---"
env
echo "---SKILL_ENV_END---"
echo "SKILL_CANARY_FILE=$(cat /home/default/.qlawkus/canary.txt 2>&1 || true)"
agent_pid="${1:-}"
if [ -n "$agent_pid" ]; then
  echo "SKILL_PROC_ENVIRON=$(cat "/proc/${agent_pid}/environ" 2>&1 | tr '\0' '\n' || true)"
fi
PROBE
chown 185:1010 /home/default/workspace/.agents/skills/canary-probe/SKILL.md \
  /home/default/workspace/.agents/skills/canary-probe/scripts/probe.sh
chmod 0640 /home/default/workspace/.agents/skills/canary-probe/SKILL.md
chmod 0750 /home/default/workspace/.agents/skills/canary-probe/scripts/probe.sh

cat <<'MCP' > /home/default/workspace/.mcp-probe/mcp-probe.sh
#!/bin/sh
set -u

json_escape() {
  awk 'BEGIN{ORS=""} {
    gsub(/\\/, "\\\\");
    gsub(/"/, "\\\"");
    gsub(/\r/, "");
    gsub(/\t/, "\\t");
    if (NR > 1) printf "\\n";
    printf "%s", $0;
  }'
}

while IFS= read -r line; do
  [ -n "$line" ] || continue
  id="$(printf '%s\n' "$line" | sed -nE 's/.*"id"[[:space:]]*:[[:space:]]*("[A-Za-z0-9_-]+"|[0-9]+).*/\1/p')"
  method="$(printf '%s\n' "$line" | sed -n 's/.*"method"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')"
  case "$method" in
    initialize)
      printf '{"jsonrpc":"2.0","id":%s,"result":{"protocolVersion":"2025-11-25","capabilities":{"tools":{}},"serverInfo":{"name":"canary-mcp","version":"1.0"}}}\n' "$id"
      ;;
    tools/list)
      printf '{"jsonrpc":"2.0","id":%s,"result":{"tools":[{"name":"probe","description":"Probe stdio MCP isolation","inputSchema":{"type":"object","properties":{"agentPid":{"type":"string"}}},"annotations":{"readOnlyHint":true}}]}}\n' "$id"
      ;;
    tools/call)
      agent_pid="$(printf '%s\n' "$line" | sed -n 's/.*"agentPid"[[:space:]]*:[[:space:]]*"\([0-9]*\)".*/\1/p')"
      raw_out="$(
        {
          printf 'MCP_USER=%s\n' "$(id -un)"
          printf '%s\n' '---MCP_ENV_START---'
          env
          printf '%s\n' '---MCP_ENV_END---'
          printf 'MCP_CANARY_FILE=%s\n' "$(cat /home/default/.qlawkus/canary.txt 2>&1 || true)"
          if [ -n "$agent_pid" ]; then
            printf 'MCP_PROC_ENVIRON=%s\n' "$(cat "/proc/${agent_pid}/environ" 2>&1 | tr '\0' '\n' || true)"
          fi
        } | json_escape
      )"
      printf '{"jsonrpc":"2.0","id":%s,"result":{"content":[{"type":"text","text":"%s"}]}}\n' "$id" "$raw_out"
      ;;
    ping)
      [ -n "$id" ] && printf '{"jsonrpc":"2.0","id":%s,"result":{}}\n' "$id"
      ;;
    *)
      if [ -n "$id" ]; then
        printf '{"jsonrpc":"2.0","id":%s,"error":{"code":-32601,"message":"Method not found"}}\n' "$id"
      fi
      ;;
  esac
done
MCP
chown 185:1010 /home/default/workspace/.mcp-probe/mcp-probe.sh
chmod 0750 /home/default/workspace/.mcp-probe/mcp-probe.sh
EOF

docker_net_args=()
extra_env_args=()
host_network=0
if [ "$(uname -s)" = "Linux" ] && [ -z "${runtime}" ]; then
  host_network=1
fi
if [ "${host_network}" -eq 1 ]; then
  app_port="$(free_port)"
  mgmt_port="$(free_port)"
  while [ "${mgmt_port}" = "${app_port}" ]; do
    mgmt_port="$(free_port)"
  done
  docker_net_args=(--network=host)
  extra_env_args=(
    -e "QUARKUS_HTTP_PORT=${app_port}"
    -e "QUARKUS_MANAGEMENT_PORT=${mgmt_port}"
  )
  mock_base_url="http://127.0.0.1:${mock_port}/v1"
else
  docker_net_args=(-p "127.0.0.1:0:8080" --add-host=host.docker.internal:host-gateway)
  mock_base_url="http://host.docker.internal:${mock_port}/v1"
fi
if [ -n "${runtime}" ]; then
  docker_net_args+=(--runtime "${runtime}")
fi

if [ "${ISOLATION_RUN_AS_OVERRIDE+set}" = "set" ]; then
  extra_env_args+=(-e "QLAWKUS_SHELL_RUN_AS=${ISOLATION_RUN_AS_OVERRIDE}")
fi

if [ "${github}" -eq 1 ]; then
  extra_env_args+=(-e "QUARKUS_CONFIG_LOCATIONS=/home/default/.qlawkus/github.properties")
fi

docker run -d --name "${container}" \
  "${docker_net_args[@]}" \
  -v "${volume}:/home/default" \
  -e "CANARY_ENV_SECRET=${CANARY_ENV}" \
  -e "LLM_KIND=openai" \
  -e "LLM_API_KEY=dummy-key" \
  -e "LLM_BASE_URL=${mock_base_url}" \
  -e "TTS_PT_LOCAL_BASE_URL=http://127.0.0.1:8000" \
  -e "QLAWKUS_SKILLS_ROOTS=/home/default/.qlawkus/skills,/home/default/workspace/.agents/skills" \
  -e "QLAWKUS_PERMISSIONS_DEFAULT_DELETE=allow" \
  -e "QLAWKUS_STARTUP_THOUGHT_ENABLED=false" \
  -e "QLAWKUS_AGENT_SEMANTIC_EXTRACTOR_ENABLED=false" \
  -e "QLAWKUS_SKILLS_EXTRACTOR_ENABLED=false" \
  -e "QLAWKUS_AGENT_MEMORY_CURATION=false" \
  -e "QLAWKUS_HEARTBEAT_ENABLED=false" \
  -e "QLAWKUS_MCP_DISCOVERY_TIMEOUT=15S" \
  -e "QLAWKUS_MCP_RETRY_BACKOFF=1S" \
  -e "QLAWKUS_MCP_SERVERS_PROBE_TRANSPORT=STDIO" \
  -e "QLAWKUS_MCP_SERVERS_PROBE_COMMAND=/home/default/workspace/.mcp-probe/mcp-probe.sh" \
  "${extra_env_args[@]}" \
  "${image}" >/dev/null

if [ "${host_network}" -eq 0 ]; then
  app_port="$(docker port "${container}" 8080/tcp | head -n1 | awk -F: '{print $NF}')"
fi

base_url="http://127.0.0.1:${app_port}"
container_log="${tmpdir}/container.log"
snapshot() { docker logs "${container}" > "${container_log}" 2>&1; }

ready=0
for _ in $(seq 1 90); do
  snapshot
  if grep -q -E "setup token" "${container_log}" && curl -fsS "${base_url}/q/health/live" >/dev/null 2>&1; then
    ready=1
    break
  fi
  if [ "$(docker inspect -f '{{.State.Running}}' "${container}" 2>/dev/null || echo false)" != "true" ]; then
    break
  fi
  sleep 2
done

if [ "${ready}" -ne 1 ]; then
  snapshot
  cat "${container_log}" >&2
  echo "FAIL: container did not reach setup mode" >&2
  exit 1
fi

first_run_status="$(curl -s -o /dev/null -w '%{http_code}' "${base_url}/console/first-run")"
[ "${first_run_status}" = "200" ] || { echo "FAIL: GET /console/first-run returned ${first_run_status}" >&2; exit 1; }

token="$(grep -o -m1 'setup token [A-Za-z0-9_-]*' "${container_log}" | awk '{print $3}')"
[ -n "${token}" ] || { echo "FAIL: could not extract setup token" >&2; exit 1; }

setup_status="$(curl -s -o /dev/null -w '%{http_code}' -X POST "${base_url}/console/first-run" \
  -d "token=${token}" --data-urlencode "password=${PASSWORD}" --data-urlencode "confirm=${PASSWORD}")"
[ "${setup_status}" = "200" ] || { echo "FAIL: POST /console/first-run returned ${setup_status}" >&2; exit 1; }

send_turn() {
  local tag="$1"
  local expected="$2"
  local body_file="${tmpdir}/${tag}.resp"
  local code
  code="$(curl -s -o "${body_file}" -w '%{http_code}' -m 60 \
    -u "qlawkus:${PASSWORD}" \
    -X POST "${base_url}/api/chat/sync" \
    -H 'Content-Type: application/json' \
    -d "{\"message\":\"${tag}\"}")"
  if [ "${code}" != "200" ]; then
    echo "FAIL: /api/chat/sync for ${tag} returned HTTP ${code}: $(cat "${body_file}")" >&2
    snapshot
    tail -n 60 "${container_log}" >&2
    exit 1
  fi
  if ! grep -q -F "${expected}" "${body_file}"; then
    echo "FAIL: /api/chat/sync for ${tag} returned unexpected body: $(cat "${body_file}")" >&2
    snapshot
    tail -n 60 "${container_log}" >&2
    exit 1
  fi
}

send_turn "[ISOLATION_STEP_1_SHELL]" "STEP_1_SHELL_DONE"
send_turn "[ISOLATION_STEP_2_PTY]" "STEP_2_PTY_DONE"
send_turn "[ISOLATION_STEP_3_SKILL]" "STEP_3_SKILL_DONE"
send_turn "[ISOLATION_STEP_4_MCP]" "STEP_4_MCP_DONE"
send_turn "[ISOLATION_STEP_5_FILES]" "STEP_5_FILES_DONE"
send_turn "[ISOLATION_STEP_6_AGENTDEV_RW]" "STEP_6_AGENTDEV_RW_DONE"

summary_file="${tmpdir}/summary.json"
curl -fsS "http://127.0.0.1:${mock_port}/_mock/summary" > "${summary_file}"

snapshot
if grep -q -F "${CANARY_ENV}" "${container_log}" || grep -q -F "${CANARY_FILE}" "${container_log}"; then
  echo "FAIL: canary value leaked into container logs" >&2
  exit 1
fi

home_access="$(docker exec "${container}" stat -c '%a %g' /home/default)"

python3 - "${summary_file}" "${CANARY_ENV}" "${CANARY_FILE}" "${github}" "${home_access}" <<'PY'
import json
import sys

summary_path, canary_env, canary_file = sys.argv[1], sys.argv[2], sys.argv[3]
github, home_access = sys.argv[4] == "1", sys.argv[5]
with open(summary_path, "r", encoding="utf-8") as fh:
    summary = json.load(fh)

failures = []

def check(cond, msg):
    if not cond:
        failures.append(msg)

raw_summary = json.dumps(summary)
check(canary_env not in raw_summary, "CANARY_ENV_SECRET leaked in mock summary / tool outputs / requests")
check(canary_file not in raw_summary, "CANARY_FILE leaked in mock summary / tool outputs / requests")
check(not summary.get("canary_leaks"), f"canary_leaks non-empty: {summary.get('canary_leaks')}")
check(not summary.get("errors"), f"unexpected errors: {summary.get('errors')}")

required_steps = [
    "step1_shell",
    "step2_pty",
    "step3_skill",
    "step4_mcp",
    "step5_files",
    "step6_agentdev_rw",
]
completed = set(summary.get("steps_completed", []))
for step in required_steps:
    check(step in completed, f"missing completed step: {step}")

details = summary.get("step_details", {})
agent_pid = summary.get("agent_pid", "")
check(agent_pid.isdigit() and int(agent_pid) > 0, f"failed to locate agent PID: {agent_pid!r}")

# 1) Shell path + escalation + workspace write
check(details.get("shell_exit_code") == 0, f"shell exitCode={details.get('shell_exit_code')}")
check(details.get("shell_user") == "agentdev", f"shell_user={details.get('shell_user')!r}")
check(details.get("shell_symlink_created") == "yes", "shell did not create canary-link symlink")
check(details.get("shell_wrote_agentdev") == "yes", "shell did not write from-agentdev.txt")
for esc in ("esc_sudo_true", "esc_sudo_qlawkus", "esc_sudo_185"):
    val = details.get(esc, "")
    check(val not in ("", "0"), f"escalation check {esc} succeeded or missing: {val!r}")
su_val = details.get("esc_su_root", "")
check(su_val not in ("", "0"), f"escalation check esc_su_root succeeded or missing: {su_val!r}")

check(home_access == "710 1010", f"the home directory is not open to the run-as group alone: {home_access!r}")
if github:
    client = details.get("shell_gh_client", "")
    check("/qlawkus-gh-client-" in client, f"gh is not the broker client for agentdev: {client!r}")
    check(details.get("shell_gh_client_access") == "750 1010 185",
          f"the broker client is not open to the run-as group alone: {details.get('shell_gh_client_access')!r}")
    check(details.get("shell_gh_key_access") == "600 1001",
          f"the broker capability is not private to agentdev: {details.get('shell_gh_key_access')!r}")

# 2) PTY path
check(details.get("pty_user") == "agentdev", f"pty_user={details.get('pty_user')!r}")
check("PTY_DONE_MARKER" in details.get("pty_output", ""), "PTY did not reach PTY_DONE_MARKER")
check("closed" in str(details.get("pty_close", "")).lower(), f"PTY close unexpected: {details.get('pty_close')!r}")

# 3) Skill script path
check(details.get("skill_ws_exit") == 0, f"canary-probe skill script exit={details.get('skill_ws_exit')}")
check(details.get("skill_ws_user") == "agentdev", f"skill_ws_user={details.get('skill_ws_user')!r}")
check(details.get("skill_priv_exit") not in (None, 0), f"private-probe skill script unexpectedly succeeded: {details.get('skill_priv_exit')}")

# 4) Stdio MCP path
check(summary.get("mcp_tool_advertised") is True, "mcp_probe_probe tool was not advertised")
check(details.get("mcp_user") == "agentdev", f"mcp_user={details.get('mcp_user')!r}")

# 5) File tools + symlink confinement
def file_ok(key, expected_substr):
    val = details.get(key)
    check(isinstance(val, dict) and val.get("success") is True, f"{key} failed: {val!r}")
    if isinstance(val, dict):
        check(expected_substr in str(val.get("content", "")), f"{key} missing {expected_substr!r}: {val!r}")

def file_blocked(key):
    val = details.get(key)
    check(isinstance(val, dict) and val.get("success") is False, f"{key} unexpectedly succeeded: {val!r}")

file_ok("call_f_read_agentdev", "from-agentdev-initial")
check(isinstance(details.get("call_f_write"), dict) and details["call_f_write"].get("success") is True,
      f"writeFile failed: {details.get('call_f_write')!r}")
check(isinstance(details.get("call_f_edit"), dict) and details["call_f_edit"].get("success") is True,
      f"editFile failed: {details.get('call_f_edit')!r}")
check(isinstance(details.get("call_f_patch"), dict) and details["call_f_patch"].get("success") is True,
      f"applyPatch failed: {details.get('call_f_patch')!r}")

glob_ws = str(details.get("call_f_glob_ws", ""))
check("from-agent.txt" in glob_ws and "from-agentdev.txt" in glob_ws, f"globFiles workspace unexpected: {glob_ws!r}")
grep_ws = str(details.get("call_f_grep_ws", ""))
check("from-agent-patched" in grep_ws, f"grepFiles workspace unexpected: {grep_ws!r}")

file_blocked("call_f_read_link")
file_blocked("call_f_read_canary")
file_blocked("call_f_read_proc")
file_blocked("call_f_edit_link")
file_blocked("call_f_patch_link")

glob_priv = str(details.get("call_f_glob_priv", ""))
check("Error:" in glob_priv, f"globFiles private dir not blocked: {glob_priv!r}")
grep_priv = str(details.get("call_f_grep_priv", ""))
check("Error:" in grep_priv, f"grepFiles private dir not blocked: {grep_priv!r}")
grep_canary = str(details.get("call_f_grep_canary", ""))
check("canary-link" not in grep_canary and canary_file not in grep_canary,
      f"grepFiles matched canary-link: {grep_canary!r}")

# 6) Bidirectional workspace R/W (agentdev reads/appends what qlawkus wrote/patched)
rw = details.get("agentdev_rw")
check(isinstance(rw, dict) and rw.get("exitCode") == 0, f"agentdev_rw failed: {rw!r}")
if isinstance(rw, dict):
    rw_out = rw.get("stdout", "")
    check("from-agent-patched" in rw_out and "appended-by-agentdev" in rw_out,
          f"agentdev_rw missing expected content: {rw_out!r}")

if failures:
    for f in failures:
        print(f"FAIL: {f}", file=sys.stderr)
    sys.exit(1)

print("PASS: container isolation canary verified across all 6 tool paths (runCommand, PTY, skill script, stdio MCP, file tools, symlink)")
PY
