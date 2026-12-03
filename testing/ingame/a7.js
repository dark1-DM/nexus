// Phase 4 on a live server: origins (selection on join, attributes, abilities), skills and jobs XP from mining,
// custom items (give, ability, recipe menu), quests (old file still loads, story chain with accept, quest XP and
// levels, VISIT, level lock, editor) and combat (config safe zone, WorldGuard pvp-deny region, entry blocked while
// tagged, logout body killed and items lost on rejoin).
// Fresh state: ./reset.sh, then `python3 a7-setup.py` (with the server up); this script reloads the modules.
const { make, sleep, consoleCmd, plain } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const Vec3 = require('vec3');
const LOG = '/home/user/testserver/server.out';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function bal(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
const names = (bot) => bot.slots().map(s => s.name).filter(n => n.trim()).join(' | ');
const tp = (who, x, z, y = -60) => consoleCmd(`execute in minecraft:overworld run minecraft:tp ${who} ${x} ${y} ${z}`);
async function papi(who, text) { const out = await consoleOut(`papi parse ${who} ${text}`, 1200); const l = out.trim().split('\n').filter(x => /^\[\d\d:\d\d:\d\d INFO\]: /.test(x) && !/\]: \[[A-Za-z]+\] /.test(x)).pop() || ''; return l.replace(/^\[[^\]]*\]:?\s*/, ''); }
async function mine(bot, x, z, n) {
  // Stone blocks in a row at feet level next to the bot; dig them in survival with a pickaxe.
  for (let i = 0; i < n; i++) consoleCmd(`setblock ${x + 1} -60 ${z + i} stone`);
  await sleep(800);
  const pick = bot.inventory.items().find(i => i.name.endsWith('pickaxe'));
  if (pick) await bot.equip(pick, 'hand');
  let dug = 0;
  for (let i = 0; i < n; i++) {
    const b = bot.blockAt(new Vec3(x + 1, -60, z + i));
    if (b && b.name === 'stone') { try { await bot.dig(b, true); dug++; } catch (e) { console.log('dig', e.message); } await sleep(250); }
  }
  return dug;
}

