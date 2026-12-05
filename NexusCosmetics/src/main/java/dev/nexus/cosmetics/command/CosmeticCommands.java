package dev.nexus.cosmetics.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.cosmetics.Cosmetic;
import dev.nexus.cosmetics.CosmeticService;
import dev.nexus.cosmetics.CosmeticType;
import dev.nexus.cosmetics.NexusCosmetics;
import dev.nexus.cosmetics.menu.CategoryMenu;
import dev.nexus.cosmetics.menu.CosmeticsMenu;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** /cosmetics (aliases /cosmetic, /ncosmetics). Name and aliases come from config.yml. */
public final class CosmeticCommands {

    private static final String GIVE = "nexuscosmetics.admin.give";
    private static final String EQUIP_OTHERS = "nexuscosmetics.admin.equip";
    private static final String VICTORY = "nexuscosmetics.admin.victory";
    private static final String INFO = "nexuscosmetics.admin.info";
    private static final String RELOAD = "nexuscosmetics.admin.reload";

    private CosmeticCommands() {
    }

    public static void registerAll(NexusCosmetics plugin) {
        plugin.nexus().commands().register(cosmetics(plugin));
    }

    static NexusCommand cosmetics(NexusCosmetics plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "cosmetics", "cosmetics",
                List.of("cosmetic", "ncosmetics"), "nexuscosmetics.use", plugin.messages());
        if (cmd == null) {
            return null;
        }
        var msg = plugin.messages();
        CosmeticService service = plugin.cosmetics();
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                new CosmeticsMenu(plugin, ctx.player()).open(ctx.player());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("menu").aliases("gui").playerOnly().executes(ctx -> {
            if (ctx.size() >= 1) {
                CosmeticType type = type(plugin, ctx.sender(), ctx.arg(0));
                if (type != null) {
                    new CategoryMenu(plugin, ctx.player(), type).open(ctx.player());
                }
                return;
            }
            new CosmeticsMenu(plugin, ctx.player()).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? typeIds() : List.of()));
        cmd.addSub(SubCommand.of("list").playerOnly().executes(ctx -> {
            List<CosmeticType> types = new ArrayList<>();
            if (ctx.size() >= 1) {
                CosmeticType type = type(plugin, ctx.sender(), ctx.arg(0));
                if (type == null) {
                    return;
                }
                types.add(type);
            } else {
                types.addAll(Arrays.asList(CosmeticType.values()));
            }
            Player p = ctx.player();
            for (CosmeticType type : types) {
                msg.send(p, "list-header", Placeholders.of("type", plugin.typeName(type),
                        "owned", service.ownedCount(p, type), "total", plugin.catalog().of(type).size()));
                for (Cosmetic c : plugin.catalog().of(type)) {
                    Cosmetic worn = service.active(p, type);
                    String state = worn != null && worn.id().equals(c.id()) ? "equipped" : service.owns(p, c) ? "owned" : "locked";
                    msg.send(p, "list-line", Placeholders.create().parsed("state", msg.file().getString("state." + state, ""))
                            .parsed("cosmetic", plugin.displayName(c)).add("id", c.id()));
                }
            }
        }).completes((s, a) -> a.length == 1 ? typeIds() : List.of()));
        cmd.addSub(SubCommand.of("equip").aliases("wear").minArgs(1).executes(ctx -> {
            Cosmetic c = cosmetic(plugin, ctx.sender(), ctx.arg(0));
            if (c == null) {
                return;
            }
            if (ctx.size() >= 2) {
                if (!plugin.nexus().permissions().has(ctx.sender(), EQUIP_OTHERS)) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                ctx.onlinePlayerArg(1).ifPresent(target -> {
                    CosmeticService.EquipResult r = service.equip(target, c);
                    if (r == CosmeticService.EquipResult.OK) {
                        msg.send(ctx.sender(), "equip.other", Placeholders.create().parsed("cosmetic", plugin.displayName(c))
                                .add("player", target.getName()));
                        plugin.nexus().audit().record(ctx.sender(), plugin, "cosmetic.equip", target.getName(), c.id());
                    } else {
                        tellEquip(plugin, ctx.sender(), c, r);
                    }
                });
                return;
            }
            if (!ctx.isPlayer()) {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            equipAndTell(plugin, ctx.player(), c);
        }).completes((s, a) -> a.length == 1 ? plugin.catalog().ids()
                : a.length == 2 && plugin.nexus().permissions().has(s, EQUIP_OTHERS) ? PlayerArgs.online(plugin, a[1]) : List.of()));
        cmd.addSub(SubCommand.of("unequip").aliases("remove", "off").executes(ctx -> {
            String what = ctx.arg(0, "all");
            Player target;
            if (ctx.size() >= 2) {
                if (!plugin.nexus().permissions().has(ctx.sender(), EQUIP_OTHERS)) {
                    plugin.nexus().coreMessages().send(ctx.sender(), "general.no-permission");
                    return;
                }
                target = ctx.onlinePlayerArg(1).orElse(null);
                if (target == null) {
                    return;
                }
            } else if (ctx.isPlayer()) {
                target = ctx.player();
            } else {
                plugin.nexus().coreMessages().send(ctx.sender(), "general.player-only");
                return;
            }
            boolean other = target != ctx.sender();
            if (what.equalsIgnoreCase("all")) {
                service.unequipAll(target);
                msg.send(ctx.sender(), other ? "equip.other-off" : "equip.unequipped-all",
                        Placeholders.of("type", "all", "player", target.getName()));
                return;
            }
            CosmeticType type = CosmeticType.parse(what);
            if (type == null) {
                Cosmetic c = plugin.catalog().get(what);
                type = c == null ? null : c.type();
            }
            if (type == null) {
                type(plugin, ctx.sender(), what);
                return;
            }
            Cosmetic removed = service.unequip(target, type);
            if (removed == null) {
                msg.send(ctx.sender(), "equip.nothing");
            } else if (other) {
                msg.send(ctx.sender(), "equip.other-off", Placeholders.of("type", plugin.typeName(type), "player", target.getName()));
            } else {
                msg.send(ctx.sender(), "equip.unequipped", Placeholders.create().parsed("cosmetic", plugin.displayName(removed)));
            }
        }).completes((s, a) -> {
            if (a.length == 1) {
                List<String> out = new ArrayList<>(typeIds());
                out.add("all");
                return out;
            }
            return a.length == 2 && plugin.nexus().permissions().has(s, EQUIP_OTHERS) ? PlayerArgs.online(plugin, a[1]) : List.of();
        }));
        cmd.addSub(SubCommand.of("preview").aliases("try").playerOnly().minArgs(1).executes(ctx -> {
            Cosmetic c = cosmetic(plugin, ctx.sender(), ctx.arg(0));
            if (c != null) {
                previewAndTell(plugin, ctx.player(), c);
            }
        }).completes((s, a) -> a.length == 1 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("buy").aliases("purchase").playerOnly().minArgs(1).executes(ctx -> {
            Cosmetic c = cosmetic(plugin, ctx.sender(), ctx.arg(0));
            if (c != null) {
                buyWithConfirm(plugin, ctx.player(), c, null);
            }
        }).completes((s, a) -> a.length == 1 ? plugin.catalog().all().stream().filter(Cosmetic::buyable).map(Cosmetic::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("hide").aliases("toggle").playerOnly().executes(ctx -> {
            boolean hidden = service.toggleHide(ctx.player());
            msg.send(ctx.player(), hidden ? "hide.hidden" : "hide.shown");
        }));
        cmd.addSub(SubCommand.of("world").playerOnly().executes(ctx -> {
            boolean off = service.toggleWorld(ctx.player());
            msg.send(ctx.player(), off ? "world.off" : "world.on", Placeholders.of("world", ctx.player().getWorld().getName()));
        }));
        cmd.addSub(SubCommand.of("wardrobe").aliases("outfit").playerOnly().executes(ctx -> {
            int shown = service.previewEquipped(ctx.player());
            msg.send(ctx.player(), shown > 0 ? "wardrobe.started" : "wardrobe.empty", Placeholders.of("count", shown));
        }));
        cmd.addSub(SubCommand.of("give").aliases("unlock").permission(GIVE).minArgs(2).executes(ctx -> {
            Cosmetic c = cosmetic(plugin, ctx.sender(), ctx.arg(1));
            if (c == null) {
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                    service.give(uuid, c, "admin").whenComplete((added, error) -> {
                        Placeholders ph = Placeholders.create().parsed("cosmetic", plugin.displayName(c)).add("player", name);
                        if (error != null) {
                            msg.send(ctx.sender(), "buy.failed", ph);
                            return;
                        }
                        if (!added) {
                            msg.send(ctx.sender(), "admin.already-has", ph);
                            return;
                        }
                        msg.send(ctx.sender(), "admin.given", ph);
                        plugin.nexus().audit().record(ctx.sender(), plugin, "cosmetic.give", name, c.id());
                        Player online = plugin.getServer().getPlayer(uuid);
                        if (online != null && online != ctx.sender()) {
                            msg.send(online, "admin.given-target", ph);
                        }
                    }));
        }).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : a.length == 2 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("take").aliases("lock").permission(GIVE).minArgs(2).executes(ctx -> {
            Cosmetic c = cosmetic(plugin, ctx.sender(), ctx.arg(1));
            if (c == null) {
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) ->
                    service.take(uuid, c).whenComplete((removed, error) -> {
                        Placeholders ph = Placeholders.create().parsed("cosmetic", plugin.displayName(c)).add("player", name);
                        if (error != null) {
                            msg.send(ctx.sender(), "buy.failed", ph);
                        } else if (!removed) {
                            msg.send(ctx.sender(), "admin.not-had", ph);
                        } else {
                            msg.send(ctx.sender(), "admin.taken", ph);
                            plugin.nexus().audit().record(ctx.sender(), plugin, "cosmetic.take", name, c.id());
                        }
                    }));
        }).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : a.length == 2 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("victory").permission(VICTORY).minArgs(1).executes(ctx ->
                ctx.onlinePlayerArg(0).ifPresent(target -> msg.send(ctx.sender(),
                        service.victory(target, true) ? "admin.victory" : "admin.no-victory", Placeholders.of("player", target.getName()))))
                .completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("info").permission(INFO).minArgs(1).executes(ctx ->
                ctx.onlinePlayerArg(0).ifPresent(target -> {
                    msg.send(ctx.sender(), "admin.info-header", Placeholders.of("player", target.getName(),
                            "owned", service.ownedCount(target), "total", plugin.catalog().size()));
                    for (CosmeticType t : CosmeticType.values()) {
                        Cosmetic c = service.active(target, t);
                        msg.send(ctx.sender(), "admin.info-line", Placeholders.create().add("type", plugin.typeName(t))
                                .parsed("cosmetic", c == null ? msg.file().getString("none", "none") : plugin.displayName(c)));
                    }
                })).completes((s, a) -> a.length == 1 ? PlayerArgs.online(plugin, a[0]) : List.of()));
        cmd.addSub(SubCommand.of("stats").permission(INFO).executes(ctx -> msg.send(ctx.sender(), "admin.stats",
                Placeholders.create().add("effects", plugin.engine().loopingCount()).add("animations", plugin.engine().animationCount())
                        .add("pets", plugin.pets().count()).add("particles", plugin.engine().lastParticles())
                        .add("limit", plugin.settingsFile().getInt("engine.max-particles-per-tick", 4000)))));
        cmd.addSub(SubCommand.of("reload").permission(RELOAD).executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "admin.reloaded", Placeholders.of("count", plugin.catalog().size()));
        }));
        return cmd;
    }

    private static List<String> typeIds() {
        return Arrays.stream(CosmeticType.values()).map(CosmeticType::id).toList();
    }

    private static CosmeticType type(NexusCosmetics plugin, CommandSender sender, String raw) {
        CosmeticType type = CosmeticType.parse(raw);
        if (type == null) {
            plugin.messages().send(sender, "unknown-type", Placeholders.of("id", String.valueOf(raw), "types", String.join(", ", typeIds())));
        }
        return type;
    }

    private static Cosmetic cosmetic(NexusCosmetics plugin, CommandSender sender, String raw) {
        Cosmetic c = plugin.catalog().get(raw);
        if (c == null) {
            plugin.messages().send(sender, "unknown-cosmetic", Placeholders.of("id", String.valueOf(raw)));
        }
        return c;
    }

    /** Equips for the player and tells them how it went. */
    public static void equipAndTell(NexusCosmetics plugin, Player player, Cosmetic c) {
        CosmeticService.EquipResult r = plugin.cosmetics().equip(player, c);
        if (r == CosmeticService.EquipResult.OK) {
            plugin.messages().send(player, "equip.equipped", Placeholders.create().parsed("cosmetic", plugin.displayName(c))
                    .add("type", plugin.typeName(c.type())));
            plugin.nexus().sounds().play(player, "success");
        } else {
            tellEquip(plugin, player, c, r);
        }
    }

    private static void tellEquip(NexusCosmetics plugin, CommandSender to, Cosmetic c, CosmeticService.EquipResult r) {
        Placeholders ph = Placeholders.create().parsed("cosmetic", plugin.displayName(c)).add("type", plugin.typeName(c.type()));
        switch (r) {
            case NOT_OWNED -> plugin.messages().send(to, "equip.not-owned", ph);
            case TYPE_DENIED -> plugin.messages().send(to, "equip.type-denied", ph);
            case DISABLED_WORLD -> plugin.messages().send(to, "equip.disabled-world", ph);
            default -> { // cancelled by another plugin (which tells the player) or still loading
            }
        }
        if (to instanceof Player p) {
            plugin.nexus().sounds().play(p, "error");
        }
    }

    public static void previewAndTell(NexusCosmetics plugin, Player player, Cosmetic c) {
        if (plugin.cosmetics().preview(player, c)) {
            plugin.messages().send(player, "preview.started", Placeholders.create().parsed("cosmetic", plugin.displayName(c)));
        } else {
            plugin.messages().send(player, "preview.busy");
        }
    }

    /** Asks for confirmation (purchase.confirm) and buys. {@code parent} is the menu to return to, or null. */
    public static void buyWithConfirm(NexusCosmetics plugin, Player player, Cosmetic c, Menu parent) {
        var msg = plugin.messages();
        String price = plugin.nexus().economy().format(c.price());
        Placeholders ph = Placeholders.create().parsed("cosmetic", plugin.displayName(c)).add("price", price);
        if (plugin.cosmetics().owns(player, c)) {
            msg.send(player, "buy.already-owned", ph);
            return;
        }
        if (!c.buyable()) {
            String how = msg.file().getString("how." + c.unlock().name().toLowerCase(java.util.Locale.ROOT), "");
            msg.send(player, "buy.not-for-sale", ph.parsed("how", how));
            return;
        }
        Runnable doBuy = () -> plugin.cosmetics().buy(player, c).thenAccept(result -> {
            switch (result) {
                case BOUGHT -> {
                    msg.send(player, "buy.bought", ph);
                    plugin.nexus().sounds().play(player, "purchase");
                }
                case ALREADY_OWNED -> msg.send(player, "buy.already-owned", ph);
                case NOT_ENOUGH_MONEY -> msg.send(player, "buy.not-enough-money", ph);
                case ECONOMY_UNAVAILABLE -> msg.send(player, "buy.economy-unavailable", ph);
                case NOT_FOR_SALE -> msg.send(player, "buy.not-for-sale", ph.parsed("how", ""));
                case FAILED -> msg.send(player, "buy.failed", ph);
            }
            if (result != CosmeticService.BuyResult.BOUGHT) {
                plugin.nexus().sounds().play(player, "error");
            }
            if (parent != null && player.getOpenInventory().getTopInventory().getHolder() == parent) {
                parent.refresh();
            }
        });
        if (!plugin.settingsFile().getBoolean("purchase.confirm", true)) {
            doBuy.run();
            return;
        }
        String question = msg.file().getString("buy.confirm", "Buy <cosmetic> for <price>?");
        ConfirmMenu.builder(plugin).question(question).placeholders(ph).parent(parent)
                .onConfirm(p -> {
                    doBuy.run();
                    if (parent != null) {
                        parent.open(p);
                    } else {
                        p.closeInventory();
                    }
                }).open(player);
    }
}
