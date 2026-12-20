package dev.nexus.menus.studio;

import dev.nexus.menus.NexusMenus;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Optional;

/** Entry point to GUI Studio's shared state: the customisation store and the menu registry. */
public final class Studio {

    private Studio() {
    }

    /** The server owner's customisation for the menu at {@code section}, or null when there is none. */
    public static MenuCustomization stored(ConfigurationSection section) {
        NexusMenus menus = NexusMenus.get();
        if (menus == null || menus.studioStore() == null || section.getCurrentPath() == null) {
            return null;
        }
        String plugin = MenuRegistry.ownerOf(section);
        if (plugin == null) {
            return null;
        }
        Optional<MenuCustomization> found = menus.studioStore().find(plugin, section.getCurrentPath());
        return found.orElse(null);
    }

    public static void warn(ConfigurationSection section, List<String> notes) {
        NexusMenus menus = NexusMenus.get();
        if (menus != null) {
            for (String note : notes) {
                menus.getLogger().warning("GUI customisation of " + section.getCurrentPath() + ": " + note);
            }
        }
    }
}
