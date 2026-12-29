#!/usr/bin/env bash
# Logic test for run.sh with a fake docker, ss and curl on the PATH: nothing real is started,
# stopped or built. Covers the port preflight, the PostgreSQL volume guard, the readiness wait
# and the stale resolver hint. Usage: scripts/test-run-sh.sh
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
bin="$work/bin"
state="$work/state"
mkdir -p "$bin" "$state"

cat > "$bin/docker" <<'SHIM'
#!/usr/bin/env bash
s="$FAKE_STATE"
echo "docker $*" >> "$s/calls"
case "$1" in
  compose)
    shift
    while [ "$#" -gt 0 ]; do
      case "$1" in -f|--profile) shift 2 ;; *) break ;; esac
    done
    sub="$1"; shift
    echo "env QLAWKUS_IMAGE_TAG=${QLAWKUS_IMAGE_TAG:-}" >> "$s/calls"
    case "$sub" in
      config)
        if [ "${1:-}" = "--images" ]; then echo "pgvector/pgvector:1.0.0-pg19-bookworm"; else echo "name: qlawkus"; fi ;;
      up) exit "$(cat "$s/up_exit" 2>/dev/null || echo 0)" ;;
      ps)
        case " $* " in
          *" -aq "*|*" -q "*) cat "$s/containers" 2>/dev/null || true ;;
          *) printf 'qlawkus|running|healthy\npostgres|running|healthy\nlgtm|running|\n' ;;
        esac ;;
      logs) echo "fake log line" ;;
    esac ;;
  ps)
    case "$*" in
      *volume=*) cat "$s/volume_users" 2>/dev/null || true ;;
      *) port="${3#publish=}"; cat "$s/publish_$port" 2>/dev/null || true ;;
    esac ;;
  volume) grep -qx "$3" "$s/volumes" 2>/dev/null ;;
  run) cat "$s/old_state" 2>/dev/null || echo data ;;
  stop) echo "$2" >> "$s/stopped" ;;
  inspect)
    case "$*" in
      *NetworkMode*) echo "qlawkus_default" ;;
      *Labels*) cat "$s/svc_label" 2>/dev/null || echo qlawkus ;;
      *State.Status*) echo running ;;
    esac ;;
  cp) tar -C "$s" -c resolv.conf ;;
esac
SHIM

cat > "$bin/ss" <<'SHIM'
#!/usr/bin/env bash
port="${@: -1}"
port="${port#*:}"
[ -f "$FAKE_STATE/listen_$port" ] && echo "LISTEN 0 4096 0.0.0.0:$port 0.0.0.0:*" || true
SHIM

cat > "$bin/curl" <<'SHIM'
#!/usr/bin/env bash
exit "$(cat "$FAKE_STATE/curl_exit" 2>/dev/null || echo 0)"
SHIM

