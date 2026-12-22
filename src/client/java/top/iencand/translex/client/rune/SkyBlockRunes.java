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
import net.minecraft.world.item.Item;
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
    private final ArrayList<Gear> materialWearers = new ArrayList<>();
    private final ArrayList<Gear> carpets = new ArrayList<>();
    private final DecorationTracker decorations = new DecorationTracker();
    private boolean hasBlockDecorations, hasMaterialDecorations, hasSkullAxes, hasSnowriderModels;
    private int wearerStamp;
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
                if (isTargetable(target)) session.rememberHit((LivingEntity) target, player, 12);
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
                if (rune instanceof RuneEffect e) {
                    if (e.hasMaterial()) session.hasMaterialDecorations = true;
                    if (e.usesBlockCarrier()) session.hasBlockDecorations = true;
                }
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
            decorations.clear();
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
        materialWearers.clear();
        carpets.clear();
        hasBlockDecorations = false;
        hasMaterialDecorations = false;
        hasSkullAxes = false;
        hasSnowriderModels = false;
        decorations.tick(tick);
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
        if (changed || previousCount != wearers.size()) {
            particleSources.clear();
            wearerStamp++;
        }
        gear.values().removeIf(worn -> worn.seen != tick);
        trails.removeIf(trail -> !trail.update(tick));
        kills.removeIf(kill -> tick >= kill.expires);
        if (!toolBreaks.isEmpty()) toolBreaks.removeIf(event -> tick - event.tick > 3);
        modelOwners.entrySet().removeIf(entry -> entry.getKey().isRemoved() || entry.getValue().expired(tick));
        countedModels.removeIf(Entity::isRemoved);
        localTick();
        refreshFeatureFlags();
    }

    private void refreshFeatureFlags() {
        for (int i = 0; i < trails.size(); i++) {
            if (trails.get(i).effect instanceof RuneEffect e) {
                if (e.hasMaterial()) hasMaterialDecorations = true;
                if (e.usesBlockCarrier()) hasBlockDecorations = true;
            }
        }
        for (int i = 0; i < kills.size(); i++) {
            if (kills.get(i).effect instanceof RuneEffect e) {
                if (e.hasMaterial()) hasMaterialDecorations = true;
                if (e.usesBlockCarrier()) hasBlockDecorations = true;
            }
        }
        for (int i = 0; i < toolBreaks.size(); i++) {
            if (toolBreaks.get(i).rule instanceof RuneEffect e) {
                if (e.hasMaterial()) hasMaterialDecorations = true;
                if (e.usesBlockCarrier()) hasBlockDecorations = true;
            }
        }
        for (int i = 0; i < axes.size(); i++) {
            var r = axes.get(i).rune;
            if (r instanceof RuneEffect e) {
                if (e.hasMaterial()) hasMaterialDecorations = true;
                if (e.usesBlockCarrier()) hasBlockDecorations = true;
                if (e == RuneEffect.AXE_SOUL_SLICE) hasSkullAxes = true;
            }
        }
        for (var info : modelOwners.values()) {
            if (info.rule == RuneEffect.SNOWRIDER) {
                hasSnowriderModels = true;
                break;
            }
        }
    }

    private boolean refreshWearer(Player player, ItemStack boots) {
        Gear worn = gear.computeIfAbsent(player, Gear::new);
        boolean changed = worn.update(tick, boots, player == self ? localArmor : null);
        if (worn.hasMaterial()) {
            materialWearers.add(worn);
            hasMaterialDecorations = true;
        }
        if (worn.usesBlockCarrier()) hasBlockDecorations = true;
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
        double boundMinX, boundMaxX, boundMinZ, boundMaxZ, boundPad;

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
            // 维护联合水平包围盒，粒子筛选先做 O(1) 寄存器比较，直接跳过远处玩家。
            boundPad = hand != null && (hand.trigger() == CHOP || hand.trigger() == HARVEST) ? 6.0 : 1.7;
            double minX = at.x, maxX = at.x, minZ = at.z, maxZ = at.z;
            if (at.distanceToSqr(player.xOld, player.yOld, player.zOld) <= 9.0) {
                minX = Math.min(minX, player.xOld); maxX = Math.max(maxX, player.xOld);
                minZ = Math.min(minZ, player.zOld); maxZ = Math.max(maxZ, player.zOld);
            }
            if (footTrace != null) {
                minX = Math.min(minX, footTrace.minX()); maxX = Math.max(maxX, footTrace.maxX());
                minZ = Math.min(minZ, footTrace.minZ()); maxZ = Math.max(maxZ, footTrace.maxZ());
            }
            if (chestTrace != null) {
                minX = Math.min(minX, chestTrace.minX()); maxX = Math.max(maxX, chestTrace.maxX());
                minZ = Math.min(minZ, chestTrace.minZ()); maxZ = Math.max(maxZ, chestTrace.maxZ());
            }
            if (headTrace != null) {
                minX = Math.min(minX, headTrace.minX()); maxX = Math.max(maxX, headTrace.maxX());
                minZ = Math.min(minZ, headTrace.minZ()); maxZ = Math.max(maxZ, headTrace.maxZ());
            }
            boundMinX = minX - boundPad; boundMaxX = maxX + boundPad;
            boundMinZ = minZ - boundPad; boundMaxZ = maxZ + boundPad;
            return head != oldHead || chest != oldChest || feet != oldFeet || hand != oldHand;
        }

        boolean hasMaterial() {
            return head instanceof RuneEffect h && h.hasMaterial()
                    || chest instanceof RuneEffect c && c.hasMaterial()
                    || feet instanceof RuneEffect f && f.hasMaterial()
                    || hand instanceof RuneEffect w && w.hasMaterial();
        }

        boolean usesBlockCarrier() {
            return head instanceof RuneEffect h && h.usesBlockCarrier()
                    || chest instanceof RuneEffect c && c.usesBlockCarrier()
                    || feet instanceof RuneEffect f && f.usesBlockCarrier()
                    || hand instanceof RuneEffect w && w.usesBlockCarrier();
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
            double px = packet.x(), pz = packet.z();
            if ((px < boundMinX || px > boundMaxX || pz < boundMinZ || pz > boundMaxZ)
                    && (Math.abs(px - pos.x) > boundPad || Math.abs(pz - pos.z) > boundPad)) return Match.NONE;
            boolean mine = player.isLocalPlayer();
            boolean hidden = false;
            var particle = packet.particle();
            // Local tools have an actual block-break event. A swing alone is ambiguous.
            if (!mine && hand != null && (hand.trigger() == CHOP || hand.trigger() == HARVEST)
                    && player.isSwinging() && hand.matches(particle)) {
                Vec3 eye = player.getEyePosition();
                if (RuneGeometry.nearTrail(eye, eye.add(player.getLookAngle().scale(5.5)),
                        px, packet.y(), pz)) {
                    if (!weapon.stillWornBy(player) || !settings.hides(mine, keyFor(hand), hand.id())) return Match.KEEP;
                    hidden = true;
                }
            }
            if (ambiguousDust) return hidden ? Match.HIDE : Match.NONE;
            // Several pieces can emit the same vanilla particle. A visible candidate always wins.
            // 先校验粒子类型/色域一次，再测实时位置与历史脚印，消除重复 matches 调用。
            if (footTrace != null && feet != RuneEffect.RAINBOW_CARPET && feet.matches(particle)
                    && (RuneGeometry.armorNear(feet, pos, player.xOld, player.yOld, player.zOld, packet) || footTrace.matchesGeometry(packet))) {
                boolean current = mine ? boots.matchesStack(localArmor.boots.current(player)) : boots.stillWornBy(player);
                if (!current || !settings.hides(mine, boots.key(), feet.id())) return Match.KEEP;
                hidden = true;
            }
            if (chestTrace != null && chest.matches(particle)
                    && (RuneGeometry.armorNear(chest, pos, player.xOld, player.yOld, player.zOld, packet) || chestTrace.matchesGeometry(packet))) {
                boolean current = mine ? chestplate.matchesStack(localArmor.chest.current(player))
                        && chestGeneration == localArmor.chest.generation : chestplate.stillWornBy(player);
                if (!current || !settings.hides(mine, chestplate.key(), chest.id())) return Match.KEEP;
                hidden = true;
            }
            if (headTrace != null && head.matches(particle)
                    && (RuneGeometry.armorNear(head, pos, player.xOld, player.yOld, player.zOld, packet) || headTrace.matchesGeometry(packet))) {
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
        if (rune instanceof RuneEffect e) {
            if (e.hasMaterial()) hasMaterialDecorations = true;
            if (e.usesBlockCarrier()) hasBlockDecorations = true;
        }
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
        if (candidate != null) {
            axes.add(new FlyingAxe(carrier, candidate));
            if (candidate.hand instanceof RuneEffect e) {
                if (e.hasMaterial()) hasMaterialDecorations = true;
                if (e.usesBlockCarrier()) hasBlockDecorations = true;
                if (e == RuneEffect.AXE_SOUL_SLICE) hasSkullAxes = true;
            }
        }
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

    /** 可被武器击杀符文跟踪的目标：普通生物，以及 Hypixel 地牢人形 NPC（UUID version 2）。 */
    static boolean isTargetable(Entity entity) {
        if (!(entity instanceof LivingEntity mob) || mob instanceof ArmorStand) return false;
        if (mob instanceof Player player) return !player.isLocalPlayer() && player.getUUID().version() == 2;
        return true;
    }

    public static void shortbowAttack(Minecraft client) {
        if (session == null || session.self != client.player || session.level != client.level
                || client.player == null || !session.settings.hasLooks() || session.local.previewing()) return;
        var gear = session.gear.get(client.player);
        if (gear == null) return;
        gear.weapon.read(client.player.getMainHandItem());
        String id = gear.weapon.equipmentId();
        if (gear.weapon.part() == RunePart.BOW && (id.equals("TERMINATOR") || id.endsWith("_SHORTBOW"))) {
            useWeapon(client.player, client.level, InteractionHand.MAIN_HAND);
            return;
        }
        // 地牢 Mage Beam（法师左键光束）或左键被头顶隐身血条挡住时，不会触发对目标实体的 AttackEntityCallback。
        if (!gear.weapon.combatWeapon() || gear.weapon.part() == RunePart.BOW) return;
        boolean directMob = client.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                && isTargetable(hit.getEntity());
        if (directMob) return;
        Hit attack = session.snapshot(client.player, 12, true);
        if (attack != null && !"off".equals(attack.look)) {
            session.impact.use(attack, WeaponCombat.Kind.BEAM, null, session.tick);
        }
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
                && level.getEntity(id) instanceof LivingEntity mob && isTargetable(mob) && !session.blocked.containsKey(mob))
            session.impact.damage(mob, session.tick);
    }

    public static void onRemoval(ClientLevel level, Entity entity) {
        if (!watchingImpact(level) || !isTargetable(entity)) return;
        var mob = (LivingEntity) entity;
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
        if (!isTargetable(victim) || hits.size() >= 128 && !hits.containsKey(victim)) return;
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
        if (session == null || session.level != level) return;
        var entity = level.getEntity(packet.entityId());
        if (!isTargetable(entity) || session.deaths.containsKey(entity)) return;
        session.damage((LivingEntity) entity, packet);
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
                || packet.sourceType().is(DamageTypes.PLAYER_ATTACK)
                || packet.sourceType().is(DamageTypes.MAGIC) || packet.sourceType().is(DamageTypes.INDIRECT_MAGIC)
                || packet.sourceType().is(DamageTypes.EXPLOSION) || packet.sourceType().is(DamageTypes.PLAYER_EXPLOSION))) {
            veto(mob);
            return;
        }
        hits.remove(mob);
        if (impact.active() && !blocked.containsKey(mob)) impact.damage(mob, tick);
    }

    public static void onDeath(ClientLevel level, Entity victim) {
        if (session == null || session.level != level || !isTargetable(victim)
                || session.deaths.containsKey(victim)) return;
        var mob = (LivingEntity) victim;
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
        if (rune instanceof RuneEffect e) {
            if (e.hasMaterial()) hasMaterialDecorations = true;
            if (e.usesBlockCarrier()) hasBlockDecorations = true;
        }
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
        if (particle instanceof ItemParticleOption || particle instanceof BlockParticleOption) return materialWearers;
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
        if (hasSnowriderModels && !modelOwners.isEmpty() && RuneEffect.SNOWRIDER.matches(packet.particle())) {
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
        if (session == null || !session.filtering() || session.level != entity.level()
                || session.self != Minecraft.getInstance().player) return false;
        if (entity instanceof LightningBolt bolt) {
            if (!hideLightning(bolt)) return false;
            if (session.countedModels.add(entity)) session.hiddenModels++;
            return true;
        }
        boolean blockCarrier = entity instanceof Display.BlockDisplay
                || entity instanceof net.minecraft.world.entity.item.FallingBlockEntity;
        if (!(entity instanceof Display.ItemDisplay || entity instanceof ItemEntity
                || entity instanceof ArmorStand stand && stand.isInvisible()
                || session.hasBlockDecorations && blockCarrier)) return false;
        int stamp = session.entityCacheStamp();
        int flags = entityFlags(entity);
        Vec3 sample = entity instanceof Display ? DecorationTracker.point(entity) : null;
        double cx = sample == null ? entity.getX() : sample.x;
        double cy = sample == null ? entity.getY() : sample.y;
        double cz = sample == null ? entity.getZ() : sample.z;
        Boolean cached = session.decorations.cachedFrame(entity, session.tick, stamp, flags, cx, cy, cz);
        if (cached != null) {
            if (cached && session.countedModels.add(entity)) session.hiddenModels++;
            return cached;
        }
        boolean hidden;
        RuneRule model = blockCarrier ? null : RuneModels.identify(RuneModels.model(entity));
        if (model != null) {
            hidden = session.hideModel(model, entity.position(), entity);
        } else {
            hidden = session.hideDecoration(entity);
        }
        session.decorations.cacheFrame(entity, session.tick, stamp, flags, cx, cy, cz, hidden);
        if (hidden && session.countedModels.add(entity)) session.hiddenModels++;
        return hidden;
    }

    private static int entityFlags(Entity entity) {
        int flags = (entity.isNoGravity() ? 1 : 0)
                | (entity.onGround() ? 2 : 0)
                | (entity.isPassenger() ? 4 : 0)
                | (entity.hasCustomName() ? 8 : 0);
        if (entity instanceof ItemEntity item) {
            flags |= (item.hasPickUpDelay() ? 16 : 0) | (item.getOwner() != null ? 32 : 0);
            flags = flags * 31 + System.identityHashCode(item.getItem());
        } else if (entity instanceof ArmorStand stand) {
            flags |= (stand.isMarker() ? 16 : 0) | (stand.isSmall() ? 32 : 0);
        } else if (entity instanceof Display.ItemDisplay display) {
            flags = flags * 31 + System.identityHashCode(display.getSlot(0).get());
        }
        return flags;
    }

    private int entityCacheStamp() {
        int stamp = System.identityHashCode(settings);
        stamp = stamp * 31 + wearerStamp;
        stamp = stamp * 31 + localArmor.helmet.generation;
        stamp = stamp * 31 + localArmor.chest.generation;
        stamp = stamp * 31 + localArmor.boots.generation;
        stamp = stamp * 31 + System.identityHashCode(self.getItemBySlot(EquipmentSlot.HEAD));
        stamp = stamp * 31 + System.identityHashCode(self.getItemBySlot(EquipmentSlot.CHEST));
        stamp = stamp * 31 + System.identityHashCode(self.getItemBySlot(EquipmentSlot.FEET));
        stamp = stamp * 31 + (trails.size() << 16 ^ kills.size() << 8 ^ axes.size() << 4 ^ toolBreaks.size());
        return stamp;
    }

    private boolean stillCurrentArmor(Player player, RuneRule rule, int savedGeneration) {
        if (player == null || player.isRemoved() || player.isSpectator()) return false;
        Gear worn = gear.get(player);
        if (worn == null) return false;
        boolean mine = player == self;
        return switch (rule.trigger()) {
            case HEAD -> worn.head == rule && (mine
                    ? worn.helmet.matchesStack(localArmor.helmet.current(self)) && savedGeneration == localArmor.helmet.generation
                    : worn.helmet.stillWornBy(player));
            case CHEST -> worn.chest == rule && (mine
                    ? worn.chestplate.matchesStack(localArmor.chest.current(self)) && savedGeneration == localArmor.chest.generation
                    : worn.chestplate.stillWornBy(player));
            case FEET -> worn.feet == rule && (mine
                    ? worn.boots.matchesStack(localArmor.boots.current(self)) && savedGeneration == localArmor.boots.generation()
                    : worn.boots.stillWornBy(player));
            default -> false;
        };
    }

    private boolean hideDecoration(Entity carrier) {
        if (!hasMaterialDecorations && !hasSkullAxes) return false;
        Vec3 point = DecorationTracker.point(carrier);
        var remembered = decorations.rememberedOwner(carrier, point, tick);
        if (remembered != null) {
            if (!remembered.eventOwned() && !stillCurrentArmor(remembered.player(), remembered.rule(), remembered.generation())) {
                decorations.forgetOwner(carrier);
                return false;
            }
            return settings.hides(remembered.player() == self, remembered.key(), remembered.rule().id());
        }

        var attached = carrier.isPassenger() ? RuneFocus.attachedTo(carrier) : null;
        if (hasSkullAxes && !axes.isEmpty() && DecorationTracker.skullCarrier(carrier)) {
            Vec3 at = decorations.movingPoint(carrier, attached != null, false, tick);
            if (at != null) {
                Player owner = null;
                String key = "";
                for (int i = 0; i < axes.size(); i++) {
                    var axe = axes.get(i);
                    if (axe.rune != RuneEffect.AXE_SOUL_SLICE || !axe.near(at.x, at.y, at.z)) continue;
                    if (!settings.hides(axe.owner == self, axe.key, axe.rune.id())) return false;
                    owner = axe.owner;
                    key = axe.key;
                }
                if (owner != null) {
                    decorations.rememberOwner(carrier, owner, RuneEffect.AXE_SOUL_SLICE, key, 0, at, tick, true);
                    return true;
                }
            }
        }
        if (!hasMaterialDecorations) return false;
        Item item = DecorationTracker.item(carrier, hasBlockDecorations);
        if (item == null) return false;

        // 1. 瞬时事件载体（箭迹落金、击杀村民蛋/雪球、飞斧/砍伐飞散原木）
        if (!trails.isEmpty() || !kills.isEmpty() || !axes.isEmpty() || !toolBreaks.isEmpty()) {
            Vec3 eventAt = decorations.movingPoint(carrier, attached != null, true, tick);
            if (eventAt != null) {
                Player owner = null;
                RuneRule matchedRule = null;
                String key = "";
                for (int i = 0; i < trails.size(); i++) {
                    var trail = trails.get(i);
                    if (!(trail.effect instanceof RuneEffect rune) || !rune.matchesMaterial(item)
                            || !trail.path.near(trail.arrow, tick, eventAt.x, eventAt.y, eventAt.z)) continue;
                    if (!settings.hides(trail.self, trail.key, rune.id())) return false;
                    owner = trail.self ? self : null;
                    matchedRule = rune;
                    key = trail.key;
                }
                for (int i = 0; i < kills.size(); i++) {
                    var kill = kills.get(i);
                    if (!(kill.effect instanceof RuneEffect rune) || !rune.matchesMaterial(item)
                            || !RuneGeometry.nearKill(kill.point, eventAt.x, eventAt.y, eventAt.z)) continue;
                    if (!settings.hides(kill.self, kill.key, rune.id())) return false;
                    owner = kill.killer;
                    matchedRule = rune;
                    key = kill.key;
                }
                for (int i = 0; i < axes.size(); i++) {
                    var axe = axes.get(i);
                    if (!(axe.rune instanceof RuneEffect rune) || !rune.matchesMaterial(item)
                            || !axe.near(eventAt.x, eventAt.y, eventAt.z)) continue;
                    if (!settings.hides(axe.owner == self, axe.key, rune.id())) return false;
                    owner = axe.owner;
                    matchedRule = rune;
                    key = axe.key;
                }
                for (int i = 0; i < toolBreaks.size(); i++) {
                    var event = toolBreaks.get(i);
                    if (!(event.rule instanceof RuneEffect rune) || !rune.matchesMaterial(item)
                            || event.at.distanceToSqr(eventAt) > 1.8 * 1.8) continue;
                    if (!settings.hidesOwn(event.key)) return false;
                    owner = self;
                    matchedRule = rune;
                    key = event.key;
                }
                if (matchedRule != null) {
                    decorations.rememberOwner(carrier, owner, matchedRule, key, 0, eventAt, tick, true);
                    return true;
                }
            }
        }

        // 2. 护甲持续型载体（胸甲/靴子/头盔）：对 ItemEntity/FallingBlock 严格要求无重力，防误伤普通掉落物。
        if (materialWearers.isEmpty()) return false;
        Vec3 at = decorations.movingPoint(carrier, attached != null, false, tick);
        if (at == null) return false;
        Player owner = null;
        RuneRule matchedRule = null;
        String key = "";
        int gen = 0;
        for (int i = 0; i < materialWearers.size(); i++) {
            Gear worn = materialWearers.get(i);
            if (worn.player.isRemoved() || worn.player.isSpectator()) continue;
            boolean mine = worn.player == self;
            if (worn.chest instanceof RuneEffect rune && rune.matchesMaterial(item)
                    && matchesArmorPosition(worn, rune, worn.chestTrace, at, attached, false)) {
                boolean current = mine ? worn.chestplate.matchesStack(localArmor.chest.current(self))
                        && worn.chestGeneration == localArmor.chest.generation : worn.chestplate.stillWornBy(worn.player);
                if (!current || !settings.hides(mine, worn.chestplate.key(), rune.id())) return false;
                owner = worn.player;
                matchedRule = rune;
                key = worn.chestplate.key();
                gen = mine ? localArmor.chest.generation : 0;
            }
            if (worn.feet instanceof RuneEffect rune && rune.matchesMaterial(item)
                    && matchesArmorPosition(worn, rune, worn.footTrace, at, attached, true)) {
                boolean current = mine ? worn.boots.matchesStack(localArmor.boots.current(self))
                        : worn.boots.stillWornBy(worn.player);
                if (!current || !settings.hides(mine, worn.boots.key(), rune.id())) return false;
                owner = worn.player;
                matchedRule = rune;
                key = worn.boots.key();
                gen = mine ? localArmor.boots.generation() : 0;
            }
            if (worn.head instanceof RuneEffect rune && rune.matchesMaterial(item)
                    && matchesArmorPosition(worn, rune, worn.headTrace, at, attached, false)) {
                boolean current = mine ? worn.helmet.matchesStack(localArmor.helmet.current(self))
                        && worn.helmetGeneration == localArmor.helmet.generation : worn.helmet.stillWornBy(worn.player);
                if (!current || !settings.hides(mine, worn.helmet.key(), rune.id())) return false;
                owner = worn.player;
                matchedRule = rune;
                key = worn.helmet.key();
                gen = mine ? localArmor.helmet.generation : 0;
            }
        }
        if (matchedRule == null) return false;
        if (attached == null && contestedNearbyArmor(matchedRule, at)) return false;
        decorations.rememberOwner(carrier, owner, matchedRule, key, gen, at, tick, false);
        return true;
    }

    private static boolean matchesArmorPosition(Gear worn, RuneEffect rune, ArmorTrail trace, Vec3 at,
                                                Player attached, boolean boots) {
        if (attached != null) return attached == worn.player;
        if (DecorationTracker.nearArmor(worn.player.position(), at, rune)) return true;
        if (trace == null) return false;
        return rune == RuneEffect.BLOOMING ? trace.nearBloom(at) : trace.nearDecoration(at, boots);
    }

    /** 附近若存在同部位穿戴装备但元数据不明或未开启隐藏的玩家，保守放行防止误拦他人特效。 */
    private boolean contestedNearbyArmor(RuneRule rule, Vec3 at) {
        EquipmentSlot slot = switch (rule.trigger()) {
            case HEAD -> EquipmentSlot.HEAD;
            case CHEST -> EquipmentSlot.CHEST;
            case FEET -> EquipmentSlot.FEET;
            default -> null;
        };
        if (slot == null) return false;
        var players = level.players();
        for (int i = 0; i < players.size(); i++) {
            var player = players.get(i);
            if (player.isRemoved() || player.isSpectator()
                    || !DecorationTracker.nearArmor(player.position(), at, rule)
                    || player.getItemBySlot(slot).isEmpty()) continue;
            var worn = gear.get(player);
            boolean mine = player == self;
            RuneSlot wornSlot = worn == null ? null : switch (slot) {
                case HEAD -> worn.helmet;
                case CHEST -> worn.chestplate;
                default -> worn.boots;
            };
            RuneRule wornRule = worn == null ? null : switch (slot) {
                case HEAD -> worn.head;
                case CHEST -> worn.chest;
                default -> worn.feet;
            };
            String key = wornSlot == null ? "" : wornSlot.key();
            if (settings.hides(mine, key, rule.id())) continue;
            if (wornSlot == null || !wornSlot.runed() || wornRule == rule || !wornSlot.stillWornBy(player))
                return true;
        }
        return false;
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
                if (model == RuneEffect.SNOWRIDER || model == RuneEffect.FLOWING_FALL) {
                    modelOwners.put(carrier, new ModelOwner(model, at, player.isLocalPlayer(), key, tick));
                    if (model == RuneEffect.SNOWRIDER) hasSnowriderModels = true;
                }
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
        if (carrier != null) {
            modelOwners.put(carrier, new ModelOwner(model, at, owner, key, tick));
            if (model == RuneEffect.SNOWRIDER) hasSnowriderModels = true;
        }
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
    static boolean wasHidden(Entity entity) {
        return session != null && session.level == entity.level() && session.countedModels.contains(entity);
    }
    private boolean filtering() { return settings.filtering(); }
    public static int wearers() { return session == null ? 0 : session.wearers.size(); }
    public static long hiddenPackets() { return session == null ? 0 : session.hiddenPackets; }
    public static long hiddenModels() { return session == null ? 0 : session.hiddenModels; }
}
