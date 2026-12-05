package dev.nexus.items.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.items.CustomItem;
import dev.nexus.items.ItemCategory;
import dev.nexus.items.ItemEditor;
import dev.nexus.items.ItemRecipes;
import dev.nexus.items.NexusItems;
import dev.nexus.items.menu.BrowseMenu;
import dev.nexus.items.menu.CategoryMenu;
import dev.nexus.items.menu.EditorMenu;
import dev.nexus.items.menu.ItemEditMenu;
import dev.nexus.items.menu.RecipeMenu;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/** /nitems (aliases /citems, /customitems). Name and aliases come from config.yml. */
public final class ItemCommands {

    private static final String GIVE = "nexusitems.admin.give";

    private ItemCommands() {
    }

    public static void registerAll(NexusItems plugin) {
        plugin.nexus().commands().register(items(plugin));
    }

    /** "ruby" means "nexus:ruby"; any other plugin's items need their namespace (itemsadder:..., mmoitems:...). */
    static String reference(String input) {
        return input.contains(":") ? input : "nexus:" + input.toLowerCase(java.util.Locale.ROOT);
    }

    static List<String> references(NexusItems plugin) {
        List<String> out = new ArrayList<>(plugin.catalog().ids());
        for (String ref : plugin.nexus().customItems().references()) {
            if (!ref.startsWith("nexus:")) {
                out.add(ref);
            }
        }
        return out;
    }

