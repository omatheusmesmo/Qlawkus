#!/usr/bin/env bash
# Profile one distribution of Qlawkus against a scripted model and a throwaway state root: start
# breakdown, CPU and allocation flame graphs per scenario (and wall time on the JVM), and a memory
# breakdown.
#
# Usage: scripts/perf/profile.sh <quarkus-run.jar | native runner> [options]
#
#   --out DIR            where the artifacts go (default: target/profile)
#   --scenario NAME      start, turn, tools, idle or all (default: all); start always runs
#   --idle-seconds N     length of the idle scenario (default: 60; 3600 for the idle hour)
#   --port N             HTTP port of the profiled instance (default: 8789)
#   --user NAME          chat user (default: qlawkus)
#   --password VALUE     chat password (default: qlawkus-test, the markdown-only test user)
#   --env-file FILE      KEY=VALUE lines exported into the process environment
#   --check DIR          only verify that DIR holds every artifact of the chosen scenarios
#   --list-artifacts     only print the artifacts of the chosen scenarios
#   --native             with --check or --list-artifacts: the artifacts of a native runner
#   --build-steps FILE   only sum the start per Quarkus build step from collapsed wall stacks
#
# A native runner needs perf and a build that keeps its symbols; see "Profiling" in the
# operations page for the build arguments.
# async-profiler is taken from ASPROF_HOME, or the pinned release is downloaded and verified.
# Recordings and histograms hold what the process held: profile only throwaway data.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ASPROF_VERSION=4.6
ASPROF_SHA256_x64=1e79ed54d8952889a2e74f993d22ee925e3322460d4f37a2ed95bfb88585da36
ASPROF_SHA256_arm64=e9e26d2aae0d2935a0a676342c2e4612076ef15f04788c82f965d408a6659fbb

usage() {
  sed -n '2,/^set -euo pipefail/{/^set -euo pipefail/d;s/^# \{0,1\}//;p}' "${BASH_SOURCE[0]}"
}

fail() {
  echo "$1" >&2
  if [ -n "${2:-}" ] && [ -f "$2" ]; then
    echo "--- last lines of $2 ---" >&2
    tail -n 40 "$2" >&2 || true
  fi
  exit 1
}

WALL_MS=10
PERF_HZ=4999
stacks="$HERE/native-stacks.py"

build_steps() {
  awk -v ms="$WALL_MS" '
    /^\[main / {
      count = $NF
      step = "(outside any build step)"
      if (match($0, /io\.quarkus\.runner\.recorded\.[^;]*/)) {
        step = substr($0, RSTART, RLENGTH)
        sub(/^io\.quarkus\.runner\.recorded\./, "", step)
        sub(/\.deploy.*$/, "", step)
        sub(/[0-9]+$/, "", step)
        sub(/\$/, ".", step)
      }
      total[step] += count * ms
    }
    END { for (s in total) printf "%d %s\n", total[s], s }' "$1" | sort -k1,1nr -k2
}

jar=""
native=false
out="target/profile"
scenario=all
idle_seconds=60
port=8789
user=qlawkus
password=qlawkus-test
env_file=""
mode=run
check_dir=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    -h|--help) usage; exit 0 ;;
    --out) out="$2"; shift 2 ;;
    --scenario) scenario="$2"; shift 2 ;;
    --idle-seconds) idle_seconds="$2"; shift 2 ;;
    --port) port="$2"; shift 2 ;;
    --user) user="$2"; shift 2 ;;
    --password) password="$2"; shift 2 ;;
    --env-file) env_file="$2"; shift 2 ;;
    --check) mode=check; check_dir="$2"; shift 2 ;;
    --list-artifacts) mode=list; shift ;;
    --native) native=true; shift ;;
    --build-steps) build_steps "$2"; exit 0 ;;
    -*) echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
    *) jar="$1"; shift ;;
  esac
done

case "$scenario" in
  all) scenarios=(start turn tools idle) ;;
  start) scenarios=(start) ;;
  turn|tools|idle) scenarios=(start "$scenario") ;;
  *) echo "unknown scenario: $scenario" >&2; exit 2 ;;
esac
if [ "$mode" != run ] && [ "$scenario" != all ] && [ "$scenario" != start ]; then
  scenarios=("$scenario")
fi

if [ -n "$jar" ] && [[ "$jar" != *.jar ]]; then
  native=true
