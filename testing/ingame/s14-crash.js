// usage: node s14-crash.js phase round
const { check, sec, save, login, scan, con, sleep, consoleCmd } = require('./h');
const { execSync } = require('child_process');
const fs = require('fs');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 900) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
const count = async sel => { const o = await ask(`execute if entity ${sel}`); const m = o.match(/count: (\d+)/); return m ? +m[1] : (/Test passed/.test(o) ? 1 : 0); };
const [phase, round] = [process.argv[2], +process.argv[3] || 1];
const T = '/root/work/testing';
(async () => {
  sec('crash-' + round);
  if (phase === 'before') {
    // slow slices so the kill lands mid-placement
    const cfg = '/root/testserver/plugins/NexusStructures/config.yml';
    let s = fs.readFileSync(cfg, 'utf8').replace(/^blocks-per-tick: \d+/m, 'blocks-per-tick: 8'); fs.writeFileSync(cfg, s);
    execSync(`${T}/srv.sh stop; ${T}/srv.sh start >/dev/null; ${T}/srv.sh cmd "gamerule spawn_mobs false" "whitelist off"`, { stdio: 'ignore' });
    const b = await login('Crash' + round); await con(`gamemode creative Crash${round}`, 300);
    const x = 2000 + round * 60;
    await con(`tp Crash${round} ${x} -60 2000`, 1500); await sleep(2500);
    const pre = scan(b, x - 8, -61, 1992, 18, 12, 18);
    fs.writeFileSync(`/tmp/pre-${round}.json`, JSON.stringify(pre));
    b.chat('/structure place wanderer_camp 0 none force');
    await sleep([700, 1500, 2500][round % 3]);
    const mid = scan(b, x - 8, -61, 1992, 18, 12, 18);
    console.log('blocks changed before the kill:', mid.solid - pre.solid, 'of ~105');
    fs.writeFileSync(`/tmp/mid-${round}.json`, JSON.stringify(mid.solid - pre.solid));
    const pid = fs.readFileSync('/root/testserver/../.s14.pid', 'utf8') ?? '';
  }
  process.exit(0);
})();
