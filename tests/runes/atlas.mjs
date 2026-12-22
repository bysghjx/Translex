// node tests/runes/atlas.mjs build/rune-lab/<gallery-run> [additional renders...]
// A single offline document. Only real frames from RuneGallery are embedded.
import {execFileSync} from 'node:child_process';
import {readFileSync, writeFileSync, existsSync, mkdirSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {join, basename, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import assert from 'node:assert/strict';

const here = fileURLToPath(new URL('.', import.meta.url));
const base = resolve(here, '../..');
const cache = join(base, 'build/rune-lab/atlas-cache');
const output = join(base, 'build/runes');
const sampleArg = process.argv.find(s => s.startsWith('--example='));
const focusArg = process.argv.find(s => s.startsWith('--target-example='));
const motionArg = process.argv.find(s => s.startsWith('--motion-example='));
const fallbackDir = process.argv.find(s => s.startsWith('--fallback='))?.slice(11);
const sources = process.argv.slice(2).filter(s => !s.startsWith('--'));
assert(sources.length, 'Provide at least one RuneGallery directory');
mkdirSync(cache, {recursive:true});
mkdirSync(output, {recursive:true});
const slots = JSON.parse(readFileSync(join(sources[0], 'gallery.json'), 'utf8')).slots;
const ids = slots.flatMap(s => s.choices.filter(c => c.value !== 'off').map(c => c.value));
assert.equal(new Set(ids).size, ids.length);
const entries = new Map();
for (const dir of sources) {
    const manifest = JSON.parse(readFileSync(join(dir, 'gallery.json'), 'utf8'));
    for (const entry of manifest.entries) {
        const {slot, choice, frames} = entry;
        assert(slots.find(s => s.key === slot)?.choices.some(c => c.value === choice.value));
        assert(frames.length && frames.every((f,i) => Number.isInteger(f.tick) && f.tick > (frames[i-1]?.tick ?? 0)));
        entries.set(choice.value, {slot, ...choice, frames, top:entry.top || [], dir});
    }
}
assert.deepEqual(ids.filter(id => !entries.has(id)), [], 'Missing renders');
let webp = true;
try { execFileSync('cwebp', ['-version'], {windowsHide:true}); } catch { webp = false; }
function encode(dir, file) {
    assert(basename(file) === file && /^[0-9]+_[a-z_-]+-[0-9]+\.png$/.test(file));
    const input = join(dir, 'screenshots', file);
    const raw = readFileSync(input);
    assert.equal(raw.subarray(1,4).toString(), 'PNG');
    if (!webp) return 'data:image/png;base64,' + raw.toString('base64');
    const hash = createHash('sha256').update(raw).digest('hex');
    const path = join(cache, hash + '.webp');
    if (!existsSync(path)) {
        execFileSync('cwebp', ['-quiet','-q','92','-sharp_yuv',input,'-o',path], {windowsHide:true});
    }
    const data = readFileSync(path);
    assert.equal(data.subarray(8,12).toString(), 'WEBP');
    return 'data:image/webp;base64,' + data.toString('base64');
}
const fallback = new Map();
if (fallbackDir) {
    const runs = JSON.parse(readFileSync(join(fallbackDir, 'gallery.json'),'utf8'));
    for (const item of runs.entries) fallback.set(item.choice.value, item);
}
function footage(dir, entry) {
    const frames = entry.frames.map(f => ({tick:f.tick, src:encode(dir,f.file)}));
    const top = (entry.top || []).map(f => encode(dir,f.file));
    return {frames, top};
}
const all = ids.map(id => {
    const {dir, frames, top, ...info} = entries.get(id);
    const alt = fallback.get(id);
    return {...info, ...footage(dir, {frames,top}), fallback:alt && footage(fallbackDir,alt)};
});
const meta = {slots:slots.map(({choices,...s}) => s), entries:all};
const page = readFileSync(join(here,'atlas.html'), 'utf8');
assert.equal(page.split('/*ATLAS_DATA*/').length, 2);
const sample = sampleArg ? JSON.parse(readFileSync(sampleArg.slice(10),'utf8')) : null;
if (sample) {
    assert(sample.anchor === 'other' && sample.runes.includes('chest/SNOWRIDER/3') && sample.particles.length === 261,
        'Use the recorded RuneGameTest fixture as the example');
}
const focused = focusArg ? JSON.parse(readFileSync(focusArg.slice('--target-example='.length),'utf8')) : null;
if (focused) {
    assert(focused.targeted === true && focused.anchor === 'other' && focused.particles.length === 3
        && focused.models.length && focused.models.every(m => m.id.endsWith('/snowflake_large2'))
        && !/RuneLabPeer|CloserBystander|foreign_mount|Passing\d/.test(JSON.stringify(focused)),
        'Use the filtered crosshair capture from RuneGameTest');
}
const inline = data => JSON.stringify(data).replaceAll('<','\\u003c');
const motion = motionArg ? JSON.parse(readFileSync(motionArg.slice('--motion-example='.length),'utf8')) : null;
if (motion) {
    assert(motion.anchor === 'other' && motion.motion.length === motion.ticks && motion.motion.some(m => m.crouching)
        && motion.motion.some(m => m.sprinting && !m.grounded) && !/RuneLabPeer|CloserBystander/.test(JSON.stringify(motion)),
        'Use the synthetic motion capture from RuneGameTest');
}
const html = page.replace('/*ATLAS_DATA*/', () => inline(meta))
    .replace('/*LAB_TRACE*/null', () => inline(sample))
    .replace('/*MOTION_TRACE*/null', () => inline(motion))
    .replace('/*FOCUSED_TRACE*/null', () => inline(focused));
const file = join(output, 'Rune-Atlas.html');
writeFileSync(file, html);
console.log(file, all.length, 'styles', all.reduce((n,x) => n + x.frames.length, 0), 'frames',
    fallback.size, 'fallback sets',
    (Buffer.byteLength(html)/1024/1024).toFixed(1), 'MiB');
