package top.iencand.translex.client.rune;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import top.iencand.translex.client.mixin.RuneGuiAccessor;
import top.iencand.translex.client.screen.floating.Rect;

/** A mannequin that never enters a level. It owns copies of the player's equipment and its own effect clock. */
final class WardrobeScene {
    private final Minecraft mc;
    private final RemotePlayer avatar;
    private final WardrobeParticles particles = new WardrobeParticles();
    private final LocalRunes effects = new LocalRunes(particles);
    private RunePart part = RunePart.CHEST;
    private String look = "off";
    private int age;
    private int nextEvent;
    private boolean wings;
    boolean paused;
    enum Motion { IDLE, WALK, SPRINT, CROUCH, SNEAK, JUMP, RUN_JUMP, RECORDED }
    private Motion motion = Motion.IDLE;
    private final RuneMotion.Clock clock = new RuneMotion.Clock();
    private String motionLayer;
    private RuneMotion.Track track;
    private RuneClip raw;
    private boolean manual;
    private double jumpVelocity;
    private float stride, strideSpeed, oldStride, lift, oldLift, torso, oldTorso;
    float yaw = -24, pitch = 17, zoom = 1;

    WardrobeScene(Minecraft client) {
        mc = client;
        avatar = new RemotePlayer(client.level, client.player.getGameProfile());
        // 26.3's ItemModelResolver needs a non-zero render seed even for an off-level mannequin.
        avatar.setId(-2_000_026);
        avatar.setNoGravity(true);
        avatar.setYRot(180);
        avatar.setYHeadRot(180);
    }

    void dress(RunePart part, ItemStack held, boolean heldArmor) {
        this.part = part;
        for (var slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND})
            avatar.setItemSlot(slot, mc.player.getItemBySlot(slot).copy());
        if (heldArmor) {
            avatar.setItemSlot(switch (part) {
                case HELMET -> EquipmentSlot.HEAD;
                case BOOTS -> EquipmentSlot.FEET;
                default -> EquipmentSlot.CHEST;
            }, held.copy());
            avatar.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        } else if (WardrobeOutfit.equipmentSlot(part) == EquipmentSlot.MAINHAND) {
            // A preview-only tab has no matching held stack. Give only the mannequin a prop.
            avatar.setItemSlot(EquipmentSlot.MAINHAND, !held.isEmpty() ? held.copy() : new ItemStack(switch (part) {
                case BOW -> Items.BOW;
                case AXE -> Items.DIAMOND_AXE;
                case FARMING -> Items.DIAMOND_HOE;
                default -> Items.DIAMOND_SWORD;
            }));
        } else if (RuneBindings.heldSlot(mc.player.getMainHandItem()) != EquipmentSlot.MAINHAND) {
            avatar.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
        manual = false;
        motion = defaultMotion();
        resetView();
    }

    private Motion defaultMotion() { return part == RunePart.BOOTS ? Motion.WALK : Motion.IDLE; }
    Motion motion() { return motion; }
    RuneMotion.Action action() { return clock.action; }
    int frame() { return Math.max(0, age - 1); }
    int emitted() { return effects.emitted(); }

    void changeMotion(int direction) {
        var choices = Motion.values();
        int size = track == null ? choices.length - 1 : choices.length;
        motion = choices[Math.floorMod(motion.ordinal() + direction, size)];
        manual = true;
        restart();
    }

    void resetView() {
        yaw = part == RunePart.BOOTS ? -43 : -24;
        pitch = switch (part) {
            case HELMET -> 8;
            case BOOTS -> 25;
            case CHEST -> 19;
            default -> 13;
        };
        zoom = 1;
    }

    void show(String style) {
        if (!LocalRunes.DRAFT.equals(style)) effects.draft(null);
        raw = null;
        track = null;
        motionLayer = null;
        look = style;
        wings = style.contains("lobby_ice_wings") || style.contains("lobby_fire_wings") || style.contains("lobby_dark_angel");
        for (String layer : RunePart.layers(look)) if (layer.startsWith("saved.") && !LocalRunes.DRAFT.equals(layer)) {
            RuneLibrary.load(layer);
            if (motionLayer == null && WardrobeOutfit.equipmentSlot(part) != EquipmentSlot.MAINHAND) motionLayer = layer;
        }
        if (!manual || motion == Motion.RECORDED) {
            motion = defaultMotion();
            manual = false;
        }
        loadTrack();
        restart();
    }

    void showDesign(RuneDesign design) {
        if (!LocalRunes.DRAFT.equals(look) || part != design.part())
            dress(design.part(), ItemStack.EMPTY, false);
        effects.draft(design);
        show(LocalRunes.DRAFT);
    }

    void stepOnce() {
        paused = true;
        step();
    }

    private boolean loadTrack() {
        if (motionLayer == null) return false;
        var pattern = RuneLibrary.ready(motionLayer);
        if (pattern == null) return false;
        motionLayer = null;
        track = pattern.motion();
        if (track == null || manual) return false;
        motion = Motion.RECORDED;
        return true;
    }

