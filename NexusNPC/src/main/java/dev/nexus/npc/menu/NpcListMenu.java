package dev.nexus.npc.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.npc.NexusNPC;
import dev.nexus.npc.Npc;
import dev.nexus.npc.command.NpcCommands;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Every NPC. Click to edit, shift-click to go there. */
public final class NpcListMenu extends PaginatedMenu {

    private final NexusNPC plugin;
    private final MenuTemplate template;

    public NpcListMenu(NexusNPC plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private NpcListMenu(NexusNPC plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusnpc.admin");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<Npc> all = new ArrayList<>(plugin.npcs().all());
        all.sort(Comparator.comparing(Npc::id, String.CASE_INSENSITIVE_ORDER));
        for (Npc n : all) {
            Placeholders ph = NpcCommands.info(n);
            var item = ItemBuilder.of(n.kind() == Npc.Kind.PLAYER ? Material.PLAYER_HEAD : Material.VILLAGER_SPAWN_EGG)
                    .name(template.text("entry-item.name", "<white><id>"), ph).lore(template.lines("entry-item.lore"), ph).build();
            out.add(MenuItem.of(item, MenuItem.clicksIf(n.location().isWorldLoaded(), c -> {
                if (c.isShift() && n.location().isWorldLoaded()) {
                    c.player().closeInventory();
                    c.player().teleportAsync(n.location().toLocation());
                } else {
                    new NpcEditorMenu(plugin, n.id()).parent(this).open(c.player());
                }
            }, ClickType.SHIFT_LEFT)));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
