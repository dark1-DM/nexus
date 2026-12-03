// Security pass on the live server, as players without any staff rights:
//  - menu item theft: every click type a client can send (shift, number keys, offhand, drop, double-click, drag) and
//    putting own items into a menu
//  - races: two buyers on one auction listing at the same moment, payment and purchase spam, kit/reward/crate double use
//  - injection: MiniMessage/click tags and SQL in names typed by players
//  - permissions: every admin command, run by a normal player, changes nothing
//  - bad configuration: a broken YAML file and invalid values are reported and do not break the plugin
// Run: ./reset.sh && node s1.js
const lib = require('./lib');
const { sleep, consoleCmd } = lib;
// The AuraSkills health/mana action bar arrives every second; leave it out of what the checks read.
const make = (name) => { const b = lib.make(name); const take = b.take; b.take = () => take().split('\n').filter(l => !/Mana$|^AB:/.test(l)).join('\n'); return b; };
const { check, save } = require('./t');
const fs = require('fs');
const LOG = '/home/user/testserver/server.out';
const SRV = '/home/user/testserver';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function papi(who, text) { const out = await consoleOut(`papi parse ${who} ${text}`, 1200); const l = out.trim().split('\n').filter(x => /^\[\d\d:\d\d:\d\d INFO\]: /.test(x) && !/\]: \[[A-Za-z-]+\] /.test(x)).pop() || ''; return l.replace(/^\[[^\]]*\]:?\s*/, ''); }
async function bal(who) { return Number((await papi(who, '%nexus_economy_balance%')).replace(/[^\d.]/g, '')); }
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
const allItems = (bot) => bot.inventory.items().map(i => i.name + 'x' + i.count).join(',');
const NOISE = /\]:\s+at |^\s*at |Caused by|\.\.\. \d+ more|tunnel through proxy|minecraftservices|Services are unavailable|Failed to connect|Geyser|STUN|floodgate|locale|ViaVersion|Essentials|Skript.*github|api\.github\.com|PlaceholderAPI\] Failed|nightcore|DeluxeMenus\] (Could not setup|Found 'data')|TAB\] .*update|BlueMap.*(update|version)|ExcellentCrates\] Lang|is not supported by|CompletionException|IOException|moved too quickly|moved wrongly|GriefPrevention|Failed to deliver packet|issued server command/;

