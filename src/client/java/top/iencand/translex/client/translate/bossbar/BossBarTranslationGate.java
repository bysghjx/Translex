package top.iencand.translex.client.translate.bossbar;

import top.iencand.translex.client.translate.cache.DynamicLabelGate;

import java.util.function.LongSupplier;

/** Independent bossbar session and bounded render cache. */
public final class BossBarTranslationGate extends DynamicLabelGate {
    public BossBarTranslationGate() { this(256); }
    public BossBarTranslationGate(int capacity) { this(capacity, System::nanoTime); }
    public BossBarTranslationGate(int capacity, LongSupplier clock) { super(capacity, clock); }
}
