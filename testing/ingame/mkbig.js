const { login, con, sleep } = require('./h');
(async () => {
  const b = await login('Rec'); await con('gamemode creative Rec', 300);
  await con('tp Rec 3000 -60 3000', 1500); await sleep(2500);
  await con('fill 3000 -60 3000 3031 -37 3031 stone_bricks', 3000);
  await con('fill 3001 -59 3001 3030 -38 3030 mossy_cobblestone hollow', 3000);
  await con('tp Rec 3000 -60 3000', 800);
  await b.cmd('structure pos1', 800); await con('tp Rec 3031 -37 3031', 1200); await sleep(1500);
  await b.cmd('structure pos2', 800); b.take();
  await b.cmd('structure record big Big_Block', 22000); console.log(b.take());
  await b.cmd('structure info big', 800); console.log(b.take());
  await con('fill 3000 -60 3000 3031 -37 3031 air', 3000);
  process.exit(0);
})();
