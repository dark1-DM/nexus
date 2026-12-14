// Live suite for NexusHub: menu, guide pages, Open button, /guide, NPC click.
const { check, sec, save, login, con, sleep, consoleCmd } = require('./h');
const fs = require('fs');
const LOG = '/root/testserver/server.out';
async function ask(cmd, w = 900) { const before = fs.readFileSync(LOG, 'utf8').length; consoleCmd(cmd); await sleep(w); return fs.readFileSync(LOG, 'utf8').slice(before).replace(/\x1b\[[0-9;]*m/g, ''); }
(async () => {
  // ---- a normal player
  const a = await login('PlayerA', false);
  await sleep(1500); a.take();
  sec('player menu');
  await a.openWin('menu');
  check('/menu opens the server menu', /Server menu/.test(a.title()), a.title());
  const names = a.slots().map(s => s.name);
  check('Essentials category is listed', names.some(n => /Essentials/.test(n)), names);
  check('Staff tools are hidden from a normal player', !names.some(n => /Staff tools/.test(n)), names);
  check('Getting started and All plugins buttons exist', names.some(n => /Getting started/.test(n)) && names.some(n => /All plugins/.test(n)), names);
  const ess = a.find(/Essentials/);
  check('category button counts plugins', /\d+\s*plugins/.test(ess.lore.join(' ')), ess.lore);
  await a.clickName(/Essentials/);
  const list = a.slots().map(s => s.name);
  check('category list shows the installed plugins', ['Homes', 'Warps', 'Kits', 'Spawn'].every(n => list.some(x => x.includes(n))), list);
  check('plugins that are not installed are not listed', !list.some(x => /Friends|Shop|Claims/.test(x)), list);
  await a.clickName(/Homes/);
  check('left click opens the guide page', /Homes/.test(a.title()) && a.slots().some(s => /What it does/.test(s.name)), a.title());
  const how = a.find(/How to use/);
  check('guide text keeps <angle brackets>', how && how.lore.join(' ').includes('/sethome <name>'), how && how.lore);
  await a.clickName(/Open Homes/, 0, 1500);
  check('Open button runs the plugin command and opens its menu', a.win && !/What it does/.test(a.slots().map(s => s.name).join('|')) && a.title() !== null, a.title());
  console.log('  homes window:', a.title());
  await a.closeWin();
  // right click opens directly
  await a.openWin('menu'); await a.clickName(/Essentials/);
  await a.clickName(/Warps/, 1, 1500);
  console.log('  warps via right click:', a.title());
  check('right click opens the plugin directly (not the guide)', a.win && !/What it does/.test(a.slots().map(s => s.name).join('|')), a.title());
  await a.closeWin();
  // Commands button
  a.take(); await a.openWin('guide kits'); await a.clickName(/Commands/, 0, 1200);
  const help = a.take();
  check('Commands button lists the plugin commands in chat', /kits|kit/i.test(help) && /commands/i.test(help), help);
  // chat guide
  a.take(); await a.cmd('guide chat homes', 900);
  const chat = a.take();
  check('/guide chat prints the guide', /What it does/.test(chat) && /How to use it/.test(chat) && /\/sethome <name>/.test(chat), chat);
  await a.cmd('guide chat nosuchplugin', 700);
  check('a guide of a plugin that is not installed is "not found"', /No guide called nosuchplugin/.test(a.take()));
  await a.openWin('guide');
  check('/guide opens Getting started', /Getting started/.test(a.title()), a.title());
  await a.closeWin();
  await a.cmd('menu npc', 700);
  check('/menu npc is refused without permission', !/created/.test(a.take()));
  a.quit();

  // ---- an op
  const b = await login('AdminB', true);
  await con('gamemode survival AdminB', 400);
  sec('admin');
  await b.openWin('menu');
  const bn = b.slots().map(s => s.name);
  check('staff see the Staff tools category', bn.some(n => /Staff tools/.test(n)), bn);
  await b.clickName(/Staff tools/);
  const sn = b.slots().map(s => s.name);
  check('NPC plugin is listed under staff tools', sn.some(n => /NPCs/.test(n)), sn);
  await b.closeWin();
  await con('tp AdminB 40 -60 40', 1500); await sleep(1500);
  b.take();
  const out = await ask('execute as AdminB run say x', 300);
  await b.cmd('menu npc', 2500);
  const m = b.take();
  check('/menu npc creates the NPC', /NPC menu created/.test(m), m);
  const info = await ask('nexusnpc info menu', 900);
  console.log(info.split('\n').filter(l => /menu|action|\[player\]/i.test(l)).join('\n'));
  check('the NPC has the click action', /\[player\]\s*menu|PLAYER.*menu/i.test(info), info.slice(-400));
  // Find the NPC entity and click it from a second player so the menu opens for a plain user
  const c = await login('PlayerC', false);
  await con('tp PlayerC 40 -60 42', 1500); await sleep(2500);
  const ents = Object.values(c.entities).filter(e => e !== c.entity && e.type !== 'player' || (e !== c.entity && e.username === undefined));
  console.log('  entities near:', Object.values(c.entities).map(e => `${e.name || e.type}#${e.id}@${e.position?.distanceTo?.(c.entity.position)?.toFixed(1)}`).join(', '));
  const target = Object.values(c.entities).filter(e => e.name === "mannequin" || e.type === "mannequin")
    .sort((x, y) => x.position.distanceTo(c.entity.position) - y.position.distanceTo(c.entity.position))[0];
  check('the NPC is visible to a player', !!target, 'none found');
  if (target) {
    c.win = null;
    const opened = new Promise(res => { const t = setTimeout(() => res(false), 4000); c.once('windowOpen', () => { clearTimeout(t); res(true); }); });
    await c.activateEntity(target);
    const ok = await opened;
    await sleep(500);
    check('clicking the NPC opens the server menu', ok && /Server menu/.test(c.title() || ''), c.title());
  }
  save('/root/testing/results-hub.json');
  c.quit(); b.quit();
  process.exit(0);
})().catch(e => { console.log('SUITE ERROR', e); save('/root/testing/results-hub.json'); process.exit(1); });
