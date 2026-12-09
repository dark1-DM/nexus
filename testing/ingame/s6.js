// Social plugins on a live server: NexusParty, NexusGuilds, NexusMail, NexusTrade.
// Usage (fresh state, see README): node s6.js            -> plays everything, then stops the server
//                                  (restart the server)   node s6.js verify  -> data survived the restart
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const LOG = '/home/user/testserver/server.out';
const logText = () => fs.readFileSync(LOG).toString().replace(/\x1b\[[0-9;]*m/g, '');
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
const names = (bot) => bot.slots().map(s => s.name).filter(n => n.trim()).join(' | ');
const tp = (who, x, z) => consoleCmd(`execute in minecraft:overworld run minecraft:tp ${who} ${x} -60 ${z}`);

// Click an item of the bot's own inventory while a chest-like window is open (the "bottom inventory").
async function clickOwn(bot, itemName, button = 0, wait = 700) {
  const w = bot.currentWindow;
  if (!w) throw new Error('no window open');
  for (let i = w.inventoryStart; i < w.slots.length; i++) {
    const it = w.slots[i];
    if (it && it.name === itemName) { await bot.click(i, button, 0, wait); return i; }
  }
  throw new Error('own item not found: ' + itemName);
}
async function balance(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }

async function play() {
  const alice = make('Alice'); const bob = make('Bob'); const carol = make('Carol');
  await alice.ready; await bob.ready; await carol.ready; await sleep(2000);
  for (const p of ['Alice', 'Bob', 'Carol']) { consoleCmd(`deop ${p}`); consoleCmd(`clear ${p}`); consoleCmd(`gamemode survival ${p}`); }
  consoleCmd('op Carol');
  consoleCmd('eco set Alice 5000'); consoleCmd('eco set Bob 1000'); consoleCmd('eco set Carol 0');
  tp('Alice', '0.5', '0.5'); tp('Bob', '2.5', '0.5'); tp('Carol', '4.5', '0.5');
  await sleep(2500); [alice, bob, carol].forEach(b => b.take());

  // ================================================================ NexusParty
  await alice.cmd('party create Squad', 1200);
  check('party: create', /Squad/.test(alice.take()));
  await alice.cmd('party invite Bob', 1200);
  check('party: invitation arrives', /invited you to the party/.test(bob.take()));
  await bob.cmd('party accept', 1200);
  check('party: accept joins', /joined the party/.test(alice.take()));
  let w = await alice.openWin('party');
  check('party: menu lists both members', /PARTY/.test(alice.title()) && /Alice/.test(names(alice)) && /Bob/.test(names(alice)), alice.title() + ' :: ' + names(alice));
  // Clicking menu items never moves them.
  const before = names(alice);
  for (const s of alice.slots().slice(0, 6)) await alice.clickWindow(s.slot, 0, 1).catch(() => {});
  await sleep(500);
  check('party: shift-click does not take menu items', alice.inventory.items().length === 0, alice.inventory.items().map(i => i.name).join(','));
  await alice.closeWin();
  await alice.cmd('pc hello squad', 1000);
  check('party: party chat reaches the other member', /hello squad/.test(bob.take()));
  await bob.cmd('party leave', 1200);
  check('party: leave is announced', /left the party/.test(alice.take()));
  await alice.cmd('party disband', 1200);
  alice.take(); bob.take();
  await bob.cmd('party invite Alice', 800);
  check('party: no party means no invites', /not in a party|party/i.test(bob.take()));

  // ================================================================ NexusGuilds
  await alice.cmd('guild create Nexus NX', 1500);
  check('guilds: create', /created/.test(alice.take()));
  await alice.cmd('guild invite Bob', 1200);
  check('guilds: invitation arrives', /invited you to the guild/.test(bob.take()));
  await bob.cmd('guild accept', 1500);
  check('guilds: accept joins', /joined the guild/.test(alice.take()));
  await alice.cmd('guild deposit 500', 1500);
  const deposited = alice.take();
  check('guilds: bank deposit', /Deposited/.test(deposited) && /500/.test(deposited), deposited);
  check('guilds: money left the wallet', (await balance(alice)) === 4500);
  await bob.cmd('guild withdraw 100', 1200);
  check('guilds: a plain member can not withdraw', /rank/.test(bob.take()));
  await alice.openWin('guild');
  check('guilds: menu opens with the guild name', /GUILD/.test(alice.title()) && /Nexus/.test(alice.title()), alice.title());
  await alice.clickName(/Members/i, 0, 900);
  check('guilds: members menu lists Bob', /Bob/.test(names(alice)), names(alice));
  await alice.closeWin();
  await bob.cmd('gc hi guild', 1000);
  check('guilds: guild chat', /hi guild/.test(alice.take()));
  await bob.cmd('guild leave', 1200);
  check('guilds: leave announced', /left the guild/.test(alice.take()));
  await alice.cmd('guild info', 1000); alice.take();

  // ================================================================ NexusMail
  consoleCmd('give Alice diamond 20'); consoleCmd('give Alice emerald 5'); await sleep(1500);
  await alice.cmd('mail send Bob see you at spawn', 1500);
  check('mail: short mail delivered with a notice', /new mail from Alice/.test(bob.take()));
  await bob.openWin('mail');
  check('mail: mailbox menu shows the mail', /MAIL/.test(bob.title()) && /Alice/.test(names(bob)), bob.title() + ' :: ' + names(bob));
  await bob.clickName(/Alice/, 0, 900);
  check('mail: opening a mail shows it', /Mail #/.test(bob.title()) && /Message|From/.test(names(bob)), bob.title() + ' :: ' + names(bob));
  await bob.closeWin();
  // Compose with items and money from the menu.
  await alice.openWin('mail compose Bob');
  check('mail: compose menu opens', /Write a mail/.test(alice.title()), alice.title());
  await alice.clickName(/Message/, 0, 600);
  await sleep(400); alice.chat('a gift for you'); await sleep(900);
  await alice.openWin('mail compose');
  await clickOwn(alice, 'diamond', 0);
  await clickOwn(alice, 'emerald', 1);
  check('mail: attaching by clicking the own inventory keeps the items until sent', count(alice, 'diamond') === 20 && count(alice, 'emerald') === 5);
  const shown = alice.slots().filter(s => s.type === 'diamond' || s.type === 'emerald').length;
  check('mail: attached items are shown in the menu', shown === 2, names(alice));
  await alice.clickName(/^Send$/, 0, 1500);
  check('mail: sending takes the items', count(alice, 'diamond') === 0 && count(alice, 'emerald') === 4, `d=${count(alice, 'diamond')} e=${count(alice, 'emerald')}`);
  // Bob logs out, a mail waits for him, he sees it when he joins and collects the gift.
  await bob.cmd('mail', 1000); await bob.clickName(/GIFT/, 0, 900);
  check('mail: gift view has a collect button', !!bob.find(/Collect the gift/), names(bob));
  await bob.clickName(/Collect the gift/, 0, 1500);
  check('mail: collecting gives the items', count(bob, 'diamond') === 20 && count(bob, 'emerald') === 1, `d=${count(bob, 'diamond')} e=${count(bob, 'emerald')}`);
  await bob.clickName(/Collect|Delete/, 0, 400).catch(() => {});
  await bob.closeWin();
  await bob.cmd('mail claim all', 800);
  check('mail: a gift can only be collected once', count(bob, 'diamond') === 20);
  bob.quit(); await sleep(1500);
  await alice.cmd('mail send Bob you were offline', 1500);
  check('mail: mail to an offline player is accepted', !/not found|unknown/i.test(alice.take()));
  const bob2 = make('Bob'); await bob2.ready; await sleep(5500);
  check('mail: join notice mentions the unread mail', /unread mail/.test(bob2.take()));
  // Block list
  await bob2.cmd('mail block Alice', 1200);
  await alice.cmd('mail send Bob blocked?', 1200);
  check('mail: blocked senders are refused', /doesn't accept mail/.test(alice.take()));
  await bob2.cmd('mail unblock Alice', 1200);

  // ================================================================ NexusTrade
  consoleCmd('clear Alice'); consoleCmd('clear Bob2'); consoleCmd('clear Bob');
  consoleCmd('give Alice gold_ingot 12'); consoleCmd('give Bob iron_ingot 8'); consoleCmd('eco set Alice 300'); consoleCmd('eco set Bob 300');
  await sleep(1500);
  await alice.cmd('trade Bob', 1200);
  check('trade: request arrives', /wants to trade/.test(bob2.take()));
  await bob2.cmd('trade accept', 1500);
  check('trade: both get the window', /TRADE/.test(alice.title() || '') && /TRADE/.test(bob2.title() || ''), `${alice.title()} / ${bob2.title()}`);
  await clickOwn(alice, 'gold_ingot', 0);
  check('trade: offering keeps the items until the end', count(alice, 'gold_ingot') === 12);
  check('trade: the partner sees the offer', !!bob2.find(/gold_ingot/), names(bob2));
  await clickOwn(bob2, 'iron_ingot', 1);
  // Someone clicking the partner's offer does nothing.
  const theirs = bob2.find(/gold_ingot/); await bob2.click(theirs.slot, 0, 1, 500);
  check('trade: partner offer can not be taken', count(bob2, 'gold_ingot') === 0);
  await alice.clickName(/^Accept$/, 0, 600);
  check('trade: one accept alone does nothing', count(alice, 'gold_ingot') === 12 && count(bob2, 'gold_ingot') === 0);
  // A change after accepting resets the accepts.
  await clickOwn(bob2, 'iron_ingot', 1);
  check('trade: changing an offer takes back the other accept', !!alice.find(/^Accept$/) && !alice.find(/You accepted/), names(alice));
  await bob2.clickName(/^Accept$/, 0, 600);
  await alice.clickName(/^Accept$/, 0, 800);
  check('trade: both accepted starts the countdown', /Trading in/.test(alice.slots().map(s => s.lore.join(' ')).join(' ')), alice.slots().filter(s => s.lore.length).map(s => s.lore.join('/')).join(' | '));
  await sleep(4500);
  check('trade: gold went to Bob', count(bob2, 'gold_ingot') === 12 && count(alice, 'gold_ingot') === 0, `bob=${count(bob2, 'gold_ingot')} alice=${count(alice, 'gold_ingot')}`);
  check('trade: iron went to Alice', count(alice, 'iron_ingot') === 2 && count(bob2, 'iron_ingot') === 6, `alice=${count(alice, 'iron_ingot')} bob=${count(bob2, 'iron_ingot')}`);
  check('trade: windows closed after the trade', !alice.currentWindow && !bob2.currentWindow);
  // Money in a trade
  await alice.cmd('trade Bob', 1000); await bob2.cmd('trade accept', 1500);
  await alice.clickName(/Your money/, 0, 600); await sleep(400); alice.chat('75'); await sleep(1200);
  check('trade: money offer through chat', /Your money: \$75\.00/.test(alice.slots().map(s => s.name).join(' | ')), names(alice));
  await alice.clickName(/^Accept$/, 0, 500); await bob2.clickName(/^Accept$/, 0, 500); await sleep(4500);
  check('trade: money moved', (await balance(alice)) === 225 && (await balance(bob2)) === 375);
  // Cancel by closing the window loses nothing.
  await alice.cmd('trade Bob', 1000); await bob2.cmd('trade accept', 1500);
  await clickOwn(bob2, 'iron_ingot', 0);
  await alice.closeWin(); await sleep(900);
  check('trade: closing the window cancels the trade for both', /closed the window/.test(bob2.take()) && !bob2.currentWindow);
  check('trade: nothing lost when cancelled', count(bob2, 'iron_ingot') === 6 && count(alice, 'iron_ingot') === 2);
  await alice.cmd('trade history', 1200);
  check('trade: history shows the trades', /TRADE/.test(alice.title() || '') && /Bob/.test(names(alice)), alice.title() + ' :: ' + names(alice));
  await alice.closeWin();

  // ================================================================ permissions
  await bob2.cmd('mail sendall hello', 800);
  check('permissions: players can not send server announcements', /permission|may not|not allowed/i.test(bob2.take()));
  await bob2.cmd('guild forcedisband Nexus', 800);
  check('permissions: players can not force disband', !/disbanded/.test(bob2.take()));
  consoleCmd('guild info Nexus'); await sleep(800);
  const out = logText();
  check('server log: no errors from the social plugins', !/(NexusParty|NexusGuilds|NexusMail|NexusTrade).*(SEVERE|Exception)/.test(out) && !/Error handling inventory click/.test(out));
  save('s6');
  [alice, bob2, carol].forEach(b => b.quit());
  await sleep(1000);
  consoleCmd('stop'); await sleep(8000);
  process.exit(0);
}

async function verify() {
  const alice = make('Alice'); await alice.ready; await sleep(5500);
  const joinNotice = alice.take();
  await alice.cmd('guild info Nexus', 1200);
  const info = alice.take();
  check('restart: the guild survived with its bank', /Nexus/.test(info) && /500/.test(info), info);
  await alice.cmd('mail list', 1200);
  const list = alice.take();
  check('restart: the mailbox survived', /Mailbox/.test(list), list);
  await alice.cmd('trade history', 1200);
  check('restart: the trade log survived', /TRADE/.test(alice.title() || '') && /Bob/.test(names(alice)), alice.title() + ' :: ' + names(alice));
  save('s6-verify');
  alice.quit(); await sleep(500);
  consoleCmd('stop'); await sleep(6000);
  process.exit(0);
}
(process.argv[2] === 'verify' ? verify : play)().catch(e => { console.log('FATAL', e); try { save('s6-crash'); } catch {} process.exit(1); });
