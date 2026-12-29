#!/usr/bin/env bash
# Runs DatabaseIntegrationTest against real PostgreSQL, CockroachDB, MySQL, SQL Server and Oracle
# containers, then removes them. SQLite always runs (in memory). Snowflake has no local server.
#
#   scripts/run-integration.sh                  # every database
#   scripts/run-integration.sh postgres mysql   # just these
#
# Needs docker or podman, about 4 GB of free memory for SQL Server + Oracle, and network access to
# Docker Hub and mcr.microsoft.com. Set CONTAINER=podman to force podman.
set -euo pipefail

cd "$(dirname "$0")/.."
ENGINE="${CONTAINER:-$(command -v docker >/dev/null 2>&1 && echo docker || echo podman)}"
DBS=("$@")
[ ${#DBS[@]} -eq 0 ] && DBS=(postgres cockroach mysql mssql oracle)
PASSWORD='Sfq_Test_Passw0rd'
PROPS=()
STARTED=()

cleanup() {
  for name in "${STARTED[@]}"; do "$ENGINE" rm -f "$name" >/dev/null 2>&1 || true; done
}
trap cleanup EXIT

wait_for() { # name, check command...
  local name=$1; shift
  for _ in $(seq 1 120); do
    if "$@" >/dev/null 2>&1; then echo "$name is ready"; return 0; fi
    sleep 2
  done
  echo "$name did not start in time" >&2
  "$ENGINE" logs "$name" | tail -20 >&2
  return 1
}

for db in "${DBS[@]}"; do
  name="sfq-it-$db"
  "$ENGINE" rm -f "$name" >/dev/null 2>&1 || true
  case "$db" in
    postgres)
      "$ENGINE" run -d --name "$name" -e POSTGRES_PASSWORD="$PASSWORD" -p 55432:5432 docker.io/library/postgres:17-alpine
      STARTED+=("$name")
      wait_for "$name" "$ENGINE" exec "$name" pg_isready -U postgres
      PROPS+=("-Dsfq.it.postgres.url=jdbc:postgresql://localhost:55432/postgres?user=postgres&password=$PASSWORD&stringtype=unspecified")
      ;;
    cockroach)
      "$ENGINE" run -d --name "$name" -p 56257:26257 docker.io/cockroachdb/cockroach:latest-v25.2 start-single-node --insecure
      STARTED+=("$name")
      wait_for "$name" "$ENGINE" exec "$name" ./cockroach sql --insecure -e "SELECT 1"
      PROPS+=("-Dsfq.it.cockroach.url=jdbc:postgresql://localhost:56257/defaultdb?user=root&sslmode=disable&stringtype=unspecified")
      ;;
    mysql)
      "$ENGINE" run -d --name "$name" -e MYSQL_ROOT_PASSWORD="$PASSWORD" -e MYSQL_DATABASE=sfq -p 53306:3306 docker.io/library/mysql:8.4
      STARTED+=("$name")
      wait_for "$name" "$ENGINE" exec "$name" mysql -uroot -p"$PASSWORD" -e "SELECT 1" sfq
      PROPS+=("-Dsfq.it.mysql.url=jdbc:mysql://localhost:53306/sfq?user=root&password=$PASSWORD&allowPublicKeyRetrieval=true&useSSL=false")
      ;;
    mssql)
      "$ENGINE" run -d --name "$name" -e ACCEPT_EULA=Y -e MSSQL_SA_PASSWORD="$PASSWORD" -p 51433:1433 mcr.microsoft.com/mssql/server:2022-latest
      STARTED+=("$name")
      wait_for "$name" "$ENGINE" exec "$name" /opt/mssql-tools18/bin/sqlcmd -C -S localhost -U sa -P "$PASSWORD" -Q "SELECT 1"
      PROPS+=("-Dsfq.it.mssql.url=jdbc:sqlserver://localhost:51433;user=sa;password=$PASSWORD;encrypt=false;trustServerCertificate=true")
      ;;
    oracle)
      # Oracle XE 21c: older than 23ai, so it also checks that nothing needs 23ai-only syntax.
      "$ENGINE" run -d --name "$name" -e ORACLE_PASSWORD="$PASSWORD" -p 51521:1521 docker.io/gvenzl/oracle-xe:21-slim-faststart
      STARTED+=("$name")
      wait_for "$name" "$ENGINE" exec "$name" healthcheck.sh
      PROPS+=("-Dsfq.it.oracle.url=jdbc:oracle:thin:system/$PASSWORD@//localhost:51521/XEPDB1")
      ;;
    *)
      echo "Unknown database: $db (expected postgres, cockroach, mysql, mssql or oracle)" >&2
      exit 2
      ;;
  esac
done

mvn test -Pintegration -Dtest=DatabaseIntegrationTest "${PROPS[@]}"
