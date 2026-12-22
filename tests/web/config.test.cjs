// Run with node --test tests/web/config.test.cjs. No browser, network or npm install required.
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const read = file => fs.readFileSync(path.join(__dirname, '../../src/main/resources/assets/translex/web', file), 'utf8');

async function fixture() {
    const calls = [];
    const context = vm.createContext({ setTimeout() {}, EventSource: class {} });
    vm.runInContext(read('lib/vue.global.prod.js'), context);
    const { reactive, computed, watch } = context.Vue;
    context.Vue.createApp = options => options;
    context.document = { readyState: 'loading', addEventListener() {} };
    const options = vm.runInContext(read('app.js') + '\nbuildApp()', context);
    const state = reactive(Object.assign(options.data(), options.methods));
    for (const [key, fn] of Object.entries(options.computed)) state[key] = computed(fn.bind(state));
    const watcher = options.watch.connectionInputs;
    watch(() => state.connectionInputs, watcher.handler.bind(state), { flush: watcher.flush });
    context.fetch = async (url, opts) => {
        calls.push({url, body: opts && JSON.parse(opts.body)});
        if (url.startsWith('/api/config/save')) return {status:409, json:async () => ({success:false})};
        if (url.startsWith('/api/test')) return {status:200, json:async () => ({success:true})};
        return {ok:true, json:async () => ({
            versions:{connection:'v1'}, model:'A', apiUrl:'https://example.invalid',
            presets:[{name:'B', model:'B', apiUrl:'https://example.invalid/b', apiKeySet:true}]
        })};
    };
    await state.fetchConfig();
    return {state, calls, context};
}

test('runes save independent filters and selected appearances without posting the option list', async () => {
    const {state, calls} = await fixture();
    assert.equal(state.config.hideOwnSkyBlockRunes, false);
    assert.equal(state.config.hideOtherSkyBlockRunes, false);
    assert.ok(state.configSubTabs.some(tab => tab.id === 'runes'));
    const part = {key:'chest', choices:[{value:'snowrider', zh:'旋转雪花', en:'Snowrider'}]};
    assert.equal(state.runeChoices(part)[0].label, '旋转雪花');
    state.currentLang = 'en';
    assert.equal(state.runeChoices(part)[0].label, 'Snowrider');
    state.config.hideOtherSkyBlockRunes = true;
    state.setLocalRune('chest', 'snowrider');
    state.setLocalRune('helmet', 'crowned');
    state.setLocalRune('helmet', 'off');
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body, {versions:{connection:'v1'}, hideOtherSkyBlockRunes:true,
        localRunes:{chest:'snowrider'}});
});

test('other player filters search both languages and IDs, select by category, and save only the chosen server IDs', async () => {
    const {state, calls, context} = await fixture();
    const options = [
        {key:'helmet',zh:'头盔',en:'Helmet',choices:[{value:'CROWNED',zh:'皇冠',en:'Crowned'}]},
        {key:'chest',zh:'胸甲',en:'Chestplate',choices:[
            {value:'GRAND_FREEZING',zh:'冰霜螺旋',en:'Grand Freezing'},{value:'SNOWRIDER',zh:'旋转雪花',en:'Snowrider'}]},
        {key:'weapon',zh:'击杀',en:'Kills',choices:[
            {value:'HEARTS',zh:'爱心',en:'Hearts'},{value:'SNOW',zh:'飞雪',en:'Snow'},{value:'BLOOD_2',zh:'血花',en:'Blood'}]},
        {key:'boots',zh:'靴子',en:'Boots',choices:[{value:'LAB_MIST',zh:'LAB_MIST',en:'LAB_MIST'}]}
    ];
    const original = context.fetch;
    context.fetch=async (url,opts) => opts ? original(url,opts) : {ok:true, json:async()=>({
        versions:{otherRuneFilter:'v3'},otherRuneOptions:options,hideOtherSkyBlockRunes:true,
        hiddenOtherRunes:['HEARTS'],filterOtherRunesById:true,
        localRunes:{chest:'snowrider'},hideOwnSkyBlockRunes:false,replaceBoundRunes:true
    })};
    await state.fetchConfig();
    assert.equal(state.otherRuneMode(),'selected');
    assert.equal(state.ownRuneMode(),'bound');
    for (const q of ['冰霜','Grand FREEZING','grand_freezing']) {
        state.otherRuneQuery=q;
        assert.equal(state.otherRuneGroups.length,1);
        assert.equal(state.otherRuneGroups[0].choices[0].value,'GRAND_FREEZING');
    }
    state.toggleOtherRuneGroup(state.otherRuneGroups[0]);
    assert.equal(state.config.hiddenOtherRunes.join(','),'HEARTS,GRAND_FREEZING');
    state.otherRuneQuery='snow';
    assert.equal(state.otherRuneGroups.length,2);
    state.otherRuneQuery='';
    state.selectOtherRunes(state.otherRuneIds,true);
    assert.equal(state.config.hiddenOtherRunes.length,7);
    state.selectOtherRunes(['SNOWRIDER','SNOW'],false);
    state.otherRuneReview=true;
    assert.equal(state.otherRuneGroups.flatMap(p=>p.choices).length,5);
    state.setOtherRuneMode('show');
    assert.equal(state.otherRuneMode(),'show');
    state.setOtherRuneMode('all');
    assert.equal(state.otherRuneMode(),'all');
    state.setOtherRuneMode('selected');
    assert.equal(state.config.hiddenOtherRunes.length,5);
    assert.equal(state.config.localRunes.chest,'snowrider');
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body, {versions:{otherRuneFilter:'v3'},
        hiddenOtherRunes:['BLOOD_2','CROWNED','GRAND_FREEZING','HEARTS','LAB_MIST']});
    state.selectOtherRunes(state.config.hiddenOtherRunes,false);
    assert.equal(state.otherRuneReview,false);
    assert.equal(state.otherRuneMode(),'selected');
    assert.equal(state.config.hiddenOtherRunes.length,0);
});

