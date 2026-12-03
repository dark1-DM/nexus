// node flow.js "open:shop" "click:/Building/" "dump" "say:hello" "cmd:balance" ...
const { make, sleep } = require('./blib');
(async () => {
  const b = make(process.env.BNAME || 'BedExp'); await b.ready; await sleep(2500); b.take();
  for (const step of process.argv.slice(2)) {
    const [k, ...r] = step.split(':'); const v = r.join(':');
    if (k === 'open') console.log('open', v, await b.openWin(v), b.title);
    else if (k === 'click') { const m = v.match(/^\/(.*)\/$/); if (m) await b.clickName(new RegExp(m[1]), 1500); else await b.click(+v, 1500); console.log('clicked', v, '->', b.window == null ? '(closed)' : b.title); }
    else if (k === 'dump') b.dump();
    else if (k === 'say') await b.say(v);
    else if (k === 'cmd') await b.cmd(v);
    else if (k === 'close') await b.closeWin();
    else if (k === 'inv') console.log('inv', (b.inventory || []).filter(Boolean).map(x => x.id + ':' + x.count + ':' + x.name).join(' | '));
    const t = b.take(); if (t) console.log('  chat:', t.replace(/\n/g, ' // ').slice(0, 400));
  }
  b.quit(); await sleep(800); process.exit(0);
})().catch(e => { console.log('ERR', e.message); process.exit(1); });
