package top.iencand.translex.client.rune;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static net.minecraft.core.particles.ParticleTypes.*;

/** Runs with the registry bootstrap in RuneFilterTest. All files are temporary synthetic fixtures. */
final class RuneDesignTest {
    private static final String POINT = """
            {"shape":"point","particle":"minecraft:end_rod","offset":[1,2,0],"velocity":[0,0,0.25]}
            """.strip();
    private static final String JSON = """
            {"format":"translex:effect/1","slot":"chest","name":"轨道","duration":4,"emitters":[%s]}
            """.formatted(POINT);
    private record Dot(ParticleOptions particle, Vec3 at, Vec3 velocity) {}

    static void check() throws Exception {
        var emitted = new ArrayList<Dot>();
        var output = new LocalRuneParticles((p, x, y, z, vx, vy, vz) ->
                emitted.add(new Dot(p, new Vec3(x, y, z), new Vec3(vx, vy, vz))));
        var example = RuneDesign.parse(RuneDesigns.EXAMPLE);
        require(example.emitterCount() == 2 && example.duration() == 60, "editor example");
        for (int age : new int[]{0, 1, 2, 3, 59, 60}) {
            output.begin(age);
            emitted.clear();
            example.render(age, Vec3.ZERO, 0, output, null, null);
            require(emitted.size() == (age % 2 == 0 ? 8 : 0) + (age % 3 == 0 ? 1 : 0), "independent clocks");
        }
        for (var part : RunePart.values()) {
            var style = RuneDesign.parse(JSON.replace("chest", part.options.key()));
            require(style.part() == part, "slot " + part);
        }
        var origin = new Vec3(3, 5, 9);
        emitted.clear();
        var local = RuneDesign.parse(JSON);
        local.render(1, origin, 90, output, null, null);
        require(emitted.getFirst().particle == END_ROD && emitted.getFirst().at.distanceToSqr(origin.add(0, 2, 1)) < 1e-9
                && emitted.getFirst().velocity.distanceToSqr(new Vec3(-.25, 0, 0)) < 1e-9, "yaw rotates position and velocity");
        var world = RuneDesign.parse(JSON.replace("\"shape\"", "\"space\":\"world\",\"shape\""));
        world.render(0, origin, 90, output, null, null);
        require(emitted.getLast().at.equals(origin.add(1, 2, 0)), "world axis");
        var shots = new ArrayList<Vec3>();
        var effects = new LocalRunes((p, x, y, z, vx, vy, vz) -> shots.add(new Vec3(x, y, z)));
        effects.draft(RuneDesign.parse(JSON.replace("chest", "axe").replace("\"shape\"", "\"end\":1,\"shape\"")));
        effects.axe(LocalRunes.DRAFT, Vec3.ZERO, origin, 0);
        effects.axe(LocalRunes.DRAFT, Vec3.ZERO, origin, 1);
        effects.axe(LocalRunes.DRAFT, Vec3.ZERO, origin, 0);
        require(shots.size() == 2 && shots.getFirst().equals(origin.add(1, 2, 0)), "fresh flight clock on each thrown axe");
        for (String shape : List.of("ring", "line", "helix", "burst")) {
            output.begin(0);
            emitted.clear();
            var style = RuneDesign.parse(JSON.replace("\"point\"", "\"" + shape + "\",\"count\":72"));
            int held = output.reserve(1);
            style.render(0, origin, 0, output, null, null);
            require(emitted.size() == 72 - held && output.remaining() == 0, "shared budget for " + shape);
            output.release(held);
        }
        String staggered = JSON.replace(POINT, """
                {"shape":"ring","particle":"minecraft:flame","count":72,"every":2},
                {"shape":"burst","particle":"minecraft:heart","count":72,"every":2,"start":1,"end":3}
                """);
        var timeline = RuneDesign.parse(staggered);
        for (int t = 0; t <= 4; t++) {
            emitted.clear();
            output.begin(t);
            timeline.render(t, origin, 0, output, null, null);
            require(emitted.size() == (t == 3 ? 0 : 72), "exclusive end and loop");
        }
        reject(staggered.replace("\"start\":1", "\"start\":0"), "count");
        reject(JSON.replace("effect/1", "effect/2"), "format");
        reject(JSON.replace("chest", "all"), "slot");
        reject(JSON.replace("轨道", "../bad"), "name");
        reject(JSON.replace("end_rod", "explosion_emitter"), "particle");
        reject(JSON.replace("\"duration\":4", "\"duration\":4,\"duration\":2"), "duration");
        reject(JSON.replace("\"duration\":4", "\"duration\":3.1"), "duration");
        reject(JSON.replace("\"duration\":4", "\"command\":\"anything\""), "command");
        reject(JSON.replace("[1,2,0]", "[1,2,1e999]"), "offset");
        reject(JSON.replace("[1,2,0]", "[1,0]"), "offset");
        reject(JSON.replace("0.25", "\"0.25\""), "velocity");
        reject(JSON + "{}", "$");
        reject(" ".repeat(65530) + JSON, "$");
        library();
        System.out.println("RuneDesignTest passed: five shapes, timing, yaw, budget, strict JSON, library and live reload");
    }

