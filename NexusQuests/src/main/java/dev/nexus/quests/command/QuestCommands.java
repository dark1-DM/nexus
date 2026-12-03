package dev.nexus.quests.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.Objective;
import dev.nexus.quests.PlayerQuests;
import dev.nexus.quests.Quest;
import dev.nexus.quests.QuestCategory;
import dev.nexus.quests.QuestEditor;
import dev.nexus.quests.QuestProgress;
import dev.nexus.quests.menu.QuestEditMenu;
import dev.nexus.quests.menu.QuestEditorMenu;
import dev.nexus.quests.menu.QuestListMenu;
import dev.nexus.quests.menu.QuestsMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Registers /quests (aliases /quest, /q). */
public final class QuestCommands {

    private QuestCommands() {
    }

    public static void registerAll(NexusQuests plugin) {
        plugin.nexus().commands().register(quests(plugin));
    }

    static NexusCommand quests(NexusQuests plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "quests", "quests",
                List.of("quest", "q"), "nexusquests.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new QuestsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        for (QuestCategory c : QuestCategory.values()) {
            cmd.addSub(SubCommand.of(c.id()).playerOnly()
                    .executes(ctx -> new QuestListMenu(plugin, ctx.player(), c).open(ctx.player())));
        }
        cmd.addSub(SubCommand.of("list").aliases("progress").playerOnly().executes(ctx -> list(plugin, ctx.player())));
        cmd.addSub(SubCommand.of("accept").aliases("start").playerOnly().minArgs(1).executes(ctx -> {
            Quest q = plugin.catalog().get(ctx.arg(0));
            if (q == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-quest", Placeholders.of("quest", ctx.arg(0)));
                return;
            }
            plugin.quests().accept(ctx.player(), q, false, true);
        }).completes((sender, args) -> {
            if (args.length != 1 || !(sender instanceof Player p)) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (QuestCategory c : QuestCategory.values()) {
                plugin.quests().available(p, c).forEach(q -> out.add(q.id()));
            }
            return out;
        }));
        cmd.addSub(SubCommand.of("abandon").aliases("drop", "cancel").playerOnly().minArgs(1).executes(ctx -> {
            Quest q = plugin.catalog().get(ctx.arg(0));
            if (q == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-quest", Placeholders.of("quest", ctx.arg(0)));
                return;
            }
            plugin.quests().abandon(ctx.player(), q, true);
        }).completes((sender, args) -> args.length == 1 && sender instanceof Player p ? activeIds(plugin, p) : List.of()));
        cmd.addSub(SubCommand.of("level").aliases("stats").playerOnly().executes(ctx -> {
            PlayerQuests d = plugin.quests().data(ctx.player().getUniqueId());
            if (d == null) {
                plugin.messages().send(ctx.sender(), "error.not-loaded");
                return;
            }
            plugin.messages().send(ctx.sender(), "level.info", Placeholders.create().add("level", plugin.quests().level(d))
                    .add("xp", plugin.quests().xpInLevel(d)).add("xp_needed", plugin.quests().xpFor(plugin.quests().level(d)))
                    .add("completions", d.totalCompletions()));
        }));
        cmd.addSub(SubCommand.of("top").executes(ctx -> plugin.quests().repository().top(10).whenComplete((rows, err) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (err != null) {
                        plugin.messages().send(ctx.sender(), "error.database");
                        return;
                    }
                    plugin.messages().send(ctx.sender(), "top.header");
                    int rank = 1;
                    for (var e : rows) {
                        String name = plugin.getServer().getOfflinePlayer(e.getKey()).getName();
                        plugin.messages().send(ctx.sender(), "top.line", Placeholders.create().add("rank", rank++)
                                .add("player", name == null ? e.getKey().toString().substring(0, 8) : name).add("completions", e.getValue()));
                    }
                }))));
        cmd.addSub(SubCommand.of("claim").playerOnly().minArgs(1).executes(ctx -> {
            Quest q = plugin.catalog().get(ctx.arg(0));
            if (q == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-quest", Placeholders.of("quest", ctx.arg(0)));
                return;
            }
            plugin.quests().claim(ctx.player(), q, true);
        }).completes((sender, args) -> args.length == 1 && sender instanceof Player p ? activeIds(plugin, p) : List.of()));
        cmd.addSub(SubCommand.of("complete").permission("nexusquests.admin.complete").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            Quest q = plugin.catalog().get(ctx.arg(1));
            if (target == null || plugin.quests().data(target.getUniqueId()) == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            if (q == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-quest", Placeholders.of("quest", ctx.arg(1)));
                return;
            }
            plugin.quests().forceComplete(target, q);
            plugin.messages().send(ctx.sender(), "admin.completed", plugin.quests().placeholders(q).add("player", target.getName()));
        }).completes((sender, args) -> args.length == 1 ? online(plugin)
                : args.length == 2 ? plugin.catalog().all().stream().map(Quest::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("reroll").permission("nexusquests.admin.reroll").minArgs(1).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            plugin.quests().reroll(target).thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    plugin.messages().send(ctx.sender(), "admin.rerolled", Placeholders.of("player", target.getName()))));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("reset").permission("nexusquests.admin.reset").minArgs(1).executes(ctx -> {
            String quest = ctx.size() >= 2 ? ctx.arg(1).toLowerCase(java.util.Locale.ROOT) : null;
            if (quest != null && plugin.catalog().get(quest) == null) {
                plugin.messages().send(ctx.sender(), "error.unknown-quest", Placeholders.of("quest", quest));
                return;
            }
            withPlayer(plugin, ctx.sender(), ctx.arg(0), (uuid, name) -> plugin.quests().reset(uuid, quest).thenRun(() ->
                    plugin.getServer().getScheduler().runTask(plugin, () -> plugin.messages().send(ctx.sender(), "admin.reset",
                            Placeholders.of("player", name, "quest", quest == null
                                    ? plugin.messages().file().getString("format.all-quests", "all quests") : quest)))));
        }).completes((sender, args) -> args.length == 1 ? online(plugin)
                : args.length == 2 ? plugin.catalog().all().stream().map(Quest::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("xp").permission("nexusquests.admin.xp").minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            PlayerQuests d = target == null ? null : plugin.quests().data(target.getUniqueId());
            if (d == null) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-not-found", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            var amount = ctx.intArg(1, 1, 1_000_000_000);
            if (amount.isEmpty()) {
                return;
            }
            plugin.quests().addXp(target, d, amount.getAsInt());
            plugin.quests().flush(target.getUniqueId(), d);
            plugin.messages().send(ctx.sender(), "admin.xp", Placeholders.create().add("player", target.getName())
                    .add("amount", amount.getAsInt()).add("level", plugin.quests().level(d)));
            plugin.nexus().audit().record(ctx.sender(), plugin, "quest-xp", target.getName(), String.valueOf(amount.getAsInt()));
        }).completes((sender, args) -> args.length == 1 ? online(plugin) : List.of()));
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission(QuestEditor.PERMISSION).playerOnly().executes(ctx -> {
            if (ctx.size() >= 1 && plugin.editor().exists(ctx.arg(0))) {
                new QuestEditMenu(plugin, ctx.arg(0).toLowerCase(java.util.Locale.ROOT))
                        .parent(new QuestEditorMenu(plugin, ctx.player())).open(ctx.player());
                return;
            }
            new QuestEditorMenu(plugin, ctx.player()).open(ctx.player());
        }).completes((sender, args) -> args.length == 1 ? plugin.editor().ids() : List.of()));
        cmd.addSub(SubCommand.of("npc").permission(QuestEditor.PERMISSION).playerOnly().minArgs(1).executes(ctx -> {
            // Binds the quest to the NPC the admin looks at (or to the NPC id/name given as second argument).
            String quest = ctx.arg(0).toLowerCase(java.util.Locale.ROOT);
            if (!plugin.editor().exists(quest)) {
                plugin.messages().send(ctx.sender(), "error.unknown-quest", Placeholders.of("quest", quest));
                return;
            }
            String npc = ctx.size() >= 2 ? ctx.joined(1) : null;
            if (npc == null) {
                var hit = ctx.player().getWorld().rayTraceEntities(ctx.player().getEyeLocation(), ctx.player().getEyeLocation().getDirection(),
                        8, 0.3, e -> e.hasMetadata("NPC"));
                if (hit != null && hit.getHitEntity() != null) {
                    String id = plugin.nexus().integrations().npcId(hit.getHitEntity());
                    npc = id != null ? id : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                            .serialize(hit.getHitEntity().name());
                }
            }
            if (npc == null) {
                plugin.messages().send(ctx.sender(), "editor.look-at-npc");
                return;
            }
            plugin.editor().setNpc(quest, npc);
            plugin.messages().send(ctx.sender(), "editor.npc-set", Placeholders.of("quest", quest, "npc", npc));
        }).completes((sender, args) -> args.length == 1 ? plugin.editor().ids() : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusquests.admin.reload").executes(ctx -> {
            plugin.reload();
            plugin.messages().send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.catalog().all().size()));
        }));
        return cmd;
    }

    static void list(NexusQuests plugin, Player p) {
        PlayerQuests d = plugin.quests().data(p.getUniqueId());
        if (d == null) {
            plugin.messages().send(p, "error.not-loaded");
            return;
        }
        for (QuestCategory c : QuestCategory.values()) {
            List<Quest> active = plugin.quests().active(p, c);
            plugin.messages().send(p, "list.header", Placeholders.of("category",
                    plugin.messages().file().getString("categories." + c.id(), c.id()), "count", active.size()));
            for (Quest q : active) {
                QuestProgress pr = plugin.quests().progress(d, q);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < q.objectives().size(); i++) {
                    Objective o = q.objectives().get(i);
                    sb.append(i == 0 ? "" : ", ").append(pr.count(i)).append('/').append(o.amount());
                }
                String state = pr.isClaimed() ? "claimed" : pr.isCompleted() ? "completed" : "in-progress";
                plugin.messages().send(p, "list.entry", plugin.quests().placeholders(q).add("progress", sb.toString())
                        .add("state", plugin.messages().file().getString("states." + state, state)));
            }
        }
    }

    static List<String> activeIds(NexusQuests plugin, Player p) {
        List<String> out = new ArrayList<>();
        for (QuestCategory c : QuestCategory.values()) {
            plugin.quests().active(p, c).forEach(q -> out.add(q.id()));
        }
        return out;
    }

    static void withPlayer(NexusQuests plugin, CommandSender sender, String name, BiConsumer<UUID, String> action) {
        Player online = plugin.getServer().getPlayerExact(name);
        if (online != null) {
            action.accept(online.getUniqueId(), online.getName());
            return;
        }
        if (!name.matches("[A-Za-z0-9_.]{1,16}")) {
            plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            return;
        }
        plugin.nexus().players().lookup(name).thenAccept(found -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (found.isEmpty()) {
                plugin.nexus().coreMessages().send(sender, "general.player-not-found", Placeholders.of("player", name));
            } else {
                action.accept(found.get().uuid(), found.get().name());
            }
        }));
    }

    private static List<String> online(NexusQuests plugin) {
        List<String> out = new ArrayList<>();
        plugin.getServer().getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }
}
