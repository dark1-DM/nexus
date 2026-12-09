package dev.nexus.mail.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mail.Mail;
import dev.nexus.mail.NexusMail;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** One mail: the text, the attachments, and buttons to collect, reply or delete. Opening it marks the mail as read. */
public final class MailViewMenu extends Menu {

    private final NexusMail plugin;
    private final MenuTemplate template;
    private final long mailId;

    public MailViewMenu(NexusMail plugin, long mailId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("view")), mailId);
    }

    private MailViewMenu(NexusMail plugin, MenuTemplate template, long mailId) {
        super(plugin, template.title(Placeholders.of("id", mailId)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.mailId = mailId;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.mail().find(player.getUniqueId(), mailId).ifPresent(m -> plugin.mail().markRead(player, m));
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        Optional<Mail> found = viewer == null ? Optional.empty() : plugin.mail().find(viewer.getUniqueId(), mailId);
        if (found.isEmpty()) {
            if (viewer != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> back(viewer));
            }
            return;
        }
        Mail m = found.get();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        Placeholders ph = Placeholders.create().add("id", m.id()).add("player", m.senderName()).add("date", fmt.format(new Date(m.sentAt())))
                .add("money", m.money() > 0 ? plugin.nexus().economy().format(m.money()) : "-").add("items", m.items().size())
                .add("state", m.claimed() ? "collected" : "waiting")
                .add("expires", m.expiresAt() == 0 ? "never" : fmt.format(new Date(m.expiresAt())));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("claim", click -> MailMenus.reportLater(plugin, click.player(), plugin.mail().claim(click.player(), mailId), r -> refresh()));
        actions.put("delete", click -> MailMenus.reportLater(plugin, click.player(), plugin.mail().delete(click.player(), mailId),
                r -> {
                    if (r.success()) {
                        plugin.messages().send(click.player(), "mail.deleted", Placeholders.of("id", mailId));
                        back(click.player());
                    } else {
                        refresh();
                    }
                }));
        actions.put("reply", click -> {
            if (m.sender() == null) {
                return;
            }
            plugin.mail().draft(click.player().getUniqueId()).recipient(m.sender(), m.senderName());
            MailMenus.openCompose(plugin, click.player(), this);
        });
        template.apply(this, ph, actions);
        for (int slot : template.slots('M')) {
            ItemBuilder b = ItemBuilder.from(template.item("message-item", ph));
            MailMenus.addText(b, m.message().isBlank() ? "-" : m.message(), "<white><line>", 34, 12);
            set(slot, MenuItem.display(b.build()));
        }
        List<Integer> attachmentSlots = template.slots('.');
        for (int i = 0; i < attachmentSlots.size() && i < m.items().size(); i++) {
            ItemStack shown = m.items().get(i).clone();
            set(attachmentSlots.get(i), MenuItem.display(shown));
        }
        if (m.money() > 0) {
            template.slots('$').forEach(slot -> set(slot, MenuItem.display(template.item("money-item", ph))));
        }
        if (!m.hasUnclaimed()) {
            template.slots('C').forEach(slot -> set(slot, (MenuItem) null));
        }
        if (m.sender() == null || !plugin.nexus().permissions().has(viewer, "nexusmail.command.send")) {
            template.slots('R').forEach(slot -> set(slot, (MenuItem) null));
        }
        if (m.hasUnclaimed() && !plugin.mail().settings().allowDeleteUnclaimed()) {
            template.slots('D').forEach(slot -> set(slot, (MenuItem) null));
        }
    }
}
