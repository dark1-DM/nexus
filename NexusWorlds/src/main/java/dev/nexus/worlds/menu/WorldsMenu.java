package dev.nexus.worlds.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.worlds.NexusWorlds;
import dev.nexus.worlds.WorldManager;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Every world on the server. Managed worlds open their settings, other worlds teleport you there when you may. */
public final class WorldsMenu extends PaginatedMenu {

    private final NexusWorlds plugin;
    private final MenuTemplate template;

    public WorldsMenu(NexusWorlds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("worlds")));
    }

    private WorldsMenu(NexusWorlds plugin, MenuTemplate template) {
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
        for (WorldManager.View v : plugin.manager().views()) {
            Placeholders ph = Placeholders.create().add("world", v.name()).add("state", v.loaded() ? "loaded" : "unloaded")
                    .add("environment", environmentName(v.environment())).add("players", v.players()).add("action", "Click to teleport");
            Material icon = switch (v.environment()) {
                case NETHER -> Material.NETHERRACK;
                case THE_END -> Material.END_STONE;
                default -> Material.GRASS_BLOCK;
            };
            if (v.managed()) {
                var spec = v.record().spec();
                ph.add("kind", spec.kind().name().toLowerCase(Locale.ROOT)).add("difficulty", spec.difficulty().name().toLowerCase(Locale.ROOT))
                        .add("pvp", v.record().pvp() ? "on" : "off");
                out.add(MenuItem.of(ItemBuilder.of(icon).name(template.text("managed-item.name", "<white><world>"), ph)
                        .lore(template.lines("managed-item.lore"), ph).build(), click -> new WorldMenu(plugin, v.name()).parent(this).open(click.player())));
            } else {
                out.add(MenuItem.of(ItemBuilder.of(icon).name(template.text("server-item.name", "<white><world>"), ph)
                        .lore(template.lines("server-item.lore"), ph).build(), click -> {
                    Player p = click.player();
                    if (!p.hasPermission("nexusworlds.teleport")) {
                        return;
                    }
                    p.closeInventory();
                    plugin.manager().teleport(p, v.name());
                }));
            }
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of("create-world", click -> {
            if (click.player().hasPermission("nexusworlds.create")) {
                new CreateMenu(plugin).parent(this).open(click.player());
            }
        }));
    }

    static String environmentName(org.bukkit.World.Environment e) {
        return switch (e) {
            case NORMAL -> "overworld";
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> e.name().toLowerCase(Locale.ROOT);
        };
    }
}
