package top.iencand.translex.client.rune;

import net.minecraft.world.phys.Vec3;

import java.util.random.RandomGenerator;

/** A prepared local effect. World and mannequin supply the same anchor, clock and shared budget. */
interface RunePlayback {
    int duration();
    default RuneMotion.Track motion() { return null; }

    void render(int age, Vec3 at, float yaw, LocalRuneParticles out, LocalRuneModels models, RandomGenerator rng);

    default void wear(int age, RuneMotion.Clock clock, int originalTick, Vec3 at, float yaw,
                      LocalRuneParticles out, LocalRuneModels models, RandomGenerator rng) {
        render(age, at, yaw, out, models, rng);
    }
}
