// Generate a portable comparison from isolated client logs. Export aggregate measurements only.
import assert from 'node:assert/strict';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const args = process.argv.slice(2);
const split = args.indexOf('--after');
assert(split > 0 && args.length === split * 2 + 1,
  'Usage: node tests/runes/performance.mjs <before.log ...> --after <after.log ...>');
assert.equal(new Set(args.map(p => resolve(p))).size, args.length, 'Use distinct runs for each sample');
const runs = args.filter(a => a !== '--after').map(path => {
  const log = readFileSync(path, 'utf8');
  assert(log.includes('RunePerformance passed') && log.includes('BUILD SUCCESSFUL'), 'Incomplete benchmark');
  const local = log.match(/RuneLocal ticks=(\d+) particles=(\d+) models=(\d+) digest=([a-f0-9]{16})/);
  assert(local, 'Missing visual comparison pass');
  const metrics = new Map();
  for (const row of log.matchAll(/RunePerf others=(\d+) mode=(\w+) median_ns=([.\d]+) bytes=(-?[.\d]+) hits=(-?\d+) hash=([a-f0-9]{16})/g)) {
    const [, count, name, ns, bytes, hits, hash] = row;
    const key = name + '_' + count;
    assert(!metrics.has(key) && Number.isFinite(+ns) && +ns > 0 && Number.isFinite(+bytes), 'Invalid ' + key);
    metrics.set(key, {ns: +ns, bytes: +bytes, signature: hits + '/' + hash});
  }
  return {metrics, local: local.slice(1)};
});
const [ticks, particles, models, digest] = runs[0].local;
for (const run of runs) {
  assert.deepEqual(run.local, runs[0].local, 'Local effect output changed. Inspect particles and poses before reporting timings.');
  assert.equal(run.metrics.size, 16, 'Expected all scenarios');
  for (const [key, row] of runs[0].metrics) {
    assert.equal(run.metrics.get(key)?.signature, row.signature, 'Different results in ' + key);
  }
}
const median = a => {
  a = a.slice().sort((a, b) => a - b);
  return (a[Math.floor(a.length / 2)] + a[Math.floor((a.length - 1) / 2)]) / 2;
};
const data = Object.fromEntries(Array.from(runs[0].metrics.keys(), key =>
  [key, runs.map(r => [r.metrics.get(key).ns, r.metrics.get(key).bytes])]));
for (const [key, rows] of Object.entries(data)) {
  const [b, a] = [rows.slice(0, split), rows.slice(split)].map(group => [0,1].map(i => median(group.map(row => row[i]))));
  console.log(key, 'ns', b[0], '->', a[0], 'bytes', b[1], '->', a[1], 'time saved', (100 - 100 * a[0] / b[0]).toFixed(1) + '%');
}
const template = readFileSync(new URL('./performance.html', import.meta.url), 'utf8');
const output = template.replace('@@data@@', JSON.stringify(data)).replaceAll('@@n@@', String(split))
  .replaceAll('@@particles@@', Number(particles).toLocaleString('en-US')).replaceAll('@@ticks@@', ticks)
  .replaceAll('@@models@@', models).replaceAll('@@digest@@', digest);
assert(!output.includes('@@'), 'Unresolved placeholder');
mkdirSync('build/runes', {recursive: true});
writeFileSync('build/runes/Rune-Performance.html', output);
console.log('All ' + runs.length + ' visual digests and 16 benchmark results agree.');
