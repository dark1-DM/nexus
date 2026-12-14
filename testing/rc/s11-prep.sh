#!/bin/bash
# Fresh database and a plugins folder with every Nexus module built from /home/user/work.
S=/home/user/nexus; T=/root/testserver; D=/root/testing
$D/srv.sh stop >/dev/null 2>&1 || true
service mariadb status >/dev/null 2>&1 || service mariadb start >/dev/null 2>&1
mysql -e "DROP DATABASE IF EXISTS nexus; CREATE DATABASE nexus; CREATE USER IF NOT EXISTS 'nexus'@'localhost' IDENTIFIED BY 'nexus'; GRANT ALL ON nexus.* TO 'nexus'@'localhost'; FLUSH PRIVILEGES;"
cd $T; rm -rf plugins/Nexus* plugins/*.jar world; mkdir -p plugins
for d in $S/Nexus*/; do n=$(basename $d); j=$d/target/$n-2.0.0.jar; [ -f $j ] && cp $j plugins/ || echo "no jar for $n"; done
cp /mnt/project-files/nexus/2.0/forks/jars/NexusVia{Version,Backwards}-5.12.4-SNAPSHOT.jar plugins/
ls plugins/*.jar | wc -l
