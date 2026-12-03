// Bedrock players on a live server: a scripted Bedrock client joins through Geyser + Floodgate (Floodgate names it
// ".BedTester") and uses Nexus the way a Bedrock player does, first with chest menus (bedrock.forms: false), then with
// native Bedrock forms (bedrock.forms: true).
// Needs: Geyser-Spigot (auth-type: floodgate) + floodgate in plugins/, the Bedrock client in ./node_modules.
// Run: ../ingame/reset.sh && node b1.js
const { make, sleep } = require('./blib');
const { consoleCmd } = require('../ingame/lib');
const { check, save } = require('../ingame/t');
const fs = require('fs');
const { execFileSync } = require('child_process');
const LOG = '/home/user/testserver/server.out';
const MENUS_CONFIG = '/home/user/testserver/plugins/NexusMenus/config.yml';
const NAME = 'BedTester', JAVA_NAME = '.' + NAME;
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function papi(text) { const out = await consoleOut(`papi parse ${JAVA_NAME} ${text}`, 1200); const l = out.trim().split('\n').filter(x => /^\[\d\d:\d\d:\d\d INFO\]: /.test(x) && !/\]: \[[A-Za-z-]+\] /.test(x)).pop() || ''; return l.replace(/^\[[^\]]*\]:?\s*/, ''); }
async function balance() { return papi('%nexus_economy_balance%').then(v => String(Number(v.replace(/[^\d.]/g, '')))); }
async function pos() { const out = await consoleOut(`getpos ${JAVA_NAME}`, 1200); const m = out.match(/X: (-?[\d.]+).*?Y: (-?[\d.]+).*?Z: (-?[\d.]+)/s); return m ? m.slice(1).map(Number) : null; }
const srv = (a) => execFileSync(`${__dirname}/../ingame/srv.sh`, [a], { stdio: 'ignore' });
const setForms = (on) => fs.writeFileSync(MENUS_CONFIG, fs.readFileSync(MENUS_CONFIG, 'utf8').replace(/^(  forms:) (true|false)/m, `$1 ${on}`));
const NOISE = /\]:\s+at |^\s*at |Caused by|\.\.\. \d+ more|tunnel through proxy|minecraftservices|Services are unavailable|Failed to connect|Geyser update|locale|Invalid locale|ViaVersion|Essentials|Skript.*github|api\.github\.com|PlaceholderAPI\] Failed|nightcore|DeluxeMenus\] (Could not setup|Found 'data')|TAB\] .*update|BlueMap.*(update|version)|ExcellentCrates\] Lang|is not supported by|CompletionException|IOException|GriefPrevention\] nextClaimID|Unsafe|moved too quickly|STUN discovery/;
const MENU_JUNK = /✕ Close|← Back|Filter:|Claim kit|Unusable inventory space|Buy \d+|Sell \d+/;

