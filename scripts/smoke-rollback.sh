#!/usr/bin/env bash
# Migrates the three databases with a new image, then boots the previous published release on them with
# Flyway told to ignore the migrations it does not know, which is how an owner rolls a release back.
# Usage: scripts/smoke-rollback.sh <new-image> [previous-image]
#   previous-image defaults to the `latest` tag of the new image's repository, or `latest-native` when
#   the new tag says -native, so one command checks both packagings.
# Tuning, all optional: SMOKE_PORT (host port, 8744), SMOKE_NAME_PREFIX (container, network names,
# qlawkus-rollback), SMOKE_HEALTH_ATTEMPTS (wait for a port, 45), SMOKE_PAUSE (seconds, 2),
# SMOKE_PG_IMAGE (the PostgreSQL image of docker-compose.yml), SMOKE_BREAK_SQL (statements run on the
# default database between the two boots) and SMOKE_OLD_ARGS (extra `docker run` arguments for the
# previous release only). The last two prove the check fails:
#   SMOKE_BREAK_SQL="drop table chat_message" or, without the ignore settings,
#   SMOKE_BREAK_SQL="insert into flyway_schema_history ... version 99" SMOKE_OLD_ARGS="-e QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS=false".
# SMOKE_OLD_ARGS is split on whitespace, so a value containing a space cannot be passed through it.
#
# The rule behind it: a release only adds (tables, columns with defaults, relaxed constraints). Renames and
# drops wait for the following release, so the previous one keeps working on the newer schema.
set -euo pipefail

new="${1:?usage: smoke-rollback.sh <new-image> [previous-image]}"
previous="${2:-}"
port="${SMOKE_PORT:-8744}"
prefix="${SMOKE_NAME_PREFIX:-qlawkus-rollback}"
health_attempts="${SMOKE_HEALTH_ATTEMPTS:-45}"
pause="${SMOKE_PAUSE:-2}"
pg_image="${SMOKE_PG_IMAGE:-pgvector/pgvector:1.0.0-pg19-bookworm}"
break_sql="${SMOKE_BREAK_SQL:-}"
old_args="${SMOKE_OLD_ARGS:-}"
base="http://localhost:${port}"
container="${prefix}-app"
postgres="${prefix}-pg"
network="${prefix}-net"
databases="qlawkus qlawkus_google_auth qlawkus_brag"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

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

evidence() {
  local status=$?
  trap - EXIT
  if [ "${status}" -ne 0 ]; then
    echo "rollback smoke failed with status ${status}; the container and its last 200 log lines:" >&2
    docker ps -a --filter "name=${prefix}" >&2 || true
    docker logs --tail 200 "${container}" 2>&1 >&2 || true
  fi
  docker rm -f "${container}" "${postgres}" > /dev/null 2>&1 || true
  docker network rm "${network}" > /dev/null 2>&1 || true
  if [ "${own_work}" = "true" ]; then
    rm -rf "${work}"
  fi
  exit "${status}"
}
trap evidence EXIT

fail() { echo "FAIL: $1" >&2; exit 1; }
ok() { echo "ok:   $1"; }

running() { [ "$(docker inspect -f '{{.State.Running}}' "${container}" 2>/dev/null)" = "true" ]; }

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

sql() { docker exec "${postgres}" psql -U qlawkus -d "$1" -Atc "$2"; }

history() {
  local db
  for db in ${databases}; do
    echo "${db} $(sql "${db}" "select count(*) from flyway_schema_history")"
  done
}

