// Stage 5 on a live server: Events, Alliances, Towns, Businesses.
// node s12.js main          functional checks, every menu path, grief bot, exploit clicks   -> results-s12.json
// node s12.js pay           after the shell backdated joins: tax and payroll run exactly once -> results-s12-pay.json
// node s12.js verify <name> books must be clean (journal, treasuries, bank vault)          -> results-s12-<name>.json
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const { execSync } = require('child_process');
const crypto = require('crypto');
const MODE = process.argv[2] || 'main';
const U = 100; // the economy stores cents times 100
const sql = q => execSync(`mysql -N -B nexus -e "${q.replace(/"/g, '\\"')}"`).toString().trim();
const tbl = s => sql(`SHOW TABLES LIKE '%${s}'`).split('\n')[0];
const num = q => Number(sql(q) || 0);
const javaUuid = s => { const h = crypto.createHash('md5').update(s).digest(); h[6] = (h[6] & 0x0f) | 0x30; h[8] = (h[8] & 0x3f) | 0x80; const x = h.toString('hex'); return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`; };
const TREASURY = javaUuid('nexus-towns-treasury'), VAULT = javaUuid('nexus-bank-vault');
const log = () => execSync("sed 's/\\x1b\\[[0-9;]*m//g' /home/user/testserver/server.out").toString();
const balU = uuid => num(`SELECT balance FROM ${tbl('economy_accounts')} WHERE uuid='${uuid}'`);
const bal = name => num(`SELECT balance FROM ${tbl('economy_accounts')} WHERE name='${name}'`);
const bank = name => num(`SELECT balance FROM ${tbl('bank_accounts')} WHERE uuid=(SELECT uuid FROM ${tbl('economy_accounts')} WHERE name='${name}')`);
const names = bot => bot.slots().map(s => s.name).join(' | ');
const noGlass = bot => bot.slots().filter(s => !/glass_pane/.test(s.type));
const has = (bot, re) => !!bot.find(re);
const world = (cmd) => consoleCmd(cmd);

async function books(prefix) {
  await sleep(2500); // the economy flushes about once a second
  const open = num(`SELECT COUNT(*) FROM ${tbl('money_journal')} WHERE state='OPEN'`);
  check(`${prefix}: no money move is left open in the journal`, open === 0, open);
  const sum = num(`SELECT COALESCE(SUM(treasury),0) FROM ${tbl('tw_towns')}`);
  check(`${prefix}: town treasuries add up to the treasury account`, sum * U === balU(TREASURY), `${sum} vs ${balU(TREASURY)}`);
  const accounts = num(`SELECT COALESCE(SUM(balance),0) FROM ${tbl('bank_accounts')}`);
  check(`${prefix}: bank accounts (incl. businesses) add up to the vault`, accounts * U === balU(VAULT), `${accounts} vs ${balU(VAULT)}`);
  const before = log().length;
  consoleCmd('town admin reconcile'); await sleep(1500); consoleCmd('bank reconcile'); await sleep(1500);
  const t = log().slice(before);
  check(`${prefix}: /town admin reconcile says clean`, /Books are clean/.test(t) && !/MISMATCH: treasuries/.test(t), t.split('\n').filter(l => /Treasur|MISMATCH|clean/.test(l)).join(' / '));
}

// Put a flat dirt platform under a spot so bots can stand and dig, and wake the chunks.
function platform(x, z, r = 10) {
  world(`forceload add ${x - r} ${z - r} ${x + r} ${z + r}`);
  world(`fill ${x - r} 79 ${z - r} ${x + r} 79 ${z + r} dirt`);
  world(`fill ${x - r} 80 ${z - r} ${x + r} 90 ${z + r} air`);
}

function health(name) {
  const at = log().length;
  consoleCmd(`data get entity ${name} Health`);
  for (let i = 0; i < 20; i++) { execSync('sleep 0.2'); const m = log().slice(at).match(new RegExp(name + ' has the following entity data: ([0-9.]+)f')); if (m) return Number(m[1]); }
  return -1;
}

async function main() {
  for (const n of ['Alice', 'Bob', 'Carol', 'Dave', 'Eve']) consoleCmd('deop ' + n);
  world('difficulty peaceful'); world('gamerule mob_griefing false');
  await sleep(800);
  platform(1000, 1000); platform(1100, 1000); platform(1300, 1000); await sleep(1500);
  const alice = make('Alice'), bob = make('Bob'), carol = make('Carol'), dave = make('Dave'), eve = make('Eve');
  const all = [alice, bob, carol, dave, eve];
  await Promise.all(all.map(b => b.ready)); await sleep(2500);
  for (const n of ['Alice', 'Bob', 'Carol', 'Dave', 'Eve']) { consoleCmd(`eco give ${n} 30000`); consoleCmd(`gamemode survival ${n}`); }
  world('tp Alice 1000.5 80 1000.5'); world('tp Bob 1002.5 80 1000.5'); world('tp Carol 1004.5 80 1000.5');
  world('tp Dave 1100.5 80 1000.5'); world('tp Eve 1102.5 80 1000.5');
  await sleep(3000); all.forEach(b => b.take());

  // ================================================================ towns
  const a0 = bal('Alice');
  await alice.cmd('town create Aldoria', 2200);
  check('towns: a founder pays the creation fee and the town exists', /founded/.test(alice.take()) && a0 - bal('Alice') === 250000 * U && num(`SELECT COUNT(*) FROM ${tbl('tw_towns')} WHERE name='Aldoria'`) === 1, `${a0 - bal('Alice')}`);
  await alice.openWin('town');
  check('towns: the menu title names the town', /Aldoria/.test(alice.title() || ''), alice.title());
  check('towns: the mayor sees claim, unclaim, who-may-join and disband', has(alice, /Claim this chunk/) && has(alice, /Unclaim/) && has(alice, /Who may join/) && has(alice, /Disband/), names(alice));
  await alice.clickName(/Residents/, 0, 900);
  check('towns: Residents opens', /RESIDENTS/.test(alice.title() || ''), alice.title());
  await alice.clickName(/Back/, 0, 900);
  check('towns: Back returns to the town menu', /TOWN/.test(alice.title() || '') && /Aldoria/.test(alice.title()), alice.title());
  await alice.clickName(/Treasury/, 0, 900);
  check('towns: Treasury opens', /TREASURY/.test(alice.title() || ''), alice.title());
  await alice.clickName(/Deposit 100/, 0, 2000);
  check('towns: a menu click deposits into the treasury', num(`SELECT treasury FROM ${tbl('tw_towns')} WHERE name='Aldoria'`) === 10000, alice.take());
  await alice.clickName(/Withdraw 100/, 0, 2000);
  check('towns: a menu click withdraws again', num(`SELECT treasury FROM ${tbl('tw_towns')} WHERE name='Aldoria'`) === 0);
  await alice.clickName(/Back/, 0, 900);
  await alice.clickName(/Plots/, 0, 900);
  check('towns: Plots opens', /PLOT/.test(alice.title() || ''), alice.title());
  await alice.clickName(/Back/, 0, 900);
  await alice.clickName(/All towns/, 0, 900);
  check('towns: All towns lists the town', /TOWNS/.test(alice.title() || '') && has(alice, /Aldoria/), alice.title() + ' ' + names(alice));
  await alice.clickName(/✕ Close/, 0, 600);
  check('towns: Close closes the menu', !alice.currentWindow);

  await alice.cmd('town deposit 1000', 1800); alice.take();
  await sleep(1200);
  check('towns: /town deposit fills the treasury', num(`SELECT treasury FROM ${tbl('tw_towns')} WHERE name='Aldoria'`) === 100000);
  await alice.cmd('town invite Bob', 900); bob.take();
  await bob.cmd('town join Aldoria', 1800);
  check('towns: an invited player joins', /Done|joined/i.test(bob.take()) && num(`SELECT COUNT(*) FROM ${tbl('tw_residents')}`) === 2);
  await bob.openWin('town');
  check('towns: a resident does not get the mayor buttons', !has(bob, /Claim this chunk/) && !has(bob, /Disband/) && has(bob, /Leave/), names(bob));
  await bob.closeWin();
  await alice.openWin('town'); await alice.clickName(/Residents/, 0, 900);
  check('towns: the residents menu lists Bob', has(alice, /Bob/), names(alice));
  await alice.clickName(/Bob/, 0, 900);
  check('towns: clicking a resident opens his menu with the name in the title', /Bob/.test(alice.title() || '') && /RESIDENT/.test(alice.title()), alice.title());
  check('towns: the mayor can promote him', has(alice, /Make assistant/), names(alice));
  await alice.clickName(/Back/, 0, 900);
  check('towns: Back from the resident menu returns to the list', /RESIDENTS/.test(alice.title() || ''), alice.title());
  await alice.closeWin();

  // claim a second chunk at the edge of the platform (chunk x=62 starts at 992; stand at 1010 = chunk 63)
  world('tp Alice 1010.5 80 1000.5'); await sleep(1500); alice.take();
  await alice.openWin('town'); await alice.clickName(/Claim this chunk/, 0, 2000);
  const claimMsg = alice.take();
  check('towns: Claim this chunk (menu) claims the chunk next to the town and the treasury pays', /Done/.test(claimMsg) && num(`SELECT treasury FROM ${tbl('tw_towns')} WHERE name='Aldoria'`) === 100000 - 25000, claimMsg);
  await alice.closeWin();
  world('tp Alice 1000.5 80 1000.5'); await sleep(1500);

  // ---- grief bot: dig, place, chest
  world('setblock 1003 80 1003 dirt'); world('setblock 1005 80 1003 chest'); world('setblock 1006 80 1000 dirt');
  await sleep(1200);
  const dirt = () => carol.blockAt(carol.entity.position.offset(0, 0, 0)) && carol.blockAt(new (require('vec3').Vec3)(1003, 80, 1003));
  async function digTest(bot, x, y, z) {
    const Vec3 = require('vec3').Vec3; const b = bot.blockAt(new Vec3(x, y, z));
    if (!b || b.name === 'air') return 'noblock';
    try { await bot.dig(b, true); } catch (e) { return 'err ' + e.message; }
    await sleep(500);
    const now = bot.blockAt(new Vec3(x, y, z));
    return now && now.name === 'air' ? 'broke' : 'stayed';
  }
  async function placeTest(bot, x, y, z) {
    const Vec3 = require('vec3').Vec3;
    const item = bot.inventory.items().find(i => i.name === 'cobblestone'); if (item) await bot.equip(item, 'hand');
    const ref = bot.blockAt(new Vec3(x, y - 1, z));
    try { await bot.placeBlock(ref, new Vec3(0, 1, 0)); } catch (e) { /* the server may refuse or time out */ }
    await sleep(600);
    const now = bot.blockAt(new Vec3(x, y, z));
    return now && now.name !== 'air' ? 'placed' : 'refused';
  }
  async function chestTest(bot) {
    const Vec3 = require('vec3').Vec3; const b = bot.blockAt(new Vec3(1005, 80, 1003));
    if (!b || b.name !== 'chest') return 'nochest ' + (b && b.name);
    const p = new Promise(res => { const t = setTimeout(() => res('refused'), 2500); bot.once('windowOpen', () => { clearTimeout(t); res('opened'); }); });
    bot.activateBlock(b).catch(() => 0);
    const r = await p; await sleep(300); if (bot.currentWindow) bot.closeWindow(bot.currentWindow); await sleep(300); return r;
  }
  for (const b of [bob, carol]) { consoleCmd(`give ${b.username} cobblestone 16`); }
  await sleep(1200);
  check('grief bot: an outsider cannot break a block in the town', (await digTest(carol, 1003, 80, 1003)) === 'stayed');
  check('grief bot: an outsider cannot place a block in the town', (await placeTest(carol, 1007, 80, 1002)) === 'refused');
  check('grief bot: an outsider cannot open a chest in the town', (await chestTest(carol)) === 'refused');
  check('grief bot: a resident can open the chest', (await chestTest(bob)) === 'opened');
  check('grief bot: a resident can break a block', (await digTest(bob, 1003, 80, 1003)) === 'broke');
  check('grief bot: a resident can place a block', (await placeTest(bob, 1007, 80, 1002)) === 'placed');
  await bob.cmd('town leave', 1800); bob.take();
  world('setblock 1003 80 1003 dirt'); await sleep(800);
  check('grief bot: after leaving, the same player is locked out', (await digTest(bob, 1003, 80, 1003)) === 'stayed');
  await alice.cmd('town invite Bob', 800); await bob.cmd('town join Aldoria', 1800); bob.take();

  await alice.cmd('town tax 20', 1200); alice.take();
  // ---- plots
  world('tp Alice 1000.5 80 1000.5'); await sleep(1500); alice.take();
  await alice.cmd('town plot price 50', 1500);
  check('towns: the mayor puts a plot on sale', /Done/.test(alice.take()) && num(`SELECT COUNT(*) FROM ${tbl('tw_plots')} WHERE price > 0`) === 1);
  world('tp Bob 1000.5 80 1000.5'); await sleep(1500); bob.take();
  const b0 = bal('Bob'); await bob.cmd('town plot buy', 2000);
  check('towns: a resident buys the plot and the treasury gets the money', /Done/.test(bob.take()) && b0 - bal('Bob') === 5000 * U, `${b0 - bal('Bob')}`);
  await bob.openWin('town'); await bob.clickName(/Plots/, 0, 900);
  check('towns: the plot menu names the plot in the title', /PLOT/.test(bob.title() || '') && /Aldoria/.test(bob.title()), bob.title());
  await bob.closeWin();

  // ---- second town and disband flow through the menu
  world('tp Dave 1100.5 80 1000.5'); await sleep(1200);
  await dave.cmd('town create Duskhold', 2200); dave.take();
  await dave.openWin('town'); await dave.clickName(/Disband the town/, 0, 900);
  check('towns: disband asks for confirmation', /Disband|CONFIRM/i.test(dave.title() || ''), dave.title());
  const cancel = dave.slots().find(s => s.type === 'red_stained_glass_pane');
  await dave.click(cancel.slot, 0, 0, 900);
  check('towns: cancel returns to the town menu and the town still exists', /TOWN/.test(dave.title() || '') && num(`SELECT COUNT(*) FROM ${tbl('tw_towns')} WHERE name='Duskhold'`) === 1, dave.title());
  await dave.closeWin();

  // ================================================================ alliances
  await alice.cmd('alliance ally Duskhold', 1500);
  check('alliances: a leader asks another town for an alliance', /request sent/i.test(alice.take()));
  await dave.cmd('alliance accept Aldoria', 1800);
  check('alliances: the other leader accepts and they are allies', /allies/.test(dave.take()) && num(`SELECT COUNT(*) FROM ${tbl('al_links')} WHERE relation='ALLIED'`) === 1);
  for (const b of [alice, dave, carol, bob]) await b.cmd('pvp on', 700);
  const arena = () => { world('tp Alice 1300.5 80 1002.5'); world('tp Dave 1300.5 80 1000.5'); world('tp Carol 1302.5 80 1000.5'); world('tp Bob 1302.5 80 1002.5'); };
  world('difficulty easy'); arena(); await sleep(2000);
  const Vec3 = require('vec3').Vec3;
  async function hit(att, vict, n = 6) {
    const before = health(vict.username);
    for (let i = 0; i < Math.min(n, 3); i++) { const e = att.nearestEntity(x => x.type === 'player' && x.username === vict.username); if (e) att.attack(e); await sleep(650); }
    await sleep(500); const after = health(vict.username); hit.last = `${before}->${after} ${att.take().slice(-120).replace(/\n/g, ' ')}`; return before - after;
  }
  const control = await hit(alice, carol, 3);
  check('alliances: control, two neutral players can hurt each other on open ground (so the hit test works)', control > 0, `health lost ${control} ${hit.last}`);
  const hurtAlly = await hit(alice, dave);
  check('alliances: allies cannot hurt each other', hurtAlly <= 0, `health lost ${hurtAlly}`);
  await alice.openWin('alliance');
  check('alliances: the menu lists the ally', /DIPLOMACY/.test(alice.title() || '') && has(alice, /Duskhold/), alice.title() + ' ' + names(alice));
  await alice.clickName(/Duskhold/, 0, 900);
  check('alliances: clicking a relation opens its menu', /RELATION/.test(alice.title() || '') && /Duskhold/.test(alice.title()), alice.title());
  check('alliances: allies are offered "End the alliance" only', has(alice, /End the alliance/) && !has(alice, /Declare war/) && !has(alice, /Ask for an alliance/) && !has(alice, /Accept the alliance/), names(alice));
  await alice.clickName(/End the alliance/, 0, 900);
  const endOk = alice.slots().find(s => s.type === 'lime_stained_glass_pane'); await alice.click(endOk.slot, 0, 0, 1500);
  check('alliances: ending the alliance goes through a confirmation and leaves them neutral', num(`SELECT COUNT(*) FROM ${tbl('al_links')} WHERE relation='ALLIED'`) === 0, alice.take());
  await alice.closeWin();
  await alice.openWin('alliance'); await alice.clickName(/New relation/, 0, 900);
  check('alliances: New relation lists the other town', /PICK/.test(alice.title() || '') && has(alice, /Duskhold/), alice.title() + ' ' + names(alice));
  await alice.clickName(/Duskhold/, 0, 900);
  check('alliances: a neutral relation offers an alliance or war', has(alice, /Ask for an alliance/) && has(alice, /Declare war/), names(alice));
  await alice.clickName(/Declare war/, 0, 900);
  check('alliances: war needs a confirmation', !!alice.slots().find(s => s.type === 'lime_stained_glass_pane') && !!alice.slots().find(s => s.type === 'red_stained_glass_pane'), alice.title());
  const ok = alice.slots().find(s => s.type === 'lime_stained_glass_pane'); await alice.click(ok.slot, 0, 0, 1500);
  check('alliances: confirming declares war', num(`SELECT COUNT(*) FROM ${tbl('al_links')} WHERE relation='WAR'`) === 1, alice.take());
  await alice.closeWin();
  arena(); await sleep(2000);
  const hurtEnemy = await hit(alice, dave);
  check('alliances: at war the damage goes through', hurtEnemy > 0, `health lost ${hurtEnemy} ${hit.last}`);
  await alice.cmd('alliance truce Duskhold', 1500);
  check('alliances: a truce cannot be offered right away', /longer|too/i.test(alice.take()) || num(`SELECT COUNT(*) FROM ${tbl('al_links')} WHERE relation='TRUCE'`) === 0);
  world('difficulty peaceful'); consoleCmd('kill Dave'); await sleep(1500);

  // ================================================================ businesses
  await eve.cmd('bank deposit 5000', 1800); eve.take();
  await eve.cmd('business create Acme', 2200);
  check('businesses: a founder pays the fee from the bank and the business exists', /founded/.test(eve.take()) && num(`SELECT COUNT(*) FROM ${tbl('bz_businesses')} WHERE name='Acme'`) === 1);
  await eve.openWin('business');
  check('businesses: the menu title names the business', /Acme/.test(eve.title() || ''), eve.title());
  check('businesses: the owner sees the owner buttons', has(eve, /Employees/) && has(eve, /Business account/) && has(eve, /Hiring/) && has(eve, /Close the business/), names(eve));
  await eve.clickName(/Business account/, 0, 1200);
  check('businesses: the account menu names the business', /ACCOUNT/.test(eve.title() || '') && /Acme/.test(eve.title()), eve.title());
  await eve.clickName(/Put in 100/, 0, 2200);
  check('businesses: a menu click moves bank money into the account', num(`SELECT balance FROM ${tbl('bank_accounts')} WHERE uuid=(SELECT id FROM ${tbl('bz_businesses')} WHERE name='Acme')`) === 10000);
  await eve.clickName(/Back/, 0, 900);
  check('businesses: Back returns to the business menu', /BUSINESS/.test(eve.title() || ''), eve.title());
  await eve.closeWin();
  await eve.cmd('business fund 2000', 1800); eve.take();
  await eve.cmd('business hiring on', 800); eve.take();
  await bob.cmd('business join Acme', 1800); const joined = bob.take();
  check('businesses: a player joins a hiring business', /Done|joined/i.test(joined) && num(`SELECT COUNT(*) FROM ${tbl('bz_employees')}`) >= 1, joined);
  await eve.cmd('business salary Bob 100', 1500); eve.take();
  await eve.openWin('business'); await eve.clickName(/Employees/, 0, 900);
  check('businesses: the employees menu lists Bob', has(eve, /Bob/), names(eve));
  await eve.clickName(/Bob/, 0, 900);
  check('businesses: an employee menu names the employee', /EMPLOYEE/.test(eve.title() || '') && /Bob/.test(eve.title()), eve.title());
  check('businesses: the owner can set a salary and fire', has(eve, /Set the salary/) && has(eve, /Fire/), names(eve));
  await eve.closeWin();
  await bob.openWin('business');
  check('businesses: an employee sees no owner buttons', !has(bob, /Close the business/) && !has(bob, /Hiring/) && has(bob, /Leave/), names(bob));
  await bob.closeWin();

  // ================================================================ events
  await alice.cmd('event', 700);
  consoleCmd('event stop mob-hunt'); await sleep(1500);
  consoleCmd('event start mob-hunt'); await sleep(1500);
  check('events: an admin starts an event', num(`SELECT COUNT(*) FROM ${tbl('ev_runs')} WHERE event='mob-hunt' AND state='ACTIVE'`) === 1);
  world('tp Alice 1000.5 80 1000.5'); await sleep(1500);
  world('difficulty easy'); await sleep(500);
  for (let i = 0; i < 8; i++) { world('summon zombie 1002 80 1006 {NoAI:1b}'); await sleep(250); }
  await sleep(500);
  world('execute as @e[type=zombie,x=1002,y=80,z=1006,distance=..5] run damage @s 100 minecraft:player_attack by Alice'); await sleep(1500);
  world('difficulty peaceful'); await sleep(6000); // scores are written to the database every 5 s
  const sc = num(`SELECT COALESCE(SUM(score),0) FROM ${tbl('ev_scores')}`);
  check('events: kills by a player are scored', sc >= 5, `score ${sc}`);
  await alice.openWin('event');
  check('events: the menu lists both events', /EVENTS/.test(alice.title() || '') && has(alice, /Mob Hunt/) && has(alice, /Lumberjack/), names(alice));
  await alice.clickName(/Mob Hunt/, 0, 1000);
  check('events: the leaderboard shows the scorer', /LEADERBOARD/.test(alice.title() || '') && has(alice, /Alice/), alice.title() + ' ' + names(alice));
  await alice.clickName(/Back/, 0, 900);
  check('events: Back returns to the event list', /EVENTS/.test(alice.title() || ''), alice.title());
  await alice.closeWin();
  const w0 = bal('Alice');
  consoleCmd('event stop mob-hunt'); await sleep(2500);
  check('events: ending pays the winner once', bal('Alice') - w0 === 500 * 10000, `${bal('Alice') - w0}`);
  consoleCmd('event stop mob-hunt'); await sleep(1200);
  check('events: a second stop pays nothing more', bal('Alice') - w0 === 500 * 10000, `${bal('Alice') - w0}`);
  // seed a finished run with many scores for pagination
  const run = num(`SELECT COALESCE(MAX(id),0) + 1 FROM ${tbl('ev_runs')}`);
  sql(`INSERT INTO ${tbl('ev_runs')} (id, event, state, started_at, ends_at) VALUES (${run}, 'lumberjack', 'ENDED', 1000, 2000)`);
  for (let i = 1; i <= 30; i++) sql(`INSERT INTO ${tbl('ev_scores')} (run, player, name, score) VALUES (${run}, '00000000-0000-0000-0000-0000000000${String(i).padStart(2, '0')}', 'Seed${i}', ${100 - i})`);
  await alice.openWin('event'); await alice.clickName(/Lumberjack/, 0, 1000);
  check('events: a finished event shows its last results', /LEADERBOARD/.test(alice.title() || '') && has(alice, /Seed1\b/), alice.title() + ' ' + names(alice));
  const first = alice.slots().filter(s => /Seed/.test(s.name)).length;
  const next = alice.find(/Next|Page|▶|→/) || alice.slots().find(s => s.slot === 53 || s.slot === 50);
  check('events: the first page holds a full page of 21 entries', first === 21, first);
  const nx = alice.slots().find(s => /arrow/.test(s.type) && /Next|›|>/.test(s.name)) || alice.slots().find(s => /arrow/.test(s.type) && s.slot > 45);
  if (nx) { await alice.click(nx.slot, 0, 0, 900); }
  const second = alice.slots().filter(s => /Seed/.test(s.name)).length;
  check('events: the next page holds the other 9', second === 9, `${second} (${nx ? nx.name : 'no next button'})`);
  await alice.closeWin();

  // ================================================================ exploit clicks live
  const invBefore = alice.inventory.items().map(i => i.name + i.count).sort().join(',');
  await alice.openWin('town');
  const slotsList = noGlass(alice).map(s => s.slot);
  const raw = (bot, slot, button, mode) => { const w = bot.currentWindow; if (w) bot._client.write('window_click', { windowId: w.id, stateId: 0, slot, mouseButton: button, mode, changedSlots: [], cursorItem: undefined }); };
  for (const [button, mode] of [[0, 1], [1, 1], [0, 2], [1, 2], [8, 2], [40, 2], [0, 4], [1, 4], [0, 6], [0, 3], [2, 3], [0, 5], [1, 5]]) {
    for (const s of slotsList.slice(0, 6)) { raw(alice, s, button, mode); await sleep(60); if (!alice.currentWindow) await alice.openWin('town'); }
  }
  await sleep(800);
  await alice.closeWin(); await sleep(800);
  const invAfter = alice.inventory.items().map(i => i.name + i.count).sort().join(',');
  check('exploits: shift, number key, drop, double and middle clicks in the town menu take or move nothing', invBefore === invAfter, invBefore + ' vs ' + invAfter);
  await bob.openWin('business');
  for (const [button, mode] of [[0, 1], [0, 2], [0, 4], [0, 6], [2, 3]]) for (const s of noGlass(bob).map(x => x.slot).slice(0, 6)) { raw(bob, s, button, mode); await sleep(60); }
  await bob.closeWin();
  check('exploits: an employee cannot trigger owner buttons with odd clicks', num(`SELECT COUNT(*) FROM ${tbl('bz_businesses')} WHERE name='Acme'`) === 1);
  const errs = log().split('\n').filter(l => /ERROR|Exception/.test(l) && /Nexus(Towns|Businesses|Alliances|Events)/.test(l));
  check('server log: no errors from the four new plugins', errs.length === 0, errs.slice(0, 3).join(' / '));

  await books('after the functional part');
  for (const b of all) b.quit();
  save('s12');
  process.exit(0);
}

async function pay() {
  const t0 = num(`SELECT COALESCE(SUM(treasury),0) FROM ${tbl('tw_towns')}`);
  const before = log().length;
  consoleCmd('town admin tax'); await sleep(2500);
  const first = num(`SELECT COUNT(*) FROM ${tbl('tw_tax')}`);
  check('tax: the first run collects from every resident who owes', first >= 1, first);
  const t1 = num(`SELECT COALESCE(SUM(treasury),0) FROM ${tbl('tw_towns')}`);
  consoleCmd('town admin tax'); await sleep(2500);
  check('tax: a second run in the same period collects nothing', num(`SELECT COUNT(*) FROM ${tbl('tw_tax')}`) === first && num(`SELECT COALESCE(SUM(treasury),0) FROM ${tbl('tw_towns')}`) === t1);
  const dup = num(`SELECT COUNT(*) FROM (SELECT town, period, player FROM ${tbl('tw_tax')} GROUP BY town, period, player HAVING COUNT(*) > 1) x`);
  check('tax: no player was charged twice for a period', dup === 0, dup);
  const pays0 = num(`SELECT COUNT(*) FROM ${tbl('bz_pay')}`);
  const e0 = bank('Bob');
  consoleCmd('business payroll'); await sleep(2500);
  const pays1 = num(`SELECT COUNT(*) FROM ${tbl('bz_pay')}`);
  check('payroll: the first run pays the salary', pays1 > pays0 && bank('Bob') - e0 === 10000, `${pays1 - pays0} rows, bank ${bank('Bob') - e0}`);
  consoleCmd('business payroll'); await sleep(2500);
  check('payroll: a second run in the same period pays nothing', num(`SELECT COUNT(*) FROM ${tbl('bz_pay')}`) === pays1 && bank('Bob') - e0 === 10000);
  await books('after tax and payroll');
  save('s12-pay');
  process.exit(0);
}

async function verify() {
  const name = process.argv[3] || 'verify';
  const dupT = num(`SELECT COUNT(*) FROM (SELECT town, period, player FROM ${tbl('tw_tax')} GROUP BY town, period, player HAVING COUNT(*) > 1) x`);
  const dupB = num(`SELECT COUNT(*) FROM (SELECT business, period, player FROM ${tbl('bz_pay')} GROUP BY business, period, player HAVING COUNT(*) > 1) x`);
  check(`${name}: no double tax rows`, dupT === 0, dupT);
  check(`${name}: no double payroll rows`, dupB === 0, dupB);
  await books(name);
  save(`s12-${name}`);
  process.exit(0);
}

({ main, pay, verify })[MODE]().catch(e => { console.log('FATAL', e.stack); save('s12-crash'); process.exit(1); });
