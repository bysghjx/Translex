package top.iencand.translex.client.rune;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.client.player.ClientPlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.DisplaySlot;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.config.ModConfig.RuneSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static top.iencand.translex.client.rune.RuneEffect.Trigger.*;

/** One client-thread session per SkyBlock level. No packets are sent or entities removed. */
public final class SkyBlockRunes {
    private static final Pattern SIDEBAR = Pattern.compile("(?i)^SKYBLOCK(?:\\s.*)?$");
    private static final Pattern HOST = Pattern.compile("(?i)^(?:[a-z0-9-]+\\.)*hypixel\\.net\\.?(?::\\d{1,5})?$");
    private static SkyBlockRunes session;
    // Identity only, never an active filter. Scoped to the exact player and world that received
    // the equipment packet, including the first packets before the SkyBlock sidebar arrives.
    private static PendingArmor pending;
    private static final class PendingArmor {
        final ClientLevel level;
        final Player player;
        final LocalArmor armor;

        PendingArmor(ClientLevel level, Player player, LocalArmor armor) {
            this.level = level;
            this.player = player;
            this.armor = armor;
            armor.boots.suspend();
        }

        boolean current(Minecraft mc) {
            return mc.level == level && mc.player == player && player.level() == level
                    && !player.isRemoved() && !player.isSpectator() && player.isAlive();
        }
    }

    private final ClientLevel level;
    private final IdentityHashMap<Player, Gear> gear = new IdentityHashMap<>();
    private final ArrayList<Gear> wearers = new ArrayList<>();
    private final ArrayList<Gear> carpets = new ArrayList<>();
    private LocalArmor localArmor = new LocalArmor();
    private final RuneSlot nearbyBoots = new RuneSlot(EquipmentSlot.FEET);
    private final IdentityHashMap<ParticleType<?>, List<Gear>> particleSources = new IdentityHashMap<>();
    private final ArrayList<Trail> trails = new ArrayList<>();
    private final ArrayList<LocalTrail> localTrails = new ArrayList<>();
    private final LocalRunes local;
    private final ArrayList<FlyingAxe> axes = new ArrayList<>();
    private final ArrayList<Kill> kills = new ArrayList<>();
    private record ToolBreak(Vec3 at, RuneRule rule, String key, int tick) {}
    private final ArrayList<ToolBreak> toolBreaks = new ArrayList<>(12);
    private final IdentityHashMap<Entity, ModelOwner> modelOwners = new IdentityHashMap<>();
    private final Set<Entity> countedModels = Collections.newSetFromMap(new IdentityHashMap<>());
    private RuneSettings settings;
    private String preparedHand = "off";
    private int bootGeneration;
    private int tick;
    private long hiddenPackets;
    private long hiddenModels;
    private Player self;
    record Hit(Player player, RuneRule rune, String look, String key, int expires, boolean direct) {}
    private final WeaponCombat impact = new WeaponCombat();
    private final IdentityHashMap<LivingEntity, Integer> blocked = new IdentityHashMap<>();
    private int pauseInferenceUntil = -1;
    private String preparedKill = "off";
    private final IdentityHashMap<LivingEntity, Hit> hits = new IdentityHashMap<>();
    private final IdentityHashMap<LivingEntity, Integer> deaths = new IdentityHashMap<>();

    private SkyBlockRunes(ClientLevel level) {
        this.level = level;
        local = new LocalRunes(level);
    }