fi

native_artifacts() {
  local s stage f
  printf '%s\n' environment.txt summary.md app.log start/build-steps.txt start/phases.txt
  [ "${#scenarios[@]}" -eq 1 ] || echo recording.jfr
  for s in "${scenarios[@]}"; do
    for f in cpu.html cpu.collapsed; do
      printf '%s/%s\n' "$s" "$f"
    done
    [ "$s" = start ] || printf '%s/alloc.html\n' "$s"
  done
  for stage in after-start after-scenarios; do
    for f in native-memory.txt threads.txt thread-pools.txt mappings.txt; do
      printf 'memory/%s/%s\n' "$stage" "$f"
    done
  done
  printf '%s\n' memory/heap.hprof
}

artifacts() {
  local s stage f
  if [ "$native" = true ]; then
    native_artifacts
    return
  fi
  printf '%s\n' environment.txt summary.md recording.jfr app.log start/build-steps.txt
  for s in "${scenarios[@]}"; do
    for f in profile.jfr cpu.html wall.html alloc.html; do
      printf '%s/%s\n' "$s" "$f"
    done
  done
  for stage in after-start after-scenarios; do
    for f in native-memory.txt class-histogram.txt threads.txt thread-pools.txt mappings.txt; do
      printf 'memory/%s/%s\n' "$stage" "$f"
    done
  done
}

check() {
  local dir="$1" file missing=0
  while IFS= read -r file; do
    if [ ! -s "$dir/$file" ]; then
      echo "missing or empty: $file" >&2
      missing=1
    fi
  done < <(artifacts)
  return "$missing"
}

case "$mode" in
  list) artifacts; exit 0 ;;
  check) check "$check_dir"; exit $? ;;
esac

if [ -z "$jar" ]; then
  usage >&2
  exit 2
fi
[ -f "$jar" ] || fail "no such file: $jar"
jar="$(realpath "$jar")"
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
jcmd_bin="${JAVA_HOME:+$JAVA_HOME/bin/}jcmd"

extra_env=()
if [ -n "$env_file" ]; then
  [ -f "$env_file" ] || fail "no such env file: $env_file"
  while IFS= read -r line || [ -n "$line" ]; do
    case "$line" in
      ''|\#*) continue ;;
    esac
    extra_env+=("$line")
  done < "$env_file"
fi

mkdir -p "$out"
out="$(realpath "$out")"
work="$(mktemp -d)"
app_pid=""
model_pid=""

cleanup() {
  [ -z "${perf_pid:-}" ] || kill -INT "$perf_pid" 2>/dev/null || true
  [ -z "$app_pid" ] || kill -KILL "$app_pid" 2>/dev/null || true
  [ -z "$model_pid" ] || kill "$model_pid" 2>/dev/null || true
  rm -rf "$work"
}
trap cleanup EXIT

if [ -z "${ASPROF_HOME:-}" ]; then
  case "$(uname -m)" in
    x86_64) arch=x64; sha="$ASPROF_SHA256_x64" ;;
    aarch64) arch=arm64; sha="$ASPROF_SHA256_arm64" ;;
    *) fail "no pinned async-profiler for $(uname -m); set ASPROF_HOME" ;;
  esac
  name="async-profiler-${ASPROF_VERSION}-linux-${arch}"
  cache="${XDG_CACHE_HOME:-$HOME/.cache}/qlawkus"
  ASPROF_HOME="$cache/$name"
  if [ ! -x "$ASPROF_HOME/bin/asprof" ]; then
    mkdir -p "$cache"
    curl -sSfL --connect-timeout 20 --max-time 300 --retry 3 -o "$work/$name.tar.gz" \
      "https://github.com/async-profiler/async-profiler/releases/download/v${ASPROF_VERSION}/${name}.tar.gz"
    echo "$sha  $work/$name.tar.gz" | sha256sum -c --quiet - || fail "async-profiler checksum mismatch"
    tar -xzf "$work/$name.tar.gz" -C "$cache"
  fi
fi
asprof="$ASPROF_HOME/bin/asprof"
jfrconv="$ASPROF_HOME/bin/jfrconv"
agent="$ASPROF_HOME/lib/libasyncProfiler.so"
[ -f "$agent" ] || fail "no async-profiler library at $agent"

