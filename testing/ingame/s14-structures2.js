const { check, sec, save, login, scan, con, sleep } = require('./h');
const { Vec3 } = require('vec3');
(async () => {
  sec('structures-2');
  const b = await login('Builder2'); await con('gamemode creative Builder2');
  const rot = {};
  for (const [r, x] of [[0, 400], [90, 440], [180, 480], [270, 520]]) {
    await con(`tp Builder2 ${x} -60 400`); await sleep(2500);
    b.take(); await b.cmd(`structure place ruined_watchtower ${r} none force`, 4500); b.take(); await con('kill @e[type=!player]', 300);
    rot[r] = scan(b, x - 6, -60, 394, 14, 14, 14);
  }
  const f0 = rot[0].facing;
  for (const r of [0,90,180,270]) console.log(r, JSON.stringify(rot[r].counts));
  console.log(JSON.stringify(rot[0].facing), JSON.stringify(rot[90].facing), JSON.stringify(rot[180].facing), JSON.stringify(rot[270].facing));
  check('watchtower has directional blocks to compare', Object.keys(f0).length > 0, JSON.stringify(f0));
  const cw = { north: 'east', east: 'south', south: 'west', west: 'north' };
  const turn = (m, n) => { let o = m; for (let i = 0; i < n; i++) { const p = {}; for (const [k, v] of Object.entries(o)) p[cw[k] || k] = (p[cw[k] || k] || 0) + v; o = p; } return o; };
  check('turning by 90 turns every facing clockwise', JSON.stringify(sortObj(turn(f0, 1))) === JSON.stringify(sortObj(rot[90].facing)), JSON.stringify(rot[90].facing));
  check('turning by 180', JSON.stringify(sortObj(turn(f0, 2))) === JSON.stringify(sortObj(rot[180].facing)), JSON.stringify(rot[180].facing));
  check('turning by 270', JSON.stringify(sortObj(turn(f0, 3))) === JSON.stringify(sortObj(rot[270].facing)), JSON.stringify(rot[270].facing));
  check('same block counts after every turn', [90, 180, 270].every(r => JSON.stringify(sortObj(rot[r].counts)) === JSON.stringify(sortObj(rot[0].counts))), '');
  // mirror
  await con('tp Builder2 560 -60 400'); await sleep(2500);
  await b.cmd('structure place ruined_watchtower 0 x force', 4500); b.take();
  const mir = scan(b, 554, -60, 394, 14, 14, 14);
  check('mirrored placement keeps block counts', JSON.stringify(sortObj(mir.counts)) === JSON.stringify(sortObj(rot[0].counts)), '');
  // loot chests
  await con('tp Builder2 600 -60 400'); await sleep(2500);
  await b.cmd('structure place wanderer_camp 0 none force', 4500); b.take();
  let chest = null;
  for (let x = 594; x < 608 && !chest; x++) for (let y = -62; y < -54 && !chest; y++) for (let z = 394; z < 408; z++) { const bl = b.blockAt(new Vec3(x, y, z)); if (bl && bl.name === 'chest') { chest = bl; break; } }
  check('camp has a chest', !!chest, '');
  if (chest) {
    await con(`tp Builder2 ${chest.position.x} -60 ${chest.position.z - 2}`); await sleep(1500);
    const w = await b.openContainer(chest); await sleep(500);
    const items = w.containerItems(); console.log(items.map(i => i.name + 'x' + i.count));
    check('chest was filled from the loot table', items.length > 0, items.length);
    b.closeWindow(w);
  }
  save('results-s14-structures2.json');
  b.end(); process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
function sortObj(o) { return Object.fromEntries(Object.entries(o).sort()); }
