const { make, sleep, consoleCmd } = require('./lib');
const fs = require('fs');
const results = [];
let section = '';
function check(name, ok, detail = '') { results.push({ section, name, ok: !!ok, detail: String(detail).slice(0, 300) }); console.log(`${ok ? 'PASS' : 'FAIL'} [${section}] ${name}${ok ? '' : ' :: ' + String(detail).slice(0, 300)}`); }
function sec(s) { section = s; }
function save(file) { fs.writeFileSync(file, JSON.stringify(results, null, 1)); const f = results.filter(r => !r.ok).length; console.log(`${results.length - f}/${results.length} passed`); }
async function login(name, op = true) { const b = make(name); await b.ready; await sleep(2500); if (op) { consoleCmd('op ' + name); await sleep(700); } return b; }
function scan(b, x0, y0, z0, w, h, d) {
  const counts = {}, facing = {}; let solid = 0;
  const Vec3 = require('vec3').Vec3;
  for (let x = x0; x < x0 + w; x++) for (let y = y0; y < y0 + h; y++) for (let z = z0; z < z0 + d; z++) {
    const bl = b.blockAt(new Vec3(x, y, z)); if (!bl || bl.name === 'air' || bl.name === 'cave_air') continue;
    solid++; counts[bl.name] = (counts[bl.name] || 0) + 1;
    const f = bl.getProperties?.().facing; if (f && /stairs|door|furnace|chest|lantern|torch|bed|trapdoor|log/.test(bl.name) || (f && bl.name.includes('stairs'))) facing[f] = (facing[f] || 0) + 1;
  }
  return { solid, counts, facing };
}
function say(b) { return b.take(); }
const con = async (c, w = 1200) => { consoleCmd(c); await sleep(w); };
module.exports = { check, sec, save, login, scan, con, sleep, consoleCmd, make };
const { execSync } = require('child_process');
function q(sql) { const o = execSync(`mysql -N -B nexus -e ${JSON.stringify(sql)}`, { encoding: 'utf8' }).trim(); return o ? o.split('\n').map(l => l.split('\t')) : []; }
function logText() { return execSync('/root/testing/srv.sh log', { encoding: 'utf8', env: { ...process.env, NEXUS_TEST_STATE: '/tmp/nexus-test-state' } }); }
module.exports.q = q; module.exports.logText = logText;
