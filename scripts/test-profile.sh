#!/usr/bin/env bash
# Tests scripts/perf/profile.sh and its scripted model without booting Qlawkus: the artifact
# check must name what is missing or empty, and the model must answer a turn and a tool chain.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
profile="$here/perf/profile.sh"
model="$here/perf/scripted-model.py"
stacks="$here/perf/native-stacks.py"
work="$(mktemp -d)"
model_pid=""
failures=0

cleanup() {
  if [ -n "$model_pid" ]; then
    kill "$model_pid" 2>/dev/null || true
  fi
  rm -rf "$work"
}
trap cleanup EXIT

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

fill() {
  local dir="$1" file
  while IFS= read -r file; do
    mkdir -p "$dir/$(dirname "$file")"
    echo data > "$dir/$file"
  done < <("$profile" --list-artifacts "${@:2}")
}

expect "no arguments is a usage error" 2 "Usage:" "$profile"
expect "unknown scenario is refused" 2 "unknown scenario: nap" "$profile" --list-artifacts --scenario nap
expect "lists the start breakdown" 0 "start/build-steps.txt" "$profile" --list-artifacts
expect "lists the start flame graph" 0 "start/wall.html" "$profile" --list-artifacts
expect "lists the memory breakdown" 0 "memory/after-scenarios/native-memory.txt" "$profile" --list-artifacts

fill "$work/complete"
expect "a complete run passes" 0 "" "$profile" --check "$work/complete"

fill "$work/missing"
rm "$work/missing/tools/alloc.html"
expect "a missing artifact is named" 1 "missing or empty: tools/alloc.html" "$profile" --check "$work/missing"

fill "$work/empty"
: > "$work/empty/start/cpu.html"
expect "an empty artifact is named" 1 "missing or empty: start/cpu.html" "$profile" --check "$work/empty"

fill "$work/one" --scenario turn
expect "a single scenario needs only its artifacts" 0 "" "$profile" --check "$work/one" --scenario turn

cat > "$work/start.collapsed" <<'STACKS'
[main tid=1];a.Main;io.quarkus.runner.recorded.AlphaProcessor$init12.deploy_[0];io.quarkus.runner.recorded.AlphaProcessor$init12.deploy_0_[0];x.Y 7
[main tid=1];a.Main;io.quarkus.runner.recorded.AlphaProcessor$init12.deploy_[0];z.W 3
[main tid=1];a.Main;io.quarkus.runner.recorded.BetaProcessor$setup34.deploy_[0];io.quarkus.runner.recorded.AlphaProcessor$late5.deploy_[0] 4
[main tid=1];a.Main;other.Frame 6
[worker tid=2];io.quarkus.runner.recorded.GammaProcessor$x1.deploy_[0] 99
STACKS
expect "start time is summed per build step of the main thread" 0 "100 AlphaProcessor.init" \
  "$profile" --build-steps "$work/start.collapsed"
expect "a nested step counts for the outer one" 0 "40 BetaProcessor.setup" \
  "$profile" --build-steps "$work/start.collapsed"
expect "time outside any step is named" 0 "60 (outside any build step)" \
  "$profile" --build-steps "$work/start.collapsed"

expect "lists the phases of a native start" 0 "start/phases.txt" "$profile" --list-artifacts --native
expect "lists the heap dump of a native run" 0 "memory/heap.hprof" "$profile" --list-artifacts --native
fill "$work/native" --native
expect "a complete native run passes" 0 "" "$profile" --check "$work/native" --native
rm "$work/native/turn/alloc.html"
expect "a missing native artifact is named" 1 "missing or empty: turn/alloc.html" \
  "$profile" --check "$work/native" --native
fill "$work/native-start" --native --scenario start
expect "a native start needs no recording" 0 "" "$profile" --check "$work/native-start" --native --scenario start

cat > "$work/start.script" <<'SAMPLES'
sh   7 10.000000:
	ffffffff begin_new_exec

app   7 10.001000:
	    1000 [unknown]
	    2000 IsolateEnterStub__JavaMainWrapper__run__cXbfAhOWcF90761nQYco7L

app   7 10.003000:
	    3000 SmallRyeConfig_buildMappings_cXbfAhOWcF90761nQYco7L
	    2500 Quarkus_run_kq1JvXqgO5mSSYGbZyLdPA
	    2000 IsolateEnterStub__JavaMainWrapper__run__cXbfAhOWcF90761nQYco7L

pool thread-1   9 10.004000:
	    9000 Worker_run_cXbfAhOWcF90761nQYco7L

