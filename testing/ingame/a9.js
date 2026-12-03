// Phase 6 on a live server with the real external plugins: WorldEdit selection claims, BlueMap markers (warps, spawns,
// claims), DecentHolograms crate holograms, Multiverse worlds across a restart, AuraSkills hand-over, MythicMobs mobs in
// quest objectives, ExcellentCrates next to NexusCrates, Skript and DeluxeMenus running Nexus commands, TAB showing
// Nexus placeholders.
// Run: ./reset.sh && ./srv.sh stop && python3 a9-setup.py && ./srv.sh start && node a9.js
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const http = require('http');
const { execFileSync } = require('child_process');
const LOG = '/home/user/testserver/server.out';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function papi(who, text) { const out = await consoleOut(`papi parse ${who} ${text}`, 1200); const l = out.trim().split('\n').filter(x => /^\[\d\d:\d\d:\d\d INFO\]: /.test(x) && !/\]: \[[A-Za-z]+\] /.test(x)).pop() || ''; return l.replace(/^\[[^\]]*\]:?\s*/, ''); }
const tp = (who, x, z, y = -60) => consoleCmd(`execute in minecraft:overworld run minecraft:tp ${who} ${x} ${y} ${z}`);
const get = (url) => new Promise(res => http.get(url, r => { let b = ''; r.on('data', d => b += d); r.on('end', () => res(b)); }).on('error', () => res('')));
async function markers(map = 'world') { try { return JSON.parse(await get(`http://127.0.0.1:8100/maps/${map}/live/markers.json`)); } catch (e) { return {}; } }
async function waitFor(fn, ms = 15000) { const end = Date.now() + ms; while (Date.now() < end) { const v = await fn(); if (v) return v; await sleep(1000); } return null; }
const srv = (a) => execFileSync(`${__dirname}/srv.sh`, [a], { stdio: 'ignore' });
const NOISE = /\]:\s+at |Geyser|STUN|floodgate|moved too quickly|tunnel through proxy|minecraftservices|Services are unavailable|Failed to connect|ViaVersion|Essentials|Skript.*github|api\.github\.com|PlaceholderAPI\] Failed|nightcore|DeluxeMenus\] (Could not setup|Found 'data')|Hologram provider not found|plugin-induced|TAB\] .*update|BlueMap.*(update|version)|ExcellentCrates\] Lang|is not supported by|^\s*at |Caused by|\.\.\. \d+ more|CompletionException|IOException: Server returned/;

