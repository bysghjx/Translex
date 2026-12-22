package top.iencand.translex.client.rune;

import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.SpellParticleOption;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.core.particles.ParticleTypes.*;

/** Local-only animations. All emitters share one budget, including simultaneous arrows and crop breaks. */
final class LocalRuneParticles {
    interface Sink {
        void add(ParticleOptions particle, double x, double y, double z, double vx, double vy, double vz);
    }

    static final int LIMIT = 72;
    private static final double TAU = 2 * Math.PI;
    private static final int[] RAINBOW = {0xff4f68, 0xff993d, 0xffda52, 0x51db86, 0x49cafa, 0x7469ff, 0xd05bff};
    private static final int[] ORNAMENTS = {0xffd23e, 0x3f80ff, 0xc062ff, 0xffffff, 0x54d569, 0xff3654};
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final DustParticleOptions[] ICE_TIPS = {
            new DustParticleOptions(0x448cce, .68f), new DustParticleOptions(0x82ddf5, .68f),
            new DustParticleOptions(0xc9f4ff, .68f)};
    private static final DustParticleOptions ICE_TAIL = new DustParticleOptions(0x74cfff, .47f);
    private static final DustParticleOptions[] PEACOCK = feathers(0x066e72, 0x00b286, 0x265dea, 0x62e4f3);
    private static final DustParticleOptions[] TURKEY = feathers(0x783e26, 0xbf5724, 0xff932a, 0xffcf68);
    private static final double[] FEATHER_RADII = {.43, .64, .84, .95};

    private static DustParticleOptions[] feathers(int a, int b, int c, int d) {
        return new DustParticleOptions[]{new DustParticleOptions(a, .9f), new DustParticleOptions(b, 1.02f),
                new DustParticleOptions(c, 1.22f), new DustParticleOptions(d, .84f)};
    }
    private final Sink sink;
    private int left = LIMIT;
    private int tick;

    LocalRuneParticles(Sink sink) { this.sink = sink; }

    void begin(int tick) {
        this.tick = tick;
        left = LIMIT;
    }

    int remaining() { return left; }

    /** Set aside part of the same budget for later layers, returning unused particles immediately. */
    int reserve(int following) {
        if (following <= 0) return 0;
        int n = Math.min(following * 12, left * following / (following + 1));
        left -= n;
        return n;
    }

    void release(int held) { left += held; }

    void emit(ParticleOptions particle, Vec3 at, double vx, double vy, double vz) {
        emit(particle, at.x, at.y, at.z, vx, vy, vz);
    }

    void emit(ParticleOptions particle, double x, double y, double z, double vx, double vy, double vz) {
        if (left <= 0) return;
        left--;
        sink.add(particle, x, y, z, vx, vy, vz);
    }

    private void point(ParticleOptions type, Vec3 at) { emit(type, at, 0, 0, 0); }

    private void dust(int rgb, Vec3 at, float size) {
        if (left > 0) point(new DustParticleOptions(rgb, size), at);
    }

    private static Vec3 around(Vec3 center, double radius, double angle, double height) {
        return center.add(radius * Math.cos(angle), height, radius * Math.sin(angle));
    }

    private static Vec3 right(double yaw) {
        double a = Math.toRadians(yaw);
        return new Vec3(Math.cos(a), 0, Math.sin(a));
    }

    private int rainbow(int offset) {
        return RAINBOW[Math.floorMod(tick / 3 + offset, RAINBOW.length)];
    }

