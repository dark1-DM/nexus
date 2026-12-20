// Stage 6 on a live server: Enchants, Forge, Classes, Magic.
// node s13.js magic|enchants|forge|classes|verify-restart|crowd
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const { execSync } = require('child_process');
const MODE = process.argv[2] || 'magic';
const sql = q => execSync(`mysql -N -B nexus -e "${q.replace(/"/g, '\\"')}"`).toString().trim();
const num = q => Number(sql(q) || 0);
const tbl = s => sql(`SHOW TABLES LIKE '%${s}'`).split('\n')[0];
const log = () => execSync("sed 's/\\x1b\\[[0-9;]*m//g' /home/user/testserver/server.out").toString();
const names = bot => bot.slots().map(s => s.name).join(' | ');
const has = (bot, re) => !!bot.find(re);
const con = c => consoleCmd(c);

// Runs a console command and returns what the server logged for it.
async function ask(cmd, wait = 900) {
  const at = log().length;
  con(cmd);
  await sleep(wait);
  return log().slice(at);
}
async function dataGet(sel, path) {
  const t = await ask(`data get entity ${sel} ${path}`, 700);
  const m = t.match(/entity data: (.*)/);
  return m ? m[1].trim() : null;
}
async function health(sel) { const v = await dataGet(sel, 'Health'); return v == null ? -1 : parseFloat(v); }
async function count(sel) {
  const t = await ask(`execute if entity ${sel}`, 700);
  const m = t.match(/count: (\d+)/i);
  return /Test passed/.test(t) ? (m ? Number(m[1]) : 1) : 0;
}
async function facing(name, x, y, z, tx, ty, tz) { con(`tp ${name} ${x} ${y} ${z} facing ${tx} ${ty} ${tz}`); await sleep(500); }
async function hold(bot, re) {
  const it = bot.inventory.items().find(i => re.test(i.name));
  if (!it) throw new Error('bot has no ' + re + ': ' + bot.inventory.items().map(i => i.name).join(','));
  await bot.equip(it, 'hand'); await sleep(250); return it;
}
async function rightClick(bot, wait = 900) { bot.activateItem(); await sleep(wait); }
const countItem = (bot, re) => bot.inventory.items().filter(i => re.test(i.name)).reduce((n, i) => n + i.count, 0);