test('editing other player filters preserves unavailable rules and leaves old toggles backward compatible', async () => {
    const {state,calls} = await fixture();
    state.config.hideOtherSkyBlockRunes=true;
    assert.equal(state.otherRuneMode(),'all');
    state.setOtherRuneMode('selected');
    state.config.hiddenOtherRunes=['ABSENT_RULE'];
    assert.equal(state.otherRuneGroups[0].key,'missing');
    state.toggleOtherRuneGroup(state.otherRuneGroups[0]);
    assert.equal(state.otherRuneGroups.length,0);
    state.selectOtherRunes(['CROWNED','HEARTS'],true);
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body,{versions:{connection:'v1'},hideOtherSkyBlockRunes:true,
        filterOtherRunesById:true,hiddenOtherRunes:['CROWNED','HEARTS']});
});

test('the original rune and saved replacement are explicit on the equipped item', async () => {
    const {state} = await fixture();
    const part = {key:'boots', choices:[{value:'off',zh:'关闭',en:'Off'},{value:'flowing_fall',zh:'落花',en:'Flowing Fall'}]};
    state.runeDefaults = false;
    state.runeOptions = [part];
    state.otherRuneOptions = [{key:'boots',choices:[{value:'RAINBOW_CARPET',zh:'彩虹地毯',en:'Rainbow Carpet'}]}];
    state.runeEquipment = {boots:{key:'boots_test',runed:true,runeId:'RAINBOW_CARPET'}};
    state.setOwnRuneMode('bound');
    assert.equal(state.originalRuneText(part),'显示原符文彩虹地毯');
    state.editRuneBinding('boots','flowing_fall');
    assert.equal(state.originalRuneText(part),'保存后隐藏彩虹地毯，显示落花');
    state.savedItemRunes = {boots_test:'flowing_fall'};
    state.config.itemRunes = {};
    assert.equal(state.originalRuneText(part),'隐藏彩虹地毯，显示落花');
    state.editRuneBinding('boots','off');
    assert.equal(state.originalRuneText(part),'保存后显示原符文彩虹地毯');
    state.runeEquipment.boots.runeId = '';
    assert.equal(state.originalRuneText(part),state.lang.runeUnknown);
});

test('rune layers mix saved, lobby and builtin choices and retain order across removal', async () => {
    const {state, calls} = await fixture();
    const selected = ['snowrider','saved.chest.冰翼','lobby_notes','harmony'];
    for (const id of selected) state.toggleRuneLayer('chest', id);
    state.toggleRuneLayer('chest','primal_fear');
    assert.equal(state.config.localRunes.chest, selected.join('+'));
    state.toggleRuneLayer('chest','lobby_notes');
    assert.equal(state.runeSummary({key:'chest',choices:[{value:'snowrider',zh:'雪花'}]}),'雪花 + saved.chest.冰翼 + harmony');
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body.localRunes,{chest:'snowrider+saved.chest.冰翼+harmony'});
    state.toggleRuneLayer('chest','off');
    assert.equal(state.config.localRunes.chest,undefined);
});