    void helmet(String look, Vec3 top, float yaw) {
        double a = tick * 0.24;
        switch (look) {
            case "crowned" -> {
                if ((tick & 1) != 0) return;
                for (int i = 0; i < 16; i++) {
                    double angle = Math.toRadians(yaw) + TAU * i / 16;
                    dust(0xffc520, around(top, 0.35, angle, 0.10), 0.51f);
                    if ((i & 1) == 0) {
                        dust(0xffe665, around(top, 0.36, angle, 0.21), 0.49f);
                        dust((i & 3) == 0 ? 0x3156fc : 0xeb2944, around(top, 0.36, angle, 0.29), 0.54f);
                    }
                }
            }
            case "rainy_day" -> {
                // A flat, dark underside, three billowing tops, and loose drops below.
                if (tick % 3 == 0) {
                    for (int i = -3; i <= 3; i++) {
                        Vec3 p = top.add(right(yaw).scale(i * 0.132)).add(0, 0.78, 0);
                        dust(0x626c7d, p, 1.3f);
                        dust(0x9eaabc, p.add(0, 0.13 + 0.1 * Math.cos(i * 2.55), 0), 1.25f);
                    }
                    point(CLOUD, around(top, 0.23, a, 0.87));
                }
                for (int i = 0; i < 2; i++) {
                    Vec3 drop = around(top, 0.31 + i * 0.1, a * 6 + i * 2.4, 0.68);
                    emit(FALLING_WATER, drop, 0, -0.06, 0);
                    if (i == 0) dust(0x65aefb, drop.add(0, -0.36 - 0.18 * Math.cos(3 * a), 0), 0.37f);
                }
            }
            case "smitten" -> {
                if (tick % 3 == 0) heart(top.add(0, 0.49 + 0.04 * Math.cos(a), 0), right(yaw), 0.39, 30, 0.6f);
            }
            case "spellbound" -> {
                for (int i = 0; i < 4; i++) {
                    double t = a + i * TAU / 4;
                    Vec3 offset = around(Vec3.ZERO, 0.52, t, 0.07 * Math.sin(t * 3 + a));
                    Vec3 halo = top.add(0, 0.27, 0);
                    if (i % 2 == 0) emit(ENCHANT, halo, offset.x, offset.y, offset.z);
                    dust(i % 2 == 0 ? 0xcc7dff : 0x7b8fff, halo.add(offset), 0.53f);
                }
            }
            case "blazing_sun" -> {
                Vec3 disk = top.add(0, 0.6 + 0.045 * Math.sin(a), 0);
                Vec3 axis = right(yaw);
                if (tick % 2 == 0) {
                    dust(0xffef8f, disk, 1.66f);
                    for (int i = 0; i < 12; i++) {
                        double t = i * TAU / 12 + a * 0.18;
                        Vec3 ray = axis.scale(Math.cos(t)).add(0, Math.sin(t), 0);
                        dust(0xffc320, disk.add(ray.scale(0.185)), 0.77f);
                        if (i % 2 == 0) {
                            dust(0xff9211, disk.add(ray.scale(0.31)), 0.55f);
                            point(SMALL_FLAME, disk.add(ray.scale(0.405)));
                        }
                    }
                }
            }
            case "antlers" -> {
                if (tick % 3 != 0) return;
                Vec3 axis = right(yaw), forward = axis.cross(UP);
                for (int side = -1; side <= 1; side += 2) {
                    for (int i = 0; i <= 7; i++) {
                        double u = i / 7.0;
                        Vec3 p = top.add(axis.scale(side * (0.19 + 0.52 * Math.sin(1.66 * u))))
                                .add(forward.scale(0.32 * u * u)).add(0, -0.04 + 0.53 * u, 0);
                        dust(i < 6 ? 0xa16639 : 0xd39a58, p, (float) (0.77 - 0.25 * u));
                        if (i == 2 || i == 4) {
                            for (int k = 1; k <= 3; k++) {
                                dust(k == 3 ? 0xf4c27d : 0xbb7d43, p.add(axis.scale(-side * 0.019 * k))
                                        .add(forward.scale(k * 0.028)).add(0, k * 0.09, 0), 0.51f);
                            }
                        }
                    }
                }
            }
        }
    }

    private void heart(Vec3 center, Vec3 axis, double radius, int count, float size) {
        for (int i = 0; i < count; i++) {
            double t = i * TAU / count;
            double u = radius * Math.pow(Math.sin(t), 3);
            double v = radius / 16 * (13 * Math.cos(t) - 5 * Math.cos(2 * t)
                    - 2 * Math.cos(3 * t) - Math.cos(4 * t));
            dust(i % 4 == 0 ? 0xff91b5 : 0xff3158, center.add(axis.scale(u)).add(0, v, 0), size);
        }
    }

    void snow(SnowriderMotion.Pose pose) {
        for (int i = 0; i < 8; i++) {
            if ((i + tick) % 2 != 0) continue;
            Vec3 tip = pose.rim(i);
            point(ICE_TIPS[(i + tick / 2) % 3], tip);
            if (tick % 4 == 0 && (i + tick / 2) % 8 == 0) emit(SNOWFLAKE, tip, 0, 0.02, 0);
        }
        if (Math.abs(pose.tilt()) > 10) {
            if (tick % 3 == 0) point(SNOWFLAKE, pose.center().add(0, -0.13, 0));
            point(ICE_TAIL, pose.rim(tick % 8).add(0, -0.22, 0));
        }
    }

