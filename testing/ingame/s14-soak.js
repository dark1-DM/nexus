const { check, sec, save, login, scan, con, sleep, consoleCmd } = require('./h');
const fs = require('fs');
const { execSync } = require('child_process');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 1200) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
const rss = () => +execSync(`ps -o rss= -p $(cat /tmp/nexus-test-state/java.pid)`).toString().trim() / 1024 | 0;
(async () => {
  sec('soak');
  const b = await login('Soak'); await con('gamemode creative Soak', 300);
  const rss0 = rss();
  const ids = [], sites = [], pre = {};
  const t0 = Date.now();
  for (let i = 0; i < 100; i++) {
    const x = 5000 + (i % 10) * 40, z = 5000 + Math.floor(i / 10) * 40;
    await con(`tp Soak ${x} -60 ${z}`, 450);
    if (i % 20 === 0) { await sleep(1500); pre[i] = scan(b, x - 6, -61, z - 6, 14, 10, 14); }
    b.take(); b.chat('/structure place old_shrine 0 none force'); await sleep(750);
    const m = b.take().match(/structure #(\d+)/); if (m) ids.push(+m[1]);
    sites.push([x, z]);
  }
  console.log('placed in', ((Date.now() - t0) / 1000) | 0, 's');
  check('100 placements all reported a structure number', ids.length === 100, `got ${ids.length}`);
  const st = await ask('structure status', 1000);
  console.log(st.trim());
  check('all 100 are standing', /Standing: (\d+)/.test(st) && +st.match(/Standing: (\d+)/)[1] >= 100, st.trim());
  const tps = await ask('tps', 800); console.log(tps.trim());
  const rss1 = rss();
  check('server memory grew by less than 600 MB over the soak', rss1 - rss0 < 600, `${rss0} -> ${rss1} MB`);
  const tpsOk = (tps.match(/(\d+\.\d+)/) || [])[1];
  check('the server is still at full tick rate', !tpsOk || +tpsOk >= 19, tps.trim());
  // undo all
  let undone = 0;
  for (const id of ids) { const o = await ask(`structure undo ${id}`, 350); if (/rolled back/.test(o)) undone++; }
  await sleep(4000);
  check('all 100 were undone', undone === 100, `${undone}`);
  const st2 = await ask('structure status', 1000); console.log(st2.trim());
  // check the 5 sampled sites
  let same = 0;
  for (const i of Object.keys(pre)) {
    const [x, z] = sites[+i]; await con(`tp Soak ${x} -60 ${z}`, 1500); await sleep(1500);
    const now = scan(b, x - 6, -61, z - 6, 14, 10, 14);
    if (JSON.stringify(Object.entries(now.counts).sort()) === JSON.stringify(Object.entries(pre[i].counts).sort())) same++;
  }
  check('the sampled sites are back to their ground', same === Object.keys(pre).length, `${same}/${Object.keys(pre).length}`);
  const rss2 = rss(); console.log('rss', rss0, rss1, rss2);
  save('results-s14-soak.json');
  process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
