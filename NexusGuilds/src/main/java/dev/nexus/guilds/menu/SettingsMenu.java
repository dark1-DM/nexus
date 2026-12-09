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

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/** Guild settings: access, friendly fire, name, tag, description, MOTD, home and disbanding. */
public final class SettingsMenu extends Menu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;

    public SettingsMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("settings")));
    }

    private SettingsMenu(NexusGuilds plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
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
        Placeholders ph = Placeholders.create().add("guild", g.name()).add("tag", g.tag())
                .add("open", g.open() ? "Open" : "Invite only").add("ff", g.friendlyFire() ? "On" : "Off")
                .add("rename_cost", guilds.formatMoney(guilds.settings().renameCost()))
                .add("tag_cost", guilds.formatMoney(guilds.settings().setTagCost()))
                .add("description", g.description().isBlank() ? "-" : g.description())
                .add("motd", g.motd().isBlank() ? "-" : g.motd());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("open", click -> {
            GuildMenus.report(plugin, click.player(), guilds.setOpen(click.player(), !g.open()));
            GuildMenus.refreshAll(plugin);
        });
        actions.put("friendly-fire", click -> {
            GuildMenus.report(plugin, click.player(), guilds.setFriendlyFire(click.player(), !g.friendlyFire()));
            GuildMenus.refreshAll(plugin);
        });
        actions.put("rename", click -> GuildMenus.prompt(plugin, click.player(), "prompt.rename", "<gray>Type the new guild name:", text -> {
            GuildMenus.report(plugin, click.player(), guilds.rename(click.player(), text));
            GuildMenus.openMain(plugin, click.player());
        }));
        actions.put("tag", click -> GuildMenus.prompt(plugin, click.player(), "prompt.tag", "<gray>Type the new tag:", text -> {
            GuildMenus.report(plugin, click.player(), guilds.setTag(click.player(), text));
            GuildMenus.openMain(plugin, click.player());
        }));
        actions.put("description", click -> GuildMenus.prompt(plugin, click.player(), "prompt.description", "<gray>Type the new description:", text -> {
            GuildMenus.report(plugin, click.player(), guilds.setDescription(click.player(), text));
            GuildMenus.openMain(plugin, click.player());
        }));
        actions.put("motd", click -> GuildMenus.prompt(plugin, click.player(), "prompt.motd", "<gray>Type the new message of the day:", text -> {
            GuildMenus.report(plugin, click.player(), guilds.setMotd(click.player(), text));
            GuildMenus.openMain(plugin, click.player());
        }));
        actions.put("sethome", click -> {
            GuildMenus.report(plugin, click.player(), guilds.setHome(click.player()));
            refresh();
        });
        actions.put("disband", click -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.disband", "Disband <guild>?", click.player()))
                .placeholders(ph).parent(this).onConfirm(player -> {
                    GuildMenus.report(plugin, player, guilds.disband(player));
                    player.closeInventory();
                }).open(click.player()));
        template.apply(this, ph, actions);
        hide('o', viewer, g, GuildAction.SETTINGS);
        hide('f', viewer, g, GuildAction.SETTINGS);
        hide('r', viewer, g, GuildAction.RENAME);
        hide('t', viewer, g, GuildAction.RENAME);
        hide('d', viewer, g, GuildAction.DESCRIPTION);
        hide('m', viewer, g, GuildAction.MOTD);
        hide('h', viewer, g, GuildAction.SET_HOME);
        if (g.member(viewer.getUniqueId()).rank() != GuildRank.LEADER) {
            template.slots('z').forEach(slot -> set(slot, (MenuItem) null));
        }
    }

    private void hide(char symbol, Player viewer, Guild g, GuildAction action) {
        if (!plugin.guilds().can(g, viewer.getUniqueId(), action)) {
            template.slots(symbol).forEach(slot -> set(slot, (MenuItem) null));
        }
    }
}
