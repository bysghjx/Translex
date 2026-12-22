/* ============================================================
   Translex Web UI — 应用主逻辑（v2.1）
   依赖：Vue 3 (vue.global.prod.js)、components.js（TranslexComponents）
   ============================================================ */
const { createApp } = Vue;

/* ── 安全访问 localStorage（跟踪防护/隐私模式可能抛 SecurityError） ── */
function safeStorage(op, key, val) {
    try { return op === 'getItem' ? localStorage.getItem(key) : localStorage.setItem(key, val); }
    catch(e) { return op === 'getItem' ? null : undefined; }
}

/* ── i18n 字典（zh/en） ── */
const I18N_DICT = {
    zh: {
        subtitle: 'AI 翻译控制面板',
        workspace: '工作区', developer: '开发工具', spamTab: '消息过滤',
        layoutSide: '山野侧栏', layoutTop: '紧凑顶栏', switchLayout: '切换布局',
        session: '本次会话', trend: '请求趋势', latency: '响应延迟', lastRequest: '最近一次',
        inputCache: '服务端输入缓存', hit: '命中', miss: '未命中', rate: '命中率',
        actualTokens: '实际 Token 用量', cacheHits: '本地缓存命中', details: '展开详情', collapse: '收起',
        noSamples: '等待翻译请求', noUsage: '暂无服务商用量数据', metricsError: '指标更新失败，请重试',
        shaftUnavailable: '当前客户端未提供 ShaftComm 配置。',
        advanced: '高级参数', sources: '翻译来源', cloud: '云端服务', protocol: '样式与协议',
        apiSaved: '已保存', keyStored: '已保存密钥，留空保持不变', clearKey: '清除',
        copySection:'聊天复制', copyTrigger:'触发方式', copyRight:'右键', copyCtrl:'Ctrl + 右键',
        copyKeepName:'保留玩家名和 NPC 名', copyKeepCount:'保留折叠次数', copyKeepButton:'保留翻译按钮文字',
        copyNameDesc:'关闭后只省略能识别的名字，保留消息正文。', copyCountDesc:'例如重复 3 次的消息会带上 (x3)。',
        copyButtonDesc:'只复制可见的按钮文字，不包含点击命令。', copyExample:'欢迎回来！',
        copyTranslateLabel:'[翻译]', copyPreviewLabel:'复制预览', copyDisabled:'已关闭聊天复制',
        itemHints: '物品翻译快捷键提示', hintsAuto: '新手提示（成功翻译 3 次后隐藏）', hintsAlways: '始终提示', hintsOff: '关闭',
        connected: '已连接', disconnected: '未连接', switchLangHint: '切换语言',
        localOnline: '本地面板在线', localOffline: '本地面板离线', aiMissing: 'AI 未配置',
        aiUntested: 'AI 未测试', aiChanged: '设置已更改，请重新测试', aiTesting: 'AI 测试中',
        aiPassed: 'AI 测试通过', aiFailed: 'AI 测试失败', aiClear: '密钥待清除，无法测试',
        editConflict: '另一窗口已修改相同设置。未覆盖，请重新加载后再编辑。',
        reloadWarn: '重新加载会放弃此页未保存的修改，继续吗？',
        dashboard: '运行看板', config: '配置管理', network: '网络抓包', debugTab: '调试',
        debugStatusSse: 'SSE 连接', debugStatusCache: '缓存状态', debugStatusMode: '翻译模式', debugStatusApi: 'API 地址',
        debugNoMatch: '没有匹配的日志行', enabled: '已启用', disabled: '已禁用', liveConsole: '实时控制台',
        aiRequests: 'AI 请求数', avgLatency: '平均延迟',
        cacheDiagnostics: '缓存诊断', memoryEntries: '内存热条目', indexedEntries: '磁盘索引条目', pendingEntries: '待保存修改',
        advancedChatMode:'高级聊天兼容设置',
        usageDetails:'按来源查看翻译用量', usageBatch:'首发 / 网络重试 / 补译', usageFiltered:'过滤行', usagePaused:'预算暂停行',
        usageQueue:'排队 P95', usageInput:'估算输入', usageActual:'实报总量', usageUnknown:'未知',
        usageExplain:'排队时间取各来源最近 128 次发送的第 95 百分位，不含合批与模型耗时。过滤行只统计进入批次后失效的标签。实报总量包含输入和输出，括号显示有用量回报的请求占比。共享请求只统计一次。',
        usageSources:{CHAT:'聊天',SAY:'反向发言',ITEM:'物品',NPC:'NPC 对话',BOOK:'书页',SCREEN:'界面',BOSSBAR:'BossBar',ENTITY:'头顶名',TOOLTIP:'动态物品',OTHER:'其他'},
        backgroundBudget:'后台输入预算（token / 分钟）', backgroundBudgetHelp:'0 表示关闭。按本地估算限制 BossBar、头顶名和自动物品预热。若某类请求超出剩余额度，该来源暂停到下一分钟窗口。手动翻译和 NPC 对话不受影响。服务商的实际计费可能不同。',
        labelBoss: 'BossBar', labelEntity: '头顶名', labelRequests: '请求', labelTemplates: '模板', labelRetries: '其中重试',
        labelSendHelp: '本次会话的发送量包含补译和网络重试。一批请求可含多条模板，实际费用以服务商为准。',
        pendingSaveWarning: '条修改尚未写入。关闭持久化期间退出游戏会丢失这些修改。',
        cacheCountsHelp: '三项可能包含相同的条目。下方统计本次会话的查找次数，一次翻译可能查找多次。实际发送量见 HTTP 请求。', cacheSource: '来源', cacheValidHit: '有效命中', cacheMigrated: '旧键迁移', cacheRejected: '拒绝', cacheMiss: '未命中',
        l1ReadHits: 'L1 读取成功', l2ReadHits: 'L2 读取成功', physicalReadMisses: '物理读取未命中', shardWriteSuccesses: '分片写入成功', shardWriteFailures: '分片写入失败', translationHttpSends: '翻译 HTTP 发送',
        localCacheHits: '本地缓存查到条目', localCacheWrites: '本地缓存写入次数',
        serverCachedInput: '输入（服务端命中）', serverUncachedInput: '输入（服务端未命中）',
        hitRatio: '服务端输入 Token 缓存分布', latencyTrend: '最近 20 次 API 响应延迟趋势',
        tokenCostTrend: 'Token 消耗趋势（实际）',
        refresh: '刷新数据', loading: '加载中...', reloadConfig: '重新加载', saveConfig: '保存配置', saving: '保存中...',
        apiKey: 'API Key', apiKeyPlaceholder: '请输入你的 API Key...', apiKeyHint: '请替换为你的真实 Key',
        showKey: '显示', hideKey: '隐藏',
        apiUrl: 'API URL', apiUrlPlaceholder: 'https://api.deepseek.com/chat/completions',
        model: 'Model（模型标识）', modelPlaceholder: '例如: deepseek-v4-flash, claude-sonnet-4-6',
        provider: 'AI 供应商格式', providerDesc: 'OpenAI 兼容适用于 DeepSeek/OpenAI 等；Anthropic 为 Claude 原生格式',
        maxTokens: '最大输出 Token', maxTokensDesc: 'Anthropic 必需。OpenAI 兼容端点忽略此项',
        anthropicVersion: 'anthropic-version 头', anthropicVersionDesc: '仅 Anthropic 使用，一般保持默认 2023-06-01',
        temperature: '采样温度', temperatureDesc: '0~0.3 降低幻觉；负值表示不发送该字段',
        structuredOutput: 'Structured Output', structuredOutputDesc: '强制 JSON 输出（部分端点不支持）',
        presets: '连接预设', presetsDesc: '保存多套供应商/密钥/模型组合，一键切换。应用后记得点保存配置',
        presetNeedsKey: '连接地址或服务商已改变，请重新输入密钥。', presetCustom: '（自定义连接）', presetApply: '应用', presetDelete: '删除', presetSaveCurrent: '存为预设', presetNamePlaceholder: '新预设名称',
        targetLanguage: '目标语言（翻译成）', targetLanguageCustomPlaceholder: '自定义语言，如 Italiano', targetLanguageModeToggle: '自定义语言',
        userChatPrompt: '聊天附加指令（可选）', userChatPromptPlaceholder: '留空则不发送。例如：口语化、保留游戏梗',
        userItemPrompt: '物品附加指令（可选）', userItemPromptPlaceholder: '留空则不发送。例如：保留装备词条缩写',
        properNounMode: '专有名词处理', properNounKeep: '保留英文（物品名/附魔/能力）', properNounTranslate: '全部翻译', properNounItemOnly: '只保留物品名',
        saveSuccess: '配置已保存并重载成功 ✓', saveDeferred: '配置已保存，将在当前翻译结束后生效', saveFailed: '配置保存失败，请检查后端日志', readError: '本地配置无法读取，已暂停保存。请检查 config.toml 和 .translex-local-key，在游戏中运行 /translex reload 后刷新此页。', loadFailed: '加载配置失败',
        requestPayload: '📤 Request Payload', responseBody: '📥 Response Body', noTraces: '暂无请求记录',
        consolePlaceholder: '等待后端日志推送... 控制台自动滚动到底部。', clear: '清屏',
        themeHint: '切换主题 (系统 → 深色 → 浅色 → 系统)', themeLabel: '主题',
        tokensConsumed: 'Token 消耗', est: '本地估算', api: 'API 实际',
        serverCacheRate: '服务端输入缓存命中',
        tokenUsage: 'Token', estTokens: '请求侧估算', systemPromptLabel: '提示词', payloadLabel: '载荷',
        promptLabel: '输入', completionLabel: '输出', cachedLabel: '服务器端缓存命中', reasoningLabel: '其中 Reasoning', totalLabel: '合计',
        tokenWaste: '输出 token 超过输入 3 倍，建议检查 System Prompt 是否过于复杂，或模型是否开启了 thinking 模式',
        reasoningWaste: '检测到 Reasoning token ({n})！建议在 API 请求中关闭 thinking 模式以节省成本',
        sectionApi: 'API 连接', sectionBehavior: '翻译行为', sectionLangPrompt: '语言与提示词', sectionCache: '缓存设置', sectionCompact: '聊天折叠',
        subTabApi: 'API 连接', subTabBehavior: '翻译行为', subTabCache: '缓存设置', subTabCompact: '聊天折叠',
        translationMode: '翻译模式', translationModeAutoDesc: '自动选择（短消息用文本，长消息用ID）', translationModeIdDesc: '仅消息ID模式', translationModeTextDesc: '仅文本命令模式',
        translationModeHint: 'Auto 模式下短消息直接附带文本，长消息自动切换 ID 模式。需重启生效。',
        webDebugMode: '网页 Debug 模式',
        webDebugModeDesc: '显示 TSP/请求处理详情；本地缓存仍正常工作，抓包记录只包含实际发出的请求',
        welcomeTitle: '欢迎使用 Translex！',
        welcomeText: '选择服务商，填写 <b>API Key</b>，测试后保存。<br>回到游戏，带 <code>[NPC]</code> 标记的对白会自动翻译。指向背包物品，按翻译键（默认 <code>P</code>）查看译文。',
        welcomeDismiss: '知道了',
        buttonStyle: '按钮样式', enableTranslateButton: '显示翻译按钮', enableTranslateButtonDesc: '在聊天消息旁显示 [翻译] 按钮，关闭后按钮不再出现',
        outputMode: '翻译输出模式', outputModeChat: '聊天栏显示物品译文', outputModeTemporary: '临时显示（关闭背包后清除）', outputModePermanent: '永久保存物品译文',
        ravengardMode: 'Ravengard 模式', ravengardModeDesc: '手动启用 Ravengard NPC 对话和 Tooltip 专用翻译；BossBar 识别也可在当前会话自动开启。NPC 对话本身不会自动开启该模式',
        enableScreenTranslation: 'Screen 控件翻译', enableScreenTranslationDesc: '异步翻译非聊天 GUI 控件文字；物品提示词走物品渠道，带内联色码的第三方叠加文字保持原样。使用所选协议保护样式和占位符。纯文本在 HYBRID 模式下可能没有可见保护标记。实验功能，默认关闭',
        enableEntityTranslation: '实体名称翻译', enableEntityTranslationDesc: '翻译世界中显示的实体名称标签；关闭后保留原文，不再发送新的实体名称翻译请求。默认开启',
        enableNpcTranslation: '自动翻译 NPC 对话', enableNpcTranslationDesc: '自动识别形如“[NPC] 商人: 欢迎”的消息。保留原消息和角色名，仅将未缓存的对白发给 AI。普通聊天和 Ravengard 分页对话不受此开关影响。',
        subTabRunes: '符文', runeFilter: 'Hypixel SkyBlock · 符文屏蔽', localRuneTitle: '本地符文外观',
        localRuneDesc: '单件外观按物品 UUID 保存。同名装备可以分别设置，切服后仍保留。只在本机显示，不改动装备。',
        runeActions: '每件最多叠加 4 种。选择「关闭」可单独停用，「取消绑定」会恢复部位默认。换装后请刷新配置。',
        runeByItem: '单件装备', runeDefault: '部位默认', runeReload: '刷新配置与装备', runePin: '固定当前默认外观',
        runeDefaultHint: '这里的设置用于该部位所有没有独立绑定的装备，包括缺少 UUID 的物品。',
        runeNoItem: '请在 SkyBlock 穿戴或手持对应装备', runeNoId: '未提供物品 UUID，不能独立绑定',
        runeInherit: '沿用部位默认', runePinned: '单件绑定', runeUnbind: '取消绑定', runePaused: '显示原符文',
        runeOriginal: '显示原符文', runeBound: '只隐藏已绑定的原符文', runeAll: '隐藏全部原符文', runeWardrobe: '打开试衣间',
        runeUnknown: '未识别出原符文，可能仍会显示', runeAfterSave: '保存后', runeHide: '隐藏', runeInstead: '，显示',
        runeReplacing: '已开启屏蔽，将显示本地外观。', runeChanged: '装备已更换，本次未保存。请刷新配置后重试。',
        runeCapture: '录制并套用', runeMotion: '查看动作回放',
        runeCaptureHelp: '用准星对准 12 格内玩家的身体再执行命令。录制会跟随目标的蹲下、疾跑、起跳和落地。结束后可在动作回放里逐刻查看。大厅录制会先保存到收藏，回到 SkyBlock 穿好装备后刷新配置并选择收藏。',
        runeSelf: '录制自己', runeOther: '录制最近玩家', runeLobby: '大厅准星录制', runeTarget: '录制准星玩家',
        hideOwnSkyBlockRunes: '我的原符文', hideOwnSkyBlockRunesDesc: '选「只隐藏已绑定的原符文」后，给哪件装备单独设置了外观，就只隐藏那件的原符文。停用或解绑后恢复。其他装备照常显示。',
        hideOtherSkyBlockRunes: '其他玩家的符文', hideOtherSkyBlockRunesDesc: '只在 SkyBlock 生效。可跨类别勾选任意数量，未勾选的符文正常显示。切换模式会保留清单。',
        otherRuneShow: '全部显示', otherRuneSelected: '只屏蔽所选', otherRuneAll: '全部屏蔽',
        otherRuneSearch: '搜索中文名、英文名或符文 ID', otherRuneReview: '只看已选', otherRuneSelectAll: '全选', otherRuneClear: '清空',
        otherRuneEmpty: '没有匹配的符文', otherRuneNone: '尚未选择，所有符文都会显示。', otherRuneMissing: '暂未加载的规则',
        otherRuneGroup: '选中本组', otherRuneUnselect: '取消本组', otherRuneCount: '已选',
        enableBossBarTranslation: 'BossBar 翻译', enableBossBarTranslationDesc: '翻译屏幕顶部的 BossBar 标题；关闭后显示原文，不再发送新的 BossBar 翻译请求。默认开启',
        enableConfigShortcut: '游戏内配置快捷键', enableConfigShortcutDesc: '启用后可在没有打开其他界面时按 F8 打开游戏内配置界面；可在 Minecraft 控制选项中重新绑定。默认关闭',
        enableCloudMetadataSync: 'Translex Cloud 元数据同步', enableCloudMetadataSyncDesc: '仅获取公开版本、公告、预设清单；不上传 API Key、聊天或翻译内容。默认关闭',
        enableCloudPresetPackages: '使用 Cloud 预设包', enableCloudPresetPackagesDesc: '仅下载下方指定的公开包，在 permanent 物品提示模式下使用；用户预设优先。默认关闭',
        enableCloudNotices: '显示 Cloud 公告', enableCloudNoticesDesc: '显示公开版本信息和当前公告；开启后会刷新公开元数据。默认关闭',
        cloudNoticesLatest: '公开最新版本', cloudNoticesNone: '暂无数据', cloudNoticesAnnouncements: '当前公告', cloudNoticesRefresh: '刷新状态', cloudNoticesUpdated: '更新时间', cloudNoticesState: '同步状态', cloudNoticesLastSuccess: '上次成功', cloudNoticesChangelog: '更新日志', cloudNoticesDownload: '下载页面',
        enabledCloudPresetIds: '预设包 ID', enabledCloudPresetIdsDesc: '填写清单中的包 ID，以英文逗号分隔。留空不下载；未知 ID 会保留',
        availableCloudPresetIds: '当前清单可用包', availableCloudPresetIdsEmpty: '等待清单，或目前没有已发布的包。保存后可刷新页面查看。',
        loadedCloudPresetIds: '已加载包', loadedCloudPresetIdsEmpty: '无；等待下载或检查日志',
        styleProtocol: '样式协议 / TSP 模式', styleProtocolSn: 'sN - 旧版 <sN> 标签（位置 ID，稳定）', styleProtocolTsp: 'TSP-FULL - [[ID||TEXT]]（完整保护，兼容回退）', styleProtocolHybrid: 'TSP-HYBRID - 选择性 token（只保护数字/符号/非默认色，默认且更省 token）', tspChecksum: 'TSP 校验码', tspChecksumDesc: '生成 [[ID:HASH||TEXT]]（校验 AI 挪内容，颜色率最高，每 token 多 ~2 token）。关：[[ID||TEXT]] 省 ~4.5% token，无校验',
        enableCachePersistence: '缓存持久化', enableCachePersistenceDesc: '关闭后暂停保存逐条译文和学习的词条，重新开启后恢复。永久物品预置仍会单独保存。',
        enablePeriodicSave: '定时自动保存', enablePeriodicSaveDesc: '持久化开启时按间隔保存；关闭定时保存后，正常退出仍会保存',
        periodicSaveInterval: '保存间隔 (ticks)', periodicSaveIntervalDesc: '实际时间，不受暂停影响：20 ticks = 1 秒。默认 24000（20 分钟），范围 1200–240000',
        cacheMaxEntries: '内存缓存上限 (条)', cacheMaxEntriesDesc: '仅限制内存热条目，优先移出最久未使用的条目。磁盘索引和待保存修改不受限制。默认 20000。',
        enableChatCompact: '聊天折叠', enableChatCompactDesc: '将连续重复的聊天消息折叠为一条，附带次数标记',
        compactTimeSeconds: '折叠时间窗口 (秒)', compactColorCode: '折叠计数器颜色',
        // 连接测试（新）
        testConnection: '测试连接', testing: '测试中...', testSuccess: '连接成功', testFailed: '连接失败',
        testResultOk: '✓ 成功', testResultFail: '✗ 失败', testLatency: '延迟', testHint: '用当前填写的配置发一个最小请求验证（消耗少量 token）',
        // 未保存提示（新）
        unsavedChanges: '未保存', unsavedWarn: '有未保存的配置改动，确定离开？',
        // Spam
        spamEnable: '启用 Spam Hider', spamEnableDesc: '关闭后所有过滤规则不生效，消息正常显示',
        spamFilters: '过滤规则', spamAdd: '添加规则', spamEmpty: '还没有过滤规则，点击「添加规则」创建一个',
        spamName: '名称', spamPattern: '匹配内容', spamType: '匹配方式', spamState: '状态', spamColorCode: '§码',
        spamNamePlaceholder: '过滤器名称', spamPatternPlaceholder: '要匹配的文字...', spamColorCodeLabel: '§码',
        spamColorCodeHelp: '开启后按带 Minecraft § 颜色码的文本匹配。关闭则按纯文本匹配。', spamDelete: '删除此规则',
        spamSave: '保存规则', spamReload: '重新加载', spamSaved: '规则已保存', spamInvalid: '请填写匹配内容，并检查正则表达式。', spamSaveFailed: '保存失败', spamLoadFailed: '加载过滤规则失败', spamNewFilter: '新过滤器',
        spamRefTitle: '状态说明', spamRefNormal: '消息正常显示在聊天栏，不做任何处理', spamRefHidden: '消息被完全丢弃，不进入聊天栏也不在别处显示', spamRefSeparate: '消息从聊天栏移除，改为在浮动 HUD 中显示',
        spamRefMatchTitle: '匹配方式：', spamRefStartsWith: '前缀匹配', spamRefContains: '包含匹配', spamRefRegex: 'Java 正则',
        spamRefColorCodeNote: '<strong>§码开关：</strong>开启后按带颜色码的文本匹配（如 <code>§r§cThere are no enemies nearby!</code>）。',
    },
    en: {
        subtitle: 'AI Translation Dashboard',
        workspace: 'Workspace', developer: 'Developer', spamTab: 'Spam Hider',
        layoutSide: 'Landscape sidebar', layoutTop: 'Compact top bar', switchLayout: 'Switch layout',
        session: 'This session', trend: 'Request trends', latency: 'Latency', lastRequest: 'Latest',
        inputCache: 'Server input cache', hit: 'Cached', miss: 'Uncached', rate: 'Hit rate',
        actualTokens: 'Actual tokens', cacheHits: 'Local cache hits', details: 'Details', collapse: 'Collapse',
        noSamples: 'Waiting for translation requests', noUsage: 'No reported usage yet', metricsError: 'Could not refresh metrics. Retry.',
        shaftUnavailable: 'ShaftComm settings are unavailable in this client.',
        advanced: 'Advanced parameters', sources: 'Translation sources', cloud: 'Cloud services', protocol: 'Style and protocol',
        apiSaved: 'Saved', keyStored: 'Key saved. Leave blank to keep it.', clearKey: 'Clear',
        copySection:'Chat copying', copyTrigger:'Shortcut', copyRight:'Right-click', copyCtrl:'Ctrl + right-click',
        copyKeepName:'Keep player and NPC names', copyKeepCount:'Keep repeat count', copyKeepButton:'Keep translation button text',
        copyNameDesc:'Turn off to omit recognized names while keeping the message.', copyCountDesc:'Include (x3) when a message has been folded three times.',
        copyButtonDesc:'Copy the visible label only. Hidden commands are never copied.', copyExample:'Welcome back!',
        copyTranslateLabel:'[Translate]', copyPreviewLabel:'Copy preview', copyDisabled:'Chat copying is off',
        itemHints: 'Item shortcut hints', hintsAuto: 'Intro (hide after 3 successes)', hintsAlways: 'Always', hintsOff: 'Off',
        connected: 'Connected', disconnected: 'Disconnected', switchLangHint: 'Switch Language',
        localOnline: 'Local panel online', localOffline: 'Local panel offline', aiMissing: 'AI not configured',
        aiUntested: 'AI untested', aiChanged: 'Settings changed, retest', aiTesting: 'Testing AI',
        aiPassed: 'AI test passed', aiFailed: 'AI test failed', aiClear: 'Key pending removal, test unavailable',
        editConflict: 'Another window changed the same settings. Nothing was overwritten. Reload before editing again.',
        reloadWarn: 'Reload and discard unsaved changes in this window?',
        dashboard: 'Dashboard', config: 'Settings', network: 'Network', debugTab: 'Debug',
        debugStatusSse: 'SSE Status', debugStatusCache: 'Cache', debugStatusMode: 'Mode', debugStatusApi: 'API URL',
        debugNoMatch: 'No matching log lines', enabled: 'Enabled', disabled: 'Disabled', liveConsole: 'Live Console',
        aiRequests: 'AI Requests', avgLatency: 'Avg Latency',
        cacheDiagnostics: 'Cache Diagnostics', memoryEntries: 'In memory', indexedEntries: 'Indexed on disk', pendingEntries: 'Pending changes',
        advancedChatMode:'Advanced chat compatibility',
        usageDetails:'Translation usage by source', usageBatch:'First / Retry / Missing', usageFiltered:'Filtered rows', usagePaused:'Budget skips',
        usageQueue:'Queue P95', usageInput:'Input estimate', usageActual:'Reported total', usageUnknown:'Unknown',
        usageExplain:'Queue P95 covers the last 128 submissions per source, excluding batching and generation. Filtered rows count labels that expired after entering a batch. Reported totals include input and output, with reporting coverage in parentheses. Shared requests count once.',
        usageSources:{CHAT:'Chat',SAY:'Outgoing',ITEM:'Items',NPC:'NPC dialogue',BOOK:'Books',SCREEN:'Screens',BOSSBAR:'BossBar',ENTITY:'Name tags',TOOLTIP:'Dynamic items',OTHER:'Other'},
        backgroundBudget:'Background input budget (tokens per minute)', backgroundBudgetHelp:'0 disables the cap. BossBar, name tags and automatic item warming share a local estimate. If a request exceeds the remaining budget, its source pauses until the next one-minute window. Manual translations and NPC dialogue are unaffected. Actual billing may differ.',
        labelBoss: 'BossBar', labelEntity: 'Name tags', labelRequests: 'Requests', labelTemplates: 'Templates', labelRetries: 'Of which retries',
        labelSendHelp: 'Session totals include missing-row and network retries. A request may contain multiple templates. Check your provider for billing.',
        pendingSaveWarning: 'changes are waiting to be saved. Quitting with persistence off discards them.',
        cacheCountsHelp: 'These counts can overlap. Session lookup counts below may include several lookups per translation. HTTP sends count actual requests.', cacheSource: 'Source', cacheValidHit: 'Valid hit', cacheMigrated: 'Legacy migrated', cacheRejected: 'Rejected', cacheMiss: 'Miss',
        l1ReadHits: 'L1 read hits', l2ReadHits: 'L2 read hits', physicalReadMisses: 'Physical read misses', shardWriteSuccesses: 'Shard writes succeeded', shardWriteFailures: 'Shard writes failed', translationHttpSends: 'Translation HTTP sends',
        localCacheHits: 'Local cache entries found', localCacheWrites: 'Local cache writes',
        serverCachedInput: 'Input (server cache hit)', serverUncachedInput: 'Input (server cache miss)',
        hitRatio: 'Server Prompt Token Cache Split', latencyTrend: 'Last 20 API Latency Trend',
        tokenCostTrend: 'Token Cost Trend (actual)',
        refresh: 'Refresh', loading: 'Loading...', reloadConfig: 'Reload', saveConfig: 'Save Config', saving: 'Saving...',
        apiKey: 'API Key', apiKeyPlaceholder: 'Enter your API Key...', apiKeyHint: 'Replace with your real key',
        showKey: 'Show', hideKey: 'Hide',
        apiUrl: 'API URL', apiUrlPlaceholder: 'https://api.deepseek.com/chat/completions',
        model: 'Model', modelPlaceholder: 'e.g. deepseek-v4-flash, claude-sonnet-4-6',
        provider: 'AI Provider Format', providerDesc: 'OpenAI-compatible for DeepSeek/OpenAI etc.; Anthropic for Claude native format',
        maxTokens: 'Max Output Tokens', maxTokensDesc: 'Required by Anthropic. Ignored by OpenAI-compatible endpoints',
        anthropicVersion: 'anthropic-version Header', anthropicVersionDesc: 'Anthropic only; usually keep default 2023-06-01',
        temperature: 'Temperature', temperatureDesc: '0~0.3 reduces hallucination; negative to omit the field',
        structuredOutput: 'Structured Output', structuredOutputDesc: 'Force JSON output (unsupported by some endpoints)',
        presets: 'Connection Presets', presetsDesc: 'Save multiple provider/key/model combos, switch with one click. Remember to Save Config after applying',
        presetNeedsKey: 'Enter the key again for the changed endpoint or provider.', presetCustom: '(Custom connection)', presetApply: 'Apply', presetDelete: 'Delete', presetSaveCurrent: 'Save Preset', presetNamePlaceholder: 'New preset name',
        targetLanguage: 'Target Language (translate into)', targetLanguageCustomPlaceholder: 'Custom language, e.g. Italiano', targetLanguageModeToggle: 'Custom language',
        userChatPrompt: 'Extra Chat Instructions (optional)', userChatPromptPlaceholder: 'Empty = not sent. e.g. casual tone, keep memes',
        userItemPrompt: 'Extra Item Instructions (optional)', userItemPromptPlaceholder: 'Empty = not sent. e.g. keep stat abbreviations',
        properNounMode: 'Proper Noun Handling', properNounKeep: 'Keep All English (items/enchants/abilities)', properNounTranslate: 'Translate Everything', properNounItemOnly: 'Keep Item Names Only',
        saveSuccess: 'Config saved & reloaded successfully ✓', saveDeferred: 'Config saved; changes will apply after active translations finish', saveFailed: 'Failed to save config, check backend logs', readError: 'Saving is paused because the configuration could not be read. Check config.toml and .translex-local-key, run /translex reload in game, then reload this page.', loadFailed: 'Failed to load config',
        requestPayload: '📤 Request Payload', responseBody: '📥 Response Body', noTraces: 'No request traces yet',
        consolePlaceholder: 'Waiting for backend log stream... Console auto-scrolls to bottom.', clear: 'Clear',
        themeHint: 'Switch theme (System → Dark → Light → System)', themeLabel: 'Theme',
        tokensConsumed: 'Token Usage', est: 'Local est.', api: 'API actual',
        serverCacheRate: 'Server prompt cache hit',
        tokenUsage: 'Token', estTokens: 'Request est. tokens', systemPromptLabel: 'system prompt', payloadLabel: 'payload',
        promptLabel: 'Prompt', completionLabel: 'Completion', cachedLabel: 'Server cache hit', reasoningLabel: 'Of which Reasoning', totalLabel: 'Total',
        tokenWaste: 'Output tokens > 3x input. Consider simplifying System Prompt or disabling thinking mode.',
        reasoningWaste: 'Reasoning tokens detected ({n})! Disable thinking mode in API request to save cost.',
        sectionApi: 'API Connection', sectionBehavior: 'Translation Behavior', sectionLangPrompt: 'Language & Prompts', sectionCache: 'Cache Settings', sectionCompact: 'Chat Compact',
        subTabApi: 'API Connection', subTabBehavior: 'Translation', subTabCache: 'Cache', subTabCompact: 'Chat Compact',
        translationMode: 'Translation Mode', translationModeAutoDesc: 'Auto (short→text, long→ID)', translationModeIdDesc: 'Message ID only', translationModeTextDesc: 'Text command only',
        translationModeHint: 'Auto mode uses text commands for short messages and ID mode for long ones. Requires restart.',
        webDebugMode: 'Web Debug Mode',
        webDebugModeDesc: 'Shows TSP/request details; local caching stays enabled, and traces include only requests actually sent',
        welcomeTitle: 'Welcome to Translex!',
        welcomeText: 'Choose your provider, enter your <b>API Key</b>, test the connection and save.<br>In game, <code>[NPC]</code> dialogue is translated automatically by default. Hover over an item and use the translation key (default <code>P</code>).',
        welcomeDismiss: 'Got it',
        buttonStyle: 'Button Style', enableTranslateButton: 'Show Translate Button', enableTranslateButtonDesc: 'Show [Translate] button next to chat messages. Turn off to hide the button.',
        outputMode: 'Translation Output Mode', outputModeChat: 'Show item translations in chat', outputModeTemporary: 'Keep until the inventory closes', outputModePermanent: 'Save item translations permanently',
        ravengardMode: 'Ravengard Mode', ravengardModeDesc: 'Manually enable the dedicated Ravengard NPC dialogue and tooltip pipeline; BossBar detection can also enable it for the current session. NPC dialogue itself never enables this mode',
        enableScreenTranslation: 'Screen Control Translation', enableScreenTranslationDesc: 'Asynchronously translate non-chat GUI controls; item tooltips use the item channel, while third-party overlays with inline color codes remain unchanged. The selected protocol protects styles and placeholders. Plain text may have no visible markers in HYBRID mode. Experimental and disabled by default',
        enableEntityTranslation: 'Entity Name Translation', enableEntityTranslationDesc: 'Translate visible entity name tags in the world. Turning this off leaves names unchanged and stops new entity translation requests. Enabled by default',
        enableNpcTranslation: 'Auto-translate NPC dialogue', enableNpcTranslationDesc: 'Translate speech in [NPC] Name: dialogue. Keep the original message and speaker. Uncached dialogue uses AI. Player chat and Ravengard pages are separate.',
        subTabRunes: 'Runes', runeFilter: 'Hypixel SkyBlock · Rune filter', localRuneTitle: 'Local rune appearances',
        localRuneDesc: 'Save appearances by item UUID. Identically named items keep their own looks across servers. Only you see them. Equipment stays unchanged.',
        runeActions: 'Stack up to four effects. Off disables them for this item. Unbind restores its slot default. Refresh after changing gear.',
        runeByItem: 'Equipped items', runeDefault: 'Slot defaults', runeReload: 'Refresh settings and gear', runePin: 'Pin current default',
        runeDefaultHint: 'These settings apply to all items without an individual binding, including items without a UUID.',
        runeNoItem: 'Equip or hold a matching item in SkyBlock', runeNoId: 'Missing item UUID. Binding unavailable.',
        runeInherit: 'Using slot default', runePinned: 'Bound to item', runeUnbind: 'Unbind', runePaused: 'Show original ',
        runeOriginal: 'Show originals', runeBound: 'Hide if bound', runeAll: 'Hide all originals', runeWardrobe: 'Open wardrobe',
        runeUnknown: 'Unrecognized original rune. It may still appear.', runeAfterSave: 'After saving, ', runeHide: 'Hide ', runeInstead: ', show ',
        runeReplacing: 'Your filter is on. Your local appearance can play.', runeChanged: 'Your equipment changed. Refresh settings and try again. Nothing was saved.',
        runeCapture: 'Record and equip', runeMotion: 'Replay motion',
        runeCaptureHelp: 'Aim at a player within 12 blocks. The recording follows crouching, sprinting, jumping and landing. Step through the motion replay to check timing. Lobby captures go into your library. Equip an item in SkyBlock, refresh, then select the saved look.',
        runeSelf: 'Record yourself', runeOther: 'Record nearest player', runeLobby: 'Lobby crosshair target', runeTarget: 'Crosshair target',
        hideOwnSkyBlockRunes: 'My original runes', hideOwnSkyBlockRunesDesc: 'Hide if bound hides the original rune only on items with an active individual look. Turning off or unbinding that look restores the original rune.',
        hideOtherSkyBlockRunes: 'Other players’ runes', hideOtherSkyBlockRunesDesc: 'SkyBlock only. Pick any number across categories. Other runes stay visible. Switching modes keeps your list.',
        otherRuneShow: 'Show all', otherRuneSelected: 'Hide selected', otherRuneAll: 'Hide all',
        otherRuneSearch: 'Search names or rune IDs', otherRuneReview: 'Selected only', otherRuneSelectAll: 'Select all', otherRuneClear: 'Clear all',
        otherRuneEmpty: 'No matching runes', otherRuneNone: 'No runes selected. All runes remain visible.', otherRuneMissing: 'Unavailable rules',
        otherRuneGroup: 'Select group', otherRuneUnselect: 'Clear group', otherRuneCount: 'Selected',
        enableBossBarTranslation: 'BossBar Translation', enableBossBarTranslationDesc: 'Translate BossBar titles at the top of the screen. Turning this off shows the original titles and stops new BossBar translation requests. Enabled by default',
        enableConfigShortcut: 'In-Game Config Shortcut', enableConfigShortcutDesc: 'When enabled, press F8 with no other screen open to open the in-game config screen. Rebind it in Minecraft Controls. Disabled by default',
        enableCloudMetadataSync: 'Translex Cloud Metadata Sync', enableCloudMetadataSyncDesc: 'Fetches only public version, announcement, and preset manifest metadata. No API key, chat, or translation content is uploaded. Disabled by default',
        enableCloudPresetPackages: 'Use Cloud Preset Packages', enableCloudPresetPackagesDesc: 'Download only the public packages listed below for permanent tooltip mode. User presets take priority. Enabling this also refreshes the public manifest. Disabled by default',
        enableCloudNotices: 'Show Cloud Notices', enableCloudNoticesDesc: 'Show public version information and current announcements. Enabling this also refreshes public metadata. Disabled by default',
        cloudNoticesLatest: 'Latest public version', cloudNoticesNone: 'No data yet', cloudNoticesAnnouncements: 'Current announcements', cloudNoticesRefresh: 'Refresh status', cloudNoticesUpdated: 'Updated', cloudNoticesState: 'Sync status', cloudNoticesLastSuccess: 'Last success', cloudNoticesChangelog: 'Changelog', cloudNoticesDownload: 'Download page',
        enabledCloudPresetIds: 'Package IDs', enabledCloudPresetIdsDesc: 'Comma-separated IDs from the manifest. Empty downloads nothing; unknown IDs are preserved',
        availableCloudPresetIds: 'Available packages in manifest', availableCloudPresetIdsEmpty: 'Waiting for the manifest, or no packages are published. Refresh the page after saving.',
        loadedCloudPresetIds: 'Loaded packages', loadedCloudPresetIdsEmpty: 'None; wait for the download or check the log',
        styleProtocol: 'Style Protocol / TSP Mode', styleProtocolSn: 'sN - Legacy <sN> tags (position ID, stable)', styleProtocolTsp: 'TSP-FULL - [[ID||TEXT]] (full protection, compatibility fallback)', styleProtocolHybrid: 'TSP-HYBRID - Selective token (default, protects high-risk content with fewer tokens)', tspChecksum: 'TSP Checksum', tspChecksumDesc: 'Generate [[ID:HASH||TEXT]] (detects AI moving content, highest color accuracy, ~2 extra tokens each). Off: [[ID||TEXT]] saves ~4.5% tokens, no check',
        enableCachePersistence: 'Cache Persistence', enableCachePersistenceDesc: 'Pause or resume saving translations and learned terms. Permanent item presets are saved separately even when this is off.',
        enablePeriodicSave: 'Periodic Auto-Save', enablePeriodicSaveDesc: 'Save periodically when persistence is enabled. Normal shutdown still saves with periodic saving disabled',
        periodicSaveInterval: 'Save Interval (ticks)', periodicSaveIntervalDesc: 'Wall-clock time, unaffected by pausing: 20 ticks = 1 second. Default 24000 (20 min), range 1200–240000',
        cacheMaxEntries: 'In-memory entry limit', cacheMaxEntriesDesc: 'Evicts least recently used entries from memory. The disk index and pending changes are separate. Default 20000.',
        enableChatCompact: 'Chat Compact', enableChatCompactDesc: 'Fold duplicate chat messages with a repeat counter',
        compactTimeSeconds: 'Compact Time Window (seconds)', compactColorCode: 'Compact Counter Color',
        testConnection: 'Test Connection', testing: 'Testing...', testSuccess: 'Connection OK', testFailed: 'Connection failed',
        testResultOk: '✓ OK', testResultFail: '✗ Fail', testLatency: 'Latency', testHint: 'Send a minimal request with current config to verify (consumes a few tokens)',
        unsavedChanges: 'Unsaved', unsavedWarn: 'You have unsaved config changes. Leave anyway?',
        spamEnable: 'Enable Spam Hider', spamEnableDesc: 'When disabled, all filter rules are inactive and messages appear normally',
        spamFilters: 'Filter Rules', spamAdd: 'Add Rule', spamEmpty: 'No filter rules yet. Click "Add Rule" to create one.',
        spamName: 'Name', spamPattern: 'Match Pattern', spamType: 'Match Mode', spamState: 'Action', spamColorCode: '§ code',
        spamNamePlaceholder: 'Filter name', spamPatternPlaceholder: 'Text to match...', spamColorCodeLabel: '§ code',
        spamColorCodeHelp: 'When enabled, matches against formatted text with Minecraft § color codes. When disabled, matches plain text only.', spamDelete: 'Delete this rule', spamInvalid: 'Enter a pattern and check the regular expression.',
        spamSave: 'Save Rules', spamReload: 'Reload', spamSaved: 'Rules saved', spamSaveFailed: 'Failed to save', spamLoadFailed: 'Failed to load filter rules', spamNewFilter: 'New Filter',
        spamRefTitle: 'Action Reference', spamRefNormal: 'Message displays normally in chat, no filtering applied', spamRefHidden: 'Message is completely discarded from chat and all other displays', spamRefSeparate: 'Message is removed from chat and shown in a floating HUD overlay',
        spamRefMatchTitle: 'Match Modes: ', spamRefStartsWith: 'prefix match', spamRefContains: 'contains match', spamRefRegex: 'Java regex',
        spamRefColorCodeNote: '<strong>§ code toggle:</strong> When enabled, matches against text with color codes (e.g. <code>§r§cThere are no enemies nearby!</code>).',
    }
};

