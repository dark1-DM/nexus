# kill -9 while the town tax and the payroll are running; after the restart the books must be clean and a rerun finishes the job exactly once.
set -u
S=/home/user/work/nexus-src; T=/home/user/testserver; ST=/tmp/nexus-test-state
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
cd $S/testing/ingame
NEXUS_TEST_STATE=/tmp/nexus-test-state2 bash srv2.sh stop >/dev/null 2>&1
bash srv.sh stop >/dev/null 2>&1
start() { bash srv.sh start | tail -1; }
killhard() { kill -9 $(cat $ST/java.pid) 2>/dev/null; sleep 1; kill $(cat $ST/holder.pid) 2>/dev/null; echo "kill -9 sent at $(date +%T)"; }
BASE_OPTS="${JAVA_TOOL_OPTIONS:-}"
for round in 1 2 3; do
  case $round in 1) H=7; OPTS="-Dnexus.journal.delay-before-move-ms=250";; 2) H=9; OPTS="-Dnexus.journal.delay-after-move-ms=250";; 3) H=10; OPTS="-Dnexus.journal.delay-before-move-ms=100 -Dnexus.journal.delay-after-move-ms=100";; esac
  sed -i "s/^tax-period-hours:.*/tax-period-hours: $H/" $T/plugins/NexusTowns/config.yml
  sed -i "s/^payroll-period-hours:.*/payroll-period-hours: $H/" $T/plugins/NexusBusinesses/config.yml
  TOT0=$(mysql nexus -N -e "SELECT SUM(balance) FROM nexus_economy_accounts")
  bash srv.sh stop >/dev/null 2>&1
  export JAVA_TOOL_OPTIONS="$BASE_OPTS $OPTS"; start
  PER=$(python3 -c "import time;print(int(time.time()*1000)//($H*3600000))")
  echo "=== kill round $round (period ${H}h, $OPTS)"
  sleep 8   # the towns load a moment after startup
  echo "town admin tax" > $T/in.fifo; echo "business payroll" > $T/in.fifo
  # wait until the tax is clearly half way (some rows written, not all), then pull the plug
  for i in $(seq 1 100); do PART=$(mysql nexus -N -e "SELECT COUNT(*) FROM nexus_tw_tax WHERE period=$PER"); [ "$PART" -ge 8 ] && break; sleep 0.2; done
  echo "polled rows: $PART"; sed 's/\x1b\[[0-9;]*m//g' $T/server.out | grep -E "Tax collected|Paid [0-9]+ salaries|delay" | tail -2
  killhard; sleep 2
  PART=$(mysql nexus -N -e "SELECT COUNT(*) FROM nexus_tw_tax WHERE period=$PER")
  INFL=$(mysql nexus -N -e "SELECT COUNT(*) FROM nexus_money_journal WHERE state='OPEN'")
  echo "open journal rows right after the crash: $INFL"
  echo "tax rows at the moment of the crash (period $PER): $PART of 151"
  export JAVA_TOOL_OPTIONS="$BASE_OPTS"; start
  sleep 6
  sed 's/\x1b\[[0-9;]*m//g' $T/server.out | grep -E "Money journal|left open|recover" | head -4
  OPEN=$(mysql nexus -N -e "SELECT COUNT(*) FROM nexus_money_journal WHERE state='OPEN'")
  echo "open journal rows after recovery: $OPEN"
  echo "town admin tax" > $T/in.fifo; echo "business payroll" > $T/in.fifo; sleep 25
  ROWS=$(mysql nexus -N -e "SELECT COUNT(*), COUNT(DISTINCT town,period,player) FROM nexus_tw_tax WHERE period=$PER")
  PAY=$(mysql nexus -N -e "SELECT COUNT(*), COUNT(DISTINCT business,period,player) FROM nexus_bz_pay WHERE period=$PER")
  TOT1=$(mysql nexus -N -e "SELECT SUM(balance) FROM nexus_economy_accounts")
  echo "after the rerun: tax rows/distinct $ROWS, pay rows/distinct $PAY, total money $TOT0 -> $TOT1"
  node s12.js verify kill$round > /tmp/s12-verify$round.log 2>&1; grep -E "^(FAIL|==|FATAL)" /tmp/s12-verify$round.log
  echo "$round|$H|$PER|$PART|$INFL|$OPEN|$ROWS|$PAY|$TOT0|$TOT1" >> /tmp/s12-kill-summary.txt
done
bash srv.sh stop | tail -1
