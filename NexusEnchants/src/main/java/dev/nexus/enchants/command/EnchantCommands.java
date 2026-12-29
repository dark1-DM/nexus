package dev.nexus.enchants.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.enchants.EnchantDef;
import dev.nexus.enchants.EnchantService;
import dev.nexus.enchants.NexusEnchants;
import dev.nexus.enchants.menu.BrowseMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /enchants: browse, info, give, apply, remove, reload. */
public final class EnchantCommands {

    private EnchantCommands() {
    }

    public static void registerAll(NexusEnchants plugin) {
        MessageBundle msg = plugin.messages();
        EnchantService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "enchants", "enchants", List.of("customenchants"),
                "nexusenchants.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new BrowseMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("list").executes(ctx -> {
            if (ctx.isPlayer()) {
                new BrowseMenu(plugin).open(ctx.player());
                return;
            }
            for (EnchantDef def : service.catalog().all()) {
                msg.send(ctx.sender(), "list-line", Placeholders.create().parsed("name", def.name()).add("id", def.id()).add("max", def.maxLevel()));
            }
        }));
        cmd.addSub(SubCommand.of("info").minArgs(1).executes(ctx -> {
            EnchantDef def = service.catalog().get(ctx.arg(0));
            if (def == null) {
                ctx.reply("error.unknown", Placeholders.of("id", ctx.arg(0)));
                return;
            }
            msg.send(ctx.sender(), "item-info", Placeholders.create().parsed("name", def.name()).add("id", def.id()).add("max", def.maxLevel())
                    .add("rarity", def.rarity()).parsed("description", def.description())
                    .add("targets", def.targets().isEmpty() ? "any" : String.join(", ", def.targets()).toLowerCase(Locale.ROOT))
                    .add("conflicts", def.conflicts().isEmpty() ? "none" : String.join(", ", def.conflicts())));
        }).completes((s, a) -> a.length == 1 ? ids(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("give").permission("nexusenchants.admin.give").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.reply("error.no-player", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            EnchantDef def = service.catalog().get(ctx.arg(1));
            if (def == null) {
                ctx.reply("error.unknown", Placeholders.of("id", ctx.arg(1)));
                return;
            }
            int level = ctx.intArg(2, 1, def.maxLevel()).orElse(1);
            ItemStack book = service.book(def, level);
            target.getInventory().addItem(book).values().forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
            ctx.reply("done.given", Placeholders.create().parsed("name", def.name()).add("level", EnchantService.roman(level)).add("player", target.getName()));
        }).completes((s, a) -> a.length == 1 ? dev.nexus.core.command.PlayerArgs.online(plugin, a[0]) : a.length == 2 ? ids(plugin, a[1]) : List.of()));
        cmd.addSub(SubCommand.of("apply").permission("nexusenchants.apply").playerOnly().minArgs(1).executes(ctx -> apply(plugin, ctx))
                .completes((s, a) -> a.length == 1 ? ids(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("remove").permission("nexusenchants.apply").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            ItemStack held = p.getInventory().getItemInMainHand();
            if (held.getType().isAir()) {
                ctx.reply("error.no-item");
                return;
            }
            ctx.reply(service.remove(held, ctx.arg(0)) ? "done.removed" : "error.not-on-item", Placeholders.of("id", ctx.arg(0)));
        }).completes((s, a) -> a.length == 1 && s instanceof Player p
                ? new ArrayList<>(service.enchantsOf(p.getInventory().getItemInMainHand()).keySet()) : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusenchants.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static void apply(NexusEnchants plugin, CommandContext ctx) {
        EnchantService service = plugin.service();
        Player p = ctx.player();
        EnchantDef def = service.catalog().get(ctx.arg(0));
        if (def == null) {
            ctx.reply("error.unknown", Placeholders.of("id", ctx.arg(0)));
            return;
        }
        ItemStack held = p.getInventory().getItemInMainHand();
        int level = ctx.intArg(1, 1, def.maxLevel()).orElse(1);
        boolean force = p.hasPermission("nexusenchants.admin.bypass");
        EnchantService.Result r = service.apply(held, def.id(), level, force);
        if (r == EnchantService.Result.OK) {
            p.getInventory().setItemInMainHand(held);
            ctx.reply("done.applied", Placeholders.create().parsed("name", def.name()).add("level", EnchantService.roman(level)));
        } else {
            ctx.reply("error." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                    Placeholders.create().parsed("name", def.name()).add("limit", service.perItemLimit()).add("max", def.maxLevel()));
        }
    }

    private static List<String> ids(NexusEnchants plugin, String typed) {
        List<String> out = new ArrayList<>();
        for (EnchantDef def : plugin.service().catalog().all()) {
            if (def.id().startsWith(typed.toLowerCase(Locale.ROOT))) {
                out.add(def.id());
            }
        }
        return out;
    }
}
