package top.iencand.translex.client.shaft;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import top.iencand.translex.client.config.ModConfig;

import java.util.Locale;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.SUMMARY;
import static top.iencand.translex.client.util.I18nHelper.translate;

/** Minecraft adapter. Sessions only open on the intended server and never own a chat/network thread. */
class ShaftConnection implements ShaftSession.Output {
    static boolean hypixel(String address) {
        if (address == null || address.isBlank()) return false;
        String host = ServerAddress.parseString(address).getHost().toLowerCase(Locale.ROOT);
        return "hypixel.net".equals(host) || host.endsWith(".hypixel.net");
    }

    boolean allowed(Minecraft mc) {
        var server = mc.getCurrentServer();
        return !mc.isLocalServer() && server != null && hypixel(server.ip);
    }

    private final ShaftPrices.Book publicQuotes = new ShaftPrices.Book();
    ShaftPrices prices(ShaftConfig cfg) { return new ShaftPrices(cfg, publicQuotes); }

    @Override public void command(String command) {
        var mc = Minecraft.getInstance();
        if (mc.player != null && ModConfig.shaftSettings().enabled && allowed(mc) && ShaftParty.valid(command)) {
            mc.player.connection.sendCommand(command);
        }
    }

    @Override public String coordinates() {
        var pos = Minecraft.getInstance().player.blockPosition();
        return "x:" + pos.getX() + " y:" + pos.getY() + " z:" + pos.getZ();
    }

    @Override public boolean exitArea(String locations) {
        var level = Minecraft.getInstance().level;
        if (level == null || locations.isBlank()) return false;
        var board = level.getScoreboard();
        var side = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (side == null) return false;
        String[] areas = locations.toLowerCase(Locale.ROOT).split("[,，]");
        for (var entry : board.listPlayerScores(side)) {
            String name = entry.owner();
            var team = board.getPlayersTeam(name);
            String label = entry.display() == null ? name : entry.display().getString();
            if (team != null) label = team.getPlayerPrefix().getString() + label + team.getPlayerSuffix().getString();
            String text = ShaftMessages.clean(label).toLowerCase(Locale.ROOT);
            for (String area : areas) if (!area.isBlank() && text.contains(area.strip())) return true;
        }
        return false;
    }

    @Override public void offer(String player, String ticket) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var link = Component.translatable("translex.shaft.confirm", player)
                .withStyle(s -> s.withColor(ChatFormatting.GREEN).withUnderlined(true)
                        .withClickEvent(new ClickEvent.RunCommand("/translex shaft confirm " + ticket)));
        mc.player.sendSystemMessage(Component.literal("[ShaftComm] ").withStyle(ChatFormatting.GRAY).append(link));
    }

    private static String amount(double value) { return String.format(Locale.ROOT, "%,.0f", value); }
    static String price(ShaftPrices.Quote quote) {
        if (!quote.known()) return translate("translex.shaft.unpriced");
        String mode = !quote.bazaar() ? "local" : quote.local() ? "mixed" : "live";
        return translate("translex.shaft.quote", amount(quote.coins()), translate("translex.shaft." + mode));
    }

    @Override public void summary(ShaftMining.Stats s) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !ModConfig.shaftSettings().on(SUMMARY)) return;
        var title = Component.translatable("translex.shaft.summary", s.gem(), ShaftHud.duration(s.seconds()))
                .withStyle(ChatFormatting.AQUA);
        title.append(Component.translatable("translex.shaft.summary.count", s.pristine(),
                String.format(Locale.ROOT, "%.2f", s.average())).withStyle(ChatFormatting.WHITE));
        title.append(Component.literal("\nRough " + amount(s.rough()) + " · Flawed " + amount(s.flawed())
                + " · Fine " + amount(s.fine()) + " · Flawless " + amount(s.flawless())).withStyle(ChatFormatting.GRAY));
        title.append(Component.literal("\n" + price(s.quote())).withStyle(ChatFormatting.GOLD));
        if (s.seconds() >= 3 && s.quote().known()) {
            title.append(Component.translatable("translex.shaft.hourly", amount(s.hourly())).withStyle(ChatFormatting.YELLOW));
        }
        mc.player.sendSystemMessage(title);
    }
}
