// CookieSMP plugins and the other new modules on one live server: Scoreboard, Holograms, NPC, Portals, Leaderboards.
//   node s15.js main      functional checks              -> results-s15-main.json
//   node s15.js after     after a server restart         -> results-s15-after.json
const { check, sec, save, login, con, sleep, consoleCmd, q, logText } = require('./h');
const { plain } = require('./lib');
const { execSync } = require('child_process');
const MODE = process.argv[2] || 'main';
const tbl = n => q(`show tables like '%${n}'`)[0][0];
const sh = c => execSync(c, { encoding: 'utf8' });
const side = b => { const o = b.scoreboard && b.scoreboard[1]; if (!o) return null; return { title: plain(o.title), lines: Object.values(o.itemsMap || {}).map(i => plain(i.displayName || i.name)) }; };
const ents = (b, re) => Object.values(b.entities).filter(e => re.test(e.name || e.type || ''));
const Vec3 = require('vec3').Vec3;
const near = (b, re, x, y, z) => ents(b, re).filter(e => e.position.distanceTo(new Vec3(x, y, z)) < 3);
const say = async (b, c, w = 800) => { b.take(); await b.cmd(c, w); return b.take(); };
async function tpTo(b, who, x, y, z) { consoleCmd(`tp ${who} ${x} ${y} ${z}`); await sleep(1200); }