    void chest(String look, Vec3 feet, float yaw) {
        double a = tick * 0.18;
        switch (look) {
            case "grand_searing", "grand_freezing" -> {
                boolean hot = look.equals("grand_searing");
                for (int i = 0; i < 3; i++) {
                    double turn = (tick % 32) / 32.0 + i / 3.0;
                    turn -= Math.floor(turn);
                    double height = 0.08 + (hot ? turn : 1 - turn) * 1.2;
                    Vec3 p = around(feet, 0.65 + 0.09 * Math.sin(turn * TAU), a * 1.7 + i * TAU / 3, height);
                    Vec3 inner = around(feet, 0.51, -a * 1.53 + i * TAU / 3, height + 0.14);
                    emit(hot ? FLAME : SNOWFLAKE, p, 0, hot ? 0.025 : -0.04, 0);
                    dust(hot ? 0xff6511 : 0x6bd6ff, inner, 0.56f);
                    if (!hot && (i + tick) % 3 == 0) {
                        emit(new BlockParticleOption(BLOCK, Blocks.PACKED_ICE.defaultBlockState()), inner, 0, -0.025, 0);
                    } else if (hot && (i + tick) % 4 == 0) point(SMALL_FLAME, inner);
                }
            }
            case "harmony" -> {
                for (int i = 0; i < 2; i++) {
                    double t = a * 0.75 + i * Math.PI;
                    Vec3 p = around(feet, 0.84, t, 0.86 + 0.35 * Math.sin(t * 2 + i * Math.PI));
                    dust(i == 0 ? 0x67f0e4 : 0xc487ff, p, 0.44f);
                    if (tick % 4 == 0) emit(NOTE, p, Math.floorMod(tick + 7 * i, 24) / 24.0, 0, 0);
                }
            }
            case "enchant" -> {
                for (int i = 0; i < 3; i++) {
                    double t = 3.71 * a + i * TAU / 3;
                    emit(ENCHANT, feet.add(0, 0.88, 0), 1.37 * Math.cos(t), 0.9 * Math.sin(3 * a + i), 1.37 * Math.sin(t));
                }
            }
            case "sunny_spiral" -> {
                if (tick % 3 != 0) return;
                for (int i = 0; i < 4; i++) {
                    double angle = a * 0.16 + i * TAU / 4;
                    Vec3 p = around(feet, 0.91 + 0.06 * Math.sin(a), angle, 0.88 + 0.24 * Math.sin(2 * angle + a * 0.28));
                    for (int j = 0; j < 8; j++) {
                        double t = j * TAU / 8;
                        double size = 1.0 / (Math.abs(Math.cos(t)) + Math.abs(Math.sin(t)));
                        dust(j % 2 == 0 ? 0xffde4d : 0xff901f, p.add(right(yaw).scale(0.21 * size * Math.cos(t)))
                                .add(0, 0.29 * size * Math.sin(t), 0), 0.64f);
                    }
                }
            }
            case "blooming" -> {
                Vec3 p = around(feet, 0.8, -a, 0.97 + 0.4 * Math.sin(3 * a));
                dust(0xff8dc5, p, 0.52f);
                if (tick % 4 == 0) point(CHERRY_LEAVES, p.add(0, 0.51, 0));
            }
            case "grand_leafing" -> {
                if (tick % 3 == 0) point(CHERRY_LEAVES, around(feet, 0.64, a * 3, 2.28));
                point(CRIT, around(feet, 0.58, a * 2, 0.13));
            }
            case "grand_gardening" -> {
                for (int i = 0; i < 4; i++) {
                    double t = a + TAU * i / 4;
                    Vec3 p = around(feet, 0.73, t, 0.74 + 0.56 * Math.sin(2 * t - a * 0.51));
                    dust(i % 2 == 0 ? 0x37da74 : 0xb5f039, p, 0.62f);
                    if ((tick + i) % 8 == 0) point(HAPPY_VILLAGER, p.add(0, 0.07, 0));
                }
            }
            case "peafowl", "turkey" -> {
                if (tick % 2 != 0) return;
                Vec3 axis = right(yaw);
                Vec3 back = feet.add(axis.cross(UP).scale(-0.51)).add(0, 0.24, 0);
                var colors = look.equals("peafowl") ? PEACOCK : TURKEY;
                double sweep = 0.018 * Math.sin(a);
                for (int i = -4; i <= 4 && left > 0; i++) {
                    double t = i * 0.314 + sweep;
                    double side = Math.sin(t), up = Math.cos(t);
                    double length = 1.4 - 0.03 * Math.abs(i);
                    for (int k = 0; k < colors.length; k++) {
                        double r = length * FEATHER_RADII[k];
                        emit(colors[k], back.x + axis.x * side * r, back.y + up * r, back.z + axis.z * side * r, 0, 0, 0);
                    }
                }
            }
            case "prancing_pumpkin" -> {
                if (tick % 2 == 0) point(SMALL_FLAME, around(feet, 0.85, tick * Math.PI / 30, 0.73));
            }
            case "super_pumpkin" -> {
                // Supplement the carved model with a ring of embers.
                for (int i = 0; i < 3; i++) {
                    Vec3 p = around(feet, 0.96, a + i * TAU / 3, 0.28 + 0.23 * Math.sin(3 * a));
                    dust(0xf58216, p, 0.78f);
                    if ((tick + i) % 5 == 0) point(SMALL_FLAME, p);
                }
            }
            case "primal_fear" -> {
                for (int i = 0; i < 2; i++) {
                    Vec3 p = around(feet, 0.77, -a + Math.PI * i, 0.79 + 0.54 * Math.sin(3 * a + i * Math.PI));
                    point(WITCH, p);
                    if ((tick + i) % 3 == 0) point(SpellParticleOption.create(INSTANT_EFFECT, 0xffe6caff, 1.0f), p);
                }
            }
            case "ornamental" -> {
                for (int i = 0; i < ORNAMENTS.length; i++) {
                    double t = i * TAU / ORNAMENTS.length + a * 0.43;
                    Vec3 p = around(feet, 0.82, t, 0.86 + 0.32 * Math.sin(2 * t - a));
                    dust(ORNAMENTS[i], p, 1.22f);
                    if ((tick + i) % 3 == 0) dust(0xffefa3, p.add(0, 0.13, 0), 0.43f);
                    if ((tick + 7 * i) % 44 == 0) point(HEART, p.add(0, 0.18, 0));
                }
            }
        }
    }

