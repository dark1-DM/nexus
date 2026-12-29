package dev.nexus.events.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.events.NexusEvents;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every event in config.yml, switched off ones included. Click one to edit it. */
public final class EditorListMenu extends PaginatedMenu {

    private final NexusEvents plugin;
    private final MenuTemplate template;

    public EditorListMenu(NexusEvents plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")));
    }

    private EditorListMenu(NexusEvents plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusevents.admin");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        ConfigurationSection events = plugin.settingsFile().getSection("events");
        for (String id : events == null ? List.<String>of() : new ArrayList<>(events.getKeys(false))) {
            ConfigurationSection s = events.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            boolean on = s.getBoolean("enabled", true);
            Placeholders ph = Placeholders.create().add("id", id).add("event", s.getString("name", id));
            Material icon = Material.matchMaterial(s.getString("icon", "GOLDEN_SWORD"));
            var item = ItemBuilder.of(icon == null ? Material.GOLDEN_SWORD : icon)
                    .name(template.text(on ? "on-item.name" : "off-item.name", "<white><event>"), ph)
                    .lore(template.lines(on ? "on-item.lore" : "off-item.lore"), ph);
            out.add(MenuItem.of(item.build(), click -> new EventEditorMenu(plugin, id).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