    public static void register() {
        RuneRules.reload();
        RuneLibrary.refresh();
        LocalRuneModels.register();
        WardrobeRenderer.register();
        ClientTickEvents.END_CLIENT_TICK.register(SkyBlockRunes::update);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            session = null;
            pending = null;
            RuneInspection.cancel();
            RuneRecording.reset();
            RuneBindings.reset();
        });
        ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof AbstractArrow arrow) RuneRecording.arrow(arrow);
            if (session == null || session.level != level || session.settings == null) return;
            if (entity instanceof Projectile shot && session.self != null && session.settings.hasLooks()
                    && !session.local.previewing()) {
                if (shot.getOwner() == session.self) {
                    var held = session.snapshot(session.self, 100, false);
                    if (held != null) session.impact.launched(shot, held,
                            session.gear.get(session.self).weapon.part() == RunePart.BOW, session.tick);
                } else if (session.impact.active() || session.weaponSelected) session.impact.incoming(shot, session.tick);
            }
            if (entity instanceof Arrow || entity instanceof SpectralArrow) session.trackArrow((AbstractArrow) entity);
            if (entity instanceof Display.ItemDisplay || entity instanceof ArmorStand) session.trackAxe(entity);
        });
        UseItemCallback.EVENT.register(SkyBlockRunes::useWeapon);
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> useWeapon(player, level, hand));
        UseEntityCallback.EVENT.register((player, level, hand, target, hit) -> useWeapon(player, level, hand));
        AttackEntityCallback.EVENT.register((player, level, hand, target, hit) -> {
            if (session != null && session.level == level && player == session.self && hand == InteractionHand.MAIN_HAND
                    && !player.isSpectator() && player.isAlive() && !session.local.previewing()) {
                if (target instanceof LivingEntity mob) session.rememberHit(mob, player, 10);
            }
            return InteractionResult.PASS;
        });
        ClientPlayerBlockBreakEvents.AFTER.register((level, player, pos, before) -> {
            var part = before.is(BlockTags.LOGS) ? RunePart.AXE : isCrop(before) ? RunePart.FARMING : null;
            if (part == null) return;
            var at = Vec3.atCenterOf(pos);
            RuneRecording.cue(player, part, at);
            if (session == null || level != session.level || session.settings == null || session.self != player) return;
            Gear worn = session.gear.get(player);
            if (worn == null) return;
            var rune = worn.weapon.read(player.getMainHandItem());
            if (rune != null && rune.trigger() == (part == RunePart.AXE ? CHOP : HARVEST)) {
                String key = part == RunePart.FARMING && worn.weapon.part() == RunePart.AXE
                        ? worn.weapon.cropKey() : worn.weapon.key();
                if (session.toolBreaks.size() >= 12) session.toolBreaks.removeFirst();
                session.toolBreaks.add(new ToolBreak(at, rune, key, session.tick));
            }
            if (session.settings.hasLooks() && !session.local.previewing())
                session.local.tool(worn.weapon.look(part, session.settings), at);
        });
    }

    static boolean isCrop(BlockState state) {
        return state.is(BlockTags.CROPS) || state.is(Blocks.MELON) || state.is(Blocks.PUMPKIN)
                || state.is(Blocks.COCOA) || state.is(Blocks.CACTUS) || state.is(Blocks.SUGAR_CANE)
                || state.is(Blocks.NETHER_WART) || state.is(Blocks.BROWN_MUSHROOM) || state.is(Blocks.RED_MUSHROOM);
    }

    static boolean inSkyBlock(String address, String brand, String title) {
        if (title == null || !SIDEBAR.matcher(ChatFormatting.stripFormatting(title).strip()).matches()) return false;
        return hypixelServer(address, brand);
    }

    static boolean hypixelServer(String address, String brand) {
        if (address != null && HOST.matcher(address.strip()).matches()) return true;
        String identity = brand == null ? "" : brand.strip().toLowerCase(Locale.ROOT);
        return identity.equals("hypixel") || identity.startsWith("hypixel ");
    }

    static boolean onHypixel(Minecraft client) {
        if (client.level == null || client.player == null || client.getConnection() == null || client.hasSingleplayerServer())
            return false;
        var server = client.getCurrentServer();
        return hypixelServer(server == null ? null : server.ip, client.getConnection().serverBrand());
    }

    static boolean inSkyBlock(Minecraft client) {
        if (client.level == null || client.player == null || client.getConnection() == null
                || client.hasSingleplayerServer()) return false;
        var sidebar = client.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        var server = client.getCurrentServer();
        return sidebar != null && inSkyBlock(server == null ? null : server.ip, client.getConnection().serverBrand(),
                sidebar.getDisplayName().getString());
    }

    static void reloadSession() {
        // Re-read rule definitions and discard paths without losing this world's equipped UUID.
        if (session != null && session.localArmor.known())
            pending = new PendingArmor(session.level, session.self, session.localArmor);
        session = null;
        RuneBindings.reset();
    }

    static boolean preview(Minecraft client, RunePart part, String look) {
        if (!inSkyBlock(client) || !part.selectable(look) || "off".equals(look)) return false;
        ensureSession(client);
        session.local.preview(part, look);
        return true;
    }

    static void replay(Minecraft client, RuneClip clip) {
        ensureSession(client);
        session.local.replay(clip);
    }

    private static void ensureSession(Minecraft client) {
        if (session == null || session.level != client.level || session.self != client.player) {
            session = new SkyBlockRunes(client.level);
            session.settings = ModConfig.runeSettings();
            session.self = client.player;
            if (pending != null && pending.current(client)) {
                session.localArmor = pending.armor;
                session.tick = pending.armor.clock;
            }
            pending = null;
        }
    }

    private static boolean waitingForSidebar(Minecraft client) {
        if (!onHypixel(client)) return false;
        var sidebar = client.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        return sidebar == null || ChatFormatting.stripFormatting(sidebar.getDisplayName().getString()).isBlank();
    }

    private static void pauseBoots(Minecraft client) {
        if (pending == null && session == null) return;
        if (!waitingForSidebar(client)) {
            pending = null;
            return;
        }
        if (session != null && session.level == client.level && session.self == client.player
                && session.localArmor.known())
            pending = new PendingArmor(client.level, client.player, session.localArmor);
        if (pending == null) return;
        if (!pending.current(client)) { pending = null; return; }
        pending.armor.waiting(client.player);
        if (!pending.armor.known()) pending = null;
    }

    static void stopPreview() {
        if (session != null && session.local.previewing()) session.local.clear();
    }

    private static void update(Minecraft client) {
        RuneBindings.tick(client);
        RuneInspection.tick(client);
        RuneRecording.tick(client);
        RuneRecording.shortcut(client);
        RuneWardrobe.shortcut(client);
        RuneSettings settings = ModConfig.runeSettings();
        boolean preview = session != null && session.level == client.level && session.local.previewing();
        if (!settings.enabled() && !preview && !RuneRecording.needsEvents()) {
            pending = null;
            session = null;
            return;
        }
        if (!inSkyBlock(client)) {
            pauseBoots(client);
            session = null;
            return;
        }
        ensureSession(client);
        session.refresh(settings, client.player);
    }

    private void refresh(RuneSettings settings, Player self) {
        if (this.self != self) {
            localArmor.clear();
            toolBreaks.clear();
            hits.clear();
            deaths.clear();
            blocked.clear();
            pauseInferenceUntil = -1;
            impact.clear();
            local.clear();
        }
        this.settings = settings;
        this.self = self;
        tick++;
        if (!blocked.isEmpty()) blocked.entrySet().removeIf(e -> tick > e.getValue());
        if (!self.isAlive() || self.isRemoved() || self.isSpectator()) hits.clear();
        deaths.entrySet().removeIf(e -> tick > e.getValue());
        for (var it = hits.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            var mob = entry.getKey();
            if (tick > entry.getValue().expires || deaths.containsKey(mob)) it.remove();
            else if (mob.isDeadOrDying()) {
                onDeath(level, mob);
                it.remove();
            } else if (mob.isRemoved()) it.remove();
        }
        if (impact.active()) {
            if (!self.isAlive() || self.isSpectator() || self.isRemoved() || local.previewing() || !settings.hasLooks())
                impact.clear();
            else impact.tick(tick, this::impactKill);
        }
        int previousCount = wearers.size();
        boolean changed = false;
        wearers.clear();
        carpets.clear();
        // Some client integrations change which players are returned for rendering. The local
        // inventory and motion must be sampled once per tick even when the roster is incomplete.
        if (!self.isRemoved() && !self.isSpectator()) {
            var boots = localArmor.sample(self, tick);
            if (bootGeneration != localArmor.boots.generation()) {
                bootGeneration = localArmor.boots.generation();
                if (!local.previewing()) local.resetBootPath();
                var mine = gear.get(self);
                if (mine != null) mine.footTrace = null;
            }
            changed = refreshWearer(self, boots);
        } else localArmor.clear();
        for (Player player : level.players()) {
            if (player == self || player.isRemoved() || player.isSpectator()) continue;
            if (!settings.filtering() && !RuneRecording.tracking(player)) continue;
            changed |= refreshWearer(player, player.getItemBySlot(EquipmentSlot.FEET));
        }
        if (changed || previousCount != wearers.size()) particleSources.clear();
        gear.values().removeIf(worn -> worn.seen != tick);
        trails.removeIf(trail -> !trail.update(tick));
        kills.removeIf(kill -> tick >= kill.expires);
        if (!toolBreaks.isEmpty()) toolBreaks.removeIf(event -> tick - event.tick > 3);
        modelOwners.entrySet().removeIf(entry -> entry.getKey().isRemoved() || entry.getValue().expired(tick));
        countedModels.removeIf(Entity::isRemoved);
        localTick();
    }

    private boolean refreshWearer(Player player, ItemStack boots) {
        Gear worn = gear.computeIfAbsent(player, Gear::new);
        boolean changed = worn.update(tick, boots, player == self ? localArmor : null);
        if (worn.feet == RuneEffect.RAINBOW_CARPET) carpets.add(worn);
        if (player != self && localArmor.boots.carpet() && !settings.hidesOther("RAINBOW_CARPET")) {
            // Unknown armor may veto an ambiguous match. It never authorizes hiding a packet.
            boolean unknown = !boots.isEmpty() && !worn.boots.runed();
            worn.unknownFeet = unknown ? ArmorTrail.update(worn.unknownFeet, RuneEffect.RAINBOW_CARPET, "", player.position()) : null;
            ArmorTrail other = worn.feet == RuneEffect.RAINBOW_CARPET ? worn.footTrace : worn.unknownFeet;
            if (other != null) localArmor.boots.compete(other);
        } else worn.unknownFeet = null;
        if (worn.head != null || worn.chest != null || worn.feet != null || worn.hand != null) wearers.add(worn);
        return changed;
    }

    public enum BootUpdate { LOCAL, SLOT, CONTENTS, INVENTORY, EQUIPMENT }

    public static void armorUpdate(ClientLevel level, EquipmentSlot slot, BootUpdate source) {
        var client = Minecraft.getInstance();
        if (client.level != level || client.player == null || client.player.level() != level) return;
        var player = client.player;
        if (session != null && session.level == level && session.self == player) {
            session.localArmor.slot(slot).inventory(player, source);
            return;
        }
        if (!inSkyBlock(client) && !waitingForSidebar(client)) { pending = null; return; }
        if (pending != null && !pending.current(client)) pending = null;
        if (pending == null) {
            if (!player.getItemBySlot(slot).has(DataComponents.CUSTOM_DATA) || !ModConfig.runeSettings().enabled()) return;
            pending = new PendingArmor(level, player, new LocalArmor());
        }
        pending.armor.slot(slot).inventory(player, source);
        if (!pending.armor.known()) pending = null;
    }

    public static void inventoryItem(ClientLevel level, int slot) {
        inventoryChanged(level);
        armorInventorySlot(level, slot, BootUpdate.INVENTORY);
    }

    public static void armorInventorySlot(ClientLevel level, int slot, BootUpdate source) {
        var armor = LocalArmor.inventorySlot(slot);
        if (armor != null) armorUpdate(level, armor, source);
    }

    private static LocalArmor activeArmor(Player player) {
        if (session != null && session.self == player && session.level == player.level()) return session.localArmor;
        if (pending != null && pending.player == player && pending.level == player.level()) return pending.armor;
        return null;
    }

    public static void inventoryChanged(ClientLevel level) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.level() != level) return;
        var armor = activeArmor(player);
        if (armor != null) armor.inventoryChanged(player);
    }

    static boolean displacedArmor(Player player, EquipmentSlot slot, ItemStack raw) {
        var armor = activeArmor(player);
        var observed = armor == null ? null : armor.slot(slot);
        return observed != null && observed.displaced(raw);
    }

    /** Observe vanilla's completed prediction, including local swaps before a server echo. */
    public static void inventoryClick(Player player) {
        if (player != Minecraft.getInstance().player) return;
        var armor = activeArmor(player);
        if (armor == null) return;
        armor.inventoryChanged(player);
        armor.readSlots(player);
    }

    public static void bootPose(Player player, Vec3 position, float yaw) {
        if (session != null && session.self == player && session.level == player.level())
            session.localArmor.boots.pose(player, position, yaw);
    }

    /** Vanilla position corrections can be smaller than the distance-based teleport cutoff. */
    public static void positionCorrection(ClientLevel level) {
        if (session == null || session.level != level || session.self == null || session.self != Minecraft.getInstance().player) return;
        session.localArmor.boots.correction();
        session.impact.moved(session.self.position(), session.tick);
        session.toolBreaks.clear();
        if (!session.local.previewing()) {
            if (session.bootGeneration != session.localArmor.boots.generation()) session.local.resetBootPath();
            session.local.landAt(session.self.position());
            session.bootGeneration = session.localArmor.boots.generation();
        }
        // Local armor history stores individual poses and ages them out on ticks.
        // Its UUID/generation checks handle swaps independently of position corrections.
    }

    private boolean weaponSelected;

    private void localTick() {
        Gear worn = gear.get(self);
        weaponSelected = false;
        if ((!settings.hasLooks() && !local.previewing()) || worn == null || !self.isAlive()) {
            localTrails.clear();
            local.clear();
        } else {
            // Only warm the current item's event effects, never the whole collection of traded gear.
            var part = worn.weapon.part();
            String hand = part == null ? "off" : worn.weapon.look(part, settings);
            if (part == RunePart.WEAPON) weaponSelected = !"off".equals(hand);
            if (part == RunePart.AXE) hand += "+" + worn.weapon.look(RunePart.FARMING, settings);
            if (!preparedHand.equals(hand)) {
                preparedHand = hand;
                for (var layer : RunePart.layers(hand)) if (layer.startsWith("saved.")) RuneLibrary.load(layer);
            }
            if (part != RunePart.WEAPON && worn.weapon.combatWeapon()) {
                String kill = worn.weapon.look(RunePart.WEAPON, settings);
                weaponSelected = !"off".equals(kill);
                if (!preparedKill.equals(kill)) {
                    preparedKill = kill;
                    for (var layer : RunePart.layers(kill)) if (layer.startsWith("saved.")) RuneLibrary.load(layer);
                }
            } else preparedKill = "off";
            local.tick(self, worn.helmet.look(RunePart.HELMET, settings),
                    worn.chestplate.look(RunePart.CHEST, settings), worn.boots.look(RunePart.BOOTS, settings));
        }
        axes.removeIf(axe -> !axe.update());
        localTrails.removeIf(trail -> trail.arrow.isRemoved() || trail.arrow.tickCount > 100
                || (trail.runed && !settings.hidesOwn(trail.key)) || !trail.look.equals(settings.selected(RunePart.BOW, trail.key))
                || (trail.arrow.tickCount > 1 && trail.arrow.getDeltaMovement().lengthSqr() < 1.0e-6));
        if (local.previewing()) return;
        for (LocalTrail trail : localTrails) {
            local.arrow(trail.look, trail.arrow.oldPosition(), trail.arrow.position(), Math.max(0, trail.arrow.tickCount - 1));
        }
    }

    static LocalRuneModels models(ClientLevel level) {
        return session == null || session.level != level ? null : session.local.models;
    }

    static RuneClip.BootSample bootSample(Player target) {
        var current = session;
        if (current == null || current.self != target || current.level != target.level())
            return new RuneClip.BootSample(!LocalBoots.equipped(target).isEmpty(), false, false, false, false, false, 0, 0, 0, 0, null);
        var boots = current.localArmor.boots;
        var gear = current.gear.get(target);
        String look = gear == null ? "off" : gear.boots.look(RunePart.BOOTS, current.settings);
        return new RuneClip.BootSample(!LocalBoots.equipped(target).isEmpty(), !boots.key().isEmpty(),
                boots.carpet(), current.settings.hidesOwn(boots.key()), boots.bridged(),
                RunePart.layers(look).contains("flowing_fall"), boots.historySize(), current.local.models.flowerCount(),
                current.local.models.nearFlowers(current.local.lastBootPosition(target)), current.local.models.probes(), current.bootState());
    }

    private RuneClip.BootState bootState() {
        return localArmor.boots.diagnostics(settings.hidesOwn(localArmor.boots.key()));
    }

    static RuneClip.BootState packetBoots(Player target) {
        return session != null && session.self == target && session.level == target.level() ? session.bootState() : null;
    }

    static RuneClip.ArmorSample armorSample(Player target) {
        if (session == null || session.self != target || session.level != target.level()) return null;
        var a = session.localArmor;
        return new RuneClip.ArmorSample(a.helmet.diagnostics(session.settings), a.chest.diagnostics(session.settings),
                a.boots.diagnostics(session.settings));
    }

    private enum Match { NONE, KEEP, HIDE }

    private static final class Gear {
        final Player player;
        final RuneSlot helmet = new RuneSlot(EquipmentSlot.HEAD);
        final RuneSlot chestplate = new RuneSlot(EquipmentSlot.CHEST);
        final RuneSlot boots = new RuneSlot(EquipmentSlot.FEET);
        final RuneSlot weapon = new RuneSlot(EquipmentSlot.MAINHAND);
        RuneRule head, chest, feet, hand;
        ArmorTrail headTrace, chestTrace, footTrace, unknownFeet;
        int seen;

        Gear(Player player) { this.player = player; }

        int helmetGeneration, chestGeneration;

        boolean update(int tick, ItemStack bootsStack, LocalArmor armor) {
            seen = tick;
            RuneRule oldHead = head, oldChest = chest, oldFeet = feet, oldHand = hand;
            head = helmet.read(armor == null ? player.getItemBySlot(EquipmentSlot.HEAD) : armor.helmet.current(player));
            chest = chestplate.read(armor == null ? player.getItemBySlot(EquipmentSlot.CHEST) : armor.chest.current(player));
            if (armor != null) {
                if (helmetGeneration != armor.helmet.generation) headTrace = null;
                if (chestGeneration != armor.chest.generation) chestTrace = null;
                helmetGeneration = armor.helmet.generation;
                chestGeneration = armor.chest.generation;
            }
            feet = boots.read(bootsStack);
            var at = player.position();
            headTrace = ArmorTrail.update(headTrace, head, helmet.key(), at, armor != null);
            chestTrace = ArmorTrail.update(chestTrace, chest, chestplate.key(), at, armor != null);
            footTrace = ArmorTrail.update(footTrace, feet, boots.key(), at, armor != null);
            hand = weapon.read(player.getMainHandItem());
            return head != oldHead || chest != oldChest || feet != oldFeet || hand != oldHand;
        }

        boolean emits(ParticleType<?> type) {
            return head != null && head.emits(type) || chest != null && chest.emits(type)
                    || feet != null && feet != RuneEffect.RAINBOW_CARPET && feet.emits(type)
                    || hand != null && (hand.trigger() == CHOP || hand.trigger() == HARVEST) && hand.emits(type);
        }

        String keyFor(RuneRule effect) {
            if (effect == null) return "";
            if (chest == effect) return chestplate.key();
            if (feet == effect) return boots.key();
            if (head == effect) return helmet.key();
            if (hand == effect) return effect.trigger() == HARVEST && weapon.part() == RunePart.AXE
                    ? weapon.cropKey() : weapon.key();
            return "";
        }

        Match match(ClientboundLevelParticlesPacket packet, RuneSettings settings, boolean ambiguousDust, LocalArmor localArmor) {
            Vec3 pos = player.position();
            if (pos.distanceToSqr(packet.x(), packet.y(), packet.z()) > 32 * 32) return Match.NONE;
            boolean mine = player.isLocalPlayer();
            boolean hidden = false;
            // Local tools have an actual block-break event. A swing alone is ambiguous.
            if (!mine && hand != null && (hand.trigger() == CHOP || hand.trigger() == HARVEST)
                    && player.isSwinging() && hand.matches(packet.particle())) {
                Vec3 eye = player.getEyePosition();
                if (RuneGeometry.nearTrail(eye, eye.add(player.getLookAngle().scale(5.5)),
                        packet.x(), packet.y(), packet.z())) {
                    if (!weapon.stillWornBy(player) || !settings.hides(mine, keyFor(hand), hand.id())) return Match.KEEP;
                    hidden = true;
                }
            }
            if (ambiguousDust) return hidden ? Match.HIDE : Match.NONE;
            // Several pieces can emit the same vanilla particle. A visible candidate always wins.
            // Entity.oldPosition() allocates a Vec3 on each call. These are the same three coordinates.
            if (footTrace != null && feet != RuneEffect.RAINBOW_CARPET
                    && (RuneGeometry.armor(feet, pos, player.xOld, player.yOld, player.zOld, packet) || footTrace.matches(packet, mine))) {
                boolean current = mine ? boots.matchesStack(localArmor.boots.current(player)) : boots.stillWornBy(player);
                if (!current || !settings.hides(mine, boots.key(), feet.id())) return Match.KEEP;
                hidden = true;
            }
            if (chestTrace != null && (RuneGeometry.armor(chest, pos, player.xOld, player.yOld, player.zOld, packet) || chestTrace.matches(packet, mine))) {
                boolean current = mine ? chestplate.matchesStack(localArmor.chest.current(player))
                        && chestGeneration == localArmor.chest.generation : chestplate.stillWornBy(player);
                if (!current || !settings.hides(mine, chestplate.key(), chest.id())) return Match.KEEP;
                hidden = true;
            }
            if (headTrace != null && (RuneGeometry.armor(head, pos, player.xOld, player.yOld, player.zOld, packet) || headTrace.matches(packet, mine))) {
                boolean current = mine ? helmet.matchesStack(localArmor.helmet.current(player))
                        && helmetGeneration == localArmor.helmet.generation : helmet.stillWornBy(player);
                if (!current || !settings.hides(mine, helmet.key(), head.id())) return Match.KEEP;
                hidden = true;
            }
            return hidden ? Match.HIDE : Match.NONE;
        }
    }

    private record Trail(AbstractArrow arrow, RuneRule effect, boolean self, String key, ProjectileTrail path) {
        boolean update(int tick) {
            if (arrow.isRemoved() || arrow.tickCount > 100
                    || arrow.tickCount > 1 && arrow.getDeltaMovement().lengthSqr() < 1e-6) return !path.expired(tick);
            path.sample(arrow.oldPosition(), arrow.position(), tick);
            return true;
        }
    }
    private record LocalTrail(AbstractArrow arrow, String look, String key, boolean runed) {}
    private record Kill(Vec3 point, RuneRule effect, boolean self, String key, Player killer, int expires) {}
    private record ModelOwner(RuneRule rule, Vec3 position, boolean self, String key, int tick) {
        boolean expired(int now) {
            return now - tick > (rule == RuneEffect.SNOWRIDER ? 60 : rule == RuneEffect.FLOWING_FALL ? 32 : 3);
        }
        boolean stillAt(Vec3 at) {
            return rule == RuneEffect.SNOWRIDER ? RuneGeometry.risingSnowflake(position, at)
                    : position.distanceToSqr(at) <= 0.25;
        }
    }

    private void trackArrow(AbstractArrow arrow) {
        Entity owner = arrow.getOwner();
        if (owner == null) {
            // Older server protocols can omit the shooter. Only a unique nearby bow qualifies.
            for (Gear worn : gear.values()) {
                if (!worn.weapon.available(RunePart.BOW) && (worn.hand == null || worn.hand.trigger() != ARROW)) continue;
                if (worn.player.getEyePosition().distanceToSqr(arrow.position()) > 2.25) continue;
                if (owner != null) return;
                owner = worn.player;
            }
        }
        Gear shooter = gear.get(owner);
        if (shooter == null) return;
        RuneRule rune = shooter.weapon.read(shooter.player.getMainHandItem());
        if (owner == self) {
            String look = shooter.weapon.look(RunePart.BOW, settings);
            if (!"off".equals(look) && localTrails.size() < 48)
                localTrails.add(new LocalTrail(arrow, look, shooter.weapon.key(), shooter.weapon.runed()));
        }
        // An overridden real rune must still be tracked by the server-effect filter.
        if (rune == null || rune.trigger() != ARROW) return;
        if (trails.size() >= 128) trails.removeFirst();
        trails.add(new Trail(arrow, rune, shooter.player.isLocalPlayer(), shooter.weapon.key(), new ProjectileTrail()));
    }

    // Servers can render a thrown axe as a display or equipment on an invisible stand.
    // Wait for equipment metadata, then require a unique matching wielder at the launch point.
    private void trackAxe(Entity carrier) {
        if (axes.size() >= 48) return;
        Gear candidate = null;
        for (var worn : gear.values()) {
            if (worn.player.getEyePosition().distanceToSqr(carrier.position()) > 5.0) continue;
            if (worn.player == self) worn.hand = worn.weapon.read(self.getMainHandItem());
            if (!(worn.hand != null && worn.hand.trigger() == CHOP)
                    && !(worn.player == self && !"off".equals(worn.weapon.look(RunePart.AXE, settings)))) continue;
            if (candidate != null) return;
            candidate = worn;
        }
        if (candidate != null) axes.add(new FlyingAxe(carrier, candidate));
    }

    private final class FlyingAxe {
        final Entity carrier;
        final Player owner;
        final RuneRule rune;
        final String look;
        final String key;
        final boolean runed;
        final ItemStack held;
        final int start = tick;
        final ProjectileTrail path = new ProjectileTrail();
        boolean confirmed;
        int flightAge;

        FlyingAxe(Entity carrier, Gear candidate) {
            this.carrier = carrier;
            owner = candidate.player;
            rune = candidate.hand;
            held = owner.getMainHandItem().copy();
            key = candidate.weapon.key();
            runed = candidate.weapon.runed();
            look = owner == self ? candidate.weapon.look(RunePart.AXE, settings) : "off";
        }

        boolean update() {
            if (carrier.isRemoved() || owner.isRemoved() || tick - start > 35) return confirmed && !path.expired(tick);
            if (!confirmed) {
                if (tick - start > 4) return false;
                if (carrier instanceof Display.ItemDisplay display) confirmed = matchesAxe(display.getSlot(0).get());
                else if (carrier instanceof ArmorStand stand && stand.isInvisible()) {
                    confirmed = matchesAxe(stand.getMainHandItem()) || matchesAxe(stand.getItemBySlot(EquipmentSlot.HEAD));
                }
            }
            if (confirmed) path.sample(carrier.oldPosition(), carrier.position(), tick);
            if (confirmed && !"off".equals(look) && (!runed || settings.hidesOwn(key)) && look.equals(settings.selected(RunePart.AXE, key))
                    && !local.previewing() && owner.isAlive() && !owner.isInvisible()
                    && carrier.position().distanceToSqr(carrier.oldPosition()) > 0.012) {
                local.axe(look, carrier.oldPosition(), carrier.position(), flightAge++);
            }
            return true;
        }

        private boolean matchesAxe(ItemStack stack) {
            return !stack.isEmpty() && stack.is(ItemTags.AXES) && stack.is(held.getItem());
        }

        boolean near(double x, double y, double z) {
            return confirmed && path.near(carrier, tick, x, y, z);
        }
    }

    private static InteractionResult useWeapon(Player player, Level level, InteractionHand hand) {
        if (session != null && level == session.level && player == session.self && hand == InteractionHand.MAIN_HAND
                && player.isAlive() && !player.isSpectator() && !session.local.previewing() && session.settings.hasLooks()) {
            Hit hit = session.snapshot(player, 20, false);
            if (hit == null || "off".equals(hit.look)) session.impact.cancelUse();
            else {
                var slot = session.gear.get(player).weapon;
                var kind = slot.witherBlade() ? WeaponCombat.Kind.BLADE
                        : slot.part() == RunePart.BOW ? WeaponCombat.Kind.BOW : WeaponCombat.Kind.SPELL;
                session.impact.use(hit, kind, null, session.tick);
            }
        }
        return InteractionResult.PASS;
    }

    public static void weaponReleased(Player player) {
        useWeapon(player, player.level(), player.getUsedItemHand());
    }

    public static void shortbowAttack(Minecraft client) {
        if (session == null || session.self != client.player || session.level != client.level
                || client.player == null || !session.settings.hasLooks() || session.local.previewing()) return;
        var gear = session.gear.get(client.player);
        if (gear == null) return;
        gear.weapon.read(client.player.getMainHandItem());
        String id = gear.weapon.equipmentId();
        if (gear.weapon.part() == RunePart.BOW && (id.equals("TERMINATOR") || id.endsWith("_SHORTBOW")))
            useWeapon(client.player, client.level, InteractionHand.MAIN_HAND);
    }

    public static void unownedArrow(ClientLevel level, net.minecraft.network.protocol.game.ClientboundAddEntityPacket packet) {
        if (session == null || session.level != level || session.self != Minecraft.getInstance().player
                || packet.getData() != 0 || !session.impact.active() || session.local.previewing()) return;
        var shot = level.getEntity(packet.getId());
        if ((shot instanceof Arrow || shot instanceof SpectralArrow) && shot.getUUID().equals(packet.getUUID()))
            session.impact.anonymousArrow((AbstractArrow)shot, session.tick);
    }

    static RuneClip.ImpactSample impactSample(Player target, int frame) {
        if (session == null || session.self != target) return null;
        var gear = session.gear.get(target);
        if (gear == null) return null;
        var i = session.impact;
        var slot = gear.weapon;
        if (!i.active() && !slot.combatWeapon()) return null;
        return new RuneClip.ImpactSample(frame, slot.witherBlade(), !slot.weaponKey().isEmpty(),
                !"off".equals(slot.look(RunePart.WEAPON, session.settings)),
                i.uses, i.confirmed, i.hurt, i.died, i.removed, i.played, i.launched, i.attributed, i.vetoes,
                i.bowUses, i.anonymousArrows, i.matchedArrows);
    }

    static Component carpetStatus() {
        if (session == null) return null;
        var b = session.localArmor.boots;
        if (!b.carpet() && b.completeRows() == 0) return null;
        String state = !b.carpet() ? "missing" : b.bridged() ? "masked" : "known";
        return Component.translatable("translex.runes.carpet_status",
                Component.translatable("translex.runes.carpet." + state), b.completeRows(), b.corrections(),
                b.offPath(), b.ambiguous());
    }

    static Component impactStatus() {
        if (session == null) return null;
        var i = session.impact;
        if (i.uses == 0 && i.attributed == 0 && i.launched == 0) return null;
        return Component.translatable("translex.runes.impact", i.uses, i.launched, i.attributed, i.played, i.vetoes);
    }

    public static boolean watchingImpact(ClientLevel level) {
        return session != null && session.level == level && (session.impact.active() || !session.hits.isEmpty());
    }

    public static void impactMessage(ClientLevel level, Component line, boolean overlay) {
        if (watchingImpact(level)) session.impact.message(line, overlay, session.tick);
    }

    public static void onHurt(ClientLevel level, int id) {
        if (session != null && session.level == level && session.impact.active()
                && level.getEntity(id) instanceof LivingEntity mob && !session.blocked.containsKey(mob))
            session.impact.damage(mob, session.tick);
    }

    public static void onRemoval(ClientLevel level, Entity entity) {
        if (!watchingImpact(level) || !(entity instanceof LivingEntity mob)) return;
        if (mob.isDeadOrDying()) onDeath(level, mob);
        else if (!session.blocked.containsKey(mob)) session.impact.removal(mob, session.tick);
    }

    private Hit snapshot(Player player, int life, boolean direct) {
        Gear gear = this.gear.get(player);
        if (gear == null) return null;
        RuneRule rule = gear.weapon.read(player.getMainHandItem());
        if (rule != null && rule.trigger() != KILL) rule = null;
        String look = player == self ? gear.weapon.look(RunePart.WEAPON, settings) : "off";
        return new Hit(player, rule, look, gear.weapon.weaponKey(), tick + life, direct);
    }

    private void rememberHit(LivingEntity victim, Player player, int life) {
        if (victim instanceof ArmorStand || victim instanceof Player || hits.size() >= 128 && !hits.containsKey(victim)) return;
        Hit attack = snapshot(player, life, true);
        if (attack == null) return;
        // A swing identifies the weapon, not the killer. Never overwrite a confirmed source with a click.
        Hit old = hits.get(victim);
        if (old == null || old.direct || old.expires < tick) hits.put(victim, attack);
        if (!"off".equals(attack.look)) impact.use(attack, WeaponCombat.Kind.MELEE, victim, tick);
    }

    private static Entity attacker(LivingEntity mob) {
        var damage = mob.getLastDamageSource(3);
        if (damage == null) return null;
        Entity source = damage.getEntity();
        if (damage.getDirectEntity() instanceof Projectile projectile && (source == null || source == projectile))
            return projectile.getOwner();
        return source;
    }

    private void veto(LivingEntity mob) {
        boolean pending = impact.reject(mob);
        if (hits.remove(mob) != null || pending) impact.vetoes++;
        else if (!weaponSelected && !impact.active()) return;
        if (blocked.size() < 128 || blocked.containsKey(mob)) blocked.put(mob, tick + 12);
        else pauseInferenceUntil = tick + 12;
    }

    public static void onDamage(ClientLevel level, ClientboundDamageEventPacket packet) {
        if (session == null || session.level != level || !(level.getEntity(packet.entityId()) instanceof LivingEntity mob)
                || mob instanceof ArmorStand || mob instanceof Player || session.deaths.containsKey(mob)) return;
        session.damage(mob, packet);
    }

    private void damage(LivingEntity mob, ClientboundDamageEventPacket packet) {
        int cause = packet.sourceCauseId(), direct = packet.sourceDirectId();
        Entity dealer = cause == -1 ? null : level.getEntity(cause);
        Entity instrument = direct == -1 ? null : direct == cause ? dealer : level.getEntity(direct);
        // The vanilla damage source loses unknown entity IDs and can discard both IDs when a position
        // is supplied. Never interpret an unresolved attacker as a source-less personal skill.
        Hit shot = direct != -1 && direct != cause && (dealer == self || cause == -1)
                ? impact.projectile(direct, instrument, tick, dealer == self) : null;
        boolean arrow = packet.sourceType().is(DamageTypes.ARROW);
        if (arrow && shot == null && (cause == -1 || cause == direct && instrument instanceof AbstractArrow)
                && (instrument == null || instrument instanceof AbstractArrow p && p.getOwner() == null)) {
            hits.remove(mob);
            if (blocked.containsKey(mob) || !impact.arrowDamage(mob, direct, instrument, tick)) veto(mob);
            return;
        }
        if (cause != -1 && dealer == null || direct != -1 && instrument == null && shot == null) {
            veto(mob);
            return;
        }
        if (instrument instanceof Player && dealer != null && instrument != dealer) { veto(mob); return; }
        if (instrument instanceof Projectile projectile) {
            var owner = projectile.getOwner();
            if (owner != null && dealer != null && owner != dealer) { veto(mob); return; }
            if (dealer == null) dealer = owner;
        } else if (dealer == null && instrument instanceof Player player) dealer = player;
        if (dealer == null && shot != null) dealer = shot.player();
        if (dealer instanceof Player player) {
            Hit earlier = hits.get(mob);
            if (player != self) veto(mob);
            else {
                blocked.remove(mob);
                impact.reject(mob);
            }
            if (hits.size() >= 128 && !hits.containsKey(mob)) return;
            Hit saved = null;
            if (player == self) {
                if (packet.sourceType().is(DamageTypes.THORNS)) { veto(mob); return; }
                if ((direct == -1 || direct == cause) && (arrow
                        || packet.sourceType().is(DamageTypes.TRIDENT) || packet.sourceType().is(DamageTypes.THROWN))) {
                    shot = impact.ownedProjectile(mob, tick, arrow);
                    if (shot == null) { veto(mob); return; }
                }
                if (shot != null) saved = shot;
                else if (instrument instanceof Projectile || direct != -1 && instrument == null) {
                    // A projectile without a trusted launch snapshot cannot borrow the new hotbar item.
                    veto(mob);
                    return;
                } else if (earlier != null && earlier.direct && earlier.expires >= tick) saved = earlier;
                else if (!packet.sourceType().is(DamageTypes.PLAYER_ATTACK)) saved = impact.ownedHit(mob, tick);
            }
            Hit confirmed = saved == null ? snapshot(player, 4, false)
                    : new Hit(player, saved.rune, saved.look, saved.key, tick + 4, false);
            if (confirmed != null) hits.put(mob, confirmed);
            return;
        }
        if (cause != -1 || direct != -1 || !(packet.sourceType().is(DamageTypes.GENERIC)
                || packet.sourceType().is(DamageTypes.MAGIC) || packet.sourceType().is(DamageTypes.INDIRECT_MAGIC)
                || packet.sourceType().is(DamageTypes.EXPLOSION) || packet.sourceType().is(DamageTypes.PLAYER_EXPLOSION))) {
            veto(mob);
            return;
        }
        hits.remove(mob);
        if (impact.active() && !blocked.containsKey(mob)) impact.damage(mob, tick);
    }

    public static void onDeath(ClientLevel level, Entity victim) {
        if (session == null || session.level != level || !(victim instanceof LivingEntity mob)
                || mob instanceof Player || mob instanceof ArmorStand || session.deaths.containsKey(mob)) return;
        Hit hit = session.hits.get(mob);
        if (hit != null && (hit.direct || hit.expires < session.tick)) hit = null;
        if (session.blocked.containsKey(mob)) {
            if (hit != null && hit.player != session.self) session.finishKill(mob, hit, false);
            return;
        }
        if (hit == null) {
            Entity killer = attacker(mob);
            if (killer != null && !(killer instanceof Player)) return;
            if (killer instanceof Player player) hit = session.snapshot(player, 0, false);
            else if (session.impact.active() && session.tick > session.pauseInferenceUntil)
                session.impact.death(mob, session.tick);
        }
        if (hit != null) session.finishKill(mob, hit, false);
    }

    private void impactKill(LivingEntity mob, Hit hit) {
        Hit previous = hits.get(mob);
        Entity dealer = attacker(mob);
        if (deaths.containsKey(mob) || blocked.containsKey(mob) || tick <= pauseInferenceUntil
                || dealer != null && dealer != self || previous != null && previous.player != self
                || !hit.look.equals(settings.selected(RunePart.WEAPON, hit.key))) return;
        finishKill(mob, hit, true);
    }

    private void finishKill(LivingEntity mob, Hit hit, boolean inferred) {
        if (deaths.size() >= 128) deaths.clear();
        deaths.put(mob, tick + 40);
        RuneRecording.cue(hit.player, RunePart.WEAPON, mob.getBoundingBox().getCenter());
        RuneRule rune = hit.rune;
        if (hit.player == self && self.isAlive() && !self.isSpectator() && !"off".equals(hit.look) && !local.previewing()
                && hit.look.equals(settings.selected(RunePart.WEAPON, hit.key))
                && (rune == null || settings.hidesOwn(hit.key))) {
            local.kill(hit.look, mob.getBoundingBox().getCenter());
            if (inferred) impact.played++;
            else impact.attributed++;
        }
        // An inferred kill is local-only. It never authorizes hiding a server effect.
        if (inferred || rune == null || rune.trigger() != KILL) return;
        if (kills.size() >= 48) kills.removeFirst();
        int duration = rune == RuneEffect.SOULTWIST || rune == RuneEffect.SPIRIT ? 22 : 12;
        kills.add(new Kill(mob.getBoundingBox().getCenter(), rune, hit.player.isLocalPlayer(), hit.key, hit.player,
                tick + duration));
    }

    public static boolean hideParticle(ClientLevel level, ClientboundLevelParticlesPacket packet) {
        RuneRecording.observe(level, packet);
        boolean hidden = session != null && session.level == level && session.self == Minecraft.getInstance().player && session.filtering()
                && RuneGeometry.smallEffect(packet) && session.matches(packet);
        RuneInspection.observe(level, packet, hidden);
        RuneRecording.decision(packet, hidden);
        if (!hidden) return false;
        session.hiddenPackets++;
        return true;
    }

    public static void observeParticlePoint(ClientboundLevelParticlesPacket packet, double x, double y, double z,
                                            double vx, double vy, double vz) {
        RuneRecording.samplePoint(packet, x, y, z, vx, vy, vz);
    }

    /** Cache only which worn rules can emit this type. Ownership, UUIDs, positions and toggles stay live. */
    private List<Gear> candidates(ParticleOptions particle) {
        if (particle instanceof ItemParticleOption || particle instanceof BlockParticleOption) return wearers;
        var type = particle.getType();
        List<Gear> result = particleSources.get(type);
        if (result != null) return result;
        var found = new ArrayList<Gear>();
        for (var worn : wearers) if (worn.emits(type)) found.add(worn);
        particleSources.put(type, found);
        return found;
    }

    // A player can arrive or put on boots between the roster update and this row. Check
    // the endpoints against live positions. Read equipment only at overlapping centers.
    private boolean competingNow(long feet, ClientboundLevelParticlesPacket packet) {
        if (settings.hidesOther("RAINBOW_CARPET") || packet.particle() != net.minecraft.core.particles.ParticleTypes.END_ROD)
            return false;
        var players = level.players();
        for (int i = 0; i < players.size(); i++) {
            var other = players.get(i);
            if (other == self || other.isRemoved() || other.isSpectator()
                    || !localArmor.boots.overlaps(feet, other.position())) continue;
            var boots = other.getItemBySlot(EquipmentSlot.FEET);
            if (boots.isEmpty()) continue;
            if (nearbyBoots.read(boots) == RuneEffect.RAINBOW_CARPET || !nearbyBoots.runed()) {
                localArmor.boots.dispute(feet);
                return true;
            }
        }
        return false;
    }

    private boolean matches(ClientboundLevelParticlesPacket packet) {
        double x = packet.x(), y = packet.y(), z = packet.z();
        if (packet.particle() instanceof ItemParticleOption item) {
            RuneRule model = RuneModels.identify(item.getItem().get(DataComponents.ITEM_MODEL));
            if (model != null) return hideModel(model, new Vec3(x, y, z), null);
        }
        // An exact stripe at a recorded footstep is stronger evidence than a broad aura around
        // an unrelated snowflake. Still keep a stripe when two matching carpet wearers disagree.
        boolean matched = false;
        if ((!carpets.isEmpty() || localArmor.boots.carpet()) && RainbowCarpet.signature(packet)) {
            long feet = localArmor.boots.matchingFeet(self, packet);
            boolean exact = feet != 0;
            if (exact && (!settings.hidesOwn(localArmor.boots.key()) || localArmor.boots.contested(feet)
                    || competingNow(feet, packet))) {
                localArmor.boots.reject();
                return false;
            }
            for (int i = 0; i < carpets.size(); i++) {
                var worn = carpets.get(i);
                boolean mine = worn.player == self;
                // A UUID-bound local carpet has exact facing samples. Never retry a miss against
                // the looser radial test for remote players or a stale pre-swap Gear snapshot.
                if (mine && (exact || !worn.boots.key().isEmpty())) continue;
                if (worn.footTrace == null || !worn.footTrace.stripeAt(packet, mine || exact)) continue;
                boolean current = mine ? worn.boots.matchesStack(localArmor.boots.current(self)) : worn.boots.stillWornBy(worn.player);
                if (!current || !settings.hides(mine, worn.boots.key(), worn.feet.id())) {
                    localArmor.boots.reject();
                    return false;
                }
                matched = true;
            }
            if (exact) {
                localArmor.boots.countColumn(packet);
                return true;
            }
        }
        // An approximate remote stripe still has to compete with visible emitters of the same type.
        if (!modelOwners.isEmpty() && RuneEffect.SNOWRIDER.matches(packet.particle())) {
            for (var entry : modelOwners.entrySet()) {
                var info = entry.getValue();
                if (info.rule != RuneEffect.SNOWRIDER || entry.getKey().isRemoved()) continue;
                Vec3 at = entry.getKey().position();
                if (!info.stillAt(at) || at.distanceToSqr(x, y, z) > 1.25 * 1.25) continue;
                if (!settings.hides(info.self, info.key, info.rule.id())) return false;
                matched = true;
            }
        }
        var sources = candidates(packet.particle());
        boolean ambiguousDust = !sources.isEmpty() && RuneGeometry.ambiguousDust(packet);
        for (int i = 0; i < sources.size(); i++) {
            Gear worn = sources.get(i);
            Match decision = worn.match(packet, settings, ambiguousDust, localArmor);
            if (decision == Match.KEEP) return false;
            if (decision == Match.HIDE) matched = true;
        }
        for (int i = 0; i < trails.size(); i++) {
            Trail trail = trails.get(i);
            if (!trail.effect.matches(packet.particle()) || !trail.path.near(trail.arrow, tick, x, y, z)) continue;
            if (!settings.hides(trail.self, trail.key, trail.effect.id())) return false;
            matched = true;
        }
        for (int i = 0; i < axes.size(); i++) {
            var axe = axes.get(i);
            if (axe.rune == null || !axe.rune.matches(packet.particle()) || !axe.near(x, y, z)) continue;
            if (!settings.hides(axe.owner == self, axe.key, axe.rune.id())) return false;
            matched = true;
        }
        for (int i = 0; i < toolBreaks.size(); i++) {
            var event = toolBreaks.get(i);
            if (event.at.distanceToSqr(x, y, z) > .65 * .65 || !event.rule.matches(packet.particle())) continue;
            if (!settings.hidesOwn(event.key)) return false;
            matched = true;
        }
        for (int i = 0; i < kills.size(); i++) {
            Kill kill = kills.get(i);
            if (!kill.effect.matches(packet.particle()) || !RuneGeometry.nearDeathEffect(kill.effect, kill.point,
                    kill.killer.position().add(0, 1.08, 0), x, y, z)) continue;
            if (!settings.hides(kill.self, kill.key, kill.effect.id())) return false;
            matched = true;
        }
        return matched;
    }

    public static boolean hideSound(ClientLevel level, ClientboundSoundPacket packet) {
        if (session == null || session.level != level) return false;
        if (session.impact.active()) session.impact.sound(packet);
        if (session.kills.isEmpty()) return false;
        var id = packet.getSound().value().location();
        if (!id.getNamespace().equals("minecraft")) return false;
        boolean matched = false;
        for (Kill kill : session.kills) {
            if (!kill.effect.matchesSound(id.getPath())
                    || !RuneGeometry.nearKill(kill.point, packet.getX(), packet.getY(), packet.getZ())) continue;
            if (!session.settings.hides(kill.self, kill.key, kill.effect.id())) return false;
            matched = true;
        }
        if (matched) session.hiddenPackets++;
        return matched;
    }

    private boolean atKill(RuneEffect effect, Vec3 position) {
        boolean matched = false;
        for (Kill kill : kills) {
            if (kill.effect != effect || !RuneGeometry.nearKill(kill.point, position.x, position.y, position.z)) continue;
            if (!settings.hides(kill.self, kill.key, kill.effect.id())) return false;
            matched = true;
        }
        return matched;
    }

    public static boolean hideBlockEffect(ClientLevel level, ClientboundLevelEventPacket packet) {
        if (session == null || session.level != level || session.kills.isEmpty() || packet.isGlobalEvent()) return false;
        if (packet.getType() != LevelEvent.PARTICLES_DESTROY_BLOCK
                && packet.getType() != LevelEvent.PARTICLES_AND_SOUND_DESTROY_BLOCK) return false;
        var block = Block.stateById(packet.getData()).getBlock();
        if (block != Blocks.REDSTONE_BLOCK && block != Blocks.SNOW_BLOCK) return false;
        if (level.getBlockState(packet.getPos()).is(block)) return false;
        var rune = block == Blocks.REDSTONE_BLOCK ? RuneEffect.BLOOD_2 : RuneEffect.SNOW;
        if (!session.atKill(rune, Vec3.atCenterOf(packet.getPos()))) return false;
        session.hiddenPackets++;
        return true;
    }

    public static boolean hideLightning(LightningBolt bolt) {
        return session != null && session.level == bolt.level() && session.atKill(RuneEffect.LIGHTNING, bolt.position());
    }

    public static boolean hideEntity(Entity entity) {
        if (session == null || !session.filtering() || session.level != entity.level()) return false;
        if (entity instanceof LightningBolt bolt) {
            if (!hideLightning(bolt)) return false;
        } else {
            if (!(entity instanceof Display.ItemDisplay || entity instanceof ItemEntity
                    || entity instanceof ArmorStand stand && stand.isInvisible())) return false;
            RuneRule model = RuneModels.identify(RuneModels.model(entity));
            if (model != null) {
                if (!session.hideModel(model, entity.position(), entity)) return false;
            } else if (!session.hideDecoration(entity)) return false;
        }
        if (session.countedModels.add(entity)) session.hiddenModels++;
        return true;
    }

    private boolean hideDecoration(Entity carrier) {
        var item = RuneModels.decorativeItem(carrier);
        if (item == null) return false;
        var at = carrier.position();
        boolean matched = false;
        for (Gear worn : wearers) {
            // Require the armor's actual rune and a close body/foot position, not just any nearby flower or gold.
            if (worn.chest instanceof RuneEffect rune && rune.matchesMaterial(item)
                    && (rune == RuneEffect.BLOOMING || rune == RuneEffect.GRAND_LEAFING || rune == RuneEffect.PRANCING_PUMPKIN)
                    && worn.chestTrace != null && worn.chestTrace.nearDecoration(at, false)) {
                if (!settings.hides(worn.player == self, worn.chestplate.key(), rune.id())) return false;
                matched = true;
            }
            if (worn.feet instanceof RuneEffect rune && rune.matchesMaterial(item) && worn.footTrace != null
                    && worn.footTrace.nearDecoration(at, true)) {
                if (!settings.hides(worn.player == self, worn.boots.key(), rune.id())) return false;
                matched = true;
            }
        }
        for (var trail : trails) {
            if (!(trail.effect instanceof RuneEffect rune) || !rune.matchesMaterial(item)
                    || !trail.path.near(trail.arrow, tick, at.x, at.y, at.z)) continue;
            if (!settings.hides(trail.self, trail.key, rune.id())) return false;
            matched = true;
        }
        for (var kill : kills) {
            if (!(kill.effect instanceof RuneEffect rune) || !rune.matchesMaterial(item)
                    || !RuneGeometry.nearKill(kill.point, at.x, at.y, at.z)) continue;
            if (!settings.hides(kill.self, kill.key, rune.id())) return false;
            matched = true;
        }
        return matched;
    }

    private boolean hideModel(RuneRule model, Vec3 at, Entity carrier) {
        Gear ownGear = gear.get(self);
        var slot = switch (model.trigger()) {
            case HEAD -> localArmor.helmet;
            case CHEST -> localArmor.chest;
            case FEET -> localArmor.boots;
            default -> null;
        };
        String key;
        if (slot == null) key = ownGear == null ? "" : ownGear.keyFor(model);
        else {
            // A model may first appear between an equipment packet and the next gear refresh.
            slot.current(self);
            key = slot.original.equals(model.id()) ? slot.key : "";
        }
        if (carrier != null) {
            Player player = RuneFocus.attachedTo(carrier);
            if (player != null) {
                if (model == RuneEffect.SNOWRIDER || model == RuneEffect.FLOWING_FALL)
                    modelOwners.put(carrier, new ModelOwner(model, at, player.isLocalPlayer(), key, tick));
                return settings.hides(player.isLocalPlayer(), key, model.id());
            }
            var recent = modelOwners.get(carrier);
            if (recent != null && recent.rule == model && recent.stillAt(at)) {
                return settings.hides(recent.self, recent.key, model.id());
            }
            if (recent != null) modelOwners.remove(carrier);
        }
        boolean distinctive = model == RuneEffect.SNOWRIDER || model == RuneEffect.FLOWING_FALL || !(model instanceof RuneEffect);
        boolean hideBoth = distinctive && settings.own() && settings.hidesOther(model.id());
        if (hideBoth && (carrier == null || model != RuneEffect.SNOWRIDER)) return true;

        Boolean owner = null;
        if (model.trigger() == KILL) {
            for (Kill kill : kills) {
                if (kill.effect != model || !RuneGeometry.nearKill(kill.point, at.x, at.y, at.z)) continue;
                if (owner != null && (owner != kill.self || (kill.self && !key.equals(kill.key)
                        && settings.hidesOwn(key) != settings.hidesOwn(kill.key)))) return false;
                owner = kill.self;
                key = kill.key;
            }
        } else if (model.trigger() == ARROW) {
            for (Trail trail : trails) {
                if (trail.effect != model || !trail.path.near(trail.arrow, tick, at.x, at.y, at.z)) continue;
                if (owner != null && (owner != trail.self || (trail.self && !key.equals(trail.key)
                        && settings.hidesOwn(key) != settings.hidesOwn(trail.key)))) return false;
                owner = trail.self;
                key = trail.key;
            }
        } else {
            owner = wearerOf(model, at, distinctive);
        }
        if (owner == null) return hideBoth;
        if (carrier != null) modelOwners.put(carrier, new ModelOwner(model, at, owner, key, tick));
        return settings.hides(owner, key, model.id());
    }

    private Boolean wearerOf(RuneRule model, Vec3 at, boolean distinctive) {
        double mine = Double.POSITIVE_INFINITY, theirs = Double.POSITIVE_INFINITY;
        for (Gear worn : wearers) {
            if (worn.chest != model && worn.feet != model && worn.head != model && worn.hand != model) continue;
            Player player = worn.player;
            if (player.isRemoved()) continue;
            double d = RuneGeometry.modelDistance(player.position(), player.oldPosition(), at);
            ArmorTrail history = model == worn.feet ? worn.footTrace : model == worn.chest ? worn.chestTrace
                    : model == worn.head ? worn.headTrace : null;
            if (history != null) d = history.modelDistance(at, d);
            if (player == self) mine = d;
            else theirs = Math.min(theirs, d);
        }
        // A dedicated model without a vehicle can belong to a nearby player whose armor
        // metadata is missing. Do not assign it to the only known wearer by elimination.
        if (distinctive) {
            boolean fallback = Math.min(mine, theirs) > RuneGeometry.MODEL_RADIUS_SQ;
            Boolean known = RuneGeometry.modelOwner(mine, theirs);
            if (!fallback && known == null) return null;
            for (Player player : level.players()) {
                if (player.isSpectator() || player.isRemoved()) continue;
                if (!fallback) {
                    var worn = gear.get(player);
                    if (worn == null) continue;
                    RuneSlot slot = switch (model.trigger()) {
                        case HEAD -> worn.helmet;
                        case CHEST -> worn.chestplate;
                        case FEET -> worn.boots;
                        default -> null;
                    };
                    if (slot == null || !slot.key().isEmpty() || slot.runed()) continue;
                }
                double d = RuneGeometry.modelDistance(player.position(), player.oldPosition(), at);
                if (player == self) mine = Math.min(mine, d);
                else theirs = Math.min(theirs, d);
            }
            if (!fallback && RuneGeometry.modelOwner(mine, theirs) != known) return null;
        }
        return RuneGeometry.modelOwner(mine, theirs);
    }

    public static boolean active() { return session != null; }
    private boolean filtering() { return settings.filtering(); }
    public static int wearers() { return session == null ? 0 : session.wearers.size(); }
    public static long hiddenPackets() { return session == null ? 0 : session.hiddenPackets; }
    public static long hiddenModels() { return session == null ? 0 : session.hiddenModels; }
}
