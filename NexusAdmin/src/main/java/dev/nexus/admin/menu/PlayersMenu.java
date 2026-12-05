package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Online players; click one for their page. The search button finds offline players too. */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class PlayersMenu extends PaginatedMenu {

    private final NexusAdmin plugin;
    private final MenuTemplate template;

    public PlayersMenu(NexusAdmin plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("menus.players")));
    }

    private PlayersMenu(NexusAdmin plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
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
        boolean showVanished = plugin.settingsFile().getBoolean("players.show-vanished", true);
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        players.sort(Comparator.comparing(p -> p.getName().toLowerCase(Locale.ROOT)));
        List<MenuItem> out = new ArrayList<>();
        for (Player p : players) {
            if (!showVanished && p.getMetadata("vanished").stream().anyMatch(m -> m.asBoolean())) {
                continue;
            }
            Placeholders ph = Placeholders.create().add("player", p.getName()).add("world", p.getWorld().getName())
                    .add("ping", safePing(p)).add("health", Math.round(p.getHealth()))
                    .add("gamemode", p.getGameMode().name().toLowerCase(Locale.ROOT));
            out.add(MenuItem.of(template.item("player-item", ph),
                    click -> new AdminPanel(plugin, "player", p).parent(this).open(click.player())));
        }
        return out;
    }

    private static int safePing(Player p) {
        try {
            return p.getPing();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> handlers = Map.of("search", click ->
                dev.nexus.admin.AdminActions.searchFrom(plugin, click.player(), this));
        template.apply(this, null, handlers);
    }
}
