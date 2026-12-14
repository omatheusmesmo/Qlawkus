#!/usr/bin/env bash
# Logic test for scripts/smoke-image.sh against two throwaway images built from alpine: one logs the
# setup token and starts listening two seconds later (the smoke must wait for it), the other logs the
# token and exits (the smoke must fail and show its log with the token masked).
# Needs a Docker daemon and an alpine image. Usage: scripts/test-smoke-image.sh
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
late="qlawkus-smoke-test-late"
dead="qlawkus-smoke-test-dead"
failures=0

cleanup() {
  docker rm -f qlawkus-smoketest-smoke qlawkus-smoketest-uid > /dev/null 2>&1
  docker rmi -f "${late}" "${dead}" > /dev/null 2>&1
  rm -rf "${work}"
}
trap cleanup EXIT

fail() { echo "FAIL: $1"; failures=$((failures + 1)); }
pass() { echo "ok:   $1"; }

if ! docker info > /dev/null 2>&1; then
  echo "skipped: no Docker daemon"
  exit 0
fi

mkdir -p "${work}/late" "${work}/dead"
cat > "${work}/late/run.sh" <<'SCRIPT'
echo "setup token secret-token-1"
sleep 2
while true; do printf 'HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nUP' | nc -l -p 8080; done
SCRIPT
cat > "${work}/dead/run.sh" <<'SCRIPT'
echo "setup token secret-token-1"
echo "startup failed: boom"
exit 1
SCRIPT
for kind in late dead; do
  printf 'FROM alpine:latest\nCOPY run.sh /run.sh\nCMD ["sh", "/run.sh"]\n' > "${work}/${kind}/Dockerfile"
  docker build -q -t "qlawkus-smoke-test-${kind}" "${work}/${kind}" > /dev/null || { echo "cannot build the fake image"; exit 1; }
done

smoke() {
  SMOKE_PORT=18742 SMOKE_NAME_PREFIX=qlawkus-smoketest SMOKE_PAUSE=1 SMOKE_LOG_ATTEMPTS=10 SMOKE_HEALTH_ATTEMPTS=10 \
    RUNNER_TEMP="${work}" "${root}/scripts/smoke-image.sh" --boot-only "$1"
}

if smoke "${late}" > "${work}/late.out" 2>&1; then
  pass "a server that listens after the token line does not fail the smoke"
else
  fail "late server failed: $(cat "${work}/late.out")"
fi

if smoke "${dead}" > "${work}/dead.out" 2>&1; then
  fail "a container that exits passed the smoke"
else
  pass "a container that exits fails the smoke"
fi
grep -q 'startup failed: boom' "${work}/dead.out" && pass "the failure shows the container log" || fail "log missing: $(cat "${work}/dead.out")"
grep -q 'secret-token-1' "${work}/dead.out" && fail "the setup token is printed" || pass "the setup token is masked"
grep -q 'setup token \*\*\*' "${work}/dead.out" && pass "the masked token is still shown as a line" || fail "masked line missing"
[ -z "$(docker ps -aq --filter name=qlawkus-smoketest)" ] && pass "the smoke container is removed" || fail "container left behind"

if [ "${failures}" -gt 0 ]; then
  echo "${failures} failure(s)"
  exit 1
fi
echo "all passed"
