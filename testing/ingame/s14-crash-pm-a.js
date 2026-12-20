const { login, con, sleep } = require('./h');
const fs = require('fs');
(async () => {
  const b = await login('PM1'); await con('gamemode creative PM1', 300);
  await con('tp PM1 4000 -60 4000', 1500); await sleep(2500);
  await con('pets give PM1 fox 1', 1200); await con('pets give PM1 rabbit 1', 800); await con('mount give PM1 horse', 800);
  await b.cmd('pets call Fox', 1500); await b.cmd('mount call Horse', 1800);
  await con('save-all flush', 2500);
  const c = async s => 0;
  process.kill(+fs.readFileSync('/tmp/nexus-test-state/java.pid', 'utf8'), 'SIGKILL');
  console.log('killed with a pet and a mount out');
  process.exit(0);
})();
