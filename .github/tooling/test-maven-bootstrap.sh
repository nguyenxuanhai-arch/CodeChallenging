#!/usr/bin/env bash
set -euo pipefail
script="$PWD/.github/actions/prepare-maven/bootstrap.sh"
cd "$(mktemp -d)"
cat > mvnw <<'EOF'
test "$1" = --version || exit 2
echo attempt >> attempts
if [ "$(wc -l < attempts)" -le "$FAILURES" ]; then
  echo "$MESSAGE" >&2
  exit 1
fi
EOF
sleep() { :; }
export -f sleep
check() {
  : > attempts
  local status=0
  FAILURES="$1" MESSAGE="$2" bash "$script" || status=$?
  [[ $status == "$3" && $(wc -l < attempts) == "$4" ]]
}
check 0 "" 0 1
check 2 "wget: Failed to fetch distribution" 0 3
check 3 "curl: Failed to fetch distribution" 1 3
check 1 "checksum mismatch" 1 1
