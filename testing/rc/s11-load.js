// Performance under load on the live server with all 21 Nexus plugins and the external plugins: N bots join and, for a
// few minutes, use Nexus the way busy players do (menus, shop buys, pay, homes, warps, quests, chat, claims, kits)
// while the test samples the main server thread with jstack and reads Paper's tick times.
// Checks: tick time stays healthy, no database or network call ever runs on the main thread, Nexus's share of the
// main thread stays small, nobody is kicked or times out, no errors.
// Run: ./reset.sh && python3 p1-setup.py && ./srv.sh stop && ./srv.sh start && node p1.js [bots] [seconds]
const { make, sleep, consoleCmd } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const { execFileSync } = require('child_process');
const LOG = '/root/testserver/server.out';
const BOTS = Number(process.argv[2] || 40), SECONDS = Number(process.argv[3] || 180);
const logSize = () => fs.statSync(LOG).size;
const logSince = (n) => fs.readFileSync(LOG).subarray(n).toString().replace(/\x1b\[[0-9;]*m/g, '');
async function consoleOut(c, wait = 1500) { const n = logSize(); consoleCmd(c); await sleep(wait); return logSince(n); }
const javaPid = () => fs.readFileSync((process.env.NEXUS_TEST_STATE || '/tmp/nexus-test-state') + '/java.pid', 'utf8').trim();
const NOISE = /\]:\s+at |^\s*at |Caused by|\.\.\. \d+ more|tunnel through proxy|minecraftservices|Services are unavailable|Failed to connect|Geyser|STUN|locale|ViaVersion|Essentials|Skript.*github|api\.github\.com|PlaceholderAPI\] Failed|nightcore|DeluxeMenus\] (Could not setup|Found 'data')|TAB\] .*update|BlueMap.*(update|version)|ExcellentCrates\] Lang|is not supported by|CompletionException|IOException|moved too quickly|moved wrongly|GriefPrevention|Failed to deliver packet|profile properties|Services are unavailable/;

// Paper's /mspt: "Server tick times (avg/min/max) from last 5s, 10s, 1m:" then "◴ a/b/c, a/b/c, a/b/c"
async function mspt() {
  const out = await consoleOut('mspt', 1500);
  const m = out.match(/([\d.]+)\/([\d.]+)\/([\d.]+), ([\d.]+)\/([\d.]+)\/([\d.]+), ([\d.]+)\/([\d.]+)\/([\d.]+)/);
  return m ? { avg5: +m[1], max5: +m[3], avg60: +m[7], max60: +m[9] } : null;
}
async function tps() { const out = await consoleOut('tps', 1500); const m = out.match(/TPS from last 1m, 5m, 15m: \*?([\d.]+)/); return m ? +m[1] : null; }

// Samples the "Server thread" stack with jstack.
function sampleMainThread() {
  let dump;
  try { dump = execFileSync('/usr/lib/jvm/java-25-openjdk-amd64/bin/jstack', [javaPid()], { encoding: 'utf8', timeout: 8000, maxBuffer: 64 << 20 }); } catch (e) { return null; }
  const start = dump.indexOf('"Server thread"'); if (start < 0) return null;
  const end = dump.indexOf('\n\n', start);
  return dump.substring(start, end < 0 ? undefined : end);
}
const DB_FRAME = /at (com\.zaxxer\.hikari|com\.mysql|org\.mariadb|java\.sql\.|org\.h2\.|org\.sqlite|java\.net\.(Socket|http)|sun\.nio\.ch\.(Socket|Net)|java\.net\.http)/;
const NEXUS_FRAME = /at dev\.nexus\./;
// What the main thread was doing in a sample: idle (waiting for the next tick), a plugin (by package), or the server.
const OWNERS = [['nexus', /dev\.nexus\./], ['griefprevention', /me\.ryanhamshire|com\.griefprevention/], ['essentials', /com\.earth2me|net\.essentialsx/],
  ['geyser/floodgate', /org\.geysermc/], ['bluemap', /de\.bluecolored/], ['worldedit/worldguard', /com\.sk89q/], ['mythicmobs', /io\.lumine/],
  ['auraskills', /dev\.aurelium/], ['skript', /ch\.njol|org\.skriptlang/], ['tab', /me\.neznamy/], ['decentholograms', /eu\.decentsoftware/],
  ['excellentcrates', /su\.nightexpress/], ['placeholderapi', /me\.clip/], ['luckperms', /me\.lucko/], ['multiverse', /org\.mvplugins|com\.onarandombox/],
  ['viaversion', /com\.viaversion/], ['deluxemenus', /com\.extendedclip/]];
