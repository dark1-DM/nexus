const { check, sec, save, login, scan, con, sleep } = require('./h');
(async () => {
  sec('structures');
  const b = await login('Builder');
  await con('tp Builder 200 -60 200'); await sleep(2500);
  const gy = Math.floor(b.entity.position.y);
  console.log('stand y', gy, b.entity.position);
  const X = Math.floor(b.entity.position.x) - 6, Z = Math.floor(b.entity.position.z) - 6;
  const base = scan(b, X, gy, Z, 14, 12, 14);
  const pre = scan(b, X, gy - 3, Z, 14, 14, 14);
  check('area is empty before placing', base.solid === 0, JSON.stringify(base.counts));
  b.take(); await b.cmd('structure place old_shrine', 4000);
  let out = b.take(); console.log(out);
  const placed = scan(b, X, gy - 3, Z, 14, 14, 14);
  check('placing old_shrine put blocks in the world', placed.solid > 100, placed.solid);
  await b.cmd('structure nearby 50', 900); out = b.take();
  check('nearby lists the placement', /old_shrine/.test(out), out);
  const id = (out.match(/#?(\d+)[^\n]*old_shrine|old_shrine[^\n]*?#(\d+)/) || []);
  const pid = id[1] || id[2];
  console.log('placement id', pid, out);
  await b.cmd('structure poi 50', 900); out = b.take();
  check('shrine altar point of interest is indexed', /altar|shrine/i.test(out), out);
  // undo
  await b.cmd(`structure undo ${pid}`, 4000); out = b.take(); console.log(out);
  const after = scan(b, X, gy - 3, Z, 14, 14, 14);
  check('undo restores the area exactly (same block counts as before placing)', JSON.stringify(after.counts) === JSON.stringify(pre.counts), `before ${JSON.stringify(pre.counts)} after ${JSON.stringify(after.counts)}`);
  save('results-s14-structures.json');
  b.end(); process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