app   7 10.005000:
	    4500 Bean_create_cXbfAhOWcF90761nQYco7L
	    4000 AlphaProcessor$setup123_deploy_0_qebFO65qNg3w6hv0y2wD6D
	    2500 Quarkus_run_kq1JvXqgO5mSSYGbZyLdPA
	    2000 IsolateEnterStub__JavaMainWrapper__run__cXbfAhOWcF90761nQYco7L

app   7 10.007000:
	    4000 ocessor$openSocket1360782980_deploy_0_4kMQ0nV9dXb3qkEJ0rmW2c
	    2500 Quarkus_run_kq1JvXqgO5mSSYGbZyLdPA
	    2000 IsolateEnterStub__JavaMainWrapper__run__cXbfAhOWcF90761nQYco7L
SAMPLES
expect "native stacks start at the thread and lose their hash" 0 \
  "app;IsolateEnterStub__JavaMainWrapper__run_;Quarkus_run;SmallRyeConfig_buildMappings 1" \
  "$stacks" collapse "$work/start.script"
expect "a thread name with a space stays whole" 0 "pool thread-1;Worker_run 1" "$stacks" collapse "$work/start.script"
expect "native start time is counted per build step" 0 "1.0 AlphaProcessor.setup" "$stacks" build-steps "$work/start.script"
expect "a step whose class was cut keeps its method" 0 "1.0 openSocket" "$stacks" build-steps "$work/start.script"
expect "the configuration phase starts with Quarkus" 0 "3.0 1.0 configuration" "$stacks" phases "$work/start.script"
expect "the extension phase starts at the first step" 0 "5.0 2.0 extension start" "$stacks" phases "$work/start.script"
grep -v JavaMainWrapper "$work/start.script" > "$work/stripped.script"
expect "an image without symbols says what is missing" 1 "DeleteLocalSymbols" "$stacks" phases "$work/stripped.script"

python3 "$model" --port 0 --port-file "$work/port" > "$work/model.log" 2>&1 &
model_pid=$!
for _ in $(seq 1 50); do
  [ -s "$work/port" ] && break
  sleep 0.1
done
base="http://127.0.0.1:$(cat "$work/port")/v1"

tools='[{"type":"function","function":{"name":"runCommand"}},{"type":"function","function":{"name":"globFiles"}}]'
ask() {
  curl -sS "$base/chat/completions" -H 'Content-Type: application/json' -d "$1"
}

expect "a plain turn answers text" 0 '"content": "Scripted reply."' \
  ask '{"messages":[{"role":"user","content":"hello"}]}'
expect "a tool chain starts with a command" 0 '"name": "runCommand"' \
  ask "{\"tools\":$tools,\"messages\":[{\"role\":\"user\",\"content\":\"[tool-chain] go\"}]}"
expect "the chain goes on to the next tool" 0 '"name": "globFiles"' \
  ask "{\"tools\":$tools,\"messages\":[{\"role\":\"user\",\"content\":\"[tool-chain] go\"},{\"role\":\"tool\",\"content\":\"ok\"}]}"
expect "the chain ends in text" 0 '"content": "Scripted reply."' \
  ask "{\"tools\":$tools,\"messages\":[{\"role\":\"user\",\"content\":\"[tool-chain] go\"},{\"role\":\"tool\",\"content\":\"a\"},{\"role\":\"tool\",\"content\":\"b\"}]}"
expect "a chain without its tools is an error" 0 "not offered" \
  ask '{"messages":[{"role":"user","content":"[tool-chain] go"}]}'
expect "a streamed turn sends its text word by word" 0 '"delta": {"content": "reply."}' \
  ask '{"stream":true,"messages":[{"role":"user","content":"hello"}]}'
expect "a streamed tool chain starts with a command" 0 '"finish_reason": "tool_calls"' \
  ask "{\"stream\":true,\"tools\":$tools,\"messages\":[{\"role\":\"user\",\"content\":\"[tool-chain] go\"}]}"
expect "a stream says when it ends" 0 'data: [DONE]' \
  ask '{"stream":true,"messages":[{"role":"user","content":"hello"}]}'
expect "embeddings follow the requested dimension" 0 "8" \
  bash -c "curl -sS '$base/embeddings' -d '{\"input\":[\"a\"],\"dimensions\":8}' | python3 -c 'import json,sys; print(len(json.load(sys.stdin)[\"data\"][0][\"embedding\"]))'"

if [ "$failures" -ne 0 ]; then
  echo "$failures test(s) failed"
  exit 1
fi
echo "all profile tests passed"