function owner(sample) {
  const lines = sample.split('\n').filter(l => /^\s+at /.test(l));
  if (/at (jdk\.internal\.misc\.Unsafe\.park|java\.lang\.Thread\.sleep)/.test(lines[0] || '') && /recordTaskExecutionTimeWhileWaiting|waitUntilNextTick|managedBlock/.test(sample)) return 'idle';
  for (const l of lines) for (const [n, re] of OWNERS) if (re.test(l)) return n;
  return 'server';
}

async function player(i, until, stats) {
  const name = 'Load' + String(i).padStart(2, '0');
  const bot = make(name);
  try { await Promise.race([bot.ready, sleep(30000).then(() => { throw new Error('no spawn'); })]); } catch (e) { stats.joinFail++; return; }
  stats.joined++;
  bot.on('kicked', () => stats.kicked++);
  let gone = false;
  bot.on('end', () => { gone = true; if (Date.now() < until) stats.dropped++; });
  await sleep(1500);
  const x = 300 + (i % 8) * 40, z = 300 + Math.floor(i / 8) * 40;
  const act = [
    async () => { await bot.cmd('balance', 300); },
    async () => { await bot.openWin('warps').catch(() => { stats.noMenu++; stats.noMenuBy['warps'] = (stats.noMenuBy['warps'] || 0) + 1; }); await sleep(500); await bot.closeWin(); },
    async () => { await bot.openWin('shop').catch(() => { stats.noMenu++; stats.noMenuBy['shop'] = (stats.noMenuBy['shop'] || 0) + 1; }); const s = bot.find(/Building Blocks/); if (s) await bot.click(s.slot, 0, 0, 500); const st = bot.find(/^Cobblestone x16/); if (st) { await bot.click(st.slot, 0, 0, 500); const buy = bot.find(/^Buy 16$/); if (buy) { await bot.click(buy.slot, 0, 0, 500); stats.buys++; } } await bot.closeWin(); },
    async () => { await bot.cmd(`pay Load${String((i + 1) % BOTS).padStart(2, '0')} 1`, 300); stats.pays++; },
    async () => { await bot.cmd(`sethome h${i % 3}`, 300); await bot.cmd(`home h${i % 3}`, 400); },
    async () => { await bot.openWin('quests').catch(() => { stats.noMenu++; stats.noMenuBy['quests'] = (stats.noMenuBy['quests'] || 0) + 1; }); await sleep(400); await bot.closeWin(); },
    async () => { await bot.openWin('homes').catch(() => { stats.noMenu++; stats.noMenuBy['homes'] = (stats.noMenuBy['homes'] || 0) + 1; }); await sleep(400); await bot.closeWin(); },
    async () => { bot.chat(`hello from ${name} ${Date.now() % 1000}`); await sleep(300); },
    async () => { await bot.cmd('kit daily', 300); },
    async () => { await bot.openWin('ah').catch(() => { stats.noMenu++; stats.noMenuBy['ah'] = (stats.noMenuBy['ah'] || 0) + 1; }); await sleep(400); await bot.closeWin(); },
    async () => { await bot.cmd('baltop', 300); },
    async () => { await bot.cmd('friends', 300); },
    async () => { await bot.cmd('bank', 300); },
    async () => { await bot.cmd('profile', 300); },
    async () => { await bot.cmd('achievements', 300); },
    async () => { await bot.cmd('party list', 300); },
    async () => { await bot.cmd('mail', 300); },
    async () => { bot.setControlState('forward', true); await sleep(800); bot.setControlState('forward', false); },
  ];
  consoleCmd(`eco set ${name} 1000`);
  consoleCmd(`execute in minecraft:overworld run forceload add ${x} ${z}`); await sleep(300);
  consoleCmd(`execute in minecraft:overworld run fill ${x-3} 119 ${z-3} ${x+3} 119 ${z+3} stone`); await sleep(300);
  consoleCmd(`execute in minecraft:overworld run minecraft:tp ${name} ${x}.5 120 ${z}.5`); await sleep(1000);
  await bot.cmd('claim', 600);
  while (Date.now() < until && !gone) {
    try { await act[Math.floor(Math.random() * act.length)](); stats.actions++; } catch (e) { stats.actionErrors++; }
    await sleep(400 + Math.random() * 600);
  }
  bot.quit();
}

