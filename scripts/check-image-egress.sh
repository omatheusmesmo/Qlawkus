#!/usr/bin/env bash
# Proves on a real image that, with NET_ADMIN, commands reach the listed hosts through the proxy of the agent and
# nothing in any other way, that the rule is back after a restart, and that the image without the capability still
# starts and leaves the network open. The container gets a network of its own: on the network of the host the rule
# would cut off a user of that machine.
#
# Usage: scripts/check-image-egress.sh <image>
# EGRESS_MODEL_IMAGE is an image with python3 for the scripted model, needed when <image> has none (the slim one).
# EGRESS_BREAK=no-rule replaces the rule by an empty one, and the check must then fail.
# Needs Linux, Docker, curl and access to github.com and example.com.
set -euo pipefail

image="${1:?usage: $0 <image>}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d)"
name="qlawkus-egress-${RANDOM}-$$"
listed="https://github.com"
unlisted="https://example.com"
# thrillhousebot:allow-secret the first-run password of a throwaway container, never a real credential
password="egress-check-pass-1"
model_image="${EGRESS_MODEL_IMAGE:-${image}}"
model_port=8099

cleanup() {
  local status=$?
  trap - EXIT
  docker rm -f -v "${name}" "${name}-model" > /dev/null 2>&1 || true
  rm -rf "${work}"
  exit "${status}"
}
trap cleanup EXIT

fail() {
  echo "FAIL: $*" >&2
  docker logs "${name}" 2>&1 | tail -n 40 | sed -E 's/(setup token )[A-Za-z0-9_-]+/\1***/g' >&2 || true
  exit 1
}

probe="code() { curl -s -m 20 -o /dev/null -w '%{http_code}/%{http_connect}' \"\$@\"; echo; }"
probe+="; { code ${listed}; code ${unlisted}; code --noproxy '*' ${listed}; } > reach.txt"

# In the network of the agent, because the firewall of a machine may keep a container from reaching it.
start_model() {
  docker run -d --name "${name}-model" --network "container:${name}" --entrypoint python3 \
    -v "${here}/perf/scripted-model.py:/scripted-model.py:ro" "${model_image}" \
    /scripted-model.py --port "${model_port}" --port-file /tmp/model-port --command "${probe}" > /dev/null
  for _ in $(seq 1 100); do
    docker exec "${name}-model" test -s /tmp/model-port 2> /dev/null && return 0
    sleep 0.1
  done
  docker logs "${name}-model" >&2 || true
  fail "the scripted model did not start"
}

create() {
  local model_url="http://127.0.0.1:${model_port}/v1"
  docker rm -f -v "${name}" > /dev/null 2>&1 || true
  docker create --name "${name}" -p 127.0.0.1::8080 "$@" \
    -e LLM_KIND=openai -e LLM_API_KEY=scripted -e "LLM_BASE_URL=${model_url}" -e "LLM_EMBEDDING_BASE_URL=${model_url}" \
    -e QLAWKUS_STARTUP_THOUGHT_ENABLED=false "${image}" > /dev/null
}

wait_live() {
  for _ in $(seq 1 90); do
    base="http://$(docker port "${name}" 8080/tcp | head -n 1)"
    curl -fs -o /dev/null -m 5 "${base}/q/health/live" && return 0
    sleep 1
  done
  fail "the agent did not start"
}

# The agent is live before it knows whether the rule holds, so its line can come later.
wait_logged() {
  for _ in $(seq 1 30); do
    [[ "$(docker logs "${name}" 2>&1)" != *"$1"* ]] || return 0
    sleep 1
  done
  fail "the log does not say: $1"
}

# What the agent does for a command: its own user, through sudo.
as_command() { docker exec -u 185 "${name}" sudo -n -u agentdev /usr/bin/env -i "$@"; }
as_agent() { docker exec -u 185 "${name}" "$@"; }

wait_locked() {
  for _ in $(seq 1 30); do
    as_command curl -s --noproxy '*' -m 2 -o /dev/null https://1.1.1.1 || [ $? -ne 7 ] || return 0
    sleep 1
  done
  fail "a command still connects around the proxy ($1)"
}

no_way_around() {
  wait_locked "$1"
  local target
  for target in https://1.1.1.1 "${listed}" 'http://[2606:4700:4700::1111]/'; do
    if as_command curl -s --noproxy '*' -m 10 -o /dev/null "${target}"; then
      fail "a command reached ${target} around the proxy ($1)"
    fi
  done
  if as_command getent hosts example.com > /dev/null; then
    fail "a command can look up a name, which carries data out ($1)"
  fi
  as_agent curl -s -m 20 -o /dev/null "${listed}" || fail "the agent itself lost the network ($1)"
}

echo "== with NET_ADMIN"
create --cap-add NET_ADMIN
if [ "${EGRESS_BREAK:-}" = no-rule ]; then
  echo 'table inet qlawkus_egress { }' > "${work}/egress.nft"
  docker cp -q "${work}/egress.nft" "${name}:/etc/qlawkus/egress.nft"
fi
docker start "${name}" > /dev/null
wait_live
no_way_around "first start"
if as_agent sudo -n /usr/local/sbin/qlawkus-egress-lock anything 2> /dev/null; then
  fail "sudo runs the script with an argument"
fi

token="$(docker logs "${name}" 2>&1 | grep -o -m1 'setup token [A-Za-z0-9_-]\+' | awk '{ print $3 }' || true)"
[ -n "${token}" ] || fail "no setup token in the log"
status="$(curl -s -o /dev/null -w '%{http_code}' -m 60 -X POST "${base}/console/first-run" \
  -d "token=${token}" --data-urlencode "password=${password}" --data-urlencode "confirm=${password}" || true)"
[ "${status}" = 200 ] || fail "setting the password answered ${status}"
start_model
curl -sS --fail-with-body -m 120 -u "qlawkus:${password}" "${base}/api/chat/sync" \
  -H 'Content-Type: application/json' -d '{"message":"[tool-chain] what can you reach"}' > /dev/null || fail "the turn failed"
reach="$(as_agent cat /home/default/workspace/reach.txt | tr '\n' ' ')"
[[ "${reach}" == "200/200 000/403 000/000 "* ]] \
  || fail "the command of a turn got: ${reach}(expected the listed host, a refusal, and nothing around the proxy)"
wait_logged 'Refused a command the network host=example.com'

echo "== after a restart"
docker rm -f "${name}-model" > /dev/null
docker restart "${name}" > /dev/null
wait_live
no_way_around "restart"

echo "== without NET_ADMIN"
create
docker start "${name}" > /dev/null
wait_live
as_command curl -s -m 20 -o /dev/null "${unlisted}" || fail "commands lost the network of an instance that did not ask for it"
wait_logged 'Commands reach every host'

echo "ok   commands of ${image} reach the listed hosts alone when the container has NET_ADMIN"
