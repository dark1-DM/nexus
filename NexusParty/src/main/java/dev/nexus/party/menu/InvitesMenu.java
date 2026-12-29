package dev.nexus.party.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.party.NexusParty;
import dev.nexus.party.PartyService;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Pending invitations of the viewer. Click accepts; right-click or shift-click declines. */
public final class InvitesMenu extends PaginatedMenu {

    private final NexusParty plugin;
    private final MenuTemplate template;

    public InvitesMenu(NexusParty plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("invites")));
    }

    private InvitesMenu(NexusParty plugin, MenuTemplate template) {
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
        for (PartyService.Invite invite : plugin.parties().invitesOf(viewer.getUniqueId())) {
            String partyName = plugin.parties().parties().stream().filter(p -> p.id().equals(invite.partyId()))
                    .map(dev.nexus.party.Party::name).findFirst().orElse("?");
            Placeholders ph = Placeholders.create().add("player", invite.fromName()).add("party", partyName)
                    .add("seconds", Math.max(0, (invite.expiresAt() - now) / 1000));
            out.add(MenuItem.of(template.item("invite-item", ph), MenuItem.clicks(click -> {
                Player p = click.player();
                if (click.isRight() || click.isShift()) {
                    PartyMenus.report(plugin, p, plugin.parties().deny(p, invite.fromName()));
                    refresh();
                } else {
                    boolean ok = PartyMenus.report(plugin, p, plugin.parties().accept(p, invite.fromName()));
                    if (ok) {
                        p.closeInventory();
                        PartyMenus.openMain(plugin, p);
                    } else {
                        refresh();
                    }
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
            Player p = click.player();
            while (plugin.parties().deny(p, null).success()) {
                // each call removes the newest pending invite
            }
            refresh();
        });
        template.apply(this, Placeholders.create(), actions);
    }
}
