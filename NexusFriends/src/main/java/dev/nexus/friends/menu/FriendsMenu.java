package dev.nexus.friends.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.friends.Entry;
import dev.nexus.friends.NexusFriends;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Friends (right click removes), open requests (click accepts, right click denies) or blocked players (click unblocks). */
public final class FriendsMenu extends PaginatedMenu {

    public enum Mode { FRIENDS, REQUESTS, BLOCKS }

    private final NexusFriends plugin;
    private final MenuTemplate template;
    private final Mode mode;
    private volatile List<Entry> loaded = List.of();
    private volatile boolean isLoaded;

    public FriendsMenu(NexusFriends plugin, Mode mode) {
        this(plugin, mode, MenuTemplate.from(plugin.menus().getSection(mode.name().toLowerCase(Locale.ROOT))));
    }

    private FriendsMenu(NexusFriends plugin, Mode mode, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.mode = mode;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        UUID me = player.getUniqueId();
        var store = plugin.service().store();
        var future = switch (mode) {
            case FRIENDS -> store.friends(me);
            case REQUESTS -> store.requestsTo(me, System.currentTimeMillis() - plugin.service().settings().requestExpireDays() * 86_400_000L);
            case BLOCKS -> store.blocks(me);
        };
        future.thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    public boolean loaded() {
        return isLoaded;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        List<Entry> sorted = new ArrayList<>(loaded);
        if (mode == Mode.FRIENDS) {
            sorted.sort((a, b) -> Boolean.compare(plugin.getServer().getPlayer(b.id()) != null, plugin.getServer().getPlayer(a.id()) != null));
        }
        for (Entry e : sorted) {
            boolean online = plugin.getServer().getPlayer(e.id()) != null;
            Placeholders ph = Placeholders.create().add("player", e.name()).add("date", fmt.format(new java.util.Date(e.at())))
                    .add("status", online ? "online" : "offline");
            out.add(MenuItem.of(template.item(mode == Mode.FRIENDS && online ? "online-item" : "entry-item", ph), MenuItem.clicksIf(mode != Mode.BLOCKS, click -> {
                Player p = click.player();
                var service = plugin.service();
                switch (mode) {
                    case FRIENDS -> {
                        if (click.isRight()) {
                            service.remove(p.getUniqueId(), e.id()).thenRun(() -> reopen(p));
                        }
                    }
                    case REQUESTS -> {
                        if (click.isRight()) {
                            service.deny(p.getUniqueId(), e.id()).thenRun(() -> reopen(p));
                        } else {
                            service.accept(p, e.id(), e.name()).thenRun(() -> reopen(p));
                        }
                    }
                    case BLOCKS -> service.unblock(p.getUniqueId(), e.id()).thenRun(() -> reopen(p));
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
                new FriendsMenu(plugin, mode).open(p);
            }
        });
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of(
                "friends", click -> new FriendsMenu(plugin, Mode.FRIENDS).open(click.player()),
                "requests", click -> new FriendsMenu(plugin, Mode.REQUESTS).open(click.player()),
                "blocks", click -> new FriendsMenu(plugin, Mode.BLOCKS).open(click.player())));
    }
}
