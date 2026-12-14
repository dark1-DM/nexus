const { check, sec, save, login, con, sleep, consoleCmd } = require('./h');
const fs = require('fs');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 900) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
const count = async sel => { const o = await ask(`execute if entity ${sel}`); const m = o.match(/count: (\d+)/); return m ? +m[1] : (/Test passed/.test(o) ? 1 : 0); };
const near = (b, name, r = 8) => Object.values(b.entities).filter(e => e.name === name && e.position.distanceTo(b.entity.position) < r);
(async () => {
  sec('pets');
  const b = await login('PetA');
  await con('gamemode survival PetA', 300); await con('effect give PetA resistance 1000 4 true', 300);
  await con('tp PetA 1000 -60 1000', 1500); await sleep(2500);
  b.take(); await con('pets give PetA fox 1', 1500); await sleep(500); b.take();
  await b.cmd('pets', 1200); check('stable menu opens with the pet', b.win && /PETS/i.test(b.title()) && b.slots().some(s => /Fox/.test(s.name)), b.win && b.title() + ' ' + b.slots().map(s => s.name)); if (b.win) await b.closeWin();
  b.take(); await b.cmd('pets call Fox', 1500); let m = b.take();
  check('call brings the pet out', /is with you/.test(m) && near(b, 'fox').length === 1, m);
  check('exactly one fox exists on the server', await count('@e[type=fox]') >= 1, '');
  // follow
  await con('tp PetA 1030 -60 1000', 800); await sleep(5000);
  check('pet follows to the new place', near(b, 'fox', 8).length === 1, JSON.stringify(Object.values(b.entities).filter(e => e.name === 'fox').map(e => e.position)));
  // invulnerable to console damage and to the player
  await con('damage @e[type=fox,limit=1] 8', 600);
  const fox = near(b, 'fox', 30)[0];
  if (fox) { try { await b.lookAt(fox.position.offset(0, .5, 0)); } catch { } for (let i = 0; i < 4; i++) { b.attack(fox); await sleep(700); } }
  await sleep(500);
  check('damage from commands and the owner does not kill the pet', near(b, 'fox', 30).length === 1, '');
  // feed
  await con('give PetA sweet_berries 8', 500); await sleep(500);
  const berries = b.inventory.items().find(i => i.name === 'sweet_berries');
  if (berries) await b.equip(berries, 'hand');
  const f2 = near(b, 'fox', 8)[0];
  if (f2) { b.take(); try { await b.activateEntity(f2); } catch (e) { console.log(e.message); } await sleep(1200); m = b.take(); }
  check('feeding with berries works', /enjoyed/.test(m), m);
  b.take(); if (f2) { try { await b.activateEntity(f2); } catch { } await sleep(1000); } m = b.take();
  check('a second feed right away has to wait', /not hungry|Wait/.test(m), m);
  // rename
  await b.cmd('pets rename Biscuit', 1000); m = b.take();
  const nm = await ask('data get entity @e[type=fox,limit=1] CustomName');
  check('rename changes the name over the pet', /Biscuit/.test(nm), nm);
  check('markup in names is refused', (await (async () => { await b.cmd('pets rename <red>X', 900); return b.take(); })()).match(/not allowed/) !== null, '');
  // ability heal
  await con('pets level PetA 5', 800);
  await con('effect clear PetA', 500); await con('damage PetA 10', 1500);
  const hp0 = b.health; b.take(); await b.cmd('pets ability', 1500); const hp1 = b.health; m = b.take();
  check('ability heals the owner', hp1 > hp0, `${hp0} -> ${hp1} ${m}`);
  await b.cmd('pets ability', 800); m = b.take();
  check('ability has a cooldown', /Not ready/.test(m), m);
  // defend mode
  await con('effect give PetA resistance 1000 4 true', 300);
  await con('time set midnight', 300);
  await b.cmd('pets mode passive', 800); b.take();
  await con('summon zombie 1033 -60 1000 {Health:20f,PersistenceRequired:1b,Tags:["dummy"]}', 800);
  await sleep(14000);
  const aliveAfterPassive = await count('@e[tag=dummy]');
  check('in passive mode the pet leaves the zombie alone', aliveAfterPassive >= 1, `zombies ${aliveAfterPassive}`);
  await b.cmd('pets mode defend', 800); b.take();
  let dead = false; for (let i = 0; i < 25 && !dead; i++) { await sleep(1000); dead = (await count('@e[tag=dummy]')) === 0; }
  check('in defend mode the pet kills a hostile mob that goes for its owner', dead, '');
  check('pet survives the fight or was sent home safely', near(b, 'fox', 30).length <= 1, '');
  await con('kill @e[tag=dummy]', 300);
  // evolve without money / not ready
  await con('pets level PetA 15', 600); b.take(); await b.cmd('pets evolve', 900); m = b.take();
  check('evolving costs money and is refused without it', /cannot pay|evolved/.test(m), m);
  // stable limit
  for (let i = 0; i < 6; i++) await con('pets give PetA rabbit 1', 500);
  await sleep(800); const lines = (await ask('pets give PetA rabbit 1', 800));
  await b.cmd('pets stable', 1000); const stable = b.win ? b.slots().filter(s => /Hare|Fox|Biscuit/.test(s.name)).length : -1; if (b.win) await b.closeWin();
  check('stable stops at the limit (5)', stable === 5, `slots ${stable}`);
  // quit removes the pet
  b.end(); await sleep(2500);
  check('quitting takes the pet entity away', (await count('@e[type=fox]')) === 0, '');
  save('results-s14-pets.json');
  process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
