package dev.nexus.quests.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.PlayerQuests;
import dev.nexus.quests.Quest;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The quests an NPC gives: accept new ones, follow progress and hand in completed ones. */
public final class NpcMenu extends PaginatedMenu {

    private final NexusQuests plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final String npcId;
    private final String npcName;

    public NpcMenu(NexusQuests plugin, Player viewer, String npcId, String npcName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("npc")), viewer, npcId, npcName);
    }

    private NpcMenu(NexusQuests plugin, MenuTemplate template, Player viewer, String npcId, String npcName) {
        super(plugin, template.title(Placeholders.create().add("npc", npcName == null ? npcId : npcName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.npcId = npcId;
        this.npcName = npcName;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        PlayerQuests d = plugin.quests().data(viewer.getUniqueId());
        if (d == null) {
            return out;
        }
        for (Quest q : plugin.catalog().all()) {
            if (!q.givenBy(npcId, npcName)) {
                continue;
            }
            boolean shown = plugin.quests().active(viewer, q.category()).contains(q)
                    || plugin.quests().available(viewer, q.category()).contains(q)
                    || plugin.quests().accepted(d, q) && plugin.quests().cooldownLeft(d, q) > 0;
            if (shown) {
                out.add(QuestEntries.item(plugin, template, viewer, d, q, true, this));
            }
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("npc", npcName == null ? npcId : npcName), Map.of());
    }
}
