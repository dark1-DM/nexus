#!/bin/bash
export NEXUS_TEST_STATE=/tmp/nexus-test-state
cd /root/testing
./s11-fresh.sh >/dev/null 2>&1
node hub.js > rc-hub2.log 2>&1
./s11-fresh.sh >/dev/null 2>&1
node s11-load.js 40 300 > rc-load.log 2>&1
./srv.sh stop >/dev/null 2>&1
./s11-multi-run.sh
echo finished > chain2.done
