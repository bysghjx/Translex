package top.iencand.translex.client.rune;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.IdentityHashMap;

/**
 * 通用装饰载体识别、位移追踪、短归属记忆与同刻渲染缓存。
 * 统一覆盖 ItemDisplay / BlockDisplay / FallingBlockEntity / 隐身 ArmorStand / 受控 ItemEntity，
 * 避免静态摆设、普通掉落物和多人重叠场景被误藏。
 */
final class DecorationTracker {
    private static final int MAX_ARMOR_AGE = 32;
    private static final int MAX_EVENT_AGE = 20;
    private static final int OWNER_MEMORY_TICKS = 10;

    private final IdentityHashMap<Entity, Motion> motion = new IdentityHashMap<>();
    private final IdentityHashMap<Entity, Owner> owners = new IdentityHashMap<>();
    private final IdentityHashMap<Entity, FrameCache> frames = new IdentityHashMap<>();

    private static final class Motion {
        Vec3 point;
        int moved = -100, last;
    }

    record Owner(Player player, RuneRule rule, String key, int generation, Vec3 anchor, int expires, boolean eventOwned) {}

    private static final class FrameCache {
        int tick, stamp, entityTick, entityFlags;
        double x, y, z;
        boolean hidden;
    }

    void tick(int tick) {
        if (!motion.isEmpty() && (tick & 7) == 0)
            motion.entrySet().removeIf(e -> e.getKey().isRemoved() || tick - e.getValue().last > 6);
        if (!owners.isEmpty() && (tick & 7) == 0)
            owners.entrySet().removeIf(e -> e.getKey().isRemoved() || tick > e.getValue().expires);
        if (!frames.isEmpty() && (tick & 3) == 0)
            frames.entrySet().removeIf(e -> e.getKey().isRemoved() || tick - e.getValue().tick > 2);
    }

    void clear() {
        motion.clear();
        owners.clear();
        frames.clear();
    }

    /** 检查同刻渲染缓存，仅在游戏刻、状态代次、实体刻、实体状态位及渲染位置均未变化时复用结果。 */
    Boolean cachedFrame(Entity entity, int tick, int stamp, int entityFlags, double x, double y, double z) {
        FrameCache cache = frames.get(entity);
        if (cache != null && cache.tick == tick && cache.stamp == stamp && cache.entityTick == entity.tickCount
                && cache.entityFlags == entityFlags && cache.x == x && cache.y == y && cache.z == z) {
            return cache.hidden;
        }
        return null;
    }

    void cacheFrame(Entity entity, int tick, int stamp, int entityFlags, double x, double y, double z, boolean hidden) {
        FrameCache cache = frames.get(entity);
        if (cache == null) {
            if (frames.size() >= 256) frames.clear();
            cache = new FrameCache();
            frames.put(entity, cache);
        }
        cache.tick = tick;
        cache.stamp = stamp;
        cache.entityTick = entity.tickCount;
        cache.entityFlags = entityFlags;
        cache.x = x;
        cache.y = y;
        cache.z = z;
        cache.hidden = hidden;
    }

    Owner rememberedOwner(Entity entity, Vec3 at, int tick) {
        Owner owner = owners.get(entity);
        if (owner == null) return null;
        if (tick > owner.expires || entity.onGround() || entity.hasCustomName()
                || !entity.isPassenger() && entity.tickCount > (owner.eventOwned ? MAX_EVENT_AGE : MAX_ARMOR_AGE)
                || owner.anchor.distanceToSqr(at) > 16) {
            owners.remove(entity);
            return null;
        }
        return owner;
    }

    void rememberOwner(Entity entity, Player player, RuneRule rule, String key, int generation, Vec3 at,
                       int tick, boolean eventOwned) {
        if (owners.size() >= 192 && !owners.containsKey(entity)) return;
        owners.put(entity, new Owner(player, rule, key, generation, at, tick + OWNER_MEMORY_TICKS, eventOwned));
    }

    void forgetOwner(Entity entity) {
        owners.remove(entity);
    }

    /** 提取受支持载体的原版材质物品。带自定义名、多数量或自定义组件的物品一律忽略。 */
    static Item item(Entity carrier, boolean allowBlocks) {
        if (carrier instanceof Display.BlockDisplay block) {
            if (!allowBlocks) return null;
            var state = block.blockRenderState();
            return state == null ? null : state.blockState().getBlock().asItem();
        }
        if (carrier instanceof FallingBlockEntity block) {
            return allowBlocks ? block.getBlockState().getBlock().asItem() : null;
        }
        ItemStack stack;
        if (carrier instanceof Display.ItemDisplay display) stack = display.getSlot(0).get();
        else if (carrier instanceof ArmorStand stand && stand.isInvisible()) {
            stack = stand.getItemBySlot(EquipmentSlot.HEAD);
            if (stack.isEmpty()) stack = stand.getMainHandItem();
            if (stack.isEmpty()) stack = stand.getOffhandItem();
        } else if (carrier instanceof ItemEntity drop) stack = drop.getItem();
        else return null;
        if (stack.isEmpty() || stack.getCount() != 1 || !stack.getComponentsPatch().isEmpty()
                || stack.has(DataComponents.CUSTOM_NAME)) return null;
        return stack.getItem();
    }

