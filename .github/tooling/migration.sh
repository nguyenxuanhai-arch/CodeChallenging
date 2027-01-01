#!/usr/bin/env bash
# Only for the disposable PostgreSQL service. Never reuse an existing database.
set -euo pipefail
: "${PGPORT:?}" "${PGPASSWORD:?}" "${RUNNER_TEMP:?}"
export PGHOST=127.0.0.1 PGUSER=postgres
work=$(mktemp -d "$RUNNER_TEMP/migrations.XXXXXXXX")
# Manual runs have no event base. Use the known pre-CC-124 schema in that case.
base=${MIGRATION_BASE:-38ad7ce36d08a55c252066c37dd2567681448ee1}
[[ $base =~ ^[0-9a-f]{40}$ ]]
git rev-parse --verify "$base^{commit}"
sql() { psql -X -v ON_ERROR_STOP=1 "$@"; }
migrate() {
  java -cp "$libs/*" .github/tooling/Migrate.java "$1" "$schema" "$2"
}

for domain in auth user problem submission judging learning; do
  service="backend/$domain-service"
  directory="$service/src/main/resources/db/migration"
  schema="${domain}_v1"
  libs="$work/$domain-libs"
  entry=$(git ls-tree "$base" -- "$directory")
  if [[ -n $entry ]]; then
    git archive "$base" "$directory" | tar -x -C "$work"
    previous="$work/$directory"
    initial=("$previous"/V1__*.sql)
    [[ ${#initial[@]} == 1 && -f ${initial[0]} ]] ||
      { echo "$domain: invalid V1 in baseline $base" >&2; exit 1; }
  fi
  (cd "$service" && sh ./mvnw -B -ntp dependency:copy-dependencies \
    -DincludeScope=runtime "-DoutputDirectory=$libs")
  export PGDATABASE="${domain}_fresh_${base:0:12}"
  createdb "$PGDATABASE"
  migrate "$PGDATABASE" "$directory"
  if [[ -n $entry ]]; then
    export PGDATABASE="${domain}_upgrade_${base:0:12}"
    createdb "$PGDATABASE"
    migrate "$PGDATABASE" "$previous"
    mode="upgrade"
  else
    echo "$domain: first release, no $directory at $base; upgrade not applicable"
    mode="fresh revalidation"
  fi
  if [[ $domain == auth ]]; then
    sql -c "INSERT INTO auth_v1.account(state,email_key) VALUES ('ACTIVE','fixture@example.invalid')"
    query="SELECT count(*) FROM auth_v1.account WHERE email_key='fixture@example.invalid' AND state='ACTIVE'"
  elif [[ $domain == user ]]; then
    sql -c "INSERT INTO user_v1.profile(user_id,display_name) VALUES(gen_random_uuid(),'fixture')"
    query="SELECT count(*) FROM user_v1.profile WHERE display_name='fixture'"
  elif [[ $domain == judging ]]; then
    sql -c "INSERT INTO judging_v1.judging_delivery(event_id,fingerprint,run_id,receipt_id,config_id,worker_id,claim_id,state)
      VALUES ('cc68-event','fixture','run','receipt','config','worker',gen_random_uuid(),'PENDING')"
    query="SELECT count(*) FROM judging_v1.judging_delivery WHERE event_id='cc68-event' AND state='PENDING'"
  elif [[ $domain == learning ]]; then
    sql -c "INSERT INTO learning_v1.learning_class(title,created_by) VALUES('fixture',gen_random_uuid())"
    query="SELECT count(*) FROM learning_v1.learning_class WHERE title='fixture' AND state='ACTIVE'"
  elif [[ $domain == submission ]]; then
    sql -c "INSERT INTO submission_v1.submission_request
      (operation_id,user_id,request_key,fingerprint,receipt_id,state)
      VALUES (gen_random_uuid(),gen_random_uuid(),'cc67-fixture','fixture',gen_random_uuid(),'REGISTERING')"
    query="SELECT count(*) FROM submission_v1.submission_request
      WHERE request_key='cc67-fixture' AND fingerprint='fixture' AND state='REGISTERING'"
  else
    sql -c "INSERT INTO problem_v1.problem(problem_id,slug,visibility,state) VALUES('sample','sample','PUBLIC','DRAFT')"
    query="SELECT count(*) FROM problem_v1.problem WHERE problem_id='sample' AND slug='sample' AND visibility='PUBLIC' AND state='DRAFT'"
  fi

  # Upgrade an existing schema or revalidate the fresh install with seeded data.
  migrate "$PGDATABASE" "$directory"
  [[ $(sql -Atc "$query") == 1 ]]
  pg_dump -Fc > "$work/$domain.dump"
  restored="${domain}_restore_${base:0:12}"
  createdb "$restored"
  pg_restore -e -d "$restored" "$work/$domain.dump"
  [[ $(sql -d "$restored" -Atc "$query") == 1 ]]

  # Exercise both directions on the restored copy, preserving the actual upgrade.
  probe="$work/$domain-probe"
  cp -R "$directory" "$probe"
  v1=("$probe"/V1__*.sql)
  [[ ${#v1[@]} == 1 && -f ${v1[0]} ]]
  printf '\n-- checksum regression\n' >> "${v1[0]}"
  if migrate "$restored" "$probe" > "$work/$domain.log" 2>&1; then
    echo "Unexpected success after editing an applied migration" >&2
    exit 1
  fi
  grep -F 'Migration checksum mismatch for migration version 1' "$work/$domain.log" ||
    { cat "$work/$domain.log" >&2; exit 1; }
  cp "$directory/$(basename "${v1[0]}")" "$probe/"
  echo 'CREATE TABLE cc124_probe (id integer PRIMARY KEY);' > "$probe/V999999__probe.sql"
  migrate "$restored" "$probe"
  [[ $(sql -d "$restored" -Atc "SELECT count(*) FROM $schema.cc124_probe") == 0 ]]
  [[ $(sql -d "$restored" -Atc "$query") == 1 ]]
  echo "$domain: fresh, $mode, restore, checksum rejection and valid addition passed"
done
