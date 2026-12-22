package top.iencand.translex.client.mixin;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Create a sprite instance without registering or ticking it in the world particle engine. */
@Mixin(ParticleEngine.class)
public interface RuneParticleFactory {
    @Invoker("makeParticle")
    Particle translex$makePreviewParticle(ParticleOptions option, double x, double y, double z,
                                          double vx, double vy, double vz);
}