paranoid="$(cat /proc/sys/kernel/perf_event_paranoid 2>/dev/null || echo 2)"
if [ "$native" = true ]; then
  [ -x "$jar" ] || fail "not executable: $jar"
  command -v perf > /dev/null || fail "a native runner needs perf (package linux-perf or linux-tools)"
  [ "$paranoid" -le 1 ] || fail "perf needs kernel.perf_event_paranoid at 1 or below, it is $paranoid"
  cpu_event=cpu-clock
elif [ "$paranoid" -gt 1 ]; then
  cpu_event=ctimer
else
  cpu_event=cpu
fi

{
  echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  if [ "$native" = true ]; then
    echo "runner: $(basename "$jar"), $(stat -c %s "$jar") bytes"
    perf --version
  else
    echo "jar: $(basename "$(dirname "$(dirname "$jar")")")/$(basename "$jar")"
    "$java_bin" -version 2>&1
  fi
  echo "async-profiler: $("$asprof" --version 2>&1)"
  echo "cpu event: $cpu_event"
  echo "cpus: $(nproc)"
  echo "memory: $(awk '/MemTotal|MemAvailable|SwapFree/ {printf "%s %d MiB; ", $1, $2 / 1024}' /proc/meminfo)"
  echo "load before: $(cat /proc/loadavg)"
} > "$out/environment.txt"

python3 "$HERE/scripted-model.py" --port 0 --port-file "$work/model-port" > "$out/model.log" 2>&1 &
model_pid=$!
for _ in $(seq 1 50); do
  [ -s "$work/model-port" ] && break
  sleep 0.1
done
[ -s "$work/model-port" ] || fail "the scripted model did not start" "$out/model.log"
model_url="http://127.0.0.1:$(cat "$work/model-port")/v1"

base="http://127.0.0.1:${port}"
ready="$base/q/health/ready"
if curl -s -o /dev/null "$ready"; then
  fail "something already answers on $ready: stop it or pass --port"
fi

agent_env=(
  "PATH=$PATH"
  "HOME=$work/home"
  "LANG=${LANG:-C.UTF-8}"
  LLM_KIND=openai
  LLM_API_KEY=scripted
  "LLM_BASE_URL=$model_url"
  "LLM_EMBEDDING_BASE_URL=$model_url"
  QLAWKUS_STARTUP_THOUGHT_ENABLED=false
  QLAWKUS_HEARTBEAT_ENABLED=false
  "${extra_env[@]}"
)

image_report=""
if [ "$native" = true ]; then
  image_report="$(find "$(dirname "$jar")" -maxdepth 2 -name '*-build-output-stats.json' -print -quit)"
  [ -z "$image_report" ] || cp "$image_report" "$out/build-output.json"
fi

mkdir -p "$out/start" "$work/workspace" "$work/home"
cd "$work/workspace"
app_args=(
  -Dquarkus.http.host=127.0.0.1 "-Dquarkus.http.port=$port"
  "-Duser.home=$work/home"
  "-Dqlawkus.agent.state.root=$work/state"
  "-Dqlawkus.agent.facts.root=$work/facts"
  "-Dqlawkus.agent.episodic.root=$work/journals"
  "-Dqlawkus.agent.working-memory.root=$work/working-memory"
  "-Dqlawkus.skills.roots=$work/skills"
  "-Dqlawkus.secrets.keystore-path=$work/secrets.p12"
  "-Dqlawkus.runtime.override-path=$work/agent.runtime.yml"
)

perf_pid=""

perf_start() {
  perf record -q -e "$cpu_event" -F "$PERF_HZ" --call-graph fp -p "$app_pid" \
    --control "fifo:$work/perf-control,$work/perf-ack" -o "$work/$1.perf" > "$work/perf.log" 2>&1 &
  perf_pid=$!
  echo ping > "$work/perf-control"
  read -r _ < "$work/perf-ack"
}

perf_stop() {
  kill -INT "$perf_pid"
  wait "$perf_pid" 2>/dev/null || true
  perf_pid=""
  perf script -i "$work/$1.perf" -F comm,tid,time,ip,sym > "$work/$1.script" 2>/dev/null \
    || fail "perf script could not read the $1 samples" "$work/perf.log"
}