    void replay(RuneClip clip) {
        raw = clip;
        motionLayer = null;
        track = new RuneMotion.Track(clip);
        motion = Motion.RECORDED;
        restart();
    }

    private void rewind() {
        effects.clear();
        particles.reset();
        clock.reset();
        lift = oldLift = oldStride = stride = strideSpeed = oldTorso = torso = 0;
        jumpVelocity = 0;
        age = 0;
        nextEvent = 0;
        avatar.setPos(0, 0, 0);
        avatar.setYRot(180);
        avatar.setYHeadRot(180);
        avatar.setXRot(0);
        avatar.setOldPosAndRot();
        if (raw != null) effects.replay(raw, 180 - track.facing(0));
    }

    void restart() {
        rewind();
        // Do not skip the first ticks of a recorded gesture.
        for (int i = 0; i < (motion == Motion.RECORDED || LocalRunes.DRAFT.equals(look) ? 1 : 4); i++) step();
    }

    void seek(int frame) {
        if (raw == null) return;
        paused = true;
        int target = Math.clamp(frame, 0, raw.ticks - 1);
        if (target < frame()) rewind();
        // A seek still needs the actor's path, but never instantiate sprites that have already expired.
        if (age < target - WardrobeParticles.MAX_LIFE) {
            while (age < target - WardrobeParticles.MAX_LIFE) {
                avatar.setOldPosAndRot();
                pose();
                age++;
            }
            effects.skipReplayTo(age);
        }
        while (age <= target) step();
    }

    void tick() {
        if (loadTrack()) restart();
        else if (!paused) step();
    }

    private RuneMotion.Sample simulated() {
        boolean running = motion == Motion.SPRINT || motion == Motion.RUN_JUMP;
        boolean crouched = motion == Motion.CROUCH || motion == Motion.SNEAK;
        float speed = running ? .28f : motion == Motion.WALK ? .18f : motion == Motion.SNEAK ? .062f : 0;
        double dy = 0;
        if (motion == Motion.JUMP || motion == Motion.RUN_JUMP) {
            // Vanilla jump impulse, gravity and vertical drag, limited to a level preview floor.
            if (age % 32 == 5 && lift == 0) jumpVelocity = .42;
            if (lift > 0 || jumpVelocity > 0) {
                dy = Math.max(-lift, jumpVelocity);
                jumpVelocity = (jumpVelocity - .08) * .98;
            }
        }
        return new RuneMotion.Sample(0, (float)dy, -speed, lift + dy <= .00001, crouched, running, 0, 0);
    }

    private void pose() {
        boolean original = motion == Motion.RECORDED;
        var sample = original ? track.samples.get(age) : simulated();
        clock.advance(sample);
        float turn = original ? 180 - track.facing(0) : 0;
        float heading = original ? track.facing(age) + turn : 180;
        var delta = sample.delta().yRot((float)-Math.toRadians(turn));
        avatar.setYRot(heading);
        avatar.setYHeadRot(heading + sample.headYaw());
        oldTorso = torso;
        torso = sample.bodyYaw();
        avatar.setXRot(sample.pitch());
        avatar.setShiftKeyDown(sample.crouching());
        avatar.setPose(sample.crouching() ? Pose.CROUCHING : Pose.STANDING);
        if (avatar.isSprinting() != sample.sprinting()) avatar.setSprinting(sample.sprinting());
        avatar.setOnGround(sample.grounded());
        avatar.setPos(avatar.position().add(delta));
        oldLift = lift;
        lift = sample.grounded() ? 0 : Math.clamp(lift + sample.dy(), 0f, 3f);
        float speed = (float)delta.horizontalDistance();
        oldStride = stride;
        if (sample.strideSpeed() > .001f) {
            strideSpeed = sample.strideSpeed();
            stride = sample.stride();
            if (age == 0 || Math.abs(stride - oldStride) > 3) oldStride = stride - strideSpeed;
        } else {
            strideSpeed = Math.min(1, speed * 4.1f) * (sample.grounded() ? 1 : .55f);
            stride += Math.min(1.25f, speed * 4);
        }
    }

