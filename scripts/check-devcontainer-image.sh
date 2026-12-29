#!/usr/bin/env bash
set -euo pipefail

# Verifies that a Qlawkus image built on the devcontainer base exposes all required
# tools to agentdev through sudo, denies sudo to agentdev, isolates /home/default/.qlawkus,
# persists mise-installed tools across container recreates via the /home/agentdev volume,
# and keeps booting against an existing legacy /home/default volume.
#
# With --slim it expects the slim base instead: the developer toolchain is absent, and one the owner adds
# with mise runs and survives a new container.
#
# Usage: scripts/check-devcontainer-image.sh <image> [--slim]

image="${1:?usage: $0 <image> [--slim]}"
variant="${2:-}"
case "${variant}" in
  ''|--slim) ;;
  *) echo "usage: $0 <image> [--slim]" >&2; exit 2 ;;
esac

suffix="$$-$(date +%s)"
agentdev_vol="qlawkus-check-agentdev-${suffix}"
legacy_vol="qlawkus-check-legacy-${suffix}"
probe_container="qlawkus-check-probe-${suffix}"
boot_container="qlawkus-check-boot-${suffix}"

cleanup() {
  docker rm -f "${probe_container}" "${boot_container}" >/dev/null 2>&1 || true
  docker volume rm -f "${agentdev_vol}" "${legacy_vol}" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker volume create "${agentdev_vol}" >/dev/null
docker volume create "${legacy_vol}" >/dev/null

base_path="$(docker run --rm --entrypoint sh "${image}" -c 'printf %s "$PATH"')"
run_as_path="/home/agentdev/.local/share/mise/shims:/home/agentdev/.local/bin:/home/agentdev/.npm-global/bin:${base_path}"

docker run -d --name "${probe_container}" --entrypoint sh --user 185 \
  -v "${agentdev_vol}:/home/agentdev" "${image}" -c 'sleep 600' >/dev/null

run_as_agentdev() {
  local cmd="$1"
  docker exec --user 185 "${probe_container}" sh -c \
    'sudo -n -u agentdev /usr/bin/env -i HOME=/home/agentdev USER=agentdev SHELL=/bin/sh TMPDIR=/tmp PATH="$1" /bin/sh -c "$2"' \
    _ "${run_as_path}" "${cmd}"
}

add_with_mise() {
  local attempt
  for attempt in 1 2 3; do
    run_as_agentdev "mise use -g $1" && return 0
    echo "mise could not add $1 (attempt ${attempt} of 3)" >&2
    [ "${attempt}" -eq 3 ] || sleep 15
  done
  return 1
}

echo "==> Checking run-as identity and privileges on ${image}"
actual_user="$(run_as_agentdev 'id -un')"
[ "${actual_user}" = "agentdev" ] || { echo "FAIL: expected agentdev, got ${actual_user}" >&2; exit 1; }
echo "ok   run-as user: ${actual_user}"

if run_as_agentdev 'sudo -n true' >/dev/null 2>&1; then
  echo "FAIL: agentdev must not have sudo privileges" >&2
  exit 1
fi
echo "ok   agentdev has no sudo"

echo "==> Checking required tools as agentdev"
checks=("git --version" "curl --version" "jq --version" "rg --version" "mise --version")
[ -n "${variant}" ] || checks+=(
  "gh --version"
  "gcc --version"
  "g++ --version"
  "make --version"
  "python3 --version"
  "python3 -m venv /tmp/venv-check && /tmp/venv-check/bin/python --version && rm -rf /tmp/venv-check"
  "pip --version"
  "node --version"
  "npm --version"
  "pnpm --version"
  "yarn --version"
  "java -version 2>&1 | grep -E 'version \"25\\.'"
  "mvn --version"
)
for check in "${checks[@]}"; do
  out="$(run_as_agentdev "${check}" 2>&1)" || { echo "FAIL: ${check} -> ${out}" >&2; exit 1; }
  echo "ok   ${check%% *}: $(printf '%s\n' "${out}" | head -n 1)"
done

if [ -n "${variant}" ]; then
  for tool in java mvn node npm python3 gcc make gh; do
    if run_as_agentdev "command -v ${tool}" >/dev/null 2>&1; then
      echo "FAIL: the slim image ships ${tool}" >&2
      exit 1
    fi
  done
  echo "ok   no developer toolchain in the image"
  echo "==> Adding toolchains with mise"
  add_with_mise 'node@lts python@3.13 java@temurin-25 maven@3.9'
else
  npm_prefix="$(run_as_agentdev 'npm config get prefix')"
  case "${npm_prefix}" in
    /home/agentdev/*) echo "ok   npm prefix: ${npm_prefix}" ;;
    *) echo "FAIL: expected npm prefix under /home/agentdev, got ${npm_prefix}" >&2; exit 1 ;;
  esac
  leftovers="$(docker run --rm --entrypoint sh --user 0 "${image}" -c \
    'find / -xdev \( -name _cacache -o -name node-compile-cache -o -name "node-v*.tar.*" \) -prune -print 2>/dev/null')"
  [ -z "${leftovers}" ] || { echo "FAIL: the image ships download caches: ${leftovers}" >&2; exit 1; }
  echo "ok   no download caches in the image"
fi

echo "==> Checking mise persistence across container recreate"
add_with_mise shfmt@3.10.0
docker rm -f "${probe_container}" >/dev/null

shfmt_version="$(docker run --rm --entrypoint sh --user 185 -v "${agentdev_vol}:/home/agentdev" "${image}" -c \
  'test -x /home/agentdev/.local/share/mise/shims/shfmt && sudo -n -u agentdev /usr/bin/env -i HOME=/home/agentdev USER=agentdev SHELL=/bin/sh TMPDIR=/tmp PATH="$1" shfmt --version' \
  _ "${run_as_path}")"
[ -n "${shfmt_version}" ] || { echo "FAIL: mise tool shfmt did not survive container recreate" >&2; exit 1; }
echo "ok   mise tool persisted across container recreate: shfmt ${shfmt_version}"

if [ -n "${variant}" ]; then
  docker run -d --name "${probe_container}" --entrypoint sh --user 185 \
    -v "${agentdev_vol}:/home/agentdev" "${image}" -c 'sleep 600' >/dev/null
  for check in "node --version" "npm --version" "python3 --version" "java -version" "mvn --version"; do
    out="$(run_as_agentdev "${check}" 2>&1)" \
      || { echo "FAIL: ${check} after a container recreate -> ${out}" >&2; exit 1; }
    echo "ok   added ${check%% *}: $(printf '%s\n' "${out}" | head -n 1)"
  done
  docker rm -f "${probe_container}" >/dev/null
fi

echo "==> Checking legacy /home/default volume compatibility and isolation"
docker run --rm --entrypoint sh --user 0 -v "${legacy_vol}:/home/default" "${image}" -c \
  'mkdir -p /home/default/.qlawkus/state /home/default/workspace && printf legacy-state > /home/default/.qlawkus/state/legacy.txt && printf legacy-work > /home/default/workspace/legacy.txt && chown -R 185:0 /home/default/.qlawkus && chmod 0755 /home/default/.qlawkus /home/default/.qlawkus/state && chown 185:1010 /home/default/workspace && chmod 2770 /home/default/workspace'

docker run -d --name "${boot_container}" -v "${legacy_vol}:/home/default" -v "${agentdev_vol}:/home/agentdev" "${image}" >/dev/null

ready=0
for _ in $(seq 1 90); do
  if docker exec "${boot_container}" curl -fsS http://localhost:8080/q/health/live >/dev/null 2>&1; then
    ready=1
    break
  fi
  sleep 2
done
if [ "${ready}" -ne 1 ]; then
  docker logs "${boot_container}" >&2 || true
  echo "FAIL: container did not become live with legacy /home/default volume" >&2
  exit 1
fi
echo "ok   container booted with legacy /home/default volume"

docker exec --user 185 "${boot_container}" sh -c \
  'test "$(cat /home/default/.qlawkus/state/legacy.txt)" = legacy-state && test "$(cat /home/default/workspace/legacy.txt)" = legacy-work' \
  || { echo "FAIL: legacy data in /home/default was lost or unreadable" >&2; exit 1; }
echo "ok   legacy /home/default data preserved"

if docker exec --user 185 "${boot_container}" sudo -n -u agentdev /usr/bin/env -i /bin/cat /home/default/.qlawkus/state/legacy.txt >/dev/null 2>&1; then
  echo "FAIL: agentdev can read /home/default/.qlawkus/state/legacy.txt" >&2
  exit 1
fi
echo "ok   agentdev cannot read /home/default/.qlawkus"

docker exec --user 185 "${boot_container}" sh -c \
  'sudo -n -u agentdev /usr/bin/env -i /bin/sh -c "echo from-agentdev > /home/default/workspace/shared.txt" && test "$(cat /home/default/workspace/shared.txt)" = from-agentdev' \
  || { echo "FAIL: uid 185 cannot read shared workspace file written by agentdev" >&2; exit 1; }
echo "ok   shared workspace read/write between uid 185 and agentdev"