if [ "$native" = true ]; then
  mkfifo "$work/perf-control" "$work/perf-ack"
  # shellcheck disable=SC2016
  env -i "${agent_env[@]}" sh -c 'kill -STOP $$; exec "$@"' sh "$jar" \
    "${app_args[@]}" > "$out/app.log" 2>&1 &
  app_pid=$!
  until grep -q '^State:[[:space:]]*T' "/proc/$app_pid/status"; do sleep 0.01; done
  perf_start start
  kill -CONT "$app_pid"
else
  env -i "${agent_env[@]}" "$java_bin" \
    -XX:+UnlockDiagnosticVMOptions -XX:+DebugNonSafepoints \
    -XX:NativeMemoryTracking=summary \
    -XX:StartFlightRecording=settings=profile,filename="$out/recording.jfr",dumponexit=true \
    -Xlog:class+load:file="$work/classes.log" \
    "-agentpath:$agent=start,event=$cpu_event,alloc=512k,wall=${WALL_MS}ms,jfr,file=$out/start/profile.jfr" \
    "${app_args[@]}" -jar "$jar" > "$out/app.log" 2>&1 &
  app_pid=$!
fi
started_ns=$(date +%s%N)

until curl -sf -o /dev/null "$ready"; do
  kill -0 "$app_pid" 2>/dev/null || fail "the agent exited before it was ready" "$out/app.log"
  if [ $(( ($(date +%s%N) - started_ns) / 1000000000 )) -ge 120 ]; then
    fail "the agent was not ready in 120s" "$out/app.log"
  fi
  sleep 0.02
done
ready_ms=$(( ($(date +%s%N) - started_ns) / 1000000 ))
if [ "$native" = true ]; then
  perf_stop start
else
  classes=$(grep -c 'class,load' "$work/classes.log")
  "$asprof" stop -o jfr -f "$out/start/profile.jfr" "$app_pid" > /dev/null
fi

declare -A from_ms to_ms

native_flame_graphs() {
  local dir="$out/$1"
  "$stacks" collapse "$work/$1.script" > "$dir/cpu.collapsed"
  "$jfrconv" --title "$1: cpu" "$dir/cpu.collapsed" "$dir/cpu.html" > /dev/null
}

native_alloc_graphs() {
  local s
  for s in "${scenarios[@]:1}"; do
    "$jfrconv" --alloc --from "${from_ms[$s]}" --to "${to_ms[$s]}" --title "$s: alloc" \
      "$out/recording.jfr" "$out/$s/alloc.html" > /dev/null
  done
}

flame_graphs() {
  local dir="$out/$1" kind
  if [ "$native" = true ]; then
    native_flame_graphs "$1"
    return
  fi
  for kind in cpu wall alloc; do
    "$jfrconv" "--$kind" --title "$1: $kind" "$dir/profile.jfr" "$dir/$kind.html" > /dev/null
  done
}

memory() {
  local dir="$out/memory/$1" logged
  mkdir -p "$dir"
  "$jcmd_bin" "$app_pid" VM.native_memory summary > "$dir/native-memory.txt"
  if [ "$native" = true ]; then
    logged=$(stat -c %s "$out/app.log")
    "$jcmd_bin" "$app_pid" Thread.print > /dev/null
    tail -c "+$((logged + 1))" "$out/app.log" > "$dir/threads.txt"
  else
    "$jcmd_bin" "$app_pid" Thread.print > "$dir/threads.txt"
    "$jcmd_bin" "$app_pid" GC.class_histogram > "$dir/class-histogram.txt"
  fi
  { grep -o '^"[^"]*"' "$dir/threads.txt" || true; } | tr -d '"' | sed 's/[-# ]*[0-9]\+$//' \
    | sort | uniq -c | sort -rn > "$dir/thread-pools.txt"
  {
    echo "# rollup"
    cat "/proc/$app_pid/smaps_rollup"
    echo "# resident KiB by mapping"
    awk '/^[0-9a-f]+-[0-9a-f]+ / { name = NF >= 6 ? $6 : "[anonymous]" }
         /^Rss:/ { rss[name] += $2 }
         END { for (n in rss) if (rss[n]) printf "%d %s\n", rss[n], n }' "/proc/$app_pid/smaps" | sort -rn
  } > "$dir/mappings.txt"
}

rss_mib() {
  awk '/^VmRSS:/ { printf "%.1f", $2 / 1024 }' "/proc/$app_pid/status"
}

