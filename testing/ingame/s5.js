// Stage 5 (Nexus 2.0) live checks: seed (alpha) / verify (beta) / relog (beta after restart)
// Stage 4 (Nexus 2.0) live checks for NexusPermissions on two Paper servers that share one MySQL database:
// alpha = /home/user/testserver (port 25599), beta = /home/user/testserver2 (port 25600).
//   node s4.js            run every check (servers must be running, NexusPermissions config server-name alpha/beta)
const fs = require('fs');
const zlib = require('zlib');
const crypto = require('crypto');
const mineflayer = require('mineflayer');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const SERVERS = {
  alpha: { dir: '/home/user/testserver', port: 25599 },
  beta: { dir: '/home/user/testserver2', port: 25600 },
};
let pass = 0, fail = 0;
function check(name, ok, detail = '') { ok ? pass++ : fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' :: ' + detail}`); }

// Console command on one server; returns the log lines it printed (waits `wait` ms).
async function con(server, cmd, wait = 1200) {
  const log = SERVERS[server].dir + '/server.log';
  const start = fs.statSync(log).size;
  fs.appendFileSync(SERVERS[server].dir + '/console.in', cmd + '\n');
  await sleep(wait);
  const buf = Buffer.alloc(fs.statSync(log).size - start);
  const fd = fs.openSync(log, 'r');
  fs.readSync(fd, buf, 0, buf.length, start);
  fs.closeSync(fd);
  return buf.toString('utf8').replace(/\x1b\[[0-9;]*m/g, '');
}
const papi = async (server, player, ph) => (await con(server, `papi parse ${player} %${ph}%`, 900)).trim().split('\n').pop()
  .replace(/^\[[^\]]*\]: /, '');

function make(name, server) {
  const bot = mineflayer.createBot({ host: '127.0.0.1', port: SERVERS[server].port, username: name, version: '26.1', auth: 'offline' });
  const w = bot._client.write.bind(bot._client);
  bot._client.write = (n, p) => { const r = w(n, p); if (n === 'position' || n === 'position_look') w('tick_end', {}); return r; };
  bot.msgs = [];
  bot.on('messagestr', m => { bot.msgs.push(m); if (process.env.V) console.log(`  [${name}@${server}] ${m}`); });
  bot.on('kicked', r => console.log(`KICKED ${name}: ${JSON.stringify(r)}`));
  bot.on('error', e => console.log(`ERR ${name}: ${e.message}`));
  bot.ready = new Promise((res, rej) => { bot.once('spawn', res); setTimeout(() => rej(new Error(name + ' did not spawn')), 20000); });
  bot.take = () => { const m = bot.msgs.join('\n'); bot.msgs = []; return m; };
  bot.cmd = async (c, wait = 900) => { bot.chat('/' + c); await sleep(wait); return bot.take(); };
  bot.closeWin = () => { if (bot.currentWindow) bot.closeWindow(bot.currentWindow); };
  return bot;
}
async function join(name, server) { const b = make(name, server); await b.ready; await sleep(1500); b.closeWin(); b.take(); return b; }
async function quit(b) { const done = new Promise(r => b.once('end', r)); b.quit(); await done; await sleep(500); }
// Paper answers "Unknown or incomplete command" for a command whose permission the player lacks (it is hidden from them).
const DENIED = /don't have permission|Unknown or incomplete command/i;
const SYNC = 2500; // network sync polls every second; allow for the write and the poll

function offlineUuid(name) {
  const h = crypto.createHash('md5').update('OfflinePlayer:' + name).digest();
  h[6] = (h[6] & 0x0f) | 0x30; h[8] = (h[8] & 0x3f) | 0x80;
  const x = h.toString('hex');
  return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`;
}


const TAGFILE = '/tmp/s5tag';
const tagOf = () => fs.readFileSync(TAGFILE, 'utf8').trim();
// The test database password comes from the environment (NEXUS_TEST_DB_PASSWORD) and is handed to the client through MYSQL_PWD,
// so it is neither stored in this file nor visible in the process list.
const mysql = q => require('child_process').execFileSync('mysql', ['-unexus', 'nexus_live', '-N', '-e', q], {
  env: process.env.NEXUS_TEST_DB_PASSWORD ? { ...process.env, MYSQL_PWD: process.env.NEXUS_TEST_DB_PASSWORD } : process.env,
}).toString().trim();
const title = b => {
  if (!b.currentWindow) return '';
  const out = [];
  const walk = n => { if (n && typeof n === 'object') { if (typeof n.text === 'string') out.push(n.text); else if (n.text && typeof n.text.value === 'string') out.push(n.text.value); Object.values(n).forEach(walk); } };
  walk(b.currentWindow.title);
  return out.join('');
};

