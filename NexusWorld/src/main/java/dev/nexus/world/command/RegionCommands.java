package dev.nexus.world.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.importer.WorldGuardImporter;
import dev.nexus.world.menu.FlagsMenu;
import dev.nexus.world.menu.RegionMenu;
import dev.nexus.world.menu.RegionsMenu;
import dev.nexus.world.region.Region;
import dev.nexus.world.region.RegionFlag;
import dev.nexus.world.region.RegionManager;
import dev.nexus.world.region.Shape;
import dev.nexus.world.select.Selection;
import dev.nexus.world.select.WorldEditSelections;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** {@code /region} (aliases {@code /nregion}, {@code /nrg}): every region action, also reachable from the GUI. */
public final class RegionCommands {

    private RegionCommands() {
    }

    public static void registerAll(NexusWorld plugin) {
        plugin.nexus().commands().register(region(plugin));
    }

    static NexusCommand region(NexusWorld plugin) {
        NexusAPI nexus = plugin.nexus();
        MessageBundle msg = plugin.messages();
        RegionManager regions = plugin.regions();
        NexusCommand cmd = nexus.commands().create(plugin, plugin.settingsFile(), "region", "region",
                List.of("nregion", "nrg"), "nexusworld.command.use", msg);
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new RegionsMenu(plugin, ctx.player().getWorld().getName()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly()
                .executes(ctx -> new RegionsMenu(plugin, ctx.player().getWorld().getName()).open(ctx.player())));
        cmd.addSub(SubCommand.of("wand").permission("nexusworld.wand").playerOnly().executes(ctx -> {
            ctx.player().getInventory().addItem(plugin.createWand(ctx.player()));
            msg.send(ctx.player(), "wand.given");
        }));
        cmd.addSub(SubCommand.of("pos1").permission("nexusworld.wand").playerOnly().executes(ctx -> {
            Location l = ctx.player().getLocation();
            plugin.selection(ctx.player()).pos1(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            msg.send(ctx.player(), "wand.pos1", xyz(l));
        }));
        cmd.addSub(SubCommand.of("pos2").permission("nexusworld.wand").playerOnly().executes(ctx -> {
            Location l = ctx.player().getLocation();
            plugin.selection(ctx.player()).pos2(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            msg.send(ctx.player(), "wand.pos2", xyz(l));
        }));
        cmd.addSub(SubCommand.of("point").permission("nexusworld.wand").playerOnly().executes(ctx -> {
            Location l = ctx.player().getLocation();
            int n = plugin.selection(ctx.player()).addPoint(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
            msg.send(ctx.player(), "wand.point", xyz(l).add("count", n));
        }));
        cmd.addSub(SubCommand.of("clear").aliases("deselect").permission("nexusworld.wand").playerOnly().executes(ctx -> {
            plugin.selection(ctx.player()).clear();
            msg.send(ctx.player(), "wand.cleared");
        }));
        cmd.addSub(SubCommand.of("define").aliases("create").permission("nexusworld.command.define").playerOnly().minArgs(1)
                .executes(ctx -> define(plugin, ctx.player(), ctx.arg(0), null)));
        cmd.addSub(SubCommand.of("redefine").aliases("update").permission("nexusworld.command.define").playerOnly()
                .minArgs(1).executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> define(plugin, ctx.player(), r.id(), r)))
                .completes(ids(plugin)));
        cmd.addSub(SubCommand.of("global").permission("nexusworld.command.define").executes(ctx -> {
            String world = ctx.size() >= 1 ? ctx.arg(0) : ctx.isPlayer() ? ctx.player().getWorld().getName() : null;
            if (world == null || Bukkit.getWorld(world) == null) {
                msg.send(ctx.sender(), "error.no-world", Placeholders.of("world", String.valueOf(world)));
                return;
            }
            RegionManager.Result r = regions.create(Region.GLOBAL, world, new Shape.Global(), ctx.sender().getName());
            report(plugin, ctx.sender(), r, Region.GLOBAL, world);
            if (r == RegionManager.Result.OK) {
                audit(plugin, ctx.sender(), "define", world + "/" + Region.GLOBAL, "global");
            }
        }).completes((s, a) -> a.length == 1 ? Bukkit.getWorlds().stream().map(World::getName).toList() : List.of()));
        cmd.addSub(SubCommand.of("remove").aliases("delete", "del").permission("nexusworld.command.remove").minArgs(1)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    regions.remove(r);
                    msg.send(ctx.sender(), "region.removed", ph(r));
                    audit(plugin, ctx.sender(), "remove", r.world() + "/" + r.id(), r.shape().type());
                })).completes(ids(plugin)));
        cmd.addSub(SubCommand.of("info").aliases("i").permission("nexusworld.command.info").executes(ctx -> {
            if (ctx.size() >= 1) {
                withRegion(plugin, ctx, ctx.arg(0), r -> sendInfo(plugin, ctx.sender(), r));
                return;
            }
            if (!ctx.isPlayer()) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("info").orElseThrow());
                return;
            }
            List<Region> here = regions.at(ctx.player().getLocation());
            if (here.isEmpty()) {
                msg.send(ctx.sender(), "region.none-here");
                return;
            }
            here.forEach(r -> sendInfo(plugin, ctx.sender(), r));
        }).completes(ids(plugin)));
        cmd.addSub(SubCommand.of("list").permission("nexusworld.command.list").executes(ctx -> {
            String world = ctx.size() >= 1 ? ctx.arg(0) : null;
            List<Region> list = world == null ? regions.all() : regions.inWorld(world);
            msg.send(ctx.sender(), "list.header", Placeholders.of("count", list.size(), "world", world == null ? "*" : world));
            for (Region r : list) {
                msg.send(ctx.sender(), "list.entry", ph(r));
            }
        }).completes((s, a) -> a.length == 1 ? new ArrayList<>(regions.worlds()) : List.of()));
        cmd.addSub(SubCommand.of("flag").aliases("f").permission("nexusworld.command.flag").minArgs(3)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    RegionFlag flag = RegionFlag.of(ctx.arg(1));
                    if (flag == null) {
                        msg.send(ctx.sender(), "error.unknown-flag", Placeholders.of("flag", ctx.arg(1),
                                "flags", String.join(", ", Arrays.stream(RegionFlag.values()).map(RegionFlag::key).toList())));
                        return;
                    }
                    Boolean value = parseState(ctx.arg(2));
                    if (value == null && !ctx.arg(2).equalsIgnoreCase("clear") && !ctx.arg(2).equalsIgnoreCase("none")) {
                        msg.send(ctx.sender(), "error.flag-value", Placeholders.of("value", ctx.arg(2)));
                        return;
                    }
                    regions.setFlag(r, flag, value);
                    msg.send(ctx.sender(), "flag.set", ph(r).add("flag", flag.key()).add("value", stateName(plugin, value)));
                    audit(plugin, ctx.sender(), "flag", r.world() + "/" + r.id(), flag.key() + "=" + stateName(plugin, value));
                })).completes((s, a) -> switch (a.length) {
                    case 1 -> ids(plugin).apply(s, a);
                    case 2 -> Arrays.stream(RegionFlag.values()).map(RegionFlag::key).toList();
                    case 3 -> List.of("allow", "deny", "clear");
                    default -> List.of();
                }));
        cmd.addSub(SubCommand.of("flags").permission("nexusworld.command.flag").playerOnly().minArgs(1)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> new FlagsMenu(plugin, r).open(ctx.player())))
                .completes(ids(plugin)));
        cmd.addSub(SubCommand.of("priority").aliases("setpriority").permission("nexusworld.command.flag").minArgs(2)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    var n = ctx.intArg(1, -1000, 1000);
                    if (n.isEmpty()) {
                        return;
                    }
                    regions.setPriority(r, n.getAsInt());
                    msg.send(ctx.sender(), "region.priority", ph(r));
                    audit(plugin, ctx.sender(), "priority", r.world() + "/" + r.id(), String.valueOf(n.getAsInt()));
                })).completes(ids(plugin)));
        cmd.addSub(SubCommand.of("parent").aliases("setparent").permission("nexusworld.command.flag").minArgs(2)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    Region parent = null;
                    if (!ctx.arg(1).equalsIgnoreCase("none")) {
                        Optional<Region> p = regions.get(r.world(), ctx.arg(1));
                        if (p.isEmpty()) {
                            msg.send(ctx.sender(), "error.not-found", Placeholders.of("region", ctx.arg(1), "world", r.world()));
                            return;
                        }
                        parent = p.get();
                    }
                    RegionManager.Result res = regions.setParent(r, parent);
                    if (res != RegionManager.Result.OK) {
                        report(plugin, ctx.sender(), res, r.id(), r.world());
                        return;
                    }
                    msg.send(ctx.sender(), "region.parent", ph(r).add("parent", parent == null ? "-" : parent.id()));
                    audit(plugin, ctx.sender(), "parent", r.world() + "/" + r.id(), parent == null ? "none" : parent.id());
                })).completes(ids(plugin)));
        for (String kind : new String[]{"member", "owner"}) {
            boolean owner = kind.equals("owner");
            cmd.addSub(SubCommand.of(kind).aliases(kind + "s").permission("nexusworld.command.members").minArgs(3)
                    .executes(ctx -> withRegion(plugin, ctx, ctx.arg(1), r -> {
                        boolean add = ctx.arg(0).equalsIgnoreCase("add");
                        if (!add && !ctx.arg(0).equalsIgnoreCase("remove")) {
                            cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub(kind).orElseThrow());
                            return;
                        }
                        PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(2), (uuid, name) -> {
                            boolean changed = add ? regions.addMember(r, uuid, owner) : regions.removeMember(r, uuid, owner);
                            Placeholders ph = ph(r).add("player", name).add("role", kind);
                            msg.send(ctx.sender(), changed ? (add ? "member.added" : "member.removed") : "member.unchanged", ph);
                            if (changed) {
                                audit(plugin, ctx.sender(), kind + (add ? ".add" : ".remove"), r.world() + "/" + r.id(), name);
                            }
                        });
                    })).completes((s, a) -> switch (a.length) {
                        case 1 -> List.of("add", "remove");
                        case 2 -> ids(plugin).apply(s, new String[]{a[1]});
                        case 3 -> PlayerArgs.online(plugin, a[2]);
                        default -> List.of();
                    }));
        }
        cmd.addSub(SubCommand.of("greeting").permission("nexusworld.command.flag").minArgs(2)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    String text = ctx.joined(1);
                    regions.setGreeting(r, text.equalsIgnoreCase("clear") ? null : text);
                    msg.send(ctx.sender(), "region.greeting", ph(r));
                    audit(plugin, ctx.sender(), "greeting", r.world() + "/" + r.id(), text);
                })).completes(ids(plugin)));
        cmd.addSub(SubCommand.of("farewell").permission("nexusworld.command.flag").minArgs(2)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    String text = ctx.joined(1);
                    regions.setFarewell(r, text.equalsIgnoreCase("clear") ? null : text);
                    msg.send(ctx.sender(), "region.farewell", ph(r));
                    audit(plugin, ctx.sender(), "farewell", r.world() + "/" + r.id(), text);
                })).completes(ids(plugin)));
        cmd.addSub(SubCommand.of("commands").aliases("blockcmds", "blocked-commands").permission("nexusworld.command.flag")
                .minArgs(2).executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> {
                    String text = ctx.joined(1);
                    List<String> list = text.equalsIgnoreCase("clear") ? List.of()
                            : Arrays.stream(text.split("[,\\s]+")).filter(c -> !c.isBlank()).toList();
                    regions.setBlockedCommands(r, list);
                    msg.send(ctx.sender(), "region.commands", ph(r).add("commands",
                            r.blockedCommands().isEmpty() ? "-" : String.join(", ", r.blockedCommands())));
                    audit(plugin, ctx.sender(), "commands", r.world() + "/" + r.id(), String.join(",", r.blockedCommands()));
                })).completes(ids(plugin)));
        cmd.addSub(SubCommand.of("tp").aliases("teleport").permission("nexusworld.command.tp").playerOnly().minArgs(1)
                .executes(ctx -> withRegion(plugin, ctx, ctx.arg(0), r -> teleport(plugin, ctx.player(), r)))
                .completes(ids(plugin)));
        cmd.addSub(SubCommand.of("import").permission("nexusworld.command.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("worldguard")) {
                cmd.sendUsage(ctx.sender(), ctx.label(), cmd.sub("import").orElseThrow());
                return;
            }
            importWorldGuard(plugin, ctx.sender(), ctx.size() >= 2 && ctx.arg(1).equalsIgnoreCase("overwrite"));
        }).completes((s, a) -> a.length == 1 ? List.of("worldguard") : a.length == 2 ? List.of("overwrite") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusworld.admin.reload").executes(ctx -> {
            long start = System.nanoTime();
            plugin.reload();
            msg.send(ctx.sender(), "command.reloaded", Placeholders.of("ms", (System.nanoTime() - start) / 1_000_000,
                    "count", regions.count()));
        }));
        return cmd;
    }

    // ------------------------------------------------------------------ actions shared with the menus

    /** Creates (existing == null) or reshapes a region from the player's wand or WorldEdit selection. */
    public static void define(NexusWorld plugin, Player p, String id, Region existing) {
        MessageBundle msg = plugin.messages();
        World world = p.getWorld();
        Selection sel = plugin.selection(p);
        Shape shape = null;
        String worldName = world.getName();
        if (sel.world() != null && sel.world().equals(worldName)) {
            shape = sel.shape(world.getMinHeight(), world.getMaxHeight() - 1);
        }
        if (shape == null && WorldEditSelections.available(p.getServer())) {
            try {
                WorldEditSelections.Read read = WorldEditSelections.of(p);
                if (read != null && read.world().equals(worldName)) {
                    shape = read.shape();
                }
            } catch (IllegalStateException e) {
                plugin.getLogger().warning(e.getMessage());
            }
        }
        if (shape == null) {
            msg.send(p, "error.no-selection");
            return;
        }
        RegionManager regions = plugin.regions();
        if (existing != null) {
            regions.redefine(existing, shape);
            msg.send(p, "region.redefined", ph(existing));
            audit(plugin, p, "redefine", existing.world() + "/" + existing.id(), describe(shape));
            return;
        }
        RegionManager.Result r = regions.create(id, worldName, shape, p.getName());
        report(plugin, p, r, id, worldName);
        if (r == RegionManager.Result.OK) {
            Region created = regions.get(worldName, id).orElseThrow();
            int priority = plugin.settingsFile().getInt("defaults.priority", 0);
            if (priority != 0) {
                regions.setPriority(created, priority);
            }
            for (String f : plugin.settingsFile().getStringList("defaults.flags")) {
                String[] kv = f.split("=", 2);
                RegionFlag flag = RegionFlag.of(kv[0].trim());
                if (flag != null && kv.length == 2) {
                    regions.setFlag(created, flag, parseState(kv[1].trim()));
                }
            }
            audit(plugin, p, "define", worldName + "/" + created.id(), describe(shape));
        }
    }

    public static void teleport(NexusWorld plugin, Player p, Region r) {
        World w = Bukkit.getWorld(r.world());
        if (w == null || r.isGlobal()) {
            plugin.messages().send(p, "error.no-world", Placeholders.of("world", r.world()));
            return;
        }
        Shape s = r.shape();
        int x = (int) Math.floor((s.minX() + (long) s.maxX()) / 2.0);
        int z = (int) Math.floor((s.minZ() + (long) s.maxZ()) / 2.0);
        int y = Math.max(s.minY(), Math.min(s.maxY(), w.getHighestBlockYAt(x, z) + 1));
        Location target = new Location(w, x + 0.5, y, z + 0.5, p.getLocation().getYaw(), p.getLocation().getPitch());
        plugin.nexus().teleports().teleport(p, target, dev.nexus.core.teleport.TeleportRequest.instant("region"));
        plugin.messages().send(p, "region.teleported", ph(r));
    }

    public static void importWorldGuard(NexusWorld plugin, CommandSender sender, boolean overwrite) {
        File folder = new File(plugin.getDataFolder().getParentFile(), "WorldGuard");
        List<WorldGuardImporter.WorldResult> results = new WorldGuardImporter(plugin.getLogger()).read(folder);
        if (results.isEmpty()) {
            plugin.messages().send(sender, "import.nothing", Placeholders.of("path", folder.getPath()));
            return;
        }
        int added = 0;
        int found = 0;
        int skipped = 0;
        int skippedFlags = 0;
        for (WorldGuardImporter.WorldResult w : results) {
            found += w.regions().size();
            added += plugin.regions().putAll(w.world(), w.regions(), overwrite);
            skipped += w.skippedRegions();
            skippedFlags += w.skippedFlags();
        }
        plugin.messages().send(sender, "import.done", Placeholders.create().add("added", added).add("found", found)
                .add("skipped", skipped).add("skipped_flags", skippedFlags).add("existing", found - added));
        audit(plugin, sender, "import", "worldguard", added + " regions" + (overwrite ? " (overwrite)" : ""));
    }

    static void sendInfo(NexusWorld plugin, CommandSender to, Region r) {
        Placeholders ph = ph(r)
                .add("shape", describe(r.shape()))
                .add("parent", r.parentId() == null ? "-" : r.parentId())
                .add("flags", r.flags().isEmpty() ? "-" : String.join(", ", r.flags().entrySet().stream()
                        .map(e -> e.getKey().key() + "=" + (e.getValue() ? "allow" : "deny")).toList()))
                .add("owners", names(r.owners()))
                .add("members", names(r.members()))
                .add("greeting", r.greeting() == null ? "-" : r.greeting())
                .add("farewell", r.farewell() == null ? "-" : r.farewell())
                .add("commands", r.blockedCommands().isEmpty() ? "-" : String.join(", ", r.blockedCommands()));
        plugin.messages().send(to, "info", ph);
    }

    public static String names(java.util.Collection<java.util.UUID> uuids) {
        if (uuids.isEmpty()) {
            return "-";
        }
        List<String> out = new ArrayList<>();
        for (java.util.UUID u : uuids) {
            String n = Bukkit.getOfflinePlayer(u).getName();
            out.add(n == null ? u.toString().substring(0, 8) : n);
        }
        return String.join(", ", out);
    }

    public static String describe(Shape s) {
        if (s instanceof Shape.Cuboid c) {
            return "cuboid " + c.minX() + "," + c.minY() + "," + c.minZ() + " -> " + c.maxX() + "," + c.maxY() + "," + c.maxZ();
        }
        if (s instanceof Shape.Polygon p) {
            return "polygon " + p.points().size() + " points, y " + p.minY() + "-" + p.maxY();
        }
        return "global";
    }

    public static Placeholders ph(Region r) {
        return Placeholders.create().add("region", r.id()).add("world", r.world()).add("priority", r.priority())
                .add("type", r.shape().type());
    }

    static Placeholders xyz(Location l) {
        return Placeholders.of("x", l.getBlockX(), "y", l.getBlockY(), "z", l.getBlockZ());
    }

    public static Boolean parseState(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "allow", "true", "on", "yes" -> Boolean.TRUE;
            case "deny", "false", "off", "no" -> Boolean.FALSE;
            default -> null;
        };
    }

    public static String stateName(NexusWorld plugin, Boolean v) {
        return plugin.messages().text(v == null ? "state.unset" : v ? "state.allow" : "state.deny",
                v == null ? "unset" : v ? "allow" : "deny", null);
    }

    public static void audit(NexusWorld plugin, CommandSender sender, String action, String target, String details) {
        plugin.nexus().audit().record(sender, plugin, "region." + action, target, details);
    }

    static void report(NexusWorld plugin, CommandSender to, RegionManager.Result r, String id, String world) {
        String key = switch (r) {
            case OK -> "region.created";
            case INVALID_ID -> "error.invalid-id";
            case EXISTS -> "error.exists";
            case NOT_FOUND -> "error.not-found";
            case NO_WORLD -> "error.no-world";
            case CYCLE -> "error.parent-cycle";
            case PARENT_WORLD -> "error.parent-world";
            case INVALID -> "error.invalid";
        };
        plugin.messages().send(to, key, Placeholders.of("region", id, "world", world));
    }

    /** Finds a region by {@code id} or {@code world:id} (the sender's world first) and runs the action. */
    static void withRegion(NexusWorld plugin, CommandContext ctx, String raw, Consumer<Region> action) {
        Optional<Region> found = find(plugin, ctx.sender(), raw);
        if (found.isEmpty()) {
            plugin.messages().send(ctx.sender(), "error.not-found", Placeholders.of("region", raw,
                    "world", ctx.isPlayer() ? ctx.player().getWorld().getName() : "*"));
            return;
        }
        action.accept(found.get());
    }

    public static Optional<Region> find(NexusWorld plugin, CommandSender sender, String raw) {
        RegionManager regions = plugin.regions();
        int colon = raw.indexOf(':');
        if (colon > 0) {
            return regions.get(raw.substring(0, colon), raw.substring(colon + 1));
        }
        if (sender instanceof Player p) {
            Optional<Region> here = regions.get(p.getWorld().getName(), raw);
            if (here.isPresent()) {
                return here;
            }
        }
        return regions.all().stream().filter(r -> r.id().equalsIgnoreCase(raw)).findFirst();
    }

    static BiFunction<CommandSender, String[], List<String>> ids(NexusWorld plugin) {
        return (sender, args) -> {
            if (args.length != 1) {
                return List.of();
            }
            String world = sender instanceof Player p ? p.getWorld().getName() : null;
            List<Region> list = world == null ? plugin.regions().all() : plugin.regions().inWorld(world);
            String typed = args[0].toLowerCase(Locale.ROOT);
            return list.stream().map(Region::id).filter(id -> id.startsWith(typed)).toList();
        };
    }

    /** Placeholders for a region menu (shared by the menus). */
    public static void openRegion(NexusWorld plugin, Player p, Region r, dev.nexus.menus.Menu parent) {
        RegionMenu menu = new RegionMenu(plugin, r);
        if (parent != null) {
            menu.parent(parent);
        }
        menu.open(p);
    }
}
