package dev.nexus.talents.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.talents.NexusTalents;
import dev.nexus.talents.TalentService;
import dev.nexus.talents.Tree;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

/** One tree. A node is locked, available, partly bought or maxed; a click buys one rank. */
public final class TreeMenu extends Menu {

    private final NexusTalents plugin;
    private final MenuTemplate template;
    private final Tree tree;

    public TreeMenu(NexusTalents plugin, Tree tree, Menu parent) {
        this(plugin, tree, MenuTemplate.from(plugin.menus().getSection("tree")));
        if (parent != null) {
            parent(parent);
        }
    }

    private TreeMenu(NexusTalents plugin, Tree tree, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("tree", tree.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.tree = tree;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player p = viewer();
        TalentService s = plugin.service();
        UUID id = p.getUniqueId();
        Placeholders head = Placeholders.of("tree", tree.name(), "points", s.points(id, tree.pool()), "pool", tree.pool());
        template.apply(this, head, Map.of("respec", click -> {
            Player who = click.player();
            if (!s.settings().confirmRespec()) {
                respec(who);
                return;
            }
            s.respecCost(who).thenAccept(cost -> plugin.getServer().getScheduler().runTask(plugin, () -> ConfirmMenu.builder(plugin)
                    .question(plugin.messages().text("confirm.respec", "Reset <tree> and get the points back?", who))
                    .placeholders(Placeholders.of("tree", tree.name(), "cost", cost > 0 ? plugin.nexus().economy().format(cost) : plugin.messages().text("free", "free", who)))
                    .parent(this).onConfirm(this::respec).open(who)));
        }));
        for (Tree.Node n : tree.nodes()) {
            int rank = s.rank(id, tree.id(), n.id());
            boolean maxed = rank >= n.maxRank();
            boolean unlocked = s.unlocked(id, tree, n);
            String state = maxed ? "maxed-item" : !unlocked ? "locked-item" : rank > 0 ? "owned-item" : s.points(id, tree.pool()) >= n.cost() ? "available-item" : "unaffordable-item";
            StringJoiner req = new StringJoiner(", ");
            for (Tree.Req r : n.requires()) {
                String name = tree.node(r.node()).map(Tree.Node::name).orElse(r.node());
                req.add(name + " " + r.rank());
            }
            Placeholders ph = Placeholders.of("name", n.name(), "description", n.description(), "rank", rank).add("max", n.maxRank()).add("cost", n.cost())
                    .add("requires", req.length() == 0 ? "-" : req.toString());
            ItemStack item = template.item(state, ph);
            if (unlocked) {
                item = ItemBuilder.retype(item, n.icon());
            }
            set(n.slot(), item, click -> buy(click.player(), n));
        }
    }

    private void buy(Player p, Tree.Node n) {
        plugin.service().spend(p, tree.id(), n.id()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(p, "spend." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("name", n.name(), "cost", n.cost()));
            plugin.nexus().sounds().play(p, r == TalentService.SpendOutcome.OK ? "success" : "error");
            if (p.isOnline() && p.getOpenInventory().getTopInventory() != null && p.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        }));
    }

    private void respec(Player who) {
        plugin.service().respec(who, tree.id(), who.hasPermission("nexustalents.admin.bypass")).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(who, "respec." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("tree", tree.name()));
            if (who.isOnline()) {
                new TreeMenu(plugin, tree, parent()).open(who);
            }
        }));
    }
}
