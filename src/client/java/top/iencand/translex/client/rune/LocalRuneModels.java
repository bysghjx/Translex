package top.iencand.translex.client.rune;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Submit cosmetic render states only. No new world entities or inventory changes. */
final class LocalRuneModels {
    private static final RenderStateDataKey<List<Draw>> FRAME = RenderStateDataKey.create(() -> "translex:runes");
    private static final int[] FLOWER_COLORS = {0xafa0ff, 0xff8fbc, 0xffcc54, 0xfff4e5, 0xff7448};
    private static final int[] PETAL_COLORS = {0xf28453, 0xffca4e, 0xd85547, 0xffa92e};
    private static final Item[] BLOSSOMS = {Items.POPPY, Items.DANDELION, Items.PINK_TULIP,
            Items.CORNFLOWER, Items.OXEYE_DAISY, Items.ALLIUM};
    private static final Item[] GOLD = {Items.GOLDEN_APPLE, Items.GOLD_INGOT, Items.GOLD_NUGGET,
            Items.GOLD_BLOCK, Items.GOLDEN_CARROT};
    private enum Shape {
        FLAKE, MEDIUM, SMALL, SKULL, STEM, THISTLE, BELL, SUNFLOWER, DAISY, TULIP;
        private static final Shape[] BLOOMS = {THISTLE, BELL, SUNFLOWER, DAISY, TULIP};
        static Shape flake(int index) { return index == 2 ? SMALL : index == 1 ? MEDIUM : FLAKE; }
    }
    record Draw(Vec3 position, float yaw, float tilt, float scale, ItemStackRenderState item,
                        float spin, Shape shape, Matrix4fc transform) {
        Draw(Vec3 position, float yaw, float tilt, float scale, ItemStackRenderState item, float spin, Shape shape) {
            this(position, yaw, tilt, scale, item, spin, shape, null);
        }
        Draw(Vec3 position, float yaw, float tilt, float scale, ItemStackRenderState item) {
            this(position, yaw, tilt, scale, item, 0, Shape.FLAKE);
        }
    }
    private record Tip(Item item, Vec3 from, Vec3 to) {}
    private record Baked(ItemModel source, ItemStackRenderState state) {}
    private record Mark(Vec3 position, int tick, int variant, AABB bounds) {
        Mark(Vec3 p, int tick, int variant, double radius) {
            this(p, tick, variant, new AABB(p.x - radius, p.y - radius, p.z - radius,
                    p.x + radius, p.y + radius, p.z + radius));
        }
        boolean visible(Frustum frustum) { return frustum == null || frustum.isVisible(bounds); }
    }
    private record ModelKey(Identifier id, int tint, ItemDisplayContext context) {}
    private static final ModelKey[] FLAKES = keys(RuneModels.SNOWFLAKES, -1);
    private static final ModelKey[] SQUASH = keys(RuneModels.PUMPKINS, 0xff933a);
    private static final ModelKey[] BLOOMS = keys(RuneModels.FLOWERS, FLOWER_COLORS);
    private static final ModelKey[] PETALS = keys(RuneModels.PETALS, PETAL_COLORS);
    private static ModelKey[] keys(List<Identifier> ids, int... colors) {
        var result = new ModelKey[ids.size()];
        for (int i = 0; i < result.length; i++)
            result[i] = new ModelKey(ids.get(i), colors[i % colors.length], ItemDisplayContext.NONE);
        return result;
    }
    private final Map<ModelKey, Baked> baked = new HashMap<>();
    private final Map<Item, ModelKey> vanillaKeys = new java.util.IdentityHashMap<>();
    private final List<Placed> replay = new ArrayList<>();
    static final int FLOWER_LIMIT = 40, FLOWER_LIFE = 36;
    private static final double FLOWER_SPACING = .30;
    private static final double[] OFFSETS = {.65, .94, 1.08, .61, .78, 1.03, .58, .74};
    private static final float[] BLOOM_SIZES = {.95f, 1.04f, .77f, 1.00f, .94f};
    private final ArrayDeque<Mark> flowers = new ArrayDeque<>(FLOWER_LIMIT);
    private double flowerDistance;
    private final FlowerSurface surface = new FlowerSurface();
    private int flowerStep, lastBloom, lastRing, lastFill, flowerProbes;
    private boolean airborne;
    private double lastX, lastZ;
    private final ArrayDeque<Mark> bursts = new ArrayDeque<>();
    final SnowriderMotion snow = new SnowriderMotion();
    private final ArrayDeque<Mark> gold = new ArrayDeque<>();
    private final ArrayDeque<Mark> skulls = new ArrayDeque<>();
    // IDs, rotations and recorded matrices are constant for every frame of a game tick.
    private record Placed(ModelKey key, Vec3 position, float yaw, float pitch, Matrix4fc transform) {
        Placed(RuneClip.Model sample, Vec3 at, float turn) {
            this(new ModelKey(Identifier.parse(sample.id()), sample.tint(), sample.context()), at,
                    -sample.yaw() - turn, sample.pitch(),
                    sample.transform() == null ? null : new Matrix4f().set(sample.transform()));
        }
    }
    private final List<Placed> placed = new ArrayList<>();
    private List<String> chest = List.of();
    private Tip tip;
    private int tick;
    private boolean snowrider;
    private boolean pumpkins;

