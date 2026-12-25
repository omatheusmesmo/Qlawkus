#!/usr/bin/env bash
# Resolve a real Compose project, but use a fake Docker CLI for all database and volume operations.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin" "$work/scripts"
cp "$root"/{run.sh,docker-compose.yml} "$work"
cp "$root/scripts/migrate-postgres.sh" "$work/scripts/"
cp -r "$root/docker" "$work/"
cd "$work"
unset POSTGRES_USER POSTGRES_PASSWORD POSTGRES_DB OLD_VOLUME NEW_VOLUME
export REAL_DOCKER="$(command -v docker)" DUMP_DIR="$work/dump"
cat > .env <<'ENV'
LLM_API_KEY=dummy
POSTGRES_DB=example_db
POSTGRES_USER=example_user
POSTGRES_PASSWORD='example #= $literal'
ENV

cat > bin/docker <<'SHIM'
#!/usr/bin/env bash
set -eu
if [[ "$*" == *"$EXPECTED"* ]]; then
  echo "Password passed on Docker command line" >&2
  exit 1
fi
case "$1 $2" in
  "compose "*)
    [[ " $* " == *" config "* ]] || exit 1
    exec "$REAL_DOCKER" "$@" ;;
  "volume inspect") [[ "$3" = qlawkus_pgdata ]] ;;
  "run --rm") echo 17 ;;
  "run -d")
    if [[ "$*" == *qlawkus-pg-migrate-new-* ]]; then
      [[ "${POSTGRES_PASSWORD:-}" = "$EXPECTED" && "$*" == *"POSTGRES_USER=example_user"* && "$*" == *"-e POSTGRES_PASSWORD "* ]] \
        || { echo "wrong credentials for target" >&2; exit 1; }
    fi ;;
  "exec "*)
    case "$*" in
      *"select datname"*) echo example_db ;;
      *"pg_dump"*) echo dump ;;
      *"pg_restore"*) cat >/dev/null ;;
      *"information_schema.tables"*) echo example=1 ;;
      *"select 1 from pg_database"*) echo 1 ;;
      *"psql -h "*)
        [[ "$PGPASSWORD" = "$EXPECTED" && "$POSTGRES_DB" = example_db ]] || exit 1
        touch "$DUMP_DIR/login"
        exit "${LOGIN_EXIT:-0}" ;;
    esac ;;
esac
SHIM
chmod +x bin/docker
export PATH="$work/bin:$PATH"
export EXPECTED='example #= $literal'
./run.sh migrate-postgres > log
test -f "$DUMP_DIR/login"
if grep -Fq "$EXPECTED" log; then
  echo "Password appeared in migration log" >&2
  exit 1
fi

export EXPECTED='override = #$' POSTGRES_PASSWORD='override = #$'
./run.sh migrate-postgres > log
if LOGIN_EXIT=1 ./run.sh migrate-postgres > log 2>&1; then
  echo 'Migration reported success despite a rejected login' >&2
  exit 1
fi
grep -q 'login failed' log
unset POSTGRES_PASSWORD
printf "POSTGRES_PASSWORD='line one\nline two'\n" >>.env
if ./run.sh migrate-postgres > log 2>&1 || grep -q 'dumping' log; then
  echo 'Migration used a truncated password' >&2
  exit 1
fi
grep -q 'settings differ' log
echo 'ok: Compose credentials, shell override, failed login and multiline password'
