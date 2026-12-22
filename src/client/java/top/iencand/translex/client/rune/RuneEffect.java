package top.iencand.translex.client.rune;

import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static net.minecraft.core.particles.ParticleTypes.*;
import static top.iencand.translex.client.rune.RuneEffect.Trigger.*;

/**
 * Hypixel's runes keys, grouped by where the cosmetic can appear. These are candidate
 * particles, never a global blacklist. A matching source and position are also required.
 */
enum RuneEffect implements RuneRule {
    HOT(FEET, ParticleTypes.LAVA, DRIPPING_LAVA, FALLING_LAVA),
    REDSTONE(FEET, DUST),
    CLOUDS(FEET, CLOUD, WHITE_SMOKE),
    SPARKLING(FEET, FIREWORK, END_ROD),
    RAINBOW(FEET, DUST, DUST_COLOR_TRANSITION, ENTITY_EFFECT),
    SNAKE(FEET, HAPPY_VILLAGER),
    ENDERSNAKE(FEET, WITCH),
    DARKNESS_WITHIN(FEET, SQUID_INK, LARGE_SMOKE, SMOKE),
    COUTURE(FEET, FLAME, SMALL_FLAME),
    TIDAL(FEET, SPLASH, BUBBLE, BUBBLE_POP, DRIPPING_WATER, FALLING_WATER),
    ZAP(FEET, DUST),
    ICE_SKATES(FEET, SNOWFLAKE, ITEM_SNOWBALL, FIREWORK, END_ROD),
    FLOWER_CARPET(FEET, DUST, DUST_COLOR_TRANSITION, HAPPY_VILLAGER, CHERRY_LEAVES),
    GOLDEN_CARPET(FEET, DUST, DUST_COLOR_TRANSITION, FLAME, SMALL_FLAME, ENTITY_EFFECT),
    RAINBOW_CARPET(FEET, DUST_COLOR_TRANSITION, END_ROD),
    FLOWING_FALL(FEET, DUST, CHERRY_LEAVES, TINTED_LEAVES, FALLING_SPORE_BLOSSOM),

    ENCHANT(CHEST, ParticleTypes.ENCHANT),
    SNOWRIDER(CHEST, SNOWFLAKE, DUST, DUST_COLOR_TRANSITION),
    HARMONY(CHEST, NOTE, DUST),
    GRAND_SEARING(CHEST, FLAME, SMALL_FLAME, SOUL_FIRE_FLAME, ParticleTypes.LAVA,
            DRIPPING_LAVA, FALLING_LAVA, DUST, SMOKE, LARGE_SMOKE),
    GRAND_FREEZING(CHEST, SNOWFLAKE, ITEM_SNOWBALL, CLOUD, WHITE_SMOKE, SMOKE, DUST, FIREWORK),
    GRAND_GARDENING(CHEST, HAPPY_VILLAGER, COMPOSTER, DUST, DUST_COLOR_TRANSITION, FALLING_SPORE_BLOSSOM),
    GRAND_LEAFING(CHEST, CHERRY_LEAVES, TINTED_LEAVES, DUST, FALLING_SPORE_BLOSSOM),
    SUNNY_SPIRAL(CHEST, FLAME, SMALL_FLAME, DUST, FIREWORK),
    BLOOMING(CHEST, HAPPY_VILLAGER, CHERRY_LEAVES, DUST, FALLING_SPORE_BLOSSOM),
    ORNAMENTAL(CHEST, DUST, DUST_COLOR_TRANSITION, HEART, ENTITY_EFFECT, FIREWORK),
    PEAFOWL(CHEST, DUST, DUST_COLOR_TRANSITION),
    TURKEY(CHEST, DUST, DUST_COLOR_TRANSITION),
    PRANCING_PUMPKIN(CHEST, DUST, FLAME),
    SUPER_PUMPKIN(CHEST, DUST, FLAME),
    PRIMAL_FEAR(CHEST, INSTANT_EFFECT, WITCH, FIREWORK),

    RAINY_DAY(HEAD, CLOUD, DRIPPING_WATER, FALLING_WATER, RAIN, SPLASH, ELECTRIC_SPARK, DUST),
    SMITTEN(HEAD, HEART, DUST),
    SPELLBOUND(HEAD, ParticleTypes.ENCHANT, WITCH, DUST, FIREWORK),
    BLAZING_SUN(HEAD, FLAME, SMALL_FLAME, DUST, DUST_COLOR_TRANSITION),
    ANTLERS(HEAD, DUST, DUST_COLOR_TRANSITION, SNOWFLAKE),
    CROWNED(HEAD, DUST, DUST_COLOR_TRANSITION, ENTITY_EFFECT),