test('identical names stay separate, off overrides a slot, and unbind uses only the displayed UUID', async () => {
    const {state, calls, context} = await fixture();
    const a='chest_fea003f5-8004-413d-b775-0101aaaabbbb', b='chest_fea003f5-8004-413d-b775-0101ccccdddd';
    let current=a;
    context.fetch=async (url, opts) => {
        calls.push({url, body:opts && JSON.parse(opts.body)});
        if (opts) return {status:409,json:async()=>({success:false,runeItemChanged:true})};
        return {ok:true,json:async()=>({versions:{itemRunes:'v7'}, localRunes:{chest:'harmony'},
            runeEquipment:{chest:{name:'Aurora',key:current,runed:true}},
            itemRunes:current===a?{[a]:'snowrider+saved.chest.冰翼'}:{}})};
    };
    state.runeDefaults=false;
    await state.fetchConfig();
    assert.match(state.runeItemTitle('chest'),/Aurora.*aaaabbbb/);
    assert.equal(state.runeLayers('chest').join('+'),'snowrider+saved.chest.冰翼');
    state.toggleRuneLayer('chest','off');
    assert.equal(state.runeBinding('chest'),'off');
    assert.equal(state.runeLayers('chest').length,0);
    assert.equal(state.config.localRunes.chest,'harmony');
    state.editRuneBinding('chest',null);
    assert.equal(state.runeLayers('chest').join('+'),'harmony');
    current=b;
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body,{versions:{itemRunes:'v7'},itemRunes:{[a]:null}});
    assert.equal(state.configSubTab,'runes');
    assert.equal(state.hasUnsavedChanges,true);
    await state.fetchConfig();
    assert.match(state.runeItemTitle('chest'),/Aurora.*ccccdddd/);
    assert.equal(state.runeBinding('chest'),null);
    state.toggleRuneLayer('chest','grand_searing');
    state.config.hideOwnSkyBlockRunes=true;
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body,{versions:{itemRunes:'v7'},hideOwnSkyBlockRunes:true,
        itemRunes:{[b]:'harmony+grand_searing'}});
});

test('selective rune mode only replaces active UUID bindings and is independent of the other player filter', async () => {
    const {state,calls}=await fixture();
    state.config.hideOtherSkyBlockRunes=true;
    state.runeDefaults=false;
    state.runeEquipment={chest:{key:'chest_test',runed:true}};
    state.config.localRunes.chest='snowrider';
    state.setOwnRuneMode('bound');
    assert.equal(state.replacingRune('chest'),false);
    state.editRuneBinding('chest','prancing_pumpkin');
    assert.equal(state.replacingRune('chest'),true);
    assert.equal(state.replacingRune('boots'),false);
    state.editRuneBinding('chest','off');
    assert.equal(state.replacingRune('chest'),false);
    state.setOwnRuneMode('all');
    assert.equal(state.replacingRune('boots'),true);
    state.setOwnRuneMode('original');
    assert.equal(state.replacingRune('chest'),false);
    await state.saveConfig();
    assert.equal(calls.at(-1).body.replaceBoundRunes,false);
    assert.equal(calls.at(-1).body.hideOtherSkyBlockRunes,true);
});

test('missing item UUID never silently changes slot defaults or a saved item', async () => {
    const {state} = await fixture();
    state.runeDefaults=false;
    state.runeEquipment={chest:{key:'',name:'Aurora',runed:false}};
    state.toggleRuneLayer('chest','snowrider');
    state.toggleRuneLayer('boots','rainbow');
    assert.equal(state.hasUnsavedChanges,false);
    assert.equal(state.config.localRunes.chest,undefined);
    state.runeDefaults=true;
    state.toggleRuneLayer('chest','snowrider');
    assert.equal(state.config.localRunes.chest,'snowrider');
    assert.equal(Object.keys(state.config.itemRunes).length,0);
});

