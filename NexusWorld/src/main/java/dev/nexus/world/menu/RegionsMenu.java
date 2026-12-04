package dev.nexus.world.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.command.RegionCommands;
import dev.nexus.world.region.Region;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** All regions of a world (or of every world); click a region for its menu. */
public final class RegionsMenu extends PaginatedMenu {

    private final NexusWorld plugin;
    private final MenuTemplate template;
    private String world;

    public RegionsMenu(NexusWorld plugin, String world) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("regions")), world);
    }

    private RegionsMenu(NexusWorld plugin, MenuTemplate template, String world) {
        super(plugin, template.title(Placeholders.of("world", world == null ? "*" : world)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.world = world;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    private List<Region> list() {
        List<Region> all = world == null ? plugin.regions().all() : plugin.regions().inWorld(world);
        return all.stream().filter(r -> matches(r.id(), r.world(), r.shape().type())).toList();
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Region r : list()) {
            Placeholders ph = RegionMenu.placeholders(plugin, r);
            Material icon = r.isGlobal() ? Material.GRASS_BLOCK : r.shape() instanceof dev.nexus.world.region.Shape.Polygon
                    ? Material.PRISMARINE_SHARD : Material.MAP;
            out.add(MenuItem.of(ItemBuilder.retype(template.item("region-item", ph), icon),
                    click -> RegionCommands.openRegion(plugin, click.player(), r, this)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.of("world", world == null ? "*" : world)));
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = Placeholders.create().add("world", world == null ? "*" : world).add("count", list().size())
                .add("total", plugin.regions().count());
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "create", this::create,
                "wand", click -> click.player().performCommand(plugin.settingsFile().getString("commands.region.name", "region") + " wand"),
                "toggle-world", click -> {
                    world = world == null ? click.player().getWorld().getName() : null;
                    setPage(0);
                    refresh();
                });
        template.apply(this, ph, actions);
    }

    private void create(MenuClick click) {
        Player p = click.player();
        if (!plugin.nexus().permissions().has(p, "nexusworld.command.define")) {
            plugin.nexus().coreMessages().send(p, "general.no-permission");
            return;
        }
        p.closeInventory();
        plugin.nexus().chatInput().request(p, plugin.messages().text("prompt.new-region",
                "<gray>Type a name for the region:", p)).thenAccept(input -> {
            if (input.isEmpty() || !p.isOnline()) {
                return;
            }
            RegionCommands.define(plugin, p, input.get(), null);
        });
    }
}