    /** 专用于 Soul Slice 飞斧轨迹旁的头颅展示实体，允许 PLAYER_HEAD 携带皮肤纹理但不允许自定义名。 */
    static boolean skullCarrier(Entity carrier) {
        if (carrier.hasCustomName() || carrier.tickCount > MAX_ARMOR_AGE) return false;
        ItemStack stack;
        if (carrier instanceof Display.ItemDisplay display) stack = display.getSlot(0).get();
        else if (carrier instanceof ArmorStand stand && stand.isInvisible()
                && (stand.isMarker() || stand.isSmall() && stand.isNoGravity() || stand.isPassenger())) {
            stack = stand.getItemBySlot(EquipmentSlot.HEAD);
            if (stack.isEmpty()) stack = stand.getMainHandItem();
            if (stack.isEmpty()) stack = stand.getOffhandItem();
        } else return false;
        return !stack.isEmpty() && stack.getCount() == 1 && !stack.has(DataComponents.CUSTOM_NAME)
                && RuneEffect.isSkullItem(stack.getItem());
    }

    /** 计算载体实际显示坐标，包含 Display 变换矩阵平移与固定朝向旋转。 */
    static Vec3 point(Entity carrier) {
        Vec3 base = carrier.position();
        if (!(carrier instanceof Display display) || display.renderState() == null) return base;
        var shift = display.renderState().transformation().get(1).translation();
        if (shift.x() == 0 && shift.y() == 0 && shift.z() == 0) return base;
        Vec3 translation = new Vec3(shift);
        if (display.renderState().billboardConstraints() == Display.BillboardConstraints.FIXED)
            translation = translation.xRot((float)-Math.toRadians(display.getXRot()))
                    .yRot((float)-Math.toRadians(display.getYRot()));
        return base.add(translation);
    }

    /**
     * 检查载体是否满足非普通掉落物约束。
     * 护甲持续型对 ItemEntity/FallingBlockEntity 严格要求无重力；
     * 瞬时事件型（箭迹/击杀/砍伐）允许短命（<=20刻）、未落地、不可拾取且无主的下落实体。
     */
    static boolean validCarrier(Entity carrier, boolean attached, boolean allowGravityEvent) {
        if (carrier.hasCustomName()) return false;
        if (!attached && carrier.tickCount > (allowGravityEvent ? MAX_EVENT_AGE : MAX_ARMOR_AGE)) return false;
        if (carrier instanceof ItemEntity item) {
            if (item.onGround()) return false;
            if (!attached) {
                if (!item.hasPickUpDelay() || item.getOwner() != null) return false;
                if (!allowGravityEvent && !item.isNoGravity()) return false;
            }
        } else if (carrier instanceof FallingBlockEntity) {
            if (carrier.onGround()) return false;
            if (!attached && !allowGravityEvent && !carrier.isNoGravity()) return false;
        } else if (carrier instanceof ArmorStand stand) {
            if (!stand.isInvisible()) return false;
            if (!attached && !stand.isMarker() && !(stand.isSmall() && stand.isNoGravity())) return false;
        }
        return true;
    }

    /** 确认实体处于挂载或近期真实移动状态（包含仅靠 Display 变换矩阵驱动的位移）。 */
    Vec3 movingPoint(Entity carrier, boolean attached, boolean allowGravityEvent, int tick) {
        if (!validCarrier(carrier, attached, allowGravityEvent)) return null;
        Vec3 at = point(carrier);
        if (!Double.isFinite(at.x) || !Double.isFinite(at.y) || !Double.isFinite(at.z)) return null;
        if (attached) return at;
        Motion state = motion.get(carrier);
        if (state == null) {
            if (motion.size() >= 192) return null;
            state = new Motion();
            motion.put(carrier, state);
        }
        double step;
        if (state.point != null) step = state.point.distanceToSqr(at);
        else if (carrier.tickCount == 0 && carrier.oldPosition().equals(Vec3.ZERO)) step = 0;
        else step = carrier.position().distanceToSqr(carrier.oldPosition());
        if (step < 1e-5 && allowGravityEvent && (carrier instanceof ItemEntity || carrier instanceof FallingBlockEntity)
                && carrier.getDeltaMovement().lengthSqr() >= 1e-4) {
            step = carrier.getDeltaMovement().lengthSqr();
        }
        state.point = at;
        state.last = tick;
        if (step > 4) state.moved = -100;
        else if (step >= 1e-5) state.moved = tick;
        return tick - state.moved <= 2 ? at : null;
    }

    static boolean nearArmor(Vec3 feet, Vec3 at, RuneRule rune) {
        double y = at.y - feet.y, dx = at.x - feet.x, dz = at.z - feet.z;
        if (rune == RuneEffect.BLOOMING) return BloomingFlowers.near(feet, at);
        if (rune.trigger() == RuneEffect.Trigger.FEET) return y >= -.10 && y <= .62 && dx * dx + dz * dz <= .9 * .9;
        if (rune.trigger() == RuneEffect.Trigger.HEAD) return y >= 1.35 && y <= 3.6 && dx * dx + dz * dz <= 1.35 * 1.35;
        return y >= -.10 && y <= 2.55 && dx * dx + dz * dz <= 1.45 * 1.45;
    }
}
