package dev.nexus.guilds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildAction;
import dev.nexus.guilds.GuildSettings;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** The main menu of the viewer's own guild. */
public final class GuildMenu extends Menu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;
    private final Placeholders titlePlaceholders;

    public GuildMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("guild")), Placeholders.create());
    }

    private GuildMenu(NexusGuilds plugin, MenuTemplate template, Placeholders titlePlaceholders) {
        super(plugin, template.title(titlePlaceholders), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.titlePlaceholders = titlePlaceholders;
        template.configure(this);
    }

    /** The title shows the guild name, so it is filled in when the menu opens (the guild may have been renamed). */
    @Override
    public boolean open(Player player) {
        plugin.guilds().guildOf(player.getUniqueId()).ifPresent(g -> titlePlaceholders.add("guild", g.name()).add("tag", g.tag()));
        return super.open(player);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        Optional<Guild> found = viewer == null ? Optional.empty() : plugin.guilds().guildOf(viewer.getUniqueId());
        if (found.isEmpty()) {
            if (viewer != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> viewer.closeInventory());
            }
            return;
        }
        Guild g = found.get();
        var guilds = plugin.guilds();
        GuildSettings.Level next = guilds.settings().nextLevel(g.level());
        Placeholders ph = Placeholders.create().add("guild", g.name()).add("tag", g.tag()).add("leader", g.leaderName())
                .add("level", g.level()).add("size", g.size()).add("max", guilds.maxMembers(g))
                .add("online", guilds.onlineMembers(g).size()).add("bank", guilds.formatMoney(g.bank()))
                .add("description", g.description().isBlank() ? "-" : g.description())
                .add("motd", g.motd().isBlank() ? "-" : g.motd())
                .add("rank", g.member(viewer.getUniqueId()).rank().id())
                .add("chat", guilds.chatModeOn(viewer.getUniqueId()) ? "On" : "Off")
                .add("next_max", next == null ? "-" : String.valueOf(next.maxMembers()))
                .add("next_cost", next == null ? "-" : guilds.formatMoney(next.cost()))
                .add("home", g.home() == null ? "not set" : "set");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("members", click -> new MembersMenu(plugin).parent(this).open(click.player()));
        actions.put("invite", click -> new PickerMenu(plugin).parent(this).open(click.player()));
        actions.put("bank", click -> new BankMenu(plugin).parent(this).open(click.player()));
        actions.put("settings", click -> new SettingsMenu(plugin).parent(this).open(click.player()));
        actions.put("top", click -> new TopMenu(plugin).parent(this).open(click.player()));
        actions.put("home", click -> {
            click.player().closeInventory();
            GuildMenus.reportLater(plugin, click.player(), guilds.teleportHome(click.player()), null);
        });
        actions.put("chat", click -> {
            GuildMenus.report(plugin, click.player(), guilds.toggleChat(click.player()));
            refresh();
        });
        actions.put("upgrade", click -> {
            if (next == null) {
                GuildMenus.report(plugin, click.player(), dev.nexus.guilds.GuildResult.MAX_LEVEL);
                return;
            }
            ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.upgrade", "Upgrade to level <next>?", click.player()))
                    .placeholders(ph.add("next", next.level())).parent(this).onConfirm(player ->
                            GuildMenus.reportLater(plugin, player, guilds.upgrade(player), () -> {
                                GuildMenus.refreshAll(plugin);
                                back(player);
                            })).open(click.player());
        });
        actions.put("leave", click -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.leave", "Leave <guild>?", click.player()))
                .placeholders(ph).parent(this).onConfirm(player -> {
                    GuildMenus.report(plugin, player, guilds.leave(player));
                    player.closeInventory();
                }).open(click.player()));
        template.apply(this, ph, actions);
        // Buttons the viewer's rank doesn't allow are hidden.
        hideUnless(viewer, g, 'i', GuildAction.INVITE);
        hideUnless(viewer, g, 'u', GuildAction.UPGRADE);
        hideUnless(viewer, g, 'h', GuildAction.HOME);
        hideUnless(viewer, g, 's', GuildAction.SETTINGS, GuildAction.MOTD, GuildAction.DESCRIPTION, GuildAction.SET_HOME);
        if (g.member(viewer.getUniqueId()).rank() == dev.nexus.guilds.GuildRank.LEADER) {
            template.slots('l').forEach(slot -> set(slot, (MenuItem) null));
        }
        if (!guilds.settings().bankEnabled()) {
            template.slots('k').forEach(slot -> set(slot, (MenuItem) null));
        }
    }

    private void hideUnless(Player viewer, Guild g, char symbol, GuildAction... actions) {
        for (GuildAction action : actions) {
            if (plugin.guilds().can(g, viewer.getUniqueId(), action)) {
                return;
            }
        }
        template.slots(symbol).forEach(slot -> set(slot, (MenuItem) null));
    }
}
