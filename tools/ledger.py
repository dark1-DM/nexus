#!/usr/bin/env python3
"""Nexus test-evidence ledger.

Builds LEDGER.md and ledger.json from files only, never from typed claims:
  - Maven surefire reports (unit + mock-server tests, per module)
  - result JSON files written by the in-game bot suites (real Paper, scripted clients)
  - SHA-256 of every plugin JAR in a folder

A level with no result file is printed as "not tested". Levels:
  mock          surefire reports (unit and MockBukkit tests are not separated yet)
  real_paper    testing/ingame/results-*.json (Mineflayer protocol bots)
  java_client   testing/manual/java-*.json   (real Java client, person-run)
  bedrock       testing/bedrock/results-*.json (scripted) and testing/manual/bedrock-*.json (real device)
  multi_server  testing/ingame/results-multi-*.json

usage: ledger.py <repo> <jar-dir> <out-dir> [--server-build X] [--java X] [--commit X]
"""
import glob, hashlib, json, os, sys
try:
    import defusedxml.ElementTree as ET  # preferred
except ImportError:  # surefire reports are produced by our own build, not by untrusted input
    import xml.etree.ElementTree as ET
from datetime import datetime, timezone


def surefire(repo):
    out = {}
    for f in glob.glob(os.path.join(repo, '*', 'target', 'surefire-reports', 'TEST-*.xml')):
        module = f.split(os.sep)[-4]
        r = ET.parse(f).getroot()
        d = out.setdefault(module, dict(tests=0, failures=0, errors=0, skipped=0))
        d['tests'] += int(r.get('tests', 0)); d['failures'] += int(r.get('failures', 0))
        d['errors'] += int(r.get('errors', 0)); d['skipped'] += int(r.get('skipped', 0))
    return out


def results(pattern):
    rows = []
    for f in sorted(glob.glob(pattern)):
        try:
            data = json.load(open(f))
        except Exception:
            continue
        if isinstance(data, dict):
            data = data.get('checks') or data.get('results') or []
        checks = [x for x in data if isinstance(x, dict) and 'ok' in x]
        rows.append(dict(file=os.path.relpath(f), passed=sum(1 for x in checks if x['ok']), total=len(checks),
                         mtime=datetime.fromtimestamp(os.path.getmtime(f), timezone.utc).isoformat(timespec='seconds')))
    return rows


def jars(folder):
    out = []
    for f in sorted(glob.glob(os.path.join(folder, '*.jar'))):
        out.append(dict(file=os.path.basename(f), bytes=os.path.getsize(f),
                        sha256=hashlib.sha256(open(f, 'rb').read()).hexdigest()))
    return out


def main():
    a = [x for x in sys.argv[1:] if not x.startswith('--')]
    opts = {}
    args = sys.argv[1:]
    for i, x in enumerate(args):
        if x.startswith('--') and i + 1 < len(args): opts[x[2:]] = args[i + 1]
    repo, jar_dir, out_dir = a[0], a[1], a[2]
    os.makedirs(out_dir, exist_ok=True)
    mock = surefire(repo)
    levels = {
        'real_paper': results(os.path.join(repo, 'testing', 'ingame', 'results-*.json')),
        'bedrock_scripted': results(os.path.join(repo, 'testing', 'bedrock', 'results-*.json')),
        'java_client': results(os.path.join(repo, 'testing', 'manual', 'java-*.json')),
        'bedrock_real_device': results(os.path.join(repo, 'testing', 'manual', 'bedrock-*.json')),
        'multi_server': results(os.path.join(repo, 'testing', 'ingame', 'results-multi-*.json')),
    }
    ledger = dict(generated=datetime.now(timezone.utc).isoformat(timespec='seconds'), commit=opts.get('commit', ''),
                  server_build=opts.get('server-build', ''), java=opts.get('java', ''),
                  mock_server=mock, levels=levels, jars=jars(jar_dir))
    json.dump(ledger, open(os.path.join(out_dir, 'ledger.json'), 'w'), indent=1)
    L = ['# Nexus test ledger', '', 'Generated %s from result files. Commit `%s`, Paper `%s`, Java `%s`.' % (
        ledger['generated'], ledger['commit'], ledger['server_build'], ledger['java']), '',
        '## Unit and mock-server tests (surefire, not separated yet)', '', '| Module | Tests | Failures | Errors | Skipped |', '|---|---|---|---|---|']
    tt = 0
    for m, d in sorted(mock.items()):
        L.append('| %s | %d | %d | %d | %d |' % (m, d['tests'], d['failures'], d['errors'], d['skipped'])); tt += d['tests']
    L.append('| **total** | **%d** | | | |' % tt)
    for name, rows in levels.items():
        L += ['', '## ' + name.replace('_', ' '), '']
        if not rows:
            L.append('not tested (no result file)')
            continue
        L += ['| Result file | Passed | Total | Written |', '|---|---|---|---|']
        for r in rows: L.append('| %s | %d | %d | %s |' % (r['file'], r['passed'], r['total'], r['mtime']))
    L += ['', '## JAR SHA-256', '', '| JAR | Bytes | SHA-256 |', '|---|---|---|']
    for j in ledger['jars']: L.append('| %s | %d | `%s` |' % (j['file'], j['bytes'], j['sha256']))
    open(os.path.join(out_dir, 'LEDGER.md'), 'w').write('\n'.join(L) + '\n')
    print('wrote', out_dir, 'mock tests', tt, 'jars', len(ledger['jars']))


if __name__ == '__main__':
    main()
