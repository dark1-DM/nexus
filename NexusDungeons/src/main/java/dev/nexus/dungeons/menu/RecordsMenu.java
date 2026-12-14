package dev.nexus.dungeons.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.dungeons.DungeonDefinition;
import dev.nexus.dungeons.DungeonStore;
import dev.nexus.dungeons.NexusDungeons;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The fastest clears of one dungeon and difficulty (one entry per player). */
public final class RecordsMenu extends PaginatedMenu {

    private final NexusDungeons plugin;
    private final MenuTemplate template;
    private final DungeonDefinition def;
    private final List<DungeonStore.Record> records;

    public static void open(NexusDungeons plugin, Player player, DungeonDefinition def, DungeonDefinition.Difficulty difficulty, Menu parent) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<DungeonStore.Record> rows = List.of();
            try {
                rows = plugin.service().store().fastest(def.id(), difficulty.id(), 45);
            } catch (SQLException e) {
                plugin.getLogger().warning("Could not read the records of " + def.id() + ": " + e.getMessage());
            }
            List<DungeonStore.Record> shown = rows;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) {
                    return;
                }
                RecordsMenu menu = new RecordsMenu(plugin, MenuTemplate.from(plugin.menus().getSection("records")), def, shown);
                if (parent != null) {
                    menu.parent(parent);
                }
                menu.open(player);
            });
        });
    }

    private RecordsMenu(NexusDungeons plugin, MenuTemplate template, DungeonDefinition def, List<DungeonStore.Record> records) {
        super(plugin, template.title(Placeholders.create().parsed("dungeon", def.display().replaceAll("<[^>]*>", ""))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.def = def;
        this.records = records;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        int rank = 1;
        for (DungeonStore.Record r : records) {
            Placeholders ph = Placeholders.create().parsed("dungeon", def.display()).add("difficulty", r.difficulty()).add("rank", rank).add("name", r.name()).add("time", plugin.nexus().time().formatMillis(r.bestMs()))
                    .add("clears", r.clears());
            out.add(MenuItem.display(ItemBuilder.retype(template.item("entry-item", ph), rank == 1 ? Material.GOLD_INGOT : Material.IRON_INGOT)));
            rank++;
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