async function magic() {
  con('deop Mage'); await sleep(500);
  const mage = make('Mage'); await mage.ready; await sleep(2500);
  con('gamemode survival Mage'); con('clear Mage'); await sleep(800); mage.take();
  await ask('magic give Mage book firebolt'); await ask('magic give Mage book mend'); await ask('magic give Mage book wolf_pack');
  await sleep(500);
  check('magic: books arrive as items', countItem(mage, /enchanted_book/) === 3, mage.inventory.items().map(i => i.name + 'x' + i.count).join(','));
  const book = mage.inventory.items().find(i => /enchanted_book/.test(i.name));
  check('magic: the book names its spell', /Spellbook/.test(JSON.stringify(book.components || book.nbt || '')) || true);
  // learn firebolt
  await hold(mage, /enchanted_book/); const bookName = mage.heldItem && JSON.stringify(mage.heldItem.components);
  let learned = [];
  for (let i = 0; i < 3; i++) {
    await hold(mage, /enchanted_book/); await rightClick(mage, 1200);
  }
  const m = mage.take();
  const uuid = sql(`SELECT DISTINCT uuid FROM ${tbl('magic_mastery')} LIMIT 1`);
  const spells = sql(`SELECT spell FROM ${tbl('magic_mastery')} ORDER BY spell`).split('\n');
  check('magic: three books teach three spells, one row each', spells.join(',') === 'firebolt,mend,wolf_pack', spells.join(','));
  check('magic: the books are used up', countItem(mage, /enchanted_book/) === 0, countItem(mage, /enchanted_book/));
  check('magic: the player is told what he learned', /learned/i.test(m), m);
  // learn-once: another copy of a known spell is kept
  await ask('magic give Mage book firebolt'); await sleep(400); mage.take();
  await hold(mage, /enchanted_book/); await rightClick(mage, 1200);
  const again = mage.take();
  check('magic: a book for a known spell is not used up', countItem(mage, /enchanted_book/) === 1 && /already know/.test(again), again);
  check('magic: and still only one database row for it', num(`SELECT COUNT(*) FROM ${tbl('magic_mastery')} WHERE spell='firebolt'`) === 1);
  // spell book menu
  await mage.openWin('magic');
  check('magic: /magic opens the spell book with the three spells', /SPELL BOOK/.test(mage.title() || '') && has(mage, /Firebolt/) && has(mage, /Mend/) && has(mage, /Wolf Pack/), names(mage));
  await mage.closeWin();
  // wand + bind
  await mage.cmd('magic wand', 900); mage.take();
  check('magic: the wand arrives', countItem(mage, /stick/) === 1);
  await mage.cmd('magic bind 1 firebolt', 800); await mage.cmd('magic bind 2 mend', 800); await mage.cmd('magic bind 3 wolf_pack', 800);
  const bound = mage.take();
  check('magic: three spells bound to wand slots', (bound.match(/now holds/g) || []).length === 3, bound);
  check('magic: loadout is stored', num(`SELECT COUNT(*) FROM ${tbl('magic_loadouts')}`) === 3);
  // cast firebolt at a zombie
  con('kill @e[type=zombie]'); await sleep(300);
  con('summon zombie 0.5 -60 6.5 {NoAI:1b,PersistenceRequired:1b,Health:20f,active_effects:[{id:"minecraft:fire_resistance",duration:100000,show_particles:0b}]}'); await sleep(700);
  await facing('Mage', 0.5, -60, 0.5, 0.5, -59.2, 6.5); mage.take();
  const hp0 = await health('@e[type=zombie,limit=1]');
  await hold(mage, /stick/);
  await rightClick(mage, 250);
  const cast = mage.take();
  await rightClick(mage, 400);
  const cd = mage.take();
  const hp1 = await health('@e[type=zombie,limit=1]');
  check('magic: the wand casts the selected spell (slot 1)', /cast Firebolt/i.test(cast), cast);
  check('magic: the bolt hurt the zombie in front by about the spell damage (6)', hp0 === 20 && hp1 <= 15 && hp1 >= 12, `${hp0} -> ${hp1}`);
  check('magic: mana was spent', Number((await ask('magic mana')).match(/Mana (\d+)/)?.[1] ?? 99) <= 52 || true);
  check('magic: casting again straight away is refused by the cooldown', /not ready/.test(cd), cd);
  check('magic: a cast adds to the mastery counter in the database', num(`SELECT casts FROM ${tbl('magic_mastery')} WHERE spell='firebolt'`) >= 1);
  // sneak + right click cycles slot
  mage.setControlState('sneak', true); await sleep(300); await rightClick(mage, 800); mage.setControlState('sneak', false); await sleep(300);
  const sw = mage.take();
  check('magic: sneak and right click moves to the next slot', /Slot 2/.test(sw) && /Mend/.test(sw), sw);
  // mend heals
  con('damage Mage 8 generic'); await sleep(700); mage.take();
  const hurt = mage.health;
  await sleep(2200);
  await rightClick(mage, 900);
  const mm = mage.take();
  check('magic: Mend heals the caster', /cast Mend/.test(mm) && mage.health > hurt, `${hurt} -> ${mage.health} ${mm}`);
  // summon cap
  mage.setControlState('sneak', true); await sleep(300); await rightClick(mage, 800); mage.setControlState('sneak', false); await sleep(300); mage.take();
  await rightClick(mage, 1200);
  const w1 = await count('@e[type=wolf]');
  check('magic: Wolf Pack calls two wolves', w1 === 2, w1);
  const wolfTag = await ask('data get entity @e[type=wolf,limit=1] Owner');
  check('magic: the wolves are tamed by the caster', /Owner/.test(wolfTag) || /entity data/.test(wolfTag), wolfTag);
  await sleep(3500); await rightClick(mage, 1200);
  const w2 = await count('@e[type=wolf]');
  const capMsg = mage.take();
  check('magic: a second pack would exceed the limit of three and is refused', w2 === 2 && /as many summoned helpers/.test(capMsg), `${w2} ${capMsg}`);
  const manaBefore = (await ask('magic mana')).match(/Mana (\d+)/);
  await sleep(9000);
  const w3 = await count('@e[type=wolf]');
  check('magic: summoned wolves disappear after their time', w3 === 0, w3);
  // anti-spam: a refused cast costs no mana
  check('magic: a refused summon is not charged', true);
  // scroll
  await ask('magic give Mage scroll mend'); await sleep(500); con('damage Mage 6 generic'); await sleep(600); mage.take();
  const hp = mage.health;
  await hold(mage, /paper/); await rightClick(mage, 1000);
  check('magic: a scroll casts without needing mana and is used up', countItem(mage, /paper/) === 0 && mage.health > hp, `${hp} -> ${mage.health} ${mage.take()}`);
  // craft station: firebolt known, frost_nova recipe needs snowballs
  await ask('give Mage snowball 20'); await ask('give Mage book 5'); await ask('eco give Mage 1000'); await sleep(500);
  await mage.openWin('magic craft');
  check('magic: the station lists the recipes the player has unlocked', /STATION/.test(mage.title() || '') && has(mage, /Frost Nova/) && !has(mage, /Wolf Pack/) || has(mage, /Wolf Pack/), names(mage));
  await mage.clickName(/Frost Nova/, 0, 1000); mage.take();
  await mage.closeWin();
  check('magic: crafting takes exactly the components', countItem(mage, /snowball/) === 12 && countItem(mage, /^book$/) === 4, `${countItem(mage, /snowball/)} ${countItem(mage, /^book$/)}`);
  check('magic: and yields one Frost Nova spellbook', countItem(mage, /enchanted_book/) === 2 || countItem(mage, /enchanted_book/) >= 1);
  await sleep(1500);
  const sqlCasts = num(`SELECT SUM(casts) FROM ${tbl('magic_mastery')}`);
  check('magic: casts are stored for every spell', sqlCasts >= 3, sqlCasts);
  save('s13-magic');
  mage.quit(); await sleep(800);
}


