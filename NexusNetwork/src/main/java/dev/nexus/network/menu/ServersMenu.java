package dev.nexus.network.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.network.NexusNetwork;
import dev.nexus.network.ServerInfo;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Every server with its state. Click to transfer there (needs permission), right click as staff to toggle maintenance. */
public final class ServersMenu extends PaginatedMenu {

    private final NexusNetwork plugin;
    private final MenuTemplate template;
    private volatile List<ServerInfo> servers = List.of();

    public ServersMenu(NexusNetwork plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("servers")));
    }

    private ServersMenu(NexusNetwork plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            List<ServerInfo> list = plugin.network().servers();
            servers = list;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory() != null
                        && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (ServerInfo s : servers) {
            String key = !s.online() ? "offline-item" : s.maintenance() ? "maintenance-item" : "online-item";
            Placeholders ph = Placeholders.create().add("id", s.id()).add("group", s.group()).add("players", s.players()).add("max", s.maxPlayers())
                    .add("tps", String.format(Locale.ROOT, "%.1f", s.tps())).add("version", s.version())
                    .add("here", s.id().equals(plugin.network().serverId()) ? "You are here" : "Click to go there");
            ItemStack stack = template.item(key, ph);
            out.add(MenuItem.of(stack, MenuItem.clicksIf(viewer().hasPermission("nexusnetwork.maintenance"), click -> {
                Player p = click.player();
                if (click.isRight() && p.hasPermission("nexusnetwork.maintenance")) {
                    boolean now = !s.maintenance();
                    plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                        plugin.network().setMaintenance(s.id(), now);
                        plugin.nexus().audit().record(p, plugin, "network.maintenance", s.id(), now ? "on" : "off");
                        plugin.getServer().getScheduler().runTask(plugin, () -> new ServersMenu(plugin).open(p));
                    });
                } else if (!s.id().equals(plugin.network().serverId()) && p.hasPermission("nexusnetwork.transfer")) {
                    p.closeInventory();
                    var r = plugin.network().transfer(p, s.id());
                    plugin.messages().send(p, "transfer." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), Placeholders.of("server", s.id(), "player", p.getName()));
                }
            }, ClickType.RIGHT)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