async function chestPass(b) {
  let out;
  // ------------------------------------------------------------ a new player must pick an origin (the chooser reopens
  // until they do), so that comes first, as it would for a real Bedrock player
  await b.openWin('origins'); await b.clickName(/^Elf/, 1500); await b.clickName(/^Become Elf/, 1500);
  if (b.find(/Confirm$/)) await b.clickName(/Confirm$/, 1500);
  out = b.take();
  check('chest: an origin is chosen by click', /Elf/.test(out) && /elf/i.test(await papi('%nexus_origins_id%')), out);
  await b.closeWin();
  // ------------------------------------------------------------ every player menu opens as a Bedrock container
  const menus = [['warps', /WARPS/], ['homes', /HOMES/], ['spawns', /SPAWNS/], ['shop', /SHOP/], ['ah', /AUCTION/], ['kit', /KITS/],
    ['rewards', /REWARDS/], ['quests', /QUESTS/], ['claims', /CLAIMS/], ['combat', /COMBAT/], ['cosmetics', /COSMETICS/],
    ['crate', /CRATES/], ['eco', /ECONOMY/], ['nskills', /SKILLS/], ['origins', /ORIGINS/], ['jobs', /JOBS/]];
  for (const [cmd, title] of menus) {
    const ok = await b.openWin(cmd);
    const names = b.names().filter(n => !/Unusable inventory space/.test(n));
    check(`chest: /${cmd} opens as a Bedrock chest with its title and named buttons`, ok && title.test(b.title) && names.length >= 2, `${ok} "${b.title}" ${names.join(' | ')}`);
    await b.closeWin();
  }

  // ------------------------------------------------------------ clicks: toggles, navigation, back, close
  await b.openWin('warps'); await b.clickName(/^Filter/);
  check('chest: a click on the warps filter changes it in place', /Filter: Server warps/.test(b.names().join('|')), b.names().join(' | '));
  await b.openWin('shop'); await b.clickName(/^Building Blocks/, 1500);
  check('chest: a category click opens the category', /Building Blocks/.test(b.title), b.title);
  await b.clickName(/^Stone x16/, 1500);
  check('chest: an item click opens its amount menu', /SHOP › Stone/.test(b.title) && !!b.find(/^Buy 16/), b.title);
  await b.clickName(/^\+1 unit$/); await b.clickName(/^Buy 32$/, 1500); out = b.take();
  check('chest: buying with left clicks only (Bedrock has no right-click buttons)', /Bought|bought/.test(out) && await balance() === '968', out);
  await b.clickName(/^-1 unit$/); await b.clickName(/^Sell 16$/, 1500); out = b.take();
  check('chest: selling with left clicks only', /Sold|sold/.test(out) && await balance() === '972', out);
  await b.clickName(/← Back/, 1500);
  check('chest: back returns to the previous menu', /Building Blocks/.test(b.title), b.title);
  await b.clickName(/✕ Close/, 1500);
  check('chest: close closes the menu', b.window == null, b.title);
  await sleep(500);
  const leaked = (b.inventory || []).filter(it => it && MENU_JUNK.test(it.name));
  check('chest: no menu button ever lands in the Bedrock inventory', leaked.length === 0, leaked.map(x => x.name).join(','));
  const stone = (b.inventory || []).filter(it => it && it.count === 16);
  check('chest: the bought stone is in the inventory (32 bought, 16 sold)', stone.length === 1, (b.inventory || []).filter(Boolean).map(x => x.id + 'x' + x.count).join(','));

  // ------------------------------------------------------------ chat prompts (Bedrock players type into chat too)
  await b.openWin('homes'); await b.clickName(/Set a home/, 1200); out = b.take();
  check('chest: "set a home" asks in chat with the plugin prefix filled in', /HOMES » Type a name/.test(out) && !/<prefix>/.test(out), out);
  await b.say('bedbase', 2000); out = b.take();
  check('chest: the typed answer creates the home', /Home bedbase set/.test(out), out);
  await b.closeWin();
  consoleCmd(`execute in minecraft:overworld run minecraft:tp ${JAVA_NAME} 60.5 -60 60.5`); await sleep(1500);
  await b.openWin('homes'); await b.clickName(/^bedbase$/, 1500);
  check('chest: a home click opens its options (Bedrock has no right-click teleport)', /HOMES › bedbase/.test(b.title) && !!b.find(/^Teleport/), b.title);
  await b.clickName(/^Teleport/, 6000);
  const p = await pos();
  check('chest: Teleport takes the Bedrock player home', p && Math.abs(p[0] - 130.5) < 2 && Math.abs(p[2] - 130.5) < 2, JSON.stringify(p));
  await b.closeWin(); b.take();

  // ------------------------------------------------------------ other plugins by click
  await b.openWin('kit'); await b.clickName(/^Daily/, 1500); await b.clickName(/^Claim kit/, 1500); out = b.take();
  check('chest: a kit is claimed by click', /Starter|kit/i.test(out) && !/already/i.test(out), out);
  await b.closeWin();
  await b.openWin('rewards'); await b.clickName(/^Day 1/, 1500); out = b.take();
  check('chest: the daily reward is claimed by click', /claimed Day 1/.test(out), out);
  await b.closeWin();
  await b.openWin('combat'); await b.clickName(/^PvP: on/, 1200); out = b.take();
  check('chest: PvP toggled by click', /PvP is now off/.test(out) && !!b.find(/^PvP: off/), out);
  await b.closeWin();
  await b.openWin('claims'); await b.clickName(/Claim this chunk/, 1500); out = b.take();
  check('chest: a chunk is claimed by click', (await papi('%nexus_claims_chunks%')) === '1', out);
  await b.closeWin();
}

