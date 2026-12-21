package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationRequestContext;

/**
 * 描述一条翻译管线差异的不可变配置对象。
 *
 * <p>让同一个 {@link BatchDispatcher} 类被聊天管线和物品管线两份实例复用而互不串扰：
 * <ul>
 *   <li>{@code displayIdPrefix} —— 进度行标记前缀（聊天 {@code "TL_CHAT"} / 物品 {@code "TL_ITEM"}），
 *       两条管线各用独立 displayId，进度行不会互相覆盖。</li>
 *   <li>{@code windowMs} —— 批处理窗口（毫秒），各管线可独立设定。</li>
 *   <li>{@code promptFactory} —— 该管线的 prompt 生成器，在任务提交时使用同一个配置
 *       对象生成并复制进请求上下文。</li>
 * </ul>
 */
public final class PipelineConfig {

    private final String displayIdPrefix;
    private final long windowMs;
    private final Function<ModConfig, String> systemPromptFactory;
    private final Function<ModConfig, String> userPromptFactory;
    private final String threadName;
    private final RequestPriority priority;

    public PipelineConfig(String displayIdPrefix, long windowMs,
                          Function<ModConfig, String> systemPromptFactory,
                          Function<ModConfig, String> userPromptFactory,
                          String threadName) {
        this(displayIdPrefix, windowMs, systemPromptFactory, userPromptFactory, threadName, RequestPriority.MANUAL);
    }

    public PipelineConfig(String displayIdPrefix, long windowMs,
                          Function<ModConfig, String> systemPromptFactory,
                          Function<ModConfig, String> userPromptFactory, String threadName, RequestPriority priority) {
        this.priority = priority;
        this.displayIdPrefix = displayIdPrefix;
        this.windowMs = windowMs;
        this.systemPromptFactory = systemPromptFactory;
        this.userPromptFactory = userPromptFactory;
        this.threadName = threadName;
    }

    /** Only the two fixed label prompts depend exclusively on language and proper-noun mode. */
    static Function<ModConfig, String> labelPrompt(BiFunction<String, String, String> create) {
        return new Function<>() {
            private String language, mode, prompt;
            @Override public synchronized String apply(ModConfig cfg) {
                if (prompt == null || !Objects.equals(language, cfg.targetLanguage)
                        || !Objects.equals(mode, cfg.properNounMode)) {
                    language = cfg.targetLanguage;
                    mode = cfg.properNounMode;
                    prompt = create.apply(language, mode);
                }
                return prompt;
            }
        };
    }

    /** 进度行 displayId 前缀（如 {@code "TL_CHAT"}）。批处理 displayId = prefix + "_BATCH"。 */
    public String displayIdPrefix() { return displayIdPrefix; }

    /** 批处理窗口（毫秒）。 */
    public long windowMs() { return windowMs; }

    /** 在任务提交时复制当前配置，形成不可变请求上下文。 */
    public TranslationRequestContext captureContext() {
        ModConfig config = ModConfig.get();
        return TranslationRequestContext.fromConfig(
                config,
                systemPromptFactory.apply(config),
                userPromptFactory.apply(config));
    }

    /** 调度线程名（便于日志/排查）。 */
    public String threadName() { return threadName; }

    RequestPriority priority() { return priority; }
}
