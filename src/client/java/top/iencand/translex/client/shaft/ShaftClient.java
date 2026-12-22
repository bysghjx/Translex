package top.iencand.translex.client.shaft;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.Identifier;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.util.TextSnapshot;

import java.util.HashSet;
import java.util.concurrent.TimeUnit;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;

/** Registers passive hooks once. The default path exits before reading a message or accessing the world. */
public final class ShaftClient {
    private static final long ORIGIN = System.nanoTime();
    private static final ShaftClient INSTANCE = new ShaftClient(new ShaftConnection());
    private final ShaftConnection connection;
    private ShaftSession session;
    private ShaftConfig observed;
    private Object level;
    private Object server;
    private ShaftHud hud;

    ShaftClient(ShaftConnection connection) { this.connection = connection; }

    public static void register() {
        INSTANCE.bind(Identifier.fromNamespaceAndPath("translex", "shaft"));
    }

    void bind(Identifier id) {
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            receive(message, overlay);
            return true;
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, id, (graphics, time) -> {
            if (hud == null || observed != ModConfig.shaftSettings()) return;
            var mc = Minecraft.getInstance();
            if (mc.level == level && !mc.gui.hud.isHidden() && mc.gui.screen() == null) hud.render(graphics, mc.font);
        });
    }

    private static long now() { return 1L + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ORIGIN); }

    static boolean active(ShaftConfig cfg) {
        if (!cfg.enabled || cfg.features.isEmpty()) return false;
        return cfg.on(ACCEPT_TRUSTED)
                || cfg.on(NOTIFY) && (cfg.on(GUILD) || cfg.on(PARTY) || cfg.on(COOP) || cfg.on(PRIVATE))
                || cfg.on(REPLIES) && (cfg.on(PARTY_COMMANDS) || cfg.on(PRIVATE_COMMANDS) || cfg.on(GUILD_COMMANDS))
                || (cfg.on(SKYHANNI) || cfg.on(SKYOCEAN)) && (cfg.on(AUTO_ANNOUNCE) || cfg.on(TALLY) || cfg.on(DISBAND));
    }

    private ShaftSession current(Minecraft mc, ShaftConfig cfg) {
        if (!active(cfg) || mc.level == null || mc.player == null || mc.getConnection() == null) {
            if (observed != null) reset();
            return null;
        }
        if (level != mc.level || server != mc.getConnection()) {
            if (session != null && server == mc.getConnection() && cfg.on(SUMMARY)) session.worldChanged(now());
            reset();
            level = mc.level;
            server = mc.getConnection();
        }
        if (observed != cfg) {
            boolean unchanged = observed != null && observed.json().equals(cfg.json());
            observed = cfg;
            if (!unchanged) {
                var previous = session;
                session = null;
                hud = null;
                if (connection.allowed(mc)) {
                    drainKeys();
                    session = new ShaftSession(cfg, mc.player.getGameProfile().name(), connection, connection.prices(cfg));
                    if (cfg.on(NOTIFY) || cfg.on(TALLY_HUD)) hud = new ShaftHud();
                }
                if (previous != null) {
                    previous.transferTallyTo(session);
                    previous.close();
                }
            }
        }
        return session;
    }

    void reset() {
        if (session != null) session.close();
        session = null;
        observed = null;
        server = level = null;
        hud = null;
    }

    void receive(Component message, boolean overlay) {
        ShaftConfig cfg = ModConfig.shaftSettings();
        if (!active(cfg)) return;
        var state = current(Minecraft.getInstance(), cfg);
        if (state == null) return;
        if (overlay && !state.tracking()) return;
        String raw = TextSnapshot.text(message);
        long now = now();
        state.message(raw, overlay, now);
        if (!overlay && state.wantsSacks() && raw.contains("Sacks") && ShaftMessages.clean(raw).startsWith("[Sacks]")) {
            // Parent styles are inherited by siblings. Count each distinct hover payload once.
            HashSet<String> visited = new HashSet<>();
            message.visit((style, text) -> {
                if (style.getHoverEvent() instanceof HoverEvent.ShowText show) {
                    String hover = show.value().getString();
                    if (visited.add(hover)) state.sackHover(hover, now);
                }
                return java.util.Optional.empty();
            }, net.minecraft.network.chat.Style.EMPTY);
        }
    }

    /** Only detect a local mod's anchored entry notice. A local line can never be an invitation or command. */
    public static void local(Component message) {
        var cfg = ModConfig.shaftSettings();
        if (!cfg.on(SKYHANNI) && !cfg.on(SKYOCEAN)) return;
        INSTANCE.receiveLocal(message, cfg);
    }

    void receiveLocal(Component message, ShaftConfig cfg) {
        var state = current(Minecraft.getInstance(), cfg);
        if (state == null) return;
        state.localEntry(ShaftMessages.clean(TextSnapshot.text(message)), now());
    }

    private static boolean pressed(KeyMapping key) {
        boolean clicked = false;
        while (key.consumeClick()) clicked = true;
        return clicked;
    }

    private static void drainKeys() {
        pressed(ModKeybindings.SHAFT_JOIN);
        pressed(ModKeybindings.SHAFT_PREV);
        pressed(ModKeybindings.SHAFT_NEXT);
    }

    void tick(Minecraft mc) {
        var cfg = ModConfig.shaftSettings();
        if (!active(cfg) && observed == null) return;
        var state = current(mc, cfg);
        if (state == null) return;
        long now = now();
        state.tick(now);
        if (cfg.on(NOTIFY)) {
            boolean previous = pressed(ModKeybindings.SHAFT_PREV);
            boolean next = pressed(ModKeybindings.SHAFT_NEXT);
            boolean join = pressed(ModKeybindings.SHAFT_JOIN);
            if (state.count() > 0 && mc.gui.screen() == null && !mc.gui.hud.isHidden()) {
                if (next != previous) state.scroll(next ? 1 : -1, now);
                // An arriving or expiring notice must never redirect a click to a player not yet displayed.
                if (join && hud != null && hud.shows(state.selected())) state.join(now);
            }
        }
        if (hud != null) hud.update(state, cfg, now);
    }

    public static boolean confirm(String ticket) {
        var state = INSTANCE.current(Minecraft.getInstance(), ModConfig.shaftSettings());
        return state != null && state.confirm(ticket, now());
    }

    public static boolean livePrices() {
        var state = INSTANCE.current(Minecraft.getInstance(), ModConfig.shaftSettings());
        return state != null && state.live();
    }

    static java.util.List<String> priceRows() {
        var state = INSTANCE.current(Minecraft.getInstance(), ModConfig.shaftSettings());
        return state == null ? java.util.List.of() : state.priceRows();
    }

    public static void stop() { INSTANCE.reset(); }
}
