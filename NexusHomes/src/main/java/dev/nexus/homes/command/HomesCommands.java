package dev.nexus.homes.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.homes.Home;
import dev.nexus.homes.HomeResult;
import dev.nexus.homes.HomeService;
import dev.nexus.homes.NexusHomes;
import dev.nexus.homes.menu.HomesMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Registers /homes (main command, opens the GUI), /home, /sethome and /delhome. Every name and alias can be
 * changed or disabled in config.yml under {@code commands.<id>}.
 */
public final class HomesCommands {

    private HomesCommands() {
    }

    public static void registerAll(NexusHomes plugin) {
        NexusAPI nexus = plugin.nexus();
        nexus.commands().register(homes(plugin));
        nexus.commands().register(home(plugin));
        nexus.commands().register(setHome(plugin));
        nexus.commands().register(delHome(plugin));
    }

    // ---------------------------------------------------------------- /homes

    static NexusCommand homes(NexusHomes plugin) {
        NexusAPI nexus = plugin.nexus();
        HomeService homes = plugin.homes();
        MessageBundle msg = plugin.messages();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "homes", "homes",
                List.of("nhomes"), "nexushomes.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                openMenu(plugin, ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly().executes(ctx -> openMenu(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("set").aliases("create").permission("nexushomes.command.set").playerOnly()
                .executes(ctx -> setHome(plugin, ctx.player(), ctx.arg(0, homes.settings().defaultName()))));
        cmd.addSub(SubCommand.of("buy").aliases("slot").permission("nexushomes.command.buy").playerOnly()
                .executes(ctx -> homes.buySlot(ctx.player())));
        cmd.addSub(SubCommand.of("delete").aliases("del", "remove").permission("nexushomes.command.delete").playerOnly()
                .minArgs(1).executes(ctx -> deleteHome(plugin, ctx.player(), ctx.arg(0)))
                .completes(ownHomes(plugin)));
        cmd.addSub(SubCommand.of("rename").permission("nexushomes.command.rename").playerOnly().minArgs(2)
                .executes(ctx -> {
                    HomeResult r = homes.rename(ctx.player().getUniqueId(), ctx.arg(0), ctx.arg(1));
                    feedback(plugin, ctx.player(), r, ctx.arg(0), ctx.arg(1));
                }).completes(ownHomes(plugin)));
        cmd.addSub(SubCommand.of("tp").aliases("teleport", "go").permission("nexushomes.command.tp").playerOnly()
                .minArgs(1).executes(ctx -> teleport(plugin, ctx.player(), ctx.arg(0)))
                .completes(ownHomes(plugin)));
        cmd.addSub(SubCommand.of("icon").permission("nexushomes.command.icon").playerOnly().minArgs(1)
                .executes(ctx -> {
                    Player p = ctx.player();
                    Optional<Home> home = homes.home(p.getUniqueId(), ctx.arg(0));
                    if (home.isEmpty()) {
                        msg.send(p, "error.not-found", Placeholders.of("home", ctx.arg(0)));
                        return;
                    }
                    IconPickerMenu.create(plugin, plugin.menus().getSection("icon-picker"), home.get().icon(),
                            Placeholders.of("home", home.get().name()), (clicker, material) -> {
                                HomeResult r = homes.setIcon(clicker.getUniqueId(), home.get().name(), material);
                                feedback(plugin, clicker, r, home.get().name(), IconPickerMenu.pretty(material));
                                clicker.closeInventory();
                            }).open(p);
                }).completes(ownHomes(plugin)));
        cmd.addSub(SubCommand.of("list").permission("nexushomes.command.list").executes(ctx -> {
            if (ctx.size() >= 1) {
                if (!nexus.permissions().has(ctx.sender(), "nexushomes.admin.others")) {
                    nexus.coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                withTarget(plugin, ctx, ctx.arg(0), (uuid, name) -> sendList(plugin, ctx.sender(), uuid, name));
                return;
            }
            if (!ctx.isPlayer()) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.subCommands().stream()
                        .filter(s -> s.name().equals("list")).findFirst().orElseThrow());
                return;
            }
            sendList(plugin, ctx.sender(), ctx.player().getUniqueId(), ctx.player().getName());
        }).completes(onlinePlayersIf(plugin, "nexushomes.admin.others")));
        cmd.addSub(SubCommand.of("others").aliases("of", "view").permission("nexushomes.admin.others").minArgs(1)
                .executes(ctx -> withTarget(plugin, ctx, ctx.arg(0), (uuid, name) -> {
                    if (ctx.isPlayer()) {
                        new HomesMenu(plugin, uuid, name).open(ctx.player());
                    } else {
                        sendList(plugin, ctx.sender(), uuid, name);
                    }
                })).completes(onlinePlayersIf(plugin, "nexushomes.admin.others")));
        cmd.addSub(SubCommand.of("share").permission("nexushomes.command.share").playerOnly().minArgs(2)
                .executes(ctx -> share(plugin, ctx.player(), ctx.arg(0), ctx.arg(1), true))
                .completes((sender, args) -> args.length == 1 && sender instanceof Player p ? plugin.homeNames(p.getUniqueId())
                        : args.length == 2 ? dev.nexus.core.command.PlayerArgs.online(plugin, args[1]) : List.of()));
        cmd.addSub(SubCommand.of("unshare").permission("nexushomes.command.share").playerOnly().minArgs(2)
                .executes(ctx -> share(plugin, ctx.player(), ctx.arg(0), ctx.arg(1), false))
                .completes(ownHomes(plugin)));
        cmd.addSub(SubCommand.of("shared").permission("nexushomes.command.tp").playerOnly()
                .executes(ctx -> new dev.nexus.homes.menu.SharedHomesMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("import").permission("nexushomes.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("essentials")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("import").orElseThrow());
                return;
            }
            plugin.importer().start(ctx.sender(), ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("overwrite"));
        }).completes((sender, args) -> args.length == 1 ? List.of("essentials") : args.length == 2 ? List.of("overwrite") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexushomes.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000));
        }));
        return cmd;
    }

    // ---------------------------------------------------------------- /home, /sethome, /delhome

    static NexusCommand home(NexusHomes plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "home", "home",
                List.of("h"), "nexushomes.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (!requirePlayer(plugin, ctx)) {
                return;
            }
            Player p = ctx.player();
            List<Home> list = plugin.homes().homes(p.getUniqueId());
            String mode = plugin.homes().settings().homeWithoutName();
            Optional<Home> def = plugin.homes().home(p.getUniqueId(), plugin.homes().settings().defaultName());
            if (mode.equals("default") && def.isPresent()) {
                teleport(plugin, p, def.get().name());
            } else if (list.size() == 1 && !mode.equals("menu-always")) {
                teleport(plugin, p, list.getFirst().name());
            } else {
                openMenu(plugin, p);
            }
        });
        cmd.fallback(ctx -> {
            if (requirePlayer(plugin, ctx) && plugin.nexus().permissions().has(ctx.sender(), "nexushomes.command.tp")) {
                teleport(plugin, ctx.player(), ctx.arg(0));
            } else if (ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
            }
        }, (sender, args) -> args.length == 1 && sender instanceof Player p ? plugin.homeNames(p.getUniqueId()) : List.of());
        return cmd;
    }

    static NexusCommand setHome(NexusHomes plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "sethome", "sethome",
                List.of("createhome"), "nexushomes.command.set", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                setHome(plugin, ctx.player(), plugin.homes().settings().defaultName());
            }
        });
        cmd.fallback(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                setHome(plugin, ctx.player(), ctx.arg(0));
            }
        }, (sender, args) -> List.of());
        return cmd;
    }

    static NexusCommand delHome(NexusHomes plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "delhome", "delhome",
                List.of("deletehome", "remhome"), "nexushomes.command.delete", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                plugin.messages().send(ctx.sender(), "command.delhome-usage", Placeholders.of("label", ctx.label()));
            }
        });
        cmd.fallback(ctx -> {
            if (requirePlayer(plugin, ctx)) {
                deleteHome(plugin, ctx.player(), ctx.arg(0));
            }
        }, (sender, args) -> args.length == 1 && sender instanceof Player p ? plugin.homeNames(p.getUniqueId()) : List.of());
        return cmd;
    }

    // ---------------------------------------------------------------- shared actions

    public static void openMenu(NexusHomes plugin, Player player) {
        new HomesMenu(plugin, player.getUniqueId(), player.getName()).open(player);
    }

    static void setHome(NexusHomes plugin, Player player, String name) {
        HomeResult r = plugin.homes().set(player.getUniqueId(), name, player.getLocation(), player);
        feedback(plugin, player, r, name, null);
    }

    static void deleteHome(NexusHomes plugin, Player player, String name) {
        Optional<Home> home = plugin.homes().home(player.getUniqueId(), name);
        HomeResult r = plugin.homes().delete(player.getUniqueId(), name);
        feedback(plugin, player, r, home.map(Home::name).orElse(name), null);
    }

    /** Shares a home with a player (or stops sharing it). Stage 5. */
    static void share(NexusHomes plugin, Player owner, String homeName, String target, boolean share) {
        Optional<Home> home = plugin.homes().home(owner.getUniqueId(), homeName);
        if (home.isEmpty()) {
            plugin.messages().send(owner, "error.not-found", Placeholders.of("home", homeName));
            return;
        }
        dev.nexus.core.command.PlayerArgs.resolve(plugin, plugin.nexus(), owner, target, (uuid, name) -> {
            if (uuid.equals(owner.getUniqueId())) {
                plugin.messages().send(owner, "share.self");
                return;
            }
            plugin.homes().share(owner.getUniqueId(), home.get().name(), uuid, share).thenAccept(changed ->
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        Placeholders ph = Placeholders.of("home", home.get().name(), "player", name);
                        plugin.messages().send(owner, share ? "share.shared" : (changed ? "share.unshared" : "share.not-shared"), ph);
                        Player other = plugin.getServer().getPlayer(uuid);
                        if (other != null && share) {
                            plugin.messages().send(other, "share.received", Placeholders.of("home", home.get().name(),
                                    "player", owner.getName()));
                        }
                    }));
        });
    }

    static void teleport(NexusHomes plugin, Player player, String name) {
        int colon = name.indexOf(':');
        if (colon > 0) {
            // owner:home = a home shared with this player (Stage 5)
            Optional<Home> shared = plugin.homes().sharedHome(player.getUniqueId(), name.substring(0, colon), name.substring(colon + 1));
            if (shared.isEmpty()) {
                plugin.messages().send(player, "error.not-found", Placeholders.of("home", name));
                plugin.nexus().sounds().play(player, "error");
                return;
            }
            plugin.homes().teleport(player, shared.get());
            return;
        }
        Optional<Home> home = plugin.homes().home(player.getUniqueId(), name);
        if (home.isEmpty()) {
            plugin.messages().send(player, "error.not-found", Placeholders.of("home", name));
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        plugin.homes().teleport(player, home.get());
    }

    static void feedback(NexusHomes plugin, Player player, HomeResult result, String name, String extra) {
        plugin.homes().report(player, result, name, extra);
        plugin.nexus().sounds().play(player, result.success() ? "success" : "error");
        if (result.success()) {
            dev.nexus.menus.NexusMenus.service().refreshMenus(m -> m instanceof HomesMenu hm && hm.homeOwner().equals(player.getUniqueId()));
        }
    }

    static void sendList(NexusHomes plugin, CommandSender sender, UUID owner, String ownerName) {
        MessageBundle msg = plugin.messages();
        List<Home> list = plugin.homes().homes(owner);
        msg.send(sender, "command.list-header", Placeholders.of("player", ownerName, "count", list.size()));
        if (list.isEmpty()) {
            msg.send(sender, "command.list-empty", Placeholders.of("player", ownerName));
        }
        for (Home h : list) {
            msg.send(sender, "command.list-entry", Placeholders.create()
                    .add("home", h.name()).add("world", h.location().world())
                    .add("x", (long) Math.floor(h.location().x()))
                    .add("y", (long) Math.floor(h.location().y()))
                    .add("z", (long) Math.floor(h.location().z())));
        }
    }

    /** Resolves a player name (online or stored by NexusCore), loads their homes, then runs the action on the main thread. */
    static void withTarget(NexusHomes plugin, CommandContext ctx, String name, BiConsumer<UUID, String> action) {
        CommandSender sender = ctx.sender();
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            plugin.homes().load(online.getUniqueId()).thenRun(() -> action.accept(online.getUniqueId(), online.getName()));
            return;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            return;
        }
        plugin.nexus().players().lookup(name).thenAccept(found -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (found.isEmpty()) {
                plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
                return;
            }
            UUID uuid = found.get().uuid();
            String realName = found.get().name();
            plugin.homes().load(uuid).whenComplete((homes, error) -> {
                if (error != null) {
                    plugin.getLogger().warning("Could not load homes of " + realName + ": " + error);
                    plugin.nexus().coreMessages().send(sender, "general.command-error");
                    return;
                }
                action.accept(uuid, realName);
            });
        }));
    }

    private static boolean requirePlayer(NexusHomes plugin, CommandContext ctx) {
        if (ctx.isPlayer()) {
            return true;
        }
        plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
        return false;
    }

    private static java.util.function.BiFunction<CommandSender, String[], List<String>> ownHomes(NexusHomes plugin) {
        return (sender, args) -> args.length == 1 && sender instanceof Player p ? plugin.homeNames(p.getUniqueId()) : List.of();
    }

    private static java.util.function.BiFunction<CommandSender, String[], List<String>> onlinePlayersIf(NexusHomes plugin, String node) {
        return (sender, args) -> {
            List<String> out = new ArrayList<>();
            if (args.length == 1 && plugin.nexus().permissions().has(sender, node)) {
                plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
            }
            return out;
        };
    }
}