test('layout switches persist locally without reloading, testing or saving a draft', async () => {
    const {state, context, calls} = await fixture();
    context.document.documentElement = {dataset:{}};
    const storage = new Map();
    context.localStorage = {setItem: (k,v) => storage.set(k,v)};
    state.setLayout('invalid');
    assert.equal(state.layout, 'side');
    state.config.model = 'draft';
    state.config.apiKey = 'example';
    await state.testConnection();
    const before = calls.length;
    state.toggleLayout();
    assert.equal(context.document.documentElement.dataset.layout, 'top');
    assert.deepEqual([...storage], [['translex-layout','top']]);
    assert.equal(state.testResult.success, true);
    assert.equal(state.hasUnsavedChanges, true);
    assert.equal(state.config.model, 'draft');
    assert.equal(state.sanitizedConfig().layout, undefined);
    context.localStorage.setItem = () => { throw new Error('storage is disabled'); };
    state.toggleLayout();
    assert.equal(state.layout, 'side');
    assert.equal(calls.length, before);
});

test('both layouts expose the same configuration deep links and preserve the welcome flow', async () => {
    const {state, context} = await fixture();
    const html = read('index.html');
    for (const layout of ['side', 'top']) {
        context.document.documentElement = {dataset:{}};
        state.setLayout(layout);
        for (const sub of state.configSubTabs) {
            assert.ok(sub.label);
            assert.ok(html.includes('data-section="' + sub.id + '"'));
            context.location = {hash:'#' + sub.id};
            state.handleHashNavigation();
            assert.equal(state.activeTab, 'config');
            assert.equal(state.configSubTab, sub.id);
        }
        context.location.hash = '#welcome';
        state.handleHashNavigation();
        assert.equal(state.configSubTab, 'api');
        assert.equal(state.showWelcome, true);
        context.location.hash = '#spam';
        state.handleHashNavigation();
        assert.equal(state.activeTab, 'spam');
    }
});

test('trend switching keeps the latest latency and token samples separate', async () => {
    const {state, context} = await fixture();
    assert.equal(state.serverCacheRate, null);
    const latencyHistory = Array.from({length:24}, (_,i) => i + 1);
    const tokenHistory = Array.from({length:35}, (_,i) => 100 + i);
    context.fetch = async () => ({ok:true, json:async () => ({latencyHistory, tokenHistory})});
    await state.fetchMetrics();
    assert.deepEqual(Array.from(state.trendSeries), latencyHistory.slice(-20));
    state.trendMode = 'tokens';
    assert.deepEqual(Array.from(state.trendSeries), tokenHistory.slice(-30));
    context.fetch = async () => ({ok:false,status:503});
    await state.fetchMetrics();
    assert.equal(state.metricsError, true);
    assert.equal(state.trendSeries.at(-1), 134);
});

