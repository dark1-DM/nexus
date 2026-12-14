#!/bin/bash
export NEXUS_TEST_STATE=/tmp/nexus-test-state
cd /root/testing
./s11-fresh.sh >/dev/null 2>&1; ./s10-cfg.sh
node s10-a.js > rc-s10-a.log 2>&1
node s10-a2.js > rc-s10-a2.log 2>&1
./s11-fresh.sh >/dev/null 2>&1; ./s10-cfg.sh
node s10-b.js > rc-s10-b.log 2>&1
node s10-c.js > rc-s10-c.log 2>&1
./s11-fresh.sh >/dev/null 2>&1
node hub.js > rc-hub.log 2>&1
echo finished > chain1.done
