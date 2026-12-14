const { check, sec, save, login, con, sleep, consoleCmd } = require('./h');
const fs = require('fs');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 900) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
const count = async sel => { const o = await ask(`execute if entity ${sel}`); const m = o.match(/count: (\d+)/); return m ? +m[1] : (/Test passed/.test(o) ? 1 : 0); };
(async () => {
  sec('crash-pets-mounts');
  // chunks around 4000,4000 are loaded by the spawn of the first login only; force-load them to see leftovers
  await con('forceload add 3984 3984 4016 4016', 1500);
  await sleep(2500);
  const log = fs.readFileSync(LOG, 'utf8').replace(/\x1b\[[0-9;]*m/g, '');
  const foxes = await count('@e[type=fox]'), horses = await count('@e[type=horse]');
  check('no pet or mount entity survives the kill -9 once its chunk loads', foxes === 0 && horses === 0, `foxes ${foxes} horses ${horses}`);
  console.log((log.match(/.*leftover.*/g) || []).join('\n') || 'no leftover line in the log (nothing was saved in the chunk, or already removed at startup)');
  const b = await login('PM1'); await con('gamemode creative PM1', 300); await sleep(2500);
  await con('tp PM1 4000 -60 4000', 1500); await sleep(2500);
  check('the pet that was out comes back on join (resummon-on-join)', await count('@e[type=fox]') === 1, '');
  check('the mount does not come back by itself', await count('@e[type=horse]') === 0, '');
  b.take(); await b.cmd('pets', 1200); const stable = b.win ? b.slots().filter(s => /Fox|Hare/.test(s.name)).length : -1; if (b.win) await b.closeWin();
  check('both pets are still in the stable', stable === 2, `slots ${stable}`);
  await b.cmd('mount', 1200); const garage = b.win ? b.slots().filter(s => /Horse/.test(s.name)).length : -1; if (b.win) await b.closeWin();
  check('the mount is still in the garage', garage === 1, `slots ${garage}`);
  save('results-s14-crash-pets-mounts.json');
  process.exit(0);
})();
