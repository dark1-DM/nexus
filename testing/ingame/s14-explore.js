const { check, sec, save, login, con, sleep } = require('./h');
const { Vec3 } = require('vec3');
(async () => {
  sec('exploration');
  const a = await login('RelicA'), b = await login('RelicB');
  for (const x of [a, b]) await con(`gamemode survival ${x.username}`, 300);
  await con('explore relic release shrine_lantern', 800);
  a.take(); await a.cmd('explore relic list', 900); const out = a.take();
  const m = out.match(/shrine_lantern \(waiting at (-?\d+) (-?\d+) (-?\d+)\)/);
  check('relic is bound and waiting', !!m, out);
  const [rx, ry, rz] = m.slice(1).map(Number);
  console.log('relic at', rx, ry, rz);
  for (const x of [a, b]) { await con(`tp ${x.username} ${rx} ${ry + 1} ${rz + 2}`, 1500); }
  await sleep(2500);
  const blk = a.blockAt(new Vec3(rx, ry, rz));
  check('the relic is bound to the altar block', blk && blk.name === 'enchanting_table', blk && blk.name);
  a.take(); b.take();
  const click = async x => { try { await x.lookAt(new Vec3(rx + .5, ry + .5, rz + .5), true); await x.activateBlock(x.blockAt(new Vec3(rx, ry, rz))); } catch (e) { console.log(x.username, e.message); } };
  await Promise.all([click(a), click(b)]);
  await sleep(1500);
  const ma = a.take(), mb = b.take();
  console.log('A:', ma.replace(/\n/g, ' | '), '\nB:', mb.replace(/\n/g, ' | '));
  const gotA = /You take/.test(ma), gotB = /You take/.test(mb);
  check('exactly one of two players got the relic', gotA !== gotB, `A ${gotA} B ${gotB}`);
  const lanterns = [a, b].map(x => x.inventory.items().filter(i => /lantern/.test(i.name)).length);
  check('only one lantern exists across both inventories', lanterns[0] + lanterns[1] === 1, lanterns.join(','));
  const loser = gotA ? b : a; const lm = gotA ? mb : ma;
  check('the loser gets no lantern and hears who won', /found Lantern/.test(lm) || /gone|first/.test(lm), lm);
  await a.cmd('explore relic list', 900); const lo = a.take();
  check('list shows it claimed', /shrine_lantern \((claimed|found)/i.test(lo) || !/waiting/.test(lo), lo);
  // atlas and codex menus
  await a.cmd('explore codex', 1200); check('codex opens', a.win && /CODEX/i.test(a.title()), a.title()); if (a.win) await a.closeWin();
  await a.cmd('explore atlas', 1200); check('atlas opens', a.win && /ATLAS/i.test(a.title()), a.title()); if (a.win) await a.closeWin();
  // treasure map
  await con('explore map give RelicA', 1200); const g = a.take();
  const map = a.inventory.items().find(i => i.name === 'paper' || /map/.test(i.name));
  check('treasure map handed out', !!map, g + ' ' + a.inventory.items().map(i => i.name));
  if (map) {
    await a.equip(map, 'hand'); a.activateItem(); await sleep(1500);
    const mm = a.take(); console.log(mm.replace(/\n/g, ' | '));
    check('using the map points the compass', /compass|Treasure/i.test(mm), mm);
  }
  save('results-s14-exploration.json');
  process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
