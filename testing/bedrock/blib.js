// A scripted Bedrock client (bedrock-protocol) that joins through Geyser and drives Nexus menus the way a Bedrock
// player does: chest menus arrive as Bedrock containers, clicks go out as item stack requests (Geyser turns them into
// Java clicks).
const bedrock = require('bedrock-protocol');
const VERSION = process.env.BEDROCK_VERSION || '1.26.60';
const sleep = (ms) => new Promise(r => setTimeout(r, ms));
const strip = (s) => String(s || '').replace(/§./g, '');

function make(username, port = 19132) {
  const c = bedrock.createClient({ host: '127.0.0.1', port, username, offline: true, raknetBackend: 'raknet-native', skipPing: true, connectTimeout: 20000, version: VERSION });
  const b = { client: c, chat: [], window: null, title: '', items: {}, lastTitle: '', pos: null, forms: [], kicked: null, requestId: -1 };
  b.ready = new Promise((res, rej) => { c.once('spawn', res); c.once('kick', p => rej(new Error('kicked: ' + JSON.stringify(p)))); setTimeout(() => rej(new Error('no spawn')), 40000); });
  c.on('text', p => { const m = strip(p.message); if (!/Mana$/.test(m.trim())) b.chat.push(m); });
  c.on('block_entity_data', p => { const n = p.nbt && p.nbt.value && p.nbt.value.CustomName; if (n) b.lastTitle = strip(n.value); });
  c.on('container_open', p => { b.opens = (b.opens || 0) + 1; b.window = p.window_id; b.windowType = p.window_type; b.title = b.lastTitle; b.items = {}; });
  // A real client answers a server-side close with its own close; Geyser waits for that before opening the next menu.
  c.on('container_close', p => {
    if (p.server) c.queue('container_close', { window_id: p.window_id, window_type: p.window_type, server: false });
    if (p.window_id === b.window) { b.window = null; b.title = ''; b.items = {}; }
  });
  const read = (it) => {
    if (!it || it.network_id === 0) return null;
    const d = it.extra && it.extra.nbt && it.extra.nbt.nbt && it.extra.nbt.nbt.value && it.extra.nbt.nbt.value.display;
    const name = d && d.value.Name ? strip(d.value.Name.value) : '';
    const lore = d && d.value.Lore ? d.value.Lore.value.value.map(strip) : [];
    return { id: it.network_id, count: it.count, stack: it.stack_id, name, lore };
  };
  c.on('inventory_content', p => {
    if (p.window_id === 'inventory') { b.inventory = p.input.map(read); return; }
    if (b.window != null && (p.window_id === b.window || p.window_id === 'first')) { b.items = {}; p.input.forEach((it, i) => { const r = read(it); if (r) b.items[i] = r; }); }
  });
  c.on('inventory_slot', p => {
    if (p.window_id === 'inventory') { if (b.inventory) b.inventory[p.slot] = read(p.item); return; }
    if (b.window != null && (p.window_id === b.window || p.window_id === 'first')) { const r = read(p.item); if (r) b.items[p.slot] = r; else delete b.items[p.slot]; }
  });
  c.on('move_player', p => { if (String(p.runtime_id) === String(c.entityId || c.startGameData && c.startGameData.runtime_entity_id)) b.pos = p.position; });
  c.on('start_game', p => { b.pos = p.player_position; });
  c.on('modal_form_request', p => { let d = {}; try { d = JSON.parse(p.data); } catch (e) { } b.forms.push({ id: p.form_id, ...d }); });
  c.on('kick', p => { b.kicked = p; });
  b.take = () => { const t = b.chat.join('\n'); b.chat = []; return t; };
  b.cmd = async (command, wait = 1200) => {
    c.queue('command_request', { command: '/' + command, origin: { type: 'player', uuid: '', request_id: '', player_entity_id: 0n }, internal: false, version: '52' });
    await sleep(wait);
  };
  b.openWin = async (command, timeout = 5000) => {
    // Geyser may refill an open container in place (same window id) instead of opening a new one; from a closed
    // state it must open a new container.
    const wasOpen = b.window != null, opens = b.opens || 0;
    b.items = {};
    await b.cmd(command, 0);
    const end = Date.now() + timeout;
    while (Date.now() < end && (b.window == null || (!wasOpen && (b.opens || 0) === opens) || !Object.keys(b.items).length)) await sleep(100);
    await sleep(400);
    return b.window != null && Object.keys(b.items).length > 0;
  };
  b.find = (re) => { for (const [slot, it] of Object.entries(b.items)) if (re.test(it.name)) return { slot: +slot, ...it }; return null; };
  // A left click on a menu button, as the Bedrock UI sends it: take the stack onto the cursor.
  b.click = async (slot, wait = 1000) => {
    const it = b.items[slot]; if (!it) throw new Error('nothing in slot ' + slot);
    const req = b.requestId; b.requestId -= 2;
    c.queue('item_stack_request', { requests: [{ request_id: req, actions: [{ type_id: 'take', legacy_type_id: 0, count: it.count,
      source: { slot_type: { container_id: 'container', dynamic_container_id: undefined }, slot, stack_id: it.stack },
      destination: { slot_type: { container_id: 'cursor', dynamic_container_id: undefined }, slot: 0, stack_id: 0 } }], custom_names: [], cause: 'chat_public' }] });
    await sleep(wait);
  };
  b.clickName = async (re, wait) => { const s = b.find(re); if (!s) throw new Error('no item matching ' + re + ' in "' + b.title + '": ' + Object.values(b.items).map(x => x.name).filter(Boolean).join(' | ')); await b.click(s.slot, wait); };
  b.closeWin = async () => {
    if (b.window != null) c.queue('container_close', { window_id: b.window, window_type: b.windowType || 'container', server: false });
    const end = Date.now() + 3000;
    while (Date.now() < end && b.window != null) await sleep(100);
    b.window = null; b.title = ''; b.items = {};
    await sleep(400);
  };
  b.say = async (message, wait = 1200) => { c.queue('text', { needs_translation: false, category: 'authored', type: 'chat', source_name: username, message, xuid: '', platform_chat_id: '', has_filtered_message: false }); await sleep(wait); };
  b.dump = () => console.log(`== ${b.title} ==\n` + Object.entries(b.items).filter(([s, x]) => x.name && !/Unusable inventory space/.test(x.name)).map(([s, x]) => `  ${s}: ${x.name}${x.lore.length ? ' | ' + x.lore.join(' / ') : ''}`).join('\n'));
  // Native Bedrock forms (Floodgate): the latest one shown, its title/buttons in plain text, and answers to it.
  b.form = () => b.forms[b.forms.length - 1] || null;
  b.formTitle = () => strip((b.form() || {}).title);
  b.buttons = () => ((b.form() || {}).buttons || []).map(x => strip(x.text));
  b.waitForm = async (n0, ms = 5000) => { const end = Date.now() + ms; while (Date.now() < end && b.forms.length <= n0) await sleep(100); await sleep(300); return b.forms.length > n0; };
  b.answer = async (data, wait = 1200) => { const f = b.form(); c.queue('modal_form_response', { form_id: f.id, has_response_data: data !== null, data: data === null ? undefined : JSON.stringify(data), has_cancel_reason: data === null, cancel_reason: data === null ? 'closed' : undefined }); await sleep(wait); };
  b.pressButton = async (re, wait) => { const i = b.buttons().findIndex(t => re.test(t)); if (i < 0) throw new Error('no button ' + re + ' in "' + b.formTitle() + '": ' + b.buttons().join(' | ')); await b.answer(i, wait); };
  b.names = () => Object.values(b.items).map(x => x.name).filter(Boolean);
  b.quit = () => { try { c.disconnect(); } catch (e) { } };
  process.on('exit', b.quit);
  return b;
}
module.exports = { make, sleep, strip };
