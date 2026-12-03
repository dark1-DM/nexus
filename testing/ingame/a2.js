// Economy: shop, sell, worth, kits, rewards, quests, auction
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const Vec3 = require('vec3');
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
async function bal(bot) { bot.take(); await bot.cmd('bal', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }
(async () => {
  const bot = make('Tester'); await bot.ready; await sleep(1000);
  consoleCmd('lp group default permission set essentials.balance true'); consoleCmd('kit reset Tester'); consoleCmd('rewards reset Tester'); consoleCmd('quests reset Tester');
  consoleCmd('ah cancel all'); consoleCmd('clear Tester'); consoleCmd('clear Rival'); consoleCmd('eco set Tester 5000'); consoleCmd('gamemode survival Tester'); consoleCmd('tp Tester 200.5 -60 200.5'); await sleep(1500); bot.take();
  // ---- Shop buy
  await bot.openWin('shop'); await bot.clickName(/Ores/); await bot.clickName(/^Diamond x1$/);
  check('shop: item opens amount menu', /Diamond/.test(bot.title() || ''), bot.title());
  await bot.clickName(/^Buy 1$/, 0, 1200);
  check('shop: buy gives the diamond', count(bot, 'diamond') === 1, count(bot, 'diamond'));
  const plus = bot.slots().filter(s => /^\+/.test(s.name)).map(s => s.name);
  console.log('   amount buttons:', bot.slots().map(s => s.name).filter(n => n.trim()).join(' | '));
  await bot.closeWin();
  let b = await bal(bot);
  check('shop: Vault balance charged $250 (EssentialsX)', b === 4750, b);
  // Sell via right-click in category
  await bot.openWin('shop'); await bot.clickName(/Ores/); await bot.clickName(/^Diamond x1$/, 1, 1200);
  check('shop: right-click sells one', count(bot, 'diamond') === 0, count(bot, 'diamond'));
  await bot.closeWin();
  b = await bal(bot); check('shop: sale paid $60', b === 4810, b);
  // /sell hand, /worth
  consoleCmd('give Tester iron_ingot 10'); await sleep(800);
  bot.setQuickBarSlot(0); await sleep(300);
  const slotItem = bot.inventory.items().find(i => i.name === 'iron_ingot'); if (slotItem) await bot.equip(slotItem, 'hand');
  await bot.cmd('worth', 900); const w = bot.take();
  check('shop: /worth shows price (not Essentials)', /\$|worth/i.test(w) && !/Unknown/.test(w), w);
  await bot.cmd('sell hand', 1200); const s = bot.take();
  check('shop: /sell hand sells whole units of 8 (Nexus, not Essentials)', count(bot, 'iron_ingot') === 2 && /Sold 8/.test(s), s);
  // sell all GUI
  consoleCmd('give Tester coal 32'); await sleep(800);
  await bot.openWin('shop'); await bot.clickName(/Sell all/, 0, 900);
  console.log('   sell-all opened:', bot.title(), '|', bot.slots().map(x => x.name).filter(n => n.trim()).join(' | '));
  const conf = bot.find(/Confirm|Sell/); if (conf && /Confirm|Sell all/.test(bot.title() || '') ) await bot.click(conf.slot, 0, 0, 1200);
  check('shop: sell-all GUI sells coal', count(bot, 'coal') === 0, count(bot, 'coal') + ' ' + bot.take());
  await bot.closeWin();
  // Editor (admin)
  consoleCmd('op Tester'); await sleep(500);
  await bot.openWin('shop editor').catch(e => console.log('  ', e.message));
  check('shop: editor opens for admins', /edit/i.test(bot.title() || '') || bot.slots().some(x => /edit/i.test(x.lore.join(' ') + x.name)), bot.title());
  await bot.closeWin();
  consoleCmd('deop Tester'); await sleep(300);

  // ---- Kits
  await bot.openWin('kit'); await bot.clickName(/^Starter$/);
  console.log('   kit preview:', bot.title(), '|', bot.slots().map(x => x.name).filter(n => n.trim()).join(' | '));
  const claim = bot.find(/Claim/i);
  check('kits: preview has claim button', !!claim, bot.title());
  const before = bot.inventory.items().length;
  if (claim) await bot.click(claim.slot, 0, 0, 1200);
  check('kits: claiming starter gives items', bot.inventory.items().length > before, bot.inventory.items().map(i => i.name).join(','));
  await bot.closeWin();
  await bot.cmd('kit starter', 900); const again = bot.take();
  check('kits: starter cannot be claimed twice', /already|cooldown|once/i.test(again), again);
  consoleCmd('lp user Tester permission set nexuskits.kit.builder true'); await sleep(1500);
  b = await bal(bot);
  await bot.cmd('kit builder', 1200); const kb = bot.take();
  const b2 = await bal(bot);
  check('kits: paid kit charges $250', b - b2 === 250, `${b} -> ${b2} ${kb}`);

  // ---- Rewards
  await bot.openWin('rewards');
  const bread0 = count(bot, 'bread');
  await bot.clickName(/Day 1/, 0, 1200);
  check('rewards: day 1 gives 16 bread', count(bot, 'bread') - bread0 === 16, count(bot, 'bread'));
  check('rewards: streak updates in the open menu', /Streak: 1/.test((bot.find(/Daily rewards/) || { lore: [] }).lore.join(' ')), (bot.find(/Daily rewards/) || { lore: [] }).lore.join(' / '));
  await bot.clickName(/Playtime rewards/);
  check('rewards: playtime submenu opens', /Playtime/i.test(bot.title() || ''), bot.title());
  await bot.clickName(/Back/);
  await bot.clickName(/Rank rewards/);
  check('rewards: rank submenu opens', /Rank/i.test(bot.title() || ''), bot.title());
  await bot.closeWin();
  const b3 = await bal(bot); check('rewards: day 1 paid $100 money', b3 - b2 === 100, `${b2} -> ${b3}`);

  // ---- Quests: mine stone for real
  consoleCmd('give Tester diamond_pickaxe 1'); await sleep(800);
  const pick = bot.inventory.items().find(i => i.name === 'diamond_pickaxe'); await bot.equip(pick, 'hand');
  const p = bot.entity.position.floored();
  for (let i = 0; i < 5; i++) consoleCmd(`setblock ${p.x + 1} ${p.y + i % 2} ${p.z + Math.floor(i / 2)} stone`);
  await sleep(1200);
  let mined = 0;
  for (let i = 0; i < 5; i++) { const blk = bot.blockAt(new Vec3(p.x + 1, p.y + i % 2, p.z + Math.floor(i / 2))); if (blk && blk.name === 'stone') { try { await bot.dig(blk, true); mined++; } catch (e) { console.log('   dig', e.message); } } }
  await sleep(800);
  await bot.openWin('quests'); await bot.clickName(/Daily quests/);
  for (let i = 0; i < 8 && !bot.find(/Stone miner/); i++) { await bot.closeWin(); consoleCmd('quests reroll Tester'); await sleep(1000); await bot.openWin('quests'); await bot.clickName(/Daily quests/); }
  const n0 = parseInt(((bot.find(/Stone miner/) || { lore: [''] }).lore.join(' ').match(/: (\d+)\/128/) || [0, 0])[1]);
  await bot.closeWin();
  for (let i = 0; i < 5; i++) consoleCmd(`setblock ${p.x + 1} ${p.y + i % 2} ${p.z + Math.floor(i / 2)} stone`);
  await sleep(1200); mined = 0;
  for (let i = 0; i < 5; i++) { const blk = bot.blockAt(new Vec3(p.x + 1, p.y + i % 2, p.z + Math.floor(i / 2))); if (blk && blk.name === 'stone') { try { await bot.dig(blk, true); mined++; } catch (e) { console.log('   dig', e.message); } } }
  await sleep(800);
  await bot.openWin('quests'); await bot.clickName(/Daily quests/);
  const sm = bot.find(/Stone miner/);
  check(`quests: mining ${mined} stone counts (${n0} -> ${n0 + mined})`, sm && new RegExp(`: ${n0 + mined}/128`).test(sm.lore.join(' ')), sm && sm.lore.join(' / '));
  await bot.closeWin();
  consoleCmd('quests complete Tester stone-miner'); await sleep(1200);
  console.log('   ', bot.take());
  await bot.openWin('quests'); await bot.clickName(/Daily quests/);
  const sm2 = bot.find(/Stone miner/); console.log('   completed quest:', sm2 && sm2.lore.join(' / '));
  const b4 = await (async () => { if (sm2 && /claim/i.test(sm2.lore.join(' '))) { await bot.click(sm2.slot, 0, 0, 1200); } await bot.closeWin(); return bal(bot); })();
  check('quests: completed quest reward claimed ($100)', b4 - b3 >= 100, `${b3} -> ${b4}`);

  // ---- Auction
  const rival = make('Rival'); await rival.ready; await sleep(1000);
  consoleCmd('eco set Rival 1000'); consoleCmd('clear Rival'); consoleCmd('give Tester golden_apple 3'); await sleep(1500);
  const ga = bot.inventory.items().find(i => i.name === 'golden_apple');
  check('auction: (setup) seller holds 3 golden apples', ga && ga.count === 3, bot.inventory.items().map(i => i.name + 'x' + i.count).join(','));
  await bot.equip(ga, 'hand'); await sleep(500);
  await bot.openWin('ah'); await bot.clickName(/Sell item in hand/, 0, 800);
  check('auction: sell button prompts for price', /price/i.test(bot.take()), '');
  bot.chat('300'); await sleep(1500); const listed = bot.take();
  check('auction: listing created', count(bot, 'golden_apple') === 0, listed);
  await rival.openWin('ah');
  const lst = rival.find(/golden.apple/i);
  check('auction: other player sees listing', !!lst, rival.slots().map(x => x.name).join('|'));
  if (lst) {
    await rival.click(lst.slot, 0, 0, 800);
    console.log('   listing click:', rival.title(), '|', rival.slots().map(x => x.name).filter(n => n.trim()).join(' | '));
    const buy = rival.find(/Buy|Confirm/); if (buy) await rival.click(buy.slot, 0, 0, 1500);
    if (rival.currentWindow && rival.find(/Confirm/)) await rival.clickName(/Confirm/, 0, 1500);
  }
  await rival.closeWin();
  check('auction: buyer receives the apples', count(rival, 'golden_apple') === 3, count(rival, 'golden_apple') + ' ' + rival.take());
  const rb = await bal(rival); check('auction: buyer charged $300', rb === 700, rb);
  const sb = await bal(bot); console.log('   seller balance', sb, '(was', b4, ')', bot.take());
  check('auction: seller paid (minus any tax)', sb > b4 && sb <= b4 + 300, `${b4} -> ${sb}`);
  save('economy'); bot.quit(); rival.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('economy'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('economy'); process.exit(3); }, 200000);