cat > "$bin/devcontainer" <<'SHIM'
#!/usr/bin/env bash
echo "devcontainer $*" >> "$FAKE_STATE/calls"
SHIM
chmod +x "$bin"/*

export FAKE_STATE="$state"
export PATH="$bin:$PATH"
export QLAWKUS_READY_TIMEOUT=2
failures=0

reset() {
  rm -rf "$state"; mkdir -p "$state"
  : > "$state/calls"
  printf 'nameserver 127.0.0.11\n' > "$state/resolv.conf"
  echo cid1 > "$state/containers"
}

run() { set +e; out=$("$root/run.sh" "$@" 2>&1); code=$?; set -e; }

expect() {
  local name="$1" want_code="$2" pattern="$3" forbidden="${4:-}"
  local ok=1
  [ "$code" = "$want_code" ] || ok=0
  local haystack
  haystack=$(printf '%s\n' "$out"; cat "$state/calls" 2>/dev/null || true; cat "$state/stopped" 2>/dev/null || true)
  haystack=$(tr '\n' ' ' <<<"$haystack")
  grep -qE -- "$pattern" <<<"$haystack" || ok=0
  if [ -n "$forbidden" ] && grep -qE -- "$forbidden" "$state/calls"; then ok=0; fi
  if [ "$ok" = 1 ]; then echo "ok   $name"; else echo "FAIL $name (exit $code, wanted $want_code)"; echo "$out" | sed 's/^/     /'; failures=$((failures + 1)); fi
}

reset; echo "qlawkus-qlawkus-1|qlawkus|qlawkus" > "$state/publish_8742"
run native up
expect "jvm container on 8742 blocks native up before any build" 1 "stop it with: docker stop qlawkus-qlawkus-1.*--replace" "compose.* up "

reset; echo "qlawkus-qlawkus-1|qlawkus|qlawkus" > "$state/publish_8742"
run native up --replace
expect "--replace stops only the other mode container, then starts" 0 "qlawkus-qlawkus-1" ""
grep -q "compose.* up -d --build qlawkus-native" "$state/calls" && echo "ok   native services started after --replace" || { echo "FAIL native start after --replace"; failures=$((failures + 1)); }

reset; echo "qlawkus-qlawkus-1|qlawkus|qlawkus" > "$state/publish_8742"
run prod up
expect "same mode container on 8742 is reused" 0 "Stack up" ""

reset; echo "other-postgres-1|other|postgres" > "$state/publish_5432"
run prod up
expect "foreign container on 5432 blocks up" 1 "port 5432 is held by container other-postgres-1.*docker stop other-postgres-1" "compose.* up "

reset; echo "qlawkus-qlawkus-native-1|other|qlawkus-native" > "$state/publish_8742"
run prod up --replace
expect "--replace never stops a container of another project" 1 "port 8742 is held by container qlawkus-qlawkus-native-1" "compose.* up "
[ ! -s "$state/stopped" ] && echo "ok   nothing stopped for a foreign project" || { echo "FAIL foreign container was stopped"; failures=$((failures + 1)); }

reset; touch "$state/listen_3000"
run local up
expect "non-Docker listener on 3000 blocks up" 1 "port 3000 is held by a process outside Docker" "compose.* up "

reset; printf 'qlawkus_pgdata\n' > "$state/volumes"
run prod up
expect "old volume with data and no new volume refuses and names the migration" 1 "refusing to start.*run.sh migrate-postgres" "compose.* up "

reset; printf 'qlawkus_pgdata\n' > "$state/volumes"; echo empty > "$state/old_state"
run prod up
expect "empty old volume does not block" 0 "Stack up" ""

reset; printf 'qlawkus_pgdata\nqlawkus_postgres\n' > "$state/volumes"
run prod up
expect "both volumes present does not block" 0 "Stack up" ""

reset; printf 'qlawkus_pgdata\n' > "$state/volumes"
run prod up --recreate
expect "recreate skips the volume guard and recreates only the app" 0 "up -d --build --force-recreate --no-deps qlawkus" ""

reset; echo 1 > "$state/curl_exit"
run prod up
expect "never ready exits non-zero with status and last log lines" 1 "not ready after 2s.*Last 40 log lines.*fake log line" ""

reset; echo 1 > "$state/up_exit"
run prod up
expect "failed compose up exits with its code" 1 "failed to start the stack" ""

reset; printf 'nameserver 172.17.0.1\n' > "$state/resolv.conf"; echo 1 > "$state/curl_exit"
run prod up
expect "stale resolver on the app prints the recreate hint" 1 "172.17.0.1.*run.sh prod up --recreate" ""

reset
run prod up
expect "healthy stack prints the status screen" 0 "SERVICE +STATE +URL.*http://localhost:8742" ""
grep -q "devcontainer build --workspace-folder docker/workspace --image-name qlawkus-base:local" "$state/calls" \
  && echo "ok   prod up builds devcontainer base first" || { echo "FAIL prod up did not build devcontainer base"; failures=$((failures + 1)); }

reset
run image-native up --tag dev
expect "image-native pulls the dev-native image and never builds" 0 "docker-compose.image.yml.*up -d --no-build qlawkus-native.*QLAWKUS_IMAGE_TAG=dev" "--build"

reset
run image-native up --tag=dev
expect "--tag=dev sets QLAWKUS_IMAGE_TAG=dev" 0 "docker-compose.image.yml.*up -d --no-build qlawkus-native.*QLAWKUS_IMAGE_TAG=dev" "--build"

reset
run image up
expect "image defaults to the latest tag on the jvm service" 0 "docker-compose.image.yml.*up -d --no-build.*QLAWKUS_IMAGE_TAG=latest" "--build|qlawkus-native|devcontainer build"

reset
QLAWKUS_IMAGE_TAG=0.10.0 run image-native up
expect "the tag can come from the environment" 0 "QLAWKUS_IMAGE_TAG=0.10.0" ""

reset
QLAWKUS_IMAGE_TAG=0.10.0 run image-native up --tag dev
expect "--tag wins over the environment" 0 "QLAWKUS_IMAGE_TAG=dev" "QLAWKUS_IMAGE_TAG=0.10.0"

reset
run image-native up --tag "../evil"
expect "a tag with a path or space is rejected before docker runs" 1 "invalid image tag" "compose"

reset
run image-native up --tag=-bad
expect "a tag starting with a hyphen via --tag= is rejected" 1 "invalid image tag" "compose"

reset
run image-native up --tag
expect "--tag without a value is rejected" 1 "--tag needs a value" "compose"

reset
run image-native up --tag=
expect "--tag= with an empty value is rejected" 1 "--tag needs a value" "compose"

reset
run prod up --tag dev
expect "--tag outside the image modes is rejected" 1 "--tag only applies to the image modes" "compose"

reset
QLAWKUS_IMAGE_REPO="localhost:5000/org/qlawkus" run image up --tag dev
expect "valid QLAWKUS_IMAGE_REPO override succeeds" 0 "docker-compose.image.yml.*up -d --no-build.*QLAWKUS_IMAGE_TAG=dev" "--build"

reset
QLAWKUS_IMAGE_REPO="ghcr.io/org/qlawkus:latest" run image up
expect "QLAWKUS_IMAGE_REPO with a tag suffix is rejected before docker runs" 1 "invalid image repository" "compose"

reset
QLAWKUS_IMAGE_REPO="ghcr.io/bad repo" run image up
expect "QLAWKUS_IMAGE_REPO with whitespace is rejected before docker runs" 1 "invalid image repository" "compose"

reset; echo "qlawkus-qlawkus-native-1|qlawkus|qlawkus-native" > "$state/publish_8742"
run image up --tag dev --replace
expect "switching modes stops only this stack's other app container" 0 "qlawkus-qlawkus-native-1.*up -d --no-build" ""

reset; echo "qlawkus-native|none|none" > "$state/publish_8742"
run image-native up
expect "a hand-made container on 8742 is reported, not stopped" 1 "port 8742 is held by container qlawkus-native.*docker stop qlawkus-native" "compose.* up "

reset
run image-native build --tag dev
expect "build in an image mode pulls instead" 0 "pull qlawkus-native.*QLAWKUS_IMAGE_TAG=dev" "compose.* build "

reset
run image up --recreate
expect "recreate in an image mode does not build" 0 "up -d --no-build --force-recreate --no-deps qlawkus" "--build"

reset
run image-native down
expect "image-native down includes the image compose file and native profile" 0 "docker-compose.yml -f docker-compose.image.yml --profile native down" ""

reset; echo "abc123|qlawkus|" > "$state/volume_users"
run image-native up
expect "a hand-run container on the workspace volume refuses image-native up and names both ways forward" 1 "container qlawkus was started by hand.*file storage.*--replace.*--storage files" "compose.* up "

reset; echo "abc123|qlawkus|" > "$state/volume_users"
run image up --storage files
expect "--storage files does not bypass the hand-run refusal" 1 "started by hand" "compose.* up "

reset; echo "abc123|qlawkus|" > "$state/volume_users"
run image up --recreate
expect "--recreate in an image mode does not bypass the hand-run refusal" 1 "started by hand" "compose.* up "

reset; echo "def456|qlawkus-qlawkus-1|qlawkus" > "$state/volume_users"
run image up
expect "a container of this compose project on the volume is not a hand run" 0 "Stack up" "rename|--restart=no"

reset; echo "abc123|qlawkus|" > "$state/volume_users"
run prod up
expect "build modes ignore a hand-run container on the workspace volume" 0 "Stack up" "rename|--restart=no"

reset; echo "abc123|qlawkus|" > "$state/volume_users"
run image up --replace
expect "--replace backs up, stops, renames with a timestamp and disables restart of the hand run" 0 "qlawkus_workspace:/data:ro.*update --restart=no qlawkus .*stop qlawkus .*rename qlawkus qlawkus-[0-9]{8}-[0-9]{6}.*up -d --no-build" "docker (container )?rm "

reset; echo "abc123|qlawkus|" > "$state/volume_users"
run image up --storage files --replace
expect "--replace with files storage renames the hand run, then starts only the app on the same volume" 0 "rename qlawkus qlawkus-[0-9]{8}-[0-9]{6}.*docker-compose.files.yml.*up -d --no-build --no-deps qlawkus " "publish=5432|volume inspect qlawkus_pgdata"

reset
run image up --storage files
expect "--storage files starts only the app service without the postgres checks" 0 "docker-compose.files.yml.*up -d --no-build --no-deps qlawkus " "publish=5432|publish=3000|volume inspect qlawkus_pgdata|postgres"

reset
run image-native up --storage=files
expect "--storage=files on image-native starts only qlawkus-native with the profile" 0 "docker-compose.files.yml --profile native up -d --no-build --no-deps qlawkus-native " "publish=5432|volume inspect qlawkus_pgdata"

reset
run image up --storage bogus
expect "an unknown --storage value is rejected before docker runs" 1 "invalid --storage 'bogus'" "compose"

reset
run image up --storage
expect "--storage without a value is rejected" 1 "--storage needs a value" "compose"

reset
run prod up --storage files
expect "--storage outside the image modes is rejected" 1 "--storage only applies to the image modes" "compose"

reset
run bogus
expect "unknown mode fails" 1 "Unknown mode" ""

reset
run --help
expect "help exits zero" 0 "Usage: ./run.sh" ""

for file in docker-compose.yml docker-compose.local.yml; do
  if grep -q '"${POSTGRES_BIND:-127.0.0.1}:5432:5432"' "$root/$file"; then
    echo "ok   $file publishes the database on this machine only"
  else
    echo "FAIL: $file publishes the database to the network"; failures=$((failures + 1))
  fi
done

[ "$failures" = 0 ] && echo "all run.sh checks passed" || { echo "$failures run.sh check(s) failed"; exit 1; }