    static void register() {
        LevelExtractionEvents.END_EXTRACTION.register(context -> {
            LocalRuneModels models = SkyBlockRunes.models(context.level());
            if (models == null || !models.active()) return;
            var mc = Minecraft.getInstance();
            var player = mc.player;
            if (player == null || player.level() != context.level() || player.isSpectator() || !player.isAlive()) return;
            var state = context.levelState();
            state.setData(FRAME, models.extract(mc, player, state.worldPartialTicks, context.camera().getCullFrustum()));
        });
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            var state = context.levelState();
            List<Draw> frame = state.getData(FRAME);
            if (frame == null) return;
            submit(frame, state.cameraRenderState.pos, context.poseStack(), context.submitNodeCollector());
        });
    }

    static void submit(List<Draw> frame, Vec3 origin, PoseStack poses, net.minecraft.client.renderer.SubmitNodeCollector collector) {
        for (Draw draw : frame) {
            poses.pushPose();
            try {
                poses.translate(draw.position.x - origin.x, draw.position.y - origin.y, draw.position.z - origin.z);
                poses.rotateDegrees(Axis.YP, draw.yaw);
                if (draw.tilt != 0) poses.rotateDegrees(Axis.XP, draw.tilt);
                if (draw.spin != 0) poses.rotateDegrees(Axis.ZP, draw.spin);
                if (draw.transform != null) poses.mulPose(draw.transform);
                poses.scale(draw.scale, draw.scale, draw.scale);
                if (draw.item != null) {
                    draw.item.submit(poses, collector, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
                } else {
                    if (draw.shape == Shape.SKULL) {
                        collector.submitCustomGeometry(poses, RenderTypes.debugQuads(), LocalRuneModels::skull);
                    } else if (draw.shape.ordinal() >= Shape.STEM.ordinal()) {
                        int variant = draw.shape.ordinal() - Shape.THISTLE.ordinal();
                        collector.submitCustomGeometry(poses, RenderTypes.debugQuads(),
                                (pose, vertices) -> FlowerGeometry.draw(pose, vertices, variant));
                    } else {
                        int variant = draw.shape.ordinal();
                        collector.submitCustomGeometry(poses, RenderTypes.debugQuads(),
                                (pose, vertices) -> crystal(pose, vertices, variant));
                    }
                }
            } finally {
                poses.popPose();
            }
        }
    }

    boolean active() {
        return !placed.isEmpty() || snowrider || pumpkins || !flowers.isEmpty() || !bursts.isEmpty() || !gold.isEmpty()
                || !skulls.isEmpty() || !replay.isEmpty() || tip != null || chest.contains("blooming")
                || chest.contains("grand_leafing") || chest.contains("super_pumpkin");
    }
    boolean snowrider() { return snowrider; }
    int flowerCount() { return flowers.size(); }
    int probes() { return flowerProbes; }
    int nearFlowers(Vec3 feet) { return countNearby(feet, 1.25, 31, FLOWER_LIMIT); }

    void replay(List<RuneClip.Model> models, float turn) {
        replay.clear();
        float angle = (float)-Math.toRadians(turn);
        for (var model : models) replay.add(new Placed(model, model.offset().yRot(angle), turn));
    }

    void recorded(RuneClip.Model sample, Vec3 at, float turn) {
        if (placed.size() < 32) placed.add(new Placed(sample, at, turn));
    }

    void clear() {
        replay.clear();
        snowrider = pumpkins = false;
        chest = List.of();
        placed.clear();
        tip = null;
        gold.clear();
        skulls.clear();
        clearFlowers();
        bursts.clear();
        snow.clear();
    }

    void tick(int tick, Vec3 feet, Vec3 motion, List<String> chest, List<String> boots) {
        tick(tick, feet, motion, chest, boots, motion.horizontalDistanceSqr() >= .0004, true, null);
    }

    void tick(int tick, Vec3 feet, Vec3 motion, List<String> chest, List<String> boots,
              boolean moving, boolean grounded, ClientLevel world) {
        this.tick = tick;
        flowerProbes = 0;
        this.chest = chest;
        placed.clear();
        tip = null;
        gold.removeIf(mark -> tick - mark.tick >= 14);
        skulls.removeIf(mark -> tick - mark.tick >= 13);
        snowrider = chest.contains("snowrider");
        pumpkins = chest.contains("prancing_pumpkin");
        if (!snowrider) snow.clear();
        if (!boots.contains("flowing_fall") || motion.lengthSqr() > 16) clearFlowers();
        else {
            if (!flowers.isEmpty()) flowers.removeIf(mark -> tick - mark.tick >= FLOWER_LIFE
                    || mark.position.distanceToSqr(feet) > 12 * 12);
            if (!grounded) {
                airborne = true;
                flowerDistance = 0;
            } else if (moving) {
                growFlowers(feet, motion, world);
                airborne = false;
            }
        }
        bursts.removeIf(mark -> tick - mark.tick >= 20);
    }

    void clearFlowers() {
        flowers.clear();
        resetFlowerStride();
        airborne = false;
    }

    void resetFlowerStride() {
        flowerDistance = lastX = lastZ = 0;
        flowerStep = 0;
        lastRing = lastFill = tick - 4;
        airborne = true;
    }

    private void growFlowers(Vec3 feet, Vec3 motion, ClientLevel world) {
        double distance = motion.horizontalDistance();
        double fx = motion.x / distance, fz = motion.z / distance;
        // A tap should be visible, too. Open out around the ankles with a clear center.
        boolean restart = flowers.isEmpty() || tick - lastBloom > 6 || airborne;
        boolean corner = lastX * fx + lastZ * fz < .45 && distance > .12 && tick - lastRing >= 4;
        if (restart || corner) {
            lastRing = tick;
            flowerDistance = 0;
            double turn = (flowerStep % 3) * .12 + Math.atan2(fz, fx);
            for (int i = 0; i < 7; i++) {
                double angle = i * (Math.PI * 2 / 7) + turn;
                double radius = (i & 1) == 0 ? .87 : 1.02;
                blossom(world, feet, Math.cos(angle) * radius, Math.sin(angle) * radius, flowerStep++);
            }
        }
        lastX = fx;
        lastZ = fz;
        lastBloom = tick;
        // Interpolate each actual segment, including several blooms in the same sprint tick.
        // A slight lead keeps the newest pair beside the player rather than behind both boots.
        double lead = Math.min(1.05, .38 + distance * .78);
        // Count crossings and update the remainder from the same total. Separate comparisons
        // and modulo lose a whole planting at e.g. four consecutive 0.075-block moves.
        double total = flowerDistance + distance;
        int count = (int)Math.floor((total + 1e-9) / FLOWER_SPACING);
        int skip = Math.max(0, count - (10 - flowerProbes));
        flowerStep += skip;
        for (int i = skip + 1; i <= count; i++) {
            double d = Math.min(distance, i * FLOWER_SPACING - flowerDistance);
            double side = OFFSETS[flowerStep & 7] * ((flowerStep & 1) == 0 ? 1 : -1);
            double along = d - distance + lead;
            blossom(world, feet, fx * along + fz * side, fz * along - fx * side, flowerStep++);
        }
        flowerDistance = total - count * FLOWER_SPACING;
        // Count plants that are still full size near the feet, not the whole trail behind us.
        if (distance < .13 && tick - lastFill >= 4 && flowerProbes <= 8 && countNearby(feet, 1.15, 26, 4) < 4) {
            lastFill = tick;
            double leadFill = switch ((tick / 4) % 3) { case 0 -> .22; case 1 -> .64; default -> -.22; };
            for (int i = 0; i < 2; i++) {
                double side = i == 0 ? -.71 : .71;
                blossom(world, feet, fx * leadFill + fz * side, fz * leadFill - fx * side, flowerStep + i);
            }
        }
    }

    private int countNearby(Vec3 feet, double radius, int maxAge, int limit) {
        int count = 0;
        for (Mark mark : flowers) {
            if (tick - mark.tick >= maxAge || Math.abs(mark.position.y - feet.y) > .5) continue;
            double x = mark.position.x - feet.x, z = mark.position.z - feet.z;
            if (x * x + z * z <= radius * radius && ++count == limit) break;
        }
        return count;
    }

    private void blossom(ClientLevel world, Vec3 feet, double dx, double dz, int step) {
        flowerProbes++;
        double x = feet.x + dx, z = feet.z + dz;
        double y = world == null ? feet.y : surface.height(world, x, z, feet.y);
        if (!Double.isFinite(y)) return;
        for (Mark old : flowers) {
            if (tick - old.tick < FLOWER_LIFE - 8 && old.position.distanceToSqr(x, y, z) < .38 * .38) return;
        }
        if (flowers.size() >= FLOWER_LIMIT) flowers.removeFirst();
        flowers.addLast(new Mark(new Vec3(x, y, z), tick, Math.floorMod(step, BLOOMS.length), 1.7));
    }

    void petals(Vec3 origin) {
        if (bursts.size() >= 3) bursts.removeFirst();
        bursts.addLast(new Mark(origin, tick, tick % 8, 3));
    }

    void gold(Vec3 pos) {
        if (gold.size() >= 18) gold.removeFirst();
        gold.addLast(new Mark(pos, tick, (tick / 2) % GOLD.length, 1.75));
    }

    void skull(Vec3 pos) {
        if (skulls.size() >= 12) skulls.removeFirst();
        skulls.addLast(new Mark(pos, tick, 0, 1));
    }

    void arrowTip(Vec3 from, Vec3 to) { tip = new Tip(Items.ARROW, from, to); }
    void axeTip(Vec3 from, Vec3 to) { tip = new Tip(Items.IRON_AXE, from, to); }

    private void extraModels(Minecraft mc, Player player, float partial, float time, Vec3 feet, List<Draw> frame,
                             Frustum frustum) {
        float facing = -player.getYRot();
        if (tip != null) {
            boolean arrow = tip.item == Items.ARROW;
            Vec3 head = tip.from.lerp(tip.to, partial);
            var state = vanilla(mc, tip.item);
            if (state != null) frame.add(new Draw(head, facing, 0, arrow ? 0.68f : 0.61f, state,
                    arrow ? 135 : time * -36, null));
        }
        if (chest.contains("super_pumpkin") && (player != mc.player || !mc.options.getCameraType().isFirstPerson())) {
            addItem(frame, mc, Items.CARVED_PUMPKIN, feet.add(0, 0.99 + 0.025 * Math.sin(time * 0.13), 0), facing, 0, 1.96f);
            addItem(frame, mc, Items.OAK_LEAVES, feet.add(0, 2.04, 0), facing + 30, 0, 0.33f);
        }
        for (var look : chest) {
            if (!"blooming".equals(look) && !"grand_leafing".equals(look)) continue;
            boolean bloom = "blooming".equals(look);
            for (int i = 0; i < (bloom ? 6 : 4); i++) {
                double a = (bloom ? time * 0.062 : -time * 0.048) + Math.PI * 2 * i / (bloom ? 6 : 4);
                double h = bloom ? 0.95 + 0.42 * Math.sin(2 * a + time * 0.05) : 0.26 + 0.05 * Math.cos(2 * a);
                var flower = bloom ? BLOSSOMS[i] : (i % 2 == 0 ? Items.PEONY : Items.ROSE_BUSH);
                Vec3 p = feet.add(Math.cos(a) * 0.82, h, Math.sin(a) * 0.82);
                addItem(frame, mc, flower, p, facing + (float) Math.sin(a) * 44, 0, bloom ? 0.42f : 0.52f);
            }
        }
        for (Mark mark : gold) {
            if (!mark.visible(frustum)) continue;
            float t = (tick - mark.tick + partial) / 14f;
            Vec3 p = mark.position.add(0.07 * Math.sin(mark.variant), t * 0.4 - 1.47 * t * t, 0.09 * Math.cos(mark.variant));
            addItem(frame, mc, GOLD[mark.variant], p, facing + t * 188, t * 40, 0.34f * (1 - t * t));
        }
        for (Mark mark : skulls) {
            if (!mark.visible(frustum)) continue;
            float t = (tick - mark.tick + partial) / 13f;
            frame.add(new Draw(mark.position.add(0, 0.04 + t * 0.48, 0), facing, 0, 0.32f * (1 - t * t),
                    null, 0, Shape.SKULL));
        }
    }

    private void addItem(List<Draw> frame, Minecraft mc, Item item, Vec3 at, float yaw, float tilt, float scale) {
        var state = vanilla(mc, item);
        if (state != null) frame.add(new Draw(at, yaw, tilt, scale, state));
    }

    private ItemStackRenderState vanilla(Minecraft mc, Item item) {
        var key = vanillaKeys.computeIfAbsent(item, i ->
                new ModelKey(i.components().get(DataComponents.ITEM_MODEL), -1, ItemDisplayContext.NONE));
        return bake(mc, key, item);
    }

    private static final String[] SKULL = {
            "..1111..", ".122221.", "12222221", "12322321", "13322331", ".122221.", "..1212..", "..1.1..."
    };

    private static void skull(PoseStack.Pose pose, VertexConsumer vertices) {
        for (int y = 0; y < SKULL.length; y++) {
            for (int x = 0; x < 8; x++) {
                char pixel = SKULL[y].charAt(x);
                if (pixel == '.') continue;
                int color = switch (pixel) {
                    case '1' -> 0xff1268c5;
                    case '2' -> 0xff47efff;
                    default -> 0xff072554;
                };
                float x0 = (x - 4) / 8f, y0 = (3 - y) / 8f;
                vertices.addVertex(pose, x0, y0, 0).setColor(color);
                vertices.addVertex(pose, x0 + 0.125f, y0, 0).setColor(color);
                vertices.addVertex(pose, x0 + 0.125f, y0 + 0.125f, 0).setColor(color);
                vertices.addVertex(pose, x0, y0 + 0.125f, 0).setColor(color);
            }
        }
    }

    private void recordedDraw(Minecraft mc, List<Draw> frame, Placed model, Vec3 at) {
        var id = model.key.id;
        var item = bake(mc, model.key, Items.PAPER);
        int variant = RuneModels.SNOWFLAKES.indexOf(id);
        if (item == null && variant < 0) {
            int flower = RuneModels.FLOWERS.indexOf(id);
            if (flower >= 0) frame.add(new Draw(at, model.yaw, model.pitch, 1, null, 0,
                    Shape.BLOOMS[flower], model.transform));
            return;
        }
        float size = item == null ? SnowriderMotion.fallbackScale(variant) : 1;
        frame.add(new Draw(at, model.yaw, model.pitch, size, item, 0, Shape.flake(variant), model.transform));
    }

    List<Draw> extract(Minecraft mc, Player player, float partial) {
        return extract(mc, player, partial, null);
    }

    List<Draw> extract(Minecraft mc, Player player, float partial, Frustum frustum) {
        if (!active()) return List.of();
        // Keep simulation independent of camera visibility. Turning around restores a live trail immediately.
        List<Draw> frame = new ArrayList<>(10 + replay.size() + placed.size() + flowers.size()
                + bursts.size() * 8 + gold.size() + skulls.size());
        float time = tick % 3600 + partial;
        Vec3 feet = player.getPosition(partial);
        for (var model : replay) recordedDraw(mc, frame, model, feet.add(model.position));
        for (var item : placed) recordedDraw(mc, frame, item, item.position);
        extraModels(mc, player, partial, time, feet, frame, frustum);
        if (snowrider) {
            for (var pose : snow.poses(feet, partial)) {
                if (pose.scale() <= 0) continue;
                var flake = bake(mc, FLAKES[pose.variant()], Items.PAPER);
                float scale = pose.scale() * (flake == null ? SnowriderMotion.fallbackScale(pose.variant()) : 1);
                frame.add(new Draw(pose.center(), pose.yaw(), pose.tilt(), scale, flake, 0, Shape.flake(pose.variant())));
            }
        }
        if (pumpkins) {
            for (int i = 0; i < 3; i++) {
                double a = time * Math.PI / 30 + 2 * Math.PI * i / 3;
                Vec3 at = feet.add(Math.cos(a) * 0.85, 0.65 + 0.26 * Math.sin(a * 2), Math.sin(a) * 0.85);
                var item = bake(mc, SQUASH[i], Items.PAPER);
                if (item == null) addItem(frame, mc, Items.JACK_O_LANTERN, at, time * 5 + 120 * i, 10, 0.46f - i * 0.08f);
                else frame.add(new Draw(at, time * 5 + i * 120, 12 * (float) Math.cos(a),
                        i == 0 ? 1.6f : i == 1 ? 1.0f : 0.76f, item));
            }
        }
        for (Mark mark : flowers) {
            if (!mark.visible(frustum)) continue;
            float age = tick - mark.tick + partial;
            float size = (1.02f + .22f * Math.clamp(age / 2, 0, 1)) * Math.clamp((FLOWER_LIFE - age) / 10, 0, 1);
            size *= BLOOM_SIZES[mark.variant] + .025f * ((mark.tick + mark.variant) & 3);
            var item = bake(mc, BLOOMS[mark.variant], Items.PAPER);
            float yaw = age * 1.4f + mark.variant * 53 + (mark.tick % 24) * 15;
            Vec3 at = mark.position.add(0, .025 + size * .5, 0);
            if (item == null) frame.add(new Draw(at, yaw, 0, size, null, 0, Shape.BLOOMS[mark.variant]));
            else {
                // The bell and sunflower pack assets contain just the head, without a stalk.
                if (mark.variant == 1 || mark.variant == 2) frame.add(new Draw(at, yaw, 0, size, null, 0, Shape.STEM));
                // The pack tulip starts two pixels above the model origin.
                if (mark.variant == 4) at = at.add(0, -size * .125, 0);
                frame.add(new Draw(at, yaw, 0, size, item));
            }
        }
        for (Mark mark : bursts) {
            if (!mark.visible(frustum)) continue;
            float t = (tick - mark.tick + partial) / 20f;
            for (int i = 0; i < 8; i++) {
                double a = (i + mark.variant) * Math.PI / 4 + t * 0.6;
                double r = (1.25 + 0.35 * (i % 2)) * t;
                double y = (3.1 + i % 3 * 0.45) * t - 4.2 * t * t;
                Vec3 at = mark.position.add(r * Math.cos(a), y, r * Math.sin(a));
                var item = bake(mc, PETALS[i], Items.PAPER);
                if (item == null) addItem(frame, mc, BLOSSOMS[i % BLOSSOMS.length], at, 360 * t + 45 * i, 225 * t, 0.34f * (1 - t));
                else frame.add(new Draw(at, 360 * t + 45 * i, 270 * t + 33 * i, 0.85f * (1 - t * t), item));
            }
        }
        return frame;
    }

    private ItemStackRenderState bake(Minecraft mc, ModelKey key, Item material) {
        var id = key.id;
        if (id == null) return null;
        var model = mc.getModelManager().getItemModel(id);
        if (model instanceof MissingItemModel) return null;
        var cached = baked.get(key);
        if (cached != null && cached.source == model) return cached.state;
        var carrier = new ItemStack(material);
        carrier.set(DataComponents.ITEM_MODEL, id);
        if (key.tint != -1) carrier.set(DataComponents.DYED_COLOR, new DyedItemColor(key.tint));
        var state = new ItemStackRenderState();
        model.update(state, carrier, mc.getItemModelResolver(), key.context, mc.level, mc.player, 0);
        if (state.isEmpty()) return null;
        if (baked.size() >= 96) baked.clear();
        baked.put(key, new Baked(model, state));
        return state;
    }

    // Original pixel geometry for clients without the optional models. Merge same-colour runs per row.
    private record Strip(float left, float right, float near, float far, int color) {}
    private static final List<List<Strip>> CRYSTALS = List.of(pattern(0), pattern(1), pattern(2));

    private static List<Strip> pattern(int variant) {
        int radius = 15 - 4 * variant;
        float pixel = 1.8f / (radius * 2 + 1);
        var strips = new ArrayList<Strip>();
        for (int z = -radius; z <= radius; z++) {
            int start = -radius, previous = 0;
            for (int x = -radius; x <= radius + 1; x++) {
                int color = x > radius ? 0 : icePixel(Math.abs(x), Math.abs(z), radius);
                if (color == previous) continue;
                if (previous != 0) strips.add(new Strip((start - 0.5f) * pixel, (x - 0.5f) * pixel,
                        (z - 0.5f) * pixel, (z + 0.5f) * pixel, previous));
                previous = color;
                start = x;
            }
        }
        return List.copyOf(strips);
    }

    private static int icePixel(int x, int z, int r) {
        int a = Math.max(x, z), b = Math.min(x, z);
        int white = 0xffe6fbff, light = 0xffabeafe, mid = 0xff66c8f5, blue = 0xff3986d2;
        if (b == 0) {
            if (r == 7 && a == 1) return 0;
            return a >= r - 1 ? mid : a > r - 4 ? light : white;
        }
        if (b == 1 && a >= 2 && a < r - 1) return a % 3 == 0 ? blue : mid;
        if (a + b == r - 2 || r == 15 && a + b == 7) return a == b + 1 ? white : light;
        if (a == b && a <= (r + 1) / 2) return a == 1 ? 0 : a % 2 == 0 ? blue : mid;
        if (a - b == r - 5 && b <= 4 || r >= 11 && a - b == r - 9 && b <= 3) return b % 2 == 0 ? blue : mid;
        if (a == r - 3 && b <= 2) return blue;
        if (r == 15 && b == 2 && a >= 5 && a <= 8) return 0xff1c579f;
        return 0;
    }

    private static void crystal(PoseStack.Pose pose, VertexConsumer vertices, int variant) {
        for (var s : CRYSTALS.get(variant)) {
            vertices.addVertex(pose, s.left, 0, s.near).setColor(s.color);
            vertices.addVertex(pose, s.left, 0, s.far).setColor(s.color);
            vertices.addVertex(pose, s.right, 0, s.far).setColor(s.color);
            vertices.addVertex(pose, s.right, 0, s.near).setColor(s.color);
        }
    }
}
