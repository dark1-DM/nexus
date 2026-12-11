const mineflayer = require('mineflayer');
const fs = require('fs');
const FIFO = process.env.NEXUS_FIFO || '/home/user/testserver/in.fifo';
const sleep = ms => new Promise(r => setTimeout(r, ms));
function plain(x) {
  if (x == null) return '';
  if (typeof x === 'string') { try { return plain(JSON.parse(x)); } catch { return x; } }
  if (Array.isArray(x)) return x.map(plain).join('');
  if (typeof x === 'object') {
    if (x.type === 'compound' || x.type === 'list' || x.type === 'string') return plain(x.value);
    if (x.value !== undefined && x.type) return plain(x.value);
    let s = '';
    if (x.text !== undefined) s += plain(x.text);
    if (x[''] !== undefined) s += plain(x['']);
    if (x.translate !== undefined) s += plain(x.translate);
    if (x.extra) s += plain(x.extra);
    return s;
  }
  return String(x);
}
function itemName(it) {
  if (!it) return '';
  const c = it.components?.find?.(c => c.type === 'custom_name' || c.type === 'item_name');
  if (c) return plain(c.data);
  return it.customName ? plain(it.customName) : it.name;
}
function itemLore(it) {
  if (!it) return [];
  const c = it.components?.find?.(c => c.type === 'lore');
  if (c) return (c.data || []).map(plain);
  return (it.customLore || []).map(plain);
}
function consoleCmd(c) { fs.writeFileSync(FIFO, c + '\n'); }
function make(name, port = 25599) {
  const bot = mineflayer.createBot({ host: '127.0.0.1', port, username: name, version: '26.1', auth: 'offline' });
  const w = bot._client.write.bind(bot._client);
  bot._client.write = (n, p) => { const r = w(n, p); if (n === 'position' || n === 'position_look') w('tick_end', {}); return r; };
  bot.msgs = [];
  bot.on('messagestr', (m, pos) => { bot.msgs.push(m); if (process.env.V) console.log(`  [${name}] ${m}`); });
  bot.on('actionBar', j => { const m = plain(j?.json ?? j); bot.msgs.push('AB:' + m); });
  bot._client.on('action_bar', p => bot.msgs.push('AB:' + plain(p.text)));
  // Servers with a custom chat renderer put the finished line in unsignedChatContent; mineflayer only shows plainMessage.
  bot._client.on('player_chat', p => { if (p.unsignedChatContent) bot.msgs.push(plain(p.unsignedChatContent)); });
  bot._client.on('set_title_text', p => bot.msgs.push('TITLE:' + plain(p.text)));
  bot._client.on('set_title_subtitle', p => bot.msgs.push('SUB:' + plain(p.text)));
  bot.on('kicked', r => console.log(`KICKED ${name}: ${plain(r)}`));
  bot.on('error', e => console.log(`ERR ${name}: ${e.message}`));
  bot.ready = new Promise(res => bot.once('spawn', res));
  bot.take = () => { const m = bot.msgs.join('\n'); bot.msgs = []; return m; };
  bot.cmd = async (c, wait = 700) => { bot.chat('/' + c); await sleep(wait); };
  bot.win = null;
  bot.on('windowOpen', w => { bot.win = w; });
  bot.on('windowClose', () => { bot.win = null; });
  bot.openWin = async (c, timeout = 4000) => {
    bot.win = null;
    const p = new Promise((res, rej) => { const t = setTimeout(() => rej(new Error('no window for /' + c)), timeout); bot.once('windowOpen', w => { clearTimeout(t); res(w); }); });
    bot.chat('/' + c);
    const w = await p; await sleep(400); return w;
  };
  bot.title = () => bot.win ? plain(bot.win.title) : null;
  bot.slots = () => { const w = bot.currentWindow; if (!w) return []; const out = []; for (let i = 0; i < w.inventoryStart; i++) { const it = w.slots[i]; if (it) out.push({ slot: i, type: it.name, count: it.count, name: itemName(it), lore: itemLore(it) }); } return out; };
  bot.find = (re) => bot.slots().find(s => re.test(s.name) || re.test(s.type));
  bot.click = async (slot, button = 0, mode = 0, wait = 600) => {
    const before = bot.currentWindow;
    await bot.clickWindow(slot, button, mode).catch(e => console.log('click err', e.message));
    await sleep(wait);
  };
  bot.clickName = async (re, button = 0, wait = 600) => {
    const s = bot.find(re); if (!s) throw new Error('no slot matching ' + re + ' in "' + bot.title() + '": ' + bot.slots().map(x => x.name).join(' | '));
    await bot.click(s.slot, button, 0, wait); return s;
  };
  bot.dump = () => { console.log(`== ${bot.title()} ==`); for (const s of bot.slots()) if (s.type !== 'black_stained_glass_pane' && s.type !== 'gray_stained_glass_pane') console.log(`  ${s.slot}: ${s.type} x${s.count} "${s.name}" ${s.lore.length ? '| ' + s.lore.join(' / ') : ''}`); };
  bot.closeWin = async () => { if (bot.currentWindow) bot.closeWindow(bot.currentWindow); await sleep(300); };
  return bot;
}
module.exports = { make, sleep, consoleCmd, plain, itemName };