    void boots(String look, Vec3 feet, Vec3 motion, float yaw) {
        double speed = motion.horizontalDistanceSqr();
        if (speed < .006 * .006 || speed > 16) return;
        if ("rainbow_carpet".equals(look)) {
            // A stripe is perpendicular to the wearer's facing, including when strafing or backing up.
            RainbowCarpet.emit(this, feet, right(yaw), tick);
            return;
        }
        Vec3 side = new Vec3(motion.z, 0, -motion.x).normalize();
        Vec3 p = feet.subtract(motion.scale(0.55)).add(0, 0.11, 0);
        double wave = Math.sin(tick * 0.58);
        switch (look) {
            case "rainbow" -> {
                dust(rainbow(0), p, 0.91f);
                point(ColorParticleOption.create(ENTITY_EFFECT, 0xff000000 | rainbow(1)), p.add(side.scale(0.17 * wave)));
            }
            case "ice_skates" -> {
                for (int i = -1; i <= 1; i += 2) {
                    Vec3 skate = p.add(side.scale(i * (0.17 + 0.04 * wave)));
                    point(new BlockParticleOption(BLOCK, Blocks.PACKED_ICE.defaultBlockState()), skate);
                    emit(FIREWORK, skate, 0, 0.024, 0);
                }
            }
            case "hot" -> {
                point(DRIPPING_LAVA, p.add(side.scale(0.21 * wave)).add(0, 0.11, 0));
                if (tick % 3 == 0) point(LAVA, p);
            }
            case "redstone" -> {
                point(DustParticleOptions.REDSTONE, p);
                dust(0xda1114, p.add(side.scale(wave * 0.2)), 0.63f);
            }
            case "clouds" -> emit(CLOUD, p.add(side.scale(0.15 * wave)), 0, 0.012, 0);
            case "sparkling" -> {
                emit(FIREWORK, p, 0, 0.043, 0);
                point(FIREWORK, p.add(side.scale(0.23 * wave)));
            }
            case "tidal" -> {
                Vec3 crest = p.add(side.scale(0.39 * wave)).add(0, 0.14 * (1 + Math.cos(0.58 * tick)), 0);
                point(SPLASH, crest);
                point(FALLING_WATER, crest.add(0, 0.09, 0));
                dust(0x59ccff, crest, 0.78f);
                dust(0xb7f5ff, crest.add(0, 0.07, 0), 0.49f);
            }
            case "golden_carpet", "flowery_carpet" -> {
                boolean gold = look.equals("golden_carpet"), flowers = !gold;
                ParticleOptions edge = gold ? SMALL_FLAME : HAPPY_VILLAGER;
                point(edge, p.add(side.scale(0.39)));
                point(edge, p.add(side.scale(-0.39)));
                for (int i = -1; i <= 1; i++) {
                    dust(gold ? i == 0 ? 0xffd944 : 0xf79e1d : rainbow(flowers ? i * 2 : 0),
                            p.add(side.scale(i * 0.18)), 0.76f);
                }
                if (flowers && tick % 4 == 0) point(CHERRY_LEAVES, p.add(0, 0.25, 0));
            }
            case "flowing_fall" -> {
                if (tick % 2 == 0) point(CHERRY_LEAVES, p.add(side.scale(0.27 * wave)).add(0, 0.29, 0));
            }
            case "couture" -> {
                if (tick % 23 < 10) {
                    Vec3 swirl = around(p, 0.38, tick * 0.76, 0.18 + wave * 0.14);
                    point(FLAME, swirl);
                    point(CRIT, swirl.add(0, 0.10, 0));
                }
            }
            case "snake", "endersnake" -> {
                boolean end = look.equals("endersnake");
                Vec3 snake = p.add(side.scale(0.43 * wave)).add(0, 0.045 * (1 + wave), 0);
                point(end ? WITCH : HAPPY_VILLAGER, snake);
                dust(end ? 0x9534c5 : 0x61d942, snake, 0.46f);
            }
            case "darkness_within" -> {
                point(SMOKE, around(p, 0.34, tick * 2.72, 0.18));
                point(SMOKE, around(p, 0.27, tick * 2.72 + Math.PI, 0.03));
                if (tick % 4 == 0) point(LARGE_SMOKE, p);
            }
            case "zap" -> {
                dust(0xffde00, p.add(side.scale((tick & 1) == 0 ? -0.19 : 0.19)), 0.74f);
                dust(0xfffb72, p.add(motion.scale(0.5)), 0.54f);
            }
        }
    }

