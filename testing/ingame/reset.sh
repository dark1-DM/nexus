#!/bin/bash
# Fresh state for a clean full run: empty MySQL DB, new world/player data, no Essentials users.
D=$(cd "$(dirname "$0")" && pwd)
$D/srv.sh stop >/dev/null 2>&1
mysql -uroot -e "DROP DATABASE IF EXISTS nexus; CREATE DATABASE nexus; GRANT ALL ON nexus.* TO 'nexus'@'localhost'; FLUSH PRIVILEGES;"
cd /home/user/testserver
rm -rf world/players world/playerdata world/advancements world/stats plugins/Essentials/userdata plugins/Essentials/usermap.csv world/entities
echo "[]" > banned-players.json; echo "[]" > banned-ips.json
rm -rf plugins/LuckPerms/luckperms-h2-v2.mv.db plugins/NexusDiscord/data.yml plugins/NexusDiscord/config.yml plugins/NexusAdmin/reports
$D/srv.sh start
$D/srv.sh cmd "setworldspawn 0 -60 0" "whitelist off" "difficulty peaceful" "setblock 4 -60 0 chest" "lp group default permission set essentials.balance true"
