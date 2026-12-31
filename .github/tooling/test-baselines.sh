#!/usr/bin/env bash
# Run on full-history CI checkouts. Migration tests use only the job's disposable Postgres.
set -euo pipefail
first=cdad46652aa1636d9822ff6866124f59c108e760
supported=38ad7ce36d08a55c252066c37dd2567681448ee1
work=$(mktemp -d "${RUNNER_TEMP:-/tmp}/baseline.XXXXXXXX")
tooling=.github/tooling

case "$1" in
  contracts)
    run() {
      CONTRACT_BASE="$1" node --test "$tooling/check-contracts.test.mjs" > "$work/log" 2>&1
    }
    run "$first" || { cat "$work/log"; exit 1; }
    grep -F "First release: no backend/contracts" "$work/log"
    grep -F "Every contract in the checkout" "$work/log"
    run "$supported" || { cat "$work/log"; exit 1; }
    grep -F "Keep supported operations, version and event fixtures" "$work/log"
    # HTTP existed here, but event fixtures were not yet committed.
    if run 7286d32ade0fa49f507a17e11f57e13dc339c0e7; then exit 1; fi
    grep -F "backend/contracts/fixtures/events-v1.json" "$work/log" > /dev/null
    if run 0000000000000000000000000000000000000000; then exit 1; fi
    echo "Contracts: first release, replay, incomplete and unknown baselines passed"
    ;;
  migration)
    # Avoid a second Flyway suite for unrelated application changes.
    if [[ -n ${MIGRATION_BASE:-} ]] && git diff --quiet "$MIGRATION_BASE" HEAD -- \
      "$tooling/migration.sh" "$tooling/Migrate.java" "$tooling/test-baselines.sh" .github/workflows/repository-checks.yml; then
      exit 0
    fi
    other=$first
    expected="fresh revalidation"
    if [[ ${MIGRATION_BASE:-} == "$first" ]]; then
      other=$supported
      expected=upgrade
    fi
    MIGRATION_BASE="$other" bash "$tooling/migration.sh" | tee "$work/log"
    for domain in auth user; do
      grep -F "$domain: fresh, $expected, restore, checksum rejection and valid addition passed" "$work/log"
    done
    # Historical baselines predate the Problem, Submission and Judging migrations.
    grep -F "judging: fresh, fresh revalidation, restore, checksum rejection and valid addition passed" "$work/log"
    grep -F "submission: fresh, fresh revalidation, restore, checksum rejection and valid addition passed" "$work/log"
    grep -F "problem: fresh, fresh revalidation, restore, checksum rejection and valid addition passed" "$work/log"
    # An existing but incomplete directory must never become a fresh-only run.
    repo="$work/repo"
    git init -q "$repo"
    path=backend/auth-service/src/main/resources/db/migration
    mkdir -p "$repo/$path"
    touch "$repo/$path/V2__fixture.sql"
    git -C "$repo" add "$path"
    git -C "$repo" -c user.name=Fixture -c user.email=fixture@example.invalid commit --no-gpg-sign -qm fixture
    partial=$(git -C "$repo" rev-parse HEAD)
    if GIT_DIR="$repo/.git" MIGRATION_BASE="$partial" bash "$tooling/migration.sh" > "$work/partial" 2>&1; then exit 1; fi
    grep -F "auth: invalid V1 in baseline" "$work/partial"
    if MIGRATION_BASE=0000000000000000000000000000000000000000 bash "$tooling/migration.sh" > "$work/unknown" 2>&1; then exit 1; fi
    echo "Migration: incomplete and unknown baselines rejected"
    ;;
  *) exit 2 ;;
esac
