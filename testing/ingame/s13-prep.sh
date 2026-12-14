#!/bin/bash
# Fresh Stage 6 test server: new database, current jars, short cooldowns so the bots do not have to wait.
S=/home/user/work/nexus; T=/home/user/testserver
D=$(cd "$(dirname "$0")" && pwd)
$D/srv.sh stop >/dev/null 2>&1 || true
service mariadb status >/dev/null 2>&1 || service mariadb start >/dev/null 2>&1
mysql -e "DROP DATABASE IF EXISTS nexus; CREATE DATABASE nexus; GRANT ALL ON nexus.* TO 'nexus'@'localhost'; FLUSH PRIVILEGES;"
cd $T
rm -f plugins/Nexus*.jar; for j in $S/Nexus*/target/Nexus*-2.0.0-SNAPSHOT.jar; do cp $j plugins/; done
cp /mnt/project-files/nexus/2.0/forks/jars/NexusVia{Version,Backwards}-5.12.4-SNAPSHOT.jar plugins/
rm -rf world/players world/playerdata world/entities
python3 - <<'PY'
import re
p='/home/user/testserver/plugins/NexusMagic/spells.yml'
try:
    s=open(p).read()
except FileNotFoundError:
    raise SystemExit
for sp,cd in (('firebolt',2),('mend',2),('swiftness',2),('wolf_pack',3),('blink',2),('frost_nova',2)):
    s=re.sub(r'(  %s:\n(?:    .*\n|\n)*?    cooldown: )\d+'%sp, r'\g<1>%d'%cd, s, count=1)
s=s.replace('seconds: 30}','seconds: 8}')
open(p,'w').write(s)
PY
sed -i "s/open-on-join: true/open-on-join: false/" plugins/NexusOrigins/config.yml 2>/dev/null
$D/srv.sh start
$D/srv.sh cmd "setworldspawn 0 -60 0" "gamerule mob_griefing false" "gamerule spawn_mobs false" "time set day" "difficulty easy"
