#!/bin/bash
# Full live regression: every suite from a fresh state, in an order where each one's setup doesn't upset the next.
# Results: results-*.json here and in ../bedrock; a summary in regression-summary.txt.
D=$(cd "$(dirname "$0")" && pwd); cd "$D"
P=/home/user/testserver/plugins
LOG=$D/regression.log; : > $LOG
ready() { until grep -q 'For help, type "help"' /home/user/testserver/server.out; do sleep 2; done; sleep 3; }
origins_on_join() { sed -i "s/^\(  open-on-join:\) .*/\1 $1/" $P/NexusOrigins/config.yml; }
provider() { sed -i "s/^provider: .*/provider: $1/" $P/NexusEconomy/config.yml; }
run() { echo "== $1" | tee -a $LOG; timeout 900 node "$@" 2>&1 | grep -E "PASS|FAIL|CRASH|==" >> $LOG; tail -1 $LOG; }
restart() { ./srv.sh stop >/dev/null; "$@"; ./srv.sh start >/dev/null; ready; }

provider auto; origins_on_join false
./reset.sh >/dev/null 2>&1; ready
for s in a1 a2 a3 a4 a6; do run $s.js; done
restart provider nexus; run a5.js; provider auto
./reset.sh >/dev/null 2>&1; ready; run a8.js
./reset.sh >/dev/null 2>&1; ready; python3 a7-setup.py >/dev/null; run a7.js
./reset.sh >/dev/null 2>&1; ready; restart python3 a9-setup.py; run a9.js
./reset.sh >/dev/null 2>&1; ready; run s1.js
./reset.sh >/dev/null 2>&1; ready; (cd ../bedrock && run b1.js)
./reset.sh >/dev/null 2>&1; ready; restart python3 p1-setup.py; run p1.js 40 180
origins_on_join false
grep -E "^== |passed" $LOG > regression-summary.txt
echo DONE >> $LOG