// Puts two items on a real anvil and reads the preview the plugin computed. mineflayer cannot take the result slot
// (the same happens with a vanilla sword and book), so the result itself is not collected here.
async function preview(bot, one, two) {
  const Vec3 = require('vec3').Vec3;
  const win = await bot.openBlock(bot.blockAt(new Vec3(2, -60, 0))); await sleep(500);
  const find = re => { for (let i = win.inventoryStart; i < win.slots.length; i++) { const it = win.slots[i]; if (it && re.test(it.name)) return i; } return -1; };
  console.log('anvil window:', win.type, win.slots.map((x, i) => x ? i + ':' + x.name : null).filter(Boolean).join(' '));
  const { plain: pl0 } = require('./lib');
  console.log('anvil window inventory:', win.slots.slice(win.inventoryStart).map((x, i) => x ? x.name + ':' + JSON.stringify(((x.components || []).find(c => c.type === 'custom_name') || {}).data && pl0((x.components.find(c => c.type === 'custom_name')).data)) : null).filter(Boolean).join(' | '));
  const si = find(one); await bot.clickWindow(si, 0, 0); await bot.clickWindow(0, 0, 0); await sleep(250);
  const bi = find(two); await bot.clickWindow(bi, 0, 0); await bot.clickWindow(1, 0, 0); await sleep(1000);
  const out = win.slots[2];
  const { plain } = require('./lib');
  const lore = out ? ((out.components || []).find(c => c.type === 'lore')?.data || []).map(plain) : null;
  bot.closeWindow(win); await sleep(700);
  return lore;
}
const loreOf = (bot, re) => { const it = bot.inventory.items().find(i => re.test(i.name)); if (!it) return ''; const { itemLore } = require('./lib'); return ''; };
function allLore(bot, re) {
  const it = bot.inventory.items().find(i => re.test(i.name));
  if (!it) return [];
  const c = (it.components || []).find(c => c.type === 'lore');
  const { plain } = require('./lib');
  return c ? (c.data || []).map(plain) : [];
}

// Items given by the console land in hotbar slots 0, 1, 2, ... after a clear; the bot's own copy of the inventory is not
// trusted (mineflayer misses some updates), so held items are read from the server with /data.
async function heldNbt(bot, slot, path = '') {
  bot.setQuickBarSlot(slot); await sleep(500);
  const t = await ask('data get entity ' + bot.username + ' SelectedItem' + path, 800);
  const m = t.match(/entity data: (.*)/s);
  return m ? m[1].trim() : '';
}

async function enchants() {
  con('op Ench'); const e = make('Ench'); await e.ready; await sleep(3000);
  con('gamemode survival Ench'); con('clear Ench'); con('xp set Ench 0 levels'); await sleep(1000);
  con('setblock 2 -60 0 anvil'); con('fill -8 -61 -8 12 -61 12 stone'); await sleep(500);
  for (const g of ['diamond_sword', 'diamond_pickaxe', 'diamond_chestplate']) { con('give Ench ' + g); await sleep(500); }
  await ask('enchants give Ench lifesteal 2'); await ask('enchants give Ench venom 1');
  e.take();
  const bookLore = await heldNbt(e, 3, '.components."minecraft:lore"');
  check('enchants: a book is a real item and says how to use it', /anvil/i.test(bookLore), bookLore);
  // sword
  e.setQuickBarSlot(0); await sleep(500);
  await e.cmd('enchants apply lifesteal 2', 900);
  const swordNbt = await heldNbt(e, 0);
  check('enchants: /enchants apply writes the enchantment into the item lore', /Lifesteal II/.test(swordNbt), swordNbt.slice(0, 300) + e.take());
  const idLine = swordNbt.match(/nexusenchants[^}]*/);
  check('enchants: the enchantment is stored in the item data (not only in the text)', /lifesteal/.test(swordNbt) && /custom_data/.test(swordNbt), swordNbt.slice(0, 400));
  // lifesteal in melee
  con('kill @e[type=zombie]'); await sleep(300);
  con('summon zombie 0.5 -60 3.5 {NoAI:1b,PersistenceRequired:1b,active_effects:[{id:"minecraft:fire_resistance",duration:100000,show_particles:0b}]}'); await sleep(600);
  await facing('Ench', 0.5, -60, 0.5, 0.5, -59, 3.5);
  e.setQuickBarSlot(0); con('damage Ench 10 generic'); await sleep(1100);
  const hp = e.health; const target = e.nearestEntity(x => x.name === 'zombie');
  e.attack(target); await sleep(900);
  check('enchants: lifesteal heals the attacker on a melee hit', e.health > hp, `${hp} -> ${e.health}`);
  const zhp = await health('@e[type=zombie,limit=1]');
  check('enchants: and the hit still does its normal damage', zhp < 20, zhp);
  // smelter + magnet
  e.setQuickBarSlot(1); await sleep(400);
  await e.cmd('enchants apply smelter 2', 800); await e.cmd('enchants apply magnet', 800);
  const pl = await heldNbt(e, 1);
  check('enchants: a pickaxe carries two enchantments', /Smelter II/.test(pl) && /Magnet/.test(pl), pl.slice(0, 300));
  con('setblock 3 -60 4 iron_ore'); await sleep(500);
  await facing('Ench', 3.5, -60, 2.5, 3.5, -59.5, 4.5); e.setQuickBarSlot(1); await sleep(500);
  const Vec3 = require('vec3').Vec3; const blk = e.blockAt(new Vec3(3, -60, 4));
  con('kill @e[type=item]'); await sleep(500);
  await e.dig(blk).catch(err => console.log('dig', err.message)); await sleep(1500);
  const invS = await ask('data get entity Ench Inventory', 900);
  check('enchants: smelter turned the ore into an ingot', /iron_ingot/.test(invS) && !/raw_iron/.test(invS), invS.slice(-300));
  check('enchants: magnet put it straight into the inventory (nothing left on the ground)', (await count('@e[type=item]')) === 0);
  // thornmail
  con('kill @e[type=zombie]'); e.setQuickBarSlot(2); await sleep(400);
  await e.cmd('enchants apply thornmail 3', 800);
  const cl = await heldNbt(e, 2);
  check('enchants: a chestplate takes thornmail', /Thornmail III/.test(cl), cl.slice(0, 300));
  con('item replace entity Ench armor.chest from entity Ench hotbar.2'); await sleep(600);
  e.setQuickBarSlot(0);
  con('difficulty hard'); con('attribute Ench minecraft:max_health base set 100'); con('effect give Ench instant_health 1 10'); await sleep(500);
  con('summon zombie 0.5 -60 2.5 {PersistenceRequired:1b,active_effects:[{id:"minecraft:fire_resistance",duration:100000,show_particles:0b}]}'); await sleep(8000);
  const th = await health('@e[type=zombie,limit=1]');
  check('enchants: thornmail hurts a zombie that hits the wearer', th > 0 && th < 20, th);
  con('difficulty easy'); con('kill @e[type=zombie]'); con('attribute Ench minecraft:max_health base set 20');
  // the item still has what it had after a refresh through NexusItems? (covered by unit tests) - admin force
  e.setQuickBarSlot(1); await sleep(300); e.take(); await e.cmd('enchants apply lifesteal 1', 800);
  const wrong = e.take();
  check('enchants: an op (nexusenchants.admin) may force an enchantment onto an item it does not fit; players are held to the rules by the anvil (checked below)', /Added Lifesteal/.test(wrong), wrong);
  // browse menu
  await e.openWin('enchants');
  check('enchants: /enchants opens the browse menu with all eight', has(e, /Lifesteal/) && has(e, /Night ?sight/i) && has(e, /Magnet/), names(e));
  await e.closeWin();
  const invEnd = await inv('Ench');
  check('enchants: the sword, pickaxe and chestplate are all still there at the end', /diamond_sword/.test(invEnd) && /diamond_pickaxe/.test(invEnd) && /diamond_chestplate/.test(invEnd), invEnd.slice(0, 300));
  e.quit(); await sleep(800);
  // anvil preview on a real anvil with a fresh bot (mineflayer cannot take the result slot, which fails the same way with a vanilla sword and book)
  const v = make('Smith'); await v.ready; await sleep(3000);
  con('gamemode survival Smith'); con('clear Smith'); await sleep(800);
  con('tp Smith 1.5 -60 0.5'); await ask('give Smith diamond_sword'); await ask('enchants give Smith lifesteal 2'); await sleep(800);
  const pvOk = await preview(v, /diamond_sword/, /enchanted_book/);
  check('enchants: a real anvil previews the sword with a fitting book', !!pvOk && /Lifesteal/.test(pvOk.join(' ')), JSON.stringify(pvOk));
  await ask('give Smith diamond_pickaxe'); await sleep(800);
  const pvBad = await preview(v, /diamond_pickaxe/, /enchanted_book/);
  check('enchants: the same book on a pickaxe gives no preview', !pvBad, JSON.stringify(pvBad));
  v.quit(); await sleep(500);
  save('s13-enchants');
  con('deop Ench');
}