const PRESET_LANGUAGES = [
    'Simplified Chinese (简体中文)', 'English', '日本語 (Japanese)', '繁體中文 (Traditional Chinese)',
    '한국어 (Korean)', 'Français', 'Deutsch', 'Español', 'Русский (Russian)', 'Português',
];

/* ── Vue 应用 ── */
function buildApp() {
const app = createApp({
    data() {
        return {
            currentLang: 'zh', lang: I18N_DICT.zh,
            activeTab: 'dashboard', showWelcome: false,
            configSubTab: 'api',
            shaftSchema:null, shaftGroupId:'NOTICES',
            runeOptions: [],
            otherRuneOptions: [],
            otherRuneQuery: '',
            otherRuneReview: false,
            runeEquipment: {},
            savedItemRunes: {},
            runeDefaults: false,
            runeLayerLimit: 4,
            connected: false, token: '',
            theme: 'system', systemDark: false, layout: 'side',
            config: {
                shaft:null,
                apiKey:'', apiKeySet:false, apiKeyMasked:'', clearApiKey:false,
                apiUrl:'', model:'', provider:'openai', maxTokens:4096, anthropicVersion:'2023-06-01',
                presets:[], activePreset:'',
                targetLanguage:'Simplified Chinese (简体中文)', targetLanguageMode:'preset',
                itemHintMode:'auto',
                localRunes:{}, itemRunes:{}, replaceBoundRunes:true,
                filterOtherRunesById:false, hiddenOtherRunes:[],
                chatCopyTrigger:'right', chatCopyKeepName:true, chatCopyKeepCount:true, chatCopyKeepButton:false,
                userChatPrompt:'', userItemPrompt:'', properNounMode:'keep',
                translationMode:'auto', buttonStyle:'NORMAL', enableTranslateButton:true, outputMode:'chat', ravengardMode:false, enableScreenTranslation:false, enableEntityTranslation:true, enableBossBarTranslation:true, enableNpcTranslation:true, hideOwnSkyBlockRunes:false, hideOtherSkyBlockRunes:false, enableConfigShortcut:false, enableCloudMetadataSync:false, enableCloudPresetPackages:false, enableCloudNotices:false, enabledCloudPresetIdsText:'', styleProtocol:'HYBRID', tspChecksum:true,
                enableCachePersistence:true, enablePeriodicSave:true, periodicSaveInterval:24000, cacheMaxEntries:20000, backgroundInputTokensPerMinute:0,
                enableChatCompact:true, compactTimeSeconds:120, compactColorCode:'GRAY', webDebug:false,
                temperature:0.3, structuredOutput:false,
            },
            configBaseline: null,   // 未保存检测基线（深拷贝）
            configVersions: null, configConflict: false, configReadError: false,
            configLoading: false, configSaving: false,
            availableProviders: [{id:'openai',name:'OpenAI Compatible'},{id:'anthropic',name:'Anthropic (Claude)'}],
            availableCloudPresetIds: [],
            loadedCloudPresetIds: [],
            cloudNotices: {state:'DISABLED', latestVersion:'', updatedAt:'', lastSuccessAt:'', error:'', downloadUrl:'', changelogUrl:'', announcements:[]},
            selectedPreset: '', newPresetName: '',
            showApiKey: false,
            metrics: { localHits:0, localCacheWrites:0, aiRequests:0, totalEstimatedTokens:0, totalSavedTokens:0, totalActualTokens:0, totalCacheObservedPromptTokens:0, totalActualCachedPromptTokens:0, hasActualTokenData:false, latencyHistory:[], cacheDiagnostics:{memoryEntries:0,indexedEntries:0,pendingEntries:0,l1ReadHits:0,l2ReadHits:0,physicalReadMisses:0,shardWriteSuccesses:0,shardWriteFailures:0,translationHttpSends:0,lookups:{}} },
            recoveryStats: {},
            metricsLoading: false,
            traces: [], consoleLines: [], consoleLevelFilter: 'all',
            trendMode: 'latency', diagnosticsOpen: false, metricsError: false,
            toasts: [],
            // 连接测试
            testing: false, testResult: null,  // {success, httpCode, latencyMs, message, sampleResponse?}
            testRevision: 0, needsRetest: false,
            // Spam
            spamEnabled: true, spamFilters: [], spamLoaded: false, spamLoading: false, spamSaving: false,
            eventSource: null, metricsTimer: null, tracesTimer: null,
            presetLanguages: PRESET_LANGUAGES,
            // 历史成本数据点（用于趋势图）
            costHistory: [],
        };
    },
    provide() { return { lang: () => this.lang }; },
    computed: {
        connectionInputs() {
            const c = this.config;
            return [c.provider, c.apiUrl, c.model, c.apiKey, c.clearApiKey, c.apiKeySet,
                c.activePreset, c.maxTokens, c.anthropicVersion];
        },
        aiStatus() {
            const c = this.config, l = this.lang;
            if (!this.configBaseline) return l.loading;
            if (c.clearApiKey && !c.apiKey.trim()) return l.aiClear;
            if (this.isApiKeyPlaceholder || !c.model.trim() || !c.apiUrl.trim()) return l.aiMissing;
            if (this.testing) return l.aiTesting;
            if (this.testResult) return this.testResult.success ? l.aiPassed : l.aiFailed;
            return this.needsRetest ? l.aiChanged : l.aiUntested;
        },
        serverCacheRate() { const total = this.metrics.totalCacheObservedPromptTokens; return total === 0 ? null : Math.round(this.metrics.totalActualCachedPromptTokens / total * 100); },
        serverUncachedInputTokens() { return Math.max(0, this.metrics.totalCacheObservedPromptTokens - this.metrics.totalActualCachedPromptTokens); },
        labelSendRows() {
            const sends = this.metrics.cacheDiagnostics.labelSends || {};
            return [['bossbar.title', this.lang.labelBoss], ['entity.name', this.lang.labelEntity]]
                .filter(([source]) => sends[source])
                .map(([source, label]) => ({ source, label, ...sends[source] }));
        },
        usageRows() {
            const lang = this.lang;
            return Object.entries(this.metrics.cacheDiagnostics.traffic || {}).map(([source, row]) => {
                const count = row.first + row.retries + row.supplements;
                const coverage = row.reportedRequests === count ? '' : ' (' + row.reportedRequests + '/' + count + ')';
                return { ...row, source, label:lang.usageSources[source] || lang.usageSources.OTHER,
                         queue:row.queueP95ms == null ? '—' : row.queueP95ms + ' ms',
                         actual:row.reported == null ? lang.usageUnknown : row.reported.toLocaleString() + coverage };
            });
        },
        cacheDiagnosticRows() { return Object.entries(this.metrics.cacheDiagnostics.lookups || {}).map(([source, counts]) => ({source, ...counts})); },
        avgLatency() { const a = this.metrics.latencyHistory; if (!a || !a.length) return 0; return Math.round(a.reduce((x,y)=>x+y,0) / a.length); },
        // A single list drives both navigation layouts and hash links.
        tabs() { return [
            {id:'dashboard', icon:'home', label:this.lang.dashboard, group:this.lang.workspace},
            {id:'config', icon:'sliders', label:this.lang.config},
            {id:'spam', icon:'shield', label:this.lang.spamTab},
            {id:'network', icon:'arrows', label:this.lang.network, group:this.lang.developer},
            {id:'debug', icon:'console', label:this.lang.debugTab},
        ]; },
        configSubTabs() { return [
            {id:'api', label:this.lang.subTabApi},
            {id:'behavior', label:this.lang.subTabBehavior},
            {id:'cache', label:this.lang.subTabCache},
            {id:'compact', label:this.lang.subTabCompact},
            {id:'runes', label:this.lang.subTabRunes},
            {id:'shaft', label:'ShaftComm'},
        ]; },
        pageTitle() { return this.tabs.find(tab => tab.id === this.activeTab)?.label; },
        otherRuneIds() {
            return this.otherRuneOptions.flatMap(part => part.choices.map(c => c.value));
        },
        otherRuneGroups() {
            const query = this.otherRuneQuery.toLowerCase().trim().replace(/[ _-]+/g,'');
            const selected = new Set(this.config.hiddenOtherRunes);
            const parts = [...this.otherRuneOptions];
            const missing = this.config.hiddenOtherRunes.filter(id => !this.otherRuneIds.includes(id));
            if (missing.length) parts.push({key:'missing',zh:this.lang.otherRuneMissing,en:this.lang.otherRuneMissing,
                choices:missing.map(value => ({value,zh:value,en:value}))});
            return parts.map(part => {
                const choices = part.choices.filter(c => (!this.otherRuneReview || selected.has(c.value)) &&
                    [c.zh,c.en,c.value,part.zh,part.en].some(s => s.toLowerCase().replace(/[ _-]+/g,'').includes(query)));
                return {...part, choices, selected:choices.filter(c => selected.has(c.value))};
            }).filter(part => part.choices.length);
        },
        darkTheme() { return this.theme === 'dark' || (this.theme === 'system' && this.systemDark); },
        themeIcon() { return {system:'monitor', dark:'moon', light:'sun'}[this.theme]; },
        trendSeries() { return this.trendMode === 'latency' ? this.metrics.latencyHistory.slice(-20) : this.costHistory; },
        aiIndicator() {
            if (this.testing || this.needsRetest && !this.testResult) return 'pending';
            if (!this.testResult) return '';
            return this.testResult.success ? 'online' : 'offline';
        },
        filteredConsoleLines() { if (this.consoleLevelFilter === 'all') return this.consoleLines; return this.consoleLines.filter(l => l.level === this.consoleLevelFilter); },
        isApiKeyPlaceholder() {
            return (!this.config.apiKey.trim() && !this.config.apiKeySet)
                || this.config.apiKey === 'YOUR_API_KEY_HERE';
        },
        apiKeyInputType() { return this.isApiKeyPlaceholder ? 'text' : (this.showApiKey ? 'text' : 'password'); },
        shaftText() { return this.shaftSchema?.[this.currentLang] || {}; },
        shaftSection() { return this.shaftSchema?.groups?.find(g => g.id === this.shaftGroupId); },
        hasUnsavedChanges() {
            if (!this.configBaseline) return false;
            return this.config.clearApiKey
                || JSON.stringify(this.configBaseline) !== JSON.stringify(this.sanitizedConfig());
        },
        // select 组件用的 options
        providerOptions() { return this.availableProviders.map(p => ({value:p.id, label:p.name})); },
        properNounOptions() { return [
            {value:'keep', label:this.lang.properNounKeep},
            {value:'translate', label:this.lang.properNounTranslate},
            {value:'item_only', label:this.lang.properNounItemOnly},
        ]; },
        translationModeOptions() { return [
            {value:'auto', label:'auto — '+this.lang.translationModeAutoDesc},
            {value:'message_id', label:'message_id — '+this.lang.translationModeIdDesc},
            {value:'text', label:'text — '+this.lang.translationModeTextDesc},
        ]; },
        buttonStyleOptions() { return [{value:'NORMAL',label:'NORMAL'},{value:'COMPACT',label:'COMPACT ([T])'}]; },
        outputModeOptions() { return [
            {value:'chat', label:this.lang.outputModeChat},
            {value:'temporary', label:this.lang.outputModeTemporary},
            {value:'permanent', label:this.lang.outputModePermanent},
        ]; },
        chatCopyOptions() { return [
            {value:'right',label:this.lang.copyRight}, {value:'ctrl_right',label:this.lang.copyCtrl},
            {value:'off',label:this.lang.hintsOff}
        ]; },
        copyPreview() {
            const c = this.config;
            if (c.chatCopyTrigger === 'off') return this.lang.copyDisabled;
            let text = (c.chatCopyKeepName ? '[NPC] Alex: ' : '') + this.lang.copyExample;
            if (c.chatCopyKeepButton && c.enableTranslateButton) {
                text = c.buttonStyle === 'COMPACT' ? text + ' [T]' : this.lang.copyTranslateLabel + ' ' + text;
            }
            return text + (c.chatCopyKeepCount ? ' (x3)' : '');
        },
        itemHintOptions() { return [
            {value:'auto', label:this.lang.hintsAuto}, {value:'always', label:this.lang.hintsAlways},
            {value:'off', label:this.lang.hintsOff}
        ]; },
        styleProtocolOptions() { return [
            {value:'sN', label:this.lang.styleProtocolSn},
            {value:'TSP', label:this.lang.styleProtocolTsp},
            {value:'HYBRID', label:this.lang.styleProtocolHybrid},
        ]; },
        compactColorOptions() { return ['GRAY','DARK_GRAY','GREEN','DARK_GREEN','AQUA','YELLOW','GOLD','RED'].map(c=>({value:c,label:c})); },
        debugStatusCards() { return [
            { label:this.lang.debugStatusSse, value:this.connected?this.lang.connected:this.lang.disconnected, color:this.connected?'success':'danger' },
            { label:this.lang.debugStatusCache, value:this.lang.enabled, color:'success' },
            { label:this.lang.debugStatusMode, value:this.config.translationMode||'auto', color:'accent' },
            { label:this.lang.debugStatusApi, value:this.config.apiUrl||'—', color:'accent', title:this.config.apiUrl },
        ]; },
    },
    watch: {
        connectionInputs: { flush:'sync', handler() { this.invalidateTest(); } },
        activeTab(val) {
            if (val === 'spam' && !this.spamLoaded) { this.loadSpamFilters(); }
            if (val !== 'config' && this.hasUnsavedChanges && !confirm(this.lang.unsavedWarn)) { this.activeTab = 'config'; }
        },
        consoleLines() { /* console-panel 组件内部自动滚动 */ },
        currentLang() { this.updateDocumentLanguage(); },
    },
    methods: {
        /* ── i18n / 工具 ── */
        apiUrl(path) { const sep = path.includes('?') ? '&' : '?'; return path + sep + 'token=' + encodeURIComponent(this.token); },
        detectLanguage() {
            const params = new URLSearchParams(location.search);
            this.token = params.get('token') || '';
            const langParam = params.get('lang');
            if (langParam === 'zh' || langParam === 'en') this.currentLang = langParam;
            else this.currentLang = (navigator.language || 'zh').startsWith('zh') ? 'zh' : 'en';
            this.lang = I18N_DICT[this.currentLang];
            this.updateDocumentLanguage();
        },
        switchLanguage() {
            this.currentLang = this.currentLang === 'zh' ? 'en' : 'zh';
            this.lang = I18N_DICT[this.currentLang];
            const url = new URL(location.href); url.searchParams.set('lang', this.currentLang);
            history.replaceState(null, '', url);
        },
        updateDocumentLanguage() {
            document.documentElement.lang = this.currentLang === 'zh' ? 'zh-CN' : 'en';
        },
        handleHashNavigation() {
            const hash = location.hash.replace('#','');
            if (this.tabs.some(tab => tab.id === hash)) this.activeTab = hash;
            if (this.configSubTabs.some(tab => tab.id === hash)) {
                this.activeTab = 'config';
                this.configSubTab = hash;
            }
            if (hash === 'welcome') {
                this.showWelcome = true;
                this.activeTab = 'config';
                this.configSubTab = 'api';
            }
        },
        /* ── 主题 ── */
        setLayout(layout) {
            this.layout = layout === 'top' ? 'top' : 'side';
            document.documentElement.dataset.layout = this.layout;
        },
        toggleLayout() {
            this.setLayout(this.layout === 'side' ? 'top' : 'side');
            safeStorage('setItem', 'translex-layout', this.layout);
        },
        initTheme() {
            this.setLayout(safeStorage('getItem', 'translex-layout'));
            const saved = safeStorage('getItem', 'translex-theme');
            this.theme = ['light', 'dark'].includes(saved) ? saved : 'system';
            // MediaQueryList 留在局部变量（存进 data 会被 Vue reactivity Proxy 化，导致 change 监听失效）
            const mq = matchMedia('(prefers-color-scheme: dark)');
            this.systemDark = mq.matches;
            mq.addEventListener('change', e => {
                this.systemDark = e.matches;
                if (this.theme === 'system') this.applyTheme();
            });
            // 切回 WebUI 标签页时重新读取系统主题（处理切系统后未触发 change 的情况）
            document.addEventListener('visibilitychange', () => {
                if (!document.hidden && this.theme === 'system') {
                    this.systemDark = matchMedia('(prefers-color-scheme: dark)').matches;
                    this.applyTheme();
                }
            });
            this.applyTheme();
        },
        cycleTheme() {
            this.theme = this.theme === 'system' ? 'dark' : this.theme === 'dark' ? 'light' : 'system';
            safeStorage('setItem', 'translex-theme', this.theme);
            this.applyTheme();
        },
        applyTheme() {
            document.documentElement.setAttribute('data-theme', this.darkTheme ? 'dark' : 'light');
        },
        /* ── Toast ── */
        showToast(message, type) {
            const t = { message, type: type||'info', id: Date.now()+Math.random() };
            this.toasts.push(t);
            setTimeout(() => { const i = this.toasts.indexOf(t); if (i>-1) this.toasts.splice(i,1); }, 3500);
        },
        /* ── 配置 ── */
        runeChoices(part) {
            return part.choices.map(choice => ({value:choice.value, label:choice[this.currentLang]}));
        },
        ownRuneMode() {
            return this.config.hideOwnSkyBlockRunes ? 'all' : this.config.replaceBoundRunes ? 'bound' : 'original';
        },
        setOwnRuneMode(mode) {
            this.config.hideOwnSkyBlockRunes = mode === 'all';
            this.config.replaceBoundRunes = mode !== 'original';
        },
        otherRuneMode() {
            return !this.config.hideOtherSkyBlockRunes ? 'show' : this.config.filterOtherRunesById ? 'selected' : 'all';
        },
        setOtherRuneMode(mode) {
            this.config.hideOtherSkyBlockRunes = mode !== 'show';
            this.config.filterOtherRunesById = mode === 'selected';
        },
        selectOtherRunes(ids, hide) {
            const selected = new Set(this.config.hiddenOtherRunes);
            for (const id of ids) {
                if (hide) selected.add(id);
                else selected.delete(id);
            }
            this.config.hiddenOtherRunes = [...selected];
            if (!selected.size) this.otherRuneReview = false;
        },
        toggleOtherRuneGroup(part) {
            this.selectOtherRunes(part.choices.map(c => c.value), part.choices.length !== part.selected.length);
        },
        replacingRune(slot) {
            const look = this.runeBinding(slot);
            const choices = this.runeOptions.find(p => p.key === slot)?.choices;
            const valid = look && look !== 'off' && (!choices || look.split('+').some(id => choices.some(c => c.value === id)));
            return this.config.hideOwnSkyBlockRunes || !!(this.config.replaceBoundRunes && valid);
        },
        originalRuneText(part) {
            const item = this.runeEquipment[part.key];
            if (!item?.runed) return '';
            if (item.runeId === '') return this.lang.runeUnknown;
            const hide = this.replacingRune(part.key);
            if (!item.runeId) return hide ? this.lang.runeReplacing : this.lang.runePaused;
            const original = this.otherRuneOptions.flatMap(p => p.choices)
                .find(c => c.value === item.runeId)?.[this.currentLang] || item.runeId;
            const baseline = this.configBaseline;
            const saved = this.savedItemRunes[item.key];
            const wasHidden = baseline?.hideOwnSkyBlockRunes || !!(baseline?.replaceBoundRunes && saved && saved !== 'off');
            const changed = hide !== wasHidden || (hide && (Object.hasOwn(this.config.itemRunes,item.key) ||
                this.runeBinding(part.key) === null && this.config.localRunes[part.key] !== baseline?.localRunes?.[part.key]));
            const prefix = changed ? this.lang.runeAfterSave : '';
            if (!hide) return prefix + this.lang.runePaused + original;
            const local = this.runeSummary(part);
            return prefix + this.lang.runeHide + original + (local ? this.lang.runeInstead + local : '');
        },
        runeItemKey(slot) {
            return this.runeEquipment[slot]?.key || '';
        },
        runeBinding(slot) {
            const key = this.runeItemKey(slot);
            if (!key) return null;
            return Object.hasOwn(this.config.itemRunes,key) ? this.config.itemRunes[key] : this.savedItemRunes[key] ?? null;
        },
        runeItemTitle(slot) {
            const item = this.runeEquipment[slot];
            if (!item) return this.lang.runeNoItem;
            return item.key ? item.name+'  #'+item.key.slice(-8) : item.name+' · '+this.lang.runeNoId;
        },
        editRuneBinding(slot, value) {
            const key = this.runeItemKey(slot);
            if (!key) return;
            if ((this.savedItemRunes[key] ?? null) === value) delete this.config.itemRunes[key];
            else this.config.itemRunes[key] = value;
        },
        runeLayers(slot) {
            if (!this.runeDefaults && !this.runeItemKey(slot)) return [];
            const value = this.runeDefaults ? this.config.localRunes[slot] : (this.runeBinding(slot) ?? this.config.localRunes[slot]);
            return value && value !== 'off' ? value.split('+') : [];
        },
        toggleRuneLayer(slot, value) {
            const layers = this.runeLayers(slot);
            const index = layers.indexOf(value);
            if (value === 'off') layers.length = 0;
            else if (index !== -1) layers.splice(index, 1);
            else if (layers.length < this.runeLayerLimit) layers.push(value);
            this.setLocalRune(slot, layers.join('+') || 'off');
        },
        runeSummary(part) {
            const ids = this.runeLayers(part.key);
            return ids.map(id => part.choices.find(c => c.value === id)?.[this.currentLang] || id).join(' + ');
        },
        setLocalRune(slot, value) {
            if (!this.runeDefaults) return this.editRuneBinding(slot, value);
            if (value === 'off') delete this.config.localRunes[slot];
            else this.config.localRunes[slot] = value;
        },
        setShaftFeature(id, enabled) {
            const options = this.config.shaft;
            const all = this.shaftSchema.groups.flatMap(group => group.features);
            if (!all.includes(id)) return;
            const selected = new Set(options.features);
            if (enabled) selected.add(id);
            else selected.delete(id);
            options.features = all.filter(key => selected.has(key));
        },
        sanitizedConfig() {
            // 仅取要保存的字段（剔除 targetLanguageMode 前端状态）
            const c = this.config;
            return {
                apiKey:c.apiKey, apiUrl:c.apiUrl, model:c.model, provider:c.provider, maxTokens:c.maxTokens, anthropicVersion:c.anthropicVersion,
                ...(c.shaft ? {shaft:c.shaft} : {}),
                itemHintMode:c.itemHintMode,
                localRunes:{...c.localRunes},
                itemRunes:{...c.itemRunes},
                replaceBoundRunes:c.replaceBoundRunes,
                filterOtherRunesById:c.filterOtherRunesById,
                hiddenOtherRunes:[...c.hiddenOtherRunes].sort(),
                chatCopyTrigger:c.chatCopyTrigger, chatCopyKeepName:c.chatCopyKeepName,
                chatCopyKeepCount:c.chatCopyKeepCount, chatCopyKeepButton:c.chatCopyKeepButton,
                presets:(c.presets || []).map(p => ({
                    name:p.name, provider:p.provider, apiUrl:p.apiUrl, apiKey:p.apiKey || '',
                    ...(p.copyKeyFrom !== undefined ? {copyKeyFrom:p.copyKeyFrom} : {}),
                    model:p.model, maxTokens:p.maxTokens, anthropicVersion:p.anthropicVersion
                })), activePreset:c.activePreset,
                targetLanguage:c.targetLanguage, userChatPrompt:c.userChatPrompt, userItemPrompt:c.userItemPrompt, properNounMode:c.properNounMode,
                translationMode:c.translationMode, buttonStyle:c.buttonStyle, enableTranslateButton:c.enableTranslateButton, outputMode:c.outputMode, ravengardMode:c.ravengardMode, enableScreenTranslation:c.enableScreenTranslation, enableEntityTranslation:c.enableEntityTranslation, enableBossBarTranslation:c.enableBossBarTranslation, enableNpcTranslation:c.enableNpcTranslation, hideOwnSkyBlockRunes:c.hideOwnSkyBlockRunes, hideOtherSkyBlockRunes:c.hideOtherSkyBlockRunes, enableConfigShortcut:c.enableConfigShortcut, enableCloudMetadataSync:c.enableCloudMetadataSync, enableCloudPresetPackages:c.enableCloudPresetPackages, enableCloudNotices:c.enableCloudNotices, enabledCloudPresetIdsText:c.enabledCloudPresetIdsText, styleProtocol:c.styleProtocol, tspChecksum:c.tspChecksum,
                enableCachePersistence:c.enableCachePersistence, enablePeriodicSave:c.enablePeriodicSave, periodicSaveInterval:c.periodicSaveInterval, cacheMaxEntries:c.cacheMaxEntries, backgroundInputTokensPerMinute:c.backgroundInputTokensPerMinute,
                enableChatCompact:c.enableChatCompact, compactTimeSeconds:c.compactTimeSeconds, compactColorCode:c.compactColorCode,
                temperature:c.temperature, structuredOutput:c.structuredOutput,
            };
        },
        reloadConfig() {
            if (!this.hasUnsavedChanges || confirm(this.lang.reloadWarn)) return this.fetchConfig();
        },
        async fetchConfig(preserveTest = false) {
            const prior = preserveTest && this.testResult?.success ? this.testResult : null;
            const connectionVersion = this.configVersions?.connection;
            this.invalidateTest();
            this.configLoading = true;
            try {
                const res = await fetch(this.apiUrl('/api/config'));
                if (!res.ok) throw new Error('HTTP '+res.status);
                const d = await res.json();
                const c = this.config;
                this.shaftSchema = d.shaftSchema || null;
                c.shaft = d.shaft && Array.isArray(d.shaft.features) ? d.shaft : null;
                // The server deliberately never sends the secret. Keep only
                // its presence and a short masked preview in the browser.
                c.apiKey='';
                c.apiKeySet=!!d.apiKeySet;
                c.apiKeyMasked=d.apiKeyMasked||'';
                c.clearApiKey=false;
                c.apiUrl=d.apiUrl||''; c.model=d.model||''; c.provider=d.provider||'openai';
                c.maxTokens=d.maxTokens||4096; c.anthropicVersion=d.anthropicVersion||'2023-06-01';
                c.presets=Array.isArray(d.presets) ? d.presets.map(p => ({
                    ...p,
                    apiKey:'',
                    apiKeySet:!!p.apiKeySet,
                    apiKeyMasked:p.apiKeyMasked||''
                })) : [];
                c.activePreset=d.activePreset||'';
                this.selectedPreset=d.activePreset||'';
                c.targetLanguage=d.targetLanguage||'Simplified Chinese (简体中文)';
                c.targetLanguageMode=d.targetLanguageMode||'preset';
                c.itemHintMode=d.itemHintMode||'auto';
                this.runeOptions=Array.isArray(d.runeOptions) ? d.runeOptions : [];
                this.otherRuneOptions=Array.isArray(d.otherRuneOptions) ? d.otherRuneOptions : [];
                c.filterOtherRunesById=!!d.filterOtherRunesById;
                c.hiddenOtherRunes=Array.isArray(d.hiddenOtherRunes) ? [...d.hiddenOtherRunes] : [];
                if (!c.hiddenOtherRunes.length) this.otherRuneReview=false;
                this.runeEquipment={...d.runeEquipment};
                c.replaceBoundRunes=d.replaceBoundRunes!==false;
                this.savedItemRunes={...d.itemRunes};
                c.itemRunes={};
                if (!d.runeEquipment) this.runeDefaults=true;
                this.runeLayerLimit=Number.isInteger(d.runeLayerLimit) ? d.runeLayerLimit : 4;
                c.localRunes={...d.localRunes};
                c.chatCopyTrigger=d.chatCopyTrigger||'right';
                c.chatCopyKeepName=d.chatCopyKeepName!==false;
                c.chatCopyKeepCount=d.chatCopyKeepCount!==false;
                c.chatCopyKeepButton=d.chatCopyKeepButton===true;
                c.userChatPrompt=d.userChatPrompt||''; c.userItemPrompt=d.userItemPrompt||''; c.properNounMode=d.properNounMode||'keep';
                c.translationMode=d.translationMode||'auto'; c.buttonStyle=d.buttonStyle||'NORMAL';
                c.enableTranslateButton=d.enableTranslateButton!==false; c.outputMode=d.outputMode||'chat'; c.ravengardMode=!!d.ravengardMode; c.enableScreenTranslation=!!d.enableScreenTranslation; c.enableEntityTranslation=d.enableEntityTranslation!==false; c.enableBossBarTranslation=d.enableBossBarTranslation!==false; c.enableNpcTranslation=d.enableNpcTranslation!==false; c.hideOwnSkyBlockRunes=!!d.hideOwnSkyBlockRunes; c.hideOtherSkyBlockRunes=!!d.hideOtherSkyBlockRunes; c.enableConfigShortcut=!!d.enableConfigShortcut; c.enableCloudMetadataSync=!!d.enableCloudMetadataSync; c.enableCloudPresetPackages=!!d.enableCloudPresetPackages; c.enableCloudNotices=!!d.enableCloudNotices; c.enabledCloudPresetIdsText=d.enabledCloudPresetIdsText||''; c.styleProtocol=d.styleProtocol||'HYBRID'; c.tspChecksum=d.tspChecksum!==false;
                this.availableCloudPresetIds=Array.isArray(d.availableCloudPresetIds)?d.availableCloudPresetIds:[];
                this.loadedCloudPresetIds=Array.isArray(d.loadedCloudPresetIds)?d.loadedCloudPresetIds:[];
                c.enableCachePersistence=d.enableCachePersistence!==false; c.enablePeriodicSave=d.enablePeriodicSave!==false;
                c.periodicSaveInterval=d.periodicSaveInterval||24000; c.cacheMaxEntries=d.cacheMaxEntries||20000; c.backgroundInputTokensPerMinute=d.backgroundInputTokensPerMinute ?? 0;
                c.enableChatCompact=d.enableChatCompact!==false; c.compactTimeSeconds=d.compactTimeSeconds??120;
                c.compactColorCode=d.compactColorCode||'GRAY'; c.webDebug=!!d.webDebug;
                c.temperature=(typeof d.temperature==='number')?d.temperature:0.3; c.structuredOutput=!!d.structuredOutput;
                if (Array.isArray(d.availableProviders) && d.availableProviders.length) this.availableProviders = d.availableProviders;
                this.configBaseline = JSON.parse(JSON.stringify(this.sanitizedConfig()));
                this.configVersions = d.versions;
                this.configReadError = !!d.readError;
                if (prior && connectionVersion && connectionVersion === d.versions?.connection) {
                    this.testResult = prior;
                }
                this.needsRetest = false;
                this.configConflict = false;
            } catch(e) { this.showToast(this.lang.loadFailed+': '+e.message, 'error'); }
            finally { this.configLoading = false; }
        },
        async saveConfig() {
            if (this.configLoading || this.configSaving || this.configReadError || !this.configVersions || !this.hasUnsavedChanges) return;
            this.configSaving = true;
            try {
                const c = this.config;
                const enteredApiKey = typeof c.apiKey === 'string'
                    && c.apiKey.trim() !== ''
                    && c.apiKey !== 'YOUR_API_KEY_HERE';
                const payload = {versions:this.configVersions};
                for (const [field, value] of Object.entries(this.sanitizedConfig())) {
                    if (JSON.stringify(value) !== JSON.stringify(this.configBaseline[field])) payload[field] = value;
                }
                // Empty means "keep the server-side value". A non-empty
                // value is a replacement and wins over a stale clear flag.
                if (!enteredApiKey) delete payload.apiKey;
                if (!enteredApiKey && c.clearApiKey) payload.clearApiKey = true;
                const res = await fetch(this.apiUrl('/api/config/save'), {
                    method:'POST', headers:{'Content-Type':'application/json'},
                    body: JSON.stringify(payload)
                });
                const d = await res.json();
                if (d.success) {
                    this.showToast(d.reloaded === false ? this.lang.saveDeferred : this.lang.saveSuccess, 'success');
                    // Refresh the redacted representation so the typed key
                    // does not remain in the WebUI state after saving.
                    // A change to unrelated settings must not lose a verified connection.
                    await this.fetchConfig(true);
                    await this.fetchCloudNotices();
                }
                else if (d.shaftField && this.shaftSchema) {
                    const field = d.shaftField;
                    const group = this.shaftSchema.groups.find(g => g.fields.some(f => f.id === field));
                    if (group) this.shaftGroupId = group.id;
                    this.configSubTab = 'shaft';
                    this.showToast(this.shaftText.invalid.replace('%s', this.shaftText['field.'+field] || field), 'error');
                }
                else if (res.status === 423) {
                    this.configReadError = true;
                    this.showToast(this.lang.readError, 'error');
                }
                else if (res.status === 409 && d.runeItemChanged) {
                    this.configSubTab = 'runes';
                    this.showToast(this.lang.runeChanged, 'error');
                }
                else if (res.status === 409) {
                    this.configConflict = true;
                    this.invalidateTest();
                    this.showToast(this.lang.editConflict, 'error');
                } else this.showToast(this.lang.saveFailed+': '+(d.error||''), 'error');
            } catch(e) { this.showToast(this.lang.saveFailed+': '+e.message, 'error'); }
            finally { this.configSaving = false; }
        },
        async fetchCloudNotices() {
            try {
                const res = await fetch(this.apiUrl('/api/cloud/notices'));
                if (!res.ok) return;
                const data = await res.json();
                this.cloudNotices = {
                    state: data.state || 'DISABLED',
                    latestVersion: data.latestVersion || '',
                    updatedAt: data.updatedAt || '',
                    lastSuccessAt: data.lastSuccessAt || '',
                    error: data.error || '',
                    downloadUrl: data.downloadUrl || '',
                    changelogUrl: data.changelogUrl || '',
                    announcements: Array.isArray(data.announcements) ? data.announcements : []
                };
            } catch (_) { /* Status stays at the last known local snapshot. */ }
        },
        async setWebDebugMode(value) {
            const requested = !!value;
            try {
                const res = await fetch(this.apiUrl('/api/debug/mode'), {
                    method:'POST',
                    headers:{'Content-Type':'application/json'},
                    body: JSON.stringify({enabled: requested})
                });
                const d = await res.json();
                if (!res.ok || !d.success) throw new Error(d.error || ('HTTP '+res.status));
                this.config.webDebug = !!d.enabled;
                this.showToast(this.config.webDebug
                    ? this.lang.enabled + ' — ' + this.lang.webDebugMode
                    : this.lang.disabled + ' — ' + this.lang.webDebugMode, 'success');
            } catch(e) {
                this.config.webDebug = !requested;
                this.showToast(this.lang.saveFailed+': '+e.message, 'error');
            }
        },
        /* ── 连接测试（新） ── */
        invalidateTest() {
            if (this.testing || this.testResult) this.needsRetest = true;
            this.testRevision++;
            this.testing = false;
            this.testResult = null;
        },
        async testConnection() {
            if (this.configLoading || this.configSaving || this.testing || !this.configVersions) return;
            if (this.config.clearApiKey && !this.config.apiKey.trim()) return;
            const revision = ++this.testRevision;
            this.testing = true; this.testResult = null;
            try {
                const c = this.config;
                const res = await fetch(this.apiUrl('/api/test'), {
                    method:'POST', headers:{'Content-Type':'application/json'},
                    body: JSON.stringify({
                        provider:c.provider, apiUrl:c.apiUrl, apiKey:c.apiKey,
                        activePreset:c.activePreset, connectionVersion:this.configVersions.connection,
                        clearApiKey:!!c.clearApiKey && !c.apiKey.trim(),
                        model:c.model, maxTokens:Math.min(c.maxTokens,64),
                        anthropicVersion:c.anthropicVersion
                    })
                });
                const result = await res.json();
                if (revision !== this.testRevision) return;
                if (res.status === 409) result.message = this.lang.editConflict;
                this.testResult = result;
            } catch(e) {
                if (revision === this.testRevision) this.testResult = {success:false, message:'Network: '+e.message};
            } finally { if (revision === this.testRevision) this.testing = false; }
        },
        /* ── 预设 ── */
        applyPreset() {
            const p = (this.config.presets||[]).find(x => x.name === this.selectedPreset);
            if (!p) return;
            this.config.provider=p.provider||'openai'; this.config.apiUrl=p.apiUrl||''; this.config.model=p.model||'';
            this.config.maxTokens=p.maxTokens||4096; this.config.anthropicVersion=p.anthropicVersion||'2023-06-01';
            // Presets expose only apiKeySet/apiKeyMasked. The actual key is
            // resolved by the server from the selected preset.
            this.config.apiKey = p.apiKey || '';
            this.config.apiKeySet = !!p.apiKeySet;
            this.config.apiKeyMasked = p.apiKeyMasked || '';
            this.config.clearApiKey = false;
            this.config.activePreset = p.name;
            this.showToast(this.lang.presetApply+': '+p.name, 'success');
        },
        savePreset() {
            const name = this.newPresetName.trim(); if (!name) return;
            const c = this.config;
            const preset = { name, provider:c.provider, apiUrl:c.apiUrl, apiKey:c.apiKey, model:c.model, maxTokens:c.maxTokens, anthropicVersion:c.anthropicVersion,
                apiKeySet:c.apiKeySet, apiKeyMasked:c.apiKeyMasked };
            if (!c.apiKey.trim() && c.apiKeySet && !c.clearApiKey) {
                // The empty source means the saved active connection. Never send the masked string as a key.
                const applied = c.presets?.find(p => p.name === c.activePreset);
                const source = applied?.copyKeyFrom ?? (c.activePreset === this.configBaseline?.activePreset ? '' : c.activePreset);
                const original = source ? this.configBaseline?.presets?.find(p => p.name === source) : this.configBaseline;
                if (!original || original.apiUrl !== c.apiUrl || original.provider !== c.provider) {
                    this.showToast(this.lang.presetNeedsKey, 'error');
                    return;
                }
                preset.copyKeyFrom = source;
            }
            if (!Array.isArray(this.config.presets)) this.config.presets = [];
            const i = this.config.presets.findIndex(x => x.name === name);
            if (i >= 0) this.config.presets.splice(i,1,preset); else this.config.presets.push(preset);
            this.config.activePreset = name; this.selectedPreset = name; this.newPresetName = '';
            this.showToast(this.lang.presetSaveCurrent+': '+name, 'success');
        },
        deletePreset() {
            if (!this.selectedPreset) return;
            this.config.presets = (this.config.presets||[]).filter(x => x.name !== this.selectedPreset);
            if (this.config.activePreset === this.selectedPreset) this.config.activePreset = '';
            this.selectedPreset = '';
            this.showToast(this.lang.presetDelete, 'success');
        },
        /* ── 指标 / 图表 ── */
        async fetchRecoveryStats() {
            try {
                const res = await fetch(this.apiUrl("/api/recovery-stats"));
                if (!res.ok) throw new Error("HTTP "+res.status);
                this.recoveryStats = await res.json();
            } catch(e) {}
        },
        async fetchMetrics() {
            this.metricsLoading = true;
            try {
                const res = await fetch(this.apiUrl('/api/metrics'));
                if (!res.ok) throw new Error('HTTP '+res.status);
                const d = await res.json();
                this.metrics = {
                    localHits:d.localHits||0, localCacheWrites:d.localCacheWrites||0,
                    aiRequests:d.aiRequests||0,
                    totalEstimatedTokens:d.totalEstimatedTokens||0, totalSavedTokens:d.totalSavedTokens||0,
                    totalCacheObservedPromptTokens:d.totalCacheObservedPromptTokens||0,
                    totalActualCachedPromptTokens:d.totalActualCachedPromptTokens||0,
                    totalActualTokens:d.totalActualTokens||0, hasActualTokenData:!!d.hasActualTokenData,
                    latencyHistory:Array.isArray(d.latencyHistory)?d.latencyHistory:[],
                    cacheDiagnostics:{memoryEntries:0,indexedEntries:0,pendingEntries:0,l1ReadHits:0,l2ReadHits:0,physicalReadMisses:0,shardWriteSuccesses:0,shardWriteFailures:0,translationHttpSends:0,lookups:{}, ...d.cacheDiagnostics},
                };
                // 成本趋势：每次请求的实际 token 消耗（非累计值，真实起伏）
                this.costHistory = Array.isArray(d.tokenHistory) ? d.tokenHistory.slice(-30) : [];
                this.metricsError = false;
            } catch(e) { this.metricsError = true; } finally { this.metricsLoading = false; }
        },
        async fetchTraces() {
            try {
                const res = await fetch(this.apiUrl('/api/traces'));
                if (!res.ok) throw new Error('HTTP '+res.status);
                const d = await res.json();
                const oldMap = {}; this.traces.forEach(t => oldMap[t.id] = t.expanded);
                this.traces = (d||[]).map(t => ({...t, expanded: oldMap[t.id] || false}));
            } catch(e) {}
        },
        toggleTrace(idx) { this.traces[idx].expanded = !this.traces[idx].expanded; },
        /* ── SSE / 控制台 ── */
        connectSSE() {
            this.eventSource = new EventSource(this.apiUrl('/api/debug/console'));
            this.eventSource.onopen = () => { this.connected = true; };
            this.eventSource.onerror = () => { this.connected = false; };
            this.eventSource.onmessage = (e) => this.appendConsoleLine(e.data);
        },
        appendConsoleLine(raw) {
            try { const o = JSON.parse(raw); this.consoleLines.push(o); }
            catch(e) { this.consoleLines.push({timestamp:'',level:'INFO',message:raw}); }
            if (this.consoleLines.length > 500) this.consoleLines.splice(0, this.consoleLines.length - 500);
        },
        clearConsole() { this.consoleLines = []; },
        /* ── Spam ── */
        async loadSpamFilters() {
            this.spamLoading = true;
            try {
                const res = await fetch(this.apiUrl('/api/spam-filters'));
                if (!res.ok) throw new Error('HTTP '+res.status);
                const d = await res.json();
                this.spamEnabled = d.enabled !== false;
                this.spamFilters = Array.isArray(d.filters) ? d.filters : [];
                this.spamLoaded = true;
            } catch(e) { this.showToast(this.lang.spamLoadFailed, 'error'); }
            finally { this.spamLoading = false; }
        },
        async saveSpamFilters() {
            if (this.spamFilters.some(f => !f.patternString?.trim())) {
                this.showToast(this.lang.spamInvalid, 'error');
                return;
            }
            this.spamSaving = true;
            try {
                const res = await fetch(this.apiUrl('/api/spam-filters/save'), {
                    method:'POST', headers:{'Content-Type':'application/json'},
                    body: JSON.stringify({ enabled:this.spamEnabled, filters:this.spamFilters })
                });
                const d = await res.json();
                if (d.success) this.showToast(this.lang.spamSaved, 'success');
                else this.showToast(res.status===400 ? this.lang.spamInvalid : this.lang.spamSaveFailed, 'error');
            } catch(e) { this.showToast(this.lang.spamSaveFailed, 'error'); }
            finally { this.spamSaving = false; }
        },
        addSpamFilter() { this.spamFilters.push({name:this.lang.spamNewFilter, patternString:'', type:'CONTAINS', state:'NORMAL', formatted:false}); },
        removeSpamFilter(i) { this.spamFilters.splice(i,1); },
        spamRowPlaceholders() { return { name:this.lang.spamNamePlaceholder, pattern:this.lang.spamPatternPlaceholder, colorHelp:this.lang.spamColorCodeHelp, delete:this.lang.spamDelete }; },
        /* ── 工具 ── */
        formatTokens(n) { if (!n) return '0'; if (n >= 1e6) return (n/1e6).toFixed(1)+'M'; if (n >= 1e3) return (n/1e3).toFixed(1)+'k'; return String(n); },
        formatJson(s) { if (!s) return ''; try { return JSON.stringify(JSON.parse(s), null, 2); } catch(e) { return s; } },
    },
    mounted() {
        this.initTheme();
        this.detectLanguage();
        this.handleHashNavigation();
        window.addEventListener('hashchange', () => this.handleHashNavigation());
        this.handleClearApiKey = () => {
            this.config.apiKey = '';
            this.config.apiKeySet = false;
            this.config.apiKeyMasked = '';
            this.config.clearApiKey = true;
        };
        window.addEventListener('translex-clear-api-key', this.handleClearApiKey);
        Promise.all([this.fetchConfig(), this.fetchCloudNotices(), this.fetchMetrics(), this.fetchTraces(), this.fetchRecoveryStats()]).then(() => {
            // 首次加载后若 apiKey 是占位符且 #welcome，显示欢迎
            if (location.hash === '#welcome' && this.isApiKeyPlaceholder) this.showWelcome = true;
        });
        this.connectSSE();
        this.metricsTimer = setInterval(() => this.fetchMetrics(), 5000);
        this.recoveryTimer = setInterval(() => this.fetchRecoveryStats(), 5000);
        this.tracesTimer = setInterval(() => this.fetchTraces(), 3000);
        this.cloudNoticesTimer = setInterval(() => {
            if (this.config.enableCloudNotices) this.fetchCloudNotices();
        }, 30000);
    },
    beforeUnmount() {
        if (this.eventSource) this.eventSource.close();
        if (this.handleClearApiKey) window.removeEventListener('translex-clear-api-key', this.handleClearApiKey);
        if (this.metricsTimer) clearInterval(this.metricsTimer);
            if (this.recoveryTimer) clearInterval(this.recoveryTimer);
        if (this.tracesTimer) clearInterval(this.tracesTimer);
        if (this.cloudNoticesTimer) clearInterval(this.cloudNoticesTimer);
    }
});
return app;
}

// 注册组件并挂载（脚本在 head 执行，需等 DOM 就绪再挂载）
function __bootTranslex() {
  try {
    const __app = buildApp();
    window.TranslexVisuals(__app);
    if (window.TranslexComponents) window.TranslexComponents(__app);
    __app.mount('#app');
    const __root = document.getElementById('app');
    if (__root) __root.removeAttribute('v-cloak');
  } catch(e) {
    console.error('[Translex] mount failed:', e);
    alert('Translex 挂载失败: ' + (e.message||e) + '\n' + (e.stack||''));
  }
}
if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', __bootTranslex);
} else {
  __bootTranslex();
}
