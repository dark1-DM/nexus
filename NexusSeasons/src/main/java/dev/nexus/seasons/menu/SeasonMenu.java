package dev.nexus.seasons.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.seasons.NexusSeasons;
import dev.nexus.seasons.Season;
import dev.nexus.seasons.SeasonService;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The current season in the middle, the next ones to the right, what the current season changes below. */
public final class SeasonMenu extends Menu {

    private final NexusSeasons plugin;
    private final MenuTemplate template;
    private final String world;

    public SeasonMenu(NexusSeasons plugin, String world) {
        this(plugin, world, MenuTemplate.from(plugin.menus().getSection("season")));
    }

    private SeasonMenu(NexusSeasons plugin, String world, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.world = world;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        SeasonService s = plugin.service();
        var current = s.current(world);
        Placeholders ph = Placeholders.create().add("world", world);
        if (current.isPresent()) {
            Season season = current.get();
            StringBuilder mods = new StringBuilder();
            season.modifiers().forEach((k, v) -> mods.append("<gray>").append(k).append(": <white>x").append(v).append("\n"));
            ph.parsed("season", season.display()).add("day", s.dayOfSeason(world)).add("length", s.settings().seasonLengthDays())
                    .add("left", s.daysLeft(world)).add("description", season.description())
                    .add("rain", season.rainBias());
        } else {
            ph.add("season", "-").add("day", 0).add("length", 0).add("left", 0).add("description", "").add("rain", 1.0);
        }
        template.apply(this, ph, Map.of());
        List<Integer> slots = template.slots('.');
        var upcoming = s.upcoming(world, Math.min(slots.size(), s.settings().seasons().size() * 2));
        for (int i = 0; i < upcoming.size() && i < slots.size(); i++) {
            Season next = upcoming.get(i).getKey();
            long inDays = upcoming.get(i).getValue();
            StringBuilder mods = new StringBuilder();
            next.modifiers().forEach((k, v) -> mods.append(k).append(" x").append(v).append(", "));
            Placeholders p2 = Placeholders.create().parsed("season", next.display()).add("in", inDays <= 0 ? "now" : "in " + inDays + " days")
                    .add("modifiers", mods.isEmpty() ? "no changes" : mods.substring(0, mods.length() - 2));
            ItemStack stack = template.item("upcoming-item", p2);
            set(slots.get(i), stack, null);
        }
    }
}