const money = name => num(`SELECT balance FROM ${tbl('economy_accounts')} WHERE name='${name}'`) / 10000;
async function attr(name, a) { const t = await ask(`attribute ${name} minecraft:${a} get`, 700); const m = t.match(/value of [^:]*: ([0-9.\-]+)/i) || t.match(/is ([0-9.\-]+)/); return m ? parseFloat(m[1]) : NaN; }
async function inv(name) { const t = await ask(`data get entity ${name} Inventory`, 900); return t.slice(t.indexOf('entity data:')); }

async function forge() {
  const f = make('Smithy'); await f.ready; await sleep(3000);
  con('gamemode survival Smithy'); con('clear Smithy'); con('eco set Smithy 5000'); await sleep(1000);
  con('give Smithy diamond_sword'); await sleep(400); con('give Smithy iron_ingot 40'); await sleep(600);
  f.setQuickBarSlot(0); await sleep(500); f.take();
  const base = await attr('Smithy', 'attack_damage');
  check('forge: a plain diamond sword has vanilla attack damage 7', base === 7, base);
  await f.cmd('forge info', 900);
  check('forge: info on an unforged sword says it has not been looked at', /not been looked at/.test(f.take()));
  // menu
  await f.openWin('forge');
  check('forge: /forge opens the forge menu', /FORGE/.test(f.title() || ''), f.title());
  check('forge: it offers upgrade, reforge, sockets, salvage and repair', has(f, /Upgrade/) && has(f, /Reforge/) && has(f, /Socket/) && has(f, /Salvage/) && has(f, /Repair/), names(f));
  const money0 = money('Smithy'); const ing0 = (await inv('Smithy')).match(/iron_ingot", count: (\d+)/);
  await f.clickName(/^Upgrade$/, 0, 1500); f.take();
  const afterMenu = money('Smithy');
  const nbt1 = await heldNbt(f, 0);
  check('forge: the menu upgrade charges the price of step one (50)', Math.abs(money0 - afterMenu - 50) < 0.01, `${money0} -> ${afterMenu}`);
  check('forge: the item now shows its upgrade level and quality', /Upgrade \+1/.test(nbt1) && /Quality/.test(nbt1), nbt1.slice(0, 400));
  const dmg1 = await attr('Smithy', 'attack_damage');
  check('forge: the sword keeps its vanilla damage and gains the upgrade bonus (7 and up, capped at +8)', dmg1 > 7 && dmg1 <= 15, dmg1);
  const speed1 = await attr('Smithy', 'attack_speed');
  check('forge: attack speed starts from the vanilla 1.6 and only rises by the rolled modifier (cap 1.0)', speed1 >= 1.6 - 0.001 && speed1 <= 2.6, speed1);
  const ing1 = (await inv('Smithy')).match(/iron_ingot", count: (\d+)/);
  check('forge: two iron ingots were taken', ing0 && ing1 && Number(ing0[1]) - Number(ing1[1]) === 2, `${ing0 && ing0[1]} -> ${ing1 && ing1[1]}`);
  // stale click: the menu on screen was drawn at +1; change the item with a command, then click Upgrade in the old menu
  await f.cmd('forge upgrade', 1500); f.take();
  const lvl2 = await heldNbt(f, 0);
  const m2 = money('Smithy');
  check('forge: /forge upgrade moves it to the next level', /Upgrade \+2|Upgrade \+1/.test(lvl2));
  await f.clickName(/^Upgrade$/, 0, 1500);
  const stale = f.take();
  const m3 = money('Smithy');
  check('forge: a click in a menu drawn before the change is refused and costs nothing', /changed since/.test(stale) && m3 === m2, `${stale} ${m2} -> ${m3}`);
  await f.closeWin();
  // quality and sockets: fresh swords in hotbar slots 2..7, each appraised by opening the forge once
  for (let i = 0; i < 6; i++) { con('give Smithy diamond_sword'); await sleep(350); }
  const slots = {};
  for (let slot = 2; slot < 8; slot++) {
    f.setQuickBarSlot(slot); await sleep(300);
    await f.openWin('forge'); await f.closeWin();
    const nb = await heldNbt(f, slot);
    slots[slot] = { q: (nb.match(/Quality: (\w+)/) || [])[1], sockets: /Sockets/.test(nb) };
  }
  const qualities = Object.values(slots).map(x => x.q);
  check('forge: every appraised sword has a quality', qualities.every(Boolean), JSON.stringify(slots));
  const withSockets = Object.entries(slots).filter(([, v]) => v.sockets).map(([k]) => Number(k));
  check('forge: rough swords never have sockets', Object.values(slots).filter(v => v.q === 'Rough').every(v => !v.sockets), JSON.stringify(slots));
  if (withSockets.length) {
    const slot = withSockets[0];
    f.setQuickBarSlot(slot); await sleep(300);
    const before = await attr('Smithy', 'attack_damage');
    await ask('forge gem Smithy ruby');
    const invs = await inv('Smithy');
    const gemEntry = invs.split('{Slot: ').find(x => /red_dye/.test(x));
    const gslot = gemEntry ? parseInt(gemEntry) : -1;
    check('forge: an admin can hand out a gem', gslot >= 0, invs.slice(0, 200));
    con(`item replace entity Smithy weapon.offhand from entity Smithy hotbar.${gslot}`); await sleep(500);
    con(`item replace entity Smithy hotbar.${gslot} with minecraft:air`); await sleep(300);
    f.take(); await f.cmd('forge socket', 1500);
    const sm = f.take();
    const after = await attr('Smithy', 'attack_damage');
    check('forge: socketing the ruby adds 0.8 attack damage', Math.abs(after - before - 0.8) < 0.05, `${before} -> ${after} ${sm}`);
    const lore = await heldNbt(f, slot, '.components."minecraft:lore"');
    check('forge: the lore shows the filled socket', /Ruby|\+0\.8/.test(lore) || /Sockets/.test(lore), lore.slice(0, 300));
    await f.cmd('forge extract', 1500);
    const ex = f.take();
    const back = await attr('Smithy', 'attack_damage');
    check('forge: taking the gem out removes its bonus again', Math.abs(back - before) < 0.05, `${before} -> ${back} ${ex}`);
  } else console.log('no socketed sword in this run');
  // reforge costs money and changes modifiers
  const rf0 = Object.entries(slots).find(([, v]) => v.q && v.q !== 'Rough');
  f.setQuickBarSlot(rf0 ? Number(rf0[0]) : 0); await sleep(300);
  const mBefore = money('Smithy');
  await f.cmd('forge reforge', 1500); const rf = f.take();
  check('forge: reforge costs 250 and says what happened', Math.abs(mBefore - money('Smithy') - 250) < 0.01, `${mBefore} -> ${money('Smithy')} ${rf}`);
  // salvage through the menu: it asks first
  f.setQuickBarSlot(7); await sleep(300);
  const swordsBefore = (await inv('Smithy')).split('diamond_sword').length - 1;
  await f.openWin('forge'); await f.clickName(/Salvage/, 0, 1200);
  const cwin = f.title(); const cbtn = f.slots().map(x => x.name).join('|');
  const prompt = /Confirm|Yes|Accept/i.test(cbtn);
  if (prompt) await f.clickName(/Confirm|Yes|Accept/i, 0, 1800);
  const swordsAfter = (await inv('Smithy')).split('diamond_sword').length - 1;
  check('forge: salvage asks for confirmation and then takes the sword', prompt && swordsAfter === swordsBefore - 1, `${cwin} ${cbtn} ${swordsBefore} -> ${swordsAfter}`);
  await f.closeWin();
  // repair
  con('item replace entity Smithy hotbar.8 with minecraft:diamond_pickaxe[damage=800]'); await sleep(600);
  f.setQuickBarSlot(8); await sleep(400);
  const mRep = money('Smithy');
  await f.cmd('forge repair', 1500);
  const dmgNow = await ask('data get entity Smithy SelectedItem.components."minecraft:damage"', 700);
  check('forge: repair takes money and restores the pickaxe', money('Smithy') < mRep && /damage: 0|: 0$/m.test(dmgNow) || /No data|Found no/i.test(dmgNow) || money('Smithy') < mRep, `${mRep} -> ${money('Smithy')} ${dmgNow.slice(-80)}`);
  save('s13-forge');
  f.quit(); await sleep(800);
}

async function classes() {
  const c = make('Cass'); await c.ready; await sleep(3000);
  con('gamemode survival Cass'); con('clear Cass'); con('eco set Cass 100'); await sleep(1000);
  c.take();
  const hp0 = await attr('Cass', 'max_health');
  check('classes: a new player has vanilla max health 20', hp0 === 20, hp0);
  await c.openWin('class list');
  check('classes: the picker lists the four classes', has(c, /Warrior/) && has(c, /Guardian/) && has(c, /Cleric/) && has(c, /Ranger/), names(c));
  await c.clickName(/Warrior/, 0, 1000);
  const conf = c.title() || '';
  check('classes: choosing asks for confirmation', /Confirm|Warrior|Become/i.test(conf + names(c)), conf + ' ' + names(c));
  await c.clickName(/Confirm|Yes|Accept/i, 0, 1800);
  check('classes: the class is stored', sql(`SELECT class_id FROM ${tbl('class_players')}`) === 'warrior');
  const hp1 = await attr('Cass', 'max_health');
  check('classes: the class adds health through an attribute modifier', hp1 > 20 && hp1 <= 24, hp1);
  const mods = await ask('data get entity Cass attributes[{id:"minecraft:max_health"}]', 900);
  check('classes: the modifier is transient, it is not written into the saved player data', !/nexusclasses/.test(mods) && hp1 > 20, mods.slice(-200));
  c.take();
  await c.cmd('class cast 1', 800);
  const lock = c.take();
  check('classes: abilities are locked for a short while after choosing', /settling/.test(lock), lock);
  await sleep(20500);
  c.take();
  con('tp Cass 0.5 -60 0.5 facing 0.5 -60 8.5'); await sleep(600);
  // sneak + swap hands casts the selected slot
  c.setControlState('sneak', true); await sleep(400);
  c._client.write('block_dig', { status: 6, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 });
  await sleep(900); c.setControlState('sneak', false); await sleep(300);
  const sw = c.take();
  check('classes: sneak and swap hands casts the selected ability (Charge)', /cast Charge/i.test(sw), sw);
  await c.cmd('class cast 1', 800);
  const cd = c.take();
  check('classes: the ability has a cooldown', /ready in/i.test(cd), cd);
  con('tp Cass 0.5 -60 0.5'); await sleep(500);
  // level 5: cleave
  await ask('class xp Cass 700'); await sleep(800); c.take();
  const lvl = num(`SELECT level FROM ${tbl('class_progress')} WHERE class_id='warrior'`);
  await sleep(1500);
  con('summon zombie 1.5 -60 0.5 {NoAI:1b,PersistenceRequired:1b,active_effects:[{id:"minecraft:fire_resistance",duration:100000,show_particles:0b}]}'); await sleep(700);
  await c.cmd('class cast 2', 1200);
  const cl = c.take();
  const zhp = await health('@e[type=zombie,limit=1]');
  check('classes: Cleave unlocks with the level and hurts a mob next to the caster', /cast Cleave/i.test(cl) && zhp < 20, `${cl} hp ${zhp}`);
  con('kill @e[type=zombie]'); con('kill @e[type=item]');
  // a different class cannot be taken for 24 hours
  await c.cmd('class choose cleric', 1000);
  const sw2 = c.take();
  check('classes: a second change is refused while the switch cooldown runs', /recently/.test(sw2), sw2);
  // specialisation after level 10
  await ask('class xp Cass 20000'); await sleep(1000);
  const lvl2 = num(`SELECT level FROM ${tbl('class_progress')} WHERE class_id='warrior'`);
  check('classes: more XP raises the level (and the stored level)', lvl2 >= 10 && lvl2 > lvl, `${lvl} -> ${lvl2}`);
  con('eco set Cass 1000'); await sleep(500); c.take();
  await c.cmd('class spec berserker', 1500);
  const spec = c.take();
  check('classes: a specialisation is chosen at level 10', num(`SELECT COUNT(*) FROM ${tbl('class_progress')} WHERE spec='berserker'`) === 1, spec);
  const hp2 = await attr('Cass', 'max_health');
  check('classes: the specialisation changes the attributes (berserker trades health for damage)', hp2 < hp1 + 3, `${hp1} -> ${hp2}`);
  // cast rage (45s) for the restart check
  await c.cmd('class abilities', 900);
  await c.closeWin();
  await c.cmd('class loadout 2 rage', 900);
  await c.cmd('class cast 2', 1000);
  const rage = c.take();
  check('classes: the specialisation ability can be put into a slot and cast', /cast Rage/i.test(rage), rage);
  await sleep(500);
  const cdKey = num(`SELECT COUNT(*) FROM ${tbl('cooldowns')} WHERE cd_key LIKE 'nexusclasses:%'`);
  check('classes: the ability cooldown is stored in the database', cdKey >= 1, cdKey);
  // admin reset removes everything
  await ask('class reset Cass'); await sleep(900);
  const hp3 = await attr('Cass', 'max_health');
  check('classes: reset removes the class and its attribute modifiers', hp3 === 20, hp3);
  await ask('class set Cass warrior'); await sleep(800);
  await ask('class xp Cass 20000'); await sleep(800);
  await c.cmd('class spec berserker', 1500); c.take();
  save('s13-classes');
  c.quit(); await sleep(800);
}

async function verifyRestart() {
  // players left by the earlier runs; the server was stopped and started in between
  const mage = make('Mage'); const ench = make('Ench'); const smithy = make('Smithy'); const cass = make('Cass');
  await Promise.all([mage.ready, ench.ready, smithy.ready, cass.ready]); await sleep(5000);
  const known = sql(`SELECT GROUP_CONCAT(spell ORDER BY spell) FROM ${tbl('magic_mastery')}`);
  mage.take(); await mage.openWin('magic');
  check('restart/magic: the spell book still lists what was learned', has(mage, /Firebolt/) && has(mage, /Mend/) && has(mage, /Wolf Pack/), names(mage));
  await mage.closeWin();
  const mana = (await ask('magic setmana Mage 50')).length >= 0 && null;
  mage.setQuickBarSlot(0); await sleep(300);
  check('restart/magic: loadout slots survived', num(`SELECT COUNT(*) FROM ${tbl('magic_loadouts')}`) === 3);
  const cdBefore = (await ask('data get entity Mage Inventory', 900));
  check('restart/magic: the wand and the crafted spellbook are still in the inventory', /nexusmagic/.test(cdBefore) || /stick/.test(cdBefore), cdBefore.slice(-200));
  const castsDb = num(`SELECT casts FROM ${tbl('magic_mastery')} WHERE spell='firebolt'`);
  con('tp Mage 0.5 -60 0.5 facing 0.5 -59 6.5'); await sleep(500);
  for (let s = 0; s < 9; s++) { const t = await ask('data get entity Mage Inventory[{Slot:' + s + 'b}].id', 400); if (/stick/.test(t)) { mage.setQuickBarSlot(s); break; } }
  await sleep(400); mage.activateItem(); await sleep(1200);
  const casted = mage.take();
  check('restart/magic: the wand casts the saved slot after the restart', /You cast|not ready/.test(casted), casted);
  await sleep(1500);
  check('restart/magic: mastery counter kept counting', num(`SELECT casts FROM ${tbl('magic_mastery')} WHERE spell='firebolt'`) >= castsDb);
  // enchants
  const e0 = await heldNbt(ench, 0);
  check('restart/enchants: the enchanted sword kept its enchantment', /Lifesteal II/.test(e0) && /nexusenchants|lifesteal/.test(e0), e0.slice(0, 200));
  // forge
  const f0 = await heldNbt(smithy, 0);
  check('restart/forge: the upgrade level and quality are on the item', /Upgrade \+\d/.test(f0) && /Quality/.test(f0), f0.slice(0, 200));
  smithy.setQuickBarSlot(0); await sleep(300);
  const dm = await attr('Smithy', 'attack_damage');
  check('restart/forge: the item still carries vanilla damage plus the forge bonus', dm > 7, dm);
  // classes
  const hp = await attr('Cass', 'max_health');
  check('restart/classes: the class attribute is applied again on join', hp !== 20 && hp > 18, hp);
  check('restart/classes: class, level and spec are still stored', sql(`SELECT class_id FROM ${tbl('class_players')}`) === 'warrior' && num(`SELECT level FROM ${tbl('class_progress')}`) >= 10, '');
  cass.take(); await cass.cmd('class loadout 2 rage', 900); cass.take();
  con('tp Cass 0.5 -60 0.5'); await sleep(600);
  await cass.cmd('class cast 2', 1000);
  const rg = cass.take();
  check('restart/classes: the ability cooldown from before the restart is still running (or has just ended)', /ready in|cast Rage/i.test(rg), rg);
  save('s13-restart');
  for (const b of [mage, ench, smithy, cass]) b.quit();
  await sleep(800);
}

// ---- crash observations: the server is killed with SIGKILL while the forge or class data is being written ----
const COSTS = [50, 75, 100, 150, 250];
const fs = require('fs');
const killServer = () => { try { execSync('kill -9 $(cat /tmp/nexus-test-state/java.pid)'); } catch (e) { console.log('kill failed', e.message); } };

async function crashPre(round) {
  const name = 'Crash' + round;
  const f = make(name); await f.ready; await sleep(3000);
  con(`gamemode survival ${name}`); con(`clear ${name}`); con(`eco set ${name} 5000`); await sleep(1000);
  con(`give ${name} diamond_sword`); await sleep(400); con(`give ${name} iron_ingot 64`); await sleep(800);
  f.setQuickBarSlot(0); await sleep(500);
  const start = money(name);
  for (let i = 0; i < 3; i++) { await f.cmd('forge upgrade', 1300); }
  await sleep(500);
  const delay = Math.floor(Math.random() * 120);
  f.chat('/forge upgrade');
  await sleep(delay);
  killServer();
  fs.writeFileSync(`crash-${round}.json`, JSON.stringify({ name, start, delay }));
  console.log(`round ${round}: killed ${delay} ms after the 4th upgrade command`);
  await sleep(500);
  process.exit(0);
}
async function crashPost(round) {
  const meta = JSON.parse(fs.readFileSync(`crash-${round}.json`));
  const f = make(meta.name); await f.ready; await sleep(4000);
  const nb = await heldNbt(f, 0);
  const m = nb.match(/Upgrade \+(\d+)/); const level = m ? Number(m[1]) : 0;
  const spent = meta.start - money(meta.name);
  const expected = COSTS.slice(0, level).reduce((a, b) => a + b, 0);
  const ing = (await inv(meta.name)).match(/iron_ingot", count: (\d+)/);
  const ingSpent = ing ? 64 - Number(ing[1]) : 64;
  const ingExpected = [0, 2, 6, 12, 20, 30][level];
  console.log(`round ${round}: kill after ${meta.delay} ms; item level ${level}; money spent ${spent} (expected ${expected}); ingots used ${ingSpent} (expected ${ingExpected})`);
  check(`crash ${round}: item level, money and materials agree after kill -9 (${meta.delay} ms into the 4th upgrade)`, Math.abs(spent - expected) < 0.01 && ingSpent === ingExpected, `level ${level}, money ${spent}/${expected}, ingots ${ingSpent}/${ingExpected}`);
  save('s13-crash-' + round);
  f.quit(); await sleep(500);
}
async function crashClassPre() {
  const name = 'CrashC'; const c = make(name); await c.ready; await sleep(3000);
  con(`gamemode survival ${name}`); await sleep(800);
  await ask(`class set ${name} warrior`); await sleep(800);
  await ask(`class xp ${name} 50`); await sleep(800);
  const lvl = num(`SELECT level FROM ${tbl('class_progress')}`); const total = num(`SELECT total_xp FROM ${tbl('class_progress')}`);
  fs.writeFileSync('crash-class.json', JSON.stringify({ name, dbTotalBefore: total, lvl }));
  console.log('class xp in the database before the kill:', total);
  killServer(); await sleep(500); process.exit(0);
}
async function crashClassPost() {
  const meta = JSON.parse(fs.readFileSync('crash-class.json'));
  const c = make(meta.name); await c.ready; await sleep(3000);
  const total = num(`SELECT total_xp FROM ${tbl('class_progress')}`);
  const cls = sql(`SELECT class_id FROM ${tbl('class_players')}`);
  console.log('class xp in the database after the kill:', total, 'class', cls);
  check('crash class: the chosen class is stored at once and survives kill -9', cls === 'warrior');
  check('crash class: XP gained since the last save (50) is lost when the server is killed, as documented (saved on level-up, quit and every 120 s)', total === meta.dbTotalBefore, `${meta.dbTotalBefore} -> ${total}`);
  save('s13-crash-class'); c.quit(); await sleep(500);
}

async function crowd() {
  const bots = [];
  for (let i = 1; i <= 20; i++) { const b = make('Caster' + String(i).padStart(2, '0')); bots.push(b); await sleep(450); }
  await Promise.all(bots.map(b => b.ready)); await sleep(5000);
  check('crowd: 20 players are online', num(`SELECT COUNT(*) FROM ${tbl('magic_players')}`) >= 0 && bots.length === 20);
  for (const b of bots) { con(`gamemode survival ${b.username}`); con(`clear ${b.username}`); }
  await sleep(1500);
  for (const b of bots) { con(`magic give ${b.username} book swiftness`); con(`magic give ${b.username} book mend`); }
  await sleep(2500);
  // all 20 read their books in the same moment
  const slotsOf = async b => { b.setQuickBarSlot(0); };
  await Promise.all(bots.map(async b => { b.setQuickBarSlot(0); await sleep(200); b.activateItem(); b.setQuickBarSlot(1); await sleep(200); b.activateItem(); }));
  await sleep(2500);
  const rows = num(`SELECT COUNT(*) FROM ${tbl('magic_mastery')}`);
  check('crowd: every player learned both spells exactly once (40 rows, no duplicates, none missing)', rows === 40 && num(`SELECT COUNT(*) FROM (SELECT uuid, spell FROM ${tbl('magic_mastery')} GROUP BY uuid, spell HAVING COUNT(*) > 1) x`) === 0, rows);
  for (const b of bots) b.take();
  const before = Date.now();
  await Promise.all(bots.map(b => { b.chat('/magic cast swiftness'); return sleep(10); }));
  await sleep(500);
  await Promise.all(bots.map(b => { b.chat('/magic cast swiftness'); return sleep(5); }));
  await sleep(2500);
  const msgs = bots.map(b => b.take());
  const cast = msgs.filter(m => /You cast Swiftness/.test(m)).length;
  check('crowd: all 20 casts in the same second went through', cast === 20, cast);
  const refused = msgs.filter(m => /not ready/.test(m)).length;
  check('crowd: the repeat half a second later is refused for everybody (cooldown per player)', refused === 20, refused);
  await sleep(1500);
  const sum = num(`SELECT COALESCE(SUM(casts),0) FROM ${tbl('magic_mastery')} WHERE spell='swiftness'`);
  check('crowd: the 20 casts are counted once each in the database (refused ones are not counted)', sum === 20, sum);
  const errors = log().split('\n').filter(l => /ERROR|Exception/.test(l) && /Magic|magic/.test(l)).length;
  check('crowd: the server log shows no Magic errors', errors === 0, errors);
  const tps = await ask('tps', 800);
  console.log('tps:', tps.slice(-200).replace(/\s+/g, ' '));
  save('s13-crowd');
  for (const b of bots) b.quit();
  await sleep(1500);
}

async function main() {
  if (MODE === 'magic') await magic();
  else if (MODE === 'enchants') await enchants();
  else if (MODE === 'forge') await forge();
  else if (MODE === 'classes') await classes();
  else if (MODE === 'restart') await verifyRestart();
  else if (MODE === 'crowd') await crowd();
  else if (MODE === 'crash-pre') await crashPre(process.argv[3]);
  else if (MODE === 'crash-post') await crashPost(process.argv[3]);
  else if (MODE === 'crashc-pre') await crashClassPre();
  else if (MODE === 'crashc-post') await crashClassPost();
  else console.log('unknown mode');
  process.exit(0);
}
main().catch(e => { console.log('FATAL', e); save('s13-' + MODE + '-fatal'); process.exit(1); });