chat() {
  local reply
  reply="$(curl -sS --fail-with-body --max-time 120 -u "$user:$password" "$base/api/chat/sync" \
    -H 'Content-Type: application/json' -d "{\"message\":\"$1\"}")" || fail "chat failed: $reply" "$out/app.log"
  [[ "$reply" == *"Scripted reply."* ]] || fail "unexpected chat reply: $reply" "$out/app.log"
}

turn_scenario() { chat "hello"; }
tools_scenario() { chat "[tool-chain] list the workspace"; }
idle_scenario() { sleep "$idle_seconds"; }

flame_graphs start
if [ "$native" = true ]; then
  "$stacks" build-steps "$work/start.script" --hz "$PERF_HZ" > "$out/start/build-steps.txt"
  "$stacks" phases "$work/start.script" --hz "$PERF_HZ" > "$out/start/phases.txt"
else
  "$jfrconv" --wall -t --dot -o collapsed "$out/start/profile.jfr" "$work/start.collapsed" > /dev/null
  build_steps "$work/start.collapsed" > "$out/start/build-steps.txt"
fi
rows=("| start | ${ready_ms} ms | $(rss_mib) MiB |")
memory after-start

if [ "$native" = true ] && [ "${#scenarios[@]}" -gt 1 ]; then
  "$jcmd_bin" "$app_pid" JFR.start settings=profile "filename=$out/recording.jfr" dumponexit=true > /dev/null
fi

for s in "${scenarios[@]:1}"; do
  mkdir -p "$out/$s"
  if [ "$native" = true ]; then
    perf_start "$s"
  else
    "$asprof" start -e "$cpu_event" --alloc 512k --wall "${WALL_MS}ms" -o jfr -f "$out/$s/profile.jfr" "$app_pid" > /dev/null
  fi
  from_ns=$(date +%s%N)
  "${s}_scenario"
  took_ms=$(( ($(date +%s%N) - from_ns) / 1000000 ))
  from_ms[$s]=$((from_ns / 1000000))
  to_ms[$s]=$((from_ms[$s] + took_ms))
  if [ "$native" = true ]; then
    perf_stop "$s"
  else
    "$asprof" stop -o jfr -f "$out/$s/profile.jfr" "$app_pid" > /dev/null
  fi
  flame_graphs "$s"
  rows+=("| $s | ${took_ms} ms | $(rss_mib) MiB |")
done

memory after-scenarios
threads=$(awk '{ s += $1 } END { print s }' "$out/memory/after-scenarios/thread-pools.txt")
[ "$native" = false ] || "$jcmd_bin" "$app_pid" GC.heap_dump "$out/memory/heap.hprof" > /dev/null

kill -15 "$app_pid"
wait "$app_pid" 2>/dev/null || true
app_pid=""
[ "$native" = false ] || native_alloc_graphs
echo "load after: $(cat /proc/loadavg)" >> "$out/environment.txt"

{
  echo "| Scenario | Duration | RSS after |"
  echo "|---|---|---|"
  printf '%s\n' "${rows[@]}"
  echo
  if [ "$native" = true ]; then
    echo "Named threads at the end: $threads. Start by phase, milliseconds since the exec and CPU of the main thread:"
    echo
    sed 's/^/    /' "$out/start/phases.txt"
    echo
    if [ -n "$image_report" ]; then
      python3 - "$image_report" <<'PY'
import json, sys
image = json.load(open(sys.argv[1]))["image_details"]
mib = 1048576
print(f"Executable: {image['total_bytes'] / mib:.0f} MiB, of which code {image['code_area']['bytes'] / mib:.0f} MiB "
      f"and image heap {image['image_heap']['bytes'] / mib:.0f} MiB.\n")
PY
    fi
    echo "Start by Quarkus build step, main thread CPU milliseconds:"
  else
    echo "Classes loaded at ready: $classes. Named threads at the end: $threads."
    echo "Start by Quarkus build step, main thread wall milliseconds:"
  fi
  echo
  head -n 10 "$out/start/build-steps.txt" | sed 's/^/    /'
  echo
  echo "Durations include the profiler's own cost: compare them only with other profiled runs."
} > "$out/summary.md"

check "$out" || fail "the profile is incomplete: $out" "$out/app.log"
cat "$out/summary.md"
echo "artifacts in $out"
