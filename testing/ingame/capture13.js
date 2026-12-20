// Records the open menus of the Stage 6 plugins from a live server (what a client is sent: title, items, names, lore)
// in the dump format that previews/capture/mcrender.py draws. Run it on a fresh server, with the server still up.
// node capture12.js <out dir>
const { make, sleep, consoleCmd } = require('./lib');
const nbt = require('prismarine-nbt');
const fs = require('fs');
const out = process.argv[2] || '/tmp/dumps12';
fs.mkdirSync(out, { recursive: true });

function json(x) {
  if (x == null) return { text: '' };
  if (typeof x === 'string') { try { return JSON.parse(x); } catch { return { text: x }; } }
  if (x.type && x.value !== undefined) return fix(nbt.simplify(x));
  return fix(x);
}
function fix(x) { return typeof x === 'string' ? { text: x } : x; }
function comp(it, type) { const c = it.components?.find?.(c => c.type === type); return c ? c.data : undefined; }

function dump(bot, plugin, id, label, how, menuClass) {
  const w = bot.currentWindow;
  const slots = [];
  for (let i = 0; i < w.inventoryStart; i++) {
    const it = w.slots[i]; if (!it) continue;
    const nm = comp(it, 'custom_name') ?? comp(it, 'item_name');
    const lore = comp(it, 'lore');
    const hide = !lore && (!nm || /^\s*$/.test(JSON.stringify(json(nm)).replace(/[{}":,a-z]/gi, '')));
    slots.push({
      slot: i, material: it.name, amount: it.count, name: json(nm), lore: (lore || []).map(json),
      glint: !!comp(it, 'enchantment_glint_override'), hideTooltip: !lore && /glass_pane/.test(it.name),
    });
  }
  const d = { plugin, id, label, how, menuClass, rows: w.inventoryStart / 9, title: json(w.title), slots };
  fs.writeFileSync(`${out}/${plugin}__${id}.json`, JSON.stringify(d, null, 1));
  console.log('saved', plugin, id, slots.length, 'slots');
}

(async () => {
  const names = ['Mage', 'Smithy', 'Cass', 'Ench'];
  const bots = names.map(n => make(n));
  await Promise.all(bots.map(b => b.ready)); await sleep(5000);
  const [mage, smithy, cass, ench] = bots;
  for (const n of names) { consoleCmd('gamemode survival ' + n); consoleCmd('clear ' + n); }
  consoleCmd('eco set Mage 1000'); consoleCmd('eco set Smithy 5000'); consoleCmd('eco set Cass 500'); await sleep(1500);
  async function shot(bot, cmd, plugin, id, label, menuClass, steps = []) {
    await bot.openWin(cmd);
    for (const re of steps) await bot.clickName(re, 0, 900);
    dump(bot, plugin, id, label, '/' + cmd + (steps.length ? ' > ' + steps.map(String).join(' > ') : ''), menuClass);
    await bot.closeWin(); await sleep(400);
  }
  // magic
  for (const s of ['firebolt', 'mend', 'wolf_pack', 'swiftness']) { consoleCmd(`magic give Mage book ${s}`); await sleep(400); }
  await sleep(1200);
  for (let i = 0; i < 4; i++) { mage.setQuickBarSlot(i); await sleep(300); mage.activateItem(); await sleep(900); }
  consoleCmd('give Mage snowball 20'); consoleCmd('give Mage book 5'); await sleep(1000);
  await shot(mage, 'magic', 'magic', 'book', 'Spell book', 'SpellBookMenu');
  await shot(mage, 'magic craft', 'magic', 'craft', 'Spellbook station', 'CraftMenu');
  // forge
  consoleCmd('give Smithy diamond_sword'); consoleCmd('give Smithy iron_ingot 40'); await sleep(1200);
  smithy.setQuickBarSlot(0); await sleep(400);
  await shot(smithy, 'forge', 'forge', 'forge', 'Forge menu, sword in hand', 'ForgeMenu');
  smithy.chat('/forge upgrade'); await sleep(1500);
  await shot(smithy, 'forge', 'forge', 'forge-upgraded', 'Forge menu after an upgrade', 'ForgeMenu');
  // classes
  await shot(cass, 'class list', 'classes', 'picker', 'Choose a class', 'PickerMenu');
  consoleCmd('class set Cass warrior'); await sleep(800); consoleCmd('class xp Cass 3000'); await sleep(1200);
  await shot(cass, 'class', 'classes', 'class', 'Class menu', 'ClassMenu');
  await shot(cass, 'class abilities', 'classes', 'abilities', 'Abilities', 'AbilityListMenu');
  consoleCmd('op Cass'); await sleep(500);
  await shot(cass, 'class stats', 'classes', 'balance', 'Class balance (admin)', 'BalanceMenu');
  consoleCmd('deop Cass');
  // enchants
  await shot(ench, 'enchants', 'enchants', 'browse', 'Enchantment browser', 'BrowseMenu');
  process.exit(0);
})().catch(e => { console.log('FATAL', e.stack); process.exit(1); });
