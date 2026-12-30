package dev.nexus.npc.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.npc.NexusNPC;
import dev.nexus.npc.NpcAction;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/**
 * A menu defined in dialogs.yml under {@code <name>}: a title, a row count and items with a slot, material, name,
 * lore and a list of actions (the same lines NPCs use) that run when the item is clicked.
 */
public final class DialogMenu extends Menu {

    private final NexusNPC plugin;
    private final ConfigurationSection section;

    public DialogMenu(NexusNPC plugin, String name) {
        this(plugin, plugin.dialogs().getSection(name));
    }

    private DialogMenu(NexusNPC plugin, ConfigurationSection section) {
        super(plugin, dev.nexus.core.message.TextFormatter.parse(section.getString("title", "<gray>Menu")), Math.max(1, Math.min(6, section.getInt("rows", 3))));
        this.plugin = plugin;
        this.section = section;
        String permission = section.getString("permission", "");
        if (!permission.isEmpty()) {
            permission(permission);
        }
    }

    @Override
    protected void render() {
        ConfigurationSection items = section.getConfigurationSection("items");
        if (items == null) {
            return;
        }
        if (section.getBoolean("fill", true)) {
            fillEmpty(ItemBuilder.of(Material.GRAY_STAINED_GLASS_PANE).name(" ").build());
        }
        for (String key : items.getKeys(false)) {
            ConfigurationSection item = items.getConfigurationSection(key);
            if (item == null) {
                continue;
            }
            int slot = item.getInt("slot", -1);
            Material material = Material.matchMaterial(item.getString("material", "PAPER"));
            if (slot < 0 || slot >= size() || material == null) {
                continue;
            }
            List<String> actions = item.getStringList("actions");
            var stack = ItemBuilder.of(material).name(item.getString("name", " "), Placeholders.create())
                    .lore(item.getStringList("lore"), Placeholders.create()).build();
            set(slot, stack, MenuItem.clicksIf(actions.stream().anyMatch(a -> a.contains("@right")), c -> {
                if (item.getBoolean("close", true)) {
                    c.player().closeInventory();
                }
                plugin.npcs().run(c.player(), actions, c.isRight() ? NpcAction.Click.RIGHT : NpcAction.Click.LEFT);
            }, ClickType.RIGHT));
        }
    }
}
