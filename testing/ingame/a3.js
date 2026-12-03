// Claims, spawn protection, combat, crates, PlaceholderAPI, LuckPerms
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs'); const Vec3 = require('vec3');
const LOG = '/home/user/testserver/server.out';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
async function tryBreak(bot, pos) { const b = bot.blockAt(pos); if (!b || b.name === 'air') return 'no-block'; try { await bot.dig(b, true); } catch (e) { return 'err:' + e.message; } await sleep(700); const after = bot.blockAt(pos); return after ? after.name : 'unknown'; }
(async () => {
  consoleCmd('difficulty peaceful');
  const bot = make('Tester'); const rival = make('Rival'); await bot.ready; await rival.ready; await sleep(1500);
  consoleCmd('deop Rival'); consoleCmd('op Tester'); consoleCmd('gamemode survival Rival'); consoleCmd('gamemode survival Tester');
  consoleCmd('combat untag Tester'); consoleCmd('combat untag Rival'); consoleCmd('setblock 303 -61 301 stone'); consoleCmd('setblock 5 -61 5 grass_block');
  consoleCmd('tp Tester 300.5 -60 300.5'); consoleCmd('tp Rival 302.5 -60 300.5'); await sleep(2000); bot.take(); rival.take();
  // ---- Claims
  await bot.cmd('claim', 1500); const cl = bot.take();
  check('claims: /claim claims the chunk', /claim/i.test(cl) && !/can't|cannot|not/i.test(cl), cl);
  const target = new Vec3(303, -61, 301);
  consoleCmd('give Rival diamond_pickaxe 1'); await sleep(800);
  await rival.equip(rival.inventory.items().find(i => i.name === 'diamond_pickaxe'), 'hand');
  let r = await tryBreak(rival, target);
  check('claims: stranger cannot break blocks in the claim', r !== 'air', r + ' ' + rival.take());
  await bot.cmd('trust Rival', 1200); bot.take(); consoleCmd('setblock 303 -61 301 stone'); await sleep(1200);
  r = await tryBreak(rival, target);
  check('claims: trusted player can break blocks', r === 'air', r + ' ' + rival.take());
  await bot.openWin('claims');
  const myClaim = bot.slots().find(s => /claim/i.test(s.name) && s.type !== 'filled_map' && !/\+|map|borders|Trusted/i.test(s.name));
  console.log('   claims menu:', bot.slots().map(s => s.name).filter(n => n.trim()).join(' | '));
  if (myClaim) { await bot.click(myClaim.slot); console.log('   claim options:', bot.title(), '|', bot.slots().map(s => s.name).filter(n => n.trim()).join(' | ')); check('claims: claim opens its management menu', !!bot.currentWindow && !/CLAIMS › Tester$/.test(bot.title()), bot.title());
    const flags = bot.find(/Flags/i); if (flags) { await bot.click(flags.slot); console.log('   flags:', bot.slots().map(s => s.name + ':' + (s.lore[0] || '')).filter(n => n.trim() !== ':').join(' | ')); check('claims: flags menu opens', /flag/i.test(bot.title() || ''), bot.title()); } }
  await bot.closeWin();
  await bot.openWin('claims'); await bot.clickName(/Claim map/); check('claims: map opens', /map/i.test(bot.title() || ''), bot.title()); await bot.closeWin();

  // ---- Spawn protection
  consoleCmd('tp Rival 3.5 -60 3.5'); await sleep(1500);
  r = await tryBreak(rival, new Vec3(5, -61, 5));
  check('spawn: protection stops non-op breaking blocks at spawn', r !== 'air', r + ' ' + rival.take());

  // ---- PlaceholderAPI
  await bot.cmd('sethome papitest', 1000);
  let out = await consoleOut('papi parse Tester %nexus_homes_count% %nexus_core_balance_formatted% %nexus_claims_chunks% %nexus_combat_pvp%');
  console.log('   papi:', out.trim().split('\n').slice(-2).join(' / '));
  check('papi: %nexus_...% placeholders resolve', /\d+ \$[\d,\.]+ 1 /.test(out) && !/%nexus_/.test(out.split('\n').slice(1).join('\n')), out);

  // ---- LuckPerms limit
  await consoleOut('lp user Rival permission set nexushomes.limit.1 true', 1500);
  await rival.cmd('sethome one', 1000); rival.take(); await rival.cmd('sethome two', 1000); const lim = rival.take();
  check('luckperms: nexushomes.limit.1 blocks a second home', /limit|maximum|can't|cannot/i.test(lim), lim);
  await consoleOut('lp user Rival meta set nexushomes-limit 2', 1500);
  await rival.cmd('sethome two', 1000); const lim2 = rival.take();
  check('luckperms: meta nexushomes-limit 2 allows a second home', /Home two set/.test(lim2), lim2);
  await consoleOut('lp user Rival permission unset nexushomes.limit.1'); await consoleOut('lp user Rival meta unset nexushomes-limit');

  // ---- Crates
  consoleCmd('tp Tester 2.5 -60 0.5'); await sleep(1500);
  await consoleOut('crate givekey Tester vote 1 physical'); await consoleOut('crate givekey Tester vote 1 virtual');
  const key = bot.inventory.items().find(i => /key/i.test(JSON.stringify(i.components || i.customName || '')) || i.name === 'tripwire_hook');
  check('crates: physical key received', !!key, bot.inventory.items().map(i => i.name).join(','));
  const invBefore = bot.inventory.items().reduce((a, i) => a + i.count, 0);
  if (key) await bot.equip(key, 'hand');
  const crateBlock = bot.blockAt(new Vec3(4, -60, 0));
  await bot.lookAt(crateBlock.position.offset(0.5, 0.5, 0.5)); await sleep(300);
  await bot.activateBlock(crateBlock).catch(e => console.log('   activate', e.message)); await sleep(1500);
  console.log('   crate opened:', bot.title(), '|', [...new Set(bot.slots().map(s => s.name))].join(' | '));
  check('crates: right-clicking the crate with a key opens the animation', /Vote|Opening|crate/i.test(bot.title() || ''), bot.title() + ' ' + bot.take());
  await sleep(7000); const prizeMsg = bot.take();
  await bot.closeWin(); await sleep(500);
  check('crates: prize given and key used', /won|prize|got|received/i.test(prizeMsg) && !bot.inventory.items().some(i => i.name === key?.name && i.count === key?.count && key.name === 'tripwire_hook'), prizeMsg);
  await bot.openWin('crate'); const vc = bot.find(/Vote Crate/);
  check('crates: menu shows 1 virtual key', vc && /Virtual keys: 1/.test(vc.lore.join(' ')), vc && vc.lore.join(' / '));
  await bot.click(vc.slot, 1, 0, 900); check('crates: right-click previews prizes', /Preview|Prizes|Vote/i.test(bot.title() || '') && bot.slots().length > 3, bot.title());
  console.log('   preview:', bot.slots().map(s => s.name + (s.lore.find(l => /%/.test(l)) ? ' ' + s.lore.find(l => /%/.test(l)) : '')).filter(n => n.trim()).join(' | '));
  await bot.closeWin(); await bot.openWin('crate'); await bot.clickName(/Vote Crate/, 0, 7000);
  const vmsg = bot.take(); await bot.closeWin();
  check('crates: menu left-click opens with a virtual key', /won|prize|got|received/i.test(vmsg), vmsg);
  out = await consoleOut('crate keys Tester'); check('crates: virtual key consumed', /vote\D*0/i.test(out), out.split('\n').slice(-4).join(' / '));
  // hologram: the built-in text displays (a9.js checks the DecentHolograms provider). With DecentHolograms on the
  // server, switch this check to the built-in provider for a moment.
  const cratesCfg = '/home/user/testserver/plugins/NexusCrates/config.yml';
  const cratesOrig = require('fs').readFileSync(cratesCfg, 'utf8');
  if (/provider: auto/.test(cratesOrig) && require('fs').existsSync('/home/user/testserver/plugins/DecentHolograms')) {
    require('fs').writeFileSync(cratesCfg, cratesOrig.replace('provider: auto', 'provider: builtin')); await consoleOut('crate reload', 2500);
  }
  out = await consoleOut('execute positioned 4 -60 0 run data get entity @e[type=text_display,limit=1,sort=nearest] text');
  if (require('fs').readFileSync(cratesCfg, 'utf8') !== cratesOrig) { require('fs').writeFileSync(cratesCfg, cratesOrig); await consoleOut('crate reload', 1500); }
  check('crates: hologram text display exists above crate', /Vote Crate/.test(out), out.slice(-300));

  // ---- Combat
  consoleCmd('tp Tester 500.5 -60 500.5'); consoleCmd('tp Rival 501.5 -60 500.5'); await sleep(2000); bot.take(); rival.take();
  await bot.openWin('combat'); const prot = bot.find(/New-player protection/);
  if (prot) { await bot.click(prot.slot, 0, 0, 900); if (bot.find(/Confirm/)) await bot.clickName(/Confirm/, 0, 900); }
  await bot.closeWin();
  await rival.openWin('combat'); const prot2 = rival.find(/New-player protection/);
  if (prot2) { await rival.click(prot2.slot, 0, 0, 900); if (rival.find(/Confirm/)) await rival.clickName(/Confirm/, 0, 900); }
  await rival.closeWin(); bot.take(); rival.take();
  const rEnt = bot.nearestEntity(e => e.type === 'player' && e.username === 'Rival');
  const hp0 = rival.health; let minHp = hp0; rival.on('health', () => { minHp = Math.min(minHp, rival.health); });
  await bot.lookAt(rEnt.position.offset(0, 1.5, 0)); bot.attack(rEnt); await sleep(1200);
  check('combat: hit lands outside protected areas', minHp < hp0, `${hp0} -> min ${minHp} ${rival.take()}`);
  out = await consoleOut('papi parse Rival %nexus_combat_tagged% %nexus_combat_opponent%');
  check('combat: both players tagged (papi)', /true Tester|yes Tester/i.test(out), out.split('\n').slice(-2).join(' / '));
  await rival.cmd('spawn', 1500); const sp = rival.take();
  check('combat: /spawn blocked while tagged', /combat/i.test(sp) && Math.abs(rival.entity.position.x - 501.5) < 3, sp);
  await rival.openWin('combat'); const st = rival.find(/combat/i); check('combat: menu shows tag timer', st && /In combat|left|Tester/i.test(st.name + st.lore.join(' ')), st && st.name + ' ' + st.lore.join(' / ')); await rival.closeWin();
  const n0 = logSize(); rival.quit(); await sleep(2500);
  const ql = logSince(n0); check('combat: logging out in combat is punished', /combat|killed|logged/i.test(ql), ql.split('\n').filter(l => /Rival|combat/i.test(l)).join(' / '));
  const rival2 = make('Rival'); await rival2.ready; await sleep(2000);
  console.log('   rival rejoin:', rival2.take().split('\n').slice(-4).join(' / '), 'health', rival2.health);
  await bot.cmd('pvp off', 1000); const po = bot.take(); check('combat: /pvp off refused while tagged or toggled', /pvp|combat/i.test(po), po);
  save('claims-combat-crates-integrations'); bot.quit(); rival2.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('claims-combat-crates-integrations'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('claims-combat-crates-integrations'); process.exit(3); }, 200000);