    FIRE_SPIRAL(ARROW, FLAME, SMALL_FLAME),
    WHITE_SPIRAL(ARROW, FIREWORK),
    ICE(ARROW, SNOWFLAKE, CLOUD, WHITE_SMOKE),
    LAVA(ARROW, ParticleTypes.LAVA, DRIPPING_LAVA, FALLING_LAVA, FLAME),
    LAVATEARS(ARROW, DRIPPING_LAVA, FALLING_LAVA, ParticleTypes.LAVA, FLAME, DUST),
    SMOKEY(ARROW, SMOKE, LARGE_SMOKE),
    SLIMY(ARROW, ITEM_SLIME, HAPPY_VILLAGER),
    MAGIC(ARROW, WITCH),
    GOLDEN(ARROW, DUST, ENTITY_EFFECT),
    GEM(ARROW, HAPPY_VILLAGER),
    BITE(ARROW, HAPPY_VILLAGER, DRIPPING_LAVA, ParticleTypes.LAVA),
    DRAGON(ARROW, SMOKE, LARGE_SMOKE, WITCH),
    WAKE(ARROW, SPLASH, BUBBLE, BUBBLE_POP, DRIPPING_WATER, FALLING_WATER),

    BLOOD_2(KILL, DUST),
    HEARTS(KILL, HEART),
    HEARTSPLOSION(KILL, HEART, DUST, DUST_COLOR_TRANSITION, FIREWORK),
    SNOW(KILL, ITEM_SNOWBALL, SNOWFLAKE, CLOUD),
    JERRY(KILL),
    MUSIC(KILL, NOTE),
    MEOW_MUSIC(KILL, NOTE),
    BARK_TUNES(KILL, NOTE),
    LIGHTNING(KILL, ELECTRIC_SPARK, FLASH),
    SPIRIT(KILL, ParticleTypes.ENCHANT, ENTITY_EFFECT),
    SOULTWIST(KILL, WITCH, SMOKE, LARGE_SMOKE),
    ZOMBIE_SLAYER(KILL, MYCELIUM, ASH, UNDERWATER),
    EXPLOSIFALL(KILL, DUST, CHERRY_LEAVES, TINTED_LEAVES),

    AXE_FADING_WHITE(CHOP, CLOUD, WHITE_SMOKE, DUST, DUST_COLOR_TRANSITION, ENTITY_EFFECT),
    AXE_FADING_BLUE(CHOP, DUST, DUST_COLOR_TRANSITION, ENTITY_EFFECT),
    AXE_FADING_GREEN(CHOP, DUST, DUST_COLOR_TRANSITION, ENTITY_EFFECT),
    AXE_RAINBOW(CHOP, DUST, DUST_COLOR_TRANSITION, ENTITY_EFFECT),
    AXE_SHATTER(CHOP, FALLING_DUST),
    AXE_SOUL_SLICE(CHOP, SOUL, SOUL_FIRE_FLAME, SCULK_SOUL, OMINOUS_SPAWNING),
    FIERY_BURST(HARVEST, FLAME, SMALL_FLAME, ParticleTypes.LAVA);

    enum Trigger { FEET, CHEST, HEAD, ARROW, KILL, CHOP, HARVEST }

    private static final Map<String, RuneEffect> IDS = new HashMap<>();
    static {
        for (RuneEffect rune : values()) IDS.put(rune.name(), rune);
    }

    private final Trigger trigger;
    private final Set<ParticleType<?>> particles;

    RuneEffect(Trigger trigger, ParticleType<?>... particles) {
        this.trigger = trigger;
        this.particles = Set.of(particles);
    }

    static RuneEffect named(String id) {
        return id == null ? null : IDS.get(OtherRuneFilter.canonical(id));
    }

    @Override public String id() { return name(); }
    @Override public Trigger trigger() { return trigger; }
    @Override public boolean emits(ParticleType<?> type) { return particles.contains(type); }

