package dev.nexus.rewards.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.RewardRepository;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** A player's latest reward claims, newest first, read from the database (a loading icon shows meanwhile). */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusRewards plugin;
    private final MenuTemplate template;
    private final String targetName;
    private List<RewardRepository.HistoryEntry> rows;

    public HistoryMenu(NexusRewards plugin, Player viewer, UUID target, String targetName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("history")), target, targetName);
    }

    private HistoryMenu(NexusRewards plugin, MenuTemplate template, UUID target, String targetName) {
        super(plugin, template.title(Placeholders.of("player", targetName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.targetName = targetName;
        template.configure(this);
        plugin.rewards().history(target).whenComplete((list, error) -> {
            if (error != null) {
                plugin.getLogger().warning("Could not read the reward history: " + error.getMessage());
                rows = List.of();
            } else {
                rows = list;
            }
            refresh();
        });
    }

    /** True once the rows have been read from the database. */
    public boolean loaded() {
        return rows != null;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        if (rows == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        for (RewardRepository.HistoryEntry h : rows) {
            String kind = h.reward().contains(":") ? h.reward().substring(0, h.reward().indexOf(':')) : h.reward();
            Placeholders ph = Placeholders.create().parsed("reward", h.name())
                    .parsed("kind", plugin.messages().file().getString("kind." + kind, kind))
                    .add("date", plugin.nexus().time().formatDateTime(h.time()))
                    .add("ago", plugin.nexus().time().formatMillis(Math.max(0, System.currentTimeMillis() - h.time())));
            var item = template.item("entry-item", ph);
            String icon = template.section().getString("kind-icons." + kind);
            Material m = icon == null ? null : Material.matchMaterial(icon.toUpperCase(Locale.ROOT));
            if (m != null && m.isItem()) {
                item = dev.nexus.core.item.ItemBuilder.retype(item, m);
            }
            out.add(MenuItem.display(item));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        if (rows == null) {
            return MenuItem.display(template.item("loading-item", null));
        }
        return MenuItem.display(template.item("empty-item", Placeholders.of("player", targetName)));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("player", targetName).add("count", rows == null ? 0 : rows.size()),
                Map.of());
    }
}