(async () => {
  let out;
  const n0 = logSize();
  let bot = make('Tester'); await bot.ready; await sleep(1500);
  consoleCmd('op Tester'); consoleCmd('gamemode creative Tester'); consoleCmd('eco set Tester 10000');
  tp('Tester', '2010.5', '2010.5'); await sleep(2000); bot.take();

  // ---------------------------------------------------------------- WorldEdit: /claim selection
  await bot.cmd('claim selection', 900); out = bot.take();
  check('worldedit: no selection yet is explained', /Select an area with WorldEdit first/.test(out), out);
  await bot.cmd('/pos1 2000,-60,2000', 700); await bot.cmd('/pos2 2040,-60,2030', 900); bot.take();
  await bot.cmd('claim selection', 1200); out = bot.take();
  check('worldedit: preview lists the chunks (6 new) and claims nothing', /covers 6 chunks: 6 new, 0 already yours/.test(out), out);
  check('worldedit: preview claimed nothing', (await papi('Tester', '%nexus_claims_chunks%')) === '0');
  await bot.cmd('claim selection confirm', 1500); out = bot.take();
  check('worldedit: confirm claims every chunk at once', /Claimed 6 chunks/.test(out), out);
  out = await papi('Tester', '%nexus_claims_chunks% %nexus_claims_count%');
  check('worldedit: one claim of 6 chunks', out === '6 1', out);
  await bot.cmd('claim selection confirm', 1200); out = bot.take();
  check('worldedit: selecting the same area again claims nothing new', /already own every chunk/.test(out), out);
  await bot.cmd('/pos2 2400,-60,2400', 900); bot.take();
  await bot.cmd('claim selection', 1200); out = bot.take();
  check('worldedit: too big a selection refused', /The most at once is 64/.test(out), out);

  // ---------------------------------------------------------------- BlueMap markers
  consoleCmd('setblock 2020 -60 2050 stone'); tp('Tester', '2020.5', '2050.5', -59); await sleep(1500);
  await bot.cmd('setwarp mapwarp', 1500); bot.take();
  let m = await waitFor(async () => { const j = await markers(); return j['nexus-warps'] && j['nexus-warps'].markers['warp-mapwarp'] ? j : null; });
  check('bluemap: warp marker appears', !!m, m ? Object.keys(m) : 'no marker');
  if (m) {
    const w = m['nexus-warps'].markers['warp-mapwarp'];
    check('bluemap: warp marker at the warp with its name', Math.abs(w.position.x - 2020.5) < 1 && w.label === 'mapwarp', JSON.stringify(w).slice(0, 300));
    check('bluemap: spawn marker', !!(m['nexus-spawns'] && Object.keys(m['nexus-spawns'].markers).length >= 1), Object.keys(m));
    const claims = m['nexus-claims'] ? Object.values(m['nexus-claims'].markers) : [];
    check('bluemap: claim drawn as one area with owner', claims.length === 1 && /Tester/.test(claims[0].label) && claims[0].type === 'shape', JSON.stringify(claims).slice(0, 300));
    if (claims.length) {
      const xs = claims[0].shape.map(p => p.x), zs = claims[0].shape.map(p => p.z);
      check('bluemap: claim area covers the 3x2 chunks', Math.min(...xs) === 2000 && Math.max(...xs) === 2048 && Math.min(...zs) === 2000 && Math.max(...zs) === 2032, JSON.stringify(claims[0].shape));
    }
  }
  await bot.cmd('delwarp mapwarp', 1200); bot.take();
  m = await waitFor(async () => { const j = await markers(); return !(j['nexus-warps'] && j['nexus-warps'].markers['warp-mapwarp']) ? j : null; });
  check('bluemap: deleted warp leaves the map', !!m);

  // ---------------------------------------------------------------- DecentHolograms
  // DecentHolograms shows its lines as (packet) armor stands; "dh list" only lists holograms saved to its files, and
  // Nexus never saves them, so the lines above the crate are checked instead.
  const crateLines = () => Object.values(bot.entities).filter(e => e.position.distanceTo(new (require('vec3').Vec3)(4.5, -59, 0.5)) < 3);
  tp('Tester', '6.5', '2.5'); await sleep(2500);
  let holo = crateLines();
  check('decentholograms: crate hologram lines come from DecentHolograms', holo.filter(e => e.name === 'armor_stand').length === 3
    && !holo.some(e => e.name === 'text_display') && /Vote Crate/.test(JSON.stringify(holo.map(e => e.metadata))), holo.map(e => e.name).join(','));
  consoleCmd('ncrate reload'); await sleep(2500);
  holo = crateLines();
  check('decentholograms: a crate reload replaces them (no duplicates)', holo.filter(e => e.name === 'armor_stand').length === 3, holo.map(e => e.name).join(','));

  // ---------------------------------------------------------------- ExcellentCrates next to NexusCrates
  await bot.cmd('ncrate', 1200); out = bot.title() || ''; await bot.closeWin();
  check('excellentcrates: /ncrate opens the Nexus crates menu', /crate/i.test(out), out);
  out = await consoleOut('nexus integrations', 1500);
  check('excellentcrates: detected and active', /ExcellentCrates 7\.2\.0/.test(out), out.slice(0, 300));

  // ---------------------------------------------------------------- AuraSkills hand-over
  consoleCmd('skills skill setlevel Tester mining 7'); await sleep(1500);
  out = await papi('Tester', '%nexus_skills_mining_level%');
  check('auraskills: Nexus skill placeholders show the AuraSkills level', out === '7', out);
  await bot.cmd('nskills', 1200); out = bot.title() || ''; await bot.closeWin(); bot.take();
  check('auraskills: /nskills opens the Nexus skills menu', /skill/i.test(out), out);
  out = await consoleOut('skills', 1200);
  check('auraskills: /skills stays AuraSkills (NexusSkills is /nskills)', !/Unknown subcommand|NEXUS|NexusSkills/.test(out) && /AuraSkills|skill|Console may not execute/i.test(out), out.slice(-300));

  // ---------------------------------------------------------------- MythicMobs in a quest objective
  consoleCmd('gamemode survival Tester'); consoleCmd('give Tester netherite_sword'); await sleep(800);
  const sword = bot.inventory.items().find(i => i.name === 'netherite_sword'); if (sword) await bot.equip(sword, 'hand');
  tp('Tester', '2100.5', '2100.5'); await sleep(1500); bot.take();
  consoleCmd('mm mobs spawn NexusTestPig 1 world,2102,-60,2100'); await sleep(1500);
  const pig = bot.nearestEntity(e => e.name === 'pig');
  check('mythicmobs: test mob spawned', !!pig);
  for (let i = 0; i < 8 && pig && pig.isValid; i++) { await bot.lookAt(pig.position.offset(0, 0.5, 0)); bot.attack(pig); await sleep(600); }
  await sleep(1500); out = bot.take();
  check('mythicmobs: killing a MythicMobs mob completes the quest objective', /Live mythic/.test(out), out);

  // ---------------------------------------------------------------- Skript, DeluxeMenus, TAB
  await bot.cmd('sknexus', 1200); out = bot.take();
  check('skript: a script runs a Nexus command for the player', /\$[\d,]+/.test(out), out);
  await bot.openWin('nexustest');
  check('deluxemenus: its menu opens', /DM Nexus test/.test(bot.title() || ''), bot.title());
  await bot.click(0, 0, 0, 1500);
  check('deluxemenus: its button opens the Nexus warps menu', /warp/i.test(bot.title() || ''), bot.title());
  await bot.closeWin();
  await sleep(3000);
  const header = bot.tablist && bot.tablist.header ? bot.tablist.header.toString() : '';
  check('tab: tab list header shows a Nexus placeholder', /Nexus chunks: 6/.test(header), header);

  // ---------------------------------------------------------------- Multiverse world across a restart
  out = await consoleOut('mv create mvtest normal --world-type flat', 8000);
  check('multiverse: test world created', /mvtest/.test(out), out.slice(-300));
  consoleCmd('mv tp Tester mvtest'); await sleep(3000);
  consoleCmd('gamemode creative Tester'); await sleep(500);
  await bot.cmd('setwarp mvwarp', 1500); out = bot.take();
  check('multiverse: warp set in the Multiverse world', /mvwarp/.test(out), out);
  bot.quit(); await sleep(1000);
  srv('stop'); srv('start'); await sleep(3000);
  bot = make('Tester'); await bot.ready; await sleep(2000); bot.take();
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 0.5 -60 0.5'); await sleep(1500);
  await bot.cmd('warp mvwarp', 6000); out = bot.take();
  out = await consoleOut('getpos Tester', 1500);
  check('multiverse: after a restart the warp leads into the Multiverse world', /mvtest/.test(out), out.slice(-300));

  const errors = logSince(n0).split('\n').filter(l => /(ERROR|SEVERE|WARN)\]/.test(l) && !NOISE.test(l));
  check('no errors from Nexus or the integrations during the test', errors.length === 0, errors.slice(0, 6).join(' / '));
  bot.quit();
  save('phase6-integrations');
  await sleep(500);
  process.exit(0);
})();
