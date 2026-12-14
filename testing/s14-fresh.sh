#!/bin/bash
# Fresh database and world state, MariaDB storage, no wandering mobs.
D=$(cd "$(dirname "$0")" && pwd)
$D/s14-prep.sh >/dev/null 2>&1
$D/srv.sh stop >/dev/null
python3 - <<'PY'
import re
p='/root/testserver/plugins/NexusCore/config.yml'
s=open(p).read().replace("  type: sqlite","  type: mysql",1)
s=re.sub(r'(  mysql:\n(?:    .*\n)*?    username: )"root"',r'\1"nexus"',s)
s=re.sub(r'(    password: )""',r'\1"nexus"',s,count=1)
open(p,'w').write(s)
PY
rm -rf /root/testserver/world /root/testserver/ops.json
$D/srv.sh start >/dev/null
$D/srv.sh cmd "gamerule mob_griefing false" "gamerule spawn_mobs false" "time set day" "whitelist off" "setworldspawn 0 -60 0"
