#!/bin/bash
# srv.sh start|cmd "..."|stop|log
S=${NEXUS_TEST_STATE:-/tmp/nexus-test-state}; mkdir -p "$S"
cd /root/testserver; mkdir -p logs
case "$1" in
start)
  service mariadb status >/dev/null 2>&1 || service mariadb start >/dev/null 2>&1
  [ -s server.out ] && cp server.out logs/server.out.$(date +%H%M%S); mkdir -p logs; : > server.out; rm -f in.fifo; mkfifo in.fifo
  nohup sleep 100000 > in.fifo 2>/dev/null &
  echo $! > $S/holder.pid
  nohup /usr/lib/jvm/java-25-openjdk-amd64/bin/java -Xmx2G -jar paper.jar --nogui < in.fifo > server.out 2>&1 &
  echo $! > $S/java.pid
  for i in $(seq 1 120); do grep -q 'Done ([0-9.]*s)!' server.out && break; sleep 2; done
  grep -m1 'Done (' server.out ;;
cmd) shift; for c in "$@"; do timeout 5 sh -c "echo \"\$0\" > in.fifo" "$c"; sleep 1; done ;;
stop) kill -0 $(cat $S/java.pid) 2>/dev/null && timeout 5 sh -c "echo stop > in.fifo"; for i in $(seq 1 60); do kill -0 $(cat $S/java.pid) 2>/dev/null || break; sleep 1; done; kill $(cat $S/java.pid) 2>/dev/null; kill $(cat $S/holder.pid) 2>/dev/null; echo stopped ;;
log) sed 's/\x1b\[[0-9;]*m//g' server.out | grep -v 'minecraftservices\|authlib\|^\s*at \|Caused by\|\.\.\. [0-9]* more' ;;
esac
