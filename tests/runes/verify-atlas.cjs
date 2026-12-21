// Verify the full offline release with the three sizes, optional-pack comparison and lab recording.
// Run from the project root with node tests/runes/verify-atlas.cjs.
const fs = require('node:fs'), assert = require('node:assert/strict');
const file=fs.readFileSync('build/runes/Rune-Atlas.html','utf8');
const data=JSON.parse(file.split('<script id="atlas-data" type="application/json">')[1].split('</script>')[0]);
const script=file.split('<script>')[1].split('</script>')[0];
new (require('node:vm').Script)(script);
const source=fs.readFileSync('src/client/java/top/iencand/translex/client/rune/RunePart.java','utf8');
const lobby=fs.readFileSync('src/client/java/top/iencand/translex/client/rune/LobbyLooks.java','utf8');
const names=new Set(), stats={}, descriptions=script.split('const descriptions={')[1].split('\n};')[0];
let frames=0,all=0,alt=0;
function verify(src) {
 assert(src.startsWith('data:image/webp;base64,'));
 const bytes=Buffer.from(src.split(',')[1],'base64');
 assert.equal(bytes.subarray(8,12).toString(),'WEBP');
 assert.equal(bytes.readUInt32LE(4)+8,bytes.length);
 all++;
}
for(const e of data.entries) {
 const origin=e.value.startsWith('lobby_')?lobby:source;
 assert(e.zh&&e.en&&e.slot&&origin.includes('"'+e.en.replace(/^Lobby · /,'')+'"')&&origin.includes('"'+e.zh.replace(/^大厅 · /,'')+'"'),e.value);
 assert(new RegExp('(?:^|[,\\s])'+e.value+':"').test(descriptions),e.value);
 assert(!names.has(e.value));names.add(e.value);
 stats[e.slot]=(stats[e.slot]||0)+1;
 assert.equal(e.frames.length,e.value==='snowrider'?63:8);
 const hasFallback=['snowrider','prancing_pumpkin','flowing_fall','explosifall'].includes(e.value);
 assert.equal(Boolean(e.fallback),hasFallback,'fallback selection ' + e.value);
 if(e.fallback){
   alt++;
   assert.equal(e.fallback.frames.length,e.frames.length,'incomplete fallback '+e.value);
 }
 for(const set of [e,e.fallback].filter(Boolean)){
   assert.equal(set.top.length,e.value==='snowrider'?3:0,e.value);
   let prev=-1;
   for(const f of set.frames){assert(f.tick>prev);prev=f.tick;verify(f.src);if(set===e)frames++}
   for(const snap of set.top)verify(snap);
 }
}
assert.deepEqual(stats,{helmet:8,chest:21,boots:16,bow:13,weapon:13,axe:6,farming:1});
// 679 primary frames + 63 snow and 3 × 8 seasonal fallback frames + both sets of 3 close-ups.
assert.equal(names.size,78);assert.equal(alt,4);assert.equal(frames,679);assert.equal(all,679+63+3*8+2*3);
assert(!file.includes('/*ATLAS_DATA*/')&&!file.includes('/*LAB_TRACE*/')&&!file.includes('/*FOCUSED_TRACE*/')&&!file.includes('IGNORE_PRIVATE'));
assert(file.includes("connect-src 'none'") && !file.includes('fetch('));
const sample=JSON.parse(script.split('const example=')[1].split(';\nif(example)')[0]);
assert.equal(sample.particles.length,261);assert.equal(sample.sampled,60);assert.equal(sample.models.length,40);
// Run the actual recording viewer's import logic with just the DOM controls it needs.
assert(file.includes('/translex runes capture lobby target chest') && file.includes('/translex runes record target'));
const boxes = Object.create(null);
const sandbox = {
  $: key => boxes[key] ??= {replaceChildren(){},append(){}},
  Option: class {}, stopTrace(){}, subset(){}
};
const viewer = script.slice(script.indexOf('let clip=null'), script.indexOf("$('open').onchange"));
require('node:vm').runInNewContext(viewer, sandbox);
const boots=Array.from({length:sample.ticks},(_,tick)=>({equipped:true,identified:true,carpet:true,hiding:true,
 displayBridge:tick<3,flowingFall:true,steps:Math.min(tick,16),flowers:tick?20:11}));
sandbox.validateTrace({...sample,anchor:'self',boots},'boots.json');
assert.equal(boxes.bootReadout.hidden,false);
assert(boxes.stats.textContent.includes('同时 20 朵')&&boxes.stats.textContent.includes('临时外观 3 刻'));
assert.throws(()=>sandbox.validateTrace({...sample,boots:boots.slice(1)},'incomplete.json'));
assert.throws(()=>sandbox.validateTrace({...sample,boots:[{...boots[0],flowers:-1},...boots.slice(1)]},'negative.json'));
for (const [source, label] of [[{anchor:'self'},'自己'],[{anchor:'other'},'附近玩家'],[{anchor:'other',targeted:true},'准星玩家']]) {
  sandbox.validateTrace({...sample,...source},'example.json');
  assert.equal(boxes.bootReadout.hidden,true);
  assert(boxes.stats.textContent.startsWith(label+' · '));
}
if (process.argv[2]) {
  const trace = JSON.parse(fs.readFileSync(process.argv[2],'utf8'));
  // Inline JSON normalizes the sign of zero in velocities and transformation matrices.
  const embedded = JSON.parse(script.split('const focusedExample=')[1].split(';\nif(focusedExample)')[0]);
  assert.deepEqual(embedded, JSON.parse(JSON.stringify(trace)));
  sandbox.validateTrace(trace,'crosshair.json');
  assert(boxes.stats.textContent.startsWith('准星玩家 · '));
  assert.equal(trace.particles.length,3);
  assert(trace.models.length && trace.models.every(m=>m.id.endsWith('/snowflake_large2')));
}
const motion = JSON.parse(script.split('const motionExample=')[1].split(';\nif(motionExample)')[0]);
if(motion) {
  sandbox.validateTrace(motion,'motion.json');
  for (const name of ['站立','蹲下','潜行','行走','疾跑','跑跳上升','跑跳下落','落地']) assert(boxes.stats.textContent.includes(name));
  assert.equal(boxes.motionReadout.hidden,false);
  assert.throws(()=>sandbox.validateTrace({...motion,motion:motion.motion.slice(1)},'partial.json'));
  sandbox.validateTrace({...motion,motion:undefined},'legacy.json');
  assert.equal(boxes.motionReadout.hidden,true);
}
console.log('PASS',JSON.stringify({stats,frames,alt,all,recordedPoints:sample.sampled,motionTicks:motion?.ticks}));
