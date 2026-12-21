package top.iencand.translex.client.rune;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;

interface RuneRule {
    String id();
    RuneEffect.Trigger trigger();
    /** Coarse index only. Material particles bypass this index and still require matches(). */
    boolean emits(ParticleType<?> type);
    boolean matches(ParticleOptions particle);
    default boolean matchesSound(String path) { return false; }
}
