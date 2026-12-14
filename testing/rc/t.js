const fs = require('fs');
const results = [];
function check(name, ok, detail = '') {
  results.push({ name, ok: !!ok, detail: String(detail).slice(0, 400) });
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : '  -- ' + String(detail).slice(0, 400)}`);
}
function save(area) { fs.writeFileSync(`results-${area}.json`, JSON.stringify(results, null, 1)); const f = results.filter(r => !r.ok).length; console.log(`== ${area}: ${results.length - f}/${results.length} passed`); }
module.exports = { check, save, results };
