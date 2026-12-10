// Two real servers (alpha :25599, beta :25600) on one MariaDB: Network, ledger and Guilds sync.
// Usage: node s8.js  (both servers running with the Stage 1 jars); writes results-multi-s8.json
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const FIFO2 = '/home/user/testserver2/in.fifo';
const c2 = c => fs.writeFileSync(FIFO2, c + '\n');
const log2 = () => fs.readFileSync('/home/user/testserver2/server.out').toString().replace(/\x1b\[[0-9;]*m/g, '');
const log1 = () => fs.readFileSync('/home/user/testserver/server.out').toString().replace(/\x1b\[[0-9;]*m/g, '');
async function balance(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }

async function main() {
  const alice = make('Alice', 25599); const bob = make('Bob', 25600);
  await alice.ready; await bob.ready; await sleep(2500);
  consoleCmd('op Alice'); c2('op Bob'); consoleCmd('difficulty peaceful'); c2('difficulty peaceful'); await sleep(500);

  // ---- registry
  await alice.cmd('network list', 1800);
  const la = alice.take();
  check('multi: alpha sees both servers online', /alpha/.test(la) && /beta/.test(la) && !/offline/.test(la), la);
  await bob.cmd('network list', 1800);
  const lb = bob.take();
  check('multi: beta sees both servers online', /alpha/.test(lb) && /beta/.test(lb) && !/offline/.test(lb), lb);

  // ---- presence
  await alice.cmd('network find Bob', 1800);
  const f = alice.take();
  check('multi: alpha finds Bob on beta', /Bob.*beta/.test(f), f);
  await bob.cmd('network find Alice', 1800);
  const f2 = bob.take();
  check('multi: beta finds Alice on alpha', /Alice.*alpha/.test(f2), f2);

  // ---- bus: broadcast from alpha reaches the player on beta
  bob.take();
  await alice.cmd('network broadcast hello-from-alpha', 1000);
  await sleep(4000);
  const bb = bob.take();
  check('multi: a broadcast sent on alpha is shown to the player on beta', /hello-from-alpha/.test(bb), bb);

  // ---- maintenance on the other server
  await alice.cmd('network maintenance on beta', 1500);
  await sleep(3500);
  const late = make('Late', 25600); let kicked = '';
  late.on('kicked', r => { kicked = JSON.stringify(r); });
  await sleep(4000);
  check('multi: maintenance switched on beta from alpha refuses a login on beta', /maintenance/i.test(kicked) || /Late.*(maintenance|disconnect)/i.test(log2()), kicked);
  await alice.cmd('network maintenance off beta', 1500);
  await sleep(3000);

  // ---- money: both servers move money between the same two accounts at once
  consoleCmd('eco set Alice 1000'); c2('eco set Bob 1000'); await sleep(2500);
  const a0 = await balance(alice); const b0 = await balance(bob);
  check('multi: both servers see the same starting balances', a0 === 1000 && b0 === 1000, `${a0} ${b0}`);
  alice.take(); bob.take();
  for (let i = 0; i < 30; i++) { alice.chat('/pay Bob 3'); bob.chat('/pay Alice 2'); await sleep(120); }
  await sleep(5000);
  const a1 = await balance(alice); const b1 = await balance(bob);
  // 30 x 3 from Alice to Bob, 30 x 2 from Bob to Alice: Alice 1000-90+60 = 970, Bob 1030
  check('multi: no money created or lost across servers (sum stays 2000)', Math.abs(a1 + b1 - 2000) < 0.01, `${a1} + ${b1}`);
  check('multi: the balances are exactly what the payments add up to (970 / 1030)', a1 === 970 && b1 === 1030, `${a1} ${b1}`);

  // ---- guilds across servers
  alice.take(); bob.take();
  await alice.cmd('guild create Knights KN', 2000);
  await sleep(4000);
  await bob.cmd('guild list', 1800);
  const gl = bob.take();
  check('multi: a guild created on alpha shows up on beta', /Knights/.test(gl), gl);

  const err = [log1(), log2()].join('\n').split('\n').filter(l => /(ERROR|SEVERE)/.test(l) && /Nexus/.test(l) && !/minecraftservices|authlib/.test(l));
  check('multi: no errors from Nexus plugins in either server log', err.length === 0, err.slice(0, 3).join(' || '));
  save('multi-s8');
  process.exit(0);
}
main().catch(e => { console.log('FATAL', e); try { save('multi-s8-crash'); } catch {} process.exit(1); });
