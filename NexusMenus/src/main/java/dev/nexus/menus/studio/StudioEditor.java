package dev.nexus.menus.studio;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.NexusMenus;
import org.bukkit.entity.Player;

import java.io.IOException;

/** Saving and resetting from the editor: file work runs off the main thread, menus refresh back on it. */
public final class StudioEditor {

    private StudioEditor() {
    }

    /** Writes the draft. Menus build their layout when they open, so players see the change the next time they open the menu. */
    public static void save(NexusMenus plugin, Player player, StudioSession session, Runnable done) {
        MenuRegistry.Entry entry = session.entry();
        MenuCustomization draft = session.draft();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                plugin.studioStore().save(entry.plugin(), entry.path(), draft);
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    session.markSaved();
                    plugin.messages().send(player, "studio.saved", Placeholders.of("menu", entry.path()));
                    done.run();
                });
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Could not save the customisation of " + entry.id() + ": " + e.getMessage());
                plugin.getServer().getScheduler().runTask(plugin, () ->
                        plugin.messages().send(player, "studio.save-failed", Placeholders.of("reason", String.valueOf(e.getMessage()))));
            }
        });
    }

    /** Removes the saved customisation (backed up first) and clears the draft. */
    public static void reset(NexusMenus plugin, Player player, StudioSession session, Runnable done) {
        MenuRegistry.Entry entry = session.entry();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                plugin.studioStore().reset(entry.plugin(), entry.path());
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    session.change(MenuCustomization.EMPTY);
                    session.markSaved();
                    plugin.messages().send(player, "studio.reset-done", Placeholders.of("menu", entry.path()));
                    done.run();
                });
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Could not reset the customisation of " + entry.id() + ": " + e.getMessage());
                plugin.getServer().getScheduler().runTask(plugin, () ->
                        plugin.messages().send(player, "studio.save-failed", Placeholders.of("reason", String.valueOf(e.getMessage()))));
            }
        });
    }

    /** Reads the menu's backups off the main thread, then opens the list. */
    public static void openBackups(NexusMenus plugin, Player player, StudioSession session, dev.nexus.menus.Menu parent) {
        MenuRegistry.Entry entry = session.entry();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            java.util.List<StudioBackupsMenu.Backup> found = new java.util.ArrayList<>();
            try {
                for (java.nio.file.Path file : plugin.studioStore().backups(entry.plugin(), entry.path())) {
                    String name = file.getFileName().toString();
                    try {
                        found.add(new StudioBackupsMenu.Backup(name.substring(0, name.length() - 4), plugin.studioStore().readBackup(file)));
                    } catch (IOException e) {
                        plugin.getLogger().warning("Skipping unreadable backup " + file + ": " + e.getMessage());
                    }
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Could not list backups of " + entry.id() + ": " + e.getMessage());
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (found.isEmpty()) {
                    plugin.messages().send(player, "studio.no-backups");
                    return;
                }
                new StudioBackupsMenu(plugin, session, found).parent(parent).open(player);
            });
        });
    }
}
