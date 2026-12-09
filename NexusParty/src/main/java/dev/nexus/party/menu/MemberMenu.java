package dev.nexus.party.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.party.NexusParty;
import dev.nexus.party.Party;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Options for one party member: teleport to them, make them leader, kick them. */
public final class MemberMenu extends Menu {

    private final NexusParty plugin;
    private final MenuTemplate template;
    private final UUID member;
    private final String memberName;

    public MemberMenu(NexusParty plugin, UUID member, String memberName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("member")), member, memberName);
    }

    private MemberMenu(NexusParty plugin, MenuTemplate template, UUID member, String memberName) {
        super(plugin, template.title(Placeholders.of("player", memberName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.member = member;
        this.memberName = memberName;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        Optional<Party> party = viewer == null ? Optional.empty() : plugin.parties().partyOf(viewer.getUniqueId());
        if (party.isEmpty() || !party.get().has(member)) {
            if (viewer != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> viewer.closeInventory());
            }
            return;
        }
        Party p = party.get();
        boolean online = plugin.getServer().getPlayer(member) != null;
        Placeholders ph = Placeholders.create().add("player", memberName).add("party", p.name())
                .add("role", p.isLeader(member) ? "Leader" : "Member").add("status", online ? "Online" : "Offline");
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "teleport", click -> {
                    click.player().closeInventory();
                    plugin.parties().teleportToMember(click.player(), member);
                },
                "promote", click -> ConfirmMenu.builder(plugin)
                        .question(plugin.messages().text("confirm.promote", "Make <player> leader?", click.player()))
                        .placeholders(ph).parent(this).onConfirm(player -> {
                            PartyMenus.report(plugin, player, plugin.parties().promote(player, member));
                            PartyMenus.refreshAll(plugin);
                            back(player);
                        }).open(click.player()),
                "kick", click -> ConfirmMenu.builder(plugin)
                        .question(plugin.messages().text("confirm.kick", "Kick <player>?", click.player()))
                        .placeholders(ph).parent(this).onConfirm(player -> {
                            PartyMenus.report(plugin, player, plugin.parties().kick(player, member, memberName));
                            PartyMenus.refreshAll(plugin);
                            player.closeInventory();
                            PartyMenus.openMain(plugin, player);
                        }).open(click.player()));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, PartyMenus.head(template.item("info-item", ph), member));
        }
        boolean leader = viewer != null && p.isLeader(viewer.getUniqueId());
        boolean self = viewer != null && viewer.getUniqueId().equals(member);
        if (!leader || self) {
            for (char c : new char[]{'p', 'k'}) {
                template.slots(c).forEach(slot -> set(slot, (dev.nexus.menus.MenuItem) null));
            }
        }
        if (self || !online) {
            template.slots('t').forEach(slot -> set(slot, (dev.nexus.menus.MenuItem) null));
        }
    }
}
