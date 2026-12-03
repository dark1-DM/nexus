// Phase 3 on a live server: auction (two buyers at once, categories, history, staff removal), shop stock and
// per-player limits, weekly rewards and claim history, crate editor and statistics, claim blocks, transfers, the
// staff claim list, WorldGuard / GriefPrevention overlap checks and the GriefPrevention import.
// Needs WorldGuard + WorldEdit + GriefPrevention installed, the WorldGuard region "testregion" (x/z 480-495) and the
// GriefPrevention claim file 1.yml (x/z -520..-490, owner Tester, builder Rival) from the README.
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const LOG = '/home/user/testserver/server.out';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function bal(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
const names = (bot) => bot.slots().map(s => s.name).filter(n => n.trim()).join(' | ');
const tp = (who, x, z) => consoleCmd(`execute in minecraft:overworld run minecraft:tp ${who} ${x} -60 ${z}`);

(async () => {
  const bot = make('Tester'); const rival = make('Rival'); const third = make('Third');
  await bot.ready; await rival.ready; await third.ready; await sleep(1500);
  consoleCmd('crate delete livecrate confirm'); // left over from an earlier run
  consoleCmd('op Tester'); consoleCmd('deop Rival'); consoleCmd('deop Third');
  for (const p of ['Tester', 'Rival', 'Third']) { consoleCmd(`clear ${p}`); consoleCmd(`gamemode survival ${p}`); consoleCmd(`eco set ${p} 50000`); }
  tp('Tester', '200.5', '200.5'); tp('Rival', '202.5', '200.5'); tp('Third', '204.5', '200.5');
  await sleep(2500); bot.take(); rival.take(); third.take();

  // ---------------------------------------------------------------- Auction
  consoleCmd('give Tester diamond 5'); await sleep(1000);
  await bot.equip(bot.inventory.items().find(i => i.name === 'diamond'), 'hand'); await sleep(400);
  await bot.cmd('ah sell 500', 1500); bot.take();
  check('auction: (setup) listing created', count(bot, 'diamond') === 0, bot.inventory.items().map(i => i.name).join(','));
  // Two buyers confirm the same listing at the same moment.
  for (const b of [rival, third]) {
    await b.openWin('ah'); const l = b.find(/diamond/i);
    if (l) await b.click(l.slot, 0, 0, 900);
  }
  const rc = rival.find(/Confirm/), tc = third.find(/Confirm/);
  check('auction: (setup) both buyers see the confirmation', !!rc && !!tc, `${rival.title()} / ${third.title()}`);
  await Promise.all([rival.clickWindow(rc.slot, 0, 0).catch(() => {}), third.clickWindow(tc.slot, 0, 0).catch(() => {})]);
  await sleep(2500); await rival.closeWin(); await third.closeWin();
  const rd = count(rival, 'diamond'), td = count(third, 'diamond');
  const rb = await bal(rival), tb = await bal(third);
  console.log('   race:', `Rival ${rd} diamonds $${rb}`, `Third ${td} diamonds $${tb}`);
  check('auction: two buyers at once: exactly one gets the diamonds', rd + td === 5 && (rd === 0 || td === 0), `${rd} + ${td}`);
  check('auction: only the winner pays, the other keeps their money', (rd === 5 ? rb === 49500 && tb === 50000 : tb === 49500 && rb === 50000), `${rb} ${tb}`);
  const sellerBal = await bal(bot);
  check('auction: seller paid once', sellerBal > 50000 && sellerBal <= 50500, sellerBal);
  // Categories and history.
  consoleCmd('give Tester iron_sword 1'); await sleep(800);
  await bot.equip(bot.inventory.items().find(i => i.name === 'iron_sword'), 'hand'); await sleep(300);
  await bot.cmd('ah sell 100', 1200); bot.take();
  await rival.openWin('ah'); await rival.clickName(/Category/, 0, 900);
  const cat1 = rival.find(/Category/); const shown = rival.slots().filter(s => s.slot !== cat1?.slot && !/Category/.test(s.name) && /sword|diamond/i.test(s.type)).map(s => s.type);
  check('auction: category button filters listings (Weapons shows the sword)', /Weapons/.test(cat1?.name || '') && shown.join() === 'iron_sword', `${cat1?.name} ${shown}`);
  await rival.closeWin();
  await bot.openWin('ah'); await bot.clickName(/History/, 0, 1500);
  const sold = bot.slots().find(s => /diamond/i.test(s.type));
  check('auction: history menu lists the sale', /HISTORY|History/i.test(bot.title() || '') && sold && /Sold/i.test(sold.lore.join(' ')), `${bot.title()} ${sold && sold.lore.join(' / ')}`);
  await bot.closeWin();
  // Staff removes a listing; the item goes back to the seller's collection box.
  consoleCmd('give Rival gold_ingot 3'); await sleep(800);
  await rival.equip(rival.inventory.items().find(i => i.name === 'gold_ingot'), 'hand'); await sleep(300);
  await rival.cmd('ah sell 90', 1200); rival.take();
  let out = await consoleOut('ah purge Rival spam', 1500);
  const rmsg = rival.take();
  check('auction: staff purge removes listings and tells the seller', /Removed 1|removed 1|1 listing/i.test(out) && /removed|staff/i.test(rmsg), out.trim().split('\n').slice(-1)[0] + ' | ' + rmsg);
  await rival.openWin('ah collect'); const gold = rival.find(/gold/i);
  if (gold) await rival.clickName(/Claim all|Collect all/i, 0, 1200);
  await rival.closeWin();
  check('auction: removed item comes back through the collection box', !!gold && count(rival, 'gold_ingot') === 3, `${rival.title()} ${count(rival, 'gold_ingot')}`);

  // ---------------------------------------------------------------- Shop stock and limits
  await third.closeWin();
  await third.openWin('shop'); await third.clickName(/Special/, 0, 900);
  const ely = third.find(/^Elytra/);
  check('shop: stock and personal limit shown on the item', ely && /Stock: 3/.test(ely.lore.join(' ')) && /buy: 1 more/.test(ely.lore.join(' ')), ely && ely.lore.join(' / '));
  await third.click(ely.slot, 0, 0, 900); await third.clickName(/^Buy 1$/, 0, 1000);
  check('shop: purchase over the confirm limit asks for confirmation', !!third.find(/Confirm/), third.title() + ' ' + names(third));
  await third.clickName(/Confirm/, 0, 1500); await third.closeWin();
  check('shop: elytra bought', count(third, 'elytra') === 1, third.take());
  await third.openWin('shop'); await third.clickName(/Special/, 0, 900);
  const ely2 = third.find(/^Elytra/);
  check('shop: stock went down to 2', ely2 && /Stock: 2/.test(ely2.lore.join(' ')), ely2 && ely2.lore.join(' / '));
  await third.click(ely2.slot, 0, 0, 900); third.take();
  const buy2 = third.find(/^Buy 1$/); if (buy2) await third.click(buy2.slot, 0, 0, 1000);
  if (third.find(/Confirm/)) await third.clickName(/Confirm/, 0, 1500);
  await third.closeWin();
  const lim = third.take();
  check('shop: second elytra refused by the per-player limit', count(third, 'elytra') === 1 && /can buy 0 more|limit/i.test(lim), lim);
  out = await consoleOut('shop log Third 5', 1800);
  check('shop: /shop log shows the purchase', /Elytra/i.test(out) && /25,000|25000/.test(out), out.trim().split('\n').slice(-3).join(' / '));

  // ---------------------------------------------------------------- Rewards
  await rival.openWin('rewards weekly');
  check('rewards: weekly menu opens', /Weekly/.test(rival.title() || ''), rival.title());
  await rival.clickName(/Weekly supplies/, 0, 1200);
  check('rewards: weekly reward claimed', count(rival, 'cooked_beef') === 32, rival.take());
  await rival.clickName(/Weekly supplies/, 0, 1000);
  check('rewards: weekly reward only once per week', count(rival, 'cooked_beef') === 32 && /already claimed/i.test(rival.take()), count(rival, 'cooked_beef'));
  await rival.closeWin(); await rival.cmd('rewards claim', 1200); rival.take();
  await rival.openWin('rewards history'); await sleep(1200);
  const hist = rival.slots().filter(s => /Weekly supplies|Day 1/.test(s.name)).map(s => s.name);
  check('rewards: history lists the claims', hist.length === 2, `${rival.title()} ${names(rival)}`);
  await rival.closeWin();

  // ---------------------------------------------------------------- Crates: editor, statistics
  await bot.openWin('crate editor'); await bot.clickName(/Create a crate/, 0, 800);
  bot.chat('livecrate'); await sleep(2000);
  check('crates: editor creates a crate from chat', /livecrate/.test(bot.title() || ''), bot.title() + ' ' + bot.take());
  consoleCmd('give Tester emerald 7'); await sleep(900);
  await bot.equip(bot.inventory.items().find(i => i.name === 'emerald'), 'hand'); await sleep(300);
  await bot.clickName(/Animation/, 0, 700); await bot.clickName(/Animation/, 0, 700); // roll -> shuffle -> instant
  await bot.clickName(/Prizes/, 0, 900); await bot.clickName(/Add held item/, 0, 1000);
  check('crates: held item added as a prize', !!bot.find(/7x Emerald/), names(bot));
  await bot.closeWin();
  out = await consoleOut('crate list');
  check('crates: new crate saved with 1 prize and instant animation', /livecrate\) 1 prizes.*instant/.test(out), out.trim().split('\n').slice(-5).join(' / '));
  await consoleOut('crate givekey Rival livecrate 2 virtual');
  await rival.cmd('crate open livecrate', 1500); await rival.cmd('crate open livecrate', 1500); rival.take();
  check('crates: prizes from the new crate', count(rival, 'emerald') === 14, count(rival, 'emerald'));
  out = await consoleOut('crate stats livecrate', 1800);
  check('crates: statistics count the openings', /2 opened by 1 players/.test(out) && /2x/.test(out), out.trim().split('\n').slice(-3).join(' / '));
  await bot.openWin('crate stats'); await sleep(1200); await bot.clickName(/livecrate|Livecrate/i, 0, 1500);
  const statItem = bot.find(/Emerald/);
  check('crates: statistics menu shows wins per prize', statItem && /Won: 2 times/.test(statItem.lore.join(' ')), statItem && statItem.lore.join(' / '));
  await bot.closeWin();

  // ---------------------------------------------------------------- Claims
  tp('Tester', '1000.5', '1000.5'); tp('Rival', '1003.5', '1000.5'); await sleep(2000); bot.take(); rival.take();
  await rival.cmd('claim blocks', 1000); out = rival.take();
  check('claims: /claim blocks shows base, playtime, bonus and bought chunks', /used of/.test(out) && /Base:/.test(out) && /Playtime:/.test(out), out);
  await consoleOut('claim bonus Rival add 5', 1500);
  await rival.cmd('claim blocks', 1000); out = rival.take();
  check('claims: staff bonus adds chunks', /Bonus: \+5/.test(out), out);
  await bot.cmd('claim', 1500); bot.take();
  await bot.cmd('claim transfer Rival', 1500);
  check('claims: transfer asks for confirmation', !!bot.find(/Confirm/), bot.title() + ' ' + names(bot));
  await bot.clickName(/Confirm/, 0, 1500);
  const tmsg = bot.take(), rmsg2 = rival.take();
  check('claims: claim transferred and the new owner told', /now belongs to Rival/.test(tmsg) && /gave you the claim/.test(rmsg2), tmsg + ' | ' + rmsg2);
  await bot.cmd('claim info', 1000); out = bot.take();
  check('claims: new owner shown', /Owner: Rival/.test(out), out);
  await bot.openWin('claim all');
  const any = bot.slots().find(s => /Owner: Rival/.test(s.lore.join(' ')));
  check('claims: staff list of every claim', /ALL CLAIMS/.test(bot.title() || '') && any && /Owner: Rival/.test(any.lore.join(' ')), bot.title() + ' ' + (any && any.lore.join(' / ')));
  await bot.closeWin();
  // WorldGuard region and GriefPrevention claim can't be claimed.
  tp('Rival', '488.5', '488.5'); await sleep(1800); rival.take();
  await rival.cmd('claim', 1500); out = rival.take();
  check('claims: chunk inside a WorldGuard region refused', /overlaps WorldGuard region testregion/.test(out), out);
  tp('Rival', '-505.5', '-505.5'); await sleep(1800); rival.take();
  await rival.cmd('claim', 1500); out = rival.take();
  check('claims: chunk inside a GriefPrevention claim refused', /overlaps GriefPrevention claim of Tester/.test(out), out);
  // Import the GriefPrevention claim.
  out = await consoleOut('claim import griefprevention', 2500);
  check('claims: GriefPrevention import preview changes nothing', /Preview/.test(out) && /1 of 1/.test(out), out.trim().split('\n').slice(-3).join(' / '));
  out = await consoleOut('claim import griefprevention confirm', 2500);
  check('claims: GriefPrevention claim imported', /Imported 1 GriefPrevention claims \(9 chunks\)/.test(out), out.trim().split('\n').slice(-2).join(' / '));
  await rival.cmd('claim info', 1000); out = rival.take();
  check('claims: imported claim keeps owner and trusted builder', /Owner: Tester/.test(out) && /Rival/.test(out), out);
  out = await consoleOut('claim import griefprevention confirm', 2500);
  check('claims: running the import again adds nothing', /Imported 0/.test(out) && /1 imported before/.test(out), out.trim().split('\n').slice(-2).join(' / '));

  save('phase3'); bot.quit(); rival.quit(); third.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('phase3'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('phase3'); process.exit(3); }, 300000);
