package dev.nexus.magic.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.magic.MagicService;
import dev.nexus.magic.NexusMagic;
import dev.nexus.magic.SpellDef;
import dev.nexus.magic.menu.CraftMenu;
import dev.nexus.magic.menu.SpellBookMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /magic: spell book, cast, bind, learn, craft, wand and admin tools. */
public final class MagicCommands {

    private MagicCommands() {
    }

    public static void registerAll(NexusMagic plugin) {
        MessageBundle msg = plugin.messages();
        MagicService svc = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "magic", "magic", List.of("spell", "spells"), "nexusmagic.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new SpellBookMenu(plugin).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("book").playerOnly().executes(ctx -> new SpellBookMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("craft").playerOnly().executes(ctx -> new CraftMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("cast").playerOnly().executes(ctx -> {
            if (ctx.args().length == 0) {
                plugin.listener().report(ctx.player(), svc.castSelected(ctx.player()));
            } else {
                plugin.listener().report(ctx.player(), svc.cast(ctx.player(), ctx.arg(0)));
            }
        }).completes((s, a) -> a.length == 1 && s instanceof Player p ? svc.known(p.getUniqueId()).stream().filter(k -> k.startsWith(a[0].toLowerCase(Locale.ROOT))).toList() : List.of()));
        cmd.addSub(SubCommand.of("bind").playerOnly().minArgs(2).executes(ctx -> {
            int slot = ctx.intArg(0, 1, 6).orElse(1) - 1;
            SpellDef spell = svc.catalog().get(ctx.arg(1));
            if (svc.bind(ctx.player(), slot, ctx.arg(1))) {
                ctx.reply("bound", Placeholders.create().add("slot", slot + 1).parsed("spell", spell.name()));
            } else {
                ctx.reply("bind-failed");
            }
        }));
        cmd.addSub(SubCommand.of("slot").playerOnly().minArgs(1).executes(ctx -> {
            svc.select(ctx.player(), ctx.intArg(0, 1, 6).orElse(1) - 1);
            String id = svc.inSlot(ctx.player().getUniqueId(), svc.selected(ctx.player().getUniqueId()));
            ctx.reply("slot-selected", Placeholders.create().add("slot", svc.selected(ctx.player().getUniqueId()) + 1)
                    .parsed("spell", id == null ? "-" : svc.catalog().get(id).name()));
        }));
        cmd.addSub(SubCommand.of("wand").playerOnly().executes(ctx -> {
            ctx.player().getInventory().addItem(plugin.listener().wand());
            ctx.reply("wand-given");
        }));
        cmd.addSub(SubCommand.of("mana").playerOnly().executes(ctx -> ctx.reply("mana", Placeholders.create()
                .add("mana", (int) svc.mana(ctx.player().getUniqueId())).add("max", (int) svc.maxMana(ctx.player().getUniqueId())))));
        cmd.addSub(SubCommand.of("give").permission("nexusmagic.admin.give").minArgs(3).executes(ctx -> {
            Player target = Bukkit.getPlayerExact(ctx.arg(0));
            SpellDef spell = svc.catalog().get(ctx.arg(2));
            if (target == null || spell == null) {
                ctx.reply("unknown-target");
                return;
            }
            svc.giveBack(target, ctx.arg(1).equalsIgnoreCase("scroll") ? svc.scroll(spell) : svc.book(spell));
            ctx.reply("given", Placeholders.create().add("player", target.getName()).parsed("spell", spell.name()));
        }));
        cmd.addSub(SubCommand.of("forget").permission("nexusmagic.admin.players").minArgs(2).executes(ctx -> {
            Player target = Bukkit.getPlayerExact(ctx.arg(0));
            if (target == null || svc.catalog().get(ctx.arg(1)) == null) {
                ctx.reply("unknown-target");
                return;
            }
            svc.forget(target.getUniqueId(), ctx.arg(1).toLowerCase(Locale.ROOT));
            ctx.reply("forgot", Placeholders.create().add("player", target.getName()));
        }));
        cmd.addSub(SubCommand.of("setmana").permission("nexusmagic.admin.players").minArgs(2).executes(ctx -> {
            Player target = Bukkit.getPlayerExact(ctx.arg(0));
            if (target == null) {
                ctx.reply("unknown-target");
                return;
            }
            svc.setMana(target.getUniqueId(), ctx.intArg(1, 0, 1000).orElse(0));
            ctx.reply("mana", Placeholders.create().add("mana", (int) svc.mana(target.getUniqueId())).add("max", (int) svc.maxMana(target.getUniqueId())));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusmagic.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }
}