test('the dashboard template binds cache diagnostics and accepts a ten-entry limit', async () => {
    const {context} = await fixture();
    const html = read('index.html');
    const app = html.slice(html.indexOf('<div id="app"'), html.lastIndexOf('</div>') + 6);
    const errors = [];
    const render = context.Vue.compile(app, {
        // No browser DOM in this test. The template uses literal && in Vue expressions.
        decodeEntities: value => value,
        onError: error => errors.push(error.message)
    });
    assert.equal(typeof render, 'function');
    assert.deepEqual(errors, []);
    assert.match(app, /config\.cacheMaxEntries"[^>]*min="1"[^>]*step="1"/);
    assert.match(app, /!config\.enableCachePersistence && metrics\.cacheDiagnostics\.pendingEntries > 0/);
});

test('cache size, pending changes and lookups remain separate from translation sends', async () => {
    const {state, context} = await fixture();
    assert.equal(state.metrics.cacheDiagnostics.memoryEntries, 0);
    assert.equal(state.labelSendRows.length, 0);
    context.fetch = async () => ({ok:true, json:async () => ({cacheDiagnostics:{
        memoryEntries:10, indexedEntries:1024, pendingEntries:15, translationHttpSends:5,
        labelSends:{'bossbar.title':{requests:2,templates:4,retries:1},'entity.name':{requests:3,templates:21,retries:0}},
        lookups:{'item.line':{validHit:32, legacyMigrated:0, rejected:0, miss:1}}
    }})});
    await state.fetchMetrics();
    const cache = state.metrics.cacheDiagnostics;
    assert.equal(cache.memoryEntries, 10);
    assert.equal(cache.indexedEntries, 1024);
    assert.equal(cache.pendingEntries, 15);
    assert.equal(cache.translationHttpSends, 5);
    assert.equal(state.labelSendRows.length, 2);
    assert.equal(state.labelSendRows[0].label, 'BossBar');
    assert.equal(state.labelSendRows[0].retries, 1);
    assert.equal(state.labelSendRows[1].requests, 3);
    assert.equal(state.labelSendRows[1].templates, 21);
    assert.equal(state.cacheDiagnosticRows[0].validHit, 32);
    state.config.cacheMaxEntries = 10;
    assert.equal(state.sanitizedConfig().cacheMaxEntries, 10);
});

test('local connection is independent of AI status and only applied presets are tested', async () => {
    const {state, calls} = await fixture();
    state.connectSSE();
    state.eventSource.onopen();
    assert.equal(state.connected, true);
    assert.equal(state.aiStatus, state.lang.aiMissing);
    state.config.apiKey = 'dummy';
    state.selectedPreset = 'B';
    await state.testConnection();
    assert.equal(calls.at(-1).body.activePreset, '');
    assert.equal(calls.at(-1).body.model, 'A');
    assert.equal(state.aiStatus, state.lang.aiPassed);
    state.config.targetLanguage = 'English';
    assert.equal(state.aiStatus, state.lang.aiPassed);
    state.applyPreset();
    assert.equal(state.testResult, null);
    await state.testConnection();
    assert.equal(calls.at(-1).body.activePreset, 'B');
    assert.equal(calls.at(-1).body.model, 'B');
    state.config.clearApiKey = true;
    const before = calls.length;
    await state.testConnection();
    assert.equal(calls.length, before);
    assert.equal(state.aiStatus, state.lang.aiClear);
});

test('late response cannot replace the result for a newer model', async () => {
    const {state, context} = await fixture();
    state.config.apiKey = 'dummy';
    const normalFetch = context.fetch;
    let resolve;
    context.fetch = () => new Promise(done => { resolve = done; });
    const pending = state.testConnection();
    state.config.model = 'C';
    assert.equal(state.aiStatus, state.lang.aiChanged);
    context.fetch = normalFetch;
    await state.testConnection();
    resolve({json:async () => ({success:false})});
    await pending;
    assert.equal(state.aiStatus, state.lang.aiPassed);
    await state.fetchConfig();
    assert.equal(state.testResult, null);
});

test('tagged NPC translation can be disabled independently of Ravengard', async () => {
    const {state, calls} = await fixture();
    assert.equal(state.config.enableNpcTranslation, true);
    state.config.enableNpcTranslation = false;
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body, {versions:{connection:'v1'}, enableNpcTranslation:false});
});

test('hint settings are independent of connection testing and translation mode', async () => {
    const {state, calls} = await fixture();
    assert.equal(state.config.itemHintMode, 'auto');
    assert.deepEqual(Array.from(state.itemHintOptions, o => o.value), ['auto', 'always', 'off']);
    state.config.itemHintMode = 'always';
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body, {versions:{connection:'v1'}, itemHintMode:'always'});
});

test('saving an unrelated option keeps the test for the same server connection version', async () => {
    const {state, context} = await fixture();
    context.location = {hash:'#welcome'};
    state.handleHashNavigation();
    assert.equal(state.activeTab, 'config');
    assert.equal(state.configSubTab, 'api');
    let version = 'same';
    context.fetch = async url => ({
        ok:true, status:200, json:async () => url.startsWith('/api/config?')
            ? {versions:{connection:version}, model:'A', apiUrl:'https://example.invalid', apiKeySet:true}
            : {success:true}
    });
    await state.fetchConfig();
    await state.testConnection();
    state.config.enableNpcTranslation = false;
    await state.saveConfig();
    assert.equal(state.aiStatus, state.lang.aiPassed);
    version = 'other';
    state.config.itemHintMode = 'always';
    await state.saveConfig();
    assert.equal(state.aiStatus, state.lang.aiUntested);
});

test('save sends only changed values, and conflicts preserve edits', async () => {
    const {state, calls, context} = await fixture();
    state.config.enableConfigShortcut = true;
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body, {versions:{connection:'v1'}, enableConfigShortcut:true});
    assert.equal(state.configConflict, true);
    assert.equal(state.hasUnsavedChanges, true);
    context.confirm = () => false;
    await state.reloadConfig();
    assert.equal(state.config.enableConfigShortcut, true);
});

