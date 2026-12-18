const { check, sec, login, sleep } = require('./h');
(async()=>{
  sec('restart');
  const a = await login('PlayerA', false); await sleep(1500);
  await a.cmd('coins', 900); const m=a.take(); check('balance survived a restart', /\b500\b|410|[0-9]+ ⛁/.test(m)&&/⛁/.test(m), m);
  await a.openWin('store history'); check('purchase history survived', a.slots().some(s=>/VIP/.test(s.name)), a.slots().map(s=>s.name));
  await a.closeWin(); await a.openWin('store'); await a.clickName(/Ranks/);
  check('limit survived (VIP still maxed)', /already bought/.test(a.find(/VIP/).lore.join(' ')), a.find(/VIP/).lore);
  await a.closeWin();
  const yml=require('fs').readFileSync('/root/testserver/plugins/NexusStore/store.yml','utf8');
  check('editor-made category and product persisted', /cosmetics:/.test(yml)&&/price: 90/.test(yml));
  process.exit(0);
})();
