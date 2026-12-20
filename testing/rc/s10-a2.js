// Stage 10 live suite A2: respec rules for a player without staff rights (the A suite ran as an op, who is exempt).
const { check, sec, save, login, sleep, consoleCmd, q } = require('./h');
(async () => {
  sec('talents respec rules');
  consoleCmd('deop Bob'); await sleep(800);
  const B = await login('Bob', false);
  consoleCmd('tp Bob 10 101 10'); await sleep(1200);
  const rank = () => Number(q("select * from nexus_talents_nodes where node='vitality'")[0]?.[3] || 0);
  const pts = () => Number(q('select points from nexus_talents_points')[0]?.[0] || 0);
  B.take(); await B.cmd('talents spend survival vitality', 1200);
  check('a normal player buys a rank', rank() === 1, B.take());
  await B.cmd('talents respec survival', 1500);
  check('the first respec is free', rank() === 0 && /Reset/.test(B.take()), rank());
  const p1 = pts();
  await B.cmd('talents spend survival vitality', 1200); B.take();
  await B.cmd('talents respec survival', 1500);
  const msg = B.take();
  check('the second respec is held back by cooldown or cost', rank() === 1 && /later|afford/.test(msg), msg);
  check('the points were not refunded by the refused respec', pts() === p1 - 1, `${pts()} vs ${p1 - 1}`);
  save('/root/testing/results-s10-a2.json'); process.exit(0);
})().catch(e => { console.log('SUITE ERROR', e); save('/root/testing/results-s10-a2.json'); process.exit(1); });
