#!/bin/bash
# the combat plugin's newbie protection stops all damage for 30 minutes; the live suite needs real kills
export NEXUS_TEST_STATE=/tmp/nexus-test-state
P=/root/testserver/plugins
sed -i 's/^  minutes: 30/  minutes: 0/' $P/NexusCombat/config.yml
/root/testing/srv.sh stop >/dev/null; /root/testing/srv.sh start >/dev/null
/root/testing/srv.sh cmd "gamerule mob_griefing false" "time set day" "gamerule advance_time false" "setworldspawn 0 120 0" "gamerule immediate_respawn true" "forceload add 0 0" "fill -8 119 -8 8 119 8 stone" >/dev/null