    void arrow(String look, Vec3 from, Vec3 to) {
        if (left == 0) return;
        Vec3 direction = to.subtract(from);
        if (direction.lengthSqr() < 0.001 || direction.lengthSqr() > 100) return;
        Vec3 unit = direction.normalize();
        Vec3 u = unit.cross(Math.abs(unit.y) > 0.95 ? new Vec3(1, 0, 0) : UP).normalize();
        Vec3 v = unit.cross(u);
        boolean spiral = look.endsWith("_spiral");
        int n = Math.clamp((int) Math.ceil(direction.length() * (spiral ? 5 : 3)), spiral ? 3 : 1, 12);
        for (int i = 0; i < n && left > 0; i++) {
            double t = i / (double) n, a = (tick + t) * 1.32;
            Vec3 p = from.lerp(to, t);
            switch (look) {
                case "fire_spiral", "white_spiral" -> {
                    Vec3 helix = p.add(u.scale(0.29 * Math.cos(a))).add(v.scale(0.29 * Math.sin(a)));
                    point(look.equals("fire_spiral") ? FLAME : FIREWORK, helix);
                }
                case "magical" -> point(WITCH, p.add(u.scale(0.06 * Math.sin(3 * a))));
                case "ice" -> point(WHITE_SMOKE, p);
                case "lava" -> point(DRIPPING_LAVA, p);
                case "smokey" -> {
                    point(SMOKE, p);
                    if ((tick + i) % 3 == 0) point(LARGE_SMOKE, p);
                }
                case "gem" -> point(HAPPY_VILLAGER, p);
                case "golden" -> {
                    dust(0xffc423, p, 0.78f);
                    point(ColorParticleOption.create(ENTITY_EFFECT, 0xfff8c444), p);
                }
                case "wake" -> {
                    Vec3 drop = p.add(u.scale(0.26 * Math.sin(a))).add(v.scale(0.14 * Math.cos(1.3 * a)));
                    point(SPLASH, drop);
                    point(FALLING_WATER, drop);
                    dust(0x66c5ff, drop, 0.69f);
                    if ((tick + i) % 2 == 0) point(BUBBLE_POP, drop.add(0, 0.06, 0));
                }
                case "slimy" -> point(ITEM_SLIME, p);
                case "bite" -> {
                    Vec3 offset = v.scale(0.165);
                    point(HAPPY_VILLAGER, p.add(offset));
                    point(DRIPPING_LAVA, p.subtract(offset));
                }
                case "end" -> {
                    point(WITCH, p.add(u.scale(0.07)));
                    point(SMOKE, p.add(u.scale(-0.07)));
                }
                case "lavatears" -> {
                    emit(FALLING_LAVA, p, 0, -0.065, 0);
                    dust(0xfe6b14, p, 0.47f);
                    if ((tick + i) % 3 == 0) point(SMALL_FLAME, p);
                }
            }
        }
    }

