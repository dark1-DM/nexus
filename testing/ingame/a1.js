// Core, homes, warps, spawn
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const near = (bot, x, z, d = 2) => Math.abs(bot.entity.position.x - x) < d && Math.abs(bot.entity.position.z - z) < d;
(async () => {
  const bot = make('Tester'); await bot.ready; consoleCmd('op Tester'); consoleCmd('tp Tester 0.5 -60 0.5'); await sleep(2000); bot.take();
  // ---- Core
  await bot.openWin('nexus');
  check('core: /nexus opens admin panel', /Admin panel/.test(bot.title()), bot.title());
  const info = bot.find(/NexusCore v/);
  check('core: panel shows MYSQL storage + EssentialsX economy', info && info.lore.join(' ').includes('MYSQL') && info.lore.join(' ').includes('EssentialsX'), info && info.lore.join(' / '));
  const integ = bot.find(/Integrations/);
  check('core: Vault, PlaceholderAPI, LuckPerms detected', integ && /Vault: ● Enabled/.test(integ.lore.join('|')) && /PlaceholderAPI: ● Enabled/.test(integ.lore.join('|')) && /LuckPerms: ● Enabled/.test(integ.lore.join('|')), integ && integ.lore.join(' / '));
  await bot.clickName(/^Modules$/);
  check('core: Modules button opens modules menu', /Modules/i.test(bot.title() || ''), bot.title());
  const mods = bot.slots().filter(s => /^Nexus/.test(s.name)).map(s => s.name);
  check('core: modules menu lists the Nexus modules (Phase 4 ones included)', mods.length >= 13 && mods.includes('NexusOrigins') && mods.includes('NexusItems'), mods.join(','));
  const back = bot.find(/Back/);
  if (back) { await bot.click(back.slot); check('core: back button returns to admin panel', /Admin panel/.test(bot.title() || ''), bot.title()); }
  else check('core: back button present in modules menu', false, bot.slots().map(s => s.name).join('|'));
  await bot.clickName(/Debug logging/);
  check('core: debug toggle updates in place', /Enabled/.test((bot.find(/Debug logging/) || {lore:[]}).lore.join(' ')), (bot.find(/Debug logging/) || {lore:[]}).lore.join(' '));
  await bot.clickName(/Debug logging/);
  await bot.clickName(/Reload everything/, 0, 800);
  check('core: reload asks for confirmation', /Confirm/.test(bot.title() || ''), bot.title());
  await bot.clickName(/Confirm/, 0, 2000);
  const rl = bot.take();
  check('core: confirming reloads', /reload/i.test(rl), rl);
  if (!/Admin panel/.test(bot.title() || '')) await bot.openWin('nexus');
  await bot.clickName(/Close/);
  check('core: close button closes', !bot.currentWindow || bot.currentWindow.type === 'minecraft:inventory' || bot.currentWindow.id === 0, bot.title());
  await bot.cmd('nexus info', 1000);
  const infoTxt = bot.take();
  check('core: /nexus info in chat', /MYSQL/i.test(infoTxt) && /Essentials/i.test(infoTxt), infoTxt);

  // ---- Homes (start at 0,0: the bot may log in where an earlier suite left it)
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 0.5 -60 0.5'); await sleep(1500);
  await bot.cmd('sethome base', 1000);
  check('homes: /sethome base', /base/i.test(bot.take()), '');
  consoleCmd('tp Tester 40.5 -60 40.5'); await sleep(1500);
  await bot.openWin('homes');
  const baseItem = bot.find(/^base$/);
  check('homes: menu lists home "base"', !!baseItem, bot.slots().map(s => s.name).join('|'));
  await bot.clickName(/Set a home here/, 0, 800);
  check('homes: create button asks for a name in chat', /name/i.test(bot.take()) , '');
  bot.chat('garden'); await sleep(1200);
  check('homes: chat answer creates "garden"', /garden/i.test(bot.take()), '');
  await bot.openWin('homes');
  check('homes: both homes listed', bot.find(/^base$/) && bot.find(/^garden$/), bot.slots().map(s => s.name).join('|'));
  await bot.clickName(/^base$/);
  console.log('   home options:', bot.slots().map(s => s.name).filter(n => n.trim()).join(' | '));
  const tp = bot.find(/Teleport/i);
  check('homes: home options menu has teleport button', !!tp, bot.title());
  if (tp) { await bot.click(tp.slot, 0, 0, 5000); check('homes: menu teleport moves you to base', near(bot, 0.5, 0.5), JSON.stringify(bot.entity.position) + ' ' + bot.take()); }
  consoleCmd('tp Tester 40.5 -60 40.5'); await sleep(1500);
  await bot.cmd('home base', 5000);
  check('homes: /home base teleports after warm-up', near(bot, 0.5, 0.5), JSON.stringify(bot.entity.position) + ' ' + bot.take());
  // delete garden through the menu with confirm
  await bot.openWin('homes'); await bot.clickName(/^garden$/);
  const del = bot.find(/Delete/i);
  if (del) {
    await bot.click(del.slot);
    check('homes: delete asks for confirmation', /confirm|delete|sure/i.test(bot.title() || ''), bot.title());
    const yes = bot.find(/Confirm|Yes/i); if (yes) await bot.click(yes.slot, 0, 0, 1000);
    await bot.closeWin();
    await bot.cmd('homes list', 800);
    check('homes: garden deleted', !/garden/.test(bot.take().split('\n').filter(l => !/deleted/i.test(l)).join('\n')), '');
  } else check('homes: delete button', false, bot.slots().map(s => s.name).join('|'));
  await bot.closeWin();

  // ---- Warps
  consoleCmd('tp Tester 20.5 -60 0.5'); await sleep(1500);
  await bot.cmd('setwarp market', 1000);
  check('warps: /setwarp market', /market/i.test(bot.take()), '');
  consoleCmd('tp Tester 60.5 -60 60.5'); await sleep(1500);
  await bot.openWin('warps');
  const market = bot.find(/market/i);
  check('warps: menu lists market', !!market, bot.slots().map(s => s.name).join('|'));
  if (market) { await bot.click(market.slot, 1, 0, 5000); check('warps: right-clicking warp teleports', near(bot, 20.5, 0.5) || /options|market/i.test(bot.title() || ''), JSON.stringify(bot.entity.position) + ' ' + bot.title()); }
  if (bot.currentWindow) { console.log('   warp click opened:', bot.title(), bot.slots().map(s => s.name).join('|')); await bot.closeWin(); }
  consoleCmd('tp Tester 60.5 -60 60.5'); await sleep(1500);
  await bot.cmd('warp market', 5000);
  check('warps: /warp market teleports', near(bot, 20.5, 0.5), JSON.stringify(bot.entity.position) + ' ' + bot.take());
  await bot.openWin('warps'); await bot.clickName(/Filter/);
  check('warps: filter button cycles', /Server warps|Player warps/.test((bot.find(/Filter/) || {}).name || ''), (bot.find(/Filter/) || {}).name);
  await bot.clickName(/Sort/);
  check('warps: sort button cycles', /visited|Newest|Popular/i.test((bot.find(/Sort/) || {}).name || ''), (bot.find(/Sort/) || {}).name);
  await bot.closeWin();

  // ---- Spawn
  consoleCmd('tp Tester 80.5 -60 80.5'); await sleep(1500);
  await bot.cmd('spawn', 5000);
  check('spawn: /spawn teleports to main', near(bot, 0.5, 0.5), JSON.stringify(bot.entity.position) + ' ' + bot.take());
  consoleCmd('tp Tester 80.5 -60 80.5'); await sleep(1500);
  await bot.openWin('spawns'); await bot.clickName(/^main$/, 0, 5000);
  check('spawn: spawns menu click teleports', near(bot, 0.5, 0.5), JSON.stringify(bot.entity.position));
  await bot.closeWin();
  save('core-homes-warps-spawn'); bot.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('core-homes-warps-spawn'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('core-homes-warps-spawn'); process.exit(3); }, 170000);
