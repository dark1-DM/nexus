# Fresh Stage 5 test server: new database, current jars, test-friendly configs for Bank and AntiExploit.
S=/home/user/work/nexus-src; T=/home/user/testserver
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
cd $S/testing/ingame
bash srv.sh stop >/dev/null 2>&1 || true
(service mariadb status >/dev/null 2>&1 || service mariadb start >/dev/null 2>&1); sleep 1
mysql -e "DROP DATABASE IF EXISTS nexus; CREATE DATABASE nexus;"
cd $T; rm -f plugins/Nexus*.jar
for j in $S/Nexus*/target/Nexus*-2.0.0-SNAPSHOT.jar; do cp $j plugins/; done
cp /mnt/project-files/nexus/2.0/forks/jars/NexusVia*-5.12.4-SNAPSHOT.jar plugins/
rm -rf plugins/NexusBank plugins/NexusAntiExploit plugins/NexusTowns plugins/NexusBusinesses plugins/NexusEvents plugins/NexusAlliances
mkdir -p plugins/NexusBank plugins/NexusAntiExploit
printf 'interest:\n  enabled: false\n' > plugins/NexusBank/config.yml
printf 'limits:\n  commands: {count: 100000, seconds: 5}\n  clicks-per-second: 1000\n' > plugins/NexusAntiExploit/config.yml
