package dev.nexus.relationships.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.relationships.NexusRelationships;
import dev.nexus.relationships.RelStore;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Open proposals to you: click accepts, right click declines. */
public final class ProposalsMenu extends PaginatedMenu {

    private final NexusRelationships plugin;
    private final MenuTemplate template;
    private volatile List<RelStore.Proposal> loaded = List.of();
    private volatile boolean isLoaded;

    public ProposalsMenu(NexusRelationships plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("proposals")));
    }

    private ProposalsMenu(NexusRelationships plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        long notBefore = System.currentTimeMillis() - plugin.service().settings().proposalHours() * 3_600_000L;
        plugin.service().store().proposalsTo(player.getUniqueId(), notBefore).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                var top = player.getOpenInventory().getTopInventory();
                if (player.isOnline() && top != null && top.getHolder(false) == this) {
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
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (RelStore.Proposal pr : loaded) {
            Placeholders ph = Placeholders.of("player", pr.fromName(), "date", fmt.format(new java.util.Date(pr.createdAt())));
            out.add(MenuItem.of(template.item("entry-item", ph), MenuItem.clicks(click -> {
                Player p = click.player();
                var service = plugin.service();
                if (click.isRight()) {
                    service.deny(p, pr.from()).thenRun(() -> reopen(p));
                } else {
                    service.accept(p, pr.from(), pr.fromName()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                        plugin.messages().send(p, "result." + PartnerMenu.name(r), Placeholders.of("player", pr.fromName()));
                        reopen(p);
                    }));
                }
            }, ClickType.RIGHT)));
        }
        if (out.isEmpty() && isLoaded) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    private void reopen(Player p) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                new ProposalsMenu(plugin).open(p);
            }
        });
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
