// Stage 3 social core on a live server: Friends, Chat, Achievements, Profiles.
// node s10.js pre      (server WITHOUT the four Stage 3 jars: makes an old-style mail block)
// node s10.js          (server with all jars: main run)        -> results-s10.json
// node s10.js verify   (after a restart)                       -> results-s10-verify.json
const { make, sleep, consoleCmd, plain } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const { execSync } = require('child_process');
const SRV = '/home/user/testserver';
const sql = q => execSync(`mysql -N -B nexus -e "${q.replace(/"/g, '\\"')}"`).toString().trim();
const tbl = s => sql(`SHOW TABLES LIKE '%${s}'`).split('\n')[0];
const MODE = process.argv[2] || 'main';
const uuidOf = async name => { for (let i = 0; i < 20; i++) { const u = sql(`SELECT uuid FROM nexus_players WHERE name='${name}'`); if (u) return u; await sleep(500); } return ''; };

async function pre() {
  for (const n of ['Alice', 'Bob', 'Carol', 'Eve']) consoleCmd('deop ' + n);
  await sleep(1200);
  const a = make('Alice'); await a.ready; await sleep(2000);
  const e = make('Eve'); await e.ready; await sleep(1500); e.quit(); await sleep(1000);
  await a.cmd('mail block Eve', 1500);
  check('pre: an old-style mail block is stored by NexusMail alone', Number(sql(`SELECT COUNT(*) FROM ${tbl('mail_blocks')}`)) === 1 && !sql(`SHOW TABLES LIKE '%friends_blocks'`));
  a.quit(); await sleep(1000);
  save('s10-pre');
}