    @Override public boolean matches(ParticleOptions particle) {
        if (particle instanceof BlockParticleOption block && (block.getType() == BLOCK || block.getType() == FALLING_DUST)) {
            return matchesMaterial(block.getState().getBlock().asItem());
        }
        if (particle instanceof ItemParticleOption item) return matchesMaterial(item.getItem().item().value());
        if (!particles.contains(particle.getType())) return false;
        if (particle instanceof DustParticleOptions dust) {
            // Red warnings, for example, should survive even at a Snowrider wearer's feet.
            return switch (this) {
                case SNOWRIDER, GRAND_FREEZING -> {
                    var c = dust.getColor();
                    yield c.z >= 0.45f && c.z >= c.x && c.y >= c.x * 0.8f;
                }
                case BLOOD_2, REDSTONE, SMITTEN -> {
                    var c = dust.getColor();
                    yield c.x >= 0.4f && c.x > c.y && c.x >= c.z;
                }
                case CROWNED -> {
                    var c = dust.getColor();
                    yield (c.x > 0.5f && c.z < c.x * 0.75f) || (c.z > 0.5f && c.x < c.z * 0.65f);
                }
                default -> true;
            };
        }
        return true;
    }

    boolean hasMaterial() {
        return switch (this) {
            case BLOOD_2, JERRY, GRAND_LEAFING, AXE_SHATTER, BLOOMING, ICE, ICE_SKATES, GRAND_FREEZING,
                 SNOW, SLIMY, GOLDEN, GOLDEN_CARPET, GEM, PEAFOWL, TURKEY, SUPER_PUMPKIN, PRANCING_PUMPKIN -> true;
            default -> false;
        };
    }

    boolean usesBlockCarrier() {
        return switch (this) {
            case BLOOMING, GRAND_LEAFING, PRANCING_PUMPKIN, SUPER_PUMPKIN, AXE_SHATTER, ICE_SKATES, GRAND_FREEZING -> true;
            default -> false;
        };
    }

    static boolean isSkullItem(Item item) {
        return item == Items.PLAYER_HEAD || item == Items.SKELETON_SKULL || item == Items.WITHER_SKELETON_SKULL;
    }

    boolean matchesMaterial(Item item) {
        return switch (this) {
            case BLOOD_2 -> item == Items.REDSTONE_BLOCK || item == Items.REDSTONE;
            case JERRY -> item == Items.VILLAGER_SPAWN_EGG;
            case GRAND_LEAFING -> item == Items.ROSE_BUSH || item == Items.PEONY;
            case AXE_SHATTER -> item.builtInRegistryHolder().is(ItemTags.LOGS);
            case BLOOMING -> item == Items.ALLIUM || item == Items.POPPY || item == Items.DANDELION
                    || item == Items.OXEYE_DAISY || item == Items.CORNFLOWER || item == Items.AZURE_BLUET
                    || item == Items.LILY_OF_THE_VALLEY || item == Items.BLUE_ORCHID || item == Items.PINK_TULIP
                    || item == Items.WHITE_TULIP || item == Items.RED_TULIP || item == Items.ORANGE_TULIP;
            case ICE, ICE_SKATES, GRAND_FREEZING -> item == Items.ICE || item == Items.PACKED_ICE
                    || item == Items.BLUE_ICE || item == Items.SNOWBALL || item == Items.SNOW_BLOCK;
            case SNOW -> item == Items.SNOWBALL || item == Items.SNOW_BLOCK;
            case SLIMY -> item == Items.SLIME_BALL || item == Items.SLIME_BLOCK;
            case GOLDEN, GOLDEN_CARPET -> item == Items.GOLD_INGOT || item == Items.GOLD_NUGGET
                    || item == Items.GOLD_BLOCK || item == Items.GOLDEN_APPLE || item == Items.GOLDEN_CARROT;
            case GEM -> item == Items.DIAMOND || item == Items.EMERALD || item == Items.EMERALD_BLOCK
                    || item == Items.DIAMOND_BLOCK;
            case PEAFOWL, TURKEY -> item == Items.FEATHER;
            case SUPER_PUMPKIN, PRANCING_PUMPKIN -> item == Items.PUMPKIN || item == Items.CARVED_PUMPKIN;
            default -> false;
        };
    }

    @Override public boolean matchesSound(String path) {
        return switch (this) {
            case MUSIC -> path.startsWith("block.note_block.");
            case BARK_TUNES -> path.equals("entity.wolf.ambient") || path.equals("entity.wolf.growl");
            case MEOW_MUSIC -> path.equals("entity.cat.ambient") || path.equals("entity.cat.purreow");
            case LIGHTNING -> path.equals("entity.lightning_bolt.thunder") || path.equals("entity.lightning_bolt.impact");
            default -> false;
        };
    }
}
