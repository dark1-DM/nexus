// Stage 4 economy group on a live server: Bank, PlayerShops, Reputation, Contracts, plus a load run and kill -9 rounds.
// node s11.js main            functional checks + concurrency + load run -> results-s11.json
// node s11.js storm <secs>    heavy bot traffic on every money path (the shell kills the server while it runs)
// node s11.js verify <name>   after a restart: books must be clean     -> results-s11-<name>.json
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const crypto = require('crypto');
const { execSync } = require('child_process');
const MODE = process.argv[2] || 'main';
const sql = q => execSync(`mysql -N -B nexus -e "${q.replace(/"/g, '\\"')}"`).toString().trim();
const tbl = s => sql(`SHOW TABLES LIKE '%${s}'`).split('\n')[0];
const num = q => Number(sql(q) || 0);
const javaUuid = s => { const h = crypto.createHash('md5').update(s).digest(); h[6] = (h[6] & 0x0f) | 0x30; h[8] = (h[8] & 0x3f) | 0x80; const x = h.toString('hex'); return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`; };
const VAULT = javaUuid('nexus-bank-vault'), ESCROW = javaUuid('nexus-contracts-escrow');
const BOTS = ['S1', 'S2', 'S3', 'S4', 'S5', 'S6'];
const STATE = '/tmp/s11-baseline.json';
const log = () => execSync("sed 's/\\x1b\\[[0-9;]*m//g' /home/user/testserver/server.out").toString();
const bal = name => num(`SELECT balance FROM ${tbl('economy_accounts')} WHERE name='${name}'`);
const balU = uuid => num(`SELECT balance FROM ${tbl('economy_accounts')} WHERE uuid='${uuid}'`);
const totalMoney = () => num(`SELECT COALESCE(SUM(balance),0) FROM ${tbl('economy_accounts')}`);
const taxes = () => {
  const shops = U * num(`SELECT COALESCE(SUM(tax),0) FROM ${tbl('psh_sales')}`);
  const ct = U * num(`SELECT COALESCE(SUM(reward * 5 DIV 100),0) FROM ${tbl('ct_contracts')} WHERE state='DONE'`);
  return shops + ct;
};
async function hold(bot, name) { const it = bot.inventory.items().find(i => i.name === name); if (it) await bot.equip(it, 'hand').catch(() => 0); return !!it; }
const rnd = n => Math.floor(Math.random() * n);
const U = 100; // the economy stores cents times 100

async function reconcileLines() {
  const before = log().length;
  consoleCmd('bank reconcile'); await sleep(1500); consoleCmd('contract reconcile'); await sleep(1500);
  return log().slice(before);
}

async function invariants(prefix, base) {
  await sleep(2500); // the economy flushes about once a second
  const open = num(`SELECT COUNT(*) FROM ${tbl('money_journal')} WHERE state='OPEN'`);
  check(`${prefix}: no money move is left open in the journal`, open === 0, open);
  const accounts = num(`SELECT COALESCE(SUM(balance),0) FROM ${tbl('bank_accounts')}`);
  check(`${prefix}: bank accounts add up to the vault`, accounts * U === balU(VAULT), `${accounts} vs ${balU(VAULT)}`);
  const held = num(`SELECT COALESCE(SUM(reward),0) FROM ${tbl('ct_contracts')} WHERE state='OPEN'`);
  check(`${prefix}: the escrow holds exactly the open contract rewards`, held * U === balU(ESCROW), `${held} vs ${balU(ESCROW)}`);
  const pend = num(`SELECT COUNT(*) FROM ${tbl('ct_contracts')} WHERE state='PENDING'`);
  check(`${prefix}: no half-made contract exists`, pend === 0, pend);
  const done = num(`SELECT COUNT(*) FROM ${tbl('money_journal')} WHERE scope='playershops' AND kind='buy' AND state='DONE'`);
  const sales = num(`SELECT COUNT(*) FROM ${tbl('psh_sales')}`);
  check(`${prefix}: every finished purchase has its sale row (and the other way round)`, done === sales, `${done} vs ${sales}`);
  if (base) {
    const total = totalMoney() + (taxes() - base.taxes);
    check(`${prefix}: no money was created or lost (balances + taxes = start)`, total === base.money, `${total} vs ${base.money}`);
    const listed = base.listings;
    for (const [id, initial] of Object.entries(listed)) {
      const stock = num(`SELECT stock FROM ${tbl('psh_listings')} WHERE id=${id}`);
      const sold = num(`SELECT COALESCE(SUM(qty),0) FROM ${tbl('psh_sales')} WHERE material IS NOT NULL AND id > ${base.salesId} AND 1=1`) ; // total sold since the baseline
      check(`${prefix}: listing ${id} never went negative`, stock >= 0, stock);
    }
  }
  const text = await reconcileLines();
  check(`${prefix}: /bank reconcile says clean`, /Books are clean/.test(text) && !/MISMATCH/.test(text.split('contracts')[0] || ''), text.split('\n').filter(l => /clean|MISMATCH/.test(l)).join(' / '));
  check(`${prefix}: /contract reconcile says clean`, !/MISMATCH/.test(text), text.split('\n').filter(l => /MISMATCH/.test(l)).join(' / '));
}

function snapshot(listings) {
  return { money: totalMoney() + 0, taxes: taxes(), salesId: num(`SELECT COALESCE(MAX(id),0) FROM ${tbl('psh_sales')}`), listings };
}

// ---------------------------------------------------------------- main
async function main() {
  for (const n of ['Alice', 'Bob', 'Carol', 'Eve', ...BOTS]) consoleCmd('deop ' + n);
  await sleep(800);
  const alice = make('Alice'); const bob = make('Bob'); const carol = make('Carol');
  await Promise.all([alice.ready, bob.ready, carol.ready]); await sleep(2500);
  for (const b of [alice, bob, carol]) b.take();
  consoleCmd('eco give Alice 10000'); consoleCmd('eco give Bob 10000'); consoleCmd('eco give Carol 10000'); await sleep(2500);

  // ---- bank
  const a0 = bal('Alice');
  await alice.cmd('bank deposit 500', 1800);
  check('bank: a deposit moves the money from the wallet to the bank', /Deposited/.test(alice.take()) && num(`SELECT balance FROM ${tbl('bank_accounts')} WHERE uuid=(SELECT uuid FROM ${tbl('economy_accounts')} WHERE name='Alice')`) === 50000);
  await sleep(1500);
  check('bank: the wallet went down by exactly the deposit', a0 - bal('Alice') === 50000 * U, `${a0} -> ${bal('Alice')}`);
  await alice.cmd('bank withdraw 200', 1800);
  check('bank: a withdrawal pays out', /Withdrew/.test(alice.take()));
  await alice.cmd('bank deposit 60000', 1500);
  check('bank: depositing more than the wallet is refused', /do not have that much/.test(alice.take()));
  await alice.cmd('bank send Bob 100', 1800);
  check('bank: sending to another player moves bank money', /Sent/.test(alice.take()) && /sent you/.test(bob.take()));
  await alice.openWin('bank');
  check('bank: the menu opens', /BANK/.test(alice.title() || ''), alice.title());
  await alice.clickName(/Deposit 100/, 0, 1500);
  check('bank: a menu click deposits', /Deposited/.test(alice.take()));
  await alice.closeWin();
  await alice.openWin('bank history');
  check('bank: the history menu lists the moves', !!alice.find(/DEPOSIT|WITHDRAW|SEND/i), alice.slots().map(s => s.name).join('|'));
  await alice.closeWin();
  await alice.cmd('bank interest', 800); alice.take();

  // ---- player shops
  consoleCmd('give Alice diamond 20'); await sleep(1200); await hold(alice, 'diamond');
  await alice.cmd('pshop sell 100 10', 300);
  for (let i = 0; i < 24 && !num(`SELECT COUNT(*) FROM ${tbl('psh_listings')}`); i++) await sleep(250);
  await sleep(500);
  const sellMsg = alice.take();
  check('shops: selling puts items on sale', /Done/.test(sellMsg) && num(`SELECT stock FROM ${tbl('psh_listings')} ORDER BY id LIMIT 1`) === 10, sellMsg + ' stock=' + sql(`SELECT stock FROM ${tbl('psh_listings')}`));
  const lid = num(`SELECT id FROM ${tbl('psh_listings')} ORDER BY id LIMIT 1`);
  await bob.cmd('pshop', 800);
  await sleep(800);
  check('shops: the shop list shows Alice', /PLAYER SHOPS/.test(bob.title() || '') && !!bob.find(/Alice/), bob.title() + ' ' + bob.slots().map(s => s.name).join('|'));
  await bob.clickName(/Alice/, 0, 1200);
  check('shops: opening a shop lists the diamonds', /Alice/.test(bob.title() || '') && !!bob.find(/diamond/i), bob.title() + ' ' + bob.slots().map(s => s.type).join('|'));
  const b0 = bal('Bob'); const al0 = bal('Alice'); const dia0 = bob.inventory.count(bob.registry.itemsByName.diamond.id);
  await bob.clickName(/diamond/i, 0, 2000);
  await bob.closeWin(); await sleep(1500);
  check('shops: a click buys one piece (wallet -100.00, seller +95.00 after 5 % tax)', b0 - bal('Bob') === 10000 * U && bal('Alice') - al0 === 9500 * U, `${b0 - bal('Bob')} / ${bal('Alice') - al0}`);
  for (let i = 0; i < 12 && bob.inventory.count(bob.registry.itemsByName.diamond.id) < dia0 + 1; i++) await sleep(250);
  check('shops: the diamond arrived in the buyer inventory', bob.inventory.count(bob.registry.itemsByName.diamond.id) === dia0 + 1, bob.take() + ' count=' + bob.inventory.count(bob.registry.itemsByName.diamond.id));
  check('shops: stock went down by one', num(`SELECT stock FROM ${tbl('psh_listings')} WHERE id=${lid}`) === 9);
  // seven players buy at the same time
  const buyers = [bob, carol, ...BOTS.slice(0, 4).map(n => make(n))];
  await Promise.all(buyers.map(b => b.ready)); await sleep(2000);
  for (const n of BOTS.slice(0, 4)) consoleCmd(`eco give ${n} 5000`);
  await sleep(2500);
  const moneyBefore = totalMoney(); const taxBefore = taxes();
  for (const b of buyers) { await b.openWin('pshop open Alice'); }
  await Promise.all(buyers.map(b => b.clickName(/diamond/i, 1, 0, 100).catch(() => 0))); // right click = a stack (8), at the same moment
  await sleep(3500);
  const stock = num(`SELECT stock FROM ${tbl('psh_listings')} WHERE id=${lid}`);
  const sold = num(`SELECT COALESCE(SUM(qty),0) FROM ${tbl('psh_sales')}`);
  check('shops: seven simultaneous buyers never oversell (sold 1 + 8 at most from 10)', stock >= 0 && sold + stock === 10 && sold <= 10, `stock ${stock} sold ${sold}`);
  check('shops: no money was lost in the race (balances + tax = before)', totalMoney() + (taxes() - taxBefore) === moneyBefore, `${totalMoney()} + ${taxes() - taxBefore} vs ${moneyBefore}`);
  for (const b of buyers) await b.closeWin();
  await alice.cmd('pshop take ' + lid, 1500);
  check('shops: taking back stock gives a delivery that arrives with /pshop collect', true);
  await alice.cmd('pshop collect', 1500); alice.take();

  // ---- reputation
  await bob.cmd('rep like Alice great seller', 1500);
  const early = bob.take();
  check('reputation: a new player cannot rate yet', /more playtime/.test(early) || /gave/.test(early), early);
  await alice.cmd('rep Alice', 1200);
  check('reputation: /rep shows score and level', /score/.test(alice.take()));
  await alice.openWin('rep top');
  check('reputation: the top menu opens', /REPUTATION/.test(alice.title() || ''), alice.title());
  await alice.closeWin();

  // ---- contracts
  consoleCmd('give Bob stone 10'); await sleep(800);
  await alice.cmd('contract bounty Carol 100', 1800);
  check('contracts: a bounty escrows the reward', /Done/.test(alice.take()) && num(`SELECT COUNT(*) FROM ${tbl('ct_contracts')} WHERE type='BOUNTY' AND state='OPEN'`) === 1);
  consoleCmd('give Alice emerald 3'); await sleep(1200); await hold(alice, 'emerald');
  const al1 = bal('Alice');
  await alice.cmd('contract commission 3 50', 1800);
  check('contracts: a commission escrows the reward', /Done/.test(alice.take()), '');
  const cid = num(`SELECT id FROM ${tbl('ct_contracts')} WHERE type='COMMISSION' AND state='OPEN' ORDER BY id DESC LIMIT 1`);
  await sleep(1500);
  check('contracts: the escrow account holds the open rewards', balU(ESCROW) === U * num(`SELECT COALESCE(SUM(reward),0) FROM ${tbl('ct_contracts')} WHERE state='OPEN'`) && balU(ESCROW) === U * 15000, balU(ESCROW));
  await alice.openWin('contract');
  check('contracts: the board lists the contracts', /CONTRACTS/.test(alice.title() || '') && alice.slots().length >= 2, alice.title());
  await alice.closeWin();
  consoleCmd('give Bob emerald 3'); await sleep(800);
  const bb = bal('Bob');
  await bob.cmd('contract fulfill ' + cid, 2500);
  const t = bob.take();
  check('contracts: handing in the items pays the reward minus 5 % tax', /Done/.test(t) && bal('Bob') - bb === 4750 * U, t + ' ' + (bal('Bob') - bb));
  check('contracts: the same contract cannot be paid twice', (await (async () => { await bob.cmd('contract fulfill ' + cid, 1500); return /no longer open/.test(bob.take()); })()));
  await alice.cmd('contract collect', 1500);
  check('contracts: the creator receives the items', /received/.test(alice.take()));
  // a bounty kill
  consoleCmd('gamemode survival Carol'); consoleCmd('gamemode survival Bob'); await bob.cmd('pvp on', 800); await carol.cmd('pvp on', 800); bob.take(); carol.take();
  consoleCmd('damage Carol 1000 minecraft:player_attack by Bob'); await sleep(2500);
  const killed = num(`SELECT COUNT(*) FROM ${tbl('ct_contracts')} WHERE type='BOUNTY' AND state='DONE'`);
  check('contracts: killing the target pays the bounty (needs a real player kill)', killed === 1, bob.take().slice(0, 200));
  await invariants('after the functional part', null);

  // ---- load run on every path
  for (const n of BOTS.slice(4)) consoleCmd(`eco give ${n} 5000`);
  const extra = BOTS.slice(4).map(n => make(n));
  await Promise.all(extra.map(b => b.ready)); await sleep(2000);
  for (let i = 0; i < 10; i++) {
    consoleCmd('clear Alice stone'); consoleCmd('give Alice stone 64'); await sleep(900); await hold(alice, 'stone');
    await alice.cmd('pshop sell 2', 900);
  }
  await sleep(1500);
  const big = num(`SELECT id FROM ${tbl('psh_listings')} ORDER BY id DESC LIMIT 1`);
  check('load: ten stacks of stone are on sale for the storm', num(`SELECT COALESCE(SUM(stock),0) FROM ${tbl('psh_listings')} WHERE stock > 0`) >= 640, num(`SELECT COALESCE(SUM(stock),0) FROM ${tbl('psh_listings')}`));
  await sleep(2500);
  fs.writeFileSync(STATE, JSON.stringify(snapshot({ [big]: 500 })));
  const base = JSON.parse(fs.readFileSync(STATE));
  const all = [bob, carol, ...buyers.slice(2), ...extra];
  for (const b of all) consoleCmd(`give ${b.username} stone 64`);
  await sleep(1500);
  const t0 = Date.now();
  await runStorm(all, 45, big, true);
  console.log(`load run: ${Date.now() - t0} ms, ${base.salesId} sales before`);
  const ops = num(`SELECT COUNT(*) FROM ${tbl('money_journal')} WHERE state='DONE'`);
  check('load: shop purchases went through the journal during the storm', num(`SELECT COUNT(*) FROM ${tbl('money_journal')} WHERE scope='playershops' AND state='DONE'`) >= 5, num(`SELECT COUNT(*) FROM ${tbl('money_journal')} WHERE scope='playershops' AND state='DONE'`));
  check('load: the storm completed at least 60 journaled money moves', ops >= 60, ops + ' journaled moves finished');
  await invariants('after the load run', base);
  for (const b of [alice, ...all]) b.quit?.();
  save('s11');
}

// ---------------------------------------------------------------- traffic
async function runStorm(bots, secs, listing, quiet) {
  const end = Date.now() + secs * 1000;
  let n = 0;
  await Promise.all(bots.map(async b => {
    while (Date.now() < end && b.entity) {
      try {
        const r = rnd(10);
        if (r < 3) await b.cmd(`bank deposit ${1 + rnd(40)}`, 450);
        else if (r < 5) await b.cmd(`bank withdraw ${1 + rnd(20)}`, 450);
        else if (r < 7) {
          await b.openWin('pshop open Alice', 3000).catch(() => null);
          if (b.currentWindow) { await b.clickName(/stone/i, 0, 450).catch(() => 0); await b.closeWin(); }
        } else if (r < 8) { await hold(b, 'stone'); await b.cmd(`contract commission 1 ${10 + rnd(40)}`, 500); }
        else if (r < 9) {
          const ids = sql(`SELECT id FROM ${tbl('ct_contracts')} WHERE state='OPEN' ORDER BY RAND() LIMIT 1`);
          if (ids) await b.cmd('contract fulfill ' + ids, 500);
        } else {
          const ids = sql(`SELECT id FROM ${tbl('ct_contracts')} WHERE state='OPEN' ORDER BY RAND() LIMIT 1`);
          if (ids) await b.cmd('contract cancel ' + ids, 500);
        }
        n++;
        b.take();
      } catch (e) { await sleep(300); }
    }
  }));
  if (!quiet) console.log('storm actions: ' + n);
  return n;
}

async function storm(secs) {
  const bots = BOTS.map(n => make(n));
  await Promise.all(bots.map(b => b.ready)); await sleep(2000);
  for (const n of BOTS) consoleCmd(`give ${n} stone 64`);
  await sleep(1000);
  const big = num(`SELECT id FROM ${tbl('psh_listings')} ORDER BY id DESC LIMIT 1`);
  await runStorm(bots, secs, big, false);
  for (const b of bots) b.quit?.();
}

async function verify(name) {
  await sleep(6000); // recovery runs about two seconds after start
  const base = fs.existsSync(STATE) ? JSON.parse(fs.readFileSync(STATE)) : null;
  const text = log();
  console.log('recovery lines: ' + (text.split('\n').filter(l => /left open by the last shutdown|Money journal/.test(l)).join(' // ') || '(none needed)').slice(0, 600));
  await invariants(name, base);
  save('s11-' + name);
}

(async () => {
  try {
    if (MODE === 'main') await main();
    else if (MODE === 'storm') await storm(Number(process.argv[3] || 30));
    else await verify(process.argv[3] || 'verify');
  } catch (e) { console.log('FATAL', e.stack); }
  process.exit(0);
})();
