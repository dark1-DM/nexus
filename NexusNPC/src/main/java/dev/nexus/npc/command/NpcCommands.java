package dev.nexus.npc.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.npc.CitizensImporter;
import dev.nexus.npc.NexusNPC;
import dev.nexus.npc.Npc;
import dev.nexus.npc.NpcAction;
import dev.nexus.npc.NpcService;
import dev.nexus.npc.NpcService.Result;
import dev.nexus.npc.menu.NpcEditorMenu;
import dev.nexus.npc.menu.NpcListMenu;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

/** {@code /npc}: everything about NPCs. Name and aliases come from config.yml. */
public final class NpcCommands {

    private NpcCommands() {
    }

    public static void registerAll(NexusNPC plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "npc", "nexusnpc",
                List.of("nnpc", "npcs"), "nexusnpc.admin", plugin.messages());
        if (cmd == null) {
            return;
        }
        NpcService svc = plugin.npcs();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new NpcListMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        BiFunction<CommandSender, String[], List<String>> ids = (s, a) -> a.length == 1 ? idList(svc) : List.of();

        cmd.addSub(SubCommand.of("create").permission("nexusnpc.admin.create").playerOnly().minArgs(1).executes(ctx -> {
            Npc.Kind kind = Npc.Kind.PLAYER;
            EntityType mob = null;
            if (ctx.size() >= 2 && !ctx.arg(1).equalsIgnoreCase("player")) {
                try {
                    mob = EntityType.valueOf(ctx.arg(1).toUpperCase(Locale.ROOT));
                    kind = Npc.Kind.MOB;
                } catch (IllegalArgumentException e) {
                    ctx.reply("error.bad-type", Placeholders.of("type", ctx.arg(1)));
                    return;
                }
            }
            report(plugin, ctx, svc.create(ctx.arg(0), ctx.player().getLocation(), kind, mob, ctx.arg(0)), ctx.arg(0), "created");
        }).completes((s, a) -> a.length == 2 ? mobTypes() : List.of()));
        cmd.addSub(SubCommand.of("delete").aliases("remove").permission("nexusnpc.admin.delete").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.delete(ctx.arg(0)), ctx.arg(0), "deleted")).completes(ids));
        cmd.addSub(SubCommand.of("list").permission("nexusnpc.admin").executes(ctx -> {
            if (ctx.isPlayer()) {
                new NpcListMenu(plugin).open(ctx.player());
                return;
            }
            for (Npc n : svc.all()) {
                ctx.reply("list.entry", info(n));
            }
        }));
        cmd.addSub(SubCommand.of("edit").permission("nexusnpc.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            Npc n = svc.get(ctx.arg(0));
            if (n == null) {
                unknown(ctx);
                return;
            }
            new NpcEditorMenu(plugin, n.id()).open(ctx.player());
        }).completes(ids));
        cmd.addSub(SubCommand.of("info").permission("nexusnpc.admin").minArgs(1).executes(ctx -> {
            Npc n = svc.get(ctx.arg(0));
            if (n == null) {
                unknown(ctx);
                return;
            }
            ctx.reply("info.head", info(n));
            int i = 1;
            for (String line : n.actions()) {
                ctx.reply("info.action", Placeholders.of("n", i++).add("line", dev.nexus.core.message.TextFormatter.escape(line)));
            }
        }).completes(ids));
        cmd.addSub(SubCommand.of("name").permission("nexusnpc.admin.edit").minArgs(2)
                .executes(ctx -> report(plugin, ctx, svc.setDisplayName(ctx.arg(0), ctx.joined(1)), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("skin").permission("nexusnpc.admin.edit").minArgs(2).executes(ctx -> {
            String skin = ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1);
            report(plugin, ctx, svc.setSkin(ctx.arg(0), skin), ctx.arg(0), "edited");
        }).completes(ids));
        cmd.addSub(SubCommand.of("type").permission("nexusnpc.admin.edit").minArgs(2).executes(ctx -> {
            if (ctx.arg(1).equalsIgnoreCase("player")) {
                report(plugin, ctx, svc.setKind(ctx.arg(0), Npc.Kind.PLAYER, null), ctx.arg(0), "edited");
                return;
            }
            try {
                report(plugin, ctx, svc.setKind(ctx.arg(0), Npc.Kind.MOB, EntityType.valueOf(ctx.arg(1).toUpperCase(Locale.ROOT))), ctx.arg(0), "edited");
            } catch (IllegalArgumentException e) {
                ctx.reply("error.bad-type", Placeholders.of("type", ctx.arg(1)));
            }
        }).completes((s, a) -> a.length == 1 ? idList(svc) : a.length == 2 ? mobTypes() : List.of()));
        cmd.addSub(SubCommand.of("move").permission("nexusnpc.admin.edit").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.move(ctx.arg(0), ctx.player().getLocation()), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("tp").permission("nexusnpc.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            Npc n = svc.get(ctx.arg(0));
            if (n == null || !n.location().isWorldLoaded()) {
                unknown(ctx);
                return;
            }
            ctx.player().teleportAsync(n.location().toLocation());
        }).completes(ids));
        cmd.addSub(SubCommand.of("tphere").permission("nexusnpc.admin.edit").playerOnly().minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.move(ctx.arg(0), ctx.player().getLocation()), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("permission").permission("nexusnpc.admin.edit").minArgs(2).executes(ctx -> report(plugin, ctx,
                svc.setPermission(ctx.arg(0), ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1)), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("look").permission("nexusnpc.admin.edit").minArgs(2)
                .executes(ctx -> report(plugin, ctx, svc.setLook(ctx.arg(0), flag(ctx.arg(1))), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("animate").permission("nexusnpc.admin.edit").minArgs(2).executes(ctx -> {
            Npc.Animation a;
            try {
                a = Npc.Animation.valueOf(ctx.arg(1).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                ctx.reply("error.bad-animation", Placeholders.of("animation", ctx.arg(1)));
                return;
            }
            int seconds = ctx.size() > 2 ? ctx.intArg(2, 1, 3600).orElse(0) : 0;
            report(plugin, ctx, svc.setAnimation(ctx.arg(0), a, seconds), ctx.arg(0), "edited");
        }).completes((s, a) -> a.length == 1 ? idList(svc) : a.length == 2
                ? Arrays.stream(Npc.Animation.values()).map(x -> x.name().toLowerCase(Locale.ROOT)).toList() : List.of()));
        cmd.addSub(SubCommand.of("enable").permission("nexusnpc.admin.edit").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.setEnabled(ctx.arg(0), true), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("disable").permission("nexusnpc.admin.edit").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.setEnabled(ctx.arg(0), false), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("equip").permission("nexusnpc.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            var inv = ctx.player().getInventory();
            ItemStack[] pieces = {inv.getItemInMainHand(), inv.getHelmet(), inv.getChestplate(), inv.getLeggings(), inv.getBoots()};
            Result last = Result.OK;
            for (int i = 0; i < pieces.length && last == Result.OK; i++) {
                String m = pieces[i] == null || pieces[i].getType() == Material.AIR ? "" : pieces[i].getType().name();
                last = svc.setGear(ctx.arg(0), i, m);
            }
            report(plugin, ctx, last, ctx.arg(0), "edited");
        }).completes(ids));
        cmd.addSub(SubCommand.of("addaction").permission("nexusnpc.admin.actions").minArgs(2)
                .executes(ctx -> report(plugin, ctx, svc.addAction(ctx.arg(0), ctx.joined(1)), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("delaction").permission("nexusnpc.admin.actions").minArgs(2).executes(ctx -> {
            var n = ctx.intArg(1, 1, NpcService.MAX_ACTIONS);
            if (n.isPresent()) {
                report(plugin, ctx, svc.removeAction(ctx.arg(0), n.getAsInt() - 1), ctx.arg(0), "edited");
            }
        }).completes(ids));
        cmd.addSub(SubCommand.of("clearactions").permission("nexusnpc.admin.actions").minArgs(1)
                .executes(ctx -> report(plugin, ctx, svc.clearActions(ctx.arg(0)), ctx.arg(0), "edited")).completes(ids));
        cmd.addSub(SubCommand.of("bind").permission("nexusnpc.admin.edit").minArgs(2).executes(ctx -> {
            String id = ctx.arg(1).equalsIgnoreCase("none") ? "" : ctx.arg(1);
            report(plugin, ctx, svc.setCitizens(ctx.arg(0), id), ctx.arg(0), "edited");
        }).completes(ids));
        cmd.addSub(SubCommand.of("selectcitizens").permission("nexusnpc.admin.edit").playerOnly().minArgs(1).executes(ctx -> {
            // bind to the Citizens NPC the player is looking at
            Entity target = ctx.player().getTargetEntity(6);
            String cid = target == null ? null : plugin.nexus().integrations().npcId(target);
            if (cid == null) {
                ctx.reply("error.no-citizens-target");
                return;
            }
            report(plugin, ctx, svc.setCitizens(ctx.arg(0), cid), ctx.arg(0), "edited");
        }).completes(ids));
        cmd.addSub(SubCommand.of("import").permission("nexusnpc.admin.import").minArgs(1).executes(ctx -> {
            if (!ctx.arg(0).equalsIgnoreCase("citizens")) {
                ctx.reply("import.usage");
                return;
            }
            File folder = new File(plugin.getDataFolder().getParentFile(), "Citizens");
            if (!new File(folder, "saves.yml").isFile()) {
                ctx.reply("import.none");
                return;
            }
            CitizensImporter.Outcome out = CitizensImporter.run(folder, svc);
            plugin.nexus().audit().record(ctx.sender(), plugin, "npc-import", "citizens", String.valueOf(out.imported()));
            ctx.reply("import.done", Placeholders.of("count", out.imported()).add("skipped", out.skipped().isEmpty() ? "-" : String.join(", ", out.skipped())));
        }).completes((s, a) -> a.length == 1 ? List.of("citizens") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusnpc.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static boolean flag(String s) {
        return s.equalsIgnoreCase("true") || s.equalsIgnoreCase("on") || s.equalsIgnoreCase("yes");
    }

    public static Placeholders info(Npc n) {
        return Placeholders.of("id", n.id()).add("name", n.displayName())
                .add("kind", n.kind() == Npc.Kind.PLAYER ? "player" : n.mobType().name().toLowerCase(Locale.ROOT))
                .add("world", n.location().world()).add("coordinates", n.location().coordinates())
                .add("skin", n.skin().isEmpty() ? "-" : n.skin().startsWith("texture:") ? "custom texture" : n.skin())
                .add("permission", n.permission().isEmpty() ? "-" : n.permission())
                .add("look", n.lookAtPlayers()).add("animation", n.animation().name().toLowerCase(Locale.ROOT))
                .add("seconds", n.animationSeconds()).add("enabled", n.enabled()).add("actions", n.actions().size())
                .add("citizens", n.citizensId().isEmpty() ? "-" : n.citizensId());
    }

    private static void unknown(CommandContext ctx) {
        ctx.reply("error.unknown", Placeholders.of("id", ctx.arg(0)));
    }

    private static void report(NexusNPC plugin, CommandContext ctx, Result r, String id, String ok) {
        Placeholders ph = Placeholders.of("id", id);
        switch (r) {
            case OK -> {
                plugin.nexus().audit().record(ctx.sender(), plugin, "npc-" + ok, id, "");
                ctx.reply("done." + ok, ph);
            }
            case EXISTS -> ctx.reply("error.exists", ph);
            case UNKNOWN -> ctx.reply("error.unknown", ph);
            case BAD_ID -> ctx.reply("error.bad-id", ph);
            case BAD_VALUE -> ctx.reply("error.bad-value", ph);
            case TOO_MANY -> ctx.reply("error.too-many", ph);
        }
    }

    private static List<String> idList(NpcService svc) {
        return svc.all().stream().map(Npc::id).toList();
    }

    private static List<String> mobTypes() {
        return java.util.stream.Stream.concat(java.util.stream.Stream.of("player"), Arrays.stream(EntityType.values())
                .filter(NpcService::mobAllowed).map(t -> t.name().toLowerCase(Locale.ROOT))).toList();
    }

    @SuppressWarnings("unused")
    private static List<String> clicks() {
        return Arrays.stream(NpcAction.Click.values()).map(c -> c.name().toLowerCase(Locale.ROOT)).toList();
    }
}
