const { check, sec, save, login, scan, con, sleep, consoleCmd } = require('./h');
const fs = require('fs');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 900) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
const round = +process.argv[2];
(async () => {
  sec('crash-' + round);
  const st = JSON.parse(fs.readFileSync(`/tmp/crash-${round}.json`, 'utf8'));
  const b = await login('Crash' + round); await con(`gamemode creative Crash${round}`, 300);
  await con(`tp Crash${round} ${st.x} -60 2000`, 1500); await sleep(3500);
  await sleep(12000); // the rollback itself runs in slices after the restart
  const now = scan(b, st.x - 18, -61, 1982, 36, 30, 36);
  const sort = o => JSON.stringify(Object.entries(o).sort());
  check(`area is back to the state before the placement (${st.midDelta} blocks had been placed)`, st.midDelta > 0 && sort(now.counts) === sort(st.pre), `delta ${st.midDelta}; now ${JSON.stringify(now.counts)} vs ${JSON.stringify(st.pre)}`);
  b.take(); await b.cmd('structure status', 900); const s = b.take();
  check('nothing is left queued or half placed', /Queued jobs: 0/.test(s), s);
  const log = fs.readFileSync(LOG, 'utf8');
  check('the server logged the recovery', /left unfinished; rolling it back/i.test(log.replace(/\x1b\[[0-9;]*m/g, '')), (log.match(/.*[Rr]ecover.*/g) || []).slice(0, 2).join(' | '));
  fs.writeFileSync(`results-s14-crash-${round}.json`, JSON.stringify([]));
  save(`results-s14-crash-${round}.json`);
  process.exit(0);
})();
