// Phase 5 on a live server: NexusCosmetics (menu, particles seen by another player, trail, buying with confirmation,
// pet that can't be hurt, preview, hide, victory effect), NexusDiscord (webhooks to a local stand-in for Discord:
// joins, leaves, escaped chat, test, staff note, admin actions, auction listing, story quest, status message edited in
// place, server stop) and NexusAdmin (dashboard, permissions, player page actions, economy section with chat prompts,
// plugins, database, log, debug report).
// Run after ./reset.sh: node a8.js (it configures NexusDiscord itself and stops the server at the end).
const { make, sleep, consoleCmd, plain } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const http = require('http');
const LOG = '/home/user/testserver/server.out';
const PL = '/home/user/testserver/plugins/';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function papi(who, text) { const out = await consoleOut(`papi parse ${who} ${text}`, 1200); const l = out.trim().split('\n').filter(x => /^\[\d\d:\d\d:\d\d INFO\]: /.test(x) && !/\]: \[[A-Za-z]+\] /.test(x)).pop() || ''; return l.replace(/^\[[^\]]*\]:?\s*/, ''); }
async function bal(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }
const tp = (who, x, z, y = -60) => consoleCmd(`execute in minecraft:overworld run minecraft:tp ${who} ${x} ${y} ${z}`);
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);

// ------------------------------------------------------------------ a local stand-in for Discord's webhook API
const hooks = [];
let nextId = 5000;
const fake = http.createServer((req, res) => {
  let body = '';
  req.on('data', d => body += d);
  req.on('end', () => {
    const m = req.url.match(/\/api\/webhooks\/1\/([a-z]+)(\/messages\/(\d+))?/);
    let json = {}; try { json = JSON.parse(body || '{}'); } catch (e) { }
    const id = m && m[3] ? m[3] : String(nextId++);
    hooks.push({ method: req.method, channel: m ? m[1] : '?', edit: m && m[3], url: req.url, body: json, raw: body, resp: id });
    res.setHeader('Content-Type', 'application/json');
    res.end(JSON.stringify({ id }));
  });
});
const PORT = 18765;
const to = (ch) => hooks.filter(h => h.channel === ch);
const text = (h) => JSON.stringify(h.body);
async function waitHook(pred, ms = 6000) { const end = Date.now() + ms; while (Date.now() < end) { const h = hooks.find(pred); if (h) return h; await sleep(200); } return null; }

