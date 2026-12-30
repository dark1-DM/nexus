package dev.nexus.mail.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mail.Mail;
import dev.nexus.mail.MailResult;
import dev.nexus.mail.NexusMail;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** The mailbox: newest mail first, click to read. */
public final class InboxMenu extends PaginatedMenu {

    private final NexusMail plugin;
    private final MenuTemplate template;

    public InboxMenu(NexusMail plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("inbox")));
    }

    private InboxMenu(NexusMail plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        // Show the cached mailbox at once and bring it up to date (mail from other servers, staff announcements).
        plugin.mail().refresh(player.getUniqueId()).thenRun(() -> MailMenus.onMain(plugin, () -> {
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        }));
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (Mail m : plugin.mail().inbox(viewer.getUniqueId())) {
            if (!matches(m.senderName(), m.message())) {
                continue;
            }
            Placeholders ph = placeholders(m, fmt);
            String key = m.hasUnclaimed() ? "gift-item" : m.unread() ? "unread-item" : "mail-item";
            ItemBuilder builder = ItemBuilder.from(template.item(key, ph));
            MailMenus.addText(builder, m.message(), "<dark_gray>▏ <gray><line>", 32, 3);
            ItemStack stack = builder.build();
            out.add(MenuItem.of(stack, MenuItem.clicksIf(m.hasUnclaimed(), click -> {
                if (click.isRight() && m.hasUnclaimed()) {
                    quickClaim(click.player(), m);
                } else {
                    new MailViewMenu(plugin, m.id()).parent(this).open(click.player());
                }
            }, ClickType.RIGHT)));
        }
        return out;
    }

    private Placeholders placeholders(Mail m, SimpleDateFormat fmt) {
        return Placeholders.create().add("id", m.id()).add("player", m.senderName()).add("date", fmt.format(new Date(m.sentAt())))
                .add("money", m.money() > 0 ? plugin.nexus().economy().format(m.money()) : "-").add("items", m.items().size())
                .add("expires", m.expiresAt() == 0 ? "never" : fmt.format(new Date(m.expiresAt())));
    }

    private void quickClaim(Player player, Mail m) {
        MailMenus.reportLater(plugin, player, plugin.mail().claim(player, m.id()), r -> refresh());
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Player viewer = viewer();
        var mail = plugin.mail();
        Placeholders ph = Placeholders.create().add("unread", viewer == null ? 0 : mail.unread(viewer.getUniqueId()))
                .add("total", viewer == null ? 0 : mail.inbox(viewer.getUniqueId()).size())
                .add("limit", viewer == null ? 0 : mail.inboxLimit(viewer.getUniqueId()))
                .add("unclaimed", viewer == null ? 0 : mail.unclaimed(viewer.getUniqueId()));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("compose", click -> MailMenus.openCompose(plugin, click.player(), this));
        actions.put("claim-all", click -> claimAll(click.player()));
        actions.put("clear", click -> mail.clearFinished(click.player()).thenAccept(count -> MailMenus.onMain(plugin, () -> {
            plugin.messages().send(click.player(), "mail.cleared", Placeholders.of("count", count));
            plugin.nexus().sounds().play(click.player(), "success");
            refresh();
        })));
        actions.put("blocks", click -> new BlocksMenu(plugin).parent(this).open(click.player()));
        template.apply(this, ph, actions);
        if (viewer != null && !plugin.nexus().permissions().has(viewer, "nexusmail.command.send")) {
            template.slots('n').forEach(slot -> set(slot, (MenuItem) null));
        }
    }

    private void claimAll(Player player) {
        List<Mail> waiting = plugin.mail().inbox(player.getUniqueId()).stream().filter(Mail::hasUnclaimed).toList();
        if (waiting.isEmpty()) {
            plugin.messages().send(player, MailResult.NOTHING_TO_CLAIM.messageKey());
            return;
        }
        claimNext(player, waiting, 0);
    }

    private void claimNext(Player player, List<Mail> waiting, int index) {
        if (index >= waiting.size() || !player.isOnline()) {
            refresh();
            return;
        }
        plugin.mail().claim(player, waiting.get(index).id()).thenAccept(result -> MailMenus.onMain(plugin, () -> {
            if (!result.success()) {
                plugin.messages().send(player, result.messageKey());
                if (result == MailResult.NO_SPACE) {
                    refresh();
                    return;
                }
            }
            claimNext(player, waiting, index + 1);
        }));
    }
}