    void kill(String look, Vec3 center) {
        if (left == 0 || "off".equals(look)) return;
        if ("lightning".equals(look)) {
            lightning(center, 0);
            return;
        }
        if ("heartsplosion".equals(look)) {
            heart(center.add(0, 0.43, 0), new Vec3(1, 0, 0), 0.8, Math.min(32, left / 2), 0.9f);
        }
        int n = switch (look) {
            case "music", "bark_tunes", "meow_music" -> 6;
            case "hearts" -> 7;
            case "heartsplosion", "explosifall" -> 14;
            case "spirit", "soultwist" -> 8;
            case "pestilence" -> 15;
            default -> 28;
        };
        for (int i = 0; i < n && left > 0; i++) {
            double a = i * 2.39996;
            Vec3 p = around(center, 0.17 + 0.11 * (i % 5), a, 0.105 * (i % 6) - 0.22);
            double dx = 0.15 * Math.cos(a), dz = 0.15 * Math.sin(a);
            double dy = 0.08 + i % 5 * 0.038;
            switch (look) {
                case "hearts" -> point(HEART, p);
                case "heartsplosion" -> point(HEART, around(center, 0.48 + 0.16 * (i % 4), a, i % 3 * 0.32));
                case "snow" -> {
                    emit(ITEM_SNOWBALL, p, dx, dy, dz);
                    if (i % 3 == 0) emit(SNOWFLAKE, p, dx, dy * 0.5, dz);
                }
                case "music", "meow_music", "bark_tunes" -> {
                    int pitch = switch (look) {
                        case "meow_music" -> 18 + i % 5;
                        case "bark_tunes" -> 2 + i % 4;
                        default -> i * 4;
                    };
                    emit(NOTE, p, pitch / 24.0, 0, 0);
                }
                case "blood" -> emit(new BlockParticleOption(BLOCK, Blocks.REDSTONE_BLOCK.defaultBlockState()), p, dx, dy, dz);
                case "spirit" -> emit(ENCHANT, center, dx * 3.8, dy * 3, dz * 3.8);
                case "soultwist" -> point(i % 2 == 0 ? WITCH : SMOKE, p);
                case "explosifall" -> emit(CHERRY_LEAVES, p, dx, dy, dz);
                case "pestilence" -> {
                    point(MYCELIUM, p);
                    if (i % 2 == 0) dust(i % 4 == 0 ? 0x221536 : 0x9262aa, p, 0.75f);
                }
                case "jerry" -> emit(new ItemParticleOption(ITEM, Items.VILLAGER_SPAWN_EGG), p, dx, dy, dz);
            }
        }
    }

    private void lightning(Vec3 center, int phase) {
        Vec3 previous = center.add(0, -0.55, 0);
        int detail = Math.clamp((left - 5) / 10, 1, 4);
        for (int i = 1; i <= 9 && left > 0; i++) {
            Vec3 p = center.add(0.25 * Math.sin(i * 2.31 + phase), 0.42 * i - 0.55, 0.16 * Math.cos(i * 3.2));
            for (int j = 0; j < detail; j++) {
                dust(j % 2 == 0 ? 0xc4f5ff : 0x97abff, previous.lerp(p, j / (double) detail), 0.87f);
            }
            if (detail >= 3 && (i == 3 || i == 6)) {
                int side = i == 3 ? 1 : -1;
                for (int j = 1; j <= 5; j++) dust(0xafcaff, p.add(0.11 * side * j, -0.13 * j, 0), 0.58f);
            }
            if (detail > 1 || i % 3 == 0) point(ELECTRIC_SPARK, p);
            previous = p;
        }
    }

