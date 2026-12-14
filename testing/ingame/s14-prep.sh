#!/bin/bash
# Fresh Stage 7 test server: new database, current jars, Via forks so the bots can join.
S=/root/work; T=/root/testserver
D=$(cd "$(dirname "$0")" && pwd)
$D/srv.sh stop >/dev/null 2>&1 || true
service mariadb status >/dev/null 2>&1 || service mariadb start >/dev/null 2>&1
mysql -e "DROP DATABASE IF EXISTS nexus; CREATE DATABASE nexus; CREATE USER IF NOT EXISTS 'nexus'@'localhost' IDENTIFIED BY 'nexus'; GRANT ALL ON nexus.* TO 'nexus'@'localhost'; FLUSH PRIVILEGES;"
cd $T
rm -f plugins/Nexus*.jar; for j in $S/Nexus*/target/Nexus*-2.0.0-SNAPSHOT.jar; do cp $j plugins/; done
cp /mnt/project-files/nexus/2.0/forks/jars/NexusVia{Version,Backwards}-5.12.4-SNAPSHOT.jar plugins/
rm -rf world/players world/playerdata world/entities
sed -i "s/open-on-join: true/open-on-join: false/" plugins/NexusOrigins/config.yml 2>/dev/null
$D/srv.sh start
