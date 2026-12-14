#!/bin/bash
# Fresh database, every Nexus jar, MariaDB storage, quiet game rules and a stone platform at spawn.
D=/root/testing
$D/s11-prep.sh >/dev/null 2>&1
$D/srv.sh start >/dev/null; $D/srv.sh stop >/dev/null
python3 - <<'PY'
import re
p='/root/testserver/plugins/NexusCore/config.yml'
s=open(p).read()
s=s.replace("  type: sqlite","  type: mysql",1)
s=re.sub(r'(  mysql:\n(?:    .*\n)*?    username: )"root"',r'\1"nexus"',s)
s=re.sub(r'(    password: )""',r'\1"nexus"',s,count=1)
open(p,'w').write(s)
PY
python3 /root/testing/s11-net.py alpha /root/testserver
sed -i 's/^  open-on-join: true/  open-on-join: false/;s/^  force: true/  force: false/' /root/testserver/plugins/NexusOrigins/config.yml
rm -rf /root/testserver/world
$D/srv.sh start >/dev/null
$D/srv.sh cmd "whitelist off" "gamerule mob_griefing false" "gamerule random_tick_speed 0" "time set day" "gamerule advance_time false" "forceload add 0 0" "fill -8 119 -8 8 119 8 stone" "setworldspawn 0 120 0" "forceload remove all" "difficulty normal" >/dev/null