    static NexusCommand items(NexusItems plugin) {
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "items", "nitems",
                List.of("citems", "customitems"), "nexusitems.browse", plugin.messages());
        if (cmd == null) {
            return null;
        }
        var msg = plugin.messages();
        var core = plugin.nexus().coreMessages();
        cmd.defaultAction(ctx -> {
            if (!ctx.isPlayer()) {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
                return;
            }
            new BrowseMenu(plugin, ctx.player()).open(ctx.player());
        });
        cmd.addSub(SubCommand.of("browse").aliases("menu", "gui").playerOnly().executes(ctx -> {
            if (ctx.size() >= 1) {
                ItemCategory c = plugin.catalog().category(ctx.arg(0));
                if (c != null) {
                    new CategoryMenu(plugin, ctx.player(), c).parent(new BrowseMenu(plugin, ctx.player())).open(ctx.player());
                    return;
                }
            }
            new BrowseMenu(plugin, ctx.player()).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? plugin.catalog().categories().stream().map(ItemCategory::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("recipe").playerOnly().minArgs(1).executes(ctx -> {
            CustomItem item = plugin.catalog().get(ctx.arg(0));
            if (item == null) {
                msg.send(ctx.sender(), "error.unknown-item", Placeholders.of("item", ctx.arg(0)));
                return;
            }
            if (plugin.getServer().getRecipe(ItemRecipes.key(plugin, item.id())) == null) {
                msg.send(ctx.sender(), "recipe.none", Placeholders.create().parsed("item", item.name()));
                return;
            }
            new RecipeMenu(plugin, ctx.player(), item).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? plugin.catalog().ids() : List.of()));
        cmd.addSub(SubCommand.of("give").permission(GIVE).minArgs(2).executes(ctx -> {
            Player target = plugin.getServer().getPlayerExact(ctx.arg(0));
            if (target == null) {
                core.send(ctx.sender(), "general.player-not-online", Placeholders.of("player", ctx.arg(0)));
                return;
            }
            give(plugin, ctx.sender(), target, ctx.arg(1), ctx.size() >= 3 ? ctx.intArg(2, 1, 2304) : OptionalInt.of(1));
        }).completes((s, a) -> switch (a.length) {
            case 1 -> PlayerArgs.online(plugin, a[0]);
            case 2 -> references(plugin);
            default -> List.of();
        }));
        cmd.addSub(SubCommand.of("get").permission(GIVE).playerOnly().minArgs(1).executes(ctx ->
                give(plugin, ctx.sender(), ctx.player(), ctx.arg(0), ctx.size() >= 2 ? ctx.intArg(1, 1, 2304) : OptionalInt.of(1)))
                .completes((s, a) -> a.length == 1 ? references(plugin) : List.of()));
        cmd.addSub(SubCommand.of("list").permission(GIVE).executes(ctx -> {
            String category = ctx.size() >= 1 ? ctx.arg(0).toLowerCase(java.util.Locale.ROOT) : null;
            msg.send(ctx.sender(), "list.header", Placeholders.create().add("count", plugin.catalog().size()));
            for (CustomItem i : plugin.catalog().all()) {
                if (category == null || i.category().equals(category)) {
                    msg.send(ctx.sender(), "list.line", Placeholders.create().add("id", i.id()).parsed("item", i.name())
                            .parsed("rarity", i.rarity().name()).add("category", i.category()));
                }
            }
        }).completes((s, a) -> a.length == 1 ? plugin.catalog().categories().stream().map(ItemCategory::id).toList() : List.of()));
        cmd.addSub(SubCommand.of("info").aliases("held", "identify").playerOnly().executes(ctx -> {
            ItemStack held = ctx.player().getInventory().getItemInMainHand();
            CustomItem item = plugin.factory().itemOf(held);
            if (item != null) {
                msg.send(ctx.sender(), "info.nexus", Placeholders.create().add("id", item.id()).parsed("item", item.name())
                        .parsed("rarity", item.rarity().name()).add("category", item.category())
                        .add("abilities", item.abilities().size()));
                return;
            }
            String ref = plugin.nexus().customItems().identify(held);
            msg.send(ctx.sender(), ref != null ? "info.external" : "info.plain",
                    Placeholders.create().add("ref", ref == null ? "" : ref).add("material", held.getType().name()));
        }));
        cmd.addSub(SubCommand.of("create").permission(ItemEditor.PERMISSION).playerOnly().minArgs(1).executes(ctx -> {
            ItemStack held = ctx.player().getInventory().getItemInMainHand();
            if (held.getType().isAir()) {
                msg.send(ctx.sender(), "editor.hold-item");
                return;
            }
            String id = ctx.arg(0).toLowerCase(java.util.Locale.ROOT);
            if (!plugin.editor().createFrom(id, held)) {
                msg.send(ctx.sender(), "editor.bad-id", Placeholders.of("item", id));
                return;
            }
            msg.send(ctx.sender(), "editor.created", Placeholders.of("item", id));
            plugin.nexus().audit().record(ctx.sender(), plugin, "item-create", id, held.getType().name());
            new ItemEditMenu(plugin, id).parent(new EditorMenu(plugin, ctx.player())).open(ctx.player());
        }));
        cmd.addSub(SubCommand.of("editor").aliases("edit").permission(ItemEditor.PERMISSION).playerOnly().executes(ctx -> {
            if (ctx.size() >= 1 && plugin.editor().exists(ctx.arg(0))) {
                new ItemEditMenu(plugin, ctx.arg(0).toLowerCase(java.util.Locale.ROOT)).parent(new EditorMenu(plugin, ctx.player()))
                        .open(ctx.player());
                return;
            }
            new EditorMenu(plugin, ctx.player()).open(ctx.player());
        }).completes((s, a) -> a.length == 1 ? plugin.editor().ids() : List.of()));
        cmd.addSub(SubCommand.of("version").aliases("versions").permission(GIVE).minArgs(1).executes(ctx -> {
            CustomItem item = plugin.catalog().get(ctx.arg(0).toLowerCase(java.util.Locale.ROOT));
            if (item == null) {
                msg.send(ctx.sender(), "error.unknown-item", Placeholders.of("item", ctx.arg(0)));
                return;
            }
            int stale = 0;
            int total = 0;
            for (Player p : plugin.getServer().getOnlinePlayers()) {
                for (ItemStack s : p.getInventory().getContents()) {
                    if (item.id().equals(plugin.factory().idOf(s))) {
                        total += s.getAmount();
                        if (plugin.factory().isOutdated(s, item)) {
                            stale += s.getAmount();
                        }
                    }
                }
            }
            long changed = plugin.versions().changedAt(item.id());
            msg.send(ctx.sender(), "version.info", Placeholders.create().add("id", item.id()).parsed("item", item.name())
                    .add("revision", plugin.versions().revision(item.id())).add("total", total).add("stale", stale)
                    .add("changed", changed == 0 ? "-" : plugin.nexus().time().formatDateTime(changed)));
        }).completes((s, a) -> a.length == 1 ? new java.util.ArrayList<>(plugin.catalog().all().stream()
                .map(CustomItem::id).toList()) : List.of()));
        cmd.addSub(SubCommand.of("refresh").permission("nexusitems.admin.refresh").executes(ctx -> {
            int changed = plugin.items().refreshOnline();
            plugin.nexus().audit().record(ctx.sender(), plugin, "items.refresh", "online players", changed + " stacks");
            msg.send(ctx.sender(), "version.refreshed", Placeholders.of("count", changed));
        }));
        cmd.addSub(SubCommand.of("reload").permission("nexusitems.admin.reload").executes(ctx -> {
            plugin.reload();
            msg.send(ctx.sender(), "admin.reloaded", Placeholders.create().add("count", plugin.catalog().size())
                    .add("recipes", plugin.recipes().load()));
        }));
        return cmd;
    }

    private static void give(NexusItems plugin, CommandSender sender, Player target, String input, OptionalInt amount) {
        if (amount.isEmpty()) {
            return;
        }
        String ref = reference(input);
        ItemStack stack = plugin.nexus().customItems().create(ref, 1);
        if (stack == null) {
            plugin.messages().send(sender, "error.unknown-item", Placeholders.of("item", input));
            return;
        }
        int n = amount.getAsInt();
        plugin.items().give(target, stack, n);
        CustomItem own = plugin.factory().itemOf(stack);
        Placeholders ph = Placeholders.create().parsed("item", own != null ? own.name() : ref).add("amount", n)
                .add("player", target.getName());
        if (sender.equals(target)) {
            plugin.messages().send(sender, "give.self", ph);
        } else {
            plugin.messages().send(sender, "give.sent", ph);
            plugin.messages().send(target, "give.received", ph);
        }
        plugin.nexus().audit().record(sender, plugin, "item-give", target.getName(), ref + " x" + n);
    }
}
