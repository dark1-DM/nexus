package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import org.bukkit.plugin.Plugin;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Plugins that have a data folder; a click lists that folder's configuration files (names only, never contents). */
public final class ConfigPluginsMenu extends ListMenu {

    private final List<String> names;

    public ConfigPluginsMenu(PmGui gui, GuiData data) {
        super(gui, "configs", Placeholders.create(), true);
        this.names = Arrays.stream(gui.plugin().getServer().getPluginManager().getPlugins())
                .filter(p -> Files.isDirectory(p.getDataFolder().toPath())).map(Plugin::getName)
                .sorted(Comparator.comparing(String::toLowerCase)).toList();
    }

    public List<String> names() {
        return names;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (String name : names) {
            if (!matches(name)) {
                continue;
            }
            out.add(MenuItem.of(template.item("config-plugin-item", Placeholders.create().add("name", name)), click -> {
                if (allowed(click, "pluginmanager.config")) {
                    gui.configFiles(click.player(), name, this);
                }
            }));
        }
        return out;
    }
}
