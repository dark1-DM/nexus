package dev.nexus.bosses.menu;

import dev.nexus.bosses.BossDefinition;
import dev.nexus.bosses.BossStore;
import dev.nexus.bosses.NexusBosses;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Damage ranking of the fight in progress, or of the last recorded kill when the boss is down. */
public final class BossRankMenu extends PaginatedMenu {

    /** One line of the ranking. {@code verdict} is a ready MiniMessage line, empty for a live fight. */
    public record Line(int rank, String name, double damage, int presenceSeconds, String verdict) {
    }

    private final NexusBosses plugin;
    private final MenuTemplate template;
    private final BossDefinition def;
    private final List<Line> lines;

    /** Loads the data (the database read happens off the main thread) and opens the menu for the player. */
    public static void open(NexusBosses plugin, Player player, BossDefinition def, Menu parent) {
        var live = plugin.service().fight(def.id());
        if (live.isPresent()) {
            List<Line> lines = new ArrayList<>();
            int rank = 1;
            for (var e : plugin.service().liveRanking(def.id())) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(e.getKey());
                lines.add(new Line(rank++, op.getName() == null ? e.getKey().toString().substring(0, 8) : op.getName(), e.getValue(),
                        live.get().presenceSeconds(e.getKey()), ""));
            }
            show(plugin, player, def, lines, parent);
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<Line> lines = new ArrayList<>();
            try {
                var last = plugin.service().store().lastKill(def.id());
                if (last.isPresent()) {
                    int shown = 0;
                    for (BossStore.Row r : plugin.service().store().rowsOf(last.get().id())) {
                        lines.add(new Line(r.rank() == 0 ? ++shown + 1000 : r.rank(), r.name(), r.damage(), r.presence(), r.reason()));
                    }
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("Could not read the last kill of " + def.id() + ": " + e.getMessage());
            }
            Bukkit.getScheduler().runTask(plugin, () -> show(plugin, player, def, lines, parent));
        });
    }

    private static void show(NexusBosses plugin, Player player, BossDefinition def, List<Line> lines, Menu parent) {
        if (!player.isOnline()) {
            return;
        }
        BossRankMenu menu = new BossRankMenu(plugin, MenuTemplate.from(plugin.menus().getSection("ranking")), def, lines);
        if (parent != null) {
            menu.parent(parent);
        }
        menu.open(player);
    }

    private BossRankMenu(NexusBosses plugin, MenuTemplate template, BossDefinition def, List<Line> lines) {
        super(plugin, template.title(Placeholders.create().parsed("boss", def.display().replaceAll("<[^>]*>", ""))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.def = def;
        this.lines = lines;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Line l : lines) {
            String verdict = l.verdict().isEmpty() ? "" : plugin.messages().text("verdict." + l.verdict(), l.verdict(), null);
            Placeholders ph = Placeholders.create().add("rank", l.rank() > 1000 ? "-" : l.rank()).add("name", l.name()).add("damage", Math.round(l.damage()))
                    .add("presence", plugin.nexus().time().formatSeconds(l.presenceSeconds())).parsed("verdict", verdict);
            out.add(MenuItem.display(ItemBuilder.retype(template.item("entry-item", ph), l.rank() == 1 ? Material.GOLD_INGOT : l.rank() > 1000 ? Material.COPPER_INGOT : Material.IRON_INGOT)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }

}
