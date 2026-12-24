#!/usr/bin/env bash
# Tests scripts/check-footprint.sh against fixture measurements, that the time to first request
# script gets its answer from a server that refuses HTTP/1.0, as Quarkus 4 does, and that
# scripts/measure-native.sh tells an idle server from a busy one. Boots no Qlawkus.
# Usage: scripts/test-check-footprint.sh
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
gate="$here/check-footprint.sh"
committed="$here/footprint-baseline.json"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
unset GITHUB_ACTIONS
failures=0

expect() {
  local name="$1" wanted_status="$2" wanted_text="$3"
  shift 3
  local out status=0
  out="$("$@" 2>&1)" || status=$?
  if [ "$status" -ne "$wanted_status" ]; then
    echo "FAIL $name: exit $status, wanted $wanted_status: $out"
    failures=$((failures + 1))
  elif [[ "$out" != *"$wanted_text"* ]]; then
    echo "FAIL $name: output lacks '$wanted_text': $out"
    failures=$((failures + 1))
  else
    echo "ok   $name"
  fi
}

cat > "$work/baseline.json" <<'JSON'
{
  "source": "fixture",
  "distributions": {
    "small": {
      "size_bytes": {"value": 104857600, "margin_percent": 3},
      "ttfr_median_ms": {"value": 100, "margin_percent": 50},
      "rss_startup_avg_mib": {"value": 90, "margin_percent": 10},
      "rss_first_request_avg_mib": {"value": 100, "margin_percent": 10}
    }
  }
}
JSON
cat > "$work/small.json" <<'JSON'
{
  "label": "small", "size_bytes": 105000000, "ttfr_ms": [900, 100, 110], "ttfr_avg_ms": 370,
  "rss_startup_avg_mib": 91.5, "rss_first_request_avg_mib": 101
}
JSON

variant() {
  jq "$2" "$work/small.json" > "$work/$1.json"
}
baseline_variant() {
  jq "$2" "$work/baseline.json" > "$work/$1.json"
}
check() {
  "$gate" "$work/baseline.json" "$@"
}

expect "no arguments is a usage error" 2 "Usage:" "$gate"
expect "a baseline alone is a usage error" 2 "Usage:" check
expect "inside every margin passes, and one slow first start does not count" 0 \
  "| small | Time to first request, median | 100 ms | 110 ms | +10% | 50% | ok |" check "$work/small.json"

variant at-limit '.ttfr_ms = [150]'
expect "a value exactly at the margin passes" 0 "| +50% | 50% | ok |" check "$work/at-limit.json"

variant big '.size_bytes = 115343360'
expect "size past the margin names the measure, the baseline and the value" 1 \
  "small: Binary size is 110 MiB, baseline 100 MiB, +10% is past the 3% margin" check "$work/big.json"

variant slow '.ttfr_ms = [160, 151, 90]'
expect "start time past the margin fails" 1 \
  "small: Time to first request, median is 151 ms, baseline 100 ms, +51% is past the 50% margin" check "$work/slow.json"

variant heavy '.rss_startup_avg_mib = 99.1'
expect "memory past the margin fails" 1 "small: RSS at startup is 99.1 MiB, baseline 90 MiB" check "$work/heavy.json"

variant both '.size_bytes = 115343360 | .rss_startup_avg_mib = 120'
baseline_variant with-idle '.distributions.small += {idle_cpu_ms: {value: 200, margin_percent: 50}, idle_threads: {value: 30, margin_percent: 20}}'
variant busy '. + {idle_cpu_ms: 310, idle_threads: 37}'
expect "idle CPU past the margin fails" 1 "small: Idle CPU per minute is 310 ms, baseline 200 ms, +55% is past the 50% margin" \
  "$gate" "$work/with-idle.json" "$work/busy.json"
expect "more idle threads than the margin fails" 1 "small: Threads while idle is 37, baseline 30" \
  "$gate" "$work/with-idle.json" "$work/busy.json"

expect "every regression is reported, not only the first" 1 "2 measure(s) failed" check "$work/both.json"

variant unmeasured 'del(.rss_startup_avg_mib)'
expect "a baseline measure that was not measured fails" 1 \
  "small: RSS at startup was not measured, baseline 90 MiB" check "$work/unmeasured.json"
variant no-ttfr '.ttfr_ms = []'
expect "no start samples is a missing measure" 1 \
  "small: Time to first request, median was not measured" check "$work/no-ttfr.json"
