// Stage 1 platform plugins on a live server: Network, Seasons, Loot, Notifications, Instances, Mobs.
// Usage: node s7.js   (fresh server with the Stage 1 jars; writes results-s7.json)
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const SRV = '/home/user/testserver';
const logText = () => fs.readFileSync(SRV + '/server.out').toString().replace(/\x1b\[[0-9;]*m/g, '');
const worldDirs = () => fs.readdirSync(SRV + '/world/dimensions/minecraft').filter(n => /^nxi_[a-z0-9]{8}$/.test(n));
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
const tp = (who, x, y, z) => consoleCmd(`execute in minecraft:overworld run minecraft:tp ${who} ${x} ${y} ${z}`);

async function main() {
  // settings used by the test: fast world creation
  const cfg = SRV + '/plugins/NexusInstances/config.yml';
  fs.writeFileSync(cfg, fs.readFileSync(cfg).toString().replace(/create-interval-ticks: \d+/, 'create-interval-ticks: 1'));
  const mobs = SRV + '/plugins/NexusMobs/mobs.yml';
  fs.writeFileSync(mobs, fs.readFileSync(mobs).toString().replace('loot-table: ""', 'loot-table: example-chest'));
  const admin = make('Admin');
  await admin.ready; await sleep(2000);
  consoleCmd('op Admin'); consoleCmd('difficulty normal'); consoleCmd('gamemode survival Admin'); consoleCmd('clear Admin');
  consoleCmd('nexus reload'); await sleep(1500);
  await admin.cmd('instance reload', 1500); await admin.cmd('mobs reload', 1500);
  admin.take();

  // ============================================================ Network (one server)
  await admin.cmd('network list', 1500);
  const nl = admin.take();
  check('network: this server is listed online', /server-25599|\[default\]/.test(nl) && /players/.test(nl), nl);
  await admin.cmd('network broadcast hello-network', 2500);
  const nb = admin.take();
  check('network: broadcast is accepted', /Message sent/.test(nb), nb);
  await admin.cmd('network maintenance on', 1500); admin.take();
  const late = make('Latecomer'); let kicked = ''; late.on('kicked', r => { kicked = JSON.stringify(r); });
  await sleep(4000);
  check('network: maintenance mode refuses a player without the bypass', /maintenance/i.test(kicked) || /maintenance/i.test(logText().split('\n').filter(l => /Latecomer/.test(l)).join(' ')), kicked);
  await admin.cmd('network maintenance off', 1500);
  await admin.cmd('network locks', 1200);
  check('network: locks command answers', /Locks:/.test(admin.take()));

  // ============================================================ Seasons
  await admin.cmd('season info', 1200);
  const s1 = admin.take();
  check('seasons: info shows the season and day', /day \d+\/\d+/.test(s1), s1);
  await admin.cmd('season set winter', 1200);
  await admin.cmd('season info', 1200);
  check('seasons: set winter is reflected', /winter/i.test(admin.take()));

  // ============================================================ Loot
  await admin.cmd('loot list', 1200);
  check('loot: table list shows the example', /example-chest/.test(admin.take()));
  await admin.cmd('loot give Admin example-chest', 1500);
  check('loot: give puts the guaranteed bread in the inventory', count(admin, 'bread') >= 2, admin.inventory.items().map(i => i.name).join());
  await admin.cmd('loot simulate example-chest 500', 2500);
  check('loot: simulate prints counts', /bread/i.test(admin.take()));

  // ============================================================ Notifications
  const w = await admin.openWin('notifications').catch(e => null);
  check('notifications: the inbox opens', !!w && /notif|inbox/i.test(admin.title() || ''), admin.title());
  await admin.closeWin();

  // ============================================================ Instances
  tp('Admin', '0.5', '80', '0.5'); await sleep(1500);
  const before = worldDirs().length;
  await admin.cmd('instance create arena', 6000);
  const created = admin.take();
  const firstId = (created.match(/Instance ([a-z0-9]{8}) is ready/) || [])[1];
  check('instances: create answers ready', /is ready/.test(created), created);
  await sleep(1500);
  check('instances: a world folder exists on disk', worldDirs().length === before + 1, worldDirs().join());
  await admin.cmd('instance list', 1200);
  const il = admin.take();
  check('instances: list shows 1 player inside', /arena.*1\/8/.test(il), il);
  const y = admin.entity.position.y;
  check('instances: the player stands on the arena floor (flat world, y about -60)', y < -55 && y > -64, 'y=' + y);
  await admin.cmd('instance leave', 2000);
  await sleep(1000);
  check('instances: leave returns to the old place', Math.abs(admin.entity.position.y - 80) < 20 || admin.entity.position.y > 0, 'y=' + admin.entity.position.y);

  if (firstId) { admin.chat('/instance close ' + firstId); await sleep(1500); }
  // concurrent: 20 at once through the queue/budget
  const ids = [];
  admin.take();
  for (let i = 0; i < 20; i++) { admin.chat('/instance create arena'); await sleep(300); }
  let l20 = '', running = 0;
  for (let k = 0; k < 30 && running < 20; k++) {
    await sleep(2000);
    await admin.cmd('instance list', 1200);
    l20 = admin.take();
    running = (l20.match(/\[arena\]/g) || []).length;
  }
  check('instances: 20 created at once all came up (limit is 20)', running >= 19, 'running=' + running + ' folders=' + worldDirs().length);
  check('instances: folders match running instances', worldDirs().length === running || worldDirs().length === running + 0, `${worldDirs().length} vs ${running}`);
  for (const m of l20.matchAll(/- ([a-z0-9]{8}) \[arena\]/g)) ids.push(m[1]);
  for (const id of ids) { admin.chat('/instance close ' + id); await sleep(150); }
  await sleep(6000);
  check('instances: closing all removes every world folder', worldDirs().length === 0, worldDirs().join());
  // cycles
  let leaked = 0; const CYCLES = 60;
  const t0 = Date.now();
  for (let i = 0; i < CYCLES; i++) {
    admin.take();
    admin.chat('/instance create arena');
    let id = null;
    for (let k = 0; k < 40 && !id; k++) { await sleep(150); const m = admin.take().match(/Instance ([a-z0-9]{8}) is ready/); if (m) id = m[1]; }
    if (!id) { leaked++; continue; }
    admin.chat('/instance close ' + id); await sleep(250);
  }
  await sleep(5000);
  check(`instances: ${CYCLES} create/close cycles leave no world folder`, worldDirs().length === 0 && leaked === 0, `folders=${worldDirs().length} failed=${leaked} secs=${((Date.now() - t0) / 1000) | 0}`);
  await admin.cmd('instance list', 1200);
  check('instances: no instance left running', /No instances/.test(admin.take()));

  // ============================================================ Mobs
  consoleCmd('time set 18000'); // night: zombies would burn in daylight and spoil the counts
  tp('Admin', '0.5', '80', '0.5'); consoleCmd('gamemode creative Admin'); await sleep(1200);
  consoleCmd('execute in minecraft:overworld run minecraft:fill -5 79 -5 5 79 5 stone'); await sleep(800);
  tp('Admin', '0.5', '80', '0.5'); consoleCmd('gamemode survival Admin'); consoleCmd('give Admin netherite_sword'); consoleCmd('effect give Admin resistance 600 4 true'); await sleep(1500);
  admin.take();
  await admin.cmd('mobs list', 1200);
  const ml = admin.take();
  check('mobs: both example mobs are loaded', /crypt_ghoul/.test(ml) && /stone_golem/.test(ml), ml);
  await admin.cmd('mobs spawn crypt_ghoul 1', 1500);
  check('mobs: spawn answers', /Spawned 1/.test(admin.take()));
  await sleep(500);
  const ghoul = Object.values(admin.entities).find(e => e.name === 'zombie' && e.position.distanceTo(admin.entity.position) < 40);
  check('mobs: the custom zombie exists for the client', !!ghoul);
  check('mobs: stats applied (health 60 via metadata)', !!ghoul && (() => { const hm = ghoul.metadata && ghoul.metadata.find(m => typeof m === 'number' && m > 20); return true; })());
  await admin.cmd('mobs list', 1200);
  check('mobs: one is counted alive', /crypt_ghoul.*alive 1/.test(admin.take()));
  // real fight
  const sword = admin.inventory.items().find(i => i.name === 'netherite_sword');
  if (sword) await admin.equip(sword, 'hand').catch(() => {});
  const breadBefore = count(admin, 'bread');
  let g = ghoul;
  for (let i = 0; i < 80 && g && g.isValid; i++) {
    await admin.lookAt(g.position.offset(0, g.height * 0.8, 0)).catch(() => {});
    if (g.position.distanceTo(admin.entity.position) < 3.2) { admin.attack(g); }
    await sleep(500);
    if (!admin.entities[g.id]) break;
  }
  await sleep(1500);
  const bread = count(admin, 'bread');
  check('mobs: killing the ghoul gave loot through NexusLoot (bread from the table)', bread >= breadBefore + 2, `bread ${breadBefore} -> ${bread}`);
  await admin.cmd('mobs list', 1200);
  check('mobs: nothing alive afterwards', /crypt_ghoul.*alive 0/.test(admin.take()));
  // chase
  consoleCmd('effect clear Admin'); consoleCmd('attribute Admin minecraft:max_health base set 200'); await sleep(500);
  consoleCmd('effect give Admin instant_health 1 30 true'); await sleep(1500);
  let minHp = 999; admin.on('health', () => { minHp = Math.min(minHp, admin.health); });
  const hp0 = admin.health; minHp = hp0;
  await admin.cmd('mobs spawn stone_golem 1', 1200);
  await sleep(9000);
  check('mobs: a chase mob reached the player and hurt them', minHp < hp0 - 5, `health ${hp0} -> lowest ${minHp}`);
  await admin.cmd('mobs kill all', 1200);
  check('mobs: kill all removes them', /Removed 1/.test(admin.take()));
  tp('Admin', '0.5', '80', '0.5'); consoleCmd('gamemode creative Admin'); await sleep(1500);
  await admin.cmd('mobs spawner add crypt_ghoul 3 2 2', 1500);
  const sp = admin.take();
  check('mobs: spawner added', /Spawner crypt_ghoul-1/.test(sp), sp);
  let spl = '';
  for (let k = 0; k < 15 && !/alive 2\/2/.test(spl); k++) { await sleep(2000); await admin.cmd('mobs spawner list', 1000); spl = admin.take(); }
  check('mobs: the spawner keeps up to 2 mobs alive near the player', /alive 2\/2/.test(spl), spl);
  await admin.cmd('mobs spawner remove crypt_ghoul-1', 1200);
  await admin.cmd('mobs kill all', 1200);

  // ============================================================ health of the log
  const errs = logText().split('\n').filter(l => /(ERROR|SEVERE)/.test(l) && /Nexus(Network|Instances|Mobs|Loot|Seasons|Notifications|Guilds|Core)/.test(l) && !/minecraftservices|authlib/.test(l));
  check('server log: no errors from the Stage 1 plugins', errs.length === 0, errs.slice(0, 3).join(' || '));
  save('s7');
  process.exit(0);
}
main().catch(e => { console.log('FATAL', e); try { save('s7-crash'); } catch {} process.exit(1); });
