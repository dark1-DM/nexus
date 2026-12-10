package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.config.ConfigFileInfo;
import dev.nexus.pluginmanager.config.ConfigScanner;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The configuration files of one plugin, with a YAML check and a backup button. File contents are never read for display. */
public final class ConfigFilesMenu extends ListMenu {

    private final String pluginName;
    private final Path folder;
    private final ConfigScanner.Result result;
    private final PmGui.Busy busy = new PmGui.Busy();

    public ConfigFilesMenu(PmGui gui, String pluginName, Path folder, ConfigScanner.Result result) {
        super(gui, "config-files", Placeholders.create().add("name", pluginName), true);
        this.pluginName = pluginName;
        this.folder = folder;
        this.result = result;
    }

    public ConfigScanner.Result result() {
        return result;
    }

    @Override
    protected List<MenuItem> entries() {
        long now = System.currentTimeMillis();
        List<MenuItem> out = new ArrayList<>();
        for (ConfigFileInfo f : result.files()) {
            if (!matches(f.path())) {
                continue;
            }
            out.add(MenuItem.display(template.item("file-item", Placeholders.create().add("path", f.path())
                    .add("kb", Math.max(1, f.size() / 1024)).add("ago", gui.ago(now - f.modified())))));
        }
        return out;
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("count", result.files().size());
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("validate", this::validate, "backup-now", this::backup);
    }

    private void validate(MenuClick click) {
        var player = click.player();
        if (!allowed(click, "pluginmanager.config") || !busy.tryStart()) {
            return;
        }
        gui.tell(player, "working", Placeholders.create());
        gui.async(() -> ConfigScanner.validateYaml(folder, result.files()), problems -> {
            busy.finish();
            List<LinesMenu.Line> lines = new ArrayList<>();
            if (problems.isEmpty()) {
                lines.add(new LinesMenu.Line(Material.LIME_CONCRETE, "<#5CE1A0>" + gui.text("yaml-ok"), List.of(), Placeholders.create()));
            }
            for (var problem : problems) {
                lines.add(new LinesMenu.Line(Material.RED_CONCRETE, "<#FF5C7A><path>", List.of("<gray><message>"),
                        Placeholders.create().add("path", problem.path()).add("message", problem.message())));
            }
            if (player.isOnline()) {
                child(click, new LinesMenu(gui, pluginName + " - " + gui.text("heading-yaml"), lines));
            }
        }, error -> {
            busy.finish();
            gui.tell(player, "failed", Placeholders.create().add("message", error));
        });
    }

    private void backup(MenuClick click) {
        var player = click.player();
        if (!allowed(click, "pluginmanager.backup") || !busy.tryStart()) {
            return;
        }
        Plugin target = gui.plugin().getServer().getPluginManager().getPlugin(pluginName);
        if (target == null) {
            busy.finish();
            gui.tell(player, "no-such-plugin", Placeholders.create().add("name", pluginName));
            return;
        }
        String version = target.getPluginMeta().getVersion();
        gui.tell(player, "working", Placeholders.create());
        gui.async(() -> gui.plugin().backups().create(pluginName, version, folder, "created in the GUI"), info -> {
            busy.finish();
            gui.plugin().nexus().audit().record(player, gui.plugin(), "pluginmanager.backup.create", pluginName, info.id());
            gui.tell(player, "backup-created", Placeholders.create().add("id", info.id()).add("files", info.fileCount()));
        }, error -> {
            busy.finish();
            gui.tell(player, "failed", Placeholders.create().add("message", error));
        });
    }
}