async function formPass(b) {
  let out, n;
  // ------------------------------------------------------------ menus as native forms
  for (const [cmd, title] of [['warps', /WARPS/], ['shop', /SHOP/], ['homes', /HOMES/], ['kit', /KITS/], ['quests', /QUESTS/], ['eco', /ECONOMY/]]) {
    n = b.forms.length; await b.cmd(cmd, 0); const ok = await b.waitForm(n);
    check(`forms: /${cmd} opens as a Bedrock form with buttons, not a chest`, ok && b.window == null && title.test(b.formTitle()) && b.buttons().length >= 2, `${ok} "${b.formTitle()}" ${b.buttons().join(' | ')}`);
    const raw = JSON.stringify(b.form() || {});
    check(`forms: /${cmd} form text uses Bedrock colours only (no Java hex codes)`, !/§x/.test(raw), raw.slice(0, 200));
    await b.answer(null, 600);
  }
  // ------------------------------------------------------------ buttons run the same actions
  n = b.forms.length; await b.cmd('warps', 0); await b.waitForm(n);
  n = b.forms.length; await b.pressButton(/^Filter/, 0); await b.waitForm(n);
  check('forms: a toggle button shows the refreshed form', /Filter: Server warps/.test(b.buttons().join('|')), b.buttons().join(' | '));
  await b.answer(null, 600);
  const before = Number(await balance());
  n = b.forms.length; await b.cmd('shop', 0); await b.waitForm(n);
  n = b.forms.length; await b.pressButton(/^Building Blocks/, 0); await b.waitForm(n);
  check('forms: a category button opens the category form', /Building Blocks/.test(b.formTitle()), b.formTitle());
  n = b.forms.length; await b.pressButton(/^Stone x16/, 0); await b.waitForm(n);
  n = b.forms.length; await b.pressButton(/^Buy 16/, 0); await b.waitForm(n); out = b.take();
  const after = Number(await balance());
  check('forms: buying from a form costs the same as from the chest', after === before - 16, `${before} -> ${after} ${out}`);
  await b.answer(null, 600);
  // ------------------------------------------------------------ chat prompts become a text field; confirms a yes/no dialog
  n = b.forms.length; await b.cmd('homes', 0); await b.waitForm(n);
  n = b.forms.length; await b.pressButton(/Set a home/, 0); await b.waitForm(n);
  check('forms: a chat prompt becomes a text-field form', b.form() && b.form().type === 'custom_form' && (b.form().content || []).some(e => e.type === 'input'), JSON.stringify(b.form()).slice(0, 300));
  await b.answer(['formhome'], 2000); out = b.take();
  check('forms: the text field answer creates the home', /Home formhome set/.test(out), out);
  if (b.form() && b.form().type === 'form') await b.answer(null, 600);
  n = b.forms.length; await b.cmd('homes', 0); await b.waitForm(n);
  n = b.forms.length; await b.pressButton(/^formhome/, 0); await b.waitForm(n);
  n = b.forms.length; await b.pressButton(/^Delete home/, 0); await b.waitForm(n);
  check('forms: a confirm menu becomes a yes/no dialog', b.form() && b.form().type === 'modal', JSON.stringify(b.form()).slice(0, 300));
  await b.answer(true, 1500); out = b.take();
  check('forms: answering yes runs the action', /deleted|removed/i.test(out) && !/formhome/.test(await papi('%nexus_homes_names%')), out);
  if (b.form() && b.form().type === 'form') await b.answer(null, 600);
  n = b.forms.length; await b.cmd('homes', 0); await b.waitForm(n);
  const count = b.buttons().length;
  n = b.forms.length; await b.answer(null, 1000);
  check('forms: closing a form runs nothing and opens nothing', b.forms.length === n && count >= 2, b.buttons().join(' | '));
}

(async () => {
  let errors = [];
  const collect = () => errors.push(...logSince(0).split(/For help, type "help"/).slice(1).join('').split('\n').filter(l => /(ERROR|SEVERE|WARN)\]/.test(l) && !NOISE.test(l)));
  setForms(false); srv('stop'); srv('start'); await sleep(2000);
  let b = make(NAME); await b.ready; await sleep(3000);
  out = logSince(0);
  check('join: the Bedrock client joins through Geyser + Floodgate', /Floodgate player logged in as \.BedTester joined/.test(out) && /BedTester \(logged in as: BedTester\) has connected/.test(out), out.slice(-300));
  check('join: Nexus join messages reach the Bedrock player', /»/.test(b.take()));
  consoleCmd(`eco set ${JAVA_NAME} 1000`); consoleCmd(`clear ${JAVA_NAME}`); await sleep(1000);
  await b.cmd('balance', 1500); var out = b.take();
  check('join: Nexus commands work for a Floodgate name with a dot (.BedTester)', /\$1,000/.test(out), out);
  await chestPass(b);
  b.quit(); await sleep(1500); collect();

  setForms(true); srv('stop'); srv('start'); await sleep(2000);
  b = make(NAME); await b.ready; await sleep(3000); b.take();
  await formPass(b);
  b.quit(); await sleep(1500);
  setForms(false); collect();
  check('no errors from Nexus, Geyser or Floodgate during the test', errors.length === 0, errors.slice(0, 6).join(' / '));
  save('bedrock');
  await sleep(500);
  process.exit(0);
})().catch(e => { console.log('CRASH', e); save('bedrock'); process.exit(1); });
