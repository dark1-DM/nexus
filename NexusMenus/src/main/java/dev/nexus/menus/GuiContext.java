package dev.nexus.menus;

import dev.nexus.core.item.ItemPresets;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.util.SoundService;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.Locale;

/**
 * Shared GUI settings from NexusMenus' {@code menus.yml}: item presets (the Nexus theme), default menu sounds and
 * the messages menus use. Set by NexusMenus on enable and reload.
 */
public final class GuiContext {

    private static volatile ConfigurationSection presets = new MemoryConfiguration();
    private static volatile ConfigurationSection menus = new MemoryConfiguration();
    private static volatile SoundService sounds = new SoundService();
    private static volatile MessageBundle messages;
    private static volatile String openSound = "menu-open";
    private static volatile String clickSound = "click";
    private static volatile String errorSound = "error";

    private GuiContext() {
    }

    public static void configure(ConfigurationSection presetSection, ConfigurationSection menuSection,
                                 SoundService soundService, MessageBundle coreMessages,
                                 String open, String click, String error) {
        presets = presetSection != null ? presetSection : new MemoryConfiguration();
        ItemPresets.set(presets);
        menus = menuSection != null ? menuSection : new MemoryConfiguration();
        sounds = soundService;
        messages = coreMessages;
        openSound = open;
        clickSound = click;
        errorSound = error;
    }

    /** A preset item definition such as {@code back}, {@code close} or {@code filler}; null if unknown. */
    public static ConfigurationSection preset(String name) {
        return name == null ? null : presets.getConfigurationSection(name.toLowerCase(Locale.ROOT));
    }

    private static volatile ConfigurationSection layoutPresets = new MemoryConfiguration();

    /** Sets the {@code layout-presets} section of NexusMenus' menus.yml. */
    public static void layoutPresets(ConfigurationSection section) {
        layoutPresets = section != null ? section : new MemoryConfiguration();
    }

    /** A layout preset ({@code layout-presets.<name>}: layout + items), or null. Stage 5. */
    public static ConfigurationSection layoutPreset(String name) {
        return layoutPresets.getConfigurationSection(name.toLowerCase(Locale.ROOT));
    }

    /** A shared menu layout from NexusMenus' menus.yml ({@code menus.<name>}), e.g. {@code confirm}. */
    public static ConfigurationSection menu(String name) {
        return menus.getConfigurationSection(name);
    }

    public static SoundService sounds() {
        return sounds;
    }

    public static MessageBundle messages() {
        return messages;
    }

    public static String openSound() {
        return openSound;
    }

    public static String clickSound() {
        return clickSound;
    }

    public static String errorSound() {
        return errorSound;
    }

    /** See {@link ItemPresets#resolve(ConfigurationSection)}. */
    public static ConfigurationSection resolve(ConfigurationSection section) {
        return ItemPresets.resolve(section);
    }
}
