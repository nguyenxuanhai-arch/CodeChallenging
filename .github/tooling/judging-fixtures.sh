#!/usr/bin/env bash
# Sourced only on a fresh backend matrix runner. Keep the no-skips report gate.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${PGPORT:-} =~ ^[0-9]+$ ]]
export PGHOST=127.0.0.1 PGUSER=postgres PGPASSWORD="$DB_PASSWORD"
export CC68_FIXTURE_PASSWORD="$DB_PASSWORD"
broker=$(docker run -d -p 127.0.0.1:56768:5672 rabbitmq:3.13.7-management)
peers=()
cleanup_judging() {
  for pid in "${peers[@]}"; do kill "$pid" 2>/dev/null || true; done
  docker rm -fv "$broker" >/dev/null
}
trap cleanup_judging EXIT
for i in {1..60}; do
  if docker exec "$broker" rabbitmq-diagnostics -q check_port_connectivity >/dev/null 2>&1 &&
      (echo >/dev/tcp/127.0.0.1/56768) 2>/dev/null; then break; fi
  sleep 2
done
docker exec "$broker" rabbitmq-diagnostics -q check_running

if [[ "$MODULE" == submission-service ]]; then
  # The relay uses a different database from the Spring/Flyway test suite.
  [[ "$PGPORT" == 56468 ]]
  for sql in backend/submission-service/src/main/resources/db/migration/V*.sql; do
    psql -X -v ON_ERROR_STOP=1 -d postgres -f "$sql"
  done
  return 0
fi

work=$(mktemp -d "$RUNNER_TEMP/judging.XXXXXXXX")
export SPRING_DATASOURCE_USERNAME="$PGUSER" SPRING_DATASOURCE_PASSWORD="$PGPASSWORD"
export SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PGPORT/judging_test"
createdb judging_test
export JUDGING_WORKER_ID=fixture
JUDGING_WORKER_SECRET=$(openssl rand -hex 24)
export JUDGING_WORKER_SECRET
export IDENTITY_JUDGING_WORKERS="$JUDGING_WORKER_ID:$JUDGING_WORKER_SECRET"
export IDENTITY_GATEWAY_SECRET="$(openssl rand -hex 24)"
export IDENTITY_USER_SECRET="$(openssl rand -hex 24)"
export IDENTITY_PROBLEM_SECRET="$(openssl rand -hex 24)"
export PROBLEM_CURSOR_SECRET="$(openssl rand -hex 24)"
export SERVER_SSL_KEY_STORE_PASSWORD="$(openssl rand -hex 16)"
export SERVER_SSL_KEY_STORE="file:$work/peer.p12"
export EUREKA_CLIENT_TLS_TRUST_STORE="$SERVER_SSL_KEY_STORE"
export EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD="$SERVER_SSL_KEY_STORE_PASSWORD"
keytool -genkeypair -alias fixture -keyalg RSA -storetype PKCS12 -keystore "$work/peer.p12" \
  -storepass:env SERVER_SSL_KEY_STORE_PASSWORD -dname CN=localhost -ext SAN=dns:localhost,ip:127.0.0.1 -validity 2

discovery='{"spring.cloud.discovery.client.simple.instances":{"auth-service":[{"uri":"https://127.0.0.1:58181"}],"submission-service":[{"uri":"https://127.0.0.1:58184"}]}}'
start_peer() {
  local service=$1 port=$2
  createdb "${service}_test"
  (cd "backend/$service-service" && sh ./mvnw -B -ntp -DskipTests package)
  SERVER_ADDRESS=127.0.0.1 SERVER_PORT="$port" SPRING_APPLICATION_JSON="$discovery" \
    SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PGPORT/${service}_test" \
    java -XX:ActiveProcessorCount=2 -Xmx256m -jar backend/"$service-service"/target/"$service-service"-*.jar \
    >"$work/$service.log" 2>&1 &
  peers+=("$!")
  for i in {1..90}; do
    if grep -q 'Started .*ServiceApplication in' "$work/$service.log"; then return 0; fi
    kill -0 "${peers[-1]}" 2>/dev/null || break
    sleep 1
  done
  echo "Failed to start $service"
  grep -E 'Caused by:|APPLICATION FAILED' "$work/$service.log" | head -5 || true
  return 1
}
start_peer auth 58181
start_peer problem 58183
start_peer submission 58184
fixtures=backend/submission-service/src/test/resources/cc68
psql -X -d problem_test -f "$fixtures/problem-fixture.sql"
CC68_FIXTURE_RUN=$(psql -X -qAt -d submission_test -f "$fixtures/submission-fixture.sql")
[[ "$CC68_FIXTURE_RUN" =~ ^[a-f0-9-]{36}$ ]]
export CC68_FIXTURE_RUN
