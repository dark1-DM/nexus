package dev.nexus.pets.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.pets.NexusPets;
import dev.nexus.pets.PetData;
import dev.nexus.pets.PetService;
import dev.nexus.pets.menu.PetMenu;
import dev.nexus.pets.menu.PetsMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;

/** /pets: stable, call, home, mode, rename, feed, ability, evolve, release, give, egg, level, reload. */
public final class PetCommands {

    private PetCommands() {
    }

    public static void registerAll(NexusPets plugin) {
        MessageBundle msg = plugin.messages();
        PetService s = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "pets", "pets", List.of("pet"), "nexuspets.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new PetsMenu(plugin).open(ctx.player());
            } else {
                msg.send(ctx.sender(), "help");
            }
        });
        cmd.addSub(SubCommand.of("help").executes(ctx -> msg.send(ctx.sender(), "help")));
        cmd.addSub(SubCommand.of("stable").playerOnly().executes(ctx -> new PetsMenu(plugin).open(ctx.player())));
        cmd.addSub(SubCommand.of("call").playerOnly().executes(ctx -> {
            Player p = ctx.player();
            PetData pet = ctx.size() > 0 ? find(s, p, ctx.arg(0)) : s.pet(p.getUniqueId(), s.account(p.getUniqueId()) == null ? 0 : s.account(p.getUniqueId()).activeId()).orElse(null);
            if (pet == null) {
                ctx.reply("no-such-pet");
                return;
            }
            PetService.Result r = s.summon(p, pet);
            ctx.reply("summon." + r.name().toLowerCase(), Placeholders.of("name", pet.name));
        }).completes((sender, a) -> a.length == 1 && sender instanceof Player pl ? s.owned(pl.getUniqueId()).stream().map(x -> x.name).toList() : List.of()));
        cmd.addSub(SubCommand.of("home").playerOnly().executes(ctx -> {
            s.dismiss(ctx.player().getUniqueId(), true);
            ctx.reply("home");
        }));
        cmd.addSub(SubCommand.of("mode").playerOnly().executes(ctx -> {
            PetService.Mode m = ctx.size() > 0 ? PetService.Mode.of(ctx.arg(0)) : s.mode(ctx.player().getUniqueId()).next();
            s.setMode(ctx.player(), m);
            ctx.reply("mode", Placeholders.of("mode", m.key()));
        }).completes((sender, a) -> a.length == 1 ? List.of("follow", "defend", "passive") : List.of()));
        cmd.addSub(SubCommand.of("ability").playerOnly().executes(ctx -> ctx.reply("ability." + s.useAbility(ctx.player()).name().toLowerCase())));
        cmd.addSub(SubCommand.of("info").playerOnly().executes(ctx -> {
            var pet = s.active(ctx.player().getUniqueId());
            if (pet.isEmpty()) {
                ctx.reply("none-out");
            } else {
                new PetMenu(plugin, pet.get()).open(ctx.player());
            }
        }));
        cmd.addSub(SubCommand.of("rename").playerOnly().minArgs(1).executes(ctx -> {
            var pet = s.active(ctx.player().getUniqueId());
            if (pet.isEmpty()) {
                ctx.reply("none-out");
                return;
            }
            String name = ctx.joined(0);
            ctx.reply(s.rename(ctx.player(), pet.get(), name) ? "rename.ok" : "rename.bad", Placeholders.of("name", name));
        }));
        cmd.addSub(SubCommand.of("evolve").playerOnly().executes(ctx -> {
            var pet = s.active(ctx.player().getUniqueId());
            if (pet.isEmpty()) {
                ctx.reply("none-out");
                return;
            }
            ctx.reply("evolve." + s.evolve(ctx.player(), pet.get()).name().toLowerCase());
        }));
        cmd.addSub(SubCommand.of("release").playerOnly().minArgs(1).executes(ctx -> {
            Player p = ctx.player();
            PetData pet = find(s, p, ctx.arg(0));
            if (pet == null) {
                ctx.reply("no-such-pet");
                return;
            }
            if (ctx.size() < 2 || !ctx.arg(1).equalsIgnoreCase("confirm")) {
                ctx.reply("release-confirm", Placeholders.of("name", pet.name));
                return;
            }
            s.release(p, pet.id).thenAccept(ok -> ctx.reply("released", Placeholders.of("name", pet.name)));
        }));
        cmd.addSub(SubCommand.of("give").permission("nexuspets.admin.give").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            int level = ctx.size() > 2 ? ctx.intArg(2, 1, 100).orElse(1) : 1;
            s.give(target, ctx.arg(1).toLowerCase(Locale.ROOT), level).thenAccept(r -> ctx.reply("give." + r.name().toLowerCase(), Placeholders.of("player", target.getName())));
        }).completes((sender, a) -> a.length == 2 ? s.catalog().all().stream().map(x -> x.id()).toList() : List.of()));
        cmd.addSub(SubCommand.of("egg").permission("nexuspets.admin.give").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            if (target == null) {
                ctx.coreMessages().send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            ItemStack egg = s.egg(ctx.arg(1).toLowerCase(Locale.ROOT), ctx.size() > 2 ? ctx.intArg(2, 1, 100).orElse(1) : 1);
            if (egg == null) {
                ctx.reply("give.unknown_species", Placeholders.of("player", target.getName()));
                return;
            }
            target.getInventory().addItem(egg).values().forEach(l -> target.getWorld().dropItem(target.getLocation(), l));
            ctx.reply("egg.given", Placeholders.of("player", target.getName()));
        }).completes((sender, a) -> a.length == 2 ? s.catalog().all().stream().map(x -> x.id()).toList() : List.of()));
        cmd.addSub(SubCommand.of("level").permission("nexuspets.admin.players").minArgs(2).executes(ctx -> {
            Player target = ctx.onlinePlayerArg(0).orElse(null);
            var pet = target == null ? java.util.Optional.<PetData>empty() : s.active(target.getUniqueId());
            if (pet.isEmpty()) {
                ctx.reply("none-out");
                return;
            }
            pet.get().level = Math.max(1, Math.min(s.settings().maxLevel(), ctx.intArg(1, 1, 1000).orElse(pet.get().level)));
            pet.get().xp = 0;
            pet.get().touch();
            ctx.reply("level.set", Placeholders.of("level", pet.get().level));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexuspets.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("reloaded");
        }));
        plugin.nexus().commands().register(cmd);
    }

    private static PetData find(PetService s, Player p, String key) {
        for (PetData d : s.owned(p.getUniqueId())) {
            if (d.name.equalsIgnoreCase(key) || String.valueOf(d.id).equals(key)) {
                return d;
            }
        }
        return null;
    }
}