variant other '.label = "other"'
expect "a baseline distribution that was not measured fails" 1 \
  "small: Binary size was not measured" check "$work/other.json"

expect "a distribution with no baseline is shown and does not fail" 0 \
  "| other | RSS at startup | none | 91.5 MiB | n/a | n/a | no baseline |" check "$work/small.json" "$work/other.json"
baseline_variant partial 'del(.distributions.small.rss_startup_avg_mib)'
expect "a measure with no baseline is shown and does not fail" 0 \
  "| small | RSS at startup | none | 91.5 MiB | n/a | n/a | no baseline |" "$gate" "$work/partial.json" "$work/small.json"

variant lean '.size_bytes = 73400320'
expect "a value well under the baseline passes and asks for a lower one" 0 \
  "| -30% | 3% | ok, lower the baseline |" check "$work/lean.json"

expect "the same distribution twice is refused" 2 "measured twice: small" check "$work/small.json" "$work/small.json"
echo '{"label": ' > "$work/broken.json"
expect "a broken measurement is refused" 2 "not valid JSON: $work/broken.json" check "$work/broken.json"
: > "$work/empty.json"
expect "an empty measurement is refused" 2 "not valid JSON: $work/empty.json" check "$work/empty.json"
baseline_variant no-margin 'del(.distributions.small.size_bytes.margin_percent)'
expect "a baseline without a margin is refused" 2 "needs a positive value and margin_percent: small.size_bytes" \
  "$gate" "$work/no-margin.json" "$work/small.json"
expect "in GitHub Actions a regression is an error annotation" 1 "::error title=Footprint regression::small: Binary size" \
  env GITHUB_ACTIONS=true "$gate" "$work/baseline.json" "$work/big.json"

committed_measurements=()
while IFS= read -r label; do
  jq --arg label "$label" '.distributions[$label] | map_values(.value) + {label: $label, ttfr_ms: [.ttfr_median_ms.value]}' \
    "$committed" > "$work/committed-$label.json"
  committed_measurements+=("$work/committed-$label.json")
done < <(jq -r '.distributions | keys[]' "$committed")
expect "the committed baseline is well formed and passes against itself" 0 "| ok |" \
  "$gate" "$committed" "${committed_measurements[@]}"

cat > "$work/server.py" <<'PY'
import socketserver
import sys


class Handler(socketserver.StreamRequestHandler):
    def handle(self):
        status = "200 OK" if b"HTTP/1.1" in self.rfile.readline() else "501 Not Implemented"
        while self.rfile.readline().strip():
            pass
        self.wfile.write(f"HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".encode())


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


Server(("127.0.0.1", int(sys.argv[1])), Handler).serve_forever()
PY
port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
expect "time to first request works on a server that refuses HTTP/1.0" 0 "TTFR=" \
  timeout 10 "$here/perf/time-to-1st-request.sh" "python3 $work/server.py $port" "http://127.0.0.1:$port/q/health/ready" "$work/server.log"

cat > "$work/fake-runner" <<PY
#!/usr/bin/env python3
import os
import sys
import threading

port = next(arg.split("=")[1] for arg in sys.argv if arg.startswith("-Dquarkus.http.port="))


def spin():
    while True:
        pass


if os.environ.get("FAKE_BUSY"):
    threading.Thread(target=spin, daemon=True).start()
sys.argv = ["server.py", port]
exec(open("$work/server.py").read())
PY
chmod +x "$work/fake-runner"
measured_idle() {
  local out
  out="$("$here/measure-native.sh" "$work/fake-runner" --port "$port" --iterations 1 --pause 1 --idle 2 --settle 0)" || return 1
  jq -r '"cpu \(if .idle_cpu_ms < 6000 then "low" else "high" end), threads \(.idle_threads), wakeups \(.idle_wakeups | type), over \(.idle_s) s"' <<< "$out"
}
expect "a server with nothing to do costs almost no idle CPU" 0 "cpu low, threads 1, wakeups number, over 2 s" measured_idle
export FAKE_BUSY=1
expect "a server that spins is seen as idle CPU" 0 "cpu high, threads 2" measured_idle
unset FAKE_BUSY

if [ "$failures" -gt 0 ]; then
  echo "$failures check(s) failed"
  exit 1
fi
echo "all passed"
