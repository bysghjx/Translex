package top.iencand.translex.client.keybinding;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.Environment;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyMapping.Category;
import net.minecraft.resources.Identifier;
import top.iencand.translex.client.web.ConsoleBroadcaster;

/**
 * Translex client key bindings.
 */
@Environment(EnvType.CLIENT)
public final class ModKeybindings {

    public static boolean isCtrlDown() {
        return InputConstants.isKeyDown(InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL);
    }

    public static final Category GENERAL_CATEGORY = Category.register(
            Identifier.fromNamespaceAndPath("translex", "general")
    );

    public static final KeyMapping SHAFT_JOIN = shaft("join", InputConstants.KEY_G);
    public static final KeyMapping SHAFT_PREV = shaft("prev", InputConstants.KEY_UP);
    public static final KeyMapping SHAFT_NEXT = shaft("next", InputConstants.KEY_DOWN);
    public static final KeyMapping RECORD_RUNE_TARGET = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.translex.record_rune_target", InputConstants.Type.KEYBOARD,
                    InputConstants.UNKNOWN.getValue(), GENERAL_CATEGORY));
    public static final KeyMapping RUNE_WARDROBE = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.translex.rune_wardrobe", InputConstants.Type.KEYBOARD,
                    InputConstants.UNKNOWN.getValue(), GENERAL_CATEGORY));

    private static KeyMapping shaft(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.translex.shaft." + name, InputConstants.Type.KEYBOARD, code, GENERAL_CATEGORY));
    }

    public static final KeyMapping TRANSLATE_LORE_KEY = KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                    "key.translex.translate_lore",
                    InputConstants.Type.KEYBOARD,
                    InputConstants.KEY_P,
                    GENERAL_CATEGORY
            )
    );

    public static final KeyMapping CONFIG_SHORTCUT_KEY = KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                    "key.translex.config_shortcut",
                    InputConstants.Type.KEYBOARD,
                    InputConstants.KEY_F8,
                    GENERAL_CATEGORY
            )
    );

    public static final KeyMapping SHOW_ORIGINAL_KEY = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.translex.show_original", InputConstants.Type.KEYBOARD,
                    InputConstants.KEY_LALT, GENERAL_CATEGORY));

    /** Inventory screens consume key events before the normal gameplay key state is updated. */
    public static boolean showingOriginal() {
        var client = net.minecraft.client.Minecraft.getInstance();
        if (SHOW_ORIGINAL_KEY.isUnbound() || !client.isWindowActive()) return false;
        var key = KeyMappingHelper.getBoundKeyOf(SHOW_ORIGINAL_KEY);
        if (key.getType() == InputConstants.Type.MOUSE) {
            // SDL numbers mouse buttons from 1, but the button mask begins at bit 0.
            int buttons = org.lwjgl.sdl.SDLMouse.SDL_GetMouseState(null, null);
            return (buttons & (1 << (key.getValue() - 1))) != 0;
        }
        return key.getType() == InputConstants.Type.KEYBOARD
                ? InputConstants.isKeyDown(key.getValue()) : SHOW_ORIGINAL_KEY.isDown();
    }

    /**
     * Registered only when debug mode is enabled at client startup.
     * In normal use this key does not appear in Minecraft's controls.
     */
    public static KeyMapping HARVEST_KEY;

    public static void register(boolean debug) {
        if (debug) {
            HARVEST_KEY = KeyMappingHelper.registerKeyMapping(
                    new KeyMapping(
                            "key.translex.harvest",
                            InputConstants.Type.KEYBOARD,
                            InputConstants.UNKNOWN.getValue(),
                            GENERAL_CATEGORY
                    )
            );
        }
        ConsoleBroadcaster.broadcast("DEBUG", "Translex key bindings registered");
    }

    private ModKeybindings() {
    }
}