(async () => {
  const n0 = logSize();
  await sleep(5000);
  const idle = await mspt();
  console.log('idle mspt', idle);
  const stats = { joined: 0, joinFail: 0, kicked: 0, dropped: 0, actions: 0, actionErrors: 0, noMenu: 0, noMenuBy: {}, buys: 0, pays: 0 };
  const until = Date.now() + 60000 + SECONDS * 1000;
  const players = [];
  for (let i = 0; i < BOTS; i++) { players.push(player(i, until, stats)); await sleep(700); }
  await sleep(10000);
  console.log('joined', stats.joined, 'of', BOTS);
  // sample the main thread while everyone is busy
  const samples = []; const msptSeen = []; const tpsSeen = [];
  const sampleUntil = Date.now() + (SECONDS - 20) * 1000;
  let nextTick = Date.now(); const sampleStart = Date.now();
  while (Date.now() < sampleUntil) {
    const s = sampleMainThread(); if (s) samples.push(s);
    if (Date.now() >= nextTick) { const m = await mspt(); if (m) msptSeen.push(m); const t = await tps(); if (t && Date.now() > sampleStart + 60000) tpsSeen.push(t); nextTick = Date.now() + 15000; console.log('  mspt', JSON.stringify(m), 'tps', t, 'actions', stats.actions); }
    await sleep(250);
  }
  await Promise.all(players);
  await sleep(2000);

  const owners = {}; for (const smp of samples) { const o = owner(smp); owners[o] = (owners[o] || 0) + 1; }
  const dbOnMain = samples.filter(s => DB_FRAME.test(s));
  const nexusOnMain = samples.filter(s => NEXUS_FRAME.test(s));
  const worstAvg = Math.max(...msptSeen.map(m => m.avg5)), worstMax = Math.max(...msptSeen.map(m => m.max5));
  const minTps = Math.min(...tpsSeen);
  const result = { bots: BOTS, seconds: SECONDS, idle, owners, msptSeen, tpsSeen, samples: samples.length, dbOnMain: dbOnMain.length, nexusOnMain: nexusOnMain.length, stats };
  fs.writeFileSync('s11-perf-result.json', JSON.stringify(result, null, 1));
  if (dbOnMain.length) fs.writeFileSync('s11-perf-db-on-main.txt', dbOnMain.join('\n\n----\n\n'));
  fs.writeFileSync('s11-perf-samples.txt', samples.join('\n\n----\n\n'));
  if (nexusOnMain.length) fs.writeFileSync('s11-perf-nexus-on-main.txt', nexusOnMain.join('\n\n----\n\n'));
  console.log(JSON.stringify({ ...result, msptSeen: undefined }, null, 1));

  check(`load: all ${BOTS} players joined and none were kicked or dropped`, stats.joined === BOTS && stats.kicked === 0 && stats.dropped === 0 && stats.joinFail === 0, JSON.stringify(stats));
  check('load: players did a lot (actions, shop buys, payments)', stats.actions > BOTS * 50 && stats.buys > 0 && stats.pays > 0, JSON.stringify(stats));
  check('load: every menu opened (no timeouts)', stats.noMenu === 0, stats.noMenu);
  check('load: average tick time stays under the 50 ms a tick may take at 20 TPS', worstAvg < 50, JSON.stringify(msptSeen));
  check('load: TPS (1-minute average, after the join wave) stays at 19.5 or more', minTps >= 19.5, JSON.stringify(tpsSeen));
  check('load: main thread sampled often enough', samples.length >= 200, samples.length);
  check('load: no database or network call ever seen on the main thread', dbOnMain.length === 0, dbOnMain[0] ? dbOnMain[0].split('\n').filter(l => DB_FRAME.test(l) || NEXUS_FRAME.test(l)).slice(0, 6).join(' / ') : '');
  check('load: Nexus code is on the main thread in under 10% of samples', nexusOnMain.length / samples.length < 0.10, `${nexusOnMain.length}/${samples.length}`);
  const errors = logSince(n0).split('\n').filter(l => /(ERROR|SEVERE|WARN)\]/.test(l) && !NOISE.test(l));
  check('load: no errors or warnings from Nexus', errors.length === 0, errors.slice(0, 6).join(' / '));
  save('performance');
  await sleep(500);
  process.exit(0);
})();
