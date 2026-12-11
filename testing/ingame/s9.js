// Stage 2 plugins on a live server: Moderation, AntiExploit, Analytics.
// Usage: node s9.js           (fresh server with the Stage 2 jars; writes results-s9.json)
//        node s9.js verify    (after a restart of the same server; writes results-s9-verify.json)
const { make, sleep, consoleCmd, plain } = require('./lib');
const { check, save } = require('./t');
const fs = require('fs');
const { execSync } = require('child_process');
const SRV = '/home/user/testserver';
const notes = [];
const logText = () => fs.readFileSync(SRV + '/server.out').toString().replace(/\x1b\[[0-9;]*m/g, '');
const sql = q => execSync(`mysql -N -B nexus -e "${q.replace(/"/g, '\\"')}"`).toString().trim();
const tbl = s => sql(`SHOW TABLES LIKE '%${s}'`).split('\n')[0];
const VERIFY = process.argv[2] === 'verify';

function watchKick(bot) { bot.kickText = ''; bot.on('kicked', r => { bot.kickText = plain(r); }); bot.on('end', () => { bot.ended = true; }); return bot; }

async function main() {
  if (VERIFY) return verify();
  // test settings: fast samples, low item cap
  const acfg = SRV + '/plugins/NexusAnalytics/config.yml';
  fs.writeFileSync(acfg, fs.readFileSync(acfg).toString().replace(/sample-seconds: \d+/, 'sample-seconds: 10'));
  const xcfg = SRV + '/plugins/NexusAntiExploit/config.yml';
  fs.writeFileSync(xcfg, fs.readFileSync(xcfg).toString().replace(/items: 400/, 'items: 20'));

  const admin = make('Admin');
  await admin.ready; await sleep(2500);
  consoleCmd('op Admin'); consoleCmd('gamemode survival Admin'); await sleep(800);
  await admin.cmd('analytics reload', 1500); await admin.cmd('antiexploit reload', 1500);
  admin.take();

  // ============================================================ Moderation
  const victim = watchKick(make('Victim'));
  await victim.ready; await sleep(2000); victim.take(); admin.take();
  await admin.cmd('mod warn Victim being rude', 1200);
  check('moderation: warn is stored and the player is told', /saved/.test(admin.take()) && /warned/i.test(victim.take()));
  await admin.openWin('history Victim');
  check('moderation: history menu opens for that player with the warning', /Victim/.test(admin.title()) && !!admin.find(/Warning/), admin.title() + ' ' + admin.slots().map(s => s.name).join('|'));
  await admin.closeWin();

  await admin.cmd('mod mute Victim spamming', 1200); admin.take(); victim.take();
  victim.chat('hello from victim'); await sleep(1200);
  const vmsg = victim.take(); const amsg = admin.take();
  check('moderation: a muted player is told and nobody hears them', /You are muted/.test(vmsg) && !/hello from victim/.test(amsg), vmsg + ' // ' + amsg);
  victim.chat('/msg Admin hidden whisper'); await sleep(1200);
  check('moderation: blocked commands are refused while muted', /You are muted/.test(victim.take()));
  await admin.cmd('mod unmute Victim', 1200); admin.take(); victim.take();
  victim.chat('free now'); await sleep(1200);
  check('moderation: after the unmute chat works again', /free now/.test(admin.take()));

  await admin.cmd('mod clearwarns Victim', 1200);
  for (let i = 1; i <= 3; i++) await admin.cmd('mod warn Victim warning ' + i, 800);
  await sleep(800);
  check('moderation: the third warning mutes automatically', /muted/i.test(victim.take()));
  await admin.cmd('mod unmute Victim', 1200); admin.take();

  await victim.cmd('report Admin testing the report command', 1200);
  check('moderation: a report is filed and staff are alerted', /report about Admin/.test(victim.take()) && /Report #\d+/.test(admin.take()));
  await admin.openWin('reports');
  check('moderation: the report list opens with the report', /Reports/.test(admin.title()) && !!admin.find(/Report #/), admin.title());
  await admin.clickName(/Report #/); await sleep(1200);
  check('moderation: clicking a report resolves it', sql(`SELECT COUNT(*) FROM ${tbl('mod_reports')} WHERE resolved_at = 0`) === '0');
  await admin.closeWin();

  await admin.cmd('mod tempban Victim 1h cheating the test', 1500); await sleep(1500);
  check('moderation: tempban kicks with the reason', /banned/i.test(victim.kickText) && /cheating the test/.test(victim.kickText), victim.kickText);
  const again = watchKick(make('Victim')); await sleep(5000);
  check('moderation: the banned player cannot rejoin', /banned/i.test(again.kickText), again.kickText || 'joined');
  await admin.cmd('mod unban Victim', 1200);
  const back = watchKick(make('Victim')); await back.ready.catch(() => {}); await sleep(2500);
  check('moderation: after the unban they can join again', !back.kickText && !back.ended, back.kickText);
  back.quit();

  // a ban that must survive a restart
  const persist = make('Persist'); await persist.ready; await sleep(1500); persist.quit(); await sleep(1500);
  await admin.cmd('mod ban Persist permanent test ban', 1500);
  check('moderation: an offline player can be banned by name', sql(`SELECT COUNT(*) FROM ${tbl('mod_punishments')} WHERE target_name='Persist' AND type='BAN' AND lifted_at=0`) === '1');

  // ============================================================ AntiExploit
  const spammer = watchKick(make('Spammer')); await spammer.ready; await sleep(1500); admin.take();
  // paced so the vanilla spam kick stays quiet but our limit (8 per 5 s) is exceeded
  for (let i = 0; i < 24 && !spammer.ended; i++) { spammer.chat('spam line ' + i); await sleep(450); }
  await sleep(2500);
  const alerts = admin.take();
  check('antiexploit: chat flood is detected and staff are alerted', /chat-rate/.test(alerts), alerts.slice(0, 300));
  check('antiexploit: enough points kick the player', /Kicked by the server/.test(spammer.kickText), spammer.kickText);
  await admin.openWin('antiexploit log');
  check('antiexploit: the log menu lists the detection', /GUARD/.test(admin.title()) && !!admin.find(/chat-rate/), admin.title() + ' ' + admin.slots().map(s => s.name).join('|'));
  await admin.closeWin();
  check('antiexploit: detections are stored', Number(sql(`SELECT COUNT(*) FROM ${tbl('anti_violations')} WHERE player_name='Spammer' AND check_id='chat-rate'`)) >= 5);

  // creative-slot packet with an impossible enchant level
  try {
    const builder = watchKick(make('Builder')); await builder.ready; await sleep(1500); consoleCmd('gamemode creative Builder'); await sleep(1200);
    const reg = builder.registry;
    const sword = reg.itemsByName.diamond_sword.id;
    const sharp = reg.enchantmentsByName?.sharpness?.id;
    if (sharp === undefined) throw new Error('registry has no enchantment ids');
    builder._client.write('set_creative_slot', { slot: 36, item: { itemCount: 1, itemId: sword, addedComponentCount: 1, removedComponentCount: 0,
      components: [{ type: 'enchantments', data: Buffer.from([1, sharp, 0xFF, 0x01]) }], removeComponents: [] } });
    await sleep(2500);
    const n = Number(sql(`SELECT COUNT(*) FROM ${tbl('anti_violations')} WHERE player_name='Builder' AND check_id='creative-item'`));
    check('antiexploit: an impossible creative item (sharpness 255) is detected and the player is kicked at 10 points', n >= 1 && /Kicked by the server/.test(builder.kickText), 'violations ' + n + ' kick: ' + builder.kickText + ' log: ' + logText().split('\n').filter(l => /creative|set_creative|Admin/.test(l)).slice(-3).join(' || '));
  } catch (e) {
    notes.push('creative-item event not driven live: ' + e.message);
    console.log('NOTE creative-item not tested live: ' + e.message);
  }
  
  // item flood in a chunk (cap 20)
  for (let i = 0; i < 60; i++) { consoleCmd('execute in minecraft:overworld run summon minecraft:item 5 90 5 {Item:{id:"minecraft:dirt",count:1}}'); await sleep(70); }
  await sleep(1500);
  const warn = logText().split('\n').filter(l => /Too many items in chunk/.test(l));
  const nItems = warn.length ? Number((warn[0].match(/\((\d+)\)/) || [])[1]) : -1;
  check('antiexploit: item flood in one chunk is capped (limit 20)', warn.length >= 1 && nItems >= 20 && nItems <= 26, warn[0] || 'no warning');
  consoleCmd('kill @e[type=item]');

  // ============================================================ Analytics
  await sleep(12000);
  check('analytics: samples are written with a plausible TPS', Number(sql(`SELECT COUNT(*) FROM ${tbl('an_samples')} WHERE tps > 10 AND tps <= 20.5`)) >= 1, sql(`SELECT taken_at, online, tps, memory_mb, entities FROM ${tbl('an_samples')} ORDER BY taken_at DESC LIMIT 2`));
  await admin.cmd('analytics report 1', 2000);
  const rep = admin.take();
  const sess = Number((rep.match(/Sessions: (\d+)/) || [])[1] || 0);
  check('analytics: the report counts the sessions of this run', /Last 1 day/.test(rep) && sess >= 6, rep.slice(0, 400));
  check('analytics: players and new players are counted', /Players: \d+ \(\d+ new\)/.test(rep) && Number((rep.match(/Players: (\d+)/) || [])[1]) >= 5, rep.slice(0, 300));
  await admin.cmd('analytics player Victim', 1500);
  check('analytics: per-player summary', /Victim: \d+ sessions/.test(admin.take()));
  await admin.openWin('analytics');
  await sleep(1500);
  check('analytics: the dashboard opens and shows numbers', /STATS/.test(admin.title()) && !!admin.find(/Players/) && !/<[a-z]+>/.test(admin.find(/Players/).lore.join(' ')), admin.title() + ' ' + JSON.stringify(admin.find(/Players/)));
  await admin.closeWin();
  await sleep(31000); // counters are written every 30 s
  await admin.cmd('analytics export 1', 2500);
  const csvDir = SRV + '/plugins/NexusAnalytics/exports';
  const files = fs.existsSync(csvDir) ? fs.readdirSync(csvDir) : [];
  const csv = files.length ? fs.readFileSync(csvDir + '/' + files[0]).toString() : '';
  check('analytics: CSV export has the daily table and counters', /date,active_players/.test(csv) && /command\.mod,\d+/.test(csv) && /chat\.messages,\d+/.test(csv), csv.slice(0, 400));
  check('analytics: command arguments are never stored', !/Persist|cheating|hidden/.test(sql(`SELECT GROUP_CONCAT(name) FROM ${tbl('an_counters')}`)));
  check('analytics: no IP address columns exist', !/ip|addr/i.test(sql(`SHOW COLUMNS FROM ${tbl('an_sessions')}`).replace(/first_ever/g, '')));
  check('analytics: players who left have closed sessions', Number(sql(`SELECT COUNT(*) FROM ${tbl('an_sessions')} WHERE left_at > 0`)) >= 5);

  // ============================================================ health of the log
  const errs = logText().split('\n').filter(l => /(ERROR|SEVERE)/.test(l) && /Nexus(Moderation|AntiExploit|Analytics)/.test(l) && !/minecraftservices|authlib/.test(l));
  check('server log: no errors from the Stage 2 plugins', errs.length === 0, errs.slice(0, 3).join(' || '));
  fs.writeFileSync('results-s9-notes.json', JSON.stringify(notes, null, 1));
  save('s9');
  process.exit(0);
}

async function verify() {
  check('analytics: no session is left open after a clean stop and restart', sql(`SELECT COUNT(*) FROM ${tbl('an_sessions')} WHERE left_at = 0`) === '0', sql(`SELECT id, player, server FROM ${tbl('an_sessions')} WHERE left_at = 0 LIMIT 3`));
  const p = watchKick(make('Persist')); await sleep(6000);
  check('moderation: a permanent ban survives a server restart', /banned/i.test(p.kickText) && /permanent test ban/.test(p.kickText), p.kickText || 'joined');
  const admin = make('Admin'); await admin.ready; await sleep(2000); consoleCmd('op Admin');
  await admin.cmd('mod unban Persist', 1500);
  const q = watchKick(make('Persist')); await q.ready.catch(() => {}); await sleep(2500);
  check('moderation: unban after the restart lets them in', !q.kickText && !q.ended, q.kickText);
  save('s9-verify');
  process.exit(0);
}
main().catch(e => { console.log('FATAL', e); try { save('s9-crash'); } catch {} process.exit(1); });
