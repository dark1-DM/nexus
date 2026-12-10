package dev.nexus.instances.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.instances.Instance;
import dev.nexus.instances.InstanceManager;
import dev.nexus.instances.NexusInstances;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Running instances. Click one to enter it (needs nexusinstances.join and an invitation, or nexusinstances.join.any). */
public final class InstancesMenu extends PaginatedMenu {

    private final NexusInstances plugin;
    private final MenuTemplate template;

    public InstancesMenu(NexusInstances plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("instances")));
    }

    private InstancesMenu(NexusInstances plugin, MenuTemplate template) {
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
        for (Instance i : plugin.manager().active().stream().sorted(Comparator.comparing(Instance::createdAt)).toList()) {
            String owner = i.owner() == null ? "-" : String.valueOf(Bukkit.getOfflinePlayer(i.owner()).getName());
            Placeholders ph = Placeholders.create().add("id", i.id()).add("template", i.template().display()).add("players", i.players())
                    .add("max", i.template().maxPlayers()).add("owner", owner).add("action", "Click to enter");
            out.add(MenuItem.of(template.item("instance-item", ph), click -> {
                Player p = click.player();
                if (!p.hasPermission("nexusinstances.join")) {
                    return;
                }
                if (!p.hasPermission("nexusinstances.join.any") && !i.allowed().contains(p.getUniqueId()) && !p.getUniqueId().equals(i.owner())) {
                    plugin.messages().send(p, "error.not-allowed");
                    return;
                }
                p.closeInventory();
                InstanceManager.EnterResult r = plugin.manager().enter(p, i);
                plugin.messages().send(p, r == InstanceManager.EnterResult.OK ? "info.entered" : "error." + r.name().toLowerCase().replace('_', '-'),
                        Placeholders.of("id", i.id()));
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
