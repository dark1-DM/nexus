// Records the open menus of the Stage 5 plugins from a live server (what a client is sent: title, items, names, lore)
// in the dump format that previews/capture/mcrender.py draws. Run it after s12.js main, with the server still up.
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
  for (const n of ['Alice', 'Bob', 'Carol', 'Dave', 'Eve']) consoleCmd('deop ' + n);
  const alice = make('Alice'), bob = make('Bob'), dave = make('Dave'), eve = make('Eve');
  await Promise.all([alice.ready, bob.ready, dave.ready, eve.ready]); await sleep(3000);
  for (const b of [alice, bob, dave, eve]) b.take();
  async function shot(bot, cmd, plugin, id, label, menuClass, steps = []) {
    await bot.openWin(cmd);
    for (const re of steps) await bot.clickName(re, 0, 900);
    dump(bot, plugin, id, label, '/' + cmd + (steps.length ? ' > ' + steps.map(String).join(' > ') : ''), menuClass);
    await bot.closeWin(); await sleep(400);
  }
  // towns (Alice is the mayor of Aldoria, Bob a resident)
  await shot(alice, 'town', 'towns', 'town-mayor', 'Town menu (mayor)', 'TownMenu');
  await shot(bob, 'town', 'towns', 'town-resident', 'Town menu (resident)', 'TownMenu');
  await shot(alice, 'town', 'towns', 'residents', 'Residents', 'ResidentsMenu', [/Residents/]);
  await shot(alice, 'town', 'towns', 'resident', 'One resident (mayor view)', 'ResidentMenu', [/Residents/, /Bob/]);
  await shot(alice, 'town', 'towns', 'treasury', 'Treasury', 'TreasuryMenu', [/Treasury/]);
  await shot(alice, 'town', 'towns', 'plots', 'Plot under your feet', 'PlotMenu', [/Plots/]);
  await shot(alice, 'town', 'towns', 'all-towns', 'All towns', 'TownsMenu', [/All towns/]);
  // alliances
  await shot(alice, 'alliance', 'alliances', 'relations', 'Diplomacy overview', 'AlliancesMenu');
  await shot(alice, 'alliance', 'alliances', 'pick', 'Pick a guild or town', 'PickMenu', [/New relation/]);
  await shot(alice, 'alliance', 'alliances', 'relation', 'One relation', 'RelationMenu', [/New relation/, /Duskhold/]);
  await shot(alice, 'town', 'towns', 'confirm-disband', 'Confirm disbanding', 'ConfirmMenu', [/Disband the town/]);
  // businesses (Eve owns Acme, Bob works there)
  await shot(eve, 'business', 'businesses', 'business-owner', 'Business menu (owner)', 'BusinessMenu');
  await shot(bob, 'business', 'businesses', 'business-employee', 'Business menu (employee)', 'BusinessMenu');
  await shot(eve, 'business', 'businesses', 'employees', 'Employees', 'EmployeesMenu', [/Employees/]);
  await shot(eve, 'business', 'businesses', 'employee', 'One employee', 'EmployeeMenu', [/Employees/, /Bob/]);
  await shot(eve, 'business', 'businesses', 'account', 'Business account', 'FundsMenu', [/Business account/]);
  await shot(eve, 'business', 'businesses', 'all', 'All businesses', 'BusinessesMenu', [/All businesses/]);
  // events
  consoleCmd('event start mob-hunt'); await sleep(1500);
  await shot(alice, 'event', 'events', 'list', 'Events', 'EventsMenu');
  await shot(alice, 'event', 'events', 'board', 'Leaderboard', 'BoardMenu', [/Lumberjack/]);
  consoleCmd('event stop mob-hunt'); await sleep(1500);
  process.exit(0);
})().catch(e => { console.log('FATAL', e.stack); process.exit(1); });
