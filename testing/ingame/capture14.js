// Records the open menus of the Stage 7 plugins from a live server (what a client is sent: title, items, names, lore)
// in the dump format that previews/capture/mcrender.py draws. Run it on a fresh server, with the server still up.
// node capture12.js <out dir>
const { make, sleep, consoleCmd } = require('./lib');
const nbt = require('prismarine-nbt');
const fs = require('fs');
const out = process.argv[2] || '/tmp/dumps14';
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
  const b = make('Shot'); await b.ready; await sleep(5000);
  consoleCmd('op Shot'); await sleep(600);
  for (const c of ['gamemode creative Shot', 'clear Shot']) consoleCmd(c);
  consoleCmd('tp Shot 6000 -60 6000'); await sleep(2500);
  async function shot(cmd, plugin, id, label, menuClass, steps = [], keep = false) {
    await b.openWin(cmd);
    for (const re of steps) await b.clickName(re, 0, 900);
    dump(b, plugin, id, label, '/' + cmd + (steps.length ? ' > ' + steps.map(String).join(' > ') : ''), menuClass);
    if (!keep) { await b.closeWin(); await sleep(400); }
  }
  // structures
  await shot('structure browse', 'structures', 'browse', 'Template browser', 'TemplateBrowser');
  await shot('structure preview old_shrine', 'structures', 'template', 'One template', 'TemplateMenu');
  // exploration
  consoleCmd('structure place old_shrine'); await sleep(3500);
  await shot('explore', 'exploration', 'codex', 'Codex', 'CodexMenu');
  await shot('explore', 'exploration', 'page', 'Codex page', 'PageMenu', [/./]);
  await shot('explore atlas', 'exploration', 'atlas', 'Atlas', 'AtlasMenu');
  await shot('explore relics', 'exploration', 'relics', 'Relics', 'RelicsMenu');
  // pets
  for (const s of ['fox', 'wolfling', 'axolotl', 'parrot']) { consoleCmd('pets give Shot ' + s + ' 1'); await sleep(500); }
  consoleCmd('pets level Shot 4'); await sleep(800);
  await shot('pets', 'pets', 'stable', 'Stable', 'PetsMenu');
  await b.openWin('pets'); const first = b.slots().find(s => /Fox|Wolf|Axolotl|Parrot/.test(s.name)); await b.click(first.slot, 1, 0, 900);
  dump(b, 'pets', 'pet', 'One pet', '/pets > right click a pet', 'PetMenu'); await b.closeWin();
  // mounts
  for (const k of ['horse', 'donkey', 'camel']) { consoleCmd('mount give Shot ' + k); await sleep(500); }
  await shot('mount', 'mounts', 'garage', 'Garage', 'GarageMenu');
  await b.openWin('mount'); const m1 = b.slots().find(s => /Horse/.test(s.name)); await b.click(m1.slot, 1, 0, 900);
  dump(b, 'mounts', 'mount', 'One mount', '/mount > right click a mount', 'MountMenu'); await b.closeWin();
  process.exit(0);
})().catch(e => { console.log('ERR', e); process.exit(1); });
