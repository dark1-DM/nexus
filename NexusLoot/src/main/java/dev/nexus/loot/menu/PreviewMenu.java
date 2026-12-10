package dev.nexus.loot.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.loot.LootContext;
import dev.nexus.loot.LootEntry;
import dev.nexus.loot.LootService;
import dev.nexus.loot.NexusLoot;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The drop rates of one table for the viewer (conditions and luck applied), or the list of all tables when {@code tableId} is null. */
public final class PreviewMenu extends PaginatedMenu {

    private final NexusLoot plugin;
    private final String tableId;
    private final MenuTemplate template;

    public PreviewMenu(NexusLoot plugin, String tableId) {
        this(plugin, tableId, MenuTemplate.from(plugin.menus().getSection(tableId == null ? "tables" : "preview")));
    }

    private PreviewMenu(NexusLoot plugin, String tableId, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().add("table", tableId == null ? "" : tableId)), template.rows());
        this.plugin = plugin;
        this.tableId = tableId;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        LootService loot = plugin.loot();
        if (tableId == null) {
            for (String id : loot.tableIds()) {
                var t = loot.table(id);
                ItemStack stack = template.item("table-item", Placeholders.create().add("table", id)
                        .add("entries", t.entries().size()).add("rolls", t.rolls().min() == t.rolls().max() ? String.valueOf(t.rolls().min())
                                : t.rolls().min() + "-" + t.rolls().max()).add("mode", t.mode().name().toLowerCase(Locale.ROOT)));
                out.add(MenuItem.of(stack, click -> new PreviewMenu(plugin, id).open(click.player())));
            }
            return out;
        }
        if (viewer == null) {
            return out;
        }
        for (Map.Entry<LootEntry, Double> e : loot.chances(tableId, loot.context(viewer))) {
            LootEntry entry = e.getKey();
            ItemStack stack;
            if (!entry.reward().items().isEmpty()) {
                stack = entry.reward().items().getFirst().clone();
            } else {
                stack = new ItemStack(entry.nested() != null ? Material.CHEST : entry.reward().money() > 0 ? Material.GOLD_INGOT : Material.EXPERIENCE_BOTTLE);
            }
            var meta = stack.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>(meta.lore() == null ? List.of() : meta.lore());
            String chance = String.format(Locale.ROOT, "%.2f", e.getValue());
            lore.add(dev.nexus.core.message.TextFormatter.parse("<gray>Chance per pick: <white>" + chance + "%"));
            if (entry.count().max() > 1) {
                lore.add(dev.nexus.core.message.TextFormatter.parse("<gray>Amount: <white>" + entry.count().min() + "-" + entry.count().max()));
            }
            if (entry.nested() != null) {
                lore.add(dev.nexus.core.message.TextFormatter.parse("<gray>Rolls table: <white>" + entry.nested()));
            }
            meta.lore(lore);
            stack.setItemMeta(meta);
            out.add(MenuItem.display(stack));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of("tables", click -> new PreviewMenu(plugin, null).open(click.player())));
    }
}
