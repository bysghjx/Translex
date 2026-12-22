/* ============================================================
   Translex Web UI — 全局组件（v2.1）
   在 Vue.createApp 之前注册。i18n 通过 inject('lang') 获取。
   v-model 用 modelValue + update:modelValue 约定。
   ============================================================ */

/* 通用开关行：label + 描述 + toggle */
window.TranslexComponents = function(app) {
app.component('toggle-row', {
    props: { label: String, desc: String, modelValue: Boolean },
    emits: ['update:modelValue'],
    template: `
    <label class="toggle-row">
        <div>
            <div class="text-sm" style="color:var(--text-primary)">{{ label }}</div>
            <div v-if="desc" class="text-xs mt-0.5" style="color:var(--text-muted)">{{ desc }}</div>
        </div>
        <input type="checkbox" :checked="modelValue"
               @change="$emit('update:modelValue', $event.target.checked)"
               class="toggle-switch">
    </label>`
});

/* 通用下拉：label + 描述 + select */
app.component('select-field', {
    props: {
        label: String, desc: String, modelValue: [String, Number],
        options: { type: Array, default: () => [] }, // [{value, label}]
    },
    emits: ['update:modelValue'],
    template: `
    <label class="select-row">
        <span v-if="label" class="input-label">{{ label }}</span>
        <select :value="modelValue" @change="$emit('update:modelValue', $event.target.value)" class="input-field">
            <option v-for="o in options" :key="o.value" :value="o.value">{{ o.label }}</option>
        </select>
        <span v-if="desc" class="field-help">{{ desc }}</span>
    </label>`
});

/* The two layouts arrange the same statistics and one active trend chart. */
app.component('stat-card', {
    props: { label: String, value: [String, Number], accent: String, icon: String, unit: String },
    template: `
    <div class="stat">
        <span><ui-icon v-if="icon" :name="icon"></ui-icon>{{ label }}</span>
        <strong :class="accent ? 'text-' + accent : ''">
            {{ typeof value === 'number' ? value.toLocaleString() : value }}
            <small v-if="unit && value !== '—'">{{ unit }}</small>
        </strong>
    </div>`
});

app.component('trend-chart', {
    props: { values: Array, mode: String, layout: String, dark: Boolean, label: String },
    template: `<div class="trend-plot" role="img" :aria-label="label + ' · ' + values.join(', ')"></div>`,
    mounted() {
        const css = getComputedStyle(this.$el);
        const latency = this.mode === 'latency';
        const color = css.getPropertyValue('--chart').trim();
        const options = {
            chart: {
                type:latency ? 'area' : 'bar', height:this.$el.clientHeight, fontFamily:'inherit', parentHeightOffset:0,
                redrawOnParentResize:false, redrawOnWindowResize:false,
                toolbar:{show:false}, zoom:{enabled:false}, animations:{enabled:false},
                foreColor:css.getPropertyValue('--text-muted').trim(),
            },
            series:this.series(),
            colors:[color],
            dataLabels:{enabled:false},
            markers:{size:this.values.length === 1 ? 4 : 0},
            stroke:{width:latency ? 2.5 : 0, curve:this.layout === 'side' ? 'smooth' : 'straight'},
            fill:latency ? {type:'gradient',gradient:{opacityFrom:0.42,opacityTo:0.03,stops:[0,100]}} : {opacity:1},
            plotOptions:{bar:{borderRadius:2,columnWidth:'60%'}},
            grid:{borderColor:css.getPropertyValue('--border-color').trim(),strokeDashArray:4,padding:{left:4,right:12}},
            xaxis:{
                type:'numeric', tickAmount:Math.min(this.values.length - 1, 5) || 1,
                labels:{formatter:v => '#' + Math.round(v)}, axisTicks:{show:false}, axisBorder:{show:false}
            },
            yaxis:{min:0,tickAmount:4,labels:{formatter:v => Math.round(v).toLocaleString()}},
            tooltip:{theme:this.dark ? 'dark' : 'light', y:{formatter:v => v + (latency ? ' ms' : ' tok')}}
        };
        this.chart = Vue.markRaw(new ApexCharts(this.$el, options));
        this.chart.render();
        // Own the resize lifecycle: delayed Apex callbacks may otherwise run after a tab or layout switch.
        let width = this.$el.clientWidth, height = this.$el.clientHeight;
        this.observer = new ResizeObserver(() => {
            const el = this.$el;
            if (!el.isConnected || !el.clientWidth || (width === el.clientWidth && height === el.clientHeight)) return;
            width = el.clientWidth;
            height = el.clientHeight;
            this.chart.updateOptions({chart:{height, width}}, false, false);
        });
        this.observer.observe(this.$el);
    },
    methods:{
        series() { return [{name:this.label, data:this.values.map((y,i) => ({x:i+1,y}))}]; }
    },
    watch:{
        values(next, prev) {
            if (next.length === prev.length && next.every((v,i) => v === prev[i])) return;
            this.chart.updateOptions({series:this.series(), xaxis:{tickAmount:Math.min(next.length - 1, 5) || 1}});
        }
    },
    beforeUnmount() { this.observer?.disconnect(); this.chart?.destroy(); }
});

/* 控制台面板（Debug 用，单一实例，消除 footer 重复） */
app.component('console-panel', {
    props: {
        lines: { type: Array, default: () => [] },
        levelFilter: { type: String, default: 'all' },
        showFilter: { type: Boolean, default: true },
        emptyText: { type: String, default: '' },
        liveLabel: { type: String, default: '' },
        clearLabel: String,
    },
    emits: ['update:levelFilter', 'clear'],
    template: `
    <div class="card-panel flex flex-col" style="min-height: 55vh;">
        <div class="flex items-center justify-between px-4 py-3 border-b" style="border-color:var(--border-color)">
            <div class="flex items-center gap-2 text-sm" style="color:var(--text-secondary)">
                <ui-icon name="console"></ui-icon>
                <span>{{ liveLabel }}</span>
                <span style="color:var(--text-muted)">({{ lines.length }})</span>
            </div>
            <div class="flex items-center gap-3">
                <select v-if="showFilter" :value="levelFilter"
                        @change="$emit('update:levelFilter', $event.target.value)"
                        class="text-xs rounded px-2 py-1" style="background:var(--bg-input);border:1px solid var(--border-color);color:var(--text-secondary)">
                    <option value="all">ALL</option>
                    <option value="DEBUG">DEBUG</option>
                    <option value="INFO">INFO</option>
                    <option value="WARN">WARN</option>
                    <option value="ERROR">ERROR</option>
                </select>
                <button @click="$emit('clear')" class="text-xs hover:opacity-80" style="color:var(--text-muted)">{{ clearLabel }}</button>
            </div>
        </div>
        <div ref="termEl" class="terminal p-4 flex-1 overflow-y-auto" style="max-height: 62vh;">
            <div v-for="(line, i) in lines" :key="i" :class="'log-' + line.level.toLowerCase()">
                <span class="log-time">[{{ line.timestamp }}]</span>
                <span class="badge" :style="badgeStyle(line.level)">{{ line.level }}</span>
                {{ line.message }}
            </div>
            <div v-if="lines.length === 0" class="log-time select-none">{{ emptyText }}</div>
        </div>
    </div>`,
    methods: {
        badgeStyle(level) {
            const m = { ERROR:'var(--danger)', WARN:'var(--warning)', INFO:'var(--accent)', DEBUG:'#6b7280' };
            const c = m[level] || 'var(--text-muted)';
            return `display:inline-block;min-width:42px;padding:0 6px;margin:0 6px;border-radius:4px;font-size:10px;font-weight:600;color:${c};border:1px solid ${c}40`;
        }
    },
    watch: {
        lines() { this.$nextTick(() => { const el = this.$refs.termEl; if (el) el.scrollTop = el.scrollHeight; }); }
    }
});

/* Spam 过滤器行 */
app.component('filter-row', {
    props: {
        modelValue: { type: Object, required: true }, // {name, patternString, type, state, formatted}
        placeholders: { type: Object, default: () => ({}) },
    },
    emits: ['update:modelValue', 'remove'],
    template: `
    <div class="filter-row">
        <input :value="modelValue.name" @input="update('name', $event.target.value)" class="input-field" :placeholder="placeholders.name">
        <input :value="modelValue.patternString" @input="update('patternString', $event.target.value)" class="input-field font-mono text-xs" :placeholder="placeholders.pattern">
        <select :value="modelValue.type" @change="update('type', $event.target.value)" class="input-field select-field text-xs">
            <option value="STARTSWITH">StartsWith</option>
            <option value="CONTAINS">Contains</option>
            <option value="REGEX">Regex</option>
        </select>
        <select :value="modelValue.state" @change="update('state', $event.target.value)" class="input-field select-field text-xs"
                :style="modelValue.state==='HIDDEN' ? 'color:var(--danger)' : modelValue.state==='SEPARATE' ? 'color:var(--accent)' : ''">
            <option value="NORMAL">Normal</option>
            <option value="HIDDEN">Hidden</option>
            <option value="SEPARATE">Separate</option>
        </select>
        <label class="flex items-center justify-center gap-1 text-xs cursor-pointer select-none whitespace-nowrap" style="color:var(--text-muted)">
            <span class="help-badge" :title="placeholders.colorHelp">?</span>
            <input type="checkbox" :checked="modelValue.formatted" @change="update('formatted', $event.target.checked)" class="toggle-switch" style="transform:scale(0.65)">
        </label>
        <button @click="$emit('remove')" class="btn btn-danger !p-1.5 !rounded-lg text-xs" :title="placeholders.delete"><ui-icon name="trash"></ui-icon></button>
    </div>`,
    methods: {
        update(key, val) { this.$emit('update:modelValue', { ...this.modelValue, [key]: val }); }
    }
});

/* 抓包手风琴（整块） */
app.component('trace-accordion', {
    props: { emptyText: String, traces: { type: Array, default: () => [] }, debug: { type: Boolean, default: false } },
    emits: ['toggle'],
    template: `
    <div class="space-y-3">
        <div v-if="traces.length === 0" class="card-panel p-8 text-center" style="color:var(--text-muted)">{{ emptyText }}</div>
        <div v-for="(trace, idx) in traces" :key="trace.id" class="card-panel overflow-hidden">
            <button :aria-expanded="trace.expanded" @click="$emit('toggle', idx)"
                    class="trace-heading w-full flex items-center gap-4 px-5 py-3.5 text-left transition-colors" style="border:none;background:transparent">
                <span class="w-2 h-2 rounded-full shrink-0"
                      :style="{ background: trace.success ? 'var(--success)' : 'var(--danger)' }"></span>
                <span class="text-xs font-mono shrink-0 w-20" style="color:var(--text-muted)">{{ trace.timestamp }}</span>
                <span class="text-xs font-semibold shrink-0 w-14" style="color:var(--text-secondary)">{{ trace.method }}</span>
                <span class="text-sm truncate flex-1" style="color:var(--text-secondary)">{{ trace.url }}</span>
                <span v-if="trace.processingFormat" class="text-xs shrink-0 px-1.5 py-0.5 rounded"
                      :style="{ color: trace.processingFormat==='TSP' ? 'var(--accent)' : 'var(--text-muted)', border:'1px solid ' + (trace.processingFormat==='TSP' ? 'var(--accent)' : 'var(--border-color)') }">
                    {{ trace.processingFormat }}
                </span>
                <span class="text-xs shrink-0" style="color:var(--text-muted)">{{ trace.durationMs }}ms</span>
                <span v-if="trace.estimatedTokens > 0" class="text-xs shrink-0" style="color:var(--success)">~{{ fmt(trace.estimatedTokens) }} tok</span>
                <span v-if="trace.hasTokenData" class="text-xs shrink-0" style="color:var(--accent)">{{ fmt(trace.promptTokens + trace.completionTokens) }} tok</span>
                <span class="shrink-0 transition-transform" :style="{ transform: trace.expanded ? 'rotate(180deg)' : 'rotate(0deg)', color:'var(--text-muted)' }"><ui-icon name="chevron"></ui-icon></span>
            </button>
            <div class="accordion-body" v-if="trace.expanded">
                <div class="px-5 pb-4 space-y-3 border-t pt-3" style="border-color:var(--border-color)">
                    <div v-if="trace.estimatedTokens > 0" class="text-xs flex items-center gap-3 flex-wrap" style="color:var(--text-secondary)">
                        <span>~{{ fmt(trace.estimatedTokens) }} tok</span>
                        <span v-if="trace.estimatedSystemPromptTokens > 0" style="color:var(--text-muted)">
                            (sys ~{{ fmt(trace.estimatedSystemPromptTokens) }} + payload ~{{ fmt(trace.estimatedPayloadTokens) }})
                        </span>
                    </div>
                    <div>
                        <div class="text-xs font-semibold mb-1.5" style="color:var(--accent)">Request</div>
                        <pre class="trace-pre text-xs rounded-lg p-3 font-mono" style="background:var(--bg-input);color:var(--text-secondary)">{{ pretty(trace.requestBody) }}</pre>
                    </div>
                    <div v-if="isTspTrace(trace) && (debug || hasStoredProcessing(trace))" style="max-height:280px;overflow-y:auto">
                        <div class="text-xs font-semibold mb-1.5" style="color:var(--warning)">
                            {{ trace.processingFormat || 'TSP' }} Processing（原文 / 过滤后 / 编码模板）
                        </div>
                        <div v-if="processingLines(trace).length">
                            <div v-for="line in processingLines(trace)" :key="line.idx" class="text-xs space-y-0.5 rounded-lg p-2 mb-1.5" style="background:var(--bg-input)">
                            <div class="font-mono" style="color:var(--text-muted)">[{{ line.idx }}] {{ line.format || trace.processingFormat || 'TSP' }}</div>
                            <div v-if="line.orig"><span style="color:var(--text-muted)">原文:</span> <span style="color:var(--text-secondary)">{{ line.orig }}</span></div>
                            <div v-if="line.glossed"><span style="color:var(--text-muted)">过滤后:</span> <span style="color:var(--success)">{{ line.glossed }}</span></div>
                            <div><span style="color:var(--text-muted)">{{ line.format || trace.processingFormat || 'TSP' }}:</span> <span style="color:var(--accent)">{{ line.encoded }}</span></div>
                            </div>
                        </div>
                        <div v-else class="text-xs rounded-lg p-3" style="background:var(--bg-input);color:var(--text-muted)">
                            未捕获逐行处理数据，显示本次请求中的 TSP 编码载荷：
                            <pre class="trace-pre mt-2 whitespace-pre-wrap" style="color:var(--text-secondary)">{{ tspPayload(trace) }}</pre>
                        </div>
                    </div>
                    <div>
                        <div class="text-xs font-semibold mb-1.5" style="color:var(--success)">Response</div>
                        <pre class="trace-pre text-xs rounded-lg p-3 font-mono" style="background:var(--bg-input);color:var(--text-secondary)">{{ prettyResponse(trace) }}</pre>
                    </div>
                    <div v-if="trace.hasTokenData" class="text-xs space-y-1.5 rounded-lg p-3 mt-2" style="background:var(--bg-input)">
                        <div class="grid grid-cols-2 gap-x-4 gap-y-1">
                            <span style="color:var(--text-secondary)">prompt</span>
                            <span class="text-right" style="color:var(--success)">{{ trace.promptTokens }}</span>
                            <span style="color:var(--text-secondary)">completion</span>
                            <span class="text-right" style="color:var(--accent)">{{ trace.completionTokens }}</span>
                            <span v-if="trace.reasoningTokens > 0" style="color:var(--text-secondary)">reasoning</span>
                            <span v-if="trace.reasoningTokens > 0" class="text-right" style="color:var(--danger)">{{ trace.reasoningTokens }}</span>
                            <span style="color:var(--text-secondary)">cached</span>
                            <span class="text-right" style="color:var(--text-muted)">{{ trace.cachedTokens > 0 ? trace.cachedTokens : '—' }}</span>
                        </div>
                        <div class="border-t pt-1.5 flex justify-between" style="border-color:var(--border-color)">
                            <span style="color:var(--text-secondary)">total</span>
                            <span class="font-semibold" style="color:var(--warning)">{{ trace.totalTokens || (trace.promptTokens + trace.completionTokens) }} tok</span>
                        </div>
                    </div>
                </div>
            </div>
        </div>
    </div>`,
    methods: {
        fmt(n) { if (!n) return '0'; if (n >= 1e6) return (n/1e6).toFixed(1)+'M'; if (n >= 1e3) return (n/1e3).toFixed(1)+'k'; return String(n); },
        pretty(s) { if (!s) return ''; try { return JSON.stringify(JSON.parse(s), null, 2); } catch(e) { return s; } },
        parseDebugLines(s) { if (!s) return []; try { return JSON.parse(s); } catch(e) { return []; } },
        processingLines(trace) {
            if (Array.isArray(trace.debugLines)) return trace.debugLines;
            if (typeof trace.debugLines === 'string') return this.parseDebugLines(trace.debugLines);
            return [];
        },
        hasStoredProcessing(trace) {
            if (!trace) return false;
            if (this.processingLines(trace).length > 0) return true;
            return typeof trace.debugLines === 'string' && trace.debugLines.trim() !== '';
        },
        tspPayload(trace) {
            try {
                const body = JSON.parse(trace.requestBody || '{}');
                const messages = Array.isArray(body.messages) ? body.messages : [];
                const payload = [...messages].reverse().find(m =>
                    m && m.role === 'user' && typeof m.content === 'string');
                return payload ? payload.content : this.pretty(trace.requestBody);
            } catch (e) {
                return trace.requestBody || '';
            }
        },
        isTspTrace(trace) {
            return trace.processingFormat === 'TSP' || trace.processingFormat === 'HYBRID'
                || this.tspPayload(trace).includes('[[');
        },
        // debug 模式显示完整 response body；非 debug 只保留 choices/model，去掉 id/object/created/usage 等元数据
        prettyResponse(trace) {
            if (this.debug) return this.pretty(trace.responseBody);
            try {
                const obj = JSON.parse(trace.responseBody);
                const slim = {};
                if (obj.model) slim.model = obj.model;
                if (obj.choices) slim.choices = obj.choices;
                return this.pretty(JSON.stringify(slim));
            } catch (e) {
                return this.pretty(trace.responseBody);
            }
        }
    }
});

/* API Key 输入（不回显密钥，只显示服务端返回的掩码） */
app.component('api-key-input', {
    props: {
        modelValue: String,
        placeholder: String,
        hint: String,
        hasSaved: { type: Boolean, default: false },
        masked: { type: String, default: '' },
    },
    emits: ['update:modelValue', 'clear'],
    inject: ['lang'],
    data() { return { show: false }; },
    computed: {
        parentConfig() { return this.$parent && this.$parent.config ? this.$parent.config : null; },
        savedMask() {
            return this.masked || (this.parentConfig && this.parentConfig.apiKeyMasked) || '';
        },
        hasSavedKey() {
            return this.hasSaved
                || !!this.savedMask
                || !!(this.parentConfig && this.parentConfig.apiKeySet);
        },
        isPlaceholder() { return !this.modelValue || this.modelValue === 'YOUR_API_KEY_HERE'; },
        inputType() { return this.isPlaceholder ? 'text' : (this.show ? 'text' : 'password'); },
        inputPlaceholder() {
            if (this.isPlaceholder && this.hasSavedKey) {
                return this.savedMask ? this.lang().apiSaved + ' · ' + this.savedMask : this.lang().keyStored;
            }
            return this.placeholder;
        }
    },
    methods: {
        clearSaved() {
            this.show = false;
            this.$emit('update:modelValue', '');
            this.$emit('clear');
            // The current index template only uses v-model. Keep an explicit
            // clear action observable by the root app without exposing a key.
            window.dispatchEvent(new CustomEvent('translex-clear-api-key'));
        }
    },
    template: `
    <div>
        <div class="relative">
            <input id="api-key" autocomplete="off" spellcheck="false" :type="inputType" :value="modelValue" @input="$emit('update:modelValue', $event.target.value)"
                   class="input-field font-mono" :class="{ 'pr-24': !isPlaceholder || hasSavedKey }" :placeholder="inputPlaceholder">
            <button v-if="!isPlaceholder" @click="show = !show" :aria-label="show ? lang().hideKey : lang().showKey"
                    class="absolute right-2 top-1/2 -translate-y-1/2 text-xs px-2 py-1 hover:opacity-80"
                    style="color:var(--text-muted)"><ui-icon :name="show ? 'eye-off' : 'eye'"></ui-icon></button>
            <button v-if="isPlaceholder && hasSavedKey" type="button" @click="clearSaved"
                    class="absolute right-2 top-1/2 -translate-y-1/2 text-xs px-2 py-1 hover:opacity-80"
                    style="color:var(--danger)">{{ lang().clearKey }}</button>
        </div>
        <div v-if="isPlaceholder && !hasSavedKey" class="field-help">{{ hint }}</div>
    </div>`
});

/* 保存按钮（带 spinner） */
app.component('save-button', {
    props: { loading: Boolean, loadingText: { type: String, default: '...' }, text: String },
    template: `
    <button class="btn btn-primary" :disabled="loading">
        <span v-if="loading" class="inline-block w-4 h-4 border-2 rounded-full animate-spin"
              style="border-color:rgba(0,0,0,0.2);border-top-color:transparent"></span>
        <ui-icon v-else name="save"></ui-icon>
        <slot>{{ loading ? loadingText : text }}</slot>
    </button>`
});
};