test('saving a masked connection as a preset copies only by reference', async () => {
    const {state, calls} = await fixture();
    state.config.apiKeySet = true;
    state.newPresetName = 'Copy';
    state.savePreset();
    await state.saveConfig();
    const saved = calls.at(-1).body;
    assert.equal(saved.activePreset, 'Copy');
    assert.equal(saved.presets.at(-1).copyKeyFrom, '');
    assert.equal(saved.presets.at(-1).apiKey, '');
    assert.equal(saved.apiKey, undefined);
    state.config.apiUrl = 'https://other.invalid';
    state.newPresetName = 'Different endpoint';
    state.savePreset();
    assert.equal(state.config.activePreset, 'Copy');
});

test('compact interval zero survives a round trip', async () => {
    const {state, context} = await fixture();
    context.fetch = async () => ({ok:true,json:async () => ({compactTimeSeconds:0,versions:{}})});
    await state.fetchConfig();
    assert.equal(state.config.compactTimeSeconds, 0);
    assert.equal(state.sanitizedConfig().compactTimeSeconds, 0);
});

test('unfinished spam filters are inactive and cannot be saved', async () => {
    const {state, calls} = await fixture();
    state.addSpamFilter();
    const count = calls.length;
    assert.equal(state.spamFilters.at(-1).state, 'NORMAL');
    state.spamFilters.at(-1).state = 'HIDDEN';
    state.spamFilters.at(-1).patternString = '  ';
    await state.saveSpamFilters();
    assert.equal(calls.length, count);
    assert.equal(state.spamSaving, false);
});

test('a configuration read error protects the on-disk file', async () => {
    const {state, calls, context} = await fixture();
    context.fetch = async () => ({ok:true,json:async () => ({versions:{},readError:true})});
    await state.fetchConfig();
    state.config.model = 'changed';
    const count = calls.length;
    assert.equal(state.configReadError,true);
    await state.saveConfig();
    assert.equal(state.configSaving,false);
    assert.equal(calls.length,count);
});

test('chat copying defaults keep names and folded counts, never an implicit button', async () => {
    const {state, calls} = await fixture();
    const cfg = state.config;
    assert.equal(cfg.chatCopyTrigger, 'right');
    assert.equal(cfg.chatCopyKeepName, true);
    assert.equal(cfg.chatCopyKeepCount, true);
    assert.equal(cfg.chatCopyKeepButton, false);
    assert.equal(state.copyPreview, '[NPC] Alex: 欢迎回来！ (x3)');
    cfg.chatCopyKeepName = false;
    cfg.chatCopyKeepCount = false;
    cfg.chatCopyKeepButton = true;
    cfg.chatCopyTrigger = 'ctrl_right';
    assert.equal(state.copyPreview, '[翻译] 欢迎回来！');
    cfg.buttonStyle = 'COMPACT';
    assert.equal(state.copyPreview, '欢迎回来！ [T]');
    cfg.enableTranslateButton = false;
    assert.equal(state.copyPreview, '欢迎回来！');
    await state.saveConfig();
    const saved = calls.at(-1).body;
    assert.equal(saved.chatCopyTrigger,'ctrl_right');
    assert.equal(saved.chatCopyKeepName,false);
    assert.equal(saved.chatCopyKeepCount,false);
    assert.equal(saved.chatCopyKeepButton,true);
});

test('saved copy preferences reload without replacing false values', async () => {
    const {state, context} = await fixture();
    context.fetch = async () => ({ok:true,json:async () => ({
        chatCopyTrigger:'off', chatCopyKeepName:false, chatCopyKeepCount:false, chatCopyKeepButton:true,
        versions:{}
    })});
    await state.fetchConfig();
    assert.equal(state.copyPreview, state.lang.copyDisabled);
    assert.equal(state.config.chatCopyKeepCount, false);
    assert.equal(state.config.chatCopyKeepName, false);
    assert.equal(state.config.chatCopyKeepButton, true);
    assert.equal(state.hasUnsavedChanges, false);
    for (const key of ['Trigger','KeepName','KeepCount','KeepButton']) {
        assert.ok(read('index.html').includes('v-model="config.chatCopy' + key + '"'));
    }
});