# thrillhousebot:allow-secret (the default database login of docker-compose.yml, for a throwaway container)
start() {
  local image="$1"
  shift
  docker rm -f "${container}" > /dev/null 2>&1 || true
  # shellcheck disable=SC2086
  docker run -d --name "${container}" --network "${network}" -p "${port}:8080" \
    -e QLAWKUS_COGNITION_BACKEND=hybrid \
    -e "QUARKUS_DATASOURCE_JDBC_URL=jdbc:postgresql://${postgres}:5432/qlawkus" \
    -e QUARKUS_DATASOURCE_USERNAME=qlawkus -e QUARKUS_DATASOURCE_PASSWORD=qlawkus \
    -e "QUARKUS_DATASOURCE_GOOGLE_AUTH_JDBC_URL=jdbc:postgresql://${postgres}:5432/qlawkus_google_auth" \
    -e QUARKUS_DATASOURCE_GOOGLE_AUTH_USERNAME=qlawkus -e QUARKUS_DATASOURCE_GOOGLE_AUTH_PASSWORD=qlawkus \
    -e "QUARKUS_DATASOURCE_BRAG_JDBC_URL=jdbc:postgresql://${postgres}:5432/qlawkus_brag" \
    -e QUARKUS_DATASOURCE_BRAG_USERNAME=qlawkus -e QUARKUS_DATASOURCE_BRAG_PASSWORD=qlawkus \
    "$@" "${image}" > /dev/null
}

if ! docker image inspect "${previous}" > /dev/null 2>&1; then
  docker pull "${previous}" > /dev/null
fi
echo "rollback ${new} -> ${previous}"

docker network create "${network}" > /dev/null
# thrillhousebot:allow-secret (the default database login of docker-compose.yml, for a throwaway container)
docker run -d --name "${postgres}" --network "${network}" \
  -e POSTGRES_DB=qlawkus -e POSTGRES_USER=qlawkus -e POSTGRES_PASSWORD=qlawkus \
  -v "${repo_root}/docker/postgres-init:/docker-entrypoint-initdb.d:ro" "${pg_image}" > /dev/null
for _ in $(seq 1 60); do
  if docker logs "${postgres}" 2>&1 | grep -q "init process complete" \
    && docker exec "${postgres}" pg_isready -U qlawkus -d qlawkus_brag > /dev/null 2>&1; then break; fi
  sleep "${pause}"
done
docker exec "${postgres}" pg_isready -U qlawkus -d qlawkus_brag > /dev/null || fail "PostgreSQL did not come up"

start "${new}"
wait_for_live || fail "the new image did not boot on an empty database"
curl -fs -o /dev/null "${base}/q/health/ready" || fail "the new image is not ready on an empty database"
ok "the new image migrated the three databases"
docker rm -f "${container}" > /dev/null
echo "$(history)" | while read -r db count; do
  [ "${count}" -gt 0 ] || fail "${db} holds no applied migration after the new image booted"
done

if [ -n "${break_sql}" ]; then
  sql qlawkus "${break_sql}" > /dev/null
fi
migrated="$(history)"

# shellcheck disable=SC2086
start "${previous}" \
  -e QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS=true \
  -e QUARKUS_FLYWAY__GOOGLE_AUTH__IGNORE_FUTURE_MIGRATIONS=true \
  -e QUARKUS_FLYWAY__BRAG__IGNORE_FUTURE_MIGRATIONS=true \
  ${old_args}
wait_for_live || fail "the previous release did not boot on the schema of the new image"
curl -fs -o /dev/null "${base}/q/health/ready" || fail "the previous release is not ready on the schema of the new image"
ok "the previous release booted and is ready on the migrated schema"

after="$(history)"
while read -r db count; do
  [ "$(echo "${after}" | awk -v db="${db}" '$1 == db { print $2 }')" = "${count}" ] \
    || fail "the previous release changed the Flyway history of ${db}"
done <<< "${migrated}"
ok "the Flyway history is unchanged"

docker logs "${container}" > "${work}/app.log" 2>&1
grep -q '"level":"' "${work}/app.log" || fail "the agent log has no JSON level field, so its errors cannot be checked"
if grep -E '"level":"(ERROR|SEVERE)"' "${work}/app.log" | grep -E -i 'flyway|migrat|relation|column|sql|datasource' > "${work}/errors.log"; then
  cat "${work}/errors.log" >&2
  fail "the previous release logged an error about the database"
fi
ok "no database error in the previous release's log"
echo "rollback smoke passed"
