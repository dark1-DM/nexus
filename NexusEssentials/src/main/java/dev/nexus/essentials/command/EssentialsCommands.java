package dev.nexus.essentials.command;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.essentials.NexusEssentials;
import dev.nexus.essentials.TrashListener;
import dev.nexus.essentials.menu.TpaPickerMenu;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.List;
import java.util.function.Consumer;

/** Registers every NexusEssentials command; names and aliases can be changed or disabled in config.yml. */
public final class EssentialsCommands {

    private EssentialsCommands() {
    }

    public static void registerAll(NexusEssentials plugin) {
        MessageBundle msg = plugin.messages();
        tpa(plugin, "tpa", false);
        tpa(plugin, "tpahere", true);
        answer(plugin, "tpaccept", true);
        answer(plugin, "tpdeny", false);
        player(plugin, "tptoggle", List.of(), ctx -> plugin.tpa().toggle(ctx.player()));
        player(plugin, "rtp", List.of("wild"), ctx -> plugin.rtp().start(ctx.player()));
        player(plugin, "back", List.of(), ctx -> plugin.back().back(ctx.player()));
        player(plugin, "afk", List.of(), ctx -> plugin.afk().toggle(ctx.player()));
        player(plugin, "enderchest", List.of("ec"), ctx -> ctx.player().openInventory(ctx.player().getEnderChest()));
        player(plugin, "craft", List.of("workbench"), ctx -> ctx.player().openWorkbench(null, true));
        player(plugin, "trash", List.of("bin"),
                ctx -> TrashListener.open(ctx.player(), msg.get("trash.title")));
        player(plugin, "hat", List.of(), ctx -> hat(plugin, ctx.player()));
        command(plugin, "rules", List.of(), ctx -> msg.send(ctx.sender(), "rules.lines"));
        command(plugin, "clearitems", List.of(), ctx -> msg.send(ctx.sender(), "cleanup.done",
                Placeholders.of("count", plugin.cleanup().clean())));
        seen(plugin);
    }

    private static NexusCommand create(NexusEssentials plugin, String id, List<String> aliases) {
        NexusAPI nexus = plugin.nexus();
        return nexus.commands().create(plugin, plugin.settingsFile(), id, id, aliases,
                "nexusessentials.command." + id, plugin.messages());
    }

    private static void command(NexusEssentials plugin, String id, List<String> aliases, Consumer<CommandContext> action) {
        NexusCommand cmd = create(plugin, id, aliases);
        if (cmd != null) {
            cmd.defaultAction(action);
            plugin.nexus().commands().register(cmd);
        }
    }

    /** A command without arguments that only players can use. */
    private static void player(NexusEssentials plugin, String id, List<String> aliases, Consumer<CommandContext> action) {
        command(plugin, id, aliases, playersOnly(plugin, action));
    }

    private static Consumer<CommandContext> playersOnly(NexusEssentials plugin, Consumer<CommandContext> action) {
        return ctx -> {
            if (ctx.isPlayer()) {
                action.accept(ctx);
            } else {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
            }
        };
    }

    private static void tpa(NexusEssentials plugin, String id, boolean here) {
        NexusCommand cmd = create(plugin, id, List.of());
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(playersOnly(plugin, ctx -> new TpaPickerMenu(plugin, here).open(ctx.player())));
        cmd.fallback(playersOnly(plugin, ctx -> ctx.onlinePlayerArg(0)
                        .ifPresent(target -> plugin.tpa().request(ctx.player(), target, here))),
                (sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
        plugin.nexus().commands().register(cmd);
    }

    private static void answer(NexusEssentials plugin, String id, boolean accept) {
        NexusCommand cmd = create(plugin, id, accept ? List.of("tpyes") : List.of("tpno"));
        if (cmd == null) {
            return;
        }
        Consumer<CommandContext> action = playersOnly(plugin, ctx -> {
            if (accept) {
                plugin.tpa().accept(ctx.player(), ctx.arg(0));
            } else {
                plugin.tpa().deny(ctx.player(), ctx.arg(0));
            }
        });
        cmd.defaultAction(action);
        cmd.fallback(action, (sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
        plugin.nexus().commands().register(cmd);
    }

    private static void seen(NexusEssentials plugin) {
        NexusCommand cmd = create(plugin, "seen", List.of());
        if (cmd == null) {
            return;
        }
        NexusAPI nexus = plugin.nexus();
        cmd.defaultAction(ctx -> plugin.messages().send(ctx.sender(), "seen.usage"));
        cmd.fallback(ctx -> PlayerArgs.resolve(plugin, nexus, ctx.sender(), ctx.arg(0), (uuid, name) -> {
            Player online = plugin.getServer().getPlayer(uuid);
            // A vanished player is reported like an offline one.
            if (online != null && (!ctx.isPlayer() || ctx.player().canSee(online))) {
                plugin.messages().send(ctx.sender(), "seen.online", Placeholders.of("player", name));
                return;
            }
            nexus.players().lookup(uuid).thenAccept(record -> plugin.getServer().getScheduler().runTask(plugin, () ->
                    record.ifPresent(found -> plugin.messages().send(ctx.sender(), "seen.offline", Placeholders.create()
                            .add("player", name)
                            .add("time", nexus.time().formatMillis(Math.max(0, System.currentTimeMillis() - found.lastSeen())))
                            .add("date", nexus.time().formatDateTime(found.lastSeen()))))));
        }), (sender, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
        nexus.commands().register(cmd);
    }

    private static void hat(NexusEssentials plugin, Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack held = inventory.getItemInMainHand();
        if (held.getType() == Material.AIR) {
            plugin.messages().send(player, "hat.empty");
            return;
        }
        ItemStack worn = inventory.getHelmet();
        boolean wearing = worn != null && worn.getType() != Material.AIR;
        if (wearing && worn.containsEnchantment(Enchantment.BINDING_CURSE)) {
            plugin.messages().send(player, "hat.bound");
            return;
        }
        ItemStack hat = held.clone();
        hat.setAmount(1);
        held.setAmount(held.getAmount() - 1);
        inventory.setItemInMainHand(held.getAmount() > 0 ? held : null);
        inventory.setHelmet(hat);
        if (wearing) {
            inventory.addItem(worn).values()
                    .forEach(rest -> player.getWorld().dropItemNaturally(player.getLocation(), rest));
        }
        plugin.messages().send(player, "hat.done");
    }
}
