# Two servers (alpha and beta) on one database: tax and payroll must happen exactly once even when both run them at the same moment.
S=/home/user/work/nexus-src; A=/home/user/testserver; B=/home/user/testserver2
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
cd $S/testing/ingame
bash srv.sh stop >/dev/null 2>&1; NEXUS_TEST_STATE=/tmp/nexus-test-state2 bash srv2.sh stop >/dev/null 2>&1
# beta gets the same jars and the same plugin configs as alpha (its network id and port stay its own)
cd $B; rm -f plugins/Nexus*.jar; cp $A/plugins/Nexus*.jar $A/plugins/NexusVia*.jar plugins/ 2>/dev/null
for d in NexusTowns NexusBusinesses NexusBank NexusAntiExploit; do rm -rf plugins/$d; done
cd $S/testing/ingame
# first boot of alpha creates the configs, then both servers get the 12 hour periods (a different period than the first test run)
bash srv.sh start | tail -1; bash srv.sh stop >/dev/null
for d in NexusTowns NexusBusinesses NexusBank NexusAntiExploit; do cp -r $A/plugins/$d $B/plugins/; done
for s in $A $B; do sed -i 's/^tax-period-hours:.*/tax-period-hours: 12/' $s/plugins/NexusTowns/config.yml; sed -i 's/^payroll-period-hours:.*/payroll-period-hours: 12/' $s/plugins/NexusBusinesses/config.yml; done
# 150 extra residents per town and 150 extra employees, with money, so the two servers really collide
python3 - <<'PY'
import subprocess
rows_acc=[]; rows_res=[]; rows_emp=[]
now=1796867309903-259200000
for i in range(150):
    u="00000000-0000-0000-0001-%012d"%i; e="00000000-0000-0000-0002-%012d"%i
    rows_acc.append(f"('{u}','Fake{i}',500000000,0,0)")
    rows_res.append(f"('{u}',@t1,'Fake{i}','RESIDENT',{now})")
    rows_emp.append(f"('{e}',@b1,'Work{i}',100,{now})")
sql="SET @t1=(SELECT id FROM nexus_tw_towns WHERE name='Aldoria'); SET @b1=(SELECT id FROM nexus_bz_businesses WHERE name='Acme');"
sql+="INSERT INTO nexus_economy_accounts (uuid,name,balance,created_at,updated_at) VALUES "+",".join(rows_acc)+";"
sql+="INSERT INTO nexus_tw_residents (player,town,name,role,joined) VALUES "+",".join(rows_res)+";"
sql+="INSERT INTO nexus_bz_employees (player,business,name,salary,joined) VALUES "+",".join(rows_emp)+";"
open('/tmp/seed.sql','w').write(sql)
PY
mysql nexus < /tmp/seed.sql && echo seeded