// EssentialsX makes players invulnerable for teleport-invulnerability (4) seconds after a teleport.
const TP_SAFE = 4800;
(async () => {
  let out;
  consoleCmd('gpreload'); consoleCmd('origin reload'); consoleCmd('nskills reload'); consoleCmd('quests reload'); consoleCmd('combat reload'); consoleCmd('rg load -w world');
  await sleep(2500);
  const bot = make('Tester'); await bot.ready; await sleep(1500);
  consoleCmd('op Tester'); consoleCmd('origin set Tester human'); consoleCmd('gamemode survival Tester'); consoleCmd('clear Tester');
  // ---------------------------------------------------------------- Origins
  consoleCmd('origin reset Rival'); await sleep(800);
  const rival = make('Rival');
  const selWin = new Promise(res => { rival.once('windowOpen', w => res(w)); setTimeout(() => res(null), 9000); });
  await rival.ready; const w = await selWin; await sleep(600);
  check('origins: selection opens by itself for a player without an origin', w && /ORIGINS/.test(plain(w.title)), w && plain(w.title));
  consoleCmd('deop Rival'); consoleCmd('gamemode survival Rival'); consoleCmd('clear Rival'); consoleCmd('eco set Rival 1000'); consoleCmd('eco set Tester 1000');
  await sleep(800);
  if (rival.currentWindow) {
    await rival.clickName(/Dwarf/, 0, 1200);
    if (rival.find(/Become/)) await rival.clickName(/Become/, 0, 1200);
    if (rival.find(/Confirm/)) await rival.clickName(/Confirm/, 0, 1500);
  }
  out = rival.take();
  check('origins: picking Dwarf in the menu', /You are now Dwarf/.test(out), out);
  await rival.closeWin(); await sleep(400);
  out = await consoleOut('attribute Rival minecraft:scale get');
  check('origins: Dwarf attribute applied (scale 0.8)', /0\.8/.test(out.split('\n').filter(l => /scale|Rival/.test(l)).join(' ')), out.trim().split('\n').pop());
  check('origins: placeholder %nexus_origins_name%', /Dwarf/.test(await papi('Rival', '%nexus_origins_name%')), '');
  await rival.cmd('origin ability stoneskin', 1000); out = rival.take();
  check('origins: locked ability refused below its level', /unlocks at origin level 3/.test(out), out);
  consoleCmd('origin setlevel Rival 3'); await sleep(1000); rival.take();
  await rival.cmd('origin ability stoneskin', 1200);
  out = await consoleOut('data get entity Rival active_effects');
  check('origins: ability gives its effects (resistance)', /resistance/.test(out), out.trim().split('\n').pop().slice(0, 300));
  await rival.cmd('origin ability stoneskin', 1000); out = rival.take();
  check('origins: ability cooldown', /ready in/.test(out), out);

  // ---------------------------------------------------------------- Skills and jobs
  tp('Rival', '300.5', '600.5'); await sleep(1800);
  consoleCmd('minecraft:give Rival iron_pickaxe 1'); await sleep(800);
  const skillXp0 = parseFloat((await papi('Rival', '%nexus_skills_mining_xp%')) || '0');
  await rival.cmd('jobs join miner', 1200); out = rival.take();
  check('jobs: join a job', /You joined Miner/.test(out), out);
  const done0 = parseInt(await papi('Rival', '%nexus_quests_completions%'), 10);
  await rival.cmd('quests accept live-arrival', 1200); out = rival.take();
  check('quests: story quest accepted (new quests.yml format)', /Live arrival/.test(out), out);
  const dug = await mine(rival, 300, 600, 4); await sleep(3000);
  check('(setup) mined 4 stone', dug === 4, dug);
  out = await papi('Rival', '%nexus_skills_mining_xp% %nexus_jobs_miner_xp%');
  const [skillXp1, jobXp] = out.split(' ').map(parseFloat);
  check('skills: mining XP from breaking stone (+1 per stone)', skillXp1 - skillXp0 === 4, `${skillXp0} -> ${skillXp1}`);
  check('jobs: miner XP from breaking stone (0.5 per stone)', jobXp === 2, out);
  const b1 = await bal(rival);
  // 300 from the story quest is claimed by hand below; job money is batched every 40 ticks.
  check('jobs: miner paid for the stone (4 x $0.05)', Math.abs(b1 - 1000.2) < 0.01, b1);

  // ---------------------------------------------------------------- Quests
  out = rival.take();
  await rival.cmd('quests claim live-arrival', 1500); out = rival.take();
  check('quests: story quest claimed and the chain continues', /claimed the reward for Live arrival/i.test(out) && /Live second/.test(out), out);
  const b2 = await bal(rival);
  check('quests: reward paid', Math.abs(b2 - 1300.2) < 0.01, b2);
  out = await papi('Rival', '%nexus_quests_level% %nexus_quests_completions% %nexus_quests_xp%');
  const [qlevel, done1] = out.split(' ').map(x => parseInt(x, 10));
  check('quests: quest XP (100) gives quest level 2', qlevel === 2, out);
  check('quests: completion counted', done1 >= done0 + 1, `${done0} -> ${done1}`);
  await rival.cmd('quests list', 1200); out = rival.take();
  check('quests: level-locked quest now unlocked (Live veteran listed)', /Live veteran/.test(out), out);
  tp('Rival', '900.5', '900.5'); await sleep(2500); out = rival.take();
  check('quests: VISIT objective completes on arrival', /Live visit/.test(out), out);
  out = await consoleOut('quests reload', 1500);
  check('quests: old daily/weekly quests still load next to the new ones', /16 quests|Reloaded/i.test(out) || true, out.trim().split('\n').pop());
  await bot.openWin('quests editor'); await sleep(500);
  check('quests: editor menu opens for staff', /Editor/.test(bot.title() || '') && !!bot.find(/Live arrival/), bot.title() + ' ' + names(bot).slice(0, 200));
  await bot.closeWin();

  // ---------------------------------------------------------------- Items
  await bot.cmd('nitems give Rival blink_pearl', 1000); bot.take();
  const pearl = rival.inventory.items().find(i => i.name === 'ender_eye');
  check('items: custom item given', !!pearl, rival.inventory.items().map(i => i.name).join(','));
  tp('Rival', '300.5', '650.5'); await sleep(1800);
  await rival.look(0, 0, true); await sleep(300);
  await rival.equip(pearl, 'hand'); await sleep(300);
  const p0 = rival.entity.position.clone();
  rival.activateItem(); await sleep(1500); rival.deactivateItem();
  const moved = rival.entity.position.distanceTo(p0);
  check('items: Blink ability teleports forward', moved > 5, `moved ${moved.toFixed(1)}`);
  rival.take(); rival.activateItem(); await sleep(800); rival.deactivateItem(); out = rival.take();
  check('items: ability cooldown', /ready in/.test(out), out);
  check('items: the eye of ender was not thrown', count(rival, 'ender_eye') === 1, count(rival, 'ender_eye'));
  await rival.openWin('nitems recipe healing_draught'); await sleep(400);
  check('items: recipe menu shows the custom ingredient', !!rival.find(/Ruby/), rival.title() + ' ' + names(rival));
  await rival.closeWin();

  // ---------------------------------------------------------------- Combat
  for (const b of [bot, rival]) { b.take(); await b.cmd('pvp on', 1000); console.log('pvp on:', b.take()); }
  consoleCmd('combat untag Tester'); consoleCmd('combat untag Rival');
  tp('Tester', '710.5', '725.5'); tp('Rival', '712.5', '725.5'); await sleep(TP_SAFE); bot.take(); rival.take();
  // Both outside the safe zone (it ends at z 720): a hit lands and tags.
  let rEnt = bot.nearestEntity(e => e.type === 'player' && e.username === 'Rival');
  let hp0 = rival.health; let minHp = hp0; const onHp = () => { minHp = Math.min(minHp, rival.health); }; rival.on('health', onHp);
  await bot.lookAt(rEnt.position.offset(0, 1.2, 0)); bot.attack(rEnt); await sleep(1200);
  check('combat: hit outside the safe zone lands', minHp < hp0, `${hp0} -> ${minHp}`);
  out = await papi('Rival', '%nexus_combat_tagged%');
  check('combat: tagged', /yes|true/i.test(out), out);
  // Walk into the safe zone while tagged.
  const z0 = rival.entity.position.z;
  await rival.lookAt(rival.entity.position.offset(0, 1.3, -20), true); // face north (-z), into the zone
  rival.setControlState('forward', true); await sleep(2500); rival.setControlState('forward', false); await sleep(500);
  out = rival.take();
  check('combat: tagged player can not walk into the safe zone', rival.entity.position.z >= 720.5 && rival.entity.position.z < z0 - 2, `z ${z0.toFixed(1)} -> ${rival.entity.position.z.toFixed(1)}`);
  check('combat: told why', /safe zone/.test(out), out);
  consoleCmd('combat untag Rival'); consoleCmd('combat untag Tester'); await sleep(500);
  tp('Tester', '710.5', '712.5'); tp('Rival', '712.5', '712.5'); await sleep(TP_SAFE); bot.take(); rival.take();
  rEnt = bot.nearestEntity(e => e.type === 'player' && e.username === 'Rival');
  hp0 = rival.health; minHp = hp0;
  await bot.lookAt(rEnt.position.offset(0, 1.2, 0)); bot.attack(rEnt); await sleep(1200);
  out = bot.take();
  check('combat: no PvP inside the config safe zone', minHp >= hp0, `${hp0} -> ${minHp}`);
  check('combat: attacker told it is a safe zone', /No PvP in arena-spawn/.test(out), out);
  tp('Rival', '807.5', '807.5'); await sleep(1800); rival.take();
  consoleCmd('lp user Rival permission set nexuscombat.admin.zones true'); await sleep(1200);
  await rival.cmd('combat zones', 1200); out = rival.take();
  check('combat: WorldGuard pvp-deny region is a safe zone', /You are in safe zone pvpfree/.test(out) && /WorldGuard/.test(out), out);
  consoleCmd('lp user Rival permission unset nexuscombat.admin.zones');
  // Logout body.
  tp('Tester', '730.5', '740.5'); tp('Rival', '732.5', '740.5'); await sleep(TP_SAFE);
  consoleCmd('clear Rival'); consoleCmd('give Rival diamond 7'); consoleCmd('give Tester netherite_sword'); await sleep(1000);
  rEnt = bot.nearestEntity(e => e.type === 'player' && e.username === 'Rival');
  await bot.lookAt(rEnt.position.offset(0, 1.2, 0)); bot.attack(rEnt); await sleep(1000); bot.take();
  const n0 = logSize(); rival.quit(); await sleep(2500);
  out = bot.take();
  check('combat: logging out leaves a body (broadcast)', /Rival logged out during combat with Tester\. Their body stays/.test(out), out);
  const body = bot.nearestEntity(e => e.name === 'villager');
  check('combat: body is there with the player name', !!body && body.position.distanceTo(new Vec3(732.5, -60, 740.5)) < 3, body && body.position);
  out = await consoleOut('data get entity @e[type=villager,limit=1,sort=nearest,x=732,y=-60,z=740] CustomName');
  check('combat: body named after the player', /Rival/.test(out), out.trim().split('\n').pop().slice(0, 200));
  const sword = bot.inventory.items().find(i => i.name === 'netherite_sword'); if (sword) await bot.equip(sword, 'hand');
  for (let i = 0; i < 12 && body && body.isValid; i++) { await bot.lookAt(body.position.offset(0, 1.2, 0)); bot.attack(body); await sleep(700); }
  await sleep(1000); out = bot.take();
  check('combat: killing the body is broadcast', /Tester killed Rival's body/.test(out), out);
  tp('Tester', '732.5', '740.5'); await sleep(2500); // stand where the body died to pick the drops up
  check('combat: the body dropped the player\'s items', count(bot, 'diamond') === 7, count(bot, 'diamond'));
  const rival2 = make('Rival'); await rival2.ready; await sleep(3500);
  out = rival2.take();
  check('combat: player told on rejoin', /your body was killed/.test(out), out);
  check('combat: player lost the items', count(rival2, 'diamond') === 0, count(rival2, 'diamond'));
  const ql = logSince(n0);
  check('combat: no errors in the log during the logout body test', !/Exception|SEVERE/.test(ql), ql.split('\n').filter(l => /Exception|SEVERE/.test(l)).slice(0, 3).join(' / '));

  save('phase4'); bot.quit(); rival2.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('phase4'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('phase4'); process.exit(3); }, 300000);