    private void step() {
        if (motion == Motion.RECORDED && age >= track.samples.size()) rewind();
        particles.advance();
        avatar.setOldPosAndRot();
        pose();
        avatar.tickCount = age;
        if (raw != null) {
            effects.tick(avatar, "off", "off", "off");
            age++;
            return;
        }
        Vec3 feet = avatar.position();
        int phase = age % 30;
        if (part == RunePart.WEAPON && age >= nextEvent) {
            effects.kill(look, feet.add(-.52, .78, -.32));
            nextEvent = age + effects.previewInterval(look, 30);
        }
        if (part == RunePart.FARMING && age >= nextEvent && look.contains("saved.")) {
            effects.tool(look, feet.add(.72 - phase * .055, .15, -.4));
            nextEvent = age + effects.previewInterval(look, 6);
        }
        effects.tick(avatar, part == RunePart.HELMET ? look : "off",
                part == RunePart.CHEST ? look : "off", part == RunePart.BOOTS ? look : "off",
                motion == Motion.RECORDED || LocalRunes.DRAFT.equals(look) ? age : -1);
        if (!"off".equals(look)) {
            switch (part) {
                case BOW, AXE -> {
                    int flight = age % 24;
                    if (flight < 20) {
                        Vec3 a = projectile(feet, flight), b = projectile(feet, flight + 1);
                        if (part == RunePart.BOW) {
                            effects.arrow(look, a, b, flight);
                            effects.models.arrowTip(a, b);
                        } else {
                            effects.axe(look, a, b, flight);
                            effects.models.axeTip(a, b);
                        }
                    } else if (part == RunePart.AXE && flight == 20 && age >= nextEvent) {
                        effects.tool(look, projectile(feet, flight));
                        nextEvent = age + effects.previewInterval(look, 24);
                    }
                }
                case FARMING -> {
                    if (!look.contains("saved.") && phase % 6 == 0) effects.tool(look, feet.add(.72 - phase * .055, .15, -.4));
                }
                default -> { }
            }
        }
        age++;
    }

    private static Vec3 projectile(Vec3 feet, int step) {
        return feet.add(1.5 - step * .15, .75 + .4 * Math.sin(Math.PI * step / 20.0), -.65);
    }

    private float maxLift() {
        return motion == Motion.RECORDED ? track.maxLift
                : motion == Motion.JUMP || motion == Motion.RUN_JUMP ? 1.26f : 0;
    }

    float centerY() { return restingCenter() + maxLift() * .5f; }

    private float restingCenter() {
        if (part == RunePart.HELMET) return 1.22f;
        if (part == RunePart.WEAPON && look.contains("lightning")) return 1.44f;
        return .97f;
    }

    float scale(Rect rect) {
        float across = wings ? 4.05f : switch (part) {
            case BOW, AXE, WEAPON -> 3.9f;
            case CHEST, FARMING -> 3.18f;
            default -> 2.82f;
        };
        float vertical = part == RunePart.HELMET ? 3.15f
                : part == RunePart.WEAPON && look.contains("lightning") ? 3.95f : 2.87f;
        return Math.min(rect.width() / across, rect.height() / (vertical + maxLift())) * zoom;
    }

    void draw(GuiGraphicsExtractor gui, Rect rect, float partial, int uiScale) {
        if (mc.level != avatar.level() || mc.player == null || rect.width() <= 2 || rect.height() <= 2) return;
        partial = paused ? 1 : Math.clamp(partial, 0, 1);
        var dispatcher = mc.getEntityRenderDispatcher();
        var state = dispatcher.getRenderer(avatar).createRenderState(avatar, partial);
        if (!(state instanceof AvatarRenderState body)) return;
        body.skin = mc.player.getSkin();
        body.isInvisible = body.isInvisibleToPlayer = body.isSpectator = false;
        body.nameTag = null;
        body.shadowPieces.clear();
        body.outlineColor = 0;
        body.lightCoords = LightCoordsUtil.FULL_BRIGHT;
        body.hasRedOverlay = body.displayFireAnimation = false;
        body.bodyRot = net.minecraft.util.Mth.rotLerp(partial, avatar.yRotO + oldTorso, avatar.getYRot() + torso);
        body.yRot = net.minecraft.util.Mth.wrapDegrees(avatar.getYHeadRot() - body.bodyRot);
        body.xRot = avatar.getXRot();
        body.isCrouching = avatar.getPose() == Pose.CROUCHING;
        body.walkAnimationSpeed = strideSpeed;
        body.walkAnimationPos = oldStride + (stride - oldStride) * partial;
        if (part == RunePart.BOW && age % 24 < 13) body.rightArmPose = HumanoidModel.ArmPose.BOW_AND_ARROW;
        body.showHat = body.showJacket = body.showRightSleeve = body.showLeftSleeve = true;
        body.showLeftPants = body.showRightPants = true;
        Vec3 origin = avatar.getPosition(partial);
        // PIP states are submitted directly and do not inherit GuiGraphicsExtractor's pose.
        float scale = scale(rect) * uiScale;
        int x = rect.x() * uiScale, y = rect.y() * uiScale, w = rect.width() * uiScale, h = rect.height() * uiScale;
        var bounds = new ScreenRectangle(x, y, w, h);
        float height = oldLift + (lift - oldLift) * partial;
        var frame = new WardrobeRenderer.Frame(x, y, x + w, y + h,
                scale, bounds, body, effects.models.extract(mc, avatar, partial),
                particles.frame(origin, partial, height), origin, yaw, pitch, centerY() - height);
        ((RuneGuiAccessor) gui).translex$runeGuiState().addPicturesInPictureState(frame);
    }
}
