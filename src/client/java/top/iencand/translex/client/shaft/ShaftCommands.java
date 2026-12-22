package top.iencand.translex.client.shaft;

import com.google.gson.GsonBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.screen.ConfigScreen;
import top.iencand.translex.client.spam.SpamFilterData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class ShaftCommands {
    private ShaftCommands() {}

    public static LiteralArgumentBuilder<FabricClientCommandSource> tree(String name) {
        return literal(name)
                .executes(ctx -> open())
                .then(literal("config").executes(ctx -> open()))
                .then(literal("confirm").then(argument("ticket", StringArgumentType.word()).executes(ctx -> {
                    if (ShaftClient.confirm(StringArgumentType.getString(ctx, "ticket"))) return 1;
                    ctx.getSource().sendError(Component.translatable("translex.shaft.expired"));
                    return 0;
                })))
                .then(literal("bazaar").executes(ctx -> {
                    var source = ctx.getSource();
                    source.sendFeedback(Component.translatable(ShaftClient.livePrices()
                            ? "translex.shaft.bazaarReady" : "translex.shaft.bazaarMissing"));
                    for (String line : ShaftClient.priceRows()) source.sendFeedback(Component.literal(line));
                    return 1;
                }))
                .then(literal("export-spamhider").executes(ctx -> {
                    try {
                        Path file = export(FabricLoader.getInstance().getConfigDir().resolve("translex"));
                        ctx.getSource().sendFeedback(Component.translatable("translex.shaft.exported", file.toString()));
                        return 1;
                    } catch (IOException | SecurityException failed) {
                        ctx.getSource().sendError(Component.translatable("translex.shaft.exportFail"));
                        return 0;
                    }
                }));
    }

    private static int open() {
        Minecraft mc = Minecraft.getInstance();
        mc.schedule(() -> mc.gui.setScreen(ConfigScreen.shaftSettings(mc.gui.screen())));
        return 1;
    }

    /** Export a separate, disabled rule set. Never replace a player's active SpamHider file. */
    static Path export(Path directory) throws IOException {
        Files.createDirectories(directory);
        var file = directory.resolve("shaftcomm-spam-rules.json");
        var patterns = List.of("[ShaftComm] 挖到了 ", "has invited you to join their party!",
                "You have 60 seconds to accept.", ": !invite", ": !warp");
        var filters = patterns.stream().map(value -> new SpamFilterData.Filter("ShaftComm · " + value,
                SpamFilterData.FilterState.HIDDEN, value, SpamFilterData.FilterType.CONTAINS, false)).toList();
        var json = new GsonBuilder().setPrettyPrinting().create();
        Files.writeString(file, json.toJson(Map.of("enabled", false, "filters", filters)), StandardOpenOption.CREATE_NEW);
        return file;
    }
}
