#!/bin/bash
# Three rounds of kill -9 during a forge upgrade, then one for the class XP. Run after s13-prep.sh.
cd "$(dirname "$0")"
# every step succeeds, so item level, money and materials can be compared exactly
./srv.sh stop >/dev/null 2>&1; sleep 2
sed -i "s/^  chances: \[.*\]/  chances: [100, 100, 100, 100, 100, 100, 100, 100, 100, 100]/" /home/user/testserver/plugins/NexusForge/config.yml
./srv.sh start | tail -1; ./srv.sh cmd "whitelist off" >/dev/null; sleep 5
for r in 1 2 3 4 5 6; do
  node s13.js crash-pre $r 2>&1 | grep -E "^round|FATAL"
  ./srv.sh stop >/dev/null 2>&1; sleep 2
  ./srv.sh start | tail -1; ./srv.sh cmd "whitelist off" >/dev/null; sleep 12
  node s13.js crash-post $r 2>&1 | grep -E "^round|^FAIL|^PASS|FATAL"
done
node s13.js crashc-pre 2>&1 | grep -E "^class|FATAL"
./srv.sh stop >/dev/null 2>&1; sleep 2
./srv.sh start | tail -1; ./srv.sh cmd "whitelist off" >/dev/null; sleep 12
node s13.js crashc-post 2>&1 | grep -E "^class|^FAIL|^PASS|FATAL"
