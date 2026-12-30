package dev.nexus.notifications.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.notifications.NexusNotifications;
import dev.nexus.notifications.Notification;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The last notifications of the viewer, newest first. Left click marks one read, right click deletes it. */
public final class InboxMenu extends PaginatedMenu {

    private final NexusNotifications plugin;
    private final MenuTemplate template;
    private volatile List<Notification> loaded = List.of();
    private volatile boolean isLoaded;

    public InboxMenu(NexusNotifications plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("inbox")));
    }

    private InboxMenu(NexusNotifications plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().inbox(player.getUniqueId(), plugin.service().settings().inboxSize()).thenAccept(list -> {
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
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
        for (Notification n : loaded) {
            String label = plugin.service().category(n.category()).map(c -> c.label()).orElse(n.category());
            Placeholders ph = Placeholders.create().add("category", label).add("date", fmt.format(new Date(n.createdAt())))
                    .add("count", n.count() > 1 ? "x" + n.count() : "");
            ItemStack stack = template.item(n.unread() ? "unread-item" : "read-item", ph);
            var meta = stack.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>(meta.lore() == null ? List.of() : meta.lore());
            lore.add(0, TextFormatter.parse("<white>" + n.text()));
            meta.lore(lore);
            stack.setItemMeta(meta);
            out.add(MenuItem.of(stack, MenuItem.clicks(click -> {
                var store = plugin.service().store();
                if (click.isRight()) {
                    store.delete(click.player().getUniqueId(), n.id()).thenRun(() -> reopen(click.player()));
                } else {
                    store.markRead(click.player().getUniqueId(), n.id()).thenRun(() -> reopen(click.player()));
                }
            }, ClickType.RIGHT)));
        }
        if (out.isEmpty() && isLoaded) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    private void reopen(Player player) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                new InboxMenu(plugin).open(player);
            }
        });
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of(
                "read-all", click -> plugin.service().store().markAllRead(click.player().getUniqueId()).thenRun(() -> reopen(click.player())),
                "clear", click -> plugin.service().store().clear(click.player().getUniqueId()).thenRun(() -> reopen(click.player())),
                "settings", click -> new SettingsMenu(plugin).open(click.player())));
    }
}
