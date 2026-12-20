#!/usr/bin/env bash
# Every <module> in the parent pom must have produced a jar in its target folder.
set -euo pipefail

cd "$(dirname "$0")/.."
missing=0
count=0
for mod in $(sed -n 's/.*<module>\(.*\)<\/module>.*/\1/p' pom.xml); do
  count=$((count + 1))
  if ! ls "$mod"/target/*.jar 2>/dev/null | grep -v -e '-sources' -e 'original-' -q; then
    echo "::error::$mod did not produce a jar"
    missing=$((missing + 1))
  fi
done
echo "$count modules checked, $missing without a jar"
[ "$missing" -eq 0 ]
