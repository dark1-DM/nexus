package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.pluginmanager.config.BackupInfo;
import dev.nexus.pluginmanager.config.BackupManager;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * One backup. Verify only reads. Restore and delete each need their own permission, show what will happen in a
 * confirmation menu, and check the permission again when confirmed.
 */
public final class BackupMenu extends Menu {

    private final PmGui gui;
    private final BackupInfo backup;
    private final MenuTemplate template;
    private final PmGui.Busy busy = new PmGui.Busy();

    public BackupMenu(PmGui gui, BackupInfo backup) {
        this(gui, backup, gui.template("backup"));
    }

    private BackupMenu(PmGui gui, BackupInfo backup, MenuTemplate template) {
        super(gui.plugin(), template.title(Placeholders.create().add("id", backup.id())), template.rows());
        this.gui = gui;
        this.backup = backup;
        this.template = template;
        template.configure(this);
    }

    public BackupInfo backup() {
        return backup;
    }

    static Placeholders placeholders(PmGui gui, BackupInfo b, long now) {
        return Placeholders.create().add("plugin", b.plugin()).add("version", b.pluginVersion()).add("id", b.id())
                .add("ago", gui.ago(now - b.created())).add("files", b.fileCount()).add("kb", Math.max(1, b.zipBytes() / 1024))
                .add("note", b.note().isEmpty() ? "-" : b.note());
    }

    @Override
    protected void render() {
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        handlers.put("verify", this::verify);
        handlers.put("restore", this::restore);
        handlers.put("delete", this::delete);
        template.apply(this, placeholders(gui, backup, System.currentTimeMillis()), handlers);
    }

    private void fail(Player player, String error) {
        busy.finish();
        gui.tell(player, "failed", Placeholders.create().add("message", error));
    }

    private void verify(MenuClick click) {
        Player player = click.player();
        if (!gui.check(player, "pluginmanager.backup") || !busy.tryStart()) {
            return;
        }
        gui.tell(player, "working", Placeholders.create());
        gui.async(() -> gui.plugin().backups().verify(backup.id()), result -> {
            busy.finish();
            List<LinesMenu.Line> lines = new ArrayList<>();
            if (result.ok()) {
                lines.add(new LinesMenu.Line(Material.LIME_CONCRETE, "<#5CE1A0>" + gui.text("verify-ok"),
                        List.of("<gray>" + result.files() + " file(s) match their checksums"), Placeholders.create()));
            }
            for (String problem : result.problems()) {
                lines.add(new LinesMenu.Line(Material.RED_CONCRETE, "<#FF5C7A><problem>", List.of(),
                        Placeholders.create().add("problem", problem)));
            }
            if (player.isOnline()) {
                LinesMenu menu = new LinesMenu(gui, gui.text("heading-verify") + " " + backup.id(), lines);
                menu.parent(this);
                menu.open(player);
            }
        }, error -> fail(player, error));
    }

    private Plugin target() {
        return gui.plugin().getServer().getPluginManager().getPlugin(backup.plugin());
    }

    private void restore(MenuClick click) {
        Player player = click.player();
        if (!gui.check(player, "pluginmanager.backup.restore") || !busy.tryStart()) {
            return;
        }
        Plugin target = target();
        if (target == null) {
            busy.finish();
            gui.tell(player, "restore-not-loaded", Placeholders.create().add("plugin", backup.plugin()));
            return;
        }
        var folder = target.getDataFolder().toPath();
        gui.tell(player, "working", Placeholders.create());
        gui.async(() -> gui.plugin().backups().plan(backup.id(), folder), plan -> {
            busy.finish();
            if (!player.isOnline()) {
                return;
            }
            ConfirmMenu.builder(gui.plugin())
                    .question(gui.text("confirm-restore"))
                    .placeholders(Placeholders.create().add("id", backup.id()).add("plugin", backup.plugin())
                            .add("new", plan.count(BackupManager.Status.NEW)).add("changed", plan.count(BackupManager.Status.CHANGED))
                            .add("same", plan.count(BackupManager.Status.SAME)))
                    .parent(this)
                    .onConfirm(p -> doRestore(p, folder))
                    .open(player);
        }, error -> fail(player, error));
    }

    private void doRestore(Player player, java.nio.file.Path folder) {
        if (!gui.check(player, "pluginmanager.backup.restore") || !busy.tryStart()) {
            return;
        }
        Plugin target = target();
        if (target == null) {
            busy.finish();
            gui.tell(player, "restore-not-loaded", Placeholders.create().add("plugin", backup.plugin()));
            return;
        }
        String version = target.getPluginMeta().getVersion();
        gui.tell(player, "working", Placeholders.create());
        gui.async(() -> gui.plugin().backups().restore(backup.id(), folder, version), result -> {
            busy.finish();
            gui.plugin().nexus().audit().record(player, gui.plugin(), "pluginmanager.backup.restore", backup.plugin(),
                    backup.id() + " (GUI), pre-restore backup " + result.preRestoreBackup());
            gui.tell(player, "restored", Placeholders.create().add("written", result.written()).add("unchanged", result.unchanged())
                    .add("pre", result.preRestoreBackup() == null ? "-" : result.preRestoreBackup()));
            player.closeInventory();
        }, error -> fail(player, error));
    }

    private void delete(MenuClick click) {
        Player player = click.player();
        if (!gui.check(player, "pluginmanager.backup.delete")) {
            return;
        }
        ConfirmMenu.builder(gui.plugin())
                .question(gui.text("confirm-delete"))
                .placeholders(Placeholders.create().add("id", backup.id()).add("plugin", backup.plugin()))
                .parent(this)
                .onConfirm(p -> {
                    if (!gui.check(p, "pluginmanager.backup.delete") || !busy.tryStart()) {
                        return;
                    }
                    gui.async(() -> {
                        gui.plugin().backups().delete(backup.id());
                        return Boolean.TRUE;
                    }, ok -> {
                        busy.finish();
                        gui.plugin().nexus().audit().record(p, gui.plugin(), "pluginmanager.backup.delete", backup.plugin(), backup.id() + " (GUI)");
                        gui.tell(p, "deleted", Placeholders.create().add("id", backup.id()));
                        p.closeInventory();
                    }, error -> fail(p, error));
                })
                .open(player);
    }
}
