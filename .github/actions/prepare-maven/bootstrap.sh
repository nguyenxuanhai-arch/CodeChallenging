#!/usr/bin/env bash
set -euo pipefail
for attempt in 1 2 3; do
  if output=$(sh ./mvnw --version 2>&1); then
    printf '%s\n' "$output"
    exit 0
  fi
  printf '%s\n' "$output" >&2
  if [[ $attempt == 3 || $output != *"Failed to fetch "* ]]; then
    exit 1
  fi
  sleep "$((attempt * 5))"
done
