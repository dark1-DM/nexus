package dev.nexus.exploration.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.exploration.ExplorationService;
import dev.nexus.exploration.NexusExploration;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every relic, who has it, and a hint for the ones nobody has found. Coordinates are never shown. */
public final class RelicsMenu extends PaginatedMenu {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private final NexusExploration plugin;
    private final MenuTemplate template;

    public RelicsMenu(NexusExploration plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("relics")));
    }

    private RelicsMenu(NexusExploration plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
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
        for (ExplorationService.RelicState s : plugin.service().relics()) {
            String state;
            if (s.claimed()) {
                boolean mine = viewer != null && viewer.getUniqueId().equals(s.row().claimedBy());
                state = (mine ? "<#5CE1A0>You found it" : "<gray>Found by <white>" + s.row().claimedName()) + " <dark_gray>("
                        + DATE.format(Instant.ofEpochMilli(s.row().claimedAt()).atZone(ZoneId.systemDefault())) + ")";
            } else if (s.bound()) {
                state = "<#FFB84D>Waiting to be found";
            } else {
                state = "<dark_gray>Not placed in the world yet";
            }
            Placeholders ph = Placeholders.create().parsed("name", s.def().name()).parsed("hint", s.claimed() ? "" : s.def().hint()).parsed("state", state);
            out.add(MenuItem.display(ItemBuilder.retype(template.item("relic-item", ph), s.def().material())));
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