    void afterKill(String look, Vec3 center, Vec3 target, int age) {
        if (left <= 0 || age <= 0 || age >= 18) return;
        double t = age / 17.0;
        switch (look) {
            case "soultwist" -> {
                if (center.distanceToSqr(target) > 32 * 32) return;
                for (int i = 0; i < 3; i++) {
                    double f = 1 - Math.pow(1 - (age - i / 3.0) / 17, 2);
                    Vec3 core = center.lerp(target, f).add(0, 0.85 * Math.sin(Math.PI * f), 0);
                    Vec3 coil = around(core, 0.34 * (1 - f), f * 2.5 * TAU, 0.13 * Math.sin(f * 2.5 * TAU));
                    point(WITCH, coil);
                    if (i == 0) point(SMOKE, core);
                }
            }
            case "spirit" -> {
                Vec3 tip = center.add(0, 1.85 * t, 0);
                for (int i = 0; i < 3; i++) {
                    Vec3 offset = around(Vec3.ZERO, 0.32, t * TAU * 1.7 + i * TAU / 3, -0.15);
                    emit(ENCHANT, tip, offset.x, offset.y, offset.z);
                }
                if (age >= 7) {
                    point(ColorParticleOption.create(ENTITY_EFFECT, 0xff58f4ed), tip);
                    dust(0x83ffef, tip, 0.7f);
                }
            }
            case "heartsplosion" -> {
                if (age == 5 || age == 10) {
                    Vec3 axis = target.subtract(center).cross(UP).normalize();
                    if (axis.lengthSqr() < 0.5) axis = new Vec3(1, 0, 0);
                    heart(center.add(0, 0.5 + t * 0.45, 0), axis, 0.92 + 0.39 * t, 36, 0.76f);
                }
            }
            case "lightning" -> {
                if (age == 4) lightning(center, 2);
            }
        }
    }

    void axe(String look, Vec3 from, Vec3 to) {
        double distance = from.distanceToSqr(to);
        if (distance <= 0.001 || distance > 100) return;
        int n = Math.clamp((int) Math.ceil(Math.sqrt(distance) * 4), 1, 12);
        for (int i = 0; i < n && left > 0; i++) {
            axePoint(look, from.lerp(to, i / (double) n), i);
        }
    }

    void tool(String look, Vec3 center) {
        for (int i = 0; i < 12 && left > 0; i++) {
            double a = i * TAU / 12 + tick;
            Vec3 p = around(center, 0.21 + 0.075 * (i % 4), a, 0.077 * (i % 3));
            if ("fiery_burst".equals(look)) {
                emit(i % 3 == 0 ? FLAME : SMALL_FLAME, p, 0.035 * Math.cos(a), 0.035 + (i % 4) * 0.02, 0.035 * Math.sin(a));
            } else axePoint(look, p, i);
        }
    }

    private void axePoint(String look, Vec3 p, int i) {
        switch (look) {
            case "fading_blue", "fading_white", "fading_green", "fading_rainbow" -> {
                int color = switch (look) {
                    case "fading_blue" -> 0x228eff;
                    case "fading_green" -> 0x40d258;
                    case "fading_white" -> 0xf6fcff;
                    default -> rainbow(i / 3);
                };
                point(new DustColorTransitionOptions(color, 0xdbe4ed, 0.94f), p);
                if (i % 2 == 0) point(ColorParticleOption.create(ENTITY_EFFECT, 0xed000000 | color), p);
                if ("fading_white".equals(look) && i % 3 == 0) point(WHITE_SMOKE, p);
            }
            case "barkshatter" -> {
                emit(new BlockParticleOption(BLOCK, (i % 2 == 0 ? Blocks.OAK_LOG : Blocks.SPRUCE_LOG).defaultBlockState()),
                        p, Math.sin(i + tick) * 0.072, 0.085, Math.cos(i + tick) * 0.072);
                if ((tick + i) % 2 == 0) dust(0xc68c4b, p, 0.62f);
            }
            case "soul_slice" -> {
                point(SOUL_FIRE_FLAME, p);
                if (i % 3 == 0) point(SCULK_SOUL, p.add(0, 0.16, 0));
            }
        }
    }
}
