#!/usr/bin/env bash
# Run only against the disposable CI PostgreSQL service.
set -euo pipefail
: "${PGPORT:?}" "${PGPASSWORD:?}"
export PGHOST=127.0.0.1 PGUSER=postgres
for domain in auth user; do
  directory="backend/$domain-service/src/main/resources/db/migration"
  mapfile -t scripts < <(find "$directory" -name 'V*__*.sql' | sort -V)
  (( ${#scripts[@]} > 0 ))
  for mode in fresh upgrade; do
    export PGDATABASE="${domain}_$mode"
    createdb "$PGDATABASE"
    sql() { psql -X -v ON_ERROR_STOP=1 "$@"; }
    sql -c "CREATE SCHEMA ${domain}_v1"
    export PGOPTIONS="-c search_path=${domain}_v1,public"
    for i in "${!scripts[@]}"; do
      sql -1 -f "${scripts[i]}"
      if [[ $mode == upgrade && $i == 0 ]]; then
        if [[ $domain == auth ]]; then
          sql -c "INSERT INTO account(state,email_key) VALUES ('ACTIVE','fixture@example.invalid')"
          query="SELECT count(*) FROM account WHERE email_key='fixture@example.invalid' AND state='ACTIVE'"
        else
          sql -c "INSERT INTO profile(user_id,display_name) VALUES(gen_random_uuid(),'fixture')"
          query="SELECT count(*) FROM profile WHERE display_name='fixture'"
        fi
      fi
    done
    if [[ $mode == upgrade ]]; then
      [[ $(sql -Atc "$query") == 1 ]]
      pg_dump -Fc > "$RUNNER_TEMP/$domain.dump"
      createdb "${domain}_restore"
      pg_restore -e -d "${domain}_restore" "$RUNNER_TEMP/$domain.dump"
      [[ $(sql -d "${domain}_restore" -Atc "$query") == 1 ]]
    fi
    unset PGOPTIONS
  done
done
