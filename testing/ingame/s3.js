// Stage 3 (Nexus 2.0) live checks: data written by Nexus 1.0 survives the upgrade, and a fast relog can't claim a kit twice.
//   node s3.js seed     (on the old version) Alice sets a home and a warp and claims the daily kit
//   node s3.js verify   (after an upgrade or import) the home, warp and kit cooldown are all still there
//   node s3.js relog [n] n players claim the daily kit, quit, rejoin at once and try again: every retry must be refused
const fs = require('fs');
const mineflayer = require('mineflayer');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const CONSOLE = '/home/user/testserver/console.in';
const consoleCmd = c => fs.appendFileSync(CONSOLE, c + '\n');
let pass = 0, fail = 0;
function check(name, ok, detail = '') { ok ? pass++ : fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' :: ' + detail}`); }

function make(name) {
  const bot = mineflayer.createBot({ host: '127.0.0.1', port: 25599, username: name, version: '26.1', auth: 'offline' });
  const w = bot._client.write.bind(bot._client);
  bot._client.write = (n, p) => { const r = w(n, p); if (n === 'position' || n === 'position_look') w('tick_end', {}); return r; };
  bot.msgs = [];
  bot.on('messagestr', m => { bot.msgs.push(m); if (process.env.V) console.log(`  [${name}] ${m}`); });
  bot.on('kicked', r => console.log(`KICKED ${name}: ${JSON.stringify(r)}`));
  bot.on('error', e => console.log(`ERR ${name}: ${e.message}`));
  bot.ready = new Promise((res, rej) => { bot.once('spawn', res); setTimeout(() => rej(new Error(name + ' did not spawn')), 20000); });
  bot.take = () => { const m = bot.msgs.join('\n'); bot.msgs = []; return m; };
  bot.cmd = async (c, wait = 900) => { bot.chat('/' + c); await sleep(wait); return bot.take(); };
  bot.closeWin = () => { if (bot.currentWindow) bot.closeWindow(bot.currentWindow); };
  return bot;
}
async function join(name) { const b = make(name); await b.ready; await sleep(1500); b.closeWin(); b.take(); return b; }
async function quit(b) { const done = new Promise(r => b.once('end', r)); b.quit(); await done; }
const pos = b => b.entity.position;

async function seed() {
  consoleCmd('op Alice');
  const a = await join('Alice');
  consoleCmd('execute in minecraft:overworld run minecraft:tp Alice 40 -60 40');
  await sleep(1200);
  let m = await a.cmd('sethome base');
  check('sethome base', /base/i.test(m), m);
  consoleCmd('execute in minecraft:overworld run minecraft:tp Alice -30 -60 25');
  await sleep(1200);
  m = await a.cmd('setwarp market');
  check('setwarp market', /market/i.test(m), m);
  consoleCmd('deop Alice'); // ops skip kit cooldowns
  await sleep(800);
  m = await a.cmd('kit daily', 1500);
  a.closeWin();
  check('daily kit claimed (or already on cooldown from an earlier seed)', /claimed|again in/i.test(m), m);
  m = await a.cmd('kit daily', 1200);
  a.closeWin();
  check('daily kit refused right after', /again in/i.test(m), m);
  await quit(a);
}

async function verify() {
  const a = await join('Alice');
  consoleCmd('execute in minecraft:overworld run minecraft:tp Alice 0 -60 0');
  await sleep(1200);
  let m = await a.cmd('home base', 5000);
  check('home kept: teleported home', /base/i.test(m) && Math.abs(pos(a).x - 40.5) < 2 && Math.abs(pos(a).z - 40.5) < 2,
    m + ' at ' + pos(a));
  m = await a.cmd('warp market', 5000);
  check('warp kept: teleported to market', Math.abs(pos(a).x + 29.5) < 2 && Math.abs(pos(a).z - 25.5) < 2, m + ' at ' + pos(a));
  m = await a.cmd('kit daily', 1500);
  a.closeWin();
  check('kit cooldown kept: daily kit still refused', /again in/i.test(m) && !/claimed the/i.test(m), m);
  await quit(a);
}

async function relog(n) {
  for (let i = 1; i <= n; i++) {
    const name = 'Relog' + Date.now().toString(36).slice(-4) + i;
    let b = await join(name);
    let m = await b.cmd('kit daily', 1500);
    b.closeWin();
    const first = /claimed the/i.test(m);
    await quit(b);
    b = make(name); // straight back in, while the quit save may still be queued
    await b.ready;
    b.take();
    m = await b.cmd('kit daily', 1500);
    b.closeWin();
    check(`${name}: claimed once, refused after instant relog`, first && /again in/i.test(m) && !/claimed the/i.test(m),
      `first=${first} second=${m}`);
    await quit(b);
  }
}

(async () => {
  const mode = process.argv[2];
  try {
    if (mode === 'seed') await seed();
    else if (mode === 'verify') await verify();
    else if (mode === 'relog') await relog(parseInt(process.argv[3] || '5', 10));
    else throw new Error('mode: seed | verify | relog [n]');
  } catch (e) { fail++; console.log('FAIL ' + e.message); }
  console.log(`${mode}: ${pass} passed, ${fail} failed`);
  process.exit(fail ? 1 : 0);
})();
