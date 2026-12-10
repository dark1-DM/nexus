package dev.nexus.pluginmanager.gui;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import org.bukkit.Material;

import java.util.List;

/** A read-only list of text entries: commands, permissions, integration checks, overlaps, YAML problems, error details. */
public final class LinesMenu extends ListMenu {

    /** One entry. {@code name} and {@code lore} are MiniMessage; put outside text in only through placeholders. */
    public record Line(Material material, String name, List<String> lore, Placeholders placeholders) {
        public Line {
            lore = List.copyOf(lore);
        }
    }

    private final List<Line> lines;
    private final String heading;

    public LinesMenu(PmGui gui, String heading, List<Line> lines) {
        super(gui, "lines", Placeholders.create().add("heading", heading), true);
        this.lines = List.copyOf(lines);
        this.heading = heading;
    }

    public List<Line> lines() {
        return lines;
    }

    @Override
    protected List<MenuItem> entries() {
        return lines.stream().filter(l -> matches(l.name(), String.join(" ", l.lore())))
                .map(l -> MenuItem.display(ItemBuilder.of(l.material()).name(l.name(), l.placeholders())
                        .lore(l.lore(), l.placeholders()).build())).toList();
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("heading", heading).add("count", lines.size());
    }
}
