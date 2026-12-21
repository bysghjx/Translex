package top.iencand.translex.client.rune;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import top.iencand.translex.client.screen.floating.RoundButton;

import java.util.function.BooleanSupplier;

import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** A catalogue tile with a native item icon, a localized title and an explicit selection state. */
final class WardrobeCard extends RoundButton {
    final RunePart.Choice choice;
    private final ItemStack icon;
    private final String caption, subtitle;
    private final boolean saved;
    private final BooleanSupplier checked;

    WardrobeCard(RunePart.Choice choice, boolean zh, BooleanSupplier checked, Runnable click) {
        super(Component.literal(zh ? choice.zh() : choice.en()), Style.SECONDARY, b -> click.run());
        this.choice = choice;
        this.checked = checked;
        saved = choice.value().startsWith("saved.");
        icon = new ItemStack(symbol(choice.value()));
        caption = shortName(zh ? choice.zh() : choice.en());
        subtitle = saved ? (zh ? "我的收藏" : "Saved") : zh ? shortName(choice.en())
                : choice.value().startsWith("lobby_") ? "Lobby" : "SkyBlock";
        setTooltip(Tooltip.create(Component.literal(getMessage().getString() + (zh && !saved ? " · " + choice.en() : ""))
                .append("\n").append(Component.translatable("translex.runes.wardrobe.card_tip"))));
        setTooltipDelay(java.time.Duration.ofMillis(850));
    }

    static String shortName(String name) {
        int split = name.indexOf(" · ");
        return split < 0 ? name : name.substring(split + 3);
    }

    private static Item symbol(String id) {
        if (id.startsWith("saved.")) return Items.ENCHANTED_BOOK;
        return switch (id) {
            case "snowrider", "ice_skates", "ice", "grand_freezing", "lobby_ice_wings" -> Items.BLUE_ICE;
            case "fire_spiral", "hot", "grand_searing", "lobby_fire_wings", "fiery_burst" -> Items.BLAZE_POWDER;
            case "lobby_dark_angel", "darkness_within", "end" -> Items.ENDER_EYE;
            case "lobby_candy_spiral", "ornamental", "cherry" -> Items.SUGAR;
            case "lobby_stars", "sparkling", "white_spiral", "lightning" -> Items.NETHER_STAR;
            case "lobby_halo", "golden", "crowned", "golden_carpet" -> Items.GOLD_INGOT;
            case "lobby_notes", "harmony", "music", "bark_tunes", "meow_music" -> Items.NOTE_BLOCK;
            case "lobby_hearts", "smitten", "hearts", "heartsplosion" -> Items.POPPY;
            case "prancing_pumpkin", "super_pumpkin" -> Items.JACK_O_LANTERN;
            case "sunny_spiral", "blazing_sun" -> Items.SUNFLOWER;
            case "enchant", "spellbound", "magical" -> Items.ENCHANTED_BOOK;
            case "blooming", "flowery_carpet", "explosifall" -> Items.PINK_TULIP;
            case "grand_leafing", "flowing_fall" -> Items.CHERRY_SAPLING;
            case "grand_gardening", "snake", "fading_green" -> Items.VINE;
            case "peafowl", "turkey", "antlers" -> Items.FEATHER;
            case "primal_fear", "soul_slice" -> Items.SKELETON_SKULL;
            case "redstone", "blood", "bite" -> Items.REDSTONE;
            case "snow", "clouds", "fading_white", "smokey" -> Items.SNOWBALL;
            case "rainy_day", "wake", "tidal", "fading_blue" -> Items.WATER_BUCKET;
            case "rainbow", "rainbow_carpet", "fading_rainbow", "couture" -> Items.FIREWORK_STAR;
            case "lava", "lavatears" -> Items.LAVA_BUCKET;
            case "gem" -> Items.EMERALD;
            case "slimy", "pestilence" -> Items.SLIME_BALL;
            case "spirit", "soultwist" -> Items.SOUL_LANTERN;
            case "barkshatter" -> Items.OAK_LOG;
            case "jerry" -> Items.VILLAGER_SPAWN_EGG;
            default -> Items.AMETHYST_SHARD;
        };
    }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        var font = Minecraft.getInstance().font;
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean on = checked.getAsBoolean(), hover = isHoveredOrFocused();
        int edge = on ? ACCENT : hover ? 0xFF8299A2 : BORDER;
        int tint = on ? 0xFF1D382E : hover ? 0xFF333B44 : 0xFF23272E;
        round(g, x, y, w, h, 5, edge);
        round(g, x + 1, y + 1, w - 2, h - 2, 4, tint);
        int offset = 6;
        if (w >= 68 && h >= 17) {
            g.item(icon, x + 4, y + (h - 16) / 2);
            offset = 24;
        }
        boolean multiline = h >= 26 && w > 91;
        int space = Math.max(5, w - offset - (on ? 14 : 4));
        int top = y + (h - (multiline ? 19 : 9)) / 2;
        text(g, font, caption, x + offset, top, space, on ? ACCENT : TEXT);
        if (multiline) text(g, font, subtitle, x + offset, top + 11, space, MUTED);
        if (on) {
            int cx = x + w - 9, cy = y + h / 2;
            g.fill(cx - 2, cy, cx, cy + 2, ACCENT);
            g.fill(cx, cy + 1, cx + 1, cy + 3, ACCENT);
            for (int i = 0; i < 4; i++) g.fill(cx + 1 + i, cy - i, cx + 2 + i, cy - i + 2, ACCENT);
        }
    }
}