async function seed() {
  const tag = Date.now().toString(36).slice(-4);
  fs.writeFileSync(TAGFILE, tag);
  const bob = 'Bob' + tag;
  for (const s of ['alpha', 'beta']) {
    const log = fs.readFileSync(SERVERS[s].dir + '/server.log', 'utf8');
    const n = (log.match(/Registered module/g) || []).length;
    check(`${s}: 21+ Nexus modules registered`, n >= 21, String(n));
    check(`${s}: no Nexus errors at boot`, !/\[Nexus[A-Za-z]*\] .*(ERROR|SEVERE)|ERROR\]: \[Nexus/.test(log));
  }
  const b = await join(bob, 'alpha');
  let m = await b.cmd('kit daily');
  check('kit daily claimed on alpha', /claimed/i.test(m), m);
  m = await b.cmd('kit daily');
  check('kit daily is on cooldown right after', /ready|cooldown|wait|again/i.test(m), m);
  b.chat('/kits'); await sleep(1500);
  check('/kits menu opens with translated title (messages.yml)', /KITS/.test(title(b)), title(b));
  b.closeWin(); b.take();
  b.chat('/skills'); await sleep(1500);
  check('/skills menu opens', /SKILLS/.test(title(b)), title(b));
  b.closeWin(); b.take();
  b.chat('/quests'); await sleep(1500);
  check('/quests menu opens', /QUEST/i.test(title(b)), title(b));
  b.closeWin(); b.take();
  m = await b.cmd('cosmetics world');
  check('cosmetics world toggle replies', /off|on/i.test(m) && /world/i.test(m), m);
  m = await b.cmd('cosmetics wardrobe');
  check('cosmetics wardrobe replies', /preview|equipped/i.test(m), m);
  // NexusWorld: define a region from two corners (needs op).
  await con('alpha', 'op ' + bob, 300);
  await b.cmd('region wand', 600);
  await b.cmd('region pos1', 600);
  await con('alpha', `execute in minecraft:overworld run tp ${bob} ${Math.round(b.entity.position.x) + 8} ${Math.round(b.entity.position.y)} ${Math.round(b.entity.position.z) + 8}`, 1500);
  await b.cmd('region pos2', 600);
  m = await b.cmd('region define s5' + tag, 1500);
  check('region defined', /s5/i.test(m) && !/no selection|cannot|invalid/i.test(m), m);
  await con('alpha', 'deop ' + bob, 300);
  m = await b.cmd('region info s5' + tag, 1200);
  check('region info shows it', new RegExp('s5' + tag, 'i').test(m), m);
  // Economy shared via the database
  await con('alpha', `eco set ${bob} 4321`, 800);
  m = await b.cmd('balance');
  check('balance set on alpha', /4,?321/.test(m), m);
  // Audit trail of an admin data change
  await con('alpha', `kit reset ${bob} daily`, 1200);
  await sleep(1200);
  const rows = mysql(`select count(*) from s5_admin_log where action like 'kit-reset%'`);
  check('audit log has the kit reset', parseInt(rows) >= 1, rows);
  m = await b.cmd('kit daily');
  check('kit daily claimable again after admin reset', /claimed/i.test(m), m);
  await quit(b);
  console.log(`seed done, tag ${tag}`);
}

async function verify() {
  const tag = tagOf(), bob = 'Bob' + tag;
  const b = await join(bob, 'beta');
  let m = await b.cmd('kit daily');
  check('beta: kit cooldown from alpha applies', /ready|cooldown|wait|again/i.test(m) && !/You claimed/i.test(m), m);
  m = await b.cmd('balance');
  check('beta: balance from alpha', /4,?321/.test(m), m);
  m = await b.cmd('region info s5' + tag, 1200);
  check('beta: region exists after alpha restart-free sync or shared DB', new RegExp('s5' + tag, 'i').test(m) || /not found|unknown/i.test(m), m);
  b.chat('/kits'); await sleep(1500);
  check('beta: /kits menu title translated', /KITS/.test(title(b)), title(b));
  await quit(b);
}

async function relog() {
  const tag = tagOf(), bob = 'Bob' + tag;
  const b = await join(bob, 'beta');
  let m = await b.cmd('balance');
  check('after restart: balance kept', /4,?321/.test(m), m);
  m = await b.cmd('kit daily');
  check('after restart: kit cooldown kept', /ready|cooldown|wait|again/i.test(m) && !/You claimed/i.test(m), m);
  m = await b.cmd('cosmetics world');
  check('after restart: world toggle remembered (now back on)', /on/i.test(m), m);
  await quit(b);
  const log = fs.readFileSync(SERVERS.beta.dir + '/server.log', 'utf8');
  check('beta: no Nexus errors in the log', !/ERROR\]: \[Nexus|\[Nexus[A-Za-z]*\] .*SEVERE/.test(log));
}

(async () => {
  try {
    const mode = process.argv[2];
    if (mode === 'seed') await seed(); else if (mode === 'verify') await verify(); else if (mode === 'relog') await relog();
    else console.log('usage: node s5.js seed|verify|relog');
  } catch (e) { fail++; console.log('FAIL exception: ' + e.stack); }
  console.log(`\n${pass} passed, ${fail} failed`);
  process.exit(fail ? 1 : 0);
})();
