package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.config.BackupInfo;

import java.util.ArrayList;
import java.util.List;

/** Existing backups, newest first; a click opens one backup (verify, restore, delete). */
public final class BackupsMenu extends ListMenu {

    private final List<BackupInfo> backups;

    public BackupsMenu(PmGui gui, List<BackupInfo> backups, String pluginFilter) {
        super(gui, "backups", Placeholders.create().add("scope", pluginFilter == null || pluginFilter.isBlank() ? "All plugins" : pluginFilter), true);
        this.backups = List.copyOf(backups);
    }

    public List<BackupInfo> backups() {
        return backups;
    }

    @Override
    protected List<MenuItem> entries() {
        long now = System.currentTimeMillis();
        List<MenuItem> out = new ArrayList<>();
        for (BackupInfo b : backups) {
            if (!matches(b.plugin(), b.id(), b.note(), b.pluginVersion())) {
                continue;
            }
            out.add(MenuItem.of(template.item("backup-item", BackupMenu.placeholders(gui, b, now)), click -> {
                if (allowed(click, "pluginmanager.backup")) {
                    child(click, new BackupMenu(gui, b));
                }
            }));
        }
        return out;
    }
}
