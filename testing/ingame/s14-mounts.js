const { check, sec, save, login, con, sleep, consoleCmd } = require('./h');
const fs = require('fs');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 900) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
const count = async sel => { const o = await ask(`execute if entity ${sel}`); const m = o.match(/count: (\d+)/); return m ? +m[1] : (/Test passed/.test(o) ? 1 : 0); };
const uuidInts = u => { const h = u.replace(/-/g, ''); return [0, 8, 16, 24].map(i => (parseInt(h.slice(i, i + 8), 16) | 0)); };
(async () => {
  sec('mounts');
  let a = await login('MountA'); await con('gamemode survival MountA', 300);
  await con('tp MountA 1100 -60 1100', 1500); await sleep(2500);
  a.take(); await con('mount give MountA horse', 1200); await con('mount give MountA donkey', 800);
  await a.cmd('mount', 1200); check('garage opens with both mounts', a.win && /MOUNTS/i.test(a.title()) && a.slots().filter(s => /Horse|Donkey/.test(s.name)).length === 2, a.win && a.slots().map(s => s.name));
  const hs = a.slots().find(s => /Horse/.test(s.name));
  // right click = upgrade menu
  if (hs) { await a.click(hs.slot, 1, 0, 1200); check('right click opens the mount menu', a.win && /MOUNT/.test(a.title()) && /Horse/.test(a.title()), a.title()); a.take(); const up = a.find(/Speed/); if (up) { await a.click(up.slot, 0, 0, 1000); } const m = a.take(); check('upgrade without money is refused', /cannot pay/.test(m), m); }
  await a.closeWin();
  a.take(); await a.cmd('mount call Horse', 1800); let m = a.take();
  check('call puts the player on a horse', /is here/.test(m) && a.vehicle && a.vehicle.name === 'horse', m + ' ' + (a.vehicle && a.vehicle.name));
  check('one horse exists', (await count('@e[type=horse]')) >= 1, '');
  // dash
  await sleep(1500);
  const p0 = a.vehicle ? a.vehicle.position.clone() : a.entity.position.clone();
  await a.look(0, 0, true); a.take();
  a._client.write('block_dig', { status: 6, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 });
  await sleep(1400);
  const p1 = a.vehicle ? a.vehicle.position : a.entity.position;
  let m1 = a.take();
  check('first dash goes through (no stamina message)', !/Not enough stamina/.test(m1), m1);
  await sleep(700);
  a._client.write('block_dig', { status: 6, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 });
  await sleep(700); m = a.take();
  check('second dash goes through', !/Not enough stamina/.test(m), m);
  let refused = false;
  for (let k = 0; k < 5 && !refused; k++) {
    a._client.write('block_dig', { status: 6, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 });
    await sleep(600); refused = /Not enough stamina/.test(a.take());
  }
  check('repeated dashing runs out of stamina and says so', refused, '');
  // getting off sends it home
  a._client.write('player_input', { inputs: { shift: true } }); await sleep(600); a._client.write('player_input', { inputs: {} }); await sleep(1200);
  check('getting off sends the mount home', (await count('@e[type=horse]')) === 0, '');
  // call again and switch to donkey replaces
  await a.cmd('mount call Horse', 1500); await a.cmd('mount call Donkey', 1800);
  check('calling another mount replaces the first', (await count('@e[type=horse]')) === 0 && (await count('@e[type=donkey]')) === 1, '');
  await a.cmd('mount away', 1200);
  check('away removes it', (await count('@e[type=donkey]')) === 0, '');
  // locks
  const b = await login('MountB', false); await con('gamemode survival MountB', 300);
  await con('tp MountB 1100 -60 1103', 1200);
  const ints = uuidInts(a.player.uuid).join(',');
  await con(`summon horse 1103 -60 1100 {Tame:1b,Owner:[I;${ints}],equipment:{saddle:{id:"minecraft:saddle",count:1}},Tags:["lockhorse"],Silent:1b,NoAI:1b}`, 1000);
  await con('tp MountA 1100 -60 1100', 500); await sleep(2000);
  const horse = Object.values(a.entities).find(e => e.name === 'horse');
  a.end(); await sleep(1500); a = await login('MountA'); await con('gamemode survival MountA', 300); await con('tp MountA 1100 -60 1100', 1500); await sleep(2000);
  console.log('horse seen', !!horse, horse && horse.position, 'me', a.entity.position);
  if (horse) { await a.lookAt(horse.position.offset(0, 0.8, 0), true); await sleep(600); }
  console.log(await ask('data get entity MountA Rotation'), await ask('data get entity MountA Pos'), await ask('data get entity @e[tag=lockhorse,limit=1] Pos'));
  a.take(); await a.cmd('mount lock', 1000); m = a.take();
  check('owner can lock their tamed horse', /Locked/.test(m), m);
  const hb = Object.values(b.entities).find(e => e.name === 'horse');
  b.take(); if (hb) { try { await b.activateEntity(hb); } catch { } } await sleep(1200); m = b.take();
  check('somebody else cannot ride a locked horse', !b.vehicle && /locked/.test(m), m + ' vehicle ' + (b.vehicle && b.vehicle.name));
  const hpBefore = await ask('data get entity @e[tag=lockhorse,limit=1] Health');
  if (hb) { try { await b.lookAt(hb.position.offset(0, 1, 0), true); for (let i = 0; i < 5; i++) { b.attack(hb); await sleep(500); } } catch { } }
  const hp = await ask('data get entity @e[tag=lockhorse,limit=1] Health');
  check('somebody else cannot hurt it', hp.match(/data: (.*)/)[1] === hpBefore.match(/data: (.*)/)[1], hpBefore.trim() + ' / ' + hp.trim());
  await a.cmd('mount trust MountB', 900); a.take();
  if (hb) { try { await b.activateEntity(hb); } catch { } } await sleep(1200);
  check('a trusted player can ride it', !!b.vehicle && b.vehicle.name === 'horse', b.vehicle && b.vehicle.name);
  if (b.vehicle) { b._client.write('player_input', { inputs: { shift: true } }); await sleep(600); b._client.write('player_input', { inputs: {} }); }
  await sleep(500);
  await a.cmd('mount unlock', 900); m = a.take();
  check('owner can unlock it', /Unlocked/.test(m), m);
  save('results-s14-mounts.json');
  process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
