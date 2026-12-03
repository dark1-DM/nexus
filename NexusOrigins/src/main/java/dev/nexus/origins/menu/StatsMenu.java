package dev.nexus.origins.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.origins.NexusOrigins;
import dev.nexus.origins.Origin;
import dev.nexus.origins.OriginService;
import dev.nexus.origins.PlayerOrigin;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A player's origin statistics: per origin they have played the level, total XP, time spent and abilities used, plus
 * their current origin and number of switches. Works for offline players (loaded from the database).
 */
public final class StatsMenu extends PaginatedMenu {

    private final NexusOrigins plugin;
    private final MenuTemplate template;
    private final UUID target;
    private final String targetName;
    private PlayerOrigin data;

    public StatsMenu(NexusOrigins plugin, Player viewer, UUID target, String targetName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("stats")), target, targetName);
    }

    private StatsMenu(NexusOrigins plugin, MenuTemplate template, UUID target, String targetName) {
        super(plugin, template.title(Placeholders.of("player", targetName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.target = target;
        this.targetName = targetName;
        template.configure(this);
        PlayerOrigin cached = plugin.origins().data(target);
        if (cached != null) {
            data = cached;
        } else {
            plugin.origins().repository().load(target).whenComplete((d, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                data = err != null || d == null ? new PlayerOrigin() : d;
                refresh();
            }));
        }
    }

    public boolean loaded() {
        return data != null;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        if (data == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        var sec = template.section();
        for (Origin o : plugin.catalog().all()) {
            PlayerOrigin.Progress p = data.progress.get(o.id());
            if (p == null) {
                continue;
            }
            Placeholders ph = plugin.origins().placeholders(o, p.level).add("total_xp", OriginService.format(p.total))
                    .add("time", plugin.nexus().time().formatMillis(p.timeMillis)).add("ability_uses", p.abilityUses)
                    .parsed("status", sec.getString(o.id().equals(data.origin) ? "status-current" : "status-former", ""));
            out.add(MenuItem.display(ItemBuilder.retype(template.item("origin-item", ph), o.icon())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(data == null ? "loading-item" : "empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Origin current = data == null ? null : plugin.catalog().get(data.origin);
        String none = plugin.messages().file().getString("placeholder.none", "none");
        template.apply(this, Placeholders.create().add("player", targetName)
                .parsed("origin", current == null ? none : current.name())
                .add("switches", data == null ? 0 : data.switches)
                .add("since", data == null || data.pickedAt == 0 ? "-" : plugin.nexus().time().formatDate(data.pickedAt)), Map.of());
    }
}
