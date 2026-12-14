package dev.nexus.dungeons.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.dungeons.DungeonDefinition;
import dev.nexus.dungeons.NexusDungeons;
import dev.nexus.dungeons.command.DungeonCommands;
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

/** The difficulties of one dungeon. A click opens the lobby. */
public final class DifficultyMenu extends PaginatedMenu {

    private final NexusDungeons plugin;
    private final MenuTemplate template;
    private final DungeonDefinition def;
    private final Map<String, String> best;

    public static void open(NexusDungeons plugin, Player player, DungeonDefinition def, Menu parent) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Map<String, String> best = new java.util.HashMap<>();
            for (DungeonDefinition.Difficulty df : def.difficulties().values()) {
                try {
                    plugin.service().store().recordOf(def.id(), df.id(), player.getUniqueId())
                            .ifPresent(r -> best.put(df.id(), plugin.nexus().time().formatMillis(r.bestMs())));
                } catch (SQLException e) {
                    plugin.getLogger().warning("Could not read a record: " + e.getMessage());
                }
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) {
                    return;
                }
                DifficultyMenu menu = new DifficultyMenu(plugin, MenuTemplate.from(plugin.menus().getSection("difficulty")), def, best);
                if (parent != null) {
                    menu.parent(parent);
                }
                menu.open(player);
            });
        });
    }

    private DifficultyMenu(NexusDungeons plugin, MenuTemplate template, DungeonDefinition def, Map<String, String> best) {
        super(plugin, template.title(Placeholders.create().parsed("dungeon", def.display().replaceAll("<[^>]*>", ""))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.def = def;
        this.best = best;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (DungeonDefinition.Difficulty d : def.difficulties().values()) {
            Placeholders ph = Placeholders.create().parsed("dungeon", def.display()).parsed("display", d.display()).add("health", d.health()).add("damage", d.damage()).add("mobs", d.mobs())
                    .add("lives", d.lives()).add("best", best.getOrDefault(d.id(), "none"));
            Material icon = d.id().equals(def.defaultDifficulty()) ? Material.LIME_DYE : Material.ORANGE_DYE;
            out.add(MenuItem.of(ItemBuilder.retype(template.item("entry-item", ph), icon), c -> {
                c.player().closeInventory();
                DungeonCommands.create(plugin, c.player(), def.id(), d.id());
            }));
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
