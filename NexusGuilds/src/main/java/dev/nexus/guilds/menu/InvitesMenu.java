package dev.nexus.guilds.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.GuildService;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Pending guild invitations. Click accepts; right-click or shift-click declines (Bedrock: tap accepts). */
public final class InvitesMenu extends PaginatedMenu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;

    public InvitesMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("invites")));
    }

    private InvitesMenu(NexusGuilds plugin, MenuTemplate template) {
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
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        long now = System.currentTimeMillis();
        for (GuildService.Invite invite : plugin.guilds().invitesOf(viewer.getUniqueId())) {
            Placeholders ph = Placeholders.create().add("player", invite.fromName()).add("guild", invite.guildName())
                    .add("seconds", Math.max(0, (invite.expiresAt() - now) / 1000));
            out.add(MenuItem.of(template.item("invite-item", ph), MenuItem.clicks(click -> {
                Player p = click.player();
                if (click.isRight() || click.isShift()) {
                    GuildMenus.report(plugin, p, plugin.guilds().deny(p, invite.guildName()));
                    refresh();
                } else if (GuildMenus.report(plugin, p, plugin.guilds().accept(p, invite.guildName()))) {
                    p.closeInventory();
                    GuildMenus.openMain(plugin, p);
                } else {
                    refresh();
                }
            }, ClickType.RIGHT)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = Map.of("decline-all", click -> {
            while (plugin.guilds().deny(click.player(), null).success()) {
                // each call removes the newest pending invitation
            }
            refresh();
        });
        template.apply(this, Placeholders.create(), actions);
    }
}
