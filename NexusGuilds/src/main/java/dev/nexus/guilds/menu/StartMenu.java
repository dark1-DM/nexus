package dev.nexus.guilds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.guilds.NexusGuilds;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Consumer;

/** Menu for players without a guild: create one, see invitations, browse open guilds, see the ranking. */
public final class StartMenu extends Menu {

    private final NexusGuilds plugin;
    private final MenuTemplate template;

    public StartMenu(NexusGuilds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("start")));
    }

    private StartMenu(NexusGuilds plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer != null && plugin.guilds().guildOf(viewer.getUniqueId()).isPresent()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> new GuildMenu(plugin).open(viewer));
            return;
        }
        var settings = plugin.guilds().settings();
        Placeholders ph = Placeholders.create()
                .add("invites", viewer == null ? 0 : plugin.guilds().invitesOf(viewer.getUniqueId()).size())
                .add("cost", plugin.guilds().formatMoney(settings.createCost()))
                .add("guilds", plugin.guilds().guilds().size());
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "create", this::create,
                "invites", click -> new InvitesMenu(plugin).parent(this).open(click.player()),
                "browse", click -> new BrowseMenu(plugin).parent(this).open(click.player()),
                "top", click -> new TopMenu(plugin).parent(this).open(click.player()));
        template.apply(this, ph, actions);
    }

    private void create(MenuClick click) {
        Player player = click.player();
        if (!plugin.nexus().permissions().has(player, "nexusguilds.command.create")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        GuildMenus.prompt(plugin, player, "prompt.name", "<gray>Type a name for your guild:", name ->
                GuildMenus.prompt(plugin, player, "prompt.tag", "<gray>Type a short tag (2-5 letters):", tag ->
                        plugin.guilds().create(player, name, tag).thenAccept(result -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                            GuildMenus.report(plugin, player, result);
                            GuildMenus.openMain(plugin, player);
                        }))));
    }
}