(async () => {
  if (MODE === 'main') {
    const A = await login('Alice', true);
    const B = await login('Bob', false);
    consoleCmd('gamemode survival Alice'); consoleCmd('gamemode survival Bob'); await sleep(500);
    await tpTo(A, 'Alice', 0, 120, 0); await tpTo(B, 'Bob', 0, 120, 6);

    sec('scoreboard');
    let s = side(A);
    check('the sidebar is drawn on join', s && s.lines.length >= 3, JSON.stringify(s));
    check('the sidebar title is the layout title', s && /NEXUS/.test(s.title), s && s.title);
    check('the tab header carries the player name', /Alice/.test(plain(A.tablist.header)), plain(A.tablist.header));
    let m = await say(A, 'sb toggle sidebar');
    await sleep(600);
    check('/sb toggle sidebar removes the sidebar', side(A) === null, JSON.stringify(side(A)) + m);
    await say(A, 'sb toggle sidebar'); await sleep(800);
    check('toggling again brings it back', !!side(A), m);
    m = await say(A, 'sb which Alice');
    check('/sb which names a layout', /default|layout/i.test(m), m);

    sec('holograms');
    A.take();
    await A.cmd('holo create h1 <gold>Hello <white>%player_name%', 1500);
    check('/holo create answers', /h1/.test(A.take()));
    check('a text display appears for the viewer', ents(A, /text_display/).length >= 1, Object.values(A.entities).map(e => e.name).join(','));
    const n1 = ents(A, /text_display/).length;
    await A.cmd('holo addline h1 <green>second line', 1500);
    check('/holo addline adds a second display', ents(A, /text_display/).length === n1 + 1, ents(A, /text_display/).length);
    const rows = q(`select count(*) from ${tbl('holo_lines')}`)[0][0];
    check('both lines are stored', Number(rows) === 2, rows);
    await A.cmd('holo hide h1 Alice', 1500);
    check('/holo hide takes it away from that player', ents(A, /text_display/).length === 0, ents(A, /text_display/).length);
    await A.cmd('holo show h1 Alice', 1500);
    check('/holo show brings it back', ents(A, /text_display/).length === n1 + 1, ents(A, /text_display/).length);
    await A.cmd('holo create h2 temp', 1200);
    const n2 = ents(A, /text_display/).length;
    await A.cmd('holo delete h2', 1500);
    check('/holo delete removes the displays', ents(A, /text_display/).length === n2 - 1, `${n2} -> ${ents(A, /text_display/).length}`);

    sec('npc');
    await tpTo(A, 'Alice', 0, 120, 0);
    await A.cmd('nexusnpc create guide', 1500);
    check('a player NPC (mannequin) is spawned', ents(A, /mannequin/).length >= 1, Object.values(A.entities).map(e => e.name).join(','));
    await A.cmd('nexusnpc name guide <gold>Guide', 600);
    await A.cmd('nexusnpc addaction guide [message@right] <green>Welcome to the server', 600);
    await A.cmd('nexusnpc addaction guide [console@left] say npc-clicked-by {player}', 600);
    const npc = ents(A, /mannequin/)[0];
    A.take();
    try { await A.activateEntity(npc); } catch (e) { console.log('activate', e.message); }
    await sleep(1200);
    check('a right click runs the message action', /Welcome to the server/.test(A.take()));
    await sleep(2500); A.attack(npc); await sleep(1500);
    check('a left click runs the console action', /npc-clicked-by Alice/.test(logText()), '');
    await A.cmd('nexusnpc create trader villager', 1500);
    check('a mob NPC (villager) is spawned', near(A, /villager/, 0.5, 120, 0.5).length === 1, near(A, /villager/, 0.5, 120, 0.5).length);
    const v = near(A, /villager/, 0.5, 120, 0.5)[0]; const p0 = v && v.position.clone(); await sleep(3000);
    check('a mob NPC stands still (AI off)', v && v.position.distanceTo(p0) < 0.2);
    m = await say(A, 'nexusnpc list', 1200);
    const listed = m + ' ' + A.slots().map(x => x.name).join(' ');
    check('/nexusnpc list shows both NPCs', /guide/i.test(listed) && /trader/i.test(listed), listed);
    await A.closeWin();
    await A.cmd('nexusnpc delete trader', 1500);
    const mark = logText().length;
    consoleCmd('execute if entity @e[type=minecraft:villager,x=0,y=120,z=0,distance=..3] run say VILLAGER-STILL-THERE'); await sleep(900);
    check('deleting removes the villager from the world', !/VILLAGER-STILL-THERE/.test(logText().slice(mark)));
    check('the client no longer shows the villager', near(A, /villager/, 0.5, 120, 0.5).length === 0, near(A, /villager/, 0.5, 120, 0.5).length);

    sec('portals');
    consoleCmd('forceload add -10 0 40 30'); await sleep(1500);
    consoleCmd('fill -10 119 10 40 119 16 stone'); await sleep(1500);
    await tpTo(A, 'Alice', 0, 120, 12);
    await A.cmd('portal wand', 1500);
    await sleep(500);
    const wand = A.inventory.items().find(i => /stick|blaze_rod|wooden_axe|golden_axe/.test(i.name)) || A.inventory.items()[0];
    check('the wand is in the inventory', !!wand, A.inventory.items().map(i => i.name).join(','));
    if (wand) await A.equip(wand, 'hand');
    await sleep(500);
    consoleCmd('setblock 9 121 14 stone'); await sleep(600);
    await tpTo(A, 'Alice', 8.5, 120, 10.5);
    A.take();
    // a left click on a block is the start of a dig; mineflayer waits for the block to break, which the wand cancels, so the packet is sent directly
    const c1 = A.blockAt(new Vec3(8, 119, 12));
    A._client.write('block_dig', { status: 0, location: c1.position, face: 1, sequence: 1 }); await sleep(500);
    A._client.write('block_dig', { status: 1, location: c1.position, face: 1, sequence: 2 }); await sleep(500);
    await Promise.race([A.activateBlock(A.blockAt(new Vec3(9, 121, 14))), sleep(1500)]); await sleep(800);
    m = A.take();
    check('the wand sets the first corner with a left click', /First corner set at 8 119 12/.test(m), m);
    check('the wand sets the second corner with a right click', /Second corner set at 9 121 14/.test(m), m);
    await A.cmd('portal create gate', 1000);
    await tpTo(A, 'Alice', 0, 120, 12);
    await A.cmd('portal setdest gate here', 800);
    m = await say(A, 'portal info gate', 900);
    check('/portal info shows the portal', /gate/.test(m), m);
    await A.cmd('portal message gate <aqua>Whoosh', 500);
    await A.cmd('portal addcommand gate say portal-used-by {player}', 500);
    await A.cmd('portal cooldown gate 30', 500);
    consoleCmd('gamemode survival Alice'); consoleCmd('deop Alice'); await sleep(1200);
    m = await say(A, 'portal reload', 800);
    check('Alice is no longer an operator, so the cooldown applies to her', /Unknown or incomplete|permission/i.test(m), m);
    await tpTo(A, 'Alice', 4, 120, 13);
    A.take();
    A.look(-Math.PI / 2, 0, true); A.setControlState('forward', true); await sleep(1600); A.setControlState('forward', false);
    await sleep(1500);
    const pos = A.entity.position;
    check('walking into the box teleports the player to the destination', pos.x < 3, pos.toString());
    check('the portal message is shown', /Whoosh/.test(A.take()));
    check('the portal command ran once', (logText().match(/portal-used-by Alice/g) || []).length === 1, (logText().match(/portal-used-by Alice/g) || []).length);
    
    await tpTo(A, 'Alice', 4, 120, 13);
    A.take(); A.look(-Math.PI / 2, 0, true); A.setControlState('forward', true); await sleep(1600); A.setControlState('forward', false); await sleep(1000);
    m = A.take();
    check('the cooldown refuses a second use', A.entity.position.x > 4 && (logText().match(/portal-used-by Alice/g) || []).length === 1, A.entity.position.toString() + ' ' + (logText().match(/portal-used-by Alice/g) || []).length + ' ' + m);
    consoleCmd('op Alice'); await sleep(500);

    sec('leaderboards');
    consoleCmd('gamemode survival Alice'); await sleep(500);
    await tpTo(A, 'Alice', 0, 120, 0); await tpTo(B, 'Bob', 1, 120, 1);
    await sleep(100); consoleCmd('damage Bob 100 minecraft:player_attack by Alice'); await sleep(2500);
    consoleCmd('gamerule immediate_respawn true'); await sleep(1500);
    m = await say(A, 'lb stats Alice', 1200);
    check('Alice has one kill', /1/.test(m) && /kill/i.test(m), m);
    m = await say(B, 'lb stats Bob', 1200);
    check('Bob has one death', /death/i.test(m) && /1/.test(m), m);
    await A.cmd('lb refresh kills', 1500);
    const w = await A.openWin('lb kills');
    check('/lb kills opens the ranking with Alice on top', /Alice/.test(A.slots().map(x => x.name + ' ' + x.lore.join(' ')).join(' ')), A.slots().map(x => x.name).join('|'));
    await A.closeWin();
    await A.cmd('lb hologram kills lbh', 2000);
    check('the ranking hologram is created', ents(A, /text_display/).length >= 3);
    s = side(A);
    check('the stats are stored', Number(q(`select coalesce(sum(kills),0) from ${tbl('lb_stats')}`)[0][0]) >= 1, JSON.stringify(q("show tables like '%lb%'")));
    save('results-s15-main.json');
    process.exit(0);
  } else {
    const A = await login('Alice', true);
    await sleep(2500);
    sec('after restart');
    await tpTo(A, 'Alice', 0, 120, 0);
    await sleep(2000);
    check('holograms are back after a restart', ents(A, /text_display/).length >= 3, ents(A, /text_display/).length);
    check('the NPC is back after a restart', ents(A, /mannequin/).length === 1, ents(A, /mannequin/).length);
    let m = await say(A, 'portal list', 900);
    check('the portal is still stored', /gate/.test(A.title() || '') || /gate/.test(A.slots().map(x => x.name).join(' ')) || /gate/.test(m), m);
    await A.closeWin();
    m = await say(A, 'lb stats Alice', 1200);
    check('kills survive a restart', /1/.test(m), m);
    check('the sidebar is drawn again', !!side(A));
    const lg = logText();
    const bad = lg.split('\n').filter(l => /ERROR|Exception/.test(l) && /Nexus/i.test(l) && !/viaversion|ViaVersion/i.test(l));
    check('no Nexus error in the server log of this run', bad.length === 0, bad.slice(0, 3).join(' || '));
    save('results-s15-after.json');
    process.exit(0);
  }
})().catch(e => { console.log('FATAL', e); save('results-s15-' + MODE + '-crash.json'); process.exit(1); });