function configureDiscord() {
  const p = PL + 'NexusDiscord/config.yml';
  let s = fs.readFileSync(p, 'utf8');
  s = s.replace(/allow-local-webhooks: false/, 'allow-local-webhooks: true');
  for (const ch of ['chat', 'events', 'announcements', 'staff', 'status']) {
    s = s.replace(new RegExp(`(\\n  ${ch}:\\n    discordsrv: [^\\n]*\\n    webhook: )"[^"]*"`), `$1"http://127.0.0.1:${PORT}/api/webhooks/1/${ch}"`);
  }
  s = s.replace(/(status:\n  enabled: )false/, '$1true').replace(/update-seconds: 60/, 'update-seconds: 10');
  s = s.replace(/(auction-listed: \{ enabled: )false/, '$1true');
  fs.writeFileSync(p, s);
}

(async () => {
  await new Promise(r => fake.listen(PORT, '127.0.0.1', r));
  let out;
  configureDiscord();
  consoleCmd('ndiscord reload'); await sleep(2000);
  const n0 = logSize();
  const bot = make('Tester'); await bot.ready; await sleep(1500);
  consoleCmd('op Tester'); consoleCmd('gamemode survival Tester'); consoleCmd('clear Tester'); consoleCmd('eco set Tester 10000');
  tp('Tester', '1000.5', '1000.5'); await sleep(1500); bot.take();

  // ---------------------------------------------------------------- NexusDiscord: joins, chat, commands
  const rival = make('Rival'); await rival.ready; await sleep(2500);
  consoleCmd('deop Rival'); consoleCmd('gamemode survival Rival'); consoleCmd('clear Rival'); consoleCmd('eco set Rival 1000');
  tp('Rival', '1002.5', '1000.5'); await sleep(1500); rival.take();
  let h = await waitHook(x => x.channel === 'events' && /Rival/.test(text(x)));
  check('discord: join posted to the events webhook', h && /Rival (joined|joined for the first time)/.test(text(h)), h && text(h));
  check('discord: mentions are always off', h && h.body.allowed_mentions && h.body.allowed_mentions.parse.length === 0, h && text(h));
  check('discord: player head as the author icon', h && /mc-heads\.net\/avatar\//.test(text(h)), h && text(h));
  rival.chat('hello @everyone this is **bold**'); await sleep(1500);
  h = await waitHook(x => x.channel === 'chat');
  check('discord: chat sent as the player', h && h.body.username === 'Rival', h && text(h));
  check('discord: chat escaped (no @everyone ping, markdown shown as text)', h && !/@everyone/.test(h.body.content) && /\\\*\\\*bold\\\*\\\*/.test(h.body.content), h && h.body.content);
  await bot.cmd('ndiscord test announcements', 1500); out = bot.take();
  h = await waitHook(x => x.channel === 'announcements' && /test message/.test(text(x)));
  check('discord: /ndiscord test reaches the channel', /queued for announcements via webhook/.test(out) && !!h, out);
  await bot.cmd('ndiscord staff Griefing near spawn', 1500); out = bot.take();
  h = await waitHook(x => x.channel === 'staff' && /Griefing near spawn/.test(text(x)));
  check('discord: staff note', /Sent to the staff channel/.test(out) && !!h, out);
  consoleCmd('eco give Rival 100'); await sleep(1500);
  h = await waitHook(x => x.channel === 'staff' && /eco/.test(text(x)) && /Rival/.test(text(x)));
  check('discord: admin log entry (eco give) to the staff channel', !!h, to('staff').map(text).join(' || ').slice(0, 300));
  consoleCmd('give Tester diamond 3'); await sleep(800);
  await bot.equip(bot.inventory.items().find(i => i.name === 'diamond'), 'hand'); await sleep(400);
  await bot.cmd('ah sell 1200', 1500); bot.take();
  h = await waitHook(x => x.channel === 'announcements' && /Diamond/.test(text(x)));
  check('discord: auction listing announced (item name, seller)', h && /Tester/.test(text(h)), to('announcements').map(text).join(' || ').slice(0, 300));
  consoleCmd('quests complete Rival live-arrival'); await sleep(1500);
  h = await waitHook(x => x.channel === 'announcements' && /Live arrival/i.test(text(x)));
  check('discord: story quest completion announced', !!h, to('announcements').map(text).join(' || ').slice(0, 300));
  let st = await waitHook(x => x.channel === 'status' && x.method === 'POST', 15000);
  check('discord: status message posted', st && /players online/.test(text(st)), st && text(st));
  const edit = await waitHook(x => x.channel === 'status' && x.method === 'PATCH', 15000);
  check('discord: status message edited in place (same message id)', edit && st && edit.edit === st.resp, edit && edit.url);
  await bot.cmd('ndiscord status', 1200); out = bot.take();
  check('discord: /ndiscord status (transport, counts, no webhook URL)', /Transport: webhook/.test(out) && /Sent: \d+/.test(out) && !/api\/webhooks/.test(out), out);
  check('discord: placeholder %nexus_discord_transport%', /webhook/.test(await papi('Tester', '%nexus_discord_transport%')), '');
  check('discord: webhook URLs never in the log', !/api\/webhooks\/1\//.test(logSince(n0)), '');

  // ---------------------------------------------------------------- NexusCosmetics
  const parts = []; rival.on('particle', p => parts.push(p));
  let w = await bot.openWin('cosmetics');
  check('cosmetics: menu opens', /COSMETICS/.test(plain(w.title)), plain(w.title));
  await bot.closeWin();
  await bot.cmd('cosmetics equip cherry-cloud', 1000); out = bot.take();
  check('cosmetics: equip a free cosmetic', /Cherry Cloud/i.test(out), out);
  parts.length = 0; await sleep(2500);
  const near = parts.filter(p => Math.abs(p.position.x - 1000.5) < 3 && Math.abs(p.position.z - 1000.5) < 3);
  check('cosmetics: another player sees the particles around the wearer', near.length > 10, `${near.length} of ${parts.length}`);
  check('cosmetics: placeholder %nexus_cosmetics_particle%', /Cherry/.test(await papi('Tester', '%nexus_cosmetics_particle%')), '');
  await rival.cmd('cosmetics hide', 1000); rival.take(); parts.length = 0; await sleep(2000);
  check('cosmetics: /cosmetics hide stops them for that player', parts.filter(p => Math.abs(p.position.x - 1000.5) < 3).length === 0, parts.length);
  await rival.cmd('cosmetics hide', 1000); rival.take();
  await bot.cmd('cosmetics equip heart-trail', 800); bot.take();
  parts.length = 0;
  for (let i = 0; i < 6; i++) { tp('Tester', String(1000.5 + i * 0.6), '1000.5'); await sleep(300); }
  await sleep(800);
  check('cosmetics: trail while moving', parts.length > 0, parts.length);
  // Buying with confirmation (Rival: ops own every cosmetic through nexuscosmetics.cosmetic.*)
  consoleCmd('eco set Rival 5000'); await sleep(800);
  const b0 = await bal(rival);
  w = await rival.openWin('cosmetics buy flame-halo'); await sleep(300);
  check('cosmetics: buying asks for confirmation', !!rival.find(/Confirm/), rival.title());
  if (rival.find(/Confirm/)) await rival.clickName(/Confirm/, 0, 1500);
  out = rival.take(); const b1 = await bal(rival);
  check('cosmetics: bought for 2500', b0 - b1 === 2500, `${b0} -> ${b1} ${out}`);
  await rival.cmd('cosmetics equip flame-halo', 800); out = rival.take();
  check('cosmetics: a bought cosmetic can be worn', /Flame Halo/i.test(out), out);
  await rival.cmd('cosmetics unequip all', 800); rival.take();
  // Locked cosmetic: preview works, equip refused
  await rival.cmd('cosmetics equip angel-wings', 800); out = rival.take();
  check('cosmetics: locked cosmetic refused', !/now wearing|equipped/i.test(out) && out.length > 0, out);
  await rival.cmd('cosmetics preview angel-wings', 800); out = rival.take();
  check('cosmetics: preview of a locked cosmetic', /preview/i.test(out), out);
  // Pet
  consoleCmd('cosmetics give Tester fox-pet'); await sleep(800);
  await bot.cmd('cosmetics equip fox-pet', 2500); bot.take();
  const fox = Object.values(rival.entities).find(e => e.name === 'fox' && e.position.distanceTo(bot.entity.position) < 6);
  check('cosmetics: pet follows its owner', !!fox, Object.values(rival.entities).map(e => e.name).join(','));
  if (fox) {
    consoleCmd('gamemode survival Rival'); tp('Rival', String(fox.position.x + 1.5), String(fox.position.z)); await sleep(5000);
    for (let i = 0; i < 4; i++) { const f = rival.entities[fox.id]; if (f) { await rival.lookAt(f.position.offset(0, 0.3, 0)); rival.attack(f); } await sleep(600); }
    await sleep(800);
    check('cosmetics: the pet can\'t be hurt', !!rival.entities[fox.id], 'gone');
  }
  await bot.cmd('cosmetics unequip pet', 1500); bot.take();
  check('cosmetics: unequip removes the pet', !fox || !rival.entities[fox.id], '');
  consoleCmd('cosmetics give Tester totem-victory'); await sleep(500);
  await bot.cmd('cosmetics equip totem-victory', 800); bot.take();
  parts.length = 0; consoleCmd('cosmetics victory Tester'); await sleep(2000);
  check('cosmetics: victory effect plays', parts.length > 0, parts.length);

  // ---------------------------------------------------------------- NexusAdmin
  await rival.cmd('nexus admin', 1000); out = rival.take();
  check('admin: players without permission can\'t open the dashboard', !rival.currentWindow && /permission/i.test(out), out);
  w = await bot.openWin('nexus admin');
  check('admin: dashboard opens', /Admin dashboard/.test(plain(w.title)), plain(w.title));
  const names = bot.slots().map(s => s.name).join(' | ');
  check('admin: every section is there (plugins installed here)', ['Players', 'Economy', 'Warps', 'Crates', 'Quests', 'Origins', 'Jobs', 'Claims', 'Rewards', 'Plugins', 'Integrations', 'Database', 'Admin log', 'Reload everything', 'Debug tools'].every(n => names.includes(n)), names);
  const dbTile = bot.find(/^Database/);
  check('admin: database tile shows MYSQL and a response time', dbTile && dbTile.lore.join(' ').includes('MYSQL') && /Response time: \d+ ms/.test(dbTile.lore.join(' ')), dbTile && dbTile.lore.join(' / '));
  await bot.clickName(/^Players/, 0, 1000);
  check('admin: player list shows Rival', !!bot.find(/^Rival/), bot.slots().map(s => s.name).join(' | '));
  await bot.clickName(/^Rival/, 0, 1200);
  const head = bot.find(/^Rival/);
  check('admin: player page with statistics', /ADMIN.*Rival/.test(bot.title()) && head && /Playtime/.test(head.lore.join(' ')) && /Balance/.test(head.lore.join(' ')), head && head.lore.join(' / '));
  consoleCmd('damage Rival 10'); await sleep(800);
  await bot.clickName(/Heal and feed/, 0, 1200); out = bot.take();
  const hp = await consoleOut('data get entity Rival Health');
  check('admin: heal', /Healed Rival/.test(out) && /20\.0f/.test(hp), out + ' ' + hp.trim().split('\n').pop());
  consoleCmd('give Rival emerald 7'); await sleep(800);
  await bot.clickName(/^Inventory/, 0, 1200);
  check('admin: inventory opens (live for ops)', bot.currentWindow && bot.slots().some(s => s.type === 'emerald' && s.count === 7), bot.slots().map(s => s.type).join(','));
  await bot.closeWin();
  // Economy section: give money through chat prompts and a confirmation (runs /eco give as the admin)
  const r0 = await bal(rival);
  w = await bot.openWin('nexus admin economy');
  check('admin: economy section', /Economy/.test(bot.title()), bot.title());
  await bot.clickName(/Give money/, 0, 1200);
  bot.chat('Rival'); await sleep(1200); bot.chat('250'); await sleep(1500);
  check('admin: confirmation after the prompts', !!bot.find(/Confirm/), bot.title());
  if (bot.find(/Confirm/)) await bot.clickName(/Confirm/, 0, 1500);
  const r1 = await bal(rival);
  check('admin: money given through the economy section', r1 - r0 === 250, `${r0} -> ${r1}`);
  h = await waitHook(x => x.channel === 'staff' && /admin.command/.test(text(x)) && /eco give Rival 250/.test(text(x)));
  check('admin: the action is in the admin log (and reaches Discord staff)', !!h, to('staff').map(text).slice(-3).join(' || ').slice(0, 300));
  w = await bot.openWin('nexus admin');
  await bot.clickName(/^Plugins/, 0, 1000);
  const pl = bot.slots().map(s => s.name).join(' | ');
  check('admin: plugin list with the Phase 5 plugins running', /NexusCosmetics/.test(pl) && /NexusDiscord/.test(pl) && /NexusAdmin/.test(pl), pl);
  w = await bot.openWin('nexus admin');
  await bot.clickName(/^Database/, 0, 2000);
  const sch = bot.slots().map(s => s.name).join(' | ');
  check('admin: database page lists schema versions', /cosmetics/.test(sch) && /core/.test(sch), sch);
  w = await bot.openWin('nexus admin');
  await bot.clickName(/^Admin log/, 0, 2500);
  const lg = bot.slots().map(s => s.name).join(' | ');
  check('admin: admin log shows the dashboard actions', /admin\.heal/.test(lg) && /admin\.command/.test(lg), lg);
  w = await bot.openWin('nexus admin debug');
  await bot.clickName(/Write a debug report/, 0, 2500); out = bot.take();
  const m = out.match(/plugins\/NexusAdmin\/reports\/(debug-[\w-]+\.txt)/);
  const report = m ? fs.readFileSync(PL + 'NexusAdmin/reports/' + m[1], 'utf8') : '';
  check('admin: debug report written', !!m && /== Nexus modules/.test(report) && /NexusCosmetics/.test(report), out);
  check('admin: debug report has no secrets (database password, webhook URLs)', report.length > 0 && !(process.env.NEXUS_TEST_DB_PASSWORD && report.includes(process.env.NEXUS_TEST_DB_PASSWORD)) && !/api\/webhooks/.test(report), '');
  await bot.closeWin();
  const errs = logSince(n0).split('\n').filter(l => /Exception|SEVERE/.test(l) && !/minecraftservices|authlib|tunnel through proxy/.test(l));
  check('no errors in the log during the Phase 5 tests', errs.length === 0, errs.slice(0, 3).join(' / '));

  // ---------------------------------------------------------------- leaving and stopping
  rival.quit(); await sleep(2000);
  h = await waitHook(x => x.channel === 'events' && /Rival left/.test(text(x)));
  check('discord: leave posted', !!h, '');
  const before = hooks.length;
  consoleCmd('stop'); await sleep(12000);
  const stopMsg = hooks.slice(before).find(x => x.channel === 'events' && /offline/.test(text(x)));
  const off = hooks.slice(before).find(x => x.channel === 'status' && x.method === 'PATCH' && /offline/.test(text(x)));
  check('discord: server stop posted before shutdown', !!stopMsg, hooks.slice(before).map(text).join(' || ').slice(0, 300));
  check('discord: status message switched to offline', !!off, '');

  save('phase5'); bot.quit(); fake.close(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('phase5'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('phase5'); process.exit(3); }, 300000);
