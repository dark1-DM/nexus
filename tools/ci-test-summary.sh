#!/usr/bin/env bash
# Adds up the surefire reports of every module and prints the totals.
# MockBukkit skips what it cannot run and Maven still says BUILD SUCCESS, so skipped tests are listed per module.
# Fails when no test ran at all (a broken test setup would otherwise look green).
set -euo pipefail

cd "$(dirname "$0")/.."
total=0; failed=0; skipped=0
printf '%-24s %7s %7s %7s\n' module tests failed skipped
for dir in */; do
  mod="${dir%/}"
  reports=("$mod"/target/surefire-reports/TEST-*.xml)
  [ -e "${reports[0]}" ] || continue
  t=0; f=0; s=0
  for xml in "${reports[@]}"; do
    line=$(grep -m1 -o '<testsuite [^>]*' "$xml")
    t=$((t + $(sed -n 's/.* tests="\([0-9]*\)".*/\1/p' <<<"$line")))
    f=$((f + $(sed -n 's/.* errors="\([0-9]*\)".*/\1/p' <<<"$line") + $(sed -n 's/.* failures="\([0-9]*\)".*/\1/p' <<<"$line")))
    s=$((s + $(sed -n 's/.* skipped="\([0-9]*\)".*/\1/p' <<<"$line")))
  done
  printf '%-24s %7d %7d %7d\n' "$mod" "$t" "$f" "$s"
  if [ "$s" -gt 0 ]; then
    echo "::notice title=Skipped tests in $mod::$s test(s) were skipped"
  fi
  total=$((total + t)); failed=$((failed + f)); skipped=$((skipped + s))
done
printf '%-24s %7d %7d %7d\n' TOTAL "$total" "$failed" "$skipped"
if [ "$total" -eq 0 ]; then
  echo "::error::No tests were executed"
  exit 1
fi
