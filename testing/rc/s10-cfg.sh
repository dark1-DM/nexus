#!/bin/bash
# quick timings for the live suites; run after s10-fresh.sh, then restart
P=/root/testserver/plugins
sed -i 's/^owner-only-seconds:.*/owner-only-seconds: 40/;s/^expire-seconds:.*/expire-seconds: 90/' $P/NexusGraves/config.yml
sed -i 's/^  min-playtime-hours:.*/  min-playtime-hours: 0/' $P/NexusMentors/config.yml
sed -i 's/^  countdown-seconds:.*/  countdown-seconds: 3/;s/^  request-gap-seconds:.*/  request-gap-seconds: 0/' $P/NexusDuels/config.yml
sed -i 's/^  cooldown-seconds:.*/  cooldown-seconds: 0/' $P/NexusRelationships/config.yml
sed -i "s/^  require-different-address:.*/  require-different-address: false/" $P/NexusDuels/config.yml
/root/testing/srv.sh stop >/dev/null; /root/testing/srv.sh start >/dev/null
/root/testing/srv.sh cmd "gamerule mob_griefing false" "gamerule random_tick_speed 0" "time set day" "gamerule advance_time false" "setworldspawn 0 120 0" "difficulty normal" "gamerule immediate_respawn true" >/dev/null
