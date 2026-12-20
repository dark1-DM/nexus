#!/bin/bash
# Two servers (alpha :25599, beta :25600) on one MariaDB database, then the multi-server suite.
export NEXUS_TEST_STATE=/tmp/nexus-test-state
D=/root/testing; T2=/root/testserver2
$D/srv2.sh stop >/dev/null 2>&1
$D/s11-fresh.sh >/dev/null 2>&1
$D/srv.sh stop >/dev/null 2>&1
sed -i 's/^\(\s*pay-cooldown[a-z-]*:\).*/\1 0/;s/^\(\s*cooldown-seconds:\).*/\1 0/' /root/testserver/plugins/NexusEconomy/config.yml
sed -i 's/commands: {count: 12, seconds: 5}/commands: {count: 1000, seconds: 5}/' /root/testserver/plugins/NexusAntiExploit/config.yml
$D/srv.sh start >/dev/null
$D/srv.sh cmd "whitelist off" "gamerule mob_griefing false" "time set day" "gamerule advance_time false" "difficulty peaceful" >/dev/null
rm -rf $T2; mkdir -p $T2; cp /root/testserver/paper.jar /root/testserver/eula.txt $T2/
sed 's/25599/25600/' /root/testserver/server.properties > $T2/server.properties
rsync -a --exclude '*.db' --exclude '*.sqlite' /root/testserver/plugins/ $T2/plugins/
python3 $D/s11-net.py beta $T2
NEXUS_TEST_STATE=/tmp/nexus-test-state2 $D/srv2.sh start >/dev/null
NEXUS_TEST_STATE=/tmp/nexus-test-state2 $D/srv2.sh cmd "whitelist off" "difficulty peaceful" "gamerule advance_time false" >/dev/null
cd $D; rm -f results-multi-s8.json
node s11-multi.js > s11-multi.log 2>&1
echo finished > s11-multi.done