    private static void library() throws Exception {
        var folder = Files.createTempDirectory("translex-design-test");
        RuneLibrary.scan(folder);
        var saved = RuneLibrary.saveDesign(JSON);
        var legacy = folder.resolve("rune-library/saved.chest.effect.json");
        var dotted = RuneLibrary.saveDesign(JSON.replace("轨道", "İris"));
        try {
            require(saved.design() && RuneLibrary.designSource(saved.id()).equals(JSON), "lossless editor source");
            require(RunePart.CHEST.selectable(saved.id()) && !RunePart.BOOTS.selectable(saved.id()), "slot isolation");
            try {
                RuneLibrary.saveDesign(JSON);
                throw new AssertionError("duplicate design overwrote a file");
            } catch (FileAlreadyExistsException expected) { /* keep original */ }
            Files.writeString(legacy, "{}");
            RuneLibrary.scan(folder);
            require(dotted.id().equals("saved.chest.iris") && RunePart.CHEST.selectable(dotted.id())
                    && RuneLibrary.load(dotted.id()).get(5, TimeUnit.SECONDS) instanceof RuneDesign, "Unicode ID after rescan");
            require(RuneLibrary.entries().stream().anyMatch(e -> e.id().equals("saved.chest.effect") && !e.design()),
                    "legacy recording named effect");
            var first = RuneLibrary.load(saved.id()).get(5, TimeUnit.SECONDS);
            require(first instanceof RuneDesign && first.duration() == 4 && RuneBindings.playable(saved.id()), "restart");
            Files.writeString(saved.file(), JSON.replace("chest", "boots"));
            try {
                RuneLibrary.reloadDesign(saved.id());
                throw new AssertionError("reloaded wrong slot");
            } catch (IllegalArgumentException expected) { /* previous version stays active */ }
            require(RuneLibrary.ready(saved.id()) == first, "failed reload replaced working design");
            RuneLibrary.scan(folder);
            require(RuneLibrary.ready(saved.id()) == first && RuneLibrary.load(saved.id()).get(5, TimeUnit.SECONDS) == first,
                    "rescan while file is broken must keep last working design");
            String second = JSON.replace("\"duration\":4", "\"duration\":9");
            Files.writeString(saved.file(), second);
            require(RuneLibrary.reloadDesign(saved.id()).duration() == 9 && RuneLibrary.ready(saved.id()).duration() == 9,
                    "live reload without resetting bindings");
            try {
                RuneLibrary.updateDesign(saved.id(), JSON, JSON);
                throw new AssertionError("stale editor overwrote an external edit");
            } catch (IOException expected) { /* reload first */ }
            require(Files.readString(saved.file()).equals(second), "conflicting edit preserved");
            RuneLibrary.updateDesign(saved.id(), second, JSON);
            require(RuneLibrary.ready(saved.id()).duration() == 4 && Files.readString(saved.file()).equals(JSON), "editor update");
        } finally {
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(dotted.file());
            Files.deleteIfExists(saved.file());
            Files.deleteIfExists(folder.resolve("rune-library"));
            RuneLibrary.scan(folder);
            Files.deleteIfExists(folder);
        }
    }

    private static void reject(String source, String field) {
        try {
            RuneDesign.parse(source);
            throw new AssertionError("accepted invalid " + field);
        } catch (IllegalArgumentException expected) {
            require(expected.getMessage().contains(field), "missing error location for " + field + " in " + expected.getMessage());
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
