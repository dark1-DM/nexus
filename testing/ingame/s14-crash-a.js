const { login, scan, con, sleep } = require('./h');
const fs = require('fs');
const round = +process.argv[2], delay = +process.argv[3];
(async () => {
  const b = await login('Crash' + round); await con(`gamemode creative Crash${round}`, 300);
  const x = 2000 + round * 100;
  await con(`tp Crash${round} ${x} -60 2000`, 1500); await sleep(2500);
  const pre = scan(b, x - 18, -61, 1982, 36, 30, 36);
  b.chat('/structure place big 0 none force');
  await sleep(delay);
  await con('save-all flush', 1500);
  const mid = scan(b, x - 18, -61, 1982, 36, 30, 36);
  fs.writeFileSync(`/tmp/crash-${round}.json`, JSON.stringify({ x, pre: pre.counts, preSolid: pre.solid, midDelta: mid.solid - pre.solid }));
  process.kill(+fs.readFileSync('/tmp/nexus-test-state/java.pid', 'utf8'), 'SIGKILL');
  console.log(`round ${round}: ${mid.solid - pre.solid} blocks were in the world when the server was killed`);
  process.exit(0);
})();