async function main() {
  const admin = make('Admin'); await admin.ready; await sleep(2500);
  consoleCmd('op Admin'); consoleCmd('gamemode survival Admin');
  for (const n of ['Alice', 'Bob', 'Carol', 'Eve']) consoleCmd('deop ' + n);
  await sleep(1200);
  const alice = make('Alice'); const bob = make('Bob'); const carol = make('Carol');
  await Promise.all([alice.ready, bob.ready, carol.ready]); await sleep(2500);
  for (const b of [admin, alice, bob, carol]) b.take();

  // ---------------- migration
  const eve = await uuidOf('Eve'); const ali = await uuidOf('Alice');
  check('friends: the old mail block list moved into the shared block list on first start',
    Number(sql(`SELECT COUNT(*) FROM ${tbl('friends_blocks')} WHERE owner='${ali}' AND blocked='${eve}'`)) === 1, sql(`SELECT * FROM ${tbl('friends_blocks')}`));
  check('friends: the old mail table is untouched', Number(sql(`SELECT COUNT(*) FROM ${tbl('mail_blocks')}`)) === 1);

  // ---------------- friends
  await alice.cmd('friends add Bob', 1500);
  check('friends: request is sent and the target is told', /request sent/i.test(alice.take()) && /wants to be your friend/.test(bob.take()));
  await bob.cmd('friends accept Alice', 1500);
  check('friends: accepting makes both friends (two rows in the database)', Number(sql(`SELECT COUNT(*) FROM ${tbl('friends_links')}`)) === 2 && /friends now/.test(bob.take()));
  check('friends: the sender is told it was accepted', /accepted your request/.test(alice.take()));
  await alice.openWin('friends');
  check('friends: the list menu shows Bob as a friend', /FRIENDS/.test(alice.title()) && !!alice.find(/Bob/), alice.title() + ' ' + alice.slots().map(s => s.name).join('|'));
  await alice.closeWin();
  await carol.cmd('friends add Alice', 1200); alice.take(); carol.take();
  await alice.openWin('friends requests');
  check('friends: open requests are listed in the requests menu', !!alice.find(/Carol/), alice.slots().map(s => s.name).join('|'));
  await alice.clickName(/Carol/, 1); await sleep(1200); // right click denies
  check('friends: right click in the request list denies it', Number(sql(`SELECT COUNT(*) FROM ${tbl('friends_requests')}`)) === 0);
  await alice.closeWin();

  // ---------------- chat basics
  alice.take(); bob.take(); carol.take();
  alice.chat('hello everyone'); await sleep(1200);
  check('chat: a global message reaches everybody with the channel format', /Alice: hello everyone/.test(bob.take()) && /Alice: hello everyone/.test(carol.take()));
  alice.chat('visit www.evil.com now'); await sleep(1200);
  check('chat: links are refused and the sender is told', /Links are not allowed/.test(alice.take()) && !/evil/.test(bob.take()));
  alice.chat('STOP SHOUTING AT ME NOW'); await sleep(1200);
  check('chat: shouting is lowered', /Alice: stop shouting at me now/.test(bob.take()));
  alice.chat('same line'); await sleep(900); alice.chat('Same Line'); await sleep(1200);
  check('chat: repeating yourself is refused', /Do not repeat yourself/.test(alice.take()));
  bob.take();
  alice.chat('<red>tags</red> stay text'); await sleep(1200);
  check('chat: MiniMessage typed by a player is shown as text', /Alice: <red>tags<\/red> stay text/.test(bob.take()));
  alice.chat('hi @Bob'); await sleep(1200);
  check('chat: a mention keeps the name in the line', /Alice: hi @Bob/.test(bob.take()));

  // local channel (everybody to one spot, Carol far away)
  consoleCmd('fill -3 79 -3 3 79 3 stone'); consoleCmd('tp Alice 0 80 0'); consoleCmd('tp Bob 1 80 1'); consoleCmd('tp Carol 600 80 600'); await sleep(2000);
  await alice.cmd('channel local', 1000); alice.take(); bob.take(); carol.take();
  alice.chat('only the near ones'); await sleep(1200);
  check('chat: local channel reaches players in range', /\[local\] Alice: only the near ones/.test(bob.take()));
  check('chat: local channel does not reach players far away', !/near ones/.test(carol.take()));
  await alice.cmd('channel global', 800);
  await alice.cmd('channel staff', 1000);
  check('chat: a channel with a permission is refused without it', /no channel/.test(alice.take()));
  await admin.cmd('channel staff', 1000); admin.take(); alice.take();
  admin.chat('staff talk'); await sleep(1200);
  check('chat: the staff channel only reaches people with the permission', !/staff talk/.test(alice.take()) && !/staff talk/.test(bob.take()));
  await admin.cmd('channel global', 800);

  // whispers
  alice.take(); bob.take(); carol.take();
  await alice.cmd('msg Bob psst secret', 1200);
  check('chat: /msg shows both sides and nobody else', /secret/.test(alice.take()) && /secret/.test(bob.take()) && !/secret/.test(carol.take()));
  await bob.cmd('r got it', 1200);
  check('chat: /r answers the last whisper', /got it/.test(alice.take()));
  await admin.cmd('socialspy', 800); admin.take();
  await alice.cmd('msg Bob spied text', 1200);
  check('chat: social spy shows whispers to staff', /spied text/.test(admin.take()));

  // channels menu
  await alice.openWin('channel');
  check('chat: the channel menu lists the usable channels only', /CHAT/.test(alice.title()) && !!alice.find(/Local/) && !!alice.find(/Global/) && !alice.find(/Staff/), alice.title() + ' ' + alice.slots().map(s => s.name).join('|'));
  await alice.closeWin();

  // ---------------- block list enforced everywhere
  await bob.cmd('friends block Carol', 1500); bob.take(); carol.take(); alice.take();
  check('block: blocking is stored', Number(sql(`SELECT COUNT(*) FROM ${tbl('friends_blocks')} WHERE blocked_name='Carol'`)) === 1);
  carol.chat('can anyone hear me'); await sleep(1200);
  check('block: chat of a blocked player is not delivered to the blocker', !/anyone hear/.test(bob.take()));
  check('block: but everybody else still hears them', /Carol: can anyone hear me/.test(alice.take()));
  await carol.cmd('msg Bob blocked whisper', 1200);
  check('block: whispers from a blocked player are refused', /cannot receive your message/.test(carol.take()) && !/blocked whisper/.test(bob.take()));
  const mailTable = tbl('mail');
  const before = Number(sql(`SELECT COUNT(*) FROM ${mailTable}`));
  await carol.cmd('mail send Bob you cannot mail me', 1800);
  check('block: mail from a blocked player is refused and not stored', Number(sql(`SELECT COUNT(*) FROM ${mailTable}`)) === before, carol.take());
  await carol.cmd('trade Bob', 1500);
  check('block: a trade request to someone who blocked you is refused', !/wants to trade/i.test(bob.take()), carol.take());
  await carol.cmd('friends add Bob', 1200);
  check('block: friend requests from a blocked player are refused', /cannot receive your request/.test(carol.take()));
  await bob.cmd('friends unblock Carol', 1500); bob.take(); carol.take();
  carol.chat('now audible'); await sleep(1200);
  check('block: after the unblock chat works again', /Carol: now audible/.test(bob.take()));
  await alice.cmd('ignore Carol', 1500); alice.take(); bob.take();
  carol.chat('ignored by alice'); await sleep(1200);
  check('block: /ignore uses the same block list', !/ignored by alice/.test(alice.take()) && /ignored by alice/.test(bob.take()));
  await alice.cmd('friends unblock Carol', 1200);
  // an old mail block (Alice blocked Eve) is honoured by chat too
  const eveBot = make('Eve'); await eveBot.ready; await sleep(2000); alice.take(); eveBot.take();
  eveBot.chat('hi from eve'); await sleep(1200);
  check('block: the migrated mail block hides Eve from Alice in chat', !/hi from eve/.test(alice.take()) && /hi from eve/.test(bob.take()));
  eveBot.quit();

  // moderation mute respected
  await admin.cmd('mod mute Bob test mute', 1500); bob.take(); alice.take();
  bob.chat('muted talk'); await sleep(1200);
  check('chat: a Moderation mute still silences the player', !/muted talk/.test(alice.take()) && /muted/i.test(bob.take()));
  await admin.cmd('mod unmute Bob', 1200);

  // ---------------- achievements
  consoleCmd('give Alice diamond_sword'); consoleCmd('gamemode survival Alice'); consoleCmd('tp Alice 0 80 0'); await sleep(1500);
  consoleCmd('item replace entity Alice weapon.mainhand with diamond_sword'); await sleep(800);
  alice.take();
  consoleCmd('execute at Alice run summon zombie ~1 ~ ~1 {NoAI:1b,Health:4f}'); await sleep(1200);
  const z = Object.values(alice.entities).find(e => e.name === 'zombie');
  if (z) { await alice.equip(alice.registry.itemsByName.diamond_sword.id, 'hand').catch(() => {}); for (let i = 0; i < 8 && alice.entities[z.id]; i++) { await alice.lookAt(z.position.offset(0, 1, 0)).catch(() => {}); alice.attack(z); await sleep(800); } }
  await sleep(1500);
  const aliceUnlock = alice.take();
  check('achievements: killing a zombie unlocks First Blood through the shared progress event', /Achievement unlocked: First Blood/.test(aliceUnlock), aliceUnlock.slice(0, 300) + ' zombie seen: ' + !!z);
  check('achievements: the unlock is stored', Number(sql(`SELECT COUNT(*) FROM ${tbl('ach_progress')} WHERE achievement='first-blood' AND done_at > 0`)) === 1);
  check('achievements: the reward was paid (1 level of experience)', (alice.experience?.level ?? 0) >= 1, 'level ' + alice.experience?.level);
  check('achievements: other players are told', /Alice unlocked First Blood/.test(bob.take()));
  await alice.openWin('achievements');
  check('achievements: the menu lists achievements and hides the secret one', /achievements/i.test(alice.title()) && !!alice.find(/First Blood/) && !alice.find(/Secret Garden/), alice.title() + ' ' + alice.slots().map(s => s.name).join('|'));
  await alice.closeWin();
  await alice.cmd('achievements title first-blood', 1500);
  check('achievements: an earned title can be worn', Number(sql(`SELECT COUNT(*) FROM ${tbl('ach_choice')} WHERE title='first-blood'`)) === 1);
  await alice.cmd('achievements title zombie-hunter', 1200);
  check('achievements: a title that is not earned is refused', /not earned/.test(alice.take()));
  await admin.cmd('achievements grant Bob angler', 1500);
  check('achievements: admins can grant, the player is told', /Achievement unlocked: Angler/.test(bob.take()));
  await admin.cmd('achievements revoke Bob angler', 1200);
  check('achievements: and revoke again', Number(sql(`SELECT COUNT(*) FROM ${tbl('ach_progress')} WHERE achievement='angler'`)) === 0);

  // ---------------- profiles
  await alice.cmd('profile bio I build <red>big</red> &ctowers', 1500);
  check('profiles: the bio is saved as plain text', sql(`SELECT bio FROM ${tbl('profile_data')}`) === 'I build big towers', sql(`SELECT bio FROM ${tbl('profile_data')}`));
  consoleCmd('give Alice diamond_sword'); await sleep(800);
  await alice.cmd('profile showcase add', 1500);
  check('profiles: an item can be added to the showcase', sql(`SELECT LENGTH(showcase) FROM ${tbl('profile_data')}`) > 20);
  await bob.openWin('profile Alice');
  check('profiles: a friend opens the profile with title, stats, bio and showcase',
    /Alice/.test(bob.title()) && !!bob.find(/Alice/) && bob.find(/Alice/).lore.join(' ').includes('Slayer') && bob.slots().some(s => s.type === 'diamond_sword'),
    bob.title() + ' ' + JSON.stringify(bob.slots().map(s => s.name + ':' + s.lore.join('/'))));
  check('profiles: the stats line shows friends and achievements', bob.slots().some(s => /Stats/.test(s.name) && /Friends: 1/.test(s.lore.join(' ')) && /Achievements: 1\/5/.test(s.lore.join(' '))), JSON.stringify(bob.find(/Stats/)));
  check('profiles: the bio is shown without the colour tags', bob.slots().some(s => /About/.test(s.name) && /I build big towers/.test(s.lore.join(' '))));
  await bob.closeWin();
  await alice.cmd('profile privacy friends', 1200);
  await carol.cmd('profile Alice', 1500);
  check('profiles: friends-only keeps a stranger out', /only shows their profile to friends/.test(carol.take()) && !carol.win);
  await bob.openWin('profile Alice').catch(() => {});
  check('profiles: friends-only lets a friend in', !!bob.win && /Alice/.test(bob.title()));
  await bob.closeWin();
  await alice.cmd('profile privacy private', 1200);
  await bob.cmd('profile Alice', 1500);
  check('profiles: private keeps even friends out', /keeps their profile private/.test(bob.take()));
  await alice.cmd('profile privacy public', 1200);
  await bob.cmd('friends block Carol', 1200); carol.take();
  await carol.cmd('profile Bob', 1500);
  check('profiles: someone you blocked cannot open your profile', /cannot open this profile/.test(carol.take()));
  await admin.openWin('profile Alice');
  check('profiles: staff can look at any profile', !!admin.win);
  await admin.closeWin();

  // ---------------- stats
  check('network: Stage 3 tables exist', ['friends_links', 'friends_requests', 'friends_blocks', 'ach_progress', 'ach_choice', 'profile_data'].every(t => !!tbl(t)));
  const log = fs.readFileSync(SRV + '/server.out').toString().replace(/\x1b\[[0-9;]*m/g, '');
  const bad = log.split('\n').filter(l => /Nexus(Friends|Chat|Achievements|Profiles)/.test(l) && /(ERROR|SEVERE|Exception)/.test(l));
  check('server log: no errors from the four new plugins', bad.length === 0, bad.slice(0, 3).join(' || '));
  for (const b of [admin, alice, bob, carol]) b.quit();
  await sleep(1500);
  save('s10');
}

async function verify() {
  const alice = make('Alice'); const bob = make('Bob');
  await Promise.all([alice.ready, bob.ready]); await sleep(3000);
  check('verify: friendship survived the restart', Number(sql(`SELECT COUNT(*) FROM ${tbl('friends_links')}`)) === 2);
  await alice.openWin('friends');
  check('verify: the friend list still shows Bob', !!alice.find(/Bob/));
  await alice.closeWin();
  await alice.openWin('achievements titles');
  check('verify: the earned title is still there', !!alice.find(/First Blood/), alice.slots().map(s => s.name).join('|'));
  await alice.closeWin();
  await bob.openWin('profile Alice');
  check('verify: the profile still shows title, bio and showcase', !!bob.find(/Alice/) && bob.find(/Alice/).lore.join(' ').includes('Slayer') && bob.slots().some(s => s.type === 'diamond_sword') && bob.slots().some(s => /I build big towers/.test(s.lore.join(' '))), JSON.stringify(bob.slots().map(s => s.name)));
  await bob.closeWin();
  alice.quit(); bob.quit(); await sleep(1000);
  save('s10-verify');
}

({ pre, main, verify }[MODE] || main)().then(() => process.exit(0)).catch(e => { console.log('FATAL', e); save('s10-crash'); process.exit(1); });
