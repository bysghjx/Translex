package top.iencand.translex.client.rune;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static net.minecraft.core.particles.ParticleTypes.*;

/** Independent client animations inspired by lobby particles and cloaks, never server entitlements. */
final class LobbyLooks {
    private LobbyLooks() {}
    private static final List<RunePart.Choice> CHEST = List.of(
            style("fire_wings", "Ember Wings", "焰羽双翼"),
            style("ice_wings", "Frost Wings", "霜晶双翼"),
            style("dark_angel", "Dusk Wings", "暗夜之翼"),
            style("candy_spiral", "Candy Spiral", "糖果双螺旋"),
            style("hearts", "Heart Orbit", "爱心环绕"),
            style("notes", "Note Orbit", "音符环绕"));
    private static final List<RunePart.Choice> HELMET = List.of(
            style("halo", "Light Halo", "金色光环"), style("stars", "Starfall", "星雨"));
    private static final double TAU = 2 * Math.PI;

    // The WebUI also reads the catalogue before Minecraft's particle registry is ready.
    private record Wing(DustParticleOptions body, DustParticleOptions edge, ParticleOptions glint) {
        static final Wing FIRE = new Wing(0xff832d, 0xffcf34, SMALL_FLAME);
        static final Wing ICE = new Wing(0x57c9ff, 0xe7fbff, SNOWFLAKE);
        static final Wing DUSK = new Wing(0x563092, 0xb54bff, WITCH);
        static final Feather[][] POINTS = buildFeathers();

        Wing(int body, int edge, ParticleOptions glint) {
            this(new DustParticleOptions(body, .65f), new DustParticleOptions(edge, .65f), glint);
        }
    }
    private record Feather(double fraction, double spread, double height) {}

    private static Feather[][] buildFeathers() {
        var rows = new Feather[6][7];
        for (int i = 0; i < rows.length; i++) {
            double f = i / 5.0;
            for (int j = 0; j < rows[i].length; j++) {
                double u = (j + 1) / 7.0;
                rows[i][j] = new Feather(u, .13 + (1.27 - .64 * f) * u,
                        1.34 - .52 * f + (.74 - 1.19 * f) * u + .15 * Math.sin(u * Math.PI));
            }
        }
        return rows;
    }

    static List<RunePart.Choice> choices(RunePart part) {
        return switch (part) {
            case CHEST -> CHEST;
            case HELMET -> HELMET;
            default -> List.of();
        };
    }

    static boolean has(RunePart part, String value) {
        return value.startsWith("lobby_") && choices(part).stream().anyMatch(c -> c.value().equals(value));
    }

    private static RunePart.Choice style(String id, String en, String zh) {
        return new RunePart.Choice("lobby_" + id, "Lobby · " + en, "大厅 · " + zh);
    }

    static void draw(String look, LocalRuneParticles out, Vec3 center, float yaw, int tick) {
        double time = tick * 0.13;
        switch (look) {
            case "lobby_fire_wings", "lobby_ice_wings", "lobby_dark_angel" -> {
                var wing = look.equals("lobby_fire_wings") ? Wing.FIRE
                        : look.equals("lobby_ice_wings") ? Wing.ICE : Wing.DUSK;
                double cos = Math.cos(Math.toRadians(yaw)), sin = Math.sin(Math.toRadians(yaw));
                double sweep = 0.36 + Math.sin(time) * 0.16;
                for (int sign = -1; sign <= 1; sign += 2) {
                    // Stagger the ribs, so both wings retain their outline under the common per-tick cap.
                    for (int row = tick % 3; row < 6; row += 3) {
                        for (int j = 0; j <= 6; j++) {
                            if (out.remaining() <= 0) return;
                            var point = Wing.POINTS[row][j];
                            double side = sign * point.spread, back = .36 + sweep * point.fraction;
                            double x = center.x + cos * side + sin * back, y = center.y + point.height;
                            double z = center.z + sin * side - cos * back;
                            out.emit(j == 6 || row == 0 ? wing.edge : wing.body, x, y, z, 0, 0, 0);
                            if (j == 6 && (tick + row) % 4 == 0) out.emit(wing.glint, x, y, z, 0, 0.01, 0);
                        }
                    }
                }
            }
            case "lobby_candy_spiral" -> {
                for (int i = 0; i < 10; i++) {
                    double f = ((tick + i * 4) % 40) / 40.0;
                    double angle = f * 1.5 * TAU - time;
                    Vec3 delta = new Vec3(0.69 * Math.cos(angle), 0, 0.69 * Math.sin(angle));
                    Vec3 at = center.add(0, 0.11 + 1.68 * f, 0);
                    out.emit(new DustParticleOptions(0xff4665, .59f), at.add(delta), 0, 0, 0);
                    out.emit(new DustParticleOptions(0xfff6e5, .59f), at.subtract(delta), 0, 0, 0);
                }
            }
            case "lobby_hearts", "lobby_notes" -> {
                boolean music = look.equals("lobby_notes");
                if (tick % (music ? 3 : 5) != 0) return;
                for (int i = 0; i < 2; i++) {
                    double t = time + i * Math.PI;
                    Vec3 at = center.add(0.82 * Math.cos(t), 0.76 + 0.33 * Math.cos(t * 3), 0.82 * Math.sin(t));
                    out.emit(music ? NOTE : HEART, at, music ? Math.floorMod(tick + i * 5, 24) / 24d : 0, 0, 0);
                }
            }
            case "lobby_halo" -> {
                if (tick % 3 != 0) return;
                for (int i = 0; i < 24; i++) {
                    double a = time * 0.15 + i * TAU / 24;
                    Vec3 p = center.add(Math.cos(a) * .47, .29 + .06 * Math.sin(time) + .1 * Math.sin(a), .47 * Math.sin(a));
                    out.emit(new DustParticleOptions(i % 4 == 0 ? 0xfffcd2 : 0xffca27, .56f), p, 0, 0, 0);
                }
            }
            case "lobby_stars" -> {
                for (int i = 0; i < 3; i++) {
                    double a = time * 1.6 + i * TAU / 3;
                    Vec3 tip = center.add(.69 * Math.cos(a), .48 + .27 * Math.sin(time + i), .69 * Math.sin(a));
                    out.emit(new DustParticleOptions(i == 0 ? 0xffdf62 : 0x77cef9, .57f), tip, 0, 0, 0);
                    if ((tick + i) % 4 == 0) out.emit(END_ROD, tip, 0, -.038, 0);
                }
            }
        }
    }
}
