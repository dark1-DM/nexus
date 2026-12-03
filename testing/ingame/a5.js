// NexusEconomy as the server's economy (provider: nexus) next to EssentialsX: Vault routing, Essentials balance
// import, ranking. Needs a restart with "provider: nexus" in plugins/NexusEconomy/config.yml first (see README).
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const LOG = '/home/user/testserver/server.out';
const ESS = '/home/user/testserver/plugins/Essentials/userdata';
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1200) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
async function bal(bot) { bot.take(); await bot.cmd('balance', 900); const m = bot.take().match(/\$([\d,\.]+)/); return m ? parseFloat(m[1].replace(/,/g, '')) : NaN; }
const count = (bot, name) => bot.inventory.items().filter(i => i.name === name).reduce((a, i) => a + i.count, 0);
function essMoney(name) {
  for (const f of fs.readdirSync(ESS)) {
    const t = fs.readFileSync(`${ESS}/${f}`, 'utf8');
    if (new RegExp(`last-account-name: ${name}\\b`).test(t)) { const m = t.match(/^money: '?([\d.]+)'?/m); return m ? parseFloat(m[1]) : NaN; }
  }
  return NaN;
}

(async () => {
  const bot = make('Tester'); const rival = make('Rival'); await bot.ready; await rival.ready; await sleep(1500);
  consoleCmd('op Tester'); consoleCmd('clear Tester');
  consoleCmd('execute in minecraft:overworld run minecraft:tp Tester 200.5 -60 200.5'); await sleep(1500); bot.take();
  let out = await consoleOut('eco status');
  check('nexus mode: /eco status shows NexusEconomy as the Vault economy', /NexusEconomy/.test(out) && /mode: nexus|nexus/i.test(out), out.trim().split('\n').slice(-6).join(' / '));
  const essTester = essMoney('Tester'), essRival = essMoney('Rival');
  console.log('   Essentials balances: Tester', essTester, 'Rival', essRival);
  check('nexus mode: (setup) Essentials balances on disk', essTester > 0 && essRival > 0, `${essTester} ${essRival}`);
  out = await consoleOut('eco import essentials', 3000);
  check('nexus mode: /eco import essentials', /Imported [1-9]\d* balances from EssentialsX/.test(out), out.trim().split('\n').slice(-2).join(' / '));
  check('nexus mode: imported balance equals the Essentials balance', await bal(bot) === essTester && await bal(rival) === essRival, `${essTester} / ${essRival}`);
  out = await consoleOut('eco import essentials', 3000);
  check('nexus mode: importing again skips balances that changed in NexusEconomy', /skipped [1-9]/.test(out) || /Imported 0/.test(out), out.trim().split('\n').slice(-1)[0]);

  // Another plugin (NexusShop) going through Vault now uses NexusEconomy balances.
  const before = await bal(bot);
  await bot.openWin('shop'); await bot.clickName(/Ores/); await bot.clickName(/^Diamond x1$/); await bot.clickName(/^Buy 1$/, 0, 1200); await bot.closeWin();
  const after = await bal(bot);
  check('nexus mode: shop purchase through Vault charges the NexusEconomy balance', count(bot, 'diamond') === 1 && before - after === 250, `${before} -> ${after}`);
  check('nexus mode: the Essentials balance file is not touched', essMoney('Tester') === essTester, essMoney('Tester'));
  bot.take(); await bot.cmd('baltop', 900); out = bot.take();
  check('nexus mode: /baltop ranks players', /#1/.test(out) && /Tester|Rival/.test(out), out);
  await bot.cmd('eco history 1', 1500); out = bot.take();
  check('nexus mode: history shows the import and the shop purchase', /Import/i.test(out) && /250/.test(out), out);
  out = await consoleOut('papi parse Tester %nexus_economy_rank% %nexus_economy_provider% %nexus_economy_top_1_name%');
  check('nexus mode: rank placeholders', /NexusEconomy/.test(out) && /(Tester|Rival)/.test(out.split('\n').slice(-2).join(' ')), out.trim().split('\n').slice(-1)[0]);
  // Staff account menu: give money from the GUI flow is covered by unit tests; here check the admin command.
  out = await consoleOut('eco give Rival 1.5k');
  check('nexus mode: /eco give with k suffix', await bal(rival) === essRival + 1500, out.trim().split('\n').slice(-1)[0]);

  save('nexus-economy'); bot.quit(); rival.quit(); setTimeout(() => process.exit(0), 500);
})().catch(e => { console.log('CRASH', e.stack); save('nexus-economy'); process.exit(1); });
setTimeout(() => { console.log('TIMEOUT'); save('nexus-economy'); process.exit(3); }, 200000);
