package dev.nexus.structures.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.structures.NaturalGenerator;
import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.PlaceOptions;
import dev.nexus.structures.PlaceResult;
import dev.nexus.structures.Placement;
import dev.nexus.structures.Poi;
import dev.nexus.structures.Recorder;
import dev.nexus.structures.StructureService;
import dev.nexus.structures.TemplateLibrary;
import dev.nexus.structures.Transform;
import dev.nexus.structures.generator.BuildingGenerator;
import dev.nexus.structures.generator.GeneratorException;
import dev.nexus.structures.generator.GeneratorRegistry;
import dev.nexus.structures.generator.GeneratorService;
import dev.nexus.structures.generator.Spec;
import dev.nexus.structures.menu.GeneratorMenu;
import dev.nexus.structures.menu.TemplateBrowser;
import dev.nexus.structures.menu.TemplateMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /structure: list, info, browse, pos1, pos2, record, delete, place, preview, generate, generators, nearby, poi, undo, regen, status, reload. */
public final class StructureCommands {

    private StructureCommands() {
    }

    public static void registerAll(NexusStructures plugin) {
        MessageBundle msg = plugin.messages();
        StructureService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "structure", "structure", List.of("structures", "nxs"),
                "nexusstructures.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new TemplateBrowser(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("browse").playerOnly().executes(ctx -> new TemplateBrowser(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            var all = service.templates().all();
            if (all.isEmpty()) {
                msg.send(ctx.sender(), "list-empty");
                return;
            }
            msg.send(ctx.sender(), "list-header", Placeholders.of("count", all.size()));
            for (TemplateLibrary.Loaded l : all) {
                msg.send(ctx.sender(), "list-line", Placeholders.of("id", l.id(), "size", l.template().sizeX() + "x" + l.template().sizeY() + "x"
                        + l.template().sizeZ(), "category", l.meta().category()));
            }
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            TemplateLibrary.Loaded l = service.templates().get(ctx.arg(0));
            if (l == null) {
                ctx.reply("error.no-template", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            var meta = l.meta();
            msg.send(ctx.sender(), "info", Placeholders.create().parsed("name", meta.name()).add("id", l.id())
                    .add("size", l.template().sizeX() + "x" + l.template().sizeY() + "x" + l.template().sizeZ()).add("blocks", l.template().solidCount())
                    .add("category", meta.category()).add("loot", meta.loot().size()).add("mobs", meta.mobs().size()).add("pois", meta.pois().size())
                    .add("natural", meta.natural().enabled() ? "chance " + meta.natural().chance() : "no").add("region", meta.protect().isEmpty() ? "no" : "yes")
                    .add("regen", meta.regenMinutes() > 0 ? meta.regenMinutes() + " min" : "no"));
        }).completes((s, a) -> a.length == 1 ? ids(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("pos1").permission("nexusstructures.record").playerOnly().executes(ctx -> corner(plugin, ctx, true)));
        cmd.addSub(SubCommand.of("pos2").permission("nexusstructures.record").playerOnly().executes(ctx -> corner(plugin, ctx, false)));
        cmd.addSub(SubCommand.of("record").permission("nexusstructures.record").playerOnly().minArgs(1).executes(ctx -> record(plugin, ctx)));
        cmd.addSub(SubCommand.of("delete").permission("nexusstructures.admin").minArgs(1).executes(ctx -> {
            String id = ctx.arg(0).toLowerCase(Locale.ROOT);
            if (!service.templates().delete(id)) {
                ctx.reply("error.no-template", Placeholders.of("id", id));
                return;
            }
            service.store().deleteTemplate(id);
            ctx.reply("deleted", Placeholders.of("id", id));
        }).completes((s, a) -> a.length == 1 ? ids(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("place").permission("nexusstructures.place").playerOnly().minArgs(1).executes(ctx -> place(plugin, ctx))
                .completes((s, a) -> a.length == 1 ? ids(plugin, a[0]) : a.length == 2 ? List.of("0", "90", "180", "270", "random") : a.length == 3
                        ? List.of("none", "x", "z", "both", "force") : List.of("force")));
        cmd.addSub(SubCommand.of("preview").permission("nexusstructures.place").playerOnly().minArgs(1).executes(ctx -> {
            TemplateLibrary.Loaded l = service.templates().get(ctx.arg(0));
            if (l == null) {
                ctx.reply("error.no-template", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            new TemplateMenu(plugin, l.id()).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? ids(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("generators").permission(GeneratorService.PERMISSION).executes(ctx -> {
            ctx.reply("generators.header");
            for (BuildingGenerator g : plugin.generators().registry().all()) {
                StringBuilder settings = new StringBuilder();
                for (Spec spec : GeneratorRegistry.specsOf(g)) {
                    if (!settings.isEmpty()) {
                        settings.append("<dark_gray>, ");
                    }
                    settings.append("<white>").append(spec.key()).append("<gray>=")
                            .append(spec.isNumber() ? spec.min() + ".." + spec.max() + " (" + spec.defaultValue() + ")" : String.join("/", spec.choices()));
                }
                ctx.reply("generators.line", Placeholders.create().add("id", g.id()).parsed("name", g.name()).parsed("description", g.description())
                        .parsed("settings", settings.toString()));
            }
        }));
        cmd.addSub(SubCommand.of("generate").permission(GeneratorService.PERMISSION).playerOnly().executes(ctx -> generate(plugin, ctx))
                .completes((s, a) -> completeGenerate(plugin, a)));
        cmd.addSub(SubCommand.of("nearby").permission("nexusstructures.use").playerOnly().executes(ctx -> {
            int radius = ctx.intArg(0, 8, 2000).orElse(200);
            Location at = ctx.player().getLocation();
            var near = service.placementsNear(at, radius);
            if (near.isEmpty()) {
                ctx.reply("nearby-empty", Placeholders.of("radius", radius));
                return;
            }
            ctx.reply("nearby-header", Placeholders.of("radius", radius));
            for (Placement p : near) {
                double dist = Math.hypot(p.x() + p.width() / 2.0 - at.getX(), p.z() + p.depth() / 2.0 - at.getZ());
                ctx.reply("nearby-line", Placeholders.create().add("id", p.id()).add("template", p.template()).add("x", p.x()).add("y", p.y()).add("z", p.z())
                        .add("distance", (int) dist).add("state", p.state().toLowerCase(Locale.ROOT)));
            }
        }));
        cmd.addSub(SubCommand.of("poi").permission("nexusstructures.use").playerOnly().executes(ctx -> {
            int radius = ctx.intArg(0, 8, 2000).orElse(200);
            boolean all = ctx.player().hasPermission("nexusstructures.admin");
            Location at = ctx.player().getLocation();
            var near = service.poiNear(at, radius, all);
            if (near.isEmpty()) {
                ctx.reply("poi-empty", Placeholders.of("radius", radius));
                return;
            }
            for (Poi p : near) {
                ctx.reply("poi-line", Placeholders.create().parsed("name", p.name()).add("key", p.key())
                        .add("distance", (int) Math.sqrt(p.distanceSquaredXZ(at.getX(), at.getZ()))));
            }
        }));
        cmd.addSub(SubCommand.of("undo").permission("nexusstructures.place").minArgs(1).executes(ctx -> {
            long id = number(ctx.arg(0));
            if (service.placement(id).isEmpty()) {
                ctx.reply("error.no-structure", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            service.undo(id).thenAccept(ok -> ctx.reply(ok ? "undone" : "error.busy", Placeholders.of("id", id)));
        }));
        cmd.addSub(SubCommand.of("regen").permission("nexusstructures.place").minArgs(1).executes(ctx -> {
            long id = number(ctx.arg(0));
            if (service.placement(id).isEmpty()) {
                ctx.reply("error.no-structure", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            ctx.reply(service.regen(id) ? "regen-queued" : "error.busy", Placeholders.of("id", id));
        }));
        cmd.addSub(SubCommand.of("status").permission("nexusstructures.admin").executes(ctx -> {
            NaturalGenerator n = plugin.natural();
            ctx.reply("status", Placeholders.create().add("queued", service.queued()).add("standing", service.placements().size())
                    .add("blocks", service.blocksPlaced()).add("natural", n.placed() + " placed, " + n.refused() + " refused"));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusstructures.admin").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded", Placeholders.of("count", service.templates().size()));
        }));
        plugin.nexus().commands().register(cmd);
    }

    /**
     * {@code /structure generate [type] [setting=value ...] [id=<template id>] [turn|random|x|z|both|force|save|preview]}.
     * Without a type the generator menu opens.
     */
    private static void generate(NexusStructures plugin, CommandContext ctx) {
        Player p = ctx.player();
        GeneratorService generators = plugin.generators();
        if (ctx.size() == 0) {
            new GeneratorMenu(plugin, null).open(p);
            return;
        }
        Map<String, String> settings = new LinkedHashMap<>();
        String customId = null;
        int rotation = 0;
        int mirror = 0;
        boolean force = false;
        boolean saveOnly = false;
        boolean preview = false;
        for (int i = 1; i < ctx.size(); i++) {
            String a = ctx.arg(i).toLowerCase(Locale.ROOT);
            int eq = a.indexOf('=');
            if (eq > 0) {
                if (a.substring(0, eq).equals("id")) {
                    customId = a.substring(eq + 1);
                } else {
                    settings.put(a.substring(0, eq), a.substring(eq + 1));
                }
                continue;
            }
            switch (a) {
                case "random" -> rotation = -1;
                case "x" -> mirror = 1;
                case "z" -> mirror = 2;
                case "both" -> mirror = 3;
                case "force" -> force = true;
                case "save" -> saveOnly = true;
                case "preview" -> preview = true;
                default -> {
                    try {
                        rotation = Integer.parseInt(a);
                    } catch (NumberFormatException ignored) {
                        ctx.reply("generate.error.unknown-parameter", Placeholders.of("detail", a));
                        return;
                    }
                }
            }
        }
        try {
            if (preview) {
                GeneratorRegistry.Design design = generators.registry().design(ctx.arg(0), settings, generators.volumeLimit(p.hasPermission("nexusstructures.admin")));
                outline(plugin, p, design.size()[0], design.size()[1], design.size()[2], design.generator().groundOffset(), Math.max(0, rotation), mirror);
                ctx.reply("preview-on", Placeholders.of("seconds", plugin.service().settings().previewSeconds()));
                return;
            }
            ctx.reply("generate.working", Placeholders.of("type", ctx.arg(0).toLowerCase(Locale.ROOT)));
            final int turn = rotation;
            final int flip = mirror;
            final boolean forced = force;
            final boolean placeNow = !saveOnly;
            generators.prepare(p, ctx.arg(0), settings, customId).whenComplete((built, error) -> {
                if (error != null) {
                    plugin.getLogger().warning("Generator " + ctx.arg(0) + " failed: " + error);
                    ctx.reply("generate.error.failed");
                    return;
                }
                String name = built.loaded().meta().name();
                if (!placeNow) {
                    ctx.reply("generate.saved", Placeholders.create().add("id", built.loaded().id()).parsed("name", name));
                    return;
                }
                generators.place(p, built, p.getLocation(), turn, flip, forced).thenAccept(r -> report(plugin, p, r, name));
            });
        } catch (GeneratorException e) {
            ctx.reply("generate.error." + e.code(), Placeholders.of("detail", e.detail()));
        }
    }

    private static List<String> completeGenerate(NexusStructures plugin, String[] args) {
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            plugin.generators().registry().all().forEach(g -> out.add(g.id()));
        } else {
            BuildingGenerator g = plugin.generators().registry().get(args[0]);
            int eq = last.indexOf('=');
            if (g != null && eq > 0) {
                String key = last.substring(0, eq);
                for (Spec spec : GeneratorRegistry.specsOf(g)) {
                    if (spec.key().equals(key)) {
                        if (spec.isNumber()) {
                            out.add(key + "=" + spec.defaultValue());
                        } else {
                            spec.choices().forEach(c -> out.add(key + "=" + c));
                        }
                    }
                }
            } else if (g != null) {
                GeneratorRegistry.specsOf(g).forEach(spec -> out.add(spec.key() + "="));
                out.addAll(List.of("0", "90", "180", "270", "random", "x", "z", "both", "save", "preview", "force"));
            }
        }
        out.removeIf(v -> !v.startsWith(last));
        return out;
    }

    private static long number(String s) {
        try {
            return Long.parseLong(s.replace("#", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void corner(NexusStructures plugin, CommandContext ctx, boolean first) {
        Player p = ctx.player();
        var c = plugin.corners(p.getUniqueId());
        Location at = p.getLocation().getBlock().getLocation();
        if (first) {
            c.first = at;
        } else {
            c.second = at;
        }
        ctx.reply(first ? "pos.first" : "pos.second", Placeholders.of("x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ()));
    }

    private static void record(NexusStructures plugin, CommandContext ctx) {
        Player p = ctx.player();
        var c = plugin.corners(p.getUniqueId());
        if (c.first == null || c.second == null) {
            ctx.reply("error.no-selection");
            return;
        }
        String id = ctx.arg(0).toLowerCase(Locale.ROOT);
        boolean overwrite = ctx.size() > 1 && ctx.arg(ctx.size() - 1).equalsIgnoreCase("overwrite");
        if (plugin.service().templates().get(id) != null && !overwrite) {
            ctx.reply("error.exists", Placeholders.of("id", id));
            return;
        }
        String name = ctx.size() > 1 ? ctx.joined(1).replaceAll("(?i)\\s*overwrite$", "").trim() : id;
        ctx.reply("recording", Placeholders.of("id", id));
        plugin.recorder().record(id, c.first, c.second, p.getUniqueId(), name).thenAccept(r -> {
            if (!r.ok()) {
                ctx.reply("error." + r.reason(), Placeholders.of("limit", plugin.service().settings().maxVolume()));
                return;
            }
            ctx.reply("recorded", Placeholders.create().add("id", id).add("blocks", r.blocks()).add("loot", r.lootPoints())
                    .parsed("skipped", r.skipped() == 0 ? "" : plugin.messages().text("recorded-skipped", "", p).replace("<n>", String.valueOf(r.skipped()))));
        });
    }

    private static void place(NexusStructures plugin, CommandContext ctx) {
        TemplateLibrary.Loaded l = plugin.service().templates().get(ctx.arg(0));
        if (l == null) {
            ctx.reply("error.no-template", Placeholders.of("id", ctx.arg(0)));
            return;
        }
        int rotation = 0;
        int mirror = 0;
        boolean force = false;
        for (int i = 1; i < ctx.size(); i++) {
            String a = ctx.arg(i).toLowerCase(Locale.ROOT);
            switch (a) {
                case "random" -> rotation = -1;
                case "x" -> mirror = 1;
                case "z" -> mirror = 2;
                case "both" -> mirror = 3;
                case "force" -> force = true;
                case "none" -> mirror = 0;
                default -> {
                    try {
                        rotation = Integer.parseInt(a);
                    } catch (NumberFormatException ignored) {
                        // not a number: ignore the word
                    }
                }
            }
        }
        if (force && !ctx.player().hasPermission("nexusstructures.admin")) {
            force = false;
        }
        Player p = ctx.player();
        ctx.reply("placing", Placeholders.create().parsed("template", l.meta().name()));
        plugin.service().place(l.id(), p.getLocation(), new PlaceOptions(rotation, mirror, true, force, "command", p.getUniqueId(), true))
                .thenAccept(r -> report(plugin, p, r, l.meta().name()));
    }

    /** Tells a player how a placement went. */
    public static void report(NexusStructures plugin, Player player, PlaceResult r, String name) {
        if (!player.isOnline()) {
            return;
        }
        if (r.ok()) {
            plugin.messages().send(player, "placed", Placeholders.create().parsed("template", name).add("id", r.placementId()));
        } else {
            plugin.messages().send(player, "place-refused." + r.status().name().toLowerCase(Locale.ROOT), Placeholders.create().add("detail", r.detail()));
        }
    }

    /** Outlines where a template would stand if it were placed at the player's feet, for the configured number of seconds. */
    public static void outline(NexusStructures plugin, Player player, TemplateLibrary.Loaded l, int rotation, int mirror) {
        outline(plugin, player, l.template().sizeX(), l.template().sizeY(), l.template().sizeZ(), l.meta().groundOffset(), rotation, mirror);
    }

    /** Outlines a footprint of the given size, centred on the player's feet, with its ground row {@code groundOffset} blocks from them. */
    public static void outline(NexusStructures plugin, Player player, int sizeX, int sizeY, int sizeZ, int groundOffset, int rotation, int mirror) {
        Transform t = new Transform(rotation, (mirror & 1) != 0, (mirror & 2) != 0, sizeX, sizeZ);
        Location feet = player.getLocation();
        int minX = feet.getBlockX() - t.width() / 2;
        int minZ = feet.getBlockZ() - t.depth() / 2;
        int y = feet.getBlockY() + groundOffset;
        int height = sizeY;
        List<double[]> points = new ArrayList<>();
        double w = t.width();
        double d = t.depth();
        for (double s = 0; s <= w; s += Math.max(1, w / 24)) {
            points.add(new double[]{minX + s, minZ});
            points.add(new double[]{minX + s, minZ + d});
        }
        for (double s = 0; s <= d; s += Math.max(1, d / 24)) {
            points.add(new double[]{minX, minZ + s});
            points.add(new double[]{minX + w, minZ + s});
        }
        int[] ticks = {plugin.service().settings().previewSeconds() * 4};
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            if (!player.isOnline() || ticks[0]-- <= 0) {
                task.cancel();
                return;
            }
            for (double[] p : points) {
                player.spawnParticle(Particle.END_ROD, p[0], y + 0.1, p[1], 1, 0, 0, 0, 0);
                player.spawnParticle(Particle.END_ROD, p[0], y + height, p[1], 1, 0, 0, 0, 0);
            }
            for (double[] corner : new double[][]{{minX, minZ}, {minX + w, minZ}, {minX, minZ + d}, {minX + w, minZ + d}}) {
                for (int dy = 0; dy <= height; dy += 2) {
                    player.spawnParticle(Particle.END_ROD, corner[0], y + dy, corner[1], 1, 0, 0, 0, 0);
                }
            }
        }, 0L, 5L);
    }

    private static List<String> ids(NexusStructures plugin, String typed) {
        List<String> out = new ArrayList<>();
        for (TemplateLibrary.Loaded l : plugin.service().templates().all()) {
            if (l.id().startsWith(typed.toLowerCase(Locale.ROOT))) {
                out.add(l.id());
            }
        }
        return out;
    }
}