(async () => {
  let out;
  const n0 = logSize();
  const thief = make('Thief'); await thief.ready;
  const victim = make('Victim'); await victim.ready;
  const buyer = make('Buyer'); await buyer.ready;
  await sleep(1500);
  for (const p of ['Thief', 'Victim', 'Buyer']) { consoleCmd(`deop ${p}`); consoleCmd(`clear ${p}`); consoleCmd(`gamemode survival ${p}`); consoleCmd(`eco set ${p} 1000`); consoleCmd(`origin set ${p} human`); }
  consoleCmd('execute in minecraft:overworld run minecraft:tp Thief 500.5 -60 500.5');
  consoleCmd('execute in minecraft:overworld run minecraft:tp Victim 502.5 -60 500.5');
  consoleCmd('execute in minecraft:overworld run minecraft:tp Buyer 504.5 -60 500.5');
  await sleep(2500); thief.take(); victim.take(); buyer.take();
  for (const b of [thief, victim, buyer]) await b.closeWin();

  // ================================================================ menu item theft
  consoleCmd('give Thief stone 10'); await sleep(1000);
  await thief.openWin('shop');
  const menuNames = () => thief.slots().map(s => s.name);
  const target = thief.find(/Building Blocks/);
  const before = menuNames().join('|');
  const w = thief.currentWindow;
  const ownStone = () => w.slots.findIndex((it, i) => i >= w.inventoryStart && it && it.name === 'stone');
  // shift-click, number keys 1 and 9, offhand (F), drop one (Q), drop all (ctrl+Q), middle click, double-click
  for (const [mode, button, what] of [[1, 0, 'shift-click'], [2, 0, 'number key 1'], [2, 8, 'number key 9'], [2, 40, 'offhand swap'],
    [4, 0, 'drop (Q)'], [4, 1, 'drop stack (ctrl+Q)'], [3, 2, 'middle click'], [6, 0, 'double-click']]) {
    await thief.clickWindow(target.slot, button, mode).catch(() => { }); await sleep(500);
    // a menu click may navigate; come back to the categories
    if (!/Categories/.test(thief.title() || '')) { await thief.closeWin(); await thief.openWin('shop'); }
  }
  await sleep(800);
  const loot = thief.inventory.items().filter(i => i.name !== 'stone');
  const dropped = Object.values(thief.entities).filter(e => e.name === 'item' && e.position.distanceTo(thief.entity.position) < 6);
  check('theft: no click type takes a menu item (shift, number keys, offhand, drop, middle, double-click)', loot.length === 0 && dropped.length === 0 && count(thief, 'stone') === 10, `inv ${allItems(thief)} dropped ${dropped.length}`);
  check('theft: the menu is unchanged afterwards', menuNames().join('|') === before, menuNames().join('|'));
  // putting own items into the menu: shift-click from the inventory, then click-place into an empty menu slot
  const w2 = thief.currentWindow;
  const si = w2.slots.findIndex((it, i) => i >= w2.inventoryStart && it && it.name === 'stone');
  await thief.clickWindow(si, 0, 1).catch(() => { }); await sleep(600);
  check('theft: shift-clicking own items into a menu is refused (items stay with the player)', count(thief, 'stone') === 10 && !thief.slots().some(s => s.type === 'stone'), allItems(thief));
  const si2 = w2.slots.findIndex((it, i) => i >= w2.inventoryStart && it && it.name === 'stone');
  await thief.clickWindow(si2, 0, 0).catch(() => { }); await sleep(300); // stone on the cursor
  const empty = w2.slots.findIndex((it, i) => i < w2.inventoryStart && !it);
  if (empty >= 0) await thief.clickWindow(empty, 0, 0).catch(() => { });
  await sleep(500);
  await thief.closeWin(); await sleep(800);
  check('theft: placing own items into a menu slot is refused and they come back on close', count(thief, 'stone') === 10, allItems(thief));

  // ================================================================ races
  // two buyers click "buy" on one listing at the same moment
  consoleCmd('give Victim diamond 1'); await sleep(1000);
  const dia = victim.inventory.items().find(i => i.name === 'diamond'); await victim.equip(dia, 'hand'); await sleep(400);
  await victim.openWin('ah'); await victim.clickName(/Sell item in hand/, 0, 800); victim.chat('200'); await sleep(1800); victim.take();
  await victim.closeWin();
  const b0 = { thief: await bal('Thief'), buyer: await bal('Buyer'), victim: await bal('Victim') };
  await thief.openWin('ah'); await buyer.openWin('ah');
  const tl = thief.find(/diamond/i), bl = buyer.find(/diamond/i);
  check('race: (setup) both buyers see the listing', !!tl && !!bl, thief.slots().map(s => s.name).join('|'));
  if (tl && bl) {
    await Promise.all([thief.click(tl.slot, 0, 0, 800), buyer.click(bl.slot, 0, 0, 800)]);
    const tb = thief.find(/^Buy|Confirm/), bb = buyer.find(/^Buy|Confirm/);
    await Promise.all([tb ? thief.click(tb.slot, 0, 0, 1500) : null, bb ? buyer.click(bb.slot, 0, 0, 1500) : null]);
    for (const b of [thief, buyer]) if (b.currentWindow && b.find(/Confirm/)) await b.clickName(/Confirm/, 0, 0);
    await sleep(2500);
  }
  await thief.closeWin(); await buyer.closeWin();
  const diamonds = count(thief, 'diamond') + count(buyer, 'diamond');
  const b1 = { thief: await bal('Thief'), buyer: await bal('Buyer'), victim: await bal('Victim') };
  const paid = (b0.thief - b1.thief) + (b0.buyer - b1.buyer);
  check('race: two buyers at once: exactly one diamond is delivered', diamonds === 1, `thief ${count(thief, 'diamond')} buyer ${count(buyer, 'diamond')} ${thief.take()} ${buyer.take()}`);
  check('race: exactly one buyer is charged $200', paid === 200, JSON.stringify({ b0, b1 }));
  // payment burst (the 3 s pay cooldown is switched off for this, so the payments really race): 9 payments of $150 at once from $1000 → exactly 6 go through, never below zero, no money created
  // (9 is the most the vanilla chat spam filter lets through in one burst before it kicks)
  const ecoCfg = `${SRV}/plugins/NexusEconomy/config.yml`, ecoGood = fs.readFileSync(ecoCfg, 'utf8');
  fs.writeFileSync(ecoCfg, ecoGood.replace(/cooldown-seconds: \d+/, 'cooldown-seconds: 0')); await consoleOut('eco reload', 1500);
  consoleCmd('eco set Thief 1000'); consoleCmd('eco set Victim 0'); await sleep(1000);
  for (let i = 0; i < 9; i++) thief.chat('/pay Victim 150');
  await sleep(4000); thief.take();
  const tB = await bal('Thief'), vB = await bal('Victim');
  fs.writeFileSync(ecoCfg, ecoGood); await consoleOut('eco reload', 1500);
  check('race: a burst of payments never overdraws and never creates money', tB === 100 && vB === 900, `${tB} + ${vB}`);
  // shop buy spam: $20 left, the Buy 16 button costs $16 → one purchase
  consoleCmd('eco set Buyer 20'); consoleCmd('clear Buyer'); await sleep(800);
  await buyer.openWin('shop'); await buyer.clickName(/^Building Blocks/, 0, 1200); await buyer.clickName(/^Stone x16/, 0, 1200);
  const buy16 = buyer.find(/^Buy 16$/);
  if (buy16) { for (let i = 0; i < 8; i++) await buyer.clickWindow(buy16.slot, 0, 0).catch(() => { }); }
  await sleep(2500); await buyer.closeWin();
  check('race: clicking Buy 8 times with money for one buys exactly one', count(buyer, 'stone') === 16 && (await bal('Buyer')) === 4, `${allItems(buyer)} $${await bal('Buyer')}`);
  // kit and reward spam
  consoleCmd('clear Victim'); await sleep(500); victim.take();
  for (let i = 0; i < 6; i++) victim.chat('/kit daily');
  await sleep(2500); out = victim.take();
  const claims = (out.match(/You claimed the Daily kit/g) || []).length, refused = (out.match(/claim Daily again/g) || []).length;
  check('race: /kit sent 6 times at once gives the kit once, the other 5 are on cooldown', claims === 1 && refused === 5, out);
  await victim.openWin('rewards'); const day = victim.find(/^Day 1/);
  if (day) { for (let i = 0; i < 6; i++) await victim.clickWindow(day.slot, 0, 0).catch(() => { }); }
  await sleep(2500); out = victim.take(); await victim.closeWin();
  check('race: clicking the daily reward 6 times claims it once', (out.match(/claimed Day 1/g) || []).length === 1, out);
  // one crate key, opened twice at once
  consoleCmd('crate givekey Victim vote 1 virtual'); await sleep(1000); victim.take();
  victim.chat('/crate open vote'); victim.chat('/crate open vote'); victim.chat('/crate open vote');
  await sleep(6000); out = victim.take();
  const keys = await papi('Victim', '%nexus_crates_keys_vote%');
  check('race: one key opens the crate once', keys === '0' && (out.match(/won|You got|You received/gi) || []).length <= 1, `keys ${keys} ${out.slice(0, 300)}`);

  // ================================================================ injection through names players type
  const evil = "<red><click:run_command:'/op Thief'>x";
  await sleep(1500); thief.take();
  thief.chat(`/sethome ${evil}`); await sleep(2000); out = thief.take();
  await thief.openWin('homes'); const homeNames = thief.slots().map(s => s.name).join('|'); await thief.closeWin();
  const opped = /true/.test(await papi('Thief', '%player_is_op%'));
  check('injection: MiniMessage/click tags in a home name are refused or shown as text, never run', !opped && !/Made Thief a server operator/.test(logSince(n0)) && (/isn't allowed|invalid|only|letters|can't|cannot/i.test(out) || homeNames.includes('<red>')), `${out} | ${homeNames}`);
  thief.chat("/setwarp x');DROP TABLE nexus_warps;--"); await sleep(1200); out = thief.take();
  const tables = await consoleOut('nexus info', 1500);
  await thief.openWin('warps'); const warpsOk = !!thief.title(); await thief.closeWin();
  check("injection: SQL in a warp name is refused and the warps table is intact", warpsOk && /invalid|only|letters|can't|cannot|Use/i.test(out), out);
  await thief.openWin('ah'); await thief.clickName(/^Search/, 0, 800); thief.chat("%' OR '1'='1"); await sleep(1500); out = thief.take();
  const searchTitle = thief.title() || ''; await thief.closeWin();
  check('injection: SQL in the auction search is only a search term', !/error|exception/i.test(out), `${searchTitle} ${out}`);
  victim.chat('<rainbow>hi</rainbow> <click:run_command:/op Victim>click me'); await sleep(1200);
  check('injection: chat tags from players do not run commands', !/true/.test(await papi('Victim', '%player_is_op%')));

  // ================================================================ permissions: admin commands as a normal player
  consoleCmd('eco set Thief 0'); consoleCmd('clear Thief'); await sleep(800); thief.take();
  const adminCmds = ['nexus reload', 'nexus info', 'nexus player Victim', 'nexus log', 'nexus admin', 'nadmin', 'nexus debug',
    'eco give Thief 1000', 'eco set Thief 99999', 'eco take Victim 100', 'homes reload', 'warps reload', 'shop editor', 'shop log',
    'ah admin', 'ah purge Victim', 'claim bypass', 'claim admin', 'claim bonus Thief add 100', 'claim all', 'kit give Thief vip',
    'kit editor', 'rewards reset Victim', 'quests xp Thief 1000', 'quests editor', 'combat tag Victim', 'crate givekey Thief vote 5',
    'crate editor', 'setspawn', 'spawn send Victim', 'origin set Thief demon', 'origin setlevel Thief human 30', 'nskills setlevel Thief mining 99',
    'jobs xp give Thief miner 100000', 'cosmetics give Thief flame-halo', 'nitems give Thief healing_draught 5', 'ndiscord status', 'ndiscord reload'];
  const notDenied = [];
  for (const c of adminCmds) {
    thief.take(); thief.chat('/' + c); await sleep(1100); // slower than the vanilla chat spam filter
    const o = thief.take();
    if (thief.currentWindow) { notDenied.push(c + ' (opened ' + thief.title() + ')'); await thief.closeWin(); continue; }
    if (!/permission|not allowed|can't use|cannot use|do not have|don't have|Unknown or incomplete|unknown command/i.test(o)) notDenied.push(c + ': ' + o.replace(/\n/g, ' ').slice(0, 80));
  }
  check(`permissions: all ${adminCmds.length} admin commands are refused for a normal player`, notDenied.length === 0, notDenied.join(' || '));
  const tbal = await bal('Thief'), tkeys = await papi('Thief', '%nexus_crates_keys_vote%'), torigin = await papi('Thief', '%nexus_origins_id%');
  check('permissions: and nothing changed (money, keys, items, origin, op)', tbal === 0 && tkeys === '0' && thief.inventory.items().length === 0 && /human/i.test(torigin) && !/true/.test(await papi('Thief', '%player_is_op%')),
    `bal ${tbal} keys ${tkeys} items ${allItems(thief)} origin ${torigin}`);

  // ================================================================ bad configuration
  const warpsCfg = `${SRV}/plugins/NexusWarps/config.yml`;
  const good = fs.readFileSync(warpsCfg, 'utf8');
  fs.writeFileSync(warpsCfg, good + '\nbroken: [unclosed\n  - : :\n');
  try {
    out = await consoleOut('nexus reload warps', 2500);
    await thief.openWin('warps'); const stillWorks = !!thief.title(); await thief.closeWin();
    const lines = out.split('\n').filter(l => /NexusWarps|NEXUS/.test(l));
    check('config: a broken YAML file on reload is reported (file and line, no stack trace) and the previous settings are kept',
      /Invalid YAML in config\.yml \(line \d+/.test(out) && /keeping the settings loaded before/.test(out) && /kept their previous settings: config\.yml/.test(out)
      && !/\tat |^\s+at /m.test(out) && stillWorks, lines.slice(0, 4).join(' / '));
  } finally { fs.writeFileSync(warpsCfg, good); }
  await consoleOut('nexus reload warps', 1500);
  const shopCfg = fs.readdirSync(`${SRV}/plugins/NexusShop`).find(f => /categor|shop/.test(f) && f.endsWith('.yml') && /stone/i.test(fs.readFileSync(`${SRV}/plugins/NexusShop/${f}`, 'utf8')));
  if (shopCfg) {
    const path = `${SRV}/plugins/NexusShop/${shopCfg}`; const orig = fs.readFileSync(path, 'utf8');
    fs.writeFileSync(path, orig.replace(/(stone: \{ material: STONE, amount: 16, buy: )16/, '$1-50'));
    out = await consoleOut('shop reload', 2500);
    consoleCmd('eco set Buyer 100'); await sleep(500);
    await buyer.openWin('shop'); await buyer.clickName(/^Building Blocks/, 0, 1200);
    const first = buyer.slots().find(s => /^Stone x16$/.test(s.name));
    const lore = first ? first.lore.join(' ') : '';
    await buyer.closeWin();
    check('config: a negative price is reported and never pays the player', /stone: buy price -50 is not a valid price/.test(out) && !/Buy: \$-/.test(lore) && (await bal('Buyer')) === 100, `${out.split('\n').filter(l => /WARN|ERROR/.test(l)).slice(0, 2).join(' / ')} | ${lore}`);
    fs.writeFileSync(path, orig); await consoleOut('shop reload', 1500);
  } else check('config: (setup) shop file with stone found', false);

  const errors = logSince(n0).split('\n').filter(l => /(ERROR|SEVERE)\]/.test(l) && !NOISE.test(l) && !/config\.yml|broken|negative/i.test(l));
  check('no unexpected errors during the security pass', errors.length === 0, errors.slice(0, 6).join(' / '));
  for (const b of [thief, victim, buyer]) b.quit();
  save('security');
  await sleep(500);
  process.exit(0);
})().catch(e => { console.log('CRASH', e.stack); save('security'); process.exit(1); });