test('usage separates retries, missing rows and unknown provider data', async () => {
    const {state, context} = await fixture();
    assert.equal(state.usageRows.length, 0);
    assert.equal(state.sanitizedConfig().backgroundInputTokensPerMinute, 0);
    state.config.backgroundInputTokensPerMinute = 6700;
    assert.equal(state.sanitizedConfig().backgroundInputTokensPerMinute, 6700);
    const sample = {first:1, retries:1, supplements:1, templates:7, filtered:3, paused:4, estimatedInput:23};
    context.fetch = async () => ({ok:true, json:async () => ({cacheDiagnostics:{traffic:{
        ENTITY:{...sample, reportedRequests:1, reported:321, queueP95ms:57},
        BOSSBAR:{...sample, reportedRequests:0}
    }}})});
    await state.fetchMetrics();
    assert.equal(state.usageRows[0].queue, '57 ms');
    assert.equal(state.usageRows[0].actual, '321 (1/3)');
    assert.equal(state.usageRows[1].actual, state.lang.usageUnknown);
    assert.equal(state.usageRows[1].queue, '—');
    assert.match(read('index.html'), /v-model.number="config.backgroundInputTokensPerMinute".*min="0"/);
    assert.match(read('index.html'), /v-for="row in usageRows"/);
});

test('ShaftComm has no implicit actions, edits only its settings and keeps a rejected draft', async () => {
    const {state, context} = await fixture();
    const schema = {
        groups:[
            {id:'NOTICES', features:['GUILD','NOTIFY'], fields:[{id:'noticeSeconds'}]},
            {id:'JOIN', features:['REQUEST'], fields:[{id:'trusted'}]}
        ],
        zh:{'group.JOIN':'加入', invalid:'请检查 %s', 'field.trusted':'信任玩家'},
        en:{'group.JOIN':'Join', invalid:'Check %s', 'field.trusted':'Trusted players'}
    };
    const sent = [];
    context.fetch = async (url, opts) => {
        if (url.startsWith('/api/config/save')) {
            sent.push(JSON.parse(opts.body));
            return {status:400, json:async () => ({success:false, shaftField:'trusted'})};
        }
        return {ok:true, json:async () => ({
            shaftSchema:schema, versions:{shaft:'v1', connection:'v1'},
            shaft:{enabled:false, features:[], noticeSeconds:15, trusted:''}
        })};
    };
    await state.fetchConfig();
    assert.equal(state.hasUnsavedChanges, false);
    assert.equal(state.config.shaft.enabled, false);
    state.config.shaft.enabled = true;
    assert.deepEqual(Array.from(state.config.shaft.features), []);
    state.setShaftFeature('NOTIFY', true);
    state.setShaftFeature('GUILD', true);
    state.setShaftFeature('REQUEST', true);
    state.setShaftFeature('REQUEST', false);
    state.setShaftFeature('UNKNOWN', true);
    state.config.shaft.trusted = 'Bad Name';
    await state.saveConfig();
    assert.deepEqual(sent, [{versions:{shaft:'v1', connection:'v1'},
        shaft:{enabled:true, features:['GUILD','NOTIFY'], noticeSeconds:15, trusted:'Bad Name'}}]);
    assert.equal(state.configSubTab, 'shaft');
    assert.equal(state.shaftSection.id, 'JOIN');
    assert.equal(state.hasUnsavedChanges, true);
    assert.equal(state.toasts.at(-1).message, '请检查 信任玩家');
    state.currentLang = 'en';
    assert.equal(state.shaftText['group.JOIN'], 'Join');
    assert.equal(state.config.shaft.trusted, 'Bad Name');
    assert.match(read('index.html'), /@update:model-value="setShaftFeature/);
});

test('edits to other settings preserve stored ShaftComm actions', async () => {
    const {state, calls, context} = await fixture();
    const saved = {enabled:false, features:['NOTIFY','SKYOCEAN'], joinDelayMs:0};
    const fetch = context.fetch;
    context.fetch = (url, opts) => opts ? fetch(url, opts) : Promise.resolve({
        ok:true, json:async () => ({versions:{shaft:'v4'}, shaft:saved})
    });
    await state.fetchConfig();
    assert.equal(state.config.shaft.joinDelayMs, 0);
    state.config.enableChatCompact = false;
    await state.saveConfig();
    assert.deepEqual(calls.at(-1).body, {versions:{shaft:'v4'}, enableChatCompact:false});
});
