// Phase 2: NexusEconomy, warp categories and prices, per-world homes, timed kits and the kit editor,
// onboarding and world spawns, EssentialsX import. Run after reset.sh (a1-a3 may run before it).
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const LOG = '/home/user/testserver/server.out';
const PLUGINS = '/home/user/testserver/plugins';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function bal(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
const near = (bot, x, z, d = 2) => Math.abs(bot.entity.position.x - x) < d && Math.abs(bot.entity.position.z - z) < d;
async function answer(bot, text, wait = 900) { bot.chat(text); await sleep(wait); }
function setYaml(file, from, to) { const p = `${PLUGINS}/${file}`; const s = fs.readFileSync(p, 'utf8'); if (!s.includes(from)) throw new Error(`${file}: "${from}" not found`); fs.writeFileSync(p, s.replace(from, to)); }

// Leftovers of an earlier run in the Essentials folder (warps, spawn, the test kit).
fs.rmSync(`${PLUGINS}/Essentials/warps`, { recursive: true, force: true }); fs.rmSync(`${PLUGINS}/Essentials/spawn.yml`, { force: true });
{ const ek = `${PLUGINS}/Essentials/kits.yml`; if (fs.existsSync(ek)) { const t = fs.readFileSync(ek, 'utf8'); const i = t.indexOf('  esskit:'); if (i > 0) fs.writeFileSync(ek, t.slice(0, i)); } }
const KITS = `${PLUGINS}/NexusKits/kits.yml`; const kitsBackup = fs.readFileSync(KITS, 'utf8');
function restoreKits() { fs.writeFileSync(KITS, kitsBackup); consoleCmd('kit reload'); }
(async () => {
  const bot = make('Tester'); const rival = make('Rival'); await bot.ready; await rival.ready; await sleep(1500);
  consoleCmd('op Tester'); consoleCmd('deop Rival'); consoleCmd('gamemode survival Tester'); consoleCmd('gamemode survival Rival');
  consoleCmd('combat untag Tester'); consoleCmd('combat untag Rival');
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 100.5 -60 100.5'); consoleCmd('execute in minecraft:overworld run minecraft:tp Rival 103.5 -60 100.5'); await sleep(2000); bot.take(); rival.take();

  // ---------------------------------------------------------------- economy (EssentialsX holds the money)
  let out = await consoleOut('eco status');
  check('economy: /eco status reports EssentialsX as the money provider', /Essentials/i.test(out), out.trim().split('\n').slice(-6).join(' / '));
  consoleCmd('eco set Tester 1000'); consoleCmd('eco set Rival 50'); await sleep(1200);
  check('economy: /eco set from console (through Vault)', await bal(bot) === 1000);
  await bot.cmd('pay Rival 125', 1200);
  const payMsg = bot.take();
  check('economy: /pay moves money', await bal(bot) === 875 && await bal(rival) === 175, payMsg);
  await bot.openWin('eco menu');
  check('economy: /eco menu opens the economy menu', /ECONOMY|Economy/i.test(bot.title() || ''), bot.title());
  const hist = bot.find(/history/i);
  if (hist) { await bot.click(hist.slot, 0, 0, 1500); }
  const histItems = bot.slots().filter(s => /125/.test(s.name + ' ' + s.lore.join(' ')));
  check('economy: history menu shows the payment', histItems.length > 0, bot.title() + ' :: ' + bot.slots().map(s => s.name).join(' | '));
  await bot.closeWin();
  await bot.closeWin(); bot.take();
  await bot.cmd('baltop', 900);
  check('economy: /baltop explains the ranking needs NexusEconomy balances (EssentialsX mode)', /ranking needs NexusEconomy/.test(bot.take()));
  await rival.cmd('eco give Rival 100', 800);
  check('economy: non-admins can\'t use /eco give', !/Gave|gave/.test(rival.take()) && await bal(rival) === 175);
  out = await consoleOut('papi parse Tester %nexus_economy_balance_formatted% %nexus_economy_provider%');
  check('economy: PlaceholderAPI %nexus_economy_*%', /875/.test(out) && /Essentials/i.test(out), out.trim().split('\n').slice(-1)[0]);

  // ---------------------------------------------------------------- warps: categories and prices
  await bot.cmd('setwarp market', 900); await bot.cmd('warps category market shops', 900);
  check('warps: /warps category moves a warp to Shops', /shops/i.test(bot.take()));
  await bot.openWin('warps categories');
  check('warps: categories menu lists Shops with 1 warp', bot.slots().some(s => /Shops/.test(s.name) && /1/.test(s.lore.join(' '))), bot.slots().map(s => s.name + ':' + s.lore.join(' ')).join(' | '));
  await bot.clickName(/Shops/, 0, 900);
  check('warps: clicking a category shows its warps', bot.slots().some(s => /market/i.test(s.name)), bot.title());
  await bot.closeWin();
  consoleCmd('execute in minecraft:overworld run minecraft:tp Rival 140.5 -60 140.5'); await sleep(1200);
  await rival.cmd('setwarp rivalshop', 900); await rival.cmd('warps price rivalshop 40', 900);
  check('warps: owner sets a visit price', /40/.test(rival.take()));
  const tb = await bal(bot), rb = await bal(rival);
  consoleCmd('lp user Tester permission set nexuswarps.bypass.cost false'); await sleep(800);
  await bot.cmd('warp rivalshop', 4500);
  const tb2 = await bal(bot), rb2 = await bal(rival);
  check('warps: visiting a priced player warp pays the owner', near(bot, 140.5, 140.5) && tb - tb2 === 40 && rb2 - rb === 40, `${tb}->${tb2}, owner ${rb}->${rb2}`);
  consoleCmd('lp user Tester permission unset nexuswarps.bypass.cost');

  // ---------------------------------------------------------------- homes: per-world limit and blocked-from world
  setYaml('NexusHomes/config.yml', '  world-limits: {}', '  world-limits:\n    world: 1');
  consoleCmd('homes reload'); await sleep(1000);
  consoleCmd('execute in minecraft:overworld run minecraft:tp Rival 150.5 -60 150.5'); await sleep(1000); rival.take();
  await rival.cmd('sethome one', 900); await rival.cmd('sethome two', 900);
  out = rival.take();
  check('homes: homes.world-limits allows only 1 home in "world"', /only have 1 home/.test(out), out);
  setYaml('NexusHomes/config.yml', '  blocked-from-worlds: []', '  blocked-from-worlds: [world]');
  consoleCmd('homes reload'); await sleep(1000); rival.take();
  await rival.cmd('home one', 1200);
  check('homes: teleport.blocked-from-worlds refuses /home', /can't teleport home from world/.test(rival.take()));
  setYaml('NexusHomes/config.yml', '  blocked-from-worlds: [world]', '  blocked-from-worlds: []');
  setYaml('NexusHomes/config.yml', '  world-limits:\n    world: 1', '  world-limits: {}');
  consoleCmd('homes reload'); await sleep(800);

  // ---------------------------------------------------------------- kits: in-game editor and a timed kit
  consoleCmd('kit delete event'); consoleCmd('clear Tester'); consoleCmd('give Tester diamond 7'); consoleCmd('give Tester golden_apple 1'); await sleep(1200); bot.take();
  await bot.openWin('kit editor');
  check('kits: /kit editor opens', /Editor/.test(bot.title() || ''), bot.title());
  bot.setQuickBarSlot(1); await sleep(300); // hand: golden apple (slot 2) becomes the icon
  await bot.clickName(/New kit/, 0, 900); await answer(bot, 'event', 1500);
  check('kits: new kit "event" created from chat', /Edit event/.test(bot.title() || ''), bot.title() + ' ' + bot.take());
  await bot.clickName(/Edit items/, 0, 1200);
  check('kits: Edit items opens the kit chest', /Kit items/.test(bot.title() || ''), bot.title());
  const win = bot.currentWindow;
  const dia = win.slots.findIndex((s, i) => i >= win.inventoryStart && s && s.name === 'diamond');
  await bot.click(dia, 0, 0, 400); await bot.click(0, 0, 0, 400); // move the diamonds into the chest
  await bot.closeWin(); await sleep(1200);
  out = bot.take();
  check('kits: closing the chest saves the items', /now has 1 stacks/.test(out) && /Edit event/.test(bot.title() || ''), out + ' / ' + bot.title());
  await bot.clickName(/Price/, 0, 900); await answer(bot, '30');
  await bot.clickName(/Permission/, 0, 900); await answer(bot, 'none');
  await bot.clickName(/Available from/, 0, 900); await answer(bot, '2999-01-01');
  check('kits: price, permission and start date set in the editor', /Available from: 2999-01-01 00:00/.test(bot.slots().map(s => s.name).join('|')), bot.slots().map(s => s.name).join(' | '));
  await bot.closeWin();
  rival.take();
  await rival.cmd('kit event', 1000);
  check('kits: timed kit refused before its start', /can be claimed from 2999-01-01/.test(rival.take()));
  consoleCmd('kit edit event'); // console can't open menus: just a no-op check that it doesn't break
  await bot.openWin('kit edit event'); await bot.clickName(/Available from/, 0, 900); await answer(bot, 'none'); await bot.closeWin();
  const rb3 = await bal(rival);
  await rival.cmd('kit event', 1200); rival.take();
  check('kits: kit made in the editor can be claimed (7 diamonds, $30)', count(rival, 'diamond') === 7 && rb3 - await bal(rival) === 30, `diamonds ${count(rival, 'diamond')}`);
  const kitsYml = fs.readFileSync(`${PLUGINS}/NexusKits/kits.yml`, 'utf8');
  check('kits: editor changes are written to kits.yml', /\n  event:/.test(kitsYml) && /cost: 30/.test(kitsYml));

  // ---------------------------------------------------------------- spawn: world spawns and onboarding
  consoleCmd('execute in minecraft:the_nether run minecraft:tp Tester 8.5 100 8.5'); await sleep(2000); bot.take();
  consoleCmd('execute in minecraft:the_nether run minecraft:setblock 8 99 8 netherrack'); await sleep(500);
  await bot.cmd('setspawn nether', 1000);
  const setMsg = bot.take(); const netherName = (setMsg.match(/ in (\S+) \(priority/) || [])[1];
  check('spawn: /setspawn in the nether', !!netherName, setMsg);
  out = await consoleOut(`spawns world ${netherName} nether`);
  check('spawn: /spawns world links the nether to its own spawn', /now use the spawn nether/.test(out), out.trim().split('\n').slice(-1)[0]);
  consoleCmd('execute in minecraft:the_nether run minecraft:tp Tester 60.5 100 60.5'); await sleep(1500);
  await bot.cmd('spawn', 1500);
  check('spawn: /spawn in the nether goes to the nether spawn', near(bot, 8.5, 8.5) && bot.game.dimension.includes('nether'), JSON.stringify(bot.entity.position) + ' ' + bot.game.dimension);
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 100.5 -60 100.5'); await sleep(1500);
  await bot.cmd('spawn', 1500);
  check('spawn: /spawn in the overworld still goes to main', near(bot, 0.5, 0.5), JSON.stringify(bot.entity.position));
  consoleCmd(`spawns world ${netherName} none`); consoleCmd('delspawn nether'); await sleep(800);
  const newbie = make('Newbie' + (Date.now() % 1000)); await newbie.ready;
  await sleep(8000);
  const early = newbie.msgs.join('\n');
  await sleep(20000);
  const onb = newbie.msgs.join('\n');
  check('spawn: onboarding title for a brand-new player', /Let's show you around/.test(early), early.slice(-300));
  check('spawn: onboarding steps follow one after another', /This is spawn/.test(early) && !/pay friends/.test(early)
    && /sethome/.test(onb) && /\/warps/.test(onb) && /pay friends/.test(onb) && /all set/.test(onb), onb.slice(-500));
  newbie.quit();

  // ---------------------------------------------------------------- EssentialsX data and the importers
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 120.5 -60 120.5'); await sleep(1500);
  await bot.cmd('essentials:sethome esshome', 1200);
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 125.5 -60 125.5'); await sleep(1200);
  await bot.cmd('essentials:setwarp esswarp', 1200);
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 130.5 -60 130.5'); await sleep(1200);
  await bot.cmd('essentialsspawn:setspawn', 1200);
  consoleCmd('clear Tester'); consoleCmd('give Tester iron_sword 1'); consoleCmd('give Tester bread 12'); await sleep(1200);
  bot.setQuickBarSlot(0); await sleep(400); consoleCmd('minecraft:enchant Tester minecraft:sharpness 3'); await sleep(800);
  await bot.cmd('essentials:createkit esskit 120', 1500);
  const essOut = bot.take();
  const essKits = fs.existsSync(`${PLUGINS}/Essentials/kits.yml`) ? fs.readFileSync(`${PLUGINS}/Essentials/kits.yml`, 'utf8') : '';
  check('essentials: (setup) Essentials home, warp, spawn and kit created', /esskit/.test(essKits) && fs.existsSync(`${PLUGINS}/Essentials/warps/esswarp.yml`) && fs.existsSync(`${PLUGINS}/Essentials/spawn.yml`), essOut);
  await sleep(2500); // Essentials saves userdata asynchronously
  out = await consoleOut('homes import essentials', 3000);
  check('essentials: /homes import essentials', /Imported [1-9]\d* homes/.test(out), out.trim().split('\n').slice(-1)[0]);
  await bot.cmd('home esshome', 1500);
  check('essentials: imported home works', near(bot, 120.5, 120.5), JSON.stringify(bot.entity.position));
  out = await consoleOut('warps import essentials', 2500);
  check('essentials: /warps import essentials', /Imported 1 warps/.test(out), out.trim().split('\n').slice(-1)[0]);
  await bot.cmd('warp esswarp', 1500);
  check('essentials: imported warp works', near(bot, 125.5, 125.5), JSON.stringify(bot.entity.position));
  out = await consoleOut('spawns import essentials overwrite', 2500);
  check('essentials: /spawns import essentials (default group = main spawn)', /Imported [1-9] spawns/.test(out), out.trim().split('\n').slice(-1)[0]);
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 100.5 -60 100.5'); await sleep(1200);
  await bot.cmd('spawn', 1500);
  check('essentials: /spawn goes to the imported spawn', near(bot, 130.5, 130.5), JSON.stringify(bot.entity.position));
  consoleCmd('kit delete esskit'); await sleep(500);
  out = await consoleOut('kit import essentials', 2500);
  check('essentials: /kit import essentials', /Imported [1-9]\d* kits/.test(out) && /Unreadable lines: 0/.test(out), out.trim().split('\n').slice(-3).join(' / '));
  consoleCmd('clear Rival'); consoleCmd('lp user Rival permission set essentials.kits.esskit true'); await sleep(1200); rival.take();
  await rival.cmd('kit esskit', 1500);
  const sword = rival.inventory.items().find(i => i.name === 'iron_sword');
  check('essentials: imported kit gives the same items (enchanted sword + 12 bread)', !!sword && count(rival, 'bread') === 12 && /"level":3/.test(JSON.stringify(sword.enchants || sword.components || '')), rival.take());
  // restore the main spawn used by the other suites
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 0.5 -60 0.5'); await sleep(1000); await bot.cmd('setspawn main', 800);

  restoreKits();
  save('phase2'); bot.quit(); rival.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); restoreKits(); save('phase2'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('phase2'); process.exit(3); }, 300000);
