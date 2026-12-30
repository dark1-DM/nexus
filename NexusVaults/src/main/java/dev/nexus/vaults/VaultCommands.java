package dev.nexus.vaults;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;

/** /pv and /pvadmin. */
final class VaultCommands {

    private VaultCommands() {
    }

    static void registerAll(NexusVaults plugin) {
        NexusCommand pv = plugin.nexus().commands().create(plugin, plugin.settings(), "pv", "pv", List.of("vault", "vaults"), "nexusvaults.use", plugin.messages());
        if (pv != null) {
            pv.defaultAction(ctx -> {
                if (ctx.isPlayer()) {
                    plugin.openMenu(ctx.player());
                }
            });
            pv.fallback(ctx -> {
                var page = ctx.intArg(0, 1, 1000);
                if (ctx.isPlayer() && page.isPresent()) {
                    plugin.openOwn(ctx.player(), page.getAsInt());
                }
            }, (sender, args) -> List.of());
            pv.addSub(SubCommand.of("buy").playerOnly().executes(ctx -> plugin.buy(ctx.player())));
            pv.addSub(SubCommand.of("recovered").playerOnly().executes(ctx -> plugin.openRecovery(ctx.player())));
            pv.addSub(SubCommand.of("log").playerOnly().executes(ctx -> plugin.showLog(ctx.player())));
            pv.addSub(SubCommand.of("reload").permission("nexusvaults.admin").executes(ctx -> {
                plugin.reload();
                ctx.reply("info.reloaded");
            }));
            plugin.nexus().commands().register(pv);
        }
        NexusCommand admin = plugin.nexus().commands().create(plugin, plugin.settings(), "pvadmin", "pvadmin", List.of(), "nexusvaults.admin", plugin.messages());
        if (admin != null) {
            admin.fallback(ctx -> {
                if (!ctx.isPlayer()) {
                    return;
                }
                OfflinePlayer target = plugin.getServer().getOfflinePlayerIfCached(ctx.arg(0));
                if (target == null) {
                    ctx.reply("error.unknown-player", Placeholders.of("player", ctx.arg(0)));
                    return;
                }
                view(plugin, ctx, target.getUniqueId().toString(), "title.staff", ctx.arg(0), 1);
            }, (sender, args) -> List.of());
            admin.addSub(SubCommand.of("guild").playerOnly().minArgs(1).executes(ctx -> {
                String owner = plugin.guildOwnerByName(ctx.arg(0));
                if (owner == null) {
                    ctx.reply("error.failed");
                    return;
                }
                view(plugin, ctx, owner, "info.staff-guild", ctx.arg(0), 1);
            }));
            plugin.nexus().commands().register(admin);
        }
    }

    private static void view(NexusVaults plugin, CommandContext ctx, String owner, String title, String name, int pageArg) {
        Player staff = ctx.player();
        int page = ctx.size() > pageArg ? ctx.intArg(pageArg, 1, 1000).orElse(0) : 1;
        if (page < 1) {
            return;
        }
        java.util.function.BooleanSupplier edit = () -> staff.hasPermission("nexusvaults.admin.edit");
        plugin.service().open(staff, owner, page, plugin.messages().get(title, Placeholders.of("player", name, "page", String.valueOf(page)), staff), edit, edit);
    }
}
