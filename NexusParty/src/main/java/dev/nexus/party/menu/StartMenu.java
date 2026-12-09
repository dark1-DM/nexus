package dev.nexus.party.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.party.NexusParty;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Consumer;

/** Menu for players without a party: create one, see invites, browse open parties. */
public final class StartMenu extends Menu {

    private final NexusParty plugin;
    private final MenuTemplate template;

    public StartMenu(NexusParty plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("start")));
    }

    private StartMenu(NexusParty plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer != null && plugin.parties().partyOf(viewer.getUniqueId()).isPresent()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> new PartyMenu(plugin).open(viewer));
            return;
        }
        int invites = viewer == null ? 0 : plugin.parties().invitesOf(viewer.getUniqueId()).size();
        boolean off = viewer != null && plugin.parties().invitesDisabled(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("invites", invites).add("state", off ? "off" : "on")
                .add("max", plugin.parties().settings().defaultMaxSize());
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "create", this::create,
                "invites", click -> new InvitesMenu(plugin).parent(this).open(click.player()),
                "browse", click -> new BrowseMenu(plugin).parent(this).open(click.player()),
                "toggle-invites", click -> {
                    Player p = click.player();
                    boolean disable = !plugin.parties().invitesDisabled(p.getUniqueId());
                    plugin.parties().setInvitesDisabled(p.getUniqueId(), disable);
                    plugin.messages().send(p, disable ? "party.invites-disabled" : "party.invites-enabled");
                    plugin.nexus().sounds().play(p, "success");
                    refresh();
                });
        template.apply(this, ph, actions);
    }

    private void create(MenuClick click) {
        Player player = click.player();
        if (!plugin.nexus().permissions().has(player, "nexusparty.command.create")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        player.closeInventory();
        String prompt = plugin.messages().text("prompt.name", "<gray>Type a name for your party (or <white>-</white> for the default):", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (input.isEmpty() || !player.isOnline()) {
                return;
            }
            String name = input.get().equals("-") ? null : input.get();
            PartyMenus.report(plugin, player, plugin.parties().create(player, name));
            PartyMenus.openMain(plugin, player);
        });
    }
}
