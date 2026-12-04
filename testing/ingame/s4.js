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

async function main() {
  const tag = Date.now().toString(36).slice(-4);
  const bob = 'Bob' + tag, carl = 'Carl' + tag, dana = 'Dana' + tag, erin = 'Erin' + tag;
  const vip = 'vip' + tag, mvp = 'mvp' + tag, track = 'ranks' + tag, lpg = 'lpg' + tag;

  // 1. Vault sees NexusPermissions on both servers.
  for (const s of ['alpha', 'beta']) {
    const out = await con(s, 'vault-info', 1000);
    check(`${s}: Vault permission provider is NexusPermissions`, /Permission: NexusPermissions/i.test(out), out);
    check(`${s}: Vault chat provider is NexusPermissions`, /Chat: NexusPermissions/i.test(out), out);
  }

  // 2. A change made on beta reaches a player online on alpha.
  let b = await join(bob, 'alpha');
  let m = await b.cmd('perms info');
  check('new player is refused /perms info', DENIED.test(m), m);
  check('new player is in the default group (alpha papi)', (await papi('alpha', bob, 'nexus_perms_primary_group')) === 'default');
  await con('beta', `perms user ${bob} permission set nexusperms.command.use`, 300);
  await con('beta', `perms user ${bob} permission set nexusperms.command.view`, SYNC);
  m = await b.cmd('perms info');
  check('permission given on beta works on alpha within ~2s', /Server alpha/i.test(m), m);

  // 3. Server context: denied on alpha only.
  await con('beta', `perms user ${bob} permission set nexusperms.command.view false server=alpha`, SYNC);
  m = await b.cmd('perms groups');
  check('server=alpha deny applies on alpha', DENIED.test(m), m);
  await quit(b);
  b = await join(bob, 'beta');
  m = await b.cmd('perms groups');
  check('server=alpha deny does not apply on beta', /Groups \(/i.test(m), m);

  // 4. Groups, weights, prefix, meta, placeholders, made on alpha while Bob is on beta.
  await con('alpha', `perms creategroup ${vip} 20`, 300);
  await con('alpha', `perms group ${vip} meta setprefix 20 "&a[VIP] "`, 300);
  await con('alpha', `perms group ${vip} meta set homes 7`, 300);
  await con('alpha', `perms user ${bob} parent add ${vip}`, SYNC);
  check('beta papi prefix from a group made on alpha', (await papi('beta', bob, 'nexus_perms_prefix')).includes('[VIP]'),
    await papi('beta', bob, 'nexus_perms_prefix'));
  check('beta papi primary group = highest weight', (await papi('beta', bob, 'nexus_perms_primary_group')) === vip);
  check('beta papi meta homes = 7', (await papi('beta', bob, 'nexus_perms_meta_homes')) === '7');
  check('beta papi in_group', (await papi('beta', bob, `nexus_perms_in_group_${vip}`)) === 'true');

  // 5. World context on beta.
  await con('beta', `perms user ${bob} permission set nexusperms.command.export true world=world_nether`, SYNC);
  m = await b.cmd('perms export s4' + tag, 1500);
  check('world=world_nether permission not active in the overworld', DENIED.test(m), m);
  await con('beta', `execute in minecraft:the_nether run tp ${bob} 0 100 0`, 2500);
  m = await b.cmd('perms export s4' + tag, 2000);
  check('world=world_nether permission active in the nether', /Exported/i.test(m), m);
  await con('beta', `execute in minecraft:overworld run tp ${bob} 0 -60 0`, 1500);

  // 6. Temporary permission expires by itself.
  await con('alpha', `perms user ${bob} permission settemp nexusperms.command.sync true 12s`, SYNC);
  m = await b.cmd('perms sync', 1500);
  check('temporary permission works before it expires', /reloaded|Asking every server/i.test(m), m);
  await sleep(12000);
  m = await b.cmd('perms sync', 1000);
  check('temporary permission gone after 12s', DENIED.test(m), m);
  await quit(b);

  // 7. Tracks: promote on beta, seen on alpha.
  await con('alpha', `perms creategroup ${mvp} 30`, 300);
  await con('alpha', `perms createtrack ${track}`, 300);
  for (const g of ['default', vip, mvp]) await con('alpha', `perms track ${track} append ${g}`, 300);
  const c = await join(carl, 'alpha');
  let out = await con('beta', `perms promote ${carl} ${track}`, SYNC);
  check('promote on beta', new RegExp(`Promoted ${carl} to ${vip}`).test(out), out);
  check('alpha sees the promotion (primary group)', (await papi('alpha', carl, 'nexus_perms_primary_group')) === vip);
  await con('beta', `perms promote ${carl} ${track}`, SYNC);
  check('alpha sees the second promotion', (await papi('alpha', carl, 'nexus_perms_primary_group')) === mvp);
  out = await con('beta', `perms demote ${carl} ${track}`, SYNC);
  check('demote on beta', new RegExp(`Demoted ${carl} to ${vip}`).test(out), out);
  check('alpha sees the demotion', (await papi('alpha', carl, 'nexus_perms_primary_group')) === vip);

  // 8. Deleting a group on alpha removes it from a player online on beta... and alpha.
  await con('alpha', `perms deletegroup ${mvp} confirm`, SYNC);
  out = await con('beta', 'perms groups', 800);
  check('deleted group gone on beta', !out.includes(mvp) && out.includes(vip), out);
  await quit(c);

  // 9. Editor GUI.
  await con('alpha', `op ${dana}`, 300);
  const d = await join(dana, 'alpha');
  d.chat('/perms');
  await sleep(1500);
  const win = d.currentWindow;
  const title = win ? JSON.stringify(win.title) : '';
  check('/perms opens the groups editor', win && /Groups/.test(title), title);
  const slot = win ? win.slots.findIndex(i => i && JSON.stringify(i.customName || i.nbt || '').includes(vip)) : -1;
  check(`groups editor lists ${vip}`, slot >= 0);
  if (slot >= 0) {
    await d.clickWindow(slot, 0, 0);
    await sleep(1200);
    const t2 = d.currentWindow ? JSON.stringify(d.currentWindow.title) : '';
    check('clicking a group opens its editor', t2.includes(vip), t2);
  }
  d.closeWin();
  await quit(d);
  await con('alpha', `deop ${dana}`, 300);

  // 10. LuckPerms import on alpha; a player joining beta gets the imported data.
  const erinId = offlineUuid(erin);
  const lp = {
    metadata: { generatedBy: 's4 test' },
    groups: { [lpg]: { nodes: [{ type: 'weight', key: 'weight.5', value: true },
      { type: 'permission', key: 'nexusperms.command.use', value: true },
      { type: 'permission', key: 'nexusperms.command.view', value: true },
      { type: 'prefix', key: 'prefix.5.&b[LP] ', value: true }] } },
    users: { [erinId]: { username: erin, primaryGroup: lpg, nodes: [{ type: 'inheritance', key: 'group.' + lpg, value: true }] } },
    tracks: {},
  };
  fs.mkdirSync(SERVERS.alpha.dir + '/plugins/LuckPerms', { recursive: true });
  fs.writeFileSync(SERVERS.alpha.dir + '/plugins/LuckPerms/s4' + tag + '.json.gz', zlib.gzipSync(JSON.stringify(lp)));
  out = await con('alpha', `perms import s4${tag}`, 1500);
  check('import preview reads the LuckPerms file', /LuckPerms export/i.test(out) && /1<\/white>? groups|holds 1 groups/i.test(out.replace(/\s+/g, ' ')), out);
  out = await con('alpha', `perms import s4${tag} confirm`, 4000);
  check('import done with a backup first', /Imported 1 groups/i.test(out) && /before-import-/i.test(out), out);
  const e = await join(erin, 'beta');
  m = await e.cmd('perms info');
  check('imported player has the imported group permissions on beta', /Server beta/i.test(m), m);
  check('imported prefix on beta', (await papi('beta', erin, 'nexus_perms_prefix')).includes('[LP]'));
  await quit(e);

  // 11. Restart beta: data persists.
  await con('beta', 'stop', 12000);
  console.log(`alpha+beta checks so far: ${pass} passed, ${fail} failed. Restart beta and run "node s4.js after ${tag}".`);
}

async function after(tag) {
  const bob = 'Bob' + tag, vip = 'vip' + tag;
  const b = await join(bob, 'beta');
  check('after restart: prefix kept', (await papi('beta', bob, 'nexus_perms_prefix')).includes('[VIP]'));
  check('after restart: group kept', (await papi('beta', bob, `nexus_perms_in_group_${vip}`)) === 'true');
  const m = await b.cmd('perms groups');
  check('after restart: own permission kept', /Groups \(/i.test(m), m);
  await quit(b);
}

(async () => {
  try {
    if (process.argv[2] === 'after') await after(process.argv[3]); else await main();
  } catch (e) { fail++; console.log('FAIL exception: ' + e.stack); }
  console.log(`\n${pass} passed, ${fail} failed`);
  process.exit(fail ? 1 : 0);
})();
