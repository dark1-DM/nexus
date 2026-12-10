package dev.nexus.mobs.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mobs.MobDefinition;
import dev.nexus.mobs.MobService;
import dev.nexus.mobs.MobStore;
import dev.nexus.mobs.NexusMobs;
import dev.nexus.mobs.TrackedMob;
import dev.nexus.mobs.menu.CatalogMenu;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/** Registers /mobs. */
public final class MobCommands {

    private MobCommands() {
    }

    public static void registerAll(NexusMobs plugin) {
        NexusCommand cmd = build(plugin);
        if (cmd != null) {
            plugin.nexus().commands().register(cmd);
        }
    }

    private static String num(Double d) {
        return d == null ? "default" : String.format(Locale.ROOT, "%.0f", d);
    }

    static NexusCommand build(NexusMobs plugin) {
        MessageBundle msg = plugin.messages();
        MobService mobs = plugin.mobs();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "mobs", "mobs", List.of("nmobs", "custommobs"), "nexusmobs.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new CatalogMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"list"});
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            msg.send(ctx.sender(), "info.list-header", Placeholders.of("count", mobs.definitions().size(), "alive", mobs.alive(), "max", mobs.settings().maxAlive()));
            for (MobDefinition d : mobs.definitions().values()) {
                msg.send(ctx.sender(), "info.list-line", Placeholders.of("id", d.id(), "type", d.type().name(), "alive", mobs.alive(d.id())));
            }
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            var d = mobs.definition(ctx.arg(0));
            if (d.isEmpty()) {
                msg.send(ctx.sender(), "error.unknown-mob", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            MobDefinition def = d.get();
            msg.send(ctx.sender(), "info.detail", Placeholders.create().add("id", def.id()).add("type", def.type().name()).add("health", num(def.health()))
                    .add("damage", num(def.damage())).add("loot", def.lootTable().isBlank() ? "none" : def.lootTable()).add("alive", mobs.alive(def.id())));
        }).completes((s, a) -> a.length == 1 ? List.copyOf(mobs.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("spawn").permission("nexusmobs.spawn").minArgs(1).executes(ctx -> {
            if (!ctx.isPlayer()) {
                msg.send(ctx.sender(), "error.need-player");
                return;
            }
            Player p = ctx.player();
            int count = 1;
            if (ctx.size() > 1) {
                try {
                    count = Math.max(1, Math.min(20, Integer.parseInt(ctx.arg(1))));
                } catch (NumberFormatException ignored) {
                    count = 1;
                }
            }
            Location at = lookTarget(p);
            int made = 0;
            MobService.SpawnResult last = null;
            for (int i = 0; i < count; i++) {
                last = mobs.spawn(ctx.arg(0), at, TrackedMob.Source.COMMAND, null);
                if (!last.ok()) {
                    break;
                }
                made++;
            }
            if (made == 0) {
                msg.send(p, "error." + last.status().name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("id", ctx.arg(0)));
                return;
            }
            plugin.nexus().audit().record(p, plugin, "mobs.spawn", ctx.arg(0), String.valueOf(made));
            msg.send(p, "info.spawned", Placeholders.of("id", ctx.arg(0), "count", made));
        }).completes((s, a) -> a.length == 1 ? List.copyOf(mobs.definitions().keySet()) : List.of()));
        cmd.addSub(SubCommand.of("kill").permission("nexusmobs.kill").minArgs(1).executes(ctx -> {
            boolean all = ctx.arg(0).equalsIgnoreCase("all");
            String id = ctx.arg(0).toLowerCase(Locale.ROOT);
            int n = mobs.remove(t -> all || t.def().id().equals(id));
            plugin.nexus().audit().record(ctx.sender(), plugin, "mobs.kill", ctx.arg(0), String.valueOf(n));
            msg.send(ctx.sender(), "info.killed", Placeholders.of("count", n));
        }).completes((s, a) -> a.length == 1 ? java.util.stream.Stream.concat(java.util.stream.Stream.of("all"), mobs.definitions().keySet().stream()).toList() : List.of()));
        cmd.addSub(SubCommand.of("spawner").permission("nexusmobs.spawners").minArgs(1).executes(ctx -> {
            String action = ctx.arg(0).toLowerCase(Locale.ROOT);
            try {
                switch (action) {
                    case "add" -> {
                        if (!ctx.isPlayer() || ctx.size() < 2) {
                            msg.send(ctx.sender(), "error.need-player");
                            return;
                        }
                        if (mobs.definition(ctx.arg(1)).isEmpty()) {
                            msg.send(ctx.sender(), "error.unknown-mob", Placeholders.of("id", ctx.arg(1)));
                            return;
                        }
                        int radius = ctx.size() > 2 ? parse(ctx.arg(2), 4) : 4;
                        int max = ctx.size() > 3 ? parse(ctx.arg(3), 3) : 3;
                        int cooldown = ctx.size() > 4 ? parse(ctx.arg(4), 20) : 20;
                        var row = plugin.spawners().add(ctx.arg(1).toLowerCase(Locale.ROOT), ctx.player().getLocation(), radius, max, cooldown, 24);
                        plugin.nexus().audit().record(ctx.sender(), plugin, "mobs.spawner.add", row.id(), "");
                        msg.send(ctx.sender(), "info.spawner-added", Placeholders.of("id", row.id()));
                    }
                    case "remove" -> {
                        if (ctx.size() < 2 || plugin.spawners().get(ctx.arg(1)).isEmpty()) {
                            msg.send(ctx.sender(), "error.no-spawner", Placeholders.of("id", ctx.size() > 1 ? ctx.arg(1) : "?"));
                            return;
                        }
                        plugin.spawners().remove(ctx.arg(1));
                        plugin.nexus().audit().record(ctx.sender(), plugin, "mobs.spawner.remove", ctx.arg(1), "");
                        msg.send(ctx.sender(), "info.spawner-removed", Placeholders.of("id", ctx.arg(1)));
                    }
                    default -> {
                        List<MobStore.SpawnerRow> all = plugin.spawners().all();
                        msg.send(ctx.sender(), "info.spawner-header", Placeholders.of("count", all.size()));
                        for (MobStore.SpawnerRow r : all) {
                            msg.send(ctx.sender(), "info.spawner-line", Placeholders.create().add("id", r.id()).add("def", r.def()).add("world", r.world())
                                    .add("x", r.x()).add("y", r.y()).add("z", r.z()).add("alive", mobs.aliveOfSpawner(r.id())).add("max", r.max()));
                        }
                    }
                }
            } catch (SQLException e) {
                msg.send(ctx.sender(), "error.db");
            }
        }).completes((s, a) -> a.length == 1 ? List.of("add", "remove", "list") : a.length == 2 && a[0].equalsIgnoreCase("add")
                ? List.copyOf(mobs.definitions().keySet()) : a.length == 2 && a[0].equalsIgnoreCase("remove")
                ? plugin.spawners().all().stream().map(MobStore.SpawnerRow::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusmobs.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "info.reloaded", Placeholders.of("count", mobs.definitions().size()));
            for (String problem : plugin.problems()) {
                msg.send(ctx.sender(), "info.reload-problem", Placeholders.of("problem", problem));
            }
        }));
        return cmd;
    }

    /** The block the player looks at (up to 30 blocks), else their own spot. */
    private static Location lookTarget(Player p) {
        try {
            var block = p.getTargetBlockExact(30);
            if (block != null) {
                return block.getLocation().add(0.5, 1, 0.5);
            }
        } catch (RuntimeException ignored) {
            // no line of sight available (test server)
        }
        return p.getLocation();
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
