#!/bin/bash
# Waits until the named player is no longer online (a crashed Bedrock run leaves its session for a few seconds).
n=${1:-BedExp}
for i in $(seq 1 30); do
  s=$(stat -c %s /home/user/testserver/server.out); /root/nexus/testing/ingame/srv.sh cmd list >/dev/null; sleep 1
  tail -c +$((s+1)) /home/user/testserver/server.out | grep -q "online:.*\b$n\b" || exit 0
  sleep 1
done
