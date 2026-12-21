package top.iencand.translex.client.translate.entity;

import top.iencand.translex.client.translate.cache.DynamicLabelGate;

import java.util.function.LongSupplier;

/** Independent entity session and bounded render cache. */
public final class EntityTranslationGate extends DynamicLabelGate {
    public EntityTranslationGate() { this(2048); }
    public EntityTranslationGate(int capacity) { this(capacity, System::nanoTime); }
    public EntityTranslationGate(int capacity, LongSupplier clock) { super(capacity, clock); }
}
