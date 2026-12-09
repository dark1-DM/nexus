package dev.nexus.guilds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildAction;
import dev.nexus.guilds.GuildRank;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Options for one guild member: promote, demote, kick, make leader. */
public final class MemberMenu extends Menu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;
    private final UUID member;
    private final String memberName;

    public MemberMenu(NexusGuilds plugin, UUID member, String memberName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("member")), member, memberName);
    }

    private MemberMenu(NexusGuilds plugin, MenuTemplate template, UUID member, String memberName) {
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
        Optional<Guild> found = viewer == null ? Optional.empty() : plugin.guilds().guildOf(viewer.getUniqueId());
        if (found.isEmpty() || !found.get().has(member)) {
            if (viewer != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> viewer.closeInventory());
            }
            return;
        }
        Guild g = found.get();
        Guild.Member m = g.member(member);
        Placeholders ph = Placeholders.create().add("player", memberName).add("guild", g.name()).add("rank", m.rank().id())
                .add("contributed", plugin.guilds().formatMoney(m.contributed()))
                .add("status", plugin.getServer().getPlayer(member) != null ? "Online" : "Offline");
        var guilds = plugin.guilds();
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "promote", click -> {
                    GuildMenus.report(plugin, click.player(), guilds.setRank(click.player(), member, GuildRank.OFFICER));
                    GuildMenus.refreshAll(plugin);
                },
                "demote", click -> {
                    GuildMenus.report(plugin, click.player(), guilds.setRank(click.player(), member, GuildRank.MEMBER));
                    GuildMenus.refreshAll(plugin);
                },
                "kick", click -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.kick", "Remove <player>?", click.player()))
                        .placeholders(ph).parent(this).onConfirm(player -> {
                            GuildMenus.report(plugin, player, guilds.kick(player, member));
                            GuildMenus.refreshAll(plugin);
                            player.closeInventory();
                            GuildMenus.openMain(plugin, player);
                        }).open(click.player()),
                "transfer", click -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.transfer", "Make <player> the leader?", click.player()))
                        .placeholders(ph).parent(this).onConfirm(player -> {
                            GuildMenus.report(plugin, player, guilds.transfer(player, member));
                            GuildMenus.refreshAll(plugin);
                            player.closeInventory();
                            GuildMenus.openMain(plugin, player);
                        }).open(click.player()));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, GuildMenus.head(template.item("info-item", ph), member));
        }
        GuildRank mine = g.member(viewer.getUniqueId()).rank();
        boolean self = viewer.getUniqueId().equals(member);
        boolean leader = mine == GuildRank.LEADER;
        boolean canKick = !self && guilds.can(g, viewer.getUniqueId(), GuildAction.KICK) && !m.rank().atLeast(mine);
        hide('p', !(leader && !self && m.rank() == GuildRank.MEMBER));
        hide('d', !(leader && !self && m.rank() == GuildRank.OFFICER));
        hide('k', !canKick);
        hide('t', !(leader && !self));
    }

    private void hide(char symbol, boolean hidden) {
        if (hidden) {
            template.slots(symbol).forEach(slot -> set(slot, (MenuItem) null));
        }
    }
}
